package com.custom.originislandbeautifier;

import android.content.SharedPreferences;
import android.os.Bundle;

public final class PrefsConfig {
    public static final String PREFS_NAME = "origin_island_prefs";
    public static final String AUTHORITY = "com.custom.originislandbeautifier.prefs";
    public static final String ACTION_PREFS_UPDATED = "com.custom.originislandbeautifier.PREFS_UPDATED";

    public static final String KEY_FLIP_ENABLED = "flip_enabled";
    public static final String KEY_FLIP_STYLE = "flip_style";
    public static final String KEY_FLIP_DURATION = "flip_duration";

    public static final String KEY_PIXEL_WAVE_COLLAPSED = "pixel_wave_collapsed";
    public static final String KEY_PIXEL_WAVE_EXPANDED = "pixel_wave_expanded";
    public static final String KEY_WAVE_AMP = "wave_amp"; // 50..200 (%)
    public static final String KEY_WAVE_BEAT_SYNC = "wave_beat_sync";

    public static final String KEY_LYRICS_SUBTITLE = "lyrics_subtitle";
    public static final String KEY_LYRICS_KARAOKE = "lyrics_karaoke";
    public static final String KEY_KARAOKE_STYLE = "karaoke_style";
    public static final String KEY_LYRICS_OFFSET = "lyrics_offset_ms";
    public static final String KEY_LYRICS_BT_OFFSET = "lyrics_bt_offset_ms";
    public static final String KEY_TEXT_EDGE_FADE = "text_edge_fade";
    public static final String KEY_TEXT_TRANSITION = "text_transition"; // 0..8

    public static final String KEY_COVER_RING = "cover_ring";
    public static final String KEY_RING_STYLE = "ring_style";

    public static final String KEY_GLOW_ENABLED = "glow_enabled";
    public static final String KEY_BEAT_RUNNER = "beat_runner";
    public static final String KEY_COMET_RHYTHM_MODE = "comet_rhythm_mode";
    public static final String KEY_COMET_SPEED = "comet_speed"; // 50..200 (%)
    public static final String KEY_COMET_LENGTH = "comet_length"; // 50..200 (%)
    public static final String KEY_DUAL_COMET = "dual_comet";
    public static final String KEY_BASS_SENSITIVITY = "bass_sensitivity"; // 40..200 (%)
    public static final String KEY_GLOW_INTENSITY = "glow_intensity";
    public static final String KEY_BEAT_GLOW_PULSE = "beat_glow_pulse";
    public static final String KEY_BEAT_COVER_BOUNCE = "beat_cover_bounce";
    public static final String KEY_BEAT_SPARKS = "beat_sparks";
    public static final String KEY_SPOT_GLOW = "spot_glow";
    public static final String KEY_GLASS_RIM = "glass_rim";
    public static final String KEY_EXPANDED_TINT = "expanded_tint";
    public static final String KEY_PILL_ALPHA = "pill_alpha";

    public static final String KEY_COVER_MOTION = "cover_motion";
    public static final String KEY_SWIPE_SKIP = "swipe_skip";
    public static final String KEY_INFINITE_MARQUEE = "infinite_marquee";
    public static final String KEY_NO_ICON_DIM = "no_icon_dim";
    public static final String KEY_TORCH_INDICATOR = "torch_indicator";
    public static final String KEY_OTP_COPY = "otp_copy";

