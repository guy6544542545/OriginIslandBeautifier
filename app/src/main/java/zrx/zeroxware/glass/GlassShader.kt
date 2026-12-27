package zrx.zeroxware.glass

import android.app.Application
import android.app.Instrumentation
import android.graphics.RuntimeShader
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import kotlin.math.roundToInt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter

/**
 * Own body of vivo's glass shader, with the optics of iOS 26: a soft ring instead of the mirrored
 * fold at the edge, colour fringes all the way round, a narrow edge light with a tail.
 *
 * libhwui keeps the SkSL of its glass in four global `std::string`s, built when the library loads
 * and compiled by Skia only when the first glass of the process is drawn. The process finds them
 * by their pointers in the library's data segment and writes its own function body over vivo's, in
 * its own memory: the file and every other process stay as they are, and a restart of the process
 * takes it all back.
 *
 * Nothing is written unless vivo's text is exactly the known one ([GlassShaderText]), the new one
 * compiles, and the process has not been crashing with it ([ShaderGuard]).
 */
internal object GlassShader {
    private const val TAG = "GlassShader"

    /** 1 = the launcher's and SystemUI's glass is drawn by [GlassShaderText.BODY] (iOS), 0 = vivo's (OriginOS); read when the process starts. */
    const val SETTING = "zeroxware_glass_apple"
    /** 1 = vivo's glass keeps its body but gets colour fringes all round its edge ([GlassShaderText.fringed]); read when the process starts. */
    const val SETTING_ORIGIN_FRINGE = "zeroxware_glass_origin_fringe"

    val PACKAGES = setOf(HookRouter.LAUNCHER, HookRouter.SYSTEMUI)

    private var installed = false
    /** The glass of this process is drawn by [GlassShaderText.BODY]; vivo's with fringes ([GlassShaderText.fringed]) leaves it false. */
    @Volatile var active = false
        private set

