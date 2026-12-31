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
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.ByteArrayInputStream;
import java.io.File;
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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for JARVIS Meta AI Automation bug fixes:
 * - Resume from 1/4 verified without repeating Scene 1 or overwriting prior artifacts
 * - Session/epoch isolation between ChatGPT and Meta AI + foreground target guards
 * - Scene 2..4 composer recovery ("New chat" / goBack) & post-submit resume
 * - Delayed "Generating..." / preview tap / overflow menu / viewer Share-neighbor download discovery
 * - Persisted pending download baseline recovery on restart without regenerating
 * - Live telemetry updates in TaskEngine snapshot & JSON
 */
public class MetaAiBugFixTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void resumeFromOneOfFourVerifiedContinuesAtScene2Then3And4PreservingAllArtifacts() throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] voiceAudio = "real-voice-over-mp3-bytes".getBytes(StandardCharsets.UTF_8);
        String originalScript = "सीन 1: सूर्योदय।\n\nसीन 2: जंगल की पगडंडी।\n\nसीन 3: झरना।\n\nसीन 4: ध्यान।";
        repo.saveProject("proj_resume_meta", "4-Scene Story", originalScript, "voice.mp3", "audio/mpeg", voiceAudio);

        JSONArray imagePrompts = new JSONArray()
            .put("Golden sunrise over Himalayan temple 16:9 photorealistic")
            .put("Misty emerald forest trail with warm sunlight rays 16:9")
            .put("Crystal clear mountain waterfall with glowing mist 16:9")
            .put("Peaceful yogi meditating beside calm lotus lake at dusk 16:9");
        JSONArray animPrompts = new JSONArray()
            .put("Slow aerial zoom in over misty golden temple")
            .put("Gentle parallax drift forward along forest path")
            .put("Soft water cascade motion with subtle camera tilt up")
            .put("Calm water ripples with slow dolly back");
        repo.updateWorkflowArtifacts("proj_resume_meta", art -> {
            art.put("sceneSegments", new JSONArray()
                .put("सीन 1: सूर्योदय।")
                .put("सीन 2: जंगल की पगडंडी।")
                .put("सीन 3: झरना।")
                .put("सीन 4: ध्यान।"));
            art.put("chatgptImagePrompts", imagePrompts);
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", animPrompts);
            art.put("chatgptAnimationPromptsVerified", true);
        });

        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        // Pre-seed Scene 1 already verified (1/4 Verified, matching 55% progress before Scene 2).
        byte[] scene1Bytes = "verified-scene-1-png".getBytes(StandardCharsets.UTF_8);
        importer.importAndVerifyImages("proj_resume_meta", Collections.singletonList(
            new ImageArtifactImporter.ImageImportCandidate(
                null, "scene_1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 101L, 1_700_000_001L,
                () -> new ByteArrayInputStream(scene1Bytes)
            )
        ));
        repo.updateWorkflowArtifacts("proj_resume_meta", art -> art.put("metaAiNextPromptIndex", 1));

        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        List<UiElementInfo> scene1Viewer = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("new_chat_btn", "Button", "New chat", "New chat", "", true, false, false, true, 40, 100, 280, 180)
        );
        List<UiElementInfo> downloadReady = Arrays.asList(
            new UiElementInfo("gen_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );

        // First attempt at Scene 2 stops on DOWNLOAD_UI_NOT_FOUND so user must tap Resume.
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", scene1Viewer);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // after clicking New chat
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // send button check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", Collections.singletonList(
            new UiElementInfo("gen_only", "ImageView", "Generated image", "", "", false, false, false, true, 0, 0, 0, 0)
        )));

        // After Resume: Scene 2 -> Scene 3 -> Scene 4 succeed in sequence.
        AtomicInteger mediaIdCounter = new AtomicInteger(200);
        AtomicInteger sceneSeqCounter = new AtomicInteger(2);
        MediaScanner multiSceneScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                long sec = 2_000_000_000L + mediaIdCounter.get();
                return new MediaBaseline(sec * 1000L, Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                int id = mediaIdCounter.incrementAndGet();
                int sc = sceneSeqCounter.getAndIncrement();
                byte[] bytes = ("verified-scene-" + sc + "-png").getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(
                    new DiscoveredImage(id, null, "meta_ai_scene_" + sc + ".png", "image/png", bytes.length,
                        sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes))
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), multiSceneScanner, importer, 40L, 40L, 40L, 0L
        );

        File storeDir = tempFolder.newFolder("task_store_resume");
        TaskStateStore store = new TaskStateStore(storeDir);
        CountDownLatch waitingAtScene2 = new CountDownLatch(1);
        CountDownLatch reachedGoogleFlow = new CountDownLatch(1);

        StepExecutor executor = new StepExecutor() {
            @Override
            public StepOutcome execute(TaskRecord task, TaskStepRecord step) {
                ProductionStepType type = ProductionStepType.valueOf(step.stepKey);
                driver.beginSession(type.targetApp);
                switch (type) {
                    case ORIGINAL_SCRIPT_LOAD:
                    case VOICE_OVER_VERIFY:
                    case SCRIPT_SCENE_SEGMENTATION:
                    case CHATGPT_IMAGE_PROMPT_GENERATION:
                    case CHATGPT_ANIMATION_PROMPT_GENERATION:
                        return StepOutcome.completed("Verified");
                    case META_AI_IMAGE_GENERATION:
                        return metaAi.execute(task.projectId, Math.max(task.retryCount, step.attempts),
                            diag -> {});
                    case GOOGLE_FLOW_VIDEO_GENERATION:
                        reachedGoogleFlow.countDown();
                        return StepOutcome.waitingUser("Reached Flow after 4/4 Meta AI", "READY_FOR_FLOW", "Run Flow");
                    default:
                        return StepOutcome.completed("Done");
                }
            }

            @Override
            public void cancelCurrentStep() {
                driver.cancelPendingOperations();
            }
        };

        TaskEngine engine = new TaskEngine(store, executor, 5L);
        engine.addListener(snapshot -> {
            if (snapshot.currentTask == null) {
                return;
            }
            TaskStepRecord step = snapshot.currentTask.getCurrentStep();
            if (step != null && ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey)
                && snapshot.currentTask.state == TaskState.WAITING_USER
                && "DOWNLOAD_UI_NOT_FOUND".equals(snapshot.currentTask.waitingReason)) {
                waitingAtScene2.countDown();
            }
        });

        try {
            engine.enqueueYouTubeProductionTask("proj_resume_meta");
            assertTrue("Expected Scene 2 pause at DOWNLOAD_UI_NOT_FOUND", waitingAtScene2.await(5, TimeUnit.SECONDS));

            // Queue inspections for Scene 2 resume (composer -> send -> download), Scene 3, Scene 4.
            driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", scene1Viewer);
            for (int s = 2; s <= 4; s++) {
                if (s == 2) {
                    // Resumed Scene 2 had prompt submitted earlier, returns directly when download button appears
                    driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady);
                }
                // After Scene 2 completes, prepare queue for Scene 3 and Scene 4
            }
            // Drive deterministic queue cleanly per inspect call:
            driver.inspectQueue.clear();
            driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady);
            // Scene 3: waitForForeground sees viewer -> click New chat -> inspect composer -> send -> downloadReady
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // Scene 3 after New chat
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // Scene 3 send check
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady)); // Scene 3 download
            // Scene 4: waitForForeground checks foreground -> let's override foreground sequence dynamically:
            driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady)); // Scene 2 resume
            driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", scene1Viewer));  // Scene 3 entry
            driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", scene1Viewer));  // Scene 4 entry
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // Scene 4 after New chat
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // Scene 4 send check
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady)); // Scene 4 download

            assertTrue(engine.resume());
            assertTrue("Expected automatic transition to Google Flow after 4/4 verified",
                reachedGoogleFlow.await(6, TimeUnit.SECONDS));

            // Scene 1 prompt must NOT be re-submitted; Scene 2 (before pause), 3, 4 prompts submitted cleanly.
            assertFalse(driver.setTextValues.contains(imagePrompts.getString(0)));
            assertTrue(driver.setTextValues.contains(imagePrompts.getString(1)));
            assertTrue(driver.setTextValues.contains(imagePrompts.getString(2)));
            assertTrue(driver.setTextValues.contains(imagePrompts.getString(3)));

            // Verify zero data loss on original script, voice-over audio, image prompts, animation prompts, and 4/4 images!
            ProjectRepository.ProjectResult loaded = repo.loadProject("proj_resume_meta");
            assertTrue(loaded.ok);
            assertEquals(originalScript, loaded.project.originalScript);
            assertTrue(repo.verifyProjectAudio("proj_resume_meta").verified);

            JSONObject finalArtifacts = repo.loadWorkflowArtifacts("proj_resume_meta");
            assertEquals(4, finalArtifacts.getJSONArray("chatgptImagePrompts").length());
            assertEquals(4, finalArtifacts.getJSONArray("chatgptAnimationPrompts").length());
            assertEquals(4, finalArtifacts.getJSONArray("generatedImages").length());
            assertEquals(4, finalArtifacts.getInt("metaAiNextPromptIndex"));
            assertEquals(ProjectRepository.computeSha256Hex(scene1Bytes),
                finalArtifacts.getJSONArray("generatedImages").getJSONObject(0).getString("sha256"));
        } finally {
            engine.shutdown();
        }
    }

    @Test
    public void chatGptToMetaAiTransitionIsolatesSessionsAndBlocksStaleEpochsAndWrongApps() {
        long chatGptEpoch = JarvisAccessibilityService.beginAutomationSession("chatgpt");
        long metaAiEpoch = JarvisAccessibilityService.beginAutomationSession("meta_ai");
        assertTrue(metaAiEpoch > chatGptEpoch);

        // Stale ChatGPT epoch must NEVER execute during Meta AI session
        assertFalse(JarvisAccessibilityService.shouldAllowAutomationOperation(
            chatGptEpoch, metaAiEpoch, "com.openai.chatgpt", "chatgpt", "com.facebook.stella", ""
        ));
        assertFalse(JarvisAccessibilityService.shouldAllowAutomationOperation(
            chatGptEpoch, metaAiEpoch, "com.facebook.stella", "meta_ai", "com.facebook.stella", ""
        ));

        // Current Meta AI epoch must reject ChatGPT foreground app
        assertFalse(JarvisAccessibilityService.shouldAllowAutomationOperation(
            metaAiEpoch, metaAiEpoch, "com.openai.chatgpt", "meta_ai", "com.facebook.stella", ""
        ));

        // Current Meta AI epoch allows verified Meta AI package only
        assertTrue(JarvisAccessibilityService.shouldAllowAutomationOperation(
            metaAiEpoch, metaAiEpoch, "com.facebook.stella", "meta_ai", "com.facebook.stella", ""
        ));

        // Cancelling invalidates Meta AI epoch immediately
        JarvisAccessibilityService.cancelPendingAutomationOperations();
        assertFalse(JarvisAccessibilityService.shouldAllowAutomationOperation(
            metaAiEpoch, metaAiEpoch + 1L, "com.facebook.stella", "meta_ai", "com.facebook.stella", ""
        ));
    }

    @Test
    public void composerRecoveryHandlesPostScene1ViewerViaNewChatAndGoBackSafely() throws Exception {
        ProjectRepository repo = setupTwoSceneProject("proj_composer_recovery", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        List<UiElementInfo> viewerWithoutButton = Collections.singletonList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 200, 1040, 1200)
        );
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        List<UiElementInfo> downloadReady = Collections.singletonList(
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", viewerWithoutButton);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // after goBack
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // send check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady));

        byte[] scene2Bytes = "recovered-scene-2-png".getBytes(StandardCharsets.UTF_8);
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(301L, "scene2.png", scene2Bytes),
            importer, 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = metaAi.execute("proj_composer_recovery");
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.goBackCount);
        assertEquals(Collections.singletonList("Scene 2 misty forest sunset 16:9"), driver.setTextValues);
        assertEquals(2, repo.loadWorkflowArtifacts("proj_composer_recovery").getJSONArray("generatedImages").length());
    }

    @Test
    public void metaAiWaitsDuringGeneratingIndicatorsAndDetectsDelayedDownloadUiViaPreviewTap() throws Exception {
        ProjectRepository repo = setupTwoSceneProject("proj_delayed_dl", 0);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        List<UiElementInfo> generating1 = Collections.singletonList(
            new UiElementInfo("status", "TextView", "", "Generating...", "", false, false, false, true, 40, 400, 600, 480)
        );
        List<UiElementInfo> generating2 = Collections.singletonList(
            new UiElementInfo("status", "TextView", "", "Creating image...", "", false, false, false, true, 40, 400, 600, 480)
        );
        List<UiElementInfo> previewCard = Collections.singletonList(
            new UiElementInfo("result_card", "ImageView", "Generated result", "", "", true, false, false, true, 80, 300, 980, 1200)
        );
        List<UiElementInfo> viewerWithDownload = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated result", "", "", true, false, false, true, 40, 200, 1040, 1200),
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", composer);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", generating1));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", generating2));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", previewCard)); // triggers preview tap
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerWithDownload)); // revealed after tap

        byte[] scene1Bytes = "delayed-preview-scene-1-png".getBytes(StandardCharsets.UTF_8);
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(401L, "scene1.png", scene1Bytes),
            importer, 40L, 400L, 40L, 0L
        );

        StepOutcome outcome = metaAi.execute("proj_delayed_dl");
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertFalse("Expected tapAt preview card center to reveal viewer Download UI", driver.tapCoordinates.isEmpty());
        assertEquals(530.0f, driver.tapCoordinates.get(0)[0], 1.0f);
        assertEquals(750.0f, driver.tapCoordinates.get(0)[1], 1.0f);
        assertEquals(1, repo.loadWorkflowArtifacts("proj_delayed_dl").getJSONArray("generatedImages").length());
    }

    @Test
    public void metaAiDetectsOverflowMenuAndViewerShareNeighborFallbackWithoutClickingShare() throws Exception {
        // Case A: Overflow "More options" reveals "Save"
        ProjectRepository repoA = setupTwoSceneProject("proj_overflow_dl", 0);
        RecordingMetaDriver driverA = new RecordingMetaDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        List<UiElementInfo> viewerOverflow = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("more_btn", "ImageButton", "More options", "", "", true, false, false, true, 940, 110, 1040, 210)
        );
        List<UiElementInfo> overflowMenuOpen = Arrays.asList(
            new UiElementInfo("menu_save", "TextView", "", "Save image", "", true, false, false, true, 640, 220, 1020, 320),
            new UiElementInfo("menu_share", "TextView", "", "Share", "", true, false, false, true, 640, 320, 1020, 420)
        );

        driverA.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", composer);
        driverA.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driverA.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerOverflow));
        driverA.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", overflowMenuOpen));

        byte[] bytesA = "overflow-save-png".getBytes(StandardCharsets.UTF_8);
        MetaAiStepAutomation metaAiA = new MetaAiStepAutomation(
            repoA, driverA, validImageVerifier(), grantedController(),
            singleFreshScanner(501L, "overflow.png", bytesA),
            new ImageArtifactImporter(null, repoA, validImageVerifier()), 40L, 200L, 40L, 0L
        );
        assertEquals(StepOutcome.Type.CONTINUE, metaAiA.execute("proj_overflow_dl").type);
        assertTrue(driverA.clickedLabels.contains("More options"));
        assertFalse("Must never click Share", driverA.clickedLabels.contains("Share"));

        // Case B: Unlabeled viewer Download icon immediately left of Share button
        ProjectRepository repoB = setupTwoSceneProject("proj_share_neighbor", 0);
        RecordingMetaDriver driverB = new RecordingMetaDriver("com.facebook.stella");
        List<UiElementInfo> viewerShareOnly = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("share_btn", "ImageButton", "Share", "", "", true, false, false, true, 840, 120, 940, 220),
            new UiElementInfo("back_btn", "ImageButton", "Navigate up", "", "", true, false, false, true, 24, 120, 120, 220)
        );
        driverB.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", composer);
        driverB.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driverB.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerShareOnly));
        driverB.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerShareOnly));

        byte[] bytesB = "share-neighbor-png".getBytes(StandardCharsets.UTF_8);
        MetaAiStepAutomation metaAiB = new MetaAiStepAutomation(
            repoB, driverB, validImageVerifier(), grantedController(),
            singleFreshScanner(502L, "neighbor.png", bytesB),
            new ImageArtifactImporter(null, repoB, validImageVerifier()), 40L, 200L, 40L, 0L
        );
        assertEquals(StepOutcome.Type.CONTINUE, metaAiB.execute("proj_share_neighbor").type);
        assertFalse("Must never click Share anchor itself", driverB.clickedLabels.contains("Share"));
        assertFalse(driverB.tapCoordinates.isEmpty());
        float[] lastTap = driverB.tapCoordinates.get(driverB.tapCoordinates.size() - 1);
        assertTrue("Tap must land strictly left of Share button", lastTap[0] < 840.0f);
        assertEquals(170.0f, lastTap[1], 1.0f);
    }

    @Test
    public void persistedPendingDownloadRecoversAlreadySavedImageOnRestartWithoutRegenerating() throws Exception {
        ProjectRepository repo = setupTwoSceneProject("proj_pending_recover", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        MediaBaseline baseline = new MediaBaseline(2_100_000_000_000L, Collections.singleton(101L));
        repo.updateWorkflowArtifacts("proj_pending_recover", art -> {
            JSONObject pending = new JSONObject();
            pending.put("sceneNumber", 2);
            pending.put("baseline", baseline.toJson());
            pending.put("createdAtMs", System.currentTimeMillis());
            art.put("metaAiPendingDownload", pending);
            art.put("metaAiScenes", new JSONArray().put(new JSONObject()
                .put("sceneNumber", 2)
                .put("checkpoint", MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_IN_PROGRESS)));
        });

        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        byte[] scene2Bytes = "already-downloaded-before-crash".getBytes(StandardCharsets.UTF_8);
        MediaScanner recoveredScanner = singleFreshScanner(602L, "recovered_scene2.png", scene2Bytes);

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), recoveredScanner, importer, 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = metaAi.execute("proj_pending_recover");
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Recovery must NOT relaunch Meta AI or resubmit prompt",
            driver.launchedApps.isEmpty() && driver.setTextValues.isEmpty());
        JSONObject savedArt = repo.loadWorkflowArtifacts("proj_pending_recover");
        assertEquals(2, savedArt.getJSONArray("generatedImages").length());
        assertFalse(savedArt.has("metaAiPendingDownload"));
    }

    @Test
    public void wrongForegroundAppPreventsTypingClickAndTap() throws Exception {
        ProjectRepository repo = setupTwoSceneProject("proj_wrong_fg", 0);
        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.openai.chatgpt",
            Collections.singletonList(new UiElementInfo("input", "EditText", "Message ChatGPT", "", "Message ChatGPT", true, true, false, true))
        );

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, validImageVerifier(), grantedController(),
            emptyScanner(), new ImageArtifactImporter(null, repo, validImageVerifier()),
            40L, 40L, 40L, 0L
        );
        List<LiveDiagnostics> capturedDiags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_wrong_fg", 1, d -> capturedDiags.add(d.copy()));

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("WRONG_FOREGROUND_APP_ACTIVE", outcome.waitingReason);
        assertTrue(driver.setTextValues.isEmpty());
        assertTrue(driver.clickedLabels.isEmpty());
        assertTrue(driver.tapCoordinates.isEmpty());
        assertFalse(capturedDiags.isEmpty());
        assertEquals("com.openai.chatgpt", capturedDiags.get(capturedDiags.size() - 1).actualForegroundApp);
    }

    @Test
    public void liveDiagnosticsEmittedToTaskEngineSnapshotAndJson() throws Exception {
        ProjectRepository repo = setupTwoSceneProject("proj_live_diag", 0);
        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella");
        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.openai.chatgpt",
            Collections.emptyList()
        );

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, validImageVerifier(), grantedController(),
            emptyScanner(), new ImageArtifactImporter(null, repo, validImageVerifier()),
            40L, 40L, 40L, 0L
        );

        File storeDir = tempFolder.newFolder("diag_store");
        TaskStateStore store = new TaskStateStore(storeDir);
        CountDownLatch waiting = new CountDownLatch(1);
        final TaskEngine[] holder = new TaskEngine[1];
        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            if (ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey)) {
                return metaAi.execute(task.projectId, 2,
                    diag -> holder[0].updateActiveTaskDiagnostics(task.projectId, diag));
            }
            return StepOutcome.completed("ok");
        }, 5L);
        holder[0] = engine;
        engine.addListener(snapshot -> {
            if (snapshot.currentTask != null && snapshot.currentTask.state == TaskState.WAITING_USER) {
                waiting.countDown();
            }
        });

        try {
            engine.enqueueYouTubeProductionTask("proj_live_diag");
            assertTrue(waiting.await(5, TimeUnit.SECONDS));

            TaskSnapshot snap = engine.getSnapshot();
            assertNotNull(snap.currentTask);
            assertNotNull(snap.currentTask.liveDiagnostics);
            assertEquals(1, snap.currentTask.liveDiagnostics.currentScene);
            assertEquals(2, snap.currentTask.liveDiagnostics.totalScenes);
            assertEquals("meta_ai", snap.currentTask.liveDiagnostics.expectedTargetApp);
            assertEquals("com.openai.chatgpt", snap.currentTask.liveDiagnostics.actualForegroundApp);
            assertEquals("FOREGROUND_GUARD_BLOCKED", snap.currentTask.liveDiagnostics.currentAction);
            assertEquals(2, snap.currentTask.liveDiagnostics.retryCount);

            JSONObject json = snap.currentTask.toJson();
            assertTrue(json.has("liveDiagnostics"));
            assertEquals("FOREGROUND_GUARD_BLOCKED",
                json.getJSONObject("liveDiagnostics").getString("currentAction"));
        } finally {
            engine.shutdown();
        }
    }


    @Test
    public void nativeAlreadyGeneratedSceneResumesWithoutTypingOrSendingAndDownloadsCurrentCard() throws Exception {
        String projectId = "native-current-card-recovery";
        ProjectRepository repo = setupTwoSceneProject(projectId, 0);
        ArtifactVerifier verifier = validImageVerifier();
        String prompt = "Scene 1 golden sunrise 16:9";
        List<UiElementInfo> chat = Arrays.asList(
            new UiElementInfo("sent", "TextView", "", prompt, "", false, false, false, true, 100, 300, 1030, 500),
            new UiElementInfo("card", "ImageView", "Generated image", "", "", true, false, false, true, 40, 600, 1040, 1160),
            new UiElementInfo("old_draft", "EditText", "", prompt, "", true, true, false, true, 60, 220, 1030, 290),
            new UiElementInfo("reply", "EditText", "", "Reply...", "Reply...", true, true, false, true, 40, 1900, 1000, 2050)
        );
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("viewer", "ImageView", "Generated image", "", "", true, false, false, true, 40, 500, 1040, 1060),
            new UiElementInfo("download", "ImageButton", "Download image", "Download", "", true, false, false, true, 850, 100, 1040, 220),
            new UiElementInfo("edit", "EditText", "", "", "Describe your changes...", true, true, false, true, 40, 1900, 1000, 2050)
        );
        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions() { return true; }
            @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
                ActionOutcome result=super.tapAt(x,y,targetAlias);
                waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                return result;
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("chat",driver.verifiedMetaPkg,chat);
        // Legacy V1028 project has no new send-attempt field; visible evidence is enough.
        MetaAiStepAutomation auto = new MetaAiStepAutomation(repo, driver, verifier, grantedController(),
            singleFreshScanner(901L,"scene1.png","native-current-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome outcome=auto.execute(projectId);
        assertEquals(StepOutcome.Type.CONTINUE,outcome.type);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(1,driver.tapCoordinates.size());
        assertEquals(540f,driver.tapCoordinates.get(0)[0],1f);
        assertEquals(880f,driver.tapCoordinates.get(0)[1],1f);
        JSONObject saved=repo.loadWorkflowArtifacts(projectId);
        assertEquals(1,saved.getJSONArray("generatedImages").length());
        assertEquals(1,saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2,saved.getJSONArray("chatgptImagePrompts").length());
    }

    @Test
    public void nativeUncertainSendSurvivesRestartWithoutAnotherClick() throws Exception {
        String projectId = "native-unconfirmed-send";
        ProjectRepository repo = setupTwoSceneProject(projectId, 0);
        ArtifactVerifier verifier=validImageVerifier();
        String prompt="Scene 1 golden sunrise 16:9";
        List<UiElementInfo> composer=Arrays.asList(
            new UiElementInfo("reply", "EditText", "", prompt, "Reply...", true, true, false, true, 40, 1900, 890, 2050),
            new UiElementInfo("send", "ImageButton", "Send", "", "", true, false, false, true, 910, 1900, 1040, 2050)
        );
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions() { return true; }
            @Override public ActionOutcome click(String id,String desc,String text,String target) {
                assertNotNull(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt"));
                return super.click(id,desc,text,target);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("draft",driver.verifiedMetaPkg,composer);
        MetaAiStepAutomation first=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",first.execute(projectId).waitingReason);
        assertEquals(Collections.singletonList("Send"),driver.clickedLabels);
        assertEquals(prompt,repo.loadWorkflowArtifacts(projectId).getJSONObject("metaAiSendAttempt").getString("prompt"));
        MetaAiStepAutomation resumed=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",resumed.execute(projectId).waitingReason);
        assertEquals(Collections.singletonList("Send"),driver.clickedLabels);
        assertEquals(1,driver.setTextValues.size());
        assertEquals(2,repo.loadWorkflowArtifacts(projectId).getJSONArray("chatgptImagePrompts").length());
    }


    @Test
    public void nativeResumeDismissesKeyboardExpandsSharedPromptThenDownloadsWithoutResending() throws Exception {
        String projectId="native-collapsed-message-recovery";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, on an absolut";
        String prompt=prefix+"ely white canvas showing a brief meaningful conversation.";
        String other=prefix+"ely white canvas showing a different conversation.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(prompt).put(other));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",0).put("prompt",prompt));
        });
        UiElementInfo draft=new UiElementInfo("reply","EditText","",prompt,"Reply...",true,true,false,true,40,1900,1040,2050);
        UiElementInfo collapsed=new UiElementInfo("sent","TextView","",prefix+"…","",true,false,false,true,160,274,1040,490);
        UiElementInfo full=new UiElementInfo("sent","TextView","",prompt,"",true,false,false,true,160,274,1040,1700);
        UiElementInfo card=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,730,1040,1292);
        List<UiElementInfo> collapsedScreen=Arrays.asList(collapsed,card,draft);
        List<UiElementInfo> expandedScreen=Arrays.asList(full,draft);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final boolean[] keyboard={true};
        final int[] dismisses={0};
        final int[] mode={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public boolean isKeyboardVisible(){return keyboard[0];}
            @Override public ActionOutcome dismissTargetKeyboard(String target){
                keyboard[0]=false; dismisses[0]++;
                waitForegroundResult=ActionOutcome.inspection("collapsed",verifiedMetaPkg,collapsedScreen);
                return ActionOutcome.success("dismissed",verifiedMetaPkg);
            }
            @Override public ActionOutcome tapAt(float x,float y,String target){
                super.tapAt(x,y,target);
                if(mode[0]==0){
                    assertTrue(y<490);mode[0]=1;
                    waitForegroundResult=ActionOutcome.inspection("expanded",verifiedMetaPkg,expandedScreen);
                } else if(mode[0]==1){
                    assertTrue(y<490);mode[0]=2;
                    waitForegroundResult=ActionOutcome.inspection("collapsed",verifiedMetaPkg,collapsedScreen);
                } else {
                    assertTrue(y>730 && y<1292); mode[0]=3;
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tapped",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("keyboard",driver.verifiedMetaPkg,
            Arrays.asList(collapsed,new UiElementInfo("reply","EditText","",prompt,"Reply...",true,true,false,true,40,930,1040,1420)));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(990L,"scene1.png","expanded-native-current-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome outcome=auto.execute(projectId);
        assertEquals(StepOutcome.Type.CONTINUE,outcome.type);
        assertEquals(1,dismisses[0]);
        assertEquals(3,driver.tapCoordinates.size());
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        JSONObject saved=repo.loadWorkflowArtifacts(projectId);
        assertEquals(1,saved.getJSONArray("generatedImages").length());
        assertFalse(saved.has("metaAiSendAttempt"));
    }

    @Test
    public void collapsedPrefixExpandsDifferentSceneAndMustNotSendOrDownload() throws Exception {
        String projectId="native-wrong-expanded-message";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape";
        String prompt=prefix+" about topic one";
        String other=prefix+" about topic two";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(prompt).put(other));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",0).put("prompt",prompt));
        });
        UiElementInfo reply=new UiElementInfo("reply","EditText","",prompt,"Reply...",true,true,false,true,40,1900,1040,2050);
        UiElementInfo collapsed=new UiElementInfo("sent","TextView","",prefix+"…","",true,false,false,true,160,274,1040,490);
        UiElementInfo different=new UiElementInfo("sent","TextView","",other,"",true,false,false,true,160,274,1040,800);
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                super.tapAt(x,y,target);
                waitForegroundResult=ActionOutcome.inspection("different",verifiedMetaPkg,Arrays.asList(different,reply));
                return ActionOutcome.success("expanded",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("collapsed",driver.verifiedMetaPkg,Arrays.asList(collapsed,reply));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",auto.execute(projectId).waitingReason);
        assertEquals(1,driver.tapCoordinates.size());
        assertTrue(driver.clickedLabels.isEmpty());
        assertTrue(driver.setTextValues.isEmpty());
        assertNotNull(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt"));
    }

    @Test
    public void nativeResumeAtGeneratedResponseScrollsUpToPromptAndDownloadsNoResend() throws Exception {
        String projectId="native-offscreen-prompt-recovery";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prompt="Scene 1 golden sunrise 16:9";
        repo.updateWorkflowArtifacts(projectId,art->art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex",0).put("prompt",prompt)));
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo card=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,510,1040,1072);
        UiElementInfo sent=new UiElementInfo("sent","TextView","",prompt,"",true,false,false,true,160,274,1040,490);
        UiElementInfo revealedCard=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,730,1040,1292);
        UiElementInfo thinking=new UiElementInfo("thinking","TextView","","Show thinking","",true,false,false,true,40,280,400,350);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final int[] searches={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome scroll(String direction,String target) {
                assertEquals("backward",direction);
                assertEquals("meta_ai",target);
                searches[0]++;
                waitForegroundResult=ActionOutcome.inspection("prompt revealed",verifiedMetaPkg,Arrays.asList(sent,revealedCard,reply));
                return ActionOutcome.success("moved",verifiedMetaPkg);
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                super.tapAt(x,y,target);
                assertTrue(y>730 && y<1292);
                waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                return ActionOutcome.success("opened",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("response only",driver.verifiedMetaPkg,Arrays.asList(thinking,card,reply));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(991L,"scene1.png","offscreen-prompt-current-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        assertEquals(StepOutcome.Type.CONTINUE,auto.execute(projectId).type);
        assertEquals(1,searches[0]);
        assertEquals(1,driver.tapCoordinates.size());
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(1,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void seekStopsAtWrongSceneAndHomeOrDraftDoNotScroll() throws Exception {
        String projectId="native-offscreen-wrong-prompt";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prompt="Scene 1 golden sunrise 16:9", other="Scene 2 misty forest sunset 16:9";
        List<String> prompts=Arrays.asList(prompt,other);
        repo.updateWorkflowArtifacts(projectId,art->art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex",0).put("prompt",prompt)));
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo home=new UiElementInfo("composer","EditText","","","Ask Meta AI...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo draft=new UiElementInfo("reply","EditText","",prompt,"Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo sentOther=new UiElementInfo("sent","TextView","",other,"",true,false,false,true,160,274,1040,490);
        UiElementInfo card=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,730,1040,1292);
        assertFalse(MetaAiViewerControls.canSeekPreviousPrompt(Collections.singletonList(home),prompts));
        assertFalse(MetaAiViewerControls.canSeekPreviousPrompt(Collections.singletonList(draft),prompts));
        assertFalse(MetaAiViewerControls.canSeekPreviousPrompt(Arrays.asList(sentOther,card,reply),prompts));
        final int[] searches={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome scroll(String direction,String target) {
                assertEquals("backward",direction);
                searches[0]++;
                waitForegroundResult=ActionOutcome.inspection("wrong scene",verifiedMetaPkg,Arrays.asList(sentOther,card,reply));
                return ActionOutcome.success("moved",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("response only",driver.verifiedMetaPkg,Arrays.asList(card,reply));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",auto.execute(projectId).waitingReason);
        assertEquals(1,searches[0]);
        assertTrue(driver.tapCoordinates.isEmpty());
        assertTrue(driver.clickedLabels.isEmpty());
        assertTrue(driver.setTextValues.isEmpty());
        assertNotNull(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt"));
    }

    @Test
    public void nativeChevronUsesWideChatEdgeNotTextBounds() {
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape";
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo croppedText=new UiElementInfo("sent","TextView","",prefix+"…","",true,false,false,true,200,502,930,650);
        float[] point=MetaAiViewerControls.promptTogglePoint(Arrays.asList(croppedText,reply),croppedText,true);
        assertNotNull(point);
        assertTrue("Chevron x should be to the right of text",point[0]>950 && point[0]<1000);
        assertTrue("Chevron y should align with first text line",point[1]>502 && point[1]<546);
        float[] alternate=MetaAiViewerControls.alternatePromptTogglePoint(Arrays.asList(croppedText,reply),croppedText,true);
        assertNotNull(alternate);
        assertTrue(alternate[1]>point[1]);
    }

    @Test
    public void longExpandedPromptCrossingReplyViewportRequiresExactIdentity() {
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape";
        String prompt=prefix+" showing the genuine conversation and its visual details.";
        String other=prefix+" showing a different topic and its visual details.";
        List<String> prompts=Arrays.asList(prompt,other);
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo expanded=new UiElementInfo("sent","TextView","",prompt,"",true,false,false,true,200,502,930,2400);
        UiElementInfo wrong=new UiElementInfo("sent","TextView","",other,"",true,false,false,true,200,502,930,2400);
        UiElementInfo partial=new UiElementInfo("sent","TextView","",prefix+"…","",true,false,false,true,200,502,930,2400);
        UiElementInfo oldImage=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,140,1040,690);
        assertSame(expanded,MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(expanded,reply),prompts,0));
        assertNull(MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(wrong,reply),prompts,0));
        assertNull(MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(partial,reply),prompts,0));
        assertNull(MetaAiViewerControls.currentSceneCard(Arrays.asList(expanded,oldImage,reply),prompts,0));
        float[] point=MetaAiViewerControls.promptTogglePoint(Arrays.asList(expanded,reply),expanded,false);
        assertNotNull(point);
        assertTrue(point[0]>950 && point[0]<1000);
        assertTrue(point[1]>502 && point[1]<546);
    }

    @Test
    public void nativeResumeRetriesMissedChevronAndVerifiesExpandedOffscreenText() throws Exception {
        String projectId="native-chevron-retry-long-prompt";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape";
        String prompt=prefix+" with a short meaningful conversation and a longer comparison illustration.";
        String other=prefix+" with a different conversation and different details.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(prompt).put(other));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",0).put("prompt",prompt));
        });
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1980,1040,2200);
        UiElementInfo collapsed=new UiElementInfo("sent","TextView","",prefix+"…","",true,false,false,true,200,502,930,650);
        UiElementInfo expanded=new UiElementInfo("sent","TextView","",prompt,"",true,false,false,true,200,502,930,2400);
        UiElementInfo card=new UiElementInfo("img","ImageView","Generated image","","",true,false,false,true,40,900,1040,1462);
        final List<UiElementInfo> collapsedScreen=Arrays.asList(collapsed,card,reply);
        final List<UiElementInfo> expandedScreen=Arrays.asList(expanded,reply);
        final List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final int[] taps={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                super.tapAt(x,y,target);
                taps[0]++;
                if (taps[0]<=3) {
                    assertTrue(x>950 && x<1000);
                    assertTrue(y>502 && y<580);
                }
                if (taps[0]==1) return ActionOutcome.success("gesture completed, no UI change",verifiedMetaPkg);
                if (taps[0]==2) waitForegroundResult=ActionOutcome.inspection("expanded",verifiedMetaPkg,expandedScreen);
                else if (taps[0]==3) waitForegroundResult=ActionOutcome.inspection("collapsed",verifiedMetaPkg,collapsedScreen);
                else {
                    assertTrue(y>900 && y<1462);
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tapped",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("collapsed",driver.verifiedMetaPkg,collapsedScreen);
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(992L,"scene1.png","clipped-expanded-prompt-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        assertEquals(StepOutcome.Type.CONTINUE,auto.execute(projectId).type);
        assertEquals(4,taps[0]);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(1,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    /** Reproduce the actual accessibility transport: all public preview text is 60
     * characters, even when Android exposes the entire expanded outgoing message. */
    private static UiElementInfo nativeReadbackNode(String raw,int left,int top,int right,int bottom) throws Exception {
        String preview=raw.length()>60?raw.substring(0,60)+"...":raw;
        JSONObject node=new JSONObject().put("viewId","sent").put("className","TextView")
            .put("text",preview).put("enabled",true).put("clickable",true)
            .put("left",left).put("top",top).put("right",right).put("bottom",bottom);
        MetaAiMessageReadback readback=MetaAiMessageReadback.capture(raw,"");
        assertNotNull(readback);
        readback.writeTo(node);
        assertFalse("Full raw prompt must not be serialized",node.toString().contains(raw) && raw.length()>60);
        return AccessibilityAutomationDriver.toElementsList(new JSONArray().put(node)).get(0);
    }

    private static UiElementInfo privateDraftNode(String raw) throws Exception {
        return privateDraftNode(raw,1740,2240);
    }
    private static UiElementInfo privateDraftNode(String raw,int top,int bottom) throws Exception {
        JSONObject node=new JSONObject().put("viewId","reply").put("className","EditText")
            .put("hintText","Reply...").put("editable",true).put("enabled",true).put("clickable",true)
            .put("metaAiComposerHasText",true)
            .put("left",40).put("top",top).put("right",1040).put("bottom",bottom);
        MetaAiMessageReadback.capture(raw,null).writeTo(node);
        assertFalse(node.toString().contains(raw));
        return AccessibilityAutomationDriver.toElementsList(new JSONArray().put(node)).get(0);
    }

    @Test
    public void nativeSendUsesExactPrivateDraftNotThePublicRedactedTextOrSharedPrefix() throws Exception {
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape. ";
        String expected=prefix+"Successful interview selection and business agreement.";
        UiElementInfo draft=privateDraftNode(expected);
        List<UiElementInfo> nodes=Collections.singletonList(draft);
        assertEquals("",draft.text);
        assertSame(draft,MetaAiViewerControls.verifiedComposerDraft(nodes,expected,true));
        assertNull(MetaAiViewerControls.verifiedComposerDraft(nodes,prefix+"A different scene.",true));
        assertFalse(MetaAiStepAutomation.nativeSubmissionEvidence(nodes,Collections.singletonList(expected),0));
        UiElementInfo generic=new UiElementInfo("generate","Button","Generate","","",true,false,false,true,910,2120,1020,2220);
        UiElementInfo send=new UiElementInfo("send","ImageButton","Send","","",true,false,false,true,925,2125,1015,2215);
        assertNull(MetaAiViewerControls.explicitComposerSend(Arrays.asList(draft,generic),draft));
        assertSame(send,MetaAiViewerControls.explicitComposerSend(Arrays.asList(draft,generic,send),draft));
    }

    @Test
    public void nativeSceneTwoPrefersLiveVisualArrowAndKeepsSceneOneVerified() throws Exception {
        String projectId="native-scene-two-visual-send";
        ProjectRepository repo=setupTwoSceneProject(projectId,1);
        ArtifactVerifier verifier=validImageVerifier();
        String first="Scene 1 golden sunrise 16:9";
        String expected="Create a professional text-free editorial infographic illustration. Successful interview selection and business agreement.";
        repo.updateWorkflowArtifacts(projectId,art->art.put("chatgptImagePrompts",new JSONArray().put(first).put(expected)));
        UiElementInfo draft=privateDraftNode(expected);
        UiElementInfo previous=nativeReadbackNode(first,160,400,1040,680);
        UiElementInfo previousCard=new UiElementInfo("previous","ImageView","Generated image","","",true,false,false,true,40,900,1040,1450);
        UiElementInfo wrong=new UiElementInfo("generate","Button","Generate","","",true,false,false,true,910,2120,1020,2220);
        UiElementInfo arrow=new UiElementInfo("","MetaAiVisualSend","","","",true,false,false,true,925,2125,1015,2215);
        List<UiElementInfo> draftScreen=Arrays.asList(previous,previousCard,draft,wrong);
        final int[] visualCalls={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome findMetaAiVisualSend(String prompt){
                assertEquals(expected,prompt);visualCalls[0]++;
                return ActionOutcome.inspection("verified arrow",verifiedMetaPkg,Collections.singletonList(arrow));
            }
            @Override public ActionOutcome tapAt(float x,float y,String target){
                assertEquals(970f,x,0.01f);assertEquals(2170f,y,0.01f);
                return super.tapAt(x,y,target);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("draft",driver.verifiedMetaPkg,draftScreen);
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",auto.execute(projectId).waitingReason);
        assertEquals(2,driver.tapCoordinates.size()); // initial send + exactly one proven-draft retry
        assertEquals(2,visualCalls[0]);
        assertTrue(driver.clickedLabels.isEmpty());
        JSONObject saved=repo.loadWorkflowArtifacts(projectId);
        assertEquals(1,saved.getJSONArray("generatedImages").length());
        assertTrue(saved.getJSONObject("metaAiSendAttempt").getBoolean("visualRetryAttempted"));
        assertEquals(1,saved.getJSONObject("metaAiSendAttempt").getInt("sceneIndex"));
        assertEquals("META_AI_SEND_NOT_CONFIRMED",auto.execute(projectId).waitingReason);
        assertEquals(2,driver.tapCoordinates.size()); // Resume must not duplicate either action.
        assertEquals(1,driver.setTextValues.size());
    }

    @Test
    public void nativeLegacySendCheckpointRetriesVerifiedSceneTwoAndDownloadsAfterActualSubmission() throws Exception {
        String projectId="native-legacy-scene-two-recovery";
        ProjectRepository repo=setupTwoSceneProject(projectId,1);
        ArtifactVerifier verifier=validImageVerifier();
        String first="Scene 1 golden sunrise 16:9";
        String expected="Create a professional text-free editorial infographic illustration. Successful interview selection and business agreement.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(first).put(expected));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",1).put("prompt",expected));
        });
        UiElementInfo draft=privateDraftNode(expected);
        UiElementInfo previous=nativeReadbackNode(first,160,400,1040,680);
        UiElementInfo previousCard=new UiElementInfo("previous","ImageView","Generated image","","",true,false,false,true,40,900,1040,1450);
        UiElementInfo arrow=new UiElementInfo("","MetaAiVisualSend","","","",true,false,false,true,925,2125,1015,2215);
        UiElementInfo sent=nativeReadbackNode(expected,160,390,1040,680);
        UiElementInfo card=new UiElementInfo("current","ImageView","Generated image","","",true,false,false,true,40,790,1040,1350);
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome findMetaAiVisualSend(String prompt){
                assertEquals(expected,prompt);
                return ActionOutcome.inspection("verified arrow",verifiedMetaPkg,Collections.singletonList(arrow));
            }
            @Override public ActionOutcome tapAt(float x,float y,String target){
                super.tapAt(x,y,target);
                if(tapCoordinates.size()==1) {
                    assertEquals(970f,x,0.01f);assertEquals(2170f,y,0.01f);
                    assertTrue(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt").optBoolean("visualRetryAttempted"));
                    waitForegroundResult=ActionOutcome.inspection("submitted",verifiedMetaPkg,Arrays.asList(sent,card,reply));
                } else {
                    assertTrue(y>790 && y<1350);
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tap",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("draft",driver.verifiedMetaPkg,Arrays.asList(previous,previousCard,draft));
        MetaAiStepAutomation resumed=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(994L,"scene2.png","new-verified-scene-2-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome result=resumed.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED,result.type);
        assertEquals(2,driver.tapCoordinates.size());
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        JSONObject saved=repo.loadWorkflowArtifacts(projectId);
        assertEquals(2,saved.getJSONArray("generatedImages").length());
        assertFalse(saved.has("metaAiSendAttempt"));
    }

    @Test
    public void nativeResumeSendsExactSceneTwoWithKeyboardStillOpenAndNeverTouchesOldImage() throws Exception {
        String projectId="native-open-ime-current-scene";
        ProjectRepository repo=setupTwoSceneProject(projectId,1);
        ArtifactVerifier verifier=validImageVerifier();
        String first="Scene 1 golden sunrise 16:9";
        String expected="Create a professional text-free editorial infographic illustration. Successful interview selection and business agreement.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(first).put(expected));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",1).put("prompt",expected));
        });
        // Moto G96 Android 16: open IME begins below 1468px. The Send arrow
        // moves upward with the composer; use the detector's live bounds, not old coordinates.
        UiElementInfo draft=privateDraftNode(expected,935,1290);
        UiElementInfo previous=nativeReadbackNode(first,160,466,1040,686);
        UiElementInfo arrow=new UiElementInfo("","MetaAiVisualSend","","","",true,false,false,true,925,1314,1015,1404);
        UiElementInfo sent=nativeReadbackNode(expected,160,390,1040,680);
        UiElementInfo card=new UiElementInfo("current","ImageView","Generated image","","",true,false,false,true,40,790,1040,1350);
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final boolean[] keyboard={true};
        final int[] dismisses={0},visualCalls={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public boolean isKeyboardVisible(){return keyboard[0];}
            @Override public ActionOutcome dismissTargetKeyboard(String target){
                dismisses[0]++;
                return ActionOutcome.error("IME_STILL_OPEN","keyboard could not be dismissed",verifiedMetaPkg);
            }
            @Override public ActionOutcome findMetaAiVisualSend(String prompt){
                assertEquals(expected,prompt);assertTrue(keyboard[0]);visualCalls[0]++;
                return ActionOutcome.inspection("verified arrow above keyboard",verifiedMetaPkg,Collections.singletonList(arrow));
            }
            @Override public ActionOutcome tapAt(float x,float y,String target){
                super.tapAt(x,y,target);
                if(tapCoordinates.size()==1){
                    assertEquals(970f,x,0.01f);assertEquals(1359f,y,0.01f);
                    assertTrue(keyboard[0]);
                    assertTrue(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt").optBoolean("visualRetryAttempted"));
                    keyboard[0]=false;
                    waitForegroundResult=ActionOutcome.inspection("submitted",verifiedMetaPkg,Arrays.asList(sent,card,reply));
                } else {
                    assertTrue(y>790 && y<1350);
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tap",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("keyboard and live draft",driver.verifiedMetaPkg,Arrays.asList(previous,draft));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(995L,"scene2.png","ime-open-scene-2-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        assertEquals(StepOutcome.Type.COMPLETED,auto.execute(projectId).type);
        assertEquals(0,dismisses[0]);assertEquals(1,visualCalls[0]);assertEquals(2,driver.tapCoordinates.size());
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(2,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void nativeOpenKeyboardWithDifferentDraftDoesNotOverwriteOrSend() throws Exception {
        String projectId="native-ime-wrong-draft";
        ProjectRepository repo=setupTwoSceneProject(projectId,1);
        ArtifactVerifier verifier=validImageVerifier();
        String expected="Scene 2 misty forest sunset 16:9";
        repo.updateWorkflowArtifacts(projectId,art->art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",1).put("prompt",expected)));
        UiElementInfo draft=privateDraftNode("Unrelated editable draft that must not be sent",935,1290);
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella"){
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public boolean isKeyboardVisible(){return true;}
            @Override public ActionOutcome dismissTargetKeyboard(String target){
                return ActionOutcome.error("IME_STILL_OPEN","keyboard could not be dismissed",verifiedMetaPkg);
            }
            @Override public ActionOutcome findMetaAiVisualSend(String prompt){
                org.junit.Assert.fail("Wrong draft must not reach the Send detector");
                return ActionOutcome.error("wrong draft","wrong draft",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("keyboard",driver.verifiedMetaPkg,Collections.singletonList(draft));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),emptyScanner(),
            new ImageArtifactImporter(null,repo,verifier),40L,40L,40L,0L);
        assertEquals("META_AI_SEND_NOT_CONFIRMED",auto.execute(projectId).waitingReason);
        assertTrue(driver.tapCoordinates.isEmpty());assertTrue(driver.setTextValues.isEmpty());
        assertTrue(driver.clickedLabels.isEmpty());
        assertEquals(1,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
        assertTrue(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
    }

    @Test
    public void physicalInspectionPreviewTruncationDoesNotLoseFullPromptIdentity() throws Exception {
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, on an absolutely pure flat white background.";
        String prompt=prefix+" Arrange exactly two independent illustration cells. The first is the desired current scene.";
        String other=prefix+" Arrange exactly two independent illustration cells. The second is a different scene.";
        List<String> prompts=Arrays.asList(prompt,other);
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        UiElementInfo collapsed=nativeReadbackNode(prefix+"…",200,390,930,540);
        UiElementInfo expanded=nativeReadbackNode(prompt,200,390,930,2400);
        UiElementInfo wrong=nativeReadbackNode(other,200,390,930,2400);
        assertEquals(63,expanded.text.length());
        assertEquals(expanded.text,collapsed.text);
        assertEquals(expanded.text,wrong.text);
        assertFalse(MetaAiViewerControls.isCollapsedPrompt(expanded));
        assertTrue(MetaAiViewerControls.isCollapsedPrompt(collapsed));
        assertEquals(prompt.length(),MetaAiViewerControls.verifiedTextLength(expanded));
        assertSame(expanded,MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(expanded,reply),prompts,0));
        assertFalse(MetaAiViewerControls.canSeekPreviousPrompt(Arrays.asList(expanded,reply),prompts));
        assertNull(MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(wrong,reply),prompts,0));
        assertSame(collapsed,MetaAiViewerControls.collapsedCurrentCandidate(Arrays.asList(collapsed,reply),prompts,0));
        assertNull(MetaAiViewerControls.uniquePromptAnchor(Arrays.asList(collapsed,reply),Collections.singletonList(prompt),0,Integer.MAX_VALUE));
        assertFalse(MetaAiStepAutomation.nativeSubmissionEvidence(Arrays.asList(collapsed,reply),prompts,0));
        UiElementInfo sameExpanded=nativeReadbackNode(prompt.replace("Arrange exactly","Arrange\n exactly"),200,390,930,2400);
        assertSame(sameExpanded,MetaAiViewerControls.exactCurrentPromptAnchor(Arrays.asList(sameExpanded,reply),prompts,0));
    }

    @Test
    public void nativeResumeFromActualTruncatedPreviewUsesVerifiedTurnVisualDownload() throws Exception {
        String projectId="native-real-inspection-readback";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String prefix="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, on an absolutely pure flat white background.";
        String prompt=prefix+" Arrange exactly two independent illustration cells showing current scene conversation.";
        String other=prefix+" Arrange exactly two independent illustration cells showing another subject.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(prompt).put(other));
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",0).put("prompt",prompt));
        });
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        UiElementInfo expanded=nativeReadbackNode(prompt,200,390,930,2400);
        UiElementInfo collapsed=nativeReadbackNode(prefix+"…",200,390,930,550);
        UiElementInfo visualCard=new UiElementInfo("visual","MetaAiVisualImage","","","",true,false,false,true,40,790,1040,1350);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final int[] taps={0},visualCalls={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome tapAt(float x,float y,String target){
                super.tapAt(x,y,target);
                if(++taps[0]==1) {
                    assertTrue(x>950 && x<1000 && y>=390 && y<450);
                    waitForegroundResult=ActionOutcome.inspection("collapsed",verifiedMetaPkg,Arrays.asList(collapsed,reply));
                } else {
                    assertTrue(y>790 && y<1350);
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tapped",verifiedMetaPkg);
            }
            @Override public ActionOutcome findMetaAiVisualImageForVerifiedTurn(String expected,UiElementInfo anchor){
                visualCalls[0]++;
                assertEquals(prompt,expected);
                assertTrue(MetaAiViewerControls.sameCollapsedPrompt(collapsed,anchor));
                return ActionOutcome.inspection("visual current scene",verifiedMetaPkg,Collections.singletonList(visualCard));
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("expanded",driver.verifiedMetaPkg,Arrays.asList(expanded,reply));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(993L,"scene1.png","fingerprint-verified-current-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        assertEquals(StepOutcome.Type.CONTINUE,auto.execute(projectId).type);
        assertEquals(1,visualCalls[0]);
        assertEquals(2,taps[0]);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(1,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void nativeTurnBoundsKeepFirstExactResponseSeparateFromFollowingPrompt() throws Exception {
        String common="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution.";
        String expected=common+" The desired current scene is a genuine conversation.";
        String other=common+" A later unrelated scene shows a building.";
        List<String> prompts=Arrays.asList(expected,other);
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        UiElementInfo exact=nativeReadbackNode(expected,200,390,930,550);
        UiElementInfo following=nativeReadbackNode(common+"…",200,1190,930,1370);
        UiElementInfo currentCard=new UiElementInfo("first","ImageView","Generated image","","",true,false,false,true,40,575,1040,1137);
        UiElementInfo wrongCard=new UiElementInfo("second","ImageView","Generated image","","",true,false,false,true,40,1390,1040,1952);
        List<UiElementInfo> screen=Arrays.asList(exact,currentCard,following,wrongCard,reply);
        assertNull(MetaAiViewerControls.exactCurrentPromptAnchor(screen,prompts,0));
        assertSame(exact,MetaAiViewerControls.exactCurrentTurnAnchor(screen,prompts,0));
        assertEquals(1190,MetaAiViewerControls.responseBottom(screen,prompts,exact));
        assertSame(currentCard,MetaAiViewerControls.currentSceneCard(screen,prompts,0));
        assertNull(MetaAiViewerControls.currentSceneCard(Arrays.asList(exact,following,wrongCard,reply),prompts,0));
        UiElementInfo partialNext=nativeReadbackNode(common+"…",200,1790,930,2090);
        assertEquals(1790,MetaAiViewerControls.responseBottom(Arrays.asList(exact,currentCard,partialNext,reply),prompts,exact));
    }

    @Test
    public void nativeCollapseFindsSameFirstBubbleAndDownloadsOnlyItsImage() throws Exception {
        String projectId="native-current-turn-two-visible-prompts";
        ProjectRepository repo=setupTwoSceneProject(projectId,0);
        ArtifactVerifier verifier=validImageVerifier();
        String common="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution.";
        String expected=common+" The desired scene is a genuine conversation.";
        String other=common+" The following scene depicts a different subject.";
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("chatgptImagePrompts",new JSONArray().put(expected).put(other));
            art.put("metaAiPendingPromptIndex",0);
            art.put("metaAiPendingPromptText",expected);
        });
        UiElementInfo reply=new UiElementInfo("reply","EditText","","","Reply...",true,true,false,true,40,1995,1040,2230);
        UiElementInfo expanded=nativeReadbackNode(expected,200,390,930,2400);
        UiElementInfo collapsed=nativeReadbackNode(common+"…",200,390,930,550);
        UiElementInfo following=nativeReadbackNode(common+"…",200,1190,930,1370);
        UiElementInfo correctCard=new UiElementInfo("first","ImageView","Generated image","","",true,false,false,true,40,575,1040,1137);
        UiElementInfo wrongCard=new UiElementInfo("second","ImageView","Generated image","","",true,false,false,true,40,1390,1040,1952);
        List<UiElementInfo> collapsedScreen=Arrays.asList(collapsed,correctCard,following,wrongCard,reply);
        assertSame(collapsed,MetaAiViewerControls.collapsedCurrentCandidateNear(collapsedScreen,Arrays.asList(expected,other),0,expanded));
        assertSame(correctCard,MetaAiViewerControls.imageCardInTurn(collapsedScreen,Arrays.asList(expected,other),collapsed));
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer","ImageView","Generated image","","",true,false,false,true,40,500,1040,1060),
            new UiElementInfo("download","ImageButton","Download image","Download","",true,false,false,true,850,100,1040,220),
            new UiElementInfo("edit","EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2050));
        final int[] taps={0};
        RecordingMetaDriver driver=new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions(){return true;}
            @Override public ActionOutcome tapAt(float x,float y,String target){
                super.tapAt(x,y,target);
                if(++taps[0]==1) {
                    assertTrue(x>950 && x<1000 && y>=390 && y<450);
                    waitForegroundResult=ActionOutcome.inspection("collapsed first",verifiedMetaPkg,collapsedScreen);
                } else {
                    assertTrue("Must open first scene response, not second",y>575 && y<1137);
                    waitForegroundResult=ActionOutcome.inspection("viewer",verifiedMetaPkg,viewer);
                }
                return ActionOutcome.success("tapped",verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult=ActionOutcome.inspection("expanded",driver.verifiedMetaPkg,Arrays.asList(expanded,reply));
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(994L,"scene1.png","bounded-first-scene-response".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        assertEquals(StepOutcome.Type.CONTINUE,auto.execute(projectId).type);
        assertEquals(2,taps[0]);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertEquals(1,repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    private static UiElementInfo nativeQuotaNotice(int top, int bottom) {
        return new UiElementInfo("quota_title", "TextView", "", "Upgrade to create more images", "",
            false, false, false, true, 90, top, 990, bottom);
    }

    private static UiElementInfo nativeQuotaCopyRow(int top) {
        return new UiElementInfo("com.facebook.stella:id/response_toolbar_copy", "ImageButton", "Copy", "", "",
            true, false, false, true, 240, top, 330, top + 80);
    }

    private static List<UiElementInfo> nativeHistoricalQuotaScreen() {
        // Real 1080x2400 screenshot: historical quota card, two distinct response toolbars,
        // newer response body, and the enabled Reply composer below both responses.
        return new ArrayList<>(Arrays.asList(
            new UiElementInfo("com.facebook.stella:id/conversation_history_list", "RecyclerView", "", "", "",
                false, false, true, true, 0, 235, 1080, 1980),
            nativeQuotaNotice(753, 810),
            new UiElementInfo("quota_description", "TextView", "",
                "You reached your limit. Get Meta One Premium for more media with AI, or wait until 5:13 PM.", "",
                false, false, false, true, 90, 811, 756, 930),
            nativeQuotaCopyRow(1040),
            new UiElementInfo("response_text", "TextView", "",
                "Teen sawalon wali series ka dusra scene abhi pending hai.", "",
                false, false, false, true, 40, 1460, 1020, 1670),
            nativeQuotaCopyRow(1730),
            new UiElementInfo("reply", "EditText", "", "", "Reply...", true, true, false, true, 40, 1995, 1040, 2230)
        ));
    }

    @Test
    public void nativeHistoricalQuotaCardDoesNotBlockNextSceneButFreshQuotaDoes() {
        final String scene = "Scene 107 exact current landscape illustration";
        List<String> prompts = Collections.singletonList(scene);
        List<UiElementInfo> old = nativeHistoricalQuotaScreen();
        assertTrue(MetaAiSourcePolicy.isQuotaExhausted(old));
        assertFalse(MetaAiStepAutomation.quotaBlocksCurrentTurn(
            ActionOutcome.inspection("old quota with later response", "com.facebook.stella", old), prompts, 0));
        assertTrue("Other app sources must retain existing strict quota handling",
            MetaAiStepAutomation.quotaBlocksCurrentTurn(
                ActionOutcome.inspection("old screenshot", "com.whatsapp", old), prompts, 0));

        List<UiElementInfo> fresh = new ArrayList<>(old);
        fresh.add(nativeQuotaNotice(1830, 1925));
        assertTrue("A fresh quota in the latest response always blocks",
            MetaAiStepAutomation.quotaBlocksCurrentTurn(
                ActionOutcome.inspection("fresh quota", "com.facebook.stella", fresh), prompts, 0));

        List<UiElementInfo> noLaterResponse = new ArrayList<>(old);
        noLaterResponse.remove(5);
        assertTrue("Without a second response toolbar the restriction remains blocking",
            MetaAiStepAutomation.quotaBlocksCurrentTurn(
                ActionOutcome.inspection("latest quota", "com.facebook.stella", noLaterResponse), prompts, 0));
        noLaterResponse.add(new UiElementInfo("unrelated_copy", "Button", "Copy", "", "",
            true, false, false, true, 240, 1730, 330, 1810));
        assertTrue("An unrelated Copy control does not prove a later response",
            MetaAiStepAutomation.quotaBlocksCurrentTurn(
                ActionOutcome.inspection("unrelated copy", "com.facebook.stella", noLaterResponse), prompts, 0));
    }

    @Test
    public void nativeCurrentPromptBoundaryDistinguishesHistoricalQuotaDuringGeneration() throws Exception {
        String expected = "Scene 107 exact current landscape illustration";
        List<String> prompts = Collections.singletonList(expected);
        List<UiElementInfo> nodes = nativeHistoricalQuotaScreen();
        nodes.remove(5);
        nodes.remove(4);
        nodes.add(nativeReadbackNode(expected, 180, 1240, 950, 1510));
        assertFalse(MetaAiStepAutomation.quotaBlocksCurrentTurn(
            ActionOutcome.inspection("new outgoing scene below old card", "com.facebook.stella", nodes), prompts, 0));
        nodes.add(nativeQuotaNotice(1570, 1660));
        assertTrue(MetaAiStepAutomation.quotaBlocksCurrentTurn(
            ActionOutcome.inspection("current scene received quota", "com.facebook.stella", nodes), prompts, 0));
    }

    @Test
    public void nativeResumeReachesExactPromptEntryDespiteHistoryQuotaWithoutChangingVerifiedImage() throws Exception {
        String projectId = "native_history_quota_resume";
        ProjectRepository repo = setupTwoSceneProject(projectId, 1);
        ArtifactVerifier verifier = validImageVerifier();
        String before = repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").toString();
        RecordingMetaDriver driver = new RecordingMetaDriver("com.facebook.stella") {
            @Override public boolean supportsAdaptiveUiActions() { return true; }
            @Override public ActionOutcome setText(String id, String desc, String text, String input, String target) {
                super.setText(id, desc, text, input, target);
                // Stop here to assert exact entry without manufacturing a send or generation response.
                return ActionOutcome.error("TEST_STOP_AFTER_ENTRY", "fixture stops after entry", verifiedMetaPkg);
            }
        };
        driver.waitForegroundResult = ActionOutcome.inspection(
            "native history and empty Reply", "com.facebook.stella", nativeHistoricalQuotaScreen());
        MetaAiStepAutomation auto = new MetaAiStepAutomation(repo, driver, verifier, grantedController(),
            emptyScanner(), new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L);
        StepOutcome outcome = auto.execute(projectId);
        assertEquals("META_AI_PROMPT_INPUT_FAILED", outcome.waitingReason);
        assertEquals(Collections.singletonList("Scene 2 misty forest sunset 16:9"), driver.setTextValues);
        assertTrue(driver.clickedLabels.isEmpty());
        assertEquals(before, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").toString());
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).optInt("metaAiNextPromptIndex"));
    }

    private ProjectRepository setupTwoSceneProject(String projectId, int existingVerifiedCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject(
            projectId,
            "Test",
            "सीन 1: सूरज।\n\nसीन 2: जंगल।",
            "voice.mp3",
            "audio/mpeg",
            "audio".getBytes(StandardCharsets.UTF_8)
        );
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray()
                .put("Scene 1 golden sunrise 16:9")
                .put("Scene 2 misty forest sunset 16:9"));
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", new JSONArray().put("Zoom 1").put("Zoom 2"));
            art.put("chatgptAnimationPromptsVerified", true);
        });
        if (existingVerifiedCount > 0) {
            ArtifactVerifier verifier = validImageVerifier();
            ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
            byte[] scene1 = "existing-scene-1-png".getBytes(StandardCharsets.UTF_8);
            importer.importAndVerifyImages(projectId, Collections.singletonList(
                new ImageArtifactImporter.ImageImportCandidate(
                    null, "scene_1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 101L, 1_700_000_001L,
                    () -> new ByteArrayInputStream(scene1)
                )
            ));
            repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", existingVerifiedCount));
        }
        return repo;
    }

    private static ArtifactVerifier validImageVerifier() {
        return new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return PermissionStatus.FULL_GRANTED;
            }

            @Override
            public boolean requestPermission() {
                return true;
            }
        };
    }

    private static MediaScanner emptyScanner() {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_100_000_000_000L, Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };
    }

    private static MediaScanner singleFreshScanner(long mediaId, String name, byte[] bytes) {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_100_000_000_000L, Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 3L;
                return Collections.singletonList(
                    new DiscoveredImage(mediaId, null, name, "image/png", bytes.length, sec, sec,
                        sec * 1000L, false, () -> new ByteArrayInputStream(bytes))
                );
            }
        };
    }

    private static class RecordingMetaDriver implements AutomationDriver {
        final String verifiedMetaPkg;
        final List<String> launchedApps = new ArrayList<>();
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();
        final Queue<ActionOutcome> foregroundQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("TIMEOUT", "timeout", "");
        int goBackCount = 0;

        RecordingMetaDriver(String verifiedMetaPkg) {
            this.verifiedMetaPkg = verifiedMetaPkg;
        }

        @Override
        public boolean isAccessibilityRegistered() {
            return true;
        }

        @Override
        public boolean isAccessibilityConnected() {
            return true;
        }

        @Override
        public boolean launchApp(String targetAlias) {
            launchedApps.add(targetAlias);
            return true;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return foregroundQueue.isEmpty() ? waitForegroundResult : foregroundQueue.poll();
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? waitForegroundResult : inspectQueue.poll();
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(!contentDesc.isEmpty() ? contentDesc : (!text.isEmpty() ? text : viewId));
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            goBackCount++;
            return ActionOutcome.success("back", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[]{x, y});
            return ActionOutcome.success("tap", verifiedMetaPkg);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.capture("ok", verifiedMetaPkg, "");
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "meta_ai".equals(targetAlias) ? verifiedMetaPkg : "";
        }

        @Override
        public String getObservedForegroundPackage() {
            return waitForegroundResult != null ? waitForegroundResult.targetPackage : "";
        }
    }
}
