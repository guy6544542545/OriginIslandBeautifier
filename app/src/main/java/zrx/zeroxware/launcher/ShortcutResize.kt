package zrx.zeroxware.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import kotlin.math.min
import kotlin.math.sqrt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.readable

/**
 * Pinned shortcuts that change size like apps (1×1, 2×1, 1×2, 2×2).
 *
 * vivo's icon factory makes an app on the home screen a MorphItemIcon with a MorphIconPresenter
 * (`bd.g.c`): the presenter offers the size button and morphs the icon. A shortcut (`bd.g.A`,
 * info `v3.r`) becomes a plain ShortcutIcon with a plain presenter, which has neither. MorphItemIcon
 * is a ShortcutIcon itself, and in big folders vivo already shows shortcuts as morph icons
 * (OriginFolderClickIcon), so the rest of the launcher takes them. With [SETTING] a shortcut on the
 * home screen is made the app's way instead: morph icon, morph presenter, bound like an app.
 *
 * The big pictures of an app come from its component (theme files, the activity's icon): for a
 * shortcut that is the target app's, Shell's for a Vector shortcut. The hook on `b4.l.j4` gets the
 * shortcut's own picture instead, through vivo's renderer for apps without theme resources
 * (`a4.g.L`, which takes a ready source picture), so the shortcut looks the way such an app does.
 *
 * A shortcut already bigger than 1×1 stays a morph icon with the setting off, so it keeps
 * drawing at its size. Names are those of launcher 17.0.0.422 / 424 ([LauncherNames.G422]); 17.0.0.454
 * ([LauncherNames.G454]) moved ma, N6, o8, j4 to pa, O6, p8, k4. On 17.0.0.473 only the view
 * methods moved again (qa, P6, q8), while the presenter still loads pictures through k4.
 */
internal object ShortcutResize {
    const val SETTING = "zeroxware_shortcut_resize"

    private const val TAG = "ShortcutResize"
    private const val FACTORY = "bd.g"
    private const val SHORTCUT_INFO = "v3.r"
    private const val VIRTUAL_INFO = "v3.t"
    private const val ITEM_INFO = "v3.m"
    private const val MODEL = "com.bbk.launcher2.launcherCommon.mode.e"
    private const val ATTRIBUTES = "com.bbk.launcher2.launcherCommon.mode.a"
    private const val PRESENTER = "b4.l"
    private const val ICON_VIEW = "l8.e"
    private const val VIEW_PRESENTER = "u7.c"
    private const val ITEM_ICON = "com.bbk.launcher2.icon.ItemIcon"
    private const val MORPH_ICON = "com.bbk.launcher2.icon.morph.MorphItemIcon"
    private const val FOLDER_ICON = "com.bbk.launcher2.folder.OriginFolderIcon"
    private const val MORPH_UTILS = "a4.g"
    private const val MORPH_LAYOUT = "morph_app_icon"
    private const val WORKSPACE = -100L
    /** Pinned shortcuts and those of a cloned app. */
    private val TYPES = setOf(40, 41)
    /** Where along the picture's edges its plate is sampled, a share of its side in from it. */
    private const val PLATE_INSET = 0.06f
    /** Opaque enough to be the plate, of 255. */
    private const val OPAQUE = 250
    /** Fewer opaque samples than this along the edges: no plate. */
    private const val PLATE_SAMPLES = 40
    /** The share of samples that must be the plate's colour for the picture to have one. */
    private const val PLATE_SHARE = 0.85f
    /** Colour distance from the plate (RGB) under which a pixel is the plate, and over which it is all logo. */
    private const val KEY_LOW = 14f
    private const val KEY_HIGH = 48f

    /** What a home screen shortcut is made of, found once. */
    private class Parts(
        val shortcut: Class<*>,
        val virtual: Class<*>?,
        val presenter: Constructor<*>,
        val prepare: Method,
        val setPresenter: Method,
        val attach: Method,
        val bind: Method,
        val morph: Method,
        val finish: Method,
        val attributes: Method,
        val show: Method,
        val container: Method,
        val itemType: Method,
        val spanX: Method,
        val spanY: Method,
        val render: Method,
    )

    @Volatile private var parts: Parts? = null
    @Volatile private var layout = 0

