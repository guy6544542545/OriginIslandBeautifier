package zrx.zeroxware.systemui

import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethodOf
import zrx.zeroxware.core.hierarchy
import zrx.zeroxware.core.requireField

/**
 * Lock screen notifications over the clock. When the list is long, scrolling it moves rows above
 * the line under the clock, where vivo's layout clips them (`clipTopAmount`). Without the clip they
 * would still go under the clock: vivo's lock screen (clock, widgets, the blurred header of the
 * notification centre) is `vivo_keyguard_overlay`, a later sibling of the notification container
 * in `notification_panel`, so it is drawn over the list. With the switch on, the clip line is at
 * the screen top on the lock screen, and while rows are above the real line the container is lifted
 * above the overlay (translationZ), so they go over the clock up to the screen edge. At rest the
 * order is vivo's, so the lock screen's own touches are untouched; the shade keeps its own.
 *
 * vivo lays the list out with its own `VivoStackScrollAlgorithm` (AOSP's `StackScrollAlgorithm` is
 * not called on this firmware). On the lock screen it takes the line from its layout strategy
 * (`getClippingDrawStart`) and, in the same pass, clips every row above it and hides rows wholly
 * above it and the children of a group above the group's clip (`hidden`, alpha 0). Zeroing the clip
 * after the pass would leave those hidden, so the line itself is moved: vivo then clips and hides
 * nothing.
 */
internal class LockListOverlap private constructor(private val loader: ClassLoader) {
    private val ambientType = find("$STACK_PACKAGE.AmbientState")
    private val onKeyguard = ambientType.getDeclaredMethod("isOnKeyguard")
    private val stackType = find("$STACK_PACKAGE.NotificationStackScrollLayout")
    private val algorithm = find("$VIVO_STACK_PACKAGE.VivoStackScrollAlgorithm")
    private val layout = algorithm.getDeclaredMethod("resetViewStates", ambientType, Int::class.javaPrimitiveType)

    /** vivo's own line under the clock, from its last lock screen layout. */
    @Volatile private var line = 0f
    /** Whether the layout pass running on this thread is the lock screen's. */
    private val laying = ThreadLocal<Boolean>()
    /** Whether that pass has asked for the line. */
    private val asked = ThreadLocal<Boolean>()

    /** Containers lifted here: only those are put back, any Z vivo sets stays its own. */
    private val lifted = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    private fun find(name: String) = HookDiagnostics.findClass(name, false, loader, FEATURE)

    private fun isOnKeyguard(ambientState: Any?) = ambientState != null && onKeyguard.invoke(ambientState) == true

