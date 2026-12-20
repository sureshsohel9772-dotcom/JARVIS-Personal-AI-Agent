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
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for Step 6 Meta AI automatic ambiguous-download recovery on Android 16:
 * - Collapsing identical SHA-256 image copies into a single logical candidate
 * - Rejecting prior scene images, screenshots, thumbnails, incomplete files, and unrelated apps
 * - Provenance-based resolution (never selecting solely by newest timestamp)
 * - Stale DOWNLOAD_IN_PROGRESS (1581s) automatic recovery with fresh baseline + preview check
 * - Bounded retry exhaustion on repeated Resume (no infinite duplicate download loops)
 * - Automatic Scene 2 -> Scene 3 -> Scene 4 -> Google Flow Step 7 continuation
 * - Live diagnostics round-trip and population
 */
public class MetaAiAmbiguousDownloadRecoveryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void multipleIdenticalSha256CopiesCollapseToOneCandidateAndCompleteScene() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_sha_collapse", 1);
        ArtifactVerifier verifier = validImageVerifier(1024, 1024);
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        byte[] scene1Bytes = "existing-scene-1-png".getBytes(StandardCharsets.UTF_8);
        byte[] scene2Bytes = "scene-2-identical-meta-ai-bytes".getBytes(StandardCharsets.UTF_8);

        MediaBaseline baseline = new MediaBaseline(
            System.currentTimeMillis() - 30_000L, Collections.singleton(101L), true, 100L,
            Collections.singleton("external_primary"),
            Collections.singletonMap("external_primary", 100L),
            Collections.emptyMap()
        );
        seedPendingDownload(repo, "proj_sha_collapse", 1, baseline, 30_000L);

        long afterSec = baseline.timestampSeconds + 5L;
        List<DiscoveredImage> candidates = Arrays.asList(
            // Duplicate of already-verified Scene 1 with a new MediaStore ID -> must be rejected by SHA-256!
            new DiscoveredImage(201L, null, "scene1_resaved.png", "image/png", scene1Bytes.length,
                afterSec, afterSec, 0L, false, () -> new ByteArrayInputStream(scene1Bytes),
                "external_primary", 105L, 105L, 1024, 1024, "Pictures/Meta AI/", false,
                "com.facebook.stella", "Meta AI"),
            // Identical copy #1 of Scene 2
            new DiscoveredImage(202L, null, "download_copy_1.png", "image/png", scene2Bytes.length,
                afterSec, afterSec, 0L, false, () -> new ByteArrayInputStream(scene2Bytes),
                "external_primary", 106L, 106L, 1024, 1024, "Download/", false,
                "", "Download"),
            // Identical copy #2 of Scene 2 (higher provenance from com.facebook.stella)
            new DiscoveredImage(203L, null, "meta_ai_scene2.png", "image/png", scene2Bytes.length,
                afterSec + 1L, afterSec + 1L, 0L, false, () -> new ByteArrayInputStream(scene2Bytes),
                "external_primary", 107L, 107L, 1024, 1024, "Pictures/Meta AI/", false,
                "com.facebook.stella", "Meta AI"),
            // Screenshot -> rejected
            new DiscoveredImage(204L, null, "Screenshot_20261220.png", "image/png", scene2Bytes.length,
                afterSec + 2L, afterSec + 2L, 0L, false, () -> new ByteArrayInputStream(scene2Bytes),
                "external_primary", 108L, 108L, 1080, 2400, "Pictures/Screenshots/", false,
                "", "Screenshots"),
            // Thumbnail -> rejected
            new DiscoveredImage(205L, null, "thumb_preview.png", "image/png", scene2Bytes.length,
                afterSec + 2L, afterSec + 2L, 0L, false, () -> new ByteArrayInputStream(scene2Bytes),
                "external_primary", 109L, 109L, 128, 128, "Pictures/.thumbnails/", false,
                "", "thumbnails")
        );

        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() { return baseline; }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline b, long timeoutMs) {
                return candidates;
            }
        };

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 600L, 100L, 10L
        );

        List<LiveDiagnostics> diags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_sha_collapse", 0, d -> diags.add(d.copy()));

        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        // Resolved directly from saved checkpoint without launching Meta AI or clicking Download again.
        assertTrue(driver.launchedApps.isEmpty());
        assertTrue(driver.clickedLabels.isEmpty());

        JSONObject saved = repo.loadWorkflowArtifacts("proj_sha_collapse");
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2, saved.getJSONArray("generatedImages").length());
        assertEquals(203L, saved.getJSONArray("generatedImages").getJSONObject(1).getLong("mediaStoreId"));
        assertFalse(saved.has("metaAiPendingDownload"));

        LiveDiagnostics finalDiag = diags.get(diags.size() - 1);
        assertEquals(3, finalDiag.downloadCandidateCount); // after MediaStore filter drops screenshot+thumbnail
        assertEquals(1, finalDiag.uniqueSha256Count);
        assertEquals(1, finalDiag.duplicateCandidateCount);
        assertTrue(finalDiag.candidateRejectionReasons.contains("PRIOR_SCENE_SHA256=1"));
        assertTrue(finalDiag.selectedCandidateEvidence.contains("IDENTICAL_SHA256_COLLAPSED"));
        assertTrue(finalDiag.selectedCandidateEvidence.contains("com.facebook.stella"));
    }

    @Test
    public void unrelatedCompetingImagesRejectedViaProvenanceWithoutPickingNewest() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_provenance", 1);
        ArtifactVerifier verifier = validImageVerifier(1024, 1024);
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        byte[] metaAiBytes = "genuine-scene-2-stella-image".getBytes(StandardCharsets.UTF_8);
        byte[] whatsappBytes = "unrelated-newer-whatsapp-photo".getBytes(StandardCharsets.UTF_8);
        byte[] cameraBytes = "unrelated-newest-camera-shot".getBytes(StandardCharsets.UTF_8);

        MediaBaseline baseline = new MediaBaseline(
            System.currentTimeMillis() - 45_000L, Collections.singleton(101L), true, 200L,
            Collections.singleton("external_primary"),
            Collections.singletonMap("external_primary", 200L),
            Collections.emptyMap()
        );
        seedPendingDownload(repo, "proj_provenance", 1, baseline, 45_000L);

        long sec = baseline.timestampSeconds + 5L;
        List<DiscoveredImage> candidates = Arrays.asList(
            // Newer WhatsApp photo -> must be rejected as unrelated!
            new DiscoveredImage(301L, null, "IMG-20261220-WA0009.jpg", "image/jpeg", whatsappBytes.length,
                sec + 100L, sec + 100L, 0L, false, () -> new ByteArrayInputStream(whatsappBytes),
                "external_primary", 210L, 210L, 1024, 1024, "Pictures/WhatsApp/WhatsApp Images/", false,
                "com.whatsapp", "WhatsApp Images"),
            // Even newer Camera photo -> must be rejected as unrelated!
            new DiscoveredImage(302L, null, "PXL_20261220_120000.jpg", "image/jpeg", cameraBytes.length,
                sec + 200L, sec + 200L, 0L, false, () -> new ByteArrayInputStream(cameraBytes),
                "external_primary", 211L, 211L, 1920, 1080, "DCIM/Camera/", false,
                "com.motorola.camera3", "Camera"),
            // Older genuine Meta AI image -> MUST be selected!
            new DiscoveredImage(303L, null, "meta_ai_scene2_real.webp", "image/webp", metaAiBytes.length,
                sec, sec, 0L, false, () -> new ByteArrayInputStream(metaAiBytes),
                "external_primary", 205L, 205L, 1024, 1024, "Pictures/Meta AI/", false,
                "com.facebook.stella", "Meta AI")
        );

        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() { return baseline; }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline b, long timeoutMs) {
                return candidates;
            }
        };

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 600L, 100L, 10L
        );

        List<LiveDiagnostics> diags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_provenance", 0, d -> diags.add(d.copy()));

        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        JSONObject saved = repo.loadWorkflowArtifacts("proj_provenance");
        assertEquals(303L, saved.getJSONArray("generatedImages").getJSONObject(1).getLong("mediaStoreId"));
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));

        LiveDiagnostics finalDiag = diags.get(diags.size() - 1);
        assertEquals(3, finalDiag.downloadCandidateCount);
        assertEquals(1, finalDiag.uniqueSha256Count);
        assertTrue(finalDiag.candidateRejectionReasons.contains("UNRELATED_MEDIA_SOURCE=2"));
        assertTrue(finalDiag.selectedCandidateEvidence.contains("id=303"));
        assertTrue(finalDiag.selectedCandidateEvidence.contains("com.facebook.stella"));
    }

    @Test
    public void stale1581sAmbiguousCheckpointAutoRecoversWithFreshBaselineAndCompletesAll4ScenesToFlow() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_1581s_recover", 1);
        ArtifactVerifier verifier = validImageVerifier(1280, 720);
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        // Reproduce exact real-device Moto G96 5G failure: Scene 1 verified (1/4), Scene 2 stuck
        // in DOWNLOAD_IN_PROGRESS for 1581 seconds with ambiguous competing images on the old baseline.
        long nowMs = System.currentTimeMillis();
        long staleMs = nowMs - 1_581_000L;
        MediaBaseline staleBaseline = new MediaBaseline(
            staleMs, Collections.singleton(101L), true, 500L,
            Collections.singleton("external_primary"),
            Collections.singletonMap("external_primary", 500L),
            Collections.emptyMap()
        );
        seedPendingDownload(repo, "proj_1581s_recover", 1, staleBaseline, 1_581_000L);
        repo.updateWorkflowArtifacts("proj_1581s_recover", art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", "Prompt Scene 2 misty forest trail 16:9");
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
        List<UiElementInfo> viewerForNext = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("new_chat_btn", "Button", "New chat", "New chat", "", true, false, false, true, 40, 100, 280, 180)
        );

        // Scene 2 recovery: reopen Meta AI -> viewer ready -> click Download once -> post-click confirm
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));

        // Scene 3: viewer -> New chat -> composer -> send -> viewerReady -> post-click
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerForNext));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));

        // Scene 4: viewer -> New chat -> composer -> send -> viewerReady -> post-click
        driver.foregroundQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerForNext));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady));

        byte[] unknownA = "competing-unknown-image-A".getBytes(StandardCharsets.UTF_8);
        byte[] unknownB = "competing-unknown-image-B".getBytes(StandardCharsets.UTF_8);
        AtomicInteger baselineCaptures = new AtomicInteger(0);
        AtomicInteger scanCount = new AtomicInteger(0);
        MediaScanner scanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                int cap = baselineCaptures.incrementAndGet();
                long gen = 600L + (cap * 10L);
                return new MediaBaseline(
                    System.currentTimeMillis() + (cap * 5_000L),
                    Collections.singleton(101L), true, gen,
                    Collections.singleton("external_primary"),
                    Collections.singletonMap("external_primary", gen),
                    Collections.emptyMap()
                );
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline b, long timeoutMs) {
                int s = scanCount.incrementAndGet();
                if (s == 1) {
                    // Old stale 1581s baseline returns two distinct unknown images (one newer) -> MUST NOT pick newest!
                    assertEquals(500L, b.generation);
                    long sec = b.timestampSeconds + 60L;
                    return Arrays.asList(
                        new DiscoveredImage(401L, null, "unknown_older.jpg", "image/jpeg", unknownA.length,
                            sec, sec, 0L, false, () -> new ByteArrayInputStream(unknownA),
                            "external_primary", 510L, 510L, 1280, 720, "Download/", false, "", "Download"),
                        new DiscoveredImage(402L, null, "unknown_newer.jpg", "image/jpeg", unknownB.length,
                            sec + 900L, sec + 900L, 0L, false, () -> new ByteArrayInputStream(unknownB),
                            "external_primary", 515L, 515L, 1280, 720, "Download/", false, "", "Download")
                    );
                }
                // Fresh baselines isolate only the newly downloaded scene image!
                assertTrue("Expected fresh baseline generation > 500, got " + b.generation, b.generation > 500L);
                int id = 500 + s;
                long sec = b.timestampSeconds + 2L;
                byte[] bytes = ("fresh-verified-scene-scan-" + s).getBytes(StandardCharsets.UTF_8);
                return Collections.singletonList(
                    new DiscoveredImage(id, null, "meta_ai_fresh_" + s + ".webp", "image/webp", bytes.length,
                        sec, sec, 0L, false, () -> new ByteArrayInputStream(bytes),
                        "external_primary", b.generation + 1L, b.generation + 1L, 1280, 720, "Pictures/Meta AI/", false,
                        "com.facebook.stella", "Meta AI")
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 1200L, 100L, 10L
        );

        List<LiveDiagnostics> capturedDiags = Collections.synchronizedList(new ArrayList<>());
        File storeDir = tempFolder.newFolder("stale_1581s_store");
        TaskStateStore store = new TaskStateStore(storeDir);
        CountDownLatch reachedFlow = new CountDownLatch(1);
        final TaskEngine[] holder = new TaskEngine[1];
        StepExecutor executor = (task, step) -> {
            ProductionStepType type = ProductionStepType.valueOf(step.stepKey);
            if (type == ProductionStepType.META_AI_IMAGE_GENERATION) {
                return metaAi.execute(task.projectId, Math.max(task.retryCount, step.attempts), d -> {
                    capturedDiags.add(d.copy());
                    holder[0].updateActiveTaskDiagnostics(task.projectId, d);
                });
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
            engine.enqueueYouTubeProductionTask("proj_1581s_recover");
            assertTrue("Expected automatic recovery and continuation to Google Flow Step 7",
                reachedFlow.await(8, TimeUnit.SECONDS));

            // Scene 1 preserved; Scene 2 recovered without resubmitting prompt; Scenes 3 & 4 generated.
            assertFalse(driver.setTextValues.contains("Prompt Scene 1 golden sunrise 16:9"));
            assertFalse(driver.setTextValues.contains("Prompt Scene 2 misty forest trail 16:9"));
            assertTrue(driver.setTextValues.contains("Prompt Scene 3 mountain waterfall 16:9"));
            assertTrue(driver.setTextValues.contains("Prompt Scene 4 meditating monk dusk 16:9"));
            assertEquals(3, baselineCaptures.get()); // fresh baselines for Scene 2 recovery, Scene 3, Scene 4

            JSONObject saved = repo.loadWorkflowArtifacts("proj_1581s_recover");
            assertEquals(4, saved.getJSONArray("generatedImages").length());
            assertEquals(4, saved.getInt("metaAiNextPromptIndex"));
            assertFalse(saved.has("metaAiPendingDownload"));
            assertFalse(saved.has("metaAiAmbiguityRecoveryCount"));

            // Original script & voice-over untouched
            assertTrue(repo.verifyProjectAudio("proj_1581s_recover").verified);

            // Verify requested diagnostics were emitted during recovery
            boolean sawStaleAge = false;
            boolean sawAutoRecovery = false;
            boolean sawFreshBaseline = false;
            boolean sawDownloadRetry = false;
            boolean sawSelectedEvidence = false;
            for (LiveDiagnostics d : capturedDiags) {
                if (d.checkpointAgeMs >= 1_580_000L) sawStaleAge = true;
                if (d.ambiguityRecoveryStatus.contains("AUTO_RECOVERY_STARTED")) sawAutoRecovery = true;
                if (d.freshBaselineStatus.contains("FRESH_BASELINE_CAPTURED")) sawFreshBaseline = true;
                if (d.downloadRetryCount >= 1) sawDownloadRetry = true;
                if (d.selectedCandidateEvidence.contains("UNIQUE_VERIFIED_CANDIDATE")) sawSelectedEvidence = true;
            }
            assertTrue("Expected checkpoint age >= 1580s", sawStaleAge);
            assertTrue("Expected AUTO_RECOVERY_STARTED status", sawAutoRecovery);
            assertTrue("Expected FRESH_BASELINE_CAPTURED status", sawFreshBaseline);
            assertTrue("Expected downloadRetryCount >= 1", sawDownloadRetry);
            assertTrue("Expected selectedCandidateEvidence", sawSelectedEvidence);
        } finally {
            engine.shutdown();
        }
    }

    @Test
    public void repeatedResumeWithPersistentAmbiguityRespectsBoundedRetriesAndNeverLoops() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_bounded_ambiguity", 1);
        ArtifactVerifier verifier = validImageVerifier(1024, 1024);
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        MediaBaseline staleBaseline = new MediaBaseline(
            System.currentTimeMillis() - 1_581_000L, Collections.singleton(101L), true, 10L,
            Collections.singleton("external_primary"),
            Collections.singletonMap("external_primary", 10L),
            Collections.emptyMap()
        );
        seedPendingDownload(repo, "proj_bounded_ambiguity", 1, staleBaseline, 1_581_000L);

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> viewerReady = Arrays.asList(
            new UiElementInfo("viewer_img", "ImageView", "Generated image", "", "", true, false, false, true, 40, 220, 1040, 1220),
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", viewerReady);

        byte[] tieA = "persistent-tie-image-A".getBytes(StandardCharsets.UTF_8);
        byte[] tieB = "persistent-tie-image-B".getBytes(StandardCharsets.UTF_8);
        AtomicInteger baselineCount = new AtomicInteger(0);
        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                int c = baselineCount.incrementAndGet();
                long g = 20L + c;
                return new MediaBaseline(System.currentTimeMillis(), Collections.singleton(101L), true, g,
                    Collections.singleton("external_primary"),
                    Collections.singletonMap("external_primary", g),
                    Collections.emptyMap());
            }

            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline b, long timeoutMs) {
                long sec = b.timestampSeconds + 2L;
                return Arrays.asList(
                    new DiscoveredImage(601L, null, "tie_a.png", "image/png", tieA.length,
                        sec, sec, 0L, false, () -> new ByteArrayInputStream(tieA),
                        "external_primary", b.generation + 1L, b.generation + 1L, 1024, 1024, "Download/", false, "", "Download"),
                    new DiscoveredImage(602L, null, "tie_b.png", "image/png", tieB.length,
                        sec + 5L, sec + 5L, 0L, false, () -> new ByteArrayInputStream(tieB),
                        "external_primary", b.generation + 2L, b.generation + 2L, 1024, 1024, "Download/", false, "", "Download")
                );
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer,
            100L, 600L, 100L, 10L
        );

        // Resume #1: recovers from stale checkpoint, captures fresh baseline #1 (and #2 bounded inside loop), then exhausts!
        List<LiveDiagnostics> diags1 = new ArrayList<>();
        StepOutcome out1 = metaAi.execute("proj_bounded_ambiguity", 0, d -> diags1.add(d.copy()));
        assertEquals(StepOutcome.Type.WAITING_USER, out1.type);
        assertEquals("META_AI_AMBIGUOUS_DOWNLOAD", out1.waitingReason);
        int clicksAfterFirst = driver.clickedLabels.size();
        assertEquals(MetaAiStepAutomation.MAX_AMBIGUITY_RECOVERY_ATTEMPTS, clicksAfterFirst);
        assertTrue(diags1.get(diags1.size() - 1).ambiguityRecoveryStatus.contains("EXHAUSTED_MANUAL_IMPORT_REQUIRED"));

        // Resume #2 (repeated Resume): must NOT click Download again or loop infinitely!
        List<LiveDiagnostics> diags2 = new ArrayList<>();
        StepOutcome out2 = metaAi.execute("proj_bounded_ambiguity", 1, d -> diags2.add(d.copy()));
        assertEquals(StepOutcome.Type.WAITING_USER, out2.type);
        assertEquals("META_AI_AMBIGUOUS_DOWNLOAD", out2.waitingReason);
        assertEquals("Repeated Resume must not click Download again after exhaustion",
            clicksAfterFirst, driver.clickedLabels.size());
        assertTrue(diags2.get(diags2.size() - 1).ambiguityRecoveryStatus.contains("EXHAUSTED_MANUAL_IMPORT_REQUIRED"));

        // Scene 1 remains safely preserved.
        assertEquals(1, repo.loadWorkflowArtifacts("proj_bounded_ambiguity").getJSONArray("generatedImages").length());
    }

    @Test
    public void mediaStoreProvenanceAndThumbnailIncompleteRejectionWork() {
        DiscoveredImage screenshot = new DiscoveredImage(1L, null, "IMG_1.png", "image/png", 50_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1080, 2400, "DCIM/Screenshots/", false, "", "Screenshots");
        assertEquals("SCREENSHOT", MediaStoreImageScanner.rejectionReasonForEntry(screenshot));

        DiscoveredImage thumbByDim = new DiscoveredImage(2L, null, "preview.jpg", "image/jpeg", 4_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 160, 120, "Pictures/", false, "", "Pictures");
        assertEquals("THUMBNAIL", MediaStoreImageScanner.rejectionReasonForEntry(thumbByDim));

        DiscoveredImage thumbByPath = new DiscoveredImage(3L, null, "cached.jpg", "image/jpeg", 4_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1024, 1024, "Pictures/.thumbnails/", false, "", "thumbnails");
        assertEquals("THUMBNAIL", MediaStoreImageScanner.rejectionReasonForEntry(thumbByPath));

        DiscoveredImage incomplete = new DiscoveredImage(4L, null, ".pending-123-meta.webp", "image/webp", 4_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1024, 1024, "Download/", false, "", "Download");
        assertEquals("INCOMPLETE_FILE", MediaStoreImageScanner.rejectionReasonForEntry(incomplete));

        DiscoveredImage crdownload = new DiscoveredImage(5L, null, "meta.png.crdownload", "", 4_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 0, 0, "Download/", false, "", "Download");
        assertEquals("INCOMPLETE_FILE", MediaStoreImageScanner.rejectionReasonForEntry(crdownload));

        DiscoveredImage metaOwner = new DiscoveredImage(6L, null, "abc.webp", "image/webp", 50_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1024, 1024, "Pictures/", false,
            "com.facebook.stella", "Pictures");
        assertTrue(MediaStoreImageScanner.isMetaAiOwnerPackageMatch(metaOwner, "com.facebook.stella"));
        assertFalse(MediaStoreImageScanner.isClearlyUnrelatedMedia(metaOwner, "com.facebook.stella"));

        DiscoveredImage metaFolder = new DiscoveredImage(7L, null, "img_01.jpg", "image/jpeg", 50_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1024, 1024, "Pictures/Meta AI/", false,
            "", "Meta AI");
        assertTrue(MediaStoreImageScanner.isMetaAiFolderOrNameMatch(metaFolder));

        DiscoveredImage wa = new DiscoveredImage(8L, null, "IMG-20261220-WA0001.jpg", "image/jpeg", 50_000L,
            100L, 100L, 0L, false, null, "external_primary", 1L, 1L, 1024, 1024, "Pictures/WhatsApp/", false,
            "com.whatsapp", "WhatsApp Images");
        assertTrue(MediaStoreImageScanner.isClearlyUnrelatedMedia(wa, "com.facebook.stella"));
    }

    @Test
    public void ambiguityRecoveryLiveDiagnosticsRoundTripThroughJsonAndCopy() {
        LiveDiagnostics d = new LiveDiagnostics();
        d.checkpointAgeMs = 1_581_000L;
        d.downloadCandidateCount = 5;
        d.uniqueSha256Count = 2;
        d.duplicateCandidateCount = 2;
        d.candidateRejectionReasons = "PRIOR_SCENE_SHA256=1, UNRELATED_MEDIA_SOURCE=1";
        d.ambiguityRecoveryStatus = "AUTO_RECOVERY_STARTED(attempt=1/2)";
        d.freshBaselineStatus = "FRESH_BASELINE_CAPTURED(ts=1750000100s,gen=520,ids=14)";
        d.downloadRetryCount = 1;
        d.selectedCandidateEvidence = "UNIQUE_OWNER_PACKAGE | id=303 vol=external_primary";

        LiveDiagnostics copy = d.copy();
        LiveDiagnostics roundTrip = LiveDiagnostics.fromJson(copy.toJson());
        assertEquals(1_581_000L, roundTrip.checkpointAgeMs);
        assertEquals(5, roundTrip.downloadCandidateCount);
        assertEquals(2, roundTrip.uniqueSha256Count);
        assertEquals(2, roundTrip.duplicateCandidateCount);
        assertEquals("PRIOR_SCENE_SHA256=1, UNRELATED_MEDIA_SOURCE=1", roundTrip.candidateRejectionReasons);
        assertEquals("AUTO_RECOVERY_STARTED(attempt=1/2)", roundTrip.ambiguityRecoveryStatus);
        assertEquals("FRESH_BASELINE_CAPTURED(ts=1750000100s,gen=520,ids=14)", roundTrip.freshBaselineStatus);
        assertEquals(1, roundTrip.downloadRetryCount);
        assertEquals("UNIQUE_OWNER_PACKAGE | id=303 vol=external_primary", roundTrip.selectedCandidateEvidence);
    }

    private void seedPendingDownload(
        ProjectRepository repo,
        String projectId,
        int sceneIndex,
        MediaBaseline baseline,
        long ageMs
    ) {
        repo.updateWorkflowArtifacts(projectId, art -> {
            JSONObject cp = new JSONObject();
            cp.put("sceneIndex", sceneIndex);
            cp.put("sceneNumber", sceneIndex + 1);
            cp.put("baseline", baseline.toJson());
            cp.put("createdAtMs", System.currentTimeMillis() - ageMs);
            art.put("metaAiPendingDownload", cp);
            art.put("metaAiScenes", new JSONArray().put(new JSONObject()
                .put("sceneNumber", sceneIndex + 1)
                .put("checkpoint", MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_IN_PROGRESS)));
        });
    }

    private ProjectRepository setupFourSceneProject(String projectId, int existingVerifiedCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject(
            projectId,
            "4-Scene Ambiguity Test",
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
            ArtifactVerifier verifier = validImageVerifier(1024, 1024);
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

    private static ArtifactVerifier validImageVerifier(int width, int height) {
        return new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, width, height, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return true; }
        };
    }

    private static final class RecordingDriver implements AutomationDriver {
        final String verifiedMetaPkg;
        final List<String> launchedApps = new ArrayList<>();
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final Queue<ActionOutcome> foregroundQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("TIMEOUT", "timeout", "");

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
            return ActionOutcome.success("back", verifiedMetaPkg);
        }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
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
    }
}
