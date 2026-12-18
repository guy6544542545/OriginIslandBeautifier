package com.custom.originislandbeautifier;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Applies all Origin Island visual effects, cover animations, wavy seekbar,
 * gestures, and working Playlist overlay (excluding karaoke/lyrics) to:
 *  - Notification Center / Lockscreen media card (com.android.systemui)
 *  - Expanded Origin Player card (com.vivo.musicwidgetmix)
 */
public final class MediaCardBeautifier {
    private static final String TAG = "[OIB_MEDIA_CARD] ";
    private static final String OVERLAY_TAG = "oib_card_beautified_v1";
    private static final String PLAYLIST_OVERLAY_TAG = "oib_card_playlist_overlay";

    private static final Set<View> attachedCards = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private static final Set<String> hookedCustomSeekClasses = Collections.synchronizedSet(new HashSet<String>());
    private static volatile boolean wmHookInstalled = false;

    public static void installWindowWatcher(final ClassLoader cl, final String pkgName, final XC_MethodHook seekDrawHook) {
        if (wmHookInstalled) return;
        wmHookInstalled = true;
        try {
            Class<?> wmiCls = XposedHelpers.findClassIfExists("android.view.WindowManagerImpl", cl);
            if (wmiCls != null) {
                XposedBridge.hookAllMethods(wmiCls, "addView", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof ViewGroup)) return;
                            final ViewGroup root = (ViewGroup) param.args[0];
                            if ("com.vivo.musicwidgetmix".equals(pkgName)) {
                                root.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        scanAndAttachMixRoot(root, seekDrawHook);
                                    }
                                }, 80L);
                                root.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        scanAndAttachMixRoot(root, seekDrawHook);
                                    }
                                }, 320L);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "wm hook err: " + t);
        }
    }

    public static void attachFromSeekBar(View seekBar, XC_MethodHook seekDrawHook) {
        if (seekBar == null) return;
        ViewGroup card = findMediaCardAncestor(seekBar);
        if (card != null) {
            attachToCard(card, false, seekDrawHook);
        }
    }

    public static void scanAndAttachMixRoot(ViewGroup root, XC_MethodHook seekDrawHook) {
        if (root == null) return;
        try {
            HookPrefs.ensureInit(root.getContext());
            ViewGroup card = findMixCardInTree(root);
            if (card == null) card = root;
            attachToCard(card, true, seekDrawHook);
            hookAnySeekBarsInTree(card, seekDrawHook);
            enhancePlaylistButton(card);
        } catch (Throwable ignored) {}
    }

    public static void attachToMixPanel(ViewGroup panel, XC_MethodHook seekDrawHook) {
        if (panel == null) return;
        try {
            HookPrefs.ensureInit(panel.getContext());
            attachToCard(panel, true, seekDrawHook);
            hookAnySeekBarsInTree(panel, seekDrawHook);
            enhancePlaylistButton(panel);
        } catch (Throwable ignored) {}
    }

    private static ViewGroup findMixCardInTree(View v) {
        if (!(v instanceof ViewGroup)) return null;
        String cn = v.getClass().getName().toLowerCase(Locale.ROOT);
        if (cn.contains("musicplaypanel") || cn.contains("steepmusiccard") || cn.contains("musiccard")) {
            return (ViewGroup) v;
        }
        ViewGroup vg = (ViewGroup) v;
        for (int i = 0; i < vg.getChildCount(); i++) {
            ViewGroup found = findMixCardInTree(vg.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private static ViewGroup findMediaCardAncestor(View seekBar) {
        float d = seekBar.getResources().getDisplayMetrics().density;
        ViewGroup best = null;
        ViewParent p = seekBar.getParent();
        int depth = 0;
        while (p instanceof ViewGroup && depth++ < 14) {
            ViewGroup vg = (ViewGroup) p;
            String cn = vg.getClass().getName().toLowerCase(Locale.ROOT);
            if (cn.contains("dynamiccapsulecontainer") || cn.contains("capsulecontentview")) {
                return null; // Island is handled by XposedEntry directly
            }
            int w = vg.getWidth();
            int h = vg.getHeight();
            if (w >= 240f * d && h >= 100f * d && h <= 620f * d) {
                boolean nameHit = cn.contains("media") || cn.contains("music") || cn.contains("card") || cn.contains("player");
                if (vg.getBackground() != null || vg.getClipToOutline() || nameHit) {
                    best = vg;
                    if (nameHit && h >= 115f * d) break;
                }
            }
            p = vg.getParent();
        }
        return best;
    }

    private static void attachToCard(final ViewGroup card, final boolean isBigMixCard, final XC_MethodHook seekDrawHook) {
        if (card == null) return;
        if (attachedCards.contains(card)) {
            if (isBigMixCard) {
                hookAnySeekBarsInTree(card, seekDrawHook);
                enhancePlaylistButton(card);
            }
            applyTextEffects(card);
            return;
        }
        attachedCards.add(card);
        XposedBridge.log(TAG + "Attached to " + card.getClass().getName()
                + " big=" + isBigMixCard + " size=" + card.getWidth() + "x" + card.getHeight());

        try {
            XposedEntry.ensureVisualizerRunning();
        } catch (Throwable ignored) {}

        final CardOverlayDrawable overlay = new CardOverlayDrawable(card, isBigMixCard);
        card.getOverlay().add(overlay);

        card.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int orr, int ob) {
                overlay.setBounds(0, 0, Math.max(0, r - l), Math.max(0, b - t));
                if (isBigMixCard) {
                    hookAnySeekBarsInTree(card, seekDrawHook);
                    enhancePlaylistButton(card);
                }
                applyTextEffects(card);
                attachCoverRingIfSquare(card, isBigMixCard);
            }
        });
        if (card.getWidth() > 0 && card.getHeight() > 0) {
            overlay.setBounds(0, 0, card.getWidth(), card.getHeight());
        }

        applyTextEffects(card);
        attachCoverRingIfSquare(card, isBigMixCard);
        attachGestures(card);
        if (isBigMixCard) {
            hookAnySeekBarsInTree(card, seekDrawHook);
            enhancePlaylistButton(card);
        }
    }

    /**
     * Finds any seekbar / progress bar inside a card (including custom Vivo views
     * whose onDraw is declared on a superclass) and hooks its drawing method.
     */
    public static void hookAnySeekBarsInTree(View v, XC_MethodHook seekDrawHook) {
        if (v == null || seekDrawHook == null) return;
        try {
            String cn = v.getClass().getName().toLowerCase(Locale.ROOT);
            if (cn.contains("volume") || cn.contains("bright")) return;

            float d = v.getResources().getDisplayMetrics().density;
            int w = v.getWidth();
            int h = v.getHeight();
            boolean isTextOrImg = (v instanceof TextView) || (v instanceof ImageView);
            boolean nameMatch = (v instanceof ProgressBar)
                    || cn.contains("seek") || cn.contains("progress")
                    || cn.contains("slider") || cn.contains("timebar")
                    || cn.contains("playbar") || cn.contains("trackbar");
            boolean geomMatch = !(v instanceof ViewGroup) && v.getClass() != View.class && !isTextOrImg
                    && w >= 120f * d && h >= 2f * d && h <= 48f * d && w > h * 3.0f;

            if (!isTextOrImg && (nameMatch || geomMatch)) {
                hookDrawUpHierarchy(v.getClass(), (v instanceof ViewGroup), seekDrawHook);
                v.postInvalidate();
            }
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    hookAnySeekBarsInTree(vg.getChildAt(i), seekDrawHook);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void hookDrawUpHierarchy(Class<?> cls, boolean isGroup, XC_MethodHook hook) {
        if (cls == null || !hookedCustomSeekClasses.add(cls.getName())) return;
        String methodName = isGroup ? "dispatchDraw" : "onDraw";
        for (Class<?> c = cls; c != null && c != View.class && c != ViewGroup.class && c != Object.class; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(methodName, Canvas.class);
                XposedBridge.hookMethod(m, hook);
                XposedBridge.log(TAG + "Hooked seekbar " + c.getName() + "." + methodName);
                return;
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable t) {
                return;
            }
        }
    }

    private static void applyTextEffects(View v) {
        if (v == null) return;
        try {
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                CharSequence txt = tv.getText();
                if (txt != null && txt.length() > 3) {
                    String s = txt.toString().trim();
                    // Skip timestamps like 00:10
                    if (!s.matches("\\d{1,2}:\\d{2}")) {
                        if (HookPrefs.infiniteMarquee && tv.getMaxLines() <= 1) {
                            tv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
                            tv.setMarqueeRepeatLimit(-1);
                            tv.setSelected(true);
                        }
                        if (HookPrefs.textEdgeFade) {
                            tv.setHorizontalFadingEdgeEnabled(true);
                            tv.setFadingEdgeLength(Math.round(18f * tv.getResources().getDisplayMetrics().density));
                        }
                    }
                }
            } else if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    applyTextEffects(vg.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {}
    }

    private static ImageView findAlbumCover(View v, boolean isBigMixCard) {
        if (v == null) return null;
        float d = v.getResources().getDisplayMetrics().density;
        if (v instanceof ImageView) {
            ImageView iv = (ImageView) v;
            if (iv.getDrawable() != null) {
                int w = iv.getWidth();
                int h = iv.getHeight();
                if (isBigMixCard) {
                    if (w >= 140f * d && h >= 140f * d) return iv;
                } else {
                    if (w >= 38f * d && h >= 38f * d && w <= 120f * d && Math.abs(w - h) <= w * 0.35f) {
                        return iv;
                    }
                }
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ImageView found = findAlbumCover(vg.getChildAt(i), isBigMixCard);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void attachCoverRingIfSquare(ViewGroup card, boolean isBigMixCard) {
        if (isBigMixCard) return; // Square progress ring looks best on Notification Center card cover
        ImageView cover = findAlbumCover(card, false);
        if (cover == null) return;
        if (Boolean.TRUE.equals(cover.getTag(0x7F0A1B2C))) return;
        cover.setTag(0x7F0A1B2C, Boolean.TRUE);
        final CoverRingDrawable ring = new CoverRingDrawable(cover);
        cover.getOverlay().add(ring);
        ring.setBounds(0, 0, cover.getWidth(), cover.getHeight());
        cover.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int orr, int ob) {
                ring.setBounds(0, 0, Math.max(0, r - l), Math.max(0, b - t));
            }
        });
    }

    private static void attachGestures(final ViewGroup card) {
        if (Boolean.TRUE.equals(card.getTag(0x7F0A1B2D))) return;
        card.setTag(0x7F0A1B2D, Boolean.TRUE);
        final float d = card.getResources().getDisplayMetrics().density;
        final float[] downXY = new float[2];
        final long[] downTime = new long[1];
        final long[] lastTapTime = new long[1];
        final boolean[] consumedGesture = new boolean[1];

        card.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (!HookPrefs.swipeSkip && !HookPrefs.doubleTapPlay && !HookPrefs.longPressApp) return false;
                int act = ev.getActionMasked();
                long now = SystemClock.uptimeMillis();
                if (act == MotionEvent.ACTION_DOWN) {
                    downXY[0] = ev.getX();
                    downXY[1] = ev.getY();
                    downTime[0] = now;
                    consumedGesture[0] = false;
                } else if (act == MotionEvent.ACTION_UP) {
                    float dx = ev.getX() - downXY[0];
                    float dy = ev.getY() - downXY[1];
                    long dt = now - downTime[0];
                    if (HookPrefs.swipeSkip && Math.abs(dx) > 54f * d && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        MediaController mc = MediaTracker.getActiveController(v.getContext());
                        if (mc != null) {
                            if (dx < 0) {
                                MediaTracker.setFlipDirection(1);
                                mc.getTransportControls().skipToNext();
                            } else {
                                MediaTracker.setFlipDirection(-1);
                                mc.getTransportControls().skipToPrevious();
                            }
                            if (HookPrefs.hapticIsland) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            consumedGesture[0] = true;
                            return true;
                        }
                    } else if (Math.abs(dx) < 16f * d && Math.abs(dy) < 16f * d) {
                        if (HookPrefs.longPressApp && dt > 520L) {
                            launchActiveMusicApp(v.getContext());
                            if (HookPrefs.hapticIsland) v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            return true;
                        }
                        if (HookPrefs.doubleTapPlay && dt < 240L) {
                            if (now - lastTapTime[0] < 320L) {
                                lastTapTime[0] = 0L;
                                MediaController mc = MediaTracker.getActiveController(v.getContext());
                                if (mc != null) {
                                    if (MediaTracker.isPlaying(v.getContext())) {
                                        mc.getTransportControls().pause();
                                    } else {
                                        mc.getTransportControls().play();
                                    }
                                    if (HookPrefs.hapticIsland) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                                    return true;
                                }
                            } else {
                                lastTapTime[0] = now;
                            }
                        }
                    }
                }
                return false;
            }
        });
    }

    private static void launchActiveMusicApp(Context ctx) {
        if (ctx == null) return;
        try {
            MediaController mc = MediaTracker.getActiveController(ctx);
            String pkg = mc != null ? mc.getPackageName() : null;
            if (pkg != null) {
                Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(li);
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Makes the greyed-out "^ Playlist v" block bright white & clickable and attaches
     * our native-styled Queue/Playlist overlay directly inside the card.
     */
    public static void enhancePlaylistButton(final ViewGroup card) {
        if (card == null) return;
        try {
            TextView playlistTv = findPlaylistTextView(card);
            if (playlistTv == null) return;

            playlistTv.setEnabled(true);
            playlistTv.setClickable(true);
            playlistTv.setAlpha(1f);
            playlistTv.setTextColor(0xE8FFFFFF);

            View clickTarget = playlistTv;
            ViewParent p = playlistTv.getParent();
            if (p instanceof ViewGroup) {
                ViewGroup pg = (ViewGroup) p;
                if (pg.getChildCount() <= 5) {
                    pg.setEnabled(true);
                    pg.setClickable(true);
                    pg.setAlpha(1f);
                    for (int i = 0; i < pg.getChildCount(); i++) {
                        View ch = pg.getChildAt(i);
                        ch.setEnabled(true);
                        ch.setAlpha(1f);
                        if (ch instanceof ImageView) {
                            ((ImageView) ch).setColorFilter(0xE8FFFFFF);
                        }
                    }
                    clickTarget = pg;
                }
            }

            View.OnClickListener openQueueListener = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (HookPrefs.hapticIsland) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    togglePlaylistOverlay(card);
                }
            };
            clickTarget.setOnClickListener(openQueueListener);
            playlistTv.setOnClickListener(openQueueListener);
        } catch (Throwable ignored) {}
    }

    private static TextView findPlaylistTextView(View v) {
        if (v == null) return null;
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String t = cs.toString().trim().toLowerCase(Locale.ROOT);
                if ("playlist".equals(t) || "плейлист".equals(t) || "播放列表".equals(t)) {
                    return (TextView) v;
                }
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                TextView found = findPlaylistTextView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void togglePlaylistOverlay(final ViewGroup card) {
        if (card == null) return;
        View existing = card.findViewWithTag(PLAYLIST_OVERLAY_TAG);
        if (existing != null) {
            card.removeView(existing);
            return;
        }
        final Context ctx = card.getContext();
        final float d = ctx.getResources().getDisplayMetrics().density;

        final FrameLayout overlay = new FrameLayout(ctx);
        overlay.setTag(PLAYLIST_OVERLAY_TAG);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE10131C);
        bg.setCornerRadius(32f * d);
        bg.setStroke(Math.round(1f * d), 0x33FFFFFF);
        overlay.setBackground(bg);

        LinearLayout rootCol = new LinearLayout(ctx);
        rootCol.setOrientation(LinearLayout.VERTICAL);
        rootCol.setPadding(Math.round(18f * d), Math.round(18f * d), Math.round(18f * d), Math.round(18f * d));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("Плейлист");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        header.addView(title, tlp);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("✕");
        closeBtn.setTextColor(0xDDFFFFFF);
        closeBtn.setTextSize(17f);
        closeBtn.setPadding(Math.round(12f * d), Math.round(4f * d), Math.round(12f * d), Math.round(4f * d));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { card.removeView(overlay); }
        });
        header.addView(closeBtn);
        rootCol.addView(header);

        List<MediaSession.QueueItem> queue = MediaTracker.getQueue(ctx);
        if (queue != null && !queue.isEmpty()) {
            ScrollView sv = new ScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            LinearLayout listBox = new LinearLayout(ctx);
            listBox.setOrientation(LinearLayout.VERTICAL);
            sv.addView(listBox);

            long activeId = MediaTracker.getActiveQueueItemId(ctx);
            for (int i = 0; i < queue.size(); i++) {
                final MediaSession.QueueItem qi = queue.get(i);
                if (qi == null || qi.getDescription() == null) continue;
                final long qid = qi.getQueueId();
                boolean isAct = (qid == activeId);
                CharSequence tCs = qi.getDescription().getTitle();
                CharSequence sCs = qi.getDescription().getSubtitle();
                String tStr = tCs != null ? tCs.toString().trim() : ("Трек " + (i + 1));
                String sStr = sCs != null ? sCs.toString().trim() : "";

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(Math.round(12f * d), Math.round(10f * d), Math.round(12f * d), Math.round(10f * d));
                if (isAct) {
                    GradientDrawable rowBg = new GradientDrawable();
                    rowBg.setColor(0x2BFFFFFF);
                    rowBg.setCornerRadius(14f * d);
                    row.setBackground(rowBg);
                }
                TextView rt = new TextView(ctx);
                rt.setText(isAct ? ("● " + tStr) : tStr);
                rt.setTextColor(isAct ? 0xFFFFFFFF : 0xD8FFFFFF);
                rt.setTextSize(14.5f);
                rt.setSingleLine(true);
                rt.setEllipsize(TextUtils.TruncateAt.END);
                if (isAct) rt.setTypeface(null, android.graphics.Typeface.BOLD);
                row.addView(rt);

                if (!sStr.isEmpty()) {
                    TextView rs = new TextView(ctx);
                    rs.setText(sStr);
                    rs.setTextColor(isAct ? 0xB8FFFFFF : 0x7AFFFFFF);
                    rs.setTextSize(12f);
                    rs.setSingleLine(true);
                    rs.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(rs);
                }

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        MediaTracker.skipToQueueItem(ctx, qid);
                        card.removeView(overlay);
                    }
                });
                listBox.addView(row);
            }
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
            slp.topMargin = Math.round(12f * d);
            rootCol.addView(sv, slp);
        } else {
            LinearLayout emptyBox = new LinearLayout(ctx);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER);

            TextView info = new TextView(ctx);
            info.setText("Текущий плеер не передаёт список очереди в систему");
            info.setTextColor(0xB8FFFFFF);
            info.setTextSize(14f);
            info.setGravity(Gravity.CENTER);
            emptyBox.addView(info);

            TextView openBtn = new TextView(ctx);
            openBtn.setText("Открыть плеер");
            openBtn.setTextColor(0xFFFFFFFF);
            openBtn.setTextSize(14.5f);
            openBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            openBtn.setPadding(Math.round(24f * d), Math.round(11f * d), Math.round(24f * d), Math.round(11f * d));
            GradientDrawable obg = new GradientDrawable();
            obg.setColor(ColorUtils.withAlpha(ColorUtils.currentAccentColor, 185));
            obg.setCornerRadius(22f * d);
            openBtn.setBackground(obg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.topMargin = Math.round(18f * d);
            openBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    card.removeView(overlay);
                    launchActiveMusicApp(ctx);
                }
            });
            emptyBox.addView(openBtn, blp);

            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, 0, 1f);
            rootCol.addView(emptyBox, elp);
        }

        overlay.addView(rootCol, new FrameLayout.LayoutParams(-1, -1));
        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(-1, -1);
        card.addView(overlay, lp);
        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(180L).start();
    }

    /**
     * Hardware-accelerated 120 FPS overlay drawing all Origin Island effects on media cards.
     */
    private static final class CardOverlayDrawable extends Drawable {
        private final WeakReference<ViewGroup> cardRef;
        private final boolean isBigMixCard;
        private final LiquidGlassEngine lgEngine = new LiquidGlassEngine();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint eqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path borderPath = new Path();
        private final Path segPath = new Path();
        private final PathMeasure pm = new PathMeasure();
        private final Matrix sweepMatrix = new Matrix();

        private float cometPos = 0f;
        private float rainbowAngle = 0f;
        private float scanPos = 0f;
        private long lastFrameMs = 0L;

        // Simple ring buffer for beat sparks
        private static final int MAX_SPARKS = 14;
        private final float[] sx = new float[MAX_SPARKS];
        private final float[] sy = new float[MAX_SPARKS];
        private final float[] svx = new float[MAX_SPARKS];
        private final float[] svy = new float[MAX_SPARKS];
        private final float[] slife = new float[MAX_SPARKS];
        private int sparkIdx = 0;
        private long lastSparkSpawnMs = 0L;

        CardOverlayDrawable(ViewGroup card, boolean isBigMixCard) {
            this.cardRef = new WeakReference<ViewGroup>(card);
            this.isBigMixCard = isBigMixCard;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeCap(Paint.Cap.ROUND);
            eqPaint.setStyle(Paint.Style.FILL);
            sparkPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            ViewGroup card = cardRef.get();
            if (card == null || !card.isShown()) return;
            Context ctx = card.getContext();
            HookPrefs.ensureInit(ctx);

            int w = card.getWidth();
            int h = card.getHeight();
            if (w < 60 || h < 60) return;

            float d = card.getResources().getDisplayMetrics().density;
            float cornerR = isBigMixCard ? 36f * d : 26f * d;
            long now = SystemClock.uptimeMillis();
            float dt = (lastFrameMs == 0L) ? 0.016f : Math.max(0.004f, Math.min(0.06f, (now - lastFrameMs) / 1000f));
            lastFrameMs = now;

            boolean playing = MediaTracker.isPlaying(ctx);
            float bass = playing ? XposedEntry.getBeatEnergy() : 0f;
            int c1 = ColorUtils.currentAccentColor;
            int c2 = ColorUtils.secondaryAccentColor;

            // Update dynamic color from album art if available
            ImageView cover = findAlbumCover(card, isBigMixCard);
            if (cover != null && cover.getDrawable() != null) {
                ColorUtils.updateFromDrawable(cover.getDrawable());
                c1 = ColorUtils.currentAccentColor;
                c2 = ColorUtils.secondaryAccentColor;

                // Beat Cover Bounce & Cover Motion
                if (playing && (HookPrefs.beatCoverBounce || HookPrefs.coverMotion > 0)) {
                    float scale = 1f;
                    if (HookPrefs.beatCoverBounce) {
                        scale += bass * (isBigMixCard ? 0.025f : 0.065f);
                    }
                    if (HookPrefs.coverMotion == 1) {
                        scale += 0.02f * (float) Math.sin(now / 700.0);
                    } else if (HookPrefs.coverMotion == 2) {
                        cover.setRotation(1.5f * (float) Math.sin(now / 900.0));
                    }
                    cover.setScaleX(scale);
                    cover.setScaleY(scale);
                } else {
                    if (cover.getScaleX() != 1f) { cover.setScaleX(1f); cover.setScaleY(1f); }
                    if (cover.getRotation() != 0f) cover.setRotation(0f);
                }
            }

            // Breathing Card
            if (playing && HookPrefs.breathingCapsule) {
                float pwr = HookPrefs.breathingPower / 100f;
                float bScale = 1f + bass * 0.014f * pwr;
                card.setScaleX(bScale);
                card.setScaleY(bScale);
            } else if (card.getScaleX() != 1f || card.getScaleY() != 1f) {
                card.setScaleX(1f);
                card.setScaleY(1f);
            }

            rect.set(0f, 0f, w, h);
            borderPath.reset();
            borderPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW);

            boolean needNextFrame = false;

            canvas.save();
            canvas.clipPath(borderPath);

            // 1. Expanded Tint / Spot Glow / Ambient Glow
            if (HookPrefs.expandedTint || HookPrefs.spotGlow || HookPrefs.glowEnabled) {
                float intensity = (HookPrefs.glowIntensity / 100f)
                        * (HookPrefs.beatGlowPulse ? (0.78f + 0.55f * bass) : 1f);
                int alpha1 = Math.min(95, Math.round(38f * intensity));
                int alpha2 = Math.min(75, Math.round(28f * intensity));
                if (HookPrefs.spotGlow || HookPrefs.expandedTint) {
                    RadialGradient rg = new RadialGradient(
                            w * 0.22f, h * 0.18f, Math.max(w, h) * 0.78f,
                            ColorUtils.withAlpha(c1, alpha1),
                            ColorUtils.withAlpha(c2, 0),
                            Shader.TileMode.CLAMP);
                    paint.setShader(rg);
                    canvas.drawRect(rect, paint);

                    RadialGradient rg2 = new RadialGradient(
                            w * 0.85f, h * 0.82f, Math.max(w, h) * 0.65f,
                            ColorUtils.withAlpha(c2, alpha2),
                            ColorUtils.withAlpha(c1, 0),
                            Shader.TileMode.CLAMP);
                    paint.setShader(rg2);
                    canvas.drawRect(rect, paint);
                    paint.setShader(null);
                }
                if (playing && HookPrefs.beatGlowPulse) needNextFrame = true;
            }

            // 2. Liquid Glass AGSL Specular Rim + Fresnel Overlay
            if (HookPrefs.liquidGlass && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()) {
                lgEngine.setExtraEffects(
                        HookPrefs.lgCaustics ? 1f : 0f,
                        HookPrefs.lgGrain ? 1f : 0f,
                        HookPrefs.lgGyroSpec);
                int tintCol = HookPrefs.lgDarkTone
                        ? ColorUtils.withAlpha(0xFF0A0D14, Math.min(140, Math.round(HookPrefs.lgTintAlpha * 1.4f)))
                        : ColorUtils.withAlpha(0xFFFFFFFF, Math.min(90, HookPrefs.lgTintAlpha));
                lgEngine.drawGlassOverlay(
                        canvas, card, borderPath, rect, cornerR, d, false,
                        tintCol,
                        HookPrefs.lgRefraction / 100f,
                        HookPrefs.lgEdgeWidth / 100f,
                        HookPrefs.lgDispersion / 100f,
                        HookPrefs.lgRim / 100f,
                        true,
                        false);
                if (HookPrefs.lgCaustics || HookPrefs.lgGyroSpec) needNextFrame = true;
            } else if (HookPrefs.glassRim) {
                borderPaint.setShader(new LinearGradient(0f, 0f, 0f, h,
                        0x66FFFFFF, 0x18FFFFFF, Shader.TileMode.CLAMP));
                borderPaint.setStrokeWidth(1.25f * d);
                canvas.drawPath(borderPath, borderPaint);
                borderPaint.setShader(null);
            }

            // 3. Cyber Scanline
            if (HookPrefs.cyberScanline && playing) {
                scanPos = (scanPos + dt * 0.45f) % 1f;
                float syPos = scanPos * h;
                paint.setShader(new LinearGradient(0f, syPos - 18f * d, 0f, syPos + 18f * d,
                        new int[]{0x00000000, ColorUtils.withAlpha(c1, 72), 0x00000000},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0f, syPos - 18f * d, w, syPos + 18f * d, paint);
                paint.setShader(null);
                needNextFrame = true;
            }

            // 4. Mini Equalizer Glow along bottom edge
            if (HookPrefs.equalizerGlow && playing) {
                float[] bands = XposedEntry.getWaveSnapshot();
                int count = isBigMixCard ? 24 : 18;
                float barW = (w - 48f * d) / (count * 1.6f);
                float gap = barW * 0.6f;
                float startX = 24f * d;
                float maxH = (isBigMixCard ? 22f : 14f) * d;
                for (int i = 0; i < count; i++) {
                    float val = bands[i % bands.length];
                    float bh = Math.max(2f * d, val * maxH * (0.65f + 0.6f * bass));
                    float bx = startX + i * (barW + gap);
                    eqPaint.setColor(ColorUtils.withAlpha((i % 2 == 0) ? c1 : c2, 135));
                    canvas.drawRoundRect(bx, h - bh - 2f * d, bx + barW, h - 1f * d, barW * 0.5f, barW * 0.5f, eqPaint);
                }
                needNextFrame = true;
            }

            // 5. Rainbow Border
            if (HookPrefs.rainbowBorder) {
                rainbowAngle = (rainbowAngle + dt * 90f * (HookPrefs.rainbowSpeed / 100f)) % 360f;
                SweepGradient sg = new SweepGradient(w * 0.5f, h * 0.5f,
                        new int[]{0xFFFF5F6D, 0xFFFFC371, 0xFF34D399, 0xFF60A5FA, 0xFFA78BFA, 0xFFFF5F6D}, null);
                sweepMatrix.setRotate(rainbowAngle, w * 0.5f, h * 0.5f);
                sg.setLocalMatrix(sweepMatrix);
                borderPaint.setShader(sg);
                borderPaint.setStrokeWidth(2.4f * d);
                canvas.drawPath(borderPath, borderPaint);
                borderPaint.setShader(null);
                needNextFrame = true;
            }

            // 6. Beat Runner / Comet / Dual Comet
            if (HookPrefs.beatRunner && playing) {
                pm.setPath(borderPath, false);
                float len = pm.getLength();
                if (len > 20f) {
                    float spd = (HookPrefs.cometSpeed / 100f) * (HookPrefs.cometRhythmMode ? (0.20f + 0.75f * bass) : 0.34f);
                    cometPos = (cometPos + dt * spd) % 1f;
                    float segLen = len * 0.14f * (HookPrefs.cometLength / 100f);
                    drawComet(canvas, len, cometPos * len, segLen, c1, 2.8f * d);
                    if (HookPrefs.dualComet) {
                        drawComet(canvas, len, ((cometPos + 0.5f) % 1f) * len, segLen, c2, 2.8f * d);
                    }
                    needNextFrame = true;
                }
            }

            // 7. Beat Sparks
            if (HookPrefs.beatSparks && playing) {
                if (bass > 0.36f && (now - lastSparkSpawnMs) > 120L) {
                    lastSparkSpawnMs = now;
                    for (int k = 0; k < 2; k++) {
                        int idx = sparkIdx % MAX_SPARKS;
                        sparkIdx++;
                        boolean topEdge = (idx % 2 == 0);
                        sx[idx] = (float) (Math.random() * w);
                        sy[idx] = topEdge ? 4f * d : (h - 4f * d);
                        svx[idx] = (float) ((Math.random() - 0.5) * 65f * d);
                        svy[idx] = (topEdge ? 1f : -1f) * (25f + (float) Math.random() * 45f) * d;
                        slife[idx] = 1f;
                    }
                }
                for (int i = 0; i < MAX_SPARKS; i++) {
                    if (slife[i] > 0f) {
                        slife[i] -= dt * 1.8f;
                        sx[i] += svx[i] * dt;
                        sy[i] += svy[i] * dt;
                        if (slife[i] > 0f) {
                            sparkPaint.setColor(ColorUtils.withAlpha((i % 2 == 0) ? c1 : c2, Math.round(slife[i] * 220f)));
                            canvas.drawCircle(sx[i], sy[i], (1.8f + slife[i] * 1.8f) * d, sparkPaint);
                            needNextFrame = true;
                        }
                    }
                }
            }

            canvas.restore();

            if (needNextFrame || (playing && (HookPrefs.beatCoverBounce || HookPrefs.breathingCapsule || HookPrefs.coverMotion > 0))) {
                card.postInvalidateOnAnimation();
            }
        }

        private void drawComet(Canvas canvas, float totalLen, float head, float segLen, int color, float width) {
            float start = head - segLen;
            segPath.reset();
            if (start < 0f) {
                pm.getSegment(totalLen + start, totalLen, segPath, true);
                pm.getSegment(0f, head, segPath, true);
            } else {
                pm.getSegment(start, head, segPath, true);
            }
            borderPaint.setShader(null);
            borderPaint.setColor(ColorUtils.withAlpha(color, 110));
            borderPaint.setStrokeWidth(width * 2.4f);
            canvas.drawPath(segPath, borderPaint);
            borderPaint.setColor(ColorUtils.withAlpha(Color.WHITE, 235));
            borderPaint.setStrokeWidth(width);
            canvas.drawPath(segPath, borderPaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Progress ring around square album cover in Notification Center card.
     */
    private static final class CoverRingDrawable extends Drawable {
        private final WeakReference<ImageView> ivRef;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path ringPath = new Path();
        private final Path segPath = new Path();
        private final PathMeasure pm = new PathMeasure();
        private final RectF rf = new RectF();

        CoverRingDrawable(ImageView iv) {
            this.ivRef = new WeakReference<ImageView>(iv);
            bgPaint.setStyle(Paint.Style.STROKE);
            bgPaint.setColor(0x33FFFFFF);
            fgPaint.setStyle(Paint.Style.STROKE);
            fgPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            ImageView iv = ivRef.get();
            if (iv == null || !iv.isShown() || !HookPrefs.coverRing) return;
            int w = iv.getWidth();
            int h = iv.getHeight();
            if (w < 24 || h < 24) return;
            float d = iv.getResources().getDisplayMetrics().density;
            float sw = 2.2f * d;
            float inset = sw * 0.6f;
            rf.set(inset, inset, w - inset, h - inset);
            float r = Math.min(w, h) * 0.22f;

            ringPath.reset();
            ringPath.addRoundRect(rf, r, r, Path.Direction.CW);
            bgPaint.setStrokeWidth(sw);
            canvas.drawPath(ringPath, bgPaint);

            float prog = Math.max(0f, Math.min(1f, MediaTracker.getProgress(iv.getContext())));
            pm.setPath(ringPath, false);
            float len = pm.getLength();
            if (len > 4f && prog > 0.005f) {
                segPath.reset();
                pm.getSegment(0f, len * prog, segPath, true);
                fgPaint.setStrokeWidth(sw);
                fgPaint.setColor(ColorUtils.currentAccentColor);
                canvas.drawPath(segPath, fgPaint);
            }
            if (MediaTracker.isPlaying(iv.getContext())) {
                iv.postInvalidateOnAnimation();
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
