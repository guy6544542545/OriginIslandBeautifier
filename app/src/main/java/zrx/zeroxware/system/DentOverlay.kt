package zrx.zeroxware.system

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.Surface
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh
import zrx.zeroxware.core.TYPED_MAX

/**
 * Draws the Pop Out dents: a black bump pushing in from the screen edge at each key, with a faint
 * light rim so it reads on dark content too. Each key has a spring from 0 (flush) to 1 (fully
 * in); a press is stiff and quick, a release softer with some wobble.
 */
internal class DentOverlay(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * dp
    }
    private val outline = Path()
    private val springs = Array(EdgeKeys.KEY_COUNT) { Spring() }
    /** Key positions along the long edge, in pixels from the top in the natural orientation. */
    private val along = FloatArray(EdgeKeys.KEY_COUNT)
    /** Which keys sit on the left edge. */
    private val onLeft = BooleanArray(EdgeKeys.KEY_COUNT)
    private var depthDp = EdgeKeys.DEFAULT_DEPTH
    private var lastFrame = 0L
    private var animating = false
    private val frame = Choreographer.FrameCallback(::step)

    /** True while calibration keeps every dent out. */
    var holding = false
        private set

    private class Spring {
        var position = 0f
        var speed = 0f
        var goal = 0f
        var downAt = 0L
        /** Released before the minimum press time: let go once it has passed. */
        var letGoLater = false

        fun push() {
            goal = 1f
            speed += KICK
        }

        fun rest() {
            position = 0f
            speed = 0f
            goal = 0f
            letGoLater = false
        }

        /** Advances by [dt] seconds in a few sub-steps; stiffer and better damped while pressed. */
        fun advance(dt: Float) {
            val pressed = goal > 0f
            val k = if (pressed) 900f else 520f
            val friction = 2f * (if (pressed) 0.62f else 0.38f) * sqrt(k)
            val h = dt / SUBSTEPS
            for (i in 0 until SUBSTEPS) {
                speed += (k * (goal - position) - friction * speed) * h
                position += speed * h
            }
        }

        fun settled(): Boolean = goal == 0f && abs(position) < 0.05f && abs(speed) < 0.5f
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        reload()
    }

    fun reload() {
        val resolver = context.contentResolver
        val set = runCatching { Settings.Global.getString(resolver, EdgeKeys.SETTING_DEPTH)?.toFloatOrNull() }.getOrNull()
        depthDp = (set ?: EdgeKeys.DEFAULT_DEPTH).coerceIn(1f, TYPED_MAX.toFloat())
        val long = EdgeKeys.longSide(context)
        for (spot in EdgeKeys.SPOTS) {
            along[spot.index] = EdgeKeys.positionPx(resolver, spot, long)
            onLeft[spot.index] = EdgeKeys.onLeft(resolver, spot)
        }
        invalidate()
    }

    fun hold(on: Boolean) {
        holding = on
        for (s in springs) {
            s.letGoLater = false
            if (on) s.push() else s.goal = 0f
        }
        startSprings()
    }

    fun key(index: Int, down: Boolean) {
        if (holding) return
        val s = springs[index]
        val now = SystemClock.uptimeMillis()
        when {
            down -> {
                s.downAt = now
                s.letGoLater = false
                s.push()
            }
            // Even a very short tap shows the dent.
            now - s.downAt < MIN_PRESS_MS -> s.letGoLater = true
            else -> s.goal = 0f
        }
        startSprings()
    }

    /** A short press of [index], to show where its dent sits. */
    fun flash(index: Int) {
        if (holding) return
        key(index, true)
        postDelayed({ key(index, false) }, FLASH_MS)
    }

    fun clear() {
        holding = false
        springs.forEach(Spring::rest)
        Choreographer.getInstance().removeFrameCallback(frame)
        animating = false
        visibility = GONE
    }

    private fun startSprings() {
        visibility = VISIBLE
        if (animating) return
        animating = true
        lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun step(frameNanos: Long) {
        val dt = if (lastFrame == 0L) 1f / 120f else ((frameNanos - lastFrame) / 1e9f).coerceIn(0.001f, 0.034f)
        lastFrame = frameNanos
        val now = SystemClock.uptimeMillis()
        var moving = false
        for (s in springs) {
            if (s.letGoLater && now - s.downAt >= MIN_PRESS_MS) {
                s.letGoLater = false
                s.goal = 0f
            }
            s.advance(dt)
            if (s.settled()) s.rest() else moving = true
        }
        invalidate()
        if (moving) {
            Choreographer.getInstance().postFrameCallback(frame)
        } else {
            animating = false
            visibility = GONE
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val longSide = (if (sideways) width else height).toFloat()
        val shortSide = (if (sideways) height else width).toFloat()
        for (index in springs.indices) {
            val v = springs[index].position
            if (v <= 0.01f) continue
            val unit = v.coerceIn(0f, 1f)
            val half = EdgeKeys.SPOTS[index].halfDp * dp * (0.85f + 0.15f * v.coerceAtMost(1.2f))
            traceDent(along[index], half, depthDp * dp * v, (6f + 4f * unit) * dp, longSide)
            canvas.save()
            toNaturalEdge(canvas, rotation, shortSide, onLeft[index])
            // While calibrating the screen behind is black too: a grey dent with a bright rim shows the key's length.
            fill.color = if (holding) CALIBRATION_FILL else Color.BLACK
            canvas.drawPath(outline, fill)
            edge.alpha = ((if (holding) 230f else 90f) * unit).toInt()
            canvas.drawPath(outline, edge)
            canvas.restore()
        }
    }

    /**
     * The dent in edge space: x is how far in from the edge, y the position along it. Its depth
     * follows a soft step up at [centre] - [half] and down at [centre] + [half] (a difference of
     * two tanh), so the neck flares into the edge, with a slight dome so the tip is rounded.
     */
    private fun traceDent(centre: Float, half: Float, depth: Float, soft: Float, length: Float) {
        outline.rewind()
        val rise = centre - half
        val fall = centre + half
        val from = maxOf(0f, rise - 3.2f * soft)
        val to = minOf(length, fall + 3.2f * soft)
        outline.moveTo(-1f, from)
        for (i in 0..SAMPLES) {
            val y = from + (to - from) * i / SAMPLES
            val step = (tanh((y - rise) / soft) - tanh((y - fall) / soft)) / 2f
            val off = (y - centre) / (half + soft)
            val dome = 1f - 0.12f * off * off
            outline.lineTo(depth * maxOf(step, 0f) * maxOf(dome, 0f), y)
        }
        outline.lineTo(-1f, to)
        outline.close()
    }

    /** Turns the canvas so edge space lands on the key's edge (right, or [left]) in any rotation. */
    private fun toNaturalEdge(canvas: Canvas, rotation: Int, naturalWidth: Float, left: Boolean) {
        val w = width.toFloat()
        val h = height.toFloat()
        when (rotation) {
            Surface.ROTATION_90 -> {
                canvas.translate(0f, h)
                canvas.rotate(-90f)
            }
            Surface.ROTATION_180 -> {
                canvas.translate(w, h)
                canvas.rotate(180f)
            }
            Surface.ROTATION_270 -> {
                canvas.translate(w, 0f)
                canvas.rotate(90f)
            }
        }
        if (!left) {
            canvas.translate(naturalWidth, 0f)
            canvas.scale(-1f, 1f)
        }
    }

    private companion object {
        const val MIN_PRESS_MS = 110L
        const val FLASH_MS = 260L
        const val CALIBRATION_FILL = 0xFF4A4A4E.toInt()
        const val KICK = 4f
        const val SUBSTEPS = 4
        const val SAMPLES = 48
    }
}
