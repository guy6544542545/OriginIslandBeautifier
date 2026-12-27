package zrx.zeroxware.glass

import android.graphics.Color
import android.view.View
import kotlin.math.abs
import zrx.zeroxware.core.HookDiagnostics

/**
 * SystemUI's glass from vivo's presets: `setMaterial(style, type)`, whose masks, blur and lens the
 * framework resolves inside. The tone goes on top of a preset as an extra mask ([overlay]).
 *
 * Under Like Apple the control center (tiles, sliders, its player, the header's buttons) and the
 * player at the top of the cover sheet are the sheet cards' glass, as on iOS: the cards' own recipe
 * ([cardGlass]) with the shell mask ([ShellGlass]) in place of vivo's presets (413 / 414: F2F2F2 at
 * 0.16 in max and 262626 at 0.16 in colour dodge, blur 0.04, lens 160 / 56, `BlurMaterial`), which
 * stay milky and frosted under any mask laid over them. Kept as vivo has them: the control center's
 * blurred background, plain blurs (no masks), state fills (an active tile, a slider's level) and
 * glass SurfaceFlinger draws.
 */
internal object SystemGlass {
    private const val TAG = GlassStyleHook.FEATURE

    /** The control center's glass, and the sheet's player while the cover sheet is on. */
    private val shell = weakViews()

    /** Every view given a preset. */
    private val presets = weakViews()

    /** Glass whose last material call was a preset, by its style. */
    private val presetStyles = weakMap<Int>()

    /** Glass whose last material call laid a state fill (dense masks). */
    private val stateFills = weakViews()

    /** The player's glass at the top of the shade's list: shell glass while the cover sheet is on. */
    private val players = weakViews()

    /** Glass views that wait to be attached, for [placeLater]. */
    private val unplaced = weakViews()

    @Volatile private var sheetOn = false

    /** [cardGlass] is setting a view up: not vivo's calls, the hook neither keeps nor reads them as such. */
    var shaping = false
        private set

    fun isShell(view: View) = view in shell

    /** [view] wears [cardGlass] in place of a preset: its look is made anew, no kept call of it is. */
    fun wearsCardGlass(view: View) = view in shell && presetStyles.containsKey(view)

    /** vivo gave [view] masks of its own: no longer the preset's, maybe a state fill ([dense]). */
    fun customized(view: View, dense: Boolean) {
        presetStyles.remove(view)
        if (dense) stateFills += view else stateFills -= view
    }

    /** vivo gave [view] the preset [style], 0 for none of the framework's looks. */
    fun preset(view: View, style: Int) {
        presets += view
        if (style > 0) presetStyles[view] = style else presetStyles.remove(view)
        stateFills -= view
        look(view)
    }

    /** The settings have changed: every preset's look again. */
    fun restyle(): Int {
        val views = synchronized(presets) { presets.toList() }
        views.forEach { view ->
            view.post {
                look(view)
                view.invalidate()
            }
        }
        return views.size
    }

    /** The cover sheet is on ([on]) or gone: the player on it wears the shell glass, as the cards. */
    fun sheet(on: Boolean) {
        if (sheetOn == on) return
        sheetOn = on
        if (!GlassShader.active) return
        synchronized(players) { players.toList() }.forEach { view -> view.post { if (on) enroll(view) else unenroll(view) } }
    }

    /**
     * Takes [view]'s glass in if it is the control center's or the sheet's player, once it is
     * attached: the plugin sets glass up before its views are put in place.
     */
    fun placeLater(view: View) {
        if (!GlassShader.active || view in shell || view.javaClass.name == QS_BACKGROUND || !GlassCalls.ownGlass(view)) return
        if (view.isAttachedToWindow) return place(view)
        if (!unplaced.add(view)) return
        onceAttached(view) {
            unplaced -= it
            place(it)
        }
    }

    private fun place(view: View) {
        var parent = view.parent
        while (parent != null) {
            when (parent.javaClass.name) {
                QS_CENTER -> return enroll(view)
                MEDIA_CONTAINER -> {
                    players += view
                    if (sheetOn) enroll(view)
                    return
                }
            }
            parent = parent.parent
        }
    }

    private fun enroll(view: View) {
        if (!shell.add(view)) return
        ShellGlass.pane(view)
        HookDiagnostics.applied(TAG, "shell glass on ${view.javaClass.simpleName} (${if (view in players) "sheet player" else "control center"})")
        // Not inside the hook that found it: its own call made again would skip the hook.
        view.post { refresh(view) }
    }

