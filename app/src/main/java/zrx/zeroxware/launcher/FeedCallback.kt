package zrx.zeroxware.launcher

import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import zrx.zeroxware.core.HookDiagnostics

/** The methods of vivo's `ILauncherOverlayCallback`, [type], through which Hiboard talks to the launcher. */
internal class HiboardCalls(type: Class<*>) {
    val scrollChanged: Method = type.getMethod("overlayScrollChanged", Float::class.javaPrimitiveType)
    val statusChanged: Method = type.getMethod("overlayStatusChanged", Int::class.javaPrimitiveType)
    val dataPrepared: Method = type.getMethod("hiboardDataPrepared")
    val startFromFeed: Method = type.getMethod("startScrollFromHiboard")
    val endFromFeed: Method = type.getMethod("endScrollFromHiboard")
    val endFromLauncher: Method = type.getMethod("endScrollFromLauncher", Int::class.javaPrimitiveType)
}

/**
 * Google's `ILauncherOverlayCallback`, handed on to vivo's callback: the scroll in pixels of
 * the −1 page, the status as is, and "data prepared" once the feed is attached. A scroll
 * that leaves the fully open feed is the user swiping back in Google's window: vivo is told
 * it starts and, when the feed is gone or open again, that it ended. A drag from the
 * launcher ends for vivo once Google has settled the feed after the lift: at either end, or
 * when Google stops reporting (a feed already at rest reports nothing).
 */
internal class FeedCallback(
    private val vivo: Any,
    private val calls: HiboardCalls,
    private val pageWidth: () -> Float,
) : Binder() {
    private var last = 0f
    private var fromFeed = false
    private var prepared = false
    /** The launcher's drag: [IDLE], under the finger, or settling after the lift. */
    private var drag = IDLE
    private val main = Handler(Looper.getMainLooper())
    private val quiet = Runnable { settled() }
    /** The feed is fully open as Google last reported it. */
    val open: Boolean @Synchronized get() = last >= OPEN

    init {
        attachInterface(null, DESCRIPTOR)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            SCROLL_CHANGED -> {
                data.enforceInterface(DESCRIPTOR)
                scrolled(data.readFloat())
            }
            STATUS_CHANGED -> {
                data.enforceInterface(DESCRIPTOR)
                status(data.readInt())
            }
            else -> return super.onTransact(code, data, reply, flags)
        }
        return true
    }

    @Synchronized
    fun dragged() {
        drag = DRAGGING
        main.removeCallbacks(quiet)
    }

    @Synchronized
    fun lifted() {
        drag = SETTLING
        main.removeCallbacks(quiet)
        main.postDelayed(quiet, QUIET_MS)
    }

    @Synchronized
    private fun scrolled(progress: Float) {
        val share = progress.coerceIn(0f, 1f)
        if (drag == IDLE && !fromFeed && last >= OPEN && share < OPEN) {
            fromFeed = true
            call(calls.startFromFeed)
        }
        call(calls.scrollChanged, share * pageWidth())
        // Gone, or back open after a swipe that fell short: either way the swipe is over.
        if (fromFeed && (share <= CLOSED || share >= OPEN)) {
            fromFeed = false
            call(calls.endFromFeed)
        }
        last = share
        if (drag != SETTLING) return
        main.removeCallbacks(quiet)
        if (share >= OPEN || share <= CLOSED) settled() else main.postDelayed(quiet, QUIET_MS)
    }

    @Synchronized
    private fun settled() {
        if (drag != SETTLING) return
        drag = IDLE
        main.removeCallbacks(quiet)
        call(calls.endFromLauncher, if (last >= OPEN) 1 else 0)
    }

    @Synchronized
    private fun status(value: Int) {
        HookDiagnostics.event(GoogleFeed.TAG, "STATUS", "overlay status $value")
        call(calls.statusChanged, value)
        val attached = value and ATTACHED != 0
        if (attached && !prepared) call(calls.dataPrepared)
        if (attached != prepared) HookDiagnostics.applied(GoogleFeed.TAG, if (attached) "feed attached" else "feed detached")
        prepared = attached
    }

    private fun call(method: Method, vararg args: Any) {
        runCatching { method.invoke(vivo, *args) }.onFailure {
            HookDiagnostics.event(GoogleFeed.TAG, "CALLBACK_ERROR", method.name, (it as? InvocationTargetException)?.targetException ?: it)
        }
    }

    private companion object {
        const val DESCRIPTOR = "com.google.android.libraries.launcherclient.ILauncherOverlayCallback"
        // Transaction codes.
        const val SCROLL_CHANGED = 1
        const val STATUS_CHANGED = 2

        /** Overlay status bit: the feed is attached and may be shown. */
        const val ATTACHED = 1

        /** The share of the page above which the feed is fully open, and below which it is gone. */
        const val OPEN = 0.999f
        const val CLOSED = 0.001f
        const val IDLE = 0
        const val DRAGGING = 1
        const val SETTLING = 2
        /** Google reports the settling feed every frame; this long a pause means it is at rest. */
        const val QUIET_MS = 400L
    }
}
