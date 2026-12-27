package zrx.zeroxware.player

import android.view.View
import android.widget.ImageView
import java.util.Collections
import java.util.WeakHashMap
import zrx.zeroxware.core.requireField

/** What [IslandPlayerHook] needs of vivo's Origin player panel; vivo ships two copies of it. */
internal interface PlayerPanel {
    /** The package whose track [panel] shows. */
    fun app(panel: View): String?

    /** Whether [panel] has a playback mode button: not on the lock screen, whose card keeps its source switch. */
    fun hasModes(panel: View): Boolean

    fun heartImage(panel: View): ImageView?

    /** A heart vivo has faded, as for an app without likes, at full strength. */
    fun wakeHeart(panel: View)

    /** The app icon's button, which becomes the playback mode. */
    fun modeItem(panel: View): View?
    fun modeImage(panel: View): ImageView?

    /** The previous track button's picture, next to the mode's. */
    fun previousImage(panel: View): ImageView?

    /** Has vivo set [panel] up again, its app icon and heart included. */
    fun restyle(panel: View)

    /** The view [name] of [parent] in the panel's [app]. */
    fun child(parent: View, name: String, app: String): View? {
        val id = parent.resources.getIdentifier(name, "id", app)
        return if (id == 0) null else parent.findViewById(id)
    }

    fun setFavorite(panel: View, liked: Boolean) {
        runCatching { panel.javaClass.getMethod("setFavorite", Boolean::class.javaPrimitiveType).invoke(panel, liked) }
        wakeHeart(panel)
    }
}

/**
 * musicwidgetmix's `MusicControlPanelView`: the island and lock screen cards and the full player.
 * [everywhere]: this process is the full player's, where every panel has modes whatever its type.
 */
internal class WidgetPanel(base: Class<*>, item: Class<*>, private val everywhere: Boolean) : PlayerPanel {
    private val viewType = base.requireField("viewType")
    private val pkgName = base.requireField("pkgName")
    private val media = base.requireField("mMediaItemView")
    private val favorite = base.requireField("mFavoriteItemView")
    private val favoriteAlpha = base.requireField("mFavoriteAlpha")
    private val itemImage = item.requireField("mItemIv")

    override fun app(panel: View) = runCatching { pkgName.get(panel) as? String }.getOrNull()

    override fun hasModes(panel: View) = everywhere || viewType.getInt(panel) == ISLAND_VIEW

    override fun heartImage(panel: View) = favorite.get(panel)?.let(itemImage::get) as? ImageView

    override fun wakeHeart(panel: View) {
        favoriteAlpha.setFloat(panel, 1f)
        (favorite.get(panel) as? View)?.alpha = 1f
    }

    override fun modeItem(panel: View) = media.get(panel) as? View

    override fun modeImage(panel: View) = modeItem(panel)?.let(itemImage::get) as? ImageView

    override fun previousImage(panel: View) =
        child(panel, "menu_prev", PACKAGE)?.let { child(it, "iv_menu_item", PACKAGE) } as? ImageView

    override fun restyle(panel: View) {
        runCatching { panel.javaClass.getMethod("setPanelStyle").invoke(panel) }
    }

    companion object {
        const val VIEW = "com.vivo.musicwidgetmix.view.MusicControlPanelView"
        const val BASE = "com.vivo.musicwidgetmix.view.BaseMusicControlPanelView"
        const val ITEM = "com.vivo.musicwidgetmix.view.BaseMenuItemView"
        private const val PACKAGE = "com.vivo.musicwidgetmix"
        private const val ISLAND_VIEW = 5
    }
}

/**
 * The control center's player: musicmixcard's own, obfuscated copy of the panel. Only its public
 * setters keep their names; its buttons are found by their view ids.
 */
internal object MixCardPanel : PlayerPanel {
    const val VIEW = "com.vivo.musicmixcard.view.MusicControlPanelView"
    private const val PACKAGE = "com.vivo.musicmixcard"
    /** The app each panel was last given (`setMusicAppInfo`): its own field for it is obfuscated. */
    private val apps = Collections.synchronizedMap(WeakHashMap<View, String>())

    fun setApp(panel: View, app: String) {
        apps[panel] = app
    }

    fun heart(panel: View) = child(panel, "menu_favorite", PACKAGE)

    override fun app(panel: View) = apps[panel]

    override fun hasModes(panel: View) = true

    override fun heartImage(panel: View) = heart(panel)?.let(::image)

    override fun wakeHeart(panel: View) {
        heart(panel)?.alpha = 1f
    }

    override fun modeItem(panel: View) = child(panel, "menu_media", PACKAGE)

    override fun modeImage(panel: View) = modeItem(panel)?.let(::image)

    override fun previousImage(panel: View) = child(panel, "menu_prev", PACKAGE)?.let(::image)

    override fun restyle(panel: View) {
        runCatching { panel.javaClass.getMethod("setMusicAppInfo", String::class.java).invoke(panel, apps[panel]) }
    }

    private fun image(item: View) = child(item, "iv_menu_item", PACKAGE) as? ImageView
}
