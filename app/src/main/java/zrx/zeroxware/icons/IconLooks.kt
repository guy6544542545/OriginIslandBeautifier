package zrx.zeroxware.icons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zrx.zeroxware.app.Keys
import zrx.zeroxware.app.MainViewModel
import zrx.zeroxware.app.Place
import zrx.zeroxware.app.ROW_GAP
import zrx.zeroxware.app.RootActions
import zrx.zeroxware.app.Segment
import zrx.zeroxware.app.Txt
import zrx.zeroxware.app.UiState
import zrx.zeroxware.app.Values
import zrx.zeroxware.app.on
import zrx.zeroxware.app.row
import zrx.zeroxware.app.t
import zrx.zeroxware.app.text

/** How the home screen's icons look. Only one look is in use at a time; the icon page chooses it. */
object IconLook {
    const val SYSTEM = "system"
    const val THEMED = "themed"
    const val GLASS = "glass"
    const val FLUX = "flux"
    const val AOSP = "aosp"
    /** Followed by the package of an icon pack; alone, any pack. */
    const val PACK = "pack:"

    /** Which look the home screen has, and which one the icon page shows: kept among the values, though no settings. */
    const val USED = "look in use"
    const val SHOWN = "look shown"
    /** Search and shortcuts name a look as a setting of the icon page. */
    const val FOCUS = "look:"

    val own = listOf(SYSTEM, THEMED, GLASS, FLUX, AOSP)

    fun used(values: Values) = values[USED] ?: SYSTEM
    fun shown(values: Values) = values[SHOWN] ?: used(values)
    fun chosen(values: Values) = shown(values) == used(values)

    /** Whether settings of the look [of] are those of [look]. */
    fun covers(of: String, look: String) = if (of == PACK) look.startsWith(PACK) else of == look

    /**
     * The look the stored settings make, in the launcher's order ([OriginOs7IconHook]). AOSP icons
     * are pictures in vivo's theme folder that no setting tells of: [aosp] says they are there.
     */
    fun read(values: Values, aosp: Boolean): String {
        val pack = values.text(LiveIconPack.SETTING_PACK, "")
        return when {
            pack.isNotBlank() -> PACK + pack
            values.on(FluxIcons.SETTING) -> FLUX
            values.on(ThemedIcons.SETTING_THEMED_GLASS) -> GLASS
            values.on(Keys.THEMED_ICONS) -> THEMED
            aosp -> AOSP
            else -> SYSTEM
        }
    }

    /**
     * Glass has the themed glyph on it rather than the app's own icon. Until glass is in use only
     * the choice is kept: putting glass on turns themed icons on for it ([RootActions.useLook]).
     */
    fun glassGlyph(values: Values) = !values.on(Keys.GLASS_KEEP_ICONS) && (values.on(Keys.THEMED_ICONS) || used(values) != GLASS)

    fun title(look: String, packs: List<IconPack> = emptyList()): Txt = when (look) {
        SYSTEM -> Txt("Системные", "System")
        THEMED -> Txt("Тематические", "Themed")
        GLASS -> Txt("Стекло", "Glass")
        FLUX -> Txt("Flux", "Flux")
        AOSP -> Txt("AOSP", "AOSP")
        else -> look.removePrefix(PACK).let { name -> (packs.firstOrNull { it.packageName == name }?.label ?: name).let { Txt(it, it) } }
    }

    fun summary(look: String, coverage: PackCoverage?): Txt? = when (look) {
        SYSTEM -> Txt("Как в OriginOS", "As in OriginOS")
        THEMED -> Txt("В цветах Material You", "In Material You colours")
        GLASS -> Txt("Подложки, как у виджетов", "Plates like the widgets")
        FLUX -> Txt("Двухцветные, из OxygenOS 16", "Two-tone, from OxygenOS 16")
        AOSP -> Txt("Круглые, своего цвета", "Round, in your own colour")
        else -> coverage?.let { Txt("Приложений: ${it.covered} из ${it.total}", "Apps: ${it.covered} of ${it.total}") }
    }
}

/** The looks as tiles, and under them the one that is chosen with the button that puts it on the home screen. */
@Composable
internal fun IconLooksBlock(state: UiState, model: MainViewModel, flash: Boolean) {
    val shown = IconLook.shown(state.values)
    val used = IconLook.used(state.values)
    val looks = IconLook.own + state.icons.packs.map { IconLook.PACK + it.packageName }
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        Segment(Place(0, 2), flash) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                looks.chunked(COLUMNS).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { look -> LookTile(look, look == shown, look == used, state, model, Modifier.weight(1f)) }
                        repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Segment(Place(1, 2)) { LookRow(shown, state, model) }
    }
}

