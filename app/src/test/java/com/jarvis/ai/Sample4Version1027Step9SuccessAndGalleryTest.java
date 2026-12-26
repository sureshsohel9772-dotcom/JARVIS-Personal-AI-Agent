package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1027 Step 9 Success Routing, Evidence Gap Reporting & Gallery Publication Regression Suite:
 * - Reproduces the Moto G96 V1026 scenario (133/133 validated, 0 failed, affectedParts=[],
 *   failureClass=NONE, timelineSource=MIGRATED_LEGACY_RENDER_TRACES):
 *   1) When all underlying pixel/PTS/calibration counters pass even with stale finalMp4Verified=false,
 *      routes to REVERIFY_VERIFIED with normalizedPassFlag=true and code=OK.
 *   2) When encodedPixelVerifiedScenes < 133 even with 0 failed scenes and failureClass=NONE,
 *      routes to REVERIFY_EVIDENCE_INCOMPLETE with explicit SAMPLE_EVIDENCE_INCOMPLETE (never NONE)
 *      and recoveryAction=NONE (no blind re-rendering, no fabricated PASS).
 * - Verifies SceneVerificationResult.evidenceGapReason() and VerificationReport JSON serialization.
 * - Verifies genuine failures still route to REVERIFY_RETRYABLE_RECOVERY and systemic faults to HALT_SYSTEMIC.
 * - Verifies Step 9 completion cleanup hooks, Gallery publication contract (Movies/JARVIS/, duplicate
 *   prevention, stale IS_PENDING recovery, size + SHA-256 + readability verification), version constants,
 *   checkpoint preservation, byte-identical HTML sync, and dashboard UI fields.
 */
public class Sample4Version1027Step9SuccessAndGalleryTest {

