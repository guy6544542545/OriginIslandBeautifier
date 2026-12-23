package com.custom.originislandbeautifier;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

public final class NeOrbitHooks {

    private static final String TAG = "OIB_NEORBIT";

    private static final Set<String> EXTRA_PLAYERS = new HashSet<>(Arrays.asList(
            "ru.yandex.music", "com.spotify.music", "com.vkontakte.android", "com.vk.music",
            "com.google.android.apps.youtube.music", "com.apple.android.music",
            "com.soundcloud.android", "deezer.android.app", "com.aspiro.tidal",
            "com.maxmpz.audioplayer", "com.aimp.player", "org.videolan.vlc",
            "com.plexapp.android", "com.bandcamp.android", "com.zvuk.android",
            "ru.mts.music.android", "com.kugou.viper"
    ));

    private static final Set<String> TAXI_DELIVERY_PKGS = new HashSet<>(Arrays.asList(
            "ru.yandex.taxi", "com.ubercab", "ru.yandex.eda", "ru.deliveryclub",
            "com.samokat.app", "ru.ozon.app.android", "com.wildberries.ru",
            "ru.sbermarket.client", "com.didi.passenger", "com.grabtaxi.passenger"
    ));

    private static final Set<String> VOIP_CALL_PKGS = new HashSet<>(Arrays.asList(
            "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
            "com.whatsapp", "com.whatsapp.w4b", "com.discord", "com.vkontakte.android",
            "us.zoom.videomeetings", "com.google.android.apps.tachyon", "com.viber.voip"
    ));

    private static final WeakHashMap<Object, Runnable> sClockTickers = new WeakHashMap<>();
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static boolean sPowerMenuHooked = false;
    private static boolean sSuperXHooked = false;
    private static boolean sShadeBlurHooked = false;
    private static boolean sLauncherGlassHooked = false;
    private static volatile boolean sLastClockSecOn = false;
    private static volatile String sLastSuperXSig = "";
    private static volatile long sLastSuperXMs = 0L;
    private static final int TAG_GLASS_BOUND = 0x7F0A5099;

    private NeOrbitHooks() {}

