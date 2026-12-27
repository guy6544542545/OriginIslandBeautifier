package zrx.zeroxware.tilt

import android.app.Activity
import android.content.ContentResolver
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.children
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.launcher.LauncherActivity
import zrx.zeroxware.launcher.LauncherNames
import zrx.zeroxware.launcher.LauncherState
import zrx.zeroxware.launcher.ShakeToFall

/**
 * Icons that shift a little as the phone tilts, like the home screen of iOS 26: the icon layer
 * floats over the wallpaper and slides against the tilt, then eases back as the new angle becomes
 * the resting one.
 *
 * What moves is the cell container of every workspace page and of the dock
 * (ShortcutAndWidgetContainer), by its translation: icons, labels, folders and widgets go
 * together, one RenderNode property per page and nothing is drawn again. vivo's launcher does not
 * move these containers itself (it translates the pages and the dock around them), and should it
 * ever do so the container is left alone until it is back at rest. The dock's glass plate and the
 * search pill above it join in on switches of their own.
 *
 * vivo's animations fly a picture to or from a place worked out once, as the flight starts: the
 * window of an app closed with the back gesture or the home key, the icons of a closing folder.
 * (After a swipe up from the bottom edge the picture stands where it landed as well, until the
 * launcher has focus again.) So the icons stand still while such a flight is on
 * ([busy]), and the place vivo takes by layout alone, with no translation in it, gets the shift
 * added ([places]). While the launcher is paused nothing moves either; afterwards the tilt it is
 * held at becomes the starting point, so nothing jumps.
 */
internal object IconParallax : TiltShift("IconParallax") {
    private const val FEATURE = "IconParallax"
    const val SETTING = "zeroxware_icon_parallax"
    /** Percent of the default travel. */
    const val SETTING_STRENGTH = "zeroxware_icon_parallax_strength"
    /** 1 = the dock's glass plate shifts with its icons. */
    const val SETTING_DOCK = "zeroxware_icon_parallax_dock"
    /** Percent of the icons' shift the dock's plate takes: under 100 it lags behind them, over 100 it leads. */
    const val SETTING_DOCK_STRENGTH = "zeroxware_icon_parallax_dock_strength"
    /** 1 = the search pill above the dock shifts too. */
    const val SETTING_SEARCH = "zeroxware_icon_parallax_search"

    private const val FLIGHT_MARKER = "apptransition.s0"
    private const val FLIGHT_REASON = "LQATM-"
    private const val FLIGHT_CLOSING = "close"
    /** A flight whose end was never said (it was broken off) holds the icons no longer than this. */
    private const val FLIGHT_MS = 1_500L
    /**
     * The animator of folders: its D(launcher, reason, ...) is called as an animation of a folder
     * ends, the reason says which ("OFAM-layerAnimCloseEnd", "OFOCAH-closeFolderEnd", "BLFAC-openFolderAnimEnd").
     * ob.l on 17.0.0.402, nb.l from 17.0.0.422 on.
     */
    private fun folderMarker(loader: ClassLoader) = LauncherNames.pick(loader, "", "ob.l", "nb.l")
    private const val FOLDER_CLOSED = "close"
    private const val DRAG_LAYER = "com.bbk.launcher2.ui.DragLayer"
    /** float (View, int[]) of the DragLayer: the view's place in it by layout alone. */
    private fun layoutPlace(loader: ClassLoader) = LauncherNames.pick(loader, "", "P1", "S1", "Y1")
    private const val HOME_STATE = "WORKSPACE"
    private const val FOLDER_STATE = "FOLDER"
    /** A closing folder says when it is done; without that word the icons wait this long. */
    private const val FOLDER_MS = 1_000L
    /** How long the icons stand after any other state: a dropped icon is still landing. */
    private const val SETTLE_MS = 400L
    /** A close animation is announced within a few frames of the launcher's return. */
    private const val RESUME_MS = 250L
    /** Without focus for this long (a shade or another window lies over the home screen) the sensor is let go. */
    private const val IDLE_MS = 2_000L

