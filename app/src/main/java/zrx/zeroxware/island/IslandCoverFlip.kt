package zrx.zeroxware.island

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache

object IslandCoverFlip {

    const val SETTING = "zeroxware_island_cover_flip"
    const val SETTING_STYLE = "zeroxware_island_cover_flip_style"
    const val SETTING_DUR = "zeroxware_island_cover_flip_dur"

    private const val TAG_LAST_HASH = 0x7F0A6101
    private const val TAG_LAST_MS = 0x7F0A6102
    private var installed = false

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        if (installed) return
        installed = true

        HookBridge.hookAllMethods(ImageView::class.java, "setImageDrawable", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val iv = param.thisObject as? ImageView ?: return
                val d = param.args.firstOrNull() as? Drawable ?: return
                maybeFlip(iv, System.identityHashCode(d))
            }
        })

        HookBridge.hookAllMethods(ImageView::class.java, "setImageBitmap", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val iv = param.thisObject as? ImageView ?: return
                val bm = param.args.firstOrNull() as? Bitmap ?: return
                maybeFlip(iv, System.identityHashCode(bm))
            }
        })
    }

    private fun isIslandCover(iv: ImageView): Boolean {
        if (iv.visibility != View.VISIBLE) return false
        val w = iv.width
        val h = iv.height
        val d = iv.resources.displayMetrics.density
        if (w < (16f * d).toInt() || h < (16f * d).toInt()) return false
        if (kotlin.math.abs(w - h) > (10f * d).toInt()) return false
        var p = iv.parent
        var depth = 0
        while (p != null && depth < 14) {
            val name = p.javaClass.name
            if (name.contains("DynamicCapsuleContainer") || name.contains("CapsuleContentView")
                || name.contains("IslandMusic") || name.contains("AtomIsland")
            ) {
                return true
            }
            p = p.parent
            depth++
        }
        return false
    }

    private fun maybeFlip(iv: ImageView, hash: Int) {
        if (!SettingCache.on(SETTING)) return
        if (!isIslandCover(iv)) return

        val prevHash = iv.getTag(TAG_LAST_HASH) as? Int
        iv.setTag(TAG_LAST_HASH, hash)
        if (prevHash == null || prevHash == hash) return

        val now = SystemClock.uptimeMillis()
        val prevMs = iv.getTag(TAG_LAST_MS) as? Long ?: 0L
        if (now - prevMs < 350L) return
        iv.setTag(TAG_LAST_MS, now)

        val style = SettingCache.int(SETTING_STYLE, 0)
        val dur = SettingCache.int(SETTING_DUR, 420).coerceIn(220, 800).toLong()
        val d = iv.resources.displayMetrics.density

        iv.cameraDistance = 8000f * d
        iv.animate().cancel()
        when (style) {
            2 -> iv.animate().rotationBy(360f).setDuration(dur)
                .setInterpolator(DecelerateInterpolator(1.5f)).start()
            1 -> {
                iv.rotationX = 0f
                iv.animate().rotationX(360f).setDuration(dur)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .withEndAction { iv.rotationX = 0f }.start()
            }
            else -> {
                iv.rotationY = 0f
                iv.animate().rotationY(360f).setDuration(dur)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .withEndAction { iv.rotationY = 0f }.start()
            }
        }
    }
}
