package zrx.zeroxware.notificationcenter

import android.app.ActivityManager
import android.content.Context
import android.graphics.Point
import android.os.Bundle
import android.util.SparseArray
import android.view.Choreographer
import android.view.SurfaceControl
import android.view.WindowManager
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.fieldValue

/**
 * The screen under the cover sheet comes back as vivo brings it back after an unlock, once the
 * sheet is swiped away over its wallpaper ([CoverSheet.UNLOCK]):
 *
 * - On the home screen the launcher plays its own unlock animation, in the style picked in vivo's
 *   settings (`Settings.System unlock_enter_launcher_animation`). SystemUI makes the same calls on
 *   the launcher's `IVivoUnlockAnimCallback` (bound to `VivoUnlockAnimService`, kept in
 *   `LauncherUnlockAnimController.callbackList`) as its keyguard does: `prepareForUnlockWithArgs`
 *   (scene 1, a swipe, with its speed) hides the launcher and sets its icons out,
 *   `startUnlockAnimation` brings them in. The launcher checks on its own whether it can play it
 *   (home screen shown, no folder or drawer open) and shows itself again when it cannot.
 * - Over an app the app's task zooms from [ZOOM_FROM] into place about the screen's centre, as
 *   vivo's `AppScaleController` zooms the app's leash after an unlock. The leash is the WM Shell's,
 *   which lives in SystemUI's process (`ShellTaskOrganizer.mTasks`); the sheet's wallpaper covers
 *   the app as the zoom starts and fades out over it.
 */
internal object SheetExit {
    private const val FEATURE = "SheetExit"
    private const val ORGANIZER = "com.android.wm.shell.ShellTaskOrganizer"
    private const val LAUNCHER_ANIM = "com.vivo.keyguard.launcher.LauncherUnlockAnimController"
    /** vivo's unlock scene for a swipe (`KeyguardViewMediator.prepareWhenGoingAway`). */
    private const val SCENE_SWIPE = 1
    /** The callback version that takes the swipe's speed (`COMPAT_VERSION_UNLOCK_WITH_ARGS`). */
    private const val WITH_ARGS = 2
    private const val ACTIVITY_TYPE_STANDARD = 1
    private const val ACTIVITY_TYPE_HOME = 2
    private const val WINDOWING_MODE_FULLSCREEN = 1
    /** vivo's zoom of the app: from this scale into place. */
    private const val ZOOM_FROM = 1.2f
    /**
     * The zoom's spring, critically damped, as an overshoot below 1 would show the screen's edge
     * around the app: in place in about half a second. vivo's own (0.8 s) dragged on; the sheet's
     * wallpaper gives way within its first sixth ([WallFade]), so most of it shows.
     */
    private const val ZOOM_RESPONSE_S = 0.45f

    private var loader: ClassLoader? = null
    /** The WM Shell's task organizer: the leash and info of every task, and which one has focus. */
    @Volatile private var organizer: Any? = null

    private var zoomTask = -1
    private var zoomLeash: SurfaceControl? = null
    private var width = 0f
    private var height = 0f
    /** The zoom's progress, 0 at [ZOOM_FROM] and 1 in place, and its speed per second. */
    private var progress = 0f
    private var speed = 0f
    private var lastFrame = 0L
    private val frame = Choreographer.FrameCallback { step(it) }

