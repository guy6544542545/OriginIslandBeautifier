package zrx.zeroxware.app

import androidx.compose.ui.graphics.vector.ImageVector
import zrx.zeroxware.core.typed
import zrx.zeroxware.icons.IconLook

/** Raw Settings.Global values of every catalog key; a missing key reads as its default. */
typealias Values = Map<String, String?>

fun Values.on(key: String, default: Boolean = false) = this[key]?.toIntOrNull()?.let { it != 0 } ?: default
fun Values.int(key: String, default: Int) = this[key]?.toFloatOrNull()?.toInt() ?: default
fun Values.text(key: String, default: String) = this[key]?.takeIf { it.isNotEmpty() && it != "null" } ?: default

/**
 * A process the hooks of a setting live in. Hooks that re-read their setting live need none;
 * the rest show a restart bar, so several changes cost one restart ([RootActions.restart]).
 */
enum class Restart(val title: Txt) {
    LAUNCHER(Txt("Рабочий стол", "Home screen")),
    SYSTEMUI(Txt("SystemUI", "SystemUI"))
}

sealed class Option(
    val key: String,
    val title: Txt,
    /** One short line under the title. */
    val summary: Txt?,
    val restart: Restart?,
    val visible: (Values) -> Boolean,
    /** The long story, behind the info button. */
    val help: Txt? = null
)

class SwitchOption(
    key: String, title: Txt, summary: Txt?, val default: Boolean = false, restart: Restart? = null,
    visible: (Values) -> Boolean = { true }, help: Txt? = null,
    /** A second process that needs the restart too. */
    val restartToo: Restart? = null,
    /** What "on" writes: 1 for the module's own keys, another value for a key of Android's own. */
    val onValue: String = "1"
) : Option(key, title, summary, restart, visible, help) {
    fun value(on: Boolean) = if (on) onValue else "0"
}

/** A slider shows its name and value only; what it does goes to [help], behind the info button. */
class SliderOption(
    key: String, title: Txt, val default: Int, val range: IntRange, val unit: String = "",
    restart: Restart? = null, visible: (Values) -> Boolean = { true }, help: Txt? = null,
    /** What the two ends of the slider do, shown under it where the name does not say. */
    val ends: Pair<Txt, Txt>? = null,
    /** What may be typed by hand, past the slider's ends too (with a warning); the hooks take all of it. */
    val typed: IntRange = range.typed()
) : Option(key, title, null, restart, visible, help)

class Choice(val value: String, val title: Txt)

class ChoiceOption(
    key: String, title: Txt, summary: Txt?, val default: String, val choices: List<Choice>,
    restart: Restart? = null, visible: (Values) -> Boolean = { true }, help: Txt? = null,
    /** A second process that needs the restart too. */
    val restartToo: Restart? = null
) : Option(key, title, summary, restart, visible, help)

class TintOption(
    key: String, title: Txt, restart: Restart? = null, visible: (Values) -> Boolean = { true }
) : Option(key, title, null, restart, visible)

/** A block the screen draws itself: icon packs, the Pop Out editor, predictive back. */
class BlockOption(id: String, title: Txt, visible: (Values) -> Boolean = { true }) : Option(id, title, null, null, visible)

/** A row that leads to settings which live on another page; [focus] is the one of them to show. */
class ShortcutOption(val page: String, val focus: String?, title: Txt, summary: Txt) : Option("shortcut:$page:$focus", title, summary, null, { true })

/** A row that opens a page; a page with a [Page.master] switch can be turned on right from the row. */
class PageOption(val page: Page) : Option("page:${page.id}", page.title, page.summary, null, { true })

/** With a [look] the group is there only while the icon page shows that look ([IconLook]). */
class Group(val title: Txt?, val options: List<Option>, val footer: Txt? = null, val look: String? = null)

class Page(
    val id: String,
    val title: Txt,
    val summary: Txt,
    val groups: List<Group>,
    /** Turns the whole page on; shown as the big switch at its top and on the row that opens it. */
    val master: SwitchOption? = null,
    /** A paragraph at the top of the page. */
    val intro: Txt? = null,
    /** A block pinned under the app bar, in sight while its settings scroll. */
    val header: String? = null,
    /** Each group is a tab of its own instead of a part of one list. */
    val tabs: Boolean = false
)

class Section(val icon: ImageVector, val page: Page)
