package com.jarvis.ai;

import static org.junit.Assert.*;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MetaAiScene113SendAndWhatsAppCloneTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void whatsappClone_metaAiChatVerified_personalChatRejected() {
        assertTrue(UiCheckHelper.isWhatsAppPackage("com.whatsapp"));
        assertTrue(UiCheckHelper.isWhatsAppPackage("com.whatsapp.w4b"));
        assertTrue(UiCheckHelper.isWhatsAppPackage("com.whatsapp.clone"));
        assertFalse(UiCheckHelper.isWhatsAppPackage("com.facebook.stella"));

        List<UiElementInfo> metaChat = Arrays.asList(
            new UiElementInfo("com.whatsapp:id/conversation_contact_name", "android.widget.TextView", "", "Meta AI", "", false, false, false, true, 160, 120, 500, 190),
            new UiElementInfo("com.whatsapp:id/entry", "android.widget.EditText", "", "", "Ask Meta AI or Search", true, true, false, true, 80, 1950, 860, 2090)
        );
        assertTrue(UiCheckHelper.isVerifiedMetaAiScreen("com.whatsapp", metaChat));
        assertTrue(UiCheckHelper.isVerifiedMetaAiScreen("com.whatsapp.w4b", metaChat));

        List<UiElementInfo> personalChat = Arrays.asList(
            new UiElementInfo("com.whatsapp:id/conversation_contact_name", "android.widget.TextView", "", "Rahul Sharma", "", false, false, false, true, 160, 120, 520, 190),
            new UiElementInfo("com.whatsapp:id/entry", "android.widget.EditText", "", "", "Message", true, true, false, true, 80, 1950, 860, 2090)
        );
        assertFalse(UiCheckHelper.isVerifiedMetaAiScreen("com.whatsapp", personalChat));
        assertFalse(UiCheckHelper.isVerifiedMetaAiScreen("com.whatsapp.w4b", personalChat));
    }

    @Test
    public void findEnabledSendButton_resolvesClickableParentAndWhatsAppId_rejectsMicAndDisabled() {
        UiElementInfo micBtn = new UiElementInfo(
            "com.whatsapp:id/voice_note_btn", "android.widget.ImageButton", "Voice message", "", "",
            true, false, false, true, 900, 1950, 1020, 2070);
        UiElementInfo attachBtn = new UiElementInfo(
            "com.whatsapp:id/input_attach_button", "android.widget.ImageButton", "Attach", "", "",
            true, false, false, true, 760, 1950, 860, 2070);
        UiElementInfo disabledSend = new UiElementInfo(
            "com.whatsapp:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, false, 900, 1950, 1020, 2070);
        assertNull(UiCheckHelper.findEnabledSendButton(Arrays.asList(micBtn, attachBtn, disabledSend)));

        // Non-clickable ImageView child inside clickable FrameLayout parent (common WhatsApp Clone / Meta AI layout).
        UiElementInfo clickableParent = new UiElementInfo(
            "com.whatsapp:id/send_container", "android.widget.FrameLayout", "", "", "",
            true, false, false, true, 900, 1940, 1050, 2090);
        UiElementInfo childIcon = new UiElementInfo(
            "com.whatsapp:id/send", "android.widget.ImageView", "Send", "", "",
            false, false, false, true, 920, 1960, 1030, 2070);
        UiElementInfo found = UiCheckHelper.findEnabledSendButton(Arrays.asList(micBtn, attachBtn, clickableParent, childIcon));
        assertNotNull(found);
        assertTrue(found.clickable);
        assertEquals(900, found.left);
        assertEquals(1050, found.right);

        // Hindi label supported too.
        UiElementInfo hindiSend = new UiElementInfo(
            "", "android.widget.Button", "भेजें", "", "",
            true, false, false, true, 900, 1940, 1040, 2080);
        assertNotNull(UiCheckHelper.findEnabledSendButton(Collections.singletonList(hindiSend)));
        assertTrue(UiCheckHelper.isMetaAiSendLabelMatch(hindiSend));
    }

    @Test
    public void findEnabledSendButtonForComposer_handlesHighDpiOutsideComposerRight() {
        UiElementInfo composer = new UiElementInfo(
            "com.whatsapp:id/entry", "android.widget.EditText", "", "Scene 113 detailed Hindi prompt...", "Ask Meta AI",
            true, true, false, true, 60, 1950, 820, 2110);
        // Unlabeled 190x190 green Send container sitting to the right of composer.right (outside old 160px cap).
        UiElementInfo sendParent = new UiElementInfo(
            "", "android.widget.FrameLayout", "", "", "",
            true, false, false, true, 860, 1935, 1050, 2125);
        UiElementInfo micIgnored = new UiElementInfo(
            "", "android.widget.ImageButton", "Voice note", "", "",
            true, false, false, true, 860, 1935, 1050, 2125);
        UiElementInfo found = UiCheckHelper.findEnabledSendButtonForComposer(
            Arrays.asList(composer, micIgnored, sendParent), composer);
        assertNotNull(found);
        assertEquals(860, found.left);
        assertEquals(1050, found.right);
    }

    @Test
    public void findWhatsAppMetaSend_detectsGreenCircleWithWhiteArrow_rejectsPlainCircle() {
        ChatGptSendIconDetector.Pixels withArrow = (x, y) -> {
            int dx = x - 970, dy = y - 2010;
            if (dx * dx + dy * dy > 48 * 48) return 0xffffffff;
            boolean inArrow = (dx >= -20 && dx <= 22 && Math.abs(dy) <= Math.max(2, (22 - dx) / 2))
                && !(dx < -4 && Math.abs(dy) <= 3);
            return inArrow ? 0xffffffff : 0xff25d366;
        };
        ChatGptSendIconDetector.Pixels plainCircle = (x, y) -> {
            int dx = x - 970, dy = y - 2010;
            return (dx * dx + dy * dy > 48 * 48) ? 0xffffffff : 0xff25d366;
        };
        ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findWhatsAppMetaSend(
            withArrow, 1080, 2400, 810, 1800, 1080, 2200);
        assertNotNull(hit);
        assertTrue(hit.left < 970 && hit.right > 970 && hit.top < 2010 && hit.bottom > 2010);
        assertNull(ChatGptSendIconDetector.findWhatsAppMetaSend(
            plainCircle, 1080, 2400, 810, 1800, 1080, 2200));
    }

    @Test
    public void mediaStore_acceptsWhatsAppWhenVerifiedTarget_rejectsOtherwise() {
        byte[] img = "meta-ai-whatsapp-img".getBytes(StandardCharsets.UTF_8);
        DiscoveredImage waRow = new DiscoveredImage(
            501L, null, "IMG-20261222-WA0011.jpg", "image/jpeg", img.length,
            1700000100L, 1700000100L, 0L, false, () -> new ByteArrayInputStream(img),
            "Pictures/WhatsApp Images/", 0L, 0L, 1280, 720, "external_primary", false,
            "com.whatsapp", "WhatsApp Images");

        assertFalse(MediaStoreImageScanner.isClearlyUnrelatedMedia(waRow, "com.whatsapp"));
        assertFalse(MediaStoreImageScanner.isClearlyUnrelatedMedia(waRow, "com.whatsapp.w4b"));
        assertTrue(MediaStoreImageScanner.isClearlyUnrelatedMedia(waRow, "com.facebook.stella"));
    }

    @Test
    public void scene113_adaptiveMode_resumesAtScene113_clicksSend_verifiesAndPreventsDuplicate() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.newFolder("projects"));
        String projectId = "proj-133-scenes";
        assertTrue(repo.saveProject(projectId, "133 Scene Video", "script", "voice.mp3", "audio/mpeg", new byte[]{1, 2, 3}).ok);

        ArtifactVerifier verifier = new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override public ArtifactVerifier.ImageProbeResult inspectImage(File f) {
                return new ArtifactVerifier.ImageProbeResult(true, 1280, 720, "image/png", "ok");
            }
            @Override public ArtifactVerifier.VideoProbeResult inspectVideo(File f) {
                return null;
            }
        });

        JSONArray prompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 133; i++) {
            prompts.put("Create a clean 16:9 Hindi explainer illustration for Scene " + i + " with bold crisp text and icons.");
            if (i <= 112) {
                File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                    new ByteArrayInputStream(("img-" + i).getBytes(StandardCharsets.UTF_8)));
                String sha = ProjectRepository.computeSha256Hex(f);
                images.put(new JSONObject()
                    .put("sceneNumber", i)
                    .put("relativePath", "artifacts/images/scene_" + i + ".png")
                    .put("sha256", sha)
                    .put("width", 1280).put("height", 720)
                    .put("mimeType", "image/png"));
            }
        }
        final String scene113Prompt = prompts.getString(112);
        assertTrue(repo.updateWorkflowArtifacts(projectId, a -> {
            a.put("sceneCount", 133);
            a.put("chatgptImagePrompts", prompts);
            a.put("generatedImages", images);
            a.put("metaAiNextPromptIndex", 112);
        }));

        final boolean[] promptTyped = {false};
        final boolean[] promptCleared = {false};
        final int[] sendClicks = {0};

        AutomationDriver driver = new FakeMetaDriver("com.whatsapp") {
            @Override public boolean supportsAdaptiveUiActions() { return true; }
            @Override public ActionOutcome inspectScreen(String targetAlias) {
                if (promptCleared[0]) {
                    return ActionOutcome.inspection("Generating...", "com.whatsapp", Arrays.asList(
                        new UiElementInfo("com.whatsapp:id/conversation_contact_name", "android.widget.TextView", "", "Meta AI", "", false, false, false, true, 160, 120, 500, 190),
                        new UiElementInfo("", "android.widget.TextView", "", scene113Prompt, "", false, false, false, true, 120, 1100, 960, 1500),
                        new UiElementInfo("com.whatsapp:id/entry", "android.widget.EditText", "", "", "Ask Meta AI", true, true, false, true, 80, 1950, 820, 2090),
                        new UiElementInfo("", "android.widget.TextView", "", "Creating image...", "", false, false, false, true, 120, 1550, 600, 1640)
                    ));
                }
                List<UiElementInfo> nodes = new ArrayList<>();
                nodes.add(new UiElementInfo("com.whatsapp:id/conversation_contact_name", "android.widget.TextView", "", "Meta AI", "", false, false, false, true, 160, 120, 500, 190));
                nodes.add(new UiElementInfo("com.whatsapp:id/entry", "android.widget.EditText", "",
                    promptTyped[0] ? scene113Prompt : "", "Ask Meta AI", true, true, false, true, 80, 1950, 820, 2090));
                if (promptTyped[0]) {
                    nodes.add(new UiElementInfo("com.whatsapp:id/send_container", "android.widget.FrameLayout", "", "", "", true, false, false, true, 870, 1935, 1030, 2095));
                    nodes.add(new UiElementInfo("com.whatsapp:id/send", "android.widget.ImageView", "Send", "", "", false, false, false, true, 890, 1955, 1010, 2075));
                }
                return ActionOutcome.inspection("ok", "com.whatsapp", nodes);
            }
            @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
                return inspectScreen(targetAlias);
            }
            @Override public ActionOutcome setText(String viewId, String contentDesc, String textHint, String text, String targetAlias) {
                assertEquals(scene113Prompt, text);
                promptTyped[0] = true;
                return ActionOutcome.success("typed", "com.whatsapp");
            }
            @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                sendClicks[0]++;
                // Simulate Android accessibility quirk: click actually dispatched and cleared composer,
                // even though performAction returned failure! JARVIS must verify & NOT send twice.
                promptCleared[0] = true;
                return ActionOutcome.error("ACTION_CLICK_FALSE", "Simulated false return after dispatch", "com.whatsapp");
            }
        };

        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() { return new MediaBaseline(System.currentTimeMillis(), Collections.emptySet()); }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) { return Collections.emptyList(); }
        };
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, null, scanner,
            new ImageArtifactImporter(null, repo, verifier), 100L, 100L, 100L, 0L);

        StepOutcome outcome = auto.execute(projectId);
        // Must have clicked Send EXACTLY once (never duplicated) and persisted Scene 113 as submitted!
        assertEquals(1, sendClicks[0]);
        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertEquals(112, saved.getInt("metaAiPendingPromptIndex"));
        assertEquals(scene113Prompt, saved.getString("metaAiPendingPromptText"));
        assertEquals(112, saved.getJSONArray("generatedImages").length());
        assertNotEquals("META_AI_SEND_BUTTON_NOT_FOUND", outcome.waitingReason);
        assertNotEquals("META_AI_SEND_CLICK_FAILED", outcome.waitingReason);
    }

    private abstract static class FakeMetaDriver implements AutomationDriver {
        private final String pkg;
        FakeMetaDriver(String pkg) { this.pkg = pkg; }
        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public String getVerifiedPackage(String targetAlias) { return pkg; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public void beginSession(String targetAlias) {}
        @Override public String getObservedForegroundPackage() { return pkg; }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.error("NO_TAP", "should not tap", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.error("NO_SCROLL", "no scroll", pkg);
        }
        @Override public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.error("NO_SWIPE", "no swipe", pkg);
        }
        @Override public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.error("NO_BACK", "no back", pkg);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.error("NO_CAPTURE", "no capture", pkg);
        }
        @Override public ActionOutcome findMetaAiVisualSend(String expectedPrompt) {
            return ActionOutcome.error("NONE", "none", pkg);
        }
    }
}
