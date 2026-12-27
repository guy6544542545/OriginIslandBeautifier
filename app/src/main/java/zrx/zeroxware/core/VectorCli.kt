package zrx.zeroxware.core

import android.os.Process
import android.util.Log
import org.json.JSONObject

/**
 * Vector's command line, run as root. It tells of the module and its scope when Vector's service
 * does not come, and adds to the scope without a consent for Vector to show. Every call starts a
 * root shell and a Java process and waits for them.
 */
internal object VectorCli {
    private const val TAG = "ZeroXWareScope"
    private const val PATH = "/data/adb/modules/zygisk_vector/cli"
    private const val TIMEOUT_S = 20
    private val PACKAGE = Regex("[A-Za-z0-9_.]+")

    /** Whether it answered the last time it was asked. */
    @Volatile var works = false
        private set

    /** Whether [name] can go into a shell command as it is. */
    fun isPackage(name: String) = PACKAGE.matches(name)

    /** Whether Vector has [module] switched on; null when it did not answer. */
    fun isEnabled(module: String): Boolean? = run("modules", "ls")?.let { json ->
        rows(json).firstOrNull { it.optString("PACKAGE") == module }?.optString("STATUS") == "enabled"
    }

    /** [module]'s scope for this user, in the names of [ScopeTargets.required]; null when Vector did not answer. */
    fun scope(module: String): List<String>? = run("scope", "ls", module)?.let { json ->
        ScopeTargets.granted(rows(json).filter { it.optInt("USER_ID", -1) == user() }.map { it.optString("APP_PACKAGE") })
    }

    /** Adds [packages] to [module]'s scope; false when Vector did not answer or refused. */
    fun add(module: String, packages: List<String>): Boolean {
        val names = packages.filter(::isPackage)
        if (names.isEmpty()) return false
        Log.i(TAG, "cli scope add $names")
        return run("scope", "add", module, *ScopeTargets.requestNames(names).map { "$it/${user()}" }.toTypedArray()) != null
    }

    private fun user() = Process.myUid() / UIDS_PER_USER

    private fun rows(json: JSONObject): List<JSONObject> {
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull(data::optJSONObject)
    }

    /** One command's answer; null when it failed. [args] are words of its own and names [isPackage] has passed. */
    private fun run(vararg args: String): JSONObject? = runCatching {
        val process = ProcessBuilder("su", "-c", "timeout $TIMEOUT_S sh $PATH --json ${args.joinToString(" ")}").start()
        val out = process.inputStream.bufferedReader().readText()
        process.waitFor()
        val json = JSONObject(out.substring(out.indexOf('{')))
        works = true
        json.takeIf { it.optBoolean("success") }.also { if (it == null) Log.w(TAG, "Vector CLI ${args.first()} refused: $out") }
    }.onFailure {
        works = false
        Log.w(TAG, "Vector CLI ${args.first()} failed", it)
    }.getOrNull()
}
