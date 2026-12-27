package zrx.zeroxware.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.os.SystemClock
import android.view.Choreographer
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The fallen pile: an overlay over the stage that runs a small rigid-body simulation
 * ([PileWorld]) and moves the real views along. Every piece is made of rounded rectangles
 * ([ItemOutline]). A piece can be dragged and thrown; a double tap on empty space sends the pile
 * home.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility") // made in code; nothing on it to click
internal class PileView(context: Context, private val shaker: Shaker) : View(context) {
    /** One launcher item as a rigid body: the real [view] is moved through its translation and rotation. */
    private class Piece(
        val view: View, index: Int, parts: Array<Part>, val restX: Float, val restY: Float,
        /** The view's centre seen from the centre of mass, unturned. */
        private val centreDx: Float, private val centreDy: Float,
    ) : Body(index, parts, restX, restY) {
        private val baseTx = view.translationX
        private val baseTy = view.translationY
        private val baseRotation = view.rotation
        /** From the view's pivot to its centre, scaled: the view turns about its pivot, the piece about its centre. */
        private val pivotDx = (view.width / 2f - view.pivotX) * view.scaleX
        private val pivotDy = (view.height / 2f - view.pivotY) * view.scaleY

        /** Moves the real view to where the piece is. */
        fun place() {
            val (centreX, centreY) = world(centreDx, centreDy)
            val c = cos(angle)
            val s = sin(angle)
            // Turning about the pivot shifts the centre; take that back out.
            view.translationX = baseTx + centreX - (restX + centreDx) + pivotDx - (pivotDx * c - pivotDy * s)
            view.translationY = baseTy + centreY - (restY + centreDy) + pivotDy - (pivotDx * s + pivotDy * c)
            view.rotation = baseRotation + Math.toDegrees(angle.toDouble()).toFloat()
        }

        fun reset() {
            view.translationX = baseTx
            view.translationY = baseTy
            view.rotation = baseRotation
        }
    }

    /** Clipping and z order changed for the fall, to be put back afterwards. */
    private class Freed {
        private val groups = LinkedHashMap<ViewGroup, BooleanArray>()
        private val depths = ArrayList<Pair<View, Float>>()
        private var lifted: Pair<View, ViewOutlineProvider?>? = null

        /** Lets [view] leave its cell: no ancestor up to [root] clips it. */
        fun unclip(view: View, root: ViewGroup) {
            var group = view.parent as? ViewGroup
            while (group != null) {
                groups.getOrPut(group) {
                    booleanArrayOf(group.clipChildren, group.clipToPadding, group.clipToOutline).also {
                        group.clipChildren = false
                        group.clipToPadding = false
                        group.clipToOutline = false
                    }
                }
                if (group === root) break
                group = group.parent as? ViewGroup
            }
        }

        fun shift(view: View, dz: Float) {
            depths += view to view.translationZ
            view.translationZ += dz
        }

        /** Over everything, with no outline that would cast or clip. */
        fun lift(view: View) {
            lifted = view to view.outlineProvider
            view.outlineProvider = null
            shift(view, 2f)
        }

        fun restore() {
            for ((group, flags) in groups) {
                group.clipChildren = flags[0]
                group.clipToPadding = flags[1]
                group.clipToOutline = flags[2]
            }
            groups.clear()
            for ((view, z) in depths.asReversed()) view.translationZ = z
            depths.clear()
            lifted?.let { (view, outline) -> view.outlineProvider = outline }
            lifted = null
        }
    }

