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
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1541 regression suite modeling the exact Moto G96 5G / Android 16
 * com.facebook.stella accessibility hierarchy:
 * - View [scrollable] ID: conversation_history_list
 * - EditText [clickable, editable] Desc: Reply…
 * - Button [clickable] Desc: Collapse prompt
 * - View Desc: 60-char display-truncated preview with full raw MetaAiMessageReadback
 * - View [clickable] ID: conversation_media_item_0_0
 * - View Desc: Image 1
 */
public class MetaAiV1541RealHierarchyReadbackTest {

    private static final String REAL_PREFIX =
        "Create a professional text-free editorial infographic illustration depicting";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void realMotoG96HierarchyReconcilesSendAttemptedWithoutResendOrCollapseToggleAndAdvancesToScene3()
            throws Exception {
        String projectId = "v1541_real_motog96_hierarchy";
        List<String> prompts = build132Prompts();
        String scene2Prompt = prompts.get(1);
        String displayTruncated = scene2Prompt.substring(0, 60) + "...";

        File root = tempFolder.newFolder("v1541_repo_1");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", scene2Prompt);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", scene2Prompt)
                .put("createdAtMs", 1_700_000_000_000L));
            art.put("metaAiScenes", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 1).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED))
                .put(new JSONObject().put("sceneNumber", 2).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_SEND_ATTEMPTED)));
        });

        // Exact physical-device accessibility nodes from Moto G96 5G / Android 16:
        UiElementInfo historyList = new UiElementInfo(
            "com.facebook.stella:id/conversation_history_list", "android.view.View",
            "", "", "", false, false, true, true, 0, 120, 1080, 2100
        );
        UiElementInfo collapseBtn = new UiElementInfo(
            "", "android.widget.Button", "Collapse prompt", "", "",
            true, false, false, true, 880, 260, 1020, 356
        );
        UiElementInfo rawPromptView = new UiElementInfo(
            "", "android.view.View", displayTruncated, "", "",
            false, false, false, true, 140, 260, 940, 1020, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, scene2Prompt), false
        );
        UiElementInfo mediaItem = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_0_0", "android.view.View",
            "", "", "", true, false, false, true, 60, 1080, 1020, 1780
        );
        UiElementInfo image1Node = new UiElementInfo(
            "", "android.view.View", "Image 1", "", "",
            false, false, false, true, 60, 1080, 1020, 1780
        );
        UiElementInfo replyComposer = realReplyComposer();

        List<UiElementInfo> chatScreen = Arrays.asList(
            historyList, collapseBtn, rawPromptView, mediaItem, image1Node, replyComposer
        );
        assertTrue("Display truncation must be detected when raw desc > 60 chars with no ellipsis",
            MetaAiViewerControls.isDisplayTruncated(rawPromptView));
        assertTrue("Collapse prompt must mark the outgoing prompt as already expanded",
            MetaAiViewerControls.isPromptAlreadyExpanded(chatScreen, rawPromptView));
        assertSame("Should select clickable conversation_media_item_0_0 wrapper over inner Image 1",
            mediaItem, MetaAiViewerControls.currentSceneCard(chatScreen, prompts, 1));

        List<UiElementInfo> viewerScreen = Arrays.asList(
            new UiElementInfo("viewer_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 440, 1040, 1100),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );

        final boolean[] inViewer = new boolean[] { false };
        final int[] collapseTaps = new int[] { 0 };
        final int[] mediaTaps = new int[] { 0 };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (y >= 260f && y <= 360f && x >= 880f) {
                    collapseTaps[0]++;
                }
                if (x >= 60f && x <= 1020f && y >= 1080f && y <= 1780f) {
                    mediaTaps[0]++;
                    inViewer[0] = true;
                }
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection(inViewer[0] ? "viewer" : "chat", pkg,
                    inViewer[0] ? viewerScreen : chatScreen);
            }
        };

        List<String> traces = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(941L, "scene2_v1541.png", "v1541-scene-2-bytes".getBytes(StandardCharsets.UTF_8)),
            importer, 40L, 2000L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && d.diagnosticEventLog != null && !d.diagnosticEventLog.isEmpty()) {
                traces.add(d.diagnosticEventLog);
            }
        });

        assertEquals("Expected CONTINUE to Scene 3 (got " + outcome.type + ": " + outcome.waitingReason + " / " + outcome.detail + ")",
            StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue("Must never re-paste or resend Scene 2", driver.setTextValues.isEmpty());
        assertEquals("Must never tap Collapse prompt", 0, collapseTaps[0]);
        assertEquals("Must tap conversation_media_item_0_0 once", 1, mediaTaps[0]);
        assertEquals(Collections.singletonList("Download image"), driver.clickedLabels);

        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2, saved.getJSONArray("generatedImages").length());
        assertFalse(saved.has("metaAiSendAttempt"));
        assertFalse(saved.has("metaAiPendingPromptIndex"));

        String allTraces = String.join("\n", traces);
        String[] requiredVisibleEvents = new String[] {
            MetaAiStepAutomation.EVENT_RAW_PROMPT_NODE_FOUND,
            MetaAiStepAutomation.EVENT_RAW_TEXT_LENGTH,
            MetaAiStepAutomation.EVENT_RAW_DESCRIPTION_LENGTH,
            MetaAiStepAutomation.EVENT_EXPECTED_PROMPT_LENGTH,
            MetaAiStepAutomation.EVENT_INSPECT_DISPLAY_TRUNCATION_DETECTED,
            MetaAiStepAutomation.EVENT_PROMPT_ALREADY_EXPANDED,
            MetaAiStepAutomation.EVENT_PROMPT_CONTENT_DESCRIPTION_READ,
            MetaAiStepAutomation.EVENT_EXACT_PROMPT_MATCH_RESULT,
            MetaAiStepAutomation.EVENT_RESPONSE_MEDIA_NODE_FOUND,
            MetaAiStepAutomation.EVENT_RESPONSE_IMAGE_ASSOCIATION_RESULT,
            MetaAiStepAutomation.EVENT_CHECKPOINT_RECONCILED,
            MetaAiStepAutomation.EVENT_IMAGE_VERIFIED,
            MetaAiStepAutomation.EVENT_NEXT_SCENE_STARTED
        };
        for (String ev : requiredVisibleEvents) {
            assertTrue("Missing V1541 diagnostic event " + ev + " in: " + allTraces, allTraces.contains(ev));
        }
    }

    @Test
    public void v1542RecoveredImageInNextViewportDownloadsAndAdvancesWithoutResend() throws Exception {
        String projectId="v1542_cross_viewport";
        List<String> prompts=build132Prompts();
        String scene2=prompts.get(1);
        ProjectRepository repo=new ProjectRepository(tempFolder.newFolder("v1542_cross"));
        seedProjectWithScene1Verified(repo,projectId,prompts);
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("metaAiSendAttempt",new JSONObject().put("sceneIndex",1).put("promptText",scene2)
                .put("createdAtMs",1_700_000_000_000L));
        });
        String response="The new illustration is ready with all visual elements and clean professional editorial sketch styling.";
        UiElementInfo history=new UiElementInfo("com.facebook.stella:id/conversation_history_list","android.view.View",
            "","","",false,false,true,true,0,120,1080,2100);
        UiElementInfo prompt=new UiElementInfo("","android.view.View",scene2.substring(0,60)+"...","","",
            false,false,false,true,140,150,940,420,false,null,false,false,"",MetaAiMessageReadback.capture(null,scene2),false);
        UiElementInfo witness1=new UiElementInfo("","android.view.View",response.substring(0,60)+"...","","",
            false,false,false,true,40,480,1040,600,false,null,false,false,"",MetaAiMessageReadback.capture(null,response),false);
        UiElementInfo witness2=new UiElementInfo("","android.view.View",response.substring(0,60)+"...","","",
            false,false,false,true,40,120,1040,240,false,null,false,false,"",MetaAiMessageReadback.capture(null,response),false);
        UiElementInfo card=new UiElementInfo("com.facebook.stella:id/conversation_media_item_0_0","android.view.View",
            "","","",true,false,false,true,60,1100,1020,1780);
        List<UiElementInfo> first=Arrays.asList(history,prompt,witness1,realReplyComposer());
        List<UiElementInfo> second=Arrays.asList(history,witness2,card,realReplyComposer());
        List<UiElementInfo> viewer=Arrays.asList(
            new UiElementInfo("viewer_img","android.widget.ImageView","Generated image","","",true,false,false,true,40,440,1040,1100),
            new UiElementInfo("dl","android.widget.ImageButton","Download image","Download","",true,false,false,true,820,110,920,210),
            new UiElementInfo("edit","android.widget.EditText","","","Describe your changes...",true,true,false,true,40,1900,1000,2060));
        final int[] position={0};
        final int[] scrolls={0};
        StubDriver driver=new StubDriver("com.facebook.stella"){
            @Override public ActionOutcome scrollMetaAiContainerForward(UiElementInfo h,UiElementInfo reply){
                scrolls[0]++;position[0]=1;return ActionOutcome.success("scroll",pkg);
            }
            @Override public ActionOutcome inspectScreen(String targetAlias){
                return ActionOutcome.inspection("viewport",pkg,position[0]==0?first:position[0]==1?second:viewer);
            }
            @Override public ActionOutcome tapAt(float x,float y,String targetAlias){
                super.tapAt(x,y,targetAlias);
                if(position[0]==1&&y>=1100&&y<=1780)position[0]=2;
                return ActionOutcome.success("tap",pkg);
            }
        };
        ArtifactVerifier verifier=validImageVerifier();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(945L,"scene2_v1542.png","v1542-scene2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null,repo,verifier),40L,2000L,40L,0L);
        StepOutcome outcome=auto.execute(projectId,1,d->{});
        assertEquals("cross viewport should advance: "+outcome.detail,StepOutcome.Type.CONTINUE,outcome.type);
        assertEquals(1,scrolls[0]);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(Collections.singletonList("Download image"),driver.clickedLabels);
        JSONObject saved=repo.loadWorkflowArtifacts(projectId);
        assertEquals(2,saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2,saved.getJSONArray("generatedImages").length());
    }

    @Test
    public void genuinelyTruncatedViewDescriptionIsRejectedAndCollapsePromptPreventsToggleLoop()
            throws Exception {
        String projectId = "v1541_real_truncation_rejected";
        List<String> prompts = build132Prompts();
        String scene2Prompt = prompts.get(1);
        String realTruncatedDesc = scene2Prompt.substring(0, 60) + "...";

        File root = tempFolder.newFolder("v1541_repo_2");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", scene2Prompt);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", scene2Prompt)
                .put("createdAtMs", 1_700_000_000_000L));
            art.put("metaAiScenes", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 2).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_SEND_ATTEMPTED)));
        });

        UiElementInfo genuinelyTruncatedView = new UiElementInfo(
            "", "android.view.View", realTruncatedDesc, "", "",
            false, false, false, true, 140, 260, 940, 880, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, realTruncatedDesc), false
        );
        assertFalse("Real AccessibilityNodeInfo ellipsis is NOT display truncation",
            MetaAiViewerControls.isDisplayTruncated(genuinelyTruncatedView));

        // Even with Collapse prompt nearby, genuinely truncated node must NOT be verified
        // AND Collapse prompt must NOT be tapped repeatedly.
        UiElementInfo collapseBtn = new UiElementInfo(
            "", "android.widget.Button", "Collapse prompt", "", "",
            true, false, false, true, 880, 260, 1020, 356
        );
        UiElementInfo mediaItem = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_0_0", "android.view.View",
            "", "", "", true, false, false, true, 60, 1000, 1020, 1700
        );
        List<UiElementInfo> screen = Arrays.asList(collapseBtn, genuinelyTruncatedView, mediaItem, realReplyComposer());

        assertNull("Genuinely truncated View must NEVER authorize media download",
            MetaAiViewerControls.currentSceneCard(screen, prompts, 1));

        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("truncated", pkg, screen);
            }
        };

        List<String> traces = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(942L, "never_used.png", "nope".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && d.diagnosticEventLog != null) traces.add(d.diagnosticEventLog);
        });
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertTrue("Must never re-send when SEND_ATTEMPTED is unresolved", driver.setTextValues.isEmpty());
        assertTrue("Must never tap Collapse prompt or unverified media item", driver.tapCoordinates.isEmpty());
        String allTraces = String.join("\n", traces);
        assertFalse("Should not claim display truncation for genuine ellipsis",
            allTraces.contains(MetaAiStepAutomation.EVENT_INSPECT_DISPLAY_TRUNCATION_DETECTED));
    }

    @Test
    public void boundedConversationHistoryListScrollRecoversOffscreenPromptAndStopsWhenStuck()
            throws Exception {
        String projectId = "v1541_bounded_scroll";
        List<String> prompts = build132Prompts();
        String scene2Prompt = prompts.get(1);

        File root = tempFolder.newFolder("v1541_repo_3");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", scene2Prompt);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", scene2Prompt)
                .put("createdAtMs", 1_700_000_000_000L));
        });

        UiElementInfo historyList = new UiElementInfo(
            "com.facebook.stella:id/conversation_history_list", "android.view.View",
            "", "", "", false, false, true, true, 0, 120, 1080, 2080
        );
        UiElementInfo reply = realReplyComposer();
        UiElementInfo mediaOnly = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_0_0", "android.view.View",
            "", "", "", true, false, false, true, 60, 1040, 1020, 1740
        );
        UiElementInfo promptView = new UiElementInfo(
            "", "android.view.View", scene2Prompt.substring(0, 60) + "...", "", "",
            false, false, false, true, 140, 260, 940, 960, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, scene2Prompt), false
        );
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 440, 1040, 1100),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );

        final int[] scrollCalls = new int[] { 0 };
        final boolean[] inViewer = new boolean[] { false };
        StubDriver scrollDriver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo r) {
                assertNotNull("Must pass conversation_history_list container", container);
                assertTrue(container.viewId.contains("conversation_history_list"));
                scrollCalls[0]++;
                return ActionOutcome.success("scrolled", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (y >= 1040f && y <= 1740f) inViewer[0] = true;
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (scrollCalls[0] == 0) {
                    return ActionOutcome.inspection("bottom_only", pkg, Arrays.asList(historyList, mediaOnly, reply));
                }
                return ActionOutcome.inspection("after_scroll", pkg, Arrays.asList(historyList, promptView, mediaOnly, reply));
            }
        };

        List<String> traces = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, scrollDriver, verifier, grantedController(),
            singleFreshScanner(943L, "scene2_scrolled.png", "v1541-scrolled-bytes".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 2000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && d.diagnosticEventLog != null) traces.add(d.diagnosticEventLog);
        });
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals("Should stop scrolling immediately once Scene 2 prompt is revealed", 1, scrollCalls[0]);
        String allTraces = String.join("\n", traces);
        assertTrue(allTraces.contains(MetaAiStepAutomation.EVENT_PROMPT_SCROLL_STARTED));
        assertTrue(allTraces.contains(MetaAiStepAutomation.EVENT_PROMPT_SCROLL_COMPLETED));

        // Now verify no-progress scroll stops after 1 attempt (never loops infinitely).
        String stuckProject = "v1541_stuck_scroll";
        seedProjectWithScene1Verified(repo, stuckProject, prompts);
        repo.updateWorkflowArtifacts(stuckProject, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", scene2Prompt);
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", scene2Prompt)
                .put("createdAtMs", 1_700_000_000_000L));
        });
        final int[] stuckScrolls = new int[] { 0 };
        StubDriver stuckDriver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo r) {
                stuckScrolls[0]++;
                return ActionOutcome.success("no_move", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("stuck", pkg, Arrays.asList(historyList, mediaOnly, reply));
            }
        };
        MetaAiStepAutomation stuckAuto = new MetaAiStepAutomation(
            repo, stuckDriver, verifier, grantedController(),
            singleFreshScanner(944L, "stuck.png", "nope".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );
        StepOutcome stuckOutcome = stuckAuto.execute(stuckProject, 1, d -> {});
        assertEquals(StepOutcome.Type.WAITING_USER, stuckOutcome.type);
        assertEquals("Unchanged hierarchy after scroll must stop after 1 attempt", 1, stuckScrolls[0]);
    }

    @Test
    public void multipleResponseImagesAndGenericViewScene3BoundaryAssociateOnlyScene2Image() {
        List<String> prompts = build132Prompts();
        String s2 = prompts.get(1);
        String s3 = prompts.get(2);

        UiElementInfo s1Media = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_0_0", "android.view.View",
            "Image 1", "", "", true, false, false, true, 60, 140, 1020, 540
        );
        UiElementInfo s2PromptView = new UiElementInfo(
            "", "android.view.View", s2.substring(0, 60) + "...", "", "",
            false, false, false, true, 140, 580, 940, 820, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, s2), false
        );
        UiElementInfo s2Media = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_1_0", "android.view.View",
            "", "", "", true, false, false, true, 60, 860, 1020, 1340
        );
        UiElementInfo s2ImageLabel = new UiElementInfo(
            "", "android.view.View", "Image 1", "", "",
            false, false, false, true, 60, 860, 1020, 1340
        );
        // Scene 3 prompt exposed as generic View carrying ONLY contentDescription (no TextView text)
        UiElementInfo s3PromptView = new UiElementInfo(
            "", "android.view.View", s3.substring(0, 60) + "...", "", "",
            false, false, false, true, 140, 1380, 940, 1580, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, s3), false
        );
        UiElementInfo s3Media = new UiElementInfo(
            "com.facebook.stella:id/conversation_media_item_2_0", "android.view.View",
            "Image 2", "", "", true, false, false, true, 60, 1620, 1020, 2060
        );
        List<UiElementInfo> nodes = Arrays.asList(
            s1Media, s2PromptView, s2Media, s2ImageLabel, s3PromptView, s3Media, realReplyComposer()
        );

        assertEquals("Generic View Scene 3 prompt with contentDesc must bound Scene 2 response",
            s3PromptView.top, MetaAiViewerControls.responseBottom(nodes, prompts, s2PromptView));
        assertSame("Must associate ONLY Scene 2 clickable media item, never Scene 1 or Scene 3",
            s2Media, MetaAiViewerControls.currentSceneCard(nodes, prompts, 1));
        assertSame("Must associate Scene 3 media item for Scene 3",
            s3Media, MetaAiViewerControls.currentSceneCard(nodes, prompts, 2));
        assertEquals(4, MetaAiViewerControls.countResponseMediaNodes(nodes));
    }

    @Test
    public void longPromptExtendingBehindComposerIsVerifiedViaRawContentDescriptionReadback() {
        List<String> prompts = build132Prompts();
        String longScene2 = prompts.get(1) + " featuring layered architectural depth, subtle stippled shading, "
            + "clear figure-ground contrast, crisp geometric edges, calm neutral tones, balanced composition, "
            + "and spacious negative margins across the full frame";
        prompts.set(1, longScene2);

        UiElementInfo longView = new UiElementInfo(
            "", "android.view.View", longScene2.substring(0, 60) + "...", "", "",
            false, false, false, true, 140, 200, 940, 2320, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, longScene2), false
        );
        List<UiElementInfo> nodes = Arrays.asList(longView, realReplyComposer());

        assertSame("Exact long View extending behind Reply must still verify",
            longView, MetaAiViewerControls.exactCurrentTurnAnchor(nodes, prompts, 1));

        // Prefix-only node extending behind Reply must NEVER be accepted.
        String prefixOnly = longScene2.substring(0, 120) + "...";
        UiElementInfo prefixLongView = new UiElementInfo(
            "", "android.view.View", longScene2.substring(0, 60) + "...", "", "",
            false, false, false, true, 140, 200, 940, 2320, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, prefixOnly), false
        );
        assertNull("Prefix-only long View extending behind Reply must be rejected",
            MetaAiViewerControls.exactCurrentTurnAnchor(
                Arrays.asList(prefixLongView, realReplyComposer()), prompts, 1));
    }

    @Test
    public void verifiesVersion1541EngineV1028AndMandatoryCiGateIncludesV1541Suite() throws Exception {
        assertEquals(1541, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1541", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File root = resolveProjectRoot();
        String yml = new String(Files.readAllBytes(new File(root, ".github/workflows/android.yml").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(yml.contains("MetaAiV1541RealHierarchyReadbackTest"));
        assertTrue(yml.contains("1541"));
        String gradle = new String(Files.readAllBytes(new File(root, "app/build.gradle").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1541')"));
    }

    private static List<String> build132Prompts() {
        List<String> list = new ArrayList<>(132);
        for (int i = 1; i <= 132; i++) {
            list.add(REAL_PREFIX + " unique editorial diagram for scene " + i + " with soft balanced studio lighting");
        }
        return list;
    }

    private static UiElementInfo realReplyComposer() {
        return new UiElementInfo(
            "", "android.widget.EditText", "Reply\u2026", "", "",
            true, true, false, true, 40, 2110, 1040, 2240, false,
            null, false, false, "", null, false
        );
    }

    private static void seedProjectWithScene1Verified(ProjectRepository repo, String projectId, List<String> prompts)
            throws Exception {
        repo.saveProject(projectId, "V1541 Real Hierarchy Project", String.join("\n\n", prompts),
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
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_400_000_000_000L, Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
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
            return ActionOutcome.inspection("ok", pkg, Collections.singletonList(realReplyComposer()));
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
