package zrx.zeroxware.glass

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import java.lang.reflect.Method
import kotlin.math.roundToInt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics

/**
 * vivo's widgets lay a faint scrim of their own over the glass, under their content: the calendar
 * as its background (1A000000, black at a tenth, at night), the battery (`DevicePowerWidgetLayout`)
 * as a picture the size of the widget (202020 with the picture at a tenth at night, 40FFFFFF by
 * day). Over the shell glass ([ShellGlass]) that makes them a tenth darker (or lighter) than the
 * folders and icons over the same wallpaper; on iOS a widget's own background gives way to the
 * glass. So under the shell glass a faint grey scrim goes from the glass view and every view that
 * fills it; a coloured or solid background stays.
 */
internal object WidgetScrim {
    private const val TAG = GlassStyleHook.FEATURE

    /**
     * Hooks the setters a widget lays its scrim with: one laid again over the shell glass (a new
     * theme, size or blur style) goes again. It is checked a frame later, as vivo sets the
     * picture's alpha right after it.
     */
    fun install() {
        val image = ImageView::class.java
        val setters = listOf(
            image.getMethod("setImageResource", INT),
            image.getMethod("setImageDrawable", Drawable::class.java),
            View::class.java.getMethod("setBackgroundDrawable", Drawable::class.java),
            View::class.java.getMethod("setBackgroundColor", INT),
        )
        setters.forEach { setter ->
            runCatching { HookBridge.hookMethod(setter, Relaid(setter)) }
                .onFailure { HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", setter.name, it) }
        }
    }

    private class Relaid(setter: Method) : DiagnosticHook(owner = TAG) {
        private val picture = setter.declaringClass == ImageView::class.java

        private fun laid(view: View) = if (picture) (view as? ImageView)?.drawable else view.background

        override fun afterSafe(param: MethodHookParam) {
            if (!GlassShader.active) return
            val view = param.thisObject as? View ?: return
            val laid = laid(view)
            if (laid !is ColorDrawable && laid !is GradientDrawable) return
            val glass = glassUnder(view) ?: return
            view.post { if (covers(view, glass)) unscrim(view, laid(view)) }
        }
    }

    /** Takes the scrims off a widget's [glass], once it is laid out. */
    fun clear(glass: View) {
        if (glass.width == 0 || glass.height == 0) return clearLaidOut(glass)
        fun visit(view: View, depth: Int) {
            if (!covers(view, glass)) return
            unscrim(view, view.background)
            if (view is ImageView) unscrim(view, view.drawable)
            if (depth < DEPTH && view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i), depth + 1)
        }
        visit(glass, 0)
    }

    private fun clearLaidOut(glass: View) = glass.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, left: Int, top: Int, right: Int, bottom: Int, oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
            if (v.width == 0 || v.height == 0) return
            v.removeOnLayoutChangeListener(this)
            clear(v)
        }
    })

    /** [view] is [glass] or fills it: a scrim on it lies over the whole widget. */
    private fun covers(view: View, glass: View) = view === glass ||
        glass.width > 0 && glass.height > 0 && view.width >= glass.width * COVER && view.height >= glass.height * COVER

    /** Clears [drawable], [view]'s background or picture, if it is a faint grey scrim (with the view's own alpha). */
    private fun unscrim(view: View, drawable: Drawable?) {
        val color = when (drawable) {
            is ColorDrawable -> drawable.color
            is GradientDrawable -> drawable.color?.defaultColor ?: return
            else -> return
        }
        val own = if (drawable is GradientDrawable) drawable.alpha / 255f else 1f
        val alpha = (Color.alpha(color) * own * view.alpha).roundToInt()
        val channels = listOf(Color.red(color), Color.green(color), Color.blue(color))
        if (alpha == 0 || alpha > MOST_ALPHA || channels.max() - channels.min() > MOST_SPREAD) return
        when (val mutated = drawable.mutate()) {
            is ColorDrawable -> mutated.color = Color.TRANSPARENT
            is GradientDrawable -> mutated.setColor(Color.TRANSPARENT)
        }
        HookDiagnostics.applied(TAG, "scrim ${Integer.toHexString(color)} at $alpha off ${view.javaClass.simpleName}")
    }

    /** The widget's shell glass that [view] is, or lies in a few levels down. */
    private fun glassUnder(view: View): View? {
        var at: View = view
        repeat(DEPTH + 1) {
            if (ShellGlass.onHome(at) && ShellGlass.inWidget(at)) return at
            at = at.parent as? View ?: return null
        }
        return null
    }

    /** A scrim is at most this opaque, and a grey: its channels at most this far apart. */
    private const val MOST_ALPHA = 0x40
    private const val MOST_SPREAD = 16
    /** A view that covers this much of a widget's glass each way lies over the whole widget. */
    private const val COVER = 0.9f
    /** How deep under a widget's glass its scrim may lie (the battery's: glass, layout, picture). */
    private const val DEPTH = 3
}
