package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.provider.Settings
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.lerp
import zrx.zeroxware.core.smoothstep

/**
 * Themed launcher icons: a monochrome glyph on a coloured plate (Material You style) or on a
 * clear glass plate ([GlassPlate]). Colours come from [ThemedIconColors], stand-in glyphs for
 * vivo's own apps from [SystemGlyphs], made-up monochrome layers from [GlyphMask].
 */
object ThemedIcons {
    const val SETTING_THEMED_GLASS = "zeroxware_themed_icon_glass"
    /** Live glass also under the icons of folder previews. */
    const val SETTING_THEMED_GLASS_FOLDERS = "zeroxware_themed_icon_glass_folders"
    /** Glass glyphs in shades of white like iOS clear icons ([GlyphTones]) instead of one flat white. */
    const val SETTING_THEMED_GLASS_TONES = "zeroxware_themed_icon_glass_tones"
    /** The glyphs of glass icons: 0 the themed one, else a [FluxIcons.GlassStyle]. */
    const val SETTING_GLASS_GLYPH = "zeroxware_glass_glyph"

    /** The glyph's size, percent; past the second only its middle is left on the plate. */
    val SCALES = 65..118
    val SCALES_TYPED = 10..300

    /** Legacy icons are wrapped as the foreground of an adaptive icon with this inset. */
    private const val LEGACY_INSET = 0.18f
    /** A 108 dp layer of an adaptive icon to the 72 dp the icon shows of it. */
    private const val LAYER_SPAN = 1.5f
    private const val FALLBACK_SIZE = 192
    /** Opacity of an icon without layers over its glass plate: the glass shows through it. */
    private const val KEEP_ICON_ALPHA = 196
    private const val GRAPHITE = 62f
    private val GLASS_GLYPH = Color.argb(240, 255, 255, 255)
    private val GLASS_SHADOW = Color.argb(46, 0, 0, 0)
    /** How far the shadow under a glass glyph drops, as a share of the icon. */
    private const val SHADOW_DROP = 0.012f

    /**
     * The themed icon of [width] x [height], or null when it cannot be made. [icon] is what the
     * launcher shows; the app's own resource ([component]) is preferred, since vivo's is flattened
     * onto its plate. [glyphKey] names vivo's own apps for their stand-in glyphs. With [shape]
     * (vivo's bitmap) the plate takes vivo's silhouette, so the icon lines up with the grid, folder
     * previews and launch animations. A spanning icon gets a plate of its shape, and its glyph keeps
     * a square of the shorter side.
     */
    internal fun renderThemed(
        context: Context, icon: Drawable, glyphKey: String?, width: Int, height: Int, scale: Float = 1f, shape: Bitmap? = null,
        component: ComponentName? = null, glass: Boolean = isOn(context, SETTING_THEMED_GLASS), tint: PlateTint = PlateTint.GLASS
    ): Bitmap? = runCatching {
        val w = width.takeIf { it > 0 } ?: FALLBACK_SIZE
        val h = height.takeIf { it > 0 } ?: w
        val size = min(w, h)
        val twin = SystemGlyphs.googleTwin(context, glyphKey)
        val standIn = if (twin == null) SystemGlyphs.glyph(context, glyphKey) else null
        // A transparent backdrop lets GlyphMask read a legacy icon's own outline.
        val adaptive = asAdaptive(twin ?: component?.let { AppIcons.of(context, it) } ?: icon, Color.TRANSPARENT, size)
        val glyph = glyphOf(adaptive, size, standIn)
        val color = if (glass) GLASS_GLYPH else ThemedIconColors.glyph(context)
        glyph.colorFilter = solidFilter(color)
        val plate = shape?.takeIf { !it.isRecycled }?.let { GlassPlate.of(it, w, h) }
            ?: if (glass && w == h) adaptive.iconMask?.let { GlassPlate.of(it, size) } else null
        if (plate == null && w != h) return null
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        if (plate == null) {
            drawOnShape(canvas, adaptive, glyph, size, ThemedIconColors.plate(context), scale)
            return result
        }
        if (glass) plate.tint(canvas, ThemedIconColors.isDark(context), tint) else plate.fill(canvas, ThemedIconColors.plate(context))
        plate.clip(canvas) {
            // The glyph is drawn in a square of [size] centred on the plate.
            val origin = canvas.save()
            canvas.translate(
                (plate.bounds.exactCenterX() - size / 2f).roundToInt().toFloat(),
                (plate.bounds.exactCenterY() - size / 2f).roundToInt().toFloat()
            )
            val span = plate.side * LAYER_SPAN * scaled(scale)
            val start = ((size - span) / 2f).roundToInt()
            val end = (start + span).roundToInt()
            if (glass) {
                val drop = shadowDrop(size)
                glyph.colorFilter = solidFilter(GLASS_SHADOW)
                glyph.setBounds(start, start + drop, end, end + drop)
                glyph.draw(canvas)
                glyph.colorFilter = solidFilter(color)
            }
            glyph.setBounds(start, start, end, end)
            if (glass && isOn(context, SETTING_THEMED_GLASS_TONES)) {
                // The app's coloured foreground shares the layer space with its monochrome layer; a
                // stand-in glyph comes from another resource and only gets the fade.
                GlyphTones.draw(canvas, glyph, if (glyph !== standIn) adaptive.foreground else null, size)
            } else {
                glyph.draw(canvas)
            }
            canvas.restoreToCount(origin)
        }
        if (glass) plate.register(result)
        result
    }.getOrNull()