    fun install(loader: ClassLoader) {
        if (!LauncherNames.since422(loader)) {
            val generation = LauncherNames.generation(loader)
            HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "launcher generation $generation, names known for 17.0.0.422+")
            return
        }
        fun name(g422: String, g454: String, g473: String = g454) = LauncherNames.pick(loader, g422, g422, g422, g454, g473)
        fun type(name: String) = HookDiagnostics.findClass(name, false, loader)
        val shortcut = type(SHORTCUT_INFO)
        val model = type(MODEL)
        val attributes = type(ATTRIBUTES)
        val item = type(ITEM_INFO)
        val itemIcon = type(ITEM_ICON)
        val morphIcon = type(MORPH_ICON)
        val factory = type(FACTORY)
        val presenter = type(PRESENTER)
        val viewPresenter = type(VIEW_PRESENTER)
        val utils = type(MORPH_UTILS)
        val bool = Boolean::class.javaPrimitiveType!!
        val int = Int::class.javaPrimitiveType!!
        val built = Parts(
            shortcut = shortcut,
            virtual = runCatching { type(VIRTUAL_INFO) }.getOrNull(),
            presenter = presenter.getDeclaredConstructor(Context::class.java, type(ICON_VIEW)).apply { isAccessible = true },
            prepare = factory.diagnosticMethod("S", model).apply { isAccessible = true },
            setPresenter = itemIcon.diagnosticMethod("setPresenter", viewPresenter),
            attach = item.diagnosticMethod("t4", viewPresenter),
            bind = presenter.getMethod("j3", model, bool),
            morph = morphIcon.diagnosticMethod(name("ma", "pa", "qa"), model, attributes, bool),
            finish = itemIcon.diagnosticMethod(name("N6", "O6", "P6")),
            attributes = item.diagnosticMethod("U4"),
            show = itemIcon.diagnosticMethod(name("o8", "p8", "q8"), attributes),
            container = item.diagnosticMethod("b"),
            itemType = item.diagnosticMethod("getItemType"),
            spanX = item.diagnosticMethod(LauncherNames.spanXGetter(loader)),
            spanY = item.diagnosticMethod(LauncherNames.spanYGetter(loader)),
            render = utils.diagnosticMethod("L", model, String::class.java, String::class.java, int, int, bool, Bitmap::class.java),
        )
        require(built.container.returnType == Long::class.javaPrimitiveType) { "container getter returns ${built.container.returnType}" }
        parts = built

