package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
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
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zrx.zeroxware.core.HookDiagnostics

/**
 * OxygenOS 16's Flux icons (the launcher's icon panel: style Flux, colour "Match wallpaper
 * colour", shape and icon size), as OnePlus System Launcher 16.6 draws them (`com.oplus.uxicon`),
 * in the colours of [FluxPalette] and the shapes of [FluxOutline]:
 *
 * - Apps OnePlus drew itself (its firmware's `uxicons`, [FluxArt]): that art in the glyph colour
 *   on the plate. vivo's own apps take the art of their OnePlus counterparts.
 * - Apps with a monochrome layer: the layer in the glyph colour on the plate; the visible icon
 *   shows the middle 3/4 of the 108dp layer (`InsetDrawable(mono, -extraInset)` on a plate of the
 *   icon's size). vivo's apps without OnePlus art take ZeroXWare's stand-in glyphs.
 * - Apps without one: the icon itself, filled into the shape, turned into the glyph colour by its
 *   darkness, over the plate.
 */
internal object FluxIcons {
    const val SETTING = "zeroxware_flux_icons"
    const val SETTING_COLOR = "zeroxware_flux_color"
    const val SETTING_SHAPE = "zeroxware_flux_shape"
    const val SETTING_RADIUS = "zeroxware_flux_radius"
    const val SETTING_SIZE = "zeroxware_flux_size"

    /** OnePlus's icon sizes; its default stands for the size of vivo's plate. */
    val SIZES = 40..60
    const val SIZE_DEFAULT = 56
    /** Bigger, the shape is long past the edges of the icon's bitmap. */
    val SIZES_TYPED = 10..200

    /** A foreground whose inks spread this much is drawn in tones ([drawInked]), a flatter one from its monochrome layer. */
    private const val TONAL_SPREAD = 0.15f
    /** A foreground covering this much of the shape is a picture with its own background, not a logo. */
    private const val FULL_COVER = 0.85f
    /** Share of the 108dp monochrome layer the icon shows: `InsetDrawable(mono, -1/6)` on the plate. */
    private const val LAYER_SHOWN = 0.75f
    /** A square plate wider than this (dp) is a 2×2 icon and takes OnePlus's `_2x2` art. */
    private const val BIG_PLATE_DP = 100f
    /** The rounded corners of icons over two cells (`MorphIconUtils.SPAN_*_MASK_PATH`: 32 of 108). */
    private const val SPAN_RADIUS = 32f / 108f
    /** How far across its longer side a glass icon's Flux glyph reaches of the themed glyph's square. */
    private const val GLASS_SHARE = 0.56f
    /** A glyph's pixels this opaque count to its size; fainter ones are a tone at its edge. */
    private const val GLYPH_ALPHA = 48
    /** vivo draws the hands of its clock and the date of its calendar over their icons: OnePlus's art has its own. */
    val LIVE_ICONS = setOf("com.android.BBKClock", "com.bbk.calendar")

    /** The options a Flux icon depends on, read from the settings in [of]. */
    class Look(val color: Int, val shape: String, val radius: Int, val size: Int) {
        companion object {
            fun of(options: Map<String, String?>) = Look(
                options[SETTING_COLOR]?.toIntOrNull()?.coerceIn(0, FluxPalette.COUNT - 1) ?: 0,
                options[SETTING_SHAPE]?.takeIf { it.isNotEmpty() } ?: FluxOutline.DEFAULT,
                options[SETTING_RADIUS]?.toFloatOrNull()?.toInt()?.coerceIn(FluxOutline.RADII_TYPED) ?: FluxOutline.RADIUS_DEFAULT,
                options[SETTING_SIZE]?.toFloatOrNull()?.toInt()?.coerceIn(SIZES_TYPED) ?: SIZE_DEFAULT,
            )
        }
    }

    /** The glyph of a glass icon other than the themed one. */
    enum class GlassStyle {
        /** OnePlus's Flux glyph in flat tones of white, every one the same size ([glassGlyph]). */
        FLUX,
        /** As iOS 26's clear icons wear their logos ([ClearGlyphs]): the app's whole icon in tones of white. */
        IOS;

