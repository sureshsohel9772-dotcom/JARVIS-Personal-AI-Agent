package com.jarvis.ai;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JarvisBridgeValidationTest {

    @Test
    public void supportedBridgeActionsIncludeAccessibilityProjectAndTaskEngineOnly() {
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_OPEN_TARGET));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_GET_ACCESSIBILITY_STATUS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_OPEN_ACCESSIBILITY_SETTINGS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_INSPECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_CLICK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SET_TEXT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SCROLL));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_BACK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_SWIPE));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_ACCESSIBILITY_CAPTURE_RESPONSE));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_VERIFY_TARGET_PACKAGES));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_CONFIRM_TARGET_PACKAGE));

        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SAVE_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SAVE_PROJECT_CHUNK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_LOAD_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_VERIFY_PROJECT_AUDIO));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_START_YOUTUBE_WORKFLOW));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_GET_TASK_STATUS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_PAUSE_TASK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_RESUME_TASK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_STOP_TASK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_CANCEL_TASK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_CONFIRM_TASK_STEP));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_PICK_WORKFLOW_ARTIFACTS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SAVE_STEP_ARTIFACTS));

        assertTrue(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_ACCESSIBILITY_INSPECT
        ));
        assertTrue(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_ACCESSIBILITY_CAPTURE_RESPONSE
        ));
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_SAVE_PROJECT
        ));
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_START_YOUTUBE_WORKFLOW
        ));
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_PAUSE_TASK
        ));
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_PICK_WORKFLOW_ARTIFACTS
        ));
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_SAVE_STEP_ARTIFACTS
        ));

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
    public void diagnosticUnregisteredStateDisallowsAutomationAndExposesConstants() {
        assertFalse(JarvisBridge.isAccessibilityAutomationAllowed(false));
        assertTrue(JarvisBridge.isAccessibilityAutomationAllowed(true));
        assertEquals("NOT_REGISTERED_DIAGNOSTIC", JarvisBridge.STATUS_DIAGNOSTIC_UNAVAILABLE);
        assertEquals("SERVICE_NOT_REGISTERED", JarvisBridge.CODE_SERVICE_NOT_REGISTERED);
    }

    @Test
    public void socialAndMailTargetsUseHttpsFallbackWithoutNativePackageMapping() {
        assertTrue(JarvisBridge.isAllowedTargetKey("facebook"));
        assertTrue(JarvisBridge.isAllowedTargetKey("instagram"));
        assertTrue(JarvisBridge.isAllowedTargetKey("gmail"));

        assertEquals(null, JarvisBridge.getNativePackageForTarget("facebook"));
        assertEquals(null, JarvisBridge.getNativePackageForTarget("instagram"));
        assertEquals(null, JarvisBridge.getNativePackageForTarget("gmail"));

        assertEquals("https://www.facebook.com", JarvisBridge.getFallbackUrlForTarget("facebook"));
        assertEquals("https://www.instagram.com", JarvisBridge.getFallbackUrlForTarget("instagram"));
        assertEquals("https://mail.google.com", JarvisBridge.getFallbackUrlForTarget("gmail"));

        assertEquals("com.openai.chatgpt", JarvisBridge.getNativePackageForTarget("chatgpt"));
        assertEquals("com.android.chrome", JarvisBridge.getNativePackageForTarget("chrome"));
    }
}
