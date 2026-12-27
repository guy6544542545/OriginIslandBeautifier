package zrx.zeroxware.core
import zrx.zeroxware.island.IslandPlayerExtras

import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.applaunch.AppLaunchMotion
import zrx.zeroxware.applaunch.SearchLaunch
import zrx.zeroxware.glass.GlassShader
import zrx.zeroxware.glass.GlassStyleHook
import zrx.zeroxware.google.CircleSearch
import zrx.zeroxware.google.FcmWake
import zrx.zeroxware.google.GmsGlobal
import zrx.zeroxware.icons.NotificationGlassHook
import zrx.zeroxware.icons.OriginOs7IconHook
import zrx.zeroxware.island.Island
import zrx.zeroxware.island.IslandCoverFlip
import zrx.zeroxware.island.IslandGlass
import zrx.zeroxware.island.IslandKaraoke
import zrx.zeroxware.island.IslandVisualizer
import zrx.zeroxware.island.LockIslandHook
import zrx.zeroxware.launcher.GoogleFeed
import zrx.zeroxware.launcher.HomeDeclutter
import zrx.zeroxware.launcher.IconJiggle
import zrx.zeroxware.launcher.ShakeToFall
import zrx.zeroxware.launcher.ShortcutResize
import zrx.zeroxware.notificationcenter.ClearAllButton
import zrx.zeroxware.notificationcenter.CoverSheet
import zrx.zeroxware.player.IslandPlayerHook
import zrx.zeroxware.player.PlayerLyrics
import zrx.zeroxware.system.EdgeKeysHook
import zrx.zeroxware.system.EdgeKeysRelay
import zrx.zeroxware.system.ImeSwitchKey
import zrx.zeroxware.system.ServerSettings
import zrx.zeroxware.system.SoftRebootSlide
import zrx.zeroxware.systemapps.AboutBannerHook
import zrx.zeroxware.systemapps.AboutSpecsHook
import zrx.zeroxware.systemapps.AospInstaller
import zrx.zeroxware.systemui.AospElementsHook
import zrx.zeroxware.systemui.LockListOverlap
import zrx.zeroxware.systemui.LockscreenClockHook
import zrx.zeroxware.systemui.LockscreenNotificationsHook
import zrx.zeroxware.systemui.SpecialServices
import zrx.zeroxware.systemui.SystemNotices
import zrx.zeroxware.systemui.VpnBadge
import zrx.zeroxware.tilt.IconParallax
import zrx.zeroxware.tilt.ShadeParallax

/**
 * Which hooks each scoped process gets. Every install is guarded on its own, so a class missing
 * from this firmware skips that one feature (with a CLASS_MISSING / INSTALL_ERROR record) and
 * leaves the rest of the process hooked.
 */
object HookRouter {
    const val SYSTEMUI = "com.android.systemui"
    const val PLUGIN = "com.vivo.systemuiplugin"
    const val LAUNCHER = "com.bbk.launcher2"
    const val GLOBAL_SEARCH = "com.vivo.globalsearch"
    /** vivo's music card app: the full Origin player the control center card opens is its window. */
    const val MUSIC_CARD = "com.vivo.musicwidgetmix"
    const val SYSTEM = "android"
    /** Settings app: the About phone banner and spec rows. */
    const val SETTINGS = "com.android.settings"
    /** vivo's screenshot service: it reports which apps saw a screenshot. */
    const val SMARTSHOT = "com.vivo.smartshot"

