package zrx.zeroxware.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import zrx.zeroxware.icons.FluxOutline
import zrx.zeroxware.icons.FluxPalette
import zrx.zeroxware.icons.ThemedIconColors

/**
 * The Flux colours as OxygenOS's icon panel shows them ("Match wallpaper colour"): one swatch per
 * colour variant of the wallpaper, a circle split on the diagonal into the glyph colour (upper
 * left) and the plate colour (lower right), in the phone's current light or dark mode.
 */
@Composable
internal fun FluxColors(value: Int, onSelect: (Int) -> Unit) {
    val context = LocalContext.current
    val dark = ThemedIconColors.isDark(context)
    val swatches = remember(dark) {
        val unread = 0xFF888888.toInt() to 0xFF444444.toInt()
        (0 until FluxPalette.COUNT).map { runCatching { FluxPalette.colors(context, it, dark) }.getOrDefault(unread) }
    }
    BlockFrame(t("Цвет", "Colour"), t("Под цвет обоев", "Match wallpaper colour")) {
        swatches.forEachIndexed { i, (plate, glyph) ->
            Swatch(i == value, { onSelect(i) }, "${t("Цвет", "Colour")} ${i + 1}") {
                Box(Modifier.fillMaxSize().drawBehind {
                    drawArc(Color(plate), -45f, 180f, true)
                    drawArc(Color(glyph), 135f, 180f, true)
                })
            }
        }
    }
}

/** OnePlus's shapes drawn as they are, the name of the chosen one under the title. */
@Composable
internal fun FluxShapes(value: String, radius: Int, onSelect: (String) -> Unit) {
    val paths = remember(radius) {
        FluxOutline.ALL.associateWith { runCatching { FluxOutline.path(it, radius).asComposePath() }.getOrNull() }
    }
    fun name(shape: String) = when (shape) {
        FluxOutline.SQUARE -> t("Скруглённый квадрат", "Rounded square")
        FluxOutline.OCTAGON -> t("Восьмиугольник", "Octagon")
        FluxOutline.LEAF -> t("Лист", "Leaf")
        FluxOutline.STICKER -> t("Наклейка", "Sticker")
        FluxOutline.PECULIAR -> t("Подушка", "Cushion")
        else -> t("Круг", "Circle")
    }
    val accent = MaterialTheme.colorScheme.primary
    val plain = MaterialTheme.colorScheme.outline
    BlockFrame(t("Форма", "Shape"), name(value)) {
        FluxOutline.ALL.forEach { kind ->
            val chosen = kind == value
            val path = paths[kind]
            Swatch(chosen, { onSelect(kind) }, name(kind)) {
                Box(Modifier.size(26.dp).drawBehind {
                    if (path != null) scale(size.width / 150f, size.height / 150f, pivot = Offset.Zero) {
                        drawPath(path, if (chosen) accent else plain)
                    }
                })
            }
        }
    }
}

@Composable
private fun BlockFrame(title: String, summary: String, content: @Composable () -> Unit) = Column(Modifier.padding(vertical = 16.dp)) {
    Text(title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
    Text(
        summary, Modifier.padding(horizontal = 20.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    // Six of them fill a phone's width; at a bigger scale they scroll.
    Row(
        Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}
