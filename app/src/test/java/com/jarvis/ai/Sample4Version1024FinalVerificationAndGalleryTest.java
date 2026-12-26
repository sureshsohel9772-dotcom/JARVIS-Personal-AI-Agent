package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1024 regression tests:
 * 1. Unified Step 8 / Step 9 verification contract (V1023 structured report + legacy compatibility)
 * 2. Sample4QualityReport copy-builders preserve encodedVerificationReport & preflightReport
 * 3. Step 9 recovers valid existing V1023 MP4 WITHOUT re-render (triggers re-verify only on missing report)
 * 4. Precise error codes for invalid text, hash mismatch, input signature mismatch, artwork change,
 *    incomplete scene verification, invalid scene order, and Gallery publish failure
 * 5. Honest 22ms A/V drift reporting (withinTenMsSync=false, withinOneFrameSync=true)
 * 6. Android 16 MediaStore Gallery publisher contract & Resume duplicate prevention
 * 7. Full 133-scene Step 8 -> Step 9 contract + version/HTML sync + V1021 checkpoint preservation
 */
public class Sample4Version1024FinalVerificationAndGalleryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static Sample4EncodedVisualVerifier.VerificationReport validV1023Report(int sceneCount) {
        int samples = sceneCount * 4;
        return new Sample4EncodedVisualVerifier.VerificationReport(
            Sample4YuvColorConverter.VERIFIER_VERSION,
            Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
            sceneCount, sceneCount, 5, 0, 0, 1, 0, true,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE,
            false,
            samples, samples, samples, samples, samples, samples, 0,
            Collections.singletonList("Calibration PASS")
        );
    }

    private static JSONObject validNativeMeta(int sceneCount, String visualCheck, JSONObject encodedVerification) throws Exception {
        JSONArray adaptive = new JSONArray();
        for (int i = 1; i <= sceneCount; i++) adaptive.put(i);
        JSONObject m = new JSONObject()
            .put("source", LocalFinalVideoService.SOURCE)
            .put("renderMode", Sample4PagePlan.MODE)
            .put("engineVersion", "V1023")
            .put("engineVersionCode", 1023)
            .put("visualTextSource", "NATIVE_SCRIPT_KEY_PHRASES")
            .put("artworkTextCheck", "ORIGINAL_ARTWORK_OCR_ADVISORY_NATIVE_LABELS")
            .put("sourceArtworkPolicy", "ALL_SOURCE_PARTS_RETAINED_SUPPLEMENT_ONLY_EMPTY_ALIGNED_CELL")
            .put("adaptiveArtworkScenes", adaptive)
            .put("nativeRecoveryScenes", new JSONArray())
            .put("artworkOcrWarnings", new JSONArray())
            .put("encodedVisualCheck", visualCheck);
        if (encodedVerification != null) {
            m.put("encodedVerification", encodedVerification);
        }
        return m;
    }

    private static File writeDummyFile(File dir, String name, String content) throws Exception {
        dir.mkdirs();
        File f = new File(dir, name);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    private static ProjectRepository setupProject(File root, String projectId, int sceneCount,
                                                  String visualCheck, JSONObject encodedVerification,
                                                  boolean includeQualityTimingBasisOnly) throws Exception {
        ProjectRepository repo = new ProjectRepository(root);
        StringBuilder fullScript = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) fullScript.append(" ");
            fullScript.append("यह दृश्य ").append(i).append(" है।");
        }
        ProjectResult attached = repo.saveProject(
            projectId, "Business Tips", fullScript.toString(),
            "vo.wav", "audio/wav", ("fake-hindi-voice-over-bytes-" + projectId).getBytes(StandardCharsets.UTF_8)
        );
        assertTrue("Project save failed: " + attached.detail, attached.ok);

        File imgDir = repo.resolveArtifactFile(projectId, "artifacts/images");
        File finalDir = repo.resolveArtifactFile(projectId, "artifacts/final");
        JSONArray images = new JSONArray();
        JSONArray scenes = new JSONArray();
        JSONArray adaptive = new JSONArray();
        for (int i = 1; i <= sceneCount; i++) {
            String imgName = "scene_" + i + ".png";
            File img = writeDummyFile(imgDir, imgName, "fake-image-bytes-" + i);
            String imgSha = ProjectRepository.computeSha256Hex(img);
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("relativePath", "artifacts/images/" + imgName)
                .put("sha256", imgSha));
            scenes.put(new JSONObject()
                .put("sceneNumber", i)
                .put("scriptExcerpt", "यह दृश्य " + i + " है।"));
            adaptive.put(i);
        }

        String mp4Name = "JARVIS_Final_4d3d2efc-d8c1-406f-93b5-0bf4f2d31125.mp4";
        File mp4 = writeDummyFile(finalDir, mp4Name, "valid-v1023-mp4-bytes-" + projectId);
        String mp4Sha = ProjectRepository.computeSha256Hex(mp4);

        JSONObject meta = validNativeMeta(sceneCount, visualCheck, encodedVerification)
            .put("inputRoute", LocalFinalVideoService.NATIVE_ROUTE)
            .put("fileName", mp4Name)
            .put("relativePath", "artifacts/final/" + mp4Name)
            .put("sha256", mp4Sha)
            .put("originalVoiceOverSha256", attached.project.voiceOverSha256)
            .put("narrationDurationMs", 623_189L)
            .put("voiceOverDurationMs", 623_189L)
            .put("durationMs", 623_189L)
            .put("width", 1920)
            .put("height", 1080)
            .put("hasVideoTrack", true)
            .put("hasAudioTrack", true)
            .put("sample4Profile", Sample4StyleProfile.PROFILE_ID)
            .put("sfxVolumePercent", 15)
            .put("backgroundMusicAllowed", false)
            .put("voiceOverUnchanged", true)
            .put("sceneOrderVerified", true)
            .put("measuredAvDriftMs", 22L)
            .put("withinOneFrameSync", true)
            .put("adaptiveArtworkScenes", adaptive);

        if (includeQualityTimingBasisOnly) {
            meta.put("sample3dQualityReport", new JSONObject()
                .put("timingBasis", Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL)
                .put("engineVersion", "V1023"));
        }

        assertTrue(repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneCount", sceneCount);
            art.put("scenes", scenes);
            art.put("generatedImages", images);
            art.put("videoProductionRoute", LocalFinalVideoService.NATIVE_ROUTE);
            art.put("finalExportedVideo", meta);
        }));

        // Compute exact input signature with persisted artifacts.
        ProjectResult loaded = repo.loadProject(projectId);
        JSONObject persistedArt = repo.loadWorkflowArtifacts(projectId);
        String sig = LocalFinalVideoService.outputSignature(loaded.project, persistedArt, meta);
        assertTrue(repo.updateWorkflowArtifacts(projectId, art -> {
            JSONObject cur = art.optJSONObject("finalExportedVideo");
            cur.put("inputSignature", sig);
            art.put("finalExportedVideo", cur);
        }));
        return repo;
    }

    private static ArtifactVerifier validVerifier(long durationMs) {
        return new ArtifactVerifier(new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, true, durationMs, 1920, 1080, "video/mp4", "ok");
            }
        });
    }

    @Test
    public void v1023StructuredReportAcceptedByUnifiedContractAndMigratesLegacyCheckString() throws Exception {
        JSONObject report = validV1023Report(133).toJson();
        // Even if the metadata carried the obsolete V13-V17 string, valid structured evidence passes & migrates.
        JSONObject meta = validNativeMeta(133, Sample4FinalVerificationContract.VISUAL_CHECK_LEGACY_V13_V17, report);
        Sample4FinalVerificationContract.VisualContractVerdict v =
            Sample4FinalVerificationContract.evaluateVisualContract(meta, true, 133);
        assertTrue(v.valid);
        assertFalse(v.needsReverifyExistingMp4);
        assertTrue(v.needsMetadataMigration);
        assertEquals(Sample4FinalVerificationContract.CODE_OK, v.errorCode);

        Sample4FinalVerificationContract.applyVerifiedContractMigration(meta, v.validatedReport, Sample4PagePlan.MODE);
        assertEquals(Sample4FinalVerificationContract.VISUAL_CHECK_CURRENT, meta.getString("encodedVisualCheck"));
        assertEquals(Sample4FinalVerificationContract.VISUAL_CHECK_LEGACY_V13_V17, meta.getString("legacyEncodedVisualCheck"));
        assertEquals("V1028", meta.getString("verificationContractVersion"));
        assertTrue(meta.has("encodedVerification"));
    }

    @Test
    public void v1023CurrentVisualCheckAcceptedByStep9WithoutReRenderFor133Scenes() throws Exception {
        JSONObject report = validV1023Report(133).toJson();
        ProjectRepository repo = setupProject(
            tempFolder.newFolder("p_v1023_ok"), "proj_v1023_ok", 133,
            Sample4FinalVerificationContract.VISUAL_CHECK_CURRENT, report, false);

        AndroidYouTubeStepExecutor.FinalVerificationResult res =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_v1023_ok");
        assertEquals("Unexpected wait: " + res.errorCode + " / " + res.outcome.detail,
            TaskModels.StepOutcome.Type.COMPLETED, res.outcome.type);
        assertEquals(Sample4FinalVerificationContract.CODE_OK, res.errorCode);
        assertFalse(res.needsReverifyExistingMp4);
        assertFalse(res.needsFreshRender);
    }

    @Test
    public void droppedV1023EncodedReportTriggersReverifyOnlyNeverFreshRender() throws Exception {
        // Reproduces the exact Moto G96 V1023 failure:
        // encodedVisualCheck is the current string, sample3dQualityReport has ENCODED_PIXEL_VERIFIED,
        // but nested encodedVerification was silently dropped by withSyncAndAlignmentMetrics().
        ProjectRepository repo = setupProject(
            tempFolder.newFolder("p_dropped"), "proj_dropped", 133,
            Sample4FinalVerificationContract.VISUAL_CHECK_CURRENT, null, true);

        AndroidYouTubeStepExecutor.FinalVerificationResult res =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_dropped");
        assertEquals(TaskModels.StepOutcome.Type.WAITING_USER, res.outcome.type);
        assertEquals(Sample4FinalVerificationContract.CODE_ENCODED_REPORT_MISSING, res.errorCode);
        assertEquals(Sample4FinalVerificationContract.CODE_ENCODED_REPORT_MISSING, res.outcome.waitingReason);
        assertTrue("Must signal in-place MP4 re-verification without re-render", res.needsReverifyExistingMp4);
        assertFalse("Must NEVER trigger Step 8 re-render for valid existing MP4", res.needsFreshRender);
        assertNotNull(res.resolvedFile);
        assertTrue(res.resolvedFile.isFile());
    }

    @Test
    public void sample4QualityReportPreservesEncodedVerificationAndPreflightAcrossAllCopyBuilders() throws Exception {
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Collections.singletonList(1),
            Collections.singletonList("मेहनत और सही योजना से सफलता मिलती है।"),
            Collections.singletonList(5_000L),
            null
        );
        Sample4EncodedVisualVerifier.VerificationReport vr = validV1023Report(1);
        Sample4PreflightScheduler.PreflightReport pf = new Sample4PreflightScheduler.PreflightReport(
            1, 0, 0, 0, 0, 0, 0, 0,
            Collections.emptyList(), Collections.emptyList(),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        );
        MasterAudioVideoSync.SyncReport sr = new MasterAudioVideoSync.SyncReport(
            623_189L, 623_211L, 22L, 0, 0, 0, 280, 198, false
        );

        Sample4QualityReport qr = Sample4QualityReport.evaluate(
            plan,
            Collections.singletonList("मेहनत और सही योजना से सफलता मिलती है।"),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        ).withPreflightReport(pf)
         .withEncodedVerificationReport(vr)
         .withRuntimeMetrics(138L, 2048L, 22L, 10_300L, 623_189L, 623_211L)
         .withSyncAndAlignmentMetrics(
             138L, 2048L, 10_300L, sr,
             "vosk-model-small-hi-0.22", true, "VALID", 0.95, 0.968, 600L, "LIGHT"
         )
         .withWordCoverage(1636, 1636, 1583)
         .withRenderedFrameTraces(Collections.emptyMap())
         .withPackageVersion(1524, "1.0.1524");

        JSONObject j = qr.toJson();
        assertTrue("encodedVerification must survive all copy-builders", j.has("encodedVerification"));
        assertTrue("preflight must survive all copy-builders", j.has("preflight"));
        assertEquals(Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL, j.getString("timingBasis"));
        assertEquals(1, j.getJSONObject("encodedVerification").getInt("encodedPixelVerifiedScenes"));
        // Honest 22ms A/V drift reporting: NOT <=10ms, IS <=34ms (1 frame).
        assertEquals(22L, j.getLong("measuredAvDriftMs"));
        assertFalse("22ms drift must NOT falsely claim <=10ms sync", j.getBoolean("withinTenMsSync"));
        assertTrue("22ms drift MUST honestly pass 1-frame (<=34ms) tolerance", j.getBoolean("withinOneFrameSync"));
    }

    @Test
    public void legacyMetadataCompatibilityWithoutStructuredReportIsPreserved() throws Exception {
        JSONObject legacy = validNativeMeta(5, Sample4FinalVerificationContract.VISUAL_CHECK_LEGACY_V13_V17, null)
            .put("engineVersion", "V1020")
            .put("engineVersionCode", 1020);
        Sample4FinalVerificationContract.VisualContractVerdict v =
            Sample4FinalVerificationContract.evaluateVisualContract(legacy, true, 5);
        assertTrue(v.valid);
        assertFalse(v.needsReverifyExistingMp4);
        assertTrue(v.needsMetadataMigration);

        JSONObject olderV12 = validNativeMeta(5, Sample4FinalVerificationContract.VISUAL_CHECK_LEGACY_V9_V12, null)
            .put("renderMode", "SAMPLE4_NATIVE_SKETCH_V12")
            .put("engineVersion", "V1012")
            .put("engineVersionCode", 1012);
        assertTrue(Sample4FinalVerificationContract.evaluateVisualContract(olderV12, true, 5).valid);

        JSONObject mismatch = validNativeMeta(5, "UNKNOWN_BOGUS_CHECK", null)
            .put("engineVersion", "V1020")
            .put("engineVersionCode", 1020);
        Sample4FinalVerificationContract.VisualContractVerdict bad =
            Sample4FinalVerificationContract.evaluateVisualContract(mismatch, true, 5);
        assertFalse(bad.valid);
        assertEquals(Sample4FinalVerificationContract.CODE_LEGACY_VISUAL_CHECK_MISMATCH, bad.errorCode);
        assertTrue(bad.needsReverifyExistingMp4);
    }

    @Test
    public void invalidTextEvidenceAndIncompleteEncodedReportAreRejectedWithExactCodes() throws Exception {
        JSONObject validReport = validV1023Report(133).toJson();
        JSONObject meta = validNativeMeta(133, Sample4FinalVerificationContract.VISUAL_CHECK_CURRENT, validReport);

        // 1. Invalid text evidence -> TEXT_EVIDENCE_INVALID, NOT re-verify bypass.
        Sample4FinalVerificationContract.VisualContractVerdict textBad =
            Sample4FinalVerificationContract.evaluateVisualContract(meta, false, 133);
        assertFalse(textBad.valid);
        assertFalse(textBad.needsReverifyExistingMp4);
        assertEquals(Sample4FinalVerificationContract.CODE_TEXT_EVIDENCE_INVALID, textBad.errorCode);

        // 2. Incomplete scene count (132/133) -> ENCODED_REPORT_INCOMPLETE.
        JSONObject partialScenes = new JSONObject(validReport.toString()).put("encodedPixelVerifiedScenes", 132);
        Sample4FinalVerificationContract.ReportCheck rcScenes =
            Sample4FinalVerificationContract.validateEncodedReport(partialScenes, 133);
        assertFalse(rcScenes.valid);
        assertEquals(Sample4FinalVerificationContract.CODE_ENCODED_REPORT_INCOMPLETE, rcScenes.code);

        // 3. Unresolved errors > 0 -> ENCODED_REPORT_INCOMPLETE.
        JSONObject unresolved = new JSONObject(validReport.toString()).put("remainingUnresolvedErrors", 1);
        assertFalse(Sample4FinalVerificationContract.validateEncodedReport(unresolved, 133).valid);

        // 4. Decoder calibration failure -> ENCODED_REPORT_INCOMPLETE.
        JSONObject badCal = new JSONObject(validReport.toString()).put("calibrationStatus", "DECODER_CALIBRATION_FAIL");
        assertFalse(Sample4FinalVerificationContract.validateEncodedReport(badCal, 133).valid);

        // 5. Partial PTS confirmation -> ENCODED_REPORT_INCOMPLETE.
        JSONObject badPts = new JSONObject(validReport.toString()).put("exactPtsConfirmedSamples", 531);
        assertFalse(Sample4FinalVerificationContract.validateEncodedReport(badPts, 133).valid);

        // 6. Non-zero failedSamples -> ENCODED_REPORT_INCOMPLETE.
        JSONObject badFailed = new JSONObject(validReport.toString()).put("failedSamples", 2);
        assertFalse(Sample4FinalVerificationContract.validateEncodedReport(badFailed, 133).valid);
    }

    @Test
    public void step9RejectsHashMismatchSignatureMismatchArtworkChangeAndSceneOrderError() throws Exception {
        JSONObject report = validV1023Report(3).toJson();
        ProjectRepository repo = setupProject(
            tempFolder.newFolder("p_tamper"), "proj_tamper", 3,
            Sample4FinalVerificationContract.VISUAL_CHECK_CURRENT, report, false);

        // 1. Corrupt MP4 bytes -> FINAL_MP4_HASH_MISMATCH (never re-renders/overwrites existing MP4).
        File mp4 = repo.resolveArtifactFile("proj_tamper",
            "artifacts/final/JARVIS_Final_4d3d2efc-d8c1-406f-93b5-0bf4f2d31125.mp4");
        byte[] origBytes = Files.readAllBytes(mp4.toPath());
        try (FileOutputStream fos = new FileOutputStream(mp4)) {
            fos.write("tampered-mp4-bytes".getBytes(StandardCharsets.UTF_8));
        }
        AndroidYouTubeStepExecutor.FinalVerificationResult hashBad =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_tamper");
        assertEquals(Sample4FinalVerificationContract.CODE_FINAL_MP4_HASH_MISMATCH, hashBad.errorCode);
        assertFalse(hashBad.needsFreshRender);
        try (FileOutputStream fos = new FileOutputStream(mp4)) {
            fos.write(origBytes);
        }

        // 2. Wrong inputSignature -> INPUT_SIGNATURE_MISMATCH.
        JSONObject artOrig = repo.loadWorkflowArtifacts("proj_tamper");
        String origSig = artOrig.getJSONObject("finalExportedVideo").getString("inputSignature");
        repo.updateWorkflowArtifacts("proj_tamper", a ->
            a.getJSONObject("finalExportedVideo").put("inputSignature", "0".repeat(64)));
        AndroidYouTubeStepExecutor.FinalVerificationResult sigBad =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_tamper");
        assertEquals(Sample4FinalVerificationContract.CODE_INPUT_SIGNATURE_MISMATCH, sigBad.errorCode);
        repo.updateWorkflowArtifacts("proj_tamper", a ->
            a.getJSONObject("finalExportedVideo").put("inputSignature", origSig));

        // 3. Modified artwork image -> SOURCE_ARTWORK_CHANGED.
        File img2 = repo.resolveArtifactFile("proj_tamper", "artifacts/images/scene_2.png");
        byte[] origImg2 = Files.readAllBytes(img2.toPath());
        try (FileOutputStream fos = new FileOutputStream(img2)) {
            fos.write("modified-artwork".getBytes(StandardCharsets.UTF_8));
        }
        AndroidYouTubeStepExecutor.FinalVerificationResult artBad =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_tamper");
        assertEquals(Sample4FinalVerificationContract.CODE_SOURCE_ARTWORK_CHANGED, artBad.errorCode);
        try (FileOutputStream fos = new FileOutputStream(img2)) {
            fos.write(origImg2);
        }

        // 4. Out-of-order scene IDs rejected by contract validator AND by Step 9 signature binding.
        JSONArray badScenes = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 1))
            .put(new JSONObject().put("sceneNumber", 3))
            .put(new JSONObject().put("sceneNumber", 2));
        assertFalse(Sample4FinalVerificationContract.validateSceneOrder(
            new JSONObject().put("scenes", badScenes), 3));
        repo.updateWorkflowArtifacts("proj_tamper", a -> a.put("scenes", badScenes));
        AndroidYouTubeStepExecutor.FinalVerificationResult orderBad =
            AndroidYouTubeStepExecutor.verifyFinalOutputDetailed(repo, validVerifier(623_189L), "proj_tamper");
        assertEquals(TaskModels.StepOutcome.Type.WAITING_USER, orderBad.outcome.type);
        assertEquals(Sample4FinalVerificationContract.CODE_INPUT_SIGNATURE_MISMATCH, orderBad.errorCode);
    }

    @Test
    public void galleryPublisherAndStep9ContractsEnforceVerificationAndVersionHtmlSync() throws Exception {
        File root = resolveProjectRoot();

        // Gallery publisher hardens IS_PENDING=0 readback, duplicate prevention, playback readability & error code.
        String pubSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/LocalFinalVideoPublisher.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(pubSrc.contains("GALLERY_CHECKING_EXISTING"));
        assertTrue(pubSrc.contains("GALLERY_REUSED_VERIFIED"));
        assertTrue(pubSrc.contains("GALLERY_PUBLISHED_VERIFIED"));
        assertTrue(pubSrc.contains("IS_PENDING did not clear to 0"));
        assertTrue(pubSrc.contains("isPlaybackAccessible"));
        assertTrue(pubSrc.contains("CODE_GALLERY_PUBLISH_FAILED"));
        assertTrue(pubSrc.contains("stalePendingToClean"));

        // Step 9 executor wires in-place recovery and verified Gallery publish without unconditional Step 8 call.
        String execSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(execSrc.contains("reverifyExistingFinal"));
        assertTrue(execSrc.contains("publishVerified"));
        assertTrue(execSrc.contains("STEP9_REVERIFYING_EXISTING_MP4_NO_RERENDER"));
        assertTrue(execSrc.contains("galleryPendingCleared"));
        assertTrue(execSrc.contains("galleryPlaybackAccessible"));
        assertTrue(execSrc.contains("galleryReusedExisting"));
        assertTrue(!execSrc.contains("if(meta==null||LocalFinalVideoService.SOURCE.equals(meta.optString(\"source\"))){\n            StepOutcome edit=executeLocalEditor"));

        // Checkpoint key from V1021 stays untouched.
        String exporterSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(exporterSrc.contains("sample4-long-global-v7-1021"));

        // Version constants and byte-identical HTML sync.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1528, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1528", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertTrue(JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE > 1517);

        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1028"));
    }

    private static File resolveProjectRoot() throws Exception {
        File cwd = new File(".").getCanonicalFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        if (cwd.getParentFile() != null && new File(cwd.getParentFile(), "index.html").isFile()) {
            return cwd.getParentFile();
        }
        return cwd;
    }
}
