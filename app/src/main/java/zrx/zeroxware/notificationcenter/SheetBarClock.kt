package zrx.zeroxware.notificationcenter

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import zrx.zeroxware.core.HookDiagnostics

/**
 * The status bar's time stays on top of the sheet, as iOS keeps its status bar over the cover
 * sheet. vivo hides its status bar clock (alpha 0) while a copy of it (`fake_bar_clock`) flies
 * into its panel's header, and the sheet hides that copy ([SheetTitles]). The status bar itself
 * lies under the shade's window, behind the pane's glass and the cards, so its clock is drawn again
 * in the shade window's overlay (over everything in it), where the status bar has it and in its
 * look. It is drawn again whenever the status bar draws (the minute changed, the tint changed),
 * and kept until vivo shows its own clock again once the sheet is gone. When the Origin Island
 * hides the clock, it is not drawn.
 */
internal object SheetBarClock {
    /** Holds the status bar's clock (`mClock`), the one vivo hides while its copy flies. */
    private const val SPLIT_STATUS_BAR = "com.vivo.systemui.splitQsStatusBar.VivoSplitQsStatusBarController"
    /** The Origin Island hides the status bar clock on its own (`mStatusBarHideForIsland`). */
    private const val ISLAND_POLICY = "com.vivo.systemui.statusbar.island.StatusIslandPolicy"
    /** The status bar's notification icons, which the lock screen's status bar has not. */
    private const val ICON_AREA = "notification_icon_area"
    /** The clock is drawn over the sheet until vivo shows its own again, at most this long after the sheet, ms. */
    private const val BACK_MS = 600L

    private var clock: WeakReference<View>? = null
    /** The shade window's root, whose overlay holds the copy. */
    private var root: WeakReference<ViewGroup>? = null
    /** The status bar's root, watched for its draws. */
    private var bar: WeakReference<View>? = null
    private var island: Any? = null
    private var islandHides: Field? = null
    private var alpha = 1f
    private var until = 0L
    /** The lock screen look's share of the status bar, 0..1: its carrier label comes in place of the time ([lock]). */
    private var share = 0f
    /** The lock screen's carrier label (in vivo's hidden keyguard header). */
    private var carrier: WeakReference<View>? = null
    /** The status bar's notification icons and its clock, hidden in the lock screen look. */
    private var icons: WeakReference<View>? = null
    private var hiddenClock: WeakReference<View>? = null
    private val at = IntArray(2)
    private val origin = IntArray(2)
    private val place = FloatArray(2)

