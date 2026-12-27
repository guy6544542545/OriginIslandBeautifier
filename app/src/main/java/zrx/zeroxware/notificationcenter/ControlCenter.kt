package zrx.zeroxware.notificationcenter

import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import kotlin.math.abs
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.diagnosticMethodOf
import zrx.zeroxware.core.requireField

/**
 * vivo's sideways switch between its panel and the control center, which the sheet follows frame by
 * frame, and the blur of the holder the two share: while the sheet is on it is scaled by the
 * control center's share of the screen, as there is none under the sheet.
 */
internal object ControlCenter {
    private const val HOLDER = "com.vivo.systemui.statusbar.phone.VivoPanelViewHolder"
    private const val HOLDER_CONTROLLER = "com.vivo.systemui.statusbar.phone.VivoPanelViewHolderController"

    private var center: WeakReference<View>? = null

    /** vivo's own last holder blur (before the sheet scales it) and the holder it was set on. */
    private var blur = 0f
    private var blurType = 0
    private var blurHolder: WeakReference<Any>? = null
    private var blurMethod: Method? = null
    /** The share the holder blur was last scaled by. */
    private var blurShare = 0f

    /** `getSlidingAlpha` of vivo's panel view. */
    private var slidingAlpha: Method? = null
    private var slidingAsked = false

    /** The control center is on screen, all of it or a part. */
    val shown get() = center?.get()?.visibility == View.VISIBLE

    fun install(loader: ClassLoader) {
        val update = HookDiagnostics.findClass(HOLDER, false, loader, CoverSheet.FEATURE)
            .diagnosticMethodOf(CoverSheet.FEATURE, "updateHolderBg", Float::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        blurMethod = update
        HookBridge.hookMethod(update, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val value = param.args[0] as? Float ?: return
                blur = value
                blurType = param.args[1] as? Int ?: 0
                if (blurHolder?.get() !== param.thisObject) blurHolder = WeakReference(param.thisObject)
                if (!CoverSheet.showing) return
                blurShare = share(CoverSheet.panel)
                param.args[0] = value * blurShare
            }
        })
        HookDiagnostics.optional(CoverSheet.FEATURE, "panel slide") {
            val switcher = HookDiagnostics.findClass(HOLDER_CONTROLLER, false, loader, CoverSheet.FEATURE)
            val view = switcher.requireField("mQSCenterView")
            val boolean = Boolean::class.javaPrimitiveType
            val begin = switcher.diagnosticMethodOf(CoverSheet.FEATURE, "onPanelSlideBegin", boolean, boolean)
            HookBridge.hookMethod(begin, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    (view.get(param.thisObject) as? View)?.let { if (center?.get() !== it) center = WeakReference(it) }
                    CoverSheet.panelSlides(back = param.args[1] == true)
                }
            })
        }
    }

    /** Finds the control center's view in the panel's [holder]. */
    fun find(holder: ViewGroup) {
        if (center?.get()?.parent === holder) return
        center = (0 until holder.childCount).map(holder::getChildAt).firstOrNull { "QSCenter" in it.javaClass.name }?.let(::WeakReference)
    }

    /** vivo moves between its panel and the control center: the switch, or its views not yet back in place. */
    fun sliding(panel: View): Boolean {
        if (VivoPanel.switchingSideways() || panel.translationX != 0f) return true
        val view = center?.get() ?: return false
        return view.visibility == View.VISIBLE && view.translationX != 0f
    }

    /**
     * The control center's share of the screen, 0..1, as vivo switches: the page coming in slides
     * from the side while the one going out fades in place. Once both stand still it is the
     * panel's fade ([fade]).
     */
    private fun share(panel: View?): Float {
        val view = center?.get()?.takeIf { it.visibility == View.VISIBLE } ?: return 0f
        val width = panel?.width?.toFloat()?.takeIf { it > 0f } ?: return 0f
        return when {
            panel.translationX != 0f -> abs(panel.translationX) / width
            view.translationX != 0f -> 1f - abs(view.translationX) / view.width.coerceAtLeast(1)
            else -> 1f - fade(panel)
        }.coerceIn(0f, 1f)
    }

    /** The alpha of the panel's content as vivo fades it on the way to the control center; the panel view itself keeps its own. */
    fun fade(panel: View): Float {
        if (!slidingAsked) {
            slidingAsked = true
            slidingAlpha = HookDiagnostics.optional(CoverSheet.FEATURE, "getSlidingAlpha") { panel.javaClass.getMethod("getSlidingAlpha") }
        }
        val getter = slidingAlpha ?: return 1f
        return runCatching { (getter.invoke(panel) as Float).coerceIn(0f, 1f) }.getOrDefault(1f)
    }

    /** The holder's blur follows the control center's share as vivo switches: vivo does not set it again on its own. */
    fun blurFollows(panel: View) {
        if (abs(share(panel) - blurShare) > 0.002f) refresh()
    }

    /** The sheet is gone, maybe with the control center on screen: its blur as vivo set it, no longer scaled. */
    fun release() {
        if (blurShare <= 0f) return
        blurShare = 0f
        refresh()
    }

    /** vivo's holder blur again, through the hook. */
    private fun refresh() {
        val holder = blurHolder?.get() ?: return
        HookDiagnostics.attempt(CoverSheet.FEATURE, "holder blur") { blurMethod?.invoke(holder, blur, blurType) }
    }
}
