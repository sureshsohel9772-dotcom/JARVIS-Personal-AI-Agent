package com.jarvis.ai;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.webkit.ConsoleMessage;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQUEST_FILE_CHOOSER = 1001;
    private static final int REQUEST_RECORD_AUDIO = 1002;
    private static final int REQUEST_ARTIFACT_IMPORT = 1003;
    private static final int REQUEST_MEDIA_IMAGES = 1004;
    private static final int REQUEST_POST_NOTIFICATIONS = 1005;
    private static final int REQUEST_BACKUP_EXPORT = 1006;
    private static final int REQUEST_BACKUP_IMPORT = 1007;

    private LinearLayout accessibilityBanner;
    private TextView accessibilityStatusText;
    private TextView accessibilityInfoText;
    private Button accessibilitySettingsButton;
    private AccessibilityManager accessibilityManager;
    private AccessibilityManager.AccessibilityStateChangeListener accessibilityStateListener;
    private JarvisAccessibilityService.StatusListener serviceStatusListener;

    private WebView webView;
    private JarvisBridge jarvisBridge;
    private ValueCallback<Uri[]> pendingFilePathCallback;
    private PermissionRequest pendingAudioPermissionRequest;
    private Uri lastSelectedVoiceUri;
    private String lastSelectedVoiceName = "";
    private String lastSelectedVoiceMime = "";
    private String pendingArtifactType = "";
    private String pendingArtifactProjectId = ProjectRepository.DEFAULT_PROJECT_ID;
    private String pendingArtifactRequestId = "";
    private String pendingBackupProjectId = ProjectRepository.DEFAULT_PROJECT_ID;
    private String pendingBackupRequestId = "";
    private TaskEngine.TaskListener taskStateListener;
    private boolean mediaPermissionRequestInFlight;

    private OnBackInvokedCallback backInvokedCallback;
    private boolean backCallbackRegistered = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        applySystemBarInsets(layout);

        accessibilityManager = (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
        accessibilityStateListener = enabled -> runOnUiThread(() -> {
            refreshAccessibilityStatus();
            if (jarvisBridge != null) {
                jarvisBridge.notifyAccessibilityStatusChanged(
                    JarvisAccessibilityService.getStatusSnapshot(MainActivity.this)
                );
            }
        });
        serviceStatusListener = snapshot -> runOnUiThread(() -> {
            refreshAccessibilityStatus();
            if (jarvisBridge != null) {
                jarvisBridge.notifyAccessibilityStatusChanged(snapshot);
            }
        });
        JarvisAgentRuntime.getInstance(this);
        taskStateListener = snapshot -> runOnUiThread(() -> {
            if (jarvisBridge != null) {
                jarvisBridge.notifyTaskStateChanged(snapshot);
            }
        });

        accessibilityBanner = buildAccessibilityBanner();
        layout.addView(accessibilityBanner);

        webView = new WebView(this);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
            WebViewCompat.startSafeBrowsing(getApplicationContext(), success -> {
            });
        }
        configureWebSettings(webView.getSettings());

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
            .setDomain(JarvisBridge.TRUSTED_ASSET_DOMAIN)
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
            .build();

        jarvisBridge = new JarvisBridge(this);
        jarvisBridge.attachToWebView(webView);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request != null ? request.getUrl() : null;
                if (JarvisBridge.isTrustedDashboardUri(url)) {
                    return assetLoader.shouldInterceptRequest(url);
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request != null ? request.getUrl() : null;
                if (JarvisBridge.isTrustedDashboardUri(url)) {
                    return false;
                }
                if (request != null && request.isForMainFrame() && url != null) {
                    String scheme = url.getScheme();
                    if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
                        openExternalUrl(url);
                    }
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                Uri parsed = url != null ? Uri.parse(url) : null;
                if (!JarvisBridge.isTrustedDashboardUri(parsed)) {
                    jarvisBridge.detachFromWebView(view);
                    view.stopLoading();
                    return;
                }
                super.onPageStarted(view, url, favicon);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                Uri parsed = url != null ? Uri.parse(url) : null;
                if (JarvisBridge.isTrustedDashboardUri(parsed) && jarvisBridge != null) {
                    jarvisBridge.notifyAccessibilityStatusChanged(
                        JarvisAccessibilityService.getStatusSnapshot(MainActivity.this)
                    );
                    jarvisBridge.notifyTaskStateChanged(
                        JarvisAgentRuntime.getInstance(MainActivity.this)
                            .getTaskEngine()
                            .getSnapshot()
                    );
                    LegacyProjectRecovery.tryRecover(MainActivity.this, webView);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                syncBackCallbackState();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                WebView webView,
                ValueCallback<Uri[]> filePathCallback,
                FileChooserParams fileChooserParams
            ) {
                if (pendingFilePathCallback != null) {
                    pendingFilePathCallback.onReceiveValue(null);
                    pendingFilePathCallback = null;
                }
                pendingFilePathCallback = filePathCallback;

                Intent intent = null;
                if (fileChooserParams != null) {
                    intent = fileChooserParams.createIntent();
                }
                if (intent == null) {
                    intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("audio/*");
                }

                try {
                    startActivityForResult(intent, REQUEST_FILE_CHOOSER);
                    return true;
                } catch (ActivityNotFoundException e) {
                    Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                    fallback.addCategory(Intent.CATEGORY_OPENABLE);
                    fallback.setType("audio/*");
                    try {
                        startActivityForResult(
                            Intent.createChooser(fallback, "Select Voice-over Audio"),
                            REQUEST_FILE_CHOOSER
                        );
                        return true;
                    } catch (ActivityNotFoundException ex) {
                        if (pendingFilePathCallback != null) {
                            pendingFilePathCallback.onReceiveValue(null);
                            pendingFilePathCallback = null;
                        }
                        return false;
                    }
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                if (request == null) {
                    return;
                }
                if (!JarvisBridge.isTrustedOriginUri(request.getOrigin())) {
                    request.deny();
                    return;
                }

                List<String> audioResources = new ArrayList<>();
                for (String resource : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                        audioResources.add(resource);
                    }
                }

                if (audioResources.isEmpty()) {
                    request.deny();
                    return;
                }

                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                    request.grant(audioResources.toArray(new String[0]));
                } else {
                    if (pendingAudioPermissionRequest != null) {
                        pendingAudioPermissionRequest.deny();
                    }
                    pendingAudioPermissionRequest = request;
                    requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        REQUEST_RECORD_AUDIO
                    );
                }
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                Uri parsed = url != null ? Uri.parse(url) : null;
                if (!JarvisBridge.isTrustedDashboardUri(parsed)) {
                    result.cancel();
                    return true;
                }
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (consoleMessage != null) {
                    String level = consoleMessage.messageLevel() != null
                        ? consoleMessage.messageLevel().name()
                        : "INFO";
                    String msg = consoleMessage.message() != null ? consoleMessage.message() : "";
                    if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.e("JARVIS_WEB", "[" + level + ":" + consoleMessage.lineNumber() + "] " + msg);
                    } else if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                        Log.w("JARVIS_WEB", "[" + level + ":" + consoleMessage.lineNumber() + "] " + msg);
                    }
                }
                return super.onConsoleMessage(consoleMessage);
            }
        });

        setupBackNavigation();

        layout.addView(
            webView,
            new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1
            )
        );

        // Attach the dashboard before loading it. LegacyProjectRecovery adds a
        // temporary hidden WebView beside this one and requires an attached parent.
        setContentView(layout);
        webView.loadUrl(JarvisBridge.DASHBOARD_URL);
        refreshAccessibilityStatus();
        requestNotificationPermissionIfNeeded();
    }


    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[] { Manifest.permission.POST_NOTIFICATIONS },
                REQUEST_POST_NOTIFICATIONS
            );
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (accessibilityManager != null && accessibilityStateListener != null) {
            accessibilityManager.addAccessibilityStateChangeListener(accessibilityStateListener);
        }
        JarvisAccessibilityService.addStatusListener(serviceStatusListener);
        JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(this);
        runtime.attachMainActivity(this);
        if (taskStateListener != null) {
            runtime.getTaskEngine().addListener(taskStateListener);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The dashboard is the user's control surface, not an automation target.
        // When they return during a ChatGPT stage, pause at its safe boundary.
        // A transient clipboard helper is the only exception.
        if (!ChatGptClipboardActivity.hasClipboardFocusLease()) {
            TaskEngine engine = JarvisAgentRuntime.getInstance(this).getTaskEngine();
            TaskModels.TaskRecord active = engine.getSnapshot().currentTask;
            TaskModels.TaskStepRecord step = active == null ? null : active.getCurrentStep();
            if (active != null && active.state == TaskModels.TaskState.RUNNING
                && step != null && "chatgpt".equalsIgnoreCase(step.targetApp)) {
                engine.pause();
            }
        }
        refreshAccessibilityStatus();
        if (jarvisBridge != null) {
            jarvisBridge.notifyAccessibilityStatusChanged(
                JarvisAccessibilityService.getStatusSnapshot(this)
            );
            jarvisBridge.notifyTaskStateChanged(
                JarvisAgentRuntime.getInstance(this).getTaskEngine().getSnapshot()
            );
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !isFinishing() && !isDestroyed()) {
            JarvisAgentRuntime.getInstance(this).onMediaPermissionUiReady(this);
        }
    }

    @Override
    protected void onStop() {
        JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(this);
        runtime.detachMainActivity(this);
        if (taskStateListener != null) {
            runtime.getTaskEngine().removeListener(taskStateListener);
        }
        JarvisAccessibilityService.removeStatusListener(serviceStatusListener);
        if (accessibilityManager != null && accessibilityStateListener != null) {
            accessibilityManager.removeAccessibilityStateChangeListener(accessibilityStateListener);
        }
        super.onStop();
    }

    private LinearLayout buildAccessibilityBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        accessibilityStatusText = new TextView(this);
        accessibilityStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        accessibilityStatusText.setTypeface(Typeface.DEFAULT_BOLD);
        banner.addView(accessibilityStatusText);

        accessibilityInfoText = new TextView(this);
        accessibilityInfoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        accessibilityInfoText.setPadding(0, dpToPx(4), 0, dpToPx(8));
        accessibilityInfoText.setText(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? R.string.accessibility_setup_info_restricted
                : R.string.accessibility_setup_info
        );
        banner.addView(accessibilityInfoText);

        accessibilitySettingsButton = new Button(this);
        accessibilitySettingsButton.setText(R.string.accessibility_open_settings);
        accessibilitySettingsButton.setMinHeight(dpToPx(48));
        accessibilitySettingsButton.setOnClickListener(v -> requestOpenAccessibilitySettings());
        banner.addView(accessibilitySettingsButton);

        return banner;
    }

    private void refreshAccessibilityStatus() {
        if (accessibilityBanner == null || accessibilityStatusText == null) {
            return;
        }

        if (!JarvisBridge.isAccessibilityServiceRegistered(this)) {
            accessibilityBanner.setBackgroundColor(Color.parseColor("#FFEBEE"));
            accessibilityBanner.setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12));
            accessibilityStatusText.setTextColor(Color.parseColor("#B71C1C"));
            accessibilityStatusText.setText(R.string.accessibility_status_diagnostic_unavailable);
            accessibilityInfoText.setTextColor(Color.parseColor("#7F1D1D"));
            accessibilityInfoText.setText(R.string.accessibility_diagnostic_info);
            accessibilityInfoText.setVisibility(View.VISIBLE);
            accessibilitySettingsButton.setVisibility(View.GONE);
            return;
        }

        JarvisAccessibilityService.ServiceSnapshot snapshot =
            JarvisAccessibilityService.getStatusSnapshot(this);

        if (snapshot.enabledInSettings) {
            accessibilityBanner.setBackgroundColor(Color.parseColor("#E8F5E9"));
            accessibilityBanner.setPadding(dpToPx(14), dpToPx(10), dpToPx(14), dpToPx(10));
            accessibilityStatusText.setTextColor(Color.parseColor("#1B5E20"));
            accessibilityStatusText.setText(
                snapshot.connected && !snapshot.interrupted
                    ? R.string.accessibility_status_enabled
                    : R.string.accessibility_status_enabled_connecting
            );
            accessibilityInfoText.setVisibility(View.GONE);
            accessibilitySettingsButton.setVisibility(View.GONE);
        } else {
            accessibilityBanner.setBackgroundColor(Color.parseColor("#FFF8E1"));
            accessibilityBanner.setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12));
            accessibilityStatusText.setTextColor(Color.parseColor("#663C00"));
            accessibilityStatusText.setText(R.string.accessibility_status_disabled);
            accessibilityInfoText.setTextColor(Color.parseColor("#4E342E"));
            accessibilityInfoText.setText(
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? R.string.accessibility_setup_info_restricted
                    : R.string.accessibility_setup_info
            );
            accessibilityInfoText.setVisibility(View.VISIBLE);
            accessibilitySettingsButton.setVisibility(View.VISIBLE);
        }
    }

    static boolean matchesEnabledServicesSetting(
        String enabledServicesSetting,
        String packageName,
        String fullClassName
    ) {
        if (enabledServicesSetting == null || enabledServicesSetting.isEmpty()
            || packageName == null || fullClassName == null) {
            return false;
        }
        String fullEntry = packageName + "/" + fullClassName;
        String shortEntry = fullClassName.startsWith(packageName + ".")
            ? packageName + "/" + fullClassName.substring(packageName.length())
            : fullEntry;

        String[] entries = enabledServicesSetting.split(":");
        for (String rawEntry : entries) {
            String entry = rawEntry != null ? rawEntry.trim() : "";
            if (fullEntry.equals(entry) || shortEntry.equals(entry)) {
                return true;
            }
        }
        return false;
    }

    public void requestOpenAccessibilitySettings() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle(R.string.accessibility_disclosure_title)
            .setMessage(R.string.accessibility_disclosure_message)
            .setPositiveButton(R.string.accessibility_disclosure_agree, (dialog, which) ->
                openAccessibilitySettings()
            )
            .setNegativeButton(R.string.accessibility_disclosure_decline, (dialog, which) ->
                dialog.dismiss()
            )
            .show();
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(
                    this,
                    R.string.accessibility_settings_unavailable,
                    Toast.LENGTH_LONG
                ).show();
            }
        }
    }

    private void applySystemBarInsets(View root) {
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets systemBars =
                    insets.getInsets(WindowInsets.Type.systemBars());
                view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
                );
            } else {
                @SuppressWarnings("deprecation")
                int left = insets.getSystemWindowInsetLeft();
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int right = insets.getSystemWindowInsetRight();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                view.setPadding(left, top, right, bottom);
            }
            return insets;
        });
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    private void configureWebSettings(WebSettings settings) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.setSafeBrowsingEnabled(true);
        }
    }

    private void openExternalUrl(Uri url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, url));
        } catch (ActivityNotFoundException ignored) {
        }
    }

    private void setupBackNavigation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backInvokedCallback = () -> {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                    syncBackCallbackState();
                } else {
                    finish();
                }
            };
        }
    }

    private void syncBackCallbackState() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backInvokedCallback == null) {
            return;
        }
        boolean canGoBack = webView != null && webView.canGoBack();
        if (canGoBack && !backCallbackRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                backInvokedCallback
            );
            backCallbackRegistered = true;
        } else if (!canGoBack && backCallbackRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback);
            backCallbackRegistered = false;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_FILE_CHOOSER) {
            Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            if (resultCode == RESULT_OK && results != null && results.length > 0 && results[0] != null) {
                captureSelectedVoiceMetadata(results[0]);
            }
            if (pendingFilePathCallback != null) {
                pendingFilePathCallback.onReceiveValue(results);
                pendingFilePathCallback = null;
            }
            return;
        }
        if (requestCode == REQUEST_ARTIFACT_IMPORT) {
            String type = pendingArtifactType;
            String projId = pendingArtifactProjectId;
            String reqId = pendingArtifactRequestId;
            pendingArtifactType = "";
            pendingArtifactProjectId = ProjectRepository.DEFAULT_PROJECT_ID;
            pendingArtifactRequestId = "";

            List<Uri> uris = new ArrayList<>();
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    for (int i = 0; i < count; i++) {
                        Uri u = data.getClipData().getItemAt(i) != null
                            ? data.getClipData().getItemAt(i).getUri()
                            : null;
                        if (u != null) {
                            uris.add(u);
                        }
                    }
                } else if (data.getData() != null) {
                    uris.add(data.getData());
                }
            }
            if (jarvisBridge != null) {
                jarvisBridge.handleImportedArtifactUris(type, projId, reqId, uris);
            }
            return;
        }
        if (requestCode == REQUEST_BACKUP_EXPORT) {
            String projId = pendingBackupProjectId;
            String reqId = pendingBackupRequestId;
            pendingBackupProjectId = ProjectRepository.DEFAULT_PROJECT_ID;
            pendingBackupRequestId = "";
            Uri destUri = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (jarvisBridge != null) {
                jarvisBridge.handleExportBackupUri(projId, reqId, destUri);
            }
            return;
        }
        if (requestCode == REQUEST_BACKUP_IMPORT) {
            String reqId = pendingBackupRequestId;
            pendingBackupRequestId = "";
            Uri sourceUri = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (jarvisBridge != null) {
                jarvisBridge.handleImportBackupUri(reqId, sourceUri);
            }
        }
    }

    public void launchArtifactPicker(String artifactType, String projectId, String requestId) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String safeType = artifactType != null ? artifactType.trim() : "";
        pendingArtifactType = safeType;
        pendingArtifactProjectId = (projectId == null || projectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : projectId.trim();
        pendingArtifactRequestId = requestId != null ? requestId : "";

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        String chooserTitle;
        if ("images".equals(safeType)) {
            intent.setType("image/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            chooserTitle = "Select Generated Meta AI Images";
        } else if ("clips".equals(safeType)) {
            intent.setType("video/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            chooserTitle = "Select Generated Video Clips";
        } else {
            intent.setType("video/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
            chooserTitle = "Select Final Exported MP4";
        }

        try {
            startActivityForResult(Intent.createChooser(intent, chooserTitle), REQUEST_ARTIFACT_IMPORT);
        } catch (ActivityNotFoundException e) {
            pendingArtifactType = "";
            pendingArtifactRequestId = "";
            if (jarvisBridge != null) {
                jarvisBridge.handleImportedArtifactUris(safeType, pendingArtifactProjectId, requestId, new ArrayList<>());
            }
        }
    }

    public void launchBackupExportPicker(String projectId, String requestId) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String safeId = (projectId == null || projectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : projectId.trim();
        pendingBackupProjectId = safeId;
        pendingBackupRequestId = requestId != null ? requestId : "";

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "jarvis_" + safeId + "_backup.jarvisbackup.zip");
        try {
            startActivityForResult(intent, REQUEST_BACKUP_EXPORT);
        } catch (ActivityNotFoundException e) {
            pendingBackupRequestId = "";
            if (jarvisBridge != null) {
                jarvisBridge.handleExportBackupUri(safeId, requestId, null);
            }
        }
    }

    public void launchBackupRestorePicker(String requestId) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        pendingBackupRequestId = requestId != null ? requestId : "";

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setType("*/*");
        intent.putExtra(
            Intent.EXTRA_MIME_TYPES,
            new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"}
        );
        try {
            startActivityForResult(Intent.createChooser(intent, "Select JARVIS Verified Backup (.zip)"), REQUEST_BACKUP_IMPORT);
        } catch (ActivityNotFoundException e) {
            pendingBackupRequestId = "";
            if (jarvisBridge != null) {
                jarvisBridge.handleImportBackupUri(requestId, null);
            }
        }
    }

    public boolean requestMediaPermissionsForWorkflow() {
        if (isFinishing() || isDestroyed()) {
            return false;
        }
        MediaPermissionHelper.PermissionStatus current = MediaPermissionHelper.checkMediaPermission(this);
        boolean videoGranted = MediaPermissionHelper.hasVideoReadPermission(this);
        if (current == MediaPermissionHelper.PermissionStatus.FULL_GRANTED && videoGranted) {
            return false;
        }
        runOnUiThread(() -> {
            if (mediaPermissionRequestInFlight || isFinishing() || isDestroyed()) return;
            mediaPermissionRequestInFlight = true;
            try {
                if (!MediaPermissionHelper.requestMediaPermission(MainActivity.this, REQUEST_MEDIA_IMAGES)) {
                    mediaPermissionRequestInFlight = false;
                }
            } catch (RuntimeException e) {
                mediaPermissionRequestInFlight = false;
                Log.w("JARVIS", "Media permission dialog unavailable.");
            }
        });
        return true;
    }

    public String resolveDisplayName(Uri uri) {
        if (uri == null) {
            return "";
        }
        try {
            ContentResolver resolver = getContentResolver();
            if (resolver != null) {
                try (Cursor cursor = resolver.query(
                    uri,
                    new String[]{OpenableColumns.DISPLAY_NAME},
                    null,
                    null,
                    null
                )) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) {
                            String name = cursor.getString(idx);
                            if (name != null) {
                                return name;
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    private void captureSelectedVoiceMetadata(Uri uri) {
        lastSelectedVoiceUri = uri;
        String resolvedName = "";
        String resolvedMime = "";
        try {
            ContentResolver resolver = getContentResolver();
            if (resolver != null) {
                String mime = resolver.getType(uri);
                if (mime != null) {
                    resolvedMime = mime;
                }
                try (Cursor cursor = resolver.query(
                    uri,
                    new String[]{OpenableColumns.DISPLAY_NAME},
                    null,
                    null,
                    null
                )) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) {
                            String name = cursor.getString(idx);
                            if (name != null) {
                                resolvedName = name;
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        lastSelectedVoiceName = resolvedName;
        lastSelectedVoiceMime = resolvedMime;
    }

    public Uri getLastSelectedVoiceUri() {
        return lastSelectedVoiceUri;
    }

    public String getLastSelectedVoiceName() {
        return lastSelectedVoiceName;
    }

    public String getLastSelectedVoiceMime() {
        return lastSelectedVoiceMime;
    }

    public void clearLastSelectedVoiceUri() {
        lastSelectedVoiceUri = null;
        lastSelectedVoiceName = "";
        lastSelectedVoiceMime = "";
    }

    @Override
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO && pendingAudioPermissionRequest != null) {
            boolean granted = grantResults != null
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                pendingAudioPermissionRequest.grant(
                    new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}
                );
            } else {
                pendingAudioPermissionRequest.deny();
            }
            pendingAudioPermissionRequest = null;
            return;
        }
        if (requestCode == REQUEST_MEDIA_IMAGES) {
            mediaPermissionRequestInFlight = false;
            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(this);
            boolean resumed = runtime.onMediaPermissionUpdated();
            if (!resumed && jarvisBridge != null) {
                jarvisBridge.notifyTaskStateChanged(runtime.getTaskEngine().getSnapshot());
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && backCallbackRegistered
            && backInvokedCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback);
            backCallbackRegistered = false;
        }
        if (pendingFilePathCallback != null) {
            pendingFilePathCallback.onReceiveValue(null);
            pendingFilePathCallback = null;
        }
        if (pendingAudioPermissionRequest != null) {
            pendingAudioPermissionRequest.deny();
            pendingAudioPermissionRequest = null;
        }
        if (webView != null) {
            jarvisBridge.detachFromWebView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
