package zrx.zeroxware.applaunch

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.max
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.hierarchy
import zrx.zeroxware.core.requireField
import zrx.zeroxware.core.smoothstep

/**
 * The genie while the recents gesture holds its window. The gesture takes an open over and moves
 * the window itself, as a card: a plain window in place of a half-grown genie. A quick swipe throws
 * that card home a moment later, so the genie stands in for it: the card stays clear and the genie
 * goes along with it ([onCard]), and the close goes on from the genie back into the icon. If no
 * close comes (the finger stays, or the gesture ends elsewhere), the card is given back ([giveBack]).
 */
internal object GenieCard {
    private const val GESTURE_PROCESSOR = "com.android.quickstep.gesture.otheractivity.VivoOtherActivityGestureProcessor"
    /** applyCurrentTaskBounds(springProgress, angle, bounds, appBounds, insets, realInsets, radius, alpha, ...): the alpha. */
    private const val CARD_ALPHA = 7
    /** ... and the rect it puts the window in (`appBounds`, `setCurrentRect`). */
    private const val CARD_RECT = 3
    /** Where the rects (left, top, right, bottom) are in what upSlideInterrupt returns; the card starts from the second. */
    private val INTERRUPT_RECTS = listOf(0, 10)

    /**
     * How long the genie is held for the close the gesture throws home: that comes 60–110 ms later
     * on a quick swipe, up to ~350 ms while another close still flies. Held longer (the finger
     * stays), the card shows.
     */
    const val HOLD_WAIT_MS = 450L
    /**
     * A held genie gives its card back over this long when the finger stays (into the recents): the
     * card comes in over the first [BACK_CARD_PART] of it, the genie, still on the card, fades over
     * the last [BACK_GENIE_PART]. Whichever is on top, there is no see-through moment between them.
     */
    private const val BACK_MS = 220f
    private const val BACK_CARD_PART = 0.55f
    private const val BACK_GENIE_PART = 0.7f
    /** The card's own updates stop this long before [reapplyCard] brings it in instead, ms. */
    private const val CARD_QUIET_MS = 12L
    /**
     * The give-back fade waits for vivo's card to all but stand: a move under this between two of
     * its updates, px, no update for [BACK_SETTLE_QUIET_MS], or [BACK_SETTLE_MS] at most.
     */
    private const val BACK_SETTLE_PX = 4f
    private const val BACK_SETTLE_QUIET_MS = 40L
    private const val BACK_SETTLE_MS = 300L
    /**
     * The given-back genie fits onto vivo's card over this long, ms; the fade may start
     * [BACK_FIT_LEAD_MS] before that, while the genie is still opaque ([BACK_GENIE_PART]).
     */
    private const val BACK_FIT_MS = 180L
    private const val BACK_FIT_LEAD_MS = 50L
    /**
     * A held genie goes along with a card growing from a point once the card has this share of its
     * width; it glides onto where vivo's card from its rect would have taken it over [CARD_CATCH_MS].
     */
    private const val CARD_CATCH = 0.9f
    private const val CARD_CATCH_MS = 110f
    /**
     * The longest the held genie waits for that card, ms: a card going into the recents may never
     * get its width (a genie grown nearly to the screen before the window showed, a card of some
     * 0.7 of it), and the genie would stand still over a hidden card until it is given back.
     */
    private const val CARD_WAIT_MS = 200L

