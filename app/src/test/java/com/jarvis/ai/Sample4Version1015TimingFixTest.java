package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Version 1015 regression tests reproducing the exact Moto G96 5G / Android 16 V1014 timing bugs:
 * - Selected scenes [1, 30, 65, 100, 133] losing original scene IDs (becoming S1..S5)
 * - Preview re-weighting ignoring extracted segment durations (Scene 65 shrinking to 170ms)
 * - Short scenes (170ms, 250ms, 791ms) getting crushed by fixed exit transitions
 * - Non-consecutive preview scenes failing to alternate LEFT / UP transitions
 * - Optional genuine word/phrase timestamp loading, preview rebasing & honest fallback reporting
 * - 30 FPS ceil frame-grid quantization (zero narration clipping, <=33ms / 1-frame target)
 * - Version 1015 APK/HTML sync & preservation of V17, Poppins Bold V2, and V1013 preview actions
 */
public class Sample4Version1015TimingFixTest {

    private static Sample4NarrationClock makeSpeechClock(int durationMs, int[] pauseRangesMs) {
        int windows = (durationMs + Sample4NarrationClock.WINDOW_MS - 1) / Sample4NarrationClock.WINDOW_MS;
        float[] rms = new float[windows];
        for (int i = 0; i < windows; i++) {
            int t = i * Sample4NarrationClock.WINDOW_MS;
            boolean inPause = false;
            if (pauseRangesMs != null) {
                for (int p = 0; p + 1 < pauseRangesMs.length; p += 2) {
                    if (t >= pauseRangesMs[p] && t < pauseRangesMs[p + 1]) {
                        inPause = true;
                        break;
                    }
                }
            }
            rms[i] = inPause ? 0.0005f : 0.25f;
        }
        return new Sample4NarrationClock(rms);
    }

