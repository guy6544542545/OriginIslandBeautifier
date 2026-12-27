package zrx.zeroxware.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.Process
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod

/**
 * Google's feed (Discover) on the −1 screen in place of vivo's Hiboard.
 *
 * vivo's launcher drives its −1 screen through `HiboardOverlayClient`, a fork of Google's launcher
 * client: it binds a service, hands it the launcher window's layout params and a callback, and
 * forwards the workspace scroll. The fork kept the codes of Google's first nine calls (startScroll
 * … openOverlay) but renamed the interface, added vivo's own calls, and measures the scroll both
 * ways in pixels of the −1 page instead of Google's share of it. A drag ends not with endScroll
 * but with `onScrollEvent` for the lifted finger, after which Hiboard settles the page itself:
 * Google gets its endScroll there, or the feed stays where the finger left it. The CN launcher has
 * no Google client of its own (`switchGoogle` is left over and nothing calls it).
 *
 * With [SETTING] on, the client binds the Google app's overlay service
 * (`com.android.launcher3.WINDOW_OVERLAY`) instead of Hiboard, and gets, in place of vivo's binder
 * proxy, a [FeedBridge] that speaks Google's protocol, with a [FeedCallback] binder that hands Google's
 * scroll and status back to vivo's callback. vivo lets the −1 page open only after Hiboard said
 * its data is ready (`hiboardDataPrepared`, otherwise a "preparing" toast); the bridge says so once
 * Google reports the overlay attached. A swipe back from the open feed is Google's alone: vivo
 * hears of it from Hiboard as `startScrollFromHiboard` / `endScrollFromHiboard`, which the bridge
 * makes up around Google's scroll. A drag from the launcher stays open on vivo's side until
 * Hiboard, having settled the page, calls `endScrollFromLauncher`: only then does the launcher
 * note whether the −1 page is shown and take the next drag as a new one (with startScroll). The
 * bridge makes that call up once Google has settled the feed after the lift. Hiboard-only calls
 * (widgets, scale, colours, the switch icon) do nothing.
 *
 * The service intent is read when the launcher builds its client: the setting applies after the
 * launcher restarts. The Google app serves its feed to system launchers; vivo's is one.
 */
internal object GoogleFeed {
    const val SETTING = "zeroxware_google_feed"

    const val TAG = "GoogleFeed"
    private const val CLIENT = "com.vivo.jovi.remoteservice.launcherclient.HiboardOverlayClient"
    private const val VIVO_OVERLAY = "com.vivo.jovi.remoteservice.launcherclient.ILauncherOverlay"
    private const val VIVO_CALLBACK = "com.vivo.jovi.remoteservice.launcherclient.ILauncherOverlayCallback"

    private const val GOOGLE = "com.google.android.googlequicksearchbox"
    private const val ACTION = "com.android.launcher3.WINDOW_OVERLAY"
    /** The interface descriptor of Google's overlay binder. */
    const val OVERLAY = "com.google.android.libraries.launcherclient.ILauncherOverlay"
    /** Client protocol and client version the launcher client of Google's library sends. */
    private const val PROTOCOL = 7
    private const val CLIENT_VERSION = 9

    private val installed = AtomicBoolean(false)
    @Volatile private var home: WeakReference<Activity>? = null
    /** The client of this launcher binds Google's service; only then are Google binders bridged. */
    @Volatile private var bound = false
    /** Google's `service.api.version`, read with the intent. */
    @Volatile private var api = 1

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        val client = HookDiagnostics.findClass(CLIENT, false, loader)
        val overlay = HookDiagnostics.findClass(VIVO_OVERLAY, false, loader)
        val stub = HookDiagnostics.findClass("$VIVO_OVERLAY\$Stub", false, loader)
        val calls = HiboardCalls(HookDiagnostics.findClass(VIVO_CALLBACK, false, loader))

        // The intent is a field initialiser: the activity must be known before it runs.
        HookBridge.hookAllConstructors(client, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                (param.args.firstOrNull() as? Activity)?.let { home = WeakReference(it) }
            }
        })
        HookBridge.hookMethod(client.diagnosticMethod("getServiceIntent"), object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                bound = false
                if (!SettingCache.on(SETTING)) return
                val context = home?.get() ?: HookDiagnostics.currentApplication() ?: return
                val intent = serviceIntent(context)
                val service = context.packageManager.resolveService(intent, PackageManager.GET_META_DATA)
                if (service == null) {
                    HookDiagnostics.event(TAG, "NOT_APPLIED", "the Google app has no feed service; Hiboard stays")
                    return
                }
                api = service.serviceInfo?.metaData?.getInt("service.api.version", 1) ?: 1
                bound = true
                param.result = intent
                HookDiagnostics.applied(TAG, "binds the Google feed, api $api")
            }
        })
        HookBridge.hookMethod(stub.diagnosticMethod("asInterface", IBinder::class.java), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!bound) return
                val binder = param.args[0] as? IBinder ?: return
                val descriptor = runCatching { binder.interfaceDescriptor }.getOrNull()
                if (descriptor != OVERLAY) {
                    HookDiagnostics.event(TAG, "NOT_APPLIED", "overlay binder is $descriptor")
                    return
                }
                param.result = Proxy.newProxyInstance(overlay.classLoader, arrayOf(overlay), FeedBridge(binder, api, calls) { home?.get() })
                HookDiagnostics.applied(TAG, "Google feed connected")
            }
        })
        // The connection calls asInterface directly: compiled code may have it inlined.
        HookDiagnostics.optional(TAG, "onServiceConnected") {
            val connection = client.getDeclaredField("mServiceConnection").type
            connection.getDeclaredMethod("onServiceConnected", ComponentName::class.java, IBinder::class.java)
        }?.let { HookBridge.deoptimize(TAG, it) }
    }

    private fun serviceIntent(context: Context): Intent {
        val uri = Uri.parse("app://${context.packageName}:${Process.myUid()}").buildUpon()
            .appendQueryParameter("v", PROTOCOL.toString())
            .appendQueryParameter("cv", CLIENT_VERSION.toString())
            .build()
        return Intent(ACTION).setPackage(GOOGLE).setData(uri)
    }
}
