package com.custom.originislandbeautifier;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.hardware.HardwareBuffer;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Display;
import android.view.SurfaceControl;
import android.view.View;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.ObjIntConsumer;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Real-time Liquid Glass engine for SystemUI / Origin Island.
 * AGSL refraction shader & live backdrop capture architecture adapted from
 * Mahmud0808/GlassLayer (GPL-3.0) and Kyant0/AndroidLiquidGlass (Apache-2.0).
 */
public final class LiquidGlassEngine {

    private static final String LOG_TAG = "[OIB_LG] ";
    private static final float REFRACTION_RATIO = 0.22f;
    private static final float MAX_EDGE_PX = 42f;
    private static final float DISPERSION = 0.08f;
    private static final float SATURATION = 1.18f;
    private static final float RIM_WIDTH = 2.6f;
    private static final float CAPTURE_SCALE = 0.5f;
    private static final int CAPTURE_MARGIN_PX = 180;
    private static final long CAPTURE_INTERVAL_MS = 28L;
    private static final long CAPTURE_TIMEOUT_MS = 1000L;

    private static final String SHADER_SOURCE =
            "uniform shader image;\n"
          + "uniform float2 origin;\n"
          + "uniform float2 size;\n"
          + "uniform float4 radii;\n"
          + "uniform float refraction;\n"
          + "uniform float edge;\n"
          + "uniform float dispersion;\n"
          + "uniform float rim;\n"
          + "uniform float rimWidth;\n"
          + "uniform float reflection;\n"
          + "uniform float shadow;\n"
          + "uniform float saturation;\n"
          + "uniform float4 dim;\n"
          + "uniform float2 lightDir;\n"
          + "float corner(float2 a, float r) {\n"
          + "    float2 q = r - a;\n"
          + "    float k = max(min(edge * 0.5, r), 1.0);\n"
          + "    float h = clamp(0.5 + 0.5 * (q.y - q.x) / k, 0.0, 1.0);\n"
          + "    float inside = mix(q.x, q.y, h) + k * h * (1.0 - h);\n"
          + "    return length(max(q, 0.0)) + min(inside, 0.0) - r;\n"
          + "}\n"
          + "float roundedBox(float2 p, float2 boxSize, float4 corners) {\n"
          + "    float2 far = boxSize - p;\n"
          + "    float d = corner(p, corners.x);\n"
          + "    d = max(d, corner(float2(far.x, p.y), corners.y));\n"
          + "    d = max(d, corner(far, corners.z));\n"
          + "    return max(d, corner(float2(p.x, far.y), corners.w));\n"
          + "}\n"
          + "half4 main(float2 coord) {\n"
          + "    float2 e = float2(1.0, 0.0);\n"
          + "    float d = roundedBox(coord - origin, size, radii);\n"
          + "    float2 normal = float2(\n"
          + "        roundedBox((coord + e.xy) - origin, size, radii) - roundedBox((coord - e.xy) - origin, size, radii),\n"
          + "        roundedBox((coord + e.yx) - origin, size, radii) - roundedBox((coord - e.yx) - origin, size, radii)\n"
          + "    );\n"
          + "    normal = normal / max(length(normal), 0.0001);\n"
          + "    float band = clamp(1.0 + d / max(edge, 1.0), 0.0, 1.0);\n"
          + "    float bend = band * band * band;\n"
          + "    float2 rel = coord - origin;\n"
          + "    float minDim = max(1.0, min(size.x, size.y));\n"
          + "    float halfH = 0.5 * minDim;\n"
          + "    float2 spineP = clamp(rel, float2(halfH), size - float2(halfH));\n"
          + "    float2 domeVec = (rel - spineP) / max(halfH, 1.0);\n"
          + "    float domeR2 = clamp(dot(domeVec, domeVec), 0.0, 1.0);\n"
          + "    float domeCurve = 1.0 - sqrt(max(0.0, 1.0 - domeR2 * 0.85));\n"
          + "    float2 offset = -normal * refraction * bend - domeVec * refraction * (0.16 + 0.14 * domeCurve);\n"
          + "    float rimBand = smoothstep(-rimWidth, 0.0, d);\n"
          + "    float innerGroove = smoothstep(-rimWidth * 4.2, -rimWidth * 1.15, d) * (1.0 - rimBand);\n"
          + "    float light = clamp(dot(normal, lightDir), 0.0, 1.0);\n"
          + "    float backLight = clamp(dot(normal, -lightDir), 0.0, 1.0);\n"
          + "    float domeLight = clamp(dot(domeVec, lightDir) * 0.5 + 0.5, 0.0, 1.0);\n"
          + "    float domeSheen = pow(domeLight, 2.8) * (1.0 - domeR2 * 0.45) * 0.13;\n"
          + "    float topGloss = smoothstep(0.55, -0.55, domeVec.y) * (1.0 - band * 0.4) * 0.075;\n"
          + "    float shade = clamp(dot(normal, normalize(float2(0.4, 0.92))), 0.0, 1.0);\n"
          + "    half4 color;\n"
          + "    color.r = image.eval(coord + offset * (1.0 + dispersion)).r;\n"
          + "    color.g = image.eval(coord + offset).g;\n"
          + "    color.b = image.eval(coord + offset * (1.0 - dispersion)).b;\n"
          + "    color.a = image.eval(coord + offset).a;\n"
          + "    half luma = dot(color.rgb, half3(0.2126, 0.7152, 0.0722));\n"
          + "    color.rgb = clamp(mix(half3(luma), color.rgb, half(saturation)), 0.0, 1.0);\n"
          + "    color.rgb = clamp((color.rgb - half3(0.5)) * half(1.06) + half3(0.5), 0.0, 1.0);\n"
          + "    color.rgb = mix(color.rgb, half3(dim.rgb), half(dim.a));\n"
          + "    half lit = half(clamp(rim * rimBand * (0.28 + 0.62 * light + 0.36 * backLight) + reflection * (bend * 0.24 * light + bend * 0.11 * backLight + domeSheen + topGloss), 0.0, 1.0));\n"
          + "    half dark = half(clamp(shadow * (bend * 0.12 * shade + innerGroove * 0.11 + max(0.0, domeVec.y) * 0.055), 0.0, 1.0));\n"
          + "    color.rgb += half3(lit);\n"
          + "    color.rgb -= half3(dark * color.a);\n"
          + "    color.a = clamp(max(color.a, lit + dark), 0.0, 1.0);\n"
          + "    color.rgb = clamp(color.rgb, 0.0, color.a);\n"
          + "    if (color.a < 0.02) return half4(0.0);\n"
          + "    return color;\n"
          + "}\n";

