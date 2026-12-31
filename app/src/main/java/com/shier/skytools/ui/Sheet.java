// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shier.skytools.R;

/**
 * iOS-style action sheet / alert built from scratch to replace the default
 * Material AlertDialog. Sheets slide up from the bottom with a gentle spring,
 * rows have ripple + haptic feedback and a blue checkmark on the selected item.
 */
public final class Sheet {
    private Sheet() {}

    /** Dialog whose dismiss() plays a slide-down/fade before the window goes away. */
    static final class SheetDialog extends Dialog {
        View wrap, dim;
        boolean dismissing;

        SheetDialog(Activity a) {
            super(a, android.R.style.Theme_Translucent_NoTitleBar);
        }

        @Override public void dismiss() {
            if (dismissing) return;
            if (wrap == null || dim == null) { super.dismiss(); return; }
            dismissing = true;
            wrap.animate().translationY(Ui.dp(getContext(), 80)).alpha(0f).setDuration(170)
                    .setInterpolator(new AccelerateInterpolator(1.3f))
                    .withEndAction(() -> { try { super.dismiss(); } catch (Throwable ignored) {} }).start();
            dim.animate().alpha(0f).setDuration(170).start();
        }
    }

    public static final class Builder {
        private final Activity activity;
        private String title;
        private String message;
        private View view;
        private String[] items;
        private String[] singleItems;
        private int singleChecked = -1;
        private DialogInterface.OnClickListener itemsListener;
        private DialogInterface.OnClickListener singleListener;
        private String positiveText, negativeText, neutralText;
        private DialogInterface.OnClickListener positiveListener, negativeListener, neutralListener;

        public Builder(Activity a) { this.activity = a; }

        public Builder setTitle(String t) { this.title = t; return this; }
        public Builder setMessage(String m) { this.message = m; return this; }
        public Builder setView(View v) { this.view = v; return this; }

        public Builder setItems(String[] labels, DialogInterface.OnClickListener l) {
            this.items = labels; this.itemsListener = l; return this;
        }

        public Builder setSingleChoiceItems(String[] labels, int checked, DialogInterface.OnClickListener l) {
            this.singleItems = labels; this.singleChecked = checked; this.singleListener = l; return this;
        }

        public Builder setPositiveButton(String text, DialogInterface.OnClickListener l) {
            this.positiveText = text; this.positiveListener = l; return this;
        }

        public Builder setNegativeButton(String text, DialogInterface.OnClickListener l) {
            this.negativeText = text; this.negativeListener = l; return this;
        }

        public Builder setNeutralButton(String text, DialogInterface.OnClickListener l) {
            this.neutralText = text; this.neutralListener = l; return this;
        }

        public Dialog show() {
            final Activity a = activity;
            final SheetDialog dialog = new SheetDialog(a);
            final FrameLayout dim = new FrameLayout(a);
            dim.setBackgroundColor(0x66000000);
            dim.setClickable(true);

            final LinearLayout wrap = new LinearLayout(a);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setPadding(Ui.dp(a, 12), Ui.dp(a, 0), Ui.dp(a, 12), Ui.dp(a, 26));
            wrap.setClickable(true);

            final boolean alertStyle = message != null && items == null && singleItems == null && view == null;
            final LinearLayout card = Ui.col(a);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Ui.surface(a));
            cardBg.setCornerRadius(Ui.dp(a, 20));
            cardBg.setStroke(Ui.dp(a, 1), Ui.dark(a) ? Ui.withAlpha(0xFFFFFFFF, 0.08f) : Ui.withAlpha(0xFF000000, 0.06f));
            card.setBackground(cardBg);
            card.setElevation(Ui.dp(a, 8));

