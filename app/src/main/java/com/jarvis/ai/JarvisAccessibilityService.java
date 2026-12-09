
package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.os.Bundle;
import android.util.Log;

import java.util.List;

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
        if (event != null) {
            Log.d("JARVIS", "App Event: " + event.getPackageName());
        }
    }

    @Override
    public void onInterrupt() {
        Log.d("JARVIS", "Service Interrupted");
    }

    public static boolean isServiceRunning() {
        return instance != null;
    }

    // Find text and click its clickable parent
    public static boolean clickByText(String text) {
        if (instance == null || text == null) return false;

        AccessibilityNodeInfo root = instance.getRootInActiveWindow();
        if (root == null) return false;

        List<AccessibilityNodeInfo> nodes =
            root.findAccessibilityNodeInfosByText(text);

        if (nodes == null) return false;

        for (AccessibilityNodeInfo node : nodes) {
            AccessibilityNodeInfo current = node;

            while (current != null) {
                if (current.isClickable()) {
                    return current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                    );
                }
                current = current.getParent();
            }
        }

        return false;
    }

    // Write text into a field using its View ID
    public static boolean setTextByViewId(String viewId, String text) {
        if (instance == null || viewId == null || text == null) {
            return false;
        }

        AccessibilityNodeInfo root = instance.getRootInActiveWindow();
        if (root == null) return false;

        List<AccessibilityNodeInfo> nodes =
            root.findAccessibilityNodeInfosByViewId(viewId);

        if (nodes == null || nodes.isEmpty()) return false;

        Bundle arguments = new Bundle();
        arguments.putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            text
        );

        return nodes.get(0).performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            arguments
        );
    }

    // Scroll the current screen forward
    public static boolean scrollForward() {
        if (instance == null) return false;

        AccessibilityNodeInfo root = instance.getRootInActiveWindow();
        if (root == null) return false;

        return scrollNode(root);
    }

    private static boolean scrollNode(AccessibilityNodeInfo node) {
        if (node == null) return false;

        if (node.isScrollable()) {
            if (node.performAction(
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            )) {
                return true;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            if (scrollNode(node.getChild(i))) {
                return true;
            }
        }

        return false;
    }

    // Android back action
    public static boolean goBack() {
        return instance != null &&
            instance.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }
}
