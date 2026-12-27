package zrx.zeroxware.system

import android.inputmethodservice.InputMethodService
import android.view.View
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.WeakHashMap
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.requireField
import zrx.zeroxware.system.ImeSwitchKey.FEATURE
import zrx.zeroxware.system.ImeSwitchKey.SETTING

/**
 * The bar's buttons (globe, hide) are dark or light by vivo's `NavigationBarController
 * .calculateTargetDarkIntensity`. On vivo's quick switch path (`InputMethodService
 * .supportQuickSwitchIme`) that is the luminance of the bar colour of the keyboard's window
 * (`mLastNavColor`, light from 194) when it has one, else a flag the system sends with the button
 * flags (16, `mIconUseBlackColor`) for the app below. Neither need be what lies under the buttons
 * when the keyboard draws its own background there: a keyboard drawn edge to edge may keep a
 * bar colour in its window that is never shown, and reading the background only when that
 * colour is clear still leaves a dark globe there. With [SETTING] on, the buttons follow the
 * keyboard's background under the bar ([BarSample]) whatever the window's colour; where that is
 * translucent, or not read yet, vivo's choice stays. The background is read when vivo works the
 * tint out and each time the keyboard is shown (`onWindowShown`). The AOSP path follows the
 * keyboard's own light bar flag and is left alone.
 */
internal object ImeBarTint {
    private const val CONTROLLER = "android.inputmethodservice.NavigationBarController"
    /** After a new bar colour: time for the keyboard drawn anew to reach the screen. */
    internal const val FRESH_MS = 250L

    /** The keyboard bars of this process (main thread only). */
    private val samples = WeakHashMap<View, BarSample>()

    fun install() {
        val controller = HookDiagnostics.findClass(CONTROLLER, false, View::class.java.classLoader, FEATURE)
        val frameField = controller.requireField("mNavigationBarFrame")
        val serviceField = controller.requireField("mService")
        val destroyed = controller.requireField("mDestroyed")
        val lastColor = controller.requireField("mLastNavColor")
        val quickSwitch = InputMethodService::class.java.getDeclaredMethod("supportQuickSwitchIme").apply { isAccessible = true }
        val setTint = controller.getDeclaredMethod("setIconTintInternal", Float::class.javaPrimitiveType).apply { isAccessible = true }
        fun byFlag(self: Any) = quickSwitch.invoke(serviceField.get(self)) == true
        fun follow(self: Any, frame: View, service: InputMethodService, delay: Long = 0L) =
            samples.getOrPut(frame) { BarSample(frame) }.refresh(service, delay) { light ->
                // Read when copied: the setting or the bar may be gone meanwhile.
                if (destroyed.getBoolean(self) || frameField.get(self) !== frame || !SettingCache.on(SETTING) || !byFlag(self)) return@refresh
                // Too translucent now: vivo's own tint comes back in place of the last reading's.
                val tint = if (light == null) samples[frame]?.vivo ?: return@refresh else if (light) 1f else 0f
                val by = if (light == null) "vivo again" else "the keyboard's background, as read"
                HookDiagnostics.attempt(FEATURE, "bar tint") {
                    setTint.invoke(self, tint)
                    HookDiagnostics.applied(FEATURE, "bar buttons by $by")
                }
            }
        val hooked = HookBridge.hookAllMethods(controller, "calculateTargetDarkIntensity", object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val self = param.thisObject
                val own = param.result as? Float ?: return
                if (!SettingCache.on(SETTING) || !byFlag(self)) return
                val frame = frameField.get(self) as? View ?: return
                val service = serviceField.get(self) as? InputMethodService ?: return
                val sample = samples.getOrPut(frame) { BarSample(frame) }
                sample.vivo = own
                // A new bar colour (vivo has just stored it) is a keyboard drawn anew, a theme switch
                // say: the last reading is of the old one, and the screen still shows it. vivo's tint
                // stays until the background is read again a little later.
                val recolored = sample.recolor(lastColor.getInt(self))
                sample.light?.let {
                    param.result = if (it) 1f else 0f
                    HookDiagnostics.applied(FEATURE, "bar buttons by the keyboard's background")
                }
                follow(self, frame, service, if (recolored) FRESH_MS else 0L)
            }
        })
        if (hooked.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$CONTROLLER#calculateTargetDarkIntensity")
        // vivo works the tint out when it installs the bar, before the keyboard is ever on screen, at
        // each input start, and when the bar colour or the app's bars change. At the first nothing
        // is drawn yet, and the next may not come for a while, so the background is read each time
        // the keyboard is shown too.
        val shown = HookBridge.hookAllMethods(controller, "onWindowShown", object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val self = param.thisObject
                if (!SettingCache.on(SETTING) || destroyed.getBoolean(self) || !byFlag(self)) return
                val frame = frameField.get(self) as? View ?: return
                val service = serviceField.get(self) as? InputMethodService ?: return
                follow(self, frame, service)
            }
        })
        if (shown.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$CONTROLLER#onWindowShown")
    }
}
