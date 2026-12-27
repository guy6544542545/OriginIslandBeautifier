package zrx.zeroxware.player

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import zrx.zeroxware.core.HookDiagnostics

/**
 * Spotify's own media session, kept while it lives. SystemUI, vivo's plugin (same uid) and
 * musicwidgetmix may read every session (MEDIA_CONTENT_CONTROL), and Spotify publishes like,
 * shuffle and repeat there as custom actions whose icon names tell their state.
 */
internal object SpotifySession {
    const val PACKAGE = "com.spotify.music"
    /** Size of a mode's glyph without a control next to it to match. */
    private const val GLYPH_DP = 48
    /** Opacity of the glyph of [PlayMode.ORDER], the only mode with nothing switched on. */
    private const val IDLE_ALPHA = 120

    /** Told on the main thread when the session's playback state changes. */
    var onChange: () -> Unit = {}

    private var controller: MediaController? = null
    private var resources: Resources? = null
    private val iconNames = HashMap<Int, String>()
    private val glyphs = HashMap<String, Bitmap>()

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = onChange()

        override fun onSessionDestroyed() {
            controller?.unregisterCallback(this)
            controller = null
        }
    }

    fun state(context: Context): SpotifyState? {
        val actions = controller(context)?.playbackState?.customActions ?: return null
        var like: PlaybackState.CustomAction? = null
        var liked = false
        var shuffle: PlaybackState.CustomAction? = null
        var shuffleMode = SpotifyState.Shuffle.OFF
        var repeat: PlaybackState.CustomAction? = null
        var repeatMode = SpotifyState.Repeat.OFF
        for (action in actions) {
            val icon = iconName(context, action.icon)
            val key = "$icon ${action.action}".lowercase()
            when {
                "shuffle" in key -> {
                    shuffle = action
                    shuffleMode = when {
                        "smart" in icon -> SpotifyState.Shuffle.SMART
                        "active" in icon -> SpotifyState.Shuffle.ON
                        else -> SpotifyState.Shuffle.OFF
                    }
                }
                "repeat" in key -> {
                    repeat = action
                    repeatMode = when {
                        "repeat_one" in icon -> SpotifyState.Repeat.ONE
                        "repeat_all" in icon -> SpotifyState.Repeat.ALL
                        else -> SpotifyState.Repeat.OFF
                    }
                }
                "check" in icon || "plus" in icon || "heart" in icon || "collection" in key || "like" in key -> {
                    like = action
                    liked = "check" in icon || "heart_active" in icon || "filled" in icon
                }
            }
        }
        return SpotifyState(like, liked, shuffle, shuffleMode, repeat, repeatMode)
    }

    fun send(action: PlaybackState.CustomAction) {
        controller?.transportControls?.sendCustomAction(action.action, action.extras)
    }

    /**
     * The current mode's glyph at the size of [reference], the previous track button's picture, so
     * it lines up with the other controls. Drawn whole, not enlarged: Spotify's vectors carry
     * padding of their own, vivo's control glyphs hardly any, but the active modes have a dot at
     * the vector's edge.
     */
    fun modeIcon(context: Context, state: SpotifyState, reference: Drawable?): Bitmap? {
        val action = state.modeAction ?: return null
        val idle = state.mode == PlayMode.ORDER
        val fallback = (context.resources.displayMetrics.density * GLYPH_DP).toInt()
        val width = reference?.intrinsicWidth?.takeIf { it > 0 } ?: fallback
        val height = reference?.intrinsicHeight?.takeIf { it > 0 } ?: fallback
        val key = "${action.icon}:$idle:$width:$height"
        glyphs[key]?.let { return it }
        val drawable = runCatching { resources(context)?.getDrawable(action.icon, null) }.getOrNull()?.mutate() ?: return null
        val size = minOf(width, height)
        val left = (width - size) / 2
        val top = (height - size) / 2
        drawable.setTint(Color.WHITE)
        drawable.alpha = if (idle) IDLE_ALPHA else 255
        drawable.setBounds(left, top, left + size, top + size)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            drawable.draw(Canvas(it))
            glyphs[key] = it
        }
    }

    private fun controller(context: Context): MediaController? {
        controller?.let { return it }
        // The process's own context: a panel's is a package context of musicwidgetmix.
        val app = HookDiagnostics.currentApplication() ?: context
        val manager = app.getSystemService(MediaSessionManager::class.java) ?: return null
        val found = runCatching { manager.getActiveSessions(null) }.getOrNull()?.firstOrNull { it.packageName == PACKAGE } ?: return null
        found.registerCallback(callback, Handler(Looper.getMainLooper()))
        controller = found
        return found
    }

    private fun resources(context: Context): Resources? = resources
        ?: runCatching { context.packageManager.getResourcesForApplication(PACKAGE) }.getOrNull()?.also { resources = it }

    private fun iconName(context: Context, id: Int): String = iconNames.getOrPut(id) {
        runCatching { resources(context)?.getResourceEntryName(id) }.getOrNull().orEmpty()
    }
}

/** How the player goes through its queue, in the order the mode button steps through. */
internal enum class PlayMode { ORDER, REPEAT, REPEAT_ONE, SHUFFLE, SMART_SHUFFLE }

/** What Spotify's session says now, with the custom actions that change it. */
internal class SpotifyState(
    val like: PlaybackState.CustomAction?,
    val liked: Boolean,
    private val shuffle: PlaybackState.CustomAction?,
    private val shuffleMode: Shuffle,
    private val repeat: PlaybackState.CustomAction?,
    private val repeatMode: Repeat
) {
    enum class Shuffle { OFF, ON, SMART }
    enum class Repeat { OFF, ALL, ONE }

    val mode = when {
        shuffleMode == Shuffle.SMART -> PlayMode.SMART_SHUFFLE
        shuffleMode == Shuffle.ON -> PlayMode.SHUFFLE
        repeatMode == Repeat.ONE -> PlayMode.REPEAT_ONE
        repeatMode == Repeat.ALL -> PlayMode.REPEAT
        else -> PlayMode.ORDER
    }
    /** The action whose icon shows [mode]. */
    val modeAction = if (shuffleMode != Shuffle.OFF) shuffle else repeat ?: shuffle
    val modeName: String get() = (modeAction?.name ?: mode.name).toString()

    /**
     * On to the next [mode]. Spotify's toggles cycle on their own (shuffle: off, on, smart; repeat:
     * off, all, one), so each step is one toggle, except leaving "repeat one" for shuffle.
     */
    fun next() {
        if (shuffleMode == Shuffle.OFF) repeat?.let(SpotifySession::send)
        if (shuffleMode != Shuffle.OFF || repeatMode == Repeat.ONE) shuffle?.let(SpotifySession::send)
    }
}
