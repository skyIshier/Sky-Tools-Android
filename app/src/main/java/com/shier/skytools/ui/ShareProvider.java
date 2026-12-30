// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Minimal file provider that exposes generated share screenshots from cacheDir/share. */
public class ShareProvider extends ContentProvider {
    public static final String PATH = "share";

    public static String authority(Context c) { return c.getPackageName() + ".share"; }

    public static File dir(Context c) {
        File d = new File(c.getCacheDir(), PATH);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static Uri uriFor(Context c, String name) {
        return new Uri.Builder().scheme("content").authority(authority(c)).appendPath(name).build();
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }

    @Override public String getType(Uri uri) { return "image/png"; }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context c = getContext();
        String name = uri.getLastPathSegment();
        if (c == null || name == null || name.contains("..") || name.contains("/")) throw new FileNotFoundException("bad name");
        File f = new File(dir(c), name);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
