package com.jarvis.ai;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A short-lived, non-exported, focused JARVIS window. No background clipboard access. */
public final class ChatGptClipboardActivity extends Activity {
    private static Request pending;
    private static final ChatGptClipboardFocusLease focusLease = new ChatGptClipboardFocusLease();

    static boolean hasClipboardFocusLease() {
        return focusLease.active(SystemClock.elapsedRealtime());
    }

    static boolean consumeClipboardFocusLease() {
        return focusLease.consume(SystemClock.elapsedRealtime());
    }

    static void clearClipboardFocusLease() {
        focusLease.clear();
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Request request;
    private long deadline;
    private boolean actuallyFocused;

    private static final class Request {
        final long started;
        final CountDownLatch done = new CountDownLatch(1);
        volatile String text = "";
        Request(long started) { this.started = started; }
    }

    static String readAfterCopy(Context context, long started) {
        if (Build.VERSION.SDK_INT < 26) return ""; // Cannot verify clipboard timestamp.
        Request r = new Request(started);
        synchronized (ChatGptClipboardActivity.class) {
            if (pending != null) return "";
            pending = r;
        }
        try {
            Intent intent = new Intent(context, ChatGptClipboardActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            intent.putExtra("started", started);
            context.startActivity(intent);
            return r.done.await(2800, TimeUnit.MILLISECONDS) ? r.text : "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (RuntimeException e) {
            return "";
        } finally {
            synchronized (ChatGptClipboardActivity.class) {
                if (pending == r) pending = null;
            }
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        synchronized (ChatGptClipboardActivity.class) {
            request = pending;
        }
        if (request == null || request.started != getIntent().getLongExtra("started", -1)) {
            request = null;
            finishAndRemoveTask();
            return;
        }
        TextView message = new TextView(this);
        message.setText("JARVIS • Capturing ChatGPT response…");
        message.setGravity(android.view.Gravity.CENTER);
        setContentView(message);
        deadline = SystemClock.elapsedRealtime() + 1800;
        handler.post(read);
    }

    private final Runnable read = new Runnable() {
        @Override public void run() {
            synchronized (ChatGptClipboardActivity.class) {
                if (request == null || pending != request) { finishAndRemoveTask(); return; }
            }
            if (hasWindowFocus()) {
                if (!actuallyFocused) {
                    actuallyFocused = true;
                    focusLease.record(SystemClock.elapsedRealtime());
                }
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    ClipData data = cm == null ? null : cm.getPrimaryClip();
                    ClipDescription desc = data == null ? null : data.getDescription();
                    if (desc != null && ChatGptClipboardCapture.fresh(
                            desc.getTimestamp(), request.started, System.currentTimeMillis())
                        && data.getItemCount() == 1) {
                        CharSequence value = data.getItemAt(0).getText();
                        if (value != null && value.length() > 0 && value.length() <= 262144) {
                            request.text = value.toString();
                            finishAndRemoveTask();
                            return;
                        }
                    }
                } catch (RuntimeException ignored) { /* Fail closed, never log clipboard text. */ }
            }
            if (SystemClock.elapsedRealtime() >= deadline) finishAndRemoveTask();
            else handler.postDelayed(this, 100);
        }
    };

    @Override protected void onDestroy() {
        handler.removeCallbacks(read);
        super.onDestroy();
        if (request != null) request.done.countDown();
    }
}
