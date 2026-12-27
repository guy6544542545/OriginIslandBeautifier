package zrx.zeroxware.icons

import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeVibrant
import java.util.concurrent.ConcurrentHashMap

/**
 * The colours of Flux icons: the wallpaper's primary colour seeds a Material 3 scheme (2021 spec)
 * of one of six variants, light or dark with the system and at its contrast. The plate is
 * `secondaryContainer`, the glyph `primary` (`Material3ColorManager.getColorGroup`:
 * iconColorBackground, iconColorPrimary).
 */
internal object FluxPalette {
    /** How many variants there are, in the order of OnePlus's panel (`MonoIconColorHelper.MATERIAL_STYLE`). */
    const val COUNT = 6
    private const val FALLBACK_SEED = 0xFF4285F4.toInt()

    private data class Look(val seed: Int, val variant: Int, val dark: Boolean, val contrast: Double)

    private val made = ConcurrentHashMap<Look, Pair<Int, Int>>()
    /** The wallpaper's primary colour, kept until the wallpaper's colours change. */
    @Volatile private var seedColor: Int? = null
    private var listening = false

    /** Told when the wallpaper's primary colour changed (the launcher rebuilds its icons). */
    @Volatile var onSeedChanged: ((Context) -> Unit)? = null

    /** Plate and glyph colour of the [variant] in light or [dark] mode. */
    fun colors(context: Context, variant: Int, dark: Boolean): Pair<Int, Int> {
        val look = Look(seed(context), variant.coerceIn(0, COUNT - 1), dark, contrast(context))
        return made.getOrPut(look) { mix(look) }
    }

    private fun mix(look: Look): Pair<Int, Int> {
        val scheme = scheme(look)
        val roles = MaterialDynamicColors()
        return IconArt.opaque(roles.secondaryContainer().getArgb(scheme)) to IconArt.opaque(roles.primary().getArgb(scheme))
    }

    private fun scheme(look: Look): DynamicScheme {
        val seed = Hct.fromInt(look.seed)
        val spec = ColorSpec.SpecVersion.SPEC_2021
        val phone = DynamicScheme.Platform.PHONE
        return when (look.variant) {
            0 -> SchemeContent(seed, look.dark, look.contrast, spec, phone)
            1 -> SchemeVibrant(seed, look.dark, look.contrast, spec, phone)
            2 -> SchemeNeutral(seed, look.dark, look.contrast, spec, phone)
            3 -> SchemeExpressive(seed, look.dark, look.contrast, spec, phone)
            4 -> SchemeMonochrome(seed, look.dark, look.contrast, spec, phone)
            else -> SchemeFruitSalad(seed, look.dark, look.contrast, spec, phone)
        }
    }

    /** The colour the schemes grow from. It changes with the wallpaper's: part of a cached icon's key. */
    fun seed(context: Context): Int {
        seedColor?.let { return it }
        val app = context.applicationContext ?: context
        val manager = WallpaperManager.getInstance(app)
        listen(app, manager)
        val color = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb() }.getOrNull()
            ?: runCatching { app.getColor(android.R.color.system_accent1_500) }.getOrDefault(FALLBACK_SEED)
        seedColor = color
        return color
    }

    private fun listen(app: Context, manager: WallpaperManager) {
        if (listening) return
        listening = true
        runCatching {
            manager.addOnColorsChangedListener({ colors, which ->
                if (which and WallpaperManager.FLAG_SYSTEM == 0) return@addOnColorsChangedListener
                val before = seedColor
                seedColor = null
                val now = colors?.primaryColor?.toArgb()
                if (before != null && now != null && now != before) onSeedChanged?.invoke(app)
            }, Handler(Looper.getMainLooper()))
        }
    }

    private fun contrast(context: Context): Double =
        runCatching { context.getSystemService(UiModeManager::class.java).contrast.toDouble() }.getOrDefault(0.0)
}
