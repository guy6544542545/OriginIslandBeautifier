package zrx.zeroxware.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.util.LruCache
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.requireField

/**
 * Glass in notifications. App icons come from vivo's
 * `NotificationImageUtil.getDefaultVivoThemeIcon(Context, String)` (status bar and rows) and are
 * redrawn as glass icons: a white glyph on glass (the Flux or iOS glyphs when the home screen has
 * them picked, else the themed one), or the app's own coloured icon on a glass plate while "keep
 * icons" is on. Like the icon page's glass ([IconLook.glassGlyph]), the glyph does not wait for
 * themed icons on the home screen, or the shade would be half colourful with default icons there.
 * The other parts of a row are [NotificationRowGlass]'s.
 */
object NotificationGlassHook {
    internal const val FEATURE = "NotificationGlassHook"
    private const val IMAGE_UTIL = "com.vivo.systemui.statusbar.utils.NotificationImageUtil"
    private const val REDRAW_HELPER = "com.vivo.systemui.statusbar.notification.NotificationIconRedrawHelper"
    private const val SUMMARY_RES = "vivo.summaryIconRes"
    private const val SUMMARY_BITMAP = "vivo.summaryIconResBitmap"
    /** Glyph key of summary pictures: matches no app, so the glyph comes from the picture itself. */
    private const val SUMMARY_GLYPH = "zeroxware.summary"
    private const val FALLBACK_SIZE = 144
    private const val CACHED = 48

    /** What app icons become; the settings ask for a SystemUI restart, so it is read once. */
    private enum class Mode {
        OFF,
        /** Glass under the app's own coloured icon ("keep icons"). */
        KEEP,
        /** A white glyph on glass. */
        GLYPH
    }

