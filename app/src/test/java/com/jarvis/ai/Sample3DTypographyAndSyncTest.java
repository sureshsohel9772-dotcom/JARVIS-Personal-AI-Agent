package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Comprehensive regression tests for Sample 3D Poppins Bold (700) Hindi typography,
 * semantic 2-5 word selection, voice-over synchronized word reveal & post-spoken highlight,
 * embedded-text duplicate suppression, checkpoint invalidation, 133-scene compatibility,
 * and accurate live dashboard progress reporting.
 */
public class Sample3DTypographyAndSyncTest {

    @Test
    public void keywordSelectorCapsAtFiveWordsAndNeverShowsFullSentences() {
        String longSentence = "अगर मैं आपको बताऊँ कि इस बिजनेस में आपको हर महीने लगभग 50 हजार से 1 लाख रुपये की कमाई हो सकती है और आप इसे घर से शुरू कर सकते हैं।";
        Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.select(longSentence, true);
        assertFalse(sel.suppressed);
        assertTrue("Expected <= 5 words, got " + sel.wordCount() + ": " + sel.text, sel.wordCount() <= 5);
        assertTrue("Expected >= 2 words, got " + sel.wordCount(), sel.wordCount() >= 2);
        assertEquals(Sample4KeywordSelector.REASON_NUMERIC_FACT_PHRASE, sel.reason);
        // Exact numerical values preserved.
        assertTrue("Must retain 50: " + sel.text, sel.text.contains("50"));
        assertTrue("Must retain 1: " + sel.text, sel.text.contains("1"));
        assertTrue("Must retain लाख: " + sel.text, sel.text.contains("लाख"));
    }

    @Test
    public void keywordSelectorSuppressesBareFillersAndDuplicates() {
        Sample4KeywordSelector.Selection filler = Sample4KeywordSelector.select("दोस्तों!", true);
        assertTrue(filler.suppressed);
        assertEquals("", filler.text);
        assertEquals(Sample4KeywordSelector.REASON_TEXT_FREE_FILLER, filler.reason);

        Set<String> seen = new HashSet<>();
        Sample4KeywordSelector.Selection first = Sample4KeywordSelector.select("निवेश योजना", true, false, seen);
        Sample4KeywordSelector.Selection dup = Sample4KeywordSelector.select("निवेश योजना।", true, false, seen);
        assertFalse(first.suppressed);
        assertTrue(dup.suppressed);
        assertEquals(Sample4KeywordSelector.REASON_DUPLICATE_SUPPRESSED, dup.reason);
    }

    @Test
    public void embeddedTextWarningSuppressesDuplicateNativeLabelOnlyWhenSubstantial() {
        String strongOcr = "Possible source text (OCR only; inspect artwork): Hindi=मासिक बजट और निवेश योजना; Latin=Profit 25%";
        String unavailable = "OCR unavailable or incomplete; original artwork retained";
        String tinyNoise = "Possible source text (OCR only; inspect artwork): Hindi=ा; Latin=l";

        assertTrue(Sample4RecoveryPlan.hasConfirmedEmbeddedText(strongOcr));
        assertFalse(Sample4RecoveryPlan.hasConfirmedEmbeddedText(unavailable));
        assertFalse(Sample4RecoveryPlan.hasConfirmedEmbeddedText(tinyNoise));

        Sample4KeywordSelector.Selection suppressed = Sample4KeywordSelector.select(
            "मासिक निवेश", true, Sample4RecoveryPlan.hasConfirmedEmbeddedText(strongOcr), new HashSet<>()
        );
        assertTrue(suppressed.suppressed);
        assertEquals(Sample4KeywordSelector.REASON_SUPPRESSED_EMBEDDED_TEXT, suppressed.reason);
    }

