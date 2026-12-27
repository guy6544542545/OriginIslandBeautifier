package zrx.zeroxware.applaunch

import android.graphics.RectF
import android.hardware.HardwareBuffer
import android.view.SurfaceControl
import java.lang.ref.WeakReference
import kotlin.math.sqrt
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.allFields
import zrx.zeroxware.core.hierarchy
import zrx.zeroxware.core.requireField
import zrx.zeroxware.glass.MorphGlass

/**
 * One of vivo's transitions on its way to SurfaceFlinger (`apptransition.sfanim.Transition` and its
 * `WindowTransition`), read and changed by reflection: the parcel's field names are obfuscated.
 */
internal class VivoTransition private constructor(private val transition: Any, private val base: Class<*>) {
    /** The class with the window's rects and channels; null for a transition of something else. */
    private val window = transition.javaClass.hierarchy().firstOrNull { owner -> owner.declaredFields.any { it.name == "q" } }
    /** The start and target rects (`a`, `b`) and the channels centX, centY, width, height (`c`..`f`). */
    private val rects by lazy { window?.requireField("q")?.get(transition) }
    /** The corner radius of the full-size window, a channel of its own. */
    private val radiusChannel by lazy { runCatching { window!!.requireField("s").get(transition) }.getOrNull() }
    /** The window's alpha channel (`WindowVTransition.r`: start `b`, end `c`, delay `d`); null if it has none. */
    private val alpha by lazy {
        runCatching { window!!.requireField("r").get(transition)?.takeIf { it.javaClass.requireField("a").get(it) == "alpha" } }.getOrNull()
    }

    val hasWindow get() = window != null
    val hasAlpha get() = alpha != null
    val type get() = base.requireField("a").getInt(transition)
    val open get() = base.requireField("d").getBoolean(transition)
    /** SurfaceFlinger's callback binder. */
    val callback: Any? get() = runCatching { base.requireField("e").get(transition) }.getOrNull()
    /** How much slower than vivo's own timing the transition plays. */
    var durationScale: Float
        get() = base.requireField("f").getFloat(transition)
        set(value) = base.requireField("f").setFloat(transition, value)
    val start get() = rects?.let { it.javaClass.requireField("a").get(it) as? RectF }
    val target get() = rects?.let { it.javaClass.requireField("b").get(it) as? RectF }

    private val targets by lazy {
        (base.requireField("g").get(transition) as? List<*>).orEmpty().filterNotNull()
    }

    private fun isHome(target: Any) = target.javaClass.getField("activityType").getInt(target) == ACTIVITY_HOME

    /** The windows it moves (`RemoteAnimationTarget`s), the home screen's left out. */
    val apps by lazy { targets.filterNot(::isHome) }

    private fun leash(target: Any): SurfaceControl? {
        val leash = target.javaClass.getField("leash").get(target) ?: return null
        return leash.javaClass.getMethod("getSurfaceControl").invoke(leash) as? SurfaceControl
    }

    val leashes get() = apps.mapNotNull(::leash)
    val homeLeash get() = targets.firstOrNull(::isHome)?.let(::leash)?.takeIf { it.isValid }

    /** The picture of the stand-in vivo shows for a window that is still to come; null without one. */
    fun standInPicture(): WindowShots.Shot? =
        (base.requireField("h").get(transition) as? List<*>).orEmpty().filterNotNull().firstNotNullOfOrNull { standInPicture(it) }

    /** `u.a`: the HardwareBuffer the stand-in shows, held in a weak reference. */
    private fun standInPicture(standIn: Any): WindowShots.Shot? = runCatching {
        val ref = standIn.javaClass.allFields()
            .firstOrNull { WeakReference::class.java.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }?.get(standIn) as? WeakReference<*>
        val buffer = ref?.get() as? HardwareBuffer ?: return null
        if (buffer.isClosed) return null
        WindowShots.Shot(buffer, null, owned = false)
    }.getOrNull()

