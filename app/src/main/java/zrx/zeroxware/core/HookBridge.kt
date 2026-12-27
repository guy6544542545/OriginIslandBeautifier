package zrx.zeroxware.core

import android.util.Log
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Member

/** The Xposed bridge with every hook's registration written to [HookDiagnostics]. */
object HookBridge {
    fun log(text: String) = XposedBridge.log(text)

    fun log(error: Throwable) {
        XposedBridge.log(error)
        Log.e("ZeroXWare", "hook error", error)
    }

    fun hookMethod(member: Member, callback: XC_MethodHook): XC_MethodHook.Unhook {
        val feature = featureOf(callback)
        HookDiagnostics.event(feature, "METHOD_FOUND", member.toString())
        return XposedBridge.hookMethod(member, callback).also {
            HookDiagnostics.event(feature, "REGISTERED", member.toString())
        }
    }

    fun hookAllMethods(type: Class<*>, name: String, callback: XC_MethodHook): Set<XC_MethodHook.Unhook> {
        val feature = featureOf(callback)
        val methods = type.declaredMethods.filter { it.name == name }
        if (methods.isEmpty()) HookDiagnostics.event(feature, "METHOD_MISSING", "${type.name}#$name")
        return methods.mapNotNull { method ->
            runCatching { hookMethod(method, callback) }
                .onFailure { HookDiagnostics.event(feature, "REGISTER_ERROR", method.toString(), it) }
                .getOrNull()
        }.toSet()
    }

    fun hookAllConstructors(type: Class<*>, callback: XC_MethodHook): Set<XC_MethodHook.Unhook> =
        type.declaredConstructors.mapNotNull { constructor ->
            runCatching { hookMethod(constructor, callback) }.onFailure { log(it) }.getOrNull()
        }.toSet()

    /**
     * Asks ART to drop the compiled code of [method], so that hooks on what was inlined into it run.
     * Whether it did; a failure goes to the log of [feature].
     */
    fun deoptimize(feature: String, method: Member): Boolean = runCatching {
        XposedBridge::class.java.getDeclaredMethod("deoptimizeMethod", Member::class.java).invoke(null, method)
    }.onFailure { HookDiagnostics.event(feature, "NOT_APPLIED", "deoptimize ${method.name}", it) }.isSuccess

    private fun featureOf(callback: XC_MethodHook) = (callback as? DiagnosticHook)?.feature ?: HookDiagnostics.feature()
}
