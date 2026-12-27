package zrx.zeroxware.systemui

import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.RelativeLayout
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.core.VivoPlugin
import zrx.zeroxware.core.children
import zrx.zeroxware.core.fieldValue
import zrx.zeroxware.core.onGlobalChange

/**
 * Anime clock on the OriginOS 7 lock screen. vivo's legacy keyguard (KeyguardOsView) keeps the
 * clock in two TimeContainers: the normal one and the "deep" copy drawn behind the wallpaper
 * subject. Our face is added inside the normal container, so vivo's own container transitions
 * (alpha, translation, spring) move it, and the native children of both containers are clipped to
 * nothing while it shows. vivo draws a style's content past that clip during the unlock swipe and
 * in the expanded list (its date showed under ours), so a style that is a ConstraintLayout also
 * stops drawing its children ([silenced]).
 *
 * vivo's clock styles differ in height and move on their own: up when notifications arrive, out of
 * sight while the full screen player shows. Before each frame ours follows the native clock it
 * replaces (the style layout under the container, with its date and digits): it starts where that
 * clock's visible parts start, sits in their vertical middle when they are the taller, and hides
 * while they are hidden. Settings apply live through a settings observer.
 */
object LockscreenClockHook {
    private const val OS_VIEW = "com.vivo.systemuiplugin.keyguard.legacy.keyguard.views.keyguardstyleos5.KeyguardOsView"
    /** vivo's keyguard host in the shade window, gone over an unlocked phone. */
    private const val KEYGUARD_HOST = "com.vivo.keyguard.views.KeyguardHostContainer"
    private val EMPTY = Rect()
    private val containers = mutableListOf<WeakReference<Attached>>()
    private var observing = false
    private val hooked = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    /** Native clock styles that draw nothing while the anime clock shows. */
    private val silenced = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    @Volatile private var reported = false

    private class Attached(val root: View, val container: ViewGroup, val deep: ViewGroup?, val clock: LockClockView) {
        var source: WeakReference<View>? = null
        var digits: WeakReference<View>? = null
        var zoom = 1f
        var widgets: WeakReference<View>? = null
        var offset = 0f
        val area = RectF()
        /** Scratch rectangle of [visibleArea]: it runs before every frame of the lock screen. */
        val leaf = RectF()
        var enabled = false
        val follow = ViewTreeObserver.OnPreDrawListener {
            follow(this)
            true
        }
    }

