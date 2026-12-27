package zrx.zeroxware.core

import android.app.Application
import android.content.Context
import android.os.Process
import android.provider.Settings
import android.util.Log
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the hooks found, installed and changed, for logcat, the log file of each hooked process and
 * the hook status screen. The log stays on the phone; it names classes, methods and now and then a
 * package, never what notifications, messages or hooked arguments say.
 *
 * Nothing here polls: records are flushed once, shortly after they arrive, and kill switches
 * are read once per process. A hooked process must be able to sleep.
 */
object HookDiagnostics {
    private const val TAG = "ZeroXWare"
    @Volatile var processName = ""
    private val seen = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var disabled: Set<String>? = null
    private data class Record(val line: String, val error: Throwable?, val important: Boolean)
    private val pending = LinkedBlockingQueue<Record>(8192)
    private val flushScheduled = AtomicBoolean(false)
    private val writer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "ZeroXWare-diagnostics").apply { isDaemon = true }
    }

    private fun scheduleFlush(delayMs: Long = 800) {
        if (flushScheduled.compareAndSet(false, true)) {
            writer.schedule({
                flushScheduled.set(false)
                flush()
            }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    /** A process keeps its Application: found once, it is not looked up again. */
    @Volatile private var application: Application? = null
    private val currentApplicationMethod by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread", false, Application::class.java.classLoader).getMethod("currentApplication")
        }.getOrNull()
    }

    /** Called from hot hooks (every notification list pass): no lookups once the Application exists. */
    fun currentApplication(): Application? = application ?: runCatching {
        currentApplicationMethod?.invoke(null) as? Application
    }.getOrNull()?.also { application = it }

    private fun flush() {
        if (pending.isEmpty()) return
        val app = currentApplication()
        if (app == null) {
            if (processName == "system_server") {
                // system_server never creates an Application. Drain at most 20 records per pass
                // to logcat instead of losing all startup/registration diagnostics.
                val records = ArrayList<Record>()
                pending.drainTo(records, 20)
                records.forEach { record ->
                    if (record.error == null) Log.i(TAG, record.line) else Log.e(TAG, record.line, record.error)
                }
                if (pending.isNotEmpty()) scheduleFlush(500)
            } else {
                // Other processes keep startup records until Application exists.
                scheduleFlush(2000)
            }
            return
        }
        val batch = ArrayList<Record>()
        pending.drainTo(batch)
        runCatching {
            val dir = File(app.filesDir, "zeroxware-diagnostics").apply { mkdirs() }
            val file = File(dir, "hooks-${Process.myPid()}.log")
            // Bound disk use to this and the previous process, max 2 MiB per file.
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { old ->
                if (old != file) old.delete()
            }
            if (file.length() > 2 * 1024 * 1024) file.writeText("[rotated]\n")
            file.appendText(batch.joinToString("\n", postfix = "\n") { record ->
                record.line + (record.error?.let { "\n" + Log.getStackTraceString(it) } ?: "")
            })
        }.onFailure { Log.e(TAG, "Cannot persist hook diagnostics", it) }
        // OEM logd has a 250 lines/second process limit. Full detail stays in the file.
        var ordinary = 0
        batch.forEach { record ->
            if (record.important || ordinary++ < 10) {
                if (record.error == null) Log.i(TAG, record.line) else Log.e(TAG, record.line, record.error)
            }
        }
    }

    /** [once]: a repeated line is dropped. Lines unique by design (traces, counters) pass false, so they are not kept in [seen]. */
    fun event(feature: String, stage: String, detail: String, error: Throwable? = null, once: Boolean = true) {
        if (once && !seen.add("$feature|$stage|$detail")) return
        val line = "time=${System.currentTimeMillis()} pid=${Process.myPid()} feature=$feature stage=$stage $detail"
        val important = error != null || stage in IMPORTANT
        if (pending.offer(Record(line, error, important))) scheduleFlush()
        else Log.e(TAG, "Diagnostics queue full: $line", error)
    }

    private val IMPORTANT = setOf("APPLIED", "NOT_APPLIED", "MODULE_LOADED", "PACKAGE_READY", "UNSUPPORTED_SIGNATURE")

    /** The classes that log for others: a feature is the first class of the module on the stack that is none of them. */
    private val PLUMBING = setOf("HookDiagnostics", "HookDiagnosticsKt", "HookBridge", "DiagnosticHook", "ClassWatcher")

    /** The feature that is calling: the name of its class. */
    fun feature(): String = Throwable().stackTrace.asSequence()
        .filter { it.className.startsWith("zrx.zeroxware.") }
        .map { it.className.substringAfterLast('.').substringBefore('$') }
        .firstOrNull { it !in PLUMBING } ?: "entry"

    fun applied(feature: String, detail: String) = event(feature, "APPLIED", detail)

    /** Installs one [part] of a [feature] on its own: when it fails, the rest goes on without it. */
    inline fun guarded(feature: String, part: String, install: () -> Unit) {
        runCatching(install).onFailure { event(feature, "INSTALL_ERROR", part, it) }
    }

    /** What [find] finds in the firmware, or null: [what] is not there on every one, and its absence is only noted. */
    inline fun <T> optional(feature: String, what: String, find: () -> T): T? =
        runCatching(find).onFailure { event(feature, "NOT_FOUND", what, it) }.getOrNull()

    /** Does one thing at run time; a failure goes to the log under [what] and gives null. */
    inline fun <T> attempt(feature: String, what: String, action: () -> T): T? =
        runCatching(action).onFailure { event(feature, "CALLBACK_ERROR", what, it) }.getOrNull()

    /**
     * `settings put global zeroxware_disable_<Feature> 1` switches a feature's callbacks off.
     * Read once, as soon as the process has an Application; takes effect after a restart.
     */
    fun enabled(feature: String): Boolean {
        val blocked = disabled ?: loadKillSwitches() ?: return true
        return blocked.isEmpty() || feature !in blocked
    }

    /**
     * [enabled] read now through [context], for work done before the process has an Application
     * (when [enabled] cannot read and lets everything through) and for switches that follow a setting.
     */
    fun enabled(context: Context, feature: String): Boolean =
        runCatching { Settings.Global.getString(context.contentResolver, KILL_SWITCH + feature) != "1" }.getOrDefault(true)

    /** The kill switch's own key, for observers. */
    fun killSwitch(feature: String) = KILL_SWITCH + feature

    private const val KILL_SWITCH = "zeroxware_disable_"

    private fun loadKillSwitches(): Set<String>? {
        val app = currentApplication() ?: return null
        val blocked = mutableSetOf<String>()
        runCatching {
            // The settings provider takes no LIKE: it answers a whole-table query or one exact name.
            app.contentResolver.query(Settings.Global.CONTENT_URI, arrayOf("name", "value"), null, null, null)?.use { cursor ->
                val nameColumn = cursor.getColumnIndexOrThrow("name")
                val valueColumn = cursor.getColumnIndexOrThrow("value")
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameColumn) ?: continue
                    if (name.startsWith(KILL_SWITCH) && cursor.getString(valueColumn) == "1") {
                        blocked.add(name.removePrefix(KILL_SWITCH))
                    }
                }
            }
        }.onFailure { event("controls", "ERROR", "read kill switches", it) }
        if (blocked.isNotEmpty()) applied("controls", "kill switches on: ${blocked.sorted().joinToString()}")
        disabled = blocked
        return blocked
    }

    fun findClass(name: String): Class<*> = findClass(name, true, HookDiagnostics::class.java.classLoader)

    /** [feature]: whose class it is in the log; left out, the class that asks. */
    fun findClass(name: String, initialize: Boolean, loader: ClassLoader?, feature: String = feature()): Class<*> {
        return try {
            Class.forName(name, initialize, loader).also { event(feature, "CLASS_FOUND", name) }
        } catch (e: Throwable) {
            event(feature, "CLASS_MISSING", name, e)
            throw e
        }
    }
}

/** The method declared by this class; found or missing, it goes to the log under the class that asks. */
fun Class<*>.diagnosticMethod(name: String, vararg types: Class<*>?): Method =
    diagnosticMethodOf(HookDiagnostics.feature(), name, *types)

/** [diagnosticMethod] for a class that is a part of another one's [feature]. */
fun Class<*>.diagnosticMethodOf(feature: String, name: String, vararg types: Class<*>?): Method {
    return try {
        getDeclaredMethod(name, *types).also { HookDiagnostics.event(feature, "METHOD_FOUND", it.toString()) }
    } catch (error: Throwable) {
        HookDiagnostics.event(feature, "METHOD_MISSING", "${this.name}#$name(${types.joinToString { it?.name.orEmpty() }})", error)
        throw error
    }
}
