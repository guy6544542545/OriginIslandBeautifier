package zrx.zeroxware.applaunch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import zrx.zeroxware.core.requireField

/*
 * The genie's clock: vivo's springs and path curves, solved here frame by frame from the
 * parameters vivo sends SurfaceFlinger, so the genie keeps vivo's timing.
 */

/** A damped spring: natural frequency (rad/s), damping ratio, start delay (ms). */
internal class Spring(val omega: Float, val zeta: Float, val delayMs: Float) {
    /** Distance from the goal after [t] seconds when it starts [d0] away moving at [v0]. */
    fun displacement(d0: Float, v0: Float, t: Float): Float {
        if (t <= 0f) return d0
        val w = omega
        return when {
            zeta < 0.999f -> {
                val wd = w * sqrt(1f - zeta * zeta)
                exp(-zeta * w * t) * (d0 * cos(wd * t) + (v0 + zeta * w * d0) / wd * sin(wd * t))
            }
            zeta <= 1.001f -> exp(-w * t) * (d0 + (v0 + w * d0) * t)
            else -> {
                val root = sqrt(zeta * zeta - 1f)
                val r1 = -w * (zeta - root)
                val r2 = -w * (zeta + root)
                val a = (v0 - r2 * d0) / (r1 - r2)
                a * exp(r1 * t) + (d0 - a) * exp(r2 * t)
            }
        }
    }

    override fun toString() = "w=%.1f z=%.2f d=%.0f".format(omega, zeta, delayMs)

    companion object {
        val DEFAULT = Spring(2f * PI.toFloat() / 0.42f, 1f, 0f)

        /**
         * vivo's spring channel (`u.o` / `u.u`, fields a..n). The launcher describes a spring by
         * a length and a bounce b (damping ratio 1 / (1 + b), `launcherCommon.util.e1`); model 2
         * and up send the length as the time to the first overshoot instead of the time to
         * settle within 0.1 %. Older channels carry a damping ratio and a stiffness (e, f).
         */
        fun of(channel: Any?, delayOverride: Float? = null): Spring {
            channel ?: return DEFAULT
            return runCatching {
                fun get(name: String) = channel.javaClass.requireField(name).get(channel)
                val delay = delayOverride ?: (get("d") as Int).toFloat()
                val model = get("i") as Int
                val length = get("j") as Float
                val bounce = get("k") as Float
                if (length > 0f) {
                    val zeta = (if (bounce == -1f) 0f else 1f / (bounce + 1f)).coerceIn(0.05f, 4f)
                    val omega = when {
                        zeta >= 1f -> 2f * PI.toFloat() / (ln(2f) * length)
                        model >= 2 -> PI.toFloat() / (length * sqrt(1f - zeta * zeta))
                        else -> ln(zeta / (sqrt(1f - zeta * zeta) * 0.001f)) / (zeta * length)
                    }
                    if (omega.isFinite() && omega > 0f) return Spring(omega, zeta, delay)
                }
                val damping = get("e") as Float
                val stiffness = get("f") as Float
                if (stiffness > 0f && damping > 0f) Spring(sqrt(stiffness), damping.coerceIn(0.05f, 4f), delay) else DEFAULT
            }.getOrDefault(DEFAULT)
        }
    }
}

/**
 * A channel's path interpolator (`u.u.n`, cubic Bézier x1, y1, x2, y2): SurfaceFlinger runs the
 * spring from 0 to 1 and shows the property at the curve's value for it. vivo's close bends the
 * height with (0.4, 0, 0.6, 1), so the window stays tall at first and then folds down fast.
 */
internal class Curve(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) {
    private fun bezier(t: Float, a: Float, b: Float): Float {
        val u = 1f - t
        return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t
    }

    private fun slope(t: Float, a: Float, b: Float): Float {
        val u = 1f - t
        return 3f * u * u * a + 6f * u * t * (b - a) + 3f * t * t * (1f - b)
    }

    /** The curve at [x]; past either end it goes on straight, so a spring's overshoot stays one. */
    fun at(x: Float): Float {
        if (x <= 0f) return x * slope(0f, y1, y2).let { dy -> dy / max(slope(0f, x1, x2), 1e-3f) }
        if (x >= 1f) return 1f + (x - 1f) * slope(1f, y1, y2).let { dy -> dy / max(slope(1f, x1, x2), 1e-3f) }
        var t = x
        repeat(8) {
            val dx = slope(t, x1, x2)
            if (abs(dx) < 1e-4f) return@repeat
            t = (t - (bezier(t, x1, x2) - x) / dx).coerceIn(0f, 1f)
        }
        return bezier(t, y1, y2)
    }

    companion object {
        fun of(channel: Any?): Curve? = runCatching {
            val points = channel!!.javaClass.requireField("n").get(channel) as? FloatArray ?: return null
            if (points.size < 4) return null
            val (x1, y1, x2, y2) = points.toList()
            if (abs(x1) < 1e-3f && abs(y1) < 1e-3f && abs(x2 - 1f) < 1e-3f && abs(y2 - 1f) < 1e-3f) null
            else Curve(x1.coerceIn(0f, 1f), y1, x2.coerceIn(0f, 1f), y2)
        }.getOrNull()
    }

    override fun toString() = "curve($x1,$y1,$x2,$y2)"
}

/**
 * One of the window's properties, 0 at the icon and 1 at the full rect, driven by a spring and
 * shown through its curve.
 */
internal class Channel(var spring: Spring, var curve: Curve?, start: Float) {
    /** What shows. */
    var value = start
    /** The spring's own value and speed. */
    private var raw = start
    var speed = 0f
    private var from = start
    private var v0 = 0f
    private var delayed = true

    /** Goes on from [other]'s value and speed, as a new leg with this one's spring and curve. */
    fun continueFrom(other: Channel) {
        value = other.value
        speed = other.speed
        turn(null, curve)
    }

    /** Starts the first leg moving at [v] (per second, on the 0..1 scale). */
    fun kick(v: Float) {
        speed = v
        v0 = v
    }

    /** Puts what shows at [v], keeping the speed: a new leg from there. */
    fun moveTo(v: Float) {
        value = v
        turn(null, curve)
    }

    /** Starts a new leg from what shows now, keeping its speed. */
    fun turn(next: Spring?, nextCurve: Curve?) {
        from = value
        raw = value
        v0 = speed
        delayed = false
        next?.let { spring = it }
        curve = nextCurve
    }

    override fun toString() = "$spring $curve"

    /** Moves on to [ms] after the leg's start, on the way to [goal]. */
    fun at(goal: Float, ms: Float) {
        val t = (ms - if (delayed) spring.delayMs else 0f) / 1000f
        if (t <= 0f) {
            raw = from
            speed = v0
        } else {
            val d = spring.displacement(from - goal, v0, t)
            raw = goal + d
            speed = (spring.displacement(from - goal, v0, t + 0.001f) - d) / 0.001f
        }
        val span = goal - from
        val curve = curve
        value = if (curve == null || abs(span) < 1e-4f) raw else from + span * curve.at((raw - from) / span)
    }
}
