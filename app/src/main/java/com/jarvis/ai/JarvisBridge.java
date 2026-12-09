package com.jarvis.ai;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

public class JarvisBridge {

    public static final String TRUSTED_ASSET_DOMAIN = "appassets.androidplatform.net";
    public static final String TRUSTED_ASSET_ORIGIN = "https://" + TRUSTED_ASSET_DOMAIN;
    public static final String DASHBOARD_URL = TRUSTED_ASSET_ORIGIN + "/assets/index.html";
    public static final String BRIDGE_OBJECT_NAME = "JarvisAndroid";

    private static final int MAX_MESSAGE_LENGTH = 2048;
    private static final int MAX_QUERY_LENGTH = 300;
    private static final String ACTION_OPEN_TARGET = "openTarget";

    private static final Map<String, String> PACKAGES = new HashMap<>();
    private static final Map<String, String> URLS = new HashMap<>();

    static {
        PACKAGES.put("youtube", "com.google.android.youtube");
        PACKAGES.put("google", "com.google.android.googlequicksearchbox");
        PACKAGES.put("facebook", "com.facebook.katana");
        PACKAGES.put("instagram", "com.instagram.android");
        PACKAGES.put("chatgpt", "com.openai.chatgpt");
        PACKAGES.put("gmail", "com.google.android.gm");

        URLS.put("youtube", "https://www.youtube.com");
        URLS.put("google", "https://www.google.com");
        URLS.put("facebook", "https://www.facebook.com");
        URLS.put("instagram", "https://www.instagram.com");
        URLS.put("chatgpt", "https://chatgpt.com");
        URLS.put("gmail", "https://mail.google.com");
    }

    private final Activity activity;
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
        if (webView != null && usingLegacyFallback) {
            webView.removeJavascriptInterface(BRIDGE_OBJECT_NAME);
            usingLegacyFallback = false;
        }
    }

    public boolean isUsingLegacyFallback() {
        return usingLegacyFallback;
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

    private void handleWebMessage(
        WebMessageCompat message,
        Uri sourceOrigin,
        boolean isMainFrame,
        JavaScriptReplyProxy replyProxy
    ) {
        if (!isMainFrame || !isTrustedOriginUri(sourceOrigin)) {
            sendReply(replyProxy, false, "Untrusted origin or subframe rejected");
            return;
        }
        if (message == null || message.getType() != WebMessageCompat.TYPE_STRING) {
            sendReply(replyProxy, false, "Invalid message type");
            return;
        }
        BridgeResult result = processJsonPayload(message.getData());
        sendReply(replyProxy, result.ok, result.detail);
    }

    private void sendReply(JavaScriptReplyProxy replyProxy, boolean ok, String detail) {
        if (replyProxy == null) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("ok", ok);
            json.put("detail", detail);
            replyProxy.postMessage(json.toString());
        } catch (JSONException ignored) {
        }
    }

    private BridgeResult processJsonPayload(String rawJson) {
        if (rawJson == null) {
            return BridgeResult.error("Empty message");
        }
        String trimmed = rawJson.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_MESSAGE_LENGTH) {
            return BridgeResult.error("Message size out of bounds");
        }

        try {
            JSONObject json = new JSONObject(trimmed);
            String action = json.optString("action", "").trim();
            if (!ACTION_OPEN_TARGET.equals(action)) {
                return BridgeResult.error("Unsupported action");
            }
            String target = json.optString("target", "");
            String query = json.optString("query", "");
            return openValidatedTarget(target, query);
        } catch (JSONException e) {
            return BridgeResult.error("Malformed JSON payload");
        }
    }

    private BridgeResult openValidatedTarget(String target, String query) {
        if (target == null) {
            return BridgeResult.error("Missing target");
        }

        final String key = target.trim().toLowerCase(Locale.ROOT);
        if (!URLS.containsKey(key)
            && !"youtube_search".equals(key)
            && !"google_search".equals(key)) {
            return BridgeResult.error("Target not allowed");
        }

        String safeQuery = query == null ? "" : query.trim();
        if (safeQuery.length() > MAX_QUERY_LENGTH) {
            safeQuery = safeQuery.substring(0, MAX_QUERY_LENGTH);
        }
        final String finalQuery = safeQuery;

        activity.runOnUiThread(() -> launchTargetOnUiThread(key, finalQuery));
        return BridgeResult.success("Dispatched " + key);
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
            processJsonPayload(rawJson);
        }

        @JavascriptInterface
        public void openTarget(String target, String query) {
            openValidatedTarget(target, query);
        }
    }

    private static final class BridgeResult {
        final boolean ok;
        final String detail;

        private BridgeResult(boolean ok, String detail) {
            this.ok = ok;
            this.detail = detail;
        }

        static BridgeResult success(String detail) {
            return new BridgeResult(true, detail);
        }

        static BridgeResult error(String detail) {
            return new BridgeResult(false, detail);
        }
    }
}
