package zrx.zeroxware.launcher

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One contact point; n points from a to b, a == null is a static wall. */
internal class Contact {
    var a: Body? = null
    lateinit var b: Body
    var px = 0f
    var py = 0f
    var nx = 0f
    var ny = 0f
    var pen = 0f
    /** Identifies the same touching feature across steps for warm starting. */
    var key = 0L

    // The solver's part, set by [PileWorld]: arms from the centres of mass, tangent, effective masses.
    var rax = 0f
    var ray = 0f
    var rbx = 0f
    var rby = 0f
    var tx = 0f
    var ty = 0f
    var massN = 0f
    var massT = 0f
    /** Normal velocity the solver aims for: bounce when touching, gap / dt when speculative. */
    var target = 0f
    var jn = 0f
    var jt = 0f
}

/**
 * Where the [bodies] of the pile touch each other and its walls: pairs collide by separating axes
 * with clipped reference faces (Box2D style). Nothing here is allocated per step.
 */
internal class PileContacts(private val bodies: List<Body>, private val density: Float) {
    private val contacts = ArrayList<Contact>()

    /** Contacts found by the last [detect]; read them with [get]. */
    var count = 0
        private set

    operator fun get(i: Int): Contact = contacts[i]

    /** Thinnest part of any body, the yardstick for sub-stepping. */
    var minThickness = Float.MAX_VALUE
        private set

    /**
     * Overlap a pair already had where it was laid out (labels, widget margins). Contacts of
     * that pair only count penetration beyond it and the allowance shrinks over time, so the
     * pair eases apart instead of jumping in the first frame or sinking further.
     */
    private val allowance = HashMap<Long, Float>()
    /** The allowance of the pair in hand, and the deepest it reaches into each other. */
    private var penOffset = 0f
    private var deepest = 0f

    /**
     * Contacts are created this far before touching so fast bodies stop at the surface. Set
     * per pair from how far the two can close in one sub-step, so even a thrown icon meets
     * the contact before it overlaps.
     */
    private var speculative = 0f
    private val minSpeculative = 1.5f * density
    private var stepDt = 0f

    /** The bodies are laid out: notes the overlaps they start with. */
    fun start() {
        minThickness = (bodies.flatMap { it.parts.asList() }.minOfOrNull { min(it.width, it.height) } ?: Float.MAX_VALUE).coerceAtLeast(8f * density)
        for (i in bodies.indices) for (j in i + 1 until bodies.size) {
            deepest = 0f
            if (collidePair(bodies[i], bodies[j], record = false) && deepest > 0f) {
                allowance[pairKey(bodies[i], bodies[j])] = deepest + 0.5f * density
            }
        }
    }