    fun install(processName: String?) {
        // SystemUI's and the launcher's helper processes draw no glass worth the trouble.
        if (installed || processName !in PACKAGES) return
        installed = true
        // The last moment before the first window: the settings can be read, nothing is compiled.
        HookBridge.hookAllMethods(Instrumentation::class.java, "callApplicationOnCreate", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val app = param.args.firstOrNull() as? Application ?: return
                if (app.packageName != processName) return
                runCatching { start(app) }.onFailure { HookDiagnostics.event(TAG, "NOT_APPLIED", it.toString(), it) }
            }
        })
    }

    private fun start(app: Application) {
        val guard = ShaderGuard(app)
        val apple = Settings.Global.getInt(app.contentResolver, SETTING, 0) == 1
        val fringes = !apple && Settings.Global.getInt(app.contentResolver, SETTING_ORIGIN_FRINGE, 0) == 1
        if (!apple && !fringes) {
            guard.forget()
            return
        }
        guard.refusal()?.let {
            HookDiagnostics.event(TAG, "NOT_APPLIED", it)
            return
        }
        // Before the first touch of memory: whatever goes wrong below counts.
        guard.arm()
        val begun = SystemClock.elapsedRealtime()
        val texts = GlassShaderText.find()
        val fresh = texts.filter(GlassShaderText::isWhole).associateWith { if (apple) GlassShaderText.replaced(it) else GlassShaderText.fringed(it) }
        if (fresh.isEmpty() || fresh.any { it.value == null }) {
            HookDiagnostics.event(TAG, "NOT_APPLIED", "vivo's shader is not the known one: ${texts.map { it.bytes.size }}")
            return
        }
        // Compiled here first: a text Skia refuses throws before anything is written.
        fresh.values.forEach { RuntimeShader(it!!) }
        val good = fresh.count { (text, source) -> text.overwrite(source!!.toByteArray(Charsets.ISO_8859_1)) }
        active = apple && good > 0
        HookDiagnostics.applied(TAG, "${if (apple) "iOS" else "vivo with fringes"}: $good of ${fresh.size} texts ${fresh.keys.map { it.bytes.size }} " +
            "in ${SystemClock.elapsedRealtime() - begun} ms")
    }

    private val setFringe by lazy { View::class.java.getDeclaredMethod("setGlassEffectDispersion", Float::class.java) }
    private val setLens by lazy { View::class.java.getDeclaredMethod("setGlassEffectDispersionSaturation", Float::class.java) }
    /** Views whose sliders were not all at 100 %: they need a call to get back there too. */
    private val tuned = weakViews()

    /**
     * Gives [view]'s glass the sliders, through vivo's dispersion setters (see [GlassShaderText.BODY]): they reach
     * the shader at the next frame. Only for glass drawn by this process; SurfaceFlinger has its own
     * shader, which would take the numbers for a real dispersion. In battery saver the glass keeps
     * its lens and tone but loses the fringes (seven samples a pixel along the edge) and the swell
     * under a finger.
     */
    fun tune(view: View, style: GlassStyle) {
        if (!active) return
        val press = presses[view] ?: 0
        val folder = ShellGlass.vivoLook(view)
        val toneless = ShellGlass.toneless(view)
        val plain = style.fringe == 1f && style.liquid == 1f && style.refraction == 1f && style.backdropTone == 1f && press == 0 && !style.saver && !folder && !toneless
        if (plain && view !in tuned) return
        tuned += view
        // The finger's point only while held: at rest the fringes keep their full precision.
        val hot = if (press > 0 && !style.saver) spots[view] ?: 0 else 0
        runCatching {
            val fringe = if (style.saver || folder) 0f else style.fringe.coerceIn(0f, 7.9f)
            val tone = if (folder) FOLDER_TONE else if (toneless) 0 else (style.backdropTone * 100).roundToInt().coerceIn(0, 250)
            setFringe.invoke(view, hot * 2048f + 1f + fringe + 8f * tone)
            setLens.invoke(view, press * PRESS_UNIT + (style.liquid * 100).roundToInt().coerceIn(1, 511) * 2048f + (style.refraction * 100).roundToInt().coerceIn(0, 2047))
        }.onFailure { HookDiagnostics.event(TAG, "NOT_APPLIED", "tune", it) }
    }

    /** How hard each pressed glass is held, 0..[PRESS_STEPS], for [GlassShaderText.BODY]'s lens. */
    private val presses = weakMap<Int>()

    /** [view]'s glass held at [amount] (0..1): the lens folds as under a finger on iOS. */
    fun press(view: View, amount: Float, style: GlassStyle) {
        val level = (amount * PRESS_STEPS).roundToInt().coerceIn(0, PRESS_STEPS)
        if ((presses[view] ?: 0) == level) return
        if (level == 0) presses.remove(view) else presses[view] = level
        tune(view, style)
        view.invalidate()
    }

    /** Where the finger is on each held glass: 1 + column + 16 * row of a 16 x 16 grid over it. */
    private val spots = weakMap<Int>()

    /** The finger at [x], [y] (the view's own pixels) on [view]'s glass. */
    fun spot(view: View, x: Float, y: Float, style: GlassStyle) {
        if (view.width <= 0 || view.height <= 0) return
        val column = (x / view.width * 15f).roundToInt().coerceIn(0, 15)
        val row = (y / view.height * 15f).roundToInt().coerceIn(0, 15)
        val code = 1 + column + 16 * row
        if (spots.put(view, code) == code) return
        if ((presses[view] ?: 0) > 0) {
            tune(view, style)
            view.invalidate()
        }
    }

    private const val PRESS_STEPS = 15
    /** The press rides above the width in the lens uniform: 15 * 2^20 + 2048 * 200 + 200 < 2^24, still exact. */
    private const val PRESS_UNIT = 1048576f
    /** The tone code [GlassShaderText.BODY] takes for the glass of vivo's folder plates: past the tone slider's 250. */
    const val FOLDER_TONE = 255
}
