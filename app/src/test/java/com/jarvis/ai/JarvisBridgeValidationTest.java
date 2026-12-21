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
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_RUN_META_AI_IMAGE_TEST));

        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SAVE_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SAVE_PROJECT_CHUNK));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_LOAD_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_LIST_PROJECTS));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_CREATE_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SET_ACTIVE_PROJECT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_AUTOSAVE_PROJECT_SCRIPT));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_EXPORT_PROJECT_BACKUP));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_IMPORT_PROJECT_BACKUP));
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
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_REQUEST_MEDIA_PERMISSION));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_RETRY_FLOW_SCENE));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_SKIP_FLOW_SCENE));
        assertTrue(JarvisBridge.isSupportedAction(JarvisBridge.ACTION_GET_FLOW_REPORT));

        assertTrue(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_ACCESSIBILITY_INSPECT
        ));
        assertTrue(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_ACCESSIBILITY_CAPTURE_RESPONSE
        ));
        assertTrue(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_RUN_META_AI_IMAGE_TEST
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
        assertFalse(JarvisBridge.requiresAccessibilityServiceRegistration(
            JarvisBridge.ACTION_REQUEST_MEDIA_PERMISSION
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
        assertEquals("com.google.android.apps.labs.whisk", JarvisBridge.getNativePackageForTarget("google_flow"));
        assertEquals("com.google.android.apps.labs.whisk", JarvisBridge.getNativePackageForTarget("flow"));
        assertEquals("https://labs.google/fx/tools/flow", JarvisBridge.getFallbackUrlForTarget("google_flow"));
    }

    @Test
    public void metaAiPackageResolutionPrefersVerifiedThenOfficialStellaThenAltPackage() {
        assertEquals("com.facebook.stella", JarvisBridge.PKG_META_AI_OFFICIAL);
        assertEquals("com.meta.ai", JarvisBridge.PKG_META_AI_ALT);

        // Verified custom package wins when launchable
        assertEquals(
            "com.custom.meta.app",
            JarvisBridge.resolveInstalledMetaAiPackage(
                "com.custom.meta.app",
                pkg -> "com.custom.meta.app".equals(pkg) || "com.facebook.stella".equals(pkg)
            )
        );

        // Unverified falls back to official Meta AI Play Store package com.facebook.stella
        assertEquals(
            "com.facebook.stella",
            JarvisBridge.resolveInstalledMetaAiPackage(
                "",
                pkg -> "com.facebook.stella".equals(pkg)
            )
        );

        // Falls back to com.meta.ai when only com.meta.ai is installed
        assertEquals(
            "com.meta.ai",
            JarvisBridge.resolveInstalledMetaAiPackage(
                "",
                pkg -> "com.meta.ai".equals(pkg)
            )
        );

        // Returns empty when no Meta AI native app is installed (never pretends Chrome web is native app)
        assertEquals(
            "",
            JarvisBridge.resolveInstalledMetaAiPackage(
                "",
                pkg -> "com.android.chrome".equals(pkg)
            )
        );
    }

    @Test
    public void metaAiLaunchEvaluationRejectsMissingAccessibilityOrMissingAppAndConfirmsRealLaunch() {
        JarvisBridge.BridgeResult unregistered = JarvisBridge.evaluateMetaAiLaunch(
            false, false, false, false, "com.facebook.stella", false, "", "", "com.jarvis.ai"
        );
        assertFalse(unregistered.ok);
        assertEquals(JarvisBridge.CODE_SERVICE_NOT_REGISTERED, unregistered.code);

        JarvisBridge.BridgeResult disabled = JarvisBridge.evaluateMetaAiLaunch(
            true, false, false, false, "com.facebook.stella", false, "", "", "com.jarvis.ai"
        );
        assertFalse(disabled.ok);
        assertEquals("SERVICE_DISABLED", disabled.code);

        JarvisBridge.BridgeResult disconnected = JarvisBridge.evaluateMetaAiLaunch(
            true, true, false, false, "com.facebook.stella", false, "", "", "com.jarvis.ai"
        );
        assertFalse(disconnected.ok);
        assertEquals("SERVICE_DISCONNECTED", disconnected.code);

        JarvisBridge.BridgeResult notInstalled = JarvisBridge.evaluateMetaAiLaunch(
            true, true, true, false, "", false, "", "", "com.jarvis.ai"
        );
        assertFalse(notInstalled.ok);
        assertEquals("TARGET_APP_UNAVAILABLE", notInstalled.code);

        JarvisBridge.BridgeResult startFailed = JarvisBridge.evaluateMetaAiLaunch(
            true, true, true, false, "com.facebook.stella", false, "ActivityNotFoundException", "", "com.jarvis.ai"
        );
        assertFalse(startFailed.ok);
        assertEquals("ACTION_FAILED", startFailed.code);

        JarvisBridge.BridgeResult stuckOnSelf = JarvisBridge.evaluateMetaAiLaunch(
            true, true, true, false, "com.facebook.stella", true, "", "com.jarvis.ai.diagnostic", "com.jarvis.ai"
        );
        assertFalse(stuckOnSelf.ok);
        assertEquals("TARGET_APP_UNAVAILABLE", stuckOnSelf.code);

        JarvisBridge.BridgeResult foregroundConfirmed = JarvisBridge.evaluateMetaAiLaunch(
            true, true, true, false, "com.facebook.stella", true, "", "com.facebook.stella", "com.jarvis.ai"
        );
        assertTrue(foregroundConfirmed.ok);
        assertEquals("SUCCESS", foregroundConfirmed.code);
        assertEquals("com.facebook.stella", foregroundConfirmed.targetPackage);
        assertEquals("native_app", foregroundConfirmed.launchMethod);
        assertTrue(foregroundConfirmed.foregroundVerified);
    }

    @Test
    public void dashboardHtmlIncludesHomeMetaAiButtonAndStrictRomanizedCommandRouting() throws Exception {
        java.io.File htmlFile = new java.io.File("index.html");
        if (!htmlFile.exists()) {
            htmlFile = new java.io.File("../index.html");
        }
        assertTrue("index.html must exist for verification", htmlFile.exists());
        String html = new String(
            java.nio.file.Files.readAllBytes(htmlFile.toPath()),
            java.nio.charset.StandardCharsets.UTF_8
        );

        assertTrue(html.contains("id=\"openMetaAiBtn\""));
        assertTrue(html.contains("Meta AI खोलें"));
        assertTrue(html.contains("openMetaAiFromHome()"));
        assertTrue(html.contains("openMetaAiViaAccessibilityBridge"));
        assertTrue(html.contains("window.jarvisAccessibility.openTarget(\"meta_ai\", \"\")"));
        JarvisBridge.BridgeResult stuckOnSelfOriginal = JarvisBridge.evaluateMetaAiLaunch(
            true, true, true, false, "com.facebook.stella", true, "", "com.jarvis.ai", "com.jarvis.ai"
        );
        assertFalse(stuckOnSelfOriginal.ok);
        assertEquals("TARGET_APP_UNAVAILABLE", stuckOnSelfOriginal.code);

        assertTrue(html.contains("res.launchMethod === \"native_app\""));
        assertTrue(html.contains("kholo"));
        assertTrue(html.contains("UNVERIFIED_LAUNCH"));
        assertTrue(html.contains("parseMetaAiImageTestCommand"));
        assertTrue(html.contains("runMetaAiImageTestViaAccessibilityBridge"));
        assertTrue(html.contains("window.jarvisAccessibility.runMetaAiImageTest"));
        assertTrue(html.contains("Status: WAITING_USER"));
        assertTrue(html.contains("id=\"grantMediaPermissionBtn\""));
        assertTrue(html.contains("requestMediaPermissionFromDashboard"));
        assertTrue(html.contains("id=\"flowAutomationReportCard\""));
        assertTrue(html.contains("id=\"flowReportSummary\""));
        assertTrue(html.contains("id=\"flowDiagnosticsList\""));
        assertFalse(html.contains("id=\"retryFlowSceneBtn\""));
        assertFalse(html.contains("id=\"skipFlowSceneBtn\""));\n        assertTrue(html.contains("JARVIS Internal Animation Report"));\n        assertTrue(html.contains("META_IMAGES_DIRECT_V1"));
        assertTrue(html.contains("retryFlowScene"));
        assertTrue(html.contains("skipFlowScene"));
        assertTrue(html.contains("getFlowReport"));
        assertTrue(html.contains("window.confirm("));
        assertTrue(html.indexOf("parseMetaAiImageTestCommand(cmd)") < html.indexOf("jarvis-ai-backen.sureshsohel9772.workers.dev"));

        java.io.File assetsHtmlFile = new java.io.File("app/src/main/assets/index.html");
        if (!assetsHtmlFile.exists()) {
            assetsHtmlFile = new java.io.File("src/main/assets/index.html");
        }
        assertTrue("app/src/main/assets/index.html must exist", assetsHtmlFile.exists());
        byte[] rootBytes = java.nio.file.Files.readAllBytes(htmlFile.toPath());
        byte[] assetBytes = java.nio.file.Files.readAllBytes(assetsHtmlFile.toPath());
        assertEquals("index.html and app/src/main/assets/index.html must be byte-identical",
            rootBytes.length, assetBytes.length);
        assertTrue("index.html and app/src/main/assets/index.html content must match",
            java.util.Arrays.equals(rootBytes, assetBytes));
    }

    @Test
    public void metaAiImageTestPayloadNeverMarksOkTrueWithoutPromptSendAndUiConfirmation() throws Exception {
        MetaAiImageTestRunner.ImageTestResult openedOnly = MetaAiImageTestRunner.ImageTestResult.waitingUser(
            "INPUT_SELECTOR_NOT_FOUND",
            "Meta AI opened without prompt selector",
            "Open chat screen",
            "com.facebook.stella",
            "Sunset mountain",
            true,
            false,
            false
        );
        org.json.JSONObject waitingJson = JarvisBridge.buildMetaAiImageTestPayload(
            "req_1",
            JarvisBridge.ACTION_RUN_META_AI_IMAGE_TEST,
            openedOnly
        );
        assertFalse(waitingJson.getBoolean("ok"));
        assertEquals("WAITING_USER", waitingJson.getString("status"));
        assertEquals("INPUT_SELECTOR_NOT_FOUND", waitingJson.getString("code"));
        assertTrue(waitingJson.getBoolean("appOpened"));
        assertFalse(waitingJson.getBoolean("promptEntered"));
        assertFalse(waitingJson.getBoolean("sendClicked"));
        assertFalse(waitingJson.getBoolean("uiConfirmed"));

        MetaAiImageTestRunner.ImageTestResult confirmed = MetaAiImageTestRunner.ImageTestResult.completed(
            "com.facebook.stella",
            "Sunset mountain",
            "generation_in_progress",
            "Verified"
        );
        org.json.JSONObject okJson = JarvisBridge.buildMetaAiImageTestPayload(
            "req_2",
            JarvisBridge.ACTION_RUN_META_AI_IMAGE_TEST,
            confirmed
        );
        assertTrue(okJson.getBoolean("ok"));
        assertEquals("COMPLETED", okJson.getString("status"));
        assertTrue(okJson.getBoolean("appOpened"));
        assertTrue(okJson.getBoolean("promptEntered"));
        assertTrue(okJson.getBoolean("sendClicked"));
        assertTrue(okJson.getBoolean("uiConfirmed"));
        assertEquals("generation_in_progress", okJson.getString("confirmationSignal"));
    }

    @Test
    public void buildGradlePreservesOriginalApplicationIdWithoutDiagnosticSuffix() throws Exception {
        java.io.File gradleFile = new java.io.File("app/build.gradle");
        if (!gradleFile.exists()) {
            gradleFile = new java.io.File("build.gradle");
        }
        assertTrue("app/build.gradle must exist", gradleFile.exists());
        String gradle = new String(
            java.nio.file.Files.readAllBytes(gradleFile.toPath()),
            java.nio.charset.StandardCharsets.UTF_8
        );
        assertTrue(gradle.contains("namespace 'com.jarvis.ai'"));
        assertTrue(gradle.contains("applicationId 'com.jarvis.ai'"));
        assertFalse(gradle.contains("applicationIdSuffix"));
        assertFalse(gradle.contains("com.jarvis.ai.diagnostic"));
    }
}
