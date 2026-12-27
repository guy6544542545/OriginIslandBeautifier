package zrx.zeroxware.applaunch

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import zrx.zeroxware.core.lerp
import zrx.zeroxware.core.smoothstep

/**
 * The genie's geometry: what a [GenieRun]'s springs make of the window at this moment, as a frame
 * for [GenieLayer]. Pure arithmetic on the run, on the genie thread.
 *
 * A close comes in two styles ([AppLaunchMotion.SETTING_STYLE]): v1 ([GenieRun.classic]) and v2.
 */
internal object GenieShape {
    /** How far the far end leads and the end at the icon lags, per unit of [GenieRun.intensity]. */
    private const val LEAD = 0.35f
    private const val LAG = 0.6f
    /** A closing window's far end leads less, so it shrinks more in proportion. */
    private const val CLOSE_RISE = 0.35f
    /**
     * How much of the open's lag the end at the icon keeps in a v2 close (its rows and its edge).
     * With more of it the rows at a dock icon are nearly the icon's width by half the close, under a
     * top twice as wide: the card looks sucked into the icon instead of flying into it. The far
     * end's rows keep the open's lead, so the card's top stays wide and it still tilts.
     */
    private const val CLOSE_PULL = 0.3f
    /** Below this growth the shape turns into the icon's rect. */
    private const val NEAR_ICON = 0.12f
    /**
     * A v2 card tilting into the icon straightens evenly at the end of its close: its rows unbend
     * from this width growth at a 100 % hold ([AppLaunchMotion.SETTING_HOLD]), [CLOSE_BEND_SPAN]
     * earlier per unit not held (0.2 at the default 70 %), down to the landing, as the growth to the
     * power [CLOSE_BEND_POWER] (about the time left on vivo's width spring).
     */
    private const val CLOSE_BEND_HELD = 0.08f
    private const val CLOSE_BEND_SPAN = 0.4f
    private const val CLOSE_BEND_POWER = 0.6f
    /** However far past 100 % the tilt is held, it is gone below this much width growth. */
    private const val CLOSE_BEND_LEAST = 0.02f
    /**
     * The genie's height grows as its width to this power: wide before tall on the way out, short
     * before narrow on the way back, as HyperOS's window in HyperSpring's video.
     */
    private const val TALL_LAG = 1.6f
    /**
     * Below this width growth a close calms down: the funnel and the height's lag ease off to none
     * at the icon, and the last frames are the window shrinking into it, as on iOS, not sucked in.
     */
    private const val CLOSE_CALM = 0.4f
    /**
     * A close lands once its width spring is this close to the icon: the spring's tail (from 0.05 on
     * it takes ~100 ms) would otherwise creep the icon the last ~50 px into its place.
     */
    private const val LAND_EARLY = 0.03f
    /** Width growth over which the genie turns from icon to app: early in an open, late in a close. */
    private const val OPEN_MIX_START = 0.12f
    private const val OPEN_MIX_END = 0.02f
    private const val CLOSE_MIX_START = 0.14f
    private const val CLOSE_MIX_END = 0.03f
    /** v1's: the icon comes in at its own proportions in the card's middle ([GenieFrame.iconFit] 0). */
    private const val CLASSIC_MIX_START = 0.18f
    private const val CLASSIC_MIX_END = 0.05f
    /**
     * A v2 close's outline closes in on the icon's proportions from this width growth on, to the
     * landing. Any earlier and it is a short, square card by half the way down to the dock.
     */
    private const val CLOSE_SHAPE_START = 0.15f
    /**
     * A v2 close after the gesture lets go of vivo's centre ([GenieRun.follow]) once that is this
     * close to the icon's (share of the screen's height, ~240 px on the X300).
     */
    private const val FOLLOW_LET_GO = 0.09f
    /**
     * An open with no picture of the window yet (a cold start) shows a splash: the app's background
     * with the icon at its own size in the middle. The background fills in over this much growth.
     */
    private const val SPLASH_FILL = 0.1f
    /** A new capture fades in over the old content over this long. */
    private const val CONTENT_FADE_MS = 110f

