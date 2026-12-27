package zrx.zeroxware.core

import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Member
import java.util.concurrent.ConcurrentHashMap

/**
 * Every module callback is isolated; repeated failures disable that callback in this process.
 * The per-call path is allocation-light: keys are built once per hooked member, CALLBACK and
 * VALUE_CHANGED are recorded once, and nothing is read from Settings here.
 *
 * [owner] names the feature the hook belongs to (its kill switch and its group on the hook status
 * screen); left out, it is the class that creates the hook.
 */
abstract class DiagnosticHook(priority: Int = 50, owner: String? = null) : XC_MethodHook(priority) {
    companion object {
        private val active = ThreadLocal.withInitial { HashSet<DiagnosticHook>(4) }
        private val earlyField by lazy {
            runCatching { MethodHookParam::class.java.getDeclaredField("returnEarly").apply { isAccessible = true } }.getOrNull()
        }
    }

    internal val feature = owner ?: HookDiagnostics.feature()

    private class State(val key: String) {
        @Volatile var failures = 0
        @Volatile var called = false
        @Volatile var changed = false
    }

    private val states = ConcurrentHashMap<Member, Array<State>>()
    /** A side nobody overrode says so on its first call and costs nothing from then on. */
    @Volatile private var noBefore = false
    @Volatile private var noAfter = false

    protected open fun beforeSafe(param: MethodHookParam) {
        noBefore = true
    }

    protected open fun afterSafe(param: MethodHookParam) {
        noAfter = true
    }

    final override fun beforeHookedMethod(param: MethodHookParam) {
        if (!noBefore) invokeSafe(param, true)
    }

    final override fun afterHookedMethod(param: MethodHookParam) {
        if (!noAfter) invokeSafe(param, false)
    }

    private fun invokeSafe(param: MethodHookParam, before: Boolean) {
        val running = active.get()!!
        if (!running.add(this)) return
        try {
            invokeGuarded(param, before)
        } finally {
            running.remove(this)
        }
    }

    private fun stateOf(member: Member, before: Boolean): State {
        val pair = states[member] ?: run {
            val name = member.toString()
            arrayOf(State("$name:true"), State("$name:false")).also { states.putIfAbsent(member, it) }
        }
        return if (before) pair[0] else pair[1]
    }

    private fun invokeGuarded(param: MethodHookParam, before: Boolean) {
        val state = stateOf(param.method, before)
        if (state.failures >= 3 || !HookDiagnostics.enabled(feature)) return
        if (!state.called) {
            state.called = true
            HookDiagnostics.event(feature, "CALLBACK", state.key)
        }
        val args = param.args
        val saved = if (args.isNullOrEmpty()) args else args.copyOf()
        val result = param.result
        val error = param.throwable
        val early = if (before) earlyField else null
        val returnEarly = early?.let { runCatching { it.getBoolean(param) }.getOrNull() }
        try {
            if (before) beforeSafe(param) else afterSafe(param)
            if (!state.changed && (param.result !== result || (saved != null && !param.args.contentEquals(saved)))) {
                state.changed = true
                HookDiagnostics.event(feature, "VALUE_CHANGED", state.key)
            }
        } catch (e: Throwable) {
            state.failures++
            saved?.copyInto(param.args)
            if (error != null) param.throwable = error else param.result = result
            if (returnEarly != null) runCatching { early.setBoolean(param, returnEarly) }
            HookDiagnostics.event(feature, "CALLBACK_ERROR", "${state.key} attempt=${state.failures}", e)
        }
    }
}
