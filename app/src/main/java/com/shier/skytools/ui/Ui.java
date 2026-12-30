// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import com.shier.skytools.core.Prefs;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Design tokens inspired by Things 3 (cool white canvas, Things Blue),
 * Apple Notes (warm paper cards) and Google Calendar (event color system).
 * Theme is driven by user setting (system / light / dark) instead of only system config.
 */
public final class Ui {
    private Ui() {}

    public static int effectiveMode(Context c) {
        Prefs.Settings s = Prefs.settings(c);
        if (s.themeMode == 1) return 1;
        if (s.themeMode == 2) return 2;
        int mode = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES ? 2 : 1;
    }

    public static boolean dark(Context c) { return effectiveMode(c) == 2; }

    public static int c(Context ctx, int light, int dark) { return dark(ctx) ? dark : light; }

    public static int bg(Context c) { return c(c, 0xFFF7F7FA, 0xFF0E0E10); }
    public static int surface(Context c) { return c(c, 0xFFFFFFFF, 0xFF1C1C1E); }
    public static int surface2(Context c) { return c(c, 0xFFF2F2F7, 0xFF2C2C2E); }
    public static int ink(Context c) { return c(c, 0xFF1D1D1F, 0xFFF2F2F7); }
    public static int ink2(Context c) { return c(c, 0xFF8A8A8E, 0xFF98989F); }
    public static int divider(Context c) { return c(c, 0xFFECECEC, 0xFF38383A); }
    public static int blue(Context c) { return Prefs.settings(c).accentColor; }
    public static int blueSoft(Context c) {
        int a = Prefs.settings(c).accentColor;
        return dark(c) ? blend(a, 0xFF000000, 0.72f) : blend(a, 0xFFFFFFFF, 0.86f);
    }
    public static int yellow(Context c) { return 0xFFFFD60A; }
    public static int green(Context c) { return 0xFF34C759; }
    public static int red(Context c) { return 0xFFFF453A; }
    public static int orange(Context c) { return 0xFFF09A38; }
    public static int orangeSoft(Context c) { return c(c, 0xFFFFF1DD, 0xFF3A2E1E); }
    public static int purple(Context c) { return 0xFF7C3AED; }
    public static int paper(Context c) { return c(c, 0xFFFFFBF0, 0xFF1E1C18); }

    public static int blend(int c1, int c2, float ratio) {
        int r = (int) (Color.red(c1) * (1 - ratio) + Color.red(c2) * ratio);
        int g = (int) (Color.green(c1) * (1 - ratio) + Color.green(c2) * ratio);
        int b = (int) (Color.blue(c1) * (1 - ratio) + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }

    public static int withAlpha(int color, float alpha) {
        int a = Math.round(255 * Math.max(0, Math.min(1, alpha)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(Context c, int color, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setStroke(dp(c, 1), stroke);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable pill(Context c, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(999);
        return d;
    }

    public static GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    /** Glass-like translucent card background respecting opacity setting. */
    public static GradientDrawable cardBg(Context c, float radiusDp) {
        Prefs.Settings s = Prefs.settings(c);
        int base = surface(c);
        int color = withAlpha(base, Math.max(0.55f, s.opacity));
        GradientDrawable d = round(c, color, radiusDp);
        d.setStroke(dp(c, 1), dark(c) ? withAlpha(0xFFFFFFFF, 0.07f) : withAlpha(0xFF000000, 0.05f));
        return d;
    }

    public static GradientDrawable gradientBtn(Context c, float radiusDp) {
        int base = blue(c);
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{blend(base, 0xFFFFFFFF, 0.12f), base, blend(base, 0xFF000000, 0.18f)});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static TextView tv(Context c, CharSequence text, float sp, int color) {
        return tv(c, text, sp, color, Typeface.NORMAL);
    }

    public static TextView tv(Context c, CharSequence text, float sp, int color, int style) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", style));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(c, 3), 1f);
        return t;
    }

    /** iOS-like touch feedback: rounded ripple over any base drawable. */
    public static Drawable pressable(Context c, Drawable base, float radiusDp) {
        try {
            android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
            mask.setCornerRadius(dp(c, radiusDp));
            mask.setColor(Color.WHITE);
            android.content.res.ColorStateList scl =
                    android.content.res.ColorStateList.valueOf(withAlpha(0xFF607080, 0.16f));
            return new android.graphics.drawable.RippleDrawable(scl, base, mask);
        } catch (Throwable t) { return base; }
    }

    /** Overshoot spring for scale-in entrances (iOS-like bounce). */
    public static android.view.animation.Interpolator spring(float tension) {
        return new android.view.animation.OvershootInterpolator(tension);
    }

    public static android.view.animation.Interpolator easeOut() {
        return new android.view.animation.DecelerateInterpolator(1.8f);
    }

    /** Touch-down scale feedback that never consumes the event (click still fires). */
    public static View.OnTouchListener pressTouch() {
        return new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(220)
                                .setInterpolator(spring(2.0f)).start();
                        break;
                }
                return false;
            }
        };
    }

    /** Ticket-like press feedback: quick scale down + spring back (companion to ripple). */
    public static void pressScale(View v, float to) {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(1f); v.setScaleY(1f);
        v.animate().scaleX(to).scaleY(to).setDuration(90)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(210)
                        .setInterpolator(spring(2.1f)).start()).start();
    }

