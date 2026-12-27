package zrx.zeroxware.icons

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.HookDiagnostics

/**
 * The app a downloaded package without a home screen icon belongs to. Galaxy Wearable installs a
 * plugin per watch (`com.samsung.wearable.watch7plugin`), and the plugin posts the watch's
 * notifications with its own black "Wear" tile.
 *
 * The app that asked for the install (`InstallSourceInfo.originatingPackageName`) says it, but
 * only to a caller holding INSTALL_PACKAGES, which SystemUI does not. Then the host is the
 * downloaded app with an icon, signed with the same key, that declares the most of the
 * permissions the package asks for: Galaxy Wearable declares a dozen of the plugin's, Samsung's
 * Smart Switch (signed alike, it backs the watch up) one. A tie names no host.
 */
internal object PluginHosts {
    /** Stores, installers and file managers install apps for others: their icon is no plugin's. */
    private val NOT_HOSTS = setOf(
        "com.android.vending", "com.bbk.appstore", "com.vivo.appstore", "com.android.packageinstaller",
        "com.google.android.packageinstaller", "com.android.shell", "com.android.filemanager", "com.google.android.apps.nbu.files",
    )

    /** Hosts by package; empty for a package without one. */
    private val known = ConcurrentHashMap<String, String>()

    /** The host of [pkg]; null for every package that is no plugin. */
    fun of(context: Context, pkg: String): String? = known.getOrPut(pkg) {
        runCatching { find(context.packageManager, pkg) }
            .onFailure { HookDiagnostics.event(NotificationGlassHook.FEATURE, "NOT_APPLIED", "plugin host of $pkg", it) }.getOrNull().orEmpty()
    }.takeIf { it.isNotEmpty() }

    private fun find(pm: PackageManager, pkg: String): String? {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        val app = info.applicationInfo ?: return null
        if (app.isSystem || pm.getLaunchIntentForPackage(pkg) != null) return null
        installer(pm, pkg)?.let { return it }
        val asked = info.requestedPermissions.orEmpty().toSet()
        val ties = signedAlike(pm, pkg).associateWith { host ->
            runCatching { pm.getPackageInfo(host, PackageManager.GET_PERMISSIONS).permissions.orEmpty().count { it.name in asked } }.getOrDefault(0)
        }
        val ranked = ties.entries.sortedByDescending { it.value }
        return ranked.firstOrNull()?.takeIf { it.value > (ranked.getOrNull(1)?.value ?: -1) }?.key.also {
            HookDiagnostics.event(NotificationGlassHook.FEATURE, "HOST", "$pkg: permissions shared with apps signed alike $ties -> $it")
        }
    }

    /** The app with an icon that asked for or started the install of [pkg]. */
    private fun installer(pm: PackageManager, pkg: String): String? {
        val source = runCatching { pm.getInstallSourceInfo(pkg) }.getOrNull() ?: return null
        return listOfNotNull(source.originatingPackageName, source.initiatingPackageName).firstOrNull { host ->
            host != pkg && host !in NOT_HOSTS && runCatching { pm.getLaunchIntentForPackage(host) }.getOrNull() != null
        }
    }

    /** The downloaded apps with an icon that are signed with the key of [pkg]. */
    private fun signedAlike(pm: PackageManager, pkg: String): List<String> =
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }
            .filter { !it.isSystem && it.packageName != pkg }
            .map { it.packageName }.distinct()
            .filter { pm.checkSignatures(pkg, it) == PackageManager.SIGNATURE_MATCH }
}

internal val ApplicationInfo.isSystem get() = flags and ApplicationInfo.FLAG_SYSTEM != 0
