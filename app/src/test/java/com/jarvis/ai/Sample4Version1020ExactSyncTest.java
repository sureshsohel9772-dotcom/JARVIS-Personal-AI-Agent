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
 * JARVIS V1020 exact semantic icon synchronization, authoritative transition timing,
 * honest coverage denominator, and package version safety regression suite.
 */
public class Sample4Version1020ExactSyncTest {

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

    private static Sample4WordAlignmentStore.AlignedWordEntry w(String word, long startMs, long endMs) {
        return new Sample4WordAlignmentStore.AlignedWordEntry(word, startMs, endMs, 0.94, true, false, "EXACT");
    }

    /**
     * Reproduces the S100_G2 failure pattern (WITHOUT any hardcoded scene ID logic):
     * a repeated stopword ("में") appears earlier in the first clause (11800ms) and again in the
     * second clause (14240ms). V1020 monotonic clause matching + semantic anchoring must lock
     * BOTH icon and text to 14240-14266ms (<=150ms), never dragging the icon back to 11800ms.
     */
    @Test
    public void repeatedStopwordInEarlierClauseCannotPullSecondIllustrationEarly() {
        String script = "इस साल में बड़ा बदलाव शुरू होगा, में तुम्हें अपनी प्रगति सुधारने के लगभग चार बड़े अवसर मिलेंगे";
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(100, 10_000L, 16_000L, 6000L);
        List<Sample4WordAlignmentStore.AlignedWordEntry> ordered = Arrays.asList(
            w("इस", 10_200L, 10_400L),
            w("साल", 10_420L, 10_760L),
            w("में", 11_800L, 11_960L),
            w("बड़ा", 12_000L, 12_300L),
            w("बदलाव", 12_320L, 12_800L),
            w("शुरू", 12_820L, 13_160L),
            w("होगा", 13_180L, 13_560L),
            w("में", 14_240L, 14_360L),
            w("तुम्हें", 14_380L, 14_620L),
            w("अपनी", 14_640L, 14_820L),
            w("प्रगति", 14_840L, 15_060L),
            w("सुधारने", 15_080L, 15_280L),
            w("के", 15_300L, 15_360L),
            w("लगभग", 15_380L, 15_460L),
            w("चार", 15_480L, 15_530L),
            w("बड़े", 15_540L, 15_570L),
            w("अवसर", 15_575L, 15_600L),
            w("मिलेंगे", 15_605L, 15_620L)
        );
        Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, script, null, ordered, false);
        assertTrue("Expected at least 2 beats", page.beats.size() >= 2);
        Sample4MotionPlan.Beat second = null;
        for (Sample4MotionPlan.Beat b : page.beats) {
            if (b.label.contains("प्रगति") || b.label.contains("अवसर")) {
                second = b;
                break;
            }
        }
        assertNotNull("Expected second clause beat", second);
        assertTrue("Second beat must NOT reveal near earlier stopword 11800ms (got " + second.start + "ms)",
            second.start >= 14_240L);
        assertEquals("Icon and Hindi text must share the exact same Vosk reveal timestamp",
            second.start, second.labelAt);
        assertTrue("Sync error must remain <= 150ms (got " + second.syncErrorMs + "ms)",
            second.syncErrorMs <= 150L);
        assertTrue("Authoritative clause window indices must be preserved",
            second.orderedStartIdx >= 7 && second.orderedEndIdx >= second.orderedStartIdx);
        assertTrue("Beat must use Vosk timing", second.usesVoskTiming());

