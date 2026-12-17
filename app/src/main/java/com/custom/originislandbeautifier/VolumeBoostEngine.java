package com.custom.originislandbeautifier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import de.robv.android.xposed.XposedBridge;

/**
 * System-wide audio volume booster above 100% (runs inside com.android.systemui).
 * Uses global output-mix session 0 LoudnessEnhancer with automatic DynamicsProcessing fallback.
 */
public final class VolumeBoostEngine {
    private static final String TAG = "[OIB_VOL] ";
    private static final int MAX_GAIN_MB = 1800; // +18 dB safe ceiling

    private static final Object LOCK = new Object();
    private static volatile boolean initialized = false;
    private static volatile boolean loudnessFailed = false;
    private static volatile boolean dynamicsFailed = false;
    private static LoudnessEnhancer enhancer = null;
    private static DynamicsProcessing dynamics = null;
    private static int lastAppliedGainMb = -1;
    private static boolean lastAppliedEnabled = false;

    private VolumeBoostEngine() {}

    public static void ensureInit(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        if (!"com.android.systemui".equals(appCtx.getPackageName())) return;
        if (!initialized) {
            synchronized (LOCK) {
                if (!initialized) {
                    initialized = true;
                    try {
                        IntentFilter f = new IntentFilter();
                        f.addAction("android.media.VOLUME_CHANGED_ACTION");
                        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                        f.addAction(Intent.ACTION_HEADSET_PLUG);
                        f.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
                        BroadcastReceiver br = new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context context, Intent intent) {
                                apply(context);
                            }
                        };
                        if (Build.VERSION.SDK_INT >= 33) {
                            appCtx.registerReceiver(br, f, Context.RECEIVER_EXPORTED);
                        } else {
                            appCtx.registerReceiver(br, f);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "receiver err: " + t);
                    }
                }
            }
        }
        apply(appCtx);
    }

    public static void onPrefsUpdated(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        if (!"com.android.systemui".equals(appCtx.getPackageName())) return;
        apply(appCtx);
    }

    public static void apply(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        if (!"com.android.systemui".equals(appCtx.getPackageName())) return;

        boolean enabled = HookPrefs.volumeBoostEnabled;
        int level = Math.max(0, Math.min(100, HookPrefs.volumeBoostLevel));
        boolean onlyMax = HookPrefs.volumeBoostOnlyMax;

        if (!enabled || level <= 0) {
            releaseAll();
            return;
        }

        if (onlyMax) {
            try {
                AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (max > 0 && cur < max) {
                        disableOnly();
                        return;
                    }
                }
            } catch (Throwable ignored) {}
        }

        int gainMb = Math.round((level / 100f) * MAX_GAIN_MB);
        synchronized (LOCK) {
            if (!loudnessFailed) {
                try {
                    if (enhancer == null) {
                        enhancer = new LoudnessEnhancer(0);
                    }
                    enhancer.setTargetGain(gainMb);
                    if (!enhancer.getEnabled()) {
                        enhancer.setEnabled(true);
                    }
                    if (!lastAppliedEnabled || lastAppliedGainMb != gainMb) {
                        lastAppliedEnabled = true;
                        lastAppliedGainMb = gainMb;
                        XposedBridge.log(TAG + "LoudnessEnhancer ON +" + (gainMb / 100f) + " dB");
                    }
                    return;
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "LoudnessEnhancer err, trying fallback: " + t);
                    releaseEnhancerLocked();
                    loudnessFailed = true;
                }
            }

            if (!dynamicsFailed && Build.VERSION.SDK_INT >= 28) {
                try {
                    if (dynamics == null) {
                        DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                                2, false, 0, false, 0, false, 0, true
                        ).build();
                        dynamics = new DynamicsProcessing(0, 0, cfg);
                        DynamicsProcessing.Limiter lim = new DynamicsProcessing.Limiter(
                                true, true, 0, 1.0f, 60.0f, 4.0f, -0.5f, 0.0f);
                        dynamics.setLimiterAllChannelsTo(lim);
                    }
                    float gainDb = gainMb / 100f;
                    dynamics.setInputGainAllChannelsTo(gainDb);
                    if (!dynamics.getEnabled()) {
                        dynamics.setEnabled(true);
                    }
                    if (!lastAppliedEnabled || lastAppliedGainMb != gainMb) {
                        lastAppliedEnabled = true;
                        lastAppliedGainMb = gainMb;
                        XposedBridge.log(TAG + "DynamicsProcessing ON +" + gainDb + " dB");
                    }
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "DynamicsProcessing err: " + t);
                    releaseDynamicsLocked();
                    dynamicsFailed = true;
                }
            }
        }
    }

    private static void disableOnly() {
        synchronized (LOCK) {
            try {
                if (enhancer != null && enhancer.getEnabled()) {
                    enhancer.setTargetGain(0);
                    enhancer.setEnabled(false);
                }
            } catch (Throwable ignored) {}
            try {
                if (dynamics != null && dynamics.getEnabled()) {
                    dynamics.setInputGainAllChannelsTo(0f);
                    dynamics.setEnabled(false);
                }
            } catch (Throwable ignored) {}
            lastAppliedEnabled = false;
            lastAppliedGainMb = 0;
        }
    }

    private static void releaseAll() {
        synchronized (LOCK) {
            releaseEnhancerLocked();
            releaseDynamicsLocked();
            lastAppliedEnabled = false;
            lastAppliedGainMb = -1;
        }
    }

    private static void releaseEnhancerLocked() {
        if (enhancer != null) {
            try { enhancer.setEnabled(false); } catch (Throwable ignored) {}
            try { enhancer.release(); } catch (Throwable ignored) {}
            enhancer = null;
        }
    }

    private static void releaseDynamicsLocked() {
        if (dynamics != null) {
            try { dynamics.setEnabled(false); } catch (Throwable ignored) {}
            try { dynamics.release(); } catch (Throwable ignored) {}
            dynamics = null;
        }
    }
}
