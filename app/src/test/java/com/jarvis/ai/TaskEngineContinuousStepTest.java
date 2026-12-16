package com.jarvis.ai;

import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.File;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/** Verifies incremental workflow work continues without retries or user confirmation. */
public class TaskEngineContinuousStepTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void continuesSameStepForTenScenesWithoutConfirmationOrRetryBudget() throws Exception {
        File tasksDir = tempFolder.newFolder("continuous_tasks");
        AtomicInteger sceneCount = new AtomicInteger();
        CountDownLatch finished = new CountDownLatch(1);

        TaskEngine engine = new TaskEngine(
            new TaskStateStore(tasksDir),
            (task, step) -> {
                int scene = sceneCount.incrementAndGet();
                if (scene < 10) {
                    return StepOutcome.continueStep("Scene " + scene + "/10 saved.");
                }
                return StepOutcome.completed("All 10 scene prompts saved in order.");
            },
            0L
        );

        engine.addListener(snapshot -> {
            if (snapshot.currentTask == null
                && !snapshot.recentHistory.isEmpty()
                && snapshot.recentHistory.get(0).state == TaskState.COMPLETED) {
                finished.countDown();
            }
        });

        try {
            TaskStepRecord onlyStep = new TaskStepRecord(
                0,
                "CHATGPT_IMAGE_PROMPT_GENERATION",
                "ChatGPT Image Prompt Generation",
                false,
                "chatgpt",
                StepStatus.PENDING,
                "",
                0,
                0,
                0L,
                0L
            );
            engine.enqueueCustomTask(
                "Continuous prompt test",
                TaskEngine.TASK_TYPE_YOUTUBE_PRODUCTION,
                "continuous-prompt-test",
                Collections.singletonList(onlyStep)
            );

            assertTrue("Task did not finish all ten incremental scenes.",
                finished.await(8, TimeUnit.SECONDS));
            assertEquals("Every scene must run exactly once.", 10, sceneCount.get());

            TaskSnapshot snapshot = engine.getSnapshot();
            assertNull("Completed task should no longer be active.", snapshot.currentTask);
            assertFalse("Completed task should be archived.", snapshot.recentHistory.isEmpty());
            TaskRecord completed = snapshot.recentHistory.get(0);
            assertEquals(TaskState.COMPLETED, completed.state);
            assertEquals(100, completed.progressPercent);
            assertEquals(StepStatus.COMPLETED, completed.steps.get(0).status);
        } finally {
            engine.shutdown();
        }
    }
}
