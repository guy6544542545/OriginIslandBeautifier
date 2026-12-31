package zrx.zeroxware.island

import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ProgressBar
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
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

    private const val TAG_ORIG_BG = 0x5A525811
    private const val TAG_ORIG_ALPHA = 0x5A525812

    private var settingsObserved = false
    private var animatorHooked = false
    private val styled = weakViews()
    private val lastSig = WeakHashMap<View, Int>()

    fun install(loader: ClassLoader?) {
        if (!settingsObserved) {
            settingsObserved = true
            SettingCache.onChange(SETTING) {
                val on = SettingCache.on(SETTING)
                for (v in styled.toList()) {
                    v.post {
                        if (!on) {
                            clearGlass(v, restoreBg = true)
                        } else {
                            lastSig.remove(v)
                            v.invalidate()
                        }
                    }
                }
            }
        }
        if (animatorHooked || loader == null) return
        val animCls = runCatching {
            loader.loadClass("com.vivo.island.animation.ContainerAnimatorCommon")
        }.getOrNull() ?: return
        animatorHooked = true

        val mainCapField = findField(animCls, "mMainCapsule")
        val containerField = findField(animCls, "mContainer")
        val paintField = findField(animCls, "mPaint")
        val shadowPaintField = findField(animCls, "mShadowPaint")
        if (mainCapField == null || containerField == null) return

        // Не даём Vivo вешать свой полноширинный блюр на DynamicCapsuleContainer
        findMethod(animCls, "updateBlurAppearance", Boolean::class.javaPrimitiveType)?.let { m ->
            HookBridge.hookAllMethods(m.declaringClass, "updateBlurAppearance", object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    if (SettingCache.on(SETTING) && param.args.isNotEmpty() && param.args[0] is Boolean) {
                        param.args[0] = false
                    }
                }
            })
        }

        var getExpandFrac: Method? = null
        var getDisplayRect: Method? = null
        var expandedField: Field? = null
        var expandedFieldTried = false

        HookBridge.hookAllMethods(animCls, "drawBounds", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val mainCap = mainCapField.get(param.thisObject) ?: return
                if (getExpandFrac == null) {
                    getExpandFrac = findMethod(mainCap.javaClass, "getExpandFraction")
                    getDisplayRect = findMethod(mainCap.javaClass, "getDisplayRect")
                }
                val expandFrac = (runCatching { getExpandFrac?.invoke(mainCap) as? Float }.getOrNull()) ?: 0f
                val hideBlackPill = SettingCache.on(SETTING) && expandFrac > 0.25f
                val p = paintField?.get(param.thisObject) as? Paint
                if (p != null) {
                    p.alpha = if (hideBlackPill) 0 else 255
                }
                val sp = shadowPaintField?.get(param.thisObject) as? Paint
                if (sp != null) {
                    sp.alpha = if (hideBlackPill) 0 else 255
                }
            }

            override fun afterSafe(param: MethodHookParam) {
                val p = paintField?.get(param.thisObject) as? Paint
                if (p != null && p.alpha != 255) p.alpha = 255
                val sp = shadowPaintField?.get(param.thisObject) as? Paint
                if (sp != null && sp.alpha != 255) sp.alpha = 255

                val mainCap = mainCapField.get(param.thisObject) ?: return
                val container = containerField.get(param.thisObject) as? View ?: return
                if (!expandedFieldTried) {
                    expandedFieldTried = true
                    expandedField = findField(container.javaClass, "mCapContentExpanded")
                }
                val expanded = expandedField?.get(container) as? View ?: return
                val expandFrac = (runCatching { getExpandFrac?.invoke(mainCap) as? Float }.getOrNull()) ?: 0f
                val rect = (runCatching { getDisplayRect?.invoke(mainCap) as? RectF }.getOrNull()) ?: return
                val d = container.resources.displayMetrics.density
                val enabled = SettingCache.on(SETTING)
                val isExpanded = expandFrac > 0.25f && rect.width() > 96f * d && rect.height() > 64f * d

                if (enabled && isExpanded && expanded.width > 64 && expanded.height > 64) {
                    stripExpandedCardOpaqueBg(expanded, true, expanded.width.toFloat(), expanded.height.toFloat(), 0)
                    applyGlassOnCard(expanded, d)
                } else if (expanded in styled) {
                    clearGlass(expanded, restoreBg = !enabled)
                }
            }
        })
        HookDiagnostics.applied("IslandGlass", "hooked ContainerAnimatorCommon for mCapContentExpanded")
    }

    fun attachCard(@Suppress("UNUSED_PARAMETER") card: View) {}
    fun attachFromPanel(@Suppress("UNUSED_PARAMETER") panel: View) {}

    private fun findField(cls: Class<*>, name: String): Field? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            runCatching { return c.getDeclaredField(name).apply { isAccessible = true } }
            c = c.superclass
        }
        return null
    }

    private fun findMethod(cls: Class<*>, name: String, vararg params: Class<*>?): Method? {
        var c: Class<*>? = cls
        val nonNull = params.filterNotNull().toTypedArray()
        while (c != null && c != Any::class.java) {
            runCatching { return c.getDeclaredMethod(name, *nonNull).apply { isAccessible = true } }
            c = c.superclass
        }
        return null
    }

    private fun stripExpandedCardOpaqueBg(v: View, strip: Boolean, cardW: Float, cardH: Float, depth: Int) {
        if (depth > 8) return
        val isFullLayer = depth == 0 || (v.width >= (cardW * 0.65f).toInt() && v.height >= (cardH * 0.45f).toInt())
        if (isFullLayer) {
            if (v is ViewGroup) {
                if (strip) {
                    val bg = v.background
                    if (bg != null) {
                        if (v.getTag(TAG_ORIG_BG) == null) v.setTag(TAG_ORIG_BG, bg)
                        v.background = null
                    }
                } else {
                    val orig = v.getTag(TAG_ORIG_BG) as? Drawable
                    if (orig != null) {
                        v.background = orig
                        v.setTag(TAG_ORIG_BG, null)
                    }
                }
            } else if (v !is TextView && v !is ProgressBar) {
                if (strip) {
                    if (v.alpha > 0.01f) {
                        if (v.getTag(TAG_ORIG_ALPHA) == null) v.setTag(TAG_ORIG_ALPHA, v.alpha)
                        v.alpha = 0f
                    }
                } else {
                    val origA = v.getTag(TAG_ORIG_ALPHA) as? Float
                    if (origA != null) {
                        v.alpha = origA
                        v.setTag(TAG_ORIG_ALPHA, null)
                    }
                }
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                v.getChildAt(i)?.let { stripExpandedCardOpaqueBg(it, strip, cardW, cardH, depth + 1) }
            }
        }
    }

    private fun applyGlassOnCard(card: View, density: Float) {
        val w = card.width
        val h = card.height
        val radius = minOf(minOf(w, h) * 0.48f, 28f * density)
        val sig = (w * 31) xor (h * 53) xor (radius.toInt() * 17)
        if (card in styled && lastSig[card] == sig) return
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
            HookDiagnostics.applied("IslandGlass", "glass on mCapContentExpanded ${w}x${h}")
        } catch (_: Throwable) {}
    }

    private fun clearGlass(card: View, restoreBg: Boolean) {
        styled.remove(card)
        lastSig.remove(card)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(card, -1, 0)
            card.outlineProvider = ViewOutlineProvider.BACKGROUND
            card.clipToOutline = false
        } catch (_: Throwable) {}
        if (restoreBg) {
            stripExpandedCardOpaqueBg(card, false, 1f, 1f, 0)
        }
    }
}
