package zrx.zeroxware.tilt

import android.content.ContentResolver
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.atanh
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.tanh
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.core.onGlobalChange

/** What a shifting view is; its owner gives each kind its share of the shift. */
internal enum class TiltKind { CELLS, DOCK, SEARCH, TILES, LOCK }

/**
 * Views that shift a little as the phone tilts, like the home screen of iOS 26: the layer floats
 * over what lies behind it and slides against the tilt, then eases back as the new angle becomes
 * the resting one.
 *
 * A view moves by its translation: one RenderNode property and nothing is drawn again. Should its
 * owner translate the view itself, the view is left alone until it stands again, and the place it
 * was left at is what the shift goes around from then on. An owner that writes the translation
 * again and again is better told about ([ownerSets], [ownerMoved]): the shift is back on before
 * the next frame is drawn.
 * While the screen is [busy] or asleep nothing moves; afterwards the tilt the views were held
 * at becomes the starting point, so nothing jumps. Everything here runs on the main thread.
 *
 * At rest this costs the sensor's events and nothing else: no frame is asked for while the views
 * stand unshifted and no step is due. The views are given the shift in steps of [STEP_PX], so the
 * slow way back after a tilt redraws the window a few times a second, not on every frame.
 */
internal abstract class TiltShift(private val tag: String) : SensorEventListener {
    protected val handler = Handler(Looper.getMainLooper())
    private var awake = false
    private var watching = false
    private var enabled = false
    /** Farthest shift, px. */
    private var reach = 0f
    private var sensors: SensorManager? = null
    private var gravity: Sensor? = null
    private var listening = false

    /** World-up across the screen (gravity / g, x right, y to the top edge), smoothed. */
    private val tilt = FloatArray(2)
    /** The tilt that counts as rest; follows [tilt] slowly. */
    private val rest = FloatArray(2)
    private var haveTilt = false
    private var lastEvent = 0L
    private var wasHeld = true

    private var targetX = 0f
    private var targetY = 0f
    private var x = 0f
    private var y = 0f
    /** The shift as the views have it: [x] and [y] in steps. */
    private var sx = 0f
    private var sy = 0f
    /** Nothing that shifts is on view: the sensor is let go until this is called off ([idle]). */
    private var idle = false
    private var scheduled = false
    private var lastFrame = 0L

    /** A view that shifts. */
    private class Layer(val kind: TiltKind, at: View) {
        /** Where its owner keeps it: the shift goes around this place. */
        var baseX = at.translationX
        var baseY = at.translationY
        /** The translation this object gave it last. */
        var x = baseX
        var y = baseY
        /** Where its owner has moved it since, and when it was first seen there. */
        var movedX = 0f
        var movedY = 0f
        var movedAt = 0L
    }

    private val layers = WeakHashMap<View, Layer>()
    /** The same views for [shiftOf], which other threads call: [layers] itself belongs to the main thread. */
    @Volatile
    private var known = emptyList<Pair<WeakReference<View>, Layer>>()
    private var layersAt = 0L
    /** A view was moved by its owner and has not stood long enough yet: the frames go on to see it settle. */
    private var unsettled = false
    /** This object itself is reading or moving the views: hooks on their translation let it through. */
    protected var placing = false
        private set

    /** The settings whose change is read by [strength]. */
    protected abstract val keys: List<String>

    /** Reads the switches: percent of the default travel, 0 when the shift is off. */
    protected abstract fun strength(resolver: ContentResolver): Int

    /** The screen shows, but nothing may move right now. */
    protected abstract fun busy(): Boolean

    /** Names the views that shift; asked again every [LAYERS_MS] while they move, views come and go. */
    protected abstract fun collect(add: (View, TiltKind) -> Unit)

    /** The part of the shift views of [kind] take. */
    protected open fun share(kind: TiltKind): Float = 1f

    /**
     * The owner of [view] has it in hand right now and writes its translation on every frame,
     * around the one the view had when taken: the view keeps the shift it has until let go.
     */
    protected open fun taken(view: View): Boolean = false

    protected fun on(resolver: ContentResolver, key: String) = Settings.Global.getInt(resolver, key, 0) == 1

    protected fun percent(resolver: ContentResolver, key: String, least: Int) =
        Settings.Global.getInt(resolver, key, 100).coerceIn(least, MAX_STRENGTH)

    /** The views are asked for anew on the next move. */
    protected fun recollect() {
        layersAt = 0L
    }

