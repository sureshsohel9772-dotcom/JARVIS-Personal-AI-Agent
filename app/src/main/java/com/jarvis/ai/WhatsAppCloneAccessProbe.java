package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Short, opt-in, read-only capability probe for a USER-opened WhatsApp Meta AI
 * screen. Never sends, clicks, saves, opens a conversation, takes screenshots,
 * exports node text, or changes generic target permissions.
 *
 * com.whatsapp can be shared by multiple Android profiles. The probe checks
 * the visible window only; it cannot attest which profile is active.
 */
final class WhatsAppCloneAccessProbe {
    static final String PACKAGE = "com.whatsapp";
    static final float HEADER_TOP_FRACTION = 0.18f;
    private static final long DURATION_MS = 45000L;
    private static final int MAX_NODES = 260;
    private static volatile boolean running;
    private static volatile boolean cancelled;
    private static volatile Snapshot latest = new Snapshot("NOT_RUN", false, false, false, false, false);
    private WhatsAppCloneAccessProbe() {}

    static boolean isRunning() { return running; }
    static void cancel() { cancelled = true; }
    static JSONObject result() { return latest.toJson(); }

    static synchronized boolean start(AccessibilityService service, Runnable finished) {
        if (running || service == null) return false;
        running = true;
        cancelled = false;
        latest = new Snapshot("RUNNING", false, false, false, false, false);
        Thread worker = new Thread(() -> {
            boolean window = false, header = false, badge = false, composer = false, download = false;
            try {
                long deadline = SystemClock.elapsedRealtime() + DURATION_MS;
                while (!cancelled && SystemClock.elapsedRealtime() < deadline
                        && JarvisAccessibilityService.isServiceRunning()) {
                    Snapshot sample = sample(service);
                    window |= sample.window;
                    header |= sample.header;
                    badge |= sample.badge;
                    composer |= sample.composer;
                    download |= sample.download;
                    latest = new Snapshot("RUNNING", window, header, badge, composer, download);
                    if (window && header && badge && composer && download) break;
                    Thread.sleep(700L);
                }
                latest = new Snapshot(cancelled ? "CANCELLED" : "FINISHED",
                    window, header, badge, composer, download);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                latest = new Snapshot("CANCELLED", window, header, badge, composer, download);
            } catch (RuntimeException error) {
                latest = new Snapshot("PROBE_ERROR", window, header, badge, composer, download);
            } finally {
                running = false;
                if (finished != null) finished.run();
            }
        }, "jarvis-clone-readonly-probe");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    // An active application root is required, not stale package telemetry.
    // Some OEM cloned fullscreen windows expose their active root only in
    // getWindows(). Never select an inactive/background WhatsApp window.
    static AccessibilityNodeInfo activeWhatsAppRoot(AccessibilityService service) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                if (UiCheckHelper.isWhatsAppPackage(root.getPackageName().toString())) {
                    try { root.refresh(); } catch (RuntimeException ignored) {}
                    AccessibilityNodeInfo found = root;
                    root = null;
                    return found;
                }
                // A different live foreground package is a hard stop.
                return null;
            }
        } catch (RuntimeException ignored) {
        } finally { JarvisAccessibilityService.safeRecycle(root); }
        java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        AccessibilityNodeInfo found = null;
        try {
            windows = service.getWindows();
            if (windows == null) return null;
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w == null || !w.isActive()
                    || w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo candidate = null;
                try {
                    candidate = w.getRoot();
                    if (candidate != null && candidate.getPackageName() != null
                        && UiCheckHelper.isWhatsAppPackage(candidate.getPackageName().toString())) {
                        if (found != null) {
                            // Multiple candidate roots are ambiguous.
                            JarvisAccessibilityService.safeRecycle(found);
                            found = null;
                            return null;
                        }
                        found = candidate;
                        candidate = null;
                    }
                } finally { JarvisAccessibilityService.safeRecycle(candidate); }
            }
            if (found != null) {
                try { found.refresh(); } catch (RuntimeException ignored) {}
            }
            AccessibilityNodeInfo result=found;found=null;return result;
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            JarvisAccessibilityService.safeRecycle(found);
            if (windows != null) for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w != null) try { w.recycle(); } catch (RuntimeException ignored) {}
            }
        }
    }

    static boolean activeWhatsAppVisible(AccessibilityService service) {
        AccessibilityNodeInfo root=activeWhatsAppRoot(service);
        try { return root != null; }
        finally { JarvisAccessibilityService.safeRecycle(root); }
    }

    // Package + no composer gives permission to examine an in-memory viewer
    // candidate only during the user's explicit one-shot save session.
    // It does NOT on its own authorize tapping: the image-viewer geometry,
    // Meta AI toolbar identity (node or cropped OCR), and repeated glyph match
    // must all be checked by the saver first.
    static int visibleWhatsAppViewerCandidateWindow(AccessibilityService service) {
        AccessibilityNodeInfo root=activeWhatsAppRoot(service);
        if (root == null) return -1;
        try {
            Rect bounds=new Rect();root.getBoundsInScreen(bounds);
            if (bounds.width()<=0||bounds.height()<=0) return -1;
            int topLimit=bounds.top+Math.round(bounds.height()*.12f);
            int bottomStart=bounds.top+Math.round(bounds.height()*.65f);
            if(inspectControls(root,topLimit,bottomStart).composer)return -1;
            return root.getWindowId();
        } catch(RuntimeException ignored){return -1;}
        finally{JarvisAccessibilityService.safeRecycle(root);}
    }

    static boolean hasMetaViewerHeader(AccessibilityService service,int windowId) {
        AccessibilityNodeInfo root=activeWhatsAppRoot(service);
        if(root==null)return false;
        try {
            if(root.getWindowId()!=windowId)return false;
            Rect bounds=new Rect();root.getBoundsInScreen(bounds);
            if(bounds.width()<=0||bounds.height()<=0)return false;
            return inspectHeader(root,bounds.top+Math.round(bounds.height()*HEADER_TOP_FRACTION)).meta;
        } catch(RuntimeException ignored){return false;}
        finally{JarvisAccessibilityService.safeRecycle(root);}
    }

    private static Snapshot sample(AccessibilityService service) {
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            // Only look at package identity in any other foreground app.
            if (root == null || root.getPackageName() == null
                || !UiCheckHelper.isWhatsAppPackage(root.getPackageName().toString())) {
                return new Snapshot("SAMPLE", false, false, false, false, false);
            }
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            if (bounds.width() <= 0 || bounds.height() <= 0) {
                return new Snapshot("SAMPLE", true, false, false, false, false);
            }
            int topLimit = bounds.top + Math.round(bounds.height() * HEADER_TOP_FRACTION);
            int bottomStart = bounds.top + Math.round(bounds.height() * 0.65f);
            Header header = inspectHeader(root, topLimit);
            if (!header.meta) {
                return new Snapshot("SAMPLE", true, false, false, false, false);
            }
            // No message or composer contents are read; only UI structure and
            // fixed toolbar action labels are compared for capability flags.
            Controls controls = inspectControls(root, topLimit, bottomStart);
            return new Snapshot("SAMPLE", true, true, header.badge, controls.composer, controls.download);
        } catch (RuntimeException unavailable) {
            return new Snapshot("SAMPLE", false, false, false, false, false);
        } finally {
            JarvisAccessibilityService.safeRecycle(root);
        }
    }

    static Header inspectHeader(AccessibilityNodeInfo root, int topLimit) {
        Header out = new Header();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        java.util.ArrayList<GraphicCandidate> graphics = new java.util.ArrayList<>();
        queue.add(AccessibilityNodeInfo.obtain(root));
        int visited = 0;
        try {
            while (!queue.isEmpty() && visited++ < MAX_NODES) {
                AccessibilityNodeInfo node = queue.removeFirst();
                try {
                    Rect r = new Rect();
                    node.getBoundsInScreen(r);
                    if (!r.isEmpty() && r.top >= topLimit) continue;
                    if (!r.isEmpty() && r.bottom <= topLimit && node.isVisibleToUser() && !node.isEditable() && !node.isPassword()) {
                        out.headerNodesInspected++;
                        CharSequence txt = node.getText();
                        CharSequence desc = node.getContentDescription();
                        String vid = node.getViewIdResourceName();
                        boolean exactMeta = isMetaLabel(txt) || isMetaLabel(desc);
                        if (exactMeta) {
                            out.meta = true;
                            if (out.metaTitleBounds == null || (txt != null && isMetaLabel(txt))) {
                                out.metaTitleBounds = new Rect(r);
                            }
                        }
                        if (isVerifiedLabel(desc) || isVerifiedLabel(txt)) {
                            out.badge = true;
                        }
                        if (WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId(vid)) {
                            out.badgeResourceId = true;
                            if (out.matchedResourceId.isEmpty()) out.matchedResourceId = vid;
                            if (out.badgeNodeBounds == null) out.badgeNodeBounds = new Rect(r);
                        }
                        if (WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel(txt)
                            || WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel(desc)) {
                            out.personalOrGroupConflict = true;
                            if (out.conflictNote.isEmpty()) out.conflictNote = "PERSONAL_OR_GROUP_HEADER";
                        }
                        if (!exactMeta && (WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant(txt)
                            || WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant(desc))) {
                            out.fakeTitleVariant = true;
                            if (out.conflictNote.isEmpty()) out.conflictNote = "FAKE_META_TITLE_VARIANT";
                        }
                        boolean emptyLabel = (txt == null || txt.length() == 0) && (desc == null || desc.length() == 0);
                        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
                        boolean graphicClass = cls.endsWith("ImageView") || cls.endsWith("Image")
                            || cls.endsWith("View") || cls.endsWith("AppCompatImageView");
                        if (emptyLabel && graphicClass && r.width() >= 10 && r.height() >= 10 && r.width() <= 180 && r.height() <= 180) {
                            graphics.add(new GraphicCandidate(new Rect(r), vid == null ? "" : vid));
                        }
                    }
                    addChildren(node, queue, MAX_NODES - visited);
                } finally {
                    JarvisAccessibilityService.safeRecycle(node);
                }
            }
        } finally {
            while (!queue.isEmpty()) JarvisAccessibilityService.safeRecycle(queue.removeFirst());
        }
        out.unlabeledGraphicCandidates = graphics.size();
        if (out.metaTitleBounds != null && !out.metaTitleBounds.isEmpty()) {
            WhatsAppMetaAiIdentityVerifier.Bounds titleB = new WhatsAppMetaAiIdentityVerifier.Bounds(
                out.metaTitleBounds.left, out.metaTitleBounds.top,
                out.metaTitleBounds.right, out.metaTitleBounds.bottom);
            for (GraphicCandidate g : graphics) {
                WhatsAppMetaAiIdentityVerifier.Bounds gb = new WhatsAppMetaAiIdentityVerifier.Bounds(
                    g.bounds.left, g.bounds.top, g.bounds.right, g.bounds.bottom);
                if (WhatsAppMetaAiIdentityVerifier.isAdjacentUnlabeledBadgeGeometry(titleB, gb)) {
                    out.adjacentBadgeNode = true;
                    if (out.badgeNodeBounds == null) out.badgeNodeBounds = new Rect(g.bounds);
                    break;
                }
            }
        }
        return out;
    }

    private static final class GraphicCandidate {
        final Rect bounds;
        final String viewId;
        GraphicCandidate(Rect bounds, String viewId) {
            this.bounds = bounds;
            this.viewId = viewId;
        }
    }

    private static Controls inspectControls(AccessibilityNodeInfo root, int topLimit, int bottomStart) {
        Controls out = new Controls();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(AccessibilityNodeInfo.obtain(root));
        int visited = 0;
        try {
            while (!queue.isEmpty() && visited++ < MAX_NODES) {
                AccessibilityNodeInfo node = queue.removeFirst();
                try {
                    Rect r = new Rect();
                    node.getBoundsInScreen(r);
                    if (!r.isEmpty() && node.isVisibleToUser() && !node.isPassword()) {
                        if (r.top >= bottomStart && node.isEditable()) out.composer = true;
                        if (r.bottom <= topLimit && !node.isEditable()) {
                            String id = node.getViewIdResourceName();
                            boolean idMatch = id != null && (id.endsWith(":id/download") || id.endsWith(":id/download_button"));
                            out.download |= idMatch || isDownloadLabel(node.getContentDescription()) || isDownloadLabel(node.getText());
                        }
                    }
                    addChildren(node, queue, MAX_NODES - visited);
                } finally {
                    JarvisAccessibilityService.safeRecycle(node);
                }
            }
        } finally {
            while (!queue.isEmpty()) JarvisAccessibilityService.safeRecycle(queue.removeFirst());
        }
        return out;
    }

    private static void addChildren(AccessibilityNodeInfo node, ArrayDeque<AccessibilityNodeInfo> queue, int remaining) {
        int count = node.getChildCount();
        for (int i = 0; i < count && queue.size() < remaining; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) queue.addLast(child);
        }
    }

    static boolean isMetaLabel(CharSequence value) {
        String v = normalize(value).replaceAll("\\s+", " ");
        return v.equals("meta ai") || v.equals("meta ai, verified") || v.equals("meta ai, verified business")
            || v.equals("meta ai, verified account") || v.equals("meta ai verified")
            || v.equals("meta ai • verified") || v.equals("meta ai, today") || v.equals("meta ai today");
    }

    static boolean isVerifiedLabel(CharSequence value) {
        String v = normalize(value).replaceAll("\\s+", " ");
        return v.equals("verified") || v.equals("verified account") || v.equals("verified badge")
            || v.equals("verified business") || v.equals("verified business account")
            || v.equals("official business account") || v.equals("meta ai, verified")
            || v.equals("meta ai, verified business") || v.equals("meta ai, verified account")
            || v.equals("meta ai verified") || v.equals("meta ai • verified")
            || v.equals("सत्यापित") || v.equals("सत्यापित बिज़नेस");
    }

    static boolean isDownloadLabel(CharSequence value) {
        String v = normalize(value);
        return v.equals("download") || v.equals("save image") || v.equals("download image")
            || v.equals("save to device") || v.equals("डाउनलोड") || v.equals("इमेज सेव करें");
    }

    private static String normalize(CharSequence v) {
        return v == null ? "" : v.toString().trim().toLowerCase(Locale.ROOT);
    }

    static final class Header {
        boolean meta;
        boolean badge;
        boolean badgeResourceId;
        boolean adjacentBadgeNode;
        boolean personalOrGroupConflict;
        boolean fakeTitleVariant;
        int headerNodesInspected;
        int unlabeledGraphicCandidates;
        Rect metaTitleBounds;
        Rect badgeNodeBounds;
        String matchedResourceId = "";
        String conflictNote = "";

        WhatsAppMetaAiIdentityVerifier.HeaderSignals toHeaderSignals() {
            WhatsAppMetaAiIdentityVerifier.Bounds tb = metaTitleBounds != null
                ? new WhatsAppMetaAiIdentityVerifier.Bounds(metaTitleBounds.left, metaTitleBounds.top, metaTitleBounds.right, metaTitleBounds.bottom)
                : new WhatsAppMetaAiIdentityVerifier.Bounds(0, 0, 0, 0);
            WhatsAppMetaAiIdentityVerifier.Bounds bb = badgeNodeBounds != null
                ? new WhatsAppMetaAiIdentityVerifier.Bounds(badgeNodeBounds.left, badgeNodeBounds.top, badgeNodeBounds.right, badgeNodeBounds.bottom)
                : new WhatsAppMetaAiIdentityVerifier.Bounds(0, 0, 0, 0);
            return new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                meta, badge, badgeResourceId, adjacentBadgeNode,
                personalOrGroupConflict, fakeTitleVariant,
                tb, bb, headerNodesInspected, unlabeledGraphicCandidates,
                matchedResourceId, conflictNote
            );
        }
    }
    private static final class Controls { boolean composer, download; }
    private static final class Snapshot {
        final String status;
        final boolean window, header, badge, composer, download;
        Snapshot(String status, boolean window, boolean header, boolean badge, boolean composer, boolean download) {
            this.status = status;
            this.window = window;
            this.header = header;
            this.badge = badge;
            this.composer = composer;
            this.download = download;
        }
        JSONObject toJson() {
            JSONObject data = new JSONObject();
            try {
                data.put("status", status);
                data.put("whatsAppWindow", window);
                data.put("metaAiHeader", header);
                data.put("verifiedBadge", badge);
                data.put("composer", composer);
                data.put("downloadToolbar", download);
                data.put("profileIdentified", false);
            } catch (JSONException ignored) {}
            return data;
        }
    }
}
