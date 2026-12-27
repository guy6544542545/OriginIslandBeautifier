package zrx.zeroxware.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.view.PixelCopy
import android.view.SurfaceControl
import android.view.View
import android.widget.TextView
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.isNight
import zrx.zeroxware.core.pixels
import zrx.zeroxware.core.readable

/**
 * The glass on the picture of an icon that vivo's launch and close animations fly. The material
 * belongs to the icon's view, so the picture carries none: it gets a copy of the icon's live glass,
 * taken from the window as the icon is touched ([capture]), or, without such a copy (an app opened
 * from elsewhere), a frosted plate in the colour of the live glass and a background blur on its
 * layer.
 */
internal object MorphGlass {
    private const val TAG = GlassIconMaterial.TAG

    /** [key] is what the copy depends on, see [snapshotKey]. */
    private class Snapshot(val bitmap: Bitmap, val key: String)

    /** Copies of the live glass at rest. */
    private val snapshots = weakMap<Snapshot>()

    /** Pictures given a frosted plate; their layer blurs behind them. */
    private val frostedPictures = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Bitmap, Boolean>()))

    private val copier by lazy { Executors.newSingleThreadExecutor { Thread(it, "ZeroXWare-glass-copy").apply { isDaemon = true } } }

    /** vivo's flying [picture] of the icon [view] with glass under its glyph; null when it has no plate. */
    fun onto(picture: Bitmap, view: View): Bitmap? =
        snapshotted(picture, view) ?: frosted(picture, view.context)?.also { frostedPictures += it }

    /**
     * vivo is putting [picture] on the icon [layer] that SurfaceFlinger flies. Under a frosted
     * picture that layer also blurs what is behind it, so the tile is frosted glass over the app
     * and the home screen rather than a see-through picture; any other icon, a copy of the live
     * glass included (it is opaque), resets the blur on the shared layer.
     */
    fun uploaded(picture: Bitmap?, layer: SurfaceControl) =
        blurBehind(layer, if (picture != null && picture in frostedPictures) BLUR_RADIUS else 0)

    /**
     * Takes the blur off vivo's flying icon layer. The app genie flies the icon itself and leaves
     * that layer to the launcher, which keeps it clear at the top left corner: its blur alone
     * would show there as a frosted square.
     */
    fun clearBlur(layer: SurfaceControl) = blurBehind(layer, 0)

    private val blurRadiusSetter: Method? by lazy {
        runCatching { SurfaceControl.Transaction::class.java.getMethod("setBackgroundBlurRadius", SurfaceControl::class.java, INT) }
            .onFailure { HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "Transaction.setBackgroundBlurRadius", it) }
            .getOrNull()
    }

    private fun blurBehind(layer: SurfaceControl, radius: Int) {
        val setter = blurRadiusSetter ?: return
        if (!layer.isValid) return
        HookDiagnostics.attempt(TAG, "blur behind the morph") {
            SurfaceControl.Transaction().use { transaction ->
                setter.invoke(transaction, layer, radius)
                transaction.apply()
            }
        }
    }

    /**
     * Copies the icon's plate, [region] of [view], from the window. vivo draws the material into
     * the launcher's own buffer (SurfaceFlinger has no blur region for it), so the copy is the
     * glass the grid shows, glyph and edge light included. The morph layer instead blurs whatever
     * is behind it, mostly the closing app, so a frosted plate cannot match the glass it lands on.
     */
    fun capture(view: View, region: RectF) {
        val key = snapshotKey(view) ?: return
        val root = view.rootView
        val rect = inWindow(view, region)
        if (rect.isEmpty || rect.left < 0 || rect.top < 0 || rect.right > root.width || rect.bottom > root.height) {
            HookDiagnostics.event(TAG, "SNAPSHOT", "plate $rect outside the window ${root.width}x${root.height}")
            return
        }
        val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        val picture = (iconOf(view) as? BitmapDrawable)?.bitmap
        HookDiagnostics.attempt(TAG, "copy the live glass") {
            val request = PixelCopy.Request.Builder.ofWindow(view).setSourceRect(rect).setDestinationBitmap(bitmap).build()
            PixelCopy.request(request, copier) { result ->
                HookDiagnostics.attempt(TAG, "keep the live glass copy") {
                    if (result.status == PixelCopy.SUCCESS) keep(view, bitmap, key, picture)
                    else HookDiagnostics.event(TAG, "SNAPSHOT", "copy failed: ${result.status}")
                }
            }
        }
    }

    private fun inWindow(view: View, region: RectF): Rect {
        val area = RectF(region)
        Matrix().also { view.transformMatrixToGlobal(it) }.mapRect(area)
        val origin = IntArray(2).also { view.rootView.getLocationOnScreen(it) }
        return Rect(
            (area.left - origin[0]).roundToInt(), (area.top - origin[1]).roundToInt(),
            (area.right - origin[0]).roundToInt(), (area.bottom - origin[1]).roundToInt()
        )
    }

    private fun iconOf(view: View) = (view as? TextView)?.compoundDrawables?.getOrNull(1)

    /**
     * Keeps an opaque copy; a see-through one would mean the material is not in the window's buffer.
     * A touch can also come while the home screen is still blurred by an app closing (fast taps
     * from app to app): such a copy is blurred, glyph included, and the morph would fly and land a
     * blurred icon. It is told by its glyph edges, much softer than those of the picture the icon
     * draws ([picture]), and the last copy taken at rest is kept instead.
     */
    private fun keep(view: View, bitmap: Bitmap, key: String, picture: Bitmap?) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = bitmap.pixels() ?: return
        val glass = meanOfMiddle(pixels, w, h) ?: return
        val opaque = Color.alpha(glass) >= OPAQUE
        val sharp = if (opaque) edges(pixels, w, h) else -1
        val expected = if (opaque && picture != null) expectedEdges(picture, w, h, glass or 0xFF000000.toInt()) else -1
        val blurred = expected >= MIN_EDGE && sharp < expected * SHARP_SHARE
        val outcome = when {
            !opaque -> ", see-through: frost kept"
            blurred -> ", blurred: the last copy kept"
            else -> ""
        }
        HookDiagnostics.event(TAG, "SNAPSHOT", "${w}x$h mean ${Integer.toHexString(glass)} edges $sharp/$expected$outcome")
        when {
            !opaque -> snapshots.remove(view)
            blurred -> Unit
            else -> snapshots[view] = Snapshot(bitmap, key)
        }
    }

    /** The mean colour of the middle half: glass, clear of the plate's rounded corners. */
    private fun meanOfMiddle(pixels: IntArray, w: Int, h: Int): Int? {
        val sums = LongArray(4)
        var count = 0
        for (y in h / 4 until h - h / 4) for (x in w / 4 until w - w / 4) {
            val p = pixels[y * w + x]
            for (i in sums.indices) sums[i] += ((p ushr (24 - 8 * i)) and 0xff).toLong()
            count++
        }
        if (count == 0) return null
        return Color.argb((sums[0] / count).toInt(), (sums[1] / count).toInt(), (sums[2] / count).toInt(), (sums[3] / count).toInt())
    }

    /**
     * How sharp the copy's content is: the step between neighbouring pixels that only 1 % of the
     * middle half exceeds (the plate's rim and corners are outside it), in luminance levels.
     */
    private fun edges(pixels: IntArray, w: Int, h: Int): Int {
        fun luma(p: Int) = (((p shr 16) and 0xff) * 77 + ((p shr 8) and 0xff) * 150 + (p and 0xff) * 29) shr 8
        val counts = IntArray(256)
        var n = 0
        for (y in h / 4 until h - h / 4 - 1) for (x in w / 4 until w - w / 4 - 1) {
            val l = luma(pixels[y * w + x])
            counts[max(abs(luma(pixels[y * w + x + 1]) - l), abs(luma(pixels[(y + 1) * w + x]) - l))]++
            n++
        }
        var left = n / 100
        for (step in 255 downTo 0) {
            left -= counts[step]
            if (left < 0) return step
        }
        return 0
    }

    /** [edges] of the plate of [picture] at the copy's size over the [glass] colour: the copy at rest. */
    private fun expectedEdges(picture: Bitmap, w: Int, h: Int, glass: Int): Int = runCatching {
        val plate = IconPlate.of(picture)?.within(picture.width, picture.height) ?: return -1
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(glass)
            drawBitmap(
                picture.readable()!!, Rect(plate.left.toInt(), plate.top.toInt(), plate.right.toInt(), plate.bottom.toInt()),
                Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG)
            )
        }
        edges(out.pixels()!!, w, h)
    }.getOrDefault(-1)

    /** What a copy depends on: the icon's place and picture, night mode and the glass style. */
    private fun snapshotKey(view: View): String? {
        val icon = iconOf(view) ?: return null
        val style = GlassSettings.style(view.context)
        return "${view.left},${view.top} ${view.width}x${view.height} icon=${System.identityHashCode(icon)} " +
            "ui=${view.resources.configuration.uiMode} style=${style.highlights},${style.tint},${style.strength},${style.tone}"
    }

    /**
     * [picture] with the copy of the live glass over its plate, cut to the plate's silhouette:
     * the tint marks it, as in [frosted]. Null without a copy that still matches the icon.
     */
    private fun snapshotted(picture: Bitmap, view: View): Bitmap? {
        val snapshot = snapshots[view] ?: return null
        val key = snapshotKey(view)
        if (snapshot.key != key) {
            HookDiagnostics.event(TAG, "SNAPSHOT", "stale (${snapshot.key} -> $key): frost used")
            return null
        }
        val pixels = picture.pixels() ?: return null
        val plate = IconPlate.of(picture) ?: return null
        val w = picture.width
        val h = picture.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(snapshot.bitmap, null, plate.within(w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val glass = out.pixels() ?: return null
        val mark = PlateMark.of(pixels, view.context)
        for (i in pixels.indices) {
            glass[i] = ((mark.coverage(pixels[i]) * (glass[i] ushr 24) + 0.5f).toInt() shl 24) or (glass[i] and 0xFFFFFF)
        }
        out.setPixels(glass, 0, w, 0, 0, w, h)
        HookDiagnostics.applied(TAG, "copy of the live glass on the morph")
        return out
    }

    /**
     * [picture] with a frosted plate under the glyph, close to how the live glass reads at rest.
     * Measured on the X300 over a plain wallpaper: the glass shows it darkened to about 0.6 under
     * the smoky tint, and its edge light is a bright band along the top and bottom edges (white at
     * about 0.46 on the edge, fading over a few pixels) but not the sides. The tint marks the
     * plate, so the frost follows vivo's own silhouette and anti-aliased edge.
     */
    private fun frosted(picture: Bitmap, context: Context): Bitmap? {
        val pixels = picture.pixels() ?: return null
        val w = picture.width
        val h = picture.height
        val mark = PlateMark.of(pixels, context)
        val style = GlassSettings.style(context)
        val (frost, frostAlpha) = frost(style, context.resources.configuration.isNight)
        val rimLight = if (style.highlights) mark.rim(pixels, w, h) else null
        var plate = false
        for (i in pixels.indices) {
            val p = pixels[i]
            val coverage = mark.coverage(p)
            if (coverage <= 0f) continue
            val cover = coverage * frostAlpha
            // Edge light over the frost, under the glyph and the tint.
            val light = (rimLight?.get(i) ?: 0f) * coverage
            val source = (p ushr 24) / 255f
            val under = (cover + light * (1f - cover)) * (1f - source)
            val out = source + under
            fun channel(shift: Int) =
                ((((p shr shift) and 0xff) * source + (255f * light + ((frost shr shift) and 0xff) * cover * (1f - light)) * (1f - source)) / out)
                    .toInt().coerceIn(0, 255)
            pixels[i] = Color.argb((out * 255f + 0.5f).toInt(), channel(16), channel(8), channel(0))
            plate = true
        }
        if (!plate) return null
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
    }

    /** The frost's colour (RGB) and how much it covers. */
    private fun frost(style: GlassStyle, dark: Boolean): Pair<Int, Float> {
        // Under Like Apple the live glass is the shell glass, in the dark theme too: its own mask.
        if (ShellGlass.onLauncher()) return style.apple.home.let { it.color to it.opacity }
        val frost = style.color(if (dark) FROST_DARK else FROST_LIGHT)
        // With the layer blurring behind it, the plate only has to tint like the glass at rest.
        val alpha = when {
            blurRadiusSetter == null -> Color.alpha(frost) / 255f
            dark -> FROST_ALPHA_BLURRED_DARK
            else -> FROST_ALPHA_BLURRED
        }
        return frost to style.opacity(alpha, 0)
    }

    /** Mean alpha from which a copy of the window shows the glass rather than a see-through plate. */
    private const val OPAQUE = 250
    /** Below this the picture has no edges to compare with (see [keep]). */
    private const val MIN_EDGE = 24
    /** Share of the picture's edge step a copy at rest keeps; a blurred one keeps far less. */
    private const val SHARP_SHARE = 0.5f
    /** Dark enough that the blurred backdrop reads at about 0.6 of itself, as through the live glass. */
    private val FROST_DARK = Color.argb(174, 31, 31, 33)
    /** Not measured: light mode keeps a mid grey so the white glyph still reads. */
    private val FROST_LIGHT = Color.argb(150, 112, 112, 118)
    private const val FROST_ALPHA_BLURRED = 0.46f
    private const val FROST_ALPHA_BLURRED_DARK = 0.39f
    /** Pixels on screen, close to the blur of the material at rest. */
    private const val BLUR_RADIUS = 48
}