    /**
     * The genie that stands in for the gesture's card: an open the gesture took over, then the
     * close that goes on from it. The card stays clear meanwhile.
     */
    @Volatile var standIn: GenieRun? = null
    /** The card's alpha is ours to clear (the gesture processor's method was found). */
    @Volatile var hooked = false
        private set
    /** The task whose card is clear (the gesture processor's `mHandledTaskId`, once known). */
    @Volatile private var task: Int? = null
    private var taskField: Field? = null
    /** The gesture's last card update, to apply again with its own alpha when the card is given back. */
    private class CardCall(val method: Method, val owner: Any, val args: Array<Any?>, val alpha: Float)
    @Volatile private var lastCard: CardCall? = null
    /** When vivo last moved the card (its own call, not [reapplyCard]). */
    @Volatile private var lastCardAt = 0L
    /** [reapplyCard] is calling vivo's card update: the hook leaves its alpha alone. Main thread. */
    private var reapplying = false
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * `applyCurrentTaskBounds` sets the taken-over window's rect, radius and alpha on each frame
     * (`setTargetAlpha`), on the break spring and after it under the finger.
     */
    fun install(loader: ClassLoader) {
        runCatching {
            val type = HookDiagnostics.findClass(GESTURE_PROCESSOR, false, loader, AppLaunchMotion.FEATURE)
            val float = Float::class.javaPrimitiveType
            val rect = RectF::class.java
            val apply = type.getDeclaredMethod(
                "applyCurrentTaskBounds", float, float, rect, rect, rect, rect, float, float, float, Boolean::class.javaPrimitiveType, rect
            )
            taskField = runCatching { type.requireField("mHandledTaskId") }.getOrNull()
            HookBridge.hookMethod(apply, object : DiagnosticHook(owner = AppLaunchMotion.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (!reapplying) cardMoved(param)
                }
            })
            hooked = true
            hookGestureEnd(type)
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "UNSUPPORTED_SIGNATURE", "recents card: $it") }
    }

    /** vivo is about to move the card: while a genie stands in for it, the card stays clear and the genie goes along. */
    private fun cardMoved(param: MethodHookParam) {
        val run = standIn ?: return
        if (run.finished) {
            if (standIn === run) standIn = null
            return
        }
        val owner = param.thisObject ?: return
        // Only the card of the task the gesture took over.
        val moved = taskField?.let { runCatching { it.getInt(owner) }.getOrNull() }
        val latched = task
        if (latched == null) task = moved else if (moved != null && moved != latched) return
        val alpha = param.args[CARD_ALPHA] as? Float ?: return
        val rect = param.args[CARD_RECT] as? RectF
        // Copied: vivo reuses its rects.
        val args = Array(param.args.size) { i -> (param.args[i] as? RectF)?.let(::RectF) ?: param.args[i] }
        val now = System.nanoTime()
        lastCard = CardCall(param.method as Method, owner, args, alpha)
        lastCardAt = now
        run.trace?.append(" | vivo card ${run.msAt(now)}ms ${rect?.toShortString()}")
        // Clear while the genie stands in for it; coming in while it is given back ([BACK_MS]).
        param.args[CARD_ALPHA] = if (run.backStart != 0L) alpha * backCard(run, now) else 0f
        run.cardCalls++
        // The held genie goes where the card goes, on the next frame.
        if (!run.held || run.continued) return
        if (rect != null && !rect.isEmpty) goWith(run, rect, now)
        GenieStage.post { GenieStage.schedule() }
    }

    /**
     * The held genie goes along with the card, now at [rect]. A gesture that comes before the window
     * showed (~100 ms into the open) gets a card growing from a point at the genie's centre, not
     * from the genie's rect ([handBack]): moved by the card's change from there, the genie would
     * blow up over the screen. It stays where it is until the card has about its width (or for
     * [CARD_WAIT_MS] at most), then glides onto where vivo's card from its rect would have taken it:
     * its width and top, the card's proportions ([move]).
     */
    private fun goWith(run: GenieRun, rect: RectF, now: Long) {
        if (run.cardStart == null) {
            val held = run.cardFrom
            if (held != null && rect.width() < held.width() * CARD_CATCH) {
                if (run.cardWaitedAt == 0L) run.cardWaitedAt = now
                if ((now - run.cardWaitedAt) / 1_000_000L < CARD_WAIT_MS) return
            }
            cardStarts(run, rect, now)
        }
        run.cardTo?.let { last ->
            run.cardStep = maxOf(
                abs(rect.left - last.left), abs(rect.top - last.top),
                abs(rect.right - last.right), abs(rect.bottom - last.bottom),
            )
        }
        run.cardTo = RectF(rect)
    }

    /**
     * `onGestureEndStartAnimation(..., GestureAnimationStrategy, ...)`: the gesture's end animation
     * starts. Home (`HomeAnimationStrategy`) closes through a transition the held genie goes on into;
     * anywhere else (back into the island, `mIsReturnToIsland`; a small window; ...) vivo moves the card
     * on its own, so the card shows right now, before that, and the genie goes.
     */
    private fun hookGestureEnd(type: Class<*>) {
        runCatching {
            val end = type.declaredMethods.first { it.name == "onGestureEndStartAnimation" }
            val strategyAt = end.parameterTypes.indexOfFirst { it.simpleName == "GestureAnimationStrategy" }
            val island = runCatching { type.requireField("mIsReturnToIsland") }.getOrNull()
            HookBridge.hookMethod(end, object : DiagnosticHook(owner = AppLaunchMotion.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    val run = standIn?.takeIf { it.held && !it.continued && !it.finished } ?: return
                    val strategy = param.args.getOrNull(strategyAt)?.javaClass
                    val home = strategy?.hierarchy().orEmpty().any { it.simpleName == "HomeAnimationStrategy" }
                    val toIsland = island?.let { runCatching { it.getBoolean(param.thisObject) }.getOrNull() } == true
                    if (home && !toIsland) return
                    giveBack(run, why = if (toIsland) "to the island" else "to ${strategy?.simpleName}", now = true)
                }
            })
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "UNSUPPORTED_SIGNATURE", "gesture end: $it") }
    }

    /** Puts the genie's rect, as it shows now, into the state vivo hands the recents gesture. */
    fun handBack(run: GenieRun, state: ArrayList<Any?>) {
        val rect = run.shownRect ?: return
        if (rect.isEmpty) return
        run.trace?.append(" | vivo's state ${INTERRUPT_RECTS.filter { it + 3 < state.size }.joinToString { i -> state.subList(i, i + 4).joinToString(",") }}")
        INTERRUPT_RECTS.filter { it + 3 < state.size && state[it] is Float }.forEach { i ->
            state[i] = rect.left
            state[i + 1] = rect.top
            state[i + 2] = rect.right
            state[i + 3] = rect.bottom
        }
        run.trace?.append(" | recents from ${rect.toShortString()}")
    }

    /** The recents gesture took [run] over: the genie keeps its frame and stands in for the card. */
    fun hold(run: GenieRun) {
        run.broken = System.nanoTime()
        run.held = true
        GenieStage.brokenRun = run
        task = null
        lastCard = null
        standIn = run
        // The card starts from the genie's rect ([handBack]): the genie moves as it does from there.
        run.cardFrom = run.shownRect?.let(::RectF)?.takeIf { !it.isEmpty }
        run.cardStart = null
        run.cardWaitedAt = 0L
        run.cardCaught = 0L
        GenieStage.later(HOLD_WAIT_MS) { holdOver(run, late = false) }
        GenieStage.post { GenieStage.schedule() }
        run.trace?.append(" | held by recents at ${run.msAt(run.broken)} ms")
    }

    /** The hold's time is up: the card comes back, unless a close is about to go on from the genie. */
    private fun holdOver(run: GenieRun, late: Boolean) {
        if (!GenieStage.alive(run) || run.continued) return
        if (run.taken && !late) {
            run.trace?.append(" | close on its way")
            GenieStage.later(HOLD_WAIT_MS) { holdOver(run, late = true) }
            return
        }
        giveBack(run)
    }

    /**
     * No close comes for the held genie (the finger stays, or the gesture ends elsewhere): the card
     * shows where it is, the genie goes. [now]: on the main thread, before vivo animates the card on.
     */
    private fun giveBack(run: GenieRun, why: String = "recents, held", now: Boolean = false) {
        if (run.givenBack) {
            // The gesture ends while the card comes in: it shows at once, before vivo animates it on.
            if (now && run.backStart != 0L) completeBack(run, sync = true)
            return
        }
        run.givenBack = true
        if (GenieStage.brokenRun === run) GenieStage.brokenRun = null
        // Still waiting for a card that grew from a point (the finger stopped before it caught up):
        // the genie fits onto where the card last was, not onto the rect it was held at.
        if (run.cardStart == null && run.cardWaitedAt != 0L) {
            (lastCard?.args?.getOrNull(CARD_RECT) as? RectF)?.takeIf { !it.isEmpty }?.let {
                cardStarts(run, it, System.nanoTime())
                run.cardTo = RectF(it)
            }
        }
        if (!now && lastCard != null && run.cardFrom != null && GenieStage.alive(run)) {
            // The finger stays (into the recents): the card comes in under or over the genie, which
            // goes along with it and fades out ([BACK_MS]), instead of their shapes swapping in one
            // frame. vivo is usually still moving the card into the recents then, and the genie
            // follows a frame behind: the fade waits until the card all but stands ([onCard]), or no
            // longer than [BACK_SETTLE_MS], so the two do not show side by side.
            run.backWhy = why
            run.backAsked = System.nanoTime()
            run.backStart = run.backAsked + BACK_SETTLE_MS * 1_000_000L
            run.trace?.append(" | card back after ${run.cardCalls} updates ($why), fading")
            GenieStage.post { GenieStage.schedule() }
            return
        }
        if (standIn === run) standIn = null
        // The gesture may not move the card again (the finger is still): its last update goes again,
        // with its own alpha.
        lastCard?.let { call ->
            lastCard = null
            if (now) reapplyCard(1f, call) else mainHandler.post { reapplyCard(1f, call) }
        }
        run.trace?.append(" | card back after ${run.cardCalls} updates ($why)")
        end(run, why, fromMain = now)
    }

    /** How far the given-back card has come in ([BACK_MS]): over the first part of it. */
    private fun backCard(run: GenieRun, now: Long) = smoothstep(backShare(run, now) / BACK_CARD_PART)

    /** How much of the genie still shows over the given-back card: it fades over the last part. */
    private fun backGenie(run: GenieRun, now: Long) = 1f - smoothstep((backShare(run, now) - (1f - BACK_GENIE_PART)) / BACK_GENIE_PART)

    private fun backShare(run: GenieRun, now: Long) = (now - run.backStart) / 1_000_000f / BACK_MS

    /** vivo's last card update again, at [share] of its own alpha (main thread). */
    private fun reapplyCard(share: Float, card: CardCall? = lastCard) {
        val call = card ?: return
        reapplying = true
        try {
            call.args[CARD_ALPHA] = call.alpha * share
            call.method.invoke(call.owner, *call.args)
        } catch (e: Throwable) {
            HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "card back: $e")
        } finally {
            reapplying = false
        }
    }

    /**
     * The card is all in: it shows at its own alpha, the genie goes. [sync]: on the main thread
     * (the gesture ends, vivo animates the card on right after); otherwise on the genie thread.
     */
    fun completeBack(run: GenieRun, sync: Boolean) {
        if (run.backDone) return
        run.backDone = true
        if (standIn === run) standIn = null
        val back = {
            reapplyCard(1f)
            lastCard = null
        }
        if (sync) back() else mainHandler.post { back() }
        run.trace?.append(" | card in at ${run.ageMs} ms")
        end(run, run.backWhy, fromMain = sync)
    }

    /** The genie goes with its card shown, unless a transition went on from it. */
    private fun end(run: GenieRun, why: String, fromMain: Boolean) {
        val end = {
            if (GenieStage.alive(run) && !run.continued) {
                GenieStage.release(run, "recents")
                GenieStage.finish(run, why)
            }
        }
        if (fromMain) GenieStage.post(end) else end()
    }

    /** [run] ended, maybe while its card came in (the next transition took over): the card shows in full. */
    fun genieEnded(run: GenieRun) {
        if (standIn === run) standIn = null
        if (run.backStart == 0L || run.backDone) return
        run.backDone = true
        val call = lastCard
        mainHandler.post { if (lastCard === call) reapplyCard(1f, call) }
    }

    /**
     * The held genie goes along with the card from [rect] on. After waiting for a card that grew
     * from a point, from the genie's own width and top in the card's proportions, gliding there
     * over [CARD_CATCH_MS] from [at].
     */
    private fun cardStarts(run: GenieRun, rect: RectF, at: Long) {
        val held = run.cardFrom
        run.cardStart = if (held != null && run.cardWaitedAt != 0L) {
            run.cardCaught = at
            RectF(held.left, held.top, held.right, held.top + held.width() * rect.height() / max(1f, rect.width()))
        } else RectF(rect)
        run.trace?.append(" | card caught up at ${run.msAt(at)}ms")
    }

    /**
     * Where the held genie goes with the card at [now]: as the card has moved and grown since
     * [GenieRun.cardStart]. After a card that grew from a point caught up, it glides into that over
     * [CARD_CATCH_MS] from where it waited. Null before the genie was held.
     */
    fun move(run: GenieRun, now: Long): GenieMove? {
        val from = run.cardStart ?: run.cardFrom ?: return null
        val move = GenieMove.of(from, run.cardTo ?: from)
        return if (run.cardCaught == 0L) move else move.part(smoothstep((now - run.cardCaught) / 1_000_000f / CARD_CATCH_MS))
    }

    /**
     * Draws the held genie on the gesture's card: its frame moved from the rect it was held at to
     * the card's. Its pictures go on fading (captures still come).
     */
    fun onCard(run: GenieRun) {
        val now = System.nanoTime()
        val move = move(run, now) ?: return
        val to = run.cardTo ?: run.cardStart ?: run.cardFrom ?: return
        val held = run.frame
        GenieShape.pictures(run, held, now)
        val fit = if (run.backAsked != 0L) smoothstep((now - run.backAsked) / 1_000_000f / BACK_FIT_MS) else 0f
        if (fit > 0f) fitOnto(run, move, to, fit) else GenieShape.moveFrame(held, run.moved, move)
        run.layer.draw(run.moved)
        if (run.backStart != 0L && !run.backDone) fadeToCard(run)
        run.trace?.let { trace ->
            val m = run.moved
            trace.append(" | card ${run.ageMs}ms y=%.0f..%.0f x=%.0f..%.0f".format(
                m.rect.top + m.shiftY, m.rect.bottom + m.shiftY, m.rect.left + m.shiftX, m.rect.right + m.shiftX))
        }
    }

    /**
     * A genie that is given back keeps its own proportions on the card ([GenieRun.cardStart]), a few
     * per cent shorter than vivo's card, and still bends toward the icon (narrower at that end);
     * their pictures would show side by side as one fades into the other. It first straightens into
     * the full window's rect and fits onto the card at [to] (no close can go on from it any more),
     * its picture stretching with it as the card's does: [fit] of the way from [move] so far.
     */
    private fun fitOnto(run: GenieRun, move: GenieMove, to: RectF, fit: Float) {
        val held = run.frame
        val window = RectF(
            held.centerX - held.fullHalf + held.shiftX, held.rect.top + held.shiftY,
            held.centerX + held.fullHalf + held.shiftX, held.rect.bottom + held.shiftY
        )
        val exact = GenieMove.of(window, to)
        GenieShape.moveFrame(held, run.moved, GenieMove(
            move.sx + (exact.sx - move.sx) * fit, move.sy + (exact.sy - move.sy) * fit,
            move.bx + (exact.bx - move.bx) * fit, move.by + (exact.by - move.by) * fit
        ))
        run.moved.apply {
            q += (1f - q) * fit
            lead += (1f - lead) * fit
            lag += (1f - lag) * fit
            bend += (1f - bend) * fit
            perspective *= 1f - fit
        }
    }

    /**
     * Giving the card back: the genie fades on it, the card comes in (with the finger still, vivo
     * sends no updates: its last one goes again at the alpha so far).
     */
    private fun fadeToCard(run: GenieRun) {
        val now = System.nanoTime()
        val fitted = (now - run.backAsked) / 1_000_000L >= BACK_FIT_MS - BACK_FIT_LEAD_MS
        val settled = run.cardStep < BACK_SETTLE_PX || (now - lastCardAt) / 1_000_000L >= BACK_SETTLE_QUIET_MS
        if (run.backStart > now && fitted && settled) {
            run.backStart = now
            run.trace?.append(" | fade from ${run.msAt(now)} ms (card step %.1f px)".format(run.cardStep))
        }
        run.layer.show(backGenie(run, now))
        if ((now - lastCardAt) / 1_000_000L >= CARD_QUIET_MS) {
            val share = backCard(run, now)
            mainHandler.post { if (!run.backDone) reapplyCard(share) }
        }
        if (backShare(run, now) >= 1f) completeBack(run, sync = false)
    }
}
