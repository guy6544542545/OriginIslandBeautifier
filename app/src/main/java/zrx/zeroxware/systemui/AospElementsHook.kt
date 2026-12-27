package zrx.zeroxware.systemui

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics

/**
 * Stock Android panels instead of vivo's. SystemUI asks `VivoPluginCrashHelper.isDisable` before it
 * loads a vivo plugin component, and treats a disabled one as crashed: the volume dialog and the
 * power menu then fall back to their AOSP implementations (VolumeDialogComponent and
 * GlobalActionsComponent keep those as defaults). Reporting just these components as disabled
 * brings the AOSP panels back without touching the plugin's package state.
 *
 * A crash guard counts SystemUI starts with an AOSP panel on: two starts that do not live a minute
 * switch the panels off again, so a broken fallback cannot crash-loop SystemUI.
 */
object AospElementsHook {
    private const val HELPER = "com.vivo.systemui.plugin.VivoPluginCrashHelper"
    private const val VOLUME = "com.vivo.systemuiplugin.systemui.volume.VivoVolumeDialogImpl"
    private const val POWER = "com.vivo.systemuiplugin.systemui.statusbar.globalactions.VivoGlobalActionImp"
    private const val GUARD = "zeroxware_aosp_guard"
    private const val STABLE_MS = 60_000L
    @Volatile private var disabled: Set<String>? = null

    fun install(loader: ClassLoader) {
        val helper = HookDiagnostics.findClass(HELPER, false, loader)
        HookBridge.hookAllMethods(helper, "isDisable", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (param.result == true) return
                val component = param.args.firstOrNull() as? ComponentName ?: return
                if (component.className in disabledComponents()) param.result = true
            }
        })
    }

    private fun disabledComponents(): Set<String> = disabled ?: run {
        val app = HookDiagnostics.currentApplication() ?: return emptySet()
        val resolver = app.contentResolver
        val wanted = buildSet {
            if (Settings.Global.getInt(resolver, Keys.AOSP_VOLUME, 0) == 1) add(VOLUME)
            if (Settings.Global.getInt(resolver, Keys.AOSP_POWER_MENU, 0) == 1) add(POWER)
        }
        val result = if (wanted.isEmpty()) wanted else {
            val starts = Settings.Global.getInt(resolver, GUARD, 0)
            if (starts >= 2) {
                Settings.Global.putInt(resolver, Keys.AOSP_VOLUME, 0)
                Settings.Global.putInt(resolver, Keys.AOSP_POWER_MENU, 0)
                Settings.Global.putInt(resolver, GUARD, 0)
                HookDiagnostics.event("AospElementsHook", "GUARD", "SystemUI restarted twice with AOSP panels; restored vivo panels")
                emptySet()
            } else {
                Settings.Global.putInt(resolver, GUARD, starts + 1)
                Handler(Looper.getMainLooper()).postDelayed({ Settings.Global.putInt(resolver, GUARD, 0) }, STABLE_MS)
                HookDiagnostics.applied("AospElementsHook", "AOSP panels: ${wanted.joinToString { it.substringAfterLast('.') }}")
                wanted
            }
        }
        disabled = result
        result
    }
}
