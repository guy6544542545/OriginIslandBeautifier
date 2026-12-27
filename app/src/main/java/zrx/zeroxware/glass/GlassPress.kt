package zrx.zeroxware.glass

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import java.lang.ref.WeakReference
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics

/**
 * A finger on glass drawn by [GlassShader]: the lens folds within about two frames and lets go
 * over 400 ms, as on iOS (third-party measurements: full fold two frames after the touch, back in
 * 330-460 ms), and the glass swells towards the finger.
 */
internal object GlassPress {
    private const val TAG = GlassStyleHook.FEATURE

    fun install() {
        hook("setPressed", BOOLEAN) { view, args -> (args[0] as? Boolean)?.let { down -> glassUnder(view).forEach { press(it, down) } } }
        // Android hands a pressed view the finger's point for its ripple.
        hook("drawableHotspotChanged", FLOAT, FLOAT) { view, args ->
            hotspot(view, args[0] as? Float ?: return@hook, args[1] as? Float ?: return@hook)
        }
    }

    private fun hook(name: String, vararg types: Class<*>, after: (View, Array<Any?>) -> Unit) {
        runCatching {
            HookBridge.hookMethod(View::class.java.getMethod(name, *types), object : DiagnosticHook(owner = TAG) {
                override fun afterSafe(param: MethodHookParam) {
                    if (GlassShader.active) (param.thisObject as? View)?.let { after(it, param.args) }
                }
            })
        }.onFailure { HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", name, it) }
    }

    /** The glass drawn by [GlassShader] that a touch on [view] is on: the view itself, or a glass background among its children. */
    private fun glassUnder(view: View): List<View> {
        if (GlassCalls.ownGlass(view)) return listOf(view)
        val group = (view as? ViewGroup)?.takeIf { it.childCount <= MOST_CHILDREN } ?: return emptyList()
        return (0 until group.childCount).map(group::getChildAt).filter(GlassCalls::ownGlass)
    }

    private fun hotspot(view: View, x: Float, y: Float) = glassUnder(view).forEach { glass ->
        val dx = if (glass === view) 0 else glass.left
        val dy = if (glass === view) 0 else glass.top
        GlassShader.spot(glass, x - dx, y - dy, GlassSettings.style(glass.context))
    }

    /**
     * The press animation of each glass, kept after it ends: the release starts from its value.
     * The animator reaches its view only weakly, or the entry would keep its own key alive.
     */
    private val holds = weakMap<ValueAnimator>()

    private fun press(view: View, down: Boolean) {
        val style = GlassSettings.style(view.context)
        if (down && style.saver) return
        val from = holds.remove(view)?.let {
            it.cancel()
            it.animatedValue as? Float
        } ?: if (down) 0f else return
        val to = if (down) 1f else 0f
        if (from == to) return
        val target = WeakReference(view)
        val hold = ValueAnimator.ofFloat(from, to).apply {
            duration = if (down) PRESS_IN_MS else PRESS_OUT_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animator -> target.get()?.let { GlassShader.press(it, animator.animatedValue as Float, style) } }
        }
        holds[view] = hold
        hold.start()
    }

    private const val PRESS_IN_MS = 40L
    private const val PRESS_OUT_MS = 400L
    /** A group with more children than this is a list or a page, not a button on a glass background. */
    private const val MOST_CHILDREN = 6
}
