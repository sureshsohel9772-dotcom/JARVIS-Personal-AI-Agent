package com.jarvis.ai;

import android.text.InputType;
import com.jarvis.ai.JarvisAccessibilityService.MatchOutcome;
import com.jarvis.ai.JarvisAccessibilityService.NodeCandidate;
import com.jarvis.ai.JarvisAccessibilityService.TextVerificationOutcome;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class JarvisAccessibilityServiceTest {

    @Test
    public void statusReflectsDisabledConnectingConnectedAndDisconnected() {
        assertEquals(
            JarvisAccessibilityService.STATUS_DISABLED,
            JarvisAccessibilityService.determineStatus(false, false, false)
        );
        assertEquals(
            JarvisAccessibilityService.STATUS_CONNECTING,
            JarvisAccessibilityService.determineStatus(true, false, false)
        );
        assertEquals(
            JarvisAccessibilityService.STATUS_CONNECTED,
            JarvisAccessibilityService.determineStatus(true, true, false)
        );
        assertEquals(
            JarvisAccessibilityService.STATUS_DISCONNECTED,
            JarvisAccessibilityService.determineStatus(true, true, true)
        );
        assertEquals(
            JarvisAccessibilityService.STATUS_DISCONNECTED,
            JarvisAccessibilityService.determineStatus(true, false, true)
        );
    }

    @Test
    public void allowlistIsStrictlyScopedAndDoesNotGuessUnverifiedApps() {
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.openai.chatgpt", "", ""));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.android.chrome", "", ""));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.google.android.apps.labs.whisk", "", ""));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.google.android.documentsui", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.android.documentsui", "", ""));

        // Social/email/unnecessary apps and unverified guessed packages must be rejected by default
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.facebook.katana", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.instagram.android", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.google.android.gm", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.google.android.youtube", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.meta.ai", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.frontrow.vlog", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.jarvis.ai", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.android.settings", "", ""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.example.bank", "", ""));
    }

    @Test
    public void verifiedPackagesWorkOnlyAfterExplicitDeviceRegistration() {
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.openai.chatgpt", "chatgpt", "", ""
        ));
        // Flow must launch and accept accessibility actions only in its native package.
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget(
            "com.android.chrome", "google_flow", "", ""
        ));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.google.android.apps.labs.whisk", "google_flow", "", ""
        ));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.android.chrome", "meta_ai", "", ""
        ));

        // Without device-verified VN package, VN Editor automation target is rejected
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget(
            "com.verified.vn.pkg", "vn_editor", "", ""
        ));

        // Once explicitly verified on device, that package and file picker are allowed
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.verified.vn.pkg", "vn_editor", "", "com.verified.vn.pkg"
        ));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.google.android.documentsui", "vn_editor", "", "com.verified.vn.pkg"
        ));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(
            "com.verified.meta.pkg", "meta_ai", "com.verified.meta.pkg", ""
        ));

        // CONFIRMED_TARGET_PACKAGES must strictly match XML packageNames
        assertEquals(4, JarvisAccessibilityService.getConfirmedTargetPackages().size());
        assertTrue(JarvisAccessibilityService.getConfirmedTargetPackages().contains("com.openai.chatgpt"));
        assertTrue(JarvisAccessibilityService.getConfirmedTargetPackages().contains("com.android.chrome"));
        assertTrue(JarvisAccessibilityService.getConfirmedTargetPackages().contains("com.google.android.apps.labs.whisk"));
        assertTrue(JarvisAccessibilityService.getConfirmedTargetPackages().contains("com.google.android.documentsui"));
        assertFalse(JarvisAccessibilityService.getConfirmedTargetPackages().contains("com.android.documentsui"));

        // Global back/blank-target actions must reject disallowed foreground windows
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.android.settings", "", "", ""));
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.jarvis.ai", "", "", ""));
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.jarvis.ai.diagnostic", "", "", ""));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.openai.chatgpt", "", "", ""));

        // Disallowed or malformed packages cannot be registered
        assertFalse(JarvisAccessibilityService.isValidAndroidPackageFormat("not_a_package"));
        assertTrue(JarvisAccessibilityService.isValidAndroidPackageFormat("com.example.editor"));
        assertTrue(JarvisAccessibilityService.isDisallowedPackage("com.jarvis.ai"));
        assertTrue(JarvisAccessibilityService.isDisallowedPackage("com.jarvis.ai.diagnostic"));
        assertTrue(JarvisAccessibilityService.isDisallowedPackage("com.android.settings"));
    }

    @Test
    public void setTextVerificationComparesActualEnteredTextAndRejectsMismatchesOrHints() {
        TextVerificationOutcome exact =
            JarvisAccessibilityService.verifyEnteredText("Hello JARVIS", "Hello JARVIS", false);
        assertTrue(exact.verified);
        assertEquals("exact", exact.matchType);

        TextVerificationOutcome eol =
            JarvisAccessibilityService.verifyEnteredText("Line1\r\nLine2", "Line1\nLine2", false);
        assertTrue(eol.verified);

        TextVerificationOutcome wsNormalized =
            JarvisAccessibilityService.verifyEnteredText("Line1\n\n  Line2", "Line1 Line2", false);
        assertTrue(wsNormalized.verified);
        assertEquals("normalized_whitespace", wsNormalized.matchType);

        TextVerificationOutcome nonEmptyMismatch =
            JarvisAccessibilityService.verifyEnteredText("Hello JARVIS", "Different text", false);
        assertFalse(nonEmptyMismatch.verified);
        assertEquals("mismatch", nonEmptyMismatch.matchType);

        TextVerificationOutcome emptyActual =
            JarvisAccessibilityService.verifyEnteredText("Hello JARVIS", "", false);
        assertFalse(emptyActual.verified);

        TextVerificationOutcome hintText =
            JarvisAccessibilityService.verifyEnteredText("Ask anything", "Ask anything", true);
        assertFalse(hintText.verified);

        TextVerificationOutcome cleared =
            JarvisAccessibilityService.verifyEnteredText("", "", false);
        assertTrue(cleared.verified);
        assertFalse(JarvisAccessibilityService.verifyEnteredText("", "still here", false).verified);
    }

    @Test
    public void chatGptDraftVerificationRequiresCompleteLiveTextNotPreviewOrHint() {
        String expected = "Create animation prompt for Scene 2.\\nअगर मैं तुम्हें बताऊँ…";
        assertEquals("MATCH", JarvisAccessibilityService.classifyChatGptDraft(expected, expected, false, "Ask ChatGPT"));
        assertEquals("MATCH", JarvisAccessibilityService.classifyChatGptDraft(expected, expected, true, "Ask ChatGPT"));
        assertEquals("OTHER", JarvisAccessibilityService.classifyChatGptDraft(expected, "Create animation prompt", false, "Ask ChatGPT"));
        assertEquals("EMPTY", JarvisAccessibilityService.classifyChatGptDraft(expected, "Ask ChatGPT", false, "Ask ChatGPT"));
        assertEquals("EMPTY", JarvisAccessibilityService.classifyChatGptDraft(expected, "", false, null));
        assertEquals("EMPTY", JarvisAccessibilityService.classifyChatGptDraft(expected, expected, true, expected));
        assertEquals("OTHER", JarvisAccessibilityService.classifyChatGptDraft(expected, expected+" extra", false, null));
        assertEquals("OTHER", JarvisAccessibilityService.classifyChatGptDraft(expected, "different typed text", true, null));
    }

    @Test
    public void uiCheckHelperFindsComposeHintOnlyAndBlankEditablePromptFields() {
        AutomationDriver.UiElementInfo hintOnlyField = new AutomationDriver.UiElementInfo(
            "", "android.widget.EditText", "", "", "Ask anything", true, true, false, true
        );
        AutomationDriver.UiElementInfo foundHint = UiCheckHelper.findPromptInputField(
            java.util.Collections.singletonList(hintOnlyField)
        );
        assertNotNull(foundHint);
        assertEquals("Ask anything", UiCheckHelper.resolveInputSelectorText(foundHint));

        AutomationDriver.UiElementInfo blankEditableField = new AutomationDriver.UiElementInfo(
            "", "android.widget.EditText", "", "", "", true, true, false, true
        );
        AutomationDriver.UiElementInfo foundBlank = UiCheckHelper.findPromptInputField(
            java.util.Collections.singletonList(blankEditableField)
        );
        assertNotNull(foundBlank);
        assertEquals(
            JarvisAccessibilityService.SELECTOR_PRIMARY_EDITABLE,
            UiCheckHelper.resolveInputSelectorText(foundBlank)
        );
    }

    @Test
    public void passwordInputTypesAreDetectedAsSensitive() {
        assertTrue(JarvisAccessibilityService.isPasswordInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
        ));
        assertTrue(JarvisAccessibilityService.isPasswordInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        ));
        assertTrue(JarvisAccessibilityService.isPasswordInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        ));
        assertTrue(JarvisAccessibilityService.isPasswordInputType(
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ));
        assertFalse(JarvisAccessibilityService.isPasswordInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ));
        assertFalse(JarvisAccessibilityService.isPasswordInputType(0));
    }

    @Test
    public void elementLookupEnforcesViewIdThenContentDescThenVisibleTextPriority() {
        List<NodeCandidate> candidates = Arrays.asList(
            new NodeCandidate("other_id", "Send prompt", "Send", true, true, false),
            new NodeCandidate("com.openai.chatgpt:id/send_btn", "Different", "Go", true, true, false),
            new NodeCandidate("", "Message input", "Ask anything", true, true, false)
        );

        MatchOutcome byViewId = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "com.openai.chatgpt:id/send_btn",
            "Send prompt",
            "Ask anything"
        );
        assertNotNull(byViewId);
        assertEquals(1, byViewId.index);
        assertEquals("view_id", byViewId.matchedBy);

        MatchOutcome byContentDesc = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "non_existent_id",
            "Send prompt",
            "Ask anything"
        );
        assertNotNull(byContentDesc);
        assertEquals(0, byContentDesc.index);
        assertEquals("content_desc", byContentDesc.matchedBy);

        MatchOutcome byText = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "",
            "missing_desc",
            "Ask anything"
        );
        assertNotNull(byText);
        assertEquals(2, byText.index);
        assertEquals("text", byText.matchedBy);
    }

    @Test
    public void elementLookupSkipsPasswordAndInvisibleNodesAndPrefersExactMatches() {
        List<NodeCandidate> candidates = Arrays.asList(
            new NodeCandidate("id_hidden", "Send", "Send", false, true, false),
            new NodeCandidate("id_pwd", "Password", "Send", true, true, true),
            new NodeCandidate("", "Send feedback", "Send message", true, true, false),
            new NodeCandidate("", "Send", "Send", true, true, false)
        );

        assertNull(JarvisAccessibilityService.selectCandidateByPriority(
            candidates, "id_hidden", null, null
        ));
        assertNull(JarvisAccessibilityService.selectCandidateByPriority(
            candidates, "id_pwd", "Password", null
        ));

        MatchOutcome exactPreferred = JarvisAccessibilityService.selectCandidateByPriority(
            candidates, "", "Send", null
        );
        assertNotNull(exactPreferred);
        assertEquals(3, exactPreferred.index);
        assertEquals("content_desc", exactPreferred.matchedBy);
    }

    @Test
    public void swipeCoordinateAndDurationValidationWorks() {
        float[] up = JarvisAccessibilityService.resolveSwipeCoordinates(
            "up", null, null, null, null, 0f, 0f, 1000f, 2000f
        );
        assertNotNull(up);
        assertTrue(up[1] > up[3]);

        float[] normalized = JarvisAccessibilityService.resolveSwipeCoordinates(
            null, 0.2f, 0.8f, 0.2f, 0.2f, 0f, 0f, 1000f, 2000f
        );
        assertNotNull(normalized);
        assertEquals(200f, normalized[0], 0.1f);
        assertEquals(1600f, normalized[1], 0.1f);
        assertEquals(400f, normalized[3], 0.1f);

        assertNull(JarvisAccessibilityService.resolveSwipeCoordinates(
            "diagonal", null, null, null, null, 0f, 0f, 1000f, 2000f
        ));
        assertNull(JarvisAccessibilityService.resolveSwipeCoordinates(
            null, Float.NaN, 0.5f, 0.5f, 0.5f, 0f, 0f, 1000f, 2000f
        ));

        assertEquals(100, JarvisAccessibilityService.clampDuration(10));
        assertEquals(2000, JarvisAccessibilityService.clampDuration(9999));
        assertEquals(350, JarvisAccessibilityService.clampDuration(null));
    }

    @Test
    public void verticalScrollContainerSelectionPrefersMainChatContainerOverChipBars() {
        JarvisAccessibilityService.ScrollableCandidate topChipRow =
            new JarvisAccessibilityService.ScrollableCandidate(
                "com.openai.chatgpt:id/chip_bar",
                "androidx.recyclerview.widget.RecyclerView",
                true,
                true,
                0,
                160,
                1080,
                280,
                5,
                true
            );
        JarvisAccessibilityService.ScrollableCandidate mainConversationList =
            new JarvisAccessibilityService.ScrollableCandidate(
                "com.openai.chatgpt:id/messages_list",
                "androidx.recyclerview.widget.RecyclerView",
                true,
                true,
                0,
                290,
                1080,
                1840,
                12,
                true
            );

        List<Integer> ordered = JarvisAccessibilityService.selectBestScrollableContainerIndices(
            Arrays.asList(topChipRow, mainConversationList),
            "forward",
            1080,
            2100
        );
        assertEquals(2, ordered.size());
        assertEquals(Integer.valueOf(1), ordered.get(0));

        int[] safeBounds = JarvisAccessibilityService.resolveContentSafeSwipeRect(
            0, 0, 1080, 2100,
            0, 290, 1080, 2040,
            1880
        );
        assertTrue(safeBounds[3] < 1880);
        assertTrue(safeBounds[1] > 290);
    }
}
