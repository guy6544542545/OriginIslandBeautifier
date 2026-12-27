package zrx.zeroxware.island

import android.app.Application
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Member
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod

/**
 * vivo's SuperX island on OriginOS 7 (SDK 37), opened up for what it leaves out by itself:
 * Android 16 live updates, any app's running progress, and the module's own cards ([IslandCards]).
 *
 * The plugin decides in two places whether a notification may become an island: its policy
 * (`SuperXUtils.shouldLiveUpdateConvertToIsland`) and the card renderer, whose own whitelist
 * otherwise leaves the expanded card empty. Both are answered here; the renderer's callers are
 * deoptimised because ART may have inlined the whitelist into them.
 */
object Island {
    const val SETTING_LIVE_UPDATES = "zeroxware_island_live_updates"
    const val SETTING_ANY_PROGRESS = "zeroxware_island_any_progress"
    const val SETTING_FLASHLIGHT = "zeroxware_island_flashlight"

    private const val TAG = "Island"
    internal const val POLICY = "com.vivo.systemuiplugin.superx.notification.ongoing.SuperXOnGoingNotificationPolicy"
    internal const val LISTENER = "com.vivo.systemuiplugin.systemui.statusbar.notification.PluginNotificationListenerImpl"
    private const val CAPSULE = "com.vivo.island.view.DynamicCapsuleContainer"
    private const val CONTENT = "com.vivo.island.view.CapsuleContentView"
    private const val UTILS = "com.vivo.notification.template.v2.SuperXUtils"
    private const val TEMPLATES = "com.vivo.notification.template.v2.SuperXTemplateUtils"
    private const val CUSTOM_TEMPLATE = "com.vivo.notification.template.v2.template.CustomSuperXTemplate"
    private const val PROGRESS_HANDLER = "com.vivo.systemuiplugin.superx.notification.stylehandler.ProgressStyleHandler"
    /** vivo's own flashlight island, from 17.1.13.26 (stepless torch phones). */
    private const val VIVO_TORCH = "com.vivo.systemuiplugin.notification.superx.content.FlashlightSuperXMsgManager"
    private const val SUPERX_OPERATION = "notification.superx.operation"
    /** SuperX operation that takes a card away. */
    private const val SUPERX_CANCEL = 2
    /** The expanded card's container in the capsule. */
    private const val EXPANDED = "cap_expanded"
    /** vivo's capsule state for the expanded card. */
    private const val STATE_EXPANDED = 4

    private val INT = Int::class.javaPrimitiveType
    private val BOOLEAN = Boolean::class.javaPrimitiveType

    private val attached = Collections.synchronizedMap(WeakHashMap<ClassLoader, Unit>())
    private val hooked = Collections.synchronizedMap(WeakHashMap<Class<*>, Unit>())
    private val watching = AtomicBoolean(false)

    fun install(loader: ClassLoader) {
        if (Build.VERSION.SDK_INT < 37) {
            HookDiagnostics.event(TAG, "NOT_APPLIED", "island hooks need OriginOS 7")
            return
        }
        attach(loader)
        HookDiagnostics.guarded(TAG, "offset") { IslandOffset.install(loader) }
        // The plugin comes with its own class loader, created after SystemUI starts.
        if (watching.compareAndSet(false, true)) for (name in listOf(
            LISTENER, POLICY, CAPSULE,
            YandexMapsIsland.CONTROLLER, YandexMapsIsland.LEFT_TEMPLATE, YandexMapsIsland.NAVI_TEMPLATE
        )) {
            ClassWatcher.watch(name, null) { type -> type.classLoader?.let(::attach) }
        }
    }

    private fun attach(loader: ClassLoader) {
        if (attached.putIfAbsent(loader, Unit) != null) return
        HookDiagnostics.guarded(TAG, "gate") { openGate(loader) }
        HookDiagnostics.guarded(TAG, "policy") { followPolicy(loader) }
        HookDiagnostics.guarded(TAG, "capsule") { hookCapsule(loader) }
        HookDiagnostics.guarded(TAG, "left text") { leftText(loader) }
        HookDiagnostics.guarded(TAG, "yandex maps") { YandexMapsIsland.install(loader) }
        HookDiagnostics.guarded(TAG, "vivo torch") { quietVivoTorch(loader) }
        IslandCards.start(loader)
    }

    /** True the first time [type] is seen, so a class shared by two loaders is hooked once. */
    private fun first(type: Class<*>) = hooked.putIfAbsent(type, Unit) == null

    private fun type(name: String, loader: ClassLoader) = HookDiagnostics.findClass(name, false, loader)

    private fun hook(member: Member, before: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
                     after: ((XC_MethodHook.MethodHookParam) -> Unit)? = null, priority: Int = 50) {
        HookBridge.hookMethod(member, object : DiagnosticHook(priority) {
            override fun beforeSafe(param: MethodHookParam) { before?.invoke(param) }
            override fun afterSafe(param: MethodHookParam) { after?.invoke(param) }
        })
    }

