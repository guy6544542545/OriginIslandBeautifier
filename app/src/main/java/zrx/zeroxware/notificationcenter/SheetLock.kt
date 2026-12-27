package zrx.zeroxware.notificationcenter

import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.fieldValue
import zrx.zeroxware.core.findField
import zrx.zeroxware.core.requireField
import zrx.zeroxware.systemui.LockClockView

/**
 * The cover sheet as the lock screen of an unlocked iPhone ([SETTING], [CoverSheet]): vivo's own
 * lock screen clock, widget row, torch and camera buttons ([SheetTools]), charging line and
 * notification list ([SheetLockList]).
 *
 * Over an unlocked phone vivo's keyguard views stay in the shade window, laid out, under their host
 * (`vivo_keyguard_host_container`), which is gone ([KeyguardViews]). Showing the host would run
 * vivo's keyguard (its alpha tells the plugin the keyguard shows, its touches unlock), so the sheet
 * never touches it: it draws copies ([SheetMirror]) of the host's views through the public
 * `View.draw(Canvas)`, at their layout places with their own and their parents' moves and alpha
 * below the host. The anime clock is the lock screen's own, inside vivo's clock
 * ([zrx.zeroxware.systemui.LockscreenClockHook]). A tap on the clock's time opens the clock app, on
 * its date the calendar ([clockAt]). A view under a gone host is neither laid out nor drawn by its
 * window: before every frame a copy is drawn again when its view changed, and a view that asked for
 * a layout is laid out in place ([beforeDraw]).
 */
internal object SheetLock {
    const val SETTING = "zeroxware_cover_sheet_lock_screen"
    /** The feature this look's parts log under and are switched off by. */
    const val FEATURE = "SheetLock"

    /** The widgets' glass in their container: the container, its group, a widget's frame, its glass. */
    private const val WIDGET_DEPTH = 3
    /** Parts of the clock fainter than this are not there for a tap. */
    private const val TAP_ALPHA = 0.05f

    /** The sheet is on in this look. */
    var active = false
        private set
    /** Only the widgets are drawn, under the landscape sheet's clock ([aside]). */
    private var aside = false

    private var clockMirror: WeakReference<SheetMirror>? = null
    private var widgetMirror: WeakReference<SheetMirror>? = null
    private var restoreWidgetExposure: (() -> Unit)? = null
    private var bottomMirror: WeakReference<SheetMirror>? = null

    private val tapRect = RectF()
    private val timeArea = RectF()
    private val dateArea = RectF()
    /** The clock style's date was not to be found: dates go by their words (reported once). */
    private var styleUnknown = false

    fun on(): Boolean = SettingCache.on(SETTING)

    /** The copy that draws the quick tool buttons, while it shows. */
    val buttons: SheetMirror? get() = bottomMirror?.get()?.takeIf { active && it.visibility == View.VISIBLE }

    /** The lock screen's carrier label, for the sheet's status bar ([SheetBarClock]). */
    fun carrier(): View? = KeyguardViews.carrier?.takeIf { active && it.isAttachedToWindow }

    /**
     * The sheet comes in this look: finds vivo's keyguard views in [panel], puts the copies into
     * [holder] around it and turns [list] into the lock screen's. False when the keyguard is not
     * there: the sheet is its own then.
     */
    fun prepare(panel: View, holder: ViewGroup, list: ViewGroup?): Boolean {
        if (list == null || !KeyguardViews.find(panel)) {
            HookDiagnostics.event(FEATURE, "NOT_FOUND", "keyguard views or list")
            return false
        }
        val clock = clockMirror?.get() ?: mirror(holder).also { clockMirror = WeakReference(it) }
        val widgets = widgetMirror?.get() ?: mirror(holder).also { widgetMirror = WeakReference(it) }
        val bottom = bottomMirror?.get() ?: mirror(holder).also { bottomMirror = WeakReference(it) }
        clock.set(panel, listOfNotNull(KeyguardViews.time))
        widgets.set(panel, listOfNotNull(KeyguardViews.widgets))
        bottom.set(panel, listOfNotNull(KeyguardViews.tools, KeyguardViews.bottomInfo))
        // Under the panel the clock and the widgets (the rows go over them), above it the buttons.
        below(holder, clock, panel)
        below(holder, widgets, panel)
        above(holder, bottom, panel)
        // The charging line was never laid out under the gone host.
        KeyguardViews.bottomInfo?.let { KeyguardViews.relayout(it, force = true) }
        for (view in arrayOf(clock, widgets, bottom)) view.visibility = View.VISIBLE
        active = true
        shownWidgets()?.let(::exposeWidgets)
        val locked = SheetLockList.lock(list)
        SheetTools.show(holder.context)
        ClearAllButton.sheet(true)
        HookDiagnostics.applied(FEATURE, "lock screen look: widgets=${KeyguardViews.widgets != null} tools=${KeyguardViews.tools != null} " +
            "clock=${KeyguardViews.time != null} list=$locked ${SheetLockList.describe()}")
        return true
    }

