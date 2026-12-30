// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Helper to render bundled vector icons with proper tint and size (SVG-style paths). */
public final class Icon {
    private Icon() {}

    public static ImageView view(Context c, int res, float dp, int tint) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            iv.setImageTintList(android.content.res.ColorStateList.valueOf(tint));
        }
        int sz = Ui.dp(c, dp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        iv.setPadding(Ui.dp(c, 1), Ui.dp(c, 1), Ui.dp(c, 1), Ui.dp(c, 1));
        return iv;
    }

    public static Drawable drawable(Context c, int res, int tint) {
        Drawable d = c.getDrawable(res);
        if (d != null) {
            d = d.mutate();
            if (android.os.Build.VERSION.SDK_INT >= 21) d.setTint(tint);
        }
        return d;
    }
}
