package zrx.zeroxware.core

import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import java.util.Collections
import java.util.IdentityHashMap
import zrx.zeroxware.system.ImeSwitchKey

/** API 101 lifecycle enables the service; Vector 102 permits legacy hooks for target API 101. */
class OriginOs7Entry : XposedModule() {
    private var process = ""
    private val installed = Collections.newSetFromMap(IdentityHashMap<ClassLoader, Boolean>())
    override fun onModuleLoaded(param: ModuleLoadedParam) {
        process = param.processName
        HookDiagnostics.processName = process
        HookDiagnostics.event("entry", "MODULE_LOADED", process)
    }
    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName == "android" && process != "system_server") return
        if (param.packageName !in ScopeTargets.allowed) {
            // Any other package in the scope is a keyboard asked for by the AOSP switch key ([ScopeTargets.required]), or a new app
            // until the app takes it off the scope ([ScopeTargets.unused]): the keyboard hooks only, which act in an input method's bar alone.
            if (param.isFirstPackage && installed.add(param.classLoader)) {
                HookDiagnostics.guarded("entry", param.packageName) { ImeSwitchKey.install() }
            }
            return
        }
        if (!installed.add(param.classLoader)) return
        HookDiagnostics.guarded("entry", param.packageName) { HookRouter.handle(HookPackage(param.packageName, process, param.classLoader)) }
    }
    override fun onSystemServerStarting(param: SystemServerStartingParam) {
        if (!installed.add(param.classLoader)) return
        HookDiagnostics.guarded("entry", "system_server") { HookRouter.handle(HookPackage("android", "system_server", param.classLoader)) }
    }
}

data class HookPackage(val packageName: String, val processName: String?, val classLoader: ClassLoader)
