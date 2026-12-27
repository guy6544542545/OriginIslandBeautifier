package zrx.zeroxware.launcher

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.children

/** The launcher's home screen activity: hooks on its life, which several features follow. */
internal object LauncherActivity {
    const val CLASS = "com.bbk.launcher2.Launcher"
    /** OriginOS 7's launcher inlines Activity.onResume into this class, so the hooks go here. */
    private const val LIFECYCLE = "com.bbk.launcher2.LauncherMain"

    /** Runs [action] each time the home screen has come up; the hook belongs to [feature]. */
    fun onResume(feature: String, loader: ClassLoader, action: (Activity) -> Unit) =
        after(feature, lifecycle(feature, loader), "onResume", action)

    /** Runs [action] each time the home screen is about to be left; the hook belongs to [feature]. */
    fun onPause(feature: String, loader: ClassLoader, action: (Activity) -> Unit) =
        before(feature, lifecycle(feature, loader), "onPause", action)

    /** Home pressed on the home screen arrives as a new intent, without a pause. */
    fun onHomeKey(feature: String, action: (Activity) -> Unit) =
        before(feature, Activity::class.java, "performNewIntent", action)

    /** The container in a page or in the dock ([layout]) that holds its icons, folders and widgets. */
    fun cells(layout: View): ViewGroup? =
        (layout as? ViewGroup)?.children?.firstOrNull { it is ViewGroup && isCells(it) } as ViewGroup?

    fun isCells(view: View) = view.javaClass.name.endsWith("ShortcutAndWidgetContainer")

    private fun lifecycle(feature: String, loader: ClassLoader): Class<*> =
        if (Build.VERSION.SDK_INT >= 37) HookDiagnostics.findClass(LIFECYCLE, false, loader, feature) else Activity::class.java

    private fun before(feature: String, type: Class<*>, method: String, action: (Activity) -> Unit) {
        HookBridge.hookAllMethods(type, method, object : DiagnosticHook(owner = feature) {
            override fun beforeSafe(param: MethodHookParam) {
                home(param)?.let(action)
            }
        })
    }

    private fun after(feature: String, type: Class<*>, method: String, action: (Activity) -> Unit) {
        HookBridge.hookAllMethods(type, method, object : DiagnosticHook(owner = feature) {
            override fun afterSafe(param: MethodHookParam) {
                home(param)?.let(action)
            }
        })
    }

    private fun home(param: XC_MethodHook.MethodHookParam): Activity? =
        (param.thisObject as? Activity)?.takeIf { it.packageName == HookRouter.LAUNCHER && it.javaClass.name == CLASS }
}

/** Asks the home screen for its state (WORKSPACE, USER_FOLDER, MENU, DRAG, ...) on behalf of [feature]. */
internal class LauncherState(private val feature: String) {
    private var asked = false
    private var getter: Method? = null

    /** Null when the launcher cannot be asked. */
    fun of(activity: Activity): Enum<*>? {
        if (!asked) {
            asked = true
            getter = runCatching { activity.javaClass.getMethod("getState") }.getOrNull()
            if (getter == null) HookDiagnostics.event(feature, "UNSUPPORTED_SIGNATURE", "the launcher's getState()")
        }
        return runCatching { getter?.invoke(activity) as? Enum<*> }.getOrNull()
    }
}
