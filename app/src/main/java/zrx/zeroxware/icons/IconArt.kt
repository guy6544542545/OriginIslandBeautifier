package zrx.zeroxware.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/** Small pixel tools shared by the icon renderers, the icon pack reader and the converters. */
internal object IconArt {
    /** Relative luminance (Rec. 709 weights) of an sRGB colour, 0..1. */
    fun luma(color: Int): Float =
        (0.2126f * ((color shr 16) and 0xFF) + 0.7152f * ((color shr 8) and 0xFF) + 0.0722f * (color and 0xFF)) / 255f

    /** Linear mix from [from] (t = 0) to [to] (t = 1), opaque result. */
    fun mix(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * k).roundToInt()
        }
        return Color.rgb(channel(16), channel(8), channel(0))
    }

    /** Settings store picked colours with or without alpha; a zero alpha means opaque. */
    fun opaque(color: Int): Int = if (color ushr 24 == 0) color or (0xFF shl 24) else color

    /** [drawable] drawn into a fresh ARGB bitmap of [width] x [height]. */
    fun rasterize(drawable: Drawable, width: Int, height: Int = width): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    fun pixelsOf(bitmap: Bitmap): IntArray =
        IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }

    /** Bounding box of the pixels with alpha of at least [minAlpha], with their count; null when none. */
    class Box(val rect: Rect, val count: Int)

    fun box(pixels: IntArray, width: Int, minAlpha: Int): Box? {
        val height = pixels.size / width
        var x0 = Int.MAX_VALUE
        var y0 = Int.MAX_VALUE
        var x1 = Int.MIN_VALUE
        var y1 = Int.MIN_VALUE
        var count = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (pixels[row + x] ushr 24 < minAlpha) continue
                count++
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
            }
        }
        return if (count == 0) null else Box(Rect(x0, y0, x1 + 1, y1 + 1), count)
    }

    /**
     * Mean colour of the clearly opaque pixels of [drawable], sampled on every other pixel of a
     * 96 px rendering. Null when nothing is opaque enough.
     */
    fun averageColor(drawable: Drawable): Int? {
        val bitmap = rasterize(drawable, 96)
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (y in 0 until 96 step 2) for (x in 0 until 96 step 2) {
            val c = bitmap.getPixel(x, y)
            if (c ushr 24 <= 80) continue
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
            n++
        }
        bitmap.recycle()
        return if (n == 0) null else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /**
     * A legacy (non-adaptive) icon with its square or rounded backdrop cut away, so only the logo
     * is left. The backdrop is the colour most common along the outline of the opaque area; it is
     * flood-filled inwards from that outline. When the fill takes too little or nearly everything,
     * the icon had no separable backdrop and is returned as it was drawn.
     */
    fun liftBackdrop(context: Context, drawable: Drawable): Drawable {
        if (drawable is AdaptiveIconDrawable) return drawable
        val side = 256
        val bitmap = rasterize(drawable, side)
        val pixels = pixelsOf(bitmap)
        val keep = { BitmapDrawable(context.resources, bitmap) }
        val area = box(pixels, side, BACKDROP_ALPHA + 1)?.rect ?: return keep()
        val rim = rimOf(area, side).filter { pixels[it] ushr 24 > BACKDROP_ALPHA }
        if (rim.size < 80) return keep()
        val buckets = HashMap<Int, Int>()
        for (i in rim) buckets.merge(bucket(pixels[i]), 1, Int::plus)
        val (topBucket, hits) = buckets.maxByOrNull { it.value }?.toPair() ?: return keep()
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (i in rim) if (bucket(pixels[i]) == topBucket) {
            r += (pixels[i] shr 16) and 0xFF
            g += (pixels[i] shr 8) and 0xFF
            b += pixels[i] and 0xFF
            n++
        }
        val backdrop = Color.rgb(r / n, g / n, b / n)
        val light = luma(backdrop) * 255f > 185f
        if (hits < rim.size * (if (light) 0.28f else 0.46f)) return keep()
        val reach = if (light) 104 else 58
        val reachSquared = reach * reach
        fun isBackdrop(c: Int): Boolean {
            if (c ushr 24 <= BACKDROP_ALPHA) return false
            val dr = ((c shr 16) and 0xFF) - Color.red(backdrop)
            val dg = ((c shr 8) and 0xFF) - Color.green(backdrop)
            val db = (c and 0xFF) - Color.blue(backdrop)
            return dr * dr + dg * dg + db * db <= reachSquared
        }
        val cleared = pixels.copyOf()
        val taken = BooleanArray(pixels.size)
        val stack = IntArray(pixels.size)
        var depth = 0
        fun take(i: Int) {
            if (taken[i] || !isBackdrop(pixels[i])) return
            taken[i] = true
            stack[depth++] = i
        }
        rimOf(area, side).forEach(::take)
        var removed = 0
        while (depth > 0) {
            val i = stack[--depth]
            cleared[i] = cleared[i] and 0x00FFFFFF
            removed++
            val x = i % side
            val y = i / side
            if (x > area.left) take(i - 1)
            if (x < area.right - 1) take(i + 1)
            if (y > area.top) take(i - side)
            if (y < area.bottom - 1) take(i + side)
        }
        val solid = pixels.count { it ushr 24 > BACKDROP_ALPHA }
        if (removed < solid * 0.28f || removed > solid * 0.94f) return keep()
        bitmap.setPixels(cleared, 0, side, 0, 0, side, side)
        return keep()
    }

    private const val BACKDROP_ALPHA = 48

    /** 12-bit colour bucket: the top four bits of each channel. */
    private fun bucket(c: Int): Int = ((c shr 12) and 0xF00) or ((c shr 8) and 0xF0) or ((c shr 4) and 0xF)

    /** Pixel indices on the outline of [rect], each once. */
    private fun rimOf(rect: Rect, width: Int): List<Int> {
        val out = LinkedHashSet<Int>()
        for (x in rect.left until rect.right) {
            out.add(rect.top * width + x)
            out.add((rect.bottom - 1) * width + x)
        }
        for (y in rect.top until rect.bottom) {
            out.add(y * width + rect.left)
            out.add(y * width + rect.right - 1)
        }
        return out.toList()
    }
}
