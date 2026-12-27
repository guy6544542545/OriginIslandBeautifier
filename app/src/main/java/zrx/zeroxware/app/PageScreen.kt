@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package zrx.zeroxware.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import zrx.zeroxware.icons.IconLook

/** Too low for a block pinned over the list: a phone on its side. */
@Composable
private fun lowScreen(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }

/** A page laid out as the lines of its list. */
private sealed class Line(val key: String) {
    class Master(val option: SwitchOption) : Line(option.key)
    class Text(key: String, val kind: Kind, val text: Txt) : Line(key)
    class Setting(val option: Option, val place: Place) : Line(option.key)
    class Header(val id: String) : Line("header:$id")
    enum class Kind { INTRO, LABEL, FOOTER }
}

private fun lines(page: Page, groups: List<Group>, values: Values, header: Boolean): List<Line> = buildList {
    if (header) page.header?.let { add(Line.Header(it)) }
    page.master?.let { add(Line.Master(it)) }
    page.intro?.let { add(Line.Text("intro", Line.Kind.INTRO, it)) }
    groups.forEachIndexed { i, group ->
        if (group.look != null && !IconLook.covers(group.look, IconLook.shown(values))) return@forEachIndexed
        val options = group.options.filter { it.visible(values) }
        if (options.isEmpty()) return@forEachIndexed
        group.title?.takeIf { !page.tabs }?.let { add(Line.Text("label:$i", Line.Kind.LABEL, it)) }
        options.forEachIndexed { at, option -> add(Line.Setting(option, Place(at, options.size))) }
        group.footer?.let { add(Line.Text("footer:$i", Line.Kind.FOOTER, it)) }
    }
}

@Composable
internal fun PageScreen(page: Page, focus: String?, state: UiState, model: MainViewModel, onBack: () -> Unit, open: (String) -> Unit) {
    // On a low screen the preview goes with the list instead of standing over it.
    val header: (@Composable () -> Unit)? = page.header?.takeIf { !lowScreen() }?.let { id ->
        { PageHeader(id, state.values, Modifier.padding(horizontal = sideRoom()).padding(bottom = 12.dp)) }
    }
    if (page.tabs) return TabsScreen(page, focus, state, model, header, onBack, open)
    val title = page.title.toString()
    val list = rememberLazyListState()
    Frame(title, { BarTitle(title) }, onBack, below = header, strength = list::under) { padding ->
        Lines(page, page.groups, focus, list, padding, state, model, open)
    }
}

