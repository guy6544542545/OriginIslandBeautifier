package zrx.zeroxware.applaunch

import android.graphics.RectF

/** One frame of the genie ([GenieLayer]), in screen pixels. */
internal class GenieFrame {
    /** The window's vertical span (left and right unused). */
    val rect = RectF()
    /** The middle of the full-size window. */
    var centerX = 0f
    val icon = RectF()
    var fullHalf = 0f
    var q = 0f
    var lead = 1f
    var lag = 1f
    /**
     * How far the rows bend from the width's growth toward their powers, [lead] to [lag] (1: in
     * full). At 0 every row grows as the width does: the rect between the icon's and the window's.
     */
    var bend = 1f
    var flip = 0f
    /**
     * 0: each row grows with its own k (the funnel); 1: the rows between the two ends grow in
     * step with them, so the sides are straight and the window tilts instead of bending.
     */
    var tilt = 0f
    /** How much the content is foreshortened toward the narrower end, as a card tilted away. */
    var perspective = 0f
    /** The full-size window's corner radius now; the shader scales it to each end of the genie. */
    var radius = 0f
    /** How far the height has grown, on the width's scale (icon width / screen width to 1). */
    var heightScale = 1f
    /** How much of the new content shows over the previous one (1 = only the new one). */
    var fade = 1f
    var iconMix = 0f
    /** Where the icon is drawn: its own proportions, at the springs' middle and width. */
    val iconBox = RectF()
    /**
     * 0: the icon is drawn in [iconBox] and the rest of the genie fades out around it (an open);
     * 1: it lies on the genie's own outline as the content does, tilt and perspective included,
     * so the window turns into it with nothing fading around it (a close).
     */
    var iconFit = 0f
    /** The whole genie moved by this much (the home screen's page carrying it). */
    var shiftX = 0f
    var shiftY = 0f
    /**
     * How much the splash covers the window (an open with no window picture yet): the app's
     * background [bg] (premultiplied RGBA) with the icon at its own size in [splashBox].
     */
    var splash = 0f
    val bg = FloatArray(4)
    val splashBox = RectF()

    fun set(f: GenieFrame) {
        rect.set(f.rect)
        centerX = f.centerX
        icon.set(f.icon)
        fullHalf = f.fullHalf
        q = f.q
        lead = f.lead
        lag = f.lag
        bend = f.bend
        flip = f.flip
        tilt = f.tilt
        perspective = f.perspective
        radius = f.radius
        heightScale = f.heightScale
        fade = f.fade
        iconMix = f.iconMix
        iconBox.set(f.iconBox)
        iconFit = f.iconFit
        shiftX = f.shiftX
        shiftY = f.shiftY
        splash = f.splash
        f.bg.copyInto(bg)
        splashBox.set(f.splashBox)
    }
}
