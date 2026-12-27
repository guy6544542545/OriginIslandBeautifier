package zrx.zeroxware.notificationcenter

import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import kotlin.math.ceil
import kotlin.math.max
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.requireField

/**
 * Where the notification list stands on the cover sheet ([CoverSheet]).
 *
 * vivo's list starts with the player and the system's own cards (a timer, a screen recording), then
 * its heading ("Notification center"), then the rest. On the sheet the heading is gone from the list
 * altogether (`GONE`): hidden but keeping its room, it would leave a hole between the cards before
 * it and the rest. Whatever comes first starts under the clock, through the list's own top padding
 * (`updateTopPadding`).
 *
 * [BOTTOM] sends the list down, as on the lock screen: a short one stands above the clear all
 * button, a long one starts [REST_SHARE] of the way down and scrolls up to the clock. The room above
 * the first row ([spacer]) is part of the content: vivo's layout runs as if the list were scrolled
 * back by it, the content height gets what it takes to fill the list (`mBottomPadding`), and the
 * scroll range ends with the last row above the button.
 */
internal object SheetList {
    /** The notifications stand at the bottom of the sheet. */
    const val BOTTOM = "zeroxware_cover_sheet_bottom"

    private const val STACK = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout"
    private const val ALGORITHM = "com.vivo.systemui.statusbar.notification.stack.VivoStackScrollAlgorithm"
    private const val AMBIENT = "com.android.systemui.statusbar.notification.stack.AmbientState"
    /** The "Notification center" heading of the list. */
    private const val HEADING = "com.vivo.systemui.statusbar.notification.stack.section.VivoSectionHeaderView"
    /** StatusBarState.SHADE: unlocked. */
    private const val SHADE = 0
    /**
     * Shares of the list's room under the clock: how far down a long list starts; the least room
     * left above a list that still stands whole above the button; from there to a long one the list
     * goes down over this much more content (a row being pulled open never makes it jump).
     */
    private const val REST_SHARE = 0.36f
    private const val LEAST_SHARE = 0.22f
    private const val TURN_SHARE = 0.12f
    /** Between the last row and the clear all button, dp; the button's own room where it was not laid out yet. */
    private const val BUTTON_GAP_DP = 12f
    private const val BUTTON_ROOM_DP = 78f
    /** Without the button ([ClearAllButton]) the last row stands above the navigation handle. */
    private const val NO_BUTTON_DP = 32f
    /** No layout width of the sheet's own: the list has vivo's ([beside]). */
    private const val NO_WIDTH = Int.MIN_VALUE

    /** What [BOTTOM] reads and writes in vivo's list; null on a firmware without it, the switch does nothing there. */
    private class Fields(stack: Class<*>, algorithm: Class<*>, ambientState: Class<*>) {
        val ambient = stack.requireField("mAmbientState")
        val bottomPadding = stack.requireField("mBottomPadding")
        val content = stack.requireField("mIntrinsicContentHeight")
        val introPadding = stack.requireField("mIntrinsicPadding")
        val height = stack.requireField("mMaxLayoutHeight")
        val ime = stack.requireField("mImeInset")
        val clearAll = stack.requireField("mClearAllButton")
        val host = algorithm.requireField("mHostView")
        val scroll = ambientState.requireField("mScrollY")
        val topPadding = ambientState.requireField("mTopPadding")
        val updateContent: Method = stack.diagnosticMethod("updateContentHeight")
        val redraw: Method = stack.diagnosticMethod("requestChildrenUpdate")
    }

    private var barState: () -> Int = { -1 }
    private var updateTopPadding: Method? = null
    private var fields: Fields? = null

    private var list: WeakReference<ViewGroup>? = null
    private var on = false
    /** The first row's place, px from the list's top. */
    private var top = 0
    /** vivo's top padding of the list as it set it last over an unlocked phone. */
    private var basePadding = Float.NaN
    private var heading: WeakReference<View>? = null

