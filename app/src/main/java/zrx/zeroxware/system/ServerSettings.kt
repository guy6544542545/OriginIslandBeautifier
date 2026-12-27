package zrx.zeroxware.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.onGlobalChange

/**
 * `Settings.Global` switches in system_server, which has no Application for [SettingCache].
 *
 * Hooks there run on the input and binder threads, where a settings read must not wait: before the
 * settings provider is up it would block until it is. So [on] never reads; it answers from a cache
 * filled once the activity manager is ready (`SystemServiceManager.startBootPhase` 550, on the main
 * thread, after that phase's own work) and kept by content observers; until then a key reads as
 * its default.
 */
internal object ServerSettings {
    private class Key(val default: Boolean) {
        val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    }

    /**
     * Written by system_server once its settings are read: its pid and this module's version code.
     * The app compares it with the running system_server ([ServerModule]): features hooked there
     * work only after a restart that loaded the module. No `zeroxware_` prefix, so backups leave it out.
     */
    const val MARK = "zrx_server_module"

    /** `SystemService.PHASE_ACTIVITY_MANAGER_READY`. */
    private const val PHASE_ACTIVITY_MANAGER_READY = 550
    private const val SERVICE_MANAGER = "com.android.server.SystemServiceManager"

    private val keys = ConcurrentHashMap<String, Key>()
    private val values = ConcurrentHashMap<String, Boolean>()
    private val observed = ConcurrentHashMap.newKeySet<String>()
    private val hooked = AtomicBoolean(false)
    @Volatile private var ready: Context? = null

    /**
     * Keeps [key] from boot on. [changed] gets the value once it is known, then every change, on
     * system_server's main thread.
     */
    fun watch(loader: ClassLoader, key: String, default: Boolean = false, changed: ((Boolean) -> Unit)? = null) {
        val entry = keys.getOrPut(key) { Key(default) }
        if (changed != null) entry.listeners += changed
        hook(loader)
        ready?.let { context -> Handler(Looper.getMainLooper()).post { load(context, key, entry, true) } }
    }

    /** Reads the settings at boot and writes [MARK], also when no feature watches a key. */
    fun install(loader: ClassLoader) = hook(loader)

    /** The cached value; the default until boot reaches the settings. */
    fun on(key: String): Boolean = values[key] ?: keys[key]?.default ?: false

    /** Whether [key] has been read: at boot the keys are read one by one, in no set order. */
    fun loaded(key: String): Boolean = values.containsKey(key)

    /** system_server's own context, once the settings are read. */
    fun context(): Context? = ready

    /** A plain read, for app processes. */
    fun read(context: Context, key: String, default: Boolean = false): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, key, if (default) 1 else 0) == 1 }.getOrDefault(default)

    private fun hook(loader: ClassLoader) {
        if (!hooked.compareAndSet(false, true)) return
        val manager = runCatching { HookDiagnostics.findClass(SERVICE_MANAGER, false, loader) }.getOrElse { return }
        // A plain hook, not a DiagnosticHook: its first call is boot phase 100, and a DiagnosticHook
        // reads the kill switches (HookDiagnostics.enabled) on its first call. Read before the
        // activity manager and the settings provider are up, they failed and stayed empty for good.
        val done = HookBridge.hookAllMethods(manager, "startBootPhase", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val phase = param.args.lastOrNull() as? Int ?: return
                if (phase < PHASE_ACTIVITY_MANAGER_READY || ready != null) return
                HookDiagnostics.attempt("ServerSettings", "boot phase $phase") {
                    val context = systemServerContext() ?: return
                    ready = context
                    keys.forEach { (key, entry) -> load(context, key, entry, true) }
                    HookDiagnostics.event("ServerSettings", "APPLIED", "settings read at boot phase $phase: ${values.keys.sorted()}")
                    mark(context)
                }
            }
        })
        if (done.isEmpty()) HookDiagnostics.event("ServerSettings", "UNSUPPORTED_SIGNATURE", "$SERVICE_MANAGER#startBootPhase")
    }

    /** Off the main thread: boot goes on meanwhile. */
    private fun mark(context: Context) = Thread({
        runCatching { Settings.Global.putString(context.contentResolver, MARK, "${Process.myPid()} ${BuildConfig.VERSION_CODE}") }
            .onFailure { HookDiagnostics.event("ServerSettings", "NOT_APPLIED", "mark", it) }
    }, "ZeroXWare-mark").start()

    private fun load(context: Context, key: String, entry: Key, notify: Boolean) {
        if (observed.add(key)) runCatching {
            context.contentResolver.onGlobalChange(key) { load(context, key, entry, false) }
        }.onFailure {
            observed.remove(key)
            HookDiagnostics.event("ServerSettings", "NOT_APPLIED", "observe $key", it)
        }
        val value = read(context, key, entry.default)
        val before = values.put(key, value)
        if (notify || before != value) entry.listeners.forEach { listener ->
            HookDiagnostics.attempt("ServerSettings", key) { listener(value) }
        }
    }
}

/** The context system_server itself runs on; it has no Application. */
internal fun systemServerContext(): Context? = runCatching {
    val thread = Class.forName("android.app.ActivityThread")
    thread.getMethod("getSystemContext").invoke(thread.getMethod("currentActivityThread").invoke(null)) as Context
}.getOrNull()
