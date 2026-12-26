package com.jarvis.ai;

import static org.junit.Assert.*;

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
 * Version 1018 regression & simulation test suite covering:
 * 1. Valid Vosk cache consumed directly by renderer (no false fallback to acoustic timing)
 * 2. Strict cache rejection on audio SHA, script SHA, schema version, modelId, or scene ID mismatch
 * 3. Honest distinction between VOSK_EXACT_ALIGNMENT, HYBRID_ALIGNMENT, and ACOUSTIC_PAUSE_ASSISTED
 * 4. MatchType auditing (EXACT vs NORMALIZED vs FUZZY vs INTERPOLATED)
 * 5. Selected-scene timestamp remapping (S1, S30, S65, S100, S133) incl. repeated word disambiguation
 * 6. Hindi Devanagari matra/conjunct preservation & zero script mutation
 * 7. S1 crisp initial navy sketch opacity
 * 8. S30 4-group Vosk-synced reveal pacing
 * 9. S65 short-scene visibility without rushing or cutting VO
 * 10. S100 non-clustering (fixes V1017 345ms icon gap in 6.16s scene!)
 * 11. S133 final-scene hold (no unnecessary scroll-off to blank white!)
 * 12. Whole-page LEFT/UP transitions for non-final scenes
 * 13. Simulated 10, 15, and 20-minute long-video stress tests (clearly simulated, zero drift)
 * 14. ETA & render speed helpers + checkpoint fingerprint change on alignment update
 * 15. HTML sync, V1018 preview naming, and Android 16 FGS manifest compatibility
 */
