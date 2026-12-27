package zrx.zeroxware.island

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.phoneText

/**
 * The flashlight's expanded island card, drawn after the iPhone's: the torch at the bottom throws
 * a soft beam upwards, a solid arc marks how far the light reaches (its level), a dotted arc the
 * full reach, and a small sun sits past the arc's end. Dragging up and down sets the level (in
 * steps, or from 17.1.13.26 without them, as vivo's own panel does), sideways the width of the
 * beam; the X300's torch has no beam control, so the width is only drawn. Tapping the torch
 * switches it.
 */
class TorchCard(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val torch = Torch(context)
    private val maximum = torch.levels
    private val stepless = torch.stepless
    private var level =
        Settings.Global.getInt(context.contentResolver, torch.levelSetting, maximum).coerceIn(1, maximum)
    /** On a [stepless] torch: the brightness last sent to it and when, so a fast drag sends at most one a frame. */
    private var sent = 0
    private var sentAt = 0L
    /** A brightness held back by the one-a-frame limit goes out once the frame is over. */
    private val catchUp = Runnable { if (enabled && gesture != null && sent != level) send(level) }
    private var enabled = Settings.Global.getInt(context.contentResolver, SETTING_ON, 0) == 1
    /** How far the light reaches, 0..1; follows the finger while dragging and settles on [level]. */
    private var reach = share(level)
    /** Half the beam's angle, in degrees. */
    private var beam =
        Settings.Global.getInt(context.contentResolver, SETTING_BEAM, DEFAULT_BEAM).toFloat().coerceIn(MIN_BEAM, MAX_BEAM)
    /** The beam fades in as the card opens. */
    private var shown = 0f
    private val glow = TorchGlow()
    private var glowDirty = true
    private var settle: ValueAnimator? = null
    private var appear: ValueAnimator? = null

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.7f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyph = Path()
    private val glyphBounds = RectF()
    private val arcBounds = RectF()

    /** A drag in progress: where it started and what the card showed then. */
    private class Gesture(val x: Float, val y: Float, val reach: Float, val beam: Float) {
        var moved = false
    }

    private var gesture: Gesture? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    /** The torch switched elsewhere (the quick tile, vivo's panel): follow it. */
    private val watcher = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, on: Boolean) {
            if (cameraId != torch.id) return
            enabled = on
            if (on) {
                level = torch.level(level).coerceIn(1, maximum)
                if (gesture == null) reach = share(level)
            }
            refresh()
        }
    }
    private var watching = false

    init {
        isClickable = true
        isFocusable = true
        describe()
    }

    private fun refresh() {
        glowDirty = true
        describe()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!watching) {
            watching = runCatching { torch.listen(watcher, Handler(Looper.getMainLooper())) }
                .onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", "torch callback", it) }
                .isSuccess
        }
        appear?.cancel()
        appear = tween(shown, 1f, APPEAR_MS, DecelerateInterpolator(1.6f)) { shown = it }
    }

    override fun onDetachedFromWindow() {
        if (watching) runCatching { torch.stopListening(watcher) }
        watching = false
        appear?.cancel()
        settle?.cancel()
        removeCallbacks(catchUp)
        super.onDetachedFromWindow()
    }

    private fun tween(from: Float, to: Float, ms: Long, ease: TimeInterpolator, set: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = ease
            addUpdateListener {
                set(it.animatedValue as Float)
                glowDirty = true
                invalidate()
            }
            start()
        }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = resolveSize((CARD_WIDTH_DP * density).roundToInt(), widthSpec)
        setMeasuredDimension(w, resolveSize((w * CARD_RATIO).roundToInt(), heightSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glowDirty = true
    }

    // Geometry, all from the card's size: the beam starts a little above the torch's head.
    private val originX get() = width / 2f
    private val originY get() = height * ORIGIN_Y
    private val fullReach get() = width * FULL_REACH
    private val radius get() = width * MIN_REACH + (fullReach - width * MIN_REACH) * reach

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val light = if (enabled) shown else 0f
        if (light > 0f) {
            if (glowDirty) {
                glowDirty = false
                glow.render(width, height, originX, originY, radius, fullReach, beam, shown * (0.62f + 0.38f * reach))
            }
            glow.draw(canvas)
        }
        val arcs = if (enabled) shown else OFF_ARCS
        drawDots(canvas, arcs)
        val r = radius
        arcPaint.color = ARC
        arcPaint.alpha = (255 * arcs).roundToInt()
        arcBounds.set(originX - r, originY - r, originX + r, originY + r)
        canvas.drawArc(arcBounds, -90f - beam, 2 * beam, false, arcPaint)
        if (enabled) drawSun(canvas, r, shown)
        drawTorch(canvas)
    }

    /** The full reach: dots spaced evenly along the arc, as wide as the beam. */
    private fun drawDots(canvas: Canvas, alpha: Float) {
        val r = fullReach
        val sweep = Math.toRadians(2.0 * beam).toFloat()
        val count = (r * sweep / (DOT_SPACING_DP * density)).roundToInt().coerceAtLeast(2)
        dotPaint.color = DOTS
        dotPaint.alpha = ((DOTS ushr 24) * alpha).roundToInt()
        for (k in 0..count) {
            val angle = Math.toRadians((-beam + 2 * beam * k / count).toDouble())
            canvas.drawCircle(originX + r * sin(angle).toFloat(), originY - r * cos(angle).toFloat(), DOT_RADIUS_DP * density, dotPaint)
        }
    }

    /** A small sun just past the right end of the strength arc. */
    private fun drawSun(canvas: Canvas, r: Float, alpha: Float) {
        val angle = Math.toRadians((beam + SUN_ANGLE).toDouble())
        val distance = r + SUN_OFFSET_DP * density
        val cx = originX + distance * sin(angle).toFloat()
        val cy = originY - distance * cos(angle).toFloat()
        arcPaint.color = ARC
        arcPaint.alpha = (255 * alpha).roundToInt()
        val stroke = arcPaint.strokeWidth
        arcPaint.strokeWidth = 1.2f * density
        canvas.drawCircle(cx, cy, 2.7f * density, arcPaint)
        arcPaint.strokeWidth = stroke
        dotPaint.color = ARC
        dotPaint.alpha = (255 * alpha).roundToInt()
        for (k in 0 until 8) {
            val ray = Math.toRadians(k * 45.0)
            canvas.drawCircle(
                cx + 5f * density * cos(ray).toFloat(), cy + 5f * density * sin(ray).toFloat(), 0.75f * density, dotPaint
            )
        }
    }

    /**
     * The torch: a flat-topped head that narrows into a long handle, with its switch cut out of
     * the handle; light while on, grey while off.
     */
    private fun drawTorch(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val head = w * TORCH_HEAD
        val handle = w * TORCH_HANDLE
        val top = h * TORCH_TOP
        val bottom = h * TORCH_BOTTOM
        val neck = top + (bottom - top) * TORCH_NECK
        val shoulder = top + (neck - top) * 0.38f
        val cx = w / 2f
        val corner = head * 0.14f
        glyph.reset()
        glyph.moveTo(cx - head / 2 + corner, top)
        glyph.lineTo(cx + head / 2 - corner, top)
        glyph.quadTo(cx + head / 2, top, cx + head / 2, top + corner)
        glyph.lineTo(cx + head / 2, shoulder)
        glyph.lineTo(cx + handle / 2, neck)
        val end = handle * 0.36f
        glyph.lineTo(cx + handle / 2, bottom - end)
        glyph.quadTo(cx + handle / 2, bottom, cx + handle / 2 - end, bottom)
        glyph.lineTo(cx - handle / 2 + end, bottom)
        glyph.quadTo(cx - handle / 2, bottom, cx - handle / 2, bottom - end)
        glyph.lineTo(cx - handle / 2, neck)
        glyph.lineTo(cx - head / 2, shoulder)
        glyph.lineTo(cx - head / 2, top + corner)
        glyph.quadTo(cx - head / 2, top, cx - head / 2 + corner, top)
        glyph.close()
        // The switch, cut out of the handle.
        val switchTop = neck + (bottom - neck) * 0.2f
        val switchWidth = handle * 0.3f
        glyph.addRoundRect(
            RectF(cx - switchWidth / 2, switchTop, cx + switchWidth / 2, switchTop + (bottom - neck) * 0.22f),
            switchWidth / 2, switchWidth / 2, Path.Direction.CCW
        )
        glyph.fillType = Path.FillType.EVEN_ODD
        glyph.computeBounds(glyphBounds, true)
        glyphPaint.color = if (enabled) TORCH_ON else TORCH_OFF
        canvas.drawPath(glyph, glyphPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                settle?.cancel()
                gesture = Gesture(event.x, event.y, reach, beam)
            }
            MotionEvent.ACTION_MOVE -> gesture?.let { g ->
                if (!g.moved) g.moved = hypot(event.x - g.x, event.y - g.y) > slop
                if (g.moved) drag(g, event.x, event.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val g = gesture
                gesture = null
                val tap = event.actionMasked == MotionEvent.ACTION_UP
                when {
                    g?.moved == true -> {
                        Settings.Global.putInt(context.contentResolver, SETTING_BEAM, beam.roundToInt())
                        if (stepless && enabled) {
                            // A drag only sends the brightness; it is kept once the finger lifts.
                            if (sent != level) send(level)
                            keep(true, level)
                        }
                        settle = tween(reach, share(level), SETTLE_MS, DecelerateInterpolator()) { reach = it }
                    }
                    tap && onTorch(event.x, event.y) -> {
                        switchTo(!enabled, level)
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    }
                }
                if (tap) performClick()
            }
            else -> return super.onTouchEvent(event)
        }
        return true
    }

    /**
     * Up and down set how far the light reaches (and so its level), sideways the beam's width.
     * Steps tick each; a stepless torch follows the finger and ticks only as it comes on and at
     * either end.
     */
    private fun drag(g: Gesture, x: Float, y: Float) {
        beam = (g.beam + (x - g.x) / width * BEAM_PER_WIDTH).coerceIn(MIN_BEAM, MAX_BEAM)
        reach = (g.reach + (g.y - y) / (height * REACH_PER_HEIGHT)).coerceIn(0f, 1f)
        val wanted = levelAt(reach)
        if (wanted != level || !enabled) {
            val wasOn = enabled
            if (!stepless || !wasOn) {
                switchTo(true, wanted)
            } else {
                level = wanted
                removeCallbacks(catchUp)
                val wait = sentAt + SEND_MS - SystemClock.uptimeMillis()
                if (wait <= 0) send(wanted) else postDelayed(catchUp, wait)
                describe()
            }
            if (!stepless || !wasOn || wanted == 1 || wanted == maximum) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        glowDirty = true
        invalidate()
    }

    /** Sends [wanted] to a lit stepless torch without keeping it. */
    private fun send(wanted: Int) {
        sent = wanted
        sentAt = SystemClock.uptimeMillis()
        HookDiagnostics.attempt(TAG, "torch brightness") { torch.set(true, wanted) }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun onTorch(x: Float, y: Float): Boolean {
        val pad = 14f * density
        return x in glyphBounds.left - pad..glyphBounds.right + pad && y in glyphBounds.top - pad..glyphBounds.bottom + pad
    }

    private fun share(value: Int) = if (maximum > 1) (value - 1f) / (maximum - 1) else 1f

    private fun levelAt(share: Float) = (1 + share * (maximum - 1)).roundToInt().coerceIn(1, maximum)

    private fun describe() {
        contentDescription = when {
            !enabled -> phoneText("Фонарик выключен", "Flashlight off")
            stepless -> phoneText("Фонарик, яркость $level %", "Flashlight, brightness $level%")
            else -> phoneText("Фонарик, яркость $level из $maximum", "Flashlight, brightness $level of $maximum")
        }
    }

    private fun switchTo(on: Boolean, wanted: Int) {
        enabled = on
        level = wanted
        HookDiagnostics.attempt(TAG, "switch torch") {
            torch.set(on, wanted)
            sent = if (on) wanted else 0
            sentAt = SystemClock.uptimeMillis()
            keep(on, wanted)
        }
        refresh()
    }

    /** Keeps the torch's state for the island cards and checks the level it burns at. */
    private fun keep(on: Boolean, wanted: Int) {
        HookDiagnostics.attempt(TAG, "keep torch") {
            Settings.Global.putInt(context.contentResolver, SETTING_ON, if (on) 1 else 0)
            Settings.Global.putInt(context.contentResolver, torch.levelSetting, wanted)
            val burning = if (on && maximum > 1) torch.level(-1) else -1
            val scale = if (stepless) "stepless" else "of $maximum"
            when {
                burning < 0 -> HookDiagnostics.applied(TAG, "torch on=$on")
                burning == wanted -> HookDiagnostics.applied(TAG, if (stepless) "level $scale" else "level $wanted $scale")
                else -> HookDiagnostics.event(TAG, "NOT_APPLIED", "level requested=$wanted actual=$burning $scale")
            }
        }
    }

    companion object {
        private const val TAG = "TorchCard"
        const val SETTING_ON = "zeroxware_torch_on"
        /** Half the beam's angle in degrees; drawn only. */
        const val SETTING_BEAM = "zeroxware_torch_beam"

        /** Card size; on the iPhone it is about seven tenths of the screen wide and 1.42 times as tall. */
        private const val CARD_WIDTH_DP = 232f
        private const val CARD_RATIO = 1.42f
        // Measured on the iPhone's card, as shares of its width or height.
        private const val ORIGIN_Y = 0.615f
        private const val FULL_REACH = 0.43f
        private const val MIN_REACH = 0.1f
        private const val TORCH_TOP = 0.668f
        private const val TORCH_BOTTOM = 0.845f
        private const val TORCH_HEAD = 0.112f
        private const val TORCH_HANDLE = 0.068f
        /** Where the head meets the handle, as a share of the torch's height. */
        private const val TORCH_NECK = 0.27f
        private const val SUN_ANGLE = 15f
        private const val SUN_OFFSET_DP = 4f
        private const val DOT_SPACING_DP = 6.5f
        private const val DOT_RADIUS_DP = 1.05f

        private const val DEFAULT_BEAM = 46
        private const val MIN_BEAM = 24f
        private const val MAX_BEAM = 64f
        /** Degrees of beam per card width dragged sideways. */
        private const val BEAM_PER_WIDTH = 70f
        /** Share of the card's height dragged up for the full strength range. */
        private const val REACH_PER_HEIGHT = 0.45f
        /** Arcs stay faintly visible while the torch is off. */
        private const val OFF_ARCS = 0.3f
        private const val APPEAR_MS = 420L
        private const val SETTLE_MS = 160L
        /** The shortest gap between two brightnesses sent to a stepless torch while dragging, about a frame. */
        private const val SEND_MS = 16L

        private const val ARC = 0xFFE2E0F7.toInt()
        private const val DOTS = 0xB3FFFFFF.toInt()
        private const val TORCH_ON = 0xFFDCDAF6.toInt()
        private const val TORCH_OFF = 0xFF8E8E93.toInt()
    }
}
