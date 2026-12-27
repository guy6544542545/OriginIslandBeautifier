package zrx.zeroxware.glass

import android.content.ContentResolver
import android.content.Context
import android.graphics.Color
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import kotlin.math.abs
import kotlin.math.roundToInt
import zrx.zeroxware.core.TYPED_MAX

/** The glass settings' keys, and the [GlassStyle] they add up to. */
internal object GlassSettings {
    /** 1 (default) keeps vivo's edge strokes and timeline glow, 0 removes them. */
    const val HIGHLIGHTS = "zeroxware_glass_highlights"
    /** RGB tint mixed into the glass masks; 0 = none. */
    const val TINT = "zeroxware_glass_tint"
    /** 0..100, how far the masks move towards the tint. */
    const val TINT_STRENGTH = "zeroxware_glass_tint_strength"
    /** -100 (dark) .. 100 (light), 0 = vivo's own tone. */
    const val TONE = "zeroxware_glass_tone"
    /** Percent of vivo's blur radius everywhere, 100 = vivo's. */
    const val BLUR = "zeroxware_glass_blur"
    /** Percent of vivo's blur radius behind the shade and the control center, on top of [BLUR]. */
    const val SHADE_BLUR = "zeroxware_glass_shade_blur"
    /** Percent of vivo's lens refraction: how strongly the glass bends what is behind it. */
    const val REFRACTION = "zeroxware_glass_refraction"
    /** Percent of vivo's refraction range: how far in from the edge the glass bends, its "liquid" look. */
    const val LIQUID = "zeroxware_glass_liquid"
    /** Percent of the colour fringes of the glass [GlassShader] draws. */
    const val FRINGE = "zeroxware_glass_fringe"
    /** Percent of how far the glass [GlassShader] draws takes its tone from what is behind it. */
    const val BACKDROP_TONE = "zeroxware_glass_backdrop_tone"
    /** Percent of vivo's plain mask opacity: under 100 clearer, over 100 more frosted. */
    const val FROST = "zeroxware_glass_frost"
    /** Percent of vivo's edge light brightness. */
    const val STROKE_ALPHA = "zeroxware_glass_stroke_alpha"
    /** Percent of vivo's edge light width. */
    const val STROKE_WIDTH = "zeroxware_glass_stroke_width"
    /** Percent of vivo's backdrop saturation: how colourful the things behind the glass look. */
    const val SATURATION = "zeroxware_glass_saturation"
    /** 1 = the screen behind the shade keeps its size (vivo zooms it out to 92 % as the shade opens). */
    const val SHADE_NO_ZOOM = "zeroxware_shade_no_zoom"
    /** Like Apple's glass of the cover sheet, and of the home screen as long as [ICON_SYNC]: an [AppleTheme] by its ordinal. */
    const val APPLE_THEME = "zeroxware_glass_apple_theme"
    /** For each [AppleTheme], the percent of the backdrop its glass lets through. */
    val APPLE_CLARITY = listOf(
        "zeroxware_glass_apple_clarity", "zeroxware_glass_apple_clarity_light", "zeroxware_glass_apple_clarity_dark"
    )
    /** RGB tint of that glass, 0 = none, and 0..100 how far it goes. */
    const val APPLE_TINT = "zeroxware_glass_apple_tint"
    const val APPLE_TINT_STRENGTH = "zeroxware_glass_apple_tint_strength"
    /** 1 (the default) = the home screen's glass (icons, folders, the dock, widgets) is the system's; 0 = its own, below. */
    const val ICON_SYNC = "zeroxware_glass_icon_sync"
    /** The home screen's own glass: its theme, the share of the backdrop each theme lets through, its tint. */
    const val ICON_THEME = "zeroxware_glass_icon_theme"
    val ICON_CLARITY = listOf(
        "zeroxware_glass_icon_clarity", "zeroxware_glass_icon_clarity_light", "zeroxware_glass_icon_clarity_dark"
    )
    const val ICON_TINT = "zeroxware_glass_icon_tint"
    const val ICON_TINT_STRENGTH = "zeroxware_glass_icon_tint_strength"

    val KEYS = listOf(
        HIGHLIGHTS, TINT, TINT_STRENGTH, TONE, BLUR, SHADE_BLUR, REFRACTION, LIQUID, FROST, STROKE_ALPHA, STROKE_WIDTH,
        SATURATION, SHADE_NO_ZOOM, FRINGE, BACKDROP_TONE, APPLE_THEME, APPLE_TINT, APPLE_TINT_STRENGTH,
        ICON_SYNC, ICON_THEME, ICON_TINT, ICON_TINT_STRENGTH
    ) + APPLE_CLARITY + ICON_CLARITY

    @Volatile private var cached: GlassStyle? = null
    private var cachedAt = 0L

