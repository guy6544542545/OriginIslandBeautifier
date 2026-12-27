package zrx.zeroxware.system

import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.view.KeyEvent
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.system.EdgeKeys.ACTION_KEY
import zrx.zeroxware.system.EdgeKeys.EXTRA_DOWN
import zrx.zeroxware.system.EdgeKeys.EXTRA_KEY
import zrx.zeroxware.system.EdgeKeys.FEATURE
import zrx.zeroxware.system.EdgeKeys.KEY_COUNT
import zrx.zeroxware.system.EdgeKeys.KEY_POWER
import zrx.zeroxware.system.EdgeKeys.KEY_VOLUME_UP
import zrx.zeroxware.system.EdgeKeys.SETTING_ENABLED
import zrx.zeroxware.system.EdgeKeys.SETTING_POWER_ASSISTANT

/**
 * system_server side of [EdgeKeys]: watches interceptKeyBeforeQueueing at every layer a key passes (the input manager, the WM
 * callback, the policy). Each edge of each key is forwarded once; auto-repeat is ignored.
 */
internal object EdgeKeysRelay {
    /** Android key codes in KEY_ order: the index is the key number SystemUI gets. */
    private val OUR_KEYS = intArrayOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_POWER)

    private val installed = AtomicBoolean(false)

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        val relay = KeyRelay()
        val hook = object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val event = param.args.getOrNull(0) as? KeyEvent ?: return
                val key = OUR_KEYS.indexOf(event.keyCode).takeIf { it >= 0 } ?: return
                val pressed = event.action == KeyEvent.ACTION_DOWN
                if (pressed && event.repeatCount > 0 || !pressed && event.action != KeyEvent.ACTION_UP) return
                relay.edge(key, pressed)
            }
        }
        val layers = listOf(
            "com.android.server.input.InputManagerService",
            "com.android.server.wm.InputManagerCallback",
            "com.android.server.policy.PhoneWindowManager",
        )
        val hooked = layers.filter { name ->
            val type = runCatching { HookDiagnostics.findClass(name, false, loader, FEATURE) }.getOrNull() ?: return@filter false
            runCatching { HookBridge.hookAllMethods(type, "interceptKeyBeforeQueueing", hook) }.getOrNull().orEmpty().isNotEmpty()
        }
        HookDiagnostics.event(FEATURE, "INSTALLED", "system_server key layers: ${hooked.ifEmpty { listOf("none") }}")
    }
}

/** Sends key edges to SystemUI from its own thread, dropping repeats of the same state. */
private class KeyRelay {
    private val handler = Handler(HandlerThread("ZeroXWareEdgeKeys").apply { start() }.looper)
    private val state = BooleanArray(KEY_COUNT)
    private var enabled = false
    private var assistant = false
    private var enabledReadAt = 0L

    fun edge(key: Int, down: Boolean) = handler.post {
        if (state[key] == down) return@post
        state[key] = down
        val context = systemServerContext() ?: return@post
        val now = SystemClock.uptimeMillis()
        if (now - enabledReadAt > 1500L) {
            val resolver = context.contentResolver
            enabled = runCatching { Settings.Global.getInt(resolver, SETTING_ENABLED, 0) == 1 }.getOrDefault(false)
            assistant = runCatching { Settings.Global.getInt(resolver, SETTING_POWER_ASSISTANT, 0) == 1 }.getOrDefault(false)
            enabledReadAt = now
        }
        // Releases always go out, so a dent never stays in after the feature is turned off.
        // The power assistant needs real power presses even with the dents off, and volume up's
        // too: power with volume up is the power menu chord, not a hold.
        if (down && !enabled && !(assistant && (key == KEY_POWER || key == KEY_VOLUME_UP))) return@post
        val edge = Intent(ACTION_KEY).apply {
            `package` = HookRouter.SYSTEMUI
            flags = Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND
            putExtra(EXTRA_DOWN, down)
            putExtra(EXTRA_KEY, key)
        }
        HookDiagnostics.attempt(FEATURE, "key broadcast") { context.sendBroadcastAsUser(edge, everyone) }
    }

    /** UserHandle.ALL is hidden from the SDK. */
    private val everyone by lazy { UserHandle::class.java.getField("ALL").get(null) as UserHandle }
}
