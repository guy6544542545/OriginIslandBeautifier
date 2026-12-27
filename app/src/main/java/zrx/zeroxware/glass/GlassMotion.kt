package zrx.zeroxware.glass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.onGlobalChange

/**
 * Highlights that follow the phone, like iOS 26's glass: the light edge of vivo's glass stays lit
 * from above as the phone turns. vivo draws the edge light at a rotation in turns
 * (setGlassEffectInnerStrokeLight's third argument, 0 on the X300); this keeps every visible glass
 * view's rotation at its own plus the angle of world-up on the screen, read from the gravity
 * sensor. The sensor runs only while the screen is on and the setting is set, and views are
 * touched only when the angle moved noticeably.
 */
internal object GlassMotion {
    private const val TAG = "GlassMotion"
    const val SETTING = "zeroxware_glass_motion"

    private var started = false
    private var listening = false
    private var x = 0f
    private var y = SensorManager.GRAVITY_EARTH
    private var applied = Float.NaN
    private var lastApply = 0L
    private var lastFull = 0L

    /** The tilt's turn added to vivo's edge light rotation right now; 0 while the sensor is off. */
    fun offsetTurns(): Float = if (listening && !applied.isNaN()) applied / 360f else 0f

    private var pushing = false

    /** Whether the rotation being set right now is this object's own call (they all come from the main thread). */
    fun pushing(): Boolean = pushing && Looper.myLooper() == Looper.getMainLooper()

    /** [view]'s edge light at vivo's [base] rotation plus the tilt, now rather than with the next refresh. */
    fun turn(view: View, base: Float) {
        if (offsetTurns() != 0f) rotate(view) { base + offsetTurns() }
    }

    /** [view]'s edge light back at vivo's [base] rotation: something else turns it from now on. */
    fun restore(view: View, base: Float) {
        if (offsetTurns() != 0f) rotate(view) { base }
    }

    private fun rotate(view: View, turns: () -> Float) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            view.post { rotate(view, turns) }
            return
        }
        val setter = rotationSetter ?: return
        pushing = true
        try {
            runCatching { setter.invoke(view, turns()) }
        } finally {
            pushing = false
        }
    }

    private val rotationSetter: Method? by lazy {
        runCatching { View::class.java.getMethod("setGlassEffectInnerStrokeLightRotation", Float::class.javaPrimitiveType) }
            .onFailure { HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "setGlassEffectInnerStrokeLightRotation", it) }
            .getOrNull()
    }

    /** Starts watching the setting and the screen; the sensor follows both. Main thread. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext ?: context
        val handler = Handler(Looper.getMainLooper())
        val sensors = app.getSystemService(SensorManager::class.java) ?: return
        val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: run {
            HookDiagnostics.event(TAG, "UNSUPPORTED_SIGNATURE", "no gravity sensor")
            return
        }
        val power = app.getSystemService(PowerManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // Gravity in the screen's plane, smoothed as a vector so the angle never jumps
                // across ±180°. It points to the screen's top edge when the phone is upright.
                x += (event.values[0] - x) * SMOOTHING
                y += (event.values[1] - y) * SMOOTHING
                val angle = lightAngle(x, y)
                val now = SystemClock.uptimeMillis()
                if (now - lastApply < FRAME_MS) return
                // Still phone: views that appeared or were set up again since the last turn
                // (notifications scrolled in, rebound cards) catch up twice a second.
                val still = !applied.isNaN() && abs(angle - applied) < STEP_DEGREES
                if (still && now - lastFull < REFRESH_MS) return
                lastApply = now
                if (!still) applied = angle
                if (now - lastFull >= REFRESH_MS) lastFull = now
                push(applied)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        fun update() {
            val want = Settings.Global.getInt(app.contentResolver, SETTING, 0) == 1 && power?.isInteractive != false &&
                power?.isPowerSaveMode != true
            if (want == listening) return
            listening = want
            if (want) {
                sensors.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_GAME, handler)
                HookDiagnostics.event(TAG, "APPLIED", "gravity listener on")
            } else {
                sensors.unregisterListener(listener)
                applied = Float.NaN
                // Back to vivo's own angle.
                push(0f)
            }
        }
        app.contentResolver.onGlobalChange(SETTING, handler = handler) { update() }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }, null, handler)
        update()
    }

    /**
     * Where the light comes from, in degrees from the screen's top, clockwise: straight up in the
     * world, so turning the phone turns the light the other way across the glass. Lying flat the
     * screen has no "up"; the light eases back to vivo's angle as the phone levels out.
     */
    private fun lightAngle(x: Float, y: Float): Float {
        val inPlane = hypot(x, y)
        val angle = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
        val weight = ((inPlane - FLAT) / (UPRIGHT - FLAT)).coerceIn(0f, 1f)
        return angle * weight
    }

    /**
     * Every glass view with an edge light that may be drawn: its own rotation plus [degrees]. vivo's rotation
     * is in turns (its own gyroscope stroke passes degrees / 360), clockwise; at 0 the two edge
     * lights sit on the top and bottom edges. Views vivo's own light effect turns (the control
     * center's tiles) are not in the list, see [EdgeLight.rotations].
     */
    private fun push(degrees: Float) {
        val setter = rotationSetter ?: return
        val turns = degrees / 360f
        pushing = true
        try {
            EdgeLight.rotations().forEach { (view, base) ->
                if (!drawn(view)) return@forEach
                runCatching { setter.invoke(view, base + turns) }
                if (!view.isShown) redrawHost(view)
            }
        } finally {
            pushing = false
        }
    }

    /** A hidden view drawn by an ancestor (a stacked card): that ancestor draws it again. */
    private fun redrawHost(view: View) {
        var parent = view.parent
        while (parent is View) {
            if (parent.isShown) {
                parent.invalidate()
                return
            }
            parent = parent.parent
        }
    }

    /**
     * Whether [view] may be on screen. Not [View.isShown]: the cards stacked under a collapsed
     * group (and at the bottom of the shade) are the backgrounds of hidden child rows, which vivo
     * draws into the group's card while the rows themselves are invisible.
     */
    private fun drawn(view: View) = view.isAttachedToWindow && view.width > 0 && view.height > 0

    /** m/s² of gravity in the screen's plane: below FLAT the phone lies flat, above UPRIGHT it is held up. */
    private const val FLAT = 1.5f
    private const val UPRIGHT = 4f
    private const val SMOOTHING = 0.2f
    private const val FRAME_MS = 16L
    private const val STEP_DEGREES = 0.4f
    private const val REFRESH_MS = 500L
}
