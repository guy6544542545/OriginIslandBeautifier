package zrx.zeroxware.island

import android.content.Context
import android.graphics.LinearGradient
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.CharacterStyle
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.regex.Pattern

object IslandKaraoke {

    const val SETTING = "zeroxware_island_karaoke"
    const val SETTING_STYLE = "zeroxware_island_karaoke_style"
    const val SETTING_OFFSET = "zeroxware_island_karaoke_offset"

    private const val CONTAINER_CLASS = "com.vivo.island.view.DynamicCapsuleContainer"
    private const val TAG_SELF_SET = 0x7F0A6201
    private const val TAG_IS_KARAOKE = 0x7F0A6202

    private data class Line(val timeMs: Long, val text: String)
    private data class TrackCache(val lines: List<Line>, val failed: Boolean)

    private val lrcPattern = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    private val cache = ConcurrentHashMap<String, TrackCache>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val exec = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hooked = HashSet<Class<*>>()

    @Volatile private var containerRef: WeakReference<View>? = null
    @Volatile private var tickerRunning = false
    @Volatile private var lastTrackKey = ""
    @Volatile private var lastLineKey = ""
    @Volatile private var transitioning = false
    @Volatile private var transitionStartMs = 0L
    @Volatile private var pendingSsb: SpannableStringBuilder? = null
    private var textHookInstalled = false

