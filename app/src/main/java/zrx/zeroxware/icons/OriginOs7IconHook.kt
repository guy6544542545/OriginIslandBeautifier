package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.View
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.glass.GlassIconMaterial
import zrx.zeroxware.glass.WidgetGlassHook
import zrx.zeroxware.launcher.LauncherNames

/** Final icon binding in the X300 APK, so both cached and freshly rasterized icons are handled. */
object OriginOs7IconHook {
    internal const val FEATURE = "OriginOs7IconHook"
    private const val CACHE_BYTES = 16 * 1024 * 1024
    /** Launcher3's hotseat container. */
    private const val DOCK = -101L

    private val owned = Collections.synchronizedMap(WeakHashMap<Bitmap, Boolean>())
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private var pack: LiveIconPack? = null

    /** What the settings turn icons into, and how the log calls it. */
    private enum class Look(val note: String) {
        PACK("icon pack bitmap bound"),
        /** OxygenOS's Flux icons stand in for themed and glass ones; an icon pack still wins. */
        FLUX("Flux bitmap bound"),
        /** Glass without themed icons, or with "keep icons", goes over the app's own picture. */
        KEEP("glass over original bound"),
        THEMED("Material You bitmap bound");

        companion object {
            fun of(options: Map<String, String?>): Look? {
                val themed = options.isOn(Keys.THEMED_ICONS)
                return when {
                    options[LiveIconPack.SETTING_PACK].orEmpty().isNotBlank() -> PACK
                    options.isOn(FluxIcons.SETTING) -> FLUX
                    options.isOn(ThemedIcons.SETTING_THEMED_GLASS) && (!themed || options.isOn(Keys.GLASS_KEEP_ICONS)) -> KEEP
                    themed -> THEMED
                    else -> null
                }
            }
        }
    }

    fun install(loader: ClassLoader) {
        val type = HookDiagnostics.findClass("com.bbk.launcher2.icon.ItemIcon", false, loader)
        val model = HookDiagnostics.findClass("com.bbk.launcher2.launcherCommon.mode.e", false, loader)
        if (!installBinding(type, model)) return
        installFolderPreview(loader)
        installSpanCache(type)
        HookDiagnostics.guarded(FEATURE, "shortcut badge") { IconBadges.installShortcuts(loader) }
        HookDiagnostics.guarded(FEATURE, "notification badge") { IconBadges.installDots(loader) }
        HookDiagnostics.guarded(FEATURE, "icon rebuild") { IconRebuild.install(loader) }
        HookDiagnostics.guarded("WidgetGlassHook", "widgets") { WidgetGlassHook.install(loader) }
        GlassIconMaterial.install(loader)
    }

