package com.custom.originislandbeautifier;

import android.app.Activity;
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
    private int cAccentContainer;
    private int cTextPrimary;
    private int cTextSecondary;
    private int cOutline;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences(PrefsConfig.PREFS_NAME, MODE_PRIVATE);
        initPalette();

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cBg);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(18);
        root.setPadding(padH, dp(52), padH, dp(44));
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeroHeader(root);

        LinearLayout secLyrics = addSectionCard(root, "Текст и караоке");
        addSwitchRow(secLyrics, PrefsConfig.KEY_LYRICS_SUBTITLE, "Текст песни в островке", "Показывает текущую строчку под названием трека");
        addChipPicker(secLyrics, PrefsConfig.KEY_KARAOKE_STYLE, "Стиль караоке", new String[]{
                "Выкл", "Слово за словом", "Волна", "Свечение", "Фокус"
        }, new OnChipSelected() {
            @Override public void onSelected(int idx) {
                SharedPreferences.Editor ed = sp.edit().putBoolean(PrefsConfig.KEY_LYRICS_KARAOKE, idx > 0);
                if (idx > 0) ed.putBoolean(PrefsConfig.KEY_LYRICS_SUBTITLE, true);
                ed.apply();
                notifyUpdated();
            }
        });
        {
            float d = getResources().getDisplayMetrics().density;
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.VERTICAL);
            row.setPadding(0, Math.round(10 * d), 0, Math.round(6 * d));
            android.widget.LinearLayout top = new android.widget.LinearLayout(this);
            top.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            top.setGravity(android.view.Gravity.CENTER_VERTICAL);
            android.widget.TextView lbl = new android.widget.TextView(this);
            boolean btNow = LyricsManager.isBluetoothOutput(this);
            lbl.setText(btNow ? "Сдвиг (динамик)" : "Сдвиг (динамик) • активен");
            lbl.setTextColor(0xFFF2F4F8);
            lbl.setTextSize(15f);
            lbl.setTypeface(null, android.graphics.Typeface.BOLD);
            lbl.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
            final android.widget.TextView valTv = new android.widget.TextView(this);
            int initOff = sp.getInt(PrefsConfig.KEY_LYRICS_OFFSET, 0);
            valTv.setText((initOff > 0 ? "+" : "") + initOff + " мс");
            valTv.setTextColor(getColor(android.R.color.system_accent1_200));
            valTv.setTextSize(13.5f);
            valTv.setTypeface(null, android.graphics.Typeface.BOLD);
            top.addView(lbl);
            top.addView(valTv);
            android.widget.TextView sub = new android.widget.TextView(this);
            sub.setText("Подгонка попадания в слова (нажмите на число для сброса)");
            sub.setTextColor(0xFF9EA6B8);
            sub.setTextSize(12.5f);
            sub.setPadding(0, Math.round(2 * d), 0, Math.round(6 * d));
            final android.widget.SeekBar sb = new android.widget.SeekBar(this);
            sb.setMax(40);
            sb.setProgress(Math.max(0, Math.min(40, (initOff + 1000) / 50)));
            sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar seekBar, int p, boolean fromUser) {
                    int ms = (p - 20) * 50;
                    valTv.setText((ms > 0 ? "+" : "") + ms + " мс");
                    if (fromUser) {
                        sp.edit().putInt(PrefsConfig.KEY_LYRICS_OFFSET, ms).apply();
                        notifyUpdated();
                    }
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) {}
            });
            valTv.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    sb.setProgress(20);
                    valTv.setText("0 мс");
                    sp.edit().putInt(PrefsConfig.KEY_LYRICS_OFFSET, 0).apply();
                    notifyUpdated();
                }
            });
            row.addView(top);
            row.addView(sub);
            row.addView(sb);
            secLyrics.addView(row);
        }
        {
            float d = getResources().getDisplayMetrics().density;
            boolean btNow = LyricsManager.isBluetoothOutput(this);
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.VERTICAL);
            row.setPadding(0, Math.round(8 * d), 0, Math.round(6 * d));
            android.widget.LinearLayout top = new android.widget.LinearLayout(this);
            top.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            top.setGravity(android.view.Gravity.CENTER_VERTICAL);
            android.widget.TextView lbl = new android.widget.TextView(this);
            lbl.setText(btNow ? "Сдвиг (Bluetooth) • активен" : "Сдвиг (Bluetooth)");
            lbl.setTextColor(0xFFF2F4F8);
            lbl.setTextSize(15f);
            lbl.setTypeface(null, android.graphics.Typeface.BOLD);
            lbl.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
            final android.widget.TextView valTv = new android.widget.TextView(this);
            int initBt = sp.getInt(PrefsConfig.KEY_LYRICS_BT_OFFSET, -150);
            valTv.setText((initBt > 0 ? "+" : "") + initBt + " мс");
            valTv.setTextColor(getColor(android.R.color.system_accent1_200));
            valTv.setTextSize(13.5f);
            valTv.setTypeface(null, android.graphics.Typeface.BOLD);
            top.addView(lbl);
            top.addView(valTv);
            android.widget.TextView sub = new android.widget.TextView(this);
            sub.setText("Автоматически включается при подключении Bluetooth-наушников");
            sub.setTextColor(0xFF9EA6B8);
            sub.setTextSize(12.5f);
            sub.setPadding(0, Math.round(2 * d), 0, Math.round(6 * d));
            final android.widget.SeekBar sb = new android.widget.SeekBar(this);
            sb.setMax(40);
            sb.setProgress(Math.max(0, Math.min(40, (initBt + 1000) / 50)));
            sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar seekBar, int p, boolean fromUser) {
                    int ms = (p - 20) * 50;
                    valTv.setText((ms > 0 ? "+" : "") + ms + " мс");
                    if (fromUser) {
                        sp.edit().putInt(PrefsConfig.KEY_LYRICS_BT_OFFSET, ms).apply();
                        notifyUpdated();
                    }
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) {}
            });
            valTv.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    sb.setProgress(17);
                    valTv.setText("-150 мс");
                    sp.edit().putInt(PrefsConfig.KEY_LYRICS_BT_OFFSET, -150).apply();
                    notifyUpdated();
                }
            });
            row.addView(top);
            row.addView(sub);
            row.addView(sb);
            secLyrics.addView(row);
        }
        addChipPicker(secLyrics, PrefsConfig.KEY_TEXT_TRANSITION, "Смена названия трека", new String[]{
                "Обычная", "Плавная", "Снизу вверх", "Сбоку", "Масштаб", "3D поворот"
        }, null);
        addSwitchRow(secLyrics, PrefsConfig.KEY_TEXT_EDGE_FADE, "Мягкие края текста", "Плавное затухание длинных строк по бокам");
        addSwitchRow(secLyrics, PrefsConfig.KEY_INFINITE_MARQUEE, "Не останавливать бегущую строку", "Для обычного режима без караоке");

        LinearLayout secCover = addSectionCard(root, "Обложка");
        addSwitchRow(secCover, PrefsConfig.KEY_FLIP_ENABLED, "Крутить обложку при смене трека", "Запускается одновременно с новым названием");
        addChipPicker(secCover, PrefsConfig.KEY_FLIP_STYLE, "Стиль вращения", new String[]{
                "3D карточка", "Мягкий поворот", "Круг 360°"
        }, null);
        addSliderRow(secCover, PrefsConfig.KEY_FLIP_DURATION, "Скорость вращения", 220, 800, 420, " мс");
        addSwitchRow(secCover, PrefsConfig.KEY_COVER_RING, "Кольцо прогресса на обложке", "Тонкая обводка по краю обложки трека");
        addChipPicker(secCover, PrefsConfig.KEY_RING_STYLE, "Вид кольца", new String[]{
                "В тон обложки", "Белое", "Градиент"
        }, null);
        addChipPicker(secCover, PrefsConfig.KEY_COVER_MOTION, "Движение обложки во время игры", new String[]{
                "Нет", "Винил", "Покачивание"
        }, null);
        addSwitchRow(secCover, PrefsConfig.KEY_NO_ICON_DIM, "Не затемнять обложку на паузе", null);

        LinearLayout secSys = addSectionCard(root, "Системные островки");
        addSwitchRow(secSys, PrefsConfig.KEY_TORCH_INDICATOR, "Фонарик", "Яркость − / + и кнопка выключения в карточке");
        addSwitchRow(secSys, PrefsConfig.KEY_TWS_POPUP, "Наушники Bluetooth", "Заряд и название при подключении");
        addSwitchRow(secSys, PrefsConfig.KEY_OTP_COPY, "Коды из SMS и Telegram", "Показывает код в островке и сразу копирует");
        addSwitchRow(secSys, PrefsConfig.KEY_CLIPBOARD_ISLAND, "Островок буфера обмена", "Мини-карточка при копировании ссылок, номеров и текста");
        addSwitchRow(secSys, PrefsConfig.KEY_DOWNLOAD_ISLAND, "Индикатор активных загрузок", "Показывает прогресс скачивания файлов в островке");
        addSwitchRow(secSys, PrefsConfig.KEY_CHARGE_WATT_ISLAND, "Реальная мощность зарядки", "Живые Вт, мА и температура батареи во время зарядки");

        LinearLayout secMix = addSectionCard(root, "Origin Player (плеер)");
        addSwitchRow(secMix, PrefsConfig.KEY_MIX_KARAOKE, "Пословное караоке в текстах", "Плавная подсветка слов прямо в экране текста Origin Player");
        addSwitchRow(secMix, PrefsConfig.KEY_MIX_MESH_GRADIENT, "Живой градиент обложки", "Медленно переливающийся фон из цветов текущей обложки");

        LinearLayout secGlow = addSectionCard(root, "Свечение и рамка");
        addSwitchRow(secGlow, PrefsConfig.KEY_GLOW_ENABLED, "Свечение в цвет обложки", null);
        addSliderRow(secGlow, PrefsConfig.KEY_GLOW_INTENSITY, "Яркость свечения", 20, 100, 70, "%");
        addSwitchRow(secGlow, PrefsConfig.KEY_GLASS_RIM, "Тонкая стеклянная обводка", null);
        addSwitchRow(secGlow, PrefsConfig.KEY_BEAT_RUNNER, "Бегущий блик по краю", null);
        addSwitchRow(secGlow, PrefsConfig.KEY_DUAL_COMET, "Двойной блик", null);
        addSwitchRow(secGlow, PrefsConfig.KEY_COMET_RHYTHM_MODE, "Ускорять блик в такт басу", null);
        addSliderRow(secGlow, PrefsConfig.KEY_COMET_SPEED, "Скорость блика", 50, 200, 100, "%");
        addSwitchRow(secGlow, PrefsConfig.KEY_RAINBOW_BORDER, "Радужная рамка", null);
        addSwitchRow(secGlow, PrefsConfig.KEY_EXPANDED_TINT, "Оттенок обложки в открытой карточке", null);
        addSliderRow(secGlow, PrefsConfig.KEY_PILL_ALPHA, "Плотность фона островка", 60, 100, 100, "%");

        LinearLayout secWave = addSectionCard(root, "Волна и бит");
        addSwitchRow(secWave, PrefsConfig.KEY_PIXEL_WAVE_EXPANDED, "Волна на полосе перемотки", "В раскрытой карточке музыки");
        addSwitchRow(secWave, PrefsConfig.KEY_PIXEL_WAVE_COLLAPSED, "Волна в свёрнутом островке", null);
        addSwitchRow(secWave, PrefsConfig.KEY_WAVE_BEAT_SYNC, "Подстраивать волну под бас", null);
        addSliderRow(secWave, PrefsConfig.KEY_WAVE_AMP, "Высота волны", 50, 200, 100, "%");
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_GLOW_PULSE, "Пульсация свечения в такт", null);
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_COVER_BOUNCE, "Лёгкий отклик обложки на бас", null);
        addSwitchRow(secWave, PrefsConfig.KEY_BREATHING_CAPSULE, "Лёгкое дыхание островка", null);
        addSliderRow(secWave, PrefsConfig.KEY_BREATHING_POWER, "Сила дыхания", 50, 200, 100, "%");
        addSwitchRow(secWave, PrefsConfig.KEY_BEAT_SPARKS, "Искры по краю в такт", null);
        addSwitchRow(secWave, PrefsConfig.KEY_EQUALIZER_GLOW, "Мини-эквалайзер в островке", null);
        addSliderRow(secWave, PrefsConfig.KEY_BASS_SENSITIVITY, "Чувствительность баса", 40, 200, 100, "%");

        LinearLayout secGest = addSectionCard(root, "Жесты и удобство");
        addSwitchRow(secGest, PrefsConfig.KEY_SWIPE_SKIP, "Свайп влево/вправо для смены трека", "Работает только когда островок свёрнут");
        addSwitchRow(secGest, PrefsConfig.KEY_DOUBLE_TAP_PLAY, "Двойной тап — пауза / плей", null);
        addSwitchRow(secGest, PrefsConfig.KEY_LONG_PRESS_APP, "Удержание — открыть плеер", null);
        addSwitchRow(secGest, PrefsConfig.KEY_HAPTIC_ISLAND, "Лёгкая вибрация при нажатиях", null);
        addSwitchRow(secGest, PrefsConfig.KEY_AUTO_HIDE_IDLE, "Скрывать на паузе", null);

        TextView resetBtn = new TextView(this);
        resetBtn.setText("Сбросить всё по умолчанию");
        resetBtn.setTextColor(cTextSecondary);
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        resetBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setPadding(dp(20), dp(14), dp(20), dp(14));
        resetBtn.setBackground(makeRipplePill(cSurface, cOutline, 24));
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().clear().apply();
                notifyUpdated();
                Toast.makeText(MainActivity.this, "Настройки сброшены", Toast.LENGTH_SHORT).show();
                recreate();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        root.addView(resetBtn, rlp);

        setContentView(scroll);
    }

    private void initPalette() {
        try {
            cBg = getColor(android.R.color.system_neutral1_900);
            cSurface = blendColor(getColor(android.R.color.system_neutral1_800), cBg, 0.35f);
            cSurfaceHigh = getColor(android.R.color.system_neutral1_800);
            cAccent = getColor(android.R.color.system_accent1_200);
            cOnAccent = getColor(android.R.color.system_accent1_900);
            cAccentContainer = getColor(android.R.color.system_accent1_700);
            cTextPrimary = getColor(android.R.color.system_neutral1_50);
            cTextSecondary = getColor(android.R.color.system_neutral2_200);
            cOutline = (cTextSecondary & 0x00FFFFFF) | 0x24000000;
        } catch (Throwable t) {
            cBg = 0xFF0E1117;
            cSurface = 0xFF171C26;
            cSurfaceHigh = 0xFF212836;
            cAccent = 0xFF9AC8FF;
            cOnAccent = 0xFF062040;
            cAccentContainer = 0xFF1E3A5F;
            cTextPrimary = 0xFFF3F6FC;
            cTextSecondary = 0xFFA7B3C7;
            cOutline = 0x24FFFFFF;
        }
    }

    private void buildHeroHeader(LinearLayout root) {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(22), dp(22), dp(22), dp(20));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{blendColor(cAccentContainer, cSurface, 0.45f), cSurface});
        bg.setCornerRadius(dp(30));
        bg.setStroke(dp(1), cOutline);
        hero.setBackground(bg);

        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);

        View miniPill = new View(this);
        GradientDrawable mpBg = new GradientDrawable();
        mpBg.setColor(0xFF05070B);
        mpBg.setCornerRadius(dp(14));
        mpBg.setStroke(Math.max(1, dp(1)), (cAccent & 0x00FFFFFF) | 0x99000000);
        miniPill.setBackground(mpBg);
        pillRow.addView(miniPill, new LinearLayout.LayoutParams(dp(54), dp(20)));

        TextView badge = new TextView(this);
        badge.setText("OriginOS 7");
        badge.setTextColor(cOnAccent);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(makePill(cAccent, 12));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(10);
        pillRow.addView(badge, blp);
        hero.addView(pillRow);

        TextView title = new TextView(this);
        title.setText("Origin Island");
        title.setTextColor(cTextPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setLetterSpacing(-0.02f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(14);
        hero.addView(title, tlp);

        TextView sub = new TextView(this);
        sub.setText("Все настройки применяются сразу, без перезагрузки");
        sub.setTextColor(cTextSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        hero.addView(sub, slp);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(16);
        root.addView(hero, hlp);
    }

    private LinearLayout addSectionCard(LinearLayout root, String title) {
        TextView hdr = new TextView(this);
        hdr.setText(title);
        hdr.setTextColor(cAccent);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        hdr.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        hdr.setPadding(dp(8), dp(6), dp(8), dp(8));
        root.addView(hdr);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSurface);
        bg.setCornerRadius(dp(26));
        bg.setStroke(1, cOutline);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        root.addView(card, lp);
        return card;
    }

    private void addSwitchRow(LinearLayout parent, final String key, String title, String subtitle) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextColor(cTextSecondary);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            col.addView(tvSub, slp);
        }

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(12);
        row.addView(col, clp);

        final Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean(key, false));
        styleSwitch(sw);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                sp.edit().putBoolean(key, checked).apply();
                styleSwitch(sw);
                notifyUpdated();
            }
        });
        row.addView(sw);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        parent.addView(row);
    }

    private void styleSwitch(Switch sw) {
        boolean on = sw.isChecked();
        sw.setThumbTintList(ColorStateList.valueOf(on ? cOnAccent : cTextSecondary));
        sw.setTrackTintList(ColorStateList.valueOf(on ? cAccent : cSurfaceHigh));
    }

    private interface OnChipSelected { void onSelected(int idx); }

    private void addChipPicker(LinearLayout parent, final String key, String title, final String[] labels, final OnChipSelected extra) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(12), 0, dp(12));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wrap.addView(tvTitle);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(chips);

        final TextView[] views = new TextView[labels.length];
        final int[] cur = new int[]{Math.max(0, Math.min(labels.length - 1, sp.getInt(key, 0)))};

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            views[i] = chip;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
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

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(10);
        wrap.addView(hsv, hlp);
        parent.addView(wrap);
    }

    private void updateChipVisuals(TextView[] views, int selected) {
        for (int i = 0; i < views.length; i++) {
            boolean sel = (i == selected);
            views[i].setTextColor(sel ? cOnAccent : cTextSecondary);
            views[i].setBackground(makePill(sel ? cAccent : cSurfaceHigh, 18));
        }
    }

    private void addSliderRow(LinearLayout parent, final String key, String title, final int min, int max, int def, final String suffix) {
        if (parent.getChildCount() > 0) addDivider(parent);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(12), 0, dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(cTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int curVal = Math.max(min, Math.min(max, sp.getInt(key, def)));
        final TextView tvVal = new TextView(this);
        tvVal.setText(curVal + suffix);
        tvVal.setTextColor(cAccent);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        top.addView(tvVal);
        wrap.addView(top);

        SeekBar sb = new SeekBar(this);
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
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);
        wrap.addView(sb, slp);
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
