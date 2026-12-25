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
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1021 full video render stability & adaptive 30 FPS frame scheduling regression suite.
 * Covers exact Scene 43 4ms pre-scroll gap recovery, frame-index quantization, adaptive drawing,
 * CLEAN_CUT fallback, ultra-short scenes, 133-scene / 10m / 15m / 20m timeline preflight,
 * V1020 semantic sync preservation, resume safety, and version/dashboard contracts.
 *
 * NOTE: These are fast JVM timeline/scheduler unit & simulation tests — they do NOT execute
 * Android MediaCodec hardware encoding on a physical Moto G96 device.
 */
public class Sample4Version1021StabilityTest {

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

    private static Sample4ArtworkSlots.SourceLayout singleSlotLayout() {
        Sample4ArtworkSlots.Bounds canvas = new Sample4ArtworkSlots.Bounds(0, 0, 1000, 600);
        Sample4ArtworkSlots.Part part = new Sample4ArtworkSlots.Part(
            new Sample4ArtworkSlots.Bounds(100, 100, 450, 450), 0, false);
        return new Sample4ArtworkSlots.SourceLayout(canvas, Collections.singletonList(part));
    }

    private static LocalFinalEditPlan syntheticProject(int sceneCount, long totalDurationMs) {
        List<Integer> nums = new ArrayList<>(sceneCount);
        List<String> scripts = new ArrayList<>(sceneCount);
        List<Long> durs = new ArrayList<>(sceneCount);
        long base = totalDurationMs / sceneCount;
        long assigned = 0L;
        for (int i = 0; i < sceneCount; i++) {
            nums.add(i + 1);
            // Include a mix of normal, tight, and ultra-short scenes to stress adaptive recovery.
            long d;
            if (i == sceneCount - 1) {
                d = totalDurationMs - assigned;
            } else if (i % 43 == 42) {
                d = Math.max(480L, base / 3L);
            } else if (i % 29 == 14) {
                d = Math.max(2500L, base + 400L);
            } else {
                d = base;
            }
            long remaining = totalDurationMs - assigned - d;
            long minNeededForRest = (sceneCount - 1 - i) * 300L;
            if (i < sceneCount - 1 && remaining < minNeededForRest) {
                d = Math.max(300L, (totalDurationMs - assigned) / (sceneCount - i));
            }
            assigned += d;
            durs.add(d);
            scripts.add(i % 2 == 0
                ? "यह समय बदलाव और बचत के लिए महत्वपूर्ण है।"
                : "मेहनत, निवेश और सही योजना से सफलता मिलती है।");
        }
        return LocalFinalEditPlan.createWithExactSegments(nums, scripts, durs, null);
    }

    private static Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> syntheticVoskAlignments(
        LocalFinalEditPlan plan, List<String> scripts
    ) {
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> map = new HashMap<>();
        for (int i = 0; i < plan.scenes.size(); i++) {
            LocalFinalEditPlan.Scene sc = plan.scenes.get(i);
            List<String> toks = HindiScriptForcedAligner.tokenizeOriginal(scripts.get(i));
            if (toks.isEmpty()) continue;
            long dur = Math.max(1L, sc.end - sc.start);
            long usable = Math.max(1L, dur - Math.min(200L, dur / 5L));
            long step = Math.max(1L, usable / toks.size());
            List<Sample4WordAlignmentStore.AlignedWordEntry> words = new ArrayList<>(toks.size());
            for (int j = 0; j < toks.size(); j++) {
                long ws = sc.start + Math.min(usable - 1L, j * step);
                long we = Math.min(sc.end, ws + Math.max(1L, step - Math.min(20L, step / 4L)));
                // Inject Scene 43-style tight ending right before scroll on every 43rd scene.
                if (sc.number == 43 && j == toks.size() - 1) {
                    we = Math.min(sc.end, Math.max(ws + 1L, sc.end - 4L));
                }
                words.add(w(toks.get(j), ws, we));
            }
            map.put(sc.number, words);
        }
        return map;
    }

