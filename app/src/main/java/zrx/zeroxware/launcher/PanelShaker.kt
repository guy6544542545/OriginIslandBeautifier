package zrx.zeroxware.launcher

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import kotlin.math.min
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.children
import zrx.zeroxware.core.isNight

/** Tiles of vivo's control center; the tile area below the header holds the pile. */
internal class PanelShaker(host: FrameLayout) : Shaker(host.context, ShakeToFall.PANEL) {
    val window = WeakReference(host)

    fun owns(view: Any?) = window.get() === view

    override fun stage(): Stage? {
        val root = window.get() ?: return null
        // The panel view stays shown behind the keyguard: only a fully pulled-down panel drops.
        if (!root.isShown || !root.hasWindowFocus() || !fullyExpanded(root)) return null
        val tiles = ArrayList<View>()
        collectTiles(root, tiles)
        val area = tiles.firstOrNull()?.let { tileArea(it, root) } ?: Rect(0, 0, root.width, root.height)
        val rootAt = IntArray(2).also { root.getLocationOnScreen(it) }
        val at = IntArray(2)
        // Scrolled-off tiles stay put: only those whose centre is in the visible area drop.
        val visible = tiles.filter {
            it.getLocationOnScreen(at)
            area.contains(at[0] - rootAt[0] + it.width / 2, at[1] - rootAt[1] + it.height / 2)
        }
        // Like icons on the home screen, the tiles fall to the edges of the screen, not of their grid.
        return Stage(root, visible, Rect(0, 0, root.width, root.height))
    }

    /**
     * A tile's body is its glass: tiles are padded past it (a small tile keeps room for a
     * label) and vivo rounds the glass with G2 corners, which sit as far in as a circle of
     * [G2_ROUND] times their radius. A slider's glass is its seekbar; its fill view only
     * covers the current level. Big tiles stack glass views of their full size; the tightest
     * corner among them counts.
     */
    override fun glass(view: View): Pair<RectF, Float>? {
        val tile = view as? ViewGroup ?: return null
        val layers = tile.firstShown(::isSeekBar)?.let { listOf(it) } ?: largestEffects(tile)
        val glass = layers.firstOrNull() ?: return null
        val rect = Rect(0, 0, glass.width, glass.height)
        if (glass !== tile) tile.offsetDescendantRectToMyCoords(glass, rect)
        if (rect.width() < tile.width * 0.4f || rect.height() < tile.height * 0.4f) return null
        val own = layers.mapNotNull { cornerRadius(it) }.minOrNull()
        val radius = own ?: (min(rect.width(), rect.height()) * 0.36f)
        val estimated = if (own == null) " estimated" else ""
        HookDiagnostics.event(feature, "GLASS", "${tile.javaClass.simpleName} ${rect.width()}x${rect.height()} r=${radius.toInt()}$estimated")
        return RectF(rect) to radius * G2_ROUND
    }

    /** Slider fills drawn by the module while they turn, with the background they had. */
    private val fills = ArrayList<Pair<View, Drawable?>>()

    /**
     * vivo draws a slider's fill (the effect view inside its seekbar) as a material region in
     * screen space: turned, it shows as the upright box around the fill. While the tiles fall the
     * fill's material is faded out and a plain fill of its colour, clipped like the track, turns
     * with the slider instead.
     */
    override fun beforeFall(views: List<View>) {
        for (tile in views) {
            val bar = (tile as? ViewGroup)?.firstShown(::isSeekBar) as? ViewGroup ?: continue
            val radius = cornerRadius(bar) ?: (bar.width / 2f)
            for (fill in bar.children) {
                // An empty fill (volume 0) still counts: vivo shrinks the view but keeps the
                // material region of the last non-zero level, which shows once the slider turns.
                if (fill.visibility != View.VISIBLE || !fill.javaClass.simpleName.startsWith("VivoEffect")) continue
                // The part of the track's top corners the fill reaches into.
                val top = (radius - (bar.height - fill.bottom) - fill.top).coerceIn(0f, radius)
                fills += fill to fill.background
                fill.background = GradientDrawable().apply {
                    setColor(if (fill.resources.configuration.isNight) SLIDER_FILL_DARK else SLIDER_FILL_LIGHT)
                    cornerRadii = floatArrayOf(top, top, top, top, radius, radius, radius, radius)
                }
                materialAlpha(fill, 0f)
            }
        }
        HookDiagnostics.event(feature, "SLIDER_FILL", "replaced ${fills.size}")
    }