    private fun held(): Boolean = !awake || busy()

    /** The screen with the views shows. */
    protected fun wake(context: Context) {
        awake = true
        if (!watching) watch(context.applicationContext ?: context)
        read(context)
    }

    /**
     * The screen is gone and the sensor is let go. The views stay where they are for a screen that
     * still shows on its way out, or go [home] at once for one nobody sees any more.
     */
    protected fun sleep(home: Boolean = false) {
        awake = false
        listen(false)
        if (!home) return
        x = 0f
        y = 0f
        sx = 0f
        sy = 0f
        targetX = 0f
        targetY = 0f
        place()
    }

    /**
     * The screen shows, but nothing on it can shift for a while (another window lies over it, the
     * views are hidden): the sensor is let go. Called off, it listens again from where the views stand.
     */
    protected fun idle(on: Boolean) {
        if (idle == on) return
        idle = on
        listen(awake && enabled && !idle)
    }

    private fun watch(context: Context) {
        watching = true
        sensors = context.getSystemService(SensorManager::class.java)
        gravity = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        if (gravity == null) HookDiagnostics.event(tag, "UNSUPPORTED_SIGNATURE", "no gravity sensor")
        context.contentResolver.onGlobalChange(*keys.toTypedArray(), handler = handler) { read(context) }
    }