        val create = factory.diagnosticMethod("A", shortcut, bool, type(FOLDER_ICON))
        HookBridge.hookMethod(create, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val info = param.args[0] ?: return
                if (param.args[2] != null) return
                val view = morphView(built, info, param.args[1] as? Boolean ?: false) ?: return
                param.result = view
            }
        })
        val load = presenter.diagnosticMethod(name("j4", "k4"), model, bool, String::class.java, String::class.java, int, int, int, int, int)
        HookBridge.hookMethod(load, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val info = param.args[0] ?: return
                if (!built.shortcut.isInstance(info) || built.virtual?.isInstance(info) == true) return
                val spanX = param.args[4] as Int
                val spanY = param.args[5] as Int
                if (spanX == 1 && spanY == 1) return
                val source = picture(built, info) ?: return
                // vivo's renderer sizes the picture for the cell and works out the card's colour; its
                // picture is the shortcut's cut into a circle, which shows on the card (and the glass
                // takes it for part of the glyph). The shortcut goes on the card without its plate instead.
                val circle = built.render.invoke(null, info, param.args[2], param.args[3], spanX, spanY, false, source) as? Bitmap ?: return
                val bitmap = withoutPlate(source, circle.width, circle.height) ?: circle
                param.result = bitmap
                val shape = if (bitmap === circle) "in vivo's circle" else "without its plate"
                HookDiagnostics.applied(TAG, "shortcut picture ${spanX}x$spanY $shape")
            }
        })
        HookDiagnostics.applied(TAG, "shortcut factory $FACTORY.A, morph picture $PRESENTER.${load.name}")
    }

    /**
     * The shortcut as a morph icon, bound the way `bd.g.c` binds an app; null leaves it to vivo
     * (not on the home screen, not a pinned shortcut, the setting off and the shortcut 1×1).
     */
    private fun morphView(parts: Parts, info: Any, bound: Boolean): View? {
        if (parts.virtual?.isInstance(info) == true) return null
        if (parts.container.invoke(info) as Long != WORKSPACE) return null
        if (parts.itemType.invoke(info) as Int !in TYPES) return null
        val big = (parts.spanX.invoke(info) as Int) > 1 || (parts.spanY.invoke(info) as Int) > 1
        if (!big && !SettingCache.on(SETTING)) return null
        val context = HookDiagnostics.currentApplication() ?: return null
        val id = layout.takeIf { it != 0 }
            ?: context.resources.getIdentifier(MORPH_LAYOUT, "layout", context.packageName).also { layout = it }
        if (id == 0) {
            HookDiagnostics.event(TAG, "NOT_FOUND", "layout $MORPH_LAYOUT")
            return null
        }
        val view = LayoutInflater.from(context).inflate(id, null)
        val presenter = parts.presenter.newInstance(context, view)
        parts.setPresenter.invoke(view, presenter)
        parts.attach.invoke(info, presenter)
        parts.prepare.invoke(null, info)
        parts.bind.invoke(presenter, info, bound)
        val attributes = parts.attributes.invoke(info)
        parts.morph.invoke(view, info, attributes, bound)
        parts.finish.invoke(view)
        view.isClickable = true
        view.isLongClickable = true
        (view as? View.OnClickListener)?.let(view::setOnClickListener)
        val title = runCatching { attributes?.javaClass?.getMethod("getTitle")?.invoke(attributes) as? String }.getOrNull()
        if (title != null) view.contentDescription = title
        parts.show.invoke(view, attributes)
        HookDiagnostics.applied(TAG, "shortcut made a morph icon")
        return view
    }

    /**
     * [source] at [width]×[height] with its plate taken away: a pinned shortcut's picture is its icon
     * on a plate of one colour (Vector's statue on near black), which comes out clear here, softly
     * at the logo's edge. A picture without a plate of one colour stays as it is (null on failure).
     */
    private fun withoutPlate(source: Bitmap, width: Int, height: Int): Bitmap? =
        HookDiagnostics.attempt(TAG, "shortcut picture without its plate") {
            val readable = source.readable()!!
            val scaled = Bitmap.createScaledBitmap(readable, width, height, true)
            val bitmap = if (scaled.isMutable && scaled !== readable) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true)
            if (readable !== source) readable.recycle()
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val plate = plateColour(pixels, width, height) ?: return@attempt bitmap
            for (i in pixels.indices) {
                val c = pixels[i]
                val alpha = c ushr 24
                if (alpha == 0) continue
                val keep = ((distance(c, plate) - KEY_LOW) / (KEY_HIGH - KEY_LOW)).coerceIn(0f, 1f)
                pixels[i] = ((alpha * keep).toInt() shl 24) or (c and 0xFFFFFF)
            }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            bitmap
        }

    /**
     * The plate's colour: what lies along the picture's edges a little inside (the middle of each
     * side, clear of the rounded corners), when nearly all of it is one colour; null otherwise.
     */
    private fun plateColour(pixels: IntArray, width: Int, height: Int): Int? {
        val inset = (min(width, height) * PLATE_INSET).toInt().coerceAtLeast(1)
        val samples = ArrayList<Int>()
        fun take(x: Int, y: Int) {
            val c = pixels[y * width + x]
            if (c ushr 24 >= OPAQUE) samples += c
        }
        for (x in width / 5 until width - width / 5) {
            take(x, inset)
            take(x, height - 1 - inset)
        }
        for (y in height / 5 until height - height / 5) {
            take(inset, y)
            take(width - 1 - inset, y)
        }
        if (samples.size < PLATE_SAMPLES) return null
        fun median(shift: Int) = samples.map { it shr shift and 0xFF }.sorted()[samples.size / 2]
        val plate = (0xFF shl 24) or (median(16) shl 16) or (median(8) shl 8) or median(0)
        val alike = samples.count { distance(it, plate) <= KEY_LOW }
        return plate.takeIf { alike >= samples.size * PLATE_SHARE }
    }

    /** Distance of two colours in RGB, 0..441. */
    private fun distance(a: Int, b: Int): Float {
        val r = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
        val g = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
        val bl = (a and 0xFF) - (b and 0xFF)
        return sqrt((r * r + g * g + bl * bl).toFloat())
    }

    /** The shortcut's own picture, as stored by the launcher. */
    private fun picture(parts: Parts, info: Any): Bitmap? {
        val attributes = parts.attributes.invoke(info) ?: return null
        val drawable = runCatching { attributes.javaClass.getMethod("getOriginIconDrawable").invoke(attributes) as? Drawable }
            .onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", "getOriginIconDrawable", it) }
            .getOrNull() ?: return null
        (drawable as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }?.let { return it }
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            val bounds = drawable.copyBounds()
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(bitmap))
            drawable.bounds = bounds
        }
    }
}
