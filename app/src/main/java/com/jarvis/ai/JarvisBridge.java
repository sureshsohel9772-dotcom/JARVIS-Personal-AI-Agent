package com.jarvis.ai;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.UnsupportedEncodingException;
import java.lang.ref.WeakReference;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

public class JarvisBridge {

    public static final String TRUSTED_ASSET_DOMAIN = "appassets.androidplatform.net";
    public static final String TRUSTED_ASSET_ORIGIN = "https://" + TRUSTED_ASSET_DOMAIN;
    public static final String DASHBOARD_URL = TRUSTED_ASSET_ORIGIN + "/assets/index.html";
    public static final String BRIDGE_OBJECT_NAME = "JarvisAndroid";

    static final int MAX_MESSAGE_LENGTH = 8192;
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
    public static final String ACTION_VERIFY_TARGET_PACKAGES = "verifyTargetPackages";
    public static final String ACTION_CONFIRM_TARGET_PACKAGE = "confirmTargetPackage";

    public static final String STATUS_DIAGNOSTIC_UNAVAILABLE = "NOT_REGISTERED_DIAGNOSTIC";
    public static final String CODE_SERVICE_NOT_REGISTERED = "SERVICE_NOT_REGISTERED";
    static final String DIAGNOSTIC_UNAVAILABLE_DETAIL =
        "Accessibility Service इस diagnostic APK में उपलब्ध नहीं है (Play Protect install जांच के लिए Manifest registration हटाई गई है)।";

    private static final Set<String> SUPPORTED_ACTIONS;
    private static final Map<String, String> PACKAGES = new HashMap<>();
    private static final Map<String, String> URLS = new HashMap<>();

    static {
        Set<String> actions = new HashSet<>();
        actions.add(ACTION_OPEN_TARGET);
        actions.add(ACTION_GET_ACCESSIBILITY_STATUS);
        actions.add(ACTION_OPEN_ACCESSIBILITY_SETTINGS);
        actions.add(ACTION_ACCESSIBILITY_INSPECT);
        actions.add(ACTION_ACCESSIBILITY_CLICK);
        actions.add(ACTION_ACCESSIBILITY_SET_TEXT);
        actions.add(ACTION_ACCESSIBILITY_SCROLL);
        actions.add(ACTION_ACCESSIBILITY_BACK);
        actions.add(ACTION_ACCESSIBILITY_SWIPE);
        actions.add(ACTION_VERIFY_TARGET_PACKAGES);
        actions.add(ACTION_CONFIRM_TARGET_PACKAGE);
        SUPPORTED_ACTIONS = Collections.unmodifiableSet(actions);

        PACKAGES.put("youtube", "com.google.android.youtube");
        PACKAGES.put("google", "com.google.android.googlequicksearchbox");
        PACKAGES.put("chatgpt", JarvisAccessibilityService.PKG_CHATGPT);
        PACKAGES.put("chrome", JarvisAccessibilityService.PKG_CHROME);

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
            sendReply(
                replyProxy,
                buildErrorPayload("", "", "SECURITY_REJECTED", "Untrusted origin or subframe rejected")
            );
            return;
        }
        if (message == null || message.getType() != WebMessageCompat.TYPE_STRING) {
            sendReply(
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

            if (!ACTION_OPEN_TARGET.equals(action)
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
                    BridgeResult result = openValidatedTarget(target, query);
                    JSONObject payload = buildSimplePayload(
                        requestId,
                        action,
                        result.ok,
                        result.code,
                        result.detail
                    );
                    deliverResponse(replyProxy, payload);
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
                    payload.put("detail", snapshot.connected
                        ? "Accessibility Service is connected and ready."
                        : (snapshot.enabledInSettings
                            ? "Accessibility Service is enabled in Settings but not connected."
                            : "Accessibility Service is disabled in Android Settings."));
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
        }
    }

    private JSONObject buildTargetVerificationPayload(String requestId, String action) {
        PackageManager pm = activity != null ? activity.getPackageManager() : null;
        boolean chatGptInstalled = pm != null
            && pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_CHATGPT) != null;
        String verifiedMetaAi = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "meta_ai");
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
            payload.put("metaAiVerifiedPackage", verifiedMetaAi);
            payload.put("vnEditorVerifiedPackage", verifiedVn);
            payload.put(
                "detail",
                "ChatGPT (" + JarvisAccessibilityService.PKG_CHATGPT + "): "
                    + (chatGptInstalled ? "detected" : "not detected via PackageManager")
                    + " | Chrome (" + JarvisAccessibilityService.PKG_CHROME + "): used for Google Flow & Meta AI web"
                    + " | Meta AI app: " + (verifiedMetaAi.isEmpty() ? "unverified (uses Chrome web)" : verifiedMetaAi)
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
        if (replyProxy != null) {
            sendReply(replyProxy, payload);
        } else {
            dispatchToDashboard(payload);
        }
    }

