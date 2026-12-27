package zrx.zeroxware.notificationcenter

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import java.lang.ref.WeakReference
import kotlin.math.abs
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.island.Torch

/**
 * The two quick tool buttons of the lock screen look ([SheetLock]), the torch and the camera or
 * what else vivo's settings put there. A press on one is the sheet's from its start, as on vivo's
 * lock screen: held, it acts; pulled up, the torch's button follows the finger and switches the
 * torch at the let-go past half vivo's pull (or on a quick fling), and an app button (the camera)
 * takes the sheet up, its app coming past vivo's whole pull.
 */
internal object SheetTools {
    private const val FEATURE = SheetLock.FEATURE

    private const val CAMERA = "com.android.camera"
    /** vivo's pull for its lock screen to go up (the plugin's dimen), and a stand-in if it has none. */
    private const val PULL = "vivo_keyguard_view_unlock_distance_threshold"
    private const val PULL_PX = 150f
    /** vivo's quick fling on its lock screen, px/s. */
    private const val FLING_PX_S = 5000f
    private const val LIFT_BACK_MS = 380L
    /** A touch this close to a button is on it, dp. */
    private const val PAD_DP = 6f

    private enum class Button(val getter: String) {
        LEFT("getLeftQuickToolInfo"), RIGHT("getRightQuickToolInfo");

        val view: View? get() = if (this == LEFT) KeyguardViews.leftTool else KeyguardViews.rightTool
    }

    /** Where a pull from a button goes: nowhere yet, the button up, the sheet up, or it is dropped. */
    private enum class Pull { PRESS, LIFT, SHEET, DROPPED }

    /** A press on a button: where it went down, null for none. */
    private var from: Pair<Float, Float>? = null
    private var button = Button.LEFT
    private var pull = Pull.PRESS
    private var lastY = 0f
    private var tracker: VelocityTracker? = null

    /** The button waits for the press to become a long one. */
    private var pressed = false
    /** The button held under the finger has acted (a long press) and does nothing more on this touch. */
    private var pressFired = false
    private var pressHost: WeakReference<View>? = null
    private val longPress = Runnable {
        val host = pressHost?.get()
        if (!pressed || host == null) return@Runnable
        pressed = false
        pressFired = true
        host.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        act(host.context)
    }
    private var liftAnimator: ValueAnimator? = null

