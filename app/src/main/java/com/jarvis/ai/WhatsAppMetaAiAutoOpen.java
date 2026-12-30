package com.jarvis.ai;

import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** One explicitly authorized app launch and at most one dedicated Meta AI entry tap.
 * No chat-list item selection, search, message reads or account/profile switching.
 * Android may not expose a separately cloned profile to the current application.
 */
final class WhatsAppMetaAiAutoOpen {
    private WhatsAppMetaAiAutoOpen() {}

    static boolean isDedicatedEntry(String id, CharSequence desc, boolean clickable) {
        if (!clickable || id == null || desc == null || !id.startsWith("com.whatsapp:id/")) return false;
        String name = id.substring("com.whatsapp:id/".length()).toLowerCase(Locale.ROOT);
        String label = desc.toString().trim().toLowerCase(Locale.ROOT);
        return (label.equals("meta ai") || label.equals("ask meta ai") || label.equals("open meta ai"))
            && (name.contains("meta_ai") || name.contains("metaai"))
            && (name.contains("button") || name.contains("fab") || name.contains("tab")
                || name.contains("shortcut") || name.contains("entry"));
    }

    static String open(JarvisAccessibilityService service, BooleanSupplier authorized)
        throws InterruptedException {
        if (!authorized.getAsBoolean()) return "CANCELLED";
        if (!WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) {
            AccessibilityNodeInfo current = service.getRootInActiveWindow();
            String pkg = "";
            try {
                if (current != null && current.getPackageName() != null)
                    pkg = current.getPackageName().toString();
            } finally { JarvisAccessibilityService.safeRecycle(current); }
            // Do not steal foreground from unrelated apps or the lock screen.
            if (!"com.facebook.stella".equals(pkg) && !"com.meta.ai".equals(pkg)
                && !"com.jarvis.ai".equals(pkg)) return "FOREGROUND_NOT_AUTHORIZED";
            Intent launch = service.getPackageManager().getLaunchIntentForPackage("com.whatsapp");
            if (launch == null) return "WHATSAPP_PROFILE_NOT_LAUNCHABLE";
            if (!authorized.getAsBoolean()) return "CANCELLED";
            try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                launch.setPackage("com.whatsapp");
                service.startActivity(launch);
            } catch (RuntimeException denied) { return "WHATSAPP_LAUNCH_BLOCKED"; }
        }

        long deadline = SystemClock.elapsedRealtime() + 15000L;
        boolean tapped = false;
        while (authorized.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
            if (root != null) {
                try {
                    Rect bounds = new Rect();
                    root.getBoundsInScreen(bounds);
                    if (!bounds.isEmpty()) {
                        WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(
                            root, bounds.top + (int)(bounds.height() * 0.15f));
                        if (header.meta && header.badge) return "META_CHAT_VERIFIED";
                        // Do not tap in a conversation having a Meta-like header without proof.
                        if (!header.meta && !tapped && authorized.getAsBoolean()) {
                            AccessibilityNodeInfo entry = uniqueDedicatedEntry(root);
                            try {
                                if (entry != null && authorized.getAsBoolean() && entry.refresh()
                                    && entry.isVisibleToUser() && entry.isEnabled()
                                    && isDedicatedEntry(entry.getViewIdResourceName(),
                                        entry.getContentDescription(), entry.isClickable())) {
                                    // Consume before dispatch; never repeat an uncertain tap.
                                    tapped = true;
                                    entry.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                                }
                            } finally { JarvisAccessibilityService.safeRecycle(entry); }
                        }
                    }
                } finally { JarvisAccessibilityService.safeRecycle(root); }
            }
            Thread.sleep(500L);
        }
        return authorized.getAsBoolean() ? "META_CHAT_NOT_VERIFIED" : "CANCELLED";
    }

    private static AccessibilityNodeInfo uniqueDedicatedEntry(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(AccessibilityNodeInfo.obtain(root));
        AccessibilityNodeInfo found = null;
        int count = 0, visited = 0;
        try {
            while (!queue.isEmpty() && visited++ < 260) {
                AccessibilityNodeInfo n = queue.removeFirst();
                try {
                    if (n.isVisibleToUser() && n.isEnabled() && !n.isEditable()
                        && isDedicatedEntry(n.getViewIdResourceName(), n.getContentDescription(), n.isClickable())) {
                        count++;
                        if (found == null) found = AccessibilityNodeInfo.obtain(n);
                    }
                    for (int i = 0; i < n.getChildCount() && queue.size() < 260 - visited; i++) {
                        AccessibilityNodeInfo child = n.getChild(i);
                        if (child != null) queue.addLast(child);
                    }
                } finally { JarvisAccessibilityService.safeRecycle(n); }
            }
            if (count != 1 || !queue.isEmpty()) return null;
            AccessibilityNodeInfo result = found; found = null; return result;
        } finally {
            while (!queue.isEmpty()) JarvisAccessibilityService.safeRecycle(queue.removeFirst());
            JarvisAccessibilityService.safeRecycle(found);
        }
    }
}
