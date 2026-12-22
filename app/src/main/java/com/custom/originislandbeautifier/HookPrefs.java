package com.custom.originislandbeautifier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import java.lang.ref.WeakReference;

public final class HookPrefs {
    public static volatile boolean flipEnabled = false;
    public static volatile int flipStyle = 0;
    public static volatile int flipDuration = 420;

    public static volatile boolean pixelWaveCollapsed = false;
    public static volatile boolean pixelWaveExpanded = false;
    public static volatile int waveAmp = 100;
    public static volatile boolean waveBeatSync = false;

    public static volatile boolean lyricsSubtitle = false;
    public static volatile boolean lyricsKaraoke = false;
    public static volatile int karaokeStyle = 0;
    public static volatile int lyricsOffsetMs = 0;
    public static volatile int lyricsBtOffsetMs = -150;
    public static volatile boolean textEdgeFade = false;
    public static volatile int textTransition = 0;

    public static volatile boolean coverRing = false;
    public static volatile int ringStyle = 0;

    public static volatile boolean glowEnabled = false;
    public static volatile boolean beatRunner = false;
    public static volatile boolean cometRhythmMode = false;
    public static volatile int cometSpeed = 100;
    public static volatile int cometLength = 100;
    public static volatile boolean dualComet = false;
    public static volatile int bassSensitivity = 100;
    public static volatile int glowIntensity = 70;
    public static volatile boolean beatGlowPulse = false;
    public static volatile boolean beatCoverBounce = false;
    public static volatile boolean beatSparks = false;
    public static volatile boolean spotGlow = false;
    public static volatile boolean glassRim = false;
    public static volatile boolean expandedTint = false;
    public static volatile int pillAlpha = 100;

    public static volatile int coverMotion = 0;
    public static volatile boolean swipeSkip = false;
    public static volatile boolean infiniteMarquee = false;
    public static volatile boolean noIconDim = false;
    public static volatile boolean torchIndicator = false;
    public static volatile boolean otpCopy = false;

    public static volatile boolean doubleTapPlay = false;
    public static volatile boolean longPressApp = false;
    public static volatile boolean breathingCapsule = false;
    public static volatile int breathingPower = 100;
    public static volatile boolean cyberScanline = false;
    public static volatile boolean equalizerGlow = false;
    public static volatile boolean rainbowBorder = false;
    public static volatile int rainbowSpeed = 100;
    public static volatile boolean chargingGlow = false;
    public static volatile boolean twsPopup = false;
    public static volatile boolean privacyDotGlow = false;
    public static volatile boolean hapticIsland = false;
    public static volatile boolean compactShadow = false;
    public static volatile boolean autoHideIdle = false;
    public static volatile boolean clipboardIsland = false;
    public static volatile boolean downloadIsland = false;
    public static volatile boolean chargeWattIsland = false;
    public static volatile boolean mixMeshGradient = false;
    public static volatile boolean liquidGlass = false;
    public static volatile int lgBlur = 14;
    public static volatile int lgRefraction = 115;
    public static volatile int lgEdgeWidth = 110;
    public static volatile int lgDispersion = 55;
    public static volatile int lgRim = 115;
    public static volatile int lgTintAlpha = 26;
    public static volatile int lgSaturation = 118;
    public static volatile boolean lgDarkTone = true;
    public static volatile boolean lgPhysics = false;
    public static volatile boolean lgAuraGlow = true;
    public static volatile boolean lgCaustics = false;
    public static volatile boolean lgGrain = false;
    public static volatile boolean lgGyroSpec = false;
    public static volatile boolean lgRefractLive = false;
    public static volatile boolean volumeBoostEnabled = false;
    public static volatile int volumeBoostLevel = 35;
    public static volatile boolean volumeBoostOnlyMax = false;
    public static volatile boolean clockSeconds = false;
    public static volatile boolean shadeBlurEnabled = false;
    public static volatile int shadeBlurRadiusPct = 150;
    public static volatile boolean powerHideSos = false;
    public static volatile boolean powerSystemUiSlider = false;
    public static volatile boolean launcherDockGlass = false;
    public static volatile boolean launcherWidgetGlass = false;
    public static volatile int launcherGlassStyle = 0;
    public static volatile boolean musicUnlockAll = false;
    public static volatile boolean yandexLikeSync = false;
    public static volatile boolean superxTimers = false;
    public static volatile boolean superxCalls = false;
    public static volatile boolean superxTaxi = false;