    @Test
    public void frameIndexQuantizationIsExactAt30Fps() {
        assertEquals(30, Sample4PagePlan.FPS);
        // Frame 0 = 0ms, Frame 1 = 33ms, Frame 2 = 66ms, Frame 3 = 100ms
        assertEquals(0L, Sample4PagePlan.frameMs(0L));
        assertEquals(33L, Sample4PagePlan.frameMs(1L));
        assertEquals(66L, Sample4PagePlan.frameMs(2L));
        assertEquals(100L, Sample4PagePlan.frameMs(3L));

        // Exact Scene 43 boundary check: scroll=231000 -> frame 6930 (231000ms), last pre-scroll frame 6929 (230966ms).
        assertEquals(6930L, Sample4PagePlan.frameIndexAtOrBefore(231_000L));
        assertEquals(230_966L, Sample4PagePlan.lastPreScrollFrameMs(231_000L));
        assertTrue(Sample4PagePlan.lastPreScrollFrameMs(231_000L) < 231_000L);
        assertEquals(230_966L, Sample4PagePlan.frameAtOrBefore(230_996L));
        assertEquals(231_000L, Sample4PagePlan.frameAtOrAfter(230_996L));
        // frameAtOrAfter never returns earlier than input.
        for (long ms : new long[]{0L, 1L, 33L, 34L, 66L, 67L, 99L, 100L, 229_400L, 230_996L, 231_000L}) {
            assertTrue("frameAtOrAfter(" + ms + ") must be >= input", Sample4PagePlan.frameAtOrAfter(ms) >= ms);
            assertTrue("frameAtOrBefore(" + ms + ") must be <= input", Sample4PagePlan.frameAtOrBefore(ms) <= ms);
        }
    }

    @Test
    public void exactScene43FourMillisecondGapRecoversCleanlyWithSettledPreScrollFrame() {
        // Reproduce exact failing numbers from Moto G96 V1020: first=229400, settled=230996, scroll=231000.
        LocalFinalEditPlan.Scene s43 = new LocalFinalEditPlan.Scene(43, 229_000L, 231_400L, 2_400L);
        Sample4MotionPlan.Beat beat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.CALENDAR,
            "समय",
            0,
            229_400L,
            230_996L, // Only 4ms before 231000ms scroll!
            229_400L,
            false,
            230_996L,
            Sample4WordSyncPlan.MODE_VOSK_EXACT,
            229_400L,
            230_996L,
            0L,
            0.95,
            0,
            1
        );
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("बदलाव", 229_400L, Collections.singletonList(beat));
        Sample4ArtworkSlots.SourceLayout layout = singleSlotLayout();
        Sample4SourceTimeline src = Sample4SourceTimeline.create(s43, page, layout, false)
            .withAdjustedReveals(
                Collections.singletonList(new Sample4SourceTimeline.Reveal(229_400L, 230_996L, true)),
                new long[]{229_400L}
            );

