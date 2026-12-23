package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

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
 * Regression test suite for JARVIS Version 1012 (Sample 4 V17 / Sample 3D Typography V2):
 * - Meaning-based contiguous Hindi phrase selection (never disconnected word salad)
 * - Grammatical phrase validation & cross-scene deduplication
 * - +15-20% readable typography scaling, numeric prominence & safe 16:9 mobile margins
 * - Voice-over sync priority ladder (exact word, non-verbatim phrase-segment, acoustic, fallback)
 * - Safe isolated margin-band embedded text detection vs original preservation
 * - Automated 16-point Sample4QualityReport with honest alignment confidence & warnings
 * - Non-destructive representative preview scene selector (3-5 scenes)
 * - Mixed 133-scene (10m 23s) project verification
 */
public class Sample3DVersion1012Test {

    @Test
    public void semanticSelectorProducesContiguousMeaningfulPhrasesNotWordSalad() {
        String s1 = "दिन भर के बाद काम का दबाव बहुत बढ़ता जाता है";
        Sample4KeywordSelector.Selection sel1 = Sample4KeywordSelector.selectSemantic(s1, s1, true, false, new HashSet<>(), null);
        assertFalse(sel1.suppressed);
        assertTrue("Selected phrase must be contiguous inside source script: [" + sel1.text + "]",
            s1.contains(sel1.text));
        assertTrue("Must stay <= 5 words: " + sel1.text, sel1.wordCount() <= 5);
        assertTrue("Must not start/end with orphan postposition: " + sel1.text,
            Sample4KeywordSelector.validatePhrase(sel1.words, s1, true).valid);
        assertTrue("Should preserve natural Hindi phrase cohesion: " + sel1.text, sel1.verbatimSpoken);

        String s2 = "अगर आपको नई स्किल सीखनी है तो आज शुरू करें";
        Sample4KeywordSelector.Selection sel2 = Sample4KeywordSelector.selectSemantic(s2, s2, true, false, new HashSet<>(), null);
        assertFalse(sel2.suppressed);
        assertFalse("Must not begin with dangling conjunction 'अगर': " + sel2.text, sel2.text.startsWith("अगर "));
        assertFalse("Must not end with dangling verb 'है': " + sel2.text, sel2.text.endsWith(" है"));
        assertTrue("Must be contiguous: " + sel2.text, s2.contains(sel2.text));
    }

    @Test
    public void phraseValidatorRejectsBrokenDisconnectedAndDanglingPhrases() {
        String source = "पैसा मुश्किल समय में बहुत बड़ी मदद करता है।";
        // Disconnected non-contiguous words MUST be rejected.
        Sample4KeywordSelector.ValidationResult nonContig = Sample4KeywordSelector.validatePhrase(
            Arrays.asList("पैसा", "मदद", "करता"), source, true
        );
        assertFalse(nonContig.valid);
        assertEquals("NON_CONTIGUOUS_PHRASE", nonContig.issue);

        // Orphan start/end postpositions MUST be rejected.
        assertFalse(Sample4KeywordSelector.validatePhrase(Arrays.asList("का", "दबाव"), "काम का दबाव", true).valid);
        assertFalse(Sample4KeywordSelector.validatePhrase(Arrays.asList("काम", "का"), "काम का दबाव", true).valid);

        // Valid contiguous meaningful Hindi phrase passes.
        assertTrue(Sample4KeywordSelector.validatePhrase(Arrays.asList("काम", "का", "दबाव"), "काम का दबाव", true).valid);
        assertTrue(Sample4KeywordSelector.validatePhrase(Arrays.asList("बदलाव", "की", "शुरुआत"), "बदलाव की शुरुआत", true).valid);
    }

    @Test
    public void crossSceneDuplicateSuppressesNonNumericRepeatButKeepsNumericFacts() {
        Set<String> prev = new HashSet<>(Collections.singletonList("आर्थिक सुरक्षा"));
        Sample4KeywordSelector.Selection repeated = Sample4KeywordSelector.selectSemantic(
            "आर्थिक सुरक्षा", "आर्थिक सुरक्षा जरूरी है", true, false, new HashSet<>(), prev
        );
        assertTrue("Repeated non-numeric phrase across consecutive scenes should suppress", repeated.suppressed);
        assertEquals(Sample4KeywordSelector.REASON_DUPLICATE_SUPPRESSED, repeated.reason);

        Set<String> prevNum = new HashSet<>(Collections.singletonList("18% मुनाफा"));
        Sample4KeywordSelector.Selection keptNum = Sample4KeywordSelector.selectSemantic(
            "18% मुनाफा", "18% मुनाफा मिलता है", true, false, new HashSet<>(), prevNum
        );
        assertFalse("Exact numeric facts must not be silently dropped", keptNum.suppressed);
    }

