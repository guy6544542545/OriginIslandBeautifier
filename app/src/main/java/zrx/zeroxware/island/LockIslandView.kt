package zrx.zeroxware.island

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The lock screen island ([LockIslandHook]), drawn after the iPhone's: a black capsule around the
 * punch-hole camera with a small padlock at its left end. When the face is scanned the capsule
 * grows, the padlock with it, and a turquoise Face ID ring spins at the right end like a gyroscope.
 * On success the ring settles into a flat circle, the shackle turns half a turn about its right leg
 * and lifts open, and the capsule goes back to its resting size with the open padlock; when the
 * keyguard leaves, the contents fade and the capsule shrinks into the camera. A failed scan fades
 * the ring, shakes the padlock and rests again; there is no text.
 *
 * Geometry and contents follow springs, so a new state can arrive in the middle of any animation.
 * The view fills its window from the top of the screen, so its coordinates are screen coordinates.
 */
@SuppressLint("ViewConstructor")
internal class LockIslandView(context: Context, private val anchor: Anchor) : View(context) {
    /** Camera centre, the size of the dot that covers it, and the size unit (vivo's island dp). */
    class Anchor(val cx: Float, val cy: Float, val hole: Float, val unit: Float)

    enum class Mode { HIDDEN, LOCKED, SCANNING, FAILED, UNLOCKED }

    var mode = Mode.HIDDEN
        private set
    /** Called once the capsule has shrunk into the camera. */
    var onHidden: (() -> Unit)? = null

    private val u = anchor.unit
    private val restWidth = 112 * u
    private val restHeight = 32 * u
    private val bigWidth = 156 * u
    private val bigHeight = 42 * u
    private val top = anchor.cy - restHeight / 2

    private val width = Spring(anchor.hole, 320f, 0.74f)
    private val height = Spring(anchor.hole, 320f, 0.74f)
    /** 0 the resting capsule, 1 the grown one: the padlock's size and place follow it. */
    private val grow = Spring(0f, 320f, 0.74f)
    private val content = Spring(0f, 520f, 1f)
    private val ring = Spring(0f, 420f, 1f)
    /** 0 the spinning Face ID ring, 1 the flat circle of a recognised face. */
    private val settle = Spring(0f, 260f, 0.9f)
    private val open = Spring(0f, 300f, 0.78f)
    private val springs = arrayOf(width, height, grow, content, ring, settle, open)

    private var shakeStart = 0L
    /** When the shackle starts to turn: right after the ring has settled. */
    private var openAt = 0L
    /** When the capsule starts to shrink: its contents fade out first. */
    private var hideAt = 0L
    /** When the opened capsule goes back to its resting size, the open padlock in it. */
    private var restAt = 0L
    private var lastFrame = 0L
    /** A frame is on its way; new targets join the running animation instead of restarting the clock. */
    private var running = false
    private val started = System.nanoTime()

    private val blob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Moves to [mode]; from [Mode.HIDDEN] the capsule grows out of the camera. */
    fun show(mode: Mode) {
        if (this.mode == Mode.HIDDEN && mode != Mode.HIDDEN && width.value <= anchor.hole + 1f) reset()
        val previous = this.mode
        this.mode = mode
        val now = System.nanoTime()
        if (mode == Mode.FAILED && previous != Mode.FAILED) shakeStart = now
        if (mode == Mode.HIDDEN && previous != Mode.HIDDEN) hideAt = now + HIDE_DELAY_NS
        if (mode == Mode.UNLOCKED && previous != Mode.UNLOCKED) {
            // With a face ring up, the ring settles first and the shackle turns after it.
            openAt = now + if (ring.value > 0.3f && settle.value < 0.9f) OPEN_DELAY_NS else 0L
            restAt = openAt + REST_AFTER_OPEN_NS
        }
        retarget()
    }

    /** Back to nothing at once, without an animation (the screen went off). */
    fun reset() {
        mode = Mode.HIDDEN
        width.snap(anchor.hole)
        height.snap(anchor.hole)
        grow.snap(0f); content.snap(0f); ring.snap(0f); settle.snap(0f); open.snap(0f)
        shakeStart = 0L
        openAt = 0L
        hideAt = 0L
        restAt = 0L
        lastFrame = 0L
        running = false
        invalidate()
    }

