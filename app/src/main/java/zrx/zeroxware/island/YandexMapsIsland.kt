package zrx.zeroxware.island

import android.app.Application
import android.app.Notification
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.view.View
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.findField

/**
 * Guidance of Yandex Maps and Yandex Navigator in vivo's own navigation island.
 *
 * In the background the app posts its guidance as a notification with RemoteViews of its own.
 * `SuperXCapsuleDataController.addAtomIslandElementToShow` gets a copy rebuilt as a native
 * navigation card ([RouteCard]) from what those views show ([YandexRoute]); the notification in the
 * shade stays as it is, and vivo's own removal listener takes the card down. The expanded card is
 * laid out by [RouteCardLook].
 */
internal object YandexMapsIsland {
    const val SETTING_ENABLED = "zeroxware_island_yandex_maps"
    const val SETTING_RIGHT = "zeroxware_island_yandex_maps_right"
    const val SETTING_LANES = "zeroxware_island_yandex_maps_lanes"
    const val SETTING_TRAFFIC_LIGHT = "zeroxware_island_yandex_maps_traffic_light"

    /** What the right side of the collapsed island shows: values of [SETTING_RIGHT]. */
    const val RIGHT_MANEUVER = 0
    const val RIGHT_TIME = 1
    const val RIGHT_ETA = 2

    const val CONTROLLER = "com.vivo.systemuiplugin.superx.statusbar.SuperXCapsuleDataController"
    const val LEFT_TEMPLATE = "com.vivo.island.template.AtomMainIslandLeftTemplate"
    const val NAVI_TEMPLATE = "com.vivo.notification.template.v2.template.DrivingNaviSuperXTemplate"
    private const val SIDE_TEMPLATE = "com.vivo.island.template.AtomSideIslandTemplate"
    private const val ISLAND_BEAN = "com.vivo.island.data.AtomIslandsBean"

    const val FEATURE = "YandexMapsIsland"
    /** The same card is not posted again within this time. */
    private const val DEDUPE_WINDOW_MS = 15_000L

    private val PACKAGES = setOf("ru.yandex.yandexmaps", "ru.yandex.yandexnavi")
    private val CHANNELS = setOf("bg_notification", "foreground_notification")

    private val hooked = Collections.synchronizedMap(WeakHashMap<Class<*>, Unit>())
    /** Keys of the notifications whose card is up. */
    private val activeKeys = ConcurrentHashMap.newKeySet<String>()
    private val lastPosted = ConcurrentHashMap<String, Posted>()

    private class Posted(val signature: String, val atMs: Long)

    fun enabled() = SettingCache.on(SETTING_ENABLED)

    fun isFromYandex(sbn: StatusBarNotification) = sbn.packageName in PACKAGES

    /**
     * Whether [sbn] is a guidance notification: of the navigation category, or on the guidance
     * channels, which also carry the bare "navigator running" notice standing in for it while the
     * app is on screen. Anything with a progress bar on those channels (an offline maps download)
     * is not guidance: it stays [IslandProgress]'s.
     */
    private fun isNavigation(sbn: StatusBarNotification): Boolean {
        if (!isFromYandex(sbn)) return false
        val notification = sbn.notification ?: return false
        if (notification.category == Notification.CATEGORY_NAVIGATION) return true
        return notification.channelId in CHANNELS && !IslandProgress.showsProgress(notification)
    }

    /** True when [sbn] becomes a navigation card, so [IslandProgress] leaves it alone. */
    fun handles(sbn: StatusBarNotification) = enabled() && isNavigation(sbn)

    fun forget(key: String) {
        activeKeys.remove(key)
        lastPosted.remove(key)
    }

    fun install(loader: ClassLoader) {
        if (Application.getProcessName() == HookRouter.SYSTEMUI) hookController(loader)
        hookLeftCapsule(loader)
        hookSideCapsule(loader)
        load(NAVI_TEMPLATE, loader)?.let(RouteCardLook::install)
    }

    /** The class [name] when it is there and not hooked yet, so one shared by two loaders is hooked once. */
    private fun load(name: String, loader: ClassLoader): Class<*>? =
        runCatching { Class.forName(name, false, loader) }.getOrNull()?.takeIf { hooked.putIfAbsent(it, Unit) == null }