    @Test
    public void keywordSelectorPreservesExactNumbersPercentagesAndRanges() {
        String[] cases = {
            "18% मुनाफा",
            "6-8 महीने में ब्रेक-ईवन",
            "सिर्फ 1 से 3 लाख रुपये",
            "₹50,000 निवेश",
            "हर महीने 50 हजार से 1 लाख तक"
        };
        for (String c : cases) {
            Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.select(c, true);
            assertFalse(sel.suppressed);
            assertTrue("Must be <= 5 words for [" + c + "] got [" + sel.text + "]", sel.wordCount() <= 5);
        }
        Sample4KeywordSelector.Selection pct = Sample4KeywordSelector.select("18% मुनाफा", true);
        assertTrue(pct.text.contains("18%"));
        Sample4KeywordSelector.Selection range = Sample4KeywordSelector.select("सिर्फ 1 से 3 लाख रुपये", true);
        assertTrue(range.text.contains("1") && range.text.contains("3") && range.text.contains("लाख"));
        Sample4KeywordSelector.Selection breakEven = Sample4KeywordSelector.select("6-8 महीने में ब्रेक-ईवन", true);
        assertTrue(breakEven.text.contains("6-8") && breakEven.text.contains("महीने"));
    }

    @Test
    public void authenticPoppinsBoldDevanagariFontAndLicenseAreBundled() throws Exception {
        File fontFile = new File("src/main/res/font/poppins_bold.ttf");
        if (!fontFile.isFile()) {
            fontFile = new File("app/src/main/res/font/poppins_bold.ttf");
        }
        assertTrue("poppins_bold.ttf must be bundled in res/font", fontFile.isFile());
        assertTrue("poppins_bold.ttf must be full Devanagari build (>100KB)", fontFile.length() > 100_000L);

        byte[] data = new byte[(int) fontFile.length()];
        try (FileInputStream in = new FileInputStream(fontFile)) {
            int off = 0, read;
            while (off < data.length && (read = in.read(data, off, data.length - off)) > 0) off += read;
        }
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
        buf.position(4);
        int numTables = buf.getShort() & 0xFFFF;
        Map<String, int[]> tables = new HashMap<>();
        for (int i = 0; i < numTables; i++) {
            buf.position(12 + i * 16);
            byte[] tagBytes = new byte[4];
            buf.get(tagBytes);
            String tag = new String(tagBytes, StandardCharsets.US_ASCII);
            buf.getInt(); // checksum
            int offset = buf.getInt();
            int len = buf.getInt();
            tables.put(tag, new int[]{offset, len});
        }
        assertTrue("GSUB table required for Devanagari conjunct shaping", tables.containsKey("GSUB"));
        assertTrue("GPOS table required for Devanagari matra positioning", tables.containsKey("GPOS"));
        assertTrue("OS/2 table required", tables.containsKey("OS/2"));
        int os2Off = tables.get("OS/2")[0];
        int usWeightClass = buf.getShort(os2Off + 4) & 0xFFFF;
        assertEquals("Poppins Bold must have OS/2 weight 700", 700, usWeightClass);

        // Verify key Hindi codepoints exist in cmap format 4.
        int cmapOff = tables.get("cmap")[0];
        int nSub = buf.getShort(cmapOff + 2) & 0xFFFF;
        Set<Integer> codepoints = new HashSet<>();
        for (int i = 0; i < nSub; i++) {
            int subOff = buf.getInt(cmapOff + 4 + i * 8 + 4);
            int st = cmapOff + subOff;
            int fmt = buf.getShort(st) & 0xFFFF;
            if (fmt == 4) {
                int segCount = (buf.getShort(st + 6) & 0xFFFF) / 2;
                for (int s = 0; s < segCount; s++) {
                    int end = buf.getShort(st + 14 + s * 2) & 0xFFFF;
                    int start = buf.getShort(st + 16 + segCount * 2 + s * 2) & 0xFFFF;
                    if (start != 0xFFFF) {
                        for (int cp = start; cp <= end; cp++) codepoints.add(cp);
                    }
                }
            }
        }
        int devaCount = 0;
        for (int cp = 0x0900; cp <= 0x097F; cp++) if (codepoints.contains(cp)) devaCount++;
        assertTrue("Expected full Devanagari glyph set (>=80), got " + devaCount, devaCount >= 80);
        assertTrue("Must contain क (U+0915)", codepoints.contains(0x0915));
        assertTrue("Must contain ा (U+093E)", codepoints.contains(0x093E));
        assertTrue("Must contain virama ् (U+094D)", codepoints.contains(0x094D));
        assertTrue("Must contain danda । (U+0964)", codepoints.contains(0x0964));
        assertTrue("Must contain rupee ₹ (U+20B9)", codepoints.contains(0x20B9));

        File license = new File("src/main/assets/licenses/POPPINS_OFL.txt");
        if (!license.isFile()) license = new File("app/src/main/assets/licenses/POPPINS_OFL.txt");
        assertTrue("SIL OFL 1.1 license must be bundled", license.isFile() && license.length() > 1000L);
    }

