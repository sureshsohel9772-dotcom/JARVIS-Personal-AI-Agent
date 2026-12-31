package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.annotation.TargetApi;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Path;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.view.Display;
import android.view.accessibility.AccessibilityWindowInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.net.Uri;
import java.io.File;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS Accessibility Service for user-authorized cross-app UI inspection and actions.
 * Runs node inspection and UI actions off the main thread, limits events to window status/package
 * detection, enforces strictly approved target apps, verifies entered text against expected input,
 * and never inspects or logs password or sensitive fields.
 */
public class JarvisAccessibilityService extends AccessibilityService {

    private static final String TAG = "JARVIS_A11Y";
    private static final int MAX_PARENT_TRAVERSAL_DEPTH = 8;
    private static final int MAX_INSPECTED_NODES = 240;
    private static final int MAX_PREVIEW_LENGTH = 60;
    private static final int MAX_CAPTURED_NODES = 300;
    private static final int MAX_CAPTURED_CHARS = 32768;
    private static final int MIN_SWIPE_DURATION_MS = 100;
    private static final int MAX_SWIPE_DURATION_MS = 2000;
    private static final int DEFAULT_SWIPE_DURATION_MS = 350;

    private static final String PREFS_VERIFIED_TARGETS = "jarvis_a11y_verified_targets";
    private static final String KEY_VERIFIED_META_AI = "verified_pkg_meta_ai";
    private static final String KEY_VERIFIED_VN_EDITOR = "verified_pkg_vn_editor";
    private static final String PREFS_CHATGPT_CAPTURE_CONTEXT = "jarvis_chatgpt_capture_context";
    private static final String KEY_LAST_SUBMITTED_CHATGPT_PROMPT = "last_submitted_prompt";

    public static final String STATUS_CONNECTED = "CONNECTED";
    public static final String STATUS_CONNECTING = "CONNECTING";
    public static final String STATUS_DISCONNECTED = "DISCONNECTED";
    public static final String STATUS_DISABLED = "DISABLED";
    public static final String SELECTOR_PRIMARY_EDITABLE = "__PRIMARY_EDITABLE__";

    public static final String PKG_CHATGPT = "com.openai.chatgpt";
    public static final String PKG_CHROME = "com.android.chrome";
    public static final String PKG_GOOGLE_FLOW = "com.google.android.apps.labs.whisk";
    public static final String PKG_DOCUMENTS_UI_GOOGLE = "com.google.android.documentsui";
    public static final String PKG_MEDIA_PICKER = "com.google.android.providers.media.module";
    public static final String PKG_AOSP_MEDIA_PICKER = "com.android.providers.media.module";
    public static final String PKG_GOOGLE_PHOTOPICKER = "com.google.android.photopicker";

    private static final Set<String> CONFIRMED_TARGET_PACKAGES;
    private static final Set<String> DISALLOWED_PACKAGE_PREFIXES;
    private static final Map<String, Set<String>> STATIC_TARGET_ALIASES;

    static {
        Set<String> confirmed = new HashSet<>();
        confirmed.add(PKG_CHATGPT);
        confirmed.add(PKG_CHROME);
        confirmed.add(PKG_GOOGLE_FLOW);
        confirmed.add(PKG_DOCUMENTS_UI_GOOGLE);
        CONFIRMED_TARGET_PACKAGES = Collections.unmodifiableSet(confirmed);

        Set<String> disallowed = new HashSet<>();
        disallowed.add("com.jarvis.ai");
        disallowed.add("com.jarvis.ai.diagnostic");
        disallowed.add("com.android.settings");
        disallowed.add("com.android.systemui");
        disallowed.add("com.google.android.packageinstaller");
        disallowed.add("com.android.packageinstaller");
        DISALLOWED_PACKAGE_PREFIXES = Collections.unmodifiableSet(disallowed);

        Map<String, Set<String>> aliases = new HashMap<>();
        aliases.put("chatgpt", setOf(PKG_CHATGPT, PKG_CHROME));
        aliases.put("google_flow", setOf(PKG_GOOGLE_FLOW));
        aliases.put("flow", setOf(PKG_GOOGLE_FLOW));
        aliases.put("chrome", setOf(PKG_CHROME));
        aliases.put("file_picker", setOf(
            PKG_DOCUMENTS_UI_GOOGLE,
            PKG_MEDIA_PICKER,
            PKG_AOSP_MEDIA_PICKER,
            PKG_GOOGLE_PHOTOPICKER
        ));
        STATIC_TARGET_ALIASES = Collections.unmodifiableMap(aliases);
    }

    public static Set<String> getConfirmedTargetPackages() {
        return CONFIRMED_TARGET_PACKAGES;
    }

    /** Starts an isolated automation session for one target app, invalidating prior epochs and overlays. */
    public static long beginAutomationSession(String targetAlias) {
        long epoch = AUTOMATION_EPOCH.incrementAndGet();
        ACTIVE_SESSION_ID.incrementAndGet();
        activeSessionTargetAlias = targetAlias != null ? targetAlias.trim().toLowerCase(Locale.ROOT) : "";
        clearClickIndicator();
        return epoch;
    }

    /** Invalidates queued workflow UI actions after Pause, Stop, or Cancel. */
    public static void cancelPendingAutomationOperations() {
        AUTOMATION_EPOCH.incrementAndGet();
        WhatsAppCloneVisualSaver.cancel();
        WhatsAppCloneSceneAssist.cancel();
        activeSessionTargetAlias = "";
        clearClickIndicator();
    }

    static boolean shouldAllowAutomationOperation(
        long capturedEpoch,
        long currentEpoch,
        String activePackage,
        String requestedTarget,
        String verifiedMetaAiPackage,
        String verifiedVnEditorPackage
    ) {
        if (capturedEpoch <= 0L || capturedEpoch != currentEpoch) {
            return false;
        }
        if (isBlank(activePackage) || isBlank(requestedTarget)) {
            return false;
        }
        return matchesRequestedTarget(
            activePackage,
            requestedTarget,
            verifiedMetaAiPackage,
            verifiedVnEditorPackage
        );
    }

    private static boolean isAutomationOperationCancelled() {
        Long operationEpoch = ACTIVE_AUTOMATION_EPOCH.get();
        return operationEpoch != null && operationEpoch.longValue() != AUTOMATION_EPOCH.get();
    }

    private static ActionResult automationCancelledResult(String targetPackage) {
        return ActionResult.error(
            ResultCode.ACTION_FAILED,
            "Automation action cancelled before it could change the target app.",
            targetPackage != null ? targetPackage : ""
        );
    }

    private static Set<String> setOf(String... values) {
        Set<String> set = new HashSet<>();
        Collections.addAll(set, values);
        return Collections.unmodifiableSet(set);
    }

    public enum ResultCode {
        SUCCESS,
        SERVICE_DISABLED,
        SERVICE_DISCONNECTED,
        TARGET_APP_UNAVAILABLE,
        ELEMENT_NOT_FOUND,
        EMPTY_RESPONSE,
        INVALID_ARGUMENT,
        ACTION_FAILED,
        UNSUPPORTED_ON_API_LEVEL,
        SECURITY_REJECTED
    }

    public interface StatusListener {
        void onAccessibilityServiceStateChanged(ServiceSnapshot snapshot);
    }

    public interface ActionCallback {
        void onComplete(ActionResult result);
    }

    public static final class ServiceSnapshot {
        public final boolean enabledInSettings;
        public final boolean connected;
        public final boolean interrupted;
        public final String status;
        public final String activePackage;

        public ServiceSnapshot(
            boolean enabledInSettings,
            boolean connected,
            boolean interrupted,
            String status,
            String activePackage
        ) {
            this.enabledInSettings = enabledInSettings;
            this.connected = connected;
            this.interrupted = interrupted;
            this.status = status != null ? status : STATUS_DISABLED;
            this.activePackage = activePackage != null ? activePackage : "";
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("enabled", enabledInSettings);
                json.put("connected", connected);
                json.put("interrupted", interrupted);
                json.put("status", status);
                json.put("activePackage", activePackage);
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    public static final class ActionResult {
        public final boolean ok;
        public final ResultCode code;
        public final String detail;
        public final String targetPackage;
        public final String matchedBy;
        public final JSONArray elements;
        public final String capturedText;
        public final List<ChatGptResponseExtractor.ResponseSegment> responseSegments;
        public final int captureScreenWidth;
        public final int captureScreenHeight;
        public final int captureComposerTopY;
        public final boolean capturePendingOnly;
        public final boolean captureUserPromptOnly;

        private ActionResult(
            boolean ok,
            ResultCode code,
            String detail,
            String targetPackage,
            String matchedBy,
            JSONArray elements,
            String capturedText,
            List<ChatGptResponseExtractor.ResponseSegment> responseSegments,
            int captureScreenWidth,
            int captureScreenHeight,
            int captureComposerTopY,
            boolean capturePendingOnly,
            boolean captureUserPromptOnly
        ) {
            this.ok = ok;
            this.code = code;
            this.detail = detail != null ? detail : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.matchedBy = matchedBy != null ? matchedBy : "";
            this.elements = elements;
            this.capturedText = capturedText != null ? capturedText : "";
            this.responseSegments = responseSegments != null
                ? Collections.unmodifiableList(new ArrayList<>(responseSegments))
                : Collections.emptyList();
            this.captureScreenWidth = captureScreenWidth;
            this.captureScreenHeight = captureScreenHeight;
            this.captureComposerTopY = captureComposerTopY;
            this.capturePendingOnly = capturePendingOnly;
            this.captureUserPromptOnly = captureUserPromptOnly;
        }

        public static ActionResult success(String detail, String targetPackage, String matchedBy) {
            return new ActionResult(
                true, ResultCode.SUCCESS, detail, targetPackage, matchedBy, null, "", null, 0, 0, 0, false, false
            );
        }

        public static ActionResult successWithElements(
            String detail,
            String targetPackage,
            JSONArray elements
        ) {
            return new ActionResult(
                true,
                ResultCode.SUCCESS,
                detail,
                targetPackage,
                "window_summary",
                elements,
                "",
                null,
                0,
                0,
                0,
                false,
                false
            );
        }

        public static ActionResult successWithCapturedText(
            String detail,
            String targetPackage,
            String capturedText
        ) {
            return new ActionResult(
                true,
                ResultCode.SUCCESS,
                detail,
                targetPackage,
                "response_capture",
                null,
                capturedText,
                null,
                0,
                0,
                0,
                false,
                false
            );
        }

        public static ActionResult successWithCapturedResponse(
            String detail,
            String targetPackage,
            String capturedText,
            List<ChatGptResponseExtractor.ResponseSegment> responseSegments,
            int screenWidth,
            int screenHeight,
            int composerTopY,
            boolean pendingOnly,
            boolean userPromptOnly
        ) {
            return new ActionResult(
                true,
                ResultCode.SUCCESS,
                detail,
                targetPackage,
                "response_capture",
                null,
                capturedText,
                responseSegments,
                screenWidth,
                screenHeight,
                composerTopY,
                pendingOnly,
                userPromptOnly
            );
        }

        public static ActionResult error(ResultCode code, String detail, String targetPackage) {
            return new ActionResult(
                false, code, detail, targetPackage, "", null, "", null, 0, 0, 0, false, false
            );
        }

        public static ActionResult errorWithCaptureMeta(
            ResultCode code,
            String detail,
            String targetPackage,
            List<ChatGptResponseExtractor.ResponseSegment> responseSegments,
            int screenWidth,
            int screenHeight,
            int composerTopY,
            boolean pendingOnly,
            boolean userPromptOnly
        ) {
            return new ActionResult(
                false,
                code,
                detail,
                targetPackage,
                "response_capture",
                null,
                "",
                responseSegments,
                screenWidth,
                screenHeight,
                composerTopY,
                pendingOnly,
                userPromptOnly
            );
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("ok", ok);
                json.put("code", code.name());
                json.put("detail", detail);
                if (!targetPackage.isEmpty()) {
                    json.put("targetPackage", targetPackage);
                }
                if (!matchedBy.isEmpty()) {
                    json.put("matchedBy", matchedBy);
                }
                if (elements != null) {
                    json.put("elements", elements);
                }
                if (!capturedText.isEmpty()) {
                    json.put("capturedText", capturedText);
                }
                if (!responseSegments.isEmpty()) {
                    json.put("segmentCount", responseSegments.size());
                }
                if (capturePendingOnly) {
                    json.put("pendingOnly", true);
                }
                if (captureUserPromptOnly) {
                    json.put("userPromptOnly", true);
                }
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    /** Metadata for choosing the primary vertical conversation scroller. */
    static final class ScrollableCandidate {
        final String viewId;
        final String className;
        final boolean visible;
        final boolean vertical;
        final int left, top, right, bottom, childCount;
        final boolean enabled;

        ScrollableCandidate(String viewId, String className, boolean visible, boolean vertical,
                int left, int top, int right, int bottom, int childCount, boolean enabled) {
            this.viewId = viewId == null ? "" : viewId;
            this.className = className == null ? "" : className;
            this.visible = visible;
            this.vertical = vertical;
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
            this.childCount = childCount;
            this.enabled = enabled;
        }
    }

    static List<Integer> selectBestScrollableContainerIndices(
            List<ScrollableCandidate> candidates, String direction, int screenWidth, int screenHeight) {
        List<Integer> result = new ArrayList<>();
        if (candidates == null) return result;
        List<Integer> scores = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            ScrollableCandidate item = candidates.get(i);
            if (item == null || !item.visible || !item.enabled || !item.vertical
                    || item.right <= item.left || item.bottom <= item.top) continue;
            int area = (item.right - item.left) * (item.bottom - item.top);
            int score = area + Math.max(0, item.childCount) * 10000;
            String id = item.viewId.toLowerCase(Locale.ROOT);
            if (id.contains("message") || id.contains("conversation") || id.contains("chat")) score += 100000000;
            if (id.contains("chip") || id.contains("suggestion") || id.contains("toolbar")) score -= 100000000;
            int at = result.size();
            while (at > 0 && scores.get(at - 1) < score) at--;
            result.add(at, i);
            scores.add(at, score);
        }
        return result;
    }

    static int[] resolveContentSafeSwipeRect(
            int screenLeft, int screenTop, int screenRight, int screenBottom,
            int contentLeft, int contentTop, int contentRight, int contentBottom, int composerTopY) {
        int left = Math.max(screenLeft, contentLeft) + 12;
        int top = Math.max(screenTop, contentTop) + 20;
        int right = Math.min(screenRight, contentRight) - 12;
        int bottom = Math.min(Math.min(screenBottom, contentBottom), composerTopY) - 20;
        if (right <= left || bottom <= top) return new int[] {screenLeft, screenTop, screenRight, screenBottom};
        return new int[] {left, top, right, bottom};
    }

    static final class NodeCandidate {
        final String viewId;
        final String contentDesc;
        final String text;
        final boolean visible;
        final boolean enabled;
        final boolean password;

        NodeCandidate(
            String viewId,
            String contentDesc,
            String text,
            boolean visible,
            boolean enabled,
            boolean password
        ) {
            this.viewId = viewId;
            this.contentDesc = contentDesc;
            this.text = text;
            this.visible = visible;
            this.enabled = enabled;
            this.password = password;
        }
    }

    static final class MatchOutcome {
        final int index;
        final String matchedBy;

        MatchOutcome(int index, String matchedBy) {
            this.index = index;
            this.matchedBy = matchedBy;
        }
    }

    static final class TextVerificationOutcome {
        final boolean verified;
        final String matchType;

        TextVerificationOutcome(boolean verified, String matchType) {
            this.verified = verified;
            this.matchType = matchType;
        }
    }

    private static final Object EXECUTOR_LOCK = new Object();
    private static ExecutorService workerExecutor;
    private static volatile Handler mainHandler;
    private static final AtomicBoolean SERVICE_CONNECTED = new AtomicBoolean(false);
    private static final AtomicLong AUTOMATION_EPOCH = new AtomicLong(0L);
    private static final AtomicLong ACTIVE_SESSION_ID = new AtomicLong(0L);
    private static final AtomicLong UI_TRANSITION_SEQ = new AtomicLong(0L);
    private static final ThreadLocal<Long> ACTIVE_AUTOMATION_EPOCH = new ThreadLocal<>();
    private static final CopyOnWriteArraySet<StatusListener> STATUS_LISTENERS =
        new CopyOnWriteArraySet<>();

    private static volatile JarvisAccessibilityService instance;
    private static volatile boolean serviceInterrupted = false;
    private static volatile String activeWindowPackage = "";
    private static volatile String activeSessionTargetAlias = "";
    private volatile View activeClickIndicator;
    private volatile Runnable activeClickIndicatorRemover;
    // Keep only the most recent verified composer node, never its text or a
    // cached success flag. Every reuse requires a refreshed live exact match.
    private AccessibilityNodeInfo lastVerifiedChatGptEditor;
    private static volatile String lastTargetNotificationPkg = "";
    private static volatile String lastTargetNotificationSummary = "";
    private static volatile long lastTargetNotificationTimeMs = 0L;

    private synchronized void rememberVerifiedChatGptEditor(AccessibilityNodeInfo editor) {
        safeRecycle(lastVerifiedChatGptEditor);
        lastVerifiedChatGptEditor=editor==null ? null : AccessibilityNodeInfo.obtain(editor);
    }
    private synchronized AccessibilityNodeInfo copyVerifiedChatGptEditor() {
        return lastVerifiedChatGptEditor==null ? null : AccessibilityNodeInfo.obtain(lastVerifiedChatGptEditor);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        synchronized (EXECUTOR_LOCK) {
            if (workerExecutor == null || workerExecutor.isShutdown()) {
                workerExecutor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "jarvis-a11y-worker");
                    t.setDaemon(true);
                    return t;
                });
            }
        }
        instance = this;
        SERVICE_CONNECTED.set(true);
        serviceInterrupted = false;
        syncConfiguredPackageNames();
        updateActivePackageFromRoot();
        Log.i(TAG, "Accessibility service connected");
        notifyStatusListeners();
    }