    /** How far the genie's slowest edge has come from the icon toward the screen's, and how far its fastest one. */
    class Reach(val least: Float, val most: Float)

    /**
     * The genie's shape for [run] now, into [out]. An open is done once [Reach.least] is 1, a close
     * has landed once [Reach.most] is 0.
     *
     * vivo's width spring drives the shape. vivo's own height spring is left out, and so is its
     * centre, except after the recents gesture: they run apart (the height leads on the way out, the
     * centre on the way back), and the window they make goes past the top or the bottom of the
     * screen for icons up there or in the dock. Here every edge goes between the icon's and the
     * screen's, so it reaches the screen's edge as the spring settles and never goes past it.
     */
    fun update(run: GenieRun, out: GenieFrame): Reach {
        val icon = run.icon
        val full = run.full
        val q = grown(run, run.w.value)
        val span = span(run, q)
        val width = lerp(icon.width(), full.width(), q)
        val cx = lerp(icon.centerX(), full.centerX(), q)
        val cy = lerp(icon.centerY(), full.centerY(), span.tall)
        // The place is the outline's before it closes in on the icon.
        val place = if (run.follow) followed(run, q, RectF(cx - width / 2f, span.top, cx + width / 2f, span.bottom)) else null
        val away = if (run.follow) max(abs(run.cx.value), abs(run.cy.value)) else 0f

        out.rect.set(cx - width / 2f, span.top, cx + width / 2f, span.bottom)
        if (!run.classic) closeIn(run, q, out.rect)
        out.centerX = full.centerX()
        out.icon.set(icon)
        out.fullHalf = full.width() / 2f
        out.q = q
        out.lead = span.lead
        out.lag = span.lag
        out.bend = bend(run, q)
        out.flip = run.flip
        // A close tilts like a card instead of pouring back as a funnel (settings).
        out.tilt = run.tilt * run.dir
        out.perspective = run.perspective * min(1f, run.tilt) * run.dir
        // vivo's radius is the full-size window's: SurfaceFlinger scales it with the window, so at
        // the icon it is the icon's own corner (305 of a 1216 px window is 51 px on a 203 px icon).
        // The shader scales it by the width of each end (the end at the icon is much narrower than
        // the window) and by how far the height has grown (it grows behind the width), mapped onto
        // the width's scale: the corners never look too round for how narrow or short the genie is.
        val grownY = ((out.rect.height() - icon.height()) / max(1f, full.height() - icon.height())).coerceIn(0f, 1f)
        out.heightScale = lerp(icon.width() / max(1f, full.width()), 1f, grownY)
        out.radius = lerp(run.radiusIcon, run.radiusFull, (run.r?.value ?: q).coerceIn(0f, 1f))
        out.shiftX = run.shiftX + (place?.x ?: 0f)
        out.shiftY = run.shiftY + (place?.y ?: 0f)
        iconAndSplash(run, q, cy, out)

        // The row at the icon grows as q^lag (the shader's), the end at the icon as `near`.
        val rowNear = q + (q.pow(span.lag) - q) * out.bend
        return Reach(least = min(span.near, rowNear), most = max(max(q, span.far), away))
    }

    /**
     * The rows' bend ([GenieFrame.bend]): an open's, a funnel's and a v1 card's goes below
     * [NEAR_ICON]; a v2 card's from earlier, evenly, to the landing, or its tilt would come off in
     * the last ~60 ms, all of it as the icon comes in.
     */
    private fun bend(run: GenieRun, q: Float): Float {
        val near = smoothstep(q / NEAR_ICON)
        if (run.classic) return near
        // Held past 100 % the tilt stays still closer to the icon; a steeper tilt is held no differently.
        val from = max(CLOSE_BEND_LEAST, CLOSE_BEND_HELD + (1f - run.hold) * CLOSE_BEND_SPAN)
        val even = min(1f, (q / from).pow(CLOSE_BEND_POWER))
        return lerp(near, lerp(near, even, min(1f, run.tilt)), run.dir)
    }