    override fun afterReturn() {
        for ((fill, background) in fills) {
            materialAlpha(fill, 1f)
            fill.background = background
        }
        fills.clear()
    }

    private fun materialAlpha(view: View, alpha: Float) {
        runCatching { View::class.java.getMethod("setMaterialAlpha", Float::class.javaPrimitiveType).invoke(view, alpha) }
            .onFailure { HookDiagnostics.event(feature, "UNSUPPORTED_SIGNATURE", "View.setMaterialAlpha", it) }
    }

    private fun isSeekBar(view: View) = view is ViewGroup && view.javaClass.simpleName.endsWith("SeekBar")

    /** Everything inside this group that is not hidden, parents before their children. */
    private fun ViewGroup.shownInside(): Sequence<View> = children.filter { it.visibility == View.VISIBLE }
        .flatMap { child -> sequenceOf(child) + ((child as? ViewGroup)?.shownInside() ?: emptySequence()) }

    private fun ViewGroup.firstShown(match: (View) -> Boolean): View? = shownInside().firstOrNull(match)

    /** vivo's glass views (VivoEffectSimpleView, VivoEffectRelativeLayout) of the largest size: the tile's own glass. */
    private fun largestEffects(tile: ViewGroup): List<View> {
        val found = tile.shownInside()
            .filter { it.javaClass.simpleName.startsWith("VivoEffect") && it.width > 0 && it.height > 0 }
            .groupBy { it.width.toLong() * it.height }
        return found.maxByOrNull { it.key }?.value.orEmpty()
    }

    /**
     * The seekbar's own radius, or the one vivo's effect helper gives a glass view. The helper
     * returns a kotlin Pair that the plugin's shrinker left with public fields and no getters.
     */
    private fun cornerRadius(glass: View): Float? {
        runCatching { return (glass.javaClass.getMethod("getRadius").invoke(glass) as Number).toFloat() }
        return runCatching {
            val helper = glass.javaClass.getField("mEffectHelper").get(glass)!!
            val pair = helper.javaClass.getMethod("getRadius").invoke(helper)!!
            val first = runCatching { pair.javaClass.getField("first").get(pair) }.getOrNull()
                ?: pair.javaClass.getMethod("getFirst").invoke(pair)
            (first as Number).toFloat()
        }.getOrNull()?.takeIf { it > 0f }
    }

    private fun fullyExpanded(root: View) =
        runCatching { root.javaClass.getMethod("isFullyExpanded").invoke(root) as Boolean }.getOrDefault(true)

    /** A tile is the vivo tile view a grid cell holds; the small tiles sit in a nested grid. */
    private fun collectTiles(group: ViewGroup, out: MutableList<View>) {
        val cell = group.javaClass.simpleName == "GridItemContainer"
        for (child in group.children) {
            if (child.visibility != View.VISIBLE || child.alpha < 0.05f || child.width <= 0 || child.height <= 0) continue
            val name = child.javaClass.simpleName
            if (cell && name.startsWith("VivoSuperQS") && name.endsWith("Impl")) out += child
            else if (child is ViewGroup) collectTiles(child, out)
        }
    }

    /** The scrolling tile container in [root] coordinates; it fades its edges, so tiles stay inside it. */
    private fun tileArea(tile: View, root: ViewGroup): Rect? {
        var parent = tile.parent
        while (parent is ViewGroup && parent !== root) {
            if (parent.javaClass.simpleName == "FadingEdgeNestedScrollLayout") {
                val rect = Rect(0, 0, parent.width, parent.height)
                root.offsetDescendantRectToMyCoords(parent, rect)
                return rect
            }
            parent = parent.parent
        }
        return null
    }

    private companion object {
        /** Circle radius matching a G2 corner of radius 1 at the diagonal. */
        const val G2_ROUND = 0.95f
        /** Slider fill as it shows over the glass. */
        const val SLIDER_FILL_DARK = 0xFFCFD0D0.toInt()
        const val SLIDER_FILL_LIGHT = 0xFFFFFFFF.toInt()
    }
}
