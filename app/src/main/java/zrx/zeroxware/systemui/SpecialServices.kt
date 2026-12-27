package zrx.zeroxware.systemui

import android.app.Dialog
import android.content.res.Resources
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.children
import zrx.zeroxware.core.hierarchy

/**
 * "Службы" become "спецслужбы" in SystemUI's running services UI:
 * - the control center row ("Работает спецслужб: 4"): `VivoFrontServiceView` (and the theme
 *   overlay lambda that redraws it) set `mFrontServiceText` from
 *   `plurals/vivo_running_services_description` with `Resources.getQuantityString(id, n, n)`, so
 *   that call gets its result rewritten for this one id;
 * - vivo caps the row's text in `onMeasure` (`setMaxWidth(getTextViewMaxWidth())`: 190dp minus
 *   the arrow and other chips), and the longer word overflows it by a few pixels. While the row
 *   shows the swapped text, that cap gets [EXTRA_DP] more (the row has ~14dp to the end of its
 *   container and more to the settings button); if it still does not fit, the text shrinks down
 *   to [MIN_SCALE]. vivo's own texts in the same row ("Используется …") keep its cap and size;
 * - the "Работающие службы" dialog (`FgsManagerControllerImpl.showDialog$2`): its title and
 *   message come from `setTitle(int)` and the content layout's XML, so the texts are rewritten in
 *   the dialog's views once it is attached.
 * Other locales have no "служб" and stay as they are.
 */
object SpecialServices {
    private const val FEATURE = "SpecialServices"
    private const val PLURAL = "vivo_running_services_description"
    private const val ROW = "com.vivo.systemui.serviceAndPermission.VivoFrontServiceView"
    private const val FGS_MANAGER = "com.android.systemui.qs.FgsManagerControllerImpl"
    private const val EXTRA_DP = 12f
    private const val MIN_SCALE = 0.8f
    /** Measuring and drawing round differently: keep this much slack so the text is not ellipsized. */
    private const val SLACK_PX = 2
    private const val SWAPPED = "пецслужб"
    private val WORD = Regex("(?<![Сс]пец)([Сс])лужб")

    /** `Resources` and `TextView` are the framework's: one hook per process, whatever loader [install] gets next. */
    private val frameworkHooked = AtomicBoolean()

    /** 0 until resolved, -1 when SystemUI has no such plural. */
    @Volatile private var pluralId = 0

    /** [base, last size set here] per row text; the module's R ids are not safe as view tag keys in SystemUI. */
    private val baseSizes = WeakHashMap<TextView, FloatArray>()

    /** The row text whose `setMaxWidth` is due inside the current `onMeasure`, and the cap it gets instead. */
    private class Widen(val view: TextView, val max: Int)
    private val widen = ThreadLocal<Widen?>()

    fun install(loader: ClassLoader) {
        if (frameworkHooked.compareAndSet(false, true)) {
            installPlural()
            installMaxWidth()
        }
        HookDiagnostics.guarded(FEATURE, "row fit") { installRowFit(loader) }
        HookDiagnostics.guarded(FEATURE, "dialog") { installDialog(loader) }
    }

    fun swap(text: CharSequence): CharSequence =
        if (WORD.containsMatchIn(text)) WORD.replace(text) { if (it.groupValues[1] == "С") "Спецслужб" else "спецслужб" } else text

