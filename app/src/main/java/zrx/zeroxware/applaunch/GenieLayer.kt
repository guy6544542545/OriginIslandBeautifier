package zrx.zeroxware.applaunch

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.hardware.HardwareBuffer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.AttachedSurfaceControl
import android.view.Surface
import android.view.SurfaceControl
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import zrx.zeroxware.core.HookDiagnostics

/**
 * The layer the app open and close genie is drawn on: a child of the launcher's window, above
 * everything the launcher draws, drawn with OpenGL ES on the genie thread. It has its own EGL
 * context so that it never waits for the launcher's RenderThread, which is busiest exactly when an
 * app starts (the home screen's own launch animation). All calls but [queue] come from that thread.
 *
 * The genie works on rows. Row s (0 top, 1 bottom) is n away from the window's far end (0) toward
 * its end at the icon (1): n = s for icons in the lower part of the screen, 1 - s for icons high
 * up ([GenieFrame.flip] blends the two). The row goes from the icon's span to the screen's with
 * k = q^e(n), q being how far the window has grown (0 icon, 1 screen) and e going from
 * [GenieFrame.lead] (below 1: the far end runs ahead) to [GenieFrame.lag] (above 1: the near end stays at
 * the icon). Its width and its middle both go with k, so each edge stays between the icon's and
 * the screen's and the near end leans toward an icon at a side. Near the icon the deformation
 * fades out (q below 0.12), so the genie leaves the icon and lands on it as the icon's rect. A
 * close straightens the rows between the two ends ([GenieFrame.tilt]) and foreshortens the content
 * toward the narrow one ([GenieFrame.perspective]): a card tilting into the icon, not a funnel. Every
 * pixel finds its row from its height and its place in the row from the row's edges, so the
 * mapping needs no mesh.
 * The idea and the numbers follow HyperSpring's classic genie (Apache 2.0), which also showed the
 * way to draw it: own EGL context, window pictures through a SurfaceTexture.
 */
internal class GenieLayer {
    /** The run drawn on this layer (the genie's bookkeeping, genie thread). */
    var owner: Any? = null

    /** A window picture: a SurfaceTexture that hardware buffers are queued into. */
    private class Picture(val texture: Int) {
        val input = SurfaceTexture(texture)
        val surface = Surface(input)
        val matrix = FloatArray(16)
        var filled = false
        /** The colour space of the buffer shown: the texture holds its values as they are. */
        var space: ColorSpace = SRGB

        fun release() {
            runCatching { surface.release() }
            runCatching { input.release() }
        }
    }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var control: SurfaceControl? = null
    private var output: Surface? = null
    private var program = 0
    private var iconTexture = 0
    private val pictures = arrayOfNulls<Picture>(2)
    /** The picture shown, and the one it fades in over. */
    private var current = 0
    private var hasPrevious = false
    private var hasIcon = false
    private var iconSpace: ColorSpace = SRGB
    /**
     * The layer's colour space: Display P3 on a wide-gamut display, as the launcher's own window
     * draws (its buffers are Display P3 on the X300, the display runs in DISPLAY_P3). vivo's icon
     * pictures are Display P3 bitmaps; drawn as they are on an sRGB layer they came in paler than
     * the icon they land on (the phone's green is outside sRGB, so turning them into sRGB is not
     * enough). Each texture is turned from its own colour space into this one in the shader.
     */
    private var out: ColorSpace = SRGB
    private var wideSupported: Boolean? = null
    private val bgOut = FloatArray(4)
    private val tx = SurfaceControl.Transaction()
    private var width = 0
    private var height = 0
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val uniforms = HashMap<String, Int>()

    val valid get() = control?.isValid == true && window != EGL14.EGL_NO_SURFACE
    val hasContent get() = pictures[current]?.filled == true

