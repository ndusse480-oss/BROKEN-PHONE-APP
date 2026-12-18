package com.example.phoneremote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;

public class RemoteAccessibilityService extends AccessibilityService {

    public static RemoteAccessibilityService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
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
        return super.onUnbind(intent);
    }

    private float toX(float normalizedX) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return normalizedX * metrics.widthPixels;
    }

    private float toY(float normalizedY) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return normalizedY * metrics.heightPixels;
    }

    public void tap(float x, float y) {
        Path path = new Path();
        path.moveTo(toX(x), toY(y));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80))
                .build();
        dispatchGesture(gesture, null, null);
    }

    public void longPress(float x, float y) {
        Path path = new Path();
        path.moveTo(toX(x), toY(y));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 650))
                .build();
        dispatchGesture(gesture, null, null);
    }

    public void swipe(float x1, float y1, float x2, float y2) {
        Path path = new Path();
        path.moveTo(toX(x1), toY(y1));
        path.lineTo(toX(x2), toY(y2));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 300))
                .build();
        dispatchGesture(gesture, null, null);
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