    /**
     * "Keep icons": glass without themed recolouring. The app's own coloured foreground layer
     * ([component]'s, else [appIcon]'s) stands on the glass plate in place of its background, the
     * way OriginOS lays glass under untouched icons. An icon without layers keeps vivo's bitmap,
     * see-through over the plate.
     */
    internal fun renderGlassKeep(
        context: Context, original: Bitmap, component: ComponentName? = null, appIcon: Drawable? = null, tint: PlateTint = PlateTint.GLASS
    ): Bitmap? = runCatching {
        val plate = GlassPlate.of(original) ?: return null
        val result = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        plate.tint(canvas, ThemedIconColors.isDark(context), tint)
        val foreground = ((component?.let { AppIcons.of(context, it) } ?: appIcon) as? AdaptiveIconDrawable)?.foreground
        if (foreground != null) plate.clip(canvas) {
            val side = max(plate.bounds.width(), plate.bounds.height()) * LAYER_SPAN
            val left = (plate.bounds.exactCenterX() - side / 2f).roundToInt()
            val top = (plate.bounds.exactCenterY() - side / 2f).roundToInt()
            foreground.setBounds(left, top, (left + side).roundToInt(), (top + side).roundToInt())
            foreground.draw(canvas)
        } else {
            canvas.drawBitmap(original, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = KEEP_ICON_ALPHA })
        }
        plate.register(result)
        result
    }.getOrNull()

    /**
     * Glass with a glyph in [style]'s white over the themed glyph's square, the plate's side times
     * [scale]. Flux ([FluxIcons.glassGlyph]): OnePlus's art where it has some, else the app's own
     * logo in tones, filled shapes rather than the monochrome layer's outlines, every glyph the
     * same size. iOS ([ClearGlyphs]): the app's whole icon over the square, as the plate shows it,
     * in tones of white. Null when vivo's [original] has no plate or the app no such glyph: the
     * themed glyph takes those.
     */
    internal fun renderGlassFlux(
        context: Context, original: Bitmap, component: ComponentName, scale: Float, style: FluxIcons.GlassStyle, tint: PlateTint = PlateTint.GLASS
    ): Bitmap? = HookDiagnostics.attempt("ThemedIcons", "glass Flux ${component.flattenToShortString()}") {
        val plate = GlassPlate.of(original) ?: return null
        val bounds = plate.bounds
        val half = plate.side * scaled(scale) / 2f
        val square = RectF(bounds.exactCenterX() - half, bounds.exactCenterY() - half, bounds.exactCenterX() + half, bounds.exactCenterY() + half)
        val glyph = when (style) {
            FluxIcons.GlassStyle.FLUX -> FluxIcons.glassGlyph(context, component, original, bounds, square, Color.WHITE)
            FluxIcons.GlassStyle.IOS -> ClearGlyphs.render(context, component, original, bounds, square)
        } ?: return null
        val result = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        plate.tint(canvas, ThemedIconColors.isDark(context), tint)
        plate.clip(canvas) {
            val shadow = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = solidFilter(GLASS_SHADOW) }
            canvas.drawBitmap(glyph, 0f, shadowDrop(min(original.width, original.height)).toFloat(), shadow)
            // iOS glyphs have their opacities already.
            val opacity = if (style == FluxIcons.GlassStyle.IOS) 255 else Color.alpha(GLASS_GLYPH)
            canvas.drawBitmap(glyph, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = opacity })
        }
        glyph.recycle()
        plate.register(result)
        result
    }

    /**
     * Graphite for vivo's coloured extras on glass icons (notification dots, shortcut badges):
     * white (digits, glyphs) stays white, everything coloured turns a translucent graphite.
     */
    fun graphite(source: Bitmap): Bitmap {
        val pixels = IconArt.pixelsOf(source)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            if (Color.alpha(pixel) == 0) continue
            val light = (0.299f * Color.red(pixel) + 0.587f * Color.green(pixel) + 0.114f * Color.blue(pixel)) / 255f
            val white = smoothstep((light - 0.6f) / 0.3f)
            val level = lerp(GRAPHITE, 255f, white).roundToInt()
            pixels[i] = Color.argb((Color.alpha(pixel) * lerp(0.8f, 1f, white)).roundToInt(), level, level, level)
        }
        return Bitmap.createBitmap(pixels, source.width, source.height, Bitmap.Config.ARGB_8888).also { it.density = source.density }
    }

    /** The glyph of [icon] ([glyph] when given) by itself, for the app's samples of a look. */
    fun drawFlat(canvas: Canvas, icon: Drawable, size: Int, color: Int, scale: Float, glyph: Drawable?) {
        val monochrome = glyphOf(asAdaptive(icon, Color.TRANSPARENT, size), size, glyph)
        monochrome.colorFilter = solidFilter(color)
        drawGlyph(canvas, monochrome, size, scale)
    }

    /**
     * An icon for the offline AOSP converter: [glyph] (or the icon's own or a made-up monochrome
     * layer) in [ThemedIconColors.converterColors] on the framework's icon shape.
     */
    fun renderConverted(context: Context, icon: Drawable, size: Int, tint: Int?, inverted: Boolean, scale: Float, glyph: Drawable?): Bitmap {
        val adaptive = asAdaptive(icon, Color.BLACK, size)
        val (plateColor, glyphColor) = ThemedIconColors.converterColors(context, tint, inverted)
        val monochrome = glyphOf(adaptive, size, glyph)
        monochrome.colorFilter = solidFilter(glyphColor)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            drawOnShape(Canvas(it), adaptive, monochrome, size, plateColor, scale)
        }
    }

    private fun asAdaptive(icon: Drawable, backdrop: Int, size: Int): AdaptiveIconDrawable =
        (icon as? AdaptiveIconDrawable ?: AdaptiveIconDrawable(ColorDrawable(backdrop), InsetDrawable(icon, LEGACY_INSET)))
            .apply { setBounds(0, 0, size, size) }

    /** Monochrome layer for [icon]: [preferred] when given, else the icon's own, else a made-up one. */
    private fun glyphOf(icon: AdaptiveIconDrawable, size: Int, preferred: Drawable?): Drawable =
        preferred ?: icon.monochrome ?: GlyphMask.of(icon, size)

    /** The glyph on a plate in the framework's icon shape, the layout of a plain themed icon. */
    private fun drawOnShape(canvas: Canvas, shape: AdaptiveIconDrawable, glyph: Drawable, size: Int, plateColor: Int, scale: Float) {
        val saved = canvas.save()
        shape.iconMask?.let(canvas::clipPath)
        canvas.drawColor(plateColor)
        drawGlyph(canvas, glyph, size, scale)
        canvas.restoreToCount(saved)
    }

    /** The glyph over the whole 108 dp layer of a [size] icon, times [scale]. */
    private fun drawGlyph(canvas: Canvas, glyph: Drawable, size: Int, scale: Float) {
        val span = size * (1f + 2f * AdaptiveIconDrawable.getExtraInsetFraction()) * scaled(scale)
        val start = ((size - span) / 2f).roundToInt()
        glyph.setBounds(start, start, start + span.roundToInt(), start + span.roundToInt())
        glyph.draw(canvas)
    }

    private fun scaled(scale: Float) = scale.coerceIn(SCALES_TYPED.first / 100f, SCALES_TYPED.last / 100f)

    /** A soft shadow under a frosted glyph gives it depth on bright wallpapers. */
    private fun shadowDrop(size: Int) = (size * SHADOW_DROP).roundToInt().coerceAtLeast(1)

    private fun solidFilter(color: Int) = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)

    private fun isOn(context: Context, key: String) = Settings.Global.getInt(context.contentResolver, key, 0) == 1
}
