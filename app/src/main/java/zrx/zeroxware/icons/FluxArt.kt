package zrx.zeroxware.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.util.zip.ZipFile
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.core.HookDiagnostics

/**
 * OnePlus's own art for Flux icons, taken from OxygenOS 16's firmware: the monochrome pictures
 * `MonoChromeIconLoaderFactory` reads from `/my_product/media/theme/uxicons/hdpi/<package>/`
 * before an app's own monochrome layer. Each is the whole icon, edge to edge with the glyph's
 * margin drawn in, white in a few opacities; OnePlus tints it the glyph colour (`SRC_IN`), so the
 * opacities make its tones, and stretches it over the icon's shape.
 *
 * The module carries them as `assets/flux/<package>/monochrome[_WxH].png`. vivo's own apps take
 * the art of their OnePlus counterparts.
 */
internal object FluxArt {
    private const val DIR = "assets/flux/"

    /** The icon's cells, as OnePlus names its art: `_1x1`, a tall `_1x2`, a wide `_2x1`, `_2x2`. */
    enum class Span(val suffix: String) { ONE("_1x1"), TALL("_1x2"), WIDE("_2x1"), BIG("_2x2") }

    /**
     * vivo's own apps (keys as in [SystemGlyphs]) and the OnePlus app whose art they take, with
     * the art's prefix: OnePlus's dialer lives in its contacts app as `dialer_monochrome*.png`.
     */
    private val counterparts = mapOf(
        "com.android.camera" to ("com.oplus.camera" to ""),
        "com.vivo.gallery" to ("com.oneplus.gallery" to ""),
        SystemGlyphs.DIALER to ("com.android.contacts" to "dialer_"),
        "com.android.BBKClock" to ("com.oneplus.deskclock" to ""),
        "com.android.bbkcalculator" to ("com.oneplus.calculator" to ""),
        "com.android.bbksoundrecorder" to ("com.oneplus.soundrecorder" to ""),
        "com.vivo.weather" to ("net.oneplus.weather" to ""),
        "com.vivo.compass" to ("com.coloros.compass2" to ""),
        "com.vivo.email" to ("com.android.email" to ""),
        "com.vivo.safecenter" to ("com.oplus.phonemanager" to ""),
        "com.iqoo.secure" to ("com.oplus.phonemanager" to ""),
        "com.android.filemanager" to ("com.oneplus.filemanager" to ""),
        "com.android.notes" to ("com.oneplus.note" to ""),
        "com.bbk.appstore" to ("com.heytap.market" to ""),
        "com.bbk.cloud" to ("com.heytap.cloud" to ""),
        "com.vivo.browser" to ("com.heytap.browser" to ""),
        "com.vivo.findphone" to ("com.coloros.findmyphone" to ""),
        "com.vivo.easyshare" to ("com.oneplus.backuprestore" to ""),
        "com.vivo.gamecube" to ("com.oplus.games" to ""),
        "com.vivo.gamespace" to ("com.oplus.games" to ""),
        "com.vivo.translator" to ("com.coloros.translate" to ""),
        "com.vivo.vhome" to ("com.heytap.smarthome" to ""),
        "com.vivo.wallet" to ("com.finshell.wallet" to ""),
        "com.bbk.theme" to ("com.heytap.themestore" to ""),
        "com.android.VideoPlayer" to ("com.coloros.video" to ""),
        "com.android.bbkmusic" to ("com.heytap.music" to ""),
    )

    /** An art's pixels this opaque are part of it; fainter ones are its soft edge. */
    private const val EDGE_ALPHA = 48

    /**
     * [art] runs into two opposite edges of the icon: a picture over all of it (the gallery's
     * horizon with the sun rising over it), not a glyph with a margin round it.
     */
    fun edgeToEdge(art: Bitmap): Boolean {
        fun column(x: Int) = (0 until art.height).any { Color.alpha(art.getPixel(x, it)) >= EDGE_ALPHA }
        fun row(y: Int) = (0 until art.width).any { Color.alpha(art.getPixel(it, y)) >= EDGE_ALPHA }
        return column(0) && column(art.width - 1) || row(0) && row(art.height - 1)
    }

    /** Names under [DIR] in the module APK, read once. */
    @Volatile private var index: Set<String>? = null
    private val bitmaps = HashMap<String, Bitmap?>()

    /**
     * The art for the app with [key] ([SystemGlyphs.keyOf]) and [packageName] in [span], else its
     * 1×1 art (OnePlus's `_1x1`, then plain `monochrome`), or null when the firmware has none.
     */
    fun of(context: Context, key: String?, packageName: String, span: Span): Bitmap? {
        val (owner, prefix) = key?.let { counterparts[it] } ?: (packageName to "")
        val names = index(context)
        if (names.isEmpty()) return null
        val art = "$owner/${prefix}monochrome"
        val wanted = buildList {
            if (span != Span.ONE) add("$art${span.suffix}.png")
            add("${art}_1x1.png")
            add("$art.png")
        }
        val name = wanted.firstOrNull { it in names } ?: return null
        synchronized(bitmaps) { if (name in bitmaps) return bitmaps[name] }
        val bitmap = runCatching {
            ZipFile(apk(context)).use { zip ->
                zip.getEntry(DIR + name)?.let { entry -> zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) } }
            }
        }.onFailure { HookDiagnostics.event("FluxArt", "ERROR", name, it) }.getOrNull()
        synchronized(bitmaps) { bitmaps[name] = bitmap }
        return bitmap
    }

    private fun index(context: Context): Set<String> {
        index?.let { return it }
        val names = runCatching {
            ZipFile(apk(context)).use { zip ->
                zip.entries().asSequence().map { it.name }.filter { it.startsWith(DIR) && it.endsWith(".png") }
                    .map { it.removePrefix(DIR) }.toHashSet()
            }
        }.onFailure { HookDiagnostics.event("FluxArt", "ERROR", "index", it) }.getOrDefault(emptySet())
        index = names
        return names
    }

    private fun apk(context: Context): String = context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).sourceDir
}
