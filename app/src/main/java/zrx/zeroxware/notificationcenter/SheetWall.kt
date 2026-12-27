package zrx.zeroxware.notificationcenter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import kotlin.math.max
import zrx.zeroxware.core.HookDiagnostics

/**
 * The lock screen wallpaper ([SheetWallpaper]), still and full screen, a little dimmed for the
 * clock (the dim is in the bitmaps). Coming in it is a blurred copy first that then comes into
 * focus ([setSharp]). It has a window of its own ([open]).
 */
internal class SheetWall(context: Context) : View(context) {
    init { keepColors() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()
    private var sharp = -1f

    /** The pictures are drawn one over the other at their own alpha: no layer for the view's. */
    override fun hasOverlappingRendering() = false

    fun setSharp(value: Float) {
        if (value == sharp) return
        sharp = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val wallpaper = SheetWallpaper.bitmap
        val blurred = SheetWallpaper.blurred
        if (wallpaper == null) {
            canvas.drawColor(0xFF181819.toInt())
            if (SheetWallpaper.loading) postInvalidateDelayed(100L)
            return
        }
        if (sharp < 1f && blurred != null) {
            draw(canvas, blurred, w, h, 255)
            if (sharp > 0f) draw(canvas, wallpaper, w, h, (255 * sharp).toInt())
        } else {
            draw(canvas, wallpaper, w, h, 255)
        }
    }

    /** Fills the screen, keeping the picture's proportions (vivo's crop starts at its left). */
    private fun draw(canvas: Canvas, picture: Bitmap, w: Float, h: Float, alpha: Int) {
        val scale = max(w / picture.width, h / picture.height)
        val sw = (w / scale).toInt()
        val sh = (h / scale).toInt()
        val top = ((picture.height - sh) / 2).coerceAtLeast(0)
        src.set(0, top, sw, top + sh)
        dst.set(0f, 0f, w, h)
        paint.alpha = alpha
        canvas.drawBitmap(picture, src, dst, paint)
    }

    companion object {
        /**
         * The layer over apps, their keyboard and other apps' overlays, and under the status bar,
         * which stays on the sheet as on the lock screen: SystemUI may add internal system windows.
         * (TYPE_STATUS_BAR_ADDITIONAL, right under the shade, would cover the status bar.)
         */
        @Suppress("DEPRECATION")
        private const val WINDOW_TYPE = WindowManager.LayoutParams.TYPE_SYSTEM_ALERT

        /** One window context (a window token of its own in the window manager) for every window added. */
        private var windowContext: Context? = null

        /**
         * The wallpaper in its own window, under the shade's and the status bar's ([WINDOW_TYPE]):
         * it lies behind the shade window as the wallpaper does on the lock screen, so vivo's glass
         * frosts it as there, and the sheet's pane (content type 2, what lies behind the window) and
         * the cards with vivo's own look alike. It stands still: going up, the glass moves over it,
         * then it gives way to the home screen. It takes no touches and is gone (no surface shown)
         * while unseen. It has a window context of its own: the shade's views live in the shade's
         * window context, whose window manager hands out the shade's token, and a window added with
         * it becomes a dialog attached to the shade, above it. Null when it could not be added.
         */
        fun open(shade: Context): SheetWall? = runCatching {
            val display = runCatching { shade.display }.getOrNull()
                ?: shade.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val context = windowContext?.takeIf { it.display.displayId == display.displayId }
                ?: shade.createWindowContext(display, WINDOW_TYPE, null).also { windowContext = it }
            val wall = SheetWall(context).apply { visibility = GONE }
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, WINDOW_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                title = "ZeroXWareCoverSheetWallpaper"
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                windowAnimations = 0
                trust(this)
            }
            context.getSystemService(WindowManager::class.java).addView(wall, params)
            wall
        }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "wallpaper window", it) }.getOrNull()

        /**
         * An overlay window that takes no touches is held at 80 % opacity (the most a window may
         * hide of what it lets touches through to), and the home screen would show through the
         * wallpaper: a trusted overlay, which SystemUI may add, is not.
         */
        private fun trust(params: WindowManager.LayoutParams) {
            val type = WindowManager.LayoutParams::class.java
            if (runCatching { type.getMethod("setTrustedOverlay").invoke(params) }.isSuccess) return
            runCatching {
                val flag = type.getField("PRIVATE_FLAG_TRUSTED_OVERLAY").getInt(null)
                val field = type.getField("privateFlags")
                field.setInt(params, field.getInt(params) or flag)
            }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "wallpaper window trusted overlay", it) }
        }
    }
}