        // Uncorrected call with scroll=231000 must still trigger strict validation error (never disabled).
        try {
            Sample4PagePlan.visibleCheckTimesForScroll(s43, page, src, 231_000L);
            fail("Strict validation must catch settled=230996 > lastPreScrollFrame=230966");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("No settled pre-scroll frame"));
        }

        // Preflight scheduler must automatically recover while preserving Vosk cueStart (229400ms).
        Sample4PreflightScheduler.ResolvedScene resolved = Sample4PreflightScheduler.resolveScene(
            s43, page, src, false, 230_996L, 229_000L
        );
        assertTrue("Preflight must mark Scene 43 auto-corrected", resolved.autoCorrected);
        assertFalse("Scene 43 must have zero unresolved errors after recovery: " + resolved.unresolvedErrors,
            resolved.hasUnresolvedErrors());
        assertEquals("Vosk semantic cue must NEVER be pulled earlier", 229_400L, resolved.page.beats.get(0).start);
        assertEquals("Icon and text must stay locked", 229_400L, resolved.page.beats.get(0).labelAt);
        long late = Sample4PagePlan.lastPreScrollFrameMs(resolved.scrollStartMs);
        assertTrue("Beat fill must finish on or before last pre-scroll frame",
            resolved.page.beats.get(0).fillEnd <= late);
        assertTrue("Source reveal must finish before scroll",
            resolved.sourceTimeline.reveals.get(0).end < resolved.scrollStartMs);
        assertTrue("At least one check time must exist on pre-scroll grid", !resolved.checkTimes.isEmpty());
        assertTrue("Transition must not start before speech end", resolved.scrollStartMs >= 230_996L);
    }

    @Test
    public void adaptiveDrawingCompressesWithoutMovingVoskCueEarlier() {
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(12, 10_000L, 12_500L, 2_500L);
        // Cue starts at 11900, fillEnd overflows to 12490 (past pre-scroll frame), auth speech ends at 12050.
        Sample4MotionPlan.Beat beat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.CONTRACT, "सुरक्षा", 0, 11_900L, 12_490L, 11_900L,
            false, 12_050L, Sample4WordSyncPlan.MODE_VOSK_EXACT, 11_900L, 12_050L, 0L, 0.96, 0, 1
        );
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("", 10_000L, Collections.singletonList(beat));
        Sample4PreflightScheduler.ResolvedScene rs = Sample4PreflightScheduler.resolveScene(
            scene, page, null, false, 12_050L, 10_000L
        );
        assertFalse(rs.hasUnresolvedErrors());
        assertTrue(rs.autoCorrected);
        assertTrue(rs.drawingAdjusted);
        assertEquals("Vosk reveal must not move earlier", 11_900L, rs.page.beats.get(0).start);
        assertTrue(rs.page.beats.get(0).fillEnd <= Sample4PagePlan.lastPreScrollFrameMs(rs.scrollStartMs));
        assertTrue(rs.scrollStartMs >= 12_050L);
    }

    @Test
    public void cleanCutFallbackWhenSafeScrollCannotFit() {
        // Authoritative narration ends just 25ms before scene end (< MIN_SAFE_SCROLL_MS = 66ms).
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(55, 50_000L, 53_000L, 3_000L);
        Sample4MotionPlan.Beat beat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.EARNINGS, "लाभ", 0, 52_200L, 52_990L, 52_200L,
            false, 52_975L, Sample4WordSyncPlan.MODE_VOSK_EXACT, 52_200L, 52_975L, 0L, 0.94, 0, 1
        );
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("", 50_000L, Collections.singletonList(beat));
        Sample4PreflightScheduler.ResolvedScene rs = Sample4PreflightScheduler.resolveScene(
            scene, page, null, false, 52_975L, 50_000L
        );
        assertFalse(rs.hasUnresolvedErrors());
        assertTrue("Expected CLEAN_CUT fallback", rs.cleanCut);
        assertEquals(0L, rs.transitionMs);
        assertEquals(scene.end, rs.scrollStartMs);
        assertEquals(0f, Sample4PagePlan.scrollForStart(scene, false, rs.scrollStartMs, scene.end - 1L), 0f);
        float[] off = Sample4PagePlan.scrollOffsetForStart(scene, 54, 133, rs.scrollStartMs, scene.end - 1L);
        assertEquals(0f, off[0], 0f);
        assertEquals(0f, off[1], 0f);
    }

    @Test
    public void ultraShortSceneUsesImmediateCompleteRevealAtCueFrame() {
        Sample4SourceTimeline.Reveal immediate = new Sample4SourceTimeline.Reveal(20_100L, 20_100L, true);
        assertEquals(20_100L, immediate.start);
        assertEquals(20_100L, immediate.end);
        assertEquals("Must be invisible before cue", 0f, immediate.progress(20_099L), 0f);
        assertEquals("Must be immediately complete at cue frame", 1f, immediate.progress(20_100L), 0f);

        LocalFinalEditPlan.Scene tiny = new LocalFinalEditPlan.Scene(65, 20_000L, 20_120L, 120L);
        Sample4MotionPlan.Beat beat = new Sample4MotionPlan.Beat(
            Sample4RecoveryPlan.Icon.ROADMAP, "खास", 0, 20_115L, 20_150L, 20_115L,
            false, 20_118L, Sample4WordSyncPlan.MODE_VOSK_EXACT, 20_115L, 20_118L, 0L, 0.90, 0, 0
        );
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("", 20_000L, Collections.singletonList(beat));
        Sample4PreflightScheduler.ResolvedScene rs = Sample4PreflightScheduler.resolveScene(
            tiny, page, null, false, 20_118L, 20_000L
        );
        assertFalse("Ultra-short scene must resolve with 0 unresolved errors: " + rs.unresolvedErrors,
            rs.hasUnresolvedErrors());
        assertTrue(rs.cleanCut);
        assertTrue(rs.shortSceneSimplified);
        assertEquals(rs.page.beats.get(0).start, rs.page.beats.get(0).fillEnd);
        assertTrue(rs.page.beats.get(0).fillEnd <= Sample4PagePlan.lastPreScrollFrameMs(rs.scrollStartMs));
    }

    @Test
    public void v1020SemanticSyncPreservedUnderV1021Scheduler() {
        String script = "इस साल में बड़ा बदलाव शुरू होगा, में तुम्हें अपनी प्रगति सुधारने के अवसर मिलेंगे";
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(100, 10_000L, 16_000L, 6_000L);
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
            w("अवसर", 15_380L, 15_600L),
            w("मिलेंगे", 15_620L, 15_820L)
        );
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(
            Collections.singletonList(100),
            Collections.singletonList(script),
            Collections.singletonList(6_000L),
            null
        );
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> map = new HashMap<>();
        map.put(100, ordered);
        Sample4PreflightScheduler.PreflightReport pre = Sample4PreflightScheduler.validateAndResolve(
            plan, Collections.singletonList(script), Collections.emptyMap(), map, Collections.emptyMap()
        );
        assertTrue(pre.isReadyToEncode());
        Sample4PreflightScheduler.ResolvedScene rs = pre.scenesByNumber.get(100);
        assertNotNull(rs);
        assertTrue(rs.isFinalScene);
        assertEquals("Final scene must hold at scene.end", plan.scenes.get(0).end, rs.scrollStartMs);
        Sample4MotionPlan.Beat second = null;
        for (Sample4MotionPlan.Beat b : rs.page.beats) {
            if (b.label.contains("प्रगति") || b.label.contains("अवसर")) {
                second = b;
                break;
            }
        }
        assertNotNull(second);
        // Plan starts at 0ms while ordered words above were absolute 10_000-15_820; ensure direct resolveScene works on matching base.
        Sample4MotionPlan.Page pDirect = Sample4MotionPlan.create(scene, script, null, ordered, false);
        Sample4PreflightScheduler.ResolvedScene rsDirect = Sample4PreflightScheduler.resolveScene(
            scene, pDirect, null, false, Sample4PagePlan.authoritativeSpeechEnd(scene, pDirect), 10_000L
        );
        assertFalse(rsDirect.hasUnresolvedErrors());
        for (Sample4MotionPlan.Beat b : rsDirect.page.beats) {
            if (b.label.contains("प्रगति") || b.label.contains("अवसर")) {
                assertTrue("Repeated stopword must not drag cue earlier", b.start >= 14_240L);
                assertEquals("Icon and text stay locked", b.start, b.labelAt);
                assertTrue("Sync error <= 150ms", b.syncErrorMs <= 150L);
            }
        }
    }

    @Test
    public void invalidSceneBlocksEncodingWithHonestPreflightError() {
        LocalFinalEditPlan.Scene bad = new LocalFinalEditPlan.Scene(7, 5_000L, 4_000L, 0L);
        Sample4MotionPlan.Page page = new Sample4MotionPlan.Page("", 5_000L, Collections.emptyList());
        Sample4PreflightScheduler.ResolvedScene rs = Sample4PreflightScheduler.resolveScene(
            bad, page, null, false, 4_000L, 5_000L
        );
        assertTrue(rs.hasUnresolvedErrors());
        assertTrue(rs.unresolvedErrors.get(0).contains("INVALID_SCENE_BOUNDARIES"));

        Sample4PreflightScheduler.PreflightReport empty = Sample4PreflightScheduler.validateAndResolve(
            null, Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()
        );
        assertFalse(empty.isReadyToEncode());
        assertEquals(1, empty.remainingUnresolvedErrors);
    }

    @Test
    public void simulated10Min15MinAnd20MinProjectsPassPreflightAndChunking() throws Exception {
        int[][] configs = new int[][]{
            {133, 623_300},   // Exact Moto G96 ~10m23s project size
            {190, 900_000},   // 15 minutes
            {260, 1_200_000}  // 20 minutes
        };
        for (int[] cfg : configs) {
            int count = cfg[0];
            long totalMs = cfg[1];
            LocalFinalEditPlan plan = syntheticProject(count, totalMs);
            List<String> scripts = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                scripts.add(i % 2 == 0
                    ? "यह समय बदलाव और बचत के लिए महत्वपूर्ण है।"
                    : "मेहनत, निवेश और सही योजना से सफलता मिलती है।");
            }
            Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> vosk = syntheticVoskAlignments(plan, scripts);

            Sample4PreflightScheduler.PreflightReport report = Sample4PreflightScheduler.validateAndResolve(
                plan, scripts, Collections.emptyMap(), vosk, Collections.emptyMap()
            );
            assertEquals("All scenes must be validated", count, report.totalScenesValidated);
            assertTrue("Zero unresolved errors required for " + count + " scenes (" + totalMs + "ms): "
                + report.unresolvedDetails, report.isReadyToEncode());
            assertEquals(0, report.remainingUnresolvedErrors);
            assertEquals("Final scene must hold at end", plan.scenes.get(count - 1).end,
                (long) report.resolvedScrollStarts.get(count));

            // Verify LongVideoExportPlan chunking stays monotonic on the 30 FPS grid.
            List<LongVideoExportPlan.Part> parts = LongVideoExportPlan.parts(plan);
            assertTrue("Long video must split into multiple parts", parts.size() >= 4);
            long cursor = 0L;
            for (LongVideoExportPlan.Part p : parts) {
                assertEquals("Parts must be contiguous without gaps or overlaps", cursor, p.start);
                assertTrue(p.end > p.start);
                assertTrue(p.duration() <= LongVideoExportPlan.SEGMENT_THRESHOLD_MS);
                cursor = p.end;
            }
            assertEquals("Final part must match exact narration end", totalMs, cursor);
            assertTrue("ETA estimate must be positive mid-render",
                LongVideoExportPlan.estimateRemainingSec(totalMs / 2L, totalMs, 60_000L) > 0L);

            // Verify JSON + plain-text report integration on 133-scene project.
            if (count == 133) {
                JSONObject pj = report.toJson();
                assertTrue(pj.getBoolean("readyToEncode"));
                assertEquals(133, pj.getInt("totalScenesValidated"));
                assertTrue(report.toPlainTextSummary().contains("validated=133"));

                Sample4QualityReport qr = Sample4QualityReport.evaluate(
                    plan, scripts, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
                    Collections.emptyMap(), vosk
                ).withPreflightReport(report);
                JSONObject qrj = qr.toJson();
                assertEquals("V1021", qrj.getString("engineVersion"));
                assertTrue(qrj.has("preflight"));
                assertTrue(qrj.getJSONObject("preflight").getBoolean("readyToEncode"));
                assertTrue(qrj.getString("copyableReport").contains("Preflight: validated=133"));
            }
        }
    }

    @Test
    public void resumeSafetyVersionSeparationAndDashboardHtmlMatchV1021() throws Exception {
        assertEquals("V1021", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1021, JarvisVersionInfo.ENGINE_CODE);
        assertTrue("Local default package code must exceed distributed V1020 Build #514 (1514)",
            JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE > 1514);
        assertEquals(1521, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1521", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals(1515, JarvisVersionInfo.MIN_DISTRIBUTED_VERSION_CODE);
        assertEquals(1021, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1021_1805000000000.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1021_1805000000000.mp4"));

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1021"));
        assertTrue(assetHtml.contains("Preflight:"));
        assertTrue(assetHtml.contains("qr.preflight"));

        String exporter = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue("Resume cache key must invalidate incompatible V1020 chunks",
            exporter.contains("sample4-long-global-v7-1021"));
        assertTrue("Exporter must invoke preflight scheduler before encoding",
            exporter.contains("Sample4PreflightScheduler.validateAndResolve"));
        assertTrue("Exporter must block encoding on unresolved preflight errors",
            exporter.contains("PREFLIGHT_TIMELINE_ERROR"));
        assertTrue("Exporter must emit long-video scene progress & ETA",
            exporter.contains("LONG_VIDEO_SCENE_"));
    }
}