    private fun unenroll(view: View) {
        if (!shell.remove(view)) return
        ShellGlass.pane(view, false)
        view.post { refresh(view) }
    }

    /** [view]'s masks and lens again, as its last material call wants them now. */
    private fun refresh(view: View) {
        when {
            view in stateFills -> Unit
            wearsCardGlass(view) -> look(view)
            presetStyles.containsKey(view) -> restorePreset(view)
            else -> GlassCalls.repeat(view, "setMaterialCustomized")
        }
        GlassCalls.tune(view)
        view.invalidate()
    }

    /** A preset's look: the sheet cards' glass instead of it on the [shell], the tone on top elsewhere. */
    private fun look(view: View) {
        val style = GlassSettings.style(view.context)
        if (wearsCardGlass(view) && view !in stateFills) cardGlass(view, style) else overlay(view, style)
    }

    /**
     * The glass vivo gives a notification card (style 421's geometry, traced on the X300): its
     * own material (style 0), blurred in 4 passes at 0.05, with the lens and edge light of style
     * 421 and vivo's second-generation glass. Through the hook, as a card's: its blur, lens and
     * edge light take the sliders.
     */
    private fun cardGlass(view: View, style: GlassStyle) {
        val type = GlassCalls.contentType(view) ?: return
        val look = style.apple.system
        shaping = true
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(view, 0, type)
            viewMethod("chooseMaterialBlurIteration", INT)?.invoke(view, 4)
            viewMethod("setMaterialColorGain", FLOAT, FLOAT, FLOAT)?.invoke(view, 0f, 0f, 0.1f)
            // Never quite without a mask: that would read as a plain blur, which the shell leaves alone.
            viewMethod("setMaterialCustomized", FLOAT, FLOAT, INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT, FLOAT, INT)
                ?.invoke(view, 0.05f, 0f, look.color, look.opacity.coerceAtLeast(0.01f), 0, 0, 0f, 0, 0, 0f, 0, 1f, 0)
            viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(view, 100f, 60f)
            // White at 0.56, 4 px wide, its saturation 0.35.
            viewMethod("setGlassEffectInnerStrokeLight", INT, FLOAT, FLOAT, FLOAT, FLOAT, INT, FLOAT)
                ?.invoke(view, Color.WHITE, 0.56f, 0f, -1f, -1f, 4, 0.35f)
            viewMethod("enableMaterialG2Style", BOOLEAN)?.invoke(view, true)
        } catch (e: Throwable) {
            HookDiagnostics.event(TAG, "NOT_APPLIED", "card glass on ${view.javaClass.simpleName}", e)
        } finally {
            shaping = false
        }
        GlassCalls.tune(view)
    }

    /** The player off the sheet: its preset again, as vivo set it (the tone goes on top through the hook). */
    private fun restorePreset(view: View) {
        val preset = presetStyles[view] ?: return
        val type = GlassCalls.contentType(view) ?: return
        runCatching { viewMethod("setMaterial", INT, INT)?.invoke(view, preset, type) }
            .onFailure { HookDiagnostics.event(TAG, "NOT_APPLIED", "preset $preset again on ${view.javaClass.simpleName}", it) }
    }

    /**
     * The tone as an extra mask over a preset: white or black at up to 45 %, at zero opacity it
     * clears an earlier one. No tint: an added mask of any colour, even a light pastel, turns the
     * tiles and the brightness slider deep navy (checked on the X300).
     */
    private fun overlay(view: View, style: GlassStyle) {
        val add = viewMethod("setMaterialMaskAdd", INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT) ?: return
        val tone = if (style.tone > 0f) Color.WHITE else Color.BLACK
        // The shell glass takes its tone from Like Apple's settings alone.
        val opacity = if (view in shell) 0f else (0.45f * abs(style.tone)).coerceAtMost(1f)
        runCatching { add.invoke(view, 0, 0f, 0, tone, opacity, 0, 0, 0f, 0) }
            .onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", view.javaClass.name, it) }
    }

    /** The control center's window view, its blurred background (a preset with its masks off), and the shade list's player. */
    private const val QS_CENTER = "com.vivo.systemuiplugin.systemui.vivoqscenter.QSCenterWindowView"
    private const val QS_BACKGROUND = "com.vivo.systemuiplugin.systemui.vivoqscenter.view.VivoQSGradientBlurView"
    private const val MEDIA_CONTAINER = "com.android.systemui.statusbar.notification.stack.MediaContainerView"
}
