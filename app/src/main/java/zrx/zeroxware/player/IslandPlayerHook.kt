package zrx.zeroxware.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.Collections
import java.util.WeakHashMap
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.VivoPlugin
import zrx.zeroxware.core.requireField
import zrx.zeroxware.island.IslandGlass
import zrx.zeroxware.island.IslandPlayerExtras
import android.view.MotionEvent

/**
 * Spotify in vivo's Origin player. The player is musicwidgetmix's MusicControlPanelView
 * ([WidgetPanel]), inflated from a package context of com.vivo.musicwidgetmix: by SystemUI for the
 * lock screen, by vivo's plugin in its own com.vivo.systemuiplugin:island process for the island,
 * and by musicwidgetmix itself for the full player (its MusicCard window). The control center has
 * a copy of its own ([MixCardPanel]). Its controls talk to the musicwidgetmix service, which has no
 * like for Spotify and no shuffle at all; both come from Spotify's own media session instead
 * ([SpotifySession]).
 *
 * - Likes: the heart shows and toggles the "add to / remove from collection" action.
 * - Playback mode (island and the full player of the control center): the app icon becomes the
 *   current mode, and a tap moves on to the next one ([PlayMode]).
 */
object IslandPlayerHook {
    private const val FEATURE = "IslandPlayerHook"
    private val MANAGERS = listOf(
        "com.vivo.island.music.RemoteMusicManager",
        "com.vivo.systemuiplugin.keyguard.legacy.keyguard.presenter.remotewidget.KeyguardMusicWidgetManager"
    )
    private val WHITE = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)

    private val hookedClasses = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val panels = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    /** Hearts kept white, so vivo's colour changes on them are undone. */
    private val whitened = Collections.newSetFromMap(WeakHashMap<ImageView, Boolean>())
    @Volatile private var widgetPanel: WidgetPanel? = null
    private var watching = false
    private var refreshing = false
    /** The heart is being set from here: its setter's hook leaves the value alone. */
    private var forcing = false

    /** SystemUI: the lock screen card, from vivo's plugin once SystemUI loads it. */
    fun install() = VivoPlugin.onLoaded(::hookManagers)

    /** The island card lives in the plugin's own process (com.vivo.systemuiplugin:island). */
    fun installIsland(loader: ClassLoader) = hookManagers(loader)

    /** com.vivo.musicwidgetmix: the full player, the panel class loaded by the app itself. */
    fun installMusicCard(loader: ClassLoader) = hookWidgetPanel(loader, fullPlayer = true)

    /** SystemUI: the control center card and the Origin player it opens. */
    fun installMixCard() = ClassWatcher.watch(MixCardPanel.VIEW, null, ::hookMixPanel)

    private fun hookManagers(loader: ClassLoader) {
        for (name in MANAGERS) {
            val type = VivoPlugin.find(loader, name) ?: continue
            if (!isNew(type)) continue
            val widgetContext = runCatching { type.requireField("mWidgetContext") }.getOrNull() ?: continue
            HookBridge.hookAllMethods(type, "init", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    val context = widgetContext.get(param.thisObject) as? Context ?: return
                    hookWidgetPanel(context.classLoader, fullPlayer = false)
                }
            })
        }
    }

    private fun isNew(type: Class<*>) = synchronized(hookedClasses) { hookedClasses.add(type) }

    private fun hookWidgetPanel(loader: ClassLoader, fullPlayer: Boolean) {
        val panel = HookDiagnostics.findClass(WidgetPanel.VIEW, false, loader)
        if (!isNew(panel)) return
        val base = HookDiagnostics.findClass(WidgetPanel.BASE, false, loader)
        val item = HookDiagnostics.findClass(WidgetPanel.ITEM, false, loader)
        widgetPanel = WidgetPanel(base, item, fullPlayer)
        keepHeartWhite(loader, item)
        val refresh = refreshAfter()
        HookBridge.hookAllMethods(base, "setMusicAppInfo", refresh)
        HookBridge.hookAllMethods(base, "dispatchTouchEvent", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                val ev = param.args.firstOrNull() as? MotionEvent ?: return
                IslandPlayerExtras.onPanelTouch(v, ev)
            }
        })
        HookBridge.hookAllMethods(panel, "setPanelStyle", refresh)
        HookBridge.hookAllMethods(panel, "setIsPlaying", refresh)
        HookBridge.hookAllMethods(panel, "setFavorite", showSpotifysLike())
        HookBridge.hookAllMethods(panel, "isFavoriteEnable", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (likeActive(param.thisObject as View)) param.result = true
            }
        })
        HookBridge.hookAllMethods(panel, "onFavoriteItemClick", insteadOfClick(::likeActive, ::toggleLike))
        HookBridge.hookAllMethods(panel, "onMediaItemClick", insteadOfClick(::modeActive, ::nextMode))
                val vivoSeekClasses = arrayOf(
            "com.originui.widget.vgearseekbar.VSeekbarColorEffect",
            "com.originui.widget.vgearseekbar.VTickProgressBar",
            "com.vivo.musicwidgetmix.view.nano.MusicWidgetProgressBar"
        )
        for (clsName in vivoSeekClasses) {
            val cls = runCatching { loader.loadClass(clsName) }.getOrNull() ?: continue
            if (!isNew(cls)) continue
            HookBridge.hookAllMethods(cls, "onDraw", object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val v = param.thisObject as? View ?: return
                    val c = param.args.firstOrNull() as? Canvas ?: return
                    if (IslandPlayerExtras.onSeekBarDraw(v, c)) {
                        param.result = null
                    }
                }
            })
        }
        runCatching {
            val seekCls = loader.loadClass("com.vivo.musicwidgetmix.view.MusicSeekBar")
            if (isNew(seekCls)) {
                HookBridge.hookAllMethods(seekCls, "setProgress", object : DiagnosticHook() {
                    override fun afterSafe(param: MethodHookParam) {
                        val sb = param.thisObject as? SeekBar ?: return
                        IslandPlayerExtras.attachFromSeekBar(sb)
                    }
                })
            }
        }
        HookDiagnostics.applied(FEATURE, "player hooks installed")
    }

    private fun hookMixPanel(panel: Class<*>) {
        HookBridge.hookAllMethods(panel, "setMusicAppInfo", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                (param.args.firstOrNull() as? String)?.let { MixCardPanel.setApp(param.thisObject as View, it) }
            }

            override fun afterSafe(param: MethodHookParam) = refresh(param.thisObject as View)
        })
        HookBridge.hookAllMethods(panel, "setIsPlaying", refreshAfter())
        HookBridge.hookAllMethods(panel, "setFavorite", showSpotifysLike())
        HookBridge.hookAllMethods(panel, "onClick", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val view = param.thisObject as View
                val clicked = param.args.firstOrNull() as? View ?: return
                val action = when {
                    clicked === MixCardPanel.heart(view) && likeActive(view) -> ::toggleLike
                    clicked === MixCardPanel.modeItem(view) && modeActive(view) -> ::nextMode
                    else -> return
                }
                param.result = null
                action(view)
            }
        })
        HookDiagnostics.applied(FEATURE, "control center player hooks installed")
    }

    private fun refreshAfter() = object : DiagnosticHook() {
        override fun afterSafe(param: MethodHookParam) = refresh(param.thisObject as View)
    }

    /** vivo's `setFavorite` with Spotify's own like, on a white heart. */
    private fun showSpotifysLike() = object : DiagnosticHook() {
        override fun beforeSafe(param: MethodHookParam) {
            val view = param.thisObject as View
            if (!forcing && likeActive(view)) {
                if (isYandex(view)) param.args[0] = IslandPlayerExtras.isYandexLiked(view.context)
                else SpotifySession.state(view.context)?.let { param.args[0] = it.liked }
            }
        }

        override fun afterSafe(param: MethodHookParam) {
            val view = param.thisObject as View
            if (!likeActive(view)) return
            kindOf(view)?.wakeHeart(view)
            if (isSpotify(view)) whiteHeart(view, true) else whiteHeart(view, false)
        }
    }

    private fun insteadOfClick(active: (View) -> Boolean, action: (View) -> Unit) = object : DiagnosticHook() {
        override fun beforeSafe(param: MethodHookParam) {
            val view = param.thisObject as View
            if (!active(view)) return
            param.result = null
            action(view)
        }
    }

    private fun kindOf(view: View): PlayerPanel? = if (view.javaClass.name == MixCardPanel.VIEW) MixCardPanel else widgetPanel

    private fun isSpotify(view: View) = kindOf(view)?.app(view) == SpotifySession.PACKAGE

    private fun isYandex(view: View) = kindOf(view)?.app(view)?.contains("yandex", ignoreCase = true) == true

    private fun yandexLikeActive(view: View) = isYandex(view) && (SettingCache.on(IslandPlayerExtras.SETTING_YM_LIKE) || SettingCache.on(Keys.ISLAND_LIKE))

    private fun likeActive(view: View) = (isSpotify(view) && SettingCache.on(Keys.ISLAND_LIKE)) || yandexLikeActive(view)

    private fun modeActive(view: View) =
        isSpotify(view) && kindOf(view)?.hasModes(view) == true && SettingCache.on(Keys.ISLAND_PLAYBACK_MODE)

    private fun toggleLike(view: View) {
        if (yandexLikeActive(view)) {
            val next = IslandPlayerExtras.toggleYandexLike(view.context)
            forcing = true
            try { kindOf(view)?.setFavorite(view, next) } finally { forcing = false }
            whiteHeart(view, false)
            HookDiagnostics.applied(FEATURE, "Yandex Music like toggled")
            return
        }
        val state = SpotifySession.state(view.context) ?: return
        SpotifySession.send(state.like ?: return)
        setFavorite(view, !state.liked)
        HookDiagnostics.applied(FEATURE, "Spotify like toggled")
    }

    private fun nextMode(view: View) {
        val state = SpotifySession.state(view.context) ?: return
        state.next()
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        HookDiagnostics.applied(FEATURE, "playback mode switched from ${state.mode}")
    }

    private fun refresh(view: View) {
        if (refreshing) return
        synchronized(panels) { panels.add(view) }
        watch()
        IslandGlass.attachFromPanel(view)
        IslandPlayerExtras.attachFromPanel(view)
        if (!isSpotify(view)) {
            runCatching { whiteHeart(view, false) }
            if (yandexLikeActive(view)) {
                refreshing = true
                try {
                    forcing = true
                    try { kindOf(view)?.setFavorite(view, IslandPlayerExtras.isYandexLiked(view.context)) } finally { forcing = false }
                } finally { refreshing = false }
            }
            return
        }
        val like = likeActive(view)
        val mode = modeActive(view)
        if (!like && !mode) return
        val state = SpotifySession.state(view.context) ?: return
        refreshing = true
        try {
            if (like) setFavorite(view, state.liked)
            if (mode) showMode(view, state)
        } finally {
            refreshing = false
        }
    }

    /** The current mode in place of the app icon. */
    private fun showMode(view: View, state: SpotifyState) {
        val panel = kindOf(view) ?: return
        val image = panel.modeImage(view) ?: return
        val previous = panel.previousImage(view)
        if (previous != null) matchSlot(image, previous)
        SpotifySession.modeIcon(view.context, state, previous?.drawable)?.let(image::setImageBitmap)
        panel.modeItem(view)?.contentDescription = state.modeName
    }

    /** The app icon's slot is laid out for a picture of its own: it takes the size and scaling of the control next to it. */
    private fun matchSlot(image: ImageView, reference: ImageView) {
        if (image.scaleType != reference.scaleType) image.scaleType = reference.scaleType
        val own = image.layoutParams ?: return
        val other = reference.layoutParams ?: return
        if (own.width == other.width && own.height == other.height) return
        own.width = other.width
        own.height = other.height
        image.layoutParams = own
    }

    private fun setFavorite(view: View, liked: Boolean) {
        forcing = true
        try {
            kindOf(view)?.setFavorite(view, liked)
        } finally {
            forcing = false
        }
        whiteHeart(view, true)
    }

    /** vivo's liked heart is red; for Spotify it is white like the other controls. */
    private fun whiteHeart(view: View, white: Boolean) {
        val image = kindOf(view)?.heartImage(view) ?: return
        if (white) whitened.add(image) else whitened.remove(image)
        // vivo sets a filter of its own on some cards: ours is told apart by identity.
        if (white && image.colorFilter !== WHITE) image.colorFilter = WHITE
        else if (!white && image.colorFilter === WHITE) image.clearColorFilter()
    }

    /**
     * A like animates the heart's colour to vivo's red: a 167 ms animator sets a colour filter on
     * the item's image every frame, and the item's background setters tint it too. After each of
     * them a heart kept white gets its white filter back, so the animation never shows red.
     */
    private fun keepHeartWhite(loader: ClassLoader, item: Class<*>) {
        val image = item.requireField("mItemIv")
        fun restore(owner: Any?) {
            val view = owner?.let(image::get) as? ImageView ?: return
            if (view in whitened && view.colorFilter !== WHITE) view.colorFilter = WHITE
        }
        val restoreAfter = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) = restore(param.thisObject)
        }
        HookBridge.hookAllMethods(item, "setImageBackground", restoreAfter)
        HookBridge.hookAllMethods(item, "setImageBackgroundNoneAnimator", restoreAfter)
        runCatching {
            val update = loader.loadClass("${WidgetPanel.ITEM}\$a")
            val outer = update.declaredFields.first { item.isAssignableFrom(it.type) }.apply { isAccessible = true }
            HookBridge.hookAllMethods(update, "onAnimationUpdate", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) = restore(outer.get(param.thisObject))
            })
        }.onFailure { HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "heart colour animator: $it") }
    }

    /** Keeps the panels on screen up to date with Spotify and with the two switches. */
    private fun watch() {
        if (watching) return
        SpotifySession.onChange = { attached().forEach(::refresh) }
        // vivo restyles the panel, its app icon and heart, and the hooks apply to that.
        watching = SettingCache.onChange(Keys.ISLAND_LIKE, Keys.ISLAND_PLAYBACK_MODE) {
            synchronized(panels) { panels.toList() }.forEach { kindOf(it)?.restyle(it) }
        }
    }

    private fun attached() = synchronized(panels) { panels.toList() }.filter { it.isAttachedToWindow }
}
