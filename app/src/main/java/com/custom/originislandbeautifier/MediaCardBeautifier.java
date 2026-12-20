package com.custom.originislandbeautifier;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.Rating;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.XposedBridge;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

public final class MediaCardBeautifier {
    private static final String TAG = "[OIB_MEDIA_CARD] ";
    private static volatile boolean installed = false;
    private static final WeakHashMap<View, CardState> cards = new WeakHashMap<View, CardState>();
    private static final WeakHashMap<View, Boolean> hookedLikes = new WeakHashMap<View, Boolean>();
    private static final WeakHashMap<View, Boolean> hookedPlaylists = new WeakHashMap<View, Boolean>();

    private static final class CardState {
        final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path borderPath = new Path();
        final Path cometPath = new Path();
        final PathMeasure pm = new PathMeasure();
        final RectF rect = new RectF();
        GestureDetector gd;
        long lastScanMs = 0L;
        long lastPlayCheckMs = 0L;
        boolean cachedPlaying = false;

        CardState() {
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeCap(Paint.Cap.ROUND);
            glowPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStrokeCap(Paint.Cap.ROUND);
            bgPaint.setStyle(Paint.Style.FILL);
        }
    }

    private MediaCardBeautifier() {}

    public static void install(ClassLoader cl, String pkg) {
        if (installed) return;
        installed = true;
        try {
            XposedBridge.hookAllMethods(ViewGroup.class, "dispatchDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof ViewGroup)) return;
                        ViewGroup vg = (ViewGroup) param.thisObject;
                        if (!isTargetMediaCard(vg)) return;
                        Canvas c = (Canvas) param.args[0];
                        if (c == null) return;
                        HookPrefs.ensureInit(vg.getContext());
                        CardState st = getOrInitCard(vg);
                        drawCardBackground(vg, c, st);
                    } catch (Throwable ignored) {}
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof ViewGroup)) return;
                        ViewGroup vg = (ViewGroup) param.thisObject;
                        CardState st;
                        synchronized (cards) {
                            st = cards.get(vg);
                        }
                        if (st == null || !isTargetMediaCard(vg)) return;
                        Canvas c = (Canvas) param.args[0];
                        if (c == null) return;
                        drawCardOverlay(vg, c, st);
                    } catch (Throwable ignored) {}
                }
            });

            // Hook like button globally (island + notification + big player)
            XposedBridge.hookAllMethods(View.class, "setOnClickListener", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof View)) return;
                        View v = (View) param.thisObject;
                        if (isLikeView(v)) {
                            attachUniversalLike(v);
                        }
                    } catch (Throwable ignored) {}
                }
            });

            XposedBridge.log(TAG + "Installed safely for " + pkg);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install err: " + t);
        }
    }

    private static String safeId(View v) {
        if (v == null || v.getId() == View.NO_ID) return "";
        try {
            String n = v.getResources().getResourceEntryName(v.getId());
            return n != null ? n.toLowerCase(Locale.ROOT) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isTargetMediaCard(ViewGroup vg) {
        if (vg == null || !vg.isShown()) return false;
        int w = vg.getWidth();
        int h = vg.getHeight();
        if (w < 220 || h < 120) return false;

        // Strictly reject fullscreen root containers (prevents fullscreen black overlay)
        int sw = vg.getResources().getDisplayMetrics().widthPixels;
        int sh = vg.getResources().getDisplayMetrics().heightPixels;
        if (w >= sw * 0.98f && h >= sh * 0.88f) return false;

        String cn = vg.getClass().getName().toLowerCase(Locale.ROOT);
        String id = safeId(vg);
        if (cn.contains("island") || cn.contains("capsule")) return false;

        // Notification shade media card (com.android.systemui)
        boolean isShadeCard = cn.contains("mediacontrolpanel")
                || cn.contains("qsmedia")
                || cn.contains("vivomedia")
                || id.equals("qs_media_controls")
                || id.contains("media_carousel_card")
                || id.contains("vivo_media_card")
                || id.contains("music_card_root");

        // Big Origin Player inner card (com.vivo.musicwidgetmix)
        boolean isMixCard = cn.contains("com.vivo.musicwidgetmix")
                && (cn.contains("musiccontainer") || cn.contains("musicplaypanel")
                || id.contains("card") || id.contains("panel_content") || id.contains("play_card")
                || id.contains("music_play_root") || (h < sh * 0.84f && h > sh * 0.42f && w < sw * 0.95f && w > sw * 0.70f));

        return isShadeCard || isMixCard;
    }

    private static CardState getOrInitCard(final ViewGroup vg) {
        CardState st;
        synchronized (cards) {
            st = cards.get(vg);
            if (st == null) {
                st = new CardState();
                cards.put(vg, st);
            }
        }
        long now = SystemClock.uptimeMillis();
        if (now - st.lastScanMs > 900L) {
            st.lastScanMs = now;
            scanCardChildren(vg);
            ensureGestures(vg, st);
        }
        return st;
    }

    private static float resolveCardCornerRadius(ViewGroup vg, float w, float h, float d) {
        try {
            View cur = vg;
            for (int depth = 0; cur != null && depth < 3; depth++) {
                android.view.ViewOutlineProvider op = cur.getOutlineProvider();
                if (op != null && cur.getWidth() > 0 && cur.getHeight() > 0) {
                    android.graphics.Outline out = new android.graphics.Outline();
                    op.getOutline(cur, out);
                    float r = out.getRadius();
                    if (r > 6f * d && r <= Math.min(w, h) * 0.5f) {
                        return r;
                    }
                }
                android.graphics.drawable.Drawable bg = cur.getBackground();
                if (bg instanceof GradientDrawable) {
                    float r = ((GradientDrawable) bg).getCornerRadius();
                    if (r > 6f * d && r <= Math.min(w, h) * 0.5f) {
                        return r;
                    }
                }
                ViewParent p = cur.getParent();
                cur = (p instanceof View) ? (View) p : null;
            }
        } catch (Throwable ignored) {}
        if (h > w * 1.15f) {
            return Math.min(54f * d, Math.min(w, h) * 0.165f);
        }
        return Math.min(28f * d, Math.min(w, h) * 0.22f);
    }

    private static int liftCometColor(int col) {
        float[] hsv = new float[3];
        Color.colorToHSV(col, hsv);
        hsv[1] = Math.max(0.48f, Math.min(0.85f, hsv[1]));
        hsv[2] = Math.max(0.95f, hsv[2]);
        return Color.HSVToColor(255, hsv);
    }

    private static int blendWithWhite(int rgb, float whiteFrac) {
        int r = Color.red(rgb);
        int g = Color.green(rgb);
        int b = Color.blue(rgb);
        int nr = Math.min(255, Math.round(r + (255 - r) * whiteFrac));
        int ng = Math.min(255, Math.round(g + (255 - g) * whiteFrac));
        int nb = Math.min(255, Math.round(b + (255 - b) * whiteFrac));
        return Color.rgb(nr, ng, nb);
    }

    private static void drawCardBackground(ViewGroup vg, Canvas c, CardState st) {
        if (!HookPrefs.liquidGlass && !HookPrefs.glowEnabled) return;
        float d = vg.getResources().getDisplayMetrics().density;
        float w = vg.getWidth();
        float h = vg.getHeight();
        float rad = resolveCardCornerRadius(vg, w, h, d);
        st.rect.set(0f, 0f, w, h);
        // Subtle translucent glass tint ONLY (never opaque black)
        if (HookPrefs.liquidGlass) {
            st.bgPaint.setColor(HookPrefs.lgDarkTone ? 0x160B0F18 : 0x12FFFFFF);
            c.drawRoundRect(st.rect, rad, rad, st.bgPaint);
        }
    }

    private static void drawCardOverlay(ViewGroup vg, Canvas c, CardState st) {
        boolean anyAnim = HookPrefs.beatRunner || HookPrefs.dualComet || HookPrefs.rainbowBorder || HookPrefs.cyberScanline;
        if (!anyAnim && !HookPrefs.glassRim && !HookPrefs.liquidGlass) return;

        float d = vg.getResources().getDisplayMetrics().density;
        float w = vg.getWidth();
        float h = vg.getHeight();
        float outerRad = resolveCardCornerRadius(vg, w, h, d);
        float inset = 1.6f * d;
        float rad = Math.max(4f * d, outerRad - inset);
        st.rect.set(inset, inset, w - inset, h - inset);

        int c1 = liftCometColor(ColorUtils.currentAccentColor);
        int c2 = liftCometColor(ColorUtils.secondaryAccentColor);

        // Glass rim (concentric with real card corner radius)
        if (HookPrefs.glassRim || HookPrefs.liquidGlass) {
            st.rimPaint.setShader(new LinearGradient(
                    0f, 0f, w, h,
                    new int[]{0x48FFFFFF, 0x10FFFFFF, 0x2EFFFFFF},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            st.rimPaint.setStrokeWidth(1.0f * d);
            c.drawRoundRect(st.rect, rad, rad, st.rimPaint);
            st.rimPaint.setShader(null);
        }

        long now = SystemClock.uptimeMillis();
        float t = (now % 4800L) / 4800f;

        // Rainbow border
        if (HookPrefs.rainbowBorder) {
            int[] cols = new int[]{
                    (c1 & 0x00FFFFFF) | 0xB8000000,
                    (c2 & 0x00FFFFFF) | 0xB8000000,
                    0xB8FB7185,
                    0xB8FBBF24,
                    (c1 & 0x00FFFFFF) | 0xB8000000
            };
            SweepGradient sg = new SweepGradient(w * 0.5f, h * 0.5f, cols, null);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(t * 360f, w * 0.5f, h * 0.5f);
            sg.setLocalMatrix(m);
            st.rimPaint.setShader(sg);
            st.rimPaint.setStrokeWidth(1.6f * d);
            c.drawRoundRect(st.rect, rad, rad, st.rimPaint);
            st.rimPaint.setShader(null);
        }

        // Premium tapered glowing comet / dual comet along concentric card perimeter
        if (HookPrefs.beatRunner || HookPrefs.dualComet) {
            st.borderPath.rewind();
            st.borderPath.addRoundRect(st.rect, rad, rad, Path.Direction.CW);
            st.pm.setPath(st.borderPath, true);
            float len = st.pm.getLength();
            if (len > 40f) {
                float seg = len * 0.20f;
                drawComet(c, st, len, (t * len) % len, seg, c1, d);
                if (HookPrefs.dualComet) {
                    drawComet(c, st, len, ((t + 0.5f) * len) % len, seg, c2, d);
                }
            }
        }

        // Cyber scanline
        if (HookPrefs.cyberScanline) {
            float y = h * ((now % 2800L) / 2800f);
            int sc = c1 & 0x00FFFFFF;
            st.rimPaint.setStrokeWidth(1.1f * d);
            st.rimPaint.setShader(new LinearGradient(0f, y, w, y,
                    new int[]{sc, sc | 0x48000000, sc}, null, Shader.TileMode.CLAMP));
            c.drawLine(rad * 0.45f, y, w - rad * 0.45f, y, st.rimPaint);
            st.rimPaint.setShader(null);
        }

        if (anyAnim) {
            if (now - st.lastPlayCheckMs > 250L) {
                st.lastPlayCheckMs = now;
                st.cachedPlaying = MediaTracker.isPlaying(vg.getContext());
            }
            if (st.cachedPlaying) {
                vg.postInvalidateOnAnimation();
            }
        }
    }

    private static void appendWrappedSegment(PathMeasure pm, float totalLen, float s, float e, Path out) {
        out.rewind();
        float start = ((s % totalLen) + totalLen) % totalLen;
        float span = e - s;
        if (span <= 0.5f) return;
        float end = start + span;
        if (end <= totalLen) {
            pm.getSegment(start, end, out, true);
        } else {
            pm.getSegment(start, totalLen, out, true);
            pm.getSegment(0f, end - totalLen, out, true);
        }
    }

    private static void drawComet(Canvas c, CardState st, float totalLen, float start, float segLen, int rgb, float d) {
        final int steps = 10;
        final float stepLen = segLen / steps;
        final int baseRgb = rgb & 0x00FFFFFF;
        final int headRgb = blendWithWhite(rgb, 0.58f) & 0x00FFFFFF;

        // Pass 1: soft outer aura glow (tapers from tail to head)
        for (int i = 0; i < steps; i++) {
            float f = (i + 1f) / steps;
            float ease = f * f;
            int alpha = Math.round(46f * ease);
            if (alpha < 3) continue;
            appendWrappedSegment(st.pm, totalLen, start + i * stepLen, start + (i + 1.15f) * stepLen, st.cometPath);
            st.glowPaint.setColor((alpha << 24) | baseRgb);
            st.glowPaint.setStrokeWidth((1.8f + 3.6f * ease) * d);
            c.drawPath(st.cometPath, st.glowPaint);
        }

        // Pass 2: smooth luminous core ribbon
        for (int i = 0; i < steps; i++) {
            float f = (i + 1f) / steps;
            float ease = f * f * (0.4f + 0.6f * f);
            int alpha = Math.round(215f * ease);
            if (alpha < 6) continue;
            appendWrappedSegment(st.pm, totalLen, start + i * stepLen, start + (i + 1.1f) * stepLen, st.cometPath);
            st.glowPaint.setColor((alpha << 24) | baseRgb);
            st.glowPaint.setStrokeWidth((0.6f + 1.55f * ease) * d);
            c.drawPath(st.cometPath, st.glowPaint);
        }

        // Pass 3: crisp white-hot leading highlight at the comet head
        float headStart = start + segLen * 0.84f;
        float headEnd = start + segLen;
        appendWrappedSegment(st.pm, totalLen, headStart, headEnd, st.cometPath);
        st.glowPaint.setColor(0xE0000000 | headRgb);
        st.glowPaint.setStrokeWidth(1.35f * d);
        c.drawPath(st.cometPath, st.glowPaint);
    }

    private static void ensureGestures(final ViewGroup vg, CardState st) {
        if (st.gd != null) return;
        st.gd = new GestureDetector(vg.getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (!HookPrefs.doubleTapPlay) return false;
                MediaController mc = MediaTracker.getActiveController(vg.getContext());
                if (mc != null) {
                    if (MediaTracker.isPlaying(vg.getContext())) mc.getTransportControls().pause();
                    else mc.getTransportControls().play();
                    vg.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    return true;
                }
                return false;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (!HookPrefs.longPressApp) return;
                openActivePlayer(vg.getContext());
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (!HookPrefs.swipeSkip || e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Math.abs(dy) * 1.4f && Math.abs(dx) > 90f) {
                    MediaController mc = MediaTracker.getActiveController(vg.getContext());
                    if (mc != null) {
                        if (dx < 0) mc.getTransportControls().skipToNext();
                        else mc.getTransportControls().skipToPrevious();
                        vg.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        return true;
                    }
                }
                return false;
            }
        });
        vg.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                st.gd.onTouchEvent(event);
                return false;
            }
        });
    }

    private static void scanCardChildren(View v) {
        if (v == null) return;
        if (isLikeView(v)) {
            attachUniversalLike(v);
        } else if (isPlaylistView(v)) {
            attachPlaylistButton(v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanCardChildren(vg.getChildAt(i));
            }
        }
    }

    private static boolean isVivoNativeFav(View v) {
        boolean matched = false;
        View cur = v;
        for (int depth = 0; cur != null && depth < 6; depth++) {
            String cn = cur.getClass().getName().toLowerCase(Locale.ROOT);
            if (cn.contains("musicwidgetmix") || cn.contains("menuitemview")
                    || cn.contains("musiciconimageview") || cn.contains("musiccontrolpanelview")) {
                matched = true;
                try {
                    ClassLoader pcl = cur.getClass().getClassLoader();
                    if (pcl != null && cn.contains("musicwidgetmix")) {
                        XposedEntry.attachMixPluginClassLoader(pcl);
                    }
                    if (cn.contains("musiccontrolpanelview")) {
                        boolean liked = MediaTracker.isCurrentTrackLiked(cur.getContext());
                        XposedHelpers.callMethod(cur, "setFavorite", liked);
                        Object fv = XposedHelpers.getObjectField(cur, "mFavoriteItemView");
                        if (fv instanceof View) {
                            View fvV = (View) fv;
                            fvV.setEnabled(true);
                            fvV.setClickable(true);
                            if (fvV.getAlpha() < 0.85f) fvV.setAlpha(1f);
                        }
                        Object hv = XposedHelpers.getObjectField(cur, "mHotAreaFavoriteItemView");
                        if (hv instanceof View) {
                            ((View) hv).setEnabled(true);
                            ((View) hv).setClickable(true);
                        }
                    }
                } catch (Throwable ignored) {}
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return matched;
    }

    private static boolean isLikeView(View v) {
        if (v == null || isVivoNativeFav(v)) return false;
        String id = safeId(v);
        if (id.contains("dislike") || id.contains("unfav") || id.contains("thumb_down")) return false;
        if (id.contains("like") || id.contains("favor") || id.contains("heart")
                || id.contains("collect") || id.contains("love")) {
            return true;
        }
        CharSequence cd = v.getContentDescription();
        if (cd != null) {
            String s = cd.toString().toLowerCase(Locale.ROOT);
            if (s.contains("dislike") || s.contains("не нравит") || s.contains("дизлайк") || s.contains("thumb_down")) {
                return false;
            }
            if (s.contains("like") || s.contains("favor") || s.contains("heart")
                    || s.contains("нравит") || s.contains("лайк") || s.contains("избран")) {
                return true;
            }
        }
        return false;
    }

    public static void applyLikeVisual(View v, boolean liked) {
        if (v == null) return;
        try {
            v.setSelected(liked);
            v.setActivated(liked);
            if (v instanceof ImageView) {
                ImageView iv = (ImageView) v;
                if (liked) {
                    iv.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFF3B5C));
                    iv.setColorFilter(0xFFFF3B5C, PorterDuff.Mode.SRC_IN);
                } else {
                    iv.setImageTintList(null);
                    iv.clearColorFilter();
                }
                iv.invalidate();
            } else if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    applyLikeVisual(vg.getChildAt(i), liked);
                }
            }
            v.invalidate();
        } catch (Throwable ignored) {}
    }

    private static void attachUniversalLike(final View v) {
        try {
            Object tsObj = v.getTag(0x5F01B11F);
            Object stObj = v.getTag(0x5F01B11E);
            boolean curLiked;
            if (tsObj instanceof Long && stObj instanceof Boolean
                    && (SystemClock.uptimeMillis() - ((Long) tsObj)) < 2500L) {
                curLiked = (Boolean) stObj;
            } else {
                curLiked = MediaTracker.isCurrentTrackLiked(v.getContext());
                v.setTag(0x5F01B11E, curLiked);
            }
            applyLikeVisual(v, curLiked);
        } catch (Throwable ignored) {}
        synchronized (hookedLikes) {
            if (Boolean.TRUE.equals(hookedLikes.get(v))) return;
            hookedLikes.put(v, Boolean.TRUE);
        }
        try {
            v.setEnabled(true);
            v.setClickable(true);
            if (v.getAlpha() < 0.85f) v.setAlpha(1f);
            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(final View btn) {
                    final boolean liked = toggleLike(btn.getContext(), btn);
                    btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    applyLikeVisual(btn, liked);
                    btn.postDelayed(new Runnable() {
                        @Override public void run() { applyLikeVisual(btn, liked); }
                    }, 120L);
                    btn.postDelayed(new Runnable() {
                        @Override public void run() { applyLikeVisual(btn, liked); }
                    }, 350L);
                    btn.animate().cancel();
                    btn.setScaleX(0.82f);
                    btn.setScaleY(0.82f);
                    btn.animate().scaleX(1f).scaleY(1f).setDuration(240L)
                            .setInterpolator(new OvershootInterpolator(2.6f)).start();
                }
            });
        } catch (Throwable ignored) {}
    }

    private static boolean toggleLike(Context ctx, View btn) {
        long now = SystemClock.uptimeMillis();
        Object tsObj = btn.getTag(0x5F01B11F);
        Object stObj = btn.getTag(0x5F01B11E);
        boolean nextState;
        if (tsObj instanceof Long && stObj instanceof Boolean && (now - ((Long) tsObj)) < 2500L) {
            nextState = !((Boolean) stObj);
            MediaTracker.toggleLike(ctx);
        } else {
            nextState = MediaTracker.toggleLike(ctx);
        }
        btn.setTag(0x5F01B11F, now);
        btn.setTag(0x5F01B11E, nextState);
        return nextState;
    }

    private static boolean isPlaylistView(View v) {
        if (v == null) return false;
        String id = safeId(v);
        if (id.contains("playlist") || id.contains("music_list") || id.contains("play_list")) return true;
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String t = cs.toString().trim().toLowerCase(Locale.ROOT);
                return "playlist".equals(t) || "плейлист".equals(t) || "播放列表".equals(t);
            }
        }
        return false;
    }

    private static void attachPlaylistButton(final View v) {
        View target = v;
        ViewParent p = v.getParent();
        if (p instanceof ViewGroup && ((ViewGroup) p).getChildCount() <= 4) {
            target = (View) p;
        }
        synchronized (hookedPlaylists) {
            if (Boolean.TRUE.equals(hookedPlaylists.get(target))) return;
            hookedPlaylists.put(target, Boolean.TRUE);
        }
        final View clickTarget = target;
        try {
            v.setEnabled(true);
            v.setAlpha(1f);
            if (v instanceof TextView) ((TextView) v).setTextColor(0xFFFFFFFF);
            clickTarget.setEnabled(true);
            clickTarget.setClickable(true);
            clickTarget.setAlpha(1f);
            clickTarget.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View btn) {
                    btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    showQueueOverlay(btn);
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void showQueueOverlay(View anchor) {
        ViewGroup root = null;
        ViewParent p = anchor.getParent();
        while (p instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) p;
            if (vg instanceof FrameLayout) root = vg;
            p = vg.getParent();
        }
        if (root == null) {
            openActivePlayer(anchor.getContext());
            return;
        }
        final String TAG_OV = "oib_playlist_overlay";
        View existing = root.findViewWithTag(TAG_OV);
        if (existing != null) {
            root.removeView(existing);
            return;
        }

        final Context ctx = anchor.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        final ViewGroup host = root;

        LinearLayout panel = new LinearLayout(ctx);
        panel.setTag(TAG_OV);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEB10131C);
        bg.setCornerRadius(24f * d);
        bg.setStroke(Math.round(1f * d), 0x33FFFFFF);
        panel.setBackground(bg);
        panel.setPadding(Math.round(18f * d), Math.round(16f * d), Math.round(18f * d), Math.round(16f * d));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(ctx);
        title.setText("Очередь воспроизведения");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(16f);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        header.addView(title, tlp);

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(0xCCFFFFFF);
        close.setTextSize(18f);
        close.setPadding(Math.round(10f * d), Math.round(4f * d), Math.round(6f * d), Math.round(4f * d));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.removeView(panel); }
        });
        header.addView(close);
        panel.addView(header);

        List<MediaSession.QueueItem> queue = MediaTracker.getQueue(ctx);
        if (queue == null || queue.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("Плеер не передаёт очередь в систему");
            empty.setTextColor(0xAAFFFFFF);
            empty.setTextSize(14f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Math.round(28f * d), 0, Math.round(16f * d));
            panel.addView(empty);

            TextView openBtn = new TextView(ctx);
            openBtn.setText("Открыть плеер");
            openBtn.setTextColor(0xFFFFFFFF);
            openBtn.setTextSize(14f);
            openBtn.setTypeface(null, Typeface.BOLD);
            openBtn.setGravity(Gravity.CENTER);
            openBtn.setPadding(Math.round(20f * d), Math.round(10f * d), Math.round(20f * d), Math.round(10f * d));
            GradientDrawable obg = new GradientDrawable();
            obg.setColor(0x33FFFFFF);
            obg.setCornerRadius(18f * d);
            openBtn.setBackground(obg);
            openBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    host.removeView(panel);
                    openActivePlayer(ctx);
                }
            });
            panel.addView(openBtn);
        } else {
            ScrollView sv = new ScrollView(ctx);
            LinearLayout list = new LinearLayout(ctx);
            list.setOrientation(LinearLayout.VERTICAL);
            int max = Math.min(queue.size(), 40);
            for (int i = 0; i < max; i++) {
                final MediaSession.QueueItem qi = queue.get(i);
                if (qi == null || qi.getDescription() == null) continue;
                TextView row = new TextView(ctx);
                CharSequence qTitle = qi.getDescription().getTitle();
                CharSequence qSub = qi.getDescription().getSubtitle();
                row.setText((i + 1) + ". " + (qTitle != null ? qTitle : "Трек") + (qSub != null ? " — " + qSub : ""));
                row.setTextColor(0xEEFFFFFF);
                row.setTextSize(13.5f);
                row.setSingleLine(true);
                row.setPadding(Math.round(6f * d), Math.round(10f * d), Math.round(6f * d), Math.round(10f * d));
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        MediaController mc = MediaTracker.getActiveController(ctx);
                        if (mc != null) mc.getTransportControls().skipToQueueItem(qi.getQueueId());
                        host.removeView(panel);
                    }
                });
                list.addView(row);
            }
            sv.addView(list);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Math.round(260f * d));
            slp.topMargin = Math.round(10f * d);
            panel.addView(sv, slp);
        }

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        int m = Math.round(14f * d);
        flp.setMargins(m, m, m, m);
        host.addView(panel, flp);
    }

    private static void openActivePlayer(Context ctx) {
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
}
