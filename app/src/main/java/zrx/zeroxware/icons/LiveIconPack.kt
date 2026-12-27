package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import java.util.zip.ZipFile

/**
 * The icon pack picked in ZeroXWare, applied live in the launcher process: each launcher icon
 * is swapped for the pack's drawable, then the user's scale and colour adjustments are applied.
 * Apps the pack does not cover can get their own foreground on the pack's mask, or their own
 * icon recoloured in the pack's average colour.
 */
internal class LiveIconPack(private val context: Context) {
    /** Everything read from one pack; replaced when another pack is picked. */
    private class Loaded(
        val packageName: String,
        val context: Context?,
        val filter: IconPackFilter?,
        val mask: Drawable?,
        val color: Int?,
    ) {
        var toldBackground = false
        var toldRecolor = false
    }

    private var loaded: Loaded? = null

    /**
     * The icon of [component] from the picked pack, at the size of the launcher's [original];
     * null to keep the original (no pack picked, or nothing for this app).
     */
    @Synchronized
    fun iconFor(component: ComponentName, original: Bitmap, source: Drawable?): Bitmap? {
        val side = original.width.takeIf { it == original.height && it in 1..2048 } ?: return null
        val picked = setting(SETTING_PACK)?.takeIf { it.isNotBlank() } ?: return null
        val pack = loaded?.takeIf { it.packageName == picked } ?: load(picked).also { loaded = it }
        val packageName = component.packageName
        val icon = fromPack(pack, component, packageName, side)
            ?: fallback(pack, component, packageName, original, source, side)
            ?: return null
        val adjusted = adjust(icon)
        if (adjusted !== icon) icon.recycle()
        return adjusted
    }

    private fun fromPack(pack: Loaded, component: ComponentName?, packageName: String?, side: Int): Bitmap? {
        val packContext = pack.context ?: return null
        val filter = pack.filter
        val candidates = LinkedHashSet<String>()
        component?.let { filter?.byComponent?.get(it.flattenToString())?.let(candidates::add) }
        packageName?.let { filter?.byPackage?.get(it)?.let(candidates::add) }
        component?.let { filter?.byPackage?.get(it.packageName)?.let(candidates::add) }
        packageName?.let { candidates.add(it.replace('.', '_')) }
        component?.let { candidates.add(it.packageName.replace('.', '_')) }
        for (name in candidates) {
            val drawable = IconPackFilter.drawable(packContext, pack.packageName, name) ?: continue
            return draw(drawable, side)
        }
        return null
    }

    private fun fallback(pack: Loaded, component: ComponentName?, packageName: String?, original: Bitmap, source: Drawable?, side: Int): Bitmap? {
        val onMask = flag(SETTING_REPLACE_BACKGROUND)
        val recolor = flag(SETTING_AUTO_RECOLOR)
        if (!onMask && !recolor) return null
        val pm = context.packageManager
        val own = component?.let { runCatching { pm.getActivityIcon(it) }.getOrNull() }
            ?: packageName?.let { runCatching { pm.getApplicationIcon(it) }.getOrNull() }
            ?: source
        if (onMask && pack.mask != null) {
            val front = ((own as? AdaptiveIconDrawable) ?: (source as? AdaptiveIconDrawable))?.takeIf { it.background != null }?.foreground
            if (front != null) {
                onPackMask(front, pack.mask, side)?.let {
                    if (!pack.toldBackground) {
                        pack.toldBackground = true
                        Log.i(TAG, "pack mask under $packageName")
                    }
                    return it
                }
            }
        }
        val color = pack.color
        if (recolor && color != null) {
            val drawn = own?.let { runCatching { draw(it, side) }.getOrNull() }
            val result = runCatching { inPackColor(drawn ?: original, color) }.getOrNull()
            drawn?.recycle()
            if (result != null && !pack.toldRecolor) {
                pack.toldRecolor = true
                Log.i(TAG, "pack colour on $packageName")
            }
            return result
        }
        return null
    }

    private fun load(packageName: String): Loaded {
        val packContext = runCatching { context.createPackageContext(packageName, Context.CONTEXT_IGNORE_SECURITY) }.getOrNull()
            ?: return Loaded(packageName, null, null, null, null)
        val filter = IconPackFilter.read(packContext, packageName)
        val maskName = filter?.maskName?.takeIf { it.matches(RESOURCE_NAME) } ?: "iconmask"
        val mask = if (shipsPng(packageName, maskName)) {
            IconPackFilter.drawable(packContext, packageName, maskName) ?: runCatching {
                packContext.assets.open("$maskName.png").use { BitmapFactory.decodeStream(it) }?.let { BitmapDrawable(packContext.resources, it) }
            }.getOrNull()
        } else null
        // The pack's own colour: the mean of a dozen of its icons.
        val samples = filter?.byPackage?.values.orEmpty().asSequence().distinct()
            .mapNotNull { IconPackFilter.drawable(packContext, packageName, it)?.let(IconArt::averageColor) }
            .take(12).toList()
        val color = samples.takeIf { it.isNotEmpty() }?.let(::meanColor)
        Log.i(TAG, "icon pack $packageName: ${filter?.byComponent?.size ?: 0} components, mask ${mask != null}, colour ${color != null}")
        return Loaded(packageName, packContext, filter, mask, color)
    }