    private fun hookController(loader: ClassLoader) {
        val controller = runCatching { HookDiagnostics.findClass(CONTROLLER, false, loader) }.getOrNull() ?: return
        if (hooked.putIfAbsent(controller, Unit) != null) return
        val method = controller.diagnosticMethod("addAtomIslandElementToShow", StatusBarNotification::class.java)
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val sbn = param.args[0] as? StatusBarNotification ?: return
                if (!isFromYandex(sbn)) return
                if (!enabled()) {
                    if (sbn.key in activeKeys) {
                        forget(sbn.key)
                        deleteCard(loader, sbn.key)
                    }
                    return
                }
                if (!isNavigation(sbn)) return
                val app = Island.application() ?: return
                val route = YandexRoute.read(app, sbn.notification) ?: run {
                    // While the app is on screen, a bare foreground service notice without views
                    // takes the place of the guidance under the same key. The card stays up, or a
                    // standby one goes up at the start of a route: only a package with a card is
                    // kept in the launcher's VivoIslandController, and its window then closes into
                    // the island. Vivo hides the island itself while the app is on top.
                    if (sbn.key in activeKeys) {
                        param.result = null
                        return
                    }
                    YandexRoute.standby(sbn.notification) ?: return
                }
                val card = RouteCard(
                    app, sbn, route,
                    capsuleText = route.capsuleText(SettingCache.int(SETTING_RIGHT, RIGHT_MANEUVER)),
                    lanes = if (SettingCache.int(SETTING_LANES, 1) == 1) route.lanes else emptyList(),
                    light = if (SettingCache.int(SETTING_TRAFFIC_LIGHT, 1) == 1) route.trafficLight else null
                )
                val now = SystemClock.uptimeMillis()
                val previous = lastPosted[sbn.key]
                if (previous != null && previous.signature == card.signature && now - previous.atMs < DEDUPE_WINDOW_MS) {
                    param.result = null
                    return
                }
                param.args[0] = card.build(update = sbn.key in activeKeys)
                activeKeys.add(sbn.key)
                lastPosted[sbn.key] = Posted(card.signature, now)
                // No route text here: streets, maneuvers and times would reach logcat and the
                // diagnostics file, and each update would be a new line kept in memory.
                HookDiagnostics.applied(FEATURE, "nav card ${sbn.packageName}${if (route.isStandby) " (standby)" else ""}")
            }
        })
        HookDiagnostics.event(FEATURE, "REGISTERED", "SuperXCapsuleDataController.addAtomIslandElementToShow")
    }

    private fun deleteCard(loader: ClassLoader, key: String) {
        HookDiagnostics.attempt(FEATURE, "delete nav card") {
            val policy = HookDiagnostics.findClass(Island.POLICY, false, loader)
            policy.diagnosticMethod("sendIslandDelete", String::class.java).apply { isAccessible = true }.invoke(null, key)
            HookDiagnostics.applied(FEATURE, "nav card removed")
        }
    }

    /** The maneuver arrow in the collapsed island goes without vivo's rounded frame for app icons. */
    private fun hookLeftCapsule(loader: ClassLoader) {
        val left = load(LEFT_TEMPLATE, loader) ?: return
        val method = runCatching { left.diagnosticMethod("updateSizeAndPadding") }.getOrNull() ?: return
        val beanField = left.findField("mAtomIslandMainBean") ?: return
        val switcherField = left.findField("mImageSwitcher") ?: return
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val host = param.thisObject ?: return
                val bean = beanField.get(host) ?: return
                if (isNavigationBean(bean)) (switcherField.get(host) as? View)?.let(::unframe)
            }
        })
        HookDiagnostics.event(FEATURE, "REGISTERED", "AtomMainIslandLeftTemplate.updateSizeAndPadding")
    }

    /** The same for the small bubble beside the island. */
    private fun hookSideCapsule(loader: ClassLoader) {
        val side = load(SIDE_TEMPLATE, loader) ?: return
        val beanType = runCatching { Class.forName(ISLAND_BEAN, false, loader) }.getOrNull() ?: return
        val method = runCatching { side.diagnosticMethod("showImageTemplate", beanType) }.getOrNull() ?: return
        val iconField = side.findField("mIconView") ?: return
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val host = param.thisObject ?: return
                val bean = param.args[0] ?: return
                if (isNavigationBean(bean)) (iconField.get(host) as? View)?.let(::unframe)
            }
        })
        HookDiagnostics.event(FEATURE, "REGISTERED", "AtomSideIslandTemplate.showImageTemplate")
    }

    private fun unframe(icon: View) {
        runCatching {
            icon.javaClass.getMethod("setEnableStroke", Boolean::class.javaPrimitiveType).invoke(icon, false)
            icon.clipToOutline = false
        }
    }

    /** Whether vivo's description of an island element [bean] is of our navigation card. */
    private fun isNavigationBean(bean: Any): Boolean = runCatching {
        bean.javaClass.getMethod("getSourcePackageName").invoke(bean) in PACKAGES &&
            bean.javaClass.getMethod("getScene").invoke(bean) == RouteCard.SCENE
    }.getOrDefault(false)
}