    /** [BOTTOM] as it was when the sheet came. */
    private var bottom = false
    /** The lock screen look ([SheetLock]): the lock screen's top padding of vivo's list, in place of [top]. */
    private var padding: (() -> Float?)? = null
    /** [top] is the padding itself, also below vivo's (beside the clock: vivo's landscape padding is for a list under its header). */
    private var exact = false
    /** The rows' middle stands this far down the list, not at its bottom (beside the clock, [show]); NaN: at its bottom. */
    private var middle = Float.NaN
    /** The room above the first row and how far the list scrolls with it, px. */
    private var spacer = 0
    private var range = 0
    /** The content's bottom padding: vivo's own (-1: not known) and the one put in its place. */
    private var baseBottom = -1
    private var putBottom = -1
    /** The list's layout width as vivo set it last and its x shift before [beside]; [NO_WIDTH] while they are vivo's. */
    private var baseWidth = NO_WIDTH
    private var baseShift = 0f
    private var sideWidth = 0
    private var sideCenter = 0f

    fun install(loader: ClassLoader, barState: () -> Int) {
        this.barState = barState
        HookDiagnostics.optional(CoverSheet.FEATURE, "list top padding") {
            val type = HookDiagnostics.findClass(STACK, false, loader)
            val update = type.diagnosticMethod("updateTopPadding", Float::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            updateTopPadding = update
            HookBridge.hookMethod(update, object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val wanted = param.args[0] as? Float ?: return
                    if (list?.get()?.let { it !== param.thisObject } == true) return
                    // Over the lock screen vivo puts its own padding in place of this value.
                    if (barState() == SHADE) basePadding = wanted
                    if (on) param.args[0] = padding?.invoke() ?: if (exact) top.toFloat() else max(wanted, top.toFloat())
                }
            })
        }
        HookDiagnostics.optional(CoverSheet.FEATURE, "list at the bottom") { installBottom(loader) }
    }

    private fun installBottom(loader: ClassLoader) {
        val stackType = HookDiagnostics.findClass(STACK, false, loader)
        val algorithm = HookDiagnostics.findClass(ALGORITHM, false, loader)
        val ambientType = HookDiagnostics.findClass(AMBIENT, false, loader)
        val f = Fields(stackType, algorithm, ambientType)
        val layOut = algorithm.diagnosticMethod("resetViewStates", ambientType, Int::class.javaPrimitiveType)
        val scrollRange = stackType.diagnosticMethod("getScrollRange")
        val position = stackType.diagnosticMethod("getPositionInLinearLayout", View::class.java)

        // The rows' places: from -scrollY down. The list's own scroll stays as it is.
        HookBridge.hookMethod(layOut, object : DiagnosticHook() {
            private var scroll = 0
            private var lent = false

            override fun beforeSafe(param: MethodHookParam) {
                lent = false
                if (spacer <= 0 || !on || !isList(f.host.get(param.thisObject))) return
                val ambient = param.args[0] ?: return
                scroll = f.scroll.getInt(ambient)
                f.scroll.setInt(ambient, scroll - spacer)
                lent = true
            }

            override fun afterSafe(param: MethodHookParam) {
                if (!lent) return
                lent = false
                f.scroll.setInt(param.args[0], scroll)
            }
        })
        HookBridge.hookMethod(f.updateContent, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (on && bottom && isList(param.thisObject)) place(param.thisObject as View)
            }
        })
        HookBridge.hookMethod(scrollRange, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!on || putBottom < 0 || !isList(param.thisObject)) return
                // With the keyboard up the range is vivo's, from the content height.
                if (f.ime.getInt(param.thisObject) == 0) param.result = range
            }
        })
        // Where vivo scrolls to bring a row in (an inline reply).
        HookBridge.hookMethod(position, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (spacer > 0 && on && isList(param.thisObject)) param.result = (param.result as Int) + spacer
            }
        })
        fields = f
    }

    private fun isList(view: Any?) = view != null && list?.get() === view

    /**
     * The sheet comes: [stack]'s first row goes [top] px down (at least, unless [exact]), its
     * heading makes way. In the lock screen look [padding] gives the top padding, and the list is
     * vivo's lock screen list. [middle]: a list shorter than its height has its middle this far
     * down it (as near as it fits), whatever [BOTTOM] says.
     */
    fun show(stack: ViewGroup, top: Int, padding: (() -> Float?)? = null, exact: Boolean = false, middle: Float = Float.NaN) {
        if (list?.get() !== stack) {
            list = WeakReference(stack)
            baseBottom = -1
            putBottom = -1
        }
        on = true
        this.padding = padding
        this.exact = exact
        bottom = fields != null && padding == null && (!middle.isNaN() || SettingCache.on(BOTTOM))
        this.middle = if (bottom) middle else Float.NaN
        this.top = top
        hideHeading(stack)
        pad()
        // Also when the padding stays as it was.
        HookDiagnostics.attempt(CoverSheet.FEATURE, "list at the bottom") { if (bottom) fields?.updateContent?.invoke(stack) }
    }

    /**
     * The landscape sheet with its clock to one side ([CoverSheet.LANDSCAPE]): [stack] stands in
     * the other half, [width] px wide (its cards that less vivo's side paddings), its middle
     * [center] px from the screen's left. vivo's parent (a `ConstraintLayout`) keeps the list in
     * the middle between its constraints at any width, so it is moved from there ([beforeDraw]).
     */
    fun beside(stack: ViewGroup, width: Int, center: Float) {
        val params = stack.layoutParams ?: return
        if (baseWidth == NO_WIDTH) {
            baseWidth = params.width
            baseShift = stack.translationX
        }
        sideWidth = width
        sideCenter = center
        moveBeside(stack)
    }

    private fun moveBeside(stack: View) {
        val params = stack.layoutParams ?: return
        if (params.width != sideWidth) {
            // vivo's own: as it stood before the sheet, or set anew under it (the phone was turned).
            baseWidth = params.width
            params.width = sideWidth
            stack.layoutParams = params
        }
        // Until the new layout runs the list is still as wide as before, its middle where it will stay.
        stack.translationX = sideCenter - (stack.left + stack.right) / 2f
    }

    /** The sheet is gone: the list stands where vivo has it. Its heading comes back with [showHeading]. */
    fun hide() {
        if (!on) return
        on = false
        list?.get()?.takeIf { baseWidth != NO_WIDTH }?.let { stack ->
            // Another width than the sheet's is vivo's already, set since the last draw.
            stack.layoutParams?.takeIf { it.width == sideWidth }?.let {
                it.width = baseWidth
                stack.layoutParams = it
            }
            stack.translationX = baseShift
        }
        baseWidth = NO_WIDTH
        bottom = false
        padding = null
        exact = false
        middle = Float.NaN
        spacer = 0
        range = 0
        val stack = list?.get()
        val f = fields
        if (stack != null && f != null && putBottom >= 0) {
            HookDiagnostics.attempt(CoverSheet.FEATURE, "list at the bottom") {
                if (f.bottomPadding.getInt(stack) == putBottom) f.bottomPadding.setInt(stack, baseBottom)
                f.updateContent.invoke(stack)
                f.redraw.invoke(stack)
            }
        }
        putBottom = -1
        pad()
    }

    /** vivo's own value again, through the hook. */
    private fun pad() {
        val stack = list?.get() ?: return
        if (basePadding.isNaN()) return
        HookDiagnostics.attempt(CoverSheet.FEATURE, "list top padding") { updateTopPadding?.invoke(stack, basePadding, false) }
    }

    /** Before every draw of the shade window while the sheet is on: vivo shows its heading again on its own. */
    fun beforeDraw() {
        val stack = list?.get()?.takeIf { on } ?: return
        hideHeading(stack)
        // vivo may set its own width again (its constraints are applied anew on a resources change).
        if (baseWidth != NO_WIDTH) moveBeside(stack)
        if (bottom) {
            // The clear all button is laid out after the list.
            HookDiagnostics.attempt(CoverSheet.FEATURE, "list at the bottom") { place(stack) }
        }
    }

    /** How far the list is scrolled past its place under the clock, px: the first row is that much above it. */
    fun lift(): Int {
        val stack = list?.get()?.takeIf { on } ?: return 0
        val f = fields ?: return 0
        return runCatching { max(0, f.scroll.getInt(f.ambient.get(stack)) - spacer) }.getOrDefault(0)
    }

    private fun hideHeading(stack: ViewGroup) {
        for (i in 0 until stack.childCount) {
            val child = stack.getChildAt(i)
            if (child.javaClass.name != HEADING) continue
            if (child.visibility != View.GONE) child.visibility = View.GONE
            if (heading?.get() !== child) {
                // Made again (a new theme, font size): the old one is not in the list any more.
                heading?.get()?.visibility = View.VISIBLE
                heading = WeakReference(child)
            }
            break
        }
    }

    fun showHeading() {
        heading?.get()?.visibility = View.VISIBLE
        heading = null
    }

    /**
     * The room above the first row for what the list holds now. vivo's bottom padding becomes what
     * it takes for the content to fill the list: a content shorter than the list makes vivo take the
     * shade for a short one.
     */
    private fun place(stack: View) {
        val f = fields ?: return
        val ambient = f.ambient.get(stack) ?: return
        val set = f.bottomPadding.getInt(stack)
        // Not ours: vivo's own, or vivo read its resources again (font size, density).
        if (putBottom < 0 || set != putBottom) baseBottom = set
        val height = f.height.getInt(stack)
        val area = height - max(f.introPadding.getInt(stack), f.topPadding.getInt(ambient))
        val rows = ceil(f.content.getFloat(stack)).toInt()
        val below = max(baseBottom, below(stack, f.clearAll.get(stack) as? View, height))
        val above = when {
            area <= 0 -> 0
            !middle.isNaN() -> (middle - (height - area) - rows / 2f).toInt().coerceIn(0, max(0, area - rows - below))
            else -> above(area, area - rows - below)
        }
        val scroll = max(0, rows + above + below - area)
        val padding = max(0, area - rows + if (scroll > 0) scroll else -1)
        if (above == spacer && scroll == range && padding == set) return
        spacer = above
        range = scroll
        putBottom = padding
        f.bottomPadding.setInt(stack, padding)
        // Not through this again: the hook does not run within itself.
        f.updateContent.invoke(stack)
        f.redraw.invoke(stack)
    }

    /** The room above the first row of a list that leaves [free] of its [area] (below zero: longer than that), px. */
    private fun above(area: Int, free: Int): Int {
        val least = area * LEAST_SHARE
        if (free >= least) return free
        val rest = area * REST_SHARE
        return (least + (rest - least) * ((least - free) / (area * TURN_SHARE)).coerceAtMost(1f)).toInt()
    }

    /** From the last row of a list that fits (or is scrolled to its end) to the list's bottom, px. */
    private fun below(stack: View, button: View?, height: Int): Int {
        val density = stack.resources.displayMetrics.density
        val gap = (BUTTON_GAP_DP * density).toInt()
        if (ClearAllButton.hidden()) return (NO_BUTTON_DP * density).toInt()
        // Its place by layout: vivo moves and fades it as it comes. The room is kept without it too.
        val top = if (button != null && button.height > 0) layoutTop(button) - layoutTop(stack) else 0
        return if (top > height / 2) max(0, height - top) + gap else (BUTTON_ROOM_DP * density).toInt() + gap
    }

    private fun layoutTop(view: View): Int {
        var y = 0
        var v: View? = view
        while (v != null) {
            y += v.top
            v = v.parent as? View
        }
        return y
    }
}