/** A page whose groups are tabs, a list each. */
@Composable
private fun TabsScreen(
    page: Page, focus: String?, state: UiState, model: MainViewModel, header: (@Composable () -> Unit)?, onBack: () -> Unit, open: (String) -> Unit
) {
    // A hidden setting's tab too: there is what hides it.
    val start = page.groups.indexOfFirst { g -> g.options.any { it.key == focus } }.coerceAtLeast(0)
    val pager = rememberPagerState(start) { page.groups.size }
    val lists = page.groups.map { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    Frame(
        page.title.toString(), { BarTitle(page.title.toString()) }, onBack,
        strength = { lists[pager.currentPage].under() },
        below = {
            header?.invoke()
            PrimaryTabRow(pager.targetPage, Modifier.padding(horizontal = sideRoom() - 16.dp), containerColor = Color.Transparent, divider = {}) {
                page.groups.forEachIndexed { i, group ->
                    Tab(
                        pager.targetPage == i, { scope.launch { pager.animateScrollToPage(i) } },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        // Four names share the width at any scale: less padding than Material's 16 dp, and smaller letters before a cut-off word.
                        Box(Modifier.height(48.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                            val style = MaterialTheme.typography.titleSmall
                            Text(group.title.toString(), maxLines = 1, style = style, autoSize = TextAutoSize.StepBased(10.sp, style.fontSize))
                        }
                    }
                }
            }
        }
    ) { padding ->
        // Swiping is the sliders': a finger that misses one must not turn the page.
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = page.groups.size, userScrollEnabled = false) { i ->
            Lines(page, listOf(page.groups[i]), focus, lists[i], padding.lower(8.dp), state, model, open)
        }
    }
}

private fun PaddingValues.lower(by: Dp): PaddingValues = with(LayoutDirection.Ltr) {
    PaddingValues(calculateLeftPadding(this), calculateTopPadding() + by, calculateRightPadding(this), calculateBottomPadding())
}

@Composable
private fun Lines(
    page: Page, groups: List<Group>, focus: String?, list: LazyListState, padding: PaddingValues,
    state: UiState, model: MainViewModel, open: (String) -> Unit
) {
    val low = lowScreen()
    val lines = lines(page, groups, state.values, low)
    // Search opens a page at one of its rows: bring it into sight once, and flash it.
    var found by rememberSaveable { mutableStateOf(focus == null) }
    var flash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (found) return@LaunchedEffect
        found = true
        // A tab that does not have it has nothing to show.
        if (page.master?.key != focus && groups.none { g -> g.options.any { it.key == focus } }) return@LaunchedEffect
        // Hidden for now: the switch of a page that is off, or else the row before it, which is what it hangs on.
        val master = lines.firstOrNull { it is Line.Master }
        val before = groups.firstOrNull { g -> g.options.any { it.key == focus } }?.options.orEmpty().takeWhile { it.key != focus }
            .lastOrNull { it.visible(state.values) }
        val target = lines.firstOrNull { it.key == focus }
            ?: master?.takeUnless { page.master?.let { state.values.on(it.key, it.default) } == true }
            ?: lines.firstOrNull { it.key == before?.key } ?: master ?: return@LaunchedEffect
        val at = lines.indexOf(target)
        if (low) list.scrollToItem(at) else if (at > 3) list.scrollToItem(at - 2)
        flash = target.key
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), list, padding, verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        itemsIndexed(lines, key = { _, line -> line.key }) { i, line ->
            val spec = MaterialTheme.motionScheme
            Box(Modifier.animateItem(spec.defaultEffectsSpec(), spec.defaultSpatialSpec(), spec.fastEffectsSpec())) {
                when (line) {
                    is Line.Header -> PageHeader(line.id, state.values, Modifier.padding(bottom = 12.dp))
                    is Line.Master -> MainSwitch(
                        page.title.toString(), state.values.on(line.option.key, line.option.default), flash == line.key
                    ) { model.set(line.option, line.option.value(it)) }
                    is Line.Text -> when (line.kind) {
                        Line.Kind.INTRO -> Intro(line.text.toString())
                        Line.Kind.LABEL -> SectionLabel(line.text.toString(), first = line === lines.first())
                        Line.Kind.FOOTER -> Footer(line.text.toString())
                    }
                    is Line.Setting -> {
                        // A list keeps its distance from the big switch, and from the list before it where no name stands between them.
                        val before = lines.getOrNull(i - 1)
                        val list = before is Line.Master || before is Line.Setting || before is Line.Text && before.kind == Line.Kind.FOOTER
                        Box(if (line.place.first && list) Modifier.padding(top = 16.dp) else Modifier) {
                            SettingRow(line.option, line.place, flash == line.key, state, model, open)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingRow(option: Option, place: Place, flash: Boolean, state: UiState, model: MainViewModel, open: (String) -> Unit) {
    val values = state.values
    val title = option.title.toString()
    val summary = option.summary?.toString()
    val help = option.help?.toString()
    when (option) {
        is SwitchOption -> SwitchRow(title, summary, values.on(option.key, option.default), place, help, flash) {
            model.set(option, option.value(it))
        }
        is SliderOption -> SliderRow(
            title, values.int(option.key, option.default), option.default, option.range, option.typed, option.unit, place, help,
            option.ends?.let { it.first.toString() to it.second.toString() }, flash
        ) { model.set(option, it.toString()) }
        is ChoiceOption -> {
            val current = values.text(option.key, option.default)
            val chosen = option.choices.indexOfFirst { it.value == current }
            ChoiceRow(title, summary, option.choices.map { it.title.toString() }, chosen, place, help, flash) {
                model.set(option, option.choices[it].value)
            }
        }
        is TintOption -> Segment(place, flash) { TintBlock(title, values.int(option.key, 0)) { model.set(option, it.toString()) } }
        is PageOption -> {
            val master = option.page.master
            val now = if (option.page.id != FeatureCatalog.ICONS) summary
            else t("Сейчас: ", "Now: ") + IconLook.title(IconLook.used(values), state.icons.packs)
            LinkRow(title, now, place, checked = master?.let { values.on(it.key, it.default) }, flash = flash,
                trailing = if (master == null) ({ Chevron() }) else null,
                onChange = { on -> master?.let { model.set(it, it.value(on)) } }) { open(Routes.page(option.page.id)) }
        }
        is ShortcutOption -> LinkRow(title, summary, place, trailing = { Chevron() }) { open(Routes.page(option.page, option.focus)) }
        is BlockOption -> SettingBlock(option, place, flash, state, model)
    }
}
