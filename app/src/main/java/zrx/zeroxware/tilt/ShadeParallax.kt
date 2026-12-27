package zrx.zeroxware.tilt

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.children
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.launcher.ShakeToFall

private const val FEATURE = "ShadeParallax"

/**
 * The tilt shift of [IconParallax] in SystemUI's shade window, on two switches.
 *
 * Control center: the layer with every tile (rv_container). vivo springs the tiles inside it and
 * translates the container around it, not the layer.
 *
 * Lock screen: the clock, the widgets, the two shortcut buttons and the notification list, each
 * by its outermost view; the wallpaper and its depth cut-out stay put, the clock slides between
 * them. The notification center over an unlocked phone goes with the same switch: it is the same
 * list under a header of its own (the small clock and the date), which shifts with it.
 *
 * The sensor runs only while the shade window shows on a screen that is on and one of the views
 * that shift can be seen in it (with the tiles alone switched on there is nothing to move on the
 * lock screen). A hidden window puts every view back, so the next one opens from rest.
 *
 * The notification list is the one view its owner keeps writing to: in the notification center
 * every update of the shade's height sets its x to 0 (a few times a second with a live
 * notification), and the springs of the opening shade read its y back and write it again. Its
 * class has setters and a y getter of its own, so those are hooked (once the lock screen's switch
 * is first seen on) and the list is told about ([ownerSets], [ownerReads]) rather than watched.
 * The header of the notification center is put back to rest by vivo's springs now and then; its
 * class moves it through four methods of its own, hooked once the header is found ([ownerMoved]).
 *
 * The button that clears every notification lies beside the list, not in it, and shifts as one
 * more view. vivo centres it under the list by where both stand on the screen, on a layout pass:
 * for that both go to their own places ([ownerLooks]), or the button would take the list's shift
 * of that moment as its place. A finger on it has vivo's spring write its translation and scale on
 * every frame, around the translation it was touched at: until the spring is done it is [taken].
 */
internal object ShadeParallax : TiltShift(FEATURE) {
    const val SETTING_PANEL = "zeroxware_panel_parallax"
    /** Percent of the default travel. */
    const val SETTING_PANEL_STRENGTH = "zeroxware_panel_parallax_strength"
    const val SETTING_LOCK = "zeroxware_lock_parallax"
    const val SETTING_LOCK_STRENGTH = "zeroxware_lock_parallax_strength"

    private const val WINDOW = "com.android.systemui.shade.NotificationShadeWindowView"
    private const val LIST = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout"
    /** View ids of what shifts; nothing below such a view is searched. */
    private val NAMES = mapOf(
        "rv_container" to TiltKind.TILES,
        "time_container" to TiltKind.LOCK,
        "keyguard_widget_container" to TiltKind.LOCK,
        "tools_view" to TiltKind.LOCK,
        "notification_stack_scroller" to TiltKind.LOCK,
        HEADER to TiltKind.LOCK,
        CLEAR to TiltKind.LOCK,
    )
    private const val HEADER = "vivo_qs_header"
    private const val CLEAR = "vivo_notification_clear_all"
    /**
     * VivoQSHeader's own ways to translate itself; the opening animation also sets the translation
     * directly and is watched.
     */
    private val HEADER_MOVES =
        listOf("setHeaderTranslationX", "setHeaderTranslationY", "setTranslationHorizontal", "setTranslationVertical")
    private const val SEARCH_DEPTH = 14
    /** A view that is not there yet (the panel is built on its first opening) is looked for this often. */
    private const val SEARCH_MS = 3_000L
    /** How often, as the window draws, it is looked at for something that shifts. */
    private const val LOOK_MS = 150L

