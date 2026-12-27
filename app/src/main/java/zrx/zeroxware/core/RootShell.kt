package zrx.zeroxware.core

import java.util.concurrent.TimeUnit

/** How a root command ended and what it printed. */
data class RootResult(val success: Boolean, val message: String)

/** The phone's `su`. A call waits for its command to end: not for the main thread. */
internal object RootShell {
    /**
     * Runs [command] as root. With [initNamespace] in init's mount namespace: su started from this
     * app stays in the app's own, where data isolation hides other packages' folders and the real
     * /data/adb; the command then goes in on stdin rather than as an argument. A command that takes
     * longer than [limitS] (an access prompt nobody answers) is given up.
     */
    fun run(command: String, initNamespace: Boolean = false, limitS: Long? = null): RootResult = runCatching {
        val argv = if (initNamespace) listOf("su", "-c", "nsenter -t 1 -m sh") else listOf("su", "-c", command)
        val process = ProcessBuilder(argv).redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use {
            if (!initNamespace) return@use
            it.write(command)
            it.newLine()
        }
        if (limitS != null && !process.waitFor(limitS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return RootResult(false, "No answer from su in $limitS s")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = process.waitFor()
        RootResult(code == 0, output.ifEmpty { if (code == 0) "" else "Error code $code" })
    }.getOrElse { RootResult(false, it.message ?: "Unable to start su") }
}
