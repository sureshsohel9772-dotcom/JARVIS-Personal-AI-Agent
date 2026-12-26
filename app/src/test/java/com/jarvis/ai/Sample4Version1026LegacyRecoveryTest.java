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
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1026 Legacy Timeline Migration & Bounded Automatic Recovery Regression Suite:
 * - Covers all 8 physical-device Moto G96 5G (Android 16) scenes (Parts 1-4; Part 5 preserved):
 *   S5@26467ms (P1), S11@64000ms (P1), S33@179767ms (P2), S49@262667ms (P3),
 *   S59@319767ms (P3), S78@400833ms (P4), S84@434133ms (P4), S86@443200ms (P4).
 * - Verifies deterministic non-pixel legacy render trace recovery & migration
 *   (sample3dQualityReport.scenes + sample4SfxCues + embeddedTextHandling + sceneTimeline).
 * - Ensures expected timing is NEVER derived from observed pixels (late onset => DELAYED_REVEAL).
 * - Verifies bounded automatic selective regeneration contract & systemic-fault halt behavior.
 * - Verifies stale PASS report archival (e.g. V1023) without duplicating history entries.
 * - Verifies V1026 version constants, checkpoint preservation, Movies/JARVIS publisher contract,
 *   byte-identical dashboard HTML sync, and V1026 current vs historical UI markers.
 */
public class Sample4Version1026LegacyRecoveryTest {

    private static final int[] DEVICE_SCENES = {5, 11, 33, 49, 59, 78, 84, 86};
    private static final int[] DEVICE_PARTS = {1, 1, 2, 3, 3, 4, 4, 4};
    private static final long[] DEVICE_ONSETS_MS = {
        26467L, 64000L, 179767L, 262667L, 319767L, 400833L, 434133L, 443200L
    };

    private static final String FAKE_VO_SHA =
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String FAKE_SCRIPT_SHA =
        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String FAKE_MP4_SHA =
        "c3721ebac1d10000000000000000000000000000000000000000000000000000";