    /** Whether the pack really has a PNG called [name] (in assets or res), not just a resource id. */
    private fun shipsPng(packageName: String, name: String): Boolean {
        val info = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull() ?: return false
        val png = "$name.png"
        val apks = sequenceOf(info.sourceDir) + info.splitSourceDirs.orEmpty().asSequence()
        return apks.any { apk ->
            runCatching {
                ZipFile(apk).use { zip ->
                    zip.getEntry("assets/$png") != null ||
                        zip.entries().asSequence().any { entry -> entry.name.startsWith("res/") && entry.name.substringAfterLast('/') == png }
                }
            }.getOrDefault(false)
        }
    }

    private fun draw(drawable: Drawable, side: Int): Bitmap = IconArt.rasterize(drawable, side)

    /** The app's adaptive foreground cut out by the pack's mask, which also stays as the backdrop. */
    private fun onPackMask(front: Drawable, mask: Drawable, side: Int): Bitmap? = runCatching {
        val shape = draw(mask, side)
        val out = shape.copy(Bitmap.Config.ARGB_8888, true)
        // Adaptive layers are drawn half as large again as the icon they show.
        val bleed = side / 4
        with(Canvas(out)) {
            front.setBounds(-bleed, -bleed, side + bleed, side + bleed)
            front.draw(this)
            drawBitmap(shape, 0f, 0f, Paint().apply {
                isAntiAlias = true
                blendMode = BlendMode.DST_IN
            })
        }
        shape.recycle()
        out
    }.getOrNull()

    /** [icon] in grey, carried onto [color] so that its strongest channel keeps the full range. */
    private fun inPackColor(icon: Bitmap, color: Int): Bitmap {
        val strongest = maxOf(color shr 16 and 0xFF, color shr 8 and 0xFF, color and 0xFF, 1).toFloat()
        return redraw(icon, 1f, chain(GREY, multiply(color, strongest)))
    }

    /** The user's adjustments for pack icons: size, grey, negative, and grey levels carried onto a tint. */
    private fun adjust(icon: Bitmap): Bitmap {
        val scale = int(SETTING_SCALE, 100).coerceIn(SCALE_MIN, SCALE_MAX) / 100f
        val grey = flag(SETTING_MONOCHROME)
        val negative = flag(SETTING_INVERT)
        val tint = int(SETTING_TINT, 0)
        val stages = buildList {
            if (grey || tint != 0) add(GREY)
            if (negative) add(NEGATIVE)
            // White stays light, so details survive the tint.
            if (tint != 0) add(multiply(tint, 255f))
        }
        if (scale == 1f && stages.isEmpty()) return icon
        return runCatching { redraw(icon, scale, chain(*stages.toTypedArray())) }.getOrDefault(icon)
    }

    /** [icon] through [matrix], [scale]d about its centre on a canvas of the same size. */
    private fun redraw(icon: Bitmap, scale: Float, matrix: ColorMatrix): Bitmap {
        val side = icon.width
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        out.density = icon.density
        val inset = side * (1f - scale) / 2f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            isAntiAlias = true
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        Canvas(out).drawBitmap(icon, null, RectF(inset, inset, side - inset, side - inset), paint)
        return out
    }

    // The launcher's settings snapshot, refreshed when one changes: no settings query per icon.
    private fun setting(key: String): String? = IconOptions.of(context)[key]
    private fun int(key: String, default: Int): Int = setting(key)?.trim()?.toIntOrNull() ?: default
    private fun flag(key: String): Boolean = int(key, 0) == 1

    companion object {
        const val SETTING_PACK = "zeroxware_live_icon_pack"
        const val SETTING_AUTO_RECOLOR = "zeroxware_live_pack_recolor"
        const val SETTING_REPLACE_BACKGROUND = "zeroxware_live_pack_background"
        const val SETTING_SCALE = "zeroxware_live_pack_scale"
        const val SETTING_MONOCHROME = "zeroxware_live_pack_monochrome"
        const val SETTING_INVERT = "zeroxware_live_pack_invert"
        const val SETTING_TINT = "zeroxware_live_pack_tint"
        const val SCALE_MIN = 50
        const val SCALE_MAX = 150
        private const val TAG = "ZeroXWare"
        private val RESOURCE_NAME = Regex("[A-Za-z0-9_]+")
        private val GREY = ColorMatrix().apply { setSaturation(0f) }
        /** 255 minus each colour channel; alpha untouched. */
        private val NEGATIVE = ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ))

        /** Each channel times [color]'s, divided by [unit]. */
        private fun multiply(color: Int, unit: Float) = ColorMatrix().apply {
            setScale((color shr 16 and 0xFF) / unit, (color shr 8 and 0xFF) / unit, (color and 0xFF) / unit, 1f)
        }

        /** [stages] one after another. */
        private fun chain(vararg stages: ColorMatrix) = ColorMatrix().apply { stages.forEach(::postConcat) }

        private fun meanColor(colors: List<Int>): Int {
            var red = 0
            var green = 0
            var blue = 0
            for (c in colors) {
                red += c shr 16 and 0xFF
                green += c shr 8 and 0xFF
                blue += c and 0xFF
            }
            return Color.rgb(red / colors.size, green / colors.size, blue / colors.size)
        }
    }
}
