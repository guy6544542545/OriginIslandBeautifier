package zrx.zeroxware.launcher

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import kotlin.math.sqrt
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.onGlobalChange

/** What falls: [pieces] become bodies in a pile laid over [bounds] of [host], whose edges are the walls. */
internal class Stage(
    val host: FrameLayout,
    val pieces: List<View>,
    val bounds: Rect,
    /** Raised over everything else while the pile lies (the workspace over the dock's blur). */
    val lift: View? = null,
    /** Pushed back meanwhile (the page indicator, laid out after the dock). */
    val sink: List<View> = emptyList(),
)

/** Waits for a shake and runs the fall and the way home; a subclass says what falls. */
internal abstract class Shaker(context: Context, val feature: String) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var listening = false
    private var quick = false
    /** Watches the test trigger setting; dropped in [release] so a replaced shaker frees its activity. */
    private var testWatch: Pair<ContentResolver, ContentObserver>? = null
    private var falling: PileView? = null
    private var homing: PileView? = null
    /** Apparent acceleration in screen axes, m/s² (x right, y down): what the pile falls along. */
    val gravity = floatArrayOf(0f, SensorManager.GRAVITY_EARTH)
    private var fixedGravity: FloatArray? = null
    private val peaks = ArrayDeque<Long>()
    private var lastToggle = 0L

    /** What may fall right now, or null (no focus, hidden). */
    protected abstract fun stage(): Stage?

    /** [view]'s body as one rounded rect in its own coordinates, where the generic outline is wrong. */
    open fun glass(view: View): Pair<RectF, Float>? = null

    /** Views that only look right upright slide without turning. */
    open fun upright(view: View): Boolean = false

    open fun beforeFall(views: List<View>) = Unit
    open fun afterReturn() = Unit

    /** The pile while things lie on the floor. */
    fun pile(): PileView? = falling

    /** A pile lies or is on its way home. */
    fun busy(): Boolean = falling != null || homing != null

    private fun register() {
        listening = sensors?.registerListener(this, accelerometer,
            if (quick) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_UI) == true
    }

    /** Few samples while waiting for a shake, game rate while the pile follows gravity. */
    private fun rate(fast: Boolean) {
        if (quick == fast) return
        quick = fast
        if (listening && accelerometer != null) {
            sensors?.unregisterListener(this)
            register()
        }
    }

    fun listen(context: Context) {
        readFixedGravity(context)
        if (testWatch == null) watchTest(context)
        if (!listening && accelerometer != null) register()
        HookDiagnostics.event(feature, "SENSOR_REGISTERED", "listening=$listening accelerometer=${accelerometer != null}")
    }

    private fun watchTest(context: Context) {
        val resolver = context.contentResolver
        testWatch = resolver to resolver.onGlobalChange(ShakeToFall.SETTING_TEST) {
            readFixedGravity(context)
            HookDiagnostics.event(feature, "TEST_TRIGGER", "listening=$listening gravity=${fixedGravity?.joinToString()}")
            if (listening) toggle()
        }
    }

    private fun readFixedGravity(context: Context) {
        fixedGravity = Settings.Global.getString(context.contentResolver, ShakeToFall.SETTING_TEST_GRAVITY)
            ?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 2 }?.toFloatArray()
        fixedGravity?.copyInto(gravity)
    }

    fun stopListening() {
        if (listening) sensors?.unregisterListener(this)
        listening = false
    }

    fun release() {
        testWatch?.let { (resolver, observer) -> runCatching { resolver.unregisterContentObserver(observer) } }
        testWatch = null
        stopListening()
        putBack(animated = false)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val (ax, ay, az) = event.values
        // The pile feels the opposite of what the sensor reads; the screen's y axis points down.
        gravity[0] += (-ax - gravity[0]) * SENSOR_WEIGHT
        gravity[1] += (ay - gravity[1]) * SENSOR_WEIGHT
        fixedGravity?.copyInto(gravity)
        onJolt(sqrt(ax * ax + ay * ay + az * az) / SensorManager.GRAVITY_EARTH)
    }

    /** [SHAKE_PEAKS] jolts over [SHAKE_G] within [SHAKE_WINDOW_MS] make a shake. */
    private fun onJolt(g: Float) {
        if (g < SHAKE_G) return
        val now = SystemClock.uptimeMillis()
        if (peaks.isNotEmpty() && now - peaks.last() < PEAK_GAP_MS) return
        peaks.addLast(now)
        while (now - peaks.first() > SHAKE_WINDOW_MS) peaks.removeFirst()
        if (peaks.size < SHAKE_PEAKS || now - lastToggle <= SHAKE_COOLDOWN_MS) return
        peaks.clear()
        lastToggle = now
        toggle()
    }

    private fun toggle() {
        runCatching { if (falling == null) fall() else putBack(animated = true) }.onFailure {
            HookDiagnostics.event(feature, "CALLBACK_ERROR", "shake", it)
            runCatching { putBack(animated = false) }
        }
    }

    private fun fall() {
        if (homing != null) return
        val stage = stage() ?: return
        if (stage.pieces.isEmpty()) return HookDiagnostics.event(feature, "NOT_APPLIED", "nothing to drop")
        val bounds = stage.bounds
        val pile = PileView(stage.host.context, this)
        stage.host.addView(pile, FrameLayout.LayoutParams(bounds.width(), bounds.height()).also { it.setMargins(bounds.left, bounds.top, 0, 0) })
        val hostAt = IntArray(2).also(stage.host::getLocationOnScreen)
        val origin = intArrayOf(hostAt[0] + bounds.left, hostAt[1] + bounds.top)
        pile.free(stage)
        rate(fast = true)
        beforeFall(stage.pieces)
        for (view in stage.pieces) pile.add(view, origin)
        pile.start()
        falling = pile
        HookDiagnostics.applied(feature, "pile of ${stage.pieces.size}")
        pile.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    fun putBack(animated: Boolean) {
        val pile = falling
        if (pile == null) {
            // Asked to snap while a pile is still flying home: that one ends now.
            if (!animated) homing?.let {
                homing = null
                it.finish()
            }
            return
        }
        falling = null
        rate(fast = false)
        HookDiagnostics.applied(feature, "back home")
        if (!animated) return pile.finish()
        homing = pile
        pile.flyHome {
            pile.finish()
            if (homing === pile) homing = null
        }
    }

    private companion object {
        const val SHAKE_G = 2.1f
        const val SHAKE_PEAKS = 3
        const val SHAKE_WINDOW_MS = 700L
        const val SHAKE_COOLDOWN_MS = 1_200L
        /** Jolts closer than this are one jolt. */
        const val PEAK_GAP_MS = 90L
        /** How much each sensor sample moves the smoothed gravity. */
        const val SENSOR_WEIGHT = 0.65f
    }
}
