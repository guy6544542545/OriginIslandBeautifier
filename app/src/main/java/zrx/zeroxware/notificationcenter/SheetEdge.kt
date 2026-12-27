package zrx.zeroxware.notificationcenter

import android.os.Looper
import android.view.Choreographer
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.lang.reflect.Proxy
import kotlin.math.abs
import zrx.zeroxware.core.HookDiagnostics

/**
 * A swipe up from the very bottom of the open sheet closes it, as iOS's home bar does. The
 * windows over the shade's take the touches there (vivo's gesture bar
 * `SideSlideGestureBar-Bottom`, a gesture app's strip), and the shade never sees them. While the
 * sheet is on, an input monitor of its own (`InputMonitorCompat`, as SystemUI's and the launcher's
 * gesture monitors) watches every touch; one that starts at the bottom edge and passes the touch
 * slop going up is taken from those windows (`pilferPointers`: they get a cancel), and the sheet
 * follows it. Touches the shade window got are left to [SheetTouch].
 */
internal object SheetEdge {
    private const val INPUT_MONITOR = "com.android.systemui.shared.system.InputMonitorCompat"
    private const val INPUT_LISTENER = "com.android.systemui.shared.system.InputChannelCompat\$InputEventListener"
    /** The height of the edge, dp. */
    private const val EDGE_DP = 32f

    private var monitor: Any? = null
    private var receiver: Any? = null
    private var fromX = 0f
    private var fromY = Float.NaN
    private var taken = false
    private var slop = 0
    private var edge = 0f

    fun start(shade: View) {
        if (monitor != null) return
        val loader = SystemUiAccess.loader ?: return
        runCatching {
            val type = Class.forName(INPUT_MONITOR, false, loader)
            val listener = Class.forName(INPUT_LISTENER, false, loader)
            val display = shade.display?.displayId ?: Display.DEFAULT_DISPLAY
            monitor = type.getConstructor(String::class.java, Int::class.javaPrimitiveType).newInstance("ZeroXWareCoverSheet", display)
            val events = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { proxy, method, args ->
                when (method.name) {
                    "onInputEvent" -> {
                        (args?.getOrNull(0) as? MotionEvent)?.let(::touch)
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "ZeroXWareCoverSheetEdge"
                    else -> null
                }
            }
            receiver = type.getMethod("getInputReceiver", Looper::class.java, Choreographer::class.java, listener)
                .invoke(monitor, Looper.getMainLooper(), Choreographer.getInstance(), events)
            slop = ViewConfiguration.get(shade.context).scaledTouchSlop
            edge = shade.rootView.height - EDGE_DP * shade.resources.displayMetrics.density
        }.onFailure {
            HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "bottom edge monitor", it)
            stop()
        }
    }

    fun stop() {
        fromY = Float.NaN
        taken = false
        val events = receiver
        val made = monitor
        receiver = null
        monitor = null
        HookDiagnostics.attempt(CoverSheet.FEATURE, "bottom edge receiver") { events?.javaClass?.getMethod("dispose")?.invoke(events) }
        HookDiagnostics.attempt(CoverSheet.FEATURE, "bottom edge monitor") { made?.javaClass?.getMethod("dispose")?.invoke(made) }
    }

    private fun touch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                taken = false
                fromX = event.rawX
                fromY = if (event.rawY >= edge && CoverSheet.openOrOpening() && !CoverSheet.hasFinger) event.rawY else Float.NaN
            }
            MotionEvent.ACTION_MOVE -> if (taken) CoverSheet.fingerMoves(event.rawY) else if (!fromY.isNaN()) maybeTake(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fromY = Float.NaN
                if (!taken) return
                taken = false
                CoverSheet.fingerLeaves(event.rawY)
            }
        }
    }

    /** Past the touch slop: a swipe up becomes the sheet's, anything else is left alone. */
    private fun maybeTake(event: MotionEvent) {
        // The shade window got this touch: [SheetTouch] follows it.
        if (SheetTouch.lastDown == event.downTime) {
            fromY = Float.NaN
            return
        }
        val dx = event.rawX - fromX
        val dy = event.rawY - fromY
        if (abs(dx) <= slop && abs(dy) <= slop) return
        fromY = Float.NaN
        if (dy >= 0f || abs(dx) >= abs(dy) || !CoverSheet.openOrOpening() || CoverSheet.hasFinger) return
        val pilfered = runCatching { monitor?.javaClass?.getMethod("pilferPointers")?.invoke(monitor) }
            .onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "CALLBACK_ERROR", "bottom edge pilfer", it) }.isSuccess
        if (!pilfered) return
        taken = true
        CoverSheet.takeUp(event.rawY)
        HookDiagnostics.applied(CoverSheet.FEATURE, "swipe up from the bottom edge")
    }
}
