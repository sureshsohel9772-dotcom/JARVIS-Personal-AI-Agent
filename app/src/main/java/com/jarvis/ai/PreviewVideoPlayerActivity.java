package com.jarvis.ai;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.io.File;

/**
 * Native Android preview video player (Version 1013).
 *
 * Plays the actual generated Sample 3D MP4 directly via FileProvider content URI with:
 * - Original audio & video quality (zero transcoding)
 * - Play, pause, seek bar via Android MediaController
 * - Fullscreen / landscape toggle with immersive system-bar handling
 * - Quick Share action using FileProvider + temporary read permission
 */
public class PreviewVideoPlayerActivity extends Activity {

    static final String EXTRA_VIDEO_PATH = "jarvis.preview.videoPath";
    static final String EXTRA_VIDEO_TITLE = "jarvis.preview.videoTitle";
    static final String EXTRA_PROJECT_ID = "jarvis.preview.projectId";

    private VideoView videoView;
    private MediaController mediaController;
    private LinearLayout topBar;
    private Button fullscreenBtn;
    private TextView errorView;
    private File previewFile;
    private String displayName = "JARVIS_Preview.mp4";
    private int savedPositionMs = 0;
    private boolean isFullscreen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (savedInstanceState != null) {
            savedPositionMs = savedInstanceState.getInt("pos", 0);
            isFullscreen = savedInstanceState.getBoolean("fullscreen", false);
        }

        String path = getIntent().getStringExtra(EXTRA_VIDEO_PATH);
        String title = getIntent().getStringExtra(EXTRA_VIDEO_TITLE);
        if (title != null && !title.trim().isEmpty()) {
            displayName = title.trim();
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        videoView = new VideoView(this);
        FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        );
        videoView.setLayoutParams(vp);
        root.addView(videoView);

        mediaController = new MediaController(this);
        mediaController.setAnchorView(videoView);
        videoView.setMediaController(mediaController);

        // Top overlay toolbar (Close | Title | Share | Fullscreen).
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xB80F172A);
        int padH = dp(10), padV = dp(8);
        topBar.setPadding(padH, padV, padH, padV);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        );
        topBar.setLayoutParams(tp);
        topBar.setOnApplyWindowInsetsListener((v, insets) -> {
            int topInset = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                topInset = insets.getInsets(WindowInsets.Type.statusBars()).top;
            } else {
                topInset = insets.getSystemWindowInsetTop();
            }
            v.setPadding(padH, padV + topInset, padH, padV);
            return insets;
        });

        Button closeBtn = makeBarButton("✕");
        closeBtn.setContentDescription("Close preview player");
        closeBtn.setOnClickListener(v -> finish());
        topBar.addView(closeBtn);

        TextView titleView = new TextView(this);
        titleView.setText(displayName);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        );
        titleParams.setMargins(dp(8), 0, dp(8), 0);
        titleView.setLayoutParams(titleParams);
        topBar.addView(titleView);

        Button shareBtn = makeBarButton("Share");
        shareBtn.setContentDescription("Share preview video");
        shareBtn.setOnClickListener(v -> shareCurrentPreview());
        topBar.addView(shareBtn);

        fullscreenBtn = makeBarButton(isFullscreen ? "Exit Full" : "Full");
        fullscreenBtn.setContentDescription("Toggle fullscreen playback");
        fullscreenBtn.setOnClickListener(v -> toggleFullscreen());
        LinearLayout.LayoutParams fsParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        fsParams.setMarginStart(dp(6));
        fullscreenBtn.setLayoutParams(fsParams);
        topBar.addView(fullscreenBtn);

        root.addView(topBar);

        errorView = new TextView(this);
        errorView.setTextColor(0xFFFCA5A5);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        errorView.setGravity(Gravity.CENTER);
        errorView.setPadding(dp(24), dp(24), dp(24), dp(24));
        errorView.setVisibility(View.GONE);
        root.addView(errorView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ));

        setContentView(root);

        if (path == null || path.trim().isEmpty()) {
            showError("Preview video path missing.");
            return;
        }
        File f = new File(path);
        if (!f.isFile() || f.length() == 0L) {
            showError("Preview video file not found or empty:\n" + displayName);
            return;
        }
        previewFile = f;

        try {
            Uri contentUri = Sample4PreviewAccessService.contentUriForFile(this, previewFile);
            videoView.setVideoURI(contentUri);
            videoView.setOnPreparedListener(mp -> {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
                if (savedPositionMs > 0) {
                    videoView.seekTo(savedPositionMs);
                }
                videoView.start();
                mediaController.show(2500);
            });
            videoView.setOnErrorListener((mp, what, extra) -> {
                showError("Unable to play preview video (code " + what + "/" + extra + ").");
                return true;
            });
            videoView.setOnTouchListener((v, event) -> {
                if (topBar.getVisibility() == View.VISIBLE && isFullscreen) {
                    topBar.setVisibility(View.GONE);
                } else {
                    topBar.setVisibility(View.VISIBLE);
                }
                return false;
            });
            if (isFullscreen) {
                applyFullscreenMode(true);
            }
        } catch (Exception e) {
            showError("Could not open preview video: " + e.getMessage());
        }
    }

    private void toggleFullscreen() {
        isFullscreen = !isFullscreen;
        applyFullscreenMode(isFullscreen);
    }

    private void applyFullscreenMode(boolean enable) {
        if (enable) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            fullscreenBtn.setText("Exit Full");
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                );
            }
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            fullscreenBtn.setText("Full");
            topBar.setVisibility(View.VISIBLE);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
        }
    }

    private void shareCurrentPreview() {
        if (previewFile == null || !previewFile.isFile()) {
            Toast.makeText(this, "Preview video not available to share.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent chooser = Sample4PreviewAccessService.buildShareIntent(this, previewFile, displayName);
            startActivity(chooser);
        } catch (Exception e) {
            Toast.makeText(this, "Share failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showError(String message) {
        videoView.setVisibility(View.GONE);
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
    }

    private Button makeBarButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(0xFF1E293B);
        b.setMinimumHeight(dp(48));
        b.setMinimumWidth(dp(48));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        return b;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (videoView != null && videoView.isPlaying()) {
            savedPositionMs = videoView.getCurrentPosition();
            videoView.pause();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        int pos = videoView != null ? videoView.getCurrentPosition() : savedPositionMs;
        outState.putInt("pos", Math.max(savedPositionMs, pos));
        outState.putBoolean("fullscreen", isFullscreen);
    }

    @Override
    protected void onDestroy() {
        if (videoView != null) {
            try { videoView.stopPlayback(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