    @Test
    public void typographyV2EnlargesReadabilityBy15To20PercentWithSafeMargins() {
        assertEquals("SAMPLE_3D_POPPINS_BOLD_V2", Sample4Typography.SPEC_ID);
        assertTrue("Heading should increase ~15-20% from V1 82px", Sample4Typography.desiredHeadingFontSize(false) >= 94);
        assertTrue("Single art label should increase ~15-20% from V1 74px", Sample4Typography.desiredLabelFontSize(1, true, false) >= 85);
        assertTrue("2-3 label should increase ~15-20% from V1 62px", Sample4Typography.desiredLabelFontSize(3, true, false) >= 71);
        assertTrue("Numeric fact label should get visual prominence",
            Sample4Typography.desiredLabelFontSize(3, true, true) > Sample4Typography.desiredLabelFontSize(3, true, false));
        assertTrue("Min readable floor prevents tiny mobile text", Sample4Typography.MIN_READABLE_FONT_PX >= 24);
        assertTrue("Safe 16:9 margins must be generous", Sample4Typography.SAFE_MARGIN_X >= 64 && Sample4Typography.SAFE_MARGIN_BOTTOM >= 40);
        // Approved colors remain strictly locked.
        assertEquals(0xFF15365B, Sample4Typography.COLOR_PRIMARY_NAVY);
        assertEquals(0xFF008EAF, Sample4Typography.COLOR_HIGHLIGHT_CYAN);
        assertEquals(0xFFFFFFFF, Sample4Typography.COLOR_CANVAS_WHITE);
    }

    @Test
    public void voiceSyncRespectsPriorityAndNeverFabricatesTimestampsForNonVerbatimLabels() {
        LocalFinalEditPlan.Scene scene = new LocalFinalEditPlan.Scene(1, 0, 8000, 8000, null);
        String script = "यह बदलाव की दिशा में पहला कदम है।";

        // Non-verbatim summarized label -> PHRASE_LEVEL_ALIGNMENT, shared startMs, zero fabricated word timing.
        List<String> summary = Arrays.asList("बदलाव", "की", "शुरुआत");
        Sample4WordSyncPlan nonVerb = Sample4WordSyncPlan.buildForPhrase(
            summary, scene, 400, 4200, 7400, script, 0, true, false, null
        );
        assertEquals(Sample4WordSyncPlan.MODE_PHRASE_LEVEL_ALIGNMENT, nonVerb.alignmentMode);
        assertFalse(nonVerb.exactWordAligned);
        assertFalse(nonVerb.verbatimLabel);
        assertEquals(nonVerb.words.get(0).startMs, nonVerb.words.get(2).startMs);
        assertTrue("Highlight must remain strictly after spoken segment", nonVerb.words.get(0).highlightStartMs >= nonVerb.words.get(0).endMs);

        // Priority 1: genuine external word timestamps -> EXACT_WORD_TIMING.
        Map<String, Sample4WordSyncPlan.AlignedSpan> ext = new HashMap<>();
        ext.put("बदलाव", new Sample4WordSyncPlan.AlignedSpan(500, 950, true));
        ext.put("की", new Sample4WordSyncPlan.AlignedSpan(960, 1180, true));
        ext.put("दिशा", new Sample4WordSyncPlan.AlignedSpan(1200, 1750, true));
        Sample4WordSyncPlan exact = Sample4WordSyncPlan.buildForPhrase(
            Arrays.asList("बदलाव", "की", "दिशा"), scene, 400, 4200, 7400, script, 0, true, true, ext
        );
        assertEquals(Sample4WordSyncPlan.MODE_EXACT_WORD_TIMING, exact.alignmentMode);
        assertTrue(exact.exactWordAligned);
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_HIGH, exact.confidence);
        assertEquals(500, exact.words.get(0).startMs);
        assertTrue(exact.words.get(0).highlightStartMs >= 950);

