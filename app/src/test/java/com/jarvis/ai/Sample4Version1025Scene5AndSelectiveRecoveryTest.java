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
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1025 Regression & Contract Suite:
 * - Persisted authoritative timeline round-trip (Step 8 -> Step 9 parity) and honest legacy fallback.
 * - Single source of truth for effectiveLabelAt & suppressed heading handling.
 * - Scene 5 reproduction (early blank checks vs late exact-PTS visible frame; MMR unverified rejected).
 * - Full-scene failure collection across all scenes + affectedParts computation (no fail-fast abort).
 * - Selective recovery gating (recover DELAYED_REVEAL/GENUINE_CONTENT only; never re-render on TIMING_PLAN_MISMATCH or systemic decoder faults).
 * - Step 9 dashboard counters (currentScene, verifiedImageCount, verifiedClipCount).
 * - V1025 version constants, byte-identical HTML sync, and clean Gradle/Git hygiene.
 */
public class Sample4Version1025Scene5AndSelectiveRecoveryTest {

    private static Sample4EncodedVisualVerifier.PixelMetrics blankWhiteMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10000, 0, 0.0, 0.0, 0.0, 0.99, 0.99, 0.0);
    }

    private static Sample4EncodedVisualVerifier.PixelMetrics visibleInfographicMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10000, 2283, 0.2283, 0.1400, 0.0600, 0.77, 0.77, 0.0);
    }

    private static Sample4EncodedVisualVerifier.FrameSampleResult exactSample(
        long requestedMs, long actualMs, Sample4EncodedVisualVerifier.PixelMetrics metrics
    ) {
        return new Sample4EncodedVisualVerifier.FrameSampleResult(
            requestedMs, actualMs, true, true, metrics,
            true, true, "CAL_OK", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
        );
    }

    private static Sample4EncodedVisualVerifier.FrameSampleResult mmrUnverifiedSample(
        long requestedMs, long actualMs, Sample4EncodedVisualVerifier.PixelMetrics metrics
    ) {
        return new Sample4EncodedVisualVerifier.FrameSampleResult(
            requestedMs, actualMs, false, true, metrics,
            true, true, "MMR_UNVERIFIED", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
        );
    }

    private static File resolveProjectRoot() throws Exception {
        File cwd = new File(".").getCanonicalFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        if (cwd.getParentFile() != null && new File(cwd.getParentFile(), "index.html").isFile()) {
            return cwd.getParentFile();
        }
        return cwd;
    }

    @Test
    public void authoritativeTimelineRoundTripPreservesExactStep8Schedule() throws Exception {
        List<String> scripts = Arrays.asList(
            "सही योजना से सफलता मिलती है।",
            "हर कदम पर स्पष्ट लक्ष्य रखें।"
        );
        LocalFinalEditPlan plan = LocalFinalEditPlan.create(scripts, null, 10000L, null);
        LocalFinalEditPlan.Scene s1 = plan.scenes.get(0);
        LocalFinalEditPlan.Scene s2 = plan.scenes.get(1);

        Sample4MotionPlan.Beat voskBeat1 = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.ROADMAP, "सही योजना", 0,
            s1.start + 600L, s1.start + 1200L, s1.start + 1350L,
            false, s1.start + 2100L,
            Sample4WordSyncPlan.MODE_VOSK_EXACT,
            s1.start + 600L, s1.start + 2050L, 12L, 0.96, 0, 1
        );
        Sample4MotionPlan.Page p1 = new Sample4MotionPlan.Page("योजना", s1.start + 300L,
            Collections.singletonList(voskBeat1));
        Sample4MotionPlan.Beat beat2 = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.CALENDAR, "स्पष्ट लक्ष्य", 0,
            s2.start + 400L, s2.start + 900L, s2.start + 1000L,
            false, s2.start + 1800L,
            Sample4WordSyncPlan.MODE_VOSK_EXACT,
            s2.start + 400L, s2.start + 1750L, 18L, 0.94, 0, 1
        );
        Sample4MotionPlan.Page p2 = new Sample4MotionPlan.Page("लक्ष्य", s2.start + 250L,
            Collections.singletonList(beat2));

        Map<Integer, Sample4MotionPlan.Page> resolvedPages = new HashMap<>();
        resolvedPages.put(1, p1);
        resolvedPages.put(2, p2);
        Map<Integer, Long> resolvedScrolls = new HashMap<>();
        resolvedScrolls.put(1, s1.end - 320L);
        resolvedScrolls.put(2, s2.end);

        Sample4PreflightScheduler.PreflightReport preflight = new Sample4PreflightScheduler.PreflightReport(
            2, 0, 0, 0, 0, 0, 0, 0,
            Collections.emptyList(), Collections.emptyList(),
            new HashMap<>(), resolvedPages, Collections.emptyMap(), resolvedScrolls
        );

        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embedded = new HashMap<>();
        embedded.put(1, new Sample4EmbeddedTextHandler.HandlingResult(
            1, Sample4EmbeddedTextHandler.ACTION_PRESERVED_DUPLICATE_SUPPRESSED, null, true, 0, 1, "Suppressed dup"));

        JSONObject authJson = Sample4AuthoritativeTimeline.buildJson(
            plan, scripts, preflight, Collections.emptyMap(), embedded,
            Sample4PagePlan.MODE, "fp-v1025-test", Sample4WordSyncPlan.MODE_VOSK_EXACT
        );
        JSONObject finalVid = new JSONObject()
            .put("renderMode", Sample4PagePlan.MODE)
            .put("durationMs", 10000L)
            .put("authoritativeTimeline", authJson);

        Sample4AuthoritativeTimeline.LoadedTimeline loaded =
            Sample4AuthoritativeTimeline.loadFromFinalMeta(finalVid, Arrays.asList(1, 2));

        assertTrue(loaded.isAuthoritative());
        assertEquals(Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE, loaded.source);
        assertEquals(Sample4AuthoritativeTimeline.SCHEMA_VERSION, loaded.schemaVersion);
        assertEquals("fp-v1025-test", loaded.alignmentFingerprint);
        assertTrue(loaded.isHeadingSuppressed(1));
        assertFalse(loaded.isHeadingSuppressed(2));
        assertEquals(Long.valueOf(s1.end - 320L), loaded.resolvedScrollStarts.get(1));
        assertEquals(Long.valueOf(s2.end), loaded.resolvedScrollStarts.get(2));
        Sample4AuthoritativeTimeline.SceneSchedule loadedS1 = loaded.scene(1);
        assertNotNull(loadedS1);
        assertEquals(s1.start + 1350L, loadedS1.page.beats.get(0).labelAt);
        assertEquals(Sample4WordSyncPlan.MODE_VOSK_EXACT, loadedS1.page.beats.get(0).alignmentSource);
    }

    @Test
    public void legacyV1023MetadataFallsBackHonestlyToReconstructedTimeline() throws Exception {
        JSONObject finalVid = new JSONObject()
            .put("renderMode", Sample4PagePlan.MODE)
            .put("durationMs", 10000L)
            .put("sceneTimeline", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 1).put("startMs", 0L).put("endMs", 5000L)
                    .put("estimatedSpeechStartMs", 400L).put("estimatedSpeechEndMs", 4400L))
                .put(new JSONObject().put("sceneNumber", 2).put("startMs", 5000L).put("endMs", 10000L)
                    .put("estimatedSpeechStartMs", 5300L).put("estimatedSpeechEndMs", 9500L)))
            .put("embeddedTextHandling", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 1).put("suppressDuplicateNativeLabel", true)));

        Sample4AuthoritativeTimeline.LoadedTimeline loaded =
            Sample4AuthoritativeTimeline.loadFromFinalMeta(finalVid, Arrays.asList(1, 2));

        assertFalse(loaded.isAuthoritative());
        assertEquals(Sample4AuthoritativeTimeline.SOURCE_RECONSTRUCTED_LEGACY, loaded.source);
        assertTrue(loaded.isHeadingSuppressed(1));
        assertFalse(loaded.isHeadingSuppressed(2));
        assertEquals(400L, loaded.speechWindowsByScene.get(1)[0]);
        assertEquals(4400L, loaded.speechWindowsByScene.get(1)[1]);
    }

    @Test
    public void effectiveLabelAtAndSuppressedHeadingAlignVerifierWithRenderer() {
        LocalFinalEditPlan.Scene scene5 = new LocalFinalEditPlan.Scene(5, 24000L, 29000L, 5000L);
        Sample4MotionPlan.Beat voskBeat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.CALENDAR, "समय सीमा", 0,
            25800L, 26500L, 26600L, false, 28200L,
            Sample4WordSyncPlan.MODE_VOSK_EXACT, 25800L, 28100L, 15L, 0.95, 0, 1
        );
        Sample4MotionPlan.Beat nonVoskBeat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.CALENDAR, "समय सीमा", 0,
            25800L, 26500L, 26600L, false, 28200L,
            Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED, 25800L, 28100L, 0L, 0.0, -1, -1
        );
        Sample4MotionPlan.Page voskPage = new Sample4MotionPlan.Page("शीर्षक", 24700L, Collections.singletonList(voskBeat));
        long[] staleSourceLabels = new long[]{24900L};

        // Vosk beat must override stale source labelAt.
        assertEquals(26600L, Sample4PagePlan.effectiveLabelAt(voskBeat, null, 0));

        // When heading is suppressed, sampling MUST skip the premature headingAt (~24933ms)
        // and start after the real Vosk beat label fade (~26600ms+).
        List<Long> suppressedSamples = Sample4EncodedVisualVerifier.sampleTimestampsForScene(
            scene5, voskPage, null, 28860L, true, staleSourceLabels
        );
        List<Long> unsuppressedSamples = Sample4EncodedVisualVerifier.sampleTimestampsForScene(
            scene5, voskPage, null, 28860L, false, staleSourceLabels
        );

        assertTrue("Suppressed heading must not sample before real Vosk label onset: got " + suppressedSamples.get(0),
            suppressedSamples.get(0) >= 26600L);
        assertTrue("Unsuppressed heading starts much earlier: " + unsuppressedSamples.get(0),
            unsuppressedSamples.get(0) < suppressedSamples.get(0));
        // Non-Vosk beat still uses beat.labelAt when source is null.
        assertEquals(26600L, Sample4PagePlan.effectiveLabelAt(nonVoskBeat, null, 0));
    }

    @Test
    public void scene5ReproductionDistinguishesTimingMismatchDelayedRevealMmrAndGenuineBlank() {
        List<Sample4EncodedVisualVerifier.FrameSampleResult> initial = Arrays.asList(
            exactSample(24933L, 24933L, blankWhiteMetrics()),
            exactSample(25066L, 25066L, blankWhiteMetrics()),
            exactSample(26900L, 26900L, blankWhiteMetrics())
        );
        List<Sample4EncodedVisualVerifier.FrameSampleResult> probesWithLateExactVisible = Arrays.asList(
            exactSample(27200L, 27200L, blankWhiteMetrics()),
            exactSample(28400L, 28400L, visibleInfographicMetrics()),
            exactSample(28833L, 28833L, visibleInfographicMetrics())
        );

        // 1. Legacy reconstructed timeline + exact visible late frames => TIMING_PLAN_MISMATCH (no blind re-render!)
        Sample4EncodedVisualVerifier.SceneVerificationResult legacyRes =
            Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                5, 1, 24933L, 24933L, 28860L, initial, probesWithLateExactVisible, false
            );
        assertFalse(legacyRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH, legacyRes.failureClass);
        assertEquals(28400L, legacyRes.actualOnsetMs);
        assertFalse("Must NOT re-render parts on TIMING_PLAN_MISMATCH",
            Sample4EncodedVisualVerifier.isRecoverableByPartRepair(legacyRes.failureClass));

        // 2. Authoritative timeline + exact visible late frames => DELAYED_REVEAL (eligible for selective repair!)
        Sample4EncodedVisualVerifier.SceneVerificationResult delayedRes =
            Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                5, 1, 24933L, 24933L, 28860L, initial, probesWithLateExactVisible, true
            );
        assertFalse(delayedRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_DELAYED_REVEAL, delayedRes.failureClass);
        assertEquals(28400L, delayedRes.actualOnsetMs);
        assertEquals(28400L - 24933L, delayedRes.onsetDelayMs);
        assertTrue(Sample4EncodedVisualVerifier.isRecoverableByPartRepair(delayedRes.failureClass));

        // 3. Unverified MMR frame (ptsVerified == false) must NEVER be accepted as exact visible onset!
        List<Sample4EncodedVisualVerifier.FrameSampleResult> mmrOnly = Collections.singletonList(
            mmrUnverifiedSample(28833L, 28833L, visibleInfographicMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult mmrRes =
            Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                5, 1, 24933L, 24933L, 28860L, initial, mmrOnly, false
            );
        assertFalse(mmrRes.passed());
        assertEquals(-1L, mmrRes.actualOnsetMs);
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_EMPTY, mmrRes.status);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT, mmrRes.failureClass);

        // 4. All-blank exact-PTS probes across entire scene => genuine empty content failure.
        List<Sample4EncodedVisualVerifier.FrameSampleResult> allBlankProbes = Arrays.asList(
            exactSample(26000L, 26000L, blankWhiteMetrics()),
            exactSample(27500L, 27500L, blankWhiteMetrics()),
            exactSample(28833L, 28833L, blankWhiteMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult genuineRes =
            Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                5, 1, 24933L, 24933L, 28860L, initial, allBlankProbes, true
            );
        assertFalse(genuineRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_EMPTY, genuineRes.status);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT, genuineRes.failureClass);
    }

    @Test
    public void fullSceneFailureCollectionAndSelectiveRecoveryContract() throws Exception {
        Sample4EncodedVisualVerifier.SceneVerificationResult passS1 =
            new Sample4EncodedVisualVerifier.SceneVerificationResult(
                1, 1, 100L, 4000L, Sample4EncodedVisualVerifier.STATUS_PASS, true,
                Collections.singletonList(exactSample(100L, 100L, visibleInfographicMetrics())), "OK");
        Sample4EncodedVisualVerifier.SceneVerificationResult failS5 =
            new Sample4EncodedVisualVerifier.SceneVerificationResult(
                5, 1, 24933L, 28860L, Sample4EncodedVisualVerifier.STATUS_FAIL_MISSING_REVEAL, false,
                Collections.singletonList(exactSample(24933L, 24933L, blankWhiteMetrics())), "delayed",
                1, 1, 1, 1, 1, 0, 1, Sample4EncodedVisualVerifier.FAIL_CLASS_DELAYED_REVEAL,
                "CAL_OK", 24933L, 28400L, 3467L, true, 6);
        Sample4EncodedVisualVerifier.SceneVerificationResult failS90 =
            new Sample4EncodedVisualVerifier.SceneVerificationResult(
                90, 4, 410000L, 415000L, Sample4EncodedVisualVerifier.STATUS_FAIL_EMPTY, false,
                Collections.singletonList(exactSample(410000L, 410000L, blankWhiteMetrics())), "empty",
                1, 1, 1, 1, 1, 0, 1, Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT,
                "CAL_OK", 410000L, -1L, -1L, true, 6);

        List<Sample4EncodedVisualVerifier.SceneVerificationResult> allResults =
            Arrays.asList(passS1, failS5, failS90);
        List<Integer> affectedParts = Sample4EncodedVisualVerifier.computeAffectedParts(allResults);
        assertEquals(Arrays.asList(1, 4), affectedParts);

        Sample4EncodedVisualVerifier.VerificationReport report =
            new Sample4EncodedVisualVerifier.VerificationReport(
                Sample4EncodedVisualVerifier.VERIFIER_VERSION,
                Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
                133, 131, 3, 0, 0, 0, 2, false,
                Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT,
                false, 400, 400, 400, 400, 400, 394, 6,
                Collections.singletonList("Two scenes failed across parts 1 and 4"),
                Arrays.asList(failS5, failS90),
                affectedParts,
                Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE
            );

        JSONObject rj = report.toJson();
        assertEquals(2, rj.getInt("failedSceneCount"));
        assertEquals(2, rj.getInt("affectedPartCount"));
        assertEquals(Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE, rj.getString("timelineSource"));
        assertEquals(Arrays.asList(1, 4), Sample4FinalVerificationContract.extractAffectedParts(rj));
        assertTrue(Sample4FinalVerificationContract.allFailuresRecoverable(rj));
        String summary = Sample4FinalVerificationContract.summarizeFailedScenes(rj);
        assertTrue(summary.contains("S5(P1,DELAYED_REVEAL"));
        assertTrue(summary.contains("S90(P4,GENUINE_RENDER_CONTENT_FAILURE"));

        // Any TIMING_PLAN_MISMATCH or systemic flag MUST disable automatic part re-rendering.
        JSONObject mismatchReport = new JSONObject(rj.toString());
        mismatchReport.getJSONArray("failedScenes").getJSONObject(0)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH);
        assertFalse(Sample4FinalVerificationContract.allFailuresRecoverable(mismatchReport));

        JSONObject systemicReport = new JSONObject(rj.toString()).put("systemicFailureDetected", true);
        assertFalse(Sample4FinalVerificationContract.allFailuresRecoverable(systemicReport));
    }

    @Test
    public void step9DashboardCounterHelpersParseLiveSceneImagesAndParts() throws Exception {
        JSONArray images = new JSONArray();
        String validSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        for (int i = 1; i <= 133; i++) {
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("relativePath", "images/s" + i + ".png")
                .put("sha256", validSha));
        }
        assertEquals(133, AndroidYouTubeStepExecutor.countVerifiedImages(new JSONObject().put("generatedImages", images)));
        assertEquals(0, AndroidYouTubeStepExecutor.countVerifiedImages(new JSONObject()));
        assertEquals(5, AndroidYouTubeStepExecutor.parseVerifySceneNumber("VERIFY_SCENE_5_OF_133"));
        assertEquals(133, AndroidYouTubeStepExecutor.parseVerifySceneNumber("VERIFY_SCENE_133_OF_133"));
        assertEquals(-1, AndroidYouTubeStepExecutor.parseVerifySceneNumber("OTHER_ACTION"));
        assertEquals(1, AndroidYouTubeStepExecutor.parseVerifiedPartsCount("VERIFIED_PARTS_1_OF_5"));
        assertEquals(5, AndroidYouTubeStepExecutor.parseVerifiedPartsCount("VERIFIED_PARTS_5_OF_5"));
        assertEquals(-1, AndroidYouTubeStepExecutor.parseVerifiedPartsCount("NONE"));
    }

    @Test
    public void versionConstantsHtmlSyncAndGradleHygieneMatchV1025() throws Exception {
        assertEquals("V1027", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1027, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1527, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1527", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals(1518, JarvisVersionInfo.MIN_DISTRIBUTED_VERSION_CODE);

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1027"));

        String exporterSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue("V1021 checkpoint key must remain preserved",
            exporterSrc.contains("sample4-long-global-v7-1021"));
        assertTrue("Step 8 must emit V1027 ready action",
            exporterSrc.contains("SAMPLE3D_V17_1027_READY_"));
        assertTrue("Exporter must implement selective part repair",
            exporterSrc.contains("repairAffectedParts("));

        String gitignore = new String(Files.readAllBytes(new File(root, ".gitignore").toPath()), StandardCharsets.UTF_8);
        assertTrue(gitignore.contains(".gradle/"));
        assertTrue(gitignore.contains("app/build/"));
    }
}
