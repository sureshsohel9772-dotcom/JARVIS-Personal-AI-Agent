package com.jarvis.ai;

import android.content.Context;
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
                return requestMediaPermissionFromActiveUi();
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
        this.taskEngine.addListener(snapshot -> TaskProgressNotifier.update(appContext, snapshot));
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
        if (snap.currentTask != null
            && snap.currentTask.state == TaskModels.TaskState.WAITING_USER
            && cur != null) {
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