    public static final String KEY_DOUBLE_TAP_PLAY = "double_tap_play";
    public static final String KEY_LONG_PRESS_APP = "long_press_app";
    public static final String KEY_BREATHING_CAPSULE = "breathing_capsule";
    public static final String KEY_BREATHING_POWER = "breathing_power"; // 50..200 (%)
    public static final String KEY_CYBER_SCANLINE = "cyber_scanline";
    public static final String KEY_EQUALIZER_GLOW = "equalizer_glow";
    public static final String KEY_RAINBOW_BORDER = "rainbow_border";
    public static final String KEY_RAINBOW_SPEED = "rainbow_speed"; // 50..200 (%)
    public static final String KEY_CHARGING_GLOW = "charging_glow";
    public static final String KEY_TWS_POPUP = "tws_popup";
    public static final String KEY_PRIVACY_DOT_GLOW = "privacy_dot_glow";
    public static final String KEY_HAPTIC_ISLAND = "haptic_island";
    public static final String KEY_COMPACT_SHADOW = "compact_shadow";
    public static final String KEY_AUTO_HIDE_IDLE = "auto_hide_idle";
    public static final String KEY_CLIPBOARD_ISLAND = "clipboard_island";
    public static final String KEY_DOWNLOAD_ISLAND = "download_island";
    public static final String KEY_CHARGE_WATT_ISLAND = "charge_watt_island";
    public static final String KEY_MIX_MESH_GRADIENT = "mix_mesh_gradient";
    public static final String KEY_LIQUID_GLASS = "liquid_glass";
    public static final String KEY_LG_BLUR = "lg_blur"; // 0..30 (dp)
    public static final String KEY_LG_REFRACTION = "lg_refraction"; // 0..200 (%)
    public static final String KEY_LG_EDGE_WIDTH = "lg_edge_width"; // 40..200 (%)
    public static final String KEY_LG_DISPERSION = "lg_dispersion"; // 0..250 (%)
    public static final String KEY_LG_RIM = "lg_rim"; // 0..200 (%)
    public static final String KEY_LG_TINT_ALPHA = "lg_tint_alpha"; // 0..60 (%)
    public static final String KEY_LG_SATURATION = "lg_saturation"; // 80..180 (%)
    public static final String KEY_LG_DARK_TONE = "lg_dark_tone";
    public static final String KEY_LG_PRESET = "lg_preset";
    public static final String KEY_LG_PHYSICS = "lg_physics";
    public static final String KEY_LG_AURA_GLOW = "lg_aura_glow";
    public static final String KEY_LG_CAUSTICS = "lg_caustics";
    public static final String KEY_LG_GRAIN = "lg_grain";
    public static final String KEY_LG_GYRO_SPEC = "lg_gyro_spec";
    public static final String KEY_LG_REFRACT_LIVE = "lg_refract_live";
    public static final String KEY_VOLUME_BOOST_ENABLED = "volume_boost_enabled";
    public static final String KEY_VOLUME_BOOST_LEVEL = "volume_boost_level";
    public static final String KEY_VOLUME_BOOST_ONLY_MAX = "volume_boost_only_max";
    public static final String KEY_CLOCK_SECONDS = "clock_seconds";
    public static final String KEY_SHADE_BLUR_ENABLED = "shade_blur_enabled";
    public static final String KEY_SHADE_BLUR_RADIUS = "shade_blur_radius";
    public static final String KEY_POWER_HIDE_SOS = "power_hide_sos";
    public static final String KEY_POWER_SYSTEMUI_SLIDER = "power_systemui_slider";
    public static final String KEY_LAUNCHER_DOCK_GLASS = "launcher_dock_glass";
    public static final String KEY_LAUNCHER_WIDGET_GLASS = "launcher_widget_glass";
    public static final String KEY_LAUNCHER_GLASS_STYLE = "launcher_glass_style";
    public static final String KEY_MUSIC_UNLOCK_ALL = "music_unlock_all";
    public static final String KEY_YANDEX_LIKE_SYNC = "yandex_like_sync";
    public static final String KEY_SUPERX_TIMERS = "superx_timers";
    public static final String KEY_SUPERX_CALLS = "superx_calls";
    public static final String KEY_SUPERX_TAXI = "superx_taxi";

