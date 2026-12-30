package com.jarvis.ai;

import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TaskEngineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void youtubeWorkflowPlannerDefinesAllNineOrderedStepsAndSegmentsScriptSafely() {
        List<TaskStepRecord> steps = YouTubeWorkflowPlanner.createYouTubeProductionSteps();
        assertEquals(9, steps.size());
        assertEquals(ProductionStepType.ORIGINAL_SCRIPT_LOAD.name(), steps.get(0).stepKey);
        assertEquals(ProductionStepType.VOICE_OVER_VERIFY.name(), steps.get(1).stepKey);
        assertEquals(ProductionStepType.SCRIPT_SCENE_SEGMENTATION.name(), steps.get(2).stepKey);
        assertEquals(ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.name(), steps.get(3).stepKey);
        assertEquals(ProductionStepType.CHATGPT_ANIMATION_PROMPT_GENERATION.name(), steps.get(4).stepKey);
        assertEquals(ProductionStepType.META_AI_IMAGE_GENERATION.name(), steps.get(5).stepKey);
        assertEquals(ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name(), steps.get(6).stepKey);
        assertEquals(ProductionStepType.VN_EDITOR_HANDOFF.name(), steps.get(7).stepKey);
        assertEquals(ProductionStepType.FINAL_OUTPUT_VERIFICATION.name(), steps.get(8).stepKey);

        String original = "सीन एक का विवरण।\n\nसीन दो का विवरण।";
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(original);
        assertEquals(2, scenes.size());
        assertEquals("सीन एक का विवरण।", scenes.get(0));
        assertEquals("सीन दो का विवरण।", scenes.get(1));
    }

    @Test
    public void fifoQueueExecutesTasksStrictlyInOrderOneAtATime() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_fifo");
        TaskStateStore store = new TaskStateStore(stateDir);

        List<String> executionOrder = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch allDone = new CountDownLatch(3);

        StepExecutor executor = (task, step) -> {
            executionOrder.add(task.taskName + ":" + step.stepKey);
            if ("step_1".equals(step.stepKey)) {
                return StepOutcome.completed("done");
            }
            return StepOutcome.completed("done");
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        engine.addListener(snapshot -> {
            if (snapshot.currentTask == null && snapshot.queuedTasks.isEmpty()
                && snapshot.recentHistory.size() >= 3) {
                while (allDone.getCount() > (3 - snapshot.recentHistory.size())) {
                    allDone.countDown();
                }
            }
        });

        engine.enqueueCustomTask("Task-1", "TEST", "p1", simpleSteps("step_1"));
        engine.enqueueCustomTask("Task-2", "TEST", "p1", simpleSteps("step_1"));
        engine.enqueueCustomTask("Task-3", "TEST", "p1", simpleSteps("step_1"));

        assertTrue("Expected all 3 queued FIFO tasks to finish", allDone.await(3, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("Task-1:step_1", "Task-2:step_1", "Task-3:step_1"), executionOrder);
        engine.shutdown();
    }

    @Test
    public void waitingUserStepNeverMarksCompletedUntilExplicitUserConfirmation() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_waiting");
        TaskStateStore store = new TaskStateStore(stateDir);

        CountDownLatch waitingReached = new CountDownLatch(1);
        CountDownLatch completedReached = new CountDownLatch(1);

        StepExecutor executor = (task, step) -> {
            if ("step_auto".equals(step.stepKey)) {
                return StepOutcome.completed("Auto verified");
            }
            return StepOutcome.waitingUser(
                "Accessibility unavailable or confirmation required",
                "ACCESSIBILITY_UNAVAILABLE",
                "Confirm after manual check"
            );
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        engine.addListener(snapshot -> {
            if (snapshot.currentTask != null && snapshot.currentTask.state == TaskState.WAITING_USER) {
                waitingReached.countDown();
            }
            if (snapshot.currentTask == null && snapshot.recentHistory.size() == 1
                && snapshot.recentHistory.get(0).state == TaskState.COMPLETED) {
                completedReached.countDown();
            }
        });

        engine.enqueueCustomTask("Workflow", "YT", "p1", simpleSteps("step_auto", "step_gate"));

        assertTrue(waitingReached.await(3, TimeUnit.SECONDS));
        TaskSnapshot mid = engine.getSnapshot();
        assertNotNull(mid.currentTask);
        assertEquals(TaskState.WAITING_USER, mid.currentTask.state);
        assertEquals("ACCESSIBILITY_UNAVAILABLE", mid.currentTask.waitingReason);
        assertEquals(50, mid.currentTask.progressPercent);
        assertFalse("Must NOT mark COMPLETED while WAITING_USER", completedReached.getCount() == 0);

        assertTrue(engine.confirmWaitingStep("User verified manually"));
        assertTrue(completedReached.await(3, TimeUnit.SECONDS));
        TaskSnapshot end = engine.getSnapshot();
        assertEquals(TaskState.COMPLETED, end.recentHistory.get(0).state);
        assertEquals(100, end.recentHistory.get(0).progressPercent);
        engine.shutdown();
    }

    @Test
    public void resumeRechecksWaitingUserStepWithoutSkippingIt() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_resume_waiting");
        TaskStateStore store = new TaskStateStore(stateDir);
        AtomicInteger attempts = new AtomicInteger(0);
        CountDownLatch waitingReached = new CountDownLatch(1);
        CountDownLatch completedReached = new CountDownLatch(1);

        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            if (attempts.incrementAndGet() == 1) {
                return StepOutcome.waitingUser(
                    "Waiting for verified output",
                    "OUTPUT_NOT_READY",
                    "Complete the current step, then tap Resume to verify again."
                );
            }
            return StepOutcome.completed("Output verified on re-check.");
        }, 10L);

        engine.addListener(snapshot -> {
            if (snapshot.currentTask != null
                && snapshot.currentTask.state == TaskState.WAITING_USER) {
                waitingReached.countDown();
            }
            if (snapshot.currentTask == null && !snapshot.recentHistory.isEmpty()
                && snapshot.recentHistory.get(0).state == TaskState.COMPLETED) {
                completedReached.countDown();
            }
        });

        engine.enqueueCustomTask("Resume Waiting Workflow", "TEST", "p1", simpleSteps("verify_output"));
        assertTrue("Task should reach WAITING_USER", waitingReached.await(3, TimeUnit.SECONDS));
        assertEquals(TaskState.WAITING_USER, engine.getSnapshot().currentTask.state);

        assertTrue("Resume should re-run the current gated step", engine.resume());
        assertTrue("Re-checked step should complete", completedReached.await(3, TimeUnit.SECONDS));
        assertEquals(2, attempts.get());
        assertEquals(TaskState.COMPLETED, engine.getSnapshot().recentHistory.get(0).state);
        engine.shutdown();
    }

    @Test
    public void resumePublishesTaskLogSnapshotBeforeRecheckingExternalStep() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_resume_snapshot_order");
        TaskStateStore store = new TaskStateStore(stateDir);
        AtomicInteger attempts = new AtomicInteger(0);
        java.util.concurrent.atomic.AtomicBoolean resumeSnapshotDelivered =
            new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean executorSawResumeSnapshot =
            new java.util.concurrent.atomic.AtomicBoolean(false);
        CountDownLatch waitingReached = new CountDownLatch(1);
        CountDownLatch resumedExecutionReached = new CountDownLatch(1);

        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            if (attempts.incrementAndGet() == 1) {
                return StepOutcome.waitingUser("Waiting for user", "NEXT_SCENE_READY", "Scene 1 saved; next is Scene 2.");
            }
            executorSawResumeSnapshot.set(resumeSnapshotDelivered.get());
            resumedExecutionReached.countDown();
            return StepOutcome.waitingUser("Waiting after recheck", "NEXT_SCENE_READY", "Continue.");
        }, 10L);

        engine.addListener(snapshot -> {
            if (snapshot.currentTask != null
                && snapshot.currentTask.state == TaskState.WAITING_USER) {
                waitingReached.countDown();
            }
            if (snapshot.currentTask != null
                && snapshot.currentTask.state == TaskState.RUNNING
                && snapshot.currentTask.statusMessage.startsWith("Resume:")) {
                resumeSnapshotDelivered.set(true);
            }
        });

        engine.enqueueCustomTask("Resume Snapshot Order", "TEST", "p1", simpleSteps("chatgpt_prompt_step"));
        assertTrue("Task should reach NEXT_SCENE_READY", waitingReached.await(3, TimeUnit.SECONDS));
        assertTrue("Resume should be accepted", engine.resume());
        assertTrue("Resumed executor should run", resumedExecutionReached.await(3, TimeUnit.SECONDS));
        assertTrue("Task snapshot must be delivered before the external step executor runs",
            executorSawResumeSnapshot.get());
        engine.shutdown();
    }

    @Test
    public void pauseResumeStopAndCancelWorkPredictably() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_controls");
        TaskStateStore store = new TaskStateStore(stateDir);

        CountDownLatch firstStepStarted = new CountDownLatch(1);
        CountDownLatch allowFirstStepFinish = new CountDownLatch(1);
        CountDownLatch stepTwoRan = new CountDownLatch(1);

        StepExecutor executor = (task, step) -> {
            if ("s1".equals(step.stepKey)) {
                firstStepStarted.countDown();
                try {
                    allowFirstStepFinish.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                return StepOutcome.completed("s1 done");
            }
            stepTwoRan.countDown();
            return StepOutcome.waitingUser("Wait user", "USER_CONFIRM", "Confirm");
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        TaskRecord t1 = engine.enqueueCustomTask("Active", "TEST", "p1", simpleSteps("s1", "s2"));
        TaskRecord t2 = engine.enqueueCustomTask("Queued-2", "TEST", "p1", simpleSteps("s1"));

        assertTrue(firstStepStarted.await(3, TimeUnit.SECONDS));
        assertTrue(engine.pause());
        assertEquals(TaskState.PAUSED, engine.getSnapshot().currentTask.state);

        allowFirstStepFinish.countDown();
        Thread.sleep(100);
        // Step 2 must not execute while paused
        assertEquals(1, stepTwoRan.getCount());

        // Cancel queued task t2 cleanly
        assertTrue(engine.cancelTask(t2.taskId));
        assertEquals(0, engine.getSnapshot().queuedTasks.size());

        // Resume active task -> s2 runs and hits WAITING_USER
        assertTrue(engine.resume());
        assertTrue(stepTwoRan.await(3, TimeUnit.SECONDS));

        // Stop active task -> state becomes CANCELLED in history
        assertTrue(engine.stop());
        TaskSnapshot stoppedSnap = engine.getSnapshot();
        assertEquals(null, stoppedSnap.currentTask);
        boolean sawT1Cancelled = false;
        for (TaskRecord hist : stoppedSnap.recentHistory) {
            if (t1.taskId.equals(hist.taskId) && hist.state == TaskState.CANCELLED) {
                sawT1Cancelled = true;
            }
        }
        assertTrue(sawT1Cancelled);
        engine.shutdown();
    }

    @Test
    public void boundedRetriesAndAppRestartRecoveryPersistCleanly() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_retry_recover");
        TaskStateStore store = new TaskStateStore(stateDir);

        AtomicInteger attempts = new AtomicInteger(0);
        CountDownLatch failedDone = new CountDownLatch(1);

        StepExecutor failingExecutor = (task, step) -> {
            attempts.incrementAndGet();
            return StepOutcome.retryableError("Transient UI timeout");
        };

        TaskEngine engine1 = new TaskEngine(store, failingExecutor, 10L);
        engine1.addListener(snap -> {
            if (snap.currentTask == null && !snap.recentHistory.isEmpty()
                && snap.recentHistory.get(0).state == TaskState.FAILED) {
                failedDone.countDown();
            }
        });

        List<TaskStepRecord> oneRetryStep = Collections.singletonList(new TaskStepRecord(
            0, "retry_step", "Retry Step", false, "", StepStatus.PENDING, "", 0, 1, 0L, 0L
        ));
        engine1.enqueueCustomTask("Retry Task", "TEST", "p1", oneRetryStep);

        assertTrue(failedDone.await(3, TimeUnit.SECONDS));
        // 1 initial attempt + 1 retry = 2 total attempts before FAILED
        assertEquals(2, attempts.get());
        assertEquals(TaskState.FAILED, engine1.getSnapshot().recentHistory.get(0).state);
        engine1.shutdown();

        // Simulate process/app crash while another task was RUNNING + one task QUEUED
        List<TaskStepRecord> twoSteps = simpleSteps("s1", "s2");
        twoSteps.get(0).status = StepStatus.RUNNING;
        TaskRecord crashedRunning = new TaskRecord(
            "task_crashed", "Recoverable Workflow", "YOUTUBE_PRODUCTION", "p1",
            TaskState.RUNNING, 0, 0, "Running", "", 0, "", "",
            twoSteps, new ArrayList<>(), 100L, 100L
        );
        TaskRecord queuedAfter = new TaskRecord(
            "task_next", "Queued Next", "YOUTUBE_PRODUCTION", "p1",
            TaskState.QUEUED, 0, 0, "Queued", "", 0, "", "",
            simpleSteps("s1"), new ArrayList<>(), 101L, 101L
        );
        store.save(crashedRunning, Collections.singletonList(queuedAfter), new ArrayList<>());

        CountDownLatch recoveredAllDone = new CountDownLatch(1);
        TaskEngine recoveredEngine = new TaskEngine(store, (task, step) -> StepOutcome.completed("ok"), 10L);
        recoveredEngine.addListener(snap -> {
            if (snap.currentTask == null && snap.queuedTasks.isEmpty()
                && snap.recentHistory.size() >= 2) {
                recoveredAllDone.countDown();
            }
        });

        // Running task must safely recover as PAUSED with step reset to PENDING
        TaskSnapshot restoredSnap = recoveredEngine.getSnapshot();
        assertNotNull(restoredSnap.currentTask);
        assertEquals(TaskState.PAUSED, restoredSnap.currentTask.state);
        assertEquals(StepStatus.PENDING, restoredSnap.currentTask.steps.get(0).status);
        assertEquals(1, restoredSnap.queuedTasks.size());

        assertTrue(recoveredEngine.resume());
        assertTrue(recoveredAllDone.await(3, TimeUnit.SECONDS));
        assertEquals(TaskState.COMPLETED, recoveredEngine.getSnapshot().recentHistory.get(0).state);
        assertEquals(TaskState.COMPLETED, recoveredEngine.getSnapshot().recentHistory.get(1).state);
        recoveredEngine.shutdown();
    }

    @Test
    public void loginOrCaptchaIndicatorDetectionWorksOnInspectedElements() throws Exception {
        JSONArray normalElements = new JSONArray();
        normalElements.put(new JSONObject().put("text", "Message ChatGPT").put("editable", true));
        assertFalse(AndroidYouTubeStepExecutor.containsLoginOrCaptchaIndicator(normalElements));

        JSONArray captchaElements = new JSONArray();
        captchaElements.put(new JSONObject().put("text", "Verify you are human before continuing"));
        assertTrue(AndroidYouTubeStepExecutor.containsLoginOrCaptchaIndicator(captchaElements));

        JSONArray signInElements = new JSONArray();
        signInElements.put(new JSONObject().put("contentDesc", "Sign in with Google"));
        assertTrue(AndroidYouTubeStepExecutor.containsLoginOrCaptchaIndicator(signInElements));
    }

    @Test
    public void stopInterruptsRunningStepAndLeavesQueuedTasksPausedUntilResume() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_stop_queue_pause");
        TaskStateStore store = new TaskStateStore(stateDir);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch firstInterrupted = new CountDownLatch(1);
        CountDownLatch queuedTaskStarted = new CountDownLatch(1);
        CountDownLatch neverRelease = new CountDownLatch(1);

        StepExecutor executor = (task, step) -> {
            if ("blocking".equals(step.stepKey)) {
                firstStarted.countDown();
                try {
                    neverRelease.await();
                } catch (InterruptedException e) {
                    firstInterrupted.countDown();
                    Thread.currentThread().interrupt();
                    return StepOutcome.retryableError("Interrupted by Stop");
                }
            }
            queuedTaskStarted.countDown();
            return StepOutcome.waitingUser("Queued task reached gate", "TEST_GATE", "Confirm");
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        engine.enqueueCustomTask("Active", "TEST", "p1", simpleSteps("blocking"));
        engine.enqueueCustomTask("Queued", "TEST", "p2", simpleSteps("queued"));

        assertTrue(firstStarted.await(3, TimeUnit.SECONDS));
        assertTrue(engine.stop());
        assertTrue("Stop must interrupt the in-flight step", firstInterrupted.await(3, TimeUnit.SECONDS));
        assertFalse("Queued task must remain paused after Stop",
            queuedTaskStarted.await(200, TimeUnit.MILLISECONDS));

        TaskSnapshot stopped = engine.getSnapshot();
        assertEquals(null, stopped.currentTask);
        assertEquals(1, stopped.queuedTasks.size());
        assertEquals(TaskState.QUEUED, stopped.queuedTasks.get(0).state);

        // A stopped queue must remain paused after process recreation.
        engine.shutdown();
        TaskEngine restarted = new TaskEngine(store, executor, 10L);
        assertEquals(null, restarted.getSnapshot().currentTask);
        assertEquals(1, restarted.getSnapshot().queuedTasks.size());
        assertTrue(restarted.resume());
        assertTrue("Resume should start the queued task after restart",
            queuedTaskStarted.await(3, TimeUnit.SECONDS));
        assertTrue(
            "The restarted FIFO task should reach its WAITING_USER gate",
            awaitCurrentTaskState(restarted, "p2", TaskState.WAITING_USER, 3000L)
        );
        assertEquals(TaskState.WAITING_USER, restarted.getSnapshot().currentTask.state);
        restarted.shutdown();
    }

    @Test
    public void cancellingRunningTaskInterruptsItAndKeepsFifoQueuePaused() throws Exception {
        File stateDir = tempFolder.newFolder("tasks_cancel_interrupt");
        TaskStateStore store = new TaskStateStore(stateDir);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch firstInterrupted = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        CountDownLatch neverRelease = new CountDownLatch(1);

        StepExecutor executor = (task, step) -> {
            if ("blocking".equals(step.stepKey)) {
                firstStarted.countDown();
                try {
                    neverRelease.await();
                } catch (InterruptedException e) {
                    firstInterrupted.countDown();
                    Thread.currentThread().interrupt();
                    return StepOutcome.retryableError("Interrupted by Cancel");
                }
            }
            secondStarted.countDown();
            return StepOutcome.waitingUser("Second task reached gate", "TEST_GATE", "Confirm");
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        TaskRecord first = engine.enqueueCustomTask("First", "TEST", "p1", simpleSteps("blocking"));
        engine.enqueueCustomTask("Second", "TEST", "p2", simpleSteps("second"));

        assertTrue(firstStarted.await(3, TimeUnit.SECONDS));
        assertTrue(engine.cancelTask(first.taskId));
        assertTrue("Cancel must interrupt the active step", firstInterrupted.await(3, TimeUnit.SECONDS));
        assertFalse("Cancel must not auto-start the next FIFO task", secondStarted.await(500, TimeUnit.MILLISECONDS));

        TaskSnapshot snapshot = engine.getSnapshot();
        assertTrue("The cancelled workflow must no longer be active", snapshot.currentTask == null);
        boolean cancelledInHistory = false;
        for (TaskRecord item : snapshot.recentHistory) {
            if (first.taskId.equals(item.taskId) && item.state == TaskState.CANCELLED) {
                cancelledInHistory = true;
            }
        }
        assertTrue(cancelledInHistory);
        engine.shutdown();
    }

    @Test
    public void singleScenePromptBuilderIncludesOnlyRequestedScene() {
        String image = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            "My YouTube Project", 3, "तीसरे दृश्य की मूल हिंदी पंक्ति।"
        );
        assertTrue(image.contains("Scene 3 ONLY"));
        assertTrue(image.contains("\"scene_number\":3"));
        assertTrue(image.contains("तीसरे दृश्य की मूल हिंदी पंक्ति।"));
        assertFalse(image.contains("SCENE 1 —"));
        assertFalse(image.contains("SCENE 2 —"));

        String animation = YouTubeWorkflowPlanner.buildChatGptAnimationPromptForScene(
            "My YouTube Project", 4, "चौथे दृश्य की मूल हिंदी पंक्ति।"
        );
        assertTrue(animation.contains("Scene 4 ONLY"));
        assertFalse(animation.contains("duration_seconds"));
        assertTrue(animation.contains("duration settings must remain untouched"));
        assertTrue(animation.contains("चौथे दृश्य की मूल हिंदी पंक्ति।"));
        assertFalse(animation.contains("SCENE 1 —"));
    }

    @Test public void completedProjectReeditExecutesOnlyStepEightAndNine() throws Exception {
        final List<String> executed=Collections.synchronizedList(new ArrayList<>());
            TaskEngine actual=new TaskEngine(new TaskStateStore(tempFolder.newFolder("reedit_run")),
                (task,step)->{executed.add(step.stepKey);return StepOutcome.completed("Verified");},10L);
            try{
                CountDownLatch first=new CountDownLatch(1),second=new CountDownLatch(1);
                actual.addListener(snapshot->{
                    if(snapshot.currentTask==null&&!snapshot.recentHistory.isEmpty()){
                        if(executed.size()==9)first.countDown();
                        if(executed.size()==11)second.countDown();
                    }
                });
                actual.enqueueYouTubeProductionTask("p_reedit");
                assertTrue(first.await(3,TimeUnit.SECONDS));
                assertFalse(actual.reeditCompletedVideo("another_project"));
                assertTrue(actual.reeditCompletedVideo("p_reedit"));
                assertTrue(second.await(3,TimeUnit.SECONDS));
                assertEquals(Arrays.asList("VN_EDITOR_HANDOFF","FINAL_OUTPUT_VERIFICATION"),executed.subList(9,11));
                assertEquals(100,actual.getSnapshot().recentHistory.get(0).progressPercent);
            }finally{actual.shutdown();}
    }

    @Test public void whatsappAutoWorkerIsNotCancelledBeforeItsTerminalResult() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean active = new java.util.concurrent.atomic.AtomicBoolean(true);
        AtomicInteger cancels = new AtomicInteger();
        CountDownLatch opening = new CountDownLatch(1), waiting = new CountDownLatch(1);
        TaskEngine engine = new TaskEngine(new TaskStateStore(tempFolder.newFolder("clone_lifetime")),
            new StepExecutor() {
                @Override public StepOutcome execute(TaskRecord task, TaskStepRecord step) {
                    try {
                        AndroidYouTubeStepExecutor.awaitCloneWorker(active::get, opening::countDown);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return StepOutcome.waitingUser("Interrupted", "CANCELLED", "Resume");
                    }
                    return StepOutcome.waitingUser("Actual opening result", "META_CHAT_NOT_VERIFIED", "Check result");
                }
                @Override public void cancelCurrentStep() {
                    cancels.incrementAndGet();
                    active.set(false);
                }
            }, 10L);
        try {
            engine.addListener(snapshot -> {
                if (snapshot.currentTask != null && snapshot.currentTask.state == TaskState.WAITING_USER)
                    waiting.countDown();
            });
            engine.enqueueCustomTask("WhatsApp Auto", "TEST", "p55",
                simpleSteps(ProductionStepType.META_AI_IMAGE_GENERATION.name()));
            assertTrue(opening.await(3, TimeUnit.SECONDS));
            assertEquals(TaskState.RUNNING, engine.getSnapshot().currentTask.state);
            assertEquals("Engine must not cancel the live opener", 0, cancels.get());
            assertFalse("No premature WAITING_USER while opener is live",
                waiting.await(650, TimeUnit.MILLISECONDS));
            active.set(false);
            assertTrue(waiting.await(3, TimeUnit.SECONDS));
            assertEquals("META_CHAT_NOT_VERIFIED", engine.getSnapshot().currentTask.waitingReason);
            assertEquals("Only settled work is cancelled", 1, cancels.get());
        } finally {
            active.set(false);
            engine.shutdown();
        }
    }

    private static boolean awaitCurrentTaskState(
        TaskEngine engine,
        String projectId,
        TaskState expectedState,
        long timeoutMs
    ) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            TaskSnapshot snapshot = engine.getSnapshot();
            if (snapshot.currentTask != null
                && projectId.equals(snapshot.currentTask.projectId)
                && snapshot.currentTask.state == expectedState) {
                return true;
            }
            Thread.sleep(10L);
        }
        return false;
    }

    private static List<TaskStepRecord> simpleSteps(String... keys) {
        List<TaskStepRecord> list = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            list.add(new TaskStepRecord(
                i, keys[i], keys[i], false, "", StepStatus.PENDING, "", 0, 2, 0L, 0L
            ));
        }
        return list;
    }
}

