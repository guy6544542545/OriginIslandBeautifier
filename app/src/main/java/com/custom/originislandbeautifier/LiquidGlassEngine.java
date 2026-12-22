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
import android.graphics.drawable.Drawable;
import android.hardware.HardwareBuffer;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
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
    private static final float CAPTURE_SCALE = 0.80f;
    private static final long CAPTURE_INTERVAL_MS = 7L;
    private static final long CAPTURE_TIMEOUT_MS = 400L;

    // Exact iOS 26 optical lens shader adapted from Kyant0/AndroidLiquidGlass (Apache-2.0)
    // + OriginOS 7 atmospheric touch aura wave (caustic wavefront, rim light-catch, refraction ripple).
    private static final String SHADER_SOURCE =
            "uniform shader image;\n"
          + "uniform float2 origin;\n"
          + "uniform float2 size;\n"
          + "uniform float radius;\n"
          + "uniform float refractionHeight;\n"
          + "uniform float refractionAmount;\n"
          + "uniform float chromaticAberration;\n"
          + "uniform float rim;\n"
          + "uniform float rimWidth;\n"
          + "uniform float saturation;\n"
          + "uniform float4 dim;\n"
          + "uniform float2 lightDir;\n"
          + "uniform float2 touchPos;\n"
          + "uniform float auraProgress;\n"
          + "uniform float auraAlpha;\n"
          + "uniform float auraHold;\n"
          + "uniform float4 auraCol1;\n"
          + "uniform float4 auraCol2;\n"
          + "uniform float causticsAmt;\n"
          + "uniform float grainAmt;\n"
          + "uniform float timeSec;\n"
          + "float sdRoundedRect(float2 p, float2 halfSize, float r) {\n"
          + "    float2 q = abs(p) - (halfSize - float2(r));\n"
          + "    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
          + "}\n"
          + "float2 gradSdRoundedRect(float2 p, float2 halfSize, float r) {\n"
          + "    float2 q = abs(p) - (halfSize - float2(r));\n"
          + "    if (q.x >= 0.0 || q.y >= 0.0) {\n"
          + "        float2 mq = max(q, 0.0);\n"
          + "        return sign(p) * (mq / max(length(mq), 0.0001));\n"
          + "    } else {\n"
          + "        float gx = step(q.y, q.x);\n"
          + "        return sign(p) * float2(gx, 1.0 - gx);\n"
          + "    }\n"
          + "}\n"
          + "float circleMap(float x) {\n"
          + "    float c = clamp(x, 0.0, 0.9995);\n"
          + "    return 1.0 - sqrt(1.0 - c * c);\n"
          + "}\n"
          + "half4 main(float2 coord) {\n"
          + "    float2 halfSize = max(size * 0.5, float2(1.0));\n"
          + "    float2 centered = (coord - origin) - halfSize;\n"
          + "    float r = min(radius, min(halfSize.x, halfSize.y));\n"
          + "    float sd = sdRoundedRect(centered, halfSize, r);\n"
          + "    float gradRadius = min(r * 1.5, min(halfSize.x, halfSize.y));\n"
          + "    float2 rawGrad = gradSdRoundedRect(centered, halfSize, gradRadius);\n"
          + "    float wave = 0.0;\n"
          + "    float holdSpot = 0.0;\n"
          + "    float rimFocus = 0.0;\n"
          + "    half3 auraTint = half3(1.0);\n"
          + "    if (auraAlpha > 0.004 || auraHold > 0.004) {\n"
          + "        float2 relT = (coord - origin) - touchPos;\n"
          + "        float tDist = length(relT);\n"
          + "        float maxR = max(length(size) * 0.92, 42.0);\n"
          + "        float minD = max(min(size.x, size.y), 24.0);\n"
          + "        float waveR = mix(minD * 0.14, maxR * 1.08, auraProgress);\n"
          + "        float bandW = max(28.0, maxR * 0.26);\n"
          + "        float ringU = (tDist - waveR) / bandW;\n"
          + "        wave = exp(-ringU * ringU * 2.0) * auraAlpha;\n"
          + "        float holdR = max(minD * 1.15, maxR * 0.38);\n"
          + "        float hU = tDist / holdR;\n"
          + "        holdSpot = exp(-hU * hU * 1.35) * auraHold;\n"
          + "        float rimR = max(minD * 1.55, maxR * 0.56);\n"
          + "        float rU = tDist / rimR;\n"
          + "        rimFocus = exp(-rU * rU * 1.25) * auraHold;\n"
          + "        float2 uv = (coord - origin) / max(size, float2(1.0));\n"
          + "        float cMix = clamp(uv.x * 0.65 + uv.y * 0.35 + 0.15 * sin(auraProgress * 6.28318), 0.0, 1.0);\n"
          + "        half3 baseAura = mix(half3(auraCol1.rgb), half3(auraCol2.rgb), half(cMix));\n"
          + "        auraTint = mix(baseAura, half3(1.0, 0.99, 1.0), half(0.38));\n"
          + "    }\n"
          + "    half4 color;\n"
          + "    if (-sd >= refractionHeight || refractionHeight < 0.5 || abs(refractionAmount) < 0.5) {\n"
          + "        color = image.eval(coord);\n"
          + "    } else {\n"
          + "        float sdc = min(sd, 0.0);\n"
          + "        float d = circleMap(1.0 - (-sdc) / refractionHeight) * (-refractionAmount) * (1.0 + wave * 0.08 + holdSpot * 0.06);\n"
          + "        float2 centerDir = centered / max(length(centered), 0.0001);\n"
          + "        float2 grad = normalize(rawGrad + centerDir);\n"
          + "        float2 refracted = coord + d * grad;\n"
          + "        if (chromaticAberration <= 0.01) {\n"
          + "            color = image.eval(refracted);\n"
          + "        } else {\n"
          + "            float dispInt = chromaticAberration * ((centered.x * centered.y) / max(halfSize.x * halfSize.y, 1.0));\n"
          + "            float2 disp = d * grad * dispInt;\n"
          + "            color = half4(0.0);\n"
          + "            half4 cR = image.eval(refracted + disp);\n"
          + "            color.r += cR.r / 3.5; color.a += cR.a / 7.0;\n"
          + "            half4 cO = image.eval(refracted + disp * 0.6667);\n"
          + "            color.r += cO.r / 3.5; color.g += cO.g / 7.0; color.a += cO.a / 7.0;\n"
          + "            half4 cY = image.eval(refracted + disp * 0.3333);\n"
          + "            color.r += cY.r / 3.5; color.g += cY.g / 3.5; color.a += cY.a / 7.0;\n"
          + "            half4 cG = image.eval(refracted);\n"
          + "            color.g += cG.g / 3.5; color.a += cG.a / 7.0;\n"
          + "            half4 cC = image.eval(refracted - disp * 0.3333);\n"
          + "            color.g += cC.g / 3.5; color.b += cC.b / 3.0; color.a += cC.a / 7.0;\n"
          + "            half4 cB = image.eval(refracted - disp * 0.6667);\n"
          + "            color.b += cB.b / 3.0; color.a += cB.a / 7.0;\n"
          + "            half4 cP = image.eval(refracted - disp);\n"
          + "            color.r += cP.r / 7.0; color.b += cP.b / 3.0; color.a += cP.a / 7.0;\n"
          + "        }\n"
          + "    }\n"
          + "    half luma = dot(color.rgb, half3(0.2126, 0.7152, 0.0722));\n"
          + "    color.rgb = clamp(mix(half3(luma), color.rgb, half(saturation)), 0.0, 1.0);\n"
          + "    color.rgb = mix(color.rgb, half3(dim.rgb), half(dim.a));\n"
          + "    float rimBand = smoothstep(-rimWidth, 0.0, sd);\n"
          + "    float innerLip = smoothstep(-rimWidth * 2.8, -rimWidth * 0.5, sd) * (1.0 - rimBand);\n"
          + "    float bevelBand = smoothstep(-max(rimWidth * 5.5, refractionHeight * 0.78), 0.0, sd);\n"
          + "    float dotL = dot(rawGrad, lightDir);\n"
          + "    float spec = pow(abs(dotL), 2.75);\n"
          + "    half3 glassTint = clamp(color.rgb * half(1.32) + half3(0.20), 0.0, 1.0);\n"
          + "    half3 specCol = mix(glassTint, half3(1.0), half(0.56));\n"
          + "    float rimAmt = rim * rimBand * (0.055 + 0.50 * spec);\n"
          + "    float shadowLip = innerLip * clamp(-dotL, 0.0, 1.0) * 0.085 * rim;\n"
          + "    float caustVal = 0.0;\n"
          + "    if (causticsAmt > 0.01) {\n"
          + "        float2 cuv = ((coord - origin) / max(size, float2(1.0))) * float2(6.5, 4.2);\n"
          + "        float c1 = sin(cuv.x + timeSec * 1.15 + sin(cuv.y * 1.3 - timeSec * 0.7));\n"
          + "        float c2 = cos(cuv.x * 0.85 - cuv.y * 1.15 - timeSec * 0.92);\n"
          + "        float rib = pow(max(0.0, 0.5 + 0.5 * (c1 * c2)), 2.6);\n"
          + "        caustVal = rib * causticsAmt * (0.06 + 0.22 * bevelBand);\n"
          + "    }\n"
          + "    float bodyAmt = clamp(wave * 0.13 + holdSpot * 0.15, 0.0, 0.20);\n"
          + "    float bevelAmt = bevelBand * clamp(wave * 0.20 + rimFocus * 0.22, 0.0, 0.28);\n"
          + "    float rimAura = rimBand * clamp(wave * 0.62 + rimFocus * 0.72, 0.0, 0.85);\n"
          + "    half3 sheen = auraTint * half(bodyAmt + bevelAmt + caustVal);\n"
          + "    color.rgb = 1.0 - (1.0 - color.rgb) * (1.0 - sheen);\n"
          + "    half3 edgeAura = mix(auraTint, half3(1.0), half(0.55)) * half(rimAura);\n"
          + "    color.rgb = clamp(color.rgb * half(1.0 - shadowLip) + specCol * half(rimAmt) + edgeAura, 0.0, 1.0);\n"
          + "    if (grainAmt > 0.001) {\n"
          + "        float g = fract(sin(dot(coord, float2(12.9898, 78.233))) * 43758.5453) - 0.5;\n"
          + "        color.rgb = clamp(color.rgb + half3(g * grainAmt), 0.0, 1.0);\n"
          + "    }\n"
          + "    color.a = clamp(max(color.a, half(rimAmt + rimAura * 0.65 + bodyAmt)), 0.0, 1.0);\n"
          + "    return color;\n"
          + "}\n";

    // Zero-lag 120 FPS iOS 26 / OriginOS 7 optical glass overlay (drawn over Vivo native SurfaceFlinger material blur).
    // Measured dual-lobe specular rim (QWEA0/Liquid-Glass-Android): zero uniform outline on sides, razor hairline on opposite 45-deg lobes,
    // soft inward glow on front-facing lobe only, delicate corner prism dispersion, plus OS7 touch aura, caustics & micro-grain.
    private static final String NATIVE_GLASS_SHADER =
            "uniform float2 origin;\n"
          + "uniform float2 size;\n"
          + "uniform float radius;\n"
          + "uniform float bevelWidth;\n"
          + "uniform float bevelStrength;\n"
          + "uniform float chromaticAberration;\n"
          + "uniform float rim;\n"
          + "uniform float rimWidth;\n"
          + "uniform float4 dim;\n"
          + "uniform float2 lightDir;\n"
          + "uniform float2 touchPos;\n"
          + "uniform float auraProgress;\n"
          + "uniform float auraAlpha;\n"
          + "uniform float auraHold;\n"
          + "uniform float4 auraCol1;\n"
          + "uniform float4 auraCol2;\n"
          + "uniform float causticsAmt;\n"
          + "uniform float grainAmt;\n"
          + "uniform float timeSec;\n"
          + "uniform float drawBody;\n"
          + "float sdRoundedRect(float2 p, float2 halfSize, float r) {\n"
          + "    float2 q = abs(p) - (halfSize - float2(r));\n"
          + "    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
          + "}\n"
          + "float2 gradSdRoundedRect(float2 p, float2 halfSize, float r) {\n"
          + "    float2 q = abs(p) - (halfSize - float2(r));\n"
          + "    if (q.x >= 0.0 || q.y >= 0.0) {\n"
          + "        float2 mq = max(q, 0.0);\n"
          + "        return sign(p) * (mq / max(length(mq), 0.0001));\n"
          + "    } else {\n"
          + "        float gx = step(q.y, q.x);\n"
          + "        return sign(p) * float2(gx, 1.0 - gx);\n"
          + "    }\n"
          + "}\n"
          + "half4 main(float2 coord) {\n"
          + "    float2 halfSize = max(size * 0.5, float2(1.0));\n"
          + "    float2 local = coord - origin;\n"
          + "    float2 centered = local - halfSize;\n"
          + "    float2 uv = clamp(local / max(size, float2(1.0)), 0.0, 1.0);\n"
          + "    float r = min(radius, min(halfSize.x, halfSize.y));\n"
          + "    float sd = sdRoundedRect(centered, halfSize, r);\n"
          + "    float cov = clamp(0.5 - sd / 1.4, 0.0, 1.0);\n"
          + "    if (cov <= 0.004) return half4(0.0);\n"
          + "    float gradRadius = min(r * 1.15, min(halfSize.x, halfSize.y));\n"
          + "    float2 n = gradSdRoundedRect(centered, halfSize, gradRadius);\n"
          + "    float bw = max(bevelWidth, 4.0);\n"
          + "    float bevel = pow(1.0 - clamp(-sd / bw, 0.0, 1.0), 2.5);\n"
          + "    float rimBand = smoothstep(-rimWidth * 1.4, 0.0, sd) * cov;\n"
          + "    float darkMode = step(dim.r, 0.5);\n"
          + "    half3 outRgb = half3(0.0);\n"
          + "    half outA = half(0.0);\n"
          + "    if (drawBody > 0.5) {\n"
          + "        half3 bodyCol = mix(half3(0.96, 0.98, 1.0), half3(0.04, 0.05, 0.08), half(darkMode));\n"
          + "        float bodyA = clamp(dim.a * mix(0.55, 1.0, darkMode), 0.0, 0.65);\n"
          + "        outRgb = bodyCol * half(bodyA);\n"
          + "        outA = half(bodyA);\n"
          + "    }\n"
          + "    // OriginOS 7 crystal edge: razor-thin refined contour + subtle diagonal specular gleam (zero milky wash)\n"
          + "    float facing = dot(n, -lightDir);\n"
          + "    float lobeF = pow(max(facing, 0.0), 3.0);\n"
          + "    float lobeB = pow(max(-facing, 0.0), 3.0);\n"
          + "    float bandW = clamp(bw * 0.26, 2.5, 10.0);\n"
          + "    float glowIn = clamp((-sd - 0.8) / 1.6, 0.0, 1.0);\n"
          + "    float glow = glowIn * pow(clamp(1.0 - (-sd - 1.8) / bandW, 0.0, 1.0), 1.8) * cov;\n"
          + "    float hairW = max(1.1, rimWidth * 0.78);\n"
          + "    float hair = clamp(1.0 - abs(sd + 0.85) / hairW, 0.0, 1.0) * cov;\n"
          + "    float spec = clamp((hair * (0.08 + 0.32 * (lobeF + lobeB)) + glow * 0.055 * lobeF) * rim, 0.0, 0.52);\n"
          + "    outRgb += half3(0.96, 0.98, 1.0) * half(spec);\n"
          + "    outA = clamp(outA + half(spec), 0.0, 1.0);\n"
          + "    // Micro-subtle prismatic corner shimmer along specular lobes\n"
          + "    if (chromaticAberration > 0.02) {\n"
          + "        float lobeMask = max(lobeF, lobeB);\n"
          + "        float prism = (glow * 0.45 + hair * 0.40) * lobeMask * chromaticAberration * 0.11;\n"
          + "        half3 prismCol = mix(half3(0.42, 0.84, 1.0), half3(1.0, 0.64, 0.92), half(clamp(uv.x, 0.0, 1.0)));\n"
          + "        outRgb += prismCol * half(prism);\n"
          + "        outA = clamp(outA + half(prism * 0.55), 0.0, 1.0);\n"
          + "    }\n"
          + "    // Optional Liquid Caustics along bevel\n"
          + "    if (causticsAmt > 0.01) {\n"
          + "        float2 cuv = uv * float2(6.5, 4.2);\n"
          + "        float c1 = sin(cuv.x + timeSec * 1.15 + sin(cuv.y * 1.3 - timeSec * 0.7));\n"
          + "        float c2 = cos(cuv.x * 0.85 - cuv.y * 1.15 - timeSec * 0.92);\n"
          + "        float rib = pow(max(0.0, 0.5 + 0.5 * (c1 * c2)), 2.6);\n"
          + "        float cv = rib * causticsAmt * (0.035 + 0.15 * bevel) * cov;\n"
          + "        half3 cCol = mix(half3(auraCol1.rgb), half3(auraCol2.rgb), half(uv.x));\n"
          + "        outRgb += mix(cCol, half3(1.0), half(0.35)) * half(cv);\n"
          + "        outA = clamp(outA + half(cv * 0.6), 0.0, 1.0);\n"
          + "    }\n"
          + "    // OriginOS 7 Touch Aura Wave + Hold Glow\n"
          + "    if (auraAlpha > 0.004 || auraHold > 0.004) {\n"
          + "        float2 relT = local - touchPos;\n"
          + "        float tDist = length(relT);\n"
          + "        float maxR = max(length(size) * 0.92, 42.0);\n"
          + "        float minD = max(min(size.x, size.y), 24.0);\n"
          + "        float waveR = mix(minD * 0.14, maxR * 1.08, auraProgress);\n"
          + "        float bandW2 = max(28.0, maxR * 0.26);\n"
          + "        float ringU = (tDist - waveR) / bandW2;\n"
          + "        float wave = exp(-ringU * ringU * 2.0) * auraAlpha;\n"
          + "        float holdR = max(minD * 1.15, maxR * 0.38);\n"
          + "        float hU = tDist / holdR;\n"
          + "        float holdSpot = exp(-hU * hU * 1.35) * auraHold;\n"
          + "        float rimR = max(minD * 1.55, maxR * 0.56);\n"
          + "        float rU = tDist / rimR;\n"
          + "        float rimFocus = exp(-rU * rU * 1.25) * auraHold;\n"
          + "        float cMix = clamp(uv.x * 0.65 + uv.y * 0.35 + 0.15 * sin(auraProgress * 6.28318), 0.0, 1.0);\n"
          + "        half3 auraTint = mix(mix(half3(auraCol1.rgb), half3(auraCol2.rgb), half(cMix)), half3(1.0), half(0.38));\n"
          + "        float bodyAmt = clamp(wave * 0.11 + holdSpot * 0.13, 0.0, 0.18) * cov;\n"
          + "        float bevelAmt = bevel * clamp(wave * 0.18 + rimFocus * 0.20, 0.0, 0.26) * cov;\n"
          + "        float rimAura = rimBand * clamp(wave * 0.58 + rimFocus * 0.68, 0.0, 0.80);\n"
          + "        outRgb += auraTint * half(bodyAmt + bevelAmt) + mix(auraTint, half3(1.0), half(0.55)) * half(rimAura);\n"
          + "        outA = clamp(outA + half(bodyAmt * 0.55 + bevelAmt * 0.65 + rimAura), 0.0, 1.0);\n"
          + "    }\n"
          + "    if (grainAmt > 0.001) {\n"
          + "        float g = fract(sin(dot(coord, float2(12.9898, 78.233))) * 43758.5453) - 0.5;\n"
          + "        outRgb += half3(g * grainAmt * cov);\n"
          + "    }\n"
          + "    outRgb = clamp(outRgb, 0.0, outA);\n"
          + "    return half4(outRgb, outA);\n"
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
    private RenderEffect cachedBlurEffect;
    private RuntimeShader nativeGlassShader;
    private RuntimeShader subNativeGlassShader;
    private Paint nativeGlassPaint;
    private Paint subNativeGlassPaint;
    private boolean nativeShaderTried = false;
    private Object lastBlurVri = null;
    private Drawable mainNativeBlur = null;
    private Drawable subNativeBlur = null;
    private boolean loggedNativeBlurOk = false;

    // OriginOS 7 / Android 17 hardware SurfaceFlinger Liquid Glass reflection cache (zero captureDisplay!)
    private boolean vivoGlassResolved = false;
    private Method mViewEnableG2;
    private Method mViewSetGlassCustom;
    private Method mViewSetLensRefract;
    private Method mViewSetDispersion;
    private Method mViewSetDispSat;
    private Method mViewSetStrokeRot;
    private Method mViewClearGlass;

    private boolean blurGlassResolved = false;
    private Method mBlurEnableG2;
    private Method mBlurSetStyle;
    private Method mBlurSetGlass;
    private Method mBlurSetLensRefract;
    private Method mBlurSetDispersion;
    private Method mBlurSetDispSat;
    private Method mBlurSetStrokeRot;
    private Method mBlurSetFps;

    private View lastGlassView = null;
    private int lastViewGlassSig = Integer.MIN_VALUE;
    private float lastViewGlassRot = Float.NaN;
    private boolean loggedVivoGlassOk = false;
    private int lastMainGlassSig = Integer.MIN_VALUE;
    private int lastSubGlassSig = Integer.MIN_VALUE;

    private void ensureVivoViewGlassMethods() {
        if (vivoGlassResolved) return;
        vivoGlassResolved = true;
        try {
            Class<?> vc = View.class;
            try { mViewEnableG2 = vc.getDeclaredMethod("enableMaterialG2Style", boolean.class); mViewEnableG2.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewSetGlassCustom = vc.getDeclaredMethod("setGlassEffectCustomized", float.class, float.class); mViewSetGlassCustom.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewSetLensRefract = vc.getDeclaredMethod("setGlassEffectLensRefraction", float.class); mViewSetLensRefract.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewSetDispersion = vc.getDeclaredMethod("setGlassEffectDispersion", float.class); mViewSetDispersion.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewSetDispSat = vc.getDeclaredMethod("setGlassEffectDispersionSaturation", float.class); mViewSetDispSat.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewSetStrokeRot = vc.getDeclaredMethod("setGlassEffectInnerStrokeLightRotation", float.class); mViewSetStrokeRot.setAccessible(true); } catch (Throwable ignored) {}
            try { mViewClearGlass = vc.getDeclaredMethod("clearLiquidGlassEffect"); mViewClearGlass.setAccessible(true); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private void ensureBlurDrawableGlassMethods(Drawable d) {
        if (blurGlassResolved || d == null) return;
        blurGlassResolved = true;
        try {
            Class<?> dc = d.getClass();
            try { mBlurEnableG2 = dc.getDeclaredMethod("enableWindowBlurG2Style", int.class); mBlurEnableG2.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetStyle = dc.getDeclaredMethod("setStyle", int.class); mBlurSetStyle.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetGlass = dc.getDeclaredMethod("setGlassEffect", float.class, float.class); mBlurSetGlass.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetLensRefract = dc.getDeclaredMethod("setGlassEffectLensRefraction", float.class); mBlurSetLensRefract.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetDispersion = dc.getDeclaredMethod("setGlassEffectDispersion", float.class); mBlurSetDispersion.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetDispSat = dc.getDeclaredMethod("setGlassEffectDispersionSaturation", float.class); mBlurSetDispSat.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetStrokeRot = dc.getDeclaredMethod("setGlassEffectInnerStrokeLightRotation", float.class); mBlurSetStrokeRot.setAccessible(true); } catch (Throwable ignored) {}
            try { mBlurSetFps = dc.getDeclaredMethod("setWindowBlurFps", float.class); mBlurSetFps.setAccessible(true); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    public boolean applyVivoViewGlass(
            View container,
            RectF rect,
            float density,
            boolean isCollapsed,
            float refractionMul,
            float edgeMul,
            float dispersionMul,
            boolean lens3d
    ) {
        if (container == null || rect == null || rect.width() < 10f || rect.height() < 10f) return false;
        ensureVivoViewGlassMethods();
        if (mViewSetGlassCustom == null) return false;

        float minDim = Math.min(rect.width(), rect.height());
        float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
        float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
        float safeDisp = Math.max(0f, Math.min(2.5f, dispersionMul));

        // Grounded in libhwui.so GlassFilter:
        // refractionRange = min(uRefractionRange, minSize * 0.5)
        // refractionIntensity = -min(uRefractionIntensity, 0.3 * minSize * 0.5)
        // rangeY = min(uLensRefractionScale, refractionRange)
        float rangePx = Math.min(minDim * 0.48f, (isCollapsed ? 18f : 32f) * density * safeEdgeMul);
        float intensityPx = Math.min(minDim * 0.28f, (isCollapsed ? 14f : 26f) * density * safeRefMul);
        float lensScalePx = (lens3d && safeRefMul > 0.05f) ? (rangePx * 0.85f) : -1f;
        float dispVal = (safeDisp > 0.02f) ? (safeDisp * 0.9f) : 0f;
        float lightRot = (float) Math.atan2(lightY, lightX);

        int sig = (Math.round(rangePx) * 31) ^ (Math.round(intensityPx) * 131) ^ (Math.round(dispVal * 20f) * 17) ^ (lens3d ? 0x55AA : 0);
        boolean viewChanged = (container != lastGlassView);
        if (viewChanged || sig != lastViewGlassSig) {
            lastGlassView = container;
            lastViewGlassSig = sig;
            try {
                if (mViewEnableG2 != null) mViewEnableG2.invoke(container, Boolean.TRUE);
                mViewSetGlassCustom.invoke(container, rangePx, intensityPx);
                if (mViewSetLensRefract != null) mViewSetLensRefract.invoke(container, lensScalePx);
                if (mViewSetDispersion != null) mViewSetDispersion.invoke(container, dispVal);
                if (mViewSetDispSat != null) mViewSetDispSat.invoke(container, 1.35f);
                if (!loggedVivoGlassOk) {
                    loggedVivoGlassOk = true;
                    android.util.Log.i("OIB_LG", "OriginOS 7 HW View GlassEffect active: range=" + rangePx
                            + " int=" + intensityPx + " lens=" + lensScalePx + " disp=" + dispVal);
                }
            } catch (Throwable t) {
                android.util.Log.w("OIB_LG", "applyVivoViewGlass err: " + t);
                return false;
            }
        }
        if (mViewSetStrokeRot != null && (Float.isNaN(lastViewGlassRot) || Math.abs(lightRot - lastViewGlassRot) > 0.03f)) {
            lastViewGlassRot = lightRot;
            try { mViewSetStrokeRot.invoke(container, lightRot); } catch (Throwable ignored) {}
        }
        return true;
    }

    public void clearVivoViewGlass(View container) {
        if (container == null && lastGlassView == null) return;
        View target = (container != null) ? container : (lastOriginMatView != null ? lastOriginMatView : lastGlassView);
        lastGlassView = null;
        lastOriginMatView = null;
        lastViewGlassSig = Integer.MIN_VALUE;
        lastOriginMatSig = Integer.MIN_VALUE;
        lastViewGlassRot = Float.NaN;
        lastOriginStrokeRot = Float.NaN;
        if (target != null) OriginGlassHelper.callSafe(target, "setMaterial", -2, 0);
        ensureVivoViewGlassMethods();
        try {
            if (mViewSetGlassCustom != null) mViewSetGlassCustom.invoke(target, 0f, 0f);
            if (mViewSetLensRefract != null) mViewSetLensRefract.invoke(target, -1f);
            if (mViewSetDispersion != null) mViewSetDispersion.invoke(target, 0f);
            if (mViewClearGlass != null) mViewClearGlass.invoke(target);
        } catch (Throwable ignored) {}
    }

    private int lastOriginMatSig = Integer.MIN_VALUE;
    private float lastOriginStrokeRot = Float.NaN;
    private View lastOriginMatView = null;

    private boolean applyOriginMaterialGlass(
            View container, RectF rect, float cornerRadius, float density, boolean isCollapsed,
            float blurDp, float refractionMul, float edgeMul, float dispersionMul, float rimMul, boolean lens3d) {
        if (container == null || rect == null) return false;
        float minDim = Math.min(rect.width(), rect.height());
        if (minDim < 12f) return false;

        float clampedR = Math.min(cornerRadius, minDim * 0.5f);
        float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
        float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
        float safeDisp = Math.max(0f, Math.min(2.5f, dispersionMul));
        float safeRim = Math.max(0f, Math.min(2.0f, rimMul));

        boolean clearMode = blurDp <= 6f;
        float normBlur = clearMode ? 0.02f : Math.min(0.75f, 0.06f + (blurDp / 30f) * 0.65f);
        int iteration = clearMode ? 4 : 1;
        float satVal = Math.max(12f, Math.min(60f, (HookPrefs.lgSaturation / 100f) * 28f));
        boolean darkTone = HookPrefs.lgDarkTone;

        float refIntensity = Math.min(260f, Math.max(0f, 150f * safeRefMul));
        float refRange = Math.min(minDim * 0.48f, Math.max(18f, (isCollapsed ? 52f : 72f) * safeEdgeMul));
        float dispVal = (safeDisp > 0.02f) ? (safeDisp * 1.45f) : 0f;
        float lensScalePx = (lens3d && safeRefMul > 0.05f) ? Math.min(refRange, refRange * 0.90f) : -1f;
        float lightRot = (float) Math.atan2(lightY, lightX);

        int sig = (Math.round(rect.left) * 7) ^ (Math.round(rect.top) * 13)
                ^ (Math.round(rect.width()) * 31) ^ (Math.round(rect.height()) * 53)
                ^ (Math.round(clampedR) * 19) ^ (Math.round(normBlur * 100f) * 97)
                ^ (Math.round(refIntensity) * 131) ^ (Math.round(refRange) * 41)
                ^ (Math.round(dispVal * 20f) * 17) ^ (Math.round(safeRim * 20f) * 23)
                ^ (darkTone ? 0x1111 : 0) ^ (lens3d ? 0x55AA : 0);

        if (container != lastOriginMatView || sig != lastOriginMatSig) {
            try {
                Bundle mat = new Bundle();
                mat.putInt("style", 0);
                mat.putInt("contentType", 0);
                Object res = XposedHelpers.callMethod(container, "setMaterial", mat);
                if (res instanceof Boolean && !((Boolean) res)) return false;

                OriginGlassHelper.callSafe(container, "setMaterialForceUpdateBg", true);
                OriginGlassHelper.callSafe(container, "setMaterialOnlyAffectByWindowBelow", true);
                OriginGlassHelper.callSafe(container, "setMaterialFPS", 120);
                OriginGlassHelper.callSafe(container, "setMaterialGroupID", 3);

                Bundle cust = new Bundle();
                cust.putFloat("blurRadius", normBlur);
                cust.putFloat("saturation", satVal);
                cust.putFloat("finalOpacity", 1.0f);
                cust.putInt("finalFusion", 0);
                if (!clearMode || darkTone) {
                    cust.putInt("maskColor1", darkTone ? 0x000000 : 0xF2F2F2);
                    cust.putFloat("maskOpacity1", darkTone ? (clearMode ? 0.14f : 0.30f) : 0.10f);
                    cust.putInt("maskFusion1", darkTone ? 2 : 0);
                    cust.putInt("maskColor2", darkTone ? 0xBFBFBF : 0x262626);
                    cust.putFloat("maskOpacity2", darkTone ? 0.06f : 0.10f);
                    cust.putInt("maskFusion2", darkTone ? 0 : 7);
                }
                OriginGlassHelper.callSafe(container, "setMaterialCustomized", cust);
                OriginGlassHelper.callSafe(container, "chooseMaterialBlurIteration", iteration);

                OriginGlassHelper.callSafe(container, "setMaterialRegion", new RectF(rect), clampedR);
                OriginGlassHelper.callSafe(container, "setMaterialCornerRadius", clampedR);
                OriginGlassHelper.callSafe(container, "enableMaterialG2Style", clampedR < minDim * 0.45f);

                Bundle refB = new Bundle();
                refB.putFloat("refractionIntensity", refIntensity);
                refB.putFloat("refractionRange", refRange);
                OriginGlassHelper.callSafe(container, "setGlassEffectCustomized", refB);

                Bundle strokeB = new Bundle();
                strokeB.putInt("color", 0xFFFFFFFF);
                strokeB.putFloat("alpha", Math.min(0.85f, Math.max(0.05f, 0.42f * safeRim)));
                strokeB.putFloat("rotation", lightRot);
                strokeB.putFloat("lengthL", 1f);
                strokeB.putFloat("lengthR", 1f);
                strokeB.putInt("strokeWidth", 4);
                strokeB.putFloat("saturation", 0.35f);
                OriginGlassHelper.callSafe(container, "setGlassEffectInnerStrokeLight", strokeB);

                OriginGlassHelper.callSafe(container, "setGlassEffectDispersion", dispVal);
                OriginGlassHelper.callSafe(container, "setGlassEffectDispersionSaturation", 1.6f);
                OriginGlassHelper.callSafe(container, "setGlassEffectLensRefraction", lensScalePx);

                lastOriginMatView = container;
                lastOriginMatSig = sig;
                lastOriginStrokeRot = lightRot;
                if (!loggedVivoGlassOk) {
                    loggedVivoGlassOk = true;
                    android.util.Log.i("OIB_LG", "OriginOS 7 View Material LiquidGlass ACTIVE: blur=" + normBlur
                            + " iter=" + iteration + " refInt=" + refIntensity + " refRange=" + refRange
                            + " disp=" + dispVal + " lens=" + lensScalePx);
                }
                return true;
            } catch (Throwable t) {
                android.util.Log.w("OIB_LG", "applyOriginMaterialGlass fallback: " + t);
                return false;
            }
        }
        if (Float.isNaN(lastOriginStrokeRot) || Math.abs(lightRot - lastOriginStrokeRot) > 0.03f) {
            lastOriginStrokeRot = lightRot;
            OriginGlassHelper.callSafe(container, "setGlassEffectInnerStrokeLightRotation", lightRot);
        }
        return true;
    }

    private Drawable getOrCreateNativeBlur(View container, boolean isMain) {
        try {
            Object vri = XposedHelpers.callMethod(container, "getViewRootImpl");
            if (vri == null) return null;
            if (vri != lastBlurVri) {
                hideNativeBlur();
                lastBlurVri = vri;
                mainNativeBlur = null;
                subNativeBlur = null;
            }
            Drawable d = isMain ? mainNativeBlur : subNativeBlur;
            if (d == null) {
                Object obj = XposedHelpers.callMethod(vri, "createBackgroundBlurDrawable");
                if (obj instanceof Drawable) {
                    d = (Drawable) obj;
                    if (isMain) mainNativeBlur = d; else subNativeBlur = d;
                    if (!loggedNativeBlurOk) {
                        loggedNativeBlurOk = true;
                        android.util.Log.i("OIB_LG", "Native SurfaceFlinger BackgroundBlurDrawable OK");
                    }
                }
            }
            return d;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void clearBlurDrawable(Drawable d) {
        if (d == null) return;
        try {
            XposedHelpers.callMethod(d, "setBlurRadius", 0);
            d.setAlpha(0);
            d.setVisible(false, false);
        } catch (Throwable ignored) {}
    }

    public void hideSubNativeBlur() {
        clearBlurDrawable(subNativeBlur);
    }

    public void hideNativeBlur() {
        clearBlurDrawable(mainNativeBlur);
        clearBlurDrawable(subNativeBlur);
    }

    public boolean drawNative(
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
            boolean isMain,
            boolean lens3d
    ) {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated()) return false;
        if (rect.width() < 10f || rect.height() < 10f) return false;
        ensureSensor(container.getContext());
        if (isMain && applyOriginMaterialGlass(container, rect, cornerRadius, density, isCollapsed,
                blurDp, refractionMul, edgeMul, dispersionMul, rimMul, lens3d)) {
            hideNativeBlur();
            drawGlassOverlay(canvas, container, boundsPath, rect, cornerRadius, density, isCollapsed,
                    tintColor, refractionMul, edgeMul, dispersionMul, rimMul, isMain, true);
            return true;
        }
        Drawable blurD = getOrCreateNativeBlur(container, isMain);
        if (blurD == null) return false;

        float minDim = Math.min(rect.width(), rect.height());
        float clampedR = Math.min(cornerRadius, minDim * 0.5f);
        // Floor at 1px so SurfaceFlinger keeps BlurRegion active for refraction/dispersion even at 0 blur!
        int blurPx = Math.max(1, Math.min(220, Math.round(blurDp * density * 2.15f)));
        try {
            blurD.setVisible(true, false);
            blurD.setAlpha(255);
            XposedHelpers.callMethod(blurD, "setBlurRadius", blurPx);
            XposedHelpers.callMethod(blurD, "setCornerRadius", clampedR);
            XposedHelpers.callMethod(blurD, "setColor", 0x00000000);
            ensureBlurDrawableGlassMethods(blurD);
            float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
            float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
            float safeDisp = Math.max(0f, Math.min(2.5f, dispersionMul));
            float rangePx = Math.min(minDim * 0.49f, (isCollapsed ? 22f : 38f) * density * safeEdgeMul);
            float intensityPx = Math.min(minDim * 0.45f, (isCollapsed ? 20f : 34f) * density * safeRefMul);
            float lensScalePx = (lens3d && safeRefMul > 0.05f) ? (rangePx * 0.90f) : -1f;
            float dispVal = (safeDisp > 0.02f) ? (safeDisp * 1.4f) : 0f;
            float lightRot = (float) Math.atan2(lightY, lightX);
            int gSig = (Math.round(rangePx) * 31) ^ (Math.round(intensityPx) * 131)
                    ^ (Math.round(dispVal * 20f) * 17) ^ (lens3d ? 0x55AA : 0) ^ (blurPx << 16);
            int prevSig = isMain ? lastMainGlassSig : lastSubGlassSig;
            try {
                // CRITICAL (verified in VivoViewImpl.setWindowGlassEffect):
                // BackgroundBlurDrawable initializes mStyle = -2 (AOSP plain blur, ignores all GlassEffect slots).
                // Must set style >= 0 so SurfaceFlinger enters OriginOS 7 GlassFilter pipeline!
                if (mBlurSetStyle != null) mBlurSetStyle.invoke(blurD, 0);
                try { XposedHelpers.setFloatField(blurD, "mFinalOpacity", 1.0f); } catch (Throwable ignored) {}
                if (mBlurEnableG2 != null) mBlurEnableG2.invoke(blurD, 1);
                // Bytecode-verified order in framework.jar: setGlassEffect(mRefractionIntensity, mRefractionRange)
                if (mBlurSetGlass != null) {
                    mBlurSetGlass.invoke(blurD, intensityPx, rangePx);
                }
                if (mBlurSetLensRefract != null) mBlurSetLensRefract.invoke(blurD, lensScalePx);
                if (mBlurSetDispersion != null) mBlurSetDispersion.invoke(blurD, dispVal);
                if (mBlurSetDispSat != null) mBlurSetDispSat.invoke(blurD, 1.6f);
                if (mBlurSetStrokeRot != null) mBlurSetStrokeRot.invoke(blurD, lightRot);
                if (mBlurSetFps != null) mBlurSetFps.invoke(blurD, 120f);
                // setGlassEffect* only writes fields without notifying mAggregator — push update to SurfaceFlinger!
                if (gSig != prevSig) {
                    if (isMain) lastMainGlassSig = gSig; else lastSubGlassSig = gSig;
                    blurD.invalidateSelf();
                    Object agg = XposedHelpers.getObjectField(blurD, "mAggregator");
                    if (agg != null) {
                        XposedHelpers.callMethod(agg, "onBlurDrawableUpdated", blurD);
                    }
                }
                if (!loggedVivoGlassOk) {
                    loggedVivoGlassOk = true;
                    android.util.Log.i("OIB_LG", "BackgroundBlurDrawable GlassEffect active: blurPx=" + blurPx
                            + " int=" + intensityPx + " range=" + rangePx + " lens=" + lensScalePx
                            + " disp=" + dispVal + " hasGlass=" + (mBlurSetGlass != null));
                }
            } catch (Throwable t) {
                android.util.Log.w("OIB_LG", "BackgroundBlurDrawable GlassEffect err: " + t);
            }
            blurD.setBounds(
                    Math.round(rect.left), Math.round(rect.top),
                    Math.round(rect.right), Math.round(rect.bottom));
            blurD.draw(canvas);
        } catch (Throwable t) {
            return false;
        }

        drawGlassOverlay(canvas, container, boundsPath, rect, cornerRadius, density, isCollapsed,
                tintColor, refractionMul, edgeMul, dispersionMul, rimMul, isMain, true);
        return true;
    }

    public void drawGlassOverlay(
            Canvas canvas,
            View container,
            Path boundsPath,
            RectF rect,
            float cornerRadius,
            float density,
            boolean isCollapsed,
            int tintColor,
            float refractionMul,
            float edgeMul,
            float dispersionMul,
            float rimMul,
            boolean isMain,
            boolean drawBody
    ) {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated()) return;
        if (rect.width() < 10f || rect.height() < 10f) return;
        ensureSensor(container.getContext());
        if (!nativeShaderTried) {
            nativeShaderTried = true;
            try {
                nativeGlassShader = new RuntimeShader(NATIVE_GLASS_SHADER);
                subNativeGlassShader = new RuntimeShader(NATIVE_GLASS_SHADER);
                nativeGlassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                subNativeGlassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            } catch (Throwable t) {
                android.util.Log.i("OIB_LG", "NativeGlassShader init err: " + t);
                nativeGlassShader = null;
            }
        }
        RuntimeShader sh = isMain ? nativeGlassShader : subNativeGlassShader;
        Paint pt = isMain ? nativeGlassPaint : subNativeGlassPaint;
        if (sh == null || pt == null) return;

        float minDim = Math.min(rect.width(), rect.height());
        float clampedR = Math.min(cornerRadius, minDim * 0.5f);
        float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
        float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
        float bevelW = Math.min(minDim * 0.45f, (isCollapsed ? 12f : 22f) * density * safeEdgeMul);
        float crispRimPx = Math.max(1.0f, (isCollapsed ? 0.85f : 0.95f) * density);
        sh.setFloatUniform("origin", rect.left, rect.top);
        sh.setFloatUniform("size", rect.width(), rect.height());
        sh.setFloatUniform("radius", clampedR);
        sh.setFloatUniform("bevelWidth", bevelW);
        sh.setFloatUniform("bevelStrength", safeRefMul);
        sh.setFloatUniform("chromaticAberration", Math.max(0f, Math.min(2.5f, dispersionMul)));
        sh.setFloatUniform("rim", Math.max(0f, Math.min(2.2f, rimMul)));
        sh.setFloatUniform("rimWidth", crispRimPx);
        sh.setFloatUniform("lightDir", lightX, lightY);
        sh.setFloatUniform("touchPos", touchLocalX, touchLocalY);
        sh.setFloatUniform("auraProgress", auraProgressVal);
        sh.setFloatUniform("auraAlpha", auraAlphaVal);
        sh.setFloatUniform("auraHold", auraHoldVal);
        sh.setFloatUniform("auraCol1",
                Color.red(auraColor1) / 255f,
                Color.green(auraColor1) / 255f,
                Color.blue(auraColor1) / 255f, 1f);
        sh.setFloatUniform("auraCol2",
                Color.red(auraColor2) / 255f,
                Color.green(auraColor2) / 255f,
                Color.blue(auraColor2) / 255f, 1f);
        sh.setFloatUniform("causticsAmt", causticsVal);
        sh.setFloatUniform("grainAmt", grainVal);
        sh.setFloatUniform("timeSec", (SystemClock.uptimeMillis() % 600000L) / 1000f);
        sh.setFloatUniform("drawBody", drawBody ? 1f : 0f);
        sh.setFloatUniform(
                "dim",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f
        );
        pt.setShader(sh);
        canvas.drawPath(boundsPath, pt);
    }
    private float cachedBlurRadius = -1f;
    private volatile float causticsVal = 0f;
    private volatile float grainVal = 0f;
    private volatile boolean gyroBoost = false;

    public void setExtraEffects(float caustics, float grain, boolean gyro) {
        causticsVal = Math.max(0f, Math.min(1.5f, caustics));
        grainVal = Math.max(0f, Math.min(0.08f, grain));
        gyroBoost = gyro;
    }

    private volatile float lightX = 0.707f;
    private volatile float lightY = 0.707f;
    private volatile float touchLocalX = 0f;
    private volatile float touchLocalY = 0f;
    private volatile float auraProgressVal = 0f;
    private volatile float auraAlphaVal = 0f;
    private volatile float auraHoldVal = 0f;
    private volatile int auraColor1 = 0xFF7DD3FC;
    private volatile int auraColor2 = 0xFFC4B5FD;

    public void setTouchAura(float localX, float localY, float progress, float alpha, float hold, int col1, int col2) {
        touchLocalX = localX;
        touchLocalY = localY;
        auraProgressVal = Math.max(0f, Math.min(1.25f, progress));
        auraAlphaVal = Math.max(0f, Math.min(1f, alpha));
        auraHoldVal = Math.max(0f, Math.min(1f, hold));
        auraColor1 = col1;
        auraColor2 = col2;
    }
    private boolean sensorRegistered = false;
    private SensorManager sensorMgr = null;
    private SensorEventListener sensorListener = null;
    private volatile long lastGyroMoveMs = 0L;

    public boolean isGyroActive() {
        return gyroBoost && (SystemClock.uptimeMillis() - lastGyroMoveMs) < 900L;
    }

    public void pauseSensor() {
        if (!sensorRegistered) return;
        sensorRegistered = false;
        try {
            if (sensorMgr != null && sensorListener != null) {
                sensorMgr.unregisterListener(sensorListener);
            }
        } catch (Throwable ignored) {}
    }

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
                android.util.Log.i("OIB_LG", "ScreenCapture unavailable: wms=" + (windowManagerService != null)
                        + " m=" + (captureDisplayMethod != null)
                        + " b=" + (captureArgsBuilderClass != null)
                        + " l=" + (listenerCtor != null));
            }
        } catch (Throwable t) {
            android.util.Log.i("OIB_LG", "ensureBridge err: " + t);
        }
    }

    private void ensureSensor(Context ctx) {
        if (!gyroBoost) {
            pauseSensor();
            lightX = 0.707f;
            lightY = 0.707f;
            return;
        }
        if (sensorRegistered || ctx == null) return;
        try {
            SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return;
            Sensor grav = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (grav == null) grav = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (grav == null) return;
            if (sensorListener == null) {
                sensorListener = new SensorEventListener() {
                    @Override
                    public void onSensorChanged(SensorEvent ev) {
                        if (ev == null || ev.values == null || ev.values.length < 2) return;
                        if (!gyroBoost) {
                            pauseSensor();
                            return;
                        }
                        float tx = Math.max(-1f, Math.min(1f, -ev.values[0] / 4.2f));
                        float ty = Math.max(-1f, Math.min(1f, -0.65f + (ev.values[1] - 5.2f) / 6.5f));
                        float len = (float) Math.hypot(tx, ty);
                        if (len > 0.05f) {
                            float nx = lightX * 0.78f + (tx / len) * 0.22f;
                            float ny = lightY * 0.78f + (ty / len) * 0.22f;
                            if (Math.abs(nx - lightX) > 0.008f || Math.abs(ny - lightY) > 0.008f) {
                                lastGyroMoveMs = SystemClock.uptimeMillis();
                            }
                            lightX = nx;
                            lightY = ny;
                        }
                    }

                    @Override
                    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
                };
            }
            sensorMgr = sm;
            if (sm.registerListener(sensorListener, grav, SensorManager.SENSOR_DELAY_UI)) {
                sensorRegistered = true;
            }
        } catch (Throwable ignored) {}
    }

    private void requestCaptureIfNeeded(final View container, final RectF pillRect) {
        if (true) return; // Disabled: OriginOS 7 HW GlassEffect replaces screen capture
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
        container.getLocationOnScreen(viewScreenLoc);
        Frame curFrame = latestFrame;
        boolean outsideFrame = (curFrame == null || curFrame.screenRect == null
                || (viewScreenLoc[0] + pillRect.left) < curFrame.screenRect.left + 6
                || (viewScreenLoc[0] + pillRect.right) > curFrame.screenRect.right - 6
                || (viewScreenLoc[1] + pillRect.top) < curFrame.screenRect.top + 6
                || (viewScreenLoc[1] + pillRect.bottom) > curFrame.screenRect.bottom - 6);
        if (!outsideFrame && (now - lastCaptureReqMs < CAPTURE_INTERVAL_MS)) return;

        android.util.DisplayMetrics dm = container.getResources().getDisplayMetrics();
        int maxW = Math.max(1, dm.widthPixels);
        int maxH = Math.max(1, dm.heightPixels);
        // Pre-capture full upper island zone so rapid expand & secondary capsules never smear on frame 0
        final int left = 0;
        final int top = 0;
        final int right = maxW;
        int minExpandBottom = Math.min(maxH, Math.round(maxH * 0.34f));
        int reqBottom = Math.round(viewScreenLoc[1] + pillRect.bottom) + 120;
        final int bottom = Math.max(top + 2, Math.min(maxH, Math.max(minExpandBottom, reqBottom)));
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
                                        android.util.Log.i("OIB_LG", "captureDisplay OK "
                                                + ((Bitmap) bmpObj).getWidth() + "x" + ((Bitmap) bmpObj).getHeight());
                                    }
                                    container.postInvalidateOnAnimation();
                                }
                            } catch (Throwable t) {
                                if (!loggedCaptureErr) {
                                    loggedCaptureErr = true;
                                    android.util.Log.i("OIB_LG", "buffer->bitmap err: " + t);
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
                        android.util.Log.i("OIB_LG", "captureDisplay err: " + t);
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
                android.util.Log.i("OIB_LG", "RuntimeShader init err: " + t);
                shader = null;
            }
        }
        RuntimeShader activeShader = triggerCapture ? shader : subShader;
        RenderNode activeNode = triggerCapture ? renderNode : subRenderNode;
        if (activeShader == null || activeNode == null) return false;

        float width = rect.width();
        float height = rect.height();
        float minDim = Math.min(width, height);
        float safeBlurDp = Math.max(0f, Math.min(30f, blurDp));
        float blurRadius = safeBlurDp * density;
        float safeEdgeMul = Math.max(0.35f, Math.min(2.2f, edgeMul));
        float safeRefMul = Math.max(0f, Math.min(2.2f, refractionMul));
        float refHeight = Math.min(minDim * 0.48f, (isCollapsed ? 11f : 18f) * density * safeEdgeMul);
        float refAmount = Math.min(minDim * 0.85f, (isCollapsed ? 18f : 32f) * density * safeRefMul);
        int pad = (int) Math.ceil(blurRadius + refAmount + 4f);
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

        float clampedR = Math.min(cornerRadius, minDim * 0.5f);
        float safeDisp = Math.max(0f, Math.min(2.5f, dispersionMul));
        float safeRim = Math.max(0f, Math.min(2.2f, rimMul));
        float safeSat = Math.max(0.5f, Math.min(2.0f, saturationVal));
        float crispRimPx = Math.max(1.0f, (isCollapsed ? 0.85f : 0.95f) * density);

        activeShader.setFloatUniform("origin", (float) pad, (float) pad);
        activeShader.setFloatUniform("size", width, height);
        activeShader.setFloatUniform("radius", clampedR);
        activeShader.setFloatUniform("refractionHeight", refHeight);
        activeShader.setFloatUniform("refractionAmount", refAmount);
        activeShader.setFloatUniform("chromaticAberration", safeDisp);
        activeShader.setFloatUniform("rim", safeRim);
        activeShader.setFloatUniform("rimWidth", crispRimPx);
        activeShader.setFloatUniform("saturation", safeSat);
        activeShader.setFloatUniform("lightDir", lightX, lightY);
        activeShader.setFloatUniform("touchPos", touchLocalX, touchLocalY);
        activeShader.setFloatUniform("auraProgress", auraProgressVal);
        activeShader.setFloatUniform("auraAlpha", auraAlphaVal);
        activeShader.setFloatUniform("auraHold", auraHoldVal);
        activeShader.setFloatUniform("auraCol1",
                Color.red(auraColor1) / 255f,
                Color.green(auraColor1) / 255f,
                Color.blue(auraColor1) / 255f, 1f);
        activeShader.setFloatUniform("auraCol2",
                Color.red(auraColor2) / 255f,
                Color.green(auraColor2) / 255f,
                Color.blue(auraColor2) / 255f, 1f);
        activeShader.setFloatUniform("causticsAmt", causticsVal);
        activeShader.setFloatUniform("grainAmt", grainVal);
        activeShader.setFloatUniform("timeSec", (SystemClock.uptimeMillis() % 600000L) / 1000f);
        activeShader.setFloatUniform(
                "dim",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f
        );

        RenderEffect glassFx = RenderEffect.createRuntimeShaderEffect(activeShader, "image");
        RenderEffect chained;
        if (blurRadius > 0.5f) {
            if (cachedBlurEffect == null || Math.abs(cachedBlurRadius - blurRadius) > 0.25f) {
                cachedBlurRadius = blurRadius;
                cachedBlurEffect = RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP);
            }
            chained = RenderEffect.createChainEffect(glassFx, cachedBlurEffect);
        } else {
            chained = glassFx;
        }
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
