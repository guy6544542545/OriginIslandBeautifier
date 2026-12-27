package zrx.zeroxware.notificationcenter

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.systemui.LockClockView

/** What a tap on a clock hits: the time or the date. */
internal enum class ClockPart { TIME, DATE }

/** Date size and baseline, gap, time size of the big clock at 100 %, dp; digit height and date cap height in em. */
private const val DATE_DP = 20f
private const val DATE_BASELINE_DP = 60f
private const val TIME_GAP_DP = 12f
private const val TIME_DP = 98f
private const val DIGIT_HEIGHT = 0.72f
private const val DATE_CAP = 0.75f
/** The big clock's date and time keep this far from the screen's sides (or their half's), dp. */
private const val SIDE_DP = 12f

/**
 * Where the sheet's own clock stands and how big it is ([CoverSheet.CLOCK_SCALE]): the big one the
 * pane draws ([BigClock]) or the lock screen's anime one ([LockClockView], a view over the pane).
 * In landscape it may stand in one half of the screen, vivo's lock screen widgets under it
 * ([CoverSheet.LANDSCAPE]). The lock screen look has the lock screen's own clock ([SheetLock]).
 */
internal object SheetClock {
    /** The anime clock: its top, and where the list starts below it, dp; room kept for its date. */
    const val TOP_DP = 42f
    private const val LIST_TOP_DP = 160f
    private const val ANIME_DATE_DP = 26f
    /** Pushed up this far by the list, the clock has faded out, dp; a tap still finds it above half of that. */
    private const val GONE_DP = 110f
    /** A big clock moves the list down by at most this share of the screen. */
    private const val GROWTH_MOST = 0.35f
    /** Beside the list the widgets keep this far from the bottom edge and from their half's sides, dp. */
    const val BOTTOM_DP = 16f
    private const val WIDGETS_SIDE_DP = 8f
    /** Between the clock and the widgets under it, dp; smaller than this share of their size, they are left out. */
    private const val WIDGETS_GAP_DP = 12f
    private const val WIDGETS_LEAST = 0.4f
    /** A tap this close to the time or the date (dp) opens the clock or the calendar. */
    private const val TAP_PAD_DP = 10f
    /** vivo's clock and calendar: a tap on the time and the date opens them. */
    private const val CLOCK_APP = "com.android.BBKClock"
    private const val CALENDAR_APP = "com.bbk.calendar"

    /** The landscape sheet's half for the clock, [CoverSheet.CLOCK_MIDDLE] for none; decided as the sheet comes. */
    var side = CoverSheet.CLOCK_MIDDLE
        private set
    /** The middle of the clock across the holder (and the pane), px; NaN: the middle of the screen. */
    var x = Float.NaN
        private set
    /** Beside the list the clock and the widgets under it come down this far to stand in the middle of the screen's height, px. */
    var y = 0f
        private set
    /** How far the list, scrolled, pushes the clock up, px ([SheetList.lift]). */
    var lift = 0f
        private set
    private var anime: WeakReference<LockClockView>? = null

    val beside get() = side != CoverSheet.CLOCK_MIDDLE

    /** The clock's size, 1 at 100 %. */
    fun scale(): Float =
        SettingCache.int(CoverSheet.CLOCK_SCALE, CoverSheet.CLOCK_SCALE_DEFAULT).coerceIn(CoverSheet.CLOCK_SCALES_TYPED) / 100f

    /** The anime clock's room at 100 %, dp: from its top (below its date) to the list. */
    private fun animeRoom(): Float = LIST_TOP_DP - TOP_DP - if (SettingCache.on(Keys.LOCK_CLOCK_DATE)) ANIME_DATE_DP else 0f

    /**
     * How much further down a clock bigger than 100 % reaches, px: the list moves down by it, but
     * stays on the screen. Of the screen's height, not the panel's: turned sideways the panel is
     * still laid out upright as the sheet comes.
     */
    fun growth(metrics: DisplayMetrics): Int {
        val scale = scale()
        if (scale <= 1f) return 0
        val span = if (SettingCache.on(CoverSheet.ANIME)) animeRoom() else DATE_DP * DATE_CAP + TIME_GAP_DP + TIME_DP * DIGIT_HEIGHT
        return min((scale - 1f) * span * metrics.density, metrics.heightPixels * GROWTH_MOST).toInt()
    }

