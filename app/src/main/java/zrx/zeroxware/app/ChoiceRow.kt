@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package zrx.zeroxware.app

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ChoiceRow(
    title: String, summary: String?, options: List<String>, selected: Int, place: Place,
    help: String? = null, flash: Boolean = false, onSelect: (Int) -> Unit
) = Segment(place, flash) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
        RowTexts(title, summary, help = help)
        Spacer(Modifier.height(12.dp))
        ConnectedChoice(options, selected, onSelect)
    }
}

/** A button's text: smaller letters, at a bigger scale of the app, before a cut-off word. */
@Composable
fun ButtonLabel(text: String) {
    val style = MaterialTheme.typography.labelLarge
    Text(text, maxLines = 1, style = style, autoSize = TextAutoSize.StepBased(10.sp, style.fontSize))
}

/** A connected button group: one choice of a few, the checked one turns round. */
@Composable
fun ConnectedChoice(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, label ->
            ToggleButton(
                checked = i == selected,
                onCheckedChange = { if (i != selected) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(i)
                } },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                colors = ToggleButtonDefaults.toggleButtonColors(containerColor = MaterialTheme.colorScheme.inset),
                contentPadding = PaddingValues(horizontal = 8.dp),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            ) { ButtonLabel(label) }
        }
    }
}

private val TINTS = listOf(
    0 to Txt("Без оттенка", "No tint"), 0xFF8AB4F8.toInt() to Txt("Голубой", "Blue"), 0xFFA8DAB5.toInt() to Txt("Зелёный", "Green"),
    0xFFFDD663.toInt() to Txt("Жёлтый", "Yellow"), 0xFFF6AEA9.toInt() to Txt("Розовый", "Pink"), 0xFFD7AEFB.toInt() to Txt("Сиреневый", "Lilac"),
    0xFF78D9EC.toInt() to Txt("Бирюзовый", "Turquoise"), 0xFFFCAD70.toInt() to Txt("Оранжевый", "Orange")
)

/** A row of colours; 0 is "no tint". */
@Composable
fun TintBlock(title: String, value: Int, onSelect: (Int) -> Unit) = Column(Modifier.padding(vertical = 16.dp)) {
    Text(title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(12.dp))
    val swatches = if (TINTS.any { it.first == value }) TINTS else TINTS + (value to Txt("Свой цвет", "Your own colour"))
    // The chosen one is in sight from the start, even at the end of the row.
    val row = rememberLazyListState((swatches.indexOfFirst { it.first == value } - 2).coerceAtLeast(0))
    LazyRow(Modifier.selectableGroup(), row, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
        items(swatches) { (color, name) ->
            val c = MaterialTheme.colorScheme
            Swatch(color == value, { onSelect(color) }, name.toString()) {
                Box(Modifier.fillMaxSize().background(if (color == 0) c.inset else Color(color)), contentAlignment = Alignment.Center) {
                    if (color == 0) Icon(Icons.Rounded.Block, null, Modifier.size(18.dp), tint = c.onSurfaceVariant)
                }
            }
        }
    }
}

/** A round 48 dp choice: the chosen one shrinks into a ring. */
@Composable
fun Swatch(chosen: Boolean, onClick: () -> Unit, label: String, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val inset by animateDpAsState(if (chosen) 5.dp else 0.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "inset")
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) c.primary else c.outline, CircleShape)
            .semantics { contentDescription = label }
            .selectable(chosen, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onClick()
            }
            .padding(inset.coerceAtLeast(0.dp)).clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
