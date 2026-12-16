package com.jarvis.ai;

import android.app.Activity;
import android.net.Uri;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One-time, non-destructive migration from the original GitHub Pages WebView origin.
 * The legacy page is never given a JavaScript interface. Only a fixed localStorage read
 * is evaluated after the exact legacy origin has loaded.
 */
final class LegacyProjectRecovery {
    private static final String LEGACY_URL =
        "https://sureshsohel9772-dotcom.github.io/JARVIS-Personal-AI-Agent/";
    private static final String LEGACY_HOST = "sureshsohel9772-dotcom.github.io";
    private static boolean attempted;

    private LegacyProjectRecovery() { }

    static void tryRecover(Activity activity, WebView dashboard) {
        if (activity == null || dashboard == null) return;
        synchronized (LegacyProjectRecovery.class) {
            if (attempted) return;
            attempted = true;
        }

        ProjectRepository repository = new ProjectRepository(activity);
        new Thread(() -> {
            ProjectRepository.ProjectResult current =
                repository.loadProject(ProjectRepository.DEFAULT_PROJECT_ID);
            if (current.ok && current.project != null
                && current.project.originalScript != null
                && !current.project.originalScript.trim().isEmpty()) {
                return;
            }
            activity.runOnUiThread(() -> startLegacyRead(activity, dashboard, repository));
        }, "JarvisLegacyProjectCheck").start();
    }

    private static void startLegacyRead(
        Activity activity,
        WebView dashboard,
        ProjectRepository repository
    ) {
        if (activity.isFinishing() || dashboard.getParent() == null) return;

        WebView legacy = new WebView(activity);
        legacy.setAlpha(0f);
        legacy.setFocusable(false);
        legacy.setFocusableInTouchMode(false);
        legacy.getSettings().setJavaScriptEnabled(true);
        legacy.getSettings().setDomStorageEnabled(true);
        legacy.getSettings().setAllowFileAccess(false);
        legacy.getSettings().setAllowContentAccess(false);
        legacy.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);

        ViewGroup parent = (ViewGroup) dashboard.getParent();
        parent.addView(legacy, new ViewGroup.LayoutParams(1, 1));

        final boolean[] readStarted = { false };
        Runnable cleanup = () -> {
            try {
                ViewGroup currentParent = (ViewGroup) legacy.getParent();
                if (currentParent != null) currentParent.removeView(legacy);
                legacy.stopLoading();
                legacy.destroy();
            } catch (RuntimeException ignored) { }
        };

        legacy.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                return !isLegacyUri(uri);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (readStarted[0] || !isLegacyUri(Uri.parse(url))) return;
                readStarted[0] = true;

                view.evaluateJavascript(
                    "(function(){try{return JSON.stringify(localStorage.getItem('jarvisYoutubeProject')||'');}catch(e){return JSON.stringify('');}})()",
                    encoded -> {
                        String legacyJson = decodeJavascriptString(encoded);
                        if (legacyJson == null || legacyJson.trim().isEmpty()) {
                            cleanup.run();
                            return;
                        }
                        try {
                            JSONObject old = new JSONObject(legacyJson);
                            String script = old.optString("script", "");
                            if (script.trim().isEmpty()) {
                                cleanup.run();
                                return;
                            }

                            String legacyVoiceData = old.optString("voiceData", "");
                            byte[] audio = decodeLegacyAudio(legacyVoiceData);
                            // If the old project had audio but it cannot be decoded safely,
                            // do not migrate a misleading script-only copy.
                            if (!legacyVoiceData.trim().isEmpty() && audio == null) {
                                cleanup.run();
                                return;
                            }
                            String voiceName = old.optString("voiceName", "voiceover.mp3");
                            String voiceMime = old.optString("voiceType", "audio/mpeg");
                            String title = old.optString("name", "My YouTube Project");

                            new Thread(() -> {
                                ProjectRepository.ProjectResult latest =
                                    repository.loadProject(ProjectRepository.DEFAULT_PROJECT_ID);
                                if (latest.ok && latest.project != null
                                    && latest.project.originalScript != null
                                    && !latest.project.originalScript.trim().isEmpty()) {
                                    activity.runOnUiThread(cleanup);
                                    return;
                                }

                                ProjectRepository.ProjectResult saved = repository.saveProject(
                                    ProjectRepository.DEFAULT_PROJECT_ID,
                                    title,
                                    script,
                                    voiceName,
                                    voiceMime,
                                    audio
                                );
                                ProjectRepository.ProjectResult verified =
                                    repository.loadProject(ProjectRepository.DEFAULT_PROJECT_ID);

                                boolean scriptSaved = saved.ok && verified.ok
                                    && verified.project != null
                                    && script.equals(verified.project.originalScript);
                                boolean audioSaved = audio == null || (scriptSaved
                                    && verified.audioVerification != null
                                    && verified.audioVerification.verified);

                                activity.runOnUiThread(() -> {
                                    if (scriptSaved && audioSaved && !activity.isFinishing()) {
                                        dashboard.evaluateJavascript(
                                            "if(typeof window.restoreYoutubeProject==='function'){window.restoreYoutubeProject();}",
                                            null
                                        );
                                    }
                                    cleanup.run();
                                });
                            }, "JarvisLegacyProjectMigration").start();
                        } catch (Exception ignored) {
                            cleanup.run();
                        }
                    }
                );
            }

            @Override
            public void onReceivedError(
                WebView view,
                WebResourceRequest request,
                android.webkit.WebResourceError error
            ) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) cleanup.run();
            }
        });

        legacy.loadUrl(LEGACY_URL);
    }

    private static boolean isLegacyUri(Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())
            || !LEGACY_HOST.equalsIgnoreCase(uri.getHost())) {
            return false;
        }
        String path = uri.getPath();
        return path != null && path.startsWith("/JARVIS-Personal-AI-Agent");
    }

    private static String decodeJavascriptString(String encoded) {
        if (encoded == null || "null".equals(encoded)) return null;
        try {
            JSONArray wrapper = new JSONArray("[" + encoded + "]");
            return wrapper.optString(0, "");
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] decodeLegacyAudio(String dataUrl) {
        if (dataUrl == null || dataUrl.trim().isEmpty()) return null;
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || !dataUrl.substring(0, comma).contains(";base64")) return null;
        try {
            byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
            return bytes.length > 0 && bytes.length <= ProjectRepository.MAX_AUDIO_BYTES
                ? bytes : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
