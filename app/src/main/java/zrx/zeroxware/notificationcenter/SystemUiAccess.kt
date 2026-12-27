package zrx.zeroxware.notificationcenter

import android.content.Context
import android.content.Intent
import zrx.zeroxware.core.HookDiagnostics

/** SystemUI's own singletons, and its way of starting an app from the shade. */
internal object SystemUiAccess {
    private const val DEPENDENCY = "com.android.systemui.Dependency"
    private const val ACTIVITY_STARTER = "com.android.systemui.plugins.ActivityStarter"

    /** SystemUI's class loader, once the sheet is installed. */
    var loader: ClassLoader? = null

    /** One of SystemUI's singletons (`Dependency.get`) by its class name. */
    fun dependency(name: String): Any? = runCatching {
        val loader = loader ?: return null
        val holder = Class.forName(DEPENDENCY, false, loader).getField("sDependency").get(null) ?: return null
        holder.javaClass.getMethod("getDependencyInner", Any::class.java).invoke(holder, Class.forName(name, false, loader))
    }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_FOUND", name.substringAfterLast('.'), it) }.getOrNull()

    /**
     * Starts [intent] as SystemUI starts an app from its panel (`ActivityStarter`): the panel closes
     * on the way and takes the sheet up with it. [what] names it in the log.
     */
    fun start(context: Context, intent: Intent, what: String) {
        val started = runCatching {
            val starter = dependency(ACTIVITY_STARTER) ?: error("no ActivityStarter")
            Class.forName(ACTIVITY_STARTER, false, loader)
                .getMethod("startActivity", Intent::class.java, Boolean::class.javaPrimitiveType)
                .invoke(starter, intent, true)
        }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "CALLBACK_ERROR", "activity starter", it) }.isSuccess
        if (!started) {
            runCatching { context.startActivity(intent) }
                .onFailure {
                    HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "open $what", it)
                    return
                }
        }
        HookDiagnostics.applied(CoverSheet.FEATURE, "$what opened")
    }
}