    private static final class Frame {
        final Bitmap bitmap;
        final Rect screenRect;
        final float scale;

        Frame(Bitmap bitmap, Rect screenRect, float scale) {
            this.bitmap = bitmap;
            this.screenRect = screenRect;
            this.scale = scale;
        }
    }

    private boolean bridgeInitDone = false;
    private Object windowManagerService;
    private Method captureDisplayMethod;
    private Class<?> captureArgsBuilderClass;
    private Constructor<?> listenerCtor;
    private boolean loggedCaptureOk = false;
    private boolean loggedCaptureErr = false;

    private HandlerThread captureThread;
    private Handler captureHandler;
    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private volatile long inFlightSinceMs = 0L;
    private volatile long lastCaptureReqMs = 0L;
    private volatile Frame latestFrame = null;
    private final int[] viewScreenLoc = new int[2];

    private RuntimeShader shader;
    private RuntimeShader subShader;
    private boolean shaderTried = false;
    private RenderNode renderNode;
    private RenderNode subRenderNode;
    private Paint bitmapPaint;
    private Matrix shaderMatrix;
    private Bitmap boundBitmap;

    private volatile float lightX = -0.507f;
    private volatile float lightY = -0.862f;
    private boolean sensorRegistered = false;

    private void ensureBridge() {
        if (bridgeInitDone) return;
        bridgeInitDone = true;
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Method getWms = wmg.getDeclaredMethod("getWindowManagerService");
            getWms.setAccessible(true);
            windowManagerService = getWms.invoke(null);
            if (windowManagerService != null) {
                for (Method m : windowManagerService.getClass().getMethods()) {
                    if ("captureDisplay".equals(m.getName()) && m.getParameterTypes().length == 3) {
                        captureDisplayMethod = m;
                        break;
                    }
                }
            }
            String[] prefixes = new String[]{
                    "android.window.ScreenCaptureInternal",
                    "android.window.ScreenCapture"
            };
            for (String p : prefixes) {
                if (captureArgsBuilderClass == null) {
                    try {
                        captureArgsBuilderClass = Class.forName(p + "$CaptureArgs$Builder");
                    } catch (Throwable ignored) {}
                }
                if (listenerCtor == null) {
                    try {
                        Class<?> lc = Class.forName(p + "$ScreenCaptureListener");
                        for (Constructor<?> c : lc.getDeclaredConstructors()) {
                            Class<?>[] pts = c.getParameterTypes();
                            if (pts.length == 1 && pts[0] == ObjIntConsumer.class) {
                                c.setAccessible(true);
                                listenerCtor = c;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (captureDisplayMethod == null || captureArgsBuilderClass == null || listenerCtor == null) {
                XposedBridge.log(LOG_TAG + "ScreenCapture unavailable: wms=" + (windowManagerService != null)
                        + " m=" + (captureDisplayMethod != null)
                        + " b=" + (captureArgsBuilderClass != null)
                        + " l=" + (listenerCtor != null));
            }
        } catch (Throwable t) {
            XposedBridge.log(LOG_TAG + "ensureBridge err: " + t);
        }
    }

    private void ensureSensor(Context ctx) {
        if (sensorRegistered || ctx == null) return;
        sensorRegistered = true;
        try {
            SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return;
            Sensor grav = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (grav == null) grav = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (grav == null) return;
            sm.registerListener(new SensorEventListener() {
                @Override
                public void onSensorChanged(SensorEvent ev) {
                    if (ev == null || ev.values == null || ev.values.length < 2) return;
                    float tx = Math.max(-1f, Math.min(1f, -ev.values[0] / 7.5f));
                    float ty = Math.max(-1f, Math.min(1f, -0.78f + (ev.values[1] - 5.5f) / 12f));
                    float len = (float) Math.hypot(tx, ty);
                    if (len > 0.05f) {
                        lightX = lightX * 0.85f + (tx / len) * 0.15f;
                        lightY = lightY * 0.85f + (ty / len) * 0.15f;
                    }
                }

                @Override
                public void onAccuracyChanged(Sensor sensor, int accuracy) {}
            }, grav, SensorManager.SENSOR_DELAY_UI);
        } catch (Throwable ignored) {}
    }

    private void requestCaptureIfNeeded(final View container, final RectF pillRect) {
        ensureBridge();
        if (windowManagerService == null || captureDisplayMethod == null
                || captureArgsBuilderClass == null || listenerCtor == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (inFlight.get()) {
            if (now - inFlightSinceMs > CAPTURE_TIMEOUT_MS) {
                inFlight.set(false);
            } else {
                return;
            }
        }
        if (now - lastCaptureReqMs < CAPTURE_INTERVAL_MS) return;

        container.getLocationOnScreen(viewScreenLoc);
        android.util.DisplayMetrics dm = container.getResources().getDisplayMetrics();
        int maxW = Math.max(1, dm.widthPixels);
        int maxH = Math.max(1, dm.heightPixels);
        final int left = Math.max(0, Math.min(maxW - 2, Math.round(viewScreenLoc[0] + pillRect.left) - CAPTURE_MARGIN_PX));
        final int top = Math.max(0, Math.min(maxH - 2, Math.round(viewScreenLoc[1] + pillRect.top) - CAPTURE_MARGIN_PX));
        final int right = Math.max(left + 2, Math.min(maxW, Math.round(viewScreenLoc[0] + pillRect.right) + CAPTURE_MARGIN_PX));
        final int bottom = Math.max(top + 2, Math.min(maxH, Math.round(viewScreenLoc[1] + pillRect.bottom) + CAPTURE_MARGIN_PX));
        if (right <= left || bottom <= top) return;

        final Rect crop = new Rect(left, top, right, bottom);
        Display d = container.getDisplay();
        final int displayId = (d != null) ? d.getDisplayId() : 0;

        SurfaceControl excludeSc = null;
        try {
            Object vri = XposedHelpers.callMethod(container, "getViewRootImpl");
            if (vri != null) {
                Object scObj = XposedHelpers.callMethod(vri, "getSurfaceControl");
                if (scObj instanceof SurfaceControl && ((SurfaceControl) scObj).isValid()) {
                    excludeSc = (SurfaceControl) scObj;
                }
            }
        } catch (Throwable ignored) {}
        final SurfaceControl finalExclude = excludeSc;

        if (captureThread == null) {
            captureThread = new HandlerThread("OIBLiquidGlass");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());
        }

        lastCaptureReqMs = now;
        inFlightSinceMs = now;
        inFlight.set(true);

        captureHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Constructor<?> bCtor = captureArgsBuilderClass.getDeclaredConstructor();
                    bCtor.setAccessible(true);
                    Object builder = bCtor.newInstance();
                    XposedHelpers.callMethod(builder, "setSourceCrop", crop);
                    XposedHelpers.callMethod(builder, "setFrameScale", CAPTURE_SCALE);
                    if (finalExclude != null && finalExclude.isValid()) {
                        try {
                            XposedHelpers.callMethod(builder, "setExcludeLayers",
                                    (Object) new SurfaceControl[]{finalExclude});
                        } catch (Throwable ignored) {}
                    }
                    Object args = XposedHelpers.callMethod(builder, "build");

                    ObjIntConsumer<Object> consumer = new ObjIntConsumer<Object>() {
                        @Override
                        public void accept(Object bufferObj, int status) {
                            inFlight.set(false);
                            if (bufferObj == null) return;
                            try {
                                Object bmpObj = XposedHelpers.callMethod(bufferObj, "asBitmap");
                                try {
                                    Object hb = XposedHelpers.callMethod(bufferObj, "getHardwareBuffer");
                                    if (hb instanceof HardwareBuffer) {
                                        ((HardwareBuffer) hb).close();
                                    }
                                } catch (Throwable ignored) {}
                                if (bmpObj instanceof Bitmap && !((Bitmap) bmpObj).isRecycled()) {
                                    latestFrame = new Frame((Bitmap) bmpObj, crop, CAPTURE_SCALE);
                                    if (!loggedCaptureOk) {
                                        loggedCaptureOk = true;
                                        XposedBridge.log(LOG_TAG + "captureDisplay OK "
                                                + ((Bitmap) bmpObj).getWidth() + "x" + ((Bitmap) bmpObj).getHeight());
                                    }
                                    container.postInvalidate();
                                }
                            } catch (Throwable t) {
                                if (!loggedCaptureErr) {
                                    loggedCaptureErr = true;
                                    XposedBridge.log(LOG_TAG + "buffer->bitmap err: " + t);
                                }
                            }
                        }
                    };
                    Object listener = listenerCtor.newInstance(consumer);
                    captureDisplayMethod.invoke(windowManagerService, displayId, args, listener);
                } catch (Throwable t) {
                    inFlight.set(false);
                    if (!loggedCaptureErr) {
                        loggedCaptureErr = true;
                        XposedBridge.log(LOG_TAG + "captureDisplay err: " + t);
                    }
                }
            }
        });
    }

