package zrx.zeroxware.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.view.View
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zrx.zeroxware.core.pixels

/** The pictures of a maps notification redrawn for the island's black card. */
internal object RouteIcons {
    private const val LANE_PX = 64
    private const val ASSIST_PX = 64
    /** Side of the small copies that are only measured. */
    private const val SAMPLE_PX = 16
    /** A lamp of no clear colour: vivo's button grey. */
    private const val NO_LAMP = 0x33FFFFFF

    /** The maneuver arrow as large as [size] allows, white where it is a mask or drawn for a light card. */
    fun maneuver(icon: RouteIcon?, size: Int, inset: Float): Icon {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (icon == null) {
            drawArrow(canvas, size.toFloat())
            return Icon.createWithBitmap(out)
        }
        val raw = rasterize(icon.drawable, size)
        val src = opaqueBounds(raw) ?: Rect(0, 0, size, size)
        val inner = size * (1f - 2f * inset)
        val scale = min(inner / src.width(), inner / src.height())
        val width = src.width() * scale
        val height = src.height() * scale
        val left = (size - width) / 2f
        val top = (size - height) / 2f
        val paint = if (icon.tinted || isDarkGrey(raw)) whitePaint() else smoothPaint()
        canvas.drawBitmap(raw, src, RectF(left, top, left + width, top + height), paint)
        raw.recycle()
        return Icon.createWithBitmap(out)
    }

    /** The maneuver after next, for the card's corner. */
    fun assist(icon: RouteIcon): Icon {
        val drawn = rasterize(icon.drawable, ASSIST_PX, inset = 0.08f)
        if (!icon.tinted) return Icon.createWithBitmap(drawn.also(::lighten))
        val white = Bitmap.createBitmap(ASSIST_PX, ASSIST_PX, Bitmap.Config.ARGB_8888)
        Canvas(white).drawBitmap(drawn, 0f, 0f, whitePaint())
        drawn.recycle()
        return Icon.createWithBitmap(white)
    }

    /** One lane of the junction ahead. */
    fun lane(drawable: Drawable): Bitmap = rasterize(drawable, LANE_PX, inset = 0.04f).also(::lighten)

    /** The colour in the middle of the first of [candidates] that has one. */
    fun lampColor(vararg candidates: View): Int {
        for (view in candidates) {
            val sample = rasterize((view as? ImageView)?.drawable ?: view.background ?: continue, SAMPLE_PX)
            val color = sample.getPixel(SAMPLE_PX / 2, SAMPLE_PX / 2)
            sample.recycle()
            if (Color.alpha(color) > 120 && spread(color) > 40) return color or 0xFF000000.toInt()
        }
        return NO_LAMP
    }

    /** A hash of how [drawable] looks, coarse enough for the same icon to always get the same one. */
    fun fingerprint(drawable: Drawable): Int {
        val sample = rasterize(drawable, SAMPLE_PX)
        val hash = sample.pixels()!!.fold(1) { hash, color ->
            31 * hash + ((color ushr 28 and 0xF shl 12) or (color ushr 20 and 0xF shl 8) or (color ushr 12 and 0xF shl 4) or (color ushr 4 and 0xF))
        }
        sample.recycle()
        return hash
    }

    private fun smoothPaint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private fun whitePaint() = smoothPaint().apply { colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN) }

    /** An arrow of our own when the notification has none. */
    private fun drawArrow(canvas: Canvas, size: Float) {
        val middle = size / 2f
        val path = Path().apply {
            moveTo(middle, middle - size * 0.38f)
            lineTo(middle + size * 0.30f, middle + size * 0.34f)
            lineTo(middle, middle + size * 0.17f)
            lineTo(middle - size * 0.30f, middle + size * 0.34f)
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }

    /** [drawable] fitted into the middle of a square of [size] pixels, [inset] of it left free on each side. */
    private fun rasterize(drawable: Drawable, size: Int, inset: Float = 0f): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val inner = (size - 2 * (size * inset).roundToInt()).coerceAtLeast(1)
        var width = inner
        var height = inner
        if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
            val scale = min(inner.toFloat() / drawable.intrinsicWidth, inner.toFloat() / drawable.intrinsicHeight)
            width = (drawable.intrinsicWidth * scale).roundToInt().coerceAtLeast(1)
            height = (drawable.intrinsicHeight * scale).roundToInt().coerceAtLeast(1)
        }
        val left = (size - width) / 2
        val top = (size - height) / 2
        val saved = drawable.copyBounds()
        drawable.setBounds(left, top, left + width, top + height)
        drawable.draw(Canvas(out))
        drawable.bounds = saved
        return out
    }

    /** The visible part of [bitmap]: the margins inside a drawable must not shrink the arrow. */
    private fun opaqueBounds(bitmap: Bitmap): Rect? {
        val pixels = bitmap.pixels() ?: return null
        val bounds = Rect(bitmap.width, bitmap.height, 0, 0)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (pixels[y * bitmap.width + x] ushr 24 <= 20) continue
            bounds.left = min(bounds.left, x)
            bounds.top = min(bounds.top, y)
            bounds.right = max(bounds.right, x + 1)
            bounds.bottom = max(bounds.bottom, y + 1)
        }
        return bounds.takeIf { it.right > it.left && it.bottom > it.top }
    }

    /** Inverts [bitmap] if it was drawn in dark grey for a light card. */
    private fun lighten(bitmap: Bitmap) {
        if (!isDarkGrey(bitmap)) return
        val pixels = bitmap.pixels() ?: return
        for (i in pixels.indices) if (pixels[i] ushr 24 != 0) pixels[i] = pixels[i] xor 0xFFFFFF
        bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }

    /** Whether what is drawn in [bitmap] is dark and has next to no colour. */
    private fun isDarkGrey(bitmap: Bitmap): Boolean {
        var drawn = 0
        var coloured = 0
        var lumaSum = 0L
        var lumaMax = 0
        for (color in bitmap.pixels() ?: return false) {
            if (color ushr 24 < 80) continue
            drawn++
            if (spread(color) > 36) coloured++
            val luma = (Color.red(color) * 77 + Color.green(color) * 150 + Color.blue(color) * 29) shr 8
            lumaSum += luma
            lumaMax = max(lumaMax, luma)
        }
        return drawn >= 12 && coloured <= drawn * 0.15f && lumaSum < drawn * 120L && lumaMax < 170
    }

    /** How far apart the channels of [color] are: 0 for a grey. */
    private fun spread(color: Int): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return max(r, max(g, b)) - min(r, min(g, b))
    }
}