    fun handle(target: HookPackage) {
        val loader = target.classLoader
        if (target.packageName in GlassShader.PACKAGES) guarded("GlassShader") { GlassShader.install(target.processName) }
        if (target.packageName in GlassStyleHook.PACKAGES) guarded("GlassStyleHook") { GlassStyleHook.install() }
        when (target.packageName) {
            SYSTEM -> {
                guarded("ServerSettings") { ServerSettings.install(loader) }
                guarded("EdgeKeys") { EdgeKeysRelay.install(loader) }
                guarded("CircleSearch") { CircleSearch.installSystemServer(loader) }
                guarded("GmsGlobal") { GmsGlobal.installSystemServer(loader) }
                guarded("FcmWake") { FcmWake.installSystemServer(loader) }
                guarded("SoftRebootSlide") { SoftRebootSlide.installSystemServer(loader) }
            }
            // Only the Google app's own processes: another scoped process that loads Google's code
            // (a package context with code) would get the Pixel fields and the features too.
            CircleSearch.GOOGLE -> if (target.processName?.substringBefore(':') != CircleSearch.GOOGLE) {
                HookDiagnostics.event("CircleSearch", "NOT_APPLIED", "Google's code in ${target.processName}")
            } else {
                guarded("CircleSearch") { CircleSearch.installGoogle() }
                // The Google app is a keyboard too (Google voice typing). OriginOs7Entry gives the
                // keyboard hooks only to packages outside ScopeTargets.allowed, so its bar gets them here.
                guarded("ImeSwitchKey") { ImeSwitchKey.install() }
            }
            SYSTEMUI -> {
                guarded("EdgeKeys") { EdgeKeysHook.install(loader) }
                guarded("Island") { Island.install(loader) }
                guarded("IslandVisualizer") { IslandVisualizer.install(null) }
        guarded("IslandGlass") { IslandGlass.install(loader) }
                guarded("IslandPlayerExtras") { IslandPlayerExtras.install(loader) }
        guarded("IslandCoverFlip") { IslandCoverFlip.install(loader) }
        guarded("IslandKaraoke") { IslandKaraoke.install(loader) }
                guarded("ShakeControlCenter") { ShakeToFall.installControlCenter() }
                guarded("ShadeParallax") { ShadeParallax.install(loader) }
                guarded("CoverSheet") { CoverSheet.install(loader) }
                guarded("ClearAllButton") { ClearAllButton.install(loader) }
                guarded("AospElementsHook") { AospElementsHook.install(loader) }
                guarded("NotificationGlassHook") { NotificationGlassHook.install(loader) }
                guarded("LockscreenClockHook") { LockscreenClockHook.install() }
                guarded("LockscreenNotificationsHook") { LockscreenNotificationsHook.install(loader) }
                guarded("LockscreenNotificationsHook") { LockListOverlap.install(loader) }
                guarded("LockIslandHook") { LockIslandHook.install(loader) }
                guarded("IslandPlayerHook") { IslandPlayerHook.install() }
                guarded("IslandPlayerHook") { IslandPlayerHook.installMixCard() }
                guarded("SystemNotices") { SystemNotices.installClipboardListener(loader) }
                guarded("VpnBadge") { VpnBadge.install(loader) }
                guarded("SpecialServices") { SpecialServices.install(loader) }
                guarded("SoftRebootSlide") { SoftRebootSlide.install() }
            }
            PLUGIN -> {
                guarded("Island") { Island.install(loader) }
                guarded("IslandVisualizer") { IslandVisualizer.install(loader) }
        guarded("IslandGlass") { IslandGlass.install(loader) }
        guarded("IslandCoverFlip") { IslandCoverFlip.install(loader) }
        guarded("IslandKaraoke") { IslandKaraoke.install(loader) }
                guarded("IslandPlayerExtras") { IslandPlayerExtras.install(loader) }
                guarded("IslandPlayerHook") { IslandPlayerHook.installIsland(loader) }
            }
            MUSIC_CARD -> {
                guarded("IslandGlass") { IslandGlass.install(loader) }
                guarded("IslandCoverFlip") { IslandCoverFlip.install(loader) }
                guarded("IslandPlayerExtras") { IslandPlayerExtras.install(loader) }
                guarded("IslandPlayerHook") { IslandPlayerHook.installMusicCard(loader) }
                guarded("PlayerLyrics") { PlayerLyrics.install(loader) }
            }
            SETTINGS -> {
                guarded("AboutBannerHook") { AboutBannerHook.install() }
                guarded("AboutSpecsHook") { AboutSpecsHook.install() }
            }
            SMARTSHOT -> guarded("SystemNotices") { SystemNotices.installSmartShot() }
            AospInstaller.PACKAGE -> guarded("AospInstaller") { AospInstaller.install(loader) }
            GLOBAL_SEARCH -> if (target.processName == GLOBAL_SEARCH) {
                guarded(AppLaunchMotion.FEATURE) { SearchLaunch.installSearch() }
            }
            LAUNCHER -> {
                guarded("ShakeToFall") { ShakeToFall.install(loader) }
                guarded("IconParallax") { IconParallax.install(loader) }
                guarded("IconJiggle") { IconJiggle.install(loader) }
                guarded("OriginOs7IconHook") { OriginOs7IconHook.install(loader) }
                guarded("HomeDeclutter") { HomeDeclutter.install(loader) }
                guarded("ShortcutResize") { ShortcutResize.install(loader) }
                guarded("GoogleFeed") { GoogleFeed.install(loader) }
                guarded("CircleSearch") { CircleSearch.installLauncher(loader) }
                guarded("AppLaunchMotion") { AppLaunchMotion.install(loader) }
            }
        }
    }

    private inline fun guarded(feature: String, install: () -> Unit) {
        runCatching(install).onFailure { HookDiagnostics.event(feature, "INSTALL_ERROR", it.toString(), it) }
    }
}

/**
 * vivo's SystemUI plugin is not a scoped package inside SystemUI: SystemUI loads each plugin
 * component with a class loader of its own. Features that hook plugin classes register here and
 * get every such loader once, right when SystemUI loads the component class.
 */
object VivoPlugin {
    private val entries = listOf(
        "com.vivo.systemuiplugin.plugin.portal.VivoKeyguardPluginImpl",
        "com.vivo.systemuiplugin.systemui.qs.VivoQSCenterPluginImpl",
        "com.vivo.systemuiplugin.systemui.qs.VivoQSFragment",
        "com.vivo.systemuiplugin.systemui.volume.VivoVolumeDialogImpl",
        "com.vivo.systemuiplugin.systemui.statusbar.notification.PluginNotificationListenerImpl",
        "com.vivo.systemuiplugin.superx.statusbar.StatusBarIslandImpl"
    )
    private val loaders = Collections.newSetFromMap(WeakHashMap<ClassLoader, Boolean>())
    private val callbacks = CopyOnWriteArrayList<(ClassLoader) -> Unit>()
    private val installed = AtomicBoolean(false)

    fun onLoaded(callback: (ClassLoader) -> Unit) {
        callbacks += callback
        synchronized(loaders) { loaders.toList() }.forEach { loader -> deliver(callback, loader) }
        if (!installed.compareAndSet(false, true)) return
        entries.forEach { name ->
            ClassWatcher.watch(name, null) { type ->
                val loader = type.classLoader ?: return@watch
                if (synchronized(loaders) { loaders.add(loader) }) callbacks.forEach { deliver(it, loader) }
            }
        }
    }

    private fun deliver(callback: (ClassLoader) -> Unit, loader: ClassLoader) =
        runCatching { callback(loader) }.onFailure { HookDiagnostics.event("VivoPlugin", "CALLBACK_ERROR", loader.toString(), it) }

    /** The class [name] of a plugin [loader], or null with a CLASS_MISSING record. */
    fun find(loader: ClassLoader, name: String): Class<*>? = runCatching { HookDiagnostics.findClass(name, false, loader) }.getOrNull()
}
