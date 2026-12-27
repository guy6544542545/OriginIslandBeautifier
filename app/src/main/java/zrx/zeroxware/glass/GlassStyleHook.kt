package zrx.zeroxware.glass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import java.lang.reflect.Method
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.core.onGlobalChange

/**
 * Look of vivo's glass material wherever it is drawn in a hooked process: the white edge strokes
 * and the time-of-day glow can be switched off, and the material's colour masks can be tinted or
 * made lighter / darker.
 *
 * Every path vivo uses (the launcher's MaterialEffectManager, the bundled materialsdk, RemoteViews
 * bundles for widgets) ends in these android.view.View setters, which forward to the framework's
 * VivoView. Each view's last original call of every setter is kept ([GlassCalls]), and a settings
 * change replays them through the hook, so the new look applies live without restarting the
 * process.
 */
internal object GlassStyleHook {
    /** What the hooks of vivo's glass setters go by in the log and the kill switches, also those of its helpers. */
    const val FEATURE = "GlassStyleHook"

    val PACKAGES = setOf(HookRouter.LAUNCHER, HookRouter.SYSTEMUI, HookRouter.PLUGIN)

    private var installed = false
    private var observing = false

    fun install() {
        if (installed) return
        installed = true
        val methods = View::class.java.declaredMethods.filter { it.name in HOOKED }
        if (methods.isEmpty()) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "no vivo glass setters on View")
            return
        }
        methods.forEach { HookBridge.hookMethod(it, Setter(it)) }
        HookDiagnostics.event(FEATURE, "REGISTERED", "${methods.size} View glass setters")
        GlassPress.install()
        if (inLauncher()) WidgetScrim.install()
    }

    /** The hook of one of vivo's setters. */
    private class Setter(private val method: Method) : DiagnosticHook() {
        override fun beforeSafe(param: MethodHookParam) {
            val view = param.thisObject as? View ?: return
            val args = param.args
            if (method.name == ROTATION) return rotate(view, args)
            val vivoTurns = method.name == STROKE_LIGHT && (args.getOrNull(2) as? Float)?.let { EdgeLight.vivoTurns(view, it) } == true
            // Our own set-up over a preset is not vivo's call: a replay would keep it off the sheet.
            if (!SystemGlass.shaping) note(view, args)
            GlassCalls.sample(view, method, args)
            val style = GlassSettings.style(view.context)
            when (method.name) {
                STROKE_LIGHT -> strokeLight(args, style, vivoTurns)
                "setGlassEffectHighInnerStrokeLight" -> touchLight(args, style)
                "setGlassEffectTimelineEnable", "setGlassEffectTimelineEnableDelayed" -> if (!style.highlights) timelineOff(args)
                "setMaterialCustomized" -> customize(view, args, style)
                "setMaterialMaskFusion" -> fuse(view, args, style)
                // Only the shade's background animates its blur this way in SystemUI.
                "setMaterialBlurRadius" -> scale(args, 0, (style.blur * if (inSystemUi()) style.shadeBlur else 1f).coerceAtMost(TYPED_MAX / 100f))
                // The shade's blurred backdrop (VivoDynamicBlurBg) shrinks to 92 % as it opens.
                "setMaterialScale" -> if (!style.shadeZoom && inSystemUi() && args.firstOrNull() is Float) args[0] = 1f
                // vivo's second lens along the top and bottom of SurfaceFlinger's cards, and its
                // rainbow in their corners: under Like Apple neither.
                "setGlassEffectLensRefraction" -> if (GlassCalls.flingerGlass(view) && args.firstOrNull() is Float) args[0] = -1f
                "setGlassEffectDispersion" -> if (GlassCalls.flingerGlass(view) && args.firstOrNull() is Float) args[0] = 0f
                "setGlassEffectCustomized" -> lens(view, args, style)
                "setMaterial" -> if (args.size == 1) (args[0] as? Bundle)?.let { args[0] = strokedWithin(it, style) }
            }
        }

        override fun afterSafe(param: MethodHookParam) {
            val view = param.thisObject as? View ?: return
            val args = param.args
            if (GlassShader.active && method.name in SHAPING) shaped(view, args)
            val preset = args.firstOrNull() as? Int ?: return
            if (method.name != "setMaterial") return
            EdgeLight.presetSet(view)
            if (inSystemUi() && !SystemGlass.shaping) SystemGlass.preset(view, preset)
        }

        /** vivo's light effect sets its rotation again whenever one of its values changes (a press, a swipe): the tilt stays on top of it. */
        private fun rotate(view: View, args: Array<Any?>) {
            if (GlassMotion.pushing()) return
            val turns = args[0] as? Float ?: return
            GlassCalls.sample(view, method, args)
            if (!EdgeLight.vivoTurns(view, turns)) args[0] = turns + GlassMotion.offsetTurns()
        }

        /** Keeps the call for a replay; a preset is not replayed: it would reset the group and region set after it. */
        private fun note(view: View, args: Array<Any?>) {
            if (method.name == "setMaterial" && args.firstOrNull() is Int) EdgeLight.preset(view) else GlassCalls.keep(view, method, args)
            if (!observing) observe(view.context)
        }

        /** [view]'s glass has been set up, which may have put vivo's dispersion back and says who draws it. */
        private fun shaped(view: View, args: Array<Any?>) {
            val material = method.name == "setMaterial"
            // The lens may have come first: once the glass turns out to be SurfaceFlinger's, it is
            // given again and made shallow.
            val type = if (material) args.getOrNull(1) as? Int else null
            if (type != null && GlassCalls.drawnAs(view, type) && GlassCalls.flingerGlass(view)) GlassCalls.relens(view)
            // Plates made to measure (0) and plain blurs (-1) have no lens yet.
            if (!material || (args[0] as? Int ?: 0) > 0) GlassCalls.tune(view)
            ShellGlass.placeInWidget(view)
            if (inSystemUi()) SystemGlass.placeLater(view)
        }
    }

    /** (color, alpha, rotation, lengthL, lengthR, strokeWidth[, saturation]) or a Bundle. */
    private fun strokeLight(args: Array<Any?>, style: GlassStyle, vivoTurns: Boolean) {
        val bundle = args[0] as? Bundle
        when {
            bundle != null -> args[0] = stroked(bundle, style)
            !style.highlights -> args[1] = 0f
            args.size >= 6 -> {
                stroke(args, 1, 5, style)
                // A card vivo sets up again (a notification rebound while the phone is still)
                // starts at the tilt's angle, not at vivo's.
                if (!vivoTurns) (args[2] as? Float)?.let { args[2] = it + GlassMotion.offsetTurns() }
            }
        }
    }

    /**
     * (alpha, rotation, length, strokeWidth) or a Bundle: the highlight vivo's light effect shows
     * under the finger (tiles, sliders, a swiped card). Its rotation points at the touch, so the
     * tilt stays out of it.
     */
    private fun touchLight(args: Array<Any?>, style: GlassStyle) {
        val bundle = args[0] as? Bundle
        when {
            bundle != null -> args[0] = stroked(bundle, style)
            !style.highlights -> args[0] = 0f
            args.size >= 4 -> stroke(args, 0, 3, style)
        }
    }

    private fun stroke(args: Array<Any?>, alpha: Int, width: Int, style: GlassStyle) {
        (args[alpha] as? Float)?.let { args[alpha] = style.strokeAlpha(it) }
        (args[width] as? Int)?.let { args[width] = style.strokeWidth(it) }
    }

    /** A stroke light bundle at the chosen brightness and thickness, or muted. */
    private fun stroked(bundle: Bundle, style: GlassStyle) = Bundle(bundle).apply {
        if (!style.highlights) {
            putFloat("alpha", 0f)
            putInt("strokeWidth", 0)
            return@apply
        }
        if (containsKey("alpha")) putFloat("alpha", style.strokeAlpha(getFloat("alpha")))
        if (containsKey("strokeWidth")) putInt("strokeWidth", style.strokeWidth(getInt("strokeWidth")))
    }

    /** RemoteViews (widgets) carry the stroke light as a bundle nested in the material's. */
    private fun strokedWithin(material: Bundle, style: GlassStyle) = Bundle(material).apply {
        getBundle(STROKE_LIGHT)?.let { putBundle(STROKE_LIGHT, stroked(it, style)) }
    }

    private fun timelineOff(args: Array<Any?>) {
        when (val enable = args[0]) {
            is Boolean -> args[0] = false
            is Bundle -> args[0] = Bundle(enable).apply { putBoolean("enable", false) }
        }
    }

    /** (blurRadius, saturation, masks[, positionType]). */
    private fun customize(view: View, args: Array<Any?>, style: GlassStyle) {
        val masks = GlassMasks.customized(args) ?: return
        if (inSystemUi() && !SystemGlass.shaping) SystemGlass.customized(view, masks.dense)
        (args[0] as? Float)?.let { args[0] = cleanBlur(it, it * style.blur) }
        val shell = ShellGlass.dress(view, masks, style)
        (args[1] as? Float)?.let { saturation ->
            val look = if (inSystemUi()) style.apple.system else style.apple.home
            args[1] = (if (shell) look.saturation else saturation) * style.saturation
        }
        // The shell glass takes its colour from Like Apple's own settings alone.
        if (style.remasks && !shell) masks.recolor(style, denseBlend = false, tinted = !inSystemUi())
    }

    /** (saturation, masks): the shade's blurred background (VivoDynamicBlurBg), grey blend masks only. */
    private fun fuse(view: View, args: Array<Any?>, style: GlassStyle) {
        val masks = GlassMasks.fusion(args) ?: return
        if (SystemGlass.isShell(view)) {
            val look = style.apple.system
            args[0] = look.saturation * style.saturation
            masks.only(look.color, look.opacity)
            return
        }
        scale(args, 0, style.saturation)
        if (style.recolors) masks.recolor(style, denseBlend = true, tinted = !inSystemUi())
    }

    /** (refractionIntensity, refractionRange): the lens of the launcher's glass. */
    private fun lens(view: View, args: Array<Any?>, style: GlassStyle) {
        if (args.size != 2 || args[0] !is Float || args[1] !is Float) return
        val flinger = GlassCalls.flingerGlass(view)
        scale(args, 0, style.refraction * (if (flinger) FLINGER_LENS else 1f))
        scale(args, 1, style.liquid * (if (flinger) FLINGER_RANGE else 1f))
    }

    private fun scale(args: Array<Any?>, at: Int, by: Float) {
        (args[at] as? Float)?.let { args[at] = it * by }
    }

    /**
     * The blur radius [wanted] for glass vivo gave [vivo], kept off the grid when the glass is
     * [GlassShader]'s. vivo blurs a texture shrunk about eight times; under 0.01 its blur no longer
     * hides the shrinking, and thin lines behind the glass break into dots (checked on the X300).
     * vivo's own small radii (the control center's tiles, over a backdrop already blurred) stay.
     */
    private fun cleanBlur(vivo: Float, wanted: Float) =
        if (GlassShader.active && vivo >= MIN_CLEAN_BLUR && wanted < MIN_CLEAN_BLUR) MIN_CLEAN_BLUR else wanted

    private fun observe(context: Context) {
        observing = true
        val app = context.applicationContext ?: context
        val main = Handler(Looper.getMainLooper())
        if (inSystemUi() || inLauncher()) {
            main.post { HookDiagnostics.attempt(FEATURE, "glass motion") { GlassMotion.start(context) } }
        }
        app.contentResolver.onGlobalChange(*GlassSettings.KEYS.toTypedArray(), handler = main) { restyle() }
        // Battery saver on or off changes the glass the shader draws.
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = restyle()
            }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), null, main)
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "battery saver receiver", it) }
    }

    /** Replays every live view's glass setters on its own thread; the hook applies the new style. */
    private fun restyle() {
        GlassSettings.forget()
        val views = GlassCalls.views()
        val presets = SystemGlass.restyle()
        // The control center's preset glass keeps the masks just given: a kept customized call
        // may be an earlier state fill that a preset set since has replaced.
        views.forEach { view -> view.post { if (!SystemGlass.wearsCardGlass(view)) GlassCalls.replay(view) } }
        if (GlassShader.active) GlassCalls.tuneAll()
        HookDiagnostics.event(FEATURE, "RESTYLED", "${views.size} views, $presets presets")
    }

    private const val ROTATION = "setGlassEffectInnerStrokeLightRotation"
    private const val STROKE_LIGHT = "setGlassEffectInnerStrokeLight"
    private val HOOKED = setOf(
        ROTATION, STROKE_LIGHT, "setGlassEffectHighInnerStrokeLight",
        "setGlassEffectTimelineEnable", "setGlassEffectTimelineEnableDelayed",
        "setMaterialCustomized", "setMaterial", "setMaterialMaskFusion",
        "setMaterialBlurRadius", "setGlassEffectCustomized", "setMaterialScale",
        "setGlassEffectLensRefraction", "setGlassEffectDispersion"
    )
    /** The setters after which a view's dispersion may be vivo's again. */
    private val SHAPING = setOf("setMaterial", "setMaterialCustomized", "setGlassEffectCustomized")
    /** SurfaceFlinger's lens next to vivo's own ([GlassCalls.flingerGlass]): its strength and its range. */
    private const val FLINGER_LENS = 0.48f
    private const val FLINGER_RANGE = 0.75f
    private const val MIN_CLEAN_BLUR = 0.01f
}
