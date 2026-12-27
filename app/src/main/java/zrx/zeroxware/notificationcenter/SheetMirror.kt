package zrx.zeroxware.notificationcenter

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import java.lang.ref.WeakReference

/**
 * Draws vivo's lock screen views ([KeyguardViews]) where they are laid out in the panel
 * ([sources]), moved and faded as they and their parents below the keyguard's gone host are: their
 * window draws none of them.
 */
internal class SheetMirror(context: Context) : View(context) {
    val sources = ArrayList<WeakReference<View>>(2)
    private var root: WeakReference<View>? = null
    private var stamp = 0
    /** Drawn with the top middle of [focus] here, [fit] of its size, in place of where vivo lays it out ([anchor]); NaN: where vivo has it. */
    private var anchorX = Float.NaN
    private var anchorY = 0f
    private var fit = 1f
    private val focus = RectF()
    private val place = FloatArray(2)
    private val screen = IntArray(2)

    init {
        keepColors()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** vivo's glass in the copies is drawn past alpha anyway: no layer for the view's. */
    override fun hasOverlappingRendering() = false

    /** Shows [views], which lie in [panel]. */
    fun set(panel: View, views: List<View>) {
        root = WeakReference(panel)
        sources.clear()
        views.mapTo(sources, ::WeakReference)
        stamp = 0
        anchorX = Float.NaN
        invalidate()
    }

    /**
     * The source is drawn with the top middle of [part] (in the source) at ([x], [y]), [fit]
     * of its size, whatever vivo's own place and moves.
     */
    fun anchor(x: Float, y: Float, fit: Float, part: RectF) {
        anchorX = x
        anchorY = y
        this.fit = fit
        focus.set(part)
        invalidate()
    }

    /**
     * Where this copy draws [target] (a source or a view under one) on screen, into [out], as
     * [onDraw] places it; false when [target] is not drawn here.
     */
    fun onScreen(target: View, out: RectF): Boolean {
        if (!anchorX.isNaN()) return false
        val panel = root?.get() ?: return false
        val host = KeyguardViews.host
        out.set(0f, 0f, target.width.toFloat(), target.height.toFloat())
        var at = target
        while (sources.none { it.get() === at }) {
            if (!at.matrix.isIdentity) at.matrix.mapRect(out)
            out.offset(at.left.toFloat(), at.top.toFloat())
            val parent = at.parent as? View ?: return false
            if (parent === host || parent === panel) return false
            out.offset(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
            at = parent
        }
        if (!at.matrix.isIdentity) at.matrix.mapRect(out)
        if (!placeSource(at, panel)) return false
        getLocationOnScreen(screen)
        out.offset(screen[0] + place[0], screen[1] + place[1])
        return true
    }

    /** Where [source] is drawn in this view into [place]: by its layout in [panel], moved as its parents below the host are. */
    private fun placeSource(source: View, panel: View): Boolean {
        if (!source.placeIn(panel, place)) return false
        place[0] += (panel.left - left).toFloat()
        place[1] += (panel.top - top).toFloat()
        source.upTo(panel) {
            if (it !== source) {
                place[0] += it.translationX
                place[1] += it.translationY
            }
        }
        return true
    }

    /** Whether a source or a parent of it moved, faded or showed since the last call. */
    fun moved(): Boolean {
        val panel = root?.get()
        var hash = 17
        for (ref in sources) ref.get()?.upTo(panel) {
            hash = 31 * hash + it.visibility
            hash = 31 * hash + it.alpha.toBits()
            hash = 31 * hash + it.translationX.toBits()
            hash = 31 * hash + it.translationY.toBits()
            hash = 31 * hash + it.scaleX.toBits()
            hash = 31 * hash + it.scaleY.toBits()
            hash = 31 * hash + it.left + 7 * it.top
        }
        if (hash == stamp) return false
        stamp = hash
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val panel = root?.get() ?: return
        for (ref in sources) {
            val view = ref.get() ?: continue
            if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) continue
            val alpha = shownAlpha(view, panel)
            if (alpha <= 0f || !placeSource(view, panel)) continue
            val saved = canvas.save()
            if (anchorX.isNaN()) {
                canvas.translate(place[0], place[1])
                canvas.concat(view.matrix)
            } else {
                canvas.translate(anchorX - focus.centerX() * fit, anchorY - focus.top * fit)
                canvas.scale(fit, fit)
            }
            if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, view.width.toFloat(), view.height.toFloat(), (255 * alpha).toInt())
            view.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }

    companion object {
        /** [view]'s alpha with its parents' below the gone host and [panel]; 0 when one of them is hidden. */
        fun shownAlpha(view: View, panel: View): Float {
            var alpha = 1f
            view.upTo(panel) {
                if (it.visibility != VISIBLE) return 0f
                alpha *= it.alpha
            }
            return alpha
        }

        /** Calls [action] for this view and its parents below the keyguard's host and [panel]. */
        private inline fun View.upTo(panel: View?, action: (View) -> Unit) {
            val host = KeyguardViews.host
            var at: View? = this
            while (at != null && at !== host && at !== panel) {
                action(at)
                at = at.parent as? View
            }
        }
    }
}