    private val copy = object : Drawable() {
        override fun draw(canvas: Canvas) = paint(canvas)
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    private val redraw = Runnable { copy.invalidateSelf() }
    /** The status bar drew: the copy draws again, after it (not from inside its draw). */
    private val barDrew = ViewTreeObserver.OnDrawListener {
        root?.get()?.let {
            it.removeCallbacks(redraw)
            it.post(redraw)
        }
    }
    /** Gone once vivo shows its own clock again (or after [BACK_MS]), unless a new sheet came. */
    private val back = object : Runnable {
        override fun run() {
            if (CoverSheet.showing) return
            val own = clock?.get()
            if (own == null || own.alpha >= 1f || !own.isShown || SystemClock.uptimeMillis() >= until) detach()
            else root?.get()?.postDelayed(this, 16L)
        }
    }

    /** A sheet comes over [shade]; [lock]: in the lock screen look. */
    fun show(shade: View, lock: Boolean) {
        val shadeRoot = shade.rootView as? ViewGroup ?: return
        val own = HookDiagnostics.optional(CoverSheet.FEATURE, "status bar clock") {
            SystemUiAccess.dependency(SPLIT_STATUS_BAR)?.let { it.javaClass.getField("mClock").get(it) as? View }
        }
        if (own == null) {
            detach()
            return
        }
        clock = WeakReference(own)
        if (root?.get() !== shadeRoot) {
            detach()
            shadeRoot.overlay.add(copy)
            root = WeakReference(shadeRoot)
        }
        shadeRoot.removeCallbacks(back)
        copy.setBounds(0, 0, shadeRoot.width, shadeRoot.height)
        val barRoot = own.rootView
        if (bar?.get() !== barRoot) {
            unwatch()
            barRoot.viewTreeObserver.addOnDrawListener(barDrew)
            bar = WeakReference(barRoot)
        }
        if (island == null) HookDiagnostics.optional(CoverSheet.FEATURE, "island clock hiding") {
            island = SystemUiAccess.dependency(ISLAND_POLICY)
            islandHides = island?.javaClass?.getField("mStatusBarHideForIsland")
        }
        alpha = 1f
        share = 0f
        carrier = if (lock) SheetLock.carrier()?.let(::WeakReference) else null
        if (lock) hideBar(barRoot, own) else showBar()
        copy.invalidateSelf()
    }

    /**
     * The lock screen look: as on vivo's lock screen, the status bar shows the carrier label
     * where the time is and no notification icons ([value]: how far the sheet is down).
     */
    fun lock(value: Float) {
        if (value == share) return
        share = value
        copy.invalidateSelf()
    }

    /** The status bar's notification icons and vivo's own time are hidden: the sheet draws its copy of the time as it comes. */
    private fun hideBar(barRoot: View, own: View) {
        own.setAnimationMatrix(NOTHING)
        hiddenClock = WeakReference(own)
        val area = icons?.get()?.takeIf { it.rootView === barRoot } ?: barRoot.findNamed(ICON_AREA) ?: return
        icons = WeakReference(area)
        area.setAnimationMatrix(NOTHING)
    }

    private fun showBar() {
        icons?.get()?.setAnimationMatrix(null)
        hiddenClock?.get()?.setAnimationMatrix(null)
        hiddenClock = null
    }

    /** The sheet's fade on the way to the control center. */
    fun fade(value: Float) {
        if (value == alpha) return
        alpha = value
        copy.invalidateSelf()
    }

    /** The sheet is gone: the copy waits for vivo's own clock. */
    fun release() {
        share = 0f
        carrier = null
        showBar()
        val shadeRoot = root?.get() ?: return detach()
        until = SystemClock.uptimeMillis() + BACK_MS
        shadeRoot.removeCallbacks(back)
        shadeRoot.post(back)
    }

    private fun detach() {
        root?.get()?.let {
            it.removeCallbacks(back)
            it.removeCallbacks(redraw)
            it.overlay.remove(copy)
        }
        root = null
        unwatch()
        showBar()
    }

    private fun unwatch() {
        bar?.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnDrawListener(barDrew)
        bar = null
    }

    private fun paint(canvas: Canvas) {
        val shadeRoot = root?.get() ?: return
        if (alpha <= 0f) return
        val time = alpha * (1f - share)
        val own = clock?.get()
        // vivo's own alpha 0 is the one the copy stands in for; hidden any other way, it stays hidden.
        if (time > 0f && own != null && own.isAttachedToWindow && own.isShown &&
            !runCatching { islandHides?.getBoolean(island) == true }.getOrDefault(false)) {
            own.getLocationOnScreen(at)
            shadeRoot.getLocationOnScreen(origin)
            drawAt(canvas, shadeRoot, own, (at[0] - origin[0]).toFloat(), (at[1] - origin[1]).toFloat(), time)
        }
        // The label is laid out where the lock screen has it; its header is hidden over the unlocked phone.
        val label = carrier?.get()
        if (share > 0f && label != null && label.isAttachedToWindow && label.placeIn(shadeRoot, place)) {
            drawAt(canvas, shadeRoot, label, place[0], place[1], alpha * share)
        }
    }

    private fun drawAt(canvas: Canvas, shadeRoot: View, view: View, x: Float, y: Float, alpha: Float) {
        val saved = if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, shadeRoot.width.toFloat(), shadeRoot.height.toFloat(), (255 * alpha).toInt())
        else canvas.save()
        canvas.translate(x, y)
        view.draw(canvas)
        canvas.restoreToCount(saved)
    }
}