    private fun mirror(holder: ViewGroup) = SheetMirror(holder.context).also {
        it.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun below(holder: ViewGroup, view: View, anchor: View) {
        if (view.parent === holder && holder.indexOfChild(view) == holder.indexOfChild(anchor) - 1) return
        (view.parent as? ViewGroup)?.removeView(view)
        holder.addView(view, holder.indexOfChild(anchor))
    }

    private fun above(holder: ViewGroup, view: View, anchor: View) {
        if (view.parent === holder && holder.indexOfChild(view) > holder.indexOfChild(anchor)) return
        (view.parent as? ViewGroup)?.removeView(view)
        holder.addView(view, holder.indexOfChild(anchor) + 1)
    }

    private fun shownWidgets() = KeyguardViews.widgets?.takeIf { it.width > 0 && it.height > 0 && it.visibility == View.VISIBLE }

    /**
     * Drawing the hidden row doesn't tell its providers to resume updates. Feed the same flow
     * as KeyguardWidgetController.checkExposure so vivo debounces short pulls and notifies only
     * the current widgets. On close let vivo recompute visibility, including a handoff to AOD.
     */
    private fun exposeWidgets(source: View) {
        if (restoreWidgetExposure != null) return
        runCatching {
            val controller = source.parent?.fieldValue("keyguardWidgetListener")?.fieldValue("this\$0")
                ?: error("No widget controller for ${source.parent?.javaClass?.name}")
            val check = controller.javaClass.getDeclaredMethod("checkExposure").apply { isAccessible = true }
            val exposed = controller.javaClass.requireField("_isExposed")
            val ref = WeakReference(controller)
            exposed.type.getMethod("setValue", Any::class.java).invoke(exposed.get(controller), true)
            restoreWidgetExposure = { ref.get()?.let { check.invoke(it) } }
            HookDiagnostics.applied(FEATURE, "widget exposure on sheet")
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_FOUND", "widget exposure", it) }
    }

    /**
     * vivo's lock screen widgets for the landscape sheet with its clock to one side
     * ([CoverSheet.LANDSCAPE]): where they lie in their container, px, or null when none is shown.
     * vivo lays them out upright only, as the lock screen stands, in a container with room for
     * more rows than it holds: the sheet places them by the widgets themselves.
     */
    fun widgets(panel: View): RectF? {
        if (active || !KeyguardViews.find(panel)) return null
        val source = shownWidgets() ?: return null
        // Hidden through a parent or by alpha the copy draws nothing: no room is kept for it.
        if (SheetMirror.shownAlpha(source, panel) <= 0f) return null
        // Changed since the lock screen showed last, they wait for a layout the gone host never gives ([beforeDraw]).
        if (source.isAttachedToWindow && source.isLayoutRequested) KeyguardViews.relayout(source)
        val bounds = RectF()
        union(source as? ViewGroup ?: return null, 0f, 0f, WIDGET_DEPTH, bounds)
        return bounds.takeUnless { it.isEmpty }
    }

    /**
     * Adds the shown views [depth] levels under [group] (or the ones without children above
     * that) to [out], in [group]'s coordinates moved by ([x], [y]).
     */
    private fun union(group: ViewGroup, x: Float, y: Float, depth: Int, out: RectF) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width <= 0 || child.height <= 0) continue
            val left = x + child.left - group.scrollX
            val top = y + child.top - group.scrollY
            if (depth <= 1 || child !is ViewGroup || child.childCount == 0) out.union(left, top, left + child.width, top + child.height)
            else union(child, left, top, depth - 1, out)
        }
    }

    /**
     * Draws the widgets ([widgets]: [bounds] in their container) under the landscape sheet's
     * clock: their top middle at ([x], [top]) in [holder], [fit] of their size.
     */
    fun aside(panel: View, holder: ViewGroup, x: Float, top: Float, fit: Float, bounds: RectF) {
        if (active || !KeyguardViews.find(panel)) return
        val source = shownWidgets() ?: return HookDiagnostics.event(FEATURE, "NOT_FOUND", "widgets beside the list")
        val mirror = widgetMirror?.get() ?: mirror(holder).also { widgetMirror = WeakReference(it) }
        mirror.set(panel, listOf(source))
        mirror.anchor(x, top, fit, bounds)
        below(holder, mirror, panel)
        mirror.visibility = View.VISIBLE
        aside = true
        exposeWidgets(source)
        HookDiagnostics.applied(FEATURE, "widgets beside the list: $bounds in ${source.width}x${source.height} fit=$fit top=$top")
    }

    private inline fun eachMirror(action: (SheetMirror) -> Unit) {
        if (active) {
            clockMirror?.get()?.let(action)
            bottomMirror?.get()?.let(action)
        }
        if (active || aside) widgetMirror?.get()?.let(action)
    }

    /** Places the copies for the sheet [offset] px from its place (above the screen while it comes down), [fade] of it left as vivo goes to its control center. */
    fun apply(panel: View, offset: Float, fade: Float) = eachMirror {
        it.translationY = offset
        it.followSideways(panel, offset)
        val shown = if (fade > 0.02f) View.VISIBLE else View.INVISIBLE
        if (it.visibility != shown) it.visibility = shown
        it.alpha = fade
    }

    /**
     * Before every draw of the shade window: a copy is drawn again when its view changed or moved,
     * and a view that asked for a layout (its window lays out nothing under the gone host) is laid
     * out in place.
     */
    fun beforeDraw() = eachMirror { mirror ->
        var changed = mirror.moved()
        for (source in mirror.sources) {
            val view = source.get()?.takeIf { it.isAttachedToWindow } ?: continue
            if (view.isLayoutRequested) {
                KeyguardViews.relayout(view)
                changed = true
            }
            if (view.isDirty) changed = true
        }
        if (changed) mirror.invalidate()
    }

    /**
     * What the copy of vivo's lock screen clock shows at the raw point, [pad] px around it; null for
     * neither the time nor the date. The lock screen's anime clock ([LockClockView]) has its date
     * above the girls. vivo's own clock styles name their date (`TimeComponent.getDateContainer`
     * of `KeyguardOsView.currentComponent`; with the expanded list, the date at the top right);
     * whatever else the style draws is the time.
     */
    fun clockAt(x: Float, y: Float, pad: Float): ClockPart? {
        if (!active) return null
        val mirror = clockMirror?.get()?.takeIf { it.visibility == View.VISIBLE && it.alpha > 0.5f } ?: return null
        val panel = CoverSheet.panel ?: return null
        val container = KeyguardViews.time as? ViewGroup ?: return null
        if (!container.isAttachedToWindow || SheetMirror.shownAlpha(container, panel) <= TAP_ALPHA) return null
        val anime = (0 until container.childCount).firstNotNullOfOrNull { container.getChildAt(it) as? LockClockView }
        if (anime != null && anime.visibility == View.VISIBLE && anime.alpha > TAP_ALPHA && mirror.onScreen(anime, tapRect)) {
            return anime.partAt(x, y, pad, tapRect)
        }
        timeArea.setEmpty()
        dateArea.setEmpty()
        collect(container, dateContainer(container), false, mirror)
        return when {
            dateArea.isNear(x, y, pad) -> ClockPart.DATE
            timeArea.isNear(x, y, pad) -> ClockPart.TIME
            else -> null
        }
    }

    /**
     * Adds what [view] draws on screen to the date area (under [date], or, with no [date] known, a
     * text with words in it) or to the time area. Hidden, faded out, clipped away (the anime clock
     * clips vivo's style to nothing) and empty views are not there.
     */
    private fun collect(view: View, date: View?, inDate: Boolean, mirror: SheetMirror) {
        if (view.visibility != View.VISIBLE || view.alpha <= TAP_ALPHA || view.width <= 0 || view.height <= 0) return
        if (view is LockClockView || view.clipBounds?.isEmpty == true) return
        val dated = inDate || view === date
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i), date, dated, mirror)
            return
        }
        if (view.javaClass == View::class.java && view.background == null) return
        if (!mirror.onScreen(view, tapRect)) return
        val words = date == null && view is TextView && view.text?.any(Char::isLetter) == true
        (if (dated || words) dateArea else timeArea).union(tapRect)
    }

    /** The date of vivo's clock style now on the lock screen: its `KeyguardOsView` holds the style. */
    private fun dateContainer(container: View): View? = runCatching {
        val holder = generateSequence(container.parent as? View) { it.parent as? View }
            .firstOrNull { it.javaClass.findField("currentComponent") != null }
            ?: error("no clock style above ${container.javaClass.name}")
        holder.fieldValue("currentComponent")?.let { it.javaClass.getMethod("getDateContainer").invoke(it) as? View }
    }.onFailure {
        if (!styleUnknown) HookDiagnostics.event(FEATURE, "NOT_FOUND", "lock screen clock date", it)
        styleUnknown = true
    }.getOrNull()

    /** The sheet is gone: the copies are hidden, the list is the shade's again ([barState]: SystemUI's state). */
    fun reset(barState: Int) {
        val restore = restoreWidgetExposure
        restoreWidgetExposure = null
        if (restore != null) runCatching(restore).onFailure {
            HookDiagnostics.event(FEATURE, "ERROR", "restore widget exposure", it)
        }
        eachMirror { it.visibility = View.GONE }
        aside = false
        if (!active) return
        active = false
        SheetTools.hide()
        SheetLockList.unlock(CoverSheet.panel, barState)
        ClearAllButton.sheet(false)
    }
}
