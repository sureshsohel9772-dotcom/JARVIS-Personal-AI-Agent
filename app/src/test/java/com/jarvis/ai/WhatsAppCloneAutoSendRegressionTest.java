package com.jarvis.ai;

import static org.junit.Assert.*;

import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WhatsAppCloneAutoSendRegressionTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void autoModePersistsAndResumeInvokesAutoLauncherInsteadOfManualFallback() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "scene113_auto_resume";
        assertTrue(repo.saveProject(
            projectId,
            "Scene 113 Test",
            "Original Hindi voice-over script",
            "voice.mp3",
            "audio/mpeg",
            "voice-bytes".getBytes(StandardCharsets.UTF_8)
        ).ok);

        JSONArray prompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 133; i++) {
            prompts.put("Create a clean Sample 4 Hindi infographic illustration for scene " + i + " with warm icons.");
            if (i <= 112) {
                File f = repo.saveArtifactFromStream(
                    projectId,
                    "images",
                    "scene_" + i + ".png",
                    new ByteArrayInputStream(("img-" + i).getBytes(StandardCharsets.UTF_8))
                );
                images.put(new JSONObject()
                    .put("sceneNumber", i)
                    .put("filePath", f.getAbsolutePath())
                    .put("sha256", ProjectRepository.computeSha256Hex(f)));
            }
        }
        assertTrue(repo.saveWorkflowArtifacts(projectId, new JSONObject()
            .put("chatgptImagePrompts", prompts)
            .put("generatedImages", images)
            .put("metaAiNextPromptIndex", 112)
            .put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE)
            .put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO)
            .put("whatsappCloneAutoConfirmedOfficialChat", true)));

        ArtifactVerifier verifier = new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override
            public ArtifactVerifier.ImageProbeResult inspectImage(File file) {
                return new ArtifactVerifier.ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            @Override
            public ArtifactVerifier.VideoProbeResult inspectVideo(File file) {
                return new ArtifactVerifier.VideoProbeResult(false, false, false, 0, 0, 0, "", "unused");
            }
        });

        JSONObject stored = repo.loadWorkflowArtifacts(projectId);
        assertTrue(MetaAiSourcePolicy.isClone(stored));
        assertTrue(MetaAiSourcePolicy.isCloneAuto(stored));
        assertFalse(MetaAiSourcePolicy.isCloneManual(stored));

        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), verifier);
        AtomicInteger launchCalls = new AtomicInteger();
        AtomicInteger capturedScene = new AtomicInteger();
        AtomicReference<String> capturedPrompt = new AtomicReference<>("");
        automation.setCloneAutoLauncher((pid, scene, prompt) -> {
            launchCalls.incrementAndGet();
            capturedScene.set(scene);
            capturedPrompt.set(prompt);
            return new MetaAiStepAutomation.CloneAutoLaunchResult(
                true,
                WhatsAppCloneSceneAssist.STAGE_SEND_GESTURE_COMPLETED,
                "SEND_ATTEMPTED",
                "",
                "Gesture completed on green circular Send button.",
                "[912,2048][1048,2184]",
                "VISUAL_GESTURE",
                "GESTURE_COMPLETED",
                "AUTO_MODE_ACTIVE > META_CHAT_VERIFIED > PROMPT_VERIFIED > SEND_DETECTION_STARTED > SEND_VISUAL_FOUND > SEND_BOUNDS_VERIFIED > SEND_CLICK_ATTEMPTED > SEND_GESTURE_COMPLETED"
            );
        });

        AtomicReference<LiveDiagnostics> lastDiag = new AtomicReference<>();
        StepOutcome autoOutcome = automation.execute(projectId, 1, lastDiag::set);
        assertEquals(1, launchCalls.get());
        assertEquals(113, capturedScene.get());
        assertEquals(prompts.getString(112), capturedPrompt.get());
        assertEquals(StepOutcome.Type.WAITING_USER, autoOutcome.type);
        assertEquals(MetaAiSourcePolicy.CLONE_AUTO_WAIT_REASON, autoOutcome.waitingReason);
        assertNotEquals(MetaAiSourcePolicy.CLONE_WAIT_REASON, autoOutcome.waitingReason);
        assertTrue(autoOutcome.detail.contains(WhatsAppCloneSceneAssist.STAGE_SEND_GESTURE_COMPLETED));
        assertNotNull(lastDiag.get());
        assertEquals("whatsapp_clone_auto", lastDiag.get().expectedTargetApp);
        assertEquals(113, lastDiag.get().currentScene);
        assertEquals(112, lastDiag.get().verifiedImageCount);
        assertEquals(WhatsAppCloneSceneAssist.STAGE_SEND_GESTURE_COMPLETED, lastDiag.get().currentAction);
        assertEquals("[912,2048][1048,2184]", lastDiag.get().selectionEvidence);
        assertEquals("VISUAL_GESTURE/GESTURE_COMPLETED", lastDiag.get().clickResult);
        assertEquals(112, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());

        // Failure reason must propagate verbatim instead of being masked as WHATSAPP_CLONE_IMAGE_REQUIRED.
        automation.setCloneAutoLauncher((pid, scene, prompt) -> new MetaAiStepAutomation.CloneAutoLaunchResult(
            false,
            WhatsAppCloneSceneAssist.STAGE_SEND_DETECTION_STARTED,
            "SEND_NOT_FOUND",
            "SEND_BUTTON_NOT_DETECTED",
            "Neither accessibility Send node nor green circle visual icon matched.",
            "",
            "",
            "",
            "AUTO_MODE_ACTIVE > META_CHAT_VERIFIED > PROMPT_VERIFIED > SEND_DETECTION_STARTED"
        ));
        StepOutcome failedAuto = automation.execute(projectId, 2, lastDiag::set);
        assertEquals("SEND_BUTTON_NOT_DETECTED", failedAuto.waitingReason);
        assertNotEquals(MetaAiSourcePolicy.CLONE_WAIT_REASON, failedAuto.waitingReason);

        // Explicit MANUAL mode must still preserve the legacy manual handoff path.
        assertTrue(repo.updateWorkflowArtifacts(projectId, a -> {
            try {
                a.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_MANUAL);
                a.remove("whatsappCloneAutoConfirmedOfficialChat");
            } catch (Exception ignored) {}
        }));
        JSONObject manualArtifacts = repo.loadWorkflowArtifacts(projectId);
        assertTrue(MetaAiSourcePolicy.isCloneManual(manualArtifacts));
        assertFalse(MetaAiSourcePolicy.isCloneAuto(manualArtifacts));

        AtomicInteger manualLaunchCalls = new AtomicInteger();
        automation.setCloneAutoLauncher((pid, scene, prompt) -> {
            manualLaunchCalls.incrementAndGet();
            return null;
        });
        StepOutcome manualOutcome = automation.execute(projectId, 0, lastDiag::set);
        assertEquals(0, manualLaunchCalls.get());
        assertEquals(MetaAiSourcePolicy.CLONE_WAIT_REASON, manualOutcome.waitingReason);
        assertEquals("whatsapp_clone_manual", lastDiag.get().expectedTargetApp);
    }

    @Test
    public void expandedMultilineComposerAndHiddenKeyboardSendBoundsValidation() {
        // 1080x2400 Moto G96-class screen with keyboard dismissed and tall multiline composer.
        // Composer expanded from y=1050 to y=2180, green Send button bottom-right at [912,2048][1048,2184].
        assertTrue(WhatsAppCloneSceneAssist.isSafeSendBounds(
            912, 2048, 1048, 2184,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
        // Classic single-line composer still valid.
        assertTrue(WhatsAppCloneSceneAssist.isSafeSendBounds(
            920, 2060, 1052, 2192,
            50, 2070, 900, 2180,
            0, 0, 1080, 2400
        ));
        // Reject left-side attach/emoji buttons, center buttons, tiny noise, oversized containers, off-screen bounds.
        assertFalse(WhatsAppCloneSceneAssist.isSafeSendBounds(
            40, 2048, 160, 2168,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
        assertFalse(WhatsAppCloneSceneAssist.isSafeSendBounds(
            480, 2048, 600, 2168,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
        assertFalse(WhatsAppCloneSceneAssist.isSafeSendBounds(
            980, 2080, 995, 2095,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
        assertFalse(WhatsAppCloneSceneAssist.isSafeSendBounds(
            600, 1800, 1060, 2260,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
        assertFalse(WhatsAppCloneSceneAssist.isSafeSendBounds(
            920, 400, 1052, 532,
            48, 1050, 896, 2180,
            0, 0, 1080, 2400
        ));
    }

    @Test
    public void cloneSendNodeRecognizerSupportsCloneIdsAndHindiWhileRejectingUnsafeControls() {
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/send", "Send"));
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/send_container", ""));
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp.w4b:id/send_button", "Send message"));
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp.clone:id/action_send", "भेजें"));
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode("", "भेजें"));
        assertTrue(WhatsAppCloneSceneAssist.isCloneSendNode(null, "Send"));

        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/send", "Forward"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/voice_note_btn", "Voice message"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/mic_button", "Hold to record"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/input_attach_button", "Attach"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/camera_btn", "Camera"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/emoji_picker_btn", "Emoji"));
        assertFalse(WhatsAppCloneSceneAssist.isCloneSendNode("com.whatsapp:id/send", "Cancel"));
    }

    @Test
    public void visualDetectorFindsWhatsAppGreenSendCircleAndRejectsPlainSolidCircle() {
        // Test both WhatsApp #00A884 and bright #25D366 variants.
        int[] greens = { 0xFF00A884, 0xFF25D366 };
        for (int green : greens) {
            ChatGptSendIconDetector.Pixels withArrow = (x, y) ->
                renderWhatsAppSendCanvas(x, y, 1080, 2400, 980, 2116, 60, green, true, 0xFFFFFFFF);
            ChatGptSendIconDetector.Bounds b = ChatGptSendIconDetector.findWhatsAppMetaSend(
                withArrow, 1080, 2400, 820, 1980, 1080, 2260);
            assertNotNull("Expected detection for green 0x" + Integer.toHexString(green), b);
            assertTrue(b.left >= 910 && b.right <= 1050);
            assertTrue(b.top >= 2046 && b.bottom <= 2186);

            // Solid green circle without white arrow must be rejected.
            ChatGptSendIconDetector.Pixels plainCircle = (x, y) ->
                renderWhatsAppSendCanvas(x, y, 1080, 2400, 980, 2116, 60, green, false, 0xFFFFFFFF);
            assertNull(ChatGptSendIconDetector.findWhatsAppMetaSend(
                plainCircle, 1080, 2400, 820, 1980, 1080, 2260));
        }

        // Slightly dimmed off-white arrow (e.g., #DCDCDC) must still match.
        ChatGptSendIconDetector.Pixels offWhiteArrow = (x, y) ->
            renderWhatsAppSendCanvas(x, y, 1080, 2400, 980, 2116, 60, 0xFF00A884, true, 0xFFDCDCDC);
        assertNotNull(ChatGptSendIconDetector.findWhatsAppMetaSend(
            offWhiteArrow, 1080, 2400, 820, 1980, 1080, 2260));
    }

    @Test
    public void autoSendAllowsExactPrefilledDraftOnceAndPreventsDuplicatesOrUnverifiedChats() {
        // Exact prefilled Scene 113 prompt in verified Meta AI chat, never attempted before -> ALLOW.
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, true));
        // Already attempted for this scene -> STRICTLY BLOCK duplicate send.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, false));
        // Already visible in outgoing chat bubbles -> STRICTLY BLOCK duplicate send.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, true, true));
        // Personal/unverified chat (badge=false) -> STRICTLY BLOCK.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            true, true, false, true, true, false, false, true));
        // Quota exhausted -> STRICTLY BLOCK.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            true, true, true, true, true, true, false, true));
        // Non-matching draft text -> STRICTLY BLOCK.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, false, true, false, true, false, false, true));
        // No Send control/visual icon available -> STRICTLY BLOCK.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, false, false, false, true));
    }

    @Test
    public void submittedPromptMatchesMultilineAndTruncatedBubblesAndProbeSupportsAndroid16Variants() {
        String longPrompt = "Create a clean 16:9 white-background Sample 4 infographic illustration in Hindi showing a calm person comparing two financial choices with clear arrows, soft pastel icons, balanced negative space, crisp outlines, and zero clutter for Scene 113.";
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(
            longPrompt,
            longPrompt.replace(" arrows, ", " arrows,\n")
        ));
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(
            longPrompt,
            longPrompt.substring(0, 165) + "... Read more"
        ));
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(
            longPrompt,
            longPrompt.substring(0, 165) + "… और पढ़ें"
        ));
        assertFalse(WhatsAppCloneSceneAssist.isSubmittedPrompt(
            longPrompt,
            "Short unrelated text... Read more"
        ));

        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI, verified account"));
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI • verified"));
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI verified"));
        assertTrue(WhatsAppCloneAccessProbe.isVerifiedLabel("Verified account"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Ask Meta AI"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Rahul Sharma"));
        assertFalse(WhatsAppCloneAccessProbe.isVerifiedLabel("Not verified"));
    }

    private static int renderWhatsAppSendCanvas(
        int x, int y, int width, int height,
        int cx, int cy, int r, int green, boolean drawArrow, int arrowColor
    ) {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0xFFECE5DD;
        int dx = x - cx;
        int dy = y - cy;
        if (dx * dx + dy * dy <= r * r) {
            if (drawArrow) {
                // Draw a clear white paper-plane triangle pointing right covering center + left wings + right tip.
                boolean wingBand = (x >= cx - 20 && x <= cx + 24 && Math.abs(dy) <= (24 - (x - (cx - 20)) / 2));
                if (wingBand && !(x < cx - 6 && Math.abs(dy) < 4)) {
                    return arrowColor;
                }
            }
            return green;
        }
        return 0xFFECE5DD;
    }

    private static final class NoOpDriver implements AutomationDriver {
        @Override public boolean isAccessibilityRegistered() { return false; }
        @Override public boolean isAccessibilityConnected() { return false; }
        @Override public boolean launchApp(String targetAlias) { return false; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) { return ""; }
        @Override public ActionOutcome waitForForeground(String t, long ms) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome inspectScreen(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome setText(String v, String c, String tx, String in, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome click(String v, String c, String tx, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome goBack(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("NA", "", ""); }
    }
}
