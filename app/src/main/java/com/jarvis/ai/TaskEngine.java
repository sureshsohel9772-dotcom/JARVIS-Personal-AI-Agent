package com.jarvis.ai;

import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Real single-thread FIFO native automation engine with durable state persistence,
 * Pause/Resume/Stop/Cancel controls, WAITING_USER confirmation gates, and bounded retries.
 */
public class TaskEngine {

    public static final String TASK_TYPE_YOUTUBE_PRODUCTION = "YOUTUBE_PRODUCTION";
    private static final long DEFAULT_RETRY_DELAY_MS = 1200L;
    private static final int MAX_RECENT_HISTORY = 20;

    public interface StepExecutor {
        StepOutcome execute(TaskRecord task, TaskStepRecord step);

        /** Called when the active step must stop before its next UI action. */
        default void cancelCurrentStep() {
        }
    }

    public interface TaskListener {
        void onTaskStateChanged(TaskSnapshot snapshot);
    }

    private final TaskStateStore stateStore;
    private final StepExecutor stepExecutor;
    private final long retryDelayMs;
    private final Object stateLock = new Object();
    private final CopyOnWriteArraySet<TaskListener> listeners = new CopyOnWriteArraySet<>();
    private final ExecutorService workerExecutor;
    private volatile Thread workerThread;
    private boolean queuePaused;

    private final ArrayDeque<TaskRecord> fifoQueue = new ArrayDeque<>();
    private final List<TaskRecord> recentHistory = new ArrayList<>();
    private TaskRecord activeTask;
    private boolean workerLoopScheduled = false;
    private boolean shutdownRequested = false;

    public TaskEngine(TaskStateStore stateStore, StepExecutor stepExecutor) {
        this(stateStore, stepExecutor, DEFAULT_RETRY_DELAY_MS);
    }

