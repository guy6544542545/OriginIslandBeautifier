package zrx.zeroxware.notificationcenter

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.core.HookDiagnostics

/**
 * The shade window's touches while the sheet is on. A swipe up on the open sheet that starts off
 * the notifications is the sheet's: past the touch slop vivo gets a cancel (the shade window passes
 * it on to everything it sent the gesture to) and the rest of the gesture moves the sheet. Swipes
 * on the notifications, down or sideways stay vivo's. A touch while the sheet flies up is the
 * sheet's from its start: it catches the sheet. A tap on the clock opens the clock or the calendar.
 */
internal object SheetTouch {
    /** The list's cards: notifications (ExpandableNotificationRow) and the player; swipes on these are the list's. */
    private val CARDS = arrayOf("NotificationRow", "MediaContainer")
    /** vivo's lock screen list: its count pill and its collapse button, in the panel. */
    private val VIVO_BUTTONS = arrayOf("vivo_keyguard_notifi_number_view", "vivo_keyguard_fullshade_collapse")
    /** A swipe up from this close to the bottom edge closes the sheet even over a notification, dp. */
    private const val BOTTOM_ZONE_DP = 64f

    /** A touch on the open sheet that may become a swipe up for the sheet: where it went down. */
    private var from: Pair<Float, Float>? = null
    /** That touch went down on the sheet's time or date: let go there, it opens the clock or the calendar. */
    private var tapOn: ClockPart? = null
    /** The gesture the sheet took stays away from vivo to its end, also once the sheet is gone meanwhile ([reset]). */
    private var swallow = false
    /** The touch went down beside the cards: the x shift that brings it into the list's side ([besideShift]); 0 otherwise. */
    private var beside = 0f
    /** The down time of the last touch the shade window got: the edge monitor ([SheetEdge]) leaves that one alone. */
    var lastDown = 0L
        private set
    private val vivoButtons = HashMap<String, WeakReference<View>>()
    private val actualHeight = HashMap<Class<*>, Method?>()

    /**
     * [event] on its way into the shade [window]: true when it is the sheet's and goes no further,
     * null when it is vivo's as it is. Beside the cards vivo gets a moved copy of it, and its answer
     * is returned.
     */
    fun dispatch(window: View, event: MotionEvent): Boolean? {
        val taken = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(window, event)
            MotionEvent.ACTION_MOVE -> move(window, event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> up(window, event)
            else -> CoverSheet.hasFinger || swallow
        }
        return if (taken) true else if (beside != 0f) shifted(window, event, beside) else null
    }

    /** The sheet is gone; what is left of a gesture it took stays away from vivo. */
    fun reset() {
        from = null
        tapOn = null
        SheetTools.dropPull()
    }

    private fun down(window: View, event: MotionEvent): Boolean {
        CoverSheet.forgetFinger()
        SheetTools.dropPull()
        swallow = false
        beside = 0f
        tapOn = null
        from = null
        lastDown = event.downTime
        if (CoverSheet.catchGoingUp(event.rawY) || SheetTools.down(window, event)) {
            swallow = true
            return true
        }
        if (!CoverSheet.openOrOpening()) return false
        beside = besideShift(event.rawX, event.rawY)
        if (beside == 0f && offCards(event.rawX, event.rawY)) {
            from = event.rawX to event.rawY
            tapOn = CoverSheet.clockPartAt(event.rawX, event.rawY)
        }
        return false
    }

    private fun move(window: View, event: MotionEvent): Boolean {
        if (CoverSheet.hasFinger) {
            SheetTools.track(event)
            CoverSheet.fingerMoves(event.rawY)
            return true
        }
        if (SheetTools.move(window, event) || swallow) return true
        val (x, y) = from ?: return false
        val slop = ViewConfiguration.get(window.context).scaledTouchSlop
        val dx = event.rawX - x
        val dy = event.rawY - y
        if (abs(dx) <= slop && abs(dy) <= slop) return false
        from = null
        tapOn = null
        if (dy >= 0f || abs(dx) >= abs(dy) || !CoverSheet.openOrOpening()) return false
        cancelVivo(window, event)
        swallow = true
        CoverSheet.takeUp(event.rawY)
        return true
    }

    private fun up(window: View, event: MotionEvent): Boolean {
        if (SheetTools.up(window, event)) {
            swallow = false
            return true
        }
        val tap = if (event.actionMasked == MotionEvent.ACTION_UP && from != null) tapOn else null
        from = null
        tapOn = null
        if (tap != null && !CoverSheet.hasFinger && !swallow && CoverSheet.openOrOpening() &&
            event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) {
            // vivo would take it for a tap on its panel's empty space.
            cancelVivo(window, event)
            SheetClock.open(window.context, tap)
            return true
        }
        // The sheet's own cancel to vivo (swallow is set after it) goes on to vivo.
        val taken = swallow || CoverSheet.hasFinger
        swallow = false
        if (CoverSheet.hasFinger) CoverSheet.fingerLeaves(event.rawY)
        return taken
    }

    /** vivo gets a cancel for the touch in [event]: the shade window passes it on to everything it sent the touch to. */
    private fun cancelVivo(window: View, event: MotionEvent) {
        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
        HookDiagnostics.attempt(CoverSheet.FEATURE, "cancel") { window.dispatchTouchEvent(cancel) }
        cancel.recycle()
    }

