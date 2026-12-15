package com.custom.originislandbeautifier;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

public final class ColorUtils {
    public static volatile int currentAccentColor = 0xFF60A5FA;
    public static volatile int secondaryAccentColor = 0xFFA78BFA;

    public static long computeDrawableHash(Drawable drawable) {
        if (drawable == null) return 0L;
        try {
            Bitmap bmp = toSmallBitmap(drawable, 8);
            if (bmp == null) return drawable.hashCode();
            long h = 1125899906842597L;
            for (int y = 0; y < bmp.getHeight(); y++) {
                for (int x = 0; x < bmp.getWidth(); x++) {
                    h = 31L * h + bmp.getPixel(x, y);
                }
            }
            bmp.recycle();
            return h;
        } catch (Throwable t) {
            return drawable.hashCode();
        }
    }

    public static void updateFromDrawable(Drawable drawable) {
        if (drawable == null) return;
        try {
            Bitmap small = toSmallBitmap(drawable, 12);
            if (small == null) return;
            float bestScore = -1f;
            float secondScore = -1f;
            int bestColor = 0xFF60A5FA;
            int secondColor = 0xFFA78BFA;
            float[] hsv = new float[3];
            for (int y = 0; y < small.getHeight(); y++) {
                for (int x = 0; x < small.getWidth(); x++) {
                    int px = small.getPixel(x, y);
                    if (Color.alpha(px) < 128) continue;
                    Color.colorToHSV(px, hsv);
                    float sat = hsv[1];
                    float val = hsv[2];
                    if (val < 0.16f || val > 0.96f) continue;
                    float score = sat * 1.6f + (1f - Math.abs(val - 0.65f));
                    if (score > bestScore) {
                        secondScore = bestScore;
                        secondColor = bestColor;
                        bestScore = score;
                        bestColor = px;
                    } else if (score > secondScore && colorDiff(px, bestColor) > 80) {
                        secondScore = score;
                        secondColor = px;
                    }
                }
            }
            if (bestScore > 0f) {
                currentAccentColor = boostColor(bestColor);
                secondaryAccentColor = secondScore > 0f ? boostColor(secondColor) : shiftHue(currentAccentColor, 42f);
            }
            small.recycle();
        } catch (Throwable ignored) {}
    }

    private static Bitmap toSmallBitmap(Drawable drawable, int size) {
        Bitmap bmp = null;
        boolean created = false;
        if (drawable instanceof BitmapDrawable) {
            Bitmap cand = ((BitmapDrawable) drawable).getBitmap();
            if (cand != null && !cand.isRecycled() && cand.getConfig() != Bitmap.Config.HARDWARE) {
                bmp = cand;
            }
        }
        if (bmp == null) {
            int w = Math.max(1, Math.min(32, drawable.getIntrinsicWidth()));
            int h = Math.max(1, Math.min(32, drawable.getIntrinsicHeight()));
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            android.graphics.Rect oldBounds = drawable.copyBounds();
            drawable.setBounds(0, 0, w, h);
            drawable.draw(c);
            drawable.setBounds(oldBounds);
            created = true;
        }
        try {
            return Bitmap.createScaledBitmap(bmp, size, size, true);
        } finally {
            if (created) bmp.recycle();
        }
    }

    private static int boostColor(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(0.45f, Math.min(0.95f, hsv[1]));
        hsv[2] = Math.max(0.62f, Math.min(0.95f, hsv[2]));
        return Color.HSVToColor(255, hsv);
    }

    private static int shiftHue(int c, float deg) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[0] = (hsv[0] + deg) % 360f;
        return Color.HSVToColor(255, hsv);
    }

    private static int colorDiff(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b))
                + Math.abs(Color.green(a) - Color.green(b))
                + Math.abs(Color.blue(a) - Color.blue(b));
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, alpha))) << 24);
    }
}
