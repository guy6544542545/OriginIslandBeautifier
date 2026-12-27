package zrx.zeroxware.app

import android.content.Context
import java.io.File
import zrx.zeroxware.app.LauncherScripts.DROP_PICTURES
import zrx.zeroxware.app.LauncherScripts.ICON_SCRIPT
import zrx.zeroxware.app.LauncherScripts.NO_THEME
import zrx.zeroxware.app.LauncherScripts.PICTURES_MARK
import zrx.zeroxware.app.LauncherScripts.RELAUNCH_FRESH
import zrx.zeroxware.app.LauncherScripts.RESTART_SYSTEMUI
import zrx.zeroxware.app.LauncherScripts.SETTLE
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.HookStatus
import zrx.zeroxware.core.RootResult
import zrx.zeroxware.core.RootShell
import zrx.zeroxware.icons.FluxIcons
import zrx.zeroxware.icons.IconLook
import zrx.zeroxware.icons.IconPackFilter
import zrx.zeroxware.icons.LiveIconPack
import zrx.zeroxware.icons.StagedIcons
import zrx.zeroxware.icons.ThemedIcons
import zrx.zeroxware.systemapps.AboutBannerPicture
import zrx.zeroxware.systemapps.AboutSpecs

/** Everything the app does as root: settings writes, icon themes, restarts, Settings' own files. */
class RootActions(private val context: Context) {
    fun check(): RootResult = RootShell.run("id")

    /**
     * Puts the PNGs of [result] into vivo's theme folder as the launcher's icons. [pixelSearchTint]
     * is kept for the search bar of AOSP themed icons. The theme that is applied on the phone stays
     * as it is; only its icon folder is replaced.
     */
    fun apply(result: StagedIcons, pixelSearchTint: Int?): RootResult = runCatching {
        val dir = File(context.getExternalFilesDir(null), "root").apply { mkdirs() }
        val script = File(dir, "icons.sh").apply {
            writeText("$SETTLE\n$ICON_SCRIPT")
            setReadable(true, false)
        }
        RootShell.run("sh '${script.absolutePath}' '${result.stage.absolutePath}' '${pixelSearchTint ?: "none"}'").let {
            if (NO_THEME in it.message) RootResult(false, t(
                "Сначала примените любую тему в приложении «Темы», затем повторите",
                "Apply any theme in vivo's Themes app first, then try again")) else it
        }
    }.getOrElse { RootResult(false, it.message ?: "Unable to stage the icons") }

    fun applyIconPack(packageName: String, autoRecolor: Boolean, replaceBackground: Boolean): RootResult {
        if (!IconPackFilter.isPackageName(packageName)) return RootResult(false, "Invalid icon pack package")
        val installed = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess
        if (!installed) return RootResult(false, "Icon pack is not installed")
        return restarting(listOf(
            "settings put global ${LiveIconPack.SETTING_PACK} '$packageName'",
            packOptions(autoRecolor, replaceBackground),
            "settings put global ${FluxIcons.SETTING} 0",
            "settings put global ${Keys.THEMED_ICONS} 0",
            "settings put system themed_icon_enabled 0",
            "settings put secure themed_icon_enabled 0",
            "settings put system key_system_color_change \$(date +%s)",
            DROP_PICTURES,
            RELAUNCH_FRESH,
        ).joinToString("\n"))
    }

    fun setLiveIconPackOptions(autoRecolor: Boolean, replaceBackground: Boolean): RootResult =
        restarting(packOptions(autoRecolor, replaceBackground) + "\n" + RELAUNCH_FRESH)

    private fun packOptions(autoRecolor: Boolean, replaceBackground: Boolean) =
        "settings put global ${LiveIconPack.SETTING_AUTO_RECOLOR} ${if (autoRecolor) 1 else 0}; " +
            "settings put global ${LiveIconPack.SETTING_REPLACE_BACKGROUND} ${if (replaceBackground) 1 else 0}"

    /**
     * Puts one of the live looks ([IconLook]) on the home screen in place of any other. Flux leaves
     * themed and glass icons set under it: notification icons on glass follow those.
     */
    fun useLook(look: String): RootResult = restarting(listOf(
        listOf(
            LiveIconPack.SETTING_PACK, LiveIconPack.SETTING_AUTO_RECOLOR, LiveIconPack.SETTING_REPLACE_BACKGROUND,
            "zeroxware_pixel_search_aosp_tint", "zeroxware_force_monet_icons"
        ).joinToString("; ") { "settings delete global $it" },
        "settings put global ${FluxIcons.SETTING} ${if (look == IconLook.FLUX) 1 else 0}",
        when (look) {
            IconLook.THEMED -> "settings put global ${ThemedIcons.SETTING_THEMED_GLASS} 0; ${themed(true)}"
            IconLook.GLASS -> "settings put global ${ThemedIcons.SETTING_THEMED_GLASS} 1; " +
                "if [ \"\$(settings get global ${Keys.GLASS_KEEP_ICONS})\" != 1 ]; then ${themed(true)}; fi"
            IconLook.FLUX -> ""
            // vivo's own themed icons are left alone unless this app had turned them on.
            else -> "settings put global ${ThemedIcons.SETTING_THEMED_GLASS} 0; " +
                "if [ \"\$(settings get global ${Keys.THEMED_ICONS})\" = 1 ]; then ${themed(false)}; fi"
        },
        DROP_PICTURES,
        "restorecon -RF /data/bbkcore/theme 2>/dev/null || true",
        RELAUNCH_FRESH,
    ).joinToString("\n"))

