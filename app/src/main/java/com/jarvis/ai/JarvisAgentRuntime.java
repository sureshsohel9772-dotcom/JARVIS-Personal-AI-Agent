package com.jarvis.ai;

import android.content.Context;

/**
 * Application-scoped runtime holding durable ProjectRepository, TaskStateStore, and TaskEngine
 * so tasks continue running across Activity backgrounding or recreation.
 */
public final class JarvisAgentRuntime {

    private static volatile JarvisAgentRuntime instance;

    private final ProjectRepository projectRepository;
    private final TaskStateStore taskStateStore;
    private final TaskEngine taskEngine;

    private JarvisAgentRuntime(Context context) {
        Context appContext = context.getApplicationContext();
        this.projectRepository = new ProjectRepository(appContext);
        this.taskStateStore = new TaskStateStore(appContext);
        AndroidYouTubeStepExecutor executor =
            new AndroidYouTubeStepExecutor(appContext, this.projectRepository);
        this.taskEngine = new TaskEngine(this.taskStateStore, executor);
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
}
