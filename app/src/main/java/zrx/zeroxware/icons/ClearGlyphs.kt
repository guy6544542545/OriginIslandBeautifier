package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.lang.reflect.Method
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.UIDS_PER_USER

/**
 * The glyphs of iOS 26's clear icons, for glass icons with iOS glyphs ([ThemedIcons.renderGlassFlux]):
 * the app's whole icon, its logo where and as large as the icon has it, in tones of white. The
 * logo is what stands apart from the icon's ground by colour ([Logo]): the background layer of an
 * adaptive icon, or the plate a vivo icon is drawn on ([PlatedIcon]). Its colours become opacities
 * of white by their lightness ([ClearTones]), so a many-coloured logo keeps a white for each part
 * (Gmail's M, Chrome's segments) and a one-colour one is one tone. A picture (a game's art, a
 * photo, a shaded object) has no logo apart from its ground: null for those, and the themed glyph
 * takes them.
 */
internal object ClearGlyphs {
    /** The side a vivo icon is first drawn at, to find its plate. */
    private const val PROBE = 256
    /** Where vivo's launcher keeps the pictures users put on icons ("edit icon"), a folder a user. */
    private const val CUSTOM_ICONS = "/data/bbkcore/icon_custom"
    /** A glyph made bigger than this is of a 2×2 icon: vivo keeps a bigger picture for those. */
    private const val CUSTOM_LARGE = 360
    /** The side vivo's picture is sampled at for [fingerprint], and how much of the hash is kept. */
    private const val FINGERPRINT = 24
    private const val FINGERPRINT_DIGITS = 20

