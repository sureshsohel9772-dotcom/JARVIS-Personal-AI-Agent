package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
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
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * JARVIS V1538 permanent full-workflow regression protection suite for Meta AI:
 * Launch -> Composer detection -> Paste -> Exact prompt verification -> Send ->
 * Generation -> Download -> Image verification -> Next Scene.
 *
 * Covers:
 * - Native keyboard-open EMPTY composer (must NOT stop with META_AI_SEND_NOT_CONFIRMED)
 * - Keyboard-closed multi-scene completion without restarting completed Scene 1
 * - Delayed generation response recovery without duplicate Send
 * - Interrupted download recovery from persisted checkpoint without regenerating
 * - Unresolved SEND_ATTEMPTED recovery via outgoing bubble OR explicit Send node (no retyping)
 * - Duplicate prevention & wrong-draft refusal
 * - Pre-download wrong-scene verification guard
 * - Android 16 accessibility window recovery contract, version 1538, V1028 preservation, CI gate
 */
public class MetaAiV1538FullWorkflowRegressionTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void fullNativeWorkflowWithKeyboardOpenEmptyComposerCompletesAllRemainingScenes() throws Exception {
        String projectId = "v1538_ime_open_empty_composer";
        String p1 = "Scene 1 golden sunrise over calm river valley 16:9 infographic";
        String p2 = "Scene 2 emerald mountain forest path with morning light beams 16:9 infographic";
        String p3 = "Scene 3 peaceful stone lantern beside tranquil lotus pond 16:9 infographic";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1, p2, p3), 1);

        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        UiElementInfo emptyReply = new UiElementInfo(
            "reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1180, 920, 1340, false,
            null, false, false, "", null, false
        );
        UiElementInfo visualArrow = new UiElementInfo(
            "", "MetaAiVisualSend", "", "", "",
            true, false, false, true, 925, 1260, 1025, 1360
        );
        UiElementInfo generating = new UiElementInfo(
            "", "android.widget.TextView", "", "Generating image...", "",
            false, false, false, true, 80, 560, 720, 640
        );
        UiElementInfo replyClosed = new UiElementInfo(
            "reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 1040, 2140, false,
            null, false, false, "", null, false
        );
        UiElementInfo viewerDownload = new UiElementInfo(
            "dl", "android.widget.ImageButton", "Download image", "Download", "",
            true, false, false, true, 820, 110, 920, 210
        );
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("viewer_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 480, 1040, 1080),
            viewerDownload,
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );

        final boolean[] keyboard = new boolean[] { true };
        final int[] dismissCount = new int[] { 0 };
        final int[] sentCount = new int[] { 0 };
        final int[] viewerOpenCount = new int[] { 0 };
        final int[] delayPolls = new int[] { 0 };
        final String[] lastPasted = new String[] { "" };
        final boolean[] inViewer = new boolean[] { false };
        final int[] completedBeforeRun = new int[] { 1 };

        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override
            public boolean isKeyboardVisible() {
                return keyboard[0];
            }

            @Override
            public ActionOutcome dismissTargetKeyboard(String targetAlias) {
                dismissCount[0]++;
                keyboard[0] = false;
                return ActionOutcome.success("dismissed", pkg);
            }

            @Override
            public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
                setTextValues.add(inputText);
                lastPasted[0] = inputText;
                return ActionOutcome.success("pasted", pkg);
            }

            @Override
            public ActionOutcome findMetaAiVisualSend(String expectedPrompt) {
                assertTrue("Keyboard must remain open during Send detection", keyboard[0]);
                assertEquals(lastPasted[0], expectedPrompt);
                return ActionOutcome.inspection("verified arrow", pkg, Collections.singletonList(visualArrow));
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (y > 1200f && sentCount[0] < setTextValues.size()) {
                    // Send arrow tap at live verified center (975, 1310).
                    assertEquals(975f, x, 1f);
                    assertEquals(1310f, y, 1f);
                    sentCount[0]++;
                    delayPolls[0] = 0;
                    keyboard[0] = false;
                    return ActionOutcome.success("send_tapped", pkg);
                }
                // Card tap -> opens viewer.
                viewerOpenCount[0]++;
                inViewer[0] = true;
                return ActionOutcome.success("card_opened", pkg);
            }

            @Override
            public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                clickedLabels.add(!contentDesc.isEmpty() ? contentDesc : text);
                return ActionOutcome.success("clicked", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) {
                    return ActionOutcome.inspection("viewer", pkg, viewer);
                }
                int verifiedNow = verifiedImageCount(repo, projectId);
                if (verifiedNow > completedBeforeRun[0]) {
                    // Fresh scene ready: reset keyboard OPEN with EMPTY composer.
                    completedBeforeRun[0] = verifiedNow;
                    keyboard[0] = true;
                    lastPasted[0] = "";
                    return ActionOutcome.inspection("next_scene_empty_ime_open", pkg,
                        Collections.singletonList(emptyReply));
                }
                if (lastPasted[0].isEmpty()) {
                    return ActionOutcome.inspection("empty_ime_open", pkg,
                        Collections.singletonList(emptyReply));
                }
                if (sentCount[0] < setTextValues.size()) {
                    return ActionOutcome.inspection("draft_ready", pkg,
                        Collections.singletonList(privateDraft(lastPasted[0], 1180, 1340)));
                }
                // Simulate delayed generation response for 2 polls before card appears.
                if (delayPolls[0] < 2) {
                    delayPolls[0]++;
                    return ActionOutcome.inspection("delayed_gen", pkg,
                        Arrays.asList(nativeReadback(lastPasted[0], 160, 320, 1020, 520), generating, replyClosed));
                }
                UiElementInfo card = new UiElementInfo("card_" + sentCount[0], "android.widget.ImageView",
                    "Generated image", "", "", true, false, false, true, 40, 620, 1040, 1180);
                return ActionOutcome.inspection("ready_card", pkg,
                    Arrays.asList(nativeReadback(lastPasted[0], 160, 320, 1020, 520), card, replyClosed));
            }
        };

        AtomicInteger mediaId = new AtomicInteger(500);
        AtomicInteger sceneNum = new AtomicInteger(2);
        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                long sec = 2_300_000_000L + mediaId.get();
                return new MediaBaseline(sec * 1000L, Collections.singleton(101L));
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                int s = sceneNum.getAndIncrement();
                inViewer[0] = false;
                byte[] bytes = ("v1538-ime-open-scene-" + s).getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    mediaId.incrementAndGet(), null, "scene_" + s + ".png", "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };

        List<String> traces = new ArrayList<>();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer, 40L, 400L, 40L, 0L
        );

        StepOutcome outcome = null;
        for (int i = 0; i < 6; i++) {
            outcome = auto.execute(projectId, 0, d -> {
                if (d != null && d.diagnosticEventLog != null && !d.diagnosticEventLog.isEmpty()) {
                    traces.add(d.diagnosticEventLog);
                }
            });
            if (outcome.type != StepOutcome.Type.CONTINUE) break;
        }

        assertNotNull(outcome);
        assertEquals("Expected COMPLETED (got " + outcome.type + ": " + outcome.waitingReason + " / " + outcome.detail + ")",
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals("Must NOT restart Scene 1", Arrays.asList(p2, p3), driver.setTextValues);
        assertEquals("Must NOT dismiss keyboard before Send", 0, dismissCount[0]);
        assertEquals("Must send each remaining scene strictly once", 2, sentCount[0]);
        assertEquals("Must verify and download both remaining scenes", 2, viewerOpenCount[0]);
        assertEquals(3, verifiedImageCount(repo, projectId));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));

        String combinedTrace = String.join("\n", traces);
        for (String ev : new String[] {
            MetaAiStepAutomation.EVENT_META_AI_FOREGROUND_VERIFIED,
            MetaAiStepAutomation.EVENT_KEYBOARD_OPEN_DETECTED,
            MetaAiStepAutomation.EVENT_COMPOSER_FOUND,
            MetaAiStepAutomation.EVENT_EXACT_PROMPT_VERIFIED,
            MetaAiStepAutomation.EVENT_BLUE_SEND_BUTTON_FOUND,
            MetaAiStepAutomation.EVENT_SEND_BOUNDS_VERIFIED,
            MetaAiStepAutomation.EVENT_SEND_CLICK_ATTEMPTED,
            MetaAiStepAutomation.EVENT_SEND_GESTURE_COMPLETED,
            MetaAiStepAutomation.EVENT_SEND_SUBMISSION_VERIFIED,
            MetaAiStepAutomation.EVENT_IMAGE_GENERATING,
            MetaAiStepAutomation.EVENT_IMAGE_DOWNLOADED,
            MetaAiStepAutomation.EVENT_IMAGE_VERIFIED,
            MetaAiStepAutomation.EVENT_NEXT_SCENE_STARTED
        }) {
            assertTrue("Missing event " + ev + " in trace: " + combinedTrace, combinedTrace.contains(ev));
        }
    }

    @Test
    public void fullWorkflowKeyboardClosedCompletesCleanlyFromScene2ToScene3() throws Exception {
        String projectId = "v1538_keyboard_closed";
        String p1 = "Scene 1 calm ocean shoreline 16:9 infographic illustration";
        String p2 = "Scene 2 sunlit bamboo courtyard 16:9 infographic illustration";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1, p2), 1);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        UiElementInfo empty = new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 900, 2140);
        UiElementInfo explicitSend = new UiElementInfo("com.facebook.stella:id/send", "android.widget.ImageButton",
            "Send", "", "", true, false, false, true, 920, 2000, 1020, 2100);
        UiElementInfo card = new UiElementInfo("img", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 620, 1040, 1180);
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v", "android.widget.ImageView", "Generated image", "", "", true, false, false, true, 40, 480, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "", true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...", true, true, false, true, 40, 1900, 1000, 2060)
        );
        final boolean[] pasted = { false }, sent = { false }, inViewer = { false };
        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override public boolean isKeyboardVisible() { return false; }
            @Override public ActionOutcome setText(String v, String c, String t, String inputText, String target) {
                setTextValues.add(inputText); pasted[0] = true; return ActionOutcome.success("ok", pkg);
            }
            @Override public ActionOutcome click(String v, String c, String t, String target) {
                clickedLabels.add(!c.isEmpty() ? c : t);
                if ("Send".equalsIgnoreCase(c)) sent[0] = true;
                return ActionOutcome.success("ok", pkg);
            }
            @Override public ActionOutcome tapAt(float x, float y, String target) {
                super.tapAt(x, y, target); inViewer[0] = true; return ActionOutcome.success("tap", pkg);
            }
            @Override public ActionOutcome inspectScreen(String target) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (!pasted[0]) return ActionOutcome.inspection("empty", pkg, Collections.singletonList(empty));
                if (!sent[0]) return ActionOutcome.inspection("draft", pkg, Arrays.asList(privateDraft(p2, 1980, 2140), explicitSend));
                return ActionOutcome.inspection("ready", pkg, Arrays.asList(nativeReadback(p2, 160, 320, 1020, 520), card, empty));
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(601L, "scene2.png", "v1538-closed-scene-2".getBytes(StandardCharsets.UTF_8)),
            importer, 40L, 400L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(Collections.singletonList(p2), driver.setTextValues);
        assertEquals(2, verifiedImageCount(repo, projectId));
    }

    @Test
    public void unresolvedSendAttemptRecoversViaExplicitSendWhenKeyboardOpenAndVisualReturnsNull() throws Exception {
        String projectId = "v1538_unresolved_explicit_send";
        String p1 = "Scene 1 sunlit library desk 16:9 infographic";
        String p2 = "Scene 2 modern solar village panoramic illustration 16:9";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1, p2), 1);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("prompt", p2)));

        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        UiElementInfo explicitSend = new UiElementInfo("com.facebook.stella:id/send", "android.widget.ImageButton",
            "Send", "", "", true, false, false, true, 920, 1260, 1020, 1360);
        UiElementInfo card = new UiElementInfo("img", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 620, 1040, 1180);
        UiElementInfo replyClosed = new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 1040, 2140);
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v", "android.widget.ImageView", "Generated image", "", "", true, false, false, true, 40, 480, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "", true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...", true, true, false, true, 40, 1900, 1000, 2060)
        );
        final boolean[] keyboard = { true }, sent = { false }, inViewer = { false };
        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override public boolean isKeyboardVisible() { return keyboard[0]; }
            @Override public ActionOutcome findMetaAiVisualSend(String expectedPrompt) {
                // Simulate screenshot unavailable on Android 16 -> explicit Send node must recover!
                return ActionOutcome.error("ACTION_FAILED", "Screenshot unavailable", pkg);
            }
            @Override public ActionOutcome click(String v, String c, String t, String target) {
                clickedLabels.add(!c.isEmpty() ? c : t);
                if ("Send".equalsIgnoreCase(c)) {
                    JSONObject attempt = repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt");
                    assertTrue(attempt != null && attempt.optBoolean("visualRetryAttempted", false));
                    sent[0] = true;
                    keyboard[0] = false;
                }
                return ActionOutcome.success("ok", pkg);
            }
            @Override public ActionOutcome tapAt(float x, float y, String target) {
                super.tapAt(x, y, target); inViewer[0] = true; return ActionOutcome.success("tap", pkg);
            }
            @Override public ActionOutcome inspectScreen(String target) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (!sent[0]) return ActionOutcome.inspection("draft_with_send", pkg,
                    Arrays.asList(privateDraft(p2, 1180, 1340), explicitSend));
                return ActionOutcome.inspection("ready", pkg,
                    Arrays.asList(nativeReadback(p2, 160, 320, 1020, 520), card, replyClosed));
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(602L, "scene2.png", "v1538-explicit-retry-scene-2".getBytes(StandardCharsets.UTF_8)),
            importer, 40L, 400L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must NOT retype already-verified draft", driver.setTextValues.isEmpty());
        assertEquals(Arrays.asList("Send", "Download image"), driver.clickedLabels);
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
        assertEquals(2, verifiedImageCount(repo, projectId));
    }

    @Test
    public void unresolvedSendAttemptWithDelayedGenerationWaitsAndNeverDuplicatesSend() throws Exception {
        String projectId = "v1538_delayed_generation_recovery";
        String p1 = "Scene 1 calm river sunrise 16:9 infographic";
        String p2 = "Scene 2 clean energy rooftop homes 16:9 infographic";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1, p2), 1);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("prompt", p2)));

        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        UiElementInfo generating = new UiElementInfo("", "android.widget.TextView", "", "Generating image...", "",
            false, false, false, true, 80, 560, 720, 640);
        UiElementInfo card = new UiElementInfo("img", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 620, 1040, 1180);
        UiElementInfo reply = new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 1040, 2140);
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v", "android.widget.ImageView", "Generated image", "", "", true, false, false, true, 40, 480, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "", true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...", true, true, false, true, 40, 1900, 1000, 2060)
        );
        final int[] polls = { 0 };
        final boolean[] inViewer = { false };
        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override public boolean isKeyboardVisible() { return polls[0] == 0; }
            @Override public ActionOutcome tapAt(float x, float y, String target) {
                super.tapAt(x, y, target); inViewer[0] = true; return ActionOutcome.success("tap", pkg);
            }
            @Override public ActionOutcome inspectScreen(String target) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (polls[0]++ < 2) {
                    return ActionOutcome.inspection("still_generating", pkg, Arrays.asList(generating, reply));
                }
                return ActionOutcome.inspection("ready", pkg,
                    Arrays.asList(nativeReadback(p2, 160, 320, 1020, 520), card, reply));
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(603L, "scene2.png", "v1538-delayed-recovery".getBytes(StandardCharsets.UTF_8)),
            importer, 40L, 400L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must NOT retype or duplicate Send during delayed generation", driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"), driver.clickedLabels);
        assertEquals(2, verifiedImageCount(repo, projectId));
    }

    @Test
    public void interruptedDownloadCheckpointResumesAndVerifiesWithoutRegenerating() throws Exception {
        String projectId = "v1538_interrupted_download";
        String p1 = "Scene 1 sunlit temple courtyard 16:9 infographic";
        String p2 = "Scene 2 serene lotus pond reflection 16:9 infographic";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1, p2), 1);
        long baselineMs = 2_350_000_000_000L;
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", p2);
            art.put("metaAiPendingDownload", new JSONObject()
                .put("sceneIndex", 1)
                .put("timestampMs", baselineMs)
                .put("createdAtMs", System.currentTimeMillis())
                .put("existingIds", new JSONArray().put(101L)));
        });

        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return ActionOutcome.inspection("chat", pkg, Collections.singletonList(
                    new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...", true, true, false, true, 40, 1980, 1040, 2140)
                ));
            }
        };
        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(baselineMs, Collections.singleton(101L));
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                byte[] bytes = "v1538-recovered-interrupted-download".getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 3L;
                return Collections.singletonList(new DiscoveredImage(
                    604L, null, "scene2_recovered.png", "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer, 40L, 400L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must NOT re-paste prompt when resuming interrupted download", driver.setTextValues.isEmpty());
        assertTrue("Must NOT tap Send when resuming interrupted download", driver.tapCoordinates.isEmpty());
        assertEquals(2, verifiedImageCount(repo, projectId));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiPendingDownload"));
    }

    @Test
    public void refusesToSelectOldArtworkOrUnverifiedWrongSceneBeforeDownload() {
        String p1 = "Scene 1 calm village road with morning mist and golden light 16:9";
        String p2 = "Scene 2 modern digital classroom with bright charts 16:9";
        List<String> prompts = Arrays.asList(p1, p2);
        UiElementInfo oldCard = new UiElementInfo("old_card", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 620, 1040, 1180);
        UiElementInfo reply = new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 1040, 2140);
        List<UiElementInfo> screen = Arrays.asList(
            nativeReadback(p1, 160, 280, 1020, 480),
            oldCard,
            nativeReadback(p2, 160, 1250, 1020, 1450),
            reply
        );
        assertNull("Must never authorize Scene 1's old card for Scene 2",
            MetaAiViewerControls.currentSceneCard(screen, prompts, 1));
    }

    @Test
    public void verifiesVersion1538EngineV1028WindowRecoveryHtmlSyncAndCiRegressionGate() throws Exception {
        assertEquals(1541, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1541", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File root = resolveProjectRoot();
        String rootHtml = read(new File(root, "index.html"));
        String assetHtml = read(new File(root, "app/src/main/assets/index.html"));
        assertEquals(rootHtml, assetHtml);
        assertTrue(assetHtml.contains("Meta AI Event Trace:"));

        String svc = read(new File(root, "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java"));
        assertTrue("Android 16 null-root recovery must include meta_ai",
            svc.contains("\"meta_ai\".equalsIgnoreCase(requestedTarget)"));
        assertTrue("Android 16 null-root recovery must include metaai",
            svc.contains("\"metaai\".equalsIgnoreCase(requestedTarget)"));
        assertTrue("Android 16 null-root recovery must include verifiedMeta",
            svc.contains("verifiedMeta.equals(requestedTarget)"));
        assertTrue("IME geometry helper must retry transient RuntimeException",
            svc.contains("for (int attempt = 0; attempt < 2; attempt++)"));

        String yml = read(new File(root, ".github/workflows/android.yml"));
        assertTrue(yml.contains("Run mandatory Meta AI regression test gate"));
        assertTrue(yml.contains("MetaAiV1538FullWorkflowRegressionTest"));
        assertTrue(yml.contains("MetaAiV1537AutoSendRegressionTest"));
        assertTrue(yml.contains("MetaAiBugFixTest"));
        assertTrue(yml.contains("MetaAiViewerControlsTest"));
        assertTrue(yml.contains("REGRESSION_GATE_FAIL"));
        assertTrue(yml.contains("1541"));
    }

    @Test public void bareNamedComposerDoesNotBypassLegacyKeyboardVerification() {
        String prompt = "Scene 2 current illustration with four distinct subjects";
        UiElementInfo generic = new UiElementInfo("composer","android.widget.EditText","","","Ask Meta AI…",
            true,true,false,true,40,1180,1020,1280);
        assertFalse(MetaAiStepAutomation.isDirectNativeHomeEntry(
            Collections.singletonList(generic),Arrays.asList("Previous scene",prompt),1));
    }

    @Test public void authorizedEmptyHomeRetryReachesTypingWithoutSeparateImeProbe() throws Exception {
        verifyNativeHomeEntry(true);
    }

    @Test public void resumedPromptPendingEmptyHomeReachesTypingWithoutSeparateImeProbe() throws Exception {
        verifyNativeHomeEntry(false);
    }

    private void verifyNativeHomeEntry(boolean authorized) throws Exception {
        String projectId = "native_home_entry_" + authorized;
        String p1 = "Scene 1 first illustration has distinct visible objects";
        String p2 = "Scene 2 four separate professional communication illustrations";
        ProjectRepository repo = seedProject(projectId, Arrays.asList(p1,p2),1);
        ArtifactVerifier verifier = validImageVerifier();
        if (authorized) {
            repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
                new JSONObject().put("sceneIndex",1).put("prompt",p2).put("createdAtMs",1234L)));
            assertTrue(MetaAiStepAutomation.authorizeNativeRetry(repo,verifier,projectId,2,true));
        }
        UiElementInfo home = new UiElementInfo("composer","android.widget.EditText","","","Ask Meta AI…",
            true,true,false,true,40,1180,1020,1280,false,null,false,false,"",null,false,true);
        UiElementInfo title = new UiElementInfo("title","android.widget.TextView","","Meta AI","",
            false,false,false,true,180,90,340,160);
        UiElementInfo instant = new UiElementInfo("mode","android.widget.Button","","Instant","",
            true,false,false,true,590,1300,790,1400);
        UiElementInfo logo = new UiElementInfo("","android.widget.ImageView","","","",
            false,false,false,true,455,585,625,755);
        List<UiElementInfo> screen = Arrays.asList(home,title,instant,logo);
        assertTrue(MetaAiStepAutomation.isDirectNativeHomeEntry(screen,Arrays.asList(p1,p2),1));
        final AtomicInteger entryCount = new AtomicInteger();
        WorkflowDriver driver = new WorkflowDriver("com.facebook.stella") {
            @Override public boolean isKeyboardVisible() {
                throw new AssertionError("Separate keyboard IPC before verified home entry");
            }
            @Override public ActionOutcome inspectScreen(String alias) {
                return ActionOutcome.inspection("verified home",pkg,screen);
            }
            @Override public ActionOutcome setNativeMetaAiComposer(UiElementInfo editor,String prompt) {
                assertSameHome(home,editor);
                assertEquals(p2,prompt);
                assertEquals(1,verifiedImageCount(repo,projectId));
                assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
                entryCount.incrementAndGet();
                // Deliberately stop at the editor transaction boundary. No Send or download
                // may occur when the underlying text-entry action fails.
                return ActionOutcome.error("TEST_STOP","Editor transaction reached",pkg);
            }
            @Override public ActionOutcome findMetaAiVisualSend(String prompt) {
                return ActionOutcome.error("TEST_STOP","No verified draft",pkg);
            }
        };
        List<String> events = new ArrayList<>();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(999L,"unused.png",new byte[]{1}),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome result = auto.execute(projectId,0,d -> events.add(d.diagnosticEventLog));
        assertEquals(StepOutcome.Type.WAITING_USER,result.type);
        assertEquals("META_AI_PROMPT_INPUT_FAILED",result.waitingReason);
        assertEquals(1,entryCount.get());
        assertEquals(1,verifiedImageCount(repo,projectId));
        assertTrue(driver.clickedLabels.isEmpty());
        assertTrue(driver.tapCoordinates.isEmpty());
        assertTrue(String.join("\n",events).contains("NATIVE_HOME_ENTRY_READY"));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiNativeRetryAuthorization"));
    }


    private static List<UiElementInfo> nativeDownloadedViewer(boolean closeVisible) {
        List<UiElementInfo> nodes=new ArrayList<>();
        nodes.add(new UiElementInfo("share","android.widget.Button","Share","Share","",
            true,false,false,true,850,114,1030,224));
        if(closeVisible) nodes.add(new UiElementInfo("close","android.widget.ImageButton","Close","","",
            true,false,false,true,50,114,160,224));
        nodes.add(new UiElementInfo("art","android.widget.ImageView","Generated image","","",
            true,false,false,true,50,846,1030,1397));
        nodes.add(new UiElementInfo("edit","android.widget.EditText","","","Describe your changes...",
            true,true,false,true,150,2160,920,2260));
        return nodes;
    }

    private static ActionOutcome nativeReplyScreen() {
        return ActionOutcome.inspection("verified reply","com.facebook.stella",Collections.singletonList(
            new UiElementInfo("reply","android.widget.EditText","","","Reply…",
                true,true,false,true,40,1980,1040,2140)));
    }

    @Test public void postDownloadRecoveryUsesLiveCloseAndWaitsForComposerAcrossSettingsRoot() {
        final AtomicInteger inspections=new AtomicInteger(),taps=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                assertEquals("meta_ai",target);
                int i=inspections.getAndIncrement();
                if(i==0 || i==2) return ActionOutcome.error("TARGET_APP_UNAVAILABLE","Transient root","com.android.settings");
                if(taps.get()==0 || i<4) return ActionOutcome.inspection("viewer",pkg,nativeDownloadedViewer(true));
                return nativeReplyScreen();
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals("meta_ai",target);assertEquals(105f,x,1f);assertEquals(169f,y,1f);
                taps.incrementAndGet();return ActionOutcome.success("close",pkg);
            }
            @Override public ActionOutcome goBack(String target) {throw new AssertionError("Native viewer X is available");}
            @Override public boolean launchApp(String target){throw new AssertionError("No launch during handoff");}
        };
        ActionOutcome result=MetaAiComposerRecovery.recover(driver,0L);
        assertTrue(result.detail,result.ok);assertEquals(1,taps.get());
        assertNotNull(MetaAiViewerControls.chatComposer(result.elements));
    }

    @Test public void postDownloadRecoveryNeverNavigatesOnPersistentSettings() {
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return ActionOutcome.error("TARGET_APP_UNAVAILABLE","Settings foreground","com.android.settings");
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {throw new AssertionError("Foreign tap");}
            @Override public ActionOutcome goBack(String target){throw new AssertionError("Foreign Back");}
            @Override public boolean launchApp(String target){throw new AssertionError("Foreign launch");}
        };
        ActionOutcome result=MetaAiComposerRecovery.recover(driver,0L);
        assertFalse(result.ok);assertEquals("com.android.settings",result.targetPackage);
    }

    @Test public void postDownloadRecoveryDoesNotReplayAnAmbiguousClose() {
        final AtomicInteger taps=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return ActionOutcome.inspection("viewer",pkg,nativeDownloadedViewer(true));
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                taps.incrementAndGet();return ActionOutcome.error("ACTION_FAILED","Gesture completion unknown",pkg);
            }
            @Override public ActionOutcome goBack(String target){throw new AssertionError("Ambiguous gesture must not be replayed");}
        };
        assertFalse(MetaAiComposerRecovery.recover(driver,0L).ok);
        assertEquals(1,taps.get());
    }

    @Test public void postDownloadRecoveryFindsVisualXAndNeverBacksOutOfChat() {
        final AtomicInteger taps=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return taps.get()==0?ActionOutcome.inspection("viewer",pkg,nativeDownloadedViewer(false)):nativeReplyScreen();
            }
            @Override public ActionOutcome findMetaAiVisualClose() {
                return ActionOutcome.inspection("visual X",pkg,Collections.singletonList(
                    new UiElementInfo("","MetaAiVisualClose","","","",true,false,false,true,50,114,160,224)));
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals(105f,x,1f);assertEquals(169f,y,1f);
                taps.incrementAndGet();return ActionOutcome.success("closed",pkg);
            }
            @Override public ActionOutcome goBack(String target){throw new AssertionError("Visual X already available");}
        };
        assertTrue(MetaAiComposerRecovery.recover(driver,0L).ok);
        assertEquals(1,taps.get());
    }

    @Test public void verifiedTwoImagesProceedFromViewerToSceneThreeEntryWithoutRestart() throws Exception {
        String id="post_download_scene3";
        List<String> prompts=Arrays.asList("Scene 1 two people chatting briefly",
            "Scene 2 four professional communication illustrations","Scene 3 confident professional greeting");
        ProjectRepository repo=seedProject(id,prompts,2);
        ArtifactVerifier verifier=validImageVerifier();
        AtomicInteger closes=new AtomicInteger(),entries=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return closes.get()==0?ActionOutcome.inspection("viewer",pkg,nativeDownloadedViewer(true)):nativeReplyScreen();
            }
            @Override public boolean isKeyboardVisible(){return false;}
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals(105f,x,1f);assertEquals(169f,y,1f);
                closes.incrementAndGet();return ActionOutcome.success("closed",pkg);
            }
            @Override public ActionOutcome goBack(String target){throw new AssertionError("No global Back with X");}
            @Override public ActionOutcome setNativeMetaAiComposer(UiElementInfo editor,String prompt) {
                assertEquals(prompts.get(2),prompt);assertEquals(2,verifiedImageCount(repo,id));
                entries.incrementAndGet();return ActionOutcome.error("TEST_STOP","Scene 3 reached",pkg);
            }
        };
        List<String> events=new ArrayList<>();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(999L,"unused.png",new byte[]{1}),new ImageArtifactImporter(null,repo,verifier),
            40L,400L,40L,0L);
        StepOutcome result=auto.execute(id,0,d -> events.add(d.diagnosticEventLog));
        assertEquals("META_AI_PROMPT_INPUT_FAILED",result.waitingReason);
        assertEquals(1,closes.get());assertEquals(1,entries.get());assertEquals(2,verifiedImageCount(repo,id));
        assertTrue(String.join("\n",events).contains("NATIVE_VIEWER_COMPOSER_RECOVERED"));
        assertFalse(repo.loadWorkflowArtifacts(id).has("metaAiSendAttempt"));
    }

    // Reproduces the centered 38%-width Scene 3 from the device recording.
    // No screenshot or user content is stored in the repository.
    @Test public void centeredSingleCellInfographicIsDetectedButTinyIconAndSideArtAreNot() {
        final int navy=0xff15365b, white=0xffffffff;
        ChatGptSendIconDetector.Bounds hit=MetaAiDownloadIconDetector.findInfographic(
            (x,y)-> x>=340 && x<=752 && y>=804 && y<=1212
                && (x/24+y/24)%5==0 ? navy:white,1080,2400,500,1980);
        assertNotNull("Centered single-cell artwork must open",hit);
        assertTrue(hit.left>=330 && hit.right<=760 && hit.top>=800 && hit.bottom<=1220);
        assertNull(MetaAiDownloadIconDetector.findInfographic(
            (x,y)->x>=500 && x<=580 && y>=804 && y<=884?navy:white,1080,2400,500,1980));
        assertNull(MetaAiDownloadIconDetector.findInfographic(
            (x,y)->x>=40 && x<=450 && y>=804 && y<=1212
                && (x/24+y/24)%5==0?navy:white,1080,2400,500,1980));
        assertNull(MetaAiDownloadIconDetector.findInfographic(
            (x,y)->x>=340 && x<=752 && ((y>=600 && y<=940)||(y>=1200 && y<=1540))
                && (x/24+y/24)%5==0?navy:white,1080,2400,500,1980));
        assertNull("Never choose art outside the verified response",
            MetaAiDownloadIconDetector.findInfographic(
                (x,y)->x>=340 && x<=752 && y>=804 && y<=1212
                    && (x/24+y/24)%5==0?navy:white,1080,2400,1300,1980));
    }

    @Test public void resumeSubmittedSceneThreeWithCenteredVisualCardDownloadsWithoutResendOrScroll() throws Exception {
        String id="v1557_centered_scene3";
        List<String> prompts=Arrays.asList("Scene 1 two people sharing a conversation",
            "Scene 2 four professional communication examples",
            "Scene 3 single centered thoughtful person sitting at desk with blank notebook");
        String expected=prompts.get(2).trim();
        ProjectRepository repo=seedProject(id,prompts,2);
        repo.updateWorkflowArtifacts(id,a->{
            a.put("metaAiPendingPromptIndex",2);
            a.put("metaAiPendingPromptText",expected);
        });
        ArtifactVerifier verifier=validImageVerifier();
        UiElementInfo history=new UiElementInfo("com.facebook.stella:id/conversation_history_list",
            "androidx.recyclerview.widget.RecyclerView","","","",false,false,true,true,0,220,1080,1980);
        UiElementInfo reply=new UiElementInfo("reply","android.widget.EditText","","","Reply...",
            true,true,false,true,40,1980,1040,2140);
        UiElementInfo prompt=nativeReadback(expected,160,280,1020,500);
        UiElementInfo visual=new UiElementInfo("","MetaAiVisualImage","","","",
            true,false,false,true,340,804,752,1212);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("v","android.widget.ImageView","Generated image","","",
                true,false,false,true,40,480,1040,1080),
            new UiElementInfo("dl","android.widget.ImageButton","Download image","Download","",
                true,false,false,true,820,110,920,210),
            new UiElementInfo("edit","android.widget.EditText","","","Describe your changes...",
                true,true,false,true,40,1900,1000,2060));
        AtomicInteger visualProbes=new AtomicInteger(),opens=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return opens.get()==0?ActionOutcome.inspection("ready",pkg,Arrays.asList(history,prompt,reply))
                    :ActionOutcome.inspection("viewer",pkg,viewer);
            }
            @Override public boolean isKeyboardVisible(){return false;}
            @Override public ActionOutcome findMetaAiVisualImage(String p) {
                assertEquals(expected,p);
                visualProbes.incrementAndGet();
                return ActionOutcome.inspection("centered artwork",pkg,Collections.singletonList(visual));
            }
            @Override public ActionOutcome scrollMetaAiContainerForward(UiElementInfo list,UiElementInfo composer) {
                throw new AssertionError("Current verified visual artwork was already in the viewport");
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals(546f,x,1f);assertEquals(1008f,y,1f);
                opens.incrementAndGet();return ActionOutcome.success("viewer opened",pkg);
            }
        };
        List<String> events=new ArrayList<>();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(1557L,"scene3.png","verified scene 3".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome result=auto.execute(id,0,d->events.add(d.diagnosticEventLog));
        assertEquals(result.detail,StepOutcome.Type.COMPLETED,result.type);
        assertEquals(3,verifiedImageCount(repo,id));
        assertEquals(1,opens.get());
        assertTrue(visualProbes.get()>0);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertTrue(String.join("\n",events).contains("CURRENT_TURN_VISUAL_IMAGE_PROBE"));
    }

    @Test public void resumeSceneThreeIn132SceneProjectRetriesTransientScreenshotWithoutLosingExactTurn() throws Exception {
        String id="v1558_long_project_transient_visual";
        List<String> prompts=new ArrayList<>();
        String shared="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution.";
        for(int i=1;i<=132;i++) prompts.add(shared+" Scene "+i+" unique subject. "
            +String.join("",Collections.nCopies(24,"Preserve the clean white canvas and meaningful navy illustration. ")));
        prompts.set(2,shared+" Scene 3 single centered thoughtful person sitting at desk with blank notebook. "
            +String.join("",Collections.nCopies(24,"Preserve the clean white canvas and meaningful navy illustration. ")));
        String expected=prompts.get(2).trim();
        ProjectRepository repo=seedProject(id,prompts,2);
        repo.updateWorkflowArtifacts(id,a->{
            a.put("metaAiPendingPromptIndex",2);
            a.put("metaAiPendingPromptText",expected);
        });
        ArtifactVerifier verifier=validImageVerifier();
        UiElementInfo history=new UiElementInfo("com.facebook.stella:id/conversation_history_list",
            "androidx.recyclerview.widget.RecyclerView","","","",false,false,true,true,0,220,1080,1980);
        UiElementInfo reply=new UiElementInfo("reply","android.widget.EditText","","","Reply...",
            true,true,false,true,40,1980,1040,2140);
        UiElementInfo prompt=nativeReadback(expected,160,280,1020,500);
        UiElementInfo visual=new UiElementInfo("","MetaAiVisualImage","","","",
            true,false,false,true,340,804,752,1212);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("v","android.widget.ImageView","Generated image","","",
                true,false,false,true,40,480,1040,1080),
            new UiElementInfo("dl","android.widget.ImageButton","Download image","Download","",
                true,false,false,true,820,110,920,210),
            new UiElementInfo("edit","android.widget.EditText","","","Describe your changes...",
                true,true,false,true,40,1900,1000,2060));
        AtomicInteger visualProbes=new AtomicInteger(),opens=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                return opens.get()==0?ActionOutcome.inspection("ready",pkg,Arrays.asList(history,prompt,reply))
                    :ActionOutcome.inspection("viewer",pkg,viewer);
            }
            @Override public boolean isKeyboardVisible(){return false;}
            @Override public ActionOutcome findMetaAiVisualImage(String p) {
                assertEquals(expected,p);
                if(visualProbes.incrementAndGet()==1)
                    return ActionOutcome.error("ACTION_FAILED","Screenshot unavailable.",pkg);
                return ActionOutcome.inspection("centered artwork",pkg,Collections.singletonList(visual));
            }
            @Override public ActionOutcome scrollMetaAiContainerForward(UiElementInfo list,UiElementInfo composer) {
                throw new AssertionError("Current verified visual artwork was already in the viewport");
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals(546f,x,1f);assertEquals(1008f,y,1f);
                opens.incrementAndGet();return ActionOutcome.success("viewer opened",pkg);
            }
        };
        List<String> events=new ArrayList<>();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(1557L,"scene3.png","verified scene 3".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome result=auto.execute(id,0,d->events.add(d.diagnosticEventLog));
        assertEquals(result.detail,StepOutcome.Type.CONTINUE,result.type);
        assertEquals(3,verifiedImageCount(repo,id));
        assertEquals(1,opens.get());
        assertTrue(visualProbes.get()>=2);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertTrue(String.join("\n",events).contains("CURRENT_TURN_VISUAL_IMAGE_PROBE_STARTED"));
    }

    @Test public void sceneFourIn132SceneProjectRevealsClippedResponseWithoutScreenshotOrResend() throws Exception {
        String id="v1561_scene4_response_below_viewport";
        List<String> prompts=new ArrayList<>();
        String shared="Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution.";
        for(int i=1;i<=132;i++) prompts.add((shared+" Scene "+i+" unique subject. "
            +String.join("",Collections.nCopies(24,"Preserve the clean white canvas and meaningful navy illustration. "))).trim());
        String expected=prompts.get(3);
        ProjectRepository repo=seedProject(id,prompts,3);
        repo.updateWorkflowArtifacts(id,a->{
            a.put("metaAiPendingPromptIndex",3);
            a.put("metaAiPendingPromptText",expected);
        });
        ArtifactVerifier verifier=validImageVerifier();
        UiElementInfo history=new UiElementInfo("com.facebook.stella:id/conversation_history_list",
            "androidx.recyclerview.widget.RecyclerView","","","",false,false,true,true,0,220,1080,1980);
        UiElementInfo reply=new UiElementInfo("reply","android.widget.EditText","","","Reply...",
            true,true,false,true,40,1980,1040,2140);
        UiElementInfo oldCard=new UiElementInfo("com.facebook.stella:id/conversation_media_item_3",
            "android.view.View","","","",true,false,false,true,40,260,1040,824);
        UiElementInfo lowPrompt=nativeReadback(expected,160,1364,1020,1584);
        UiElementInfo movedPrompt=nativeReadback(expected,160,764,1020,984);
        UiElementInfo card=new UiElementInfo("com.facebook.stella:id/conversation_media_item_4",
            "android.view.View","","","",true,false,false,true,40,1200,1040,1762);
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("v","android.widget.ImageView","Generated image","","",
                true,false,false,true,40,480,1040,1080),
            new UiElementInfo("dl","android.widget.ImageButton","Download image","Download","",
                true,false,false,true,820,110,920,210),
            new UiElementInfo("edit","android.widget.EditText","","","Describe your changes...",
                true,true,false,true,40,1900,1000,2060));
        AtomicInteger scrolls=new AtomicInteger(), opens=new AtomicInteger();
        WorkflowDriver driver=new WorkflowDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String target) {
                if(opens.get()>0)return ActionOutcome.inspection("viewer",pkg,viewer);
                return ActionOutcome.inspection("ready",pkg,scrolls.get()==0
                    ?Arrays.asList(history,oldCard,lowPrompt,reply)
                    :Arrays.asList(history,movedPrompt,card,reply));
            }
            @Override public boolean isKeyboardVisible(){return false;}
            @Override public ActionOutcome findMetaAiVisualImage(String p) {
                throw new AssertionError("Do not capture a screenshot for a clipped response or an accessible card");
            }
            @Override public ActionOutcome scrollMetaAiContainerForward(UiElementInfo list,UiElementInfo composer) {
                assertEquals(history,list);assertEquals(reply,composer);
                assertEquals(1,scrolls.incrementAndGet());
                return ActionOutcome.success("response revealed",pkg);
            }
            @Override public ActionOutcome tapAt(float x,float y,String target) {
                assertEquals(540f,x,1f);assertEquals(1481f,y,1f);
                opens.incrementAndGet();return ActionOutcome.success("viewer opened",pkg);
            }
        };
        List<String> events=new ArrayList<>();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(1561L,"scene4.png","verified scene 4".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,400L,40L,0L);
        StepOutcome result=auto.execute(id,0,d->events.add(d.diagnosticEventLog));
        assertEquals(result.detail,StepOutcome.Type.CONTINUE,result.type);
        assertEquals(4,verifiedImageCount(repo,id));
        assertEquals(1,opens.get());
        assertEquals(1,scrolls.get());
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        assertTrue(String.join("\n",events).contains("CURRENT_RESPONSE_REVEAL_STARTED"));
    }

    @Test public void scopedPromptMatchCachePreservesFullAndPrefixIdentityAcross132Scenes() {
        String prefix="Create a professional text-free editorial infographic illustration";
        List<String> prompts=new ArrayList<>();
        for(int i=0;i<132;i++) prompts.add(prefix+" unique scene "+i+" with clean white canvas.");
        MetaAiMessageReadback full=MetaAiMessageReadback.capture("",prompts.get(2));
        MetaAiMessageReadback partial=MetaAiMessageReadback.capture("",prefix+"…");
        MetaAiMessageReadback.beginMatchSession();
        try {
            for(int pass=0;pass<50;pass++) for(int i=0;i<prompts.size();i++){
                assertEquals(i==2,full.matchesExact(prompts.get(i)));
                assertTrue(partial.matchesPrefix(prompts.get(i)));
                assertFalse(partial.matchesExact(prompts.get(i)));
            }
        } finally {
            MetaAiMessageReadback.endMatchSession();
        }
        assertTrue(full.matchesExact(prompts.get(2)));
        assertFalse(full.matchesExact(prompts.get(3)));
    }

    private static void assertSameHome(UiElementInfo expected,UiElementInfo actual) {
        assertTrue(MetaAiViewerControls.sameComposerGeometry(expected,actual));
    }

    private ProjectRepository seedProject(String projectId, List<String> prompts, int verifiedScenes) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject(projectId, "V1538 Project", String.join("\n\n", prompts),
            "voice.mp3", "audio/mpeg", "real-voice-bytes".getBytes(StandardCharsets.UTF_8));
        JSONArray segArr = new JSONArray();
        JSONArray imgArr = new JSONArray();
        JSONArray animArr = new JSONArray();
        for (String p : prompts) {
            segArr.put(p);
            imgArr.put(p);
            animArr.put("Gentle zoom on " + p);
        }
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneSegments", segArr);
            art.put("chatgptImagePrompts", imgArr);
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", animArr);
            art.put("chatgptAnimationPromptsVerified", true);
        });
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
        for (int i = 0; i < verifiedScenes; i++) {
            final int sceneIdx = i + 1;
            byte[] bytes = ("pre-verified-scene-" + sceneIdx).getBytes(StandardCharsets.UTF_8);
            importer.importAndVerifyImages(projectId, Collections.singletonList(
                new ImageArtifactImporter.ImageImportCandidate(
                    null, "scene_" + sceneIdx + ".png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                    100L + sceneIdx, 1_700_000_000L + sceneIdx, () -> new ByteArrayInputStream(bytes)
                )
            ));
        }
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", verifiedScenes));
        return repo;
    }

    private static int verifiedImageCount(ProjectRepository repo, String projectId) {
        JSONArray arr = repo.loadWorkflowArtifacts(projectId).optJSONArray("generatedImages");
        return arr == null ? 0 : arr.length();
    }

    private static UiElementInfo nativeReadback(String fullText, int l, int t, int r, int b) {
        MetaAiMessageReadback rb = MetaAiMessageReadback.capture(fullText, null);
        String preview = fullText.length() > 63 ? fullText.substring(0, 63) : fullText;
        return new UiElementInfo("", "android.widget.TextView", "", preview, "",
            false, false, false, true, l, t, r, b, false, null, false, false, "", rb, false);
    }

    private static UiElementInfo privateDraft(String fullText, int top, int bottom) {
        MetaAiMessageReadback rb = MetaAiMessageReadback.capture(fullText, null);
        return new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, top, 920, bottom, false, null, false, false, "", rb, true);
    }

    private static ArtifactVerifier validImageVerifier() {
        return new ArtifactVerifier(new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return true; }
        };
    }

    private static MediaScanner singleFreshScanner(long mediaId, String name, byte[] bytes) {
        return new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_300_000_000_000L, Collections.singleton(101L));
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    mediaId, null, name, "image/png", bytes.length, sec, sec,
                    sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };
    }

    private static File resolveProjectRoot() {
        File cwd = new File("").getAbsoluteFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static class WorkflowDriver implements AutomationDriver {
        final String pkg;
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();

        WorkflowDriver(String pkg) { this.pkg = pkg; }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) { return inspectScreen(targetAlias); }
        @Override public ActionOutcome inspectScreen(String targetAlias) { return ActionOutcome.error("EMPTY", "no screen", pkg); }
        @Override public ActionOutcome setText(String v, String c, String t, String inputText, String targetAlias) {
            setTextValues.add(inputText); return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome click(String v, String c, String t, String targetAlias) {
            clickedLabels.add(!c.isEmpty() ? c : t); return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome goBack(String targetAlias) { return ActionOutcome.success("back", pkg); }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[] { x, y }); return ActionOutcome.success("tap", pkg);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", pkg, ""); }
        @Override public String getVerifiedPackage(String targetAlias) { return "meta_ai".equals(targetAlias) ? pkg : ""; }
        @Override public String getObservedForegroundPackage() { return pkg; }
    }
}