    /** The EGL context, the program and the textures, made once (the genie thread, any time). */
    fun warm(): Boolean {
        if (context != EGL14.EGL_NO_CONTEXT) return true
        return runCatching {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "eglChooseConfig" }
            config = configs[0]
            val gles2 = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, gles2, 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
            // A tiny pbuffer to make the program and the textures before there is a layer.
            val pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
            program = link(GenieShaders.VERTEX, GenieShaders.FRAGMENT)
            val names = IntArray(3)
            GLES20.glGenTextures(3, names, 0)
            texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0])
            texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[1])
            texture(GLES20.GL_TEXTURE_2D, names[2])
            pictures[0] = Picture(names[0])
            pictures[1] = Picture(names[1])
            iconTexture = names[2]
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, pbuffer)
            true
        }.getOrElse {
            HookDiagnostics.event(AppLaunchMotion.FEATURE, "CALLBACK_ERROR", "OpenGL: $it", it)
            destroy()
            false
        }
    }

    /**
     * Hangs the layer under [parent] for search or [root] for home, hidden, sized [w] x [h]; in Display P3
     * when [wide] (the display's gamut) and EGL can tag the buffers so.
     */
    @SuppressLint("WrongConstant") // TRANSLUCENT: the system picks a format with alpha
    fun attach(root: AttachedSurfaceControl, w: Int, h: Int, wide: Boolean, parent: SurfaceControl?): Boolean {
        if (!warm()) return false
        val p3 = wide && wideSupported()
        if (!valid || w != width || h != height || p3 != (out == DISPLAY_P3)) {
            releaseLayer()
            val sc = SurfaceControl.Builder()
                .setName("ZrxGenie")
                .setBufferSize(w, h)
                .setFormat(PixelFormat.TRANSLUCENT)
                .setOpaque(false)
                .setHidden(true)
                .build()
            val surface = Surface(sc)
            // Passthrough: the shader's values go to the buffer as they are (no sRGB encoding by
            // the GPU, blending as before), the buffer is only tagged Display P3.
            val passthrough = intArrayOf(EGL_GL_COLORSPACE_KHR, EGL_GL_COLORSPACE_DISPLAY_P3_PASSTHROUGH_EXT, EGL14.EGL_NONE)
            var egl =
                if (p3) EGL14.eglCreateWindowSurface(display, config, surface, passthrough, 0) else EGL14.EGL_NO_SURFACE
            out = if (egl != EGL14.EGL_NO_SURFACE) DISPLAY_P3 else SRGB
            if (p3 && egl == EGL14.EGL_NO_SURFACE) {
                HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "Display P3 genie layer: EGL error ${EGL14.eglGetError()}")
                wideSupported = false
            }
            if (egl == EGL14.EGL_NO_SURFACE) egl = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (egl == EGL14.EGL_NO_SURFACE) {
                surface.release()
                runCatching {
                    tx.reparent(sc, null).apply()
                    sc.release()
                }
                return false
            }
            control = sc
            output = surface
            window = egl
            width = w
            height = h
            current()
            // Never wait for the display: the frame clock is the genie thread's Choreographer.
            EGL14.eglSwapInterval(display, 0)
        }
        // The launcher's window may have a new surface since the last animation.
        val sc = control ?: return false
        val reparent = if (parent != null) tx.reparent(sc, parent) else root.buildReparentTransaction(sc) ?: return false
        reparent.setLayer(sc, Int.MAX_VALUE).apply()
        return true
    }

    /** Whether EGL can tag a window surface's buffers Display P3 with the values left as they are. */
    private fun wideSupported(): Boolean = wideSupported ?: runCatching {
        EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty().split(' ').contains("EGL_EXT_gl_colorspace_display_p3_passthrough")
    }.getOrDefault(false).also { wideSupported = it }

    /** Puts the layer under a genie attached after it (a close still flying under the next open). */
    fun lower() {
        control?.let { sc -> if (sc.isValid) tx.setLayer(sc, Int.MAX_VALUE - 1).apply() }
    }

    /** Puts the layer back on top. */
    fun raise() {
        control?.let { sc -> if (sc.isValid) tx.setLayer(sc, Int.MAX_VALUE).apply() }
    }

    /** Queues [buffer] into the picture the next [setContent] shows (any thread). */
    private fun queue(picture: Picture, buffer: HardwareBuffer, space: ColorSpace?): Boolean = runCatching {
        attachAndQueue!!.invoke(picture.surface, buffer, space ?: ColorSpace.get(ColorSpace.Named.SRGB))
        true
    }.getOrElse {
        HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "window picture: $it")
        false
    }

    /**
     * Shows [buffer] as the window's content. With [fadeIn] the old content stays as the one it
     * fades in over ([GenieFrame.fade]).
     */
    fun setContent(buffer: HardwareBuffer?, space: ColorSpace?, fadeIn: Boolean): Boolean {
        if (buffer == null || !valid) return false
        val next = 1 - current
        val picture = pictures[next] ?: return false
        if (!queue(picture, buffer, space)) return false
        return runCatching {
            current()
            picture.input.updateTexImage()
            picture.input.getTransformMatrix(picture.matrix)
            picture.filled = true
            picture.space = space ?: SRGB
            hasPrevious = fadeIn && pictures[current]?.filled == true
            current = next
            true
        }.getOrElse {
            HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "window texture: $it")
            false
        }
    }

    fun setIcon(bitmap: Bitmap?) {
        hasIcon = false
        if (bitmap == null || bitmap.isRecycled || !valid) return
        runCatching {
            current()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, iconTexture)
            // The bitmap's values as they are, in its own colour space (vivo's: Display P3).
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            iconSpace = bitmap.colorSpace ?: SRGB
            hasIcon = true
        }.onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "NOT_APPLIED", "icon texture: $it") }
    }

    /** Draws [f] and sends it to SurfaceFlinger. */
    fun draw(f: GenieFrame): Boolean = runCatching {
        current()
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(program)
        val shown = pictures[current]!!
        val under = pictures[1 - current]!!
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, shown.texture)
        GLES20.glUniform1i(at("content"), 0)
        GLES20.glUniformMatrix4fv(at("contentM"), 1, false, shown.matrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, under.texture)
        GLES20.glUniform1i(at("previous"), 1)
        GLES20.glUniformMatrix4fv(at("previousM"), 1, false, under.matrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, iconTexture)
        GLES20.glUniform1i(at("icon"), 2)
        GLES20.glUniform2f(at("buf"), width.toFloat(), height.toFloat())
        GLES20.glUniform2f(at("span"), f.rect.top, f.rect.bottom)
        GLES20.glUniform4f(at("iconRect"), f.icon.left, f.icon.top, f.icon.right, f.icon.bottom)
        GLES20.glUniform4f(at("iconBox"), f.iconBox.left, f.iconBox.top, f.iconBox.right, f.iconBox.bottom)
        GLES20.glUniform1f(at("iconFit"), f.iconFit)
        GLES20.glUniform1f(at("centerX"), f.centerX)
        GLES20.glUniform1f(at("fullHalf"), f.fullHalf)
        GLES20.glUniform1f(at("q"), f.q)
        GLES20.glUniform1f(at("lead"), f.lead)
        GLES20.glUniform1f(at("lag"), f.lag)
        GLES20.glUniform1f(at("bend"), f.bend)
        GLES20.glUniform1f(at("flip"), f.flip)
        GLES20.glUniform1f(at("tilt"), f.tilt)
        GLES20.glUniform1f(at("perspective"), f.perspective)
        GLES20.glUniform1f(at("radius"), f.radius)
        GLES20.glUniform1f(at("heightScale"), f.heightScale)
        GLES20.glUniform1f(at("fade"), if (hasPrevious) f.fade else 1f)
        GLES20.glUniform1f(at("iconMix"), if (hasIcon) f.iconMix else 0f)
        GLES20.glUniform1f(at("hasContent"), if (hasContent) 1f else 0f)
        GLES20.glUniform2f(at("shift"), f.shiftX, f.shiftY)
        GLES20.glUniform1f(at("splash"), f.splash)
        convert("contentOn", "contentCv", shown.space)
        convert("previousOn", "previousCv", under.space)
        convert("iconOn", "iconCv", iconSpace)
        // The splash's background is an sRGB colour (premultiplied).
        f.bg.copyInto(bgOut)
        val bgAlpha = bgOut[3]
        if (out != SRGB && bgAlpha > 0f) {
            for (i in 0..2) bgOut[i] /= bgAlpha
            bgConnector().transform(bgOut)
            for (i in 0..2) bgOut[i] *= bgAlpha
        }
        GLES20.glUniform4f(at("bg"), bgOut[0], bgOut[1], bgOut[2], bgOut[3])
        GLES20.glUniform4f(at("splashBox"), f.splashBox.left, f.splashBox.top, f.splashBox.right, f.splashBox.bottom)
        GLES20.glUniform1f(at("splashIcon"), if (hasIcon) 1f else 0f)
        // Only the genie's bounding box is drawn: the rows' edges sampled on the CPU, plus a margin.
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (i in 0..16) {
            val (l, r) = edges(f, i / 16f)
            left = min(left, l)
            right = max(right, r)
        }
        val x0 = max(0f, left - 4f + f.shiftX)
        val x1 = min(width.toFloat(), right + 4f + f.shiftX)
        val y0 = max(0f, f.rect.top - 2f + f.shiftY)
        val y1 = min(height.toFloat(), f.rect.bottom + 2f + f.shiftY)
        if (x1 > x0 && y1 > y0) {
            quad.position(0)
            quad.put(x0).put(y0).put(x1).put(y0).put(x0).put(y1).put(x1).put(y1)
            quad.position(0)
            val pos = GLES20.glGetAttribLocation(program, "pos")
            GLES20.glEnableVertexAttribArray(pos)
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
        check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers ${EGL14.eglGetError()}" }
        true
    }.getOrElse {
        HookDiagnostics.event(AppLaunchMotion.FEATURE, "CALLBACK_ERROR", "genie frame: $it", it)
        false
    }

    /** The same edges the shader finds, for the bounding box. */
    private fun edges(f: GenieFrame, s: Float): Pair<Float, Float> {
        val n = s + (1f - 2f * s) * f.flip
        val qq = max(f.q, 0.0001f)
        fun row(n: Float) = qq + (qq.pow(f.lead + (f.lag - f.lead) * n) - qq) * f.bend
        val bent = row(n)
        val k = bent + (row(0f) + (row(1f) - row(0f)) * n - bent) * f.tilt
        val iconCx = (f.icon.left + f.icon.right) / 2f
        val c = iconCx + (f.centerX - iconCx) * k
        val iconHalf = (f.icon.right - f.icon.left) / 2f
        val h = iconHalf + (f.fullHalf - iconHalf) * k
        return (c - h) to (c + h)
    }

    fun show(alpha: Float = 1f) {
        val sc = control ?: return
        if (sc.isValid) tx.setAlpha(sc, alpha).setVisibility(sc, true).apply()
    }

    /** Hides the layer and leaves it clear, so that the next show starts from nothing. */
    fun hide() {
        control?.let { sc -> if (sc.isValid) tx.setVisibility(sc, false).apply() }
        pictures.forEach { it?.filled = false }
        hasPrevious = false
        hasIcon = false
        if (!valid) return
        runCatching {
            current()
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            EGL14.eglSwapBuffers(display, window)
        }
    }

    /**
     * Gives the layer's buffers and the window pictures back while no genie needs them; the EGL
     * context and the program stay, and the next [attach] makes the layer again.
     */
    fun trim() {
        releaseLayer()
        for (i in pictures.indices) {
            val old = pictures[i] ?: continue
            old.release()
            pictures[i] = runCatching { Picture(old.texture) }.getOrNull()
        }
        hasPrevious = false
        hasIcon = false
    }

    private fun current() {
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "eglMakeCurrent ${EGL14.eglGetError()}" }
    }

    private fun at(name: String) = uniforms.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    private val conversions = HashMap<Pair<ColorSpace, ColorSpace>, FloatArray>()
    private var connector: ColorSpace.Connector? = null

    private fun bgConnector(): ColorSpace.Connector =
        connector?.takeIf { it.destination == out } ?: ColorSpace.connect(SRGB, out).also { connector = it }

    /**
     * Tells the shader how to bring a texture in [from] into the layer's colour space: a linear RGB
     * matrix between the two sRGB curves, or the values as they are (the same space, or one this
     * does not handle, such as a linear or extended capture: shown as before).
     */
    private fun convert(on: String, matrix: String, from: ColorSpace) {
        val m = if (from == out) null
        else conversions.getOrPut(from to out) { linearMatrix(from, out) ?: NO_MATRIX }.takeIf { it !== NO_MATRIX }
        GLES20.glUniform1f(at(on), if (m != null) 1f else 0f)
        GLES20.glUniformMatrix3fv(at(matrix), 1, false, m ?: IDENTITY, 0)
    }

    private fun texture(target: Int, name: Int) {
        GLES20.glBindTexture(target, name)
        val shrink = if (target == GLES20.GL_TEXTURE_2D) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, shrink)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun link(vertex: String, fragment: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: ${GLES20.glGetShaderInfoLog(shader)}" }
            return shader
        }
        val id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(id, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "program: ${GLES20.glGetProgramInfoLog(id)}" }
        return id
    }

    private fun releaseLayer() {
        if (window != EGL14.EGL_NO_SURFACE) {
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, window)
            }
        }
        window = EGL14.EGL_NO_SURFACE
        runCatching { output?.release() }
        output = null
        control?.let { sc -> runCatching { if (sc.isValid) {
            tx.reparent(sc, null).apply()
            sc.release()
        } } }
        control = null
        width = 0
        height = 0
    }

    private fun destroy() {
        releaseLayer()
        pictures.forEach { it?.release() }
        pictures[0] = null
        pictures[1] = null
        runCatching { if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context) }
        context = EGL14.EGL_NO_CONTEXT
        uniforms.clear()
    }

    private companion object {
        val SRGB: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        val DISPLAY_P3: ColorSpace = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        /** EGL_KHR_gl_colorspace's attribute and EGL_EXT_gl_colorspace_display_p3_passthrough's value. */
        const val EGL_GL_COLORSPACE_KHR = 0x309D
        const val EGL_GL_COLORSPACE_DISPLAY_P3_PASSTHROUGH_EXT = 0x3490
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val NO_MATRIX = FloatArray(0)

        /**
         * Linear [from] RGB to linear [to] RGB (column-major), for two spaces on the sRGB curve with
         * one white point (sRGB and Display P3: D65), else null. Through XYZ: to⁻¹ · from.
         */
        fun linearMatrix(from: ColorSpace, to: ColorSpace): FloatArray? {
            val src = from as? ColorSpace.Rgb ?: return null
            val dst = to as? ColorSpace.Rgb ?: return null
            val curve = (SRGB as ColorSpace.Rgb).transferParameters
            if (src.transferParameters != curve || dst.transferParameters != curve) return null
            if (!src.whitePoint.contentEquals(dst.whitePoint)) return null
            val a = dst.inverseTransform
            val b = src.transform
            return FloatArray(9) { i ->
                val col = i / 3
                val row = i % 3
                (0..2).fold(0f) { sum, k -> sum + a[k * 3 + row] * b[col * 3 + k] }
            }
        }

        /** Surface.attachAndQueueBufferWithColorSpace: a hardware buffer straight into a queue, no copy. */
        val attachAndQueue: Method? by lazy {
            runCatching { Surface::class.java.getMethod("attachAndQueueBufferWithColorSpace", HardwareBuffer::class.java, ColorSpace::class.java) }
                .onFailure { HookDiagnostics.event(AppLaunchMotion.FEATURE, "UNSUPPORTED_SIGNATURE", "Surface.attachAndQueueBufferWithColorSpace: $it") }
                .getOrNull()
        }
    }
}
