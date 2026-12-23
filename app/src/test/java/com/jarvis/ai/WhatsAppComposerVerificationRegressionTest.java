package com.jarvis.ai;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;
import org.junit.Test;

public class WhatsAppComposerVerificationRegressionTest {

    private static final String SCENE_113_PROMPT =
        "Create a clean 16:9 white-background Sample 4 Hindi infographic illustration\n"
            + "showing step-by-step money saving habits with calm blue icons,\n"
            + "clear arrows, balanced whitespace, and zero clutter for Scene 113.";

    @Test
    public void reproducesMotoG96Length7PlaceholderHintFalseClassification() {
        // Exact physical-device report: text="Message" (len=7), showingHint=false, bounds=[140,2168][677,2249].
        WhatsAppComposerVerifier.MatchResult stale = WhatsAppComposerVerifier.verifyExactMatch(
            SCENE_113_PROMPT, "Message", "Message", false);
        assertFalse(stale.exact);
        assertFalse(stale.truncated);
        assertEquals(7, stale.actualLength);
        assertEquals(WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE, stale.placeholderClass);
        assertEquals("PLACEHOLDER_REPORTED_BY_ACCESSIBILITY", stale.reason);
        assertEquals(WhatsAppComposerVerifier.shortSha256(SCENE_113_PROMPT), stale.expectedHash);
        assertEquals(WhatsAppComposerVerifier.shortSha256("Message"), stale.actualHash);
        assertNotEquals(stale.expectedHash, stale.actualHash);
    }

    @Test
    public void selectsExpandedMultilineComposerAndRejectsSearchHeaderAndDisabledNodes() {
        WhatsAppComposerVerifier.ComposerCandidate headerSearch = WhatsAppComposerVerifier.scoreCandidate(
            0, "android.widget.EditText", "com.whatsapp:id/search_src_text", "", "Search",
            true, true, true, true, false, false,
            120, 120, 960, 220, 42, "android.widget.LinearLayout", "com.whatsapp:id/search_bar", 0,
            0, 0, 1080, 2400, SCENE_113_PROMPT);
        assertTrue(headerSearch.rejected);

        WhatsAppComposerVerifier.ComposerCandidate bottomSuggestion = WhatsAppComposerVerifier.scoreCandidate(
            1, "android.widget.EditText", "com.whatsapp:id/suggestion_filter", "Ask Meta AI", "Search suggestions",
            false, true, true, true, false, false,
            60, 1600, 900, 1700, 42, "android.widget.FrameLayout", "com.whatsapp:id/suggestions", 0,
            0, 0, 1080, 2400, SCENE_113_PROMPT);
        assertTrue(bottomSuggestion.rejected);
        assertEquals("SEARCH_OR_SUGGESTION", bottomSuggestion.rejectReason);

        WhatsAppComposerVerifier.ComposerCandidate disabledField = WhatsAppComposerVerifier.scoreCandidate(
            2, "android.widget.EditText", "com.whatsapp:id/entry", "Message", "Message",
            false, true, false, true, false, false,
            140, 2168, 677, 2249, 42, "android.widget.FrameLayout", "com.whatsapp:id/input_layout", 0,
            0, 0, 1080, 2400, SCENE_113_PROMPT);
        assertTrue(disabledField.rejected);
        assertEquals("DISABLED", disabledField.rejectReason);

        WhatsAppComposerVerifier.ComposerCandidate staleCollapsed = WhatsAppComposerVerifier.scoreCandidate(
            3, "android.widget.EditText", "com.whatsapp:id/entry", "Message", "Message",
            false, true, true, true, false, false,
            140, 2168, 677, 2249, 42, "android.widget.FrameLayout", "com.whatsapp:id/input_layout", 0,
            0, 0, 1080, 2400, SCENE_113_PROMPT);
        assertFalse(staleCollapsed.rejected);

        WhatsAppComposerVerifier.ComposerCandidate expandedMultiline = WhatsAppComposerVerifier.scoreCandidate(
            4, "android.widget.EditText", "com.whatsapp:id/entry", SCENE_113_PROMPT, "Message",
            false, true, true, true, true, false,
            48, 1760, 896, 2240, 42, "android.widget.FrameLayout", "com.whatsapp:id/input_layout", 0,
            0, 0, 1080, 2400, SCENE_113_PROMPT);
        assertFalse(expandedMultiline.rejected);

        WhatsAppComposerVerifier.ComposerCandidate chosen = WhatsAppComposerVerifier.selectBestComposer(
            Arrays.asList(headerSearch, bottomSuggestion, disabledField, staleCollapsed, expandedMultiline));
        assertNotNull(chosen);
        assertEquals(4, chosen.index);
        assertTrue(chosen.summaryLine().contains("com.whatsapp:id/entry"));
        assertTrue(chosen.summaryLine().contains("win=42"));
        // Summary must NOT leak raw prompt text.
        assertFalse(chosen.summaryLine().contains("money saving habits"));
    }

