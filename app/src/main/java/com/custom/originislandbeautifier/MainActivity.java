package com.custom.originislandbeautifier;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private SharedPreferences sp;
    private float dp;

    private int cBg;
    private int cSurface;
    private int cSurfaceHigh;
    private int cAccent;
    private int cOnAccent;
    private int cAccentSoft;
    private int cTextPrimary;
    private int cTextSecondary;
    private int cOutline;

    private TextView activeCountBadge;
    private int currentTab = 0;
    private TextView[] tabViews;
    private LinearLayout[] tabPages;
    private ScrollView mainScroll;

    private static final String[] ALL_BOOL_KEYS = new String[]{
            PrefsConfig.KEY_LIQUID_GLASS, PrefsConfig.KEY_LG_AURA_GLOW, PrefsConfig.KEY_LG_CAUSTICS, PrefsConfig.KEY_LG_GRAIN, PrefsConfig.KEY_LG_GYRO_SPEC, PrefsConfig.KEY_LG_REFRACT_LIVE, PrefsConfig.KEY_LG_PHYSICS, PrefsConfig.KEY_GLOW_ENABLED, PrefsConfig.KEY_GLASS_RIM, PrefsConfig.KEY_COMPACT_SHADOW,
            PrefsConfig.KEY_SPOT_GLOW, PrefsConfig.KEY_BEAT_RUNNER, PrefsConfig.KEY_DUAL_COMET,
            PrefsConfig.KEY_COMET_RHYTHM_MODE, PrefsConfig.KEY_RAINBOW_BORDER, PrefsConfig.KEY_CYBER_SCANLINE,
            PrefsConfig.KEY_CHARGING_GLOW, PrefsConfig.KEY_EXPANDED_TINT, PrefsConfig.KEY_PIXEL_WAVE_EXPANDED,
            PrefsConfig.KEY_PIXEL_WAVE_COLLAPSED, PrefsConfig.KEY_WAVE_BEAT_SYNC, PrefsConfig.KEY_BEAT_GLOW_PULSE,
            PrefsConfig.KEY_BEAT_COVER_BOUNCE, PrefsConfig.KEY_BREATHING_CAPSULE, PrefsConfig.KEY_BEAT_SPARKS,
            PrefsConfig.KEY_EQUALIZER_GLOW, PrefsConfig.KEY_LYRICS_SUBTITLE, PrefsConfig.KEY_TEXT_EDGE_FADE,
            PrefsConfig.KEY_INFINITE_MARQUEE, PrefsConfig.KEY_FLIP_ENABLED, PrefsConfig.KEY_COVER_RING,
            PrefsConfig.KEY_NO_ICON_DIM, PrefsConfig.KEY_TORCH_INDICATOR, PrefsConfig.KEY_PRIVACY_DOT_GLOW,
            PrefsConfig.KEY_TWS_POPUP, PrefsConfig.KEY_OTP_COPY, PrefsConfig.KEY_CLIPBOARD_ISLAND,
            PrefsConfig.KEY_DOWNLOAD_ISLAND, PrefsConfig.KEY_CHARGE_WATT_ISLAND, PrefsConfig.KEY_MIX_MESH_GRADIENT,
            PrefsConfig.KEY_SWIPE_SKIP, PrefsConfig.KEY_DOUBLE_TAP_PLAY, PrefsConfig.KEY_LONG_PRESS_APP,
            PrefsConfig.KEY_HAPTIC_ISLAND, PrefsConfig.KEY_AUTO_HIDE_IDLE
    , PrefsConfig.KEY_VOLUME_BOOST_ENABLED, PrefsConfig.KEY_VOLUME_BOOST_ONLY_MAX,
            PrefsConfig.KEY_CLOCK_SECONDS, PrefsConfig.KEY_SHADE_BLUR_ENABLED,
            PrefsConfig.KEY_POWER_HIDE_SOS, PrefsConfig.KEY_POWER_SYSTEMUI_SLIDER,
            PrefsConfig.KEY_LAUNCHER_DOCK_GLASS, PrefsConfig.KEY_LAUNCHER_WIDGET_GLASS,
            PrefsConfig.KEY_MUSIC_UNLOCK_ALL, PrefsConfig.KEY_YANDEX_LIKE_SYNC,
            PrefsConfig.KEY_SUPERX_TIMERS, PrefsConfig.KEY_SUPERX_CALLS, PrefsConfig.KEY_SUPERX_TAXI
    };

    private interface OnChipSelected {
        void onSelected(int idx);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences(PrefsConfig.PREFS_NAME, MODE_PRIVATE);
        initPalette();

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(cBg);

        LinearLayout topWrap = new LinearLayout(this);
        topWrap.setOrientation(LinearLayout.VERTICAL);
        topWrap.setPadding(dp(18), dp(46), dp(18), dp(10));
        buildHeader(topWrap);
        buildTabBar(topWrap);
        shell.addView(topWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(true);
        mainScroll.setVerticalScrollBarEnabled(false);

        LinearLayout contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setPadding(dp(16), dp(4), dp(16), dp(42));
        mainScroll.addView(contentHost, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tabPages = new LinearLayout[4];
        for (int i = 0; i < 4; i++) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            tabPages[i] = page;
            contentHost.addView(page, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        buildTabLightAndBeat(tabPages[0]);
        buildTabLyricsAndCover(tabPages[1]);
        buildTabSystemIslands(tabPages[2]);
        buildTabPlayerAndGestures(tabPages[3]);

        TextView restartUiBtn = new TextView(this);
        restartUiBtn.setText("↻  Перезапустить SystemUI и островок");
        restartUiBtn.setTextColor(cAccent);
        restartUiBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        restartUiBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        restartUiBtn.setGravity(Gravity.CENTER);
        restartUiBtn.setPadding(dp(20), dp(14), dp(20), dp(14));
        restartUiBtn.setBackground(makeRipplePill(cAccentSoft, cSurfaceHigh, 20));
        restartUiBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                restartSystemUi();
            }
        });
        LinearLayout.LayoutParams uilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uilp.topMargin = dp(10);
        contentHost.addView(restartUiBtn, uilp);

        TextView resetBtn = new TextView(this);
        resetBtn.setText("Сбросить все настройки");
        resetBtn.setTextColor(0xFFFCA5A5);
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        resetBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setPadding(dp(20), dp(14), dp(20), dp(14));
        resetBtn.setBackground(makeRipplePill(0x1AEF4444, 0x33EF4444, 20));
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Сбросить настройки?")
                        .setMessage("Все переключатели и ползунки вернутся к значениям по умолчанию.")
                        .setPositiveButton("Сбросить", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                sp.edit().clear().apply();
                                notifyUpdated();
                                Toast.makeText(MainActivity.this, "Настройки сброшены", Toast.LENGTH_SHORT).show();
                                recreate();
                            }
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);
        contentHost.addView(resetBtn, rlp);

        shell.addView(mainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(shell);
        updateActiveCount();
    }

    private void buildHeader(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{blendColor(cAccent, cSurface, 0.22f), cSurface});
        bg.setCornerRadius(dp(24));
        bg.setStroke(1, cOutline);
        card.setBackground(bg);

        LinearLayout pillIcon = new LinearLayout(this);
        pillIcon.setGravity(Gravity.CENTER);
        pillIcon.setBackground(makePill(0xFF0A0D12, 16));
        TextView dot = new TextView(this);
        dot.setText("✦");
        dot.setTextColor(cAccent);
        dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        pillIcon.addView(dot);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(44), dp(28));
        ilp.rightMargin = dp(12);
        card.addView(pillIcon, ilp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView tvApp = new TextView(this);
        tvApp.setText("Origin Island");
        tvApp.setTextColor(cTextPrimary);
        tvApp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        tvApp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titles.addView(tvApp);

        TextView tvSub = new TextView(this);
        tvSub.setText("Применяется мгновенно");
        tvSub.setTextColor(cTextSecondary);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        titles.addView(tvSub);
        card.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        activeCountBadge = new TextView(this);
        activeCountBadge.setTextColor(cOnAccent);
        activeCountBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        activeCountBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        activeCountBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
        activeCountBadge.setBackground(makePill(cAccent, 14));
        card.addView(activeCountBadge);

        TextView restartIcon = new TextView(this);
        restartIcon.setText("↻");
        restartIcon.setTextColor(cTextPrimary);
        restartIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        restartIcon.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        restartIcon.setGravity(Gravity.CENTER);
        restartIcon.setPadding(dp(10), dp(4), dp(10), dp(4));
        restartIcon.setBackground(makeRipplePill(cSurfaceHigh, cAccentSoft, 14));
        restartIcon.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                restartSystemUi();
            }
        });
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rblp.leftMargin = dp(8);
        card.addView(restartIcon, rblp);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(12);
        parent.addView(card, clp);
    }

    private void buildTabBar(LinearLayout parent) {
        String[] labels = new String[]{"Свет и бит", "Текст и обложка", "Системные", "Плеер и жесты"};
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        tabViews = new TextView[labels.length];

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tv.setPadding(dp(15), dp(9), dp(15), dp(9));
            tabViews[i] = tv;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            row.addView(tv, lp);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    selectTab(idx);
                }
            });
        }
        hsv.addView(row);
        parent.addView(hsv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        updateTabVisuals();
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabPages.length; i++) {
            tabPages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
        updateTabVisuals();
        if (mainScroll != null) mainScroll.scrollTo(0, 0);
    }

    private void updateTabVisuals() {
        for (int i = 0; i < tabViews.length; i++) {
            boolean sel = (i == currentTab);
            tabViews[i].setTextColor(sel ? cOnAccent : cTextSecondary);
            tabViews[i].setBackground(makePill(sel ? cAccent : cSurface, 18));
        }
    }

    private void buildTabLightAndBeat(LinearLayout page) {
        LinearLayout secGlass = addSectionCard(page, "Жидкое стекло (Liquid Glass)", "◈", 0xFF38BDF8);
        final Switch[] lgSwitchRef = new Switch[1];
        lgSwitchRef[0] = addSwitchRowRef(secGlass, PrefsConfig.KEY_LIQUID_GLASS, "Жидкое стекло (Liquid Glass)", "Нативный SurfaceFlinger блюр 120 FPS (0 мс) + оптика стекла");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_REFRACT_LIVE, "Аппаратная 3D-линза (OriginOS 7)", "Выпуклое оптическое преломление краёв в SurfaceFlinger (120 FPS, без захвата экрана)");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_AURA_GLOW, "Ауросвечение при нажатии (OS 7)", "Атмосферная световая волна и ореол от точки касания");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_CAUSTICS, "Жидкие каустики стекла", "Мягкие переливы преломлённого света по фаске островка");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_GRAIN, "Сатиновое микрозерно", "Благородная текстура матового сапфирового стекла без бандинга");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_GYRO_SPEC, "3D-блик от наклона (Гироскоп)", "Живое смещение бликов на гранях при повороте телефона");
        addSwitchRow(secGlass, PrefsConfig.KEY_LG_PHYSICS, "Физика растягивания", "Эластичное сжатие и упругий отскок поверх анимации островка");
        final Switch[] darkToneRef = new Switch[1];
        final Runnable[] syncSliders = new Runnable[7];
        // Presets calibrated for native 120 FPS crystal glass: {blur, refraction, edgeWidth, dispersion, rim, tintAlpha, saturation, darkTone(0/1)}
        final int[][] lgPresets = new int[][]{
                {14, 115, 110, 55, 115, 26, 118, 1},  // OriginOS 7
                {10, 135, 120, 85, 125, 10, 122, 0},  // iOS 26
                {18, 105, 100, 35, 105, 38, 115, 1},  // Обсидиан
                {4, 155, 130, 115, 135, 6, 125, 0},   // Кристалл
                {24, 95, 100, 30, 95, 18, 112, 0}     // Сатин
        };
        addChipPicker(secGlass, PrefsConfig.KEY_LG_PRESET, "Готовые пресеты", new String[]{
                "OriginOS 7", "iOS 26", "Обсидиан", "Кристалл", "Сатин"
        }, new OnChipSelected() {
            @Override public void onSelected(int idx) {
                if (idx < 0 || idx >= lgPresets.length) return;
                int[] pr = lgPresets[idx];
                sp.edit()
                        .putBoolean(PrefsConfig.KEY_LIQUID_GLASS, true)
                        .putInt(PrefsConfig.KEY_LG_BLUR, pr[0])
                        .putInt(PrefsConfig.KEY_LG_REFRACTION, pr[1])
                        .putInt(PrefsConfig.KEY_LG_EDGE_WIDTH, pr[2])
                        .putInt(PrefsConfig.KEY_LG_DISPERSION, pr[3])
                        .putInt(PrefsConfig.KEY_LG_RIM, pr[4])
                        .putInt(PrefsConfig.KEY_LG_TINT_ALPHA, pr[5])
                        .putInt(PrefsConfig.KEY_LG_SATURATION, pr[6])
                        .putBoolean(PrefsConfig.KEY_LG_DARK_TONE, pr[7] != 0)
                        .apply();
                if (lgSwitchRef[0] != null) lgSwitchRef[0].setChecked(true);
                if (darkToneRef[0] != null) darkToneRef[0].setChecked(pr[7] != 0);
                for (Runnable r : syncSliders) {
                    if (r != null) r.run();
                }
                updateActiveCount();
                notifyUpdated();
            }
        });
        darkToneRef[0] = addSwitchRowRef(secGlass, PrefsConfig.KEY_LG_DARK_TONE, "Тёмное дымчатое стекло", "Затемнённая подложка вместо светлого кристалла");
        syncSliders[0] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_BLUR, "Размытие фона", 0, 30, 14, " dp");
        syncSliders[1] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_REFRACTION, "Глубина фаски / линзы", 0, 200, 115, "%");
        syncSliders[2] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_EDGE_WIDTH, "Ширина фаски", 40, 200, 110, "%");
        syncSliders[3] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_DISPERSION, "Призма по углам (RGB)", 0, 250, 55, "%");
        syncSliders[4] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_RIM, "Блик и кромка", 0, 200, 115, "%");
        syncSliders[5] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_TINT_ALPHA, "Плотность тонировки", 0, 60, 26, "%");
        syncSliders[6] = addSliderRowSync(secGlass, PrefsConfig.KEY_LG_SATURATION, "Насыщенность (3D-линза)", 80, 180, 118, "%");

        LinearLayout secGlow = addSectionCard(page, "Свечение и рамка", "✦", 0xFF60A5FA);
        addSwitchRow(secGlow, PrefsConfig.KEY_GLOW_ENABLED, "Внешнее свечение в цвет обложки", "Мягкий двухцветный ореол без обрезки по краям");
        addSliderRow(secGlow, PrefsConfig.KEY_GLOW_INTENSITY, "Яркость эффектов", 20, 100, 70, "%");
        addSwitchRow(secGlow, PrefsConfig.KEY_GLASS_RIM, "Стеклянная обводка", "Тонкий градиентный блик по контуру");
        addSwitchRow(secGlow, PrefsConfig.KEY_COMPACT_SHADOW, "Объёмная тень под островком", null);
        addSwitchRow(secGlow, PrefsConfig.KEY_SPOT_GLOW, "Живое фоновое свечение внутри", "Мягкие переливы цвета в свёрнутой капсуле");
        addSwitchRow(secGlow, PrefsConfig.KEY_EXPANDED_TINT, "Оттенок обложки в открытой карточке", null);
        addSliderRow(secGlow, PrefsConfig.KEY_PILL_ALPHA, "Плотность фона островка", 60, 100, 100, "%");

        LinearLayout secComet = addSectionCard(page, "Комета и анимация рамки", "☄", 0xFFA78BFA);
        addSwitchRow(secComet, PrefsConfig.KEY_BEAT_RUNNER, "Бегущий блик по краю", "Плавная комета вокруг свёрнутого островка");
        addSwitchRow(secComet, PrefsConfig.KEY_DUAL_COMET, "Двойной блик", "Две симметричные кометы");
        addSwitchRow(secComet, PrefsConfig.KEY_COMET_RHYTHM_MODE, "Ускорять блик в такт басу", null);
        addSliderRow(secComet, PrefsConfig.KEY_COMET_SPEED, "Скорость блика", 50, 200, 100, "%");
        addSliderRow(secComet, PrefsConfig.KEY_COMET_LENGTH, "Длина блика", 50, 200, 100, "%");
        addSwitchRow(secComet, PrefsConfig.KEY_RAINBOW_BORDER, "Радужная рамка", null);
        addSliderRow(secComet, PrefsConfig.KEY_RAINBOW_SPEED, "Скорость радуги", 50, 200, 100, "%");
        addSwitchRow(secComet, PrefsConfig.KEY_CYBER_SCANLINE, "Двойные лазерные дуги", null);
        addSwitchRow(secComet, PrefsConfig.KEY_CHARGING_GLOW, "Дуга зарядки по периметру", "Изумрудный прогресс зарядки вокруг островка");

        LinearLayout secWave = addSectionCard(page, "Волна и реакция на бас", "∿", 0xFF34D399);
        addSwitchRow(secWave, PrefsConfig.KEY_PIXEL_WAVE_EXPANDED, "Волна на полосе перемотки", "Стиль Pixel Material 3 в открытой карточке");
        addSwitchRow(secWave, PrefsConfig.KEY_PIXEL_WAVE_COLLAPSED, "Волна в свёрнутом островке", null);
        addSwitchRow(secWave, PrefsConfig.KEY_WAVE_BEAT_SYNC, "Подстраивать высоту волны под бас", null);
        addSliderRow(secWave, PrefsConfig.KEY_WAVE_AMP, "Высота волны", 50, 200, 100, "%");
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_GLOW_PULSE, "Пульсация свечения в такт", null);
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_COVER_BOUNCE, "Отклик обложки на удар баса", null);
        addSwitchRow(secWave, PrefsConfig.KEY_BREATHING_CAPSULE, "Дыхание островка в такт", null);
        addSliderRow(secWave, PrefsConfig.KEY_BREATHING_POWER, "Сила дыхания", 50, 200, 100, "%");
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_SPARKS, "Искры по краю на басах", null);
        addSwitchRow(secWave, PrefsConfig.KEY_EQUALIZER_GLOW, "Мини-эквалайзер по низу", null);
        addSliderRow(secWave, PrefsConfig.KEY_BASS_SENSITIVITY, "Чувствительность баса", 40, 200, 100, "%");
    }

    private void buildTabLyricsAndCover(LinearLayout page) {
        LinearLayout secLyrics = addSectionCard(page, "Текст и караоке в островке", "♪", 0xFF38BDF8);
        addSwitchRow(secLyrics, PrefsConfig.KEY_LYRICS_SUBTITLE, "Текст песни в островке", "Показывает текущую строчку под названием трека");
        addChipPicker(secLyrics, PrefsConfig.KEY_KARAOKE_STYLE, "Стиль караоке", new String[]{
                "Выкл", "Слово за словом", "Волна", "Свечение", "Фокус"
        }, new OnChipSelected() {
            @Override public void onSelected(int idx) {
                SharedPreferences.Editor ed = sp.edit().putBoolean(PrefsConfig.KEY_LYRICS_KARAOKE, idx > 0);
                if (idx > 0) ed.putBoolean(PrefsConfig.KEY_LYRICS_SUBTITLE, true);
                ed.apply();
                updateActiveCount();
                notifyUpdated();
            }
        });
        boolean btNow = LyricsManager.isBluetoothOutput(this);
        addOffsetSliderRow(secLyrics, PrefsConfig.KEY_LYRICS_OFFSET,
                btNow ? "Сдвиг (динамик)" : "Сдвиг (динамик) • активен",
                "Нажмите на число для сброса в 0 мс", 0);
        addOffsetSliderRow(secLyrics, PrefsConfig.KEY_LYRICS_BT_OFFSET,
                btNow ? "Сдвиг (Bluetooth) • активен" : "Сдвиг (Bluetooth)",
                "Включается сам при Bluetooth-наушниках", -150);
        addChipPicker(secLyrics, PrefsConfig.KEY_TEXT_TRANSITION, "Смена названия трека", new String[]{
                "Обычная", "Плавная", "Снизу вверх", "Сбоку", "Масштаб", "3D поворот"
        }, null);
        addSwitchRow(secLyrics, PrefsConfig.KEY_TEXT_EDGE_FADE, "Мягкие края текста", "Плавное затухание длинных строк по бокам");
        addSwitchRow(secLyrics, PrefsConfig.KEY_INFINITE_MARQUEE, "Не останавливать бегущую строку", "Для обычного режима без караоке");

        LinearLayout secCover = addSectionCard(page, "Обложка трека", "◉", 0xFFF472B6);
        addSwitchRow(secCover, PrefsConfig.KEY_FLIP_ENABLED, "Крутить обложку при смене трека", "Синхронно с новым названием");
        addChipPicker(secCover, PrefsConfig.KEY_FLIP_STYLE, "Стиль вращения", new String[]{
                "3D карточка", "Мягкий поворот", "Круг 360°"
        }, null);
        addSliderRow(secCover, PrefsConfig.KEY_FLIP_DURATION, "Скорость вращения", 220, 800, 420, " мс");
        addSwitchRow(secCover, PrefsConfig.KEY_COVER_RING, "Кольцо прогресса на обложке", null);
        addChipPicker(secCover, PrefsConfig.KEY_RING_STYLE, "Вид кольца", new String[]{
                "В тон обложки", "Белое", "Градиент"
        }, null);
        addChipPicker(secCover, PrefsConfig.KEY_COVER_MOTION, "Движение обложки во время игры", new String[]{
                "Нет", "Винил", "Покачивание"
        }, null);
        addSwitchRow(secCover, PrefsConfig.KEY_NO_ICON_DIM, "Не затемнять обложку на паузе", null);
    }

    private void buildTabSystemIslands(LinearLayout page) {
        LinearLayout secSys = addSectionCard(page, "Системные островки", "⚡", 0xFFFBBF24);
        addSwitchRow(secSys, PrefsConfig.KEY_TORCH_INDICATOR, "Фонарик", "Яркость − / +, живой процент и кнопка выключения");
        addSwitchRow(secSys, PrefsConfig.KEY_PRIVACY_DOT_GLOW, "Индикаторная точка фонарика", "Пульсирующая точка в углу островка при включённом фонарике");
        addSwitchRow(secSys, PrefsConfig.KEY_TWS_POPUP, "Наушники Bluetooth", "Название с прокруткой и живой заряд при подключении");
        addSwitchRow(secSys, PrefsConfig.KEY_OTP_COPY, "Коды из SMS и Telegram", "Показывает код в островке и сразу копирует в буфер");
        addSwitchRow(secSys, PrefsConfig.KEY_CLIPBOARD_ISLAND, "Островок буфера обмена", "Кнопки «Открыть» и «Очистить» при копировании");
        addSwitchRow(secSys, PrefsConfig.KEY_DOWNLOAD_ISLAND, "Индикатор активных загрузок", "Показывает прогресс скачивания файлов в островке");
        addSwitchRow(secSys, PrefsConfig.KEY_CHARGE_WATT_ISLAND, "Реальная мощность зарядки", "Живые Вт, мА и температура батареи во время зарядки");

        LinearLayout secSuperX = addSectionCard(page, "SuperX-события (NeOrbit)", "✨", 0xFF34D399);
        addSwitchRow(secSuperX, PrefsConfig.KEY_SUPERX_TIMERS, "Таймеры и секундомеры", "Показывает активные таймеры и секундомеры в островке");
        addSwitchRow(secSuperX, PrefsConfig.KEY_SUPERX_CALLS, "VoIP-звонки", "Telegram, WhatsApp, Discord, VK и другие звонки в островке");
        addSwitchRow(secSuperX, PrefsConfig.KEY_SUPERX_TAXI, "Такси и доставка", "Яндекс Go, Uber, Еда, Самокат, Ozon, WB в островке");

        LinearLayout secUi = addSectionCard(page, "Система, шторка и меню питания", "⚙", 0xFF60A5FA);
        addSwitchRow(secUi, PrefsConfig.KEY_CLOCK_SECONDS, "Секунды в часах статус-бара", "Отображает ЧЧ:ММ:СС с обновлением каждую секунду");
        addSwitchRow(secUi, PrefsConfig.KEY_SHADE_BLUR_ENABLED, "Свой радиус размытия шторки", "Масштабирует размытие шторки и центра управления (OriginOS 7)");
        addSliderRow(secUi, PrefsConfig.KEY_SHADE_BLUR_RADIUS, "Сила размытия шторки", 30, 250, 150, "%");
        addSwitchRow(secUi, PrefsConfig.KEY_POWER_HIDE_SOS, "Скрыть SOS в меню питания", "Убирает лишний слайдер экстренного вызова");
        addSwitchRow(secUi, PrefsConfig.KEY_POWER_SYSTEMUI_SLIDER, "4-й слайдер: Перезапуск SystemUI", "Безопасный перезапуск SystemUI вместо обновления (сохраняет temp-root)");

        LinearLayout secLauncher = addSectionCard(page, "Лаунчер Liquid Glass (NeOrbit)", "🧊", 0xFF38BDF8);
        addSwitchRow(secLauncher, PrefsConfig.KEY_LAUNCHER_DOCK_GLASS, "Живое стекло на док-панели", "OriginOS 7 VivoBlurRender на hotseat (отметьте com.bbk.launcher2 в Vector)");
        addSwitchRow(secLauncher, PrefsConfig.KEY_LAUNCHER_WIDGET_GLASS, "Живое стекло на сторонних виджетах", "Прозрачное преломляющее стекло для виджетов рабочего стола");
        addChipPicker(secLauncher, PrefsConfig.KEY_LAUNCHER_GLASS_STYLE, "Стиль стекла лаунчера",
                new String[]{"Система", "Strong", "Medium", "Pure"}, null);
    }

    private void buildTabPlayerAndGestures(LinearLayout page) {
        LinearLayout secVol = addSectionCard(page, "Усиление громкости (сверх 100%)", "🔊", 0xFFFB7185);
        addSwitchRow(secVol, PrefsConfig.KEY_VOLUME_BOOST_ENABLED, "Повышение громкости сверх макс.", "Системное DSP-усиление звука для всех приложений (до +18 дБ)");
        addSliderRow(secVol, PrefsConfig.KEY_VOLUME_BOOST_LEVEL, "Уровень усиления", 0, 100, 35, "%");
        addSwitchRow(secVol, PrefsConfig.KEY_VOLUME_BOOST_ONLY_MAX, "Только на 100% громкости", "Автоматически включать буст, когда громкость медиа на максимуме");

        LinearLayout secMix = addSectionCard(page, "Origin Player (плеер)", "♫", 0xFFC084FC);
        addSwitchRow(secMix, PrefsConfig.KEY_MIX_MESH_GRADIENT, "Живой градиент обложки", "Медленно переливающийся фон из цветов текущей обложки");
        addSwitchRow(secMix, PrefsConfig.KEY_MUSIC_UNLOCK_ALL, "Разблокировать сторонние плееры", "Spotify, Яндекс Музыка, VK, YouTube Music, Apple Music, SoundCloud и др.");
        addSwitchRow(secMix, PrefsConfig.KEY_YANDEX_LIKE_SYNC, "Лайк, плейлист и повтор (Яндекс / Spotify)", "Активирует кнопки «Нравится», «Плейлист» и «Повтор» в карточке острова");

        LinearLayout secGest = addSectionCard(page, "Жесты и поведение", "✋", 0xFF38BDF8);
        addSwitchRow(secGest, PrefsConfig.KEY_SWIPE_SKIP, "Свайп влево / вправо — смена трека", "Работает только когда островок свёрнут");
        addSwitchRow(secGest, PrefsConfig.KEY_DOUBLE_TAP_PLAY, "Двойной тап — пауза / плей", null);
        addSwitchRow(secGest, PrefsConfig.KEY_LONG_PRESS_APP, "Удержание — открыть плеер", null);
        addSwitchRow(secGest, PrefsConfig.KEY_HAPTIC_ISLAND, "Лёгкая вибрация при нажатиях", null);
        addSwitchRow(secGest, PrefsConfig.KEY_AUTO_HIDE_IDLE, "Скрывать эффекты на паузе", null);
    }

    private void restartSystemUi() {
        Toast.makeText(this, "Перезапуск SystemUI...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String cmd = "for p in com.vivo.systemuiplugin com.android.systemui com.vivo.musicwidgetmix; do "
                            + "for pid in $(pidof \"$p\"); do kill -9 \"$pid\" 2>/dev/null; done; done";
                    Process proc = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                    int code = proc.waitFor();
                    if (code != 0) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Toast.makeText(MainActivity.this, "Не удалось перезапустить (проверьте root)", Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "Нет доступа к root (su)", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void updateActiveCount() {
        if (activeCountBadge == null) return;
        int n = 0;
        for (String k : ALL_BOOL_KEYS) {
            if (sp.getBoolean(k, false)) n++;
        }
        activeCountBadge.setText("Активно: " + n);
    }

    private void initPalette() {
        try {
            cBg = 0xFF0A0C10;
            cSurface = 0xFF141821;
            cSurfaceHigh = 0xFF1E2432;
            cAccent = getColor(android.R.color.system_accent1_200);
            cOnAccent = getColor(android.R.color.system_accent1_900);
            cAccentSoft = (cAccent & 0x00FFFFFF) | 0x24000000;
            cTextPrimary = 0xFFF3F6FC;
            cTextSecondary = 0xFF98A2B3;
            cOutline = 0x1AFFFFFF;
        } catch (Throwable t) {
            cBg = 0xFF0A0C10;
            cSurface = 0xFF141821;
            cSurfaceHigh = 0xFF1E2432;
            cAccent = 0xFF93C5FD;
            cOnAccent = 0xFF062040;
            cAccentSoft = 0x2493C5FD;
            cTextPrimary = 0xFFF3F6FC;
            cTextSecondary = 0xFF98A2B3;
            cOutline = 0x1AFFFFFF;
        }
    }

    private LinearLayout addSectionCard(LinearLayout parent, String title, String iconGlyph, int iconColor) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(cSurface);
        cardBg.setCornerRadius(dp(22));
        cardBg.setStroke(1, cOutline);
        outer.setBackground(cardBg);
        outer.setPadding(dp(16), dp(14), dp(16), dp(8));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, dp(8));

        TextView badge = new TextView(this);
        badge.setText(iconGlyph);
        badge.setTextColor(iconColor);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(makePill((iconColor & 0x00FFFFFF) | 0x24000000, 10));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(26), dp(26));
        blp.rightMargin = dp(10);
        hdr.addView(badge, blp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        hdr.addView(tvTitle);
        outer.addView(hdr);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        outer.addView(inner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.bottomMargin = dp(14);
        parent.addView(outer, olp);
        return inner;
    }

    private void addSwitchRow(LinearLayout parent, final String key, String title, String subtitle) {
        addSwitchRowRef(parent, key, title, subtitle);
    }

    private Switch addSwitchRowRef(LinearLayout parent, final String key, String title, String subtitle) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        textCol.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextColor(cTextSecondary);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvSub.setPadding(0, dp(2), 0, 0);
            textCol.addView(tvSub);
        }

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = dp(12);
        row.addView(textCol, tlp);

        final Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean(key, PrefsConfig.KEY_LG_AURA_GLOW.equals(key) || PrefsConfig.KEY_LG_DARK_TONE.equals(key)));
        int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{cOnAccent, cTextSecondary}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{cAccent, cSurfaceHigh}));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                sp.edit().putBoolean(key, checked).apply();
                updateActiveCount();
                notifyUpdated();
            }
        });
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        parent.addView(row);
        return sw;
    }

    private void addChipPicker(LinearLayout parent, final String key, String title, String[] options, final OnChipSelected extra) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(11), 0, dp(12));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        wrap.addView(tvTitle);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(chips);

        final int[] cur = new int[]{Math.max(0, Math.min(options.length - 1, sp.getInt(key, 0)))};
        final TextView[] views = new TextView[options.length];

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(options[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setPadding(dp(13), dp(7), dp(13), dp(7));
            views[i] = chip;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            chips.addView(chip, lp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    cur[0] = idx;
                    sp.edit().putInt(key, idx).apply();
                    updateChipVisuals(views, idx);
                    if (extra != null) extra.onSelected(idx);
                    else notifyUpdated();
                }
            });
        }
        updateChipVisuals(views, cur[0]);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(9);
        wrap.addView(hsv, hlp);
        parent.addView(wrap);
    }

    private void updateChipVisuals(TextView[] views, int selected) {
        for (int i = 0; i < views.length; i++) {
            boolean sel = (i == selected);
            views[i].setTextColor(sel ? cOnAccent : cTextSecondary);
            views[i].setBackground(makePill(sel ? cAccent : cSurfaceHigh, 16));
        }
    }

    private void addSliderRow(LinearLayout parent, final String key, String title, final int min, int max, final int def, final String suffix) {
        addSliderRowSync(parent, key, title, min, max, def, suffix);
    }

    private Runnable addSliderRowSync(LinearLayout parent, final String key, String title, final int min, int max, final int def, final String suffix) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(11), 0, dp(9));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int curVal = Math.max(min, Math.min(max, sp.getInt(key, def)));
        final TextView tvVal = new TextView(this);
        tvVal.setText(curVal + suffix);
        tvVal.setTextColor(cAccent);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvVal.setPadding(dp(9), dp(3), dp(9), dp(3));
        tvVal.setBackground(makePill(cAccentSoft, 10));
        top.addView(tvVal);
        wrap.addView(top);

        final SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(curVal - min);
        sb.setProgressTintList(ColorStateList.valueOf(cAccent));
        sb.setThumbTintList(ColorStateList.valueOf(cAccent));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(cSurfaceHigh));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = min + p;
                tvVal.setText(v + suffix);
                if (fromUser) {
                    sp.edit().putInt(key, v).apply();
                    notifyUpdated();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        tvVal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sb.setProgress(def - min);
                tvVal.setText(def + suffix);
                sp.edit().putInt(key, def).apply();
                notifyUpdated();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);
        wrap.addView(sb, slp);
        parent.addView(wrap);
        return new Runnable() {
            @Override public void run() {
                int v = Math.max(min, Math.min(max, sp.getInt(key, def)));
                sb.setProgress(v - min);
                tvVal.setText(v + suffix);
            }
        };
    }

    private void addOffsetSliderRow(LinearLayout parent, final String key, String title, String subtitle, final int defMs) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(11), 0, dp(9));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int initVal = sp.getInt(key, defMs);
        final TextView tvVal = new TextView(this);
        tvVal.setText((initVal > 0 ? "+" : "") + initVal + " мс");
        tvVal.setTextColor(cAccent);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvVal.setPadding(dp(9), dp(3), dp(9), dp(3));
        tvVal.setBackground(makePill(cAccentSoft, 10));
        top.addView(tvVal);
        wrap.addView(top);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(cTextSecondary);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvSub.setPadding(0, dp(2), 0, dp(4));
        wrap.addView(tvSub);

        final SeekBar sb = new SeekBar(this);
        sb.setMax(40);
        sb.setProgress(Math.max(0, Math.min(40, (initVal + 1000) / 50)));
        sb.setProgressTintList(ColorStateList.valueOf(cAccent));
        sb.setThumbTintList(ColorStateList.valueOf(cAccent));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(cSurfaceHigh));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int ms = (p - 20) * 50;
                tvVal.setText((ms > 0 ? "+" : "") + ms + " мс");
                if (fromUser) {
                    sp.edit().putInt(key, ms).apply();
                    notifyUpdated();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        tvVal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sb.setProgress(Math.max(0, Math.min(40, (defMs + 1000) / 50)));
                tvVal.setText((defMs > 0 ? "+" : "") + defMs + " мс");
                sp.edit().putInt(key, defMs).apply();
                notifyUpdated();
            }
        });
        wrap.addView(sb);
        parent.addView(wrap);
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(this);
        d.setBackgroundColor(cOutline);
        parent.addView(d, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    private GradientDrawable makePill(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private RippleDrawable makeRipplePill(int color, int ripple, int radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(ripple), makePill(color, radiusDp), null);
    }

    private int blendColor(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = Math.round(Color.red(c1) * ratio + Color.red(c2) * inv);
        int g = Math.round(Color.green(c1) * ratio + Color.green(c2) * inv);
        int b = Math.round(Color.blue(c1) * ratio + Color.blue(c2) * inv);
        return Color.rgb(r, g, b);
    }

    private int dp(int v) { return Math.round(v * dp); }

    private void notifyUpdated() {
        try {
            sendBroadcast(new Intent(PrefsConfig.ACTION_PREFS_UPDATED));
        } catch (Throwable ignored) {}
    }
}
