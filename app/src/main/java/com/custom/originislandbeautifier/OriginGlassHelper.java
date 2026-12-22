package com.custom.originislandbeautifier;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.RectF;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;

import de.robv.android.xposed.XposedHelpers;

public final class OriginGlassHelper {

    public Bundle material;
    public Bundle customized;
    public Bundle stroke;
    public int iteration = 1;
    public float refractionIntensity = 140f;
    public float refractionRange = 60f;
    public boolean weak = false;
    public boolean pure = false;

    private OriginGlassHelper() {}

    public Bundle refraction(float range) {
        Bundle b = new Bundle();
        b.putFloat("refractionIntensity", refractionIntensity);
        b.putFloat("refractionRange", range);
        return b;
    }

    public static OriginGlassHelper build(Context ctx, int styleSetting) {
        if (ctx == null) return null;
        try {
            if (Settings.System.getInt(ctx.getContentResolver(), "realtime_blur_state", 1) == 0) {
                return null;
            }
            if (Settings.System.getInt(ctx.getContentResolver(), "power_save_type", 0) == 2) {
                return null;
            }
        } catch (Throwable ignored) {}

        int sysState = 0;
        try {
            sysState = Settings.Secure.getInt(ctx.getContentResolver(), "vivo_textures_effects_state", 0);
        } catch (Throwable ignored) {}

        boolean night = (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        OriginGlassHelper s = new OriginGlassHelper();
        if (styleSetting == 3) {
            s.pure = true;
        } else if (styleSetting == 1 || styleSetting == 2) {
            s.weak = false;
        } else {
            s.weak = (sysState == 2);
        }
        boolean strong = (styleSetting == 1) || (styleSetting == 0 && sysState == 0);
        boolean clear = s.pure || strong;

        s.iteration = clear ? 4 : 1;

        Bundle m = new Bundle();
        m.putFloat("blurRadius", clear ? 0.02f : 0.60f);
        m.putFloat("saturation", s.pure ? 20f : (strong ? (night ? 40f : 20f) : (night ? 40f : 15f)));
        m.putFloat("finalOpacity", 1.0f);
        m.putInt("finalFusion", 0);
        if (!s.pure) {
            m.putInt("maskColor1", night ? 0x000000 : (strong ? 0xE6E6E6 : 0xF2F2F2));
            m.putFloat("maskOpacity1", night ? (strong ? 0.35f : 0.40f) : 0.10f);
            m.putInt("maskFusion1", night ? 2 : 0);
            m.putInt("maskColor2", night ? 0xBFBFBF : (strong ? 0x262626 : 0x1A1A1A));
            m.putFloat("maskOpacity2", night ? 0.08f : (strong ? 0.10f : 0.30f));
            m.putInt("maskFusion2", night ? 0 : 7);
        }
        float alpha3 = 0f;
        try {
            alpha3 = Settings.Secure.getFloat(ctx.getContentResolver(), "vivo.widget.material.launcher.alpha", 0f);
        } catch (Throwable ignored) {}
        m.putInt("maskColor3", 0);
        m.putFloat("maskOpacity3", alpha3);
        m.putInt("maskFusion3", 0);
        s.customized = m;

        s.material = new Bundle();
        s.material.putInt("style", 0);
        s.material.putInt("contentType", 2);

        s.refractionIntensity = s.pure ? 200f : 140f;
        s.refractionRange = s.pure ? 90f : 60f;

        if (!s.weak) {
            Bundle b = new Bundle();
            b.putInt("color", 0xFFFFFFFF);
            b.putFloat("alpha", clear ? 0.45f : 0.35f);
            b.putFloat("rotation", 0f);
            b.putFloat("lengthL", 1f);
            b.putFloat("lengthR", 1f);
            b.putInt("strokeWidth", 4);
            b.putFloat("saturation", clear ? 0.40f : 0.25f);
            s.stroke = b;
        }
        return s;
    }

    public static boolean applyToLauncherView(View v, OriginGlassHelper spec, float dispersionVal) {
        if (v == null || spec == null) return false;
        try {
            callSafe(v, "setMaterial", spec.material);
            callSafe(v, "setMaterialForceUpdateBg", false);
            callSafe(v, "setMaterialGroupID", 3);
            callSafe(v, "setMaterialCustomized", spec.customized);
            callSafe(v, "chooseMaterialBlurIteration", spec.iteration);
            if (!spec.weak) {
                callSafe(v, "setGlassEffectCustomized", spec.refraction(spec.refractionRange));
                if (spec.stroke != null) {
                    callSafe(v, "setGlassEffectInnerStrokeLight", spec.stroke);
                }
                if (dispersionVal > 0.02f) {
                    callSafe(v, "setGlassEffectDispersion", dispersionVal);
                    callSafe(v, "setGlassEffectDispersionSaturation", 1.5f);
                }
            }
            updateViewGeometry(v, spec, null, -1f);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void updateViewGeometry(View view, OriginGlassHelper spec, RectF explicitRegion, float explicitRadius) {
        if (view == null || spec == null) return;
        float w = (explicitRegion != null) ? explicitRegion.width() : view.getWidth();
        float h = (explicitRegion != null) ? explicitRegion.height() : view.getHeight();
        float min = Math.min(w, h);
        if (min < 8f) return;
        float radius = (explicitRadius > 0f) ? Math.min(explicitRadius, min * 0.5f) : (min * 0.5f);
        if (explicitRegion != null) {
            callSafe(view, "setMaterialRegion", explicitRegion, radius);
        }
        callSafe(view, "setMaterialCornerRadius", radius);
        callSafe(view, "enableMaterialG2Style", radius < min * 0.45f);
        if (!spec.weak && min < 300f && radius >= min * 0.44f) {
            callSafe(view, "setGlassEffectCustomized", spec.refraction(Math.min(spec.refractionRange, min * 0.22f)));
        }
    }

    public static void callSafe(Object target, String method, Object... args) {
        try {
            XposedHelpers.callMethod(target, method, args);
        } catch (Throwable ignored) {}
    }
}
