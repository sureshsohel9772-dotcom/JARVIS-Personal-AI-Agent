package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.NotificationSignal;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.FilterOutcome;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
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
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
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
 * Regression suite covering the real-device Meta AI recovery fixes:
 * - Foreground package verification & expanded LiveDiagnostics serialization
 * - Stale DOWNLOAD_IN_PROGRESS recovery when initial MediaStore rescan misses
 * - Empty "Ask Meta AI" composer recovery for both stale download & stale submitted checkpoints
 * - Accidental ShareSheet false-click detection + dismissal + fallback retry
 * - Android 16 MediaStore filter (>120s age, DATE_MODIFIED, ms normalization, MediaScanSummary)
 * - Automatic Scene 2->3->4 completion and transition to Google Flow without data loss
 */
public class MetaAiDownloadRecoveryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void staleDownloadInProgressRecoversViaViewerRetryAndCompletesRemainingScenesToFlow() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_stale_dl_recover", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        // Seed stale DOWNLOAD_IN_PROGRESS from 40 seconds ago for Scene 2.
        MediaBaseline staleBaseline = new MediaBaseline(System.currentTimeMillis() - 40_000L, Collections.singleton(101L));
        repo.updateWorkflowArtifacts("proj_stale_dl_recover", art -> {
            JSONObject checkpoint = new JSONObject();
            checkpoint.put("sceneIndex", 1);
            checkpoint.put("sceneNumber", 2);
            checkpoint.put("baseline", staleBaseline.toJson());
            checkpoint.put("createdAtMs", System.currentTimeMillis() - 40_000L);
            art.put("metaAiPendingDownload", checkpoint);
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", "Prompt Scene 2 misty forest trail 16:9");
            art.put("metaAiScenes", new JSONArray().put(new JSONObject()
                .put("sceneNumber", 2)
                .put("checkpoint", MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_IN_PROGRESS)));
        });

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        List<UiElementInfo> viewerReady = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );
        List<UiElementInfo> sceneViewerForNext = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("new_chat_btn", "Button", "New chat", "New chat", "", true, false, false, true, 40, 100, 280, 180)
        );

        // Scene 2 recovery: foreground -> viewerReady -> click Download -> postClick verify -> Scene 2 saved!
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady)); // post-click confirm

        // Scene 3: foreground viewer -> New chat -> composer -> send check -> viewerReady -> post-click
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", sceneViewerForNext));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));

        // Scene 4: foreground viewer -> New chat -> composer -> send check -> viewerReady -> post-click
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", sceneViewerForNext));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));

        // Initial stale scan misses (returns empty); subsequent scans after fresh click succeed!
        AtomicInteger scanCount = new AtomicInteger(0);
        AtomicInteger idCounter = new AtomicInteger(200);
        MediaScanner recoveryScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_000_000_000_000L + idCounter.get(), Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                int call = scanCount.incrementAndGet();
                if (call == 1) {
                    return Collections.emptyList();
                }
                int id = idCounter.incrementAndGet();
                byte[] png = ("recovered-scene-" + call + "-bytes").getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(
                    new DiscoveredImage(id, null, "meta_ai_" + id + ".png", "image/png", png.length,
                        sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(png))
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), recoveryScanner, importer,
            100L, 1200L, 100L, 10L
        );

        File storeDir = tempFolder.newFolder("stale_dl_store");
        TaskStateStore store = new TaskStateStore(storeDir);
        CountDownLatch reachedFlow = new CountDownLatch(1);
        final TaskEngine[] holder = new TaskEngine[1];
        StepExecutor executor = (task, step) -> {
            ProductionStepType type = ProductionStepType.valueOf(step.stepKey);
            if (type == ProductionStepType.META_AI_IMAGE_GENERATION) {
                return metaAi.execute(task.projectId, Math.max(task.retryCount, step.attempts),
                    d -> holder[0].updateActiveTaskDiagnostics(task.projectId, d));
            }
            if (type == ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION) {
                reachedFlow.countDown();
                return StepOutcome.waitingUser("Ready for Flow", "READY_FOR_FLOW", "Run Flow");
            }
            return StepOutcome.completed("ok");
        };

        TaskEngine engine = new TaskEngine(store, executor, 5L);
        holder[0] = engine;
        try {
            engine.enqueueYouTubeProductionTask("proj_stale_dl_recover");
            assertTrue("Expected automatic transition to Google Flow after recovering Scene 2..4",
                reachedFlow.await(8, TimeUnit.SECONDS));

            // Scene 1 prompt was never resubmitted; Scene 2 was already generated so only 3 & 4 typed.
            assertFalse(driver.setTextValues.contains("Prompt Scene 1 golden sunrise 16:9"));
            assertTrue(driver.setTextValues.contains("Prompt Scene 3 mountain waterfall 16:9"));
            assertTrue(driver.setTextValues.contains("Prompt Scene 4 meditating monk dusk 16:9"));

            JSONObject savedArt = repo.loadWorkflowArtifacts("proj_stale_dl_recover");
            assertEquals(4, savedArt.getJSONArray("generatedImages").length());
            assertEquals(4, savedArt.getInt("metaAiNextPromptIndex"));
            assertFalse(savedArt.has("metaAiPendingDownload"));

            // Original script & voice-over audio remain intact
            assertTrue(repo.verifyProjectAudio("proj_stale_dl_recover").verified);
        } finally {
            engine.shutdown();
        }
    }

    @Test
    public void emptyComposerWithKeyboardRecoversFromStaleCheckpointsAndResubmitsPendingScenePrompt() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_empty_composer", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        // Stale DOWNLOAD_IN_PROGRESS + PROMPT_SUBMITTED while user's screen is actually an empty "Ask Meta AI" composer.
        MediaBaseline staleBaseline = new MediaBaseline(System.currentTimeMillis() - 90_000L, Collections.singleton(101L));
        repo.updateWorkflowArtifacts("proj_empty_composer", art -> {
            JSONObject checkpoint = new JSONObject();
            checkpoint.put("sceneIndex", 1);
            checkpoint.put("sceneNumber", 2);
            checkpoint.put("baseline", staleBaseline.toJson());
            checkpoint.put("createdAtMs", System.currentTimeMillis() - 90_000L);
            art.put("metaAiPendingDownload", checkpoint);
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", "Prompt Scene 2 misty forest trail 16:9");
        });

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> emptyComposer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1100, 900, 1220),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1100, 1040, 1220)
        );
        List<UiElementInfo> downloadReady = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", emptyComposer);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", emptyComposer)); // post-setText send check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady)); // after generation
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", downloadReady)); // post-click confirm

        AtomicInteger scanCount = new AtomicInteger(0);
        byte[] scene2Bytes = "empty-composer-recovered-scene-2".getBytes(StandardCharsets.UTF_8);
        MediaScanner scanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(System.currentTimeMillis(), Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                if (scanCount.incrementAndGet() == 1) {
                    return Collections.emptyList(); // stale checkpoint scan finds nothing
                }
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(
                    new DiscoveredImage(702L, null, "scene2.png", "image/png", scene2Bytes.length,
                        sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(scene2Bytes))
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 1200L, 100L, 10L
        );

        List<LiveDiagnostics> diags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_empty_composer", 1, d -> diags.add(d.copy()));

        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals(Collections.singletonList("Prompt Scene 2 misty forest trail 16:9"), driver.setTextValues);
        assertTrue(driver.clickedLabels.contains("Send"));
        assertTrue(driver.clickedLabels.contains("Download"));
        JSONObject saved = repo.loadWorkflowArtifacts("proj_empty_composer");
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2, saved.getJSONArray("generatedImages").length());
        assertFalse(saved.has("metaAiPendingDownload"));

        LiveDiagnostics lastDiag = diags.get(diags.size() - 1);
        assertEquals("com.facebook.stella", lastDiag.resolvedTargetPackage);
        assertEquals("com.facebook.stella", lastDiag.actualForegroundApp);
        assertEquals("Download image", lastDiag.clickedButtonLabel);
        assertEquals("dl_btn", lastDiag.clickedResourceId);
        assertEquals("(810, 170)", lastDiag.clickCoordinates);
        assertFalse(lastDiag.mediaStoreQuerySummary.isEmpty());
    }

    @Test
    public void accidentalShareSheetDownloadClickIsDetectedDismissedAndRetriedWithOverflowSave() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_false_share", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("composer_input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1700, 900, 1820),
            new UiElementInfo("composer_send", "ImageButton", "Send", "", "", true, false, false, true, 920, 1700, 1040, 1820)
        );
        // Viewer has ONLY Share icon visible initially (no labeled Download), triggering Share-neighbor tap.
        List<UiElementInfo> viewerShareOnly = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("share_btn", "ImageButton", "Share", "", "", true, false, false, true, 840, 120, 940, 220)
        );
        // Post-tap reveals accidental Android ShareSheet!
        List<UiElementInfo> shareSheetOverlay = Arrays.asList(
            new UiElementInfo("android:id/chooser_header", "TextView", "", "Sharing image", "", false, false, false, true),
            new UiElementInfo("copy_link", "Button", "Copy link", "Copy link", "", true, false, false, true)
        );
        // After goBack, viewer exposes "More options" -> "Save image" + toast notification confirmation.
        List<UiElementInfo> viewerWithMore = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("share_btn", "ImageButton", "Share", "", "", true, false, false, true, 840, 120, 940, 220),
            new UiElementInfo("more_btn", "ImageButton", "More options", "", "", true, false, false, true, 950, 120, 1040, 220)
        );
        List<UiElementInfo> overflowMenu = Arrays.asList(
            new UiElementInfo("save_img_item", "TextView", "", "Save image", "", true, false, false, true, 640, 220, 1020, 320),
            new UiElementInfo("share_item", "TextView", "", "Share", "", true, false, false, true, 640, 320, 1020, 420)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", composer);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer)); // send check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerShareOnly)); // Strategy 3 ShareNeighbor tap
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "android", shareSheetOverlay)); // postClick catches ShareSheet!
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerWithMore)); // clicks More options
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", overflowMenu)); // clicks Save image
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerWithMore)); // postClick ok
        driver.recentNotification = new NotificationSignal("com.facebook.stella", "DOWNLOAD_SAVED", System.currentTimeMillis());

        byte[] scene2Bytes = "overflow-recovered-after-sharesheet".getBytes(StandardCharsets.UTF_8);
        MediaScanner scanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(System.currentTimeMillis(), Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 1L;
                return Collections.singletonList(
                    new DiscoveredImage(802L, null, "saved.png", "image/png", scene2Bytes.length,
                        sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(scene2Bytes))
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 1200L, 100L, 10L
        );

        List<LiveDiagnostics> diags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_false_share", 0, d -> diags.add(d.copy()));
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals(1, driver.goBackCount);
        assertTrue(driver.clickedLabels.contains("More options"));
        assertTrue(driver.clickedLabels.contains("Save image"));
        assertEquals(2, repo.loadWorkflowArtifacts("proj_false_share").getJSONArray("generatedImages").length());

        LiveDiagnostics finalDiag = diags.get(diags.size() - 1);
        assertEquals("NOTIFICATION_DOWNLOAD_SAVED", finalDiag.downloadConfirmation);
        assertEquals("Save image", finalDiag.clickedButtonLabel);
    }

    @Test
    public void android16MediaStoreFilterAcceptsDelayedModifiedAndNormalizedTimestampsWithSummary() {
        Set<Long> existing = new HashSet<>(Arrays.asList(10L, 20L));
        long baselineMs = 1_750_000_000_000L; // 1_750_000_000 sec
        MediaBaseline baseline = new MediaBaseline(baselineMs, existing, true);

        List<DiscoveredImage> rows = Arrays.asList(
            // Downloaded 600s later after Pause/Resume (previously rejected by broken +120s cutoff!)
            new DiscoveredImage(31L, null, "delayed_10min.webp", "image/webp", 4096L,
                1_750_000_600L, 1_750_000_600L, 0L, false),
            // Written in-place updating DATE_MODIFIED while DATE_ADDED slightly before baseline
            new DiscoveredImage(32L, null, "modified_in_downloads.jpg", "image/jpeg", 2048L,
                1_749_999_990L, 1_750_000_015L, 0L, false),
            // OEM returning milliseconds in dateAddedSec column
            new DiscoveredImage(33L, null, "oem_ms_ts.png", "", 1024L,
                1_750_000_050_000L, 1_750_000_050_000L, 0L, false),
            // Pre-existing ID must still be rejected
            new DiscoveredImage(10L, null, "old_id.png", "image/png", 2048L,
                1_750_000_050L, 1_750_000_050L, 0L, false),
            // Non-image MIME must be rejected
            new DiscoveredImage(34L, null, "temp_doc.pdf", "application/pdf", 2048L,
                1_750_000_050L, 1_750_000_050L, 0L, false),
            // Pending & empty & screenshot must be rejected
            new DiscoveredImage(35L, null, "pending.png", "image/png", 2048L,
                1_750_000_050L, 1_750_000_050L, 0L, true),
            new DiscoveredImage(36L, null, "zero.png", "image/png", 0L,
                1_750_000_050L, 1_750_000_050L, 0L, false),
            new DiscoveredImage(37L, null, "Screenshot_2026.png", "image/png", 5000L,
                1_750_000_050L, 1_750_000_050L, 0L, false)
        );

        FilterOutcome outcome = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
            rows, baseline, "Images,Downloads,Files");
        assertEquals(3, outcome.accepted.size());
        assertEquals(31L, outcome.accepted.get(0).mediaStoreId);
        assertEquals(32L, outcome.accepted.get(1).mediaStoreId);
        assertEquals(33L, outcome.accepted.get(2).mediaStoreId);
        assertEquals(8, outcome.summary.rawCandidates);
        assertEquals(3, outcome.summary.acceptedCount);
        assertEquals(1, outcome.summary.rejectedExistingId);
        assertEquals(1, outcome.summary.rejectedPending);
        assertEquals(1, outcome.summary.rejectedEmptySize);
        assertEquals(2, outcome.summary.rejectedScreenshotOrNonImage);
        assertTrue(outcome.summary.toSummaryString().contains("Images,Downloads,Files"));
    }

    @Test
    public void expandedLiveDiagnosticsJsonAndSafeNotificationTokensWork() {
        LiveDiagnostics d = new LiveDiagnostics();
        d.currentScene = 2;
        d.totalScenes = 4;
        d.expectedTargetApp = "meta_ai";
        d.resolvedTargetPackage = "com.facebook.stella";
        d.actualForegroundApp = "com.facebook.stella";
        d.clickedButtonLabel = "Download image";
        d.clickedResourceId = "com.facebook.stella:id/dl";
        d.clickCoordinates = "(800, 180)";
        d.downloadConfirmation = "NOTIFICATION_DOWNLOAD_SAVED";
        d.mediaStoreQuerySummary = "collections=[Images,Downloads,Files], raw=2, accepted=1";
        d.checkpointAgeMs = 12345L;

        LiveDiagnostics roundTrip = LiveDiagnostics.fromJson(d.toJson());
        assertEquals("com.facebook.stella", roundTrip.resolvedTargetPackage);
        assertEquals("Download image", roundTrip.clickedButtonLabel);
        assertEquals("com.facebook.stella:id/dl", roundTrip.clickedResourceId);
        assertEquals("(800, 180)", roundTrip.clickCoordinates);
        assertEquals("NOTIFICATION_DOWNLOAD_SAVED", roundTrip.downloadConfirmation);
        assertEquals("collections=[Images,Downloads,Files], raw=2, accepted=1", roundTrip.mediaStoreQuerySummary);
        assertEquals(12345L, roundTrip.checkpointAgeMs);

        assertEquals("DOWNLOAD_SAVED",
            JarvisAccessibilityService.extractSafeDownloadNotificationToken("image saved to gallery"));
        assertEquals("DOWNLOAD_STARTED",
            JarvisAccessibilityService.extractSafeDownloadNotificationToken("downloading file..."));
        assertEquals("",
            JarvisAccessibilityService.extractSafeDownloadNotificationToken("unread message from friend"));
    }

    private ProjectRepository setupFourSceneProject(String projectId, int existingVerifiedCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject(
            projectId,
            "4-Scene Test",
            "सीन 1।\n\nसीन 2।\n\nसीन 3।\n\nसीन 4।",
            "voice.mp3",
            "audio/mpeg",
            "real-voice-over-bytes".getBytes(StandardCharsets.UTF_8)
        );
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", new JSONArray()
                .put("Prompt Scene 1 golden sunrise 16:9")
                .put("Prompt Scene 2 misty forest trail 16:9")
                .put("Prompt Scene 3 mountain waterfall 16:9")
                .put("Prompt Scene 4 meditating monk dusk 16:9"));
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", new JSONArray()
                .put("Zoom 1").put("Zoom 2").put("Zoom 3").put("Zoom 4"));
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

    private static final class RecordingDriver implements AutomationDriver {
        final String verifiedMetaPkg;
        final List<String> launchedApps = new ArrayList<>();
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();
        final Queue<ActionOutcome> foregroundQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("TIMEOUT", "timeout", "");
        NotificationSignal recentNotification;
        int goBackCount = 0;

        RecordingDriver(String verifiedMetaPkg) {
            this.verifiedMetaPkg = verifiedMetaPkg;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) {
            launchedApps.add(targetAlias);
            return true;
        }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }

        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return foregroundQueue.isEmpty() ? waitForegroundResult : foregroundQueue.poll();
        }

        @Override public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? waitForegroundResult : inspectQueue.poll();
        }

        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(!text.isEmpty() ? text : (!contentDesc.isEmpty() ? contentDesc : viewId));
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", verifiedMetaPkg);
        }

        @Override public ActionOutcome goBack(String targetAlias) {
            goBackCount++;
            return ActionOutcome.success("back", verifiedMetaPkg);
        }

        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[]{x, y});
            return ActionOutcome.success("tap", verifiedMetaPkg);
        }

        @Override public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.capture("ok", verifiedMetaPkg, "");
        }

        @Override public String getVerifiedPackage(String targetAlias) {
            return "meta_ai".equals(targetAlias) ? verifiedMetaPkg : "";
        }

        @Override public String getObservedForegroundPackage() {
            return waitForegroundResult != null ? waitForegroundResult.targetPackage : "";
        }

        @Override public NotificationSignal getRecentTargetNotification(String targetAlias, long maxAgeMs) {
            return recentNotification;
        }
    }
}