    public TaskEngine(TaskStateStore stateStore, StepExecutor stepExecutor, long retryDelayMs) {
        if (stateStore == null) {
            throw new IllegalArgumentException("TaskStateStore is required.");
        }
        if (stepExecutor == null) {
            throw new IllegalArgumentException("StepExecutor is required.");
        }
        this.stateStore = stateStore;
        this.stepExecutor = stepExecutor;
        this.retryDelayMs = Math.max(0L, retryDelayMs);
        this.workerExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "jarvis-task-engine");
            t.setDaemon(true);
            return t;
        });

        restorePersistedState();
    }

    private void restorePersistedState() {
        TaskStateStore.PersistedState persisted = stateStore.load();
        synchronized (stateLock) {
            fifoQueue.clear();
            recentHistory.clear();
            activeTask = null;

            if (persisted.historyTasks != null) {
                recentHistory.addAll(persisted.historyTasks);
            }
            if (persisted.queuedTasks != null) {
                for (TaskRecord queued : persisted.queuedTasks) {
                    if (queued != null && queued.state == TaskState.QUEUED) {
                        fifoQueue.addLast(queued);
                    }
                }
            }

            if (persisted.activeTask != null) {
                TaskRecord restored = persisted.activeTask;
                if (restored.state == TaskState.RUNNING) {
                    restored.state = TaskState.PAUSED;
                    restored.statusMessage = "Recovered after app restart; tap Resume to continue.";
                    restored.updatedAtMs = System.currentTimeMillis();
                    TaskStepRecord step = restored.getCurrentStep();
                    if (step != null && step.status == StepStatus.RUNNING) {
                        step.status = StepStatus.PENDING;
                    }
                    restored.addHistory(formatTimestamp(restored.updatedAtMs)
                        + " Task recovered as PAUSED after restart.");
                    activeTask = restored;
                    persistLocked();
                } else if (restored.state == TaskState.PAUSED
                    || restored.state == TaskState.WAITING_USER
                    || restored.state == TaskState.QUEUED) {
                    activeTask = restored;
                }
            }
            // A queue without an active task is a stopped queue; require Resume after restart.
            queuePaused = activeTask == null && !fifoQueue.isEmpty();
        }
    }

    public void addListener(TaskListener listener) {
        if (listener != null) {
            listeners.add(listener);
            listener.onTaskStateChanged(getSnapshot());
        }
    }

    public void removeListener(TaskListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public TaskRecord enqueueYouTubeProductionTask(String rawProjectId) {
        String projectId = ProjectRepository.normalizeProjectId(rawProjectId);
        if (projectId == null) {
            projectId = ProjectRepository.DEFAULT_PROJECT_ID;
        }
        List<TaskStepRecord> steps = YouTubeWorkflowPlanner.createYouTubeProductionSteps();
        return enqueueCustomTask(
            "YouTube Video Production Workflow",
            TASK_TYPE_YOUTUBE_PRODUCTION,
            projectId,
            steps
        );
    }

    public TaskRecord enqueueCustomTask(
        String taskName,
        String taskType,
        String projectId,
        List<TaskStepRecord> steps
    ) {
        if (steps == null || steps.isEmpty()) {
            throw new IllegalArgumentException("At least one task step is required.");
        }
        long now = System.currentTimeMillis();
        String taskId = "task_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String safeName = (taskName == null || taskName.trim().isEmpty())
            ? "JARVIS Automation Task"
            : taskName.trim();
        String safeType = (taskType == null || taskType.trim().isEmpty())
            ? TASK_TYPE_YOUTUBE_PRODUCTION
            : taskType.trim();

        List<TaskStepRecord> copiedSteps = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            TaskStepRecord s = steps.get(i);
            copiedSteps.add(new TaskStepRecord(
                i,
                s.stepKey,
                s.label,
                s.requiresUserConfirmation,
                s.targetApp,
                StepStatus.PENDING,
                "",
                0,
                s.maxRetries,
                0L,
                0L
            ));
        }

        TaskRecord task = new TaskRecord(
            taskId,
            safeName,
            safeType,
            projectId,
            TaskState.QUEUED,
            0,
            0,
            "Queued (FIFO position pending).",
            "",
            0,
            "",
            "",
            copiedSteps,
            new ArrayList<>(),
            now,
            now
        );
        task.addHistory(formatTimestamp(now) + " Enqueued: " + safeName);

        TaskSnapshot snapshotToEmit;
        synchronized (stateLock) {
            if (shutdownRequested) {
                throw new IllegalStateException("TaskEngine has been shut down.");
            }
            if (activeTask == null && !queuePaused) {
                activeTask = task;
                activeTask.state = TaskState.RUNNING;
                activeTask.statusMessage = "Starting step 1/" + copiedSteps.size() + "...";
                activeTask.updatedAtMs = System.currentTimeMillis();
                activeTask.addHistory(formatTimestamp(activeTask.updatedAtMs) + " Task started.");
            } else {
                fifoQueue.addLast(task);
                task.statusMessage = "Queued at position #" + fifoQueue.size();
            }
            persistLocked();
            snapshotToEmit = createSnapshotLocked();
            scheduleWorkerIfNeededLocked();
            stateLock.notifyAll();
        }
        emitSnapshot(snapshotToEmit);
        return copyTask(task);
    }

    public boolean pause() {
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;
        synchronized (stateLock) {
            if (activeTask != null && (activeTask.state == TaskState.RUNNING
                || activeTask.state == TaskState.QUEUED)) {
                long now = System.currentTimeMillis();
                // Pause at a safe step boundary. Do not interrupt a partially submitted
                // external-app action; completed artifacts are rechecked before resuming.
                activeTask.state = TaskState.PAUSED;
                activeTask.statusMessage = "Paused by user; current safe step will finish before waiting.";
                activeTask.updatedAtMs = now;
                activeTask.addHistory(formatTimestamp(now) + " Task pause requested by user.");
                persistLocked();
                snapshotToEmit = createSnapshotLocked();
                stateLock.notifyAll();
                changed = true;
            }
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        return changed;
    }

    public boolean resume() {
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;
        synchronized (stateLock) {
            if (shutdownRequested) {
                return false;
            }
            if (activeTask != null && (activeTask.state == TaskState.PAUSED
                || activeTask.state == TaskState.WAITING_USER)) {
                queuePaused = false;
                long now = System.currentTimeMillis();
                TaskState previousState = activeTask.state;
                if (previousState == TaskState.WAITING_USER) {
                    // Resume must re-check the current gated step. Never skip it or mark it
                    // complete without the StepExecutor verifying its real output.
                    TaskStepRecord currentStep = activeTask.getCurrentStep();
                    if (currentStep == null) {
                        return false;
                    }
                    if ("META_AI_IMAGE_PROMPT_INVALID".equals(activeTask.waitingReason)) {
                        rewindToImagePromptGenerationLocked(activeTask);
                        currentStep = activeTask.getCurrentStep();
                        if (currentStep == null) return false;
                    }
                    currentStep.status = StepStatus.PENDING;
                    activeTask.waitingReason = "";
                    activeTask.waitingActionHint = "";
                    activeTask.lastError = "";
                    activeTask.statusMessage = "Resume: checking saved progress for step "
                        + (activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size()
                        + ": " + currentStep.label
                        + ". Completed scene artifacts will be skipped.";
                    activeTask.addHistory(formatTimestamp(now)
                        + " Resume requested; re-checking the current waiting step.");
                } else {
                    TaskStepRecord currentStep = activeTask.getCurrentStep();
                    if (currentStep != null && (currentStep.status == StepStatus.RUNNING
                        || currentStep.status == StepStatus.WAITING_USER)) {
                        currentStep.status = StepStatus.PENDING;
                    }
                    activeTask.waitingReason = "";
                    activeTask.waitingActionHint = "";
                    activeTask.lastError = "";
                    String stepDesc = currentStep != null
                        ? ((activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size() + ": " + currentStep.label)
                        : "next pending step";
                    activeTask.statusMessage = "Resume: continuing paused step "
                        + stepDesc + " without resetting saved progress.";
                    activeTask.addHistory(formatTimestamp(now) + " Task resumed by user.");
                }
                activeTask.state = TaskState.RUNNING;
                activeTask.updatedAtMs = now;
                persistLocked();
                snapshotToEmit = createSnapshotLocked();
                changed = true;
            } else if (activeTask != null && activeTask.state == TaskState.RUNNING) {
                // Idempotent Resume: a task can remain RUNNING after its worker exits
                // (for example, an interrupted retry wait). Re-attach the worker when
                // needed instead of rejecting the Resume tap as "not paused".
                queuePaused = false;
                snapshotToEmit = createSnapshotLocked();
                changed = true;
            } else if (activeTask == null && !fifoQueue.isEmpty()) {
                queuePaused = false;
                promoteNextQueuedTaskLocked();
                persistLocked();
                snapshotToEmit = createSnapshotLocked();
                scheduleWorkerIfNeededLocked();
                stateLock.notifyAll();
                changed = true;
            }
        }
        if (changed) {
            stepExecutor.cancelCurrentStep();
        }
        if (snapshotToEmit != null) {
            // Publish restored state before the worker can launch an external app.
            emitSnapshot(snapshotToEmit);
        }
        if (changed) {
            scheduleWorkerAfterSnapshot();
        }
        return changed;
    }

    /**
     * Stops the currently active task (transitions it to CANCELLED) and keeps any remaining
     * queued tasks paused in queue until resumed or individually cancelled.
     */
    public boolean stop() {
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;
        boolean interruptStep = false;
        Thread threadToInterrupt = null;
        synchronized (stateLock) {
            if (activeTask != null || !fifoQueue.isEmpty()) {
                queuePaused = true;
                if (activeTask != null) {
                    TaskStepRecord currentStep = activeTask.getCurrentStep();
                    interruptStep = currentStep != null && currentStep.status == StepStatus.RUNNING;
                    threadToInterrupt = interruptStep ? workerThread : null;
                    cancelTaskRecordLocked(activeTask, "Stopped by user.");
                    archiveAndClearActiveLocked();
                }
                persistLocked();
                snapshotToEmit = createSnapshotLocked();
                stateLock.notifyAll();
                changed = true;
            }
        }
        if (interruptStep) {
            stepExecutor.cancelCurrentStep();
            if (threadToInterrupt != null) threadToInterrupt.interrupt();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        return changed;
    }

    /**
     * Cancels a specific task (either currently active or waiting in FIFO queue).
     * If the active task is cancelled, the remaining FIFO queue stays paused.
     */
    public boolean cancelTask(String taskId) {
        if (taskId == null || taskId.trim().isEmpty()) {
            return stop();
        }
        String targetId = taskId.trim();
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;
        boolean interruptStep = false;
        Thread threadToInterrupt = null;

        synchronized (stateLock) {
            if (activeTask != null && targetId.equals(activeTask.taskId)) {
                TaskStepRecord currentStep = activeTask.getCurrentStep();
                interruptStep = currentStep != null && currentStep.status == StepStatus.RUNNING;
                threadToInterrupt = interruptStep ? workerThread : null;
                cancelTaskRecordLocked(activeTask, "Cancelled by user.");
                archiveAndClearActiveLocked();
                // Cancel means stop this workflow without silently starting another queued
                // workflow (which could immediately launch ChatGPT and submit a new prompt).
                queuePaused = true;
                persistLocked();
                snapshotToEmit = createSnapshotLocked();
                scheduleWorkerIfNeededLocked();
                stateLock.notifyAll();
                changed = true;
            } else {
                Iterator<TaskRecord> it = fifoQueue.iterator();
                while (it.hasNext()) {
                    TaskRecord queued = it.next();
                    if (targetId.equals(queued.taskId)) {
                        it.remove();
                        cancelTaskRecordLocked(queued, "Cancelled while in queue.");
                        addToHistoryLocked(queued);
                        persistLocked();
                        snapshotToEmit = createSnapshotLocked();
                        changed = true;
                        break;
                    }
                }
            }
        }

        if (interruptStep) {
            stepExecutor.cancelCurrentStep();
            if (threadToInterrupt != null) threadToInterrupt.interrupt();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        return changed;
    }

    /**
     * Explicit user confirmation for steps that paused in WAITING_USER
     * (e.g., login/CAPTCHA resolved, Accessibility enabled, AI output verified, VN export finished).
     */
    public boolean confirmWaitingStep(String userNote) {
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;

        synchronized (stateLock) {
            if (shutdownRequested || activeTask == null || activeTask.state != TaskState.WAITING_USER) {
                return false;
            }
            TaskStepRecord step = activeTask.getCurrentStep();
            long now = System.currentTimeMillis();
            if (step != null) {
                step.status = StepStatus.COMPLETED;
                step.finishedAtMs = now;
                String note = (userNote != null && !userNote.trim().isEmpty())
                    ? userNote.trim()
                    : "Confirmed by user.";
                step.detail = step.detail.isEmpty() ? note : (step.detail + " | " + note);
            }
            activeTask.waitingReason = "";
            activeTask.waitingActionHint = "";
            activeTask.lastError = "";
            activeTask.progressPercent = computeProgressPercentLocked(activeTask);
            activeTask.updatedAtMs = now;
            activeTask.addHistory(formatTimestamp(now) + " Step "
                + (activeTask.currentStepIndex + 1) + " confirmed by user.");

            if (activeTask.currentStepIndex + 1 >= activeTask.steps.size()) {
                activeTask.state = TaskState.COMPLETED;
                activeTask.progressPercent = 100;
                activeTask.statusMessage = "All " + activeTask.steps.size()
                    + " steps verified and completed.";
                activeTask.addHistory(formatTimestamp(now) + " Task completed.");
                archiveAndClearActiveLocked();
                promoteNextQueuedTaskLocked();
            } else {
                activeTask.currentStepIndex += 1;
                activeTask.state = TaskState.RUNNING;
                TaskStepRecord nextStep = activeTask.getCurrentStep();
                archiveAndResetStepDiagnosticsLocked(activeTask, step, nextStep, now);
                activeTask.statusMessage = "Continuing step "
                    + (activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size()
                    + (nextStep != null ? (": " + nextStep.label) : "");
            }

            persistLocked();
            snapshotToEmit = createSnapshotLocked();
            changed = true;
        }

        if (changed) {
            stepExecutor.cancelCurrentStep();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        if (changed) {
            scheduleWorkerAfterSnapshot();
        }
        return changed;
    }

    /**
     * Re-runs the current WAITING_USER step through StepExecutor without blindly marking it COMPLETED.
     * Ensures Phase 2 steps complete only when real prompt/media/final-MP4 verification passes.
     */
    public boolean recheckWaitingStep(String userNote) {
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;

        synchronized (stateLock) {
            if (shutdownRequested || activeTask == null || activeTask.state != TaskState.WAITING_USER) {
                return false;
            }
            TaskStepRecord step = activeTask.getCurrentStep();
            if ("META_AI_IMAGE_PROMPT_INVALID".equals(activeTask.waitingReason)) {
                rewindToImagePromptGenerationLocked(activeTask);
                step = activeTask.getCurrentStep();
            }
            long now = System.currentTimeMillis();
            if (step != null) {
                step.status = StepStatus.PENDING;
                if (userNote != null && !userNote.trim().isEmpty()) {
                    step.detail = userNote.trim();
                }
            }
            activeTask.waitingReason = "";
            activeTask.waitingActionHint = "";
            activeTask.lastError = "";
            activeTask.state = TaskState.RUNNING;
            activeTask.updatedAtMs = now;
            activeTask.statusMessage = "Verifying step "
                + (activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size()
                + (step != null ? (": " + step.label) : "");
            activeTask.addHistory(formatTimestamp(now) + " Re-checking step "
                + (activeTask.currentStepIndex + 1)
                + (userNote != null && !userNote.trim().isEmpty() ? (" (" + userNote.trim() + ")") : "."));

            persistLocked();
            snapshotToEmit = createSnapshotLocked();
            changed = true;
        }

        if (changed) {
            stepExecutor.cancelCurrentStep();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        if (changed) {
            scheduleWorkerAfterSnapshot();
        }
        return changed;
    }

    /**
     * A bad saved image prompt discovered at Meta AI invalidates Step 4.
     * Rewind the workflow to ChatGPT image-prompt generation so its artifact
     * repair logic can discard the first bad scene and regenerate it.
     */
    private void rewindToImagePromptGenerationLocked(TaskRecord task) {
        if (task == null || task.steps == null) return;
        int target = -1;
        for (int i = 0; i < task.steps.size(); i++) {
            TaskStepRecord candidate = task.steps.get(i);
            if (candidate != null
                && "CHATGPT_IMAGE_PROMPT_GENERATION".equals(candidate.stepKey)) {
                target = i;
                break;
            }
        }
        if (target < 0 || target > task.currentStepIndex) return;
        for (int i = target; i < task.steps.size(); i++) {
            TaskStepRecord candidate = task.steps.get(i);
            if (candidate != null) {
                candidate.status = StepStatus.PENDING;
                candidate.detail = "";
                candidate.finishedAtMs = 0L;
            }
        }
        task.currentStepIndex = target;
        task.progressPercent = computeProgressPercentLocked(task);
        task.addHistory(formatTimestamp(System.currentTimeMillis())
            + " Invalid Meta AI image prompt detected; rewound to ChatGPT Image Prompt Generation.");
    }

    /**
     * Retries or wakes the workflow for the given project when it is WAITING_USER, PAUSED,
     * or archived as FAILED in recentHistory. Preserves completed steps and scene artifacts.
     */
    /** Switch the video route only while Step 7 is genuinely waiting (no active encoder or UI action). */
    public boolean switchVideoModeAtWaitingStep(ProjectRepository repo, String projectId,
            boolean local, boolean redoAll) {
        synchronized (stateLock) {
            if (shutdownRequested || activeTask == null || activeTask.state != TaskState.WAITING_USER
                || !activeTask.projectId.equals(projectId) || activeTask.getCurrentStep() == null
                || !"GOOGLE_FLOW_VIDEO_GENERATION".equals(activeTask.getCurrentStep().stepKey)
                || (!local && redoAll)) return false;
            return repo.updateWorkflowArtifacts(projectId,data ->
                LocalImageAnimationMode.prepare(data,local,redoAll));
        }
    }

    /** Explicitly rebuild only the local edit and verification of a completed YouTube project.
     * Never resets generated clips or queues another external-app workflow. */
    public boolean reeditCompletedVideo(String rawProjectId) {
        String projectId=ProjectRepository.normalizeProjectId(rawProjectId);
        if(projectId==null)return false;
        TaskSnapshot snapshot;
        synchronized(stateLock){
            if(shutdownRequested||activeTask!=null||!fifoQueue.isEmpty())return false;
            TaskRecord restored=null;
            for(int i=recentHistory.size()-1;i>=0;i--){
                TaskRecord candidate=recentHistory.get(i);
                if(!projectId.equals(candidate.projectId)||candidate.state!=TaskState.COMPLETED)continue;
                if(candidate.steps.size()!=9||!"VN_EDITOR_HANDOFF".equals(candidate.steps.get(7).stepKey)
                    ||!"FINAL_OUTPUT_VERIFICATION".equals(candidate.steps.get(8).stepKey))continue;
                boolean ready=true;
                for(int j=0;j<7;j++)if(candidate.steps.get(j).status!=StepStatus.COMPLETED)ready=false;
                if(!ready)continue;
                restored=copyTask(candidate);
                recentHistory.remove(i);
                break;
            }
            if(restored==null)return false;
            long now=System.currentTimeMillis();
            for(int i=7;i<9;i++){
                TaskStepRecord step=restored.steps.get(i);
                step.status=StepStatus.PENDING;step.attempts=0;step.startedAtMs=0L;step.finishedAtMs=0L;step.detail="";
                restored.stepDiagnosticsHistory.remove(step.stepKey);
            }
            restored.currentStepIndex=7;restored.state=TaskState.RUNNING;restored.progressPercent=computeProgressPercentLocked(restored);
            restored.retryCount=0;restored.lastError="";restored.waitingReason="";restored.waitingActionHint="";
            restored.updatedAtMs=now;restored.statusMessage="Sample 4: rendering final video only; Steps 1–7 preserved.";
            restored.addHistory(formatTimestamp(now)+" "+restored.statusMessage);
            archiveAndResetStepDiagnosticsLocked(restored,null,restored.getCurrentStep(),now);
            activeTask=restored;queuePaused=false;persistLocked();snapshot=createSnapshotLocked();
        }
        emitSnapshot(snapshot);scheduleWorkerAfterSnapshot();return true;
    }

    public boolean recheckOrRetryProjectStep(String rawProjectId, String userNote) {
        String projectId = ProjectRepository.normalizeProjectId(rawProjectId);
        if (projectId == null) {
            projectId = ProjectRepository.DEFAULT_PROJECT_ID;
        }
        TaskSnapshot snapshotToEmit = null;
        boolean changed = false;

        synchronized (stateLock) {
            if (shutdownRequested) {
                return false;
            }
            if (activeTask != null && projectId.equals(activeTask.projectId)) {
                if (activeTask.state == TaskState.WAITING_USER || activeTask.state == TaskState.PAUSED) {
                    long now = System.currentTimeMillis();
                    queuePaused = false;
                    TaskStepRecord step = activeTask.getCurrentStep();
                    if (step != null) {
                        step.status = StepStatus.PENDING;
                        step.attempts = 0;
                        if (userNote != null && !userNote.trim().isEmpty()) {
                            step.detail = userNote.trim();
                        }
                    }
                    activeTask.waitingReason = "";
                    activeTask.waitingActionHint = "";
                    activeTask.lastError = "";
                    activeTask.state = TaskState.RUNNING;
                    activeTask.updatedAtMs = now;
                    activeTask.statusMessage = (userNote != null && !userNote.trim().isEmpty())
                        ? userNote.trim()
                        : ("Retrying step " + (activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size());
                    activeTask.addHistory(formatTimestamp(now) + " " + activeTask.statusMessage);
                    persistLocked();
                    snapshotToEmit = createSnapshotLocked();
                    changed = true;
                } else if (activeTask.state == TaskState.RUNNING) {
                    queuePaused = false;
                    snapshotToEmit = createSnapshotLocked();
                    changed = true;
                }
            } else if (activeTask == null) {
                for (int i = recentHistory.size() - 1; i >= 0; i--) {
                    TaskRecord candidate = recentHistory.get(i);
                    if (candidate != null
                        && projectId.equals(candidate.projectId)
                        && candidate.state == TaskState.FAILED) {
                        recentHistory.remove(i);
                        TaskRecord restored = copyTask(candidate);
                        long now = System.currentTimeMillis();
                        queuePaused = false;
                        TaskStepRecord step = restored.getCurrentStep();
                        if (step != null) {
                            step.status = StepStatus.PENDING;
                            step.attempts = 0;
                            step.finishedAtMs = 0L;
                            if (userNote != null && !userNote.trim().isEmpty()) {
                                step.detail = userNote.trim();
                            }
                        }
                        restored.state = TaskState.RUNNING;
                        restored.waitingReason = "";
                        restored.waitingActionHint = "";
                        restored.lastError = "";
                        restored.updatedAtMs = now;
                        restored.statusMessage = (userNote != null && !userNote.trim().isEmpty())
                            ? userNote.trim()
                            : ("Retrying failed step " + (restored.currentStepIndex + 1) + "/" + restored.steps.size());
                        restored.addHistory(formatTimestamp(now) + " Restored failed task for user retry.");
                        activeTask = restored;
                        persistLocked();
                        snapshotToEmit = createSnapshotLocked();
                        changed = true;
                        break;
                    }
                }
            }
        }

        if (changed) {
            stepExecutor.cancelCurrentStep();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
        if (changed) {
            scheduleWorkerAfterSnapshot();
        }
        return changed;
    }

    /** Updates live workflow telemetry on the active task and notifies listeners without resetting durable step progress. */
    public void updateActiveTaskDiagnostics(String projectId, TaskModels.LiveDiagnostics diagnostics) {
        if (diagnostics == null) {
            return;
        }
        TaskSnapshot snapshotToEmit = null;
        synchronized (stateLock) {
            if (shutdownRequested || activeTask == null) {
                return;
            }
            if (projectId != null && !projectId.isEmpty() && !projectId.equals(activeTask.projectId)) {
                return;
            }
            TaskModels.LiveDiagnostics updated = diagnostics.copy();
            if (updated.updatedAtMs <= 0L) {
                updated.updatedAtMs = System.currentTimeMillis();
            }
            activeTask.liveDiagnostics = updated;
            // Clear stale previous errors once the running step emits healthy progress,
            // preserving the historical error inside the task history log.
            if (activeTask.state == TaskState.RUNNING
                && (updated.lastError == null || updated.lastError.isEmpty())
                && updated.currentAction != null && !updated.currentAction.isEmpty()
                && !activeTask.lastError.isEmpty()) {
                activeTask.addHistory(formatTimestamp(updated.updatedAtMs) + " Cleared recovered error: " + activeTask.lastError);
                activeTask.lastError = "";
                activeTask.waitingReason = "";
                activeTask.waitingActionHint = "";
            }
            int livePct = computeLiveProgressPercentLocked(activeTask, updated);
            if (livePct > activeTask.progressPercent && activeTask.state == TaskState.RUNNING) {
                activeTask.progressPercent = livePct;
            }
            activeTask.updatedAtMs = Math.max(activeTask.updatedAtMs, updated.updatedAtMs);
            snapshotToEmit = createSnapshotLocked();
        }
        if (snapshotToEmit != null) {
            emitSnapshot(snapshotToEmit);
        }
    }

    /**
     * Computes truthful in-step progress strictly below the next completed step boundary.
     * Never reports 100% or COMPLETED before actual final MP4 verification finishes.
     */
    static int computeLiveProgressPercentLocked(TaskRecord task, TaskModels.LiveDiagnostics d) {
        if (task == null || task.steps.isEmpty()) return 0;
        int totalSteps = task.steps.size();
        int completed = 0;
        for (TaskStepRecord step : task.steps) {
            if (step.status == StepStatus.COMPLETED) completed++;
        }
        int basePct = (completed * 100) / totalSteps;
        int maxStepPct = Math.min(99, ((completed + 1) * 100) / totalSteps - 1);
        if (maxStepPct <= basePct || d == null || d.currentAction == null) return basePct;

        double fraction = -1.0;
        String action = d.currentAction;
        java.util.regex.Matcher partPct = java.util.regex.Pattern.compile("PART_(\\d+)_OF_(\\d+).*?_(\\d+)_PERCENT").matcher(action);
        java.util.regex.Matcher verifiedParts = java.util.regex.Pattern.compile("VERIFIED_PARTS_(\\d+)_OF_(\\d+)").matcher(action);
        java.util.regex.Matcher editPct = java.util.regex.Pattern.compile("EDITING_1080P_(\\d+)_PERCENT").matcher(action);
        java.util.regex.Matcher sceneCheck = java.util.regex.Pattern.compile("SCENE_(\\d+)_OF_(\\d+)_").matcher(action);

        if (partPct.find()) {
            int p = Integer.parseInt(partPct.group(1));
            int total = Math.max(1, Integer.parseInt(partPct.group(2)));
            int inner = Math.max(0, Math.min(100, Integer.parseInt(partPct.group(3))));
            fraction = 0.20 + 0.65 * (((p - 1) + inner / 100.0) / total);
        } else if (verifiedParts.find()) {
            int p = Integer.parseInt(verifiedParts.group(1));
            int total = Math.max(1, Integer.parseInt(verifiedParts.group(2)));
            fraction = 0.20 + 0.65 * (p / (double) total);
        } else if (action.startsWith("LONG_VIDEO_JOIN_")) {
            java.util.regex.Matcher jm = java.util.regex.Pattern.compile("(\\d+)_PERCENT").matcher(action);
            int inner = jm.find() ? Math.max(0, Math.min(100, Integer.parseInt(jm.group(1)))) : 50;
            fraction = 0.85 + 0.10 * (inner / 100.0);
        } else if (action.startsWith("LONG_VIDEO_VERIFYING_")) {
            fraction = 0.95;
        } else if (editPct.find()) {
            int inner = Math.max(0, Math.min(100, Integer.parseInt(editPct.group(1))));
            fraction = 0.20 + 0.72 * (inner / 100.0);
        } else if (sceneCheck.find()) {
            int s = Integer.parseInt(sceneCheck.group(1));
            int total = Math.max(1, Integer.parseInt(sceneCheck.group(2)));
            fraction = 0.18 * (s / (double) total);
        }
        if (fraction < 0.0) return basePct;
        fraction = Math.max(0.0, Math.min(1.0, fraction));
        return Math.max(basePct, Math.min(maxStepPct, basePct + (int) Math.floor(fraction * (maxStepPct - basePct))));
    }

    public TaskSnapshot getSnapshot() {
        synchronized (stateLock) {
            return createSnapshotLocked();
        }
    }

    public void shutdown() {
        synchronized (stateLock) {
            shutdownRequested = true;
            stateLock.notifyAll();
        }
        stepExecutor.cancelCurrentStep();
        workerExecutor.shutdownNow();
    }

    /**
     * Start or wake the worker only after listeners have received the updated task snapshot.
     * This keeps Resume/Confirm progress visible before an external app is brought foreground.
     */
    private void scheduleWorkerAfterSnapshot() {
        synchronized (stateLock) {
            scheduleWorkerIfNeededLocked();
            stateLock.notifyAll();
        }
    }

    private void scheduleWorkerIfNeededLocked() {
        if (!workerLoopScheduled && !shutdownRequested) {
            workerLoopScheduled = true;
            workerExecutor.execute(this::runWorkerLoop);
        }
    }

    private void runWorkerLoop() {
        workerThread = Thread.currentThread();
        try {
            runWorkerLoopInternal();
        } finally {
            synchronized (stateLock) {
                if (workerThread == Thread.currentThread()) {
                    workerThread = null;
                }
                // Keep the worker lifecycle flag truthful. If the loop exits while
                // a task is still RUNNING, schedule a replacement worker so the task
                // cannot become permanently stranded in RUNNING state.
                workerLoopScheduled = false;
                if (!shutdownRequested
                    && ((activeTask != null && activeTask.state == TaskState.RUNNING)
                        || (activeTask == null && !queuePaused && !fifoQueue.isEmpty()))) {
                    scheduleWorkerIfNeededLocked();
                }
                stateLock.notifyAll();
            }
        }
    }

    private void runWorkerLoopInternal() {
        while (true) {
            TaskRecord taskToRun;
            TaskStepRecord stepToRun;
            int stepIdx;

            synchronized (stateLock) {
                while (true) {
                    if (shutdownRequested) {
                        workerLoopScheduled = false;
                        return;
                    }
                    if (activeTask == null) {
                        promoteNextQueuedTaskLocked();
                        if (activeTask != null) {
                            persistLocked();
                            emitSnapshotAsyncLocked();
                        }
                    }
                    if (activeTask == null) {
                        workerLoopScheduled = false;
                        return;
                    }
                    if (activeTask.state == TaskState.PAUSED || activeTask.state == TaskState.WAITING_USER) {
                        try {
                            stateLock.wait(500L);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            workerLoopScheduled = false;
                            return;
                        }
                        continue;
                    }
                    if (activeTask.state != TaskState.RUNNING) {
                        archiveAndClearActiveLocked();
                        continue;
                    }
                    stepToRun = activeTask.getCurrentStep();
                    if (stepToRun == null) {
                        long now = System.currentTimeMillis();
                        activeTask.state = TaskState.COMPLETED;
                        activeTask.progressPercent = 100;
                        activeTask.statusMessage = "Task completed.";
                        activeTask.updatedAtMs = now;
                        archiveAndClearActiveLocked();
                        persistLocked();
                        emitSnapshotAsyncLocked();
                        continue;
                    }

                    long now = System.currentTimeMillis();
                    stepToRun.status = StepStatus.RUNNING;
                    if (stepToRun.startedAtMs == 0L) {
                        stepToRun.startedAtMs = now;
                    }
                    activeTask.statusMessage = "Running step "
                        + (activeTask.currentStepIndex + 1) + "/" + activeTask.steps.size()
                        + ": " + stepToRun.label;
                    activeTask.updatedAtMs = now;
                    taskToRun = copyTask(activeTask);
                    stepIdx = activeTask.currentStepIndex;
                    persistLocked();
                    break;
                }
            }

            emitSnapshot(getSnapshot());

            StepOutcome outcome;
            try {
                TaskStepRecord stepCopy = taskToRun.steps.get(stepIdx);
                outcome = stepExecutor.execute(taskToRun, stepCopy);
                if (outcome == null) {
                    outcome = StepOutcome.fatalError("Step executor returned null outcome.");
                }
            } catch (RuntimeException e) {
                outcome = StepOutcome.fatalError(
                    "Unexpected step error: " + e.getClass().getSimpleName()
                );
            } finally {
                // Clear the cancellation interrupt before the worker processes the next task.
                Thread.interrupted();
            }

            boolean shouldWaitRetry = false;
            TaskSnapshot snapshotAfterStep = null;

            synchronized (stateLock) {
                if (shutdownRequested) {
                    workerLoopScheduled = false;
                    return;
                }
                if (activeTask == null || !taskToRun.taskId.equals(activeTask.taskId)) {
                    // Task was cancelled or stopped while step ran
                    continue;
                }

                // A pause request must not discard a step outcome. The external action may
                // already have completed (for example, ChatGPT may have submitted and saved
                // this scene). Commit that outcome once, then remain PAUSED before the next step.
                if (activeTask.state != TaskState.RUNNING
                    && activeTask.state != TaskState.PAUSED) {
                    continue;
                } else {
                    final boolean pauseAfterStep = activeTask.state == TaskState.PAUSED;
                    TaskStepRecord liveStep = activeTask.getCurrentStep();
                    long now = System.currentTimeMillis();
                    activeTask.updatedAtMs = now;

                    switch (outcome.type) {
                        case COMPLETED: {
                            if (liveStep != null) {
                                liveStep.status = StepStatus.COMPLETED;
                                liveStep.detail = outcome.detail;
                                liveStep.finishedAtMs = now;
                            }
                            activeTask.lastError = "";
                            activeTask.waitingReason = "";
                            activeTask.waitingActionHint = "";
                            activeTask.progressPercent = computeProgressPercentLocked(activeTask);
                            activeTask.addHistory(formatTimestamp(now) + " Completed step "
                                + (activeTask.currentStepIndex + 1) + ": "
                                + (liveStep != null ? liveStep.label : ""));

                            if (activeTask.currentStepIndex + 1 >= activeTask.steps.size()) {
                                activeTask.state = TaskState.COMPLETED;
                                activeTask.progressPercent = 100;
                                activeTask.statusMessage = "All " + activeTask.steps.size()
                                    + " steps completed.";
                                activeTask.addHistory(formatTimestamp(now) + " Task completed.");
                                archiveAndClearActiveLocked();
                                promoteNextQueuedTaskLocked();
                            } else {
                                activeTask.currentStepIndex += 1;
                                TaskStepRecord nextStep = activeTask.getCurrentStep();
                                archiveAndResetStepDiagnosticsLocked(activeTask, liveStep, nextStep, now);
                                activeTask.statusMessage = "Ready for step "
                                    + (activeTask.currentStepIndex + 1) + "/"
                                    + activeTask.steps.size();
                                if (pauseAfterStep && activeTask.state == TaskState.RUNNING) {
                                    activeTask.state = TaskState.PAUSED;
                                    activeTask.statusMessage = "Paused safely after completing the current step. Tap Resume to continue with the next step.";
                                    activeTask.addHistory(formatTimestamp(now)
                                        + " Pause applied at completed step boundary.");
                                }
                            }
                            persistLocked();
                            snapshotAfterStep = createSnapshotLocked();
                            break;
                        }
                        case CONTINUE: {
                            // The current step has safely persisted one unit of incremental
                            // work (for example, one scene prompt). Keep the same step active
                            // and immediately execute it again; this is not a retry and must
                            // not require user confirmation or consume retry budget.
                            if (liveStep != null) {
                                liveStep.status = StepStatus.PENDING;
                                liveStep.detail = outcome.detail;
                            }
                            activeTask.waitingReason = "";
                            activeTask.waitingActionHint = "";
                            activeTask.lastError = "";
                            activeTask.statusMessage = outcome.detail;
                            activeTask.updatedAtMs = now;
                            activeTask.addHistory(formatTimestamp(now) + " Continuing same step automatically: "
                                + (liveStep != null ? liveStep.label : ""));
                            persistLocked();
                            snapshotAfterStep = createSnapshotLocked();
                            break;
                        }
                        case WAITING_USER: {
                            if (liveStep != null) {
                                liveStep.status = StepStatus.WAITING_USER;
                                liveStep.detail = outcome.detail;
                            }
                            activeTask.state = TaskState.WAITING_USER;
                            activeTask.waitingReason = outcome.waitingReason;
                            activeTask.waitingActionHint = outcome.waitingActionHint;
                            activeTask.statusMessage = outcome.detail;
                            activeTask.addHistory(formatTimestamp(now) + " Waiting for user at step "
                                + (activeTask.currentStepIndex + 1) + ": " + outcome.waitingReason);
                            persistLocked();
                            snapshotAfterStep = createSnapshotLocked();
                            break;
                        }
                        case RETRYABLE_ERROR: {
                            if (liveStep != null) {
                                liveStep.attempts += 1;
                                liveStep.detail = outcome.detail;
                            }
                            activeTask.retryCount += 1;
                            activeTask.lastError = outcome.detail;
                            int attempts = liveStep != null ? liveStep.attempts : 1;
                            int maxRetries = liveStep != null ? liveStep.maxRetries : 0;

                            if (attempts <= maxRetries) {
                                if (liveStep != null) {
                                    liveStep.status = StepStatus.PENDING;
                                }
                                activeTask.statusMessage = "Retrying step "
                                    + (activeTask.currentStepIndex + 1) + " (" + attempts + "/"
                                    + maxRetries + "): " + outcome.detail;
                                activeTask.addHistory(formatTimestamp(now) + " Retry " + attempts
                                    + "/" + maxRetries + ": " + outcome.detail);
                                if (pauseAfterStep && activeTask.state == TaskState.RUNNING) {
                                    activeTask.state = TaskState.PAUSED;
                                    activeTask.statusMessage = "Paused safely before retrying the current step. Tap Resume to retry.";
                                    shouldWaitRetry = false;
                                } else {
                                    shouldWaitRetry = true;
                                }
                            } else {
                                if (liveStep != null) {
                                    liveStep.status = StepStatus.FAILED;
                                    liveStep.finishedAtMs = now;
                                }
                                activeTask.state = TaskState.FAILED;
                                activeTask.statusMessage = "Failed after " + maxRetries
                                    + " retries: " + outcome.detail;
                                activeTask.addHistory(formatTimestamp(now) + " Step failed: "
                                    + outcome.detail);
                                archiveAndClearActiveLocked();
                                promoteNextQueuedTaskLocked();
                            }
                            persistLocked();
                            snapshotAfterStep = createSnapshotLocked();
                            break;
                        }
                        case FATAL_ERROR: {
                            if (liveStep != null) {
                                liveStep.status = StepStatus.FAILED;
                                liveStep.detail = outcome.detail;
                                liveStep.finishedAtMs = now;
                            }
                            activeTask.lastError = outcome.detail;
                            activeTask.state = TaskState.FAILED;
                            activeTask.statusMessage = "Failed: " + outcome.detail;
                            activeTask.addHistory(formatTimestamp(now) + " Task failed: "
                                + outcome.detail);
                            archiveAndClearActiveLocked();
                            promoteNextQueuedTaskLocked();
                            persistLocked();
                            snapshotAfterStep = createSnapshotLocked();
                            break;
                        }
                    }
                }
            }

            stepExecutor.cancelCurrentStep();

            if (snapshotAfterStep != null) {
                emitSnapshot(snapshotAfterStep);
            }

            if (shouldWaitRetry && retryDelayMs > 0L) {
                synchronized (stateLock) {
                    if (!shutdownRequested && activeTask != null
                        && activeTask.state == TaskState.RUNNING) {
                        try {
                            stateLock.wait(retryDelayMs);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            synchronized (stateLock) {
                                workerLoopScheduled = false;
                            }
                            return;
                        }
                    }
                }
            }
        }
    }

    private void emitSnapshotAsyncLocked() {
        final TaskSnapshot snap = createSnapshotLocked();
        emitSnapshot(snap);
    }

    private void emitSnapshot(TaskSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        for (TaskListener listener : listeners) {
            try {
                listener.onTaskStateChanged(snapshot);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void promoteNextQueuedTaskLocked() {
        if (queuePaused || activeTask != null || fifoQueue.isEmpty()) {
            return;
        }
        TaskRecord next = fifoQueue.removeFirst();
        long now = System.currentTimeMillis();
        next.state = TaskState.RUNNING;
        next.updatedAtMs = now;
        next.statusMessage = "Starting queued task (" + next.steps.size() + " steps)...";
        next.addHistory(formatTimestamp(now) + " Dequeued from FIFO and started.");
        activeTask = next;
    }

    private void cancelTaskRecordLocked(TaskRecord task, String reason) {
        long now = System.currentTimeMillis();
        task.state = TaskState.CANCELLED;
        task.waitingReason = "";
        task.waitingActionHint = "";
        task.statusMessage = reason;
        task.updatedAtMs = now;
        for (TaskStepRecord step : task.steps) {
            if (step.status == StepStatus.PENDING
                || step.status == StepStatus.RUNNING
                || step.status == StepStatus.WAITING_USER) {
                step.status = StepStatus.CANCELLED;
                step.finishedAtMs = now;
            }
        }
        task.addHistory(formatTimestamp(now) + " " + reason);
    }

    private void archiveAndClearActiveLocked() {
        if (activeTask != null) {
            addToHistoryLocked(activeTask);
            activeTask = null;
        }
    }

    private void addToHistoryLocked(TaskRecord task) {
        recentHistory.add(copyTask(task));
        while (recentHistory.size() > MAX_RECENT_HISTORY) {
            recentHistory.remove(0);
        }
    }

    private int computeProgressPercentLocked(TaskRecord task) {
        if (task == null || task.steps.isEmpty()) {
            return 0;
        }
        int completed = 0;
        for (TaskStepRecord step : task.steps) {
            if (step.status == StepStatus.COMPLETED) {
                completed++;
            }
        }
        return (completed * 100) / task.steps.size();
    }

    private void persistLocked() {
        stateStore.save(
            activeTask,
            new ArrayList<>(fifoQueue),
            recentHistory
        );
    }

    private TaskSnapshot createSnapshotLocked() {
        TaskRecord activeCopy = activeTask != null ? copyTask(activeTask) : null;
        List<TaskRecord> qCopy = new ArrayList<>(fifoQueue.size());
        for (TaskRecord q : fifoQueue) {
            qCopy.add(copyTask(q));
        }
        List<TaskRecord> hCopy = new ArrayList<>(recentHistory.size());
        for (TaskRecord h : recentHistory) {
            hCopy.add(copyTask(h));
        }
        return new TaskSnapshot(activeCopy, qCopy, hCopy);
    }

    private static TaskRecord copyTask(TaskRecord source) {
        if (source == null) {
            return null;
        }
        List<TaskStepRecord> stepCopies = new ArrayList<>(source.steps.size());
        for (TaskStepRecord s : source.steps) {
            stepCopies.add(new TaskStepRecord(
                s.index,
                s.stepKey,
                s.label,
                s.requiresUserConfirmation,
                s.targetApp,
                s.status,
                s.detail,
                s.attempts,
                s.maxRetries,
                s.startedAtMs,
                s.finishedAtMs
            ));
        }
        return new TaskRecord(
            source.taskId,
            source.taskName,
            source.taskType,
            source.projectId,
            source.state,
            source.currentStepIndex,
            source.progressPercent,
            source.statusMessage,
            source.lastError,
            source.retryCount,
            source.waitingReason,
            source.waitingActionHint,
            stepCopies,
            source.history,
            source.createdAtMs,
            source.updatedAtMs,
            source.liveDiagnostics,
            source.stepDiagnosticsHistory
        );
    }

    private static void archiveAndResetStepDiagnosticsLocked(
        TaskRecord task,
        TaskStepRecord completedStep,
        TaskStepRecord nextStep,
        long now
    ) {
        if (task == null) {
            return;
        }
        if (completedStep != null && completedStep.stepKey != null && !completedStep.stepKey.isEmpty()
            && task.liveDiagnostics != null) {
            task.stepDiagnosticsHistory.put(completedStep.stepKey, task.liveDiagnostics.copy());
        }
        TaskModels.LiveDiagnostics fresh = new TaskModels.LiveDiagnostics();
        if (nextStep != null) {
            fresh.expectedTargetApp = nextStep.targetApp != null ? nextStep.targetApp : "";
            fresh.currentAction = "STARTING_" + nextStep.stepKey;
            fresh.nextAction = nextStep.label != null ? nextStep.label : "";
        }
        fresh.updatedAtMs = now;
        task.liveDiagnostics = fresh;
    }

    private static String formatTimestamp(long millis) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.US);
        return "[" + sdf.format(new Date(millis)) + "]";
    }
}

