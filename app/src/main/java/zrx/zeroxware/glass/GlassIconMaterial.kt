package zrx.zeroxware.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.fieldValue
import zrx.zeroxware.icons.ThemedIcons
import zrx.zeroxware.launcher.LauncherNames

/**
 * Real glass under "glass" themed icons: the live material vivo puts on folder icons (blur of the
 * wallpaper, its own sheen and edge light), applied to the icon view itself and limited to the
 * plate, so the label stays outside it. The bitmap only carries the glyph and a faint rim.
 *
 * FolderIcon (an ItemIcon like app icons) does the same in Ub(): MaterialEffectManager
 * `c9.c.n().C(view, radius, plateRect)` followed by `dm.l.j(view, true)` (G2 style), with the
 * corner radius from `x3.b.b0().R(width, height, spanX, spanY)` so it matches vivo's icon shape.
 *
 * The material belongs to a view, so it does not travel with the icon picture. Dragging draws a
 * snapshot in a drag view, which gets the glass too. Launch / close animations on the X300 morph
 * a copy of the picture in SurfaceFlinger (the floating icon views are not used), see [MorphGlass].
 * The icon in the grid fades its glass out while vivo hides its picture and back in with it, on the
 * thread vivo shows the picture from: the material stays on the view, so it is back in the same
 * frame and keeps the backdrop colour it adapted to. Icons in folder previews get the glass too
 * when [ThemedIcons.SETTING_THEMED_GLASS_FOLDERS] is on.
 */
internal object GlassIconMaterial {
    const val TAG = "GlassIconMaterial"

    /** Glass bitmaps the module rendered, with their plate. */
    private val plates = Collections.synchronizedMap(WeakHashMap<Bitmap, IconPlate>())
    /** Glass icon views; also read from the thread that prepares launch animations. */
    private val bound = weakMap<IconPlate>()
    /** The part of each view the material is on. Read from vivo's animation thread too, see [fade]. */
    private val regions = weakMap<RectF>()
    private val listening = weakViews()
    /** Grid icons whose picture vivo hid for an animation or a drag. */
    private val hidden = weakViews()
    /** Drag views already carrying glass. */
    private val moving = weakViews()
    /** Hidden icons waiting for their picture to come back, see [watchShown]. */
    private val watching = weakViews()

    /** Records the plate of a freshly rendered glass icon, in the bitmap's pixels. */
    fun register(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int) {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        plates[bitmap] = IconPlate(left / w, top / h, right / w, bottom / h)
    }

    /** [bitmap] is vivo's copy of the glass icon [source] (same plate). */
    fun alias(bitmap: Bitmap, source: Bitmap) {
        plates[source]?.let { plates[bitmap] = it }
    }

    /** Called after an icon view bound [bitmap]: glass for the module's glass icons, cleared otherwise. */
    fun bind(view: View, bitmap: Bitmap?) {
        val plate = bitmap?.let { plates[it] }
        if (plate == null && bitmap != null && span(view).let { it.first > 1 || it.second > 1 }) {
            HookDiagnostics.event(TAG, "SPAN_ICON", "${view.javaClass.simpleName} bound ${bitmap.width}x${bitmap.height} without glass")
        }
        if (plate == null || !takesGlass(view)) unbind(view) else attach(view, plate)
    }

    /**
     * Icons in a folder preview: OriginFolderClickIcon resamples the bitmap it gets ([source], one
     * of the module's for glass icons) to the preview cell, so the plate is measured in the drawn copy.
     */
    fun bindFolderPreview(view: View, source: Bitmap?) {
        val plate = source?.let { plates[it] }
        if (plate == null || view !is TextView || !glassInFolders(view)) unbind(view) else attach(view, plate)
    }

    /**
     * Whether [view] will wear vivo's folder glass under its picture ([bind], [bindFolderPreview],
     * [ShellGlass.folderGlass]): ThemedIcons then only marks the plate.
     */
    fun folderGlassUnder(view: View) = takesGlass(view) && ShellGlass.folderGlass(view)

    private fun takesGlass(view: View) = view is TextView && !view.javaClass.name.contains("FolderIcon") &&
        (!view.javaClass.name.endsWith("OriginFolderClickIcon") || glassInFolders(view))

    private fun glassInFolders(view: View) =
        Settings.Global.getInt(view.context.contentResolver, ThemedIcons.SETTING_THEMED_GLASS_FOLDERS, 0) == 1

