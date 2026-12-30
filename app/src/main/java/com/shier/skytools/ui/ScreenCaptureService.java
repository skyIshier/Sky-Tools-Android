// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import com.shier.skytools.R;

/**
 * Holds a MediaProjection and exposes a method to grab a single screen frame.
 * Requires the user to grant screen capture via MediaProjection consent dialog.
 */
public class ScreenCaptureService extends Service {
    private static final String CHANNEL_ID = "sky_capture";
    private static final int NOTIFY_ID = 4202;
    private static ScreenCaptureService instance;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int width, height, density;
    private HandlerThread thread;
    private Handler handler;

    public static ScreenCaptureService get() { return instance; }
    public static boolean isReady() { return instance != null && instance.imageReader != null; }

    public interface FrameCallback { void onFrame(Bitmap bmp); }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        thread = new HandlerThread("sky-capture");
        thread.start();
        handler = new Handler(thread.getLooper());
        startForegroundCompat();
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "SkyTools屏幕识别", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        b.setContentTitle("SkyTools").setContentText("屏幕识别已就绪").setSmallIcon(R.drawable.ic_stat).setOngoing(true);
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } catch (Exception e) { startForeground(NOTIFY_ID, n); }
        } else {
            startForeground(NOTIFY_ID, n);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("resultCode")) {
            int resultCode = intent.getIntExtra("resultCode", 0);
            Intent data = intent.getParcelableExtra("data");
            setupProjection(resultCode, data);
        }
        return START_NOT_STICKY;
    }

    private void setupProjection(int resultCode, Intent data) {
        if (data == null) return;
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) return;
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { releaseProjection(); }
            }, handler);
            DisplayMetrics dm = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
            width = dm.widthPixels; height = dm.heightPixels; density = dm.densityDpi;
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
            virtualDisplay = projection.createVirtualDisplay("sky_capture", width, height, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader.getSurface(), null, handler);
        } catch (Exception e) {
            imageReader = null;
        }
    }

    public boolean hasProjection() { return projection != null; }

    /** Grab one frame (async) on the main thread callback. */
    public void grab(final FrameCallback callback) {
        if (imageReader == null) { callback.onFrame(null); return; }
        handler.post(() -> {
            Image img = null;
            Bitmap bmp = null;
            try {
                long start = System.currentTimeMillis();
                while (img == null && System.currentTimeMillis() - start < 1500) {
                    img = imageReader.acquireLatestImage();
                    if (img == null) Thread.sleep(50);
                }
                if (img != null) {
                    Image.Plane[] planes = img.getPlanes();
                    java.nio.ByteBuffer buf = planes[0].getBuffer();
                    int pixelStride = planes[0].getPixelStride();
                    int rowStride = planes[0].getRowStride();
                    int rowPadding = rowStride - pixelStride * width;
                    Bitmap raw = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
                    raw.copyPixelsFromBuffer(buf);
                    bmp = Bitmap.createBitmap(raw, 0, 0, width, height);
                    raw.recycle();
                    img.close();
                }
            } catch (Exception ignored) {}
            final Bitmap out = bmp;
            handler.post(() -> callback.onFrame(out));
        });
    }

    /** Release projection resources; foreground service stops. */
    public void releaseProjection() {
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        try { if (imageReader != null) imageReader.close(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        virtualDisplay = null; imageReader = null; projection = null;
    }

    @Override
    public void onDestroy() {
        releaseProjection();
        if (thread != null) thread.quitSafely();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
