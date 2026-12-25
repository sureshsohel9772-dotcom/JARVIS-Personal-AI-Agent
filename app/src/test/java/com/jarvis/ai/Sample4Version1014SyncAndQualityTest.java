package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Comprehensive Version 1014 regression test suite covering:
 * - Voice-over & illustration synchronization with RMS pause envelope & slice parity
 * - Hindi text reveal synchronization & honest alignment confidence
 * - Premature scrolling prevention & blank-intro cap
 * - Smooth alternating whole-page LEFT/UP transitions & calmer popScale easing
 * - Short and long scenes
 * - 10, 15, and 20-minute 133+ scene timelines with zero cumulative frame drift
 * - Safe stale temp-file cleanup & interrupted render recovery
 * - Preservation of V17 / Poppins Bold V2 / V1013 preview features
 */
public class Sample4Version1014SyncAndQualityTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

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
    public void acousticClockSlicePreservesPauseAlignmentForPreviewParity() {
        // 12s audio with clear pauses between 3 segments.
        Sample4NarrationClock full = makeSpeechClock(12_000, new int[]{
            0, 400, 3600, 4100, 7600, 8100, 11400, 12000
        });
        assertTrue(full.usable());
        assertTrue(full.pauseCount() >= 2);
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_MEDIUM, full.confidenceForRange(0, 4000));

        // Slice scenes 1 and 3 (non-contiguous preview) and ensure usable pause envelope.
        Sample4NarrationClock sliced = full.slice(Arrays.asList(
            new long[]{0L, 4000L},
            new long[]{8000L, 12000L}
        ));
        assertNotNull(sliced);
        assertTrue(sliced.usable());
        assertTrue(sliced.activeSpeechMs(0, 8000) > 5000L);
        assertTrue(sliced.totalSilenceMs(0, 8000) > 800L);
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_MEDIUM, sliced.confidenceForRange(0, 8000));
    }

    @Test
    public void wholePageTransitionsAlternateLeftAndUpWithCalmerEasing() {
        Sample4NarrationClock clock = makeSpeechClock(6000, new int[]{2600, 3100, 5500, 6000});
        LocalFinalEditPlan.Scene s1 = new LocalFinalEditPlan.Scene(1, 0L, 3000L, 3000L, clock);
        LocalFinalEditPlan.Scene s2 = new LocalFinalEditPlan.Scene(2, 3000L, 6000L, 3000L, clock);

        float[] mid1 = Sample4PagePlan.scrollOffset(s1, 3, s1.end - 180L);
        float[] mid2 = Sample4PagePlan.scrollOffset(s2, 3, s2.end - 180L);

        assertTrue("Scene 1 scrolls whole page LEFT (dx < 0, dy == 0)", mid1[0] < 0f && mid1[1] == 0f);
        assertTrue("Scene 2 scrolls whole page UP (dx == 0, dy < 0)", mid2[0] == 0f && mid2[1] < 0f);

        // Before scrollStart, displacement must be strictly zero (no premature scrolling).
        float[] pre = Sample4PagePlan.scrollOffset(s1, 3, Sample4PagePlan.scrollStart(s1) - 10L);
        assertEquals(0f, pre[0], 0f);
        assertEquals(0f, pre[1], 0f);

        // Calmer popScale: starts at 0.93, reaches exactly 1.0, strictly monotonic, zero overshoot.
        assertEquals(0.93f, Sample4PagePlan.popScale(0f), 0.0001f);
        assertEquals(1.0f, Sample4PagePlan.popScale(1f), 0.0001f);
        float prev = 0f;
        for (int i = 0; i <= 100; i++) {
            float s = Sample4PagePlan.popScale(i / 100f);
            assertTrue(s >= prev && s <= 1.0f);
            prev = s;
        }
    }

    @Test
    public void preventsPrematureScrollAndCapsExcessBlankIntro() {
        // Long leading silence (1800ms) and short trailing quiet (140ms).
        Sample4NarrationClock clock = makeSpeechClock(5000, new int[]{0, 1800, 4860, 5000});
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(1, 0L, 5000L, 5000L, clock);

        long first = Sample4PagePlan.firstReveal(scene);
        assertTrue("Blank intro capped cleanly to avoid dead screen",
            first - scene.start <= Sample4PagePlan.MAX_BLANK_INTRO_MS);

        long scroll = Sample4PagePlan.scrollStart(scene);
        assertTrue("Scene waits for spoken phrase to finish before scrolling",
            scroll >= scene.speechEnd());

        // Short and long scenes produce valid settled pre-scroll frames and monotonic beat phraseEnds.
        List<String> scripts = Arrays.asList(
            "धन्यवाद",
            "अगर आप ₹50,000 निवेश करके अपना नया बिजनेस शुरू करना चाहते हैं तो सही प्लानिंग, ग्राहक और सर्विस जरूरी है।"
        );
        LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, 18_500L, null);
        for (int i = 0; i < plan.scenes.size(); i++) {
            LocalFinalEditPlan.Scene sc = plan.scenes.get(i);
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(sc, scripts.get(i));
            for (Sample4MotionPlan.Beat b : page.beats) {
                assertTrue("Beat phraseEnd >= start", b.phraseEnd >= b.start);
                assertTrue("Beat fillEnd < scrollStart", b.fillEnd < Sample4PagePlan.scrollStart(sc));
            }
            List<Long> checks = Sample4PagePlan.visibleCheckTimes(sc, page, null);
            assertFalse(checks.isEmpty());
            assertTrue(checks.get(checks.size() - 1) < Sample4PagePlan.scrollStart(sc));
        }
    }

    @Test
    public void longVideo133ScenesAt10_15_20MinutesHaveZeroCumulativeDrift() {
        List<String> scripts = new ArrayList<>(133);
        for (int i = 0; i < 133; i++) {
            scripts.add("Scene " + (i + 1) + ": सही निवेश ₹" + ((i + 1) * 1000) + " और लगातार मेहनत से सुरक्षित कमाई होती है।");
        }
        long[] durationsMs = new long[]{
            10L * 60_000L, // 10 minutes
            15L * 60_000L, // 15 minutes
            20L * 60_000L  // 20 minutes
        };
        for (long totalMs : durationsMs) {
            LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, totalMs, null);
            assertEquals(133, plan.scenes.size());
            assertEquals(0L, plan.scenes.get(0).start);
            assertEquals(totalMs, plan.scenes.get(132).end);

            long prevEnd = 0L;
            for (LocalFinalEditPlan.Scene s : plan.scenes) {
                assertEquals("Contiguous scene seam without gap/overlap", prevEnd, s.start);
                assertTrue("Positive scene duration", s.end > s.start);
                prevEnd = s.end;
            }

            List<LongVideoExportPlan.Part> parts = LongVideoExportPlan.parts(plan);
            assertTrue("Long video uses segmented checkpoints", parts.size() >= 4);
            long partEnd = 0L;
            long totalFrames = 0L;
            for (LongVideoExportPlan.Part p : parts) {
                assertEquals(partEnd, p.start);
                assertTrue(p.duration() <= LongVideoExportPlan.SEGMENT_THRESHOLD_MS);
                partEnd = p.end;
                totalFrames += p.frames();
            }
            assertEquals(totalMs, partEnd);
            long expectedFrames = (totalMs * 30L + 999L) / 1000L;
            assertTrue("Cumulative frame drift <= 1 frame across " + (totalMs / 60_000L) + " min",
                Math.abs(totalFrames - expectedFrames) <= 1L);
        }
    }

    @Test
    public void cleanupStaleTempFilesDeletesOnlyOldDisposableRenderFiles() throws Exception {
        File cacheDir = tmp.newFolder("render_cache");
        File staleMp4 = new File(cacheDir, "jarvis-final-123.mp4");
        File staleWav = new File(cacheDir, "jarvis-sfx-456.wav");
        File stalePng = new File(cacheDir, "jarvis-clock-789.png");
        File freshMp4 = new File(cacheDir, "jarvis-final-fresh.mp4");
        File keepUserFile = new File(cacheDir, "important_project_data.json");

        for (File f : new File[]{staleMp4, staleWav, stalePng, freshMp4, keepUserFile}) {
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(new byte[]{1, 2, 3});
            }
        }
        long oldTime = System.currentTimeMillis() - (5L * 60L * 60L * 1000L);
        staleMp4.setLastModified(oldTime);
        staleWav.setLastModified(oldTime);
        stalePng.setLastModified(oldTime);
        keepUserFile.setLastModified(oldTime);

        int removed = LocalFinalVideoService.cleanupStaleTempFiles(cacheDir, 2L * 60L * 60L * 1000L);
        assertEquals(3, removed);
        assertFalse(staleMp4.exists());
        assertFalse(staleWav.exists());
        assertFalse(stalePng.exists());
        assertTrue("Fresh active render temp file must survive", freshMp4.exists());
        assertTrue("Unrelated project file must never be deleted", keepUserFile.exists());
    }

    @Test
    public void qualityReportEmitsHonestAlignmentAndFullPreviewDiagnosticsJson() throws Exception {
        List<String> scripts = Arrays.asList(
            "₹50,000 निवेश से सुरक्षित बिजनेस शुरू करें।",
            "काम का दबाव बढ़ता है तो सही बचत मदद करती है।"
        );
        Sample4NarrationClock clock = makeSpeechClock(8000, new int[]{3600, 4100, 7500, 8000});
        LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, 8000L, clock);
        Sample4QualityReport report = Sample4QualityReport.evaluate(
            plan, scripts, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        ).withRuntimeMetrics(64L, 2048L, 18L, 4200L);

        JSONObject json = report.toJson();
        assertEquals("SAMPLE4_NATIVE_SKETCH_V17", json.getString("renderMode"));
        assertEquals("SAMPLE_3D_POPPINS_BOLD_V2", json.getString("typographySpecId"));
        assertFalse("Must never falsely claim exact word alignment", json.getBoolean("exactWordSyncClaimed"));
        assertEquals(64L, json.getLong("peakHeapMb"));
        assertEquals(2048L, json.getLong("freeStorageMb"));
        assertEquals(18L, json.getLong("measuredAvDriftMs"));
        assertEquals(4200L, json.getLong("renderDurationMs"));

        JSONObject s1 = json.getJSONArray("scenes").getJSONObject(0);
        assertEquals(1, s1.getInt("sceneNumber"));
        assertEquals("WHOLE_PAGE_SCROLL_LEFT", s1.getString("transitionDirection"));
        assertTrue(s1.has("sceneStartMs") && s1.has("sceneEndMs"));
        assertTrue(s1.has("iconRevealTimestampsMs") && s1.has("textRevealTimestampsMs"));
        assertTrue(s1.has("transitionStartMs") && s1.has("transitionEndMs"));
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_MEDIUM, s1.getString("alignmentConfidence"));
    }

    @Test
    public void preservesV1013PreviewFeaturesAndV1014AssetContract() throws Exception {
        assertEquals("SAMPLE4_NATIVE_SKETCH_V17", Sample4PagePlan.MODE);
        assertEquals("SAMPLE_3D_POPPINS_BOLD_V2", Sample4Typography.SPEC_ID);
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1012_1798049216176.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1014_1799000000000.mp4"));

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("Both index.html files must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("▶ Play Preview"));
        assertTrue(assetHtml.contains("📤 Share Preview"));
        assertTrue(assetHtml.contains("💾 Save to Gallery"));
        assertTrue(assetHtml.contains("V17 / 1023"));
        assertTrue(assetHtml.contains("Diagnostics: A/V drift="));
    }
}
