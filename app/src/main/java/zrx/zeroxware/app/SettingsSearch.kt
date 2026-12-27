package zrx.zeroxware.app

import zrx.zeroxware.icons.IconLook

/** Something search has found: a place to open, or a thing to do. */
internal class Hit(
    val key: String, val title: String, val path: String, val score: Int,
    val route: String? = null, val action: () -> Unit = {}
)

/** Finds what has every word of a query in its own texts or in the names of its pages. */
internal class SettingsSearch(query: String, private val state: UiState, private val model: MainViewModel) {
    private val words = plain(query).split(' ').filter { it.isNotBlank() }

    /** The hits, best first. */
    fun find(): List<Hit> =
        if (words.isEmpty()) emptyList() else (looks() + settings() + appRows() + restarts()).sortedByDescending { it.score }

    /** [rate] of every word added up; null when one of them is not there at all. */
    private fun score(rate: (String) -> Int): Int? = words.map(rate).takeIf { 0 !in it }?.sum()

    private fun settings(): List<Hit> = FeatureCatalog.all
        .filter { it.option !== IconPages.FLUX_COLOR && it.option !== IconPages.FLUX_SHAPE }
        // Without an icon pack there is no place to show its settings.
        .filter { it.group?.look != IconLook.PACK || state.icons.packs.isNotEmpty() }
        // One that two looks of the icons share is listed once.
        .distinctBy { it.option.key }
        .mapNotNull(::setting)

    private fun setting(found: FeatureCatalog.Found): Hit? {
        val option = found.option
        val page = found.page
        val look = found.group?.look?.takeIf { it != IconLook.PACK }?.let { IconLook.title(it) }
        val tab = found.group?.title?.takeIf { page.tabs } ?: look
        val score = score { word ->
            when {
                option.title.has(word) -> 4
                page.master === option && page.title.has(word) -> 4
                option.summary.has(word) -> 3
                found.pages.any { it.title.has(word) } || tab.has(word) -> 2
                option.help.has(word) || page.summary.has(word) -> 1
                else -> 0
            }
        } ?: return null
        // A page's own switch is not inside itself, nor is a page of one thing that has its name.
        val above = if (found.group == null || page.title.ru == option.title.ru) found.pages.dropLast(1) else found.pages
        val path = above.map { it.title.toString() } + listOfNotNull(tab?.toString())
        return Hit(option.key, option.title.toString(), path.joinToString(" › "), score, Routes.page(page.id, option.key))
    }

    private fun looks(): List<Hit> {
        val icons = Txt("Значки", "Icons")
        val path = Txt("Рабочий стол › Значки", "Home screen › Icons")
        return IconLook.own.mapNotNull { look ->
            val title = IconLook.title(look)
            val score = score { word ->
                when {
                    title.has(word) -> 4
                    IconLook.summary(look, null).has(word) -> 3
                    icons.has(word) || path.has(word) -> 2
                    else -> 0
                }
            } ?: return@mapNotNull null
            val focus = IconLook.FOCUS + look
            Hit(focus, title.toString(), path.toString(), score, Routes.page(FeatureCatalog.ICONS, focus))
        }
    }

    private fun appRows(): List<Hit> {
        val path = t("Приложение", "App")
        return APP_ROWS.filter { (title, _) -> words.all { title.has(it) } }
            .map { (title, route) -> Hit("app:${title.en}", title.toString(), path, OWN_NAME * words.size, route) }
    }

    /** A restart is an action behind one tap: only for who asks for it by name. */
    private fun restarts(): List<Hit> {
        val names = listOf("перезапустить", "перезапуск", "restart")
        if (words.none { word -> word.length > 2 && names.any { it.startsWith(word) } }) return emptyList()
        return Restart.entries.mapNotNull { target ->
            val title = Txt("Перезапустить: ${target.title.ru}", "Restart: ${target.title.en}")
            if (!words.all { word -> title.has(word) || names.any { word in it } }) return@mapNotNull null
            Hit("restart:$target", title.toString(), t("Действие", "Action"), OWN_NAME * words.size) { model.restart(target) }
        }
    }

    private companion object {
        /** What each word is worth in a row of the app's own screens. */
        const val OWN_NAME = 3
        val APP_ROWS = listOf(
            Txt("Тема", "Theme") to Routes.APP,
            Txt("Тёмная тема", "Dark theme") to Routes.APP,
            Txt("Цвета обоев", "Wallpaper colours") to Routes.APP,
            Txt("Масштаб интерфейса", "Interface scale") to Routes.APP,
            Txt("Язык", "Language") to Routes.APP,
            Txt("Доступ root", "Root access") to Routes.APP,
            Txt("Доступ Vector", "Vector access") to Routes.APP,
            Txt("Экспорт настроек", "Export settings") to Routes.APP,
            Txt("Импорт настроек", "Import settings") to Routes.APP,
            Txt("Состояние хуков", "Hook status") to Routes.HOOKS,
            Txt("О приложении", "About") to Routes.ABOUT
        )
        val ICON_WORDS = Regex("(знач(ок|к)|икон)[а-я]*")

        /** Search is blind to ё and takes any form of both words people use for icons. */
        fun plain(text: String) = text.lowercase().replace('ё', 'е').replace(ICON_WORDS, "значк")

        fun Txt?.has(word: String) = this != null && (word in plain(ru) || word in plain(en))
    }
}
