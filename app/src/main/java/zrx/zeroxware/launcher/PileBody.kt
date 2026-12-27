package zrx.zeroxware.launcher

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A rounded rectangle in its body's frame: a core box of half size (hx, hy) grown by [r]. */
internal class Part(val cx: Float, val cy: Float, val hx: Float, val hy: Float, val r: Float) {
    val width get() = 2f * (hx + r)
    val height get() = 2f * (hy + r)

    companion object {
        /** [rect] with corners of [radius], seen from ([originX], [originY]). */
        fun of(rect: RectF, radius: Float, originX: Float, originY: Float): Part {
            val r = radius.coerceAtMost(min(rect.width(), rect.height()) / 2f - 0.5f).coerceAtLeast(0f)
            return Part(rect.centerX() - originX, rect.centerY() - originY, max(rect.width() / 2f - r, 0.5f), max(rect.height() / 2f - r, 0.5f), r)
        }
    }
}

/** A part's core box in pile space: corners v0..v3 and the outward normal of each edge vi → vi+1. */
internal class WorldBox {
    val v = FloatArray(8)
    val n = FloatArray(8)
    var r = 0f
}

/** A rigid body of the pile. (x, y) is its centre of mass in pile space, [parts] are around it. */
internal open class Body(val index: Int, val parts: Array<Part>, var x: Float, var y: Float) {
    val boxes = Array(parts.size) { WorldBox() }
    var vx = 0f
    var vy = 0f
    var angle = 0f
    var spin = 0f
    var invMass = 0f
    var invInertia = 0f
    /** Radius around the centre of mass that holds every part: the broad phase. */
    var extent = 0f
        private set

    /** Upper bound of how fast any point of the body moves. */
    val pointSpeed get() = hypot(vx, vy) + abs(spin) * extent

    /** Pile-space point of ([lx], [ly]) in the body's frame. */
    fun world(lx: Float, ly: Float): Pair<Float, Float> {
        val c = cos(angle)
        val s = sin(angle)
        return Pair(x + lx * c - ly * s, y + lx * s + ly * c)
    }

    /** The body's frame point under pile-space ([px], [py]). */
    fun local(px: Float, py: Float): Pair<Float, Float> {
        val c = cos(angle)
        val s = sin(angle)
        val dx = px - x
        val dy = py - y
        return Pair(dx * c + dy * s, dy * c - dx * s)
    }

    fun covers(px: Float, py: Float): Boolean {
        val (lx, ly) = local(px, py)
        return parts.any { abs(lx - it.cx) <= it.hx + it.r && abs(ly - it.cy) <= it.hy + it.r }
    }

    /**
     * Mass from the parts' area, but only its square root: a 4×2 widget weighs about four
     * icons, not seventeen. Sequential impulses cannot hold up large mass ratios, and a widget
     * lying on icons would press them into each other.
     */
    fun weigh(density: Float) {
        val area = parts.sumOf { (it.width * it.height).toDouble() }.toFloat()
        val moment = parts.sumOf { p ->
            (p.width * p.height * ((p.width * p.width + p.height * p.height) / 12f + p.cx * p.cx + p.cy * p.cy)).toDouble()
        }.toFloat()
        val mass = sqrt(area / (1000f * density * density))
        invMass = 1f / mass
        invInertia = area / (mass * moment)
        extent = parts.maxOf { hypot(abs(it.cx) + it.hx + it.r, abs(it.cy) + it.hy + it.r) }
    }

    /** Puts the parts' boxes where the body is now. */
    fun pose() {
        val c = cos(angle)
        val s = sin(angle)
        parts.forEachIndexed { i, p ->
            val box = boxes[i]
            val mx = x + p.cx * c - p.cy * s
            val my = y + p.cx * s + p.cy * c
            // Half axes of the turned box.
            val ax = p.hx * c
            val ay = p.hx * s
            val bx = -p.hy * s
            val by = p.hy * c
            for (k in 0 until 4) {
                box.v[2 * k] = mx + CORNER_SIGNS[2 * k] * ax + CORNER_SIGNS[2 * k + 1] * bx
                box.v[2 * k + 1] = my + CORNER_SIGNS[2 * k] * ay + CORNER_SIGNS[2 * k + 1] * by
            }
            // Edge normals: up, right, down, left of the turned box.
            box.n[0] = s
            box.n[1] = -c
            box.n[2] = c
            box.n[3] = s
            box.n[4] = -s
            box.n[5] = c
            box.n[6] = -c
            box.n[7] = -s
            box.r = p.r
        }
    }

    /** Applies impulse ([jx], [jy]) at ([rx], [ry]) from the centre of mass. */
    fun kick(jx: Float, jy: Float, rx: Float, ry: Float) {
        vx += jx * invMass
        vy += jy * invMass
        spin += (rx * jy - ry * jx) * invInertia
    }

    private companion object {
        /** Corner k of a box as signs of its two half axes. */
        val CORNER_SIGNS = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
    }
}
