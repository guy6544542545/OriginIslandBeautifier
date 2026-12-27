package zrx.zeroxware.glass

import android.appwidget.AppWidgetHostView
import android.view.View
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.hierarchy

/**
 * Under Like Apple the glass of the home screen (folders and the batch that draws them, app icons,
 * the small icons on a folder, the dock, the search pill, widgets) and of the cover sheet (its
 * pane, the cards on it) is one material, iOS's shell glass, in either system theme.
 *
 * vivo's own masks give each of them a tone of its own: close to clear by day (E6E6E6 at 0.1 and
 * 262626 in colour dodge: 0.907 x + 24 on the bench), dark at night on the icons and the pane
 * (black at 0.35: 0.6 x + 15). vivo's material shader mixes a plain mask linearly (fusionCompute,
 * fusion 0: mix(backdrop, mask, opacity)) for the batch and every glass alike, so one mask gives
 * one tone everywhere (grey 150 at 0.4 gave 0.6 x + 60 on the bench to the level). Its grey and
 * opacity come from the chosen theme and transparency ([ShellLook]), and the saturation (HSL,
 * before the masks) gives the colour back.
 *
 * Home screen glass is told by vivo's own glass theme masks (light or night) or [folderGlass]; the
 * cover sheet's pane and cards by [pane], the control center's by [SystemGlass].
 */
internal object ShellGlass {
    /** The launcher's glass that has been given the shell mask. */
    private val home = weakViews()

    /** The cover sheet's pane and the cards on it, and the control center's glass. */
    private val panes = weakViews()

    fun onHome(view: View) = view in home

    /**
     * The cover sheet's pane, and a notification card while it is on the sheet ([on]), wear the
     * shell glass under Like Apple, in the dark theme too: on iOS the cards are the same glass as
     * the home screen. Set before the view's glass is set up.
     */
    fun pane(view: View, on: Boolean = true) {
        if (on) panes += view else panes -= view
    }

    /** The tone of a [pane] is the shell mask's: [GlassShader] adds none (it keeps the fringes). */
    fun toneless(view: View) = GlassShader.active && view in panes

    /** Home screen glass that [GlassShader] draws as vivo draws its folders: no tone or fringes of its own. */
    fun vivoLook(view: View) = onLauncher() && (folderGlass(view) || view in home)

    /** The launcher draws the shell glass: [GlassIconMaterial]'s frost follows its tone. */
    fun onLauncher() = GlassShader.active && inLauncher()

    /** Puts the shell's one mask in place of vivo's [masks]; false, and they stay, for any other glass than the shell's. */
    fun dress(view: View, masks: GlassMasks, style: GlassStyle): Boolean {
        if (!GlassShader.active || !isShell(view, masks)) return false
        val onHome = !inSystemUi()
        if (onHome) home += view
        val look = if (onHome) style.apple.home else style.apple.system
        masks.only(look.color, look.opacity)
        HookDiagnostics.applied(GlassStyleHook.FEATURE, "shell glass on ${view.javaClass.simpleName}")
        if (inWidget(view)) view.post { WidgetScrim.clear(view) }
        return true
    }

    private fun isShell(view: View, masks: GlassMasks) =
        // The control center's glass keeps vivo's state fills and plain blurs.
        if (inSystemUi()) view in panes && (!SystemGlass.isShell(view) || !masks.dense && !masks.plain)
        else inLauncher() && (folderGlass(view) || themeMasks(masks))

    /** vivo's glass theme on the home screen: E6E6E6 plain and 262626 in colour dodge, or at night black in darken and BFBFBF. */
    private fun themeMasks(masks: GlassMasks): Boolean {
        val first = (masks.color(0) ?: return false) and 0xFFFFFF
        val second = (masks.color(1) ?: return false) and 0xFFFFFF
        return first == DAY_PLATE && masks.fusion(0) == 0 && second == DAY_SHADE && masks.fusion(1) == COLOUR_DODGE ||
            first == 0 && masks.fusion(0) == DARKEN && (masks.opacity(0) ?: 0f) >= NIGHT_OPACITY && second == NIGHT_SHEEN
    }

    /**
     * Under Like Apple the launcher's app icons wear the glass of its folder plates. vivo draws
     * those as children of a batch (MaterialEffectManager.S): the page's ShortcutAndWidgetContainer
     * draws all their shapes with its own material (no edge light) through its batch shader
     * (`uLiquidGlass_Params`), which [GlassShader] does not replace: vivo's lens, no fringes, no
     * tone but the mask's. The batch cannot take an icon, whose glass is a region of the view (the
     * plate without the label), so [GlassShader] draws that glass for the icons instead.
     *
     * The same goes for the rest of the home screen's glass the batch leaves out: the dock's plate,
     * the small icons on a folder's plate, and widgets (any glass inside an AppWidgetHostView, or in
     * the host of vivo's card widgets such as the clock); the launcher's own menus, drawer and
     * recents keep Like Apple's glass.
     */
    fun folderGlass(view: View): Boolean = onLauncher() && (view.javaClass.name in FOLDER_GLASS || inWidget(view))

    fun inWidget(view: View): Boolean = generateSequence(view.parent) { it.parent }.any { it is AppWidgetHostView || isCardHost(it.javaClass) }

    private val cardHosts = ConcurrentHashMap<Class<*>, Boolean>()

    private fun isCardHost(type: Class<*>): Boolean = cardHosts.getOrPut(type) { type.hierarchy().any { it.name == CARD_HOST } }

    /** Glass views that wait to be attached, for [placeInWidget]. */
    private val detached = weakViews()

    /**
     * A widget's glass is set while RemoteViews (or vivo's widget views) build it, before it is put
     * in its widget, so [folderGlass] cannot tell it yet. Once attached, its calls are made again
     * and pass through [folderGlass] with the widget around them.
     */
    fun placeInWidget(view: View) {
        if (view.isAttachedToWindow || view.javaClass.name in FOLDER_GLASS || !onLauncher()) return
        if (!detached.add(view)) return
        onceAttached(view) {
            detached -= it
            if (inWidget(it)) it.post { GlassCalls.replay(it) }
        }
    }

    /** vivo's glass theme by day (and on folders, the dock and search at night). */
    private const val DAY_PLATE = 0xE6E6E6
    private const val DAY_SHADE = 0x262626
    private const val COLOUR_DODGE = 7
    /** vivo's glass theme on icons, small folders and widgets at night: black at 0.35. */
    private const val DARKEN = 2
    private const val NIGHT_OPACITY = 0.3f
    private const val NIGHT_SHEEN = 0xBFBFBF
    /** App icons (in place and dragged), the dock's plate and the small icons on a folder's plate. */
    private val FOLDER_GLASS = setOf(
        "com.bbk.launcher2.icon.morph.MorphItemIcon",
        "com.bbk.launcher2.ui.dragndrop.j",
        "com.bbk.launcher2.ui.hotseat.NinePatchInsideBlurView",
        "com.bbk.launcher2.folder.OriginFolderClickIcon",
    )
    /** The host of vivo's card widgets; the others sit in an AppWidgetHostView. */
    private const val CARD_HOST = "com.bbk.launcher2.widget.quickcard.LauncherCardHostRootView"
}
