package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1028 Persistent Batched Exact-PTS Decoder Verification Regression Suite:
 * - Simulates the exact Moto G96 5G (Android 16) V1027 failure: 133 scenes (532 samples),
 *   91 scenes (364 samples) strictly verified, 42 evidence-gap scenes in Parts [4, 5]
 *   (168 unverified retriever-fallback samples).
 * - Verifies persistent checkpoint storage, strict reuse predicate, gap-first batch planning,
 *   recovery of all 168 missing samples in bounded adaptive batches, binding invalidation,
 *   sequential GOP target clustering, diagnostic formatting, thermal recovery hysteresis,
 *   decoder resource cleanup contracts, V1028 version bump, Gallery publisher contract,
 *   and byte-identical dashboard HTML sync.
 */
public class Sample4Version1028BatchedCheckpointVerifierTest {

    private static final String FAKE_SHA = "c3721ebac1d10000111122223333444455556666777788889999aaaabbbbcccc";
    private static final long FAKE_SIZE = 48_123_456L;
    private static final String FAKE_TL_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String FAKE_CAL_ID = "DECODER_CALIBRATION_PASS|r=2:CALIBRATED_EVIDENCE|s=1:CALIBRATED_EVIDENCE|t=3|d=c2.qti.avc.decoder";

    private static Sample4EncodedVisualVerifier.PixelMetrics visibleMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(
            129600, 12000, 0.0926, 0.031, 0.025, 0.88, 0.01, 0.005);
    }

    private static Sample4EncodedVisualVerifier.SceneVerificationResult makeStrictScene(
        int sceneNumber, int partNumber, long baseMs, String decoderName, int attempt
    ) {
        List<Sample4EncodedVisualVerifier.FrameSampleResult> samples = new ArrayList<>(4);
        for (int k = 0; k < 4; k++) {
            long t = baseMs + k * 500L;
            samples.add(new Sample4EncodedVisualVerifier.FrameSampleResult(
                t, t, true, true, visibleMetrics(),
                true, true, "range=2 std=1",
                Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0,
                decoderName, attempt, ""
            ));
        }
        return new Sample4EncodedVisualVerifier.SceneVerificationResult(
            sceneNumber, partNumber, baseMs, baseMs + 3500L,
            Sample4EncodedVisualVerifier.STATUS_PASS, true, samples,
            "strict ok", 4, 4, 4, 4, 4, 4, 0,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, "range=2 std=1",
            baseMs, baseMs, 0L, true, 0
        );
    }

    private static Sample4EncodedVisualVerifier.SceneVerificationResult makeRetrieverGapScene(
        int sceneNumber, int partNumber, long baseMs
    ) {
        List<Sample4EncodedVisualVerifier.FrameSampleResult> samples = new ArrayList<>(4);
        for (int k = 0; k < 4; k++) {
            long t = baseMs + k * 500L;
            samples.add(new Sample4EncodedVisualVerifier.FrameSampleResult(
                t, t, false, true, visibleMetrics(),
                true, false, "RETRIEVER_FALLBACK(ptsUnverified,colorUnverified)",
                Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, 0.88,
                "MediaMetadataRetriever", 3, "IllegalStateException: codec stalled"
            ));
        }
        return new Sample4EncodedVisualVerifier.SceneVerificationResult(
            sceneNumber, partNumber, baseMs, baseMs + 3500L,
            Sample4EncodedVisualVerifier.STATUS_PASS, false, samples,
            "retriever fallback", 4, 4, 0, 4, 0, 4, 0,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, "RETRIEVER_FALLBACK",
            baseMs, baseMs, 0L, true, 0
        );
    }

    private static int partFor133(int sceneNumber) {
        if (sceneNumber <= 22) return 1;
        if (sceneNumber <= 48) return 2;
        if (sceneNumber <= 74) return 3;
        if (sceneNumber <= 104) return 4;
        return 5;
    }

    @Test
    public void simulates91StrictScenesThen42GapRecoveryAndCompletesAll133Strict() throws Exception {
        File tmpDir = Files.createTempDirectory("jarvis-v1028-ckpt-").toFile();
        try {
            File ckptFile = Sample4VerificationCheckpointStore.checkpointFileFor(tmpDir, FAKE_SHA);
            Sample4VerificationCheckpointStore.Binding binding =
                new Sample4VerificationCheckpointStore.Binding(
                    FAKE_SHA, FAKE_SIZE, FAKE_TL_HASH,
                    Sample4EncodedVisualVerifier.VERIFIER_VERSION, FAKE_CAL_ID, 133);

            // Run 1: S1..S91 (364 samples) strict exact-PTS; S92..S133 (42 scenes = 168 samples) gap in Parts [4,5].
            Sample4VerificationCheckpointStore run1 =
                Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, binding);
            List<Integer> allScenes = new ArrayList<>(133);
            Map<Integer, Integer> toPart = new HashMap<>();
            Map<Integer, Long> toFirst = new HashMap<>();
            Map<Integer, Long> toScroll = new HashMap<>();
            for (int sn = 1; sn <= 133; sn++) {
                allScenes.add(sn);
                int p = partFor133(sn);
                long base = sn * 4000L;
                toPart.put(sn, p);
                toFirst.put(sn, base);
                toScroll.put(sn, base + 3500L);
                if (sn <= 91) {
                    run1.putScene(makeStrictScene(sn, p, base, "c2.qti.avc.decoder", 1));
                } else {
                    run1.putScene(makeRetrieverGapScene(sn, p, base));
                }
            }
            run1.recordBatchMetrics(12, 3, 168, "IllegalStateException: codec stalled at S92");
            run1.save();

            assertEquals(91, run1.countStrictVerifiedScenes());
            assertEquals(42, run1.countEvidenceGapScenes());

            // Run 2 (Resume after restart): reloads checkpoint, reuses 91 strict, prioritizes 42 gap scenes ONLY.
            Sample4VerificationCheckpointStore run2 =
                Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, binding);
            assertFalse(run2.wasInvalidatedOnLoad());
            assertEquals(91, run2.countStrictVerifiedScenes());

            Sample4VerificationCheckpointStore.BatchPlan plan =
                run2.planVerificationBatches(allScenes, toPart, toFirst, toScroll, 8);
            assertEquals(91, plan.reusableSceneNumbers.size());
            assertEquals(42, plan.priorityGapSceneNumbers.size());
            assertEquals(0, plan.pendingSceneNumbers.size());
            assertEquals(92, (int) plan.priorityGapSceneNumbers.get(0));
            assertEquals(133, (int) plan.priorityGapSceneNumbers.get(41));
            // 42 scenes in batches of 8 -> 6 batches (8,8,8,8,8,2), never exceeding 10 scenes per batch.
            assertEquals(6, plan.batches.size());
            for (List<Integer> b : plan.batches) {
                assertTrue(b.size() <= Sample4VerificationCheckpointStore.MAX_BATCH_SIZE);
            }

            // Simulate bounded batched recovery of all 168 missing samples (42 scenes * 4 samples).
            int recoveredSamples = 0;
            for (List<Integer> batch : plan.batches) {
                for (int sn : batch) {
                    String dec = sn >= 120 ? "c2.android.avc.decoder" : "c2.qti.avc.decoder";
                    int attempt = sn >= 120 ? 3 : 2;
                    run2.putScene(makeStrictScene(sn, partFor133(sn), sn * 4000L, dec, attempt));
                    recoveredSamples += 4;
                }
                run2.recordBatchMetrics(1, 0, 0, "");
                run2.save();
            }
            assertEquals(168, recoveredSamples);
            assertEquals(133, run2.countStrictVerifiedScenes());
            assertEquals(0, run2.countEvidenceGapScenes());

            // Verify persisted checkpoint reloads cleanly at 133/133 strict with 0 remaining work.
            Sample4VerificationCheckpointStore run3 =
                Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, binding);
            Sample4VerificationCheckpointStore.BatchPlan afterPlan =
                run3.planVerificationBatches(allScenes, toPart, toFirst, toScroll, 8);
            assertEquals(133, afterPlan.reusableSceneNumbers.size());
            assertEquals(0, afterPlan.totalToVerify());

            // Verify V1027 Step 9 success router accepts the completed 133/133 (532/532 exact-PTS) report.
            JSONObject finalReport = new Sample4EncodedVisualVerifier.VerificationReport(
                Sample4EncodedVisualVerifier.VERIFIER_VERSION,
                Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
                133, 133, 5, 0, 0, 0, 0, true,
                Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                Sample4EncodedVisualVerifier.FAIL_CLASS_NONE,
                false,
                532, 532, 532, 532, 532, 532, 0,
                Collections.singletonList("Recovered 42 gap scenes via batched checkpoints"),
                Collections.emptyList(),
                Collections.emptyList(),
                Sample4AuthoritativeTimeline.SOURCE_MIGRATED_LEGACY_TRACES,
                Collections.emptyList(),
                run3.toSummaryJson()
            ).toJson();

            assertTrue(finalReport.has("checkpointStats"));
            assertEquals(133, finalReport.getJSONObject("checkpointStats").getInt("strictVerifiedScenes"));
            Sample4FinalVerificationContract.ReverifyDecision decision =
                Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(finalReport, 133);
            assertTrue(decision.isVerified());
            assertEquals(Sample4FinalVerificationContract.REVERIFY_VERIFIED, decision.status);
            assertEquals(Sample4FinalVerificationContract.CODE_OK, decision.code);
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    @Test
    public void checkpointInvalidatesOnAnyBindingMismatchOrCorruptFile() throws Exception {
        File tmpDir = Files.createTempDirectory("jarvis-v1028-inv-").toFile();
        try {
            File ckptFile = Sample4VerificationCheckpointStore.checkpointFileFor(tmpDir, FAKE_SHA);
            Sample4VerificationCheckpointStore.Binding base =
                new Sample4VerificationCheckpointStore.Binding(
                    FAKE_SHA, FAKE_SIZE, FAKE_TL_HASH,
                    Sample4EncodedVisualVerifier.VERIFIER_VERSION, FAKE_CAL_ID, 133);
            Sample4VerificationCheckpointStore store =
                Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, base);
            store.putScene(makeStrictScene(1, 1, 4000L, "c2.qti.avc.decoder", 1));
            store.save();

            Sample4VerificationCheckpointStore.Binding diffSha =
                new Sample4VerificationCheckpointStore.Binding("0000" + FAKE_SHA.substring(4), FAKE_SIZE, FAKE_TL_HASH,
                    Sample4EncodedVisualVerifier.VERIFIER_VERSION, FAKE_CAL_ID, 133);
            assertTrue(Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, diffSha).wasInvalidatedOnLoad());

            Sample4VerificationCheckpointStore.Binding diffTl =
                new Sample4VerificationCheckpointStore.Binding(FAKE_SHA, FAKE_SIZE, "bbbb",
                    Sample4EncodedVisualVerifier.VERIFIER_VERSION, FAKE_CAL_ID, 133);
            assertTrue(Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, diffTl).wasInvalidatedOnLoad());

            Sample4VerificationCheckpointStore.Binding diffCal =
                new Sample4VerificationCheckpointStore.Binding(FAKE_SHA, FAKE_SIZE, FAKE_TL_HASH,
                    Sample4EncodedVisualVerifier.VERIFIER_VERSION, "OTHER_CAL", 133);
            assertTrue(Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, diffCal).wasInvalidatedOnLoad());

            Sample4VerificationCheckpointStore.Binding diffVer =
                new Sample4VerificationCheckpointStore.Binding(FAKE_SHA, FAKE_SIZE, FAKE_TL_HASH,
                    "OLD_VERIFIER", FAKE_CAL_ID, 133);
            assertTrue(Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, diffVer).wasInvalidatedOnLoad());

            // Corrupt JSON resets cleanly without throwing.
            Files.write(ckptFile.toPath(), "{not-valid-json".getBytes(StandardCharsets.UTF_8));
            Sample4VerificationCheckpointStore corrupt =
                Sample4VerificationCheckpointStore.loadOrCreate(ckptFile, base);
            assertTrue(corrupt.wasInvalidatedOnLoad());
            assertTrue(corrupt.getInvalidationReason().startsWith("CORRUPT_CHECKPOINT:"));
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    @Test
    public void adaptiveBatchSizeSequentialClusteringDiagnosticsAndThermalHysteresisWork() throws Exception {
        assertEquals(5, Sample4EncodedVisualVerifier.adaptiveBatchSize(true, false, 10));
        assertEquals(5, Sample4EncodedVisualVerifier.adaptiveBatchSize(false, true, 10));
        assertEquals(8, Sample4EncodedVisualVerifier.adaptiveBatchSize(false, false, 0));
        assertEquals(10, Sample4EncodedVisualVerifier.adaptiveBatchSize(false, false, 3));

        // 4 samples inside one scene (within 6s) cluster into 1 seek pass; a scene 30s later forms cluster 2.
        List<Long> targets = Arrays.asList(26800L, 24933L, 25066L, 28766L, 62000L, 62133L);
        List<List<Long>> clusters = Sample4EncodedVisualVerifier.clusterSequentialDecodeTargets(targets, 6000L);
        assertEquals(2, clusters.size());
        assertEquals(Arrays.asList(24933L, 25066L, 26800L, 28766L), clusters.get(0));
        assertEquals(Arrays.asList(62000L, 62133L), clusters.get(1));

        String diag = Sample4EncodedVisualVerifier.formatSampleDiagnostic(
            92, 468000L, 468000L, "c2.android.avc.decoder", 3,
            "IllegalStateException", "DECODER_CALIBRATION_PASS", "exactPts=0/4", 91, 133);
        assertTrue(diag.contains("S92"));
        assertTrue(diag.contains("dec=c2.android.avc.decoder"));
        assertTrue(diag.contains("attempt=3"));
        assertTrue(diag.contains("ckpt=91/133"));
        assertTrue(diag.contains("gap=exactPts=0/4"));

        // Thermal controller pauses on SEVERE and resumes after 2 safe checks.
        final String[] seq = {"SEVERE", "MODERATE", "LIGHT"};
        final int[] idx = {0};
        List<String> states = new ArrayList<>();
        Sample4ThermalController tc = new Sample4ThermalController(
            () -> seq[Math.min(idx[0]++, seq.length - 1)],
            ms -> {}, 10L, 500L, 2);
        boolean paused = tc.awaitSafeThermal("VERIFY_BATCH_4", () -> {}, states::add);
        assertTrue(paused);
        assertEquals(1, tc.getPauseCount());
        assertTrue(states.stream().anyMatch(s -> s.startsWith("THERMAL_COOLING_PAUSE")));
        assertTrue(states.stream().anyMatch(s -> s.startsWith("AUTO_RESUMING_RENDER")));
    }

    @Test
    public void versionConstantsDecoderCleanupBatchingHtmlSyncAndGalleryPublisherMatchV1028() throws Exception {
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1528, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1528", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals(1518, JarvisVersionInfo.MIN_DISTRIBUTED_VERSION_CODE);
        assertEquals("Movies/JARVIS/", LocalFinalVideoPublisher.FOLDER);

        File root = resolveProjectRoot();
        String rootHtml = read(new File(root, "index.html"));
        String assetHtml = read(new File(root, "app/src/main/assets/index.html"));
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1028"));
        assertTrue(assetHtml.contains("Verify Checkpoints:"));

        String readerSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AndroidDecodedFrameReader.java"));
        assertFalse("Permanent decoderUnavailable poisoning must be removed",
            readerSrc.contains("private boolean decoderUnavailable"));
        assertTrue(readerSrc.contains("MediaCodecList"));
        assertTrue(readerSrc.contains("readAndAnalyzeBatch("));
        assertTrue(readerSrc.contains("cloneFormat("));
        assertTrue(readerSrc.contains("releaseExtractor()"));
        assertTrue(readerSrc.contains("img.close()"));
        assertTrue(readerSrc.contains("releaseOutputBuffer(outIdx, false)"));
        assertTrue(readerSrc.contains("yScratch = new byte[0]"));

        String exporterSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java"));
        assertTrue(exporterSrc.contains("Sample4VerificationCheckpointStore"));
        assertTrue(exporterSrc.contains("SAMPLE3D_V17_1028_READY_"));
        assertTrue(exporterSrc.contains("sample4-long-global-v7-1021"));
        assertTrue(exporterSrc.contains("VERIFY_BATCH_"));
        assertTrue(exporterSrc.contains("readAndAnalyzeBatch("));
        assertTrue(exporterSrc.contains("adaptiveBatchSize("));

        String pubSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/LocalFinalVideoPublisher.java"));
        assertTrue(pubSrc.contains("Movies/JARVIS/"));
        assertTrue(pubSrc.contains("IS_PENDING"));
        assertTrue(pubSrc.contains("isPlaybackAccessible("));

        String serviceSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/LocalFinalVideoService.java"));
        assertTrue(serviceSrc.contains("SUPERSEDED_BY_V1028_REVERIFY_SCAN"));
        assertTrue(serviceSrc.contains("verificationCheckpointStats"));
        assertNotNull(Sample4VerificationCheckpointStore.SCHEMA_VERSION);
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static File resolveProjectRoot() throws Exception {
        File cwd = new File(".").getCanonicalFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }
}
