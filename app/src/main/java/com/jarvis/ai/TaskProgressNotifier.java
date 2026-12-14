package com.jarvis.ai;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** Publishes native task progress while JARVIS is backgrounded by ChatGPT or another target app. */
public final class TaskProgressNotifier {
    private static final String CHANNEL_ID = "jarvis_task_progress";
    private static final int NOTIFICATION_ID = 7301;

    private TaskProgressNotifier() {
    }

    public static void update(Context context, TaskModels.TaskSnapshot snapshot) {
        if (context == null || snapshot == null) return;
        Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        NotificationManager manager =
            (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        ensureChannel(manager);

        TaskModels.TaskRecord task = snapshot.currentTask;
        if (task == null && !snapshot.recentHistory.isEmpty()) {
            task = snapshot.recentHistory.get(snapshot.recentHistory.size() - 1);
        }
        if (task == null) {
            manager.cancel(NOTIFICATION_ID);
            return;
        }

        TaskModels.TaskStepRecord step = task.getCurrentStep();
        String stepLabel = step != null ? step.label : "Workflow";
        String detail = !task.statusMessage.isEmpty()
            ? task.statusMessage
            : (step != null ? step.detail : "");
        String state = task.state.name().replace('_', ' ');
        String content = "Step " + Math.min(task.currentStepIndex + 1, Math.max(1, task.steps.size()))
            + "/" + task.steps.size() + " · " + task.progressPercent + "% · " + state;
        if (!detail.isEmpty()) content += "\n" + detail;

        Intent openIntent = new Intent(app, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
            app, 7301, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        boolean active = task.state == TaskModels.TaskState.RUNNING
            || task.state == TaskModels.TaskState.PAUSED
            || task.state == TaskModels.TaskState.WAITING_USER
            || task.state == TaskModels.TaskState.QUEUED;

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(app, CHANNEL_ID)
            : new Notification.Builder(app);
        Notification notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("JARVIS · " + task.taskName)
            .setContentText(content)
            .setStyle(new Notification.BigTextStyle().bigText(stepLabel + "\n" + content))
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(active)
            .setAutoCancel(!active)
            .setProgress(100, Math.max(0, Math.min(100, task.progressPercent)), false)
            .build();
        manager.notify(NOTIFICATION_ID, notification);
    }

    private static void ensureChannel(NotificationManager manager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            && manager.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "JARVIS Task Progress", NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Shows the current JARVIS workflow step and progress.");
            manager.createNotificationChannel(channel);
        }
    }
}