    /**
     * The line at the screen's top. Up to firmware 17.1.13.6 the algorithm asks a holder for it
     * with the AmbientState (`getClippingDrawStart(AmbientState)`). From 17.1.13.26 it asks the
     * holder for the current strategy and that for the line, with no arguments and only from
     * `resetViewStates`: the strategies' own getters are hooked, and the lock screen is the one
     * `resetViewStates` is laying out at the time ([laying]).
     */
    private fun moveClipLine() {
        val holder = algorithm.getDeclaredField("mLayoutStrategy").type
        val byState = runCatching { holder.getMethod("getClippingDrawStart", ambientType) }.getOrNull()
        val getters = byState?.let(::listOf)
            ?: STRATEGIES.map { find("$VIVO_STACK_PACKAGE.strategy.$it").getDeclaredMethod("getClippingDrawStart") }
        for (getter in getters) HookBridge.hookMethod(getter, object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val keyguard = if (param.args.isNotEmpty()) isOnKeyguard(param.args[0]) else laying.get() == true
                if (!keyguard) return
                asked.set(true)
                if (!isOn()) return
                line = param.result as? Float ?: return
                param.result = 0f
                HookDiagnostics.applied(FEATURE, "lock screen clip line moved to the top")
            }
        })
        HookDiagnostics.applied(FEATURE, "clip line hooked in ${getters.joinToString { it.declaringClass.simpleName }}")
    }

    /** The layout pass: tells [moveClipLine] whose it is, and lifts the list while its rows are above the line. */
    private fun hookLayout() {
        val host = algorithm.requireField("mHostView")
        val rows = RowStates()
        val top = ExpandedTop()
        HookBridge.hookMethod(layout, object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val keyguard = isOnKeyguard(param.args[0])
                laying.set(keyguard)
                asked.set(false)
                if (keyguard && isOn()) top.lend(param.args[0])
            }

            override fun afterSafe(param: MethodHookParam) {
                laying.set(false)
                top.giveBack(param.args[0])
                val stack = host.get(param.thisObject) as? ViewGroup ?: return
                if (!isOn() || !isOnKeyguard(param.args[0])) return lift(stack, false)
                watchGetters(stack)
                lift(stack, stack.alpha > 0f && rows.anyAbove(line - 1f, stack))
            }
        })
    }

    /** Lock screen passes in a row, with the switch on, that never asked for the line. */
    private var unasked = 0
    private var deoptimized = false

    /**
     * A getter as small as the line's can be compiled into vivo's layout itself (ART inlines a call
     * it knows the receivers of), and its hook then never runs. Every lock screen pass asks for the
     * line before it clips, so passes that never ask tell it: the layout is then sent back to the
     * interpreter, which calls the hooked getters, and [stack] is laid out anew.
     */
    private fun watchGetters(stack: ViewGroup) {
        if (asked.get() == true) unasked = 0
        else if (!deoptimized && stack.childCount > 0 && ++unasked >= UNASKED_PASSES) {
            deoptimized = true
            deoptimizeLayout(stack)
        }
    }

    private fun deoptimizeLayout(stack: ViewGroup) {
        if (!HookBridge.deoptimize(FEATURE, layout)) return
        HookDiagnostics.applied(FEATURE, "lock screen layout never asked for the clip line, deoptimized")
        // Not from within this pass: the list clears its update request after it.
        stack.post {
            HookDiagnostics.attempt(FEATURE, "lock screen relayout") {
                val update = stack.javaClass.hierarchy().firstNotNullOf { type ->
                    runCatching { type.getDeclaredMethod("requestChildrenUpdate") }.getOrNull()
                }
                update.apply { isAccessible = true }.invoke(stack)
            }
        }
    }

    /** The notification container over (or back under) vivo's lock screen overlay. */
    private fun lift(stack: View, up: Boolean) {
        val container = stack.parent as? View ?: return
        if (up) {
            if (container.translationZ == LIFT) return
            container.translationZ = LIFT
            lifted += container
            HookDiagnostics.applied(FEATURE, "list lifted over the lock screen")
        } else if (container in lifted) {
            container.translationZ = 0f
            lifted -= container
        }
    }

    /**
     * The expanded list clips its rows again before every frame, past the layout
     * (`NotificationStackScrollLayout`'s pre-draw: `setClipTopAmount` by
     * `getClipTopDuringAnimation`, the line under the clock).
     */
    private fun keepFramesUnclipped() {
        val ambientState = stackType.requireField("mAmbientState")
        HookBridge.hookMethod(method("getClipTopDuringAnimation"), object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val clipped = (param.result as? Int ?: -1) >= 0
                if (clipped && isOn() && isOnKeyguard(ambientState.get(param.thisObject))) param.result = -1
            }
        })
    }

    /**
     * 17.1.13.26 fades the expanded lock screen list out under the clock (`mFadingEdgeActive`, only
     * with vivo's lock screen glass): `updateClipping` cuts the list at that line, and
     * `dispatchDraw` erases the band under it with a DST_OUT gradient as tall as the top row has
     * scrolled past the line. With rows over the clock that band is a pale strip across the card on
     * the line: on the lock screen the fade stays off.
     */
    private fun keepFadeOff() {
        val ambientState = stackType.requireField("mAmbientState")
        val active = stackType.requireField("mFadingEdgeActive")
        val updateClipping = stackType.getDeclaredMethod("updateClipping")
        HookBridge.hookMethod(method("updateFadingEdgeState"), object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val stack = param.thisObject as? View ?: return
                if (!isOn() || !isOnKeyguard(ambientState.get(stack))) return
                param.result = null
                HookDiagnostics.applied(FEATURE, "lock screen list fade and clip under the clock kept off")
                if (!active.getBoolean(stack)) return
                active.setBoolean(stack, false)
                updateClipping.invoke(stack)
                stack.invalidate()
            }
        })
    }

    private fun method(name: String): Method = stackType.diagnosticMethodOf(FEATURE, name)

    /** Where the layout has put the list's rows (`ExpandableViewState`). */
    private inner class RowStates {
        private val rowType = find("com.android.systemui.statusbar.notification.row.ExpandableView")
        private val stateOf = rowType.getMethod("getViewState")
        private val stateType = find("$STACK_PACKAGE.ExpandableViewState")
        private val top = stateType.getField("mYTranslation")
        private val hidden = stateType.getField("hidden")

        fun anyAbove(edge: Float, stack: ViewGroup): Boolean = (0 until stack.childCount).any { i ->
            val row = stack.getChildAt(i)
            if (!rowType.isInstance(row) || row.visibility != View.VISIBLE) return@any false
            val state = stateOf.invoke(row) ?: return@any false
            !hidden.getBoolean(state) && top.getFloat(state) < edge
        }
    }

    /**
     * The expanded list, laid out from the screen's top. It is the only state of vivo's lock screen
     * list that scrolls, and rows scrolled past its top (`AmbientState.mStackY`, the line under the
     * clock) fold into vivo's stack there (`overlapAmountTop`: smaller, fainter, under the next one).
     * For the pass the top goes up to the screen's and the scroll back by as much, so the rows keep
     * their places and nothing is past the top.
     */
    private inner class ExpandedTop {
        private val top = field("mStackY", "list top")
        private val scroll = field("mScrollY", "list scroll")
        private val state = listState()
        /** The list's own top while a pass runs without it, px; 0 for none. */
        private var lent = 0f

        private fun field(name: String, what: String): Field? =
            HookDiagnostics.optional(FEATURE, what) { ambientType.requireField(name) }

        /** Reads the state of vivo's lock screen list (pill, plain, [EXPANDED], stack); null when unknown. */
        private fun listState(): () -> Int? = runCatching {
            val type = find("com.vivo.systemui.statusbar.notification.VivoKeyguardNotificationStateManage")
            val instance = type.getMethod("getInstance")
            val current = type.requireField("mCurrentState")
            return@runCatching { runCatching { current.getInt(instance.invoke(null)) }.getOrNull() }
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_FOUND", "lock screen list state", it) }.getOrDefault { null }

        fun lend(ambientState: Any) {
            lent = 0f
            if (top == null || scroll == null || state() != EXPANDED) return
            val from = top.getFloat(ambientState)
            // The scroll is whole pixels: the rest of the top stays.
            val shift = from.toInt()
            if (shift <= 0) return
            top.setFloat(ambientState, from - shift)
            scroll.setInt(ambientState, scroll.getInt(ambientState) - shift)
            lent = from
            HookDiagnostics.applied(FEATURE, "expanded list stacks from the screen top")
        }

        fun giveBack(ambientState: Any) {
            if (lent <= 0f) return
            scroll?.setInt(ambientState, scroll.getInt(ambientState) + lent.toInt())
            top?.setFloat(ambientState, lent)
            lent = 0f
        }
    }

    companion object {
        private const val FEATURE = LockscreenNotificationsHook.FEATURE
        private const val STACK_PACKAGE = "com.android.systemui.statusbar.notification.stack"
        private const val VIVO_STACK_PACKAGE = "com.vivo.systemui.statusbar.notification.stack"
        /** The two layout strategies behind `ILayoutStrategy`, which hold the line under the clock. */
        private val STRATEGIES = listOf("FollowLayoutStrategy", "NonFollowLayoutStrategy")
        /** `VivoKeyguardNotificationStateManage.mCurrentState` of the expanded list (with its collapse button). */
        private const val EXPANDED = 2
        private const val UNASKED_PASSES = 3
        private const val LIFT = 1f

        private fun isOn() = SettingCache.on(Keys.LOCK_NOTIFICATIONS_OVERLAP)

        fun install(loader: ClassLoader) = with(LockListOverlap(loader)) {
            moveClipLine()
            hookLayout()
            HookDiagnostics.optional(FEATURE, "expanded list clip") { keepFramesUnclipped() }
            HookDiagnostics.optional(FEATURE, "list fade under the clock") { keepFadeOff() }
        }
    }
}
