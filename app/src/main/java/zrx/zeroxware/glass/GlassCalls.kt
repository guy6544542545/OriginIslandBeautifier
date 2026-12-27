package zrx.zeroxware.glass

import android.app.Application
import android.os.Bundle
import android.view.View
import java.lang.reflect.Method
import java.util.Collections
import java.util.Optional
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter

/**
 * What vivo asked of each glass view: the last call of every setter, to be made again when the
 * settings change, and which process draws the glass.
 */
internal object GlassCalls {
    private const val TAG = GlassStyleHook.FEATURE

    private val calls = weakMap<LinkedHashMap<Method, Array<Any?>>>()

    /** Where a view's glass was last asked to be drawn: 1, 2 and 3 by its own process, 0 and 4 by SurfaceFlinger. */
    private val contentTypes = weakMap<Int>()

    /** Keeps the call (in call order, Bundles copied) before the hook rewrites its arguments. */
    fun keep(view: View, method: Method, args: Array<Any?>) {
        val copy = copied(args)
        synchronized(calls) {
            val log = calls.getOrPut(view) { LinkedHashMap() }
            log.remove(method)
            log[method] = copy
        }
    }

    /** Every view with a kept call. */
    fun views(): List<View> = synchronized(calls) { calls.keys.toList() }

    /** Makes every kept call of [view] again; they pass through the hook, which applies the style of now. */
    fun replay(view: View) {
        val log = synchronized(calls) { calls[view]?.entries?.map { it.key to it.value } } ?: return
        log.forEach { (method, args) -> repeat(view, method, args) }
        tune(view)
        view.invalidate()
    }

    /** Makes the kept call of the setter [name] again, if there was one. */
    fun repeat(view: View, name: String) {
        val (method, args) = synchronized(calls) { calls[view]?.entries?.firstOrNull { it.key.name == name }?.let { it.key to it.value } } ?: return
        repeat(view, method, args)
    }

    private fun repeat(view: View, method: Method, args: Array<Any?>) {
        runCatching { method.invoke(view, *copied(args)) }
            .onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", method.toString(), it) }
    }

    private fun copied(args: Array<Any?>): Array<Any?> = Array(args.size) { (args[it] as? Bundle)?.let(::Bundle) ?: args[it] }

    fun contentType(view: View): Int? = contentTypes[view]

    /** Notes where [view]'s glass is drawn from now on; whether that is new. */
    fun drawnAs(view: View, contentType: Int): Boolean = contentTypes.put(view, contentType) != contentType

    /** Glass this process draws itself: [GlassShader]'s, when that is on. */
    fun ownGlass(view: View) = contentTypes[view] in 1..3

    /**
     * Glass SurfaceFlinger draws (the notification cards) with vivo's own shader, which
     * [GlassShader] cannot reach. Under Like Apple its lens is made about as shallow and narrow as
     * GlassShader's (vivo's 100 px over 60, the button next to the cards 48 over 42), and vivo's
     * second lens goes: it bends a band along the top and bottom by 0.42 of its range whatever the
     * first lens does, which folds the card's own text into its edge, with the rainbow vivo's
     * dispersion puts in the corners.
     */
    fun flingerGlass(view: View) = GlassShader.active && contentTypes[view].let { it == 0 || it == 4 }

    /** [view]'s glass turned out to be SurfaceFlinger's after its lens was set: the lens is given again, shallow. */
    fun relens(view: View) {
        view.post {
            repeat(view, "setGlassEffectCustomized")
            // Through the hook, which turns them off; vivo may never call them itself.
            runCatching { viewMethod("setGlassEffectLensRefraction", FLOAT)?.invoke(view, -1f) }
            runCatching { viewMethod("setGlassEffectDispersion", FLOAT)?.invoke(view, 0f) }
            view.invalidate()
        }
    }

    /** The sliders of [GlassShader]'s glass on [view], which a material call may have reset. */
    fun tune(view: View) {
        if (ownGlass(view)) GlassShader.tune(view, GlassSettings.style(view.context))
    }

    fun tuneAll() = synchronized(contentTypes) { contentTypes.keys.toList() }.forEach { view ->
        view.post {
            tune(view)
            view.invalidate()
        }
    }

    /** The first call of every setter with its arguments, once per process: vivo's own values. */
    private val sampled = Collections.synchronizedSet(HashSet<String>())

    fun sample(view: View, method: Method, args: Array<Any?>) {
        val key = "${view.javaClass.simpleName}.${method.name}/${args.size}"
        if (!sampled.add(key)) return
        HookDiagnostics.event(TAG, "SAMPLE", "$key(${args.joinToString { (it as? Bundle)?.let(::printed) ?: it.toString() }})")
    }

    @Suppress("DEPRECATION") // Bundle.get: the values are only printed, whatever their type
    private fun printed(bundle: Bundle) = bundle.keySet().joinToString(prefix = "{", postfix = "}") { "$it=${bundle.get(it)}" }
}

internal val INT = Int::class.javaPrimitiveType!!
internal val FLOAT = Float::class.javaPrimitiveType!!
internal val BOOLEAN = Boolean::class.javaPrimitiveType!!

private val viewMethods = ConcurrentHashMap<String, Optional<Method>>()

/** A public View method of vivo's framework, looked up once; null, with a record in the log, where it is missing. */
internal fun viewMethod(name: String, vararg types: Class<*>): Method? {
    val key = name + types.joinToString(",", "(", ")") { it.name }
    return viewMethods.getOrPut(key) {
        Optional.ofNullable(
            runCatching { View::class.java.getMethod(name, *types) }
                .onFailure { HookDiagnostics.event(GlassStyleHook.FEATURE, "UNSUPPORTED_SIGNATURE", key, it) }
                .getOrNull()
        )
    }.orElse(null)
}

/** A thread-safe map (set) whose views are held weakly; iterate over it while synchronized on it. */
internal fun <V> weakMap(): MutableMap<View, V> = Collections.synchronizedMap(WeakHashMap())
internal fun weakViews(): MutableSet<View> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

/** Does [action] on [view] once it is in a window: vivo sets glass up before it puts the view in its place. */
internal fun onceAttached(view: View, action: (View) -> Unit) {
    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            v.removeOnAttachStateChangeListener(this)
            action(v)
        }

        override fun onViewDetachedFromWindow(v: View) = Unit
    })
}

// The plugin's views carry a context of their own: the process tells where they are.
internal fun inSystemUi() = Application.getProcessName() == HookRouter.SYSTEMUI
internal fun inLauncher() = Application.getProcessName() == HookRouter.LAUNCHER
