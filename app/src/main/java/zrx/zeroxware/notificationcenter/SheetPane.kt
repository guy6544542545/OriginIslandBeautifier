package zrx.zeroxware.notificationcenter

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.isNight

/**
 * The pane of glass, the whole sheet: vivo's glass material ([PaneGlass]) bending and tinting what
 * lies under the shade, with the date and a big clock on it ([BigClock]). Over the wallpaper
 * ([setLook] shown 1) the glass is gone and the clock is solid; going up with the wallpaper kept,
 * the glass comes back over it ([setLook] frost).
 */
internal class SheetPane(context: Context) : View(context) {
    init { keepColors() }

    val clock = BigClock(this)

    private var wall = -1f
    private var frost = 0f
    /** vivo's fade of the panel on its way to the control center, which the whole pane follows. */
    private var faded = 1f
    /**
     * The glass is set up: unseen it is dropped, as vivo's material keeps sampling and blurring
     * at alpha 0, and set up again in the frame it comes back.
     */
    private var glassOn = false
    /** Whether the glass was set up for the dark theme. */
    private var glassNight = false
    private var glassAlpha = 0f

    /**
     * How far the pane reaches above the screen, px (its translation and drawing are shifted by it),
     * so the glass's top edge and corners never come into view.
     */
    var extra = 0
        private set

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        extra = (measuredHeight * ABOVE_SHARE).toInt()
        setMeasuredDimension(measuredWidth, measuredHeight + extra)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Its region is the whole view: set up again for the new size.
        if (glassOn) glass(glassAlpha, force = true)
    }

    /**
     * [shown]: the wallpaper's presence (the glass gives way to it); [frost]: the glass over the
     * kept wallpaper going up; [fade]: vivo's fade of the panel.
     */
    fun setLook(shown: Float, frost: Float, fade: Float) {
        alpha = fade
        if (fade == faded && frost == this.frost && (shown == wall || (abs(shown - wall) < 0.02f && shown > 0f && shown < 1f))) return
        wall = shown
        this.frost = frost
        faded = fade
        glass(max(1f - shown, frost) * fade)
        invalidate()
    }

    /** Shows the glass at [alpha], setting it up when it comes back (or the theme changed), dropping it unseen. */
    private fun glass(alpha: Float, force: Boolean = false) {
        glassAlpha = alpha
        if (alpha <= 0f || width <= 0 || height <= 0) {
            off()
            return
        }
        val night = resources.configuration.isNight
        if (!glassOn || glassNight != night || force) {
            glassOn = PaneGlass.apply(this, CORNER_DP * resources.displayMetrics.density, night)
            glassNight = night
        }
        PaneGlass.alpha(this, alpha)
    }

    /** Drops the glass; the next [setLook] sets it up again. */
    fun off() {
        if (glassOn) {
            PaneGlass.clear(this)
            glassOn = false
        }
        if (visibility != VISIBLE) wall = -1f
    }

    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 50L)
        }
    }

    /** The clock ticks only while the sheet is on screen: the pane stays in the holder, gone, between sheets. */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        removeCallbacks(ticker)
        if (isVisible) post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clock.refresh()
    }

    /** The clock is this pane's: the anime clock is a view over it, the lock screen look has the lock screen's. */
    private fun hasClock() = !CoverSheet.lockLook && !SettingCache.on(CoverSheet.ANIME)

    /** The clock moved with the list ([SheetClock.lift]). */
    fun clockMoved() {
        if (hasClock()) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!hasClock()) {
            clock.gone()
            return
        }
        val left = SheetClock.alpha(this)
        if (left <= 0f) return
        canvas.translate(0f, extra - SheetClock.lift + SheetClock.y)
        clock.draw(canvas, clear = 1f - wall.coerceIn(0f, 1f), alpha = left)
    }

    private companion object {
        /** Rounding of the sheet's bottom corners, close to the display's. */
        const val CORNER_DP = 44f
        /** The pane reaches this share of the screen above it. */
        const val ABOVE_SHARE = 0.06f
    }
}
