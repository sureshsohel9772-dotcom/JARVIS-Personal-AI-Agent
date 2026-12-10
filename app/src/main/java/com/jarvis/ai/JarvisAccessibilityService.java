package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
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
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS Accessibility Service for user-authorized cross-app UI inspection and actions.
 * Runs node inspection and UI actions off the main thread, enforces approved target apps,
 * and never logs private screen text or password fields.
 */
public class JarvisAccessibilityService extends AccessibilityService {

    private static final String TAG = "JARVIS_A11Y";
    private static final int MAX_PARENT_TRAVERSAL_DEPTH = 8;
    private static final int MAX_INSPECTED_NODES = 40;
    private static final int MAX_PREVIEW_LENGTH = 60;
    private static final int MIN_SWIPE_DURATION_MS = 100;
    private static final int MAX_SWIPE_DURATION_MS = 2000;
    private static final int DEFAULT_SWIPE_DURATION_MS = 350;

    public static final String STATUS_CONNECTED = "CONNECTED";
    public static final String STATUS_CONNECTING = "CONNECTING";
    public static final String STATUS_DISCONNECTED = "DISCONNECTED";
    public static final String STATUS_DISABLED = "DISABLED";

    private static final Set<String> APPROVED_TARGET_PACKAGES;
    private static final Map<String, Set<String>> TARGET_ALIAS_PACKAGES;

    static {
        Set<String> approved = new HashSet<>();
        approved.add("com.openai.chatgpt");
        approved.add("com.android.chrome");
        approved.add("com.chrome.beta");
        approved.add("com.google.android.youtube");
        approved.add("com.google.android.googlequicksearchbox");
        approved.add("com.frontrow.vlog");
        approved.add("com.meta.ai");
        approved.add("com.facebook.katana");
        approved.add("com.instagram.android");
        approved.add("com.google.android.gm");
        approved.add("com.google.android.documentsui");
        approved.add("com.android.documentsui");
        APPROVED_TARGET_PACKAGES = Collections.unmodifiableSet(approved);

        Map<String, Set<String>> aliases = new HashMap<>();
        aliases.put("chatgpt", setOf("com.openai.chatgpt", "com.android.chrome", "com.chrome.beta"));
        aliases.put("meta_ai", setOf("com.meta.ai", "com.android.chrome", "com.chrome.beta", "com.facebook.katana"));
        aliases.put("metaai", setOf("com.meta.ai", "com.android.chrome", "com.chrome.beta", "com.facebook.katana"));
        aliases.put("google_flow", setOf("com.android.chrome", "com.chrome.beta"));
        aliases.put("flow", setOf("com.android.chrome", "com.chrome.beta"));
        aliases.put("vn_editor", setOf("com.frontrow.vlog", "com.google.android.documentsui", "com.android.documentsui"));
        aliases.put("vn", setOf("com.frontrow.vlog", "com.google.android.documentsui", "com.android.documentsui"));
        aliases.put("chrome", setOf("com.android.chrome", "com.chrome.beta"));
        aliases.put("youtube", setOf("com.google.android.youtube", "com.android.chrome", "com.chrome.beta"));
        aliases.put("google", setOf("com.google.android.googlequicksearchbox", "com.android.chrome", "com.chrome.beta"));
        aliases.put("facebook", setOf("com.facebook.katana", "com.android.chrome", "com.chrome.beta"));
        aliases.put("instagram", setOf("com.instagram.android", "com.android.chrome", "com.chrome.beta"));
        aliases.put("gmail", setOf("com.google.android.gm", "com.android.chrome", "com.chrome.beta"));
        TARGET_ALIAS_PACKAGES = Collections.unmodifiableMap(aliases);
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

        private ActionResult(
            boolean ok,
            ResultCode code,
            String detail,
            String targetPackage,
            String matchedBy,
            JSONArray elements
        ) {
            this.ok = ok;
            this.code = code;
            this.detail = detail != null ? detail : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.matchedBy = matchedBy != null ? matchedBy : "";
            this.elements = elements;
        }

        public static ActionResult success(String detail, String targetPackage, String matchedBy) {
            return new ActionResult(true, ResultCode.SUCCESS, detail, targetPackage, matchedBy, null);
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
                elements
            );
        }

