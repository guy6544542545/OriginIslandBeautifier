@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package zrx.zeroxware.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Name and value on one line, the slider under them. */
@Composable
fun SliderRow(
    title: String, value: Int, default: Int, range: IntRange, typed: IntRange, unit: String, place: Place,
    help: String? = null, ends: Pair<String, String>? = null, flash: Boolean = false, live: Boolean = true, onChange: (Int) -> Unit
) = Segment(place, flash) { SliderBlock(title, value, default, range, typed, unit, help, ends, live, onChange) }

/** With [live] off the value is told only when the finger lifts: for a setting that would move the slider itself. */
@Composable
private fun SliderBlock(
    title: String, value: Int, default: Int, range: IntRange, typed: IntRange, unit: String,
    help: String?, ends: Pair<String, String>?, live: Boolean, onChange: (Int) -> Unit
) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    var typing by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val c = MaterialTheme.colorScheme
    val shown = local.roundToInt()
    val outside = shown !in range
    fun reset() {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        local = default.toFloat()
        onChange(default)
    }
    if (typing) ValueDialog(title, shown, default, range, typed, unit, help, { typing = false }) {
        local = it.toFloat()
        onChange(it)
    }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (ends != null) 12.dp else 4.dp)) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            RowTexts(title, null, Modifier.weight(1f), help)
            // The reset button's place is always kept, so the name does not jump under the finger.
            Box(Modifier.size(36.dp)) { ResetButton(title, shown != default, ::reset) }
            // Tap the value to type one, hold it to put back the default.
            Box(
                Modifier.clip(CircleShape).background(if (outside) c.errorContainer else c.inset)
                    .combinedClickable(onClickLabel = t("Ввести число", "Type a number"), onClick = { typing = true }, onLongClick = ::reset)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("$shown$unit", style = MaterialTheme.typography.labelLarge, color = if (outside) c.onErrorContainer else c.onSurface)
            }
        }
        // A number typed past the slider's end leaves the thumb at that end.
        Slider(
            local.coerceIn(range.first.toFloat(), range.last.toFloat()),
            {
                // The default is easy to find again by hand.
                if (shown != default && it.roundToInt() == default) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                local = it
                if (live) onChange(it.roundToInt())
            },
            Modifier.semantics {
                contentDescription = title
                stateDescription = "$shown$unit"
            },
            onValueChangeFinished = { if (!live) onChange(local.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            track = { state -> SliderTrack(state, range, default) }
        )
        AnimatedVisibility(outside, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            RangeWarning(t("Вне диапазона ползунка: ${range.first}…${range.last}$unit", "Outside the slider: ${range.first}…${range.last}$unit"))
        }
        ends?.let { (low, high) ->
            Row {
                Text(low, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                Text(high, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResetButton(title: String, shown: Boolean, onClick: () -> Unit) =
    AnimatedVisibility(shown, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Replay, t("Сбросить: $title", "Reset $title"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/**
 * Material's track, filled from zero where the range goes both ways, with a dot at the default.
 * The thumb stands clear of both parts, and the far ends keep their stop dots.
 */
@Composable
private fun SliderTrack(state: SliderState, range: IntRange, default: Int) {
    val c = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val span = (range.last - range.first).toFloat()
        fun place(value: Float) = ((value - range.first) / span).coerceIn(0f, 1f) * size.width
        val round = size.height / 2f
        val tight = 2.dp.toPx()
        val gap = 8.dp.toPx()
        val thumb = place(state.value)
        val zero = place(0f)
        fun part(from: Float, to: Float, color: Color) {
            if (to - from < 1f) return
            fun corner(x: Float) = CornerRadius((if (x < 1f || x > size.width - 1f) round else tight).coerceAtMost(to - from))
            val left = corner(from)
            val right = corner(to)
            drawPath(Path().apply { addRoundRect(RoundRect(Rect(from, 0f, to, size.height), left, right, right, left)) }, color)
        }
        part(0f, minOf(zero, thumb - gap), c.outlineVariant)
        part(maxOf(zero, thumb + gap), size.width, c.outlineVariant)
        part(zero, thumb - gap, c.primary)
        part(thumb + gap, zero, c.primary)
        val point = 2.dp.toPx()
        fun dot(x: Float) {
            val at = x.coerceIn(round, size.width - round)
            // Not in the thumb's gap.
            if (abs(at - thumb) < gap + point) return
            val filled = at > minOf(zero, thumb) && at < maxOf(zero, thumb)
            drawCircle(if (filled) c.onPrimary else c.primary, point, Offset(at, size.height / 2f))
        }
        dot(size.width)
        if (zero > 0f) dot(0f)
        // Zero shows as the start of the fill already.
        if (default > range.first && default < range.last && default != 0) dot(place(default.toFloat()))
    }
}

/** A line that says a number is not one the slider can stand at. */
@Composable
private fun RangeWarning(text: String) = Row(Modifier.padding(vertical = 4.dp)) {
    Icon(Icons.Rounded.WarningAmber, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
    Spacer(Modifier.width(8.dp))
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/**
 * Typing a slider's value: any whole number of [typed], with a warning outside the slider's own
 * [range]; a number past [typed] becomes its end. Empty or "-" is not accepted.
 */
@Composable
private fun ValueDialog(
    title: String, value: Int, default: Int, range: IntRange, typed: IntRange, unit: String, help: String?,
    onDismiss: () -> Unit, onSet: (Int) -> Unit
) {
    // The number comes selected, so typing replaces it; the keyboard opens with the dialog.
    var field by remember { mutableStateOf(TextFieldValue(value.toString(), TextRange(0, value.toString().length))) }
    val text = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val parsed = text.trim().toIntOrNull()
    fun confirm() {
        parsed?.let { onSet(it.coerceIn(typed)) }
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (help != null) {
                    Text(help, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(16.dp))
                }
                OutlinedTextField(
                    field, { new -> field = new.copy(text = new.text.filter { it.isDigit() || it == '-' }.take(5)) },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    suffix = if (unit.isNotEmpty()) ({ Text(unit.trim()) }) else null,
                    isError = parsed == null || parsed !in range,
                    supportingText = {
                        Text(t("от ${range.first} до ${range.last}$unit, по умолчанию $default$unit",
                            "${range.first} to ${range.last}$unit, $default$unit by default"))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { confirm() })
                )
                if (parsed != null && parsed !in range) {
                    RangeWarning(
                        t("Число выходит за диапазон ползунка: вид или анимация могут сломаться.",
                            "The number is outside the slider's range: the look or the animation may break.")
                    )
                    if (parsed !in typed) {
                        val end = "${parsed.coerceIn(typed)}$unit"
                        RangeWarning(t("Дальше $end нельзя — поставится $end.", "No further than $end: $end will be set."))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(::confirm, enabled = parsed != null) {
                Text(if (parsed != null && parsed !in range) t("Всё равно поставить", "Set anyway") else t("Готово", "Done"))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(t("Отмена", "Cancel")) } }
    )
}
