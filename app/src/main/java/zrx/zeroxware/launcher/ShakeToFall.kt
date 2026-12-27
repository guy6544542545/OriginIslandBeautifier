package zrx.zeroxware.launcher

import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.widget.FrameLayout
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.VivoPlugin

/**
 * "Shake to fall": a shake on the home screen lets every icon, folder, widget and dock icon drop
 * as a rigid body along the phone's real gravity ([PileView]). Another shake, a double tap on
 * empty space, Home or leaving the launcher sends everything back. vivo's control center does the
 * same with its tiles, on a switch of its own ([installControlCenter]).
 */
object ShakeToFall {
    const val SETTING_ENABLED = "zeroxware_shake_physics"
    const val SETTING_CONTROL_CENTER = "zeroxware_shake_control_center"
    /** Debug: any new value shakes for you. */
    internal const val SETTING_TEST = "zeroxware_shake_physics_test"
    /** Debug: "x,y" in m/s², screen axes, replaces the accelerometer for a phone lying flat. */
    internal const val SETTING_TEST_GRAVITY = "zeroxware_shake_physics_gravity"

    internal const val HOME = "ShakeToFall"
    internal const val PANEL = "ShakeControlCenter"

    private const val PANEL_WINDOW = "${HookRouter.PLUGIN}.systemui.vivoqscenter.QSCenterWindowView"
    private const val PANEL_MONITOR = "${HookRouter.PLUGIN}.VivoSystemUIUpdateMonitorDelegator"

    private val homeHooked = AtomicBoolean(false)
    private val panelHooked = AtomicBoolean(false)
    private val panelClasses: MutableSet<Class<*>> = Collections.newSetFromMap(WeakHashMap())
    private var home: HomeShaker? = null
    private var panel: PanelShaker? = null

    internal fun on(context: Context, key: String) = Settings.Global.getInt(context.contentResolver, key, 0) == 1

    /** Whether icons lie in a pile on the home screen or are flying back from one. */
    internal fun homeBusy(): Boolean = home?.busy() == true

    /** The same for the tiles of the control center. */
    internal fun panelBusy(): Boolean = panel?.busy() == true

    fun install(loader: ClassLoader) {
        if (!homeHooked.compareAndSet(false, true)) return
        LauncherActivity.onResume(HOME, loader) { homeFor(it).resumed() }
        LauncherActivity.onPause(HOME, loader) { current(it)?.paused() }
        LauncherActivity.onHomeKey(HOME) { current(it)?.putBack(animated = true) }
        HookDiagnostics.event(HOME, "REGISTERED", "launcher lifecycle")
    }

    private fun current(activity: Activity) = home?.takeIf { it.owns(activity) }

    private fun homeFor(activity: Activity): HomeShaker = current(activity) ?: HomeShaker(activity).also {
        home?.release()
        home = it
    }

    /**
     * The same in vivo's control center: while the panel is open its tiles fall, and closing it
     * puts them back. The panel belongs to vivo's plugin, which SystemUI loads later with a class
     * loader of its own.
     */
    fun installControlCenter() {
        if (!panelHooked.compareAndSet(false, true)) return
        VivoPlugin.onLoaded { loader ->
            val window = VivoPlugin.find(loader, PANEL_WINDOW) ?: return@onLoaded
            if (panelClasses.add(window)) hookPanel(window)
        }
    }

    private fun hookPanel(window: Class<*>) {
        HookBridge.hookAllConstructors(window, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val view = param.thisObject as? FrameLayout ?: return
                panel?.release()
                panel = PanelShaker(view)
            }
        })
        // With tiles on the floor the panel's own swipes (up to close, sideways to the
        // notifications) would take every drag, so its touches go to the pile instead. The home
        // gesture from the screen's edge never reaches the window and still closes it.
        HookBridge.hookAllMethods(window, "dispatchTouchEvent", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val pile = panel?.takeIf { it.owns(param.thisObject) }?.pile() ?: return
                val event = param.args[0] as? MotionEvent ?: return
                param.result = pile.forward(event)
            }
        })
        val monitor = HookDiagnostics.findClass(PANEL_MONITOR, false, window.classLoader)
        HookBridge.hookAllMethods(monitor, "onQSCenterStateChanged", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val open = param.args.getOrNull(0) as? Boolean ?: return
                val shaker = panel ?: return
                val view = shaker.window.get() ?: return
                if (open && on(view.context, SETTING_CONTROL_CENTER)) shaker.listen(view.context)
                else {
                    shaker.stopListening()
                    shaker.putBack(animated = false)
                }
            }
        })
        HookDiagnostics.event(PANEL, "REGISTERED", "panel window and its open state")
    }
}
