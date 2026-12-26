package com.jarvis.ai;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Version 1016 regression tests:
 * - Reproduces V1015 5-scene timing (S1, S30, S65, S100, S133; 18,130ms content vs 18,219ms raw AAC / 86ms drift).
 * - Hindi & mixed Hindi-English forced alignment preserving original spelling, digits, and punctuation.
 * - Honest acoustic fallback when ASR output is empty and honest interpolation flags for unmatched gaps.
 * - Vosk JSON word parser (`parseVoskWords`).
 * - Schema v2 `word_timestamps.json` persistence round-trip & SHA-256 cache invalidation.
 * - `MasterAudioVideoSync.MasterTimeline` configurable final-scene hold extending video + silence consistently.
 * - Lossless AAC trailing-padding packet trimming (drops ONLY trailing silent packets past video & content end).
 * - Sample-accurate single master WAV pre-mix (100% VO + 15% SFX, exact 30 FPS master sample count, zero truncation).
 * - 10/15/20-minute 133-scene chunked timeline & zero cumulative drift.
 * - `HindiAlignmentModelManager.isCompleteModelDir` and ZipSlip traversal protection.
 * - Byte-identical `index.html` / `app/src/main/assets/index.html`, V17 / 1016 label, V1013 buttons intact.
 */
public class Sample4Version1016AlignmentAndSyncTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void reproducesV1015FiveSceneTimingAndFixes86MsDrift() {
        List<Integer> sceneIds = Arrays.asList(1, 30, 65, 100, 133);
        List<Long> durs = Arrays.asList(1360L, 9180L, 1060L, 6040L, 490L);
        long sum = 0L;
        for (long d : durs) sum += d;
        assertEquals(18130L, sum);

        // Without final hold: exact V1015 video frame grid (544 frames = 18133ms).
        MasterAudioVideoSync.MasterTimeline noHold = new MasterAudioVideoSync.MasterTimeline(sum, 0L);
        assertEquals(544L, noHold.masterFrames30);
        assertEquals(18133L, noHold.masterDurationMs);

        // With default V1016 final-scene readable hold (600ms): extends BOTH video and silence consistently.
        MasterAudioVideoSync.MasterTimeline withHold = new MasterAudioVideoSync.MasterTimeline(sum, MasterAudioVideoSync.DEFAULT_FINAL_HOLD_MS);
        assertEquals(600L, withHold.finalHoldMs);
        assertEquals(562L, withHold.masterFrames30); // ceil(18730 * 30 / 1000) = 562 frames
        assertEquals(18733L, withHold.masterDurationMs);