    private static volatile boolean receiverRegistered = false;
    private static volatile long lastFetchMs = 0L;
    private static volatile boolean fetchInFlight = false;
    private static volatile java.util.concurrent.ExecutorService prefsExec = null;
    private static volatile WeakReference<View> containerRef = null;

    public static void setContainer(View v) {
        if (v != null) containerRef = new WeakReference<>(v);
    }

    public static View getContainer() {
        return containerRef != null ? containerRef.get() : null;
    }

    public static void ensureInit(Context ctx) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (!receiverRegistered) {
            synchronized (HookPrefs.class) {
                if (!receiverRegistered) {
                    receiverRegistered = true;
                    try {
                        IntentFilter filter = new IntentFilter(PrefsConfig.ACTION_PREFS_UPDATED);
                        BroadcastReceiver br = new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context context, Intent intent) {
                                refreshNow(context);
                                View c = containerRef != null ? containerRef.get() : null;
                                if (c != null) c.postInvalidate();
                            }
                        };
                        if (Build.VERSION.SDK_INT >= 33) {
                            appCtx.registerReceiver(br, filter, Context.RECEIVER_EXPORTED);
                        } else {
                            appCtx.registerReceiver(br, filter);
                        }
                    } catch (Throwable ignored) {}
                    refreshNow(appCtx);
                }
            }
        } else {
            long now = System.currentTimeMillis();
            if (now - lastFetchMs > 30000L && !fetchInFlight) {
                fetchInFlight = true;
                lastFetchMs = now;
                if (prefsExec == null) {
                    synchronized (HookPrefs.class) {
                        if (prefsExec == null) prefsExec = java.util.concurrent.Executors.newSingleThreadExecutor();
                    }
                }
                prefsExec.execute(new Runnable() {
                    @Override public void run() {
                        try { refreshNow(appCtx); } finally { fetchInFlight = false; }
                    }
                });
            }
        }
    }

    public static void refreshNow(Context ctx) {
        if (ctx == null) return;
        lastFetchMs = System.currentTimeMillis();
        try {
            Uri uri = Uri.parse("content://" + PrefsConfig.AUTHORITY);
            Bundle b = ctx.getContentResolver().call(uri, "get", null, null);
            if (b != null) {
                flipEnabled = b.getBoolean(PrefsConfig.KEY_FLIP_ENABLED, false);
                flipStyle = b.getInt(PrefsConfig.KEY_FLIP_STYLE, 0);
                flipDuration = b.getInt(PrefsConfig.KEY_FLIP_DURATION, 420);

                pixelWaveCollapsed = b.getBoolean(PrefsConfig.KEY_PIXEL_WAVE_COLLAPSED, false);
                pixelWaveExpanded = b.getBoolean(PrefsConfig.KEY_PIXEL_WAVE_EXPANDED, false);
                waveAmp = b.getInt(PrefsConfig.KEY_WAVE_AMP, 100);
                waveBeatSync = b.getBoolean(PrefsConfig.KEY_WAVE_BEAT_SYNC, false);

                lyricsSubtitle = b.getBoolean(PrefsConfig.KEY_LYRICS_SUBTITLE, false);
                lyricsKaraoke = b.getBoolean(PrefsConfig.KEY_LYRICS_KARAOKE, false);
                karaokeStyle = b.getInt(PrefsConfig.KEY_KARAOKE_STYLE, 0);
        lyricsOffsetMs = b.getInt(PrefsConfig.KEY_LYRICS_OFFSET, 0);
        lyricsBtOffsetMs = b.getInt(PrefsConfig.KEY_LYRICS_BT_OFFSET, -150);
                textEdgeFade = b.getBoolean(PrefsConfig.KEY_TEXT_EDGE_FADE, false);
                textTransition = b.getInt(PrefsConfig.KEY_TEXT_TRANSITION, 0);

                coverRing = b.getBoolean(PrefsConfig.KEY_COVER_RING, false);
                ringStyle = b.getInt(PrefsConfig.KEY_RING_STYLE, 0);

                glowEnabled = b.getBoolean(PrefsConfig.KEY_GLOW_ENABLED, false);
                beatRunner = b.getBoolean(PrefsConfig.KEY_BEAT_RUNNER, false);
                cometRhythmMode = b.getBoolean(PrefsConfig.KEY_COMET_RHYTHM_MODE, false);
                cometSpeed = b.getInt(PrefsConfig.KEY_COMET_SPEED, 100);
                cometLength = b.getInt(PrefsConfig.KEY_COMET_LENGTH, 100);
                dualComet = b.getBoolean(PrefsConfig.KEY_DUAL_COMET, false);
                bassSensitivity = b.getInt(PrefsConfig.KEY_BASS_SENSITIVITY, 100);
                glowIntensity = b.getInt(PrefsConfig.KEY_GLOW_INTENSITY, 70);
                beatGlowPulse = b.getBoolean(PrefsConfig.KEY_BEAT_GLOW_PULSE, false);
                beatCoverBounce = b.getBoolean(PrefsConfig.KEY_BEAT_COVER_BOUNCE, false);
                beatSparks = b.getBoolean(PrefsConfig.KEY_BEAT_SPARKS, false);
                spotGlow = b.getBoolean(PrefsConfig.KEY_SPOT_GLOW, false);
                glassRim = b.getBoolean(PrefsConfig.KEY_GLASS_RIM, false);
                expandedTint = b.getBoolean(PrefsConfig.KEY_EXPANDED_TINT, false);
                pillAlpha = b.getInt(PrefsConfig.KEY_PILL_ALPHA, 100);

                coverMotion = b.getInt(PrefsConfig.KEY_COVER_MOTION, 0);
                swipeSkip = b.getBoolean(PrefsConfig.KEY_SWIPE_SKIP, false);
                infiniteMarquee = b.getBoolean(PrefsConfig.KEY_INFINITE_MARQUEE, false);
                noIconDim = b.getBoolean(PrefsConfig.KEY_NO_ICON_DIM, false);
                torchIndicator = b.getBoolean(PrefsConfig.KEY_TORCH_INDICATOR, false);
                otpCopy = b.getBoolean(PrefsConfig.KEY_OTP_COPY, false);

                doubleTapPlay = b.getBoolean(PrefsConfig.KEY_DOUBLE_TAP_PLAY, false);
                longPressApp = b.getBoolean(PrefsConfig.KEY_LONG_PRESS_APP, false);
                breathingCapsule = b.getBoolean(PrefsConfig.KEY_BREATHING_CAPSULE, false);
                breathingPower = b.getInt(PrefsConfig.KEY_BREATHING_POWER, 100);
                cyberScanline = b.getBoolean(PrefsConfig.KEY_CYBER_SCANLINE, false);
                equalizerGlow = b.getBoolean(PrefsConfig.KEY_EQUALIZER_GLOW, false);
                rainbowBorder = b.getBoolean(PrefsConfig.KEY_RAINBOW_BORDER, false);
                rainbowSpeed = b.getInt(PrefsConfig.KEY_RAINBOW_SPEED, 100);
                chargingGlow = b.getBoolean(PrefsConfig.KEY_CHARGING_GLOW, false);
                twsPopup = b.getBoolean(PrefsConfig.KEY_TWS_POPUP, false);
                privacyDotGlow = b.getBoolean(PrefsConfig.KEY_PRIVACY_DOT_GLOW, false);
                hapticIsland = b.getBoolean(PrefsConfig.KEY_HAPTIC_ISLAND, false);
                compactShadow = b.getBoolean(PrefsConfig.KEY_COMPACT_SHADOW, false);
                autoHideIdle = b.getBoolean(PrefsConfig.KEY_AUTO_HIDE_IDLE, false);
                clipboardIsland = b.getBoolean(PrefsConfig.KEY_CLIPBOARD_ISLAND, false);
                downloadIsland = b.getBoolean(PrefsConfig.KEY_DOWNLOAD_ISLAND, false);
                chargeWattIsland = b.getBoolean(PrefsConfig.KEY_CHARGE_WATT_ISLAND, false);
                mixMeshGradient = b.getBoolean(PrefsConfig.KEY_MIX_MESH_GRADIENT, false);
                liquidGlass = b.getBoolean(PrefsConfig.KEY_LIQUID_GLASS, false);
                lgBlur = b.getInt(PrefsConfig.KEY_LG_BLUR, 14);
                lgRefraction = b.getInt(PrefsConfig.KEY_LG_REFRACTION, 115);
                lgEdgeWidth = b.getInt(PrefsConfig.KEY_LG_EDGE_WIDTH, 110);
                lgDispersion = b.getInt(PrefsConfig.KEY_LG_DISPERSION, 55);
                lgRim = b.getInt(PrefsConfig.KEY_LG_RIM, 115);
                lgTintAlpha = b.getInt(PrefsConfig.KEY_LG_TINT_ALPHA, 26);
                lgSaturation = b.getInt(PrefsConfig.KEY_LG_SATURATION, 118);
                lgDarkTone = b.getBoolean(PrefsConfig.KEY_LG_DARK_TONE, true);
                lgPhysics = b.getBoolean(PrefsConfig.KEY_LG_PHYSICS, false);
                lgAuraGlow = b.getBoolean(PrefsConfig.KEY_LG_AURA_GLOW, true);
                lgCaustics = b.getBoolean(PrefsConfig.KEY_LG_CAUSTICS, false);
                lgGrain = b.getBoolean(PrefsConfig.KEY_LG_GRAIN, false);
                lgGyroSpec = b.getBoolean(PrefsConfig.KEY_LG_GYRO_SPEC, false);
                lgRefractLive = b.getBoolean(PrefsConfig.KEY_LG_REFRACT_LIVE, false);
                volumeBoostEnabled = b.getBoolean(PrefsConfig.KEY_VOLUME_BOOST_ENABLED, false);
                volumeBoostLevel = b.getInt(PrefsConfig.KEY_VOLUME_BOOST_LEVEL, 35);
                volumeBoostOnlyMax = b.getBoolean(PrefsConfig.KEY_VOLUME_BOOST_ONLY_MAX, false);
                clockSeconds = b.getBoolean(PrefsConfig.KEY_CLOCK_SECONDS, false);
                shadeBlurEnabled = b.getBoolean(PrefsConfig.KEY_SHADE_BLUR_ENABLED, false);
                shadeBlurRadiusPct = b.getInt(PrefsConfig.KEY_SHADE_BLUR_RADIUS, 150);
                powerHideSos = b.getBoolean(PrefsConfig.KEY_POWER_HIDE_SOS, false);
                powerSystemUiSlider = b.getBoolean(PrefsConfig.KEY_POWER_SYSTEMUI_SLIDER, false);
                launcherDockGlass = b.getBoolean(PrefsConfig.KEY_LAUNCHER_DOCK_GLASS, false);
                launcherWidgetGlass = b.getBoolean(PrefsConfig.KEY_LAUNCHER_WIDGET_GLASS, false);
                launcherGlassStyle = b.getInt(PrefsConfig.KEY_LAUNCHER_GLASS_STYLE, 0);
                musicUnlockAll = b.getBoolean(PrefsConfig.KEY_MUSIC_UNLOCK_ALL, false);
                yandexLikeSync = b.getBoolean(PrefsConfig.KEY_YANDEX_LIKE_SYNC, false);
                superxTimers = b.getBoolean(PrefsConfig.KEY_SUPERX_TIMERS, false);
                superxCalls = b.getBoolean(PrefsConfig.KEY_SUPERX_CALLS, false);
                superxTaxi = b.getBoolean(PrefsConfig.KEY_SUPERX_TAXI, false);
                VolumeBoostEngine.onPrefsUpdated(ctx);
            }
        } catch (Throwable ignored) {}
    }
}