    /** One worker for the calls to the launcher: they wait for its answer. */
    private val worker by lazy {
        ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "ZeroXWareSheetExit") }
    }

    fun install(loader: ClassLoader) {
        this.loader = loader
        HookDiagnostics.optional(FEATURE, "shell task organizer") {
            val type = HookDiagnostics.findClass(ORGANIZER, false, loader)
            // Made as SystemUI starts; the task changes catch it too, should the module come later.
            val keep = object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    if (organizer == null) organizer = param.thisObject
                }
            }
            HookBridge.hookAllConstructors(type, keep)
            HookBridge.hookAllMethods(type, "onTaskInfoChanged", keep)
        }
    }

    /**
     * The sheet is on its way out over its wallpaper, swiped up at [velocity] (px/s, down
     * positive): the launcher's unlock animation, or the app's zoom.
     */
    fun play(context: Context, velocity: Float) {
        val top = focused()
        if (top == null) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "no focused task")
            return
        }
        when {
            top.home -> launcher(velocity)
            top.fullscreen && top.standard -> zoom(context, top.id)
        }
    }

    /** Puts a running zoom in place at once: a new sheet is coming. */
    fun stop() {
        if (zoomLeash != null) end()
    }

    private class Task(val id: Int, val home: Boolean, val standard: Boolean, val fullscreen: Boolean)

    /** The task with focus: under the sheet, which takes no focus from it. */
    private fun focused(): Task? = HookDiagnostics.attempt(FEATURE, "focused task") {
        val info = (organizer ?: return null).fieldValue("mLastFocusedTaskInfo") as? ActivityManager.RunningTaskInfo ?: return null
        val type = call(info, "getActivityType") as? Int ?: info.fieldValue("topActivityType") as? Int ?: return null
        val mode = call(info, "getWindowingMode") as? Int
        Task(info.taskId, type == ACTIVITY_TYPE_HOME, type == ACTIVITY_TYPE_STANDARD, mode == WINDOWING_MODE_FULLSCREEN)
    }

    private fun launcher(velocity: Float) {
        val callbacks = HookDiagnostics.attempt(FEATURE, "launcher callbacks") {
            val animations = HookDiagnostics.findClass(LAUNCHER_ANIM, false, loader ?: return)
            val list = animations.getField("callbackList").get(null) as ArrayList<*>
            val user = runCatching { ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int }.getOrDefault(0)
            synchronized(list) { list.toList() }
                .filter { it!!.fieldValue("userId") == user }
                .mapNotNull { info -> info!!.fieldValue("callback")?.let { it to (info.fieldValue("version") as? Int ?: 1) } }
        }
        if (callbacks.isNullOrEmpty()) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "the launcher has no unlock callback")
            return
        }
        worker.execute {
            for ((callback, version) in callbacks) HookDiagnostics.attempt(FEATURE, "launcher unlock animation") {
                val type = callback.javaClass
                if (version >= WITH_ARGS) {
                    val args = Bundle().apply { putFloat("swipe_velocity", velocity) }
                    type.getMethod("prepareForUnlockWithArgs", Int::class.javaPrimitiveType, Bundle::class.java)
                        .invoke(callback, SCENE_SWIPE, args)
                } else {
                    type.getMethod("prepareForUnlock", Int::class.javaPrimitiveType).invoke(callback, SCENE_SWIPE)
                }
                type.getMethod("startUnlockAnimation", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                    .invoke(callback, 0L, 0L)
            }
        }
        HookDiagnostics.applied(FEATURE, "launcher unlock animation")
    }

    private fun zoom(context: Context, task: Int) {
        if (zoomLeash != null) end()
        val leash = leash(task)?.first ?: return
        val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        width = bounds.width().toFloat()
        height = bounds.height().toFloat()
        zoomTask = task
        zoomLeash = leash
        progress = 0f
        speed = 0f
        lastFrame = 0L
        if (!place(leash, ZOOM_FROM)) {
            zoomLeash = null
            return
        }
        Choreographer.getInstance().postFrameCallback(frame)
        HookDiagnostics.applied(FEATURE, "app zoom")
    }

    private fun step(now: Long) {
        val leash = zoomLeash ?: return
        val dt = if (lastFrame == 0L) 1f / 60f else ((now - lastFrame) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrame = now
        // Another app came to the front meanwhile: in place at once.
        val front = organizer?.fieldValue("mLastFocusedTaskInfo") as? ActivityManager.RunningTaskInfo
        if (front?.taskId != zoomTask) return end()
        val omega = (2.0 * Math.PI / ZOOM_RESPONSE_S).toFloat()
        var left = dt
        while (left > 0f) {
            val h = min(left, 1f / 240f)
            speed += (omega * omega * (1f - progress) - 2f * omega * speed) * h
            progress += speed * h
            left -= h
        }
        if (abs(1f - progress) < 0.002f && abs(speed) < 0.02f) return end()
        if (!place(leash, ZOOM_FROM + (1f - ZOOM_FROM) * progress)) return end()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    /** The app back in place, with no transform of the sheet's left on its leash. */
    private fun end() {
        Choreographer.getInstance().removeFrameCallback(frame)
        val leash = zoomLeash
        zoomLeash = null
        if (leash != null) place(leash, 1f)
    }

    /** Scales the task's [leash] by [scale] about the screen's centre. False once the leash is gone. */
    private fun place(leash: SurfaceControl, scale: Float): Boolean = runCatching {
        if (!leash.isValid) return false
        // Where the shell keeps the task: read each frame, it may move it meanwhile.
        val at = leash(zoomTask)?.second ?: Point()
        SurfaceControl.Transaction()
            .setScale(leash, scale, scale)
            .setPosition(leash, at.x + width * (1f - scale) / 2f, at.y + height * (1f - scale) / 2f)
            .apply()
        true
    }.onFailure { HookDiagnostics.event(FEATURE, "CALLBACK_ERROR", "app zoom", it) }.getOrDefault(false)

    /** The task's leash and its position in its parent, from the shell's list. */
    private fun leash(task: Int): Pair<SurfaceControl, Point>? = runCatching {
        val shell = organizer ?: return null
        val tasks = shell.fieldValue("mTasks") as? SparseArray<*> ?: return null
        val appeared = synchronized(shell.fieldValue("mLock") ?: tasks) { tasks.get(task) } ?: return null
        val leash = call(appeared, "getLeash") as? SurfaceControl ?: return null
        val info = call(appeared, "getTaskInfo")
        val at = info?.fieldValue("positionInParent") as? Point ?: Point()
        leash to at
    }.getOrNull()

    private fun call(target: Any, name: String): Any? =
        runCatching { target.javaClass.getMethod(name).invoke(target) }.getOrNull()
}