    /**
     * How far a close from the gesture is moved off [outline] to vivo's centre ([GenieRun.follow]),
     * as SurfaceFlinger's window is: thrown, its width is at the icon's size in ~200 ms while the
     * centre, up with the finger, comes down to the icon in ~400 ms, as the home screen zooms in.
     * Tying the place to the width would make the whole close faster the harder the swipe and pull
     * it down as the finger goes up.
     */
    private fun followed(run: GenieRun, q: Float, outline: RectF): PointF {
        val icon = run.icon
        val full = run.full
        val screen = run.bounds
        val cx = outline.centerX()
        val cy = outline.centerY()
        // It stays on the screen as it shows: at the card's scale, if thrown from it ([carry]).
        val left = if (run.cardScaled) carryLeft(run, q) else 0f
        val halfW = outline.width() / 2f * (1f + (run.cardScaleX - 1f) * left)
        val halfH = outline.height() / 2f * (1f + (run.cardScaleY - 1f) * left)
        val x = lerp(icon.centerX(), full.centerX(), run.cx.value) - cx
        val y = lerp(icon.centerY(), full.centerY(), run.cy.value) - cy
        val place = PointF(
            max(screen.left + halfW - cx, min(screen.right - halfW - cx, x)),
            max(screen.top + halfH - cy, min(screen.bottom - halfH - cy, y))
        )
        if (run.classic) return place
        // vivo's centre comes in slower than the width at the end: held to it to the last, the genie
        // would land at the icon's size 20–60 px off it and drop into place after the icon had come
        // in. It lets go of the centre on its last stretch instead and lands on its own way. The
        // stretch is measured on the screen: where the card's centre and the icon's are level, as
        // for the top rows, the spring's value is many times the way left (10 for 25 px).
        val toIcon = hypot((full.centerX() - icon.centerX()) * run.cx.value, (full.centerY() - icon.centerY()) * run.cy.value)
        val u = min(1f, toIcon / (screen.height() * FOLLOW_LET_GO))
        // u(2 − u) lets go the gentlest way: the genie is never more than 4/3 as fast as the centre.
        val keep = lerp(1f, u * (2f - u), run.dir)
        place.x *= keep
        place.y *= keep
        return place
    }

    /**
     * A v2 close turns into the icon in its own outline ([GenieFrame.iconFit]): as the icon
     * comes in, the height of [outline] closes in on the icon's proportions, reaching them as it
     * lands, so the icon shows hardly stretched. The end at the icon keeps its own way (the springs
     * bring it onto the icon's edge and never past it) and only the far end comes in. The tilt is
     * left alone: it straightens with the springs, as the rows' widths come down to the icon's.
     */
    private fun closeIn(run: GenieRun, q: Float, outline: RectF) {
        val morph = (1f - smoothstep(q / CLOSE_SHAPE_START)) * run.dir
        if (morph <= 0f) return
        val icon = run.icon
        val height = outline.width() * icon.height() / max(1f, icon.width())
        val top = lerp(outline.bottom - height, outline.top, run.flip)
        outline.top = lerp(outline.top, top, morph)
        outline.bottom = lerp(outline.bottom, top + height, morph)
    }

