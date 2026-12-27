package zrx.zeroxware.applaunch

import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.AttachedSurfaceControl
import android.view.Choreographer
import android.view.SurfaceControl
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.lerp
import zrx.zeroxware.core.smoothstep

/**
 * Plays the genies on a thread of their own: at most two at a time, the latest one and a close
 * still flying under it. [AppLaunchMotion]'s hooks say what vivo's transitions do; here each
 * [GenieRun] is begun, drawn frame by frame, turned around, handed over and ended.
 */
internal object GenieStage {
    /**
     * The first leg starts at the genie's first frame, on the icon, and its clock speeds up from 0
     * to real time over this long (vivo's time): the window leaves the icon instead of showing up
     * a fifth of the way out.
     */
    private const val EASE_IN_MS = 40f
    /** SurfaceFlinger's frame of the same vsync is this far ahead of the genie's (measured on the X300). */
    private const val SF_LEAD_MS = 8f
    /** A reversed animation blends the open and close shapes over this long. */
    private const val TURN_MS = 150f
    /** Once its slowest edge has come this far an open looks done: the real window fades in over the genie. */
    private const val SETTLED = 0.985f
    /** After that the genie stays under the real window until SurfaceFlinger ends, plus this. */
    private const val HANDOVER_TAIL_MS = 40L
    private const val HANDOVER_LONGEST_MS = 600L
    /** Under this growth a closing window has landed on the icon. */
    private const val LANDED = 0.02f
    /** A landed close keeps the icon this long after SurfaceFlinger ends, until the launcher draws its own. */
    private const val LAND_HOLD_MS = 60L
    /** A close SurfaceFlinger ended before the genie landed waits for it at most this long... */
    private const val LAND_WAIT_MS = 220L
    /**
     * ...though not before this, at duration scale 1: vivo may end a close early (the next app,
     * a cancel at 100–250 ms), and a swipe's genie lands at 400–550 ms.
     */
    private const val LAND_BY_MS = 650f
    /** Upper bound on a run, at duration scale 1. */
    private const val LONGEST_MS = 3000f
    private const val CAPTURE_EVERY_MS = 110L
    /** The first capture of a new app window waits this long after vivo swaps it in. */
    private const val FIRST_CAPTURE_DELAY_MS = 80L
    /** Captures while the window grows are made at this scale: it moves, and they come often. */
    private const val CAPTURE_SCALE = 0.5f
    /** How long a transition waits for its layer. */
    private const val LAYER_WAIT_MS = 150L
    /**
     * An open SurfaceFlinger lets go of before the genie handed it over (recents, a cancel): whoever
     * takes the window shows it a few frames later, and the genie's last frame stays under it this long.
     */
    private const val LET_GO_HOLD_MS = 50L
    /**
     * vivo breaks an animation to start the next one from where the window is (a tap on the icon
     * while it closes, home while it opens): the genie keeps its last frame this long for the next
     * transition to go on from, then gives the window back.
     */
    private const val BREAK_WAIT_MS = 150L
    /** A broken genie whose timers never ended it goes after this long. */
    private const val BROKEN_LONGEST_MS = 2000L
    /** Idle layers give their buffers and window pictures back after this long. */
    private const val TRIM_IDLE_MS = 15_000L

    /** The latest genie: the transition vivo started last. */
    @Volatile private var active: GenieRun? = null
    /**
     * A close the next transition came over (another app opened while it flew): it goes on to its
     * icon on the other layer, under the new genie, as vivo's window would. Its window is clear, so
     * dropping it would leave nothing there, and its icon stays hidden until SurfaceFlinger ends.
     */
    @Volatile private var leaving: GenieRun? = null
    /** The genie vivo broke last (see [BREAK_WAIT_MS]). */
    @Volatile var brokenRun: GenieRun? = null
    /** The last open the genie finished before SurfaceFlinger did: its window shows when SurfaceFlinger ends. */
    @Volatile private var lastOpen: GenieRun? = null
    /** Two layers: the latest genie and a close still flying under it. */
    private val layers = listOf(GenieLayer(), GenieLayer())
    private val announced = AtomicBoolean(false)

