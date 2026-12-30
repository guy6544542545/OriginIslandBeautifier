package zrx.zeroxware.island

import android.graphics.Color
import android.graphics.Outline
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
    private val lastRect = WeakHashMap<View, RectF>()
    private val lastRad = WeakHashMap<View, Float>()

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
        if (mainCapField == null || containerField == null) return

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

        HookBridge.hookAllMethods(animCls, "drawBounds", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val mainCap = mainCapField.get(param.thisObject) ?: return
                val container = containerField.get(param.thisObject) as? View ?: return
                if (getExpandFrac == null) {
                    getExpandFrac = findMethod(mainCap.javaClass, "getExpandFraction")
                    getDisplayRect = findMethod(mainCap.javaClass, "getDisplayRect")
                }
                val expandFrac = (runCatching { getExpandFrac?.invoke(mainCap) as? Float }.getOrNull()) ?: 0f
                val rect = (runCatching { getDisplayRect?.invoke(mainCap) as? RectF }.getOrNull()) ?: return
                val d = container.resources.displayMetrics.density
                val enabled = SettingCache.on(SETTING)
                val isExpanded = expandFrac > 0.25f && rect.width() > 96f * d && rect.height() > 64f * d

                if (enabled && isExpanded) {
                    stripExpandedCardOpaqueBg(container, true, rect.width(), rect.height(), 0)
                    applyGlassOnContainer(container, rect, d)
                } else if (container in styled) {
                    clearGlass(container, restoreBg = !enabled)
                }
            }
        })
        HookDiagnostics.applied("IslandGlass", "hooked ContainerAnimatorCommon#drawBounds")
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

    private fun stripExpandedCardOpaqueBg(v: View, strip: Boolean, pillW: Float, pillH: Float, depth: Int) {
        if (depth > 8) return
        if (depth > 0) {
            val isFullLayer = v.width >= (pillW * 0.65f).toInt() && v.height >= (pillH * 0.45f).toInt()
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
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                v.getChildAt(i)?.let { stripExpandedCardOpaqueBg(it, strip, pillW, pillH, depth + 1) }
            }
        }
    }

    private fun applyGlassOnContainer(container: View, rect: RectF, density: Float) {
        val radius = minOf(minOf(rect.width(), rect.height()) * 0.48f, 28f * density)
        val prevRect = lastRect[container]
        val rectChanged = prevRect == null ||
            kotlin.math.abs(prevRect.left - rect.left) > 1f ||
            kotlin.math.abs(prevRect.top - rect.top) > 1f ||
            kotlin.math.abs(prevRect.right - rect.right) > 1f ||
            kotlin.math.abs(prevRect.bottom - rect.bottom) > 1f
        if (rectChanged) {
            lastRect[container] = RectF(rect)
            lastRad[container] = radius
        }

        val sig = (rect.width().toInt() * 31) xor (rect.height().toInt() * 53) xor (radius.toInt() * 17)
        val already = container in styled
        if (already && lastSig[container] == sig) return
        lastSig[container] = sig

        try {
            if (!already) {
                styled.add(container)
                container.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        val r = lastRect[v]
                        val rad = lastRad[v] ?: (28f * v.resources.displayMetrics.density)
                        if (r != null && r.width() > 4f && r.height() > 4f) {
                            outline.setRoundRect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt(), rad)
                        } else {
                            outline.setRoundRect(0, 0, v.width, v.height, rad)
                        }
                    }
                }
                container.clipToOutline = true
                viewMethod("setMaterial", INT, INT)?.invoke(container, 0, 0)
                viewMethod("chooseMaterialBlurIteration", INT)?.invoke(container, 4)
                viewMethod("setMaterialColorGain", FLOAT, FLOAT, FLOAT)?.invoke(container, 0f, 0f, 0.1f)
                viewMethod("setMaterialCustomized", FLOAT, FLOAT, INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT, FLOAT, INT)
                    ?.invoke(container, 0.05f, 0f, Color.BLACK, 0.24f, 0, 0, 0f, 0, 0, 0f, 0, 1f, 0)
                viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(container, 100f, 60f)
                viewMethod("setGlassEffectInnerStrokeLight", INT, FLOAT, FLOAT, FLOAT, FLOAT, INT, FLOAT)
                    ?.invoke(container, Color.WHITE, 0.56f, 0f, -1f, -1f, 4, 0.35f)
                viewMethod("enableMaterialG2Style", BOOLEAN)?.invoke(container, true)
                GlassCalls.tune(container)
                HookDiagnostics.applied("IslandGlass", "glass active on ${container.javaClass.simpleName} ${rect.width().toInt()}x${rect.height().toInt()}")
            } else if (rectChanged) {
                container.invalidateOutline()
            }
        } catch (_: Throwable) {}
    }

    private fun clearGlass(container: View, restoreBg: Boolean) {
        styled.remove(container)
        lastSig.remove(container)
        lastRect.remove(container)
        lastRad.remove(container)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(container, -1, 0)
            container.outlineProvider = ViewOutlineProvider.BACKGROUND
            container.clipToOutline = false
        } catch (_: Throwable) {}
        if (restoreBg) {
            stripExpandedCardOpaqueBg(container, false, 1f, 1f, 0)
        }
    }
}
