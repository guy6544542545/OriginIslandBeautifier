package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import zrx.zeroxware.app.IconPackState
import zrx.zeroxware.app.Keys
import zrx.zeroxware.app.Values
import zrx.zeroxware.app.int

/** An installed ADW / Nova compatible icon pack. */
data class IconPack(val packageName: String, val label: String, val icon: Drawable)

/** A pack has icons for [covered] of the [total] apps the launcher lists. */
data class PackCoverage(val covered: Int, val total: Int)

/** PNGs written to [stage], one per package in [packages], out of [total] tried. */
data class StagedIcons(val converted: Int, val total: Int, val packages: List<String>, val stage: File)

/**
 * The icon screen's work in the app: finding icon packs, estimating what they cover, and drawing
 * whole icon sets (palette tinted or AOSP themed) as PNGs for vivo's theme folder.
 */
class IconConverter(private val context: Context) {
    private val pm = context.packageManager

    fun installedPacks(): List<IconPack> {
        val ids = LinkedHashSet<String>()
        for (action in PACK_ACTIONS) activities(Intent(action)).forEach { ids.add(it.activityInfo.packageName) }
        return ids.mapNotNull { id ->
            runCatching {
                val app = pm.getApplicationInfo(id, 0)
                IconPack(id, pm.getApplicationLabel(app).toString(), pm.getApplicationIcon(app))
            }.getOrNull()
        }.sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    /** What [pack] covers of the installed launcher apps. */
    fun coverage(pack: IconPack): PackCoverage {
        val packContext = context.createPackageContext(pack.packageName, Context.CONTEXT_IGNORE_SECURITY)
        val filtered = IconPackFilter.read(packContext, pack.packageName)?.byPackage.orEmpty()
        val apps = launcherPackages()
        val named = namedDrawables(pack.packageName, filtered.keys)
        return PackCoverage(apps.count { it in filtered || it in named }, apps.size)
    }

    /**
     * Drawables a pack names after packages (`com_example_app`) without listing them in its filter.
     * Platform and support-library leftovers are skipped.
     */
    private fun namedDrawables(packageName: String, listed: Set<String>): Map<String, String> {
        val apk = pm.getApplicationInfo(packageName, 0).sourceDir
        val found = LinkedHashMap<String, String>()
        ZipFile(apk).use { zip ->
            for (entry in zip.entries()) {
                val path = entry.name
                if (!path.startsWith("res/drawable") && !path.startsWith("res/mipmap")) continue
                val file = path.substringAfterLast('/')
                val lower = file.lowercase(Locale.US)
                if (lower.endsWith(".9.png") || listOf(".png", ".webp", ".xml").none(lower::endsWith)) continue
                val name = file.substringBeforeLast('.')
                if (name.startsWith("abc_") || name.startsWith("ic_menu_")) continue
                val target = name.replace('_', '.')
                if (IconPackFilter.isPackageName(target) && target !in listed) found.putIfAbsent(target, name)
            }
        }
        return found
    }

    /** The apps a look's sample is drawn with: ones everybody knows, as far as they are there. */
    private val samples: List<ComponentName> by lazy {
        val apps = launcherPackages()
        (SAMPLES.filter { it in apps } + apps).distinct().mapNotNull { pm.getLaunchIntentForPackage(it)?.component }.take(4)
    }

    /** A few icons in [look], as the settings among [values] and [icons] would have them. */
    fun samples(look: String, values: Values, icons: IconPackState): List<Bitmap> {
        val pack = look.takeIf { it.startsWith(IconLook.PACK) }?.removePrefix(IconLook.PACK)
            ?.let { name -> runCatching { context.createPackageContext(name, Context.CONTEXT_IGNORE_SECURITY) }.getOrNull() }
        val filter = pack?.let { runCatching { IconPackFilter.read(it, it.packageName) }.getOrNull() }
        return samples.mapNotNull { app ->
            runCatching {
                val icon = pm.getActivityIcon(app)
                when (look) {
                    IconLook.THEMED -> onPlate(ThemedIconColors.plate(context)) { glyph(it, app, icon, ThemedIconColors.glyph(context), values) }
                    IconLook.GLASS -> onGlass {
                        when {
                            !IconLook.glassGlyph(values) -> art(it, icon)
                            FluxIcons.GlassStyle.of(values.int(ThemedIcons.SETTING_GLASS_GLYPH, 0))?.let { style -> fluxGlyph(it, app, icon, values, style) } == true -> Unit
                            else -> glyph(it, app, icon, Color.WHITE, values)
                        }
                    }
                    IconLook.FLUX -> FluxIcons.render(context, IconArt.rasterize(icon, SAMPLE_SIZE), app, FluxIcons.Look.of(values))
                    IconLook.AOSP -> {
                        val own = pm.getApplicationIcon(app.packageName)
                        aospIcon(app.packageName, own, icons.aospTint, icons.aospInverted, icons.aospScale, SAMPLE_SIZE)
                    }
                    else -> {
                        val name = filter?.let { it.byComponent[app.flattenToString()] ?: it.byPackage[app.packageName] }
                        IconArt.rasterize(name?.let { IconPackFilter.drawable(pack, pack.packageName, it) } ?: icon, SAMPLE_SIZE)
                    }
                }
            }.getOrNull()
        }
    }

    private fun samplePlate() = FluxOutline.smoothRect(SAMPLE_SIZE.toFloat(), SAMPLE_SIZE.toFloat(), SAMPLE_SIZE * SAMPLE_CORNER)

    private fun onPlate(color: Int, draw: (Canvas) -> Unit): Bitmap = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.clipPath(samplePlate())
        canvas.drawColor(color)
        draw(canvas)
    }

