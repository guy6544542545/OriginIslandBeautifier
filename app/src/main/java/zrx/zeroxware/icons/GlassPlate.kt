package zrx.zeroxware.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.glass.GlassIconMaterial

/** How the plate of a glass icon is tinted. */
internal enum class PlateTint {
    /** Close to the glass at rest, so the icon matches vivo's glass widgets and folders. */
    GLASS,
    /** Black, for icons of a dimmed dock: it reads darker on the dock's own glass. */
    DOCK,
    /**
     * Barely there, for an icon that wears vivo's folder glass under its picture
     * ([GlassIconMaterial.folderGlassUnder]): a tint over that glass makes it darker than the folders.
     */
    MARK
}

/** The plate of an icon: its silhouette ([mask]) on a picture of the icon's size, and where it stands there. */
internal class GlassPlate private constructor(private val mask: Bitmap, val bounds: Rect) {
    /** The side of the square a glyph's layer shows its middle 72 of 108 dp over: a spanning icon's shorter side. */
    val side: Int
        get() = if (mask.width == mask.height) max(bounds.width(), bounds.height()) else min(bounds.width(), bounds.height())

    /** The plate in one solid [color]. */
    fun fill(canvas: Canvas, color: Int) = canvas.drawBitmap(mask, 0f, 0f, solid(color))

    /**
     * Only a smoky tint of the silhouette, no rim. At rest vivo's live glass ([GlassIconMaterial])
     * sits under it and draws the frost and the edge light; the tint is what stays glass-like where
     * that glass cannot follow (folder previews).
     */
    fun tint(canvas: Canvas, dark: Boolean, tint: PlateTint) = when (tint) {
        PlateTint.MARK -> mark(canvas)
        PlateTint.DOCK -> fill(canvas, grey(tintAlpha(dark), 0))
        PlateTint.GLASS -> fill(canvas, grey(tintAlpha(dark), if (dark) NIGHT_GREY else DAY_GREY))
    }

    /**
     * Marks the plate for [GlassIconMaterial], which reads its coverage from the picture: barely
     * inside, a little more along the edge, which the drag snapshot's search needs above the
     * snapshot's faint drop shadow.
     */
    private fun mark(canvas: Canvas) {
        fill(canvas, grey(MARK_ALPHA, MARK_GREY))
        if (bounds.width() <= 4 * MARK_EDGE || bounds.height() <= 4 * MARK_EDGE) return
        val layer = canvas.saveLayer(null, null)
        fill(canvas, grey(MARK_EDGE_ALPHA, MARK_EDGE_GREY))
        // The plate's own silhouette, scaled in by the edge's width, cuts out the inside.
        canvas.scale(
            (bounds.width() - 2 * MARK_EDGE) / bounds.width(), (bounds.height() - 2 * MARK_EDGE) / bounds.height(),
            bounds.exactCenterX(), bounds.exactCenterY()
        )
        canvas.drawBitmap(mask, 0f, 0f, composing(PorterDuff.Mode.DST_OUT))
        canvas.restoreToCount(layer)
    }

    /** What [draw] draws, kept inside the plate. */
    inline fun clip(canvas: Canvas, draw: () -> Unit) {
        val layer = canvas.saveLayer(null, null)
        draw()
        keepInside(canvas)
        canvas.restoreToCount(layer)
    }

    fun keepInside(canvas: Canvas) = canvas.drawBitmap(mask, 0f, 0f, composing(PorterDuff.Mode.DST_IN))

    /** Tells [GlassIconMaterial] where the plate stands in [icon]. */
    fun register(icon: Bitmap) = GlassIconMaterial.register(icon, bounds.left, bounds.top, bounds.right, bounds.bottom)

    companion object {
        /** Share of an icon's side a plate takes at least, and of its own box it fills: less is a bare logo. */
        private const val MIN_SIDE = 0.5f
        private const val MIN_FILL = 0.72f
        /** The greys of [PlateTint.GLASS]. */
        private const val NIGHT_GREY = 58
        private const val DAY_GREY = 214
        /** Alpha of [mark] inside the plate, and its grey, near the glass's own. */
        private const val MARK_ALPHA = 8
        private const val MARK_GREY = 170
        /** Alpha of the edge over the inside, which brings it to about 28, and its grey, near vivo's edge light. */
        private const val MARK_EDGE_ALPHA = 21
        private const val MARK_EDGE_GREY = 200
        private const val MARK_EDGE = 2f

        /** Alpha of the plate tint; [GlassIconMaterial] reads plate coverage against it. */
        fun tintAlpha(dark: Boolean): Int = if (dark) 46 else 30

        /**
         * The plate of the launcher's own [icon] at [width] x [height], without its soft shadow.
         * Null when the icon is a bare logo rather than a plate: its outline is no icon shape.
         */
        fun of(icon: Bitmap, width: Int = icon.width, height: Int = icon.height): GlassPlate? {
            val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                // A hard edge at half coverage: vivo's soft shadow (alpha up to ~120) stays out of it.
                colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 8f, -960f
                )))
            }
            Canvas(mask).drawBitmap(icon, Rect(0, 0, icon.width, icon.height), Rect(0, 0, width, height), paint)
            val solid = IconArt.box(IconArt.pixelsOf(mask), width, 128) ?: return null
            val box = solid.rect
            if (box.width() - 1 < width * MIN_SIDE || box.height() - 1 < height * MIN_SIDE) return null
            if (solid.count < box.width() * box.height() * MIN_FILL) return null
            return GlassPlate(mask, box)
        }

        /** The framework's icon [shape] (100 x 100) as a plate, for icons whose launcher bitmap has no usable outline. */
        fun of(shape: Path, size: Int): GlassPlate {
            val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val path = Path(shape).apply { transform(Matrix().apply { setScale(size / 100f, size / 100f) }) }
            Canvas(mask).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
            return GlassPlate(mask, Rect(0, 0, size, size))
        }

        /** Where vivo's plate stands in its icon bitmap; null for a bare logo. */
        fun boundsIn(icon: Bitmap): Rect? = of(icon)?.let { plate ->
            plate.mask.recycle()
            plate.bounds
        }

        private fun grey(alpha: Int, level: Int) = Color.argb(alpha, level, level, level)

        // A colour filter, not a gradient shader: composited with SRC_IN, a shader comes out black in the launcher.
        private fun solid(color: Int) = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }

        private fun composing(mode: PorterDuff.Mode) = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(mode) }
    }
}
