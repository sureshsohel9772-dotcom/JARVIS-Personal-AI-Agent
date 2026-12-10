package com.jarvis.ai;

import com.jarvis.ai.JarvisAccessibilityService.MatchOutcome;
import com.jarvis.ai.JarvisAccessibilityService.NodeCandidate;
import java.util.Arrays;
import java.util.Collections;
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
    public void approvedTargetPackagesCoverAutomationAppsAndRejectSensitiveOnes() {
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.openai.chatgpt"));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.android.chrome"));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.google.android.youtube"));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.frontrow.vlog"));
        assertTrue(JarvisAccessibilityService.isApprovedTargetPackage("com.meta.ai"));

        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.jarvis.ai"));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.android.settings"));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.example.bank"));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage(""));
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage(null));
    }

    @Test
    public void matchesRequestedTargetSupportsChatGptMetaAiGoogleFlowAndVnEditor() {
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.openai.chatgpt", "chatgpt"));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.android.chrome", "chatgpt"));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.meta.ai", "meta_ai"));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.android.chrome", "meta_ai"));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.android.chrome", "google_flow"));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget("com.frontrow.vlog", "vn_editor"));

        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.google.android.youtube", "chatgpt"));
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.jarvis.ai", "chatgpt"));
        assertFalse(JarvisAccessibilityService.isKnownTargetFilter("com.unknown.malicious"));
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

        MatchOutcome hiddenById = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "id_hidden",
            null,
            null
        );
        assertNull(hiddenById);

        MatchOutcome passwordSkipped = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "id_pwd",
            "Password",
            null
        );
        assertNull(passwordSkipped);

        MatchOutcome exactPreferred = JarvisAccessibilityService.selectCandidateByPriority(
            candidates,
            "",
            "Send",
            null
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
        assertEquals(0, Collections.emptyList().size());
    }
}