    private val density = resources.displayMetrics.density
    /** Bottom to top: the last one is the first a finger takes. */
    private val pieces = ArrayList<Piece>()
    private val world = PileWorld(pieces, density, shaker.gravity, ::click)
    private val freed = Freed()
    private var running = false
    private var homing = false
    private var finished = false
    private var lastFrameNs = 0L
    private var lastClick = 0L
    private val ticker = Choreographer.FrameCallback(::frame)
    private val doubleTap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (pieces.any { it.covers(e.x, e.y) }) return false
            shaker.putBack(animated = true)
            return true
        }
    })

    /** Frees the stage's views and moves its other views out of the way. */
    fun free(stage: Stage) {
        stage.sink.forEach { freed.shift(it, -4f) }
        stage.pieces.forEach { freed.unclip(it, stage.host) }
        stage.lift?.let(freed::lift)
    }

    /** Adds [view] as a piece; [origin] is this pile's top left on screen. */
    fun add(view: View, origin: IntArray) {
        val sx = view.scaleX
        val sy = view.scaleY
        val w = view.width * sx
        val h = view.height * sy
        if (w < 2f || h < 2f) return
        val at = IntArray(2).also(view::getLocationOnScreen)
        // The parts are measured from the view's visual centre, here in pile space.
        val centreX = at[0] - origin[0] + w / 2f
        val centreY = at[1] - origin[1] + h / 2f
        val halfW = view.width / 2f
        val halfH = view.height / 2f
        val rects = (shaker.glass(view)?.let(::listOf) ?: ItemOutline(view).parts()).map { (r, corner) ->
            RectF((r.left - halfW) * sx, (r.top - halfH) * sy, (r.right - halfW) * sx, (r.bottom - halfH) * sy) to corner * min(sx, sy)
        }
        // Centre of mass: the parts' centres weighted by their area.
        val area = rects.sumOf { (r, _) -> (r.width() * r.height()).toDouble() }.toFloat()
        val mx = rects.sumOf { (r, _) -> (r.centerX() * r.width() * r.height()).toDouble() }.toFloat() / area
        val my = rects.sumOf { (r, _) -> (r.centerY() * r.width() * r.height()).toDouble() }.toFloat() / area
        val parts = Array(rects.size) { Part.of(rects[it].first, rects[it].second, mx, my) }
        val piece = Piece(view, pieces.size, parts, centreX + mx, centreY + my, -mx, -my)
        piece.weigh(density)
        // Upright views have no inertia and only slide. The rest start with a barely visible
        // spin, so the pile never looks scripted; nothing is thrown, pieces start where they are.
        if (shaker.upright(view)) piece.invInertia = 0f else piece.spin = (Random.nextFloat() - 0.5f) * 0.6f
        piece.pose()
        pieces += piece
    }

    fun start() {
        world.start()
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(ticker)
    }

    private fun frame(now: Long) {
        if (!running) return
        val dt = if (lastFrameNs == 0L) 1f / 120f else ((now - lastFrameNs) / 1e9f).coerceIn(0.002f, 0.033f)
        lastFrameNs = now
        // Before the pile is laid out its walls sit at 0 and would shove everything up and left.
        if (!homing && width > 0 && height > 0) {
            world.advance(dt, width.toFloat(), height.toFloat())
            pieces.forEach(Piece::place)
        }
        Choreographer.getInstance().postFrameCallback(ticker)
    }

    /** The flight home, if one is running; [finish] stops it. */
    private var homeFlight: ValueAnimator? = null

    /** Every piece flies back to where it was laid out, then [done]. */
    fun flyHome(done: () -> Unit) {
        if (homing) return
        homing = true
        world.grip = null
        val fromX = FloatArray(pieces.size) { pieces[it].x }
        val fromY = FloatArray(pieces.size) { pieces[it].y }
        // The shorter way round: angles folded into -π..π.
        val fromAngle = FloatArray(pieces.size) { pieces[it].angle.let { a -> atan2(sin(a), cos(a)) } }
        val home = ValueAnimator.ofFloat(0f, 1f)
        home.duration = HOME_MS
        home.interpolator = OvershootInterpolator(1.1f)
        home.addUpdateListener { animation ->
            val t = animation.animatedValue as Float
            for ((i, piece) in pieces.withIndex()) {
                piece.x = fromX[i] + (piece.restX - fromX[i]) * t
                piece.y = fromY[i] + (piece.restY - fromY[i]) * t
                piece.angle = fromAngle[i] * (1f - t)
                piece.place()
            }
        }
        home.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = done()
        })
        homeFlight = home
        home.start()
    }

    /** Puts every view back as it was and removes the pile. Runs once, even if the flight home ends later. */
    fun finish() {
        if (finished) return
        finished = true
        homeFlight?.let {
            it.removeAllListeners()
            it.cancel()
        }
        homeFlight = null
        running = false
        Choreographer.getInstance().removeFrameCallback(ticker)
        pieces.forEach(Piece::reset)
        pieces.clear()
        freed.restore()
        (parent as? ViewGroup)?.removeView(this)
        shaker.afterReturn()
    }

    /** A touch from the window above, in screen coordinates. */
    fun forward(event: MotionEvent): Boolean {
        val at = IntArray(2).also(::getLocationOnScreen)
        val local = MotionEvent.obtain(event)
        local.setLocation(event.rawX - at[0], event.rawY - at[1])
        try {
            dispatchTouchEvent(local)
        } finally {
            local.recycle()
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (homing) return true
        doubleTap.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> world.grip = pieces.lastOrNull { it.covers(event.x, event.y) }?.let { piece ->
                pieces.remove(piece)
                pieces.add(piece)
                val (lx, ly) = piece.local(event.x, event.y)
                Grip(piece, lx, ly, event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> world.grip?.let {
                it.x = event.x
                it.y = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> world.grip = null
        }
        return true
    }

    /** A light tick for hard impacts, at most one per [CLICK_GAP_MS]. */
    private fun click() {
        val now = SystemClock.uptimeMillis()
        if (now - lastClick < CLICK_GAP_MS) return
        lastClick = now
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private companion object {
        const val HOME_MS = 520L
        const val CLICK_GAP_MS = 70L
    }
}
