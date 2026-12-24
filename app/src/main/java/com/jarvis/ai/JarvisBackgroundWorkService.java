package com.jarvis.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Android 16-compatible dataSync foreground service keeping long-running Hindi model downloads,
 * offline Vosk forced alignment, and Quality Preview renders alive safely without blocking the UI
 * thread or WebView bridge.
 */
public final class JarvisBackgroundWorkService extends Service {

    static final String CHANNEL_ID = "jarvis_background_alignment";
    static final int NOTIFICATION_ID = 1017;

    static final String ACTION_UPDATE = "com.jarvis.ai.ACTION_BG_WORK_UPDATE";
    static final String ACTION_STOP = "com.jarvis.ai.ACTION_BG_WORK_STOP";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_TEXT = "text";
    static final String EXTRA_PROGRESS = "progress";
    static final String EXTRA_INDETERMINATE = "indeterminate";

    public static void update(Context context, String title, String text, int progress, boolean indeterminate) {
        if (context == null) return;
        try {
            Intent intent = new Intent(context, JarvisBackgroundWorkService.class);
            intent.setAction(ACTION_UPDATE);
            intent.putExtra(EXTRA_TITLE, title == null ? "JARVIS Processing" : title);
            intent.putExtra(EXTRA_TEXT, text == null ? "" : text);
            intent.putExtra(EXTRA_PROGRESS, Math.max(0, Math.min(100, progress)));
            intent.putExtra(EXTRA_INDETERMINATE, indeterminate);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {
            // Never fail the underlying job if background FGS launch is restricted by OS policy.
        }
    }

    public static void stop(Context context) {
        if (context == null) return;
        try {
            Intent intent = new Intent(context, JarvisBackgroundWorkService.class);
            intent.setAction(ACTION_STOP);
            context.stopService(intent);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }
        String title = intent != null ? intent.getStringExtra(EXTRA_TITLE) : "JARVIS Background Task";
        String text = intent != null ? intent.getStringExtra(EXTRA_TEXT) : "Preparing offline Hindi alignment…";
        int progress = intent != null ? intent.getIntExtra(EXTRA_PROGRESS, 0) : 0;
        boolean indeterminate = intent == null || intent.getBooleanExtra(EXTRA_INDETERMINATE, true);

        Notification notif = buildNotification(title, text, progress, indeterminate);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
        } catch (Throwable ignored) {
            // Android 12+ foreground restriction fallback: notify silently if permitted.
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIFICATION_ID, notif);
            } catch (Throwable ignored2) {}
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        // Android 15/16 dataSync timeout compliance: release foreground state cleanly.
        stopForegroundCompat();
        stopSelf(startId);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "JARVIS Alignment & Rendering",
                NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Live progress for offline Hindi model download, alignment, and preview rendering.");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String title, String text, int progress, boolean indeterminate) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
            ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
            : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        b.setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setProgress(100, progress, indeterminate);
        return b.build();
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
    }
}