private const val COLUMNS = 3

/** A wallpaper with four icons in this look. */
@Composable
private fun LookTile(look: String, chosen: Boolean, used: Boolean, state: UiState, model: MainViewModel, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val title = IconLook.title(look, state.icons.packs).toString()
    val inset by animateDpAsState(if (chosen) 5.dp else 0.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "inset")
    val night = LocalConfiguration.current.uiMode
    val samples by produceState(emptyList<ImageBitmap>(), look, sampleKey(look, state), night) {
        value = withContext(Dispatchers.Default) { model.iconSamples(look).map { it.asImageBitmap() } }
    }
    Column(
        modifier.clip(RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) { if (used) stateDescription = t("На рабочем столе", "On the home screen") }
            .selectable(chosen, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                model.showLook(look)
            }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(96.dp)
                    .border(if (chosen) 2.dp else 0.dp, if (chosen) c.primary else Color.Transparent, RoundedCornerShape(20.dp))
                    .padding(inset.coerceAtLeast(0.dp)).clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2B2160), Color(0xFF7A4C9A), Color(0xFFF0A27A)))),
                contentAlignment = Alignment.Center
            ) {
                // Clear of the edge while the tile is chosen too.
                val side = ((maxWidth + inset * 2 - 28.dp) / 2).coerceIn(16.dp, 34.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    samples.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { pair.forEach { Image(it, null, Modifier.size(side)) } }
                    }
                }
            }
            // On the corner, clear of the icons.
            if (used) Box(
                Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(22.dp).clip(CircleShape).background(c.row).padding(2.dp).clip(CircleShape).background(c.primary),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Check, null, Modifier.size(13.dp), tint = c.onPrimary) }
        }
        // A long name is set smaller rather than cut: a large interface scale leaves it little room.
        val type = MaterialTheme.typography.labelLarge
        Text(title, Modifier.padding(top = 6.dp, bottom = 4.dp), style = type, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (chosen) c.primary else c.onSurface, autoSize = TextAutoSize.StepBased(10.sp, type.fontSize, 0.5.sp))
    }
}

/** What a look's samples depend on: they are drawn again when it changes. */
private fun sampleKey(look: String, state: UiState): String = when (look) {
    IconLook.THEMED -> state.values[Keys.MONET_SCALE].orEmpty()
    IconLook.GLASS -> "${IconLook.glassGlyph(state.values)} ${state.values[Keys.MONET_SCALE]} ${state.values[ThemedIcons.SETTING_GLASS_GLYPH]}"
    IconLook.FLUX ->
        listOf(FluxIcons.SETTING_COLOR, FluxIcons.SETTING_SHAPE, FluxIcons.SETTING_RADIUS, FluxIcons.SETTING_SIZE)
            .joinToString { state.values[it].orEmpty() }
    IconLook.AOSP -> with(state.icons) { "$aospTint $aospInverted $aospScale" }
    else -> ""
}

/** The chosen look by name, and what can be done with it. */
@Composable
private fun LookRow(look: String, state: UiState, model: MainViewModel) {
    val c = MaterialTheme.colorScheme
    val icons = state.icons
    val used = look == IconLook.used(state.values)
    Column(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.Center) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(IconLook.title(look, icons.packs).toString(), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val gone = look.startsWith(IconLook.PACK) && icons.packs.none { IconLook.PACK + it.packageName == look }
                val summary = if (gone) t("Набор не установлен", "Not installed") else IconLook.summary(look, icons.coverage)?.toString()
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            when {
                !used -> Button(model::applyLook, enabled = !icons.applying) { Busy(icons.applying, t("Применить", "Apply")) }
                // Pictures of the apps there were: drawn again for new ones and for a changed colour.
                look == IconLook.AOSP -> FilledTonalButton(model::applyLook, enabled = !icons.applying) { Busy(icons.applying, t("Обновить", "Redraw")) }
                else -> Text(t("Сейчас", "In use"), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelLarge, color = c.primary)
            }
        }
        AnimatedVisibility(icons.applying && look == IconLook.AOSP, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            LinearProgressIndicator({ icons.progress }, Modifier.padding(top = 12.dp, end = 8.dp).fillMaxWidth())
        }
    }
}

/** A button's text whose place a ring takes while it works; the button keeps its width. */
@Composable
private fun Busy(busy: Boolean, text: String) = Box(contentAlignment = Alignment.Center) {
    Text(text, Modifier.alpha(if (busy) 0f else 1f), maxLines = 1)
    if (busy) CircularProgressIndicator(Modifier.size(18.dp).semantics { contentDescription = text }, strokeWidth = 2.dp)
}
