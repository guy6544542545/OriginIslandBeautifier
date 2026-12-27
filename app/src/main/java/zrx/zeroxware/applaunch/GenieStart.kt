package zrx.zeroxware.applaunch

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.AttachedSurfaceControl
import android.view.RoundedCorner
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.isNight
import zrx.zeroxware.core.smoothstep
import zrx.zeroxware.core.typed

/**
 * How a transition of vivo's becomes the genie: whether it gets one at all, the pictures of its
 * window and icon, and the [GenieRun] made of vivo's springs, the settings and the finger's speed.
 */
internal object GenieStart {
    /** Genie intensity at 100 % [AppLaunchMotion.SETTING_STRENGTH]. */
    private const val INTENSITY = 2.2f
    /** Icon height (share of the screen) between which the funnel turns from narrowing down to up. */
    private const val FLIP_LO = 0.4f
    private const val FLIP_HI = 0.6f
    /**
     * How much faster SurfaceFlinger's window rises after the recents gesture than vivo's centre-Y
     * speed says. The launcher divides the finger's speed by a ratio from its config before sending
     * it (`n.e.p0`), and on the X300 the stock window still leaves at ~3100–3400 px/s up for the
     * −739 px/s it gets (Gmail in the grid and Chrome in the dock, fitted on screen recordings to
     * within 14–21 px over the first ~140 ms): it hangs up there for ~60 ms before it comes down.
     * Its sideways speed (`n.e.o0`) shows as sent.
     */
    private const val RISE = 4.4f
    /** The fastest a thrown window's centre starts, px/s (vivo clamps the width's at 10 000). */
    private const val FASTEST_CENTRE = 10_000f
    /** vivo's morph picture is the icon's if it came this recently. */
    private const val PICTURE_FRESH_MS = 3000L

    private val skips = AtomicInteger(0)
    /** The launcher's activity: its window is where the genie's layer hangs. */
    @Volatile var home: WeakReference<Activity>? = null
    /** The last picture vivo put on its flying icon (IconWindow.updateBuffer), and when. */
    @Volatile private var morphPicture: Bitmap? = null
    @Volatile private var morphPictureAt = 0L

    /** vivo made [bitmap], the caller's own copy, the picture of its flying icon. */
    fun iconPicture(bitmap: Bitmap) {
        morphPicture = bitmap
        morphPictureAt = System.nanoTime()
    }

    /** Logs why a transition gets no genie (counted: the log drops repeated lines). */
    fun skip(why: String): Nothing? {
        HookDiagnostics.event(AppLaunchMotion.FEATURE, "TRACE", "no genie #${skips.incrementAndGet()}: $why", once = false)
        return null
    }

    /**
     * A transition the genie can play: between the rects [icon] and [full], over the window of
     * [activity]. [from]: the genie vivo broke to start this one, which goes on from it.
     */
    private class Flight(
        val open: Boolean, val icon: RectF, val full: RectF, val from: GenieRun?,
        val activity: Activity, val root: AttachedSurfaceControl, val bounds: Rect
    )

    /** Where [vivo] flies; null if it gets no genie. */
    private fun flight(vivo: VivoTransition, scale: Float, search: Boolean): Flight? {
        if (!vivo.hasWindow) return skip("no window rects: $vivo")
        val open = vivo.open
        if (vivo.type != VivoTransition.TYPE_ICON) return skip("type ${vivo.type} $vivo open=$open")
        if (scale <= 0f) return skip("no length")
        val start = vivo.start ?: return null
        val target = vivo.target ?: return null
        // A transition vivo started from a broken one begins where that window was, not at the
        // icon or the screen: it goes on from that genie, between the same icon and screen.
        val from = if (search) null else GenieStage.brokenNow(open)
        val icon = RectF(if (open) from?.icon ?: start else target)
        val full = RectF(if (open) target else from?.full ?: start)
        if (icon.isEmpty || full.isEmpty) return skip("empty rect icon=$icon full=$full")
        val activity = home?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return skip("no launcher activity")
        val root = activity.window?.decorView?.rootSurfaceControl ?: return skip("no root surface")
        val bounds = Rect(activity.windowManager.currentWindowMetrics.bounds)
        if (bounds.isEmpty) return null
        return Flight(open, icon, full, from, activity, root, bounds)
    }

    /** The icon's [bitmap], and [source]: what it was made from, for the log. [morph]: vivo's own flying picture. */
    private class IconShot(val bitmap: Bitmap?, val morph: Bitmap?, val source: String)