    private static File resolveProjectRoot() {
        File cwd = new File(".").getAbsoluteFile();
        if (cwd.getName().equals(".")) cwd = cwd.getParentFile();
        if (new File(cwd, "app/src/main/AndroidManifest.xml").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "app/src/main/AndroidManifest.xml").isFile()) {
            return parent;
        }
        return cwd;
    }

    @Test
    public void reproducesAndFixesExactFiveSceneV1014Bug_PreservesOriginalIdsAndBoundaries() throws Exception {
        List<Integer> originalIds = Arrays.asList(1, 30, 65, 100, 133);
        List<String> scripts = Arrays.asList(
            "धन्यवाद दोस्तों",
            "अगर आप ₹50,000 निवेश करके अपना बिजनेस शुरू करते हैं तो सही प्लानिंग, ग्राहक और लगातार सर्विस बहुत जरूरी होती है।",
            "आर्थिक सुरक्षा",
            "काम का दबाव बढ़ता है तो बचत और अनुशासन आपके परिवार की मुश्किल समय में सबसे बड़ी ताकत बनते हैं।",
            "नई स्किल सीखें"
        );
        // Exact observed durations including short Scene 65 and Scene 133.
        List<Long> exactDurations = Arrays.asList(1150L, 8860L, 620L, 7950L, 791L);
        long expectedTotal = 1150L + 8860L + 620L + 7950L + 791L;

        Sample4NarrationClock clock = makeSpeechClock((int) expectedTotal, new int[]{
            1000, 1150, 9800, 10010, 10540, 10630, 18400, 18580, 19250, 19371
        });

        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            originalIds, scripts, exactDurations, clock
        );

        assertEquals(expectedTotal, plan.duration);
        assertEquals(5, plan.scenes.size());
        long running = 0L;
        for (int i = 0; i < originalIds.size(); i++) {
            LocalFinalEditPlan.Scene sc = plan.scenes.get(i);
            assertEquals("Original scene ID must be preserved", (int) originalIds.get(i), sc.number);
            assertEquals("Exact segment start must match cumulative audio", running, sc.start);
            assertEquals("Exact segment end must match cumulative audio", running + exactDurations.get(i), sc.end);
            assertEquals("Exact duration must not be re-weighted", (long) exactDurations.get(i), sc.end - sc.start);
            running += exactDurations.get(i);
        }

        // Verify Sample4QualityReport reports S1, S30, S65, S100, S133 (never S1..S5).
        Sample4QualityReport report = Sample4QualityReport.evaluate(
            plan, scripts, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        ).withRuntimeMetrics(48L, 2048L, 17L, 3100L, expectedTotal, expectedTotal + 17L);

        JSONObject json = report.toJson();
        assertTrue(json.getBoolean("withinOneFrameSync"));
        assertEquals(33L, json.getLong("targetAvDriftMs"));
        assertEquals(2, json.getInt("shortSceneCount")); // 620ms and 791ms < 900ms
        assertFalse("Acoustic fallback must never claim exact word alignment", json.getBoolean("exactWordSyncClaimed"));

        JSONArray arr = json.getJSONArray("scenes");
        assertEquals(5, arr.length());
        for (int i = 0; i < originalIds.size(); i++) {
            JSONObject sJson = arr.getJSONObject(i);
            assertEquals((int) originalIds.get(i), sJson.getInt("sceneNumber"));
        }
        assertEquals("WHOLE_PAGE_SCROLL_LEFT", arr.getJSONObject(0).getString("transitionDirection"));
        assertEquals("WHOLE_PAGE_SCROLL_UP", arr.getJSONObject(1).getString("transitionDirection"));
        assertEquals("WHOLE_PAGE_SCROLL_LEFT", arr.getJSONObject(2).getString("transitionDirection"));
        assertEquals("WHOLE_PAGE_SCROLL_UP", arr.getJSONObject(3).getString("transitionDirection"));
        assertEquals("NONE", arr.getJSONObject(4).getString("transitionDirection"));
    }

    @Test
    public void shortScenesRemainReadableWithoutCuttingNarration_Including170msEdgeCase() {
        long[] shortDurations = new long[]{170L, 250L, 620L, 791L};
        for (long dur : shortDurations) {
            LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(65, 0L, dur, dur, null);
            assertTrue(Sample4PagePlan.isShortScene(scene));
            long trans = Sample4PagePlan.transitionMs(scene);
            long scroll = Sample4PagePlan.scrollStart(scene);
            long first = Sample4PagePlan.firstReveal(scene);

            assertTrue("Transition must leave >= 50% of short scene visible (dur=" + dur + ", trans=" + trans + ")",
                trans <= dur / 2L);
            assertTrue("First reveal must occur early on short scene (dur=" + dur + ", first=" + first + ")",
                first < scroll);

            Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, "आर्थिक सुरक्षा");
            List<Long> checks = Sample4PagePlan.visibleCheckTimes(scene, page, null);
            assertFalse("Short scene must have at least one settled pre-scroll frame for " + dur + "ms", checks.isEmpty());
            assertTrue(checks.get(checks.size() - 1) < scroll);
        }
    }

    @Test
    public void nonConsecutivePreviewAlternatesWholePageLeftAndUpByPositionIndex() {
        List<Integer> originalIds = Arrays.asList(1, 30, 65, 100, 133);
        List<String> scripts = Arrays.asList("एक", "दो", "तीन", "चार", "पाँच");
        List<Long> durs = Arrays.asList(2000L, 2000L, 2000L, 2000L, 2000L);
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(originalIds, scripts, durs, null);

        // Index 0 (S1) -> LEFT, Index 1 (S30) -> UP, Index 2 (S65) -> LEFT, Index 3 (S100) -> UP.
        float[] off0 = Sample4PagePlan.scrollOffset(plan.scenes.get(0), 0, 5, plan.scenes.get(0).end - 120L);
        float[] off1 = Sample4PagePlan.scrollOffset(plan.scenes.get(1), 1, 5, plan.scenes.get(1).end - 120L);
        float[] off2 = Sample4PagePlan.scrollOffset(plan.scenes.get(2), 2, 5, plan.scenes.get(2).end - 120L);
        float[] off3 = Sample4PagePlan.scrollOffset(plan.scenes.get(3), 3, 5, plan.scenes.get(3).end - 120L);

        assertTrue("Index 0 (S1) scrolls LEFT", off0[0] < 0f && off0[1] == 0f);
        assertTrue("Index 1 (S30) scrolls UP", off1[0] == 0f && off1[1] < 0f);
        assertTrue("Index 2 (S65) scrolls LEFT", off2[0] < 0f && off2[1] == 0f);
        assertTrue("Index 3 (S100) scrolls UP", off3[0] == 0f && off3[1] < 0f);
    }

    @Test
    public void wordAlignmentStoreParsesGenuineTimestampsAndHonorsFallbackWhenAbsent() throws Exception {
        // Empty JSON -> empty map, never fabricates timestamps.
        assertTrue(Sample4WordAlignmentStore.parseJson(new JSONObject("{}")).isEmpty());

        JSONObject root = new JSONObject(
            "{\"scenes\":{\"65\":[{\"word\":\"आर्थिक\",\"startMs\":200,\"endMs\":520,\"exactWord\":true},"
            + "{\"word\":\"सुरक्षा\",\"startMs\":540,\"endMs\":920,\"exactWord\":true}]}}"
        );
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> parsed =
            Sample4WordAlignmentStore.parseJson(root);
        assertNotNull(parsed.get(65));
        assertTrue(parsed.get(65).get("आर्थिक").exactWord);
        assertEquals(200L, parsed.get(65).get("आर्थिक").startMs);

        // Verify preview rebasing shifts global S65 offsets cleanly onto the preview clock.
        LocalFinalEditPlan fullPlan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 65),
            Arrays.asList("धन्यवाद", "आर्थिक सुरक्षा"),
            Arrays.asList(10_000L, 2_000L),
            null
        );
        JSONObject globalRoot = new JSONObject(
            "{\"scenes\":{\"65\":[{\"word\":\"आर्थिक\",\"startMs\":10200,\"endMs\":10520,\"exactWord\":true},"
            + "{\"word\":\"सुरक्षा\",\"startMs\":10540,\"endMs\":10920,\"exactWord\":true}]}}"
        );
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> fullAlign =
            Sample4WordAlignmentStore.parseJson(globalRoot);

        LocalFinalEditPlan previewPlan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 65),
            Arrays.asList("धन्यवाद", "आर्थिक सुरक्षा"),
            Arrays.asList(1_500L, 2_000L),
            null
        );
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> rebased =
            Sample4WordAlignmentStore.rebaseForPreview(fullAlign, fullPlan, previewPlan);
        assertEquals(1700L, rebased.get(65).get("आर्थिक").startMs);
        assertEquals(2020L, rebased.get(65).get("आर्थिक").endMs);
        assertEquals(2040L, rebased.get(65).get("सुरक्षा").startMs);

        // Report claims exact word sync ONLY for genuine exact-aligned metadata.
        Sample4QualityReport exactReport = Sample4QualityReport.evaluate(
            LocalFinalEditPlan.createWithExactSegments(
                Collections.singletonList(65),
                Collections.singletonList("आर्थिक सुरक्षा"),
                Collections.singletonList(2_000L),
                null
            ),
            Collections.singletonList("आर्थिक सुरक्षा"),
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.singletonMap(65, parsed.get(65))
        );
        assertEquals(Sample4WordSyncPlan.MODE_EXACT_WORD_TIMING, exactReport.primaryAlignmentMode);
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_HIGH, exactReport.scenes.get(0).alignmentConfidence);
        assertTrue(exactReport.toJson().getBoolean("exactWordSyncClaimed"));
    }

    @Test
    public void frameGrid30FpsNeverClipsAudioAndStaysWithinOneFrame() {
        long[] samples = new long[]{170L, 791L, 1150L, 19_371L, 623_456L, 1_200_011L};
        for (long durMs : samples) {
            long ceilFrames = Math.max(1L, (durMs * 30L + 999L) / 1000L);
            long gridMs = LocalFinalEditPlan.frameGridDurationMs(ceilFrames);
            assertTrue("Ceil frame grid must never clip narration (" + gridMs + " vs " + durMs + ")",
                gridMs >= durMs);
            assertTrue("Delta must stay within 1 frame (<=34ms), got " + (gridMs - durMs),
                gridMs - durMs <= 34L);
        }
    }

    @Test
    public void version1015HtmlAndPreviewContractsAreInSync() throws Exception {
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1015_1800000000000.mp4"));
        assertEquals("SAMPLE4_NATIVE_SKETCH_V17", Sample4PagePlan.MODE);
        assertEquals("SAMPLE_3D_POPPINS_BOLD_V2", Sample4Typography.SPEC_ID);

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1017"));
        assertTrue(assetHtml.contains("Scene Timings (Original IDs):"));
        assertTrue(assetHtml.contains("1-frame PASS"));
        assertTrue(assetHtml.contains("▶ Play Preview"));
        assertTrue(assetHtml.contains("📤 Share Preview"));
        assertTrue(assetHtml.contains("💾 Save to Gallery"));
    }
}