    private void sendReply(JavaScriptReplyProxy replyProxy, JSONObject payload) {
        if (replyProxy == null || payload == null) {
            return;
        }
        try {
            replyProxy.postMessage(payload.toString());
        } catch (RuntimeException ignored) {
        }
    }

    private void dispatchToDashboard(JSONObject payload) {
        if (payload == null || activity == null) {
            return;
        }
        final WebView webView = attachedWebView.get();
        if (webView == null) {
            return;
        }
        final String serialized = payload.toString();
        activity.runOnUiThread(() -> {
            WebView current = attachedWebView.get();
            if (current == null) {
                return;
            }
            String currentUrl = current.getUrl();
            Uri parsed = currentUrl != null ? Uri.parse(currentUrl) : null;
            if (!isTrustedDashboardUri(parsed)) {
                return;
            }
            String js = "window.__jarvisOnBridgeMessage && window.__jarvisOnBridgeMessage("
                + JSONObject.quote(serialized)
                + ");";
            current.evaluateJavascript(js, null);
        });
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

    private JSONObject buildErrorPayload(
        String requestId,
        String action,
        String code,
        String detail
    ) {
        return buildSimplePayload(requestId, action, false, code, detail);
    }

    private BridgeResult openValidatedTarget(String target, String query) {
        if (target == null) {
            return BridgeResult.error("INVALID_ARGUMENT", "Missing target");
        }

        final String key = target.trim().toLowerCase(Locale.ROOT);
        if (!isAllowedTargetKey(key)) {
            return BridgeResult.error("TARGET_APP_UNAVAILABLE", "Target not allowed");
        }

        if ("vn_editor".equals(key) || "vn".equals(key)) {
            String verifiedVn = JarvisAccessibilityService.getVerifiedTargetPackage(activity, "vn_editor");
            if (verifiedVn.isEmpty()) {
                return BridgeResult.error(
                    "TARGET_APP_UNAVAILABLE",
                    "VN Editor package ID is unverified on this device. Open VN Editor App Info to check its real package ID and confirm it via Verify Target Package."
                );
            }
            activity.runOnUiThread(() -> launchVerifiedPackage(verifiedVn, null));
            return BridgeResult.success("Dispatched verified VN Editor package: " + verifiedVn);
        }

        String safeQuery = query == null ? "" : query.trim();
        if (safeQuery.length() > MAX_QUERY_LENGTH) {
            safeQuery = safeQuery.substring(0, MAX_QUERY_LENGTH);
        }
        final String finalQuery = safeQuery;

        activity.runOnUiThread(() -> launchTargetOnUiThread(key, finalQuery));
        return BridgeResult.success("Dispatched " + key);
    }

    private void launchVerifiedPackage(String packageName, String fallbackUrl) {
        try {
            Intent launch = activity.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch != null) {
                activity.startActivity(launch);
                return;
            }
        } catch (RuntimeException ignored) {
        }
        if (fallbackUrl != null) {
            openUrl(fallbackUrl);
        }
    }

    private void launchTargetOnUiThread(String key, String finalQuery) {
        try {
            if ("youtube_search".equals(key) || "google_search".equals(key)) {
                String encoded = URLEncoder.encode(finalQuery, StandardCharsets.UTF_8.name());
                String base = "youtube_search".equals(key)
                    ? "https://www.youtube.com/results?search_query="
                    : "https://www.google.com/search?q=";
                openUrl(base + encoded);
                return;
            }

            if ("meta_ai".equals(key) || "metaai".equals(key)) {
                String verifiedMeta =
                    JarvisAccessibilityService.getVerifiedTargetPackage(activity, "meta_ai");
                if (!verifiedMeta.isEmpty()) {
                    launchVerifiedPackage(verifiedMeta, URLS.get("meta_ai"));
                    return;
                }
                openUrl(URLS.get("meta_ai"));
                return;
            }

            String packageName = PACKAGES.get(key);
            Intent launch = packageName != null
                ? activity.getPackageManager().getLaunchIntentForPackage(packageName)
                : null;

            if (launch != null) {
                activity.startActivity(launch);
            } else {
                openUrl(URLS.get(key));
            }
        } catch (UnsupportedEncodingException | RuntimeException e) {
            String fallbackUrl = URLS.get(key);
            if (fallbackUrl != null) {
                openUrl(fallbackUrl);
            }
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

    private void openUrl(String url) {
        if (url == null) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            activity.startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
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
            openValidatedTarget(target, query);
        }
    }

    private static final class BridgeResult {
        final boolean ok;
        final String code;
        final String detail;

        private BridgeResult(boolean ok, String code, String detail) {
            this.ok = ok;
            this.code = code;
            this.detail = detail;
        }

        static BridgeResult success(String detail) {
            return new BridgeResult(true, "SUCCESS", detail);
        }

        static BridgeResult error(String code, String detail) {
            return new BridgeResult(false, code, detail);
        }
    }
}
