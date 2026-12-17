package com.custom.originislandbeautifier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * System-wide audio volume booster above 100% (runs inside com.android.systemui).
 * Attaches DynamicsProcessing (+soft limiter) with LoudnessEnhancer fallback to BOTH:
 *  - global output mix session 0, AND
 *  - every active playback AudioSessionId discovered via AudioManager.getActivePlaybackConfigurations()
 *    + AudioPlaybackCallback (covers direct/offload players like Yandex Music, Spotify, YouTube, etc.).
 */
public final class VolumeBoostEngine {
    private static final String TAG = "[OIB_VOL] ";
    private static final float MAX_GAIN_DB = 22.0f; // up to +22 dB with soft limiter

    private static final Object LOCK = new Object();
    private static volatile boolean initialized = false;
    private static volatile Context cachedAppCtx = null;

    private static final class SessionEffects {
        DynamicsProcessing dp;
        LoudnessEnhancer le;
        int lastGainMb = -1;
        boolean enabled = false;
    }

    private static final Map<Integer, SessionEffects> sessionMap = new HashMap<Integer, SessionEffects>();
    private static Method getSessionIdMethod = null;
    private static Field sessionIdField = null;
    private static boolean reflectionResolved = false;

    private VolumeBoostEngine() {}

    public static void ensureInit(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        if (!"com.android.systemui".equals(appCtx.getPackageName())) return;
        cachedAppCtx = appCtx;

        if (!initialized) {
            synchronized (LOCK) {
                if (!initialized) {
                    initialized = true;
                    final Context fCtx = appCtx;
                    try {
                        IntentFilter f = new IntentFilter();
                        f.addAction("android.media.VOLUME_CHANGED_ACTION");
                        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                        f.addAction(Intent.ACTION_HEADSET_PLUG);
                        f.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
                        BroadcastReceiver br = new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context context, Intent intent) {
                                apply(fCtx);
                            }
                        };
                        if (Build.VERSION.SDK_INT >= 33) {
                            fCtx.registerReceiver(br, f, Context.RECEIVER_EXPORTED);
                        } else {
                            fCtx.registerReceiver(br, f);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "receiver err: " + t);
                    }

                    // Listen for active playback sessions so offload/per-session players get boosted immediately
                    try {
                        AudioManager am = (AudioManager) fCtx.getSystemService(Context.AUDIO_SERVICE);
                        if (am != null && Build.VERSION.SDK_INT >= 26) {
                            Handler h = new Handler(Looper.getMainLooper());
                            am.registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() {
                                @Override
                                public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                                    applyWithConfigs(fCtx, configs);
                                }
                            }, h);
                            // Delayed initial sync after SystemUI finishes booting
                            h.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    HookPrefs.ensureInit(fCtx);
                                    apply(fCtx);
                                }
                            }, 2500L);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "playbackCallback err: " + t);
                    }
                    XposedBridge.log(TAG + "VolumeBoostEngine initialized in com.android.systemui");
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
        ensureInit(appCtx);
        apply(appCtx);
    }

    public static void apply(Context ctx) {
        if (ctx == null) ctx = cachedAppCtx;
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx == null) appCtx = ctx;
        if (!"com.android.systemui".equals(appCtx.getPackageName())) return;

        List<AudioPlaybackConfiguration> configs = null;
        try {
            AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= 26) {
                configs = am.getActivePlaybackConfigurations();
            }
        } catch (Throwable ignored) {}
        applyWithConfigs(appCtx, configs);
    }

    private static void applyWithConfigs(Context appCtx, List<AudioPlaybackConfiguration> configs) {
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
                        disableAll();
                        return;
                    }
                }
            } catch (Throwable ignored) {}
        }

        float gainDb = (level / 100f) * MAX_GAIN_DB;
        int gainMb = Math.round(gainDb * 100f);

        Set<Integer> targetSessions = new HashSet<Integer>();
        targetSessions.add(0); // global output mix
        if (configs != null) {
            for (AudioPlaybackConfiguration cfg : configs) {
                int sid = extractSessionId(cfg);
                if (sid > 0) targetSessions.add(sid);
            }
        }

        synchronized (LOCK) {
            // Release ended per-app sessions (keep 0)
            Iterator<Integer> it = sessionMap.keySet().iterator();
            while (it.hasNext()) {
                Integer k = it.next();
                if (k != 0 && !targetSessions.contains(k)) {
                    releaseEffects(sessionMap.get(k));
                    it.remove();
                }
            }

            // Apply to session 0 and every active playback session
            for (Integer sid : targetSessions) {
                applyToSessionLocked(sid, gainDb, gainMb);
            }
        }
    }

    private static void applyToSessionLocked(int sessionId, float gainDb, int gainMb) {
        SessionEffects se = sessionMap.get(sessionId);
        if (se == null) {
            se = new SessionEffects();
            sessionMap.put(sessionId, se);
        }

        // Try DynamicsProcessing first (clean high-headroom gain + soft limiter, works great on Android 13-16)
        if (Build.VERSION.SDK_INT >= 28 && se.le == null) {
            try {
                if (se.dp == null) {
                    DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                            2, false, 0, false, 0, false, 0, true
                    ).build();
                    se.dp = new DynamicsProcessing(0, sessionId, cfg);
                }
                float postGain = Math.min(4.0f, gainDb * 0.22f);
                DynamicsProcessing.Limiter lim = new DynamicsProcessing.Limiter(
                        true, true, 0, 1.0f, 60.0f, 3.5f, -0.4f, postGain);
                se.dp.setLimiterAllChannelsTo(lim);
                se.dp.setInputGainAllChannelsTo(gainDb);
                if (!se.dp.getEnabled()) {
                    se.dp.setEnabled(true);
                }
                if (!se.enabled || se.lastGainMb != gainMb) {
                    se.enabled = true;
                    se.lastGainMb = gainMb;
                    XposedBridge.log(TAG + "DP sid=" + sessionId + " ON +" + String.format("%.1f", gainDb) + " dB");
                }
                return;
            } catch (Throwable t) {
                if (se.dp != null) {
                    try { se.dp.release(); } catch (Throwable ignored) {}
                    se.dp = null;
                }
            }
        }

        // Fallback: LoudnessEnhancer
        try {
            if (se.le == null) {
                se.le = new LoudnessEnhancer(sessionId);
            }
            se.le.setTargetGain(gainMb);
            if (!se.le.getEnabled()) {
                se.le.setEnabled(true);
            }
            if (!se.enabled || se.lastGainMb != gainMb) {
                se.enabled = true;
                se.lastGainMb = gainMb;
                XposedBridge.log(TAG + "LE sid=" + sessionId + " ON +" + (gainMb / 100f) + " dB");
            }
        } catch (Throwable t) {
            if (se.le != null) {
                try { se.le.release(); } catch (Throwable ignored) {}
                se.le = null;
            }
            if (se.lastGainMb != -2) {
                se.lastGainMb = -2;
                XposedBridge.log(TAG + "sid=" + sessionId + " attach failed: " + t.getMessage());
            }
        }
    }

    @android.annotation.SuppressLint({"BlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi"})
    private static int extractSessionId(AudioPlaybackConfiguration cfg) {
        if (cfg == null) return 0;
        if (!reflectionResolved) {
            reflectionResolved = true;
            try {
                getSessionIdMethod = AudioPlaybackConfiguration.class.getDeclaredMethod("getSessionId");
                getSessionIdMethod.setAccessible(true);
            } catch (Throwable ignored) {}
            if (getSessionIdMethod == null) {
                try {
                    sessionIdField = AudioPlaybackConfiguration.class.getDeclaredField("mSessionId");
                    sessionIdField.setAccessible(true);
                } catch (Throwable ignored) {}
            }
        }
        try {
            if (getSessionIdMethod != null) {
                Object r = getSessionIdMethod.invoke(cfg);
                if (r instanceof Integer) return (Integer) r;
            }
            if (sessionIdField != null) {
                return sessionIdField.getInt(cfg);
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static void disableAll() {
        synchronized (LOCK) {
            for (SessionEffects se : sessionMap.values()) {
                try {
                    if (se.dp != null && se.dp.getEnabled()) {
                        se.dp.setInputGainAllChannelsTo(0f);
                        se.dp.setEnabled(false);
                    }
                } catch (Throwable ignored) {}
                try {
                    if (se.le != null && se.le.getEnabled()) {
                        se.le.setTargetGain(0);
                        se.le.setEnabled(false);
                    }
                } catch (Throwable ignored) {}
                se.enabled = false;
                se.lastGainMb = 0;
            }
        }
    }

    private static void releaseAll() {
        synchronized (LOCK) {
            for (SessionEffects se : sessionMap.values()) {
                releaseEffects(se);
            }
            sessionMap.clear();
        }
    }

    private static void releaseEffects(SessionEffects se) {
        if (se == null) return;
        if (se.dp != null) {
            try { se.dp.setEnabled(false); } catch (Throwable ignored) {}
            try { se.dp.release(); } catch (Throwable ignored) {}
            se.dp = null;
        }
        if (se.le != null) {
            try { se.le.setEnabled(false); } catch (Throwable ignored) {}
            try { se.le.release(); } catch (Throwable ignored) {}
            se.le = null;
        }
        se.enabled = false;
        se.lastGainMb = -1;
    }
}
