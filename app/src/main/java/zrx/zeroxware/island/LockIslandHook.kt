package zrx.zeroxware.island

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.Collections
import java.util.WeakHashMap
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.VivoPlugin
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.onGlobalChange

/**
 * An iPhone-like island on the lock screen ([LockIslandView]): a capsule around the camera with a
 * padlock while the phone is locked, a Face ID ring in it while the face is scanned, and on unlock
 * the shackle turns open before the capsule shrinks back into the camera.
 *
 * It is SystemUI's own window above the notification shade, so it outlives the keyguard by the
 * length of the unlock animation. The lock screen state comes from KeyguardStateControllerImpl,
 * the face state from vivo's face unlock view (VivoFaceUnlockView in the keyguard plugin), whose
 * icon and tips above the clock are hidden (an empty clip, so the icon still takes taps to retry a
 * scan); a failed scan only shakes the island's padlock, without text. Applies live.
 */
internal object LockIslandHook {
    const val SETTING = "zeroxware_island_lock_screen"

    private const val STATE_CONTROLLER = "com.android.systemui.statusbar.policy.KeyguardStateControllerImpl"
    private const val FACE_VIEW = "com.vivo.systemuiplugin.keyguard.theme.view.VivoFaceUnlockView"

    // VivoFaceUnlockView.updateFaceIcon states.
    private const val FACE_IDLE = 1
    private const val FACE_FAILED = 2
    private const val FACE_UNLOCKED = 3
    private const val FACE_SCANNING = 4
    private const val FACE_FAIL_ANIM = 5

    /** How long the grown capsule stays after a failed scan: the length of the padlock's shake. */
    private const val FAIL_HOLD_MS = 650L
    /** How long the open lock stays before the capsule shrinks into the camera. */
    private const val OPEN_HOLD_MS = 650L
    /** WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden): above the notification shade, like ScreenDecorations. */
    private const val TYPE_NAVIGATION_BAR_PANEL = 2024