    private val installed = AtomicBoolean(false)
    private var home: WeakReference<Activity>? = null
    private var dockBar = false
    private var searchPill = false
    /** The plate's share of the icons' shift. */
    private var dockShare = 1f
    /**
     * vivo's launch animation, and its close animation, is in flight until this uptime; 0 when it
     * is not. Two marks: the end of a launch broken off by a close must not end the close's hold.
     */
    @Volatile
    private var openUntil = 0L
    @Volatile
    private var closeUntil = 0L
    /** The launcher has left its home state not long ago (a folder is closing, a dragged icon is landing). */
    @Volatile
    private var settleUntil = 0L
    private var resumedAt = 0L
    private val launcherState = LauncherState(FEATURE)
    /** The launcher's WORKSPACE state itself, once seen: told by reference from then on. */
    private var homeState: Any? = null
    private val ids = HashMap<String, Int>()
    private val views = HashMap<String, WeakReference<View>>()
    private val tired = Runnable { if (home?.get()?.hasWindowFocus() != true) idle(true) }
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { has ->
        handler.removeCallbacks(tired)
        if (has) idle(false) else handler.postDelayed(tired, IDLE_MS)
    }

    override val keys = listOf(SETTING, SETTING_STRENGTH, SETTING_DOCK, SETTING_DOCK_STRENGTH, SETTING_SEARCH)

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        LauncherActivity.onResume(FEATURE, loader, ::resumed)
        LauncherActivity.onPause(FEATURE, loader) { paused() }
        // These names are obfuscated and known from launcher 17.0.0.402 on: an older one holds the icons by its state alone.
        if (!LauncherNames.renamed(loader)) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "the launcher's animations are told apart from 17.0.0.402 on")
            return
        }
        HookDiagnostics.guarded(FEATURE, "the mark of a launch or close animation") { flights(loader) }
        HookDiagnostics.guarded(FEATURE, "the mark of a folder's animation") { folders(loader) }
        HookDiagnostics.guarded(FEATURE, "the launcher's place of a view by layout") { places(loader) }
    }

    /**
     * For a folder on the home screen and for a widget vivo asks where the view lies by layout
     * alone, lefts and tops up to the DragLayer with no translation of any view, and flies the
     * folder's icons or an app's window to and from there, the window from a thread of its own.
     * The shift is added to that answer. The method's name is obfuscated, so the answer is first
     * checked to be what layout alone gives: anything else is another method and is left as it is.
     */
    private fun places(loader: ClassLoader) {
        val layer = HookDiagnostics.findClass(DRAG_LAYER, false, loader)
        val name = layoutPlace(loader)
        HookBridge.hookMethod(layer.diagnosticMethod(name, View::class.java, IntArray::class.java), object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val root = param.thisObject as? View ?: return
                val view = param.args[0] as? View ?: return
                val place = param.args[1] as? IntArray ?: return
                val shift = shiftOf(view) ?: return
                val dx = shift[0].roundToInt()
                val dy = shift[1].roundToInt()
                if (dx == 0 && dy == 0) return
                var x = view.left
                var y = view.top
                var parent = view.parent
                while (parent is View && parent !== root) {
                    x += parent.left - parent.scrollX
                    y += parent.top - parent.scrollY
                    parent = parent.parent
                }
                if (parent !== root || place.size < 2 || place[0] != x || place[1] != y) {
                    HookDiagnostics.event(FEATURE, "NOT_APPLIED", "$name is not the place by layout")
                    return
                }
                place[0] += dx
                place[1] += dy
            }
        })
    }

    /**
     * The launcher's transition manager marks the start and the end of its launch and close
     * animations in one place, with the reason as text ("LQATM-closeAppAnimStart" and the like),
     * from a thread of its own.
     */
    private fun flights(loader: ClassLoader) {
        val marker = HookDiagnostics.findClass(FLIGHT_MARKER, false, loader)
        HookBridge.hookMethod(marker.diagnosticMethod("p", Boolean::class.javaPrimitiveType, String::class.java), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val reason = param.args[1] as? String ?: return
                if (!reason.startsWith(FLIGHT_REASON)) return
                val until = if (param.args[0] == true) SystemClock.uptimeMillis() + FLIGHT_MS else 0L
                if (reason.contains(FLIGHT_CLOSING, ignoreCase = true)) closeUntil = until else openUntil = until
            }
        })
    }

    /** By the launcher's state a folder is closed when its closing animation only starts; the animator says when it ends. */
    private fun folders(loader: ClassLoader) {
        val animator = HookDiagnostics.findClass(folderMarker(loader), false, loader)
        val launcher = HookDiagnostics.findClass(LauncherActivity.CLASS, false, loader)
        val ended = animator.diagnosticMethod("D", launcher, String::class.java, Boolean::class.javaPrimitiveType)
        HookBridge.hookMethod(ended, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val reason = param.args[1] as? String ?: return
                if (reason.contains(FOLDER_CLOSED, ignoreCase = true)) settleUntil = 0L
            }
        })
    }

    private fun resumed(activity: Activity) {
        if (home?.get() !== activity) {
            home = WeakReference(activity)
            views.clear()
            recollect()
            activity.window.decorView.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        }
        resumedAt = SystemClock.uptimeMillis()
        // A close by the swipe up leaves the launcher without focus for a second: the sensor stays on for that.
        handler.removeCallbacks(tired)
        idle(false)
        if (!activity.hasWindowFocus()) handler.postDelayed(tired, IDLE_MS)
        wake(activity)
    }

    private fun paused() {
        handler.removeCallbacks(tired)
        sleep()
    }

    /**
     * vivo works out where a flying picture lands once, as the flight starts or earlier still: an
     * app closed with the back gesture or the home key goes to where its icon stood a few frames
     * before the animation was announced, a folder may close to where its icon stood as it
     * opened. So the icons stand still from the moment the launcher is back on screen until the
     * flight is over, all the while the launcher is anywhere but on its home screen (a folder, the
     * menu, a drag), and a little after that.
     */
    override fun busy(): Boolean {
        val activity = home?.get() ?: return true
        val now = SystemClock.uptimeMillis()
        val state = launcherState.of(activity)
        if (state != null && state !== homeState) {
            if (homeState == null && state.name == HOME_STATE) {
                homeState = state
            } else {
                // Asked on every call, before the cheaper reasons below: this is what keeps the hold going after the state.
                settleUntil = now + if (FOLDER_STATE in state.name) FOLDER_MS else SETTLE_MS
                return true
            }
        }
        return now < closeUntil || now < openUntil || now < settleUntil || now - resumedAt < RESUME_MS ||
            !activity.hasWindowFocus() || ShakeToFall.homeBusy()
    }

    override fun strength(resolver: ContentResolver): Int {
        dockShare = Settings.Global.getInt(resolver, SETTING_DOCK_STRENGTH, 100).coerceIn(0, MAX_STRENGTH) / 100f
        val dock = on(resolver, SETTING_DOCK)
        val search = on(resolver, SETTING_SEARCH)
        if (dockBar && !dock) drop(TiltKind.DOCK)
        if (searchPill && !search) drop(TiltKind.SEARCH)
        if (dock != dockBar || search != searchPill) recollect()
        dockBar = dock
        searchPill = search
        return if (on(resolver, SETTING)) percent(resolver, SETTING_STRENGTH, MIN_STRENGTH) else 0
    }

    override fun share(kind: TiltKind): Float = if (kind == TiltKind.DOCK) dockShare else 1f

    /**
     * The cell containers of the workspace pages and of the dock (pages come and go), and with
     * their switches on the dock's glass plate and the search pill: its background and its label
     * are siblings, and vivo translates the indicator around them, not them.
     */
    override fun collect(add: (View, TiltKind) -> Unit) {
        val activity = home?.get() ?: return
        // Asked for every second while the icons move: a view found once is kept while it is attached.
        fun view(name: String): View? {
            views[name]?.get()?.takeIf { it.isAttachedToWindow }?.let { return it }
            val id = ids.getOrPut(name) { activity.resources.getIdentifier(name, "id", HookRouter.LAUNCHER) }
            if (id == 0) return null
            return activity.findViewById<View>(id)?.also { views[name] = WeakReference(it) }
        }
        val pages = (view("workspace") as? ViewGroup)?.children.orEmpty()
        val dock = (view("hotseat") as? ViewGroup)?.children.orEmpty().filter { "CellLayout" in it.javaClass.name }
        (pages + dock).mapNotNull(LauncherActivity::cells).forEach { add(it, TiltKind.CELLS) }
        if (dockBar) view("hotseat_background")?.let { add(it, TiltKind.DOCK) }
        if (!searchPill) return
        for (name in listOf("slider_indicator_bg", "indicator_search_layout")) view(name)?.let { add(it, TiltKind.SEARCH) }
    }
}