    /** The style as set now; the setters ask on every call, so it is read again only every [STYLE_TTL_MS]. */
    fun style(context: Context): GlassStyle {
        val now = SystemClock.uptimeMillis()
        cached?.takeIf { now - cachedAt < STYLE_TTL_MS }?.let { return it }
        return read(context).also {
            cached = it
            cachedAt = now
        }
    }

    /** A setting has changed: the next [style] reads them again. */
    fun forget() {
        cached = null
    }

    private fun read(context: Context): GlassStyle {
        val resolver = context.contentResolver
        return GlassStyle(
            highlights = resolver.int(HIGHLIGHTS, 1) != 0,
            tint = resolver.int(TINT, 0),
            strength = resolver.int(TINT_STRENGTH, 40).coerceIn(0, TYPED_MAX) / 100f,
            tone = resolver.int(TONE, 0).coerceIn(-TYPED_MAX, TYPED_MAX) / 100f,
            blur = percent(resolver, BLUR, 0),
            shadeBlur = percent(resolver, SHADE_BLUR, 0),
            refraction = percent(resolver, REFRACTION, 0),
            liquid = percent(resolver, LIQUID, 1),
            frost = percent(resolver, FROST, 0),
            strokeAlpha = percent(resolver, STROKE_ALPHA, 0),
            strokeWidth = percent(resolver, STROKE_WIDTH, 1),
            saturation = percent(resolver, SATURATION, 0),
            shadeZoom = resolver.int(SHADE_NO_ZOOM, 0) != 1,
            fringe = percent(resolver, FRINGE, 0),
            backdropTone = percent(resolver, BACKDROP_TONE, 0),
            saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
            apple = apple(resolver)
        )
    }

    private fun apple(resolver: ContentResolver): AppleGlass {
        val system = look(resolver, APPLE_THEME, APPLE_CLARITY, APPLE_TINT, APPLE_TINT_STRENGTH)
        if (resolver.int(ICON_SYNC, 1) != 0) return AppleGlass(system)
        return AppleGlass(system, look(resolver, ICON_THEME, ICON_CLARITY, ICON_TINT, ICON_TINT_STRENGTH))
    }

    private fun look(resolver: ContentResolver, themeKey: String, clarityKeys: List<String>, tintKey: String, strengthKey: String): ShellLook {
        val theme = AppleTheme.entries.getOrElse(resolver.int(themeKey, 0)) { AppleTheme.CLEAR }
        return ShellLook(
            theme,
            clarity = resolver.int(clarityKeys[theme.ordinal], theme.clarity).coerceIn(0, 100) / 100f,
            tint = resolver.int(tintKey, 0),
            tintStrength = resolver.int(strengthKey, 40).coerceIn(0, 100) / 100f
        )
    }

    /** A slider's percent, as far past the slider as it can be typed ([TYPED_MAX]). */
    private fun percent(resolver: ContentResolver, key: String, least: Int) = resolver.int(key, 100).coerceIn(least, TYPED_MAX) / 100f

    private fun ContentResolver.int(key: String, fallback: Int) = Settings.Global.getInt(this, key, fallback)

    private const val STYLE_TTL_MS = 2_000L
}

/**
 * The shell glass of each theme ([ShellGlass]): the grey of its one plain mask, the percent of the
 * backdrop it lets through by default, and the share of the backdrop's colour it keeps.
 * iOS 26 at the edges of its icons (measured on screenshots): Clear Light 20 lighter than an even
 * backdrop of 162 with the colour at 0.86-0.9 (a fit over its darker parts, 0.61 x + 85, takes in
 * their lighter blur and comes out milky), Clear Dark 0.29 x + 30 with the colour at 0.68.
 */
internal enum class AppleTheme(val grey: Int, val clarity: Int, val chroma: Float) {
    /** 0.76 x + 26: the dark 19 lighter, a middle grey as it is, the light 22 darker; the colour kept. */
    CLEAR(0x6C6C6C, 76, 1f),
    /** iOS's Clear Light, a little white over the backdrop rather than milk: 0.82 x + 44. */
    LIGHT(0xF5F5F5, 82, 0.9f),
    /** Smoky, iOS's Clear Dark with a little of its blur taken out: 0.34 x + 28. */
    DARK(0x2A2A2A, 34, 0.7f),
}

