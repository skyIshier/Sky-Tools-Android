// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import com.shier.skytools.core.Prefs;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.function.Consumer;

/** Launches system photo picker and copies the chosen image into app-private storage. */
public class ImagePickerActivity extends Activity {
    public static final String EXTRA_TARGET = "target";   // "background" | "ballicon" | "quickicon"
    public static final String EXTRA_QUICK_ID = "quickId";
    private static final int REQ = 301;
    private String target = "background";
    private String quickId = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        target = getIntent().getStringExtra(EXTRA_TARGET);
        if (target == null) target = "background";
        quickId = getIntent().getStringExtra(EXTRA_QUICK_ID);
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("image/*");
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(pick, REQ);
        } catch (Exception e) {
            try {
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.setType("image/*");
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(pick, REQ);
            } catch (Exception e2) { finish(); }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    File dir = new File(getFilesDir(), "images");
                    if (!dir.exists()) dir.mkdirs();
                    File out = new File(dir, target + "_" + System.currentTimeMillis() + ".img");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         FileOutputStream fos = new FileOutputStream(out)) {
                        if (in != null) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        }
                    }
                    if ("ballicon".equals(target)) {
                        Prefs.Settings s = Prefs.settings(this);
                        s.ballIcon = "custom";
                        s.ballIconPath = out.getAbsolutePath();
                        Prefs.saveSettings(this, s);
                    } else if ("quickicon".equals(target)) {
                        if (quickId != null) {
                            java.util.List<Prefs.QuickAction> list = Prefs.quickActions(this);
                            for (Prefs.QuickAction q : list) {
                                if (q.id.equals(quickId)) { q.icon = "custom:" + out.getAbsolutePath(); break; }
                            }
                            Prefs.saveQuickActions(this, list);
                        }
                    } else {
                        Prefs.Settings s = Prefs.settings(this);
                        s.bgImage = out.getAbsolutePath();
                        Prefs.saveSettings(this, s);
                    }
                    Intent broadcast = new Intent("com.shier.skytools.REFRESH");
                    sendBroadcast(broadcast);
                    setResult(RESULT_OK);
                } catch (Exception ignored) {}
            }
        }
        finish();
    }
}
