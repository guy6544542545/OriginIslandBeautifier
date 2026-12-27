package zrx.zeroxware.notificationcenter

import android.app.KeyguardManager
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache

/**
 * The lock screen wallpaper for the cover sheet ([CoverSheet]), made on a worker thread: dimmed a
 * little for the clock, and a small blurred copy of it for its fade in.
 *
 * - A still wallpaper is the system's wallpaper file (only the part the screen shows), read again
 *   when the wallpaper changed.
 * - A live one has no file: vivo's decorated wallpapers ("Sky" and the rest of the decorations,
 *   `com.vivo.deformer`) are live too, the picture with its effect drawn by the wallpaper's own
 *   window. That window's frame is taken (`IWindowManager.screenshotWallpaper`, which answers only
 *   while the wallpaper is on screen: the lock screen or the home screen, null over an app). The
 *   lock screen's frame is the one wanted, taken each time the phone is looked at locked
 *   ([watch]) and no more often than [LOCK_FRESH_MS]; until there is one the home screen's frame,
 *   or the undecorated picture vivo keeps ([undecorated]). Frames are kept in SystemUI's files:
 *   after its restart the sheet has its wallpaper at once.
 */
internal object SheetWallpaper {
    /** The dim over the picture. */
    private const val DIM = 0x26000000
    /** The blurred copy: this much smaller, box-blurred this wide, this many times (about a 30 px blur on screen). */
    private const val BLUR_SCALE = 12
    private const val BLUR_RADIUS = 2
    private const val BLUR_PASSES = 3
    /** The decoration fades in after the screen comes on; by then the lock screen's frame is whole. */
    private const val LOCK_SHOT_MS = 1500L
    /** The lock screen's frame is not taken again for this long (the decoration follows the time and the weather). */
    private const val LOCK_FRESH_MS = 5 * 60_000L
    /** With no id to tell a wallpaper by, and for a home screen's frame: good for this long. */
    private const val STALE_MS = 10 * 60_000L
    /** vivo's decorated wallpapers: a picture with an effect over it. */
    private const val DECORATED = "com.vivo.deformer"
    private const val FRAME_FILE = "zeroxware_cover_sheet_wall"
    private const val FRAME_QUALITY = 92

    /** Where the picture came from, the worst first. */
    private enum class Kind { PLAIN, HOME, LOCK }

    @Volatile
    var bitmap: Bitmap? = null
        private set
    @Volatile
    var blurred: Bitmap? = null
        private set
    @Volatile
    var loading = false
        private set
    /** Called on the worker thread when there is a new picture. */
    @Volatile
    var onChanged: (() -> Unit)? = null

    // The worker thread's own.
    private var loadedId = -1
    private var loadedAt = 0L
    private var kind = Kind.PLAIN

    /** One worker for every look at the wallpaper, gone after a while unused. */
    private val worker by lazy {
        ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "ZeroXWareCoverSheet")
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var watching = false

