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
                val card = IslandPlayerExtras.registerPanelAndFindCard(v) ?: return
                if (SettingCache.on(SETTING)) {
                    applyGlass(card)
                } else if (card in styled) {
                    clearGlass(card)
                }
            }
        })

        HookBridge.hookAllMethods(View::class.java, "onDetachedFromWindow", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val v = param.thisObject as? View ?: return
                if (v in styled) {
                    styled.remove(v)
                    lastSig.remove(v)
                }
            }
        })
    }

    private fun stripCardBackground(view: View, cardW: Int, cardH: Int, depth: Int) {
        if (depth > 4) return
        if (view is SeekBar) return
        try {
            // Если это полноразмерный фоновый ImageView карточки (градиент/блюр обложки), а не маленькая квадратная обложка — гасим его
            if (view is ImageView) {
                if (view.width >= (cardW * 0.80f).toInt() && view.height >= (cardH * 0.70f).toInt()) {
                    view.alpha = 0f
                }
                return
            }
            val bg = view.background
            if (bg != null && bg.alpha > 0) {
                val idName = runCatching {
                    if (view.id != View.NO_ID) view.resources.getResourceEntryName(view.id).lowercase() else ""
                }.getOrDefault("")
                val isBig = view.width >= (cardW * 0.80f).toInt() && view.height >= (cardH * 0.65f).toInt()
                if (depth == 0 || isBig || bg is ColorDrawable || bg is GradientDrawable || idName.contains("bg") || idName.contains("background")) {
                    bg.mutate().alpha = 0
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    val ch = view.getChildAt(i) ?: continue
                    if (ch.visibility == View.VISIBLE) {
                        stripCardBackground(ch, cardW, cardH, depth + 1)
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun applyGlass(card: View) {
        val w = card.width
        val h = card.height
        if (w < 64 || h < 64) return

        stripCardBackground(card, w, h, 0)
        val parent = card.parent as? View
        if (parent != null && parent.width <= (w * 1.12f) && parent.height <= (h * 1.12f)) {
            runCatching { parent.background?.mutate()?.alpha = 0 }
        }

        val density = card.resources.displayMetrics.density
        val radius = minOf(minOf(w, h) * 0.48f, 28f * density)
        val sig = (w * 31) xor (h * 53) xor (radius.toInt() * 17)
        if (lastSig[card] == sig && card in styled) return
        lastSig[card] = sig
        styled.add(card)

        try {
            card.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radius)
                }
            }
            card.clipToOutline = true

            viewMethod("setMaterial", INT, INT)?.invoke(card, 0, 0)
            viewMethod("chooseMaterialBlurIteration", INT)?.invoke(card, 4)
            viewMethod("setMaterialColorGain", FLOAT, FLOAT, FLOAT)?.invoke(card, 0f, 0f, 0.1f)
            viewMethod("setMaterialCustomized", FLOAT, FLOAT, INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT, FLOAT, INT)
                ?.invoke(card, 0.05f, 0f, Color.BLACK, 0.24f, 0, 0, 0f, 0, 0, 0f, 0, 1f, 0)
            viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(card, 100f, 60f)
            viewMethod("setGlassEffectInnerStrokeLight", INT, FLOAT, FLOAT, FLOAT, FLOAT, INT, FLOAT)
                ?.invoke(card, Color.WHITE, 0.56f, 0f, -1f, -1f, 4, 0.35f)
            viewMethod("enableMaterialG2Style", BOOLEAN)?.invoke(card, true)
            GlassCalls.tune(card)
            card.invalidate()
        } catch (_: Throwable) {}
    }

    private fun clearGlass(card: View) {
        styled.remove(card)
        lastSig.remove(card)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(card, -1, 0)
        } catch (_: Throwable) {}
    }
}
