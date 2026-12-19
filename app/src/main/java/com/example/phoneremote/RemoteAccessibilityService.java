package com.example.phoneremote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

public class RemoteAccessibilityService extends AccessibilityService {

    public static RemoteAccessibilityService instance;
    public static volatile String lastGestureStatus = "Idle";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        lastGestureStatus = "Connected";
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        lastGestureStatus = "Unbound";
        return super.onUnbind(intent);
    }

    private int[] getRealScreenSize() {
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
        return new int[]{Math.max(1, metrics.widthPixels), Math.max(1, metrics.heightPixels)};
    }

    private float clamp01(float v) {
        return Math.max(0.01f, Math.min(0.99f, v));
    }

    private float toX(float normalizedX) {
        return clamp01(normalizedX) * getRealScreenSize()[0];
    }

    private float toY(float normalizedY) {
        return clamp01(normalizedY) * getRealScreenSize()[1];
    }

    private void runGesture(GestureDescription gesture, String label) {
        mainHandler.post(() -> {
            boolean queued = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    lastGestureStatus = label + ": OK";
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    lastGestureStatus = label + ": CANCELLED";
                }
            }, mainHandler);
            if (!queued) {
                lastGestureStatus = label + ": NOT_QUEUED";
            }
        });
    }

    public void tap(float x, float y) {
        Path path = new Path();
        path.moveTo(toX(x), toY(y));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80))
                .build();
        runGesture(gesture, "TAP");
    }

    public void longPress(float x, float y, long durationMs) {
        long clampedDuration = Math.max(550L, Math.min(durationMs, 3000L));
        Path path = new Path();
        float px = toX(x);
        float py = toY(y);
        path.moveTo(px, py);
        // Tiny sub-pixel micro-line helps some OEMs recognize a true stationary press-and-hold
        path.lineTo(px + 0.5f, py + 0.5f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, clampedDuration))
                .build();
        runGesture(gesture, "LONG(" + clampedDuration + "ms)");
    }

    public void swipe(float x1, float y1, float x2, float y2) {
        Path path = new Path();
        path.moveTo(toX(x1), toY(y1));
        path.lineTo(toX(x2), toY(y2));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 260))
                .build();
        runGesture(gesture, "SWIPE");
    }

    public void back() {
        performGlobalAction(GLOBAL_ACTION_BACK);
    }

    public void home() {
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    public void recents() {
        performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}
