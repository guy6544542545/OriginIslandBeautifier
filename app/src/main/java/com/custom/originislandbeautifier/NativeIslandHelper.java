package com.custom.originislandbeautifier;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Posts native OriginOS 5/6/7 Atomic Island (SuperX) capsules with real expanded-card buttons
 * using the exact notification.superx.* keys from Vivo SystemUIPlugin.
 */
public final class NativeIslandHelper {

    public static final String EXTRA_OIB_MARKER = "oib.native_island";
    public static final String TAG_SUPERX = "VIVO_SUPERX_TAG";

    public static final String ACTION_TORCH_DEC = "com.custom.originislandbeautifier.TORCH_DEC";
    public static final String ACTION_TORCH_INC = "com.custom.originislandbeautifier.TORCH_INC";
    public static final String ACTION_TORCH_OFF = "com.custom.originislandbeautifier.TORCH_OFF";
    public static final String ACTION_COPY_OTP = "com.custom.originislandbeautifier.COPY_OTP";
    public static final String ACTION_CLIP_CLEAR = "com.custom.originislandbeautifier.CLIP_CLEAR";
    public static final String ACTION_CLIP_OPEN = "com.custom.originislandbeautifier.CLIP_OPEN";
    public static final String ACTION_NOOP = "com.custom.originislandbeautifier.NOOP";

    public static final int ID_TORCH = 88401;
    public static final int ID_TWS = 88402;
    public static final int ID_VOLUME = 88403;
    public static final int ID_OTP = 88404;
    public static final int ID_CHARGE = 88405;
    public static final int ID_CLIPBOARD = 88406;
    public static final int ID_DOWNLOAD = 88407;
    public static final int ID_CHARGE_WATT = 88408;
    public static final int ID_SUPERX_EVENT = 88409;

    private static final String CHANNEL_ID = "oib_native_island_v3";
    private static volatile Handler mainHandler = null;

    private static Handler getMainHandler() {
        Handler h = mainHandler;
        if (h == null) {
            Looper l = Looper.getMainLooper();
            if (l != null) {
                h = new Handler(l);
                mainHandler = h;
            }
        }
        return h;
    }

    private static final Map<Integer, Runnable> AUTO_END_TASKS = new HashMap<>();
    private static final Map<Integer, Boolean> ACTIVE_IDS = new HashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Integer, Bundle> LAST_SUPERX_EXTRAS = new java.util.concurrent.ConcurrentHashMap<>();

    public interface DirectSuperXInjector {
        boolean injectPost(int id, Notification notif);
        boolean injectRemove(int id, Notification notif);
    }

    private static volatile DirectSuperXInjector directInjector = null;

    public static void setDirectInjector(DirectSuperXInjector inj) {
        directInjector = inj;
    }

    public static Bundle getCachedExtras(int notifId) {
        return LAST_SUPERX_EXTRAS.get(notifId);
    }

    private static void dispatchPost(Context ctx, NotificationManager nm, int id, Bundle superXExtras, Notification notif) {
        LAST_SUPERX_EXTRAS.put(id, new Bundle(superXExtras));
        DirectSuperXInjector inj = directInjector;
        if (inj != null && inj.injectPost(id, notif)) {
            Log.i("OIB_SUPERX", "Direct-injected SuperX id=" + id);
            return;
        }
        // Fallback: if direct injector not captured yet, still try NotificationManager with VIVO_SUPERX_TAG
        nm.cancel(id);
        nm.notify(TAG_SUPERX, id, notif);
        Log.i("OIB_SUPERX", "Fallback NM posted id=" + id + " (directInjector=" + (inj != null) + ")");
    }

    private static final class BtnSpec {
        final String label;
        final int bgColor;
        final int textColor;
        final PendingIntent intent;
        final boolean autoCancel;

        BtnSpec(String label, int bgColor, int textColor, PendingIntent intent, boolean autoCancel) {
            this.label = label;
            this.bgColor = bgColor;
            this.textColor = textColor;
            this.intent = intent;
            this.autoCancel = autoCancel;
        }
    }