    /** Eases bodies laid out overlapping apart over [dt] seconds. */
    fun shrinkAllowances(dt: Float) {
        if (allowance.isEmpty()) return
        val shrink = ALLOWANCE_DECAY * density * dt
        val entries = allowance.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            val left = entry.value - shrink
            if (left <= 0f) entries.remove() else entry.setValue(left)
        }
    }

    /** Finds the contacts of the posed bodies between walls [width] x [height] for a step of [dt] seconds. */
    fun detect(dt: Float, width: Float, height: Float) {
        stepDt = dt
        count = 0
        for (i in bodies.indices) {
            val a = bodies[i]
            for (j in i + 1 until bodies.size) broadPhase(a, bodies[j])
            collideWalls(a, width, height)
        }
    }

    private fun margin(speed: Float) = (speed * stepDt + minSpeculative).coerceAtMost(minThickness)

    /** A pair close enough to meet within this step, its speculative margin included, goes to the narrow phase. */
    private fun broadPhase(a: Body, b: Body) {
        speculative = margin(a.pointSpeed + b.pointSpeed)
        val dx = b.x - a.x
        val dy = b.y - a.y
        val reach = a.extent + b.extent + speculative
        if (dx * dx + dy * dy > reach * reach) return
        val key = if (allowance.isEmpty()) 0L else pairKey(a, b)
        val allowed = if (allowance.isEmpty()) null else allowance[key]
        penOffset = allowed ?: 0f
        deepest = 0f
        collidePair(a, b, record = true)
        penOffset = 0f
        // Only what is left is allowed from now on, so a pair that eased apart cannot sink back.
        if (allowed != null && deepest < allowed) {
            if (deepest <= 0f) allowance.remove(key) else allowance[key] = deepest
        }
    }

    private fun pairKey(a: Body, b: Body): Long {
        val low = min(a.index, b.index).toLong()
        val high = max(a.index, b.index).toLong()
        return low shl 32 or high
    }

    /** Narrow phase over all part pairs; returns whether anything touches. */
    private fun collidePair(a: Body, b: Body, record: Boolean): Boolean {
        var hit = false
        for (i in a.boxes.indices) for (j in b.boxes.indices) {
            if (collideBoxes(a, i, b, j, record)) hit = true
        }
        return hit
    }

    /**
     * SAT between two rounded boxes: up to two contact points ([collideFaces]), so flat faces rest
     * flat instead of balancing on a single corner. Points within [speculative] of touching are kept
     * too: the solver lets the bodies close that gap in one step but no further, so nothing passes
     * through between two steps. Where the cores are apart and their nearest features are two
     * corners, the rounded corners meet along the line between them (see [collideCorners]).
     * Returns whether the parts actually touch; [deepest] collects the raw penetration.
     */
    private fun collideBoxes(a: Body, ia: Int, b: Body, ib: Int, record: Boolean): Boolean {
        val wa = a.boxes[ia]
        val wb = b.boxes[ib]
        val radius = wa.r + wb.r
        val reach = radius + penOffset + if (record) speculative else 0f
        val sepA = maxSeparation(wa, wb)
        val edgeA = bestEdge
        if (sepA > reach) return false
        val sepB = maxSeparation(wb, wa)
        val edgeB = bestEdge
        if (sepB > reach) return false
        val apart = max(sepA, sepB) > 0f
        if (apart && closest(wa, wb) && nearCorner) return collideCorners(a, ia, b, ib, radius, reach, record)
        val flip = sepB > sepA + 0.1f * density
        val edge = if (flip) edgeB else edgeA
        val incident = incidentEdge(if (flip) wb else wa, edge, if (flip) wa else wb)
        val ref = if (flip) wb else wa
        // An incident edge beside the face: the parts meet at a corner if at all.
        if (!clipToFace(ref, edge, if (flip) wa else wb, incident)) {
            return apart && closest(wa, wb) && collideCorners(a, ia, b, ib, radius, reach, record)
        }
        return collideFaces(a, ia, b, ib, flip, edge, incident, reach, record)
    }

    /** Contacts where the edge clipped by [clipToFace] reaches the reference face [edge] (of b if [flip]). */
    private fun collideFaces(a: Body, ia: Int, b: Body, ib: Int, flip: Boolean, edge: Int, incident: Int, reach: Float, record: Boolean): Boolean {
        val ref = if (flip) b.boxes[ib] else a.boxes[ia]
        val inc = if (flip) a.boxes[ia] else b.boxes[ib]
        val radius = ref.r + inc.r
        val nx = ref.n[2 * edge]
        val ny = ref.n[2 * edge + 1]
        var hit = false
        for (k in 0 until 2) {
            val px = clip[2 * k]
            val py = clip[2 * k + 1]
            val sep = nx * (px - ref.v[2 * edge]) + ny * (py - ref.v[2 * edge + 1])
            if (sep > reach) continue
            if (sep <= radius) {
                hit = true
                deepest = max(deepest, radius - sep)
            }
            if (!record) continue
            // Midway between the two rounded surfaces.
            val m = (ref.r - inc.r - sep) / 2f
            val feature = featureKey(a, ia, b, ib) or ((if (flip) 1L else 0L) shl 5) or (edge.toLong() shl 3) or
                (incident.toLong() shl 1) or k.toLong()
            add(a, b, px + nx * m, py + ny * m, if (flip) -nx else nx, if (flip) -ny else ny, radius - sep - penOffset, feature)
        }
        return hit
    }

    /** The face [maxSeparation] found. */
    private var bestEdge = 0

    /** How far p's face of greatest gap is from q's vertices; the face goes to [bestEdge]. */
    private fun maxSeparation(p: WorldBox, q: WorldBox): Float {
        var best = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val nx = p.n[2 * i]
            val ny = p.n[2 * i + 1]
            val ox = p.v[2 * i]
            val oy = p.v[2 * i + 1]
            var sep = Float.MAX_VALUE
            for (j in 0 until 4) sep = min(sep, nx * (q.v[2 * j] - ox) + ny * (q.v[2 * j + 1] - oy))
            if (sep > best) {
                best = sep
                bestEdge = i
            }
        }
        return best
    }

    /** The edge of [inc] that faces [ref]'s [edge] most squarely. */
    private fun incidentEdge(ref: WorldBox, edge: Int, inc: WorldBox): Int {
        val nx = ref.n[2 * edge]
        val ny = ref.n[2 * edge + 1]
        var found = 0
        var minDot = Float.MAX_VALUE
        for (i in 0 until 4) {
            val d = inc.n[2 * i] * nx + inc.n[2 * i + 1] * ny
            if (d < minDot) {
                minDot = d
                found = i
            }
        }
        return found
    }

    /** The segment [clipToFace] cuts. */
    private val clip = FloatArray(4)

    /** Puts the [incident] edge of [inc] in [clip], cut to the span of [ref]'s [edge]; false when it lies beside it. */
    private fun clipToFace(ref: WorldBox, edge: Int, inc: WorldBox, incident: Int): Boolean {
        val next = (edge + 1) % 4
        val v1x = ref.v[2 * edge]
        val v1y = ref.v[2 * edge + 1]
        val v2x = ref.v[2 * next]
        val v2y = ref.v[2 * next + 1]
        val length = hypot(v2x - v1x, v2y - v1y)
        val tx = (v2x - v1x) / length
        val ty = (v2y - v1y) / length
        val end = (incident + 1) % 4
        clip[0] = inc.v[2 * incident]
        clip[1] = inc.v[2 * incident + 1]
        clip[2] = inc.v[2 * end]
        clip[3] = inc.v[2 * end + 1]
        return clipSegment(-tx, -ty, -(tx * v1x + ty * v1y)) && clipSegment(tx, ty, tx * v2x + ty * v2y)
    }

    /** Keeps the part of the segment in [clip] where n·p <= offset. */
    private fun clipSegment(nx: Float, ny: Float, offset: Float): Boolean {
        val d0 = nx * clip[0] + ny * clip[1] - offset
        val d1 = nx * clip[2] + ny * clip[3] - offset
        if (d0 > 0f && d1 > 0f) return false
        if (d0 > 0f || d1 > 0f) {
            val t = d0 / (d0 - d1)
            val ix = clip[0] + (clip[2] - clip[0]) * t
            val iy = clip[1] + (clip[3] - clip[1]) * t
            if (d0 > 0f) {
                clip[0] = ix
                clip[1] = iy
            } else {
                clip[2] = ix
                clip[3] = iy
            }
        }
        return true
    }

    /** What [closest] found: the nearest points on a and b, their distance, which features they are. */
    private val near = FloatArray(4)
    private var nearGap = 0f
    private var nearCorner = false
    private var nearFeature = 0

    /**
     * Nearest points of the two core boxes, which do not overlap: every corner of one against
     * every edge of the other. Sets [near], their distance [nearGap] and whether the nearest
     * feature on both sides is a corner ([nearCorner]) rather than a corner on a face.
     */
    private fun closest(p: WorldBox, q: WorldBox): Boolean {
        nearGap = Float.MAX_VALUE
        nearCorner = false
        scanCorners(p, q, fromIsA = true)
        scanCorners(q, p, fromIsA = false)
        return nearGap > 1e-3f && nearGap < Float.MAX_VALUE
    }

    private fun scanCorners(from: WorldBox, to: WorldBox, fromIsA: Boolean) {
        for (i in 0 until 4) {
            val px = from.v[2 * i]
            val py = from.v[2 * i + 1]
            for (j in 0 until 4) {
                val next = (j + 1) % 4
                val ax = to.v[2 * j]
                val ay = to.v[2 * j + 1]
                val ex = to.v[2 * next] - ax
                val ey = to.v[2 * next + 1] - ay
                val len = ex * ex + ey * ey
                val t = if (len < 1e-6f) 0f else (((px - ax) * ex + (py - ay) * ey) / len).coerceIn(0f, 1f)
                val cx = ax + ex * t
                val cy = ay + ey * t
                val gap = hypot(px - cx, py - cy)
                if (gap >= nearGap) continue
                nearGap = gap
                nearCorner = t <= CORNER_T || t >= 1f - CORNER_T
                if (fromIsA) {
                    near[0] = px
                    near[1] = py
                    near[2] = cx
                    near[3] = cy
                }
                else {
                    near[0] = cx
                    near[1] = cy
                    near[2] = px
                    near[3] = py
                }
                nearFeature = (if (fromIsA) 0 else 16) + i * 4 + j
            }
        }
    }

    /** One contact between two rounded corners (or a corner and a face), from [closest]. */
    private fun collideCorners(a: Body, ia: Int, b: Body, ib: Int, radius: Float, reach: Float, record: Boolean): Boolean {
        val gap = nearGap
        if (gap > reach) return false
        val hit = gap <= radius
        if (hit) deepest = max(deepest, radius - gap)
        if (!record) return hit
        val nx = (near[2] - near[0]) / gap
        val ny = (near[3] - near[1]) / gap
        val ra = a.boxes[ia].r
        val rb = b.boxes[ib].r
        // Midway between the two rounded surfaces.
        val px = (near[0] + nx * ra + near[2] - nx * rb) / 2f
        val py = (near[1] + ny * ra + near[3] - ny * rb) / 2f
        add(a, b, px, py, nx, ny, radius - gap - penOffset, featureKey(a, ia, b, ib) or CORNER_KEY or nearFeature.toLong())
        return hit
    }

    private fun collideWalls(b: Body, width: Float, height: Float) {
        val s = margin(b.pointSpeed)
        for (part in b.boxes.indices) {
            val box = b.boxes[part]
            val r = box.r
            for (corner in 0 until 4) {
                val vx = box.v[2 * corner]
                val vy = box.v[2 * corner + 1]
                val feature = (WALL_ID shl 40) or (b.index.toLong() shl 20) or (part.toLong() shl 12) or corner.toLong()
                if (vy + r > height - s) add(null, b, vx, height, 0f, -1f, vy + r - height, feature)
                if (vy - r < s) add(null, b, vx, 0f, 0f, 1f, r - vy, feature or (1L shl 4))
                if (vx + r > width - s) add(null, b, width, vy, -1f, 0f, vx + r - width, feature or (2L shl 4))
                if (vx - r < s) add(null, b, 0f, vy, 1f, 0f, r - vx, feature or (3L shl 4))
            }
        }
    }

    /** The bodies and parts of a contact's key; the low six bits are free for the feature. */
    private fun featureKey(a: Body, ia: Int, b: Body, ib: Int) =
        (a.index.toLong() shl 40) or (b.index.toLong() shl 20) or (ia.toLong() shl 12) or (ib.toLong() shl 6)

    private fun add(a: Body?, b: Body, px: Float, py: Float, nx: Float, ny: Float, pen: Float, key: Long) {
        if (count == contacts.size) contacts += Contact()
        val c = contacts[count++]
        c.a = a
        c.b = b
        c.px = px
        c.py = py
        c.nx = nx
        c.ny = ny
        c.pen = pen
        c.key = key
    }

    private companion object {
        /** How fast a pair laid out overlapping is eased apart, in dp per second. */
        const val ALLOWANCE_DECAY = 24f
        /** Body a in the key of a wall contact. */
        const val WALL_ID = 0xFFFFFL
        /** Key bit of a corner contact; part indices stay far below 0x80. */
        const val CORNER_KEY = 1L shl 19
        /** Share of an edge at either end where the nearest point counts as its corner. */
        const val CORNER_T = 0.001f
    }
}
