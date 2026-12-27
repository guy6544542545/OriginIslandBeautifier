package zrx.zeroxware.island

import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.SeekBar
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.glass.BOOLEAN
import zrx.zeroxware.glass.FLOAT
import zrx.zeroxware.glass.GlassCalls
import zrx.zeroxware.glass.INT
import zrx.zeroxware.glass.viewMethod
import zrx.zeroxware.glass.weakViews

object IslandGlass {

    const val SETTING = "zeroxware_island_glass"

    private val PANEL_CLASSES = setOf(
        "com.vivo.musicwidgetmix.view.MusicControlPanelView",
        "com.vivo.musicmixcard.view.MusicControlPanelView"
    )
    private var installed = false
    private val styled = weakViews()
    private val lastSig = java.util.WeakHashMap<View, Int>()

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        if (installed) return
        installed = true

        SettingCache.onChange(SETTING) {
            val on = SettingCache.on(SETTING)
            for (v in styled.toList()) {
                v.post {
                    if (on) {
                        lastSig.remove(v)
                        applyGlass(v)
                    } else {
                        clearGlass(v)
                    }
                }
            }
        }

        HookBridge.hookAllMethods(ViewGroup::class.java, "dispatchDraw", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                if (v.javaClass.name !in PANEL_CLASSES) return
                if (SettingCache.on(SETTING)) {
                    applyGlass(v)
                } else if (v in styled) {
                    clearGlass(v)
                }
            }
        })

        HookBridge.hookAllMethods(View::class.java, "onDetachedFromWindow", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                if (v.javaClass.name !in PANEL_CLASSES) return
                styled.remove(v)
                lastSig.remove(v)
            }
        })
    }

    private fun stripOpaqueBackground(view: View, depth: Int) {
        if (depth > 3) return
        if (view is ImageView || view is SeekBar) return
        try {
            val bg = view.background
            if (bg != null && bg.alpha > 0) {
                val name = view.javaClass.name
                val idName = runCatching {
                    if (view.id != View.NO_ID) view.resources.getResourceEntryName(view.id).lowercase() else ""
                }.getOrDefault("")
                val isBgLayer = depth == 0 || bg is ColorDrawable || bg is GradientDrawable ||
                    idName.contains("bg") || idName.contains("background") || idName.contains("root") ||
                    idName.contains("container") || name.contains("Panel") || name.contains("Card")
                if (isBgLayer) {
                    bg.mutate().alpha = 0
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    val ch = view.getChildAt(i) ?: continue
                    if (ch.visibility == View.VISIBLE) {
                        stripOpaqueBackground(ch, depth + 1)
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun applyGlass(view: View) {
        val w = view.width
        val h = view.height
        if (w < 32 || h < 32) return

        stripOpaqueBackground(view, 0)
        val parent = view.parent as? View
        if (parent != null && parent.width <= (w * 1.15f) && parent.height <= (h * 1.15f)) {
            runCatching { parent.background?.mutate()?.alpha = 0 }
        }

        val density = view.resources.displayMetrics.density
        val radius = minOf(minOf(w, h) * 0.48f, 28f * density)
        val sig = (w * 31) xor (h * 53) xor (radius.toInt() * 17)
        if (lastSig[view] == sig && view in styled) return
        lastSig[view] = sig
        styled.add(view)

        try {
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radius)
                }
            }
            view.clipToOutline = true

            // Точный рецепт cardGlass из SystemGlass.kt (type=0 — SurfaceFlinger блюрит приложения за островком)
            viewMethod("setMaterial", INT, INT)?.invoke(view, 0, 0)
            viewMethod("chooseMaterialBlurIteration", INT)?.invoke(view, 4)
            viewMethod("setMaterialColorGain", FLOAT, FLOAT, FLOAT)?.invoke(view, 0f, 0f, 0.1f)
            viewMethod("setMaterialCustomized", FLOAT, FLOAT, INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT, FLOAT, INT)
                ?.invoke(view, 0.05f, 0f, Color.BLACK, 0.24f, 0, 0, 0f, 0, 0, 0f, 0, 1f, 0)
            viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(view, 100f, 60f)
            viewMethod("setGlassEffectInnerStrokeLight", INT, FLOAT, FLOAT, FLOAT, FLOAT, INT, FLOAT)
                ?.invoke(view, Color.WHITE, 0.56f, 0f, -1f, -1f, 4, 0.35f)
            viewMethod("enableMaterialG2Style", BOOLEAN)?.invoke(view, true)
            GlassCalls.tune(view)
            view.invalidate()
        } catch (_: Throwable) {}
    }

    private fun clearGlass(view: View) {
        styled.remove(view)
        lastSig.remove(view)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(view, -1, 0)
        } catch (_: Throwable) {}
    }
}