    public boolean draw(
            Canvas canvas,
            View container,
            Path boundsPath,
            RectF rect,
            float cornerRadius,
            float density,
            boolean isCollapsed,
            int tintColor,
            float blurDp,
            float refractionMul,
            float edgeMul,
            float dispersionMul,
            float rimMul,
            float saturationVal
    ) {
        return draw(canvas, container, boundsPath, rect, cornerRadius, density, isCollapsed, tintColor,
                blurDp, refractionMul, edgeMul, dispersionMul, rimMul, saturationVal, true);
    }

    public boolean draw(
            Canvas canvas,
            View container,
            Path boundsPath,
            RectF rect,
            float cornerRadius,
            float density,
            boolean isCollapsed,
            int tintColor,
            float blurDp,
            float refractionMul,
            float edgeMul,
            float dispersionMul,
            float rimMul,
            float saturationVal,
            boolean triggerCapture
    ) {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated()) return false;
        if (rect.width() < 10f || rect.height() < 10f) return false;

        ensureSensor(container.getContext());
        if (triggerCapture && container.isShown()) {
            requestCaptureIfNeeded(container, rect);
        }

        Frame frame = latestFrame;
        if (frame == null || frame.bitmap == null || frame.bitmap.isRecycled()) {
            return false;
        }