    public static void installStatusBarClock(ClassLoader cl) {
        try {
            Class<?> clockCls = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.policy.Clock", cl);
            if (clockCls == null) return;

            XposedBridge.hookAllMethods(clockCls, "getSmallTime", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.clockSeconds) return;
                    try {
                        View v = (View) param.thisObject;
                        boolean is24 = DateFormat.is24HourFormat(v.getContext());
                        SimpleDateFormat sdf = new SimpleDateFormat(is24 ? "HH:mm:ss" : "h:mm:ss", Locale.getDefault());
                        param.setResult(sdf.format(new Date()));
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(clockCls, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    startClockTicker(param.thisObject);
                }
            });

            XposedBridge.hookAllMethods(clockCls, "onDetachedFromWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    stopClockTicker(param.thisObject);
                }
            });
            Log.i(TAG, "StatusBarClockHook installed");
        } catch (Throwable t) {
            Log.w(TAG, "StatusBarClockHook err: " + t);
        }
    }

    private static void startClockTicker(final Object clock) {
        if (clock == null) return;
        synchronized (sClockTickers) {
            if (sClockTickers.containsKey(clock)) return;
            final Runnable r = new Runnable() {
                @Override
                public void run() {
                    synchronized (sClockTickers) {
                        if (!sClockTickers.containsKey(clock)) return;
                    }
                    try {
                        if (clock instanceof View && ((View) clock).isAttachedToWindow()) {
                            boolean wantSec = HookPrefs.clockSeconds;
                            if (wantSec || sLastClockSecOn) {
                                sLastClockSecOn = wantSec;
                                XposedHelpers.callMethod(clock, "updateClock");
                            }
                            sMainHandler.postDelayed(this, 1000L);
                        } else {
                            stopClockTicker(clock);
                        }
                    } catch (Throwable ignored) {
                        stopClockTicker(clock);
                    }
                }
            };
            sClockTickers.put(clock, r);
            sMainHandler.postDelayed(r, 1000L);
        }
    }

    private static void stopClockTicker(Object clock) {
        if (clock == null) return;
        synchronized (sClockTickers) {
            Runnable r = sClockTickers.remove(clock);
            if (r != null) sMainHandler.removeCallbacks(r);
        }
    }

    public static void installShadeBlur() {
        if (sShadeBlurHooked) return;
        sShadeBlurHooked = true;
        try {
            XposedBridge.hookAllMethods(View.class, "setMaterialBlurRadius", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.shadeBlurEnabled) return;
                    if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
                    float scale = Math.max(0.2f, Math.min(3.0f, HookPrefs.shadeBlurRadiusPct / 100f));
                    Object arg = param.args[0];
                    if (arg instanceof Float) {
                        float orig = (Float) arg;
                        if (orig > 0f) param.args[0] = Math.max(1f, orig * scale);
                    } else if (arg instanceof Integer) {
                        int orig = (Integer) arg;
                        if (orig > 0) param.args[0] = Math.max(1, Math.round(orig * scale));
                    }
                }
            });
            Log.i(TAG, "ShadeBlurHook installed");
        } catch (Throwable t) {
            Log.w(TAG, "ShadeBlurHook err: " + t);
        }
    }

    public static void installPowerMenu(ClassLoader cl) {
        if (cl == null) return;
        Class<?> dlgCls = XposedHelpers.findClassIfExists(
                "com.vivo.systemuiplugin.systemui.statusbar.globalactions.VivoShutdownActionDialog", cl);
        if (dlgCls != null) hookPowerDialogClass(dlgCls);
    }

    public static void hookPowerDialogClass(Class<?> dlgCls) {
        if (sPowerMenuHooked || dlgCls == null) return;
        sPowerMenuHooked = true;
        try {
            XposedBridge.hookAllMethods(dlgCls, "enterAnimator", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.powerHideSos && !HookPrefs.powerSystemUiSlider) return;
                    try {
                        if (HookPrefs.powerHideSos) {
                            View sos = findViewByFieldOrId(param.thisObject, "vivo_sos_view_root");
                            if (sos != null) sos.setVisibility(View.GONE);
                        }
                        if (HookPrefs.powerSystemUiSlider) {
                            try { XposedHelpers.setBooleanField(param.thisObject, "mShowUpdate", true); } catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(dlgCls, "initDialogView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.powerHideSos && !HookPrefs.powerSystemUiSlider) return;
                    try {
                        if (HookPrefs.powerHideSos) {
                            View sos = findViewByFieldOrId(param.thisObject, "vivo_sos_view_root");
                            if (sos != null) sos.setVisibility(View.GONE);
                        }
                        if (HookPrefs.powerSystemUiSlider) {
                            try {
                                Object desc = XposedHelpers.getObjectField(param.thisObject, "mUpdateDesc");
                                if (desc instanceof TextView) ((TextView) desc).setText("SystemUI");
                            } catch (Throwable ignored) {}
                            try {
                                Object img = XposedHelpers.getObjectField(param.thisObject, "mUpdateImageView");
                                if (img instanceof ImageView) ((ImageView) img).setColorFilter(0xFF00E5FF, PorterDuff.Mode.SRC_ATOP);
                            } catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.hookAllMethods(dlgCls, "updateAndShutdown", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.powerSystemUiSlider) return;
                    param.setResult(null);
                    try { XposedHelpers.callMethod(param.thisObject, "dismiss"); } catch (Throwable ignored) {}
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) {}
                        }
                    }).start();
                }
            });
            Log.i(TAG, "PowerMenuHook installed");
        } catch (Throwable t) {
            Log.w(TAG, "PowerMenuHook err: " + t);
        }
    }

    private static View findViewByFieldOrId(Object dialogObj, String idName) {
        try {
            View root = null;
            try {
                Object w = XposedHelpers.callMethod(dialogObj, "getWindow");
                if (w != null) root = (View) XposedHelpers.callMethod(w, "getDecorView");
            } catch (Throwable ignored) {}
            if (root != null) {
                Context ctx = root.getContext();
                int id = ctx.getResources().getIdentifier(idName, "id", ctx.getPackageName());
                if (id == 0) id = ctx.getResources().getIdentifier(idName, "id", "com.vivo.systemuiplugin");
                if (id != 0) return root.findViewById(id);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static void installLauncherLiveGlass(ClassLoader cl) {
        if (sLauncherGlassHooked) return;
        sLauncherGlassHooked = true;
        try {
            XposedBridge.hookAllMethods(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.launcherDockGlass && !HookPrefs.launcherWidgetGlass) return;
                    View v = (View) param.thisObject;
                    Context ctx = v.getContext();
                    if (ctx == null) return;
                    HookPrefs.ensureInit(ctx);
                    if (HookPrefs.launcherDockGlass && v instanceof ViewGroup) {
                        try {
                            int id = v.getId();
                            if (id != View.NO_ID) {
                                String entry = v.getResources().getResourceEntryName(id);
                                if ("hotseat_background".equals(entry)) {
                                    applyLauncherGlass(v, ctx);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });

            Class<?> hostCls = XposedHelpers.findClassIfExists("android.appwidget.AppWidgetHostView", cl);
            if (hostCls != null) {
                XposedBridge.hookAllMethods(hostCls, "updateAppWidget", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!HookPrefs.launcherWidgetGlass) return;
                        View host = (View) param.thisObject;
                        Context ctx = host.getContext();
                        if (ctx == null) return;
                        HookPrefs.ensureInit(ctx);
                        applyWidgetGlass(host, ctx);
                    }
                });
            }
            Log.i(TAG, "LauncherLiveGlassHook installed");
        } catch (Throwable t) {
            Log.w(TAG, "LauncherLiveGlassHook err: " + t);
        }
    }

    private static void applyLauncherGlass(final View v, Context ctx) {
        final OriginGlassHelper spec = OriginGlassHelper.build(ctx, HookPrefs.launcherGlassStyle);
        if (spec == null) return;
        float disp = (HookPrefs.lgDispersion > 5) ? (HookPrefs.lgDispersion / 100f) : 0f;
        OriginGlassHelper.applyToLauncherView(v, spec, disp);
        if (Boolean.TRUE.equals(v.getTag(TAG_GLASS_BOUND))) return;
        v.setTag(TAG_GLASS_BOUND, Boolean.TRUE);
        v.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                    OriginGlassHelper.updateViewGeometry(view, spec, null, -1f);
                }
            }
        });
    }

    private static void applyWidgetGlass(View host, Context ctx) {
        try {
            Object info = XposedHelpers.callMethod(host, "getAppWidgetInfo");
            if (info != null) {
                Object prov = XposedHelpers.getObjectField(info, "provider");
                if (prov != null && prov.toString().contains("originislandbeautifier")) return;
            }
        } catch (Throwable ignored) {}
        try { host.setForceDarkAllowed(false); } catch (Throwable ignored) {}
        OriginGlassHelper spec = OriginGlassHelper.build(ctx, HookPrefs.launcherGlassStyle);
        if (spec == null) return;
        float disp = (HookPrefs.lgDispersion > 5) ? (HookPrefs.lgDispersion / 100f) : 0f;
        OriginGlassHelper.applyToLauncherView(host, spec, disp);
        if (host instanceof ViewGroup && ((ViewGroup) host).getChildCount() > 0) {
            View child = ((ViewGroup) host).getChildAt(0);
            Drawable bg = child.getBackground();
            if (bg != null) {
                try { bg.mutate().setAlpha(0); } catch (Throwable ignored) {}
            }
        }
    }

    public static void installMusicUnlockAndLikes(final ClassLoader cl) {
        try {
            Class<?> listUtils = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.MusicListUtils", cl);
            if (listUtils != null) {
                for (java.lang.reflect.Method m : listUtils.getDeclaredMethods()) {
                    if (m.getReturnType() == boolean.class && m.getParameterTypes().length == 1
                            && m.getParameterTypes()[0] == String.class) {
                        String mName = m.getName().toLowerCase(Locale.ROOT);
                        if (mName.contains("black") || mName.contains("block") || mName.contains("forbid")) continue;
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!HookPrefs.musicUnlockAll) return;
                                String pkg = (String) param.args[0];
                                if (pkg != null && EXTRA_PLAYERS.contains(pkg)) {
                                    param.setResult(Boolean.TRUE);
                                }
                            }
                        });
                    }
                }
            }

            Class<?> h1Cls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.h1", cl);
            if (h1Cls == null) h1Cls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.b1", cl);
            if (h1Cls != null) {
                XposedBridge.hookAllMethods(h1Cls, "a", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!HookPrefs.yandexLikeSync) return;
                        if (param.args.length >= 1 && param.args[0] instanceof String
                                && param.getResult() instanceof Integer) {
                            String pkg = (String) param.args[0];
                            if ("ru.yandex.music".equals(pkg) || "com.spotify.music".equals(pkg)) {
                                param.setResult(((Integer) param.getResult()) | 256 | 128);
                            }
                        }
                    }
                });
            }

            String[] panelCandidates = new String[]{
                    "com.vivo.musicwidgetmix.view.MusicControlPanelView",
                    "com.vivo.musicwidgetmix.view.steep.MusicControlPanelView",
                    "com.vivo.musicwidgetmix.view.steep.cardview.MusicControlPanelView"
            };
            for (String clsName : panelCandidates) {
                Class<?> panelCls = XposedHelpers.findClassIfExists(clsName, cl);
                if (panelCls == null) continue;

                XposedBridge.hookAllMethods(panelCls, "isFavoriteEnable", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!HookPrefs.yandexLikeSync) return;
                        String pkg = getActiveMediaPackage(param.thisObject);
                        if ("ru.yandex.music".equals(pkg) || "com.spotify.music".equals(pkg)) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });

                XposedBridge.hookAllMethods(panelCls, "onFavoriteItemClick", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!HookPrefs.yandexLikeSync) return;
                        Context ctx = getViewContext(param.thisObject);
                        if (ctx == null) return;
                        MediaController mc = findControllerForPkg(ctx, "ru.yandex.music", "com.spotify.music");
                        if (mc != null && triggerCustomFavoriteAction(mc)) {
                            param.setResult(null);
                        }
                    }
                });

                XposedBridge.hookAllMethods(panelCls, "onListIconClicked", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!HookPrefs.yandexLikeSync) return;
                        Context ctx = getViewContext(param.thisObject);
                        if (ctx == null) return;
                        MediaController mc = findControllerForPkg(ctx, "ru.yandex.music", "com.spotify.music");
                        if (mc == null) return;
                        try {
                            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(mc.getPackageName());
                            if (launch != null) {
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                ctx.startActivity(launch);
                                param.setResult(null);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
            Log.i(TAG, "MusicUnlockAndLikes installed");
        } catch (Throwable t) {
            Log.w(TAG, "MusicUnlockAndLikes err: " + t);
        }
    }

    private static Context getViewContext(Object obj) {
        return (obj instanceof View) ? ((View) obj).getContext() : null;
    }

    private static String getActiveMediaPackage(Object panelObj) {
        Context ctx = getViewContext(panelObj);
        if (ctx == null) return null;
        MediaController mc = findControllerForPkg(ctx, "ru.yandex.music", "com.spotify.music");
        return (mc != null) ? mc.getPackageName() : null;
    }

    private static MediaController findControllerForPkg(Context ctx, String... pkgs) {
        try {
            MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            List<MediaController> list = msm.getActiveSessions(null);
            if (list == null) return null;
            for (MediaController mc : list) {
                if (mc == null) continue;
                String p = mc.getPackageName();
                for (String target : pkgs) {
                    if (target.equals(p)) return mc;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean triggerCustomFavoriteAction(MediaController mc) {
        try {
            android.media.session.PlaybackState st = mc.getPlaybackState();
            if (st != null && st.getCustomActions() != null) {
                for (android.media.session.PlaybackState.CustomAction ca : st.getCustomActions()) {
                    String act = (ca.getAction() != null) ? ca.getAction().toLowerCase(Locale.ROOT) : "";
                    String nm = (ca.getName() != null) ? ca.getName().toString().toLowerCase(Locale.ROOT) : "";
                    if (act.contains("like") || act.contains("fav") || act.contains("heart") || act.contains("love")
                            || nm.contains("нрав") || nm.contains("like") || nm.contains("fav")) {
                        mc.getTransportControls().sendCustomAction(ca, ca.getExtras());
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static void installSuperXEvents(ClassLoader cl) {
        if (cl == null) return;
        Class<?> listenerCls = XposedHelpers.findClassIfExists(
                "com.vivo.systemuiplugin.systemui.statusbar.notification.PluginNotificationListenerImpl", cl);
        if (listenerCls != null) hookSuperXListenerClass(listenerCls);
    }

    public static void hookSuperXListenerClass(Class<?> listenerCls) {
        if (sSuperXHooked || listenerCls == null) return;
        sSuperXHooked = true;
        try {
            XposedBridge.hookAllMethods(listenerCls, "onNotificationPosted", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!HookPrefs.superxTimers && !HookPrefs.superxCalls && !HookPrefs.superxTaxi) return;
                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof StatusBarNotification)) return;
                    StatusBarNotification sbn = (StatusBarNotification) param.args[0];
                    Notification n = sbn.getNotification();
                    if (n == null || n.extras == null) return;
                    if (n.extras.containsKey("notification.superx.island")) return;

                    String pkg = sbn.getPackageName();
                    if (pkg == null) return;
                    String title = charSeq(n.extras.getCharSequence(Notification.EXTRA_TITLE));
                    String text = charSeq(n.extras.getCharSequence(Notification.EXTRA_TEXT));

                    boolean isTimer = HookPrefs.superxTimers
                            && (pkg.contains("deskclock") || pkg.contains("clock") || pkg.contains("timer"))
                            && (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
                                || Notification.CATEGORY_ALARM.equals(n.category)
                                || title.toLowerCase(Locale.ROOT).contains("таймер")
                                || title.toLowerCase(Locale.ROOT).contains("секундомер")
                                || title.toLowerCase(Locale.ROOT).contains("timer"));

                    boolean isVoip = HookPrefs.superxCalls
                            && (Notification.CATEGORY_CALL.equals(n.category)
                                || (VOIP_CALL_PKGS.contains(pkg)
                                    && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                                    && (title.toLowerCase(Locale.ROOT).contains("звон")
                                        || text.toLowerCase(Locale.ROOT).contains("звон")
                                        || text.toLowerCase(Locale.ROOT).contains("call"))));

                    boolean isTaxi = HookPrefs.superxTaxi
                            && TAXI_DELIVERY_PKGS.contains(pkg)
                            && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;

                    if (isTimer || isVoip || isTaxi) {
                        String label = !title.isEmpty() ? title : (!text.isEmpty() ? text : pkg);
                        String sub = !text.isEmpty() ? text : (isTimer ? "Таймер" : (isVoip ? "Звонок" : "В пути"));
                        long nowMs = android.os.SystemClock.uptimeMillis();
                        String sxSig = sbn.getKey() + "|" + label + "|" + sub;
                        if (sxSig.equals(sLastSuperXSig) || (nowMs - sLastSuperXMs) < 2000L) return;
                        sLastSuperXSig = sxSig;
                        sLastSuperXMs = nowMs;
                        int accent = isTimer ? 0xFFF59E0B : (isVoip ? 0xFF22C55E : 0xFF38BDF8);
                        try {
                            Context ctx = (Context) XposedHelpers.callStaticMethod(
                                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
                            if (ctx != null) {
                                String glyph = isTimer ? "⏱" : (isVoip ? "📞" : "🚕");
                                NativeIslandHelper.showSuperXEventIsland(ctx, label, sub, glyph, accent);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
            Log.i(TAG, "SuperXEventsHook installed");
        } catch (Throwable t) {
            Log.w(TAG, "SuperXEventsHook err: " + t);
        }
    }

    private static String charSeq(CharSequence cs) {
        return cs != null ? cs.toString() : "";
    }
}
