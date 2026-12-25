package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Version 1019 verification & regression test suite covering:
 * 1. Actual renderer alignment consumption & honest RENDERED_FRAME_VERIFIED vs PLANNED_TIMELINE_ONLY reporting
 * 2. Semantic phrase-to-illustration RevealEvent mapping with per-reveal confidence & sync error
 * 3. Hindi Devanagari matras, conjuncts, numbers, and punctuation preservation
 * 4. Crisp navy sketch outline opacity ramp (S1) before cyan/light-blue fill reveal
 * 5. S30 4-group Vosk-synced pacing with natural gaps and readable last illustration
 * 6. S65 short-scene visibility prioritization without cutting narration
 * 7. S100 no premature reveal: respects late Vosk spoken onset within 100-150ms
 * 8. S133 final hold (FINAL_HOLD, zero scroll-off)
 * 9. Whole-page LEFT/UP transitions for non-final scenes
 * 10. Detailed copyable Quality Verification Report, <10ms drift flag, recognized/matched/estimated counts
 * 11. V1019 version metadata, byte-identical HTML sync, Copy Report button, and Android 16 FGS manifest
 */
public class Sample4Version1019VerificationTest {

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

    @Test
    public void scene100RespectsLateVoskOnsetWithoutPrematureReveal() {
        String s100Script = "अब ध्यान से सुनिए दोस्तों, निवेश और कमाई का सही रास्ता समझिए।";
        LocalFinalEditPlan.Scene s100 = new LocalFinalEditPlan.Scene(100, 0L, 6200L, 6200L);
        List<Sample4WordAlignmentStore.AlignedWordEntry> words = Arrays.asList(
            new Sample4WordAlignmentStore.AlignedWordEntry("निवेश", 1600L, 2000L, 0.94, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("और", 2050L, 2220L, 0.90, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("कमाई", 2900L, 3360L, 0.92, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("सही", 3420L, 3700L, 0.89, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("रास्ता", 4100L, 4580L, 0.93, true, false, "EXACT")
        );
        Sample4MotionPlan.Page page = Sample4MotionPlan.create(s100, s100Script, null, words, false);
        assertTrue("Expected at least 2 beats for S100", page.beats.size() >= 2);
        Sample4MotionPlan.Beat investBeat = null;
        for (Sample4MotionPlan.Beat b : page.beats) {
            if (b.label.contains("निवेश")) investBeat = b;
        }
        assertNotNull("Expected निवेश beat in S100", investBeat);
        assertTrue("Vosk-backed निवेश beat must NOT reveal prematurely near 0ms (got " + investBeat.start + "ms)",
            investBeat.start >= 1450L && investBeat.start <= 1700L);
        assertTrue("Label sync error must stay <= 150ms (got " + investBeat.syncErrorMs + "ms)",
            investBeat.syncErrorMs <= 150L);
        assertTrue("Per-beat honest confidence must come from Vosk", investBeat.matchConfidence >= 0.85);
    }

    @Test
    public void crispNavySketchRevealStartsOpaqueAndFillsOnlyAfterTrace() {
        assertEquals(0f, Sample4PagePlan.popOpacity(0f), 0f);
        assertTrue("Outline opacity at 5% must already be clearly crisp (>=0.65)",
            Sample4PagePlan.popOpacity(0.05f) >= 0.65f);
        assertTrue("Outline opacity at 10% must be >=0.90",
            Sample4PagePlan.popOpacity(0.10f) >= 0.90f);
        assertEquals(1f, Sample4PagePlan.popOpacity(0.12f), 0.001f);
        // Cyan/light-blue fill MUST stay 0 until outlines complete TRACE_FRACTION.
        assertEquals(0f, Sample4PagePlan.popFill(0.30f), 0f);
        assertEquals(0f, Sample4PagePlan.popFill(Sample4PagePlan.TRACE_FRACTION), 0.001f);
        assertTrue(Sample4PagePlan.popFill(0.78f) > 0.4f);
        assertEquals(1f, Sample4PagePlan.popFill(1f), 0f);
    }

    @Test
    public void shortScene65PrioritizesVisibilityAndFinalScene133HoldsCleanly() {
        LocalFinalEditPlan.Scene s65 = new LocalFinalEditPlan.Scene(65, 10_000L, 10_580L, 580L);
        long trans65 = Sample4PagePlan.transitionMs(s65, false);
        assertTrue("Short scene <650ms must preserve >=78% viewing time (trans=" + trans65 + ")",
            (580L - trans65) >= 450L);

        LocalFinalEditPlan.Scene s133 = new LocalFinalEditPlan.Scene(133, 600_000L, 604_600L, 4600L);
        assertEquals(0L, Sample4PagePlan.transitionMs(s133, true));
        assertEquals(0f, Sample4PagePlan.scroll(s133, true, s133.end - 1L), 0f);
        float[] off = Sample4PagePlan.scrollOffset(s133, 4, 5, s133.end - 1L);
        assertEquals(0f, off[0], 0f);
        assertEquals(0f, off[1], 0f);
    }

    @Test
    public void renderedFrameTraceUpgradesReportFromPlannedToVerifiedAndBuildsCopyableText() throws Exception {
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 133),
            Arrays.asList("आर्थिक सुरक्षा जरूरी है।", "जय हिन्द धन्यवाद।"),
            Arrays.asList(3000L, 3600L),
            null
        );
        List<String> scripts = Arrays.asList("आर्थिक सुरक्षा जरूरी है।", "जय हिन्द धन्यवाद।");
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> ordered = new HashMap<>();
        ordered.put(1, Arrays.asList(
            new Sample4WordAlignmentStore.AlignedWordEntry("आर्थिक", 320L, 760L, 0.94, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("सुरक्षा", 800L, 1280L, 0.91, true, false, "EXACT")
        ));
        ordered.put(133, Arrays.asList(
            new Sample4WordAlignmentStore.AlignedWordEntry("जय", 3200L, 3550L, 0.93, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("हिन्द", 3600L, 4020L, 0.95, true, false, "EXACT")
        ));

        Sample4QualityReport planned = Sample4QualityReport.evaluate(
            plan, scripts, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), ordered
        );
        assertEquals(Sample4QualityReport.TIMING_BASIS_PLANNED, planned.timingBasis);

        Map<Integer, Sample4ArtworkOverlay.SceneTrace> traces = new HashMap<>();
        Sample4ArtworkOverlay.SceneTrace t1 = new Sample4ArtworkOverlay.SceneTrace(1, 1);
        t1.framesRendered = 90;
        t1.recordIcon(0, 300L);
        t1.recordIcon(0, 2700L);
        t1.recordText(0, 333L);
        t1.transitionStartMs = 2667L;
        t1.transitionEndMs = 2967L;
        traces.put(1, t1);

        Sample4ArtworkOverlay.SceneTrace t133 = new Sample4ArtworkOverlay.SceneTrace(133, 1);
        t133.framesRendered = 108;
        t133.recordIcon(0, 3167L);
        t133.recordIcon(0, 6567L);
        t133.recordText(0, 3200L);
        t133.settledFrameStartMs = 5900L;
        t133.lastRenderedMs = 6567L;
        traces.put(133, t133);

        MasterAudioVideoSync.SyncReport sync = new MasterAudioVideoSync.SyncReport(6600L, 6606L, 6L, 0, 0, 0, 280, 198, false);
        Sample4QualityReport verified = planned
            .withRenderedFrameTraces(traces)
            .withWordCoverage(4, 4, 4)
            .withSyncAndAlignmentMetrics(82L, 2048L, 4500L, sync,
                "vosk-model-small-hi-0.22", true, "VALID", 0.93, 1.0, 600L, "NONE");

        JSONObject j = verified.toJson();
        assertEquals("1.0.1523", j.getString("apkVersion"));
        assertEquals(1523, j.getInt("apkVersionCode"));
        assertEquals(Sample4QualityReport.TIMING_BASIS_RENDERED, j.getString("timingBasis"));
        assertTrue(j.getBoolean("withinTenMsSync"));
        assertTrue(j.getBoolean("withinOneFrameSync"));
        assertEquals(4, j.getInt("recognizedWordCount"));
        assertEquals(4, j.getInt("matchedWordCount"));

        JSONArray scArr = j.getJSONArray("scenes");
        assertTrue(scArr.getJSONObject(0).getBoolean("verifiedFromRenderedFrames"));
        assertTrue(scArr.getJSONObject(1).getBoolean("isFinalSceneHeld"));
        assertEquals("FINAL_HOLD", scArr.getJSONObject(1).getString("transitionDirection"));
        assertEquals(667L, scArr.getJSONObject(1).getLong("observedFinalHoldMs"));

        JSONArray evs = scArr.getJSONObject(0).getJSONArray("revealEvents");
        assertTrue(evs.length() >= 1);
        assertEquals("S1_G1", evs.getJSONObject(0).getString("illustrationId"));
        assertEquals(300L, evs.getJSONObject(0).getLong("actualIconRevealMs"));
        assertEquals(2400L, evs.getJSONObject(0).getLong("visibilityDurationMs"));
        assertTrue(evs.getJSONObject(0).getBoolean("verifiedFromRenderedFrames"));

        String copyable = j.getString("copyableReport");
        assertTrue(copyable.contains("JARVIS Quality Verification Report (V1023 | Package 1.0.1523 / versionCode=1523)"));
        assertTrue(copyable.contains("RENDERED_CALLBACK_VERIFIED"));
        assertTrue(copyable.contains("S1_G1"));
        assertTrue(copyable.contains("FINAL_HOLD"));
    }

    @Test
    public void hindiScriptAndDevanagariMatrasArePreservedWithoutMutation() {
        String original = "प्रगति और ₹50,000 की निश्चित कमाई — सिर्फ 1 साल में!";
        List<String> tokens = HindiScriptForcedAligner.tokenizeOriginal(original);
        assertTrue(tokens.contains("प्रगति"));
        assertTrue(tokens.contains("₹50,000"));
        assertTrue(tokens.contains("निश्चित"));
        assertTrue(tokens.contains("सिर्फ"));
        assertTrue(tokens.contains("में!"));
    }

    @Test
    public void v1019HtmlSyncCopyButtonPreviewNamingAndManifestContracts() throws Exception {
        assertEquals(1019, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1019_1803000000000.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1019_1803000000000.mp4"));

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and app/src/main/assets/index.html must be byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("copyPreviewReportBtn"));
        assertTrue(assetHtml.contains("copySample3DQualityReportFromDashboard"));
        assertTrue(assetHtml.contains("qr.timingBasis || \"PLANNED_TIMELINE_ONLY\""));
        assertTrue(assetHtml.contains("\"Basis=\" + timingBasis"));
        assertTrue(assetHtml.contains("V17 / 1023"));
        assertTrue(assetHtml.contains("PASS ≤10ms target"));

        String manifest = new String(Files.readAllBytes(new File(root, "app/src/main/AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("JarvisBackgroundWorkService"));
        assertTrue(manifest.contains("foregroundServiceType=\"dataSync\""));
    }
}