    /** Where the icon and the splash are drawn in [out], and how much of each shows. */
    private fun iconAndSplash(run: GenieRun, q: Float, cy: Float, out: GenieFrame) {
        val icon = run.icon
        val classic = run.classic
        val mixStart = lerp(OPEN_MIX_START, if (classic) CLASSIC_MIX_START else CLOSE_MIX_START, run.dir)
        val mixEnd = lerp(OPEN_MIX_END, if (classic) CLASSIC_MIX_END else CLOSE_MIX_END, run.dir)
        out.iconMix = 1f - smoothstep((q - mixEnd) / (mixStart - mixEnd))
        out.iconFit = if (classic) 0f else run.dir
        val cx = out.rect.centerX()
        val halfW = out.rect.width() / 2f
        val halfH = halfW * icon.height() / max(1f, icon.width())
        out.iconBox.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        // The splash: the icon at its own size in the middle, on the app's background filling in.
        val midY = out.rect.centerY()
        out.splashBox.set(cx - icon.width() / 2f, midY - icon.height() / 2f, cx + icon.width() / 2f, midY + icon.height() / 2f)
        val fill = smoothstep(q / SPLASH_FILL)
        out.bg[0] = Color.red(run.background) / 255f * fill
        out.bg[1] = Color.green(run.background) / 255f * fill
        out.bg[2] = Color.blue(run.background) / 255f * fill
        out.bg[3] = fill
    }

    /** How much of the new window picture shows over the previous one, and of the splash over it. */
    fun pictures(run: GenieRun, frame: GenieFrame, now: Long) {
        frame.fade = if (run.contentFadeStart != 0L) smoothstep((now - run.contentFadeStart) / 1_000_000f / CONTENT_FADE_MS) else 1f
        if (frame.fade >= 1f) run.contentFadeStart = 0L
        // An open with no window picture yet shows the splash; the first capture fades in over it.
        frame.splash = when {
            !run.layer.hasContent -> 1f
            run.revealStart != 0L -> {
                val reveal = smoothstep((now - run.revealStart) / 1_000_000f / CONTENT_FADE_MS)
                if (reveal >= 1f) run.revealStart = 0L
                1f - reveal
            }
            else -> 0f
        }
    }

    /**
     * A genie that goes on from one moved onto the gesture's card starts there and comes back onto
     * its own way as it goes: moved in proportion to how much growth is left to its goal (all of it
     * at its first frame, none at the icon or the screen).
     */
    fun carry(run: GenieRun, frame: GenieFrame) {
        if (!run.cardScaled && run.carry == null) return
        val left = carryLeft(run, frame.q)
        if (left <= 0f) {
            if (run.cardScaled) run.cardScaled = false else run.carry = null
            run.shownMove = null
            return
        }
        val move = if (run.cardScaled) {
            // Thrown from the card: its scale shrinks to none about the genie's centre.
            val sx = 1f + (run.cardScaleX - 1f) * left
            val sy = 1f + (run.cardScaleY - 1f) * left
            val cx = frame.rect.centerX() + frame.shiftX
            val cy = frame.rect.centerY() + frame.shiftY
            GenieMove(sx, sy, cx * (1f - sx), cy * (1f - sy))
        } else {
            run.carry?.part(left) ?: return
        }
        run.shownMove = move
        moveFrame(frame, frame, move)
    }

    /**
     * A close thrown from a held open goes on from the card as vivo's goes on from an open app's
     * ([GenieRun.follow]): its centre starts where the card's is on the screen (vivo's centre
     * channels, keeping the finger's speed: up and along the swipe, then down into the icon), and
     * the genie is at the card's scale there, coming back to its own about its centre as it shrinks
     * ([carry]). Fading the card's move out with the growth, as an unthrown close does, would pull a
     * card dragged up straight down, and the throw upward would never show.
     */
    fun throwFromCard(run: GenieRun, prev: GenieRun) {
        val icon = run.icon
        val full = run.full
        // What showed last: the genie on the card.
        val shown = if (prev.cardFrom != null && prev.moved.rect.width() > 0f) prev.moved else prev.frame
        val centreX = shown.rect.centerX() + shown.shiftX
        val centreY = shown.rect.centerY() + shown.shiftY
        val q = grown(run, run.w.value)
        val span = span(run, q)
        val width = lerp(icon.width(), full.width(), q)
        run.cardScaleX = shown.rect.width() / max(1f, width)
        run.cardScaleY = shown.rect.height() / max(1f, span.bottom - span.top)
        run.cardScaled = true
        run.carry = null
        run.carryQ0 = -1f
        fun at(channel: Channel, place: Float, from: Float, to: Float) {
            if (abs(to - from) > 1f) channel.moveTo((place - from) / (to - from))
        }
        at(run.cx, centreX, icon.centerX(), full.centerX())
        at(run.cy, centreY, icon.centerY(), full.centerY())
        run.trace?.append(" | thrown from the card at %.0f/%.0f ×%.2f/%.2f: centre %.3f/%.3f v%.2f/%.2f".format(
            centreX, centreY, run.cardScaleX, run.cardScaleY, run.cx.value, run.cy.value, run.cx.speed, run.cy.speed))
    }

