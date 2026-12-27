package zrx.zeroxware.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.exp
import kotlin.math.max
import zrx.zeroxware.core.isNight
import zrx.zeroxware.core.pixels
import zrx.zeroxware.icons.GlassPlate
import zrx.zeroxware.icons.PlateTint

/** The plate of a glass icon, as fractions of its picture's width and height. */
internal class IconPlate(private val left: Float, private val top: Float, private val right: Float, private val bottom: Float) {
    /** The plate in a picture drawn [width] x [height]. */
    fun within(width: Int, height: Int) = RectF(left * width, top * height, right * width, bottom * height)

    companion object {
        private const val VISIBLE = 6

        private val measured = Collections.synchronizedMap(WeakHashMap<Bitmap, IconPlate>())

        /**
         * The plate measured in the picture that is drawn: vivo normalizes a bound icon (it crops
         * transparent margins and scales the content up to its icon size), so the plate fills more
         * of it than of the bitmap handed over. Pixels under [minAlpha] do not count.
         */
        fun of(picture: Bitmap, minAlpha: Int = VISIBLE): IconPlate? {
            if (picture.isRecycled) return null
            if (minAlpha == VISIBLE) measured[picture]?.let { return it }
            return measure(picture, minAlpha)?.also { if (minAlpha == VISIBLE) measured[picture] = it }
        }

        private fun measure(picture: Bitmap, minAlpha: Int): IconPlate? {
            val pixels = picture.pixels() ?: return null
            val w = picture.width
            val h = picture.height
            var left = w
            var top = h
            var right = -1
            var bottom = -1
            for (y in 0 until h) for (x in 0 until w) {
                if (pixels[y * w + x] ushr 24 < minAlpha) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
            if (right <= left || bottom <= top) return null
            return IconPlate(left / w.toFloat(), top / h.toFloat(), (right + 1) / w.toFloat(), (bottom + 1) / h.toFloat())
        }
    }
}

/**
 * How a picture marks its plate: with the tint's [alpha], or with the faint mark of an icon under
 * vivo's folder glass ([PlateTint.MARK]). Below [edge] a pixel is anti-aliasing or shadow.
 */
internal class PlateMark private constructor(private val alpha: Int) {
    private val edge = if (alpha > 2 * EDGE_ALPHA) EDGE_ALPHA else max(alpha / 4, 1)

    /** How much of [pixel] the plate covers, 0..1. */
    fun coverage(pixel: Int): Float {
        val a = pixel ushr 24
        return if (a <= edge) 0f else ((a - edge) / (alpha - edge).toFloat()).coerceAtMost(1f)
    }

    /**
     * The glass's edge light per pixel of the plate in [pixels]: strongest on its top and bottom
     * edges, fading inwards. The distance is counted along the column, so the light thins out where
     * the corners turn into the sides and is absent along them.
     */
    fun rim(pixels: IntArray, w: Int, h: Int): FloatArray {
        val light = FloatArray(w * h)
        fun onPlate(x: Int, y: Int) = pixels[y * w + x] ushr 24 > edge
        val height = (0 until w).maxOf { x -> longestRun(h) { onPlate(x, it) } }
        if (height == 0) return light
        val fade = RIM_FADE * height
        for (x in 0 until w) {
            fun sweep(rows: IntProgression) {
                var depth = -1
                for (y in rows) {
                    if (!onPlate(x, y)) {
                        depth = -1
                        continue
                    }
                    depth++
                    light[y * w + x] = max(light[y * w + x], RIM_ALPHA * exp(-depth / fade))
                }
            }
            sweep(0 until h)
            sweep(h - 1 downTo 0)
        }
        return light
    }

    private inline fun longestRun(count: Int, inside: (Int) -> Boolean): Int {
        var longest = 0
        var run = 0
        for (i in 0 until count) {
            run = if (inside(i)) run + 1 else 0
            if (run > longest) longest = run
        }
        return longest
    }

    companion object {
        private const val EDGE_ALPHA = 8
        /** Above the tints (30 and 46) and below the glyph. */
        private const val MOST_ALPHA = 63
        /** Edge light on the outermost plate pixel. */
        private const val RIM_ALPHA = 0.46f
        /** Distance, as a share of the plate height, over which the edge light falls to 1/e. */
        private const val RIM_FADE = 0.013f

        /**
         * The mark in [pixels]: the most common alpha between anti-aliasing and the glyph, which is
         * the plate's bare inside; the theme's tint where there is none.
         */
        fun of(pixels: IntArray, context: Context): PlateMark {
            val counts = IntArray(MOST_ALPHA + 1)
            for (p in pixels) {
                val a = p ushr 24
                if (a in 3..MOST_ALPHA) counts[a]++
            }
            val best = counts.indices.maxBy { counts[it] }
            return PlateMark(if (counts[best] > 0) best else GlassPlate.tintAlpha(context.resources.configuration.isNight))
        }
    }
}
