package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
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

/**
 * Dedicated JVM tests for Pause -> Resume and WAITING_USER -> Resume flows,
 * verifying "Response ready" / generic reply rejection, already-ready ChatGPT
 * response capture without re-submitting, and Step 6 Meta AI target verification.
 */
public class ResumeWorkflowTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void pauseThenResumeContinuesAtExactPausedStepSceneAndMetaAiCursor() throws Exception {
        String projectId = "proj_pause_resume";
        ProjectRepository repo = createTwoSceneProject(projectId);
        // Mark Steps 1-3 done and Scene 1 image prompt already saved
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray().put("Clean 16:9 infographic for Scene 1 sunrise."));
            art.put("chatgptImagePromptsRaw", "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Clean 16:9 infographic for Scene 1 sunrise.\"}]}");
            art.put("chatgptImagePromptsRawByScene", new JSONArray().put("{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Clean 16:9 infographic for Scene 1 sunrise.\"}]}"));
            art.put("chatgptImagePromptsVerified", false);
        });

        File stateDir = tempFolder.newFolder("tasks_pause_resume");
        TaskStateStore store = new TaskStateStore(stateDir);

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        driver.verifiedPackages.put("meta_ai", "com.facebook.stella");

        List<UiElementInfo> chatGptReady = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        String scene2Json = "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Detailed 4K mountain diagram for Scene 2.\"}]}";

        List<UiElementInfo> metaAiReady = Arrays.asList(
            new UiElementInfo("meta_input", "EditText", "Ask Meta AI anything", "Ask Meta AI anything", true, true, false, true),
            new UiElementInfo("meta_send", "Button", "Send", "Send", true, false, false, true)
        );
        List<UiElementInfo> metaAiDone = Collections.singletonList(
            new UiElementInfo("meta_dl", "Button", "Download image", "Download", true, false, false, true)
        );

        MediaScanner mediaScanner = new MediaScanner() {
            int calls = 0;

            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(1005000L, Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                calls++;
                final byte[] pngBytes = ("png-scene-" + calls + "-verified").getBytes(StandardCharsets.UTF_8);
                return Collections.singletonList(new DiscoveredImage(
                    10L + calls,
                    null,
                    "meta_scene_" + calls + ".png",
                    "image/png",
                    pngBytes.length,
                    1005L + calls,
                    1005L + calls,
                    (1005L + calls) * 1000L,
                    false,
                    () -> new ByteArrayInputStream(pngBytes)
                ));
            }
        };

        ChatGptStepAutomation chatGpt = new ChatGptStepAutomation(repo, driver, 50L, 400L, 0L);
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(alwaysValidProbe()),
            alwaysGrantedController(),
            mediaScanner,
            new ImageArtifactImporter(null, repo, new ArtifactVerifier(alwaysValidProbe())),
            50L,
            200L,
            50L,
            0L
        );

        CountDownLatch step3PausedBoundary = new CountDownLatch(1);
        CountDownLatch step6WaitingNextPrompt = new CountDownLatch(1);
        AtomicInteger step6Runs = new AtomicInteger(0);

        StepExecutor executor = (task, step) -> {
            ProductionStepType type = ProductionStepType.valueOf(step.stepKey);
            switch (type) {
                case ORIGINAL_SCRIPT_LOAD:
                case VOICE_OVER_VERIFY:
                case SCRIPT_SCENE_SEGMENTATION:
                    if (type == ProductionStepType.SCRIPT_SCENE_SEGMENTATION) {
                        step3PausedBoundary.countDown();
                    }
                    return StepOutcome.completed("Pre-step verified: " + step.stepKey);
                case CHATGPT_IMAGE_PROMPT_GENERATION: {
                    driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", chatGptReady);
                    driver.inspectQueue.clear();
                    driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", chatGptReady));
                    driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", chatGptReady));
                    driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", chatGptReady));
                    driver.captureQueue.clear();
                    driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
                    driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene2Json));
                    driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene2Json));
                    return chatGpt.execute(task.projectId, true);
                }
                case CHATGPT_ANIMATION_PROMPT_GENERATION:
                    return StepOutcome.completed("Animation prompts ready");
                case META_AI_IMAGE_GENERATION: {
                    step6Runs.incrementAndGet();
                    driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", metaAiReady);
                    driver.inspectQueue.clear();
                    driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", metaAiReady));
                    driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", metaAiDone));
                    StepOutcome out = metaAi.execute(task.projectId);
                    if (out.type == StepOutcome.Type.WAITING_USER
                        && "META_AI_NEXT_PROMPT_READY".equals(out.waitingReason)) {
                        step6WaitingNextPrompt.countDown();
                    }
                    return out;
                }
                default:
                    return StepOutcome.completed("Done: " + step.stepKey);
            }
        };

        TaskEngine engine = new TaskEngine(store, executor, 10L);
        List<TaskStepRecord> steps = YouTubeWorkflowPlanner.createYouTubeProductionSteps();
        engine.enqueueCustomTask("Pause Resume YT", "YOUTUBE_PRODUCTION", projectId, steps);

        assertTrue(step3PausedBoundary.await(3, TimeUnit.SECONDS));
        assertTrue(engine.pause());
        TaskSnapshot pausedSnap = awaitState(engine, TaskState.PAUSED, 3000L);
        assertNotNull(pausedSnap);

        // Resume after PAUSED: continue at Scene 2, then Meta AI must auto-advance to Scene 2 image.
        assertTrue(engine.resume());
        TaskSnapshot finalSnap = awaitCompletedInHistory(engine, 6000L);
        assertNotNull("Task should complete after both Meta AI images are verified", finalSnap);

        JSONObject finalArtifacts = repo.loadWorkflowArtifacts(projectId);
        assertEquals(2, finalArtifacts.optInt("metaAiNextPromptIndex", 0));
        assertEquals(2, finalArtifacts.optJSONArray("chatgptImagePrompts").length());
        assertEquals(2, step6Runs.get());
        assertEquals(3, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(0).contains("Scene 2 ONLY"));
        assertFalse(driver.setTextValues.get(0).contains("SCENE 1 —"));
        assertEquals("Clean 16:9 infographic for Scene 1 sunrise.", driver.setTextValues.get(1));
        assertEquals("Detailed 4K mountain diagram for Scene 2.", driver.setTextValues.get(2));
        for (String typed : driver.setTextValues) {
            assertFalse("Response ready must never be typed", typed.toLowerCase().contains("response ready"));
        }
        assertEquals("com.facebook.stella", driver.lastSetTextTargetAlias.equals("meta_ai")
            ? "com.facebook.stella" : "");
        engine.shutdown();
    }

    @Test
    public void waitingUserResumeReadsAlreadyReadyChatGptResponseWithoutTypingOrClickingSend() throws Exception {
        String projectId = "proj_waiting_already_ready";
        ProjectRepository repo = createTwoSceneProject(projectId);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray().put("Clean 16:9 infographic for Scene 1 sunrise."));
            art.put("chatgptImagePromptsRaw", "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Clean 16:9 infographic for Scene 1 sunrise.\"}]}");
            art.put("chatgptImagePromptsRawByScene", new JSONArray().put("{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Clean 16:9 infographic for Scene 1 sunrise.\"}]}"));
            art.put("chatgptImagePromptsVerified", false);
        });

        File stateDir = tempFolder.newFolder("tasks_waiting_ready_response");
        TaskStateStore store = new TaskStateStore(stateDir);
        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> chatGptScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true),
            new UiElementInfo("copy_btn", "Button", "Copy", "Copy", true, false, false, true)
        );
        String alreadyCompletedScene2 =
            "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Ultra-clean 4K cross-section of Earth core for Scene 2.\"}]}";

        ChatGptStepAutomation chatGpt = new ChatGptStepAutomation(repo, driver, 50L, 200L, 0L);
        AtomicInteger attempts = new AtomicInteger(0);

        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            int run = attempts.incrementAndGet();
            if (run == 1) {
                // First attempt hit timeout / WAITING_USER while ChatGPT was still generating
                return StepOutcome.waitingUser(
                    "Waiting for Scene 2 response",
                    "CHATGPT_RESPONSE_TIMEOUT",
                    "Tap Resume once ChatGPT finishes"
                );
            }
            // On Resume, ChatGPT ALREADY displays completed Scene 2 response + "Response ready" accessibility badge
            driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", chatGptScreen);
            driver.captureQueue.clear();
            driver.captureQueue.add(ActionOutcome.capture(
                "ok",
                "com.openai.chatgpt",
                "",
                Arrays.asList(
                    new ChatGptResponseExtractor.ResponseSegment("Response ready", "", "TextView", 40, 220, 420, 260, false, true, 0, 0, 200, 1080, 1400, false),
                    new ChatGptResponseExtractor.ResponseSegment(alreadyCompletedScene2, "", "TextView", 40, 280, 1020, 620, false, true, 0, 0, 200, 1080, 1400, false),
                    new ChatGptResponseExtractor.ResponseSegment("Copy", "", "Button", 40, 640, 140, 700, true, true, 0, 0, 200, 1080, 1400, true)
                ),
                1080,
                2100,
                1880
            ));
            return chatGpt.execute(task.projectId, true);
        }, 10L);

        List<TaskStepRecord> step4Only = Collections.singletonList(new TaskStepRecord(
            0,
            ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.name(),
            "ChatGPT Image Prompt Generation",
            true,
            "Verify Scene 2",
            StepStatus.PENDING,
            "",
            0,
            2,
            0L,
            0L
        ));
        engine.enqueueCustomTask("Waiting Ready Resume", "YOUTUBE_PRODUCTION", projectId, step4Only);

        TaskSnapshot waiting = awaitState(engine, TaskState.WAITING_USER, 3000L);
        assertNotNull(waiting);
        assertEquals("CHATGPT_RESPONSE_TIMEOUT", waiting.currentTask.waitingReason);

        assertTrue(engine.resume());
        TaskSnapshot done = awaitCompletedInHistory(engine, 3000L);
        assertNotNull("Resuming with already-ready ChatGPT response must complete Step 4", done);

        // CRITICAL: Must NOT call setText or click Send when response is already visible!
        assertEquals(0, driver.setTextCalls);
        assertEquals(0, driver.clickCalls);

        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertTrue(saved.optBoolean("chatgptImagePromptsVerified", false));
        JSONArray prompts = saved.optJSONArray("chatgptImagePrompts");
        assertEquals(2, prompts.length());
        assertEquals("Ultra-clean 4K cross-section of Earth core for Scene 2.", prompts.getString(1));
        engine.shutdown();
    }

    @Test
    public void responseReadyAndGenericChatGptRepliesAreNeverAcceptedOrSentToMetaAiAndRewindSafelyOnResume() throws Exception {
        // 1. Direct extractor + parser rejection checks
        assertTrue(ChatGptResponseExtractor.isOnlyUiChrome("Response ready\nCopy\nMore actions"));
        assertTrue(ChatGptStepAutomation.isStatusPlaceholder("Response ready"));
        assertTrue(ChatGptStepAutomation.isGenericConversationalReply("How can I help you today?"));
        assertTrue(ChatGptStepAutomation.isGenericConversationalReply("Sure! Please share your scene script."));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt("Response ready", 1, false));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt("How can I help you today?", 1, false));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Response ready\"}]}", 1, false
        ));

        // 2. Corrupted "Response ready" or generic greeting in artifacts must NEVER enter Meta AI;
        //    instead MetaAiStepAutomation returns META_AI_IMAGE_PROMPT_INVALID and TaskEngine.resume()
        //    rewinds to Step 4 (CHATGPT_IMAGE_PROMPT_GENERATION).
        String projectId = "proj_reject_response_ready";
        ProjectRepository repo = createTwoSceneProject(projectId);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray()
                .put("Clean 16:9 sunrise infographic for Scene 1.")
                .put("Response ready"));
            art.put("chatgptImagePromptsVerified", true);
        });

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(alwaysValidProbe()),
            50L,
            50L,
            0L
        );

        StepOutcome metaInvalid = metaAi.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, metaInvalid.type);
        assertEquals("META_AI_IMAGE_PROMPT_INVALID", metaInvalid.waitingReason);
        assertEquals(0, driver.setTextCalls);
        assertEquals(0, driver.launchedApps.size());

        // TaskEngine.resume() from META_AI_IMAGE_PROMPT_INVALID must rewind to Step 4
        File stateDir = tempFolder.newFolder("tasks_rewind_invalid_prompt");
        TaskStateStore store = new TaskStateStore(stateDir);
        AtomicInteger step4Invocations = new AtomicInteger(0);
        CountDownLatch rewoundToStep4 = new CountDownLatch(1);

        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            if (ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.name().equals(step.stepKey)) {
                step4Invocations.incrementAndGet();
                rewoundToStep4.countDown();
                return StepOutcome.waitingUser("Regenerating invalid Scene 2", "NEXT_SCENE_READY", "Confirm");
            }
            if (ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey)) {
                return metaAi.execute(task.projectId);
            }
            return StepOutcome.completed("ok");
        }, 10L);

        List<TaskStepRecord> steps = YouTubeWorkflowPlanner.createYouTubeProductionSteps();
        for (int i = 0; i < 5; i++) {
            steps.get(i).status = StepStatus.COMPLETED;
        }
        engine.enqueueCustomTask("Rewind Invalid Prompt", "YOUTUBE_PRODUCTION", projectId, steps);
        // Let StepExecutor run starting from step 0 or jump straight by pre-seeding persisted state cleanly
        engine.shutdown();

        // Seed TaskRecord paused in WAITING_USER directly at Step 6 with META_AI_IMAGE_PROMPT_INVALID
        TaskStateStore seededStore = new TaskStateStore(tempFolder.newFolder("tasks_seeded_rewind"));
        List<TaskStepRecord> pausedAtStep6 = YouTubeWorkflowPlanner.createYouTubeProductionSteps();
        for (int i = 0; i < 5; i++) {
            pausedAtStep6.get(i).status = StepStatus.COMPLETED;
        }
        pausedAtStep6.get(5).status = StepStatus.WAITING_USER;
        TaskModels.TaskRecord waitingAtMetaAi = new TaskModels.TaskRecord(
            "task_rewind", "Rewind Invalid", "YOUTUBE_PRODUCTION", projectId,
            TaskState.WAITING_USER, 5, 55, "Waiting invalid prompt", "",
            1, "META_AI_IMAGE_PROMPT_INVALID", "Regenerate Scene 2", pausedAtStep6, new ArrayList<>(), 100L, 100L
        );
        seededStore.save(waitingAtMetaAi, new ArrayList<>(), new ArrayList<>());

        CountDownLatch rewoundDone = new CountDownLatch(1);
        TaskEngine resumeEngine = new TaskEngine(seededStore, (task, step) -> {
            if (ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.name().equals(step.stepKey)) {
                rewoundDone.countDown();
                return StepOutcome.waitingUser("Regenerating Scene 2 in ChatGPT", "TEST_REWIND_OK", "Ok");
            }
            return StepOutcome.completed("ok");
        }, 10L);

        assertTrue(resumeEngine.resume());
        assertTrue("Resuming META_AI_IMAGE_PROMPT_INVALID must rewind to Step 4 ChatGPT Image Prompts",
            rewoundDone.await(3, TimeUnit.SECONDS));
        TaskSnapshot snap = awaitState(resumeEngine, TaskState.WAITING_USER, 3000L);
        assertEquals(3, snap.currentTask.currentStepIndex);
        assertEquals("TEST_REWIND_OK", snap.currentTask.waitingReason);
        resumeEngine.shutdown();
    }

    @Test
    public void step6RefusesChatGptOrWrongChromePageAndAcceptsVerifiedMetaAiOnResume() throws Exception {
        String projectId = "proj_step6_wrong_target";
        ProjectRepository repo = createTwoSceneProject(projectId);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray()
                .put("Clean 16:9 infographic for Scene 1 sunrise.")
                .put("Detailed 4K mountain diagram for Scene 2."));
            art.put("chatgptImagePromptsVerified", true);
        });

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(alwaysValidProbe()),
            alwaysGrantedController(),
            emptyMediaScanner(),
            new ImageArtifactImporter(null, repo, new ArtifactVerifier(alwaysValidProbe())),
            50L,
            60L,
            30L,
            0L
        );

        // Case A: com.openai.chatgpt stays in foreground -> must return WRONG_FOREGROUND_APP_ACTIVE, never type!
        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.openai.chatgpt",
            Arrays.asList(
                new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
                new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
            )
        );
        StepOutcome wrongApp = metaAi.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, wrongApp.type);
        assertEquals("WRONG_FOREGROUND_APP_ACTIVE", wrongApp.waitingReason);
        // First run does not have a previously verified Meta AI package.
        // Production launchUrl deliberately rejects Meta AI, so the workflow must use native discovery.
        assertTrue(driver.verifiedPackages.isEmpty());
        assertEquals(Collections.singletonList("meta_ai"), driver.launchedApps);
        assertTrue(driver.launchedUrls.isEmpty());
        assertEquals(0, driver.setTextCalls);
        assertEquals(0, driver.clickCalls);

        // Case B: Chrome is foreground but showing chatgpt.com instead of meta.ai -> META_AI_PAGE_NOT_VERIFIED!
        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.android.chrome",
            Arrays.asList(
                new UiElementInfo("com.android.chrome:id/url_bar", "EditText", "", "https://chatgpt.com/c/123", true, true, false, true),
                new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
            )
        );
        StepOutcome wrongChromePage = metaAi.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, wrongChromePage.type);
        assertEquals("META_AI_PAGE_NOT_VERIFIED", wrongChromePage.waitingReason);
        assertEquals(0, driver.setTextCalls);
        assertEquals(0, driver.clickCalls);

        // Case C: Real Meta AI page verified in Chrome -> submits exact Scene 1 Image Prompt!
        List<UiElementInfo> chromeMetaAi = Arrays.asList(
            new UiElementInfo("com.android.chrome:id/url_bar", "EditText", "", "https://www.meta.ai", false, false, false, true),
            new UiElementInfo("input", "EditText", "Ask Meta AI anything", "", true, true, false, true),
            new UiElementInfo("send", "Button", "Generate", "Send", true, false, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.android.chrome", chromeMetaAi);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.android.chrome", chromeMetaAi));
        driver.inspectQueue.add(ActionOutcome.inspection(
            "ok",
            "com.android.chrome",
            Collections.singletonList(
                new UiElementInfo("dl", "Button", "Download image", "Download", true, false, false, true)
            )
        ));
        StepOutcome validMetaPage = metaAi.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, validMetaPage.type);
        assertEquals("MEDIASTORE_NEW_IMAGE_NOT_FOUND", validMetaPage.waitingReason);
        assertEquals(1, driver.setTextCalls);
        assertEquals("Clean 16:9 infographic for Scene 1 sunrise.", driver.setTextValues.get(0));

        // A failed post-Send download must resume generation/discovery, not retype Scene 1.
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.android.chrome",
            Collections.singletonList(new UiElementInfo("dl", "Button", "Download image",
                "Download", true, false, false, true))));
        StepOutcome resumedDownload = metaAi.execute(projectId);
        assertEquals("MEDIASTORE_NEW_IMAGE_NOT_FOUND", resumedDownload.waitingReason);
        assertEquals(1, driver.setTextCalls);
    }

    private ProjectRepository createTwoSceneProject(String projectId) {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] audio = "mp3-voice-bytes".getBytes(StandardCharsets.UTF_8);
        String script = "दृश्य एक: सूर्योदय का सुंदर आकाश।\n\nदृश्य दो: पहाड़ों की वैज्ञानिक संरचना।";
        ProjectResult saved = repo.saveProject(
            projectId,
            "Resume Test Video",
            script,
            "voice.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(saved.ok);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(saved.project.originalScript);
        repo.saveWorkflowArtifacts(
            projectId,
            YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(saved.project, scenes)
        );
        return repo;
    }

    private static TaskSnapshot awaitState(TaskEngine engine, TaskState expected, long timeoutMs)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            TaskSnapshot snap = engine.getSnapshot();
            if (snap.currentTask != null && snap.currentTask.state == expected) {
                return snap;
            }
            Thread.sleep(10L);
        }
        return null;
    }

    private static TaskSnapshot awaitCompletedInHistory(TaskEngine engine, long timeoutMs)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            TaskSnapshot snap = engine.getSnapshot();
            if (snap.currentTask == null && !snap.recentHistory.isEmpty()
                && snap.recentHistory.get(0).state == TaskState.COMPLETED) {
                return snap;
            }
            Thread.sleep(10L);
        }
        return null;
    }

    private static MediaPermissionController alwaysGrantedController() {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return PermissionStatus.FULL_GRANTED;
            }

            @Override
            public boolean requestPermission() {
                return false;
            }
        };
    }

    private static MediaScanner emptyMediaScanner() {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(1000L, Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };
    }

    private static MediaProbe alwaysValidProbe() {
        return new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, true, 4000L, 1920, 1080, "video/mp4", "ok");
            }
        };
    }

    private static final class MockDriver implements AutomationDriver {
        boolean registered = false;
        boolean connected = false;
        final List<String> launchedApps = new ArrayList<>();
        final List<String> launchedUrls = new ArrayList<>();
        final java.util.Map<String, String> verifiedPackages = new java.util.HashMap<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("FOREGROUND_TIMEOUT", "timeout", "");
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> captureQueue = new ArrayDeque<>();
        int setTextCalls = 0;
        int clickCalls = 0;
        String lastSetTextTargetAlias = "";
        final List<String> setTextValues = new ArrayList<>();

        @Override
        public boolean isAccessibilityRegistered() {
            return registered;
        }

        @Override
        public boolean isAccessibilityConnected() {
            return connected;
        }

        @Override
        public boolean launchApp(String targetAlias) {
            launchedApps.add(targetAlias);
            return true;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            launchedUrls.add(url);
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? waitForegroundResult : inspectQueue.poll();
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextCalls++;
            lastSetTextTargetAlias = targetAlias != null ? targetAlias : "";
            setTextValues.add(inputText != null ? inputText : "");
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickCalls++;
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return captureQueue.isEmpty()
                ? ActionOutcome.capture("ok", targetAlias, "")
                : captureQueue.poll();
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            String v = verifiedPackages.get(targetAlias);
            return v != null ? v : "";
        }
    }
}