    private val thread by lazy { HandlerThread("ZrxGenie", Process.THREAD_PRIORITY_DISPLAY).apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private val shotThread by lazy { HandlerThread("ZrxGenieShot", Process.THREAD_PRIORITY_DISPLAY).apply { start() } }
    private val shotHandler by lazy { Handler(shotThread.looper) }
    private var choreographer: Choreographer? = null
    private var framePosted = false
    private val frameCallback = Choreographer.FrameCallback { frameNanos ->
        framePosted = false
        // An exception here would end the genie thread and the launcher with it.
        runCatching {
            leaving?.let { step(it, frameNanos) }
            active?.let { step(it, frameNanos) }
        }.onFailure { failed(it) }
    }
    private val trimLayers = Runnable { trim() }

    /** SurfaceFlinger's progress of a handle (`getProgress`), read for the trace only. */
    var progressOf: Method? = null
    /** updateTargetAlpha(handle, alpha): fades the animated window to alpha on vivo's alpha spring. */
    var targetAlpha: Method? = null

    /** The run of [handle]: the genie's, or the open it finished before SurfaceFlinger ended. */
    fun runOf(handle: Int) = live(handle) ?: lastOpen?.takeIf { it.handle == handle && !it.released }

    /** The genie of [handle], if it is still drawn. */
    fun live(handle: Int) = active?.takeIf { it.handle == handle } ?: leaving?.takeIf { it.handle == handle }

    fun alive(run: GenieRun) = active === run || leaving === run

    /** A close still on its way to the icon: it keeps flying when the next transition starts. */
    private fun flies(run: GenieRun) = !run.open && !run.released && !run.finished

    /** Runs [block] on the genie thread. */
    fun post(block: () -> Unit) {
        handler.post { runCatching(block).onFailure { failed(it) } }
    }

    /** Runs a run's timer on the genie thread; unlike in [post], a failure there leaves the genies alone. */
    fun later(delayMs: Long, block: () -> Unit) {
        handler.postDelayed({ runCatching(block) }, delayMs)
    }

    /** The OpenGL contexts and programs, before the first animation needs them. */
    fun warm() {
        handler.post { layers.forEach { it.warm() } }
    }

    /** SurfaceFlinger fades the window of [handle] in. */
    fun fadeIn(handle: Int) {
        runCatching { targetAlpha?.invoke(null, handle, 1f) }
    }

    /**
     * Picks the new genie's layer and creates or re-hangs it on the genie thread, waiting a little
     * for it: not the layer of a close that keeps flying under the new genie ([begin]).
     */
    fun attachLayer(root: AttachedSurfaceControl, bounds: Rect, wide: Boolean, parent: SurfaceControl?): GenieLayer? {
        var chosen: GenieLayer? = null
        val done = CountDownLatch(1)
        handler.post {
            val keep = active?.takeIf { flies(it) }?.layer ?: leaving?.layer
            val layer = layers.firstOrNull { it !== keep && it.owner == null } ?: layers.first { it !== keep }
            val ok = runCatching { layer.attach(root, bounds.width(), bounds.height(), wide, parent) }.getOrElse {
                HookDiagnostics.event(AppLaunchMotion.FEATURE, "CALLBACK_ERROR", "layer: $it", it)
                false
            }
            if (ok) chosen = layer
            done.countDown()
        }
        val ready = done.await(LAYER_WAIT_MS, TimeUnit.MILLISECONDS)
        return if (ready) chosen else null
    }

    /** Puts a prepared genie on the screen, over a close that still flies or in place of what is there. */
    fun begin(run: GenieRun) {
        if (run.finished) {
            run.content?.closeIfOwned()
            return
        }
        run.from?.let { goOnFrom(it, run) }
        active?.takeIf { it !== run }?.let { old ->
            if (flies(old) && old.layer !== run.layer) {
                // It goes on to its icon under the new genie, as vivo's window would.
                leaving?.takeIf { it !== old }?.let { finish(it, why = "replaced") }
                leaving = old
                old.layer.lower()
                old.trace?.append(" | under the next genie at ${old.ageMs} ms")
            } else {
                finish(old, why = "replaced")
            }
        }
        leaving?.takeIf { it.layer === run.layer }?.let { finish(it, why = "replaced") }
        active = run
        val layer = run.layer
        layer.owner = run
        run.content?.let { shot ->
            // Going on from a broken genie, its picture of the window fades into the new one.
            val fade = run.from != null && layer.hasContent
            if (layer.setContent(shot.buffer, shot.space, fadeIn = fade) && fade) run.contentFadeStart = System.nanoTime()
            shot.closeIfOwned()
        }
        layer.setIcon(run.iconBitmap)
        // An open's window may be there already (a warm start) or come through vivo's swap; a
        // close has its capture already.
        if (run.open && run.targets.isNotEmpty()) captureSoon(run) else run.captureDue = Long.MAX_VALUE
        run.trace?.append(run.springs)
        if (announced.compareAndSet(false, true)) HookDiagnostics.applied(AppLaunchMotion.FEATURE, "genie layer on icon transitions")
        // The first frame goes out now, on the icon (or the full window): SurfaceFlinger already
        // shows the window clear. The genie's clock starts here, a little behind SurfaceFlinger's.
        run.legStart = System.nanoTime()
        step(run, run.legStart)
        if (!run.finished) layer.show()
        run.shown.countDown()
    }

    /** The broken genie's frame is still up: [run] takes its layer and goes on from it. */
    private fun goOnFrom(prev: GenieRun, run: GenieRun) {
        run.layer.owner = run
        prev.continued = true
        // Its window is the new transition's now: it is never shown for it.
        prev.released = true
        if (brokenRun === prev) brokenRun = null
        // The close the gesture threw home: the card stays clear while it flies.
        if (GenieCard.standIn === prev) GenieCard.standIn = if (run.open) null else run
        // It starts where the genie was drawn: moved onto the card, if it was held.
        val held = if (prev.held && prev.cardTo != null) GenieCard.move(prev, System.nanoTime()) else null
        run.carry = held?.let { prev.shownMove?.then(it) ?: it } ?: prev.shownMove
        run.carryQ0 = -1f
        run.carry?.let { run.trace?.append(" | carried $it") }
        finish(prev, why = "went on in the next transition")
        run.dir = prev.dir
        run.turnFrom = prev.dir
        run.turnStart = System.nanoTime()
        run.easing = false
        if (run.follow && !run.open && prev.held) GenieShape.throwFromCard(run, prev)
        run.layer.raise()
    }

    /** The genie vivo just broke, if the transition starting now goes on from it. */
    fun brokenNow(open: Boolean): GenieRun? = brokenRun?.takeIf {
        // A held open goes on only into the close the gesture throws home.
        it.broken != 0L && !it.continued && alive(it) && !(it.held && open) &&
            (System.nanoTime() - it.broken) / 1_000_000L < if (it.held) GenieCard.HOLD_WAIT_MS else BREAK_WAIT_MS
    }

    /** vivo broke the animation of [run]: the genie stops on its frame, and the next transition goes on from it. */
    fun breakOff(run: GenieRun) {
        run.broken = System.nanoTime()
        brokenRun = run
        later(BREAK_WAIT_MS) { breakOver(run, late = false) }
        run.trace?.append(" | broken at ${run.msAt(run.broken)} ms")
    }

    /** The break's time is up: the window goes back, unless a transition is about to go on from the genie. */
    private fun breakOver(run: GenieRun, late: Boolean) {
        if (!alive(run) || run.continued) return
        if (run.taken && !late) {
            later(BREAK_WAIT_MS) { breakOver(run, late = true) }
            return
        }
        release(run, "break")
        finish(run, why = "broken, nothing went on")
    }

    /** vivo turned the animation of [handle] around; [cleared]: the call went on with its alpha at 0. */
    fun reverse(handle: Int, open: Boolean, leg: VivoTransition.Leg?, cleared: Boolean) {
        val run = live(handle)?.takeIf { !it.released }
        if (run == null) {
            // The genie ended between the reverse call and now: its leg went to SurfaceFlinger clear.
            if (cleared) fadeIn(handle)
            return
        }
        if (run.open == open) return
        val now = System.nanoTime()
        run.open = open
        run.reversals++
        // The rect at the icon may have moved (the launcher finds the icon again for a close).
        val icon = if (open) leg?.start else leg?.target
        if (icon != null && !icon.isEmpty) run.icon.set(icon)
        val springs = leg?.springs.orEmpty()
        val curves = leg?.curves.orEmpty()
        listOf(run.cx, run.cy, run.w, run.h).forEachIndexed { i, channel -> channel.turn(springs.getOrNull(i), curves.getOrNull(i)) }
        run.r?.turn(null, null)
        run.legStart = now
        run.easing = false
        run.turnFrom = run.dir
        run.turnStart = now
        run.landedAtMs = -1L
        run.sfEnded = false
        // Still on the way off the card: it comes back onto the new leg's way from where it is.
        run.carry = run.shownMove
        run.carryQ0 = -1f
        run.cardScaled = false
        // An open that was handing over turns into a close: vivo's reverse brought the alpha to 0 again.
        run.handedOver = false
        run.captureDue = if (open) 0L else Long.MAX_VALUE
        run.trace?.append(" | reverse to ${if (open) "open" else "close"} at ${run.msAt(now)} ms: ${springs.joinToString()}")
        schedule()
    }

    /** SurfaceFlinger's animation of the window is over; the genie may still have to land. */
    fun sfEnd(run: GenieRun) {
        if (run.sfEnded) return
        run.sfEnded = true
        run.sfEndedAt = System.nanoTime()
        // SurfaceFlinger has let go of the window: an open's window must show whatever the genie does.
        if (run.open) release(run, "sf end")
        schedule()
    }

    /** Asks for the next frame. Genie thread. */
    fun schedule() {
        if (framePosted) return
        val choreographer = choreographer ?: Choreographer.getInstance().also { choreographer = it }
        framePosted = true
        choreographer.postFrameCallback(frameCallback)
    }

    /** Draws a frame of [run]. Called by the frame callback, or right away (it then posts no second callback). */
    private fun step(run: GenieRun, frameNanos: Long) {
        if (run.finished) return
        if (run.broken != 0L) {
            stepBroken(run)
            return
        }
        if (run.interrupted) {
            finish(run, why = run.letGo)
            return
        }
        val now = max(frameNanos, run.legStart)
        advance(run, now)
        val frame = run.frame
        val reach = GenieShape.update(run, frame)
        GenieShape.carry(run, frame)
        GenieShape.pictures(run, frame, now)
        if (!run.layer.draw(frame)) {
            // The window is clear at SurfaceFlinger: without the genie it must show. An open's
            // window fades in as it ends ([finish]); a close's is shown where it is.
            if (!run.open) release(run, "draw failed")
            finish(run, why = "draw failed")
            return
        }
        run.shownRect = RectF(frame.rect).apply { offset(frame.shiftX, frame.shiftY) }
        run.frames++
        trace(run, frame, now)
        if (run.open && run.captureDue <= now && !run.capturing && !run.handedOver) capture(run, now)
        val done = (if (run.open) opened(run, reach.least, now) else closed(run, reach.most, now))
            ?: if (run.msAt(now) / run.scale > LONGEST_MS) "timeout" else null
        if (done != null) finish(run, why = done) else schedule()
    }

    /**
     * Broken, the genie's last frame stays for the next transition to go on from (held by the
     * recents gesture, it goes where the gesture's card is). Its timers end it; should they not
     * have, it still goes.
     */
    private fun stepBroken(run: GenieRun) {
        if (run.continued) return
        if ((System.nanoTime() - run.broken) / 1_000_000L > BROKEN_LONGEST_MS) {
            if (GenieCard.standIn === run) GenieCard.completeBack(run, sync = false)
            release(run, "broken too long")
            finish(run, why = "broken too long")
        } else if (run.held && run.cardFrom != null) {
            // No new captures: once the gesture runs, an app may show less for a while (Chrome's
            // page goes for ~100–200 ms). The picture that is fading in still does.
            GenieCard.onCard(run)
            schedule()
        }
    }

    /** The springs of [run] and its turn from one shape to the other, at [now]. */
    private fun advance(run: GenieRun, now: Long) {
        val sinceLeg = (now - run.legStart) / 1_000_000f / run.scale
        // A reversed leg starts with vivo's reverse call, in step with SurfaceFlinger.
        val elapsed = if (run.easing) easeIn(sinceLeg) else sinceLeg + SF_LEAD_MS
        val goal = if (run.open) 1f else 0f
        run.channels.forEach { it.at(goal, elapsed) }
        if (run.turnStart != 0L) {
            val t = smoothstep((now - run.turnStart) / 1_000_000f / TURN_MS)
            run.dir = lerp(run.turnFrom, if (run.open) 0f else 1f, t)
            if (t >= 1f) run.turnStart = 0L
        }
    }

    /** The first leg's clock: from standstill to real time over [EASE_IN_MS], then [EASE_IN_MS] / 2 behind. */
    private fun easeIn(ms: Float) = if (ms < EASE_IN_MS) ms * ms / (2f * EASE_IN_MS) else ms - EASE_IN_MS / 2f

    /**
     * Hands an open over once it looks done: the real window lies above the launcher's, and vivo's
     * alpha spring fades it in over the genie, which stays under it until SurfaceFlinger is done.
     * Returns why the genie ends now, null while it stays.
     */
    private fun opened(run: GenieRun, least: Float, now: Long): String? {
        if (!run.handedOver && (least >= SETTLED || run.released)) {
            run.handedOver = true
            run.handedOverAt = now
            run.handOverMs = run.msAt(now)
            if (!run.released) fadeIn(run.handle)
        }
        if (!run.handedOver) return null
        if (run.released && (!run.sfEnded || (now - run.sfEndedAt) / 1_000_000L >= HANDOVER_TAIL_MS)) return "opened"
        return if ((now - run.handedOverAt) / 1_000_000L >= HANDOVER_LONGEST_MS) "opened, sf still running" else null
    }

    /** Lands a close on its icon. Returns why the genie ends now, null while it stays. */
    private fun closed(run: GenieRun, most: Float, now: Long): String? {
        val sinceStart = run.msAt(now)
        if (run.landedAtMs < 0 && most <= LANDED) run.landedAtMs = sinceStart
        if (!run.sfEnded) return null
        val since = (now - run.sfEndedAt) / 1_000_000L
        val landed = run.landedAtMs >= 0 && since >= LAND_HOLD_MS
        val late = since >= LAND_WAIT_MS && sinceStart / run.scale >= LAND_BY_MS
        return if (landed || late) "closed" else null
    }

    /** The frame just drawn, for the trace: with SurfaceFlinger's progress while it animates the window and vivo has given it a handle. */
    private fun trace(run: GenieRun, frame: GenieFrame, now: Long) {
        val trace = run.trace ?: return
        val sf = if (run.handle >= 0 && !run.sfEnded) runCatching { progressOf?.invoke(null, run.handle) as? Float }.getOrNull() else null
        trace.append(" | ${run.msAt(now)}ms w=%.3f h=%.3f c=%.3f/%.3f s=%.0f/%.0f y=%.0f..%.0f x=%.0f..%.0f sf=%s".format(
            run.w.value, run.h.value, run.cx.value, run.cy.value, frame.shiftX, frame.shiftY,
            frame.rect.top + frame.shiftY, frame.rect.bottom + frame.shiftY, frame.rect.left + frame.shiftX, frame.rect.right + frame.shiftX,
            sf?.let { "%.3f".format(it) }))
    }

    /**
     * A window for an open has come: it is captured in a moment. The app's first frame is still
     * being drawn; a capture now makes SurfaceFlinger wait for it, and the screen stalls.
     */
    fun captureSoon(run: GenieRun) {
        run.captureDue = System.nanoTime() + FIRST_CAPTURE_DELAY_MS * 1_000_000L
    }

    /** Asks for a capture of the app's window; it fades in over the content when it comes. */
    private fun capture(run: GenieRun, now: Long) {
        val leash = run.targets.lastOrNull { it.isValid } ?: return
        run.capturing = true
        run.captureDue = now + CAPTURE_EVERY_MS * 1_000_000L
        val asked = System.nanoTime()
        // Small while the window is small; full size once it nearly fills the screen.
        val scale = if (run.w.value < 0.75f) CAPTURE_SCALE else 1f
        shotHandler.post {
            val shot = runCatching { WindowShots.capture(leash, run.bounds, scale) }.getOrNull()
            val took = (System.nanoTime() - asked) / 1_000_000L
            post {
                run.capturing = false
                run.trace?.append(" | capture ${run.msAt(asked)}ms took ${took}ms ${if (shot == null) "failed" else ""}")
                if (shot == null) return@post
                val first = !run.layer.hasContent
                if (alive(run) && !run.handedOver && run.layer.setContent(shot.buffer, shot.space, fadeIn = !first)) {
                    run.captures++
                    run.captureMs = took
                    run.contentFadeStart = System.nanoTime()
                    // An open with no stand-in showed the splash so far: the window fades in over it.
                    if (first) run.revealStart = run.contentFadeStart
                    // A held genie draws no frames of its own: this one fades in all the same.
                    schedule()
                }
                shot.closeIfOwned()
            }
        }
    }

    /** SurfaceFlinger let go of the window (end, cancel, recents): it shows as it is, from any thread. */
    fun release(run: GenieRun, why: String) {
        if (run.released) return
        run.letGo = why
        // From here on the genie draws no more frames: its last one stays under the window.
        if (run.open && !run.handedOver) run.interrupted = true
        run.released = true
        showTargets(run)
    }

    /** Shows the app's leashes at full alpha, once SurfaceFlinger has stopped animating them. */
    fun showTargets(run: GenieRun) {
        runCatching {
            val show = SurfaceControl.Transaction()
            run.targets.forEach { if (it.isValid) show.setAlpha(it, 1f) }
            show.apply()
        }
    }

    /**
     * Ends the genie of [run]. An open's window is shown (SurfaceFlinger fades it in, or it is set
     * visible if SurfaceFlinger let go of it); a close's window stays clear: it is leaving.
     */
    fun finish(run: GenieRun, why: String) {
        if (run.finished) return
        run.finished = true
        run.shown.countDown()
        if (run.open && !run.released) {
            if (!run.handedOver) fadeIn(run.handle)
            // When SurfaceFlinger ends, the window shows whatever its alpha came to.
            lastOpen = run
        }
        if (active === run) active = null
        if (leaving === run) leaving = null
        GenieCard.genieEnded(run)
        if (run.interrupted) handler.postDelayed({ leaveLayer(run) }, LET_GO_HOLD_MS) else leaveLayer(run)
        if (active == null && leaving == null) {
            handler.removeCallbacks(trimLayers)
            handler.postDelayed(trimLayers, TRIM_IDLE_MS)
        }
        HookDiagnostics.event(AppLaunchMotion.FEATURE, "TRACE", run.summary(why), once = false)
    }

    /** Hides the layer of [run], unless another genie has taken it. */
    private fun leaveLayer(run: GenieRun) {
        val layer = run.layer
        if (layer.owner !== run) return
        layer.hide()
        layer.owner = null
    }

    /** Something failed on the genie thread: the windows show, the genies go. */
    private fun failed(error: Throwable) {
        HookDiagnostics.event(AppLaunchMotion.FEATURE, "CALLBACK_ERROR", error.toString(), error)
        listOfNotNull(leaving, active).forEach { run ->
            runCatching {
                if (run.open) release(run, "error")
                finish(run, why = "error")
            }
        }
    }

    /** No genie for a while: the layers give their buffers and window pictures back (genie thread). */
    private fun trim() {
        if (active != null || leaving != null || brokenRun != null || GenieCard.standIn != null) {
            handler.postDelayed(trimLayers, TRIM_IDLE_MS)
            return
        }
        layers.forEach { if (it.owner == null) it.trim() }
    }
}