    private val main = Handler(Looper.getMainLooper())
    private var torch: Torch? = null
    private var torchOn = false
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torch?.id) torchOn = enabled
        }
    }

    /** The sheet comes: the torch's state is followed. */
    fun show(context: Context) {
        runCatching {
            val light = torch ?: Torch(context).also { torch = it }
            light.listen(torchCallback, main)
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "torch state", it) }
    }

    /** The sheet is gone: the buttons are back in their places. */
    fun hide() {
        cancelPress()
        liftAnimator?.cancel()
        for (button in Button.values()) button.view?.translationY = 0f
        runCatching { torch?.stopListening(torchCallback) }
    }

    /** True when [event] goes down on a button, which takes the touch. */
    fun down(window: View, event: MotionEvent): Boolean {
        if (!CoverSheet.lockLook || !CoverSheet.openOrOpening()) return false
        button = buttonAt(event.rawX, event.rawY) ?: return false
        press(window)
        pull = Pull.PRESS
        lastY = event.rawY
        tracker = VelocityTracker.obtain().also { it.addMovement(event) }
        from = event.rawX to event.rawY
        return true
    }

    /** The button's touch goes on, the sheet already following the finger. */
    fun track(event: MotionEvent) {
        tracker?.addMovement(event)
    }

    /** True while a button has the touch. */
    fun move(window: View, event: MotionEvent): Boolean {
        val (x, y) = from ?: return false
        track(event)
        val step = event.rawY - lastY
        lastY = event.rawY
        if (pull == Pull.LIFT) lift(step)
        if (pull != Pull.PRESS) return true
        val slop = ViewConfiguration.get(window.context).scaledTouchSlop
        val dx = event.rawX - x
        val dy = event.rawY - y
        if (abs(dx) <= slop && abs(dy) <= slop) return true
        cancelPress()
        if (dy >= 0f || abs(dx) >= abs(dy)) {
            // Down or sideways: the rest of the touch does nothing.
            pull = Pull.DROPPED
        } else if (startsApp()) {
            pull = Pull.SHEET
            CoverSheet.takeUp(event.rawY)
        } else {
            pull = Pull.LIFT
            lift(dy)
        }
        return true
    }

    /** True when the touch was a button's to its end; a sheet pulled up from one lets go as after any pull of its own. */
    fun up(window: View, event: MotionEvent): Boolean {
        val (_, y) = from ?: return false
        track(event)
        tracker?.computeCurrentVelocity(1000)
        val speed = tracker?.yVelocity ?: 0f
        dropPull()
        cancelPress()
        val pulled = if (event.actionMasked == MotionEvent.ACTION_UP) event.rawY - y else 0f
        if (pull == Pull.SHEET) {
            if (pulled < 0f && (abs(speed) >= FLING_PX_S || -pulled > pullDistance())) {
                CoverSheet.closeForApp()
                if (!pressFired) act(window.context)
            }
            return false
        }
        springBack()
        if (pull == Pull.LIFT) release(window, pulled, speed)
        return true
    }

    /** The touch is a button's no more. */
    fun dropPull() {
        from = null
        tracker?.recycle()
        tracker = null
    }

    private fun buttonAt(x: Float, y: Float): Button? {
        val mirror = SheetLock.buttons ?: return null
        val panel = CoverSheet.panel ?: return null
        val at = IntArray(2).also(mirror::getLocationOnScreen)
        val place = FloatArray(2)
        val pad = PAD_DP * mirror.resources.displayMetrics.density
        return Button.values().firstOrNull {
            val view = it.view ?: return@firstOrNull false
            if (view.visibility != View.VISIBLE || view.width <= 0) return@firstOrNull false
            if (SheetMirror.shownAlpha(view, panel) <= 0f || !view.placeIn(panel, place)) return@firstOrNull false
            val left = at[0] + place[0] - pad
            val top = at[1] + place[1] - pad
            x >= left && x <= left + view.width + 2 * pad && y >= top && y <= top + view.height + 2 * pad
        }
    }

    /** Held for a long press, the button does what vivo's lock screen does with it. */
    private fun press(host: View) {
        cancelPress()
        pressFired = false
        pressed = true
        pressHost = WeakReference(host)
        host.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun cancelPress() {
        pressed = false
        pressHost?.get()?.removeCallbacks(longPress)
    }

    /**
     * Whether the button starts an app (the camera; vivo's `isStartActivity`): pulled up, the lock
     * screen goes up with the finger and the app comes on a long enough pull. The torch's button
     * goes up alone ([lift]).
     */
    private fun startsApp(): Boolean =
        runCatching { info()?.let { it.javaClass.getMethod("isStartActivity").invoke(it) as? Boolean } }.getOrNull() ?: true

    /** An app button opens its app past this pull, px; the torch's button acts past its half. */
    private fun pullDistance(): Float = KeyguardViews.dimen(PULL) ?: PULL_PX

    /**
     * The button follows the finger up by [dy] px (this move's step), as vivo's quick tool does
     * (`QuickToolTouchController.onTouchMove`): up it gets slower the higher it is, never below its
     * place nor higher than one and a half times its height over the bar's top.
     */
    private fun lift(dy: Float) {
        val view = button.view ?: return
        liftAnimator?.cancel()
        var step = dy
        if (step < 0f) step *= 0.95f / (abs(view.translationY) / 25f + 1f) + 0.05f
        val room = (view.top - (view.height * 0.2f).toInt()).takeIf { it > 0 } ?: view.top
        val highest = if (room > 0) -1.5f * room else -3f * view.height
        view.translationY = (view.translationY + step).coerceIn(highest, 0f)
        SheetLock.buttons?.invalidate()
    }

    /** The button goes back to its place, close to vivo's spring (damping 0.7, stiffness 650). */
    private fun springBack() {
        val view = button.view ?: return
        val up = view.translationY
        if (up == 0f) return
        liftAnimator?.cancel()
        liftAnimator = ValueAnimator.ofFloat(up, 0f).apply {
            duration = LIFT_BACK_MS
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                view.translationY = it.animatedValue as Float
                SheetLock.buttons?.invalidate()
            }
            start()
        }
    }

    /**
     * The finger left the lifted button after a pull of [pulled] px (up negative) at [speed] px/s:
     * the torch and the like act if the pull went up past half vivo's pull or was quick, as vivo's
     * `startUpSpecialApp` does.
     */
    private fun release(window: View, pulled: Float, speed: Float) {
        if (pressFired || pulled >= 0f || startsApp()) return
        if (abs(speed) < FLING_PX_S && abs(pulled) <= pullDistance() / 2f) return
        window.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        act(window.context)
    }

    private fun info(): Any? {
        val tools = KeyguardViews.tools ?: return null
        return HookDiagnostics.optional(FEATURE, "quick tool info") { tools.javaClass.getMethod(button.getter).invoke(tools) }
    }

    /** The torch on or off, the camera, or the app vivo's button starts. */
    private fun act(context: Context) {
        val info = info() ?: return
        val raw = runCatching { info.javaClass.getMethod("getRaw").invoke(info) as? String }.getOrNull().orEmpty()
        val kind = info.javaClass.simpleName
        when {
            "FlashLight" in kind || "flashlight" in raw -> switchTorch(context)
            "Camera" in kind || "camera" in raw -> {
                val intent = context.packageManager.getLaunchIntentForPackage(CAMERA) ?: Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                SystemUiAccess.start(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "camera")
            }
            "None" in kind -> Unit
            else -> {
                val intent = HookDiagnostics.attempt(FEATURE, "quick tool $kind") {
                    info.javaClass.getMethod("launch", Context::class.java).invoke(info, context) as? Intent
                }
                if (intent != null) SystemUiAccess.start(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), kind)
                else HookDiagnostics.event(FEATURE, "NOT_APPLIED", "quick tool $kind ($raw): nothing to start")
            }
        }
    }

    private fun switchTorch(context: Context) {
        HookDiagnostics.attempt(FEATURE, "torch") {
            val light = torch ?: Torch(context).also { torch = it }
            val level = Settings.Global.getInt(context.contentResolver, light.levelSetting, light.levels).coerceIn(1, light.levels)
            light.set(!torchOn, level)
            HookDiagnostics.applied(FEATURE, "torch ${if (torchOn) "off" else "on"}")
        }
    }
}