    private fun retarget() {
        when (mode) {
            // The capsule itself shrinks once the contents have faded (onDraw, at hideAt).
            Mode.HIDDEN -> content.target = 0f
            Mode.LOCKED -> {
                width.target = restWidth; height.target = restHeight; grow.target = 0f
                content.target = 1f; ring.target = 0f; settle.target = 0f; open.target = 0f
            }
            Mode.SCANNING -> {
                width.target = bigWidth; height.target = bigHeight; grow.target = 1f
                content.target = 1f; ring.target = 1f; settle.target = 0f; open.target = 0f
            }
            Mode.FAILED -> {
                width.target = bigWidth; height.target = bigHeight; grow.target = 1f
                content.target = 1f; ring.target = 0f; settle.target = 0f; open.target = 0f
            }
            Mode.UNLOCKED -> {
                content.target = 1f; settle.target = 1f
                if (System.nanoTime() >= restAt) {
                    // Already opened and back at rest: repeated calls keep it there.
                    width.target = restWidth; height.target = restHeight; grow.target = 0f; ring.target = 0f
                } else {
                    width.target = bigWidth; height.target = bigHeight; grow.target = 1f
                    // The ring stays only if a face was being scanned; a fingerprint or PIN opens the lock alone.
                    ring.target = if (ring.value > 0.3f) 1f else 0f
                }
            }
        }
        kick()
    }

    private fun kick() {
        if (running) return
        running = true
        lastFrame = 0L
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.034f)
        lastFrame = now
        if (mode == Mode.UNLOCKED && now >= openAt) open.target = 1f
        if (mode == Mode.UNLOCKED && now >= restAt && grow.target != 0f) {
            width.target = restWidth; height.target = restHeight; grow.target = 0f
            ring.target = 0f
        }
        if (mode == Mode.HIDDEN && now >= hideAt) {
            width.target = anchor.hole * DOT_END
            height.target = anchor.hole * DOT_END
        }
        springs.forEach { it.step(dt) }
        val shaking = shakeStart != 0L && now - shakeStart < SHAKE_NS
        if (!shaking) shakeStart = 0L
        val spinning = ring.value > 0.01f && settle.value < 0.999f
        val waiting = (mode == Mode.UNLOCKED && (open.target < 1f || grow.target != 0f)) || (mode == Mode.HIDDEN && now < hideAt)
        val moving = shaking || spinning || waiting || springs.any { !it.settled() }
        running = moving

        val w = width.value
        val h = height.value
        if (mode == Mode.HIDDEN && !moving) {
            lastFrame = 0L
            onHidden?.invoke()
            return
        }
        // The black dot fades only once it is inside the camera's own black, so it never shows grey.
        val alpha = if (mode == Mode.HIDDEN) ((w - anchor.hole * DOT_END) / (anchor.hole * (1 - DOT_END))).coerceIn(0f, 1f) else 1f
        val left = anchor.cx - w / 2
        // The capsule hangs from the top of the resting one and grows down and sideways.
        val boxTop = if (h < restHeight) anchor.cy - h / 2 else top
        val r = min(w, h) / 2
        blob.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(left, boxTop, left + w, boxTop + h, r, r, blob)

