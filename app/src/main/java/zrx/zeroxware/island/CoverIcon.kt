package zrx.zeroxware.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import kotlin.math.abs
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.byDay
import zrx.zeroxware.icons.IconArt

/** App icons in the shape of the island's track covers. */
internal object CoverIcon {
    private const val SIDE_DP = 48f
    /** Corner radius as a share of the side: vivo's island icons and covers. */
    private const val CORNER = 0.25f
    /** How far, per channel, a pixel may stray from a plain frame and still count as frame. */
    private const val FRAME_TOLERANCE = 40

    /** [pkg]'s launcher icon as a bitmap the island can show. */
    fun of(context: Context, pkg: String): Icon? = HookDiagnostics.attempt(IslandCards.TAG, "icon of $pkg") {
        val size = (context.resources.displayMetrics.density * SIDE_DP).toInt().coerceAtLeast(1)
        Icon.createWithBitmap(cover(lightIcon(context, pkg) ?: context.packageManager.getApplicationIcon(pkg), size))
    }

    /**
     * [pkg]'s icon from its day resources. SystemUI runs in night mode, where Google's adaptive
     * icons bring a black plate: on the black island only the glyph inside would show.
     */
    private fun lightIcon(context: Context, pkg: String): Drawable? = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(pkg, 0)
        val day = context.resources.configuration.byDay()
        val density = context.resources.displayMetrics.densityDpi
        pm.getResourcesForApplication(info, day).getDrawableForDensity(info.icon, density, null)
    }.getOrNull()

    /**
     * [icon] filling a square with rounded corners like a track cover on the island: adaptive
     * icons edge to edge from their layers, others with their transparent margin cut away.
     */
    private fun cover(icon: Drawable, size: Int): Bitmap {
        val square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        if (icon is AdaptiveIconDrawable) {
            // Layers are 108 units with the 72 in the middle visible: a quarter of the side spills over each edge.
            val bleed = size / 4
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-bleed, -bleed, size + bleed, size + bleed)
                layer.draw(canvas)
            }
        } else {
            val drawn = IconArt.rasterize(icon, size)
            val inside = IconArt.box(IconArt.pixelsOf(drawn), size, 40)?.rect ?: Rect(0, 0, size, size)
            canvas.drawBitmap(drawn, inside, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
            drawn.recycle()
        }
        dropPlainFrame(square)
        // The square painted through a rounded rectangle: only its inside lands, the corners stay clear.
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val corner = size * CORNER
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), corner, corner, paint)
        square.recycle()
        return out
    }

    /**
     * vivo themes can put an app's own icon, plate and all, on a plain plate of their own (black in
     * the dark): on the island that frame vanishes and the sharp inner plate is what shows. When a
     * plain frame surrounds a roughly square picture, the picture is stretched over [square].
     */
    private fun dropPlainFrame(square: Bitmap) {
        val size = square.width
        val px = IconArt.pixelsOf(square)
        val frame = px[size / 40 * size + size / 40]
        if (frame ushr 24 < 200) return
        fun differs(c: Int) = (0..24 step 8).any { abs((c ushr it and 0xFF) - (frame ushr it and 0xFF)) > FRAME_TOLERANCE }
        var x0 = size
        var y0 = size
        var x1 = -1
        var y1 = -1
        for (y in 0 until size) for (x in 0 until size) if (differs(px[y * size + x])) {
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        if (x1 < 0) return
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        // No frame to speak of, or a wide or tall picture that stretching would distort.
        if (maxOf(w, h) > size * 0.94f || minOf(w, h) < maxOf(w, h) * 0.85f) return
        val inner = Bitmap.createBitmap(square, x0, y0, w, h)
        Canvas(square).apply {
            drawColor(0, PorterDuff.Mode.CLEAR)
            drawBitmap(inner, null, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        inner.recycle()
    }
}