            if (alertStyle) {
                if (!TextUtils.isEmpty(title)) {
                    TextView tt = Ui.tv(a, title, 17, Ui.ink(a), android.graphics.Typeface.BOLD);
                    tt.setGravity(Gravity.CENTER);
                    tt.setPadding(Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 4));
                    card.addView(tt);
                }
                if (!TextUtils.isEmpty(message)) {
                    TextView mm = Ui.tv(a, message, 13, Ui.ink2(a));
                    mm.setGravity(Gravity.CENTER);
                    mm.setPadding(Ui.dp(a, 18), Ui.dp(a, 6), Ui.dp(a, 18), Ui.dp(a, 16));
                    card.addView(mm);
                }
                card.addView(hairline(a));
                card.addView(buttonRow(a, dialog));
            } else {
                if (!TextUtils.isEmpty(title)) {
                    TextView tt = Ui.tv(a, title, 17, Ui.ink(a), android.graphics.Typeface.BOLD);
                    tt.setPadding(Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 8));
                    card.addView(tt);
                }
                if (view != null) {
                    view.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 10));
                    card.addView(view);
                }
                String[] labels = items != null ? items : singleItems;
                final DialogInterface.OnClickListener listener = items != null ? itemsListener : singleListener;
                final boolean choice = singleItems != null;
                if (labels != null) {
                    ScrollView sc = new ScrollView(a);
                    sc.setVerticalScrollBarEnabled(false);
                    LinearLayout list = Ui.col(a);
                    for (int i = 0; i < labels.length; i++) {
                        final int idx = i;
                        boolean selected = choice && i == singleChecked;
                        LinearLayout row = Ui.row(a);
                        row.setMinimumHeight(Ui.dp(a, 50));
                        row.setPadding(Ui.dp(a, 18), Ui.dp(a, 13), Ui.dp(a, 18), Ui.dp(a, 13));
                        row.setBackground(Ui.pressable(a, Ui.round(a, Color.TRANSPARENT, 14), 14));
                        TextView lb = Ui.tv(a, labels[i], 16, selected ? Ui.blue(a) : Ui.ink(a),
                                selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                        row.addView(lb, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                        if (selected) row.addView(Icon.view(a, R.drawable.ic_check, 16, Ui.blue(a)));
                        row.setOnClickListener(v -> {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                            dialog.dismiss();
                            if (listener != null) listener.onClick(dialog, idx);
                        });
                        list.addView(row);
                        if (i < labels.length - 1) {
                            View h = new View(a);
                            h.setBackgroundColor(Ui.divider(a));
                            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(a, 1)));
                            hp.setMargins(Ui.dp(a, 18), 0, Ui.dp(a, 18), 0);
                            list.addView(h, hp);
                        }
                    }
                    sc.addView(list);
                    // 列表高度：按内容自适应，最多屏幕 62%；超出可滚动（之前固定 500dp 在矮屏上会被裁掉）
                    int screenH = a.getResources().getDisplayMetrics().heightPixels;
                    int maxH = Math.round(screenH * 0.62f);
                    int rowH = Ui.dp(a, 50);
                    int contentH = Math.min(maxH, labels.length * rowH + Ui.dp(a, 4));
                    sc.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                            Math.max(Ui.dp(a, 120), contentH)));
                    sc.setVerticalScrollBarEnabled(true);
                    card.addView(sc);
                }
                if (!TextUtils.isEmpty(positiveText) || !TextUtils.isEmpty(neutralText)) {
                    card.addView(hairline(a));
                    if (!TextUtils.isEmpty(positiveText) && !TextUtils.isEmpty(neutralText)) {
                        // two actions side by side: neutral (left) + positive (right)
                        card.addView(buttonRow(a, dialog));
                    } else {
                        boolean pos = !TextUtils.isEmpty(positiveText);
                        String text = pos ? positiveText : neutralText;
                        int color = pos ? Ui.blue(a) : Ui.ink2(a);
                        int which = pos ? DialogInterface.BUTTON_POSITIVE : DialogInterface.BUTTON_NEUTRAL;
                        TextView btn = Ui.tv(a, text, 16, color, android.graphics.Typeface.BOLD);
                        btn.setGravity(Gravity.CENTER);
                        btn.setMinHeight(Ui.dp(a, 50));
                        btn.setBackground(Ui.pressable(a, Ui.round(a, Color.TRANSPARENT, 14), 14));
                        btn.setOnClickListener(v -> {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                            dialog.dismiss();
                            if (pos) {
                                if (positiveListener != null) positiveListener.onClick(dialog, which);
                            } else if (neutralListener != null) {
                                neutralListener.onClick(dialog, which);
                            }
                        });
                        card.addView(btn);
                    }
                }
            }
            wrap.addView(card);

            if (!alertStyle && negativeText != null) {
                View gap = new View(a);
                wrap.addView(gap, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(a, 8)));
                LinearLayout cancelCard = Ui.col(a);
                GradientDrawable cbg = new GradientDrawable();
                cbg.setColor(Ui.surface(a));
                cbg.setCornerRadius(Ui.dp(a, 16));
                cancelCard.setBackground(cbg);
                cancelCard.setElevation(Ui.dp(a, 6));
                TextView neg = Ui.tv(a, negativeText, 16, Ui.ink(a), android.graphics.Typeface.BOLD);
                neg.setGravity(Gravity.CENTER);
                neg.setMinHeight(Ui.dp(a, 50));
                neg.setBackground(Ui.pressable(a, Ui.round(a, Color.TRANSPARENT, 14), 14));
                neg.setOnClickListener(v -> {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    dialog.dismiss();
                    if (negativeListener != null) negativeListener.onClick(dialog, DialogInterface.BUTTON_NEGATIVE);
                });
                cancelCard.addView(neg);
                wrap.addView(cancelCard);
            }

            dim.addView(wrap, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            dim.setOnClickListener(v -> dialog.dismiss());

            dialog.setContentView(dim, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                w.setGravity(Gravity.BOTTOM);
                w.setDimAmount(0f);
                if (view != null) {
                    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
                }
            }
            dialog.wrap = wrap;
            dialog.dim = dim;
            dialog.show();

            dim.setAlpha(0f);
            dim.animate().alpha(1f).setDuration(180).start();
            wrap.setAlpha(0f);
            wrap.setTranslationY(Ui.dp(a, 70));
            wrap.animate().alpha(1f).translationY(0f).setDuration(280)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();

            if (view != null) {
                view.postDelayed(() -> {
                    View f = view.findFocus();
                    if (f != null) {
                        android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod.InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(f, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                    }
                }, 220);
            }
            return dialog;
        }

        private View buttonRow(final Activity a, final SheetDialog dialog) {
            LinearLayout row = Ui.row(a);
            row.setMinimumHeight(Ui.dp(a, 50));
            int added = 0;
            if (neutralText != null) {
                addSheetButton(a, dialog, row, neutralText, neutralListener, DialogInterface.BUTTON_NEUTRAL);
                added++;
            }
            if (negativeText != null) {
                if (added > 0) row.addView(dividerV(a));
                addSheetButton(a, dialog, row, negativeText, negativeListener, DialogInterface.BUTTON_NEGATIVE);
                added++;
            }
            if (positiveText != null) {
                if (added > 0) row.addView(dividerV(a));
                addSheetButton(a, dialog, row, positiveText, positiveListener, DialogInterface.BUTTON_POSITIVE);
            }
            return row;
        }

        /** One bottom-sheet action button; identical style for all slots. */
        private void addSheetButton(final Activity a, final SheetDialog dialog,
                                    LinearLayout row, String text,
                                    DialogInterface.OnClickListener l, int which) {
            TextView b = Ui.tv(a, text, 16,
                    which == DialogInterface.BUTTON_POSITIVE ? Ui.blue(a) : Ui.ink2(a),
                    android.graphics.Typeface.BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14));
            b.setBackground(Ui.pressable(a, Ui.round(a, Color.TRANSPARENT, 14), 14));
            b.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                if (l != null) l.onClick(dialog, which);
            });
            row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }

        private View dividerV(Activity a) {
            View vline = new View(a);
            vline.setBackgroundColor(Ui.divider(a));
            vline.setLayoutParams(new LinearLayout.LayoutParams(
                    Math.max(1, Ui.dp(a, 1)), Ui.dp(a, 44)));
            return vline;
        }

        private View hairline(Activity a) {
            View h = new View(a);
            h.setBackgroundColor(Ui.divider(a));
            h.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(a, 1))));
            return h;
        }
    }
}