    private fun read(context: Context) {
        val strength = strength(context.contentResolver)
        enabled = gravity != null && strength > 0
        reach = REACH_DP * context.resources.displayMetrics.density * strength / 100f
        listen(awake && enabled && !idle)
        if (!enabled && (x != 0f || y != 0f)) {
            // Switched off: the views ease back to their places.
            targetX = 0f
            targetY = 0f
        }
        if (enabled || x != 0f || y != 0f) schedule()
    }

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            lastEvent = 0L
            haveTilt = false
            wasHeld = true
            sensors?.registerListener(this, gravity, SensorManager.SENSOR_DELAY_GAME, handler)
            HookDiagnostics.event(tag, "APPLIED", "gravity listener on")
        } else {
            sensors?.unregisterListener(this)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val ux = event.values[0] / SensorManager.GRAVITY_EARTH
        val uy = event.values[1] / SensorManager.GRAVITY_EARTH
        val dt = if (lastEvent == 0L) 0f else ((event.timestamp - lastEvent) / 1e9f).coerceIn(0f, 0.1f)
        lastEvent = event.timestamp
        if (!haveTilt) {
            haveTilt = true
            tilt[0] = ux
            tilt[1] = uy
        } else {
            val k = blend(dt, TILT_S)
            tilt[0] += (ux - tilt[0]) * k
            tilt[1] += (uy - tilt[1]) * k
        }
        if (held()) {
            wasHeld = true
            return
        }
        if (wasHeld) {
            wasHeld = false
            rebase()
        } else {
            val k = blend(dt, REST_S)
            rest[0] += (tilt[0] - rest[0]) * k
            rest[1] += (tilt[1] - rest[1]) * k
        }
        // The layer floats over what is behind it: seen from the right it slides left, seen from
        // the top edge it slides down (the screen's y axis points down, the sensor's up).
        targetX = -reach * tanh(calm(tilt[0] - rest[0]) / RANGE)
        targetY = reach * tanh(calm(tilt[1] - rest[1]) / RANGE)
        // A frame only when it has something to do: a step to take, shifted views to watch for
        // their owner's writes, a view to see settle, the views to name again.
        if (step(targetX, sx) != sx || step(targetY, sy) != sy || sx != 0f || sy != 0f || unsettled ||
            SystemClock.uptimeMillis() - layersAt > LAYERS_MS
        ) schedule()
    }

    /**
     * The step [value] calls for when the views stand at [taken]: a new one only once the value
     * is most of a step away (a trembling hand does not flip between two), and rest exactly.
     */
    private fun step(value: Float, taken: Float): Float = when {
        value == 0f -> 0f
        abs(value - taken) < STEP_PX * STEP_HOLD -> taken
        else -> Math.round(value / STEP_PX) * STEP_PX
    }

    /** The tilt the views are held at becomes where they already are, so letting go moves nothing. */
    private fun rebase() {
        if (reach <= 0f) {
            rest[0] = tilt[0]
            rest[1] = tilt[1]
            return
        }
        fun lean(offset: Float): Float {
            val part = (offset / reach).coerceIn(-MAX_LEAN, MAX_LEAN)
            return if (part == 0f) 0f else RANGE * atanh(part) + sign(part) * STILL
        }
        rest[0] = tilt[0] + lean(x)
        rest[1] = tilt[1] - lean(y)
    }

    /** A hand's tremor is not a tilt: leans under [STILL] count as none. */
    private fun calm(lean: Float): Float = sign(lean) * max(0f, abs(lean) - STILL)

    private fun blend(dt: Float, seconds: Float): Float = 1f - exp(-dt / seconds)

    private val frame = Choreographer.FrameCallback { now ->
        scheduled = false
        val dt = if (lastFrame == 0L) 1f / 60f else ((now - lastFrame) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrame = now
        var more = false
        if (!held()) {
            val k = blend(dt, FOLLOW_S)
            var nx = x + (targetX - x) * k
            var ny = y + (targetY - y) * k
            val done = abs(targetX - nx) < SETTLED_PX && abs(targetY - ny) < SETTLED_PX
            if (done) {
                nx = targetX
                ny = targetY
            }
            x = nx
            y = ny
            sx = step(x, sx)
            sy = step(y, sy)
            move()
            more = !done || unsettled
        } else if (!enabled && awake && (x != 0f || y != 0f)) {
            // Switched off there is no sensor to wake the loop: the way back to zero waits here.
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, HELD_POLL_MS)
        }
        if (more) schedule() else lastFrame = 0L
    }

    private val poll = Runnable { schedule() }

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun move() {
        val now = SystemClock.uptimeMillis()
        if (now - layersAt > LAYERS_MS) {
            layersAt = now
            val before = layers.size
            var fresh = false
            own {
                collect { view, kind ->
                    layers.getOrPut(view) {
                        fresh = true
                        Layer(kind, view)
                    }
                }
            }
            if (fresh || layers.size != before) {
                known = layers.map { WeakReference(it.key) to it.value }
                HookDiagnostics.event(tag, "LAYERS", layers.values.groupingBy { it.kind }.eachCount().toSortedMap().toString())
            }
        }
        place()
    }

    private inline fun own(action: () -> Unit) {
        val outer = placing
        placing = true
        try {
            action()
        } finally {
            placing = outer
        }
    }

    /**
     * The owner of [view] is giving it [value] on one axis, said by a hook on the view's setter:
     * that is the view's place from now on, and the value to pass on is that place with the shift
     * already on it. Without this the owner's write would show for a frame before the shift is
     * back (vivo's notification center resets the list's x several times a second).
     */
    protected fun ownerSets(view: View, horizontal: Boolean, value: Float): Float {
        val layer = layers[view] ?: return value
        val shift = (if (horizontal) sx else sy) * share(layer.kind)
        val shifted = value + shift
        if (horizontal) {
            layer.baseX = value
            layer.x = shifted
        } else {
            layer.baseY = value
            layer.y = shifted
        }
        return shifted
    }

    /** What the owner of [view] reads back on that axis: its own place, without the shift on [value]. */
    protected fun ownerReads(view: View, horizontal: Boolean, value: Float): Float {
        val layer = layers[view] ?: return value
        val given = if (horizontal) layer.x else layer.y
        val base = if (horizontal) layer.baseX else layer.baseY
        return if (near(value, given)) base else value - (given - base)
    }

    /**
     * The owner of [view] is about to work a place out from where the view stands on the screen,
     * said by a hook before the owner's own method: the view goes to its own place for that, and
     * [ownerMoved] after the method puts the shift back. A view its owner has moved stays as it is.
     */
    protected fun ownerLooks(view: View) {
        if (placing) return
        val layer = layers[view] ?: return
        if (layer.x == layer.baseX && layer.y == layer.baseY) return
        own {
            if (!near(view.translationX, layer.x) || !near(view.translationY, layer.y)) return
            view.translationX = layer.baseX
            view.translationY = layer.baseY
            layer.x = layer.baseX
            layer.y = layer.baseY
        }
    }

    /**
     * The owner of [view] has just moved it, said by a hook after the owner's own method: where
     * the view is now is its place, and the shift goes back on at once.
     */
    protected fun ownerMoved(view: View) {
        if (placing) return
        val layer = layers[view] ?: return
        own {
            val vx = view.translationX
            val vy = view.translationY
            if (!near(vx, layer.x)) {
                layer.baseX = vx
                layer.x = vx
            }
            if (!near(vy, layer.y)) {
                layer.baseY = vy
                layer.y = vy
            }
            layer.movedAt = 0L
            put(view, layer)
        }
    }

    /**
     * The shift [view] stands at right now, x and y, through the shifting view it lies in; null
     * when it lies in none. Safe on any thread: vivo works out places of views off the main one.
     */
    protected fun shiftOf(view: View): FloatArray? {
        val known = known
        var at: View? = view
        while (at != null) {
            for ((shifting, layer) in known) {
                if (shifting.get() === at) return floatArrayOf(layer.x - layer.baseX, layer.y - layer.baseY)
            }
            at = at.parent as? View
        }
        return null
    }

    /** vivo's list adds a part of its own in the setter and takes it off in the getter: the value comes back a rounding step off. */
    private fun near(a: Float, b: Float) = abs(a - b) < NEAR_PX

    private fun put(view: View, layer: Layer) {
        val share = share(layer.kind)
        val tx = layer.baseX + sx * share
        val ty = layer.baseY + sy * share
        if (layer.x == tx && layer.y == ty) return
        view.translationX = tx
        view.translationY = ty
        layer.x = tx
        layer.y = ty
    }

    /** Gives every view its share of the shift, around the place its owner keeps it at. */
    private fun place() = own {
        val now = SystemClock.uptimeMillis()
        unsettled = false
        for ((view, layer) in layers) {
            if (!taken(view) && owned(view, layer, now)) put(view, layer) else unsettled = true
        }
    }

    /**
     * Whether [view] is where this object put it. If its owner has moved it, the view is left
     * alone until it stands, and where it stands is its place from then on: taken at once when
     * that is the old place or no translation at all (the owner put it back), after [BASE_MS]
     * without a change anywhere else (vivo keeps the notification list 0.6 dp down while the
     * notification center shows). An axis the owner did not touch keeps its place.
     */
    private fun owned(view: View, layer: Layer, now: Long): Boolean {
        val vx = view.translationX
        val vy = view.translationY
        val movedX = !near(vx, layer.x)
        val movedY = !near(vy, layer.y)
        if (!movedX && !movedY) return true
        val back = (!movedX || vx == layer.baseX || vx == 0f) && (!movedY || vy == layer.baseY || vy == 0f)
        if (!back) {
            if (layer.movedAt == 0L || vx != layer.movedX || vy != layer.movedY) {
                layer.movedX = vx
                layer.movedY = vy
                layer.movedAt = now
            }
            if (now - layer.movedAt < BASE_MS) return false
        }
        layer.movedAt = 0L
        if (movedX) {
            layer.baseX = vx
            layer.x = vx
        }
        if (movedY) {
            layer.baseY = vy
            layer.y = vy
        }
        return true
    }

    /** Views of a switched-off [kind] go back to their places and are not moved again. */
    protected fun drop(kind: TiltKind) = own {
        val gone = layers.filterValues { it.kind == kind }
        for ((view, layer) in gone) {
            if (owned(view, layer, Long.MAX_VALUE)) {
                view.translationX = layer.baseX
                view.translationY = layer.baseY
            }
            layers.remove(view)
        }
        known = layers.map { WeakReference(it.key) to it.value }
    }

    protected companion object {
        /** What a strength slider's number can be typed as ([IntRange.typed]). */
        const val MIN_STRENGTH = 1
        const val MAX_STRENGTH = TYPED_MAX
        /** Farthest shift at 100 %, dp. */
        private const val REACH_DP = 5f
        /** Lean (share of g across the screen, 0.2 is about 12°) at which the shift is at 3/4 of its reach. */
        private const val RANGE = 0.2f
        /** About half a degree. */
        private const val STILL = 0.01f
        private const val MAX_LEAN = 0.98f
        private const val TILT_S = 0.07f
        private const val FOLLOW_S = 0.07f
        /** How fast a new angle becomes the resting one. */
        private const val REST_S = 3f
        private const val SETTLED_PX = 0.05f
        private const val HELD_POLL_MS = 120L
        private const val LAYERS_MS = 1_000L
        /** How long a view must stand where its owner left it before the shift goes around that place. */
        private const val BASE_MS = 200L
        private const val NEAR_PX = 0.01f
        /** The views shift in steps of this, px: too small to see, and the window is not drawn again for less. */
        private const val STEP_PX = 0.25f
        /** The part of a step the shift must be away before the next one is taken. */
        private const val STEP_HOLD = 0.75f
    }
}