    private fun iconShot(vivo: VivoTransition, flight: Flight): IconShot {
        val morph = morphPicture?.takeIf { (System.nanoTime() - morphPictureAt) / 1_000_000L < PICTURE_FRESH_MS && !it.isRecycled }
        val whole = morph ?: IconPicture.of(vivo.iconData, flight.activity)
        val own = whole?.let { IconPicture.ownPart(it, flight.icon) }
        val source = (if (morph != null) "morph " else "data ") + "${whole?.width}x${whole?.height}" +
            (if (own != null && own !== whole) " -> ${own.width}x${own.height}" else "") + " ${own?.colorSpace?.name}"
        return IconShot(own, morph, source)
    }

    /**
     * A transition about to go to SurfaceFlinger: decides whether it gets the genie and gathers
     * what the genie needs. Changes the transition (its window clear, vivo's icon off) only once
     * all of it is there.
     */
    fun prepare(vivo: VivoTransition, scale: Float, searchIcon: Bitmap?): GenieRun? {
        val flight = flight(vivo, scale, searchIcon != null) ?: return null
        val targets = vivo.leashes
        val content = if (flight.open) vivo.standInPicture()
        else targets.firstNotNullOfOrNull { WindowShots.capture(it, flight.bounds, 1f) } ?: return skip("close: no capture of ${targets.size} targets")
        // Search has no flying icon of its own. Use the same icon-to-window blend with straight
        // edges for an ordinary open when the genie is off.
        val plain = searchIcon != null && !SettingCache.on(AppLaunchMotion.SETTING)
        val icon = if (searchIcon == null) iconShot(vivo, flight)
            else IconShot(searchIcon, null, if (plain) "search plain" else "search genie")
        if (content == null && icon.bitmap == null) return skip("no picture")
        if (!vivo.hasAlpha) {
            content?.closeIfOwned()
            return skip("no alpha channel")
        }
        // On a wide-gamut display the layer draws in Display P3, as the launcher's window does.
        val wide = runCatching { flight.activity.display?.isWideColorGamut == true }.getOrDefault(false)
        // The search window is a sibling above the launcher's window. Both live under the
        // home task's transition leash. Without that leash leave the actual app visible.
        val parent = if (searchIcon != null) vivo.homeLeash ?: run {
            content?.closeIfOwned()
            return skip("search: no home leash")
        } else null
        val layer = flight.from?.layer ?: GenieStage.attachLayer(flight.root, flight.bounds, wide, parent) ?: run {
            content?.closeIfOwned()
            return null
        }
        // From here on the genie takes the window.
        vivo.clearWindow()
        vivo.hideIcon()
        val run = createRun(vivo, flight, layer, content, icon, scale, plain)
        run.targets += targets
        // The morph picture is this transition's: the next one waits for vivo's own.
        if (icon.morph != null && morphPicture === icon.morph) morphPicture = null
        return run
    }