    /** The background the app's task describes (what its splash screen shows), if opaque. */
    fun taskBackground(): Int? = apps.firstNotNullOfOrNull { target ->
        runCatching {
            val info = target.javaClass.getField("taskInfo").get(target)
            val description = info.javaClass.requireField("taskDescription").get(info)
            val color = description.javaClass.getMethod("getBackgroundColor").invoke(description) as Int
            color.takeIf { it ushr 24 == 255 }
        }.getOrNull()
    }

    /** The data of a channel of the window: [CENTRE_X], [CENTRE_Y], [WIDTH], [HEIGHT] or [RADIUS]. */
    private fun data(channel: String): Any? =
        if (channel == RADIUS) radiusChannel else runCatching { rects?.let { it.javaClass.requireField(channel).get(it) } }.getOrNull()

    /** The channel as the genie runs it, from [start] (0 at the icon, 1 at the full window). */
    fun channel(name: String, start: Float) = data(name).let { Channel(Spring.of(it), Curve.of(it), start) }

    /** The speed a channel starts at, px/s (`u.o.h`): the finger's after the recents gesture. */
    fun speed(channel: String) = data(channel)?.let { runCatching { it.javaClass.requireField("h").getFloat(it) }.getOrNull() } ?: 0f

    /** The window's corner radius where the transition starts and where it ends. */
    val radius: Pair<Float, Float>? get() = radiusChannel?.let { data ->
        runCatching { data.javaClass.requireField("b").getFloat(data) to data.javaClass.requireField("c").getFloat(data) }.getOrNull()
    }
    val hasRadius get() = radiusChannel != null

    /** Each channel's start, end and start speed, for the log. */
    fun describe() = listOf(CENTRE_X, CENTRE_Y, WIDTH, HEIGHT).joinToString(" ") { name ->
        val data = data(name) ?: return@joinToString "$name -"
        runCatching {
            fun get(field: String) = data.javaClass.requireField(field).getFloat(data)
            "%s %.3f..%.3f v%.3f".format(name, get("b"), get("c"), get("h"))
        }.getOrDefault("$name ?")
    }

