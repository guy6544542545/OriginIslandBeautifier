package zrx.zeroxware.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import java.util.WeakHashMap
import kotlin.math.abs
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache

object IslandCoverFlip {

    const val SETTING = "zeroxware_island_cover_flip"
    const val SETTING_STYLE = "zeroxware_island_cover_flip_style"
    const val SETTING_DUR = "zeroxware_island_cover_flip_dur"

    private var installed = false
    private val lastHash = WeakHashMap<ImageView, Long>()
    private val lastFlipMs = WeakHashMap<ImageView, Long>()

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        if (installed) return
        installed = true

        val hook = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING)) return
                val iv = param.thisObject as? ImageView ?: return
                if (!isCoverInMusicPanel(iv)) return
                val dr = iv.drawable ?: return
                val h = computeHash(dr)
                if (h == 0L) return

                val prev = lastHash[iv]
                lastHash[iv] = h
                if (prev == null || prev == h) return

                val now = SystemClock.uptimeMillis()
                val prevTime = lastFlipMs[iv] ?: 0L
                if (now - prevTime < 650L) return
                lastFlipMs[iv] = now

                runFlip(iv)
            }
        }
        HookBridge.hookAllMethods(ImageView::class.java, "setImageBitmap", hook)
        HookBridge.hookAllMethods(ImageView::class.java, "setImageDrawable", hook)
    }

    private fun isCoverInMusicPanel(iv: ImageView): Boolean {
        val density = iv.resources.displayMetrics.density
        val w = if (iv.width > 0) iv.width else iv.layoutParams?.width ?: 0
        val h = if (iv.height > 0) iv.height else iv.layoutParams?.height ?: 0
        if (w < (34f * density).toInt() || h < (34f * density).toInt()) return false
        if (abs(w - h) > w * 0.35f) return false

        var p = iv.parent
        var depth = 0
        while (p != null && depth < 14) {
            val n = p.javaClass.name
            if (IslandPlayerExtras.isInCard(iv) || n.contains("MusicControlPanelView") || n.contains("DynamicCapsuleContainer") || n.contains("CapsuleContentView")) {
                return true
            }
            p = p.parent
            depth++
        }
        return false
    }

    private fun computeHash(dr: Drawable): Long {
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
        } catch (_: Throwable) {
            0L
        }
    }

    private fun runFlip(iv: ImageView) {
        val style = (SettingCache.string(SETTING_STYLE) ?: "0").toIntOrNull() ?: 0
        val dur = SettingCache.int(SETTING_DUR, 420).coerceIn(220, 800).toLong()
        iv.animate().cancel()
        iv.cameraDistance = 8000f * iv.resources.displayMetrics.density
        when (style) {
            1 -> {
                iv.rotationX = -85f
                iv.alpha = 0.6f
                iv.animate()
                    .rotationX(0f)
                    .alpha(1f)
                    .setDuration(dur)
                    .setInterpolator(DecelerateInterpolator(1.8f))
                    .start()
            }
            2 -> {
                iv.rotation = -180f
                iv.scaleX = 0.82f
                iv.scaleY = 0.82f
                iv.animate()
                    .rotation(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(dur)
                    .setInterpolator(DecelerateInterpolator(1.8f))
                    .start()
            }
            else -> {
                iv.rotationY = -90f
                iv.alpha = 0.65f
                iv.animate()
                    .rotationY(0f)
                    .alpha(1f)
                    .setDuration(dur)
                    .setInterpolator(DecelerateInterpolator(1.8f))
                    .start()
            }
        }
    }
}
