package com.jarvis.ai;

/** One automatic permission prompt per workflow task and media step. Denial never loops. */
final class WorkflowMediaPermissionGate {
    private String attempted = "";
    private String pending = "";

    static String keyFor(TaskModels.TaskSnapshot snapshot) {
        TaskModels.TaskRecord task = snapshot == null ? null : snapshot.currentTask;
        if (task == null || task.state != TaskModels.TaskState.WAITING_USER
            || !"MEDIA_PERMISSION_REQUIRED".equals(task.waitingReason)) return "";
        TaskModels.TaskStepRecord step = task.getCurrentStep();
        if (step == null || (!TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey)
            && !TaskModels.ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name().equals(step.stepKey))) return "";
        return task.taskId + ":" + step.stepKey;
    }

    synchronized boolean begin(String key) {
        if (key == null || key.isEmpty() || key.equals(attempted)) return false;
        attempted = key;
        pending = key;
        return true;
    }

    synchronized boolean consume(String currentKey) {
        if (currentKey == null || currentKey.isEmpty() || !currentKey.equals(pending)) return false;
        pending = "";
        return true;
    }

    synchronized void clearPending() { pending = ""; }
}