    /** [event] goes to the shade window's own handling [dx] px further right ([besideShift]); null when it could not. */
    private fun shifted(window: View, event: MotionEvent, dx: Float): Boolean? {
        val moved = MotionEvent.obtain(event).apply { offsetLocation(dx, 0f) }
        // The hook skips its own reentry: the moved copy goes to vivo as it is.
        return HookDiagnostics.attempt(CoverSheet.FEATURE, "touch beside the cards") { window.dispatchTouchEvent(moved) }
            .also { moved.recycle() }
    }

    /** The panel while touches on it are the sheet's to judge: not on its way to the control center. */
    private fun panel(): View? = CoverSheet.panel?.takeIf { !ControlCenter.shown && it.translationX == 0f }

    /** Near the bottom edge (iOS's home bar area). The shade window covers the screen from its top: raw y and the window's y agree. */
    private fun atBottom(panel: View, y: Float) =
        y >= panel.rootView.height - BOTTOM_ZONE_DP * panel.resources.displayMetrics.density

    /**
     * Whether a touch at the raw point misses the notifications: over the clock, below the last
     * card, or near the bottom edge, where a swipe closes the sheet. The gaps between the cards and
     * the margins beside them are the list's: a swipe there scrolls it, as on the cards.
     */
    private fun offCards(x: Float, y: Float): Boolean {
        val panel = panel() ?: return false
        if (CoverSheet.lockLook && onVivoButton(panel, x, y)) return false
        if (atBottom(panel, y)) return true
        val list = CoverSheet.list ?: return true
        val at = IntArray(2)
        list.getLocationOnScreen(at)
        if (x < at[0] || x >= at[0] + list.width) return true
        val cards = shownCards(list) ?: return true
        return y < cards[1] || y >= cards[3]
    }

    /** Whether the raw point is on vivo's count pill or the collapse button of its lock screen list, while it shows. */
    private fun onVivoButton(panel: View, x: Float, y: Float): Boolean {
        val at = IntArray(2)
        return VIVO_BUTTONS.any { name ->
            val known = vivoButtons[name]?.get()?.takeIf { it.isAttachedToWindow && it.isWithin(panel) }
            val button = known ?: panel.findNamed(name)?.also { vivoButtons[name] = WeakReference(it) }
            if (button == null || !button.isShown || button.alpha <= 0.01f || button.width <= 0) return@any false
            button.getLocationOnScreen(at)
            x >= at[0] && x < at[0] + button.width && y >= at[1] && y < at[1] + button.height
        }
    }

    /**
     * Where the cards [list] shows are on screen: the left and right of the widest, the top of the
     * first shown and the bottom of the last (left, top, right, bottom); null with none shown.
     */
    private fun shownCards(list: ViewGroup): IntArray? {
        val at = IntArray(2)
        list.getLocationOnScreen(at)
        val clip = list.clipBounds
        val shownTop = at[1] + (clip?.top ?: 0)
        val shownBottom = at[1] + (clip?.bottom ?: list.height)
        val span = intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i)
            // A row vivo hides (alpha 0: the lock screen list folded into its pill) is no card.
            if (row.visibility != View.VISIBLE || row.alpha <= 0.01f || CARDS.none { it in row.javaClass.name }) continue
            val getter = actualHeight.getOrPut(row.javaClass) { runCatching { row.javaClass.getMethod("getActualHeight") }.getOrNull() }
            val height = getter?.let { runCatching { it.invoke(row) as Int }.getOrNull() } ?: row.height
            row.getLocationOnScreen(at)
            val top = max(at[1], shownTop)
            val bottom = min(at[1] + height, shownBottom)
            if (top >= bottom) continue
            span[0] = min(span[0], at[0])
            span[1] = min(span[1], top)
            span[2] = max(span[2], at[0] + row.width)
            span[3] = max(span[3], bottom)
        }
        return span.takeIf { it[1] < it[3] }
    }

    /**
     * A touch beside the cards, past the list's own side and level with them (the wide margins of
     * a landscape screen, where vivo's list stands in the middle), is the list's, as the margins
     * inside the list are ([offCards]): the x shift that brings it to the middle of the list's side
     * padding. There vivo scrolls the list as from a card and touches no card: a tap is nothing,
     * a sideways swipe dismisses nothing. 0 for any other touch, on vivo's clear all button too,
     * and when the cards reach the list's side.
     */
    private fun besideShift(x: Float, y: Float): Float {
        // Beside the clock the list reaches the screen's edge: the clock's half is the sheet's own.
        if (SheetClock.beside) return 0f
        val panel = panel() ?: return 0f
        if (atBottom(panel, y)) return 0f
        val list = CoverSheet.list ?: return 0f
        val at = IntArray(2)
        list.getLocationOnScreen(at)
        val left = at[0]
        val right = at[0] + list.width
        if (x >= left && x < right) return 0f
        // vivo's clear all cross stands in that margin, level with the cards: its touches are its own.
        if (ClearAllButton.covers(x, y)) return 0f
        val cards = shownCards(list) ?: return 0f
        if (y < cards[1] || y >= cards[3]) return 0f
        val room = if (x < left) cards[0] - left else right - cards[2]
        if (room < 2) return 0f
        return (if (x < left) (left + cards[0]) / 2f else (cards[2] + right) / 2f) - x
    }
}