    /** How much of the way from the carried leg's start to its goal is left ([carry]): 1 at its first frame, 0 there. */
    private fun carryLeft(run: GenieRun, q: Float): Float {
        val goal = if (run.open) 1f else 0f
        if (run.carryQ0 < 0f) run.carryQ0 = q
        val span = abs(run.carryQ0 - goal)
        return if (span < 1e-3f) 0f else (abs(q - goal) / span).coerceIn(0f, 1f)
    }

    /**
     * [src] moved by [move] into [out] (may be the same). The shader's shape lies in the frame's own
     * space, put on the screen by the shift: the space is scaled, the shift scaled and moved.
     */
    fun moveFrame(src: GenieFrame, out: GenieFrame, move: GenieMove) {
        if (out !== src) out.set(src)
        val sx = move.sx
        val sy = move.sy
        fun RectF.scaled() = set(left * sx, top * sy, right * sx, bottom * sy)
        out.rect.scaled()
        out.icon.scaled()
        out.iconBox.scaled()
        out.splashBox.scaled()
        out.centerX *= sx
        out.fullHalf *= sx
        out.radius *= min(sx, sy)
        out.shiftX = out.shiftX * sx + move.bx
        out.shiftY = out.shiftY * sy + move.by
    }

    /** How far a width spring at [value] has grown: a close lands [LAND_EARLY] before the spring does. */
    private fun grown(run: GenieRun, value: Float): Float {
        val early = LAND_EARLY * run.dir
        return ((value - early) / (1f - early)).coerceIn(0f, 1f)
    }

    /** The genie's height for a width growth: how tall it has grown, the funnel's powers, its ends. */
    private class Span(val tall: Float, val lead: Float, val lag: Float, val far: Float, val near: Float, val top: Float, val bottom: Float)

    private fun span(run: GenieRun, q: Float): Span {
        val icon = run.icon
        val full = run.full
        // 1 while it opens; a close's deformation fades out on its way into the icon ([CLOSE_CALM]):
        // the height's lag always, the ends' powers as far as the tilt is not held.
        val settle = smoothstep(q / CLOSE_CALM)
        val calm = lerp(1f, settle, run.dir)
        val ends = lerp(1f, lerp(settle, 1f, min(1f, run.hold * run.tilt)), run.dir)
        val tall = q.pow(1f + (TALL_LAG - 1f) * calm)
        val g = run.intensity
        val lead = 1f + (1f / (1f + LEAD * g) - 1f) * ends
        val lag = 1f + LAG * g * ends * lerp(1f, if (run.classic) 1f else CLOSE_PULL, run.dir)
        // Height: the far end runs ahead, the end at the icon stays behind; both fade out near the
        // icon, where the shape is the icon's rect.
        val env = smoothstep(tall / NEAR_ICON)
        val far = tall + (tall.pow(lead) - tall) * env * lerp(1f, CLOSE_RISE, run.dir)
        val near = tall + (tall.pow(lag) - tall) * env
        var top = lerp(icon.top, full.top, lerp(far, near, run.flip))
        var bottom = lerp(icon.bottom, full.bottom, lerp(near, far, run.flip))
        val shortest = max(8f, icon.height() * 0.5f)
        if (bottom - top < shortest) {
            val anchor = lerp(bottom - shortest, top, run.flip)
            top = anchor
            bottom = anchor + shortest
        }
        return Span(tall, lead, lag, far, near, top, bottom)
    }
}
