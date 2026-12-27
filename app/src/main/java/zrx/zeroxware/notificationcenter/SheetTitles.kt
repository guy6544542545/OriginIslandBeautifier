package zrx.zeroxware.notificationcenter

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import zrx.zeroxware.core.HookDiagnostics

/**
 * vivo's small clock and date at the top of the panel and the status bar clock it flies there as
 * the panel opens make way for the sheet's own clock. vivo animates their alpha, transition alpha
 * and translation itself, so they are hidden by an animation matrix ([NOTHING]), which touches
 * nothing vivo writes. The "Notification center" heading above the list is taken out of the list
 * ([SheetList]).
 */
internal object SheetTitles {
    private const val HEADER_ID = "simple_header_container"
    /** The status bar clock vivo flies into its header as the panel opens. */
    private const val FLYING_CLOCK_ID = "fake_bar_clock"
    /** vivo's titles come back this long after the sheet is gone, ms ([release]). */
    private const val BACK_MS = 400L

    private var header: WeakReference<View>? = null
    private var flyingClock: WeakReference<View>? = null
    private val hidden = ArrayList<WeakReference<View>>(2)
    /** Counts the returns of vivo's titles: only the latest one shows them. */
    private var turn = 0
    private var guarded: WeakReference<View>? = null
    /**
     * vivo shows its titles again on its own, also with the sheet at rest (no frames of its own):
     * pulling the list brings its heading back. So the sheet has its look put right before every
     * draw of the shade window ([CoverSheet.beforeDraw]).
     */
    private val guard = ViewTreeObserver.OnPreDrawListener {
        CoverSheet.beforeDraw()
        true
    }

    /** Finds vivo's titles in [panel] and hides them. */
    fun take(panel: View) {
        // Found on an earlier opening and still in this panel: no walk over its views.
        if (header?.get()?.isWithin(panel) != true) header = panel.findNamed(HEADER_ID)?.let(::WeakReference)
        // A child of the shade window itself, outside the panel.
        if (flyingClock?.get()?.isAttachedToWindow != true) flyingClock = (panel.rootView as? ViewGroup)?.let { root ->
            (0 until root.childCount).map(root::getChildAt).firstOrNull { it.idName() == FLYING_CLOCK_ID }
        }?.let(::WeakReference)
        hide()
        HookDiagnostics.event(CoverSheet.FEATURE, "TITLES", "header=${header?.get() != null} clock=${flyingClock?.get() != null}")
    }

    fun hide() {
        val titles = listOfNotNull(header?.get(), flyingClock?.get())
        val iterator = hidden.iterator()
        while (iterator.hasNext()) {
            val view = iterator.next().get()
            if (view != null && titles.any { it === view }) continue
            view?.setAnimationMatrix(null)
            iterator.remove()
        }
        for (view in titles) {
            if (hidden.any { it.get() === view }) continue
            view.setAnimationMatrix(NOTHING)
            hidden += WeakReference(view)
        }
    }

    /** Has [CoverSheet.beforeDraw] called before every draw of [panel]'s window; null stops that. */
    fun guard(panel: View?) {
        val was = guarded?.get()
        if (was === panel) return
        was?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(guard)
        guarded = panel?.let {
            it.viewTreeObserver.addOnPreDrawListener(guard)
            WeakReference(it)
        }
    }

    /**
     * The sheet is gone. vivo is still putting its titles away (its status bar clock flies back from
     * the header) and shown in this frame the clock would flash big where the header stands: they
     * come back once vivo is done, unless a new sheet has hidden them again meanwhile. The return
     * of an earlier sheet's, still pending when a quick one opened and closed, is left to this one.
     */
    fun release(panel: View?) {
        guard(null)
        val titles = hidden.toList()
        hidden.clear()
        val mine = ++turn
        val back = Runnable {
            if (!CoverSheet.showing && mine == turn) {
                for (ref in titles) ref.get()?.setAnimationMatrix(null)
                SheetList.showHeading()
            }
        }
        if (panel?.postDelayed(back, BACK_MS) != true) back.run()
    }
}
