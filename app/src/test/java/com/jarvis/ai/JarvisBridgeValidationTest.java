package com.jarvis.ai;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JarvisBridgeValidationTest {

    @Test
    public void supportedBridgeActionsIncludeAccessibilityAndOpenTargetOnly() {
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_OPEN_TARGET));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_GET_ACCESSIBILITY_STATUS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_OPEN_ACCESSIBILITY_SETTINGS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_INSPECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_CLICK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SET_TEXT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SCROLL));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_BACK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SWIPE));

        assertFalse(JarvisBridge.isSupportedAction("execShell"));
        assertFalse(JarvisBridge.isSupportedAction(""));
        assertFalse(JarvisBridge.isSupportedAction(null));
    }

    @Test
    public void allowedTargetsCoverExistingAndAutomationWorkflowTargets() {
        assertTrue(JarvisBridge.isAllowedTargetKey("youtube"));
        assertTrue(JarvisBridge.isAllowedTargetKey("google"));
        assertTrue(JarvisBridge.isAllowedTargetKey("chatgpt"));
        assertTrue(JarvisBridge.isAllowedTargetKey("meta_ai"));
        assertTrue(JarvisBridge.isAllowedTargetKey("google_flow"));
        assertTrue(JarvisBridge.isAllowedTargetKey("vn_editor"));
        assertTrue(JarvisBridge.isAllowedTargetKey("chrome"));
        assertTrue(JarvisBridge.isAllowedTargetKey("youtube_search"));
        assertTrue(JarvisBridge.isAllowedTargetKey("google_search"));

        assertFalse(JarvisBridge.isAllowedTargetKey("file_system"));
        assertFalse(JarvisBridge.isAllowedTargetKey(""));
        assertFalse(JarvisBridge.isAllowedTargetKey(null));
    }

    @Test
    public void requestIdAndTextBoundingSanitizeUntrustedInput() {
        assertEquals("a11y_req-42", JarvisBridge.sanitizeRequestId(" a11y_req-42!@# "));
        assertEquals("", JarvisBridge.sanitizeRequestId("   "));
        assertEquals("", JarvisBridge.sanitizeRequestId(null));

        assertEquals("abc", JarvisBridge.boundText("abcdef", 3));
        assertEquals("", JarvisBridge.boundText(null, 10));
    }

    @Test
    public void dashboardConnectorScriptExposesAccessibilityBridgeApi() {
        String script = JarvisBridge.getDashboardConnectorScript();
        assertTrue(script.contains("window.jarvisAccessibility"));
        assertTrue(script.contains("getAccessibilityStatus"));
        assertTrue(script.contains("accessibilityClick"));
        assertTrue(script.contains("accessibilitySetText"));
        assertTrue(script.contains("accessibilityScroll"));
        assertTrue(script.contains("accessibilityBack"));
        assertTrue(script.contains("accessibilitySwipe"));
        assertTrue(script.contains("accessibilityInspect"));
        assertTrue(script.contains("jarvis:accessibility-status"));
        assertTrue(script.contains("jarvis:accessibility-result"));
    }
}
