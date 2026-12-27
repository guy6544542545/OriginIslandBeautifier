package zrx.zeroxware.player

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import zrx.zeroxware.BuildConfig

/** A track to find lyrics for; [id] is what the player matches them to it by. */
internal class LyricsTrack(val id: String, val title: String, val artist: String, val album: String, val durationMs: Long)

/** lrclib.net: an open database of synced lyrics, no account or key. */
internal object Lrclib {
    private const val API = "https://lrclib.net/api/"
    private const val AGENT = "ZeroXWare/${BuildConfig.VERSION_NAME} (vivo Origin player lyrics)"
    /** A lyrics entry is for the same recording when the lengths differ by at most this. */
    private const val SAME_LENGTH_S = 3.0
    private val EMPTY_LINE = Regex("""^(\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?])+\s*$""")
    private val FEATURING = Regex("""\s*[(\[](?:feat|ft|with|prod)\.?\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val VERSION = Regex("""\s+-\s+.*$""")
    private val ARTISTS = Regex("""\s*(?:,|&|;|\sfeat\.?\s|\sft\.?\s|\sx\s)\s*""", RegexOption.IGNORE_CASE)

    private class Reply(val code: Int, val body: String?)

    /** Synced lyrics in LRC; "" when LRCLIB has none; null when it could not be asked. */
    fun synced(track: LyricsTrack): String? {
        var failed = false
        fun ask(path: String, vararg params: Pair<String, String>): String? {
            val reply = fetch(path, params)
            when {
                reply == null -> failed = true
                reply.code == 200 -> return reply.body
                reply.code != 404 -> failed = true
            }
            return null
        }
        val seconds = track.durationMs / 1000.0
        if (track.durationMs > 0) {
            ask("get", "track_name" to track.title, "artist_name" to track.artist, "album_name" to track.album,
                "duration" to seconds.roundToInt().toString())?.let { body ->
                val item = JSONObject(body)
                if (item.optBoolean("instrumental")) return ""
                item.lrc()?.let { return it }
            }
        }
        val artist = track.artist.split(ARTISTS).firstOrNull { it.isNotBlank() } ?: track.artist
        for (title in listOf(track.title, track.title.replace(FEATURING, "").replace(VERSION, "").trim()).distinct()) {
            if (title.isEmpty()) continue
            ask("search", "track_name" to title, "artist_name" to artist)?.let { body ->
                best(JSONArray(body), seconds)?.let { return it }
            }
        }
        return if (failed) null else ""
    }

    private fun best(items: JSONArray, seconds: Double): String? {
        var result: String? = null
        var closest = Double.MAX_VALUE
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val lrc = item.lrc() ?: continue
            val diff = if (seconds > 0) abs(item.optDouble("duration", 0.0) - seconds) else 0.0
            if (diff <= SAME_LENGTH_S && diff < closest) {
                closest = diff
                result = lrc
            }
        }
        return result
    }

    /** Empty lines are breaks: they show a note, as in Spotify, instead of a blank line. */
    private fun JSONObject.lrc(): String? {
        if (isNull("syncedLyrics")) return null
        val text = optString("syncedLyrics").takeIf { it.isNotBlank() } ?: return null
        return text.lines().joinToString("\n") { line -> if (EMPTY_LINE.matches(line)) line.trimEnd() + "♪" else line }
    }

    private fun fetch(path: String, params: Array<out Pair<String, String>>): Reply? {
        val query = params.filter { it.second.isNotBlank() }
            .joinToString("&") { (key, value) -> key + "=" + URLEncoder.encode(value, "UTF-8") }
        val connection = URL("$API$path?$query").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 6000
            connection.readTimeout = 8000
            connection.setRequestProperty("User-Agent", AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            Reply(code, if (code == 200) connection.inputStream.bufferedReader().use { it.readText() } else null)
        } catch (e: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
