package com.jarvis.ai;

import static org.junit.Assert.*;

import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.WhatsAppCloneChatNavigator.NodeSnapshot;
import com.jarvis.ai.WhatsAppCloneChatNavigator.RowCandidate;
import com.jarvis.ai.WhatsAppCloneChatNavigator.RowMatchResult;
import com.jarvis.ai.WhatsAppCloneChatNavigator.ScreenKind;
import com.jarvis.ai.WhatsAppCloneChatNavigator.ViewerControlPlan;
import com.jarvis.ai.WhatsAppCloneChatNavigator.ViewerControlStrategy;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1545 regression suite verifying the real Moto G96 5G (Android 16) WhatsApp Clone UI flow:
 * - Chats screen detection
 * - Exact Meta AI conversation row selection (never blindly clicking row 0 or personal chats)
 * - Empty-history Meta AI welcome screen (suggested messages + Message composer)
 * - Message composer detection & keyboard-open green Send arrow verification
 * - Viewer hierarchy inspection prior to choosing Download/Save controls
 * - Post-launch dispatch (WHATSAPP_CLONE_AUTO_ACTIVE must not become terminal after foreground verify)
 * - Scene 55/132 preservation & automatic next-scene continuation to Sample 4
 */
public class WhatsAppCloneV1545ChatsNavigationTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void detectsWhatsAppChatsScreenAndSelectsOnlyVerifiedMetaAiRow() {
        List<NodeSnapshot> chatsNodes = Arrays.asList(
            node("com.whatsapp:id/toolbar_title", "TextView", "WhatsApp", "", false, false, false, 48, 120, 420, 210),
            node("com.whatsapp:id/conversations_row_contact_name", "TextView", "Mom", "", true, false, false, 200, 400, 900, 520),
            node("com.whatsapp:id/conversations_row_contact_name", "TextView", "Meta AI", "Meta AI, verified account", true, false, false, 200, 620, 900, 740),
            node("com.whatsapp:id/tab_chats", "FrameLayout", "Chats", "Chats", true, false, true, 0, 2220, 270, 2380)
        );
        assertEquals(ScreenKind.CHATS_LIST, WhatsAppCloneChatNavigator.detectScreenKind(chatsNodes, 1080, 2400));

        // Must skip personal chat at index 0, search bar, group, and unverified lookalikes!
        List<RowCandidate> rows = Arrays.asList(
            new RowCandidate(0, "Mom", "Mom", "com.whatsapp:id/contact_row_container", false, true, 0, 380, 1080, 560),
            new RowCandidate(1, "Ask Meta AI or Search", "Ask Meta AI or Search", "com.whatsapp:id/search_bar", true, true, 40, 220, 1040, 340),
            new RowCandidate(2, "Meta AI", "Meta AI group chat", "com.whatsapp:id/contact_row_container", false, true, 0, 570, 1080, 750),
            new RowCandidate(3, "Meta AI", "Meta AI, verified account", "com.whatsapp:id/contact_row_container", true, true, 0, 760, 1080, 940)
        );
        RowMatchResult match = WhatsAppCloneChatNavigator.findMetaAiConversationRow(rows);
        assertTrue(match.found);
        assertFalse(match.ambiguous);
        assertEquals(3, match.row.listIndex);
        assertEquals("[0,760][1080,940]", match.row.boundsString());

        // Ambiguous duplicate verified rows must be refused cleanly.
        List<RowCandidate> dupRows = Arrays.asList(
            new RowCandidate(0, "Meta AI", "Meta AI, verified account", "com.whatsapp:id/contact_row_container", true, true, 0, 400, 1080, 580),
            new RowCandidate(1, "Meta AI", "Meta AI, verified account", "com.whatsapp:id/contact_row_container", true, true, 0, 600, 1080, 780)
        );
        RowMatchResult dupMatch = WhatsAppCloneChatNavigator.findMetaAiConversationRow(dupRows);
        assertFalse(dupMatch.found);
        assertTrue(dupMatch.ambiguous);
        assertEquals(WhatsAppCloneChatNavigator.REASON_AMBIGUOUS_META_AI_ROW, dupMatch.reason);