    private val EMPTY = Rect()
    private val main = Handler(Looper.getMainLooper())
    private val faceViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val hookedFaceTypes = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())

    @Volatile private var installed = false
    private var app: Application? = null
    private var power: PowerManager? = null
    private var enabled = false
    private var showing = false
    private var occluded = false
    private var face = FACE_IDLE
    /** The unlock sequence runs: open lock, hold, shrink into the camera. */
    private var unlocking = false
    /** Until then a failed scan keeps the grown capsule up for the padlock's shake. */
    private var failedUntil = 0L
    private var view: LockIslandView? = null
    private var windowShown = false

    private val finishUnlock = Runnable { view?.show(LockIslandView.Mode.HIDDEN) }

    fun install(loader: ClassLoader) {
        // SystemUI's branch runs again for other loaders of the process; the controller is in the first.
        if (installed) return
        val controller = HookDiagnostics.findClass(STATE_CONTROLLER, false, loader)
        installed = true
        val bool = Boolean::class.javaPrimitiveType
        HookBridge.hookMethod(controller.diagnosticMethod("notifyKeyguardState", bool, bool), object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val nowShowing = param.args[0] as Boolean
                val nowOccluded = param.args[1] as Boolean
                onMain { onKeyguard(nowShowing, nowOccluded) }
            }
        })
        HookBridge.hookMethod(controller.diagnosticMethod("notifyKeyguardGoingAway", bool), object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (param.args[0] == true) onMain { if (start()) unlock() }
            }
        })
        VivoPlugin.onLoaded(::hookFaceView)
    }

    private fun hookFaceView(loader: ClassLoader) {
        val type = VivoPlugin.find(loader, FACE_VIEW) ?: return
        if (!hookedFaceTypes.add(type)) return
        val conceal = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val faceView = param.thisObject as? View ?: return
                if (faceViews.add(faceView)) start()
                conceal(faceView)
            }
        }
        HookBridge.hookAllMethods(type, "onFinishInflate", conceal)
        HookBridge.hookAllMethods(type, "onAttachedToWindow", conceal)
        // updateFaceIcon(int) only forwards to updateFaceIcon(int, boolean).
        type.declaredMethods.filter { it.name == "updateFaceIcon" && it.parameterTypes.size == 2 }.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    (param.thisObject as? View)?.let(::conceal)
                    val state = param.args[0] as? Int ?: return
                    onMain { onFace(state) }
                }
            })
        }
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) action() else main.post(action)
    }

    /** First call in the process: the setting observer and the screen receiver. False while off. */
    private fun start(): Boolean {
        if (app != null) return enabled
        val application = HookDiagnostics.currentApplication() ?: return false
        app = application
        power = application.getSystemService(PowerManager::class.java)
        enabled = readEnabled(application)
        application.contentResolver.onGlobalChange(SETTING, handler = main) {
            enabled = readEnabled(application)
            synchronized(faceViews) { faceViews.toList() }.forEach(::conceal)
            if (!enabled) hideNow() else update()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    face = FACE_IDLE
                    hideNow()
                } else update()
            }
        }
        application.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            null, main, Context.RECEIVER_NOT_EXPORTED)
        IslandOffset.observe(application) { relayout() }
        HookDiagnostics.event("LockIslandHook", "REGISTERED", "lock island enabled=$enabled")
        return enabled
    }

    private fun readEnabled(context: Context) = Settings.Global.getInt(context.contentResolver, SETTING, 0) == 1

    /** vivo's face icon draws nothing while the island is on; it keeps its place and its taps. */
    private fun conceal(faceView: View) {
        if (enabled) {
            if (faceView.clipBounds != EMPTY) faceView.clipBounds = EMPTY
        } else if (faceView.clipBounds == EMPTY) faceView.clipBounds = null
    }

    private fun onKeyguard(nowShowing: Boolean, nowOccluded: Boolean) {
        val wasShowing = showing
        showing = nowShowing
        occluded = nowOccluded
        if (!start()) return
        if (nowShowing) {
            // Locked again (or never left): any unlock sequence is over.
            if (unlocking) {
                unlocking = false
                main.removeCallbacks(finishUnlock)
            }
            update()
        } else if (wasShowing) unlock()
    }

    private fun onFace(state: Int) {
        val previous = face
        face = state
        if (!start()) return
        HookDiagnostics.event("LockIslandHook", "CALLBACK", "face state $state")
        if ((state == FACE_FAILED || state == FACE_FAIL_ANIM) && previous == FACE_SCANNING && windowShown) {
            // The capsule stays grown while the padlock shakes, then rests again.
            failedUntil = SystemClock.uptimeMillis() + FAIL_HOLD_MS
            main.postDelayed(::update, FAIL_HOLD_MS)
        }
        update()
    }

    /** Shows the state the keyguard is in, or takes the island down when it should not be there. */
    private fun update() {
        if (!enabled || unlocking) return
        if (power?.isInteractive != true || !portrait()) {
            hideNow()
            return
        }
        if (showing && !occluded) {
            val failing = (face == FACE_FAILED || face == FACE_FAIL_ANIM) && SystemClock.uptimeMillis() < failedUntil
            val mode = when {
                failing -> LockIslandView.Mode.FAILED
                face == FACE_SCANNING -> LockIslandView.Mode.SCANNING
                face == FACE_UNLOCKED -> LockIslandView.Mode.UNLOCKED
                else -> LockIslandView.Mode.LOCKED
            }
            val island = ensureWindow() ?: return
            island.show(mode)
        } else if (windowShown) view?.show(LockIslandView.Mode.HIDDEN)
    }

    /** The keyguard is leaving: the lock opens (even if the island was not up yet), then it goes. */
    private fun unlock() {
        if (!enabled || unlocking) return
        if (power?.isInteractive != true || !portrait()) {
            hideNow()
            return
        }
        val island = ensureWindow() ?: return
        val alreadyOpen = island.mode == LockIslandView.Mode.UNLOCKED
        unlocking = true
        island.show(LockIslandView.Mode.UNLOCKED)
        main.removeCallbacks(finishUnlock)
        main.postDelayed(finishUnlock, if (alreadyOpen) OPEN_HOLD_MS / 2 else OPEN_HOLD_MS)
        HookDiagnostics.applied("LockIslandHook", "unlock sequence")
    }

    private fun hideNow() {
        main.removeCallbacks(finishUnlock)
        unlocking = false
        view?.reset()
        setWindowShown(false)
    }

    /** The island is laid out for the portrait cutout; vivo's keyguard does not rotate anyway. */
    private fun portrait(): Boolean = runCatching {
        app?.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation == Surface.ROTATION_0
    }.getOrDefault(true)

    private fun ensureWindow(): LockIslandView? {
        view?.let {
            setWindowShown(true)
            return it
        }
        val application = app ?: return null
        return HookDiagnostics.attempt("LockIslandHook", "lock island window") {
            val manager = application.getSystemService(WindowManager::class.java)
            val metrics = manager.currentWindowMetrics
            val bounds = metrics.bounds
            // vivo's island sizes come from a fixed density, not the display size setting.
            val unit = DisplayMetrics.DENSITY_DEVICE_STABLE / 160f
            val cutout = metrics.windowInsets.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty }
            // The punch hole sits at the bottom of vivo's cutout rectangle (as DynamicCapsuleContainer reads it).
            val anchor = if (cutout != null) {
                LockIslandView.Anchor(cutout.exactCenterX(), cutout.bottom - cutout.width() / 2f, 20 * unit, unit)
            } else LockIslandView.Anchor(bounds.width() / 2f, 22 * unit, 20 * unit, unit)
            val island = LockIslandView(application, anchor)
            island.onHidden = {
                unlocking = false
                setWindowShown(false)
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                (anchor.cy + 130 * unit).toInt(),
                TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
                windowAnimations = 0
                title = "ZeroXWareLockIsland"
            }
            // Hidden flags: show for every user, and no window move animation.
            runCatching {
                val field = WindowManager.LayoutParams::class.java.getDeclaredField("privateFlags")
                field.setInt(params, field.getInt(params) or 0x10 or 0x40)
            }
            IslandOffset.place(params, IslandOffset.current())
            island.visibility = View.GONE
            manager.addView(island, params)
            view = island
            HookDiagnostics.applied("LockIslandHook", "window added cutout=${cutout != null}")
            setWindowShown(true)
            island
        }
    }

    /** The island offset setting changed: move the window with vivo's island. */
    private fun relayout() {
        val island = view ?: return
        val params = island.layoutParams as? WindowManager.LayoutParams ?: return
        if (!IslandOffset.place(params, IslandOffset.current())) return
        HookDiagnostics.attempt("LockIslandHook", "lock island offset") {
            app?.getSystemService(WindowManager::class.java)?.updateViewLayout(island, params)
        }
    }

    private fun setWindowShown(shown: Boolean) {
        if (windowShown == shown) return
        windowShown = shown
        view?.visibility = if (shown) View.VISIBLE else View.GONE
    }
}