        companion object {
            /** The style of [ThemedIcons.SETTING_GLASS_GLYPH]'s [value]; null for the themed glyph. */
            fun of(value: Int): GlassStyle? = when (value) {
                1 -> FLUX
                2 -> IOS
                else -> null
            }
        }
    }

    /**
     * The Flux icon over vivo's [original] bitmap, at its size: the shape stands where vivo's
     * plate stands, [look]'s size to vivo's as OnePlus's size to its default.
     */
    fun render(context: Context, original: Bitmap, component: ComponentName, look: Look): Bitmap? = HookDiagnostics.attempt("FluxIcons", "render ${component.flattenToShortString()}") {
        val width = original.width
        val height = original.height
        if (width <= 0 || height <= 0) return null
        val plate = GlassPlate.boundsIn(original) ?: Rect(0, 0, width, height).apply { inset((width * 0.08f).toInt(), (height * 0.08f).toInt()) }
        val (plateColor, glyphColor) = FluxPalette.colors(context, look.color, ThemedIconColors.isDark(context))
        val box = shapeBox(plate, look.size / SIZE_DEFAULT.toFloat())
        val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawPath(outline(plate, box, look), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val layer = canvas.saveLayer(null, null)
        canvas.drawColor(plateColor)
        drawGlyph(context, canvas, component, original, plate, span(context, plate), box, glyphColor, true)
        canvas.drawBitmap(mask, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        canvas.restoreToCount(layer)
        mask.recycle()
        result
    }

    /** The box of the shape on vivo's [plate], [grow] times its size: a square plate's longer side both ways, else the plate itself. */
    private fun shapeBox(plate: Rect, grow: Float): RectF {
        val longer = max(plate.width(), plate.height())
        val halfW = (if (isSquare(plate)) longer else plate.width()) * grow / 2f
        val halfH = (if (isSquare(plate)) longer else plate.height()) * grow / 2f
        val x = plate.exactCenterX()
        val y = plate.exactCenterY()
        return RectF(x - halfW, y - halfH, x + halfW, y + halfH)
    }

    /** [look]'s shape over [box] on a square [plate]; a wide or tall one keeps a rounded rectangle. */
    private fun outline(plate: Rect, box: RectF, look: Look): Path = if (isSquare(plate)) {
        FluxOutline.path(look.shape, look.radius).apply {
            transform(Matrix().apply {
                setScale(box.width() / FluxOutline.SIDE, box.height() / FluxOutline.SIDE)
                postTranslate(box.left, box.top)
            })
        }
    } else {
        val radius = min(box.width(), box.height()) * SPAN_RADIUS
        Path().apply { addRoundRect(box, radius, radius, Path.Direction.CW) }
    }

    /** A square plate, give or take 4 %: a 1×1 icon's, or a 2×2 one's whose bitmap also holds room beside it. */
    private fun isSquare(plate: Rect) = isSquare(plate.width().toFloat(), plate.height().toFloat())
    private fun isSquare(width: Float, height: Float) = abs(width - height) * 25 <= max(width, height)

    /** Which of OnePlus's art suits vivo's [plate]: a wide or a tall one, a 2×2 one, or a 1×1 one. */
    private fun span(context: Context, plate: Rect): FluxArt.Span = when {
        !isSquare(plate) -> if (plate.width() > plate.height()) FluxArt.Span.WIDE else FluxArt.Span.TALL
        plate.width() / context.resources.displayMetrics.density > BIG_PLATE_DP -> FluxArt.Span.BIG
        else -> FluxArt.Span.ONE
    }

    /**
     * The Flux glyph ([drawGlyph]) of a glass icon, in [color] on a picture of [original]'s size:
     * OnePlus's 1×1 art whatever the plate (its 2×2 and wide art fill their plates as pictures),
     * and every glyph the same size, which the art, monochrome layers and logos in tones are not,
     * each with margins of its own: drawn once in the themed glyph's [square], measured, and drawn
     * again with its visible part [GLASS_SHARE] of the square across and centred. Null for vivo's
     * live icons ([LIVE_ICONS]) and for an app with no glyph but a picture (a block of white once
     * recoloured): the themed glyph makes better ones up.
     */
    fun glassGlyph(context: Context, component: ComponentName, original: Bitmap, plate: Rect, square: RectF, color: Int): Bitmap? {
        if (component.packageName in LIVE_ICONS) return null
        val picture = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        fun draw(box: RectF) = drawGlyph(context, Canvas(picture), component, original, plate, FluxArt.Span.ONE, box, color, false)
        if (!draw(square)) {
            picture.recycle()
            return null
        }
        val seen = IconArt.box(IconArt.pixelsOf(picture), picture.width, GLYPH_ALPHA)?.rect ?: return picture
        // Everything a glyph draws grows with its box: the art, the layers, the picture in tones.
        val side = square.width()
        val k = side * GLASS_SHARE / max(seen.width(), seen.height())
        val left = square.centerX() - k * (seen.exactCenterX() - square.left)
        val top = square.centerY() - k * (seen.exactCenterY() - square.top)
        picture.eraseColor(Color.TRANSPARENT)
        draw(RectF(left, top, left + k * side, top + k * side))
        return picture
    }

    /**
     * The glyph of a Flux icon, in [color] over [box] (the shape's box, the 72 dp an icon shows of
     * its 108 dp layers). OnePlus's own art from its firmware first ([FluxArt], [span]): its apps
     * and the third-party ones it drew (Chrome, Play, Maps), many-coloured logos in a few tones of
     * the glyph colour. Without it: a foreground of several colours or a gradient in tones of its
     * ink, the monochrome layer, a one-colour foreground's silhouette, or else the picture
     * recoloured (its adaptive layers, else [plate] of vivo's [original]). Without [pictures]
     * neither that nor OnePlus's art that is a picture over the whole icon ([FluxArt.edgeToEdge]):
     * false then, when nothing is left to draw.
     */
    private fun drawGlyph(
        context: Context, canvas: Canvas, component: ComponentName, original: Bitmap, plate: Rect,
        span: FluxArt.Span, box: RectF, color: Int, pictures: Boolean
    ): Boolean {
        val key = SystemGlyphs.keyOf(component)
        FluxArt.of(context, key, component.packageName, span)?.takeIf { pictures || !FluxArt.edgeToEdge(it) }?.let { art ->
            drawArt(canvas, art, box, color)
            return true
        }
        val twin = SystemGlyphs.googleTwin(context, key)
        val standIn = if (twin == null) SystemGlyphs.glyph(context, key) else null
        val layers = (twin ?: AppIcons.of(context, component)) as? AdaptiveIconDrawable
        val monochrome = standIn ?: layers?.monochrome
        val foreground = if (standIn == null) layers?.foreground else null
        val ink = foreground?.let(::inkOf)
        when {
            ink != null && ink.high - ink.low >= TONAL_SPREAD ->
                drawInked(canvas, color, ink.high) { foreground.drawOver(it, fullBleed(box)) }
            monochrome != null -> drawFlat(canvas, monochrome, box, color)
            // One colour on its own (a white logo on the app's colour): its silhouette, as a monochrome layer.
            ink != null && ink.cover < FULL_COVER -> drawFlat(canvas, foreground, box, color)
            !pictures -> return false
            // Darkness in light and dark mode alike, as OnePlus's art has it. Its launcher takes the
            // lightness in dark mode, which makes a white icon a plate of the glyph colour among dark ones.
            else -> drawInked(canvas, color, 1f) {
                if (layers?.background != null || layers?.foreground != null) {
                    layers.background?.drawOver(it, fullBleed(box))
                    layers.foreground?.drawOver(it, fullBleed(box))
                } else it.drawBitmap(original, plate, box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
        }
        return true
    }

    /**
     * OnePlus's firmware [art] in [color], its opacities kept as tones, as
     * `UxMorphAdaptiveIconDrawable.computeForegroundLayerScaleCenterInside` lays a monochrome
     * picture: over the whole [box], or, square art on a tall or wide icon, across its short side.
     */
    private fun drawArt(canvas: Canvas, art: Bitmap, box: RectF, color: Int) {
        val squareArt = abs(art.width.toFloat() / art.height - 1f) < 0.1f
        val fillX = box.width() / art.width
        val fillY = box.height() / art.height
        val scale = when {
            !squareArt || isSquare(box.width(), box.height()) -> max(fillX, fillY)
            box.width() < box.height() -> fillX
            else -> fillY
        }
        val halfW = art.width * scale / 2f
        val halfH = art.height * scale / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(art, null, RectF(box.centerX() - halfW, box.centerY() - halfH, box.centerX() + halfW, box.centerY() + halfH), paint)
    }

    /** The silhouette of a [layer] of an icon in [color]. */
    private fun drawFlat(canvas: Canvas, layer: Drawable, box: RectF, color: Int) {
        val glyph = layer.mutate()
        glyph.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        val half = min(box.width(), box.height()) / LAYER_SHOWN / 2f
        glyph.drawOver(canvas, Rect(
            (box.centerX() - half).roundToInt(), (box.centerY() - half).roundToInt(),
            (box.centerX() + half).roundToInt(), (box.centerY() + half).roundToInt()
        ))
    }

    /**
     * What [draw] draws, in tones of [color], as OnePlus's art draws many-coloured logos: every
     * pixel that colour with its ink (its darkness) as opacity, stretched so that the ink [full] is
     * all of it; white is paper, the plate shows through. Kept to the picture's own coverage.
     */
    private fun drawInked(canvas: Canvas, color: Int, full: Float, draw: (Canvas) -> Unit) {
        val picture = Bitmap.createBitmap(canvas.width, canvas.height, Bitmap.Config.ARGB_8888)
        draw(Canvas(picture))
        // opacity = (1 - lum) / full, lum = (.299 R + .587 G + .114 B) / 255.
        val k = 1f / max(full, 0.05f)
        val inked = ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, Color.red(color).toFloat(),
            0f, 0f, 0f, 0f, Color.green(color).toFloat(),
            0f, 0f, 0f, 0f, Color.blue(color).toFloat(),
            -k * 0.299f, -k * 0.587f, -k * 0.114f, 0f, 255f * k,
        ))
        val layer = canvas.saveLayer(null, null)
        canvas.drawBitmap(picture, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(inked) })
        canvas.drawBitmap(picture, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        canvas.restoreToCount(layer)
        picture.recycle()
    }

    /** Where a 108 dp layer goes for [box] to show its middle 72. */
    private fun fullBleed(box: RectF): Rect {
        val extraX = box.width() / 4f
        val extraY = box.height() / 4f
        return Rect(
            (box.left - extraX).roundToInt(), (box.top - extraY).roundToInt(),
            (box.right + extraX).roundToInt(), (box.bottom + extraY).roundToInt(),
        )
    }

    private fun Drawable.drawOver(canvas: Canvas, place: Rect) {
        bounds = place
        draw(canvas)
    }

    /** A foreground's ink (its darkness, 1 - lightness): its 5th and 95th percentile over its solid pixels, and how much of the shape they cover. */
    private class Ink(val low: Float, val high: Float, val cover: Float)

    /** The [Ink] of the [foreground]'s visible part, or null when it has hardly any solid pixels. */
    private fun inkOf(foreground: Drawable): Ink? {
        val side = 108
        val probe = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        foreground.drawOver(Canvas(probe), Rect(0, 0, side, side))
        val pixels = IconArt.pixelsOf(probe)
        probe.recycle()
        val inks = ArrayList<Float>()
        // Only the 72 of 108 the shape shows.
        for (y in 18 until 90) for (x in 18 until 90) {
            val pixel = pixels[y * side + x]
            if (Color.alpha(pixel) < 160) continue
            inks += 1f - (0.299f * Color.red(pixel) + 0.587f * Color.green(pixel) + 0.114f * Color.blue(pixel)) / 255f
        }
        if (inks.size < 24) return null
        inks.sort()
        return Ink(inks[(inks.size * 0.05f).toInt()], inks[((inks.size - 1) * 0.95f).toInt()], inks.size / (72f * 72f))
    }
}