        val visible = content.value.coerceIn(0f, 1f) * alpha
        if (visible > 0.01f) {
            canvas.save()
            canvas.clipRect(left, boxTop, left + w, boxTop + h)
            val g = grow.value
            val midY = boxTop + h / 2
            // Fading contents also shrink a little, as the iPhone's blur out.
            val scale = 0.82f + 0.18f * visible
            val inset = h * 0.6f
            val shake = if (shaking) {
                val t = (now - shakeStart) / 1e9f
                (4 * u * sin(2 * PI * 5.0 * t) * exp(-t / 0.25)).toFloat()
            } else 0f
            drawLock(canvas, left + inset + shake, midY, (10 + 7 * g) * u * scale, visible)
            val ringAlpha = ring.value.coerceIn(0f, 1f) * visible
            if (ringAlpha > 0.01f) {
                drawRing(canvas, left + w - inset, midY, 10 * u * scale * (0.7f + 0.3f * ring.value.coerceIn(0f, 1f)),
                    ringAlpha, settle.value.coerceIn(0f, 1f), (now - started) / 1e9f)
            }
            canvas.restore()
        }
        if (moving) postInvalidateOnAnimation()
    }

    /**
     * A padlock [size] tall centred on ([x], [y]), in SF Symbols' lock.fill proportions. Opening
     * turns the shackle half a turn about its right leg (edge-on halfway), so the free leg ends up
     * right of the body, and lifts it.
     */
    private fun drawLock(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float) {
        val bodyW = 0.91f * size
        val bodyH = 0.55f * size
        val bodyBottom = y + size / 2
        val bodyTop = bodyBottom - bodyH
        val r = 0.24f * size
        val legAbove = 0.15f * size
        val o = open.value
        val angle = (PI * o.coerceIn(0f, 1.08f)).toFloat()
        val turn = cos(angle)
        val lift = 0.16f * size * o
        val pivot = x + r
        val arcY = bodyTop - legAbove - lift
        val inBody = bodyTop + 0.08f * size
        stroke.color = GLYPH
        stroke.alpha = (255 * alpha).toInt()
        stroke.strokeWidth = 0.145f * size
        path.reset()
        path.moveTo(pivot, inBody)
        path.lineTo(pivot, arcY)
        // The arc as a polyline, squeezed about the pivot leg: a stroke keeps its width edge-on.
        for (step in 1..ARC_STEPS) {
            val phi = PI.toFloat() * step / ARC_STEPS
            val px = x + r * cos(phi)
            path.lineTo(pivot + (px - pivot) * turn, arcY - r * sin(phi))
        }
        val freeX = pivot + (x - r - pivot) * turn
        val freeEnd = inBody + (arcY + 0.12f * size - inBody) * o.coerceIn(0f, 1f)
        path.lineTo(freeX, freeEnd)
        canvas.drawPath(path, stroke)
        fill.color = GLYPH
        fill.alpha = (255 * alpha).toInt()
        val corner = 0.12f * size
        canvas.drawRoundRect(x - bodyW / 2, bodyTop, x + bodyW / 2, bodyBottom, corner, corner, fill)
    }

    /**
     * The Face ID ring: two glowing turquoise ellipses that tumble and turn like a gyroscope while
     * the face is scanned and flatten into one circle as [settled] reaches 1.
     */
    private fun drawRing(canvas: Canvas, x: Float, y: Float, radius: Float, alpha: Float, settled: Float, time: Float) {
        for (k in 0..1) {
            val tumble = 0.28f + 0.6f * abs(sin(time * 2 * PI.toFloat() * 0.65f + k * 1.9f))
            val squash = tumble + (1 - tumble) * settled
            val turn = (time * 300f + k * 70f) % 360f * (1 - settled)
            canvas.save()
            canvas.rotate(turn, x, y)
            val ry = radius * squash
            stroke.color = RING_GLOW
            stroke.alpha = (80 * alpha).toInt()
            stroke.strokeWidth = 4.2f * u
            canvas.drawOval(x - radius, y - ry, x + radius, y + ry, stroke)
            stroke.color = RING_CORE
            stroke.alpha = (255 * alpha * (if (k == 0) 1f else 0.75f + 0.25f * settled)).toInt()
            stroke.strokeWidth = 1.8f * u
            canvas.drawOval(x - radius, y - ry, x + radius, y + ry, stroke)
            canvas.restore()
        }
    }

    /** A damped spring towards [target]; [damping] 1 is critical, lower bounces. */
    private class Spring(var value: Float, private val stiffness: Float, damping: Float) {
        var target = value
        private var velocity = 0f
        private val friction = 2f * damping * sqrt(stiffness)

        fun snap(to: Float) { value = to; target = to; velocity = 0f }

        fun step(dt: Float) {
            var left = dt
            while (left > 0f) {
                val h = min(left, 0.004f)
                velocity += (-stiffness * (value - target) - friction * velocity) * h
                value += velocity * h
                left -= h
            }
        }

        fun settled(): Boolean {
            val scale = max(1f, abs(target))
            val done = abs(value - target) < 0.002f * scale && abs(velocity) < 0.02f * scale
            if (done) snap(target)
            return done
        }
    }

    private companion object {
        const val SHAKE_NS = 650_000_000L
        const val OPEN_DELAY_NS = 160_000_000L
        const val HIDE_DELAY_NS = 140_000_000L
        const val REST_AFTER_OPEN_NS = 450_000_000L
        /** The dot ends smaller than vivo's camera cover, inside the punch hole. */
        const val DOT_END = 0.7f
        const val ARC_STEPS = 14
        val GLYPH = Color.rgb(240, 240, 240)
        val RING_GLOW = Color.rgb(40, 180, 210)
        val RING_CORE = Color.rgb(120, 228, 245)
    }
}
