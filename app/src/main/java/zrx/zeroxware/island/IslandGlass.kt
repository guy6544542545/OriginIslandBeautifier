package zrx.zeroxware.island

import android.graphics.Color
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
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

    private const val CONTAINER_CLASS = "com.vivo.island.view.DynamicCapsuleContainer"
    private val hooked = HashSet<Class<*>>()
    private val styled = weakViews()
    private val lastSig = java.util.WeakHashMap<View, Int>()
    private var observerRegistered = false

    fun install(loader: ClassLoader?) {
        if (!observerRegistered) {
            observerRegistered = true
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
        ClassWatcher.watch(CONTAINER_CLASS, loader) { cls ->
            if (!hooked.add(cls)) return@watch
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
            HookBridge.hookAllMethods(cls, "onDetachedFromWindow", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    val v = param.thisObject as? View ?: return
                    styled.remove(v)
                    lastSig.remove(v)
                }
            })
        }
    }

    private fun findCapsuleRect(container: View): RectF? {
        val w = container.width.toFloat()
        val h = container.height.toFloat()
        if (w < 16f || h < 16f) return null
        try {
            var c: Class<*>? = container.javaClass
            while (c != null && c != Any::class.java) {
                val f = c.declaredFields.firstOrNull { it.name == "mMainCapsule" }
                if (f != null) {
                    f.isAccessible = true
                    val cap = f.get(container) as? View
                    if (cap != null && cap.visibility == View.VISIBLE && cap.width >= 16 && cap.height >= 16) {
                        return RectF(
                            cap.left + cap.translationX,
                            cap.top + cap.translationY,
                            cap.right + cap.translationX,
                            cap.bottom + cap.translationY
                        )
                    }
                    break
                }
                c = c.superclass
            }
        } catch (_: Throwable) {}
        return RectF(0f, 0f, w, h)
    }

    private fun stripOpaqueBg(view: View) {
        try {
            view.background?.let { bg ->
                if (bg.alpha > 0) bg.mutate().alpha = 0
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    val ch = view.getChildAt(i) ?: continue
                    val name = ch.javaClass.name
                    if (name.contains("Capsule") || name.contains("Card") || name.contains("Container")) {
                        ch.background?.let { bg ->
                            if (bg.alpha > 0) bg.mutate().alpha = 0
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun applyGlass(view: View) {
        val rect = findCapsuleRect(view) ?: return
        val minDim = minOf(rect.width(), rect.height())
        if (minDim < 14f) return
        val radius = if (minDim < 180f) minDim * 0.5f else minOf(minDim * 0.45f, 28f * view.resources.displayMetrics.density)
        val sig = (rect.left.toInt() * 7) xor (rect.top.toInt() * 13) xor
            (rect.width().toInt() * 31) xor (rect.height().toInt() * 53) xor (radius.toInt() * 19)

        stripOpaqueBg(view)
        if (lastSig[view] == sig && view in styled) return
        lastSig[view] = sig
        styled.add(view)

        try {
            viewMethod("setMaterial", INT, INT)?.invoke(view, 0, 0)
            viewMethod("setMaterialForceUpdateBg", BOOLEAN)?.invoke(view, true)
            viewMethod("setMaterialOnlyAffectByWindowBelow", BOOLEAN)?.invoke(view, true)
            viewMethod("chooseMaterialBlurIteration", INT)?.invoke(view, 4)
            viewMethod("setMaterialColorGain", FLOAT, FLOAT, FLOAT)?.invoke(view, 0f, 0f, 0.1f)
            viewMethod(
                "setMaterialCustomized",
                FLOAT, FLOAT, INT, FLOAT, INT, INT, FLOAT, INT, INT, FLOAT, INT, FLOAT, INT
            )?.invoke(view, 0.05f, 0f, Color.BLACK, 0.01f, 0, 0, 0f, 0, 0, 0f, 0, 1f, 0)
            viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(view, 120f, 60f)
            viewMethod(
                "setGlassEffectInnerStrokeLight",
                INT, FLOAT, FLOAT, FLOAT, FLOAT, INT, FLOAT
            )?.invoke(view, Color.WHITE, 0.56f, 0f, -1f, -1f, 4, 0.35f)
            viewMethod("setMaterialRegion", RectF::class.java, FLOAT)?.invoke(view, rect, radius)
            viewMethod("setMaterialCornerRadius", FLOAT)?.invoke(view, radius)
            viewMethod("enableMaterialG2Style", BOOLEAN)?.invoke(view, true)
            GlassCalls.tune(view)
        } catch (_: Throwable) {}
    }

    private fun clearGlass(view: View) {
        styled.remove(view)
        lastSig.remove(view)
        try {
            viewMethod("setMaterial", INT, INT)?.invoke(view, -2, 0)
            viewMethod("setGlassEffectCustomized", FLOAT, FLOAT)?.invoke(view, 0f, 0f)
            viewMethod("setGlassEffectDispersion", FLOAT)?.invoke(view, 0f)
            viewMethod("setGlassEffectLensRefraction", FLOAT)?.invoke(view, -1f)
        } catch (_: Throwable) {}
    }
}