    /** Run an entrance stagger over all direct children of a container. */
    public static void staggerIn(final ViewGroup g, final int startDelayMs, final int stepMs,
                                 final float fromTransYdp, final long durationMs) {
        if (g == null) return;
        Context c = g.getContext();
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            ch.setAlpha(0f);
            ch.setTranslationY(dp(c, fromTransYdp));
            ch.animate().alpha(1f).translationY(0f).setDuration(durationMs)
                    .setStartDelay(startDelayMs + stepMs * i)
                    .setInterpolator(easeOut()).start();
        }
    }

    public static LinearLayout iconBtn(Context c, int iconRes, String text, boolean primary, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        row.setBackground(pressable(c, primary ? gradientBtn(c, 14) : round(c, surface2(c), 14), 14));
        row.setMinimumHeight(dp(c, 44));
        row.setElevation(dp(c, primary ? 2 : 0));
        int tint = primary ? Color.WHITE : ink(c);
        if (iconRes != 0) {
            row.addView(Icon.view(c, iconRes, 16, tint));
            row.addView(hspace(c, 6));
        }
        row.addView(tv(c, text, 14, tint, Typeface.BOLD));
        row.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            pressScale(v, 0.96f);
            if (l != null) l.onClick(v);
        });
        row.setClickable(true);
        return row;
    }

    public static LinearLayout iconTextRow(Context c, int iconRes, String text, int tint, float sp) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (iconRes != 0) {
            row.addView(Icon.view(c, iconRes, 16, tint));
            row.addView(hspace(c, 6));
        }
        row.addView(tv(c, text, sp, tint, Typeface.BOLD));
        return row;
    }

    public static TextView button(Context c, String text, boolean primary, View.OnClickListener l) {
        TextView t = tv(c, text, 14, primary ? Color.WHITE : ink(c), Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        t.setBackground(pressable(c, round(c, primary ? blue(c) : surface2(c), 12), 12));
        t.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            pressScale(v, 0.95f);
            if (l != null) l.onClick(v);
        });
        t.setMinHeight(dp(c, 42));
        return t;
    }

    public static LinearLayout card(Context c, int padDp) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, padDp), dp(c, padDp), dp(c, padDp), dp(c, padDp));
        l.setBackground(cardBg(c, 20));
        l.setElevation(dp(c, 1));
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            l.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
            l.setClipToOutline(false);
        }
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static View vspace(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dp)));
        return v;
    }

    public static View hspace(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, dp), 1));
        return v;
    }

    public static TextView title(Context c, String s) {
        TextView t = tv(c, s, 24, ink(c), Typeface.BOLD);
        t.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 10));
        return t;
    }

    public static TextView label(Context c, String s) {
        TextView t = tv(c, s, 12, ink2(c), Typeface.BOLD);
        t.setPadding(dp(c, 4), dp(c, 12), dp(c, 4), dp(c, 6));
        return t;
    }

    /** Optional background image layer added behind content. Returns null when none. */
    public static FrameLayout decorateBackground(Context c, FrameLayout root, boolean allowOverlayBg) {
        Prefs.Settings s = Prefs.settings(c);
        if (s.bgImage == null || s.bgImage.isEmpty()) return root;
        if (!allowOverlayBg && !s.bgMain) return root;
        if (allowOverlayBg && !s.bgOverlay) return root;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(s.bgImage, bounds);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxDim / (sample * 2) >= 1440) sample *= 2;
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(s.bgImage, opts);
            if (bmp == null) return root;
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bmp);
            iv.setAlpha(1f);
            root.addView(iv, 0, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            View dim = new View(c);
            dim.setBackgroundColor(withAlpha(0xFF000000, s.bgDim));
            root.addView(dim, 1, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } catch (Exception ignored) {}
        return root;
    }

    /** Circle avatar-like rounded image (for custom ball icon or cover). */
    public static Drawable circleBitmap(Bitmap bmp) {
        Bitmap output = Bitmap.createBitmap(bmp.getWidth(), bmp.getHeight(), Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(output);
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        canvas.drawCircle(bmp.getWidth() / 2f, bmp.getHeight() / 2f, Math.min(bmp.getWidth(), bmp.getHeight()) / 2f, paint);
        paint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(bmp, 0, 0, paint);
        return new BitmapDrawable(output);
    }
}
