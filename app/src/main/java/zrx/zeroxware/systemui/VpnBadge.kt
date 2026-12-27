package zrx.zeroxware.systemui

import android.graphics.drawable.Icon
import android.view.View
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.R
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter

/**
 * The status bar VPN badge reads "ZrX" instead of "VPN". `StatusBarSignalPolicy` puts SystemUI's
 * `vivo_vpn_white` into the vpn slot (CN firmware; overseas builds use a key glyph), and every
 * status bar icon is loaded in `StatusBarIconView.getIcon(StatusBarIcon)`. That call gets a copy
 * of the icon pointing at the module's badge, so vivo's scaling and dark/light tint still apply
 * and the view's own `mIcon` stays vivo's.
 */
object VpnBadge {
    private const val ICON_VIEW = "com.android.systemui.statusbar.StatusBarIconView"
    private const val STATUS_ICON = "com.android.internal.statusbar.StatusBarIcon"
    private const val VPN_DRAWABLE = "vivo_vpn_white"

    @Volatile private var vpnId = 0
    @Volatile private var badge: Icon? = null

    fun install(loader: ClassLoader) {
        val view = HookDiagnostics.findClass(ICON_VIEW, false, loader)
        val statusIcon = HookDiagnostics.findClass(STATUS_ICON, false, loader)
        val field = statusIcon.getField("icon")
        val clone = statusIcon.getMethod("clone")
        val getIcon = view.getDeclaredMethod("getIcon", statusIcon)
        HookBridge.hookMethod(getIcon, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val source = param.args[0] ?: return
                val icon = field.get(source) as? Icon ?: return
                if (icon.type != Icon.TYPE_RESOURCE) return
                if (icon.resId != vpnId(param.thisObject as View) || icon.resPackage != HookRouter.SYSTEMUI) return
                val copy = clone.invoke(source)
                field.set(copy, badge())
                param.args[0] = copy
            }
        })
        HookDiagnostics.applied("VpnBadge", "StatusBarIconView.getIcon")
    }

    private fun vpnId(view: View): Int = vpnId.takeIf { it != 0 }
        ?: view.resources.getIdentifier(VPN_DRAWABLE, "drawable", HookRouter.SYSTEMUI).also { vpnId = it }

    private fun badge(): Icon = badge ?: Icon.createWithResource(BuildConfig.APPLICATION_ID, R.drawable.ic_status_vpn_zrx).also { badge = it }
}
