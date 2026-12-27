package zrx.zeroxware.google

import android.app.ActivityManager
import android.content.Context
import android.content.pm.FeatureInfo
import android.os.Binder
import android.os.Process
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.UIDS_PER_USER
import zrx.zeroxware.system.ServerSettings

/**
 * Google Play services without their China mode: Quick Share and the rest Google leaves out there.
 *
 * The CN build declares `cn.google.services` (`/product/etc/sysconfig/cn_feature.xml`, next to
 * `com.google.android.feature.services_updater`), the feature by which Play services tell a phone
 * sold in China and turn off what Google does not offer there. With [SETTING] on, system_server
 * tells Play services' uid (`com.google.uid.shared`, shared with Google Services Framework) that
 * the phone lacks it, both in `hasSystemFeature` and in the list `getSystemAvailableFeatures`;
 * every other caller sees the firmware as it is. The feature is no SDK feature, so in the app
 * neither `RoSystemFeatures` nor `SystemFeaturesCache` answers it: `ApplicationPackageManager`
 * asks over binder (behind a per-process `PropertyInvalidatedCache`) and reaches the hooks below.
 * Play services themselves are not hooked: their DroidGuard runs in their own processes.
 *
 * The hooks are plain [XC_MethodHook]s: the package manager is asked from the first moments of
 * boot, and a [DiagnosticHook]'s first call would read the kill switches there, before the settings
 * provider, and lose them for good (see [ServerSettings]). The switch and the kill switch come from
 * [ServerSettings]' cache, off until boot phase 550, before any app process starts.
 *
 * Play services keep what they read: a change of the switch restarts their processes (killed, not
 * force-stopped, so their alarms and jobs stay).
 */
object GmsGlobal {
    const val SETTING = "zeroxware_gms_global"
    const val GMS = "com.google.android.gms"
    private const val FEATURE = "GmsGlobal"
    private const val CHINA = "cn.google.services"
    /** The binder side of `IPackageManager`; [PM_IMPL] inherits `hasSystemFeature` from it. */
    private const val PM_BASE = "com.android.server.pm.IPackageManagerBase"
    private const val PM_IMPL = "com.android.server.pm.PackageManagerService\$IPackageManagerImpl"

    private val installed = AtomicBoolean(false)
    @Volatile private var gmsAppId = -1
    @Volatile private var last: Boolean? = null

    fun installSystemServer(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        // Both values arrive at boot phase 550, before any app process: the boot's reads only set [last].
        ServerSettings.watch(loader, SETTING) { changed() }
        ServerSettings.watch(loader, HookDiagnostics.killSwitch(FEATURE)) { changed() }

        // IPackageManagerBase, not PackageManagerService: the binder stub (framework.jar) reaches it
        // by a virtual call, while PackageManagerService.hasSystemFeature is small enough that ART
        // may inline it into its callers in services.jar, past a hook.
        val has = runCatching {
            HookBridge.hookAllMethods(HookDiagnostics.findClass(PM_BASE, false, loader), "hasSystemFeature", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.getOrNull(0) != CHINA || !active() || !fromGms()) return
                    param.result = false
                    HookDiagnostics.applied(FEATURE, "$CHINA hidden from Play services")
                }
            })
        }.getOrDefault(emptySet())
        val list = runCatching {
            HookBridge.hookAllMethods(HookDiagnostics.findClass(PM_IMPL, false, loader), "getSystemAvailableFeatures", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val slice = param.result ?: return
                    if (param.throwable != null || !active() || !fromGms()) return
                    HookDiagnostics.attempt(FEATURE, "getSystemAvailableFeatures") {
                        // ParceledListSlice is hidden from the SDK; its list is the server's own, made per call.
                        @Suppress("UNCHECKED_CAST")
                        val features = slice.javaClass.getMethod("getList").invoke(slice) as MutableList<Any?>
                        if (features.removeAll { (it as? FeatureInfo)?.name == CHINA }) {
                            HookDiagnostics.applied(FEATURE, "$CHINA left out of the feature list for Play services")
                        }
                    }
                }
            })
        }.getOrDefault(emptySet())
        if (has.isEmpty() || list.isEmpty()) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "hasSystemFeature ${has.size}, getSystemAvailableFeatures ${list.size}")
        } else {
            HookDiagnostics.event(FEATURE, "INSTALLED", "system_server")
        }
    }

    private fun active() = ServerSettings.on(SETTING) && !ServerSettings.on(HookDiagnostics.killSwitch(FEATURE))

    /** Whether the binder caller is Play services' uid, in any user. */
    private fun fromGms(): Boolean = isGmsUid(Binder.getCallingUid())

    /** Whether [uid] is Play services' (with Google Services Framework), in any user; false until boot phase 550. */
    internal fun isGmsUid(uid: Int): Boolean {
        val id = gmsAppId.takeIf { it >= 0 } ?: resolveGms() ?: return false
        return uid % UIDS_PER_USER == id
    }

    private fun resolveGms(): Int? {
        val context = ServerSettings.context() ?: return null
        return runCatching { context.packageManager.getPackageUid(GMS, 0) % UIDS_PER_USER }.getOrNull()?.also { gmsAppId = it }
    }

    /**
     * On system_server's main thread: the first value is the boot's, later ones restart Play services.
     * At boot the two keys arrive one after the other; until both are read the state is not known yet
     * (otherwise the second read would look like a change and restart Play services).
     */
    private fun changed() {
        if (!ServerSettings.loaded(SETTING) || !ServerSettings.loaded(HookDiagnostics.killSwitch(FEATURE))) return
        val now = active()
        val before = last
        last = now
        if (before == null || before == now) return
        val context = ServerSettings.context() ?: return
        restartGms(context, now)
    }

    private fun restartGms(context: Context, on: Boolean) = HookDiagnostics.attempt(FEATURE, "restart Play services") {
        val id = gmsAppId.takeIf { it >= 0 } ?: resolveGms() ?: return@attempt
        val manager = context.getSystemService(ActivityManager::class.java) ?: return@attempt
        val processes = manager.runningAppProcesses.orEmpty().filter { it.uid % UIDS_PER_USER == id }
        processes.forEach { Process.killProcess(it.pid) }
        val names = processes.joinToString { it.processName }
        HookDiagnostics.applied(FEATURE, "China mode ${if (on) "off" else "on"}: Play services restarted ($names)")
    }
}
