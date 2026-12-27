package zrx.zeroxware.core

import android.content.res.Configuration
import android.graphics.Bitmap

/** This picture, or a copy of it when its pixels live on the GPU and cannot be read or drawn in software. */
internal fun Bitmap.readable(): Bitmap? = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this

/** Every pixel, row by row; null for a recycled or empty picture and one that cannot be read. */
internal fun Bitmap.pixels(): IntArray? {
    if (isRecycled || width <= 0 || height <= 0) return null
    return runCatching { IntArray(width * height).also { readable()!!.getPixels(it, 0, width, 0, 0, width, height) } }.getOrNull()
}

/** Whether the system's dark theme is on. */
internal val Configuration.isNight get() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** This configuration with the dark theme off: an app may keep other icons for the night. */
internal fun Configuration.byDay() = Configuration(this).apply {
    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
}