    /**
     * Places the clock for a sheet that comes over [panel] in its [holder]; [own] false: the sheet
     * has the lock screen's.
     */
    fun prepare(panel: View, holder: ViewGroup, own: Boolean) {
        val metrics = holder.resources.displayMetrics
        side = if (own && CoverSheet.landscape(panel)) SettingCache.int(CoverSheet.LANDSCAPE, CoverSheet.CLOCK_MIDDLE)
            .takeIf { it == CoverSheet.CLOCK_LEFT || it == CoverSheet.CLOCK_RIGHT } ?: CoverSheet.CLOCK_MIDDLE
        else CoverSheet.CLOCK_MIDDLE
        y = 0f
        if (!beside) {
            x = Float.NaN
            placeAnime(panel, holder, own)
            return
        }
        x = metrics.widthPixels * (if (side == CoverSheet.CLOCK_LEFT) 0.25f else 0.75f)
        // vivo's lock screen widgets under the clock, as on an iPad's lock screen held sideways;
        // the clock with them stands in the middle of the screen's height.
        val widgets = SheetLock.widgets(panel)
        val density = metrics.density
        val clockEnd = LIST_TOP_DP * density + growth(metrics)
        val widgetsTop = clockEnd + WIDGETS_GAP_DP * density
        val bottom = metrics.heightPixels - BOTTOM_DP * density
        val fit = widgets?.let {
            min(1f, min((bottom - widgetsTop) / it.height(), (metrics.widthPixels / 2f - 2f * WIDGETS_SIDE_DP * density) / it.width()))
        }?.takeIf { it >= WIDGETS_LEAST } ?: 0f
        val end = if (widgets != null && fit > 0f) widgetsTop + widgets.height() * fit else clockEnd
        y = max(0f, (bottom - end) / 2f)
        placeAnime(panel, holder, own = true)
        if (widgets != null && fit > 0f) SheetLock.aside(panel, holder, x, widgetsTop + y, fit, widgets)
    }

