package com.custom.originislandbeautifier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.SeekBar;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * Adds a 120 FPS overdrive glow wave, +XX% boost badge, and elastic overshoot bounce
 * directly onto the Vivo OriginOS system volume slider (TYPE_VOLUME_OVERLAY / VivoVolumeSeekbar).
 */
public final class VolumeSliderAnimator {
    private static final String TAG = "[OIB_VOL_UI] ";
    private static final int TYPE_VOLUME_OVERLAY = 2020;

    private static volatile boolean hooked = false;
    private static volatile boolean volReceiverRegistered = false;
    private static final WeakHashMap<View, BoostOverlayDrawable> attachedMap = new WeakHashMap<View, BoostOverlayDrawable>();
    private static volatile WeakReference<View> activeSliderRef = null;
    private static volatile long lastPulseMs = 0L;

    private VolumeSliderAnimator() {}

    public static void install(ClassLoader cl) {
        if (hooked) return;
        hooked = true;
        try {
            Class<?> wmImpl = Class.forName("android.view.WindowManagerImpl", false, cl);
            XposedBridge.hookAllMethods(wmImpl, "addView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 2) return;
                        if (!(param.args[0] instanceof View)) return;
                        if (!(param.args[1] instanceof WindowManager.LayoutParams)) return;
                        final View root = (View) param.args[0];
                        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) param.args[1];
                        if (!isVolumeWindow(root, lp)) return;
                        HookPrefs.ensureInit(root.getContext());
                        ensureVolReceiver(root.getContext());
                        attachToVolumeTree(root);
                        root.post(new Runnable() {
                            @Override public void run() { attachToVolumeTree(root); }
                        });
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked WindowManagerImpl.addView for system volume slider");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install err: " + t);
        }
    }

    private static boolean isVolumeWindow(View root, WindowManager.LayoutParams lp) {
        if (lp.type == TYPE_VOLUME_OVERLAY) return true;
        CharSequence title = lp.getTitle();
        if (title != null) {
            String ts = title.toString().toLowerCase();
            if (ts.contains("volume")) return true;
        }
        String cn = root.getClass().getSimpleName().toLowerCase();
        return cn.contains("volume");
    }

    private static void ensureVolReceiver(Context ctx) {
        if (volReceiverRegistered || ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        volReceiverRegistered = true;
        try {
            IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            BroadcastReceiver br = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!HookPrefs.volumeBoostEnabled || HookPrefs.volumeBoostLevel <= 0) return;
                    View v = activeSliderRef != null ? activeSliderRef.get() : null;
                    if (v == null || !v.isShown()) return;
                    int cur = 0, max = 15;
                    try {
                        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                        if (am != null) {
                            cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                            max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                        }
                    } catch (Throwable ignored) {}
                    if (max > 0 && cur >= max) {
                        triggerOverdriveBounce(v);
                    }
                    v.postInvalidateOnAnimation();
                }
            };
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(br, f, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(br, f);
            }
        } catch (Throwable ignored) {}
    }

    private static void triggerOverdriveBounce(final View v) {
        lastPulseMs = SystemClock.uptimeMillis();
        try {
            float density = v.getResources().getDisplayMetrics().density;
            v.animate().cancel();
            v.setPivotX(v.getWidth() * 0.5f);
            v.setPivotY(v.getHeight());
            v.animate()
                    .scaleY(1.06f)
                    .scaleX(1.03f)
                    .translationY(-4.5f * density)
                    .setDuration(110L)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            v.animate()
                                    .scaleY(1f)
                                    .scaleX(1f)
                                    .translationY(0f)
                                    .setDuration(260L)
                                    .setInterpolator(new OvershootInterpolator(2.2f))
                                    .start();
                        }
                    })
                    .start();
        } catch (Throwable ignored) {}
    }

    private static void attachToVolumeTree(View root) {
        if (root == null) return;
        View slider = findVolumeSlider(root, 0);
        if (slider == null) return;
        activeSliderRef = new WeakReference<View>(slider);
        synchronized (attachedMap) {
            if (attachedMap.containsKey(slider)) return;
            final BoostOverlayDrawable overlay = new BoostOverlayDrawable(slider);
            attachedMap.put(slider, overlay);
            try {
                slider.getOverlay().add(overlay);
                if (slider.getWidth() > 0 && slider.getHeight() > 0) {
                    overlay.setBounds(0, 0, slider.getWidth(), slider.getHeight());
                }
                slider.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v, int l, int t, int r, int b,
                                               int ol, int ot, int orr, int ob) {
                        int w = r - l;
                        int h = b - t;
                        if (w > 0 && h > 0) {
                            overlay.setBounds(0, 0, w, h);
                        }
                    }
                });
                XposedBridge.log(TAG + "Attached boost overlay to " + slider.getClass().getSimpleName());
            } catch (Throwable t) {
                XposedBridge.log(TAG + "attach err: " + t);
            }
        }
    }

    private static View findVolumeSlider(View v, int depth) {
        if (v == null || depth > 14) return null;
        String cn = v.getClass().getSimpleName().toLowerCase();
        if (cn.contains("volumeseekbar") || cn.contains("volumeslider") || (v instanceof SeekBar)) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findVolumeSlider(vg.getChildAt(i), depth + 1);
                if (found != null) return found;
            }
        }
        // Fallback: tall narrow view with "seek" or "slider" in class or resource id
        if (cn.contains("seek") || cn.contains("slider") || cn.contains("progress")) {
            return v;
        }
        try {
            if (v.getId() != View.NO_ID) {
                String idName = v.getResources().getResourceEntryName(v.getId()).toLowerCase();
                if (idName.contains("seekbar") || idName.contains("volume_slider")) {
                    return v;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final class BoostOverlayDrawable extends Drawable {
        private final WeakReference<View> hostRef;
        private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rectF = new RectF();
        private final RectF badgeRect = new RectF();
        private long lastVolReadMs = 0L;
        private float cachedVolFrac = 1f;

        BoostOverlayDrawable(View host) {
            this.hostRef = new WeakReference<View>(host);
            rimPaint.setStyle(Paint.Style.STROKE);
            badgeTextPaint.setColor(0xFFFFFFFF);
            badgeTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        }

        private float readVolFrac(Context ctx, long now) {
            if (now - lastVolReadMs < 80L) return cachedVolFrac;
            lastVolReadMs = now;
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (max > 0) cachedVolFrac = Math.max(0f, Math.min(1f, (float) cur / (float) max));
                }
            } catch (Throwable ignored) {}
            return cachedVolFrac;
        }

        @Override
        public void draw(Canvas canvas) {
            View host = hostRef.get();
            if (host == null || !host.isShown()) return;
            if (!HookPrefs.volumeBoostEnabled || HookPrefs.volumeBoostLevel <= 0) return;

            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w < 8 || h < 8) return;

            long now = SystemClock.uptimeMillis();
            float volFrac = readVolFrac(host.getContext(), now);
            if (HookPrefs.volumeBoostOnlyMax && volFrac < 0.99f) return;

            float density = host.getResources().getDisplayMetrics().density;
            float boostFrac = Math.max(0.05f, Math.min(1f, HookPrefs.volumeBoostLevel / 100f));
            boolean isMax = volFrac >= 0.99f;

            // Elastic flash envelope from recent Volume+ press
            long pulseAge = now - lastPulseMs;
            float pulse = (pulseAge >= 0L && pulseAge < 420L)
                    ? (float) Math.pow(1f - (pulseAge / 420f), 1.8)
                    : 0f;

            // Smooth 120 FPS upward traveling wave phase
            float t = (now % 1600L) / 1600f;
            float breath = 0.85f + 0.15f * (float) Math.sin(t * Math.PI * 2.0);
            float rad = Math.min(w, h) * 0.48f;

            rectF.set(b);
            clipPath.rewind();
            clipPath.addRoundRect(rectF, rad, rad, Path.Direction.CW);

            canvas.save();
            canvas.clipPath(clipPath);

            // Animated overdrive energy wave inside filled portion of the vertical slider
            float fillTop = b.bottom - (h * Math.max(0.18f, volFrac));
            float waveCenterY = b.bottom - (h * t);
            float waveSpan = Math.max(24f * density, h * 0.45f);
            float baseIntensity = (isMax ? 0.46f : 0.24f) * (0.55f + 0.45f * boostFrac) * breath + pulse * 0.28f;
            int cTop = Color.argb(Math.min(220, Math.round(255f * Math.min(0.85f, baseIntensity * 1.15f))), 255, 72, 106);
            int cMid = Color.argb(Math.min(200, Math.round(255f * Math.min(0.75f, baseIntensity))), 251, 146, 60);
            int cFade = Color.argb(0, 245, 158, 11);

            wavePaint.setShader(new LinearGradient(
                    0f, b.bottom, 0f, fillTop,
                    new int[]{cFade, cMid, cTop},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(b.left, fillTop, b.right, b.bottom, wavePaint);

            // Traveling bright shimmer crest moving upward
            int cCrest = Color.argb(Math.min(210, Math.round(255f * (0.28f * boostFrac + pulse * 0.35f))), 255, 240, 220);
            wavePaint.setShader(new LinearGradient(
                    0f, waveCenterY + waveSpan * 0.5f, 0f, waveCenterY - waveSpan * 0.5f,
                    new int[]{0x00FFFFFF, cCrest, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(b.left, fillTop, b.right, b.bottom, wavePaint);
            wavePaint.setShader(null);

            // Compact +XX% boost badge near top of slider
            if (w >= 26f * density && h >= 70f * density) {
                String label = "+" + HookPrefs.volumeBoostLevel + "%";
                badgeTextPaint.setTextSize(Math.min(10.5f * density, w * 0.27f));
                float tw = badgeTextPaint.measureText(label);
                float padX = 4.5f * density;
                float bh = badgeTextPaint.getTextSize() + 5f * density;
                float bw = Math.min(w - 4f * density, tw + padX * 2f);
                float bx = b.left + (w - bw) * 0.5f;
                float by = b.top + 8f * density;
                badgeRect.set(bx, by, bx + bw, by + bh);
                badgeBgPaint.setColor(isMax ? 0xBBFF2D55 : 0x8818181B);
                canvas.drawRoundRect(badgeRect, bh * 0.5f, bh * 0.5f, badgeBgPaint);
                Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
                float ty = badgeRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(label, badgeRect.centerX(), ty, badgeTextPaint);
            }

            canvas.restore();

            // Subtle glowing overdrive border when at 100% max volume
            if (isMax || pulse > 0.02f) {
                float strokeW = (1.35f + pulse * 1.1f) * density;
                rimPaint.setStrokeWidth(strokeW);
                int rimAlpha = Math.min(245, Math.round(255f * (0.45f * boostFrac * breath + pulse * 0.45f)));
                rimPaint.setShader(new LinearGradient(
                        0f, b.top, 0f, b.bottom,
                        new int[]{
                                Color.argb(rimAlpha, 255, 90, 120),
                                Color.argb(Math.round(rimAlpha * 0.55f), 251, 146, 60),
                                Color.argb(Math.round(rimAlpha * 0.15f), 255, 255, 255)
                        },
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
                rectF.set(b.left + strokeW * 0.5f, b.top + strokeW * 0.5f,
                        b.right - strokeW * 0.5f, b.bottom - strokeW * 0.5f);
                canvas.drawRoundRect(rectF, Math.max(1f, rad - strokeW * 0.5f), Math.max(1f, rad - strokeW * 0.5f), rimPaint);
                rimPaint.setShader(null);
            }

            // Keep animating at 120 FPS only while the system volume panel is visible
            host.postInvalidateOnAnimation();
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
