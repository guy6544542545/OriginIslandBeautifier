package zrx.zeroxware.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import zrx.zeroxware.core.lerp
import zrx.zeroxware.core.smoothstep

/**
 * The light of [TorchCard]'s beam, rendered per pixel at a reduced size: a bright core at the
 * torch's head, the light spread up to the strength arc, a faint haze out to the full reach and a
 * dim glow around it all. Its sides are soft over [SOFTNESS] degrees.
 */
internal class TorchGlow {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private var bitmap: Bitmap? = null
    private var field: Field? = null

    /**
     * Renders the light for a card of [width]×[height] with the torch's head at ([originX],
     * [originY]): it reaches [radius] of [fullReach] px, [beam] degrees to either side, at [power] 0..1.
     * The whole card is covered: the haze reaches below the torch, and an edge would show.
     */
    fun render(
        width: Int, height: Int, originX: Float, originY: Float,
        radius: Float, fullReach: Float, beam: Float, power: Float,
    ) {
        val w = (width * SCALE).roundToInt().coerceAtLeast(1)
        val h = (height * SCALE).roundToInt().coerceAtLeast(1)
        val target = bitmap?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap = it }
        bounds.set(0f, 0f, width.toFloat(), h / SCALE)
        val ox = originX * SCALE
        val oy = originY * SCALE
        val field = field?.takeIf { it.fits(w, h, ox, oy) } ?: Field(w, h, ox, oy, width * SCALE).also { field = it }
        val pixels = field.pixels
        pixels.fill(0)
        val r = radius * SCALE
        val full = fullReach * SCALE
        for (i in pixels.indices) {
            val distance = field.distance[i]
            val inside = smooth(beam + SOFTNESS, beam - SOFTNESS, field.angle[i])
            val beamLight = if (inside <= 0f) 0f else inside * (
                0.95f * exp(-distance / (0.3f * r)) +
                    0.6f * (1f - smooth(0.45f * r, 1.2f * r, distance)) +
                    0.16f * (1f - smooth(r, full * 1.1f, distance))
                )
            val bright = (beamLight + field.core[i]) * power
            val dim = field.haze[i] * power
            val alpha = (bright + dim).coerceIn(0f, 1f)
            if (alpha <= 0.002f) continue
            // White at the head, lavender further out; the haze is a dusky violet.
            val t = smooth(0f, 1.1f, distance / r)
            val share = bright / (bright + dim)
            val red = share * lerp(255f, 178f, t) + (1 - share) * 92f
            val green = share * lerp(255f, 172f, t) + (1 - share) * 86f
            val blue = share * 255f + (1 - share) * 160f
            pixels[i] = ((alpha * 255f).roundToInt() shl 24) or
                (red.roundToInt() shl 16) or (green.roundToInt() shl 8) or blue.roundToInt()
        }
        target.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /** Draws what was rendered last over the card. */
    fun draw(canvas: Canvas) {
        bitmap?.let { canvas.drawBitmap(it, null, bounds, paint) }
    }

    /** 0 at [from], 1 at [to], eased between; [from] may be the larger. */
    private fun smooth(from: Float, to: Float, x: Float) = smoothstep((x - from) / (to - from))

    /**
     * What stays the same from frame to frame for one glow size: each pixel's distance and angle
     * from the torch's head and the core and haze that hang on distance alone. Rebuilt only when
     * the card is laid out anew.
     */
    private class Field(val w: Int, val h: Int, val ox: Float, val oy: Float, card: Float) {
        val pixels = IntArray(w * h)
        val distance = FloatArray(w * h)
        val angle = FloatArray(w * h)
        val core = FloatArray(w * h)
        val haze = FloatArray(w * h)

        init {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val dx = x + 0.5f - ox
                val dy = oy - (y + 0.5f)
                val d = hypot(dx, dy)
                distance[i] = d
                angle[i] = Math.toDegrees(atan2(abs(dx), dy).toDouble()).toFloat()
                core[i] = exp(-(d / (0.07f * card)).let { it * it })
                haze[i] = 0.13f * exp(-(d / (0.6f * card)).let { it * it })
            }
        }

        fun fits(w: Int, h: Int, ox: Float, oy: Float) = w == this.w && h == this.h && ox == this.ox && oy == this.oy
    }

    private companion object {
        /** The rendered picture's share of the card's size. */
        const val SCALE = 1f / 3f
        const val SOFTNESS = 9f
    }
}