        // Transition must NEVER start before authoritative Vosk speech end (15620ms).
        long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
        long scrollStart = Sample4PagePlan.scrollStart(scene, false, authEnd);
        assertTrue("Scroll must start >= authoritative speech end 15620ms (got " + scrollStart + "ms)",
            scrollStart >= 15_620L);
    }

    /**
     * Reproduces the S30_G4 failure pattern: 4 beats where the final phrase starts at 7220ms and ends at 8300ms.
     * V1020 removes legacy 420ms forced spacing / finishReserve pull-back and locks icon + text together.
     */
    @Test
    public void finalGroupDoesNotRevealPrematurelyAndTransitionWaitsForSpeechEnd() {
        String script = "5 लाख निवेश, हर महीने कमाई, दुकान खोलना, या समय बर्बाद करने की आदत?";
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(30, 0L, 8_600L, 8_600L);
        List<Sample4WordAlignmentStore.AlignedWordEntry> ordered = Arrays.asList(
            w("5", 300L, 520L),
            w("लाख", 540L, 860L),
            w("निवेश", 900L, 1_360L),
            w("हर", 2_100L, 2_320L),
            w("महीने", 2_350L, 2_760L),
            w("कमाई", 2_800L, 3_240L),
            w("दुकान", 4_400L, 4_920L),
            w("खोलना", 4_960L, 5_520L),
            w("या", 7_220L, 7_360L),
            w("समय", 7_380L, 7_600L),
            w("बर्बाद", 7_620L, 7_860L),
            w("करने", 7_880L, 8_020L),
            w("की", 8_040L, 8_110L),
            w("आदत", 8_120L, 8_300L)
        );
        Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, script, null, ordered, false);
        assertTrue("Expected >= 4 beats for S30", page.beats.size() >= 4);
        Sample4MotionPlan.Beat last = page.beats.get(page.beats.size() - 1);
        assertTrue("Last beat must wait until its spoken cue >= 7220ms (got " + last.start + "ms)",
            last.start >= 7_220L);
        assertEquals("Icon and text reveals must stay locked together", last.start, last.labelAt);
        assertTrue("Last beat sync error must stay <= 150ms (got " + last.syncErrorMs + "ms)",
            last.syncErrorMs <= 150L);

        // Verify transition starts strictly AFTER speech end 8300ms.
        long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
        assertTrue("Authoritative speech end should be 8300ms (got " + authEnd + "ms)", authEnd >= 8_300L);
        long scrollStart = Sample4PagePlan.scrollStart(scene, false, authEnd);
        assertTrue("Transition must NOT begin before speech ends at 8300ms (got " + scrollStart + "ms)",
            scrollStart >= 8_300L);
        assertEquals("Before scrollStart, scroll must be 0", 0f,
            Sample4PagePlan.scroll(scene, false, 8_299L, authEnd), 0f);
    }

    /** Ensures zero premature visibility before cue frame and immediate visible ink on cue frame. */
    @Test
    public void sourceTimelineRevealIsZeroBeforeCueAndImmediateOnCueFrame() {
        Sample4SourceTimeline.Reveal rv = new Sample4SourceTimeline.Reveal(14_266L, 14_900L);
        assertEquals("Must be invisible 1ms before cue", 0f, rv.progress(14_265L), 0f);
        assertTrue("Must show ink immediately at cue frame without off-by-one lag", rv.progress(14_266L) > 0f);
        assertEquals("Must reach full progress at end", 1f, rv.progress(14_900L), 0f);
        // Frame quantization frameAtOrAfter never returns a timestamp earlier than input.
        assertTrue(Sample4PagePlan.frameAtOrAfter(14_240L) >= 14_240L);
        assertTrue(Sample4PagePlan.frameAtOrAfter(14_240L) - 14_240L <= 34L);
    }

    /** Short scenes (<650ms) and zero-quiet-tail scenes use clean cut (0ms scroll) without altering VO. */
    @Test
    public void shortSceneCleanCutsForReadabilityAndFinalSceneHolds() {
        LocalFinalEditPlan.Scene shortScene = new LocalFinalEditPlan.Scene(65, 20_000L, 20_580L, 580L);
        assertEquals("Short scene <650ms with Vosk must clean-cut for maximum readability",
            0L, Sample4PagePlan.transitionMs(shortScene, false, 20_520L));
        assertEquals(20_580L, Sample4PagePlan.scrollStart(shortScene, false, 20_520L));
        assertEquals(0f, Sample4PagePlan.scroll(shortScene, false, 20_579L, 20_520L), 0f);

        LocalFinalEditPlan.Scene tightScene = new LocalFinalEditPlan.Scene(42, 30_000L, 33_000L, 3_000L);
        assertEquals("Scene with <66ms tail after authoritative speech must clean-cut",
            0L, Sample4PagePlan.transitionMs(tightScene, false, 29_950L + 3_000L));

        LocalFinalEditPlan.Scene finalScene = new LocalFinalEditPlan.Scene(133, 600_000L, 604_600L, 4_600L);
        assertEquals(0L, Sample4PagePlan.transitionMs(finalScene, true, 604_000L));
        assertEquals(0f, Sample4PagePlan.scroll(finalScene, true, 604_599L, 604_000L), 0f);
    }

    /**
     * Honest denominator audit: 1583 matched out of 1636 total script words MUST report 96.8%,
     * NOT 100%, and legacy caches without recognizedWordCount MUST stay -1 (NOT_RECORDED).
     */
    @Test
    public void qualityReportSeparatesScriptAndRecognizedDenominatorsAndGradesFailuresHonestly() throws Exception {
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(1, 2),
            Arrays.asList("आर्थिक सुरक्षा जरूरी है।", "जय हिन्द।"),
            Arrays.asList(3_000L, 2_500L),
            null
        );
        List<String> scripts = Arrays.asList("आर्थिक सुरक्षा जरूरी है।", "जय हिन्द।");
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> ordered = new HashMap<>();
        ordered.put(1, Arrays.asList(w("आर्थिक", 400L, 800L), w("सुरक्षा", 900L, 1_300L)));
        ordered.put(2, Arrays.asList(w("जय", 3_400L, 3_800L), w("हिन्द", 3_850L, 4_250L)));

        Sample4QualityReport base = Sample4QualityReport.evaluate(
            plan, scripts, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), ordered
        );
        // Simulate a premature icon callback (2440ms early) on scene 1 beat 0.
        Map<Integer, Sample4ArtworkOverlay.SceneTrace> traces = new HashMap<>();
        Sample4ArtworkOverlay.SceneTrace t1 = new Sample4ArtworkOverlay.SceneTrace(1, 1);
        t1.framesRendered = 90;
        t1.recordIcon(0, 100L);
        t1.recordText(0, 400L);
        t1.transitionStartMs = 2_800L;
        t1.transitionEndMs = 3_000L;
        traces.put(1, t1);

        Sample4ArtworkOverlay.SceneTrace t2 = new Sample4ArtworkOverlay.SceneTrace(2, 1);
        t2.framesRendered = 75;
        t2.recordIcon(0, 3_400L);
        t2.recordText(0, 3_400L);
        t2.settledFrameStartMs = 4_800L;
        t2.lastRenderedMs = 5_467L;
        traces.put(2, t2);

        Sample4QualityReport report = base
            .withRenderedFrameTraces(traces)
            .withWordCoverage(1636, 1636, 1583)
            .withPackageVersion(1520, "1.0.1520");

        JSONObject j = report.toJson();
        assertEquals("V1028", j.getString("engineVersion"));
        assertEquals(1520, j.getInt("packageVersionCode"));
        assertEquals("1.0.1520", j.getString("packageVersionName"));
        assertEquals(Sample4QualityReport.TIMING_BASIS_RENDERED, j.getString("timingBasis"));
        assertTrue(j.getString("verificationNote").contains("not decoded MP4 pixel inspection"));
        assertEquals(1636, j.getInt("totalScriptWords"));
        assertEquals(1636, j.getInt("totalRecognizedWords"));
        assertEquals(1583, j.getInt("matchedScriptWords"));
        assertEquals(53, j.getInt("unmatchedScriptWords"));
        assertEquals(96.8, j.getDouble("exactScriptWordCoveragePercent"), 0.05);
        assertEquals(96.8, j.getDouble("exactCoveragePercent"), 0.05);
        assertTrue("Event >150ms early must be counted", j.getInt("eventsExceeding150Ms") >= 1);
        assertFalse(j.getBoolean("allRevealsWithin150Ms"));
        assertTrue(j.getLong("p95RevealSyncErrorMs") >= 250L);

        JSONObject s1 = j.getJSONArray("scenes").getJSONObject(0);
        assertFalse("Scene with >150ms reveal error must FAIL honestly", s1.getBoolean("passed"));
        JSONObject ev0 = s1.getJSONArray("revealEvents").getJSONObject(0);
        assertEquals("FAIL", ev0.getString("syncStatus"));
        assertEquals("EARLY", ev0.getString("iconDirection"));

        JSONObject s2 = j.getJSONArray("scenes").getJSONObject(1);
        assertEquals("FINAL_HOLD", s2.getString("transitionDirection"));
        assertEquals(667L, s2.getLong("observedFinalHoldMs"));

        // Legacy withWordCounts() overload leaves recognizedWordCount as -1 (never fakes it!).
        Sample4QualityReport legacy = base.withWordCounts(1636, 1583);
        assertEquals(-1, legacy.toJson().getInt("totalRecognizedWords"));
        assertTrue(legacy.toJson().getString("copyableReport").contains("NOT_RECORDED"));
    }

    /** Sweep across diverse synthetic Hindi scripts verifying zero premature Vosk reveals and monotonic ordering. */
    @Test
    public void generalizedMultiSceneSweepMaintainsMonotonicVoskAnchoring() {
        String[] scripts = new String[]{
            "पहले निवेश समझो, फिर मुनाफा और बचत की योजना बनाओ।",
            "अगर समय बर्बाद करोगे तो मौका हाथ से निकल जाएगा और नुकसान होगा।",
            "हर महीने कमाई बढ़ाओ, ग्राहक बनाओ और सर्विस पैकेज तैयार करो।"
        };
        for (int sIdx = 0; sIdx < scripts.length; sIdx++) {
            String sc = scripts[sIdx];
            LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(sIdx + 10, 0L, 9_000L, 9_000L);
            List<String> tokens = HindiScriptForcedAligner.tokenizeOriginal(sc);
            long t = 400L;
            List<Sample4WordAlignmentStore.AlignedWordEntry> ordered = new java.util.ArrayList<>();
            for (String tok : tokens) {
                ordered.add(w(tok, t, t + 280L));
                t += 360L;
            }
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, sc, null, ordered, false);
            long prevStart = -1L;
            for (Sample4MotionPlan.Beat b : page.beats) {
                assertTrue("Beat starts must be monotonic in scene " + scene.number, b.start >= prevStart);
                prevStart = b.start;
                if (b.usesVoskTiming()) {
                    assertTrue("Vosk beat must never start before its cue in scene " + scene.number,
                        b.start + 33L >= b.semanticCueMs);
                    assertEquals("Icon and text must stay locked in scene " + scene.number, b.start, b.labelAt);
                    assertTrue("Vosk beat sync error must stay <= 150ms in scene " + scene.number,
                        b.syncErrorMs <= 150L);
                }
            }
            long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
            long scroll = Sample4PagePlan.scrollStart(scene, false, authEnd);
            assertTrue("Transition must wait for speech end in scene " + scene.number, scroll >= authEnd);
        }
    }

    /** Version info separation, preview naming, and byte-identical HTML dashboard contracts. */
    @Test
    public void versionInfoPreviewNamingAndDashboardHtmlMatchV1020() throws Exception {
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertTrue("Local default package code must exceed distributed V1021 Build #515 (1515)",
            JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE > 1515);
        assertEquals(1528, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1528", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals(1020, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1020_1804000000000.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1020_1804000000000.mp4"));

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1028"));
        assertTrue(assetHtml.contains("exactScriptWordCoveragePercent"));
        assertTrue(assetHtml.contains("CLEAN_CUT"));
        assertTrue(assetHtml.contains("CALLBACK_VERIFIED"));
        assertTrue(assetHtml.contains("p95="));
        assertTrue(assetHtml.contains("Engine: "));
    }
}