    /**
     * AppIcon -> ShortcutIcon -> ItemIcon. B7(Drawable, e) rasterizes, then calls l5(Bitmap, e),
     * including cached icons; ComponentIcon is a sibling of AppIcon. The common bitmap binding is
     * told from the helpers of the same signature by an interface of ItemIcon declaring it.
     */
    private fun installBinding(type: Class<*>, model: Class<*>): Boolean {
        val contracts = type.interfaces.flatMap { it.methods.toList() }
        val method = type.declaredMethods.filter { method ->
            !method.isSynthetic && !Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE &&
                method.parameterTypes.contentEquals(arrayOf(Bitmap::class.java, model)) &&
                contracts.any { it.name == method.name && it.parameterTypes.contentEquals(method.parameterTypes) && it.returnType == method.returnType }
        }.let { found ->
            found.singleOrNull() ?: run {
                HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "expected 1 interface bitmap bind method, found ${found.size}")
                return false
            }
        }
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val view = param.thisObject as? View ?: return
                // Spanning icons are themed where vivo binds the picture it reshaped (d8).
                if (spans(view)) return
                transform(view, param.args.getOrNull(1)?.let(::component) ?: component(view), param.args, "")
            }

            override fun afterSafe(param: MethodHookParam) {
                val view = param.thisObject as? View ?: return
                if (!spans(view)) GlassIconMaterial.bind(view, param.args.getOrNull(0)?.let(::pictureIn))
            }
        })
        return true
    }

    /**
     * Icons spanning 1x2, 2x1 or 2x2 cells: vivo builds their picture in the span's shape from the
     * app's own icon in l5 (x3.b.t -> o, which ignores a themed bitmap) and binds it with
     * d8(Drawable, e); cached ones go through MorphItemIcon.setCompoundDrawablesFromCache to
     * ItemIcon's. Both get the glass on vivo's plate. 1x1 icons and folders keep their own binding.
     */
    private fun installSpanCache(type: Class<*>) {
        val bind = LauncherNames.spanBind(type.classLoader)
        val methods = listOfNotNull(
            runCatching { type.getDeclaredMethod("setCompoundDrawablesFromCache", Drawable::class.java) }.getOrNull(),
            type.declaredMethods.singleOrNull {
                it.name == bind && it.parameterCount == 2 && it.parameterTypes[0] == Drawable::class.java && it.returnType == Void.TYPE
            }
        )
        if (methods.size != 2) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "span icon binding: found ${methods.size} of 2")
        fun handles(view: View) = !view.javaClass.name.contains("Folder") && spans(view)
        methods.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: return
                    if (handles(view)) transform(view, component(view), param.args, "span ")
                }

                override fun afterSafe(param: MethodHookParam) {
                    val view = param.thisObject as? TextView ?: return
                    if (!handles(view)) return
                    val shown = view.compoundDrawables.getOrNull(1)?.let(::pictureIn)
                    // d8 redraws a spanning icon's picture (td.a.e) before showing it.
                    val ours = param.args.getOrNull(0)?.let(::pictureIn)
                    if (shown != null && ours != null && shown !== ours) GlassIconMaterial.alias(shown, ours)
                    GlassIconMaterial.bind(view, shown)
                }
            })
        }
    }

    /**
     * Folder previews bypass the ItemIcon binding: ContainerForIconInFolder hands the cached
     * vivo bitmap straight to OriginFolderClickIcon.Oa(Bitmap,int,int,int,boolean) -> eb(...).
     * Both are hooked; the second sees an owned bitmap and keeps it.
     */
    private fun installFolderPreview(loader: ClassLoader) {
        val type = runCatching { HookDiagnostics.findClass("com.bbk.launcher2.folder.OriginFolderClickIcon", false, loader) }.getOrElse {
            HookDiagnostics.event(FEATURE, "NOT_FOUND", "folder preview icon", it)
            return
        }
        val int = Int::class.javaPrimitiveType
        val signature = arrayOf(Bitmap::class.java, int, int, int, Boolean::class.javaPrimitiveType)
        val methods = type.declaredMethods.filter {
            !it.isSynthetic && !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE && it.parameterTypes.contentEquals(signature)
        }
        if (methods.isEmpty()) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "folder preview bitmap bind not found")
            return
        }
        methods.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: return
                    transform(view, component(view), param.args, "folder ")
                }

                override fun afterSafe(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: return
                    GlassIconMaterial.bindFolderPreview(view, param.args.getOrNull(0) as? Bitmap)
                }
            })
        }
    }

    /** Puts our icon of [target] in place of the picture vivo is binding to [view], the first of [args]. */
    private fun transform(view: View, target: ComponentName?, args: Array<Any?>, label: String) {
        val options = IconOptions.of(view.context)
        val look = Look.of(options) ?: return
        if (target == null) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "${label}binding has no component")
            return
        }
        val incoming = args[0] ?: return
        val original = pictureIn(incoming) ?: return
        if (original.isRecycled || owned.containsKey(original)) return
        val source = incoming as? Drawable ?: BitmapDrawable(view.resources, original)
        val night = view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val tint = when {
            options.isOn(Keys.GLASS_DOCK_DIM) && inDock(view) -> PlateTint.DOCK
            GlassIconMaterial.folderGlassUnder(view) -> PlateTint.MARK
            else -> PlateTint.GLASS
        }
        // Flux colours follow the wallpaper's: its seed is part of the key.
        val seed = if (look == Look.FLUX) FluxPalette.seed(view.context) else 0
        val key = "${System.identityHashCode(original)}:${original.generationId}:${target.flattenToString()}:$night:$tint:$seed:${options.hashCode()}"
        val result = cache.get(key) ?: (render(view.context, look, original, source, target, options, tint) ?: return).also {
            it.density = original.density
            owned[it] = true
            cache.put(key, it)
        }
        args[0] = if (incoming is Drawable) sameKind(incoming, view, result) else result
        HookDiagnostics.applied(FEATURE, label + look.note)
    }

    private fun render(
        context: Context, look: Look, original: Bitmap, source: Drawable, target: ComponentName, options: Map<String, String?>, tint: PlateTint
    ): Bitmap? = when (look) {
        Look.PACK -> (pack ?: LiveIconPack(context.applicationContext).also { pack = it }).iconFor(target, original, source)
        Look.FLUX -> FluxIcons.render(context, original, target, FluxIcons.Look.of(options))
        // From the picture vivo shows, not from the app's adaptive layers.
        Look.KEEP -> ThemedIcons.renderThemed(context, source, null, original.width, original.height, shape = original, tint = tint)
            ?: ThemedIcons.renderGlassKeep(context, original, target, tint = tint)
        Look.THEMED -> {
            val scale = (options[Keys.MONET_SCALE]?.toIntOrNull() ?: 100).coerceIn(ThemedIcons.SCALES_TYPED) / 100f
            val style = FluxIcons.GlassStyle.of(options[ThemedIcons.SETTING_GLASS_GLYPH]?.toIntOrNull() ?: 0)
                ?.takeIf { options.isOn(ThemedIcons.SETTING_THEMED_GLASS) }
            style?.let { ThemedIcons.renderGlassFlux(context, original, target, scale, it, tint) }
                ?: ThemedIcons.renderThemed(
                    context, source, SystemGlyphs.keyOf(target), original.width, original.height, scale, original, target, tint = tint
                )?.let { ThemedIconColors.withVivoTint(context, it) }
        }
    }

    /**
     * [bitmap] in a drawable of the class vivo bound (its q0 keeps a RenderNode the launch
     * animation fades), sized like a cached one when [incoming] had bounds.
     */
    private fun sameKind(incoming: Drawable, view: View, bitmap: Bitmap): Drawable {
        val drawable = runCatching {
            incoming.javaClass.getConstructor(Resources::class.java, Bitmap::class.java).newInstance(view.resources, bitmap) as Drawable
        }.getOrElse { BitmapDrawable(view.resources, bitmap) }
        if (!incoming.bounds.isEmpty) drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        return drawable
    }

    private fun pictureIn(bound: Any): Bitmap? = bound as? Bitmap ?: (bound as? BitmapDrawable)?.bitmap

    /** The app behind a launcher item's [model] (or its view, which has the same getter). */
    fun component(model: Any): ComponentName? {
        val methods = model.javaClass.methods.filter {
            it.parameterCount == 0 && it.returnType == ComponentName::class.java && !Modifier.isStatic(it.modifiers)
        }
        // f.getComponentName() is a default returning null in this APK. M2() (N2() from launcher
        // 17.0.0.402) is the actual model contract; ItemIcon.getComponentName() reads the presenter.
        for (name in listOf("getComponentName", LauncherNames.componentGetter(model.javaClass.classLoader))) {
            methods.singleOrNull { it.name == name }?.invoke(model)?.let { return it as ComponentName }
        }
        return methods.singleOrNull()?.invoke(model) as? ComponentName
    }

    private fun inDock(view: View): Boolean = runCatching {
        (view.javaClass.getMethod("getItemContainer").invoke(view) as? Number)?.toLong() == DOCK
    }.getOrDefault(false)

    /** Whether the item covers more than one cell. */
    private fun spans(view: View): Boolean = runCatching {
        val info = view.javaClass.getMethod("getInfo").invoke(view) ?: return false
        val loader = view.javaClass.classLoader
        (info.javaClass.getMethod(LauncherNames.spanXGetter(loader)).invoke(info) as Int) > 1 ||
            (info.javaClass.getMethod(LauncherNames.spanYGetter(loader)).invoke(info) as Int) > 1
    }.getOrDefault(false)
}