    private fun onGlass(draw: (Canvas) -> Unit): Bitmap = onPlate(SAMPLE_GLASS) { canvas ->
        draw(canvas)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = SAMPLE_SIZE * 0.03f
            color = SAMPLE_RIM
        }
        canvas.drawPath(samplePlate(), rim)
    }

    private fun glyph(canvas: Canvas, app: ComponentName, icon: Drawable, color: Int, values: Values) {
        val key = SystemGlyphs.keyOf(app)
        val twin = SystemGlyphs.googleTwin(context, key)
        val scale = values.int(Keys.MONET_SCALE, 100).coerceIn(ThemedIcons.SCALES_TYPED) / 100f
        ThemedIcons.drawFlat(canvas, twin ?: icon, SAMPLE_SIZE, color, scale, if (twin == null) SystemGlyphs.glyph(context, key) else null)
    }

    /** The app's glyph in white and [style], as glass icons with Flux or iOS glyphs have it ([ThemedIcons.renderGlassFlux]); false when it has none. */
    private fun fluxGlyph(canvas: Canvas, app: ComponentName, icon: Drawable, values: Values, style: FluxIcons.GlassStyle): Boolean {
        val side = SAMPLE_SIZE * values.int(Keys.MONET_SCALE, 100).coerceIn(ThemedIcons.SCALES_TYPED) / 100f
        val picture = IconArt.rasterize(icon, SAMPLE_SIZE)
        val whole = Rect(0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
        val margin = (SAMPLE_SIZE - side) / 2f
        val square = RectF(margin, margin, margin + side, margin + side)
        val glyph = when (style) {
            FluxIcons.GlassStyle.FLUX -> FluxIcons.glassGlyph(context, app, picture, whole, square, Color.WHITE)
            FluxIcons.GlassStyle.IOS -> ClearGlyphs.render(context, app, picture, whole, square)
        } ?: return false
        canvas.drawBitmap(glyph, 0f, 0f, null)
        glyph.recycle()
        return true
    }

    /** The app's own foreground without its background, as glass over untouched icons has it. */
    private fun art(canvas: Canvas, icon: Drawable) {
        val foreground = (icon as? AdaptiveIconDrawable)?.foreground
        if (foreground == null) return canvas.drawBitmap(IconArt.rasterize(icon, SAMPLE_SIZE), 0f, 0f, Paint().apply { alpha = 196 })
        val over = SAMPLE_SIZE / 4
        foreground.setBounds(-over, -over, SAMPLE_SIZE + over, SAMPLE_SIZE + over)
        foreground.draw(canvas)
    }

    fun buildThemed(tint: Int?, inverted: Boolean, scale: Float, progress: (Int, Int) -> Unit): StagedIcons =
        convertAll(progress) { app -> aospIcon(app, iconFor(app), tint, inverted, scale, OUTPUT_SIZE) }

    /**
     * Draws an icon for every launcher app into a fresh staging folder. vivo's dialer is an
     * activity of the contacts app and reads its own file, so it gets the contacts icon drawn
     * again under its key.
     */
    private fun convertAll(progress: (Int, Int) -> Unit, draw: (String) -> Bitmap): StagedIcons {
        val stage = File(context.getExternalFilesDir(null), "staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val apps = launcherPackages().toList()
        val done = ArrayList<String>()
        apps.forEachIndexed { index, app ->
            if (IconPackFilter.isPackageName(app) && save(stage, app) { draw(app) }) done.add(app)
            progress(index + 1, apps.size)
        }
        if (SystemGlyphs.DIALER !in done && save(stage, SystemGlyphs.DIALER) { draw(SystemGlyphs.DIALER) }) done.add(SystemGlyphs.DIALER)
        return StagedIcons(done.size, apps.size, done, stage)
    }

    private fun save(stage: File, name: String, draw: () -> Bitmap): Boolean = runCatching {
        val bitmap = draw()
        File(stage, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }.isSuccess

    /** The dialer key has no package of its own: its picture is the contacts app's. */
    private fun iconFor(key: String): Drawable =
        pm.getApplicationIcon(if (key == SystemGlyphs.DIALER) "com.android.contacts" else key)

    private fun aospIcon(key: String, icon: Drawable, tint: Int?, inverted: Boolean, scale: Float, size: Int): Bitmap {
        val twin = SystemGlyphs.googleTwin(context, key)
        val source = twin ?: IconArt.liftBackdrop(context, icon)
        val glyph = if (twin == null) SystemGlyphs.glyph(context, key) else null
        return ThemedIcons.renderConverted(context, source, size, tint, inverted, scale, glyph)
    }

    @Suppress("DEPRECATION")
    private fun activities(intent: Intent): List<ResolveInfo> = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)

    private fun launcherPackages(): Set<String> =
        activities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)).mapTo(LinkedHashSet()) { it.activityInfo.packageName }

    private companion object {
        val PACK_ACTIONS = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")
        val SAMPLES = listOf("com.android.settings", "com.android.chrome", "com.android.vending", "com.android.camera", "com.vivo.gallery",
            "com.google.android.apps.photos", "com.google.android.youtube", "com.android.contacts", "com.android.mms")
        const val SAMPLE_SIZE = 128
        const val SAMPLE_CORNER = 0.28f
        const val SAMPLE_GLASS = 0x4DFFFFFF
        const val SAMPLE_RIM = 0x80FFFFFF.toInt()
        /** Size of the PNGs vivo's theme folder gets. */
        const val OUTPUT_SIZE = 620
    }
}
