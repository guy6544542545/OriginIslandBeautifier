package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.util.LruCache
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * Clear glyphs, kept in memory and on disk, so the launcher's restarts read them instead of
 * making them again, about 20 ms an app on its main thread.
 */
internal object GlyphStore {
    /** About a hundred glyphs at [Logo.ANALYSIS] (ALPHA_8, 81 KiB each). */
    private const val CACHE_BYTES = 8 * 1024 * 1024
    /** The folder of the cache directory glyphs are kept in, deflated (a few KiB each), and at most how many. */
    private const val FOLDER = "zeroxware-clear-glyphs"
    private const val MAX_FILES = 600
    /** Part of every glyph's key: changed when the glyphs are made differently, it drops the kept ones. */
    private const val MADE_BY = 7

    /** A kept "no glyph": the themed glyph takes the app. */
    private val NONE = Any()
    private val memory = object : LruCache<String, Any>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Any): Int = (value as? Bitmap)?.allocationByteCount ?: 1
    }

    /**
     * The glyph of [component] at [size], made by [make] (its tones, a byte a pixel) once for the
     * installed version of the app and the [picture] it is made from, when that is not the app's.
     */
    fun glyph(context: Context, component: ComponentName, size: Int, picture: String?, make: () -> ByteArray?): Bitmap? {
        val app = runCatching { context.packageManager.getPackageInfo(component.packageName, 0) }.getOrNull()
        // An update changes the version, or at least the time the app was installed at.
        val key = "$MADE_BY|${component.flattenToShortString()}|$size|${app?.longVersionCode}|${app?.lastUpdateTime}|$picture"
        memory.get(key)?.let { return it as? Bitmap }
        val file = File(File(context.cacheDir, FOLDER), sha1(key.toByteArray()))
        val tones = when (val kept = read(file, size)) {
            null -> make().also { write(file, it) }
            NONE -> null
            else -> kept as ByteArray
        }
        val glyph = tones?.let { mask(it, size) }
        memory.put(key, glyph ?: NONE)
        return glyph
    }

    fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).toHexString()

    /** What [write] kept in [file]: tones, [NONE], or null when there is nothing usable. */
    private fun read(file: File, size: Int): Any? = runCatching {
        when {
            !file.isFile -> null
            file.length() == 0L -> NONE
            else -> InflaterInputStream(file.inputStream()).use { it.readBytes() }.takeIf { it.size == size * size }
        }
    }.getOrNull()

    /** Keeps [tones] (null: no glyph, an empty file) in [file]; the oldest files go once there are [MAX_FILES]. */
    private fun write(file: File, tones: ByteArray?) {
        runCatching {
            val folder = file.parentFile ?: return
            folder.mkdirs()
            folder.listFiles()?.takeIf { it.size >= MAX_FILES }?.sortedBy { it.lastModified() }?.take(MAX_FILES / 2)?.forEach { it.delete() }
            val temp = File(folder, "${file.name}.${Process.myTid()}.tmp")
            temp.outputStream().use { out -> if (tones != null) deflate(tones, out) }
            if (!temp.renameTo(file)) temp.delete()
        }
    }

    private fun deflate(tones: ByteArray, out: OutputStream) {
        val fast = Deflater(Deflater.BEST_SPEED)
        try {
            DeflaterOutputStream(out, fast).use { it.write(tones) }
        } finally {
            fast.end()
        }
    }

    /** [tones] as an ALPHA_8 bitmap, drawn in its paint's colour. */
    private fun mask(tones: ByteArray, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        val stride = bitmap.rowBytes
        val rows = if (stride == size) tones else ByteArray(stride * size).also { rows ->
            for (y in 0 until size) tones.copyInto(rows, y * stride, y * size, (y + 1) * size)
        }
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rows))
        return bitmap
    }
}