    private static Sample4EncodedVisualVerifier.PixelMetrics blankWhite() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 0, 0.0, 0.0, 0.0, 1.0);
    }

    private static Sample4EncodedVisualVerifier.PixelMetrics visibleInfographic() {
        return new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 2283, 0.2283, 0.04, 0.05, 0.77);
    }

    private static Sample4EncodedVisualVerifier.FrameSampleResult exactSample(
        long reqMs, long ptsMs, Sample4EncodedVisualVerifier.PixelMetrics m
    ) {
        return new Sample4EncodedVisualVerifier.FrameSampleResult(
            reqMs, ptsMs, true, true, m, true, true, "BT.601_LIMITED",
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
        );
    }

    @Test
    public void eightDeviceScenesResolveOnlyParts1To4AndPreservePart5() throws Exception {
        JSONArray failedScenes = new JSONArray();
        for (int i = 0; i < DEVICE_SCENES.length; i++) {
            failedScenes.put(new JSONObject()
                .put("sceneNumber", DEVICE_SCENES[i])
                .put("partNumber", DEVICE_PARTS[i])
                .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH)
                .put("actualOnsetMs", DEVICE_ONSETS_MS[i])
                .put("usedAuthoritativeTimeline", false));
        }

        JSONObject report = new JSONObject()
            .put("finalMp4Verified", false)
            .put("totalScenesValidated", 133)
            .put("encodedPixelVerifiedScenes", 125)
            .put("failedSceneCount", 8)
            .put("remainingUnresolvedErrors", 8)
            .put("systemicFailureDetected", false)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_RECONSTRUCTED_LEGACY)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH)
            .put("failedScenes", failedScenes);

        List<Integer> affectedParts = Sample4FinalVerificationContract.extractAffectedParts(report);
        assertEquals(Arrays.asList(1, 2, 3, 4), affectedParts);
        assertFalse("Part 5 must NOT be regenerated when all 8 failing scenes are in Parts 1-4",
            affectedParts.contains(5));

        String summary = Sample4FinalVerificationContract.summarizeFailedScenes(report);
        for (int i = 0; i < DEVICE_SCENES.length; i++) {
            assertTrue("Summary must contain S" + DEVICE_SCENES[i],
                summary.contains("S" + DEVICE_SCENES[i] + "(P" + DEVICE_PARTS[i]));
            assertTrue("Summary must contain exact onset " + DEVICE_ONSETS_MS[i],
                summary.contains(DEVICE_ONSETS_MS[i] + "ms"));
        }

        // V1025 safety invariant preserved: TIMING_PLAN_MISMATCH alone is NOT classified as genuine content defect.
        assertFalse(Sample4EncodedVisualVerifier.isRecoverableByPartRepair(
            Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH));
        assertFalse(Sample4FinalVerificationContract.allFailuresRecoverable(report));

        // V1026 bounded automatic recovery unlocks selective regeneration of Parts 1-4 only.
        assertEquals(Sample4FinalVerificationContract.RECOVERY_ACTION_REGEN_UNRESOLVED_LEGACY_PARTS,
            Sample4FinalVerificationContract.classifyRecoveryAction(report));
        assertTrue(Sample4FinalVerificationContract.canAutoResolveBySelectiveRegen(report));
        assertEquals(2, Sample4FinalVerificationContract.LEGACY_TIMELINE_MAX_AUTO_RECOVERY_ATTEMPTS);
    }

    @Test
    public void legacyTraceMigrationRecoversFullScheduleFromNonPixelEvidenceWithProvenance() throws Exception {
        List<Integer> ordered = Arrays.asList(1, 5, 11);
        JSONArray sceneTimeline = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 1).put("startMs", 0L).put("endMs", 5000L)
                .put("sourceDurationMs", 5000L).put("estimatedSpeechStartMs", 200L).put("estimatedSpeechEndMs", 4300L))
            .put(new JSONObject().put("sceneNumber", 5).put("startMs", 24000L).put("endMs", 29000L)
                .put("sourceDurationMs", 5000L).put("estimatedSpeechStartMs", 24300L).put("estimatedSpeechEndMs", 28500L))
            .put(new JSONObject().put("sceneNumber", 11).put("startMs", 61000L).put("endMs", 69500L)
                .put("sourceDurationMs", 8500L).put("estimatedSpeechStartMs", 61400L).put("estimatedSpeechEndMs", 68800L));

        JSONArray qrScenes = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 1).put("speechStartMs", 200L).put("speechEndMs", 4300L)
                .put("transitionStartMs", 4500L).put("transitionDirection", "LEFT")
                .put("revealEvents", new JSONArray().put(new JSONObject()
                    .put("type", "ICON").put("plannedIconRevealMs", 500L).put("plannedTextRevealMs", 900L)
                    .put("spokenPhrase", "मुख्य तथ्य"))))
            .put(new JSONObject().put("sceneNumber", 5).put("speechStartMs", 24300L).put("speechEndMs", 28500L)
                .put("transitionStartMs", 28860L).put("transitionDirection", "UP")
                .put("revealEvents", new JSONArray().put(new JSONObject()
                    .put("type", "ICON").put("plannedIconRevealMs", 26400L).put("plannedTextRevealMs", 26900L)
                    .put("spokenPhrase", "दृश्य पाँच"))))
            .put(new JSONObject().put("sceneNumber", 11).put("speechStartMs", 61400L).put("speechEndMs", 68800L)
                .put("transitionStartMs", 69240L).put("transitionDirection", "CLEAN_CUT")
                .put("embeddedTextAction", "SUPPRESS_DUPLICATE_NATIVE_LABEL"));

        JSONArray sfxCues = new JSONArray()
            .put(new JSONObject().put("reason", "scene_11_headline").put("timestampMs", 64000L))
            .put(new JSONObject().put("reason", "scene_11_source_part_pop").put("timestampMs", 64120L))
            .put(new JSONObject().put("reason", "scene_11_scroll_off").put("timestampMs", 69240L));

        JSONArray embeddedHandling = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 11).put("suppressDuplicateNativeLabel", true));

        JSONObject finalVid = new JSONObject()
            .put("renderMode", Sample4PagePlan.MODE)
            .put("durationMs", 623189L)
            .put("sceneTimeline", sceneTimeline)
            .put("embeddedTextHandling", embeddedHandling)
            .put("sample3dQualityReport", new JSONObject().put("scenes", qrScenes));
        JSONObject artifacts = new JSONObject().put("sample4SfxCues", sfxCues);

        Sample4AuthoritativeTimeline.LoadedTimeline loaded =
            Sample4AuthoritativeTimeline.loadFromArtifactsAndFinalMeta(
                finalVid, artifacts, ordered, FAKE_VO_SHA, FAKE_SCRIPT_SHA, "fp-vosk-1026");

        assertEquals(Sample4AuthoritativeTimeline.SOURCE_MIGRATED_LEGACY_TRACES, loaded.source);
        assertTrue(loaded.isMigratedLegacy());
        assertTrue(loaded.isAuthoritative());
        assertEquals(3, loaded.tracedScenesCount);
        assertTrue(loaded.isSceneAuthoritative(1));
        assertTrue(loaded.isSceneAuthoritative(5));
        assertTrue(loaded.isSceneAuthoritative(11));
        assertTrue(loaded.isHeadingSuppressed(11));
        assertNotNull(loaded.migrationProvenance);
        assertTrue(loaded.migrationProvenance.optBoolean("neverDerivedFromObservedPixels", false));
        assertEquals(FAKE_VO_SHA, loaded.migrationProvenance.optString("originalVoiceOverSha256"));
        assertEquals(FAKE_SCRIPT_SHA, loaded.migrationProvenance.optString("originalScriptSha256"));

        // Persist and reload as authoritative V1026 schema.
        JSONObject serialized = loaded.toAuthoritativeJson();
        assertEquals(Sample4AuthoritativeTimeline.SCHEMA_VERSION, serialized.getString("schemaVersion"));
        assertTrue(serialized.getBoolean("neverDerivedFromObservedPixels"));
        JSONObject reloadedMeta = new JSONObject()
            .put("renderMode", Sample4PagePlan.MODE)
            .put("durationMs", 623189L)
            .put("sceneTimeline", sceneTimeline)
            .put("authoritativeTimeline", serialized);
        Sample4AuthoritativeTimeline.LoadedTimeline reloaded =
            Sample4AuthoritativeTimeline.loadFromFinalMeta(reloadedMeta, ordered);
        assertTrue(reloaded.isAuthoritative());
        assertEquals(3, reloaded.scenesByNumber.size());
        assertEquals(28860L, reloaded.scene(5).scrollStartMs);
    }

    @Test
    public void partialLegacyTraceRecoveryPreservesTracedScenesWithoutFakingMissingScenes() throws Exception {
        List<Integer> ordered = Arrays.asList(5, 11);
        JSONArray sceneTimeline = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 5).put("startMs", 24000L).put("endMs", 29000L)
                .put("sourceDurationMs", 5000L).put("estimatedSpeechStartMs", 24300L).put("estimatedSpeechEndMs", 28500L))
            .put(new JSONObject().put("sceneNumber", 11).put("startMs", 61000L).put("endMs", 69500L)
                .put("sourceDurationMs", 8500L).put("estimatedSpeechStartMs", 61400L).put("estimatedSpeechEndMs", 68800L));
        // Only Scene 5 has persisted trace evidence; Scene 11 has none.
        JSONArray qrScenes = new JSONArray()
            .put(new JSONObject().put("sceneNumber", 5).put("speechStartMs", 24300L).put("speechEndMs", 28500L)
                .put("transitionStartMs", 28860L)
                .put("revealEvents", new JSONArray().put(new JSONObject()
                    .put("type", "ICON").put("plannedIconRevealMs", 26400L).put("plannedTextRevealMs", 26900L))));

        JSONObject finalVid = new JSONObject()
            .put("renderMode", Sample4PagePlan.MODE)
            .put("durationMs", 623189L)
            .put("sceneTimeline", sceneTimeline)
            .put("sample3dQualityReport", new JSONObject().put("scenes", qrScenes));

        Sample4AuthoritativeTimeline.LoadedTimeline loaded =
            Sample4AuthoritativeTimeline.loadFromArtifactsAndFinalMeta(
                finalVid, new JSONObject(), ordered, FAKE_VO_SHA, FAKE_SCRIPT_SHA, "fp-partial");

        assertEquals(Sample4AuthoritativeTimeline.SOURCE_RECONSTRUCTED_LEGACY, loaded.source);
        assertFalse("Partial recovery must NOT claim full authoritative migration", loaded.isAuthoritative());
        assertTrue(loaded.hasAnyRecoveredScenes());
        assertTrue(loaded.isSceneAuthoritative(5));
        assertFalse(loaded.isSceneAuthoritative(11));
        assertEquals(1, loaded.tracedScenesCount);
    }

    @Test
    public void genuineLateOnsetAgainstMigratedTraceIsClassifiedDelayedRevealNeverRedefined() {
        List<Sample4EncodedVisualVerifier.FrameSampleResult> initial = Arrays.asList(
            exactSample(24933L, 24933L, blankWhite()),
            exactSample(25066L, 25066L, blankWhite())
        );
        List<Sample4EncodedVisualVerifier.FrameSampleResult> probes = Arrays.asList(
            exactSample(26000L, 26000L, blankWhite()),
            exactSample(26467L, 26467L, visibleInfographic()),
            exactSample(28800L, 28800L, visibleInfographic())
        );

        Sample4EncodedVisualVerifier.SceneVerificationResult res =
            Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                5, 1, 24933L, 24933L, 28860L, initial, probes, true);

        assertFalse("Late onset relative to authoritative/migrated trace must FAIL honestly", res.passed());
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_DELAYED_REVEAL, res.failureClass);
        assertEquals(26467L, res.actualOnsetMs);
        assertTrue(res.onsetDelayMs > 1000L);
    }

    @Test
    public void systemicDecoderOrColorFaultsHaltCleanlyWithoutSelectiveRegeneration() throws Exception {
        String[] systemicClasses = {
            Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION,
            Sample4EncodedVisualVerifier.FAIL_CLASS_COLOR_RANGE_MISMATCH,
            Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT,
            Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC
        };
        for (String cls : systemicClasses) {
            JSONObject report = new JSONObject()
                .put("finalMp4Verified", false)
                .put("systemicFailureDetected", false)
                .put("failureClass", cls)
                .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE)
                .put("failedScenes", new JSONArray().put(new JSONObject()
                    .put("sceneNumber", 5).put("partNumber", 1).put("failureClass", cls)));
            assertEquals("Systemic fault " + cls + " must halt cleanly",
                Sample4FinalVerificationContract.RECOVERY_ACTION_HALT_SYSTEMIC,
                Sample4FinalVerificationContract.classifyRecoveryAction(report));
            assertFalse(Sample4FinalVerificationContract.canAutoResolveBySelectiveRegen(report));
        }

        // Genuine delayed reveal triggers REPAIR_GENUINE_DEFECT.
        JSONObject genuineReport = new JSONObject()
            .put("finalMp4Verified", false)
            .put("systemicFailureDetected", false)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_DELAYED_REVEAL)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE)
            .put("failedScenes", new JSONArray().put(new JSONObject()
                .put("sceneNumber", 5).put("partNumber", 1)
                .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_DELAYED_REVEAL)));
        assertEquals(Sample4FinalVerificationContract.RECOVERY_ACTION_REPAIR_GENUINE_DEFECT,
            Sample4FinalVerificationContract.classifyRecoveryAction(genuineReport));
        assertTrue(Sample4FinalVerificationContract.canAutoResolveBySelectiveRegen(genuineReport));

        // TIMING_PLAN_MISMATCH on authoritative timeline does NOT trigger blind re-render.
        JSONObject authMismatch = new JSONObject()
            .put("finalMp4Verified", false)
            .put("systemicFailureDetected", false)
            .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE)
            .put("failedScenes", new JSONArray().put(new JSONObject()
                .put("sceneNumber", 5).put("partNumber", 1)
                .put("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH)));
        assertEquals(Sample4FinalVerificationContract.RECOVERY_ACTION_NONE,
            Sample4FinalVerificationContract.classifyRecoveryAction(authMismatch));
        assertFalse(Sample4FinalVerificationContract.canAutoResolveBySelectiveRegen(authMismatch));
    }

    @Test
    public void archiveHistoricalVerificationReportReplacesStaleV1023PassWithoutDuplication() throws Exception {
        JSONObject oldV1023Pass = new JSONObject()
            .put("verifierVersion", "V1023")
            .put("timingBasis", Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL)
            .put("totalScenesValidated", 133)
            .put("encodedPixelVerifiedScenes", 133)
            .put("remainingUnresolvedErrors", 0)
            .put("finalMp4Verified", true)
            .put("calibrationStatus", Sample4EncodedVisualVerifier.CALIBRATION_PASS);

        JSONObject meta = new JSONObject()
            .put("engineVersion", "V1023")
            .put("sha256", FAKE_MP4_SHA)
            .put("encodedVerification", oldV1023Pass)
            .put("sample3dQualityReport", new JSONObject().put("encodedVerification", new JSONObject(oldV1023Pass.toString())));

        JSONObject newV1026Scan = new JSONObject()
            .put("verifierVersion", "V1026")
            .put("timingBasis", Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL)
            .put("timelineSource", Sample4AuthoritativeTimeline.SOURCE_RECONSTRUCTED_LEGACY)
            .put("totalScenesValidated", 133)
            .put("encodedPixelVerifiedScenes", 125)
            .put("failedSceneCount", 8)
            .put("remainingUnresolvedErrors", 8)
            .put("finalMp4Verified", false);

        Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
            meta, newV1026Scan, "V1026", "SUPERSEDED_BY_V1026_REVERIFY_SCAN");

        JSONArray hist = meta.getJSONArray("historicalVerificationReports");
        assertEquals(1, hist.length());
        assertEquals("V1023", hist.getJSONObject(0).getString("verifierVersion"));
        assertTrue(hist.getJSONObject(0).getBoolean("finalMp4Verified"));
        assertEquals("V1026", hist.getJSONObject(0).getString("supersededBy"));

        // Top-level and nested reports now reflect current V1026 scan (not stale PASS).
        assertEquals("V1026", meta.getJSONObject("encodedVerification").getString("verifierVersion"));
        assertFalse(meta.getJSONObject("encodedVerification").getBoolean("finalMp4Verified"));
        assertEquals(8, meta.getJSONObject("encodedVerification").getInt("failedSceneCount"));
        assertFalse(meta.getJSONObject("sample3dQualityReport")
            .getJSONObject("encodedVerification").getBoolean("finalMp4Verified"));

        // Repeating archival of identical V1026 snapshot records V1026 once; repeating again deduplicates.
        Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
            meta, newV1026Scan, "V1026", "REPEAT");
        int countAfterFirstRepeat = meta.getJSONArray("historicalVerificationReports").length();
        Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
            meta, newV1026Scan, "V1026", "REPEAT");
        assertEquals(countAfterFirstRepeat, meta.getJSONArray("historicalVerificationReports").length());
    }

    @Test
    public void versionConstantsGalleryPublisherHtmlSyncAndCheckpointsMatchV1026() throws Exception {
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1528, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1528", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals(1518, JarvisVersionInfo.MIN_DISTRIBUTED_VERSION_CODE);
        assertEquals("Movies/JARVIS/", LocalFinalVideoPublisher.FOLDER);

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1028"));
        assertTrue(assetHtml.contains("Current Verification ("));
        assertTrue(assetHtml.contains("Historical Report (superseded by "));
        assertTrue(assetHtml.contains("legacyTimelineMigration"));

        String exporterSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(exporterSrc.contains("sample4-long-global-v7-1021"));
        assertTrue(exporterSrc.contains("SAMPLE3D_V17_1028_READY_"));
        assertTrue(exporterSrc.contains("findReusableVerifiedPart("));

        String executorSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(executorSrc.contains("evaluateStep9ReverifyDecision("));
        String contractSrc = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/Sample4FinalVerificationContract.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(contractSrc.contains("classifyRecoveryAction("));
        assertTrue(executorSrc.contains("v1026RecoveryState"));
        assertTrue(executorSrc.contains("STEP9_AUTO_RECOVERY_BUDGET_EXHAUSTED"));
        assertTrue(executorSrc.contains("STEP9_REVERIFY_HALTED_SYSTEMIC_"));

        String gitignore = new String(Files.readAllBytes(new File(root, ".gitignore").toPath()), StandardCharsets.UTF_8);
        assertTrue(gitignore.contains(".gradle/"));
        assertTrue(gitignore.contains("app/build/"));
    }

    private static File resolveProjectRoot() throws Exception {
        File cwd = new File(".").getCanonicalFile();
        if (new File(cwd, "index.html").isFile() && new File(cwd, "app/build.gradle").isFile()) {
            return cwd;
        }
        if (cwd.getParentFile() != null
            && new File(cwd.getParentFile(), "index.html").isFile()) {
            return cwd.getParentFile();
        }
        return cwd;
    }
}
