package zrx.zeroxware.core

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * `Settings.Global` values for callbacks that run on every notification or list pass: read once,
 * then kept current by a content observer instead of asking the settings cache on each call.
 * The observer writes the fresh value itself, so a read that raced a change cannot keep the old one.
 */
internal object SettingCache {
    /** Wraps the raw string: the map cannot hold null, and an unset key must stay cached too. */
    private class Value(val text: String?)

    private val values = ConcurrentHashMap<String, Value>()
    private val watched = ConcurrentHashMap.newKeySet<String>()
    private val listeners = ConcurrentHashMap<String, CopyOnWriteArrayList<() -> Unit>>()

    fun string(key: String): String? {
        values[key]?.let { return it.text }
        val resolver = HookDiagnostics.currentApplication()?.contentResolver ?: return null
        // Watch before the first read: a change between the two then lands after it.
        if (watched.add(key) && !watch(resolver, key)) {
            watched.remove(key)
            return Settings.Global.getString(resolver, key)
        }
        values.putIfAbsent(key, Value(Settings.Global.getString(resolver, key)))
        return values[key]?.text
    }

    fun int(key: String, default: Int): Int = string(key)?.toIntOrNull() ?: default

    fun on(key: String) = int(key, 0) == 1

    /**
     * Runs [action] on the main thread after each change of one of [keys]; the new value is cached
     * by then. False, with nothing watched, while the process has no Application yet.
     */
    fun onChange(vararg keys: String, action: () -> Unit): Boolean {
        if (HookDiagnostics.currentApplication() == null) return false
        for (key in keys) {
            listeners.getOrPut(key) { CopyOnWriteArrayList() }.add(action)
            string(key)
        }
        return true
    }

    private fun watch(resolver: ContentResolver, key: String) = runCatching {
        resolver.registerContentObserver(Settings.Global.getUriFor(key), false, object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                values[key] = Value(Settings.Global.getString(resolver, key))
                val told = listeners[key] ?: return
                Handler(Looper.getMainLooper()).post { told.forEach { tell(key, it) } }
            }
        })
    }.onFailure { HookDiagnostics.event("SettingCache", "NOT_APPLIED", "observe $key", it) }.isSuccess

    private fun tell(key: String, action: () -> Unit) {
        runCatching(action).onFailure { HookDiagnostics.event("SettingCache", "CALLBACK_ERROR", "change of $key", it) }
    }
}

/** Runs [action] on [handler]'s thread, the main one, after each change of one of [keys] in `Settings.Global`. */
internal fun ContentResolver.onGlobalChange(
    vararg keys: String,
    handler: Handler = Handler(Looper.getMainLooper()),
    action: () -> Unit
): ContentObserver {
    val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = action()
    }
    for (key in keys) registerContentObserver(Settings.Global.getUriFor(key), false, observer)
    return observer
}
