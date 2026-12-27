package zrx.zeroxware.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

private val BLUR_RADIUS = 24.dp
/** How much of the bar's own colour lies over the blur: enough for text on any row to stay readable. */
private const val TINT = 0.72f

/**
 * A bar that blurs the list going under it. The list is recorded into [content] ([blurSource]) and
 * the bar ([blurBehind], placed over the list's top left corner) draws that recording once more
 * through a blur.
 */
class BarBlur internal constructor(internal val content: GraphicsLayer, internal val blurred: GraphicsLayer)

@Composable
fun rememberBarBlur(): BarBlur {
    val content = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return remember(content, blurred) { BarBlur(content, blurred) }
}

fun Modifier.blurSource(blur: BarBlur, background: Color) = drawWithContent {
    blur.content.record {
        drawRect(background)
        this@drawWithContent.drawContent()
    }
    drawLayer(blur.content)
}

/** [strength] goes from 0 (the list is at its top, nothing under the bar) to 1 and is read while drawing. */
fun Modifier.blurBehind(blur: BarBlur, tint: Color, strength: () -> Float) = drawWithContent {
    val shown = strength()
    if (shown > 0f) {
        val radius = BLUR_RADIUS.toPx()
        // Recorded past the bar's edge, so the blur there has real neighbours to mix in.
        val area = IntSize(ceil(size.width).toInt(), ceil(size.height + radius * 2).toInt())
        blur.blurred.record(size = area) { drawLayer(blur.content) }
        blur.blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        blur.blurred.alpha = shown
        clipRect { drawLayer(blur.blurred) }
        drawRect(tint, alpha = shown * TINT)
    }
    drawContent()
}
