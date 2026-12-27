package zrx.zeroxware.applaunch

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.hardware.HardwareBuffer
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.allFields

/** The picture of the icon a transition flies from or to. */
internal object IconPicture {
    /** How far vivo's picture may be off the icon's proportions before it counts as filled ([ownPart]). */
    private const val FILL_SLACK = 3f
    private const val FILL_SHARE = 0.03f
    /** A circle's inset along the diagonal of its corner, per unit of radius (1 - 1/sqrt 2). */
    private const val DIAGONAL_INSET = 0.2929f

    /**
     * The picture vivo's icon over the window ([VivoTransition.iconData]) shows: its buffer when it
     * sends one, else the launcher's floating icon view, which SurfaceFlinger draws by its drawing
     * id (the data's long fields).
     */
    fun of(data: Any?, activity: Activity): Bitmap? = runCatching {
        data ?: return null
        val fields = data.javaClass.allFields().toList()
        fields.firstOrNull { it.type.name == "android.graphics.GraphicBuffer" }
            ?.let { f ->
                f.isAccessible = true
                f.get(data)
            }
            ?.let { graphic -> copyOf(graphic) }
            ?.let { return it }
        val ids = fields.filter { it.type == Long::class.javaPrimitiveType }.mapNotNull { f ->
            f.isAccessible = true
            f.getLong(data).takeIf { it != Long.MIN_VALUE && it != 0L && it != -1L }
        }.toSet()
        if (ids.isEmpty()) return null
        findView(activity.window.decorView) { it.uniqueDrawingId in ids }?.let(::draw)
    }.getOrNull()

    /** A software copy of a GraphicBuffer. */
    private fun copyOf(graphic: Any): Bitmap? {
        val buffer = HardwareBuffer::class.java.getMethod("createFromGraphicBuffer", graphic.javaClass).invoke(null, graphic) as? HardwareBuffer
        return buffer?.use { Bitmap.wrapHardwareBuffer(it, null)?.let { hw -> hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() } } }
    }

    private fun findView(view: View, match: (View) -> Boolean): View? {
        if (match(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findView(view.getChildAt(i), match)?.let { return it }
        return null
    }

    private fun draw(view: View): Bitmap? {
        val image = view as? ImageView ?: findView(view) { it is ImageView && it.drawable != null } as? ImageView
        val drawable = image?.drawable
        if (drawable is BitmapDrawable && drawable.bitmap != null) return drawable.bitmap
        val source: View = image ?: view
        val w = if (drawable != null && drawable.intrinsicWidth > 0) drawable.intrinsicWidth else source.width
        val h = if (drawable != null && drawable.intrinsicHeight > 0) drawable.intrinsicHeight else source.height
        if (w <= 0 || h <= 0) return null
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (drawable != null) {
            val old = Rect(drawable.bounds)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            drawable.bounds = old
        } else {
            source.draw(canvas)
        }
        return bitmap
    }

    /**
     * The icon's own part of vivo's picture, in the proportions of [icon]. Unless glass binds the
     * icon ([zrx.zeroxware.glass.GlassIconMaterial] turns the fill off), the launcher fills the
     * picture out to the screen's proportions for SurfaceFlinger (`IconControllerUtils`
     * getFilledBitmap, `c1.d.a`), which crops it as the window's proportions go: the icon at the top
     * and its plate's last row stretched below it, 203×441 for a 203 px icon (an icon taller than
     * the screen's proportions is widened about its middle instead). Drawn whole in the icon's
     * proportions, as the genie draws it, such a picture is squashed to half its height.
     */
    fun ownPart(bitmap: Bitmap, icon: RectF): Bitmap {
        if (bitmap.isRecycled || icon.width() <= 0f || icon.height() <= 0f) return bitmap
        val w = bitmap.width
        val h = bitmap.height
        val aspect = icon.height() / icon.width()
        val ownH = (w * aspect).toInt().coerceIn(1, h)
        val ownW = (h / aspect).toInt().coerceIn(1, w)
        fun filled(full: Int, own: Int) = full - own > max(FILL_SLACK, full * FILL_SHARE)
        return runCatching {
            when {
                filled(h, ownH) -> Bitmap.createBitmap(bitmap, 0, 0, w, ownH)
                filled(w, ownW) -> Bitmap.createBitmap(bitmap, (w - ownW) / 2, 0, ownW, h)
                else -> bitmap
            }
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "icon picture ${w}x$h in ${icon.toShortString()}: $it") }
            .getOrDefault(bitmap)
    }

    /**
     * The corner of an icon picture (px of the picture): the radius of a circle cutting the corner
     * as deep along the diagonal, measured from the plate's edges in its alpha.
     */
    fun corner(bitmap: Bitmap): Float? = runCatching {
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return null
        val w = bitmap.width
        val h = bitmap.height
        fun solid(x: Int, y: Int) = Color.alpha(bitmap.getPixel(x, y)) >= 128
        val left = (0 until w / 2).firstOrNull { solid(it, h / 2) } ?: return null
        val top = (0 until h / 2).firstOrNull { solid(w / 2, it) } ?: return null
        val inset = (0 until min(w, h) / 2).firstOrNull { solid(left + it, top + it) } ?: return null
        (inset / DIAGONAL_INSET).takeIf { it > 0f }
    }.getOrNull()
}