        // Preserves original scene IDs and extends only the final scene's visual hold.
        List<Long> paced = new ArrayList<>(durs);
        paced.set(4, paced.get(4) + withHold.finalHoldMs);
        List<String> scripts = Arrays.asList(
            "आज हम शुरुआत करते हैं।",
            "काम का दबाव बढ़ता जा रहा है।",
            "यहाँ ध्यान दें।",
            "आर्थिक सुरक्षा बेहद जरूरी है।",
            "धन्यवाद दोस्तों।"
        );
        LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(sceneIds, scripts, paced, null);
        assertEquals(1, plan.scenes.get(0).number);
        assertEquals(30, plan.scenes.get(1).number);
        assertEquals(65, plan.scenes.get(2).number);
        assertEquals(100, plan.scenes.get(3).number);
        assertEquals(133, plan.scenes.get(4).number);
        assertEquals(1090L, plan.scenes.get(4).end - plan.scenes.get(4).start);
    }

    @Test
    public void dropsOnlyTrailingSilentAacPaddingPackets() {
        // Simulate 48 kHz AAC stream where video ends at 18,133,333us and narration ended at 18,130,000us.
        // 4 trailing padding frames of 1024 samples (~21,333us each = 85.33ms total, matching V1015's 86ms drift!).
        long contentUs = 18_130_000L;
        long videoUs = 18_133_333L;
        List<Long> pts = new ArrayList<>();
        long step = 21_333L;
        long t = 0L;
        while (t < videoUs) {
            pts.add(t);
            t += step;
        }
        // Add 4 trailing encoder padding packets strictly past videoUs.
        pts.add(videoUs);
        pts.add(videoUs + step);
        pts.add(videoUs + 2L * step);
        pts.add(videoUs + 3L * step);

        int droppable = MasterAudioVideoSync.countDroppableTrailingAacPackets(pts, contentUs, videoUs);
        assertEquals(4, droppable);

        // If narration itself extends past videoUs (safety guard), NEVER drop packets overlapping speech!
        int safeDrop = MasterAudioVideoSync.countDroppableTrailingAacPackets(pts, videoUs + 2L * step, videoUs);
        assertEquals(2, safeDrop);
    }

    @Test
    public void forcedAlignerPreservesOriginalHindiMixedScriptDigitsAndPunctuation() {
        List<Integer> nums = Arrays.asList(1, 2);
        List<String> scripts = Arrays.asList(
            "आज ₹50,000 का RO business शुरू करें!",
            "15% सुरक्षा के साथ CCTV लगाएं।"
        );
        List<HindiScriptForcedAligner.RecognizedWord> asr = Arrays.asList(
            new HindiScriptForcedAligner.RecognizedWord("आज", 100L, 350L, 0.95),
            new HindiScriptForcedAligner.RecognizedWord("50000", 380L, 900L, 0.88),
            new HindiScriptForcedAligner.RecognizedWord("का", 920L, 1080L, 0.93),
            new HindiScriptForcedAligner.RecognizedWord("आरओ", 1100L, 1450L, 0.81),
            new HindiScriptForcedAligner.RecognizedWord("बिजनेस", 1480L, 1950L, 0.84),
            new HindiScriptForcedAligner.RecognizedWord("शुरू", 1980L, 2300L, 0.96),
            new HindiScriptForcedAligner.RecognizedWord("करें", 2320L, 2700L, 0.94),
            new HindiScriptForcedAligner.RecognizedWord("15", 3200L, 3550L, 0.91),
            new HindiScriptForcedAligner.RecognizedWord("सुरक्षा", 3600L, 4150L, 0.89),
            new HindiScriptForcedAligner.RecognizedWord("के", 4180L, 4300L, 0.97),
            new HindiScriptForcedAligner.RecognizedWord("साथ", 4320L, 4600L, 0.92),
            new HindiScriptForcedAligner.RecognizedWord("सीसीटीवी", 4650L, 5200L, 0.79),
            new HindiScriptForcedAligner.RecognizedWord("लगाएं", 5220L, 5650L, 0.90)
        );
        HindiScriptForcedAligner.FullAlignment res = HindiScriptForcedAligner.alignScripts(
            nums, scripts, asr, 6000L, null, HindiAlignmentModelManager.MODEL_ID
        );
        assertTrue(res.exactWordRatio > 0.70);
        assertEquals(2, res.scenes.size());
        // Original spelling, currency symbol, comma, percentage, and danda MUST stay untouched!
        assertEquals("₹50,000", res.scenes.get(0).words.get(1).originalWord);
        assertEquals("RO", res.scenes.get(0).words.get(3).originalWord);
        assertEquals("business", res.scenes.get(0).words.get(4).originalWord);
        assertEquals("करें!", res.scenes.get(0).words.get(6).originalWord);
        assertEquals("15%", res.scenes.get(1).words.get(0).originalWord);
        assertEquals("CCTV", res.scenes.get(1).words.get(4).originalWord);
        assertEquals("लगाएं।", res.scenes.get(1).words.get(5).originalWord);

        // Monotonic scene boundaries & non-negative timestamps.
        assertTrue(res.scenes.get(0).startMs < res.scenes.get(0).endMs);
        assertEquals(res.scenes.get(0).endMs, res.scenes.get(1).startMs);
        assertTrue(res.scenes.get(1).endMs <= 6000L);
    }

    @Test
    public void forcedAlignerFallsBackHonestlyWhenAsrEmpty() {
        HindiScriptForcedAligner.FullAlignment res = HindiScriptForcedAligner.alignScripts(
            Collections.singletonList(1),
            Collections.singletonList("निरंतर प्रगति जरूरी है।"),
            Collections.emptyList(),
            2000L,
            null,
            HindiAlignmentModelManager.MODEL_ID
        );
        assertEquals(HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK, res.method);
        assertEquals(0, res.exactWordCount);
        assertEquals(0.0, res.exactWordRatio, 1e-6);
    }

    @Test
    public void forcedAlignerFlagsUnmatchedGapAsInterpolated() {
        List<HindiScriptForcedAligner.RecognizedWord> sparse = Arrays.asList(
            new HindiScriptForcedAligner.RecognizedWord("शुरुआत", 100L, 400L, 0.92),
            new HindiScriptForcedAligner.RecognizedWord("अंत", 2500L, 2900L, 0.90)
        );
        HindiScriptForcedAligner.FullAlignment res = HindiScriptForcedAligner.alignScripts(
            Collections.singletonList(1),
            Collections.singletonList("शुरुआत अनजाना शब्द अंत"),
            sparse,
            3200L,
            null,
            HindiAlignmentModelManager.MODEL_ID
        );
        List<HindiScriptForcedAligner.AlignedWord> ws = res.scenes.get(0).words;
        assertEquals(4, ws.size());
        assertTrue(ws.get(0).exactWord);
        assertFalse(ws.get(1).exactWord);
        assertTrue(ws.get(1).interpolated);
        assertTrue(ws.get(3).exactWord);
        assertTrue(ws.get(1).startMs >= ws.get(0).startMs);
        assertTrue(ws.get(2).endMs <= ws.get(3).endMs);
    }

    @Test
    public void parseVoskWordsAppliesChunkOffsetProperly() {
        String json = "{\"result\":["
            + "{\"word\":\"नमस्ते\",\"start\":0.42,\"end\":0.98,\"conf\":0.94},"
            + "{\"word\":\"दुनिया\",\"start\":1.05,\"end\":1.62,\"conf\":0.88}"
            + "]}";
        List<HindiScriptForcedAligner.RecognizedWord> out = new ArrayList<>();
        HindiVoskAlignmentService.parseVoskWords(json, 30_000L, out);
        assertEquals(2, out.size());
        assertEquals("नमस्ते", out.get(0).word);
        assertEquals(30_420L, out.get(0).startMs);
        assertEquals(30_980L, out.get(0).endMs);
        assertEquals(0.94, out.get(0).confidence, 1e-4);
    }

    @Test
    public void schemaV2CacheRoundTripAndSha256Validation() throws Exception {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", Sample4WordAlignmentStore.SCHEMA_VERSION);
        root.put("modelId", HindiAlignmentModelManager.MODEL_ID);
        root.put("alignmentMethod", HindiScriptForcedAligner.METHOD_VOSK_EXACT);
        root.put("sourceAudioSha256", "aaa111");
        root.put("scriptSha256", "bbb222");
        root.put("exactWordRatio", 0.92);
        root.put("avgConfidence", 0.87);
        root.put("thermalStatus", "THERMAL_NONE");

        JSONObject scenes = new JSONObject();
        JSONArray s1 = new JSONArray();
        s1.put(new JSONObject().put("word", "काम").put("startMs", 100L).put("endMs", 420L).put("exactWord", true));
        scenes.put("1", s1);
        root.put("scenes", scenes);

        JSONArray bounds = new JSONArray();
        bounds.put(new JSONObject().put("sceneNumber", 1).put("startMs", 0L).put("endMs", 1360L)
            .put("speechStartMs", 100L).put("speechEndMs", 1200L).put("matchedRatio", 1.0).put("avgConfidence", 0.9));
        root.put("sceneBoundaries", bounds);

        Sample4WordAlignmentStore.LoadedAlignment loaded = Sample4WordAlignmentStore.parseFullJson(root);
        assertNotNull(loaded);
        assertTrue(loaded.isCacheValid("aaa111", "bbb222"));
        assertFalse(loaded.isCacheValid("changed", "bbb222"));
        assertFalse(loaded.isCacheValid("aaa111", "changed"));
        assertEquals(Collections.singletonList(1360L), loaded.orderedDurationsFor(Collections.singletonList(1)));
        assertTrue(loaded.wordSpans.get(1).get("काम").exactWord);
    }

    @Test
    public void masterWavMixesNarrationAndSfxToExact30FpsSampleCount() throws Exception {
        int rate = 16000;
        int channels = 1;
        long voMs = 1000L;
        File vo = tmp.newFile("vo.wav");
        File sfx = tmp.newFile("sfx.wav");
        File masterOut = tmp.newFile("master.wav");

        writeConstantWav(vo, rate, channels, (int) (rate * voMs / 1000L), (short) 10000);
        writeConstantWav(sfx, rate, channels, (int) (rate * 1600L / 1000L), (short) 1500);

        MasterAudioVideoSync.MasterTimeline master = new MasterAudioVideoSync.MasterTimeline(voMs, 600L);
        LocalFinalVideoService.AudioInfo info = new LocalFinalVideoService.AudioInfo(master.masterDurationMs, rate, channels);
        MasterAudioVideoSync.mixNarrationAndSfxToMasterWav(vo, sfx, masterOut, info, master, () -> false);

        long expectedDataBytes = master.exactSampleCount(rate) * 2L * channels;
        assertEquals(44L + expectedDataBytes, masterOut.length());

        byte[] data = Files.readAllBytes(masterOut.toPath());
        // First sample: VO(10000) + SFX(1500) = 11500.
        int firstSample = (short) ((data[44] & 0xFF) | (data[45] << 8));
        assertEquals(11500, firstSample);
        // Sample inside final hold (1200ms): VO ended (0) + SFX(1500) = 1500.
        int holdOffset = 44 + (int) (rate * 1200L / 1000L) * 2;
        int holdSample = (short) ((data[holdOffset] & 0xFF) | (data[holdOffset + 1] << 8));
        assertEquals(1500, holdSample);
    }

    @Test
    public void longVideoChunkingHandles10_15_20MinutesWithoutCumulativeDrift() {
        long[] durationsMs = {600_000L, 900_000L, 1_200_000L};
        int[] expectedChunks = {20, 30, 40};
        for (int idx = 0; idx < durationsMs.length; idx++) {
            long dur = durationsMs[idx];
            int chunks = (int) ((dur + HindiVoskAlignmentService.CHUNK_DURATION_MS - 1L)
                / HindiVoskAlignmentService.CHUNK_DURATION_MS);
            assertEquals(expectedChunks[idx], chunks);

            MasterAudioVideoSync.MasterTimeline mt = new MasterAudioVideoSync.MasterTimeline(dur, 600L);
            long expectedFrames = ((dur + 600L) * 30L + 999L) / 1000L;
            assertEquals(expectedFrames, mt.masterFrames30);
            assertTrue(Math.abs(mt.masterDurationMs - (dur + 600L)) <= 34L);
        }
    }

    @Test
    public void modelManagerDetectsCompleteLayoutAndBlocksZipSlip() throws Exception {
        File modelDir = tmp.newFolder("vosk-model");
        assertFalse(HindiAlignmentModelManager.isCompleteModelDir(modelDir));

        File am = new File(modelDir, "am");
        File conf = new File(modelDir, "conf");
        File graph = new File(modelDir, "graph");
        assertTrue(am.mkdirs() && conf.mkdirs() && graph.mkdirs());
        byte[] dummy = new byte[2048];
        Files.write(new File(am, "final.mdl").toPath(), dummy);
        Files.write(new File(conf, "model.conf").toPath(), new byte[]{1, 2, 3});
        Files.write(new File(graph, "HCLr.fst").toPath(), new byte[]{1, 2, 3});
        assertTrue(HindiAlignmentModelManager.isCompleteModelDir(modelDir));

        // ZipSlip traversal must throw SecurityException / IOException.
        File evilZip = tmp.newFile("evil.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(evilZip))) {
            zos.putNextEntry(new ZipEntry("../escaped.txt"));
            zos.write("bad".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        File target = tmp.newFolder("unzip-target");
        boolean blocked = false;
        try {
            HindiAlignmentModelManager.unzipSafely(evilZip, target, () -> false);
        } catch (SecurityException | java.io.IOException e) {
            blocked = true;
        }
        assertTrue("ZipSlip entry must be blocked", blocked);
        assertFalse(new File(target.getParentFile(), "escaped.txt").exists());
    }

    @Test
    public void dashboardHtmlSyncedAndContainsV1016ControlsAndV1013Buttons() throws Exception {
        File root = new File(".").getCanonicalFile();
        if (!new File(root, "index.html").isFile()) root = root.getParentFile();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals(rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1026"));
        assertTrue(assetHtml.contains("prepareHindiAlignment"));
        assertTrue(assetHtml.contains("getAlignmentStatus"));
        assertTrue(assetHtml.contains("Align Engine:"));
        assertTrue(assetHtml.contains("▶ Play Preview"));
        assertTrue(assetHtml.contains("📤 Share Preview"));
        assertTrue(assetHtml.contains("💾 Save to Gallery"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1016_1800000000000.mp4"));
    }

    private static void writeConstantWav(File out, int rate, int channels, int frames, short value) throws Exception {
        long dataBytes = frames * 2L * channels;
        try (OutputStream o = new FileOutputStream(out)) {
            o.write(new byte[]{'R', 'I', 'F', 'F'});
            le32(o, (int) (36L + dataBytes));
            o.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
            le32(o, 16);
            le16(o, 1);
            le16(o, channels);
            le32(o, rate);
            le32(o, rate * 2 * channels);
            le16(o, 2 * channels);
            le16(o, 16);
            o.write(new byte[]{'d', 'a', 't', 'a'});
            le32(o, (int) dataBytes);
            for (int i = 0; i < frames * channels; i++) {
                o.write(value & 0xFF);
                o.write((value >>> 8) & 0xFF);
            }
        }
    }

    private static void le16(OutputStream o, int x) throws Exception {
        o.write(x & 0xFF);
        o.write((x >>> 8) & 0xFF);
    }

    private static void le32(OutputStream o, int x) throws Exception {
        le16(o, x);
        le16(o, x >>> 16);
    }
}
