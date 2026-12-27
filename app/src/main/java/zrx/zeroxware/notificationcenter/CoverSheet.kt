package zrx.zeroxware.notificationcenter

import android.content.Context
import android.content.res.Configuration
import android.graphics.Matrix
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.smoothstep
import zrx.zeroxware.glass.SystemGlass

/**
 * The notification center as iOS 27's cover sheet: pulling down from the top over an unlocked
 * phone lowers the lock screen like a pane of glass.
 *
 * While it moves the whole sheet is glass ([SheetPane]): the app stays visible through it, bent at
 * its edges, and its bottom edge follows the finger; the date, a clock ([SheetClock]) and the
 * notifications ([SheetList], [SheetCards]) ride on it. Let go, it settles open or flies back up by
 * distance and speed; open, the lock screen wallpaper comes in behind it ([SheetWall], [WallFade]).
 * A swipe up that starts off the notifications ([SheetTouch]) or at the very bottom edge
 * ([SheetEdge]) takes it back up under the finger, and once it is on its way out the screen beneath
 * comes back as after an unlock ([SheetExit]). It can also look like the lock screen itself
 * ([SheetLock]). Swiping sideways to vivo's control center and back, it goes with vivo's panel
 * ([ControlCenter]).
 *
 * vivo's notification center is opened by a drag of only 40 dp (`mVivoMaxDragDistance`), after
 * which the panel is fully expanded and its blur fades in by a spring
 * (`VivoPanelViewController.updateBackgroundAlpha`). That is left as it is: the panel is open
 * early, and what is shown of it is up to the sheet. The sheet is the panel view
 * (`notification_panel`) moved by its animation matrix, a RenderNode transform of its own that vivo
 * never writes (vivo moves the panel sideways by translation), plus views added to the panel holder
 * (the pane and the anime clock below the panel) and the wallpaper in a window of its own behind
 * the shade's.
 *
 * The finger is vivo's own tracking ([VivoPanel]). An upward drag on the open sheet reaches vivo as
 * a falling drag height, which would collapse the panel after 80 dp with the sheet still on screen:
 * while the sheet is open such heights are kept at the maximum and the sheet follows the finger
 * instead; once it is up, the panel is collapsed at once. When vivo closes the panel on its own
 * (home, back, a notification opened), its falling blur progress takes the sheet up with it.
 */
internal object CoverSheet {
    /** The feature every part of the sheet logs under and is switched off by. */
    const val FEATURE = "CoverSheet"

    const val SETTING = "zeroxware_cover_sheet"
    /** The sheet stays glass once it settles: no wallpaper fades in. */
    const val GLASS_ONLY = "zeroxware_cover_sheet_glass"
    /** The lock screen's anime clock on the sheet instead of the big clock. */
    const val ANIME = "zeroxware_cover_sheet_anime"
    /** Swiped away over its wallpaper, the sheet leaves as vivo's lock screen does after an unlock ([SheetExit]); on by default. */
    const val UNLOCK = "zeroxware_cover_sheet_unlock"
    const val IMPACT = "zeroxware_cover_sheet_impact"
    const val IMPACT_STYLE = "zeroxware_cover_sheet_impact_style"
    const val SHATTER = 0
    const val EXPLOSION = 1
    /** Size of the sheet's clock (the big one or the anime one), percent; a bigger one moves the list down. */
    const val CLOCK_SCALE = "zeroxware_cover_sheet_clock_scale"
    const val CLOCK_SCALE_DEFAULT = 100
    val CLOCK_SCALES = 60..150
    val CLOCK_SCALES_TYPED = 10..TYPED_MAX
    /**
     * The landscape sheet: the clock over the list in the middle ([CLOCK_MIDDLE]), or the clock
     * with vivo's lock screen widgets under it in the left or right half of the screen and the
     * list in the other half ([CLOCK_LEFT], [CLOCK_RIGHT]).
     */
    const val LANDSCAPE = "zeroxware_cover_sheet_landscape"
    const val CLOCK_MIDDLE = 0
    const val CLOCK_LEFT = 1
    const val CLOCK_RIGHT = 2

