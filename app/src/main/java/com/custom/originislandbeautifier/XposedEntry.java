package com.custom.originislandbeautifier;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationManager;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.audiofx.Visualizer;
import android.media.session.MediaController;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class XposedEntry implements IXposedHookLoadPackage {

    private static final String TAG = "[OriginIslandBeautifier] ";
    private static final int TAG_OLD_DRAWABLE = 0x7F0A5001;
    private static final int TAG_ICON_HASH = 0x7F0A5002;
    private static final int TAG_TRACK_KEY = 0x7F0A5003;
    private static final int TAG_ACTIVE_ANIM = 0x7F0A5004;
    private static final int TAG_MOTION_ANIM = 0x7F0A5005;
    private static final int TAG_SWIPE_DOWN_X = 0x7F0A5006;
    private static final int TAG_SWIPE_DOWN_Y = 0x7F0A5007;
    private static final int TAG_SWIPE_DOWN_T = 0x7F0A5008;
    private static final int TAG_SELF_SWAP = 0x7F0A5009;
    private static final int TAG_COVER_SNAPSHOT = 0x7F0A500A;
    private static final int TAG_LG_ORIG_BG = 0x7F0A501F;
    private static final int TAG_LG_ORIG_ALPHA = 0x7F0A5020;
    private static final int TAG_LAST_TAP_MS = 0x7F0A500B;
    private static final int TAG_LONG_PRESS_FIRED = 0x7F0A500C;
    private static final int TAG_TEXT_SELF_SET = 0x7F0A500D;
    private static final int TAG_LAST_TEXT_STR = 0x7F0A500E;
    private static final int TAG_IS_LYRICS_VIEW = 0x7F0A500F;
    private static final int TAG_SYNC_FLIP_MS = 0x7F0A5011;
    private static volatile boolean oibQsExpanded = false;
    private static volatile boolean oibNotifExpanded = false;
    private static volatile String lastAppliedChunkKey = "";
    private static final java.util.concurrent.ConcurrentHashMap<String, Float> LAST_BAR_PCT = new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile boolean systemReceiversRegistered = false;
    private static final Set<Class<?>> hookedSeekBarClasses = Collections.synchronizedSet(new HashSet<>());
    private static final Set<Class<?>> hookedBarTouchClasses = Collections.synchronizedSet(new HashSet<>());
    private static final ThreadLocal<Boolean> inSetImgCall = new ThreadLocal<>();

    private static volatile long lastExpandedCoverHash = 0L;
    private static volatile String lastExpandedTrackKey = "";
    private static volatile Drawable lastExpandedSnapshot = null;
    private static volatile long lastExpFlippedHash = 0L;
    private static volatile long lastExpFlipTimeMs = 0L;

    private static volatile float beatEnergy = 0f;
    private static volatile float bassBaseline = 0.22f;
    private static volatile float bassTarget = 0f;
    private static volatile float smoothBass = 0f;
    private static volatile long lastBassStepMs = 0L;
    private static volatile float[] waveSnapshot = new float[12];
    private static volatile float runnerPhase = 0f;
    private static volatile long lastRunnerTimeMs = 0L;
    private static volatile XC_MethodHook expandedSeekDrawHook = null;
    private static volatile long lastSeekScanMs = 0L;
    private static volatile long lastLyricsCheckMs = 0L;
    private static volatile String lastLyricsTrackKey = "";
    private static volatile java.lang.ref.WeakReference<View> expandedLyricsContainerRef = null;
    private static volatile boolean lyricsTickerRunning = false;
    private static volatile Handler lyricsHandler = null;
    private static Paint expWaveThumbPaint = null;

    private static Handler getLyricsHandler() {
        Handler h = lyricsHandler;
        if (h == null) {
            Looper looper = Looper.getMainLooper();
            if (looper != null) {
                h = new Handler(looper);
                lyricsHandler = h;
            }
        }
        return h;
    }

    private static volatile java.lang.ref.WeakReference<View> activeIslandContainerRef = null;
    private static volatile java.lang.ref.WeakReference<View> activeExpBarViewRef = null;
    private static volatile boolean viewGroupDispatchHooked = false;
    private static volatile boolean barTouchHooked = false;
    private static volatile boolean expWaveScrubbing = false;
    private static volatile float expWaveScrubFrac = -1f;
    private static volatile long expWaveLastScrubEndMs = 0L;
    private static volatile float expWaveDisplayFrac = -1f;
    private static volatile float expWaveMorph = 0f;
    private static volatile float expWaveLift = 0f;
    private static volatile float expWavePhase = 0f;
    private static volatile long expWaveLastFrameMs = 0L;
    private static volatile float expWaveStartX = 0f;
    private static volatile float expWaveEndX = 0f;
    private static volatile float expWaveYCenter = 0f;
    private static volatile String expWaveTrackKey = "";
    private static volatile boolean containerTouchHooked = false;
    private static volatile float lastContainerExpandFrac = 0f;
    private static volatile boolean lastContainerIsMusic = false;
    private static volatile boolean lastContainerPlaying = false;
    private static volatile int lastContainerAccent = 0xFF93C5FD;
    private static volatile int lastContainerAccent2 = 0xFFA78BFA;
    private static Paint expWaveBgPaint = null;
    private static Paint expWaveFgPaint = null;
    private static Path expWavePathObj = null;

    private static Paint getExpWaveThumbPaint() {
        if (expWaveThumbPaint == null) {
            expWaveThumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        }
        return expWaveThumbPaint;
    }

    private static Paint getExpWaveBgPaint() {
        if (expWaveBgPaint == null) {
            expWaveBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            expWaveBgPaint.setStyle(Paint.Style.STROKE);
            expWaveBgPaint.setStrokeCap(Paint.Cap.ROUND);
        }
        return expWaveBgPaint;
    }

    private static Paint getExpWaveFgPaint() {
        if (expWaveFgPaint == null) {
            expWaveFgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            expWaveFgPaint.setStyle(Paint.Style.STROKE);
            expWaveFgPaint.setStrokeCap(Paint.Cap.ROUND);
            expWaveFgPaint.setStrokeJoin(Paint.Join.ROUND);
        }
        return expWaveFgPaint;
    }

    private static Path getExpWavePath() {
        if (expWavePathObj == null) {
            expWavePathObj = new Path();
        }
        return expWavePathObj;
    }

    private static void stripExpandedCardOpaqueBg(View v, boolean strip, float pillW, float pillH, int depth) {
        if (v == null || depth > 8) return;
        if (depth > 0) {
            int vw = v.getWidth();
            int vh = v.getHeight();
            boolean isFullCardLayer = vw >= pillW * 0.65f && vh >= pillH * 0.45f;
            if (isFullCardLayer) {
                if (v instanceof ViewGroup) {
                    if (strip) {
                        Drawable bg = v.getBackground();
                        if (bg != null) {
                            if (v.getTag(TAG_LG_ORIG_BG) == null) {
                                v.setTag(TAG_LG_ORIG_BG, bg);
                            }
                            v.setBackground(null);
                        }
                    } else {
                        Object orig = v.getTag(TAG_LG_ORIG_BG);
                        if (orig instanceof Drawable) {
                            v.setBackground((Drawable) orig);
                            v.setTag(TAG_LG_ORIG_BG, null);
                        }
                    }
                } else if (!(v instanceof TextView) && !(v instanceof ProgressBar)) {
                    // Full-card backdrop View / ImageView (e.g. Vivo music card dark gradient/blur cover)
                    if (strip) {
                        if (v.getAlpha() > 0.01f) {
                            if (v.getTag(TAG_LG_ORIG_ALPHA) == null) {
                                v.setTag(TAG_LG_ORIG_ALPHA, v.getAlpha());
                            }
                            v.setAlpha(0f);
                        }
                    } else {
                        Object origA = v.getTag(TAG_LG_ORIG_ALPHA);
                        if (origA instanceof Float) {
                            v.setAlpha((Float) origA);
                            v.setTag(TAG_LG_ORIG_ALPHA, null);
                        }
                    }
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int n = vg.getChildCount();
            for (int i = 0; i < n; i++) {
                stripExpandedCardOpaqueBg(vg.getChildAt(i), strip, pillW, pillH, depth + 1);
            }
        }
    }

    private static volatile boolean lgTouchActive = false;
    private static volatile float lgTouchDownX = 0f;
    private static volatile float lgTouchDownY = 0f;
    private static volatile float lgTouchLocalX = 0f;
    private static volatile float lgTouchLocalY = 0f;
    private static volatile float lgTouchDx = 0f;
    private static volatile float lgTouchDy = 0f;
    private static volatile long lgAuraStartMs = 0L;
    private static volatile long lgTouchDownMs = 0L;
    private static volatile long lgTouchLastEvMs = 0L;
    private static volatile boolean lgTouchFromRoot = false;
    private static volatile long lgLastTouchEventTime = -1L;
    private static volatile int lgLastTouchAction = -1;
    private static final int[] lgTouchLoc = new int[2];

    private static void handleIslandTouch(View container, android.view.MotionEvent ev, boolean fromRoot) {
        if (container == null || ev == null) return;
        if (!HookPrefs.lgPhysics && !HookPrefs.lgAuraGlow) return;
        int act = ev.getActionMasked();
        long evTime = ev.getEventTime();
        if (evTime == lgLastTouchEventTime && act == lgLastTouchAction) return;
        long evNow = SystemClock.uptimeMillis();
        container.getLocationOnScreen(lgTouchLoc);
        float lx = ev.getRawX() - lgTouchLoc[0];
        float ly = ev.getRawY() - lgTouchLoc[1];
        if (act == android.view.MotionEvent.ACTION_DOWN) {
            if (fromRoot) {
                float slop = 24f * container.getResources().getDisplayMetrics().density;
                if (lx < -slop || lx > container.getWidth() + slop || ly < -slop || ly > container.getHeight() + slop) {
                    return;
                }
            }
            lgLastTouchEventTime = evTime;
            lgLastTouchAction = act;
            lgTouchActive = true;
            lgTouchFromRoot = fromRoot;
            lgTouchDownMs = evNow;
            lgTouchLastEvMs = evNow;
            lgAuraStartMs = evNow;
            lgTouchDownX = ev.getRawX();
            lgTouchDownY = ev.getRawY();
            lgTouchLocalX = lx;
            lgTouchLocalY = ly;
            lgTouchDx = 0f;
            lgTouchDy = 0f;
            container.postInvalidateOnAnimation();
        } else if (act == android.view.MotionEvent.ACTION_MOVE && lgTouchActive) {
            lgLastTouchEventTime = evTime;
            lgLastTouchAction = act;
            lgTouchLastEvMs = evNow;
            lgTouchLocalX = lx;
            lgTouchLocalY = ly;
            lgTouchDx = ev.getRawX() - lgTouchDownX;
            lgTouchDy = ev.getRawY() - lgTouchDownY;
            container.postInvalidateOnAnimation();
        } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
            // Ignore child-level ACTION_CANCEL while finger is still physically held on window root
            if (act == android.view.MotionEvent.ACTION_CANCEL && !fromRoot && lgTouchFromRoot) return;
            lgLastTouchEventTime = evTime;
            lgLastTouchAction = act;
            lgTouchActive = false;
            lgTouchFromRoot = false;
            lgTouchLastEvMs = evNow;
            lgTouchDx = 0f;
            lgTouchDy = 0f;
            container.postInvalidateOnAnimation();
        }
    }

    private static int liftAuraColor(int col) {
        float[] hsv = new float[3];
        Color.colorToHSV(col, hsv);
        hsv[1] = Math.max(0.42f, Math.min(0.82f, hsv[1]));
        hsv[2] = Math.max(0.94f, hsv[2]);
        return Color.HSVToColor(255, hsv);
    }

    private static void ensureContainerDispatchHook(View container) {
        if (container != null) {
            View cur = activeIslandContainerRef != null ? activeIslandContainerRef.get() : null;
            if (cur != container) {
                activeIslandContainerRef = new java.lang.ref.WeakReference<>(container);
            }
        }
        if (viewGroupDispatchHooked) return;
        viewGroupDispatchHooked = true;
        try {
            XposedHelpers.findAndHookMethod(ViewGroup.class, "dispatchDraw", Canvas.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        java.lang.ref.WeakReference<View> ref = activeIslandContainerRef;
                        if (ref == null || param.thisObject != ref.get()) return;
                        View c = (View) param.thisObject;
                        Canvas canvas = (Canvas) param.args[0];
                        if (canvas == null) return;
                        float density = c.getResources().getDisplayMetrics().density;
                        Context ctx = c.getContext();
                        drawUniversalExpandedWave(
                                c, canvas, ctx,
                                lastContainerExpandFrac,
                                lastContainerIsMusic,
                                lastContainerPlaying,
                                lastContainerAccent,
                                lastContainerAccent2,
                                density,
                                getExpWaveBgPaint(),
                                getExpWaveFgPaint(),
                                getExpWavePath());
                    } catch (Throwable ignored) {}
                }
            });
            XC_MethodHook touchHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        java.lang.ref.WeakReference<View> ref = activeIslandContainerRef;
                        View c = ref != null ? ref.get() : null;
                        if (c == null) return;
                        View root = c.getRootView();
                        boolean isRoot = (root != null && param.thisObject == root);
                        if (!isRoot && param.thisObject != c) return;
                        handleIslandTouch(c, (android.view.MotionEvent) param.args[0], isRoot);
                    } catch (Throwable ignored) {}
                }
            };
            XposedHelpers.findAndHookMethod(ViewGroup.class, "dispatchTouchEvent", android.view.MotionEvent.class, touchHook);
            XposedHelpers.findAndHookMethod(View.class, "dispatchTouchEvent", android.view.MotionEvent.class, touchHook);
        } catch (Throwable t) {
            viewGroupDispatchHooked = false;
            XposedBridge.log(TAG + "dispatchDraw hook: " + t);
        }
    }

    private static float readBarFraction(View barView) {
        if (barView == null) return -1f;
        if (barView instanceof ProgressBar) {
            ProgressBar pb = (ProgressBar) barView;
            if (pb.getMax() > 0) return (float) pb.getProgress() / (float) pb.getMax();
        }
        try {
            Object maxObj = XposedHelpers.callMethod(barView, "getMax");
            Object progObj = XposedHelpers.callMethod(barView, "getProgress");
            if (maxObj instanceof Number && progObj instanceof Number) {
                float mx = ((Number) maxObj).floatValue();
                if (mx > 0f) return ((Number) progObj).floatValue() / mx;
            }
        } catch (Throwable ignored) {}
        return -1f;
    }

    private static void ensureBarTouchHook(View barView) {
        if (barView == null) return;
        View cur = activeExpBarViewRef != null ? activeExpBarViewRef.get() : null;
        if (cur != barView) {
            activeExpBarViewRef = new java.lang.ref.WeakReference<>(barView);
        }
        Class<?> targetCls = barView.getClass();
        while (targetCls != null && targetCls != Object.class) {
            try {
                targetCls.getDeclaredMethod("onTouchEvent", MotionEvent.class);
                break;
            } catch (NoSuchMethodException e) {
                targetCls = targetCls.getSuperclass();
            }
        }
        if (targetCls == null || targetCls == Object.class) return;
        if (!hookedBarTouchClasses.add(targetCls)) return;

        try {
            XposedHelpers.findAndHookMethod(targetCls, "onTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        java.lang.ref.WeakReference<View> bref = activeExpBarViewRef;
                        View bv = bref != null ? bref.get() : null;
                        if (bv == null || param.thisObject != bv) return;
                        if (!HookPrefs.pixelWaveExpanded || !lastContainerIsMusic || lastContainerExpandFrac < 0.65f) {
                            expWaveScrubbing = false;
                            return;
                        }
                        MotionEvent ev = (MotionEvent) param.args[0];
                        if (ev == null) return;
                        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                            float d = bv.getResources().getDisplayMetrics().density;
                            float tx = ev.getX();
                            float ty = ev.getY();
                            int bw = bv.getWidth();
                            int bh = bv.getHeight();
                            if (bw <= 0 || bh <= 0
                                    || tx < -4f * d || tx > bw + 4f * d
                                    || Math.abs(ty - bh * 0.5f) > 13f * d) {
                                expWaveScrubbing = false;
                                param.setResult(Boolean.FALSE);
                            }
                        }
                    } catch (Throwable ignored) {}
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        java.lang.ref.WeakReference<View> bref = activeExpBarViewRef;
                        View bv = bref != null ? bref.get() : null;
                        if (bv == null || param.thisObject != bv) return;
                        if (!HookPrefs.pixelWaveExpanded || !lastContainerIsMusic || lastContainerExpandFrac < 0.65f) {
                            expWaveScrubbing = false;
                            return;
                        }
                        MotionEvent ev = (MotionEvent) param.args[0];
                        if (ev == null) return;
                        int act = ev.getActionMasked();
                        boolean consumed = Boolean.TRUE.equals(param.getResult());
                        float touchF = -1f;
                        int bw = bv.getWidth();
                        if (bw > 0) {
                            float usableW = Math.max(1f, bw - bv.getPaddingLeft() - bv.getPaddingRight());
                            touchF = Math.max(0f, Math.min(1f, (ev.getX() - bv.getPaddingLeft()) / usableW));
                        }
                        if (act == MotionEvent.ACTION_DOWN) {
                            if (consumed) {
                                expWaveScrubbing = true;
                                float f = (touchF >= 0f) ? touchF : readBarFraction(bv);
                                if (f >= 0f) expWaveScrubFrac = f;
                                View c = activeIslandContainerRef != null ? activeIslandContainerRef.get() : null;
                                if (c != null) c.postInvalidateOnAnimation();
                            } else {
                                expWaveScrubbing = false;
                            }
                        } else if (act == MotionEvent.ACTION_MOVE) {
                            if (expWaveScrubbing && consumed) {
                                float f = (touchF >= 0f) ? touchF : readBarFraction(bv);
                                if (f >= 0f) expWaveScrubFrac = f;
                                View c = activeIslandContainerRef != null ? activeIslandContainerRef.get() : null;
                                if (c != null) c.postInvalidateOnAnimation();
                            }
                        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                            if (expWaveScrubbing) {
                                if (act == MotionEvent.ACTION_UP) {
                                    float f = (touchF >= 0f) ? touchF : readBarFraction(bv);
                                    if (f >= 0f) expWaveScrubFrac = f;
                                    expWaveLastScrubEndMs = SystemClock.uptimeMillis();
                                } else {
                                    expWaveLastScrubEndMs = 0L;
                                }
                                expWaveScrubbing = false;
                                View c = activeIslandContainerRef != null ? activeIslandContainerRef.get() : null;
                                if (c != null) c.postInvalidateOnAnimation();
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            hookedBarTouchClasses.remove(targetCls);
            XposedBridge.log(TAG + "barTouchHook: " + t);
        }
    }
    private static volatile String lastAppliedLyric = "";
    private static volatile int torchMaxLevel = 1;
    private static volatile int torchCurLevel = 1;

    private static volatile boolean isCharging = false;
    private static volatile float batteryLevel = 0f;
    private static volatile float volumeFrac = 0f;
    private static volatile long volumePopupUntilMs = 0L;
    private static volatile boolean torchActive = false;
    private static volatile String lastTorchCamId = null;
    private static volatile boolean chargeIslandShown = false;
    private static volatile int lastChargeIslandPct = -1;
    private static volatile boolean wasExpandedState = false;
    private static volatile String lastOtpCopied = "";
    private static volatile long lastOtpCopiedMs = 0L;
    private static volatile long lastWaveBeatMs = 0L;
    private static volatile long lastBassFeedMs = 0L;
    private static volatile long lastBeatHitMs = 0L;
    private static volatile float prevNormBass = 0f;
    private static volatile float bassPeakTrack = 0.25f;
    private static volatile float bassFluxMean = 0.05f;
    private static volatile long lastVisualizerActiveMs = 0L;
    private static volatile long visualizerRetryAfterMs = 0L;
    private static volatile Visualizer audioVisualizer = null;

    private static final Pattern OTP_KW_PATTERN = Pattern.compile(
            "(?i)(?:код|code|otp|pin|парол|подтвержд|verif|sms|login|вход)[^0-9]{0,45}(\\d{4,8})");
    private static final Pattern OTP_NUM_PATTERN = Pattern.compile("\\b(\\d{4,6})\\b");

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        activeInstance = this;
        android.util.Log.i("OIB_SUPERX", "HLP pkg=" + lpparam.packageName + " proc=" + android.app.Application.getProcessName());
        MediaCardBeautifier.install(lpparam.classLoader, lpparam.packageName);
        if ("com.bbk.launcher2".equals(lpparam.packageName)) {
            NeOrbitHooks.installLauncherLiveGlass(lpparam.classLoader);
            return;
        }
        if ("com.vivo.musicwidgetmix".equals(lpparam.packageName)) {
            hookExpandedCoverAndSeekBar(lpparam.classLoader);
            hookMusicWidgetMix(lpparam.classLoader);
            NeOrbitHooks.installMusicUnlockAndLikes(lpparam.classLoader);
            return;
        }
        if ("com.android.systemui".equals(lpparam.packageName)) {
            hookSystemUiPluginLoader(lpparam.classLoader);
            hookSystemUiClipboardBridge(lpparam.classLoader);
            NeOrbitHooks.installStatusBarClock(lpparam.classLoader);
            NeOrbitHooks.installShadeBlur();
        }
        if ("com.vivo.systemuiplugin".equals(lpparam.packageName)) {
            hookIslandServiceProxy(lpparam.classLoader);
        }
        if (!"com.vivo.systemuiplugin".equals(lpparam.packageName)
                && !"com.android.systemui".equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        hookCoverFlip(cl);
        hookExpandedCoverAndSeekBar(cl);
        hookCoverRing(cl);
        hookContainerDrawing(cl);
        hookSwipeHelper(cl);
        hookMarquee(cl);
        hookIconDimming(cl);
        hookOtpNotification(cl);
        hookTextAndLyrics(cl);
        hookSuperXWhitelist(cl);
        hookSystemUiStartup(cl);
        VolumeSliderAnimator.install(cl);
        NeOrbitHooks.installShadeBlur();
        NeOrbitHooks.installPowerMenu(cl);
        NeOrbitHooks.installSuperXEvents(cl);
    }

    private void hookSystemUiStartup(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(android.app.Application.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.thisObject instanceof Context) {
                            Context appCtx = (Context) param.thisObject;
                            HookPrefs.ensureInit(appCtx);
                            ensureSystemReceivers(appCtx);
                            VolumeBoostEngine.ensureInit(appCtx);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private static boolean isOurSuperXPackage(String pkg) {
        return "com.vivo.systemuiplugin".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.custom.originislandbeautifier".equals(pkg);
    }

    private static boolean isOurSuperXCall(Object[] args) {
        if (args == null) return false;
        for (Object a : args) {
            if (a == null) continue;
            if (a instanceof String) {
                if (isOurSuperXPackage((String) a)) return true;
            } else if (a instanceof android.service.notification.StatusBarNotification) {
                android.service.notification.StatusBarNotification sbn =
                        (android.service.notification.StatusBarNotification) a;
                if (NativeIslandHelper.getCachedExtras(sbn.getId()) != null) return true;
                if (isOurSuperXPackage(sbn.getPackageName())) return true;
                android.app.Notification n = sbn.getNotification();
                if (n != null && n.extras != null
                        && n.extras.getBoolean(NativeIslandHelper.EXTRA_OIB_MARKER, false)) {
                    return true;
                }
            } else if (a instanceof android.app.Notification) {
                android.app.Notification n = (android.app.Notification) a;
                if (n.extras != null && n.extras.getBoolean(NativeIslandHelper.EXTRA_OIB_MARKER, false)) {
                    return true;
                }
            } else if (a instanceof android.os.Bundle) {
                if (((android.os.Bundle) a).getBoolean(NativeIslandHelper.EXTRA_OIB_MARKER, false)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static volatile XposedEntry activeInstance = null;
    private static final java.util.Set<ClassLoader> hookedMixClassLoaders =
            java.util.Collections.synchronizedSet(new java.util.HashSet<ClassLoader>());
    private static volatile Object liveSuperXListener = null;
    private static volatile Object liveSuperXController = null;
    private static volatile ClassLoader islandClassLoader = null;
    private static volatile Object lastRankingMap = null;
    private static volatile Object lastRealIslandBean = null;
    private static volatile boolean superXBeanLogged = false;
    private static volatile java.lang.ref.WeakReference<android.view.ViewGroup> activeOibCardContainer = null;
    private static volatile String activeOibCardId = null;
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> ACTIVE_OIB_BEANS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Integer> ACTIVE_ISLAND_IDS =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<Integer, Boolean>());

    @SuppressWarnings("deprecation")
    private static android.service.notification.StatusBarNotification buildSyntheticSbn(int id, android.app.Notification notif) {
        return new android.service.notification.StatusBarNotification(
                "com.vivo.systemuiplugin",
                "com.vivo.systemuiplugin",
                id,
                NativeIslandHelper.TAG_SUPERX,
                android.os.Process.myUid(),
                android.os.Process.myPid(),
                0,
                notif,
                android.os.Process.myUserHandle(),
                System.currentTimeMillis()
        );
    }

    private static int getStaticIntSafe(Class<?> cls, String name, int defVal) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return defVal;
        }
    }

    private static android.graphics.drawable.GradientDrawable makePillBg(int color, float radiusPx) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radiusPx);
        return gd;
    }

    private static android.widget.TextView makeCardButton(final Context ctx, String label, int bgColor,
                                                          float dp, android.view.View.OnClickListener onClick) {
        android.widget.TextView btn = new android.widget.TextView(ctx);
        btn.setText(label);
        btn.setTextColor(android.graphics.Color.WHITE);
        btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        btn.setGravity(android.view.Gravity.CENTER);
        btn.setBackground(makePillBg(bgColor, 14f * dp));
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private static void collapseOibCardIfOpen(final ClassLoader cl) {
        if (cl == null) return;
        Runnable r = new Runnable() {
            @Override
            public void run() {
                try {
                    Class<?> dispCls = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandDisplayController", cl);
                    if (dispCls == null) return;
                    Object disp = XposedHelpers.callStaticMethod(dispCls, "getInstance");
                    if (disp == null) return;
                    Object cardIsl = XposedHelpers.callMethod(disp, "getCardIsland");
                    if (cardIsl == null) return;
                    Object cardId = XposedHelpers.callMethod(cardIsl, "getId");
                    if (!(cardId instanceof String) || !((String) cardId).startsWith("oib_island_")) return;
                    String cid = (String) cardId;
                    activeOibCardId = null;
                    activeOibCardContainer = null;
                    Class<?> ctrlCls = XposedHelpers.findClassIfExists("com.vivo.island.SuperXNotificationDataController", cl);
                    int opPost = ctrlCls != null ? getStaticIntSafe(ctrlCls, "SUPER_X_POST", 0) : 0;
                    XposedHelpers.callMethod(disp, "showAtomIsland", opPost, cid);
                } catch (Throwable ignored) {}
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) r.run();
        else new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    private static void populateOibCardView(final android.view.ViewGroup container, Object atomBean, final String beanId) {
        if (container == null || atomBean == null) return;
        final Context ctx = container.getContext();
        if (ctx == null) return;
        activeOibCardContainer = new java.lang.ref.WeakReference<>(container);
        activeOibCardId = beanId;

        final float dp = ctx.getResources().getDisplayMetrics().density;
        android.os.Bundle extras = null;
        android.graphics.drawable.Icon icon = null;
        try {
            Object sbnObj = XposedHelpers.callMethod(atomBean, "getSbn");
            if (sbnObj instanceof android.service.notification.StatusBarNotification) {
                android.app.Notification n = ((android.service.notification.StatusBarNotification) sbnObj).getNotification();
                if (n != null) {
                    extras = n.extras;
                    icon = n.getSmallIcon();
                }
            }
        } catch (Throwable ignored) {}
        if (extras == null) extras = new android.os.Bundle();

        android.os.Bundle baseInfo = extras.getBundle("notification.superx.baseInfos");
        android.os.Bundle cap = extras.getBundle("notification.superx.capsule");
        CharSequence title = baseInfo != null ? baseInfo.getCharSequence("notification.superx.baseInfos.title") : null;
        if (title == null) title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE);
        if (title == null) title = "Origin Island";

        CharSequence content = baseInfo != null ? baseInfo.getCharSequence("notification.superx.baseInfos.content") : null;
        if (content == null) content = extras.getCharSequence(android.app.Notification.EXTRA_TEXT);
        if (content == null) content = "";

        CharSequence badgeText = cap != null ? cap.getCharSequence("notification.superx.capsule.content") : null;
        int accent = cap != null ? cap.getInt("notification.superx.capsule.bgColor", 0xFFF59E0B) : 0xFFF59E0B;
        int progressPct = baseInfo != null ? baseInfo.getInt("notification.superx.baseInfos.subProgress", -1) : -1;


        android.widget.LinearLayout root = new android.widget.LinearLayout(ctx);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int padH = Math.round(18f * dp);
        int padV = Math.round(16f * dp);
        root.setPadding(padH, padV, padH, padV);
        root.setTag("OIB_CARD_ROOT");
        root.setBackground(null);

        android.widget.LinearLayout topRow = new android.widget.LinearLayout(ctx);
        topRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        topRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

        if (icon != null) {
            android.widget.ImageView iv = new android.widget.ImageView(ctx);
            iv.setImageIcon(icon);
            int sz = Math.round(44f * dp);
            android.widget.LinearLayout.LayoutParams ivLp = new android.widget.LinearLayout.LayoutParams(sz, sz);
            ivLp.rightMargin = Math.round(12f * dp);
            topRow.addView(iv, ivLp);
        }

        android.widget.LinearLayout textCol = new android.widget.LinearLayout(ctx);
        textCol.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView tvTitle = new android.widget.TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(android.graphics.Color.WHITE);
        tvTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        tvTitle.setMarqueeRepeatLimit(-1);
        tvTitle.setHorizontallyScrolling(true);
        tvTitle.setHorizontalFadingEdgeEnabled(true);
        tvTitle.setFadingEdgeLength(Math.round(14f * dp));
        tvTitle.setSelected(true);
        textCol.addView(tvTitle, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        if (content.length() > 0) {
            android.widget.TextView tvSub = new android.widget.TextView(ctx);
            tvSub.setText(content);
            tvSub.setTextColor(0xB3FFFFFF);
            tvSub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            tvSub.setMarqueeRepeatLimit(-1);
            tvSub.setHorizontallyScrolling(true);
            tvSub.setHorizontalFadingEdgeEnabled(true);
            tvSub.setFadingEdgeLength(Math.round(12f * dp));
            tvSub.setSelected(true);
            android.widget.LinearLayout.LayoutParams subLp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = Math.round(2f * dp);
            textCol.addView(tvSub, subLp);
        }

        boolean showBadge = badgeText != null && badgeText.length() > 0
                && !badgeText.toString().trim().equalsIgnoreCase(title.toString().trim());
        android.widget.LinearLayout.LayoutParams colLp = new android.widget.LinearLayout.LayoutParams(
                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (showBadge) colLp.rightMargin = Math.round(10f * dp);
        topRow.addView(textCol, colLp);

        if (showBadge) {
            android.widget.TextView tvBadge = new android.widget.TextView(ctx);
            tvBadge.setText(badgeText);
            tvBadge.setTextColor(accent);
            tvBadge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            tvBadge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            int bpH = Math.round(10f * dp);
            int bpV = Math.round(4f * dp);
            tvBadge.setPadding(bpH, bpV, bpH, bpV);
            tvBadge.setBackground(makePillBg((accent & 0x00FFFFFF) | 0x26000000, 12f * dp));
            topRow.addView(tvBadge);
        }

        root.addView(topRow, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        if (progressPct >= 0) {
            final int clamped = Math.max(0, Math.min(100, progressPct));
            final boolean isVol = "oib_island_88403".equals(beanId);
            final int fillColor = isVol ? 0xFFFFFFFF : accent;
            final int trackColor = isVol ? 0x33FFFFFF : 0x26FFFFFF;
            final int barH = Math.round((isVol ? 8f : 6f) * dp);
            final float rad = barH * 0.5f;
            final android.widget.LinearLayout barTrack = new android.widget.LinearLayout(ctx);
            barTrack.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            barTrack.setTag("OIB_CARD_BAR");
            barTrack.setBackground(makePillBg(trackColor, rad));
            final android.view.View fill = new android.view.View(ctx);
            fill.setTag("OIB_CARD_BAR");
            fill.setBackground(makePillBg(fillColor, rad));
            final android.view.View rest = new android.view.View(ctx);
            rest.setTag("OIB_CARD_BAR");
            Float prevObj = LAST_BAR_PCT.get(beanId);
            float startPct = (prevObj != null && Math.abs(prevObj - clamped) > 0.5f) ? prevObj : clamped;
            LAST_BAR_PCT.put(beanId, (float) clamped);
            final android.widget.LinearLayout.LayoutParams fillLp = new android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1f, startPct));
            final android.widget.LinearLayout.LayoutParams restLp = new android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.max(0f, 100f - startPct));
            barTrack.addView(fill, fillLp);
            barTrack.addView(rest, restLp);
            if (Math.abs(startPct - clamped) > 0.5f) {
                ValueAnimator va = ValueAnimator.ofFloat(startPct, (float) clamped);
                va.setDuration(190L);
                va.setInterpolator(new DecelerateInterpolator(1.6f));
                va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator anim) {
                        float v = (Float) anim.getAnimatedValue();
                        fillLp.weight = Math.max(1f, v);
                        restLp.weight = Math.max(0f, 100f - v);
                        fill.setLayoutParams(fillLp);
                        rest.setLayoutParams(restLp);
                    }
                });
                va.start();
            }
            android.widget.LinearLayout.LayoutParams barLp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, barH);
            barLp.topMargin = Math.round(14f * dp);
            root.addView(barTrack, barLp);
        }

        android.widget.LinearLayout btnRow = null;
        int btnH = Math.round(38f * dp);
        int gap = Math.round(8f * dp);
        if ("oib_island_88401".equals(beanId)) {
            btnRow = new android.widget.LinearLayout(ctx);
            btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            if (torchMaxLevel > 1) {
                android.widget.TextView bDec = makeCardButton(ctx, "−", 0xFF2B303A, dp, new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        ctx.sendBroadcast(new Intent(NativeIslandHelper.ACTION_TORCH_DEC).setPackage(ctx.getPackageName()));
                    }
                });
                android.widget.TextView bInc = makeCardButton(ctx, "+", 0xFF2B303A, dp, new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        ctx.sendBroadcast(new Intent(NativeIslandHelper.ACTION_TORCH_INC).setPackage(ctx.getPackageName()));
                    }
                });
                android.widget.LinearLayout.LayoutParams lp1 = new android.widget.LinearLayout.LayoutParams(0, btnH, 1f);
                lp1.rightMargin = gap;
                android.widget.LinearLayout.LayoutParams lp2 = new android.widget.LinearLayout.LayoutParams(0, btnH, 1f);
                lp2.rightMargin = gap;
                btnRow.addView(bDec, lp1);
                btnRow.addView(bInc, lp2);
            }
            android.widget.TextView bOff = makeCardButton(ctx, "Выкл", 0xFFDC2626, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    ctx.sendBroadcast(new Intent(NativeIslandHelper.ACTION_TORCH_OFF).setPackage(ctx.getPackageName()));
                }
            });
            btnRow.addView(bOff, new android.widget.LinearLayout.LayoutParams(0, btnH, 1.3f));
        } else if ("oib_island_88403".equals(beanId)) {
            btnRow = new android.widget.LinearLayout(ctx);
            btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            android.widget.TextView bDown = makeCardButton(ctx, "−", 0xFF2B303A, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, 0);
                }
            });
            android.widget.TextView bUp = makeCardButton(ctx, "+", 0xFF2B303A, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, 0);
                }
            });
            android.widget.TextView bMute = makeCardButton(ctx, "Без звука", 0xFF334155, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, 0);
                }
            });
            android.widget.LinearLayout.LayoutParams lp1 = new android.widget.LinearLayout.LayoutParams(0, btnH, 1f);
            lp1.rightMargin = gap;
            android.widget.LinearLayout.LayoutParams lp2 = new android.widget.LinearLayout.LayoutParams(0, btnH, 1f);
            lp2.rightMargin = gap;
            android.widget.LinearLayout.LayoutParams lp3 = new android.widget.LinearLayout.LayoutParams(0, btnH, 1.4f);
            btnRow.addView(bDown, lp1);
            btnRow.addView(bUp, lp2);
            btnRow.addView(bMute, lp3);
        } else if ("oib_island_88404".equals(beanId)) {
            final String otpCode = badgeText != null ? badgeText.toString() : "";
            btnRow = new android.widget.LinearLayout(ctx);
            btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            android.widget.TextView bCopy = makeCardButton(ctx, "Скопировать код", 0xFF10B981, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    Intent ci = new Intent(NativeIslandHelper.ACTION_COPY_OTP).setPackage(ctx.getPackageName());
                    ci.putExtra("otp_code", otpCode);
                    ctx.sendBroadcast(ci);
                }
            });
            btnRow.addView(bCopy, new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, btnH));
        } else if ("oib_island_88406".equals(beanId)) {
            final String clipUrl = extras.getString("oib.clip_url", null);
            btnRow = new android.widget.LinearLayout(ctx);
            btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            if (clipUrl != null && !clipUrl.isEmpty()) {
                android.widget.TextView bOpen = makeCardButton(ctx, "Открыть", 0xFF0284C7, dp, new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        Intent oi = new Intent(NativeIslandHelper.ACTION_CLIP_OPEN).setPackage(ctx.getPackageName());
                        oi.putExtra("clip_url", clipUrl);
                        ctx.sendBroadcast(oi);
                    }
                });
                android.widget.LinearLayout.LayoutParams lpOpen = new android.widget.LinearLayout.LayoutParams(0, btnH, 1.2f);
                lpOpen.rightMargin = gap;
                btnRow.addView(bOpen, lpOpen);
            }
            android.widget.TextView bClear = makeCardButton(ctx, "Очистить буфер", 0xFF334155, dp, new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    ctx.sendBroadcast(new Intent(NativeIslandHelper.ACTION_CLIP_CLEAR).setPackage(ctx.getPackageName()));
                }
            });
            btnRow.addView(bClear, new android.widget.LinearLayout.LayoutParams(0, btnH, 1f));
        }

        if (btnRow != null) {
            android.widget.LinearLayout.LayoutParams rLp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = Math.round(14f * dp);
            root.addView(btnRow, rLp);
        }

        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(Math.round(360f * dp), Math.max(Math.round(300f * dp), screenW - Math.round(24f * dp)));
        root.setMinimumWidth(cardW);
        root.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        try {
            XposedHelpers.callMethod(container, "setContentView", root);
            android.util.Log.i("OIB_SUPERX", "Card populated via setContentView id=" + beanId + " w=" + cardW);
        } catch (Throwable t) {
            android.util.Log.w("OIB_SUPERX", "setContentView fallback id=" + beanId + ": " + t);
            container.removeAllViews();
            container.addView(root, new android.widget.FrameLayout.LayoutParams(
                    cardW, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static Object buildAtomIslandsBean(ClassLoader cl, Class<?> dispCls, int id, String beanId,
                                                android.app.Notification notif) throws Throwable {
        Class<?> builderCls = XposedHelpers.findClass("com.vivo.island.data.AtomIslandsBean$Builder", cl);
        Object b = builderCls.getDeclaredConstructor().newInstance();

        android.os.Bundle extras = notif != null && notif.extras != null ? notif.extras : new android.os.Bundle();
        android.os.Bundle cap = extras.getBundle("notification.superx.capsule");
        CharSequence capText = cap != null ? cap.getCharSequence("notification.superx.capsule.content") : null;
        if (capText == null || capText.length() == 0) {
            capText = extras.getCharSequence(android.app.Notification.EXTRA_TITLE);
        }
        if (capText == null) capText = "";

        android.graphics.drawable.Icon icon = notif != null ? notif.getSmallIcon() : null;
        if (icon == null && cap != null) {
            Object p = cap.getParcelable("notification.superx.capsule.icon");
            if (p instanceof android.graphics.drawable.Icon) icon = (android.graphics.drawable.Icon) p;
        }

        int leftTpl = getStaticIntSafe(dispCls, "MAIN_LAND_LEFT_TEMPLATE_IMAGE_ONLY", 101);
        int rightTpl = getStaticIntSafe(dispCls, "MAIN_LAND_RIGHT_TEMPLATE_TEXT_ONLY", 2);
        int clickMode = getStaticIntSafe(dispCls, "ISLAND_CLICK_SHOW_CARD", 1);

        boolean ongoing = notif != null && (notif.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0;
        int showTimeSec = cap != null ? cap.getInt("notification.superx.capsule.showTime", ongoing ? -1 : 5) : (ongoing ? -1 : 5);
        long durMs = ongoing ? 86400000L : (showTimeSec > 0 ? showTimeSec * 1000L : 5000L);
        int showTimeVal = ongoing ? Integer.MAX_VALUE : (int) durMs;
        long absTimeout = System.currentTimeMillis() + durMs;
        String scene = extras.getString("notification.superx.scene", "oib_" + id);
        int bgColor = cap != null ? cap.getInt("notification.superx.capsule.bgColor", 0x33FFFFFF) : 0x33FFFFFF;

        XposedHelpers.callMethod(b, "buildId", beanId);
        XposedHelpers.callMethod(b, "buildNotificationId", beanId);
        XposedHelpers.callMethod(b, "buildAtomIslandsType", 2);
        XposedHelpers.callMethod(b, "buildBusinessFeature", "BUSINESS_PERSIST_PROCESS");
        XposedHelpers.callMethod(b, "buildBusinessKey", "OIB_" + id);
        XposedHelpers.callMethod(b, "buildSuperXBusinessKey", "OIB_" + id);
        XposedHelpers.callMethod(b, "buildScene", scene);
        XposedHelpers.callMethod(b, "buildTriggerScene", scene);
        XposedHelpers.callMethod(b, "buildSourcePackage", "com.vivo.systemuiplugin");
        XposedHelpers.callMethod(b, "buildSystemApp", true);
        XposedHelpers.callMethod(b, "buildLeftTemplate", leftTpl);
        if (icon != null) XposedHelpers.callMethod(b, "buildLeftIcon", icon);
        XposedHelpers.callMethod(b, "buildLeftGeneratingStatus", 0);
        XposedHelpers.callMethod(b, "buildRightTemplate", rightTpl);
        XposedHelpers.callMethod(b, "buildRightContent", capText);
        XposedHelpers.callMethod(b, "buildRightCapsuleColor", bgColor);
        XposedHelpers.callMethod(b, "buildPlayPAG", false);
        XposedHelpers.callMethod(b, "buildPriority", 5);
        XposedHelpers.callMethod(b, "buildTempPriority", -1);
        XposedHelpers.callMethod(b, "buildNewNode", 0);
        XposedHelpers.callMethod(b, "buildOngoing", ongoing);
        XposedHelpers.callMethod(b, "buildPermanent", false);
        XposedHelpers.callMethod(b, "buildForceShow", false);
        XposedHelpers.callMethod(b, "buildSupportKeyguardShowing", true);
        XposedHelpers.callMethod(b, "buildClipToOutline", true);
        XposedHelpers.callMethod(b, "buildScrollRemove", true);
        XposedHelpers.callMethod(b, "buildSupportNewNode", true);
        XposedHelpers.callMethod(b, "buildTempInterruption", 0);
        XposedHelpers.callMethod(b, "buildTemplateCard", 1);
        XposedHelpers.callMethod(b, "buildDismissCard", true);
        XposedHelpers.callMethod(b, "buildShowTime", showTimeVal);
        XposedHelpers.callMethod(b, "buildTimeout", absTimeout);
        XposedHelpers.callMethod(b, "buildTimestamp", 0L);
        XposedHelpers.callMethod(b, "buildUserId", 0);
        XposedHelpers.callMethod(b, "buildIslandClick", clickMode);
        Object loader = null;
        try {
            Class<?> recvCls = XposedHelpers.findClass("com.vivo.island.data.AtomIslandsDataReceiver", cl);
            Object recv = XposedHelpers.callStaticMethod(recvCls, "getInstance");
            if (recv != null) {
                for (String gm : new String[]{"getNewSuperXLoader", "getSuperXLoader", "getSystemIconLoader"}) {
                    try {
                        loader = XposedHelpers.callMethod(recv, gm);
                        if (loader != null) break;
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        if (loader != null) {
            XposedHelpers.callMethod(b, "buildBusinessLoader", loader);
        }
        try {
            java.lang.reflect.Field fSxn = builderCls.getDeclaredField("superXNotification");
            fSxn.setAccessible(true);
            if (fSxn.getType() == boolean.class) fSxn.setBoolean(b, true);
        } catch (Throwable ignored) {}

        if (notif != null) {
            XposedHelpers.callMethod(b, "buildSbn", buildSyntheticSbn(id, notif));
        }
        // Leave clickIslandResp unset so tapping opens our native card.
        return b;
    }

    @SuppressWarnings("unchecked")
    private static final java.util.concurrent.atomic.AtomicBoolean islandProxyHooked = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile Object liveIslandServiceProxy = null;
    private static volatile boolean islandBindReceiverRegistered = false;

    private static Object getStaticFieldObjSafe(Class<?> cls, String name) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (Throwable ignored) { return null; }
    }

    private static void ensureProxyBound(final Object proxy, final String reason) {
        if (proxy == null) return;
        try {
            Object ab = XposedHelpers.callMethod(proxy, "getMBindSuccess");
            boolean bound = (ab instanceof java.util.concurrent.atomic.AtomicBoolean)
                    && ((java.util.concurrent.atomic.AtomicBoolean) ab).get();
            if (!bound) {
                android.util.Log.i("OIB_SUPERX", "Auto-binding IslandServiceProxy (" + reason + ")");
                XposedHelpers.callMethod(proxy, "bindIslandService");
            }
        } catch (Throwable t) {
            android.util.Log.w("OIB_SUPERX", "ensureProxyBound err (" + reason + "): " + t);
        }
    }

    private static volatile long lastManualLikeMs = 0L;
    private static volatile boolean lastManualLikeState = false;

    private static volatile boolean clipBridgeInstalled = false;

    private static void dumpAutoPatchFromClip(Context ctx, android.content.ClipboardManager cm) {
        if (ctx == null || cm == null) return;
        try {
            android.content.ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence cs = cd.getItemAt(0).coerceToText(ctx);
            if (cs == null) return;
            String text = cs.toString().replace("\uFEFF", "");
            if (!text.trim().startsWith("# OIB_AUTO_PATCH")) return;
            java.io.File dir = ctx.getCacheDir();
            if (dir == null) return;
            if (!dir.exists()) dir.mkdirs();
            java.io.File tmp = new java.io.File(dir, "oib_auto_patch.sh.tmp");
            java.io.File out = new java.io.File(dir, "oib_auto_patch.sh");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            try {
                fos.write(text.getBytes("UTF-8"));
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(out)) {
                java.io.FileOutputStream fos2 = new java.io.FileOutputStream(out);
                try { fos2.write(text.getBytes("UTF-8")); } finally { fos2.close(); }
            }
            android.util.Log.i("OIB_CLIP", "Saved patch to " + out.getAbsolutePath() + " (" + text.length() + " bytes)");
        } catch (Throwable t) {
            android.util.Log.w("OIB_CLIP", "dump error: " + t);
        }
    }

    private static volatile boolean clipListenerRegistered = false;

    private static void ensureClipListener(final Context rawCtx) {
        if (clipListenerRegistered || rawCtx == null) return;
        final Context app = rawCtx.getApplicationContext() != null ? rawCtx.getApplicationContext() : rawCtx;
        if (!"com.android.systemui".equals(app.getPackageName())) return;
        final android.content.ClipboardManager cm =
                (android.content.ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        clipListenerRegistered = true;
        cm.addPrimaryClipChangedListener(new android.content.ClipboardManager.OnPrimaryClipChangedListener() {
            @Override public void onPrimaryClipChanged() {
                dumpAutoPatchFromClip(app, cm);
            }
        });
        android.util.Log.i("OIB_CLIP", "Registered SystemUI ClipboardManager listener");
    }

    private static void hookSystemUiClipboardBridge(ClassLoader cl) {
        if (clipBridgeInstalled) return;
        clipBridgeInstalled = true;
        try {
            Class<?> clCls = XposedHelpers.findClassIfExists("com.android.systemui.clipboardoverlay.ClipboardListener", cl);
            if (clCls != null) {
                XposedBridge.hookAllMethods(clCls, "onPrimaryClipChanged", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object ctxObj = XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (!(ctxObj instanceof Context)) return;
                            Context ctx = (Context) ctxObj;
                            android.content.ClipboardManager cm = null;
                            try {
                                Object cmObj = XposedHelpers.getObjectField(param.thisObject, "mClipboardManagerForUser");
                                if (cmObj instanceof android.content.ClipboardManager) cm = (android.content.ClipboardManager) cmObj;
                            } catch (Throwable ignored) {}
                            if (cm == null) {
                                cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                            }
                            if (cm != null) {
                                dumpAutoPatchFromClip(ctx, cm);
                            }
                        } catch (Throwable t) {
                            android.util.Log.w("OIB_CLIP", "ClipboardListener hook err: " + t);
                        }
                    }
                });
                android.util.Log.i("OIB_CLIP", "Hooked ClipboardListener.onPrimaryClipChanged");
            }
        } catch (Throwable t) {
            android.util.Log.w("OIB_CLIP", "hookSystemUiClipboardBridge err: " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(android.app.Application.class, "onCreate", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Context) {
                        ensureClipListener((Context) param.thisObject);
                    }
                }
            });
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!clipListenerRegistered && param.thisObject instanceof View) {
                        ensureClipListener(((View) param.thisObject).getContext());
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    public static void attachMixPluginClassLoader(ClassLoader pcl) {
        if (pcl == null || !hookedMixClassLoaders.add(pcl)) return;
        XposedEntry inst = activeInstance;
        if (inst == null) return;
        android.util.Log.i("OIB_MIX", "Attaching MusicWidgetMix hooks to plugin ClassLoader: " + pcl);
        try {
            if (inst.expandedSeekDrawHook != null) {
                String[] vivoSeekClasses = new String[]{
                        "com.originui.widget.vgearseekbar.VSeekbarColorEffect",
                        "com.originui.widget.vgearseekbar.VTickProgressBar",
                        "com.vivo.musicwidgetmix.view.nano.MusicWidgetProgressBar"
                };
                for (String vsn : vivoSeekClasses) {
                    Class<?> vsCls = XposedHelpers.findClassIfExists(vsn, pcl);
                    if (vsCls != null) {
                        XposedHelpers.findAndHookMethod(vsCls, "onDraw", Canvas.class, inst.expandedSeekDrawHook);
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            inst.hookMusicWidgetMix(pcl);
        } catch (Throwable ignored) {}
    }

    private static void hookSystemUiPluginLoader(final ClassLoader cl) {
        try {
            hookIslandServiceProxy(cl);
        } catch (Throwable ignored) {}
        try {
            Class<?> loadedApkCls = XposedHelpers.findClass("android.app.LoadedApk", cl);
            XposedHelpers.findAndHookMethod(loadedApkCls, "getClassLoader", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        String pkg = (String) XposedHelpers.getObjectField(param.thisObject, "mPackageName");
                        if ("com.vivo.systemuiplugin".equals(pkg)) {
                            ClassLoader pcl = (ClassLoader) param.getResult();
                            if (pcl != null) {
                                hookIslandServiceProxy(pcl);
                                NeOrbitHooks.installPowerMenu(pcl);
                                NeOrbitHooks.installSuperXEvents(pcl);
                            }
                        } else if ("com.vivo.musicwidgetmix".equals(pkg)) {
                            ClassLoader pcl = (ClassLoader) param.getResult();
                            if (pcl != null) attachMixPluginClassLoader(pcl);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
        try {
            Class<?> mixMgrCls = XposedHelpers.findClassIfExists(
                    "com.vivo.systemui.plugin.VivoMixMusicPluginManager", cl);
            if (mixMgrCls != null) {
                XC_MethodHook mixViewHook = new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object res = param.getResult();
                            if (res != null) {
                                ClassLoader pcl = res.getClass().getClassLoader();
                                if (pcl != null && pcl != cl) {
                                    attachMixPluginClassLoader(pcl);
                                }
                            }
                            Object pluginObj = XposedHelpers.getObjectField(param.thisObject, "vivoMixMusicPlugin");
                            if (pluginObj != null) {
                                ClassLoader pcl2 = pluginObj.getClass().getClassLoader();
                                if (pcl2 != null && pcl2 != cl) {
                                    attachMixPluginClassLoader(pcl2);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                };
                XposedBridge.hookAllMethods(mixMgrCls, "createMixWidget", mixViewHook);
                XposedBridge.hookAllMethods(mixMgrCls, "getMixWidget", mixViewHook);
                XposedBridge.hookAllMethods(mixMgrCls, "addPlugin", mixViewHook);
            }
            Class<?> mixListenerCls = XposedHelpers.findClassIfExists(
                    "com.vivo.systemui.plugin.VivoMixMusicPluginManager$vivoMixMusicPluginListener$1", cl);
            if (mixListenerCls != null) {
                XC_MethodHook loadedHook = new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                                ClassLoader pcl = param.args[0].getClass().getClassLoader();
                                if (pcl != null && pcl != cl) {
                                    attachMixPluginClassLoader(pcl);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                };
                XposedBridge.hookAllMethods(mixListenerCls, "onPluginLoaded", loadedHook);
                XposedBridge.hookAllMethods(mixListenerCls, "onPluginConnected", loadedHook);
            }
            Class<?> notiMixCls = XposedHelpers.findClassIfExists(
                    "com.vivo.systemui.plugin.notification.VivoNotiMixMusicController", cl);
            if (notiMixCls != null) {
                XposedBridge.hookAllMethods(notiMixCls, "mixWidgetPluginLoaded", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args != null && param.args.length > 0 && param.args[0] != null) {
                                ClassLoader pcl = param.args[0].getClass().getClassLoader();
                                if (pcl != null && pcl != cl) {
                                    attachMixPluginClassLoader(pcl);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> pclCls = dalvik.system.PathClassLoader.class;
            XC_MethodHook pclHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object dex = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        if (dex instanceof String) {
                            String ds = (String) dex;
                            if (ds.contains("SystemUIPlugin")) {
                                hookIslandServiceProxy((ClassLoader) param.thisObject);
                            } else if (ds.contains("VivoMusicWidgetMix") || ds.contains("musicwidgetmix") || ds.contains("VivoMusicMixCard") || ds.contains("musicmixcard")) {
                                attachMixPluginClassLoader((ClassLoader) param.thisObject);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            };
            for (java.lang.reflect.Constructor<?> c : dalvik.system.BaseDexClassLoader.class.getDeclaredConstructors()) {
                try { XposedBridge.hookMethod(c, pclHook); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static void hookIslandServiceProxy(final ClassLoader pcl) {
        if (pcl == null) return;
        try {
            if (!"com.android.systemui".equals(android.app.Application.getProcessName())) return;
        } catch (Throwable ignored) {}
        final Class<?> proxyCls = XposedHelpers.findClassIfExists(
                "com.vivo.systemuiplugin.systemui.islands.IslandServiceProxy", pcl);
        if (proxyCls == null) return;
        if (!islandProxyHooked.compareAndSet(false, true)) return;
        android.util.Log.i("OIB_SUPERX", "Hooked IslandServiceProxy in com.android.systemui");
        try {
            Object inst = getStaticFieldObjSafe(proxyCls, "INSTANCE");
            if (inst != null) liveIslandServiceProxy = inst;
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(proxyCls, "init", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    final Object proxy = param.thisObject;
                    liveIslandServiceProxy = proxy;
                    Handler h = new Handler(Looper.getMainLooper());
                    h.postDelayed(new Runnable() {
                        @Override public void run() { ensureProxyBound(proxy, "init+400ms"); }
                    }, 400L);
                    h.postDelayed(new Runnable() {
                        @Override public void run() { ensureProxyBound(proxy, "init+2000ms"); }
                    }, 2000L);
                }
            });
        } catch (Throwable t) {
            android.util.Log.w("OIB_SUPERX", "hook IslandServiceProxy.init err: " + t);
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    if (liveIslandServiceProxy == null) {
                        liveIslandServiceProxy = getStaticFieldObjSafe(proxyCls, "INSTANCE");
                    }
                    ensureProxyBound(liveIslandServiceProxy, "lateHook");
                } catch (Throwable ignored) {}
            }
        }, 1200L);
        if (!islandBindReceiverRegistered) {
            islandBindReceiverRegistered = true;
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() {
                    try {
                        Context appCtx = (Context) Class.forName("android.app.ActivityThread")
                                .getMethod("currentApplication").invoke(null);
                        if (appCtx == null) return;
                        IntentFilter f = new IntentFilter("com.custom.oib.ENSURE_ISLAND_BIND");
                        BroadcastReceiver br = new BroadcastReceiver() {
                            @Override public void onReceive(Context c, Intent i) {
                                try {
                                    if (liveIslandServiceProxy == null) {
                                        liveIslandServiceProxy = getStaticFieldObjSafe(proxyCls, "INSTANCE");
                                    }
                                    ensureProxyBound(liveIslandServiceProxy, "broadcast");
                                } catch (Throwable ignored) {}
                            }
                        };
                        if (Build.VERSION.SDK_INT >= 33) {
                            appCtx.registerReceiver(br, f, Context.RECEIVER_EXPORTED);
                        } else {
                            appCtx.registerReceiver(br, f);
                        }
                    } catch (Throwable t) {
                        android.util.Log.w("OIB_SUPERX", "register ENSURE_ISLAND_BIND err: " + t);
                    }
                }
            }, 500L);
        }
    }

    private static void syncNativeIslandHost(final ClassLoader cl, final int tagId) {
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable sync = new Runnable() {
            @Override
            public void run() {
                try {
                    Class<?> inhCls = XposedHelpers.findClassIfExists("com.vivo.island.utils.IslandNotifyHelper", cl);
                    Object inh = inhCls != null ? XposedHelpers.callStaticMethod(inhCls, "getInstance") : null;
                    if (inh != null) {
                        Object islListener = null;
                        try { islListener = XposedHelpers.callMethod(inh, "getIslandServiceListener"); } catch (Throwable ignored) {}
                        if (islListener == null && tagId > 0) {
                            try {
                                Context appCtx = (Context) Class.forName("android.app.ActivityThread")
                                        .getMethod("currentApplication").invoke(null);
                                if (appCtx != null) {
                                    appCtx.sendBroadcast(new Intent("com.custom.oib.ENSURE_ISLAND_BIND"));
                                    android.util.Log.i("OIB_SUPERX", "Requested ENSURE_ISLAND_BIND from SystemUI");
                                }
                            } catch (Throwable ignored) {}
                        }
                        XposedHelpers.callMethod(inh, "doStatusBarAvoidanceForIsland");
                    }
                    Class<?> trmCls = XposedHelpers.findClassIfExists("com.vivo.island.IslandTouchableRegionManager", cl);
                    Object trm = trmCls != null ? XposedHelpers.callStaticMethod(trmCls, "getInstance") : null;
                    if (trm != null) {
                        XposedHelpers.callMethod(trm, "updateTouchableRegion", true);
                        XposedHelpers.callMethod(trm, "notifyIslandTouchableRegionToHost");
                    }
                    if (tagId > 0 && inh != null && trm != null) {
                        Object reg = XposedHelpers.getObjectField(trm, "mTouchableRegion");
                        Object curRect = XposedHelpers.callMethod(inh, "getCurrentIslandRegion");
                        android.util.Log.i("OIB_SUPERX", "Sync id=" + tagId
                                + " mStart=" + XposedHelpers.getFloatField(inh, "marginStart")
                                + " mEnd=" + XposedHelpers.getFloatField(inh, "marginEnd")
                                + " baseSt=" + XposedHelpers.getIntField(inh, "mIslandBaseState")
                                + " rect=" + curRect
                                + " islSt=" + XposedHelpers.getIntField(trm, "mIslandState")
                                + " onlyCap=" + XposedHelpers.callMethod(trm, "isOnlyCapsuleSizeTouched")
                                + " adj=" + XposedHelpers.getBooleanField(trm, "mShouldAdjustInsets")
                                + " tr=" + reg);
                    }
                } catch (Throwable t) {
                    android.util.Log.w("OIB_SUPERX", "syncNativeIslandHost err: " + t);
                }
            }
        };
        h.postDelayed(sync, 150L);
        h.postDelayed(sync, 500L);
    }

    private static boolean dispatchIslandBean(final int id, final android.app.Notification notif, final boolean isRemove) {
        final ClassLoader cl = islandClassLoader != null
                ? islandClassLoader
                : (liveSuperXController != null ? liveSuperXController.getClass().getClassLoader() : null);
        if (cl == null) {
            return false;
        }
        Runnable r = new Runnable() {
            @Override
            public void run() {
                try {
                    Class<?> dispCls = XposedHelpers.findClass("com.vivo.island.data.AtomIslandDisplayController", cl);
                    Object disp = XposedHelpers.callStaticMethod(dispCls, "getInstance");
                    Class<?> recvCls = XposedHelpers.findClass("com.vivo.island.data.AtomIslandsDataReceiver", cl);
                    Object recv = XposedHelpers.callStaticMethod(recvCls, "getInstance");
                    if (disp == null || recv == null) return;
                    String beanId = "oib_island_" + id;

                    if (isRemove) {
                        ACTIVE_OIB_BEANS.remove(beanId);
                        ACTIVE_ISLAND_IDS.remove(id);
                        if (beanId.equals(activeOibCardId)) {
                            activeOibCardId = null;
                            activeOibCardContainer = null;
                        }
                        XposedHelpers.callMethod(recv, "deleteAtomIsland", beanId);
                        syncNativeIslandHost(cl, -id);
                        android.util.Log.i("OIB_SUPERX", "Receiver deleted id=" + id);
                        return;
                    }

                    Object builder = buildAtomIslandsBean(cl, dispCls, id, beanId, notif);
                    boolean cardIsOpen = false;
                    android.view.ViewGroup openCg = null;
                    if (beanId.equals(activeOibCardId)) {
                        openCg = activeOibCardContainer != null ? activeOibCardContainer.get() : null;
                        if (openCg != null && openCg.isAttachedToWindow() && openCg.isShown()) {
                            try {
                                Object cardIsl = XposedHelpers.callMethod(disp, "getCardIsland");
                                Object cardId = cardIsl != null ? XposedHelpers.callMethod(cardIsl, "getId") : null;
                                if (beanId.equals(cardId)) cardIsOpen = true;
                            } catch (Throwable ignored) {}
                        }
                    }

                    ACTIVE_ISLAND_IDS.add(id);
                    if (cardIsOpen && openCg != null) {
                        Object built = XposedHelpers.callMethod(builder, "build");
                        ACTIVE_OIB_BEANS.put(beanId, built);
                        populateOibCardView(openCg, built, beanId);
                        try {
                            Object newCap = XposedHelpers.callMethod(built, "getRightContent");
                            Object newSbn = XposedHelpers.callMethod(built, "getSbn");
                            for (String gm : new String[]{"getMainIsland", "getCardIsland"}) {
                                Object liveBean = null;
                                try { liveBean = XposedHelpers.callMethod(disp, gm); } catch (Throwable ignored) {}
                                if (liveBean != null && beanId.equals(XposedHelpers.callMethod(liveBean, "getId"))) {
                                    if (newCap != null) {
                                        try { XposedHelpers.callMethod(liveBean, "setRightContent", newCap); }
                                        catch (Throwable ignored) { try { XposedHelpers.setObjectField(liveBean, "rightContent", newCap); } catch (Throwable ignored2) {} }
                                    }
                                    if (newSbn != null) {
                                        try { XposedHelpers.callMethod(liveBean, "setSbn", newSbn); }
                                        catch (Throwable ignored) { try { XposedHelpers.setObjectField(liveBean, "sbn", newSbn); } catch (Throwable ignored2) {} }
                                    }
                                }
                            }
                        } catch (Throwable ignored) {}
                        android.util.Log.i("OIB_SUPERX", "Card+capsule live-updated in-place id=" + id);
                    } else {
                        ACTIVE_OIB_BEANS.put(beanId, builder);
                        XposedHelpers.callMethod(recv, "notifyAtomIsland", builder);
                        syncNativeIslandHost(cl, id);
                        Object mainIsl = XposedHelpers.callMethod(disp, "getMainIsland");
                        android.util.Log.i("OIB_SUPERX", "Receiver notified id=" + id
                                + " main=" + (mainIsl != null ? XposedHelpers.callMethod(mainIsl, "getId") : "null"));
                    }
                } catch (Throwable t) {
                    android.util.Log.e("OIB_SUPERX", "dispatchIslandBean err id=" + id + ": " + t);
                }
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            r.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
        }
        return true;
    }

    private void installDirectSuperXInjector() {
        NativeIslandHelper.setDirectInjector(new NativeIslandHelper.DirectSuperXInjector() {
            @Override
            public boolean injectPost(int id, android.app.Notification notif) {
                return dispatchIslandBean(id, notif, false);
            }

            @Override
            public boolean injectRemove(int id, android.app.Notification notif) {
                return dispatchIslandBean(id, notif, true);
            }
        });
    }

    private void hookSuperXWhitelist(ClassLoader cl) {
        if (XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandDisplayController", cl) != null) {
            islandClassLoader = cl;
            android.util.Log.i("OIB_SUPERX", "Found AtomIslandDisplayController in cl");
            try {
                Class<?> inhCls = XposedHelpers.findClassIfExists("com.vivo.island.utils.IslandNotifyHelper", cl);
                Class<?> islCls = XposedHelpers.findClassIfExists("com.vivo.island.IslandServiceListener", cl);
                if (inhCls != null && islCls != null) {
                    XposedHelpers.findAndHookMethod(inhCls, "setIslandServiceListener", islCls, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args[0] != null && !ACTIVE_OIB_BEANS.isEmpty()) {
                                android.util.Log.i("OIB_SUPERX", "Listener attached while OIB active -> syncing host");
                                syncNativeIslandHost(cl, 99999);
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {}

        }
        installDirectSuperXInjector();
        try {
            Class<?> capViewCls = XposedHelpers.findClassIfExists("com.vivo.island.view.CapsuleContentView", cl);
            Class<?> atomBeanCls = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandsBean", cl);
            Class<?> dispClsHook = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandDisplayController", cl);
            if (dispClsHook != null) {
                try {
                    XposedHelpers.findAndHookMethod(dispClsHook, "updateRealToShow", java.util.ArrayList.class, new XC_MethodHook() {
                        @Override
                        @SuppressWarnings("unchecked")
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (true) return; // Managed natively by AtomIslandsDataReceiver
                                try {
                                    Class<?> dcCls = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandsDataController", cl);
                                    if (dcCls != null) {
                                        Object dc = XposedHelpers.callStaticMethod(dcCls, "getInstance");
                                        if (dc != null) {
                                            boolean hide = XposedHelpers.getBooleanField(dc, "mNotificationPanelExpand")
                                                    || XposedHelpers.getBooleanField(dc, "mQsCenterExpand")
                                                    || XposedHelpers.getBooleanField(dc, "mQsDetailDialogShow")
                                                    || XposedHelpers.getBooleanField(dc, "mEnterAod");
                                            if (hide) return;
                                        }
                                    }
                                } catch (Throwable ignored) {}
                                java.util.ArrayList<Object> list = (java.util.ArrayList<Object>) param.args[0];
                                java.util.ArrayList<Object> merged = list != null ? new java.util.ArrayList<>(list) : new java.util.ArrayList<>();
                                java.util.HashSet<String> present = new java.util.HashSet<>();
                                for (Object item : merged) {
                                    if (item == null) continue;
                                    try {
                                        Object idObj = XposedHelpers.callMethod(item, "getId");
                                        if (idObj instanceof String) present.add((String) idObj);
                                    } catch (Throwable ignored) {}
                                }
                                boolean changed = false;
                                for (java.util.Map.Entry<String, Object> e : ACTIVE_OIB_BEANS.entrySet()) {
                                    if (!present.contains(e.getKey()) && e.getValue() != null) {
                                        merged.add(e.getValue());
                                        changed = true;
                                    }
                                }
                                if (changed) param.args[0] = merged;
                            } catch (Throwable t) {
                                android.util.Log.e("OIB_SUPERX", "updateRealToShow preserve err: " + t);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }
            Class<?> dataCtrlCls = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandsDataController", cl);
            if (dataCtrlCls != null) {
                XC_MethodHook collapseBoolHook = new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && Boolean.TRUE.equals(param.args[0])) {
                            collapseOibCardIfOpen(cl);
                        }
                    }
                };
                XC_MethodHook collapseAnyHook = new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        collapseOibCardIfOpen(cl);
                    }
                };
                try { XposedHelpers.findAndHookMethod(dataCtrlCls, "onNotificationPanelExpand", boolean.class, collapseBoolHook); } catch (Throwable ignored) {}
                try { XposedHelpers.findAndHookMethod(dataCtrlCls, "onQsCenterExpand", boolean.class, collapseBoolHook); } catch (Throwable ignored) {}
                try { XposedHelpers.findAndHookMethod(dataCtrlCls, "onQsDetailDialogShow", boolean.class, collapseBoolHook); } catch (Throwable ignored) {}
                try { XposedHelpers.findAndHookMethod(dataCtrlCls, "handleAppToRecent", collapseAnyHook); } catch (Throwable ignored) {}
                try { XposedBridge.hookAllMethods(dataCtrlCls, "touchGestureRecent", collapseAnyHook); } catch (Throwable ignored) {}
                try { XposedBridge.hookAllMethods(dataCtrlCls, "handlePackageNameChanged", collapseAnyHook); } catch (Throwable ignored) {}
                try { XposedBridge.hookAllMethods(dataCtrlCls, "notifyLauncherStatus", collapseAnyHook); } catch (Throwable ignored) {}
            }
            if (dataCtrlCls != null && atomBeanCls != null) {
                try {
                    try {
                    XposedHelpers.findAndHookMethod(dataCtrlCls, "handleSlideRemoveTemporarily", atomBeanCls, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object bean = param.args[0];
                                if (bean == null) return;
                                Object idObj = XposedHelpers.callMethod(bean, "getId");
                                if (idObj instanceof String && ((String) idObj).startsWith("oib_island_")) {
                                    ACTIVE_OIB_BEANS.remove((String) idObj);
                                    if (idObj.equals(activeOibCardId)) { activeOibCardId = null; activeOibCardContainer = null; }
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(dataCtrlCls, "handleSlideDragOut", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            collapseOibCardIfOpen(cl);
                        }
                    });
                } catch (Throwable ignored) {}
                XposedHelpers.findAndHookMethod(dataCtrlCls, "handleSlideRemove", int.class, atomBeanCls, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object bean = param.args[1];
                                if (bean == null) return;
                                Object idObj = XposedHelpers.callMethod(bean, "getId");
                                if (idObj instanceof String && ((String) idObj).startsWith("oib_island_")) {
                                    ACTIVE_OIB_BEANS.remove((String) idObj);
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
            }
            if (capViewCls != null && atomBeanCls != null) {
                try {
                    XposedHelpers.findAndHookMethod(atomBeanCls, "generateCardView", capViewCls, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object bean = param.thisObject;
                                if (bean == null) return;
                                Object idObj = XposedHelpers.callMethod(bean, "getId");
                                if (idObj instanceof String && ((String) idObj).startsWith("oib_island_")) {
                                    populateOibCardView((android.view.ViewGroup) param.args[0], bean, (String) idObj);
                                    param.setResult(null);
                                }
                            } catch (Throwable t) {
                                android.util.Log.e("OIB_SUPERX", "bean.generateCardView err: " + t);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                String[] loaderClasses = new String[]{
                        "com.vivo.island.data.AtomIslandLoader",
                        "com.vivo.island.data.SystemIconLoader",
                        "com.vivo.island.data.NewSuperXLoader",
                        "com.vivo.island.data.SuperXLoader"
                };
                for (String lcName : loaderClasses) {
                    try {
                        Class<?> lc = XposedHelpers.findClassIfExists(lcName, cl);
                        if (lc == null) continue;
                        XposedHelpers.findAndHookMethod(lc, "generateCardView", capViewCls, atomBeanCls, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                try {
                                    Object bean = param.args[1];
                                    if (bean == null) return;
                                    Object idObj = XposedHelpers.callMethod(bean, "getId");
                                    if (idObj instanceof String && ((String) idObj).startsWith("oib_island_")) {
                                        populateOibCardView((android.view.ViewGroup) param.args[0], bean, (String) idObj);
                                        param.setResult(null);
                                    }
                                } catch (Throwable t) {
                                    android.util.Log.e("OIB_SUPERX", "generateCardView err: " + t);
                                }
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> ctrlCls = XposedHelpers.findClassIfExists("com.vivo.island.SuperXNotificationDataController", cl);
            if (ctrlCls != null) {
                for (java.lang.reflect.Constructor<?> ctor : ctrlCls.getDeclaredConstructors()) {
                    XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            liveSuperXController = param.thisObject;
                            if (islandClassLoader == null) islandClassLoader = param.thisObject.getClass().getClassLoader();
                        }
                    });
                }
            }
        } catch (Throwable ignored) {}
        String[] superXClasses = new String[]{
                "com.vivo.island.SuperXNotificationDataController",
                "com.vivo.notification.SuperXNotificationDataUtils",
                "com.vivo.systemuiplugin.systemui.statusbar.notification.PluginNotificationListenerImpl",
                "com.vivo.systemuiplugin.superx.SuperXNotificationListener",
                "com.vivo.systemuiplugin.superx.SuperXSettingsManager",
                "com.vivo.systemuiplugin.superx.SuperXComponent",
                "com.vivo.notification.template.v2.SuperXUtils",
                "com.vivo.notification.template.v2.SuperXTemplateUtils",
                "com.vivo.systemuiplugin.superx.statusbar.CapsuleUtils",
                "com.vivo.systemuiplugin.superx.statusbar.CapsuleFactory",
                "com.vivo.systemuiplugin.keyguard.superx.KeyguardSuperXApi",
                "com.vivo.systemuiplugin.keyguard.superx.KeyguardSuperXManager"
        };
        for (String clsName : superXClasses) {
            try {
                Class<?> cls = XposedHelpers.findClassIfExists(clsName, cl);
                if (cls == null) continue;
                for (java.lang.reflect.Method m : cls.getDeclaredMethods()) {
                    Class<?> rt = m.getReturnType();
                    final String mName = m.getName();
                    final boolean isCloseCheck = "isWhiteListClose".equals(mName);
                    boolean isAllowCheck = "isInWhiteList".equals(mName)
                            || "isWhiteList".equals(mName)
                            || "isSuperXSupport".equals(mName)
                            || "isSuperXNotif".equals(mName)
                            || "isSuperXNotification".equals(mName)
                            || "isSuperXCustomType".equals(mName)
                            || "isSuperXExposedIfNecessary".equals(mName);
                    boolean takesSbn = false;
                    for (Class<?> pt : m.getParameterTypes()) {
                        if (pt == android.service.notification.StatusBarNotification.class) {
                            takesSbn = true;
                            break;
                        }
                    }
                    if (!isAllowCheck && !isCloseCheck && !takesSbn) continue;
                    final boolean hookReturn = (isAllowCheck || isCloseCheck) && (rt == boolean.class || rt == Boolean.class);
                    try {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                try {
                                    if (param.args != null) {
                                        for (Object a : param.args) {
                                            if (a instanceof android.service.notification.StatusBarNotification) {
                                                android.service.notification.StatusBarNotification sbn =
                                                        (android.service.notification.StatusBarNotification) a;
                                                android.os.Bundle cached = NativeIslandHelper.getCachedExtras(sbn.getId());
                                                if (cached != null && sbn.getNotification() != null && sbn.getNotification().extras != null) {
                                                    if (!sbn.getNotification().extras.containsKey("notification.superx.operation")) {
                                                        sbn.getNotification().extras.putAll(cached);
                                                        android.util.Log.i("OIB_SUPERX", "Re-injected SuperX extras in " + mName + " id=" + sbn.getId());
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (hookReturn && isOurSuperXCall(param.args)) {
                                        android.util.Log.i("OIB_SUPERX", "Bypassed " + mName + " -> " + (!isCloseCheck));
                                        param.setResult(isCloseCheck ? Boolean.FALSE : Boolean.TRUE);
                                    }
                                } catch (Throwable ignored) {}
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }
    }

    private static Drawable copyToBitmapDrawable(Context ctx, Drawable dr) {
        if (dr == null || ctx == null) return dr;
        try {
            if (dr instanceof BitmapDrawable) {
                Bitmap src = ((BitmapDrawable) dr).getBitmap();
                if (src != null && !src.isRecycled()) {
                    Bitmap.Config cfg = src.getConfig() != null ? src.getConfig() : Bitmap.Config.ARGB_8888;
                    Bitmap copy = src.copy(cfg, false);
                    if (copy != null) {
                        return new BitmapDrawable(ctx.getResources(), copy);
                    }
                }
            }
            int w = Math.max(48, Math.min(256, dr.getIntrinsicWidth() > 0 ? dr.getIntrinsicWidth() : 128));
            int h = Math.max(48, Math.min(256, dr.getIntrinsicHeight() > 0 ? dr.getIntrinsicHeight() : 128));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            Drawable mutated = dr.getConstantState() != null ? dr.getConstantState().newDrawable(ctx.getResources()).mutate() : dr;
            mutated.setBounds(0, 0, w, h);
            mutated.draw(c);
            return new BitmapDrawable(ctx.getResources(), bmp);
        } catch (Throwable t) {
            return dr;
        }
    }

    private void hookCoverFlip(ClassLoader cl) {
        try {
            Class<?> switcherCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.template.IslandImageSwitcher", cl);
            Class<?> beanCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.data.AtomIslandsBean", cl);
            if (switcherCls == null || beanCls == null) return;

            XC_MethodHook switcherHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View switcher = (View) param.thisObject;
                        HookPrefs.ensureInit(switcher.getContext());
                        ImageView curIv = (ImageView) XposedHelpers.callMethod(switcher, "getCurrentImageView");
                        if (curIv != null) {
                            Drawable curDr = curIv.getDrawable();
                            switcher.setTag(TAG_OLD_DRAWABLE, copyToBitmapDrawable(switcher.getContext(), curDr));
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + t);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        View switcher = (View) param.thisObject;
                        Object bean = param.args[0];
                        ImageView curIv = (ImageView) XposedHelpers.callMethod(switcher, "getCurrentImageView");
                        if (curIv == null) return;

                        Context ctx = switcher.getContext();
                        Drawable newDrawable = copyToBitmapDrawable(ctx, curIv.getDrawable());
                        Drawable oldDrawable = (Drawable) switcher.getTag(TAG_OLD_DRAWABLE);
                        switcher.setTag(TAG_OLD_DRAWABLE, null);

                        long newHash = ColorUtils.computeDrawableHash(newDrawable);
                        Long oldHashObj = (Long) switcher.getTag(TAG_ICON_HASH);
                        switcher.setTag(TAG_ICON_HASH, newHash);

                        String newTrackKey = MediaTracker.getTrackKey(ctx);
                        String oldTrackKey = (String) switcher.getTag(TAG_TRACK_KEY);
                        switcher.setTag(TAG_TRACK_KEY, newTrackKey);

                        boolean isMusic = isMusicBean(ctx, bean);
                        if (isMusic && newDrawable != null) {
                            ColorUtils.updateFromDrawable(newDrawable);
                            applyCoverMotion(curIv, ctx);
                        }

                        boolean hashChanged = oldHashObj != null && newHash != 0L && oldHashObj != newHash;
                        boolean trackChanged = oldTrackKey != null && !newTrackKey.isEmpty() && !oldTrackKey.equals(newTrackKey);

                        if (HookPrefs.flipEnabled && isMusic && (hashChanged || trackChanged)
                                && oldDrawable != null && newDrawable != null) {
                            run3DCoverFlip(switcher, curIv, oldDrawable, newDrawable);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + t);
                    }
                }
            };

            XposedHelpers.findAndHookMethod(switcherCls, "setImageFromIcon",
                    beanCls, boolean.class, Icon.class, switcherHook);
            XposedHelpers.findAndHookMethod(switcherCls, "setImageOnly",
                    beanCls, boolean.class, switcherHook);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookCoverFlip: " + t);
        }
    }

    private void hookExpandedCoverAndSeekBar(ClassLoader cl) {
        try {
            // 1. Expanded card 3D cover flip (with immutable BitmapDrawable snapshots & re-entry guard)
            XC_MethodHook imgHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(inSetImgCall.get())) return;
                    ImageView iv = (ImageView) param.thisObject;
                    if (Boolean.TRUE.equals(iv.getTag(TAG_SELF_SWAP))) return;
                    inSetImgCall.set(Boolean.TRUE);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!Boolean.TRUE.equals(inSetImgCall.get())) return;
                    inSetImgCall.set(Boolean.FALSE);
                    try {
                        final ImageView iv = (ImageView) param.thisObject;
                        if (Boolean.TRUE.equals(iv.getTag(TAG_SELF_SWAP))) return;
                        if (!isInsideExpandedCapsule(iv)) return;

                        Drawable curDr = iv.getDrawable();
                        if (curDr == null) return;

                        float density = iv.getResources().getDisplayMetrics().density;
                        int w = iv.getWidth();
                        int h = iv.getHeight();
                        if (w == 0 || h == 0) {
                            ViewGroup.LayoutParams lp = iv.getLayoutParams();
                            if (lp != null && lp.width > 0 && lp.height > 0) {
                                w = lp.width;
                                h = lp.height;
                            } else {
                                w = curDr.getIntrinsicWidth();
                                h = curDr.getIntrinsicHeight();
                            }
                        }
                        if (w < 34 * density || h < 34 * density) return;
                        if (Math.abs(w - h) > w * 0.45f) return;

                        long newHash = ColorUtils.computeDrawableHash(curDr);
                        if (newHash == 0L) return;

                        Long oldHashObj = (Long) iv.getTag(TAG_ICON_HASH);
                        String newTrack = MediaTracker.getTrackKey(iv.getContext());
                        String oldTrack = (String) iv.getTag(TAG_TRACK_KEY);

                        if (oldHashObj != null && oldHashObj == newHash) {
                            return;
                        }

                        final Drawable prevSnap = iv.getTag(TAG_COVER_SNAPSHOT) instanceof Drawable
                                ? (Drawable) iv.getTag(TAG_COVER_SNAPSHOT)
                                : lastExpandedSnapshot;
                        final Drawable newSnap = copyToBitmapDrawable(iv.getContext(), curDr);

                        iv.setTag(TAG_ICON_HASH, newHash);
                        iv.setTag(TAG_TRACK_KEY, newTrack);
                        iv.setTag(TAG_COVER_SNAPSHOT, newSnap);
                        ColorUtils.updateFromDrawable(newSnap);

                        boolean instanceChanged = (oldHashObj != null && oldHashObj != newHash)
                                || (oldTrack != null && !newTrack.isEmpty() && !oldTrack.equals(newTrack));
                        boolean globalChanged = (lastExpandedCoverHash != 0L && lastExpandedCoverHash != newHash)
                                || (!lastExpandedTrackKey.isEmpty() && !newTrack.isEmpty() && !lastExpandedTrackKey.equals(newTrack));

                        lastExpandedCoverHash = newHash;
                        if (!newTrack.isEmpty()) lastExpandedTrackKey = newTrack;
                        lastExpandedSnapshot = newSnap;

                        long now = SystemClock.uptimeMillis();
                        if (newHash == lastExpFlippedHash && (now - lastExpFlipTimeMs) < 900L) {
                            return;
                        }

                        if (HookPrefs.flipEnabled && (instanceChanged || globalChanged) && prevSnap != null) {
                            lastExpFlippedHash = newHash;
                            lastExpFlipTimeMs = now;
                            if (iv.getWidth() > 0 && iv.getHeight() > 0) {
                                run3DCoverFlip(iv, iv, prevSnap, newSnap);
                            } else {
                                iv.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (iv.getWidth() > 0 && iv.getHeight() > 0) {
                                            run3DCoverFlip(iv, iv, prevSnap, newSnap);
                                        }
                                    }
                                });
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            };
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageDrawable", Drawable.class, imgHook);
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageBitmap", Bitmap.class, imgHook);

            // 2. Expanded card Pixel Squiggly SeekBar replacement
            final Paint expBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            expBgPaint.setStyle(Paint.Style.STROKE);
            expBgPaint.setStrokeCap(Paint.Cap.ROUND);
            expBgPaint.setColor(0x3DFFFFFF);

            final Paint expGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            expGlowPaint.setStyle(Paint.Style.STROKE);
            expGlowPaint.setStrokeCap(Paint.Cap.ROUND);
            expGlowPaint.setStrokeJoin(Paint.Join.ROUND);

            final Paint expFgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            expFgPaint.setStyle(Paint.Style.STROKE);
            expFgPaint.setStrokeCap(Paint.Cap.ROUND);
            expFgPaint.setStrokeJoin(Paint.Join.ROUND);

            final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbPaint.setColor(Color.WHITE);

            final Path expWavePath = new Path();

            final XC_MethodHook seekDrawHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View v = (View) param.thisObject;
                        if (v == null) return;
                        HookPrefs.ensureInit(v.getContext());
                        if (!HookPrefs.pixelWaveExpanded) return;
                        if (isInsideOibCard(v)) return;
                        if (!isMediaSeekBarTarget(v)) return;

                        Canvas canvas = (Canvas) param.args[0];
                        if (canvas == null || v.getWidth() < 40 || v.getHeight() < 6) return;

                        float density = v.getResources().getDisplayMetrics().density;
                        if (v.getWidth() < v.getHeight() * 2.2f) return;

                        boolean isDragging = v.isPressed();
                        float targetFrac = -1f;
                        if (!isDragging) {
                            targetFrac = MediaTracker.getProgress(v.getContext());
                        }
                        if (targetFrac < 0f) {
                            if (v instanceof ProgressBar) {
                                ProgressBar pb = (ProgressBar) v;
                                float max = pb.getMax();
                                if (max > 0) targetFrac = pb.getProgress() / max;
                            } else {
                                try {
                                    Object maxObj = XposedHelpers.callMethod(v, "getMax");
                                    Object progObj = XposedHelpers.callMethod(v, "getProgress");
                                    if (maxObj instanceof Number && progObj instanceof Number) {
                                        float max = ((Number) maxObj).floatValue();
                                        if (max > 0f) targetFrac = ((Number) progObj).floatValue() / max;
                                    }
                                } catch (Throwable ignored) {}
                            }
                        }
                        if (targetFrac < 0f) targetFrac = 0f;
                        targetFrac = Math.max(0f, Math.min(1f, targetFrac));
                        float frac = targetFrac;
                        Object prevObj = v.getTag(0x5F01B220);
                        if (prevObj instanceof Float) {
                            float prev = (Float) prevObj;
                            if (Math.abs(targetFrac - prev) < 0.18f && !isDragging) {
                                frac = prev + (targetFrac - prev) * 0.22f;
                            }
                        }
                        v.setTag(0x5F01B220, frac);

                        float startX = v.getPaddingLeft() + 6f * density;
                        float endX = v.getWidth() - v.getPaddingRight() - 6f * density;
                        if (endX <= startX + 12f * density) return;

                        float yCenter = v.getHeight() / 2f;
                        float splitX = startX + (endX - startX) * frac;
                        float strokeW = 3.2f * density;
                        boolean playing = MediaTracker.isPlaying(v.getContext());
                        long nowMs = SystemClock.uptimeMillis();
                        Object lastMsObj = v.getTag(0x5F01B222);
                        float dt = (lastMsObj instanceof Long)
                                ? Math.min(0.06f, Math.max(0.004f, (nowMs - ((Long) lastMsObj)) / 1000f))
                                : 0.016f;
                        v.setTag(0x5F01B222, nowMs);

                        Object morphObj = v.getTag(0x5F01B221);
                        float morph = (morphObj instanceof Float) ? (Float) morphObj : (playing ? 1f : 0f);
                        float targetMorph = playing ? 1f : 0f;
                        morph += (targetMorph - morph) * Math.min(1f, dt * 8.5f);
                        if (Math.abs(morph - targetMorph) < 0.004f) morph = targetMorph;
                        v.setTag(0x5F01B221, morph);

                        Object phaseObj = v.getTag(0x5F01B223);
                        float phase = (phaseObj instanceof Float) ? (Float) phaseObj : 0f;
                        if (morph > 0.005f) {
                            phase += dt * (float) Math.PI * morph;
                            if (phase > (float) (Math.PI * 200.0)) phase -= (float) (Math.PI * 200.0);
                            v.setTag(0x5F01B223, phase);
                        }

                        float pillW = 3.6f * density;
                        float pillH = Math.min(14.5f * density, Math.max(8f * density, v.getHeight() - 2f * density));
                        float dotD = 7.2f * density;
                        float thumbW = dotD + (pillW - dotD) * morph;
                        float thumbH = dotD + (pillH - dotD) * morph;
                        float gap = (4.2f + 1.3f * morph) * density;

                        expBgPaint.setStrokeCap(Paint.Cap.ROUND);
                        expBgPaint.setStrokeWidth(3.0f * density);
                        expBgPaint.setColor(0x4DFFFFFF);
                        float rightStart = splitX + gap;
                        if (rightStart < endX) {
                            canvas.drawLine(rightStart, yCenter, endX, yCenter, expBgPaint);
                        }

                        float waveEnd = splitX - gap;
                        if (waveEnd > startX + 1f) {
                            expFgPaint.setShader(null);
                            expFgPaint.setColor(Color.WHITE);
                            expFgPaint.setStrokeWidth(strokeW);

                            float ampScale = (HookPrefs.waveAmp / 100f)
                                    * (HookPrefs.waveBeatSync ? (0.75f + 0.65f * beatEnergy) : 1f);
                            float maxSafeAmp = Math.max(1.8f * density, (v.getHeight() - strokeW) * 0.42f);
                            float amp = Math.min(2.8f * density * ampScale, maxSafeAmp) * morph;
                            float lambda = 28f * density;
                            float freq = (float) (2.0 * Math.PI / lambda);
                            float step = Math.max(1.2f, 1.2f * density);

                            expWavePath.reset();
                            if (amp > 0.08f) {
                                float y0 = yCenter + (float) Math.sin(phase) * amp;
                                expWavePath.moveTo(startX, y0);
                                for (float x = startX + step; x < waveEnd; x += step) {
                                    float y = yCenter + (float) Math.sin((x - startX) * freq + phase) * amp;
                                    expWavePath.lineTo(x, y);
                                }
                                float yEnd = yCenter + (float) Math.sin((waveEnd - startX) * freq + phase) * amp;
                                expWavePath.lineTo(waveEnd, yEnd);
                            } else {
                                expWavePath.moveTo(startX, yCenter);
                                expWavePath.lineTo(waveEnd, yCenter);
                            }
                            canvas.drawPath(expWavePath, expFgPaint);
                        }

                        RectF thumb = new RectF(splitX - thumbW / 2f, yCenter - thumbH / 2f,
                                splitX + thumbW / 2f, yCenter + thumbH / 2f);
                        float cornerR = Math.min(thumbW, thumbH) / 2f;
                        canvas.drawRoundRect(thumb, cornerR, cornerR, thumbPaint);

                        if (playing || morph > 0.005f || Math.abs(targetFrac - frac) > 0.001f) {
                            v.postInvalidateOnAnimation();
                        }
                        param.setResult(null);
                    } catch (Throwable ignored) {}
                }
            };

            expandedSeekDrawHook = seekDrawHook;
            XposedHelpers.findAndHookMethod(ProgressBar.class, "onDraw", Canvas.class, seekDrawHook);
            try {
                Class<?> absSeekCls = XposedHelpers.findClassIfExists("android.widget.AbsSeekBar", cl);
                if (absSeekCls != null) {
                    XposedHelpers.findAndHookMethod(absSeekCls, "onDraw", Canvas.class, seekDrawHook);
                }
            } catch (Throwable ignored) {}
            try {
                String[] vivoSeekClasses = new String[]{
                        "com.originui.widget.vgearseekbar.VSeekbarColorEffect",
                        "com.originui.widget.vgearseekbar.VTickProgressBar",
                        "com.vivo.musicwidgetmix.view.nano.MusicWidgetProgressBar"
                };
                for (String vsn : vivoSeekClasses) {
                    Class<?> vsCls = XposedHelpers.findClassIfExists(vsn, cl);
                    if (vsCls != null) {
                        XposedHelpers.findAndHookMethod(vsCls, "onDraw", Canvas.class, seekDrawHook);
                    }
                }
            } catch (Throwable ignored) {}

            Class<?> capContentCls = XposedHelpers.findClassIfExists("com.vivo.island.view.CapsuleContentView", cl);
            if (capContentCls != null) {
                XC_MethodHook scanHook = new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            ViewGroup cap = (ViewGroup) param.thisObject;
                            scanForExpandedSeekBars(cap, seekDrawHook);
                        } catch (Throwable ignored) {}
                    }
                };
                XposedBridge.hookAllMethods(capContentCls, "setContentView", scanHook);
                XposedBridge.hookAllMethods(capContentCls, "onLayout", scanHook);
            }

            Class<?> walkmanCls = XposedHelpers.findClassIfExists("com.vivo.island.data.WalkmanLoader", cl);
            if (walkmanCls != null) {
                XposedBridge.hookAllMethods(walkmanCls, "generateCardView", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args.length > 0 && param.args[0] instanceof ViewGroup) {
                                final ViewGroup cap = (ViewGroup) param.args[0];
                                cap.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        scanForExpandedSeekBars(cap, seekDrawHook);
                                    }
                                });
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookExpandedCoverAndSeekBar: " + t);
        }
    }

    private static boolean isInsideOibCard(View v) {
        Object p = v;
        int depth = 0;
        while (p instanceof View && depth++ < 12) {
            Object tag = ((View) p).getTag();
            if ("OIB_CARD_ROOT".equals(tag) || "OIB_CARD_BAR".equals(tag)) return true;
            p = ((View) p).getParent();
        }
        return false;
    }

    private void scanForExpandedSeekBars(View v, XC_MethodHook seekDrawHook) {
        if (v == null || seekDrawHook == null) return;
        if ("OIB_CARD_ROOT".equals(v.getTag()) || "OIB_CARD_BAR".equals(v.getTag())) return;
        String clsName = v.getClass().getName().toLowerCase();
        float density = v.getResources().getDisplayMetrics().density;
        int w = v.getWidth();
        int h = v.getHeight();
        boolean isTextOrImg = (v instanceof TextView) || (v instanceof ImageView);
        boolean isWaveAnim = clsName.contains("wave") || clsName.contains("lottie") || clsName.contains("pag");
        boolean nameMatch = (v instanceof ProgressBar)
                || clsName.contains("seek") || clsName.contains("progress")
                || clsName.contains("slider") || clsName.contains("timebar")
                || clsName.contains("playbar") || clsName.contains("trackbar")
                || (clsName.contains("bar") && (clsName.contains("music") || clsName.contains("media") || clsName.contains("island")));
        boolean geomMatch = !(v instanceof ViewGroup) && v.getClass() != View.class && !isTextOrImg && !isWaveAnim
                && w > 85f * density && h > 0 && h <= 52f * density && w > h * 2.4f;
        boolean looksLikeBar = (!isTextOrImg && !isWaveAnim) && ((nameMatch && !(v instanceof ViewGroup)) || geomMatch);
        if (looksLikeBar) {
            if (hookedSeekBarClasses.add(v.getClass())) {
                try {
                    XposedHelpers.findAndHookMethod(v.getClass(), "onDraw", Canvas.class, seekDrawHook);
                } catch (Throwable ignored) {}
            }
            if (HookPrefs.pixelWaveExpanded) {
                v.postInvalidate();
            }
        } else if (v instanceof ViewGroup && nameMatch && !isWaveAnim
                && w > 85f * density && h > 0 && h <= 52f * density) {
            if (hookedSeekBarClasses.add(v.getClass())) {
                try {
                    XposedHelpers.findAndHookMethod(v.getClass(), "dispatchDraw", Canvas.class, seekDrawHook);
                } catch (Throwable ignored) {}
            }
            if (HookPrefs.pixelWaveExpanded) {
                v.postInvalidate();
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanForExpandedSeekBars(vg.getChildAt(i), seekDrawHook);
            }
        }
    }

    private void run3DCoverFlip(View host, ImageView iv, Drawable oldDr, Drawable newDr) {
        Object prevAnim = host.getTag(TAG_ACTIVE_ANIM);
        if (prevAnim instanceof Animator) {
            ((Animator) prevAnim).cancel();
        }

        if (host instanceof ViewGroup) {
            ((ViewGroup) host).setClipChildren(false);
            ((ViewGroup) host).setClipToPadding(false);
        }
        if (host.getParent() instanceof ViewGroup) {
            ((ViewGroup) host.getParent()).setClipChildren(false);
        }

        iv.setTag(TAG_SELF_SWAP, Boolean.TRUE);
        iv.setImageDrawable(oldDr);
        iv.setTag(TAG_SELF_SWAP, Boolean.FALSE);

        iv.setAlpha(1f);
        iv.setVisibility(View.VISIBLE);
        iv.bringToFront();

        float density = iv.getResources().getDisplayMetrics().density;
        iv.setCameraDistance(8000f * density);
        iv.setPivotX(iv.getWidth() > 0 ? iv.getWidth() / 2f : 24f * density);
        iv.setPivotY(iv.getHeight() > 0 ? iv.getHeight() / 2f : 24f * density);

        int dir = MediaTracker.consumeFlipDirection();
        int totalMs = Math.max(220, Math.min(800, HookPrefs.flipDuration));
        long half1 = Math.round(totalMs * 0.44f);
        long half2 = totalMs - half1;
        int style = HookPrefs.flipStyle;

        String rotProp = (style == 1) ? "rotationX" : "rotationY";
        float endAngle1 = (style == 2) ? 65f * dir : 90f * dir;
        float startAngle2 = (style == 2) ? -65f * dir : -90f * dir;

        AnimatorSet phase1 = new AnimatorSet();
        ObjectAnimator r1 = ObjectAnimator.ofFloat(iv, rotProp, 0f, endAngle1);
        ObjectAnimator sx1 = ObjectAnimator.ofFloat(iv, "scaleX", 1f, 0.86f);
        ObjectAnimator sy1 = ObjectAnimator.ofFloat(iv, "scaleY", 1f, 0.86f);
        if (style == 2) {
            ObjectAnimator tx1 = ObjectAnimator.ofFloat(iv, "translationX", 0f, -14f * density * dir);
            phase1.playTogether(r1, sx1, sy1, tx1);
        } else {
            phase1.playTogether(r1, sx1, sy1);
        }
        phase1.setDuration(half1);
        phase1.setInterpolator(new AccelerateInterpolator(1.2f));

        AnimatorSet phase2 = new AnimatorSet();
        ObjectAnimator r2 = ObjectAnimator.ofFloat(iv, rotProp, startAngle2, 0f);
        ObjectAnimator sx2 = ObjectAnimator.ofFloat(iv, "scaleX", 0.86f, 1f);
        ObjectAnimator sy2 = ObjectAnimator.ofFloat(iv, "scaleY", 0.86f, 1f);
        if (style == 2) {
            ObjectAnimator tx2 = ObjectAnimator.ofFloat(iv, "translationX", 14f * density * dir, 0f);
            phase2.playTogether(r2, sx2, sy2, tx2);
        } else {
            phase2.playTogether(r2, sx2, sy2);
        }
        phase2.setDuration(half2);
        phase2.setInterpolator(new OvershootInterpolator(1.3f));

        phase1.addListener(new AnimatorListenerAdapter() {
            private boolean canceled = false;
            @Override public void onAnimationCancel(Animator animation) { canceled = true; }
            @Override
            public void onAnimationEnd(Animator animation) {
                iv.setTag(TAG_SELF_SWAP, Boolean.TRUE);
                iv.setImageDrawable(newDr);
                iv.setTag(TAG_SELF_SWAP, Boolean.FALSE);
                if (canceled) {
                    iv.setRotationY(0f);
                    iv.setRotationX(0f);
                    iv.setTranslationX(0f);
                    iv.setScaleX(1f);
                    iv.setScaleY(1f);
                    return;
                }
                if (style == 1) iv.setRotationX(startAngle2);
                else iv.setRotationY(startAngle2);
                if (style == 2) iv.setTranslationX(14f * density * dir);
                host.setTag(TAG_ACTIVE_ANIM, phase2);
                phase2.start();
            }
        });

        host.setTag(TAG_ACTIVE_ANIM, phase1);
        phase1.start();
    }

    private void hookCoverRing(ClassLoader cl) {
        try {
            Class<?> ivCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.view.IslandAnimatableImageView", cl);
            if (ivCls == null) return;

            final Paint ringBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            ringBg.setStyle(Paint.Style.STROKE);
            ringBg.setColor(0x33FFFFFF);

            final Paint ringFg = new Paint(Paint.ANTI_ALIAS_FLAG);
            ringFg.setStyle(Paint.Style.STROKE);
            ringFg.setStrokeCap(Paint.Cap.ROUND);

            final Path ringPath = new Path();
            final Path ringSeg = new Path();
            final PathMeasure ringPm = new PathMeasure();

            XposedHelpers.findAndHookMethod(ivCls, "onDraw", Canvas.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        View v = (View) param.thisObject;
                        Context ctx = v.getContext();
                        HookPrefs.ensureInit(ctx);
                        if (!HookPrefs.coverRing) return;
                        boolean isMusicIcon = false;
                        try {
                            ClassLoader useCl = islandClassLoader != null ? islandClassLoader : cl;
                            Class<?> dispCls = XposedHelpers.findClassIfExists("com.vivo.island.data.AtomIslandDisplayController", useCl);
                            if (dispCls != null) {
                                Object disp = XposedHelpers.callStaticMethod(dispCls, "getInstance");
                                if (disp != null) {
                                    boolean inSub = false;
                                    android.view.ViewParent vp = v.getParent();
                                    int d = 0;
                                    while (vp instanceof View && d++ < 10) {
                                        int vid = ((View) vp).getId();
                                        if (vid != View.NO_ID) {
                                            try {
                                                String rn = v.getResources().getResourceEntryName(vid);
                                                if ("cap_sub".equals(rn)) { inSub = true; break; }
                                                if ("cap_left".equals(rn) || "cap_expanded".equals(rn)) break;
                                            } catch (Throwable ignored) {}
                                        }
                                        vp = vp.getParent();
                                    }
                                    Object checkBean = XposedHelpers.callMethod(disp, inSub ? "getSideIsland" : "getMainIsland");
                                    if (checkBean != null) isMusicIcon = isMusicBean(ctx, checkBean);
                                }
                            }
                        } catch (Throwable ignored) {}
                        if (!isMusicIcon) return;

                        Canvas canvas = (Canvas) param.args[0];
                        int w = v.getWidth();
                        int h = v.getHeight();
                        if (w < 16 || h < 16) return;
                        if (Math.abs(w - h) > Math.max(w, h) * 0.30f) return;
                        float liveProg = MediaTracker.getProgress(ctx);
                        boolean playingNow = MediaTracker.isPlaying(ctx);
                        if (liveProg < 0f && !playingNow) return;

                        float density = v.getResources().getDisplayMetrics().density;
                        float stroke = 2.0f * density;
                        float inset = stroke / 2f + 0.6f * density;
                        float corner = Math.min(w, h) * 0.24f;

                        RectF box = new RectF(inset, inset, w - inset, h - inset);
                        ringPath.reset();
                        ringPath.addRoundRect(box, corner, corner, Path.Direction.CW);

                        ringBg.setStrokeWidth(stroke);
                        canvas.drawPath(ringPath, ringBg);

                        ringPm.setPath(ringPath, false);
                        float len = ringPm.getLength();
                        if (len <= 0f) return;

                        float start;
                        float end;
                        boolean playing = MediaTracker.isPlaying(ctx);
                        float topStart = findTopCenterDistance(ringPm, len, box);
                        if (HookPrefs.ringStyle == 1) {
                            float t = (SystemClock.uptimeMillis() % 1800L) / 1800f;
                            float seg = len * 0.28f;
                            start = (topStart + t * len) % len;
                            end = start + seg;
                        } else {
                            float prog = liveProg >= 0f ? liveProg : 0f;
                            start = topStart;
                            end = topStart + len * prog;
                        }

                        ringSeg.reset();
                        if (end <= len) {
                            ringPm.getSegment(start, end, ringSeg, true);
                        } else {
                            ringPm.getSegment(start, len, ringSeg, true);
                            ringPm.getSegment(0f, end - len, ringSeg, true);
                        }

                        ringFg.setStrokeWidth(stroke);
                        ringFg.setColor(ColorUtils.withAlpha(ColorUtils.currentAccentColor, 240));
                        canvas.drawPath(ringSeg, ringFg);

                        if (playing) {
                            v.postInvalidateOnAnimation();
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookCoverRing: " + t);
        }
    }

    private void applyCoverMotion(ImageView iv, Context ctx) {
        Object old = iv.getTag(TAG_MOTION_ANIM);
        if (old instanceof Animator) {
            ((Animator) old).cancel();
            iv.setTag(TAG_MOTION_ANIM, null);
        }
        int mode = HookPrefs.coverMotion;
        if (mode == 0 || !MediaTracker.isPlaying(ctx)) {
            iv.setRotation(0f);
            iv.setScaleX(1f);
            iv.setScaleY(1f);
            return;
        }
        if (mode == 1) {
            ObjectAnimator spin = ObjectAnimator.ofFloat(iv, "rotation", 0f, 360f);
            spin.setDuration(7500L);
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            iv.setTag(TAG_MOTION_ANIM, spin);
            spin.start();
        } else if (mode == 2) {
            AnimatorSet pulse = new AnimatorSet();
            ObjectAnimator px = ObjectAnimator.ofFloat(iv, "scaleX", 1f, 1.08f, 1f);
            ObjectAnimator py = ObjectAnimator.ofFloat(iv, "scaleY", 1f, 1.08f, 1f);
            px.setRepeatCount(ValueAnimator.INFINITE);
            py.setRepeatCount(ValueAnimator.INFINITE);
            pulse.playTogether(px, py);
            pulse.setDuration(1400L);
            iv.setTag(TAG_MOTION_ANIM, pulse);
            pulse.start();
        }
    }

    private void hookContainerDrawing(ClassLoader cl) {
        try {
            Class<?> waveViewCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.widget.music.IslandMusicWaveView", cl);
            if (waveViewCls != null) {
                XposedHelpers.findAndHookMethod(waveViewCls, "onDraw", Canvas.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object arr = XposedHelpers.getObjectField(param.thisObject, "mWaveValue");
                            if (arr instanceof float[]) {
                                // Only populate decorative equalizer fallback if real Audio Visualizer FFT is unavailable.
                                // Never feed Vivo's synthetic IslandMusicWaveView animation into the bass beat detector.
                                if ((SystemClock.uptimeMillis() - lastVisualizerActiveMs) < 800L) return;
                                float[] vals = (float[]) arr;
                                int copyLen = Math.min(vals.length, waveSnapshot.length);
                                for (int i = 0; i < copyLen; i++) {
                                    float av = Math.abs(vals[i]);
                                    float norm = (av > 2.5f) ? Math.min(1f, av / 32f) : Math.min(1f, av);
                                    waveSnapshot[i] = waveSnapshot[i] * 0.45f + norm * 0.55f;
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> animCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.animation.ContainerAnimatorCommon", cl);
            if (animCls == null) return;

            final boolean[] vivoMaterialHooked = new boolean[]{false};
            final boolean[] vivoMaterialActive = new boolean[]{false};
            final int[] lastMaterialSig = new int[]{Integer.MIN_VALUE};
            final java.lang.ref.WeakReference<?>[] lastIslandContainerRef = new java.lang.ref.WeakReference<?>[]{null};
            @SuppressWarnings("unchecked")
            final java.lang.ref.WeakReference<ImageView>[] cachedCoverRef = new java.lang.ref.WeakReference[1];
            final long[] lastCoverScanMs = new long[]{0L};
            final int[] lastStripSig = new int[]{Integer.MIN_VALUE};
            final java.lang.reflect.Method[] updateBlurMethodHolder = new java.lang.reflect.Method[]{null};
            final java.lang.reflect.Field[] blurVisibleFieldHolder = new java.lang.reflect.Field[]{null};

            // Hook Vivo OriginOS native SurfaceFlinger real-time material blur on ContainerAnimatorCommon
            try {
                java.lang.reflect.Method ubaMethod = null;
                for (Class<?> c = animCls; c != null && c != Object.class; c = c.getSuperclass()) {
                    try {
                        ubaMethod = c.getDeclaredMethod("updateBlurAppearance", boolean.class);
                        ubaMethod.setAccessible(true);
                        break;
                    } catch (Throwable ignored) {}
                }
                for (Class<?> c = animCls; c != null && c != Object.class; c = c.getSuperclass()) {
                    try {
                        java.lang.reflect.Field bvf = c.getDeclaredField("mBlurVisible");
                        bvf.setAccessible(true);
                        blurVisibleFieldHolder[0] = bvf;
                        break;
                    } catch (Throwable ignored) {}
                }
                if (ubaMethod != null) {
                    updateBlurMethodHolder[0] = ubaMethod;
                    XposedBridge.hookMethod(ubaMethod, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (HookPrefs.liquidGlass && param.args != null && param.args.length > 0 && param.args[0] instanceof Boolean) {
                                param.args[0] = Boolean.FALSE;
                            }
                            vivoMaterialActive[0] = false;
                        }
                    });
                    vivoMaterialHooked[0] = true;
                    XposedBridge.log("[OIB_LG] Hooked OriginOS native updateBlurAppearance");
                }
            } catch (Throwable t) {
                XposedBridge.log("[OIB_LG] updateBlurAppearance hook err: " + t);
            }

            // Tune Vivo View.setMaterialCustomized(10/13/14 args) for DynamicCapsuleContainer to match Liquid Glass sliders
            try {
                Class<?> viewCls = android.view.View.class;
                int[] argCounts = new int[]{10, 13, 14};
                for (final int ac : argCounts) {
                    Class<?>[] sig;
                    if (ac == 10) {
                        sig = new Class<?>[]{float.class, float.class, int.class, float.class, int.class, int.class, float.class, int.class, float.class, int.class};
                    } else if (ac == 13) {
                        sig = new Class<?>[]{float.class, float.class, int.class, float.class, int.class, int.class, float.class, int.class, int.class, float.class, int.class, float.class, int.class};
                    } else {
                        sig = new Class<?>[]{float.class, float.class, int.class, float.class, int.class, int.class, float.class, int.class, int.class, float.class, int.class, float.class, int.class, int.class};
                    }
                    try {
                        java.lang.reflect.Method mc = viewCls.getDeclaredMethod("setMaterialCustomized", sig);
                        final int finalOpIdx = (ac == 10) ? 8 : 11;
                        XposedBridge.hookMethod(mc, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!HookPrefs.liquidGlass) return;
                                Object recv = param.thisObject;
                                if (!(recv instanceof View)) return;
                                Object tracked = lastIslandContainerRef[0] != null ? lastIslandContainerRef[0].get() : null;
                                if (recv != tracked && !recv.getClass().getSimpleName().contains("DynamicCapsuleContainer")) return;
                                // args[0]=blurRadius: Vivo SurfaceFlinger downsamples backdrop before blurring; values <0.35 expose blocky macro-pixels.
                                // Smooth native dock/widget range is 0.38..1.45 (where 1.0 ~= 16px Gaussian equivalent).
                                float blurR = 0.38f + (Math.max(0, Math.min(30, HookPrefs.lgBlur)) / 30f) * 1.07f;
                                float sat = 0.0f;
                                // Never paint opaque milky white (0xFFFFFFFF): dark obsidian for dark mode, ultra-clear neutral dark at 0.12f floor for crystal mode
                                int maskCol = HookPrefs.lgDarkTone ? 0xFF07090E : 0xFF0E121B;
                                float maskOp = HookPrefs.lgDarkTone
                                        ? Math.max(0.16f, Math.min(0.68f, (HookPrefs.lgTintAlpha / 100f) * 1.15f))
                                        : Math.max(0.12f, Math.min(0.24f, (HookPrefs.lgTintAlpha / 100f) * 0.55f));
                                param.args[0] = blurR;
                                param.args[1] = sat;
                                param.args[2] = maskCol;
                                param.args[3] = maskOp;
                                param.args[6] = 0.0f;
                                if (ac >= 13) param.args[9] = 0.0f;
                                param.args[finalOpIdx] = 1.0f;
                                vivoMaterialActive[0] = true;
                            }
                        });
                    } catch (Throwable ignored) {}
                }
                // Prevent Vivo from freezing live blur into a static screenshot on DynamicCapsuleContainer
                try {
                    java.lang.reflect.Method recM = viewCls.getDeclaredMethod("setRecorderBlurredBackground", boolean.class);
                    XposedBridge.hookMethod(recM, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!HookPrefs.liquidGlass) return;
                            Object recv = param.thisObject;
                            if (!(recv instanceof View)) return;
                            Object tracked = lastIslandContainerRef[0] != null ? lastIslandContainerRef[0].get() : null;
                            if (recv == tracked || recv.getClass().getSimpleName().contains("DynamicCapsuleContainer")) {
                                param.args[0] = Boolean.FALSE;
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            } catch (Throwable ignored) {}

            XposedHelpers.findAndHookMethod(animCls, "getPaintColor", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (HookPrefs.liquidGlass) {
                        param.setResult(0x00000000);
                    } else if (HookPrefs.pillAlpha < 100) {
                        int c = (Integer) param.getResult();
                        int a = Math.round(Color.alpha(c) * (HookPrefs.pillAlpha / 100f));
                        param.setResult(ColorUtils.withAlpha(c, a));
                    }
                }
            });

            final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            glowPaint.setStyle(Paint.Style.STROKE);

            final Paint runnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            runnerPaint.setStyle(Paint.Style.STROKE);
            runnerPaint.setStrokeCap(Paint.Cap.ROUND);

            final Paint spotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            spotPaint.setStyle(Paint.Style.FILL);

            final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            rimPaint.setStyle(Paint.Style.STROKE);

            final Paint waveBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            waveBgPaint.setStyle(Paint.Style.STROKE);
            waveBgPaint.setStrokeCap(Paint.Cap.ROUND);
            waveBgPaint.setColor(0x42FFFFFF);

            final Paint waveFgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            waveFgPaint.setStyle(Paint.Style.STROKE);
            waveFgPaint.setStrokeCap(Paint.Cap.ROUND);
            waveFgPaint.setStrokeJoin(Paint.Join.ROUND);

            final Path wavePath = new Path();
            final Path runnerSeg = new Path();
            final Path insetPath = new Path();
            final RectF insetRect = new RectF();
            final android.graphics.Rect clipB = new android.graphics.Rect();
            final android.graphics.Matrix rainbowMatrix = new android.graphics.Matrix();
            final PathMeasure pm = new PathMeasure();
            final float[] headPos = new float[2];
            final float[] tailPos = new float[2];
            final java.util.HashMap<Integer, BlurMaskFilter> blurCache = new java.util.HashMap<>();
            final float[] glowEnv = new float[]{0f};
            final long[] lastGlowEnvMs = new long[]{0L};

            final LiquidGlassEngine liquidGlassEngine = new LiquidGlassEngine();
            final java.lang.reflect.Field[][] extraCapFieldsHolder = new java.lang.reflect.Field[1][];
            final boolean[] extraCapScanned = new boolean[]{false};
            // Elastic stretch physics state: [prevW, prevH, jX, vX, jY, vY, pullX, pullY]
            final float[] physState = new float[]{0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f};
            final long[] physLastMs = new long[]{0L};
            final String cometAgsl =
                    "uniform float4 box;\n"
                  + "uniform float radius;\n"
                  + "uniform float2 centerPt;\n"
                  + "uniform float halfLen;\n"
                  + "uniform float4 colEdge;\n"
                  + "uniform float4 colMid;\n"
                  + "float arcPos(float2 p) {\n"
                  + "    float L = box.x; float T = box.y; float R = box.z; float B = box.w;\n"
                  + "    float cy = 0.5 * (T + B);\n"
                  + "    float r = max(1.0, radius);\n"
                  + "    float straight = max(0.0, (R - L) - 2.0 * r);\n"
                  + "    float arc = 3.14159265 * r;\n"
                  + "    if (p.x > R - r) {\n"
                  + "        float a = atan(p.y - cy, p.x - (R - r));\n"
                  + "        return straight + (a + 1.5707963) * r;\n"
                  + "    } else if (p.x < L + r) {\n"
                  + "        float a = atan(p.y - cy, p.x - (L + r));\n"
                  + "        if (a < 0.0) a += 6.2831853;\n"
                  + "        return 2.0 * straight + arc + (a - 1.5707963) * r;\n"
                  + "    } else if (p.y <= cy) {\n"
                  + "        return clamp(p.x - (L + r), 0.0, straight);\n"
                  + "    } else {\n"
                  + "        return straight + arc + clamp((R - r) - p.x, 0.0, straight);\n"
                  + "    }\n"
                  + "}\n"
                  + "half4 main(float2 coord) {\n"
                  + "    float r = max(1.0, radius);\n"
                  + "    float straight = max(0.0, (box.z - box.x) - 2.0 * r);\n"
                  + "    float perim = max(1.0, 2.0 * straight + 6.2831853 * r);\n"
                  + "    float s = arcPos(coord);\n"
                  + "    float cs = arcPos(centerPt);\n"
                  + "    float d = mod(s - cs + 0.5 * perim, perim) - 0.5 * perim;\n"
                  + "    float u = clamp(abs(d) / max(1.0, halfLen), 0.0, 1.0);\n"
                  + "    float env = pow(max(0.0, cos(u * 1.5707963)), 1.55);\n"
                  + "    float4 c = mix(colMid, colEdge, smoothstep(0.0, 0.72, u));\n"
                  + "    float a = c.a * env;\n"
                  + "    return half4(half3(c.rgb * a), half(a));\n"
                  + "}\n";
            final android.graphics.RuntimeShader[] cometShaderHolder = new android.graphics.RuntimeShader[1];
            final boolean[] cometShaderTried = new boolean[]{false};

            XposedHelpers.findAndHookMethod(animCls, "drawBounds", Canvas.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Canvas canvas = (Canvas) param.args[0];
                        if (canvas == null) return;
                        Object mainCap = XposedHelpers.getObjectField(param.thisObject, "mMainCapsule");
                        Object containerObj = XposedHelpers.getObjectField(param.thisObject, "mContainer");
                        Object bean = XposedHelpers.getObjectField(param.thisObject, "mainIslandInfo");
                        if (mainCap == null || !(containerObj instanceof View)) {
                            liquidGlassEngine.hideNativeBlur();
                            return;
                        }

                        View container = (View) containerObj;
                        Context ctx = container.getContext();
                        HookPrefs.setContainer(container);
                        HookPrefs.ensureInit(ctx);
                        ensureSystemReceivers(ctx);

                        Path boundsPath = (Path) XposedHelpers.callMethod(mainCap, "getBoundsPath");
                        RectF rect = (RectF) XposedHelpers.callMethod(mainCap, "getDisplayRect");
                        if (boundsPath == null || rect == null || rect.width() < 12f || rect.height() < 12f) {
                            liquidGlassEngine.hideNativeBlur();
                            return;
                        }

                        float expandFrac = 0f;
                        try {
                            expandFrac = (Float) XposedHelpers.callMethod(mainCap, "getExpandFraction");
                        } catch (Throwable ignored) {}

                        float density = container.getResources().getDisplayMetrics().density;
                        boolean isCollapsed = expandFrac < 0.05f && rect.height() < 56f * density;
                        boolean expandedNow = expandFrac > 0.55f;
                        if (expandedNow != wasExpandedState) {
                            wasExpandedState = expandedNow;
                            if (expandedNow && HookPrefs.hapticIsland) {
                                container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            }
                        }

                        boolean isMusic = isMusicBean(ctx, bean);
                        boolean playing = isMusic && MediaTracker.isPlaying(ctx);
                        boolean allowMusicFx = isMusic && (!HookPrefs.autoHideIdle || playing);
                        int accent = isMusic ? ColorUtils.currentAccentColor : 0xFF93C5FD;
                        int accent2 = isMusic ? ColorUtils.secondaryAccentColor : 0xFFA78BFA;
                        float intensity = HookPrefs.glowIntensity / 100f;

                        lastContainerExpandFrac = expandFrac;
                        lastContainerIsMusic = isMusic;
                        lastContainerPlaying = playing;
                        lastContainerAccent = accent;
                        lastContainerAccent2 = accent2;
                        ensureContainerDispatchHook(container);

                        long frameNowMs = SystemClock.uptimeMillis();
                        // Expanded card: Live Lyrics ticker + Text Edge Fades
                        if (!isCollapsed && isMusic) {
                            if ((frameNowMs - lastSeekScanMs) > 650L) {
                                lastSeekScanMs = frameNowMs;
                                if (HookPrefs.pixelWaveExpanded && expandedSeekDrawHook != null) {
                                    scanForExpandedSeekBars(container, expandedSeekDrawHook);
                                }
                                if (HookPrefs.textEdgeFade) {
                                    applyExpandedTextEdgeFades(container);
                                }
                            }
                            if (HookPrefs.lyricsSubtitle) {
                                ensureLyricsTicker(container, ctx);
                                long minInterval = HookPrefs.lyricsKaraoke ? 55L : 260L;
                                if ((frameNowMs - lastLyricsCheckMs) > minInterval) {
                                    lastLyricsCheckMs = frameNowMs;
                                    updateExpandedLyricsSubtitle(container, ctx);
                                }
                            }
                        }

                        // Rhythm / Bass engine ONLY when collapsed! Expanded island does NOT react to music.
                        boolean allowCollapsedRhythm = isCollapsed && playing;
                        boolean anyRhythmFx = HookPrefs.beatRunner || HookPrefs.beatGlowPulse
                                || HookPrefs.beatCoverBounce || HookPrefs.beatSparks
                                || HookPrefs.waveBeatSync || HookPrefs.breathingCapsule
                                || HookPrefs.equalizerGlow;
                        float bass = 0f;
                        boolean viewVisible = container.isShown();
                        if (allowCollapsedRhythm && anyRhythmFx && viewVisible) {
                            ensureAudioVisualizer();
                            bass = stepSmoothBass(frameNowMs);
                            beatEnergy = bass;
                            container.postInvalidateOnAnimation();
                        } else {
                            smoothBass = 0f;
                            bassTarget = 0f;
                            beatEnergy = 0f;
                            lastBassStepMs = 0L;
                            lastRunnerTimeMs = 0L;
                        }

                        // Beat Cover Bounce (cached ImageView lookup to avoid per-frame full tree walks)
                        ImageView coverIv = (cachedCoverRef[0] != null) ? cachedCoverRef[0].get() : null;
                        if (coverIv == null || !coverIv.isAttachedToWindow() || (frameNowMs - lastCoverScanMs[0]) > 600L) {
                            lastCoverScanMs[0] = frameNowMs;
                            coverIv = findCoverImageView(container);
                            cachedCoverRef[0] = (coverIv != null) ? new java.lang.ref.WeakReference<ImageView>(coverIv) : null;
                        }
                        if (HookPrefs.beatCoverBounce && allowCollapsedRhythm) {
                            if (coverIv != null && coverIv.getTag(TAG_ACTIVE_ANIM) == null) {
                                if (coverIv.getParent() instanceof ViewGroup) {
                                    ((ViewGroup) coverIv.getParent()).setClipChildren(false);
                                }
                                float bs = 1f + 0.14f * Math.min(1.2f, bass);
                                coverIv.setScaleX(bs);
                                coverIv.setScaleY(bs);
                            }
                        } else if (HookPrefs.coverMotion == 0 || !isCollapsed) {
                            if (coverIv != null && coverIv.getTag(TAG_ACTIVE_ANIM) == null
                                    && (coverIv.getScaleX() != 1f || coverIv.getScaleY() != 1f)) {
                                coverIv.setScaleX(1f);
                                coverIv.setScaleY(1f);
                            }
                        }

                        // Harmonized Breathing + Liquid Glass Elastic Stretch Physics (coupled to OriginOS native rect velocity + touch)
                        float baseBreathS = 1f;
                        if (HookPrefs.breathingCapsule && allowCollapsedRhythm) {
                            float bp = HookPrefs.breathingPower / 100f;
                            baseBreathS = 1f + Math.min(0.085f, 0.055f * bp * Math.min(1.25f, bass));
                        }
                        float lgStretchBoost = 1f;
                        if (HookPrefs.lgPhysics) {
                            float dtP = (physLastMs[0] == 0L) ? 0.016f : Math.min(0.04f, Math.max(0.004f, (frameNowMs - physLastMs[0]) / 1000f));
                            physLastMs[0] = frameNowMs;
                            float curW = rect.width();
                            float curH = rect.height();
                            float sizeVel = 0f;
                            if (physState[0] > 8f && physState[1] > 8f) {
                                float dw = Math.abs(curW - physState[0]) / Math.max(48f, curW);
                                float dh = Math.abs(curH - physState[1]) / Math.max(24f, curH);
                                sizeVel = Math.min(1f, (dw + dh) * 3.5f);
                            }
                            physState[0] = curW;
                            physState[1] = curH;

                            if (isCollapsed) {
                                // Only apply tactile touch squish/stretch when collapsed; NEVER touch translationX/Y or fight OriginOS expand/collapse!
                                float tTargetX = 0f;
                                if (lgTouchActive) {
                                    float normDx = Math.abs(lgTouchDx) / Math.max(1f, 80f * density);
                                    float dragMag = normDx / (1f + normDx);
                                    tTargetX = 0.045f + dragMag * 0.04f;
                                }
                                float ax = 260f * (tTargetX - physState[2]) - 18f * physState[3];
                                physState[3] += ax * dtP;
                                physState[2] = Math.max(-0.055f, Math.min(0.085f, physState[2] + physState[3] * dtP));

                                float sx = baseBreathS * (1f + physState[2]);
                                float sy = baseBreathS / Math.max(0.92f, 1f + physState[2] * 0.85f);
                                container.setPivotX(rect.centerX());
                                container.setPivotY(rect.centerY());
                                container.setScaleX(Math.max(0.93f, Math.min(1.09f, sx)));
                                container.setScaleY(Math.max(0.93f, Math.min(1.09f, sy)));

                                float energy = Math.abs(physState[2]) + Math.abs(physState[3]) * 0.05f;
                                lgStretchBoost = 1f + Math.min(0.45f, (energy * 3.5f) + sizeVel * 0.35f);
                                if (viewVisible && (lgTouchActive || energy > 0.002f)) {
                                    container.postInvalidateOnAnimation();
                                }
                            } else {
                                // Expanding / expanded: let OriginOS native spring physics run 100% untouched; only boost optical glass refraction!
                                physState[2] = 0f;
                                physState[3] = 0f;
                                if (container.getScaleX() != 1f || container.getScaleY() != 1f) {
                                    container.setScaleX(1f);
                                    container.setScaleY(1f);
                                }
                                lgStretchBoost = 1f + Math.min(0.45f, sizeVel * 0.55f);
                            }
                        } else {
                            physState[0] = 0f;
                            physState[1] = 0f;
                            physState[2] = 0f;
                            physState[3] = 0f;
                            physLastMs[0] = 0L;
                            if (baseBreathS != 1f) {
                                container.setPivotX(rect.centerX());
                                container.setPivotY(rect.centerY());
                                container.setScaleX(baseBreathS);
                                container.setScaleY(baseBreathS);
                            } else if (container.getScaleX() != 1f || container.getScaleY() != 1f) {
                                container.setScaleX(1f);
                                container.setScaleY(1f);
                            }
                        }

                        if (HookPrefs.liquidGlass || HookPrefs.lgAuraGlow || HookPrefs.glowEnabled || HookPrefs.beatGlowPulse || HookPrefs.compactShadow || HookPrefs.beatRunner || HookPrefs.rainbowBorder) {
                            if (container instanceof ViewGroup) {
                                ViewGroup cVg = (ViewGroup) container;
                                if (cVg.getClipChildren()) cVg.setClipChildren(false);
                                if (cVg.getClipToPadding()) cVg.setClipToPadding(false);
                            }
                            android.view.ViewParent vp = container.getParent();
                            for (int lvl = 0; lvl < 6 && vp instanceof ViewGroup; lvl++) {
                                ViewGroup pVg = (ViewGroup) vp;
                                if (pVg.getClipChildren()) pVg.setClipChildren(false);
                                if (pVg.getClipToPadding()) pVg.setClipToPadding(false);
                                vp = pVg.getParent();
                            }
                        }

                        float availEdge = 16f * density;
                        float availBot = 16f * density;
                        if (canvas.getClipBounds(clipB) && !clipB.isEmpty()) {
                            float availTop = Math.max(1f, rect.top - clipB.top);
                            availBot = Math.max(1f, clipB.bottom - rect.bottom);
                            availEdge = Math.min(availTop, availBot);
                        }

                        // OriginOS 7 Atmospheric Touch Aura state (12s safety timeout + 740ms wave + live breathing hold/drag glow)
                        if (lgTouchActive && (frameNowMs - lgTouchLastEvMs) > 12000L) {
                            lgTouchActive = false;
                            lgTouchFromRoot = false;
                        }
                        float auraProgress = 0f;
                        float auraAlpha = 0f;
                        float auraHold = 0f;
                        int auraCol1 = isMusic ? liftAuraColor(accent) : 0xFF7DD3FC;
                        int auraCol2 = isMusic ? liftAuraColor(accent2) : 0xFFC4B5FD;
                        if (HookPrefs.lgAuraGlow) {
                            long auraAge = (lgAuraStartMs > 0L) ? Math.max(0L, frameNowMs - lgAuraStartMs) : 9999L;
                            if (auraAge < 600L) {
                                float linT = auraAge / 600f;
                                auraProgress = 1f - (float) Math.pow(1f - linT, 2.4);
                                float attack = Math.min(1f, auraAge / 45f);
                                float decay = (float) Math.pow(Math.max(0f, 1f - linT), 1.65);
                                auraAlpha = attack * decay;
                            } else if (lgTouchActive) {
                                auraProgress = ((frameNowMs - lgTouchDownMs) % 3200L) / 3200f;
                            }
                            float holdTarget = lgTouchActive ? 1f : 0f;
                            physState[4] += (holdTarget - physState[4]) * (lgTouchActive ? 0.24f : 0.14f);
                            if (Math.abs(holdTarget - physState[4]) < 0.004f) physState[4] = holdTarget;
                            float breath = lgTouchActive ? (0.92f + 0.08f * (float) Math.sin((frameNowMs - lgTouchDownMs) * 0.0038)) : 1f;
                            auraHold = physState[4] * breath;
                            if (viewVisible && (auraAlpha > 0.004f || auraHold > 0.004f || lgTouchActive)) {
                                container.postInvalidateOnAnimation();
                            }
                        } else {
                            physState[4] = 0f;
                        }

                        // Subtle unclipped outer edge glow around capsule on touch & hold
                        if (HookPrefs.lgAuraGlow && (auraAlpha > 0.01f || auraHold > 0.01f)) {
                            float auraEnv = Math.min(1f, auraAlpha * 0.72f + auraHold * 0.62f);
                            float outerBlur = Math.min(isCollapsed ? 5.5f * density : 7.5f * density, Math.max(1.8f * density, availEdge * 0.42f));
                            float spreadT = Math.max(auraProgress, auraHold * 0.65f);
                            float maxR = Math.max(rect.width(), rect.height()) * (0.42f + 0.48f * spreadT);
                            float ax = Math.max(rect.left, Math.min(rect.right, lgTouchLocalX));
                            float ay = Math.max(rect.top, Math.min(rect.bottom, lgTouchLocalY));
                            int cCore = ColorUtils.withAlpha(0xFFFFFFFF, Math.round(92f * auraEnv));
                            int cMid = ColorUtils.withAlpha(auraCol1, Math.round(108f * auraEnv));
                            int cFar = ColorUtils.withAlpha(auraCol2, Math.round(58f * auraEnv));
                            glowPaint.setShader(new RadialGradient(
                                    ax, ay, Math.max(24f, maxR),
                                    new int[]{cCore, cMid, cFar, 0x00000000},
                                    new float[]{0f, 0.42f, 0.78f, 1f},
                                    Shader.TileMode.CLAMP));
                            glowPaint.setStrokeWidth((isCollapsed ? 2.4f : 3.2f) * density);
                            glowPaint.setMaskFilter(getCachedBlur(blurCache, outerBlur, false));
                            canvas.drawPath(boundsPath, glowPaint);
                            glowPaint.setMaskFilter(null);
                            glowPaint.setShader(null);
                            if (!HookPrefs.liquidGlass) {
                                // Subtle inner atmospheric light bloom when Liquid Glass is OFF
                                canvas.save();
                                canvas.clipPath(boundsPath);
                                spotPaint.setShader(new RadialGradient(
                                        ax, ay, Math.max(24f, maxR * 0.95f),
                                        new int[]{ColorUtils.withAlpha(0xFFFFFFFF, Math.round(75f * auraEnv)),
                                                ColorUtils.withAlpha(auraCol1, Math.round(65f * auraEnv)),
                                                0x00000000},
                                        new float[]{0f, 0.5f, 1f},
                                        Shader.TileMode.CLAMP));
                                canvas.drawPath(boundsPath, spotPaint);
                                spotPaint.setShader(null);
                                canvas.restore();
                            }
                        }

                        // Real-time Liquid Glass (GlassLayer / Kyant0 AGSL live backdrop refraction + dispersion + rim)
                        if (HookPrefs.liquidGlass) {
                            float lgRad = Math.min(rect.width(), rect.height()) * 0.5f;
                            if (!isCollapsed) lgRad = Math.min(lgRad, 28f * density);

                            float shBlur = Math.min(isCollapsed ? 3.0f * density : 7.0f * density, Math.max(1.2f * density, availEdge * 0.48f));
                            glowPaint.setShader(null);
                            glowPaint.setStrokeWidth(2.2f * density);
                            glowPaint.setMaskFilter(getCachedBlur(blurCache, shBlur, false));
                            glowPaint.setColor(isCollapsed ? 0x22000000 : 0x34000000);
                            canvas.save();
                            canvas.translate(0f, Math.min(1.2f * density, availBot * 0.2f));
                            canvas.drawPath(boundsPath, glowPaint);
                            canvas.restore();
                            glowPaint.setMaskFilter(null);

                            if (!isCollapsed) {
                                int sSig = (Math.round(rect.width()) * 31) ^ (Math.round(rect.height()) * 17) ^ ((container instanceof ViewGroup) ? ((ViewGroup) container).getChildCount() : 0);
                                if (sSig != lastStripSig[0]) {
                                    lastStripSig[0] = sSig;
                                    stripExpandedCardOpaqueBg(container, true, rect.width(), rect.height(), 0);
                                }
                            }

                            int tintAlpha = Math.max(0, Math.min(255, Math.round(255f * (HookPrefs.lgTintAlpha / 100f))));
                            int lgTint = HookPrefs.lgDarkTone
                                    ? ((tintAlpha << 24) | 0x0E121A)
                                    : ((tintAlpha << 24) | 0xFFFFFF);
                            float caustLevel = HookPrefs.lgCaustics ? (0.85f + Math.min(0.55f, bass * 0.65f)) : 0f;
                            float grainLevel = HookPrefs.lgGrain ? 0.032f : 0.006f;
                            liquidGlassEngine.setExtraEffects(caustLevel, grainLevel, HookPrefs.lgGyroSpec);
                            liquidGlassEngine.setTouchAura(
                                    lgTouchLocalX - rect.left, lgTouchLocalY - rect.top,
                                    auraProgress, auraAlpha, auraHold, auraCol1, auraCol2);
                            float effRefMul = (HookPrefs.lgRefraction / 100f) * lgStretchBoost;
                            lastIslandContainerRef[0] = new java.lang.ref.WeakReference<View>(container);
                            if (vivoMaterialHooked[0] && updateBlurMethodHolder[0] != null) {
                                int matSig = 1
                                        | ((HookPrefs.lgRefractLive ? 1 : 0) << 1)
                                        | ((HookPrefs.lgDarkTone ? 1 : 0) << 2)
                                        | (HookPrefs.lgBlur << 3)
                                        | (HookPrefs.lgTintAlpha << 9)
                                        | (HookPrefs.lgSaturation << 16);
                                if (matSig != lastMaterialSig[0]) {
                                    lastMaterialSig[0] = matSig;
                                    try {
                                        if (blurVisibleFieldHolder[0] != null) {
                                            blurVisibleFieldHolder[0].setBoolean(param.thisObject, false);
                                        }
                                        updateBlurMethodHolder[0].invoke(param.thisObject, Boolean.FALSE);
                                    } catch (Throwable ignored) {}
                                }
                            }
                            boolean drewRealGlass = liquidGlassEngine.drawNative(
                                    canvas, container, boundsPath, rect, lgRad, density, isCollapsed, lgTint,
                                    (float) HookPrefs.lgBlur,
                                    effRefMul,
                                    HookPrefs.lgEdgeWidth / 100f,
                                    HookPrefs.lgDispersion / 100f,
                                    HookPrefs.lgRim / 100f,
                                    true,
                                    HookPrefs.lgRefractLive);
                            boolean usedNativeBlur = drewRealGlass;
                            if (!drewRealGlass) {
                                spotPaint.setMaskFilter(null);
                                spotPaint.setShader(null);
                                spotPaint.setColor(isCollapsed ? 0x24FFFFFF : 0x3A10141C);
                                canvas.drawPath(boundsPath, spotPaint);
                            }


                            // Also render Liquid Glass on secondary capsule (circular dot on left/right when 2 islands active)
                            if (!extraCapScanned[0]) {
                                extraCapScanned[0] = true;
                                java.util.ArrayList<java.lang.reflect.Field> found = new java.util.ArrayList<>();
                                Class<?> scanCls = param.thisObject.getClass();
                                Class<?> capCls = mainCap.getClass();
                                while (scanCls != null && scanCls != Object.class) {
                                    for (java.lang.reflect.Field f : scanCls.getDeclaredFields()) {
                                        if ("mMainCapsule".equals(f.getName())) continue;
                                        if (capCls.isAssignableFrom(f.getType())) {
                                            f.setAccessible(true);
                                            found.add(f);
                                        }
                                    }
                                    scanCls = scanCls.getSuperclass();
                                }
                                extraCapFieldsHolder[0] = found.toArray(new java.lang.reflect.Field[0]);
                            }
                            boolean drewAnySub = false;
                            java.lang.reflect.Field[] extraCaps = extraCapFieldsHolder[0];
                            if (extraCaps != null) {
                                for (java.lang.reflect.Field cf : extraCaps) {
                                    try {
                                        Object subCap = cf.get(param.thisObject);
                                        if (subCap == null || subCap == mainCap) continue;
                                        Path subPath = (Path) XposedHelpers.callMethod(subCap, "getBoundsPath");
                                        RectF subRect = (RectF) XposedHelpers.callMethod(subCap, "getDisplayRect");
                                        if (subPath == null || subRect == null || subRect.width() < 14f || subRect.height() < 14f) continue;
                                        // Must sit strictly outside the main pill horizontally (ignores Vivo's internal camera/transition circle!)
                                        boolean strictlySeparate = (subRect.right <= rect.left + 2f) || (subRect.left >= rect.right - 2f);
                                        if (!strictlySeparate) continue;
                                        float subRad = Math.min(subRect.width(), subRect.height()) * 0.5f;
                                        glowPaint.setShader(null);
                                        glowPaint.setStrokeWidth(2.0f * density);
                                        glowPaint.setMaskFilter(getCachedBlur(blurCache, shBlur, false));
                                        glowPaint.setColor(0x22000000);
                                        canvas.drawPath(subPath, glowPaint);
                                        glowPaint.setMaskFilter(null);
                                        boolean subTouched = (auraAlpha > 0.005f || auraHold > 0.005f)
                                                && lgTouchLocalX >= subRect.left - 24f && lgTouchLocalX <= subRect.right + 24f
                                                && lgTouchLocalY >= subRect.top - 24f && lgTouchLocalY <= subRect.bottom + 24f;
                                        liquidGlassEngine.setTouchAura(
                                                lgTouchLocalX - subRect.left, lgTouchLocalY - subRect.top,
                                                auraProgress, subTouched ? auraAlpha : 0f, subTouched ? auraHold : 0f,
                                                auraCol1, auraCol2);
                                        drewAnySub = true;
                                        boolean drewSub = false;
                                        if (usedNativeBlur && vivoMaterialHooked[0] && vivoMaterialActive[0]) {
                                            liquidGlassEngine.drawGlassOverlay(
                                                    canvas, container, subPath, subRect, subRad, density, true, lgTint,
                                                    effRefMul,
                                                    HookPrefs.lgEdgeWidth / 100f,
                                                    HookPrefs.lgDispersion / 100f,
                                                    HookPrefs.lgRim / 100f,
                                                    false, false);
                                            drewSub = true;
                                        } else if (usedNativeBlur) {
                                            drewSub = liquidGlassEngine.drawNative(
                                                    canvas, container, subPath, subRect, subRad, density, true, lgTint,
                                                    (float) HookPrefs.lgBlur,
                                                    effRefMul,
                                                    HookPrefs.lgEdgeWidth / 100f,
                                                    HookPrefs.lgDispersion / 100f,
                                                    HookPrefs.lgRim / 100f,
                                                    false,
                                                    HookPrefs.lgRefractLive);
                                        }
                                        if (!drewSub) {
                                            spotPaint.setMaskFilter(null);
                                            spotPaint.setShader(null);
                                            spotPaint.setColor(0x24FFFFFF);
                                            canvas.drawPath(subPath, spotPaint);
                                        }
                                    } catch (Throwable ignored) {}
                                }
                            }

                            if (!drewAnySub) {
                                liquidGlassEngine.hideSubNativeBlur();
                            }
                            if (!viewVisible) {
                                liquidGlassEngine.pauseSensor();
                            } else if (!usedNativeBlur || HookPrefs.lgCaustics || liquidGlassEngine.isGyroActive() || auraAlpha > 0.004f || auraHold > 0.004f) {
                                container.postInvalidateOnAnimation();
                            }
                        } else {
                            liquidGlassEngine.hideNativeBlur();
                            liquidGlassEngine.pauseSensor();
                            liquidGlassEngine.clearVivoViewGlass(container);
                            lastStripSig[0] = Integer.MIN_VALUE;
                            if (vivoMaterialHooked[0] && lastMaterialSig[0] != 0 && updateBlurMethodHolder[0] != null) {
                                lastMaterialSig[0] = 0;
                                vivoMaterialActive[0] = false;
                                try {
                                    if (blurVisibleFieldHolder[0] != null) {
                                        blurVisibleFieldHolder[0].setBoolean(param.thisObject, isCollapsed);
                                    }
                                    updateBlurMethodHolder[0].invoke(param.thisObject, !isCollapsed);
                                } catch (Throwable ignored) {}
                            }
                            if (!isCollapsed) {
                                stripExpandedCardOpaqueBg(container, false, rect.width(), rect.height(), 0);
                            }
                        }
                        if (HookPrefs.compactShadow) {
                            float csBlur = Math.min(isCollapsed ? 3.8f * density : 8.5f * density, Math.max(1.5f * density, availEdge * 0.52f));
                            glowPaint.setShader(null);
                            glowPaint.setStrokeWidth(3.5f * density);
                            glowPaint.setMaskFilter(getCachedBlur(blurCache, csBlur, false));
                            glowPaint.setColor(0x48000000);
                            canvas.drawPath(boundsPath, glowPaint);
                            glowPaint.setMaskFilter(null);
                        }

                        if (HookPrefs.spotGlow && isCollapsed && allowMusicFx) {
                            canvas.save();
                            canvas.clipPath(boundsPath);
                            float t = (frameNowMs % 8000L) / 8000f;
                            float cx1 = rect.left + rect.width() * (0.25f + 0.16f * (float) Math.sin(t * Math.PI * 2));
                            float cy1 = rect.centerY();
                            float r1 = Math.max(rect.width() * 0.45f, rect.height());
                            spotPaint.setShader(new RadialGradient(cx1, cy1, r1,
                                    ColorUtils.withAlpha(accent, 95), 0x00000000, Shader.TileMode.CLAMP));
                            canvas.drawPath(boundsPath, spotPaint);

                            float cx2 = rect.right - rect.width() * (0.25f + 0.16f * (float) Math.cos(t * Math.PI * 2));
                            spotPaint.setShader(new RadialGradient(cx2, cy1, r1,
                                    ColorUtils.withAlpha(accent2, 85), 0x00000000, Shader.TileMode.CLAMP));
                            canvas.drawPath(boundsPath, spotPaint);
                            spotPaint.setShader(null);
                            canvas.restore();
                            if (playing && viewVisible) container.postInvalidateDelayed(50L);
                        }

                        if (HookPrefs.expandedTint && !isCollapsed && allowMusicFx) {
                            canvas.save();
                            canvas.clipPath(boundsPath);
                            spotPaint.setShader(new LinearGradient(
                                    rect.left, rect.top, rect.right, rect.bottom,
                                    ColorUtils.withAlpha(accent, 55),
                                    ColorUtils.withAlpha(accent2, 35),
                                    Shader.TileMode.CLAMP));
                            canvas.drawPath(boundsPath, spotPaint);
                            spotPaint.setShader(null);
                            canvas.restore();
                        }

                        boolean activeBeatGlow = HookPrefs.beatGlowPulse && allowCollapsedRhythm;
                        float targetGlowMul = activeBeatGlow
                                ? (0.45f + 1.30f * Math.min(1.2f, bass))
                                : ((HookPrefs.glowEnabled && allowMusicFx) ? 1.0f : 0f);
                        float gDt = lastGlowEnvMs[0] == 0L ? 0.016f : Math.min(0.08f, (frameNowMs - lastGlowEnvMs[0]) / 1000f);
                        lastGlowEnvMs[0] = frameNowMs;
                        float envRate = activeBeatGlow ? 16f : 7.5f;
                        glowEnv[0] += (targetGlowMul - glowEnv[0]) * Math.min(1f, gDt * envRate);
                        if (Math.abs(glowEnv[0] - targetGlowMul) < 0.008f) glowEnv[0] = targetGlowMul;

                        if (glowEnv[0] > 0.01f) {
                            float bassBoost = activeBeatGlow ? Math.min(1.2f, bass) : 0f;
                            float maxSafeBlur = Math.max(1.6f * density, availEdge * 0.50f);
                            float desiredBlur = (isCollapsed ? (4.4f + 2.4f * bassBoost) : (8.5f + 3.0f * bassBoost)) * density;
                            float outerBlur = Math.min(desiredBlur, maxSafeBlur);
                            int outerAlpha = Math.min(220, Math.round(165 * intensity * glowEnv[0]));
                            int innerAlpha = Math.min(245, Math.round(210 * intensity * glowEnv[0]));

                            int[] glowCols = new int[]{
                                    ColorUtils.withAlpha(accent, outerAlpha),
                                    ColorUtils.withAlpha(accent2, outerAlpha),
                                    ColorUtils.withAlpha(accent, outerAlpha)
                            };
                            SweepGradient glowGrad = new SweepGradient(rect.centerX(), rect.centerY(), glowCols, new float[]{0f, 0.5f, 1f});
                            float gInset = 0.6f * density;
                            float gRad = Math.min(rect.width(), rect.height()) * 0.5f;
                            if (!isCollapsed) gRad = Math.min(gRad, 28f * density);
                            insetRect.set(rect.left + gInset, rect.top + gInset, rect.right - gInset, rect.bottom - gInset);
                            insetPath.reset();
                            insetPath.addRoundRect(insetRect, Math.max(1f, gRad - gInset), Math.max(1f, gRad - gInset), Path.Direction.CW);

                            // Soft outer ambient bloom (Blur.NORMAL clamped to headroom — never flat-clipped, no hollow seam)
                            glowPaint.setShader(glowGrad);
                            glowPaint.setStrokeWidth((2.4f + 1.2f * bassBoost) * density);
                            glowPaint.setMaskFilter(getCachedBlur(blurCache, outerBlur, false));
                            canvas.drawPath(insetPath, glowPaint);

                            // Tight luminous edge hug seamlessly blending into the pill rim
                            int[] edgeCols = new int[]{
                                    ColorUtils.withAlpha(accent, innerAlpha),
                                    ColorUtils.withAlpha(accent2, innerAlpha),
                                    ColorUtils.withAlpha(accent, innerAlpha)
                            };
                            glowPaint.setShader(new SweepGradient(rect.centerX(), rect.centerY(), edgeCols, new float[]{0f, 0.5f, 1f}));
                            glowPaint.setStrokeWidth((1.3f + 0.5f * bassBoost) * density);
                            glowPaint.setMaskFilter(getCachedBlur(blurCache, Math.min(1.8f * density, maxSafeBlur * 0.6f), false));
                            canvas.drawPath(insetPath, glowPaint);

                            glowPaint.setShader(null);
                            glowPaint.setMaskFilter(null);
                            if (viewVisible && (activeBeatGlow || Math.abs(glowEnv[0] - targetGlowMul) > 0.008f)) {
                                container.postInvalidateOnAnimation();
                            }
                        }

                        float insetRad = Math.min(rect.width(), rect.height()) * 0.5f;
                        if (!isCollapsed) insetRad = Math.min(insetRad, 28f * density);

                        if (HookPrefs.rainbowBorder && (!HookPrefs.autoHideIdle || playing || !isMusic)) {
                            long period = Math.max(800L, Math.round(4000f / Math.max(0.25f, HookPrefs.rainbowSpeed / 100f)));
                            float angle = ((frameNowMs % period) / (float) period) * 360f;
                            int rAlpha = Math.max(70, Math.min(255, Math.round(255 * Math.max(0.35f, intensity))));
                            int[] cols = new int[]{
                                    (rAlpha << 24) | 0xFF4D6D,
                                    (rAlpha << 24) | 0xFFBE0B,
                                    (rAlpha << 24) | 0x00F5D4,
                                    (rAlpha << 24) | 0x3A86FF,
                                    (rAlpha << 24) | 0x9B5DE5,
                                    (rAlpha << 24) | 0xFF4D6D
                            };
                            SweepGradient sg = new SweepGradient(rect.centerX(), rect.centerY(), cols, null);
                            rainbowMatrix.reset();
                            rainbowMatrix.postRotate(angle, rect.centerX(), rect.centerY());
                            sg.setLocalMatrix(rainbowMatrix);
                            float rStroke = 1.8f * density;
                            insetRect.set(rect.left + rStroke * 0.5f, rect.top + rStroke * 0.5f,
                                    rect.right - rStroke * 0.5f, rect.bottom - rStroke * 0.5f);
                            insetPath.reset();
                            insetPath.addRoundRect(insetRect, Math.max(1f, insetRad - rStroke * 0.5f),
                                    Math.max(1f, insetRad - rStroke * 0.5f), Path.Direction.CW);
                            rimPaint.setStrokeWidth(rStroke);
                            rimPaint.setShader(sg);
                            canvas.drawPath(insetPath, rimPaint);
                            rimPaint.setShader(null);
                            if (viewVisible) container.postInvalidateOnAnimation();
                        }

                        if (HookPrefs.beatRunner && allowCollapsedRhythm && viewVisible) {
                            float cInset = 0.65f * density;
                            insetRect.set(rect.left + cInset, rect.top + cInset, rect.right - cInset, rect.bottom - cInset);
                            insetPath.reset();
                            insetPath.addRoundRect(insetRect, Math.max(1f, insetRad - cInset), Math.max(1f, insetRad - cInset), Path.Direction.CW);
                            pm.setPath(insetPath, false);
                            float len = pm.getLength();
                            if (len > 0f) {
                                float dt = lastRunnerTimeMs == 0L ? 0.016f : Math.min(0.08f, (frameNowMs - lastRunnerTimeMs) / 1000f);
                                lastRunnerTimeMs = frameNowMs;

                                float spdMul = Math.max(0.25f, HookPrefs.cometSpeed / 100f);
                                float lenMul = Math.max(0.35f, HookPrefs.cometLength / 100f);
                                float bassClamped = HookPrefs.cometRhythmMode ? Math.min(1.2f, bass) : 0f;

                                float topCenterDist = findTopCenterDistance(pm, len, rect);
                                float curDist = (topCenterDist + runnerPhase * len) % len;
                                float[] curTan = new float[2];
                                float cornerDamp = 1.0f;
                                if (pm.getPosTan(curDist, null, curTan)) {
                                    cornerDamp = 1.0f - 0.55f * Math.min(1f, Math.abs(curTan[1]));
                                }
                                float midSurge = 0.5f - 0.5f * (float) Math.cos(2.0 * Math.PI * runnerPhase);
                                float topCurveBoost = 0.72f + 0.40f * midSurge;
                                float baseSpeed = HookPrefs.cometRhythmMode
                                        ? (0.10f + bassClamped * 0.34f) * spdMul
                                        : 0.19f * spdMul;
                                runnerPhase = (runnerPhase + dt * baseSpeed * topCurveBoost * cornerDamp) % 1f;

                                float rhythmBoost = HookPrefs.cometRhythmMode ? (0.10f * bassClamped) : 0f;
                                int cometCount = HookPrefs.dualComet ? 2 : 1;
                                float maxSegFrac = (cometCount == 2) ? 0.44f : 0.68f;
                                float segLen = Math.min(len * maxSegFrac, len * (0.18f + 0.08f * midSurge + rhythmBoost) * lenMul);

                                float cometMaxBlur = Math.max(1.5f * density, availEdge * 0.48f);
                                BlurMaskFilter haloBlur = getCachedBlur(blurCache, Math.min((3.2f + 1.8f * bassClamped) * density, cometMaxBlur), false);
                                float haloW = (2.8f + 1.2f * bassClamped) * density;
                                float coreW = (1.5f + 0.5f * bassClamped) * density;

                                if (!cometShaderTried[0] && Build.VERSION.SDK_INT >= 33) {
                                    cometShaderTried[0] = true;
                                    try {
                                        cometShaderHolder[0] = new android.graphics.RuntimeShader(cometAgsl);
                                    } catch (Throwable ignored) {}
                                }
                                android.graphics.RuntimeShader cShader = cometShaderHolder[0];
                                float pillR = Math.min(insetRect.width(), insetRect.height()) * 0.5f;

                                for (int ci = 0; ci < cometCount; ci++) {
                                    float phaseOff = (ci == 0) ? runnerPhase : ((runnerPhase + 0.5f) % 1f);
                                    float centerDist = (topCenterDist + phaseOff * len) % len;
                                    float startD = centerDist - segLen * 0.5f;
                                    float endD = centerDist + segLen * 0.5f;
                                    int cA = (ci == 0) ? accent : accent2;
                                    int cB = (ci == 0) ? accent2 : accent;

                                    drawPathSegmentWrapped(pm, len, startD, endD, runnerSeg);
                                    boolean gotCenter = pm.getPosTan(centerDist, headPos, null);

                                    if (cShader != null && gotCenter) {
                                        runnerPaint.setColor(0xFFFFFFFF);
                                        cShader.setFloatUniform("box", insetRect.left, insetRect.top, insetRect.right, insetRect.bottom);
                                        cShader.setFloatUniform("radius", pillR);
                                        cShader.setFloatUniform("centerPt", headPos[0], headPos[1]);
                                        cShader.setFloatUniform("halfLen", Math.max(4f, segLen * 0.5f));

                                        float haloA = Math.min(1f, 0.88f * intensity);
                                        cShader.setFloatUniform("colEdge", Color.red(cA) / 255f, Color.green(cA) / 255f, Color.blue(cA) / 255f, haloA * 0.72f);
                                        cShader.setFloatUniform("colMid", Color.red(cB) / 255f, Color.green(cB) / 255f, Color.blue(cB) / 255f, haloA);
                                        runnerPaint.setMaskFilter(haloBlur);
                                        runnerPaint.setStrokeWidth(haloW);
                                        runnerPaint.setShader(cShader);
                                        canvas.drawPath(runnerSeg, runnerPaint);

                                        float coreA = Math.min(1f, 0.98f * intensity);
                                        cShader.setFloatUniform("colEdge", Color.red(cA) / 255f, Color.green(cA) / 255f, Color.blue(cA) / 255f, coreA * 0.82f);
                                        cShader.setFloatUniform("colMid", 1f, 1f, 1f, coreA);
                                        runnerPaint.setMaskFilter(null);
                                        runnerPaint.setStrokeWidth(coreW);
                                        runnerPaint.setShader(cShader);
                                        canvas.drawPath(runnerSeg, runnerPaint);
                                        runnerPaint.setShader(null);
                                    } else {
                                        runnerPaint.setShader(null);
                                        runnerPaint.setMaskFilter(haloBlur);
                                        runnerPaint.setStrokeWidth(haloW);
                                        runnerPaint.setColor(ColorUtils.withAlpha(cA, Math.round(180 * intensity)));
                                        canvas.drawPath(runnerSeg, runnerPaint);
                                        runnerPaint.setMaskFilter(null);
                                        runnerPaint.setStrokeWidth(coreW);
                                        runnerPaint.setColor(ColorUtils.withAlpha(Color.WHITE, Math.round(230 * intensity)));
                                        canvas.drawPath(runnerSeg, runnerPaint);
                                    }
                                }
                                runnerPaint.setMaskFilter(null);
                                container.postInvalidateOnAnimation();
                            }
                        }

                        if (HookPrefs.beatSparks && allowCollapsedRhythm && viewVisible && bass > 0.14f) {
                            pm.setPath(boundsPath, false);
                            float len = pm.getLength();
                            if (len > 0f) {
                                int sparkCount = 8;
                                float tSeed = (frameNowMs % 1800L) / 1800f;
                                float bc = Math.max(0f, Math.min(1f, (bass - 0.14f) / 0.36f));
                                spotPaint.setShader(null);
                                spotPaint.setMaskFilter(getCachedBlur(blurCache, 2.8f * density, false));
                                for (int si = 0; si < sparkCount; si++) {
                                    float pos = (((float) si / sparkCount + tSeed * 0.5f) % 1f) * len;
                                    if (pm.getPosTan(pos, headPos, null)) {
                                        float r = (1.5f + 2.6f * bc) * density;
                                        int sc = (si % 3 == 0) ? Color.WHITE : ((si % 2 == 0) ? accent : accent2);
                                        spotPaint.setColor(ColorUtils.withAlpha(sc, Math.round(240 * bc * intensity)));
                                        canvas.drawCircle(headPos[0], headPos[1], r, spotPaint);
                                    }
                                }
                                spotPaint.setMaskFilter(null);
                                container.postInvalidateOnAnimation();
                            }
                        }

                        if (HookPrefs.cyberScanline && allowMusicFx) {
                            pm.setPath(boundsPath, false);
                            float len = pm.getLength();
                            if (len > 0f) {
                                float p1 = ((frameNowMs % 2200L) / 2200f) * len;
                                float p2 = (p1 + len * 0.5f) % len;
                                float arc = len * 0.12f;
                                runnerPaint.setShader(null);
                                runnerPaint.setMaskFilter(null);
                                runnerPaint.setStrokeWidth(2.0f * density);
                                runnerPaint.setColor(ColorUtils.withAlpha(accent2, Math.round(230 * intensity)));
                                drawPathSegmentWrapped(pm, len, p1 - arc, p1, runnerSeg);
                                canvas.drawPath(runnerSeg, runnerPaint);
                                runnerPaint.setColor(ColorUtils.withAlpha(accent, Math.round(230 * intensity)));
                                drawPathSegmentWrapped(pm, len, p2 - arc, p2, runnerSeg);
                                canvas.drawPath(runnerSeg, runnerPaint);
                                if (playing && viewVisible) container.postInvalidateOnAnimation();
                            }
                        }

                        if (HookPrefs.chargingGlow && isCharging) {
                            pm.setPath(boundsPath, false);
                            float len = pm.getLength();
                            if (len > 0f) {
                                float topD = findTopCenterDistance(pm, len, rect);
                                float pulse = 0.65f + 0.35f * (float) Math.sin((frameNowMs % 1600L) / 1600.0 * Math.PI * 2);
                                runnerPaint.setShader(null);
                                runnerPaint.setMaskFilter(getCachedBlur(blurCache, 3f * density, false));
                                runnerPaint.setStrokeWidth(2.4f * density);
                                runnerPaint.setColor(ColorUtils.withAlpha(0xFF10B981, Math.round(210 * pulse)));
                                drawPathSegmentWrapped(pm, len, topD, topD + len * Math.max(0.05f, batteryLevel), runnerSeg);
                                canvas.drawPath(runnerSeg, runnerPaint);
                                runnerPaint.setMaskFilter(null);
                                if (viewVisible) container.postInvalidateDelayed(45L);
                            }
                        }

                        if (HookPrefs.privacyDotGlow && torchActive) {
                            float pulse = 0.6f + 0.4f * (float) Math.sin((frameNowMs % 1000L) / 1000.0 * Math.PI * 2);
                            spotPaint.setShader(null);
                            spotPaint.setColor(ColorUtils.withAlpha(0xFF10B981, Math.round(230 * pulse)));
                            canvas.drawCircle(rect.right - 6f * density, rect.top + 6f * density, 2.6f * density, spotPaint);
                            if (viewVisible) container.postInvalidateDelayed(50L);
                        }

                        if (HookPrefs.glassRim) {
                            float gStroke = 1.1f * density;
                            insetRect.set(rect.left + gStroke * 0.5f, rect.top + gStroke * 0.5f,
                                    rect.right - gStroke * 0.5f, rect.bottom - gStroke * 0.5f);
                            insetPath.reset();
                            insetPath.addRoundRect(insetRect, Math.max(1f, insetRad - gStroke * 0.5f),
                                    Math.max(1f, insetRad - gStroke * 0.5f), Path.Direction.CW);
                            rimPaint.setStrokeWidth(gStroke);
                            int topCol = isMusic ? ColorUtils.withAlpha(accent, 150) : 0x66FFFFFF;
                            int botCol = 0x1AFFFFFF;
                            rimPaint.setShader(new LinearGradient(
                                    rect.left, rect.top, rect.right, rect.bottom,
                                    topCol, botCol, Shader.TileMode.CLAMP));
                            canvas.drawPath(insetPath, rimPaint);
                            rimPaint.setShader(null);
                        }

                        if (HookPrefs.equalizerGlow && isCollapsed && playing && viewVisible) {
                            float padX = Math.max(rect.height() * 0.56f, 18f * density);
                            float sx = rect.left + padX;
                            float ex = rect.right - padX;
                            int bars = 12;
                            if (ex > sx + bars * 3f * density) {
                                float stepW = (ex - sx) / bars;
                                float yBase = rect.bottom - 2.2f * density;
                                waveFgPaint.setShader(null);
                                waveFgPaint.setStrokeWidth(1.8f * density);
                                for (int i = 0; i < bars; i++) {
                                    float v = Math.max(0.15f, waveSnapshot[i % waveSnapshot.length]);
                                    float bh = (1.8f + v * 4.5f) * density;
                                    float bx = sx + stepW * (i + 0.5f);
                                    waveFgPaint.setColor(ColorUtils.withAlpha(i % 2 == 0 ? accent : accent2, 220));
                                    canvas.drawLine(bx, yBase, bx, yBase - bh, waveFgPaint);
                                }
                                container.postInvalidateOnAnimation();
                            }
                        }

                        // 6. Connected Pixel Squiggly Wave Progress (ONLY in collapsed state!)
                        if (HookPrefs.pixelWaveCollapsed && isCollapsed && allowMusicFx) {
                            float progress = MediaTracker.getProgress(ctx);
                            if (progress >= 0f) {
                                float padX = Math.max(rect.height() * 0.54f, 16f * density);
                                float startX = rect.left + padX;
                                float endX = rect.right - padX;
                                if (endX > startX + 12f * density) {
                                    float splitX = startX + (endX - startX) * progress;
                                    float yBase = rect.bottom - 2.6f * density;
                                    float strokeW = 1.9f * density;

                                    canvas.save();
                                    canvas.clipPath(boundsPath);

                                    if (splitX < endX) {
                                        waveBgPaint.setColor(0x28FFFFFF);
                                        waveBgPaint.setStrokeWidth(1.35f * density);
                                        canvas.drawLine(splitX, yBase, endX, yBase, waveBgPaint);
                                    }

                                    if (splitX > startX + 1f) {
                                        waveFgPaint.setShader(null);
                                        waveFgPaint.setStrokeWidth(strokeW * 2.2f);
                                        waveFgPaint.setColor(ColorUtils.withAlpha(accent, 65));

                                        float ampScale = (HookPrefs.waveAmp / 100f)
                                                * (HookPrefs.waveBeatSync ? (0.70f + 0.85f * beatEnergy) : 1f);
                                        float amp = playing ? 1.55f * density * ampScale : 0f;
                                        float lambda = 13.5f * density;
                                        float freq = (float) (2.0 * Math.PI / lambda);
                                        long periodMs = 1200L;
                                        float phase = playing ? ((SystemClock.uptimeMillis() % periodMs) / (float) periodMs) * (float) (2.0 * Math.PI) : 0f;
                                        float step = Math.max(1.2f, 1.5f * density);
                                        float taper = 5.5f * density;

                                        wavePath.reset();
                                        wavePath.moveTo(startX, yBase);
                                        for (float x = startX + step; x < splitX; x += step) {
                                            float env = Math.min(1f, (x - startX) / taper);
                                            float y = yBase + (float) Math.sin((x - startX) * freq + phase) * amp * env;
                                            wavePath.lineTo(x, y);
                                        }
                                        float tipEnv = Math.min(1f, (splitX - startX) / taper);
                                        float yTip = yBase + (float) Math.sin((splitX - startX) * freq + phase) * amp * tipEnv;
                                        wavePath.lineTo(splitX, yTip);
                                        canvas.drawPath(wavePath, waveFgPaint);

                                        waveFgPaint.setStrokeWidth(strokeW);
                                        waveFgPaint.setShader(new LinearGradient(
                                                startX, yBase, splitX, yBase,
                                                ColorUtils.withAlpha(accent2, 245),
                                                ColorUtils.withAlpha(accent, 255),
                                                Shader.TileMode.CLAMP));
                                        canvas.drawPath(wavePath, waveFgPaint);
                                        waveFgPaint.setShader(null);

                                        spotPaint.setShader(null);
                                        spotPaint.setColor(0xF2FFFFFF);
                                        canvas.drawCircle(splitX, yTip, 2.0f * density, spotPaint);
                                    }
                                    canvas.restore();

                                    if (playing) {
                                        container.postInvalidateOnAnimation();
                                    }
                                }
                            }
                        }

                        // 6B. Expanded Pixel Wave is rendered on top of children in container dispatchDraw()
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "drawBounds: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookContainerDrawing: " + t);
        }
    }

    private static BlurMaskFilter getCachedBlur(java.util.HashMap<Integer, BlurMaskFilter> cache, float radiusPx, boolean outer) {
        int q = Math.max(1, Math.min(96, Math.round(radiusPx * 2f)));
        int key = outer ? (q | 0x10000) : q;
        BlurMaskFilter f = cache.get(key);
        if (f == null) {
            if (cache.size() > 64) cache.clear();
            f = new BlurMaskFilter(q * 0.5f, outer ? BlurMaskFilter.Blur.OUTER : BlurMaskFilter.Blur.NORMAL);
            cache.put(key, f);
        }
        return f;
    }

    private static void drawPathSegmentWrapped(PathMeasure pm, float len, float start, float end, Path out) {
        out.reset();
        if (end <= start) return;
        float s = ((start % len) + len) % len;
        float e = ((end % len) + len) % len;
        if (s < e) {
            pm.getSegment(s, e, out, true);
        } else {
            pm.getSegment(s, len, out, true);
            pm.getSegment(0f, e, out, true);
        }
    }

    private static int blendColors(int c1, int c2, float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        int a = Math.round(Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * r);
        int red = Math.round(Color.red(c1) + (Color.red(c2) - Color.red(c1)) * r);
        int g = Math.round(Color.green(c1) + (Color.green(c2) - Color.green(c1)) * r);
        int b = Math.round(Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * r);
        return Color.argb(a, red, g, b);
    }

    private void hookSwipeHelper(ClassLoader cl) {
        try {
            Class<?> swipeCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.view.CapsuleSwipeHelper", cl);
            if (swipeCls == null) return;

            XposedHelpers.findAndHookMethod(swipeCls, "handleSwipe", MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        MotionEvent ev = (MotionEvent) param.args[0];
                        Object containerObj = XposedHelpers.getObjectField(param.thisObject, "mContainer");
                        Object bean = XposedHelpers.getObjectField(param.thisObject, "mTouchedBean");
                        if (!(containerObj instanceof View)) return;

                        View container = (View) containerObj;
                        handleIslandTouch(container, ev, false);
                        Context ctx = container.getContext();
                        if (!isMusicBean(ctx, bean)) return;

                        int action = ev.getActionMasked();
                        if (action == MotionEvent.ACTION_DOWN) {
                            container.setTag(TAG_SWIPE_DOWN_X, ev.getRawX());
                            container.setTag(TAG_SWIPE_DOWN_Y, ev.getRawY());
                            container.setTag(TAG_SWIPE_DOWN_T, SystemClock.uptimeMillis());
                            container.setTag(TAG_LONG_PRESS_FIRED, Boolean.FALSE);
                        } else if (action == MotionEvent.ACTION_MOVE) {
                            boolean collapsedForHold = container.getHeight() <= 68f * container.getResources().getDisplayMetrics().density;
                            if (collapsedForHold && !expWaveScrubbing && HookPrefs.longPressApp && !Boolean.TRUE.equals(container.getTag(TAG_LONG_PRESS_FIRED))) {
                                Object ox = container.getTag(TAG_SWIPE_DOWN_X);
                                Object oy = container.getTag(TAG_SWIPE_DOWN_Y);
                                Object ot = container.getTag(TAG_SWIPE_DOWN_T);
                                if (ox instanceof Float && oy instanceof Float && ot instanceof Long) {
                                    long dt = SystemClock.uptimeMillis() - (Long) ot;
                                    float dist = (float) Math.hypot(ev.getRawX() - (Float) ox, ev.getRawY() - (Float) oy);
                                    float slop = 14f * container.getResources().getDisplayMetrics().density;
                                    if (dt > 520L && dist < slop) {
                                        container.setTag(TAG_LONG_PRESS_FIRED, Boolean.TRUE);
                                        if (MediaTracker.launchPlayerApp(ctx)) {
                                            container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                            param.setResult(true);
                                        }
                                    }
                                }
                            }
                        } else if (action == MotionEvent.ACTION_UP) {
                            if (Boolean.TRUE.equals(container.getTag(TAG_LONG_PRESS_FIRED))) {
                                param.setResult(true);
                                return;
                            }
                            Object ox = container.getTag(TAG_SWIPE_DOWN_X);
                            Object oy = container.getTag(TAG_SWIPE_DOWN_Y);
                            Object ot = container.getTag(TAG_SWIPE_DOWN_T);
                            if (ox instanceof Float && oy instanceof Float && ot instanceof Long) {
                                float dx = ev.getRawX() - (Float) ox;
                                float dy = ev.getRawY() - (Float) oy;
                                long dt = SystemClock.uptimeMillis() - (Long) ot;
                                float density = container.getResources().getDisplayMetrics().density;
                                float minSwipe = 44f * density;
                                boolean isCollapsed = container.getHeight() <= 68f * density;
                                if (isCollapsed && HookPrefs.swipeSkip && dt < 500L && Math.abs(dx) > minSwipe && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                                    boolean next = dx < 0;
                                    if (MediaTracker.skipTrack(ctx, next)) {
                                        container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                                        param.setResult(true);
                                        return;
                                    }
                                }
                                if (isCollapsed && !expWaveScrubbing && HookPrefs.doubleTapPlay && dt < 240L && Math.hypot(dx, dy) < 16f * density) {
                                    long now = SystemClock.uptimeMillis();
                                    Object lastTap = container.getTag(TAG_LAST_TAP_MS);
                                    if (lastTap instanceof Long && (now - (Long) lastTap) < 340L) {
                                        container.setTag(TAG_LAST_TAP_MS, 0L);
                                        if (MediaTracker.togglePlayPause(ctx)) {
                                            container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                                            param.setResult(true);
                                        }
                                    } else {
                                        container.setTag(TAG_LAST_TAP_MS, now);
                                    }
                                }
                            }
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "swipe: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookSwipeHelper: " + t);
        }
    }

    private void hookMarquee(ClassLoader cl) {
        try {
            Class<?> tvCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.widget.IslandTextView", cl);
            if (tvCls == null) return;

            XposedHelpers.findAndHookMethod(tvCls, "marqueeIfNecessary", int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof TextView) {
                        TextView tv = (TextView) param.thisObject;
                        if (HookPrefs.infiniteMarquee) {
                            tv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
                            tv.setMarqueeRepeatLimit(-1);
                            tv.setSelected(true);
                        }
                        if (HookPrefs.textEdgeFade) {
                            applyTextEdgeFade(tv);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookMarquee: " + t);
        }
    }

    private void hookIconDimming(ClassLoader cl) {
        try {
            Class<?> leftCls = XposedHelpers.findClassIfExists(
                    "com.vivo.island.template.AtomMainIslandLeftTemplate", cl);
            if (leftCls == null) return;

            XposedHelpers.findAndHookMethod(leftCls, "updateIconDimmingState", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (HookPrefs.noIconDim) {
                        XposedHelpers.setBooleanField(param.thisObject, "mNeedsDarkenEffect", false);
                        param.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookIconDimming: " + t);
        }
    }

    private static final String ACTION_SHOW_OTP_IPC = "com.custom.originislandbeautifier.ACTION_SHOW_OTP";

    private static void handleIncomingOtpNotification(final Context ctx, android.service.notification.StatusBarNotification sbn) {
        if (ctx == null || sbn == null) return;
        HookPrefs.ensureInit(ctx);
        if (!HookPrefs.otpCopy) return;
        String pkg = sbn.getPackageName();
        if ("com.vivo.systemuiplugin".equals(pkg) || "com.custom.originislandbeautifier".equals(pkg)) return;
        Notification notif = sbn.getNotification();
        if (notif == null || notif.extras == null) return;
        android.os.Bundle ex = notif.extras;
        StringBuilder sb = new StringBuilder();
        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence bigText = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (title != null) sb.append(title).append(' ');
        if (text != null) sb.append(text).append(' ');
        if (bigText != null) sb.append(bigText).append(' ');
        try {
            android.os.Parcelable[] msgs = ex.getParcelableArray("android.messages");
            if (msgs != null) {
                for (android.os.Parcelable mp : msgs) {
                    if (mp instanceof android.os.Bundle) {
                        CharSequence mt = ((android.os.Bundle) mp).getCharSequence("text");
                        if (mt != null) sb.append(mt).append(' ');
                    }
                }
            }
        } catch (Throwable ignored) {}
        String body = sb.toString().trim();
        if (body.length() < 4) return;
        Matcher m = OTP_KW_PATTERN.matcher(body);
        String code = null;
        if (m.find()) {
            code = m.group(1);
        } else {
            String tl = title != null ? title.toString().toLowerCase() : "";
            String bl = body.toLowerCase();
            if (bl.contains("sms") || bl.contains("банк") || tl.contains("telegram")) {
                Matcher m2 = OTP_NUM_PATTERN.matcher(body);
                if (m2.find()) code = m2.group(1);
            }
        }
        long otpNow = SystemClock.uptimeMillis();
        if (code != null && (!code.equals(lastOtpCopied) || (otpNow - lastOtpCopiedMs) > 15000L)) {
            lastOtpCopied = code;
            lastOtpCopiedMs = otpNow;
            final String finalCode = code;
            android.util.Log.i("OIB_SUPERX", "OTP detected code=" + finalCode + " pkg=" + pkg + " inIsland=" + (islandClassLoader != null));
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("OTP", finalCode));
                    } catch (Throwable ignored) {}
                    if (islandClassLoader != null) {
                        NativeIslandHelper.showOtpIsland(ctx, finalCode);
                    } else {
                        try {
                            Intent fi = new Intent(ACTION_SHOW_OTP_IPC);
                            fi.setPackage("com.vivo.systemuiplugin");
                            fi.putExtra("otp_code", finalCode);
                            ctx.sendBroadcast(fi);
                        } catch (Throwable ignored) {}
                    }
                }
            });
        }
    }

    private void hookOtpNotification(ClassLoader cl) {
        XC_MethodHook otpHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    android.service.notification.StatusBarNotification sbn = null;
                    for (Object a : param.args) {
                        if (a instanceof android.service.notification.StatusBarNotification) {
                            sbn = (android.service.notification.StatusBarNotification) a;
                            break;
                        }
                    }
                    if (sbn == null) return;
                    Context ctx = param.thisObject instanceof Context ? (Context) param.thisObject : null;
                    if (ctx == null) {
                        ctx = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                    }
                    handleIncomingOtpNotification(ctx, sbn);
                    handleIncomingDownloadNotification(ctx, sbn);
                } catch (Throwable ignored) {}
            }
        };
        XC_MethodHook removeHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (!HookPrefs.downloadIsland || activeDownloadNotifKey == null) return;
                    if (param.args == null || param.args.length == 0) return;
                    android.service.notification.StatusBarNotification sbn = null;
                    for (Object a : param.args) {
                        if (a instanceof android.service.notification.StatusBarNotification) {
                            sbn = (android.service.notification.StatusBarNotification) a;
                            break;
                        }
                    }
                    if (sbn == null) return;
                    String k = sbn.getKey();
                    if (k != null && k.equals(activeDownloadNotifKey)) {
                        activeDownloadNotifKey = null;
                        Context ctx = param.thisObject instanceof Context ? (Context) param.thisObject : null;
                        if (ctx == null) {
                            ctx = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                        }
                        if (ctx != null) {
                            if (islandClassLoader != null) {
                                NativeIslandHelper.endDownloadIsland(ctx);
                            } else {
                                Intent fi = new Intent(ACTION_SHOW_DOWNLOAD_IPC).setPackage("com.vivo.systemuiplugin");
                                fi.putExtra("dl_end", true);
                                ctx.sendBroadcast(fi);
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
        };
        try {
            XposedBridge.hookAllMethods(android.service.notification.NotificationListenerService.class, "onNotificationPosted", otpHook);
            XposedBridge.hookAllMethods(android.service.notification.NotificationListenerService.class, "onNotificationRemoved", removeHook);
        } catch (Throwable ignored) {}
        String[] extraListeners = new String[]{
                "com.vivo.systemuiplugin.superx.SuperXNotificationListener",
                "com.vivo.notification.template.v2.SuperXUtils",
                "com.android.systemui.statusbar.NotificationListener"
        };
        for (String cn : extraListeners) {
            try {
                Class<?> c = XposedHelpers.findClassIfExists(cn, cl);
                if (c == null) continue;
                String mName = cn.endsWith("SuperXUtils") ? "isSuperXNotification" : "onNotificationPosted";
                XposedBridge.hookAllMethods(c, mName, otpHook);
                if (!cn.endsWith("SuperXUtils")) {
                    try { XposedBridge.hookAllMethods(c, "onNotificationRemoved", removeHook); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }
    }

    private static final String ACTION_SHOW_DOWNLOAD_IPC = "com.custom.originislandbeautifier.SHOW_DOWNLOAD_IPC";
    private static volatile String activeDownloadNotifKey = null;
    private static volatile long lastDownloadUpdateMs = 0L;
    private static volatile int lastDownloadPct = -1;
    private static volatile String lastTwsAddr = null;
    private static volatile String lastTwsName = null;
    private static volatile long lastTwsConnectedMs = 0L;
    private static volatile String lastClipText = "";
    private static volatile long lastClipMs = 0L;
    private static volatile long lastChargeWattUpdateMs = 0L;
    private static volatile Runnable chargeWattPollTask = null;

    private static void handleIncomingDownloadNotification(final Context ctx, android.service.notification.StatusBarNotification sbn) {
        if (ctx == null || sbn == null) return;
        HookPrefs.ensureInit(ctx);
        if (!HookPrefs.downloadIsland) return;
        String pkg = sbn.getPackageName();
        if ("com.vivo.systemuiplugin".equals(pkg) || "com.custom.originislandbeautifier".equals(pkg)) return;
        Notification notif = sbn.getNotification();
        if (notif == null || notif.extras == null) return;
        android.os.Bundle ex = notif.extras;
        int max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        int prog = ex.getInt(Notification.EXTRA_PROGRESS, -1);
        boolean indet = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false);
        if (max <= 0 || prog < 0 || indet) return;

        CharSequence tCs = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence subCs = ex.getCharSequence(Notification.EXTRA_TEXT);
        String title = tCs != null ? tCs.toString().trim() : "";
        String sub = subCs != null ? subCs.toString().trim() : "";
        String combined = (title + " " + sub).toLowerCase(java.util.Locale.ROOT);

        boolean isKnownDlPkg = "com.android.providers.downloads".equals(pkg)
                || "com.android.chrome".equals(pkg)
                || "com.yandex.browser".equals(pkg)
                || "com.vivo.browser".equals(pkg)
                || "com.android.vending".equals(pkg)
                || "org.telegram.messenger".equals(pkg)
                || "org.thunderdog.challegram".equals(pkg)
                || "org.mozilla.firefox".equals(pkg)
                || "com.dv.adm".equals(pkg)
                || "idm.internet.download.manager".equals(pkg);
        boolean hasDlWord = combined.contains("скач") || combined.contains("загруз")
                || combined.contains("download") || combined.contains("saving")
                || combined.contains("установ") || combined.contains("обновл")
                || combined.contains(".apk") || combined.contains(".zip")
                || combined.contains(".mp4") || combined.contains(".pdf");
        if (!isKnownDlPkg && !hasDlWord) return;

        int pct = Math.max(0, Math.min(100, Math.round((prog * 100f) / max)));
        long now = SystemClock.uptimeMillis();
        String key = sbn.getKey();
        if (key != null && key.equals(activeDownloadNotifKey)
                && pct < 100 && Math.abs(pct - lastDownloadPct) < 2 && (now - lastDownloadUpdateMs) < 400L) {
            return;
        }
        activeDownloadNotifKey = pct >= 100 ? null : key;
        lastDownloadPct = pct;
        lastDownloadUpdateMs = now;

        final String fTitle = title.isEmpty() ? "Загрузка файла" : title;
        final String fSub = sub;
        final int fPct = pct;
        if (islandClassLoader != null) {
            NativeIslandHelper.showDownloadIsland(ctx, fTitle, fPct, fSub);
        } else {
            try {
                Intent fi = new Intent(ACTION_SHOW_DOWNLOAD_IPC).setPackage("com.vivo.systemuiplugin");
                fi.putExtra("dl_title", fTitle);
                fi.putExtra("dl_sub", fSub);
                fi.putExtra("dl_pct", fPct);
                ctx.sendBroadcast(fi);
            } catch (Throwable ignored) {}
        }
    }

    private void ensureSystemReceivers(Context ctx) {
        if (systemReceiversRegistered || ctx == null) return;
        synchronized (XposedEntry.class) {
            if (systemReceiversRegistered) return;
            systemReceiversRegistered = true;
            final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            try {
                final CameraManager cm = (CameraManager) appCtx.getSystemService(Context.CAMERA_SERVICE);
                if (cm != null) {
                    cm.registerTorchCallback(new CameraManager.TorchCallback() {
                        @Override
                        public void onTorchModeChanged(final String cameraId, boolean enabled) {
                            HookPrefs.ensureInit(appCtx);
                            torchActive = enabled;
                            lastTorchCamId = cameraId;
                            if (!HookPrefs.torchIndicator) return;
                            if (enabled) {
                                int maxLvl = 1;
                                int curLvl = 1;
                                if (Build.VERSION.SDK_INT >= 33) {
                                    try {
                                        CameraCharacteristics cc = cm.getCameraCharacteristics(cameraId);
                                        Integer ml = cc.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
                                        if (ml != null && ml > 1) {
                                            maxLvl = ml;
                                            curLvl = cm.getTorchStrengthLevel(cameraId);
                                        }
                                    } catch (Throwable ignored) {}
                                }
                                torchMaxLevel = maxLvl;
                                torchCurLevel = curLvl;
                                NativeIslandHelper.showTorchIsland(appCtx, curLvl, maxLvl);
                            } else {
                                NativeIslandHelper.endTorchIsland(appCtx);
                            }
                        }

                        @Override
                        public void onTorchStrengthLevelChanged(String cameraId, int newStrengthLevel) {
                            if (HookPrefs.torchIndicator && torchActive) {
                                torchCurLevel = newStrengthLevel;
                                NativeIslandHelper.showTorchIsland(appCtx, torchCurLevel, torchMaxLevel);
                            }
                        }
                    }, new Handler(Looper.getMainLooper()));
                }
            } catch (Throwable ignored) {}

            try {
                IntentFilter sysFilter = new IntentFilter();
                sysFilter.addAction(Intent.ACTION_BATTERY_CHANGED);
                sysFilter.addAction(Intent.ACTION_POWER_CONNECTED);
                sysFilter.addAction(Intent.ACTION_POWER_DISCONNECTED);
                sysFilter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
                sysFilter.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED");
                sysFilter.addAction(NativeIslandHelper.ACTION_TORCH_DEC);
                sysFilter.addAction(NativeIslandHelper.ACTION_TORCH_INC);
                sysFilter.addAction(NativeIslandHelper.ACTION_TORCH_OFF);
                sysFilter.addAction(NativeIslandHelper.ACTION_COPY_OTP);
                sysFilter.addAction(NativeIslandHelper.ACTION_CLIP_CLEAR);
                sysFilter.addAction(NativeIslandHelper.ACTION_CLIP_OPEN);
                sysFilter.addAction(ACTION_SHOW_OTP_IPC);
                sysFilter.addAction(ACTION_SHOW_DOWNLOAD_IPC);
                BroadcastReceiver sysBr = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        if (intent == null) return;
                        String act = intent.getAction();
                        HookPrefs.ensureInit(context);
                        if (Intent.ACTION_BATTERY_CHANGED.equals(act)) {
                            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                            int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                            isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                                    || status == BatteryManager.BATTERY_STATUS_FULL) && plugged != 0;
                            int lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
                            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                            if (scale > 0) batteryLevel = (float) lvl / (float) scale;
                            int pct = Math.max(0, Math.min(100, Math.round(batteryLevel * 100f)));
                            if (HookPrefs.chargeWattIsland && isCharging) {
                                if (chargeWattPollTask == null) startChargeWattMonitor(context);
                                updateChargeWattIsland(context, intent, pct);
                            } else if (!isCharging || !HookPrefs.chargeWattIsland) {
                                stopChargeWattMonitor(context);
                            }
                        } else if (Intent.ACTION_POWER_CONNECTED.equals(act)) {
                            isCharging = true;
                            if (HookPrefs.chargeWattIsland) {
                                startChargeWattMonitor(context);
                            }
                        } else if (Intent.ACTION_POWER_DISCONNECTED.equals(act)) {
                            isCharging = false;
                            stopChargeWattMonitor(context);
                        } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(act)) {
                            if (!HookPrefs.twsPopup) return;
                            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                            if (dev != null) {
                                try {
                                    String name = dev.getName();
                                    int bat = intent.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1);
                                    if (bat < 0) { try { Object bl = XposedHelpers.callMethod(dev, "getBatteryLevel"); if (bl instanceof Integer && (Integer) bl >= 0) bat = (Integer) bl; } catch (Throwable ignored) {} }
                                    if (name != null && !name.isEmpty()) {
                                        lastTwsName = name;
                                        lastTwsAddr = dev.getAddress();
                                        lastTwsConnectedMs = SystemClock.uptimeMillis();
                                        NativeIslandHelper.showTwsIsland(context, name, bat);
                                    }
                                } catch (SecurityException ignored) {}
                            }
                        } else if ("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED".equals(act)) {
                            if (!HookPrefs.twsPopup) return;
                            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                            int bat = intent.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1);
                            if (dev != null && bat >= 0) {
                                try {
                                    String addr = dev.getAddress();
                                    if (lastTwsAddr != null && lastTwsAddr.equals(addr)
                                            && (SystemClock.uptimeMillis() - lastTwsConnectedMs) < 20000L) {
                                        String nm = dev.getName();
                                        if (nm == null || nm.isEmpty()) nm = lastTwsName;
                                        if (nm != null && !nm.isEmpty()) {
                                            NativeIslandHelper.showTwsIsland(context, nm, bat);
                                        }
                                    }
                                } catch (SecurityException ignored) {}
                            }
                        } else if (NativeIslandHelper.ACTION_TORCH_OFF.equals(act)) {
                            torchActive = false;
                            try {
                                CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
                                if (cm != null) {
                                    String camId = lastTorchCamId;
                                    if (camId == null) {
                                        for (String cid : cm.getCameraIdList()) {
                                            Boolean hf = cm.getCameraCharacteristics(cid).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                                            if (Boolean.TRUE.equals(hf)) { camId = cid; break; }
                                        }
                                    }
                                    if (camId != null) cm.setTorchMode(camId, false);
                                }
                            } catch (Throwable ignored) {}
                            NativeIslandHelper.endTorchIsland(context);
                        } else if (NativeIslandHelper.ACTION_TORCH_INC.equals(act) || NativeIslandHelper.ACTION_TORCH_DEC.equals(act)) {
                            if (Build.VERSION.SDK_INT >= 33 && lastTorchCamId != null && torchMaxLevel > 1) {
                                try {
                                    CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
                                    if (cm != null) {
                                        int step = Math.max(1, torchMaxLevel / 4);
                                        int delta = NativeIslandHelper.ACTION_TORCH_INC.equals(act) ? step : -step;
                                        int next = Math.max(1, Math.min(torchMaxLevel, torchCurLevel + delta));
                                        cm.turnOnTorchWithStrengthLevel(lastTorchCamId, next);
                                        torchCurLevel = next;
                                        NativeIslandHelper.showTorchIsland(context, torchCurLevel, torchMaxLevel);
                                    }
                                } catch (Throwable ignored) {}
                            }
                        } else if (ACTION_SHOW_OTP_IPC.equals(act)) {
                            String code = intent.getStringExtra("otp_code");
                            if (code != null && !code.isEmpty()) {
                                lastOtpCopiedMs = SystemClock.uptimeMillis();
                                NativeIslandHelper.showOtpIsland(context, code);
                            }
                        } else if (NativeIslandHelper.ACTION_COPY_OTP.equals(act)) {
                            String code = intent.getStringExtra("otp_code");
                            if (code == null || code.isEmpty()) code = intent.getStringExtra("data");
                            if (code != null && !code.isEmpty()) {
                                try {
                                    lastOtpCopiedMs = SystemClock.uptimeMillis();
                                    ClipboardManager clp = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                                    if (clp != null) clp.setPrimaryClip(ClipData.newPlainText("OTP", code));
                                } catch (Throwable ignored) {}
                            }
                        } else if (NativeIslandHelper.ACTION_CLIP_CLEAR.equals(act)) {
                            try {
                                ClipboardManager clp = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                                if (clp != null) {
                                    if (Build.VERSION.SDK_INT >= 28) clp.clearPrimaryClip();
                                    else clp.setPrimaryClip(ClipData.newPlainText("", ""));
                                }
                            } catch (Throwable ignored) {}
                            NativeIslandHelper.endClipboardIsland(context);
                        } else if (NativeIslandHelper.ACTION_CLIP_OPEN.equals(act)) {
                            String url = intent.getStringExtra("clip_url");
                            if (url != null && !url.isEmpty()) {
                                try {
                                    Intent vi = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
                                    vi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    context.startActivity(vi);
                                } catch (Throwable ignored) {}
                            }
                            NativeIslandHelper.endClipboardIsland(context);
                        } else if (ACTION_SHOW_DOWNLOAD_IPC.equals(act)) {
                            if (intent.getBooleanExtra("dl_end", false)) {
                                NativeIslandHelper.endDownloadIsland(context);
                            } else {
                                NativeIslandHelper.showDownloadIsland(
                                        context,
                                        intent.getStringExtra("dl_title"),
                                        intent.getIntExtra("dl_pct", 0),
                                        intent.getStringExtra("dl_sub")
                                );
                            }
                        }
                    }
                };
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(sysBr, sysFilter, Context.RECEIVER_EXPORTED);
                } else {
                    appCtx.registerReceiver(sysBr, sysFilter);
                }
            } catch (Throwable ignored) {}

            try {
                final ClipboardManager clp = (ClipboardManager) appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clp != null) {
                    clp.addPrimaryClipChangedListener(new ClipboardManager.OnPrimaryClipChangedListener() {
                        @Override
                        public void onPrimaryClipChanged() {
                            try {
                                HookPrefs.ensureInit(appCtx);
                                if (!HookPrefs.clipboardIsland) return;
                                long now = SystemClock.uptimeMillis();
                                if (now - lastOtpCopiedMs < 2500L) return;
                                if (!clp.hasPrimaryClip()) return;
                                ClipData cd = clp.getPrimaryClip();
                                if (cd == null || cd.getItemCount() == 0) return;
                                android.content.ClipDescription desc = cd.getDescription();
                                if (desc != null) {
                                    CharSequence lbl = desc.getLabel();
                                    if (lbl != null && "OTP".equalsIgnoreCase(lbl.toString())) return;
                                    android.os.PersistableBundle ex = desc.getExtras();
                                    if (ex != null && ex.getBoolean("android.content.extra.IS_SENSITIVE", false)) return;
                                }
                                CharSequence cs = cd.getItemAt(0).coerceToText(appCtx);
                                if (cs == null) return;
                                String raw = cs.toString().trim();
                                if (raw.isEmpty()) return;
                                if (raw.equals(lastClipText) && (now - lastClipMs) < 2500L) return;
                                lastClipText = raw;
                                lastClipMs = now;

                                String clean = raw.replaceAll("\\s+", " ").trim();
                                String openUrl = null;
                                String badge = "Текст";
                                String lower = clean.toLowerCase(java.util.Locale.ROOT);
                                if (lower.startsWith("http://") || lower.startsWith("https://")) {
                                    openUrl = clean.split("\\s+")[0];
                                    badge = "Ссылка";
                                } else if (lower.startsWith("www.") && !clean.contains(" ")) {
                                    openUrl = "https://" + clean;
                                    badge = "Ссылка";
                                } else if (clean.matches("^\\+?[0-9\\s\\-()]{7,18}$")) {
                                    String digits = clean.replaceAll("[^+0-9]", "");
                                    if (digits.length() >= 7) {
                                        openUrl = "tel:" + digits;
                                        badge = "Номер";
                                    }
                                }
                                String preview = clean.length() > 96 ? (clean.substring(0, 95) + "…") : clean;
                                NativeIslandHelper.showClipboardIsland(appCtx, preview, badge, openUrl);
                            } catch (Throwable ignored) {}
                        }
                    });
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void updateChargeWattIsland(Context ctx, Intent batIntent, int pct) {
        if (ctx == null || !HookPrefs.chargeWattIsland || !isCharging) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastChargeWattUpdateMs < 1400L) return;
        lastChargeWattUpdateMs = now;
        try {
            int voltageMv = batIntent != null ? batIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000) : 4000;
            if (voltageMv > 0 && voltageMv < 100) voltageMv *= 1000;
            if (voltageMv <= 0) voltageMv = 4000;
            float tempC = batIntent != null ? (batIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10f) : 30f;
            int ma = 0;
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int rawCur = Math.abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));
                if (rawCur > 25000) ma = Math.round(rawCur / 1000f);
                else ma = rawCur;
            }
            float watts = (voltageMv / 1000f) * (ma / 1000f);
            boolean fast = watts >= 14f || ma >= 2800;
            NativeIslandHelper.showChargeWattIsland(ctx, pct, watts, ma, tempC, fast);
        } catch (Throwable ignored) {}
    }

    private static void startChargeWattMonitor(final Context ctx) {
        if (ctx == null) return;
        stopChargeWattMonitor(null);
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final Handler h = new Handler(Looper.getMainLooper());
        Runnable task = new Runnable() {
            @Override public void run() {
                if (!isCharging || !HookPrefs.chargeWattIsland) {
                    stopChargeWattMonitor(appCtx);
                    return;
                }
                try {
                    Intent bi = appCtx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (bi != null) {
                        int lvl = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
                        int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                        int pct = scale > 0 ? Math.max(0, Math.min(100, Math.round((lvl * 100f) / scale))) : 0;
                        lastChargeWattUpdateMs = 0L;
                        updateChargeWattIsland(appCtx, bi, pct);
                    }
                } catch (Throwable ignored) {}
                if (chargeWattPollTask == this) {
                    h.postDelayed(this, 2500L);
                }
            }
        };
        chargeWattPollTask = task;
        h.postDelayed(task, 500L);
    }

    private static void stopChargeWattMonitor(Context ctx) {
        chargeWattPollTask = null;
        lastChargeWattUpdateMs = 0L;
        if (ctx != null) NativeIslandHelper.endChargeWattIsland(ctx);
    }

    private static boolean isInsideExpandedCapsule(View v) {
        if (v == null) return false;
        ViewParent p = v.getParent();
        int depth = 0;
        View capsuleContent = null;
        while (p != null && depth < 32) {
            String name = p.getClass().getName();
            if ("com.vivo.island.view.CapsuleContentView".equals(name) && p instanceof View) {
                capsuleContent = (View) p;
            }
            if ("com.vivo.island.view.DynamicCapsuleContainer".equals(name)) {
                if (capsuleContent == null) return false;
                try {
                    Object exp = XposedHelpers.getObjectField(p, "mCapContentExpanded");
                    if (exp == capsuleContent) return true;
                } catch (Throwable ignored) {}
                float density = v.getResources().getDisplayMetrics().density;
                return capsuleContent.getHeight() > 68f * density;
            }
            p = p.getParent();
            depth++;
        }
        // Also allow newly inflated CapsuleContentView children before attaching to DynamicCapsuleContainer
        if (capsuleContent != null) {
            float density = v.getResources().getDisplayMetrics().density;
            return capsuleContent.getHeight() == 0 || capsuleContent.getHeight() > 68f * density;
        }
        return false;
    }

    private static String safeResEntryName(View v) {
        if (v == null || v.getId() == View.NO_ID) return "";
        try {
            String n = v.getResources().getResourceEntryName(v.getId());
            return n != null ? n.toLowerCase(java.util.Locale.ROOT) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isExcludedSliderName(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.contains("volume") || s.contains("bright") || s.contains("light_seek")
                || s.contains("backlight") || s.contains("ringtone") || s.contains("alarm_seek");
    }

    private static boolean isMediaSeekBarTarget(View v) {
        if (v == null) return false;
        String vCls = v.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        String vId = safeResEntryName(v);
        if (isExcludedSliderName(vCls) || isExcludedSliderName(vId)) return false;

        if (isInsideExpandedCapsule(v)) return true;

        if (vCls.contains("com.vivo.musicwidgetmix")
                || vId.contains("media_progress") || vId.contains("music_seek")
                || vId.contains("music_progress") || vId.contains("play_progress")
                || vId.contains("media_seek")) {
            return true;
        }

        boolean matchedMedia = false;
        ViewParent p = v.getParent();
        int depth = 0;
        while (p != null && depth < 18) {
            String pCls = p.getClass().getName().toLowerCase(java.util.Locale.ROOT);
            String pId = (p instanceof View) ? safeResEntryName((View) p) : "";
            if (isExcludedSliderName(pCls) || isExcludedSliderName(pId)) return false;
            if (pCls.contains("musicwidgetmix") || pCls.contains("musicplaypanel")
                    || pCls.contains("musiccontrolpanel") || pCls.contains("steepmusic")
                    || pCls.contains("mediacontrol") || pCls.contains("mediacarousel")
                    || pCls.contains("mediaplayer") || pCls.contains("vivomedia")
                    || pCls.contains("qsmedia") || pCls.contains("musicpanel")
                    || pCls.contains("mediahost") || pCls.contains("notificationmedia")
                    || pId.contains("media_carousel") || pId.contains("qs_media")
                    || pId.contains("media_player") || pId.contains("media_controls")
                    || pId.contains("vivo_media") || pId.contains("music_panel")
                    || pId.contains("music_widget") || pId.contains("media_card")
                    || pId.contains("music_card")) {
                matchedMedia = true;
            }
            p = p.getParent();
            depth++;
        }
        return matchedMedia;
    }

    private static boolean isMusicBean(Context ctx, Object bean) {
        if (bean == null) return false;
        try {
            StringBuilder sb = new StringBuilder();
            Object k = XposedHelpers.callMethod(bean, "getBusinessKey");
            Object s = XposedHelpers.callMethod(bean, "getScene");
            Object sk = XposedHelpers.callMethod(bean, "getSuperXBusinessKey");
            Object pkg = XposedHelpers.callMethod(bean, "getSourcePackageName");
            if (k != null) sb.append(k).append(' ');
            if (s != null) sb.append(s).append(' ');
            if (sk != null) sb.append(sk).append(' ');
            String info = sb.toString().toLowerCase();
            if (info.contains("music") || info.contains("walkman") || info.contains("media") || info.contains("audio")) {
                return true;
            }
            if (pkg instanceof String && ctx != null) {
                MediaController mc = MediaTracker.getActiveController(ctx);
                if (mc != null && pkg.equals(mc.getPackageName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void feedBassAndMid(float subBass, float midEnergy) {
        long nowMs = SystemClock.uptimeMillis();
        float dt = (lastBassFeedMs == 0L) ? 0.05f : Math.max(0.008f, Math.min(0.25f, (nowMs - lastBassFeedMs) / 1000f));
        lastBassFeedMs = nowMs;

        // Slow rolling volume normalizer (~4s decay) so quiet phone volume still tracks real dynamics without AGC pumping
        if (subBass > bassPeakTrack) {
            bassPeakTrack = subBass;
        } else {
            bassPeakTrack = Math.max(0.045f, bassPeakTrack * (float) Math.exp(-dt * 0.25f));
        }

        float normBass = Math.max(0f, Math.min(1.5f, subBass / Math.max(0.045f, bassPeakTrack)));
        float flux = Math.max(0f, normBass - prevNormBass);
        prevNormBass = normBass;

        // Time-normalized moving averages of bass level & onset flux
        float baseAlpha = 1f - (float) Math.exp(-dt * 1.6f);
        bassBaseline += (normBass - bassBaseline) * baseAlpha;
        bassFluxMean += (flux - bassFluxMean) * baseAlpha;

        float sens = Math.max(0.4f, Math.min(2.0f, HookPrefs.bassSensitivity / 100f));

        // Reject pure vocals / cymbals / guitars: require genuine low-end presence relative to mids
        boolean lowEndPresent = subBass > 0.025f && subBass >= midEnergy * (0.58f / Math.sqrt(sens));
        float fluxThresh = Math.max(0.06f / sens, bassFluxMean * (1.55f / (0.65f + 0.35f * sens)) + 0.045f / sens);
        float levelThresh = bassBaseline * (1.12f + 0.12f / sens);

        // Kick / beat onset detection with 155ms refractory gate (clean single pulse per beat up to ~190 BPM)
        if (lowEndPresent && flux > fluxThresh && normBass > levelThresh && (nowMs - lastBeatHitMs) >= 155L) {
            lastBeatHitMs = nowMs;
            float punch = Math.min(1.2f, (0.48f + flux * 1.45f) * (0.72f + 0.28f * sens));
            if (punch > bassTarget) {
                bassTarget = punch;
            }
        } else if (subBass > 0.04f && normBass > 0.78f && subBass > midEnergy * 1.25f) {
            // Subtle sustain only for heavy pure 808 sub-bass drops
            float subFloor = Math.min(0.42f, 0.28f * sens);
            if (subFloor > bassTarget) {
                bassTarget = subFloor;
            }
        }
        lastWaveBeatMs = nowMs;
    }

    private static float stepSmoothBass(long nowMs) {
        float dt = (lastBassStepMs == 0L) ? 0.016f : Math.min(0.08f, (nowMs - lastBassStepMs) / 1000f);
        lastBassStepMs = nowMs;
        if (lastWaveBeatMs > 0L && (nowMs - lastWaveBeatMs) > 450L) {
            float relax = 1f - (float) Math.exp(-dt * 2.0f);
            bassBaseline += (0.12f - bassBaseline) * relax;
            bassFluxMean += (0.04f - bassFluxMean) * relax;
            prevNormBass *= (1f - Math.min(1f, dt * 4.0f));
            for (int i = 0; i < waveSnapshot.length; i++) {
                waveSnapshot[i] *= (1f - Math.min(1f, dt * 4.5f));
            }
        }
        // Clean decay so every beat lands as a distinct pulse and returns before the next kick
        bassTarget = Math.max(0f, bassTarget - dt * 3.2f);
        float rate = (bassTarget > smoothBass) ? 28.0f : 6.5f;
        float alpha = 1f - (float) Math.exp(-dt * rate);
        smoothBass += (bassTarget - smoothBass) * alpha;
        float sens = Math.max(0.4f, Math.min(2.0f, HookPrefs.bassSensitivity / 100f));
        return Math.max(0f, Math.min(1.4f, smoothBass * (0.85f + 0.15f * sens)));
    }

    private static float findTopCenterDistance(PathMeasure pm, float len, RectF rect) {
        float tx = rect.centerX();
        float ty = rect.top;
        float bestDist = 0f;
        float bestErr = Float.MAX_VALUE;
        float[] pt = new float[2];
        int samples = 64;
        for (int i = 0; i < samples; i++) {
            float d = (len * i) / samples;
            if (pm.getPosTan(d, pt, null)) {
                float dx = pt[0] - tx;
                float dy = pt[1] - ty;
                float err = dx * dx + dy * dy;
                if (err < bestErr) {
                    bestErr = err;
                    bestDist = d;
                }
            }
        }
        return bestDist;
    }

    private static void ensureAudioVisualizer() {
        if (audioVisualizer != null) return;
        long now = SystemClock.uptimeMillis();
        if (now < visualizerRetryAfterMs) return;
        try {
            Visualizer v = new Visualizer(0);
            int[] range = Visualizer.getCaptureSizeRange();
            int capSize = Math.min(1024, Math.max(range[0], range[1]));
            v.setCaptureSize(capSize);
            try {
                // AS_PLAYED preserves real kick/bass dynamics (NORMALIZED pumps quiet vocals/noise to 100%)
                v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            } catch (Throwable ignored) {}
            v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer visualizer, byte[] waveform, int samplingRate) {}

                @Override
                public void onFftDataCapture(Visualizer visualizer, byte[] fft, int samplingRate) {
                    if (fft == null || fft.length < 16) return;
                    if (!lastContainerPlaying && !HookPrefs.lyricsKaraoke) return;

                    float srHz = samplingRate > 1000 ? (samplingRate / 1000f) : 48000f;
                    int nFft = fft.length;
                    int half = nFft / 2;
                    float df = srHz / Math.max(16, nFft);

                    // Tight sub-bass & kick band (35 Hz - 130 Hz) to exclude vocals & snare body
                    int bStart = Math.max(1, Math.round(35f / df));
                    int bEnd = Math.min(half - 1, Math.max(bStart + 1, Math.round(130f / df)));
                    float bassPeak = 0f;
                    float bassSqSum = 0f;
                    int bCnt = 0;
                    for (int i = bStart; i <= bEnd; i++) {
                        float re = fft[2 * i] / 128f;
                        float im = fft[2 * i + 1] / 128f;
                        float mag = (float) Math.hypot(re, im);
                        bassSqSum += mag * mag;
                        if (mag > bassPeak) bassPeak = mag;
                        bCnt++;
                    }
                    float bassRms = bCnt > 0 ? (float) Math.sqrt(bassSqSum / bCnt) : 0f;
                    float subBass = bassRms * 0.55f + bassPeak * 0.45f;

                    // Mid/vocal band (350 Hz - 2600 Hz) for vocal rejection & karaoke DSP
                    int vStart = Math.max(1, Math.round(350f / df));
                    int vEnd = Math.min(half - 1, Math.round(2600f / df));
                    float midEnergy = 0f;
                    if (vEnd >= vStart) {
                        float vSum = 0f;
                        int vCnt = vEnd - vStart + 1;
                        for (int i = vStart; i <= vEnd; i++) {
                            float re = fft[2 * i] / 128f;
                            float im = fft[2 * i + 1] / 128f;
                            vSum += (float) Math.hypot(re, im);
                        }
                        midEnergy = vSum / vCnt;
                        LyricsManager.feedVocalEnergy(Math.min(1f, midEnergy * 2.4f));
                    }

                    // 12 logarithmic spectrum bands (50 Hz - 8000 Hz) for equalizerGlow
                    float specMax = 0f;
                    int bands = waveSnapshot.length;
                    for (int bi = 0; bi < bands; bi++) {
                        float f0 = 50f * (float) Math.pow(160.0, (double) bi / bands);
                        float f1 = 50f * (float) Math.pow(160.0, (double) (bi + 1) / bands);
                        int k0 = Math.max(1, Math.min(half - 1, Math.round(f0 / df)));
                        int k1 = Math.max(k0, Math.min(half - 1, Math.round(f1 / df)));
                        float bSum = 0f;
                        for (int k = k0; k <= k1; k++) {
                            bSum += (float) Math.hypot(fft[2 * k], fft[2 * k + 1]) / 128f;
                        }
                        float val = Math.min(1f, (bSum / Math.max(1, k1 - k0 + 1)) * 2.2f);
                        if (val > specMax) specMax = val;
                        waveSnapshot[bi] = waveSnapshot[bi] * 0.35f + val * 0.65f;
                    }

                    if (subBass > 0.005f || midEnergy > 0.005f || specMax > 0.005f) {
                        lastVisualizerActiveMs = SystemClock.uptimeMillis();
                        feedBassAndMid(subBass, midEnergy);
                    }
                }
            }, Visualizer.getMaxCaptureRate(), false, true);
            v.setEnabled(true);
            audioVisualizer = v;
        } catch (Throwable t) {
            visualizerRetryAfterMs = SystemClock.uptimeMillis() + 5000L;
        }
    }

    private void hookTextAndLyrics(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(TextView.class, "setText",
                    CharSequence.class, TextView.BufferType.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                TextView tv = (TextView) param.thisObject;
                                if (Boolean.TRUE.equals(tv.getTag(TAG_TEXT_SELF_SET))) return;
                                if (!isInsideIslandView(tv)) return;
                                if (HookPrefs.textEdgeFade) {
                                    applyTextEdgeFade(tv);
                                }
                                CharSequence newCs = (CharSequence) param.args[0];
                                String newStr = newCs != null ? newCs.toString().trim() : "";
                                if (newStr.isEmpty() || isTimeText(newStr)) return;

                                CharSequence oldCs = tv.getText();
                                String oldStr = oldCs != null ? oldCs.toString().trim() : "";
                                String lastTag = (String) tv.getTag(TAG_LAST_TEXT_STR);
                                if (oldStr.equals(newStr) || newStr.equals(lastTag)) {
                                    tv.setTag(TAG_LAST_TEXT_STR, newStr);
                                    return;
                                }

                                int effStyle = HookPrefs.textTransition > 0 ? HookPrefs.textTransition : 1;
                                tv.setTag(TAG_LAST_TEXT_STR, newStr);
                                if (oldStr.isEmpty()) {
                                    tv.setTag(TAG_TEXT_SELF_SET, Boolean.TRUE);
                                    tv.setText(newCs);
                                    tv.setTag(TAG_TEXT_SELF_SET, Boolean.FALSE);
                                    tv.animate().cancel();
                                    tv.setAlpha(0f);
                                    tv.animate().alpha(1f).setDuration(200L)
                                            .setInterpolator(new DecelerateInterpolator(1.6f)).start();
                                    param.setResult(null);
                                    return;
                                }
                                runTextTransition(tv, newCs, effStyle);
                                param.setResult(null);
                            } catch (Throwable ignored) {}
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookTextAndLyrics: " + t);
        }
    }

    private static boolean isTimeText(String s) {
        return s.matches("^-?\\d{1,2}:\\d{2}(:\\d{2})?$") || s.length() <= 1;
    }

    private static boolean isInsideIslandView(View v) {
        if (v == null) return false;
        if (v.getClass().getName().contains("IslandTextView")) return true;
        return isInsideExpandedCapsule(v);
    }

    private static ImageView findMusicCoverForSync(View root) {
        if (root == null || "OIB_CARD_ROOT".equals(root.getTag())) return null;
        if (root instanceof ImageView) {
            ImageView iv = (ImageView) root;
            if (iv.getVisibility() == View.VISIBLE && iv.getDrawable() != null) {
                int w = iv.getWidth(), h = iv.getHeight();
                float d = iv.getResources().getDisplayMetrics().density;
                if (w >= 18f * d && h >= 18f * d && Math.abs(w - h) <= 8f * d) {
                    return iv;
                }
            }
            return null;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ImageView found = findMusicCoverForSync(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void triggerSyncedCoverFlip(TextView tv) {
        try {
            if (!HookPrefs.flipEnabled || tv == null) return;
            if (Boolean.TRUE.equals(tv.getTag(TAG_IS_LYRICS_VIEW))) return;
            View root = tv.getRootView();
            ImageView cover = findMusicCoverForSync(root);
            if (cover == null) return;
            long now = SystemClock.uptimeMillis();
            Object prev = cover.getTag(TAG_SYNC_FLIP_MS);
            if (prev instanceof Long && now - (Long) prev < 380L) return;
            cover.setTag(TAG_SYNC_FLIP_MS, now);
            int dir = MediaTracker.peekFlipDirection();
            long dur = Math.max(220L, Math.min(900L, HookPrefs.flipDuration));
            cover.setCameraDistance(8000f * cover.getResources().getDisplayMetrics().density);
            cover.animate().cancel();
            if (HookPrefs.flipStyle == 2) {
                cover.animate().rotationBy(dir >= 0 ? 360f : -360f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator(1.5f)).start();
            } else {
                cover.setRotationY(0f);
                cover.animate().rotationY(dir >= 0 ? 360f : -360f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .withEndAction(new Runnable() {
                            @Override public void run() { cover.setRotationY(0f); }
                        }).start();
            }
        } catch (Throwable ignored) {}
    }

    private static void runTextTransition(final TextView tv, final CharSequence newText, final int style) {
        triggerSyncedCoverFlip(tv);
        tv.animate().cancel();
        final float d = tv.getResources().getDisplayMetrics().density;
        final int dir = MediaTracker.peekFlipDirection();
        final long outDur = 135L;
        final long inDur = 250L;

        Runnable swapAndIn = new Runnable() {
            @Override
            public void run() {
                tv.setTag(TAG_TEXT_SELF_SET, Boolean.TRUE);
                tv.setText(newText);
                tv.setTag(TAG_TEXT_SELF_SET, Boolean.FALSE);
                tv.setTranslationX(0f);
                tv.setTranslationY(0f);
                tv.setScaleX(1f);
                tv.setScaleY(1f);
                tv.setRotationX(0f);

                if (style == 1) {
                    tv.setAlpha(0f);
                    tv.animate().alpha(1f).setDuration(inDur).setInterpolator(new DecelerateInterpolator(1.6f)).start();
                } else if (style == 2) {
                    tv.setAlpha(0f);
                    tv.setTranslationY(9f * d);
                    tv.animate().alpha(1f).translationY(0f).setDuration(inDur).setInterpolator(new DecelerateInterpolator(1.8f)).start();
                } else if (style == 3) {
                    tv.setAlpha(0f);
                    tv.setTranslationY(-9f * d);
                    tv.animate().alpha(1f).translationY(0f).setDuration(inDur).setInterpolator(new DecelerateInterpolator(1.8f)).start();
                } else if (style == 4) {
                    tv.setAlpha(0f);
                    tv.setTranslationX(16f * d * dir);
                    tv.animate().alpha(1f).translationX(0f).setDuration(inDur).setInterpolator(new DecelerateInterpolator(1.8f)).start();
                } else if (style == 5) {
                    tv.setAlpha(0f);
                    tv.setScaleX(0.88f);
                    tv.setScaleY(0.88f);
                    tv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(inDur).setInterpolator(new DecelerateInterpolator(1.6f)).start();
                } else if (style == 6) {
                    tv.setCameraDistance(4000f * d);
                    tv.setAlpha(0f);
                    tv.setRotationX(-72f);
                    tv.animate().alpha(1f).rotationX(0f).setDuration(inDur + 40L).setInterpolator(new DecelerateInterpolator(1.7f)).start();
                } else if (style == 7) {
                    tv.setAlpha(0f);
                    tv.setScaleX(0.84f);
                    tv.setScaleY(0.84f);
                    tv.setTranslationY(6f * d);
                    tv.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(inDur + 40L).setInterpolator(new OvershootInterpolator(1.25f)).start();
                } else {
                    tv.setAlpha(0f);
                    tv.setScaleX(1.12f);
                    tv.setScaleY(0.92f);
                    tv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(inDur + 30L).setInterpolator(new DecelerateInterpolator(1.7f)).start();
                }
            }
        };

        android.view.animation.AccelerateInterpolator outInterp = new android.view.animation.AccelerateInterpolator(1.3f);
        if (tv.getAlpha() < 0.08f) {
            swapAndIn.run();
            return;
        }
        if (style == 1) {
            tv.animate().alpha(0f).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 2) {
            tv.animate().alpha(0f).translationY(-9f * d).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 3) {
            tv.animate().alpha(0f).translationY(9f * d).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 4) {
            tv.animate().alpha(0f).translationX(-16f * d * dir).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 5) {
            tv.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 6) {
            tv.setCameraDistance(4000f * d);
            tv.animate().alpha(0f).rotationX(72f).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else if (style == 7) {
            tv.animate().alpha(0f).scaleX(0.90f).scaleY(0.90f).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        } else {
            tv.animate().alpha(0f).scaleX(0.92f).scaleY(1.08f).setDuration(outDur).setInterpolator(outInterp).withEndAction(swapAndIn).start();
        }
    }

    private static void applyTextEdgeFade(TextView tv) {
        if (tv == null) return;
        try {
            CharSequence cs = tv.getText();
            if (cs != null && isTimeText(cs.toString().trim())) return;
            float d = tv.getResources().getDisplayMetrics().density;
            if (!tv.isHorizontalFadingEdgeEnabled()) {
                tv.setHorizontalFadingEdgeEnabled(true);
            }
            int wantLen = Math.round(22f * d);
            if (tv.getHorizontalFadingEdgeLength() != wantLen) {
                tv.setFadingEdgeLength(wantLen);
            }
        } catch (Throwable ignored) {}
    }

    private static void applyExpandedTextEdgeFades(View root) {
        if (root == null) return;
        try {
            java.util.ArrayList<TextView> tvs = new java.util.ArrayList<>();
            collectExpandedTextViews(root, tvs);
            for (TextView tv : tvs) {
                applyTextEdgeFade(tv);
            }
        } catch (Throwable ignored) {}
    }

    private static void applyKaraokeShader(TextView tv, String text, float progress, int accent, float density) {
        if (tv == null || text == null || text.isEmpty()) return;
        try {
            float textW = tv.getPaint().measureText(text);
            if (textW < 8f) textW = tv.getWidth();
            if (textW < 8f) return;

            float p = Math.max(0f, Math.min(1f, progress));
            float fillX = textW * p;
            float edge = Math.max(18f * density, textW * 0.14f);
            float x0 = fillX - edge;
            float x1 = fillX + edge * 0.35f;
            if (x1 <= x0 + 1f) x1 = x0 + 2f;

            // Blend 76% white + 24% album accent for the sung portion
            int r = Math.min(255, Math.round(255 * 0.76f + Color.red(accent) * 0.24f));
            int g = Math.min(255, Math.round(255 * 0.76f + Color.green(accent) * 0.24f));
            int b = Math.min(255, Math.round(255 * 0.76f + Color.blue(accent) * 0.24f));
            int sungTint = Color.argb(255, r, g, b);

            Shader sh = new LinearGradient(
                    x0, 0f, x1, 0f,
                    new int[]{sungTint, Color.WHITE, 0x55FFFFFF},
                    new float[]{0f, 0.68f, 1f},
                    Shader.TileMode.CLAMP);
            tv.getPaint().setShader(sh);
            tv.invalidate();
        } catch (Throwable ignored) {}
    }

    private static void ensureLyricsTicker(View container, final Context ctx) {
        if (container == null || ctx == null) return;
        expandedLyricsContainerRef = new java.lang.ref.WeakReference<>(container);
        if (lyricsTickerRunning) return;
        lyricsTickerRunning = true;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final Handler h = getLyricsHandler();
        if (h == null) {
            lyricsTickerRunning = false;
            return;
        }
        long initDelay = (HookPrefs.karaokeStyle > 0 || HookPrefs.lyricsKaraoke) ? 16L : 220L;
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    View c = expandedLyricsContainerRef != null ? expandedLyricsContainerRef.get() : null;
                    if (!HookPrefs.lyricsSubtitle || c == null || !c.isAttachedToWindow()
                            || c.getVisibility() != View.VISIBLE || c.getHeight() < 90f * c.getResources().getDisplayMetrics().density) {
                        lyricsTickerRunning = false;
                        return;
                    }
                    updateExpandedLyricsSubtitle(c, appCtx);
                    long nextDelay = (HookPrefs.karaokeStyle > 0 || HookPrefs.lyricsKaraoke) ? 16L : 220L;
                    h.postDelayed(this, nextDelay);
                } catch (Throwable t) {
                    lyricsTickerRunning = false;
                }
            }
        }, initDelay);
    }

    private static final class KaraokeLiftGlowSpan extends android.text.style.CharacterStyle {
        private final int color;
        private final int shiftPx;
        private final float glowRadius;
        private final int glowColor;

        KaraokeLiftGlowSpan(int color, float shiftPx, float glowRadius, int glowColor) {
            this.color = color;
            this.shiftPx = Math.round(shiftPx);
            this.glowRadius = glowRadius;
            this.glowColor = glowColor;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            tp.setShader(null);
            tp.setColor(color);
            tp.baselineShift = shiftPx;
            if (glowRadius > 0.2f && (glowColor >>> 24) > 0) {
                tp.setShadowLayer(glowRadius, 0f, 0f, glowColor);
            } else {
                tp.clearShadowLayer();
            }
        }
    }

    private static final class KaraokeSweepSpan extends android.text.style.CharacterStyle {
        private final float x0;
        private final float x1;
        private final float prog;
        private final int litColor;
        private final int dimColor;
        private final int shiftPx;
        private final float glowRadius;
        private final int glowColor;

        KaraokeSweepSpan(float x0, float x1, float prog, int litColor, int dimColor,
                         float shiftPx, float glowRadius, int glowColor) {
            this.x0 = x0;
            this.x1 = Math.max(x0 + 2f, x1);
            this.prog = Math.max(0f, Math.min(1f, prog));
            this.litColor = litColor;
            this.dimColor = dimColor;
            this.shiftPx = Math.round(shiftPx);
            this.glowRadius = glowRadius;
            this.glowColor = glowColor;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            float w = x1 - x0;
            float feather = Math.max(10f, w * 0.34f);
            float sweepX = x0 - feather * 0.45f + (w + feather * 1.15f) * prog;
            float a = Math.max(0f, Math.min(1f, (sweepX - feather - x0) / w));
            float b = Math.max(a + 0.001f, Math.min(1f, (sweepX - x0) / w));
            tp.setColor(litColor);
            tp.setShader(new LinearGradient(x0, 0f, x1, 0f,
                    new int[]{litColor, litColor, dimColor, dimColor},
                    new float[]{0f, a, b, 1f},
                    Shader.TileMode.CLAMP));
            tp.baselineShift = shiftPx;
            if (glowRadius > 0.2f && (glowColor >>> 24) > 0) {
                tp.setShadowLayer(glowRadius, 0f, 0f, glowColor);
            } else {
                tp.clearShadowLayer();
            }
        }
    }

    private static int blendWhite(int argb, float whiteMix) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int nr = Math.min(255, Math.round(r + (255 - r) * whiteMix));
        int ng = Math.min(255, Math.round(g + (255 - g) * whiteMix));
        int nb = Math.min(255, Math.round(b + (255 - b) * whiteMix));
        return 0xFF000000 | (nr << 16) | (ng << 8) | nb;
    }

    private static void updateExpandedLyricsSubtitle(View container, Context ctx) {
        String trackKey = MediaTracker.getTrackKey(ctx);
        if (trackKey != null && !trackKey.equals(lastLyricsTrackKey)) {
            lastLyricsTrackKey = trackKey;
            lastAppliedLyric = "";
            lastAppliedChunkKey = "";
            karaokeTransitioning = false;
            pendingKaraokeSsb = null;
        }
        String title = MediaTracker.getTitle(ctx);
        String artist = MediaTracker.getArtist(ctx);
        TextView artistTv = findArtistTextView(container, artist, title);

        LyricsManager.LyricState st = LyricsManager.getCurrentState(ctx);
        if (st == null || st.text == null || st.text.isEmpty()) {
            karaokeTransitioning = false;
            pendingKaraokeSsb = null;
            if (artistTv != null) {
                artistTv.setTag(TAG_IS_LYRICS_VIEW, null);
                if (artistTv.getPaint().getShader() != null) {
                    artistTv.getPaint().setShader(null);
                    artistTv.invalidate();
                }
            }
            return;
        }
        if (artistTv == null) return;

        int rawStyle = HookPrefs.karaokeStyle > 0 ? HookPrefs.karaokeStyle : (HookPrefs.lyricsKaraoke ? 1 : 0);
        int kStyle = rawStyle > 4 ? 1 : rawStyle;
        if (kStyle > 0) {
            ensureAudioVisualizer();
            float d = artistTv.getResources().getDisplayMetrics().density;
            artistTv.setTag(TAG_IS_LYRICS_VIEW, Boolean.TRUE);
            artistTv.setSingleLine(true);
            artistTv.setEllipsize(TextUtils.TruncateAt.END);
            artistTv.setHorizontallyScrolling(false);
            if (artistTv.isSelected()) artistTv.setSelected(false);
            if (artistTv.getPaint().getShader() != null) artistTv.getPaint().setShader(null);

            String[] words = (st.words != null && st.words.length > 0) ? st.words : new String[]{st.text};
            int active = Math.max(0, Math.min(words.length - 1, st.activeWordIdx));
            float wp = Math.max(0f, Math.min(1f, st.wordProgress));
            // Smooth ease-out cubic for silky entrance
            float tIn = Math.min(1f, wp * 2.1f);
            float easeOut = 1f - (1f - tIn) * (1f - tIn) * (1f - tIn);
            float floatWave = (float) Math.sin(wp * Math.PI);

            int rawAccent = ColorUtils.currentAccentColor != 0 ? ColorUtils.currentAccentColor : 0xFF8AB4F8;
            int softTint = blendWhite(rawAccent, 0.58f);

            StringBuilder plainSb = new StringBuilder();
            int[] wStarts = new int[words.length];
            int[] wEnds = new int[words.length];
            for (int i = 0; i < words.length; i++) {
                if (i > 0) plainSb.append(' ');
                wStarts[i] = plainSb.length();
                plainSb.append(words[i]);
                wEnds[i] = plainSb.length();
            }
            String fullLine = plainSb.toString();
            android.text.TextPaint measurePaint = artistTv.getPaint();

            android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder(fullLine);
            for (int i = 0; i < words.length; i++) {
                int sIdx = wStarts[i];
                int eIdx = wEnds[i];
                float x0 = measurePaint.measureText(fullLine, 0, sIdx);
                float x1 = measurePaint.measureText(fullLine, 0, eIdx);

                if (kStyle == 1) {
                    // Слово за словом: плавное всплытие каждого слова снизу с мягким свечением
                    if (i < active) {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0xEBFFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    } else if (i == active) {
                        int a = Math.max(12, Math.min(255, Math.round(255f * easeOut)));
                        int col = (a << 24) | 0xFFFFFF;
                        float shift = (1f - easeOut) * 3.0f * d - floatWave * 0.7f * d;
                        int glowA = Math.round(115f * (1f - wp * 0.65f) * easeOut);
                        ssb.setSpan(new KaraokeLiftGlowSpan(col, shift, 4.2f * d, (glowA << 24) | 0xFFFFFF), sIdx, eIdx, 33);
                    } else {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0x28FFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    }
                } else if (kStyle == 2 || kStyle == 4) {
                    // Волна (Apple Music) & Фокус: плавная пословная градиентная заливка + мягкий подъём
                    if (i < active) {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0xF0FFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    } else if (i == active) {
                        float shift = -1.65f * d * floatWave;
                        int glowA = Math.round(95f * floatWave);
                        ssb.setSpan(new KaraokeSweepSpan(x0, x1, wp, 0xFFFFFFFF, 0x5AFFFFFF,
                                shift, 3.8f * d, (glowA << 24) | 0xFFFFFF), sIdx, eIdx, 33);
                    } else {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0x5AFFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    }
                } else {
                    // Свечение: мягкая заливка с обложечным ореолом и лёгким подъёмом
                    if (i < active) {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0xB8FFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    } else if (i == active) {
                        float shift = -1.55f * d * floatWave;
                        int glowA = Math.round(165f * (0.45f + 0.55f * floatWave));
                        int haloCol = (glowA << 24) | (rawAccent & 0x00FFFFFF);
                        ssb.setSpan(new KaraokeSweepSpan(x0, x1, wp, softTint, 0x4EFFFFFF,
                                shift, 6.2f * d, haloCol), sIdx, eIdx, 33);
                    } else {
                        ssb.setSpan(new KaraokeLiftGlowSpan(0x4EFFFFFF, 0f, 0f, 0), sIdx, eIdx, 33);
                    }
                }
            }

            String cKey = st.chunkKey != null ? st.chunkKey : st.text;
            artistTv.setTag(TAG_LAST_TEXT_STR, fullLine);
            if (!cKey.equals(lastAppliedChunkKey)) {
                lastAppliedChunkKey = cKey;
                final TextView kTv = artistTv;
                final android.text.SpannableStringBuilder nextSsb = ssb;
                final float slidePx = 6.5f * d;
                kTv.animate().cancel();
                Runnable swapIn = new Runnable() {
                    @Override
                    public void run() {
                        kTv.setTag(TAG_TEXT_SELF_SET, Boolean.TRUE);
                        kTv.setText(nextSsb, TextView.BufferType.SPANNABLE);
                        kTv.setTag(TAG_TEXT_SELF_SET, Boolean.FALSE);
                        kTv.setAlpha(0f);
                        kTv.setTranslationY(slidePx);
                        kTv.animate().alpha(1f).translationY(0f).setDuration(210L)
                                .setInterpolator(new DecelerateInterpolator(1.9f)).start();
                    }
                };
                if (kTv.getAlpha() > 0.15f && kTv.getText() != null && kTv.getText().length() > 0) {
                    kTv.animate().alpha(0f).translationY(-slidePx * 0.75f).setDuration(105L)
                            .setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f))
                            .withEndAction(swapIn).start();
                } else {
                    swapIn.run();
                }
            } else if (artistTv.getAlpha() > 0.25f) {
                artistTv.setTag(TAG_TEXT_SELF_SET, Boolean.TRUE);
                artistTv.setText(ssb, TextView.BufferType.SPANNABLE);
                artistTv.setTag(TAG_TEXT_SELF_SET, Boolean.FALSE);
                artistTv.invalidate();
            }
            return;
        }

        float density = artistTv.getResources().getDisplayMetrics().density;
        if (HookPrefs.textEdgeFade) applyTextEdgeFade(artistTv);
        if (!st.text.equals(lastAppliedLyric)) {
            lastAppliedLyric = st.text;
            artistTv.setTag(TAG_IS_LYRICS_VIEW, Boolean.TRUE);
            artistTv.setTag(TAG_LAST_TEXT_STR, st.text);
            artistTv.setSingleLine(true);
            artistTv.setEllipsize(TextUtils.TruncateAt.END);
            int style = HookPrefs.textTransition > 0 ? HookPrefs.textTransition : 2;
            runTextTransition(artistTv, st.text, style);
        }
        if (artistTv.getPaint().getShader() != null) {
            artistTv.getPaint().setShader(null);
            artistTv.invalidate();
        }
    }
    private static void drawUniversalExpandedWave(View container, Canvas canvas, Context ctx,
                                                  float expandFrac, boolean isMusic,
                                                  boolean playing, int accent, int accent2, float density,
                                                  Paint bgPaint, Paint fgPaint, Path path) {
        try {
            if (!isMusic) return;
            java.util.ArrayList<TextView> timeViews = new java.util.ArrayList<>();
            collectExpandedTimeViews(container, timeViews);
            if (timeViews.size() < 2) return;

            int[] cLoc = new int[2];
            container.getLocationOnScreen(cLoc);

            // Find the left-most and right-most time TextViews on the same horizontal row
            TextView leftTv = null;
            TextView rightTv = null;
            int[] lLoc = new int[2];
            int[] rLoc = new int[2];
            for (int i = 0; i < timeViews.size(); i++) {
                TextView a = timeViews.get(i);
                int[] al = new int[2];
                a.getLocationOnScreen(al);
                for (int j = i + 1; j < timeViews.size(); j++) {
                    TextView b = timeViews.get(j);
                    int[] bl = new int[2];
                    b.getLocationOnScreen(bl);
                    if (Math.abs(al[1] - bl[1]) < 24f * density && Math.abs(al[0] - bl[0]) > 70f * density) {
                        if (al[0] < bl[0]) {
                            leftTv = a; lLoc = al;
                            rightTv = b; rLoc = bl;
                        } else {
                            leftTv = b; lLoc = bl;
                            rightTv = a; rLoc = al;
                        }
                        break;
                    }
                }
                if (leftTv != null) break;
            }
            if (leftTv == null || rightTv == null) return;

            float startX = (lLoc[0] - cLoc[0]) + leftTv.getWidth() + 6f * density;
            float endX = (rLoc[0] - cLoc[0]) - 6f * density;
            float yCenter = (lLoc[1] - cLoc[1]) + leftTv.getHeight() * 0.5f;
            if (endX <= startX + 24f * density) return;
            expWaveStartX = startX;
            expWaveEndX = endX;
            expWaveYCenter = yCenter;

            // Find the native progress bar sitting between leftTv and rightTv and hide/restore its visual alpha
            View barView = findBarViewBetween(container, cLoc, startX - 8f * density, endX + 8f * density, yCenter, density);
            boolean showWaveNow = HookPrefs.pixelWaveExpanded && expandFrac >= 0.65f;
            if (barView != null) {
                ensureBarTouchHook(barView);
                float wantAlpha = showWaveNow ? 0f : 1f;
                if (barView.getAlpha() != wantAlpha) {
                    barView.setAlpha(wantAlpha);
                }
            }
            if (!showWaveNow) {
                expWaveScrubbing = false;
                expWaveScrubFrac = -1f;
                expWaveLastScrubEndMs = 0L;
                return;
            }
            float fadeAlpha = Math.max(0f, Math.min(1f, (expandFrac - 0.65f) / 0.30f));

            long nowMs = SystemClock.uptimeMillis();
            float dt = (expWaveLastFrameMs == 0L) ? 0.016f : Math.min(0.06f, (nowMs - expWaveLastFrameMs) / 1000f);
            expWaveLastFrameMs = nowMs;

            boolean livePlaying = MediaTracker.isPlaying(ctx);
            boolean dragging = expWaveScrubbing;

            String curTrackKey = MediaTracker.getTrackKey(ctx);
            boolean trackChanged = curTrackKey != null && !curTrackKey.equals(expWaveTrackKey);
            if (trackChanged) {
                expWaveTrackKey = curTrackKey;
                expWaveScrubbing = false;
                expWaveScrubFrac = -1f;
                expWaveLastScrubEndMs = 0L;
            }

            // Smooth morph between paused (0f: flat bar + circle thumb) and playing (1f: live wave + vertical pill)
            float targetMorph = livePlaying ? 1f : 0f;
            expWaveMorph += (targetMorph - expWaveMorph) * Math.min(1f, dt * 8.5f);
            if (Math.abs(expWaveMorph - targetMorph) < 0.004f) expWaveMorph = targetMorph;

            // Smooth lift when finger drags the thumb, smooth landing when released
            float targetLift = dragging ? 1f : 0f;
            expWaveLift += (targetLift - expWaveLift) * Math.min(1f, dt * 15f);
            if (Math.abs(expWaveLift - targetLift) < 0.004f) expWaveLift = targetLift;

            // Target progress: direct pixel-accurate finger X while dragging; smooth sub-second MediaTracker otherwise
            float barFrac = readBarFraction(barView);
            float mediaFrac = MediaTracker.getProgress(ctx);
            float targetFrac;
            if (dragging && expWaveScrubFrac >= 0f) {
                targetFrac = expWaveScrubFrac;
            } else if ((nowMs - expWaveLastScrubEndMs) < 950L && expWaveScrubFrac >= 0f) {
                targetFrac = expWaveScrubFrac;
            } else {
                targetFrac = (mediaFrac >= 0f) ? mediaFrac : barFrac;
            }
            if (targetFrac < 0f) targetFrac = 0f;
            targetFrac = Math.max(0f, Math.min(1f, targetFrac));

            if (expWaveDisplayFrac < 0f || trackChanged) {
                expWaveDisplayFrac = targetFrac;
            } else {
                float followRate = dragging ? 28f : 12f;
                expWaveDisplayFrac += (targetFrac - expWaveDisplayFrac) * Math.min(1f, dt * followRate);
                if (Math.abs(targetFrac - expWaveDisplayFrac) < 0.0004f) expWaveDisplayFrac = targetFrac;
            }

            float splitX = startX + (endX - startX) * expWaveDisplayFrac;
            float strokeW = 3.2f * density;
            float gap = 5.5f * density;

            // Unplayed straight grey track to the right of thumb with clean Pixel M3 gap
            bgPaint.setStrokeCap(Paint.Cap.ROUND);
            bgPaint.setColor(ColorUtils.withAlpha(Color.WHITE, Math.round(74 * fadeAlpha)));
            bgPaint.setStrokeWidth(3.0f * density);
            float rightStart = splitX + gap;
            if (rightStart < endX) {
                canvas.drawLine(rightStart, yCenter, endX, yCenter, bgPaint);
            }

            // Smooth forward-progressing wave phase (left -> right), gently slows to flat on pause
            if (expWaveMorph > 0.004f) {
                float speedRad = (float) (2.0 * Math.PI / 2.00) * (0.20f + 0.80f * expWaveMorph);
                expWavePhase = (expWavePhase + dt * speedRad) % (float) (2.0 * Math.PI);
            }

            // Played crisp white Pixel M3 Squiggly Wave ending cleanly before the thumb gap
            float waveEnd = splitX - gap;
            if (waveEnd > startX + 1f) {
                float ampScale = (HookPrefs.waveAmp / 100f)
                        * (HookPrefs.waveBeatSync ? (0.75f + 0.65f * beatEnergy) : 1f);
                float amp = 2.8f * density * ampScale * expWaveMorph;
                float lambda = 28f * density;
                float freq = (float) (2.0 * Math.PI / lambda);
                float step = Math.max(1.2f, 1.2f * density);

                path.reset();
                if (amp > 0.08f) {
                    float y0 = yCenter + (float) Math.sin(expWavePhase) * amp;
                    path.moveTo(startX, y0);
                    for (float x = startX + step; x < waveEnd; x += step) {
                        float y = yCenter + (float) Math.sin((x - startX) * freq + expWavePhase) * amp;
                        path.lineTo(x, y);
                    }
                    float yEnd = yCenter + (float) Math.sin((waveEnd - startX) * freq + expWavePhase) * amp;
                    path.lineTo(waveEnd, yEnd);
                } else {
                    path.moveTo(startX, yCenter);
                    path.lineTo(waveEnd, yCenter);
                }

                fgPaint.setShader(null);
                fgPaint.setStrokeCap(Paint.Cap.ROUND);
                fgPaint.setStrokeJoin(Paint.Join.ROUND);
                fgPaint.setStrokeWidth(strokeW);
                fgPaint.setColor(ColorUtils.withAlpha(Color.WHITE, Math.round(255 * fadeAlpha)));
                canvas.drawPath(path, fgPaint);
            }

            // Vertical white thumb pill strictly locked to yCenter (never moves vertically)
            float liftScale = 1f + 0.14f * expWaveLift;
            float thumbW = 3.6f * density * liftScale;
            float thumbH = 14.5f * density * liftScale;
            float cornerR = thumbW * 0.5f;

            Paint thumbPaint = getExpWaveThumbPaint();
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbPaint.setColor(ColorUtils.withAlpha(Color.WHITE, Math.round(255 * fadeAlpha)));
            RectF thumb = new RectF(splitX - thumbW / 2f, yCenter - thumbH / 2f,
                    splitX + thumbW / 2f, yCenter + thumbH / 2f);
            canvas.drawRoundRect(thumb, cornerR, cornerR, thumbPaint);

            boolean needsAnim = livePlaying || dragging
                    || Math.abs(expWaveMorph - targetMorph) > 0.004f
                    || Math.abs(expWaveLift - targetLift) > 0.004f
                    || Math.abs(expWaveDisplayFrac - targetFrac) > 0.0005f;
            if (needsAnim) {
                container.postInvalidateOnAnimation();
            }
        } catch (Throwable ignored) {}
    }

    private static void collectExpandedTimeViews(View v, java.util.ArrayList<TextView> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String s = cs.toString().trim();
                if (s.length() >= 4 && s.contains(":") && isTimeText(s)) {
                    out.add((TextView) v);
                }
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectExpandedTimeViews(vg.getChildAt(i), out);
            }
        }
    }

    private static View findBarViewBetween(View v, int[] cLoc, float minX, float maxX, float targetY, float density) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findBarViewBetween(vg.getChildAt(i), cLoc, minX, maxX, targetY, density);
                if (found != null) return found;
            }
        }
        if (!(v instanceof TextView) && !(v instanceof ImageView)) {
            boolean isGroup = v instanceof ViewGroup;
            String cn = v.getClass().getName().toLowerCase();
            boolean explicitBar = (v instanceof ProgressBar)
                    || cn.contains("seek") || cn.contains("progress") || cn.contains("slider") || cn.contains("bar");
            if (!isGroup || explicitBar) {
                int w = v.getWidth();
                int h = v.getHeight();
                if (w > 45f * density && h > 0 && h <= 48f * density) {
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    float vx = loc[0] - cLoc[0];
                    float vy = (loc[1] - cLoc[1]) + h * 0.5f;
                    if (Math.abs(vy - targetY) <= 22f * density && vx >= minX - 16f * density && (vx + w) <= maxX + 16f * density) {
                        return v;
                    }
                }
            }
        }
        return null;
    }

    private static TextView findArtistTextView(View root, String artist, String title) {
        java.util.ArrayList<TextView> candidates = new java.util.ArrayList<>();
        collectExpandedTextViews(root, candidates);
        if (candidates.isEmpty()) return null;

        // 1. Prefer previously tagged lyrics view
        for (TextView tv : candidates) {
            if (Boolean.TRUE.equals(tv.getTag(TAG_IS_LYRICS_VIEW))) {
                return tv;
            }
        }
        // 2. Match exact artist text
        if (artist != null && !artist.isEmpty()) {
            String lowArtist = artist.toLowerCase();
            for (TextView tv : candidates) {
                CharSequence cs = tv.getText();
                if (cs != null) {
                    String s = cs.toString().trim().toLowerCase();
                    if (s.equals(lowArtist) || s.contains(lowArtist)) {
                        return tv;
                    }
                }
            }
        }
        // 3. Fallback: pick the TextView directly below title (2nd non-time TextView)
        TextView titleTv = null;
        for (TextView tv : candidates) {
            CharSequence cs = tv.getText();
            if (cs != null && title != null && !title.isEmpty() && cs.toString().trim().equalsIgnoreCase(title)) {
                titleTv = tv;
                break;
            }
        }
        if (titleTv != null) {
            int[] tLoc = new int[2];
            titleTv.getLocationOnScreen(tLoc);
            TextView best = null;
            int bestDy = Integer.MAX_VALUE;
            for (TextView tv : candidates) {
                if (tv == titleTv) continue;
                int[] loc = new int[2];
                tv.getLocationOnScreen(loc);
                int dy = loc[1] - tLoc[1];
                if (dy > 2 && dy < bestDy) {
                    bestDy = dy;
                    best = tv;
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private static void collectExpandedTextViews(View v, java.util.ArrayList<TextView> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView && isInsideExpandedCapsule(v)) {
            TextView tv = (TextView) v;
            CharSequence cs = tv.getText();
            if (cs != null) {
                String s = cs.toString().trim();
                if (!s.isEmpty() && !isTimeText(s)) {
                    out.add(tv);
                }
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectExpandedTextViews(vg.getChildAt(i), out);
            }
        }
    }

    private static ImageView findCoverImageView(View root) {
        if (root == null) return null;
        if (root instanceof ImageView) {
            String cn = root.getClass().getName();
            if (cn.contains("IslandAnimatableImageView")) {
                return (ImageView) root;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ImageView found = findCoverImageView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static volatile java.util.concurrent.ExecutorService mixLrcExec = null;
    private static volatile boolean mixRepeatOneActive = false;
    private static volatile long lastRepeatSeekMs = 0L;
    private static final java.util.Map<Object, String> MIX_LAST_KEY =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, String>());
    private static final java.util.Map<Object, String> MIX_CACHED_LRC =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, String>());
    private static final java.util.Map<Object, String> MIX_CACHED_MID =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, String>());
    private static final java.util.Map<Object, Boolean> MIX_USING_OIB =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, Boolean>());

    private static boolean isThirdPartyMusicPkg(Object obj) {
        try {
            Object p = XposedHelpers.getObjectField(obj, "playPackageName");
            if (p instanceof String && !((String) p).isEmpty()) {
                String pkg = (String) p;
                return !("com.android.bbkmusic".equals(pkg)
                        || "com.tencent.qqmusic".equals(pkg)
                        || "com.netease.cloudmusic".equals(pkg)
                        || "com.kugou.android".equals(pkg)
                        || "cn.kuwo.player".equals(pkg));
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static String buildCleanLrcString(java.util.List<LyricsManager.LyricLine> parsed) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parsed.size(); i++) {
            LyricsManager.LyricLine ll = parsed.get(i);
            String clean = LyricsManager.stripWordTags(ll.text);
            if (clean.isEmpty()) continue;
            long ms = Math.max(0L, ll.timeMs);
            long min = ms / 60000L;
            long sec = (ms % 60000L) / 1000L;
            long rem = ms % 1000L;
            sb.append(String.format(java.util.Locale.US, "[%02d:%02d.%03d]%s\n", min, sec, rem, clean));
        }
        return sb.toString();
    }

    private static long extractMixLineTimeMs(Object item) {
        if (item == null) return -1L;
        try {
            Object av = XposedHelpers.getObjectField(item, "a");
            if (av instanceof Number && ((Number) av).longValue() >= 0L) return ((Number) av).longValue();
        } catch (Throwable ignored) {}
        try {
            Object b = XposedHelpers.callMethod(item, "b");
            if (b instanceof Number && ((Number) b).longValue() >= 0L) return ((Number) b).longValue();
        } catch (Throwable ignored) {}
        return -1L;
    }

    private static void syncMixPositionNow(Object helper, Context ctx) {
        try {
            long pos = MediaTracker.getPositionMs(ctx);
            if (pos < 0L) pos = 0L;
            int off = LyricsManager.isBluetoothOutput(ctx) ? HookPrefs.lyricsBtOffsetMs : HookPrefs.lyricsOffsetMs;
            long adj = Math.max(0L, pos + 45L + off);
            XposedHelpers.callMethod(helper, "T", adj, true);
        } catch (Throwable ignored) {}
    }

    private static void syncMixFavoriteIcon(Object panel) {
        if (panel == null || !isThirdPartyMusicPkg(panel)) return;
        try {
            Context ctx = (panel instanceof View) ? ((View) panel).getContext() : null;
            if (ctx == null) return;
            boolean liked = MediaTracker.isCurrentTrackLiked(ctx);
            String mid = "";
            try {
                Object m = XposedHelpers.getObjectField(panel, "mMusicId");
                if (m instanceof String) mid = (String) m;
            } catch (Throwable ignored) {}
            XposedHelpers.callMethod(panel, "setFavorite", liked, mid);
        } catch (Throwable ignored) {}
    }

    private static void pushMixLrcToPanel(final Object panel, final Object helper, final Context ctx,
                                          final String lrcStr, final String musicId) {
        try {
            MIX_USING_OIB.put(helper, Boolean.TRUE);
            XposedHelpers.setObjectField(helper, "n", "");
            XposedHelpers.callMethod(panel, "onLrcChanged", false, lrcStr, musicId, "oib");
            Runnable ensureShow = new Runnable() {
                @Override public void run() {
                    try {
                        XposedHelpers.callMethod(helper, "j0");
                        Object blankV = XposedHelpers.getObjectField(helper, "g");
                        if (blankV instanceof View) ((View) blankV).setVisibility(View.GONE);
                        Object lv = XposedHelpers.getObjectField(helper, "f");
                        if (lv instanceof View) ((View) lv).setVisibility(View.VISIBLE);
                        syncMixPositionNow(helper, ctx);
                    } catch (Throwable ignored) {}
                }
            };
            if (panel instanceof View) {
                ((View) panel).post(ensureShow);
                ((View) panel).postDelayed(ensureShow, 180L);
            } else {
                ensureShow.run();
            }
        } catch (Throwable ignored) {}
    }

    private static void triggerMixPanelLyrics(final Object panel, boolean forceRepush) {
        if (panel == null) return;
        try {
            final Object helper = XposedHelpers.getObjectField(panel, "lrcHelper");
            if (helper == null) return;
            final Context ctx = (Context) XposedHelpers.getObjectField(helper, "i");
            if (ctx == null) return;
            HookPrefs.ensureInit(ctx);
            syncMixFavoriteIcon(panel);
            if (!HookPrefs.lyricsSubtitle && !HookPrefs.lyricsKaraoke && HookPrefs.karaokeStyle == 0) return;

            String title = null;
            String artist = null;
            String musicId = null;
            try { title = (String) XposedHelpers.getObjectField(panel, "mTrackName"); } catch (Throwable ignored) {}
            try { artist = (String) XposedHelpers.getObjectField(panel, "mArtistName"); } catch (Throwable ignored) {}
            try {
                Object mid = XposedHelpers.getObjectField(panel, "mMusicId");
                if (mid instanceof String && !((String) mid).trim().isEmpty()) musicId = ((String) mid).trim();
            } catch (Throwable ignored) {}
            if (title == null || title.trim().isEmpty()) {
                title = MediaTracker.getTitle(ctx);
                artist = MediaTracker.getArtist(ctx);
            }
            if (title == null || title.trim().isEmpty()) return;
            final String fTitle = title.trim();
            final String fArtist = artist != null ? artist.trim() : "";
            final String fMusicId = (musicId != null && !musicId.isEmpty()) ? musicId : (fArtist + "_" + fTitle);

            final String reqKey = (fArtist + "|" + fTitle).toLowerCase(java.util.Locale.ROOT);
            String cachedLrc = MIX_CACHED_LRC.get(helper);
            if (reqKey.equals(MIX_LAST_KEY.get(helper)) && cachedLrc != null && !cachedLrc.isEmpty()) {
                if (forceRepush) {
                    pushMixLrcToPanel(panel, helper, ctx, cachedLrc, fMusicId);
                } else {
                    syncMixPositionNow(helper, ctx);
                }
                return;
            }

            MIX_LAST_KEY.put(helper, reqKey);
            MIX_CACHED_LRC.remove(helper);
            MIX_CACHED_MID.put(helper, fMusicId);
            if (mixLrcExec == null) {
                synchronized (XposedEntry.class) {
                    if (mixLrcExec == null) mixLrcExec = java.util.concurrent.Executors.newSingleThreadExecutor();
                }
            }
            final android.os.Handler mainH = getLyricsHandler();
            if (mainH == null) return;
            final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            final long durMs = MediaTracker.getDurationMs(appCtx);
            mixLrcExec.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        java.util.List<LyricsManager.LyricLine> parsed =
                                LyricsManager.fetchParsedLinesSync(appCtx, fArtist, fTitle, durMs);
                        if (parsed == null || parsed.isEmpty()) return;
                        final String lrcStr = buildCleanLrcString(parsed);
                        if (lrcStr.isEmpty()) return;
                        mainH.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!reqKey.equals(MIX_LAST_KEY.get(helper))) return;
                                MIX_CACHED_LRC.put(helper, lrcStr);
                                pushMixLrcToPanel(panel, helper, appCtx, lrcStr, fMusicId);
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void hideLoadingChildren(View v) {
        if (v == null) return;
        String cn = v.getClass().getSimpleName();
        if (cn.contains("Progress") || cn.contains("Loading") || cn.contains("Blank")) {
            v.setVisibility(View.GONE);
            return;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String t = cs.toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (t.equals("loading") || t.contains("загрузк") || t.contains("加载")) {
                    v.setVisibility(View.GONE);
                    return;
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View ch = vg.getChildAt(i);
                if (!"oib_native_tab_queue".equals(ch.getTag())) {
                    hideLoadingChildren(ch);
                }
            }
        }
    }

    private static void enableMixPlaylistViews(View v) {
        if (v == null) return;
        try {
            String idName = safeResEntryName(v);
            boolean isPlaylistView = idName.contains("playlist") || idName.contains("music_list") || idName.contains("play_list");
            if (!isPlaylistView && v instanceof TextView) {
                CharSequence cs = ((TextView) v).getText();
                if (cs != null) {
                    String t = cs.toString().trim().toLowerCase(java.util.Locale.ROOT);
                    if ("playlist".equals(t) || "плейлист".equals(t) || "播放列表".equals(t)) {
                        isPlaylistView = true;
                    }
                }
            }
            if (isPlaylistView) {
                v.setEnabled(true);
                if (v.getAlpha() < 0.85f) v.setAlpha(1f);
                ViewParent p = v.getParent();
                if (p instanceof View) {
                    View pv = (View) p;
                    pv.setEnabled(true);
                    pv.setClickable(true);
                    if (pv.getAlpha() < 0.85f) pv.setAlpha(1f);
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    enableMixPlaylistViews(vg.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void populateNativeMusicListTab(final ViewGroup tabView) {
        if (tabView == null) return;
        try {
            final Context ctx = tabView.getContext();
            if (ctx == null) return;
            final java.util.List<android.media.session.MediaSession.QueueItem> queue = MediaTracker.getQueue(ctx);
            final float d0 = ctx.getResources().getDisplayMetrics().density;
            final String TAG_Q0 = "oib_native_tab_queue";
            if (queue == null || queue.isEmpty()) {
                View oldEmpty = tabView.findViewWithTag(TAG_Q0);
                if (oldEmpty != null) tabView.removeView(oldEmpty);
                hideLoadingChildren(tabView);

                android.widget.LinearLayout box = new android.widget.LinearLayout(ctx);
                box.setTag(TAG_Q0);
                box.setOrientation(android.widget.LinearLayout.VERTICAL);
                box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                box.setPadding(Math.round(24f * d0), Math.round(32f * d0), Math.round(24f * d0), Math.round(24f * d0));

                android.widget.TextView tvInfo = new android.widget.TextView(ctx);
                tvInfo.setText("Плеер не передаёт очередь треков в систему");
                tvInfo.setTextColor(0xB8FFFFFF);
                tvInfo.setTextSize(14f);
                tvInfo.setGravity(android.view.Gravity.CENTER);
                box.addView(tvInfo);

                android.widget.TextView btnOpen = new android.widget.TextView(ctx);
                btnOpen.setText("Открыть плеер");
                btnOpen.setTextColor(0xFFFFFFFF);
                btnOpen.setTextSize(14f);
                btnOpen.setTypeface(null, android.graphics.Typeface.BOLD);
                btnOpen.setPadding(Math.round(22f * d0), Math.round(10f * d0), Math.round(22f * d0), Math.round(10f * d0));
                android.graphics.drawable.GradientDrawable btnBg = new android.graphics.drawable.GradientDrawable();
                btnBg.setColor(0x33FFFFFF);
                btnBg.setCornerRadius(20f * d0);
                btnOpen.setBackground(btnBg);
                android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(-2, -2);
                blp.topMargin = Math.round(16f * d0);
                btnOpen.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                            String pkg = mc != null ? mc.getPackageName() : null;
                            if (pkg != null) {
                                android.content.Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                                if (li != null) {
                                    li.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                                    ctx.startActivity(li);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                });
                box.addView(btnOpen, blp);

                ViewGroup.MarginLayoutParams elp = (tabView instanceof android.widget.FrameLayout)
                        ? new android.widget.FrameLayout.LayoutParams(-1, -1)
                        : new ViewGroup.MarginLayoutParams(-1, -1);
                elp.topMargin = Math.round(106f * d0);
                tabView.addView(box, elp);
                return;
            }

            final float d = ctx.getResources().getDisplayMetrics().density;
            final String TAG_Q = "oib_native_tab_queue";
            View old = tabView.findViewWithTag(TAG_Q);
            if (old != null) tabView.removeView(old);

            hideLoadingChildren(tabView);

            final android.widget.ScrollView sv = new android.widget.ScrollView(ctx);
            sv.setTag(TAG_Q);
            sv.setVerticalScrollBarEnabled(false);
            sv.setPadding(Math.round(16f * d), Math.round(6f * d), Math.round(16f * d), Math.round(18f * d));
            sv.setClipToPadding(false);

            android.widget.LinearLayout listBox = new android.widget.LinearLayout(ctx);
            listBox.setOrientation(android.widget.LinearLayout.VERTICAL);
            sv.addView(listBox);

            long activeId = MediaTracker.getActiveQueueItemId(ctx);
            View activeRowRef = null;
            for (int i = 0; i < queue.size(); i++) {
                final android.media.session.MediaSession.QueueItem qi = queue.get(i);
                if (qi == null || qi.getDescription() == null) continue;
                final long qid = qi.getQueueId();
                boolean isAct = (qid == activeId);
                CharSequence tCs = qi.getDescription().getTitle();
                CharSequence sCs = qi.getDescription().getSubtitle();
                String tStr = tCs != null ? tCs.toString().trim() : ("Трек " + (i + 1));
                String sStr = sCs != null ? sCs.toString().trim() : "";

                android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
                row.setOrientation(android.widget.LinearLayout.VERTICAL);
                row.setPadding(Math.round(12f * d), Math.round(10f * d), Math.round(12f * d), Math.round(10f * d));
                if (isAct) {
                    android.graphics.drawable.GradientDrawable rowBg = new android.graphics.drawable.GradientDrawable();
                    rowBg.setColor(0x26FFFFFF);
                    rowBg.setCornerRadius(14f * d);
                    row.setBackground(rowBg);
                    activeRowRef = row;
                }

                android.widget.TextView rTitle = new android.widget.TextView(ctx);
                rTitle.setText(isAct ? ("● " + tStr) : tStr);
                rTitle.setSingleLine(true);
                rTitle.setEllipsize(TextUtils.TruncateAt.END);
                rTitle.setTextSize(14.5f);
                rTitle.setTextColor(isAct ? 0xFFFFFFFF : 0xD4FFFFFF);
                if (isAct) rTitle.setTypeface(null, android.graphics.Typeface.BOLD);
                row.addView(rTitle);

                if (!sStr.isEmpty()) {
                    android.widget.TextView rSub = new android.widget.TextView(ctx);
                    rSub.setText(sStr);
                    rSub.setSingleLine(true);
                    rSub.setEllipsize(TextUtils.TruncateAt.END);
                    rSub.setTextSize(12f);
                    rSub.setTextColor(isAct ? 0xB8FFFFFF : 0x77FFFFFF);
                    row.addView(rSub);
                }

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        MediaTracker.skipToQueueItem(ctx, qid);
                        tabView.postDelayed(new Runnable() {
                            @Override public void run() { populateNativeMusicListTab(tabView); }
                        }, 300L);
                    }
                });
                listBox.addView(row);
            }

            ViewGroup.MarginLayoutParams lp;
            if (tabView instanceof android.widget.FrameLayout) {
                lp = new android.widget.FrameLayout.LayoutParams(-1, -1);
            } else if (tabView instanceof android.widget.RelativeLayout) {
                lp = new android.widget.RelativeLayout.LayoutParams(-1, -1);
            } else {
                lp = new ViewGroup.MarginLayoutParams(-1, -1);
            }
            lp.topMargin = Math.round(106f * d);
            tabView.addView(sv, lp);

            if (activeRowRef != null) {
                final View scrollTarget = activeRowRef;
                sv.post(new Runnable() {
                    @Override public void run() {
                        sv.scrollTo(0, Math.max(0, scrollTarget.getTop() - Math.round(60f * d)));
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private void hookMusicWidgetMix(final ClassLoader cl) {
        try {
            // Enable native lyrics (bit 8) & playlist (bits 4, 16) capabilities for Yandex Music & all players
            Class<?> h1Cls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.h1", cl);
            if (h1Cls != null) {
                XposedHelpers.findAndHookMethod(h1Cls, "c", int.class, int.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        if (!(param.args[1] instanceof Integer)) return;
                        int bit = (Integer) param.args[1];
                        if (bit == 8) {
                            if (HookPrefs.lyricsSubtitle || HookPrefs.lyricsKaraoke || HookPrefs.karaokeStyle > 0) {
                                param.setResult(Boolean.TRUE);
                            }
                        } else if (bit == 4 || bit == 16) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });
            }

            // Notification Shade / Control Center card (com.vivo.musicmixcard)
            Class<?> mixCardCtrlCls = XposedHelpers.findClassIfExists("com.vivo.musicmixcard.view.MusicControlPanelView", cl);
            if (mixCardCtrlCls != null) {
                android.util.Log.i("OIB_MIX", "Hooking com.vivo.musicmixcard.view.MusicControlPanelView");
                try {
                    XposedHelpers.findAndHookMethod(mixCardCtrlCls, "d", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(Boolean.TRUE);
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(mixCardCtrlCls, "setFavorite", boolean.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                View ctrlV = (View) param.thisObject;
                                Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                if (ctx == null) return;
                                android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                long now = android.os.SystemClock.uptimeMillis();
                                boolean desired = ((now - lastManualLikeMs) < 2500L)
                                        ? lastManualLikeState
                                        : MediaTracker.isCurrentTrackLiked(ctx);
                                param.args[0] = desired;
                            } catch (Throwable ignored) {}
                        }
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object fv = XposedHelpers.callMethod(param.thisObject, "getFavoriteView");
                                if (fv instanceof View) {
                                    View v = (View) fv;
                                    v.setEnabled(true);
                                    v.setClickable(true);
                                    if (v.getAlpha() < 0.85f) v.setAlpha(1f);
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(mixCardCtrlCls, "setPackageName", String.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View ctrlV = (View) param.thisObject;
                                Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                if (ctx == null) return;
                                android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                long now = android.os.SystemClock.uptimeMillis();
                                boolean desired = ((now - lastManualLikeMs) < 2500L)
                                        ? lastManualLikeState
                                        : MediaTracker.isCurrentTrackLiked(ctx);
                                XposedHelpers.callMethod(param.thisObject, "setFavorite", desired);
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(mixCardCtrlCls, "onClick", View.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                View clicked = (param.args != null && param.args.length > 0 && param.args[0] instanceof View)
                                        ? (View) param.args[0] : null;
                                if (clicked == null) return;
                                Object favObj = XposedHelpers.callMethod(param.thisObject, "getFavoriteView");
                                if (!(favObj instanceof View)) return;
                                View favView = (View) favObj;
                                boolean isFav = (clicked == favView)
                                        || (clicked.getId() != View.NO_ID && clicked.getId() == favView.getId());
                                if (!isFav) return;
                                final View ctrlV = (View) param.thisObject;
                                Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                if (ctx == null) return;
                                android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                long now = android.os.SystemClock.uptimeMillis();
                                final boolean nextLiked;
                                if ((now - lastManualLikeMs) < 2500L) {
                                    nextLiked = !lastManualLikeState;
                                    MediaTracker.toggleLike(ctx);
                                } else {
                                    nextLiked = MediaTracker.toggleLike(ctx);
                                }
                                lastManualLikeMs = now;
                                lastManualLikeState = nextLiked;
                                clicked.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                                XposedHelpers.callMethod(param.thisObject, "setFavorite", nextLiked);
                                final Object targetCtrl = param.thisObject;
                                ctrlV.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        try { XposedHelpers.callMethod(targetCtrl, "setFavorite", nextLiked); } catch (Throwable ignored) {}
                                    }
                                }, 180L);
                                android.util.Log.i("OIB_MIX", "MixCard fav click -> nextLiked=" + nextLiked);
                                param.setResult(null);
                            } catch (Throwable t) {
                                android.util.Log.w("OIB_MIX", "MixCard onClick err: " + t);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }

            // Universal Heart / Like across ALL surfaces: Dynamic Island, Control Center, Lockscreen, Widget
            Class<?> ctrlCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.view.MusicControlPanelView", cl);
            Class<?> menuItemCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.view.steep.cardview.MenuItemView", cl);
            if (ctrlCls != null) {
                try {
                    XposedHelpers.findAndHookMethod(ctrlCls, "isFavoriteEnable", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(Boolean.TRUE);
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(ctrlCls, "hasFavorite", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(Boolean.TRUE);
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedBridge.hookAllMethods(ctrlCls, "initView", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View ctrlV = (View) param.thisObject;
                                Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                Object fv = XposedHelpers.getObjectField(param.thisObject, "mFavoriteItemView");
                                if (fv instanceof View) {
                                    View v = (View) fv;
                                    v.setEnabled(true);
                                    v.setClickable(true);
                                    v.setAlpha(1f);
                                }
                                Object hv = XposedHelpers.getObjectField(param.thisObject, "mHotAreaFavoriteItemView");
                                if (hv instanceof View) {
                                    View v = (View) hv;
                                    v.setEnabled(true);
                                    v.setClickable(true);
                                }
                                if (ctx != null) {
                                    XposedHelpers.callMethod(param.thisObject, "setFavorite", MediaTracker.isCurrentTrackLiked(ctx));
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(ctrlCls, "setFavorite", boolean.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                View ctrlV = (View) param.thisObject;
                                Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                if (ctx == null) return;
                                android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                long now = android.os.SystemClock.uptimeMillis();
                                boolean desired = ((now - lastManualLikeMs) < 2500L)
                                        ? lastManualLikeState
                                        : MediaTracker.isCurrentTrackLiked(ctx);
                                param.args[0] = desired;
                            } catch (Throwable ignored) {}
                        }
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object fv = XposedHelpers.getObjectField(param.thisObject, "mFavoriteItemView");
                                if (fv instanceof View) {
                                    View v = (View) fv;
                                    v.setEnabled(true);
                                    v.setClickable(true);
                                    if (v.getAlpha() < 0.85f) v.setAlpha(1f);
                                }
                                Object hv = XposedHelpers.getObjectField(param.thisObject, "mHotAreaFavoriteItemView");
                                if (hv instanceof View) {
                                    View v = (View) hv;
                                    v.setEnabled(true);
                                    v.setClickable(true);
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
                if (menuItemCls != null) {
                    try {
                        XposedHelpers.findAndHookMethod(ctrlCls, "onFavoriteItemClick", menuItemCls, new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam param) {
                                try {
                                    final View ctrlV = (View) param.thisObject;
                                    Context ctx = ctrlV != null ? ctrlV.getContext() : null;
                                    if (ctx == null) return;
                                    android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                    if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                    long now = android.os.SystemClock.uptimeMillis();
                                    final boolean nextLiked;
                                    if ((now - lastManualLikeMs) < 2500L) {
                                        nextLiked = !lastManualLikeState;
                                        MediaTracker.toggleLike(ctx);
                                    } else {
                                        nextLiked = MediaTracker.toggleLike(ctx);
                                    }
                                    lastManualLikeMs = now;
                                    lastManualLikeState = nextLiked;
                                    XposedHelpers.callMethod(param.thisObject, "setFavorite", nextLiked);
                                    param.setResult(null);
                                } catch (Throwable ignored) {}
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            }
            String[] lockFavClasses = new String[]{
                    "com.vivo.musicwidgetmix.view.steep.lockview.BaseLockScreenMusicWidgetV1",
                    "com.vivo.musicwidgetmix.view.steep.lockview.LockScreenMusicWidgetV1"
            };
            for (String lfc : lockFavClasses) {
                try {
                    Class<?> lfCls = XposedHelpers.findClassIfExists(lfc, cl);
                    if (lfCls != null) {
                        XposedHelpers.findAndHookMethod(lfCls, "setFavorite", boolean.class, String.class, new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam param) {
                                try {
                                    View v = (param.thisObject instanceof View) ? (View) param.thisObject : null;
                                    Context ctx = v != null ? v.getContext() : null;
                                    if (ctx == null) return;
                                    android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                                    if (mc != null && "com.android.bbkmusic".equals(mc.getPackageName())) return;
                                    long now = android.os.SystemClock.uptimeMillis();
                                    param.args[0] = ((now - lastManualLikeMs) < 2500L)
                                            ? lastManualLikeState
                                            : MediaTracker.isCurrentTrackLiked(ctx);
                                } catch (Throwable ignored) {}
                            }
                        });
                    }
                } catch (Throwable ignored) {}
            }

            // Force-enable Playlist button on MusicPlayPanelContainer
            try {
                Class<?> contCls = XposedHelpers.findClassIfExists(
                        "com.vivo.musicwidgetmix.view.steep.cardview.MusicPlayPanelContainer", cl);
                if (contCls != null) {
                    XposedHelpers.findAndHookMethod(contCls, "initPlayList", boolean.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = Boolean.TRUE;
                        }
                    });
                }
            } catch (Throwable ignored) {}

            // Populate native OriginOS Playlist screen (< Яндекс Музыка | Playlist ...) instead of infinite Loading
            String[] tabViews = new String[]{
                    "com.vivo.musicwidgetmix.view.steep.cardview.list.MusicListTabView",
                    "com.vivo.musicwidgetmix.view.steep.cardview.list.FlipMusicListTabView"
            };
            for (String tvName : tabViews) {
                Class<?> tvCls = XposedHelpers.findClassIfExists(tvName, cl);
                if (tvCls == null) continue;
                try {
                    XposedHelpers.findAndHookMethod(tvCls, "setListData", int.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof ViewGroup) {
                                final ViewGroup vg = (ViewGroup) param.thisObject;
                                final int tabIdx = (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer)
                                        ? (Integer) param.args[0] : 0;
                                vg.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        if (tabIdx == 0) {
                                            populateNativeMusicListTab(vg);
                                        } else {
                                            View old = vg.findViewWithTag("oib_native_tab_queue");
                                            if (old != null) vg.removeView(old);
                                        }
                                    }
                                }, 140L);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }

            String[] panels = new String[]{
                    "com.vivo.musicwidgetmix.view.steep.cardview.MusicPlayPanel",
                    "com.vivo.musicwidgetmix.view.steep.cardview.MusicPlayPanelLand",
                    "com.vivo.musicwidgetmix.view.steep.cardview.MusicPlayPanelFlip"
            };
            for (String pName : panels) {
                Class<?> pCls = XposedHelpers.findClassIfExists(pName, cl);
                if (pCls == null) continue;
                try {
                    XposedHelpers.findAndHookMethod(pCls, "onMusicInfoChanged",
                            String.class, String.class, String.class, new XC_MethodHook() {
                                @Override protected void afterHookedMethod(MethodHookParam param) {
                                    triggerMixPanelLyrics(param.thisObject, true);
                                }
                            });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(pCls, "enterLrc", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            triggerMixPanelLyrics(param.thisObject, true);
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(pCls, "panelVisibilityChanged", boolean.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(param.args[0])) {
                                triggerMixPanelLyrics(param.thisObject, true);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    for (java.lang.reflect.Method m : pCls.getDeclaredMethods()) {
                        String mn = m.getName().toLowerCase(java.util.Locale.ROOT);
                        if (!(mn.contains("playlist") || mn.contains("musiclist") || mn.contains("supportlist") || mn.contains("listenable"))) {
                            continue;
                        }
                        Class<?>[] pts = m.getParameterTypes();
                        if (pts.length == 0 && (m.getReturnType() == boolean.class || m.getReturnType() == Boolean.class)) {
                            XposedBridge.hookMethod(m, new XC_MethodHook() {
                                @Override protected void beforeHookedMethod(MethodHookParam param) {
                                    param.setResult(Boolean.TRUE);
                                }
                            });
                        } else if (pts.length == 1 && (pts[0] == boolean.class || pts[0] == Boolean.class)
                                && (mn.contains("enable") || mn.contains("support") || mn.contains("clickable"))) {
                            XposedBridge.hookMethod(m, new XC_MethodHook() {
                                @Override protected void beforeHookedMethod(MethodHookParam param) {
                                    param.args[0] = Boolean.TRUE;
                                }
                            });
                        }
                    }
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(pCls, "refreshMusicInfo", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            triggerMixPanelLyrics(param.thisObject, true);
                            if (param.thisObject instanceof ViewGroup) {
                                ViewGroup vg = (ViewGroup) param.thisObject;
                                HookPrefs.ensureInit(vg.getContext());
                                enableMixPlaylistViews(vg);
                                scanForExpandedSeekBars(vg, expandedSeekDrawHook);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedBridge.hookAllMethods(pCls, "onLayout", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof ViewGroup) {
                                ViewGroup vg = (ViewGroup) param.thisObject;
                                scanForExpandedSeekBars(vg, expandedSeekDrawHook);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedHelpers.findAndHookMethod(pCls, "onLrcChanged",
                            boolean.class, String.class, String.class, String.class, new XC_MethodHook() {
                                @Override protected void afterHookedMethod(MethodHookParam param) {
                                    if ("oib".equals(param.args[3])) return;
                                    String lrcArg = param.args[1] instanceof String ? (String) param.args[1] : "";
                                    if (lrcArg.trim().isEmpty()) {
                                        triggerMixPanelLyrics(param.thisObject, true);
                                    } else {
                                        try {
                                            Object helper = XposedHelpers.getObjectField(param.thisObject, "lrcHelper");
                                            if (helper != null) MIX_USING_OIB.remove(helper);
                                        } catch (Throwable ignored) {}
                                    }
                                }
                            });
                } catch (Throwable ignored) {}

                // Animated Cover Mesh Gradient in Origin Player panels
                try {
                    XposedHelpers.findAndHookMethod(pCls, "dispatchDraw", android.graphics.Canvas.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (!HookPrefs.mixMeshGradient) return;
                            if (!(param.thisObject instanceof View) || !(param.args[0] instanceof android.graphics.Canvas)) return;
                            drawMixMeshGradient((View) param.thisObject, (android.graphics.Canvas) param.args[0]);
                        }
                    });
                } catch (Throwable ignored) {}

                // Universal Repeat One (⇄) for Yandex Music & all players
                try {
                    XposedHelpers.findAndHookMethod(pCls, "onLoopModeIconClicked", boolean.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (isThirdPartyMusicPkg(param.thisObject) && param.thisObject instanceof View) {
                                Context ctx = ((View) param.thisObject).getContext();
                                if (ctx != null) {
                                    if (!MediaTracker.triggerLoopOrShuffle(ctx)) {
                                        mixRepeatOneActive = !mixRepeatOneActive;
                                        try {
                                            XposedHelpers.callMethod(param.thisObject, "setLoopMode", mixRepeatOneActive ? 1 : 0);
                                        } catch (Throwable ignored) {}
                                        android.widget.Toast.makeText(ctx,
                                                mixRepeatOneActive ? "Повтор трека: Вкл" : "Повтор трека: Выкл",
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                    param.setResult(null);
                                }
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }

            // Hook o8.s.i0 (called every time lyrics screen opens) + o8.s.T (position tick + Repeat One loop)
            Class<?> helperCls = XposedHelpers.findClassIfExists("o8.s", cl);
            if (helperCls != null) {
                try {
                    Class<?> styleCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.model.SteepMusicStyleData$StyleData", cl);
                    if (styleCls != null) {
                        XposedHelpers.findAndHookMethod(helperCls, "i0",
                                styleCls, boolean.class, String.class, new XC_MethodHook() {
                                    @Override protected void afterHookedMethod(MethodHookParam param) {
                                        try {
                                            Object helper = param.thisObject;
                                            Object panel = XposedHelpers.getObjectField(helper, "A");
                                            if (panel == null) panel = XposedHelpers.getObjectField(helper, "B");
                                            if (panel == null) panel = XposedHelpers.getObjectField(helper, "C");
                                            if (panel != null) triggerMixPanelLyrics(panel, true);
                                        } catch (Throwable ignored) {}
                                    }
                                });
                    }
                } catch (Throwable ignored) {}

                XposedHelpers.findAndHookMethod(helperCls, "T", long.class, boolean.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Object helper = param.thisObject;
                            Context ctx = (Context) XposedHelpers.getObjectField(helper, "i");
                            long rawPos = (Long) param.args[0];

                            // Universal Repeat One: seek back to 0:00 right before track ends
                            if (mixRepeatOneActive && ctx != null) {
                                long dur = MediaTracker.getDurationMs(ctx);
                                long nowUp = SystemClock.uptimeMillis();
                                if (dur > 5000L && rawPos >= dur - 1400L && nowUp - lastRepeatSeekMs > 2500L) {
                                    lastRepeatSeekMs = nowUp;
                                    MediaTracker.seekTo(ctx, 0L);
                                }
                            }

                            if (!Boolean.TRUE.equals(MIX_USING_OIB.get(helper))) return;
                            int off = (ctx != null && LyricsManager.isBluetoothOutput(ctx))
                                    ? HookPrefs.lyricsBtOffsetMs : HookPrefs.lyricsOffsetMs;
                            param.args[0] = Math.max(0L, rawPos + 45L + off);
                        } catch (Throwable ignored) {}
                    }


                });
            }

            // Seek active player (Yandex Music, etc.) when user taps any lyric line
            Class<?> clickCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.lrc.g", cl);
            if (clickCls != null) {
                XposedHelpers.findAndHookMethod(clickCls, "onItemClick",
                        android.widget.AdapterView.class, View.class, int.class, long.class, new XC_MethodHook() {
                            @Override protected void afterHookedMethod(MethodHookParam param) {
                                try {
                                    android.widget.AdapterView<?> parent = (android.widget.AdapterView<?>) param.args[0];
                                    int pos = (Integer) param.args[2];
                                    if (parent == null || pos < 0) return;
                                    Object item = parent.getItemAtPosition(pos);
                                    if (item == null) return;
                                    long lineMs = extractMixLineTimeMs(item);
                                    if (lineMs < 0L) return;
                                    Context ctx = parent.getContext();
                                    if (ctx == null) return;
                                    int off = LyricsManager.isBluetoothOutput(ctx)
                                            ? HookPrefs.lyricsBtOffsetMs : HookPrefs.lyricsOffsetMs;
                                    MediaTracker.seekTo(ctx, Math.max(0L, lineMs - off));
                                } catch (Throwable ignored) {}
                            }
                        });
            }
        } catch (Throwable ignored) {}
    }

    private static volatile String lastMixMeshTrackKey = "";
    private static volatile int mixMeshColor1 = 0xFF60A5FA;
    private static volatile int mixMeshColor2 = 0xFFA78BFA;
    private static volatile Paint mixMeshPaint = null;
    private static volatile android.graphics.Path mixMeshClipPath = null;
    private static volatile android.graphics.RectF mixMeshRect = null;

    private static void drawMixMeshGradient(View v, android.graphics.Canvas canvas) {
        try {
            int w = v.getWidth();
            int h = v.getHeight();
            if (w <= 40 || h <= 40) return;
            Context ctx = v.getContext();
            if (ctx == null) return;
            HookPrefs.ensureInit(ctx);
            if (!HookPrefs.mixMeshGradient) return;

            String tKey = MediaTracker.getTrackKey(ctx);
            if (tKey != null && !tKey.isEmpty() && !tKey.equals(lastMixMeshTrackKey)) {
                lastMixMeshTrackKey = tKey;
                try {
                    android.media.session.MediaController mc = MediaTracker.getActiveController(ctx);
                    android.media.MediaMetadata md = mc != null ? mc.getMetadata() : null;
                    android.graphics.Bitmap bmp = md != null ? md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART) : null;
                    if (bmp == null && md != null) bmp = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART);
                    if (bmp != null && !bmp.isRecycled()) {
                        ColorUtils.updateFromDrawable(new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp));
                    }
                } catch (Throwable ignored) {}
                mixMeshColor1 = ColorUtils.currentAccentColor;
                mixMeshColor2 = ColorUtils.secondaryAccentColor;
            }

            if (mixMeshPaint == null) {
                mixMeshPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                mixMeshPaint.setStyle(Paint.Style.FILL);
            }
            if (mixMeshClipPath == null) mixMeshClipPath = new android.graphics.Path();
            if (mixMeshRect == null) mixMeshRect = new android.graphics.RectF();

            float dp = ctx.getResources().getDisplayMetrics().density;
            float rad = 24f * dp;
            mixMeshRect.set(0f, 0f, w, h);
            mixMeshClipPath.reset();
            mixMeshClipPath.addRoundRect(mixMeshRect, rad, rad, android.graphics.Path.Direction.CW);

            float t = SystemClock.uptimeMillis() * 0.00055f;
            float cx1 = w * (0.28f + 0.20f * (float) Math.sin(t));
            float cy1 = h * (0.30f + 0.18f * (float) Math.cos(t * 0.83f));
            float cx2 = w * (0.74f + 0.18f * (float) Math.cos(t * 0.71f));
            float cy2 = h * (0.68f + 0.20f * (float) Math.sin(t * 0.91f));
            float cx3 = w * (0.50f + 0.24f * (float) Math.sin(t * 0.57f + 1.8f));
            float cy3 = h * (0.48f + 0.22f * (float) Math.cos(t * 0.63f + 0.9f));
            float r1 = Math.max(w, h) * 0.72f;
            float r2 = Math.max(w, h) * 0.66f;
            float r3 = Math.max(w, h) * 0.54f;

            int c1 = ColorUtils.withAlpha(mixMeshColor1, 92);
            int c2 = ColorUtils.withAlpha(mixMeshColor2, 82);
            int c3 = ColorUtils.withAlpha(mixMeshColor1, 56);

            int sc = canvas.save();
            canvas.clipPath(mixMeshClipPath);
            mixMeshPaint.setShader(new android.graphics.RadialGradient(cx1, cy1, r1, c1, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, mixMeshPaint);
            mixMeshPaint.setShader(new android.graphics.RadialGradient(cx2, cy2, r2, c2, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, mixMeshPaint);
            mixMeshPaint.setShader(new android.graphics.RadialGradient(cx3, cy3, r3, c3, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, mixMeshPaint);
            mixMeshPaint.setShader(null);
            canvas.restoreToCount(sc);

            if (v.isShown() && MediaTracker.isPlaying(ctx)) {
                v.postInvalidateDelayed(33L);
            }
        } catch (Throwable ignored) {}
    }


}
