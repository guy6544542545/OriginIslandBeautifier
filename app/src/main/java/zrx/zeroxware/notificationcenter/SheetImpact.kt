package zrx.zeroxware.notificationcenter

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.LinearInterpolator
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.ModuleAssets
import zrx.zeroxware.core.SettingCache

/** Only the selected effect is decoded. Nothing reads the APK on the frame the sheet hits bottom. */
internal object SheetImpact {
    private const val GLASS = "impact/fracture.webp"
    private const val CINEMA = "impact/cinema.webp"
    private val main = Handler(Looper.getMainLooper())
    private var watching = false
    private var requested: String? = null
    private var ready: Drawable? = null
    private var remove: (() -> Unit)? = null
    val playing get() = remove != null

    fun prepare() {
        val app = HookDiagnostics.currentApplication() ?: return
        if (!watching) {
            watching = SettingCache.onChange(CoverSheet.SETTING, CoverSheet.IMPACT, CoverSheet.IMPACT_STYLE, action = ::prepare)
        }
        val name = when {
            !SettingCache.on(CoverSheet.SETTING) || !SettingCache.on(CoverSheet.IMPACT) -> null
            SettingCache.int(CoverSheet.IMPACT_STYLE, CoverSheet.SHATTER) == CoverSheet.EXPLOSION -> CINEMA
            else -> GLASS
        }
        if (requested == name) return
        stop()
        ready = null
        requested = name
        if (name == null) return
        thread(name = "ZeroXWare-impact") {
            val effect = HookDiagnostics.attempt(CoverSheet.FEATURE, "decode $name") {
                val data = ModuleAssets.read(app, listOf(name)).getValue(name)
                val source = ImageDecoder.createSource(ByteBuffer.wrap(data))
                if (name == CINEMA) {
                    (ImageDecoder.decodeDrawable(source) as AnimatedImageDrawable).apply { repeatCount = 0 }
                } else {
                    BitmapDrawable(app.resources, ImageDecoder.decodeBitmap(source))
                }
            }
            main.post {
                if (requested == name) {
                    ready = effect
                    if (effect == null) requested = null
                }
            }
        }
    }

    fun stop() {
        val cleanup = remove
        remove = null
        cleanup?.invoke()
    }

    fun play(root: View) {
        stop()
        when (val effect = ready) {
            is AnimatedImageDrawable -> explode(root, effect)
            is BitmapDrawable -> shatter(root, ShatteredGlass(root.resources.displayMetrics.density, effect.bitmap))
        }
    }

    private fun explode(root: View, film: AnimatedImageDrawable) {
        val width = minOf(root.width, root.height)
        val height = width * film.intrinsicHeight / film.intrinsicWidth
        val left = (root.width - width) / 2
        film.setBounds(left, root.height - height, left + width, root.height)
        val callback = object : Animatable2.AnimationCallback() {
            override fun onAnimationEnd(drawable: Drawable) {
                if (ready === film && !film.isRunning) stop()
            }
        }
        film.registerAnimationCallback(callback)
        root.overlay.add(film)
        remove = {
            film.unregisterAnimationCallback(callback)
            film.stop()
            root.overlay.remove(film)
        }
        film.start()
    }

    private fun shatter(root: View, glass: ShatteredGlass) {
        glass.setBounds(0, 0, root.width, root.height)
        root.overlay.add(glass)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 980L
            interpolator = LinearInterpolator()
            addUpdateListener {
                glass.time = it.animatedFraction
                glass.invalidateSelf()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.overlay.remove(glass)
                    remove = null
                }
            })
        }
        remove = animator::cancel
        animator.start()
    }
}