    /** Looks at the wallpaper for a sheet that is about to show. */
    fun load(context: Context) {
        if (loading) return
        loading = true
        val app = context.applicationContext
        worker.execute {
            runCatching { look(app) }
                .onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "lock wallpaper", it) }
            loading = false
        }
    }

    private fun look(app: Context) {
        val manager = WallpaperManager.getInstance(app)
        val id = currentId(manager)
        if (live(manager) == null) {
            // The same wallpaper (or, with no id to tell, read a short while ago): nothing to do.
            val fresh = if (id > 0) id == loadedId else SystemClock.uptimeMillis() - loadedAt < STALE_MS
            if (bitmap != null && fresh && kind == Kind.PLAIN) return
            val file = manager.getWallpaperFile(WallpaperManager.FLAG_LOCK) ?: manager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) ?: return
            file.use { show(decode(app, it), id, Kind.PLAIN) }
            return
        }
        if (bitmap == null || id != loadedId) {
            // Another wallpaper than the one shown before, or SystemUI has just started.
            if (!recall(app, id) && !take(app, id, Kind.HOME)) undecorated(app, manager)?.let { show(it, id, Kind.PLAIN) }
        } else if (kind != Kind.LOCK && (kind == Kind.PLAIN || SystemClock.uptimeMillis() - loadedAt > STALE_MS)) {
            take(app, id, Kind.HOME)
        }
    }

    /**
     * Takes the lock screen's frame of a live wallpaper whenever the phone is looked at locked; also
     * now, if it is (SystemUI comes back from a restart on the lock screen, the screen on already).
     */
    fun watch(context: Context) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = lockShot(app)
        }
        runCatching { app.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_ON), null, main, Context.RECEIVER_NOT_EXPORTED) }
            .onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "wallpaper watch", it) }
        lockShot(app)
    }

    private fun lockShot(app: Context) {
        main.removeCallbacksAndMessages(null)
        if (!SettingCache.on(CoverSheet.SETTING) || SettingCache.on(CoverSheet.GLASS_ONLY)) return
        main.postDelayed({
            val locked = app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            if (locked && app.getSystemService(PowerManager::class.java)?.isInteractive == true) worker.execute {
                runCatching {
                    val manager = WallpaperManager.getInstance(app)
                    if (live(manager) == null) return@runCatching
                    val id = currentId(manager)
                    val fresh = id == loadedId && kind == Kind.LOCK && SystemClock.uptimeMillis() - loadedAt < LOCK_FRESH_MS
                    if (!fresh) take(app, id, Kind.LOCK)
                }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "lock wallpaper frame", it) }
            }
        }, LOCK_SHOT_MS)
    }

    /** The lock screen's wallpaper id, the home screen's when they share one. */
    private fun currentId(manager: WallpaperManager): Int {
        val lock = runCatching { manager.getWallpaperId(WallpaperManager.FLAG_LOCK) }.getOrDefault(-1)
        return if (lock > 0) lock else runCatching { manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM) }.getOrDefault(-1)
    }

    /** The live wallpaper on the lock screen, null when it is a still picture. */
    private fun live(manager: WallpaperManager): WallpaperInfo? = runCatching {
        val own = manager.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0
        manager.getWallpaperInfo(if (own) WallpaperManager.FLAG_LOCK else WallpaperManager.FLAG_SYSTEM)
    }.getOrNull()

    private val screenshot: Pair<Any, Method>? by lazy {
        HookDiagnostics.optional(CoverSheet.FEATURE, "wallpaper screenshot") {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, Context.WINDOW_SERVICE)
            val service = Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)!!
            service to Class.forName("android.view.IWindowManager").getMethod("screenshotWallpaper")
        }
    }

    /** Takes the live wallpaper's frame as it is on screen; false while it is not (an app covers it). */
    private fun take(app: Context, id: Int, from: Kind): Boolean {
        val (service, method) = screenshot ?: return false
        val frame = HookDiagnostics.attempt(CoverSheet.FEATURE, "wallpaper screenshot") { method.invoke(service) as? Bitmap } ?: return false
        // In landscape the wallpaper is cropped for it: the sheet's picture is upright.
        if (frame.width > frame.height) return false
        val picture = frame.copy(Bitmap.Config.ARGB_8888, true) ?: return false
        if (frame !== picture) frame.recycle()
        runCatching { keep(app, picture, id, from) }
            .onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "wallpaper frame file", it) }
        show(picture, id, from)
        HookDiagnostics.applied(CoverSheet.FEATURE, "live wallpaper frame (${from.name.lowercase()})")
        return true
    }

    private fun frameFile(app: Context, id: Int, from: Kind) = File(app.filesDir, "${FRAME_FILE}_${id}_${from.name.lowercase()}.jpg")

    /** Writes the frame down for SystemUI's next start; those of other wallpapers go. */
    private fun keep(app: Context, picture: Bitmap, id: Int, from: Kind) {
        if (id <= 0) return
        val file = frameFile(app, id, from)
        val part = File(app.filesDir, "$FRAME_FILE.part")
        part.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, FRAME_QUALITY, it) }
        if (!part.renameTo(file)) part.delete()
        app.filesDir.listFiles { one -> one.name.startsWith("${FRAME_FILE}_") && !one.name.startsWith("${FRAME_FILE}_${id}_") }
            ?.forEach { it.delete() }
    }

    /** The frame an earlier run of SystemUI took of this wallpaper. */
    private fun recall(app: Context, id: Int): Boolean {
        if (id <= 0) return false
        for (from in arrayOf(Kind.LOCK, Kind.HOME)) {
            val file = frameFile(app, id, from)
            if (!file.exists()) continue
            val picture = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inMutable = true })
            if (picture == null) {
                file.delete()
                continue
            }
            show(picture, id, from)
            // As old as its file: a frame from before the restart does not count as fresh.
            val age = System.currentTimeMillis() - file.lastModified()
            if (age in 0..STALE_MS) loadedAt -= age else loadedAt = SystemClock.uptimeMillis() - STALE_MS - 1L
            HookDiagnostics.applied(CoverSheet.FEATURE, "live wallpaper frame kept from before (${from.name.lowercase()})")
            return true
        }
        return false
    }

    /**
     * The picture under the decoration: vivo keeps the still picture it was made from
     * (`Settings.Secure static_wallpaper_path_info`, "102" the lock screen's and "101" the home
     * screen's). Only for the decorated wallpapers: under any other live one it is an older picture.
     */
    private fun undecorated(app: Context, manager: WallpaperManager): Bitmap? = runCatching {
        if (live(manager)?.packageName != DECORATED) return null
        val paths = JSONObject(Settings.Secure.getString(app.contentResolver, "static_wallpaper_path_info") ?: return null)
        for (screen in arrayOf("102", "101")) {
            val path = runCatching { JSONObject(paths.getString(screen)).getString("path") }.getOrNull() ?: continue
            val file = File(path).takeIf { it.canRead() } ?: continue
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { decode(app, it) }
        }
        null
    }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "undecorated wallpaper", it) }.getOrNull()

    /** The part of a wallpaper file the screen shows. */
    private fun decode(app: Context, file: ParcelFileDescriptor): Bitmap {
        val metrics = app.resources.displayMetrics
        val screenW = min(metrics.widthPixels, metrics.heightPixels)
        val screenH = max(metrics.widthPixels, metrics.heightPixels)
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(file.fileDescriptor, false)
        try {
            val w = decoder.width
            val h = decoder.height
            // A picture wider than the screen's shape is cropped from its left, as vivo crops it.
            val cropW = min(w, (h * screenW.toFloat() / screenH).toInt().coerceAtLeast(1))
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = max(1, (h / screenH.toFloat()).toInt())
                inMutable = true
            }
            return decoder.decodeRegion(Rect(0, 0, cropW, h), options)
        } finally {
            decoder.recycle()
        }
    }

    /** Dims the picture and puts it on the sheet. */
    private fun show(picture: Bitmap, id: Int, from: Kind) {
        var ready = picture
        if (!ready.isMutable) ready = ready.copy(Bitmap.Config.ARGB_8888, true).also { picture.recycle() }
        Canvas(ready).drawColor(DIM)
        blurred = blur(ready)
        bitmap = ready.copy(Bitmap.Config.HARDWARE, false)?.also { ready.recycle() } ?: ready
        loadedId = id
        loadedAt = SystemClock.uptimeMillis()
        kind = from
        onChanged?.invoke()
    }

    private fun blur(source: Bitmap): Bitmap {
        val w = (source.width / BLUR_SCALE).coerceAtLeast(1)
        val h = (source.height / BLUR_SCALE).coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(source, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== source) small.recycle()
        val tmp = IntArray(px.size)
        repeat(BLUR_PASSES) {
            boxPass(px, tmp, h, w, 1, w) // along the rows
            boxPass(tmp, px, w, h, w, 1) // along the columns
        }
        val out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        return out.copy(Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out
    }

    /** One box blur along lines of [length] pixels [step] apart, [lines] of them [stride] apart, edges clamped. */
    private fun boxPass(from: IntArray, to: IntArray, lines: Int, length: Int, step: Int, stride: Int) {
        val n = 2 * BLUR_RADIUS + 1
        for (line in 0 until lines) {
            val base = line * stride
            fun at(i: Int) = from[base + i.coerceIn(0, length - 1) * step]
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (k in -BLUR_RADIUS..BLUR_RADIUS) {
                val c = at(k)
                a += c ushr 24
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
            }
            for (i in 0 until length) {
                to[base + i * step] = (a / n shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
                val out = at(i - BLUR_RADIUS)
                val inn = at(i + BLUR_RADIUS + 1)
                a += (inn ushr 24) - (out ushr 24)
                r += (inn shr 16 and 0xFF) - (out shr 16 and 0xFF)
                g += (inn shr 8 and 0xFF) - (out shr 8 and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }
}