    private fun createRun(
        vivo: VivoTransition, flight: Flight, layer: GenieLayer, content: WindowShots.Shot?, iconShot: IconShot, scale: Float, plain: Boolean
    ): GenieRun {
        val open = flight.open
        val icon = flight.icon
        val full = flight.full
        val from = flight.from
        // The full-size window ends as the screen shows it: its corners are the display's, never rounder.
        val corner = displayCorner(flight.activity)
        val vivoRadius = vivo.radius
        val vivoRadiusFull = vivoRadius?.let { if (open) it.second else it.first } ?: 0f
        val vivoRadiusIcon = vivoRadius?.let { if (open) it.first else it.second } ?: 0f
        // At the icon the window lands on the icon's picture: its corners are no rounder than the
        // picture's own (vivo's icons are squircles, flatter than vivo's round corner there).
        val pictureRadius = iconShot.bitmap?.let { bitmap -> IconPicture.corner(bitmap)?.let { it * full.width() / bitmap.width } }
        val iconY = (icon.centerY() - full.top) / max(1f, full.height())
        // A close from the recents gesture starts at the finger's speed ([throwIn]).
        val swiped = !open && vivo.speed(VivoTransition.WIDTH) != 0f
        val gesture = swiped && from == null
        // The gesture took the open over and threw the card home: the close goes on from the card.
        val thrown = swiped && from?.held == true
        val at = if (open) 0f else 1f
        val run = GenieRun(
            layer = layer,
            icon = icon,
            full = full,
            open = open,
            scale = scale,
            intensity = if (plain) 0f else INTENSITY * SettingCache.int(AppLaunchMotion.SETTING_STRENGTH, AppLaunchMotion.STRENGTH_DEFAULT).coerceIn(AppLaunchMotion.STRENGTHS.typed()) / 100f,
            tilt = SettingCache.int(AppLaunchMotion.SETTING_TILT, AppLaunchMotion.TILT_DEFAULT).coerceIn(AppLaunchMotion.TILTS_TYPED) / 100f,
            perspective = SettingCache.int(AppLaunchMotion.SETTING_PERSPECTIVE, AppLaunchMotion.PERSPECTIVE_DEFAULT).coerceIn(AppLaunchMotion.PERSPECTIVES.typed()) / 100f,
            hold = SettingCache.int(AppLaunchMotion.SETTING_HOLD, AppLaunchMotion.HOLD_DEFAULT).coerceIn(AppLaunchMotion.HOLDS.typed()) / 100f,
            classic = SettingCache.int(AppLaunchMotion.SETTING_STYLE, AppLaunchMotion.STYLE_DEFAULT) == AppLaunchMotion.STYLE_V1,
            flip = smoothstep((FLIP_HI - iconY) / (FLIP_HI - FLIP_LO)),
            cx = vivo.channel(VivoTransition.CENTRE_X, at),
            cy = vivo.channel(VivoTransition.CENTRE_Y, at),
            w = vivo.channel(VivoTransition.WIDTH, at),
            h = vivo.channel(VivoTransition.HEIGHT, at),
            r = if (vivo.hasRadius) vivo.channel(VivoTransition.RADIUS, at) else null,
            follow = gesture || thrown || from?.follow == true,
            radiusIcon = from?.radiusIcon ?: pictureRadius?.let { if (vivoRadiusIcon > 0f) min(it, vivoRadiusIcon) else it } ?: vivoRadiusIcon,
            radiusFull = from?.radiusFull ?: if (corner > 0f) min(vivoRadiusFull, corner) else vivoRadiusFull,
            iconBitmap = iconShot.bitmap ?: from?.iconBitmap,
            content = content,
            bounds = flight.bounds,
            background = vivo.taskBackground() ?: themeBackground(flight.activity)
        )
        from?.let { prev ->
            run.from = prev
            prev.taken = true
            run.channels.zip(prev.channels).forEach { (next, old) -> next.continueFrom(old) }
            // Held, it went with the card: its own springs' speed is long gone.
            if (prev.held) run.channels.forEach { it.kick(0f) }
        }
        if (gesture || thrown) throwIn(run, vivo, from?.takeIf { thrown && it.cardTo != null })
        // A thrown window is moving already: its clock runs from the first frame, with no ease-in.
        if (gesture) run.easing = false
        run.springs = "cx ${run.cx} cy ${run.cy} w ${run.w} h ${run.h} r ${run.r?.spring} ${vivoRadius?.first}..${vivoRadius?.second} " +
            "corner $corner picture $pictureRadius" + (from?.let { " | goes on from #${it.handle} at w=%.3f".format(it.w.value) } ?: "")
        run.motion = "${vivo.describe()} start ${vivo.start} target ${vivo.target}"
        run.iconSource = iconShot.source
        return run
    }

    /**
     * Starts a close from the recents gesture at the finger's speed: vivo sends each channel's, and
     * SurfaceFlinger keeps the window going at it. The width's (~−6000 px/s on a hard swipe on the
     * X300) shrinks the window to the icon's size in ~200 ms; the centre's (up, −700…−2300 px/s, and
     * sideways toward the icon) keep it up and moving on its own springs, which bring it down to the
     * icon in ~400 ms, as the home screen zooms in. [card]: the genie the gesture threw home as a
     * card ([GenieShape.throwFromCard]). The width is the genie's at the card's scale, so the
     * finger's speed is the genie's divided by it.
     */
    private fun throwIn(run: GenieRun, vivo: VivoTransition, card: GenieRun?) {
        val share = SettingCache.int(AppLaunchMotion.SETTING_THROW, AppLaunchMotion.THROW_DEFAULT).coerceIn(AppLaunchMotion.THROWS.typed()) / 100f
        val scale = card?.let { GenieCard.move(it, System.nanoTime())?.sx } ?: 1f
        fun kick(channel: Channel, speed: Float, span: Float) {
            if (abs(span) > 1f) channel.kick(speed * share / span)
        }
        val sideways = vivo.speed(VivoTransition.CENTRE_X)
        val up = vivo.speed(VivoTransition.CENTRE_Y) * RISE
        kick(run.w, vivo.speed(VivoTransition.WIDTH) / max(0.2f, scale), run.full.width() - run.icon.width())
        kick(run.cx, sideways.coerceIn(-FASTEST_CENTRE, FASTEST_CENTRE), run.full.centerX() - run.icon.centerX())
        kick(run.cy, up.coerceIn(-FASTEST_CENTRE, FASTEST_CENTRE), run.full.centerY() - run.icon.centerY())
    }

    private fun themeBackground(activity: Activity): Int =
        if (activity.resources.configuration.isNight) Color.BLACK else Color.WHITE

    /** The display's smallest corner radius (px), 0 if it has none. */
    private fun displayCorner(activity: Activity): Float = runCatching {
        val display = activity.display ?: return 0f
        listOf(
            RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT,
            RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT,
        )
            .mapNotNull { display.getRoundedCorner(it)?.radius?.takeIf { r -> r > 0 } }
            .minOrNull()?.toFloat() ?: 0f
    }.getOrDefault(0f)
}