        // Priority 4: fallback must report honestly (never exact).
        Sample4WordSyncPlan fallback = Sample4WordSyncPlan.buildForPhrase(
            Arrays.asList("बदलाव", "की", "दिशा"), scene, 400, 4200, 7400, script, 0, true, true, null
        );
        assertEquals(Sample4WordSyncPlan.MODE_PHRASE_FALLBACK, fallback.alignmentMode);
        assertFalse(fallback.exactWordAligned);
        assertEquals(Sample4WordSyncPlan.CONFIDENCE_LOW, fallback.confidence);
    }

    @Test
    public void embeddedTextSafeMarginDetectorProtectsArtworkAndNumericalFacts() {
        int w = 400, h = 225;
        int[] pixels = new int[w * h];
        Arrays.fill(pixels, 0xFFFFFFFF); // Pure white canvas
        // Draw dark text-like pixels in top margin band (y=8..26) separated by white gutter (y=27..48).
        for (int y = 8; y <= 26; y++) for (int x = 100; x <= 300; x++) pixels[y * w + x] = 0xFF15365B;
        // Draw main illustration below y=60.
        for (int y = 65; y <= 180; y++) for (int x = 90; x <= 310; x++) pixels[y * w + x] = 0xFF008EAF;

        Sample4EmbeddedTextHandler.TextRegion safeHindi = new Sample4EmbeddedTextHandler.TextRegion(100, 8, 300, 26, "शीर्षक पाठ");
        assertTrue("Isolated white-gutter margin label without numbers may be safely cleaned",
            Sample4EmbeddedTextHandler.isSafeIsolatedMarginText(pixels, w, h, safeHindi));

        Sample4EmbeddedTextHandler.TextRegion numericRegion = new Sample4EmbeddedTextHandler.TextRegion(100, 8, 300, 26, "निवेश ₹50,000");
        assertFalse("Regions containing numbers/currency MUST NEVER be auto-erased",
            Sample4EmbeddedTextHandler.isSafeIsolatedMarginText(pixels, w, h, numericRegion));

        Sample4EmbeddedTextHandler.TextRegion insideArt = new Sample4EmbeddedTextHandler.TextRegion(120, 90, 280, 120, "चित्र पाठ");
        assertFalse("Text overlapping main artwork MUST NEVER be auto-erased",
            Sample4EmbeddedTextHandler.isSafeIsolatedMarginText(pixels, w, h, insideArt));
    }

    @Test
    public void representativePreviewSelectorPicks3To5DiverseScenes() {
        List<String> scripts = Arrays.asList(
            "दोस्तों!",
            "इस बिजनेस में सिर्फ 1 से 3 लाख रुपये का निवेश लगता है।",
            "काम का दबाव बढ़ता है और समय प्रबंधन जरूरी है।",
            "पहले दुकान चुनें, फिर ग्राहक बनाएं, और हर महीने कमाई बढ़ाएं।",
            "आखिर में निरंतर प्रगति ही सफलता दिलाती है।"
        );
        Map<Integer, String> ocr = new HashMap<>();
        ocr.put(3, "Possible source text (OCR only; inspect artwork): Hindi=काम का दबाव बहुत ज्यादा; Latin=none");

        List<Sample4QualityPreviewService.SelectedScene> picked =
            Sample4QualityPreviewService.selectRepresentativeScenes(scripts, null, ocr);
        assertTrue("Preview must pick 3..5 scenes, got " + picked.size(),
            picked.size() >= Sample4QualityPreviewService.MIN_PREVIEW_SCENES
                && picked.size() <= Sample4QualityPreviewService.MAX_PREVIEW_SCENES);

        Set<Integer> nums = new HashSet<>();
        for (Sample4QualityPreviewService.SelectedScene s : picked) {
            assertTrue(nums.add(s.sceneNumber));
            assertTrue(s.sceneNumber >= 1 && s.sceneNumber <= scripts.size());
        }

        // User-selected list honored cleanly.
        List<Sample4QualityPreviewService.SelectedScene> manual =
            Sample4QualityPreviewService.selectRepresentativeScenes(scripts, Arrays.asList(2, 4, 5), ocr);
        assertEquals(3, manual.size());
        assertEquals(2, manual.get(0).sceneNumber);
        assertEquals("USER_SELECTED", manual.get(0).category);
    }

    @Test
    public void qualityReportAuditsMixed133SceneProjectHonestly() throws Exception {
        List<String> scripts = new ArrayList<>(133);
        Map<Integer, String> ocr = new HashMap<>();
        for (int i = 1; i <= 133; i++) {
            if (i % 25 == 0) {
                scripts.add("दोस्तों!");
            } else if (i % 7 == 0) {
                scripts.add("अगर आपको नई स्किल सीखनी है तो चरण " + i + " में 18% मुनाफा और ₹" + (i * 100) + " की बचत संभव है।");
            } else if (i % 11 == 0) {
                scripts.add("काम का दबाव बहुत बढ़ता है, इसलिए सही योजना बनाएं और निरंतर प्रगति करें।");
                ocr.put(i, "Possible source text (OCR only; inspect artwork): Hindi=काम का दबाव और सही योजना; Latin=Plan " + i);
            } else {
                scripts.add("चरण " + i + " में इस बिजनेस से हर महीने " + (i * 1000) + " रुपये की कमाई हो सकती है।");
            }
        }
        LocalFinalEditPlan plan = LocalFinalEditPlan.createNative(scripts, 623_000L, null);
        Sample4QualityReport report = Sample4QualityReport.evaluate(plan, scripts, ocr, Collections.emptyMap(), Collections.emptyMap());
        assertEquals(133, report.totalScenes);
        assertEquals(133, report.passedScenes);
        assertTrue("Must detect embedded text scenes honestly", report.suppressedDuplicateScenes > 0);
        assertEquals(Sample4WordSyncPlan.MODE_PHRASE_FALLBACK, report.primaryAlignmentMode);
        assertTrue("Estimated fallback must produce honest warnings", report.scenesWithWarnings == 133);

        JSONObject json = report.toJson();
        assertFalse("Must never claim exact word sync for fallback timing", json.getBoolean("exactWordSyncClaimed"));
        assertTrue("Originals must always be preserved", json.getBoolean("originalsPreserved"));
        assertEquals(Sample4Typography.SPEC_ID, json.getString("typographySpecId"));
        JSONArray sceneArr = json.getJSONArray("scenes");
        assertEquals(133, sceneArr.length());
        for (int i = 0; i < 133; i++) {
            JSONObject sc = sceneArr.getJSONObject(i);
            assertTrue("No scene may exceed 5 words", sc.getInt("maxWordsUsed") <= 5);
            assertTrue(sc.getBoolean("originalsPreserved"));
        }
    }
}
