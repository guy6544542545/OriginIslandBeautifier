package zrx.zeroxware.launcher

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A body held by a finger: the point taken, in the body's frame, and where the finger is now. */
internal class Grip(val body: Body, val lx: Float, val ly: Float, var x: Float, var y: Float)

/**
 * The physics of the pile: moves the [bodies] along [gravity] (m/s², y down) between the walls of
 * the pile. A sequential-impulse solver with warm starting keeps stacks at rest; [onImpact] is
 * called for every hard hit.
 */
internal class PileWorld(
    private val bodies: List<Body>, private val density: Float, private val gravity: FloatArray, private val onImpact: () -> Unit
) {
    private val contacts = PileContacts(bodies, density)
    private val impulses = ImpulseCache()
    /** The step the kept impulses are from. */
    private var lastDt = 0f

    var grip: Grip? = null

    fun start() = contacts.start()

    /** Moves everything on by [dt] seconds between walls [width] x [height]. */
    fun advance(dt: Float, width: Float, height: Float) {
        // Enough sub-steps that no point moves more than 30 % of the thinnest part per step,
        // so a thrown or falling icon cannot pass through another.
        val travel = bodies.maxOfOrNull { it.pointSpeed } ?: 0f
        val steps = ceil(travel * dt / (contacts.minThickness * 0.3f)).toInt().coerceIn(4, 16)
        repeat(steps) { step(dt / steps, width, height) }
    }

    private fun step(dt: Float, width: Float, height: Float) {
        bodies.forEach { accelerate(it, dt) }
        contacts.shrinkAllowances(dt)
        contacts.detect(dt, width, height)
        solveVelocities(dt)
        for (b in bodies) {
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.angle += b.spin * dt
        }
        // Position pass on fresh contacts (non-linear Gauss-Seidel): whatever overlap the
        // velocity solve left is pushed out, capped per pass so nothing visibly jumps.
        repeat(POSITION_ITERATIONS) {
            for (b in bodies) b.pose()
            contacts.detect(dt, width, height)
            for (k in 0 until contacts.count) pushApart(contacts[k])
        }
    }

    private fun accelerate(body: Body, dt: Float) {
        val held = grip
        if (held != null && held.body === body) follow(held)
        else {
            body.vx += gravity[0] * PX_PER_METER * density * dt
            body.vy += gravity[1] * PX_PER_METER * density * dt
        }
        body.vx *= LINEAR_DAMPING
        body.vy *= LINEAR_DAMPING
        body.spin *= ANGULAR_DAMPING
        body.pose()
    }

    /** The held point springs toward the finger, so a body let go flies on at the finger's speed. */
    private fun follow(grip: Grip) {
        val body = grip.body
        val (px, py) = body.world(grip.lx, grip.ly)
        body.vx = (grip.x - px) * GRIP_SPRING
        body.vy = (grip.y - py) * GRIP_SPRING
        val speed = hypot(body.vx, body.vy)
        val limit = MAX_GRAB_SPEED * density
        if (speed > limit) {
            body.vx *= limit / speed
            body.vy *= limit / speed
        }
        body.spin *= 0.85f
    }

    private fun solveVelocities(dt: Float) {
        // Warm start from last step's impulses: stacks hold their weight from the first
        // iteration instead of sagging every step. A resting load scales with the sub-step,
        // but never scale up: an impact impulse multiplied by a longer step (fewer sub-steps
        // once things slow down) throws the pile apart, which adds sub-steps again.
        val ratio = if (lastDt > 0f) min(dt / lastDt, 1f) else 0f
        for (k in 0 until contacts.count) prepare(contacts[k], dt)
        // Bounce targets above read every approach speed before any warm impulse lands.
        for (k in 0 until contacts.count) warmStart(contacts[k], ratio)
        repeat(SOLVER_ITERATIONS) {
            for (k in 0 until contacts.count) solve(contacts[k])
        }
        impulses.clear()
        for (k in 0 until contacts.count) {
            val c = contacts[k]
            if (c.jn > 0f) impulses.put(c.key, c.jn, c.jt)
        }
        lastDt = dt
    }

    private fun prepare(c: Contact, dt: Float) {
        val a = c.a
        val b = c.b
        c.rax = if (a != null) c.px - a.x else 0f
        c.ray = if (a != null) c.py - a.y else 0f
        c.rbx = c.px - b.x
        c.rby = c.py - b.y
        c.tx = -c.ny
        c.ty = c.nx
        c.massN = effectiveMass(c, c.nx, c.ny)
        c.massT = effectiveMass(c, c.tx, c.ty)
        val vn = relativeX(c) * c.nx + relativeY(c) * c.ny
        if (c.pen < 0f) {
            // Not touching yet: may approach exactly as fast as closes the gap this step.
            c.target = c.pen / dt
        } else {
            val impactSpeed = -vn / density
            c.target = if (impactSpeed > BOUNCE_SPEED) -RESTITUTION * vn else 0f
            if (impactSpeed > HARD_SPEED) onImpact()
        }
    }

    /** What the two bodies weigh against a push along ([dx], [dy]) at the contact. */
    private fun effectiveMass(c: Contact, dx: Float, dy: Float): Float {
        val ra = c.rax * dy - c.ray * dx
        val rb = c.rbx * dy - c.rby * dx
        return 1f / ((c.a?.invMass ?: 0f) + c.b.invMass + ra * ra * (c.a?.invInertia ?: 0f) + rb * rb * c.b.invInertia)
    }

    private fun warmStart(c: Contact, ratio: Float) {
        val slot = if (ratio > 0f) impulses.find(c.key) else -1
        if (slot < 0) {
            c.jn = 0f
            c.jt = 0f
            return
        }
        c.jn = impulses.normal(slot) * ratio
        c.jt = impulses.tangent(slot) * ratio
        push(c, c.nx * c.jn + c.tx * c.jt, c.ny * c.jn + c.ty * c.jt)
    }

    private fun relativeX(c: Contact): Float {
        val a = c.a
        return c.b.vx - c.b.spin * c.rby - ((a?.vx ?: 0f) - (a?.spin ?: 0f) * c.ray)
    }

    private fun relativeY(c: Contact): Float {
        val a = c.a
        return c.b.vy + c.b.spin * c.rbx - ((a?.vy ?: 0f) + (a?.spin ?: 0f) * c.rax)
    }

    /** Sequential impulses with accumulated clamping: resting stacks settle instead of jittering. */
    private fun solve(c: Contact) {
        val vn = relativeX(c) * c.nx + relativeY(c) * c.ny
        val jnOld = c.jn
        c.jn = max(jnOld + c.massN * (c.target - vn), 0f)
        val dn = c.jn - jnOld
        push(c, c.nx * dn, c.ny * dn)

        val vt = relativeX(c) * c.tx + relativeY(c) * c.ty
        val maxF = FRICTION * c.jn
        val jtOld = c.jt
        c.jt = (jtOld - c.massT * vt).coerceIn(-maxF, maxF)
        val dj = c.jt - jtOld
        push(c, c.tx * dj, c.ty * dj)
    }

    /** Impulse ([jx], [jy]) at contact [c]: onto b, and the opposite onto a. */
    private fun push(c: Contact, jx: Float, jy: Float) {
        c.b.kick(jx, jy, c.rbx, c.rby)
        c.a?.kick(-jx, -jy, c.rax, c.ray)
    }

    /** Moves two bodies out of each other. The finger wins: a held body is pushed far less than what it presses into. */
    private fun pushApart(c: Contact) {
        val a = c.a
        val b = c.b
        fun give(body: Body) = if (body === grip?.body) body.invMass * 0.1f else body.invMass
        val invA = a?.let(::give) ?: 0f
        val invB = give(b)
        val shift = ((c.pen - 0.5f * density) * 0.5f).coerceIn(0f, 4f * density) / (invA + invB)
        if (a != null) {
            a.x -= c.nx * shift * invA
            a.y -= c.ny * shift * invA
        }
        b.x += c.nx * shift * invB
        b.y += c.ny * shift * invB
    }

    /** Last step's accumulated impulses by contact key (open addressing, no boxing per step). */
    private class ImpulseCache {
        private var keys = LongArray(256)
        private var normal = FloatArray(256)
        private var tangent = FloatArray(256)
        private var used = BooleanArray(256)
        private var size = 0

        fun clear() {
            if (size == 0) return
            used.fill(false)
            size = 0
        }

        private fun slot(key: Long): Int {
            val mask = keys.size - 1
            var i = ((key * -0x61c8864680b583ebL) ushr 40).toInt() and mask
            while (used[i] && keys[i] != key) i = (i + 1) and mask
            return i
        }

        fun put(key: Long, jn: Float, jt: Float) {
            if ((size + 1) * 2 > keys.size) grow()
            val i = slot(key)
            if (!used[i]) {
                used[i] = true
                keys[i] = key
                size++
            }
            normal[i] = jn
            tangent[i] = jt
        }

        /** Index of [key] or -1; read the values with [normal] / [tangent]. */
        fun find(key: Long): Int {
            if (size == 0) return -1
            val i = slot(key)
            return if (used[i]) i else -1
        }

        fun normal(i: Int) = normal[i]
        fun tangent(i: Int) = tangent[i]

        private fun grow() {
            val oldKeys = keys
            val oldN = normal
            val oldT = tangent
            val oldUsed = used
            keys = LongArray(oldKeys.size * 2)
            normal = FloatArray(keys.size)
            tangent = FloatArray(keys.size)
            used = BooleanArray(keys.size)
            size = 0
            for (i in oldKeys.indices) if (oldUsed[i]) put(oldKeys[i], oldN[i], oldT[i])
        }
    }

    private companion object {
        /** ~600 px (dp) to the metre: a 15 cm fall down the screen feels weighty but quick. */
        const val PX_PER_METER = 600f
        const val SOLVER_ITERATIONS = 8
        const val POSITION_ITERATIONS = 3
        const val MAX_GRAB_SPEED = 4500f
        const val GRIP_SPRING = 28f
        const val RESTITUTION = 0.28f
        /** Speeds of a hit in dp per second: below the first nothing bounces, above the second it can be felt. */
        const val BOUNCE_SPEED = 220f
        const val HARD_SPEED = 900f
        const val FRICTION = 0.45f
        const val LINEAR_DAMPING = 0.9995f
        const val ANGULAR_DAMPING = 0.997f
    }
}