    @Test
    public void approvedSample3DColorsAndNoDecorativeEffects() {
        assertEquals(0xFF15365B, Sample4Typography.COLOR_PRIMARY_NAVY);
        assertEquals(0xFF008EAF, Sample4Typography.COLOR_HIGHLIGHT_CYAN);
        assertEquals(0xFFFFFFFF, Sample4Typography.COLOR_CANVAS_WHITE);
        assertFalse(Sample4Typography.ALLOW_TEXT_BOXES);
        assertFalse(Sample4Typography.ALLOW_TEXT_SHADOWS);
        assertFalse(Sample4Typography.ALLOW_TEXT_GRADIENTS);
        assertFalse(Sample4Typography.ALLOW_DECORATIVE_RIBBONS);

        assertEquals(0xFF15365B, Sample4Typography.interpolateColor(0xFF15365B, 0xFF008EAF, 0f));
        assertEquals(0xFF008EAF, Sample4Typography.interpolateColor(0xFF15365B, 0xFF008EAF, 1f));
        assertNotEquals(0xFF15365B, Sample4Typography.interpolateColor(0xFF15365B, 0xFF008EAF, 0.5f));
    }

    @Test
    public void wordSyncRevealsLeftToRightAndHighlightsStrictlyAfterSpokenEnd() {
        float[] rms = new float[500];
        Arrays.fill(rms, 0.2f);
        Arrays.fill(rms, 0, 25, 0f);   // 500ms initial pause
        Arrays.fill(rms, 470, 500, 0f); // 600ms quiet tail
        Sample4NarrationClock clock = new Sample4NarrationClock(rms);
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(1, 0, 10000, 10000, clock);
        long scroll = Sample4PagePlan.scrollStart(scene);
        String script = "सिर्फ 1 से 3 लाख रुपये निवेश";
        List<String> words = Arrays.asList("1", "से", "3", "लाख", "रुपये");

        Sample4WordSyncPlan plan = Sample4WordSyncPlan.build(words, scene, 500, 7500, scroll, script, 0, true);
        assertEquals(Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED, plan.alignmentMode);
        assertEquals(5, plan.words.size());

        long prevStart = -1L;
        for (Sample4WordSyncPlan.WordTiming wt : plan.words) {
            assertTrue("Words must appear in strict sequence", wt.startMs > prevStart);
            assertFalse("Must be blank before startMs", wt.isVisible(wt.startMs - 1L));
            assertTrue("Must be visible at startMs", wt.isVisible(wt.startMs));
            // Left-to-right scroll-in starts offset negative (left) and lands exactly at 0.
            assertTrue("Scroll-in must slide from left", wt.scrollOffsetX(wt.startMs, 40f) < 0f);
            assertEquals("Resting position must be stable at 0", 0f, wt.scrollOffsetX(wt.startMs + wt.revealMs, 40f), 0.001f);
            // Strictly NEVER highlight before spoken word ends.
            assertEquals("Must not highlight before word finishes", 0f, wt.highlightProgress(wt.endMs - 1L), 0.0001f);
            if (wt.highlightable) {
                assertEquals("Must hold primary navy before endMs", Sample4Typography.COLOR_PRIMARY_NAVY,
                    wt.colorAt(wt.endMs - 1L, Sample4Typography.COLOR_PRIMARY_NAVY, Sample4Typography.COLOR_HIGHLIGHT_CYAN));
                assertEquals("Must reach highlight cyan after highlightEndMs", Sample4Typography.COLOR_HIGHLIGHT_CYAN,
                    wt.colorAt(wt.highlightEndMs + 10L, Sample4Typography.COLOR_PRIMARY_NAVY, Sample4Typography.COLOR_HIGHLIGHT_CYAN));
            }
            assertTrue("Word must finish before scroll transition", wt.endMs <= scroll);
            prevStart = wt.startMs;
        }
        assertEquals(1f, Sample4PagePlan.scroll(scene, scene.end - 50), 0f);

        // Fallback reporting when no acoustic clock is available.
        LocalFinalEditPlan.Scene noClockScene = new LocalFinalEditPlan.Scene(1, 0, 10000, 10000, null);
        Sample4WordSyncPlan fallback = Sample4WordSyncPlan.build(words, noClockScene, 200, 7000, 9500, script, 0, true);
        assertEquals(Sample4WordSyncPlan.MODE_PHRASE_FALLBACK, fallback.alignmentMode);
    }

