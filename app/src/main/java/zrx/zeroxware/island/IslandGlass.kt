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
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.glass.BOOLEAN
import zrx.zeroxware.glass.FLOAT
import zrx.zeroxware.glass.GlassCalls
import zrx.zeroxware.glass.INT
import zrx.zeroxware.glass.viewMethod
import zrx.zeroxware.glass.weakViews

object IslandGlass {

    const val SETTING = "zeroxware_island_glass"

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
    }

    private const val TAG_LAYOUT = 0x5A525809

    fun attachCard(card: View) {
        if (card.getTag(TAG_LAYOUT) != true) {
            card.setTag(TAG_LAYOUT, true)
            card.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width >= 64 && v.height >= 64) {
                    if (SettingCache.on(SETTING)) applyGlass(v) else if (v in styled) clearGlass(v)
                }
            }
        }
        if (card.width >= 64 && card.height >= 64) {
            if (SettingCache.on(SETTING)) applyGlass(card) else if (card in styled) clearGlass(card)
        } else {
            card.post {
                if (card.width >= 64 && card.height >= 64) {
                    if (SettingCache.on(SETTING)) applyGlass(card) else if (card in styled) clearGlass(card)
                }
            }
        }
    }

    fun attachFromPanel(panel: View) {
        panel.post {
            val card = IslandPlayerExtras.findCardRoot(panel) ?: return@post
            attachCard(card)
        }
    }

    private fun stripCardBackground(view: View, cardW: Int, cardH: Int, depth: Int) {
        if (depth > 4 || view is SeekBar) return
        try {
            if (view is ImageView) {
                if (view.width >= (cardW * 0.78f).toInt() && view.height >= (cardH * 0.65f).toInt()) {
                    view.alpha = 0f
                }
                return
            }
            val bg = view.background
            if (bg != null && bg.alpha > 0) {
                val idName = runCatching {
                    if (view.id != View.NO_ID) view.resources.getResourceEntryName(view.id).lowercase() else ""
                }.getOrDefault("")
                val isBig = view.width >= (cardW * 0.78f).toInt() && view.height >= (cardH * 0.60f).toInt()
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
        // Чистим фон и у родительской обёртки карточки (если она примерно того же размера)
        var p = card.parent as? View
        var up = 0
        while (p != null && up < 3) {
            if (p.width <= (w * 1.15f).toInt() && p.height <= (h * 1.15f).toInt()) {
                runCatching { p.background?.mutate()?.alpha = 0 }
                if (p is ViewGroup) {
                    for (i in 0 until p.childCount) {
                        val sib = p.getChildAt(i)
                        if (sib is ImageView && sib.width >= (w * 0.80f).toInt() && sib.height >= (h * 0.70f).toInt()) {
                            sib.alpha = 0f
                        }
                    }
                }
            }
            p = p.parent as? View
            up++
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
            HookDiagnostics.applied("IslandGlass", "glass on ${card.javaClass.simpleName} ${w}x${h}")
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
