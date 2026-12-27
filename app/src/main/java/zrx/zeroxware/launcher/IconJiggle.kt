package zrx.zeroxware.launcher

import android.app.Activity
import android.graphics.Matrix
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.util.Random
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.children
import zrx.zeroxware.core.typed

/**
 * Icons that jiggle while the home screen is being edited, as on iOS: every icon, folder and
 * widget rocks about its centre by a couple of degrees and bobs a little, each on its own phase
 * and a slightly different beat, so the grid never moves in step. Widgets rock less the bigger
 * they are. How far everything rocks and bobs is a setting ([SETTING_STRENGTH]), the beat stays.
 *
 * vivo's launcher has no jiggle of its own. Its edit mode is the MENU family of states (long
 * press on the wallpaper: pages shrink, the menu shows below), and an icon picked up from the
 * home screen or a folder is the DRAG / USER_FOLDER_DRAG state; all of these jiggle, like iOS,
 * where dragging an icon also starts the jiggle. Everything a cell container
 * (ShortcutAndWidgetContainer) holds moves: workspace pages, the dock and an open folder's grid.
 * The icon being dragged is a picture in the DragLayer and stays still.
 *
 * The motion goes through the view's animation matrix (`View.setAnimationMatrix`), a RenderNode
 * transform of its own on top of translation, scale and rotation: vivo's reorder and drop
 * animations keep their properties, the tilt shift of the containers adds up, and nothing is laid
 * out or drawn again. The matrix is not used for touches, so taps land where the icon stands.
 */
internal object IconJiggle {
    const val SETTING = "zeroxware_icon_jiggle"
    /** How far the icons rock and bob, percent of the iOS-like default; read every frame, so it applies live. */
    const val SETTING_STRENGTH = "zeroxware_icon_jiggle_strength"
    const val STRENGTH_DEFAULT = 100
    val STRENGTHS = 25..300

    private const val FEATURE = "IconJiggle"
    /** States of the launcher ([LauncherState]) in which icons jiggle. */
    private val JIGGLE_STATES = setOf("MENU", "MENU_DRAG", "MENU_FOLDER", "MENU_FOLDER_DRAG", "DRAG", "USER_FOLDER_DRAG")

    /** Rocking amplitude of an icon at 100 % [SETTING_STRENGTH], degrees each way. */
    private const val ANGLE = 1.8f
    /** One full rock (left, right, back), ms; every view gets ±[SPREAD] of it. */
    private const val PERIOD_MS = 260f
    /** The bob is slower than the rock, so the two never line up. */
    private const val BOB_PERIOD_MS = 330f
    private const val SPREAD = 0.1f
    /** Bob amplitude, dp: up and down, and a third of it sideways. */
    private const val BOB_DP = 0.55f
    /** Views up to this size (dp, larger side) rock fully; bigger ones by the ratio. */
    private const val ICON_DP = 84f
    /** Smallest share of the angle a big widget keeps. */
    private const val MIN_SHARE = 0.22f
    /** Fade in when editing starts, fade out when it ends. */
    private const val RAMP_MS = 160f
    /** How often the views are looked up again: pages and icons come and go while editing. */
    private const val COLLECT_MS = 400L

    private class Wobble(val phase: Float, val bobPhase: Float, val period: Float, val bobPeriod: Float)

    private val installed = AtomicBoolean(false)
    private var home: WeakReference<Activity>? = null
    private val state = LauncherState(FEATURE)
    private var running = false
    private var amount = 0f
    private var lastFrameNanos = 0L
    private var collectedAt = 0L
    private val moving = ArrayList<WeakReference<View>>()
    private val wobbles = WeakHashMap<View, Wobble>()
    private val matrix = Matrix()
    private val random = Random()

