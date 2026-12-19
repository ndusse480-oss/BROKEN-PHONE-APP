package com.example.phoneremote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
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
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

public class ScreenCaptureService extends Service {

    public static final String ACTION_STOP = "com.example.phoneremote.STOP_SCREEN";
    public static final int SCREEN_PORT = 8766;
    private static final String CHANNEL_ID = "screen_sharing";
    private static final int NOTIFICATION_ID = 1001;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private volatile byte[] latestFrame;
    private volatile long latestFrameVersion = 0;
    private long lastCaptureTime = 0;
    private int captureWidth;
    private int captureHeight;

    // Reusable buffers to eliminate GC stutter and speed up mirroring
    private Bitmap reusableRowBitmap;
    private ByteArrayOutputStream jpegOutput = new ByteArrayOutputStream(65536);

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra("data", Intent.class)
                : intent.getParcelableExtra("data");
        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        createNotificationChannel();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        if (captureThread == null) {
            captureThread = new HandlerThread("ScreenCaptureThread");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());
        }

        if (!running) {
            running = true;
            startFrameServer();
        }
        restartProjection(resultCode, data);
        return START_NOT_STICKY;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Screen Sharing", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent stopIntent = new Intent(this, ScreenCaptureService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this, 0, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setContentTitle("Phone Remote")
                .setContentText("Sharing broken phone screen (Fast Mode)")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
                .setOngoing(true)
                .build();
    }

    private void restartProjection(int resultCode, Intent data) {
        releaseProjection();

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            stopSelf();
            return;
        }

        mediaProjection = manager.getMediaProjection(resultCode, data);
        if (mediaProjection == null) {
            stopSelf();
            return;
        }

        mediaProjection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                releaseProjection();
            }
        }, new Handler(Looper.getMainLooper()));

        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) {
            Display display = wm.getDefaultDisplay();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                display.getRealMetrics(metrics);
            } else {
                display.getMetrics(metrics);
            }
        } else {
            metrics = getResources().getDisplayMetrics();
        }

        // 360px wide gives crisp, fast, low-latency mirroring over Wi-Fi/hotspot
        captureWidth = 360;
        captureHeight = Math.max(2, captureWidth * metrics.heightPixels / Math.max(1, metrics.widthPixels));
        if (captureHeight % 2 != 0) captureHeight++;

        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2);
        imageReader.setOnImageAvailableListener(this::captureLatestImage, captureHandler);

        virtualDisplay = mediaProjection.createVirtualDisplay(
                "PhoneRemoteScreen",
                captureWidth,
                captureHeight,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(),
                null,
                captureHandler);
    }

    private void captureLatestImage(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            long now = System.currentTimeMillis();
            // ~20 FPS target (50ms interval) instead of 7 FPS
            if (now - lastCaptureTime < 50) return;
            lastCaptureTime = now;

            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowWidth = rowStride / Math.max(1, pixelStride);

            if (reusableRowBitmap == null
                    || reusableRowBitmap.getWidth() != rowWidth
                    || reusableRowBitmap.getHeight() != captureHeight) {
                if (reusableRowBitmap != null && !reusableRowBitmap.isRecycled()) {
                    reusableRowBitmap.recycle();
                }
                reusableRowBitmap = Bitmap.createBitmap(rowWidth, captureHeight, Bitmap.Config.ARGB_8888);
            }

            buffer.rewind();
            reusableRowBitmap.copyPixelsFromBuffer(buffer);

            Bitmap frameBitmap = (rowWidth == captureWidth)
                    ? reusableRowBitmap
                    : Bitmap.createBitmap(reusableRowBitmap, 0, 0, captureWidth, captureHeight);

            jpegOutput.reset();
            frameBitmap.compress(Bitmap.CompressFormat.JPEG, 42, jpegOutput);
            if (frameBitmap != reusableRowBitmap) {
                frameBitmap.recycle();
            }

            latestFrame = jpegOutput.toByteArray();
            latestFrameVersion++;
        } catch (Exception ignored) {
        } finally {
            if (image != null) image.close();
        }
    }

    private void startFrameServer() {
        new Thread(() -> {
            try {
                serverSocket = new ServerSocket();
                serverSocket.setReuseAddress(true);
                serverSocket.bind(new InetSocketAddress(SCREEN_PORT));
                while (running) {
                    Socket client = serverSocket.accept();
                    client.setTcpNoDelay(true);
                    sendFramesToClient(client);
                }
            } catch (Exception ignored) {
            }
        }).start();
    }

    private void sendFramesToClient(Socket client) {
        new Thread(() -> {
            long sentVersion = 0;
            try {
                DataOutputStream output = new DataOutputStream(new BufferedOutputStream(client.getOutputStream(), 32768));
                while (running && !client.isClosed()) {
                    byte[] frame = latestFrame;
                    long version = latestFrameVersion;
                    if (frame != null && version != sentVersion) {
                        output.writeInt(frame.length);
                        output.write(frame);
                        output.flush();
                        sentVersion = version;
                    } else {
                        Thread.sleep(16);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try { client.close(); } catch (Exception ignored) {}
            }
        }).start();
    }

    private void releaseProjection() {
        if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; }
        if (imageReader != null) { imageReader.close(); imageReader = null; }
        if (mediaProjection != null) { mediaProjection.stop(); mediaProjection = null; }
        if (reusableRowBitmap != null && !reusableRowBitmap.isRecycled()) {
            reusableRowBitmap.recycle();
            reusableRowBitmap = null;
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        releaseProjection();
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
        }
        super.onDestroy();
    }
}