    private const val SHADE_WINDOW = "com.android.systemui.shade.NotificationShadeWindowView"
    private const val STACK_ID = "notification_stack_scroller"
    /** `setPanelViewState` once vivo's panel is fully collapsed. */
    private const val COLLAPSED = 0

    /** A finger starting below this (a swipe passed on from the launcher) counts as starting here. */
    private const val TOP_ZONE_DP = 48f
    /**
     * vivo's panel comes only past the touch slop, the finger already over the status bar's middle:
     * the pane's edge starts at the top of the screen all the same and catches up with the finger
     * over this many times that way ([edge]).
     */
    private const val CATCH_UP = 3f
    /** Let go past this share of the screen (or flung down) a sheet pulled down opens; above the other one a sheet pulled up closes. */
    private const val OPEN_SHARE = 0.28f
    private const val CLOSE_SHARE = 0.78f
    /** Release speed that decides on its own, px/s. */
    private const val FLING_PX_S = 900f
    // A hard throw needs both a fast release and sustained travel, not a spike in the last frame.
    private const val IMPACT_DP_S = 5400f
    private const val IMPACT_AVERAGE_DP_S = 4200f
    private const val IMPACT_TRAVEL_DP = 120f
    /**
     * Spring: response and damping of the settle. Critically damped, and let go towards open no
     * faster than it can stop at the bottom ([settle]): an overshoot would show as the
     * notifications coming back up at the end.
     */
    private const val RESPONSE_S = 0.42f
    private const val DAMPING = 1f
    /** Settled open once this close (px) to the bottom: the last step is never seen. */
    private const val SNAP_PX = 0.5f
    /** The list's first row (a card, the player) starts here under a clock at 100 %, dp. */
    private const val FIRST_ROW_DP = 166f

    private enum class Phase { IDLE, OPEN_DRAG, OPEN, CLOSE_DRAG, SETTLE }

    private val installed = AtomicBoolean(false)
    private var phase = Phase.IDLE
    /** Sheet position: 0 = above the screen, 1 = down. */
    private var s = 0f
    /** In sheets per second. */
    private var velocity = 0f
    private var target = 0f
    /** Raw y of the finger with the sheet at 0 (pulled down) or at 1 (pulled up). */
    private var anchor = 0f
    /** How far the finger was from [anchor] as the pull began, px; 0: the pane's edge is at the finger ([edge]). */
    private var pullFrom = 0f
    /** This pull has opened vivo's panel: it is kept open until the finger leaves ([holdPull]). */
    private var pulledOpen = false
    private var pullStarted = 0L
    private var impactPending = false
    private var lastFrame = 0L
    private val samples = ArrayDeque<Pair<Long, Float>>()
    /** The finger of a swipe the sheet took from vivo, raw y; NaN when there is none. */
    private var own = Float.NaN
    /** An app is opening over the sheet ([closeForApp]): it goes away at the let-go whatever its speed. */
    private var forceClose = false
    private val fade = WallFade(::glassOnly)
    /** The panel carries the sheet's animation matrix. */
    private var panelMoved = false
    private val matrix = Matrix()
    /** vivo went on to the control center: the sheet fades out with its panel, then is gone. */
    private var leaving = false
    /** The screen beneath was brought back for this way out ([SheetExit]); cleared when the sheet settles open again. */
    private var exitPlayed = false
    /** This sheet looks like the lock screen ([SheetLock]); decided as it comes. */
    var lockLook = false
        private set

    private var panelView: WeakReference<View>? = null
    private var listView: WeakReference<ViewGroup>? = null
    private var wallView: WeakReference<SheetWall>? = null
    private var paneView: WeakReference<SheetPane>? = null

