package zrx.zeroxware.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.glass.GlassPreviewView
import zrx.zeroxware.glass.GlassSettings
import zrx.zeroxware.glass.GlassStyle
import zrx.zeroxware.systemui.LockClockView

/** A block pinned under the app bar of its page. */
@Composable
internal fun PageHeader(id: String, values: Values, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(28.dp))) {
        when (id) {
            "glass_preview" -> GlassPreview(values)
            "clock_preview" -> ClockPreview(values)
        }
    }
}

@Composable
private fun ClockPreview(values: Values) {
    val on = values.on(Keys.LOCK_CLOCK_ANIME)
    val scale = values.int(Keys.LOCK_CLOCK_SCALE, 100) / 100f
    val date = values.on(Keys.LOCK_CLOCK_DATE)
    val shift = (values.int(Keys.LOCK_CLOCK_OFFSET, 0) / CLOCK_SHIFT_MOST).coerceIn(-1f, 1f)
    Box(
        Modifier.fillMaxWidth().height(136.dp)
            .background(Brush.linearGradient(listOf(Color(0xFF2B2160), Color(0xFF7A4C9A), Color(0xFFF0A27A)))),
        contentAlignment = Alignment.Center
    ) {
        if (!on) Text(
            t("Системные часы OriginOS", "OriginOS clock"),
            color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium
        )
        else AndroidView(
            factory = { LockClockView(it).apply { addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> centre() } } },
            update = {
                it.configure(scale * CLOCK_PREVIEW, date)
                it.tag = shift
                it.centre()
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** The preview's scale to the lock screen. */
private const val CLOCK_PREVIEW = 0.46f

/** The end of the shift's slider, dp. */
private const val CLOCK_SHIFT_MOST = 120f

/** The clock grows from its top; here it stands in the middle of the preview, and the shift (its tag, -1..1) takes it to the edges. */
private fun LockClockView.centre() {
    val room = ((height - faceHeight - dateHeight) / 2f).coerceAtLeast(0f)
    translationY = room * (1f + 0.9f * (tag as? Float ?: 0f))
}

/** The glass style the hooks would read from these values. */
internal fun glassStyle(values: Values) = GlassStyle(
    values.on(GlassSettings.HIGHLIGHTS, true),
    values.int(GlassSettings.TINT, 0),
    values.int(GlassSettings.TINT_STRENGTH, 40).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.TONE, 0).coerceIn(-TYPED_MAX, TYPED_MAX) / 100f,
    values.int(GlassSettings.BLUR, 100).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.SHADE_BLUR, 100).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.REFRACTION, 100).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.LIQUID, 100).coerceIn(1, TYPED_MAX) / 100f,
    values.int(GlassSettings.FROST, 100).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.STROKE_ALPHA, 100).coerceIn(0, TYPED_MAX) / 100f,
    values.int(GlassSettings.STROKE_WIDTH, 100).coerceIn(1, TYPED_MAX) / 100f,
    values.int(GlassSettings.SATURATION, 100).coerceIn(0, TYPED_MAX) / 100f
)

/** vivo's real glass on three plates over a busy backdrop, following the sliders live. */
@Composable
private fun GlassPreview(values: Values) {
    val style = glassStyle(values)
    AndroidView(
        factory = { GlassPreviewView(it) },
        update = { it.setStyle(style) },
        modifier = Modifier.fillMaxWidth().height(112.dp)
    )
}
