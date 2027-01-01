package com.jarvis.ai;

import static org.junit.Assert.*;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1542 realistic multi-viewport regression suite verifying the sequential
 * 11-state cross-viewport Meta AI recovery state machine on Moto G96 5G / Android 16 layouts.
 */
public class MetaAiV1542CrossViewportRecoveryTest {

    private static final String PREFIX =
        "Create a professional text-free editorial infographic illustration depicting";
    private static final String CHAT_HEADER = "Editorial Infographic Thread";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void nativeImageSearchPollsImmediatelyAndOnlyBeforeFirstCardTapUsesShorterDelay() {
        assertEquals(0L, MetaAiStepAutomation.imageSearchPollDelayMs(800L, true, 1, 0));
        assertEquals(350L, MetaAiStepAutomation.imageSearchPollDelayMs(800L, true, 2, 0));
        assertEquals(350L, MetaAiStepAutomation.imageSearchPollDelayMs(800L, true, 20, 0));
        assertEquals(800L, MetaAiStepAutomation.imageSearchPollDelayMs(800L, true, 2, 1));
        assertEquals(800L, MetaAiStepAutomation.imageSearchPollDelayMs(800L, false, 1, 0));
        assertEquals(400L, MetaAiStepAutomation.imageSearchPollDelayMs(100L, true, 3, 1));
        assertEquals(0L, MetaAiStepAutomation.imageSearchPollDelayMs(0L, true, 2, 0));
    }

    @Test
    public void fullPromptAndImageNeverFitTogetherAndPromptDisappearsAfterForwardScrollStillRecoversScene2()
            throws Exception {
        String projectId = "v1542_disjoint_viewports";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);
        String truncatedPreview = s2.substring(0, 60) + "...";

