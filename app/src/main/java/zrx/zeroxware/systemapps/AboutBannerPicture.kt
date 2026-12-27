package zrx.zeroxware.systemapps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.util.Size
import java.io.File
import kotlin.math.ceil

/** App side: the picked picture, centre-cropped to the banner's size; an animation is kept as is. */
object AboutBannerPicture {
    /** Where Settings, and the hook in it, reads the picture from. */
    const val INSTALLED = "/data/user_de/0/com.android.settings/files/zeroxware_about_banner.png"
    /** The size of vivo's banner. */
    const val WIDTH = 1248
    const val HEIGHT = 824

    /** Thrown from the header callback: an animation is copied as is, its frames are not decoded. */
    private class Animated : RuntimeException(null, null, false, false)

    /** The installed picture the preview shows. */
    fun local(context: Context) = File(context.filesDir, "about_banner.png")

    /** A prepared picture not installed yet: the preview keeps the old one until root succeeds. */
    private fun pending(context: Context) = File(context.filesDir, "about_banner.pending")

    /**
     * Scales and centre-crops a decode to exactly the banner size; for an animation every frame.
     * Lives here, not in [AboutBannerHook]: loading the hook object needs the Xposed classes the app lacks.
     */
    fun fit(decoder: ImageDecoder, size: Size) {
        val scale = maxOf(WIDTH / size.width.toFloat(), HEIGHT / size.height.toFloat())
        val w = maxOf(WIDTH, ceil(size.width * scale).toInt())
        val h = maxOf(HEIGHT, ceil(size.height * scale).toInt())
        decoder.setTargetSize(w, h)
        val left = (w - WIDTH) / 2
        val top = (h - HEIGHT) / 2
        decoder.setCrop(Rect(left, top, left + WIDTH, top + HEIGHT))
    }

    /** Writes the picture to the pending file; [commit] makes it the preview's once it is installed. */
    fun prepare(context: Context, uri: Uri): File {
        val file = pending(context)
        // Decodes straight to the crop: big photos would cost hundreds of megabytes at full size.
        val decoded = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                if (info.isAnimated) throw Animated()
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                fit(decoder, info.size)
            }
        } catch (_: Animated) {
            null
        }
        if (decoded == null) {
            // Re-encoding would lose the frames: Settings crops the animation itself while decoding.
            val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open $uri" }
            input.use { source -> file.outputStream().use { source.copyTo(it) } }
            return file
        }
        try {
            // Settings decodes it while starting: a JPEG is several times smaller and faster than a
            // PNG of a photo. PNG only keeps the transparency of a picture that has some.
            val (format, quality) = if (decoded.hasAlpha()) Bitmap.CompressFormat.PNG to 100 else Bitmap.CompressFormat.JPEG to 95
            file.outputStream().use { check(decoded.compress(format, quality, it)) { "Encode failed" } }
        } finally {
            decoded.recycle()
        }
        return file
    }

    /** After the root install: the pending picture becomes the preview's, or is dropped on failure. */
    fun commit(context: Context, file: File, installed: Boolean) {
        if (installed) file.renameTo(local(context)) else file.delete()
    }

    /** The installed picture for the preview: a looping animation (started by the view) or a bitmap. */
    fun preview(context: Context): Drawable? = runCatching {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(local(context))) { decoder, info, _ -> fit(decoder, info.size) }
    }.getOrNull()?.apply {
        if (this is AnimatedImageDrawable) repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
    }
}
