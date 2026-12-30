package com.jarvis.ai;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.lang.ref.WeakReference;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class JarvisBridge {

    public static final String TRUSTED_ASSET_DOMAIN = "appassets.androidplatform.net";
    public static final String TRUSTED_ASSET_ORIGIN = "https://" + TRUSTED_ASSET_DOMAIN;
    public static final String DASHBOARD_URL = TRUSTED_ASSET_ORIGIN + "/assets/index.html";
    public static final String BRIDGE_OBJECT_NAME = "JarvisAndroid";
    private static final String TAG = "JARVIS_BRIDGE";

    static final int MAX_MESSAGE_LENGTH = 131072;
    static final int MAX_QUERY_LENGTH = 300;
    static final int MAX_SELECTOR_LENGTH = 300;
    static final int MAX_INPUT_TEXT_LENGTH = 4000;
    static final int MAX_REQUEST_ID_LENGTH = 64;

    public static final String ACTION_OPEN_TARGET = "openTarget";
    public static final String ACTION_GET_ACCESSIBILITY_STATUS = "getAccessibilityStatus";
    public static final String ACTION_OPEN_ACCESSIBILITY_SETTINGS = "openAccessibilitySettings";
    public static final String ACTION_ACCESSIBILITY_INSPECT = "accessibilityInspect";
    public static final String ACTION_ACCESSIBILITY_CLICK = "accessibilityClick";
    public static final String ACTION_ACCESSIBILITY_SET_TEXT = "accessibilitySetText";
    public static final String ACTION_ACCESSIBILITY_SCROLL = "accessibilityScroll";
    public static final String ACTION_ACCESSIBILITY_BACK = "accessibilityBack";
    public static final String ACTION_ACCESSIBILITY_SWIPE = "accessibilitySwipe";
    public static final String ACTION_ACCESSIBILITY_CAPTURE_RESPONSE = "accessibilityCaptureResponse";
    public static final String ACTION_VERIFY_TARGET_PACKAGES = "verifyTargetPackages";
    public static final String ACTION_CONFIRM_TARGET_PACKAGE = "confirmTargetPackage";
    public static final String ACTION_RUN_META_AI_IMAGE_TEST = "runMetaAiImageTest";
    public static final String ACTION_SAVE_CURRENT_META_AI_IMAGE = "saveCurrentMetaAiImage";

    public static final String ACTION_SAVE_PROJECT = "saveProject";
    public static final String ACTION_SAVE_PROJECT_CHUNK = "saveProjectChunk";
    public static final String ACTION_LOAD_PROJECT = "loadProject";
    public static final String ACTION_LIST_PROJECTS = "listProjects";
    public static final String ACTION_CREATE_PROJECT = "createProject";
    public static final String ACTION_SET_ACTIVE_PROJECT = "setActiveProject";
    public static final String ACTION_AUTOSAVE_PROJECT_SCRIPT = "autosaveProjectScript";
    public static final String ACTION_EXPORT_PROJECT_BACKUP = "exportProjectBackup";
    public static final String ACTION_IMPORT_PROJECT_BACKUP = "importProjectBackup";
    public static final String ACTION_VERIFY_PROJECT_AUDIO = "verifyProjectAudio";
    public static final String ACTION_START_YOUTUBE_WORKFLOW = "startYoutubeWorkflow";
    public static final String ACTION_GET_TASK_STATUS = "getTaskStatus";
    public static final String ACTION_PAUSE_TASK = "pauseTask";
    public static final String ACTION_RESUME_TASK = "resumeTask";
    public static final String ACTION_STOP_TASK = "stopTask";
    public static final String ACTION_CANCEL_TASK = "cancelTask";
    public static final String ACTION_CONFIRM_TASK_STEP = "confirmTaskStep";
    public static final String ACTION_AUTHORIZE_NATIVE_META_RETRY = "authorizeNativeMetaRetry";
    public static final String ACTION_PICK_WORKFLOW_ARTIFACTS = "pickWorkflowArtifacts";
    public static final String ACTION_CLONE_META_PROMPT = "cloneMetaPrompt";
    public static final String ACTION_NATIVE_META_SOURCE = "nativeMetaSource";
    public static final String ACTION_START_CLONE_PROBE = "startCloneAccessProbe";
    public static final String ACTION_CLONE_PROBE_RESULT = "cloneAccessProbeResult";
    public static final String ACTION_START_CLONE_SCENE_ASSIST = "startCloneSceneAssist";
    public static final String ACTION_CLONE_SCENE_ASSIST_RESULT = "cloneSceneAssistResult";
    public static final String ACTION_STOP_CLONE_SCENE_ASSIST = "stopCloneSceneAssist";
    public static final String ACTION_START_CLONE_VISUAL_SAVE = "startCloneVisualSave";
    public static final String ACTION_CLONE_VISUAL_SAVE_RESULT = "cloneVisualSaveResult";
    public static final String ACTION_SAVE_STEP_ARTIFACTS = "saveStepArtifacts";
    public static final String ACTION_REQUEST_MEDIA_PERMISSION = "requestMediaPermission";
    public static final String ACTION_RETRY_FLOW_SCENE = "retryFlowScene";
    public static final String ACTION_SWITCH_VIDEO_MODE = "switchVideoMode";
    public static final String ACTION_REEDIT_FINAL_VIDEO = "reeditFinalVideo";
    public static final String ACTION_PREVIEW_SAMPLE3D = "previewSample3D";
    public static final String ACTION_GET_LATEST_PREVIEW = "getLatestPreview";
    public static final String ACTION_PLAY_PREVIEW = "playPreview";
    public static final String ACTION_SHARE_PREVIEW = "sharePreview";
    public static final String ACTION_SAVE_PREVIEW_TO_GALLERY = "savePreviewToGallery";
    public static final String ACTION_GET_ALIGNMENT_STATUS = "getAlignmentStatus";
    public static final String ACTION_PREPARE_HINDI_ALIGNMENT = "prepareHindiAlignment";
    public static final String ACTION_GET_JOB_STATUS = "getJobStatus";
    public static final String ACTION_CANCEL_JOB = "cancelJob";
    public static final String ACTION_SKIP_FLOW_SCENE = "skipFlowScene";
    public static final String ACTION_GET_FLOW_REPORT = "getFlowReport";

    public static final String STATUS_DIAGNOSTIC_UNAVAILABLE = "NOT_REGISTERED_DIAGNOSTIC";
    public static final String CODE_SERVICE_NOT_REGISTERED = "SERVICE_NOT_REGISTERED";
    static final String DIAGNOSTIC_UNAVAILABLE_DETAIL =
        "Accessibility Service इस diagnostic APK में उपलब्ध नहीं है (Play Protect install जांच के लिए Manifest registration हटाई गई है)।";

    public static final String PKG_META_AI_OFFICIAL = "com.facebook.stella";
    public static final String PKG_META_AI_ALT = "com.meta.ai";
    static final List<String> META_AI_NATIVE_CANDIDATES = Collections.unmodifiableList(
        Arrays.asList(PKG_META_AI_OFFICIAL, PKG_META_AI_ALT)
    );
    private static final long LAUNCH_UI_TIMEOUT_MS = 2500L;
    private static final long META_AI_FOREGROUND_WAIT_MS = 1500L;
    private static final long META_AI_FOREGROUND_POLL_MS = 150L;

    private static final Set<String> SUPPORTED_ACTIONS;
    private static final Set<String> ACCESSIBILITY_ACTIONS;
    private static final Map<String, String> PACKAGES = new HashMap<>();
    private static final Map<String, String> URLS = new HashMap<>();

    static {
        Set<String> a11yActions = new HashSet<>();
        a11yActions.add(ACTION_GET_ACCESSIBILITY_STATUS);
        a11yActions.add(ACTION_OPEN_ACCESSIBILITY_SETTINGS);
        a11yActions.add(ACTION_ACCESSIBILITY_INSPECT);
        a11yActions.add(ACTION_ACCESSIBILITY_CLICK);
        a11yActions.add(ACTION_ACCESSIBILITY_SET_TEXT);
        a11yActions.add(ACTION_ACCESSIBILITY_SCROLL);
        a11yActions.add(ACTION_ACCESSIBILITY_BACK);
        a11yActions.add(ACTION_ACCESSIBILITY_SWIPE);
        a11yActions.add(ACTION_ACCESSIBILITY_CAPTURE_RESPONSE);
        a11yActions.add(ACTION_VERIFY_TARGET_PACKAGES);
        a11yActions.add(ACTION_CONFIRM_TARGET_PACKAGE);
        a11yActions.add(ACTION_RUN_META_AI_IMAGE_TEST);
        a11yActions.add(ACTION_SAVE_CURRENT_META_AI_IMAGE);
        ACCESSIBILITY_ACTIONS = Collections.unmodifiableSet(a11yActions);

        Set<String> actions = new HashSet<>(a11yActions);
        actions.add(ACTION_OPEN_TARGET);
        actions.add(ACTION_SAVE_PROJECT);
        actions.add(ACTION_SAVE_PROJECT_CHUNK);
        actions.add(ACTION_LOAD_PROJECT);
        actions.add(ACTION_LIST_PROJECTS);
        actions.add(ACTION_CREATE_PROJECT);
        actions.add(ACTION_SET_ACTIVE_PROJECT);
        actions.add(ACTION_AUTOSAVE_PROJECT_SCRIPT);
        actions.add(ACTION_EXPORT_PROJECT_BACKUP);
        actions.add(ACTION_IMPORT_PROJECT_BACKUP);
        actions.add(ACTION_VERIFY_PROJECT_AUDIO);
        actions.add(ACTION_START_YOUTUBE_WORKFLOW);
        actions.add(ACTION_GET_TASK_STATUS);
        actions.add(ACTION_PAUSE_TASK);
        actions.add(ACTION_RESUME_TASK);
        actions.add(ACTION_STOP_TASK);
        actions.add(ACTION_CANCEL_TASK);
        actions.add(ACTION_CONFIRM_TASK_STEP);
        actions.add(ACTION_AUTHORIZE_NATIVE_META_RETRY);
        actions.add(ACTION_PICK_WORKFLOW_ARTIFACTS);
        actions.add(ACTION_CLONE_META_PROMPT);
        actions.add(ACTION_NATIVE_META_SOURCE);
        actions.add(ACTION_START_CLONE_PROBE);
        actions.add(ACTION_CLONE_PROBE_RESULT);
        actions.add(ACTION_START_CLONE_SCENE_ASSIST);
        actions.add(ACTION_CLONE_SCENE_ASSIST_RESULT);
        actions.add(ACTION_STOP_CLONE_SCENE_ASSIST);
        actions.add(ACTION_START_CLONE_VISUAL_SAVE);
        actions.add(ACTION_CLONE_VISUAL_SAVE_RESULT);
        actions.add(ACTION_SAVE_STEP_ARTIFACTS);
        actions.add(ACTION_REQUEST_MEDIA_PERMISSION);
        actions.add(ACTION_RETRY_FLOW_SCENE);
        actions.add(ACTION_SWITCH_VIDEO_MODE);
        actions.add(ACTION_REEDIT_FINAL_VIDEO);
        actions.add(ACTION_PREVIEW_SAMPLE3D);
        actions.add(ACTION_GET_LATEST_PREVIEW);
        actions.add(ACTION_PLAY_PREVIEW);
        actions.add(ACTION_SHARE_PREVIEW);
        actions.add(ACTION_SAVE_PREVIEW_TO_GALLERY);
        actions.add(ACTION_GET_ALIGNMENT_STATUS);
        actions.add(ACTION_PREPARE_HINDI_ALIGNMENT);
        actions.add(ACTION_GET_JOB_STATUS);
        actions.add(ACTION_CANCEL_JOB);
        actions.add(ACTION_SKIP_FLOW_SCENE);
        actions.add(ACTION_GET_FLOW_REPORT);
        SUPPORTED_ACTIONS = Collections.unmodifiableSet(actions);

        PACKAGES.put("youtube", "com.google.android.youtube");
        PACKAGES.put("google", "com.google.android.googlequicksearchbox");
        PACKAGES.put("chatgpt", JarvisAccessibilityService.PKG_CHATGPT);
        PACKAGES.put("chrome", JarvisAccessibilityService.PKG_CHROME);
        PACKAGES.put("google_flow", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        PACKAGES.put("flow", JarvisAccessibilityService.PKG_GOOGLE_FLOW);

        URLS.put("youtube", "https://www.youtube.com");
        URLS.put("google", "https://www.google.com");
        URLS.put("facebook", "https://www.facebook.com");
        URLS.put("instagram", "https://www.instagram.com");
        URLS.put("chatgpt", "https://chatgpt.com");
        URLS.put("gmail", "https://mail.google.com");
        URLS.put("chrome", "https://www.google.com");
        URLS.put("meta_ai", "https://www.meta.ai");
        URLS.put("metaai", "https://www.meta.ai");
        URLS.put("google_flow", "https://labs.google/fx/tools/flow");
        URLS.put("flow", "https://labs.google/fx/tools/flow");
    }

    private final Activity activity;
    private final java.util.concurrent.atomic.AtomicInteger ioThreadCounter = new java.util.concurrent.atomic.AtomicInteger(1);
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "jarvis-bridge-io-" + ioThreadCounter.getAndIncrement());
        t.setDaemon(true);
        return t;
    });
    private final Map<String, ChunkUploadState> activeUploads = new ConcurrentHashMap<>();
    private WeakReference<WebView> attachedWebView = new WeakReference<>(null);
    private boolean usingLegacyFallback = false;

    public JarvisBridge(Activity activity) {
        this.activity = activity;
    }

    /**
     * Attaches the bridge to the given WebView.
     * Prefers origin-scoped WebViewCompat.addWebMessageListener when supported.
     * Falls back to @JavascriptInterface only while WebViewClient strictly blocks all
     * untrusted pages and subframes from loading in this WebView.
     */
    public boolean attachToWebView(WebView webView) {
        if (webView == null) {
            return false;
        }
        attachedWebView = new WeakReference<>(webView);

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                BRIDGE_OBJECT_NAME,
                Collections.singleton(TRUSTED_ASSET_ORIGIN),
                (view, message, sourceOrigin, isMainFrame, replyProxy) ->
                    handleWebMessage(message, sourceOrigin, isMainFrame, replyProxy)
            );
            usingLegacyFallback = false;
            return true;
        }

        webView.addJavascriptInterface(new LegacyFallbackBridge(), BRIDGE_OBJECT_NAME);
        usingLegacyFallback = true;
        return false;
    }

    public void detachFromWebView(WebView webView) {
        if (webView != null) {
            if (usingLegacyFallback) {
                webView.removeJavascriptInterface(BRIDGE_OBJECT_NAME);
                usingLegacyFallback = false;
            }
            if (attachedWebView.get() == webView) {
                attachedWebView.clear();
            }
        }
    }

    public boolean isUsingLegacyFallback() {
        return usingLegacyFallback;
    }

    public static boolean isAccessibilityServiceRegistered(Context context) {
        if (context == null) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return false;
            }
            pm.getServiceInfo(new ComponentName(context, JarvisAccessibilityService.class), 0);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    static boolean isAccessibilityAutomationAllowed(boolean serviceRegistered) {
        return serviceRegistered;
    }

    static boolean requiresAccessibilityServiceRegistration(String action) {
        return action != null && ACCESSIBILITY_ACTIONS.contains(action.trim());
    }

    public void notifyTaskStateChanged(TaskModels.TaskSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        JSONObject payload = snapshot.toJson();
        try {
            payload.put("type", "jarvis_task_status");
            payload.put("ok", true);
        } catch (JSONException ignored) {
        }
        dispatchToDashboard(payload);
    }

    public void notifyAccessibilityStatusChanged(JarvisAccessibilityService.ServiceSnapshot snapshot) {
        if (!isAccessibilityServiceRegistered(activity)) {
            dispatchToDashboard(buildDiagnosticUnavailablePayload(
                "jarvis_accessibility_status",
                "",
                ACTION_GET_ACCESSIBILITY_STATUS
            ));
            return;
        }
        if (snapshot == null) {
            return;
        }
        JSONObject payload = snapshot.toJson();
        try {
            payload.put("type", "jarvis_accessibility_status");
            payload.put("action", ACTION_GET_ACCESSIBILITY_STATUS);
            payload.put("registered", true);
            payload.put("ok", true);
            payload.put("detail", snapshot.connected
                ? "Accessibility Service connected."
                : (snapshot.enabledInSettings
                    ? "Accessibility Service is enabled but disconnected/connecting."
                    : "Accessibility Service is disabled in Settings."));
        } catch (JSONException ignored) {
        }
        dispatchToDashboard(payload);
    }

    private JSONObject buildDiagnosticUnavailablePayload(
        String type,
        String requestId,
        String action
    ) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("type", type);
            payload.put("action", action != null ? action : "");
            if (requestId != null && !requestId.isEmpty()) {
                payload.put("requestId", requestId);
            }
            payload.put("registered", false);
            payload.put("enabled", false);
            payload.put("connected", false);
            payload.put("interrupted", false);
            payload.put("status", STATUS_DIAGNOSTIC_UNAVAILABLE);
            payload.put("activePackage", "");
            payload.put("ok", false);
            payload.put("code", CODE_SERVICE_NOT_REGISTERED);
            payload.put("detail", DIAGNOSTIC_UNAVAILABLE_DETAIL);
        } catch (JSONException ignored) {
        }
        return payload;
    }

    public static boolean isTrustedDashboardUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (!TRUSTED_ASSET_DOMAIN.equalsIgnoreCase(uri.getHost())) {
            return false;
        }
        String path = uri.getPath();
        return path != null && path.startsWith("/assets/");
    }

    public static boolean isTrustedOriginUri(Uri origin) {
        if (origin == null) {
            return false;
        }
        return "https".equalsIgnoreCase(origin.getScheme())
            && TRUSTED_ASSET_DOMAIN.equalsIgnoreCase(origin.getHost())
            && origin.getPort() == -1;
    }

    static boolean isSupportedAction(String action) {
        return action != null && SUPPORTED_ACTIONS.contains(action.trim());
    }

    static boolean isAllowedTargetKey(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        return URLS.containsKey(normalized)
            || "vn_editor".equals(normalized)
            || "vn".equals(normalized)
            || "youtube_search".equals(normalized)
            || "google_search".equals(normalized);
    }

    static String getNativePackageForTarget(String key) {
        if (key == null) {
            return null;
        }
        return PACKAGES.get(key.trim().toLowerCase(Locale.ROOT));
    }

    static String getFallbackUrlForTarget(String key) {
        if (key == null) {
            return null;
        }
        return URLS.get(key.trim().toLowerCase(Locale.ROOT));
    }

    static String sanitizeRequestId(String requestId) {
        if (requestId == null) {
            return "";
        }
        String trimmed = requestId.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(trimmed.length(), MAX_REQUEST_ID_LENGTH);
        for (int i = 0; i < limit; i++) {
            char c = trimmed.charAt(i);
            if ((c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_'
                || c == '-') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static String boundText(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private void handleWebMessage(
        WebMessageCompat message,
        Uri sourceOrigin,
        boolean isMainFrame,
        JavaScriptReplyProxy replyProxy
    ) {
        if (!isMainFrame || !isTrustedOriginUri(sourceOrigin)) {
            deliverResponse(
                replyProxy,
                buildErrorPayload("", "", "SECURITY_REJECTED", "Untrusted origin or subframe rejected")
            );
            return;
        }
        if (message == null || message.getType() != WebMessageCompat.TYPE_STRING) {
            deliverResponse(
                replyProxy,
                buildErrorPayload("", "", "INVALID_ARGUMENT", "Invalid message type")
            );
            return;
        }
        processJsonPayload(message.getData(), replyProxy);
    }

    private void processJsonPayload(String rawJson, JavaScriptReplyProxy replyProxy) {
        if (rawJson == null) {
            deliverResponse(
                replyProxy,
                buildErrorPayload("", "", "INVALID_ARGUMENT", "Empty message")
            );
            return;
        }
        String trimmed = rawJson.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_MESSAGE_LENGTH) {
            deliverResponse(
                replyProxy,
                buildErrorPayload("", "", "INVALID_ARGUMENT", "Message size out of bounds")
            );
            return;
        }

        try {
            JSONObject json = new JSONObject(trimmed);
            String action = json.optString("action", "").trim();
            String requestId = sanitizeRequestId(json.optString("requestId", ""));

            if (!isSupportedAction(action)) {
                deliverResponse(
                    replyProxy,
                    buildErrorPayload(requestId, action, "INVALID_ARGUMENT", "Unsupported action")
                );
                return;
            }

            if (requiresAccessibilityServiceRegistration(action)
                && !isAccessibilityAutomationAllowed(isAccessibilityServiceRegistered(activity))) {
                String eventType = ACTION_GET_ACCESSIBILITY_STATUS.equals(action)
                    ? "jarvis_accessibility_status"
                    : "jarvis_bridge_response";
                deliverResponse(
                    replyProxy,
                    buildDiagnosticUnavailablePayload(eventType, requestId, action)
                );
                return;
            }

            switch (action) {
                case ACTION_OPEN_TARGET: {
                    String target = json.optString("target", "");
                    String query = json.optString("query", "");
                    dispatchOpenTarget(target, query, requestId, action, replyProxy);
                    return;
                }
                case ACTION_GET_ACCESSIBILITY_STATUS: {
                    JarvisAccessibilityService.ServiceSnapshot snapshot =
                        JarvisAccessibilityService.getStatusSnapshot(activity);
                    JSONObject payload = snapshot.toJson();
                    payload.put("type", "jarvis_bridge_response");
                    payload.put("action", action);
                    if (!requestId.isEmpty()) {
                        payload.put("requestId", requestId);
                    }
                    payload.put("registered", true);
                    payload.put("ok", true);
                    payload.put("code", snapshot.connected
                        ? "CONNECTED"
                        : (snapshot.enabledInSettings
                            ? (snapshot.interrupted ? "DISCONNECTED" : "CONNECTING")
                            : "SERVICE_DISABLED"));
                    String pkgSummary = snapshot.activePackage != null && !snapshot.activePackage.isEmpty()
                        ? ("Active approved window: " + snapshot.activePackage + ".")
                        : "Current window is JARVIS or outside approved targets (ChatGPT, Chrome, File Picker).";
                    payload.put("detail", snapshot.connected
                        ? ("Accessibility Service connected & ready. " + pkgSummary)
                        : (snapshot.enabledInSettings
                            ? "Accessibility Service is enabled in Settings, waiting for system connection."
                            : "Accessibility Service is disabled in Android Settings. Tap Settings to enable."));
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_OPEN_ACCESSIBILITY_SETTINGS: {
                    activity.runOnUiThread(this::openAccessibilitySettingsWithConsentOnUiThread);
                    deliverResponse(
                        replyProxy,
                        buildSimplePayload(
                            requestId,
                            action,
                            true,
                            "SUCCESS",
                            "Showing Accessibility disclosure dialog for user consent."
                        )
                    );
                    return;
                }
                case ACTION_VERIFY_TARGET_PACKAGES: {
                    deliverResponse(replyProxy, buildTargetVerificationPayload(requestId, action));
                    return;
                }
                case ACTION_CONFIRM_TARGET_PACKAGE: {
                    String alias = boundText(json.optString("alias", ""), 32);
                    String packageName = boundText(json.optString("packageName", ""), 160);
                    JarvisAccessibilityService.ActionResult result =
                        JarvisAccessibilityService.confirmVerifiedTargetPackage(
                            activity,
                            alias,
                            packageName
                        );
                    deliverActionResult(replyProxy, requestId, action, result);
                    return;
                }
                case ACTION_RUN_META_AI_IMAGE_TEST: {
                    handleRunMetaAiImageTest(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SAVE_CURRENT_META_AI_IMAGE: {
                    handleSaveCurrentMetaAiImage(requestId, action, replyProxy);
                    return;
                }
                case ACTION_ACCESSIBILITY_INSPECT: {
                    String targetApp = boundText(
                        json.optString("targetApp", ""),
                        MAX_SELECTOR_LENGTH
                    );
                    JarvisAccessibilityService.inspectVisibleElements(
                        activity,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_CLICK: {
                    String viewId = boundText(json.optString("viewId", ""), MAX_SELECTOR_LENGTH);
                    String contentDesc =
                        boundText(json.optString("contentDesc", ""), MAX_SELECTOR_LENGTH);
                    String text = boundText(json.optString("text", ""), MAX_SELECTOR_LENGTH);
                    String targetApp =
                        boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH);
                    JarvisAccessibilityService.clickElement(
                        activity,
                        viewId,
                        contentDesc,
                        text,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_SET_TEXT: {
                    String viewId = boundText(json.optString("viewId", ""), MAX_SELECTOR_LENGTH);
                    String contentDesc =
                        boundText(json.optString("contentDesc", ""), MAX_SELECTOR_LENGTH);
                    String text = boundText(json.optString("text", ""), MAX_SELECTOR_LENGTH);
                    if (text.isEmpty() && json.has("hintText")) {
                        text = boundText(json.optString("hintText", ""), MAX_SELECTOR_LENGTH);
                    }
                    String inputText = json.has("inputText")
                        ? boundText(json.optString("inputText", ""), MAX_INPUT_TEXT_LENGTH)
                        : null;
                    String targetApp =
                        boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH);
                    JarvisAccessibilityService.setText(
                        activity,
                        viewId,
                        contentDesc,
                        text,
                        inputText,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_SCROLL: {
                    String direction = boundText(json.optString("direction", "forward"), 32);
                    String targetApp =
                        boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH);
                    JarvisAccessibilityService.scroll(
                        activity,
                        direction,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_BACK: {
                    String targetApp =
                        boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH);
                    JarvisAccessibilityService.goBack(
                        activity,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_SWIPE: {
                    String direction = boundText(json.optString("direction", ""), 32);
                    Float startX = readOptionalFloat(json, "startX");
                    Float startY = readOptionalFloat(json, "startY");
                    Float endX = readOptionalFloat(json, "endX");
                    Float endY = readOptionalFloat(json, "endY");
                    Integer durationMs = json.has("durationMs") ? json.optInt("durationMs", 350) : null;
                    String targetApp =
                        boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH);
                    JarvisAccessibilityService.performSwipe(
                        activity,
                        direction,
                        startX,
                        startY,
                        endX,
                        endY,
                        durationMs,
                        targetApp,
                        result -> deliverActionResult(replyProxy, requestId, action, result)
                    );
                    return;
                }
                case ACTION_ACCESSIBILITY_CAPTURE_RESPONSE: {
                    handleAccessibilityCaptureResponse(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SAVE_PROJECT_CHUNK: {
                    handleSaveProjectChunk(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SAVE_PROJECT: {
                    handleSaveProject(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_LOAD_PROJECT: {
                    handleLoadProject(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_LIST_PROJECTS: {
                    handleListProjects(requestId, action, replyProxy);
                    return;
                }
                case ACTION_CREATE_PROJECT: {
                    handleCreateProject(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SET_ACTIVE_PROJECT: {
                    handleSetActiveProject(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_AUTOSAVE_PROJECT_SCRIPT: {
                    handleAutosaveProjectScript(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_EXPORT_PROJECT_BACKUP: {
                    handleExportProjectBackup(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_IMPORT_PROJECT_BACKUP: {
                    handleImportProjectBackup(requestId, action, replyProxy);
                    return;
                }
                case ACTION_VERIFY_PROJECT_AUDIO: {
                    handleVerifyProjectAudio(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_START_YOUTUBE_WORKFLOW: {
                    handleStartYoutubeWorkflow(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_GET_TASK_STATUS: {
                    handleGetTaskStatus(requestId, action, replyProxy);
                    return;
                }
                case ACTION_PAUSE_TASK: {
                    TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
                    boolean paused = engine.pause();
                    JSONObject payload = buildTaskControlPayload(
                        requestId,
                        action,
                        paused,
                        paused ? "PAUSED" : "NO_ACTIVE_RUNNING_TASK",
                        paused ? "Pause requested; the current safe step will finish before the workflow waits." : "No running task to pause.",
                        engine.getSnapshot()
                    );
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_RESUME_TASK: {
                    TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
                    boolean resumed = engine.resume();
                    JSONObject payload = buildTaskControlPayload(
                        requestId,
                        action,
                        resumed,
                        resumed ? "RUNNING" : "NO_PAUSED_OR_QUEUED_TASK",
                        resumed ? "Task resumed." : "No paused or queued task to resume.",
                        engine.getSnapshot()
                    );
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_STOP_TASK: {
                    TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
                    boolean stopped = engine.stop();
                    JSONObject payload = buildTaskControlPayload(
                        requestId,
                        action,
                        stopped,
                        stopped ? "CANCELLED" : "NO_ACTIVE_TASK",
                        stopped ? "Active task cancelled; queued tasks are paused until Resume." : "No active task or queued task to stop.",
                        engine.getSnapshot()
                    );
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_CANCEL_TASK: {
                    String taskId = boundText(json.optString("taskId", ""), 64);
                    TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
                    boolean cancelled = engine.cancelTask(taskId);
                    JSONObject payload = buildTaskControlPayload(
                        requestId,
                        action,
                        cancelled,
                        cancelled ? "CANCELLED" : "TASK_NOT_FOUND",
                        cancelled ? "Task cancelled cleanly." : "Matching active or queued task not found.",
                        engine.getSnapshot()
                    );
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_CONFIRM_TASK_STEP: {
                    String userNote = boundText(json.optString("userNote", ""), 500);
                    TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
                    TaskModels.TaskSnapshot before = engine.getSnapshot();
                    TaskModels.TaskStepRecord curStep = before.currentTask != null
                        ? before.currentTask.getCurrentStep()
                        : null;
                    boolean requiresVerification = curStep != null
                        && !TaskModels.ProductionStepType.VN_EDITOR_HANDOFF.name().equals(curStep.stepKey);
                    boolean confirmed = requiresVerification
                        ? engine.recheckWaitingStep(userNote)
                        : engine.confirmWaitingStep(userNote);
                    JSONObject payload = buildTaskControlPayload(
                        requestId,
                        action,
                        confirmed,
                        confirmed ? (requiresVerification ? "RECHECKING" : "CONFIRMED") : "NOT_WAITING_USER",
                        confirmed
                            ? (requiresVerification
                                ? "Re-verifying saved outputs and continuing workflow."
                                : "Step confirmed; continuing workflow.")
                            : "Task is not waiting for user confirmation.",
                        engine.getSnapshot()
                    );
                    deliverResponse(replyProxy, payload);
                    return;
                }
                case ACTION_AUTHORIZE_NATIVE_META_RETRY: {
                    final String requestedTaskId=boundText(json.optString("taskId",""),64);
                    final int scene=json.optInt("sceneNumber",0);
                    final boolean acknowledged=json.optBoolean("confirmedNotSent",false);
                    final boolean allowEmptyHome=json.optBoolean("allowEmptyHome",false);
                    ioExecutor.execute(()->{
                        JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                        TaskEngine engine=runtime.getTaskEngine();
                        TaskModels.TaskSnapshot before=engine.getSnapshot();
                        TaskModels.TaskRecord task=before.currentTask;
                        boolean eligible=acknowledged && task!=null
                            && requestedTaskId.equals(task.taskId)
                            && isWaitingImageStep(before,task.projectId)
                            && "META_AI_SEND_NOT_CONFIRMED".equals(task.waitingReason)
                            && task.liveDiagnostics!=null && task.liveDiagnostics.currentScene==scene
                            && "com.facebook.stella".equals(JarvisAccessibilityService.getVerifiedTargetPackage(activity,"meta_ai"));
                        boolean authorized=eligible && MetaAiStepAutomation.authorizeNativeRetry(
                            runtime.getProjectRepository(),new ArtifactVerifier(),task.projectId,scene,allowEmptyHome);
                        TaskModels.TaskSnapshot afterAuthorization=engine.getSnapshot();
                        TaskModels.TaskRecord stillWaiting=afterAuthorization.currentTask;
                        boolean resumed=authorized && stillWaiting!=null
                            && requestedTaskId.equals(stillWaiting.taskId)
                            && isWaitingImageStep(afterAuthorization,stillWaiting.projectId)
                            && stillWaiting.liveDiagnostics!=null
                            && stillWaiting.liveDiagnostics.currentScene==scene
                            && "META_AI_SEND_NOT_CONFIRMED".equals(stillWaiting.waitingReason)
                            && engine.recheckWaitingStep(
                                "User authorized retry for only the unresolved Scene "+scene+" if no sent turn is verified.");
                        deliverResponse(replyProxy,buildTaskControlPayload(requestId,action,authorized,
                            authorized?"RETRY_AUTHORIZED":"RETRY_NOT_ELIGIBLE",
                            authorized?(resumed?"Current scene retry authorized; checking Meta AI."
                                :"Current scene retry authorized; press Resume.")
                                :"The active unresolved scene changed or is not eligible. No Send was dispatched.",
                            engine.getSnapshot()));
                    });
                    return;
                }
                case ACTION_START_CLONE_SCENE_ASSIST:
                case ACTION_CLONE_SCENE_ASSIST_RESULT:
                case ACTION_STOP_CLONE_SCENE_ASSIST: {
                    handleCloneSceneAssist(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_START_CLONE_VISUAL_SAVE:
                case ACTION_CLONE_VISUAL_SAVE_RESULT: {
                    handleCloneVisualSave(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_START_CLONE_PROBE:
                case ACTION_CLONE_PROBE_RESULT: {
                    handleCloneAccessProbe(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_CLONE_META_PROMPT:
                case ACTION_NATIVE_META_SOURCE: {
                    handleMetaImageSource(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_PICK_WORKFLOW_ARTIFACTS: {
                    handlePickWorkflowArtifacts(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SAVE_STEP_ARTIFACTS: {
                    handleSaveStepArtifacts(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_REQUEST_MEDIA_PERMISSION: {
                    handleRequestMediaPermission(requestId, action, replyProxy);
                    return;
                }
                case ACTION_REEDIT_FINAL_VIDEO: {
                    handleReeditFinalVideo(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_PREVIEW_SAMPLE3D: {
                    handlePreviewSample3D(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_GET_LATEST_PREVIEW: {
                    handleGetLatestPreview(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_PLAY_PREVIEW: {
                    handlePlayPreview(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_SHARE_PREVIEW: {
                    handleSharePreview(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_SAVE_PREVIEW_TO_GALLERY: {
                    handleSavePreviewToGallery(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_GET_ALIGNMENT_STATUS: {
                    handleGetAlignmentStatus(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_PREPARE_HINDI_ALIGNMENT: {
                    handlePrepareHindiAlignment(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_GET_JOB_STATUS: {
                    handleGetJobStatus(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_CANCEL_JOB: {
                    handleCancelJob(json,requestId,action,replyProxy);
                    return;
                }
                case ACTION_SWITCH_VIDEO_MODE: {
                    handleSwitchVideoMode(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_RETRY_FLOW_SCENE: {
                    handleRetryFlowScene(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_SKIP_FLOW_SCENE: {
                    handleSkipFlowScene(json, requestId, action, replyProxy);
                    return;
                }
                case ACTION_GET_FLOW_REPORT: {
                    handleGetFlowReport(json, requestId, action, replyProxy);
                    return;
                }
                default:
                    deliverResponse(
                        replyProxy,
                        buildErrorPayload(requestId, action, "INVALID_ARGUMENT", "Unsupported action")
                    );
            }
        } catch (JSONException e) {
            deliverResponse(
                replyProxy,
                buildErrorPayload("", "", "INVALID_ARGUMENT", "Malformed JSON payload")
            );
        } catch (RuntimeException e) {
            Log.e(TAG, "Bridge action failed", e);
            deliverResponse(
                replyProxy,
                buildErrorPayload(
                    "",
                    "",
                    "BRIDGE_INTERNAL_ERROR",
                    "Android Bridge action failed: " + e.getClass().getSimpleName()
                )
            );
        }
    }

    private void handleSaveProjectChunk(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        String uploadId = sanitizeRequestId(json.optString("uploadId", ""));
        String chunkBase64 = json.optString("chunkBase64", "");
        if (uploadId.isEmpty() || chunkBase64.isEmpty()) {
            deliverResponse(
                replyProxy,
                buildErrorPayload(requestId, action, "INVALID_ARGUMENT", "uploadId and chunkBase64 are required.")
            );
            return;
        }
        ioExecutor.execute(() -> {
            try {
                byte[] decoded = Base64.decode(chunkBase64, Base64.DEFAULT);
                ChunkUploadState state = activeUploads.get(uploadId);
                if (state == null) {
                    File dir = new File(activity.getCacheDir(), "jarvis_upload_chunks");
                    if (!dir.exists()) {
                        dir.mkdirs();
                    }
                    File tmpFile = new File(dir, uploadId + ".part");
                    if (tmpFile.exists()) {
                        tmpFile.delete();
                    }
                    state = new ChunkUploadState(tmpFile);
                    activeUploads.put(uploadId, state);
                }
                if (state.totalBytes + decoded.length > ProjectRepository.MAX_AUDIO_BYTES) {
                    cleanupUpload(uploadId);
                    deliverResponse(
                        replyProxy,
                        buildErrorPayload(requestId, action, "AUDIO_TOO_LARGE", "Voice-over exceeds 50 MB limit.")
                    );
                    return;
                }
                try (FileOutputStream out = new FileOutputStream(state.tempFile, true)) {
                    out.write(decoded);
                }
                state.totalBytes += decoded.length;
                JSONObject resp = buildSimplePayload(
                    requestId,
                    action,
                    true,
                    "SUCCESS",
                    "Audio chunk accepted."
                );
                resp.put("uploadId", uploadId);
                resp.put("bytesReceived", state.totalBytes);
                deliverResponse(replyProxy, resp);
            } catch (IllegalArgumentException | IOException | JSONException e) {
                cleanupUpload(uploadId);
                deliverResponse(
                    replyProxy,
                    buildErrorPayload(requestId, action, "CHUNK_UPLOAD_FAILED", "Failed to process audio chunk.")
                );
            }
        });
    }

    private void handleSaveProject(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        final String title = boundText(json.optString("title", "My YouTube Project"), 120);
        final String script = boundText(json.optString("script", ""), 100000);
        final String voiceName = boundText(json.optString("voiceName", ""), 160);
        final String voiceMime = boundText(json.optString("voiceMimeType", ""), 80);
        final boolean useSelectedVoiceUri = json.optBoolean("useSelectedVoiceUri", false);
        final String uploadId = sanitizeRequestId(json.optString("uploadId", ""));
        final String inlineAudioBase64 = json.optString("audioBase64", "");

        final Uri selectedUri = (useSelectedVoiceUri && activity instanceof MainActivity)
            ? ((MainActivity) activity).getLastSelectedVoiceUri()
            : null;
        final String finalVoiceName = !voiceName.isEmpty()
            ? voiceName
            : (activity instanceof MainActivity ? ((MainActivity) activity).getLastSelectedVoiceName() : "");
        final String finalVoiceMime = !voiceMime.isEmpty()
            ? voiceMime
            : (activity instanceof MainActivity ? ((MainActivity) activity).getLastSelectedVoiceMime() : "");

        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ProjectRepository.ProjectResult result;
            try {
                if (!uploadId.isEmpty() && activeUploads.containsKey(uploadId)) {
                    ChunkUploadState upload = activeUploads.get(uploadId);
                    try (InputStream is = new BufferedInputStream(new FileInputStream(upload.tempFile))) {
                        result = repo.saveProjectFromStream(
                            projectId,
                            title,
                            script,
                            finalVoiceName,
                            finalVoiceMime,
                            is
                        );
                    } finally {
                        cleanupUpload(uploadId);
                    }
                } else if (!inlineAudioBase64.isEmpty()) {
                    byte[] audioBytes = Base64.decode(stripDataUrlPrefix(inlineAudioBase64), Base64.DEFAULT);
                    result = repo.saveProject(
                        projectId,
                        title,
                        script,
                        finalVoiceName,
                        finalVoiceMime,
                        audioBytes
                    );
                } else if (selectedUri != null) {
                    result = repo.saveProjectFromUri(
                        activity,
                        projectId,
                        title,
                        script,
                        finalVoiceName,
                        finalVoiceMime,
                        selectedUri
                    );
                } else {
                    result = repo.saveProject(
                        projectId,
                        title,
                        script,
                        finalVoiceName,
                        finalVoiceMime,
                        null
                    );
                }
            } catch (IllegalArgumentException | IOException e) {
                cleanupUpload(uploadId);
                result = ProjectRepository.ProjectResult.error(
                    "AUDIO_DECODE_FAILED",
                    "Could not decode voice-over audio."
                );
            }

            if (result.ok && useSelectedVoiceUri && activity instanceof MainActivity) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        ((MainActivity) activity).clearLastSelectedVoiceUri();
                    }
                });
            }

            deliverResponse(replyProxy, buildProjectResponsePayload(requestId, action, result, null));
        });
    }

    private void handleLoadProject(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String requestedId = boundText(json.optString("projectId", ""), 64);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            String projectId = requestedId.isEmpty()
                ? repo.getActiveProjectId()
                : requestedId;
            ProjectRepository.ProjectResult result = repo.loadProject(projectId);
            JSONObject artifacts = result.ok ? repo.loadWorkflowArtifacts(projectId) : null;
            if (result.ok) {
                repo.setActiveProjectId(projectId);
            }
            JSONObject payload = buildProjectResponsePayload(requestId, action, result, artifacts);
            try {
                payload.put("activeProjectId", repo.getActiveProjectId());
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleListProjects(
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            List<ProjectRepository.ProjectSummary> summaries = repo.listProjects();
            String activeId = repo.getActiveProjectId();
            JSONArray projectsArr = new JSONArray();
            for (ProjectRepository.ProjectSummary s : summaries) {
                projectsArr.put(s.toJson());
            }
            JSONObject payload = buildSimplePayload(
                requestId,
                action,
                true,
                "SUCCESS",
                summaries.isEmpty()
                    ? "No saved projects found in native repository."
                    : ("Found " + summaries.size() + " saved project(s).")
            );
            try {
                payload.put("projects", projectsArr);
                payload.put("activeProjectId", activeId);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleCreateProject(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String title = boundText(json.optString("title", "New YouTube Project"), 120);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ProjectRepository.ProjectResult created = repo.createProject(title);
            JSONObject payload = buildProjectResponsePayload(requestId, action, created, null);
            try {
                List<ProjectRepository.ProjectSummary> summaries = repo.listProjects();
                JSONArray projectsArr = new JSONArray();
                for (ProjectRepository.ProjectSummary s : summaries) {
                    projectsArr.put(s.toJson());
                }
                payload.put("projects", projectsArr);
                payload.put("activeProjectId", repo.getActiveProjectId());
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleSetActiveProject(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            repo.setActiveProjectId(projectId);
            ProjectRepository.ProjectResult loaded = repo.loadProject(projectId);
            JSONObject artifacts = loaded.ok ? repo.loadWorkflowArtifacts(projectId) : null;
            JSONObject payload = buildProjectResponsePayload(requestId, action, loaded, artifacts);
            try {
                payload.put("activeProjectId", repo.getActiveProjectId());
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleAutosaveProjectScript(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        final String title = boundText(json.optString("title", ""), 120);
        final String script = boundText(json.optString("script", ""), 100000);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ProjectRepository.ProjectResult result = repo.autosaveScript(projectId, title, script);
            deliverResponse(replyProxy, buildProjectResponsePayload(requestId, action, result, null));
        });
    }

    private void handleExportProjectBackup(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String requestedId = boundText(json.optString("projectId", ""), 64);
        if (!(activity instanceof MainActivity)) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId, action, "PICKER_UNAVAILABLE", "MainActivity file picker unavailable."
            ));
            return;
        }
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            String projectId = requestedId.isEmpty() ? repo.getActiveProjectId() : requestedId;
            ProjectRepository.ProjectResult check = repo.loadProject(projectId);
            if (!check.ok || check.project == null) {
                deliverResponse(replyProxy, buildErrorPayload(
                    requestId, action, "PROJECT_NOT_FOUND", "पहले कम से कम एक Project सेव करें।"
                ));
                return;
            }
            if (replyProxy != null) {
                deliverResponse(replyProxy, buildSimplePayload(
                    requestId,
                    action,
                    true,
                    "PICKER_OPENED",
                    "Opening Android destination picker to export verified backup..."
                ));
            }
            activity.runOnUiThread(() ->
                ((MainActivity) activity).launchBackupExportPicker(projectId, requestId)
            );
        });
    }

    private void handleImportProjectBackup(
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        if (!(activity instanceof MainActivity)) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId, action, "PICKER_UNAVAILABLE", "MainActivity file picker unavailable."
            ));
            return;
        }
        if (replyProxy != null) {
            deliverResponse(replyProxy, buildSimplePayload(
                requestId,
                action,
                true,
                "PICKER_OPENED",
                "Opening Android file picker to select verified backup..."
            ));
        }
        activity.runOnUiThread(() ->
            ((MainActivity) activity).launchBackupRestorePicker(requestId)
        );
    }

    public void handleExportBackupUri(String projectId, String requestId, Uri destUri) {
        if (destUri == null) {
            JSONObject cancelled = buildSimplePayload(
                requestId,
                ACTION_EXPORT_PROJECT_BACKUP,
                false,
                "PICKER_CANCELLED",
                "Backup export cancelled."
            );
            try {
                cancelled.put("type", "jarvis_project_backup_result");
            } catch (JSONException ignored) {
            }
            dispatchToDashboard(cancelled);
            return;
        }
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo = runtime.getProjectRepository();
            TaskModels.TaskSnapshot snapshot = runtime.getTaskEngine().getSnapshot();
            ProjectBackupManager.BackupResult result =
                ProjectBackupManager.exportProjectBackupToUri(activity, repo, projectId, destUri, snapshot);
            JSONObject payload = result.toJson();
            try {
                payload.put("type", "jarvis_project_backup_result");
                payload.put("action", ACTION_EXPORT_PROJECT_BACKUP);
                if (requestId != null && !requestId.isEmpty()) {
                    payload.put("requestId", requestId);
                }
            } catch (JSONException ignored) {
            }
            dispatchToDashboard(payload);
        });
    }

    public void handleImportBackupUri(String requestId, Uri sourceUri) {
        if (sourceUri == null) {
            JSONObject cancelled = buildSimplePayload(
                requestId,
                ACTION_IMPORT_PROJECT_BACKUP,
                false,
                "PICKER_CANCELLED",
                "Backup restore cancelled."
            );
            try {
                cancelled.put("type", "jarvis_project_backup_result");
            } catch (JSONException ignored) {
            }
            dispatchToDashboard(cancelled);
            return;
        }
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ProjectBackupManager.BackupResult result =
                ProjectBackupManager.restoreProjectBackupFromUri(activity, repo, sourceUri);
            JSONObject payload = result.toJson();
            try {
                payload.put("type", "jarvis_project_backup_result");
                payload.put("action", ACTION_IMPORT_PROJECT_BACKUP);
                if (requestId != null && !requestId.isEmpty()) {
                    payload.put("requestId", requestId);
                }
                if (result.ok && result.restoredProjectResult != null) {
                    JSONObject artifacts = repo.loadWorkflowArtifacts(result.projectId);
                    if (artifacts != null) {
                        payload.put("workflowArtifacts", artifacts);
                        payload.put("flowReport", GoogleFlowSceneModels.buildFlowReport(artifacts));
                    }
                    File restoredDir = repo.getProjectDirectoryForBackup(result.projectId);
                    JSONObject recoveryMeta = ProjectBackupManager.readProjectTaskRecoverySnapshot(restoredDir);
                    if (recoveryMeta != null) {
                        payload.put("taskRecoverySnapshot", recoveryMeta);
                    }
                    if (result.restoredProjectResult.audioVerification != null) {
                        payload.put(
                            "audioVerification",
                            audioVerificationToJson(result.restoredProjectResult.audioVerification)
                        );
                    }
                    if (result.restoredProjectResult.saveVerification != null) {
                        payload.put(
                            "saveVerification",
                            result.restoredProjectResult.saveVerification.toJson()
                        );
                    }
                    List<ProjectRepository.ProjectSummary> summaries = repo.listProjects();
                    JSONArray projectsArr = new JSONArray();
                    for (ProjectRepository.ProjectSummary s : summaries) {
                        projectsArr.put(s.toJson());
                    }
                    payload.put("projects", projectsArr);
                    payload.put("activeProjectId", repo.getActiveProjectId());
                }
            } catch (JSONException ignored) {
            }
            dispatchToDashboard(payload);
        });
    }

    private void handleVerifyProjectAudio(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ProjectRepository.AudioVerificationResult check = repo.verifyProjectAudio(projectId);
            JSONObject payload = buildSimplePayload(
                requestId,
                action,
                check.verified,
                check.status,
                check.detail
            );
            try {
                payload.put("audioVerification", audioVerificationToJson(check));
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleStartYoutubeWorkflow(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(
            json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64
        );
        TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
        TaskModels.TaskSnapshot before = engine.getSnapshot();

        // A repeated tap must not enqueue duplicate workflows for the same project.
        TaskModels.TaskRecord existing = null;
        if (before.currentTask != null
            && projectId.equals(before.currentTask.projectId)
            && before.currentTask.state != TaskModels.TaskState.CANCELLED
            && before.currentTask.state != TaskModels.TaskState.FAILED
            && before.currentTask.state != TaskModels.TaskState.COMPLETED) {
            existing = before.currentTask;
        }
        if (existing == null) {
            for (TaskModels.TaskRecord queued : before.queuedTasks) {
                if (queued != null && projectId.equals(queued.projectId)
                    && queued.state == TaskModels.TaskState.QUEUED) {
                    existing = queued;
                    break;
                }
            }
        }

        boolean createdNow = existing == null;
        boolean resumedExisting = false;
        TaskModels.TaskRecord task;
        if (createdNow) {
            task = engine.enqueueYouTubeProductionTask(projectId);
            // Stop keeps the FIFO queue paused. A fresh Run Workflow tap should
            // explicitly release that queue when there is no active task.
            if (before.currentTask == null) {
                engine.resume();
            }
        } else {
            task = existing;
            // Both Run Workflow buttons are also a safe "continue" action for
            // this project's paused/waiting task. Resume re-checks WAITING_USER
            // steps; it never blindly confirms or skips a gated step.
            if (existing.state == TaskModels.TaskState.PAUSED
                || existing.state == TaskModels.TaskState.WAITING_USER
                || (existing.state == TaskModels.TaskState.QUEUED && before.currentTask == null)) {
                resumedExisting = engine.resume();
            }
        }
        TaskModels.TaskSnapshot after = engine.getSnapshot();
        String responseDetail = createdNow
            ? "YouTube 9-step workflow queued/started."
            : (resumedExisting
                ? "इस Project का मौजूदा Workflow वहीं से फिर शुरू/verify किया जा रहा है।"
                : "इस Project का Workflow पहले से active/queued है; duplicate Task नहीं बनाया गया।");
        JSONObject payload = buildTaskControlPayload(
            requestId,
            action,
            true,
            after.currentTask != null ? after.currentTask.state.name() : "QUEUED",
            responseDetail,
            after
        );
        try {
            payload.put("task", task.toJson());
            payload.put("alreadyRunning", !createdNow);
        } catch (JSONException ignored) {
        }
        deliverResponse(replyProxy, payload);
    }

    private void handleGetTaskStatus(
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
        JSONObject payload = buildTaskControlPayload(
            requestId,
            action,
            true,
            "SUCCESS",
            "Current TaskEngine snapshot.",
            engine.getSnapshot()
        );
        deliverResponse(replyProxy, payload);
    }

    private void handlePickWorkflowArtifacts(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        String artifactType = boundText(json.optString("artifactType", ""), 32).trim().toLowerCase(Locale.ROOT);
        String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        if (!"images".equals(artifactType)
            && !"clips".equals(artifactType)
            && !"final_mp4".equals(artifactType)) {
            deliverResponse(
                replyProxy,
                buildErrorPayload(requestId, action, "INVALID_ARGUMENT", "artifactType must be images, clips, or final_mp4.")
            );
            return;
        }
        if (!(activity instanceof MainActivity)) {
            deliverResponse(
                replyProxy,
                buildErrorPayload(requestId, action, "PICKER_UNAVAILABLE", "MainActivity file picker unavailable.")
            );
            return;
        }
        if (replyProxy != null) {
            deliverResponse(
                replyProxy,
                buildSimplePayload(
                    requestId,
                    action,
                    true,
                    "PICKER_OPENED",
                    "Opening Android file picker for " + artifactType + "."
                )
            );
        }
        activity.runOnUiThread(() ->
            ((MainActivity) activity).launchArtifactPicker(artifactType, projectId, requestId)
        );
    }

    private void handleSaveStepArtifacts(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String projectId = boundText(
            json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64
        );
        final String promptKind = boundText(
            json.optString("promptKind", "image"), 24
        ).trim().toLowerCase(Locale.ROOT);
        final String rawText = boundText(json.optString("rawText", ""), 65536).trim();
        if (!"image".equals(promptKind) && !"animation".equals(promptKind)) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId, action, "INVALID_ARGUMENT",
                "promptKind must be image or animation."
            ));
            return;
        }
        if (rawText.isEmpty() || ChatGptResponseExtractor.isOnlyUiChrome(rawText)) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId, action, "EMPTY_RESPONSE",
                "Prompt text is empty or contains only ChatGPT UI chrome."
            ));
            return;
        }

        final boolean isImage = "image".equals(promptKind);
        final String promptsKey = isImage ? "chatgptImagePrompts" : "chatgptAnimationPrompts";
        final String rawKey = isImage ? "chatgptImagePromptsRaw" : "chatgptAnimationPromptsRaw";
        final String normalizedKey = isImage
            ? "chatgptImagePromptsNormalized"
            : "chatgptAnimationPromptsNormalized";
        final String shaKey = isImage ? "chatgptImagePromptsSha256" : "chatgptAnimationPromptsSha256";
        final String verifiedKey = isImage ? "chatgptImagePromptsVerified" : "chatgptAnimationPromptsVerified";

        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            JSONObject current = repo.loadWorkflowArtifacts(projectId);
            int sceneCount = current != null ? current.optInt("sceneCount", 0) : 0;
            JSONArray existing = current != null ? current.optJSONArray(promptsKey) : null;
            int nextIndex = existing != null ? existing.length() : 0;
            if (sceneCount <= 0 || nextIndex >= sceneCount) {
                deliverResponse(replyProxy, buildErrorPayload(
                    requestId, action, "NO_PENDING_SCENE",
                    sceneCount <= 0
                        ? "पहले Script Scene Segmentation पूरा करें।"
                        : "इस prompt type के सभी scene prompts पहले ही सेव हैं।"
                ));
                return;
            }

            int expectedSceneNumber = nextIndex + 1;
            ChatGptPromptNormalizer.NormalizationResult normalized =
                ChatGptPromptNormalizer.normalizeSingleScene(rawText, expectedSceneNumber, !isImage);
            if (!normalized.ok) {
                deliverResponse(replyProxy, buildErrorPayload(
                    requestId,
                    action,
                    normalized.failureCode.name(),
                    "Scene " + expectedSceneNumber + " prompt normalization failed: " + normalized.diagnostic
                ));
                return;
            }

            final boolean[] appended = {false};
            final String promptToSave = normalized.stepPromptValue;
            final String normalizedJson = normalized.normalizedJson;
            final String rawToSave = rawText;
            boolean saved = repo.updateWorkflowArtifacts(projectId, art -> {
                JSONArray arr = art.optJSONArray(promptsKey);
                if (arr == null) arr = new JSONArray();
                if (arr.length() == nextIndex) {
                    arr.put(promptToSave);
                    appended[0] = true;
                } else if (arr.length() == nextIndex + 1
                    && promptToSave.equals(arr.optString(nextIndex, ""))) {
                    appended[0] = true;
                }
                if (!appended[0]) return;

                art.put(promptsKey, arr);
                art.put(rawKey, normalizedJson);
                JSONArray rawByScene = art.optJSONArray(rawKey + "ByScene");
                if (rawByScene == null) rawByScene = new JSONArray();
                if (rawByScene.length() == nextIndex) rawByScene.put(rawToSave);
                art.put(rawKey + "ByScene", rawByScene);
                JSONArray normArr = art.optJSONArray(normalizedKey);
                if (normArr == null) normArr = new JSONArray();
                if (normArr.length() == nextIndex) {
                    normArr.put(new JSONObject(normalizedJson));
                }
                art.put(normalizedKey, normArr);
                art.put(shaKey, ProjectRepository.computeSha256Hex(
                    arr.toString().getBytes(StandardCharsets.UTF_8)
                ));
                art.put(verifiedKey, arr.length() == sceneCount);
            });

            JSONObject updatedArtifacts = saved && appended[0]
                ? repo.loadWorkflowArtifacts(projectId)
                : null;
            TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
            if (updatedArtifacts == null) {
                deliverResponse(replyProxy, buildTaskControlPayload(
                    requestId, action, false, "SAVE_FAILED",
                    "Scene " + expectedSceneNumber + " prompt क्रम से सेव नहीं हो सका।",
                    engine.getSnapshot()
                ));
                return;
            }

            TaskModels.TaskSnapshot snap = engine.getSnapshot();
            TaskModels.TaskStepRecord cur = snap.currentTask != null
                ? snap.currentTask.getCurrentStep()
                : null;
            if (snap.currentTask != null
                && snap.currentTask.state == TaskModels.TaskState.WAITING_USER
                && cur != null
                && ((isImage && TaskModels.ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.name().equals(cur.stepKey))
                    || (!isImage && TaskModels.ProductionStepType.CHATGPT_ANIMATION_PROMPT_GENERATION.name().equals(cur.stepKey)))) {
                engine.recheckWaitingStep("Scene " + expectedSceneNumber + " prompt normalized and saved.");
            }

            JSONArray savedArray = updatedArtifacts.optJSONArray(promptsKey);
            int savedCount = savedArray != null ? savedArray.length() : 0;
            String detail = "Scene " + expectedSceneNumber + "/" + sceneCount
                + " का एक " + (isImage ? "image" : "animation")
                + " prompt सेव और SHA-256 verified है।"
                + (savedCount < sceneCount
                    ? " अगला Scene आगे बढ़ाया जा रहा है।"
                    : " सभी scenes पूरे हो गए।");
            JSONObject payload = buildTaskControlPayload(
                requestId,
                action,
                true,
                "PROMPT_SCENE_SAVED",
                detail,
                engine.getSnapshot()
            );
            try {
                payload.put("workflowArtifacts", updatedArtifacts);
                payload.put("normalizedPromptJson", normalizedJson);
                payload.put("sceneNumber", expectedSceneNumber);
                payload.put("savedSceneCount", savedCount);
                payload.put("sceneCount", sceneCount);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
            emitWorkflowArtifactsEvent(projectId, updatedArtifacts, detail, true);
        });
    }

    private void handleAccessibilityCaptureResponse(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        String requestedTarget = boundText(json.optString("targetApp", ""), MAX_SELECTOR_LENGTH).trim();
        final boolean saveToWorkflow = json.optBoolean("saveToWorkflow", false);
        final String projectId = boundText(json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID), 64);
        final String promptKind = boundText(json.optString("promptKind", "image"), 24).trim().toLowerCase(Locale.ROOT);
        final String submittedPrompt = boundText(json.optString("submittedPrompt", ""), MAX_INPUT_TEXT_LENGTH).trim();

        String effectiveTarget = requestedTarget;
        if (effectiveTarget.isEmpty()) {
            JarvisAccessibilityService.ServiceSnapshot snap =
                JarvisAccessibilityService.getStatusSnapshot(activity);
            effectiveTarget = (snap.activePackage != null && !snap.activePackage.isEmpty())
                ? snap.activePackage
                : "chatgpt";
        }

        JarvisAccessibilityService.readApprovedResponseText(activity, effectiveTarget, result -> {
            if (!result.ok) {
                deliverActionResult(replyProxy, requestId, action, result);
                return;
            }

            boolean pendingOnly = result.capturePendingOnly;
            boolean userPromptOnly = result.captureUserPromptOnly;
            boolean limitOrErrorBannerOnly = false;
            String assistantResponse;

            if (!result.responseSegments.isEmpty() && !submittedPrompt.isEmpty()) {
                ChatGptResponseExtractor.ExtractionResult reExtracted =
                    ChatGptResponseExtractor.extractAssistantResponse(
                        result.responseSegments,
                        "",
                        submittedPrompt,
                        result.captureScreenWidth,
                        result.captureScreenHeight,
                        result.captureComposerTopY
                    );
                assistantResponse = reExtracted.assistantText.trim();
                pendingOnly = reExtracted.pendingOnly;
                userPromptOnly = reExtracted.userPromptOnly;
                limitOrErrorBannerOnly = reExtracted.limitOrErrorBannerOnly;
            } else {
                assistantResponse = result.capturedText != null ? result.capturedText.trim() : "";
            }

            if (assistantResponse.isEmpty() || ChatGptResponseExtractor.isOnlyUiChrome(assistantResponse)) {
                String emptyDetail;
                if (pendingOnly) {
                    emptyDetail = "ChatGPT अभी जवाब तैयार कर रहा है (Thinking...); पूरा जवाब आने पर फिर Capture Response दबाएँ।";
                } else if (userPromptOnly) {
                    emptyDetail = "स्क्रीन पर केवल आपका भेजा गया prompt या UI टेक्स्ट मिला; ChatGPT का assistant जवाब खाली है।";
                } else if (limitOrErrorBannerOnly) {
                    emptyDetail = "ChatGPT स्क्रीन पर केवल limit/error banner (जैसे Context window full) मिला, वास्तविक assistant उत्तर नहीं मिला।";
                } else {
                    emptyDetail = "Target स्क्रीन पर कोई readable assistant response नहीं मिला (केवल UI chrome / action buttons दिखे)।";
                }
                JSONObject err = buildErrorPayload(requestId, action, "EMPTY_RESPONSE", emptyDetail);
                try {
                    if (!result.targetPackage.isEmpty()) {
                        err.put("targetPackage", result.targetPackage);
                    }
                    err.put("pendingOnly", pendingOnly);
                    err.put("userPromptOnly", userPromptOnly);
                } catch (JSONException ignored) {
                }
                deliverResponse(replyProxy, err);
                return;
            }

            if (saveToWorkflow
                && ChatGptResponseVerification.inspectJsonCompleteness(assistantResponse)
                    == ChatGptResponseVerification.JsonState.TRUNCATED_JSON) {
                JSONObject err = buildErrorPayload(
                    requestId,
                    action,
                    "INCOMPLETE_JSON_RESPONSE",
                    "Captured JSON response is incomplete (closing structure missing). Scroll ChatGPT to the bottom and capture again."
                );
                try {
                    err.put("assistantResponse", assistantResponse);
                    err.put("capturedText", assistantResponse);
                } catch (JSONException ignored) {
                }
                deliverResponse(replyProxy, err);
                return;
            }

            final List<String> parsedPrompts = ChatGptStepAutomation.parsePromptList(assistantResponse);
            if (!saveToWorkflow) {
                deliverCapturedResponsePayload(
                    replyProxy,
                    requestId,
                    action,
                    result.targetPackage,
                    assistantResponse,
                    parsedPrompts,
                    false,
                    null,
                    null,
                    "Captured assistant response (" + parsedPrompts.size() + " prompt line(s))."
                );
                return;
            }

            JSONObject saveRequest = new JSONObject();
            try {
                saveRequest.put("projectId", projectId);
                saveRequest.put("promptKind", promptKind);
                saveRequest.put("rawText", assistantResponse);
            } catch (JSONException e) {
                deliverResponse(replyProxy, buildErrorPayload(
                    requestId, action, "INVALID_ARGUMENT", "Could not prepare captured prompt for saving."
                ));
                return;
            }
            // Reuse the strict one-scene append/validation path used by the manual prompt drawer.
            handleSaveStepArtifacts(saveRequest, requestId, action, replyProxy);
        });
    }

    private void deliverCapturedResponsePayload(
        JavaScriptReplyProxy replyProxy,
        String requestId,
        String action,
        String targetPackage,
        String assistantResponse,
        List<String> parsedPrompts,
        boolean workflowSaved,
        JSONObject workflowArtifacts,
        TaskModels.TaskSnapshot snapshot,
        String detail
    ) {
        JSONObject payload = buildSimplePayload(requestId, action, true, "SUCCESS", detail);
        try {
            if (targetPackage != null && !targetPackage.isEmpty()) {
                payload.put("targetPackage", targetPackage);
            }
            payload.put("matchedBy", "response_capture");
            payload.put("capturedText", assistantResponse);
            payload.put("assistantResponse", assistantResponse);
            JSONArray promptsArr = new JSONArray();
            if (parsedPrompts != null) {
                for (String p : parsedPrompts) {
                    promptsArr.put(p);
                }
            }
            payload.put("prompts", promptsArr);
            payload.put("promptCount", promptsArr.length());
            payload.put("workflowSaved", workflowSaved);
            if (workflowArtifacts != null) {
                payload.put("workflowArtifacts", workflowArtifacts);
            }
            if (snapshot != null) {
                payload.put("snapshot", snapshot.toJson());
            }
        } catch (JSONException ignored) {
        }
        deliverResponse(replyProxy, payload);
    }

    // Source changes are explicit and limited to the active project waiting at
    // Step 6. Never register WhatsApp as a generic accessibility target: the
    // cloned instance can share the main app package but contain private chats.
    private static boolean isWaitingImageStep(TaskModels.TaskSnapshot snapshot, String projectId) {
        TaskModels.TaskRecord task = snapshot.currentTask;
        TaskModels.TaskStepRecord step = task != null ? task.getCurrentStep() : null;
        return task != null && projectId.equals(task.projectId)
            && task.state == TaskModels.TaskState.WAITING_USER && step != null
            && TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey);
    }

    private void handleCloneSceneAssist(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String projectId=boundText(json.optString("projectId",""),64);
        ioExecutor.execute(()->{
            JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo=runtime.getProjectRepository();
            boolean ok=true;
            String detail="Scene Assist result";
            if(ACTION_STOP_CLONE_SCENE_ASSIST.equals(action)){
                WhatsAppCloneSceneAssist.cancel();
                WhatsAppCloneVisualSaver.cancel();
                detail="Stopping assistance. If Send or Download was already attempted, check the chat and Gallery before retrying.";
            }else if(ACTION_START_CLONE_SCENE_ASSIST.equals(action)){
                if(projectId.isEmpty()||!isWaitingImageStep(runtime.getTaskEngine().getSnapshot(),projectId)
                    ||!MetaAiSourcePolicy.isClone(repo.loadWorkflowArtifacts(projectId))
                    ||!json.optBoolean("confirmedOfficialChat",false)){
                    ok=false;detail="Active Step 6 Clone mode and explicit pending-scenes authorization required.";
                }else if(WhatsAppCloneSceneAssist.isRunning()||WhatsAppCloneVisualSaver.isRunning()
                    ||WhatsAppCloneAccessProbe.isRunning()){
                    ok=false;detail="Another Clone session is running; check its result first.";
                }else{
                    MetaAiStepAutomation.ClonePrompt p=MetaAiStepAutomation.prepareClonePrompt(repo,new ArtifactVerifier(),projectId);
                    if(!p.ok()){ok=false;detail=p.error;}
                    else{
                        repo.updateWorkflowArtifacts(projectId, artifacts -> {
                            try {
                                artifacts.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO);
                                artifacts.put("whatsappCloneAutoConfirmedOfficialChat", true);
                            } catch (JSONException ignored) {}
                        });
                        ok=JarvisAccessibilityService.startCloneSceneAssist(projectId,p.scene,p.prompt);
                        detail=ok?"Scene "+p.scene+": JARVIS official WhatsApp Meta AI खोलने का प्रयास करेगा। JARVIS matching prompt, new image, Download और verification के बाद उसी chat में अगले scene पर बढ़ेगा। पहचान असफल हो या limit आए तो रुकेगा।"
                            :"Accessibility unavailable or another session running.";
                    }
                }
            }
            JSONObject response=buildSimplePayload(requestId,action,ok,ok?"CLONE_SCENE_ASSIST":"CLONE_SCENE_ASSIST_UNAVAILABLE",detail);
            try{
                response.put("sceneAssist",WhatsAppCloneSceneAssist.result());
                response.put("visualSave",WhatsAppCloneVisualSaver.result());
                response.put("assistRunning",WhatsAppCloneSceneAssist.isRunning()||WhatsAppCloneVisualSaver.isRunning());
            }catch(JSONException ignored){}
            deliverResponse(replyProxy,response);
        });
    }

    private void handleCloneVisualSave(JSONObject json, String requestId, String action,
                                       JavaScriptReplyProxy replyProxy) {
        final String projectId = boundText(json.optString("projectId", ""), 64);
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            TaskEngine engine = runtime.getTaskEngine();
            ProjectRepository repo = runtime.getProjectRepository();
            boolean start = ACTION_START_CLONE_VISUAL_SAVE.equals(action);
            if (start && (projectId.isEmpty() || !isWaitingImageStep(engine.getSnapshot(),projectId)
                || !MetaAiSourcePolicy.isClone(repo.loadWorkflowArtifacts(projectId)))) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "CLONE_SOURCE_NOT_WAITING", "Active Step 6 WAITING_USER with Clone mode required."));
                return;
            }
            if (start && !json.optBoolean("confirmedCurrentScene",false)) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "CONFIRM_CURRENT_IMAGE", "Confirm current unsaved scene image in official Meta AI chat."));
                return;
            }
            if (start && (WhatsAppCloneVisualSaver.isRunning() || WhatsAppCloneSceneAssist.isRunning())) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "VISUAL_SAVE_RUNNING", "Visual Save चल रहा है; result देखें।"));
                return;
            }
            boolean ok=true;
            String detail="Visual Save result";
            if(start) {
                MetaAiStepAutomation.ClonePrompt p=MetaAiStepAutomation.prepareClonePrompt(repo,new ArtifactVerifier(),projectId);
                if(!p.ok()) {ok=false;detail=p.error;}
                else {
                    ok=JarvisAccessibilityService.startCloneVisualSave(projectId,p.scene);
                    detail=ok?"45 सेकंड के भीतर Clone WhatsApp में Scene "+p.scene+" की नई, अभी तक save न हुई image Full Screen खोलें। JARVIS सिर्फ verified Download icon पर एक बार tap करेगा।"
                        :"Accessibility unavailable or another Clone test running.";
                }
            }
            JSONObject response=buildSimplePayload(requestId,action,ok,ok?"CLONE_VISUAL_SAVE":"CLONE_VISUAL_SAVE_UNAVAILABLE",detail);
            try {response.put("visualSave",WhatsAppCloneVisualSaver.result());}catch(JSONException ignored){}
            deliverResponse(replyProxy,response);
        });
    }

    private void handleCloneAccessProbe(JSONObject json, String requestId, String action,
                                        JavaScriptReplyProxy replyProxy) {
        final String projectId = boundText(json.optString("projectId", ""), 64);
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            if (projectId.isEmpty() || !isWaitingImageStep(runtime.getTaskEngine().getSnapshot(), projectId)
                || !MetaAiSourcePolicy.isClone(runtime.getProjectRepository().loadWorkflowArtifacts(projectId))) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "CLONE_SOURCE_NOT_WAITING", "WhatsApp Clone में active Step 6 WAITING_USER होना चाहिए।"));
                return;
            }
            boolean start = ACTION_START_CLONE_PROBE.equals(action);
            boolean ok = !start || JarvisAccessibilityService.startWhatsAppCloneProbe();
            JSONObject payload = buildSimplePayload(requestId, action, ok,
                ok ? (start ? "CLONE_PROBE_STARTED" : "CLONE_PROBE_RESULT") : "CLONE_PROBE_UNAVAILABLE",
                ok ? (start ? "45 सेकंड की read-only जांच शुरू। अभी खुद Clone WhatsApp की verified Meta AI चैट खोलें; कुछ सेकंड बाद बनी image खोलकर download toolbar दिखाएँ; फिर JARVIS लौटें।"
                    : "नीचे जांच के परिणाम हैं। किसी prompt को भेजा या डाउनलोड नहीं किया गया।")
                    : "Accessibility service चालू करें या चल रही जांच खत्म होने दें।");
            try { payload.put("cloneProbe", WhatsAppCloneAccessProbe.result()); } catch (JSONException ignored) {}
            deliverResponse(replyProxy, payload);
        });
    }

    private void handleMetaImageSource(JSONObject json, String requestId, String action,
                                       JavaScriptReplyProxy replyProxy) {
        final String projectId = boundText(json.optString("projectId", ""), 64);
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            TaskEngine engine = runtime.getTaskEngine();
            ProjectRepository repo = runtime.getProjectRepository();
            if (projectId.isEmpty() || !isWaitingImageStep(engine.getSnapshot(), projectId)) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "NOT_WAITING_IMAGE_STEP", "Active project Step 6 WAITING_USER होना चाहिए।"));
                return;
            }
            if (ACTION_NATIVE_META_SOURCE.equals(action)) {
                WhatsAppCloneAccessProbe.cancel();
                WhatsAppCloneVisualSaver.cancel();
                WhatsAppCloneSceneAssist.cancel();
                boolean saved = repo.updateWorkflowArtifacts(projectId, artifacts -> {
                    artifacts.remove(MetaAiSourcePolicy.SOURCE_KEY);
                    artifacts.remove(MetaAiSourcePolicy.MODE_KEY);
                    artifacts.remove("whatsappCloneAutoConfirmedOfficialChat");
                    artifacts.put(MetaAiSourcePolicy.AUTO_FALLBACK_KEY, json.optBoolean("autoFallback", false));
                });
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, saved,
                    saved ? "NATIVE_META_SELECTED" : "SOURCE_SAVE_FAILED",
                    saved ? (json.optBoolean("autoFallback", false) ? "Native Meta AI चुना गया। Native limit पर WhatsApp Meta AI स्वतः खोलने का प्रयास होगा।" : "Native Meta AI चुना गया। Limit reset होने पर Resume दबाएँ।") : "Source save failed."));
                return;
            }
            if(WhatsAppCloneSceneAssist.isRunning()||WhatsAppCloneVisualSaver.isRunning()){
                deliverResponse(replyProxy,buildSimplePayload(requestId,action,false,"CLONE_SESSION_RUNNING","Scene Assist / Visual Save चल रहा है; पहले result देखें।"));
                return;
            }
            MetaAiStepAutomation.ClonePrompt next = MetaAiStepAutomation.prepareClonePrompt(
                repo, new ArtifactVerifier(), projectId);
            if (!next.ok()) {
                deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                    "CLONE_HANDOFF_NOT_READY", next.error));
                return;
            }
            repo.updateWorkflowArtifacts(projectId, artifacts -> {
                try {
                    artifacts.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_MANUAL);
                    artifacts.remove("whatsappCloneAutoConfirmedOfficialChat");
                } catch (JSONException ignored) {}
            });
            activity.runOnUiThread(() -> {
                if (!isWaitingImageStep(engine.getSnapshot(), projectId)) {
                    deliverResponse(replyProxy, buildSimplePayload(requestId, action, false,
                        "NOT_WAITING_IMAGE_STEP", "Step बदल गया है। नया prompt फिर से चुनें।"));
                    return;
                }
                boolean copied = false;
                try {
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("JARVIS Scene " + next.scene, next.prompt));
                        copied = true;
                    }
                } catch (RuntimeException ignored) {
                    // The prompt is also shown in the dashboard for manual selection.
                }
                JSONObject payload = buildSimplePayload(requestId, action, true, "WHATSAPP_CLONE_SELECTED",
                    "Scene " + next.scene + "/" + next.total + (copied ? " prompt copied." : " prompt ready to copy.")
                        + " Clone WhatsApp में verified Meta AI chat खोलें, paste/send करें, image save करें, फिर केवल वही image Import Images से चुनें।");
                try {
                    payload.put("sceneNumber", next.scene);
                    payload.put("totalScenes", next.total);
                    payload.put("prompt", next.prompt);
                    payload.put("copied", copied);
                } catch (JSONException ignored) {}
                deliverResponse(replyProxy, payload);
            });
        });
    }

    public void handleImportedArtifactUris(
        String artifactType,
        String rawProjectId,
        String requestId,
        List<Uri> uris
    ) {
        final String projectId = (rawProjectId == null || rawProjectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : rawProjectId.trim();
        final String safeType = artifactType != null ? artifactType.trim().toLowerCase(Locale.ROOT) : "";
        if (uris == null || uris.isEmpty()) {
            JSONObject cancelled = buildSimplePayload(
                requestId,
                ACTION_PICK_WORKFLOW_ARTIFACTS,
                false,
                "PICKER_CANCELLED",
                "No files selected for " + safeType + "."
            );
            dispatchToDashboard(cancelled);
            return;
        }

        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            ArtifactVerifier verifier = new ArtifactVerifier();
            TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();

            if ("images".equals(safeType)) {
                if (WhatsAppCloneVisualSaver.isRunning() || WhatsAppCloneSceneAssist.isRunning()) {
                    emitWorkflowArtifactsEvent(projectId, repo.loadWorkflowArtifacts(projectId),
                        "Clone Visual Save चल रहा है। Result पूरा होने के बाद import करें।",false);
                    return;
                }
                if (MetaAiSourcePolicy.isClone(repo.loadWorkflowArtifacts(projectId))
                    && (!isWaitingImageStep(engine.getSnapshot(), projectId) || uris.size() != 1)) {
                    String detail = "Clone mode: active waiting Step 6 में सिर्फ वर्तमान scene की एक image चुनें।";
                    emitWorkflowArtifactsEvent(projectId, repo.loadWorkflowArtifacts(projectId), detail, false);
                    return;
                }
                List<ImageArtifactImporter.ImageImportCandidate> candidates = new ArrayList<>();
                for (int i = 0; i < uris.size(); i++) {
                    Uri uri = uris.get(i);
                    if (uri == null) {
                        continue;
                    }
                    String displayName = (activity instanceof MainActivity)
                        ? ((MainActivity) activity).resolveDisplayName(uri)
                        : "";
                    if (displayName == null || displayName.trim().isEmpty()) {
                        displayName = "images_" + System.currentTimeMillis() + "_" + (i + 1);
                    }
                    candidates.add(ImageArtifactImporter.ImageImportCandidate.fromUri(
                        uri,
                        displayName,
                        ImageArtifactImporter.SOURCE_DOCUMENT_PICKER,
                        -1L,
                        0L
                    ));
                }

                ImageArtifactImporter importer = new ImageArtifactImporter(activity, repo, verifier);
                ImageArtifactImporter.ImportBatchResult batch = importer.importAndVerifyImages(projectId, candidates);

                // A verified image import is the handoff signal for the current Meta AI scene.
                // Recheck the waiting Step 6: MetaAiStepAutomation derives its next prompt index
                // from verified image artifacts, so already-imported scenes are never resubmitted.
                boolean ok = (batch.updated && batch.importedCount > 0)
                    || (batch.skippedDuplicateCount > 0 && batch.totalVerifiedCount > 0);
                if (ok) {
                    TaskModels.TaskSnapshot before = engine.getSnapshot();
                    TaskModels.TaskStepRecord currentStep = before.currentTask != null
                        ? before.currentTask.getCurrentStep()
                        : null;
                    if (before.currentTask != null
                        && projectId.equals(before.currentTask.projectId)
                        && before.currentTask.state == TaskModels.TaskState.WAITING_USER
                        && currentStep != null
                        && TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION.name()
                            .equals(currentStep.stepKey)) {
                        engine.recheckWaitingStep(
                            "Imported & verified " + batch.totalVerifiedCount
                                + " Meta AI image(s); continue with the next unprocessed scene."
                        );
                    }
                }
                JSONObject latestArtifacts = repo.loadWorkflowArtifacts(projectId);
                String detail;
                if (batch.importedCount > 0) {
                    detail = "Verified & saved " + batch.importedCount + " new image artifact(s)"
                        + (batch.skippedDuplicateCount > 0 ? (" (skipped " + batch.skippedDuplicateCount + " duplicate)") : "")
                        + (!batch.failureNotes.isEmpty() ? (" (Skipped invalid: " + batch.failureNotes + ")") : ".");
                } else if (batch.skippedDuplicateCount > 0 && batch.totalVerifiedCount > 0) {
                    detail = "Selected image(s) already verified in artifacts/images (" + batch.skippedDuplicateCount + " duplicate skipped).";
                } else if (!batch.failureNotes.isEmpty()) {
                    detail = "Artifact verification failed: " + batch.failureNotes;
                } else {
                    detail = "No valid images imported.";
                }

                JSONObject payload = buildTaskControlPayload(
                    requestId,
                    ACTION_PICK_WORKFLOW_ARTIFACTS,
                    ok,
                    ok ? "ARTIFACTS_VERIFIED" : "ARTIFACT_VERIFICATION_FAILED",
                    detail,
                    engine.getSnapshot()
                );
                try {
                    if (latestArtifacts != null) {
                        payload.put("workflowArtifacts", latestArtifacts);
                    }
                } catch (JSONException ignored) {
                }
                dispatchToDashboard(payload);
                emitWorkflowArtifactsEvent(projectId, latestArtifacts, detail, ok);
                return;
            }

            String subDir = "clips".equals(safeType) ? "clips" : "final";
            JSONArray verifiedArray = new JSONArray();
            JSONObject verifiedFinal = null;
            int verifiedCount = 0;
            StringBuilder failureNotes = new StringBuilder();

            for (int i = 0; i < uris.size(); i++) {
                Uri uri = uris.get(i);
                if (uri == null) {
                    continue;
                }
                String displayName = (activity instanceof MainActivity)
                    ? ((MainActivity) activity).resolveDisplayName(uri)
                    : "";
                if (displayName == null || displayName.trim().isEmpty()) {
                    displayName = safeType + "_" + System.currentTimeMillis() + "_" + (i + 1);
                }
                String prefixedName = System.currentTimeMillis() + "_" + (i + 1) + "_" + displayName;
                File savedFile = null;
                try {
                    savedFile = repo.saveArtifactFromUri(activity, projectId, subDir, prefixedName, uri);
                    ArtifactVerifier.ArtifactCheckResult check = "clips".equals(safeType)
                        ? verifier.verifyVideoClipFile(savedFile, "")
                        : verifier.verifyFinalMp4Output(savedFile, "");
                    if (!check.verified) {
                        if (savedFile != null && savedFile.exists()) {
                            savedFile.delete();
                        }
                        if (failureNotes.length() > 0) {
                            failureNotes.append("; ");
                        }
                        failureNotes.append(displayName).append(": ").append(check.detail);
                        continue;
                    }

                    JSONObject meta = check.toJson();
                    meta.put("fileName", displayName);
                    meta.put("relativePath", "artifacts/" + subDir + "/" + savedFile.getName());
                    meta.put("verifiedAtMs", System.currentTimeMillis());

                    if ("final_mp4".equals(safeType)) {
                        verifiedFinal = meta;
                        verifiedCount = 1;
                        break;
                    } else {
                        verifiedArray.put(meta);
                        verifiedCount++;
                    }
                } catch (IOException | SecurityException | JSONException e) {
                    if (savedFile != null && savedFile.exists()) {
                        savedFile.delete();
                    }
                    if (failureNotes.length() > 0) {
                        failureNotes.append("; ");
                    }
                    failureNotes.append(displayName).append(": ").append(e.getMessage());
                }
            }

            final int finalVerifiedCount = verifiedCount;
            final JSONObject finalVideoMeta = verifiedFinal;
            int newClipCount = 0;
            int duplicateClipCount = 0;
            int totalClipCount = 0;
            boolean updated = false;

            if ("clips".equals(safeType)) {
                JSONObject previousArtifacts = repo.loadWorkflowArtifacts(projectId);
                JSONArray previousClips = previousArtifacts != null
                    ? previousArtifacts.optJSONArray("generatedClips")
                    : null;
                ProjectRepository.ClipMergeResult merge =
                    ProjectRepository.mergeClipArtifacts(previousClips, verifiedArray);
                final JSONArray finalMergedClips = merge.mergedClips;
                newClipCount = merge.appendedCount;
                duplicateClipCount = merge.duplicateCount;
                totalClipCount = finalMergedClips.length();
                for (String duplicatePath : merge.duplicatePaths) {
                    File duplicateFile = repo.resolveArtifactFile(projectId, duplicatePath);
                    if (duplicateFile != null && duplicateFile.exists()) duplicateFile.delete();
                }
                if (newClipCount > 0 || duplicateClipCount > 0) {
                    updated = repo.updateWorkflowArtifacts(projectId, art ->
                        art.put("generatedClips", finalMergedClips)
                    );
                }
            } else if ("final_mp4".equals(safeType) && finalVerifiedCount > 0 && finalVideoMeta != null) {
                updated = repo.updateWorkflowArtifacts(projectId, art ->
                    art.put("finalExportedVideo", finalVideoMeta)
                );
            }

            int totalVerifiedCount = "clips".equals(safeType)
                ? totalClipCount
                : finalVerifiedCount;
            if (updated && totalVerifiedCount > 0) {
                TaskModels.TaskSnapshot snap = engine.getSnapshot();
                TaskModels.TaskStepRecord cur = snap.currentTask != null
                    ? snap.currentTask.getCurrentStep()
                    : null;
                if (snap.currentTask != null
                    && snap.currentTask.state == TaskModels.TaskState.WAITING_USER
                    && cur != null) {
                    if ("clips".equals(safeType)
                        && TaskModels.ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name().equals(cur.stepKey)) {
                        engine.recheckWaitingStep(
                            "Imported & verified " + totalVerifiedCount + " video clip(s) in scene order."
                        );
                    } else if ("final_mp4".equals(safeType)
                        && TaskModels.ProductionStepType.VN_EDITOR_HANDOFF.name().equals(cur.stepKey)) {
                        engine.confirmWaitingStep("Final MP4 imported & queued for Step 9 verification.");
                    } else if ("final_mp4".equals(safeType)
                        && TaskModels.ProductionStepType.FINAL_OUTPUT_VERIFICATION.name().equals(cur.stepKey)) {
                        engine.recheckWaitingStep("Final MP4 imported for Step 9 verification.");
                    }
                }
            }

            JSONObject latestArtifacts = repo.loadWorkflowArtifacts(projectId);
            boolean ok = "clips".equals(safeType)
                ? (newClipCount > 0 || duplicateClipCount > 0)
                : finalVerifiedCount > 0;
            String detail;
            if ("clips".equals(safeType) && newClipCount > 0) {
                detail = "Verified & saved " + newClipCount + " new video clip(s); "
                    + totalClipCount + " total scene clip(s) now stored in order."
                    + (duplicateClipCount > 0 ? (" Skipped " + duplicateClipCount + " duplicate clip(s).") : "");
            } else if ("clips".equals(safeType) && duplicateClipCount > 0) {
                detail = "Selected clip(s) were already verified; " + totalClipCount
                    + " total scene clip(s) remain stored in order.";
            } else if ("final_mp4".equals(safeType) && finalVerifiedCount > 0) {
                detail = "Verified & saved final MP4 export.";
            } else if (failureNotes.length() > 0) {
                detail = "Artifact verification failed: " + failureNotes;
            } else {
                detail = "No valid artifacts imported.";
            }
            if ("clips".equals(safeType) && failureNotes.length() > 0) {
                detail += " Skipped invalid clips: " + failureNotes + ".";
            }

            JSONObject payload = buildTaskControlPayload(
                requestId,
                ACTION_PICK_WORKFLOW_ARTIFACTS,
                ok,
                ok ? "ARTIFACTS_VERIFIED" : "ARTIFACT_VERIFICATION_FAILED",
                detail,
                engine.getSnapshot()
            );
            try {
                if (latestArtifacts != null) {
                    payload.put("workflowArtifacts", latestArtifacts);
                }
                if ("clips".equals(safeType)) {
                    payload.put("newClipCount", newClipCount);
                    payload.put("totalClipCount", totalClipCount);
                }
            } catch (JSONException ignored) {
            }
            dispatchToDashboard(payload);
            emitWorkflowArtifactsEvent(projectId, latestArtifacts, detail, ok);
        });
    }

    private void handleRequestMediaPermission(
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        MediaPermissionHelper.PermissionStatus currentStatus =
            MediaPermissionHelper.checkMediaPermission(activity);
        boolean hasVideo = MediaPermissionHelper.hasVideoReadPermission(activity);
        if (currentStatus == MediaPermissionHelper.PermissionStatus.FULL_GRANTED && hasVideo) {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            runtime.onMediaPermissionUpdated();
            JSONObject payload = buildTaskControlPayload(
                requestId,
                action,
                true,
                "MEDIA_PERMISSION_GRANTED",
                "Media Photos & Videos permission already granted; checking workflow step.",
                runtime.getTaskEngine().getSnapshot()
            );
            deliverResponse(replyProxy, payload);
            return;
        }
        if (!(activity instanceof MainActivity)) {
            deliverResponse(
                replyProxy,
                buildErrorPayload(requestId, action, "PERMISSION_UI_UNAVAILABLE", "MainActivity permission UI unavailable.")
            );
            return;
        }
        boolean prompted = ((MainActivity) activity).requestMediaPermissionsForWorkflow();
        TaskEngine engine = JarvisAgentRuntime.getInstance(activity).getTaskEngine();
        JSONObject payload = buildTaskControlPayload(
            requestId,
            action,
            prompted,
            prompted ? "MEDIA_PERMISSION_REQUESTED" : "MEDIA_PERMISSION_UNAVAILABLE",
            prompted
                ? "Android Media Photos & Videos permission dialog opened."
                : "Could not open Android Media Photos & Videos permission dialog.",
            engine.getSnapshot()
        );
        deliverResponse(replyProxy, payload);
    }

    private void handleReeditFinalVideo(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        if(!json.optBoolean("confirmed",false)){
            deliverResponse(replyProxy,buildErrorPayload(requestId,action,"REEDIT_CONFIRMATION_REQUIRED","Confirm final re-edit first."));
            return;
        }
        ioExecutor.execute(()->{
            JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo=runtime.getProjectRepository();
            TaskEngine engine=runtime.getTaskEngine();
            String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
            boolean started=engine.reeditCompletedVideo(id);
            String detail=started?"Sample 4 final re-edit started. Steps 1–7 and original files preserved."
                :"Re-edit is available only for the selected completed project when no other workflow is running. If Step 8 is waiting, use Resume.";
            deliverResponse(replyProxy,buildTaskControlPayload(requestId,action,started,
                started?"RUNNING":"REEDIT_NOT_READY",detail,engine.getSnapshot()));
        });
    }

    private void handlePreviewSample3D(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final List<Integer> requestedScenes=new ArrayList<>();
        JSONArray arr=json.optJSONArray("sceneNumbers");
        if(arr!=null){
            for(int i=0;i<arr.length()&&requestedScenes.size()<Sample4QualityPreviewService.MAX_PREVIEW_SCENES;i++){
                int s=arr.optInt(i,0);
                if(s>0)requestedScenes.add(s);
            }
        }
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JarvisAlignmentJobManager jobs=JarvisAlignmentJobManager.getInstance(activity);
                JarvisAlignmentJobManager.JobRecord job=jobs.enqueuePreviewSample3D(id,requestedScenes);
                JSONObject resp=buildTaskControlPayload(requestId,action,true,job.state,job.detail,runtime.getTaskEngine().getSnapshot());
                resp.put("accepted",true);
                resp.put("projectId",id);
                resp.put("jobId",job.jobId);
                resp.put("state",job.state);
                resp.put("job",job.toJson());
                resp.put("alignment",jobs.buildStatusSnapshot(id,job.jobId));
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"PREVIEW_ENQUEUE_FAILED","Could not queue Quality Preview: "+e.getMessage()));
            }
        });
    }

    private void handleGetLatestPreview(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JSONObject recovered=Sample4PreviewAccessService.recoverLatestPreview(repo,new ArtifactVerifier(),id);
                String status=recovered!=null?"PREVIEW_READY":"PREVIEW_NOT_FOUND";
                String detail=recovered!=null
                    ?recovered.optString("detail","Verified preview video ready: "+recovered.optString("fileName","preview.mp4"))
                    :"No verified preview video found for this project yet.";
                JSONObject resp=buildTaskControlPayload(requestId,action,true,status,detail,runtime.getTaskEngine().getSnapshot());
                try{
                    resp.put("projectId",id);
                    resp.put("preview",recovered!=null?recovered:JSONObject.NULL);
                    resp.put("alignment",JarvisAlignmentJobManager.getInstance(activity).buildStatusSnapshot(id,""));
                }catch(JSONException ignored){}
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"PREVIEW_LOOKUP_FAILED","Could not check preview videos: "+e.getMessage()));
            }
        });
    }

    private void handleGetAlignmentStatus(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JSONObject statusJson=JarvisAlignmentJobManager.getInstance(activity).buildStatusSnapshot(id,"");
                JSONObject modelObj=statusJson.optJSONObject("model");
                String modelStatus=modelObj!=null?modelObj.optString("status",HindiAlignmentModelManager.STATUS_NOT_INSTALLED):HindiAlignmentModelManager.STATUS_NOT_INSTALLED;
                String detail=statusJson.optBoolean("cacheValid",false)
                    ?("Cached alignment ready ("+statusJson.optString("cachedMethod","")+", "+Math.round(statusJson.optDouble("cachedExactWordRatio",0.0)*100)+"% exact)")
                    :(modelObj!=null?modelObj.optString("detail","Offline Hindi model not installed."):"Offline Hindi model not installed.");
                JSONObject resp=buildTaskControlPayload(requestId,action,true,modelStatus,detail,runtime.getTaskEngine().getSnapshot());
                resp.put("projectId",id);
                resp.put("alignment",statusJson);
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"ALIGNMENT_STATUS_FAILED","Could not read alignment status: "+e.getMessage()));
            }
        });
    }

    private void handlePrepareHindiAlignment(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final boolean allowDownload=json.optBoolean("allowModelDownload",true);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JarvisAlignmentJobManager jobs=JarvisAlignmentJobManager.getInstance(activity);
                JarvisAlignmentJobManager.JobRecord job=jobs.enqueuePrepareAlignment(id,allowDownload);
                JSONObject resp=buildTaskControlPayload(requestId,action,true,job.state,job.detail,runtime.getTaskEngine().getSnapshot());
                resp.put("accepted",true);
                resp.put("projectId",id);
                resp.put("jobId",job.jobId);
                resp.put("state",job.state);
                resp.put("job",job.toJson());
                resp.put("alignment",jobs.buildStatusSnapshot(id,job.jobId));
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"ALIGNMENT_ENQUEUE_FAILED","Could not queue Hindi alignment: "+e.getMessage()));
            }
        });
    }

    private void handleGetJobStatus(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final String jobId=sanitizeRequestId(json.optString("jobId",""));
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JSONObject snap=JarvisAlignmentJobManager.getInstance(activity).buildStatusSnapshot(id,jobId);
                JSONObject jobObj=snap.optJSONObject("job");
                String state=jobObj!=null?jobObj.optString("state","IDLE"):"IDLE";
                String detail=jobObj!=null?jobObj.optString("detail","No active job."):"No active job.";
                JSONObject resp=buildTaskControlPayload(requestId,action,true,state,detail,runtime.getTaskEngine().getSnapshot());
                resp.put("projectId",id);
                resp.put("jobId",jobObj!=null?jobObj.optString("jobId",jobId):jobId);
                resp.put("state",state);
                if(jobObj!=null)resp.put("job",jobObj);
                resp.put("alignment",snap);
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"JOB_STATUS_FAILED","Could not read job status: "+e.getMessage()));
            }
        });
    }

    private void handleCancelJob(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String jobId=sanitizeRequestId(json.optString("jobId",""));
        final String requestedId=boundText(json.optString("projectId",""),64);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                JarvisAlignmentJobManager jobs=JarvisAlignmentJobManager.getInstance(activity);
                boolean cancelled=!jobId.isEmpty()&&jobs.cancelJob(jobId);
                JSONObject snap=jobs.buildStatusSnapshot(id,jobId);
                JSONObject resp=buildTaskControlPayload(requestId,action,true,cancelled?"CANCELLED":"NOT_ACTIVE",
                    cancelled?"Background job cancelled.":"Job already finished or not found.",runtime.getTaskEngine().getSnapshot());
                resp.put("projectId",id);
                resp.put("jobId",jobId);
                resp.put("cancelled",cancelled);
                resp.put("alignment",snap);
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"JOB_CANCEL_FAILED","Could not cancel job: "+e.getMessage()));
            }
        });
    }

    private void handlePlayPreview(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final String requestedFile=boundText(json.optString("fileName",""),128);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                File previewFile=Sample4PreviewAccessService.resolveVerifiedPreviewFile(repo,new ArtifactVerifier(),id,requestedFile);
                Intent playIntent=Sample4PreviewAccessService.buildPlayIntent(activity,id,previewFile,previewFile.getName());
                launchActivityOnUiThread(playIntent);
                JSONObject resp=buildTaskControlPayload(requestId,action,true,"PLAYER_OPENED",
                    "Playing preview: "+previewFile.getName(),runtime.getTaskEngine().getSnapshot());
                try{
                    resp.put("projectId",id);
                    resp.put("fileName",previewFile.getName());
                }catch(JSONException ignored){}
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"PLAY_PREVIEW_FAILED","Could not play preview video: "+e.getMessage()));
            }
        });
    }

    private void handleSharePreview(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final String requestedFile=boundText(json.optString("fileName",""),128);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                File previewFile=Sample4PreviewAccessService.resolveVerifiedPreviewFile(repo,new ArtifactVerifier(),id,requestedFile);
                Intent chooser=Sample4PreviewAccessService.buildShareIntent(activity,previewFile,previewFile.getName());
                launchActivityOnUiThread(chooser);
                JSONObject resp=buildTaskControlPayload(requestId,action,true,"SHARE_OPENED",
                    "Share chooser opened for "+previewFile.getName(),runtime.getTaskEngine().getSnapshot());
                try{
                    resp.put("projectId",id);
                    resp.put("fileName",previewFile.getName());
                }catch(JSONException ignored){}
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"SHARE_PREVIEW_FAILED","Could not share preview video: "+e.getMessage()));
            }
        });
    }

    private void handleSavePreviewToGallery(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final String requestedFile=boundText(json.optString("fileName",""),128);
        ioExecutor.execute(()->{
            try{
                JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
                ProjectRepository repo=runtime.getProjectRepository();
                ArtifactVerifier verifier=new ArtifactVerifier();
                String id=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
                File previewFile=Sample4PreviewAccessService.resolveVerifiedPreviewFile(repo,verifier,id,requestedFile);
                String sha=ProjectRepository.computeSha256Hex(previewFile);
                Sample4PreviewGalleryPublisher.PublishResult pub=
                    new Sample4PreviewGalleryPublisher(activity).publish(previewFile,previewFile.getName(),sha);
                Sample4PreviewAccessService.persistGalleryResult(repo,id,previewFile.getName(),pub);
                JSONObject updated=Sample4PreviewAccessService.recoverLatestPreview(repo,verifier,id);
                String status=pub.reusedExisting?"GALLERY_ALREADY_SAVED":"GALLERY_SAVED";
                String detail=pub.reusedExisting
                    ?"Already saved in Gallery (no duplicate created): "+pub.relativePath
                    :"Saved and verified in Gallery: "+pub.relativePath+" ("+pub.width+"x"+pub.height+", "+(pub.durationMs/1000L)+"s)";
                JSONObject resp=buildTaskControlPayload(requestId,action,true,status,detail,runtime.getTaskEngine().getSnapshot());
                try{
                    resp.put("projectId",id);
                    resp.put("fileName",previewFile.getName());
                    resp.put("galleryPath",pub.relativePath);
                    resp.put("galleryUri",pub.uri);
                    resp.put("reusedExisting",pub.reusedExisting);
                    if(updated!=null)resp.put("preview",updated);
                }catch(JSONException ignored){}
                deliverResponse(replyProxy,resp);
            }catch(Exception e){
                deliverResponse(replyProxy,buildErrorPayload(requestId,action,"SAVE_GALLERY_FAILED","Could not save preview to Gallery: "+e.getMessage()));
            }
        });
    }

    private void launchActivityOnUiThread(Intent intent) throws Exception {
        final java.util.concurrent.CountDownLatch latch=new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<Exception> err=new java.util.concurrent.atomic.AtomicReference<>(null);
        activity.runOnUiThread(()->{
            try{
                if(activity.isFinishing()||activity.isDestroyed()){
                    err.set(new IllegalStateException("App screen is not active."));
                    return;
                }
                activity.startActivity(intent);
            }catch(Exception e){
                err.set(e);
            }finally{
                latch.countDown();
            }
        });
        if(!latch.await(3L,java.util.concurrent.TimeUnit.SECONDS)){
            throw new IllegalStateException("Timed out waiting to open screen.");
        }
        if(err.get()!=null){
            throw err.get();
        }
    }

    private void handleSwitchVideoMode(JSONObject json,String requestId,String action,JavaScriptReplyProxy replyProxy) {
        final String requestedId=boundText(json.optString("projectId",""),64);
        final boolean local=json.optBoolean("local",true);
        final boolean redoAll=json.optBoolean("redoAll",false);
        if(!json.optBoolean("confirmed",false)) {
            deliverResponse(replyProxy,buildErrorPayload(requestId,action,"MODE_CONFIRMATION_REQUIRED","Confirm the video mode first."));
            return;
        }
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo=runtime.getProjectRepository();
            TaskEngine engine=runtime.getTaskEngine();
            String projectId=requestedId.isEmpty()?repo.getActiveProjectId():requestedId;
            boolean switched=engine.switchVideoModeAtWaitingStep(repo,projectId,local,redoAll);
            if(!switched) {
                deliverResponse(replyProxy,buildTaskControlPayload(requestId,action,false,"VIDEO_MODE_SWITCH_NOT_READY",
                    "Video mode can be changed only while the active project is WAITING_USER at Step 7.",engine.getSnapshot()));
                return;
            }
            String message=local?"Original Image Animation selected; rendering remaining verified source images locally."
                :"Google Flow mode selected; resuming pending scenes.";
            engine.recheckOrRetryProjectStep(projectId,message);
            JSONObject artifacts=repo.loadWorkflowArtifacts(projectId);
            JSONObject response=buildTaskControlPayload(requestId,action,true,"VIDEO_MODE_SWITCHED",message,engine.getSnapshot());
            try {response.put("workflowArtifacts",artifacts);response.put("flowReport",GoogleFlowSceneModels.buildFlowReport(artifacts));}
            catch(JSONException ignored){}
            deliverResponse(replyProxy,response);
            emitWorkflowArtifactsEvent(projectId,artifacts,message,true);
        });
    }

    private void handleRetryFlowScene(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String requestedId = boundText(json.optString("projectId", ""), 64);
        final int requestedScene = json.optInt("sceneNumber", 0);
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo = runtime.getProjectRepository();
            TaskEngine engine = runtime.getTaskEngine();
            String projectId = requestedId.isEmpty() ? repo.getActiveProjectId() : requestedId;
            JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
            int sceneNumber = requestedScene > 0
                ? requestedScene
                : GoogleFlowSceneModels.findFirstFailedScene(artifacts);
            if (sceneNumber < 1) {
                deliverResponse(replyProxy, buildTaskControlPayload(
                    requestId, action, false, "NO_FAILED_SCENE",
                    "Retry करने के लिए कोई pending या failed Google Flow scene नहीं मिला।",
                    engine.getSnapshot()
                ));
                return;
            }
            boolean prepared = GoogleFlowSceneModels.prepareSceneRetry(repo, projectId, sceneNumber);
            if (!prepared) {
                deliverResponse(replyProxy, buildTaskControlPayload(
                    requestId, action, false, "RETRY_PREPARE_FAILED",
                    "Scene " + sceneNumber + " retry state अपडेट नहीं हो सका।",
                    engine.getSnapshot()
                ));
                return;
            }
            boolean woken = engine.recheckOrRetryProjectStep(
                projectId,
                "Retrying Google Flow Scene " + sceneNumber + " (completed clips preserved)."
            );
            JSONObject updatedArtifacts = repo.loadWorkflowArtifacts(projectId);
            JSONObject flowReport = GoogleFlowSceneModels.buildFlowReport(updatedArtifacts);
            String detail = "Scene " + sceneNumber + " retry तैयार है।"
                + (woken ? " Google Flow step दोबारा चल रहा है।" : " Run Workflow / Resume दबाकर आगे बढ़ाएँ।");
            JSONObject payload = buildTaskControlPayload(
                requestId, action, true, "FLOW_SCENE_RETRY_QUEUED", detail, engine.getSnapshot()
            );
            try {
                payload.put("sceneNumber", sceneNumber);
                if (updatedArtifacts != null) payload.put("workflowArtifacts", updatedArtifacts);
                payload.put("flowReport", flowReport);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
            emitWorkflowArtifactsEvent(projectId, updatedArtifacts, detail, true);
        });
    }

    private void handleSkipFlowScene(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String requestedId = boundText(json.optString("projectId", ""), 64);
        final int requestedScene = json.optInt("sceneNumber", 0);
        final boolean confirmed = json.optBoolean("confirmed", false);
        if (!confirmed) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId,
                action,
                "SKIP_CONFIRMATION_REQUIRED",
                "Scene skip करने के लिए user confirmation (confirmed=true) आवश्यक है।"
            ));
            return;
        }
        ioExecutor.execute(() -> {
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(activity);
            ProjectRepository repo = runtime.getProjectRepository();
            TaskEngine engine = runtime.getTaskEngine();
            String projectId = requestedId.isEmpty() ? repo.getActiveProjectId() : requestedId;
            JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
            int sceneNumber = requestedScene > 0
                ? requestedScene
                : GoogleFlowSceneModels.findFirstFailedScene(artifacts);
            if (sceneNumber < 1) {
                deliverResponse(replyProxy, buildTaskControlPayload(
                    requestId, action, false, "NO_SCENE_TO_SKIP",
                    "Skip करने के लिए कोई active या failed Google Flow scene नहीं मिला।",
                    engine.getSnapshot()
                ));
                return;
            }
            boolean skipped = GoogleFlowSceneModels.markSceneSkipped(repo, projectId, sceneNumber, true);
            if (!skipped) {
                deliverResponse(replyProxy, buildTaskControlPayload(
                    requestId, action, false, "SKIP_FAILED",
                    "Scene " + sceneNumber + " skip नहीं हो सका।",
                    engine.getSnapshot()
                ));
                return;
            }
            boolean woken = engine.recheckOrRetryProjectStep(
                projectId,
                "Skipped Google Flow Scene " + sceneNumber + " after user confirmation; continuing next scene."
            );
            JSONObject updatedArtifacts = repo.loadWorkflowArtifacts(projectId);
            JSONObject flowReport = GoogleFlowSceneModels.buildFlowReport(updatedArtifacts);
            String detail = "Scene " + sceneNumber + " user confirmation से SKIPPED मार्क किया गया।"
                + (woken ? " अगला Scene जारी है।" : "");
            JSONObject payload = buildTaskControlPayload(
                requestId, action, true, "FLOW_SCENE_SKIPPED", detail, engine.getSnapshot()
            );
            try {
                payload.put("sceneNumber", sceneNumber);
                if (updatedArtifacts != null) payload.put("workflowArtifacts", updatedArtifacts);
                payload.put("flowReport", flowReport);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
            emitWorkflowArtifactsEvent(projectId, updatedArtifacts, detail, true);
        });
    }

    private void handleGetFlowReport(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String requestedId = boundText(json.optString("projectId", ""), 64);
        ioExecutor.execute(() -> {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(activity).getProjectRepository();
            String projectId = requestedId.isEmpty() ? repo.getActiveProjectId() : requestedId;
            JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
            JSONObject flowReport = GoogleFlowSceneModels.buildFlowReport(artifacts);
            JSONObject payload = buildSimplePayload(
                requestId,
                action,
                true,
                "SUCCESS",
                "Google Flow scene report loaded."
            );
            try {
                payload.put("projectId", projectId);
                if (artifacts != null) payload.put("workflowArtifacts", artifacts);
                payload.put("flowReport", flowReport);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    private void emitWorkflowArtifactsEvent(
        String projectId,
        JSONObject workflowArtifacts,
        String detail,
        boolean ok
    ) {
        JSONObject ev = new JSONObject();
        try {
            ev.put("type", "jarvis_workflow_artifacts");
            ev.put("projectId", projectId);
            ev.put("ok", ok);
            ev.put("detail", detail != null ? detail : "");
            if (workflowArtifacts != null) {
                ev.put("workflowArtifacts", workflowArtifacts);
                ev.put("flowReport", GoogleFlowSceneModels.buildFlowReport(workflowArtifacts));
            }
        } catch (JSONException ignored) {
        }
        dispatchToDashboard(ev);
    }

    private JSONObject buildTaskControlPayload(
        String requestId,
        String action,
        boolean ok,
        String code,
        String detail,
        TaskModels.TaskSnapshot snapshot
    ) {
        JSONObject payload = buildSimplePayload(requestId, action, ok, code, detail);
        if (snapshot != null) {
            try {
                payload.put("snapshot", snapshot.toJson());
            } catch (JSONException ignored) {
            }
        }
        return payload;
    }

    private JSONObject buildProjectResponsePayload(
        String requestId,
        String action,
        ProjectRepository.ProjectResult result,
        JSONObject workflowArtifacts
    ) {
        JSONObject payload = buildSimplePayload(requestId, action, result.ok, result.code, result.detail);
        try {
            if (result.project != null) {
                payload.put("project", result.project.toJson());
            }
            if (result.audioVerification != null) {
                payload.put("audioVerification", audioVerificationToJson(result.audioVerification));
            }
            if (result.saveVerification != null) {
                payload.put("saveVerification", result.saveVerification.toJson());
            }
            payload.put("recoveredFromBackup", result.recoveredFromBackup);
            if (result.recoveryDetail != null && !result.recoveryDetail.isEmpty()) {
                payload.put("recoveryDetail", result.recoveryDetail);
            }
            if (workflowArtifacts != null) {
                payload.put("workflowArtifacts", workflowArtifacts);
                payload.put("flowReport", GoogleFlowSceneModels.buildFlowReport(workflowArtifacts));
            }
        } catch (JSONException ignored) {
        }
        return payload;
    }

    private static JSONObject audioVerificationToJson(ProjectRepository.AudioVerificationResult check)
        throws JSONException {
        JSONObject json = new JSONObject();
        json.put("verified", check.verified);
        json.put("status", check.status);
        json.put("expectedSha256", check.expectedSha256);
        json.put("actualSha256", check.actualSha256);
        json.put("sizeBytes", check.sizeBytes);
        json.put("detail", check.detail);
        return json;
    }

    private static String stripDataUrlPrefix(String raw) {
        int comma = raw.indexOf(',');
        if (raw.startsWith("data:") && comma != -1 && comma < 128) {
            return raw.substring(comma + 1);
        }
        return raw;
    }

    private void cleanupUpload(String uploadId) {
        if (uploadId == null || uploadId.isEmpty()) {
            return;
        }
        ChunkUploadState removed = activeUploads.remove(uploadId);
        if (removed != null && removed.tempFile != null && removed.tempFile.exists()) {
            removed.tempFile.delete();
        }
    }

    private static final class ChunkUploadState {
        final File tempFile;
        long totalBytes = 0L;

        ChunkUploadState(File tempFile) {
            this.tempFile = tempFile;
        }
    }

    private JSONObject buildTargetVerificationPayload(String requestId, String action) {
        PackageManager pm = activity != null ? activity.getPackageManager() : null;
        boolean chatGptInstalled = pm != null
            && pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_CHATGPT) != null;
        boolean googleFlowInstalled = pm != null
            && pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_GOOGLE_FLOW) != null;
        String verifiedMetaAi = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "meta_ai");
        String detectedMetaAi = resolveInstalledMetaAiPackage(activity);
        String verifiedVn = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "vn_editor");

        JSONObject payload = new JSONObject();
        try {
            payload.put("type", "jarvis_bridge_response");
            payload.put("action", action);
            if (!requestId.isEmpty()) {
                payload.put("requestId", requestId);
            }
            payload.put("ok", true);
            payload.put("code", "SUCCESS");
            payload.put("chatGptPackage", JarvisAccessibilityService.PKG_CHATGPT);
            payload.put("chatGptLaunchable", chatGptInstalled);
            payload.put("chromePackage", JarvisAccessibilityService.PKG_CHROME);
            payload.put("googleFlowPackage", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            payload.put("googleFlowLaunchable", googleFlowInstalled);
            payload.put("googleFlowLaunchMode", googleFlowInstalled ? "native_app" : "chrome_web_fallback");
            payload.put("metaAiVerifiedPackage", verifiedMetaAi);
            payload.put("metaAiDetectedPackage", detectedMetaAi);
            payload.put("metaAiLaunchable", !detectedMetaAi.isEmpty());
            payload.put("vnEditorVerifiedPackage", verifiedVn);
            String metaSummary = !detectedMetaAi.isEmpty()
                ? ("detected app (" + detectedMetaAi + ")")
                : (!verifiedMetaAi.isEmpty()
                    ? ("verified (" + verifiedMetaAi + ", not launchable)")
                    : "not installed/verified (expected " + PKG_META_AI_OFFICIAL + ")");
            payload.put(
                "detail",
                "ChatGPT (" + JarvisAccessibilityService.PKG_CHATGPT + "): "
                    + (chatGptInstalled ? "detected" : "not detected via PackageManager")
                    + " | Google Flow (" + JarvisAccessibilityService.PKG_GOOGLE_FLOW + "): "
                    + (googleFlowInstalled ? "native app detected" : "not detected; Chrome web fallback")
                    + " | Meta AI app: " + metaSummary
                    + " | VN Editor: " + (verifiedVn.isEmpty() ? "unverified (check App Info on device to verify package ID)" : verifiedVn)
            );
        } catch (JSONException ignored) {
        }
        return payload;
    }

    private static Float readOptionalFloat(JSONObject json, String key) {
        if (!json.has(key) || json.isNull(key)) {
            return null;
        }
        double value = json.optDouble(key, Double.NaN);
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return null;
        }
        return (float) value;
    }

    private void deliverActionResult(
        JavaScriptReplyProxy replyProxy,
        String requestId,
        String action,
        JarvisAccessibilityService.ActionResult result
    ) {
        JSONObject payload = result.toJson();
        try {
            payload.put("type", "jarvis_bridge_response");
            payload.put("action", action);
            if (!requestId.isEmpty()) {
                payload.put("requestId", requestId);
            }
        } catch (JSONException ignored) {
        }
        deliverResponse(replyProxy, payload);
    }

    private void deliverResponse(JavaScriptReplyProxy replyProxy, JSONObject payload) {
        if (payload == null) {
            return;
        }
        if (replyProxy != null && activity != null) {
            activity.runOnUiThread(() -> {
                sendReplyOnUiThread(replyProxy, payload);
                dispatchToDashboardImmediate(payload);
            });
            return;
        }
        if (replyProxy != null) {
            sendReplyOnUiThread(replyProxy, payload);
        }
        dispatchToDashboard(payload);
    }

    private void sendReplyOnUiThread(JavaScriptReplyProxy replyProxy, JSONObject payload) {
        if (replyProxy == null || payload == null) {
            return;
        }
        try {
            replyProxy.postMessage(payload.toString());
        } catch (RuntimeException e) {
            Log.w(TAG, "replyProxy.postMessage failed: " + e.getClass().getSimpleName());
        }
    }

    private void dispatchToDashboard(JSONObject payload) {
        if (payload == null || activity == null) {
            return;
        }
        if (attachedWebView.get() == null) {
            return;
        }
        activity.runOnUiThread(() -> dispatchToDashboardImmediate(payload));
    }

    private void dispatchToDashboardImmediate(JSONObject payload) {
        if (payload == null) {
            return;
        }
        WebView current = attachedWebView.get();
        if (current == null) {
            return;
        }
        String currentUrl = current.getUrl();
        Uri parsed = currentUrl != null ? Uri.parse(currentUrl) : null;
        if (!isTrustedDashboardUri(parsed)) {
            return;
        }
        String serialized = payload.toString();
        String js = "window.__jarvisOnBridgeMessage && window.__jarvisOnBridgeMessage("
            + JSONObject.quote(serialized)
            + ");";
        current.evaluateJavascript(js, null);
    }

    private JSONObject buildSimplePayload(
        String requestId,
        String action,
        boolean ok,
        String code,
        String detail
    ) {
        JSONObject json = new JSONObject();
        try {
            json.put("type", "jarvis_bridge_response");
            json.put("action", action != null ? action : "");
            if (requestId != null && !requestId.isEmpty()) {
                json.put("requestId", requestId);
            }
            json.put("ok", ok);
            json.put("code", code != null ? code : "");
            json.put("detail", detail != null ? detail : "");
        } catch (JSONException ignored) {
        }
        return json;
    }

    private JSONObject buildOpenTargetPayload(
        String requestId,
        String action,
        BridgeResult result
    ) {
        JSONObject json = buildSimplePayload(
            requestId,
            action,
            result != null && result.ok,
            result != null ? result.code : "ACTION_FAILED",
            result != null ? result.detail : "No launch result."
        );
        if (result != null) {
            try {
                json.put("launched", result.ok);
                if (!result.targetPackage.isEmpty()) {
                    json.put("targetPackage", result.targetPackage);
                }
                if (!result.launchMethod.isEmpty()) {
                    json.put("launchMethod", result.launchMethod);
                }
                if (result.ok) {
                    json.put("foregroundVerified", result.foregroundVerified);
                }
            } catch (JSONException ignored) {
            }
        }
        return json;
    }

    private JSONObject buildErrorPayload(
        String requestId,
        String action,
        String code,
        String detail
    ) {
        return buildSimplePayload(requestId, action, false, code, detail);
    }

    interface PackageLaunchResolver {
        boolean isLaunchable(String packageName);
    }

    static String resolveInstalledMetaAiPackage(
        String verifiedMetaAiPackage,
        PackageLaunchResolver resolver
    ) {
        if (resolver == null) {
            return "";
        }
        if (verifiedMetaAiPackage != null) {
            String verified = verifiedMetaAiPackage.trim();
            if (!verified.isEmpty()
                && JarvisAccessibilityService.isValidAndroidPackageFormat(verified)
                && !JarvisAccessibilityService.isDisallowedPackage(verified)
                && resolver.isLaunchable(verified)) {
                return verified;
            }
        }
        for (String candidate : META_AI_NATIVE_CANDIDATES) {
            if (resolver.isLaunchable(candidate)) {
                return candidate;
            }
        }
        return "";
    }

    static String resolveInstalledMetaAiPackage(Context context) {
        if (context == null) {
            return "";
        }
        final PackageManager pm = context.getPackageManager();
        if (pm == null) {
            return "";
        }
        String verified = JarvisAccessibilityService.getVerifiedTargetPackage(context, "meta_ai");
        return resolveInstalledMetaAiPackage(
            verified,
            pkg -> {
                if (pkg == null || pkg.isEmpty()) {
                    return false;
                }
                try {
                    pm.getPackageInfo(pkg, 0);
                    return true;
                } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                    return false;
                } catch (RuntimeException ignored) {
                    return false;
                }
            }
        );
    }

    static BridgeResult evaluateMetaAiLaunch(
        boolean a11yRegistered,
        boolean a11yEnabled,
        boolean a11yConnected,
        boolean a11yInterrupted,
        String resolvedPkg,
        boolean startSucceeded,
        String startError,
        String observedForegroundPkg,
        String jarvisPackageName
    ) {
        if (!a11yRegistered) {
            return BridgeResult.error(CODE_SERVICE_NOT_REGISTERED, DIAGNOSTIC_UNAVAILABLE_DETAIL);
        }
        if (!a11yEnabled) {
            return BridgeResult.error(
                "SERVICE_DISABLED",
                "JARVIS Accessibility Service बंद है। वास्तविक Meta AI ऐप को Accessibility Bridge से खोलने के लिए पहले Settings में Accessibility चालू करें।"
            );
        }
        if (!a11yConnected || a11yInterrupted) {
            return BridgeResult.error(
                "SERVICE_DISCONNECTED",
                "JARVIS Accessibility Service अभी connected नहीं है। Accessibility कनेक्शन जांचकर दोबारा प्रयास करें।"
            );
        }
        String pkg = resolvedPkg != null ? resolvedPkg.trim() : "";
        if (pkg.isEmpty()) {
            return BridgeResult.error(
                "TARGET_APP_UNAVAILABLE",
                "इस डिवाइस पर वास्तविक Meta AI ऐप (" + PKG_META_AI_OFFICIAL + ") इंस्टॉल या सत्यापित नहीं मिला। कृपया Meta AI ऐप इंस्टॉल करें या App Info से उसका package ID Verify Apps में कन्फर्म करें।"
            );
        }
        if (!startSucceeded) {
            String errSuffix = (startError != null && !startError.trim().isEmpty())
                ? (" (" + startError.trim() + ")")
                : "";
            return BridgeResult.error(
                "ACTION_FAILED",
                "Meta AI ऐप (" + pkg + ") Android से लॉन्च नहीं हो सका" + errSuffix + "।",
                pkg
            );
        }
        String fg = observedForegroundPkg != null ? observedForegroundPkg.trim() : "";
        boolean foregroundVerified = pkg.equals(fg);
        String selfPkg = jarvisPackageName != null ? jarvisPackageName.trim() : "";
        boolean stuckOnSelf = !fg.isEmpty()
            && ((fg.equals(selfPkg) && !selfPkg.isEmpty()) || fg.startsWith("com.jarvis.ai"));
        if (stuckOnSelf) {
            return BridgeResult.error(
                "TARGET_APP_UNAVAILABLE",
                "Meta AI (" + pkg + ") लॉन्च करने का प्रयास किया गया लेकिन ऐप foreground में नहीं आया (सक्रिय विंडो अभी भी " + fg + " है)।",
                pkg
            );
        }
        String detail = foregroundVerified
            ? ("वास्तविक Meta AI ऐप (" + pkg + ") Android Accessibility Bridge से खुल गया।")
            : ("वास्तविक Meta AI ऐप (" + pkg + ") Android Intent से लॉन्च किया गया।");
        return BridgeResult.success(detail, pkg, "native_app", foregroundVerified);
    }

    private void handleRunMetaAiImageTest(
        JSONObject json,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        if (activity == null) {
            deliverResponse(
                replyProxy,
                buildMetaAiImageTestPayload(
                    requestId,
                    action,
                    MetaAiImageTestRunner.ImageTestResult.error(
                        "ACTION_FAILED",
                        "Activity is unavailable.",
                        "",
                        "",
                        "",
                        false,
                        false,
                        false
                    )
                )
            );
            return;
        }
        final String prompt = boundText(json.optString("prompt", ""), MAX_INPUT_TEXT_LENGTH).trim();
        ioExecutor.execute(() -> {
            String resolvedPkg = resolveInstalledMetaAiPackage(activity);
            if (!resolvedPkg.isEmpty()) {
                String existing = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "meta_ai");
                if (!resolvedPkg.equals(existing)) {
                    JarvisAccessibilityService.confirmVerifiedTargetPackage(activity, "meta_ai", resolvedPkg);
                }
            }
            AutomationDriver driver = new AccessibilityAutomationDriver(activity);
            MetaAiImageTestRunner runner = new MetaAiImageTestRunner(driver);
            MetaAiImageTestRunner.ImageTestResult result = runner.execute(prompt);
            deliverResponse(replyProxy, buildMetaAiImageTestPayload(requestId, action, result));
        });
    }

    private void handleSaveCurrentMetaAiImage(
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        if (activity == null) {
            deliverResponse(replyProxy, buildErrorPayload(
                requestId, action, "ACTION_FAILED", "Activity is unavailable."
            ));
            return;
        }
        ioExecutor.execute(() -> {
            MediaPermissionHelper.PermissionStatus permission =
                MediaPermissionHelper.checkMediaPermission(activity);
            if (permission != MediaPermissionHelper.PermissionStatus.FULL_GRANTED) {
                boolean prompted = activity instanceof MainActivity
                    && ((MainActivity) activity).requestMediaPermissionsForWorkflow();
                JSONObject payload = buildSimplePayload(
                    requestId,
                    action,
                    false,
                    permission == MediaPermissionHelper.PermissionStatus.PARTIAL_USER_SELECTED
                        ? "MEDIA_PERMISSION_PARTIAL"
                        : (prompted ? "MEDIA_PERMISSION_REQUESTED" : "MEDIA_PERMISSION_REQUIRED"),
                    prompted
                        ? "Photos/Images permission dialog opened. Allow all photos, then run Save Current Meta AI Image again."
                        : "Allow full Photos/Images permission in Android Settings, then retry."
                );
                deliverResponse(replyProxy, payload);
                return;
            }

            AutomationDriver driver = new AccessibilityAutomationDriver(activity);
            MetaAiCurrentImageAutoSaver saver = new MetaAiCurrentImageAutoSaver(activity, driver);
            MetaAiCurrentImageAutoSaver.Result result =
                saver.execute(ProjectRepository.DEFAULT_PROJECT_ID);
            JSONObject payload = buildSimplePayload(
                requestId,
                action,
                result.ok,
                result.code,
                result.detail
            );
            try {
                payload.put("importedCount", result.importedCount);
            } catch (JSONException ignored) {
            }
            deliverResponse(replyProxy, payload);
        });
    }

    static JSONObject buildMetaAiImageTestPayload(
        String requestId,
        String action,
        MetaAiImageTestRunner.ImageTestResult result
    ) {
        JSONObject json = new JSONObject();
        try {
            json.put("type", "jarvis_bridge_response");
            json.put("action", action != null ? action : ACTION_RUN_META_AI_IMAGE_TEST);
            if (requestId != null && !requestId.isEmpty()) {
                json.put("requestId", requestId);
            }
            boolean confirmedOk = result != null
                && result.ok
                && result.status == MetaAiImageTestRunner.Status.COMPLETED
                && result.promptEntered
                && result.sendClicked
                && result.uiConfirmed;
            json.put("ok", confirmedOk);
            json.put("status", result != null ? result.status.name() : "ERROR");
            json.put("code", result != null ? result.code : "ACTION_FAILED");
            json.put("detail", result != null ? result.detail : "Unknown Meta AI image test error.");
            if (result != null) {
                if (!result.instruction.isEmpty()) {
                    json.put("instruction", result.instruction);
                }
                if (!result.targetPackage.isEmpty()) {
                    json.put("targetPackage", result.targetPackage);
                }
                if (!result.promptUsed.isEmpty()) {
                    json.put("promptUsed", result.promptUsed);
                }
                json.put("appOpened", result.appOpened);
                json.put("promptEntered", result.promptEntered);
                json.put("sendClicked", result.sendClicked);
                json.put("uiConfirmed", result.uiConfirmed);
                if (!result.confirmationSignal.isEmpty()) {
                    json.put("confirmationSignal", result.confirmationSignal);
                }
            }
        } catch (JSONException ignored) {
        }
        return json;
    }

    private void dispatchOpenTarget(
        String target,
        String query,
        String requestId,
        String action,
        JavaScriptReplyProxy replyProxy
    ) {
        final String key = target != null ? target.trim().toLowerCase(Locale.ROOT) : "";
        if ("meta_ai".equals(key) || "metaai".equals(key)) {
            ioExecutor.execute(() -> {
                BridgeResult result = openMetaAiWithAccessibilityVerification();
                deliverResponse(replyProxy, buildOpenTargetPayload(requestId, action, result));
            });
            return;
        }
        BridgeResult result = openValidatedTarget(target, query);
        deliverResponse(replyProxy, buildOpenTargetPayload(requestId, action, result));
    }

    private BridgeResult openMetaAiWithAccessibilityVerification() {
        if (activity == null) {
            return BridgeResult.error("ACTION_FAILED", "Activity is unavailable.");
        }
        boolean registered = isAccessibilityServiceRegistered(activity);
        if (!registered) {
            return BridgeResult.error(CODE_SERVICE_NOT_REGISTERED, DIAGNOSTIC_UNAVAILABLE_DETAIL);
        }
        JarvisAccessibilityService.ServiceSnapshot snap =
            JarvisAccessibilityService.getStatusSnapshot(activity);
        if (!snap.enabledInSettings || !snap.connected || snap.interrupted) {
            return evaluateMetaAiLaunch(
                true,
                snap.enabledInSettings,
                snap.connected,
                snap.interrupted,
                "",
                false,
                "",
                "",
                activity.getPackageName()
            );
        }

        String resolvedPkg = resolveInstalledMetaAiPackage(activity);
        if (resolvedPkg.isEmpty()) {
            return evaluateMetaAiLaunch(
                true,
                true,
                true,
                false,
                "",
                false,
                "",
                "",
                activity.getPackageName()
            );
        }

        String existingVerified =
            JarvisAccessibilityService.getVerifiedTargetPackage(activity, "meta_ai");
        if (existingVerified.isEmpty() || !existingVerified.equals(resolvedPkg)) {
            JarvisAccessibilityService.confirmVerifiedTargetPackage(activity, "meta_ai", resolvedPkg);
        }

        BridgeResult launchAttempt = launchPackageSynchronouslyOnUiThread(resolvedPkg);
        if (!launchAttempt.ok) {
            return evaluateMetaAiLaunch(
                true,
                true,
                true,
                false,
                resolvedPkg,
                false,
                launchAttempt.detail,
                "",
                activity.getPackageName()
            );
        }

        String observedFg = waitForExpectedForegroundPackage(resolvedPkg);
        return evaluateMetaAiLaunch(
            true,
            true,
            true,
            false,
            resolvedPkg,
            true,
            "",
            observedFg,
            activity.getPackageName()
        );
    }

    private String waitForExpectedForegroundPackage(String expectedPkg) {
        long deadline = System.currentTimeMillis() + META_AI_FOREGROUND_WAIT_MS;
        String latest = "";
        while (System.currentTimeMillis() <= deadline) {
            latest = JarvisAccessibilityService.getObservedForegroundPackage();
            if (expectedPkg.equals(latest)) {
                return latest;
            }
            try {
                Thread.sleep(META_AI_FOREGROUND_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return latest;
    }

    private BridgeResult openValidatedTarget(String target, String query) {
        if (activity == null) {
            return BridgeResult.error("ACTION_FAILED", "Activity is unavailable.");
        }
        if (target == null) {
            return BridgeResult.error("INVALID_ARGUMENT", "Missing target");
        }

        final String key = target.trim().toLowerCase(Locale.ROOT);
        if (!isAllowedTargetKey(key)) {
            return BridgeResult.error("TARGET_APP_UNAVAILABLE", "Target not allowed");
        }

        if ("meta_ai".equals(key) || "metaai".equals(key)) {
            return openMetaAiWithAccessibilityVerification();
        }

        if ("vn_editor".equals(key) || "vn".equals(key)) {
            String verifiedVn = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "vn_editor");
            if (verifiedVn.isEmpty()) {
                return BridgeResult.error(
                    "TARGET_APP_UNAVAILABLE",
                    "VN Editor package ID is unverified on this device. Open VN Editor App Info to check its real package ID and confirm it via Verify Target Package."
                );
            }
            return launchPackageSynchronouslyOnUiThread(verifiedVn);
        }

        String safeQuery = query == null ? "" : query.trim();
        if (safeQuery.length() > MAX_QUERY_LENGTH) {
            safeQuery = safeQuery.substring(0, MAX_QUERY_LENGTH);
        }
        final String finalQuery = safeQuery;

        return runOnUiThreadBlocking(() -> launchTargetSynchronously(key, finalQuery));
    }

    private BridgeResult launchPackageSynchronouslyOnUiThread(String packageName) {
        return runOnUiThreadBlocking(() -> launchVerifiedPackage(packageName));
    }

    private interface UiCallable<T> {
        T call();
    }

    private BridgeResult runOnUiThreadBlocking(UiCallable<BridgeResult> task) {
        if (activity == null) {
            return BridgeResult.error("ACTION_FAILED", "Activity is unavailable.");
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return task.call();
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<BridgeResult> ref = new AtomicReference<>();
        activity.runOnUiThread(() -> {
            try {
                ref.set(task.call());
            } catch (RuntimeException e) {
                ref.set(BridgeResult.error("ACTION_FAILED", "Launch failed: " + e.getMessage()));
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(LAUNCH_UI_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return BridgeResult.error("TIMEOUT", "Timed out waiting for Android launcher.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return BridgeResult.error("ACTION_FAILED", "Interrupted while launching target.");
        }
        BridgeResult res = ref.get();
        return res != null ? res : BridgeResult.error("ACTION_FAILED", "Unknown launch failure.");
    }

    private BridgeResult launchVerifiedPackage(String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) {
            return BridgeResult.error("TARGET_APP_UNAVAILABLE", "Empty package name.");
        }
        try {
            PackageManager pm = activity.getPackageManager();
            Intent launch = pm != null ? pm.getLaunchIntentForPackage(packageName) : null;
            if (launch == null) {
                return BridgeResult.error(
                    "TARGET_APP_UNAVAILABLE",
                    "Launch intent unavailable for package: " + packageName,
                    packageName
                );
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity.startActivity(launch);
            return BridgeResult.success(
                "Opened app package: " + packageName,
                packageName,
                "native_app",
                false
            );
        } catch (ActivityNotFoundException | SecurityException e) {
            return BridgeResult.error(
                "ACTION_FAILED",
                "Could not launch " + packageName + ": " + e.getMessage(),
                packageName
            );
        } catch (RuntimeException e) {
            return BridgeResult.error(
                "ACTION_FAILED",
                "Launch exception for " + packageName + ": " + e.getMessage(),
                packageName
            );
        }
    }

    private BridgeResult launchTargetSynchronously(String key, String finalQuery) {
        try {
            if ("youtube_search".equals(key) || "google_search".equals(key)) {
                String encoded = URLEncoder.encode(finalQuery, StandardCharsets.UTF_8.name());
                String base = "youtube_search".equals(key)
                    ? "https://www.youtube.com/results?search_query="
                    : "https://www.google.com/search?q=";
                return openUrlResult(base + encoded);
            }

            String packageName = PACKAGES.get(key);
            if (packageName != null) {
                BridgeResult pkgResult = launchVerifiedPackage(packageName);
                if (pkgResult.ok) {
                    return pkgResult;
                }
            }

            String fallbackUrl = URLS.get(key);
            if (fallbackUrl != null) {
                return openUrlResult(fallbackUrl);
            }
            return BridgeResult.error(
                "TARGET_APP_UNAVAILABLE",
                "Target app/URL could not be resolved for: " + key
            );
        } catch (UnsupportedEncodingException | RuntimeException e) {
            return BridgeResult.error("ACTION_FAILED", "Launch error: " + e.getMessage());
        }
    }

    private void openAccessibilitySettingsWithConsentOnUiThread() {
        if (activity instanceof MainActivity) {
            ((MainActivity) activity).requestOpenAccessibilitySettings();
            return;
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (ActivityNotFoundException e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
            }
        }
    }

    private BridgeResult openUrlResult(String url) {
        if (url == null || url.isEmpty()) {
            return BridgeResult.error("INVALID_ARGUMENT", "Missing URL.");
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            activity.startActivity(intent);
            return BridgeResult.success("Opened URL: " + url, "", "web_url", false);
        } catch (ActivityNotFoundException | SecurityException e) {
            return BridgeResult.error("TARGET_APP_UNAVAILABLE", "No browser/app available to open URL.");
        }
    }

    /**
     * Fallback bridge for older WebView implementations without WEB_MESSAGE_LISTENER.
     * Note: @JavascriptInterface cannot verify caller frame/origin on its own; security
     * relies on MainActivity's WebViewClient blocking all untrusted pages and subframes.
     */
    private final class LegacyFallbackBridge {
        @JavascriptInterface
        public void postMessage(String rawJson) {
            processJsonPayload(rawJson, null);
        }

        @JavascriptInterface
        public void openTarget(String target, String query) {
            dispatchOpenTarget(target, query, "", ACTION_OPEN_TARGET, null);
        }
    }

    static final class BridgeResult {
        final boolean ok;
        final String code;
        final String detail;
        final String targetPackage;
        final String launchMethod;
        final boolean foregroundVerified;

        private BridgeResult(
            boolean ok,
            String code,
            String detail,
            String targetPackage,
            String launchMethod,
            boolean foregroundVerified
        ) {
            this.ok = ok;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.launchMethod = launchMethod != null ? launchMethod : "";
            this.foregroundVerified = foregroundVerified;
        }

        static BridgeResult success(String detail) {
            return new BridgeResult(true, "SUCCESS", detail, "", "", false);
        }

        static BridgeResult success(
            String detail,
            String targetPackage,
            String launchMethod,
            boolean foregroundVerified
        ) {
            return new BridgeResult(true, "SUCCESS", detail, targetPackage, launchMethod, foregroundVerified);
        }

        static BridgeResult error(String code, String detail) {
            return new BridgeResult(false, code, detail, "", "", false);
        }

        static BridgeResult error(String code, String detail, String targetPackage) {
            return new BridgeResult(false, code, detail, targetPackage, "", false);
        }
    }
}

