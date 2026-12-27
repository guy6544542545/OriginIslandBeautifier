package zrx.zeroxware.island

import zrx.zeroxware.core.SettingCache

/**
 * Apps whose progress notifications stay out of the island under "Any progress": a comma-separated
 * list of package names in Settings.Global. Their own native ProgressStyle cards still follow
 * vivo's rules.
 */
object ProgressExclusions {
    const val SETTING = "zeroxware_progress_excluded"

    /** The raw value [parsed] was made from; parsed again only when the setting changes. */
    private class Parsed(val raw: String?, val packages: Set<String>)
    @Volatile private var parsed: Parsed? = null

    fun parse(value: String?): Set<String> =
        value.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSortedSet()

    fun format(packages: Collection<String>): String = packages.toSortedSet().joinToString(",")

    /** For hooks: the value comes from [SettingCache], kept current by an observer. */
    fun read(): Set<String> {
        val raw = SettingCache.string(SETTING)
        parsed?.takeIf { it.raw == raw }?.let { return it.packages }
        return Parsed(raw, parse(raw)).also { parsed = it }.packages
    }
}
