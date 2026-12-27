package zrx.zeroxware.app

import zrx.zeroxware.icons.FluxIcons
import zrx.zeroxware.icons.LiveIconPack
import zrx.zeroxware.icons.ThemedIcons
import zrx.zeroxware.island.BluetoothIsland
import zrx.zeroxware.island.ProgressExclusions
import zrx.zeroxware.systemapps.AboutSpecs

/** Every setting there is, by the pages of the app. */
object FeatureCatalog {
    /** The page of the icons' looks. */
    const val ICONS = "icons"

    /** The home screen's two lists: what the phone looks like, and what it does. */
    val home: List<List<Section>> = listOf(
        listOf(DesktopPages.section, LockscreenPages.section, ShadePages.section, GlassPages.section),
        listOf(IslandPages.island, IslandPages.player, ControlPages.section, SystemPages.section)
    )

    /** One setting with the pages it sits behind, outermost first, and the group it is in (none: the page's own switch). */
    class Found(val option: Option, val pages: List<Page>, val group: Group?) {
        val page get() = pages.last()
    }

    /** Every setting of every page; a page's own switch counts as a setting of that page. */
    val all: List<Found> = home.flatten().flatMap { flatten(it.page, emptyList()) }

    private fun flatten(page: Page, above: List<Page>): List<Found> {
        val path = above + page
        return listOfNotNull(page.master).map { Found(it, path, null) } + page.groups.flatMap { group ->
            group.options.flatMap {
                when (it) {
                    is PageOption -> flatten(it.page, path)
                    // Listed where they live.
                    is ShortcutOption -> emptyList()
                    else -> listOf(Found(it, path, group))
                }
            }
        }
    }

    private val pages: Map<String, Page> = all.flatMap { it.pages }.associateBy { it.id }

    fun page(id: String): Page? = pages[id]

    val keys: List<String> = all.map { it.option }.filter { it !is BlockOption }.map { it.key } +
        LiveIconPack.SETTING_PACK + FluxIcons.SETTING + ThemedIcons.SETTING_THEMED_GLASS + Keys.THEMED_ICONS + Keys.GLASS_KEEP_ICONS +
        Keys.ABOUT_BANNER + AboutSpecs.rows.map { it.key } +
        ProgressExclusions.SETTING + BluetoothIsland.SETTING_EXCLUDED + BluetoothIsland.SETTING_SEEN

    /** Settings of one look of the icons. */
    val lookOptions: Set<Option> = all.filter { it.group?.look != null }.map { it.option }.toSet()

    /** Switches that count as features on the home screen: not the ones inside a feature, nor those on to begin with. */
    val features: List<SwitchOption> = all.filter { it.group?.look == null && (it.page.master == null || it.option === it.page.master) }
        .mapNotNull { it.option as? SwitchOption }.filter { !it.default }
}