    /**
     * The clear glyph of [component] in white on a picture of [original]'s size, the 72 dp its icon
     * shows (a vivo icon's [plate]) over [box]: from a picture the user put on the icon in vivo's
     * launcher ([customPicture]), else from the app's own icon by day (iOS makes the clear look
     * from the light one), else, when that is a picture (vivo's store), from the installed Google
     * counterpart's ([SystemGlyphs.twinOf]); for an app without an icon of its own, from vivo's
     * [original]. Null for vivo's live icons ([FluxIcons.LIVE_ICONS]: vivo draws their hands and
     * date) and for pictures.
     */
    fun render(context: Context, component: ComponentName, original: Bitmap, plate: Rect, box: RectF): Bitmap? {
        if (component.packageName in FluxIcons.LIVE_ICONS) return null
        val size = analysedSize(box)
        val square = squareIn(plate)
        val custom = runCatching { customPicture(component, size) }.getOrNull()
        val activity = AppIcons.activity(context, component)
        val picture = when {
            custom != null -> "${custom.name}@${custom.lastModified()}"
            // No icon of its own (a pinned shortcut to a component that is not there, or has no
            // icon): the glyph is made from vivo's picture and must change with it.
            activity == null || activity.iconResource == 0 ->
                HookDiagnostics.attempt("ClearGlyphs", "vivo's picture of ${component.flattenToShortString()}") {
                    "vivo's ${fingerprint(original, square)}"
                }
            else -> null
        }
        val glyph = GlyphStore.glyph(context, component, size, picture) {
            custom?.let { file -> noted(component, size) { notes -> runCatching { customTones(file, size, notes) }.getOrNull() } }
                ?: noted(component, size) { notes ->
                    val own = activity?.let {
                        runCatching { AppIcons.load(context, it.applicationInfo, it.iconResource, byDay = true) }.getOrNull()
                    }
                    val tones = if (own != null) tonesOf(own, size, notes)
                    else platedTones(drawn(original, square, size), size, notes.append("vivo's picture: "))
                    tones ?: twinOf(context, component)?.let { tonesOf(it, size, notes.append("| twin: ")) }
                }
        } ?: return null
        val result = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        plainCanvas(result).drawBitmap(glyph, null, box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE })
        return result
    }

    /** What [make] makes of [component]'s icon; how it went and how long it took go to the log. */
    private fun noted(component: ComponentName, size: Int, make: (notes: StringBuilder) -> ByteArray?): ByteArray? {
        val notes = StringBuilder()
        val started = SystemClock.uptimeMillis()
        return make(notes).also { tones ->
            HookDiagnostics.event("ClearGlyphs", if (tones != null) "GLYPH" else "THEMED",
                "${component.flattenToShortString()} $size px $notes${SystemClock.uptimeMillis() - started} ms")
        }
    }

    /** The side a glyph over [box] is made at: [Logo.ANALYSIS], or the box's when bigger (2×2 icons), in steps of 4. */
    private fun analysedSize(box: RectF): Int = (max(Logo.ANALYSIS, ceil(max(box.width(), box.height())).toInt()) + 3) / 4 * 4

    /**
     * The square of a [plate]'s shorter side at its centre: a tall or wide icon's glyph goes into
     * one, so vivo's picture is read over it too, not shrunk until all the plate fits.
     */
    private fun squareIn(plate: Rect): Rect {
        val side = min(plate.width(), plate.height())
        val left = plate.centerX() - side / 2
        val top = plate.centerY() - side / 2
        return Rect(left, top, left + side, top + side)
    }

    /**
     * The picture the user put on [component]'s icon in vivo's launcher, while it is on. vivo keeps
     * it square, a size for each span, as `<class or package>_<span>_1.png` in the user's folder of
     * [CUSTOM_ICONS], and renames it `_0` when the user turns it off
     * (`IconRedrawManager.getCustomIconBitmap`). The 2×2 one for a glyph over [CUSTOM_LARGE].
     */
    private fun customPicture(component: ComponentName, size: Int): File? {
        val folder = File(CUSTOM_ICONS, (Process.myUid() / UIDS_PER_USER).toString())
        val span = if (size > CUSTOM_LARGE) "2x2" else "1x1"
        return listOf(component.className, component.packageName).map { File(folder, "${it}_${span}_1.png") }.firstOrNull { it.isFile }
    }

    /** The tones of a picture the user put on an icon ([customPicture]): a plate filling the square. */
    private fun customTones(file: File, size: Int, notes: StringBuilder): ByteArray? {
        notes.append("vivo's custom picture ").append(file.name).append(' ')
        val picture = BitmapFactory.decodeFile(file.path)
        if (picture == null) {
            notes.append("unreadable ")
            return null
        }
        val pixels = painted(size) { it.drawBitmap(picture, null, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG)) }
        picture.recycle()
        return platedTones(pixels, size, notes)
    }

    /** The icon of the installed Google counterpart of [component]; the package manager's is vivo's themed one. */
    private fun twinOf(context: Context, component: ComponentName): Drawable? =
        SystemGlyphs.twinOf(SystemGlyphs.keyOf(component))
            ?.let { AppIcons.application(context, it) }
            ?.let { AppIcons.load(context, it, it.icon, byDay = true) }

    /** [icon]'s tones: from its layers when it has them, else from the plate it is drawn on. */
    private fun tonesOf(icon: Drawable, size: Int, notes: StringBuilder): ByteArray? {
        notes.append(icon.javaClass.simpleName).append(' ')
        if (icon !is AdaptiveIconDrawable) return platedTones(onPlate(icon, size), size, notes)
        notes.append("fg ").append(icon.foreground?.javaClass?.simpleName).append(" bg ").append(icon.background?.javaClass?.simpleName).append(' ')
        val front = layer(icon.foreground ?: return null, size)
        // A foreground without a background carries a plate of its own (SBPay's).
        val back = icon.background?.let { layer(it, size) } ?: return platedTones(front, size, notes.append("foreground: "))
        return ClearTones(Logo(front, Lab.of(front), Lab.of(back), size, size * size), notes.append("layers ")).make()
    }

    private fun platedTones(pixels: IntArray?, size: Int, notes: StringBuilder): ByteArray? {
        val icon = pixels?.let { PlatedIcon.of(it, size) }
        if (icon == null) {
            notes.append("no plate ")
            return null
        }
        return icon.logo(notes)?.let { ClearTones(it, notes).make() }
    }

    /** One 108 dp [layer] of an adaptive icon, its middle 72 dp over [size], as the icon shows it. */
    private fun layer(layer: Drawable, size: Int): IntArray = painted(size) {
        val extra = size / 4
        layer.setBounds(-extra, -extra, size + extra, size + extra)
        layer.draw(it)
    }

    /** An icon drawn on a plate of its own (vivo's apps), its plate over [size]; null for a bare logo. */
    private fun onPlate(icon: Drawable, size: Int): IntArray? {
        val probe = painted(PROBE) {
            icon.setBounds(0, 0, PROBE, PROBE)
            icon.draw(it)
        }
        val solid = IconArt.box(probe, PROBE, PlatedIcon.SOLID)?.rect ?: return null
        if (solid.width() < PROBE / 2 || solid.height() < PROBE / 2) return null
        val k = size / max(solid.width(), solid.height()).toFloat()
        val left = (size / 2f - solid.exactCenterX() * k).roundToInt()
        val top = (size / 2f - solid.exactCenterY() * k).roundToInt()
        return painted(size) {
            icon.setBounds(left, top, left + (PROBE * k).roundToInt(), top + (PROBE * k).roundToInt())
            icon.draw(it)
        }
    }

    /** vivo's [original] icon, a [square] of it over [size]. */
    private fun drawn(original: Bitmap, square: Rect, size: Int): IntArray =
        painted(size) { it.drawBitmap(original, square, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG)) }

    /** What vivo's [original] shows over [square], coarsely: the same picture gives the same text again. */
    private fun fingerprint(original: Bitmap, square: Rect): String {
        val pixels = drawn(original, square, FINGERPRINT)
        val bytes = ByteBuffer.allocate(pixels.size * 4)
        // Six bits a channel: a resampling's last bits do not make another picture.
        pixels.forEach { bytes.putInt(it and 0xFCFCFCFC.toInt()) }
        return GlyphStore.sha1(bytes.array()).take(FINGERPRINT_DIGITS)
    }

    /** The pixels of a [size] x [size] picture [draw] draws. */
    private inline fun painted(size: Int, draw: (Canvas) -> Unit): IntArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        draw(plainCanvas(bitmap))
        return IconArt.pixelsOf(bitmap).also { bitmap.recycle() }
    }

    /**
     * A canvas on [bitmap] that vivo's dark mode leaves alone. In the dark launcher vivo recolours
     * what any canvas draws, an offscreen one's too: a light picture or paint comes out dark, and
     * a vector's light paths are rewritten dark in the state its copies share
     * (`VectorDrawable.convertPathInNightMode`), so white logos turn black. vivo's own
     * `Bitmap.createBitmap` keeps a copy's colours by `setNightMode(0)` on its canvas; so does this.
     */
    private fun plainCanvas(bitmap: Bitmap): Canvas =
        Canvas(bitmap).also { canvas -> canvasNightMode?.let { runCatching { it.invoke(canvas, 0) } } }

    private val canvasNightMode: Method? by lazy {
        runCatching { Canvas::class.java.getMethod("setNightMode", Int::class.javaPrimitiveType) }
            .also { HookDiagnostics.event("ClearGlyphs", "NIGHT_MODE", "Canvas.setNightMode ${if (it.isSuccess) "found" else "missing"}") }
            .getOrNull()
    }
}
