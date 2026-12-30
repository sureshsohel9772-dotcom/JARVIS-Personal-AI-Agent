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

        long deadline = SystemClock.elapsedRealtime() + 25000L;
        int visualAttempts = 0;
        String visualResult = "NOT_RUN";
        boolean tapped = false, homeSeen = false, entrySeen = false, clickAccepted = false, windowSeen = false;
        boolean titleSeen = false, visualBadgeSeen = false, editorReturned = false, editorHintSeen = false;
        int editorProbes = 0;
        while (authorized.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
            if (root != null) {
                windowSeen = true;
                try {
                    Rect bounds = new Rect();
                    root.getBoundsInScreen(bounds);
                    if (!bounds.isEmpty()) {
                        WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(
                            root, bounds.top + (int)(bounds.height() * 0.15f));
                        // An already-open Meta AI Image edit is NOT a chat. Resume
                        // often restores this activity after a failed download or
                        // an APK update. Close it once after two matched frames,
                        // then re-verify the actual chat before any prompt action.
                        editorHintSeen |= header.meta && header.imageEdit;
                        if (editorProbes < 3 && WhatsAppResumeOpenPolicy.mayProbeEditor(
                            authorized.getAsBoolean(),header.meta,
                            WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service)==root.getWindowId(),
                            editorReturned,tapped)) {
                            editorProbes++;
                            String recovery=service.recoverCloneImageEditForOpen(root.getWindowId(),authorized);
                            if ("EDITOR_RETURNED".equals(recovery)) {
                                editorReturned=true;
                                deadline=Math.max(deadline,SystemClock.elapsedRealtime()+18000L);
                                Thread.sleep(650L);
                                continue;
                            }
                            if ("EDITOR_SCREEN_RETRY".equals(recovery)) {
                                editorHintSeen=true;
                            } else if (!"NOT_IMAGE_EDITOR".equals(recovery)) {
                                return recovery;
                            }
                            if (header.imageEdit && editorProbes>=3)
                                return "IMAGE_EDIT_RECOVERY_NOT_VERIFIED";
                        }
                        if (header.meta && !header.imageEdit) {
                            titleSeen = true;
                            if (WhatsAppResumeOpenPolicy.mayAcceptChat(header.meta,header.imageEdit,header.badge))
                                return editorReturned?"META_CHAT_VERIFIED_AFTER_EDITOR_RETURN":"META_CHAT_VERIFIED";
                            // The visible verified tick is sometimes not exposed in the
                            // accessibility tree. Require the exact title AND two live
                            // header-only visual matches before proceeding.
                            if (authorized.getAsBoolean() && service.verifyCloneChatVisualBadge(root.getWindowId())) {
                                visualBadgeSeen = true;
                                Thread.sleep(250L);
                                if (authorized.getAsBoolean() && service.verifyCloneChatVisualBadge(root.getWindowId()))
                                    return editorReturned?"META_CHAT_VERIFIED_AFTER_EDITOR_RETURN":"META_CHAT_VERIFIED";
                            }
                        }
                        // Do not tap in a conversation having a Meta-like header without proof.
                        if (WhatsAppResumeOpenPolicy.mayOpenHome(header.meta,header.imageEdit,editorReturned,tapped)
                            && authorized.getAsBoolean() && isChatsHome(root, bounds)) {
                            homeSeen = true;
                            AccessibilityNodeInfo entry = uniqueDedicatedEntry(root, bounds);
                            try {
                                if (entry != null) entrySeen = true;
                                if (entry != null && authorized.getAsBoolean() && entry.refresh()
                                    && isEntryNode(entry, bounds) && sameHomeWindow(service, root.getWindowId())
                                    && authorized.getAsBoolean()) {
                                    // Consume before dispatch; never repeat an uncertain tap.
                                    tapped = true;
                                    clickAccepted = entry.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                                }
                            } finally { JarvisAccessibilityService.safeRecycle(entry); }
                            // Accessibility may omit the FAB entirely. Verify it on
                            // two live frames, then dispatch one scoped gesture.
                            if (!tapped && entry == null && visualAttempts++ < 4
                                && authorized.getAsBoolean()) {
                                int window = root.getWindowId();
                                WhatsAppMetaAiEntryVision.Hit first = service.findCloneHomeMetaEntry(window, authorized);
                                if (first == null) {
                                    visualResult = service.cloneHomeMetaEntryFailure();
                                    if (visualResult.contains("errorCode=2") || visualResult.contains("errorCode=6")
                                        || visualResult.contains("SecurityException")) return visualResult;
                                } else {
                                    Thread.sleep(250L);
                                    WhatsAppMetaAiEntryVision.Hit second = service.findCloneHomeMetaEntry(window, authorized);
                                    if (second == null) {
                                        visualResult = "SECOND_FRAME:" + service.cloneHomeMetaEntryFailure();
                                        if (visualResult.contains("errorCode=2") || visualResult.contains("errorCode=6")
                                            || visualResult.contains("SecurityException")) return visualResult;
                                    } else if (!first.agrees(second)) {
                                        visualResult = "VISUAL_ENTRY_UNSTABLE";
                                    } else if (authorized.getAsBoolean()) {
                                        tapped = true; // never repeat an uncertain dispatch
                                        visualResult = service.tapCloneHomeMetaEntry(window, second,
                                            SystemClock.elapsedRealtime(), authorized);
                                        clickAccepted = "GESTURE_COMPLETED".equals(visualResult);
                                        deadline = Math.max(deadline, SystemClock.elapsedRealtime()+10000L);
                                    }
                                }
                            }
                        }
                    }
                } finally { JarvisAccessibilityService.safeRecycle(root); }
            }
            Thread.sleep(500L);
        }
        if (!authorized.getAsBoolean()) return "CANCELLED";
        if (editorReturned) return "META_CHAT_NOT_VERIFIED_AFTER_EDITOR_RETURN";
        if (editorHintSeen) return "IMAGE_EDIT_RECOVERY_NOT_VERIFIED";
        if (tapped || titleSeen) return (clickAccepted || titleSeen) ?
            (!titleSeen ? "META_CHAT_TITLE_NODE_NOT_VERIFIED" : visualBadgeSeen ? "META_CHAT_BADGE_UNSTABLE" : "META_CHAT_BADGE_NOT_VERIFIED") :
            ("NOT_RUN".equals(visualResult) ? "META_AI_ENTRY_CLICK_FAILED" : visualResult);
        if (entrySeen) return "META_AI_ENTRY_STALE";
        if (homeSeen) return "NOT_RUN".equals(visualResult) ? "META_AI_ENTRY_NOT_FOUND" : visualResult;
        return windowSeen ? "WHATSAPP_HOME_NOT_VERIFIED" : "WHATSAPP_WINDOW_UNAVAILABLE";
    }

    // Only accept a small, isolated floating control in the lower-right Chats
    // surface. The exact label and geometry are independent of build-specific IDs.
    static boolean isFloatingMetaEntry(String id, CharSequence label, CharSequence clazz,
                                       boolean clickable, float left, float top,
                                       float width, float height) {
        if (!clickable || width <= 0 || height <= 0 || left < .78f || top < .48f
            || top+height > .90f || width > .19f || height > .10f || left+width > 1.01f) return false;
        String name = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (!name.isEmpty() && !name.startsWith("com.whatsapp:id/")) return false;
        if (name.contains("row") || name.contains("conversation") || name.contains("contact")
            || name.contains("avatar") || name.contains("search")) return false;
        String value = label == null ? "" : label.toString().trim().toLowerCase(Locale.ROOT);
        if (value.equals("meta ai") || value.equals("ask meta ai") || value.equals("open meta ai")
            || value.equals("chat with meta ai")) return true;
        // A known dedicated ID with a button role may be unlabeled.
        String role = clazz == null ? "" : clazz.toString().toLowerCase(Locale.ROOT);
        return value.isEmpty() && role.endsWith("button") &&
            (name.contains("meta_ai") || name.contains("metaai")) &&
            (name.contains("fab") || name.contains("button") || name.contains("shortcut"));
    }

    private static boolean isEntryNode(AccessibilityNodeInfo n, Rect bounds) {
        if (!n.isVisibleToUser() || !n.isEnabled() || n.isEditable() || n.isPassword()
            || !n.isClickable()) return false;
        Rect r = new Rect(); n.getBoundsInScreen(r);
        if (!bounds.contains(r) || r.isEmpty()) return false;
        float w = bounds.width(), h = bounds.height();
        CharSequence desc = n.getContentDescription();
        CharSequence label = desc == null || desc.length() == 0 ? n.getText() : desc;
        if (isFloatingMetaEntry(n.getViewIdResourceName(), label, n.getClassName(), true,
            (r.left-bounds.left)/w, (r.top-bounds.top)/h, r.width()/w, r.height()/h)) return true;
        // Some React layouts expose the exact AI label on the non-clickable
        // icon child, not on its clickable narrow floating parent.
        if (label != null && label.length() > 0) return false;
        if (!isFloatingMetaEntry(n.getViewIdResourceName(), "Meta AI", n.getClassName(), true,
            (r.left-bounds.left)/w, (r.top-bounds.top)/h, r.width()/w, r.height()/h)) return false;
        int matches=0;
        if(n.getChildCount()>6)return false;
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null)continue;
            try{
                Rect cb=new Rect(); child.getBoundsInScreen(cb);
                if(!cb.isEmpty()&&r.contains(cb)&&child.isVisibleToUser()&&!child.isEditable()
                    &&!child.isPassword()&&!child.isClickable()
                    && isFloatingMetaEntry(child.getViewIdResourceName(),
                        child.getContentDescription()==null||child.getContentDescription().length()==0
                            ?child.getText():child.getContentDescription(),child.getClassName(),true,
                        (cb.left-bounds.left)/w,(cb.top-bounds.top)/h,cb.width()/w,cb.height()/h))matches++;
            }finally{JarvisAccessibilityService.safeRecycle(child);}
        }
        return matches==1;
    }

    static boolean sameHomeWindow(JarvisAccessibilityService service, int window) {
        AccessibilityNodeInfo fresh = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (fresh == null) return false;
        try {
            Rect b = new Rect(); fresh.getBoundsInScreen(b);
            return fresh.getWindowId() == window && !b.isEmpty() && isChatsHome(fresh, b);
        } finally { JarvisAccessibilityService.safeRecycle(fresh); }
    }

    // Check only toolbar and tab labels, never inspect conversation row text.
    private static boolean isChatsHome(AccessibilityNodeInfo root, Rect bounds) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(AccessibilityNodeInfo.obtain(root));
        boolean title = false, search = false, chats = false, updates = false, calls = false;
        int visited = 0;
        try {
            while (!q.isEmpty() && visited++ < 600) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    Rect r = new Rect(); n.getBoundsInScreen(r);
                    if (!r.isEmpty() && n.isVisibleToUser()) {
                        float top = (r.top-bounds.top)/(float)bounds.height();
                        float bottom = (r.bottom-bounds.top)/(float)bounds.height();
                        if (bottom <= .22f || top >= .85f) {
                            String a = normalized(n.getText()), d = normalized(n.getContentDescription());
                            String hint = normalized(n.getHintText());
                            if (bottom <= .22f) {
                                title |= a.equals("whatsapp") || d.equals("whatsapp");
                                search |= a.equals("ask meta ai or search") || d.equals("ask meta ai or search")
                                    || a.equals("search") || d.equals("search") || hint.equals("ask meta ai or search");
                            }
                            if (top >= .85f) {
                                chats |= a.equals("chats") || d.equals("chats") || d.startsWith("chats,");
                                updates |= a.equals("updates") || d.equals("updates") || d.startsWith("updates,");
                                calls |= a.equals("calls") || d.equals("calls") || d.startsWith("calls,");
                            }
                        }
                    }
                    // Skip list contents entirely. Fixed toolbar and floating controls are siblings.
                    CharSequence cls = n.getClassName();
                    String role = cls == null ? "" : cls.toString();
                    if (role.contains("RecyclerView") || role.endsWith("ListView")) continue;
                    for (int i=0; i<n.getChildCount() && q.size()<600-visited; i++) {
                        AccessibilityNodeInfo child=n.getChild(i); if(child!=null)q.addLast(child);
                    }
                } finally { JarvisAccessibilityService.safeRecycle(n); }
            }
        } finally { while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst()); }
        return title && search && chats && updates && calls;
    }

    private static String normalized(CharSequence v) {
        return v == null ? "" : v.toString().trim().toLowerCase(Locale.ROOT);
    }

    private static AccessibilityNodeInfo uniqueDedicatedEntry(AccessibilityNodeInfo root, Rect bounds) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(AccessibilityNodeInfo.obtain(root));
        AccessibilityNodeInfo found = null;
        int count = 0, visited = 0;
        try {
            while (!queue.isEmpty() && visited++ < 600) {
                AccessibilityNodeInfo n = queue.removeFirst();
                try {
                    if (isEntryNode(n, bounds)) {
                        count++;
                        if (found == null) found = AccessibilityNodeInfo.obtain(n);
                    }
                    CharSequence cls = n.getClassName();
                    String role = cls == null ? "" : cls.toString();
                    if (role.contains("RecyclerView") || role.endsWith("ListView")) continue;
                    for (int i = 0; i < n.getChildCount() && queue.size() < 600 - visited; i++) {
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