    @Test
    public void checkpointSignatureInvalidatesV15WhilePreservingLegacyCompatibility() throws Exception {
        assertEquals("SAMPLE4_NATIVE_SKETCH_V17", Sample4PagePlan.MODE);
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V15"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V16"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V17"));

        String script = "पहले चरण में 1 से 3 लाख निवेश।";
        String sha = ProjectRepository.computeSha256Hex("a".getBytes(StandardCharsets.UTF_8));
        ProjectRepository.YouTubeProject p = new ProjectRepository.YouTubeProject(
            "proj_133", "Test 133", script, "vo.mp3", "audio/mpeg", "vo.mp3", 1000L, sha, "", 1000L
        );
        JSONArray images = new JSONArray().put(new JSONObject().put("sceneNumber", 1).put("sha256", sha));
        JSONArray rows = new JSONArray().put(new JSONObject().put("sceneNumber", 1).put("scriptExcerpt", script));
        JSONObject art = new JSONObject().put("sceneCount", 1).put("generatedImages", images).put("scenes", rows);

        String sigV15 = LocalFinalVideoService.nativeSignature(p, art, "SAMPLE4_NATIVE_SKETCH_V15");
        String sigV16 = LocalFinalVideoService.nativeSignature(p, art, "SAMPLE4_NATIVE_SKETCH_V16");
        String sigV17 = LocalFinalVideoService.nativeSignature(p, art, Sample4PagePlan.MODE);
        assertFalse(sigV15.isEmpty());
        assertFalse(sigV16.isEmpty());
        assertFalse(sigV17.isEmpty());
        assertNotEquals("V16 typography upgrade must invalidate V15 render checkpoints", sigV15, sigV16);
        assertNotEquals("V17 upgrade must invalidate V16 render checkpoints", sigV16, sigV17);

        // Legacy V15 and V16 outputSignature remain 100% compatible.
        assertEquals(sigV15, LocalFinalVideoService.outputSignature(p, art,
            new JSONObject().put("inputRoute", LocalFinalVideoService.NATIVE_ROUTE).put("renderMode", "SAMPLE4_NATIVE_SKETCH_V15")));
        assertEquals(sigV16, LocalFinalVideoService.outputSignature(p, art,
            new JSONObject().put("inputRoute", LocalFinalVideoService.NATIVE_ROUTE).put("renderMode", "SAMPLE4_NATIVE_SKETCH_V16")));
        assertTrue(Sample4Typography.checkpointFingerprint().contains("SAMPLE_3D_POPPINS_BOLD_V2"));
        assertTrue(Sample4Typography.checkpointFingerprint().contains("font=poppins_bold:700"));
        assertTrue(Sample4Typography.checkpointFingerprint().contains("15365B"));
        assertTrue(Sample4Typography.checkpointFingerprint().contains("008EAF"));
    }

