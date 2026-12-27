package zrx.zeroxware.island

import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import zrx.zeroxware.core.ClassWatcher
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

    private val PANEL_CLASSES = listOf(
        "com.vivo.musicwidgetmix.view.MusicControlPanelView",
        "com.vivo.musicmixcard.view.MusicControlPanelView"
    )
    private var installed = false
    private val styled = weakViews()
    private val lastSig = java.util.WeakHashMap<View, Int>()

    fun install(loader: ClassLoader?) {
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

        for (clsName in PANEL_CLASSES) {
            ClassWatcher.watch(clsName, loader) { cls ->
                hookPanelClass(cls)
            }
        }
    }

    private fun hookPanelClass(cls: Class<*>) {
        HookBridge.hookAllMethods(cls, "dispatchDraw", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                if (SettingCache.on(SETTING)) {
                    applyGlass(v)
                } else if (v in styled) {
                    clearGlass(v)
                }
            }
        })
        HookBridge.hookAllMethods(cls, "onAttachedToWindow", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                if (SettingCache.on(SETTING)) {
                    v.post { applyGlass(v) }
                }
            }
        })
        HookBridge.hookAllMethods(cls, "onDetachedFromWindow", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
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
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w < 32f || h < 32f) return

        stripOpaqueBackground(view, 0)
        // Пробуем также очистить фон родительской обёртки карточки в островке
        val parent = view.parent as? View
        if (parent != null && parent.width <= (w * 1.15f) && parent.height <= (h * 1.15f)) {
            runCatching { parent.background?.mutate()?.alpha = 0 }
        }

        val density = view.resources.displayMetrics.density
        val radius = minOf(minOf(w, h) * 0.48f, 28f * density)
        val sig = (w.toInt() * 31) xor (h.toInt() * 53) xor (radius.toInt() * 17)
        if (lastSig[view] == sig && view in styled) return
        lastSig[view] = sig
        styled.add(view)

        try {
            val rect = RectF(0f, 0f, w, h)
            viewMethod("setMaterial", INT, INT)?.invoke(view, 0, 0)
            viewMethod("setMaterialForBackground", INT, INT)?.invoke(view, 0, 0)
            viewMethod("setMaterialRadius", FLOAT)?.invoke(view, radius)
            viewMethod("setMaterialRegion", RectF::class.java)?.invoke(view, rect)
            viewMethod("setNeedUpdateWithWindow", BOOLEAN)?.invoke(view, true)
            GlassCalls.tune(view)
        } catch (_: Throwable) {}
    }

    private fun clearGlass(view: View) {
        styled.remove(view)
        lastSig.remove(view)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(view, -1, 0)
            viewMethod("setMaterialForBackground", INT, INT)?.invoke(view, -1, 0)
        } catch (_: Throwable) {}
    }
}
