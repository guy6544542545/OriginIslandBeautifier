package zrx.zeroxware.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A made-up monochrome layer for adaptive icons that ship none, drawn as a white alpha mask that
 * takes the usual colour filter. [GlyphMask.of] builds it from the icon's layers, trying in turn:
 *
 *  1. a logo on a transparent foreground over a coloured background: the logo's own outline,
 *     minus details in a clearly different brightness;
 *  2. a flattened icon that is a plate with a logo on it: the colours along the plate's rim are
 *     the plate, pixels closer to the other colours are the logo; a flattened icon that is no
 *     plate at all is its own outline;
 *  3. nothing separable (photos, pixel art): normalised brightness, inverted when the rim is light.
 */
internal class GlyphMask private constructor(private val mask: Bitmap) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
    private val whole = Rect(0, 0, mask.width, mask.height)

    override fun draw(canvas: Canvas) = canvas.drawBitmap(mask, whole, bounds, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        /** Mask for [icon] as shown at [iconSize] px. */
        fun of(icon: AdaptiveIconDrawable, iconSize: Int): Drawable {
            // The layers are 1.5x the visible icon; keep the mask a little sharper than the icon,
            // with rows a multiple of 4 so the ALPHA_8 buffer has no padding.
            val viewport = 1f / (1f + 2f * AdaptiveIconDrawable.getExtraInsetFraction())
            val side = ((iconSize * 2f * viewport).roundToInt() + 3) / 4 * 4
            val reader = Reader(side, iconSize)
            val alpha = reader.fromTransparentLogo(icon) ?: reader.fromFlattened(icon)
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ALPHA_8)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(alpha))
            return GlyphMask(bitmap)
        }

        private const val PALETTE = 5
        /** A colour belongs to the plate when it holds this share of the plate's rim. */
        private const val RIM_SHARE = 0.10f
    }

    private class Reader(val side: Int, val iconSize: Int) {
        private val count = side * side
        /** Rounded square of the 72dp viewport within the 108dp layers, slightly inside any mask shape. */
        private val inView: BooleanArray = run {
            val margin = side / 6f + side * 0.02f
            val half = side / 2f - margin
            val corner = half * 0.45f
            val straight = half - corner
            val mid = side / 2f
            BooleanArray(count) { i ->
                val ox = (abs(i % side + 0.5f - mid) - straight).coerceAtLeast(0f)
                val oy = (abs(i / side + 0.5f - mid) - straight).coerceAtLeast(0f)
                ox <= half && oy <= half && ox * ox + oy * oy <= corner * corner
            }
        }
        private val viewCount = inView.count { it }

        private fun draw(vararg layers: Drawable?): IntArray {
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            for (layer in layers) layer?.run {
                setBounds(0, 0, side, side)
                draw(canvas)
            }
            return IconArt.pixelsOf(bitmap).also { bitmap.recycle() }
        }

        private fun toByte(value: Float): Byte = (value.coerceIn(0f, 1f) * 255f).roundToInt().toByte()

        fun fromTransparentLogo(icon: AdaptiveIconDrawable): ByteArray? {
            val front = icon.foreground ?: return null
            val back = icon.background ?: return null
            if (back is ColorDrawable && back.color ushr 24 == 0) return null
            val px = draw(front)
            val solid = BooleanArray(count) { inView[it] && px[it] ushr 24 > 128 }
            val share = solid.count { it }.toFloat() / viewCount
            // Full-bleed artwork or a legacy bitmap wrapped in a layer: not a logo.
            if (share < 0.02f || share > 0.6f) return null
            val out = ByteArray(count)
            val palette = Palette.of(px, solid)
            if (palette == null) {
                for (i in 0 until count) if (inView[i]) out[i] = (px[i] ushr 24).toByte()
                return out
            }
            val main = IconArt.luma(palette.dominant(px, solid))
            // Light details (eyes, highlights) are cut out; dark ones only when they cover much of
            // the logo, otherwise thin outlines would break it apart.
            var solidCount = 0
            var darkCount = 0
            for (i in 0 until count) if (solid[i]) {
                solidCount++
                if (main - IconArt.luma(px[i]) > 0.3f) darkCount++
            }
            val cutDark = darkCount > solidCount * 0.25f
            var kept = 0
            for (i in 0 until count) {
                if (!inView[i]) continue
                val delta = IconArt.luma(px[i]) - main
                val contrast = if (delta > 0f || cutDark) abs(delta) else 0f
                val alpha = (px[i] ushr 24) / 255f * (1f - ((contrast - 0.30f) / 0.12f).coerceIn(0f, 1f))
                if (alpha > 0.5f) kept++
                out[i] = toByte(alpha)
            }
            return if (kept > viewCount * 0.015f) out else null
        }

        fun fromFlattened(icon: AdaptiveIconDrawable): ByteArray {
            val px = draw(icon.background, icon.foreground)
            // Only the visible part counts: layers often run far past the mask (a light field
            // around a dark plate) and would read as the plate otherwise.
            val solid = BooleanArray(count) { inView[it] && px[it] ushr 24 > 128 }
            val solidCount = solid.count { it }
            if (solidCount >= count * 0.01f) {
                val box = IconArt.box(IntArray(count) { if (solid[it]) -1 else 0 }, side, 1)!!.rect
                val plate = solidCount >= box.width() * box.height() * 0.78f && minOf(box.width(), box.height()) >= side * 0.4f
                if (!plate) return ByteArray(count) { (px[it] ushr 24).toByte() }
                logoOnPlate(px, solid, solidCount)?.let { return it }
            }
            return byBrightness(px)
        }

        private fun logoOnPlate(px: IntArray, solid: BooleanArray, solidCount: Int): ByteArray? {
            val rim = rimOf(solid, (side / 32).coerceAtLeast(2))
            val palette = Palette.of(px, solid) ?: return null
            val rimVotes = IntArray(PALETTE)
            var rimCount = 0
            for (i in 0 until count) if (rim[i]) {
                rimVotes[palette.closest(px[i])]++
                rimCount++
            }
            if (rimCount == 0) return null
            val isPlate = BooleanArray(PALETTE) { rimVotes[it] >= rimCount * RIM_SHARE }
            if (isPlate.all { it } || isPlate.none { it }) return null
            val out = ByteArray(count)
            var kept = 0
            for (i in 0 until count) {
                if (!solid[i]) continue
                var toPlate = Float.MAX_VALUE
                var toLogo = Float.MAX_VALUE
                for (k in 0 until PALETTE) {
                    val d = palette.distance(px[i], k)
                    if (isPlate[k]) { if (d < toPlate) toPlate = d } else if (d < toLogo) toLogo = d
                }
                val alpha = ((toPlate / (toPlate + toLogo + 0.001f) - 0.38f) / 0.24f).coerceIn(0f, 1f)
                if (alpha > 0.5f) kept++
                out[i] = toByte(alpha)
            }
            val share = kept.toFloat() / solidCount
            return if (share in 0.05f..0.62f) out else null
        }

        /** Shape pixels that a square of radius [r] around them does not fit into: the rim. */
        private fun rimOf(shape: BooleanArray, r: Int): BooleanArray {
            val across = BooleanArray(count)
            for (y in 0 until side) {
                val row = y * side
                var run = 0
                val left = IntArray(side)
                for (x in 0 until side) {
                    run = if (shape[row + x]) run + 1 else 0
                    left[x] = run
                }
                run = 0
                for (x in side - 1 downTo 0) {
                    run = if (shape[row + x]) run + 1 else 0
                    across[row + x] = left[x] > r && run > r
                }
            }
            val core = BooleanArray(count)
            val up = IntArray(side)
            for (x in 0 until side) {
                var run = 0
                for (y in 0 until side) {
                    run = if (across[y * side + x]) run + 1 else 0
                    up[y] = run
                }
                run = 0
                for (y in side - 1 downTo 0) {
                    run = if (across[y * side + x]) run + 1 else 0
                    core[y * side + x] = up[y] > r && run > r
                }
            }
            return BooleanArray(count) { shape[it] && !core[it] }
        }

        private fun byBrightness(px: IntArray): ByteArray {
            // Brightness over black, the way the icon would look without transparency.
            val level = IntArray(count) { i ->
                val c = px[i]
                val a = c ushr 24
                (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) * a / (3 * 255)
            }
            var low = 255
            var high = 0
            for (v in level) {
                if (v < low) low = v
                if (v > high) high = v
            }
            val out = ByteArray(count) { level[it].toByte() }
            if (low >= high) return out
            // The rows above and below the visible icon tell whether its surroundings are light.
            val band = (side * (side - iconSize) / 2).coerceIn(0, count / 2)
            var edge = 0L
            for (i in 0 until band) edge += level[i] + level[count - 1 - i]
            val edgeLevel = if (band == 0) low.toFloat() else edge / (band * 2f)
            val flip = (edgeLevel - low) / (high - low) > 0.5f
            for (i in 0 until count) {
                val v = ((level[i] - low) * 255f / (high - low)).roundToInt()
                out[i] = (if (flip) 255 - v else v).toByte()
            }
            return out
        }
    }

    /** A few representative colours of a shape, found with k-means on every third pixel. */
    private class Palette private constructor(private val rgb: Array<FloatArray>) {
        fun distance(color: Int, k: Int): Float {
            val dr = ((color shr 16) and 0xFF) - rgb[k][0]
            val dg = ((color shr 8) and 0xFF) - rgb[k][1]
            val db = (color and 0xFF) - rgb[k][2]
            return sqrt(dr * dr + dg * dg + db * db)
        }

        fun closest(color: Int): Int {
            var best = 0
            for (k in 1 until rgb.size) if (distance(color, k) < distance(color, best)) best = k
            return best
        }

        /** Colour of the entry most pixels of [shape] are closest to. */
        fun dominant(px: IntArray, shape: BooleanArray): Int {
            val votes = IntArray(rgb.size)
            for (i in px.indices) if (shape[i]) votes[closest(px[i])]++
            val k = votes.indices.maxByOrNull { votes[it] }!!
            return Color.rgb(rgb[k][0].roundToInt(), rgb[k][1].roundToInt(), rgb[k][2].roundToInt())
        }

        companion object {
            fun of(px: IntArray, shape: BooleanArray): Palette? {
                val samples = ArrayList<Int>()
                for (i in px.indices step 3) if (shape[i]) samples.add(px[i])
                if (samples.size < PALETTE * 8) return null
                fun vec(c: Int) = floatArrayOf(((c shr 16) and 0xFF).toFloat(), ((c shr 8) and 0xFF).toFloat(), (c and 0xFF).toFloat())
                // Seeds: the middle sample, then each time the sample farthest from all seeds so far.
                val seeds = ArrayList<FloatArray>().apply { add(vec(samples[samples.size / 2])) }
                val nearest = FloatArray(samples.size) { Float.MAX_VALUE }
                while (seeds.size < PALETTE) {
                    val last = Palette(arrayOf(seeds.last()))
                    var far = 0
                    for (s in samples.indices) {
                        nearest[s] = minOf(nearest[s], last.distance(samples[s], 0))
                        if (nearest[s] > nearest[far]) far = s
                    }
                    seeds.add(vec(samples[far]))
                }
                val palette = Palette(seeds.toTypedArray())
                val sum = Array(PALETTE) { DoubleArray(4) }
                repeat(8) {
                    sum.forEach { it.fill(0.0) }
                    for (c in samples) {
                        val acc = sum[palette.closest(c)]
                        acc[0] += 1.0
                        acc[1] += ((c shr 16) and 0xFF).toDouble()
                        acc[2] += ((c shr 8) and 0xFF).toDouble()
                        acc[3] += (c and 0xFF).toDouble()
                    }
                    for (k in 0 until PALETTE) if (sum[k][0] > 0) {
                        // Whole channel values, as colours are, so the iteration settles the same way.
                        palette.rgb[k][0] = (sum[k][1] / sum[k][0]).toInt().toFloat()
                        palette.rgb[k][1] = (sum[k][2] / sum[k][0]).toInt().toFloat()
                        palette.rgb[k][2] = (sum[k][3] / sum[k][0]).toInt().toFloat()
                    }
                }
                return palette
            }
        }
    }
}
