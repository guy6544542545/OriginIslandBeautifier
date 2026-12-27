package zrx.zeroxware.notificationcenter

import kotlin.math.max
import kotlin.math.min
import zrx.zeroxware.core.smoothstep

/**
 * How the sheet's wallpaper ([SheetWall]) and its glass ([SheetPane]) share the sheet as it comes
 * and goes. [glassOnly]: the sheet has no wallpaper.
 */
internal class WallFade(private val glassOnly: () -> Boolean) {
    /** The wallpaper's presence, 0..1, linear in time: up to [BLURRED_SHARE] its blurred copy fades in, then it comes into focus. */
    private var wall = 0f
    /** Going up with the wallpaper in: it stays where it is and [frost] brings the glass over it. */
    private var kept = false
    /** The glass over the kept wallpaper, 0..1. */
    var frost = 0f
        private set

    val any get() = wall > 0f
    /** The wallpaper's alpha. */
    val shown get() = smoothstep(wall / BLURRED_SHARE)
    /** How sharp it is, 0 blurred to 1 in focus. */
    val sharp get() = smoothstep((wall - BLURRED_SHARE) / (1f - BLURRED_SHARE))

    /** Out at once, or [whole] in. */
    fun set(whole: Boolean) {
        wall = if (whole) 1f else 0f
        kept = false
        frost = 0f
    }

    /**
     * Down and let go, the wallpaper fades in behind the sheet (a glass one stays glass, and the
     * wallpaper fades out when that is switched on meanwhile). True while it still changes.
     */
    fun comeIn(dt: Float): Boolean {
        var moving = false
        // Caught on its way up and let go open again: the glass leaves the wallpaper.
        if (frost > 0f) {
            frost = max(0f, frost - dt / OUT_S)
            moving = true
        }
        if (frost == 0f) kept = false
        val goal = if (glassOnly()) 0f else 1f
        if (wall != goal) {
            wall = if (wall < goal) min(goal, wall + dt / IN_S) else max(goal, wall - dt / OUT_S)
            moving = true
        }
        return moving
    }

    /**
     * Going up, as iOS's cover sheet: the wallpaper stands still, the glass comes over it and moves
     * over it with the finger; once the sheet is on its way out ([gone]) the wallpaper gives way to
     * the screen beneath. A wallpaper still coming in (the sheet swiped up right after it was let
     * go) comes in fully meanwhile, or the app would show through the glass. With no wallpaper the
     * sheet is glass anyway.
     */
    fun goUp(dt: Float, gone: Boolean) {
        if (any && !glassOnly()) kept = true
        if (kept) frost = min(1f, frost + dt / OUT_S)
        wall = when {
            gone -> max(0f, wall - dt / GONE_S)
            kept -> min(1f, wall + dt / IN_S)
            else -> max(0f, wall - dt / OUT_S)
        }
    }

    private companion object {
        /** The wallpaper comes in over this, s, for the first [BLURRED_SHARE] of it blurred. */
        const val IN_S = 0.4f
        const val BLURRED_SHARE = 0.5f
        /** Going up, the glass comes over the wallpaper (or the wallpaper gives way to it) over this, s. */
        const val OUT_S = 0.25f
        /** On the sheet's way out its wallpaper gives way to the screen beneath this fast, s: the app's zoom ([SheetExit]) shows. */
        const val GONE_S = 0.15f
    }
}
