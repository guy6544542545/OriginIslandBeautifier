package zrx.zeroxware.systemapps

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import zrx.zeroxware.core.HookDiagnostics

/**
 * Settings windows the module patches before each frame. Hooks on the framework setters miss
 * vivo's own calls there (compiled as direct jumps), and a global setter hook would run for every
 * view of the process, so every resumed window gets one [Watcher] instead: after a layout the
 * patches find their views by id, before a frame they put their content back if vivo reset it.
 * A patch keeps only the views it found, so frames of windows without them cost nothing.
 *
 * The watchers are attached from activity lifecycle callbacks of the Settings Application, not
 * from a method hook: an `Activity.onResume` hook never fired its after-callback on the X300 and
 * X300 Pro (17.1.11.8), while the callbacks need no hook at all.
 */
object SettingsWindows {
    /** One window's share of a feature; called on the main thread. */
    interface Patch {
        /** After a layout: finds the views again when the ones kept are gone. */
        fun layout(root: View)
        /** Before a frame: puts the own content back; runs every frame, so it must stay cheap. */
        fun preDraw()
    }

    /** Builds a feature's patch for a resumed window; null when the feature has nothing to do. */
    fun interface Feature {
        fun patch(activity: Activity): Patch?
    }

    private const val FEATURE = "SettingsWindows"

    private val features = ArrayList<Feature>()
    /** The watcher of each window. It holds its window weakly, so the map never keeps a closed one. */
    private val watchers = WeakHashMap<View, Watcher>()
    private var registered = false

    fun add(feature: Feature) {
        features += feature
        if (!registered) {
            registered = true
            registerLifecycle(0)
        }
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) = guarded("resume") { attach(activity) }
        override fun onActivityDestroyed(activity: Activity) = guarded("destroy") {
            activity.window?.peekDecorView()?.let { watchers.remove(it)?.remove() }
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    /** The Application exists only after bindApplication: retry on the main thread until it does. */
    private fun registerLifecycle(attempt: Int) {
        Handler(Looper.getMainLooper()).postDelayed({
            val app = HookDiagnostics.currentApplication()
            when {
                app != null -> {
                    app.registerActivityLifecycleCallbacks(lifecycle)
                    HookDiagnostics.event(FEATURE, "INSTALLED", "ActivityLifecycleCallbacks attempt=$attempt")
                }
                attempt < 100 -> registerLifecycle(attempt + 1)
                else -> HookDiagnostics.event(FEATURE, "INSTALL_ERROR", "no Application for lifecycle callbacks")
            }
        }, if (attempt == 0) 0L else 100L)
    }

    private inline fun guarded(stage: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            HookDiagnostics.event(FEATURE, "CALLBACK_ERROR", stage, e)
        }
    }

    private fun attach(activity: Activity) {
        val decor = activity.window?.peekDecorView() ?: return
        // Back to a window already watched: its views may not lay out again, look them up now.
        watchers[decor]?.let {
            it.onGlobalLayout()
            return
        }
        val patches = features.mapNotNull { it.patch(activity) }
        if (patches.isEmpty()) return
        val watcher = Watcher(decor, patches)
        watchers[decor] = watcher
        decor.viewTreeObserver.addOnGlobalLayoutListener(watcher)
        decor.viewTreeObserver.addOnPreDrawListener(watcher)
        watcher.onGlobalLayout()
    }

    private class Watcher(decor: View, val patches: List<Patch>) :
        ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        private val decor = WeakReference(decor)

        override fun onGlobalLayout() {
            val root = decor.get() ?: return
            safely("layout") { for (patch in patches) patch.layout(root) }
        }

        // Never cancels the frame: content vivo kept resetting would freeze the window.
        override fun onPreDraw(): Boolean {
            safely("pre-draw") { for (patch in patches) patch.preDraw() }
            return true
        }

        private inline fun safely(stage: String, block: () -> Unit) {
            try {
                block()
            } catch (e: Throwable) {
                HookDiagnostics.event(FEATURE, "CALLBACK_ERROR", stage, e)
                decor.get()?.let { watchers.remove(it) }
                remove()
            }
        }

        fun remove() {
            val observer = decor.get()?.viewTreeObserver ?: return
            if (!observer.isAlive) return
            observer.removeOnGlobalLayoutListener(this)
            observer.removeOnPreDrawListener(this)
        }
    }
}
