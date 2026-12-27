package zrx.zeroxware.launcher

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.children

/** The launcher: the page that shows and the dock. */
internal class HomeShaker(activity: Activity) : Shaker(activity, ShakeToFall.HOME) {
    private val activity = WeakReference(activity)

    fun owns(other: Activity) = activity.get() === other

    fun resumed() {
        val act = activity.get() ?: return
        if (ShakeToFall.on(act, ShakeToFall.SETTING_ENABLED)) listen(act) else release()
    }

    /** Swiping up to recents pauses the launcher while it still shows: the pile flies home rather than snapping. */
    fun paused() {
        stopListening()
        putBack(animated = true)
    }

    override fun stage(): Stage? {
        val act = activity.get()?.takeIf { it.hasWindowFocus() } ?: return null
        val host = act.findViewById<FrameLayout>(android.R.id.content) ?: return null
        fun view(name: String): View? = act.findViewById(act.resources.getIdentifier(name, "id", HookRouter.LAUNCHER))
        val workspace = view("workspace")
        val pieces = items(act, workspace as? ViewGroup, view("hotseat") as? ViewGroup)
        val indicator = view("workspace_indicator")
        return Stage(host, pieces, Rect(0, 0, host.width, host.height), lift = workspace, sink = listOfNotNull(indicator))
    }

    /** Icons, folders and widgets on the page that shows, and the dock's icons. */
    private fun items(act: Activity, workspace: ViewGroup?, dock: ViewGroup?): List<View> {
        val screen = act.resources.displayMetrics.widthPixels
        val at = IntArray(2)
        val page = workspace?.children.orEmpty().filter { page ->
            if (page !is ViewGroup || page.visibility != View.VISIBLE) return@filter false
            page.getLocationOnScreen(at)
            at[0] + page.width / 2 in 0..screen
        }
        val docked = dock?.children.orEmpty().filter { "CellLayout" in it.javaClass.name }
        return (page + docked).mapNotNull(LauncherActivity::cells).flatMap { it.children.filter(::shows) }.toList()
    }

    private fun shows(item: View) = item.visibility == View.VISIBLE && item.alpha >= 0.05f && item.width > 0 && item.height > 0
}
