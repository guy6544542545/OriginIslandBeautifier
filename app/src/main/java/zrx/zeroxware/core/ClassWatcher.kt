package zrx.zeroxware.core

import de.robv.android.xposed.XC_MethodHook
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One shared `ClassLoader.loadClass` hook per process instead of one per feature. The callback is
 * a plain hook with a single map lookup by class name, so it costs next to nothing per load.
 * Each watcher sees each loaded class once, also when several loaders load the same name.
 */
object ClassWatcher {
    private class Watcher(val onLoaded: (Class<*>) -> Unit) {
        val seen: MutableSet<Class<*>> = Collections.newSetFromMap(WeakHashMap())
        fun deliver(type: Class<*>) {
            if (!synchronized(seen) { seen.add(type) }) return
            runCatching { onLoaded(type) }.onFailure { HookDiagnostics.event("ClassWatcher", "CALLBACK_ERROR", type.name, it) }
        }
    }
    private val watchers = ConcurrentHashMap<String, MutableList<Watcher>>()
    private val installed = AtomicBoolean(false)

    /** Calls [onLoaded] for every loader that loads [name], including one already loaded by [loader]. */
    fun watch(name: String, loader: ClassLoader?, onLoaded: (Class<*>) -> Unit) {
        val watcher = Watcher(onLoaded)
        watchers.getOrPut(name) { CopyOnWriteArrayList() }.add(watcher)
        install()
        loader?.let { runCatching { Class.forName(name, false, it) }.getOrNull() }?.let(watcher::deliver)
    }

    private fun install() {
        if (!installed.compareAndSet(false, true)) return
        HookBridge.hookAllMethods(ClassLoader::class.java, "loadClass", object : XC_MethodHook(Int.MIN_VALUE) {
            override fun afterHookedMethod(param: MethodHookParam) {
                val type = param.result as? Class<*> ?: return
                val list = watchers[type.name] ?: return
                list.forEach { it.deliver(type) }
            }
        })
    }
}
