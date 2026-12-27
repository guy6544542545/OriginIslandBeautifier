package zrx.zeroxware.system

import android.content.Context
import android.content.ContextWrapper
import android.inputmethodservice.InputMethodService
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.InputMethodManager
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.ScopeTargets
import zrx.zeroxware.core.SettingCache

/**
 * The keyboard switch key as on AOSP. Under the keyboard, in the gesture bar's strip, the IME
 * process draws its own navigation bar (`android.inputmethodservice.navigationbar.NavigationBarView`)
 * with a switch button (the globe). AOSP's tap walks every language of every keyboard
 * (`InputMethodService.onImeSwitchButtonClickFromClient` -> `InputMethodManagerService
 * .onImeSwitchButtonClickLocked`: the next subtype in the whole list, else the picker). vivo's
 * framework gives the tap and the long press to its own quick-switch list instead
 * (`showVivoQuickSwitchImeView`). With [SETTING] on, a tap switches to the next language of the
 * keyboard in use (its next subtype), and the long press keeps vivo's list for another keyboard.
 *
 * The button lives in the keyboard's own process, so the keyboards are in the scope while the
 * setting or [SETTING_SWAP] is on ([keyboards], [ScopeTargets]). A keyboard gets three hooks, all on
 * framework classes of its bar: the switch key, the tint of the bar's buttons ([ImeBarTint]) and
 * their order ([ImeBarSwap]).
 */
object ImeSwitchKey {
    const val SETTING = "zeroxware_ime_switch_next"
    /** 1: the globe and the hide button of the bar trade places ([ImeBarSwap]). */
    const val SETTING_SWAP = "zeroxware_ime_bar_swap"
    internal const val FEATURE = "ImeSwitchKey"
    internal const val NAV_BAR = "android.inputmethodservice.navigationbar.NavigationBarView"
    /** vivo's list for a tap (the third argument says long press). */
    private const val QUICK_SWITCH = "showVivoQuickSwitchImeView"

    /** Input methods that are no keyboards and never draw the bar: Google's autofill and voice input. */
    private val NOT_KEYBOARDS = setOf("com.google.android.gms", "com.google.android.tts", "android")

    private val installed = AtomicBoolean(false)

    /** Packages of the enabled keyboards, for the scope (in the app). */
    fun keyboards(context: Context): List<String> = runCatching {
        context.getSystemService(InputMethodManager::class.java).enabledInputMethodList
            .map { it.packageName }.distinct().filter { it !in NOT_KEYBOARDS }
    }.getOrDefault(emptyList())

    /**
     * Packages of every installed keyboard, enabled or not: one newly in the scope is restarted
     * ([ScopeTargets.restartAfterGrant]), and one not yet turned on stays in it ([ScopeTargets.unused]).
     */
    fun installed(context: Context): Set<String> = runCatching {
        context.getSystemService(InputMethodManager::class.java).inputMethodList.map { it.packageName }.toSet() - NOT_KEYBOARDS
    }.getOrDefault(emptySet())

    /** In a keyboard's process. The bar is a framework class, the same in every keyboard. */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        val bar = runCatching { HookDiagnostics.findClass(NAV_BAR, false, View::class.java.classLoader) }.getOrElse {
            HookDiagnostics.event(FEATURE, "NOT_FOUND", "IME navigation bar", it)
            return
        }
        val hooked = HookBridge.hookAllMethods(bar, QUICK_SWITCH, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (param.args.getOrNull(2) != false || !SettingCache.on(SETTING)) return
                val view = param.thisObject as? View ?: return
                val service = inputMethod(view)
                    ?: return HookDiagnostics.event(FEATURE, "NOT_APPLIED", "no input method behind the bar")
                // Only this keyboard's languages: other keyboards are for the long press. A keyboard
                // with one language gets vivo's list, as AOSP shows its picker.
                if (!service.switchToNextInputMethod(true)) return
                param.result = null
                buzz(view)
                HookDiagnostics.applied(FEATURE, "switch key: next language of the keyboard")
            }
        })
        if (hooked.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$NAV_BAR#$QUICK_SWITCH")
        HookDiagnostics.guarded(FEATURE, "bar tint") { ImeBarTint.install() }
        HookDiagnostics.guarded(FEATURE, "button swap") { ImeBarSwap.install() }
    }

    /**
     * A tick for the language change. vivo's bar buttons skip their own haptic in quick-switch mode,
     * so the switch alone would be silent. The system's touch feedback setting still applies; only
     * the button's own (off) flag is ignored.
     */
    private fun buzz(view: View) {
        if (view.performHapticFeedback(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)) return
        HookDiagnostics.event(FEATURE, "NOT_APPLIED", "switch key haptic refused")
    }

    /** The bar is built on the input method service's context (NavigationBarController passes it). */
    private fun inputMethod(view: View): InputMethodService? {
        var context: Context? = view.context
        repeat(8) {
            when (context) {
                is InputMethodService -> return context
                is ContextWrapper -> context = context.baseContext
                else -> return null
            }
        }
        return null
    }
}
