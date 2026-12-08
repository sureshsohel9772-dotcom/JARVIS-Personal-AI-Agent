package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.util.Log;

public class JarvisAccessibilityService extends AccessibilityService {

    private static JarvisAccessibilityService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.d("JARVIS", "Accessibility Service Connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;

        Log.d("JARVIS",
            "App Event: " + event.getPackageName());
    }

    @Override
    public void onInterrupt() {
        Log.d("JARVIS", "Service Interrupted");
    }

    public static boolean isServiceRunning() {
        return instance != null;
    }

    public static void clickNode(AccessibilityNodeInfo node) {
        if (node != null && node.isClickable()) {
            node.performAction(
                AccessibilityNodeInfo.ACTION_CLICK
            );
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }
}
