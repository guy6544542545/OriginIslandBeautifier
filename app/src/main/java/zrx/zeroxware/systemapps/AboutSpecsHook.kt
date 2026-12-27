package zrx.zeroxware.systemapps

import android.app.Activity
import android.provider.Settings
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.View
import android.widget.TextView
import java.lang.ref.WeakReference
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter

/**
 * Own texts for the spec rows of Settings → About phone. Under `about_phone_device_info`, each
 * spec row (`device_info_cpu`, `device_info_ram`, …) holds its value in a child `summary`
 * TextView, while `product_model` is either such a row or a direct TextView (depending on the
 * Settings build). Hooks on `TextView.setText` miss these texts (the framework's own calls are
 * compiled as direct jumps), so a [SettingsWindows] patch puts the own text back before a frame
 * whenever vivo sets its value. Only the text on screen changes: system properties and other apps
 * stay vivo's.
 */
object AboutSpecsHook {
    private const val FEATURE = "AboutSpecsHook"

    private class Spec(val ids: List<Int>, val text: String)
    private class Config(val info: Int, val summary: Int, val specs: List<Spec>)

    /** Read once per process: applying new texts restarts Settings. */
    private var config: Config? = null
    private var configRead = false

    fun install() = SettingsWindows.add { activity -> config(activity)?.let(::Window) }

    private fun config(activity: Activity): Config? {
        if (configRead) return config
        configRead = true
        val res = activity.resources
        val specs = AboutSpecs.rows.mapNotNull { row ->
            val text = AboutSpecs.decode(Settings.Global.getString(activity.contentResolver, row.key)) ?: return@mapNotNull null
            val ids = row.ids.mapNotNull { name ->
                res.getIdentifier(name, "id", HookRouter.SETTINGS).takeIf { it != 0 }
                    ?: null.also { HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "no view id $name") }
            }
            if (ids.isEmpty()) null else Spec(ids, text)
        }
        if (specs.isEmpty()) return null
        val info = res.getIdentifier("about_phone_device_info", "id", HookRouter.SETTINGS)
        val summary = res.getIdentifier("summary", "id", HookRouter.SETTINGS)
        if (info == 0 || summary == 0) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "about_phone_device_info=$info summary=$summary")
            return null
        }
        HookDiagnostics.event(FEATURE, "INSTALLED", "specs=${specs.size}")
        return Config(info, summary, specs).also { config = it }
    }

    /** The summary view a spec was found in, and the row id it was found under. */
    private class Found(row: View, val id: Int, text: TextView) {
        val row = WeakReference(row)
        val text = WeakReference(text)
        /** Still the same row on screen: a recycled view under another id must not get the text. */
        fun view(): TextView? {
            val text = text.get() ?: return null
            return text.takeIf { row.get()?.id == id && it.isAttachedToWindow }
        }
    }

    /** One window: the views are looked up after a layout, a frame only compares the kept ones. */
    private class Window(val config: Config) : SettingsWindows.Patch {
        private var container: WeakReference<View>? = null
        private val found = arrayOfNulls<Found>(config.specs.size)
        /** A missing row is logged once per window, never per layout. */
        private val logged = HashSet<Int>()

        override fun layout(root: View) {
            // The whole window is searched only until the rows' container shows up; then only it.
            val box = container?.get()?.takeIf { it.isAttachedToWindow }
                ?: root.findViewById<View>(config.info).also { container = it?.let(::WeakReference) }
            for ((i, spec) in config.specs.withIndex()) {
                if (found[i]?.view() != null) continue
                found[i] = null
                if (box == null) continue
                for (id in spec.ids) {
                    val row = box.findViewById<View>(id) ?: continue
                    // Newer Settings builds place `product_model` as a direct TextView instead of a row with `summary`.
                    val text = (row as? TextView) ?: (row.findViewById<View>(config.summary) as? TextView) ?: continue
                    found[i] = Found(row, id, text)
                    break
                }
                if (found[i] == null && logged.add(i)) {
                    HookDiagnostics.event(FEATURE, "NOT_APPLIED", entry(root, spec.ids[0]))
                }
            }
        }

        override fun preDraw() {
            for ((i, spec) in config.specs.withIndex()) {
                val view = found[i]?.view() ?: continue
                val current = view.text
                if (spec.text.contentEquals(current) && !hasImageSpan(current)) continue
                view.text = spec.text
                HookDiagnostics.applied(FEATURE, entry(view, found[i]!!.id))
            }
        }

        private fun hasImageSpan(text: CharSequence?) =
            text is Spanned && text.getSpans(0, text.length, ImageSpan::class.java).isNotEmpty()

        private fun entry(view: View, id: Int) = runCatching { view.resources.getResourceEntryName(id) }.getOrDefault(id.toString())
    }
}