        public static ActionResult error(ResultCode code, String detail, String targetPackage) {
            return new ActionResult(false, code, detail, targetPackage, "", null);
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
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    /**
     * Pure-Java descriptor used for deterministic element matching priority tests.
     */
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

    private static final Object EXECUTOR_LOCK = new Object();
    private static ExecutorService workerExecutor;
    private static volatile Handler mainHandler;
    private static final AtomicBoolean SERVICE_CONNECTED = new AtomicBoolean(false);
    private static final CopyOnWriteArraySet<StatusListener> STATUS_LISTENERS =
        new CopyOnWriteArraySet<>();

    private static volatile JarvisAccessibilityService instance;
    private static volatile boolean serviceInterrupted = false;
    private static volatile String activeWindowPackage = "";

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
        updateActivePackageFromRoot();
        Log.i(TAG, "Accessibility service connected");
        notifyStatusListeners();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            || eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (pkg != null) {
                activeWindowPackage = pkg.toString();
            }
        }
    }

    @Override
    public void onInterrupt() {
        serviceInterrupted = true;
        Log.w(TAG, "Accessibility service interrupted");
        notifyStatusListeners();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        SERVICE_CONNECTED.set(false);
        serviceInterrupted = false;
        instance = null;
        activeWindowPackage = "";
        shutdownExecutor();
        Log.i(TAG, "Accessibility service unbound");
        notifyStatusListeners();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        SERVICE_CONNECTED.set(false);
        serviceInterrupted = false;
        instance = null;
        activeWindowPackage = "";
        shutdownExecutor();
        Log.i(TAG, "Accessibility service destroyed");
        notifyStatusListeners();
        super.onDestroy();
    }

    private void updateActivePackageFromRoot() {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                activeWindowPackage = root.getPackageName().toString();
            }
        } catch (RuntimeException ignored) {
        } finally {
            safeRecycle(root);
        }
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

    public static ServiceSnapshot getStatusSnapshot(Context context) {
        boolean enabledInSettings = isServiceEnabledInSettings(context);
        boolean connected = isServiceRunning();
        boolean interrupted = serviceInterrupted;
        String status = determineStatus(enabledInSettings, connected, interrupted);
        return new ServiceSnapshot(
            enabledInSettings,
            connected,
            interrupted,
            status,
            activeWindowPackage
        );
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
                        if (expectedComponent.equals(parsedId)) {
                            return true;
                        }
                    }
                }
            }
        }

        try {
            int accessibilityEnabled = Settings.Secure.getInt(
                context.getContentResolver(),
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            );
            if (accessibilityEnabled == 1) {
                String enabledList = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                );
                if (MainActivity.matchesEnabledServicesSetting(
                    enabledList,
                    expectedComponent.getPackageName(),
                    expectedComponent.getClassName()
                )) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }

        return false;
    }

    static boolean isApprovedTargetPackage(String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        return APPROVED_TARGET_PACKAGES.contains(packageName.trim());
    }

    static boolean matchesRequestedTarget(String activePackage, String requestedTarget) {
        if (!isApprovedTargetPackage(activePackage)) {
            return false;
        }
        if (requestedTarget == null || requestedTarget.trim().isEmpty()) {
            return true;
        }
        String normalized = requestedTarget.trim().toLowerCase(Locale.ROOT);
        Set<String> aliasSet = TARGET_ALIAS_PACKAGES.get(normalized);
        if (aliasSet != null) {
            return aliasSet.contains(activePackage);
        }
        return isApprovedTargetPackage(requestedTarget.trim())
            && activePackage.equals(requestedTarget.trim());
    }

    static boolean isKnownTargetFilter(String requestedTarget) {
        if (requestedTarget == null || requestedTarget.trim().isEmpty()) {
            return true;
        }
        String normalized = requestedTarget.trim().toLowerCase(Locale.ROOT);
        return TARGET_ALIAS_PACKAGES.containsKey(normalized)
            || APPROVED_TARGET_PACKAGES.contains(requestedTarget.trim());
    }

    public static void inspectVisibleElements(
        Context context,
        String targetApp,
        ActionCallback callback
    ) {
        runWorkerTask(context, callback, service -> service.performInspectVisibleElements(targetApp));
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
        if (isBlank(viewId) && isBlank(contentDesc) && isBlank(text)) {
            deliverResult(
                callback,
                ActionResult.error(
                    ResultCode.INVALID_ARGUMENT,
                    "viewId, contentDesc, or text is required to locate the input field.",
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

        executor.execute(() -> {
            WindowValidation window = service.validateActiveTargetWindow(targetApp);
            if (!window.ok) {
                safeRecycle(window.root);
                deliverResult(callback, window.errorResult);
                return;
            }

            Rect bounds = new Rect();
            window.root.getBoundsInScreen(bounds);
            final String activePkg = window.packageName;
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

            int clampedDuration = clampDuration(durationMs);
            Api24Gestures.dispatchSwipe(
                service,
                coords[0],
                coords[1],
                coords[2],
                coords[3],
                clampedDuration,
                activePkg,
                callback
            );
        });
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
        executor.execute(() -> {
            ActionResult result;
            try {
                result = task.run(service);
            } catch (RuntimeException e) {
                Log.w(TAG, "Accessibility task failed safely: " + e.getClass().getSimpleName());
                result = ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Accessibility action could not be completed safely.",
                    activeWindowPackage
                );
            }
            deliverResult(callback, result);
        });
    }

    private static ExecutorService getWorkerExecutor() {
        synchronized (EXECUTOR_LOCK) {
            return workerExecutor;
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
        if (!isKnownTargetFilter(requestedTarget)) {
            return WindowValidation.fail(
                null,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Requested target app is not in JARVIS approved targets.",
                    ""
                )
            );
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return WindowValidation.fail(
                null,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "No active app window is currently available.",
                    ""
                )
            );
        }

        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
        activeWindowPackage = pkg;

        if (!isApprovedTargetPackage(pkg)) {
            return WindowValidation.fail(
                root,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Active screen is outside approved target apps (open ChatGPT, Meta AI, Google Flow, Chrome, YouTube, or VN Editor).",
                    pkg
                )
            );
        }

        if (!matchesRequestedTarget(pkg, requestedTarget)) {
            return WindowValidation.fail(
                root,
                ActionResult.error(
                    ResultCode.TARGET_APP_UNAVAILABLE,
                    "Requested target app is not currently in the foreground.",
                    pkg
                )
            );
        }

        return WindowValidation.ok(root, pkg);
    }

    private ActionResult performInspectVisibleElements(String targetApp) {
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
                    if (!node.isPassword() && node.isVisibleToUser()) {
                        String viewId = safeString(node.getViewIdResourceName());
                        String contentDesc = sanitizePreview(node.getContentDescription());
                        String visibleText = node.isEditable()
                            ? ""
                            : sanitizePreview(node.getText());
                        boolean clickable = node.isClickable();
                        boolean editable = node.isEditable();
                        boolean scrollable = node.isScrollable();

                        if (clickable || editable || scrollable
                            || !viewId.isEmpty() || !contentDesc.isEmpty() || !visibleText.isEmpty()) {
                            JSONObject item = new JSONObject();
                            try {
                                item.put("viewId", viewId);
                                item.put("className", safeString(node.getClassName()));
                                item.put("clickable", clickable);
                                item.put("editable", editable);
                                item.put("scrollable", scrollable);
                                item.put("enabled", node.isEnabled());
                                if (!contentDesc.isEmpty()) {
                                    item.put("contentDesc", contentDesc);
                                }
                                if (!visibleText.isEmpty()) {
                                    item.put("text", visibleText);
                                }
                                if (editable) {
                                    CharSequence rawText = node.getText();
                                    item.put("textLength", rawText != null ? rawText.length() : 0);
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
            "Inspected " + elements.length() + " visible UI elements.",
            pkg,
            elements
        );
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
            if (current.isPassword()) {
                if (current != root && current != matchedNode) {
                    safeRecycle(current);
                }
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password elements cannot be clicked.",
                    pkg
                );
            }
            if (current.isClickable() && current.isEnabled() && current.isVisibleToUser()) {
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
            if (lookup.securityRejected) {
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password fields cannot be modified.",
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
            if (editableNode.isPassword()) {
                return ActionResult.error(
                    ResultCode.SECURITY_REJECTED,
                    "Password fields cannot be modified.",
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

            if (editableNode.isFocusable() && !editableNode.isFocused()) {
                editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }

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
                return ActionResult.error(
                    ResultCode.ACTION_FAILED,
                    "Text input action was rejected by the target field.",
                    pkg
                );
            }

            editableNode.refresh();
            CharSequence updated = editableNode.getText();
            boolean verified = inputText.isEmpty() || (updated != null && updated.length() > 0);
            Log.i(TAG, "SetText succeeded matchedBy=" + lookup.matchedBy + " verified=" + verified);
            return ActionResult.success(
                verified
                    ? "Text entered and verified in target field."
                    : "Text input action accepted by target field.",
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
                    && !current.isPassword() && current.isEditable()) {
                    found = current;
                    break;
                }
                int childCount = current.getChildCount();
                for (int i = 0; i < childCount; i++) {
                    AccessibilityNodeInfo child = current.getChild(i);
                    if (child != null) {
                        queue.add(child);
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
        return found;
    }

    private ActionResult performScroll(String direction, String targetApp) {
        WindowValidation window = validateActiveTargetWindow(targetApp);
        if (!window.ok) {
            safeRecycle(window.root);
            return window.errorResult;
        }

        AccessibilityNodeInfo root = window.root;
        String pkg = window.packageName;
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
        if (targetApp != null && !targetApp.trim().isEmpty()) {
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

        boolean backed = performGlobalAction(GLOBAL_ACTION_BACK);
        return backed
            ? ActionResult.success("Back navigation performed.", activeWindowPackage, "global_back")
            : ActionResult.error(
                ResultCode.ACTION_FAILED,
                "Global back action failed.",
                activeWindowPackage
            );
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
            NodeLookupResult byText = findByTreeAttribute(root, text.trim(), false, preferEditable);
            if (byText.securityRejected || byText.node != null) {
                return byText;
            }
        }
        return NodeLookupResult.notFound();
    }

    private NodeLookupResult findByViewId(AccessibilityNodeInfo root, String viewId) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(viewId);
        if (nodes == null || nodes.isEmpty()) {
            return NodeLookupResult.notFound();
        }
        AccessibilityNodeInfo chosen = null;
        boolean sawPassword = false;
        for (AccessibilityNodeInfo candidate : nodes) {
            if (candidate == null) {
                continue;
            }
            if (candidate.isPassword()) {
                sawPassword = true;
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
        return sawPassword ? NodeLookupResult.securityRejected() : NodeLookupResult.notFound();
    }

    private NodeLookupResult findByTreeAttribute(
        AccessibilityNodeInfo root,
        String query,
        boolean matchContentDesc,
        boolean preferEditable
    ) {
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        AccessibilityNodeInfo exactMatch = null;
        AccessibilityNodeInfo partialMatch = null;
        boolean sawPasswordMatch = false;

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
                    if (node.isVisibleToUser()) {
                        CharSequence rawValue = matchContentDesc
                            ? node.getContentDescription()
                            : node.getText();
                        if (rawValue != null) {
                            String candidateStr = rawValue.toString().trim().toLowerCase(Locale.ROOT);
                            boolean isExact = candidateStr.equals(normalizedQuery);
                            boolean isPartial = !isExact && candidateStr.contains(normalizedQuery);

                            if (isExact || isPartial) {
                                if (node.isPassword()) {
                                    sawPasswordMatch = true;
                                } else if (!preferEditable || node.isEditable() || partialMatch == null) {
                                    if (isExact && (exactMatch == null || (preferEditable && node.isEditable() && !exactMatch.isEditable()))) {
                                        if (exactMatch != null && exactMatch != root) {
                                            safeRecycle(exactMatch);
                                        }
                                        exactMatch = node;
                                        kept = true;
                                    } else if (isPartial && (partialMatch == null || (preferEditable && node.isEditable() && !partialMatch.isEditable()))) {
                                        if (partialMatch != null && partialMatch != root) {
                                            safeRecycle(partialMatch);
                                        }
                                        partialMatch = node;
                                        kept = true;
                                    }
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
        return sawPasswordMatch ? NodeLookupResult.securityRejected() : NodeLookupResult.notFound();
    }

    /**
     * Pure helper verifying element lookup priority: View ID -> Content Description -> Visible Text.
     */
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
            ActionCallback callback
        ) {
            Path path = new Path();
            path.moveTo(startX, startY);
            path.lineTo(endX, endY);

            GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, durationMs);
            GestureDescription gesture =
                new GestureDescription.Builder().addStroke(stroke).build();

            boolean dispatched = service.dispatchGesture(
                gesture,
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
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