    /**
     * The lock screen's anime clock (with the lock screen's date setting) where the big clock
     * stands, fitted between the top and the list; the pane then draws no clock.
     */
    private fun placeAnime(panel: View, holder: ViewGroup, own: Boolean) {
        if (!own || !SettingCache.on(CoverSheet.ANIME)) {
            anime?.get()?.visibility = View.GONE
            return
        }
        val metrics = holder.resources.displayMetrics
        val clock = anime?.get()?.takeIf { it.parent === holder } ?: runCatching { addAnime(holder) }
            .onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "anime clock", it) }.getOrNull() ?: return
        // The panel cuts the clock off at its view's bottom: past the slider's end the girls reach below it.
        val past = scale() * 100f > CoverSheet.CLOCK_SCALES.last
        val tall = if (past) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        // With the clock to one side the girls stand in the middle of its half.
        val wide = if (beside) metrics.widthPixels / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        val start = if (side == CoverSheet.CLOCK_RIGHT) metrics.widthPixels / 2 else 0
        (clock.layoutParams as? FrameLayout.LayoutParams)?.let {
            if (it.height != tall || it.width != wide || it.leftMargin != start) {
                it.height = tall
                it.width = wide
                it.leftMargin = start
                clock.requestLayout()
            }
        }
        fit(clock)
        clock.translationY = TOP_DP * metrics.density + y - panel.height
        clock.visibility = View.VISIBLE
        holder.place(clock, 1)
    }

    private fun addAnime(holder: ViewGroup): LockClockView {
        anime?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        return LockClockView(holder.context).also { view ->
            view.keepAllColors()
            holder.addView(view, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> fit(v as LockClockView) }
            anime = WeakReference(view)
        }
    }

    /**
     * At 100 % the girls fit between the clock's top (and its date, when shown) and the list; a
     * smaller size fits them into that share of the room, a bigger one grows them past it (the list
     * moves down, [growth]).
     */
    private fun fit(clock: LockClockView) {
        val scale = scale()
        clock.configure(max(scale, 1f), SettingCache.on(Keys.LOCK_CLOCK_DATE))
        clock.fitHeight((animeRoom() * clock.resources.displayMetrics.density * min(scale, 1f)).toInt())
    }

    private fun shownAnime() = anime?.get()?.takeIf { it.visibility == View.VISIBLE }

    /** The anime clock goes with the sheet, [offset] px from its place, [fade] of it left as vivo goes to its control center. */
    fun place(panel: View, offset: Float, fade: Float) {
        val clock = shownAnime() ?: return
        val top = TOP_DP * clock.resources.displayMetrics.density + y
        clock.translationY = top + offset - lift
        clock.followSideways(panel, top)
        clock.alpha = fade * alpha(clock)
    }

    /**
     * The clock goes up with the list scrolled past it, as in iOS, and fades on its way under the
     * status bar; beside the list it stays. True when it moved.
     */
    fun followList(): Boolean {
        val up = if (beside) 0f else SheetList.lift().toFloat()
        if (up == lift) return false
        lift = up
        return true
    }

    /** What is left of the clock on its way up, 0..1. */
    fun alpha(view: View) =
        if (lift <= 0f) 1f else 1f - (lift / (GONE_DP * view.resources.displayMetrics.density)).coerceAtMost(1f)

    /** What of the sheet's clock is at the raw point; null for neither the time nor the date. */
    fun partAt(x: Float, y: Float, pane: SheetPane?): ClockPart? {
        val density = pane?.resources?.displayMetrics?.density ?: return null
        val pad = TAP_PAD_DP * density
        // The lock screen's clock, where vivo has it (the list over it takes the touch itself).
        if (CoverSheet.lockLook) return SheetLock.clockAt(x, y, pad)
        if (lift > GONE_DP * density / 2f) return null
        val at = IntArray(2)
        if (SettingCache.on(CoverSheet.ANIME)) {
            val clock = shownAnime()?.takeIf { it.isAttachedToWindow } ?: return null
            clock.getLocationOnScreen(at)
            val bounds = RectF(0f, 0f, clock.width.toFloat(), clock.height.toFloat()).apply { offset(at[0].toFloat(), at[1].toFloat()) }
            return clock.partAt(x, y, pad, bounds)
        }
        if (!pane.isAttachedToWindow) return null
        pane.getLocationOnScreen(at)
        // The pane draws shifted down by its reach above the screen.
        return pane.clock.partAt(x - at[0], y - at[1] - pane.extra + lift - this.y, pad)
    }

    /** Opens vivo's clock or calendar. */
    fun open(context: Context, part: ClockPart) {
        val name = part.name.lowercase()
        val intent = HookDiagnostics.attempt(CoverSheet.FEATURE, "$name intent") {
            val apps = context.packageManager
            when (part) {
                ClockPart.TIME -> apps.getLaunchIntentForPackage(CLOCK_APP) ?: Intent(AlarmClock.ACTION_SHOW_ALARMS)
                ClockPart.DATE -> apps.getLaunchIntentForPackage(CALENDAR_APP) ?: Intent(Intent.ACTION_VIEW,
                    CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(System.currentTimeMillis().toString()).build())
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return
        SystemUiAccess.start(context, intent, name)
    }

    /** The sheet is gone. */
    fun reset() {
        anime?.get()?.visibility = View.GONE
        side = CoverSheet.CLOCK_MIDDLE
        x = Float.NaN
        y = 0f
    }
}

/**
 * What of the anime clock, on screen at [bounds], is at ([x], [y]) with [pad] px around it: its date
 * above the girls, or the time they hold. The girls stand in the middle of the full-width view.
 */
internal fun LockClockView.partAt(x: Float, y: Float, pad: Float, bounds: RectF): ClockPart? {
    if (x < bounds.left + bounds.width() * 0.1f || x > bounds.right - bounds.width() * 0.1f) return null
    val faceTop = bounds.top + dateHeight
    return when {
        dateHeight > 0f && y >= bounds.top - pad && y < faceTop -> ClockPart.DATE
        y >= faceTop - (if (dateHeight > 0f) 0f else pad) && y < faceTop + faceHeight + pad -> ClockPart.TIME
        else -> null
    }
}

/**
 * The date and the big time under it, where iOS has them: the date under the camera, the time
 * ending above the first notification. Sized by [SheetClock.scale] from the date's top.
 */
internal class BigClock(private val view: View) {
    private val density = view.resources.displayMetrics.density
    private var dateText = ""
    private var timeText = ""
    private var minute = -1L
    /** Where the date and the time were drawn last, in the drawing's coordinates; empty while there is no such clock. */
    private val dateBox = RectF()
    private val timeBox = RectF()
    private val datePaint = paint(weight = 600, blur = 6f, drop = 1f)
    private val timePaint = paint(weight = 700, blur = 10f, drop = 2f).apply { letterSpacing = -0.02f }

    private fun paint(weight: Int, blur: Float, drop: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        setShadowLayer(blur * density, 0f, drop * density, 0x33000000)
    }

    /** Over the clear pane ([clear] 1) the clock is glassy (see-through), over the wallpaper solid; [alpha] of it is left. */
    fun draw(canvas: Canvas, clear: Float, alpha: Float) {
        format()
        val scale = SheetClock.scale()
        datePaint.alpha = (255 * (1f - 0.2f * clear) * alpha).toInt()
        timePaint.alpha = (255 * (1f - 0.3f * clear) * alpha).toInt()
        // A long date or a big clock keeps within the screen, or within its half of it.
        val screen = view.resources.displayMetrics.widthPixels
        val room = screen * (if (SheetClock.x.isNaN()) 1f else 0.5f) - 2f * SIDE_DP * density
        datePaint.fit(dateText, DATE_DP * scale * density, room)
        timePaint.fit(timeText, TIME_DP * scale * density, room)
        val dateBaseline = (DATE_BASELINE_DP - DATE_DP * DATE_CAP * (1f - scale)) * density
        val timeBaseline = dateBaseline + TIME_GAP_DP * scale * density + timePaint.textSize * DIGIT_HEIGHT
        val x = if (SheetClock.x.isNaN()) view.width / 2f else SheetClock.x
        canvas.drawText(dateText, x, dateBaseline, datePaint)
        canvas.drawText(timeText, x, timeBaseline, timePaint)
        val dateHalf = datePaint.measureText(dateText) / 2f
        dateBox.set(x - dateHalf, dateBaseline - datePaint.textSize * DATE_CAP, x + dateHalf, dateBaseline + datePaint.textSize * 0.25f)
        val timeHalf = timePaint.measureText(timeText) / 2f
        timeBox.set(x - timeHalf, timeBaseline - timePaint.textSize * DIGIT_HEIGHT, x + timeHalf, timeBaseline)
    }

    private fun Paint.fit(text: String, size: Float, room: Float) {
        textSize = size
        val width = measureText(text)
        if (width > room) textSize *= room / width
    }

    /** Formatted once a minute: the pane redraws on every step of the wallpaper's fade. */
    private fun format() {
        val current = System.currentTimeMillis() / 60_000L
        if (current == minute) return
        minute = current
        val now = Date()
        val locale = view.resources.configuration.locales[0] ?: Locale.getDefault()
        dateText = DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), now).toString()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        timeText = DateFormat.format(if (DateFormat.is24HourFormat(view.context)) "H:mm" else "h:mm", now).toString()
    }

    /** The language or the time format may have changed: formatted anew at the next draw. */
    fun refresh() {
        minute = -1L
    }

    /** Not drawn: nothing to tap. */
    fun gone() {
        dateBox.setEmpty()
        timeBox.setEmpty()
    }

    fun partAt(x: Float, y: Float, pad: Float): ClockPart? {
        return when {
            dateBox.isNear(x, y, pad) -> ClockPart.DATE
            timeBox.isNear(x, y, pad) -> ClockPart.TIME
            else -> null
        }
    }
}
