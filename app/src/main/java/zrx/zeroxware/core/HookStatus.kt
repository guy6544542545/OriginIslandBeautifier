package zrx.zeroxware.core

/**
 * What the hooked processes wrote to their diagnostics (`files/zeroxware-diagnostics/hooks-<pid>.log`
 * of every package in scope), folded per process and feature: whether the hooks registered and
 * took effect, and every missing class, missing method or failing callback, so a firmware update
 * that moved something shows at a glance.
 */
data class HookStatus(val processes: List<ProcessStatus>, val error: String? = null) {
    data class ProcessStatus(val packageName: String, val pid: Int, val alive: Boolean, val features: List<FeatureStatus>)

    /** [problems] break the feature; [notes] are things it skipped on purpose or could not do this time. */
    data class FeatureStatus(val name: String, val registered: Int, val applied: Int, val problems: List<String>, val notes: List<String>) {
        val ok get() = problems.isEmpty()
    }

    val problemCount get() = processes.sumOf { p -> p.features.count { !it.ok } }

    companion object {
        private val PROBLEMS = setOf(
            "CLASS_MISSING", "METHOD_MISSING", "UNSUPPORTED_SIGNATURE", "CALLBACK_ERROR", "REGISTER_ERROR",
            "INSTALL_ERROR"
        )
        private val NOTES = setOf("NOT_APPLIED", "NOT_FOUND", "ERROR")
        /** CLASS_FOUND clears an earlier CLASS_MISSING: hooks probe a class in more than one loader. */
        private val GOOD = setOf("REGISTERED", "APPLIED", "MODULE_LOADED", "PACKAGE_READY", "CLASS_FOUND")
        private val LINE = Regex("""pid=(\d+) feature=(\S+) stage=(\S+) ?(.*)""")

        /** The shell command: the newest log of every package, marked with its path and pid state. */
        val COMMAND = $$"""
for f in /data/user_de/0/*/files/zeroxware-diagnostics /data/data/*/files/zeroxware-diagnostics; do
  [ -d "$f" ] || continue
  log=$(ls -t "$f"/hooks-*.log 2>/dev/null | head -n 1)
  [ -n "$log" ] || continue
  pid=${log##*hooks-}; pid=${pid%.log}
  if [ -d /proc/$pid ]; then alive=1; else alive=0; fi
  echo "@@ $f $pid $alive"
  grep -E 'stage=($${(PROBLEMS + NOTES + GOOD).joinToString("|")})( |$)' "$log" | cut -c1-400 | tail -n 600
done
""".trimIndent()

        fun parse(output: String): HookStatus {
            val processes = ArrayList<ProcessStatus>()
            var header: Triple<String, Int, Boolean>? = null
            class Data {
                var registered = 0
                var applied = 0
                val problems = LinkedHashSet<String>()
                val notes = LinkedHashSet<String>()
                val missing = LinkedHashSet<String>()
            }
            val features = LinkedHashMap<String, Data>()
            val found = HashSet<String>()
            fun close() {
                val h = header ?: return
                processes += ProcessStatus(h.first, h.second, h.third, features.map { (name, data) ->
                    val missing = data.missing.filter { it !in found }.map { "CLASS_MISSING $it" }
                    FeatureStatus(name, data.registered, data.applied, (missing + data.problems).takeLast(8), data.notes.toList().takeLast(4))
                }.sortedWith(compareBy({ it.ok }, { it.name })))
                features.clear()
                found.clear()
            }
            output.lineSequence().forEach { line ->
                if (line.startsWith("@@ ")) {
                    close()
                    val parts = line.removePrefix("@@ ").split(' ')
                    val path = parts.getOrNull(0).orEmpty()
                    val pkg = path.removePrefix("/data/user_de/0/").removePrefix("/data/data/").substringBefore('/')
                    header = Triple(pkg, parts.getOrNull(1)?.toIntOrNull() ?: 0, parts.getOrNull(2) == "1")
                    return@forEach
                }
                val match = LINE.find(line) ?: return@forEach
                val (_, feature, stage, detail) = match.destructured
                val data = features.getOrPut(feature) { Data() }
                val text = detail.substringBefore(" attempt=").take(160)
                when (stage) {
                    "REGISTERED" -> data.registered++
                    "APPLIED" -> data.applied++
                    "CLASS_FOUND" -> found += detail.trim()
                    "CLASS_MISSING" -> data.missing += detail.trim()
                    in PROBLEMS -> data.problems += "$stage $text"
                    in NOTES -> data.notes += "$stage $text"
                }
            }
            close()
            return HookStatus(processes.sortedBy { it.packageName })
        }
    }
}