    private static void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Origin Island Live", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
    }

    public static void showTorchIsland(final Context ctx, final int curLevel, final int maxLevel) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_TORCH));
                    int pct = maxLevel > 1 ? Math.round((curLevel * 100f) / maxLevel) : 100;
                    String content = maxLevel > 1
                            ? ("Яркость: " + curLevel + " / " + maxLevel + " (" + pct + "%)")
                            : "Фонарик включён";
                    String capText = maxLevel > 1 ? (pct + "%") : "Вкл";
                    Icon icon = makeGlyphIcon("☀", 0xFFFBBF24);

                    ArrayList<BtnSpec> btns = new ArrayList<>();
                    if (maxLevel > 1) {
                        btns.add(new BtnSpec("−", 0xFF334155, Color.WHITE,
                                makePendingBroadcast(ctx, 101, ACTION_TORCH_DEC, null), false));
                        btns.add(new BtnSpec("+", 0xFF334155, Color.WHITE,
                                makePendingBroadcast(ctx, 102, ACTION_TORCH_INC, null), false));
                    }
                    btns.add(new BtnSpec("Выкл", 0xFFDC2626, Color.WHITE,
                            makePendingBroadcast(ctx, 103, ACTION_TORCH_OFF, null), true));

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            "Фонарик",
                            content,
                            capText,
                            0xFFF59E0B,
                            0xFF1C1917,
                            icon,
                            maxLevel > 1 ? pct : -1,
                            ACTION_TORCH_OFF,
                            null,
                            true,
                            7200,
                            btns
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle("Фонарик")
                            .setContentText(content)
                            .setOngoing(true)
                            .setAutoCancel(false)
                            .setOnlyAlertOnce(true)
                            .setColor(0xFFF59E0B)
                            .setCategory(Notification.CATEGORY_STATUS)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 201, ACTION_TORCH_OFF, null))
                            .addExtras(b);

                    if (maxLevel > 1) {
                        nb.addAction(makeAction(ctx, 101, "− Яркость", ACTION_TORCH_DEC, null));
                        nb.addAction(makeAction(ctx, 102, "+ Яркость", ACTION_TORCH_INC, null));
                    }
                    nb.addAction(makeAction(ctx, 103, "Выключить", ACTION_TORCH_OFF, null));

                    dispatchPost(ctx, nm, ID_TORCH, b, nb.build());
                    ACTIVE_IDS.put(ID_TORCH, Boolean.TRUE);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endTorchIsland(Context ctx) {
        endIsland(ctx, ID_TORCH, "CAR_STATE");
    }

    public static void showChargeIsland(final Context ctx, final int batteryPct, final boolean fastCharge) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_CHARGE));
                    String title = fastCharge ? "Быстрая зарядка" : "Зарядка";
                    String content = batteryPct >= 100 ? "Полностью заряжен" : ("Заряд батареи: " + batteryPct + "%");
                    String capText = batteryPct + "%";
                    int accent = fastCharge ? 0xFF10B981 : 0xFF22C55E;
                    Icon icon = makeGlyphIcon("⚡", accent);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            title,
                            content,
                            capText,
                            accent,
                            0xFF062016,
                            icon,
                            batteryPct,
                            ACTION_NOOP,
                            null,
                            true,
                            7200,
                            null
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle(title)
                            .setContentText(content)
                            .setOngoing(true)
                            .setAutoCancel(false)
                            .setOnlyAlertOnce(true)
                            .setColor(accent)
                            .setCategory(Notification.CATEGORY_STATUS)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 205, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_CHARGE, b, nb.build());
                    ACTIVE_IDS.put(ID_CHARGE, Boolean.TRUE);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endChargeIsland(Context ctx) {
        endIsland(ctx, ID_CHARGE, "CAR_STATE");
    }

    public static void showTwsIsland(final Context ctx, final String name, final int batteryPct) {
        if (ctx == null || name == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    String cleanName = name.trim();
                    if (cleanName.isEmpty()) cleanName = "Bluetooth";
                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_TWS));
                    String content = batteryPct >= 0 ? ("Подключено • Заряд " + batteryPct + "%") : "Подключено • Bluetooth";
                    String capText = batteryPct >= 0 ? (batteryPct + "%") : "BT";
                    Icon icon = makeGlyphIcon("♫", 0xFF38BDF8);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            cleanName,
                            content,
                            capText,
                            0xFF0284C7,
                            0xFF0C1929,
                            icon,
                            batteryPct,
                            ACTION_NOOP,
                            null,
                            false,
                            8,
                            null
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle(name)
                            .setContentText(content)
                            .setOngoing(false)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true)
                            .setColor(0xFF38BDF8)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 202, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_TWS, b, nb.build());
                    ACTIVE_IDS.put(ID_TWS, Boolean.TRUE);
                    scheduleEnd(ctx, ID_TWS, "CAR_STATE", 7500L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void showVolumeIsland(final Context ctx, final int pct) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_VOLUME));
                    String content = "Громкость медиа: " + pct + "%";
                    Icon icon = makeGlyphIcon("♪", 0xFFFFFFFF);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            "Громкость",
                            content,
                            pct + "%",
                            0x33FFFFFF,
                            0xFF141820,
                            icon,
                            pct,
                            ACTION_NOOP,
                            null,
                            false,
                            4,
                            null
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle("Громкость")
                            .setContentText(content)
                            .setProgress(100, pct, false)
                            .setOngoing(false)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true)
                            .setColor(0xFFFFFFFF)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 203, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_VOLUME, b, nb.build());
                    ACTIVE_IDS.put(ID_VOLUME, Boolean.TRUE);
                    scheduleEnd(ctx, ID_VOLUME, "CAR_STATE", 3200L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void showOtpIsland(final Context ctx, final String code) {
        if (ctx == null || code == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    Icon icon = makeGlyphIcon("#", 0xFF10B981);
                    ArrayList<BtnSpec> btns = new ArrayList<>();
                    btns.add(new BtnSpec("Копировать", 0xFF10B981, Color.WHITE,
                            makePendingBroadcast(ctx, 104, ACTION_COPY_OTP, code), true));

                    Bundle b = buildSuperXExtras(
                            ctx,
                            0,
                            "HEALTH_REGISTER",
                            "Код: " + code,
                            "Скопирован в буфер обмена",
                            code,
                            0xFF10B981,
                            0xFF062016,
                            icon,
                            -1,
                            ACTION_COPY_OTP,
                            code,
                            false,
                            18,
                            btns
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle("Код: " + code)
                            .setContentText("Скопирован в буфер обмена")
                            .setOngoing(false)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true)
                            .setColor(0xFF10B981)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 204, ACTION_COPY_OTP, code))
                            .addAction(makeAction(ctx, 104, "Копировать ещё раз", ACTION_COPY_OTP, code))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_OTP, b, nb.build());
                    ACTIVE_IDS.put(ID_OTP, Boolean.TRUE);
                    scheduleEnd(ctx, ID_OTP, "HEALTH_REGISTER", 12000L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void showClipboardIsland(final Context ctx, final String preview, final String kindBadge, final String openUrl) {
        if (ctx == null || preview == null || preview.isEmpty()) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    boolean isUrl = openUrl != null && (openUrl.startsWith("http://") || openUrl.startsWith("https://"));
                    boolean isTel = openUrl != null && openUrl.startsWith("tel:");
                    String title = isUrl ? "Ссылка скопирована" : (isTel ? "Номер скопирован" : "Буфер обмена");
                    String capText = (kindBadge != null && !kindBadge.isEmpty()) ? kindBadge : (isUrl ? "URL" : (isTel ? "Тел." : "Текст"));
                    int accent = isUrl ? 0xFF38BDF8 : (isTel ? 0xFF10B981 : 0xFFA78BFA);
                    int cardBg = isUrl ? 0xFF0C1929 : (isTel ? 0xFF062016 : 0xFF1B1429);
                    Icon icon = makeGlyphIcon(isUrl ? "↗" : (isTel ? "☎" : "⎘"), accent);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            Boolean.TRUE.equals(ACTIVE_IDS.get(ID_CLIPBOARD)) ? 1 : 0,
                            "CAR_STATE",
                            title,
                            preview,
                            capText,
                            accent,
                            cardBg,
                            icon,
                            -1,
                            ACTION_NOOP,
                            null,
                            false,
                            7,
                            null
                    );
                    if (openUrl != null && !openUrl.isEmpty()) {
                        b.putString("oib.clip_url", openUrl);
                    }

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle(title)
                            .setContentText(preview)
                            .setOngoing(false)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true)
                            .setColor(accent)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 206, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_CLIPBOARD, b, nb.build());
                    ACTIVE_IDS.put(ID_CLIPBOARD, Boolean.TRUE);
                    scheduleEnd(ctx, ID_CLIPBOARD, "CAR_STATE", 6500L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endClipboardIsland(Context ctx) {
        endIsland(ctx, ID_CLIPBOARD, "CAR_STATE");
    }

    public static void showDownloadIsland(final Context ctx, final String title, final int pct, final String subText) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    int clamped = Math.max(0, Math.min(100, pct));
                    boolean isDone = clamped >= 100;
                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_DOWNLOAD));
                    String cleanTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Загрузка файла";
                    String content = isDone
                            ? "Загрузка завершена"
                            : ((subText != null && !subText.trim().isEmpty()) ? subText.trim() : ("Загрузка • " + clamped + "%"));
                    int accent = isDone ? 0xFF10B981 : 0xFF3B82F6;
                    Icon icon = makeGlyphIcon(isDone ? "✓" : "↓", accent);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            cleanTitle,
                            content,
                            clamped + "%",
                            accent,
                            0xFF0C1829,
                            icon,
                            clamped,
                            ACTION_NOOP,
                            null,
                            !isDone,
                            isDone ? 3 : 20,
                            null
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle(cleanTitle)
                            .setContentText(content)
                            .setProgress(100, clamped, false)
                            .setOngoing(!isDone)
                            .setAutoCancel(isDone)
                            .setOnlyAlertOnce(true)
                            .setColor(accent)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 207, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_DOWNLOAD, b, nb.build());
                    ACTIVE_IDS.put(ID_DOWNLOAD, Boolean.TRUE);
                    scheduleEnd(ctx, ID_DOWNLOAD, "CAR_STATE", isDone ? 2500L : 14000L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endDownloadIsland(Context ctx) {
        endIsland(ctx, ID_DOWNLOAD, "CAR_STATE");
    }

    public static void showChargeWattIsland(final Context ctx, final int pct, final float watts, final int ma, final float tempC, final boolean fastCharge) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_CHARGE_WATT));
                    int clamped = Math.max(0, Math.min(100, pct));
                    String title = clamped >= 100 ? "Полностью заряжен"
                            : (watts >= 25f ? "FlashCharge" : (fastCharge ? "Быстрая зарядка" : "Зарядка"));
                    String content = watts >= 0.4f
                            ? String.format(java.util.Locale.US, "%.1f Вт • %d мА • %.1f°C • %d%%", watts, ma, tempC, clamped)
                            : String.format(java.util.Locale.US, "%d%% • %.1f°C", clamped, tempC);
                    String capText = (watts >= 1.0f && clamped < 100) ? (Math.round(watts) + " Вт") : (clamped + "%");
                    int accent = watts >= 25f ? 0xFF06B6D4 : (fastCharge ? 0xFF10B981 : 0xFF22C55E);
                    Icon icon = makeGlyphIcon("⚡", accent);

                    Bundle b = buildSuperXExtras(
                            ctx,
                            isUpdate ? 1 : 0,
                            "CAR_STATE",
                            title,
                            content,
                            capText,
                            accent,
                            0xFF062016,
                            icon,
                            clamped,
                            ACTION_NOOP,
                            null,
                            true,
                            7200,
                            null
                    );

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon)
                            .setLargeIcon(icon)
                            .setContentTitle(title)
                            .setContentText(content)
                            .setOngoing(true)
                            .setAutoCancel(false)
                            .setOnlyAlertOnce(true)
                            .setColor(accent)
                            .setCategory(Notification.CATEGORY_STATUS)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 208, ACTION_NOOP, null))
                            .addExtras(b);

                    dispatchPost(ctx, nm, ID_CHARGE_WATT, b, nb.build());
                    ACTIVE_IDS.put(ID_CHARGE_WATT, Boolean.TRUE);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endChargeWattIsland(Context ctx) {
        endIsland(ctx, ID_CHARGE_WATT, "CAR_STATE");
    }


    public static void showSuperXEventIsland(final Context ctx, final String title, final String subText, final String glyph, final int accent) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);
                    boolean isUpdate = Boolean.TRUE.equals(ACTIVE_IDS.get(ID_SUPERX_EVENT));
                    String cleanTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Событие";
                    String content = (subText != null && !subText.trim().isEmpty()) ? subText.trim() : cleanTitle;
                    String sym = (glyph != null && !glyph.isEmpty()) ? glyph : "★";
                    Icon icon = makeGlyphIcon(sym, accent);
                    Bundle b = buildSuperXExtras(ctx, isUpdate ? 1 : 0, "CAR_STATE", cleanTitle, content,
                            sym, accent, 0xFF0C1829, icon, -1, ACTION_NOOP, null, false, 12, null);
                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(icon).setLargeIcon(icon)
                            .setContentTitle(cleanTitle).setContentText(content)
                            .setOngoing(false).setAutoCancel(true).setOnlyAlertOnce(true)
                            .setColor(accent).setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setContentIntent(makePendingBroadcast(ctx, 209, ACTION_NOOP, null))
                            .addExtras(b);
                    dispatchPost(ctx, nm, ID_SUPERX_EVENT, b, nb.build());
                    ACTIVE_IDS.put(ID_SUPERX_EVENT, Boolean.TRUE);
                    scheduleEnd(ctx, ID_SUPERX_EVENT, "CAR_STATE", 9000L);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    public static void endIsland(final Context ctx, final int id, final String scene) {
        if (ctx == null) return;
        Handler h = getMainHandler();
        if (h == null) return;
        h.post(new Runnable() {
            @Override
            public void run() {
                Runnable pending = AUTO_END_TASKS.remove(id);
                if (pending != null) getMainHandler().removeCallbacks(pending);
                if (!Boolean.TRUE.equals(ACTIVE_IDS.remove(id))) {
                    try {
                        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                        if (nm != null) {
                            nm.cancel(TAG_SUPERX, id);
                            nm.cancel(id);
                        }
                    } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
                    return;
                }
                try {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    ensureChannel(nm);

                    Bundle b = new Bundle();
                    b.putBoolean(EXTRA_OIB_MARKER, true);
                    b.putString("SUPERX_VALUE", "true");
                    b.putInt("notification.superx.operation", 2);
                    b.putBoolean("notification.superx.showNotify", false);
                    b.putString("notification.superx.scene", scene);

                    Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID)
                            .setSmallIcon(makeGlyphIcon("•", 0xFF94A3B8))
                            .setContentTitle("")
                            .addExtras(b);
                    Notification endNotif = nb.build();
                    DirectSuperXInjector inj = directInjector;
                    if (inj != null) {
                        inj.injectRemove(id, endNotif);
                    }
                    nm.cancel(TAG_SUPERX, id);
                    nm.cancel(id);
                } catch (Throwable t) { Log.e("OIB_SUPERX", "Error: " + t); }
            }
        });
    }

    private static void scheduleEnd(final Context ctx, final int id, final String scene, long delayMs) {
        Handler h = getMainHandler();
        if (h == null) return;
        Runnable old = AUTO_END_TASKS.remove(id);
        if (old != null) h.removeCallbacks(old);
        Runnable task = new Runnable() {
            @Override
            public void run() {
                endIsland(ctx, id, scene);
            }
        };
        AUTO_END_TASKS.put(id, task);
        h.postDelayed(task, delayMs);
    }

    private static Bundle buildSuperXExtras(Context ctx, int op, String scene, String title, String content,
                                            String capsuleText, int bgColor, int cardBgColor, Icon icon, int progressPct,
                                            String clickAction, String clickExtra, boolean ongoing, int showTimeSec,
                                            ArrayList<BtnSpec> btns) {
        PendingIntent clickPi = makePendingBroadcast(ctx, 300 + op, clickAction, clickExtra);

        Bundle b = new Bundle();
        b.putBoolean(EXTRA_OIB_MARKER, true);
        b.putString("SUPERX_VALUE", "true");
        b.putInt("notification.superx.operation", op);
        b.putBoolean("notification.superx.showNotify", false);
        b.putBoolean("notification.superx.sound", false);
        b.putBoolean("notification.superx.dismissWhenKill", true);
        b.putBoolean("notification.superx.customSuperx", true);
        b.putInt("notification.superx.template", progressPct >= 0 ? 2 : 1);
        b.putString("notification.superx.scene", scene);
        b.putInt("notification.superx.displays", 0x111);
        b.putInt("notification.superx.cardBgColor", cardBgColor);
        b.putParcelable("notification.superx.clickResp", clickPi);

        // Base info (large expanded card header + progress)
        Bundle baseInfo = new Bundle();
        if (icon != null) baseInfo.putParcelable("notification.superx.baseInfos.icon", icon);
        baseInfo.putCharSequence("notification.superx.baseInfos.title", title);
        baseInfo.putCharSequence("notification.superx.baseInfos.content", content);
        baseInfo.putCharSequence("notification.superx.baseInfos.subText", capsuleText);
        baseInfo.putInt("notification.superx.baseInfos.subTextColor", Color.WHITE);
        baseInfo.putInt("notification.superx.baseInfos.subCapsuleBgColor", bgColor);
        if (progressPct >= 0) {
            int clamped = Math.max(0, Math.min(100, progressPct));
            baseInfo.putInt("notification.superx.baseInfos.subProgress", clamped);
            baseInfo.putInt("notification.superx.baseInfos.subProgressColor", bgColor);
            baseInfo.putInt("notification.superx.baseInfos.subProgressBgColor", 0x33FFFFFF);
            baseInfo.putInt("notification.superx.baseInfos.progressState", 1);
            baseInfo.putCharSequence("notification.superx.baseInfos.progressContent", clamped + "%");
        }
        b.putBundle("notification.superx.baseInfos", baseInfo);

        // Expanded card infos + native action buttons
        Bundle infos = new Bundle();
        infos.putCharSequence("notification.superx.infos.coreInfo", capsuleText);
        infos.putCharSequence("notification.superx.infos.describe", content);
        infos.putInt("notification.superx.infos.BgColor", cardBgColor);
        if (btns != null && !btns.isEmpty()) {
            ArrayList<String> texts = new ArrayList<>();
            ArrayList<PendingIntent> intents = new ArrayList<>();
            int[] bgCols = new int[btns.size()];
            int[] txtCols = new int[btns.size()];
            boolean[] autoCancels = new boolean[btns.size()];
            for (int i = 0; i < btns.size(); i++) {
                BtnSpec bs = btns.get(i);
                texts.add(bs.label);
                intents.add(bs.intent);
                bgCols[i] = bs.bgColor;
                txtCols[i] = bs.textColor;
                autoCancels[i] = bs.autoCancel;
            }
            infos.putInt("notification.superx.infos.btnType", 1);
            infos.putStringArrayList("notification.superx.infos.btnTextList", texts);
            infos.putParcelableArrayList("notification.superx.infos.btnClickRespList", intents);
            infos.putIntArray("notification.superx.infos.btnColorList", bgCols);
            infos.putIntArray("notification.superx.infos.btnTextColorList", txtCols);
            infos.putBooleanArray("notification.superx.infos.btnClickAutoCancelList", autoCancels);
        }
        b.putBundle("notification.superx.infos", infos);

        // Status bar capsule
        Bundle capsule = new Bundle();
        capsule.putInt("notification.superx.capsule.state", 1);
        capsule.putInt("notification.superx.capsule.bgColor", bgColor);
        capsule.putCharSequence("notification.superx.capsule.content", capsuleText);
        capsule.putInt("notification.superx.capsule.contentColor", Color.WHITE);
        capsule.putInt("notification.superx.capsule.showTime", showTimeSec);
        capsule.putBoolean("notification.superx.capsule.landingAutoHide", !ongoing);
        capsule.putParcelable("notification.superx.capsule.clickResp", clickPi);
        if (icon != null) capsule.putParcelable("notification.superx.capsule.icon", icon);
        b.putBundle("notification.superx.capsule", capsule);

        // Atomic Island (Exact OriginOS 7 island.superx.* schema from VivoMusicWidgetMix)
        int islandShowTime = ongoing ? -1 : showTimeSec;
        Bundle island = new Bundle();
        island.putInt("island.superx.leftTemplate", 1);
        island.putInt("island.superx.rightTemplate", progressPct >= 0 ? 2 : 4);
        island.putString("island.superx.scene", scene);
        island.putInt("island.superx.showTime", islandShowTime);
        island.putBoolean("island.superx.forceShow", false);
        island.putBoolean("island.superx.forceShowCard", false);
        island.putInt("island.superx.clickType", 1);

        Bundle leftInfo = new Bundle();
        if (icon != null) {
            leftInfo.putParcelable("island.superx.leftInfo.icon", icon);
            leftInfo.putParcelable("icon", icon);
        }
        leftInfo.putCharSequence("island.superx.leftInfo.text", title);
        leftInfo.putCharSequence("text", title);
        leftInfo.putInt("island.superx.leftInfo.textColor", Color.WHITE);
        leftInfo.putInt("textColor", Color.WHITE);
        island.putBundle("island.superx.leftInfo", leftInfo);

        Bundle rightInfo = new Bundle();
        rightInfo.putCharSequence("island.superx.rightInfo.text", capsuleText);
        rightInfo.putCharSequence("text", capsuleText);
        rightInfo.putInt("island.superx.rightInfo.textColor", Color.WHITE);
        rightInfo.putInt("textColor", Color.WHITE);
        rightInfo.putInt("island.superx.rightInfo.bgColor", bgColor);
        rightInfo.putInt("bgColor", bgColor);
        if (progressPct >= 0) {
            int clamped = Math.max(0, Math.min(100, progressPct));
            rightInfo.putInt("island.superx.rightInfo.progress", clamped);
            rightInfo.putInt("progress", clamped);
            rightInfo.putInt("island.superx.rightInfo.progressColor", bgColor);
            rightInfo.putInt("progressColor", bgColor);
            rightInfo.putInt("island.superx.rightInfo.progressBgColor", 0x33FFFFFF);
            rightInfo.putInt("progressBgColor", 0x33FFFFFF);
            rightInfo.putInt("island.superx.rightInfo.progressState", 1);
            rightInfo.putInt("progressState", 1);
        }
        island.putBundle("island.superx.rightInfo", rightInfo);
        b.putBundle("notification.superx.island", island);

        if (progressPct >= 0) {
            Bundle prog = new Bundle();
            prog.putInt("notification.superx.progress.value", Math.max(0, Math.min(100, progressPct)));
            prog.putInt("notification.superx.progress.color", bgColor);
            b.putBundle("notification.superx.progress", prog);
        }
        return b;
    }

    private static PendingIntent makePendingBroadcast(Context ctx, int reqCode, String action, String extraStr) {
        Intent i = new Intent(action != null ? action : ACTION_NOOP);
        i.setPackage(ctx.getPackageName());
        if (extraStr != null) i.putExtra("data", extraStr);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, reqCode, i, flags);
    }

    private static Notification.Action makeAction(Context ctx, int reqCode, String label, String action, String extraStr) {
        PendingIntent pi = makePendingBroadcast(ctx, reqCode, action, extraStr);
        return new Notification.Action.Builder((Icon) null, label, pi).build();
    }

    private static Icon makeGlyphIcon(String glyph, int accent) {
        final int S = 96;
        Bitmap bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.FILL);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setColor(Color.WHITE);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);

        if ("☀".equals(glyph) || "torch".equals(glyph)) {
            stroke.setStrokeWidth(5.5f);
            c.drawLine(48f, 12f, 48f, 22f, stroke);
            c.drawLine(30f, 17f, 36f, 24f, stroke);
            c.drawLine(66f, 17f, 60f, 24f, stroke);
            android.graphics.Path head = new android.graphics.Path();
            head.moveTo(31f, 30f);
            head.lineTo(65f, 30f);
            head.lineTo(57f, 47f);
            head.lineTo(39f, 47f);
            head.close();
            c.drawPath(head, p);
            c.drawRoundRect(new RectF(39f, 45f, 57f, 82f), 7f, 7f, p);
            Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
            cut.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            c.drawCircle(48f, 59f, 4.0f, cut);
        } else if ("⚡".equals(glyph) || "charge".equals(glyph)) {
            android.graphics.Path bolt = new android.graphics.Path();
            bolt.moveTo(55f, 12f);
            bolt.lineTo(27f, 52f);
            bolt.lineTo(46f, 52f);
            bolt.lineTo(40f, 84f);
            bolt.lineTo(69f, 44f);
            bolt.lineTo(50f, 44f);
            bolt.close();
            c.drawPath(bolt, p);
        } else if ("♫".equals(glyph) || "tws".equals(glyph)) {
            stroke.setStrokeWidth(7.5f);
            c.drawArc(new RectF(18f, 18f, 78f, 78f), 180f, 180f, false, stroke);
            c.drawRoundRect(new RectF(15f, 46f, 31f, 76f), 8f, 8f, p);
            c.drawRoundRect(new RectF(65f, 46f, 81f, 76f), 8f, 8f, p);
        } else if ("♪".equals(glyph) || "vol".equals(glyph)) {
            android.graphics.Path spk = new android.graphics.Path();
            spk.moveTo(18f, 38f);
            spk.lineTo(32f, 38f);
            spk.lineTo(50f, 22f);
            spk.lineTo(50f, 74f);
            spk.lineTo(32f, 58f);
            spk.lineTo(18f, 58f);
            spk.close();
            c.drawPath(spk, p);
            stroke.setStrokeWidth(5.8f);
            c.drawArc(new RectF(46f, 33f, 66f, 63f), -50f, 100f, false, stroke);
            c.drawArc(new RectF(50f, 21f, 80f, 75f), -52f, 104f, false, stroke);
        } else if ("#".equals(glyph) || "otp".equals(glyph)) {
            stroke.setStrokeWidth(7f);
            c.drawArc(new RectF(32f, 16f, 64f, 48f), 180f, 180f, false, stroke);
            c.drawLine(32f, 32f, 32f, 43f, stroke);
            c.drawLine(64f, 32f, 64f, 43f, stroke);
            c.drawRoundRect(new RectF(23f, 42f, 73f, 79f), 10f, 10f, p);
            Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
            cut.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            c.drawCircle(48f, 57f, 5f, cut);
            c.drawRoundRect(new RectF(45.5f, 58f, 50.5f, 70f), 2.5f, 2.5f, cut);
        } else {
            c.drawCircle(48f, 48f, 18f, p);
        }
        return Icon.createWithBitmap(bmp);
    }
}
