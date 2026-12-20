package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ImageArtifactImporter.ImageImportCandidate;
import com.jarvis.ai.ImageArtifactImporter.ImportBatchResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.FilterOutcome;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanSummary;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.MediaStoreImageScanner.RowSignature;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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

/**
 * Regression tests for Android 16 (Moto G96 5G) Step 6 Meta AI download detection:
 * - Stale embedded timestamps rescued by API 30+ GENERATION_ADDED / GENERATION_MODIFIED
 * - Existing MediaStore rows updated in place (same ID, updated signature/generation)
 * - Seconds / milliseconds / microseconds / nanoseconds timestamp normalization & mismatches
 * - Cross-collection deduplication (Images, Downloads, Files) and screenshot/pending rejection
 * - Baseline JSON round-trip preserving snapshotComplete, generation, volumes, and row signatures
 * - Delayed indexing + UI_FEEDBACK_CONFIRMED reconciliation + automatic Scene 2->3->4->Step 7 continuation
 * - Duplicate rejection (previous scene SHA-256 and unchanged IDs) & detailed diagnostics
 */
public class MetaAiMediaStoreDetectionFixTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void staleEmbeddedTimestampAcceptedViaGenerationAddedAndModified() {
        long baseSec = 1_760_000_100L;
        Set<String> vols = new LinkedHashSet<>(Arrays.asList("external_primary", "0000-1111"));
        Map<String, Long> volGens = new HashMap<>();
        volGens.put("external_primary", 500L);
        volGens.put("0000-1111", 80L);

        MediaBaseline baseline = new MediaBaseline(
            baseSec * 1000L + 750L,
            Collections.singleton(10L),
            false, // Even when snapshot is incomplete, monotonic generation proof is authoritative.
            500L,
            vols,
            volGens,
            Collections.emptyMap()
        );

        List<DiscoveredImage> rows = Arrays.asList(
            // Embedded DATE_ADDED & DATE_MODIFIED are 30 minutes old, but GENERATION_ADDED > 500.
            new DiscoveredImage(
                201L, null, "meta_ai_stale_gen_add.webp", "image/webp", 42_000L,
                baseSec - 1800L, baseSec - 1800L, (baseSec - 1800L) * 1000L, false,
                null, "external_primary", 501L, 501L, 1280, 720, "Pictures/Meta AI/", false
            ),
            // Secondary volume with its own generation counter (80): GENERATION_MODIFIED=81 > 80.
            new DiscoveredImage(
                202L, null, "sd_meta_ai_gen_mod.jpg", "image/jpeg", 55_000L,
                baseSec - 900L, baseSec - 900L, 0L, false,
                null, "0000-1111", 70L, 81L, 1920, 1080, "Download/", false
            ),
            // Old row with generation <= baseline AND timestamp < baseline -> MUST stay rejected.
            new DiscoveredImage(
                203L, null, "actually_old.jpg", "image/jpeg", 18_000L,
                baseSec - 20L, baseSec - 20L, 0L, false,
                null, "external_primary", 499L, 500L, 1024, 1024, "Download/", false
            )
        );

