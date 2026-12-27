package zrx.zeroxware.notificationcenter

import android.graphics.Matrix
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import java.lang.reflect.Method
import zrx.zeroxware.core.HookDiagnostics

/** As an animation matrix it hides a view while vivo goes on writing the view's alpha, visibility and translation. */
internal val NOTHING = Matrix().apply { setScale(0f, 0f) }

/**
 * The name of this view's id, looked up in its own resources (vivo's plugin views have theirs).
 * Ids made at run time (`View.generateViewId`, no package byte) have none and are not looked up.
 */
internal fun View.idName(): String? =
    if (id == View.NO_ID || id ushr 24 == 0) null else runCatching { resources.getResourceEntryName(id) }.getOrNull()

/** The first view in this tree whose id has this [name]. */
internal fun View.findNamed(name: String): View? {
    if (idName() == name) return this
    if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).findNamed(name)?.let { return it }
    return null
}

internal fun View.isWithin(root: View): Boolean = generateSequence(this) { it.parent as? View }.any { it === root }

internal fun ViewGroup.place(view: View, index: Int) {
    if (indexOfChild(view) == index) return
    removeView(view)
    addView(view, index)
}

/**
 * This view's place in [root] by layout alone (no translation) into [out], px; false when [root]
 * does not hold it.
 */
internal fun View.placeIn(root: View, out: FloatArray): Boolean {
    var x = 0f
    var y = 0f
    var at = this
    while (at !== root) {
        x += at.left
        y += at.top
        val parent = at.parent as? View ?: return false
        x -= parent.scrollX
        y -= parent.scrollY
        at = parent
    }
    out[0] = x
    out[1] = y
    return true
}

/** Whether ([x], [y]) is in this area or up to [pad] px from it; never for an empty one. */
internal fun RectF.isNear(x: Float, y: Float, pad: Float) =
    !isEmpty && x >= left - pad && x <= right + pad && y >= top - pad && y <= bottom + pad

/** This view, [top] px down [panel], moves and shrinks with it as vivo switches sideways to its control center. */
internal fun View.followSideways(panel: View, top: Float) {
    translationX = panel.translationX
    scaleX = panel.scaleX
    scaleY = panel.scaleY
    pivotX = panel.pivotX
    pivotY = panel.pivotY - top
}

/**
 * SystemUI's windows draw with force dark: light fills of views it does not know (the wallpaper,
 * the clock) would be turned dark. The sheet's views keep their colors.
 */
internal fun View.keepColors() {
    isForceDarkAllowed = false
    // vivo's dark mode recolors views on its own, past force dark: off by its `setNightMode(0)`.
    nightMode?.let { runCatching { it.invoke(this, 0) } }
}

/** [keepColors] for this view and everything under it. */
internal fun View.keepAllColors() {
    keepColors()
    if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).keepAllColors()
}

private val nightMode: Method? by lazy {
    runCatching { View::class.java.getMethod("setNightMode", Int::class.javaPrimitiveType) }
        .also { HookDiagnostics.event(CoverSheet.FEATURE, "NIGHT_MODE", "View.setNightMode ${if (it.isSuccess) "found" else "missing"}") }
        .getOrNull()
}
