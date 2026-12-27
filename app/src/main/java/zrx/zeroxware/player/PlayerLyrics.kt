package zrx.zeroxware.player
import zrx.zeroxware.island.IslandKaraoke
import zrx.zeroxware.core.SettingCache

import android.media.MediaMetadata
import android.media.session.MediaController
import android.os.Binder
import android.os.Handler
import android.os.IInterface
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.allFields
import zrx.zeroxware.core.diagnosticMethod

/**
 * Lyrics for Spotify, Tidal and AIMP in vivo's Origin player (com.vivo.musicwidgetmix 17.0.9.x, 17.0.10.x and 17.0.12.x).
 *
 * Spotify is on vivo's `framework_support_list`, so it gets CorporationMsController; other apps
 * without a vivo SDK get MediaSessionController. Both only read the media session: their supported
 * events ([SUPPORTED_EVENTS]) never have the lyrics bit and their music id ([MUSIC_ID]) stays empty,
 * so the player says "No lyrics provided", and none of the three publishes lyrics in its session.
 * Here the controller of such a session claims lyrics and an id per track; the synced text comes
 * from the open LRCLIB database ([Lrclib]: title, artist, album, length) and goes to the music
 * service the way vivo's own controllers send theirs: an `LrcUpdateEvent` to
 * `MusicWidgetMixService.onEvent`, which hands it to every player (full player, lock screen,
 * island) as EVENT_LRC_PATH_CHANGED. A player matches lyrics to the track by the music id.
 */
object PlayerLyrics {
    private const val FEATURE = "PlayerLyrics"
    private const val SERVICE = "com.vivo.musicwidgetmix.service.MusicWidgetMixService"
    private const val SONG_EVENT = "com.vivo.musicwidgetmix.event.SongInfoChangeEvent"
    private const val LRC_EVENT = "com.vivo.musicwidgetmix.event.LrcUpdateEvent"
    /**
     * Controllers that only read a media session (CorporationMsController for
     * `framework_support_list`, Spotify among them, and MediaSessionController for the rest), per
     * musicwidgetmix generation: 17.0.9.1-17.0.9.6 (`n0`, `z2` under `c3`), 17.0.10.2 (`o0`, `b3`
     * under `e3`) and 17.0.12.2 (`p0`, `c3` under `f3`; firmware 17.1.13.26). The names of one
     * generation are other classes in the next, so a set is taken only when both its classes hold
     * a MediaController and share their base.
     */
    private val SESSION_CONTROLLERS = listOf(
        listOf("com.vivo.musicwidgetmix.controller.p0", "com.vivo.musicwidgetmix.controller.c3"),
        listOf("com.vivo.musicwidgetmix.controller.o0", "com.vivo.musicwidgetmix.controller.b3"),
        listOf("com.vivo.musicwidgetmix.controller.n0", "com.vivo.musicwidgetmix.controller.z2")
    )
    private const val SUPPORTED_EVENTS = "u"
    private const val MUSIC_ID = "p"
    /** The player shows lyrics only when the controller's supported events have this bit. */
    private const val SUPPORTS_LYRICS = 8
    /** The apps lyrics are looked up for. */
    private val APPS = setOf("com.spotify.music", "com.aspiro.tidal", "com.aimp.player")

    /**
     * A track change reaches the players right after the service asks for the id; lyrics that come
     * before the player has taken the new id are dropped by it, so they wait at least this long.
     */
    private const val SETTLE_MS = 400L
    /** After a player registers, the service sends it the track 300 ms later; lyrics follow that. */
    private const val REGISTER_RESEND_MS = 700L

    private class Hooks(
        /** Session controller class -> its MediaController field. */
        val sessions: Map<Class<*>, Field>,
        val serviceController: Field,
        val deliver: Method,
        val event: Constructor<*>
    )