    private fun installPlural() {
        val method = Resources::class.java.getMethod(
            "getQuantityString", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Array<Any>::class.java,
        )
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (param.args[0] as Int != pluralId()) return
                val text = param.result as? String ?: return
                param.result = swap(text).toString()
            }
        })
        HookDiagnostics.applied(FEATURE, "Resources.getQuantityString")
    }

    /** vivo's `onMeasure` calls `TextView.setMaxWidth` from SystemUI code, so that call is hookable. */
    private fun installMaxWidth() {
        val method = TextView::class.java.getMethod("setMaxWidth", Int::class.javaPrimitiveType)
        HookBridge.hookMethod(method, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val pending = widen.get() ?: return
                if (param.thisObject === pending.view) param.args[0] = pending.max
            }
        })
        HookDiagnostics.applied(FEATURE, "TextView.setMaxWidth")
    }

    private fun installRowFit(loader: ClassLoader) {
        val row = HookDiagnostics.findClass(ROW, false, loader)
        val textField = row.getField("mFrontServiceText")
        val maxWidth = row.getDeclaredMethod("getTextViewMaxWidth").apply { isAccessible = true }
        val onMeasure = row.getDeclaredMethod("onMeasure", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        HookBridge.hookMethod(onMeasure, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                widen.set(null)
                val text = textField.get(param.thisObject) as? TextView ?: return
                val max = maxWidth.invoke(param.thisObject) as Int
                if (max > 0 && SWAPPED in text.text) {
                    val wider = max + TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, EXTRA_DP, text.resources.displayMetrics).toInt()
                    widen.set(Widen(text, wider))
                    resize(text, fitted(text, wider, base(text)))
                } else {
                    resize(text, base(text))
                }
            }

            override fun afterSafe(param: MethodHookParam) = widen.set(null)
        })
        HookDiagnostics.applied(FEATURE, "VivoFrontServiceView.onMeasure")
    }

    /** vivo's size for [view]; a size vivo sets itself (theme, font scale) becomes the new base. */
    private fun base(view: TextView): Float {
        val sizes = synchronized(baseSizes) { baseSizes.getOrPut(view) { floatArrayOf(view.textSize, view.textSize) } }
        if (abs(view.textSize - sizes[1]) > 0.5f) {
            sizes[0] = view.textSize
            sizes[1] = view.textSize
        }
        return sizes[0]
    }

    private fun resize(view: TextView, size: Float) {
        synchronized(baseSizes) { baseSizes[view]?.set(1, size) }
        if (abs(view.textSize - size) > 0.5f) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    /** [base] if the text fits [max] px at it, else a smaller size that fits, never below [MIN_SCALE]. */
    private fun fitted(view: TextView, max: Int, base: Float): Float {
        val room = max - view.totalPaddingLeft - view.totalPaddingRight - SLACK_PX
        val paint = TextPaint(view.paint).apply { textSize = base }
        val needed = paint.measureText(view.text, 0, view.text.length)
        return if (needed <= room || room <= 0) base else (base * room / needed).coerceAtLeast(base * MIN_SCALE)
    }

    private fun installDialog(loader: ClassLoader) {
        val manager = HookDiagnostics.findClass(FGS_MANAGER, false, loader)
        val dialogField = manager.getField("dialog")
        val show = manager.declaredMethods.filter { it.name.startsWith("showDialog") && it.parameterCount == 1 }
        check(show.isNotEmpty()) { "no showDialog in $FGS_MANAGER" }
        val hook = object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val dialog = dialogField.get(param.thisObject) as? Dialog ?: return
                val decor = dialog.window?.decorView ?: return
                // Runs once the dialog is attached, after its onCreate has built the title view.
                decor.post { rewrite(decor) }
            }
        }
        show.forEach { HookBridge.hookMethod(it, hook) }
        HookDiagnostics.applied(FEATURE, "FgsManagerControllerImpl.${show.first().name}")
    }

    private fun rewrite(view: View) {
        if (isRecycler(view)) return
        when (view) {
            is TextView -> view.text?.let { text -> swap(text).takeIf { it !== text }?.let(view::setText) }
            is ViewGroup -> view.children.forEach(::rewrite)
        }
    }

    /** App rows are bound later by the adapter and carry app labels; SystemUI's RecyclerView is its own class, matched by name. */
    private fun isRecycler(view: View) = view.javaClass.hierarchy().any { it.name == "androidx.recyclerview.widget.RecyclerView" }

    /** Read from SystemUI's own resources: a plugin's `Resources` passing through here may not know the id. */
    private fun pluralId(): Int {
        pluralId.takeIf { it != 0 }?.let { return it }
        val resources = HookDiagnostics.currentApplication()?.resources ?: return 0
        val id = resources.getIdentifier(PLURAL, "plurals", HookRouter.SYSTEMUI)
        return (if (id == 0) -1 else id).also { pluralId = it }
    }
}