        if (!shaderTried) {
            shaderTried = true;
            try {
                shader = new RuntimeShader(SHADER_SOURCE);
                subShader = new RuntimeShader(SHADER_SOURCE);
                renderNode = new RenderNode("OIBLiquidGlassNode");
                subRenderNode = new RenderNode("OIBLiquidGlassSubNode");
                bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
                shaderMatrix = new Matrix();
            } catch (Throwable t) {
                XposedBridge.log(LOG_TAG + "RuntimeShader init err: " + t);
                shader = null;
            }
        }
        RuntimeShader activeShader = triggerCapture ? shader : subShader;
        RenderNode activeNode = triggerCapture ? renderNode : subRenderNode;
        if (activeShader == null || activeNode == null) return false;

        float width = rect.width();
        float height = rect.height();
        float safeBlurDp = Math.max(0f, Math.min(35f, blurDp));
        float blurRadius = safeBlurDp * density * (isCollapsed ? 0.85f : 1.15f);
        float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
        int pad = (int) Math.ceil(blurRadius + Math.min(width, height) * 0.25f * Math.max(1f, safeEdgeMul));
        int nodeW = (int) Math.ceil(width + pad * 2);
        int nodeH = (int) Math.ceil(height + pad * 2);
        if (nodeW <= 0 || nodeH <= 0) return false;

