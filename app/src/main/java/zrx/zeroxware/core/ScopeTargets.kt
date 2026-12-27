package zrx.zeroxware.core

import android.content.Context
import android.provider.Settings
import zrx.zeroxware.app.Keys
import zrx.zeroxware.applaunch.SearchLaunch
import zrx.zeroxware.google.CircleSearch
import zrx.zeroxware.google.FcmWake
import zrx.zeroxware.google.GmsGlobal
import zrx.zeroxware.system.EdgeKeys
import zrx.zeroxware.system.ImeSwitchKey
import zrx.zeroxware.systemapps.AboutSpecs
import zrx.zeroxware.systemapps.AospInstaller
import zrx.zeroxware.systemui.SystemNotices

/** The packages the module works in, and which of them the switched-on features need in its Vector scope. */
object ScopeTargets {
    /** Switches whose hooks live in system_server: they need the framework row and a restart that loaded the module there. */
    val SERVER_KEYS = setOf(EdgeKeys.SETTING_ENABLED, EdgeKeys.SETTING_POWER_ASSISTANT, CircleSearch.SETTING, GmsGlobal.SETTING, FcmWake.SETTING)

    private val ALWAYS = listOf(HookRouter.LAUNCHER, HookRouter.SYSTEMUI, HookRouter.PLUGIN)
    val allowed = ALWAYS.toSet() +
        setOf(HookRouter.SYSTEM, HookRouter.MUSIC_CARD, HookRouter.SETTINGS, HookRouter.SMARTSHOT, HookRouter.GLOBAL_SEARCH,
            AospInstaller.PACKAGE, CircleSearch.GOOGLE)

    fun required(context: Context): List<String> {
        val resolver = context.contentResolver
        fun text(key: String): String? = Settings.Global.getString(resolver, key)
        fun on(key: String) = Settings.Global.getInt(resolver, key, 0) == 1
        val result = LinkedHashSet(ALWAYS)
        if (SERVER_KEYS.any(::on)) result += HookRouter.SYSTEM
        if (on(CircleSearch.SETTING)) result += CircleSearch.GOOGLE
        if (on(SearchLaunch.SETTING)) result += HookRouter.GLOBAL_SEARCH
        if (on(Keys.ISLAND_LIKE) || on(Keys.ISLAND_PLAYBACK_MODE) || on(Keys.PLAYER_LYRICS)) result += HookRouter.MUSIC_CARD
        val banner = text(Keys.ABOUT_BANNER)
        if (!banner.isNullOrEmpty() && banner != "0" || AboutSpecs.rows.any { !text(it.key).isNullOrEmpty() }) result += HookRouter.SETTINGS
        if (Settings.Global.getInt(resolver, SystemNotices.SETTING_SCREENSHOT, 0) != 0) result += HookRouter.SMARTSHOT
        if (on(AospInstaller.SETTING)) result += AospInstaller.PACKAGE
        val installed = result.filter { it == HookRouter.SYSTEM || isInstalled(context, it) }
        // The switch key under the keyboard is drawn by each keyboard's own process.
        val keyboards = if (on(ImeSwitchKey.SETTING) || on(ImeSwitchKey.SETTING_SWAP)) ImeSwitchKey.keyboards(context) else emptyList()
        return installed + keyboards.filter { it !in result }
    }

    private fun isInstalled(context: Context, name: String) = runCatching { context.packageManager.getApplicationInfo(name, 0) }.isSuccess

    /**
     * Vector's name for system_server in a scope. Only a row of this name loads the module there
     * (`ConfigCache`); a row "android" is a package's own and loads it nowhere, so the framework is
     * asked for, and counted, by this name.
     */
    private const val FRAMEWORK = "system"

    /** The scope as Vector lists it, in the names of [required] ("android" for the framework). */
    fun granted(scope: List<String>): List<String> =
        scope.filter { it != HookRouter.SYSTEM }.map { if (it == FRAMEWORK) HookRouter.SYSTEM else it }

    /** [required] names as a scope request takes them. */
    fun requestNames(packages: List<String>): List<String> = packages.map { if (it == HookRouter.SYSTEM) FRAMEWORK else it }

    /** Packages that load the module only once restarted after the scope took them in: they may be running already. */
    fun restartAfterGrant(context: Context, approved: Collection<String>): List<String> {
        val keyboards = ImeSwitchKey.installed(context)
        return approved.filter { it == AospInstaller.PACKAGE || it == CircleSearch.GOOGLE || it == HookRouter.GLOBAL_SEARCH || it in keyboards }
    }

    /**
     * Packages in the scope the module does nothing in: neither a target nor a keyboard (one taken
     * in by Vector's "include new apps", say). They leave the scope again.
     */
    fun unused(context: Context, scope: Collection<String>): List<String> {
        val keyboards = ImeSwitchKey.installed(context)
        // A phone always has a keyboard: none read means the list failed, and nothing is removed.
        if (keyboards.isEmpty()) return emptyList()
        return scope.filter { it !in allowed && it != FRAMEWORK && it !in keyboards }
    }
}
