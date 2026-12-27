package zrx.zeroxware.island

import android.service.notification.StatusBarNotification
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.diagnosticMethod

/**
 * Putting cards on vivo's island and taking them off through its own policy, as if the
 * notification had just arrived; the hooks in [Island] see these calls like any other.
 */
internal object NativeIsland {
    private const val TAG = "Island"
    /** Keys whose island card is a rebuilt progress card: the next one updates it. */
    private val shown: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun isShown(key: String) = key in shown

    fun forget(key: String) {
        shown.remove(key)
    }

    /**
     * Reflection of one plugin loader, looked up on its first card. The torch slider posts a card
     * per level and the policy is read on every island arrival: lookups (with their diagnostic
     * stack walks in [HookDiagnostics.findClass]) must not repeat there.
     */
    private class Plugin(val loader: ClassLoader) {
        val instance: Field = HookDiagnostics.findClass("${Island.POLICY}\$INNER", true, loader)
            .getDeclaredField("INSTANCE").apply { isAccessible = true }
        val arrived: Method by lazy {
            HookDiagnostics.findClass("${Island.LISTENER}\$SuperXListener", false, loader)
                .diagnosticMethod("onSuperXNotificationArrived", StatusBarNotification::class.java)
        }
        val delete: Method by lazy {
            HookDiagnostics.findClass(Island.POLICY, false, loader)
                .diagnosticMethod("sendIslandDelete", String::class.java).apply { isAccessible = true }
        }
    }

    /** Fields of one class by name; the class is the policy's. */
    private class Fields(val type: Class<*>) {
        val byName = ConcurrentHashMap<String, Field>()
    }

    // Only the newest plugin is kept: a reloaded plugin's old loader must be free to go.
    @Volatile private var plugin: Plugin? = null
    @Volatile private var fields: Fields? = null

    private fun plugin(loader: ClassLoader): Plugin =
        plugin?.takeIf { it.loader === loader } ?: Plugin(loader).also { plugin = it }

    /** The policy singleton: on OriginOS 7 it sits in a holder class, `INNER.INSTANCE`. */
    fun policy(loader: ClassLoader): Any = plugin(loader).instance.get(null) ?: error("policy not created yet")

    fun listener(policy: Any): Any = read(policy, "mSuperXListener") ?: error("policy has no listener yet")

    /** Notification keys on the island now, each to the business id vivo shows it under. */
    @Suppress("UNCHECKED_CAST")
    private fun chips(policy: Any) = read(policy, "mCurrentShowChipsNotisInfo") as? MutableMap<Any?, Any?>

    private fun read(target: Any, name: String): Any? {
        val type = target.javaClass
        val known = fields?.takeIf { it.type === type } ?: Fields(type).also { fields = it }
        val field = known.byName[name] ?: type.getDeclaredField(name).apply { isAccessible = true }.also { known.byName[name] = it }
        return field.get(target)
    }

    /** After the policy has seen [sbn], which the island should have taken when [wanted]. */
    fun settle(policy: Any, sbn: StatusBarNotification, wanted: Boolean) {
        if (!wanted) {
            if (IslandProgress.isFinished(sbn.notification)) shown.remove(sbn.key)
            return
        }
        val converted = IslandProgress.isConverted(sbn.notification)
        if (chips(policy)?.containsKey(sbn.key) == true) {
            if (converted) shown.add(sbn.key)
            HookDiagnostics.applied(TAG, if (converted) "progress card taken" else "live update taken")
        } else HookDiagnostics.event(TAG, "NOT_APPLIED", "policy turned the card down")
    }

    /** Hands [card] to the policy's listener as a SuperX progress card. */
    fun post(loader: ClassLoader, card: StatusBarNotification) {
        val policy = policy(loader)
        val sbn = IslandProgress.convert(card, isShown(card.key))
        // Called through the interface: the implementation may not be public.
        plugin(loader).arrived.invoke(listener(policy), sbn)
        if (chips(policy)?.containsKey(sbn.key) == true) shown.add(card.key)
        else HookDiagnostics.event(TAG, "NOT_APPLIED", "policy turned ${card.tag} down")
    }

    /** Takes the card for [key] off the island, if it is up. */
    fun take(loader: ClassLoader, key: String) {
        shown.remove(key)
        val business = chips(policy(loader))?.remove(key) as? String ?: return
        plugin(loader).delete.invoke(null, business)
        HookDiagnostics.applied(TAG, "card taken down")
    }
}
