package zrx.zeroxware.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.Spannable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.AbsSeekBar
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.sin
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache

object IslandPlayerExtras {

    const val SETTING_WAVE = "zeroxware_island_pixel_wave"
    const val SETTING_TEXT_ANIM = "zeroxware_island_text_anim"
    const val SETTING_TOUCH_GLOW = "zeroxware_island_touch_glow"
    const val SETTING_YM_LIKE = "zeroxware_island_ym_like"

    private val PANEL_CLASSES = listOf(
        "com.vivo.musicwidgetmix.view.MusicControlPanelView",
        "com.vivo.musicmixcard.view.MusicControlPanelView"
    )
    private var installed = false

    private class WaveState {
        var phase = 0f
        var ampFrac = 0f
        var lastMs = 0L
        var displayFrac = -1f
        val path = Path()
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }

    private class GlowState {
        var x = 0f
        var y = 0f
        var alpha = 0f
        var pressed = false
        var lastMs = 0L
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    }

    private val waveStates = WeakHashMap<View, WaveState>()
    private val glowStates = WeakHashMap<View, GlowState>()
    private val lastTexts = WeakHashMap<TextView, String>()
    private val wiredHearts = WeakHashMap<View, Long>()

    fun install(loader: ClassLoader?) {
        if (installed) return
        installed = true

        // 1. Хукаем саму MusicControlPanelView — Touch Glow + Лайк Яндекс Музыки
        for (clsName in PANEL_CLASSES) {
            ClassWatcher.watch(clsName, loader) { cls ->
                HookBridge.hookAllMethods(cls, "dispatchTouchEvent", object : DiagnosticHook() {
                    override fun beforeSafe(param: MethodHookParam) {
                        if (!SettingCache.on(SETTING_TOUCH_GLOW)) return
                        val v = param.thisObject as? View ?: return
                        val ev = param.args.firstOrNull() as? MotionEvent ?: return
                        val st = glowStates.getOrPut(v) { GlowState() }
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                                st.x = ev.x
                                st.y = ev.y
                                st.pressed = true
                                st.alpha = 1f
                                st.lastMs = SystemClock.uptimeMillis()
                                v.postInvalidateOnAnimation()
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                st.pressed = false
                                st.lastMs = SystemClock.uptimeMillis()
                                v.postInvalidateOnAnimation()
                            }
                        }
                    }
                })

                HookBridge.hookAllMethods(cls, "dispatchDraw", object : DiagnosticHook() {
                    override fun afterSafe(param: MethodHookParam) {
                        val v = param.thisObject as? View ?: return
                        if (SettingCache.on(SETTING_YM_LIKE)) {
                            maybeWireYandexHeart(v)
                        }
                        if (SettingCache.on(SETTING_TOUCH_GLOW)) {
                            val canvas = param.args.firstOrNull() as? Canvas ?: return
                            drawTouchGlow(v, canvas)
                        }
                    }
                })
            }
        }

        // 2. Волна Pixel + плавный 60 FPS SeekBar
        HookBridge.hookAllMethods(AbsSeekBar::class.java, "onDraw", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_WAVE)) return
                val sb = param.thisObject as? SeekBar ?: return
                val canvas = param.args.firstOrNull() as? Canvas ?: return
                if (!isInsideMusicPanel(sb)) return
                if (drawPixelWave(sb, canvas)) {
                    param.result = null
                }
            }
        })

        // 3. Плавный переход текста при смене трека
        HookBridge.hookAllMethods(TextView::class.java, "setText", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_TEXT_ANIM)) return
                val tv = param.thisObject as? TextView ?: return
                val cs = param.args.firstOrNull() as? CharSequence ?: return
                if (cs is Spannable) return // не трогаем караоке
                if (!isInsideMusicPanel(tv)) return

                val nextStr = cs.toString().trim()
                if (nextStr.isEmpty() || looksLikeTime(nextStr)) return
                val prevStr = lastTexts[tv]
                lastTexts[tv] = nextStr
                if (prevStr == null || prevStr == nextStr) return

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

    private fun isInsideMusicPanel(v: View): Boolean {
        var p = v.parent
        var depth = 0
        while (p != null && depth < 14) {
            val n = p.javaClass.name
            if (n.contains("MusicControlPanelView") || n.contains("DynamicCapsuleContainer") || n.contains("CapsuleContentView")) {
                return true
            }
            p = p.parent
            depth++
        }
        return false
    }

    private fun looksLikeTime(s: String): Boolean {
        if (s.length > 8 || !s.contains(':')) return false
        for (ch in s) {
            if (ch != ':' && ch != '-' && ch != ' ' && !ch.isDigit()) return false
        }
        return true
    }

    private fun activeController(context: Context): MediaController? {
        val app = HookDiagnostics.currentApplication() ?: context
        val mgr = app.getSystemService(MediaSessionManager::class.java) ?: return null
        val list = runCatching { mgr.getActiveSessions(null) }.getOrNull() ?: return null
        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
    }

    private fun findLikeAction(ps: PlaybackState?): PlaybackState.CustomAction? {
        val actions = ps?.customActions ?: return null
        val pos = arrayOf("нравится", "like", "heart", "favorite", "fav", "love", "thumb_up")
        val neg = arrayOf("не нравится", "dislike", "thumb_down", "unlike_no")
        for (a in actions) {
            val combined = "${a.action} ${a.name}".lowercase(Locale.ROOT)
            if (neg.any { it in combined }) continue
            if (pos.any { it in combined }) return a
        }
        return null
    }

    private fun isControllerLiked(mc: MediaController): Boolean {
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

    private fun findFavoriteView(panel: View): View? {
        // 1. Поле mFavoriteItemView (WidgetPanel)
        try {
            var c: Class<*>? = panel.javaClass
            while (c != null && c != Any::class.java) {
                val f = c.declaredFields.firstOrNull { it.name == "mFavoriteItemView" }
                if (f != null) {
                    f.isAccessible = true
                    (f.get(panel) as? View)?.let { return it }
                    break
                }
                c = c.superclass
            }
        } catch (_: Throwable) {}

        // 2. По id menu_favorite (MixCardPanel / WidgetPanel)
        for (pkg in arrayOf("com.vivo.musicwidgetmix", "com.vivo.musicmixcard")) {
            val id = panel.resources.getIdentifier("menu_favorite", "id", pkg)
            if (id != 0) panel.findViewById<View>(id)?.let { return it }
        }
        return null
    }

    private fun maybeWireYandexHeart(panel: View) {
        val now = SystemClock.uptimeMillis()
        val last = wiredHearts[panel] ?: 0L
        if (now - last < 500L) return
        wiredHearts[panel] = now

        val mc = activeController(panel.context) ?: return
        if (mc.packageName == "com.spotify.music") return // Spotify обрабатывает сам OriginRE

        val likeAct = findLikeAction(mc.playbackState)
        val isYm = mc.packageName.contains("yandex", ignoreCase = true)
        if (likeAct == null && !isYm) return

        val favView = findFavoriteView(panel) ?: return
        val liked = isControllerLiked(mc)

        // Будим серое неактивное сердечко
        favView.alpha = 1f
        favView.isEnabled = true
        favView.isClickable = true
        runCatching {
            panel.javaClass.getMethod("setFavorite", Boolean::class.javaPrimitiveType).invoke(panel, liked)
        }
        tintHeartIcon(favView, liked)

        if (favView.getTag(0x5A525801) != true) {
            favView.setTag(0x5A525801, true)
            favView.setOnClickListener {
                val curMc = activeController(panel.context) ?: return@setOnClickListener
                val curLiked = isControllerLiked(curMc)
                val act = findLikeAction(curMc.playbackState)
                if (act != null) {
                    curMc.transportControls.sendCustomAction(act, act.extras)
                } else {
                    curMc.transportControls.setRating(Rating.newHeartRating(!curLiked))
                }
                val next = !curLiked
                runCatching {
                    panel.javaClass.getMethod("setFavorite", Boolean::class.javaPrimitiveType).invoke(panel, next)
                }
                tintHeartIcon(favView, next)
                favView.animate().scaleX(1.22f).scaleY(1.22f).setDuration(110L).withEndAction {
                    favView.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                }.start()
            }
        }
    }

    private fun tintHeartIcon(v: View, liked: Boolean) {
        if (v is ImageView) {
            if (liked) v.setColorFilter(Color.parseColor("#FF4D6D")) else v.clearColorFilter()
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) tintHeartIcon(v.getChildAt(i), liked)
        }
    }

    private fun drawPixelWave(sb: SeekBar, canvas: Canvas): Boolean {
        val w = sb.width.toFloat()
        val h = sb.height.toFloat()
        if (w < 40f || h < 8f) return false

        val d = sb.resources.displayMetrics.density
        val padL = sb.paddingLeft.toFloat().coerceAtLeast(6f * d)
        val padR = sb.paddingRight.toFloat().coerceAtLeast(6f * d)
        val trackW = w - padL - padR
        if (trackW < 24f) return false
        val cy = h * 0.5f

        val st = waveStates.getOrPut(sb) { WaveState() }
        val now = SystemClock.uptimeMillis()
        val dt = if (st.lastMs == 0L) 0.016f else ((now - st.lastMs).coerceIn(1L, 64L) / 1000f)
        st.lastMs = now

        // Интерполируем реальную позицию трека на 60 FPS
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

        st.displayFrac = if (st.displayFrac < 0f || sb.isPressed) {
            targetFrac
        } else {
            val diff = targetFrac - st.displayFrac
            if (kotlin.math.abs(diff) > 0.08f) targetFrac else st.displayFrac + diff * (dt * 12f).coerceIn(0f, 1f)
        }

        val targetAmp = if (playing && !sb.isPressed) 1f else 0f
        st.ampFrac += (targetAmp - st.ampFrac) * (dt * 8f).coerceIn(0f, 1f)
        if (playing) {
            st.phase = (st.phase + dt * 5.2f) % (2f * PI.toFloat())
        }

        val strokeW = 3.2f * d
        val maxAmp = 3.0f * d * st.ampFrac
        val waveLen = 22f * d
        val splitX = padL + trackW * st.displayFrac

        // Непройденная часть (прямая полупрозрачная линия)
        st.bgPaint.color = 0x55FFFFFF
        st.bgPaint.strokeWidth = strokeW * 0.85f
        if (splitX < padL + trackW - 2f) {
            canvas.drawLine(splitX, cy, padL + trackW, cy, st.bgPaint)
        }

        // Пройденная часть (волна Pixel)
        st.fgPaint.color = Color.WHITE
        st.fgPaint.strokeWidth = strokeW
        if (splitX > padL + 2f) {
            st.path.reset()
            val step = (2.5f * d).coerceAtLeast(3f)
            var x = padL
            var first = true
            while (x <= splitX) {
                val edgeFade = minOf(1f, (x - padL) / (10f * d), (splitX - x) / (10f * d)).coerceAtLeast(0f)
                val y = cy + sin((x - padL) / waveLen * 2f * PI.toFloat() - st.phase) * maxAmp * edgeFade
                if (first) {
                    st.path.moveTo(x, y)
                    first = false
                } else {
                    st.path.lineTo(x, y)
                }
                x += step
            }
            st.path.lineTo(splitX, cy)
            canvas.drawPath(st.path, st.fgPaint)
        }

        // Вертикальный «пиксельный» ползунок-таблетка
        st.thumbPaint.color = Color.WHITE
        val pillW = if (sb.isPressed) 5.5f * d else 4f * d
        val pillH = if (sb.isPressed) 15f * d else 12f * d
        canvas.drawRoundRect(
            splitX - pillW * 0.5f,
            cy - pillH * 0.5f,
            splitX + pillW * 0.5f,
            cy + pillH * 0.5f,
            pillW * 0.5f,
            pillW * 0.5f,
            st.thumbPaint
        )

        if (playing || st.ampFrac > 0.01f) {
            sb.postInvalidateOnAnimation()
        }
        return true
    }

    private fun drawTouchGlow(v: View, canvas: Canvas) {
        val st = glowStates[v] ?: return
        if (st.alpha <= 0.01f) return
        val now = SystemClock.uptimeMillis()
        val dt = ((now - st.lastMs).coerceIn(1L, 64L) / 1000f)
        st.lastMs = now

        if (!st.pressed) {
            st.alpha = (st.alpha - dt * 3.4f).coerceAtLeast(0f)
        }
        val radius = maxOf(v.width, v.height) * (0.42f + (1f - st.alpha) * 0.18f)
        val aInt = (st.alpha * 72f).toInt().coerceIn(0, 255)
        st.paint.shader = RadialGradient(
            st.x, st.y, radius.coerceAtLeast(16f),
            intArrayOf(Color.argb(aInt, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), st.paint)
        if (st.alpha > 0.01f) {
            v.postInvalidateOnAnimation()
        }
    }
}
