package zrx.zeroxware.island

import android.animation.ObjectAnimator
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache
import java.util.WeakHashMap

object IslandCoverFlip {

    const val SETTING = "zeroxware_island_cover_flip"
    const val SETTING_STYLE = "zeroxware_island_cover_flip_style"
    const val SETTING_DUR = "zeroxware_island_cover_flip_dur"

    private const val CONTAINER_CLASS = "com.vivo.island.view.DynamicCapsuleContainer"
    private var installed = false
    private val lastHash = WeakHashMap<ImageView, Int>()
    private val lastFlipAt = WeakHashMap<ImageView, Long>()

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        if (installed) return
        installed = true

        val hook = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING)) return
                val iv = param.thisObject as? ImageView ?: return
                if (!isIslandCover(iv)) return
                val arg = param.args.firstOrNull() ?: return
                val hash = computeHash(arg) ?: return
                val prev = lastHash[iv]
                lastHash[iv] = hash
                if (prev == null || prev == hash) return

                val now = SystemClock.uptimeMillis()
                val prevTime = lastFlipAt[iv] ?: 0L
                if (now - prevTime < 750L) return
                lastFlipAt[iv] = now

                animateFlip(iv)
            }
        }

        HookBridge.hookAllMethods(ImageView::class.java, "setImageBitmap", hook)
        HookBridge.hookAllMethods(ImageView::class.java, "setImageDrawable", hook)
    }

    private fun isIslandCover(iv: ImageView): Boolean {
        val w = iv.width
        val h = iv.height
        val d = iv.resources.displayMetrics.density
        if (w < (24f * d).toInt() || h < (24f * d).toInt()) return false
        val ratio = w.toFloat() / h.toFloat()
        if (ratio < 0.75f || ratio > 1.35f) return false
        var p = iv.parent
        var steps = 0
        while (p is View && steps < 12) {
            if (p.javaClass.name == CONTAINER_CLASS) return true
            p = p.parent
            steps++
        }
        return false
    }

    private fun computeHash(arg: Any): Int? {
        val bmp: Bitmap? = when (arg) {
            is Bitmap -> arg
            is BitmapDrawable -> arg.bitmap
            is Drawable -> return arg.intrinsicWidth * 31 + arg.intrinsicHeight * 17 + arg.javaClass.name.hashCode()
            else -> null
        }
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return null
        return try {
            val w = bmp.width
            val h = bmp.height
            var hCode = w * 31 + h * 17
            hCode = hCode * 31 + bmp.getPixel(w / 2, h / 2)
            hCode = hCode * 31 + bmp.getPixel(w / 4, h / 4)
            hCode = hCode * 31 + bmp.getPixel((w * 3) / 4, (h * 3) / 4)
            hCode
        } catch (_: Throwable) {
            bmp.width * 31 + bmp.height
        }
    }

    private fun animateFlip(iv: ImageView) {
        val style = (SettingCache.string(SETTING_STYLE) ?: "0")
        val dur = SettingCache.int(SETTING_DUR, 420).coerceIn(180, 1000).toLong()
        iv.cameraDistance = 8000f * iv.resources.displayMetrics.density
        val prop = when (style) {
            "1" -> View.ROTATION_X
            "2" -> View.ROTATION
            else -> View.ROTATION_Y
        }
        val startAngle = if (style == "2") -180f else -90f
        iv.animate().cancel()
        val anim = ObjectAnimator.ofFloat(iv, prop, startAngle, 0f)
        anim.duration = dur
        anim.interpolator = DecelerateInterpolator(1.6f)
        anim.start()
    }
}