    @Volatile private var hooks: Hooks? = null
    @Volatile private var service: WeakReference<Any>? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "ZeroXWare-lyrics").apply { isDaemon = true } }
    private val lock = Any()
    /** The last track of a lyrics app the service asked about, with the controller that asked. */
    private var current: LyricsTrack? = null
    private var currentOwner = 0
    private val pending = HashSet<String>()
    /** Track id -> LRC ("" when LRCLIB has none). Network failures are not kept. */
    private val found = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 40
    }

    fun install(loader: ClassLoader) {
        val found = SESSION_CONTROLLERS.map { names ->
            names.mapNotNull { name ->
                val type = runCatching { Class.forName(name, false, loader) }.getOrNull() ?: return@mapNotNull null
                val field = type.declaredFields.firstOrNull { it.type == MediaController::class.java } ?: return@mapNotNull null
                type to field.apply { isAccessible = true }
            }.toMap().takeIf { set -> set.isNotEmpty() && set.keys.map { it.superclass }.distinct().size == 1 }
        }
        // A whole generation first; one controller of a generation still serves the apps it takes.
        val sessions = found.firstOrNull { it != null && it.size == SESSION_CONTROLLERS.first().size } ?: found.firstNotNullOfOrNull { it }
        if (sessions != null && sessions.size < SESSION_CONTROLLERS.first().size) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "only ${sessions.keys.map { it.name }} of ${SESSION_CONTROLLERS.flatten()}")
        }
        val base = sessions?.keys?.first()?.superclass
        if (sessions == null || base == null) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "no session controllers among ${SESSION_CONTROLLERS.flatten()}")
            return
        }
        val serviceType = HookDiagnostics.findClass(SERVICE, false, loader)
        // The current controller is a field of the service's base class.
        val serviceController = serviceType.allFields().firstOrNull { it.type == base }
        if (serviceController == null) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "no service field of ${base.name}")
            return
        }
        val supported = base.diagnosticMethod(SUPPORTED_EVENTS)
        val musicId = base.diagnosticMethod(MUSIC_ID)
        if (supported.returnType != Int::class.javaPrimitiveType || musicId.returnType != String::class.java) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$supported / $musicId")
            return
        }
        val lrcEvent = HookDiagnostics.findClass(LRC_EVENT, false, loader)
        val songEvent = HookDiagnostics.findClass(SONG_EVENT, false, loader)
        serviceController.isAccessible = true
        hooks = Hooks(sessions, serviceController, serviceType.getMethod("onEvent", lrcEvent),
            lrcEvent.getConstructor(String::class.java, String::class.java))

        HookBridge.hookMethod(supported, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (active(param.thisObject)) param.result = (param.result as Int) or SUPPORTS_LYRICS
            }
        })
        HookBridge.hookMethod(musicId, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val owner = param.thisObject
                if (!active(owner)) return
                val track = track(owner) ?: return
                if ((param.result as? String).isNullOrEmpty()) param.result = track.id
                request(owner, track)
            }
        })
        val capture = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val target = param.thisObject
                if (service?.get() !== target) service = WeakReference(target)
                if (registerHooked.compareAndSet(false, true)) hookRegister(target)
            }
        }
        HookBridge.hookAllMethods(serviceType, "onCreate", capture)
        HookBridge.hookMethod(serviceType.diagnosticMethod("onEvent", songEvent), capture)
        HookDiagnostics.applied(FEATURE, "player lyrics hooks installed")
    }

    private val registerHooked = AtomicBoolean(false)

    /**
     * A player that registers later (the full player opened after the track began) never got the
     * lyrics: the service sends a new listener the track, not the lyrics. The service's binder (a
     * field set when it is created; R8 left no inner class list) has one method shaped
     * (List of events, listener): the register.
     */
    private fun hookRegister(target: Any) {
        val binders = target.javaClass.allFields()
            .filter { Binder::class.java.isAssignableFrom(it.type) }
            .mapNotNull { field -> runCatching {
                field.isAccessible = true
                field.get(target)
            }.getOrNull() }
            .map { it.javaClass }
            .distinct().toList()
        val register = binders.flatMap { it.declaredMethods.asList() }
            .filter { method ->
                val types = method.parameterTypes
                types.size == 2 && types[0] == List::class.java && IInterface::class.java.isAssignableFrom(types[1])
            }
        if (register.size != 1) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "listener register methods: ${register.size}")
            return
        }
        HookBridge.hookMethod(register[0], object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                main.postDelayed(::resend, REGISTER_RESEND_MS)
            }
        })
    }

    private fun session(owner: Any?): MediaController? =
        owner?.let { hooks?.sessions?.get(it.javaClass)?.get(it) } as? MediaController

    private fun active(owner: Any?): Boolean {
        val pkg = session(owner)?.packageName ?: return false
        return pkg in APPS && SettingCache.on(Keys.PLAYER_LYRICS)
    }

    private fun track(owner: Any): LyricsTrack? {
        val meta = session(owner)?.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        if (title.isEmpty()) return null
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val media = meta.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.trim().orEmpty()
        // vivo passes the music id to its usage statistics; AIMP's media id can be a file path.
        val id = "zrx-lyrics:" + Integer.toHexString("$media\n$title\n$artist\n$album".hashCode())
        return LyricsTrack(id, title, artist, album, meta.getLong(MediaMetadata.METADATA_KEY_DURATION))
    }

    private fun request(owner: Any, track: LyricsTrack) {
        val asked = SystemClock.uptimeMillis()
        val ownerId = System.identityHashCode(owner)
        synchronized(lock) {
            // The service resets its lyrics when the app changes: a new controller gets them again.
            if (current?.id == track.id && currentOwner == ownerId) return
            current = track
            currentOwner = ownerId
            found[track.id]?.let { lrc ->
                main.postDelayed({ deliver(track.id, lrc) }, SETTLE_MS)
                return
            }
            if (!pending.add(track.id)) return
        }
        worker.execute {
            val lrc = HookDiagnostics.attempt(FEATURE, "lyrics lookup") { Lrclib.synced(track) }
            synchronized(lock) {
                pending.remove(track.id)
                if (lrc != null) found[track.id] = lrc
            }
            Log.i("ZeroXWare", "lyrics ${if (lrc == null) "lookup failed" else "${lrc.lines().size} lines"} for ${track.id}")
            val wait = SETTLE_MS - (SystemClock.uptimeMillis() - asked)
            main.postDelayed({ deliver(track.id, lrc.orEmpty()) }, wait.coerceAtLeast(0))
        }
    }

    private fun resend() {
        val track = synchronized(lock) { current } ?: return
        val lrc = synchronized(lock) { found[track.id] } ?: return
        deliver(track.id, lrc)
    }

    /** Only while the service still plays that track with a session controller of a lyrics app. */
    private fun deliver(id: String, lrc: String) {
        val h = hooks ?: return
        val target = service?.get() ?: return HookDiagnostics.event(FEATURE, "NOT_APPLIED", "music service not seen yet")
        val owner = h.serviceController.get(target)
        if (!active(owner) || track(owner!!)?.id != id) return
        h.deliver.invoke(target, h.event.newInstance(lrc, id))
        HookDiagnostics.applied(FEATURE, if (lrc.isEmpty()) "no lyrics sent" else "lyrics sent")
    }
}