    fun install(loader: ClassLoader?) {
        if (!textHookInstalled) {
            textHookInstalled = true
            HookBridge.hookAllMethods(TextView::class.java, "setText", object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val tv = param.thisObject as? TextView ?: return
                    if (tv.getTag(TAG_SELF_SET) == true) return
                    if (tv.getTag(TAG_IS_KARAOKE) == true && SettingCache.on(SETTING)) {
                        param.result = null
                    }
                }
            })
        }
        ClassWatcher.watch(CONTAINER_CLASS, loader) { cls ->
            if (!hooked.add(cls)) return@watch
            HookBridge.hookAllMethods(cls, "dispatchDraw", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    val v = param.thisObject as? View ?: return
                    if (!SettingCache.on(SETTING)) return
                    val d = v.resources.displayMetrics.density
                    if (v.height >= (90f * d).toInt()) {
                        containerRef = WeakReference(v)
                        ensureTicker(v.context.applicationContext ?: v.context)
                    }
                }
            })
        }
    }

    private fun ensureTicker(ctx: Context) {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.postDelayed(object : Runnable {
            override fun run() {
                val c = containerRef?.get()
                if (!SettingCache.on(SETTING) || c == null || !c.isAttachedToWindow || c.visibility != View.VISIBLE) {
                    tickerRunning = false
                    return
                }
                val d = c.resources.displayMetrics.density
                if (c.height < (90f * d).toInt()) {
                    tickerRunning = false
                    return
                }
                tick(c, ctx)
                mainHandler.postDelayed(this, 16L)
            }
        }, 16L)
    }

    private fun activeMedia(ctx: Context): MediaController? {
        return try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
            val list = msm.getActiveSessions(null) ?: return null
            list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun findSubtitleTextView(root: View, artist: String, title: String): TextView? {
        val tvs = ArrayList<TextView>()
        collectTextViews(root, tvs)
        for (tv in tvs) {
            if (tv.getTag(TAG_IS_KARAOKE) == true) return tv
        }
        val aLow = artist.trim().lowercase()
        val tLow = title.trim().lowercase()
        for (tv in tvs) {
            val txt = tv.text?.toString()?.trim()?.lowercase() ?: ""
            if (aLow.isNotEmpty() && txt == aLow) return tv
        }
        return tvs.firstOrNull { tv ->
            val txt = tv.text?.toString()?.trim() ?: ""
            txt.length > 1 && txt.lowercase() != tLow && !txt.matches(Regex("^-?\\d{1,2}:\\d{2}(:\\d{2})?$"))
        }
    }

    private fun collectTextViews(v: View, out: MutableList<TextView>) {
        if (v.visibility != View.VISIBLE) return
        if (v is TextView) {
            out.add(v)
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                v.getChildAt(i)?.let { collectTextViews(it, out) }
            }
        }
    }

    private fun tick(container: View, ctx: Context) {
        val mc = activeMedia(ctx) ?: return
        val meta = mc.metadata ?: return
        val pb = mc.playbackState ?: return
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        if (title.isEmpty()) return

        val key = "$artist|$title"
        if (key != lastTrackKey) {
            lastTrackKey = key
            lastLineKey = ""
            transitioning = false
            pendingSsb = null
        }

        val tv = findSubtitleTextView(container, artist, title) ?: return
        val cached = cache[key]
        if (cached == null) {
            fetchAsync(key, artist, title, meta.getLong(MediaMetadata.METADATA_KEY_DURATION))
            tv.setTag(TAG_IS_KARAOKE, null)
            return
        }
        if (cached.failed || cached.lines.isEmpty()) {
            transitioning = false
            pendingSsb = null
            tv.setTag(TAG_IS_KARAOKE, null)
            if (tv.paint.shader != null) {
                tv.paint.shader = null
                tv.invalidate()
            }
            return
        }

        val elapsed = if (pb.state == PlaybackState.STATE_PLAYING) {
            ((SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime) * pb.playbackSpeed).toLong()
        } else 0L
        val posMs = pb.position + elapsed + SettingCache.int(SETTING_OFFSET, 0).toLong()

        val lines = cached.lines
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= posMs) idx = i else break
        }
        if (idx < 0) {
            tv.setTag(TAG_IS_KARAOKE, null)
            return
        }

        val cur = lines[idx]
        val nextMs = if (idx + 1 < lines.size) lines[idx + 1].timeMs else cur.timeMs + 4200L
        val durMs = (nextMs - cur.timeMs).coerceIn(600L, 10000L)
        val lineProg = ((posMs - cur.timeMs).toFloat() / durMs.toFloat()).coerceIn(0f, 1f)

        val words = cur.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return

        val totalChars = words.sumOf { it.length.coerceAtLeast(1) }.toFloat()
        var acc = 0f
        var activeIdx = words.lastIndex
        var wordProg = 1f
        for (i in words.indices) {
            val wFrac = words[i].length.coerceAtLeast(1).toFloat() / totalChars
            if (lineProg <= acc + wFrac || i == words.lastIndex) {
                activeIdx = i
                wordProg = ((lineProg - acc) / wFrac.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                break
            }
            acc += wFrac
        }

        val d = tv.resources.displayMetrics.density
        val style = SettingCache.int(SETTING_STYLE, 1)
        val fullLine = words.joinToString(" ")
        val ssb = SpannableStringBuilder(fullLine)
        val paint = tv.paint
        val tIn = (wordProg * 2.1f).coerceAtMost(1f)
        val easeOut = 1f - (1f - tIn) * (1f - tIn) * (1f - tIn)
        val wave = kotlin.math.sin(wordProg * Math.PI).toFloat()

        var cursor = 0
        for (i in words.indices) {
            val sIdx = cursor
            val eIdx = cursor + words[i].length
            cursor = eIdx + 1
            val x0 = paint.measureText(fullLine, 0, sIdx)
            val x1 = paint.measureText(fullLine, 0, eIdx)

            when (style) {
                0 -> when {
                    i < activeIdx -> ssb.setSpan(LiftGlowSpan(0xEBFFFFFF.toInt(), 0f, 0f, 0), sIdx, eIdx, 33)
                    i == activeIdx -> {
                        val a = (255f * easeOut).toInt().coerceIn(28, 255)
                        val shift = (1f - easeOut) * 3.0f * d - wave * 0.7f * d
                        val glowA = (115f * (1f - wordProg * 0.65f) * easeOut).toInt().coerceIn(0, 255)
                        ssb.setSpan(LiftGlowSpan((a shl 24) or 0xFFFFFF, shift, 4.2f * d, (glowA shl 24) or 0xFFFFFF), sIdx, eIdx, 33)
                    }
                    else -> ssb.setSpan(LiftGlowSpan(0x28FFFFFF, 0f, 0f, 0), sIdx, eIdx, 33)
                }
                2 -> when {
                    i < activeIdx -> ssb.setSpan(LiftGlowSpan(0xC8FFFFFF.toInt(), 0f, 0f, 0), sIdx, eIdx, 33)
                    i == activeIdx -> {
                        val glowA = (165f * (0.45f + 0.55f * wave)).toInt().coerceIn(0, 255)
                        ssb.setSpan(SweepSpan(x0, x1, wordProg, 0xFFFFFFFF.toInt(), 0x4EFFFFFF, -1.5f * d * wave, 6.0f * d, (glowA shl 24) or 0x8AB4F8), sIdx, eIdx, 33)
                    }
                    else -> ssb.setSpan(LiftGlowSpan(0x4EFFFFFF, 0f, 0f, 0), sIdx, eIdx, 33)
                }
                else -> when {
                    i < activeIdx -> ssb.setSpan(LiftGlowSpan(0xF0FFFFFF.toInt(), 0f, 0f, 0), sIdx, eIdx, 33)
                    i == activeIdx -> {
                        val glowA = (95f * wave).toInt().coerceIn(0, 255)
                        ssb.setSpan(SweepSpan(x0, x1, wordProg, 0xFFFFFFFF.toInt(), 0x5AFFFFFF, -1.65f * d * wave, 3.8f * d, (glowA shl 24) or 0xFFFFFF), sIdx, eIdx, 33)
                    }
                    else -> ssb.setSpan(LiftGlowSpan(0x5AFFFFFF, 0f, 0f, 0), sIdx, eIdx, 33)
                }
            }
        }

        tv.setTag(TAG_IS_KARAOKE, true)
        tv.isSingleLine = true
        tv.ellipsize = TextUtils.TruncateAt.END
        if (tv.paint.shader != null) tv.paint.shader = null

        val lineKey = "$idx:${cur.text}"
        val nowMs = SystemClock.uptimeMillis()
        if (transitioning && nowMs - transitionStartMs > 260L) transitioning = false

        if (lineKey != lastLineKey) {
            lastLineKey = lineKey
            transitioning = true
            transitionStartMs = nowMs
            pendingSsb = ssb
            val slidePx = 6.5f * d
            tv.animate().cancel()
            val swapIn = Runnable {
                val show = pendingSsb
                transitioning = false
                if (show != null) {
                    tv.setTag(TAG_SELF_SET, true)
                    tv.setText(show, TextView.BufferType.SPANNABLE)
                    tv.setTag(TAG_SELF_SET, false)
                }
                tv.alpha = 0f
                tv.translationY = slidePx
                tv.animate().alpha(1f).translationY(0f).setDuration(210L)
                    .setInterpolator(DecelerateInterpolator(1.9f)).start()
            }
            if (tv.alpha > 0.15f && !tv.text.isNullOrEmpty()) {
                tv.animate().alpha(0f).translationY(-slidePx * 0.75f).setDuration(105L)
                    .setInterpolator(AccelerateInterpolator(1.2f)).withEndAction(swapIn).start()
            } else {
                swapIn.run()
            }
        } else if (transitioning) {
            pendingSsb = ssb
        } else {
            tv.setTag(TAG_SELF_SET, true)
            tv.setText(ssb, TextView.BufferType.SPANNABLE)
            tv.setTag(TAG_SELF_SET, false)
            tv.invalidate()
        }
    }

    private fun fetchAsync(key: String, artist: String, title: String, durMs: Long) {
        if (!inFlight.add(key)) return
        exec.execute {
            try {
                val synced = queryLrclib(artist, title, durMs)
                val parsed = if (!synced.isNullOrBlank()) parseLrc(synced) else emptyList()
                if (cache.size > 24) cache.clear()
                cache[key] = TrackCache(parsed, parsed.isEmpty())
            } catch (_: Throwable) {
                cache[key] = TrackCache(emptyList(), true)
            } finally {
                inFlight.remove(key)
            }
        }
    }

    private fun queryLrclib(artist: String, title: String, durMs: Long): String? {
        val encA = URLEncoder.encode(artist, "UTF-8")
        val encT = URLEncoder.encode(title, "UTF-8")
        val durParam = if (durMs > 1000L) "&duration=${durMs / 1000L}" else ""
        val urls = listOf(
            "https://lrclib.net/api/get?artist_name=$encA&track_name=$encT$durParam",
            "https://lrclib.net/api/search?q=${URLEncoder.encode("$artist $title", "UTF-8")}"
        )
        for (u in urls) {
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "OriginIslandRE/1.0")
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    if (body.trim().startsWith("[")) {
                        val arr = JSONArray(body)
                        for (i in 0 until arr.length()) {
                            val s = arr.optJSONObject(i)?.optString("syncedLyrics", "").orEmpty()
                            if (s.isNotBlank() && s != "null") return s
                        }
                    } else {
                        val s = JSONObject(body).optString("syncedLyrics", "")
                        if (s.isNotBlank() && s != "null") return s
                    }
                }
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun parseLrc(lrc: String): List<Line> {
        val out = ArrayList<Line>()
        for (raw in lrc.split('\n')) {
            val m = lrcPattern.matcher(raw)
            val times = ArrayList<Long>()
            var lastEnd = 0
            while (m.find()) {
                val min = m.group(1)?.toLongOrNull() ?: 0L
                val sec = m.group(2)?.toLongOrNull() ?: 0L
                val fracStr = m.group(3).orEmpty()
                val ms = when (fracStr.length) {
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    3 -> fracStr.toLongOrNull() ?: 0L
                    else -> 0L
                }
                times.add(min * 60_000L + sec * 1_000L + ms)
                lastEnd = m.end()
            }
            val text = raw.substring(lastEnd).trim()
            if (text.isNotEmpty() && times.isNotEmpty()) {
                for (t in times) out.add(Line(t, text))
            }
        }
        out.sortBy { it.timeMs }
        return out
    }

    private class LiftGlowSpan(
        private val color: Int,
        shiftPx: Float,
        private val glowRadius: Float,
        private val glowColor: Int
    ) : CharacterStyle() {
        private val shift = Math.round(shiftPx)
        override fun updateDrawState(tp: TextPaint) {
            tp.shader = null
            tp.color = color
            tp.baselineShift = shift
            if (glowRadius > 0.2f && (glowColor ushr 24) > 0) {
                tp.setShadowLayer(glowRadius, 0f, 0f, glowColor)
            } else {
                tp.clearShadowLayer()
            }
        }
    }

    private class SweepSpan(
        private val x0: Float,
        x1: Float,
        prog: Float,
        private val litColor: Int,
        private val dimColor: Int,
        shiftPx: Float,
        private val glowRadius: Float,
        private val glowColor: Int
    ) : CharacterStyle() {
        private val x1Clamped = maxOf(x0 + 2f, x1)
        private val p = prog.coerceIn(0f, 1f)
        private val shift = Math.round(shiftPx)
        override fun updateDrawState(tp: TextPaint) {
            val w = x1Clamped - x0
            val feather = maxOf(10f, w * 0.34f)
            val sweepX = x0 - feather * 0.45f + (w + feather * 1.15f) * p
            val a = ((sweepX - feather - x0) / w).coerceIn(0f, 1f)
            val b = ((sweepX - x0) / w).coerceIn(a + 0.001f, 1f)
            tp.color = litColor
            tp.shader = LinearGradient(
                x0, 0f, x1Clamped, 0f,
                intArrayOf(litColor, litColor, dimColor, dimColor),
                floatArrayOf(0f, a, b, 1f),
                Shader.TileMode.CLAMP
            )
            tp.baselineShift = shift
            if (glowRadius > 0.2f && (glowColor ushr 24) > 0) {
                tp.setShadowLayer(glowRadius, 0f, 0f, glowColor)
            } else {
                tp.clearShadowLayer()
            }
        }
    }
}