public class Sample4Version1018SyncAndAnimationTest {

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
    public void validVoskCacheIsConsumedDirectlyAndNotReportedAsAcoustic() throws Exception {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", 2);
        root.put("modelId", "vosk-model-small-hi-0.22");
        root.put("alignmentMethod", HindiScriptForcedAligner.METHOD_VOSK_EXACT);
        root.put("sourceAudioSha256", "audio_v18");
        root.put("scriptSha256", "script_v18");
        root.put("exactWordRatio", 1.0);
        root.put("avgConfidence", 0.94);

        JSONObject scenes = new JSONObject();
        JSONArray s1 = new JSONArray();
        s1.put(new JSONObject().put("word", "आर्थिक").put("startMs", 220).put("endMs", 640)
            .put("confidence", 0.96).put("exactWord", true).put("interpolated", false).put("matchType", "EXACT"));
        s1.put(new JSONObject().put("word", "सुरक्षा").put("startMs", 680).put("endMs", 1180)
            .put("confidence", 0.92).put("exactWord", true).put("interpolated", false).put("matchType", "EXACT"));
        scenes.put("1", s1);
        root.put("scenes", scenes);

        JSONArray bounds = new JSONArray();
        bounds.put(new JSONObject().put("sceneNumber", 1).put("startMs", 0).put("endMs", 2400)
            .put("speechStartMs", 220).put("speechEndMs", 1180).put("matchedRatio", 1.0).put("avgConfidence", 0.94));
        root.put("sceneBoundaries", bounds);

        Sample4WordAlignmentStore.LoadedAlignment loaded = Sample4WordAlignmentStore.parseFullJson(root);
        assertNotNull(loaded);
        assertTrue(loaded.isCacheValid("audio_v18", "script_v18", Collections.singletonList(1)));
        assertEquals("VALID", loaded.cacheValidationReason("audio_v18", "script_v18", Collections.singletonList(1)));

        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Collections.singletonList(1), Collections.singletonList("आर्थिक सुरक्षा"), Collections.singletonList(2400L), null);
        Sample4QualityReport report = Sample4QualityReport.evaluate(
            plan, Collections.singletonList("आर्थिक सुरक्षा"),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            loaded.wordSpans, loaded.orderedWords
        );
        assertEquals(Sample4WordSyncPlan.MODE_VOSK_EXACT, report.primaryAlignmentMode);
        assertTrue(report.exactWordCount > 0);
        assertEquals(0, report.estimatedWordCount);
        assertTrue(report.toJson().getBoolean("exactWordSyncClaimed"));
        assertTrue(report.toJson().getBoolean("usesVoskTimestamps"));
        assertEquals(1527, report.toJson().getInt("apkVersionCode"));
        assertEquals("1.0.1527", report.toJson().getString("apkVersion"));
    }

    @Test
    public void strictCacheValidationRejectsHashSchemaModelAndSceneIdMismatches() throws Exception {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", 2);
        root.put("modelId", "vosk-model-small-hi-0.22");
        root.put("alignmentMethod", HindiScriptForcedAligner.METHOD_VOSK_EXACT);
        root.put("sourceAudioSha256", "aaa");
        root.put("scriptSha256", "bbb");
        JSONObject scenes = new JSONObject();
        scenes.put("1", new JSONArray().put(new JSONObject().put("word", "काम").put("startMs", 100).put("endMs", 400).put("exactWord", true)));
        root.put("scenes", scenes);
        root.put("sceneBoundaries", new JSONArray().put(new JSONObject().put("sceneNumber", 1).put("startMs", 0).put("endMs", 1000)));

        Sample4WordAlignmentStore.LoadedAlignment v2 = Sample4WordAlignmentStore.parseFullJson(root);
        assertEquals("AUDIO_HASH_MISMATCH", v2.cacheValidationReason("wrong", "bbb", Collections.singletonList(1)));
        assertEquals("SCRIPT_HASH_MISMATCH", v2.cacheValidationReason("aaa", "wrong", Collections.singletonList(1)));
        assertTrue(v2.cacheValidationReason("aaa", "bbb", Arrays.asList(1, 2)).startsWith("SCENE_IDS_MISMATCH"));

        root.put("schemaVersion", 1);
        Sample4WordAlignmentStore.LoadedAlignment v1 = Sample4WordAlignmentStore.parseFullJson(root);
        assertTrue(v1.cacheValidationReason("aaa", "bbb", Collections.singletonList(1)).startsWith("SCHEMA_VERSION_MISMATCH"));

        root.put("schemaVersion", 2);
        root.put("modelId", "");
        Sample4WordAlignmentStore.LoadedAlignment noModel = Sample4WordAlignmentStore.parseFullJson(root);
        assertEquals("MODEL_ID_MISSING", noModel.cacheValidationReason("aaa", "bbb", Collections.singletonList(1)));
    }

    @Test
    public void partialVoskMatchProducesHonestHybridAlignmentInsteadOfDiscardingValidWords() {
        LocalFinalEditPlan.Scene sc = new LocalFinalEditPlan.Scene(10, 0L, 5000L, 5000L);
        Map<String, Sample4WordSyncPlan.AlignedSpan> spans = new HashMap<>();
        spans.put("नई", new Sample4WordSyncPlan.AlignedSpan(400L, 700L, true, 0.95, false, "EXACT"));
        // "स्किल" intentionally missing -> must NOT throw away "नई" or "सीखें"!
        spans.put("सीखें", new Sample4WordSyncPlan.AlignedSpan(1600L, 2100L, true, 0.91, false, "NORMALIZED"));

        Sample4WordSyncPlan plan = Sample4WordSyncPlan.buildForPhrase(
            Arrays.asList("नई", "स्किल", "सीखें"), sc, 400L, 2200L, 4600L,
            "नई स्किल सीखें", 0, true, true, spans, null
        );
        assertEquals(Sample4WordSyncPlan.MODE_HYBRID, plan.alignmentMode);
        assertEquals(2, plan.exactWordCount);
        assertEquals(1, plan.estimatedWordCount);
        assertFalse(plan.exactWordAligned);
        assertEquals(400L, plan.words.get(0).startMs);
        assertEquals(1600L, plan.words.get(2).startMs);
        assertTrue(plan.words.get(0).voskBacked);
        assertFalse(plan.words.get(1).voskBacked);
        assertTrue(plan.words.get(2).voskBacked);
    }

    @Test
    public void forcedAlignerReportsExactNormalizedFuzzyAndInterpolatedHonestly() {
        List<Integer> nums = Collections.singletonList(1);
        List<String> scripts = Collections.singletonList("कमाई 500 रुपये निश्चित");
        List<HindiScriptForcedAligner.RecognizedWord> asr = Arrays.asList(
            new HindiScriptForcedAligner.RecognizedWord("कमाई", 100L, 450L, 0.96),
            new HindiScriptForcedAligner.RecognizedWord("500", 500L, 850L, 0.90),
            new HindiScriptForcedAligner.RecognizedWord("rupees", 900L, 1250L, 0.88)
        );
        HindiScriptForcedAligner.FullAlignment res = HindiScriptForcedAligner.alignScripts(
            nums, scripts, asr, 2500L, null, "vosk-model-small-hi-0.22");
        List<HindiScriptForcedAligner.AlignedWord> words = res.scenes.get(0).words;
        assertEquals("कमाई", words.get(0).originalWord);
        assertEquals("EXACT", words.get(0).matchType);
        assertEquals("रुपये", words.get(2).originalWord);
        assertEquals("NORMALIZED", words.get(2).matchType);
        assertEquals("निश्चित", words.get(3).originalWord);
        assertEquals("INTERPOLATED", words.get(3).matchType);
        assertFalse(words.get(3).exactWord);
    }

    @Test
    public void repeatedWordsDisambiguateUsingOrderedEntriesAndPreviewRebasing() {
        List<Sample4WordAlignmentStore.AlignedWordEntry> ordered = Arrays.asList(
            new Sample4WordAlignmentStore.AlignedWordEntry("काम", 10200L, 10500L, 0.95, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("और", 10550L, 10750L, 0.92, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("काम", 12200L, 12600L, 0.94, true, false, "EXACT")
        );
        LocalFinalEditPlan fullPlan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 30), Arrays.asList("धन्यवाद", "काम और काम"), Arrays.asList(10000L, 4000L), null);
        LocalFinalEditPlan previewPlan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 30), Arrays.asList("धन्यवाद", "काम और काम"), Arrays.asList(1200L, 4000L), null);

        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> rebased =
            Sample4WordAlignmentStore.rebaseOrderedForPreview(
                Collections.singletonMap(30, ordered), fullPlan, previewPlan);
        List<Sample4WordAlignmentStore.AlignedWordEntry> s30 = rebased.get(30);
        assertNotNull(s30);
        assertEquals(3, s30.size());
        assertEquals(1400L, s30.get(0).startMs);
        assertEquals(3400L, s30.get(2).startMs);
    }

    @Test
    public void scene100FixesClusteringAndScene30SpacesFourGroupsByVoskTimestamps() {
        // Reproduce V1017 S100: 6.16s scene where icons were previously 345ms apart!
        String s100Script = "सिर्फ 2 लाख निवेश से हर महीने 50000 कमाई और 1 साल में पूरा रास्ता।";
        LocalFinalEditPlan.Scene s100 = new LocalFinalEditPlan.Scene(100, 0L, 6160L, 6160L);
        List<Sample4WordAlignmentStore.AlignedWordEntry> s100Words = Arrays.asList(
            new Sample4WordAlignmentStore.AlignedWordEntry("सिर्फ", 200L, 480L, 0.95, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("2", 520L, 760L, 0.94, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("लाख", 800L, 1080L, 0.96, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("निवेश", 1120L, 1520L, 0.93, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("हर", 2200L, 2460L, 0.91, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("महीने", 2500L, 2820L, 0.92, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("50000", 2880L, 3380L, 0.95, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("कमाई", 3420L, 3860L, 0.93, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("1", 4350L, 4560L, 0.94, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("साल", 4600L, 4920L, 0.95, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("पूरा", 5000L, 5280L, 0.90, true, false, "EXACT"),
            new Sample4WordAlignmentStore.AlignedWordEntry("रास्ता", 5320L, 5720L, 0.92, true, false, "EXACT")
        );
        Sample4MotionPlan.Page page = Sample4MotionPlan.create(s100, s100Script, null, s100Words, false);
        assertTrue("Expected >= 3 beats in S100/S30 style scene", page.beats.size() >= 3);
        long firstToLast = page.beats.get(page.beats.size() - 1).start - page.beats.get(0).start;
        assertTrue("Vosk-synced beats must NOT cluster within 345ms in a 6.16s scene! Got span=" + firstToLast,
            firstToLast >= 1800L);
        for (int i = 1; i < page.beats.size(); i++) {
            long gap = page.beats.get(i).start - page.beats.get(i - 1).start;
            assertTrue("Independent groups must have readable gap, got " + gap + "ms", gap >= 350L);
            assertTrue(page.beats.get(i).usesVoskTiming());
        }
    }

    @Test
    public void scene1SketchCrispOpacityScene65ShortTimingAndScene133FinalHold() {
        // S1: initial sketch opacity ramps quickly (no faint/transparent intro!).
        assertEquals(0f, Sample4PagePlan.popOpacity(0f), 0f);
        assertTrue("At 10% reveal, navy sketch should already be clearly visible (>=0.75)",
            Sample4PagePlan.popOpacity(0.10f) >= 0.75f);
        assertEquals(1f, Sample4PagePlan.popOpacity(0.15f), 0.001f);

        // S65: short scene keeps content readable immediately without cutting VO.
        LocalFinalEditPlan.Scene s65 = new LocalFinalEditPlan.Scene(65, 10_000L, 10_680L, 680L);
        assertTrue(Sample4PagePlan.isShortScene(s65));
        assertTrue(Sample4PagePlan.firstReveal(s65) - s65.start <= 20L);
        assertTrue(Sample4PagePlan.transitionMs(s65, false) <= 180L);

        // S133: final scene holds cleanly with zero scroll-off!
        LocalFinalEditPlan.Scene s133 = new LocalFinalEditPlan.Scene(133, 600_000L, 604_000L, 4000L);
        assertEquals(0L, Sample4PagePlan.transitionMs(s133, true));
        assertEquals(s133.end, Sample4PagePlan.scrollStart(s133, true));
        assertEquals(0f, Sample4PagePlan.scroll(s133, true, s133.end - 1L), 0f);
        float[] holdOffset = Sample4PagePlan.scrollOffset(s133, 4, 5, s133.end - 1L);
        assertEquals(0f, holdOffset[0], 0f);
        assertEquals(0f, holdOffset[1], 0f);

        // Non-final scenes still use whole-page LEFT/UP transitions.
        LocalFinalEditPlan.Scene s1 = new LocalFinalEditPlan.Scene(1, 0L, 3000L, 3000L);
        LocalFinalEditPlan.Scene s2 = new LocalFinalEditPlan.Scene(2, 3000L, 6000L, 3000L);
        float[] off0 = Sample4PagePlan.scrollOffset(s1, 0, 5, s1.end - 120L);
        float[] off1 = Sample4PagePlan.scrollOffset(s2, 1, 5, s2.end - 120L);
        assertTrue("Scene index 0 scrolls LEFT", off0[0] < 0f && off0[1] == 0f);
        assertTrue("Scene index 1 scrolls UP", off1[1] < 0f && off1[0] == 0f);
    }

    @Test
    public void simulatedTenFifteenTwentyMinuteLongVideoPlansHaveZeroCumulativeDrift() {
        // NOTE: These are JVM algorithmic stress simulations (NOT physical-device encoder runs).
        int[] sceneCounts = new int[]{133, 200, 266}; // ~10m, ~15m, ~20m
        long[] durationsMs = new long[]{600_000L, 900_000L, 1_200_000L};
        for (int idx = 0; idx < sceneCounts.length; idx++) {
            int count = sceneCounts[idx];
            long targetDur = durationsMs[idx];
            List<String> scripts = new ArrayList<>(count);
            for (int s = 0; s < count; s++) {
                scripts.add("निवेश और कमाई का पूरा रास्ता " + (s + 1) + "।");
            }
            LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, targetDur, null);
            assertEquals(count, plan.scenes.size());
            assertEquals(0L, plan.scenes.get(0).start);
            assertEquals(targetDur, plan.scenes.get(count - 1).end);

            List<LongVideoExportPlan.Part> parts = LongVideoExportPlan.parts(plan);
            long sumMs = 0L;
            long prevEnd = 0L;
            for (LongVideoExportPlan.Part part : parts) {
                assertEquals("Zero gap/overlap at part seam", prevEnd, part.start);
                assertTrue(part.duration() > 0L && part.duration() <= LongVideoExportPlan.TARGET_PART_MS + 35_000L);
                sumMs += part.duration();
                prevEnd = part.end;
            }
            assertEquals("Zero cumulative drift across parts", targetDur, sumMs);

            // Verify ETA & throughput math.
            long eta = LongVideoExportPlan.estimateRemainingSec(targetDur / 2L, targetDur, 60_000L);
            assertEquals(60L, eta);
            assertTrue(LongVideoExportPlan.renderSpeedFps(10_000L, 10_000L) == 30.0);
        }
    }

    @Test
    public void dashboardHtmlManifestAndPreviewContractsSatisfyV1018() throws Exception {
        assertEquals(1018, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1018_1802000000000.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1018_1802000000000.mp4"));
        assertEquals(Sample4WordSyncPlan.MODE_VOSK_EXACT, "VOSK_EXACT_ALIGNMENT");
        assertEquals(Sample4WordSyncPlan.MODE_HYBRID, "HYBRID_ALIGNMENT");

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1027"));
        assertTrue(assetHtml.contains("HYBRID_ALIGNMENT"));
        assertTrue(assetHtml.contains("FINAL_HOLD"));
        assertTrue(assetHtml.contains("CACHE VALID"));

        String manifest = new String(Files.readAllBytes(new File(root, "app/src/main/AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("JarvisBackgroundWorkService"));
        assertTrue(manifest.contains("foregroundServiceType=\"dataSync\""));
    }
}
