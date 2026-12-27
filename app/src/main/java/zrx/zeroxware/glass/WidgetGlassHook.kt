package zrx.zeroxware.glass

import android.appwidget.AppWidgetHostView
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.icons.IconOptions
import zrx.zeroxware.launcher.LauncherNames

/**
 * Glass on the home screen widgets that still carry vivo's accent colours: the battery widget's
 * charge ring (com.vivo.devicepower), the calendar's date underline (com.vivo.widget.calendar) and
 * the second hand of the live clock on the enlarged Clock icon. Coloured parts turn grey, like the
 * glyphs on glass icons; text keeps its colours.
 *
 * Widgets are recoloured after their RemoteViews apply (an update, not every frame). The ring and
 * the month grid are custom views that paint their own colours, so they get a grey layer instead
 * of a tint. The clock hands are bitmaps vivo wraps in its own drawables (q3.a$b fields e, f, g),
 * whose draw resets the paint's filter unless their "keep filter" flag is set.
 */
object WidgetGlassHook {
    private val PACKAGES = setOf("com.vivo.devicepower", "com.vivo.widget.calendar")
    private const val SATURATED = 0.32f
    private const val KEEP_FILTER_DRAWABLE = "com.bbk.launcher2.launcherCommon.util.z"

    /** Colour to a light translucent grey; black stays dark, so hands keep reading on a white dial. */
    private val grey = ColorMatrixColorFilter(ColorMatrix().apply {
        setSaturation(0f)
        postConcat(ColorMatrix(floatArrayOf(
            1.2f, 0f, 0f, 0f, 0f,
            0f, 1.2f, 0f, 0f, 0f,
            0f, 0f, 1.2f, 0f, 0f,
            0f, 0f, 0f, 0.85f, 0f
        )))
    })
    private val handGrey = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    private val greyLayer = Paint().apply { colorFilter = grey }
    private val sample by lazy { Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888) }
    private const val SAMPLE = 20

    fun install(loader: ClassLoader) {
        HookBridge.hookAllMethods(AppWidgetHostView::class.java, "updateAppWidget", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (param.args.firstOrNull() !is RemoteViews?) return
                val host = param.thisObject as? AppWidgetHostView ?: return
                val pkg = host.appWidgetInfo?.provider?.packageName ?: return
                if (pkg !in PACKAGES || !enabled(host)) return
                host.post { recolour(host) }
            }
        })
        installClockHands(loader)
    }

    private fun enabled(view: View) = IconOptions.isOn(view.context, Keys.GLASS_WIDGETS)

    private fun recolour(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            when (child) {
                is TextView -> Unit
                is ProgressBar -> {
                    child.progressTintList = ColorStateList.valueOf(Color.argb(170, 235, 235, 235))
                    child.indeterminateTintList = child.progressTintList
                }
                is ImageView -> child.drawable?.let { if (saturated(it)) child.colorFilter = grey }
                is ViewGroup -> recolour(child)
                // Custom views (the battery ring, the month grid) draw their own colours.
                else -> if (child.layerType == View.LAYER_TYPE_NONE) child.setLayerType(View.LAYER_TYPE_HARDWARE, greyLayer)
            }
            child.background?.let { background ->
                if (background is ColorDrawable) {
                    if (saturation(background.color) > SATURATED) {
                        child.setBackgroundColor(Color.argb(Color.alpha(background.color) * 6 / 10, 255, 255, 255))
                    }
                } else if (child !is ViewGroup && saturated(background)) {
                    background.mutate().colorFilter = grey
                }
            }
        }
        if (!logged) {
            logged = true
            HookDiagnostics.applied("WidgetGlassHook", "widget recoloured")
        }
    }

    @Volatile private var logged = false

    /** Mean saturation of the opaque pixels of [drawable], drawn small. */
    private fun saturated(drawable: Drawable): Boolean = runCatching {
        if (drawable.intrinsicWidth == 0 || drawable.intrinsicHeight == 0) return false
        synchronized(sample) {
            sample.eraseColor(0)
            val bounds = drawable.copyBounds()
            drawable.setBounds(0, 0, SAMPLE, SAMPLE)
            drawable.draw(Canvas(sample))
            drawable.bounds = bounds
            var total = 0f
            var count = 0
            for (y in 0 until SAMPLE) for (x in 0 until SAMPLE) {
                val c = sample.getPixel(x, y)
                if (Color.alpha(c) < 90) continue
                total += saturation(c)
                count++
            }
            count > 3 && total / count > SATURATED
        }
    }.getOrDefault(false)

    private fun saturation(color: Int): Float {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        return if (hsv[2] < 0.15f) 0f else hsv[1]
    }

    /**
     * q3.a keeps one struct per icon shape (J: morph state -> q3.a$b) whose q0 drawables e, f, g
     * are the hour, minute and second hands. They get the grey filter before vivo draws a tick, with
     * the keep-filter flag of their base drawable set so their draw does not drop it.
     */
    private fun installClockHands(loader: ClassLoader) {
        val clockName = LauncherNames.pick(loader, "q3.a", "r3.a", "q3.a")
        val clock = HookDiagnostics.findClass(clockName, false, loader)
        val struct = HookDiagnostics.findClass("$clockName\$b", false, loader)
        val keep = runCatching {
            HookDiagnostics.findClass(KEEP_FILTER_DRAWABLE, false, loader).getDeclaredField("b").apply { isAccessible = true }
        }.getOrNull()?.takeIf { it.type == Boolean::class.javaPrimitiveType }
        val states = clock.getDeclaredField("J").apply { isAccessible = true }
        val hands: List<Field> = listOf("e", "f", "g").mapNotNull { name ->
            runCatching { struct.getDeclaredField(name).apply { isAccessible = true } }.getOrNull()
        }.filter { Drawable::class.java.isAssignableFrom(it.type) }
        if (hands.isEmpty() || keep == null) {
            HookDiagnostics.event("WidgetGlassHook", "UNSUPPORTED_SIGNATURE", "clock hands or keep-filter flag not found")
            return
        }
        clock.declaredMethods.filter { it.name == "a" && it.parameterCount == 14 && it.parameterTypes[3] == Canvas::class.java }.forEach { method ->
            HookBridge.hookMethod(method, object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    val context = HookDiagnostics.currentApplication() ?: return
                    val on = IconOptions.isOn(context, Keys.GLASS_WIDGETS)
                    val map = states.get(param.thisObject) as? Map<*, *> ?: return
                    map.values.forEach { entry ->
                        if (entry == null) return@forEach
                        hands.forEach { field ->
                            val hand = field.get(entry) as? Drawable ?: return@forEach
                            if (on) {
                                if (hand.colorFilter !== handGrey) {
                                    hand.colorFilter = handGrey
                                    if (keep.declaringClass.isInstance(hand)) keep.setBoolean(hand, true)
                                }
                            } else if (hand.colorFilter === handGrey) {
                                hand.colorFilter = null
                                if (keep.declaringClass.isInstance(hand)) keep.setBoolean(hand, false)
                            }
                        }
                    }
                }
            })
        }
    }
}