    private val installed = AtomicBoolean(false)
    private var window: WeakReference<ViewGroup>? = null
    private var screenWatched = false
    /** Strength of each kind, percent; 0 = off. */
    private var tiles = 0
    private var lock = 0
    private val found = HashMap<String, WeakReference<View>>()
    private var searchedAt = 0L
    /** Entry names of view ids, "" for an id without one. */
    private val entries = SparseArray<String>()
    private val told = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    /** The names of [NAMES] whose kind is switched on. */
    private var wanted = emptyMap<String, TiltKind>()
    private var loader: ClassLoader? = null
    private var listTold = false
    /** A finger is on the button that clears the notifications. */
    private var pressed = false
    /** vivo is centring that button under the list, both at their own places for it. */
    private var centring = false
    private var lookedAt = 0L
    private val watcher = ViewTreeObserver.OnPreDrawListener {
        val now = SystemClock.uptimeMillis()
        if (now - lookedAt > LOOK_MS) {
            lookedAt = now
            // Nothing thrown here may reach the window's drawing.
            HookDiagnostics.attempt(FEATURE, "looking for a view that shifts") { look() }
        }
        true
    }

    override val keys = listOf(SETTING_PANEL, SETTING_PANEL_STRENGTH, SETTING_LOCK, SETTING_LOCK_STRENGTH)

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        this.loader = loader
        val type = HookDiagnostics.findClass(WINDOW, false, loader)
        val seen = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val view = param.thisObject as? ViewGroup ?: return
                handler.post { shown(view) }
            }
        }
        HookBridge.hookAllMethods(type, "onAttachedToWindow", seen)
        HookBridge.hookAllMethods(type, "onVisibilityChanged", seen)
        HookDiagnostics.event(FEATURE, "REGISTERED", "shade window and its visibility")
    }

    private fun tellList(loader: ClassLoader) {
        val list = HookDiagnostics.findClass(LIST, false, loader)
        val float = Float::class.javaPrimitiveType
        fun theirs() = !placing && Looper.myLooper() == Looper.getMainLooper()
        fun setter(name: String, horizontal: Boolean) = HookBridge.hookMethod(list.diagnosticMethod(name, float), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (lock == 0 || !theirs()) return
                val view = param.thisObject as? View ?: return
                val value = param.args[0] as? Float ?: return
                val shifted = ownerSets(view, horizontal, value)
                if (shifted != value) param.args[0] = shifted
            }
        })
        setter("setTranslationX", horizontal = true)
        setter("setTranslationY", horizontal = false)
        HookBridge.hookMethod(list.diagnosticMethod("getTranslationY"), object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (lock == 0 || !theirs()) return
                val view = param.thisObject as? View ?: return
                val value = param.result as? Float ?: return
                val place = ownerReads(view, false, value)
                if (place != value) param.result = place
            }
        })
        HookBridge.hookMethod(list.diagnosticMethod("updateSplitShadeClearAllButtonPosition"), object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (lock == 0 || !theirs()) return
                val view = param.thisObject as? View ?: return
                val button = found[CLEAR]?.get() ?: return
                if (taken(button)) return
                centring = true
                ownerLooks(view)
                ownerLooks(button)
            }

            override fun afterSafe(param: MethodHookParam) {
                if (!centring) return
                centring = false
                (param.thisObject as? View)?.let(::ownerMoved)
                found[CLEAR]?.get()?.let(::ownerMoved)
            }
        })
    }

    private fun shown(view: ViewGroup) {
        if (window?.get() !== view) {
            window = WeakReference(view)
            found.clear()
            searchedAt = 0L
            recollect()
        }
        // An attached view answers with its window's observer, a new one after every attach.
        view.viewTreeObserver.takeIf { it.isAlive }?.let {
            it.removeOnPreDrawListener(watcher)
            it.addOnPreDrawListener(watcher)
        }
        if (!screenWatched) {
            screenWatched = true
            val app = view.context.applicationContext ?: view.context
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = update()
            }, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, null, handler, Context.RECEIVER_NOT_EXPORTED)
        }
        update()
    }

    private fun update() {
        val view = window?.get() ?: return
        val showing = view.isAttachedToWindow && view.isShown
        val screenOn = view.context.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (showing && screenOn) {
            wake(view.context)
            look()
        } else {
            pressed = false
            sleep(home = !showing)
        }
    }

    /**
     * The sensor is kept only while a view that shifts can be seen; looked at as the window draws,
     * which it does whenever one shows or hides.
     */
    private fun look() {
        var seen = false
        collect { view, _ -> if (view.isShown) seen = true }
        idle(!seen)
    }

    override fun taken(view: View): Boolean =
        (pressed || view.scaleX != 1f || view.scaleY != 1f) && view === found[CLEAR]?.get()

    /** Tiles lying in a pile ([ShakeToFall]) lie still. */
    override fun busy(): Boolean = ShakeToFall.panelBusy()

    override fun strength(resolver: ContentResolver): Int {
        val panel = if (on(resolver, SETTING_PANEL)) percent(resolver, SETTING_PANEL_STRENGTH, MIN_STRENGTH) else 0
        val screen = if (on(resolver, SETTING_LOCK)) percent(resolver, SETTING_LOCK_STRENGTH, MIN_STRENGTH) else 0
        if (tiles > 0 && panel == 0) drop(TiltKind.TILES)
        if (lock > 0 && screen == 0) drop(TiltKind.LOCK)
        if ((tiles > 0) != (panel > 0) || (lock > 0) != (screen > 0)) {
            recollect()
            // What there is to see has changed with the switches, and the window may not draw for a while.
            handler.post { look() }
        }
        tiles = panel
        lock = screen
        wanted = NAMES.filterValues { part(it) > 0 }
        if (screen > 0 && !listTold) {
            // Without these the list is watched like the other views and twitches as vivo resets it.
            listTold = true
            runCatching { tellList(loader ?: javaClass.classLoader!!) }
                .onFailure { HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "the list's own translation methods", it) }
        }
        return max(panel, screen)
    }

    private fun part(kind: TiltKind) = when (kind) {
        TiltKind.TILES -> tiles
        TiltKind.LOCK -> lock
        else -> 0
    }

    /** The stronger kind takes the whole shift, the other its part of it. */
    override fun share(kind: TiltKind): Float = max(tiles, lock).let { if (it == 0) 0f else part(kind) / it.toFloat() }

    override fun collect(add: (View, TiltKind) -> Unit) {
        val root = window?.get() ?: return
        val wanted = wanted
        fun there(name: String) = found[name]?.get()?.takeIf { it.isAttachedToWindow }
        val now = SystemClock.uptimeMillis()
        if (wanted.keys.any { there(it) == null } && now - searchedAt > SEARCH_MS) {
            searchedAt = now
            search(root, 0)
        }
        for ((name, kind) in wanted) there(name)?.let { add(it, kind) }
    }

    private fun tellHeader(type: Class<*>) {
        val moved = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (lock != 0 && Looper.myLooper() == Looper.getMainLooper()) (param.thisObject as? View)?.let(::ownerMoved)
            }
        }
        for (name in HEADER_MOVES) {
            runCatching { HookBridge.hookMethod(type.diagnosticMethod(name, Float::class.javaPrimitiveType), moved) }
        }
    }

    private fun tellButton(type: Class<*>) {
        runCatching {
            HookBridge.hookMethod(type.diagnosticMethod("dispatchTouchEvent", MotionEvent::class.java), object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    when ((param.args[0] as? MotionEvent)?.actionMasked) {
                        MotionEvent.ACTION_DOWN -> pressed = true
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pressed = false
                    }
                }
            })
        }
    }

    private fun search(group: ViewGroup, depth: Int) {
        for (child in group.children) {
            val name = entry(child)
            if (name in NAMES) {
                found[name] = WeakReference(child)
                if (name == HEADER && told.add(child.javaClass)) tellHeader(child.javaClass)
                if (name == CLEAR && told.add(child.javaClass)) tellButton(child.javaClass)
            } else if (child is ViewGroup && depth < SEARCH_DEPTH) search(child, depth + 1)
        }
    }

    /** Ids made at run time have no package byte and no name. */
    private fun entry(view: View): String {
        val id = view.id
        if (id == View.NO_ID || id ushr 24 == 0) return ""
        entries.get(id)?.let { return it }
        return (runCatching { view.resources.getResourceEntryName(id) }.getOrNull() ?: "").also { entries.put(id, it) }
    }
}
