package zrx.zeroxware.systemui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import kotlin.math.min
import zrx.zeroxware.core.ModuleAssets

/**
 * The lock screen clock: the anime face, optionally under the date (as AniTime shows it), both
 * scaled together from their top centre. The same view runs inside SystemUI (added and positioned
 * by [LockscreenClockHook]) and in the app's preview, so what the settings show is what the lock
 * screen draws.
 */
@SuppressLint("ViewConstructor")
class LockClockView(context: Context) : FrameLayout(context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val anime = AnimeClockView(context)
    private val date = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_HORIZONTAL
        setShadowLayer(6f, 0f, 1f, Color.argb(70, 0, 0, 0))
        visibility = GONE
    }
    /** The date and the face, scaled as one. */
    private val face = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private var scale = 1f
    private var fittedScale = 1f

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = update()
    }
    private val aodMinute = Runnable { update() }

    init {
        clipChildren = false
        clipToPadding = false
        face.addView(date, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        face.addView(anime, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(face, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP))
    }

    /**
     * Height the girls take on screen at the current scale. The date stands above them and is
     * not part of it: placing and fitting go by the girls, so the date never makes them smaller.
     */
    val faceHeight: Float get() = anime.height * face.scaleY

    /** How far the girls start below the top of this view (the date above them), on screen. */
    val dateHeight: Float get() = if (date.visibility == VISIBLE) anime.top * face.scaleY else 0f

    /** The user's size (1 = as measured) and whether the date shows above the girls. */
    fun configure(scale: Float, showDate: Boolean = false) {
        this.scale = scale
        val visibility = if (showDate) VISIBLE else GONE
        if (date.visibility != visibility) {
            date.visibility = visibility
            update()
        }
        applyScale()
    }

    fun fitHeight(maxHeight: Int) = fitHeight(maxHeight.toFloat(), 1f)

    /**
     * Follow the native digits from the first frame of a resize. The room above the widgets
     * is already in screen pixels, so it limits the zoom without applying it a second time.
     * The user's percentage is relative to that fitted size throughout the transition.
     */
    fun fitHeight(maxHeight: Float, zoom: Float) {
        fittedScale = if (maxHeight > 0f && anime.height > 0) min(zoom, maxHeight / anime.height) else zoom
        applyScale()
    }

    private fun applyScale() {
        val value = scale * fittedScale
        if (face.scaleX == value && face.pivotX == face.width / 2f) return
        face.pivotX = face.width / 2f
        face.pivotY = 0f
        face.scaleX = value
        face.scaleY = value
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        applyScale()
    }

    fun update() {
        val now = Calendar.getInstance()
        val hour = if (DateFormat.is24HourFormat(context)) now.get(Calendar.HOUR_OF_DAY) else (now.get(Calendar.HOUR).takeIf { it != 0 } ?: 12)
        // The keyguard window stays visible in AOD, even though the phone is asleep.
        val interactive = power?.isInteractive != false
        anime.setTime(hour, now.get(Calendar.MINUTE), interactive)
        // TIME_TICK can be deferred during sleep. A View callback does not wake the phone.
        removeCallbacks(aodMinute)
        if (!interactive && isShown && windowVisibility == VISIBLE) {
            postDelayed(aodMinute, 60_000L - now.timeInMillis % 60_000L)
        }
        if (date.visibility == VISIBLE) {
            // "суббота, 29 марта" / "Saturday, 29 March", in the locale's own order.
            val locale = resources.configuration.locales[0]
            val text = DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), now).toString()
            date.text = text.replaceFirstChar { it.titlecase(locale) }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.registerReceiver(tick, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, Context.RECEIVER_EXPORTED)
        update()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) removeCallbacks(aodMinute)
        else if (power?.isInteractive == false) update()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(aodMinute)
        runCatching { context.unregisterReceiver(tick) }
        super.onDetachedFromWindow()
    }
}

/**
 * Aniclock: four pixel-art girls, one per digit of the time, each holding her digit on a card,
 * hours and minutes apart without a colon.
 * The sprites (assets/aniclock: one frame strip per digit plus frames.txt with the GIF timings)
 * idle the way their GIFs do; when a digit changes the old girl ducks out and the new one hops in.
 * AOD holds the first frame and replaces digits in place on the minute.
 */
@SuppressLint("ViewConstructor")
class AnimeClockView(context: Context) : View(context) {
    private class Sprite(val frames: List<BitmapShader>, val durations: IntArray) {
        val total = durations.sum().coerceAtLeast(1)

        /** Frame shown [elapsed] ms into the loop, and ms until the next one. */
        fun at(elapsed: Long): Pair<Int, Long> {
            var t = (elapsed % total).toInt()
            durations.forEachIndexed { i, d ->
                if (t < d) return i to (d - t).toLong()
                t -= d
            }
            return 0 to durations[0].toLong()
        }
    }

    private val paint = Paint(0)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    private val shown = IntArray(4) { -1 }
    private val pending = IntArray(4) { -1 }
    private val since = LongArray(4)
    private val hop = FloatArray(4)
    private val swaps = arrayOfNulls<ValueAnimator>(4)
    private var interactive = false
    private var visible = false
    private val next = Runnable { invalidate() }
    private val bounce = OvershootInterpolator(2.2f)

