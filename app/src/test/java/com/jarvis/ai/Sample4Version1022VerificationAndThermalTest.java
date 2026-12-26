package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1022 Long Video Encoded Visual Verification, Automatic Recovery & Thermal Protection
 * JVM regression suite.
 *
 * NOTE: These are fast pure-Java JVM unit & simulation tests — they do NOT execute Android
 * hardware MediaCodec H.264 decoding/encoding on a physical Moto G96 Android 16 device.
 */
public class Sample4Version1022VerificationAndThermalTest {

    private static File resolveProjectRoot() throws Exception {
        File dir = new File(".").getCanonicalFile();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (new File(dir, "index.html").isFile() && new File(dir, "app/build.gradle").isFile()) {
                return dir;
            }
            dir = dir.getParentFile();
        }
        return new File(".").getCanonicalFile();
    }

    private static int[] whiteCanvas(int w, int h) {
        int[] px = new int[w * h];
        Arrays.fill(px, 0xFFFFFFFF);
        return px;
    }

    private static Sample4EncodedVisualVerifier.PixelMetrics visibleMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 320, 0.032, 0.014, 0.012, 0.94);
    }

    private static Sample4EncodedVisualVerifier.PixelMetrics blankMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 2, 0.0002, 0.0, 0.0, 0.999);
    }

    private static Sample4EncodedVisualVerifier.PixelMetrics corruptBlackMetrics() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 10_000, 1.0, 1.0, 0.0, 0.0);
    }

    @Test
    public void scene11Exact63233To69240PlansMultiFrameSettledSamplesInsideBounds() {
        // Reproduce exact Moto G96 V1021 Scene 11 window: firstSettled=63233ms, scroll=69240ms (6007ms).
        LocalFinalEditPlan.Scene s11 = new LocalFinalEditPlan.Scene(11, 63_000L, 69_600L, 6_600L);
        Sample4MotionPlan.Beat b = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.EARNINGS, "कमाई", 0, 63_233L, 64_100L, 63_233L,
            false, 68_900L, Sample4WordSyncPlan.MODE_VOSK_EXACT, 63_233L, 68_900L, 0L, 0.95, 0, 2
        );
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("", 63_233L, Collections.singletonList(b));
        long scroll = 69_240L;

        List<Long> samples = Sample4EncodedVisualVerifier.sampleTimestampsForScene(s11, page, null, scroll);
        assertTrue("Long 6-second scene must inspect multiple settled frames (got " + samples + ")",
            samples.size() >= 3 && samples.size() <= 4);
        long expectedFirst = Sample4PagePlan.frameAtOrAfter(63_233L + Sample4PagePlan.labelFadeMs(scroll, 63_233L));
        assertEquals("First sample must match frame-quantized settled post-fade frame", expectedFirst, (long) samples.get(0));
        long lastPreScroll = Sample4PagePlan.lastPreScrollFrameMs(scroll);
        assertEquals("Last sample must be exact last pre-scroll frame", lastPreScroll, (long) samples.get(samples.size() - 1));
        for (long t : samples) {
            assertTrue("Sample must never enter transition >= scroll", t < scroll);
            assertTrue("Sample must be >= scene.start", t >= s11.start);
        }
    }

    @Test
    public void globalToLocalRenderPartTimestampMappingAcrossFivePartsIsExact() {
        List<Long> durs = new ArrayList<>();
        List<Integer> nums = new ArrayList<>();
        List<String> scripts = new ArrayList<>();
        for (int i = 1; i <= 133; i++) {
            nums.add(i);
            scripts.add("यह दृश्य " + i + " है।");
            durs.add(i == 133 ? 623_300L - 132L * 4686L : 4686L);
        }
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(nums, scripts, durs, null);
        List<LongVideoExportPlan.Part> parts = LongVideoExportPlan.parts(plan);
        assertEquals("Expected 5 render parts for 623.3s video", 5, parts.size());

        Sample4EncodedVisualVerifier.PartFrameRef ref11 =
            Sample4EncodedVisualVerifier.mapGlobalToPart(63_233L, parts);
        assertEquals("Scene 11 at 63233ms must belong to Part 1", 1, ref11.partNumber);
        assertEquals(63_233L - ref11.partStartMs, ref11.localMs);
        assertEquals(ref11.localMs * 1000L, ref11.localPtsUs);

        // Check exact boundary between Part 1 and Part 2 never duplicates or drops frames.
        long seam = parts.get(0).end;
        assertEquals(1, Sample4EncodedVisualVerifier.mapGlobalToPart(seam - 1L, parts).partNumber);
        Sample4EncodedVisualVerifier.PartFrameRef seamStart =
            Sample4EncodedVisualVerifier.mapGlobalToPart(seam, parts);
        assertEquals(2, seamStart.partNumber);
        assertEquals(0L, seamStart.localMs);
    }

    @Test
    public void ptsValidationRejectsWrongKeyframesPreviousScenesAndTransitionFrames() {
        long sceneStart = 63_000L, scrollStart = 69_240L, requested = 63_233L;
        assertTrue("Exact frame PTS must pass",
            Sample4EncodedVisualVerifier.isPtsAcceptable(requested, 63_233_000L, sceneStart, scrollStart));
        assertTrue("1-frame rounding delta (33ms) must pass",
            Sample4EncodedVisualVerifier.isPtsAcceptable(requested, 63_266_000L, sceneStart, scrollStart));
        assertFalse("Distant earlier keyframe (61500ms) must FAIL",
            Sample4EncodedVisualVerifier.isPtsAcceptable(requested, 61_500_000L, sceneStart, scrollStart));
        assertFalse("Previous scene frame (62999ms) must FAIL",
            Sample4EncodedVisualVerifier.isPtsAcceptable(requested, 62_999_000L, sceneStart, scrollStart));
        assertFalse("Transition frame (>=69240ms) must FAIL",
            Sample4EncodedVisualVerifier.isPtsAcceptable(69_200L, 69_240_000L, sceneStart, scrollStart));
    }

    @Test
    public void sparseWhiteBackgroundNavyAndCyanArtworkPassesWhileEmptyAndBlackFail() {
        int w = 480, h = 270;
        // 1. Pure white frame -> genuinely blank!
        int[] blank = whiteCanvas(w, h);
        Sample4EncodedVisualVerifier.PixelMetrics blankM =
            Sample4EncodedVisualVerifier.analyzeArgbPixels(blank, w, h, 2);
        assertTrue(blankM.isGenuinelyBlank());
        assertFalse(blankM.hasVisibleContent());

        // 2. Sparse editorial white-background infographic: thin navy #15365B outline + light cyan #B5E6F5 fill.
        int[] sparse = whiteCanvas(w, h);
        for (int x = 180; x <= 260; x++) {
            sparse[120 * w + x] = 0xFF15365B;
            sparse[122 * w + x] = 0xFF15365B;
        }
        for (int y = 123; y <= 145; y++) {
            for (int x = 185; x <= 255; x++) {
                sparse[y * w + x] = 0xFFB5E6F5; // Light cyan missed by legacy min(RGB)<170 check!
            }
        }
        Sample4EncodedVisualVerifier.PixelMetrics sparseM =
            Sample4EncodedVisualVerifier.analyzeArgbPixels(sparse, w, h, 2);
        assertFalse("Sparse navy+cyan artwork must NOT be flagged blank", sparseM.isGenuinelyBlank());
        assertTrue("Sparse navy+cyan artwork must pass visibility", sparseM.hasVisibleContent());
        assertTrue("Cyan fill must be detected", sparseM.cyanFillFraction > 0.0);
        assertTrue("Navy outline must be detected", sparseM.navyOutlineFraction > 0.0);

        // 3. Corrupted black frame -> FAIL_CORRUPT_BACKGROUND!
        int[] black = new int[w * h];
        Arrays.fill(black, 0xFF000000);
        Sample4EncodedVisualVerifier.PixelMetrics blackM =
            Sample4EncodedVisualVerifier.analyzeArgbPixels(black, w, h, 2);
        assertFalse(blackM.hasValidWhiteBackground());
        assertFalse(blackM.hasVisibleContent());
    }

    @Test
    public void multiFrameEvaluationCatchesRealEmptyAndMissingRevealWhileAvoidingEdgeFalsePositive() {
        // Case A: False positive at Scene 11 edge frame (63233ms blank, next 3 frames clearly visible).
        List<Sample4EncodedVisualVerifier.FrameSampleResult> edgeSamples = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, blankMetrics(), true, true, "range=LIMITED(DECODER_OUTPUT_FORMAT)", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_366L, 63_366L, true, true, visibleMetrics(), true, true, "range=LIMITED(DECODER_OUTPUT_FORMAT)", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(66_233L, 66_233L, true, true, visibleMetrics(), true, true, "range=LIMITED(DECODER_OUTPUT_FORMAT)", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(69_233L, 69_233L, true, true, visibleMetrics(), true, true, "range=LIMITED(DECODER_OUTPUT_FORMAT)", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0)
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult edgeRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, edgeSamples);
        assertTrue("Single blank edge frame with 3 valid settled frames must recover as PASS_EDGE_TRANSIENT",
            edgeRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_PASS_EDGE_TRANSIENT, edgeRes.status);
        assertTrue(edgeRes.pixelVerified);

        // Case B: Genuine empty infographic (all frames blank) -> MUST FAIL.
        List<Sample4EncodedVisualVerifier.FrameSampleResult> allBlank = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, blankMetrics()),
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_366L, 63_366L, true, true, blankMetrics()),
            new Sample4EncodedVisualVerifier.FrameSampleResult(66_233L, 66_233L, true, true, blankMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult emptyRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, allBlank);
        assertFalse(emptyRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_EMPTY, emptyRes.status);

        // Case C: Content vanishes before scroll (last pre-scroll frame empty) -> MUST FAIL.
        List<Sample4EncodedVisualVerifier.FrameSampleResult> vanished = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, visibleMetrics()),
            new Sample4EncodedVisualVerifier.FrameSampleResult(66_233L, 66_233L, true, true, visibleMetrics()),
            new Sample4EncodedVisualVerifier.FrameSampleResult(69_233L, 69_233L, true, true, blankMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult vanishedRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, vanished);
        assertFalse(vanishedRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_MISSING_REVEAL, vanishedRes.status);

        // Case D: All frames returned wrong PTS -> FAIL_PTS_MISMATCH.
        List<Sample4EncodedVisualVerifier.FrameSampleResult> badPts = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 61_000L, true, false, visibleMetrics()),
            new Sample4EncodedVisualVerifier.FrameSampleResult(66_233L, 61_000L, true, false, visibleMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult ptsRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, badPts);
        assertFalse(ptsRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_PTS_MISMATCH, ptsRes.status);

        // Case E: Corrupt black frame -> FAIL_CORRUPT_BACKGROUND.
        List<Sample4EncodedVisualVerifier.FrameSampleResult> black = Collections.singletonList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, corruptBlackMetrics())
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult bgRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, black);
        assertFalse(bgRes.passed());
        assertEquals(Sample4EncodedVisualVerifier.STATUS_FAIL_CORRUPT_BG, bgRes.status);
    }

    @Test
    public void thermalControllerHysteresisPausesAtSevereWaitsForTwoSafeChecksAndRespectsCancel() throws Exception {
        String[] sequence = new String[]{"SEVERE", "SEVERE", "MODERATE", "SEVERE", "MODERATE", "LIGHT"};
        AtomicInteger idx = new AtomicInteger(0);
        List<String> events = new ArrayList<>();
        Sample4ThermalController ctrl = new Sample4ThermalController(
            () -> sequence[Math.min(idx.getAndIncrement(), sequence.length - 1)],
            ms -> {},
            100L,
            5_000L,
            2
        );
        boolean paused = ctrl.awaitSafeThermal("PART_2", () -> {}, events::add);
        assertTrue("Expected thermal pause on SEVERE", paused);
        assertEquals(1, ctrl.getPauseCount());
        assertTrue("Must emit THERMAL_COOLING_PAUSE",
            events.stream().anyMatch(e -> e.startsWith(Sample4ThermalController.STATE_COOLING_PAUSE)));
        assertTrue("Must emit THERMAL_RECOVERY_READY",
            events.stream().anyMatch(e -> e.startsWith(Sample4ThermalController.STATE_RECOVERY_READY)));
        assertTrue("Must emit AUTO_RESUMING_RENDER",
            events.stream().anyMatch(e -> e.startsWith(Sample4ThermalController.STATE_AUTO_RESUMING)));
        assertEquals("Final safe read must be LIGHT after hysteresis streak=2", "LIGHT", ctrl.getLastThermalLevel());

        // Cancellation must interrupt thermal cooling immediately.
        Sample4ThermalController cancelCtrl = new Sample4ThermalController(
            () -> "CRITICAL", ms -> {}, 100L, 10_000L, 2
        );
        try {
            cancelCtrl.awaitSafeThermal("PART_3", () -> { throw new InterruptedException("user_cancelled"); }, null);
            fail("Expected InterruptedException on cancel");
        } catch (InterruptedException expected) {
            assertEquals("user_cancelled", expected.getMessage());
        }
    }

    @Test
    public void encodedVerificationReportIntegratesHonestlyIntoQualityReportAndVersionContractsMatchV1022() throws Exception {
        Sample4EncodedVisualVerifier.VerificationReport vr = new Sample4EncodedVisualVerifier.VerificationReport(
            Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
            133, 133, 4, 1, 1, 2, 0, true,
            Collections.singletonList("Part 1 recovered on retry 1 (deterministicFallback=true)")
        );
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Collections.singletonList(11),
            Collections.singletonList("मेहनत और सही योजना से सफलता मिलती है।"),
            Collections.singletonList(6_600L),
            null
        );
        Sample4QualityReport qr = Sample4QualityReport.evaluate(
            plan,
            Collections.singletonList("मेहनत और सही योजना से सफलता मिलती है।"),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        ).withEncodedVerificationReport(vr).withPackageVersion(1525, "1.0.1525");

        JSONObject j = qr.toJson();
        assertEquals("V1025", j.getString("engineVersion"));
        assertEquals(1525, j.getInt("packageVersionCode"));
        assertEquals("1.0.1525", j.getString("packageVersionName"));
        assertEquals(Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL, j.getString("timingBasis"));
        assertTrue(j.getString("verificationNote").contains("Decoded MP4 pixel inspection"));
        assertTrue(j.has("encodedVerification"));
        JSONObject ev = j.getJSONObject("encodedVerification");
        assertEquals(4, ev.getInt("verifiedPartsReused"));
        assertEquals(1, ev.getInt("partsRegenerated"));
        assertEquals(2, ev.getInt("thermalPauses"));
        assertTrue(ev.getBoolean("finalMp4Verified"));
        assertTrue(j.getString("copyableReport").contains("Encoded Verify: basis=ENCODED_PIXEL_VERIFIED"));

        // Version, dashboard sync, V1021 render-part reuse compatibility, and selective recovery hooks.
        assertEquals("V1025", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1025, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1525, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertTrue(JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE > 1515);
        assertEquals(1024, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1024_1806000000000.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1024_1806000000000.mp4"));

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html files must stay byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1025"));
        assertTrue(assetHtml.contains("qr.encodedVerification"));

        String exporter = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue("Must preserve V1021 checkpoint key so 5 verified render parts are reused",
            exporter.contains("sample4-long-global-v7-1021"));
        assertTrue("Must use AndroidDecodedFrameReader for exact PTS verification",
            exporter.contains("AndroidDecodedFrameReader"));
        assertTrue("Must integrate bounded single-part recovery retries",
            exporter.contains("MAX_PART_RETRIES"));
        assertTrue("Must integrate Sample4ThermalController hysteresis pause/resume",
            exporter.contains("thermalController.awaitSafeThermal"));
    }
}