    @Volatile private var mode: Mode? = null
    private val cache = LruCache<String, Bitmap>(CACHED)
    /** The pictures and icons made here, not to be decorated again. */
    private val ours = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Any, Boolean>()))
    private val shownAsApps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    internal fun isOurs(picture: Any) = picture in ours
    internal fun own(picture: Any) { ours += picture }

    fun install(loader: ClassLoader) {
        val util = HookDiagnostics.findClass(IMAGE_UTIL, false, loader)
        HookBridge.hookAllMethods(util, "getDefaultVivoThemeIcon", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val original = (param.result as? Bitmap)?.takeUnless { it.isRecycled } ?: return
                val context = param.args.firstOrNull() as? Context ?: return
                val pkg = param.args.getOrNull(1) as? String ?: return
                val mode = mode(context)
                if (mode == Mode.OFF) return
                // A plugin without an icon of its own wears the icon of the app it belongs to.
                // vivo's icon of that app comes from calling the method again: this hook sits that
                // nested call out (a DiagnosticHook runs once per thread), so the glass is drawn
                // here, from the host's picture.
                val hosted = PluginHosts.of(context, pkg)?.let { host ->
                    val args = param.args.clone().also { it[1] = host }
                    runCatching { (param.method as Method).invoke(param.thisObject, *args) as? Bitmap }.getOrNull()
                        ?.takeUnless { it.isRecycled }?.let { host to it }
                }
                val (iconPkg, base) = hosted ?: (pkg to original)
                // The home screen's glyphs (Flux or iOS), null for the themed one.
                val style = if (mode == Mode.GLYPH) FluxIcons.GlassStyle.of(SettingCache.int(ThemedIcons.SETTING_GLASS_GLYPH, 0)) else null
                val key = "$iconPkg:${base.width}:${context.resources.configuration.uiMode}:$style"
                param.result = cached(key) { render(context, iconPkg, base, mode, style) } ?: return
                HookDiagnostics.applied(FEATURE, if (hosted != null) "plugin wears its host's icon: $pkg -> $iconPkg" else "status bar icon on glass")
            }
        })
        HookDiagnostics.guarded(FEATURE, "summary icons") { installSummaryIcons(loader) }
        HookDiagnostics.guarded(FEATURE, "plugin icons") { installPluginIcons(loader) }
        HookDiagnostics.guarded(FEATURE, "row parts") { NotificationRowGlass.install(loader) }
    }

    private inline fun cached(key: String, make: () -> Bitmap?): Bitmap? = cache.get(key) ?: make()?.also {
        cache.put(key, it)
        own(it)
    }

    /**
     * System apps (battery, USB, downloads) give their rows a picture of their own through
     * `vivo.summaryIconRes` / `vivo.summaryIconResBitmap`, which `createExpandIcon` turns into the
     * row's icon without the vivo theme icon. The status bar gets the same picture in
     * `setRedrawStyleIcon`, which hands it to the StatusBarIconView directly: while it runs, the
     * icon it sets goes on glass too.
     */
    private fun installSummaryIcons(loader: ClassLoader) {
        val helper = HookDiagnostics.findClass(REDRAW_HELPER, false, loader)
        HookBridge.hookAllMethods(helper, "createExpandIcon", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (summaryGlass(param.result ?: return, sbnOf(param.args.firstOrNull()) ?: return)) {
                    HookDiagnostics.applied(FEATURE, "summary icon on glass")
                }
            }
        })
        val redrawing = ThreadLocal<StatusBarNotification?>()
        HookBridge.hookAllMethods(helper, "setRedrawStyleIcon", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) = redrawing.set(sbnOf(param.args.firstOrNull()))
            override fun afterSafe(param: MethodHookParam) = redrawing.remove()
        })
        val iconView = HookDiagnostics.findClass("com.android.systemui.statusbar.StatusBarIconView", false, loader)
        HookBridge.hookAllMethods(iconView, "set", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val sbn = redrawing.get() ?: return
                if (summaryGlass(param.args.firstOrNull() ?: return, sbn)) HookDiagnostics.applied(FEATURE, "status bar summary icon on glass")
            }
        })
    }

    private fun sbnOf(entry: Any?): StatusBarNotification? =
        entry?.let { runCatching { it.javaClass.getField("mSbn").get(it) }.getOrNull() } as? StatusBarNotification

    /** Puts a system app's own picture in [statusBarIcon] (a StatusBarIcon) on glass. */
    private fun summaryGlass(statusBarIcon: Any, sbn: StatusBarNotification): Boolean {
        val extras = sbn.notification.extras ?: return false
        val res = extras.getInt(SUMMARY_RES, 0)
        if (res == 0 && !extras.containsKey(SUMMARY_BITMAP)) return false
        val context = HookDiagnostics.currentApplication() ?: return false
        if (mode(context) == Mode.OFF) return false
        val field = runCatching { statusBarIcon.javaClass.getField("icon") }.getOrNull() ?: return false
        val icon = field.get(statusBarIcon) as? Icon ?: return false
        if (isOurs(icon)) return false
        val white = NotificationRowGlass.parts(context).system
        val picture = extras.getParcelable(SUMMARY_BITMAP, Bitmap::class.java)?.generationId
        val key = "summary:$white:${sbn.packageName}:$res:$picture:${context.resources.configuration.uiMode}"
        val glass = cached(key) { renderSummary(context, icon.loadDrawable(context) ?: return false, white) } ?: return false
        field.set(statusBarIcon, Icon.createWithBitmap(glass).also(::own))
        return true
    }

    /**
     * The [picture] itself on a glass plate, since a glyph of the posting app (iManager) would not
     * show what the notification is about: as it is, or in [white] as its own glyph (a USB picture
     * is a blue square with a white sign, which would stay a blue square on the glass).
     */
    private fun renderSummary(context: Context, picture: Drawable, white: Boolean): Bitmap? {
        val width = picture.intrinsicWidth.takeIf { it > 0 } ?: FALLBACK_SIZE
        val height = picture.intrinsicHeight.takeIf { it > 0 } ?: width
        val original = IconArt.rasterize(picture, width, height)
        val glyph = if (white) ThemedIcons.renderThemed(context, picture, SUMMARY_GLYPH, width, height, glass = true) else null
        return glyph ?: ThemedIcons.renderGlassKeep(context, original)
    }

    private fun mode(context: Context): Mode = mode ?: run {
        fun on(key: String) = Settings.Global.getInt(context.contentResolver, key, 0) == 1
        when {
            !on(Keys.GLASS_NOTIFICATIONS) -> Mode.OFF
            on(Keys.GLASS_KEEP_ICONS) -> Mode.KEEP
            else -> Mode.GLYPH
        }.also { mode = it }
    }

    /**
     * vivo's status bar takes an app's icon (`getStatusBarIcon` -> `getDefaultVivoThemeIcon`) only
     * for a package with a home screen icon: `setRedrawStyleIcon` keeps the answer in `showAppCache`,
     * false when `getLaunchIntentForPackage` is null, and then shows the notification's small icon
     * on vivo's black tile. While notification icons are on glass, a plugin with a host
     * ([PluginHosts]) is marked as one with an icon there, so it gets the host's glass icon like
     * every other app.
     */
    private fun installPluginIcons(loader: ClassLoader) {
        val helper = HookDiagnostics.findClass(REDRAW_HELPER, false, loader)
        val shown = helper.requireField("showAppCache")
        val context = helper.requireField("mContext")
        HookBridge.hookAllMethods(helper, "setRedrawStyleIcon", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val pkg = sbnOf(param.args.firstOrNull())?.packageName ?: return
                @Suppress("UNCHECKED_CAST") val answers = shown.get(param.thisObject) as? MutableMap<Any?, Any?> ?: return
                val app = context.get(param.thisObject) as? Context ?: return
                if (mode(app) == Mode.OFF) {
                    // Glass turned off: vivo decides again.
                    if (shownAsApps.remove(pkg)) answers.remove(pkg)
                    return
                }
                if (answers[pkg] == true || PluginHosts.of(app, pkg) == null) return
                answers[pkg] = true
                shownAsApps += pkg
                HookDiagnostics.applied(FEATURE, "plugin shown with an app icon in the status bar: $pkg")
            }
        })
    }

    /**
     * The same glass icon the home screen shows, on glass even when that has no themed glass icons:
     * the glyph in [style] over vivo's themed bitmap (its plate is the one the launcher gets), else
     * the themed one. A package without a launcher activity has no component: its own application
     * icon stands in, since vivo's flattened bitmap of it (a black tile) has no glyph to find.
     */
    private fun render(context: Context, pkg: String, original: Bitmap, mode: Mode, style: FluxIcons.GlassStyle?): Bitmap? {
        val component = runCatching { context.packageManager.getLaunchIntentForPackage(pkg)?.component }.getOrNull()
        val appIcon = if (component == null) AppIcons.of(context, pkg) else null
        if (mode == Mode.GLYPH) {
            val percent = Settings.Global.getString(context.contentResolver, Keys.MONET_SCALE)?.toIntOrNull() ?: 100
            val scale = percent.coerceIn(ThemedIcons.SCALES_TYPED) / 100f
            if (style != null && component != null) {
                ThemedIcons.renderGlassFlux(context, original, component, scale, style)?.let { return it }
            }
            val source = appIcon ?: BitmapDrawable(context.resources, original)
            ThemedIcons.renderThemed(context, source, pkg, original.width, original.height, scale, original, component, glass = true)?.let { return it }
        }
        return ThemedIcons.renderGlassKeep(context, original, component, appIcon)
    }
}