    private fun openGate(loader: ClassLoader) {
        val utils = type(UTILS, loader)
        if (!first(utils)) return
        hook(utils.diagnosticMethod("shouldLiveUpdateConvertToIsland", StatusBarNotification::class.java), before = { param ->
            val sbn = param.args[0] as? StatusBarNotification
            if (sbn != null && admitted(sbn)) param.result = true
        })
        val templates = type(TEMPLATES, loader)
        val layout = templates.diagnosticMethod("getTemplateLayoutId", StatusBarNotification::class.java, INT)
        val content = type(CUSTOM_TEMPLATE, loader)
            .diagnosticMethod("applyContent", StatusBarNotification::class.java, INT, BOOLEAN)
        HookBridge.deoptimize(TAG, layout)
        HookBridge.deoptimize(TAG, content)
        hook(templates.diagnosticMethod("isLiveNotification", StatusBarNotification::class.java), before = { param ->
            val sbn = param.args[0] as? StatusBarNotification
            if (sbn != null && rendered(sbn)) param.result = true
        })
        hook(layout, after = { param ->
            val sbn = param.args[0] as? StatusBarNotification
            if (sbn != null && param.args[1] == 2 && rendered(sbn)) {
                if ((param.result as? Int ?: 0) > 0) HookDiagnostics.applied(TAG, "expanded layout found")
                else HookDiagnostics.event(TAG, "NOT_APPLIED", "no expanded layout")
            }
        })
    }

    /**
     * From 17.1.13.26 vivo posts an island of its own while the torch is on (`FLASH_LIGHT`,
     * notification 10001): with our flashlight card on it would stand next to [TorchCard]. Every
     * open and update of it goes through `notifySuperXNotification`; with ours on they are
     * dropped. Its cancel still passes, so a card vivo opened before ours was switched on goes.
     */
    private fun quietVivoTorch(loader: ClassLoader) {
        val manager = runCatching { Class.forName(VIVO_TORCH, false, loader) }.getOrNull() ?: return
        if (!first(manager)) return
        hook(manager.diagnosticMethod("notifySuperXNotification", Bundle::class.java, String::class.java), before = { param ->
            val extras = param.args[0] as? Bundle ?: return@hook
            if (torch() && extras.getInt(SUPERX_OPERATION, -1) != SUPERX_CANCEL) param.result = null
        })
        HookDiagnostics.event(TAG, "REGISTERED", "vivo torch island gives way to ours")
    }

    /**
     * The policy's listener sees every notification the island may take. Running progress is
     * rebuilt into a SuperX progress card on its way in; only this listener gets the copy.
     */
    private fun followPolicy(loader: ClassLoader) {
        val policy = NativeIsland.policy(loader)
        val type = NativeIsland.listener(policy).javaClass
        if (!first(type)) return
        hook(type.diagnosticMethod("onSuperXNotificationArrived", StatusBarNotification::class.java), before = { param ->
            val sbn = param.args[0] as? StatusBarNotification ?: return@hook
            val notification = sbn.notification
            if (YandexMapsIsland.handles(sbn) || IslandProgress.isConverted(notification)) return@hook
            if (liveUpdates() && IslandProgress.isLiveUpdate(notification)) return@hook
            if (progressFrom(sbn) && IslandProgress.isRunning(notification)) {
                param.args[0] = IslandProgress.convert(sbn, NativeIsland.isShown(sbn.key))
            }
        }, after = { param ->
            val sbn = param.args[0] as? StatusBarNotification
            if (sbn != null && !param.hasThrowable()) NativeIsland.settle(policy, sbn, rendered(sbn))
        })
        hook(type.diagnosticMethod("onSuperXNotificationRemoved", StatusBarNotification::class.java, INT), after = { param ->
            (param.args[0] as? StatusBarNotification)?.let {
                NativeIsland.forget(it.key)
                YandexMapsIsland.forget(it.key)
            }
        })
    }

    /**
     * The capsule's expanded card. vivo's own flashlight card (a plain progress card titled
     * [TorchIsland.title]) gives way to [TorchCard]. That card is narrower, like the iPhone's, so
     * `cap_expanded`, which vivo lays out across the screen and centres on the cutout by its
     * width, wraps it; every other card gets the full width back. The rest only records vivo
     * expanding the capsule and filling the card: the plugin refreshes it on its own.
     */
    private fun hookCapsule(loader: ClassLoader) {
        val capsule = type(CAPSULE, loader)
        if (first(capsule)) hook(capsule.diagnosticMethod("updateDataDisplay", INT, BOOLEAN), after = { param ->
            if (param.args[0] == STATE_EXPANDED && anyOn()) HookDiagnostics.event(TAG, "EXPANSION_REQUESTED", "state $STATE_EXPANDED")
        })
        val content = type(CONTENT, loader)
        if (!first(content)) return
        hook(content.diagnosticMethod("setContentView", View::class.java), priority = Int.MAX_VALUE, before = { param ->
            val host = param.thisObject as? View
            val card = param.args[0] as? View
            if (host != null && card != null && card !is TorchCard && torch() && isExpanded(host)) {
                val flashlight = mentions(card, TorchIsland.title)
                // Each level the card sets reposts the capsule, and vivo refills the card. A new
                // TorchCard would take the old one off under the finger: the rest of the drag then
                // reaches vivo's swipe helper, and an upward one closes the island. The card shown
                // already stays (vivo keeps a content view it is handed again).
                if (flashlight) param.args[0] = shownTorch(host) ?: TorchCard(host.context)
                host.layoutParams?.let { params ->
                    val width = if (flashlight) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
                    if (params.width != width) host.layoutParams = params.also { it.width = width }
                }
                if (flashlight) HookDiagnostics.applied(TAG, "torch card")
            }
        }, after = { param ->
            val host = param.thisObject as? View
            if (host != null && anyOn() && isExpanded(host)) {
                if (param.args[0] != null) HookDiagnostics.applied(TAG, "expanded card filled")
                else HookDiagnostics.event(TAG, "NOT_APPLIED", "expanded card emptied")
            }
        })
    }

