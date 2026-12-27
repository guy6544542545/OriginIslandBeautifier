package zrx.zeroxware.launcher

import android.app.Activity
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import android.os.RemoteException
import android.view.WindowManager
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import zrx.zeroxware.core.HookDiagnostics

/**
 * vivo's `ILauncherOverlay`, answered by Google's overlay binder [remote], which speaks version
 * [api] of its protocol. [launcher] is the activity whose window the feed attaches to.
 */
internal class FeedBridge(
    private val remote: IBinder,
    private val api: Int,
    private val calls: HiboardCalls,
    private val launcher: () -> Activity?,
) : InvocationHandler {
    private var state = STARTED
    /** A drag to the feed is under way: it began, its end has not been sent. */
    private var scrolling = false
    /** Kept while Google holds it. */
    private var callback: FeedCallback? = null

    override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
        val a = args ?: emptyArray()
        try {
            when (method.name) {
                "asBinder" -> return remote
                "hashCode" -> return System.identityHashCode(proxy)
                "equals" -> return proxy === a.getOrNull(0)
                "toString" -> return "GoogleFeed bridge $remote"
                "startScroll" -> begin()
                "onScroll" -> {
                    val pixels = a[0] as Float
                    // vivo skips startScroll while it still counts an earlier drag as open.
                    if (pixels > 0f) begin()
                    send(ON_SCROLL) { it.writeFloat((pixels / pageWidth()).coerceIn(0f, 1f)) }
                }
                "endScroll" -> release()
                // vivo ends a drag with the finger's lift, not with endScroll: Hiboard settles itself.
                "onScrollEvent" -> if (a[0] == LIFTED) release()
                "windowAttached" -> attach(a[0], a[1])
                "windowDetached" -> send(WINDOW_DETACHED) { it.writeInt(if (a[0] == true) 1 else 0) }
                "closeOverlay" -> send(CLOSE_OVERLAY) { it.writeInt(a[0] as Int) }
                "hideOverlay" -> send(CLOSE_OVERLAY) { it.writeInt(0) }
                // Asked on Home with the −1 page shown: Hiboard closes itself there. The home
                // key leaves it at that; the home gesture also closes it (closeOverlay).
                // Saying "intercepted" would hand the home gesture to the app under it.
                "getHomeExitIntercept" -> {
                    if (callback?.open == true) send(CLOSE_OVERLAY) { it.writeInt(ANIMATE) }
                    return false
                }
                "openOverlay" -> send(OPEN_OVERLAY) { it.writeInt(a[0] as Int) }
                "onResume" -> activity(state or RESUMED)
                "onPause" -> activity(state and RESUMED.inv())
                "getHiboardScale" -> return 1f
            }
        } catch (e: RemoteException) {
            throw e
        } catch (e: Throwable) {
            // Anything else would reach vivo as UndeclaredThrowableException and crash the launcher.
            HookDiagnostics.event(GoogleFeed.TAG, "CALLBACK_ERROR", method.name, (e as? InvocationTargetException)?.targetException ?: e)
        }
        return idle(method.returnType)
    }

    private fun begin() {
        if (scrolling) return
        scrolling = true
        callback?.dragged()
        send(START_SCROLL)
    }

    /** Google settles the feed open or shut on endScroll; once per drag. */
    private fun release() {
        if (!scrolling) return
        scrolling = false
        callback?.lifted()
        send(END_SCROLL)
    }

    private fun attach(windowParams: Any?, vivoCallback: Any?) {
        val own = windowParams?.let {
            runCatching { it.javaClass.getField("mLayoutParams").get(it) as? WindowManager.LayoutParams }.getOrNull()
        }
        val params = (own ?: launcher()?.window?.attributes)?.let(::forFeed)
        if (params == null || vivoCallback == null) {
            HookDiagnostics.event(GoogleFeed.TAG, "NOT_APPLIED", "window attach without ${if (params == null) "layout params" else "callback"}")
            return
        }
        val feed = FeedCallback(vivoCallback, calls, ::pageWidth).also { callback = it }
        if (api < 3) {
            send(WINDOW_ATTACHED) {
                it.writeTyped(params)
                it.writeStrongBinder(feed)
                it.writeInt(OPTIONS)
            }
        } else {
            val bundle = Bundle().apply {
                putParcelable("layout_params", params)
                val context = launcher() ?: HookDiagnostics.currentApplication()
                context?.resources?.configuration?.let { putParcelable("configuration", it) }
                putInt("client_options", OPTIONS)
            }
            send(WINDOW_ATTACHED_2) {
                it.writeTyped(bundle)
                it.writeStrongBinder(feed)
            }
        }
        HookDiagnostics.applied(GoogleFeed.TAG, "window attached, api $api")
    }

    private fun activity(next: Int) {
        state = next
        if (api >= 4) {
            send(SET_ACTIVITY_STATE) { it.writeInt(state) }
        } else {
            send(if (state and RESUMED != 0) ON_RESUME else ON_PAUSE)
        }
    }

    private fun send(code: Int, write: (Parcel) -> Unit = {}) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(GoogleFeed.OVERLAY)
            write(data)
            remote.transact(code, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    /** What vivo's Hiboard-only calls get back: nothing, false, zero or an empty list. */
    private fun idle(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        Short::class.javaPrimitiveType -> 0.toShort()
        Byte::class.javaPrimitiveType -> 0.toByte()
        Char::class.javaPrimitiveType -> 0.toChar()
        List::class.java -> ArrayList<Any>()
        else -> null
    }

    /** Width of the −1 page, the pixels vivo counts its scroll in. */
    private fun pageWidth(): Float {
        val activity = launcher()
        val width = activity?.window?.decorView?.width ?: 0
        if (width > 0) return width.toFloat()
        val metrics = (activity ?: HookDiagnostics.currentApplication())?.resources?.displayMetrics
        return metrics?.widthPixels?.toFloat()?.takeIf { it > 0f } ?: 1f
    }

    /**
     * The launcher window's params as Google builds its feed window from them. vivo's launcher
     * window intercepts global drag and drop (`PRIVATE_FLAG_INTERCEPT_GLOBAL_DRAG_AND_DROP`),
     * which the system grants only with MANAGE_ACTIVITY_TASKS: the Google app's window with the
     * same flag is refused ("Adding window failed") and the feed never attaches. A copy without
     * the flags only the system may hold goes instead.
     */
    private fun forFeed(params: WindowManager.LayoutParams): WindowManager.LayoutParams {
        val copy = WindowManager.LayoutParams().apply { copyFrom(params) }
        runCatching {
            val type = WindowManager.LayoutParams::class.java
            val field = type.getField("privateFlags")
            var gated = 0
            for ((name, fallback) in GATED_FLAGS) {
                gated = gated or (runCatching { type.getField(name).getInt(null) }.getOrNull() ?: fallback)
            }
            val flags = field.getInt(copy)
            if (flags and gated != 0) field.setInt(copy, flags and gated.inv())
        }.onFailure { HookDiagnostics.event(GoogleFeed.TAG, "NOT_APPLIED", "clear private window flags", it) }
        return copy
    }

    private fun Parcel.writeTyped(value: Parcelable?) {
        writeInt(if (value == null) 0 else 1)
        value?.writeToParcel(this, 0)
    }

    private companion object {
        // Transaction codes of Google's ILauncherOverlay.
        const val START_SCROLL = 1
        const val ON_SCROLL = 2
        const val END_SCROLL = 3
        const val WINDOW_ATTACHED = 4
        const val WINDOW_DETACHED = 5
        const val CLOSE_OVERLAY = 6
        const val ON_PAUSE = 7
        const val ON_RESUME = 8
        const val OPEN_OVERLAY = 9
        const val WINDOW_ATTACHED_2 = 14
        const val SET_ACTIVITY_STATE = 16

        /** closeOverlay option: animate. */
        const val ANIMATE = 1
        /** Client options: show the overlay, and keep it warm (no hotword). */
        const val OPTIONS = 1 or 4
        /** Bits of the launcher activity's state. */
        const val STARTED = 1
        const val RESUMED = 2
        /** vivo's `onScrollEvent` flag for the finger lifted off a drag (0 is the touch down). */
        const val LIFTED = 2

        /** Private window flags the system grants only to privileged windows, with their AOSP values. */
        val GATED_FLAGS = listOf(
            "PRIVATE_FLAG_INTERCEPT_GLOBAL_DRAG_AND_DROP" to (1 shl 31),
            "PRIVATE_FLAG_TRUSTED_OVERLAY" to (1 shl 29),
        )
    }
}