    private fun unbind(view: View): Unit = onMain(view) {
        if (bound.remove(view) != null) {
            regions.remove(view)
            clear(view)
        }
    }

    private fun attach(view: View, plate: IconPlate) {
        bound[view] = plate
        if (listening.add(view)) {
            view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> update(v) }
        }
        update(view)
        view.post { update(view) }
    }

    /** Hooks for the views that show an icon away from its grid view. */
    fun install(loader: ClassLoader) {
        // setItemIconDrawableAlpha: 0 while the launch animation or a drag shows the picture elsewhere.
        hook(loader, ITEM_ICON, LauncherNames.iconAlpha(loader), INT, BOOLEAN) { param ->
            pictureAlpha(param.thisObject as? View ?: return@hook, param.args[0] as Int)
        }
        hook(loader, ITEM_ICON, "setIsDrawableVisible", BOOLEAN) { param ->
            val view = param.thisObject as? View ?: return@hook
            if (param.args[0] != true) return@hook
            if (view in hidden) fade(view, 1f)
            onMain(view) { show(view) }
        }
        // A launch starts with a touch; until vivo reacts to it the window still shows the icon's
        // glass at rest, which the morph then carries.
        hook(loader, ITEM_ICON, "dispatchTouchEvent", MotionEvent::class.java, before = true) { param ->
            val view = param.thisObject as? View ?: return@hook
            if ((param.args[0] as? MotionEvent)?.actionMasked == MotionEvent.ACTION_DOWN) capture(view)
        }
        hook(loader, "com.bbk.launcher2.ui.dragndrop.j", "onDraw", Canvas::class.java, before = true) { param -> dress(param.thisObject as View) }
        // isNeedIconFill: vivo takes an icon whose edge is under alpha 150 for a small logo, crops
        // the morph picture to its opaque part (for glass icons the glyph) and closes onto that
        // smaller rect, which cuts the plate away. The glass plate is the icon itself.
        hook(loader, LauncherNames.pick(loader, "c1.d", "d1.d", "c1.d"), "G", View::class.java, before = true) { param ->
            val view = param.args[0] as? View ?: return@hook
            if (bound[view] != null) param.result = false
        }
        // BaseNormalIconInfoHelper.getIcon: the picture the launch / close morph flies (IconInfo
        // content), for grid and folder icons alike. It carries only the faint tint: without a
        // plate the glyph would fly bare.
        hook(loader, LauncherNames.pick(loader, "d1.b", "e1.b", "d1.b"), "f", View::class.java) { param ->
            val view = param.args[0] as? View ?: return@hook
            if (bound[view] == null) return@hook
            MorphGlass.onto(param.result as? Bitmap ?: return@hook, view)?.let { param.result = it }
        }
        // IconWindow.updateBuffer uploads the morph picture into the icon layer that SurfaceFlinger flies.
        hook(loader, LauncherNames.iconWindow(loader), LauncherNames.iconWindowUpload(loader), Bitmap::class.java, SurfaceControl::class.java) { param ->
            if (param.args[3] == true) MorphGlass.uploaded(param.args[0] as? Bitmap, param.args[1] as? SurfaceControl ?: return@hook)
        }
    }

    /** vivo set the alpha of the picture of [view]: the glass follows. */
    private fun pictureAlpha(view: View, alpha: Int) {
        if (bound[view] == null) return
        // The close animation ends on vivo's AnimBoostThread, which shows the picture through its
        // RenderNode at once; the glass follows on the same thread, like vivo's own call, since a
        // post to the busy main thread would leave the glyph bare for a few frames. vivo may also
        // step the alpha up; the glass fades along.
        if (alpha != 0 && view in hidden && fade(view, alpha / 255f)) {
            if (alpha >= 255) onMain(view) { show(view) }
            return
        }
        onMain(view) { if (alpha == 0) hide(view) else show(view) }
    }

    private fun capture(view: View) {
        if (bound[view] == null || view in hidden || !view.isAttachedToWindow) return
        val region = regions[view] ?: return HookDiagnostics.event(TAG, "SNAPSHOT", "no plate on ${view.javaClass.simpleName}")
        MorphGlass.capture(view, region)
    }

    /**
     * Glass on a drag view, which draws a snapshot of the grid icon (label hidden) at its own
     * origin. The snapshot is laid out differently for dock and workspace icons, so the plate is
     * measured in it rather than carried over from the grid view.
     */
    private fun dress(dragged: View) {
        if (dragged in moving) return
        val origin = runCatching { dragged.javaClass.getMethod("getOriginView").invoke(dragged) as? View }.getOrNull() ?: return
        if (bound[origin] == null) return
        val snapshot = dragged.fieldValue("mBitmap") as? Bitmap ?: return
        val region = IconPlate.of(snapshot, SNAPSHOT_MIN_ALPHA)?.within(snapshot.width, snapshot.height) ?: return
        val material = material(dragged) ?: return
        if (material.apply(dragged, radius(material, origin, region), region)) moving += dragged
    }

    /**
     * The close animation can hand the picture back without setItemIconDrawableAlpha(255) (it ends
     * on setIsDrawableVisible or the drawable's own alpha), so a hidden icon is also checked until
     * its picture is visible again.
     */
    private fun watchShown(view: View) {
        if (view !in hidden || !watching.add(view)) return
        // Checked when the launcher draws, not on a timer: while an app covers the launcher
        // nothing draws and nothing runs.
        view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (view in hidden) {
                    val visible = view.fieldValue("J") as? Boolean ?: true
                    val icon = (view as? TextView)?.compoundDrawables?.getOrNull(1)
                    if (!visible || (icon?.alpha ?: 255) == 0 || !view.isShown) return true
                    show(view)
                }
                view.viewTreeObserver.removeOnPreDrawListener(this)
                watching -= view
                return true
            }
        })
    }

    private fun onMain(view: View, action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else view.post(action)
    }

    private fun hide(view: View) {
        if (!hidden.add(view)) return
        // Without setMaterialAlpha the material comes off and is built again when shown.
        if (!fade(view, 0f)) {
            regions.remove(view)
            clear(view)
        }
        watchShown(view)
    }

    private fun show(view: View) {
        if (!hidden.remove(view)) return
        fade(view, 1f)
        update(view)
    }

    /** Fades the view's material without rebuilding it; false when it cannot. */
    private fun fade(view: View, alpha: Float): Boolean {
        val setter = viewMethod("setMaterialAlpha", FLOAT) ?: return false
        if (regions[view] == null) return false
        return runCatching { setter.invoke(view, alpha) }
            .onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", "material alpha $alpha", it) }.isSuccess
    }

    private fun hook(
        loader: ClassLoader, className: String, name: String, first: Class<*>, second: Class<*>? = null,
        before: Boolean = false, body: (MethodHookParam) -> Unit
    ) {
        val type = runCatching { Class.forName(className, false, loader) }.getOrElse {
            HookDiagnostics.event(TAG, "NOT_FOUND", className, it)
            return
        }
        val methods = type.declaredMethods.filter {
            it.name == name && !it.isSynthetic && it.parameterTypes.firstOrNull() == first &&
                (second == null || it.parameterTypes.getOrNull(1) == second)
        }
        if (methods.isEmpty()) {
            HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "$className.$name not found")
            return
        }
        methods.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) { if (before) body(param) }
                override fun afterSafe(param: MethodHookParam) { if (!before) body(param) }
            })
        }
    }

    /**
     * Puts the material where the picture's plate is now. On the main thread: vivo binds spanning
     * icons on a worker, where the layout the material requests throws half-way and leaves the page
     * without one.
     */
    private fun update(view: View): Unit = onMain(view) {
        val ours = bound[view] ?: return@onMain
        if (view in hidden) return@onMain
        val region = regionOf(view as? TextView ?: return@onMain, ours) ?: return@onMain
        if (regions[view]?.let { near(it, region) } == true) return@onMain
        val material = material(view) ?: return@onMain
        val (spanX, spanY) = span(view)
        if (spanX > 1 || spanY > 1) HookDiagnostics.event(TAG, "SPAN_ICON", "${spanX}x$spanY ${view.width}x${view.height} region $region")
        if (material.apply(view, radius(material, view, region), region)) {
            regions[view] = region
            viewMethod("setMaterialAlpha", FLOAT)?.let { runCatching { it.invoke(view, 1f) } }
        }
    }

    /**
     * The plate of [view]'s icon, where TextView draws the top compound drawable; [ours] when it
     * cannot be measured. On whole pixels, where vivo's folder plates have their edges: with an
     * edge between two pixels the outer row is half clear and the edge light looks weaker than on a
     * folder beside it.
     */
    private fun regionOf(view: TextView, ours: IconPlate): RectF? {
        val icon = view.compoundDrawables.getOrNull(1) ?: return null
        val width = icon.bounds.width().takeIf { it > 0 } ?: icon.intrinsicWidth
        val height = icon.bounds.height().takeIf { it > 0 } ?: icon.intrinsicHeight
        if (width <= 0 || height <= 0 || view.width <= 0) return null
        val plate = (icon as? BitmapDrawable)?.bitmap?.let { IconPlate.of(it) } ?: ours
        val space = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
        val region = plate.within(width, height)
        region.offset(view.compoundPaddingLeft + (space - width) / 2f, view.paddingTop.toFloat())
        return RectF(
            region.left.roundToInt().toFloat(), region.top.roundToInt().toFloat(),
            region.right.roundToInt().toFloat(), region.bottom.roundToInt().toFloat(),
        )
    }

    private fun near(a: RectF, b: RectF) = abs(a.left - b.left) < 0.5f && abs(a.top - b.top) < 0.5f &&
        abs(a.width() - b.width()) < 0.5f && abs(a.height() - b.height()) < 0.5f

    private fun clear(view: View) {
        material(view)?.clear(view)
    }

    /** vivo's MaterialEffectManager and its helpers, by their obfuscated names. */
    private class Material(
        private val manager: Any, private val apply: Method, private val style: Method, private val clear: Method,
        private val shapes: Any?, private val radius: Method?
    ) {
        fun apply(view: View, radius: Float, region: RectF): Boolean = runCatching {
            apply.invoke(manager, view, radius, region)
            style.invoke(null, view, true)
            HookDiagnostics.applied(TAG, "vivo glass material on ${view.javaClass.simpleName}")
        }.onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", "apply material", it) }.isSuccess

        fun clear(view: View) {
            runCatching { clear.invoke(null, view) }
        }

        /** vivo's own icon corner (px) for an icon of this size and cell span. */
        fun radius(width: Int, height: Int, spanX: Int, spanY: Int): Int? =
            runCatching { radius?.invoke(shapes, width, height, spanX, spanY) as? Int }.getOrNull()
    }

    private var material: Material? = null
    private var materialMissing = false

    private fun material(view: View): Material? {
        material?.let { return it }
        if (materialMissing) return null
        return runCatching {
            val loader = view.javaClass.classLoader
            val manager = Class.forName(LauncherNames.pick(loader, "c9.c", "d9.c", "c9.d"), false, loader)
            val utils = Class.forName(LauncherNames.pick(loader, "dm.l", "dn.l", "bn.l"), false, loader)
            val shapes = LauncherNames.pick(loader, "x3.b", "y3.b", "x3.b")
            Material(
                manager.getMethod("n").invoke(null)!!,
                manager.getMethod(LauncherNames.pick(loader, "C", "D", "D"), View::class.java, FLOAT, RectF::class.java),
                utils.getMethod("j", View::class.java, BOOLEAN),
                utils.getMethod("h", View::class.java),
                runCatching { Class.forName(shapes, false, loader).getMethod("b0").invoke(null) }.getOrNull(),
                runCatching { Class.forName(shapes, false, loader).getMethod("R", INT, INT, INT, INT) }.getOrNull()
            )
        }.onSuccess { material = it }.onFailure {
            materialMissing = true
            HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "MaterialEffectManager / dm.l not found", it)
        }.getOrNull()
    }

    /** Cells the item spans on the grid. */
    private fun span(view: View): Pair<Int, Int> = runCatching {
        val info = view.javaClass.getMethod("getInfo").invoke(view)
        val loader = view.javaClass.classLoader
        val spanX = info?.javaClass?.getMethod(LauncherNames.spanXGetter(loader))?.invoke(info) as? Int ?: 1
        val spanY = info?.javaClass?.getMethod(LauncherNames.spanYGetter(loader))?.invoke(info) as? Int ?: 1
        spanX.coerceAtLeast(1) to spanY.coerceAtLeast(1)
    }.getOrDefault(1 to 1)

    /** vivo's own icon corner for the item's cell span; a typical squircle ratio when unavailable. */
    private fun radius(material: Material, view: View, region: RectF): Float {
        val width = region.width().toInt()
        val height = region.height().toInt()
        val (spanX, spanY) = span(view)
        return material.radius(width, height, spanX, spanY)?.takeIf { it > 0 }?.toFloat() ?: (0.22f * min(width, height))
    }

    private const val ITEM_ICON = "com.bbk.launcher2.icon.ItemIcon"
    /** Drag snapshots may carry a faint drop shadow; the plate tint is well above it. */
    private const val SNAPSHOT_MIN_ALPHA = 20
}