    public static Bundle toBundle(SharedPreferences sp) {
        Bundle b = new Bundle();
        b.putBoolean(KEY_FLIP_ENABLED, sp.getBoolean(KEY_FLIP_ENABLED, false));
        b.putInt(KEY_FLIP_STYLE, sp.getInt(KEY_FLIP_STYLE, 0));
        b.putInt(KEY_FLIP_DURATION, sp.getInt(KEY_FLIP_DURATION, 420));

        b.putBoolean(KEY_PIXEL_WAVE_COLLAPSED, sp.getBoolean(KEY_PIXEL_WAVE_COLLAPSED, false));
        b.putBoolean(KEY_PIXEL_WAVE_EXPANDED, sp.getBoolean(KEY_PIXEL_WAVE_EXPANDED, false));
        b.putInt(KEY_WAVE_AMP, sp.getInt(KEY_WAVE_AMP, 100));
        b.putBoolean(KEY_WAVE_BEAT_SYNC, sp.getBoolean(KEY_WAVE_BEAT_SYNC, false));

        b.putBoolean(KEY_LYRICS_SUBTITLE, sp.getBoolean(KEY_LYRICS_SUBTITLE, false));
        b.putBoolean(KEY_LYRICS_KARAOKE, sp.getBoolean(KEY_LYRICS_KARAOKE, false));
        b.putInt(KEY_KARAOKE_STYLE, sp.getInt(KEY_KARAOKE_STYLE, 0));
        b.putInt(KEY_LYRICS_OFFSET, sp.getInt(KEY_LYRICS_OFFSET, 0));
        b.putInt(KEY_LYRICS_BT_OFFSET, sp.getInt(KEY_LYRICS_BT_OFFSET, -150));
        b.putBoolean(KEY_TEXT_EDGE_FADE, sp.getBoolean(KEY_TEXT_EDGE_FADE, false));
        b.putInt(KEY_TEXT_TRANSITION, sp.getInt(KEY_TEXT_TRANSITION, 0));

        b.putBoolean(KEY_COVER_RING, sp.getBoolean(KEY_COVER_RING, false));
        b.putInt(KEY_RING_STYLE, sp.getInt(KEY_RING_STYLE, 0));

        b.putBoolean(KEY_GLOW_ENABLED, sp.getBoolean(KEY_GLOW_ENABLED, false));
        b.putBoolean(KEY_BEAT_RUNNER, sp.getBoolean(KEY_BEAT_RUNNER, false));
        b.putBoolean(KEY_COMET_RHYTHM_MODE, sp.getBoolean(KEY_COMET_RHYTHM_MODE, false));
        b.putInt(KEY_COMET_SPEED, sp.getInt(KEY_COMET_SPEED, 100));
        b.putInt(KEY_COMET_LENGTH, sp.getInt(KEY_COMET_LENGTH, 100));
        b.putBoolean(KEY_DUAL_COMET, sp.getBoolean(KEY_DUAL_COMET, false));
        b.putInt(KEY_BASS_SENSITIVITY, sp.getInt(KEY_BASS_SENSITIVITY, 100));
        b.putInt(KEY_GLOW_INTENSITY, sp.getInt(KEY_GLOW_INTENSITY, 70));
        b.putBoolean(KEY_BEAT_GLOW_PULSE, sp.getBoolean(KEY_BEAT_GLOW_PULSE, false));
        b.putBoolean(KEY_BEAT_COVER_BOUNCE, sp.getBoolean(KEY_BEAT_COVER_BOUNCE, false));
        b.putBoolean(KEY_BEAT_SPARKS, sp.getBoolean(KEY_BEAT_SPARKS, false));
        b.putBoolean(KEY_SPOT_GLOW, sp.getBoolean(KEY_SPOT_GLOW, false));
        b.putBoolean(KEY_GLASS_RIM, sp.getBoolean(KEY_GLASS_RIM, false));
        b.putBoolean(KEY_EXPANDED_TINT, sp.getBoolean(KEY_EXPANDED_TINT, false));
        b.putInt(KEY_PILL_ALPHA, sp.getInt(KEY_PILL_ALPHA, 100));

        b.putInt(KEY_COVER_MOTION, sp.getInt(KEY_COVER_MOTION, 0));
        b.putBoolean(KEY_SWIPE_SKIP, sp.getBoolean(KEY_SWIPE_SKIP, false));
        b.putBoolean(KEY_INFINITE_MARQUEE, sp.getBoolean(KEY_INFINITE_MARQUEE, false));
        b.putBoolean(KEY_NO_ICON_DIM, sp.getBoolean(KEY_NO_ICON_DIM, false));
        b.putBoolean(KEY_TORCH_INDICATOR, sp.getBoolean(KEY_TORCH_INDICATOR, false));
        b.putBoolean(KEY_OTP_COPY, sp.getBoolean(KEY_OTP_COPY, false));

        b.putBoolean(KEY_DOUBLE_TAP_PLAY, sp.getBoolean(KEY_DOUBLE_TAP_PLAY, false));
        b.putBoolean(KEY_LONG_PRESS_APP, sp.getBoolean(KEY_LONG_PRESS_APP, false));
        b.putBoolean(KEY_BREATHING_CAPSULE, sp.getBoolean(KEY_BREATHING_CAPSULE, false));
        b.putInt(KEY_BREATHING_POWER, sp.getInt(KEY_BREATHING_POWER, 100));
        b.putBoolean(KEY_CYBER_SCANLINE, sp.getBoolean(KEY_CYBER_SCANLINE, false));
        b.putBoolean(KEY_EQUALIZER_GLOW, sp.getBoolean(KEY_EQUALIZER_GLOW, false));
        b.putBoolean(KEY_RAINBOW_BORDER, sp.getBoolean(KEY_RAINBOW_BORDER, false));
        b.putInt(KEY_RAINBOW_SPEED, sp.getInt(KEY_RAINBOW_SPEED, 100));
        b.putBoolean(KEY_CHARGING_GLOW, sp.getBoolean(KEY_CHARGING_GLOW, false));
        b.putBoolean(KEY_TWS_POPUP, sp.getBoolean(KEY_TWS_POPUP, false));
        b.putBoolean(KEY_PRIVACY_DOT_GLOW, sp.getBoolean(KEY_PRIVACY_DOT_GLOW, false));
        b.putBoolean(KEY_HAPTIC_ISLAND, sp.getBoolean(KEY_HAPTIC_ISLAND, false));
        b.putBoolean(KEY_COMPACT_SHADOW, sp.getBoolean(KEY_COMPACT_SHADOW, false));
        b.putBoolean(KEY_AUTO_HIDE_IDLE, sp.getBoolean(KEY_AUTO_HIDE_IDLE, false));
        b.putBoolean(KEY_CLIPBOARD_ISLAND, sp.getBoolean(KEY_CLIPBOARD_ISLAND, false));
        b.putBoolean(KEY_DOWNLOAD_ISLAND, sp.getBoolean(KEY_DOWNLOAD_ISLAND, false));
        b.putBoolean(KEY_CHARGE_WATT_ISLAND, sp.getBoolean(KEY_CHARGE_WATT_ISLAND, false));
        b.putBoolean(KEY_MIX_MESH_GRADIENT, sp.getBoolean(KEY_MIX_MESH_GRADIENT, false));
        b.putBoolean(KEY_LIQUID_GLASS, sp.getBoolean(KEY_LIQUID_GLASS, false));
        b.putInt(KEY_LG_BLUR, sp.getInt(KEY_LG_BLUR, 14));
        b.putInt(KEY_LG_REFRACTION, sp.getInt(KEY_LG_REFRACTION, 115));
        b.putInt(KEY_LG_EDGE_WIDTH, sp.getInt(KEY_LG_EDGE_WIDTH, 110));
        b.putInt(KEY_LG_DISPERSION, sp.getInt(KEY_LG_DISPERSION, 55));
        b.putInt(KEY_LG_RIM, sp.getInt(KEY_LG_RIM, 115));
        b.putInt(KEY_LG_TINT_ALPHA, sp.getInt(KEY_LG_TINT_ALPHA, 26));
        b.putInt(KEY_LG_SATURATION, sp.getInt(KEY_LG_SATURATION, 118));
        b.putBoolean(KEY_LG_DARK_TONE, sp.getBoolean(KEY_LG_DARK_TONE, true));
        b.putInt(KEY_LG_PRESET, sp.getInt(KEY_LG_PRESET, 0));
        b.putBoolean(KEY_LG_PHYSICS, sp.getBoolean(KEY_LG_PHYSICS, false));
        b.putBoolean(KEY_LG_AURA_GLOW, sp.getBoolean(KEY_LG_AURA_GLOW, true));
        b.putBoolean(KEY_LG_CAUSTICS, sp.getBoolean(KEY_LG_CAUSTICS, false));
        b.putBoolean(KEY_LG_GRAIN, sp.getBoolean(KEY_LG_GRAIN, false));
        b.putBoolean(KEY_LG_GYRO_SPEC, sp.getBoolean(KEY_LG_GYRO_SPEC, false));
        b.putBoolean(KEY_LG_REFRACT_LIVE, sp.getBoolean(KEY_LG_REFRACT_LIVE, false));
        b.putBoolean(KEY_VOLUME_BOOST_ENABLED, sp.getBoolean(KEY_VOLUME_BOOST_ENABLED, false));
        b.putInt(KEY_VOLUME_BOOST_LEVEL, sp.getInt(KEY_VOLUME_BOOST_LEVEL, 35));
        b.putBoolean(KEY_VOLUME_BOOST_ONLY_MAX, sp.getBoolean(KEY_VOLUME_BOOST_ONLY_MAX, false));
        b.putBoolean(KEY_CLOCK_SECONDS, sp.getBoolean(KEY_CLOCK_SECONDS, false));
        b.putBoolean(KEY_SHADE_BLUR_ENABLED, sp.getBoolean(KEY_SHADE_BLUR_ENABLED, false));
        b.putInt(KEY_SHADE_BLUR_RADIUS, sp.getInt(KEY_SHADE_BLUR_RADIUS, 150));
        b.putBoolean(KEY_POWER_HIDE_SOS, sp.getBoolean(KEY_POWER_HIDE_SOS, false));
        b.putBoolean(KEY_POWER_SYSTEMUI_SLIDER, sp.getBoolean(KEY_POWER_SYSTEMUI_SLIDER, false));
        b.putBoolean(KEY_LAUNCHER_DOCK_GLASS, sp.getBoolean(KEY_LAUNCHER_DOCK_GLASS, false));
        b.putBoolean(KEY_LAUNCHER_WIDGET_GLASS, sp.getBoolean(KEY_LAUNCHER_WIDGET_GLASS, false));
        b.putInt(KEY_LAUNCHER_GLASS_STYLE, sp.getInt(KEY_LAUNCHER_GLASS_STYLE, 0));
        b.putBoolean(KEY_MUSIC_UNLOCK_ALL, sp.getBoolean(KEY_MUSIC_UNLOCK_ALL, false));
        b.putBoolean(KEY_YANDEX_LIKE_SYNC, sp.getBoolean(KEY_YANDEX_LIKE_SYNC, false));
        b.putBoolean(KEY_SUPERX_TIMERS, sp.getBoolean(KEY_SUPERX_TIMERS, false));
        b.putBoolean(KEY_SUPERX_CALLS, sp.getBoolean(KEY_SUPERX_CALLS, false));
        b.putBoolean(KEY_SUPERX_TAXI, sp.getBoolean(KEY_SUPERX_TAXI, false));
        return b;
    }
}
