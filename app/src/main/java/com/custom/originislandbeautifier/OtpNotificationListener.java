package com.custom.originislandbeautifier;

import android.app.Notification;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class OtpNotificationListener extends NotificationListenerService {
    private static final String ACTION_SHOW_OTP = "com.custom.originislandbeautifier.ACTION_SHOW_OTP";
    private static final Pattern KW_PAT = Pattern.compile(
            "(?i)(?:код|code|otp|pin|парол|подтвержд|verif|sms|login|вход)[^0-9]{0,45}(\\d{4,8})");
    private static final Pattern NUM_PAT = Pattern.compile("\\b(\\d{4,6})\\b");
    private String lastCode = "";
    private long lastTs = 0L;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        try {
            SharedPreferences sp = getSharedPreferences(PrefsConfig.PREFS_NAME, MODE_PRIVATE);
            if (!sp.getBoolean(PrefsConfig.KEY_OTP_COPY, false)) return;
            String pkg = sbn.getPackageName();
            if ("com.vivo.systemuiplugin".equals(pkg) || getPackageName().equals(pkg)) return;
            Notification n = sbn.getNotification();
            if (n == null || n.extras == null) return;
            Bundle ex = n.extras;
            StringBuilder sb = new StringBuilder();
            CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (title != null) sb.append(title).append(' ');
            if (text != null) sb.append(text).append(' ');
            if (big != null) sb.append(big).append(' ');
            try {
                Parcelable[] msgs = ex.getParcelableArray("android.messages");
                if (msgs != null) {
                    for (Parcelable mp : msgs) {
                        if (mp instanceof Bundle) {
                            CharSequence mt = ((Bundle) mp).getCharSequence("text");
                            if (mt != null) sb.append(mt).append(' ');
                        }
                    }
                }
            } catch (Throwable ignored) {}
            String body = sb.toString().trim();
            if (body.length() < 4) return;
            String code = null;
            Matcher m = KW_PAT.matcher(body);
            if (m.find()) {
                code = m.group(1);
            } else {
                String tl = title != null ? title.toString().toLowerCase() : "";
                String bl = body.toLowerCase();
                if (bl.contains("sms") || bl.contains("банк") || tl.contains("telegram")) {
                    Matcher m2 = NUM_PAT.matcher(body);
                    if (m2.find()) code = m2.group(1);
                }
            }
            if (code == null) return;
            long now = System.currentTimeMillis();
            if (code.equals(lastCode) && (now - lastTs) < 10000L) return;
            lastCode = code;
            lastTs = now;
            Log.i("OIB_SUPERX", "OtpListener caught code=" + code + " pkg=" + pkg);
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("OTP", code));
            } catch (Throwable ignored) {}
            Intent i = new Intent(ACTION_SHOW_OTP);
            i.setPackage("com.vivo.systemuiplugin");
            i.putExtra("otp_code", code);
            sendBroadcast(i);
        } catch (Throwable t) {
            Log.e("OIB_SUPERX", "OtpListener err: " + t);
        }
    }
}
