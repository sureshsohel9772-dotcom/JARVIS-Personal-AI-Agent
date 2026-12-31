package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1552 regression tests for the confirmed Moto G96 5G (Android 16) post-save
 * continuation failure:
 *
 * Scene 56 verified (56/132) -> Current Scene 57/132 -> Scene Checkpoint IMAGE_VERIFIED
 * -> Current Action IMAGE_VIEWER_VERIFIED -> Workflow WAITING_USER
 * -> Waiting Reason IMAGE_RECOVERY_IN_PROGRESS.
 *
 * Verifies:
 * 1. Completed recovery stages never report as active recovery (eliminating stale IMAGE_RECOVERY_IN_PROGRESS).
 * 2. Stale recovery status is cleared strictly when file verification passed and saver is not running.
 * 3. Automatic viewer Back presses AT MOST ONCE and never when the Meta AI chat composer is visible.
 * 4. Next-scene continuation advances only after saved file verified + viewer closed + Meta AI chat/composer returned.
 * 5. Executor polling timeout is 180s and WhatsAppCloneSceneAssist has no fire-and-forget delegateSave bypass.
 * 6. Existing 56 verified images, 132 image/animation prompts, Scene 57 resume, V1550 strict gate, V1028, and hardened CI gate remain intact.
 */
public class WhatsAppCloneV1552AutoBackContinuationTest {

