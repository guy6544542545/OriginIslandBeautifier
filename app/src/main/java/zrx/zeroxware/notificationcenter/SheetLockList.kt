package zrx.zeroxware.notificationcenter

import android.os.Handler
import android.os.Looper
import android.view.View
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.diagnosticMethodOf
import zrx.zeroxware.core.requireField

/**
 * The notification list of the lock screen look ([SheetLock]): vivo's own lock screen list.
 *
 * While the sheet shows, the list is told it stands on the lock screen
 * (`NotificationStackScrollLayout.setStatusBarState(KEYGUARD)`, the list alone, not SystemUI's
 * status bar state), and vivo lays it out as there: the stack with its "N more from" line, the
 * count pill, the expanded list with its collapse button, its own pulls between them. It starts in
 * the state vivo's lock screen had last, at the lock screen's top padding ([padding]).
 */
internal object SheetLockList {
    private const val FEATURE = SheetLock.FEATURE

    private const val STATE_MANAGE = "com.vivo.systemui.statusbar.notification.VivoKeyguardNotificationStateManage"
    private const val COORDINATOR = "com.android.systemui.statusbar.notification.collection.coordinator.VivoKeyguardCoordinator"
    private const val NOTIFICATION_CONTROLLER = "com.vivo.systemui.statusbar.notification.keyguard.VivoKeyguardNotificationController"
    private const val STACK = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout"
    private const val STACK_CONTROLLER = "com.vivo.systemui.statusbar.notification.stack.VivoNotificationStackScrollLayoutController"
    private const val SHELF = "com.android.systemui.statusbar.NotificationShelf"
    private const val PILL = "vivo_keyguard_notifi_number_view"
    private const val CENTRAL_SURFACES = "com.android.systemui.statusbar.phone.CentralSurfacesImpl"
    private const val ALGORITHM = "com.vivo.systemui.statusbar.notification.stack.VivoStackScrollAlgorithm"
    private const val WINDOW_STATE = "com.android.systemui.shade.NotificationShadeWindowState"
    private const val POSITION = "com.vivo.systemui.statusbar.notification.keyguard.VivoKeyguardNotificationPositionMediator"
    /** The plugin's room under the lock screen list without the fingerprint icon. */
    private const val BOTTOM_MARGIN = "vivo_keyguard_notification_bottom_margin_screen_bottom"
    /** StatusBarState.KEYGUARD. */
    private const val KEYGUARD = 1
    /** VivoKeyguardNotificationStateManage.mCurrentState: the count pill, the plain list, the stack. */
    private const val STATE_ICON = 0
    private const val STATE_NORMAL = 1
    private const val STATE_STACK = 3
    private val STATES = STATE_ICON..STATE_STACK
    /** vivo's reason when its lock screen list goes off with the lock screen: no state the lock screen showed. */
    private const val FEATURE_OFF = "feature disabled"
    private const val REASON = "zeroxware_cover_sheet"

    private val int = Int::class.javaPrimitiveType
    private val boolean = Boolean::class.javaPrimitiveType
    private val main = Handler(Looper.getMainLooper())

    private var stateManage: Class<*>? = null
    private var currentState: Field? = null
    private var forceSwitch: Method? = null
    /** VivoNotificationStackScrollLayoutController.initScrollStrategy: vivo picks the list's pull strategy anew. */
    private var initStrategy: Method? = null

    /** vivo's lock screen list state as it was last; -1 until vivo sets one. */
    @Volatile private var lastState = -1
    /** The list told it stands on the lock screen ([lock]). */
    private var locked: WeakReference<View>? = null
    /** The list is going back to the shade: vivo's state changes now are not the lock screen's. */
    private var restoring = false
    /** The thread inside vivo's count pill layout or its report of the stack's place to the keyguard ([hookKeyguardChecks]), null outside them. */
    @Volatile private var checking: Thread? = null
    /** The list's height at its last measure ([hookHeight]): vivo parks its hidden shelf there. */
    @Volatile private var parked = 0
    /** The shelf's place was not to be read: the sheet leaves it to vivo (reported once). */
    private var shelfUnknown = false
    private var viewState: Method? = null

    /** The sheet is on with vivo's lock screen list. */
    private val on get() = SheetLock.active && locked?.get() != null