/** One shell glass as set: its [theme], the share of the backdrop it lets through ([clarity]) and its tint. */
internal class ShellLook(
    val theme: AppleTheme = AppleTheme.CLEAR,
    val clarity: Float = theme.clarity / 100f,
    val tint: Int = 0,
    val tintStrength: Float = TINT_STRENGTH
) {
    /** The mask (RGB): the theme's grey, its hue moved towards the tint at the grey's own lightness. */
    val color: Int
        get() = if (tint == 0 || tintStrength <= 0f) theme.grey else GlassStyle(true, tint, tintStrength, 0f).color(theme.grey)

    /** The mask's opacity: the share of the backdrop the glass hides; a tint takes a little more. */
    val opacity: Float
        get() {
            val base = (1f - clarity).coerceIn(0f, MAX_OPACITY)
            return if (tint == 0) base else (base + (1f - base) * TINT_GAIN * tintStrength).coerceAtMost(MAX_OPACITY)
        }

    /**
     * vivo's saturation (HSL, before the masks) that leaves the theme's share of the backdrop's
     * colour: s / 100 multiplies the colour by 1 / (1 - s), the mask by 1 - opacity.
     */
    val saturation: Float
        get() = ((1f - (1f - opacity) / theme.chroma) * 100f).coerceIn(0f, MAX_SATURATION)

    private companion object {
        /** The mask is at most this dense, vivo's saturation at most this (the colour x5). */
        const val MAX_OPACITY = 0.95f
        const val MAX_SATURATION = 80f
        /** A tint's default strength, and how much of the backdrop it hides at full strength. */
        const val TINT_STRENGTH = 0.4f
        const val TINT_GAIN = 0.3f
    }
}

/** Like Apple's shell glass: the [system]'s (the cover sheet's), and the [home] screen's, the same one unless set apart. */
internal class AppleGlass(val system: ShellLook = ShellLook(), val home: ShellLook = system)

/** The glass as set. Shares are 1 at vivo's own value. */
internal class GlassStyle(
    val highlights: Boolean, val tint: Int, val strength: Float, val tone: Float,
    val blur: Float = 1f, val shadeBlur: Float = 1f, val refraction: Float = 1f, val liquid: Float = 1f, val frost: Float = 1f,
    val strokeAlpha: Float = 1f, val strokeWidth: Float = 1f, val saturation: Float = 1f,
    val shadeZoom: Boolean = true,
    val fringe: Float = 1f,
    val backdropTone: Float = 1f,
    /** Battery saver is on: [GlassShader] draws the cheap glass. */
    val saver: Boolean = false,
    val apple: AppleGlass = AppleGlass()
) {
    /** vivo's edge light [alpha] at the chosen brightness. */
    fun strokeAlpha(alpha: Float) = (alpha * strokeAlpha).coerceIn(0f, 1f)

    /** vivo's edge light [width] in px at the chosen thickness, never thinner than 1 px. */
    fun strokeWidth(width: Int) = if (width <= 0) width else (width * strokeWidth).roundToInt().coerceIn(1, MAX_STROKE_PX)

    val recolors get() = tint != 0 && strength > 0f || tone != 0f

    /** Masks change: a tint, a tone or another opacity. */
    val remasks get() = recolors || frost != 1f

    /**
     * [color] (RGB, alpha byte kept) moved towards the tint, then towards white / black. The tint
     * changes only the hue: the mask keeps its own lightness, or a pastel tint over vivo's grey
     * and white masks would darken the glass.
     */
    fun color(color: Int, tinted: Boolean = true): Int {
        val rgb = floatArrayOf(Color.red(color).toFloat(), Color.green(color).toFloat(), Color.blue(color).toFloat())
        if (tinted && tint != 0 && strength > 0f) tint(rgb)
        val target = if (tone > 0f) 255f else 0f
        for (i in rgb.indices) rgb[i] += (target - rgb[i]) * abs(tone)
        fun channel(i: Int) = rgb[i].toInt().coerceIn(0, 255)
        return (color and 0xFF000000.toInt()) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }

    /** [rgb] towards the tint by its strength, brought back to its own lightness. */
    private fun tint(rgb: FloatArray) {
        val before = luma(rgb)
        val hue = intArrayOf(Color.red(tint), Color.green(tint), Color.blue(tint))
        for (i in rgb.indices) rgb[i] += (hue[i] - rgb[i]) * strength
        val after = luma(rgb)
        if (after <= 0.5f) return
        for (i in rgb.indices) rgb[i] *= before / after
        // A channel over white: spread the excess over the others, towards white.
        val over = rgb.max() - 255f
        if (over <= 0f) return
        val lift = (over / 255f).coerceAtMost(1f)
        for (i in rgb.indices) rgb[i] = (rgb[i] + (255f - rgb[i]) * lift).coerceAtMost(255f)
    }

    /**
     * vivo's plain masks are faint (8–10%), so a tint or tone alone would barely show: they
     * gain opacity with the strength of the change. Blend-mode masks keep theirs.
     */
    fun opacity(opacity: Float, fusion: Int, tinted: Boolean = true): Float {
        // A mask at zero is switched off on purpose (the top of the shade fades through them).
        if (fusion != 0 || opacity <= 0f) return opacity
        val gain = 0.35f * (if (tinted && tint != 0) strength else 0f) + 0.5f * abs(tone)
        return ((opacity + (1f - opacity) * gain) * frost).coerceAtMost(0.85f)
    }

    private fun luma(rgb: FloatArray) = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]

    private companion object {
        const val MAX_STROKE_PX = 24
    }
}