    @Test
    public void liveDashboardProgressAdvancesInsideStep8WithoutPrematureComplete() {
        List<TaskModels.TaskStepRecord> steps = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            TaskModels.StepStatus st = i < 7 ? TaskModels.StepStatus.COMPLETED
                : (i == 7 ? TaskModels.StepStatus.RUNNING : TaskModels.StepStatus.PENDING);
            TaskModels.TaskStepRecord s = new TaskModels.TaskStepRecord(
                i, i == 7 ? "VN_EDITOR_HANDOFF" : "STEP_" + i, "Step " + (i + 1), false, "", st, "", 0, 1, 0L, 0L
            );
            steps.add(s);
        }
        TaskModels.TaskRecord task = new TaskModels.TaskRecord(
            "t1", "YouTube", "YOUTUBE", "proj_133", TaskModels.TaskState.RUNNING, 7, 77,
            "Rendering", "", 0, "", "", steps, new ArrayList<>(), 1000L, 1000L
        );
        TaskModels.LiveDiagnostics d = new TaskModels.LiveDiagnostics();
        d.currentAction = "SAMPLE4_NORMALIZING_SCENE_66_OF_133_1080x1440_TO_1920x1080_NORMALIZED_PORTRAIT";
        int pctNorm = TaskEngine.computeLiveProgressPercentLocked(task, d);
        assertTrue("Normalization must stay within Step 8 (77..87), got " + pctNorm, pctNorm >= 77 && pctNorm <= 87);

        d.currentAction = "PART_3_OF_6_EDITING_1080P_50_PERCENT";
        int pctPart = TaskEngine.computeLiveProgressPercentLocked(task, d);
        assertTrue("Part rendering must advance past base 77% and stay < 88%, got " + pctPart, pctPart > 77 && pctPart < 88);

        d.currentAction = "LONG_VIDEO_VERIFYING_EVERY_ENCODED_SCENE";
        int pctVerify = TaskEngine.computeLiveProgressPercentLocked(task, d);
        assertTrue("Verification must be >= pctPart and strictly < 88%, got " + pctVerify, pctVerify >= pctPart && pctVerify < 88);
    }

    @Test
    public void existing133SceneProjectCompactsKeywordsWithZeroFailures() {
        List<String> scripts = new ArrayList<>(133);
        for (int i = 1; i <= 133; i++) {
            scripts.add("चरण " + i + " में इस बिजनेस से हर महीने " + (i * 1000) + " रुपये की कमाई हो सकती है।");
        }
        long totalMs = 623_000L; // 10 min 23 sec
        LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, totalMs, null);
        assertEquals(133, plan.scenes.size());
        assertEquals(totalMs, plan.duration);

        for (int i = 0; i < 133; i++) {
            LocalFinalEditPlan.Scene scene = plan.scenes.get(i);
            Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.select(scripts.get(i), true);
            assertFalse(sel.suppressed);
            assertTrue("Scene " + (i + 1) + " exceeded 5 words: " + sel.text, sel.wordCount() <= 5);
            assertTrue("Scene " + (i + 1) + " must keep numeric fact", sel.text.codePoints().anyMatch(Character::isDigit));
            Sample4WordSyncPlan wp = Sample4WordSyncPlan.build(
                sel.words, scene, scene.start + 100, scene.end - 300, Sample4PagePlan.scrollStart(scene), scripts.get(i), 0, true
            );
            assertFalse(wp.isEmpty());
        }
    }
}
