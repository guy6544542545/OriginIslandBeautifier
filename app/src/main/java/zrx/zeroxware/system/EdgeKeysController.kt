package zrx.zeroxware.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.system.EdgeKeys.KEY_COUNT
import zrx.zeroxware.system.EdgeKeys.KEY_POWER
import zrx.zeroxware.system.EdgeKeys.KEY_VOLUME_DOWN
import zrx.zeroxware.system.EdgeKeys.KEY_VOLUME_UP

/**
 * SystemUI side of [EdgeKeys]: takes key edges, keeps the dent overlay in step with them and with
 * the settings, and runs the power-hold assistant. Everything runs on SystemUI's main thread.
 */
internal class EdgeKeysController(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var overlay: DentOverlay? = null
    /** When the screen last started waking up; the press that woke it is never drawn. */
    private var wokeAt = 0L
    /** Keys pressed while the screen was dark: their release draws nothing either. */
    private val unseen = BooleanArray(KEY_COUNT)
    private var enabled = false
    private var assistant = false

    /** Real edges arrive (system_server or the daemon): the guessed ones are not needed. */
    @Volatile private var realKeys = false
    /** Last real state per key; volume up comes from two input devices on the X300. */
    private val realDown = BooleanArray(KEY_COUNT)
    /** Guessed presses in progress, released after a timeout that repeats keep pushing back. */
    private val guessedDown = BooleanArray(KEY_COUNT)
    private val guessedRelease = Array(KEY_COUNT) { key ->
        Runnable {
            guessedDown[key] = false
            overlay?.key(key, false)
        }
    }
    private val volumeSeen = HashMap<Int, Int>()
    private val volumeWay = HashMap<Int, Int>()

    private var powerDownAt = 0L
    /** Volume up was down together with power during this power press. */
    private var chordInPress = false
    private var assistantAt = 0L
    private val assistantTimer = Runnable {
        if (!powerHeldForAssistant()) return@Runnable
        dropPowerGesture()
        openAssistant()
    }
    /** Safety net: the dents never stay out for good if the calibration screen dies. */
    private val editExpiry = Runnable { overlay?.hold(false) }

    fun start() {
        readSettings()
        askForDaemon()
        for (stream in WATCHED_STREAMS) runCatching { volumeSeen[stream] = audio.getStreamVolume(stream) }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = onRealEdge(intent)
        }, IntentFilter(EdgeKeys.ACTION_KEY), EdgeKeys.SENDER_PERMISSION, main, Context.RECEIVER_EXPORTED)
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) = onSetting(uri?.lastPathSegment)
        }
        for (key in OBSERVED) context.contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        HookDiagnostics.event(EdgeKeys.FEATURE, "INSTALLED", "SystemUI overlay ready, enabled=$enabled")
    }

    private fun readSettings() {
        enabled = flag(EdgeKeys.SETTING_ENABLED)
        assistant = flag(EdgeKeys.SETTING_POWER_ASSISTANT)
    }

    private fun flag(key: String) = Settings.Global.getInt(context.contentResolver, key, 0) == 1

    private fun onRealEdge(intent: Intent) {
        realKeys = true
        val key = intent.getIntExtra(EdgeKeys.EXTRA_KEY, -1)
        if (key !in 0 until KEY_COUNT) return
        val down = intent.getBooleanExtra(EdgeKeys.EXTRA_DOWN, false)
        if (realDown[key] == down) return
        realDown[key] = down
        if (key == KEY_POWER && down) chordInPress = realDown[KEY_VOLUME_UP]
        if (key == KEY_VOLUME_UP && down && realDown[KEY_POWER]) chordInPress = true
        if (key == KEY_POWER) {
            if (down) powerDownAt = SystemClock.uptimeMillis()
            main.removeCallbacks(assistantTimer)
            if (down && assistant) main.postDelayed(assistantTimer, ASSIST_HOLD_MS)
        }
        if (!enabled) return
        // A guessed press of this key gives way to the real one.
        main.removeCallbacks(guessedRelease[key])
        guessedDown[key] = false
        // Frames stop while the screen is dark: a dent started then (by the press that wakes it, by
        // volume in the dark) would show once the screen is on, after the key was released.
        if (down && (!screenOn() || SystemClock.uptimeMillis() - wokeAt < WAKE_QUIET_MS)) {
            unseen[key] = true
            return
        }
        if (!down && unseen[key]) {
            unseen[key] = false
            return
        }
        dents().key(key, down)
    }

    private fun screenOn(): Boolean =
        runCatching { displays.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON }.getOrDefault(true)

    /**
     * The screen starts waking up (binder thread). A dent drawn for the waking press, if its
     * press got here before the display state changed, goes at once.
     */
    fun onWake() = main.post {
        wokeAt = SystemClock.uptimeMillis()
        overlay?.let { if (!it.holding) it.clear() }
        // The calibration screen keeps its dents out once the screen is back.
        main.postDelayed({
            if (enabled && flag(EdgeKeys.SETTING_EDIT) && screenOn() && overlay?.holding != true) dents().hold(true)
        }, WAKE_QUIET_MS)
    }

    /**
     * The screen starts going to sleep (binder thread). The overlay window goes right away:
     * hiding the view needs a frame, and with the display off its last frame (a dent half way
     * out) would stay on the surface and show when the screen comes back.
     */
    fun onSleep() = main.post {
        for (key in 0 until KEY_COUNT) {
            main.removeCallbacks(guessedRelease[key])
            guessedDown[key] = false
        }
        val view = overlay ?: return@post
        overlay = null
        view.clear()
        HookDiagnostics.attempt(EdgeKeys.FEATURE, "remove dents on sleep") {
            context.getSystemService(WindowManager::class.java).removeViewImmediate(view)
        }
    }

    private fun onSetting(name: String?) {
        readSettings()
        if (name == EdgeKeys.SETTING_ENABLED || name == EdgeKeys.SETTING_POWER_ASSISTANT) askForDaemon()
        if (!enabled) {
            overlay?.clear()
            return
        }
        val view = dents()
        view.reload()
        val calibrating = flag(EdgeKeys.SETTING_EDIT)
        if (calibrating != view.holding) view.hold(calibrating)
        main.removeCallbacks(editExpiry)
        if (calibrating) {
            main.postDelayed(editExpiry, EDIT_EXPIRY_MS)
            return
        }
        // Sliders in the app show where the dent now sits.
        val moved = EdgeKeys.SPOTS.firstOrNull { name == it.position || name == it.leftSide }
        when {
            moved != null -> view.flash(moved.index)
            name == EdgeKeys.SETTING_DEPTH -> for (k in 0 until KEY_COUNT) view.flash(k)
        }
    }

    /** The app holds root: it starts or stops the key daemon to match the settings. */
    private fun askForDaemon() {
        val intent = Intent(PopOutKeyDaemon.ACTION_ENSURE)
            .setClassName(BuildConfig.APPLICATION_ID, PopOutDaemonReceiver::class.java.name)
            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { context.sendBroadcast(intent) }
            .onFailure { HookDiagnostics.event(EdgeKeys.FEATURE, "NOT_APPLIED", "key daemon request", it) }
    }

    /** A key-driven volume change (binder thread). Which key it was follows from how the level moved. */
    fun onVolumeKey(stream: Int) = main.post {
        if (realKeys || !enabled) return@post
        val level = runCatching { audio.getStreamVolume(stream) }.getOrNull() ?: return@post
        val before = volumeSeen.put(stream, level)
        val top = runCatching { audio.getStreamMaxVolume(stream) }.getOrDefault(Int.MAX_VALUE)
        val bottom = runCatching { audio.getStreamMinVolume(stream) }.getOrDefault(0)
        // At either end the level stays put; the end itself says which way the key pushed.
        val way = when {
            before != null && level != before -> if (level > before) 1 else -1
            level >= top -> 1
            level <= bottom -> -1
            else -> volumeWay[stream] ?: 1
        }
        volumeWay[stream] = way
        guess(if (way > 0) KEY_VOLUME_UP else KEY_VOLUME_DOWN, VOLUME_GUESS_MS)
    }

    private fun guess(key: Int, holdMs: Long) {
        if (!screenOn()) return
        main.removeCallbacks(guessedRelease[key])
        if (!guessedDown[key]) {
            guessedDown[key] = true
            dents().key(key, true)
            HookDiagnostics.applied(EdgeKeys.FEATURE, "guessed key $key")
        }
        main.postDelayed(guessedRelease[key], holdMs)
    }

    /**
     * Power is held with the assistant on. Power together with volume up opens the power menu
     * ([Keys.POWER_VOLUME_UP]) within the chord's 150 ms, sometimes before volume up's edge gets
     * here: a menu that soon after the press is the chord, not a hold. A press that had volume up
     * with it at any time ([chordInPress]) is the chord too, even once volume up is let go first.
     */
    fun powerHeldForAssistant() = assistant && realDown[KEY_POWER] && !realDown[KEY_VOLUME_UP] && !chordInPress &&
        SystemClock.uptimeMillis() - powerDownAt >= CHORD_GRACE_MS

    /**
     * vivo sleeps on the power key's release unless its gesture detector dropped the press, which
     * it does when another key goes down meanwhile. KEYCODE_UNKNOWN is that key: nothing binds it.
     */
    private fun dropPowerGesture() = HookDiagnostics.attempt(EdgeKeys.FEATURE, "drop power gesture") {
        val input = context.getSystemService(InputManager::class.java)
        val inject = InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        val time = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = KeyEvent(time, time, action, KeyEvent.KEYCODE_UNKNOWN, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)
            inject.invoke(input, event, INJECT_ASYNC)
        }
        HookDiagnostics.applied(EdgeKeys.FEATURE, "power gesture dropped for assistant")
    }

    /**
     * On the lock screen vivo has no long press, so the release after the assistant opened still
     * sleeps. Shortly after an assistant start that sleep is undone: wake up and open it again.
     */
    fun onPowerSleep() {
        if (SystemClock.uptimeMillis() - assistantAt > ASSIST_SLEEP_GRACE_MS) return
        assistantAt = 0L
        main.post {
            HookDiagnostics.attempt(EdgeKeys.FEATURE, "assistant wake") {
                val power = context.getSystemService(PowerManager::class.java)
                PowerManager::class.java
                    .getMethod("wakeUp", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
                    .invoke(power, SystemClock.uptimeMillis(), WAKE_REASON_APPLICATION, "zeroxware:assistant")
            }
            main.postDelayed({
                openAssistant()
                assistantAt = 0L
            }, REOPEN_MS)
        }
    }

    private fun openAssistant() {
        assistantAt = SystemClock.uptimeMillis()
        dents().performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val extras = Bundle().apply { putInt("invocation_type", INVOCATION_POWER_LONG_PRESS) }
        val manager = EdgeKeysHook.assistManager?.get()
        val viaManager = manager != null && runCatching {
            manager.javaClass.getMethod("startAssist", Bundle::class.java).invoke(manager, extras)
        }.onFailure { HookDiagnostics.event(EdgeKeys.FEATURE, "CALLBACK_ERROR", "startAssist", it) }.isSuccess
        if (!viaManager) HookDiagnostics.attempt(EdgeKeys.FEATURE, "assist intent") {
            context.startActivity(Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtras(extras))
        }
        HookDiagnostics.applied(EdgeKeys.FEATURE, "assistant opened by power hold (manager=${manager != null})")
    }

    /** The overlay, added on first use: full screen, untouchable, above everything. */
    private fun dents(): DentOverlay = overlay ?: DentOverlay(context).also { view ->
        view.visibility = View.GONE
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            TYPE_SECURE_SYSTEM_OVERLAY, flags, PixelFormat.TRANSLUCENT,
        ).apply {
            title = "ZeroXWareEdgeKeys"
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        context.getSystemService(WindowManager::class.java).addView(view, params)
        overlay = view
    }

    private companion object {
        val OBSERVED = listOf(
            EdgeKeys.SETTING_ENABLED, EdgeKeys.SETTING_POWER_ASSISTANT, EdgeKeys.SETTING_EDIT, EdgeKeys.SETTING_DEPTH,
        ) + EdgeKeys.PLACEMENT_SETTINGS
        val WATCHED_STREAMS = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_VOICE_CALL,
            AudioManager.STREAM_ALARM, AudioManager.STREAM_NOTIFICATION
        )
        /** Hidden WindowManager type: a system overlay that stays above secure windows. */
        const val TYPE_SECURE_SYSTEM_OVERLAY = 2015
        const val EDIT_EXPIRY_MS = 5 * 60_000L
        /** Longer than the auto-repeat gap, so a held volume key reads as one press. */
        const val VOLUME_GUESS_MS = 180L
        /** After the screen starts waking, how long presses are taken for the one that woke it. */
        const val WAKE_QUIET_MS = 600L
        const val ASSIST_HOLD_MS = 500L
        /** Past `KeyCombinationManager`'s 150 ms for the second key, short of the 500 ms hold. */
        const val CHORD_GRACE_MS = 250L
        const val ASSIST_SLEEP_GRACE_MS = 1500L
        /** From waking the screen again to opening the assistant again. */
        const val REOPEN_MS = 350L
        /** PowerManager.WAKE_REASON_APPLICATION. */
        const val WAKE_REASON_APPLICATION = 2
        /** AssistUtils.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS. */
        const val INVOCATION_POWER_LONG_PRESS = 6
        /** InputManager.INJECT_INPUT_EVENT_MODE_ASYNC. */
        const val INJECT_ASYNC = 0
    }
}