    @Test
    public void normalizesMultilineAndFlagsTruncatedAccessibilityText() {
        String crlfPrompt = SCENE_113_PROMPT.replace("\n", "\r\n") + "\u200B";
        WhatsAppComposerVerifier.MatchResult exact = WhatsAppComposerVerifier.verifyExactMatch(
            SCENE_113_PROMPT, crlfPrompt, "Message", false);
        assertTrue(exact.exact);
        assertTrue(exact.normalizedExact);
        assertFalse(exact.truncated);
        assertEquals(exact.expectedHash, exact.actualHash);

        String truncatedText = SCENE_113_PROMPT.substring(0, 72) + "...";
        WhatsAppComposerVerifier.MatchResult truncated = WhatsAppComposerVerifier.verifyExactMatch(
            SCENE_113_PROMPT, truncatedText, "Message", false);
        assertFalse(truncated.exact);
        assertTrue(truncated.truncated);
        assertEquals(WhatsAppComposerVerifier.CLASS_TRUNCATED_CANDIDATE, truncated.placeholderClass);
        assertEquals("ACCESSIBILITY_TEXT_TRUNCATED_PREFIX_MATCH", truncated.reason);
    }

    @Test
    public void scalesCloneWindowBoundsToBitmapAndExpandsStaleSingleLineCrop() {
        // Clone window slightly offset/smaller than captured screenshot (e.g. cutout/inset difference).
        WhatsAppComposerVerifier.IntRect mapped = WhatsAppComposerVerifier.mapBoundsToBitmap(
            140, 2168, 677, 2249,
            0, 80, 1080, 2320,
            1080, 2400);
        assertTrue(mapped.left >= 135 && mapped.left <= 145);
        assertTrue(mapped.right >= 670 && mapped.right <= 685);
        assertTrue(mapped.top < 2240 && mapped.bottom > mapped.top);

        // Stale collapsed 81px height triggers safe upward expansion inside the composer region (<= bottom 45%).
        WhatsAppComposerVerifier.IntRect expanded = WhatsAppComposerVerifier.computeComposerCrop(
            140, 2168, 677, 2249,
            0, 0, 1080, 2400,
            1080, 2400,
            true);
        assertTrue("Expected expanded top above stale 2168, got " + expanded.top, expanded.top < 1900);
        assertTrue("Expected crop stays below chat header", expanded.top >= 1320);
        assertTrue("Expected right margin to include full multiline width", expanded.right >= 800);
        assertTrue(expanded.height() > 300);
    }

    @Test
    public void readbackExactMatchVerifiesAndSupplementaryOcrNeverAuthorizesSendAlone() {
        // Read-back text matching Scene 113 passes even when line endings differ.
        WhatsAppComposerVerifier.MatchResult rbOk = WhatsAppComposerVerifier.verifyExactMatch(
            SCENE_113_PROMPT, SCENE_113_PROMPT.replace("\n", " "), "", false);
        assertTrue(rbOk.exact);

        // Different draft in read-back fails strictly.
        WhatsAppComposerVerifier.MatchResult rbMismatch = WhatsAppComposerVerifier.verifyExactMatch(
            SCENE_113_PROMPT, "Totally unrelated message to a friend", "", false);
        assertFalse(rbMismatch.exact);
        assertEquals("TEXT_MISMATCH", rbMismatch.reason);

        // Partial OCR is supplementary diagnostic evidence only — never an exact match!
        WhatsAppComposerVerifier.OcrSupplement ocrPartial = WhatsAppComposerVerifier.evaluateOcrSupplement(
            SCENE_113_PROMPT, "Create a clean 16:9 white-background Sample 4");
        assertTrue(ocrPartial.ran);
        assertFalse(ocrPartial.looksPlaceholder);
        assertTrue(ocrPartial.prefixMatched);
        assertTrue(ocrPartial.tokenOverlap > 0.5);

        WhatsAppComposerVerifier.OcrSupplement ocrPlaceholder = WhatsAppComposerVerifier.evaluateOcrSupplement(
            SCENE_113_PROMPT, "Message");
        assertTrue(ocrPlaceholder.ran);
        assertTrue(ocrPlaceholder.looksPlaceholder);
        assertFalse(ocrPlaceholder.prefixMatched);
    }

