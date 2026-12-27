package zrx.zeroxware.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import kotlin.math.roundToInt
import zrx.zeroxware.core.isNight

/**
 * Colours of themed (Material You style) icons: the plate and the glyph, from the wallpaper
 * palette or from the colour picked in ZeroXWare, and vivo's own "icon colour" mode.
 */
internal object ThemedIconColors {
    const val SETTING_COLOR = "zeroxware_themed_icon_color"
    const val SETTING_INVERT = "zeroxware_themed_icon_invert"

    /** vivo's icon colour mode: whether it tints icons at all, and with which colour. */
    data class VivoTint(val active: Boolean, val color: Int)

    /**
     * vivo's framework ThemeIconManager knows the mode (0 off, 2 the theme's main colour, other
     * values the system primary colour). Without it the same values are read from Settings.System.
     */
    fun vivoTint(context: Context): VivoTint {
        val viaFramework = runCatching {
            val type = Class.forName("com.vivo.framework.themeicon.ThemeIconManager")
            val manager = type.getMethod("getInstance").invoke(null)
            val mode = type.getMethod("getIconColorMode").invoke(manager) as Int
            if (mode == 0) return@runCatching VivoTint(false, Color.TRANSPARENT)
            val getter = if (mode == 2) "getIconMainColor" else "getSystemPrimaryColor"
            VivoTint(true, IconArt.opaque(type.getMethod(getter).invoke(manager) as Int))
        }.getOrNull()
        if (viaFramework != null) return viaFramework
        val resolver = context.contentResolver
        return when (val mode = Settings.System.getInt(resolver, "theme_custom_icon_color_mode", 0)) {
            0 -> VivoTint(false, Color.TRANSPARENT)
            else -> {
                val key = if (mode == 2) "theme_custom_main_color" else "theme_custom_primary_color"
                VivoTint(true, IconArt.opaque(Settings.System.getInt(resolver, key, Color.GRAY)))
            }
        }
    }

    /**
     * vivo's icon colour, washed lightly over a themed icon. Only when no colour was picked in
     * ZeroXWare and glass is off: those already decide the icon's colours.
     */
    fun withVivoTint(context: Context, icon: Bitmap): Bitmap {
        val tint = vivoTint(context)
        if (!tint.active || pickedColor(context) != null || glassOn(context)) return icon
        if (icon.isRecycled || icon.width <= 0 || icon.height <= 0) return icon
        return runCatching {
            Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888).also { out ->
                out.density = icon.density
                val canvas = Canvas(out)
                canvas.drawBitmap(icon, 0f, 0f, null)
                canvas.drawColor((VIVO_WASH shl 24) or (tint.color and 0xFFFFFF), BlendMode.SRC_ATOP)
            }
        }.getOrDefault(icon)
    }

    /** Plate colour; swapped with the glyph colour when inverted. */
    fun plate(context: Context): Int = if (inverted(context)) glyphBase(context) else plateBase(context)

    /** Glyph colour; swapped with the plate colour when inverted. */
    fun glyph(context: Context): Int = if (inverted(context)) plateBase(context) else glyphBase(context)

    fun isDark(context: Context): Boolean = context.resources.configuration.isNight

    private fun plateBase(context: Context): Int {
        val dark = isDark(context)
        pickedColor(context)?.let { return if (dark) IconArt.mix(NIGHT_SURFACE, it, 0.30f) else IconArt.mix(Color.WHITE, it, 0.24f) }
        return systemColor(context, if (dark) android.R.color.system_neutral1_900 else android.R.color.system_accent1_100, if (dark) NIGHT_SURFACE else DAY_SURFACE)
    }

    private fun glyphBase(context: Context): Int {
        val dark = isDark(context)
        pickedColor(context)?.let { return if (dark) IconArt.mix(Color.WHITE, it, 0.38f) else IconArt.mix(it, Color.BLACK, 0.50f) }
        return systemColor(context, if (dark) android.R.color.system_accent1_100 else android.R.color.system_neutral2_800, if (dark) DAY_SURFACE else NIGHT_SURFACE)
    }

    private fun systemColor(context: Context, id: Int, fallback: Int): Int = runCatching { context.getColor(id) }.getOrDefault(fallback)

    private fun pickedColor(context: Context): Int? =
        Settings.Global.getInt(context.contentResolver, SETTING_COLOR, 0).takeIf { it != 0 }?.let(IconArt::opaque)

    private fun inverted(context: Context): Boolean = Settings.Global.getInt(context.contentResolver, SETTING_INVERT, 0) == 1

    private fun glassOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, ThemedIcons.SETTING_THEMED_GLASS, 0) == 1

    /** Static Material colours for a framework without the dynamic palette. */
    private val NIGHT_SURFACE = Color.rgb(0x1C, 0x1B, 0x1F)
    private val DAY_SURFACE = Color.rgb(0xE1, 0xE2, 0xEC)

    /** Opacity (0..255) of vivo's colour washed over a themed icon. */
    private val VIVO_WASH = (255 * 0.18f).roundToInt()

    /**
     * Plate and glyph colours of the icons written by the offline AOSP converter: the wallpaper
     * palette, nudged towards [tint] when one is given, swapped when [inverted].
     */
    fun converterColors(context: Context, tint: Int?, inverted: Boolean): Pair<Int, Int> {
        val light = context.resources.getColor(android.R.color.system_accent1_100, context.theme)
        val deep = context.resources.getColor(android.R.color.system_neutral2_700, context.theme)
        val plate = if (inverted) deep else light
        val glyph = if (inverted) light else deep
        if (tint == null) return plate to glyph
        return IconArt.mix(plate, tint, if (inverted) 0.22f else 0.16f) to IconArt.mix(glyph, tint, if (inverted) 0.34f else 0.26f)
    }
}
