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
import zrx.zeroxware.system.ImeSwitchKey.NAV_BAR
import zrx.zeroxware.system.ImeSwitchKey.SETTING_SWAP

/**
 * The bar's two buttons trade places ([SETTING_SWAP]). `NavigationBarInflaterView
 * .getDefaultLayout` gives the bar's three groups: on vivo's quick switch path
 * `ime_switcher[70AC];home_handle;back[70AC]` (globe left, hide right), on AOSP's the other way
 * round. The first and last groups swap. A bar already built is laid out again at once the way
 * its own `onFinishInflate` does it (`clearViews`, `inflateLayout`): `ButtonDispatcher.addView`
 * gives the new buttons their icon, tint, visibility and listeners back. Not the globe's link to
 * its `NavigationBarView`, which only `setService` makes (once, when vivo installs the bar) and
 * which hold, slide and release in vivo's list needs: it is made again here.
 */
internal object ImeBarSwap {
    private const val INFLATER = "android.inputmethodservice.navigationbar.NavigationBarInflaterView"

    fun install() {
        val inflater = HookDiagnostics.findClass(INFLATER, false, View::class.java.classLoader, FEATURE)
        val clearViews = inflater.getDeclaredMethod("clearViews").apply { isAccessible = true }
        val inflateLayout = inflater.getDeclaredMethod("inflateLayout", String::class.java).apply { isAccessible = true }
        val navBar = HookDiagnostics.findClass(NAV_BAR, false, View::class.java.classLoader, FEATURE)
        val navService = navBar.requireField("mService")
        val setService = navBar.getDeclaredMethod("setService", InputMethodService::class.java).apply { isAccessible = true }
        fun relink(bar: View) {
            var parent = bar.parent
            while (parent != null && !navBar.isInstance(parent)) parent = parent.parent
            val service = parent?.let(navService::get)
                ?: return HookDiagnostics.event(FEATURE, "NOT_APPLIED", "globe not linked to its bar after relayout")
            setService.invoke(parent, service)
        }
        fun layOutAgain(bar: View) = HookDiagnostics.attempt(FEATURE, "button swap relayout") {
            clearViews.invoke(bar)
            // A null layout makes inflateLayout ask getDefaultLayout, the hook below, again.
            inflateLayout.invoke(bar, *arrayOf<Any?>(null))
            relink(bar)
        }
        val hooked = HookBridge.hookAllMethods(inflater, "getDefaultLayout", object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val layout = param.result as? String ?: return
                val view = param.thisObject as? View ?: return
                inflaters[view] = true
                if (!watching) watching = SettingCache.onChange(SETTING_SWAP) { inflaters.keys.toList().forEach(::layOutAgain) }
                if (!SettingCache.on(SETTING_SWAP)) return
                val groups = layout.split(';')
                if (groups.size != 3) return HookDiagnostics.event(FEATURE, "NOT_APPLIED", "bar layout $layout")
                param.result = "${groups[2]};${groups[1]};${groups[0]}"
                HookDiagnostics.applied(FEATURE, "bar buttons swapped")
            }
        })
        if (hooked.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$INFLATER#getDefaultLayout")
    }

    /** The keyboard bars' layout views of this process (main thread only). */
    private val inflaters = WeakHashMap<View, Boolean>()

    private var watching = false
}