    @Test
    public void composerDiagnosticsJsonExposesAllRequiredFieldsWithoutPromptLeak() throws Exception {
        WhatsAppComposerVerifier.ComposerDiagnostics cd = new WhatsAppComposerVerifier.ComposerDiagnostics();
        cd.candidatesFound = 3;
        cd.selectedSummary = "idx=2,id=com.whatsapp:id/entry,len=7,bounds=[140,2168][677,2249]";
        cd.composerTextLength = 7;
        cd.expectedPromptLength = SCENE_113_PROMPT.length();
        cd.placeholderClassification = WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE;
        cd.accessibilityTextTruncated = false;
        cd.readbackStarted = true;
        cd.readbackResult = "READBACK_EXACT_MATCH";
        cd.promptExactMatch = true;
        cd.expectedHash = WhatsAppComposerVerifier.shortSha256(SCENE_113_PROMPT);
        cd.actualHash = cd.expectedHash;
        cd.readbackHash = cd.expectedHash;
        cd.sendNodeStatus = "NOT_FOUND";
        cd.sendVisualStatus = "FOUND:[912,2048][1048,2184]";
        cd.cropBounds = "[118,1649][842,2271]";
        cd.ocrSummary = "ran=false";

        JSONObject json = cd.toJson();
        assertEquals(3, json.getInt("candidatesFound"));
        assertEquals(7, json.getInt("composerTextLength"));
        assertEquals(SCENE_113_PROMPT.length(), json.getInt("expectedPromptLength"));
        assertEquals(WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE, json.getString("placeholderClassification"));
        assertFalse(json.getBoolean("accessibilityTextTruncated"));
        assertTrue(json.getBoolean("readbackStarted"));
        assertEquals("READBACK_EXACT_MATCH", json.getString("readbackResult"));
        assertTrue(json.getBoolean("promptExactMatch"));
        assertEquals("NOT_FOUND", json.getString("sendNodeStatus"));
        assertTrue(json.getString("sendVisualStatus").startsWith("FOUND:"));
        assertFalse(json.toString().contains("money saving habits"));

        // Verify Android 16 clone still preserves WhatsAppCloneSceneAssist safeSend bounds and duplicate lock.
        assertTrue(WhatsAppCloneSceneAssist.isSafeSendBounds(
            912, 2048, 1048, 2184,
            140, 2168, 677, 2249,
            0, 0, 1080, 2400) || WhatsAppCloneSceneAssist.isSafeSendBounds(
            912, 2048, 1048, 2184,
            48, 1760, 896, 2240,
            0, 0, 1080, 2400));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, false));
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, true));
    }

    @Test
    public void staleCollapsedBoundsWithSendButtonAtRightAreStillAccepted() {
        // Check Moto G96 right-hand green Send button against BOTH stale collapsed right=677 and real right=896!
        assertTrue(WhatsAppCloneSceneAssist.isSafeSendBounds(
            912, 2048, 1048, 2184,
            140, 2168, 677, 2249,
            0, 0, 1080, 2400));
        assertTrue(WhatsAppCloneSceneAssist.isSafeSendBounds(
            912, 2048, 1048, 2184,
            48, 1760, 896, 2240,
            0, 0, 1080, 2400));
        assertTrue(Collections.singletonList(WhatsAppCloneSceneAssist.STAGE_COMPOSER_CANDIDATES_FOUND)
            .contains("COMPOSER_CANDIDATES_FOUND"));
        assertTrue(Collections.singletonList(WhatsAppCloneSceneAssist.STAGE_PROMPT_EXACT_MATCH)
            .contains("PROMPT_EXACT_MATCH"));
    }
}
