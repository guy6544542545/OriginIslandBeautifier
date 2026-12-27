@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package zrx.zeroxware.app

import android.content.res.AssetManager
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.io.File

private const val FLEX_FONT = "fonts/GoogleSansFlex-VariableFont_GRAD,ROND,opsz,slnt,wdth,wght.ttf"

/** The system's Roboto Flex: the same variable axes as Google Sans Flex, and Cyrillic, which that lacks. */
private val ROBOTO_FLEX = File("/system/fonts/RobotoFlex-Regular.ttf")

/**
 * A flexible face, one instance per weight. Russian text needs Roboto Flex: Google Sans Flex has
 * Latin only, and mixing it with a fallback face breaks the type.
 */
private fun flexFamily(assets: AssetManager): FontFamily = runCatching {
    val roboto = ROBOTO_FLEX.canRead()
    FontFamily(listOf(400, 500, 600, 700).map { w ->
        if (roboto) Font(ROBOTO_FLEX, FontWeight(w), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(w)))
        else Font(FLEX_FONT, assets, FontWeight(w), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(w)))
    })
}.getOrDefault(FontFamily.Default)

/** Material's type scale in one face; titles and labels are a step heavier than the baseline. */
private fun appType(assets: AssetManager): Typography {
    val face = flexFamily(assets)
    fun TextStyle.set(weight: Int = 400) = copy(fontFamily = face, fontWeight = FontWeight(weight), letterSpacing = 0.sp)
    return with(Typography()) {
        copy(
            displayLarge = displayLarge.set(), displayMedium = displayMedium.set(), displaySmall = displaySmall.set(),
            headlineLarge = headlineLarge.set(500), headlineMedium = headlineMedium.set(500), headlineSmall = headlineSmall.set(500),
            titleLarge = titleLarge.set(500), titleMedium = titleMedium.set(500), titleSmall = titleSmall.set(500),
            bodyLarge = bodyLarge.set(), bodyMedium = bodyMedium.set(), bodySmall = bodySmall.set(),
            labelLarge = labelLarge.set(500), labelMedium = labelMedium.set(500), labelSmall = labelSmall.set(500)
        )
    }
}

/** ZeroXWare's own palette when wallpaper colours are off: violet with a lime accent. */
private val ZeroXLight = lightColorScheme(
    primary = Color(0xFF6A3FD8), onPrimary = Color.White, primaryContainer = Color(0xFFE6DAFF), onPrimaryContainer = Color(0xFF250066),
    secondary = Color(0xFF5E5A73), secondaryContainer = Color(0xFFE4DEF8), onSecondaryContainer = Color(0xFF1B182C),
    tertiary = Color(0xFF3F6A00), onTertiary = Color.White, tertiaryContainer = Color(0xFFC6F27A), onTertiaryContainer = Color(0xFF102000),
    background = Color(0xFFFCF8FF), surface = Color(0xFFFCF8FF), surfaceBright = Color(0xFFFCF8FF), surfaceDim = Color(0xFFDCD8E4),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F1FD), surfaceContainer = Color(0xFFF0EBF8),
    surfaceContainerHigh = Color(0xFFEAE5F2), surfaceContainerHighest = Color(0xFFE4DFEC), onSurface = Color(0xFF1C1A23),
    onSurfaceVariant = Color(0xFF494553), outline = Color(0xFF7A7585), outlineVariant = Color(0xFFCAC4D5)
)

private val ZeroXDark = darkColorScheme(
    primary = Color(0xFFCBB8FF), onPrimary = Color(0xFF3A0092), primaryContainer = Color(0xFF4A3A8C), onPrimaryContainer = Color(0xFFE6DAFF),
    secondary = Color(0xFFC8C2DC), secondaryContainer = Color(0xFF47435A), onSecondaryContainer = Color(0xFFE4DEF8),
    tertiary = Color(0xFFABD561), onTertiary = Color(0xFF1F3700), tertiaryContainer = Color(0xFF2F5000), onTertiaryContainer = Color(0xFFC6F27A),
    background = Color(0xFF131119), surface = Color(0xFF131119), surfaceBright = Color(0xFF3A3740), surfaceDim = Color(0xFF131119),
    surfaceContainerLowest = Color(0xFF0E0C14), surfaceContainerLow = Color(0xFF1C1A22), surfaceContainer = Color(0xFF201E27),
    surfaceContainerHigh = Color(0xFF2B2832), surfaceContainerHighest = Color(0xFF36333D), onSurface = Color(0xFFE6E0EE),
    onSurfaceVariant = Color(0xFFCAC4D5), outline = Color(0xFF948E9F), outlineVariant = Color(0xFF494553)
)

val ColorScheme.dark get() = surface.luminance() < 0.5f

/** What the pages stand on. */
val ColorScheme.page get() = if (dark) surface else surfaceContainer

/** The rows on it: a step lighter than the page in both themes. */
val ColorScheme.row get() = if (dark) surfaceContainerHigh else surfaceBright

/** Controls inside a row: value chips and unselected buttons. */
val ColorScheme.inset get() = if (dark) surfaceBright else surfaceContainerHigh

@Composable
fun ZeroXTheme(dark: Boolean, wallpaperColours: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme: ColorScheme = when {
        wallpaperColours -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> ZeroXDark
        else -> ZeroXLight
    }
    val type = remember { appType(context.assets) }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = type, content = content)
}
