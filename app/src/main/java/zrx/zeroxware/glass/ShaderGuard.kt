package zrx.zeroxware.glass

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Process
import java.io.File
import zrx.zeroxware.BuildConfig

/**
 * Keeps the shader out of a process that keeps crashing with it. The file holds the pid and the
 * start of the last process that had it, and how many of them crashed in a row; a switch turned
 * off and on, or another version of the module, starts the count again.
 */
internal class ShaderGuard(private val context: Context) {
    private val file = File(context.filesDir, "zeroxware-glass-shader")
    private var crashes = 0

    /** Why the shader must not be used now, or null. */
    fun refusal(): String? {
        val last = runCatching { file.readText().split(' ').map { it.toLong() } }.getOrNull()?.takeIf { it.size == 4 } ?: return null
        val (version, pid, since, count) = last
        if (version != BuildConfig.VERSION_CODE.toLong()) return null
        crashes = count.toInt()
        if (pid != 0L && crashed(pid.toInt(), since)) crashes++
        else if (pid != 0L && System.currentTimeMillis() - since > SETTLED_MS) crashes = 0
        if (crashes < MAX_CRASHES) return null
        // Remembered without a pid: the next start does not count the same crash again.
        save(0, since)
        return "$crashes crashes with the shader, switched off until it is turned off and on"
    }

    /** To be called before the process's memory is touched. */
    fun arm() = save(Process.myPid(), System.currentTimeMillis())

    fun forget() { if (file.exists()) file.delete() }

    private fun save(pid: Int, since: Long) = file.writeText("${BuildConfig.VERSION_CODE} $pid $since $crashes")

    /** A native crash is the shader's whenever it comes; a Java crash, an ANR or an end nobody noted only right after the start. */
    private fun crashed(pid: Int, since: Long): Boolean {
        val exit = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, pid, 1).firstOrNull()
        }.getOrNull() ?: return System.currentTimeMillis() - since < EARLY_MS
        return when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> true
            ApplicationExitInfo.REASON_SIGNALED -> exit.status in SHADER_SIGNALS
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ->
                exit.timestamp - since < EARLY_MS
            else -> false
        }
    }

    private companion object {
        const val MAX_CRASHES = 2
        const val SETTLED_MS = 10 * 60_000L
        const val EARLY_MS = 60_000L
        /** SIGILL, SIGABRT, SIGBUS, SIGSEGV. */
        val SHADER_SIGNALS = setOf(4, 6, 7, 11)
    }
}
