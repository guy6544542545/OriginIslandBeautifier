@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package zrx.zeroxware.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * The rows every page is made of: segments of a rounded list, 2 dp apart, round at the list's ends
 * and tight between, which round up fully while pressed.
 */

/** Gap between two segments. */
val ROW_GAP = 2.dp
private val OUTER = 28.dp
private val INNER = 4.dp
private val ROW_PADDING = PaddingValues(horizontal = 20.dp, vertical = 12.dp)

/** A row's height: one line needs less than two. */
private fun rowHeight(summary: String?) = if (summary.isNullOrEmpty()) 56.dp else 72.dp

/** Where a row stands in its list. */
data class Place(val index: Int, val count: Int) {
    val first get() = index == 0
    val last get() = index == count - 1

    companion object {
        val ALONE = Place(0, 1)
    }
}

@Composable
private fun segmentShape(place: Place, pressed: Boolean): Shape {
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    // A spring may swing below zero, which a corner cannot be.
    val top by animateDpAsState(if (place.first || pressed) OUTER else INNER, spec, label = "top")
    val bottom by animateDpAsState(if (place.last || pressed) OUTER else INNER, spec, label = "bottom")
    return RoundedCornerShape(top.coerceAtLeast(0.dp), top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp))
}

/** Two soft blinks once [flash] turns true, 0..1. */
@Composable
private fun rememberFlash(flash: Boolean): Animatable<Float, AnimationVector1D> {
    val glow = remember { Animatable(0f) }
    LaunchedEffect(flash) {
        if (!flash) return@LaunchedEffect
        repeat(2) {
            glow.animateTo(1f, tween(300))
            glow.animateTo(0f, tween(500))
        }
    }
    return glow
}

/** A segment; [flash] turns true when search has brought the user to it. */
@Composable
fun Segment(place: Place, flash: Boolean = false, pressed: Boolean = false, content: @Composable () -> Unit) {
    val shape = segmentShape(place, pressed)
    val c = MaterialTheme.colorScheme
    val glow = rememberFlash(flash)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(c.row).drawWithContent {
            if (glow.value > 0f) drawRect(c.primary, alpha = glow.value * 0.24f)
            drawContent()
        }
    ) { CompositionLocalProvider(LocalContentColor provides c.onSurface, content = content) }
}

@Composable
internal fun RowTexts(title: String, summary: String?, modifier: Modifier = Modifier, help: String? = null) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            if (help != null) HelpButton(title, help)
        }
        if (!summary.isNullOrEmpty()) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The long description, out of the way until asked for. */
@Composable
private fun HelpButton(title: String, help: String) {
    val tooltip = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    BackHandler(tooltip.isVisible) { tooltip.dismiss() }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            RichTooltip(
                title = { Text(title) }, shape = RoundedCornerShape(20.dp),
                colors = TooltipDefaults.richTooltipColors(c.secondaryContainer, c.onSecondaryContainer, c.onSecondaryContainer, c.primary)
            ) { Text(help) }
        },
        state = tooltip,
        enableUserInput = false
    ) {
        Box(
            Modifier.padding(start = 2.dp).size(24.dp).clip(CircleShape)
                .clickable(role = Role.Button) { scope.launch { tooltip.show() } },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Outlined.Info, t("Подробнее: $title", "More on $title"), Modifier.size(18.dp), tint = c.onSurfaceVariant) }
    }
}

@Composable
internal fun RowSwitch(checked: Boolean) {
    val mark: (@Composable () -> Unit)? = if (checked) ({ Icon(Icons.Rounded.Check, null, Modifier.size(SwitchDefaults.IconSize)) }) else null
    Switch(checked, null, thumbContent = mark)
}

@Composable
fun SwitchRow(
    title: String, summary: String?, checked: Boolean, place: Place, help: String? = null, flash: Boolean = false, onChange: (Boolean) -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    Segment(place, flash, pressed) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = rowHeight(summary))
                .toggleable(checked, touch, ripple(), role = Role.Switch) {
                    haptics.toggle(it)
                    onChange(it)
                }
                .padding(ROW_PADDING),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RowTexts(title, summary, Modifier.weight(1f).padding(end = 16.dp), help)
            RowSwitch(checked)
        }
    }
}

private fun HapticFeedback.toggle(on: Boolean) =
    performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

/**
 * A row that opens a page. With [checked] it also has that page's switch, in a part of its own
 * behind a divider: the text opens, the switch toggles.
 */
@Composable
fun LinkRow(
    title: String, summary: String?, place: Place, icon: ImageVector? = null, checked: Boolean? = null, flash: Boolean = false,
    onChange: (Boolean) -> Unit = {}, trailing: (@Composable RowScope.() -> Unit)? = null, onClick: () -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    Segment(place, flash, pressed) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = rowHeight(summary))
                    .clickable(touch, ripple(), role = Role.Button, onClick = onClick).padding(ROW_PADDING),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (icon != null) {
                    IconBadge(icon)
                    Spacer(Modifier.width(16.dp))
                }
                RowTexts(title, summary, Modifier.weight(1f))
                if (trailing != null) {
                    Spacer(Modifier.width(12.dp))
                    trailing()
                }
            }
            if (checked != null) {
                VerticalDivider(Modifier.padding(vertical = 16.dp))
                Box(
                    Modifier.fillMaxHeight().semantics { contentDescription = title }
                        .toggleable(checked, remember { MutableInteractionSource() }, ripple(), role = Role.Switch) {
                            haptics.toggle(it)
                            onChange(it)
                        }
                        .padding(start = 16.dp, end = 20.dp),
                    contentAlignment = Alignment.Center
                ) { RowSwitch(checked) }
            }
        }
    }
}

/** Marks a row that opens a page and has no switch to show it. */
@Composable
fun Chevron() = RowMark(Icons.AutoMirrored.Rounded.KeyboardArrowRight)

/** What a tap on the row does, where it opens nothing. */
@Composable
fun RowMark(icon: ImageVector) = Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** A section's icon: one shape and one colour for all of them. */
@Composable
fun IconBadge(icon: ImageVector) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.size(40.dp).clip(CircleShape).background(c.secondaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = c.onSecondaryContainer)
    }
}

/** The switch at the top of a page, the only thing there is to a page that is off. */
@Composable
fun MainSwitch(title: String, checked: Boolean, flash: Boolean = false, onChange: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(if (checked) c.primaryContainer else c.row, spec, label = "container")
    val content by animateColorAsState(if (checked) c.onPrimaryContainer else c.onSurface, spec, label = "content")
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 16.dp else 28.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner")
    val haptics = LocalHapticFeedback.current
    val glow = rememberFlash(flash)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(container)
            .drawWithContent {
                if (glow.value > 0f) drawRect(c.primary, alpha = glow.value * 0.24f)
                drawContent()
            }
            .semantics { contentDescription = title }
            .toggleable(checked, touch, ripple(), role = Role.Switch) {
                haptics.toggle(it)
                onChange(it)
            }
            .heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(if (checked) t("Включено", "On") else t("Выключено", "Off"), style = MaterialTheme.typography.titleMedium, color = content)
        }
        RowSwitch(checked)
    }
}

@Composable
fun SectionLabel(text: String, first: Boolean = false) = Text(
    text, Modifier.padding(start = 20.dp, end = 20.dp, top = if (first) 8.dp else 20.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary
)

@Composable
fun Footer(text: String) = Text(
    text, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
fun Intro(text: String) = Text(
    text, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
)
