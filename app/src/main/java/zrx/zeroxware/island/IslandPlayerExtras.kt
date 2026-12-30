package zrx.zeroxware.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache

object IslandPlayerExtras {

    const val SETTING_WAVE = "zeroxware_island_pixel_wave"
    const val SETTING_TEXT_ANIM = "zeroxware_island_text_anim"
    const val SETTING_TOUCH_GLOW = "zeroxware_island_touch_glow"
    const val SETTING_YM_LIKE = "zeroxware_island_ym_like"

    private const val TAG_TEXT = 0x5A525803
    private const val TAG_COVER = 0x5A525804
    private const val TAG_GLOW = 0x5A525805

    private val glowDrawables = WeakHashMap<ViewGroup, TouchGlowDrawable>()
    private val lastTexts = WeakHashMap<TextView, String>()
    private val lastCoverHash = WeakHashMap<ImageView, Long>()
    private val lastCoverFlipMs = WeakHashMap<ImageView, Long>()

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        // Все фичи подключаются напрямую из IslandPlayerHook.refresh(view)
    }

    private fun containsSeekBar(v: View): Boolean {
        if (v is ProgressBar || v.javaClass.name.contains("Seekbar", ignoreCase = true) || v.javaClass.name.contains("ProgressBar", ignoreCase = true)) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (containsSeekBar(v.getChildAt(i))) return true
            }
        }
        return false
    }

    private val waveBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val waveFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val waveThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wavePath = Path()
    private val waveThumbRect = RectF()
    private const val TAG_WAVE_FRAC = 0x5A525820
    private const val TAG_WAVE_MORPH = 0x5A525821
    private const val TAG_WAVE_MS = 0x5A525822
    private const val TAG_WAVE_PHASE = 0x5A525823
    private const val TAG_WAVE_WIRED = 0x5A525824

    fun onSeekBarDraw(v: View, canvas: Canvas): Boolean {
        if (!SettingCache.on(SETTING_WAVE)) return false
        val w = v.width
        val h = v.height
        if (w < 40 || h < 6 || w < h * 2.2f) return false

        if (v.getTag(TAG_WAVE_WIRED) != true) {
            v.setTag(TAG_WAVE_WIRED, true)
            v.post {
                val card = findCardRoot(v) ?: return@post
                wireCardTree(card, card.width, card.height)
                ensureTouchGlow(card)
            }
            HookDiagnostics.applied("IslandPlayerExtras", "Pixel wave active on ${v.javaClass.simpleName}")
        }

        val d = v.resources.displayMetrics.density
        val startX = v.paddingLeft + 6f * d
        val endX = w - v.paddingRight - 6f * d
        if (endX <= startX + 12f * d) return false

        val isDragging = v.isPressed
        val mc = activeController(v.context)
        val ps = mc?.playbackState
        val playing = ps?.state == PlaybackState.STATE_PLAYING
        val durMs = mc?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        var targetFrac = if (!isDragging && ps != null && durMs > 0L) {
            val basePos = ps.position
            val speed = if (playing) (if (ps.playbackSpeed > 0f) ps.playbackSpeed else 1f) else 0f
            val elapsed = if (ps.lastPositionUpdateTime > 0L) {
                (SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime).coerceAtLeast(0L)
            } else 0L
            ((basePos + elapsed * speed) / durMs.toFloat()).coerceIn(0f, 1f)
        } else -1f

        if (targetFrac < 0f) {
            targetFrac = if (v is ProgressBar) {
                if (v.max > 0) v.progress.toFloat() / v.max.toFloat() else 0f
            } else {
                val max = runCatching { (v.javaClass.getMethod("getMax").invoke(v) as? Number)?.toFloat() }.getOrNull() ?: 0f
                val prog = runCatching { (v.javaClass.getMethod("getProgress").invoke(v) as? Number)?.toFloat() }.getOrNull() ?: 0f
                if (max > 0f) prog / max else 0f
            }
        }
        targetFrac = targetFrac.coerceIn(0f, 1f)

        val prevFrac = v.getTag(TAG_WAVE_FRAC) as? Float
        val frac = if (prevFrac != null && !isDragging && abs(targetFrac - prevFrac) < 0.18f) {
            prevFrac + (targetFrac - prevFrac) * 0.24f
        } else targetFrac
        v.setTag(TAG_WAVE_FRAC, frac)

        val nowMs = SystemClock.uptimeMillis()
        val lastMs = v.getTag(TAG_WAVE_MS) as? Long
        val dt = if (lastMs != null) ((nowMs - lastMs).coerceIn(4L, 60L) / 1000f) else 0.016f
        v.setTag(TAG_WAVE_MS, nowMs)

        val prevMorph = (v.getTag(TAG_WAVE_MORPH) as? Float) ?: (if (playing) 1f else 0f)
        val targetMorph = if (playing && !isDragging) 1f else 0f
        var morph = prevMorph + (targetMorph - prevMorph) * (dt * 8.5f).coerceIn(0f, 1f)
        if (abs(morph - targetMorph) < 0.004f) morph = targetMorph
        v.setTag(TAG_WAVE_MORPH, morph)

        var phase = (v.getTag(TAG_WAVE_PHASE) as? Float) ?: 0f
        if (morph > 0.005f) {
            phase = (phase + dt * 5.0f * morph) % (2f * PI.toFloat())
            v.setTag(TAG_WAVE_PHASE, phase)
        }

        val cy = h / 2f
        val splitX = startX + (endX - startX) * frac
        val pillW = 3.6f * d
        val pillH = minOf(14.5f * d, maxOf(8f * d, h - 2f * d))
        val dotD = 7.2f * d
        val thumbW = dotD + (pillW - dotD) * morph
        val thumbH = dotD + (pillH - dotD) * morph
        val gap = (4.2f + 1.3f * morph) * d

        waveBgPaint.strokeWidth = 3.0f * d
        waveBgPaint.color = 0x4DFFFFFF
        val rightStart = splitX + gap
        if (rightStart < endX) {
            canvas.drawLine(rightStart, cy, endX, cy, waveBgPaint)
        }

        val waveEnd = splitX - gap
        waveFgPaint.strokeWidth = 3.2f * d
        waveFgPaint.color = Color.WHITE
        if (waveEnd > startX + 1.5f * d) {
            wavePath.reset()
            val amp = minOf(3.2f * d, maxOf(1.6f * d, h * 0.24f)) * morph
            if (amp > 0.2f) {
                val freq = (2f * PI.toFloat()) / (20f * d)
                val step = maxOf(2.5f, 2.0f * d)
                var x = startX
                var first = true
                while (x <= waveEnd) {
                    val edge = minOf(1f, (x - startX) / (8f * d), (waveEnd - x) / (8f * d)).coerceAtLeast(0f)
                    val y = cy + sin((x - startX) * freq - phase) * amp * edge
                    if (first) {
                        wavePath.moveTo(x, y)
                        first = false
                    } else {
                        wavePath.lineTo(x, y)
                    }
                    x += step
                }
                wavePath.lineTo(waveEnd, cy)
            } else {
                wavePath.moveTo(startX, cy)
                wavePath.lineTo(waveEnd, cy)
            }
            canvas.drawPath(wavePath, waveFgPaint)
        }

        waveThumbPaint.color = Color.WHITE
        waveThumbRect.set(
            splitX - thumbW * 0.5f,
            cy - thumbH * 0.5f,
            splitX + thumbW * 0.5f,
            cy + thumbH * 0.5f
        )
        val cornerR = minOf(thumbW, thumbH) * 0.5f
        canvas.drawRoundRect(waveThumbRect, cornerR, cornerR, waveThumbPaint)

        if (playing || morph > 0.005f || abs(targetFrac - frac) > 0.001f) {
            v.postInvalidateOnAnimation()
        }
        return true
    }

    fun findCardRoot(anchor: View): ViewGroup? {
        val dm = anchor.resources.displayMetrics
        val maxH = (420f * dm.density).toInt()
        var best: ViewGroup? = null
        var cur: Any? = anchor.parent
        var depth = 0
        while (cur is ViewGroup && depth < 10) {
            val cls = cur.javaClass.name
            if (cls.contains("DecorView") || cls.contains("PhoneWindow") || cls.contains("DynamicCapsuleContainer")) break
            if (cur.height > maxH) break
            if (cls.contains("CapsuleContentView")) {
                best = cur
                break
            }
            if (containsSeekBar(cur)) {
                best = cur
            }
            cur = cur.parent
            depth++
        }
        return best
    }

    fun attachFromSeekBar(sb: SeekBar) {
        attachPixelWave(sb)
        val card = findCardRoot(sb) ?: return
        wireCardTree(card, card.width, card.height)
        ensureTouchGlow(card)
        IslandGlass.attachCard(card)
    }

    fun attachFromPanel(panel: View) {
        panel.post {
            val card = findCardRoot(panel) ?: return@post
            wireCardTree(card, card.width, card.height)
            ensureTouchGlow(card)
            IslandGlass.attachCard(card)
        }
    }

    fun onPanelTouch(panel: View, ev: MotionEvent) {
        if (!SettingCache.on(SETTING_TOUCH_GLOW)) return
        val card = findCardRoot(panel) ?: return
        val glow = ensureTouchGlow(card)
        val pLoc = IntArray(2)
        val cLoc = IntArray(2)
        panel.getLocationOnScreen(pLoc)
        card.getLocationOnScreen(cLoc)
        val tx = ev.x + (pLoc[0] - cLoc[0])
        val ty = ev.y + (pLoc[1] - cLoc[1])
        glow.onTouch(tx, ty, ev.actionMasked)
    }

    private fun ensureTouchGlow(card: ViewGroup): TouchGlowDrawable {
        glowDrawables[card]?.let { return it }
        val g = TouchGlowDrawable(card)
        glowDrawables[card] = g
        runCatching { card.overlay.add(g) }
        return g
    }

    private fun wireCardTree(v: View, cardW: Int, cardH: Int) {
        when (v) {
            is SeekBar -> attachPixelWave(v)
            is TextView -> attachSmoothText(v)
            is ImageView -> attachCoverFlip(v, cardW, cardH)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                v.getChildAt(i)?.let { wireCardTree(it, cardW, cardH) }
            }
        }
    }

    private fun attachPixelWave(sb: SeekBar) {
        val cur = sb.progressDrawable
        if (cur is PixelWaveDrawable) return
        val wave = PixelWaveDrawable(sb, cur)
        sb.progressDrawable = wave
        runCatching { sb.thumb = ColorDrawable(Color.TRANSPARENT) }
        sb.invalidate()
        HookDiagnostics.applied("IslandPlayerExtras", "PixelWaveDrawable attached to ${sb.javaClass.simpleName}")
    }

    private fun attachSmoothText(tv: TextView) {
        if (tv.getTag(TAG_TEXT) == true) return
        tv.setTag(TAG_TEXT, true)
        lastTexts[tv] = tv.text?.toString()?.trim().orEmpty()
        tv.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!SettingCache.on(SETTING_TEXT_ANIM)) return
                if (s is Spannable && s.getSpans(0, s.length, Any::class.java).any { it.javaClass.name.contains("Color") || it.javaClass.name.contains("Shader") }) {
                    return
                }
                val nextStr = s?.toString()?.trim().orEmpty()
                if (nextStr.isEmpty() || looksLikeTime(nextStr)) return
                val prev = lastTexts[tv]
                lastTexts[tv] = nextStr
                if (prev == null || prev == nextStr) return
                val dy = 10f * tv.resources.displayMetrics.density
                tv.animate().cancel()
                tv.alpha = 0f
                tv.translationY = dy
                tv.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
        })
    }

    private fun attachCoverFlip(iv: ImageView, cardW: Int, cardH: Int) {
        val d = iv.resources.displayMetrics.density
        val w = if (iv.width > 0) iv.width else iv.layoutParams?.width ?: 0
        val h = if (iv.height > 0) iv.height else iv.layoutParams?.height ?: 0
        if (w < (38f * d).toInt() || h < (38f * d).toInt()) return
        if (w >= (cardW * 0.55f).toInt() && cardW > 0) return // не фоновая картинка
        if (abs(w - h) > w * 0.35f) return
        if (iv.getTag(TAG_COVER) == true) return
        iv.setTag(TAG_COVER, true)

        iv.drawable?.let { lastCoverHash[iv] = computeDrawableHash(it) }
        iv.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!SettingCache.on(IslandCoverFlip.SETTING)) return true
                val dr = iv.drawable ?: return true
                val hash = computeDrawableHash(dr)
                if (hash == 0L) return true
                val prev = lastCoverHash[iv]
                lastCoverHash[iv] = hash
                if (prev != null && prev != hash) {
                    val now = SystemClock.uptimeMillis()
                    val lastMs = lastCoverFlipMs[iv] ?: 0L
                    if (now - lastMs >= 650L) {
                        lastCoverFlipMs[iv] = now
                        runCoverFlip(iv)
                    }
                }
                return true
            }
        })
    }

    private fun computeDrawableHash(dr: Drawable): Long {
        return try {
            val bmp = if (dr is BitmapDrawable && dr.bitmap != null && !dr.bitmap.isRecycled) {
                dr.bitmap
            } else {
                val b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                dr.setBounds(0, 0, 16, 16)
                dr.draw(c)
                b
            }
            val bw = bmp.width
            val bh = bmp.height
            if (bw <= 0 || bh <= 0) return 0L
            var hash = 1125899906842597L
            for (y in 0 until 5) {
                val py = ((y + 0.5f) / 5f * bh).toInt().coerceIn(0, bh - 1)
                for (x in 0 until 5) {
                    val px = ((x + 0.5f) / 5f * bw).toInt().coerceIn(0, bw - 1)
                    hash = hash * 31L + bmp.getPixel(px, py).toLong()
                }
            }
            hash
        } catch (_: Throwable) { 0L }
    }

    private fun runCoverFlip(iv: ImageView) {
        val style = (SettingCache.string(IslandCoverFlip.SETTING_STYLE) ?: "0").toIntOrNull() ?: 0
        val dur = SettingCache.int(IslandCoverFlip.SETTING_DUR, 420).coerceIn(220, 800).toLong()
        iv.animate().cancel()
        iv.cameraDistance = 8000f * iv.resources.displayMetrics.density
        when (style) {
            1 -> {
                iv.rotationX = -85f
                iv.alpha = 0.6f
                iv.animate().rotationX(0f).alpha(1f).setDuration(dur).setInterpolator(DecelerateInterpolator(1.8f)).start()
            }
            2 -> {
                iv.rotation = -180f
                iv.scaleX = 0.82f
                iv.scaleY = 0.82f
                iv.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration(dur).setInterpolator(DecelerateInterpolator(1.8f)).start()
            }
            else -> {
                iv.rotationY = -90f
                iv.alpha = 0.65f
                iv.animate().rotationY(0f).alpha(1f).setDuration(dur).setInterpolator(DecelerateInterpolator(1.8f)).start()
            }
        }
    }

    private fun looksLikeTime(s: String): Boolean {
        if (s.length > 8 || !s.contains(':')) return false
        for (ch in s) {
            if (ch != ':' && ch != '-' && ch != ' ' && !ch.isDigit()) return false
        }
        return true
    }

    internal fun activeController(context: Context, pkgFilter: String? = null): MediaController? {
        val app = HookDiagnostics.currentApplication() ?: context
        val mgr = app.getSystemService(MediaSessionManager::class.java) ?: return null
        val list = runCatching { mgr.getActiveSessions(null) }.getOrNull() ?: return null
        if (pkgFilter != null) {
            list.firstOrNull { it.packageName.contains(pkgFilter, ignoreCase = true) }?.let { return it }
        }
        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
    }

    private fun findLikeAction(ps: PlaybackState?): PlaybackState.CustomAction? {
        val actions = ps?.customActions ?: return null
        val pos = arrayOf("нравится", "like", "heart", "favorite", "fav", "love", "thumb_up")
        val neg = arrayOf("не нравится", "dislike", "thumb_down")
        for (a in actions) {
            val combined = "${a.action} ${a.name}".lowercase(Locale.ROOT)
            if (neg.any { it in combined }) continue
            if (pos.any { it in combined }) return a
        }
        return null
    }

    fun isYandexLiked(context: Context): Boolean {
        val mc = activeController(context, "yandex") ?: return false
        val likeAct = findLikeAction(mc.playbackState)
        if (likeAct != null) {
            val nm = "${likeAct.name} ${likeAct.action}".lowercase(Locale.ROOT)
            if ("не выбрано" in nm || "not selected" in nm || "add" in nm) return false
            if ("выбрано" in nm || "selected" in nm || "unlike" in nm || "remove" in nm || "filled" in nm || "active" in nm) return true
        }
        val r = mc.metadata?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
        if (r != null && r.isRated) return r.hasHeart() || r.isThumbUp()
        return false
    }

    fun toggleYandexLike(context: Context): Boolean {
        val mc = activeController(context, "yandex") ?: return false
        val cur = isYandexLiked(context)
        val act = findLikeAction(mc.playbackState)
        if (act != null) {
            mc.transportControls.sendCustomAction(act, act.extras)
        } else {
            mc.transportControls.setRating(Rating.newHeartRating(!cur))
        }
        return !cur
    }

    private class PixelWaveDrawable(
        private val sb: SeekBar,
        private val orig: Drawable?
    ) : Drawable() {
        private var phase = 0f
        private var ampFrac = 0f
        private var lastMs = 0L
        private var displayFrac = -1f
        private val path = Path()
        private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            if (!SettingCache.on(SETTING_WAVE)) {
                orig?.let {
                    it.bounds = bounds
                    it.level = level
                    it.draw(canvas)
                }
                return
            }
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w < 24f) return

            val d = sb.resources.displayMetrics.density
            val padL = b.left + 4f * d
            val padR = b.right - 4f * d
            val trackW = (padR - padL).coerceAtLeast(16f)
            val cy = b.exactCenterY()

            val now = SystemClock.uptimeMillis()
            val dt = if (lastMs == 0L) 0.016f else ((now - lastMs).coerceIn(1L, 64L) / 1000f)
            lastMs = now

            val mc = activeController(sb.context)
            val ps = mc?.playbackState
            val playing = ps?.state == PlaybackState.STATE_PLAYING
            val durMs = mc?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val targetFrac = if (ps != null && durMs > 0L && !sb.isPressed) {
                val basePos = ps.position
                val speed = if (playing) (if (ps.playbackSpeed > 0f) ps.playbackSpeed else 1f) else 0f
                val elapsed = if (ps.lastPositionUpdateTime > 0L) {
                    (SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime).coerceAtLeast(0L)
                } else 0L
                ((basePos + elapsed * speed) / durMs.toFloat()).coerceIn(0f, 1f)
            } else {
                if (sb.max > 0) (sb.progress.toFloat() / sb.max.toFloat()).coerceIn(0f, 1f) else 0f
            }

            displayFrac = if (displayFrac < 0f || sb.isPressed) {
                targetFrac
            } else {
                val diff = targetFrac - displayFrac
                if (abs(diff) > 0.08f) targetFrac else displayFrac + diff * (dt * 12f).coerceIn(0f, 1f)
            }

            val targetAmp = if (playing && !sb.isPressed) 1f else 0f
            ampFrac += (targetAmp - ampFrac) * (dt * 8f).coerceIn(0f, 1f)
            if (playing) {
                phase = (phase + dt * 5.2f) % (2f * PI.toFloat())
            }

            val strokeW = 3.2f * d
            val maxAmp = 3.2f * d * ampFrac
            val waveLen = 22f * d
            val splitX = padL + trackW * displayFrac

            bgPaint.color = 0x55FFFFFF
            bgPaint.strokeWidth = strokeW * 0.85f
            if (splitX < padR - 2f) {
                canvas.drawLine(splitX, cy, padR, cy, bgPaint)
            }

            fgPaint.color = Color.WHITE
            fgPaint.strokeWidth = strokeW
            if (splitX > padL + 2f) {
                path.reset()
                val step = (2.5f * d).coerceAtLeast(3f)
                var x = padL
                var first = true
                while (x <= splitX) {
                    val edgeFade = minOf(1f, (x - padL) / (10f * d), (splitX - x) / (10f * d)).coerceAtLeast(0f)
                    val y = cy + sin((x - padL) / waveLen * 2f * PI.toFloat() - phase) * maxAmp * edgeFade
                    if (first) {
                        path.moveTo(x, y)
                        first = false
                    } else {
                        path.lineTo(x, y)
                    }
                    x += step
                }
                path.lineTo(splitX, cy)
                canvas.drawPath(path, fgPaint)
            }

            thumbPaint.color = Color.WHITE
            val pillW = if (sb.isPressed) 5.5f * d else 4f * d
            val pillH = if (sb.isPressed) 15f * d else 12f * d
            canvas.drawRoundRect(
                splitX - pillW * 0.5f,
                cy - pillH * 0.5f,
                splitX + pillW * 0.5f,
                cy + pillH * 0.5f,
                pillW * 0.5f,
                pillW * 0.5f,
                thumbPaint
            )

            if (playing || ampFrac > 0.01f) {
                sb.postInvalidateOnAnimation()
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class TouchGlowDrawable(private val host: View) : Drawable() {
        private var x = 0f
        private var y = 0f
        private var alphaF = 0f
        private var pressed = false
        private var lastMs = 0L
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun onTouch(tx: Float, ty: Float, action: Int) {
            when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    x = tx
                    y = ty
                    pressed = true
                    alphaF = 1f
                    lastMs = SystemClock.uptimeMillis()
                    setBounds(0, 0, host.width, host.height)
                    host.postInvalidateOnAnimation()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressed = false
                    lastMs = SystemClock.uptimeMillis()
                    host.postInvalidateOnAnimation()
                }
            }
        }

        override fun draw(canvas: Canvas) {
            if (alphaF <= 0.01f) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastMs).coerceIn(1L, 64L) / 1000f)
            lastMs = now
            if (!pressed) {
                alphaF = (alphaF - dt * 3.4f).coerceAtLeast(0f)
            }
            val w = host.width.toFloat()
            val h = host.height.toFloat()
            val radius = maxOf(w, h) * (0.42f + (1f - alphaF) * 0.18f)
            val aInt = (alphaF * 82f).toInt().coerceIn(0, 255)
            paint.shader = RadialGradient(
                x, y, radius.coerceAtLeast(16f),
                intArrayOf(Color.argb(aInt, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            if (alphaF > 0.01f) {
                host.postInvalidateOnAnimation()
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