        // No Meta AI row present -> must NOT fall back to index 0 ("Rahul").
        RowMatchResult noneMatch = WhatsAppCloneChatNavigator.findMetaAiConversationRow(Collections.singletonList(
            new RowCandidate(0, "Rahul", "Rahul", "com.whatsapp:id/contact_row_container", false, true, 0, 400, 1080, 580)
        ));
        assertFalse(noneMatch.found);
        assertEquals(WhatsAppCloneChatNavigator.REASON_META_AI_ROW_NOT_FOUND, noneMatch.reason);
    }

    @Test
    public void recognizesEmptyHistoryMetaAiWelcomeScreenAndActiveHistoryChat() {
        // Fresh empty-history Meta AI welcome screen with suggestions + Message composer -> VALID!
        List<NodeSnapshot> welcomeNodes = Arrays.asList(
            node("com.whatsapp:id/conversation_contact_name", "TextView", "Meta AI", "Meta AI, verified account", false, false, false, 160, 110, 520, 190),
            node("", "TextView", "Ask me anything", "", false, false, false, 140, 760, 940, 860),
            node("", "Button", "Imagine a peaceful mountain lake", "", true, false, false, 100, 1040, 980, 1160),
            node("com.whatsapp:id/entry", "EditText", "", "Message", true, true, false, 48, 2070, 896, 2190)
        );
        assertEquals(ScreenKind.META_AI_WELCOME, WhatsAppCloneChatNavigator.detectScreenKind(welcomeNodes, 1080, 2400));

        // Active conversation with message bubbles & composer -> META_AI_CHAT!
        List<NodeSnapshot> historyNodes = Arrays.asList(
            node("com.whatsapp:id/conversation_contact_name", "TextView", "Meta AI", "Meta AI, verified", false, false, false, 160, 110, 520, 190),
            node("com.whatsapp:id/message_text", "TextView", "Create a clean infographic", "", false, false, false, 120, 500, 980, 720),
            node("com.whatsapp:id/conversation_row_image", "ImageView", "", "Image", true, false, false, 80, 760, 960, 1260),
            node("com.whatsapp:id/entry", "EditText", "", "Message", true, true, false, 48, 2070, 896, 2190)
        );
        assertEquals(ScreenKind.META_AI_CHAT, WhatsAppCloneChatNavigator.detectScreenKind(historyNodes, 1080, 2400));
    }

    @Test
    public void detectsKeyboardOpenComposerAndGreenSendArrowOnMotoG96() {
        // Keyboard open on 1080x2400 pushes composer up around y=1280..1460 with green Send beside it.
        WhatsAppComposerVerifier.ComposerCandidate searchBox = WhatsAppComposerVerifier.scoreCandidate(
            0, "android.widget.EditText", "com.whatsapp:id/search_input", "", "Search", true,
            true, true, true, false, false, 40, 180, 1040, 290, 1, "LinearLayout", "com.whatsapp:id/search_bar", 0,
            0, 0, 1080, 2400, "Create a warm Sample 4 infographic for Scene 55."
        );
        WhatsAppComposerVerifier.ComposerCandidate composerKeyboardOpen = WhatsAppComposerVerifier.scoreCandidate(
            1, "android.widget.EditText", "com.whatsapp:id/entry",
            "Create a warm Sample 4 infographic for Scene 55.", "Message", false,
            true, true, true, true, false, 48, 1280, 896, 1460, 1, "FrameLayout", "com.whatsapp:id/input_layout", 0,
            0, 0, 1080, 2400, "Create a warm Sample 4 infographic for Scene 55."
        );
        WhatsAppComposerVerifier.ComposerCandidate selected = WhatsAppComposerVerifier.selectBestComposer(
            Arrays.asList(searchBox, composerKeyboardOpen));
        assertNotNull(selected);
        assertEquals(1, selected.index);
        assertTrue(searchBox.rejected);

        // Green circular Send arrow directly beside the keyboard-open composer -> VALID!
        assertTrue(WhatsAppCloneChatNavigator.isSafeKeyboardOpenComposerAndSend(
            916, 1320, 1048, 1452,
            48, 1280, 896, 1460,
            0, 0, 1080, 2400
        ));
        // Wrong position (top toolbar or left side) -> REJECTED!
        assertFalse(WhatsAppCloneChatNavigator.isSafeKeyboardOpenComposerAndSend(
            916, 110, 1048, 242,
            48, 1280, 896, 1460,
            0, 0, 1080, 2400
        ));
        assertFalse(WhatsAppCloneChatNavigator.isSafeKeyboardOpenComposerAndSend(
            48, 1320, 180, 1452,
            48, 1280, 896, 1460,
            0, 0, 1080, 2400
        ));
    }

    @Test
    public void inspectsViewerHierarchyBeforeChoosingSaveOrFallbackControls() {
        // Case 1: Direct Download icon in viewer header.
        List<NodeSnapshot> directViewer = Arrays.asList(
            node("com.whatsapp:id/back", "ImageButton", "", "Navigate up", true, false, false, 12, 96, 132, 216),
            node("com.whatsapp:id/download", "ImageButton", "", "Download", true, false, false, 816, 96, 936, 216),
            node("com.whatsapp:id/menu_more", "ImageButton", "", "More options", true, false, false, 948, 96, 1068, 216)
        );
        assertEquals(ScreenKind.IMAGE_VIEWER, WhatsAppCloneChatNavigator.detectScreenKind(directViewer, 1080, 2400));
        ViewerControlPlan directPlan = WhatsAppCloneChatNavigator.inspectViewerHierarchy(directViewer, 1080, 2400);
        assertEquals(ViewerControlStrategy.DIRECT_DOWNLOAD_NODE, directPlan.strategy);
        assertTrue(directPlan.hasDirectDownload);
        assertTrue(directPlan.hasOverflowMenu);

        // Case 2: Overflow menu open exposing Save option.
        List<NodeSnapshot> overflowOpen = Arrays.asList(
            node("com.whatsapp:id/back", "ImageButton", "", "Navigate up", true, false, false, 12, 96, 132, 216),
            node("", "TextView", "Save", "", true, false, false, 620, 240, 1040, 360),
            node("", "TextView", "Share", "", true, false, false, 620, 370, 1040, 490)
        );
        ViewerControlPlan savePlan = WhatsAppCloneChatNavigator.inspectViewerHierarchy(overflowOpen, 1080, 2400);
        assertEquals(ViewerControlStrategy.OVERFLOW_SAVE_NODE, savePlan.strategy);
        assertTrue(savePlan.hasOverflowSave);

        // Case 3: Unlabeled viewer -> safe visual fallback.
        List<NodeSnapshot> unlabeled = Collections.singletonList(
            node("com.whatsapp:id/photo_view", "ImageView", "", "", false, false, false, 0, 0, 1080, 2400)
        );
        ViewerControlPlan fallbackPlan = WhatsAppCloneChatNavigator.inspectViewerHierarchy(unlabeled, 1080, 2400);
        assertEquals(ViewerControlStrategy.VISUAL_FALLBACK, fallbackPlan.strategy);
    }

    @Test
    public void foregroundVerificationTriggersChatDiscoveryInsteadOfTerminalCloneAutoActive() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "v1545_post_launch_dispatch";
        seedProject(repo, projectId, 132, 54);
        ArtifactVerifier verifier = alwaysValidVerifier();

        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), verifier);
        automation.setCloneAutoLauncher((pid, scene, prompt) -> new MetaAiStepAutomation.CloneAutoLaunchResult(
            true,
            WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED,
            "DISCOVERING_CHAT",
            "",
            "WhatsApp Clone foreground verified; discovering Chats screen.",
            "", "", "",
            WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED,
            "com.whatsapp",
            "com.whatsapp",
            1,
            54,
            false,
            false,
            false,
            true,
            true,
            WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED
        ));

        AtomicReference<LiveDiagnostics> diagRef = new AtomicReference<>();
        StepOutcome out = automation.execute(projectId, 1, diagRef::set);
        assertEquals(StepOutcome.Type.WAITING_USER, out.type);
        // Must NOT settle on terminal WHATSAPP_CLONE_AUTO_ACTIVE immediately after launch!
        assertEquals(WhatsAppCloneChatNavigator.REASON_CHAT_DISCOVERY_PENDING, out.waitingReason);
        assertNotEquals(MetaAiSourcePolicy.CLONE_AUTO_WAIT_REASON, out.waitingReason);
        assertEquals(55, diagRef.get().currentScene);
        assertEquals(54, diagRef.get().verifiedImageCount);
        assertEquals(54, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void verifiesScene55PreservationAll7V1545EventsVersion1545AndCiGate() throws Exception {
        List<String> v1545Events = Arrays.asList(
            WhatsAppCloneChatNavigator.EVENT_CHATS_SCREEN_DETECTED,
            WhatsAppCloneChatNavigator.EVENT_META_AI_ROW_FOUND,
            WhatsAppCloneChatNavigator.EVENT_META_AI_ROW_CLICKED,
            WhatsAppCloneChatNavigator.EVENT_WELCOME_SCREEN_VERIFIED,
            WhatsAppCloneChatNavigator.EVENT_COMPOSER_CLICKED,
            WhatsAppCloneChatNavigator.EVENT_PROMPT_INSERTED,
            WhatsAppCloneChatNavigator.EVENT_VIEWER_HIERARCHY_INSPECTED
        );
        assertEquals(7, v1545Events.size());
        for (String ev : v1545Events) {
            assertNotNull(ev);
            assertFalse(ev.isEmpty());
        }

        // Complete Step 6 -> internal Sample 4 transition (no Google Flow).
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "v1545_complete_to_sample4";
        seedProject(repo, projectId, 132, 132);
        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), alwaysValidVerifier());
        AtomicReference<LiveDiagnostics> diagRef = new AtomicReference<>();
        StepOutcome completed = automation.execute(projectId, 0, diagRef::set);
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
        assertEquals(132, diagRef.get().verifiedImageCount);
        assertTrue(diagRef.get().nextAction.contains("Sample 4"));
        assertFalse(diagRef.get().nextAction.toLowerCase().contains("google flow"));

        assertEquals(1545, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1545", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        String yml = new String(Files.readAllBytes(Paths.get("../.github/workflows/android.yml")), StandardCharsets.UTF_8);
        assertTrue(yml.contains("WhatsAppCloneV1545ChatsNavigationTest"));
        assertTrue(yml.contains("1545"));

        String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1545')"));
    }

    private static NodeSnapshot node(
        String id, String cls, String text, String desc,
        boolean clickable, boolean editable, boolean selected,
        int l, int t, int r, int b
    ) {
        return new NodeSnapshot(id, cls, text, desc, clickable, editable, true, true, selected, l, t, r, b);
    }

    private static void seedProject(ProjectRepository repo, String projectId, int total, int verified) throws Exception {
        repo.saveProject(projectId, "V1545 Moto G96 Project",
            "Original Hindi voice-over script preserved.", "voice.mp3", "audio/mpeg",
            "voice-bytes-v1545".getBytes(StandardCharsets.UTF_8));
        JSONArray prompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= total; i++) {
            prompts.put("Create a clean Sample 4 text-free editorial infographic illustration for scene " + i + ".");
            if (i <= verified) {
                File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                    new ByteArrayInputStream(("v1545-scene-" + i).getBytes(StandardCharsets.UTF_8)));
                images.put(new JSONObject()
                    .put("sceneNumber", i)
                    .put("filePath", f.getAbsolutePath())
                    .put("sha256", ProjectRepository.computeSha256Hex(f)));
            }
        }
        assertTrue(repo.saveWorkflowArtifacts(projectId, new JSONObject()
            .put("chatgptImagePrompts", prompts)
            .put("generatedImages", images)
            .put("metaAiNextPromptIndex", verified)
            .put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE)
            .put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO)
            .put("whatsappCloneAutoConfirmedOfficialChat", true)));
    }

    private static ArtifactVerifier alwaysValidVerifier() {
        return new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override public ArtifactVerifier.ImageProbeResult inspectImage(File file) {
                return new ArtifactVerifier.ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            @Override public ArtifactVerifier.VideoProbeResult inspectVideo(File file) {
                return new ArtifactVerifier.VideoProbeResult(false, false, false, 0, 0, 0, "", "unused");
            }
        });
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
