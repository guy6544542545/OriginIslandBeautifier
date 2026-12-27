package zrx.zeroxware.applaunch

import android.graphics.ColorSpace
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.view.SurfaceControl
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import zrx.zeroxware.core.HookDiagnostics

/** Captures of a window's layer through SurfaceFlinger (the launcher may read the frame buffer). */
internal object WindowShots {
    private val api by lazy {
        runCatching {
            val owner = listOf("android.window.ScreenCaptureInternal", "android.window.ScreenCapture")
                .firstNotNullOf { runCatching { Class.forName(it) }.getOrNull() }
            val args = Class.forName("${owner.name}\$LayerCaptureArgs")
            val builder = Class.forName("${owner.name}\$LayerCaptureArgs\$Builder")
            Api(
                builder.getConstructor(SurfaceControl::class.java),
                builder.getMethod("setChildrenOnly", Boolean::class.javaPrimitiveType),
                builder.getMethod("setSourceCrop", Rect::class.java),
                builder.getMethod("setFrameScale", Float::class.javaPrimitiveType),
                builder.methods.first { it.name == "build" && args.isAssignableFrom(it.returnType) },
                owner.getMethod("captureLayers", args)
            )
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "UNSUPPORTED_SIGNATURE", "layer capture: $it") }.getOrNull()
    }

    private class Api(
        val builder: Constructor<*>,
        val childrenOnly: Method,
        val crop: Method,
        val scale: Method,
        val build: Method,
        val capture: Method
    )

    /** A window picture: a hardware buffer and its colour space. */
    class Shot(val buffer: HardwareBuffer, val space: ColorSpace?, val owned: Boolean = true) {
        fun closeIfOwned() {
            if (owned) runCatching { buffer.close() }
        }
    }

    /** The children of [leash] (the window under the animation's leash). */
    fun capture(leash: SurfaceControl, bounds: Rect, scale: Float): Shot? {
        val api = api ?: return null
        if (!leash.isValid) return null
        val builder = api.builder.newInstance(leash)
        api.childrenOnly.invoke(builder, true)
        api.crop.invoke(builder, Rect(0, 0, bounds.width(), bounds.height()))
        api.scale.invoke(builder, scale)
        val shot = api.capture.invoke(null, api.build.invoke(builder)) ?: return null
        val buffer = shot.javaClass.getMethod("getHardwareBuffer").invoke(shot) as? HardwareBuffer ?: return null
        val space = shot.javaClass.getMethod("getColorSpace").invoke(shot) as? ColorSpace
        return Shot(buffer, space)
    }
}
