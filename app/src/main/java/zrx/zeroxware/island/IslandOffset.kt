package zrx.zeroxware.island

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.onGlobalChange
import zrx.zeroxware.core.requireField
import zrx.zeroxware.core.typed

/**
 * Moves the island up or down by whole pixels. vivo lays its island window (`SmartIsland`,
 * full width, gravity top) at the very top and centres the capsule on the cutout inside it; every
 * change goes through `IslandWindowControllerImpl.apply`, which copies `mLpChanged` into the live
 * params. Setting `y` there moves the capsule, the expanded card and their touch region together
 * (vivo computes the region in window coordinates). The lock screen island ([LockIslandHook])
 * takes the same offset, so both stay one above the other. Landscape is left alone.
 */
object IslandOffset {
    const val SETTING = "zeroxware_island_offset"
    const val MIN_PX = -120
    const val MAX_PX = 300

    private const val TAG = "IslandOffset"
    private const val CONTROLLER = "com.vivo.island.controller.IslandWindowControllerImpl"

    private val watching = AtomicBoolean(false)
    private val observing = AtomicBoolean(false)
    private val controllers = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Any, Boolean>()))
    private val listeners = Collections.synchronizedList(mutableListOf<() -> Unit>())
    @Volatile private var offset = 0

    fun install(loader: ClassLoader) {
        if (watching.compareAndSet(false, true)) ClassWatcher.watch(CONTROLLER, loader) { type ->
            HookDiagnostics.guarded(TAG, "island window") { hook(type) }
        }
    }

    private fun hook(type: Class<*>) {
        val apply = type.declaredMethods.firstOrNull {
            it.name == "apply" && it.parameterTypes.size == 2 && it.parameterTypes[1] == String::class.java
        }
        if (apply == null) {
            HookDiagnostics.event(TAG, "NOT_APPLIED", "no apply(state, reason) in ${type.name}")
            return
        }
        val changed = type.requireField("mLpChanged")
        val islandView = type.requireField("mIslandView")
        val refresh = type.getMethod("refreshVisibility", String::class.java)
        HookBridge.hookMethod(apply, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val controller = param.thisObject ?: return
                val params = changed.get(controller) as? WindowManager.LayoutParams ?: return
                val view = islandView.get(controller) as? View
                if (controllers.add(controller)) {
                    view?.context?.let { observe(it) { onMain { runCatching { refresh.invoke(controller, "zeroxware offset") } } } }
                }
                val portrait = view?.resources?.configuration?.orientation != Configuration.ORIENTATION_LANDSCAPE
                if (place(params, if (portrait) offset else 0)) HookDiagnostics.applied(TAG, "island y=${params.y}")
            }
        })
        HookDiagnostics.event(TAG, "REGISTERED", "island offset on ${type.name}")
    }

    /**
     * Puts [params] [px] pixels below its place. A window may only go above the top of the screen
     * without the system's limits, so that flag follows the sign. True when anything changed.
     */
    fun place(params: WindowManager.LayoutParams, px: Int): Boolean {
        val flags = if (px < 0) params.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            else params.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
        if (params.y == px && params.flags == flags) return false
        params.y = px
        params.flags = flags
        return true
    }

    fun read(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, SETTING, 0).coerceIn((MIN_PX..MAX_PX).typed())

    /** Reads the offset now and calls [onChange] whenever the setting changes. */
    fun observe(context: Context, onChange: () -> Unit) {
        val app = context.applicationContext ?: context
        offset = read(app)
        val first = observing.compareAndSet(false, true)
        listeners.add(onChange)
        if (!first) return
        app.contentResolver.onGlobalChange(SETTING) {
            offset = read(app)
            synchronized(listeners) { listeners.toList() }.forEach { runCatching(it) }
        }
    }

    fun current(): Int = offset

    private fun onMain(action: () -> Unit) {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() === main) action() else Handler(main).post(action)
    }
}