    private static JSONObject base133SceneReport(int pixelVerified, boolean finalMp4Verified,
                                                 String timingBasis, int decoded, int exactPts,
                                                 int acceptedPts, int calibrated, int failedSamples,
                                                 String calStatus, String failureClass) throws Exception {
        return new JSONObject()
            .put("verifierVersion", "V1027")
            .put("timingBasis", timingBasis)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_MIGRATED_LEGACY_TRACES)
            .put("totalScenesValidated", 133)
            .put("encodedPixelVerifiedScenes", pixelVerified)
            .put("failedSceneCount", 0)
            .put("failedScenes", new JSONArray())
            .put("affectedParts", new JSONArray())
            .put("remainingUnresolvedErrors", 0)
            .put("finalMp4Verified", finalMp4Verified)
            .put("systemicFailureDetected", false)
            .put("failureClass", failureClass)
            .put("calibrationStatus", calStatus)
            .put("decodedSamples", decoded)
            .put("exactPtsConfirmedSamples", exactPts)
            .put("acceptedPtsSamples", acceptedPts)
            .put("colorCalibratedSamples", calibrated)
            .put("failedSamples", failedSamples);
    }

    @Test
    public void zeroFailedScenesWithCleanEvidenceRoutesToVerifiedEvenIfFlagWasStale() throws Exception {
        JSONObject report = base133SceneReport(
            133, false, Sample4QualityReport.TIMING_BASIS_PLANNED,
            399, 399, 399, 399, 0,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);

        Sample4FinalVerificationContract.ReverifyDecision decision =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(report, 133);

        assertTrue(decision.isVerified());
        assertEquals(Sample4FinalVerificationContract.REVERIFY_VERIFIED, decision.status);
        assertEquals(Sample4FinalVerificationContract.CODE_OK, decision.code);
        assertEquals(Sample4FinalVerificationContract.RECOVERY_ACTION_NONE, decision.recoveryAction);
        assertTrue("Stale finalMp4Verified/timingBasis flag should be flagged for normalization",
            decision.normalizedPassFlag);
        assertTrue(decision.detail.contains("133/133"));
        assertTrue(decision.detail.contains("MIGRATED_LEGACY_RENDER_TRACES"));
    }

    @Test
    public void zeroFailedScenesWithCleanEvidenceAndTrueFlagDoesNotNormalize() throws Exception {
        JSONObject report = base133SceneReport(
            133, true, Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
            399, 399, 399, 399, 0,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);

        Sample4FinalVerificationContract.ReverifyDecision decision =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(report, 133);

        assertTrue(decision.isVerified());
        assertFalse(decision.normalizedPassFlag);
        assertEquals(Sample4FinalVerificationContract.CODE_OK, decision.code);
    }

    @Test
    public void zeroFailedScenesWithIncompletePixelEvidenceNeverReportsNoneOrFabricatesPass() throws Exception {
        // Exact Moto G96 V1026 failure shape: 133 validated, 0 failed, affectedParts=[], failureClass=NONE,
        // but 120/133 pixelVerified due to unverified PTS/MMR fallback samples.
        JSONObject report = base133SceneReport(
            120, false, Sample4QualityReport.TIMING_BASIS_PLANNED,
            399, 360, 360, 399, 0,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE)
            .put("evidenceGapCount", 13);

        Sample4FinalVerificationContract.ReverifyDecision decision =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(report, 133);

        assertFalse(decision.isVerified());
        assertEquals(Sample4FinalVerificationContract.REVERIFY_EVIDENCE_INCOMPLETE, decision.status);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_EVIDENCE_INCOMPLETE, decision.code);
        assertFalse("Decision code must never be NONE", "NONE".equals(decision.code));
        assertEquals("Incomplete decoder evidence must not trigger blind part re-render",
            Sample4FinalVerificationContract.RECOVERY_ACTION_NONE, decision.recoveryAction);
        assertTrue(decision.detail.contains("pixelVerified=120/133"));
        assertTrue(decision.detail.contains("evidenceGapScenes=13"));
        assertTrue(decision.detail.contains("exactPts=360"));
    }

    @Test
    public void zeroFailedScenesWithMissingCalibrationOrZeroDecodedReportsSpecificCode() throws Exception {
        JSONObject badCal = base133SceneReport(
            133, false, Sample4QualityReport.TIMING_BASIS_PLANNED,
            399, 399, 399, 399, 0,
            Sample4EncodedVisualVerifier.CALIBRATION_NOT_RUN,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);
        Sample4FinalVerificationContract.ReverifyDecision dCal =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(badCal, 133);
        assertFalse(dCal.isVerified());
        assertFalse("NONE".equals(dCal.code));
        assertTrue(dCal.detail.contains("DECODER_CALIBRATION_PASS"));

        JSONObject zeroDec = base133SceneReport(
            133, false, Sample4QualityReport.TIMING_BASIS_PLANNED,
            0, 0, 0, 0, 0,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);
        Sample4FinalVerificationContract.ReverifyDecision dZero =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(zeroDec, 133);
        assertFalse(dZero.isVerified());
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_EVIDENCE_INCOMPLETE, dZero.code);
    }

    @Test
    public void genuineFailureAndSystemicFaultKeepDistinctRouting() throws Exception {
        JSONObject genuine = new JSONObject()
            .put("verifierVersion", "V1027")
            .put("timingBasis", Sample4QualityReport.TIMING_BASIS_PLANNED)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE)
            .put("totalScenesValidated", 133)
            .put("encodedPixelVerifiedScenes", 132)
            .put("failedSceneCount", 1)
            .put("remainingUnresolvedErrors", 1)
            .put("finalMp4Verified", false)
            .put("systemicFailureDetected", false)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT)
            .put("affectedParts", new JSONArray().put(1))
            .put("failedScenes", new JSONArray().put(
                new JSONObject()
                    .put("sceneNumber", 5)
                    .put("partNumber", 1)
                    .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT)
                    .put("actualOnsetMs", -1L)));

        Sample4FinalVerificationContract.ReverifyDecision dGen =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(genuine, 133);
        assertFalse(dGen.isVerified());
        assertEquals(Sample4FinalVerificationContract.REVERIFY_RETRYABLE_RECOVERY, dGen.status);
        assertEquals(Sample4FinalVerificationContract.RECOVERY_ACTION_REPAIR_GENUINE_DEFECT, dGen.recoveryAction);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_GENUINE_CONTENT, dGen.code);

        JSONObject systemic = new JSONObject()
            .put("systemicFailureDetected", true)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION);
        Sample4FinalVerificationContract.ReverifyDecision dSys =
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(systemic, 133);
        assertFalse(dSys.isVerified());
        assertEquals(Sample4FinalVerificationContract.REVERIFY_HALT_SYSTEMIC, dSys.status);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION, dSys.code);
    }

    @Test
    public void evidenceGapReasonAndVerificationReportJsonExposeSpecificGaps() throws Exception {
        Sample4EncodedVisualVerifier.SceneVerificationResult gapScene =
            new Sample4EncodedVisualVerifier.SceneVerificationResult(
                11, 1, 63000L, 67000L,
                Sample4EncodedVisualVerifier.STATUS_PASS,
                false,
                Collections.emptyList(),
                "MMR fallback on sample 2",
                3, 3, 2, 2, 3, 3, 0,
                Sample4EncodedVisualVerifier.FAIL_CLASS_NONE,
                "BT601_LIMITED");

        String reason = gapScene.evidenceGapReason();
        assertTrue(reason.contains("S11(P1,PASS)"));
        assertTrue(reason.contains("exactPts=2/3"));
        assertTrue(reason.contains("acceptedPts=2/3"));
        assertTrue(reason.contains("MMR fallback on sample 2"));

        Sample4EncodedVisualVerifier.VerificationReport vr =
            new Sample4EncodedVisualVerifier.VerificationReport(
                "V1027", Sample4QualityReport.TIMING_BASIS_PLANNED,
                133, 132, 5, 0, 0, 0, 0, false,
                Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                Sample4EncodedVisualVerifier.FAIL_CLASS_EVIDENCE_INCOMPLETE,
                false,
                399, 399, 398, 398, 399, 399, 0,
                Collections.singletonList("EVIDENCE_GAP: " + reason),
                Collections.emptyList(),
                Collections.singletonList(1),
                Sample4AuthoritativeTimeline.SOURCE_MIGRATED_LEGACY_TRACES,
                Collections.singletonList(gapScene));

        JSONObject json = vr.toJson();
        assertEquals(1, json.getInt("evidenceGapCount"));
        JSONArray gapArr = json.getJSONArray("evidenceGapScenes");
        assertEquals(1, gapArr.length());
        assertEquals(11, gapArr.getJSONObject(0).getInt("sceneNumber"));
        assertTrue(gapArr.getJSONObject(0).getString("evidenceGapReason").contains("exactPts=2/3"));
    }

    @Test
    public void reverifyDecisionGuaranteesNonNoneFailureCodeEvenWhenInputSaysNone() {
        Sample4FinalVerificationContract.ReverifyDecision d =
            new Sample4FinalVerificationContract.ReverifyDecision(
                Sample4FinalVerificationContract.REVERIFY_FAILED_WITH_REASON,
                "NONE",
                Sample4FinalVerificationContract.RECOVERY_ACTION_NONE,
                "forced fallback test",
                false);
        assertEquals(Sample4FinalVerificationContract.CODE_ENCODED_REPORT_INCOMPLETE, d.code);
        assertFalse("NONE".equals(d.code));
    }

    @Test
    public void step9ExecutorGalleryPublisherDecoderRetryAndHtmlMatchV1027() throws Exception {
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
        assertTrue(assetHtml.contains("evCur.evidenceGapCount"));
        assertTrue(assetHtml.contains("finalVid.currentVerificationFailureReason"));

        String executorSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java"));
        assertTrue(executorSrc.contains("evaluateStep9ReverifyDecision("));
        assertTrue(executorSrc.contains("STEP9_REVERIFY_VERIFIED_"));
        assertTrue(executorSrc.contains("STEP9_REVERIFY_EVIDENCE_INCOMPLETE"));
        assertTrue(executorSrc.contains("v1027RecoveryState"));
        assertTrue(executorSrc.contains("step9Status"));
        assertTrue(executorSrc.contains("galleryPublishedAtMs"));
        assertTrue(executorSrc.contains("remove(\"lastReverifyReport\")"));
        assertTrue(executorSrc.contains("remove(\"lastVerificationError\")"));

        String serviceSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/LocalFinalVideoService.java"));
        assertTrue(serviceSrc.contains("evaluateStep9ReverifyDecision("));
        assertTrue(serviceSrc.contains("SUPERSEDED_BY_V1028_REVERIFY_SCAN"));
        assertTrue(serviceSrc.contains("currentVerificationFailureReason"));
        assertTrue(serviceSrc.contains("decision.normalizedPassFlag"));

        String readerSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AndroidDecodedFrameReader.java"));
        assertTrue("Decoder reader must retry once before falling back to MMR",
            readerSrc.contains("releaseDecoder()") && readerSrc.contains("decodeClusterExact("));

        String pubSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/LocalFinalVideoPublisher.java"));
        assertTrue(pubSrc.contains("Movies/JARVIS/"));
        assertTrue(pubSrc.contains("stalePendingToClean"));
        assertTrue(pubSrc.contains("IS_PENDING"));
        assertTrue(pubSrc.contains("isPlaybackAccessible("));
        assertTrue(pubSrc.contains("Published SHA-256 mismatch"));
        assertTrue(pubSrc.contains("GALLERY_REUSED_VERIFIED"));

        String exporterSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java"));
        assertTrue(exporterSrc.contains("sample4-long-global-v7-1021"));
        assertTrue(exporterSrc.contains("SAMPLE3D_V17_1028_READY_"));
        assertTrue(exporterSrc.contains("evidenceGapScenes"));

        String taskEngineSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/TaskEngine.java"));
        assertTrue(taskEngineSrc.contains("progressPercent = 100"));
        assertTrue(taskEngineSrc.contains("TaskState.COMPLETED"));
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
}
