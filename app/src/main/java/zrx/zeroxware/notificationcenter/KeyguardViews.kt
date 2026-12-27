package zrx.zeroxware.notificationcenter

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.HookRouter

/**
 * vivo's lock screen views, which stay in the shade panel over an unlocked phone, laid out, under
 * their host, which is gone. The ids are the keyguard plugin's, but for the host's and the status
 * bar header's: those are SystemUI's.
 */
internal object KeyguardViews {
    private const val HOST = "vivo_keyguard_host_container"
    private const val TIME = "time_container"
    private const val WIDGETS = "vivo_keyguard_widget_blur_container"
    private const val TOOLS = "tools_view"
    private const val LEFT_TOOL = "left_blur_view"
    private const val RIGHT_TOOL = "right_blur_view"
    private const val BOTTOM_INFO = "bottom_info_container"
    private const val CARRIER = "keyguard_carrier_container"
    private val NAMES = setOf(HOST, TIME, WIDGETS, TOOLS, LEFT_TOOL, RIGHT_TOOL, BOTTOM_INFO, CARRIER)

    private val views = HashMap<String, WeakReference<View>>()

    val host: View? get() = view(HOST)
    val time: View? get() = view(TIME)
    val widgets: View? get() = view(WIDGETS)
    /** The row of the two quick tool buttons, and each of them. */
    val tools: View? get() = view(TOOLS)
    val leftTool: View? get() = view(LEFT_TOOL)
    val rightTool: View? get() = view(RIGHT_TOOL)
    /** The charging line. */
    val bottomInfo: View? get() = view(BOTTOM_INFO)
    /** The status bar header's carrier label. */
    val carrier: View? get() = view(CARRIER)

    private fun view(name: String): View? = views[name]?.get()

    /** Finds the views in [panel], once and again when they were made anew; false when the keyguard is not there. */
    fun find(panel: View): Boolean {
        val known = tools ?: widgets
        if (known == null || !known.isAttachedToWindow || !known.isWithin(panel)) {
            views.clear()
            collect(panel)
        }
        return tools != null || widgets != null
    }

    private fun collect(view: View) {
        view.idName()?.takeIf { it in NAMES && it !in views }?.let { views[it] = WeakReference(view) }
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            if (views.size == NAMES.size) return
            collect(view.getChildAt(i))
        }
    }

    /** The plugin's resources [dimenIds] are for, and the ids of its dimens by name (0 for none). */
    @Volatile private var dimenRes: WeakReference<Resources>? = null
    private val dimenIds = ConcurrentHashMap<String, Int>()

    /**
     * The keyguard plugin's dimen [name], px; null when it has none. Its id is looked up once for
     * the plugin's resources: by name it is a string search through the whole package, and vivo
     * asks for the stack's bottom ([SheetLockList]) many times a frame while the stack follows the
     * finger.
     */
    fun dimen(name: String): Float? {
        val plugin = time?.resources ?: return null
        if (dimenRes?.get() !== plugin) {
            dimenIds.clear()
            dimenRes = WeakReference(plugin)
        }
        val id = dimenIds.getOrPut(name) { plugin.getIdentifier(name, "dimen", HookRouter.PLUGIN) }
        if (id == 0) return null
        return runCatching { plugin.getDimension(id) }.getOrNull()
    }

    /**
     * Lays [view] out in its place: under the gone host its window never does. [force]: also what
     * is under it, for a view that was never laid out.
     */
    fun relayout(view: View, force: Boolean = false) {
        val parent = view.parent as? View ?: return
        if (force) forceLayout(view)
        if (view === bottomInfo) {
            // The charging line in the middle of the screen, measured as its parent does (wrap_content):
            // vivo's container keeps itself between the buttons (BottomInfoContainer.onMeasure). Held
            // to its old width, a longer text ("slow charging") would come out cut, its percent too.
            view.measure(View.MeasureSpec.makeMeasureSpec(parent.width, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val left = (parent.width - view.measuredWidth) / 2
            view.layout(left, view.top, left + view.measuredWidth, view.top + view.measuredHeight)
        } else {
            view.measure(View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(view.height, View.MeasureSpec.EXACTLY))
            view.layout(view.left, view.top, view.right, view.bottom)
        }
    }

    private fun forceLayout(view: View) {
        view.forceLayout()
        if (view is ViewGroup) for (i in 0 until view.childCount) forceLayout(view.getChildAt(i))
    }
}
