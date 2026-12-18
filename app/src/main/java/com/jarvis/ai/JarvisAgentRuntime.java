package com.jarvis.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import java.lang.ref.WeakReference;

/**
 * Application-scoped runtime holding durable ProjectRepository, TaskStateStore, and TaskEngine
 * so tasks continue running across Activity backgrounding or recreation.
 */
public final class JarvisAgentRuntime {

    private static volatile JarvisAgentRuntime instance;

    private final Context appContext;
    private final ProjectRepository projectRepository;
    private final TaskStateStore taskStateStore;
    private final TaskEngine taskEngine;
    private volatile WeakReference<MainActivity> activeMainActivity = new WeakReference<>(null);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final WorkflowMediaPermissionGate autoPermission = new WorkflowMediaPermissionGate();

    private JarvisAgentRuntime(Context context) {
        this.appContext = context.getApplicationContext();
        this.projectRepository = new ProjectRepository(appContext);
        this.taskStateStore = new TaskStateStore(appContext);
        MediaPermissionController permissionController = new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return MediaPermissionHelper.checkMediaPermission(appContext);
            }

            @Override
            public boolean requestPermission() {
                // The worker is still RUNNING here and the Dashboard may be
                // detached. Present the native dialog only after the engine has
                // durably entered the permission waiting state.
                return false;
            }

            @Override
            public boolean hasWorkflowVideoPermission() {
                return MediaPermissionHelper.hasVideoReadPermission(appContext);
            }
        };
        AndroidYouTubeStepExecutor executor = new AndroidYouTubeStepExecutor(
            appContext,
            this.projectRepository,
            permissionController
        );
        this.taskEngine = new TaskEngine(this.taskStateStore, executor);
        executor.setDiagnosticsSink((projectId, diagnostics) ->
            this.taskEngine.updateActiveTaskDiagnostics(projectId, diagnostics)
        );
        this.taskEngine.addListener(snapshot -> {
            TaskProgressNotifier.update(appContext, snapshot);
            mainHandler.post(this::considerAutomaticMediaPermission);
        });
    }

    public static JarvisAgentRuntime getInstance(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        JarvisAgentRuntime current = instance;
        if (current == null) {
            synchronized (JarvisAgentRuntime.class) {
                current = instance;
                if (current == null) {
                    current = new JarvisAgentRuntime(context);
                    instance = current;
                }
            }
        }
        return current;
    }

    public ProjectRepository getProjectRepository() {
        return projectRepository;
    }

    public TaskStateStore getTaskStateStore() {
        return taskStateStore;
    }

    public TaskEngine getTaskEngine() {
        return taskEngine;
    }

    public void attachMainActivity(MainActivity activity) {
        activeMainActivity = new WeakReference<>(activity);
    }

    public void detachMainActivity(MainActivity activity) {
        MainActivity current = activeMainActivity.get();
        if (current == null || current == activity) {
            activeMainActivity = new WeakReference<>(null);
        }
    }

    public boolean requestMediaPermissionFromActiveUi() {
        MainActivity activity = activeMainActivity.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return false;
        }
        return activity.requestMediaPermissionsForWorkflow();
    }

    private void considerAutomaticMediaPermission() {
        TaskModels.TaskSnapshot snap = taskEngine.getSnapshot();
        String key = WorkflowMediaPermissionGate.keyFor(snap);
        if (key.isEmpty()) {
            autoPermission.clearPending();
            return;
        }
        if (hasPermissionForWaitingStep(snap)) {
            autoPermission.clearPending();
            onMediaPermissionUpdated();
            return;
        }
        if (!autoPermission.begin(key)) return;
        MainActivity activity = activeMainActivity.get();
        if (activity != null && activity.hasWindowFocus() && !activity.isFinishing()
            && !activity.isDestroyed()) {
            onMediaPermissionUiReady(activity);
        } else {
            // ChatGPT/Meta/Flow is still foreground after the previous step.
            // Bring our own Dashboard to the front, not the system permission
            // UI via automation. Android will ask the user normally.
            JarvisAccessibilityService.openWorkflowPermissionDashboard(appContext);
        }
    }

    void onMediaPermissionUiReady(MainActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
            || !activity.hasWindowFocus()) return;
        TaskModels.TaskSnapshot snap = taskEngine.getSnapshot();
        String key = WorkflowMediaPermissionGate.keyFor(snap);
        if (!key.isEmpty() && hasPermissionForWaitingStep(snap)) {
            autoPermission.clearPending();
            onMediaPermissionUpdated();
            return;
        }
        if (autoPermission.consume(key)) activity.requestMediaPermissionsForWorkflow();
    }

    private boolean hasPermissionForWaitingStep(TaskModels.TaskSnapshot snap) {
        if (WorkflowMediaPermissionGate.keyFor(snap).isEmpty()) return false;
        PermissionStatus status = getMediaPermissionStatus();
        if (status == PermissionStatus.DENIED) return false;
        TaskModels.TaskStepRecord cur = snap.currentTask.getCurrentStep();
        return !TaskModels.ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name().equals(cur.stepKey)
            || MediaPermissionHelper.hasVideoReadPermission(appContext);
    }

    public PermissionStatus getMediaPermissionStatus() {
        return MediaPermissionHelper.checkMediaPermission(appContext);
    }

    public boolean onMediaPermissionUpdated() {
        PermissionStatus status = getMediaPermissionStatus();
        boolean hasVideoPerm = MediaPermissionHelper.hasVideoReadPermission(appContext);
        if (status == PermissionStatus.DENIED && !hasVideoPerm) {
            return false;
        }
        TaskModels.TaskSnapshot snap = taskEngine.getSnapshot();
        TaskModels.TaskStepRecord cur = snap.currentTask != null
            ? snap.currentTask.getCurrentStep()
            : null;
        if (!WorkflowMediaPermissionGate.keyFor(snap).isEmpty() && cur != null) {
            if (status != PermissionStatus.DENIED
                && TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(cur.stepKey)) {
                return taskEngine.recheckWaitingStep(
                    "Media permission granted (" + status.name() + "); continuing Meta AI image auto-save."
                );
            }
            if (status != PermissionStatus.DENIED
                && hasVideoPerm
                && TaskModels.ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name().equals(cur.stepKey)) {
                return taskEngine.recheckWaitingStep(
                    "Media photo/video permissions granted (" + status.name() + "); continuing Google Flow automation."
                );
            }
        }
        return false;
    }
}
