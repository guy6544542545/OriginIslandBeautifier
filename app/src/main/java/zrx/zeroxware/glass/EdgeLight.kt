package zrx.zeroxware.glass

import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import zrx.zeroxware.core.HookDiagnostics

/** The rotation vivo gives each glass view's edge light, for [GlassMotion] to add the tilt to. */
internal object EdgeLight {
    /** The rotation vivo last gave a view's edge light, and how often it has changed lately. */
    private class Rotation(var rotation: Float, var changes: Int = 0, var since: Long = 0L)

    private val rotations = weakMap<Rotation>()

    /**
     * Views given glass by a preset id (setMaterial(Int, ...)), as most notification cards are:
     * their edge light is set up inside the framework, at rotation 0.
     */
    private val presets = weakViews()

    /**
     * Views whose edge light vivo turns by a sensor of its own (TrailInnerStrokeEffect with
     * setEnableRotateEdgeBySensor): the tiles and sliders of the control center, from 680 ms after
     * the panel opens (QSEffectManager), and the keys of the PIN pad. [GlassMotion] on top of that
     * would turn the same edge twice, so these views are left to vivo for good: the panel then
     * opens with vivo's angle and nothing takes over half a second later.
     */
    private val turnedByVivo = weakViews()

    /** Glass views with a plain edge light and the rotation vivo gave it. */
    fun rotations(): List<Pair<View, Float>> {
        val set = synchronized(rotations) { rotations.entries.filter { it.key !in turnedByVivo }.map { it.key to it.value.rotation } }
        val seen = set.mapTo(HashSet()) { it.first }
        return set + synchronized(presets) { presets.filter { it !in seen && it !in turnedByVivo } }.map { it to 0f }
    }

    /** [view] gets its glass, and with it its edge light, from a preset. */
    fun preset(view: View) {
        presets += view
    }

    /** A preset set again puts the edge light back at vivo's angle: the tilt returns at once instead of jumping in with the next refresh. */
    fun presetSet(view: View) {
        if (view !in turnedByVivo) GlassMotion.turn(view, rotations[view]?.rotation ?: 0f)
    }

    /**
     * Notes the [rotation] vivo gives [view]'s edge light, through the rotation setter or the
     * full one, and says whether vivo turns that light itself. One call or a new value now and
     * then is setup (vivo's effect repeats its rotation with every press or swipe); a value that
     * keeps changing is its sensor, which vivo animates at 30 fps over 100 ms per reading. Replays
     * of a kept call carry the rotation it had.
     */
    fun vivoTurns(view: View, rotation: Float): Boolean {
        if (view in turnedByVivo) return true
        val seen = synchronized(rotations) { rotations.getOrPut(view) { Rotation(rotation) } }
        if (abs(rotation - seen.rotation) < 1e-4f) return false
        val now = SystemClock.uptimeMillis()
        if (now - seen.since > TURNING_WINDOW_MS) {
            seen.changes = 0
            seen.since = now
        }
        seen.rotation = rotation
        if (++seen.changes < TURNING_CHANGES) return false
        turnedByVivo += view
        HookDiagnostics.event(GlassStyleHook.FEATURE, "OWN_LIGHT", "${view.javaClass.simpleName}: vivo turns its edge light by its own sensor")
        // Whatever the tilt added comes off; the call being made sets vivo's angle.
        GlassMotion.restore(view, rotation)
        return true
    }

    /** This many rotation changes within the window mean vivo is turning the light itself. */
    private const val TURNING_CHANGES = 2
    private const val TURNING_WINDOW_MS = 1_000L
}