    private val frame = Choreographer.FrameCallback { step(it) }

    /** The sheet is on screen, all of it or a part. */
    val showing get() = phase != Phase.IDLE
    /** vivo's panel and its notification list, once the sheet has shown over them. */
    val panel: View? get() = panelView?.get()
    val list: ViewGroup? get() = listView?.get()

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        SystemUiAccess.loader = loader
        val controller = HookDiagnostics.findClass(VivoPanel.CONTROLLER, false, loader)
        hookProgress(controller, loader)
        hookDragHeight(controller)
        hookPanelState(loader)
        ControlCenter.install(loader)
        hookTouches(loader)
        SheetList.install(loader, VivoPanel::barState)
        SheetLockList.install(loader)
        // A frame of a live wallpaper may come once the sheet is down already.
        SheetWallpaper.onChanged = { wallView?.get()?.postInvalidate() }
        SheetCards.install(loader)
        SheetClearAll.install(loader)
        SheetExit.install(loader)
        HookDiagnostics.event(FEATURE, "REGISTERED", "panel progress, drag height, holder blur and impact styles")
    }

    /**
     * Before vivo applies its blur progress: the sheet is in place (and the holder blur held at 0)
     * in the very frame the panel starts to show.
     */
    private fun hookProgress(controller: Class<*>, loader: ClassLoader) {
        HookBridge.hookMethod(controller.diagnosticMethod("updateBackgroundAlpha", Float::class.javaPrimitiveType), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val value = param.args[0] as? Float ?: return
                val changed = value != VivoPanel.progress
                VivoPanel.progress = value
                if (!VivoPanel.isOf(param.thisObject)) {
                    VivoPanel.attach(param.thisObject, loader)
                    HookDiagnostics.currentApplication()?.let(SheetWallpaper::watch)
                    SheetImpact.prepare()
                }
                if (phase == Phase.IDLE) {
                    if (value > 0f && SettingCache.on(SETTING)) begin()
                } else if (changed || phase != Phase.OPEN) {
                    // Open and at rest, the same value again changes nothing.
                    schedule()
                }
            }
        })
    }

    private fun hookDragHeight(controller: Class<*>) {
        HookBridge.hookMethod(controller.diagnosticMethod("updateDragHeight", Float::class.javaPrimitiveType), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!showing) return
                val wanted = param.args[0] as? Float ?: return
                val most = VivoPanel.mostDrag() ?: return
                if (phase == Phase.OPEN_DRAG) {
                    if (holdPull(wanted, most)) param.args[0] = most
                    return
                }
                if (phase != Phase.CLOSE_DRAG && phase != Phase.OPEN && !(phase == Phase.SETTLE && target == 1f)) return
                if (wanted >= most - 0.5f || VivoPanel.fingerFrom() <= 0f) return
                // An upward drag on the open sheet: the sheet follows the finger, vivo stays open.
                if (phase != Phase.CLOSE_DRAG) pullUpFrom(VivoPanel.finger())
                param.args[0] = most
            }
        })
    }

    /**
     * A pull that goes back up with the finger still down: vivo would take its panel away (the rows
     * at once, the panel and the pane with it) as the finger is back near where it started. Once
     * the pull has opened it the panel stays open (true), the sheet goes up under the finger to
     * nothing, and what becomes of it is decided as the finger leaves.
     */
    private fun holdPull(wanted: Float, most: Float): Boolean {
        if (wanted >= most - 0.5f) {
            pulledOpen = true
            return false
        }
        return pulledOpen && VivoPanel.fingerFrom() > 0f
    }

    /** vivo says when the panel is fully collapsed, also when it is hidden at once (no blur update then). */
    private fun hookPanelState(loader: ClassLoader) {
        HookDiagnostics.optional(FEATURE, "panel state") {
            val state = HookDiagnostics.findClass(VivoPanel.HOLDER_STATE, false, loader)
            HookBridge.hookMethod(state.diagnosticMethod("setPanelViewState", Int::class.javaPrimitiveType), object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    if (!showing) return
                    leaving = param.args[0] == COLLAPSED
                    // Let go towards the control center, vivo still fades its panel out.
                    if (leaving && panel?.let(ControlCenter::sliding) != true) reset() else schedule()
                }
            })
        }
    }

    private fun hookTouches(loader: ClassLoader) {
        HookDiagnostics.optional(FEATURE, "shade window touches") {
            val window = HookDiagnostics.findClass(SHADE_WINDOW, false, loader)
            HookBridge.hookMethod(window.diagnosticMethod("dispatchTouchEvent", MotionEvent::class.java), object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: return
                    val event = param.args[0] as? MotionEvent ?: return
                    SheetTouch.dispatch(view, event)?.let { param.result = it }
                }
            })
        }
    }

    fun landscape(view: View) = view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** No wallpaper on the sheet: the lock screen look always has one. */
    private fun glassOnly() = !lockLook && SettingCache.on(GLASS_ONLY)

    private fun fingerDown() = hasFinger || VivoPanel.fingerFrom() > 0f

    private fun finger() = if (hasFinger) own else VivoPanel.finger()

    /**
     * Where the pane's bottom edge is for a finger [y] px from [anchor]: at the top of the screen as
     * the pull begins ([pullFrom]), at the finger a while further down. It goes by the finger's
     * place alone, so on the way back up the edge is gone as smoothly as it came.
     */
    private fun edge(y: Float): Float {
        if (pullFrom <= 0f) return y
        return (y - pullFrom * (1f - smoothstep((y - pullFrom) / (pullFrom * CATCH_UP)))).coerceAtLeast(0f)
    }

    /** The panel starts to open over an unlocked phone. */
    private fun begin() {
        if (VivoPanel.barState() != VivoPanel.SHADE) return
        val panel = VivoPanel.view ?: return
        if (!prepare(panel)) return
        SheetImpact.prepare()
        // An app still zooming in from the last sheet is put in place under the new one.
        SheetExit.stop()
        samples.clear()
        velocity = 0f
        s = 0f
        fade.set(whole = false)
        leaving = false
        exitPlayed = false
        val density = panel.resources.displayMetrics.density
        if (VivoPanel.switchingSideways()) {
            // Back from the control center: the sheet comes in from the side with vivo's panel, already down.
            phase = Phase.OPEN
            s = 1f
            fade.set(whole = !glassOnly())
        } else if (fingerDown()) {
            phase = Phase.OPEN_DRAG
            val down = VivoPanel.fingerFrom()
            anchor = down - min(down, TOP_ZONE_DP * density)
            pullFrom = max(0f, finger() - anchor)
            pullStarted = SystemClock.uptimeMillis()
            pulledOpen = false
            VivoPanel.stillList()
        } else {
            settle(1f)
        }
        SheetCards.onSheet(true, shellGlass = !lockLook)
        SheetClearAll.onSheet(true)
        SystemGlass.sheet(true)
        list?.let(::showList)
        SheetBarClock.show(panel, lockLook)
        SheetEdge.start(panel)
        // In place before this frame draws: the panel and the sheet never show at full size first.
        val height = panel.height.toFloat()
        if (height > 0f) {
            if (phase == Phase.OPEN_DRAG) s = (edge(finger() - anchor) / height).coerceIn(0f, 1f)
            apply(panel, height)
        }
        schedule()
        HookDiagnostics.applied(FEATURE, "sheet opening (finger=${phase == Phase.OPEN_DRAG})")
    }

    /** vivo's [list] takes its place on the sheet: under the clock, beside it, or where the lock screen has it. */
    private fun showList(list: ViewGroup) {
        val metrics = list.resources.displayMetrics
        val density = metrics.density
        when {
            lockLook -> SheetList.show(list, 0, SheetLockList::padding)
            SheetClock.beside -> {
                // vivo's clear all cross stands in the way of either half; before the list, which keeps room for it.
                ClearAllButton.sheet(true)
                // The other half: its first row level with the clock's top, the clock not over it, its
                // rows' middle level with that of the clock and the widgets under it.
                val width = metrics.widthPixels
                SheetList.beside(list, width / 2, width * (if (SheetClock.side == CLOCK_LEFT) 0.75f else 0.25f))
                val top = SheetClock.TOP_DP * density
                val bottom = metrics.heightPixels - SheetClock.BOTTOM_DP * density
                SheetList.show(list, top.toInt(), exact = true, middle = (top + bottom) / 2f)
            }
            else -> SheetList.show(list, (FIRST_ROW_DP * density).toInt() + SheetClock.growth(metrics))
        }
    }

    /**
     * Finds vivo's views and adds the sheet's own once: the glass pane under the panel in the panel
     * holder, the wallpaper in a window of its own ([SheetWall.open]). Everything is placed off
     * screen, the wallpaper unseen, before it is shown ([begin]).
     */
    private fun prepare(panel: View): Boolean {
        panelView = WeakReference(panel)
        val holder = panel.parent as? ViewGroup ?: return false
        if (paneView?.get()?.parent !== holder) {
            paneView?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
            val full = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            paneView = WeakReference(SheetPane(holder.context).also { holder.addView(it, 0, full) })
        }
        // Added again once the system has taken the window away (its view then has no parent).
        if (wallView?.get()?.parent == null) wallView = SheetWall.open(holder.context)?.let(::WeakReference)
        ControlCenter.find(holder)
        wallView?.get()?.let {
            it.alpha = 0f
            it.visibility = View.GONE
        }
        paneView?.get()?.let {
            it.translationY = -panel.height.toFloat() - it.extra
            it.visibility = View.VISIBLE
            holder.place(it, 0)
            it.invalidate() // the clock it draws may have been switched for the anime one
        }
        // Found on an earlier opening and still in this panel: no walk over its views.
        if (list?.isWithin(panel) != true) {
            listView = (panel.findNamed(STACK_ID) as? ViewGroup)?.let(::WeakReference)
            if (listView == null) HookDiagnostics.event(FEATURE, "NOT_FOUND", "notification list")
        }
        SheetTitles.take(panel)
        // vivo lays its lock screen out upright only: in landscape its views would stand where they
        // stand upright (the clock and widgets in a corner, the list below the screen), so the sheet is its own.
        lockLook = SheetLock.on() && !landscape(panel) && SheetLock.prepare(panel, holder, list)
        if (!glassOnly()) SheetWallpaper.load(holder.context)
        SheetClock.prepare(panel, holder, own = !lockLook)
        SheetTitles.guard(panel)
        return true
    }

    /** Before every draw of the shade window while the sheet is on ([SheetTitles.guard]). */
    fun beforeDraw() {
        if (!showing) return
        SheetTitles.hide()
        SheetList.beforeDraw()
        SheetLock.beforeDraw()
        clockFollowsList()
    }

    private fun clockFollowsList() {
        if (!SheetClock.followList()) return
        paneView?.get()?.clockMoved()
        val panel = panel ?: return
        SheetClock.place(panel, offset(panel.height.toFloat()), ControlCenter.fade(panel))
    }

    /** vivo starts or ends its sideways switch; [back]: to its panel. */
    fun panelSlides(back: Boolean) {
        if (!showing) return
        cancelImpact()
        if (back) leaving = false
        schedule()
    }

    private fun settle(to: Float) {
        phase = Phase.SETTLE
        target = to
        if (to == 1f) {
            // Critically damped, a spring no faster than this comes to rest at the bottom without
            // passing it: a pull that reached the bottom stops there, a quick one lands softly.
            if (!impactPending) velocity = min(velocity, omega() * max(0f, 1f - s))
            VivoPanel.keepOpen()
            exitPlayed = false
        }
    }

    private fun omega(): Float = (2.0 * Math.PI / RESPONSE_S).toFloat()

    /**
     * Swiped away at [speed] (px/s): the screen beneath comes back as after an unlock, once per
     * way out, and only from over the wallpaper, which hides it as it is set up (over the bare
     * glass the app would be seen jumping).
     */
    private fun leave(context: Context, speed: Float) {
        if (exitPlayed || !fade.any || glassOnly() || SettingCache.int(UNLOCK, 1) != 1) return
        exitPlayed = true
        SheetExit.play(context, speed)
    }

    private fun schedule() {
        Choreographer.getInstance().removeFrameCallback(frame)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun step(now: Long) {
        val panel = panel
        if (panel == null || !panel.isAttachedToWindow || !panel.isShown ||
            VivoPanel.barState() != VivoPanel.SHADE || !SettingCache.on(SETTING)
        ) {
            reset()
            return
        }
        val dt = if (lastFrame == 0L) 1f / 60f else ((now - lastFrame) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrame = now
        val height = panel.height.toFloat().takeIf { it > 0f } ?: return reset()
        val sideways = ControlCenter.sliding(panel)
        val goesOn = if (leaving) sideways || gone() else {
            val down = fingerDown()
            if (down) sample(finger())
            when (phase) {
                Phase.OPEN_DRAG -> pullDown(down, height, panel)
                Phase.CLOSE_DRAG -> pullUp(down, height, dt, panel.context)
                Phase.OPEN -> stayOpen(sideways, dt) ?: return apply(panel, height)
                Phase.SETTLE -> settleStep(panel, height, dt)
                Phase.IDLE -> false
            }
        }
        if (!goesOn) return
        apply(panel, height)
        schedule()
    }

    /*
     * One frame of each phase: moves [s], picks the next phase; false when the sheet is gone.
     */

    private fun gone(): Boolean {
        reset()
        return false
    }

    private fun pullDown(down: Boolean, height: Float, panel: View): Boolean {
        if (down) {
            s = (edge(finger() - anchor) / height).coerceIn(0f, 1f)
        } else {
            val speed = fingerSpeed()
            impactPending = hardThrow(speed, panel.resources.displayMetrics.density) && SettingCache.on(IMPACT)
            velocity = speed / height
            settle(if (speed > FLING_PX_S || (s > OPEN_SHARE && speed > -FLING_PX_S)) 1f else 0f)
        }
        // vivo gave up on the panel (the drag went to the control center, or was cancelled).
        return down || VivoPanel.progress > 0f || s >= 0.02f || gone()
    }

    private fun hardThrow(speed: Float, density: Float): Boolean {
        if (pullStarted == 0L || speed < IMPACT_DP_S * density) return false
        val (end, y) = samples.lastOrNull() ?: return false
        val travel = (y - anchor - pullFrom) / density
        val elapsed = end - pullStarted
        return elapsed > 0 && travel >= IMPACT_TRAVEL_DP && travel * 1000f >= IMPACT_AVERAGE_DP_S * elapsed
    }

    private fun pullUp(down: Boolean, height: Float, dt: Float, context: Context): Boolean {
        if (down) {
            s = (1f - (anchor - finger()) / height).coerceIn(0f, 1f)
        } else {
            val speed = fingerSpeed()
            velocity = speed / height
            val closes = forceClose || speed < -FLING_PX_S || (s < CLOSE_SHARE && speed < FLING_PX_S)
            settle(if (closes) 0f else 1f)
            // An app opening over the sheet is no unlock: the screen beneath does not come back.
            if (closes && !forceClose) leave(context, speed)
            forceClose = false
        }
        fade.goUp(dt, gone = false)
        return true
    }

    /** Null at rest: no frames until something changes. */
    private fun stayOpen(sideways: Boolean, dt: Float): Boolean? {
        s = 1f
        if (!sideways && vivoCloses()) {
            cancelImpact()
            s = min(s, VivoPanel.progress)
            if (VivoPanel.progress <= 0.001f) return gone()
            fade.goUp(dt, gone = true)
            return true
        }
        return if (fade.comeIn(dt) || sideways) true else null
    }

    private fun settleStep(panel: View, height: Float, dt: Float): Boolean {
        // Keep the throw's momentum all the way to contact. A spring would brake before the hit.
        if (impactPending) s = min(1f, s + velocity * dt) else springStep(dt)
        if (target == 0f) {
            if (vivoCloses()) s = min(s, VivoPanel.progress)
            fade.goUp(dt, gone = true)
        } else {
            fade.comeIn(dt)
        }
        val there = if (target == 1f) abs(1f - s) * height < SNAP_PX else abs(s) < 0.0015f && abs(velocity) < 0.02f
        if (!there) return true
        s = target
        if (target == 1f) {
            phase = Phase.OPEN
            if (impactPending) {
                impactPending = false
                velocity = 0f
                if (!ControlCenter.sliding(panel) && !VivoPanel.collapsing() && SettingCache.on(IMPACT)) {
                    SheetImpact.play(panel.rootView)
                }
            }
            return true
        }
        apply(panel, height)
        VivoPanel.collapse()
        return gone()
    }

    // A hard throw can land before vivo's opening blur catches up. A real collapse still wins.
    private fun vivoCloses() = VivoPanel.collapsing() || (VivoPanel.progress < VivoPanel.OPEN && !SheetImpact.playing)

    /** One step of a damped spring towards [target]. */
    private fun springStep(dt: Float) {
        val omega = omega()
        var left = dt
        while (left > 0f) {
            val h = min(left, 1f / 240f)
            val accel = -omega * omega * (s - target) - 2f * DAMPING * omega * velocity
            velocity += accel * h
            s += velocity * h
            left -= h
        }
        s = s.coerceIn(-0.02f, 1f)
    }

    private fun sample(y: Float) {
        samples.addLast(SystemClock.uptimeMillis() to y)
        while (samples.size > 6) samples.removeFirst()
    }

    /** Finger speed over the last samples, px/s, positive downwards. */
    private fun fingerSpeed(): Float {
        if (samples.size < 2) return 0f
        val (t0, y0) = samples.first()
        val (t1, y1) = samples.last()
        val ms = (t1 - t0).coerceAtLeast(1L)
        return (y1 - y0) * 1000f / ms
    }

    /** How far from its place the sheet is, px: below zero, above the screen. */
    private fun offset(height: Float) = -(1f - s.coerceIn(0f, 1.02f)) * height

    /** Places the sheet: its bottom edge at [s] of the screen. */
    private fun apply(panel: View, height: Float) {
        val offset = offset(height)
        val moved = offset != 0f
        // Every call invalidates the panel: none while it stays in place.
        if (moved || panelMoved) {
            matrix.setTranslate(0f, offset)
            panel.setAnimationMatrix(if (moved) matrix else null)
            panelMoved = moved
        }
        // vivo's sideways switch moves the panel, fades its content and shrinks it: the sheet's own views go along.
        val left = ControlCenter.fade(panel)
        wallView?.get()?.let {
            it.alpha = fade.shown * left
            val visible = if (it.alpha > 0f) View.VISIBLE else View.GONE
            if (it.visibility != visible) it.visibility = visible
            it.followSideways(panel, 0f)
            it.setSharp(fade.sharp)
        }
        paneView?.get()?.let {
            it.translationY = offset - it.extra
            it.followSideways(panel, -it.extra.toFloat())
            it.setLook(fade.shown, fade.frost, left)
        }
        SheetLock.apply(panel, offset, left)
        SheetClock.place(panel, offset, left)
        SheetBarClock.fade(left)
        // The lock screen's status bar comes with the sheet: its carrier label in place of the time.
        SheetBarClock.lock(if (lockLook) s.coerceIn(0f, 1f) else 0f)
        ControlCenter.blurFollows(panel)
    }

    /*
     * The finger of a swipe the sheet took from vivo ([SheetTouch], [SheetEdge], [SheetTools]).
     */

    val hasFinger get() = !own.isNaN()

    /** Open, or let go and on its way down: a swipe up from off the cards (iOS's home bar) takes it back up. */
    fun openOrOpening() = (phase == Phase.OPEN && s >= 1f) || (phase == Phase.SETTLE && target == 1f)

    /**
     * A finger down at raw [y] on a sheet flying up over the still open panel catches it: the
     * whole touch is the sheet's (vivo does not track a new touch here), which follows it again.
     * False for any other touch.
     */
    fun catchGoingUp(y: Float): Boolean {
        val height = panel?.height?.toFloat() ?: 0f
        if (phase != Phase.SETTLE || target != 0f || VivoPanel.progress < VivoPanel.OPEN || height <= 0f) return false
        own = y
        phase = Phase.OPEN_DRAG
        pullStarted = 0L
        anchor = y - s * height
        pullFrom = 0f
        pulledOpen = true
        velocity = 0f
        samples.clear()
        schedule()
        return true
    }

    /** The sheet follows a finger at raw [y] up. */
    fun takeUp(y: Float) {
        own = y
        pullUpFrom(y)
    }

    /** From where the sheet is now: no jump when it was still settling. */
    private fun pullUpFrom(y: Float) {
        cancelImpact()
        phase = Phase.CLOSE_DRAG
        anchor = y + (1f - s.coerceAtMost(1f)) * (panel?.height ?: 0)
        samples.clear()
        schedule()
    }

    fun fingerMoves(y: Float) {
        own = y
        schedule()
    }

    /** The finger left at raw [y]: the next frame settles the sheet by its speed. */
    fun fingerLeaves(y: Float) {
        samples.addLast(SystemClock.uptimeMillis() to y)
        own = Float.NaN
        schedule()
    }

    /** A new touch: whatever finger the sheet had is gone. */
    fun forgetFinger() {
        own = Float.NaN
    }

    /** The finger pulled the sheet up from an app's button: the app opens over it. */
    fun closeForApp() {
        forceClose = true
    }

    fun clockPartAt(x: Float, y: Float): ClockPart? = SheetClock.partAt(x, y, paneView?.get())

    private fun cancelImpact() {
        impactPending = false
        SheetImpact.stop()
    }

    /** Back to vivo's own look: matrix off, the sheet's views hidden, vivo's titles shown. */
    private fun reset() {
        cancelImpact()
        Choreographer.getInstance().removeFrameCallback(frame)
        phase = Phase.IDLE
        s = 0f
        velocity = 0f
        lastFrame = 0L
        samples.clear()
        own = Float.NaN
        forceClose = false
        fade.set(whole = false)
        leaving = false
        exitPlayed = false
        SheetTouch.reset()
        SheetEdge.stop()
        SheetBarClock.release()
        // The list is the shade's again before its padding goes back.
        SheetLock.reset(VivoPanel.barState())
        if (SheetClock.beside) ClearAllButton.sheet(false)
        SheetList.hide()
        clockFollowsList()
        panel?.setAnimationMatrix(null)
        panelMoved = false
        wallView?.get()?.visibility = View.GONE
        paneView?.get()?.let {
            it.visibility = View.GONE
            it.off()
        }
        lockLook = false
        SheetClock.reset()
        SheetTitles.release(panel)
        SheetCards.onSheet(false)
        SheetClearAll.onSheet(false)
        SystemGlass.sheet(false)
        ControlCenter.release()
    }
}
