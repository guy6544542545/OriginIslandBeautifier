package zrx.zeroxware.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache
import java.util.WeakHashMap
import kotlin.math.sin

object IslandPlayerExtras {

    const val SETTING_WAVE = "zeroxware_island_wave"
    const val SETTING_TEXT_ANIM = "zeroxware_island_text_anim"
    const val SETTING_TOUCH_GLOW = "zeroxware_island_touch_glow"
    const val SETTING_YM_LIKE = "zeroxware_island_ym_like"

    private const val CONTAINER_CLASS = "com.vivo.island.view.DynamicCapsuleContainer"
    private var installed = false

    private val lastTexts = WeakHashMap<TextView, String>()
    private val glowState = WeakHashMap<View, FloatArray>() // [x, y, alpha, radius]
    private val smoothProgress = WeakHashMap<ProgressBar, Float>()
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(75, 255, 255, 255)
    }
    private val wavePath = Path()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        if (installed) return
        installed = true

        // 1. Плавный переход текста (название / исполнитель)
        HookBridge.hookAllMethods(TextView::class.java, "setText", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_TEXT_ANIM)) return
                val tv = param.thisObject as? TextView ?: return
                if (!isInsideIsland(tv)) return
                val txt = tv.text?.toString() ?: return
                if (txt.length < 2 || txt.matches(Regex("^\\d{1,2}:\\d{2}$"))) return
                val prev = lastTexts[tv]
                lastTexts[tv] = txt
                if (prev != null && prev != txt) {
                    tv.animate().cancel()
                    tv.alpha = 0f
                    tv.translationY = 8f * tv.resources.displayMetrics.density
                    tv.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(260L)
                        .setInterpolator(DecelerateInterpolator(1.5f))
                        .start()
                }
            }
        })

        // 2. Волна Pixel + плавность прогресс-бара (60 FPS)
        HookBridge.hookAllMethods(ProgressBar::class.java, "onDraw", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_WAVE)) return
                val pb = param.thisObject as? ProgressBar ?: return
                if (!isInsideIsland(pb)) return
                val canvas = param.args.firstOrNull() as? Canvas ?: return
                if (pb.max <= 0 || pb.width < 40) return

                val d = pb.resources.displayMetrics.density
                val target = pb.progress.toFloat() / pb.max.toFloat()
                val cur = smoothProgress[pb] ?: target
                val next = cur + (target - cur) * 0.22f
                smoothProgress[pb] = next

                val left = pb.paddingLeft.toFloat() + 4f * d
                val right = (pb.width - pb.paddingRight).toFloat() - 4f * d
                val cy = pb.height * 0.5f
                val totalW = (right - left).coerceAtLeast(1f)
                val splitX = left + totalW * next.coerceIn(0f, 1f)

                val stroke = 3.2f * d
                trackPaint.strokeWidth = stroke
                wavePaint.strokeWidth = stroke

                // Непройденная часть
                canvas.drawLine(splitX, cy, right, cy, trackPaint)

                // Пройденная часть волной Pixel
                val amp = 2.6f * d
                val freq = 0.085f / d
                val phase = (SystemClock.uptimeMillis() % 100000L) * 0.0065f
                wavePath.reset()
                var x = left
                var first = true
                while (x <= splitX) {
                    val y = cy + sin((x - left) * freq - phase) * amp
                    if (first) {
                        wavePath.moveTo(x, y)
                        first = false
                    } else {
                        wavePath.lineTo(x, y)
                    }
                    x += 2.5f * d
                }
                canvas.drawPath(wavePath, wavePaint)

                // Бегунок (thumb)
                if (pb is SeekBar) {
                    val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                    canvas.drawCircle(splitX, cy, 5.2f * d, thumbPaint)
                }

                pb.postInvalidateOnAnimation()
                param.result = null
            }
        })

        // 3. Свечение при нажатии (Touch Glow)
        HookBridge.hookAllMethods(ViewGroup::class.java, "dispatchTouchEvent", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_TOUCH_GLOW)) return
                val vg = param.thisObject as? ViewGroup ?: return
                if (vg.javaClass.name != CONTAINER_CLASS) return
                val ev = param.args.firstOrNull() as? MotionEvent ?: return
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        glowState[vg] = floatArrayOf(ev.x, ev.y, 0.35f, 110f * vg.resources.displayMetrics.density)
                        vg.invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val st = glowState[vg] ?: return
                        ValueAnimator.ofFloat(st[2], 0f).apply {
                            duration = 280L
                            addUpdateListener { a ->
                                st[2] = a.animatedValue as Float
                                vg.invalidate()
                            }
                            start()
                        }
                    }
                }
            }
        })

        HookBridge.hookAllMethods(ViewGroup::class.java, "dispatchDraw", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_TOUCH_GLOW)) return
                val vg = param.thisObject as? ViewGroup ?: return
                if (vg.javaClass.name != CONTAINER_CLASS) return
                val st = glowState[vg] ?: return
                if (st[2] <= 0.01f) return
                val canvas = param.args.firstOrNull() as? Canvas ?: return
                val alpha = (st[2] * 255f).toInt().coerceIn(0, 255)
                glowPaint.shader = RadialGradient(
                    st[0], st[1], st[3].coerceAtLeast(10f),
                    Color.argb(alpha, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(st[0], st[1], st[3], glowPaint)
            }
        })

        // 4. Лайк для Яндекс Музыки (активация сердечка в островке)
        HookBridge.hookAllMethods(View::class.java, "performClick", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING_YM_LIKE)) return
                val v = param.thisObject as? View ?: return
                if (v !is ImageView || !isInsideIsland(v)) return
                val desc = (v.contentDescription?.toString() ?: "").lowercase()
                val idName = try { v.resources.getResourceEntryName(v.id).lowercase() } catch (_: Throwable) { "" }
                if (desc.contains("like") || desc.contains("fav") || desc.contains("лайк") ||
                    idName.contains("like") || idName.contains("fav") || idName.contains("heart")) {
                    if (triggerYandexLike(v.context)) {
                        v.animate().scaleX(1.25f).scaleY(1.25f).setDuration(110L).withEndAction {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        }.start()
                    }
                }
            }
        })
    }

    private fun triggerYandexLike(ctx: Context): Boolean {
        return try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return false
            val controllers = msm.getActiveSessions(null)
            val ym = controllers.firstOrNull { it.packageName.contains("yandex.music") } ?: return false
            val actions = ym.playbackState?.customActions ?: return false
            val likeAct = actions.firstOrNull {
                val n = (it.action + " " + it.name).lowercase()
                n.contains("like") || n.contains("fav") || n.contains("нрав")
            } ?: return false
            ym.transportControls.sendCustomAction(likeAct, likeAct.extras)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun isInsideIsland(v: View): Boolean {
        var p = v.parent
        var steps = 0
        while (p is View && steps < 14) {
            if (p.javaClass.name == CONTAINER_CLASS) return true
            p = p.parent
            steps++
        }
        return false
    }
}
