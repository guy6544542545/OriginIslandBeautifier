package zrx.zeroxware.core

import android.content.Context
import java.util.zip.ZipFile
import zrx.zeroxware.BuildConfig

/**
 * This APK's assets from any process: hooked apps (SystemUI) have no AssetManager for the module,
 * so the files are read straight out of the installed APK.
 */
object ModuleAssets {
    /** The assets under [names] (paths inside assets/) that exist, by name. */
    fun read(context: Context, names: List<String>): Map<String, ByteArray> = runCatching {
        val apk = context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).sourceDir
        ZipFile(apk).use { zip ->
            names.mapNotNull { name ->
                zip.getEntry("assets/$name")?.let { entry -> name to zip.getInputStream(entry).use { it.readBytes() } }
            }.toMap()
        }
    }.onFailure { HookDiagnostics.event("ModuleAssets", "ERROR", names.firstOrNull().orEmpty(), it) }.getOrDefault(emptyMap())
}