    fun setTime(hour: Int, minute: Int, interactive: Boolean) {
        val digits = intArrayOf(hour / 10, hour % 10, minute / 10, minute % 10)
        val now = SystemClock.uptimeMillis()
        // On wake, catch up with any missed ticks before starting the idle loops again.
        val animate = interactive && this.interactive && isShown
        this.interactive = interactive
        if (!interactive) removeCallbacks(next)
        for (i in 0..3) {
            if (shown[i] == -1 || !animate) {
                swaps[i]?.cancel()
                swaps[i] = null
                if (shown[i] != digits[i]) since[i] = now
                shown[i] = digits[i]
                pending[i] = -1
                hop[i] = 0f
                continue
            }
            if (digits[i] != shown[i] && pending[i] != digits[i]) {
                pending[i] = digits[i]
                swap(i)
            }
        }
        invalidate()
    }

    /** First half: the girl ducks below her spot; second half: the next one hops up with a bounce. */
    private fun swap(index: Int) {
        swaps[index]?.cancel()
        swaps[index] = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 640
            startDelay = index * 90L
            addUpdateListener {
                val t = it.animatedFraction
                if (t >= 0.5f && pending[index] >= 0) {
                    shown[index] = pending[index]
                    pending[index] = -1
                    since[index] = SystemClock.uptimeMillis()
                }
                hop[index] = if (t < 0.5f) t * 2f else 1f - bounce.getInterpolation((t - 0.5f) * 2f)
                invalidate()
            }
            start()
        }
    }

    /** Side of one sprite pixel on the screen for a clock [width] wide. */
    private fun unit(width: Int): Float {
        val maxUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.45f, resources.displayMetrics)
        return min(width * 0.9f / COLUMNS, maxUnit)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, (unit(width) * (SPRITE_H + 6)).toInt())
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        visible = visibility == VISIBLE
        if (visible) invalidate() else removeCallbacks(next)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(next)
        interactive = false
        for (swap in swaps) swap?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (shown[0] < 0) return
        val sprites = sprites(context) ?: return
        val unit = unit(width)
        val left = (width - unit * COLUMNS) / 2f
        val top = unit * 2
        val now = SystemClock.uptimeMillis()
        var wait = Long.MAX_VALUE
        for (i in 0..3) {
            val sprite = sprites.getOrNull(shown[i]) ?: continue
            val frame = if (interactive) {
                val (index, remaining) = sprite.at(now - since[i])
                wait = minOf(wait, remaining)
                index
            } else 0
            val x = left + (i * (SPRITE_W + GAP) + if (i >= 2) PAIR_GAP else 0f) * unit
            val drop = hop[i] * unit * SPRITE_H * 0.35f
            canvas.drawOval(x + unit * 6, top + unit * (SPRITE_H - 4), x + unit * (SPRITE_W - 6), top + unit * (SPRITE_H + 3), shadow)
            paint.shader = sprite.frames[frame]
            paint.alpha = (255 * (1f - hop[i] * 0.8f)).toInt().coerceIn(0, 255)
            val saved = canvas.save()
            canvas.translate(x, top + drop)
            canvas.scale(unit, unit)
            canvas.drawRect(0f, 0f, SPRITE_W.toFloat(), SPRITE_H.toFloat(), paint)
            canvas.restoreToCount(saved)
        }
        paint.alpha = 255
        removeCallbacks(next)
        if (visible && wait != Long.MAX_VALUE) postDelayed(next, wait.coerceAtLeast(16L))
    }

    private companion object {
        const val SPRITE_W = 45
        const val SPRITE_H = 100
        const val GAP = 3f
        /** Extra space between the hours and the minutes, where a colon would be. */
        const val PAIR_GAP = 8f
        const val DEFAULT_FRAME_MS = 100
        const val COLUMNS = SPRITE_W * 4 + GAP * 3 + PAIR_GAP

        @Volatile var cache: List<Sprite>? = null

        /** The ten sprites, decoded once per process from the module APK. */
        fun sprites(context: Context): List<Sprite>? = cache ?: synchronized(this) {
            cache ?: decode(context)?.also { cache = it }
        }

        /** frames.txt has a line per digit: `digit:WIDTHxHEIGHT:ms,ms,…`, the size being one frame's. */
        private fun decode(context: Context): List<Sprite>? {
            val files = ModuleAssets.read(context, (0..9).map { "aniclock/$it.png" } + "aniclock/frames.txt")
            val table = files["aniclock/frames.txt"]?.toString(Charsets.UTF_8) ?: return null
            val sprites = table.lines().filter { it.isNotBlank() }.map { line ->
                val (digit, size, timings) = line.split(':')
                val bytes = files["aniclock/$digit.png"] ?: return null
                val strip = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                val width = size.substringBefore('x').toInt()
                val frames = List(strip.width / width) {
                    val frame = Bitmap.createBitmap(strip, it * width, 0, width, strip.height)
                    // Keep the pixel art sharp at every scale and tilt, even when drawBitmap filters it.
                    BitmapShader(frame, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        filterMode = BitmapShader.FILTER_MODE_NEAREST
                    }
                }
                val durations = timings.split(',').map { it.trim().toInt() }
                Sprite(frames, IntArray(frames.size) { i -> durations.getOrNull(i)?.takeIf { it > 0 } ?: DEFAULT_FRAME_MS })
            }
            return sprites.takeIf { it.size == 10 }
        }
    }
}