    private val watcher = ViewTreeObserver.OnPreDrawListener {
        if (!running && jiggleWanted()) start()
        true
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) = step(frameTimeNanos)
    }

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        LauncherActivity.onResume(FEATURE, loader, ::resumed)
        LauncherActivity.onPause(FEATURE, loader) { stop() }
        HookDiagnostics.event(FEATURE, "REGISTERED", "launcher lifecycle")
    }

    /**
     * Each frame the launcher draws asks whether editing began: an idle home screen draws nothing
     * and costs nothing, and entering the edit mode always animates.
     */
    private fun resumed(activity: Activity) {
        if (home?.get() === activity) return
        home?.get()?.window?.decorView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(watcher)
        stop()
        home = WeakReference(activity)
        activity.window.decorView.viewTreeObserver.addOnPreDrawListener(watcher)
    }

    private fun jiggleWanted(): Boolean {
        if (!SettingCache.on(SETTING)) return false
        val activity = home?.get() ?: return false
        return state.of(activity)?.name in JIGGLE_STATES
    }

    private fun start() {
        running = true
        lastFrameNanos = 0L
        collectedAt = 0L
        Choreographer.getInstance().postFrameCallback(frame)
        HookDiagnostics.applied(FEATURE, "editing: icons jiggle")
    }

    /** Puts every view back at once (the launcher is leaving the screen). */
    private fun stop() {
        if (!running && moving.isEmpty()) return
        Choreographer.getInstance().removeFrameCallback(frame)
        running = false
        amount = 0f
        clear()
    }

    private fun clear() {
        for (ref in moving) ref.get()?.setAnimationMatrix(null)
        moving.clear()
    }

    private fun step(now: Long) {
        val activity = home?.get()
        if (activity == null) {
            stop()
            return
        }
        val dt = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000f
        lastFrameNanos = now
        val target = if (jiggleWanted()) 1f else 0f
        amount = if (target > amount) min(target, amount + dt / RAMP_MS) else max(target, amount - dt / RAMP_MS)
        if (amount <= 0f && target == 0f) {
            running = false
            clear()
            return
        }
        val uptime = SystemClock.uptimeMillis()
        if (uptime - collectedAt >= COLLECT_MS) {
            collectedAt = uptime
            collect(activity)
        }
        val density = activity.resources.displayMetrics.density
        val t = now / 1_000_000f
        val strength = SettingCache.int(SETTING_STRENGTH, STRENGTH_DEFAULT).coerceIn(STRENGTHS.typed()) / 100f
        val bob = BOB_DP * density * amount * strength
        for (ref in moving) {
            val view = ref.get() ?: continue
            val w = view.width
            val h = view.height
            if (w == 0 || h == 0) continue
            val wobble = wobbles.getOrPut(view) {
                Wobble(
                    random.nextFloat() * TWO_PI, random.nextFloat() * TWO_PI,
                    PERIOD_MS * (1f + (random.nextFloat() * 2f - 1f) * SPREAD),
                    BOB_PERIOD_MS * (1f + (random.nextFloat() * 2f - 1f) * SPREAD),
                )
            }
            val share = (ICON_DP * density / max(w, h)).coerceIn(MIN_SHARE, 1f)
            val angle = ANGLE * strength * share * amount * sin(wobble.phase + TWO_PI * t / wobble.period)
            val bobPhase = wobble.bobPhase + TWO_PI * t / wobble.bobPeriod
            matrix.setRotate(angle, w / 2f, h / 2f)
            matrix.postTranslate(bob * share * 0.33f * sin(bobPhase * 0.5f), bob * share * sin(bobPhase))
            view.setAnimationMatrix(matrix)
        }
        Choreographer.getInstance().postFrameCallback(frame)
    }

    /** Children of every cell container in the window: pages, the dock, an open folder. */
    private fun collect(activity: Activity) {
        val found = ArrayList<View>()
        fun walk(view: View) {
            if (view !is ViewGroup || view.visibility != View.VISIBLE) return
            if (LauncherActivity.isCells(view)) view.children.filterTo(found) { it.visibility == View.VISIBLE }
            else view.children.forEach(::walk)
        }
        walk(activity.window.decorView)
        val keep = found.toHashSet()
        // Views that left a container (dropped into a folder, removed) stand straight again.
        for (ref in moving) ref.get()?.takeIf { it !in keep }?.setAnimationMatrix(null)
        moving.clear()
        found.mapTo(moving) { WeakReference(it) }
    }

    private const val TWO_PI = (2 * PI).toFloat()
}
