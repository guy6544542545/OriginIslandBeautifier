package zrx.zeroxware.notificationcenter

import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.requireField

/**
 * vivo's shade panel (`VivoPanelViewController`) as the sheet needs it: where the finger is, what
 * the panel is doing, and vivo's own calls that collapse it or keep it open. What a firmware lacks
 * is reported once and left out.
 */
internal object VivoPanel {
    const val CONTROLLER = "com.vivo.systemui.statusbar.phone.VivoPanelViewController"
    const val HOLDER_STATE = "com.vivo.systemui.statusbar.phone.VivoPanelHolderState"
    private const val NOTIFICATION_PANEL = "com.android.systemui.shade.NotificationPanelViewController"
    /** StatusBarState.SHADE: unlocked. */
    const val SHADE = 0
    /** VivoPanelHolderState.mPanelViewState while vivo collapses the panel. */
    private const val COLLAPSING = 2

    private class Fields(vivo: Class<*>, shade: Class<*>, state: Class<*>?) {
        val rawDown: Field = vivo.requireField("mRawDownY")
        val currentRaw: Field = vivo.requireField("mCurrentRawY")
        val barState: Field = shade.requireField("mBarState")
        val maxDrag: Field = vivo.requireField("mVivoMaxDragDistance")
        val view: Field = vivo.requireField("mView")
        val instantCollapse: Method = shade.getMethod("instantCollapse")
        val stateInstance = state?.let { runCatching { it.getMethod("getInstance") }.getOrNull() }
        val panelState = state?.let { runCatching { it.requireField("mPanelViewState") }.getOrNull() }
        val horizon = state?.let { runCatching { it.requireField("mHorizonSwitching") }.getOrNull() }
        val resetVivo = optional("instanceCollapsePanelView") { vivo.getMethod(it) }
        val earlyEnter = runCatching { vivo.requireField("mEarlyEnter") }.getOrNull()
        val needSpring = optional("mNeedSpringAnimation") { vivo.requireField(it) }
        val springSystems = listOf("mSpringSystem", "mNotificationCenterSpringSystem")
            .mapNotNull { runCatching { vivo.requireField(it) }.getOrNull() }
        val expandAgain = optional("runFlingDragHeightAnimation") { vivo.getMethod(it, Boolean::class.javaPrimitiveType) }

        private fun <T> optional(name: String, find: (String) -> T): T? =
            HookDiagnostics.optional(CoverSheet.FEATURE, name) { find(name) }
    }

    private var controller: Any? = null
    private var fields: Fields? = null

    /** vivo's blur progress, 0 collapsed to 1 open: the last value it applied. */
    var progress = 0f

    fun isOf(owner: Any?) = controller === owner

    /** From here on [owner] is the panel's controller. */
    fun attach(owner: Any, loader: ClassLoader) {
        controller = owner
        fields = runCatching {
            fun find(name: String) = HookDiagnostics.findClass(name, false, loader, CoverSheet.FEATURE)
            Fields(find(CONTROLLER), find(NOTIFICATION_PANEL), runCatching { find(HOLDER_STATE) }.getOrNull())
        }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "UNSUPPORTED_SIGNATURE", "panel controller fields", it) }.getOrNull()
    }

    val view: View? get() = runCatching { fields?.view?.get(controller) as? View }.getOrNull()

    /** SystemUI's status bar state ([SHADE] over an unlocked phone); -1 when it is not known. */
    fun barState(): Int = runCatching { fields!!.barState.getInt(controller) }.getOrDefault(-1)

    /** Where vivo's tracking has the finger go down, raw y; 0 with no finger on the panel. */
    fun fingerFrom(): Float = runCatching { fields!!.rawDown.getFloat(controller) }.getOrDefault(0f)

    /** Where vivo's tracking has the finger now, raw y. */
    fun finger(): Float = runCatching { fields!!.currentRaw.getFloat(controller) }.getOrDefault(0f)

    /** The drag height at which the panel is open; null when it is not known. */
    fun mostDrag(): Float? = fields?.maxDrag?.getFloat(controller)

    fun collapsing(): Boolean = runCatching {
        val f = fields!!
        f.panelState!!.getInt(f.stateInstance!!.invoke(null)) == COLLAPSING
    }.getOrDefault(false)

    /** vivo moves sideways between its panel and the control center. */
    fun switchingSideways(): Boolean = runCatching {
        val f = fields!!
        f.horizon!!.getBoolean(f.stateInstance!!.invoke(null))
    }.getOrDefault(false)

    /** The panel is gone at once. */
    fun collapse() {
        val f = fields ?: return
        HookDiagnostics.attempt(CoverSheet.FEATURE, "instantCollapse") { f.instantCollapse.invoke(controller) }
        // vivo's own reset of its panel state (as when the control center takes a collapsing panel):
        // without it vivo still counts the panel as shown and plays its exit animation on the next opening.
        HookDiagnostics.attempt(CoverSheet.FEATURE, "instanceCollapsePanelView") {
            f.resetVivo?.invoke(controller)
            f.earlyEnter?.setBoolean(controller, false)
        }
    }

    /**
     * A swipe up vivo saw marks its panel as collapsing while its drag height is still held at the
     * maximum, and nothing marks it open again when the sheet goes back down (let go short, or
     * caught on its way up). An open sheet over a "collapsing" panel would take that for vivo
     * closing it. vivo's own fling back to the expanded panel marks it open again.
     */
    fun keepOpen() {
        if (!collapsing() || progress < OPEN) return
        HookDiagnostics.attempt(CoverSheet.FEATURE, "panel open again") { fields?.expandAgain?.invoke(controller, true) }
    }

    /**
     * vivo pulls its list along with the finger while the panel opens (`mNeedSpringAnimation`:
     * each move goes to the soft spring chain of its rows, `VerticalSoftEffectSpringChainSystem`),
     * a fifth of the finger's way, the rows further down more; let go, they spring back up. The
     * sheet already follows the finger: the rest of this pull no longer goes to the chain, and its
     * rows are put back in place.
     */
    fun stillList() {
        val f = fields ?: return
        HookDiagnostics.attempt(CoverSheet.FEATURE, "list spring") {
            f.needSpring?.setBoolean(controller, false)
            for (field in f.springSystems) {
                val system = field.get(controller) ?: continue
                system.javaClass.getMethod("releaseSpring").invoke(system)
                system.javaClass.methods.firstOrNull { it.name.startsWith("resetLocation") && it.parameterTypes.isEmpty() }?.invoke(system)
            }
        }
    }

    /** From this [progress] on the panel counts as open. */
    const val OPEN = 0.995f
}
