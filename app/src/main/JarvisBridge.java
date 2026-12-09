
package com.jarvis.ai;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class JarvisBridge {
    private final Activity activity;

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

    public JarvisBridge(Activity activity) {
        this.activity = activity;
    }

    @JavascriptInterface
    public void openTarget(String target, String query) {
        if (target == null) return;

        final String key = target.trim().toLowerCase();

        if (!URLS.containsKey(key)
                && !"youtube_search".equals(key)
                && !"google_search".equals(key)) return;

        String safeQuery = query == null ? "" : query.trim();
        if (safeQuery.length() > 300) {
            safeQuery = safeQuery.substring(0, 300);
        }

        final String finalQuery = safeQuery;

        activity.runOnUiThread(() -> {
            try {
                if ("youtube_search".equals(key)
                        || "google_search".equals(key)) {

                    String encoded = URLEncoder.encode(
                        finalQuery,
                        StandardCharsets.UTF_8.name()
                    );

                    String base = "youtube_search".equals(key)
                        ? "https://www.youtube.com/results?search_query="
                        : "https://www.google.com/search?q=";

                    openUrl(base + encoded);
                    return;
                }

                Intent launch = activity.getPackageManager()
                    .getLaunchIntentForPackage(PACKAGES.get(key));

                if (launch != null) {
                    activity.startActivity(launch);
                } else {
                    openUrl(URLS.get(key));
                }

            } catch (Exception e) {
                openUrl(URLS.get(key));
            }
        });
    }

    private void openUrl(String url) {
        activity.startActivity(
            new Intent(Intent.ACTION_VIEW, Uri.parse(url))
        );
    }
}