    /** The [TorchCard] that `CapsuleContentView` [host] holds as its content now, if any. */
    private fun shownTorch(host: View): TorchCard? =
        runCatching { host.javaClass.getMethod("getContentView").invoke(host) as? TorchCard }
            .onFailure { HookDiagnostics.event(TAG, "NOT_APPLIED", "content view of the card", it) }
            .getOrNull()
            ?.takeIf { it.parent === host }

    private fun isExpanded(view: View) = view.id != View.NO_ID &&
        runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull() == EXPANDED

    private fun mentions(view: View, text: String): Boolean = when {
        view.contentDescription?.contains(text, ignoreCase = true) == true -> true
        view is TextView && view.text?.contains(text, ignoreCase = true) == true -> true
        view is ViewGroup -> (0 until view.childCount).any { mentions(view.getChildAt(it), text) }
        else -> false
    }

    /**
     * The left half of the collapsed island. CN firmware shows only the small icon there
     * (template 101); the module's cards can ask for text after the icon (template 1), text alone
     * (template 2), or a colour icon in place of the small one; see [IslandCards.LEFT_TEXT].
     */
    private fun leftText(loader: ClassLoader) {
        val handler = runCatching { type(PROGRESS_HANDLER, loader) }.getOrNull() ?: return
        if (!first(handler)) return
        HookBridge.hookAllMethods(handler, "buildLeftIsland", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val sbn = param.args.firstOrNull() as? StatusBarNotification ?: return
                val bean = param.result ?: return
                val extras = sbn.notification.extras
                val text = extras.getCharSequence(IslandCards.LEFT_TEXT)
                val icon = extras.getParcelable(IslandCards.LEFT_ICON, Icon::class.java)
                if (text == null && icon == null) return
                val bare = extras.getBoolean(IslandCards.LEFT_BARE)
                val type = bean.javaClass
                if (text != null) type.getMethod("setLeftTemplate", INT).invoke(bean, if (bare) 2 else 1)
                if (!bare) type.getMethod("setLeftIcon", Icon::class.java).invoke(bean, icon ?: sbn.notification.smallIcon)
                if (text != null) type.getMethod("setLeftContent", CharSequence::class.java).invoke(bean, text)
                HookDiagnostics.applied(TAG, "left side of ${sbn.tag}")
            }
        })
    }

    /** May [sbn] become an island at all? */
    private fun admitted(sbn: StatusBarNotification): Boolean {
        if (YandexMapsIsland.handles(sbn)) return false
        val notification = sbn.notification
        return IslandCards.isOurs(sbn.tag) ||
            liveUpdates() && IslandProgress.isLiveUpdate(notification) ||
            progressFrom(sbn) && IslandProgress.isRunning(notification) && IslandProgress.isProgressStyle(notification)
    }

    /** Is [sbn] one of the cards the renderer must draw although its whitelist says no? */
    private fun rendered(sbn: StatusBarNotification): Boolean {
        if (YandexMapsIsland.handles(sbn)) return false
        val notification = sbn.notification
        if (!IslandProgress.isDrawn(notification)) return false
        return IslandCards.isOurs(sbn.tag) ||
            anyProgress() && IslandProgress.isConverted(notification) ||
            liveUpdates() && IslandProgress.isLiveUpdate(notification)
    }

    /** "Any progress" is on and [sbn]'s app is not excluded from it. */
    private fun progressFrom(sbn: StatusBarNotification) =
        anyProgress() && sbn.packageName !in ProgressExclusions.read()

    internal fun application(): Application? = HookDiagnostics.currentApplication()

    /** `isLiveNotification` asks for every notification on each list pass: values come from [SettingCache]. */
    private fun on(key: String) = SettingCache.on(key)

    internal fun liveUpdates() = on(SETTING_LIVE_UPDATES)
    internal fun anyProgress() = on(SETTING_ANY_PROGRESS)
    internal fun torch() = on(SETTING_FLASHLIGHT)
    internal fun bluetooth() = on(BluetoothIsland.SETTING_ENABLED)

    private fun anyOn() = liveUpdates() || anyProgress() || torch() || bluetooth() || YandexMapsIsland.enabled() || IslandCards.noticesOn()
}