    /**
     * SurfaceFlinger keeps the real window transparent the whole way, from its first frame on: no
     * delay, and no progress the fade waits for (an open or a close otherwise shows the window at
     * full alpha until then).
     */
    fun clearWindow() {
        val alpha = alpha ?: return
        alpha.javaClass.requireField("b").setFloat(alpha, 0f)
        alpha.javaClass.requireField("c").setFloat(alpha, 0f)
        alpha.javaClass.requireField("d").setInt(alpha, 0)
        runCatching {
            window!!.requireField("l").setFloat(transition, -1f)
            window.requireField("m").setFloat(transition, -1f)
            window.requireField("n").setBoolean(transition, false)
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "alpha start: $it") }
    }

    /**
     * vivo's icon over the window: the transition's `IconAnimData`, the only field type with the
     * icon's layer, buffer and rect.
     */
    val iconData: Any? by lazy {
        runCatching {
            transition.javaClass.allFields()
                .firstOrNull { holder ->
                    val types = holder.type.declaredFields.map { it.type.name }
                    RectF::class.java.name in types && SurfaceControl::class.java.name in types && "android.graphics.GraphicBuffer" in types
                }
                ?.apply { isAccessible = true }?.get(transition)
        }.getOrNull()
    }

    /**
     * Switches vivo's icon over the window off (its isShow, `a`). Its layer (IconWindow) stays
     * where the launcher hung it, clear, at the top left corner, as SurfaceFlinger then leaves it
     * alone. [MorphGlass] may have given it a blur, which would show there as a frosted square.
     */
    fun hideIcon() {
        val data = iconData ?: return
        runCatching {
            data.javaClass.requireField("a").setBoolean(data, false)
            data.javaClass.allFields()
                .filter { it.type == SurfaceControl::class.java }
                .mapNotNull { f ->
                    f.isAccessible = true
                    f.get(data) as? SurfaceControl
                }
                .forEach { MorphGlass.clearBlur(it) }
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "vivo's icon stays over the window: $it") }
    }

    override fun toString(): String = transition.javaClass.name

    /** The springs and rects of a reversed leg. */
    class Leg(val springs: List<Spring?>, val curves: List<Curve?>, val start: RectF?, val target: RectF?)

    companion object {
        /** [type] of an icon transition (vivo's `WIN_TOF_ICON`). */
        const val TYPE_ICON = 1
        private const val ACTIVITY_HOME = 2

        const val CENTRE_X = "c"
        const val CENTRE_Y = "d"
        const val WIDTH = "e"
        const val HEIGHT = "f"
        const val RADIUS = "s"

        /** [transition] as vivo hands it to `AnimationServer`; null if it is none. */
        fun of(transition: Any): VivoTransition? =
            transition.javaClass.hierarchy().firstOrNull { it.name == "apptransition.sfanim.Transition" }?.let { VivoTransition(transition, it) }

        /** The leg a reverse call describes in its arguments. */
        fun reversedLeg(args: Array<Any?>): Leg? {
            val third = args[2]
            if (third is FloatArray) {
                // reverseAppWindow(handle, open, springParams[24], delays, startRect, targetRect, ...):
                // per channel (centX, centY, width, height) a damping ratio at i and a stiffness at i + 6.
                val delays = args[3] as? LongArray
                val springs = (0..3).map { i ->
                    val damping = third.getOrNull(i) ?: return@map null
                    val stiffness = third.getOrNull(i + 6) ?: return@map null
                    if (damping <= 0f || stiffness <= 0f) null
                    else Spring(sqrt(stiffness), damping.coerceIn(0.05f, 4f), if (i == 3) (delays?.getOrNull(1) ?: 0L).toFloat() else 0f)
                }
                return Leg(springs, emptyList(), args[4] as? RectF, args[5] as? RectF)
            }
            // A spring set (`u.k` / `u.t`): its rect holder has the rects at a, b and the channels at c..f.
            val holder = valuesOf(third ?: return null)
                .firstOrNull { value ->
                    val names = value.javaClass.declaredFields.filter { it.type == RectF::class.java }.map { it.name }
                    "a" in names && "b" in names
                } ?: return null
            fun get(name: String) = runCatching { holder.javaClass.requireField(name).get(holder) }.getOrNull()
            val channels = listOf(CENTRE_X, CENTRE_Y, WIDTH, HEIGHT).map { get(it) }
            val springs = channels.map { it?.let { channel -> Spring.of(channel) } }
            return Leg(springs, channels.map { Curve.of(it) }, get("a") as? RectF, get("b") as? RectF)
        }

        /** Zeroes the alpha a reverse call sends, before it goes to SurfaceFlinger. */
        fun clearReversedAlpha(args: Array<Any?>) {
            val third = args[2]
            if (third is FloatArray) {
                // reverseAppWindow(handle, open, springs, delays, start, target, startRadius, targetRadius, startAlpha, targetAlpha)
                args[8] = 0f
                args[9] = 0f
                return
            }
            // reverseVAppWindow's `u.t`: the alpha channel is its `u.u` named "alpha" (start b, end c).
            val alpha = valuesOf(third ?: return)
                .firstOrNull { value -> runCatching { value.javaClass.requireField("a").get(value) == "alpha" }.getOrDefault(false) }
                ?: error("no alpha channel in ${third.javaClass.name}")
            alpha.javaClass.requireField("b").setFloat(alpha, 0f)
            alpha.javaClass.requireField("c").setFloat(alpha, 0f)
        }

        /** What the fields of [owner] hold, the ones that can be read. */
        private fun valuesOf(owner: Any): Sequence<Any> =
            owner.javaClass.allFields().mapNotNull { f -> runCatching {
                f.isAccessible = true
                f.get(owner)
            }.getOrNull() }
    }
}
