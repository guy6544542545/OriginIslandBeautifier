package zrx.zeroxware.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.readable

/**
 * Glass for the rest of a notification row, switched part by part: system apps' own icons on a
 * glass plate; avatars (conversation and sender pictures, and the large icon vivo shows in the app
 * icon's place) and media previews (big pictures, thumbnails, images in messages) monochrome and
 * see-through. A row is decorated whenever it is set up or updated: an update reuses its views
 * (messaging rows even recycle their message groups), which come back in colour otherwise. The
 * settings ask for a SystemUI restart, so they are read once.
 */
internal object NotificationRowGlass {
    private const val CONTENT_VIEW = "com.android.systemui.statusbar.notification.row.NotificationContentView"
    private const val ROW = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow"
    private const val IMAGE_MESSAGE = "com.android.internal.widget.MessagingImageMessage"
    private val AVATARS = setOf("conversation_icon", "conversation_face_top", "conversation_face_bottom", "message_icon", "left_icon")
    private val PREVIEWS = setOf("right_icon", "big_picture")
    /** Opacity of see-through avatars and previews: the row's glass shows through them. */
    private const val SEE_THROUGH = 150

    /**
     * Monochrome and see-through: the row's glass shows through a grey picture. Done as the view's
     * layer paint, because pictures like big_picture draw their bitmap themselves and ignore the
     * image alpha and colour filter.
     */
    private val monochrome = Paint().apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        alpha = SEE_THROUGH
    }

    /** The parts of a row that go on glass. */
    class Parts(val system: Boolean, val avatars: Boolean, val previews: Boolean) {
        val any get() = system || avatars || previews
    }

    @Volatile private var parts: Parts? = null
    private val systemApps = ConcurrentHashMap<String, Boolean>()

    fun parts(context: Context): Parts = parts ?: run {
        fun on(key: String) = Settings.Global.getInt(context.contentResolver, key, 0) == 1
        Parts(on(Keys.GLASS_NOTIF_SYSTEM), on(Keys.GLASS_NOTIF_AVATARS), on(Keys.GLASS_NOTIF_MEDIA)).also { parts = it }
    }

    /**
     * Each layout of a row (collapsed, expanded, heads-up) is decorated when it is set, and all of
     * them again after every update of the row (`ExpandableNotificationRow.onNotificationUpdated`).
     */
    fun install(loader: ClassLoader) {
        val content = HookDiagnostics.findClass(CONTENT_VIEW, false, loader, NotificationGlassHook.FEATURE)
        val sbn = runCatching { content.getField("mSbn") }.getOrNull()
        fun decorateLayout(layout: Any, child: View) = decorateLayout(child, sbn?.get(layout) as? StatusBarNotification)
        val set = object : DiagnosticHook(owner = NotificationGlassHook.FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                decorateLayout(param.thisObject, param.args.firstOrNull() as? View ?: return)
            }
        }
        listOf("setContractedChild", "setExpandedChild", "setHeadsUpChild").forEach { HookBridge.hookAllMethods(content, it, set) }
        val children = listOf("getContractedChild", "getExpandedChild", "getHeadsUpChild")
            .mapNotNull { runCatching { content.getMethod(it) }.getOrNull() }
        val row = HookDiagnostics.findClass(ROW, false, loader, NotificationGlassHook.FEATURE)
        val layouts = listOf("mPrivateLayout", "mPublicLayout").mapNotNull { runCatching { row.getField(it) }.getOrNull() }
        if (children.size != 3 || layouts.isEmpty()) {
            HookDiagnostics.event(NotificationGlassHook.FEATURE, "UNSUPPORTED_SIGNATURE", "row layouts: ${children.size} children, ${layouts.size} layouts")
            return
        }
        val updates = HookBridge.hookAllMethods(row, "onNotificationUpdated", object : DiagnosticHook(owner = NotificationGlassHook.FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                layouts.mapNotNull { it.get(param.thisObject) }.forEach { layout ->
                    children.forEach { getter -> (getter.invoke(layout) as? View)?.let { decorateLayout(layout, it) } }
                }
            }
        })
        HookDiagnostics.applied(NotificationGlassHook.FEATURE, "row updates hooked: ${updates.size}")
    }

    private fun decorateLayout(child: View, sbn: StatusBarNotification?) {
        val parts = parts(child.context)
        if (!parts.any) return
        val system = sbn?.packageName?.let { isSystem(child.context, it) } ?: false
        decorate(child, parts, system, picture = !system && sbn?.notification?.getLargeIcon() != null)
    }

    /**
     * [picture]: the row has a large icon, which vivo shows in the app icon's place ("icon") with
     * the app as a small badge, so there "icon" is an avatar, not the app.
     */
    private fun decorate(view: View, parts: Parts, system: Boolean, picture: Boolean) {
        if (view is ImageView) {
            // Ids of 0x7f belong to the posting app's own layout.
            val foreign = view.id != View.NO_ID && view.id ushr 24 != 0x7f
            val name = if (foreign) runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull() else null
            when {
                name == "icon" && system && parts.system -> systemIcon(view)
                (name in AVATARS || (name == "icon" && picture)) && parts.avatars -> seeThrough(view)
                (name in PREVIEWS || view.javaClass.name == IMAGE_MESSAGE) && parts.previews -> seeThrough(view)
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) decorate(view.getChildAt(i), parts, system, picture)
    }

    private fun seeThrough(view: ImageView) {
        if (view.layerType != View.LAYER_TYPE_HARDWARE) view.setLayerType(View.LAYER_TYPE_HARDWARE, monochrome)
        HookDiagnostics.applied(NotificationGlassHook.FEATURE, "row picture monochrome see-through")
    }

    /** A system app's own icon on a glass plate like the app icons. */
    private fun systemIcon(view: ImageView) {
        val drawable = view.drawable ?: return
        if ((drawable as? BitmapDrawable)?.bitmap?.let(NotificationGlassHook::isOurs) == true) return
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: view.width.takeIf { it > 0 } ?: return
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: width
        val glass = ThemedIcons.renderGlassKeep(view.context, pictureOf(drawable, width, height) ?: return)
        if (glass == null) {
            view.imageAlpha = SEE_THROUGH
            return
        }
        NotificationGlassHook.own(glass)
        view.setImageBitmap(glass)
        HookDiagnostics.applied(NotificationGlassHook.FEATURE, "system icon on glass")
    }

    private fun pictureOf(drawable: Drawable, width: Int, height: Int): Bitmap? {
        // A hardware bitmap cannot be drawn on a software canvas: it is copied out first.
        val hardware = (drawable as? BitmapDrawable)?.bitmap?.takeIf { it.config == Bitmap.Config.HARDWARE }
        if (hardware != null) return hardware.readable()?.let {
            if (it.width == width && it.height == height) it else Bitmap.createScaledBitmap(it, width, height, true)
        }
        val bounds = drawable.copyBounds()
        return IconArt.rasterize(drawable, width, height).also { drawable.bounds = bounds }
    }

    private fun isSystem(context: Context, pkg: String): Boolean = systemApps.getOrPut(pkg) {
        runCatching { context.packageManager.getApplicationInfo(pkg, 0).isSystem }.getOrDefault(false)
    }
}