        FilterOutcome outcome = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
            rows, baseline, "Images,Downloads,Files"
        );
        assertEquals(2, outcome.accepted.size());
        assertEquals(201L, outcome.accepted.get(0).mediaStoreId);
        assertEquals(202L, outcome.accepted.get(1).mediaStoreId);
        assertEquals(1, outcome.summary.rejectedPreBaseline);
        String summary = outcome.summary.toSummaryString();
        assertTrue(summary.contains("NEW_GEN_ADDED(501>500)"));
        assertTrue(summary.contains("NEW_GEN_MOD(81>80)"));
        assertTrue(summary.contains("PRE_BASELINE_TS"));
        assertTrue(summary.contains("gen=500"));
    }

    @Test
    public void updatedExistingMediaStoreRowAcceptedOnlyWhenChanged_andImporterUsesSha256() throws Exception {
        long baseSec = 1_760_000_500L;
        Map<Long, RowSignature> sigs = new HashMap<>();
        sigs.put(301L, new RowSignature(baseSec - 60L, 10_000L, 100L)); // unchanged row
        sigs.put(302L, new RowSignature(baseSec - 60L, 10_000L, 100L)); // updated via genMod
        sigs.put(303L, new RowSignature(baseSec - 60L, 10_000L, 100L)); // updated via mod/size
        Set<Long> existing = new HashSet<>(Arrays.asList(301L, 302L, 303L));
        MediaBaseline baseline = new MediaBaseline(
            baseSec * 1000L, existing, true, 100L,
            Collections.singleton("external_primary"),
            Collections.singletonMap("external_primary", 100L),
            sigs
        );

        List<DiscoveredImage> rows = Arrays.asList(
            new DiscoveredImage(301L, null, "old_unchanged.png", "image/png", 10_000L,
                baseSec - 60L, baseSec - 60L, 0L, false,
                null, "external_primary", 90L, 100L, 1024, 1024, "Download/", false),
            new DiscoveredImage(302L, null, "overwritten_gen.png", "image/png", 12_345L,
                baseSec - 60L, baseSec - 5L, 0L, false,
                null, "external_primary", 90L, 105L, 1280, 720, "Download/", false),
            new DiscoveredImage(303L, null, "overwritten_sig.png", "image/png", 15_000L,
                baseSec - 60L, baseSec + 2L, 0L, false,
                null, "external_primary", 90L, 100L, 1280, 720, "Download/", false)
        );

        FilterOutcome filtered = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
            rows, baseline, "Images,Downloads,Files"
        );
        assertEquals(2, filtered.accepted.size());
        assertEquals(2, filtered.summary.acceptedUpdatedExisting);
        assertEquals(1, filtered.summary.rejectedExistingId);
        assertTrue(filtered.accepted.get(0).updatedExistingRow);
        assertTrue(filtered.accepted.get(1).updatedExistingRow);
        assertTrue(filtered.summary.toSummaryString().contains("updatedExisting=2"));

        // Verify ImageArtifactImporter allows an updated row with a NEW SHA-256 while still
        // rejecting an identical duplicate SHA-256 from Scene 1.
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder("proj_upd"));
        repo.saveProject("proj_upd", "Updated Row", "सीन 1\n\nसीन 2",
            "vo.mp3", "audio/mpeg", "VO".getBytes(StandardCharsets.UTF_8));
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
        byte[] scene1Bytes = "SCENE_1_ORIGINAL_BYTES".getBytes(StandardCharsets.UTF_8);
        byte[] scene2UpdatedBytes = "SCENE_2_OVERWRITTEN_NEW_BYTES".getBytes(StandardCharsets.UTF_8);

        ImportBatchResult first = importer.importAndVerifyImages("proj_upd", Collections.singletonList(
            new ImageImportCandidate(null, "meta_out.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                302L, baseSec - 60L, () -> new ByteArrayInputStream(scene1Bytes), false, "external_primary")
        ));
        assertEquals(1, first.importedCount);

        // Same ID + same bytes -> rejected as duplicate by SHA-256.
        ImportBatchResult dup = importer.importAndVerifyImages("proj_upd", Collections.singletonList(
            new ImageImportCandidate(null, "meta_out.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                302L, baseSec, () -> new ByteArrayInputStream(scene1Bytes), true, "external_primary")
        ));
        assertEquals(0, dup.importedCount);
        assertEquals(1, dup.skippedDuplicateCount);

        // Same ID + updated bytes (different SHA-256) -> accepted cleanly as Scene 2!
        ImportBatchResult updated = importer.importAndVerifyImages("proj_upd", Collections.singletonList(
            new ImageImportCandidate(null, "meta_out.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                302L, baseSec, () -> new ByteArrayInputStream(scene2UpdatedBytes), true, "external_primary")
        ));
        assertEquals(1, updated.importedCount);
        assertEquals(2, updated.totalVerifiedCount);
    }

    @Test
    public void secondsMillisMicrosNanosTimestampNormalizationAndMismatch() {
        long baseSec = 1_760_001_000L;
        assertEquals(baseSec, MediaStoreImageScanner.normalizeEpochSeconds(baseSec));
        assertEquals(baseSec, MediaStoreImageScanner.normalizeEpochSeconds(baseSec * 1_000L + 999L));
        assertEquals(baseSec, MediaStoreImageScanner.normalizeEpochSeconds(baseSec * 1_000_000L + 500_000L));
        assertEquals(baseSec, MediaStoreImageScanner.normalizeEpochSeconds(baseSec * 1_000_000_000L + 123_456L));

        MediaBaseline baseline = new MediaBaseline(baseSec * 1000L, Collections.emptySet(), true);
        List<DiscoveredImage> rows = Arrays.asList(
            // DATE_ADDED in seconds (stale), DATE_MODIFIED in milliseconds (after baseline).
            new DiscoveredImage(401L, null, "sec_add_ms_mod.png", "image/png", 2048L,
                baseSec - 30L, (baseSec + 3L) * 1000L, 0L, false),
            // DATE_ADDED in microseconds (after baseline), DATE_MODIFIED in seconds (stale).
            new DiscoveredImage(402L, null, "us_add_sec_mod.png", "image/png", 2048L,
                (baseSec + 4L) * 1_000_000L, baseSec - 100L, 0L, false),
            // DATE_ADDED in nanoseconds (after baseline).
            new DiscoveredImage(403L, null, "ns_add.jpg", "image/jpeg", 2048L,
                (baseSec + 5L) * 1_000_000_000L, 0L, 0L, false),
            // DATE_ADDED in milliseconds slightly before baseline.
            new DiscoveredImage(404L, null, "old_ms.jpg", "image/jpeg", 2048L,
                (baseSec - 10L) * 1000L, (baseSec - 10L) * 1000L, 0L, false)
        );
        FilterOutcome outcome = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
            rows, baseline, "Images,Downloads,Files"
        );
        assertEquals(3, outcome.accepted.size());
        assertEquals(401L, outcome.accepted.get(0).mediaStoreId);
        assertEquals(402L, outcome.accepted.get(1).mediaStoreId);
        assertEquals(403L, outcome.accepted.get(2).mediaStoreId);
        assertEquals(1, outcome.summary.rejectedPreBaseline);
    }

    @Test
    public void crossCollectionDuplicateDeduplicatedAndScreenshotsRejected() {
        long baseSec = 1_760_002_000L;
        MediaBaseline baseline = new MediaBaseline(baseSec * 1000L, Collections.emptySet(), true);

        List<DiscoveredImage> rows = Arrays.asList(
            // Same row exposed by Files (missing dims) AND Images (with dims) -> deduped to 1!
            new DiscoveredImage(501L, null, "meta_scene.webp", "", 30_000L,
                baseSec + 2L, baseSec + 2L, 0L, false,
                null, "external_primary", 0L, 0L, 0, 0, "Download/", false),
            new DiscoveredImage(501L, null, "meta_scene.webp", "image/webp", 30_000L,
                baseSec + 2L, baseSec + 2L, (baseSec + 2L) * 1000L, false,
                null, "external_primary", 0L, 0L, 1280, 720, "Download/", false),
            // Screenshot inside Screenshots relative path even without "screenshot" filename.
            new DiscoveredImage(502L, null, "IMG_999.png", "image/png", 40_000L,
                baseSec + 3L, baseSec + 3L, 0L, false,
                null, "external_primary", 0L, 0L, 1080, 2400, "Pictures/Screenshots/", false),
            // Still IS_PENDING=1.
            new DiscoveredImage(503L, null, "flushing.webp", "image/webp", 15_000L,
                baseSec + 3L, baseSec + 3L, 0L, true,
                null, "external_primary", 0L, 0L, 0, 0, "Download/", false)
        );

        FilterOutcome outcome = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
            rows, baseline, "Images,Downloads,Files"
        );
        assertEquals(1, outcome.accepted.size());
        assertEquals(501L, outcome.accepted.get(0).mediaStoreId);
        assertEquals(1280, outcome.accepted.get(0).width);
        assertEquals(720, outcome.accepted.get(0).height);
        assertEquals(1, outcome.summary.deduplicatedCandidates);
        assertEquals(1, outcome.summary.rejectedScreenshotOrNonImage);
        assertEquals(1, outcome.summary.rejectedPending);
        assertTrue(outcome.summary.hasPendingWrites());
    }

    @Test
    public void baselineJsonRoundTripPreservesSnapshotCompleteGenerationVolumesAndSignatures() {
        Map<Long, RowSignature> sigs = new HashMap<>();
        sigs.put(11L, new RowSignature(1_760_000_011L, 4096L, 222L));
        Map<String, Long> volGens = new HashMap<>();
        volGens.put("external_primary", 333L);
        Set<String> vols = new LinkedHashSet<>(Arrays.asList("external_primary", "sdcard1"));

        MediaBaseline orig = new MediaBaseline(
            1_760_000_999_500L, Collections.singleton(11L), false, 333L, vols, volGens, sigs
        );
        MediaBaseline restored = MediaBaseline.fromJson(orig.toJson());
        assertNotNull(restored);
        assertEquals(orig.timestampMs, restored.timestampMs);
        assertEquals(orig.timestampSeconds, restored.timestampSeconds);
        assertFalse(restored.snapshotComplete);
        assertEquals(333L, restored.generation);
        assertTrue(restored.volumeNames.contains("external_primary"));
        assertTrue(restored.volumeNames.contains("sdcard1"));
        assertEquals(333L, restored.generationForVolume("external_primary"));
        assertNotNull(restored.existingRowSignatures.get(11L));
        assertEquals(4096L, restored.existingRowSignatures.get(11L).sizeBytes);
        assertEquals(222L, restored.existingRowSignatures.get(11L).generationModified);
    }

    @Test
    public void confirmedDownloadDelayedIndexingReconcilesAndAutoContinuesFourScenesToFlow() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_moto_g96_fix", 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> composer = Arrays.asList(
            new UiElementInfo("prompt_box", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true, 40, 1100, 900, 1220),
            new UiElementInfo("send_btn", "ImageButton", "Send", "", "", true, false, false, true, 920, 1100, 1040, 1220)
        );
        List<UiElementInfo> generatedViewer = Arrays.asList(
            new UiElementInfo("img_card", "ImageView", "Generated image", "", "", true, false, false, true, 40, 200, 1040, 1200)
        );
        List<UiElementInfo> uiConfirmedScreen = Arrays.asList(
            new UiElementInfo("img_card", "ImageView", "Generated image", "", "", true, false, false, true, 40, 200, 1040, 1200),
            new UiElementInfo("toast", "TextView", "Saved to gallery", "Saved to gallery", "", false, false, false, true, 120, 1500, 900, 1600)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", composer);
        driver.visualDownload = ActionOutcome.inspection("ok", "com.facebook.stella", Collections.singletonList(
            new UiElementInfo("vis_dl", "MetaAiVisualDownload", "Download", "", "", true, false, false, true, 760, 120, 860, 220)
        ));
        // Each scene goes through: post-Send check -> viewer with VISUAL_DOWNLOAD_ICON -> post-click UI feedback -> next composer
        for (int s = 2; s <= 4; s++) {
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", generatedViewer));
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", uiConfirmedScreen));
            if (s < 4) {
                driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", composer));
            }
        }

        byte[] s1DupBytes = "EXISTING_SCENE_1_BYTES".getBytes(StandardCharsets.UTF_8);
        byte[] s2Bytes = "SCENE_2_DELAYED_STALE_TS_GEN_OK".getBytes(StandardCharsets.UTF_8);
        byte[] s3Bytes = "SCENE_3_FRESH_BYTES".getBytes(StandardCharsets.UTF_8);
        byte[] s4Bytes = "SCENE_4_FRESH_BYTES".getBytes(StandardCharsets.UTF_8);

        AtomicInteger scanAttempt = new AtomicInteger(0);
        AtomicInteger genCounter = new AtomicInteger(500);
        MediaScanner delayedScanner = new MediaScanner() {
            private volatile MediaScanSummary last;

            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(
                    System.currentTimeMillis(),
                    Collections.singleton(101L),
                    true,
                    genCounter.get(),
                    Collections.singleton("external_primary"),
                    Collections.singletonMap("external_primary", (long) genCounter.get()),
                    Collections.emptyMap()
                );
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                int call = scanAttempt.incrementAndGet();
                long sec = baseline.timestampSeconds;
                if (call == 1) {
                    // Simulate Moto G96 5G first scan: duplicate old Scene 1 ID + pending Scene 2 row!
                    List<DiscoveredImage> raw = Arrays.asList(
                        new DiscoveredImage(101L, null, "scene1_dup.png", "image/png", s1DupBytes.length,
                            sec - 5L, sec - 5L, 0L, false, () -> new ByteArrayInputStream(s1DupBytes),
                            "external_primary", 490L, 490L, 1280, 720, "Download/", false),
                        new DiscoveredImage(202L, null, "scene2_flushing.webp", "image/webp", s2Bytes.length,
                            sec - 10L, sec - 10L, 0L, true, () -> new ByteArrayInputStream(s2Bytes),
                            "external_primary", 501L, 501L, 1280, 720, "Download/", false)
                    );
                    last = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
                        raw, baseline, "Images,Downloads,Files").summary;
                    return raw;
                }
                if (call == 2) {
                    // Reconciliation pass: Scene 2 finished flushing (IS_PENDING=0) with stale embedded
                    // timestamp but authoritative GENERATION_ADDED = 501 > 500!
                    List<DiscoveredImage> raw = Arrays.asList(
                        new DiscoveredImage(202L, null, "scene2.webp", "image/webp", s2Bytes.length,
                            sec - 600L, sec - 600L, 0L, false, () -> new ByteArrayInputStream(s2Bytes),
                            "external_primary", 501L, 501L, 1280, 720, "Download/", false),
                        // Cross-collection duplicate of the exact same row (Images + Downloads)
                        new DiscoveredImage(202L, null, "scene2.webp", "image/webp", s2Bytes.length,
                            sec - 600L, sec - 600L, 0L, false, () -> new ByteArrayInputStream(s2Bytes),
                            "external_primary", 501L, 501L, 1280, 720, "Download/", false)
                    );
                    last = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
                        raw, baseline, "Images,Downloads,Files").summary;
                    return raw;
                }
                int sceneIdx = call; // call 3 -> scene 3, call 4 -> scene 4
                long id = sceneIdx == 3 ? 203L : 204L;
                byte[] bytes = sceneIdx == 3 ? s3Bytes : s4Bytes;
                int newGen = genCounter.incrementAndGet();
                List<DiscoveredImage> raw = Collections.singletonList(
                    new DiscoveredImage(id, null, "scene" + sceneIdx + ".png", "image/png", bytes.length,
                        sec + 2L, sec + 2L, 0L, false, () -> new ByteArrayInputStream(bytes),
                        "external_primary", newGen, newGen, 1280, 720, "Download/", false)
                );
                last = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
                    raw, baseline, "Images,Downloads,Files").summary;
                return raw;
            }

            @Override
            public MediaScanSummary getLastScanSummary() {
                return last;
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), delayedScanner, importer,
            100L, 1200L, 100L, 10L
        );

        File storeDir = tempFolder.newFolder("moto_store");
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

        TaskEngine engine = new TaskEngine(new TaskStateStore(storeDir), executor, 5L);
        holder[0] = engine;
        try {
            engine.enqueueYouTubeProductionTask("proj_moto_g96_fix");
            assertTrue("Expected automatic Scene 2 -> 3 -> 4 -> Google Flow Step 7 transition",
                reachedFlow.await(10, TimeUnit.SECONDS));

            JSONObject art = repo.loadWorkflowArtifacts("proj_moto_g96_fix");
            JSONArray imgs = art.getJSONArray("generatedImages");
            assertEquals(4, imgs.length());
            assertEquals(4, art.getInt("metaAiNextPromptIndex"));
            assertFalse(art.has("metaAiPendingDownload"));
            // Scene 1 was preserved untouched (not resubmitted).
            assertFalse(driver.setTextValues.contains("Prompt Scene 1"));
            assertEquals(3, driver.setTextValues.size());
        } finally {
            engine.shutdown();
        }
    }

    @Test
    public void missingDownloadReportsDetailedBaselineAndRejectionDiagnostics() throws Exception {
        ProjectRepository repo = setupFourSceneProject("proj_diag_detail", 0);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        List<UiElementInfo> viewer = Collections.singletonList(
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true, 760, 120, 860, 220)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", viewer);

        long baseSec = 1_760_005_000L;
        MediaScanner missScanner = new MediaScanner() {
            private volatile MediaScanSummary last;

            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(baseSec * 1000L, Collections.singleton(101L), true, 777L,
                    Collections.singleton("external_primary"),
                    Collections.singletonMap("external_primary", 777L),
                    Collections.emptyMap());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                List<DiscoveredImage> raw = Collections.singletonList(
                    new DiscoveredImage(901L, null, "old_gen.jpg", "image/jpeg", 22_000L,
                        baseSec - 30L, baseSec - 30L, 0L, false,
                        null, "external_primary", 770L, 770L, 1280, 720, "Download/", false)
                );
                last = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
                    raw, baseline, "Images,Downloads,Files").summary;
                return raw;
            }

            @Override
            public MediaScanSummary getLastScanSummary() {
                return last;
            }
        };

        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), missScanner, importer,
            50L, 100L, 50L, 0L
        );
        List<LiveDiagnostics> diags = new ArrayList<>();
        StepOutcome outcome = metaAi.execute("proj_diag_detail", 0, d -> diags.add(d.copy()));
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("MEDIASTORE_NEW_IMAGE_NOT_FOUND", outcome.waitingReason);
        assertTrue(outcome.detail.contains("gen=777"));
        assertTrue(outcome.detail.contains("PRE_BASELINE_TS"));
        assertTrue(outcome.detail.contains("gA=770"));
        LiveDiagnostics lastDiag = diags.get(diags.size() - 1);
        assertTrue(lastDiag.mediaStoreQuerySummary.contains("rejectedPreBaseline=1"));
        assertTrue(lastDiag.mediaStoreQuerySummary.contains("dim=1280x720"));
    }

    private ProjectRepository setupFourSceneProject(String projectId, int existingVerifiedCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder(projectId));
        repo.saveProject(projectId, "Moto G96 Test", "सीन 1\n\nसीन 2\n\nसीन 3\n\nसीन 4",
            "vo.mp3", "audio/mpeg", "VO".getBytes(StandardCharsets.UTF_8));
        JSONArray prompts = new JSONArray();
        for (int i = 1; i <= 4; i++) {
            prompts.put("Prompt Scene " + i);
        }
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("chatgptImagePrompts", prompts);
            art.put("chatgptImagePromptsVerified", true);
        });
        if (existingVerifiedCount > 0) {
            ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
            byte[] s1Bytes = "EXISTING_SCENE_1_BYTES".getBytes(StandardCharsets.UTF_8);
            importer.importAndVerifyImages(projectId, Collections.singletonList(
                new ImageImportCandidate(null, "scene1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                    101L, 1_760_000_000L, () -> new ByteArrayInputStream(s1Bytes))
            ));
            repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", existingVerifiedCount));
        }
        return repo;
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return false; }
        };
    }

    private static ArtifactVerifier validImageVerifier() {
        return new ArtifactVerifier(new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1280, 720, "image/png", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
    }

    private static final class RecordingDriver implements AutomationDriver {
        final String pkg;
        ActionOutcome waitForegroundResult;
        ActionOutcome visualDownload = ActionOutcome.error("NONE", "", "");
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        final List<String> setTextValues = new ArrayList<>();

        RecordingDriver(String pkg) {
            this.pkg = pkg;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) { return pkg; }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) { return waitForegroundResult; }
        @Override public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? waitForegroundResult : inspectQueue.poll();
        }
        @Override public ActionOutcome setText(String id, String desc, String text, String value, String targetAlias) {
            setTextValues.add(value);
            return ActionOutcome.success("typed", pkg);
        }
        @Override public ActionOutcome click(String id, String desc, String text, String targetAlias) {
            return ActionOutcome.success("clicked", pkg);
        }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("tapped", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.error("NO_SCROLL", "", pkg);
        }
        @Override public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.error("NO_SWIPE", "", pkg);
        }
        @Override public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("back", pkg);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.error("NOT_USED", "", pkg);
        }
        @Override public ActionOutcome findMetaAiVisualDownload() {
            return visualDownload;
        }
    }
}