    /**
     * Collects window state changes to track active target package status accurately and
     * captures only sanitized download confirmation toast/notification flags from approved targets.
     */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            UI_TRANSITION_SEQ.incrementAndGet();
            CharSequence pkg = event.getPackageName();
            if (pkg != null && !isBlank(pkg.toString())) {
                String newPkg = pkg.toString();
                activeWindowPackage = newPkg;
                if (UiCheckHelper.isWhatsAppPackage(newPkg)) {
                    WhatsAppCloneSceneAssist.notifyUiTransition();
                }
                String expectedTarget = activeSessionTargetAlias;
                if (!isBlank(expectedTarget)
                    && !getPackageName().equals(newPkg)
                    && !matchesRequestedTarget(getApplicationContext(), newPkg, expectedTarget)) {
                    clearClickIndicator();
                }
            } else {
                updateActivePackageFromRoot();
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            UI_TRANSITION_SEQ.incrementAndGet();
            updateActivePackageFromRoot();
            if (UiCheckHelper.isWhatsAppPackage(activeWindowPackage)) {
                WhatsAppCloneSceneAssist.notifyUiTransition();
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            // Lightweight transition signal for single-activity Compose apps & WhatsApp Clone chat transitions.
            UI_TRANSITION_SEQ.incrementAndGet();
            CharSequence pkg = event.getPackageName();
            if (pkg != null && UiCheckHelper.isWhatsAppPackage(pkg.toString())) {
                WhatsAppCloneSceneAssist.notifyUiTransition();
            }
        } else if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : "";
            if (!isBlank(pkg) && isApprovedTargetPackage(getApplicationContext(), pkg)) {
                StringBuilder sb = new StringBuilder();
                List<CharSequence> texts = event.getText();
                if (texts != null) {
                    for (CharSequence part : texts) {
                        if (part != null && part.length() > 0) {
                            if (sb.length() > 0) sb.append(' ');
                            sb.append(part);
                            if (sb.length() >= 80) break;
                        }
                    }
                }
                String lower = sb.toString().toLowerCase(Locale.ROOT);
                String token = extractSafeDownloadNotificationToken(lower);
                if (!token.isEmpty()) {
                    lastTargetNotificationPkg = pkg;
                    lastTargetNotificationSummary = token;
                    lastTargetNotificationTimeMs = System.currentTimeMillis();
                }
            }
        }
    }

    static String extractSafeDownloadNotificationToken(String lowerText) {
        if (lowerText == null || lowerText.isEmpty()) {
            return "";
        }
        if (lowerText.contains("image saved") || lowerText.contains("photo saved")
            || lowerText.contains("saved to") || lowerText.contains("downloaded")) {
            return "DOWNLOAD_SAVED";
        }
        if (lowerText.contains("downloading") || lowerText.contains("saving")
            || lowerText.contains("download") || lowerText.contains("डाउनलोड")) {
            return "DOWNLOAD_STARTED";
        }
        return "";
    }

    @Override
    public void onInterrupt() {
        WhatsAppCloneAccessProbe.cancel();
        serviceInterrupted = true;
        clearClickIndicator();
        cancelPendingAutomationOperations();
        Log.w(TAG, "Accessibility service interrupted");
        notifyStatusListeners();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        WhatsAppCloneAccessProbe.cancel();
        SERVICE_CONNECTED.set(false);
        serviceInterrupted = false;
        clearClickIndicator();
        cancelPendingAutomationOperations();
        instance = null;
        activeWindowPackage = "";
        shutdownExecutor();
        Log.i(TAG, "Accessibility service unbound");
        notifyStatusListeners();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        WhatsAppCloneAccessProbe.cancel();
        SERVICE_CONNECTED.set(false);
        serviceInterrupted = false;
        clearClickIndicator();
        cancelPendingAutomationOperations();
        instance = null;
        activeWindowPackage = "";
        shutdownExecutor();
        rememberVerifiedChatGptEditor(null);
        Log.i(TAG, "Accessibility service destroyed");
        notifyStatusListeners();
        super.onDestroy();
    }

    private void updateActivePackageFromRoot() {
        AccessibilityNodeInfo root = null;
        String resolvedPkg = "";
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                resolvedPkg = root.getPackageName().toString().trim();
            }
        } catch (RuntimeException ignored) {
        } finally {
            safeRecycle(root);
        }

        if (resolvedPkg.isEmpty() && Build.VERSION.SDK_INT >= 21) {
            try {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    String fallbackAppPkg = "";
                    for (AccessibilityWindowInfo w : windows) {
                        if (w == null) continue;
                        AccessibilityNodeInfo wRoot = null;
                        try {
                            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                                wRoot = w.getRoot();
                                String candidate = wRoot != null && wRoot.getPackageName() != null
                                    ? wRoot.getPackageName().toString().trim()
                                    : "";
                                if (!candidate.isEmpty()) {
                                    if (w.isActive() && w.isFocused()) {
                                        resolvedPkg = candidate;
                                        break;
                                    }
                                    if (w.isActive() && fallbackAppPkg.isEmpty()) {
                                        fallbackAppPkg = candidate;
                                    }
                                }
                            }
                        } catch (RuntimeException ignored) {
                        } finally {
                            safeRecycle(wRoot);
                            w.recycle();
                        }
                    }
                    if (resolvedPkg.isEmpty()) {
                        resolvedPkg = fallbackAppPkg;
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }

        // Always replace stale package telemetry rather than retaining an outdated app such as Chrome.
        activeWindowPackage = resolvedPkg;
    }

    private static void shutdownExecutor() {
        synchronized (EXECUTOR_LOCK) {
            if (workerExecutor != null) {
                workerExecutor.shutdownNow();
                workerExecutor = null;
            }
        }
    }

    public static void addStatusListener(StatusListener listener) {
        if (listener != null) {
            STATUS_LISTENERS.add(listener);
        }
    }

    public static void removeStatusListener(StatusListener listener) {
        if (listener != null) {
            STATUS_LISTENERS.remove(listener);
        }
    }

    private static Handler getMainHandler() {
        Handler current = mainHandler;
        if (current == null) {
            current = new Handler(Looper.getMainLooper());
            mainHandler = current;
        }
        return current;
    }

    private void notifyStatusListeners() {
        final ServiceSnapshot snapshot = getStatusSnapshot(getApplicationContext());
        getMainHandler().post(() -> {
            for (StatusListener listener : STATUS_LISTENERS) {
                try {
                    listener.onAccessibilityServiceStateChanged(snapshot);
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    public static boolean isServiceRunning() {
        return SERVICE_CONNECTED.get() && instance != null;
    }

    // User-started, temporary probe only. WhatsApp is NOT added to the approved
    // targets; every generic click/type/inspect route remains blocked.
    static boolean startCloneVisualSave(String projectId, int sceneNumber) {
        JarvisAccessibilityService service = instance;
        if (!isServiceRunning() || serviceInterrupted || service == null || Build.VERSION.SDK_INT < 30
            || WhatsAppCloneAccessProbe.isRunning() || WhatsAppCloneSceneAssist.isRunning()) return false;
        boolean started = WhatsAppCloneVisualSaver.start(service, projectId, sceneNumber,
            () -> getMainHandler().post(service::syncConfiguredPackageNames));
        if (started) getMainHandler().post(service::syncConfiguredPackageNames);
        return started;
    }

    // User/auto Meta AI Clone session; V1544 launches Clone via verified profile launcher
    // and safely recovers stale sessions instead of staying stuck on WHATSAPP_CLONE_AUTO_ACTIVE.
    static String getLiveForegroundPackageStatic() {
        JarvisAccessibilityService service = instance;
        if (!isServiceRunning() || serviceInterrupted || service == null) return "";
        return service.getLiveForegroundPackageName();
    }

    String getLiveForegroundPackageName() {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                return root.getPackageName().toString().trim();
            }
        } catch (RuntimeException ignored) {
        } finally {
            safeRecycle(root);
        }
        java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            if (windows != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w == null || !w.isActive()
                        || w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo wr = null;
                    try {
                        wr = w.getRoot();
                        if (wr != null && wr.getPackageName() != null) {
                            return wr.getPackageName().toString().trim();
                        }
                    } finally {
                        safeRecycle(wr);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (windows != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w != null) try { w.recycle(); } catch (RuntimeException ignored) {}
                }
            }
        }
        return "";
    }

    String getLiveForegroundWindowSummary() {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null) {
                String pkg = root.getPackageName() != null ? root.getPackageName().toString().trim() : "";
                return "pkg=" + pkg + ",winId=" + root.getWindowId();
            }
        } catch (RuntimeException ignored) {
        } finally {
            safeRecycle(root);
        }
        java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            if (windows != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w == null || !w.isActive()
                        || w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo wr = null;
                    try {
                        wr = w.getRoot();
                        if (wr != null) {
                            String pkg = wr.getPackageName() != null ? wr.getPackageName().toString().trim() : "";
                            return "pkg=" + pkg + ",winId=" + wr.getWindowId() + ",via=getWindows";
                        }
                    } finally {
                        safeRecycle(wr);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (windows != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w != null) try { w.recycle(); } catch (RuntimeException ignored) {}
                }
            }
        }
        return "NO_ACTIVE_WINDOW";
    }

    static boolean startCloneSceneAssist(String projectId,int scene,String prompt) {
        JarvisAccessibilityService service=instance;
        if(!isServiceRunning()||serviceInterrupted||service==null||Build.VERSION.SDK_INT<30
            ||WhatsAppCloneAccessProbe.isRunning()||WhatsAppCloneVisualSaver.isRunning())return false;
        WhatsAppCloneSceneAssist.recoverIfStale(projectId, scene, service.getLiveForegroundPackageName());
        boolean started=WhatsAppCloneSceneAssist.start(service,projectId,scene,prompt,
            ()->getMainHandler().post(service::syncConfiguredPackageNames));
        if(started)getMainHandler().post(service::syncConfiguredPackageNames);
        return started;
    }

    // Called only after the assist session observed the new exact prompt and
    // the user opened a fullscreen viewer. The existing saver independently
    // verifies Meta AI identity, visual icon and new matching file.
    boolean startCloneVisualSaveFromAssist(String projectId,int scene){
        if(!isServiceRunning()||serviceInterrupted||!WhatsAppCloneSceneAssist.isRunning()
            ||WhatsAppCloneAccessProbe.isRunning()
            ||!WhatsAppCloneVisualSaver.isPendingCloneScene(this,projectId,scene))return false;
        boolean started=WhatsAppCloneVisualSaver.start(this,projectId,scene,
            ()->getMainHandler().post(this::syncConfiguredPackageNames));
        if(started)getMainHandler().post(this::syncConfiguredPackageNames);
        return started;
    }

    static final class ScreenshotCaptureResult {
        final Bitmap bitmap;
        final String status;
        final int errorCode;
        final long elapsedMs;

        ScreenshotCaptureResult(Bitmap bitmap, String status, int errorCode, long elapsedMs) {
            this.bitmap = bitmap;
            this.status = status != null ? status : "UNKNOWN";
            this.errorCode = errorCode;
            this.elapsedMs = elapsedMs;
        }

        boolean ok() { return bitmap != null; }

        String summary() {
            if (bitmap != null) {
                return status + "(" + bitmap.getWidth() + "x" + bitmap.getHeight() + "," + elapsedMs + "ms)";
            }
            return status + "(err=" + errorCode + "," + elapsedMs + "ms)";
        }
    }

    // Scope screen capture to a live, user-selected Meta AI chat only.
    Bitmap captureCloneChatScreen(int windowId){
        return captureCloneChatScreenWithStatus(windowId).bitmap;
    }

    ScreenshotCaptureResult captureCloneChatScreenWithStatus(int windowId){
        long startMs = android.os.SystemClock.elapsedRealtime();
        if(!WhatsAppCloneSceneAssist.isRunning()) return new ScreenshotCaptureResult(null,"ASSIST_NOT_RUNNING",-1,0L);
        if(serviceInterrupted) return new ScreenshotCaptureResult(null,"SERVICE_INTERRUPTED",-2,0L);
        if(!WhatsAppCloneSceneAssist.sameForeground(this,windowId)) return new ScreenshotCaptureResult(null,"WINDOW_NOT_FOREGROUND",-3,0L);
        if(!WhatsAppCloneAccessProbe.hasMetaViewerHeader(this,windowId)) return new ScreenshotCaptureResult(null,"HEADER_CHECK_FAILED",-4,0L);
        ScreenshotCaptureResult first = captureEphemeralScreenWithStatus();
        // Android 11-16 throttles back-to-back takeScreenshot calls with ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT (3).
        if(first.bitmap == null && first.errorCode == 3 && WhatsAppCloneSceneAssist.isRunning() && !serviceInterrupted){
            try { Thread.sleep(1150L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return new ScreenshotCaptureResult(null,"INTERRUPTED_RETRY",-5,android.os.SystemClock.elapsedRealtime()-startMs); }
            if(WhatsAppCloneSceneAssist.sameForeground(this,windowId) && WhatsAppCloneAccessProbe.hasMetaViewerHeader(this,windowId)){
                first = captureEphemeralScreenWithStatus();
            }
        }
        if(first.bitmap!=null&&(!WhatsAppCloneSceneAssist.sameForeground(this,windowId)
            ||!WhatsAppCloneAccessProbe.hasMetaViewerHeader(this,windowId))){
            first.bitmap.recycle();
            return new ScreenshotCaptureResult(null,"WINDOW_CHANGED_AFTER_CAPTURE",-6,android.os.SystemClock.elapsedRealtime()-startMs);
        }
        return first;
    }

    boolean startCloneAutomaticSave(String projectId,int scene,WhatsAppCloneChatVision.Candidate expected){
        if(expected==null||serviceInterrupted||!WhatsAppCloneSceneAssist.canAct(this,projectId,scene))return false;
        boolean started=WhatsAppCloneVisualSaver.start(this,projectId,scene,expected,true,
            ()->getMainHandler().post(this::syncConfiguredPackageNames));
        if(started)getMainHandler().post(this::syncConfiguredPackageNames);
        return started;
    }

    // Only the artwork located after the exact submitted prompt may be
    // tapped, and only once after verification of the live WhatsApp Meta AI chat.
    boolean tapCloneChatArtwork(int windowId,int x,int y,int width,int height,long captured,
                                String projectId,int scene){
        CountDownLatch latch=new CountDownLatch(1);
        AtomicBoolean clicked=new AtomicBoolean(false),expired=new AtomicBoolean(false);
        getMainHandler().post(()->{
            long age=android.os.SystemClock.elapsedRealtime()-captured;
            if(expired.get()||age<0||age>4500L||!WhatsAppCloneSceneAssist.canAct(this,projectId,scene)
                ||!WhatsAppCloneSceneAssist.sameForeground(this,windowId)
                ||!WhatsAppCloneAccessProbe.hasMetaViewerHeader(this,windowId)){latch.countDown();return;}
            try{
                android.util.DisplayMetrics m=new android.util.DisplayMetrics();
                WindowManager wm=(WindowManager)getSystemService(Context.WINDOW_SERVICE);
                if(wm==null){latch.countDown();return;}
                wm.getDefaultDisplay().getRealMetrics(m);
                if(m.widthPixels<=0||m.heightPixels<=0||width<=0||height<=0){latch.countDown();return;}
                int tx = (m.widthPixels == width && m.heightPixels == height) ? x : Math.round(x * (m.widthPixels / (float) width));
                int ty = (m.widthPixels == width && m.heightPixels == height) ? y : Math.round(y * (m.heightPixels / (float) height));
                if(tx<=0||ty<=0||tx>=m.widthPixels||ty>=m.heightPixels){latch.countDown();return;}
                Path path=new Path();path.moveTo(tx,ty);
                boolean sent=dispatchGesture(new GestureDescription.Builder().addStroke(
                    new GestureDescription.StrokeDescription(path,0,70)).build(),new GestureResultCallback(){
                        @Override public void onCompleted(GestureDescription g){clicked.set(true);latch.countDown();}
                        @Override public void onCancelled(GestureDescription g){latch.countDown();}
                    },getMainHandler());
                if(!sent)latch.countDown();
            }catch(RuntimeException e){latch.countDown();}
        });
        try{boolean ok=latch.await(2500L,TimeUnit.MILLISECONDS)&&clicked.get();expired.set(true);return ok;}
        catch(InterruptedException e){expired.set(true);Thread.currentThread().interrupt();return false;}
    }

    static final class CloneComposerReadbackResult {
        final String status;
        final String text;
        final boolean clipboardRestored;

        CloneComposerReadbackResult(String status, String text, boolean clipboardRestored) {
            this.status = status != null ? status : "UNKNOWN";
            this.text = text != null ? text : "";
            this.clipboardRestored = clipboardRestored;
        }
    }

    /**
     * Safe, read-only fallback for WhatsApp Clone composers whose AccessibilityNodeInfo reports
     * stale placeholder text (e.g. "Message", length=7, hint=false) or truncated text while the
     * actual editable buffer holds the full prompt. Runs strictly inside the verified Meta AI
     * window, never on password fields, and restores the prior clipboard contents in finally.
     */
    CloneComposerReadbackResult readCloneComposerViaCopy(
        int windowId,
        AccessibilityNodeInfo composer,
        int expectedLength,
        String projectId,
        int scene
    ) {
        if (composer == null || composer.isPassword() || !composer.isEditable()) {
            return new CloneComposerReadbackResult("NODE_NOT_READABLE", "", true);
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<CloneComposerReadbackResult> result = new AtomicReference<>(
            new CloneComposerReadbackResult("READBACK_TIMEOUT", "", false));
        final AccessibilityNodeInfo retained;
        try {
            retained = AccessibilityNodeInfo.obtain(composer);
        } catch (RuntimeException e) {
            return new CloneComposerReadbackResult("NODE_OBTAIN_FAILED", "", true);
        }
        getMainHandler().post(() -> {
            android.content.ClipData previousClip = null;
            boolean hadClip = false;
            boolean clipboardModified = false;
            boolean restored = true;
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            try {
                if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)
                    || !WhatsAppCloneSceneAssist.sameForeground(this, windowId)
                    || !WhatsAppCloneAccessProbe.hasMetaViewerHeader(this, windowId)) {
                    result.set(new CloneComposerReadbackResult("WINDOW_CHANGED_PRE_READBACK", "", true));
                    return;
                }
                if (cm == null) {
                    result.set(new CloneComposerReadbackResult("CLIPBOARD_SERVICE_UNAVAILABLE", "", true));
                    return;
                }
                try {
                    if (cm.hasPrimaryClip()) {
                        previousClip = cm.getPrimaryClip();
                        hadClip = previousClip != null;
                    }
                } catch (SecurityException ignored) {
                    hadClip = false;
                }
                String sentinel = "__jarvis_rb_" + System.nanoTime();
                try {
                    retained.refresh();
                    if (!retained.isFocused()) {
                        retained.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    }
                    int curLen = retained.getText() != null ? retained.getText().length() : 0;
                    int selectEnd = Math.max(curLen, Math.max(expectedLength + 64, 512));
                    Bundle selArgs = new Bundle();
                    selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                    selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, selectEnd);
                    boolean selected = retained.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs);
                    if (!selected && curLen > 0) {
                        Bundle fallbackSel = new Bundle();
                        fallbackSel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                        fallbackSel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, curLen);
                        selected = retained.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, fallbackSel);
                    }
                    if (!selected) {
                        // Still attempt ACTION_COPY only if the app maintains its own full selection.
                        result.set(new CloneComposerReadbackResult("SELECTION_UNSUPPORTED", "", true));
                        return;
                    }
                    try {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("jarvis_rb", sentinel));
                        clipboardModified = true;
                    } catch (RuntimeException ignored) {}

                    boolean copied = retained.performAction(AccessibilityNodeInfo.ACTION_COPY);
                    if (!copied) {
                        result.set(new CloneComposerReadbackResult("COPY_ACTION_REJECTED", "", true));
                        return;
                    }
                    android.content.ClipData copiedClip = null;
                    try {
                        copiedClip = cm.getPrimaryClip();
                    } catch (SecurityException se) {
                        result.set(new CloneComposerReadbackResult("CLIPBOARD_READ_BLOCKED_OS", "", false));
                        return;
                    }
                    if (copiedClip == null || copiedClip.getItemCount() == 0) {
                        result.set(new CloneComposerReadbackResult("CLIPBOARD_EMPTY_AFTER_COPY", "", false));
                        return;
                    }
                    CharSequence readText = copiedClip.getItemAt(0).coerceToText(this);
                    String str = readText == null ? "" : readText.toString();
                    if (str.isEmpty() || sentinel.equals(str)) {
                        result.set(new CloneComposerReadbackResult("COPY_DID_NOT_UPDATE_CLIPBOARD", "", false));
                        return;
                    }
                    result.set(new CloneComposerReadbackResult("READBACK_OK", str, false));
                } finally {
                    // Collapse selection back to end without leaving text highlighted.
                    try {
                        Bundle clearSel = new Bundle();
                        int endPos = Math.max(0, expectedLength);
                        clearSel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, endPos);
                        clearSel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, endPos);
                        retained.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, clearSel);
                    } catch (RuntimeException ignored) {}
                    if (clipboardModified) {
                        try {
                            if (hadClip && previousClip != null) {
                                cm.setPrimaryClip(previousClip);
                            } else if (Build.VERSION.SDK_INT >= 28) {
                                cm.clearPrimaryClip();
                            } else {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
                            }
                            restored = true;
                        } catch (RuntimeException ignored) {
                            restored = false;
                        }
                    }
                }
            } catch (RuntimeException e) {
                result.set(new CloneComposerReadbackResult("READBACK_EXCEPTION_" + e.getClass().getSimpleName(), "", restored));
            } finally {
                safeRecycle(retained);
                CloneComposerReadbackResult current = result.get();
                if (clipboardModified && current != null && current.clipboardRestored != restored) {
                    result.set(new CloneComposerReadbackResult(current.status, current.text, restored));
                }
                latch.countDown();
            }
        });
        try {
            latch.await(2500L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CloneComposerReadbackResult("READBACK_INTERRUPTED", "", false);
        }
        return result.get();
    }

    /**
     * Dispatches a single verified Accessibility gesture tap on the Send button inside the active
     * official Meta AI WhatsApp/Clone chat window. Coordinates are computed dynamically from detected
     * button bounds scaled to live display dimensions — zero hardcoded coordinates.
     * Returns explicit outcome code: GESTURE_COMPLETED, GESTURE_CANCELLED, GESTURE_DISPATCH_FAILED,
     * WINDOW_CHANGED, SESSION_STOPPED, STALE_CAPTURE, DISPLAY_UNAVAILABLE, OUT_OF_BOUNDS, or TIMEOUT.
     */
    /**
     * Dispatches a single verified gesture tap on the matched Meta AI conversation row
     * in the WhatsApp Clone Chats list when ACTION_CLICK returns false.
     */
    String tapCloneChatRow(int windowId, int x, int y, int sourceWidth, int sourceHeight,
                           long capturedElapsedMs, String projectId, int scene) {
        if (Build.VERSION.SDK_INT < 24) return "GESTURE_API_UNSUPPORTED";
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> outcome = new AtomicReference<>("TIMEOUT");
        AtomicBoolean expired = new AtomicBoolean(false);
        getMainHandler().post(() -> {
            long age = android.os.SystemClock.elapsedRealtime() - capturedElapsedMs;
            if (expired.get()) { latch.countDown(); return; }
            if (age < 0 || age > 3500L) { outcome.set("STALE_CAPTURE"); latch.countDown(); return; }
            if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) { outcome.set("SESSION_STOPPED"); latch.countDown(); return; }
            if (!WhatsAppCloneSceneAssist.sameForeground(this, windowId)) {
                outcome.set("WINDOW_CHANGED");
                latch.countDown();
                return;
            }
            try {
                int dispW = 0, dispH = 0;
                WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Rect b = wm.getCurrentWindowMetrics().getBounds();
                        dispW = b.width();
                        dispH = b.height();
                    } else {
                        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
                        wm.getDefaultDisplay().getRealMetrics(m);
                        dispW = m.widthPixels;
                        dispH = m.heightPixels;
                    }
                }
                if (dispW <= 0 || dispH <= 0 || sourceWidth <= 0 || sourceHeight <= 0) {
                    outcome.set("DISPLAY_UNAVAILABLE");
                    latch.countDown();
                    return;
                }
                float tapX = (x / (float) sourceWidth) * dispW;
                float tapY = (y / (float) sourceHeight) * dispH;
                if (tapX <= 0f || tapY <= 0f || tapX >= dispW || tapY >= dispH) {
                    outcome.set("OUT_OF_BOUNDS");
                    latch.countDown();
                    return;
                }
                Path path = new Path();
                path.moveTo(tapX, tapY);
                GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 70))
                    .build();
                boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) {
                        outcome.set("GESTURE_COMPLETED");
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription g) {
                        outcome.set("GESTURE_CANCELLED");
                        latch.countDown();
                    }
                }, getMainHandler());
                if (!dispatched) {
                    outcome.set("GESTURE_DISPATCH_FAILED");
                    latch.countDown();
                }
            } catch (RuntimeException e) {
                outcome.set("GESTURE_EXCEPTION_" + e.getClass().getSimpleName());
                latch.countDown();
            }
        });
        try {
            if (!latch.await(2500L, TimeUnit.MILLISECONDS)) {
                expired.set(true);
                return "TIMEOUT";
            }
            return outcome.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            expired.set(true);
            return "GESTURE_INTERRUPTED";
        }
    }

    String tapCloneChatSend(int windowId, int x, int y, int sourceWidth, int sourceHeight,
                            long capturedElapsedMs, String projectId, int scene) {
        if (Build.VERSION.SDK_INT < 24) return "GESTURE_API_UNSUPPORTED";
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> outcome = new AtomicReference<>("TIMEOUT");
        AtomicBoolean expired = new AtomicBoolean(false);
        getMainHandler().post(() -> {
            long age = android.os.SystemClock.elapsedRealtime() - capturedElapsedMs;
            if (expired.get()) { latch.countDown(); return; }
            if (age < 0 || age > 4000L) { outcome.set("STALE_CAPTURE"); latch.countDown(); return; }
            if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) { outcome.set("SESSION_STOPPED"); latch.countDown(); return; }
            if (!WhatsAppCloneSceneAssist.sameForeground(this, windowId)
                || !WhatsAppCloneAccessProbe.hasMetaViewerHeader(this, windowId)) {
                outcome.set("WINDOW_CHANGED");
                latch.countDown();
                return;
            }
            try {
                int dispW = 0, dispH = 0;
                WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Rect b = wm.getCurrentWindowMetrics().getBounds();
                        dispW = b.width();
                        dispH = b.height();
                    } else {
                        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
                        wm.getDefaultDisplay().getRealMetrics(m);
                        dispW = m.widthPixels;
                        dispH = m.heightPixels;
                    }
                }
                if (dispW <= 0 || dispH <= 0 || sourceWidth <= 0 || sourceHeight <= 0) {
                    outcome.set("DISPLAY_UNAVAILABLE");
                    latch.countDown();
                    return;
                }
                float tapX = (x / (float) sourceWidth) * dispW;
                float tapY = (y / (float) sourceHeight) * dispH;
                if (tapX <= 0f || tapY <= 0f || tapX >= dispW || tapY >= dispH) {
                    outcome.set("OUT_OF_BOUNDS");
                    latch.countDown();
                    return;
                }
                Path path = new Path();
                path.moveTo(tapX, tapY);
                GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 70))
                    .build();
                boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) {
                        outcome.set("GESTURE_COMPLETED");
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription g) {
                        outcome.set("GESTURE_CANCELLED");
                        latch.countDown();
                    }
                }, getMainHandler());
                if (!dispatched) {
                    outcome.set("GESTURE_DISPATCH_FAILED");
                    latch.countDown();
                }
            } catch (RuntimeException e) {
                outcome.set("GESTURE_EXCEPTION_" + e.getClass().getSimpleName());
                latch.countDown();
            }
        });
        try {
            boolean finished = latch.await(2500L, TimeUnit.MILLISECONDS);
            expired.set(true);
            return finished ? outcome.get() : "GESTURE_CALLBACK_TIMEOUT";
        } catch (InterruptedException e) {
            expired.set(true);
            Thread.currentThread().interrupt();
            return "GESTURE_INTERRUPTED";
        }
    }

    // Return only from the just-saved, visually or accessibility-verified Meta AI viewer;
    // press Back AT MOST ONCE, confirm viewer exited AND genuine Meta AI chat + composer returned,
    // and never navigate any chat list or accidentally exit the Meta AI chat.
    boolean returnFromCloneVerifiedViewer(String projectId,int nextScene,WhatsAppCloneChatVision.Candidate expected)
        throws InterruptedException {
        if(!WhatsAppCloneSceneAssist.canAct(this,projectId,nextScene))return false;
        // Genuine chat + Message composer is positive proof of a completed viewer return,
        // including the keyboard-lifted composer that the old 65% viewer heuristic misses.
        if (isCloneReturnChatVerified()) return true;
        if (isGenuineMetaAiChatWithComposerVisible()) return awaitReturnToMetaAiChat(projectId, nextScene, 2200L);
        int window=WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this);
        if (window < 0) {
            // Already exiting viewer — allow brief transition settle to verify genuine Meta AI chat + composer without pressing Back!
            return awaitReturnToMetaAiChat(projectId, nextScene, 2200L);
        }
        WhatsAppCloneChatNavigator.ViewerControlPlan plan = WhatsAppCloneChatNavigator.inspectLiveViewer(this, window);
        boolean accessibilityViewer = plan.strategy == WhatsAppCloneChatNavigator.ViewerControlStrategy.DIRECT_DOWNLOAD_NODE
            || plan.strategy == WhatsAppCloneChatNavigator.ViewerControlStrategy.OVERFLOW_SAVE_NODE
            || plan.closeNode != null;
        boolean verified = accessibilityViewer;
        if (!verified) {
            Bitmap b=captureEphemeralScreen();
            if(b==null)return awaitReturnToMetaAiChat(projectId, nextScene, 2200L);
            try{
                boolean hasHeader = WhatsAppCloneAccessProbe.hasMetaViewerHeader(this,window)
                    || WhatsAppCloneHeaderOcr.matches(b);
                boolean hasDownload = WhatsAppViewerDownloadDetector.find(b::getPixel,b.getWidth(),b.getHeight())!=null;
                boolean fpOk = expected == null || !expected.hasFingerprints()
                    || expected.matches(WhatsAppCloneVisualSaver.Fingerprint.fromViewer(b),12.0);
                verified = hasDownload && hasHeader && fpOk;
            }finally{b.recycle();}
        }
        if (!WhatsAppCloneSceneAssist.canAct(this,projectId,nextScene)) return false;
        if (isCloneReturnChatVerified()) return true;
        if (!verified || WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this) != window) {
            return awaitReturnToMetaAiChat(projectId, nextScene, 2200L);
        }
        // Recheck positive chat immediately before the one allowed viewer Back.
        if (isCloneReturnChatVerified()) return true;
        if (isGenuineMetaAiChatWithComposerVisible()) return awaitReturnToMetaAiChat(projectId, nextScene, 2200L);
        boolean backed = performGlobalAction(GLOBAL_ACTION_BACK);
        if (!backed && plan.closeNode != null) {
            backed = tapViewerCloseNodeOnce(window, plan.closeNode, projectId, nextScene);
        }
        if (!backed) return false;
        return awaitReturnToMetaAiChat(projectId, nextScene, 6500L);
    }

    /**
     * V1552 recovery helper: when resuming Scene N where Scene N-1 is already verified on disk and
     * WhatsApp Clone is still stuck in the fullscreen image viewer, press Back AT MOST ONCE and
     * confirm the viewer closed and genuine Meta AI chat + composer returned.
     */
    boolean returnFromPreviousVerifiedViewerOnce(String projectId, int scene) throws InterruptedException {
        if (scene <= 1 || !WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) return false;
        if (isCloneReturnChatVerified()) return true;
        int viewerWin = WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this);
        if (viewerWin < 0) return awaitReturnToMetaAiChat(projectId, scene, 2200L);
        if (isGenuineMetaAiChatWithComposerVisible()) return awaitReturnToMetaAiChat(projectId, scene, 2200L);
        WhatsAppCloneChatNavigator.ViewerControlPlan plan = WhatsAppCloneChatNavigator.inspectLiveViewer(this, viewerWin);
        // Resume may see the Compose box while the old viewer test still calls it a viewer.
        // Never send a second Back to a chat that has already returned.
        if (isCloneReturnChatVerified()) return true;
        boolean backed = performGlobalAction(GLOBAL_ACTION_BACK);
        if (!backed && plan.closeNode != null) {
            backed = tapViewerCloseNodeOnce(viewerWin, plan.closeNode, projectId, scene);
        }
        if (!backed) return false;
        return awaitReturnToMetaAiChat(projectId, scene, 6500L);
    }

    /** V1553: Returns true when a real Android soft-keyboard (TYPE_INPUT_METHOD) window is open. */
    boolean isCloneSoftKeyboardOpen() {
        return isInputMethodWindowVisible(this);
    }

    /** V1553: Screen Y top edge of open soft keyboard, or Integer.MAX_VALUE when closed. */
    int getCloneImeTopOnScreen() {
        return inputMethodTopOnScreen();
    }

    // Keyboard-only geometry. A lifted Message composer is not a fullscreen image viewer.
    private volatile String cloneKeyboardDismissDiagnostic = "";

    String getCloneKeyboardDismissDiagnostic() {
        return cloneKeyboardDismissDiagnostic;
    }

    private android.graphics.Point cloneKeyboardDisplaySize() {
        android.graphics.Point size = new android.graphics.Point();
        try {
            android.hardware.display.DisplayManager dm = getSystemService(android.hardware.display.DisplayManager.class);
            android.view.Display display = dm != null ? dm.getDisplay(android.view.Display.DEFAULT_DISPLAY) : null;
            if (display != null) {
                display.getRealSize(size);
                // Some Android 16 window contexts exclude the navigation inset from getRealSize().
                android.view.Display.Mode mode = display.getMode();
                if (mode != null && (size.x <= 0 || size.y <= 0)) {
                    size.set(mode.getPhysicalWidth(), mode.getPhysicalHeight());
                } else if (mode != null && mode.getPhysicalWidth() == size.x
                    && mode.getPhysicalHeight() > size.y && mode.getPhysicalHeight() <= size.y * 1.15f) {
                    size.y = mode.getPhysicalHeight();
                }
            }
        } catch (RuntimeException ignored) {}
        return size;
    }

    private Rect liveCloneKeyboardComposerBounds(AccessibilityNodeInfo composer) {
        if (composer == null) return null;
        int windowId;
        try {
            windowId = composer.getWindowId();
            if (composer.refresh() && composer.isVisibleToUser() && composer.isEditable()
                && !composer.isPassword() && composer.getPackageName() != null
                && UiCheckHelper.isWhatsAppPackage(composer.getPackageName().toString())) {
                Rect b = new Rect();
                composer.getBoundsInScreen(b);
                if (!b.isEmpty()) return b;
            }
        } catch (RuntimeException ignored) {
            // A replaced EditText can throw during refresh; reacquire it below.
            try { windowId = composer.getWindowId(); } catch (RuntimeException stale) { return null; }
        }

        // Sending can replace the old EditText node. Reacquire the live Message box in the
        // same already-verified chat rather than treating a stale refresh as keyboard closed.
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
        if (root == null) return null;
        try {
            if (root.getWindowId() != windowId) return null;
            Rect found = null;
            for (WhatsAppCloneChatNavigator.NodeSnapshot n : WhatsAppCloneChatNavigator.captureSnapshot(root)) {
                if (n == null || !n.visible || !n.enabled || !n.editable || n.width() <= 0 || n.height() <= 0) continue;
                if (!n.viewId.endsWith(":id/entry") && !n.viewId.endsWith(":id/message")
                    && !n.viewId.endsWith(":id/message_input") && !"Message".equalsIgnoreCase(n.text)
                    && !"Message".equalsIgnoreCase(n.contentDesc)) continue;
                Rect b = new Rect(n.left, n.top, n.right, n.bottom);
                if (found != null && !found.equals(b)) return null;
                found = b;
            }
            return found;
        } catch (RuntimeException ignored) { return null; }
        finally { safeRecycle(root); }
    }

    WhatsAppCloneKeyboardChevron.ComposerPosition cloneKeyboardComposerPosition(AccessibilityNodeInfo composer) {
        Rect b = liveCloneKeyboardComposerBounds(composer);
        android.graphics.Point size = cloneKeyboardDisplaySize();
        return b == null ? WhatsAppCloneKeyboardChevron.ComposerPosition.UNKNOWN
            : WhatsAppCloneKeyboardChevron.composerPosition(b.left, b.top, b.right, b.bottom, size.x, size.y);
    }

    boolean isCloneKeyboardComposerLifted(AccessibilityNodeInfo composer) {
        return cloneKeyboardComposerPosition(composer) == WhatsAppCloneKeyboardChevron.ComposerPosition.LIFTED;
    }

    private boolean hasAlignedCloneIme(AccessibilityNodeInfo composer) {
        Rect b = liveCloneKeyboardComposerBounds(composer);
        android.graphics.Point size = cloneKeyboardDisplaySize();
        return b != null && WhatsAppCloneKeyboardChevron.imeAlignedWithComposer(
            b.bottom, getCloneImeTopOnScreen(), size.y);
    }

    // Null = capture/coordinate failure; empty array = screenshot captured, no down chevron.
    private int[] captureCloneKeyboardChevron(int windowId) {
        Bitmap frame = captureCloneChatScreen(windowId);
        if (frame == null) return null;
        try {
            android.graphics.Point size = cloneKeyboardDisplaySize();
            int w = frame.getWidth(), h = frame.getHeight();
            // takeScreenshot(DEFAULT_DISPLAY) supplies full-display screen coordinates.
            // Do not reject a real nav bar simply because getRealSize omits the nav inset.
            if (w < 320 || h < w || (size.x > 0 && Math.abs(w - size.x) > w * 0.05f)
                || (size.y > 0 && Math.abs(h - size.y) > h * 0.15f)) return null;
            int stripTop = (int) (h * 0.95f);
            int[] pixels = new int[w * (h - stripTop)];
            frame.getPixels(pixels, 0, w, 0, stripTop, w, h - stripTop);
            int[] hit = WhatsAppCloneKeyboardChevron.find(pixels, w, h, stripTop);
            return hit == null ? new int[0] : new int[]{hit[0], hit[1], w, h};
        } catch (RuntimeException ignored) { return null; }
        finally { frame.recycle(); }
    }

    private AccessibilityNodeInfo findCloneKeyboardHideNavNode(int[] visualArrow) {
        android.graphics.Point size = cloneKeyboardDisplaySize();
        int w = visualArrow != null && visualArrow.length == 4 ? visualArrow[2] : size.x;
        int h = visualArrow != null && visualArrow.length == 4 ? visualArrow[3] : size.y;
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            if (windows == null) return null;
            for (AccessibilityWindowInfo window : windows) {
                if (window == null || (window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                    && window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD)) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
                queue.add(root);
                int visited = 0;
                try {
                    while (!queue.isEmpty() && visited++ < 200) {
                        AccessibilityNodeInfo n = queue.removeFirst();
                        try {
                            Rect b = new Rect();
                            n.getBoundsInScreen(b);
                            String pkg = n.getPackageName() == null ? "" : n.getPackageName().toString();
                            String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString();
                            if (n.isVisibleToUser() && n.isEnabled() && n.isClickable()
                                && WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(pkg,
                                    n.getViewIdResourceName(), desc, b.left, b.top, b.right, b.bottom, w, h, visualArrow)) {
                                return AccessibilityNodeInfo.obtain(n);
                            }
                            // A huge unrelated window hierarchy is not a navigation target.
                            for (int i = 0; i < n.getChildCount() && queue.size() < 200 - visited; i++) {
                                AccessibilityNodeInfo child = n.getChild(i);
                                if (child != null) queue.addLast(child);
                            }
                        } finally { safeRecycle(n); }
                    }
                } finally { while (!queue.isEmpty()) safeRecycle(queue.removeFirst()); }
            }
        } catch (RuntimeException ignored) {}
        finally {
            if (windows != null) for (AccessibilityWindowInfo wInfo : windows) {
                if (wInfo != null) try { wInfo.recycle(); } catch (RuntimeException ignored) {}
            }
        }
        return null;
    }

    private boolean cloneKeyboardActionAllowed(int windowId, String projectId, int scene,
        AccessibilityNodeInfo composer, boolean recentVisualArrow) {
        return WhatsAppCloneSceneAssist.canAct(this, projectId, scene)
            && WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(
                isExpectedGenuineMetaAiChatForeground(windowId),
                isCloneKeyboardComposerLifted(composer), recentVisualArrow, hasAlignedCloneIme(composer))
            && isExpectedGenuineMetaAiChatForeground(windowId);
    }

    // The three-button Android navigation Back control becomes the marked down-arrow with
    // the IME open. Its system action is used only when live IME/chevron + composer prove
    // that it is currently the keyboard-hide control, never as a blind chat Back.
    private boolean performVerifiedImeHideSystemAction(int windowId, String projectId, int scene,
        AccessibilityNodeInfo composer, boolean recentVisualArrow) {
        if (!cloneKeyboardActionAllowed(windowId, projectId, scene, composer, recentVisualArrow)) return false;
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    /**
     * Keyboard-only dismissal after verified submission. First click the marked System UI
     * navigation control (or its exact detected center). A verified IME system action is
     * the fallback when synthetic navigation taps are ignored by Android.
     */
    String dismissCloneSoftKeyboardSafely(int expectedChatWindowId, String projectId, int scene,
        AccessibilityNodeInfo composer, int attempt) throws InterruptedException {
        cloneKeyboardDismissDiagnostic = "attempt=" + attempt;
        if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) return "CANCELLED";
        if (!isExpectedGenuineMetaAiChatForeground(expectedChatWindowId)
            || composer == null || composer.getWindowId() != expectedChatWindowId) return "CHAT_MISMATCH";
        if (!isCloneKeyboardComposerLifted(composer)) {
            // Missing/stale composer is UNKNOWN, never proof that the keyboard closed.
            WhatsAppCloneKeyboardChevron.ComposerPosition position = cloneKeyboardComposerPosition(composer);
            cloneKeyboardDismissDiagnostic += " composer=" + position;
            return position == WhatsAppCloneKeyboardChevron.ComposerPosition.RETURNED
                ? "NOT_OPEN" : "KEYBOARD_NOT_PROVEN";
        }

        // An exposed System UI hide node with a live aligned IME is the fastest safe path.
        // Do not wait for Android's screenshot throttle before trying the actual marked control.
        boolean alignedBeforeCapture = hasAlignedCloneIme(composer);
        if (attempt == 1 && alignedBeforeCapture) {
            AccessibilityNodeInfo nav = findCloneKeyboardHideNavNode(null);
            boolean clickedNode = false;
            try {
                if (nav != null && nav.refresh() && nav.isVisibleToUser() && nav.isEnabled()
                    && nav.isClickable() && cloneKeyboardActionAllowed(expectedChatWindowId, projectId, scene, composer, false)) {
                    clickedNode = nav.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
            } catch (RuntimeException ignored) {}
            finally { safeRecycle(nav); }
            if (clickedNode) {
                cloneKeyboardDismissDiagnostic += " method=SYSTEM_UI_NODE_CLICK accepted=true";
                return awaitCloneKeyboardClosed(expectedChatWindowId, projectId, scene, composer);
            }
        }

        int[] arrow = captureCloneKeyboardChevron(expectedChatWindowId);
        final boolean visual = arrow != null && arrow.length == 4;
        final long observedAt = android.os.SystemClock.elapsedRealtime();
        boolean aligned = hasAlignedCloneIme(composer);
        cloneKeyboardDismissDiagnostic += " imeTop=" + getCloneImeTopOnScreen()
            + " aligned=" + aligned + " capture=" + (arrow == null ? "FAILED" : visual
                ? arrow[0] + "," + arrow[1] + "@" + arrow[2] + "x" + arrow[3] : "NO_CHEVRON");
        if (!visual && !aligned) return "KEYBOARD_NOT_PROVEN";

        boolean clicked = false;
        String method = "NONE";
        // Retry uses the OS action rather than repeatedly injecting an ignored touch.
        if (attempt > 1) {
            method = "SYSTEM_IME_HIDE_ACTION";
            clicked = performVerifiedImeHideSystemAction(expectedChatWindowId, projectId, scene, composer,
                visual && android.os.SystemClock.elapsedRealtime() - observedAt < 1200L);
        } else {
            AccessibilityNodeInfo nav = findCloneKeyboardHideNavNode(visual ? arrow : null);
            try {
                if (nav != null && nav.refresh() && nav.isVisibleToUser() && nav.isEnabled()
                    && nav.isClickable() && cloneKeyboardActionAllowed(expectedChatWindowId, projectId, scene, composer,
                        visual && android.os.SystemClock.elapsedRealtime() - observedAt < 1200L)) {
                    method = "SYSTEM_UI_NODE_CLICK";
                    clicked = nav.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
            } catch (RuntimeException ignored) {}
            finally { safeRecycle(nav); }

            if (!clicked && visual) {
                method = "MARKED_NAV_ARROW_GESTURE";
                final AtomicBoolean ok = new AtomicBoolean(false);
                final CountDownLatch latch = new CountDownLatch(1);
                getMainHandler().post(() -> {
                    try {
                        if (android.os.SystemClock.elapsedRealtime() - observedAt > 1800L
                            || !cloneKeyboardActionAllowed(expectedChatWindowId, projectId, scene, composer, true)) {
                            latch.countDown();
                            return;
                        }
                        Path path = new Path();
                        path.moveTo(arrow[0], arrow[1]);
                        GestureDescription gesture = new GestureDescription.Builder()
                            .addStroke(new GestureDescription.StrokeDescription(path, 0, 65)).build();
                        boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                            @Override public void onCompleted(GestureDescription g) { ok.set(true); latch.countDown(); }
                            @Override public void onCancelled(GestureDescription g) { latch.countDown(); }
                        }, getMainHandler());
                        if (!dispatched) latch.countDown();
                    } catch (RuntimeException ignored) { latch.countDown(); }
                });
                clicked = latch.await(2400L, TimeUnit.MILLISECONDS) && ok.get();
            } else if (!clicked && aligned) {
                method = "SYSTEM_IME_HIDE_ACTION";
                clicked = performVerifiedImeHideSystemAction(expectedChatWindowId, projectId, scene, composer, false);
            }
        }
        cloneKeyboardDismissDiagnostic += " method=" + method + " accepted=" + clicked;
        if (!clicked) return "TAP_FAILED";

        return awaitCloneKeyboardClosed(expectedChatWindowId, projectId, scene, composer);
    }

    /** Wait for two consecutive live, returned composer observations; a tap callback alone
     * is not a dismissal. IME/window animations may briefly expose stale accessibility nodes. */
    private String awaitCloneKeyboardClosed(int windowId, String projectId, int scene,
        AccessibilityNodeInfo composer) throws InterruptedException {
        long deadline = android.os.SystemClock.elapsedRealtime() + 2600L;
        int consecutiveClosed = 0;
        do {
            Thread.sleep(200L);
            if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) return "CANCELLED";
            if (!isExpectedGenuineMetaAiChatForeground(windowId)) {
                // Transient accessibility-tree replacement during IME animation is read-only.
                consecutiveClosed = 0;
                continue;
            }
            WhatsAppCloneKeyboardChevron.ComposerPosition position = cloneKeyboardComposerPosition(composer);
            boolean aligned = hasAlignedCloneIme(composer);
            consecutiveClosed = WhatsAppCloneKeyboardChevron.nextClosedObservation(consecutiveClosed, position, aligned);
            if (consecutiveClosed >= 2 && isGenuineMetaAiChatWithComposerVisible()) {
                cloneKeyboardDismissDiagnostic += " confirmed=RETURNED_COMPOSER_TWICE";
                return "DISMISSED";
            }
        } while (android.os.SystemClock.elapsedRealtime() < deadline);
        cloneKeyboardDismissDiagnostic += " confirmed=NO_STABLE_RETURN";
        return isExpectedGenuineMetaAiChatForeground(windowId) ? "STILL_OPEN" : "CHAT_EXITED";
    }

    /**
     * V1553: Safe single gesture tap fallback for WhatsApp's visible double-down scroll-to-bottom
     * button when Accessibility ACTION_CLICK is unsupported or returns false.
     */
    boolean tapCloneScrollToBottomButton(
        int windowId,
        int x,
        int y,
        int sourceWidth,
        int sourceHeight,
        String projectId,
        int scene
    ) {
        if (x <= 0 || y <= 0 || sourceWidth <= 0 || sourceHeight <= 0) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        final CountDownLatch latch = new CountDownLatch(1);
        getMainHandler().post(() -> {
            try {
                if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)
                    || !WhatsAppCloneSceneAssist.sameForeground(this, windowId)) {
                    latch.countDown();
                    return;
                }
                int imeTop = inputMethodTopOnScreen();
                android.hardware.display.DisplayManager dm = getSystemService(android.hardware.display.DisplayManager.class);
                android.view.Display disp = dm != null ? dm.getDisplay(android.view.Display.DEFAULT_DISPLAY) : null;
                android.graphics.Point sz = new android.graphics.Point();
                if (disp != null) disp.getRealSize(sz);
                int dispW = sz.x > 0 ? sz.x : sourceWidth;
                int dispH = sz.y > 0 ? sz.y : sourceHeight;
                float tapX = (x / (float) sourceWidth) * dispW;
                float tapY = (y / (float) sourceHeight) * dispH;
                if (tapX <= 0f || tapY <= 0f || tapX >= dispW || tapY >= dispH
                    || (imeTop > 0 && imeTop < Integer.MAX_VALUE && tapY >= imeTop)) {
                    latch.countDown();
                    return;
                }
                Path path = new Path();
                path.moveTo(tapX, tapY);
                GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 65))
                    .build();
                boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) {
                        ok.set(true);
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription g) {
                        latch.countDown();
                    }
                }, getMainHandler());
                if (!dispatched) latch.countDown();
            } catch (RuntimeException ignored) {
                latch.countDown();
            }
        });
        try {
            return latch.await(2000L, TimeUnit.MILLISECONDS) && ok.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean isExpectedGenuineMetaAiChatForeground(int expectedChatWindowId) {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
        if (root == null) return false;
        try {
            if (expectedChatWindowId >= 0 && root.getWindowId() != expectedChatWindowId) return false;
            Rect wb = new Rect();
            root.getBoundsInScreen(wb);
            if (wb.width() <= 0 || wb.height() <= 0) return false;
            int topLimit = wb.top + Math.round(wb.height() * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, topLimit);
            return header.meta && !header.personalOrGroupConflict && !header.fakeTitleVariant;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    private boolean tapViewerCloseNodeOnce(
        int windowId,
        WhatsAppCloneChatNavigator.NodeSnapshot closeNode,
        String projectId,
        int scene
    ) {
        if (closeNode == null || closeNode.width() <= 0 || closeNode.height() <= 0) return false;
        final int cx = closeNode.centerX();
        final int cy = closeNode.centerY();
        if (cx <= 0 || cy <= 0) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        final CountDownLatch latch = new CountDownLatch(1);
        getMainHandler().post(() -> {
            try {
                if (!WhatsAppCloneSceneAssist.canAct(this, projectId, scene)
                    || WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this) != windowId) {
                    latch.countDown();
                    return;
                }
                Path path = new Path();
                path.moveTo(cx, cy);
                GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 70))
                    .build();
                boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) {
                        ok.set(true);
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription g) {
                        latch.countDown();
                    }
                }, getMainHandler());
                if (!dispatched) latch.countDown();
            } catch (RuntimeException ignored) {
                latch.countDown();
            }
        });
        try {
            return latch.await(2000L, TimeUnit.MILLISECONDS) && ok.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // Read-only return verification. A genuine chat with its Message composer is sufficient
    // positive evidence that the fullscreen viewer is closed; don't let the legacy viewer
    // heuristic veto it just because Android reopened the soft keyboard on return.
    boolean awaitReturnToMetaAiChat(String projectId, int scene, long timeoutMs) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        while (android.os.SystemClock.elapsedRealtime() < end && WhatsAppCloneSceneAssist.canAct(this, projectId, scene)) {
            Thread.sleep(350L);
            if (WhatsAppCloneSceneAssist.canAct(this, projectId, scene) && isCloneReturnChatVerified()) return true;
        }
        return WhatsAppCloneSceneAssist.canAct(this, projectId, scene) && isCloneReturnChatVerified();
    }

    boolean isCloneReturnChatVerified() {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
        if (root == null) return false;
        try {
            Rect wb = new Rect();
            root.getBoundsInScreen(wb);
            if (wb.width() <= 0 || wb.height() <= 0) return false;
            int topLimit = wb.top + Math.round(wb.height() * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, topLimit);
            boolean genuineHeader = header.meta && !header.personalOrGroupConflict && !header.fakeTitleVariant;
            if (!genuineHeader) return false;
            return WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
                WhatsAppCloneChatNavigator.captureSnapshot(root), wb.width(), wb.height(), genuineHeader);
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    private boolean isGenuineMetaAiChatWithComposerVisible() {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
        if (root == null) return false;
        try {
            Rect wb = new Rect();
            root.getBoundsInScreen(wb);
            if (wb.width() <= 0 || wb.height() <= 0) return false;
            int topLimit = wb.top + Math.round(wb.height() * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
            // Allow composer lifted upward when the soft keyboard is still open (0.35f matches inspect()).
            int bottomStart = wb.top + Math.round(wb.height() * 0.35f);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, topLimit);
            if (!header.meta || header.personalOrGroupConflict || header.fakeTitleVariant) return false;
            List<WhatsAppCloneChatNavigator.NodeSnapshot> nodes = WhatsAppCloneChatNavigator.captureSnapshot(root);
            for (WhatsAppCloneChatNavigator.NodeSnapshot n : nodes) {
                if (n != null && n.visible && n.editable && n.top >= bottomStart && n.width() > 0 && n.height() > 0) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    /**
     * V1548: Clicks a verified Download / Save / Overflow -> Save control inside an open
     * WhatsApp Clone fullscreen image viewer using fresh AccessibilityNodeInfo lookup.
     */
    boolean performCloneViewerDownloadClick(int windowId, String projectId, int scene) {
        if (!WhatsAppCloneVisualSaver.canAct(this, projectId, scene)) return false;
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
        if (root == null) return false;
        try {
            if (root.getWindowId() != windowId) return false;
            Rect wb = new Rect();
            root.getBoundsInScreen(wb);
            int topZone = wb.top + Math.round(wb.height() * 0.22f);
            // Pass 1: direct Download/Save button or already-open overflow Save menu item.
            AccessibilityNodeInfo direct = findViewerActionNode(root, topZone, wb.top + Math.round(wb.height() * 0.65f), false);
            if (direct != null) {
                try {
                    if (direct.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                    Rect db = new Rect();
                    direct.getBoundsInScreen(db);
                    if (!db.isEmpty()) {
                        return tapCloneViewerDownload(windowId, db.centerX(), db.centerY(),
                            wb.width(), wb.height(), android.os.SystemClock.elapsedRealtime(), projectId, scene);
                    }
                } finally {
                    safeRecycle(direct);
                }
            }
            // Pass 2: Overflow menu (three dots) -> wait briefly -> click Save menu item.
            AccessibilityNodeInfo overflow = findViewerActionNode(root, topZone, topZone, true);
            if (overflow != null) {
                boolean opened = false;
                try {
                    opened = overflow.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    if (!opened) {
                        Rect ob = new Rect();
                        overflow.getBoundsInScreen(ob);
                        if (!ob.isEmpty()) {
                            opened = tapCloneViewerDownload(windowId, ob.centerX(), ob.centerY(),
                                wb.width(), wb.height(), android.os.SystemClock.elapsedRealtime(), projectId, scene);
                        }
                    }
                } finally {
                    safeRecycle(overflow);
                }
                if (opened) {
                    try { Thread.sleep(550L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                    AccessibilityNodeInfo menuRoot = WhatsAppCloneAccessProbe.activeWhatsAppRoot(this);
                    if (menuRoot != null) {
                        try {
                            Rect mb = new Rect();
                            menuRoot.getBoundsInScreen(mb);
                            AccessibilityNodeInfo saveItem = findViewerActionNode(
                                menuRoot, mb.top + Math.round(mb.height() * 0.22f),
                                mb.top + Math.round(mb.height() * 0.70f), false);
                            if (saveItem != null) {
                                try {
                                    if (saveItem.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                                    Rect sb = new Rect();
                                    saveItem.getBoundsInScreen(sb);
                                    if (!sb.isEmpty()) {
                                        return tapCloneViewerDownload(windowId, sb.centerX(), sb.centerY(),
                                            mb.width(), mb.height(), android.os.SystemClock.elapsedRealtime(), projectId, scene);
                                    }
                                } finally {
                                    safeRecycle(saveItem);
                                }
                            }
                        } finally {
                            safeRecycle(menuRoot);
                        }
                    }
                }
            }
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    private static AccessibilityNodeInfo findViewerActionNode(
        AccessibilityNodeInfo root, int topZone, int saveMaxBottom, boolean overflowOnly
    ) {
        if (root == null) return null;
        java.util.ArrayDeque<AccessibilityNodeInfo> q = new java.util.ArrayDeque<>();
        q.add(AccessibilityNodeInfo.obtain(root));
        int visited = 0;
        try {
            while (!q.isEmpty() && visited++ < 420) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    if (n.isVisibleToUser() && n.isEnabled() && !n.isEditable()) {
                        Rect b = new Rect();
                        n.getBoundsInScreen(b);
                        String idLow = n.getViewIdResourceName() != null ? n.getViewIdResourceName().toLowerCase(java.util.Locale.ROOT) : "";
                        String txtLow = n.getText() != null ? n.getText().toString().replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT) : "";
                        String descLow = n.getContentDescription() != null ? n.getContentDescription().toString().replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT) : "";
                        boolean match = overflowOnly
                            ? (b.bottom <= topZone && WhatsAppCloneChatNavigator.isOverflowMenuNode(idLow, txtLow, descLow))
                            : ((b.bottom <= topZone && WhatsAppCloneChatNavigator.isDirectDownloadNode(idLow, txtLow, descLow))
                                || (b.bottom <= saveMaxBottom && WhatsAppCloneChatNavigator.isOverflowSaveLabel(txtLow.isEmpty() ? descLow : txtLow)));
                        if (match) {
                            AccessibilityNodeInfo clickTarget = n.isClickable() ? AccessibilityNodeInfo.obtain(n) : null;
                            if (clickTarget == null) {
                                AccessibilityNodeInfo p = n.getParent();
                                for (int d = 0; d < 3 && p != null; d++) {
                                    if (p.isClickable() && p.isEnabled() && !p.isScrollable()) {
                                        clickTarget = p;
                                        p = null;
                                        break;
                                    }
                                    AccessibilityNodeInfo next = p.getParent();
                                    safeRecycle(p);
                                    p = next;
                                }
                                safeRecycle(p);
                            }
                            return clickTarget != null ? clickTarget : AccessibilityNodeInfo.obtain(n);
                        }
                    }
                    for (int i = 0; i < n.getChildCount() && q.size() < 420 - visited; i++) {
                        AccessibilityNodeInfo ch = n.getChild(i);
                        if (ch != null) q.addLast(ch);
                    }
                } finally {
                    safeRecycle(n);
                }
            }
        } finally {
            while (!q.isEmpty()) safeRecycle(q.removeFirst());
        }
        return null;
    }

    Bitmap captureCloneViewerScreen(int windowId) {
        if (Build.VERSION.SDK_INT < 30 || !isServiceRunning() || serviceInterrupted
            || !WhatsAppCloneVisualSaver.isRunning()
            || WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this) != windowId) return null;
        Bitmap bitmap = captureEphemeralScreen();
        if (bitmap != null && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this) != windowId) {
            bitmap.recycle();
            return null;
        }
        return bitmap;
    }

    // Dedicated one-shot user-authorized action, never routed through the
    // generic WhatsApp allowlist. Recheck the viewer on the dispatch thread.
    boolean tapCloneViewerDownload(int windowId, int x, int y, int screenWidth, int screenHeight,
                                   long screenshotElapsedMs, String projectId, int scene) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicBoolean expired = new AtomicBoolean(false);
        getMainHandler().post(() -> {
            long age=android.os.SystemClock.elapsedRealtime()-screenshotElapsedMs;
            if (expired.get() || age<0||age>4500L||!WhatsAppCloneVisualSaver.canAct(this, projectId, scene)
                || WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(this) != windowId) {
                latch.countDown(); return;
            }
            try {
                // Refuse coordinate dispatch if display geometry no longer
                // equals the verified ephemeral screenshot.
                android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
                WindowManager manager=(WindowManager)getSystemService(Context.WINDOW_SERVICE);
                if(manager==null){latch.countDown();return;}
                manager.getDefaultDisplay().getRealMetrics(metrics);
                if(metrics.widthPixels!=screenWidth||metrics.heightPixels!=screenHeight
                    ||x<=0||x>=screenWidth||y<=0||y>=screenHeight){latch.countDown();return;}
                Path path = new Path();
                path.moveTo(x,y);
                GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path,0,60)).build();
                boolean sent = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gestureDescription) {
                        completed.set(true); latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription gestureDescription) { latch.countDown(); }
                }, getMainHandler());
                if (!sent) latch.countDown();
            } catch (RuntimeException denied) { latch.countDown(); }
        });
        try {
            boolean result = latch.await(2000L,TimeUnit.MILLISECONDS) && completed.get();
            expired.set(true);
            return result;
        } catch (InterruptedException e) {
            expired.set(true); Thread.currentThread().interrupt(); return false;
        }
    }

    static boolean startWhatsAppCloneProbe() {
        JarvisAccessibilityService service = instance;
        if (!isServiceRunning() || serviceInterrupted || service == null || WhatsAppCloneVisualSaver.isRunning() || WhatsAppCloneSceneAssist.isRunning()) return false;
        boolean started = WhatsAppCloneAccessProbe.start(service,
            () -> getMainHandler().post(service::syncConfiguredPackageNames));
        if (started) getMainHandler().post(service::syncConfiguredPackageNames);
        return started;
    }

    public static ServiceSnapshot getStatusSnapshot(Context context) {
        boolean enabledInSettings = isServiceEnabledInSettings(context);
        boolean connected = isServiceRunning();
        boolean interrupted = serviceInterrupted;
        JarvisAccessibilityService current = instance;
        if (connected && !interrupted && current != null) {
            current.updateActivePackageFromRoot();
        }
        String status = determineStatus(enabledInSettings, connected, interrupted);
        String reportedPkg = isApprovedTargetPackage(context, activeWindowPackage)
            ? activeWindowPackage
            : "";
        return new ServiceSnapshot(
            enabledInSettings,
            connected,
            interrupted,
            status,
            reportedPkg
        );
    }

    public static String getObservedForegroundPackage() {
        JarvisAccessibilityService current = instance;
        if (SERVICE_CONNECTED.get() && !serviceInterrupted && current != null) {
            current.updateActivePackageFromRoot();
        }
        return activeWindowPackage != null ? activeWindowPackage : "";
    }

    public static long getUiTransitionSequence() {
        return UI_TRANSITION_SEQ.get();
    }

    public static AutomationDriver.NotificationSignal getRecentTargetNotification(
        Context context,
        String targetAlias,
        long maxAgeMs
    ) {
        long ts = lastTargetNotificationTimeMs;
        if (ts <= 0L || System.currentTimeMillis() - ts > Math.max(500L, maxAgeMs)) {
            return null;
        }
        String pkg = lastTargetNotificationPkg;
        String summary = lastTargetNotificationSummary;
        if (isBlank(pkg) || isBlank(summary)) {
            return null;
        }
        if (!isBlank(targetAlias) && context != null
            && !matchesRequestedTarget(context, pkg, targetAlias)) {
            return null;
        }
        return new AutomationDriver.NotificationSignal(pkg, summary, ts);
    }

    static String determineStatus(boolean enabledInSettings, boolean connected, boolean interrupted) {
        if (!enabledInSettings) {
            return STATUS_DISABLED;
        }
        if (connected && !interrupted) {
            return STATUS_CONNECTED;
        }
        return interrupted ? STATUS_DISCONNECTED : STATUS_CONNECTING;
    }

    public static boolean isServiceEnabledInSettings(Context context) {
        if (context == null) {
            return false;
        }
        ComponentName expectedComponent =
            new ComponentName(context, JarvisAccessibilityService.class);

        AccessibilityManager accessibilityManager =
            (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (accessibilityManager != null) {
            List<AccessibilityServiceInfo> enabledServices =
                accessibilityManager.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK
                );
            if (enabledServices != null) {
                for (AccessibilityServiceInfo info : enabledServices) {
                    if (info == null) {
                        continue;
                    }
                    if (info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null) {
                        ServiceInfo si = info.getResolveInfo().serviceInfo;
                        if (expectedComponent.getPackageName().equals(si.packageName)
                            && expectedComponent.getClassName().equals(si.name)) {
                            return true;
                        }
                    }
                    String id = info.getId();
                    if (id != null) {
                        ComponentName parsedId = ComponentName.unflattenFromString(id);
                        if (expectedComponent.equals(parsedId)
                            || MainActivity.matchesEnabledServicesSetting(
                                id,
                                expectedComponent.getPackageName(),
                                expectedComponent.getClassName()
                            )) {
                            return true;
                        }
                    }
                }
            }
        }

        try {
            ContentResolver resolver = context.getContentResolver();
            if (resolver != null) {
                int accEnabled = Settings.Secure.getInt(
                    resolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                );
                if (accEnabled == 1) {
                    String settingValue = Settings.Secure.getString(
                        resolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                    );
                    if (MainActivity.matchesEnabledServicesSetting(
                        settingValue,
                        expectedComponent.getPackageName(),
                        expectedComponent.getClassName()
                    )) {
                        return true;
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }

        return false;
    }

    public static String getVerifiedTargetPackage(Context context, String alias) {
        if (context == null || isBlank(alias)) {
            return "";
        }
        String key = preferenceKeyForAlias(alias);
        if (key == null) {
            return "";
        }
        SharedPreferences prefs =
            context.getSharedPreferences(PREFS_VERIFIED_TARGETS, Context.MODE_PRIVATE);
        String pkg = prefs.getString(key, "");
        return isValidAndroidPackageFormat(pkg) && !isDisallowedPackage(pkg) ? pkg : "";
    }

    public static ActionResult confirmVerifiedTargetPackage(
        Context context,
        String alias,
        String packageName
    ) {
        if (context == null) {
            return ActionResult.error(ResultCode.INVALID_ARGUMENT, "Missing context.", "");
        }
        String prefKey = preferenceKeyForAlias(alias);
        if (prefKey == null) {
            return ActionResult.error(
                ResultCode.INVALID_ARGUMENT,
                "Only 'meta_ai' or 'vn_editor' can be registered as device-verified packages.",
                ""
            );
        }
        String pkg = packageName != null ? packageName.trim() : "";
        if (!isValidAndroidPackageFormat(pkg) || isDisallowedPackage(pkg)) {
            return ActionResult.error(
                ResultCode.INVALID_ARGUMENT,
                "Invalid or disallowed Android package identifier. Inspect the real package name in Android App Info first.",
                ""
            );
        }
        SharedPreferences prefs =
            context.getSharedPreferences(PREFS_VERIFIED_TARGETS, Context.MODE_PRIVATE);
        prefs.edit().putString(prefKey, pkg).apply();
        JarvisAccessibilityService current = instance;
        if (current != null) {
            current.syncConfiguredPackageNames();
        }
        return ActionResult.success(
            "Device-verified package saved for " + alias + ": " + pkg,
            pkg,
            "verified_target"
        );
    }

    private void syncConfiguredPackageNames() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) {
                return;
            }
            Set<String> pkgs = new HashSet<>(CONFIRMED_TARGET_PACKAGES);
            pkgs.add(PKG_MEDIA_PICKER);
            pkgs.add(PKG_AOSP_MEDIA_PICKER);
            pkgs.add(PKG_GOOGLE_PHOTOPICKER);
            Context appCtx = getApplicationContext();
            String verifiedMeta = getVerifiedTargetPackage(appCtx, "meta_ai");
            if (!isBlank(verifiedMeta)) {
                pkgs.add(verifiedMeta.trim());
            }
            String verifiedVn = getVerifiedTargetPackage(appCtx, "vn_editor");
            if (!isBlank(verifiedVn)) {
                pkgs.add(verifiedVn.trim());
            }
            if (WhatsAppCloneAccessProbe.isRunning() || WhatsAppCloneVisualSaver.isRunning() || WhatsAppCloneSceneAssist.isRunning()) pkgs.add(WhatsAppCloneAccessProbe.PACKAGE);
            info.packageNames = pkgs.toArray(new String[0]);
            setServiceInfo(info);
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to sync AccessibilityService packageNames: " + e.getClass().getSimpleName());
        }
    }

    static String preferenceKeyForAlias(String alias) {
        if (isBlank(alias)) {
            return null;
        }
        String norm = alias.trim().toLowerCase(Locale.ROOT);
        if ("meta_ai".equals(norm) || "metaai".equals(norm)) {
            return KEY_VERIFIED_META_AI;
        }
        if ("vn_editor".equals(norm) || "vn".equals(norm)) {
            return KEY_VERIFIED_VN_EDITOR;
        }
        return null;
    }

    static boolean isValidAndroidPackageFormat(String packageName) {
        if (isBlank(packageName)) {
            return false;
        }
        String trimmed = packageName.trim();
        if (trimmed.length() < 3 || trimmed.length() > 150 || !trimmed.contains(".")) {
            return false;
        }
        return trimmed.matches("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");
    }

    static boolean isDisallowedPackage(String packageName) {
        if (isBlank(packageName)) {
            return true;
        }
        String trimmed = packageName.trim().toLowerCase(Locale.ROOT);
        return DISALLOWED_PACKAGE_PREFIXES.contains(trimmed);
    }

    static boolean isApprovedTargetPackage(Context context, String packageName) {
        return isApprovedTargetPackage(
            packageName,
            getVerifiedTargetPackage(context, "meta_ai"),
            getVerifiedTargetPackage(context, "vn_editor")
        );
    }

    static boolean isApprovedTargetPackage(
        String packageName,
        String verifiedMetaAiPackage,
        String verifiedVnEditorPackage
    ) {
        if (isBlank(packageName) || isDisallowedPackage(packageName)) {
            return false;
        }
        String trimmed = packageName.trim();
        if (CONFIRMED_TARGET_PACKAGES.contains(trimmed)) {
            return true;
        }
        if (!isBlank(verifiedMetaAiPackage) && trimmed.equals(verifiedMetaAiPackage.trim())) {
            return true;
        }
        return !isBlank(verifiedVnEditorPackage) && trimmed.equals(verifiedVnEditorPackage.trim());
    }

    static boolean matchesRequestedTarget(
        Context context,
        String activePackage,
        String requestedTarget
    ) {
        return matchesRequestedTarget(
            activePackage,
            requestedTarget,
            getVerifiedTargetPackage(context, "meta_ai"),
            getVerifiedTargetPackage(context, "vn_editor")
        );
    }

    static boolean matchesRequestedTarget(
        String activePackage,
        String requestedTarget,
        String verifiedMetaAiPackage,
        String verifiedVnEditorPackage
    ) {
        String normalized = requestedTarget == null ? "" : requestedTarget.trim().toLowerCase(Locale.ROOT);
        if ("file_picker".equals(normalized)) {
            if (isBlank(activePackage) || isDisallowedPackage(activePackage)) {
                return false;
            }
            Set<String> pickerSet = STATIC_TARGET_ALIASES.get("file_picker");
            return pickerSet != null && pickerSet.contains(activePackage.trim());
        }
        if (!isApprovedTargetPackage(activePackage, verifiedMetaAiPackage, verifiedVnEditorPackage)) {
            return false;
        }
        if (isBlank(requestedTarget)) {
            return true;
        }
        Set<String> staticSet = STATIC_TARGET_ALIASES.get(normalized);
        if (staticSet != null) {
            return staticSet.contains(activePackage);
        }
        if ("meta_ai".equals(normalized) || "metaai".equals(normalized)) {
            return PKG_CHROME.equals(activePackage)
                || (!isBlank(verifiedMetaAiPackage)
                    && activePackage.equals(verifiedMetaAiPackage.trim()));
        }
        if ("vn_editor".equals(normalized) || "vn".equals(normalized)) {
            if (isBlank(verifiedVnEditorPackage)) {
                return false;
            }
            return activePackage.equals(verifiedVnEditorPackage.trim())
                || PKG_DOCUMENTS_UI_GOOGLE.equals(activePackage);
        }
        return isApprovedTargetPackage(
            requestedTarget.trim(),
            verifiedMetaAiPackage,
            verifiedVnEditorPackage
        ) && activePackage.equals(requestedTarget.trim());
    }

    static boolean isKnownTargetFilter(
        String requestedTarget,
        String verifiedMetaAiPackage,
        String verifiedVnEditorPackage
    ) {
        if (isBlank(requestedTarget)) {
            return true;
        }
        String normalized = requestedTarget.trim().toLowerCase(Locale.ROOT);
        if (STATIC_TARGET_ALIASES.containsKey(normalized)
            || "meta_ai".equals(normalized)
            || "metaai".equals(normalized)
            || "vn_editor".equals(normalized)
            || "vn".equals(normalized)) {
            return true;
        }
        return isApprovedTargetPackage(
            requestedTarget.trim(),
            verifiedMetaAiPackage,
            verifiedVnEditorPackage
        );
    }

    public static void inspectVisibleElements(
        Context context,
        String targetApp,
        ActionCallback callback
    ) {
        runWorkerTask(context, callback, service -> service.performInspectVisibleElements(targetApp));
    }

    // Internal Flow driver only. Generic dashboard/bridge inspection keeps editable values redacted.
    static void inspectFlowAutomationElements(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performInspectVisibleElements("google_flow", true));
    }

    // Internal native Meta AI workflow only; dashboard inspection remains redacted.
    static void inspectNativeMetaAiAutomationElements(Context context, ActionCallback callback) {
        runWorkerTask(context,callback,service->service.performInspectVisibleElements("meta_ai",false,true));
    }

    public static void readApprovedResponseText(
        Context context,
        String targetApp,
        ActionCallback callback
    ) {
        if (isBlank(targetApp)) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.INVALID_ARGUMENT,
                    "Explicit approved targetApp is required to read visible output text.",
                    ""
                )
            );
            return;
        }
        runWorkerTask(context, callback, service -> service.performReadApprovedResponseText(targetApp));
    }

    public static void clickElement(
        Context context,
        String viewId,
        String contentDesc,
        String text,
        String targetApp,
        ActionCallback callback
    ) {
        if (isBlank(viewId) && isBlank(contentDesc) && isBlank(text)) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.INVALID_ARGUMENT,
                    "viewId, contentDesc, or text is required to click an element.",
                    ""
                )
            );
            return;
        }
        runWorkerTask(
            context,
            callback,
            service -> service.performClickElement(viewId, contentDesc, text, targetApp)
        );
    }

    public static void setText(
        Context context,
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetApp,
        ActionCallback callback
    ) {
        if (inputText == null) {
            deliverResult(
                callback,
                ActionResult.error(ResultCode.INVALID_ARGUMENT, "inputText cannot be null.", "")
            );
            return;
        }
        boolean hasSelector = !isBlank(viewId) || !isBlank(contentDesc) || !isBlank(text);
        boolean hasExplicitApprovedTarget = !isBlank(targetApp)
            && context != null
            && isKnownTargetFilter(
                targetApp,
                getVerifiedTargetPackage(context, "meta_ai"),
                getVerifiedTargetPackage(context, "vn_editor")
            );
        if (!hasSelector && !hasExplicitApprovedTarget) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.INVALID_ARGUMENT,
                    "viewId, contentDesc, text, or an explicit approved targetApp is required.",
                    ""
                )
            );
            return;
        }
        runWorkerTask(
            context,
            callback,
            service -> service.performSetText(viewId, contentDesc, text, inputText, targetApp)
        );
    }

    /**
     * Copies exact inputText to ClipboardManager, focuses the editable Compose/View field, clears any
     * partial leftover content to prevent duplication, pastes via ACTION_PASTE, and verifies full text.
     */
    public static void focusAndPasteText(
        Context context,
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetApp,
        ActionCallback callback
    ) {
        if (inputText == null || inputText.trim().isEmpty()) {
            deliverResult(
                callback,
                ActionResult.error(ResultCode.INVALID_ARGUMENT, "inputText cannot be empty.", "")
            );
            return;
        }
        runWorkerTask(
            context,
            callback,
            service -> service.performFocusAndPasteText(viewId, contentDesc, text, inputText, targetApp)
        );
    }

    /** Safely dismisses an open soft keyboard inside targetApp without exiting the current screen/project. */
    public static void dismissTargetKeyboard(
        Context context,
        String targetApp,
        ActionCallback callback
    ) {
        runWorkerTask(
            context,
            callback,
            service -> service.performDismissTargetKeyboard(targetApp)
        );
    }

    public static void scroll(
        Context context,
        String direction,
        String targetApp,
        ActionCallback callback
    ) {
        final String dir = direction == null ? "forward" : direction.trim().toLowerCase(Locale.ROOT);
        if (!"forward".equals(dir) && !"backward".equals(dir)) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.INVALID_ARGUMENT,
                    "direction must be 'forward' or 'backward'.",
                    ""
                )
            );
            return;
        }
        runWorkerTask(context, callback, service -> service.performScroll(dir, targetApp));
    }

    public static void inspectChatGptDraft(Context context, String expected, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performChatGptDraftState(expected));
    }

    public static void dismissChatGptKeyboard(Context context, String expected, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performDismissChatGptKeyboard(expected));
    }

    public static void findChatGptVisualSend(Context context, String expected, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performFindChatGptVisualSend(expected));
    }

    public static void findChatGptVisualBottom(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performFindChatGptVisualBottom());
    }

    public static void findMetaAiVisualSend(Context context, String expected, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performFindMetaAiVisualSend(expected));
    }

    private static AutomationDriver.UiElementInfo matchingMetaAiDraft(
        List<AutomationDriver.UiElementInfo> nodes, String expected, boolean nativeApp) {
        if (expected == null || expected.trim().isEmpty() || MetaAiViewerControls.isViewer(nodes)
            || UiCheckHelper.containsLoginOrCaptcha(nodes) || UiCheckHelper.isGenerationStillInProgress(nodes)
            || !UiCheckHelper.detectBlockingErrorText(nodes).isEmpty()) return null;
        if (nativeApp) return MetaAiViewerControls.verifiedComposerDraft(nodes, expected, true);
        AutomationDriver.UiElementInfo matched = null;
        for (AutomationDriver.UiElementInfo node : nodes) {
            if (!MetaAiViewerControls.hasBounds(node) || !node.editable || !node.enabled
                || !verifyEnteredText(expected, node.text, false).verified) continue;
            if (matched != null) return null;
            matched = node;
        }
        return matched;
    }

    private ActionResult performFindMetaAiVisualSend(String expected) {
        String pkg = getVerifiedTargetPackage(getApplicationContext(), "meta_ai");
        if (Build.VERSION.SDK_INT < 30 || isBlank(pkg))
            return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Meta AI visual Send unavailable.", "");
        final boolean nativeApp = "com.facebook.stella".equals(pkg);
        ActionResult before = performInspectVisibleElements(pkg, false, nativeApp);
        if (!before.ok) return before;
        AutomationDriver.UiElementInfo composer = matchingMetaAiDraft(
            AccessibilityAutomationDriver.toElementsList(before.elements), expected, nativeApp);
        if (composer == null)
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "Meta AI current draft not verified.", pkg);
        final int imeTop=nativeApp?inputMethodTopOnScreen():Integer.MAX_VALUE;
        Bitmap bitmap = captureEphemeralScreen();
        if (bitmap == null) return ActionResult.error(ResultCode.ACTION_FAILED, "Screenshot unavailable.", pkg);
        ChatGptSendIconDetector.Bounds hit;
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int composerH = Math.max(0, composer.bottom - composer.top);
            int searchL = Math.max(w * 2 / 3, composer.right - w / 3);
            int searchT = Math.max(0, composerH < 140 ? composer.top - w / 16 : composer.bottom - w / 4);
            int searchR = Math.min(w, composer.right + w / 4);
            // Search only the live native target above the actual IME window.
            int searchB = Math.min(composer.bottom + w / 4, imeTop > 0 ? imeTop : h);
            hit = ChatGptSendIconDetector.findMeta(bitmap::getPixel, w, h,
                searchL, searchT, searchR, searchB);
            if (hit == null && UiCheckHelper.isWhatsAppPackage(pkg)) {
                hit = ChatGptSendIconDetector.findWhatsAppMetaSend(bitmap::getPixel, w, h,
                    Math.max(w*2/3, composer.right-w/6),
                    Math.max(0, composer.top-w/10),
                    searchR,
                    Math.min(h, composer.bottom+w/6));
            }
        } finally { bitmap.recycle(); }
        if (hit == null || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No unique Meta AI Send icon.", pkg);
        ActionResult after = performInspectVisibleElements(pkg, false, nativeApp);
        if (!after.ok) return after;
        AutomationDriver.UiElementInfo current = matchingMetaAiDraft(
            AccessibilityAutomationDriver.toElementsList(after.elements), expected, nativeApp);
        if (current == null || !MetaAiViewerControls.sameComposerGeometry(composer,current)
            || (nativeApp && (imeTop!=inputMethodTopOnScreen() || hit.bottom>=imeTop))
            || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ACTION_FAILED, "Meta AI draft/toolbar or keyboard changed.", pkg);
        try {
            JSONArray out = new JSONArray();
            JSONObject item = new JSONObject();
            item.put("className","MetaAiVisualSend"); item.put("enabled",true); item.put("clickable",true);
            item.put("left",hit.left); item.put("top",hit.top); item.put("right",hit.right); item.put("bottom",hit.bottom);
            out.put(item);
            return ActionResult.successWithElements("Verified Meta AI Send icon.",pkg,out);
        } catch (JSONException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED,"Send bounds unavailable.",pkg);
        }
    }

    public static void findMetaAiVisualImage(Context context, String expected, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performFindMetaAiVisualImage(expected,null));
    }

    static void findMetaAiVisualImageForVerifiedTurn(Context context,String expected,
            AutomationDriver.UiElementInfo collapsedAnchor,ActionCallback callback) {
        runWorkerTask(context,callback,service->service.performFindMetaAiVisualImage(expected,collapsedAnchor));
    }

    private AutomationDriver.UiElementInfo verifiedMetaAiVisualPrompt(List<AutomationDriver.UiElementInfo> nodes,
            String expected,AutomationDriver.UiElementInfo collapsedAnchor,boolean nativeApp) {
        if (!nativeApp) return MetaAiViewerControls.promptAnchor(nodes,expected);
        List<String> single=java.util.Collections.singletonList(expected);
        // An explicit verified collapsed anchor refers to that SAME turn, even
        // when a newer prompt is visible below it. Never substitute another bubble.
        if(collapsedAnchor!=null) {
            if(collapsedAnchor.metaAiMessageReadback==null)return null;
            AutomationDriver.UiElementInfo current=MetaAiViewerControls.collapsedCurrentCandidateNear(nodes,single,0,collapsedAnchor);
            return MetaAiViewerControls.sameCollapsedPrompt(collapsedAnchor,current)?current:null;
        }
        return MetaAiViewerControls.exactCurrentTurnAnchor(nodes,single,0);
    }

    private ActionResult performFindMetaAiVisualImage(String expected,AutomationDriver.UiElementInfo collapsedAnchor) {
        if (Build.VERSION.SDK_INT < 30) return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
            "Visual image recognition requires Android 11+.", "");
        String pkg = getVerifiedTargetPackage(getApplicationContext(), "meta_ai");
        if (isBlank(pkg)) return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE,"Meta AI not verified.","");
        boolean nativeApp="com.facebook.stella".equals(pkg);
        ActionResult before = performInspectVisibleElements(pkg,false,nativeApp);
        if (!before.ok) return before;
        List<AutomationDriver.UiElementInfo> nodes=AccessibilityAutomationDriver.toElementsList(before.elements);
        AutomationDriver.UiElementInfo prompt=verifiedMetaAiVisualPrompt(nodes,expected,collapsedAnchor,nativeApp);
        AutomationDriver.UiElementInfo composer=MetaAiViewerControls.chatComposer(nodes);
        if (prompt==null || !MetaAiViewerControls.hasBounds(composer)
            || MetaAiViewerControls.hasImageEditComposer(nodes) || MetaAiViewerControls.shareAnchor(nodes)!=null
            || UiCheckHelper.isGenerationStillInProgress(nodes) || UiCheckHelper.containsLoginOrCaptcha(nodes)
            || !UiCheckHelper.detectBlockingErrorText(nodes).isEmpty())
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,"Current Meta AI chat prompt not verified.",pkg);
        int responseBottom=nativeApp?MetaAiViewerControls.responseBottom(nodes,
            java.util.Collections.singletonList(expected),prompt):composer.top;
        if(responseBottom<=prompt.bottom)return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
            "Current response is not visible below the verified prompt.",pkg);
        Bitmap bitmap=captureEphemeralScreen();
        if(bitmap==null)return ActionResult.error(ResultCode.ACTION_FAILED,"Screenshot unavailable.",pkg);
        ChatGptSendIconDetector.Bounds hit;
        try {
            hit=MetaAiDownloadIconDetector.findInfographic(bitmap::getPixel,bitmap.getWidth(),bitmap.getHeight(),
                prompt.bottom,responseBottom);
        } finally { bitmap.recycle(); }
        if(hit==null || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,"No unique visible infographic.",pkg);
        ActionResult after=performInspectVisibleElements(pkg,false,nativeApp);
        if(!after.ok)return after;
        List<AutomationDriver.UiElementInfo> newNodes=AccessibilityAutomationDriver.toElementsList(after.elements);
        AutomationDriver.UiElementInfo p=verifiedMetaAiVisualPrompt(newNodes,expected,collapsedAnchor,nativeApp);
        AutomationDriver.UiElementInfo c=MetaAiViewerControls.chatComposer(newNodes);
        int afterBottom=nativeApp?MetaAiViewerControls.responseBottom(newNodes,
            java.util.Collections.singletonList(expected),p):c==null?-1:c.top;
        if(p==null || !MetaAiViewerControls.hasBounds(c) || Math.abs(p.bottom-prompt.bottom)>12
            || Math.abs(p.top-prompt.top)>12 || Math.abs(afterBottom-responseBottom)>12
            || hit.top<p.bottom || hit.bottom>afterBottom
            || Math.abs(c.top-composer.top)>12 || MetaAiViewerControls.hasImageEditComposer(newNodes)
            || MetaAiViewerControls.shareAnchor(newNodes)!=null || UiCheckHelper.isGenerationStillInProgress(newNodes)
            || UiCheckHelper.containsLoginOrCaptcha(newNodes) || !UiCheckHelper.detectBlockingErrorText(newNodes).isEmpty()
            || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ACTION_FAILED,"Meta AI chat changed.",pkg);
        try {
            JSONArray items=new JSONArray();JSONObject item=new JSONObject();
            item.put("className","MetaAiVisualImage");item.put("enabled",true);item.put("clickable",true);
            item.put("left",hit.left);item.put("top",hit.top);item.put("right",hit.right);item.put("bottom",hit.bottom);
            items.put(item);
            return ActionResult.successWithElements("Verified visible infographic.",pkg,items);
        }catch(JSONException e){return ActionResult.error(ResultCode.ACTION_FAILED,"Image bounds unavailable.",pkg);}
    }

    public static void findMetaAiVisualDownload(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performFindMetaAiVisualDownload());
    }

    private ActionResult performFindMetaAiVisualDownload() {
        if (Build.VERSION.SDK_INT < 30) return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
            "Visual download recognition requires Android 11+.", "");
        String pkg = getVerifiedTargetPackage(getApplicationContext(), "meta_ai");
        if (isBlank(pkg)) return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Meta AI package not verified.", "");
        ActionResult before = performInspectVisibleElements(pkg);
        if (!before.ok) return before;
        List<AutomationDriver.UiElementInfo> nodes = AccessibilityAutomationDriver.toElementsList(before.elements);
        AutomationDriver.UiElementInfo share = MetaAiViewerControls.shareAnchor(nodes);
        if (UiCheckHelper.containsLoginOrCaptcha(nodes) || !UiCheckHelper.detectBlockingErrorText(nodes).isEmpty()
            || UiCheckHelper.isGenerationStillInProgress(nodes))
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "Meta AI viewer not ready.", pkg);
        Bitmap bitmap = captureEphemeralScreen();
        if (bitmap == null) return ActionResult.error(ResultCode.ACTION_FAILED, "Screenshot unavailable.", pkg);
        ChatGptSendIconDetector.Bounds hit = null;
        boolean standalone = false;
        try {
            if (share != null && MetaAiViewerControls.isViewer(nodes))
                hit = MetaAiDownloadIconDetector.find(bitmap::getPixel, bitmap.getWidth(), bitmap.getHeight(),
                    share.left, share.top, share.right, share.bottom);
            if (hit == null) {
                hit = MetaAiDownloadIconDetector.findStandalone(bitmap::getPixel,bitmap.getWidth(),bitmap.getHeight());
                standalone = hit != null;
            }
        } finally { bitmap.recycle(); }
        if (hit == null || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No unique visible download icon.", pkg);
        ActionResult after = performInspectVisibleElements(pkg);
        if (!after.ok) return after;
        List<AutomationDriver.UiElementInfo> afterNodes = AccessibilityAutomationDriver.toElementsList(after.elements);
        AutomationDriver.UiElementInfo afterShare = MetaAiViewerControls.shareAnchor(afterNodes);
        if (UiCheckHelper.containsLoginOrCaptcha(afterNodes) || !UiCheckHelper.detectBlockingErrorText(afterNodes).isEmpty()
            || UiCheckHelper.isGenerationStillInProgress(afterNodes) || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ACTION_FAILED, "Meta AI viewer changed.", pkg);
        if (!standalone && (!MetaAiViewerControls.isViewer(afterNodes) || afterShare == null || share == null
            || Math.abs(share.left-afterShare.left)>12 || Math.abs(share.top-afterShare.top)>12))
            return ActionResult.error(ResultCode.ACTION_FAILED, "Meta AI viewer changed.", pkg);
        if (standalone) {
            // A second screenshot is required when there is no Share accessibility anchor.
            try { Thread.sleep(380L); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ActionResult.error(ResultCode.ACTION_FAILED, "Visual verification interrupted.",pkg);
            }
            Bitmap fresh = captureEphemeralScreen();
            if (fresh == null) return ActionResult.error(ResultCode.ACTION_FAILED,"Viewer confirmation unavailable.",pkg);
            ChatGptSendIconDetector.Bounds confirmed;
            try { confirmed=MetaAiDownloadIconDetector.findStandalone(fresh::getPixel,fresh.getWidth(),fresh.getHeight()); }
            finally { fresh.recycle(); }
            if (confirmed==null || Math.abs(confirmed.left+confirmed.right-hit.left-hit.right)>24
                || Math.abs(confirmed.top+confirmed.bottom-hit.top-hit.bottom)>24
                || isAutomationOperationCancelled())
                return ActionResult.error(ResultCode.ACTION_FAILED,"Download control changed.",pkg);
            ActionResult finalCheck = performInspectVisibleElements(pkg);
            if (!finalCheck.ok) return finalCheck;
            List<AutomationDriver.UiElementInfo> finalNodes=AccessibilityAutomationDriver.toElementsList(finalCheck.elements);
            if (UiCheckHelper.containsLoginOrCaptcha(finalNodes) || !UiCheckHelper.detectBlockingErrorText(finalNodes).isEmpty()
                || UiCheckHelper.isGenerationStillInProgress(finalNodes) || isAutomationOperationCancelled())
                return ActionResult.error(ResultCode.ACTION_FAILED,"Viewer no longer ready.",pkg);
            hit=confirmed;
        }
        try {
            JSONArray items = new JSONArray();
            JSONObject item = new JSONObject();
            item.put("className","MetaAiVisualDownload"); item.put("enabled",true); item.put("clickable",true);
            item.put("left",hit.left); item.put("top",hit.top); item.put("right",hit.right); item.put("bottom",hit.bottom);
            items.put(item);
            return ActionResult.successWithElements("Verified download icon.",pkg,items);
        } catch (JSONException ex) {
            return ActionResult.error(ResultCode.ACTION_FAILED,"Visual bounds unavailable.",pkg);
        }
    }

    private ActionResult performFindChatGptVisualBottom() {
        if (Build.VERSION.SDK_INT < 30) return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
            "Visual bottom recognition requires Android 11+.", PKG_CHATGPT);
        ActionResult inspect=performInspectVisibleElements("chatgpt");
        if (!inspect.ok) return inspect;
        List<AutomationDriver.UiElementInfo> nodes=AccessibilityAutomationDriver.toElementsList(inspect.elements);
        if (UiCheckHelper.containsLoginOrCaptcha(nodes) || !UiCheckHelper.detectBlockingErrorText(nodes).isEmpty())
            return ActionResult.error(ResultCode.ACTION_FAILED,"ChatGPT is blocked.",PKG_CHATGPT);
        AutomationDriver.UiElementInfo composer=UiCheckHelper.findPromptInputField(nodes);
        if (!ChatGptSendController.hasBounds(composer)) return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
            "Composer bounds unavailable.", PKG_CHATGPT);
        Bitmap bitmap=captureEphemeralScreen();
        if (bitmap==null) return ActionResult.error(ResultCode.ACTION_FAILED,"Screenshot unavailable.",PKG_CHATGPT);
        ChatGptSendIconDetector.Bounds hit;
        try {
            hit=ChatGptBottomIconDetector.find(bitmap::getPixel,bitmap.getWidth(),bitmap.getHeight(),composer.top);
        } finally { bitmap.recycle(); }
        if (hit==null || isAutomationOperationCancelled()) return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
            "No unique floating down arrow.",PKG_CHATGPT);
        ActionResult after=performInspectVisibleElements("chatgpt");
        if (!after.ok) return after;
        List<AutomationDriver.UiElementInfo> afterNodes=AccessibilityAutomationDriver.toElementsList(after.elements);
        AutomationDriver.UiElementInfo afterComposer=UiCheckHelper.findPromptInputField(afterNodes);
        if (!ChatGptSendController.hasBounds(afterComposer) || Math.abs(composer.top-afterComposer.top)>12
            || UiCheckHelper.containsLoginOrCaptcha(afterNodes) || !UiCheckHelper.detectBlockingErrorText(afterNodes).isEmpty()
            || isAutomationOperationCancelled()) return ActionResult.error(ResultCode.ACTION_FAILED,"Viewport changed.",PKG_CHATGPT);
        try {
            JSONArray items=new JSONArray();
            JSONObject item=new JSONObject();
            item.put("className","VisualBottomIcon");item.put("contentDesc","Verified visual jump to bottom");
            item.put("enabled",true);item.put("clickable",true);
            item.put("left",hit.left);item.put("top",hit.top);item.put("right",hit.right);item.put("bottom",hit.bottom);
            items.put(item);
            return ActionResult.successWithElements("Unique visible down arrow.",PKG_CHATGPT,items);
        } catch (JSONException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED,"Visual bounds unavailable.",PKG_CHATGPT);
        }
    }

    /** Return only match/empty/other; never expose editable content in inspection or logs. */
    // Check the actual current text, including when Compose misreports the hint flag.
    // Never treat a truncated preview, prefix, or suffix as a verified prompt.
    static String classifyChatGptDraft(String expected, CharSequence raw, boolean showingHint, CharSequence hint) {
        boolean actualHint = raw != null && hint != null && raw.toString().equals(hint.toString());
        if (expected != null && !expected.isEmpty() && !actualHint
            && (!showingHint || hint != null)
            && verifyEnteredText(expected, raw, false).verified) return "MATCH";
        if (raw == null || raw.length() == 0 || (showingHint && actualHint)
            || ((actualHint || (showingHint && hint == null)) && raw != null
                && ("Ask ChatGPT".contentEquals(raw) || "Message ChatGPT".contentEquals(raw)
                    || "Ask anything".contentEquals(raw)))) return "EMPTY";
        return "OTHER";
    }

    private boolean isChatGptDraftEditor(AccessibilityNodeInfo node, AccessibilityNodeInfo root) {
        if (node == null || !node.isVisibleToUser() || !node.isEnabled() || !node.isEditable()
            || isSensitiveNode(node) || node.getWindowId() != root.getWindowId()
            || !PKG_CHATGPT.equals(safeString(node.getPackageName()))) return false;
        // Search is a property of the field, not a word inside the user's draft.
        String identity = (safeString(node.getViewIdResourceName()) + " "
            + safeString(node.getContentDescription()) + " "
            + (Build.VERSION.SDK_INT >= 26 ? safeString(node.getHintText()) : "")).toLowerCase(Locale.ROOT);
        return !identity.contains("search");
    }

    private String readChatGptDraftEditor(AccessibilityNodeInfo node, AccessibilityNodeInfo root, String expected) {
        if (!isChatGptDraftEditor(node, root)) return "UNKNOWN";
        // The node has just been obtained from the current window. Some virtual
        // Compose nodes do not support refresh(); a full exact match from the
        // fresh tree is still valid. For a mismatch, try refreshing before giving up.
        String first = classifyChatGptDraft(expected, node.getText(),
            Build.VERSION.SDK_INT >= 26 && node.isShowingHintText(),
            Build.VERSION.SDK_INT >= 26 ? node.getHintText() : null);
        if ("MATCH".equals(first)) return first;
        try {
            if (node.refresh() && isChatGptDraftEditor(node, root))
                return classifyChatGptDraft(expected, node.getText(),
                    Build.VERSION.SDK_INT >= 26 && node.isShowingHintText(),
                    Build.VERSION.SDK_INT >= 26 ? node.getHintText() : null);
        } catch (RuntimeException ignored) { }
        return first;
    }

    private ActionResult performChatGptDraftState(String expected) {
        WindowValidation window = validateActiveTargetWindow("chatgpt");
        if (!window.ok) { safeRecycle(window.root); return window.errorResult; }
        AccessibilityNodeInfo root = window.root;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        int editors = 0, empty = 0, other = 0;
        // Compose may replace the editable semantics node on recomposition.
        // Check the focused editor and every live eligible editor in this app
        // instead of trusting the first generic "primary editable" selection.
        try {
            AccessibilityNodeInfo lastEditor=copyVerifiedChatGptEditor();
            try {
                if (lastEditor!=null && lastEditor.getWindowId()==root.getWindowId()
                    && lastEditor.refresh() && "MATCH".equals(readChatGptDraftEditor(lastEditor,root,expected)))
                    return ActionResult.success("MATCH",PKG_CHATGPT,"refreshed_typed_editor");
            } catch (RuntimeException ignored) { }
            finally { safeRecycle(lastEditor); }
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            try {
                if ("MATCH".equals(readChatGptDraftEditor(focused, root, expected)))
                    return ActionResult.success("MATCH", PKG_CHATGPT, "focused_draft");
            } finally { if (focused != root) safeRecycle(focused); }
            queue.add(root);
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.poll();
                try {
                    if (isSensitiveNode(node)) continue;
                    if (isChatGptDraftEditor(node, root)) {
                        String state = readChatGptDraftEditor(node, root, expected);
                        if ("MATCH".equals(state)) return ActionResult.success("MATCH", PKG_CHATGPT, "live_draft");
                        if ("EMPTY".equals(state)) { editors++; empty++; }
                        if ("OTHER".equals(state)) { editors++; other++; }
                    }
                    for (int i=0; i<node.getChildCount(); i++) {
                        AccessibilityNodeInfo child=node.getChild(i);
                        if (child!=null) queue.add(child);
                    }
                } finally { if (node!=root) safeRecycle(node); }
            }
            if (editors>0 && empty==editors) return ActionResult.success("EMPTY",PKG_CHATGPT,"live_draft");
            if (other>0) return ActionResult.success("OTHER",PKG_CHATGPT,"live_draft");
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,"No fresh editable ChatGPT draft found.",PKG_CHATGPT);
        } finally {
            while (!queue.isEmpty()) { AccessibilityNodeInfo node=queue.poll(); if(node!=root) safeRecycle(node); }
            safeRecycle(root);
        }
    }

    private ActionResult performDismissChatGptKeyboard(String expected) {
        ActionResult before = performChatGptDraftState(expected);
        if (!before.ok || !"MATCH".equals(before.detail))
            return ActionResult.error(ResultCode.ACTION_FAILED,"Draft no longer matches.",PKG_CHATGPT);
        boolean ime = false;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) for (AccessibilityWindowInfo w : windows) {
            if (w == null) continue;
            try {
                Rect bounds = new Rect();
                w.getBoundsInScreen(bounds);
                if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD && !bounds.isEmpty()) ime = true;
            } finally { w.recycle(); }
        }
        if (!ime || isAutomationOperationCancelled()) return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
            "No visible Android keyboard; Back not performed.",PKG_CHATGPT);
        ActionResult check=performChatGptDraftState(expected);
        if (!check.ok || !"MATCH".equals(check.detail) || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ACTION_FAILED,"Draft changed before hiding keyboard.",PKG_CHATGPT);
        return performGlobalAction(GLOBAL_ACTION_BACK)
            ? ActionResult.success("Visible keyboard dismissed.",PKG_CHATGPT,"ime_back")
            : ActionResult.error(ResultCode.ACTION_FAILED,"Keyboard was not dismissed.",PKG_CHATGPT);
    }

    private ActionResult performFindChatGptVisualSend(String expected) {
        if (Build.VERSION.SDK_INT < 30) return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
            "Visual Send recognition requires Android 11+.",PKG_CHATGPT);
        ActionResult before=performChatGptDraftState(expected);
        if (!before.ok || !"MATCH".equals(before.detail)) return ActionResult.error(ResultCode.ACTION_FAILED,
            "Cannot visually search without a matching draft.",PKG_CHATGPT);
        ActionResult inspection=performInspectVisibleElements("chatgpt");
        if (!inspection.ok) return inspection;
        List<AutomationDriver.UiElementInfo> elements=AccessibilityAutomationDriver.toElementsList(inspection.elements);
        if (UiCheckHelper.isGenerationStillInProgress(elements) || UiCheckHelper.containsLoginOrCaptcha(elements)
            || !UiCheckHelper.detectBlockingErrorText(elements).isEmpty())
            return ActionResult.error(ResultCode.ACTION_FAILED,"ChatGPT is busy or blocked.",PKG_CHATGPT);
        AutomationDriver.UiElementInfo composer=UiCheckHelper.findPromptInputField(elements);
        if (!ChatGptSendController.hasBounds(composer)) return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
            "Current composer bounds unavailable.",PKG_CHATGPT);
        AutomationDriver.UiElementInfo mic=null;
        for (AutomationDriver.UiElementInfo node:elements) {
            if (!ChatGptSendController.hasBounds(node) || !node.enabled || node.editable
                || node.bottom<composer.top) continue;
            String label=node.contentDesc.trim().toLowerCase(Locale.ROOT);
            if (label.isEmpty()) label=node.text.trim().toLowerCase(Locale.ROOT);
            if (label.equals("dictation") || label.equals("microphone") || label.equals("voice input")) {
                if (mic==null || node.top>mic.top) mic=node;
            }
        }
        Bitmap bitmap=captureEphemeralScreen();
        if (bitmap==null) return ActionResult.error(ResultCode.ACTION_FAILED,
            "Android screenshot unavailable; no visual tap attempted.",PKG_CHATGPT);
        ChatGptSendIconDetector.Bounds hit;
        try {
            int width=bitmap.getWidth(),height=bitmap.getHeight();
            int left,top,right=width,bottom;
            if (mic!=null) {
                int cy=(mic.top+mic.bottom)/2;
                int radius=Math.max(width/10,mic.bottom-mic.top);
                left=Math.max(width*3/5,(mic.left+mic.right)/2);
                top=cy-radius; bottom=cy+radius;
            } else {
                // No microphone label: search a tightly bounded zone around the
                // lower right of the verified editor, not the entire screen.
                left=width*3/4; top=composer.bottom-width/5; bottom=composer.bottom+width/4;
            }
            hit=ChatGptSendIconDetector.find(bitmap::getPixel,width,height,left,top,right,bottom);
        } finally { bitmap.recycle(); }
        ActionResult after=performChatGptDraftState(expected);
        if (hit==null || !after.ok || !"MATCH".equals(after.detail) || isAutomationOperationCancelled())
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                "No unique cyan upward Send icon in the current composer toolbar.",PKG_CHATGPT);
        try {
            JSONArray out=new JSONArray();
            JSONObject item=new JSONObject();
            item.put("className","VisualSendIcon");
            item.put("contentDesc","Verified visual Send");
            item.put("enabled",true);
            item.put("clickable",true);
            item.put("left",hit.left); item.put("top",hit.top);
            item.put("right",hit.right); item.put("bottom",hit.bottom);
            out.put(item);
            return ActionResult.successWithElements("Unique visual Send icon.",PKG_CHATGPT,out);
        } catch (JSONException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED,"Visual bounds unavailable.",PKG_CHATGPT);
        }
    }

    @TargetApi(30)
    private Bitmap captureEphemeralScreen() {
        return captureEphemeralScreenWithStatus().bitmap;
    }

    @TargetApi(30)
    private ScreenshotCaptureResult captureEphemeralScreenWithStatus() {
        if (Build.VERSION.SDK_INT < 30) {
            return new ScreenshotCaptureResult(null, "UNSUPPORTED_API_" + Build.VERSION.SDK_INT, -10, 0L);
        }
        long startMs = android.os.SystemClock.elapsedRealtime();
        // Never save/transmit screenshots: process in memory, release the hardware buffer.
        CountDownLatch latch=new CountDownLatch(1);
        AtomicReference<Bitmap> bitmap=new AtomicReference<>();
        AtomicReference<String> status=new AtomicReference<>("TIMEOUT");
        java.util.concurrent.atomic.AtomicInteger errCode=new java.util.concurrent.atomic.AtomicInteger(-11);
        AtomicBoolean expired=new AtomicBoolean(false);
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    HardwareBuffer buffer=result.getHardwareBuffer();
                    Bitmap hardware=null;
                    try {
                        hardware=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                        Bitmap copy=hardware==null?null:hardware.copy(Bitmap.Config.ARGB_8888,false);
                        if (copy!=null) {
                            bitmap.set(copy);
                            status.set("OK");
                            errCode.set(0);
                            if (expired.get()) {
                                Bitmap stale=bitmap.getAndSet(null);
                                if(stale!=null) stale.recycle();
                            }
                        } else {
                            status.set("HW_BUFFER_COPY_NULL");
                            errCode.set(-12);
                        }
                    } catch(RuntimeException e) {
                        status.set("BUFFER_COPY_EXCEPTION_" + e.getClass().getSimpleName());
                        errCode.set(-13);
                    } finally {
                        if(hardware!=null) hardware.recycle();
                        buffer.close(); latch.countDown();
                    }
                }
                @Override public void onFailure(int errorCode) {
                    errCode.set(errorCode);
                    status.set(screenshotErrorName(errorCode));
                    latch.countDown();
                }
            });
            if(latch.await(1800,TimeUnit.MILLISECONDS)) {
                return new ScreenshotCaptureResult(bitmap.getAndSet(null), status.get(), errCode.get(),
                    android.os.SystemClock.elapsedRealtime()-startMs);
            }
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            status.set("INTERRUPTED");
        } catch(RuntimeException e) {
            status.set("TAKE_SCREENSHOT_EX_" + e.getClass().getSimpleName());
            errCode.set(-14);
        }
        expired.set(true);
        Bitmap stale=bitmap.getAndSet(null);
        if(stale!=null) stale.recycle();
        return new ScreenshotCaptureResult(null, status.get(), errCode.get(),
            android.os.SystemClock.elapsedRealtime()-startMs);
    }

    private static String screenshotErrorName(int errorCode) {
        switch (errorCode) {
            case 1: return "ERROR_INTERNAL";
            case 2: return "ERROR_NO_ACCESS";
            case 3: return "ERROR_INTERVAL_TIME_SHORT";
            case 4: return "ERROR_INVALID_DISPLAY";
            case 5: return "ERROR_INVALID_WINDOW";
            case 6: return "ERROR_SECURE_WINDOW";
            default: return "ERROR_CODE_" + errorCode;
        }
    }

    /** Screen-local Latin OCR for Flow recovery. The screenshot never leaves this process. */
    static void inspectFlowNavigationVisual(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, JarvisAccessibilityService::performInspectFlowNavigationVisual);
    }

    private ActionResult performInspectFlowNavigationVisual() {
        if (Build.VERSION.SDK_INT < 30) {
            return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL, "Visual Flow navigation requires Android 11+.", "");
        }
        WindowValidation window = validateActiveTargetWindow("google_flow");
        safeRecycle(window.root);
        if (!window.ok) return window.errorResult;
        if (!PKG_GOOGLE_FLOW.equals(window.packageName) || isAutomationOperationCancelled()) {
            return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Native Flow not verified.", window.packageName);
        }
        Bitmap captured = captureEphemeralScreen();
        if (captured == null && !Thread.currentThread().isInterrupted() && !isAutomationOperationCancelled()) {
            // Android can reject back-to-back visual calls while the detail/player is loading.
            try { Thread.sleep(700L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            WindowValidation retry = validateActiveTargetWindow("google_flow");
            safeRecycle(retry.root);
            if (retry.ok && PKG_GOOGLE_FLOW.equals(retry.packageName)
                && !Thread.currentThread().isInterrupted() && !isAutomationOperationCancelled()) {
                captured = captureEphemeralScreen();
            }
        }
        final Bitmap shot = captured;
        if (shot == null) return ActionResult.error(ResultCode.ACTION_FAILED, "Flow screenshot unavailable.", PKG_GOOGLE_FLOW);
        com.google.mlkit.vision.text.TextRecognizer recognizer = null;
        com.google.android.gms.tasks.Task<com.google.mlkit.vision.text.Text> task = null;
        try {
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            WindowManager manager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (manager == null) return ActionResult.error(ResultCode.ACTION_FAILED, "Display bounds unavailable.", PKG_GOOGLE_FLOW);
            manager.getDefaultDisplay().getRealMetrics(metrics);
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0
                || Math.abs((double) metrics.widthPixels / metrics.heightPixels - (double) shot.getWidth() / shot.getHeight()) > 0.03) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "Screenshot/display geometry differs.", PKG_GOOGLE_FLOW);
            }
            float sx = (float) metrics.widthPixels / shot.getWidth(), sy = (float) metrics.heightPixels / shot.getHeight();
            // Fast, OCR-independent path for the verified native landscape video detail.
            // The exact toolbar, player margins, and edit bar are checked before exposing a target.
            int[] visibleOverflow=FlowDownloadVisualControls.landscapeDetailOverflow(shot::getPixel,shot.getWidth(),shot.getHeight());
            if (visibleOverflow!=null) {
                WindowValidation live=validateActiveTargetWindow("google_flow");
                safeRecycle(live.root);
                if (!live.ok || !PKG_GOOGLE_FLOW.equals(live.packageName) || isAutomationOperationCancelled())
                    return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE,"Flow changed during pixel inspection.",live.packageName);
                JSONArray verified=new JSONArray();
                Rect target=new Rect(visibleOverflow[0]-visibleOverflow[2],visibleOverflow[1]-visibleOverflow[2],
                    visibleOverflow[0]+visibleOverflow[2],visibleOverflow[1]+visibleOverflow[2]);
                appendFlowVisualLabel(verified,FlowDownloadRecovery.VERIFIED_DETAIL_TOOLBAR,target,sx,sy,false);
                appendFlowVisualLabel(verified,"More options",target,sx,sy,false);
                return ActionResult.successWithElements("Verified native landscape detail toolbar",PKG_GOOGLE_FLOW,verified);
            }
            recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
                com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
            task = recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(shot, 0));
            com.google.mlkit.vision.text.Text result = com.google.android.gms.tasks.Tasks.await(task, 5500L, TimeUnit.MILLISECONDS);
            WindowValidation current = validateActiveTargetWindow("google_flow");
            safeRecycle(current.root);
            if (!current.ok || !PKG_GOOGLE_FLOW.equals(current.packageName) || isAutomationOperationCancelled()) {
                return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Flow changed during OCR.", PKG_GOOGLE_FLOW);
            }
            JSONArray labels = new JSONArray();
            Rect model = null, videos = null, all = null, images = null;
            Rect composerModel = null;
            int composerModels = 0;
            Rect landscapeRatio = null, portraitRatio = null;
            int landscapeLabels = 0, portraitLabels = 0;
            boolean failedGeneration = false;
            Rect highDemandMessage = null;
            boolean menuOrDialog = false;
            FlowDownloadVisualControls.Pixels pixels = shot::getPixel;
            for (com.google.mlkit.vision.text.Text.TextBlock block : result.getTextBlocks()) {
                for (com.google.mlkit.vision.text.Text.Line line : block.getLines()) {
                    String label = FlowDownloadRecovery.navigationLabel(line.getText());
                    Rect b = line.getBoundingBox();
                    if (b == null || b.width() <= 0 || b.height() <= 0
                        || b.top < shot.getHeight() * .035 || b.bottom > shot.getHeight() * .97) continue;
                    String raw = line.getText().trim();
                    if (FlowGenerationFailure.FAILED.equals(label)) failedGeneration = true;
                    if (FlowGenerationFailure.BUSY.equals(label)) highDemandMessage = b;
                    // The native composer has a compact Veo chip at its lower right.
                    // The caller still requires a live composer prompt anchor before clicking.
                    if ("FLOW_VIDEO_MODEL".equals(label) && b.top > shot.getHeight() * .30
                        && b.left > shot.getWidth() * .35) {
                        composerModel = b;
                        composerModels++;
                    }
                    String orientation = FlowOutputQualityPolicy.visualOrientationLabel(raw);
                    if ("Landscape".equals(orientation)) {
                        landscapeRatio = b;
                        landscapeLabels++;
                    } else if ("Portrait".equals(orientation)) {
                        portraitRatio = b;
                        portraitLabels++;
                    } else {
                        // OCR can combine both adjacent labels into one line on this native sheet.
                        for (com.google.mlkit.vision.text.Text.Element word : line.getElements()) {
                            Rect wb = word.getBoundingBox();
                            if (wb == null || wb.width() <= 0 || wb.height() <= 0) continue;
                            String ratioWord = FlowOutputQualityPolicy.visualOrientationLabel(word.getText());
                            if ("Landscape".equals(ratioWord)) { landscapeRatio = wb; landscapeLabels++; }
                            if ("Portrait".equals(ratioWord)) { portraitRatio = wb; portraitLabels++; }
                        }
                    }
                    if (!label.isEmpty()) {
                        appendFlowVisualLabel(labels, label, b, sx, sy,
                            "Videos".equals(label) && FlowDownloadVisualControls.selectedChip(pixels, shot.getWidth(), shot.getHeight(), b.left,b.top,b.right,b.bottom));
                        if ("FLOW_VIDEO_MODEL".equals(label) && b.top < shot.getHeight()*.15) model = b;
                        if ("Videos".equals(label)) videos = b;
                        if ("All".equals(label)) all = b;
                        if ("Images".equals(label)) images = b;
                        if ("Rename".equals(label) || "Reuse prompt".equals(label) || "Download video".equals(label)) menuOrDialog = true;
                    } else {
                        // Adjacent chips or menu words can be returned as one OCR line.
                        for (com.google.mlkit.vision.text.Text.Element word : line.getElements()) {
                            String wordLabel = FlowDownloadRecovery.navigationLabel(word.getText());
                            Rect wb = word.getBoundingBox();
                            if (wb == null || wb.width() <= 0 || wb.height() <= 0) continue;
                            if ("Videos".equals(wordLabel) || "All".equals(wordLabel) || "Images".equals(wordLabel)) {
                                if ("Videos".equals(wordLabel)) videos = wb;
                                if ("All".equals(wordLabel)) all = wb;
                                if ("Images".equals(wordLabel)) images = wb;
                                appendFlowVisualLabel(labels, wordLabel, wb, sx, sy,
                                    "Videos".equals(wordLabel) && FlowDownloadVisualControls.selectedChip(pixels, shot.getWidth(),shot.getHeight(),wb.left,wb.top,wb.right,wb.bottom));
                            }
                        }
                    }
                }
            }
            int w = shot.getWidth(), h = shot.getHeight();
            if (failedGeneration && highDemandMessage != null) {
                int[] retry = FlowGenerationFailure.retryGlyph(pixels,w,h,highDemandMessage.bottom);
                if (retry != null) appendFlowVisualLabel(labels,FlowGenerationFailure.RETRY_ICON,
                    new Rect(retry[0],retry[1],retry[2],retry[3]),sx,sy,false);
            }
            if (landscapeLabels == 1 && portraitLabels == 1 && landscapeRatio != null && portraitRatio != null) {
                int[] lr = {landscapeRatio.left,landscapeRatio.top,landscapeRatio.right,landscapeRatio.bottom};
                int[] pr = {portraitRatio.left,portraitRatio.top,portraitRatio.right,portraitRatio.bottom};
                if (FlowDownloadVisualControls.orientationPairGeometry(w,h,lr,pr)) {
                    int selected = FlowDownloadVisualControls.orientationPairSelection(pixels,w,h,lr,pr);
                    appendFlowVisualLabel(labels,"Landscape",landscapeRatio,sx,sy,selected==1);
                    appendFlowVisualLabel(labels,"Portrait",portraitRatio,sx,sy,selected==2);
                }
            }
            if (composerModels == 1 && composerModel != null && model == null && !menuOrDialog) {
                appendFlowVisualLabel(labels, "Veo settings", composerModel, sx, sy, false);
            }
            // Real library: All / Images / Videos chips aligned in the upper toolbar.
            if (!menuOrDialog && model == null && videos != null && (all != null || images != null)
                && videos.top < h*.22 && ((all != null && Math.abs(all.centerY()-videos.centerY()) < h*.025)
                    || (images != null && Math.abs(images.centerY()-videos.centerY()) < h*.025))) {
                int bottom = videos.bottom;
                if (all != null) bottom = Math.max(bottom, all.bottom);
                if (images != null) bottom = Math.max(bottom, images.bottom);
                java.util.List<int[]> badges = FlowDownloadVisualControls.playBadges(pixels, w, h, bottom);
                if (badges.size() == 1) {
                    int[] hit = badges.get(0);
                    appendFlowVisualLabel(labels, "Verified video play badge",
                        new Rect(hit[0]-hit[2],hit[1]-hit[2],hit[0]+hit[2],hit[1]+hit[2]),sx,sy,false);
                } else if (badges.size() > 1) {
                    appendFlowVisualLabel(labels, "Ambiguous video play badges", videos, sx, sy, false);
                }
            }
            // Only a top video model header (not a project title) authorizes visual overflow discovery.
            if (!menuOrDialog && model != null && videos == null) {
                int[] hit = FlowDownloadVisualControls.detailOverflow(pixels,w,h,model.top,model.bottom);
                if (hit != null) appendFlowVisualLabel(labels,"More options",
                    new Rect(hit[0]-hit[2],hit[1]-hit[2],hit[0]+hit[2],hit[1]+hit[2]),sx,sy,false);
            }
            return ActionResult.successWithElements("Local Flow navigation OCR, labels=" + labels.length(), PKG_GOOGLE_FLOW, labels);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ActionResult.error(ResultCode.ACTION_FAILED, "Flow OCR interrupted.", PKG_GOOGLE_FLOW);
        } catch (Exception e) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Flow OCR unavailable: " + e.getClass().getSimpleName(), PKG_GOOGLE_FLOW);
        } finally {
            final com.google.mlkit.vision.text.TextRecognizer client = recognizer;
            if (task != null && !task.isComplete()) {
                task.addOnCompleteListener(Runnable::run, done -> {
                    if (client != null) client.close();
                    shot.recycle();
                });
            } else {
                if (client != null) client.close();
                shot.recycle();
            }
        }
    }

    private static void appendFlowVisualLabel(JSONArray labels, String label, Rect b, float sx, float sy, boolean selected)
        throws org.json.JSONException {
        JSONObject item = new JSONObject();
        item.put("className", FlowDownloadRecovery.VISUAL_NODE);
        item.put("text", label);
        item.put("enabled", true);
        item.put("clickable", true);
        item.put("flowSelected", selected);
        item.put("left", Math.round(b.left * sx));
        item.put("top", Math.round(b.top * sy));
        item.put("right", Math.round(b.right * sx));
        item.put("bottom", Math.round(b.bottom * sy));
        labels.put(item);
    }

    /** Compares visible Photo Picker thumbnails against the verified source image using ephemeral screen capture. */
    public static void findFlowPickerVisualThumbnail(
        Context context,
        String expectedImagePath,
        String expectedImageSha256,
        int sceneNumber,
        String expectedDisplayName,
        ActionCallback callback
    ) {
        findFlowPickerVisualThumbnail(
            context, expectedImagePath, expectedImageSha256, "", sceneNumber, expectedDisplayName, callback
        );
    }

    /** Compares visible Photo Picker thumbnails against the verified source image and optional published JPEG fallback. */
    public static void findFlowPickerVisualThumbnail(
        Context context,
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        int sceneNumber,
        String expectedDisplayName,
        ActionCallback callback
    ) {
        runWorkerTask(context, callback, service ->
            service.performFindFlowPickerVisualThumbnail(
                expectedImagePath, expectedImageSha256, fallbackJpegRef, sceneNumber, expectedDisplayName
            )
        );
    }

    /** Visually verifies whether the attached media preview inside Google Flow composer matches the expected scene image. */
    public static void verifyFlowAttachmentVisualMatch(
        Context context,
        String expectedImagePath,
        String expectedImageSha256,
        ActionCallback callback
    ) {
        verifyFlowAttachmentVisualMatch(context, expectedImagePath, expectedImageSha256, "", callback);
    }

    /** Visually verifies the composer thumbnail against both verified source and optional published JPEG fallback. */
    public static void verifyFlowAttachmentVisualMatch(
        Context context,
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegPath,
        ActionCallback callback
    ) {
        verifyFlowAttachmentVisualMatch(
            context, expectedImagePath, expectedImageSha256, fallbackJpegPath, null, callback
        );
    }

    /** Full visual verification comparing against source, local/content:// JPEG fallback, and optional other scene images. */
    public static void verifyFlowAttachmentVisualMatch(
        Context context,
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        List<String> otherSceneImagePaths,
        ActionCallback callback
    ) {
        runWorkerTask(context, callback, service ->
            service.performVerifyFlowAttachmentVisualMatch(
                expectedImagePath, expectedImageSha256, fallbackJpegRef, otherSceneImagePaths
            )
        );
    }

    /**
     * When Collections root exposes unlabeled category cards, takes an ephemeral in-memory screenshot
     * and returns candidate clickable card bounds ranked by visual content/label-strip contrast.
     * Never saves or transmits screenshots. Callers MUST verify the screen after every tap.
     */
    public static void findFlowPickerFromThisDeviceVisual(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, JarvisAccessibilityService::performFindFlowPickerFromThisDeviceVisual);
    }

    private ActionResult performFindFlowPickerFromThisDeviceVisual() {
        if (Build.VERSION.SDK_INT < 30) {
            return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
                "Visual Collections card detection requires Android 11+ (API 30).", "");
        }
        WindowValidation window = validateActiveTargetWindow("file_picker");
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }
        String pkg = window.packageName;
        List<AutomationDriver.UiElementInfo> nodes;
        try {
            if (window.root == null) {
                return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Picker root unavailable.", pkg);
            }
            nodes = collectUiElementsSnapshot(window.root);
        } finally {
            safeRecycle(window.root);
        }
        List<AutomationDriver.UiElementInfo> cards = UiCheckHelper.extractUnlabeledCollectionCards(nodes);
        if (cards.isEmpty()) {
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No unlabeled collection cards found.", pkg);
        }
        Bitmap screenBmp = captureEphemeralScreen();
        if (screenBmp == null || isAutomationOperationCancelled()) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Ephemeral screenshot unavailable.", pkg);
        }
        try {
            int sw = screenBmp.getWidth();
            int sh = screenBmp.getHeight();
            List<AutomationDriver.UiElementInfo> scored = new ArrayList<>();
            List<Double> scores = new ArrayList<>();
            for (AutomationDriver.UiElementInfo card : cards) {
                int l = Math.max(0, Math.min(card.left, sw - 1));
                int t = Math.max(0, Math.min(card.top, sh - 1));
                int r = Math.max(l + 1, Math.min(card.right, sw));
                int b = Math.max(t + 1, Math.min(card.bottom, sh));
                int cw = r - l;
                int ch = b - t;
                if (cw < 40 || ch < 40) continue;
                int stepX = Math.max(1, cw / 24);
                int stepY = Math.max(1, ch / 12);
                double sum = 0.0;
                double sumSq = 0.0;
                int count = 0;
                for (int y = t; y < b; y += stepY) {
                    for (int x = l; x < r; x += stepX) {
                        int px = screenBmp.getPixel(x, y);
                        double lum = 0.299 * ((px >>> 16) & 0xFF)
                            + 0.587 * ((px >>> 8) & 0xFF)
                            + 0.114 * (px & 0xFF);
                        sum += lum;
                        sumSq += lum * lum;
                        count++;
                    }
                }
                if (count < 8) continue;
                double mean = sum / count;
                double std = Math.sqrt(Math.max(0.0, (sumSq / count) - (mean * mean)));
                // Require visible card content/text contrast (skip blank background containers).
                if (std >= 8.0) {
                    scored.add(card);
                    scores.add(std);
                }
            }
            if (scored.isEmpty()) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No high-contrast collection cards detected.", pkg);
            }
            // Sort by card visual contrast descending and return up to 3 safe probe candidates.
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < scored.size(); i++) order.add(i);
            order.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
            JSONArray out = new JSONArray();
            int limit = Math.min(3, order.size());
            for (int i = 0; i < limit; i++) {
                AutomationDriver.UiElementInfo hit = scored.get(order.get(i));
                JSONObject item = new JSONObject();
                item.put("viewId", hit.viewId);
                item.put("className", hit.className);
                item.put("contentDesc", hit.contentDesc);
                item.put("text", hit.text);
                item.put("clickable", true);
                item.put("enabled", true);
                item.put("left", hit.left);
                item.put("top", hit.top);
                item.put("right", hit.right);
                item.put("bottom", hit.bottom);
                out.put(item);
            }
            return ActionResult.successWithElements("Ranked " + limit + " unlabeled collection card candidate(s).", pkg, out);
        } catch (JSONException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Visual card bounds unavailable.", pkg);
        } finally {
            screenBmp.recycle();
        }
    }

    /** Returns true when a real Android soft-keyboard (TYPE_INPUT_METHOD) window is currently visible. */
    public static boolean isInputMethodWindowVisible(Context context) {
        JarvisAccessibilityService service = instance;
        if (service == null) {
            return false;
        }
        try {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows == null) return false;
            boolean visible = false;
            for (AccessibilityWindowInfo w : windows) {
                if (w == null) continue;
                try {
                    Rect bounds = new Rect();
                    w.getBoundsInScreen(bounds);
                    if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD && !bounds.isEmpty()) {
                        visible = true;
                    }
                } finally {
                    w.recycle();
                }
            }
            return visible;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Top edge of the actual keyboard, or MAX_VALUE when absent.
     * Used only to exclude keyboard pixels/gestures from verified native Meta AI actions. */
    private int inputMethodTopOnScreen() {
        for (int attempt = 0; attempt < 2; attempt++) {
            int top = Integer.MAX_VALUE;
            try {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) for (AccessibilityWindowInfo w : windows) {
                    if (w == null) continue;
                    try {
                        if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                            Rect b = new Rect();
                            w.getBoundsInScreen(b);
                            if (!b.isEmpty() && b.top > 0) top = Math.min(top, b.top);
                        }
                    } finally { w.recycle(); }
                }
                return top;
            } catch (RuntimeException ignored) {
                if (attempt == 0) continue;
            }
        }
        return 0; // Fail closed only after retry fails on Android window geometry.
    }

    /** Dismisses an open soft keyboard while inside Photo Picker without exiting the picker itself. */
    public static void dismissPickerKeyboard(Context context, ActionCallback callback) {
        runWorkerTask(context, callback, JarvisAccessibilityService::performDismissPickerKeyboard);
    }

    /** Dispatches IME Search/Enter action on the focused editable field inside the target window. */
    public static void submitSearchAction(Context context, String targetApp, ActionCallback callback) {
        runWorkerTask(context, callback, service -> service.performSubmitSearchAction(targetApp));
    }

    private ActionResult performDismissPickerKeyboard() {
        WindowValidation window = validateActiveTargetWindow("file_picker");
        String pkg = window.ok ? window.packageName : PKG_GOOGLE_PHOTOPICKER;
        safeRecycle(window.root);
        if (!window.ok) {
            return window.errorResult;
        }
        if (!isInputMethodWindowVisible(this)) {
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                "No visible Android keyboard inside picker; Back not pressed.", pkg);
        }
        if (isAutomationOperationCancelled()) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Cancelled before hiding keyboard.", pkg);
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
            ? ActionResult.success("Visible picker keyboard dismissed.", pkg, "ime_back")
            : ActionResult.error(ResultCode.ACTION_FAILED, "Picker keyboard was not dismissed.", pkg);
    }

    private ActionResult performDismissTargetKeyboard(String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        String pkg = window.ok ? window.packageName : "";
        safeRecycle(window.root);
        if (!window.ok) {
            return window.errorResult;
        }
        if (!isInputMethodWindowVisible(this)) {
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                "No visible Android keyboard; Back not pressed.", pkg);
        }
        if (isAutomationOperationCancelled()) {
            return automationCancelledResult(pkg);
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
            ? ActionResult.success("Visible keyboard dismissed.", pkg, "ime_back")
            : ActionResult.error(ResultCode.ACTION_FAILED, "Keyboard was not dismissed.", pkg);
    }

    private ActionResult performSubmitSearchAction(String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }
        String pkg = window.packageName;
        AccessibilityNodeInfo root = window.root;
        try {
            if (root == null) {
                return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Target root unavailable.", pkg);
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
                    "ACTION_IME_ENTER requires Android 11+ (API 30).", pkg);
            }
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) {
                focused = findFirstEditableNode(root);
            }
            if (focused == null) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No editable search input found.", pkg);
            }
            try {
                boolean ok = focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                return ok
                    ? ActionResult.success("IME search submitted.", pkg, "ime_enter")
                    : ActionResult.error(ResultCode.ACTION_FAILED, "IME search action rejected by view.", pkg);
            } finally {
                safeRecycle(focused);
            }
        } finally {
            safeRecycle(root);
        }
    }

    private static AccessibilityNodeInfo findFirstEditableNode(AccessibilityNodeInfo root) {
        if (root == null) return null;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int seen = 0;
        while (!q.isEmpty() && seen < MAX_INSPECTED_NODES) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            seen++;
            if (n.isVisibleToUser() && n.isEditable() && !n.isPassword()) {
                return AccessibilityNodeInfo.obtain(n);
            }
            int cc = n.getChildCount();
            for (int i = 0; i < cc; i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) q.add(c);
            }
        }
        return null;
    }

    private ActionResult performFindFlowPickerVisualThumbnail(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        int sceneNumber,
        String expectedDisplayName
    ) {
        if (Build.VERSION.SDK_INT < 30) {
            return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
                "Visual Photo Picker matching requires Android 11+ (API 30).", "");
        }
        WindowValidation window = validateActiveTargetWindow("file_picker");
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }
        String pkg = window.packageName;
        if (isBlank(expectedImagePath)) {
            safeRecycle(window.root);
            return ActionResult.error(ResultCode.INVALID_ARGUMENT, "Source image path missing.", pkg);
        }
        File sourceFile = new File(expectedImagePath);
        if (!sourceFile.isFile() || !sourceFile.canRead()) {
            safeRecycle(window.root);
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "Source scene image unreadable.", pkg);
        }
        if (!isBlank(expectedImageSha256)) {
            try {
                String actualSha = ProjectRepository.computeSha256Hex(sourceFile);
                if (!expectedImageSha256.equalsIgnoreCase(actualSha)) {
                    safeRecycle(window.root);
                    return ActionResult.error(ResultCode.SECURITY_REJECTED, "Source image SHA-256 mismatch.", pkg);
                }
            } catch (java.io.IOException e) {
                safeRecycle(window.root);
                return ActionResult.error(ResultCode.ACTION_FAILED, "Unable to hash source image.", pkg);
            }
        }

        // Collect live picker thumbnail bounds from validated active window before taking ephemeral screenshot
        List<AutomationDriver.UiElementInfo> nodes;
        try {
            if (window.root == null) {
                return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE, "Picker root unavailable.", pkg);
            }
            nodes = collectUiElementsSnapshot(window.root);
        } finally {
            safeRecycle(window.root);
        }
        List<AutomationDriver.UiElementInfo> tiles = UiCheckHelper.extractPickerThumbnailCandidates(nodes);

        Bitmap sourceBmp = decodeDownsampledBitmap(sourceFile, 256);
        Bitmap fallbackBmp = decodeBitmapFromRef(fallbackJpegRef, sourceFile.getAbsolutePath(), 256);
        if (sourceBmp == null && fallbackBmp == null) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Cannot decode source scene image.", pkg);
        }
        Bitmap screenBmp = null;
        try {
            List<FlowPickerVisualMatcher.ImageSignature> references = new ArrayList<>();
            if (sourceBmp != null) addComposerRefsFromBitmap(references, sourceBmp);
            if (fallbackBmp != null) addComposerRefsFromBitmap(references, fallbackBmp);

            screenBmp = captureEphemeralScreen();
            if (screenBmp == null || isAutomationOperationCancelled()) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "Ephemeral screenshot unavailable.", pkg);
            }
            int sw = screenBmp.getWidth();
            int sh = screenBmp.getHeight();

            int displayW = sw, displayH = sh;
            try {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm != null) {
                    Rect bounds = wm.getCurrentWindowMetrics().getBounds();
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        displayW = bounds.width();
                        displayH = bounds.height();
                    }
                }
            } catch (RuntimeException ignored) {}
            FlowPickerVisualMatcher.CoordTransform transform =
                new FlowPickerVisualMatcher.CoordTransform(displayW, displayH, sw, sh, 0, 0);

            if (tiles.isEmpty()) {
                // Screenshot-based fallback for Android 16 Photo Picker grids that hide thumbnail nodes.
                int[] fullPixels = new int[sw * sh];
                screenBmp.getPixels(fullPixels, 0, sw, 0, 0, sw, sh);
                int[] box = FlowPickerVisualMatcher.detectSingleThumbnailGridBounds(fullPixels, sw, sh);
                if (box != null) {
                    int dl = (int) Math.round(box[0] / transform.scaleX);
                    int dt = (int) Math.round(box[1] / transform.scaleY);
                    int dr = (int) Math.round(box[2] / transform.scaleX);
                    int db = (int) Math.round(box[3] / transform.scaleY);
                    tiles = new ArrayList<>();
                    tiles.add(new AutomationDriver.UiElementInfo(
                        "", "android.widget.ImageView", "", "", "", true, false, false, true, dl, dt, dr, db
                    ));
                }
            }
            if (tiles.isEmpty()) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "No Photo Picker thumbnail tiles found.", pkg);
            }

            List<FlowPickerVisualMatcher.CandidateThumbnail> candidates = new ArrayList<>();
            for (AutomationDriver.UiElementInfo tile : tiles) {
                int[] coords = transform.mapBounds(tile.left, tile.top, tile.right, tile.bottom);
                int l = coords[0], t = coords[1], w = coords[2] - l, h = coords[3] - t;
                if (w < 16 || h < 16) continue;
                int[] pixels = new int[w * h];
                screenBmp.getPixels(pixels, 0, w, l, t, w, h);
                FlowPickerVisualMatcher.ImageSignature sig = FlowPickerVisualMatcher.computeSignature(pixels, w, h);
                if (sig == null) continue;
                List<FlowPickerVisualMatcher.ImageSignature> variants = new ArrayList<>();
                variants.add(FlowPickerVisualMatcher.computeInsetSignature(pixels, w, h, 0.07));
                // Letterboxed previews may show the full 16:9 source inside a square cell.
                int[] trim = FlowPickerVisualMatcher.detectTrimmedContentRect(pixels, w, h);
                if (trim != null) variants.add(FlowPickerVisualMatcher.computeRegionSignature(
                    pixels, w, h, trim[0], trim[1], trim[2], trim[3]));
                candidates.add(new FlowPickerVisualMatcher.CandidateThumbnail(tile, sig, variants));
            }

            FlowPickerVisualMatcher.MatchResult match = FlowPickerVisualMatcher.findUniqueThumbnailMatch(
                candidates, references,
                FlowPickerVisualMatcher.DEFAULT_MIN_CONFIDENCE,
                FlowPickerVisualMatcher.DEFAULT_MIN_MARGIN
            );
            if (!match.matched || match.bestElement == null) {
                return ActionResult.error(
                    ResultCode.ELEMENT_NOT_FOUND,
                    match.reason + " (candidates=" + match.candidateCount + ")",
                    pkg
                );
            }
            try {
                AutomationDriver.UiElementInfo el = match.bestElement;
                JSONArray out = new JSONArray();
                JSONObject item = new JSONObject();
                item.put("viewId", el.viewId);
                item.put("className", el.className);
                item.put("contentDesc", el.contentDesc);
                item.put("text", el.text);
                item.put("enabled", true);
                item.put("clickable", true);
                item.put("left", el.left);
                item.put("top", el.top);
                item.put("right", el.right);
                item.put("bottom", el.bottom);
                out.put(item);
                return ActionResult.successWithElements(
                    "VISUAL_MATCH " + match.reason, pkg, out
                );
            } catch (JSONException e) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "Unable to serialize visual match.", pkg);
            }
        } catch (RuntimeException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED, "Visual match failed: " + e.getMessage(), pkg);
        } finally {
            if (screenBmp != null) screenBmp.recycle();
            if (sourceBmp != null) sourceBmp.recycle();
            if (fallbackBmp != null) fallbackBmp.recycle();
        }
    }

    private ActionResult performVerifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        List<String> otherSceneImagePaths
    ) {
        if (Build.VERSION.SDK_INT < 30) {
            return ActionResult.error(ResultCode.UNSUPPORTED_ON_API_LEVEL,
                "UNVERIFIED: UNSUPPORTED_ON_API_LEVEL (candidates=0, reason=API_BELOW_30)", PKG_GOOGLE_FLOW);
        }
        WindowValidation window = validateActiveTargetWindow("google_flow");
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }
        if (isBlank(expectedImagePath)) {
            safeRecycle(window.root);
            return ActionResult.error(ResultCode.INVALID_ARGUMENT,
                "UNVERIFIED: SOURCE_PATH_MISSING (candidates=0, reason=SOURCE_PATH_MISSING)", PKG_GOOGLE_FLOW);
        }
        File sourceFile = new File(expectedImagePath);
        if (!sourceFile.isFile() || !sourceFile.canRead()) {
            safeRecycle(window.root);
            return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                "UNVERIFIED: SOURCE_UNREADABLE (candidates=0, reason=SOURCE_UNREADABLE)", PKG_GOOGLE_FLOW);
        }
        if (!isBlank(expectedImageSha256)) {
            try {
                String actualSha = ProjectRepository.computeSha256Hex(sourceFile);
                if (!expectedImageSha256.equalsIgnoreCase(actualSha)) {
                    safeRecycle(window.root);
                    return ActionResult.error(ResultCode.SECURITY_REJECTED,
                        "UNVERIFIED: SOURCE_SHA_MISMATCH (candidates=0, reason=SOURCE_SHA_MISMATCH)", PKG_GOOGLE_FLOW);
                }
            } catch (java.io.IOException e) {
                safeRecycle(window.root);
                return ActionResult.error(ResultCode.ACTION_FAILED,
                    "UNVERIFIED: SOURCE_HASH_ERROR (candidates=0, reason=SOURCE_HASH_ERROR)", PKG_GOOGLE_FLOW);
            }
        }

        List<AutomationDriver.UiElementInfo> nodes;
        try {
            if (window.root == null) {
                return ActionResult.error(ResultCode.TARGET_APP_UNAVAILABLE,
                    "UNVERIFIED: FLOW_ROOT_UNAVAILABLE (candidates=0, reason=FLOW_ROOT_UNAVAILABLE)", PKG_GOOGLE_FLOW);
            }
            nodes = collectUiElementsSnapshot(window.root);
        } finally {
            safeRecycle(window.root);
        }

        // Anchor strictly to the Google Flow composer (excludes toolbar icons, top bars, keyboard, and unrelated gallery previews).
        AutomationDriver.UiElementInfo promptField = UiCheckHelper.findPromptInputField(nodes);
        if (promptField == null) {
            promptField = UiCheckHelper.findFlowPromptTapTarget(nodes);
        }
        List<AutomationDriver.UiElementInfo> previews =
            UiCheckHelper.findFlowComposerAttachmentCandidates(nodes, promptField);

        Bitmap sourceBmp = decodeDownsampledBitmap(sourceFile, 256);
        Bitmap fallbackBmp = decodeBitmapFromRef(fallbackJpegRef, sourceFile.getAbsolutePath(), 256);
        if (sourceBmp == null && fallbackBmp == null) {
            return ActionResult.error(ResultCode.ACTION_FAILED,
                String.format(Locale.US, "UNVERIFIED: SOURCE_DECODE_FAILED (candidates=%d, reason=SOURCE_DECODE_FAILED)",
                    previews.size()),
                PKG_GOOGLE_FLOW);
        }

        // Optionally load other verified scenes from this project so VERIFIED_WRONG requires genuine contradiction.
        List<FlowPickerVisualMatcher.ImageSignature> otherSceneRefs = new ArrayList<>();
        if (otherSceneImagePaths != null) {
            int loaded = 0;
            for (String p : otherSceneImagePaths) {
                if (loaded >= 4 || isBlank(p) || p.equals(sourceFile.getAbsolutePath())) continue;
                File of = new File(p);
                if (!of.isFile() || !of.canRead()) continue;
                Bitmap ob = decodeDownsampledBitmap(of, 192);
                if (ob != null) {
                    try {
                        addComposerRefsFromBitmap(otherSceneRefs, ob);
                        loaded++;
                    } finally {
                        ob.recycle();
                    }
                }
            }
        }

        Bitmap screenBmp = null;
        try {
            List<FlowPickerVisualMatcher.ImageSignature> refs = new ArrayList<>();
            if (sourceBmp != null) addComposerRefsFromBitmap(refs, sourceBmp);
            if (fallbackBmp != null) addComposerRefsFromBitmap(refs, fallbackBmp);

            screenBmp = captureEphemeralScreen();
            if (screenBmp == null) {
                return ActionResult.error(ResultCode.ACTION_FAILED,
                    String.format(Locale.US,
                        "UNVERIFIED: SCREENSHOT_UNAVAILABLE (candidates=%d, bounds=%s, reason=SCREENSHOT_UNAVAILABLE)",
                        previews.size(),
                        previews.isEmpty() ? "" : UiCheckHelper.formatElementBounds(previews.get(0))),
                    PKG_GOOGLE_FLOW);
            }

            int sw = screenBmp.getWidth();
            int sh = screenBmp.getHeight();
            int displayW = sw;
            int displayH = sh;
            int keyboardTop = Integer.MAX_VALUE;
            try {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm != null && Build.VERSION.SDK_INT >= 30) {
                    Rect wb = wm.getCurrentWindowMetrics().getBounds();
                    if (wb.width() > 0 && wb.height() > 0) {
                        displayW = wb.width();
                        displayH = wb.height();
                    }
                }
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo wi : windows) {
                        if (wi == null) continue;
                        try {
                            if (wi.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                                Rect kb = new Rect();
                                wi.getBoundsInScreen(kb);
                                if (!kb.isEmpty() && kb.top > 0 && kb.top < keyboardTop) {
                                    keyboardTop = kb.top;
                                }
                            }
                        } finally {
                            wi.recycle();
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }

            FlowPickerVisualMatcher.CoordTransform ct =
                new FlowPickerVisualMatcher.CoordTransform(displayW, displayH, sw, sh, 0, 0);
            // IME bounds are in display coordinates; the screenshot may be scaled.
            keyboardTop = keyboardTop == Integer.MAX_VALUE ? sh
                : Math.min(sh, Math.round(keyboardTop * (sh / (float) displayH)));
            String dimsDiag = String.format(Locale.US,
                "shot=%dx%d,disp=%dx%d,tf=%s", sw, sh, displayW, displayH, ct.toDiagnosticString());

            // Explicit native mode row + compact empty prompt is stronger than a
            // speculative crop of the Video chip. No attachment has been rendered.
            if (UiCheckHelper.isCompactEmptyFlowComposer(nodes, promptField)) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                    "UNVERIFIED: MISSING_ATTACHMENT (best=0.000, candidates=0, reason=MISSING_ATTACHMENT, evidence=COMPACT_EMPTY_COMPOSER, " + dimsDiag + ")",
                    PKG_GOOGLE_FLOW);
            }

            double bestNodeScore = 0.0;
            double bestNodeOtherScore = 0.0;
            boolean bestNodeImageLike = false;
            String bestNodeBounds = "";
            String bestNodeMethod = "COMPOSER_NODE_VISUAL";
            int evaluatedNodeCount = 0;
            int imageLikeNodeCount = 0;
            String pendingThumbnailBounds = "";
            String renderedThumbnailBounds = "";
            double renderedThumbnailScore = 0.0;
            StringBuilder variantBuf = new StringBuilder();

            // Phase 1: evaluate composer-scoped accessibility node bounds using CoordTransform.
            for (AutomationDriver.UiElementInfo p : previews) {
                int[] mapped = ct.mapBounds(p.left, p.top, p.right, p.bottom);
                int l = mapped[0], t = mapped[1], r = mapped[2], b = mapped[3];
                // IME windows can remain listed briefly after the real keyboard vanishes.
                // In that case only a strong direct match on a live Flow thumbnail node may
                // be accepted below the reported IME boundary; never use strip or wrong-image
                // inference in the potentially occluded area.
                boolean possibleStaleIme = promptField != null
                    && Math.round(promptField.top * (sh / (float) displayH)) >= keyboardTop
                    && p.bottom <= promptField.top + 12
                    && Math.abs(p.left - promptField.left) <= displayW * 0.14;
                boolean imeOccluded = b > keyboardTop;
                if (t >= keyboardTop && !possibleStaleIme) continue;
                int cw = r - l;
                int ch = possibleStaleIme ? b - t : Math.min(b, keyboardTop) - t;
                if (cw < 32 || ch < 32) continue;
                evaluatedNodeCount++;
                Bitmap crop = Bitmap.createBitmap(screenBmp, l, t, cw, ch);
                try {
                    int[] px = new int[cw * ch];
                    crop.getPixels(px, 0, cw, 0, 0, cw, ch);
                    // Confirm a gray rounded placeholder specifically in the left thumbnail slot
                    // above the prompt, not in mode/settings controls or keyboard.
                    if (!imeOccluded && promptField != null && p.bottom <= promptField.top + 12
                        && Math.abs(p.left - promptField.left) <= displayW * 0.14
                        && cw >= sw * 0.075 && cw <= sw * 0.28
                        && FlowPickerVisualMatcher.isPendingComposerThumbnail(px, cw, ch)) {
                        pendingThumbnailBounds = l + "," + t + "," + r + "," + (t + ch);
                    }
                    boolean imageLike = FlowPickerVisualMatcher.isLikelyImageRegion(px, cw, ch);
                    if (!imageLike) continue;
                    double sim = FlowPickerVisualMatcher.bestComposerAttachmentSimilarity(
                        refs, px, cw, ch, variantBuf
                    );
                    double otherSim = otherSceneRefs.isEmpty() ? 0.0
                        : FlowPickerVisualMatcher.bestComposerAttachmentSimilarity(
                            otherSceneRefs, px, cw, ch, new StringBuilder());
                    if (imeOccluded) {
                        if (!possibleStaleIme || !FlowPickerVisualMatcher.VERDICT_VERIFIED_CORRECT.equals(
                            FlowPickerVisualMatcher.classifyAttachmentIdentity(sim, otherSim, false, true,
                                variantBuf.toString().contains("DIMMED_NORM")))) continue;
                    }
                    imageLikeNodeCount++;
                    // The actual Moto G96 composer renders a small, left-aligned rounded
                    // tile ABOVE the prompt. A high-variance crop here is live occupancy,
                    // not identity by itself; caller must also have reliable picker evidence.
                    if (!imeOccluded && promptField != null && p.bottom <= promptField.top + 12
                        && p.top >= promptField.top - displayW * .42
                        && Math.abs(p.left - promptField.left) <= displayW * .07
                        && cw >= sw * .10 && cw <= sw * .24 && ch >= sw * .10 && ch <= sw * .24
                        && cw / (double) ch >= .82 && cw / (double) ch <= 1.22
                        && sim >= .25 && otherSim <= sim + .08 && sim >= renderedThumbnailScore) {
                        renderedThumbnailScore = sim;
                        renderedThumbnailBounds = l + "," + t + "," + r + "," + (t + ch);
                    }
                    if (sim > bestNodeScore || (bestNodeBounds.isEmpty() && imageLike)) {
                        bestNodeScore = sim;
                        bestNodeOtherScore = otherSim;
                        bestNodeImageLike = true;
                        bestNodeBounds = l + "," + t + "," + r + "," + (t + ch);
                        bestNodeMethod = "COMPOSER_NODE_" + variantBuf;
                    }
                } finally {
                    crop.recycle();
                }
            }

            if (bestNodeScore > 0.0) {
                boolean dimmed = bestNodeMethod.contains("DIMMED_NORM");
                String verdict = FlowPickerVisualMatcher.classifyAttachmentIdentity(
                    bestNodeScore, bestNodeOtherScore, false, bestNodeImageLike, dimmed
                );
                if (FlowPickerVisualMatcher.VERDICT_VERIFIED_CORRECT.equals(verdict)) {
                    return ActionResult.success(
                        String.format(Locale.US,
                            "VERIFIED_CORRECT (score=%.3f, other=%.3f, candidates=%d, bounds=%s, method=%s, %s)",
                            bestNodeScore, bestNodeOtherScore, evaluatedNodeCount, bestNodeBounds, bestNodeMethod, dimsDiag),
                        PKG_GOOGLE_FLOW,
                        "visual_attachment_verify"
                    );
                }
                if (FlowPickerVisualMatcher.VERDICT_VERIFIED_WRONG.equals(verdict)) {
                    return ActionResult.error(
                        ResultCode.ELEMENT_NOT_FOUND,
                        String.format(Locale.US,
                            "VERIFIED_WRONG (best=%.3f, other=%.3f, candidates=%d, bounds=%s, method=%s, reason=VERIFIED_WRONG, %s)",
                            bestNodeScore, bestNodeOtherScore, evaluatedNodeCount, bestNodeBounds, bestNodeMethod, dimsDiag),
                        PKG_GOOGLE_FLOW
                    );
                }
            }

            if (!pendingThumbnailBounds.isEmpty()) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                    "UPLOAD_PENDING (bounds=" + pendingThumbnailBounds
                        + ", reason=GRAY_ATTACHMENT_PLACEHOLDER, " + dimsDiag + ")", PKG_GOOGLE_FLOW);
            }

            // Evaluate the correctly anchored thumbnail itself before speculative strip boxes.
            // Use exact current composer geometry and square bounds; never infer attachment
            // from the larger dimmed background preview or the bottom mode/settings controls.
            if (!renderedThumbnailBounds.isEmpty()) {
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                    String.format(Locale.US,
                        "INCONCLUSIVE (best=%.3f, candidates=%d, bounds=%s, method=COMPOSER_NODE_LIVE_THUMBNAIL, reason=INCONCLUSIVE, evidence=LIVE_COMPOSER_THUMBNAIL, %s)",
                        renderedThumbnailScore, evaluatedNodeCount, renderedThumbnailBounds, dimsDiag),
                    PKG_GOOGLE_FLOW);
            }

            // Phase 2: Bounded Compose-canvas fallback (AT MOST 12 high-variance image-like regions,
            // NEVER 71 blind boxes, strictly excluding keyboard, top bar, and upper dimmed background).
            double bestStripScore = 0.0;
            String bestStripBounds = "";
            String bestStripMethod = "COMPOSER_STRIP";
            int stripEvaluated = 0;
            if (promptField != null && promptField.bottom > promptField.top && promptField.right > promptField.left) {
                int[] pMapped = ct.mapBounds(promptField.left, promptField.top, promptField.right, promptField.bottom);
                int pLeft = pMapped[0], pTop = pMapped[1], pRight = pMapped[2], pBottom = pMapped[3];
                int stripTop = Math.max((int) (sh * 0.22), pTop - Math.min(340, Math.max(180, sh / 7)));
                int modeBottom = UiCheckHelper.flowComposerModeRowBottom(nodes, promptField);
                if (modeBottom > 0) {
                    int mappedModeBottom = ct.mapBounds(0, 0, displayW, modeBottom)[3];
                    stripTop = Math.max(stripTop, mappedModeBottom + 4);
                }
                // Never scan text/controls under the prompt or the mode strip.
                int stripBottom = Math.min(Math.min(sh - 1, keyboardTop - 4), pTop + 12);
                int stripLeft = Math.max(0, pLeft - 24);
                int stripRight = Math.min(sw, Math.max(stripLeft + 260, pRight));
                int stripW = stripRight - stripLeft;
                int stripH = stripBottom - stripTop;
                if (stripW >= 80 && stripH >= 72) {
                    int[] boxSizes = {
                        Math.max(88, Math.min(stripH, Math.round(sh * 0.085f))),
                        Math.max(120, Math.min(stripH, Math.round(sh * 0.115f)))
                    };
                    // Focus on left-aligned composer slots (where Google Flow renders attached thumbnail).
                    int[] xOffsets = {0, Math.max(36, stripW / 12), Math.max(72, stripW / 6)};
                    int maxStripBoxes = 12;
                    outer:
                    for (int box : boxSizes) {
                        if (box > stripW || box > stripH) continue;
                        int[] yPositions = {
                            stripTop,
                            Math.max(stripTop, stripBottom - box),
                            Math.max(stripTop, stripTop + (stripH - box) / 2)
                        };
                        for (int y : yPositions) {
                            for (int xOff : xOffsets) {
                                int x = Math.min(stripRight - box, stripLeft + xOff);
                                if (x < stripLeft || y < stripTop || x + box > stripRight || y + box > stripBottom) continue;
                                if (stripEvaluated >= maxStripBoxes) break outer;
                                Bitmap crop = Bitmap.createBitmap(screenBmp, x, y, box, box);
                                try {
                                    int[] px = new int[box * box];
                                    crop.getPixels(px, 0, box, 0, 0, box, box);
                                    if (!FlowPickerVisualMatcher.isLikelyImageRegion(px, box, box)) {
                                        continue;
                                    }
                                    stripEvaluated++;
                                    double sim = FlowPickerVisualMatcher.bestComposerAttachmentSimilarity(
                                        refs, px, box, box, variantBuf
                                    );
                                    if (sim > bestStripScore) {
                                        bestStripScore = sim;
                                        bestStripBounds = x + "," + y + "," + (x + box) + "," + (y + box);
                                        bestStripMethod = "COMPOSER_STRIP_" + variantBuf;
                                    }
                                } finally {
                                    crop.recycle();
                                }
                            }
                        }
                    }
                }
            }

            int totalEvaluated = evaluatedNodeCount + stripEvaluated;
            if (bestStripScore > bestNodeScore) {
                boolean dimmed = bestStripMethod.contains("DIMMED_NORM");
                double threshold = dimmed
                    ? FlowPickerVisualMatcher.ATTACHMENT_DIMMED_MIN_CONFIDENCE
                    : FlowPickerVisualMatcher.ATTACHMENT_MIN_CONFIDENCE;
                if (bestStripScore >= threshold) {
                    return ActionResult.success(
                        String.format(Locale.US,
                            "VERIFIED_CORRECT (score=%.3f, candidates=%d, bounds=%s, method=%s, %s)",
                            bestStripScore, totalEvaluated, bestStripBounds, bestStripMethod, dimsDiag),
                        PKG_GOOGLE_FLOW,
                        "visual_attachment_verify"
                    );
                }
            }

            double finalBest = Math.max(bestNodeScore, bestStripScore);
            String finalBounds = bestStripScore > bestNodeScore ? bestStripBounds : bestNodeBounds;
            String finalMethod = bestStripScore > bestNodeScore ? bestStripMethod : bestNodeMethod;
            if (imageLikeNodeCount + stripEvaluated == 0) {
                // A real remove/attached indicator may accompany a very dark or temporarily dimmed
                // image. Keep it inconclusive rather than treating every dark thumbnail as absent.
                // In contrast, the real empty Moto G96 composer exposed only dark mode/prompt chrome.
                boolean explicitAttachment = UiCheckHelper.hasFlowAttachedMediaIndicator(nodes, promptField);
                if (promptField != null && !explicitAttachment) {
                    return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                        String.format(Locale.US,
                            "UNVERIFIED: MISSING_ATTACHMENT (best=0.000, candidates=0, reason=MISSING_ATTACHMENT, evidence=EMPTY_COMPOSER_UI_ONLY, %s)", dimsDiag),
                        PKG_GOOGLE_FLOW);
                }
                return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND,
                    String.format(Locale.US, "INCONCLUSIVE (best=0.000, candidates=0, reason=INCONCLUSIVE, %s)", dimsDiag),
                    PKG_GOOGLE_FLOW);
            }
            // NEVER emit VERIFIED_WRONG from low score alone or speculative strip fallback!
            return ActionResult.error(
                ResultCode.ELEMENT_NOT_FOUND,
                String.format(Locale.US,
                    "INCONCLUSIVE (best=%.3f, candidates=%d, bounds=%s, method=%s, reason=INCONCLUSIVE, %s)",
                    finalBest, totalEvaluated, finalBounds, finalMethod, dimsDiag),
                PKG_GOOGLE_FLOW
            );
        } catch (RuntimeException e) {
            return ActionResult.error(ResultCode.ACTION_FAILED,
                String.format(Locale.US, "UNVERIFIED: SCREENSHOT_ERROR (candidates=%d, reason=%s)",
                    previews.size(), e.getMessage()),
                PKG_GOOGLE_FLOW);
        } finally {
            if (screenBmp != null) screenBmp.recycle();
            if (fallbackBmp != null) fallbackBmp.recycle();
            if (sourceBmp != null) sourceBmp.recycle();
        }
    }

    private Bitmap decodeBitmapFromRef(String ref, String skipAbsolutePath, int maxDim) {
        if (isBlank(ref)) return null;
        String trimmed = ref.trim();
        if (trimmed.startsWith("content://")) {
            java.io.InputStream in = null;
            try {
                Uri uri = Uri.parse(trimmed);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                in = getContentResolver().openInputStream(uri);
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
                in.close();
                in = null;
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
                int sample = 1;
                int maxSrc = Math.max(bounds.outWidth, bounds.outHeight);
                while (maxSrc / (sample * 2) >= maxDim) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                in = getContentResolver().openInputStream(uri);
                return in == null ? null : BitmapFactory.decodeStream(in, null, opts);
            } catch (Exception ignored) {
                return null;
            } finally {
                if (in != null) {
                    try { in.close(); } catch (java.io.IOException ignored) {}
                }
            }
        }
        String path = trimmed.startsWith("file://") ? trimmed.substring("file://".length()) : trimmed;
        File f = new File(path);
        if (!f.isFile() || !f.canRead() || f.getAbsolutePath().equals(skipAbsolutePath)) {
            return null;
        }
        return decodeDownsampledBitmap(f, maxDim);
    }

    private static void addComposerRefsFromBitmap(
        List<FlowPickerVisualMatcher.ImageSignature> out,
        Bitmap bmp
    ) {
        if (bmp == null || bmp.isRecycled()) return;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return;
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);
        out.addAll(FlowPickerVisualMatcher.buildComposerReferenceSignatures(pixels, w, h));
    }

    private List<AutomationDriver.UiElementInfo> collectUiElementsSnapshot(AccessibilityNodeInfo root) {
        List<AutomationDriver.UiElementInfo> out = new ArrayList<>();
        if (root == null) return out;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int count = 0;
        while (!queue.isEmpty() && count < MAX_INSPECTED_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            count++;
            try {
                if (node.isVisibleToUser() && !node.isPassword()) {
                    Rect r = new Rect();
                    node.getBoundsInScreen(r);
                    String vid = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
                    String cls = node.getClassName() != null ? node.getClassName().toString() : "";
                    String desc = node.getContentDescription() != null ? node.getContentDescription().toString() : "";
                    String txt = node.getText() != null ? node.getText().toString() : "";
                    String hint = (Build.VERSION.SDK_INT >= 26 && node.getHintText() != null)
                        ? node.getHintText().toString() : "";
                    out.add(new AutomationDriver.UiElementInfo(
                        vid, cls, desc, txt, hint,
                        node.isClickable(), node.isEditable(), node.isScrollable(),
                        node.isEnabled(), r.left, r.top, r.right, r.bottom,
                        hasAccessibilityAction(node, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    ));
                }
                int childCount = node.getChildCount();
                for (int i = 0; i < childCount; i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) queue.add(child);
                }
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    private static Bitmap decodeDownsampledBitmap(File file, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            int maxSrc = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSrc / (sample * 2) >= maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static FlowPickerVisualMatcher.ImageSignature bitmapToSignature(Bitmap bmp, boolean centerSquare) {
        if (bmp == null || bmp.isRecycled()) return null;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return null;
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);
        return centerSquare
            ? FlowPickerVisualMatcher.computeCenterSquareSignature(pixels, w, h)
            : FlowPickerVisualMatcher.computeSignature(pixels, w, h);
    }

    public static void goBack(
        Context context,
        String targetApp,
        ActionCallback callback
    ) {
        runWorkerTask(context, callback, service -> service.performGoBack(targetApp));
    }

    public static void performSwipe(
        Context context,
        String direction,
        Float startX,
        Float startY,
        Float endX,
        Float endY,
        Integer durationMs,
        String targetApp,
        ActionCallback callback
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.UNSUPPORTED_ON_API_LEVEL,
                    "Gestures require Android 7.0 (API 24) or higher.",
                    ""
                )
            );
            return;
        }

        final ServiceAvailability availability = checkServiceReady(context);
        if (!availability.ready) {
            deliverResult(callback, availability.errorResult);
            return;
        }

        final JarvisAccessibilityService service = availability.service;
        final ExecutorService executor = getWorkerExecutor();
        if (executor == null) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.SERVICE_DISCONNECTED,
                    "Accessibility worker is not active.",
                    ""
                )
            );
            return;
        }

        final long operationEpoch = AUTOMATION_EPOCH.get();
        executor.execute(() -> {
            if (operationEpoch != AUTOMATION_EPOCH.get()) {
                deliverResult(callback, automationCancelledResult(""));
                return;
            }
            ACTIVE_AUTOMATION_EPOCH.set(operationEpoch);
            try {
                WindowValidation window = service.validateActiveTargetWindow(targetApp);
                if (!window.ok) {
                    safeRecycle(window.root);
                    deliverResult(callback, window.errorResult);
                    return;
                }

                Rect bounds = new Rect();
                window.root.getBoundsInScreen(bounds);
                final String activePkg = window.packageName;
                if (PKG_CHATGPT.equals(activePkg) && "up".equalsIgnoreCase(direction)
                    && startX == null && startY == null && endX == null && endY == null
                    && bounds.width() > 0 && bounds.height() > 0) {
                    // Adapt to the live composer (including IME) rather than swiping the
                    // root's bottom navigation, keyboard, or text input.
                    NodeLookupResult composer = service.findPrimaryEditableNode(window.root);
                    Rect edit = new Rect();
                    if (composer.node != null) {
                        composer.node.getBoundsInScreen(edit);
                        if (composer.node != window.root) safeRecycle(composer.node);
                    }
                    int top = bounds.top + Math.round(bounds.height() * 0.12f);
                    int bottom = !edit.isEmpty() && edit.top > top
                        ? Math.min(edit.top - 24, bounds.bottom - 24)
                        : bounds.top + Math.round(bounds.height() * 0.68f);
                    if (bottom - top >= Math.max(100, bounds.height() / 6)) {
                        bounds.set(bounds.left + bounds.width() / 8, top,
                            bounds.right - bounds.width() / 8, bottom);
                    } else {
                        safeRecycle(window.root);
                        deliverResult(callback, ActionResult.error(ResultCode.ACTION_FAILED,
                            "Chat response viewport too small for safe swipe.", activePkg));
                        return;
                    }
                }
                safeRecycle(window.root);

                if (bounds.width() <= 0 || bounds.height() <= 0) {
                    bounds.set(0, 0, 1080, 1920);
                }

                float[] coords = resolveSwipeCoordinates(direction, startX, startY, endX, endY, bounds);
                if (coords == null) {
                    deliverResult(
                        callback,
                        ActionResult.error(
                            ResultCode.INVALID_ARGUMENT,
                            "Provide valid swipe direction ('up','down','left','right') or start/end coordinates.",
                            activePkg
                        )
                    );
                    return;
                }

                if (operationEpoch != AUTOMATION_EPOCH.get()) {
                    deliverResult(callback, automationCancelledResult(activePkg));
                    return;
                }

                // Never send native Meta AI coordinate taps into a visible keyboard.
                // This also catches an IME reopening between visual detection and dispatch.
                if ("com.facebook.stella".equals(activePkg)
                    && Math.abs(coords[0]-coords[2])<2f && Math.abs(coords[1]-coords[3])<2f
                    && coords[1]>=service.inputMethodTopOnScreen()) {
                    deliverResult(callback,ActionResult.error(ResultCode.ACTION_FAILED,
                        "Native Meta AI tap would intersect the keyboard.",activePkg));
                    return;
                }
                int clampedDuration = clampDuration(durationMs);
                Api24Gestures.dispatchSwipe(
                    service,
                    coords[0],
                    coords[1],
                    coords[2],
                    coords[3],
                    clampedDuration,
                    activePkg,
                    operationEpoch,
                    callback
                );
            } finally {
                ACTIVE_AUTOMATION_EPOCH.remove();
            }
        });
    }

    /** Immediately removes any visible click indicator overlay (on pause, stop, target change, or unbind). */
    public static void clearClickIndicator() {
        JarvisAccessibilityService current = instance;
        if (current != null) {
            current.removeClickIndicatorOverlay();
        }
    }

    private void removeClickIndicatorOverlay() {
        Handler handler = getMainHandler();
        if (handler == null) return;
        handler.post(() -> {
            Runnable pendingRemover = activeClickIndicatorRemover;
            if (pendingRemover != null) {
                handler.removeCallbacks(pendingRemover);
                activeClickIndicatorRemover = null;
            }
            View previous = activeClickIndicator;
            if (previous != null) {
                try {
                    WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                    if (wm != null) {
                        wm.removeView(previous);
                    }
                } catch (RuntimeException ignored) {
                }
                activeClickIndicator = null;
            }
        });
    }

    /** Displays a short-lived red target ring and arrow at the actual screen coordinate. */
    private void showClickIndicator(float screenX, float screenY) {
        if (isAutomationOperationCancelled()) {
            return;
        }
        final long capturedEpoch = AUTOMATION_EPOCH.get();
        Handler handler = getMainHandler();
        if (handler == null) return;
        handler.post(() -> {
            if (capturedEpoch != AUTOMATION_EPOCH.get()) {
                return;
            }
            try {
                WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm == null) return;
                Runnable pendingRemover = activeClickIndicatorRemover;
                if (pendingRemover != null) {
                    handler.removeCallbacks(pendingRemover);
                    activeClickIndicatorRemover = null;
                }
                View previous = activeClickIndicator;
                if (previous != null) {
                    try { wm.removeView(previous); } catch (RuntimeException ignored) {}
                    activeClickIndicator = null;
                }
                final int markerSize = 140;
                ClickIndicatorView marker = new ClickIndicatorView(this);
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    markerSize,
                    markerSize,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                );
                params.gravity = Gravity.TOP | Gravity.LEFT;
                params.x = Math.round(screenX - markerSize / 2.0f);
                params.y = Math.round(screenY - markerSize / 2.0f);
                wm.addView(marker, params);
                activeClickIndicator = marker;
                Runnable remover = () -> {
                    if (activeClickIndicator == marker) {
                        try { wm.removeView(marker); } catch (RuntimeException ignored) {}
                        activeClickIndicator = null;
                    }
                    activeClickIndicatorRemover = null;
                };
                activeClickIndicatorRemover = remover;
                handler.postDelayed(remover, 1200L);
            } catch (RuntimeException e) {
                Log.w(TAG, "Click indicator could not be displayed: " + e.getClass().getSimpleName());
            }
        });
    }

    /** Draws a red ring with a pointer; it is transparent to all touch input. */
    private static final class ClickIndicatorView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ClickIndicatorView(Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.56f;
            float cy = getHeight() * 0.56f;
            paint.setColor(Color.argb(225, 235, 35, 45));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5f * density);
            canvas.drawCircle(cx, cy, 27f * density, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, 6.5f * density, paint);
            android.graphics.Path arrow = new android.graphics.Path();
            arrow.moveTo(16f * density, 11f * density);
            arrow.lineTo(57f * density, 49f * density);
            arrow.lineTo(43f * density, 50f * density);
            arrow.lineTo(49f * density, 68f * density);
            arrow.lineTo(40f * density, 72f * density);
            arrow.lineTo(33f * density, 53f * density);
            arrow.lineTo(22f * density, 65f * density);
            arrow.close();
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(arrow, paint);
            paint.setColor(Color.argb(240, 190, 20, 30));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3f * density);
            canvas.drawPath(arrow, paint);
        }
    }

    private interface ServiceTask {
        ActionResult run(JarvisAccessibilityService service);
    }

    private static void runWorkerTask(Context context, ActionCallback callback, ServiceTask task) {
        ServiceAvailability availability = checkServiceReady(context);
        if (!availability.ready) {
            deliverResult(callback, availability.errorResult);
            return;
        }

        ExecutorService executor = getWorkerExecutor();
        if (executor == null) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.SERVICE_DISCONNECTED,
                    "Accessibility worker is unavailable because service is disconnected.",
                    ""
                )
            );
            return;
        }

        final JarvisAccessibilityService service = availability.service;
        final long operationEpoch = AUTOMATION_EPOCH.get();
        executor.execute(() -> {
            if (operationEpoch != AUTOMATION_EPOCH.get()) {
                deliverResult(callback, automationCancelledResult(""));
                return;
            }
            ACTIVE_AUTOMATION_EPOCH.set(operationEpoch);
            ActionResult result;
            try {
                result = isAutomationOperationCancelled()
                    ? automationCancelledResult("")
                    : task.run(service);
            } catch (RuntimeException e) {
                Log.w(TAG, "Accessibility task failed safely: " + e.getClass().getSimpleName());
                result = ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Accessibility action could not be completed safely.",
                    ""
                );
            } finally {
                ACTIVE_AUTOMATION_EPOCH.remove();
            }
            deliverResult(callback, result);
        });
    }

    private static ExecutorService getWorkerExecutor() {
        synchronized (EXECUTOR_LOCK) {
            return workerExecutor;
        }
    }

    /** Bring only the authorized ChatGPT app forward using the connected service. */
    static boolean restoreChatGptTask(Context context) {
        if (Thread.currentThread().isInterrupted()) return false;
        ServiceAvailability availability = checkServiceReady(context);
        if (!availability.ready) return false;
        JarvisAccessibilityService service = availability.service;
        WindowValidation window = service.validateActiveTargetWindow("chatgpt");
        try {
            if (window.ok) return true;
            String active = window.root == null ? "" : safeString(window.root.getPackageName());
            if (!active.isEmpty() && !active.equals(service.getPackageName())) return false;
        } finally {
            safeRecycle(window.root);
        }
        try {
            Intent launch = service.getPackageManager().getLaunchIntentForPackage(PKG_CHATGPT);
            if (launch == null) return false;
            launch.setFlags((launch.getFlags() & ~Intent.FLAG_ACTIVITY_CLEAR_TOP)
                | Intent.FLAG_ACTIVITY_NEW_TASK);
            service.startActivity(launch);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Launch an explicitly verified native Meta AI app only from JARVIS, home launcher, or an approved workflow app. */
    static boolean launchVerifiedMetaAi(Context context, Intent launch, String expectedPackage) {
        if (Thread.currentThread().isInterrupted() || launch == null || isBlank(expectedPackage)
            || !expectedPackage.equals(getVerifiedTargetPackage(context, "meta_ai"))) return false;
        String intentPackage = launch.getComponent() != null
            ? launch.getComponent().getPackageName() : launch.getPackage();
        if (!expectedPackage.equals(intentPackage)) return false;
        ServiceAvailability availability = checkServiceReady(context);
        if (!availability.ready) return false;
        JarvisAccessibilityService service = availability.service;
        service.updateActivePackageFromRoot();
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        try {
            String active = root != null ? safeString(root.getPackageName()) : activeWindowPackage;
            if (isBlank(active)) {
                return false;
            }
            if (expectedPackage.equals(active)) return true;
            String lowerActive = active.toLowerCase(Locale.ROOT);
            boolean isHomeLauncher = lowerActive.contains("launcher")
                || lowerActive.contains("miui.home")
                || lowerActive.contains("trebuchet");
            if (!service.getPackageName().equals(active)
                && !PKG_CHATGPT.equals(active)
                && !PKG_CHROME.equals(active)
                && !PKG_GOOGLE_FLOW.equals(active)
                && !isHomeLauncher) {
                return false;
            }
            service.startActivity(launch);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Native Meta AI launch failed: " + e.getClass().getSimpleName());
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    /** Open only our own permission Dashboard while an authorized workflow app is visible. */
    static boolean openWorkflowPermissionDashboard(Context context) {
        ServiceAvailability availability = checkServiceReady(context);
        if (!availability.ready) return false;
        JarvisAccessibilityService service = availability.service;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        try {
            if (root == null) return false;
            String active = safeString(root.getPackageName());
            if (service.getPackageName().equals(active)) return true;
            String meta = getVerifiedTargetPackage(context, "meta_ai");
            if (!PKG_CHATGPT.equals(active) && !PKG_GOOGLE_FLOW.equals(active)
                && !PKG_CHROME.equals(active) && (isBlank(meta) || !meta.equals(active))) return false;
            Intent intent = new Intent(service, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            service.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            safeRecycle(root);
        }
    }

    private static ServiceAvailability checkServiceReady(Context context) {
        boolean enabled = context != null && isServiceEnabledInSettings(context);
        JarvisAccessibilityService current = instance;
        boolean connected = SERVICE_CONNECTED.get() && current != null;

        if (context != null && !enabled && !connected) {
            return ServiceAvailability.fail(
                ActionResult.error(
                    ResultCode.SERVICE_DISABLED,
                    "JARVIS Accessibility Service is disabled in Android Settings.",
                    ""
                )
            );
        }
        if (!connected || serviceInterrupted) {
            return ServiceAvailability.fail(
                ActionResult.error(
                    ResultCode.SERVICE_DISCONNECTED,
                    "JARVIS Accessibility Service is enabled but not currently connected.",
                    ""
                )
            );
        }
        return ServiceAvailability.ok(current);
    }

    private static void deliverResult(ActionCallback callback, ActionResult result) {
        if (callback == null) {
            return;
        }
        getMainHandler().post(() -> callback.onComplete(result));
    }

    private WindowValidation validateActiveTargetWindow(String requestedTarget) {
        Context appContext = getApplicationContext();
        String verifiedMeta = getVerifiedTargetPackage(appContext, "meta_ai");
        String verifiedVn = getVerifiedTargetPackage(appContext, "vn_editor");

        if (!isKnownTargetFilter(requestedTarget, verifiedMeta, verifiedVn)) {
            return WindowValidation.fail(
                null,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Unsupported target filter. Allowed targets: ChatGPT, Chrome (Google Flow / Meta AI web), File Picker, or a device-verified Meta AI / VN Editor package.",
                    ""
                )
            );
        }

        if (!isBlank(requestedTarget)) {
            String normTarget = requestedTarget.trim().toLowerCase(Locale.ROOT);
            if (("vn_editor".equals(normTarget) || "vn".equals(normTarget)) && isBlank(verifiedVn)) {
                return WindowValidation.fail(
                    null,
                    ActionResult.error(
                        ResultCode.TARGET_APP_UNAVAILABLE,
                        "VN Editor package ID is not yet verified on this device. Open VN Editor App Info to check its package ID and register it via Verify Target Package.",
                        ""
                    )
                );
            }
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null
            && ("chatgpt".equalsIgnoreCase(requestedTarget)
                || "meta_ai".equalsIgnoreCase(requestedTarget)
                || "metaai".equalsIgnoreCase(requestedTarget)
                || (!isBlank(verifiedMeta) && verifiedMeta.equals(requestedTarget))
                || "google_flow".equalsIgnoreCase(requestedTarget)
                || "flow".equalsIgnoreCase(requestedTarget)
                || "file_picker".equalsIgnoreCase(requestedTarget))
            && Build.VERSION.SDK_INT >= 21) {
            // A transient accessibility/clipboard/picker window can leave active-root null.
            // Recover only the active application window of the approved target.
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) for (AccessibilityWindowInfo w : windows) {
                try {
                    if (root == null && w.isActive() && w.isFocused()
                        && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        AccessibilityNodeInfo candidate = w.getRoot();
                        String candidatePkg = candidate != null ? safeString(candidate.getPackageName()) : "";
                        if (candidate != null
                            && !isBlank(candidatePkg)
                            && matchesRequestedTarget(candidatePkg, requestedTarget, verifiedMeta, verifiedVn)) {
                            root = candidate;
                        } else {
                            safeRecycle(candidate);
                        }
                    }
                } finally {
                    w.recycle();
                }
            }
        }
        if (root == null) {
            clearClickIndicator();
            return WindowValidation.fail(
                null,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Active target window is unavailable (if you are currently viewing JARVIS, switch to ChatGPT/Chrome or use 'Wait 4s' before tapping the action).",
                    ""
                )
            );
        }

        try {
            root.refresh();
        } catch (RuntimeException ignored) {
        }

        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
        activeWindowPackage = pkg;

        // Authorize Photo Picker / Media Provider packages strictly during an active file_picker request.
        boolean authorizedFilePickerSession = "file_picker".equalsIgnoreCase(requestedTarget)
            && matchesRequestedTarget(pkg, "file_picker", verifiedMeta, verifiedVn);
        if (!authorizedFilePickerSession
            && !isApprovedTargetPackage(pkg, verifiedMeta, verifiedVn)) {
            clearClickIndicator();
            boolean isSelf = pkg.equals(appContext.getPackageName())
                || pkg.startsWith("com.jarvis.ai");
            String msg = isSelf
                ? ("Current foreground window is JARVIS (" + pkg + "), which is excluded from Accessibility automation for security. Select 'Wait 4s' and switch to ChatGPT/Chrome.")
                : ("Unsupported foreground app (" + pkg + "). Confirmed targets: ChatGPT (" + PKG_CHATGPT
                    + "), Chrome (" + PKG_CHROME + " for Google Flow / Meta AI), File Picker. "
                    + "For native Meta AI or VN Editor, verify its real package ID on device first.");
            return WindowValidation.fail(
                root,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    msg,
                    pkg
                )
            );
        }

        if (!matchesRequestedTarget(pkg, requestedTarget, verifiedMeta, verifiedVn)) {
            clearClickIndicator();
            return WindowValidation.fail(
                root,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Requested target app '" + requestedTarget + "' is not in foreground (active: " + pkg + ").",
                    pkg
                )
            );
        }

        return WindowValidation.ok(root, pkg);
    }

    private ActionResult performInspectVisibleElements(String targetApp) {
        return performInspectVisibleElements(targetApp, false);
    }

    private ActionResult performInspectVisibleElements(String targetApp, boolean includeFlowReadback) {
        return performInspectVisibleElements(targetApp,includeFlowReadback,false);
    }

    private ActionResult performInspectVisibleElements(String targetApp, boolean includeFlowReadback,
                                                       boolean includeNativeMetaAiReadback) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        JSONArray elements = new JSONArray();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();

        try {
            queue.add(root);
            while (!queue.isEmpty() && elements.length() < MAX_INSPECTED_NODES) {
                AccessibilityNodeInfo node = queue.poll();
                if (node == null) {
                    continue;
                }

                try {
                    if (!isSensitiveNode(node) && node.isVisibleToUser()) {
                        String viewId = safeString(node.getViewIdResourceName());
                        String contentDesc = sanitizePreview(node.getContentDescription());
                        boolean editable = node.isEditable();
                        String visibleText = editable
                            ? ""
                            : sanitizePreview(node.getText());
                        String hintText = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                            ? sanitizePreview(node.getHintText())
                            : "";
                        boolean clickable = node.isClickable();
                        boolean scrollable = node.isScrollable();
                        String className = safeString(node.getClassName());
                        boolean imageView = className.toLowerCase(Locale.ROOT).contains("imageview");
                        Rect nodeBounds = new Rect();
                        node.getBoundsInScreen(nodeBounds);

                        if (clickable || editable || scrollable || imageView
                            || !viewId.isEmpty() || !contentDesc.isEmpty()
                            || !visibleText.isEmpty() || !hintText.isEmpty()) {
                            JSONObject item = new JSONObject();
                            try {
                                item.put("viewId", viewId);
                                item.put("className", className);
                                item.put("left", nodeBounds.left);
                                item.put("top", nodeBounds.top);
                                item.put("right", nodeBounds.right);
                                item.put("bottom", nodeBounds.bottom);
                                item.put("clickable", clickable);
                                item.put("editable", editable);
                                item.put("scrollable", scrollable);
                                item.put("canScrollForward", hasAccessibilityAction(
                                    node, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                                ));
                                item.put("enabled", node.isEnabled());
                                if (includeFlowReadback && !editable && PKG_GOOGLE_FLOW.equals(pkg)) {
                                    item.put("flowSelected", node.isSelected());
                                    item.put("flowChecked", node.isCheckable() && node.isChecked());
                                    if (Build.VERSION.SDK_INT >= 30) item.put("flowControlState", sanitizePreview(node.getStateDescription()));
                                }
                                // Generic inspection intentionally hides editable text. The Flow workflow needs
                                // full readback, but only the length and fingerprints of non-sensitive Flow inputs.
                                if (includeFlowReadback && editable && node.isEnabled()
                                    && PKG_GOOGLE_FLOW.equals(pkg)
                                    && PKG_GOOGLE_FLOW.equals(safeString(node.getPackageName()))
                                    && !(viewId + " " + hintText + " " + contentDesc).toLowerCase(Locale.ROOT).contains("search")) {
                                    boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText();
                                    CharSequence rawHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? node.getHintText() : "";
                                    FlowPromptReadback.capture(node.getText(), rawHint, showingHint).writeTo(item);
                                }
                                // Native automation must match the full outgoing message, not
                                // the synthetic 60-character preview. Hash only visible enabled
                                // nodes in the verified native app; never put raw message text here.
                                if (includeNativeMetaAiReadback && "com.facebook.stella".equals(pkg)
                                    && "com.facebook.stella".equals(safeString(node.getPackageName()))
                                    && node.isEnabled()) {
                                    if (!editable && !scrollable) {
                                        MetaAiMessageReadback readback=MetaAiMessageReadback.capture(
                                            node.getText(),node.getContentDescription());
                                        if (readback!=null) readback.writeTo(item);
                                    } else if (editable) {
                                        String value=safeString(node.getText()).trim();
                                        String hint=Build.VERSION.SDK_INT>=26?safeString(node.getHintText()).trim():"";
                                        boolean showingHint=Build.VERSION.SDK_INT>=26 && node.isShowingHintText();
                                        boolean empty=showingHint || value.isEmpty() || value.equals(hint)
                                            || value.equalsIgnoreCase("Reply") || value.equalsIgnoreCase("Reply...")
                                            || value.equalsIgnoreCase("Reply…") || value.equalsIgnoreCase("Ask Meta AI...");
                                        item.put("metaAiComposerHasText",!empty);
                                        // Private workflow inspection: verify the exact draft without disclosing editable text.
                                        String identity=(viewId+" "+hintText+" "+contentDesc).toLowerCase(Locale.ROOT);
                                        if (!empty && !node.isPassword() && !identity.contains("search")) {
                                            MetaAiMessageReadback readback=MetaAiMessageReadback.capture(node.getText(),null);
                                            if (readback!=null) readback.writeTo(item);
                                        }
                                    }
                                }
                                if (!contentDesc.isEmpty()) {
                                    item.put("contentDesc", contentDesc);
                                }
                                if (!visibleText.isEmpty()) {
                                    item.put("text", visibleText);
                                }
                                if (!hintText.isEmpty()) {
                                    item.put("hintText", hintText);
                                }
                                elements.put(item);
                            } catch (JSONException ignored) {
                            }
                        }

                        int childCount = node.getChildCount();
                        for (int i = 0; i < childCount; i++) {
                            AccessibilityNodeInfo child = node.getChild(i);
                            if (child != null) {
                                queue.add(child);
                            }
                        }
                    }
                } finally {
                    if (node != root) {
                        safeRecycle(node);
                    }
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != root) {
                    safeRecycle(remaining);
                }
            }
            safeRecycle(root);
        }

        Log.i(TAG, "Inspected UI structure count=" + elements.length());
        return ActionResult.successWithElements(
            "Inspected " + elements.length() + " non-sensitive visible UI elements.",
            pkg,
            elements
        );
    }

    private static final class CaptureTraversalState {
        final int screenWidth;
        final int screenHeight;
        final List<ChatGptResponseExtractor.ResponseSegment> segments = new ArrayList<>();
        int totalChars = 0;
        int composerTopY = 0;
        int nextContainerId = 0;

        CaptureTraversalState(int screenWidth, int screenHeight) {
            this.screenWidth = screenWidth;
            this.screenHeight = screenHeight;
        }
    }

    private ActionResult performReadApprovedResponseText(String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        Rect rootBounds = new Rect();
        root.getBoundsInScreen(rootBounds);
        int screenWidth = rootBounds.right > 0
            ? Math.max(rootBounds.right, rootBounds.width())
            : (rootBounds.width() > 0 ? rootBounds.width() : 1080);
        int screenHeight = rootBounds.bottom > 0
            ? Math.max(rootBounds.bottom, rootBounds.height())
            : (rootBounds.height() > 0 ? rootBounds.height() : 1920);

        CaptureTraversalState state = new CaptureTraversalState(screenWidth, screenHeight);
        try {
            traverseCaptureTree(root, state, false, false, -1, null, "", 0);
        } finally {
            safeRecycle(root);
        }

        // The dashboard's manual Capture Response action must use the exact prompt
        // JARVIS last submitted. Without this context a user bubble can be mistaken
        // for an assistant answer when both share a Compose/LazyColumn container.
        String submittedPrompt = "";
        if (PKG_CHATGPT.equals(pkg)) {
            submittedPrompt = getSharedPreferences(
                PREFS_CHATGPT_CAPTURE_CONTEXT,
                Context.MODE_PRIVATE
            ).getString(KEY_LAST_SUBMITTED_CHATGPT_PROMPT, "");
        }
        ChatGptResponseExtractor.ExtractionResult extracted =
            ChatGptResponseExtractor.extractAssistantResponse(
                state.segments,
                "",
                submittedPrompt,
                screenWidth,
                screenHeight,
                state.composerTopY
            );
        Log.i(
            TAG,
            "Captured approved response rawSegments=" + state.segments.size()
                + " keptLines=" + extracted.keptSegments
                + " pending=" + extracted.pendingOnly
                + " userOnly=" + extracted.userPromptOnly
        );

        String cleanAssistantText = extracted.assistantText != null
            ? extracted.assistantText.trim()
            : "";
        if (cleanAssistantText.isEmpty() || ChatGptResponseExtractor.isOnlyUiChrome(cleanAssistantText)) {
            String emptyDetail;
            if (extracted.pendingOnly) {
                emptyDetail = "ChatGPT अभी जवाब तैयार कर रहा है (Thinking...); पूरा जवाब आने पर फिर Capture Response दबाएँ।";
            } else if (extracted.userPromptOnly) {
                emptyDetail = "स्क्रीन पर केवल आपका भेजा गया prompt या UI टेक्स्ट मिला; ChatGPT का assistant जवाब खाली है।";
            } else if (extracted.limitOrErrorBannerOnly) {
                emptyDetail = "ChatGPT स्क्रीन पर केवल limit/error banner (जैसे Context window full) मिला, वास्तविक assistant उत्तर नहीं मिला।";
            } else {
                emptyDetail = "केवल UI chrome / action buttons / banners मिले; ChatGPT का वास्तविक assistant जवाब नहीं मिला।";
            }
            if (PKG_CHATGPT.equals(pkg) && !extracted.pendingOnly && !extracted.limitOrErrorBannerOnly) {
                ActionResult copied = tryCopyLatestChatGptResponse();
                if (copied != null) return copied;
            }
            return ActionResult.errorWithCaptureMeta(
                ResultCode.EMPTY_RESPONSE,
                emptyDetail,
                pkg,
                state.segments,
                screenWidth,
                screenHeight,
                state.composerTopY,
                extracted.pendingOnly,
                extracted.userPromptOnly
            );
        }

        if (PKG_CHATGPT.equals(pkg) && !extracted.pendingOnly && !extracted.limitOrErrorBannerOnly
            && ChatGptClipboardCapture.shouldTryFullCopy(cleanAssistantText)) {
            ActionResult copied = tryCopyLatestChatGptResponse();
            if (copied != null && copied.ok) return copied;
        }
        return ActionResult.successWithCapturedResponse(
            "Captured " + extracted.keptSegments + " assistant response lines from "
                + state.segments.size() + " visible nodes.",
            pkg,
            extracted.assistantText,
            state.segments,
            screenWidth,
            screenHeight,
            state.composerTopY,
            extracted.pendingOnly,
            extracted.userPromptOnly
        );
    }

    /** Only the full assistant action row is eligible; never read arbitrary clipboard contents. */
    private ActionResult tryCopyLatestChatGptResponse() {
        if (Build.VERSION.SDK_INT < 26 || isAutomationOperationCancelled()) return null;
        ActionResult inspection = performInspectVisibleElements("chatgpt");
        if (!inspection.ok) return null;
        AutomationDriver.UiElementInfo copy = ChatGptClipboardCapture.latestCopy(
            AccessibilityAutomationDriver.toElementsList(inspection.elements));
        if (copy == null) return null;

        WindowValidation window = validateActiveTargetWindow("chatgpt");
        if (!window.ok) {
            safeRecycle(window.root);
            return null;
        }
        long started = System.currentTimeMillis();
        boolean clicked = false;
        ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
        nodes.add(window.root);
        try {
            while (!nodes.isEmpty() && !isAutomationOperationCancelled()) {
                AccessibilityNodeInfo node = nodes.poll();
                try {
                    if (isSensitiveNode(node) || !node.isVisibleToUser()) continue;
                    Rect bounds = new Rect();
                    node.getBoundsInScreen(bounds);
                    String label = safeString(node.getContentDescription());
                    if (label.isEmpty()) label = safeString(node.getText());
                    if (bounds.left == copy.left && bounds.top == copy.top
                        && bounds.right == copy.right && bounds.bottom == copy.bottom
                        && label.trim().equalsIgnoreCase(ChatGptClipboardCapture.label(copy))) {
                        started = System.currentTimeMillis();
                        clicked = clickNodeOrClickableParent(window.root, node, PKG_CHATGPT,
                            "latest_assistant_copy").ok;
                        break;
                    }
                    for (int i = 0; i < node.getChildCount(); i++) {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) nodes.add(child);
                    }
                } finally {
                    if (node != window.root) safeRecycle(node);
                }
            }
        } finally {
            while (!nodes.isEmpty()) safeRecycle(nodes.poll());
            safeRecycle(window.root);
        }
        if (!clicked || isAutomationOperationCancelled()) return null;
        String copied = ChatGptClipboardActivity.readAfterCopy(this, started).trim();
        if (isAutomationOperationCancelled()) return automationCancelledResult(PKG_CHATGPT);
        if (copied.isEmpty() || ChatGptResponseExtractor.isOnlyUiChrome(copied)) {
            return ActionResult.error(ResultCode.EMPTY_RESPONSE,
                "ChatGPT Copy was clicked but no fresh clipboard text was available. Keep ChatGPT open and retry.",
                PKG_CHATGPT);
        }
        return ActionResult.successWithCapturedText(
            ChatGptClipboardCapture.SOURCE + " captured complete copied message.", PKG_CHATGPT, copied);
    }

    private static final class TraversalCaptureResult {
        boolean anyEmitted = false;
        boolean anyNonChromeEmitted = false;
    }

    private TraversalCaptureResult traverseCaptureTree(
        AccessibilityNodeInfo node,
        CaptureTraversalState state,
        boolean insideScrollable,
        boolean insideClickableControl,
        int activeContainerId,
        Rect activeContainerBounds,
        String ancestorText,
        int depth
    ) {
        TraversalCaptureResult res = new TraversalCaptureResult();
        if (node == null
            || depth > 96
            || state.segments.size() >= MAX_CAPTURED_NODES
            || state.totalChars >= MAX_CAPTURED_CHARS) {
            return res;
        }
        if (isSensitiveNode(node) || !node.isVisibleToUser()) {
            return res;
        }

        String viewId = safeString(node.getViewIdResourceName());
        String className = safeString(node.getClassName());
        int childCount = node.getChildCount();
        boolean editable = node.isEditable();
        if (editable) {
            Rect editBounds = new Rect();
            node.getBoundsInScreen(editBounds);
            if (editBounds.width() > 0 && editBounds.height() > 0
                && editBounds.top > state.screenHeight * 0.45f
                && editBounds.bottom <= state.screenHeight + 120
                && (state.composerTopY <= 0 || editBounds.top < state.composerTopY)) {
                state.composerTopY = editBounds.top;
            }
            if (childCount == 0 || className.contains("EditText")) {
                return res;
            }
        }

        boolean clickable = node.isClickable();
        Rect nodeBounds = new Rect();
        node.getBoundsInScreen(nodeBounds);

        boolean hasCollectionInfo = node.getCollectionInfo() != null;
        boolean hasCollectionItemInfo = node.getCollectionItemInfo() != null;
        boolean isViewportTurnContainer = isViewportTurnContainerCandidate(
            insideScrollable,
            activeContainerId,
            childCount,
            depth,
            nodeBounds.width(),
            nodeBounds.height(),
            state.screenWidth,
            state.screenHeight
        );

        boolean isScrollContainer = node.isScrollable()
            || isConversationContainerClass(className)
            || hasCollectionInfo
            || isViewportTurnContainer;
        boolean scrollableHere = insideScrollable || isScrollContainer || hasCollectionItemInfo;

        boolean isControlWrapper = clickable
            && !isScrollContainer
            && !hasCollectionItemInfo
            && childCount <= 4
            && nodeBounds.height() > 0
            && nodeBounds.height() < state.screenHeight * 0.25f;
        boolean clickableControlHere = insideClickableControl || isControlWrapper;

        int effectiveContainerId = activeContainerId;
        Rect effectiveContainerBounds = activeContainerBounds;
        if (hasCollectionItemInfo && activeContainerId < 0) {
            effectiveContainerId = state.nextContainerId++;
            effectiveContainerBounds = nodeBounds;
        }

        boolean emittedHere = false;
        boolean emittedNonChromeHere = false;
        CharSequence rawText = editable ? null : node.getText();
        String textStr = rawText != null ? rawText.toString().trim() : "";
        if (!textStr.isEmpty() && !textStr.equals(ancestorText)) {
            appendCapturedSegment(
                state,
                node,
                textStr,
                viewId,
                className,
                clickable,
                scrollableHere,
                effectiveContainerId,
                effectiveContainerBounds,
                false,
                insideClickableControl
            );
            emittedHere = true;
            if (!ChatGptResponseExtractor.isUiChromeText(textStr, clickable || insideClickableControl)
                && !ChatGptResponseExtractor.isPendingPlaceholder(textStr)) {
                emittedNonChromeHere = true;
            }
        }

        boolean assignChildrenAsContainers = scrollableHere && effectiveContainerId < 0 && childCount > 1;
        String nextAncestor = !textStr.isEmpty() ? textStr : ancestorText;
        boolean anyChildEmitted = false;
        boolean anyChildNonChromeEmitted = false;

        for (int i = 0; i < childCount; i++) {
            if (state.segments.size() >= MAX_CAPTURED_NODES
                || state.totalChars >= MAX_CAPTURED_CHARS) {
                break;
            }
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) {
                continue;
            }
            try {
                int childContainerId = effectiveContainerId;
                Rect childContainerBounds = effectiveContainerBounds;
                if (assignChildrenAsContainers) {
                    Rect candidateBounds = new Rect();
                    child.getBoundsInScreen(candidateBounds);
                    boolean childHasCollectionItemInfo = child.getCollectionItemInfo() != null;
                    String childClassName = safeString(child.getClassName());
                    boolean isFullListWrapper = isFullListWrapperCandidate(
                        childHasCollectionItemInfo,
                        child.isScrollable(),
                        child.getCollectionInfo() != null,
                        childClassName,
                        childCount,
                        child.getChildCount(),
                        candidateBounds.width(),
                        candidateBounds.height(),
                        state.screenWidth,
                        state.screenHeight
                    );
                    if (!isFullListWrapper) {
                        childContainerId = state.nextContainerId++;
                        childContainerBounds = candidateBounds;
                    }
                }
                TraversalCaptureResult childResult = traverseCaptureTree(
                    child,
                    state,
                    scrollableHere,
                    clickableControlHere,
                    childContainerId,
                    childContainerBounds,
                    nextAncestor,
                    depth + 1
                );
                if (childResult.anyEmitted) {
                    anyChildEmitted = true;
                }
                if (childResult.anyNonChromeEmitted) {
                    anyChildNonChromeEmitted = true;
                }
            } finally {
                safeRecycle(child);
            }
        }

        if (!editable
            && !emittedHere
            && !anyChildNonChromeEmitted
            && state.segments.size() < MAX_CAPTURED_NODES
            && state.totalChars < MAX_CAPTURED_CHARS) {
            CharSequence desc = node.getContentDescription();
            String descStr = desc != null ? desc.toString().trim() : "";
            if (!descStr.isEmpty() && !descStr.equals(ancestorText)) {
                boolean allowDesc = (!clickable && !insideClickableControl && descStr.length() >= 2)
                    || (scrollableHere && descStr.length() >= 4)
                    || descStr.length() >= 24
                    || ChatGptResponseExtractor.isKnownUiChromeLabel(descStr);
                if (allowDesc) {
                    appendCapturedSegment(
                        state,
                        node,
                        descStr,
                        viewId,
                        className,
                        clickable,
                        scrollableHere,
                        effectiveContainerId,
                        effectiveContainerBounds,
                        true,
                        insideClickableControl
                    );
                    emittedHere = true;
                    if (!ChatGptResponseExtractor.isUiChromeText(descStr, clickable || insideClickableControl)
                        && !ChatGptResponseExtractor.isPendingPlaceholder(descStr)) {
                        emittedNonChromeHere = true;
                    }
                }
            }
        }

        res.anyEmitted = emittedHere || anyChildEmitted;
        res.anyNonChromeEmitted = emittedNonChromeHere || anyChildNonChromeEmitted;
        return res;
    }

    private static void appendCapturedSegment(
        CaptureTraversalState state,
        AccessibilityNodeInfo node,
        String rawValue,
        String viewId,
        String className,
        boolean clickable,
        boolean insideScrollable,
        int containerId,
        Rect containerBounds,
        boolean fromContentDesc,
        boolean insideClickableControl
    ) {
        int remainingBudget = MAX_CAPTURED_CHARS - state.totalChars;
        if (remainingBudget <= 0) {
            return;
        }
        String textStr = rawValue.length() > remainingBudget
            ? rawValue.substring(0, remainingBudget)
            : rawValue;
        if (textStr.isEmpty()) {
            return;
        }
        Rect nodeBounds = new Rect();
        node.getBoundsInScreen(nodeBounds);
        int cLeft = containerBounds != null ? containerBounds.left : 0;
        int cTop = containerBounds != null ? containerBounds.top : 0;
        int cRight = containerBounds != null ? containerBounds.right : 0;
        int cBottom = containerBounds != null ? containerBounds.bottom : 0;
        state.segments.add(new ChatGptResponseExtractor.ResponseSegment(
            textStr,
            viewId,
            className,
            nodeBounds.left,
            nodeBounds.top,
            nodeBounds.right,
            nodeBounds.bottom,
            clickable,
            insideScrollable,
            containerId,
            cLeft,
            cTop,
            cRight,
            cBottom,
            fromContentDesc,
            insideClickableControl
        ));
        state.totalChars += textStr.length();
    }

    private static boolean isConversationContainerClass(String className) {
        return className.contains("RecyclerView")
            || className.contains("WebView")
            || className.contains("ScrollView")
            || className.contains("ListView");
    }

    static boolean isViewportTurnContainerCandidate(
        boolean insideScrollable,
        int activeContainerId,
        int childCount,
        int depth,
        int width,
        int height,
        int screenWidth,
        int screenHeight
    ) {
        return !insideScrollable
            && activeContainerId < 0
            && childCount >= 2
            && depth >= 2
            && width >= screenWidth * 0.85f
            && height >= screenHeight * 0.35f;
    }

    static boolean isFullListWrapperCandidate(
        boolean childHasCollectionItemInfo,
        boolean childScrollable,
        boolean childHasCollectionInfo,
        String childClassName,
        int parentChildCount,
        int childChildCount,
        int width,
        int height,
        int screenWidth,
        int screenHeight
    ) {
        String safeClass = childClassName != null ? childClassName : "";
        boolean isChildScrollWrapper = childScrollable
            || childHasCollectionInfo
            || isConversationContainerClass(safeClass);
        return isChildScrollWrapper
            || (!childHasCollectionItemInfo
                && parentChildCount <= 3
                && childChildCount >= 2
                && width >= screenWidth * 0.85f
                && height >= screenHeight * 0.58f);
    }

    private ActionResult performClickElement(
        String viewId,
        String contentDesc,
        String text,
        String targetApp
    ) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        NodeLookupResult lookup = null;

        try {
            lookup = findNodeByPriority(root, viewId, contentDesc, text, false);
            if (lookup.securityRejected) {
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password or sensitive input elements cannot be accessed.",
                    pkg
                );
            }
            if (lookup.node == null) {
                return ActionResult.error(
                    ResultCode.ELEMENT_NOT_FOUND,
                    "Matching UI element was not found on the current screen.",
                    pkg
                );
            }
            return clickNodeOrClickableParent(root, lookup.node, pkg, lookup.matchedBy);
        } finally {
            if (lookup != null && lookup.node != null && lookup.node != root) {
                safeRecycle(lookup.node);
            }
            safeRecycle(root);
        }
    }

    private ActionResult clickNodeOrClickableParent(
        AccessibilityNodeInfo root,
        AccessibilityNodeInfo matchedNode,
        String pkg,
        String matchedBy
    ) {
        AccessibilityNodeInfo current = matchedNode;
        for (int depth = 0; depth <= MAX_PARENT_TRAVERSAL_DEPTH && current != null; depth++) {
            if (isAutomationOperationCancelled()) {
                return automationCancelledResult(pkg);
            }
            if (isSensitiveNode(current)) {
                if (current != root && current != matchedNode) {
                    safeRecycle(current);
                }
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password or sensitive elements cannot be clicked.",
                    pkg
                );
            }
            if (current.isClickable() && current.isEnabled() && current.isVisibleToUser()) {
                if (isAutomationOperationCancelled()) {
                    return automationCancelledResult(pkg);
                }
                Rect clickBounds = new Rect();
                current.getBoundsInScreen(clickBounds);
                if (!clickBounds.isEmpty()) {
                    showClickIndicator(clickBounds.exactCenterX(), clickBounds.exactCenterY());
                }
                if (isAutomationOperationCancelled()) {
                    return automationCancelledResult(pkg);
                }
                boolean clicked = current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (current != root && current != matchedNode) {
                    safeRecycle(current);
                }
                if (clicked) {
                    Log.i(TAG, "Click succeeded matchedBy=" + matchedBy);
                    return ActionResult.success("Element clicked successfully.", pkg, matchedBy);
                }
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Element was found but click action failed.",
                    pkg
                );
            }

            AccessibilityNodeInfo parent = current.getParent();
            if (current != root && current != matchedNode) {
                safeRecycle(current);
            }
            current = parent;
        }

        if (current != null && current != root && current != matchedNode) {
            safeRecycle(current);
        }
        return ActionResult.error(
            ResultCode.ACTION_FAILED,
            "Element was found but no enabled clickable container was available.",
            pkg
        );
    }

    private ActionResult performSetText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetApp
    ) {
        if (inputText == null || inputText.trim().isEmpty()
            || ChatGptStepAutomation.isStatusPlaceholder(inputText)
            || ChatGptStepAutomation.isGenericConversationalReply(inputText)) {
            return ActionResult.error(
                ResultCode.ACTION_FAILED,
                "Refused to type empty, status-placeholder, or generic conversational text.",
                ""
            );
        }

        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        NodeLookupResult lookup = null;
        AccessibilityNodeInfo editableNode = null;

        try {
            lookup = findNodeByPriority(root, viewId, contentDesc, text, true);
            if (PKG_GOOGLE_FLOW.equals(pkg) && !lookup.securityRejected && lookup.node == null) {
                AccessibilityNodeInfo focused = findSafeFocusedFlowEditable(root);
                if (focused != null) lookup = NodeLookupResult.found(focused, "flow_focused_editable");
            }
            if (lookup.securityRejected) {
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password or sensitive fields cannot be modified.",
                    pkg
                );
            }
            if (lookup.node == null) {
                return ActionResult.error(
                    ResultCode.ELEMENT_NOT_FOUND,
                    "Target input field was not found on screen.",
                    pkg
                );
            }

            editableNode = resolveEditableNode(root, lookup.node);
            if (editableNode == null) {
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Matched element is not an editable text field.",
                    pkg
                );
            }
            if (isSensitiveNode(editableNode)) {
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password or sensitive fields cannot be modified.",
                    pkg
                );
            }
            if (!editableNode.isEnabled()) {
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Target input field is currently disabled.",
                    pkg
                );
            }

            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            if (editableNode.isClickable() && !editableNode.isFocused()) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            if (editableNode.isFocusable() && !editableNode.isFocused()) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }
            sleepQuietly(80L);
            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            if (!editableNode.refresh() && PKG_GOOGLE_FLOW.equals(pkg)) {
                AccessibilityNodeInfo refreshed = findCurrentFocusedFlowEditable();
                if (refreshed != null) {
                    if (editableNode != root && editableNode != lookup.node) safeRecycle(editableNode);
                    editableNode = refreshed;
                }
            }

            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            Bundle args = new Bundle();
            args.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                inputText
            );
            boolean setPerformed = editableNode.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                args
            );
            if (!setPerformed) {
                if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
                editableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                sleepQuietly(120L);
                if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
                editableNode.refresh();
                setPerformed = editableNode.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    args
                );
            }

            if (!setPerformed) {
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Text input action was rejected by the target field.",
                    pkg
                );
            }

            TextVerificationOutcome verification = new TextVerificationOutcome(false, "mismatch");
            long[] retryDelays = {0L, 120L, 180L, 260L};
            for (long delayMs : retryDelays) {
                if (delayMs > 0L) {
                    sleepQuietly(delayMs);
                }
                editableNode.refresh();
                boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && editableNode.isShowingHintText();
                CharSequence actualText = editableNode.getText();
                verification = verifyEnteredText(inputText, actualText, showingHint);
                if (!verification.verified) {
                    // Android 16 Jetpack Compose may replace the AccessibilityNodeInfo after input.
                    AccessibilityNodeInfo freshRoot = getRootInActiveWindow();
                    if (freshRoot != null) {
                        try {
                            AccessibilityNodeInfo focused = freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                            if (focused != null) {
                                try {
                                    if (!isSensitiveNode(focused) && focused.isEditable()) {
                                        boolean fHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                                            && focused.isShowingHintText();
                                        TextVerificationOutcome freshCheck = verifyEnteredText(
                                            inputText, focused.getText(), fHint
                                        );
                                        if (freshCheck.verified) {
                                            verification = freshCheck;
                                        }
                                    }
                                } finally {
                                    if (focused != freshRoot) safeRecycle(focused);
                                }
                            }
                        } finally {
                            safeRecycle(freshRoot);
                        }
                    }
                }
                if (verification.verified) {
                    break;
                }
            }

            if (!verification.verified) {
                Log.w(TAG, "SetText verification mismatch matchedBy=" + lookup.matchedBy);
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Text action ran, but field content did not verify against entered text.",
                    pkg
                );
            }

            Log.i(
                TAG,
                "SetText verified matchedBy=" + lookup.matchedBy + " mode=" + verification.matchType
            );
            // Save only the prompt actually verified in ChatGPT's composer. The
            // standalone dashboard capture button reads this value to exclude the
            // outgoing user turn and capture only the assistant's subsequent reply.
            if (PKG_CHATGPT.equals(pkg)) {
                rememberVerifiedChatGptEditor(editableNode);
                getSharedPreferences(
                    PREFS_CHATGPT_CAPTURE_CONTEXT,
                    Context.MODE_PRIVATE
                ).edit().putString(KEY_LAST_SUBMITTED_CHATGPT_PROMPT, inputText).apply();
            }
            return ActionResult.success(
                "Text entered and verified (" + verification.matchType + ").",
                pkg,
                lookup.matchedBy
            );
        } finally {
            if (editableNode != null && editableNode != root
                && (lookup == null || editableNode != lookup.node)) {
                safeRecycle(editableNode);
            }
            if (lookup != null && lookup.node != null && lookup.node != root) {
                safeRecycle(lookup.node);
            }
            safeRecycle(root);
        }
    }

    private ActionResult performFocusAndPasteText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetApp
    ) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }
        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        NodeLookupResult lookup = null;
        AccessibilityNodeInfo editableNode = null;
        try {
            // Put exact prompt onto Android clipboard on the main looper.
            final boolean[] clipOk = {false};
            final java.util.concurrent.CountDownLatch clipLatch = new java.util.concurrent.CountDownLatch(1);
            Handler mainHandler = new Handler(Looper.getMainLooper());
            mainHandler.post(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("JARVIS Animation Prompt", inputText));
                        clipOk[0] = true;
                    }
                } catch (RuntimeException e) {
                    Log.w(TAG, "Clipboard copy failed", e);
                } finally {
                    clipLatch.countDown();
                }
            });
            try {
                clipLatch.await(1500L, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return automationCancelledResult(pkg);
            }
            if (!clipOk[0]) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "Could not copy animation prompt to clipboard.", pkg);
            }

            lookup = findNodeByPriority(root, viewId, contentDesc, text, true);
            if (lookup.securityRejected) {
                return ActionResult.error(ResultCode.SECURITY_REJECTED, "Sensitive field rejected.", pkg);
            }
            if (lookup.node == null) {
                AccessibilityNodeInfo focused = PKG_GOOGLE_FLOW.equals(pkg)
                    ? findSafeFocusedFlowEditable(root) : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused != null && !isSensitiveNode(focused) && focused.isEditable()) {
                    editableNode = focused;
                } else {
                    if (focused != null && focused != root) safeRecycle(focused);
                    return ActionResult.error(ResultCode.ELEMENT_NOT_FOUND, "Target input field not found for paste.", pkg);
                }
            } else {
                editableNode = resolveEditableNode(root, lookup.node);
            }
            if (editableNode == null || isSensitiveNode(editableNode) || !editableNode.isEnabled()) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "Editable field unavailable for paste.", pkg);
            }

            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            if (editableNode.isClickable() && !editableNode.isFocused()) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            if (editableNode.isFocusable() && !editableNode.isFocused()) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }
            sleepQuietly(120L);
            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            if (!editableNode.refresh() && PKG_GOOGLE_FLOW.equals(pkg)) {
                AccessibilityNodeInfo refreshed = findCurrentFocusedFlowEditable();
                if (refreshed != null) {
                    if (editableNode != root && editableNode != lookup.node) safeRecycle(editableNode);
                    editableNode = refreshed;
                }
            }

            // Check existing text first. A retry must never erase a correctly entered prompt.
            boolean showingHintBefore = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && editableNode.isShowingHintText();
            CharSequence existingSeq = editableNode.getText();
            String existingStr = (!showingHintBefore && existingSeq != null) ? existingSeq.toString() : "";
            if (PKG_GOOGLE_FLOW.equals(pkg) && verifyEnteredText(inputText, existingSeq, showingHintBefore).verified) {
                return ActionResult.success("Prompt already verified; preserved existing text.", pkg, "already_verified");
            }
            if (!existingStr.isEmpty() && !UiCheckHelper.isFlowPromptPlaceholderText(existingStr, "")) {
                // In Flow, replace atomically instead of clearing first and risking a rejected paste.
                if (PKG_GOOGLE_FLOW.equals(pkg)) {
                    Bundle replaceArgs = new Bundle();
                    replaceArgs.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, inputText);
                    if (!editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, replaceArgs)) {
                        return ActionResult.error(ResultCode.ACTION_FAILED,
                            "Flow rejected atomic prompt replacement; existing text retained.", pkg);
                    }
                    return ActionResult.success("Flow atomic replacement submitted for fresh verification.", pkg, "atomic_replace");
                }
                Bundle clearArgs = new Bundle();
                clearArgs.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                if (!editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)) {
                    Bundle selArgs = new Bundle();
                    selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                    selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existingStr.length());
                    editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs);
                }
                sleepQuietly(80L);
                editableNode.refresh();
            }

            if (isAutomationOperationCancelled()) return automationCancelledResult(pkg);
            boolean pasted = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            if (!pasted) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                sleepQuietly(150L);
                editableNode.refresh();
                pasted = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
            if (!pasted) {
                return ActionResult.error(ResultCode.ACTION_FAILED, "ACTION_PASTE rejected by target field.", pkg);
            }

            TextVerificationOutcome verification = new TextVerificationOutcome(false, "mismatch");
            long[] retryDelays = {60L, 140L, 220L, 300L};
            for (long delayMs : retryDelays) {
                sleepQuietly(delayMs);
                editableNode.refresh();
                boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && editableNode.isShowingHintText();
                verification = verifyEnteredText(inputText, editableNode.getText(), showingHint);
                if (!verification.verified) {
                    AccessibilityNodeInfo freshRoot = getRootInActiveWindow();
                    if (freshRoot != null) {
                        try {
                            AccessibilityNodeInfo focused = freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                            if (focused != null) {
                                try {
                                    if (!isSensitiveNode(focused) && focused.isEditable()) {
                                        boolean fHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                                            && focused.isShowingHintText();
                                        TextVerificationOutcome freshCheck = verifyEnteredText(
                                            inputText, focused.getText(), fHint
                                        );
                                        if (freshCheck.verified) verification = freshCheck;
                                    }
                                } finally {
                                    if (focused != freshRoot) safeRecycle(focused);
                                }
                            }
                        } finally {
                            safeRecycle(freshRoot);
                        }
                    }
                }
                if (verification.verified) break;
            }
            if (!verification.verified) {
                return ActionResult.error(ResultCode.ACTION_FAILED,
                    "Clipboard paste ran, but field content did not verify against full prompt.", pkg);
            }
            return ActionResult.success("Text pasted and verified (" + verification.matchType + ").",
                pkg, "clipboard_paste");
        } finally {
            if (editableNode != null && editableNode != root
                && (lookup == null || editableNode != lookup.node)) {
                safeRecycle(editableNode);
            }
            if (lookup != null && lookup.node != null && lookup.node != root) {
                safeRecycle(lookup.node);
            }
            safeRecycle(root);
        }
    }

    /** Flow-only safe fallback after Jetpack Compose replaces a focused virtual node. */
    private AccessibilityNodeInfo findSafeFocusedFlowEditable(AccessibilityNodeInfo root) {
        if (root == null) return null;
        AccessibilityNodeInfo node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (node == null) return null;
        String id = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName();
        String hint = Build.VERSION.SDK_INT >= 26 && node.getHintText() != null ? node.getHintText().toString() : "";
        String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        String identity = (id + " " + hint + " " + desc).toLowerCase(Locale.ROOT);
        if (node.isEditable() && node.isEnabled() && node.isVisibleToUser() && !isSensitiveNode(node)
            && PKG_GOOGLE_FLOW.contentEquals(node.getPackageName() == null ? "" : node.getPackageName())
            && !identity.contains("search") && !identity.contains("password")) return node;
        if (node != root) safeRecycle(node);
        return null;
    }

    private AccessibilityNodeInfo findCurrentFocusedFlowEditable() {
        WindowValidation current = validateActiveTargetWindow("google_flow");
        if (!current.ok) { safeRecycle(current.root); return null; }
        AccessibilityNodeInfo node = findSafeFocusedFlowEditable(current.root);
        if (node != current.root) safeRecycle(current.root);
        return node;
    }

    static TextVerificationOutcome verifyEnteredText(
        String expectedText,
        CharSequence actualText,
        boolean showingHintText
    ) {
        if (expectedText == null) {
            return new TextVerificationOutcome(false, "invalid");
        }
        String rawActual = (!showingHintText && actualText != null) ? actualText.toString() : "";
        String actual = UiCheckHelper.isFlowPromptPlaceholderText(rawActual, "") ? "" : rawActual;
        if (expectedText.isEmpty()) {
            return new TextVerificationOutcome(actual.isEmpty(), actual.isEmpty() ? "cleared" : "mismatch");
        }
        if (expectedText.equals(actual)) {
            return new TextVerificationOutcome(true, "exact");
        }
        String normExpected = expectedText.replace("\r\n", "\n");
        String normActual = actual.replace("\r\n", "\n");
        if (normExpected.equals(normActual)) {
            return new TextVerificationOutcome(true, "normalized_eol");
        }
        if (!normExpected.trim().isEmpty() && normExpected.trim().equals(normActual.trim())) {
            return new TextVerificationOutcome(true, "trimmed");
        }
        String collapsedExpected = normExpected.trim().replaceAll("\\s+", " ");
        String collapsedActual = normActual.trim().replaceAll("\\s+", " ");
        if (!collapsedExpected.isEmpty() && collapsedExpected.equals(collapsedActual)) {
            return new TextVerificationOutcome(true, "normalized_whitespace");
        }
        return new TextVerificationOutcome(false, "mismatch");
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static boolean isSensitiveNode(AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (node.isPassword()) {
            return true;
        }
        return isPasswordInputType(node.getInputType());
    }

    static boolean isPasswordInputType(int inputType) {
        if (inputType == 0) {
            return false;
        }
        int inputClass = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        if (inputClass == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        }
        if (inputClass == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        }
        return false;
    }

    private AccessibilityNodeInfo resolveEditableNode(
        AccessibilityNodeInfo root,
        AccessibilityNodeInfo matched
    ) {
        if (matched == null) {
            return null;
        }
        if (matched.isEditable()) {
            return matched;
        }
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(matched);
        AccessibilityNodeInfo found = null;
        try {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo current = queue.poll();
                if (current == null) {
                    continue;
                }
                if (current != matched && current.isVisibleToUser()
                    && !isSensitiveNode(current) && current.isEditable()) {
                    found = current;
                    break;
                }
                if (!isSensitiveNode(current)) {
                    int childCount = current.getChildCount();
                    for (int i = 0; i < childCount; i++) {
                        AccessibilityNodeInfo child = current.getChild(i);
                        if (child != null) {
                            queue.add(child);
                        }
                    }
                }
                if (current != root && current != matched) {
                    safeRecycle(current);
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != root && remaining != matched && remaining != found) {
                    safeRecycle(remaining);
                }
            }
        }
        if (found != null) {
            return found;
        }
        // Compose fallback: a non-editable placeholder TextView ("What do you want to make?") may be a
        // sibling inside the composer container, or the editable input may be nested in its parent.
        AccessibilityNodeInfo parent = matched.getParent();
        for (int depth = 0; depth < 2 && parent != null; depth++) {
            AccessibilityNodeInfo nextParent = null;
            boolean keepParent = false;
            try {
                if (!isSensitiveNode(parent) && parent.isEditable() && parent.isVisibleToUser()) {
                    keepParent = true;
                    return parent;
                }
                int cc = parent.getChildCount();
                for (int i = 0; i < cc; i++) {
                    AccessibilityNodeInfo sib = parent.getChild(i);
                    if (sib == null) continue;
                    if (!isSensitiveNode(sib) && sib.isEditable() && sib.isVisibleToUser()) {
                        return sib;
                    }
                    if (sib != root && sib != matched) safeRecycle(sib);
                }
                nextParent = parent.getParent();
            } finally {
                if (!keepParent && parent != root && parent != matched) safeRecycle(parent);
            }
            parent = nextParent;
        }
        if (root != null) {
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused != null) {
                if (!isSensitiveNode(focused) && focused.isEditable() && focused.isVisibleToUser()) {
                    return focused;
                }
                if (focused != root && focused != matched) safeRecycle(focused);
            }
        }
        return null;
    }

    private static boolean hasAccessibilityAction(AccessibilityNodeInfo node, int actionId) {
        if (node == null) {
            return false;
        }
        List<AccessibilityNodeInfo.AccessibilityAction> actions = node.getActionList();
        if (actions == null) {
            return false;
        }
        for (AccessibilityNodeInfo.AccessibilityAction action : actions) {
            if (action != null && action.getId() == actionId) {
                return true;
            }
        }
        return false;
    }

    private ActionResult performScroll(String direction, String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
        if (isAutomationOperationCancelled()) {
            safeRecycle(root);
            return automationCancelledResult(pkg);
        }
        int action = "backward".equals(direction)
            ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        try {
            queue.add(root);
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.poll();
                if (node == null) {
                    continue;
                }
                try {
                    if (node.isVisibleToUser() && node.isEnabled() && node.isScrollable()) {
                        if (node.performAction(action)) {
                            Log.i(TAG, "Scroll succeeded direction=" + direction);
                            return ActionResult.success(
                                "Scrolled " + direction + " successfully.",
                                pkg,
                                "scrollable"
                            );
                        }
                    }
                    int childCount = node.getChildCount();
                    for (int i = 0; i < childCount; i++) {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) {
                            queue.add(child);
                        }
                    }
                } finally {
                    if (node != root) {
                        safeRecycle(node);
                    }
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != root) {
                    safeRecycle(remaining);
                }
            }
            safeRecycle(root);
        }

        return ActionResult.error(
            ResultCode.ELEMENT_NOT_FOUND,
            "No scrollable container was able to scroll " + direction + ".",
            pkg
        );
    }

    private ActionResult performGoBack(String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        String pkg = window.packageName;
        safeRecycle(window.root);
        if (!window.ok) {
            return window.errorResult;
        }

        boolean backed = performGlobalAction(GLOBAL_ACTION_BACK);
        return backed
            ? ActionResult.success("Back navigation performed.", pkg, "global_back")
            : ActionResult.error(ResultCode.ACTION_FAILED, "Global back action failed.", pkg);
    }

    /**
     * Strict element search priority:
     * 1) View ID
     * 2) Content Description
     * 3) Visible Text
     */
    private NodeLookupResult findNodeByPriority(
        AccessibilityNodeInfo root,
        String viewId,
        String contentDesc,
        String text,
        boolean preferEditable
    ) {
        if (!isBlank(viewId)) {
            NodeLookupResult byId = findByViewId(root, viewId.trim());
            if (byId.securityRejected || byId.node != null) {
                return byId;
            }
        }
        if (!isBlank(contentDesc)) {
            NodeLookupResult byDesc = findByTreeAttribute(root, contentDesc.trim(), true, preferEditable);
            if (byDesc.securityRejected || byDesc.node != null) {
                return byDesc;
            }
        }
        if (!isBlank(text)) {
            String trimmedText = text.trim();
            if (preferEditable && SELECTOR_PRIMARY_EDITABLE.equals(trimmedText)) {
                return findPrimaryEditableNode(root);
            }
            NodeLookupResult byText = findByTreeAttribute(root, trimmedText, false, preferEditable);
            if (byText.securityRejected || byText.node != null) {
                return byText;
            }
        }
        if (preferEditable && isBlank(viewId) && isBlank(contentDesc) && isBlank(text)) {
            return findPrimaryEditableNode(root);
        }
        return NodeLookupResult.notFound();
    }

    private NodeLookupResult findPrimaryEditableNode(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo preferredMatch = null;
        AccessibilityNodeInfo nonSearchFallback = null;
        AccessibilityNodeInfo anyEditableFallback = null;
        boolean sawSensitive = false;

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);

        try {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.poll();
                if (node == null) {
                    continue;
                }
                boolean kept = false;
                try {
                    if (isSensitiveNode(node)) {
                        if (node.isEditable()) {
                            sawSensitive = true;
                        }
                    } else if (node.isVisibleToUser()) {
                        if (node.isEditable() && node.isEnabled()) {
                            String meta = buildNodeMetaLower(node);
                            boolean isSearch = meta.contains("search");
                            boolean isPromptHint = meta.contains("what do you want to make")
                                || meta.contains("message")
                                || meta.contains("ask")
                                || meta.contains("prompt")
                                || meta.contains("chat")
                                || meta.contains("describe")
                                || meta.contains("animate")
                                || meta.contains("motion")
                                || meta.contains("imagine");
                            if (!isSearch && isPromptHint && preferredMatch == null) {
                                preferredMatch = node;
                                kept = true;
                            } else if (!isSearch && nonSearchFallback == null) {
                                nonSearchFallback = node;
                                kept = true;
                            } else if (anyEditableFallback == null) {
                                anyEditableFallback = node;
                                kept = true;
                            }
                        }
                        int childCount = node.getChildCount();
                        for (int i = 0; i < childCount; i++) {
                            AccessibilityNodeInfo child = node.getChild(i);
                            if (child != null) {
                                queue.add(child);
                            }
                        }
                    }
                } finally {
                    if (!kept && node != root) {
                        safeRecycle(node);
                    }
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != root
                    && remaining != preferredMatch
                    && remaining != nonSearchFallback
                    && remaining != anyEditableFallback) {
                    safeRecycle(remaining);
                }
            }
        }

        AccessibilityNodeInfo chosen = preferredMatch != null
            ? preferredMatch
            : (nonSearchFallback != null ? nonSearchFallback : anyEditableFallback);

        if (preferredMatch != null && preferredMatch != chosen && preferredMatch != root) {
            safeRecycle(preferredMatch);
        }
        if (nonSearchFallback != null && nonSearchFallback != chosen && nonSearchFallback != root) {
            safeRecycle(nonSearchFallback);
        }
        if (anyEditableFallback != null && anyEditableFallback != chosen && anyEditableFallback != root) {
            safeRecycle(anyEditableFallback);
        }

        if (chosen != null) {
            return NodeLookupResult.found(chosen, "primary_editable");
        }
        return sawSensitive ? NodeLookupResult.securityRejected() : NodeLookupResult.notFound();
    }

    private static String buildNodeMetaLower(AccessibilityNodeInfo node) {
        StringBuilder sb = new StringBuilder();
        if (node.getViewIdResourceName() != null) {
            sb.append(node.getViewIdResourceName()).append(' ');
        }
        if (node.getContentDescription() != null) {
            sb.append(node.getContentDescription()).append(' ');
        }
        if (node.getText() != null) {
            sb.append(node.getText()).append(' ');
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null) {
            sb.append(node.getHintText());
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private NodeLookupResult findByViewId(AccessibilityNodeInfo root, String viewId) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(viewId);
        if (nodes == null || nodes.isEmpty()) {
            return NodeLookupResult.notFound();
        }
        AccessibilityNodeInfo chosen = null;
        boolean sawSensitive = false;
        for (AccessibilityNodeInfo candidate : nodes) {
            if (candidate == null) {
                continue;
            }
            if (isSensitiveNode(candidate)) {
                sawSensitive = true;
                if (candidate != root) {
                    safeRecycle(candidate);
                }
                continue;
            }
            if (chosen == null && candidate.isVisibleToUser()) {
                chosen = candidate;
            } else if (candidate != root) {
                safeRecycle(candidate);
            }
        }
        if (chosen != null) {
            return NodeLookupResult.found(chosen, "view_id");
        }
        return sawSensitive ? NodeLookupResult.securityRejected() : NodeLookupResult.notFound();
    }

    private NodeLookupResult findByTreeAttribute(
        AccessibilityNodeInfo root,
        String query,
        boolean matchContentDesc,
        boolean preferEditable
    ) {
        String effectiveQuery = query;
        if (effectiveQuery.length() > 10 && effectiveQuery.endsWith("...")) {
            effectiveQuery = effectiveQuery.substring(0, effectiveQuery.length() - 3).trim();
        }
        String normalizedQuery = effectiveQuery.toLowerCase(Locale.ROOT);
        AccessibilityNodeInfo exactMatch = null;
        AccessibilityNodeInfo partialMatch = null;
        boolean sawSensitiveMatch = false;

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);

        try {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.poll();
                if (node == null) {
                    continue;
                }

                boolean kept = false;
                try {
                    if (isSensitiveNode(node)) {
                        CharSequence rawValue = matchContentDesc
                            ? node.getContentDescription()
                            : readNodeTextOrHint(node);
                        if (rawValue != null
                            && rawValue.toString().trim().toLowerCase(Locale.ROOT).contains(normalizedQuery)) {
                            sawSensitiveMatch = true;
                        }
                    } else if (node.isVisibleToUser()) {
                        CharSequence rawValue = matchContentDesc
                            ? node.getContentDescription()
                            : readNodeTextOrHint(node);
                        if (rawValue != null) {
                            String candidateStr = rawValue.toString().trim().toLowerCase(Locale.ROOT);
                            boolean isExact = candidateStr.equals(normalizedQuery);
                            boolean isPartial = !isExact && candidateStr.contains(normalizedQuery);

                            if (isExact || isPartial) {
                                if (!preferEditable || node.isEditable() || partialMatch == null) {
                                    if (isExact && (exactMatch == null
                                        || (preferEditable && node.isEditable() && !exactMatch.isEditable()))) {
                                        if (exactMatch != null && exactMatch != root) {
                                            safeRecycle(exactMatch);
                                        }
                                        exactMatch = node;
                                        kept = true;
                                    } else if (isPartial && (partialMatch == null
                                        || (preferEditable && node.isEditable() && !partialMatch.isEditable()))) {
                                        if (partialMatch != null && partialMatch != root) {
                                            safeRecycle(partialMatch);
                                        }
                                        partialMatch = node;
                                        kept = true;
                                    }
                                }
                            }
                        }

                        int childCount = node.getChildCount();
                        for (int i = 0; i < childCount; i++) {
                            AccessibilityNodeInfo child = node.getChild(i);
                            if (child != null) {
                                queue.add(child);
                            }
                        }
                    }
                } finally {
                    if (!kept && node != root) {
                        safeRecycle(node);
                    }
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != root && remaining != exactMatch && remaining != partialMatch) {
                    safeRecycle(remaining);
                }
            }
        }

        String matchedBy = matchContentDesc ? "content_desc" : "text";
        if (exactMatch != null) {
            if (partialMatch != null && partialMatch != root && partialMatch != exactMatch) {
                safeRecycle(partialMatch);
            }
            return NodeLookupResult.found(exactMatch, matchedBy);
        }
        if (partialMatch != null) {
            return NodeLookupResult.found(partialMatch, matchedBy);
        }
        return sawSensitiveMatch ? NodeLookupResult.securityRejected() : NodeLookupResult.notFound();
    }

    private static CharSequence readNodeTextOrHint(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        if (text != null && !text.toString().trim().isEmpty()) {
            return text;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return node.getHintText();
        }
        return text;
    }

    static MatchOutcome selectCandidateByPriority(
        List<NodeCandidate> candidates,
        String viewId,
        String contentDesc,
        String text
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        if (!isBlank(viewId)) {
            String targetId = viewId.trim();
            for (int i = 0; i < candidates.size(); i++) {
                NodeCandidate c = candidates.get(i);
                if (c != null && c.visible && !c.password
                    && c.viewId != null && targetId.equals(c.viewId.trim())) {
                    return new MatchOutcome(i, "view_id");
                }
            }
        }
        if (!isBlank(contentDesc)) {
            int idx = findBestCandidateMatch(candidates, contentDesc.trim(), true);
            if (idx >= 0) {
                return new MatchOutcome(idx, "content_desc");
            }
        }
        if (!isBlank(text)) {
            int idx = findBestCandidateMatch(candidates, text.trim(), false);
            if (idx >= 0) {
                return new MatchOutcome(idx, "text");
            }
        }
        return null;
    }

    private static int findBestCandidateMatch(
        List<NodeCandidate> candidates,
        String query,
        boolean byContentDesc
    ) {
        String normalized = query.toLowerCase(Locale.ROOT);
        int partialIndex = -1;
        for (int i = 0; i < candidates.size(); i++) {
            NodeCandidate c = candidates.get(i);
            if (c == null || !c.visible || c.password) {
                continue;
            }
            String val = byContentDesc ? c.contentDesc : c.text;
            if (val == null) {
                continue;
            }
            String lower = val.trim().toLowerCase(Locale.ROOT);
            if (lower.equals(normalized)) {
                return i;
            }
            if (partialIndex < 0 && lower.contains(normalized)) {
                partialIndex = i;
            }
        }
        return partialIndex;
    }

    static float[] resolveSwipeCoordinates(
        String direction,
        Float startX,
        Float startY,
        Float endX,
        Float endY,
        Rect bounds
    ) {
        if (bounds == null) {
            return null;
        }
        return resolveSwipeCoordinates(
            direction,
            startX,
            startY,
            endX,
            endY,
            bounds.left,
            bounds.top,
            bounds.right,
            bounds.bottom
        );
    }

    static float[] resolveSwipeCoordinates(
        String direction,
        Float startX,
        Float startY,
        Float endX,
        Float endY,
        float left,
        float top,
        float right,
        float bottom
    ) {
        float width = right - left;
        float height = bottom - top;
        if (width <= 0f || height <= 0f) {
            return null;
        }

        if (startX != null && startY != null && endX != null && endY != null) {
            if (!Float.isFinite(startX) || !Float.isFinite(startY)
                || !Float.isFinite(endX) || !Float.isFinite(endY)) {
                return null;
            }
            boolean normalized = startX >= 0f && startX <= 1f
                && startY >= 0f && startY <= 1f
                && endX >= 0f && endX <= 1f
                && endY >= 0f && endY <= 1f;
            float sx = normalized ? left + width * startX : startX;
            float sy = normalized ? top + height * startY : startY;
            float ex = normalized ? left + width * endX : endX;
            float ey = normalized ? top + height * endY : endY;
            if (sx < 0f || sy < 0f || ex < 0f || ey < 0f) {
                return null;
            }
            return new float[]{sx, sy, ex, ey};
        }

        if (isBlank(direction)) {
            return null;
        }
        String dir = direction.trim().toLowerCase(Locale.ROOT);
        float centerX = left + width * 0.5f;
        float centerY = top + height * 0.5f;
        switch (dir) {
            case "up":
                return new float[]{
                    centerX, top + height * 0.78f,
                    centerX, top + height * 0.22f
                };
            case "down":
                return new float[]{
                    centerX, top + height * 0.25f,
                    centerX, top + height * 0.78f
                };
            case "left":
                return new float[]{
                    left + width * 0.82f, centerY,
                    left + width * 0.18f, centerY
                };
            case "right":
                return new float[]{
                    left + width * 0.18f, centerY,
                    left + width * 0.82f, centerY
                };
            default:
                return null;
        }
    }

    static int clampDuration(Integer durationMs) {
        if (durationMs == null) {
            return DEFAULT_SWIPE_DURATION_MS;
        }
        return Math.max(MIN_SWIPE_DURATION_MS, Math.min(MAX_SWIPE_DURATION_MS, durationMs));
    }

    private static String sanitizePreview(CharSequence seq) {
        if (seq == null) {
            return "";
        }
        String str = seq.toString().replace('\n', ' ').trim();
        if (str.length() > MAX_PREVIEW_LENGTH) {
            return str.substring(0, MAX_PREVIEW_LENGTH) + "...";
        }
        return str;
    }

    private static String safeString(CharSequence seq) {
        return seq != null ? seq.toString() : "";
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static void safeRecycle(AccessibilityNodeInfo node) {
        if (node != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                node.recycle();
            } catch (IllegalStateException ignored) {
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.N)
    private static final class Api24Gestures {
        static void dispatchSwipe(
            JarvisAccessibilityService service,
            float startX,
            float startY,
            float endX,
            float endY,
            int durationMs,
            String activePkg,
            long operationEpoch,
            ActionCallback callback
        ) {
            if (operationEpoch != AUTOMATION_EPOCH.get()) {
                clearClickIndicator();
                deliverResult(callback, automationCancelledResult(activePkg));
                return;
            }
            Path path = new Path();
            path.moveTo(startX, startY);
            path.lineTo(endX, endY);

            // Show a visible, non-interactive marker at the exact gesture target.
            if (Math.abs(endX - startX) < 2.0f && Math.abs(endY - startY) < 2.0f) {
                service.showClickIndicator(startX, startY);
            }
            GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, durationMs);
            GestureDescription gesture =
                new GestureDescription.Builder().addStroke(stroke).build();

            boolean dispatched = service.dispatchGesture(
                gesture,
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        if (operationEpoch != AUTOMATION_EPOCH.get()) {
                            clearClickIndicator();
                            deliverResult(callback, automationCancelledResult(activePkg));
                            return;
                        }
                        Log.i(TAG, "Swipe gesture completed");
                        deliverResult(
                            callback,
                            ActionResult.success("Swipe gesture completed.", activePkg, "gesture")
                        );
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        deliverResult(
                            callback,
                            ActionResult.error(
                                ResultCode.ACTION_FAILED,
                                "Swipe gesture was cancelled.",
                                activePkg
                            )
                        );
                    }
                },
                getMainHandler()
            );

            if (!dispatched) {
                deliverResult(
                    callback,
                    ActionResult.error(
                        ResultCode.ACTION_FAILED,
                        "System could not dispatch swipe gesture.",
                        activePkg
                    )
                );
            }
        }
    }

    private static final class ServiceAvailability {
        final boolean ready;
        final JarvisAccessibilityService service;
        final ActionResult errorResult;

        private ServiceAvailability(
            boolean ready,
            JarvisAccessibilityService service,
            ActionResult errorResult
        ) {
            this.ready = ready;
            this.service = service;
            this.errorResult = errorResult;
        }

        static ServiceAvailability ok(JarvisAccessibilityService service) {
            return new ServiceAvailability(true, service, null);
        }

        static ServiceAvailability fail(ActionResult errorResult) {
            return new ServiceAvailability(false, null, errorResult);
        }
    }

    private static final class WindowValidation {
        final boolean ok;
        final AccessibilityNodeInfo root;
        final String packageName;
        final ActionResult errorResult;

        private WindowValidation(
            boolean ok,
            AccessibilityNodeInfo root,
            String packageName,
            ActionResult errorResult
        ) {
            this.ok = ok;
            this.root = root;
            this.packageName = packageName != null ? packageName : "";
            this.errorResult = errorResult;
        }

        static WindowValidation ok(AccessibilityNodeInfo root, String packageName) {
            return new WindowValidation(true, root, packageName, null);
        }

        static WindowValidation fail(AccessibilityNodeInfo root, ActionResult errorResult) {
            return new WindowValidation(false, root, "", errorResult);
        }
    }

    private static final class NodeLookupResult {
        final AccessibilityNodeInfo node;
        final String matchedBy;
        final boolean securityRejected;

        private NodeLookupResult(
            AccessibilityNodeInfo node,
            String matchedBy,
            boolean securityRejected
        ) {
            this.node = node;
            this.matchedBy = matchedBy;
            this.securityRejected = securityRejected;
        }

        static NodeLookupResult found(AccessibilityNodeInfo node, String matchedBy) {
            return new NodeLookupResult(node, matchedBy, false);
        }

        static NodeLookupResult notFound() {
            return new NodeLookupResult(null, "", false);
        }

        static NodeLookupResult securityRejected() {
            return new NodeLookupResult(null, "", true);
        }
    }
}


