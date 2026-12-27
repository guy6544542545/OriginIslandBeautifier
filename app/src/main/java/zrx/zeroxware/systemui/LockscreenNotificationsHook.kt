package zrx.zeroxware.systemui

import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.requireField

/**
 * Lock screen notifications that stay. vivo shows a notification on the lock screen only while it
 * "belongs to the keyguard": the flag is set when it arrives or updates while locked, and
 * `CentralSurfacesImpl.hideKeyguard` clears it on every unlock, so whatever was seen once is left
 * to the shade. After a SystemUI restart vivo also hides everything older than the lock.
 *
 * With the switch on, every notification counts as a lock screen one while vivo's own filter
 * (`vivoKeyguardNotificationFilter`) decides, and gets its own flag back right after, so turning
 * the switch off gives vivo's behaviour back at once. The rest of the filter stays: the per-app
 * lock screen switch, low priority, focus mode, ongoing rules. A notification it lets through is
 * marked as shown on the lock screen too, so an app set to hide details there keeps them hidden.
 * Applies live: a change re-runs vivo's keyguard filter.
 *
 * Its other half, the list over the clock, is [LockListOverlap].
 */
object LockscreenNotificationsHook {
    internal const val FEATURE = "LockscreenNotificationsHook"
    private const val PROVIDER = "com.android.systemui.statusbar.notification.interruption.VivoKeyguardNotificationVisibilityProviderImpl"
    private const val ENTRY = "com.android.systemui.statusbar.notification.collection.NotificationEntry"

    @Volatile private var provider: WeakReference<Any>? = null
    private var observing = false
    /** vivo's own flags of the entries being filtered; the filter recurses into group children. */
    private val saved = ThreadLocal.withInitial { ArrayDeque<Pair<Any, Boolean>>() }

    fun install(loader: ClassLoader) {
        val providerType = HookDiagnostics.findClass(PROVIDER, false, loader)
        val entryType = HookDiagnostics.findClass(ENTRY, false, loader)
        val belongs = entryType.requireField("mBelongToKeyguard")
        val shown = entryType.requireField("mShouldShowOnKeyguard")
        val recovery = providerType.requireField("mRestartRecoveryActive")
        val refresh = providerType.declaredMethods.firstOrNull {
            it.name.startsWith("notifyStateChanged") && it.parameterTypes.contentEquals(arrayOf(String::class.java))
        }?.apply { isAccessible = true }
        val filter = providerType.getDeclaredMethod("vivoKeyguardNotificationFilter", entryType)
        HookBridge.hookMethod(filter, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (provider?.get() !== param.thisObject) provider = WeakReference(param.thisObject)
                refresh?.let(::observe)
                if (!SettingCache.on(Keys.LOCK_NOTIFICATIONS_ALWAYS)) return
                val entry = param.args[0] ?: return
                saved.get()!!.addLast(entry to belongs.getBoolean(entry))
                belongs.setBoolean(entry, true)
                if (recovery.getBoolean(param.thisObject)) recovery.setBoolean(param.thisObject, false)
            }

            override fun afterSafe(param: MethodHookParam) {
                val entry = param.args[0] ?: return
                val stack = saved.get()!!
                if (stack.lastOrNull()?.first !== entry) return
                belongs.setBoolean(entry, stack.removeLast().second)
                if (param.result == false && !shown.getBoolean(entry)) shown.setBoolean(entry, true)
            }
        })
        HookDiagnostics.applied(FEATURE, "keyguard filter hooked, live refresh=${refresh != null}")
    }

    /** Has vivo filter its notifications again ([refresh]) after either switch changes. */
    private fun observe(refresh: Method) {
        if (observing) return
        observing = SettingCache.onChange(Keys.LOCK_NOTIFICATIONS_ALWAYS, Keys.LOCK_NOTIFICATIONS_OVERLAP) {
            provider?.get()?.let { refresh.invoke(it, "zeroxware") }
        }
    }
}