        container.getLocationOnScreen(viewScreenLoc);
        float screenLeft = viewScreenLoc[0] + rect.left;
        float screenTop = viewScreenLoc[1] + rect.top;

        if (boundBitmap != frame.bitmap) {
            boundBitmap = frame.bitmap;
            bitmapPaint.setShader(new BitmapShader(frame.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }

        float sx = frame.bitmap.getWidth() / (float) Math.max(1, frame.screenRect.width());
        float sy = frame.bitmap.getHeight() / (float) Math.max(1, frame.screenRect.height());
        if (sx <= 0.01f) sx = frame.scale;
        if (sy <= 0.01f) sy = frame.scale;

        shaderMatrix.reset();
        shaderMatrix.setScale(1f / sx, 1f / sy);
        shaderMatrix.postTranslate(frame.screenRect.left, frame.screenRect.top);
        shaderMatrix.postTranslate(-screenLeft, -screenTop);
        shaderMatrix.postTranslate(pad, pad);
        bitmapPaint.getShader().setLocalMatrix(shaderMatrix);

        activeNode.setPosition(0, 0, nodeW, nodeH);
        Canvas rec = activeNode.beginRecording(nodeW, nodeH);
        rec.drawRect(0f, 0f, nodeW, nodeH, bitmapPaint);
        activeNode.endRecording();

        float maxEdge = (isCollapsed ? MAX_EDGE_PX : (66f * (density / 3f))) * safeEdgeMul;
        float baseEdge = Math.min(Math.min(width, height) * REFRACTION_RATIO * safeEdgeMul, maxEdge);
        float clampedR = Math.min(cornerRadius, Math.min(width, height) * 0.5f);
        float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
        float safeDisp = DISPERSION * Math.max(0f, Math.min(2.8f, dispersionMul));
        float safeRim = Math.max(0f, Math.min(2.2f, rimMul));
        float safeSat = Math.max(0.5f, Math.min(2.0f, saturationVal));

        activeShader.setFloatUniform("origin", (float) pad, (float) pad);
        activeShader.setFloatUniform("size", width, height);
        activeShader.setFloatUniform("radii", clampedR, clampedR, clampedR, clampedR);
        activeShader.setFloatUniform("refraction", baseEdge * safeRefMul);
        activeShader.setFloatUniform("edge", Math.max(1f, baseEdge));
        activeShader.setFloatUniform("dispersion", safeDisp);
        activeShader.setFloatUniform("rim", safeRim);
        activeShader.setFloatUniform("rimWidth", Math.max(1.2f, RIM_WIDTH * density * (isCollapsed ? 0.55f : 0.72f)));
        activeShader.setFloatUniform("reflection", safeRim * 0.92f);
        activeShader.setFloatUniform("shadow", Math.min(1.25f, 0.75f * safeRim));
        activeShader.setFloatUniform("saturation", safeSat);
        activeShader.setFloatUniform("lightDir", lightX, lightY);
        activeShader.setFloatUniform(
                "dim",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f
        );

        RenderEffect glassFx = RenderEffect.createRuntimeShaderEffect(activeShader, "image");
        RenderEffect chained = (blurRadius > 0.5f)
                ? RenderEffect.createChainEffect(
                        glassFx,
                        RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP))
                : glassFx;
        activeNode.setRenderEffect(chained);
        activeNode.setAlpha(1f);

        canvas.save();
        canvas.clipPath(boundsPath);
        canvas.translate(rect.left - pad, rect.top - pad);
        canvas.drawRenderNode(activeNode);
        canvas.restore();
        return true;
    }
}
