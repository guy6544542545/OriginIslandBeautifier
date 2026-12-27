package zrx.zeroxware.system

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import java.lang.ref.WeakReference
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.system.ImeBarTint.FRESH_MS
import zrx.zeroxware.system.ImeSwitchKey.FEATURE

/**
 * Whether the keyboard is light under the middle of the bar (no buttons there), copied from the
 * window's surface with [PixelCopy]: what is on screen, without drawing the keyboard's views
 * again. Read at most once in [REREAD_MS]; while nothing is drawn there yet, again every
 * [RETRY_MS], [TRIES] times. [light] is null until read, and when the keyboard is so translucent
 * there that what is under the window (unknown) would decide: then vivo's choice stays.
 * It reaches its bar only weakly: [ImeBarTint] keeps it by the bar.
 */
internal class BarSample(frame: View) {
    private val frame = WeakReference(frame)
    var light: Boolean? = null
        private set
    /** vivo's own tint for this bar, from its last `calculateTargetDarkIntensity`. */
    var vivo: Float? = null
    /** The window's bar colour the reading belongs to. */
    private var color: Int? = null
    private var readAt = 0L
    private var busy = false
    private var tries = 0
    /** Counts new bar colours: a copy started before one is of the old keyboard. */
    private var generation = 0

    /** The bar colour vivo has just stored; true when it is a new one and the reading is dropped. */
    fun recolor(value: Int): Boolean {
        if (color == value) return false
        val first = color == null
        color = value
        if (first) return false
        light = null
        readAt = 0L
        generation++
        return true
    }

    /** [changed] gets a new reading that differs from [light], null when it is now too translucent. */
    fun refresh(service: InputMethodService, delay: Long, changed: (Boolean?) -> Unit) {
        if (busy || readAt != 0L && SystemClock.uptimeMillis() - readAt < REREAD_MS) return
        busy = true
        tries = 0
        if (delay > 0L) handler.postDelayed({ read(service, changed) }, delay) else read(service, changed)
    }

    private fun read(service: InputMethodService, changed: (Boolean?) -> Unit) {
        val window = service.window?.window
        // The bar is gone with its keyboard window: nothing left to read for.
        val frame = frame.get() ?: return done()
        if (window == null || !frame.isAttachedToWindow || frame.width == 0 || frame.height == 0) return retry(service, changed)
        val started = generation
        val at = IntArray(2).also(frame::getLocationInWindow)
        val x = at[0] + frame.width / 2
        val y = at[1] + frame.height / 2
        val rect = Rect(x - SAMPLE / 2, y - SAMPLE / 2, x + SAMPLE / 2, y + SAMPLE / 2)
        val probe = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(window, rect, probe, { result ->
                val seen = if (result == PixelCopy.SUCCESS) classify(probe) else NOT_DRAWN
                probe.recycle()
                // The bar colour changed while copying: what was copied is the old keyboard.
                if (started != generation) {
                    handler.postDelayed({ read(service, changed) }, FRESH_MS)
                    return@request
                }
                if (seen == NOT_DRAWN) return@request retry(service, changed)
                done()
                val value = if (seen == TRANSLUCENT) null else seen == LIGHT
                val old = light
                light = value
                if (value != old) changed(value)
            }, handler)
        }.onFailure {
            // No surface yet.
            probe.recycle()
            retry(service, changed)
        }
    }

    private fun retry(service: InputMethodService, changed: (Boolean?) -> Unit) {
        if (++tries > TRIES) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "keyboard not drawn under the bar yet")
            return done()
        }
        handler.postDelayed({ read(service, changed) }, RETRY_MS)
    }

    private fun done() {
        busy = false
        readAt = SystemClock.uptimeMillis()
    }

    private val handler get() = frame.get()?.handler ?: Handler(Looper.getMainLooper())

    /**
     * The keyboard may draw its background under the bar a little translucent (GboardWu's dark
     * theme does), so the probe is judged as it would look over black and over white: light or
     * dark only when both agree, whatever lies under the window.
     */
    private fun classify(probe: Bitmap): Int {
        var overBlack = 0f
        var overWhite = 0f
        var opacity = 0f
        var drawn = 0
        for (py in 0 until SAMPLE) for (px in 0 until SAMPLE) {
            val c = probe.getPixel(px, py)
            val alpha = Color.alpha(c) / 255f
            if (alpha > 0f) drawn++
            val luma = alpha * (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c))
            overBlack += luma
            overWhite += luma + (1f - alpha) * 255f
            opacity += alpha
        }
        val n = SAMPLE * SAMPLE
        val seen = when {
            drawn == 0 -> NOT_DRAWN
            overBlack / n >= LIGHT_GRAY -> LIGHT
            overWhite / n < LIGHT_GRAY -> DARK
            else -> TRANSLUCENT
        }
        if (seen == TRANSLUCENT) HookDiagnostics.event(FEATURE, "NOT_APPLIED",
            "keyboard too translucent under the bar (opacity ${(opacity * 100 / n).toInt()}%): vivo's tint stays")
        return seen
    }

    private companion object {
        const val SAMPLE = 6
        /** vivo's own line between a light and a dark bar colour. */
        const val LIGHT_GRAY = 194f
        const val REREAD_MS = 1000L
        const val RETRY_MS = 100L
        const val TRIES = 20
        const val NOT_DRAWN = 0
        const val TRANSLUCENT = 1
        const val DARK = 2
        const val LIGHT = 3
    }
}