        File root = tempFolder.newFolder("v1542_repo_1");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", s2);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", s2)
                .put("createdAtMs", 1_700_000_000_000L));
            art.put("metaAiScenes", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 1).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED))
                .put(new JSONObject().put("sceneNumber", 2).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_SEND_ATTEMPTED)));
        });

        // Viewport 0: Long expanded Scene 2 prompt fills & exceeds viewport (top=0, bottom=2280 > composer.top=2110). NO image!
        List<UiElementInfo> vp0 = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            collapseButton(200),
            promptView(truncatedPreview, s2, 140, 0, 940, 2280),
            replyComposer()
        );
        // Viewport 1 (after forward scroll): Prompt COMPLETELY GONE (scrolled off top!). Only Scene 2 image visible!
        UiElementInfo s2Card = mediaItem("com.facebook.stella:id/conversation_media_item_1_0", 60, 420, 1020, 1260);
        List<UiElementInfo> vp1 = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            s2Card,
            imageLabel("Image 1", 60, 420, 1020, 1260),
            replyComposer()
        );
        List<UiElementInfo> viewer = viewerScreen();

        final int[] forwardScrolls = new int[] { 0 };
        final boolean[] inViewer = new boolean[] { false };
        final int[] mediaTaps = new int[] { 0 };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
                assertNotNull("Must scroll inside conversation_history_list", container);
                assertTrue(container.viewId.contains("conversation_history_list"));
                forwardScrolls[0]++;
                return ActionOutcome.success("scrolled_forward", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (forwardScrolls[0] >= 1 && y >= 420f && y <= 1260f && x >= 60f && x <= 1020f) {
                    mediaTaps[0]++;
                    inViewer[0] = true;
                }
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                return ActionOutcome.inspection(forwardScrolls[0] == 0 ? "vp0_prompt_only" : "vp1_image_only",
                    pkg, forwardScrolls[0] == 0 ? vp0 : vp1);
            }
        };

        Map<String, String> eventDetails = new LinkedHashMap<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(951L, "scene2_cross_vp.png", "v1542-cross-vp-scene-2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && d.currentAction != null && !d.currentAction.isEmpty()) {
                eventDetails.putIfAbsent(d.currentAction, d.nextAction == null ? "" : d.nextAction);
            }
        });

        assertEquals("Expected CONTINUE to Scene 3 (got " + outcome.type + ": " + outcome.waitingReason + " / " + outcome.detail + ")",
            StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue("Must NEVER resend Scene 2", driver.setTextValues.isEmpty());
        assertEquals("Exactly one forward scroll to reveal offscreen Scene 2 image", 1, forwardScrolls[0]);
        assertEquals("Must tap Scene 2 media card once", 1, mediaTaps[0]);
        assertEquals(Collections.singletonList("Download image"), driver.clickedLabels);

        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2, saved.getJSONArray("generatedImages").length());
        assertFalse("metaAiSendAttempt must be cleared", saved.has("metaAiSendAttempt"));
        assertFalse("metaAiVerifiedTurn must be cleared after scene completes",
            saved.has(MetaAiTurnRecoveryStateMachine.ARTIFACT_KEY_VERIFIED_TURN));

        // Verify ALL 11 mandatory sequential state machine events emitted WITH actual observed values!
        String[] elevenStates = new String[] {
            MetaAiStepAutomation.EVENT_CONVERSATION_VERIFIED,
            MetaAiStepAutomation.EVENT_EXPECTED_PROMPT_LOCATED,
            MetaAiStepAutomation.EVENT_EXACT_PROMPT_VERIFIED,
            MetaAiStepAutomation.EVENT_VERIFIED_TURN_IDENTITY_SAVED,
            MetaAiStepAutomation.EVENT_RESPONSE_SEARCH_STARTED,
            MetaAiStepAutomation.EVENT_RESPONSE_IMAGE_LOCATED,
            MetaAiStepAutomation.EVENT_RESPONSE_ASSOCIATION_VERIFIED,
            MetaAiStepAutomation.EVENT_IMAGE_VIEWER_OPENED,
            MetaAiStepAutomation.EVENT_IMAGE_DOWNLOADED,
            MetaAiStepAutomation.EVENT_IMAGE_VERIFIED,
            MetaAiStepAutomation.EVENT_NEXT_SCENE_STARTED
        };
        for (String st : elevenStates) {
            assertTrue("Missing V1542 state " + st + " in " + eventDetails.keySet(), eventDetails.containsKey(st));
            assertFalse("State " + st + " must report observed details, not bare event name",
                eventDetails.get(st).trim().isEmpty());
        }
    }

    @Test
    public void partiallyVisibleCorrectImageIsScrolledIntoFullViewBeforeOpening() throws Exception {
        String projectId = "v1542_partial_media";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);

        File root = tempFolder.newFolder("v1542_repo_2");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", s2);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1).put("promptText", s2).put("createdAtMs", 1_700_000_000_000L));
        });

        // Viewport 0: Scene 2 prompt visible + Scene 2 media card only PARTIALLY peeking behind Reply (y=1940..2360, composer.top=2110).
        UiElementInfo partialCard = mediaItem("com.facebook.stella:id/conversation_media_item_1_0", 60, 1940, 1020, 2360);
        List<UiElementInfo> vp0 = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            promptView(s2.substring(0, 60) + "...", s2, 140, 220, 1400),
            partialCard,
            replyComposer()
        );
        // Viewport 1: After forward scroll, prompt scrolled off top & card is now fully visible [60, 1060, 1020, 1820].
        UiElementInfo fullCard = mediaItem("com.facebook.stella:id/conversation_media_item_1_0", 60, 1060, 1020, 1820);
        List<UiElementInfo> vp1 = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            fullCard,
            imageLabel("Image 1", 60, 1060, 1020, 1820),
            replyComposer()
        );
        List<UiElementInfo> viewer = viewerScreen();

        final int[] forwardScrolls = new int[] { 0 };
        final boolean[] inViewer = new boolean[] { false };
        final List<Float> tapYs = new ArrayList<>();
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
                forwardScrolls[0]++;
                return ActionOutcome.success("scrolled", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                tapYs.add(y);
                if (forwardScrolls[0] >= 1 && y >= 1060f && y <= 1820f) {
                    inViewer[0] = true;
                }
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                return ActionOutcome.inspection(forwardScrolls[0] == 0 ? "vp0_partial" : "vp1_full",
                    pkg, forwardScrolls[0] == 0 ? vp0 : vp1);
            }
        };

        List<String> locatedDetails = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(952L, "scene2_partial.png", "v1542-partial-bytes".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && MetaAiStepAutomation.EVENT_RESPONSE_IMAGE_LOCATED.equals(d.currentAction)) {
                locatedDetails.add(d.nextAction);
            }
        });
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals("Must scroll partially visible card into full view before tapping", 1, forwardScrolls[0]);
        assertTrue("Expected partial=true diagnostic with exact bounds",
            locatedDetails.stream().anyMatch(s -> s.contains("partial=true") && s.contains("60,1940,1020,2360")));
        assertTrue("Expected tap only after card became fully visible", tapYs.size() == 1 && tapYs.get(0) <= 1820f);
    }

    @Test
    public void earlierAndLaterSceneImagesAreRejectedAndNeverOpened() {
        List<String> prompts = build132Prompts();
        String s1 = prompts.get(0);
        String s2 = prompts.get(1);
        String s3 = prompts.get(2);
        String convId = MetaAiViewerControls.conversationIdentity(
            Arrays.asList(headerNode(CHAT_HEADER), historyList(), replyComposer()), "com.facebook.stella");

        MetaAiTurnRecoveryStateMachine.VerifiedTurnIdentity s2Turn =
            MetaAiTurnRecoveryStateMachine.createVerifiedIdentity(
                1, s2, promptView(s2.substring(0, 60) + "...", s2, 140, 200, 1200), convId, 1_700_000_000_000L);
        s2Turn.lastScrollStep = 1;

        // Case A: Unexpected backward jump shows Scene 1 prompt above Scene 1 image.
        List<UiElementInfo> earlierScreen = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            promptView(s1.substring(0, 60) + "...", s1, 140, 180, 460),
            mediaItem("com.facebook.stella:id/conversation_media_item_0_0", 60, 500, 1020, 1200),
            replyComposer()
        );
        MetaAiTurnRecoveryStateMachine.ForwardEvaluation earlierEval =
            MetaAiTurnRecoveryStateMachine.evaluateForwardResponse(s2Turn, earlierScreen, "com.facebook.stella", prompts, 1);
        assertEquals(MetaAiTurnRecoveryStateMachine.ForwardDecisionType.BLOCKED_UNEXPECTED_EARLIER_SCENE, earlierEval.type);
        assertNull(earlierEval.mediaCard);
        assertTrue(earlierEval.associationResult.contains("EARLIER_SCENE_IMAGE_REJECTED"));

        // Case B: Scene 2 prompt scrolled off top, Scene 3 prompt + Scene 3 image visible.
        List<UiElementInfo> laterScreen = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            promptView(s3.substring(0, 60) + "...", s3, 140, 180, 480),
            mediaItem("com.facebook.stella:id/conversation_media_item_2_0", 60, 520, 1020, 1220),
            replyComposer()
        );
        MetaAiTurnRecoveryStateMachine.ForwardEvaluation laterEval =
            MetaAiTurnRecoveryStateMachine.evaluateForwardResponse(s2Turn, laterScreen, "com.facebook.stella", prompts, 1);
        assertEquals(MetaAiTurnRecoveryStateMachine.ForwardDecisionType.BLOCKED_LATER_SCENE_BOUNDARY_CROSSED, laterEval.type);
        assertNull(laterEval.mediaCard);
        assertTrue(laterEval.associationResult.contains("LATER_SCENE_IMAGE_REJECTED"));

        // Case C: Scene 2 prompt still visible, Scene 3 prompt + Scene 3 image below with NO Scene 2 image between them.
        List<UiElementInfo> boundaryScreen = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            promptView(s2.substring(0, 60) + "...", s2, 140, 180, 720),
            promptView(s3.substring(0, 60) + "...", s3, 140, 780, 1040),
            mediaItem("com.facebook.stella:id/conversation_media_item_2_0", 60, 1100, 1020, 1780),
            replyComposer()
        );
        MetaAiTurnRecoveryStateMachine.ForwardEvaluation boundaryEval =
            MetaAiTurnRecoveryStateMachine.evaluateForwardResponse(s2Turn, boundaryScreen, "com.facebook.stella", prompts, 0);
        assertEquals(MetaAiTurnRecoveryStateMachine.ForwardDecisionType.BOUNDARY_REACHED_NO_IMAGE, boundaryEval.type);
        assertNull(boundaryEval.mediaCard);
        assertTrue(boundaryEval.associationResult.contains("LATER_SCENE_IMAGE_REJECTED"));
    }

    @Test
    public void unexpectedConversationChangeStopsSafelyAndClearsVerifiedTurnIdentity() throws Exception {
        String projectId = "v1542_conv_switch";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);

        File root = tempFolder.newFolder("v1542_repo_3");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", s2);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1).put("promptText", s2).put("createdAtMs", 1_700_000_000_000L));
        });

        List<UiElementInfo> vp0 = Arrays.asList(
            headerNode(CHAT_HEADER),
            historyList(),
            promptView(s2.substring(0, 60) + "...", s2, 140, 0, 2240),
            replyComposer()
        );
        // After scrolling forward, user/app switched to an unrelated chat thread with an image!
        List<UiElementInfo> wrongChat = Arrays.asList(
            headerNode("Unrelated Cooking Recipes Chat"),
            historyList(),
            mediaItem("com.facebook.stella:id/conversation_media_item_0_0", 60, 420, 1020, 1260),
            replyComposer()
        );

        final int[] scrolls = new int[] { 0 };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
                scrolls[0]++;
                return ActionOutcome.success("switched", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection(scrolls[0] == 0 ? "vp0" : "wrong_chat",
                    pkg, scrolls[0] == 0 ? vp0 : wrongChat);
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(953L, "wrong.png", "nope".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {});
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("META_AI_CONVERSATION_CHANGED", outcome.waitingReason);
        assertTrue("Must NEVER tap an image in a different conversation", driver.tapCoordinates.isEmpty());
        assertTrue("Must NEVER resend Scene 2", driver.setTextValues.isEmpty());
        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertFalse("Stale verified turn identity must be cleared on conversation switch",
            saved.has(MetaAiTurnRecoveryStateMachine.ARTIFACT_KEY_VERIFIED_TURN));
    }

    @Test
    public void persistedVerifiedTurnIdentityResumesAfterApkUpdateWithoutBackwardScroll() throws Exception {
        String projectId = "v1542_apk_update_resume";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);

        File root = tempFolder.newFolder("v1542_repo_4");
        ProjectRepository beforeUpgrade = new ProjectRepository(root);
        seedProjectWithScene1Verified(beforeUpgrade, projectId, prompts);
        String convId = MetaAiViewerControls.conversationIdentity(
            Arrays.asList(headerNode(CHAT_HEADER), historyList(), replyComposer()), "com.facebook.stella");
        MetaAiTurnRecoveryStateMachine.VerifiedTurnIdentity persistedTurn =
            MetaAiTurnRecoveryStateMachine.createVerifiedIdentity(
                1, s2, promptView(s2.substring(0, 60) + "...", s2, 140, 0, 2240), convId, 1_700_000_000_000L);
        persistedTurn.lastScrollStep = 1;
        persistedTurn.lastScrollDirection = "forward";
        beforeUpgrade.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", s2);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1).put("promptText", s2).put("createdAtMs", 1_700_000_000_000L));
            art.put(MetaAiTurnRecoveryStateMachine.ARTIFACT_KEY_VERIFIED_TURN, persistedTurn.toJson());
        });

        // Reopen repository simulating APK update / process restart.
        ProjectRepository afterUpgrade = new ProjectRepository(root);
        UiElementInfo s2Card = mediaItem("com.facebook.stella:id/conversation_media_item_1_0", 60, 460, 1020, 1280);
        List<UiElementInfo> imageOnlyScreen = Arrays.asList(
            headerNode(CHAT_HEADER), historyList(), s2Card, imageLabel("Image 1", 60, 460, 1020, 1280), replyComposer()
        );
        List<UiElementInfo> viewer = viewerScreen();

        final int[] backwardScrolls = new int[] { 0 };
        final boolean[] inViewer = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo reply) {
                backwardScrolls[0]++;
                return ActionOutcome.success("back", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (y >= 460f && y <= 1280f) inViewer[0] = true;
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection(inViewer[0] ? "viewer" : "image_only",
                    pkg, inViewer[0] ? viewer : imageOnlyScreen);
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            afterUpgrade, driver, verifier, grantedController(),
            singleFreshScanner(954L, "scene2_resumed.png", "v1542-resumed-bytes".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, afterUpgrade, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {});
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals("Persisted verified turn must NOT scroll backward unnecessarily", 0, backwardScrolls[0]);
        assertTrue("Must NEVER resend Scene 2", driver.setTextValues.isEmpty());
        assertEquals(2, afterUpgrade.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
    }

    @Test
    public void visibleNativeImageWithoutMediaNodeIsOpenedBeforeForwardScroll() throws Exception {
        String projectId = "native_visible_visual_before_scroll";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder("native_visual_before_scroll"));
        seedProjectWithScene1Verified(repo, projectId, prompts);
        UiElementInfo exact = promptView(s2.substring(0, 60) + "...", s2, 160, 274, 1040, 494);
        List<UiElementInfo> chat = Arrays.asList(headerNode(CHAT_HEADER), historyList(), exact, replyComposer());
        String convId = MetaAiViewerControls.conversationIdentity(chat, "com.facebook.stella");
        MetaAiTurnRecoveryStateMachine.VerifiedTurnIdentity turn =
            MetaAiTurnRecoveryStateMachine.createVerifiedIdentity(1, s2, exact, convId, 1_700_000_000_000L);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", s2);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1).put("promptText", s2).put("createdAtMs", 1_700_000_000_000L));
            art.put(MetaAiTurnRecoveryStateMachine.ARTIFACT_KEY_VERIFIED_TURN, turn.toJson());
        });
        UiElementInfo visualCard = new UiElementInfo("", "MetaAiVisualImage", "", "", "",
            true, false, false, true, 40, 730, 1040, 1290);
        final boolean[] inViewer = { false };
        final int[] visualProbes = { 0 };
        final int[] mediaTaps = { 0 };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("native", pkg, inViewer[0] ? viewerScreen() : chat);
            }
            @Override public ActionOutcome findMetaAiVisualImage(String expectedPrompt) {
                assertEquals(s2, expectedPrompt);
                visualProbes[0]++;
                return ActionOutcome.inspection("visual image", pkg, Collections.singletonList(visualCard));
            }
            @Override public ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
                fail("Already visible image must be opened before scrolling");
                return ActionOutcome.success("unexpected scroll", pkg);
            }
            @Override public ActionOutcome scroll(String direction, String targetAlias) {
                fail("Already visible image must not require scrolling");
                return ActionOutcome.success("unexpected scroll", pkg);
            }
            @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
                assertEquals(540f, x, 0f);
                assertEquals(1010f, y, 0f);
                mediaTaps[0]++;
                inViewer[0] = true;
                return ActionOutcome.success("tap", pkg);
            }
        };
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(976L, "visible_scene2.png", "native-visible-scene2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {});
        assertEquals(outcome.detail, StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals(1, visualProbes[0]);
        assertEquals(1, mediaTaps[0]);
        assertTrue("Never resend the verified existing prompt", driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"), driver.clickedLabels);
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
    }

    @Test
    public void sendNotConfirmedReportsAllMandatoryObservedDiagnosticFields() throws Exception {
        String projectId = "v1542_rich_failure_diag";
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);
        File root = tempFolder.newFolder("v1542_repo_5");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1).put("promptText", s2).put("createdAtMs", 1_700_000_000_000L));
        });

        List<UiElementInfo> emptyScreen = Arrays.asList(headerNode(CHAT_HEADER), historyList(), replyComposer());
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo reply) {
                return ActionOutcome.success("no_move", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("empty", pkg, emptyScreen);
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(955L, "unused.png", "unused".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {});
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("META_AI_SEND_NOT_CONFIRMED", outcome.waitingReason);
        String msg = outcome.detail;
        String[] requiredKeys = new String[] {
            "expectedLen=", "observedTextLen=", "observedDescLen=", "fingerprintMatch=",
            "convId=", "promptBounds=", "mediaBounds=", "viewportReject=",
            "scroll=", "turnIdentity=", "responseAssoc=", "blockedAt="
        };
        for (String key : requiredKeys) {
            assertTrue("Missing mandatory diagnostic field '" + key + "' in: " + msg, msg.contains(key));
        }
    }

    @Test
    public void verifiesVersion1542EngineV1028AndMandatoryCiGateIncludesV1542Suite() throws Exception {
        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File root = resolveProjectRoot();
        String yml = new String(Files.readAllBytes(new File(root, ".github/workflows/android.yml").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(yml.contains("MetaAiV1542CrossViewportRecoveryTest"));
        assertTrue(yml.contains("1555"));
        String gradle = new String(Files.readAllBytes(new File(root, "app/build.gradle").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));
    }

    private static List<String> build132Prompts() {
        List<String> list = new ArrayList<>(132);
        for (int i = 1; i <= 132; i++) {
            list.add(PREFIX + " unique editorial diagram for scene " + i + " with soft balanced studio lighting");
        }
        return list;
    }

    private static UiElementInfo headerNode(String title) {
        return new UiElementInfo("com.facebook.stella:id/chat_title", "android.widget.TextView", "", title, "",
            false, false, false, true, 160, 48, 860, 108);
    }

    private static UiElementInfo historyList() {
        return new UiElementInfo("com.facebook.stella:id/conversation_history_list", "android.view.View",
            "", "", "", false, false, true, true, 0, 120, 1080, 2100);
    }

    private static UiElementInfo collapseButton(int top) {
        return new UiElementInfo("", "android.widget.Button", "Collapse prompt", "", "",
            true, false, false, true, 880, top, 1020, top + 96);
    }

    private static UiElementInfo promptView(String preview, String raw, int l, int t, int b) {
        return promptView(preview, raw, l, t, 940, b);
    }

    private static UiElementInfo promptView(String preview, String raw, int l, int t, int r, int b) {
        return new UiElementInfo("", "android.view.View", preview, "", "",
            false, false, false, true, l, t, r, b, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, raw), false);
    }

    private static UiElementInfo mediaItem(String id, int l, int t, int r, int b) {
        return new UiElementInfo(id, "android.view.View", "", "", "",
            true, false, false, true, l, t, r, b);
    }

    private static UiElementInfo imageLabel(String desc, int l, int t, int r, int b) {
        return new UiElementInfo("", "android.view.View", desc, "", "",
            false, false, false, true, l, t, r, b);
    }

    private static UiElementInfo replyComposer() {
        return new UiElementInfo("", "android.widget.EditText", "Reply\u2026", "", "",
            true, true, false, true, 40, 2110, 1040, 2240, false,
            null, false, false, "", null, false);
    }

    private static List<UiElementInfo> viewerScreen() {
        return Arrays.asList(
            new UiElementInfo("viewer_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 440, 1040, 1100),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );
    }

    private static void seedProjectWithScene1Verified(ProjectRepository repo, String projectId, List<String> prompts)
            throws Exception {
        repo.saveProject(projectId, "V1542 Cross-Viewport Project", String.join("\n\n", prompts),
            "voiceover.mp3", "audio/mpeg", "real-voice-bytes".getBytes(StandardCharsets.UTF_8));
        JSONArray segArr = new JSONArray();
        JSONArray promptArr = new JSONArray();
        JSONArray animArr = new JSONArray();
        for (String p : prompts) {
            segArr.put(p);
            promptArr.put(p);
            animArr.put("Subtle pan across " + p);
        }
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneSegments", segArr);
            art.put("chatgptImagePrompts", promptArr);
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", animArr);
            art.put("chatgptAnimationPromptsVerified", true);
            art.put("metaAiPromptCount", prompts.size());
        });
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
        byte[] bytes = ("verified-scene-1-" + projectId).getBytes(StandardCharsets.UTF_8);
        importer.importAndVerifyImages(projectId, Collections.singletonList(
            new ImageArtifactImporter.ImageImportCandidate(
                null, "scene_1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                101L, 1_700_000_001L, () -> new ByteArrayInputStream(bytes)
            )
        ));
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", 1));
    }

    private static MediaScanner singleFreshScanner(long id, String name, byte[] bytes) {
        return new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_400_000_000_000L, Collections.singleton(101L));
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    id, null, name, "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };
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

    private static File resolveProjectRoot() {
        File cwd = new File("").getAbsoluteFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    private static class StubDriver implements AutomationDriver {
        final String pkg;
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();

        StubDriver(String pkg) { this.pkg = pkg; }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }
        @Override public boolean isKeyboardVisible() { return false; }
        @Override public ActionOutcome dismissTargetKeyboard(String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) { return inspectScreen(targetAlias); }
        @Override public ActionOutcome inspectScreen(String targetAlias) {
            return ActionOutcome.inspection("ok", pkg, Collections.singletonList(replyComposer()));
        }
        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(!contentDesc.isEmpty() ? contentDesc : text);
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome goBack(String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[] { x, y });
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", pkg, ""); }
        @Override public String getVerifiedPackage(String targetAlias) { return "meta_ai".equals(targetAlias) ? pkg : ""; }
        @Override public String getObservedForegroundPackage() { return pkg; }
    }
}