    fun install() {
        VivoPlugin.onLoaded { loader ->
            val type = VivoPlugin.find(loader, OS_VIEW) ?: return@onLoaded
            if (!hooked.add(type)) return@onLoaded
            VivoPlugin.find(loader, "androidx.constraintlayout.widget.ConstraintLayout")?.let { layout ->
                layout.declaredMethods.firstOrNull { it.name == "dispatchDraw" && it.parameterTypes.size == 1 }?.let { method ->
                    HookBridge.hookMethod(method, object : DiagnosticHook() {
                        override fun beforeSafe(param: MethodHookParam) {
                            if (param.thisObject in silenced) param.result = null
                        }
                    })
                }
            }
            HookBridge.hookAllMethods(type, "onFinishInflate", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    val root = param.thisObject as? ViewGroup ?: return
                    val container = root.fieldValue("mTimeContainer") as? ViewGroup ?: return
                    attach(root, container, root.fieldValue("mTimeContainerDeep") as? ViewGroup)
                }
            })
        }
    }

    private fun attach(root: View, container: ViewGroup, deep: ViewGroup?) {
        val context = container.context
        val clock = LockClockView(context).apply { id = View.generateViewId() }
        container.addView(clock, RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val attached = Attached(root, container, deep, clock)
        // Style components come and go with vivo's clock style; keep each new one hidden too.
        val listener = object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) {
                if (child === clock) return
                attached.source = null
                apply(attached)
            }
            override fun onChildViewRemoved(parent: View, child: View) {
                if (attached.source?.get() === child) attached.source = null
            }
        }
        container.setOnHierarchyChangeListener(listener)
        deep?.setOnHierarchyChangeListener(listener)
        synchronized(containers) {
            containers.removeAll { it.get() == null }
            containers += WeakReference(attached)
        }
        observe(context)
        apply(attached)
        HookDiagnostics.applied("LockscreenClockHook", "clock attached deep=${deep != null} sampling=nearest zoom=digits aod=static-minute")
    }

    private fun observe(context: Context) {
        if (observing) return
        observing = true
        context.contentResolver.onGlobalChange(Keys.LOCK_CLOCK_ANIME, Keys.LOCK_CLOCK_SCALE, Keys.LOCK_CLOCK_OFFSET, Keys.LOCK_CLOCK_DATE) {
            synchronized(containers) { containers.mapNotNull { it.get() } }.forEach(::apply)
        }
    }

    private fun apply(attached: Attached) {
        val resolver = attached.container.context.contentResolver
        val enabled = Settings.Global.getInt(resolver, Keys.LOCK_CLOCK_ANIME, 0) == 1
        // The style's own children are clipped too: vivo draws the style view itself during the
        // unlock swipe and in the expanded list, and a view drawn directly skips its own clip.
        val clip = if (enabled) EMPTY else null
        listOfNotNull(attached.container, attached.deep).forEach { group ->
            for (child in group.children) {
                if (child === attached.clock) continue
                child.clipBounds = clip
                if (child is ViewGroup) child.children.forEach { it.clipBounds = clip }
                if (enabled) silenced += child else silenced -= child
                child.invalidate()
            }
        }
        val observer = attached.container.viewTreeObserver
        observer.removeOnPreDrawListener(attached.follow)
        attached.enabled = enabled
        attached.clock.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return
        val density = attached.container.resources.displayMetrics.density
        attached.clock.configure(
            Settings.Global.getInt(resolver, Keys.LOCK_CLOCK_SCALE, 100).coerceIn(1, TYPED_MAX) / 100f,
            Settings.Global.getInt(resolver, Keys.LOCK_CLOCK_DATE, 0) == 1
        )
        attached.offset = Settings.Global.getInt(resolver, Keys.LOCK_CLOCK_OFFSET, 0).coerceIn(-TYPED_MAX, TYPED_MAX) * density
        observer.addOnPreDrawListener(attached.follow)
        reportChildren(attached)
    }

    /**
     * Mirrors the native clock: the area its visible parts (date, digits) cover, cut off above
     * vivo's widget row. Ours starts there, or sits in its middle when that area is the taller one,
     * and hides while nothing of the native clock shows.
     */
    private fun follow(attached: Attached) {
        if (!attached.enabled) return
        val clock = attached.clock
        val container = attached.container
        val source = attached.source?.get()?.takeIf { it.parent === container } ?: pickSource(attached)
        val area = attached.area.apply { setEmpty() }
        val styleScale = source?.scaleY ?: 1f
        attached.zoom = styleScale
        val alpha = if (source != null) visibleArea(source, source.alpha, attached) else 0f
        val density = clock.resources.displayMetrics.density
        val widgets = attached.widgets?.get()?.takeIf { it.isAttachedToWindow }
            ?: findWidgets(attached.root)?.also { attached.widgets = WeakReference(it) }
        val floor = widgets?.takeIf { shownInKeyguard(it) && it.height > 0 }?.let {
            widgetTop(it, container, attached.leaf)?.minus(12 * density * styleScale)
        }
        if (floor != null && area.bottom > floor) area.bottom = floor
        val shown = !area.isEmpty && alpha > 0.01f && attached.zoom > 0f
        // Hidden, not just transparent: an invisible clock stops its sprite animation.
        val visibility = if (shown) View.VISIBLE else View.INVISIBLE
        if (clock.visibility != visibility) clock.visibility = visibility
        if (!shown) return
        if (clock.alpha != alpha) clock.alpha = alpha
        clock.fitHeight(floor?.let { it - area.top } ?: 0f, attached.zoom)
        val height = clock.faceHeight
        val top = if (area.height() > height) area.top + (area.height() - height) / 2f else area.top
        // The girls go where the native clock is; the date, when shown, stands above them.
        val translation = top - clock.dateHeight + attached.offset * attached.zoom - clock.top
        // The cover sheet mirrors this same container. Cancel only the fractional part of its
        // motion so the sprite pixels move together instead of changing width as the phone tilts.
        val dx = container.translationX
        val dy = container.translationY
        val x = dx.roundToInt() - dx
        val y = if (attached.zoom == 1f) (translation + dy).roundToInt() - dy else translation
        if (clock.translationX != x) clock.translationX = x
        if (clock.translationY != y) clock.translationY = y
    }

    /**
     * Whether [view] shows as far as vivo's keyguard goes: over an unlocked phone its host is gone,
     * and the cover sheet's lock screen look draws the keyguard's views all the same
     * ([zrx.zeroxware.notificationcenter.SheetLock]); the clock stands above the widget row there too.
     */
    private fun shownInKeyguard(view: View): Boolean {
        var at: View = view
        while (true) {
            if (at.visibility != View.VISIBLE) return false
            val parent = at.parent as? View ?: return at.isAttachedToWindow
            if (parent.javaClass.name == KEYGUARD_HOST) return at.isAttachedToWindow
            at = parent
        }
    }

    /**
     * The date fades out before the AOD zoom ends. Keep its layout in the bounds at zero alpha
     * so the clock does not jump to the first digit. Opacity still follows the visible leaves.
     */
    private fun visibleArea(view: View, alpha: Float, attached: Attached): Float {
        if (view.visibility != View.VISIBLE || view.width == 0 || view.height == 0) return 0f
        if (view is ViewGroup && view.childCount > 0) {
            var best = 0f
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                best = maxOf(best, visibleArea(child, alpha * child.alpha, attached))
            }
            return best
        }
        val rect = attached.leaf
        rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        var zoom = 1f
        var current: View = view
        while (current !== attached.container) {
            zoom *= current.scaleY
            if (!current.matrix.isIdentity) current.matrix.mapRect(rect)
            rect.offset(current.left.toFloat(), current.top.toFloat())
            val parent = current.parent as? View ?: return 0f
            rect.offset(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
            current = parent
        }
        // vivo scales the whole style for AOD, but the digits inside it as notifications grow.
        if (view === attached.digits?.get()) attached.zoom = zoom
        val area = attached.area
        if (area.isEmpty) area.set(rect) else area.union(rect)
        return alpha
    }

    /** The native clock: a clock or time view of the container, else its tallest child under the top. */
    private fun pickSource(attached: Attached): View? {
        val container = attached.container
        val children = container.children.filter { it !== attached.clock && it.height > 0 }.toList()
        val named = children.filter { it.javaClass.name.substringAfterLast('.').contains(Regex("Clock|Time", RegexOption.IGNORE_CASE)) }
        val source = named.ifEmpty { children.filter { it.top > 0 } }.maxByOrNull { it.height } ?: return null
        attached.source = WeakReference(source)
        val component = attached.root.fieldValue("currentComponent")
        val digits = component?.let {
            HookDiagnostics.optional("LockscreenClockHook", "native time digits") {
                it.javaClass.getMethod("getTimeTvView").invoke(it) as? View
            }
        } ?: source.resources.getIdentifier("hour", "id", HookRouter.PLUGIN).takeIf { it != 0 }
            ?.let { source.findViewById<View>(it) }
        attached.digits = digits?.let(::WeakReference)
        if (digits != null) HookDiagnostics.applied("LockscreenClockHook", "following ${digits.javaClass.simpleName}")
        else HookDiagnostics.event("LockscreenClockHook", "NOT_FOUND", "native digits, following style zoom")
        return source
    }

    private fun findWidgets(view: View): View? {
        val id = view.resources.getIdentifier("vivo_keyguard_widget_group", "id", HookRouter.PLUGIN)
        return if (id == 0) null else view.findViewById(id)
    }

    /** The two sibling containers share parallax. Measure inside them, without rounding each
     * window position separately or letting the common tilt change the available height. */
    private fun widgetTop(view: View, container: View, rect: RectF): Float? {
        rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        var at = view
        while (at.parent !== container.parent) {
            if (!at.matrix.isIdentity) at.matrix.mapRect(rect)
            val parent = at.parent as? View ?: return null
            rect.offset((at.left - parent.scrollX).toFloat(), (at.top - parent.scrollY).toFloat())
            at = parent
        }
        return rect.top + at.top - container.top
    }

    /** Once per process: the container's children, to check which one is followed. */
    private fun reportChildren(attached: Attached) {
        if (reported) return
        reported = true
        attached.container.post {
            val container = attached.container
            val text = container.children.joinToString("; ") { child ->
                val name = runCatching { child.resources.getResourceEntryName(child.id) }.getOrDefault("-")
                "${child.javaClass.name.substringAfterLast('.')}#$name top=${child.top} h=${child.height} v=${child.visibility}"
            }
            HookDiagnostics.event("LockscreenClockHook", "CHILDREN", text)
        }
    }
}