    fun install(loader: ClassLoader) {
        part("lock screen list state") { hookState(loader) }
        part("lock screen list height") { hookHeight(loader) }
        part("lock screen stack shelf") {
            HookBridge.hookMethod(find(SHELF, loader).method("updateAppearance"), object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    if (SheetLock.active) hideParked(param.thisObject as? View ?: return)
                }
            })
        }
        part("lock screen list bottom") { hookBottom(loader) }
        hookKeyguardChecks(loader)
        part("lock screen list follow") { hookFollow(loader) }
    }

    /** One hook of the list; without it the rest still works. */
    private fun part(what: String, hook: () -> Unit) {
        runCatching(hook).onFailure { HookDiagnostics.event(FEATURE, "NOT_FOUND", what, it) }
    }

    private fun find(name: String, loader: ClassLoader) = HookDiagnostics.findClass(name, false, loader, FEATURE)

    private fun Class<*>.method(name: String, vararg types: Class<*>?) = diagnosticMethodOf(FEATURE, name, *types)

    /**
     * Follows vivo's lock screen list state: the sheet starts in the last one the lock screen
     * showed, and while the sheet shows, the list's top padding follows each change (vivo sets it
     * only over the lock screen itself).
     */
    private fun hookState(loader: ClassLoader) {
        val type = find(STATE_MANAGE, loader)
        val field = type.requireField("mCurrentState")
        stateManage = type
        currentState = field
        val force = type.method("forceSwitchState", int, String::class.java, boolean, boolean)
        forceSwitch = force
        HookBridge.hookMethod(type.method("updateNotificationDisplayStyle", String::class.java, boolean), object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                if (restoring || param.args[0] == FEATURE_OFF) return
                val state = field.getInt(param.thisObject)
                if (state !in STATES) return
                lastState = state
                val animate = param.args[1] as? Boolean ?: false
                if (Looper.myLooper() === Looper.getMainLooper()) pad(animate) else main.post { pad(animate) }
            }
        })
        // vivo puts its lock screen list back to the setting's look (screen turning off, AOD to
        // keyguard, secure change) through forceSwitchState, which does nothing visible when the
        // state is already that one (closing the sheet set it, as "feature disabled"): the sheet
        // takes it all the same, or it would open in a look the lock screen no longer has.
        HookBridge.hookMethod(force, object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val reason = param.args[1] as? String
                if (restoring || reason == FEATURE_OFF || reason == REASON) return
                (param.args[0] as? Int)?.takeIf { it in STATES }?.let { lastState = it }
            }
        })
    }

    /**
     * Over the lock screen vivo measures the list down to the top of its buttons (the expanded
     * list: to its collapse button); the stack and the pill stand at that bottom.
     */
    private fun hookHeight(loader: ClassLoader) {
        val measured = View::class.java.getDeclaredMethod("setMeasuredDimension", int, int).apply { isAccessible = true }
        HookBridge.hookMethod(find(STACK, loader).method("onMeasure", int, int), object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val list = param.thisObject as? View ?: return
                if (!SheetLock.active || locked?.get() !== list) return
                val height = height() ?: return
                parked = height
                if (height in 1 until list.measuredHeight) measured.invoke(list, list.measuredWidth, height)
            }
        })
    }

    /**
     * The list's bottom over the lock screen: the plugin's fingerprint icon top while it shows the
     * icon, else its margin above the screen's bottom. The sheet is the lock screen after an
     * unlock, the icon gone: the stack stands down by the buttons, as there. Over an unlocked phone
     * vivo may still count the icon as shown (after SystemUI starts), and the stack, and with it
     * the clock and widgets, would stand higher.
     */
    private fun hookBottom(loader: ClassLoader) {
        HookBridge.hookMethod(find(CENTRAL_SURFACES, loader).method("getKeyguardBottomViewTop"), object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                if (on) bottom()?.let { param.result = it }
            }
        })
    }

    /**
     * vivo shows its count pill (the list folded) and tells the keyguard where the stack stands
     * (the keyguard moves its clock and widgets and hides its buttons for the expanded list) only
     * with the keyguard showing: over an unlocked phone the sheet's lock screen list answers yes
     * inside the pill's layout and the report's check, and only there.
     */
    private fun hookKeyguardChecks(loader: ClassLoader) {
        part("keyguard showing") {
            HookBridge.hookMethod(find(WINDOW_STATE, loader).method("isKeyguardShowingAndNotOccluded"), object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    if (checking === Thread.currentThread()) param.result = true
                }
            })
        }
        val showing = object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                if (on) checking = Thread.currentThread()
            }

            override fun afterSafe(param: MethodHookParam) {
                checking = null
            }
        }
        part("lock screen count pill") {
            HookBridge.hookMethod(find(ALGORITHM, loader).declaredMethods.first { it.name == "updateCountViewNum" && it.parameterTypes.size == 2 }, showing)
        }
        part("lock screen stack place") {
            // Its report (onFirstNotificationPositionChanged) is inlined on 17.1.13.26; its check is not.
            HookBridge.hookMethod(find(POSITION, loader).method("shouldNotify"), showing)
        }
    }

    /**
     * vivo's lock screen list follows the finger (its follow strategy, `enable_notifi_follow_key`):
     * a pull moves the stack with the finger, lays the rows out on the way and lands in the state
     * the first row was pulled to (switchStateByUserMoveUp). It takes it only with the keyguard
     * showing; over an unlocked phone the list picks its state at the let-go by the couple of rows
     * laid out in the stack, so the plain and the expanded list end up in different states after
     * the same pull. The sheet's list follows the finger too.
     */
    private fun hookFollow(loader: ClassLoader) {
        val controller = find(STACK_CONTROLLER, loader)
        HookBridge.hookMethod(controller.method("diffScreensOnDeviceEnableFollow"), object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                if (on) param.result = true
            }
        })
        initStrategy = controller.method("initScrollStrategy")
    }

    /** The list's bottom without the fingerprint icon, px from the screen's top; null when the plugin has no margin. */
    private fun bottom(): Int? {
        val host = KeyguardViews.host?.takeIf { it.height > 0 } ?: return null
        val margin = KeyguardViews.dimen(BOTTOM_MARGIN) ?: return null
        return host.height - margin.toInt()
    }

    /** The list's height over vivo's lock screen, px; null when vivo gives none. */
    private fun height(): Int? = runCatching {
        val controller = stackController() ?: return null
        val method = heightMethod?.takeIf { it.declaringClass.isInstance(controller) }
            ?: controller.javaClass.getMethod("getStackHeightAndShelfPositionInKeyguard").also { heightMethod = it }
        method.invoke(controller) as Int
    }.getOrNull()

    /** VivoNotificationStackScrollLayoutController.getStackHeightAndShelfPositionInKeyguard, asked on every measure of the list. */
    @Volatile private var heightMethod: Method? = null
    @Volatile private var controllerRef: WeakReference<Any>? = null

    /** vivo's list controller, a SystemUI singleton: found once, not on every measure. */
    private fun stackController(): Any? =
        controllerRef?.get() ?: SystemUiAccess.dependency(STACK_CONTROLLER)?.also { controllerRef = WeakReference(it) }

    /**
     * vivo's [shelf], the stack's "N and more from" line (`NotificationShelf`), waits hidden at the
     * stack's bottom (`getStackHeightAndShelfPositionInKeyguard`), right on the charging line, and
     * the list does not clip it there (`clipChildren` false). With few rows under the first plain
     * notification vivo leaves it to the shade's own check, which lets it show at that place, opaque,
     * its old text on it: for a moment while a card is dismissed, or until the next layout after an
     * unlock. Right after vivo shows or hides it (`updateAppearance`) the sheet keeps it hidden
     * while it is bound there; on its way to its place in the stack it shows as vivo has it. Not
     * before the draw: vivo lays the list out in a pre-draw listener of its own, after the sheet's.
     */
    private fun hideParked(shelf: View) {
        if (shelfUnknown || shelf.visibility != View.VISIBLE) return
        val list = locked?.get()?.takeIf { shelf.parent === it } ?: return
        runCatching {
            val state = (viewState ?: shelf.javaClass.getMethod("getViewState").also { viewState = it }).invoke(shelf) ?: return
            val bottom = parked.takeIf { it > 0 } ?: list.height
            if (bottom > 0 && state.javaClass.requireField("mYTranslation").getFloat(state) >= bottom - 0.5f) shelf.visibility = View.INVISIBLE
        }.onFailure {
            shelfUnknown = true
            HookDiagnostics.event(FEATURE, "NOT_FOUND", "lock screen stack shelf", it)
        }
    }

    private fun manage(): Any? = runCatching { stateManage?.getMethod("getInstance")?.invoke(null) }.getOrNull()

    private fun state(): Int = runCatching { currentState?.getInt(manage()) ?: -1 }.getOrDefault(-1)

    /** Whether vivo switches the list's states by the user's pulls (its feature on, nothing holding it off). */
    private fun switching(): Boolean =
        runCatching { manage()?.let { it.javaClass.getMethod("isEnabled").invoke(it) as? Boolean } ?: false }.getOrDefault(false)

    /** The state vivo's lock screen list starts in by its setting (pill, stack or plain list). */
    private fun settingState(): Int = runCatching {
        val controller = SystemUiAccess.dependency(NOTIFICATION_CONTROLLER) ?: return STATE_NORMAL
        when (controller.javaClass.getField("mKeyguardNotifSettingsValue").getInt(controller)) {
            0 -> STATE_ICON
            1 -> STATE_STACK
            else -> STATE_NORMAL
        }
    }.getOrDefault(STATE_NORMAL)

    /**
     * Tells [list] it stands on the lock screen and puts it into the state vivo's lock screen
     * showed last. vivo then lays it out as there; its pill and collapse button are the panel's.
     */
    fun lock(list: View): Boolean {
        parked = 0
        return runCatching {
            list.javaClass.getMethod("setStatusBarState", int).invoke(list, KEYGUARD)
            locked = WeakReference(list)
            pickStrategy()
            // As vivo's state listener does after a state change: a pull on a card drags the whole stack
            // (vivo folds it into its pill), it does not open the card.
            expanding(list, false)
            val wanted = lastState.takeIf { it in STATES } ?: settingState()
            val manage = manage()
            if (manage != null && state() != wanted) forceSwitch?.invoke(manage, wanted, REASON, false, true)
            pad(false)
            list.requestLayout()
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "lock screen list", it) }.isSuccess
    }

    /** The list is the shade's again ([barState]: SystemUI's own state; over the lock screen vivo has set it already). */
    fun unlock(panel: View?, barState: Int) {
        val overUnlocked = barState >= 0 && barState != KEYGUARD
        locked?.get()?.let { list ->
            locked = null
            pickStrategy()
            if (overUnlocked) backToShade(list, barState)
        }
        if (overUnlocked) panel?.let(::hidePill)
    }

    private fun backToShade(list: View, barState: Int) {
        restoring = true
        runCatching {
            val onKeyguard = list.javaClass.getMethod("onKeyguard").invoke(list) as? Boolean ?: true
            if (onKeyguard) list.javaClass.getMethod("setStatusBarState", int).invoke(list, barState)
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "shade list back", it) }
        expanding(list, true)
        list.requestLayout()
        restoring = false
    }

    /** vivo picks the list's pull strategy again: following the finger while the sheet's list is the lock screen's. */
    private fun pickStrategy() {
        val method = initStrategy ?: return
        runCatching { stackController()?.let { method.invoke(it) } }
            .onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "list pull strategy", it) }
    }

    /** vivo's count pill stays over the shade list otherwise: vivo lays it out only over the lock screen. */
    private fun hidePill(panel: View) {
        val pill = panel.findNamed(PILL)?.takeIf { it.visibility == View.VISIBLE } ?: return
        runCatching {
            pill.javaClass.getMethod("setNumberViewVisibility", int, String::class.java).invoke(pill, View.GONE, "stack scroll gone")
        }.onFailure {
            pill.visibility = View.GONE
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "count pill hidden", it)
        }
    }

    private fun expanding(list: View, on: Boolean) {
        runCatching { list.javaClass.getMethod("setExpandingEnabled", boolean).invoke(list, on) }
            .onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "card pull", it) }
    }

    /**
     * The list's top padding as on vivo's lock screen: below the widgets, the expanded list's own,
     * the pull of the list added ([SheetList]); null when vivo has none.
     */
    fun padding(): Float? = runCatching {
        val coordinator = SystemUiAccess.dependency(COORDINATOR) ?: return null
        val padding = coordinator.javaClass.getMethod("getTopPadding", boolean).invoke(coordinator, false) as Int
        padding.toFloat().takeIf { it > 0f }
    }.getOrNull()

    /** vivo's list takes the lock screen padding of its new state. */
    private fun pad(animate: Boolean) {
        if (!SheetLock.active) return
        val list = locked?.get() ?: return
        runCatching {
            list.javaClass.getMethod("updateTopPadding", Float::class.javaPrimitiveType, boolean).invoke(list, 0f, animate)
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "list padding", it) }
    }

    /** For the log. */
    fun describe() = "state=${state()} switching=${switching()} padding=${padding()} height=${height()} bottom=${bottom()}"
}
