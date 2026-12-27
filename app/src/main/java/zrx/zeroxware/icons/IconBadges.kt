package zrx.zeroxware.icons

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.launcher.LauncherNames

/** The small pictures over themed and glass icons: the app's badge on a shortcut, and notification dots. */
internal object IconBadges {
    private const val CACHED = 48
    private const val FALLBACK_SIZE = 144
    private val badges = LruCache<String, Bitmap>(CACHED)
    /** The app of the shortcut whose picture is being composed. */
    private val owner = ThreadLocal<ComponentName?>()

    /**
     * Shortcut pictures are the shortcut's own icon with the app's icon as a badge, composed by
     * u1.g.a(shortcut, badge). The badge comes straight from IconManager in the app's original
     * colours, so it is themed here like the icons; the app is known from the ShortcutIcon being
     * rebuilt (w1).
     */
    fun installShortcuts(loader: ClassLoader) {
        val composer = HookDiagnostics.findClass(LauncherNames.pick(loader, "u1.g", "v1.g", "u1.g"), false, loader, OriginOs7IconHook.FEATURE)
        val shortcut = HookDiagnostics.findClass("com.bbk.launcher2.icon.ShortcutIcon", false, loader, OriginOs7IconHook.FEATURE)
        HookBridge.hookAllMethods(shortcut, LauncherNames.pick(loader, "w1", "A1", "A1"), object : DiagnosticHook(owner = OriginOs7IconHook.FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val info = runCatching { param.thisObject.javaClass.getMethod("getInfo").invoke(param.thisObject) }.getOrNull()
                owner.set(info?.let(OriginOs7IconHook::component))
            }

            override fun afterSafe(param: MethodHookParam) = owner.remove()
        })
        val twoPictures = arrayOf(Drawable::class.java, Drawable::class.java)
        val compose = composer.declaredMethods.filter { it.name == "a" && it.parameterTypes.contentEquals(twoPictures) }
        compose.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook(owner = OriginOs7IconHook.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    val badge = param.args[1] as? Drawable ?: return
                    param.args[1] = themed(badge, owner.get() ?: return) ?: return
                    HookDiagnostics.applied(OriginOs7IconHook.FEATURE, "shortcut badge themed")
                }
            })
        }
    }

    private fun themed(badge: Drawable, app: ComponentName): Drawable? {
        val context = HookDiagnostics.currentApplication() ?: return null
        val options = IconOptions.of(context)
        val glass = options.isOn(ThemedIcons.SETTING_THEMED_GLASS)
        if (!glass && !options.isOn(Keys.THEMED_ICONS)) return null
        if (options[LiveIconPack.SETTING_PACK].orEmpty().isNotBlank() || options.isOn(FluxIcons.SETTING)) return null
        val size = badge.intrinsicWidth.takeIf { it > 0 } ?: FALLBACK_SIZE
        val key = "${app.flattenToString()}:$size:${options.hashCode()}"
        val picture = badges.get(key)
            ?: ThemedIcons.renderThemed(context, badge, SystemGlyphs.keyOf(app), size, size, component = app)
                ?.let { if (glass) ThemedIcons.graphite(it) else it }
                ?.also { badges.put(key, it) }
        return picture?.let { BitmapDrawable(context.resources, it) }
    }

    /**
     * vivo's red notification dots stand out on glass icons. Every dot (icons, folders, folder
     * previews) is a bitmap from q1.k.a(count, ...), which q0 then draws as it is, whatever the
     * drawable's colour filter: with glass on it comes back in graphite with white digits.
     */
    fun installDots(loader: ClassLoader) {
        val util = HookDiagnostics.findClass(LauncherNames.pick(loader, "q1.k", "r1.k", "q1.k"), false, loader, OriginOs7IconHook.FEATURE)
        val methods = util.declaredMethods.filter {
            it.name == "a" && it.returnType == Bitmap::class.java && it.parameterTypes.firstOrNull() == Long::class.javaPrimitiveType
        }
        if (methods.isEmpty()) {
            HookDiagnostics.event(OriginOs7IconHook.FEATURE, "UNSUPPORTED_SIGNATURE", "notification dot bitmap not found")
            return
        }
        methods.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook(owner = OriginOs7IconHook.FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val dot = (param.result as? Bitmap)?.takeUnless { it.isRecycled } ?: return
                    val options = IconOptions.of(HookDiagnostics.currentApplication() ?: return)
                    if (!options.isOn(ThemedIcons.SETTING_THEMED_GLASS) || options.isOn(FluxIcons.SETTING)) return
                    param.result = ThemedIcons.graphite(dot)
                    HookDiagnostics.applied(OriginOs7IconHook.FEATURE, "notification dot graphite")
                }
            })
        }
    }
}