    private static final String VALID_SHA_56 =
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String VALID_SHA_57 =
        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    private static JSONObject buildProjectWith56VerifiedAndScene57Pending() throws Exception {
        JSONObject artifacts = new JSONObject();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 56; i++) {
            JSONObject img = new JSONObject();
            img.put("sceneNumber", i);
            img.put("filePath", "/storage/emulated/0/JARVIS/images/scene_" + i + ".jpg");
            img.put("sha256", VALID_SHA_56);
            images.put(img);
        }
        JSONArray imagePrompts = new JSONArray();
        JSONArray animationPrompts = new JSONArray();
        for (int i = 1; i <= 132; i++) {
            imagePrompts.put("Scene " + i + " cinematic landscape prompt with unique framing and lighting.");
            animationPrompts.put("Scene " + i + " slow cinematic dolly pan with subtle parallax.");
        }
        artifacts.put("generatedImages", images);
        artifacts.put("imagePrompts", imagePrompts);
        artifacts.put("animationPrompts", animationPrompts);
        artifacts.put("currentScene", 57);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_LAST_RECOVERY_STAGE, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_LAST_RECOVERY_ERROR, "");
        return artifacts;
    }

    private static File resolveProjectFile(String relativeFromRoot, String relativeFromApp) {
        File f = new File(relativeFromApp);
        if (f.exists()) return f;
        f = new File(relativeFromRoot);
        if (f.exists()) return f;
        return new File("../" + relativeFromRoot);
    }

    @Test
    public void completedStagesAreExcludedFromActiveRecoveryStages() {
        // Truly in-progress stages remain active.
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_TAP_ATTEMPTED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneSceneAssist.STAGE_IMAGE_GENERATING));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneSceneAssist.STAGE_SEND_SUBMISSION_VERIFIED));

        // Completed stages MUST NOT trigger stale IMAGE_RECOVERY_IN_PROGRESS.
        assertFalse(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED));
        assertFalse(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED));
        assertFalse(WhatsAppCloneImageRecovery.isActiveRecoveryStage("SCENE_COMPLETED"));
        assertFalse(WhatsAppCloneImageRecovery.isActiveRecoveryStage("ALL_IMAGES_VERIFIED"));
        assertFalse(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED));

        assertTrue(WhatsAppCloneImageRecovery.isCompletedRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED));
        assertTrue(WhatsAppCloneImageRecovery.isCompletedRecoveryStage(
            WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED));
        assertTrue(WhatsAppCloneImageRecovery.isCompletedRecoveryStage("SCENE_COMPLETED"));
        assertTrue(WhatsAppCloneImageRecovery.isCompletedRecoveryStage("ALL_IMAGES_VERIFIED"));
        assertTrue(WhatsAppCloneImageRecovery.isCompletedRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED));
        assertFalse(WhatsAppCloneImageRecovery.isCompletedRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED));
        assertFalse(WhatsAppCloneImageRecovery.isCompletedRecoveryStage(""));
    }

    @Test
    public void staleRecoveryStatusClearsOnlyWhenFileVerifiedAndSaverFinished() {
        // Real Moto G96 5G failure snapshot: currentScene=57, verified=56, fileVerified=true, lastStage=IMAGE_VIEWER_VERIFIED, saver done.
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.REASON_IMAGE_RECOVERY_IN_PROGRESS, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, "SCENE_COMPLETED", false));
        assertTrue(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            56, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, false));

        // MUST NOT clear while saver worker is still running.
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, true));

        // MUST NOT clear if previous scene file is NOT actually verified on disk.
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, false, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, false));

        // MUST NOT clear if verified count lags behind scene - 1.
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 55, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, false));

        // MUST NOT clear active prompt/search stages that genuinely belong to Scene 57.
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED, false));
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            57, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_TAP_ATTEMPTED, false));
        assertFalse(WhatsAppCloneImageRecovery.shouldClearStaleRecoveryStatus(
            0, 56, true, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, false));
    }

    @Test
    public void automaticBackFromViewerPressesAtMostOnceAndProtectsMetaAiChat() {
        assertEquals(1, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS);

        // Verified saved image still in fullscreen viewer -> press Back once.
        assertTrue(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            true, true, false, 0, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));

        // Second Back attempt MUST be blocked (never exit Meta AI chat or press Back repeatedly).
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            true, true, false, 1, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));

        // Never press Back when Meta AI chat composer is already visible.
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            true, true, true, 0, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            true, false, true, 0, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));

        // Never press Back before the current image file is saved and verified.
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            false, true, false, 0, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));

        // Never press Back if viewer is already closed.
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
            true, false, false, 0, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS));
    }

    @Test
    public void nextSceneContinuationRequiresVerifiedFileClosedViewerAndReturnedComposer() {
        // Scene 56 -> 57 -> 58 succeeds only when every precondition is verified.
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 56, true, true, true, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            57, 132, 57, true, true, true, false));

        // Viewer-only verification without saved file MUST NOT advance.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 56, false, true, true, false));

        // Verified count below saved scene MUST NOT advance.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 55, true, true, true, false));

        // Viewer still open MUST NOT advance.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 56, true, false, true, false));

        // Meta AI chat composer not verified after Back MUST NOT advance.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 56, true, true, false, false));

        // Cancelled batch MUST NOT advance.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            56, 132, 56, true, true, true, true));

        // Final scene (132/132) MUST stop cleanly instead of advancing to 133.
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(
            132, 132, 132, true, true, true, false));
    }

    @Test
    public void scene70ReturnedChatWithKeyboardRaisedComposerContinuesTo71() {
        // Moto G96 5G / Android 16: after viewer Back, the Message box is near y=1400
        // (above the old 65%-height cutoff of y=1560), but this is the genuine chat.
        WhatsAppCloneChatNavigator.NodeSnapshot meta = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/conversation_contact_name", "android.widget.TextView", "Meta AI", "",
            false, false, true, true, false, 250, 132, 444, 190);
        WhatsAppCloneChatNavigator.NodeSnapshot liftedMessage = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/entry", "android.widget.EditText", "Message", "",
            true, true, true, true, false, 140, 1342, 700, 1462);
        WhatsAppCloneChatNavigator.NodeSnapshot closedKeyboardMessage = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/entry", "android.widget.EditText", "Message", "",
            true, true, true, true, false, 140, 2147, 700, 2267);
        WhatsAppCloneChatNavigator.NodeSnapshot image = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/image_thumb", "android.widget.ImageView", "", "",
            true, false, true, true, false, 56, 1170, 1024, 1336);
        assertTrue(liftedMessage.top < 2400 * 0.65f);
        boolean returned = WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
            java.util.Arrays.asList(meta, image, liftedMessage), 1080, 2400, true);
        assertTrue(returned);
        assertTrue(WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
            java.util.Arrays.asList(meta, image, closedKeyboardMessage), 1080, 2400, true));
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(70, 132, 70, true, returned, returned, false));
        assertFalse(WhatsAppCloneImageRecovery.shouldContinueToNextScene(70, 132, 69, true, returned, returned, false));
        assertFalse(WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(true, true, returned, 0, 1));

        // A real fullscreen viewer has download controls but no Message composer.
        WhatsAppCloneChatNavigator.NodeSnapshot download = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/download", "android.widget.ImageButton", "", "Download",
            true, false, true, true, false, 880, 116, 980, 205);
        assertFalse(WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
            java.util.Arrays.asList(meta, download, image), 1080, 2400, true));
        // Conflicting/unverified header or a chats-list search box must never authorize continuation.
        assertFalse(WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
            java.util.Arrays.asList(meta, liftedMessage), 1080, 2400, false));
        WhatsAppCloneChatNavigator.NodeSnapshot search = new WhatsAppCloneChatNavigator.NodeSnapshot(
            "com.whatsapp:id/search", "android.widget.EditText", "Search", "Search",
            true, true, true, true, false, 120, 1342, 700, 1462);
        assertFalse(WhatsAppCloneChatNavigator.isReturnedMetaAiChat(
            java.util.Arrays.asList(meta, search), 1080, 2400, true));
    }

    @Test
    public void postSaveReturnConfirmationIsReadOnlyAndNeverRepeatsViewerBack() throws Exception {
        File svcFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java",
            "src/main/java/com/jarvis/ai/JarvisAccessibilityService.java");
        String svc = new String(Files.readAllBytes(svcFile.toPath()), StandardCharsets.UTF_8);
        int begin = svc.indexOf("boolean awaitReturnToMetaAiChat(");
        int end = svc.indexOf("private boolean isGenuineMetaAiChatWithComposerVisible()", begin);
        assertTrue(begin >= 0 && end > begin);
        String confirm = svc.substring(begin, end);
        assertTrue(confirm.contains("isCloneReturnChatVerified()"));
        assertTrue(confirm.contains("WhatsAppCloneChatNavigator.isReturnedMetaAiChat("));
        assertFalse(confirm.contains("visibleWhatsAppViewerCandidateWindow("));
        assertFalse(confirm.contains("GLOBAL_ACTION_BACK"));
        int returnStart = svc.indexOf("boolean returnFromCloneVerifiedViewer(");
        int returnEnd = svc.indexOf("boolean returnFromPreviousVerifiedViewerOnce(", returnStart);
        String returnMethod = svc.substring(returnStart, returnEnd);
        assertTrue(returnMethod.indexOf("if (isCloneReturnChatVerified()) return true;")
            < returnMethod.indexOf("performGlobalAction(GLOBAL_ACTION_BACK)"));
        File assistFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String assist = new String(Files.readAllBytes(assistFile.toPath()), StandardCharsets.UTF_8);
        int batchStart = assist.indexOf("private static void runBatch(");
        int batchEnd = assist.indexOf("private static void execute(", batchStart);
        assertTrue(batchStart >= 0 && batchEnd > batchStart);
        String batch = assist.substring(batchStart, batchEnd);
        assertEquals(1, batch.split("returnFromCloneVerifiedViewer\\(", -1).length - 1);
        assertTrue(batch.contains("service.awaitReturnToMetaAiChat(projectId, next.scene, 6500L)"));
        assertTrue(batch.contains("verifyPersistedSceneFileOnDisk(rt, projectId, scene)"));
    }

    @Test
    public void preservesExecutorObserverTimeoutAndRemovesFireAndForgetViewerSaveBypass() throws Exception {
        File execFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java",
            "src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java");
        String execSrc = new String(Files.readAllBytes(execFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Executor polling timeout must allow full recovery cycle (180s)",
            execSrc.contains("180000L"));
        assertTrue("Executor must break cleanly on RETURN_CHAT_NOT_VERIFIED",
            execSrc.contains("RETURN_CHAT_NOT_VERIFIED"));
        assertTrue("Executor must break cleanly on NEXT_SCENE_UNAVAILABLE",
            execSrc.contains("NEXT_SCENE_UNAVAILABLE"));

        File assistFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String assistSrc = new String(Files.readAllBytes(assistFile.toPath()), StandardCharsets.UTF_8);
        boolean hasDelegateSaveCall = false;
        for (String line : assistSrc.split("\n")) {
            String t = line.trim();
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("private static synchronized boolean delegateSave(")) {
                continue;
            }
            if (t.contains("delegateSave(")) {
                hasDelegateSaveCall = true;
                break;
            }
        }
        assertFalse("Stage 3 must never call fire-and-forget delegateSave(", hasDelegateSaveCall);
        assertTrue("Stage 3 must route open viewer through saveAndVerifyFromOpenViewer(",
            assistSrc.contains("saveAndVerifyFromOpenViewer("));
        assertTrue("Stage 1 must recover when resuming inside previous verified viewer",
            assistSrc.contains("returnFromPreviousVerifiedViewerOnce("));
        assertTrue("Batch loop must emit VIEWER_BACK_PRESSED event",
            assistSrc.contains("EVENT_VIEWER_BACK_PRESSED"));
        assertTrue("Batch loop must emit CHAT_RETURN_VERIFIED event",
            assistSrc.contains("EVENT_CHAT_RETURN_VERIFIED"));
    }

    @Test
    public void preserves56VerifiedImagesScene57ResumeV1550GateAndUpgradesToV1552() throws Exception {
        JSONObject artifacts = buildProjectWith56VerifiedAndScene57Pending();
        assertEquals(56, artifacts.getJSONArray("generatedImages").length());
        assertEquals(132, artifacts.getJSONArray("imagePrompts").length());
        assertEquals(132, artifacts.getJSONArray("animationPrompts").length());
        assertEquals(57, artifacts.getInt("currentScene"));
        assertTrue(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 56, true, 140_000L));
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 57, true, 140_000L));

        // V1550 strict gate: Scene 57 allowed (56 verified), Scene 58 strictly blocked.
        assertTrue(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(57, 56, true, true, false, false).allowed);
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(58, 56, true, true, false, false).allowed);
        assertTrue(WhatsAppCloneImageRecovery.isValidSha256Hex(VALID_SHA_57));

        // Version 1552 & rendering engine V1028 & hardened CI gate checks.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        File gradleFile = resolveProjectFile("app/build.gradle", "build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));

        File ymlFile = resolveProjectFile(".github/workflows/android.yml", "../.github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("1555"));
        assertTrue(yml.contains("WhatsAppCloneV1552AutoBackContinuationTest"));
        assertTrue(yml.contains("JARVIS_EXPECTED_DEBUG_SIGNER_SHA256"));
        assertTrue(yml.contains("RESTORED_KEY_SHA256"));
    }
    @Test
    public void continuousScenes81To84RenewObserverWithoutMaskingStall() {
        WhatsAppCloneImageRecovery.CloneObserverBudget budget =
            new WhatsAppCloneImageRecovery.CloneObserverBudget(0L, 180000L, 81);
        budget.observe(1000L, 81, 80, WhatsAppCloneSceneAssist.STAGE_SEND_SUBMISSION_VERIFIED);
        budget.observe(60000L, 82, 81, WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED);
        budget.observe(120000L, 83, 82, WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED);
        budget.observe(165706L, 84, 83, WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISSED);
        assertFalse("Old batch deadline must not interrupt Scene 84",
            budget.expired(182000L));
        budget.observe(200000L, 84, 83, WhatsAppCloneSceneAssist.STAGE_SEND_SUBMISSION_VERIFIED);
        budget.observe(250000L, 84, 83, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED);
        budget.observe(260000L, 84, 83, WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED);
        budget.observe(400000L, 84, 83, WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED);
        assertFalse(budget.expired(439999L));
        assertTrue("Repeated same-stage polling cannot keep a stalled worker alive indefinitely",
            budget.expired(440000L));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage(
            WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISSED));
        assertTrue(WhatsAppCloneImageRecovery.isActiveRecoveryStage("WAITING_FOR_CURRENT_PROMPT_ANCHOR"));
    }

    @Test
    public void cloneObserverUsesCurrentPendingSceneForCheckpointAndDoesNotReturnStaleNextScene() throws Exception {
        File file = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/MetaAiStepAutomation.java",
            "src/main/java/com/jarvis/ai/MetaAiStepAutomation.java");
        String src = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(src.contains("prompts.get(reportedScene - 1)"));
        assertTrue(src.contains("reportedScene, currentPromptHash, refreshedSummary.verifiedCount"));
        assertTrue(src.contains("boolean staleRecoveryCleared = !r.active &&"));
    }

}