    /** Whether the AOSP pictures are in the theme folder; a theme applied since takes them away. Null without root. */
    fun hasPictures(): Boolean? {
        val answer = RootShell.run("if [ -f /data/bbkcore/theme/icons/$PICTURES_MARK ]; then echo yes; else echo no; fi")
        return if (answer.success) answer.message == "yes" else null
    }

    /** Themed icons on or off, together with vivo's own switches for them. */
    fun themed(on: Boolean): String {
        val v = if (on) 1 else 0
        return listOf(
            "settings put global ${Keys.THEMED_ICONS} $v",
            "settings put system themed_icon_enabled $v",
            "settings put secure themed_icon_enabled $v",
            "settings put system key_icon_color_follow_system $v",
            "settings put system key_system_color_change \$(date +%s)",
        ).joinToString("; ")
    }

    /** Writes a catalog setting; [extra] runs right after, before any restart the setting needs. */
    fun put(key: String, value: String, extra: String = ""): RootResult {
        if (!KEY.matches(key) || !VALUE.matches(value)) return INVALID
        return RootShell.run("settings put global $key '$value'; $extra")
    }

    /** Writes a comma-separated list (package names, Bluetooth addresses); an empty one is deleted. */
    fun putList(key: String, value: String): RootResult {
        if (!KEY.matches(key) || !LIST.matches(value)) return INVALID
        return RootShell.run(if (value.isEmpty()) "settings delete global $key" else "settings put global $key '$value'")
    }

    fun restart(target: Restart): RootResult = restarting(when (target) {
        Restart.LAUNCHER -> RELAUNCH_FRESH
        Restart.SYSTEMUI -> RESTART_SYSTEMUI
    })

    /** The hooked processes' diagnostics, see [HookStatus.COMMAND]; other packages' data needs init's namespace. */
    fun hookLogs(): RootResult = RootShell.run(HookStatus.COMMAND, initNamespace = true)

    /** Apps cannot see other processes in /proc: root names system_server's pid. */
    fun systemServerPid(): Int? = RootShell.run("pidof system_server").takeIf { it.success }?.message?.trim()?.toIntOrNull()

    fun globalSettings(): RootResult = RootShell.run("settings list global")

    /** Lines from [SettingsBackup.importCommand]. */
    fun importGlobal(command: String): RootResult = RootShell.run(command)

    /** Copies the prepared About phone banner into Settings' own data and restarts Settings. */
    fun installAboutBanner(file: File, stamp: Long): RootResult {
        val target = AboutBannerPicture.INSTALLED
        val folder = File(target).parent
        val label = "u:object_r:system_app_data_file:s0"
        // Settings may never have made its files folder: create it as Settings' own.
        val makeFolder = "[ -d '$folder' ] || " +
            "{ mkdir -p '$folder' && chown 1000:1000 '$folder' && chmod 0771 '$folder' && chcon $label '$folder'; }"
        val copy = "cp '${file.absolutePath}' '$target' && chown 1000:1000 '$target' && chmod 0644 '$target' && chcon $label '$target'"
        return RootShell.run("{ $makeFolder; } && $copy && ${stampBanner(stamp)}", initNamespace = true)
    }

    /**
     * Writes hex-encoded About phone spec texts ([AboutSpecs]) and restarts Settings; an empty one is deleted.
     * Goes through init's namespace like the banner: plain `su -c` left the keys unwritten on an X300 Pro.
     * Each row runs on its own: a failed delete of an empty row must not stop the writes after it,
     * and a failed write is echoed into the result message.
     */
    fun setAboutSpecs(values: Map<String, String>): RootResult {
        if (values.any { (key, value) -> !KEY.matches(key) || !HEX.matches(value) }) return INVALID
        val rows = values.map { (key, value) ->
            if (value.isEmpty()) "settings delete global $key >/dev/null 2>&1"
            else "settings put global $key $value || echo \"put $key failed: \$?\""
        }
        return RootShell.run((rows + "am force-stop ${HookRouter.SETTINGS}").joinToString("\n"), initNamespace = true)
    }

    fun resetAboutBanner(): RootResult =
        RootShell.run("rm -f '${AboutBannerPicture.INSTALLED}' && ${stampBanner(0)}", initNamespace = true)

    private fun stampBanner(stamp: Long) = "settings put global ${Keys.ABOUT_BANNER} $stamp && am force-stop ${HookRouter.SETTINGS}"

    /** For a [command] that restarts the launcher or SystemUI: with [LauncherScripts.SETTLE] defined for it. */
    private fun restarting(command: String): RootResult = RootShell.run("$SETTLE\n$command")

    private companion object {
        val KEY = Regex("[a-z0-9_]+")
        val VALUE = Regex("-?[0-9A-Za-z_.]*")
        val LIST = Regex("[0-9A-Za-z_.,:]*")
        val HEX = Regex("[0-9a-f]*")
        val INVALID = RootResult(false, "Invalid setting")
    }
}
