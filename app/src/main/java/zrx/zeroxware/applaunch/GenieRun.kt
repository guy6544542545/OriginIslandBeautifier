package zrx.zeroxware.applaunch

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.view.SurfaceControl
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import zrx.zeroxware.core.SettingCache

/**
 * One window's genie, from vivo's start call to the hand-over: what vivo sent, and how far it has
 * come. [GenieStage] plays it, [GenieShape] turns its springs into a frame, and [GenieCard] keeps it
 * while the recents gesture holds the window.
 */
internal class GenieRun(
    /** The layer this genie is drawn on. */
    val layer: GenieLayer,
    val icon: RectF,
    val full: RectF,
    @Volatile var open: Boolean,
    val scale: Float,
    val intensity: Float,
    /** The close's tilt, perspective and how much tilt it keeps to the icon, 0..1 (settings). */
    val tilt: Float,
    val perspective: Float,
    val hold: Float,
    /** The close is [AppLaunchMotion.STYLE_V1]'s. */
    val classic: Boolean,
    val flip: Float,
    val cx: Channel,
    val cy: Channel,
    val w: Channel,
    val h: Channel,
    val r: Channel?,
    /**
     * The genie's place follows vivo's centre springs, as SurfaceFlinger's window (a close from the
     * recents gesture, one it threw from a held open, and whatever goes on from them); otherwise
     * it comes from the width alone.
     */
    val follow: Boolean,
    val radiusIcon: Float,
    val radiusFull: Float,
    val iconBitmap: Bitmap?,
    /** The window's first picture: vivo's stand-in (not ours to close) or a capture (ours). */
    val content: WindowShots.Shot?,
    val bounds: Rect,
    /** The app's background (ARGB), for the splash of an open with no window picture yet. */
    val background: Int
) {
    val frame = GenieFrame()
    @Volatile var handle = -1
    /** The app's leashes (SurfaceFlinger keeps them transparent while the genie shows them). */
    val targets = CopyOnWriteArrayList<SurfaceControl>()
    val started = System.nanoTime()
    var legStart = started
    /** The first leg's clock eases in; a reversed leg goes on at full speed. */
    var easing = true
    /** The shape: 0 an open's, 1 a close's; in between while the animation turns around. */
    var dir = if (open) 0f else 1f
    var turnFrom = dir
    var turnStart = 0L
    var frames = 0
    /** SurfaceFlinger has stopped animating the window (recents took it, a cancel): it is ours to show. */
    @Volatile var released = false
    /** SurfaceFlinger let go of the open before the hand-over: the genie keeps its last frame. */
    @Volatile var interrupted = false
    /** When vivo broke this animation to start the next one from where the window is (0: never). */
    @Volatile var broken = 0L
    /** The next transition went on from this genie: it took its layer and its window. */
    @Volatile var continued = false
    /** Broken by the recents gesture: the genie stands in for its card ([GenieCard.standIn]). */
    @Volatile var held = false
    /** The gesture's card updates kept clear while it stood in (for the trace). */
    @Volatile var cardCalls = 0
    /** A transition was prepared to go on from it (it begins on the genie thread a little later). */
    @Volatile var taken = false
    /** Held, its card was given back (by [GenieCard]). */
    @Volatile var givenBack = false
    /**
     * Given back with the finger still down: when the card starts coming in (ahead of now while
     * vivo still moves it), why, and whether it is all in.
     */
    @Volatile var backStart = 0L
    var backWhy = ""
    @Volatile var backDone = false
    /** When it was given back with the finger still down: the genie fits onto the card from then. */
    @Volatile var backAsked = 0L
    /** The card's last move between two of its updates, px (largest edge). */
    @Volatile var cardStep = Float.MAX_VALUE
    /**
     * Held: the card's rect when the gesture took the genie (the genie's own, [GenieCard.handBack])
     * and where the card is now. The genie goes along ([GenieCard.onCard]).
     */
    @Volatile var cardFrom: RectF? = null
    @Volatile var cardTo: RectF? = null
    /**
     * The card's first rect: vivo takes the genie's width and top but the screen's proportions, so
     * it is taller than a genie midway out. The genie goes along with the card from there; stretched
     * onto it, its bottom would jump by 60–90 px as the swipe starts.
     */
    @Volatile var cardStart: RectF? = null
    /** The card grew from a point and the genie waited for it since, ns; when it caught up, ns. */
    @Volatile var cardWaitedAt = 0L
    @Volatile var cardCaught = 0L
    /** The held frame, moved onto the card. */
    val moved = GenieFrame()
    /** Going on from a genie moved onto the card: that move at this leg's start ([GenieShape.carry]), and the growth then. */
    var carry: GenieMove? = null
    var carryQ0 = -1f
    /**
     * Thrown from the card ([GenieShape.throwFromCard]): the card's scale of the genie, shrinking to
     * none about the genie's centre as it goes; its centre is vivo's, on the screen.
     */
    var cardScaled = false
    var cardScaleX = 1f
    var cardScaleY = 1f
    /** The move the last frame was drawn with. */
    var shownMove: GenieMove? = null
    /** The broken genie this one goes on from. */
    var from: GenieRun? = null
    /** Who let go of the window (for the trace). */
    @Volatile var letGo = ""
    /** How far the home screen's page has carried the window (vivo's offset, px). */
    @Volatile var shiftX = 0f
    @Volatile var shiftY = 0f
    /** How long the start call was held: preparing + waiting for the genie's first frame (ms). */
    var heldMs = ""
    /** The open asked SurfaceFlinger to fade the real window in over the genie. */
    var handedOver = false
    var handedOverAt = 0L
    @Volatile var sfEnded = false
    var sfEndedAt = 0L
    var contentFadeStart = 0L
    /** When the first window picture came, if the genie started without one. */
    var revealStart = 0L
    var captureDue = 0L
    var capturing = false
    var captures = 0
    var captureMs = 0L
    var handOverMs = -1L
    var landedAtMs = -1L
    var iconSource = ""
    /** vivo's channels as sent, and the springs read from them (for the log). */
    var motion = ""
    var springs = ""
    var reversals = 0
    var finished = false
    /** Written from vivo's, binder and main threads as well as the genie thread: a synchronized buffer. */
    val trace: StringBuffer? = if (SettingCache.on(SETTING_TRACE) && traced.getAndIncrement() < TRACED_RUNS) StringBuffer() else null
    /** The genie's rect on the screen as last drawn, published for vivo's threads. */
    @Volatile var shownRect: RectF? = null
    /** Counted down once the genie's first frame went out (or it never will). */
    val shown = CountDownLatch(1)
    val channels get() = listOfNotNull(cx, cy, w, h, r)

    /** The moment [nanos] (`System.nanoTime`) in ms since the run started. */
    fun msAt(nanos: Long) = (nanos - started) / 1_000_000L

    /** How long ago it started, ms. */
    val ageMs get() = msAt(System.nanoTime())

    /** The run in one line for the log, and its trace if it has one. */
    fun summary(why: String): String {
        val picture = content?.let { it.space?.name ?: "untagged" }
        return "#$handle ${if (open) "open" else "close"} $why: $frames frames in $ageMs ms, hand-over at $handOverMs ms, " +
            "landed at $landedAtMs ms, sf end ${if (sfEnded) msAt(sfEndedAt) else -1} ms, held $heldMs ms, reversals $reversals, " +
            "captures $captures (last $captureMs ms), content $picture, icon $iconSource, ${if (classic) "v1" else "v2"}, $motion" +
            (trace?.let { "\n$it" } ?: "")
    }

    private companion object {
        /**
         * Runs whose springs and SurfaceFlinger's progress go to the log, to check the genie keeps
         * step, while [SETTING_TRACE] is 1 (`settings put global zeroxware_app_genie_trace 1`): each
         * traced frame asks SurfaceFlinger for its progress.
         */
        const val TRACED_RUNS = 6
        const val SETTING_TRACE = "zeroxware_app_genie_trace"
        val traced = AtomicInteger(0)
    }
}

/** A move of the genie on the screen: x → sx·x + bx, y → sy·y + by. */
internal class GenieMove(val sx: Float, val sy: Float, val bx: Float, val by: Float) {
    /** [weight] of the way from staying put to this. */
    fun part(weight: Float) = GenieMove(1f + (sx - 1f) * weight, 1f + (sy - 1f) * weight, bx * weight, by * weight)

    /** This, then [next]. */
    fun then(next: GenieMove) = GenieMove(next.sx * sx, next.sy * sy, next.sx * bx + next.bx, next.sy * by + next.by)

    override fun toString() = "%.2f×%.2f%+.0f%+.0f".format(sx, sy, bx, by)

    companion object {
        /** Puts the rect [from] onto [to], each axis on its own. */
        fun of(from: RectF, to: RectF): GenieMove {
            val kx = to.width() / max(1f, from.width())
            val ky = to.height() / max(1f, from.height())
            return GenieMove(kx, ky, to.left - from.left * kx, to.top - from.top * ky)
        }
    }
}
