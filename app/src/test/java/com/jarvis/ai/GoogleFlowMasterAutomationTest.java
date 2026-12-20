package com.jarvis.ai;

import android.net.Uri;
import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.GoogleFlowClipImportService.ImportResult;
import com.jarvis.ai.GoogleFlowSceneModels.SceneState;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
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

import static org.junit.Assert.*;

/**
 * Comprehensive JVM unit test suite for Google Flow automation (16 scenarios).
 * Uses mock AutomationDriver / MediaProbe / ClipImportBridge — validates state machine,
 * selectors, guards, retry/skip, persistence, and duration-selector exclusion on JVM.
 */
public class GoogleFlowMasterAutomationTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static UiElementInfo el(
        String viewId, String className, String contentDesc, String text,
        boolean clickable, boolean editable, boolean scrollable, boolean enabled,
        int left, int top, int right, int bottom
    ) {
        return new UiElementInfo(
            viewId, className, contentDesc, text, "",
            clickable, editable, scrollable, enabled, left, top, right, bottom
        );
    }

    // 1. Exact image name matching in picker
    @Test
    public void scenario01_exactSceneImageMatchIgnoresPartialAndWrongNumbers() {
        List<UiElementInfo> pickerNodes = Arrays.asList(
            el("thumb_10", "ImageView", "JARVIS_Flow_Scene_0010.png", "", true, false, false, true, 0, 100, 300, 300),
            el("thumb_2", "ImageView", "JARVIS_Flow_Scene_0002.png", "", true, false, false, true, 320, 100, 620, 300),
            el("thumb_1", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 640, 100, 940, 300)
        );
        UiElementInfo match = UiCheckHelper.findExactSceneImage(pickerNodes, "JARVIS_Flow_Scene_0001.png");
        assertNotNull(match);
        assertEquals("thumb_1", match.viewId);
    }

    // 2. Duplicate image detection fails closed
    @Test
    public void scenario02_duplicateSceneImageDetectionFailsClosed() {
        List<UiElementInfo> duplicateCards = Arrays.asList(
            el("card_a", "FrameLayout", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 0, 100, 300, 300),
            el("card_b", "FrameLayout", "JARVIS_Flow_Scene_0001.png", "", false, false, false, true, 400, 100, 700, 300)
        );
        UiElementInfo match = UiCheckHelper.findExactSceneImage(duplicateCards, "JARVIS_Flow_Scene_0001.png");
        assertNull(match);
    }

    // 3. Clickable parent fallback when inner text/image node is clickable=false
    @Test
    public void scenario03_findsNonClickableChildActionInsideParentContainer() {
        List<UiElementInfo> elements = Arrays.asList(
            el("media_trigger_wrapper", "LinearLayout", "", "", true, false, false, true, 10, 500, 200, 600),
            el("add_media_label", "TextView", "", "Add media", false, false, false, true, 20, 520, 180, 580),
            el("images_label", "TextView", "", "Images", false, false, false, true, 220, 520, 360, 580)
        );
        UiElementInfo trigger = UiCheckHelper.findFlowMediaTriggerAction(elements);
        assertNotNull(trigger);
        assertEquals("add_media_label", trigger.viewId);

        UiElementInfo source = UiCheckHelper.findFlowMediaSourceAction(elements);
        assertNotNull(source);
        assertEquals("images_label", source.viewId);

        List<UiElementInfo> overlapPicker = Arrays.asList(
            el("card_wrapper", "FrameLayout", "", "", true, false, false, true, 10, 100, 310, 400),
            el("card_label", "TextView", "", "JARVIS_Flow_Scene_0001.png", false, false, false, true, 20, 340, 300, 390)
        );
        UiElementInfo match = UiCheckHelper.findExactSceneImage(overlapPicker, "JARVIS_Flow_Scene_0001.png");
        assertNotNull(match);
        assertEquals("card_label", match.viewId);
    }

    // 4. Picker source selection + Photo Picker package target alias validation
    @Test
    public void scenario04_photoPickerPackagesValidateUnderFilePickerAlias() {
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(JarvisAccessibilityService.PKG_MEDIA_PICKER, "file_picker", "", ""));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(JarvisAccessibilityService.PKG_AOSP_MEDIA_PICKER, "file_picker", "", ""));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, "file_picker", "", ""));
        assertTrue(JarvisAccessibilityService.matchesRequestedTarget(JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE, "file_picker", "", ""));
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.android.chrome", "file_picker", "", ""));
    }

    // 5. Scene-image mapping enforcement
    @Test
    public void scenario05_enforcesExactSceneImageMapping() throws Exception {
        ProjectRepository repo = createProject("flow-scene-img-map", 2);
        addVerifiedClip(repo, "flow-scene-img-map", 1);
        repo.updateWorkflowArtifacts("flow-scene-img-map", art -> {
            JSONArray imgs = art.optJSONArray("generatedImages");
            imgs.optJSONObject(1).put("sceneNumber", 99);
        });
        FakeScriptedDriver driver = new FakeScriptedDriver();
        StepOutcome out = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true), (src, sn) -> null,
            null, 50L, 200L, 200L, 10L, false
        ).execute("flow-scene-img-map");
        assertEquals(StepOutcome.Type.WAITING_USER, out.type);
        assertEquals("SCENE_IMAGE_NOT_VERIFIED", out.waitingReason);
    }

    // 6 & 7 & 13 & 16. Prompt-to-scene mapping, full auto-pipeline, multi-scene ordering, and duration selector protection
    @Test
    public void scenario06_07_13_16_fullMultiScenePipelineNeverClicksDurationControls() throws Exception {
        String projectId = "flow-full-pipeline";
        ProjectRepository repo = createProject(projectId, 3);
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.includeDurationControls = true;
        FakeClipImporter clipImporter = new FakeClipImporter(repo, 3000L);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            clipImporter,
            50L,
            500L,
            500L,
            10L,
            true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals(
            "Unexpected outcome: code=" + outcome.waitingReason + ", detail=" + outcome.detail,
            StepOutcome.Type.COMPLETED,
            outcome.type
        );

        assertEquals(3, driver.enteredPrompts.size());
        assertEquals("Animate scene 1 hero walk", driver.enteredPrompts.get(0));
        assertEquals("Animate scene 2 river boat", driver.enteredPrompts.get(1));
        assertEquals("Animate scene 3 sunset mountain", driver.enteredPrompts.get(2));

        assertEquals(3, driver.countClicksMatching("Generate"));

        for (String clicked : driver.clickedLabels) {
            String lower = clicked.toLowerCase();
            assertFalse("Must never click duration control: " + clicked,
                lower.contains("duration") || lower.equals("4s") || lower.equals("6s") || lower.equals("8s")
                    || lower.equals("4") || lower.equals("6") || lower.equals("8"));
        }
        assertFalse(driver.clickedViewIds.contains("duration_6s_chip"));
        assertFalse(driver.clickedViewIds.contains("duration_selector"));

        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        JSONObject report = GoogleFlowSceneModels.buildFlowReport(artifacts);
        assertEquals(3, report.getInt("totalScenes"));
        assertEquals(3, report.getInt("completedScenes"));
        assertEquals(0, report.getInt("pendingScenes"));
        assertEquals(0, report.getInt("failedScenes"));
        assertEquals(3, report.getInt("verifiedVideos"));
        assertEquals(3, report.getInt("lastSuccessfulScene"));
        assertTrue(report.getJSONArray("diagnostics").length() >= 3);
    }

    @Test
    public void afterVerifiedDownloadAutomaticallyLeavesOldDetailAndStartsAllRemainingScenes() throws Exception {
        String projectId = "flow-next-scene-after-download";
        ProjectRepository repo = createProject(projectId, 4);
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.stayOnDetailAfterDownload = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 3000L), 100L, 500L, 500L, 10L, true);
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(outcome.waitingReason + ": " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(4, driver.countClicksMatching("Generate"));
        assertEquals(3, driver.countClicksMatching("+ New"));
        assertEquals(6, driver.handoffBackCount);
        assertEquals("Animate scene 2 river boat", driver.enteredPrompts.get(1));
        assertEquals("Animate scene 3 sunset mountain", driver.enteredPrompts.get(2));
        JSONObject report = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(4, report.getInt("verifiedVideos"));
        assertEquals(4, report.getInt("completedScenes"));
    }

    @Test
    public void resumeSceneTwoFromOldVideoDetailPreservesVerifiedSceneOne() throws Exception {
        String projectId = "flow-resume-next-scene-after-download";
        ProjectRepository repo = createProject(projectId, 2);
        addVerifiedClip(repo, projectId, 1);
        File first = repo.resolveArtifactFile(projectId, "artifacts/clips/scene_0001.mp4");
        String originalHash = ProjectRepository.computeSha256Hex(first);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("googleFlowLastImportedScene", 1);
            art.put("googleFlowCurrentScene", 2);
            art.put("googleFlowCheckpoint", "IMAGE_PUBLISHED");
            art.put("googleFlowActiveProjectTitleScene", 1);
            art.put("googleFlowActiveProjectTitle", "Dec 19, 07:25 pm");
        });
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.state = FakeScriptedDriver.ScreenState.VIDEO_DETAIL;
        driver.activeSceneCounter = 1;
        driver.stayOnDetailAfterDownload = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 3000L), 100L, 500L, 500L, 10L, true);
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(outcome.waitingReason + ": " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.countClicksMatching("Generate"));
        assertEquals(1, driver.countClicksMatching("+ New"));
        assertEquals(2, driver.handoffBackCount);
        assertEquals(Collections.singletonList("Animate scene 2 river boat"), driver.enteredPrompts);
        assertEquals(originalHash, ProjectRepository.computeSha256Hex(first));
        assertEquals(2, GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId)).getInt("verifiedVideos"));
    }

    @Test
    public void blockedBackFromOldDetailDoesNotGenerateOrOverwriteCompletedClip() throws Exception {
        String projectId = "flow-next-scene-blocked-back";
        ProjectRepository repo = createProject(projectId, 2);
        addVerifiedClip(repo, projectId, 1);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("googleFlowLastImportedScene", 1));
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.state = FakeScriptedDriver.ScreenState.VIDEO_DETAIL;
        driver.stayOnDetailAfterDownload = true;
        driver.blockHandoffBack = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 3000L), 50L, 300L, 300L, 10L, true);
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("FLOW_NEXT_SCENE_HANDOFF_FAILED", outcome.waitingReason);
        assertEquals(0, driver.countClicksMatching("Generate"));
        assertEquals(1, driver.handoffBackCount);
        assertEquals(1, GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId)).getInt("verifiedVideos"));
    }

    // 8 & 9. Download validation + SHA-256 read-back verification fails closed if corrupted
    @Test
    public void scenario08_09_readBackVerificationRejectsCorruptClipFile() throws Exception {
        String projectId = "flow-corrupt-clip";
        ProjectRepository repo = createProject(projectId, 1);
        FakeScriptedDriver driver = new FakeScriptedDriver();
        FakeClipImporter corruptImporter = new FakeClipImporter(repo, 4000L);
        corruptImporter.corruptAfterImport = true;

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            corruptImporter, 50L, 400L, 400L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("FLOW_CLIP_READBACK_VERIFY_FAILED", outcome.waitingReason);

        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        JSONObject report = GoogleFlowSceneModels.buildFlowReport(artifacts);
        assertEquals(1, report.getInt("failedScenes"));
        assertEquals(0, report.getInt("completedScenes"));
    }

    // 10 & 11. Pause & Resume mid-scene at GENERATION_STARTED never double-clicks Generate
    @Test
    public void scenario10_11_resumeMidSceneResumesDownloadWithoutDuplicateGenerateClick() throws Exception {
        String projectId = "flow-resume-midscene";
        ProjectRepository repo = createProject(projectId, 2);

        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("googleFlowStage", "GENERATION_STARTED");
            art.put("googleFlowStageScene", 1);
            art.put("googleFlowGenerationRequestedAtMs", System.currentTimeMillis() - 1000L);
        });
        GoogleFlowSceneModels.updateSceneState(
            repo, projectId, 1, SceneState.GENERATING, "", "", System.currentTimeMillis() - 1000L, null
        );

        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.startInVideoLibraryReadyMode = true;
        FakeClipImporter clipImporter = new FakeClipImporter(repo, 5000L);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            clipImporter, 50L, 400L, 400L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(1, driver.enteredPrompts.size());
        assertEquals("Animate scene 2 river boat", driver.enteredPrompts.get(0));
        assertEquals(1, driver.countClicksMatching("Generate"));

        JSONObject report = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(2, report.getInt("completedScenes"));
    }

    @Test
    public void resumeStaleDownloadMenuReopensOriginalProjectNotNewest() throws Exception {
        String projectId = "flow-download-home-recovery";
        ProjectRepository repo = createProject(projectId, 1);
        java.util.Calendar created = java.util.Calendar.getInstance();
        created.set(2026, java.util.Calendar.DECEMBER, 19, 19, 26, 32);
        created.set(java.util.Calendar.MILLISECOND, 0);
        final long generation = created.getTimeInMillis();
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("googleFlowStage", "VIDEO_MENU_OPEN");
            art.put("googleFlowStageScene", 1);
            art.put("googleFlowCheckpoint", "VIDEO_READY");
            art.put("googleFlowGenerationRequestedAtMs", generation);
            art.put("googleFlowActiveProjectTitle", "Dec 19, 08:43 pm");
        });
        GoogleFlowSceneModels.updateSceneState(repo, projectId, 1, SceneState.GENERATING, "", "", generation, null);
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.state = FakeScriptedDriver.ScreenState.HOME;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 5000L), 50L, 400L, 400L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.countClicksMatching("Dec 19, 07:25 pm"));
        assertEquals(0, driver.countClicksMatching("Dec 19, 08:43 pm"));
        assertEquals(0, driver.countClicksMatching("Generate"));
        assertEquals(0, driver.countClicksMatching("+ New"));
        assertEquals(1, java.util.Collections.frequency(driver.clickedViewIds, "menu_download"));
        assertEquals(1, java.util.Collections.frequency(driver.clickedViewIds, "dialog_download_btn"));
        assertEquals(1, GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId)).getInt("completedScenes"));
    }

    @Test
    public void resumeFromSplashUsesVisibleProjectDateWhenAccessibilityOmitsRows() throws Exception {
        String projectId = "flow-download-loading-ocr";
        ProjectRepository repo = createProject(projectId, 1);
        java.util.Calendar created = java.util.Calendar.getInstance();
        created.set(2026, java.util.Calendar.DECEMBER, 19, 19, 26, 32);
        final long generation = created.getTimeInMillis();
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("googleFlowStage", "VIDEO_MENU_OPEN");
            art.put("googleFlowStageScene", 1);
            art.put("googleFlowCheckpoint", "VIDEO_READY");
            art.put("googleFlowGenerationRequestedAtMs", generation);
        });
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.state = FakeScriptedDriver.ScreenState.HOME;
        driver.hiddenHomeRows = true;
        driver.loadingHomePolls = 2;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 5000L), 100L, 400L, 400L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.visualProjectTaps);
        assertEquals(0, driver.countClicksMatching("Generate"));
        assertEquals(0, driver.countClicksMatching("+ New"));
        assertEquals(1, java.util.Collections.frequency(driver.clickedViewIds, "menu_download"));
    }

    @Test
    public void recordingPathUsesVisualVideoBadgeThenActualMenuAndResolutionDialog() throws Exception {
        String projectId = "flow-real-recording-download";
        ProjectRepository repo = createProject(projectId, 1);
        java.util.Calendar created = java.util.Calendar.getInstance();
        created.set(2026, java.util.Calendar.DECEMBER, 19, 19, 26, 32);
        final long generation = created.getTimeInMillis();
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("googleFlowStage", "VIDEO_MENU_OPEN");
            art.put("googleFlowStageScene", 1);
            art.put("googleFlowCheckpoint", "VIDEO_READY");
            art.put("googleFlowGenerationRequestedAtMs", generation);
        });
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.state = FakeScriptedDriver.ScreenState.HOME;
        driver.hiddenHomeRows = true;
        driver.nativeRecordingUi = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(true),
            (src, sn) -> null, new FakeClipImporter(repo, 5000L), 100L, 400L, 400L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.visualProjectTaps);
        assertEquals(Arrays.asList("video", "more", "menu-download", "dialog-download"), driver.visualDownloadTaps);
        assertEquals(0, driver.countClicksMatching("Generate"));
        assertFalse(driver.clickedViewIds.contains("project_overflow"));
    }

    @Test
    public void readyDetailWithoutOcrModel_downloadsExistingClipUsingVerifiedToolbar() throws Exception {
        String projectId="flow-ready-detail-no-model";
        ProjectRepository repo=createProject(projectId,1);
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("googleFlowStage","VIDEO_DETAIL_OPEN");
            art.put("googleFlowStageScene",1);
            art.put("googleFlowCheckpoint","VIDEO_READY");
            art.put("googleFlowGenerationRequestedAtMs",System.currentTimeMillis()-1000);
        });
        FakeScriptedDriver driver=new FakeScriptedDriver();
        driver.state=FakeScriptedDriver.ScreenState.VIDEO_DETAIL;
        driver.nativeRecordingUi=true;
        driver.hiddenDetailModel=true;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe()),grantedController(true),(src,sn)->null,
            new FakeClipImporter(repo,5000L),100L,400L,400L,10L,true);
        StepOutcome result=automation.execute(projectId);
        assertEquals(result.waitingReason+" / "+result.detail,StepOutcome.Type.COMPLETED,result.type);
        assertEquals(Arrays.asList("more","menu-download","dialog-download"),driver.visualDownloadTaps);
        assertEquals(0,driver.countClicksMatching("Generate"));
    }

    @Test
    public void newlyGeneratedDetailWaitsForDelayedToolbarThenDownloadsWithoutRegeneration() throws Exception {
        String projectId="flow-delayed-detail-toolbar";
        ProjectRepository repo=createProject(projectId,2);
        addVerifiedClip(repo,projectId,1);
        String originalHash=ProjectRepository.computeSha256Hex(repo.resolveArtifactFile(projectId,"artifacts/clips/scene_0001.mp4"));
        repo.updateWorkflowArtifacts(projectId,art->{
            art.put("googleFlowLastImportedScene",1);
            art.put("googleFlowStage","VIDEO_DETAIL_OPEN");
            art.put("googleFlowStageScene",2);
            art.put("googleFlowCheckpoint","VIDEO_READY");
            art.put("googleFlowGenerationRequestedAtMs",System.currentTimeMillis()-1000);
        });
        FakeScriptedDriver driver=new FakeScriptedDriver();
        driver.state=FakeScriptedDriver.ScreenState.VIDEO_DETAIL;
        driver.nativeRecordingUi=true;
        driver.hiddenDetailModel=true;
        driver.detailVisualDelay=3;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe()),grantedController(true),(src,sn)->null,
            new FakeClipImporter(repo,5000L),100L,4000L,400L,10L,true);
        StepOutcome result=automation.execute(projectId);
        assertEquals(result.waitingReason+" / "+result.detail,StepOutcome.Type.COMPLETED,result.type);
        assertEquals(Arrays.asList("more","menu-download","dialog-download"),driver.visualDownloadTaps);
        assertEquals(0,driver.countClicksMatching("Generate"));
        assertEquals(originalHash,ProjectRepository.computeSha256Hex(repo.resolveArtifactFile(projectId,"artifacts/clips/scene_0001.mp4")));
        assertEquals(2,GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId)).getInt("verifiedVideos"));
    }

    @Test
    public void guardedPromptKeepsSavedMotionAndLocksExactHindiAndSparseBackground() {
        String saved="Reveal existing amount ₹1 से 3 लाख, then original water icons.";
        String guarded=FlowOutputQualityPolicy.guardedPrompt(saved);
        assertTrue(guarded.contains(saved));
        assertTrue(guarded.contains("locked raster patch"));
        assertTrue(guarded.contains("No additional dots"));
        assertTrue(guarded.contains("No voice or music"));
        assertTrue(guarded.contains("Full 16:9 frame"));
    }

    @Test
    public void landscapeDetailPixelToolbar_rejectsPopupAndUnrelatedEllipsis() {
        final int w=1080,h=2400;
        FlowDownloadVisualControls.Pixels scene=(x,y)->{
            int g=0;
            if((x>=40&&x<160||x>=900&&x<1020)&&y>=124&&y<244) g=16;
            if(Math.abs(x-960)<=4 && (Math.abs(y-169)<=4 || Math.abs(y-184)<=4 || Math.abs(y-199)<=4)) g=233;
            // Same measured toolbar geometry as the recording, synthetic glyphs only.
            if(x>=81&&x<=119&&y>=165&&y<=202
                && (Math.abs(y-184)<=2 || Math.abs(Math.abs(y-184)-(x-81))<=2)) g=233;
            if(y>=873&&y<1481)g=245;
            if(x>=40&&x<1040&&y>=2110&&y<2250)g=16;
            if(x>=470&&x<590&&y>=2167&&y<2193&&(x%7<3))g=232;
            return g*0x010101;
        };
        int[] hit=FlowDownloadVisualControls.landscapeDetailOverflow(scene,w,h);
        assertNotNull(hit);
        assertTrue(Math.abs(hit[0]-960)<=10 && Math.abs(hit[1]-184)<=10);
        assertNull(FlowDownloadVisualControls.landscapeDetailOverflow((x,y)->
            x>550&&y>340&&y<810?0x252525:scene.get(x,y),w,h));
        assertNull(FlowDownloadVisualControls.landscapeDetailOverflow((x,y)->
            y>=800&&y<1600?0:scene.get(x,y),w,h));
        assertNotNull(FlowDownloadVisualControls.landscapeDetailOverflow((x,y)->
            y>=1170&&y<=1182?0:scene.get(x,y),w,h));
    }

    @Test
    public void mergedDateLabelsUseBothFieldsAndUnicodeSpaces() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 19, 19, 26, 32);
        List<UiElementInfo> home = Arrays.asList(
            el("brand", "TextView", "", "Google Flow", false, false, false, true, 0, 0, 700, 100),
            el("projects", "TextView", "", "Projects", false, false, false, true, 20, 300, 500, 400),
            el("row", "View", "Dec 19, 07:25\u202fpm, 1 video, 1 image", "Project", true, false, false, true, 20, 500, 500, 650),
            el("row", "View", "Dec 19, 08:43 pm", "Project", true, false, false, true, 20, 800, 500, 950)
        );
        FlowDownloadRecovery.ProjectChoice match = FlowDownloadRecovery.findProject(home, "", "", cal.getTimeInMillis());
        assertNotNull(match);
        assertEquals("Dec 19, 07:25 pm", match.title);
        assertEquals("", FlowDownloadRecovery.extractDateTitle("Dec 19, 07:25 pm Dec 19, 08:43 pm"));
    }

    @Test
    public void ambiguousLegacyProjectNeverClicksUnrelatedProject() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 19, 19, 26, 32);
        List<UiElementInfo> home = Arrays.asList(
            el("brand", "TextView", "", "Google Flow", false, false, false, true, 0, 0, 700, 100),
            el("projects", "TextView", "", "Projects", false, false, false, true, 20, 300, 500, 400),
            el("row", "TextView", "", "Dec 19, 07:25 pm", true, false, false, true, 20, 500, 500, 650),
            el("row", "TextView", "", "Dec 19, 07:25 pm", true, false, false, true, 20, 800, 500, 950)
        );
        assertNull(FlowDownloadRecovery.findProject(home, "", "", cal.getTimeInMillis()));
        assertNull(FlowDownloadRecovery.findProject(home, "Dec 19, 07:25 pm", "", cal.getTimeInMillis()));
        assertNull(FlowDownloadRecovery.uniqueVideoTile(home, true));
    }

    // 12. App restart recovery preserves mid-scene progress & TaskEngine recovers WAITING_USER/PAUSED
    @Test
    public void scenario12_appRestartRecoveryRestoresPausedTaskAndCompletedClips() throws Exception {
        File tasksDir = tempFolder.newFolder("flow_restart_tasks");
        String projectId = "flow-restart";
        ProjectRepository repo = createProject(projectId, 2);
        addVerifiedClip(repo, projectId, 1);

        TaskStateStore store1 = new TaskStateStore(tasksDir);
        TaskEngine engine1 = new TaskEngine(store1, (task, step) ->
            StepOutcome.waitingUser("Waiting Scene 2", "FLOW_GENERATION_STARTED", "Resume"),
            10L
        );
        TaskRecord task = engine1.enqueueYouTubeProductionTask(projectId);
        Thread.sleep(100L);
        assertEquals(TaskState.WAITING_USER, engine1.getSnapshot().currentTask.state);
        engine1.shutdown();

        TaskEngine engine2 = new TaskEngine(new TaskStateStore(tasksDir), (task2, step2) ->
            StepOutcome.completed("Done"),
            10L
        );
        TaskSnapshot restored = engine2.getSnapshot();
        assertNotNull(restored.currentTask);
        assertEquals(task.taskId, restored.currentTask.taskId);
        assertEquals(TaskState.WAITING_USER, restored.currentTask.state);
        engine2.shutdown();

        JSONObject report = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(1, report.getInt("completedScenes"));
        assertEquals(1, report.getInt("pendingScenes"));
    }

    // 14. Retry Failed Scene & Explicit Skip Confirmation
    @Test
    public void scenario14_retryAndExplicitConfirmedSkipBehavior() throws Exception {
        String projectId = "flow-retry-skip";
        ProjectRepository repo = createProject(projectId, 2);
        GoogleFlowSceneModels.updateSceneState(
            repo, projectId, 1, SceneState.FAILED, "FLOW_DOWNLOAD_NOT_FOUND", "Timed out", null, null
        );

        assertFalse(GoogleFlowSceneModels.markSceneSkipped(repo, projectId, 1, false));
        assertFalse(GoogleFlowSceneModels.isSceneSkipped(repo.loadWorkflowArtifacts(projectId), 1));

        assertTrue(GoogleFlowSceneModels.prepareSceneRetry(repo, projectId, 1));
        JSONObject afterRetry = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(0, afterRetry.getInt("failedScenes"));
        assertEquals(2, afterRetry.getInt("pendingScenes"));

        assertTrue(GoogleFlowSceneModels.markSceneSkipped(repo, projectId, 1, true));
        FakeScriptedDriver driver = new FakeScriptedDriver();
        driver.activeSceneCounter = 1; // Scene 1 is skipped; next picker request is Scene 2.
        FakeClipImporter clipImporter = new FakeClipImporter(repo, 6000L);
        StepOutcome outcome = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            clipImporter, 50L, 400L, 400L, 10L, true
        ).execute(projectId);

        assertEquals(
            "Unexpected outcome: code=" + outcome.waitingReason + ", detail=" + outcome.detail,
            StepOutcome.Type.COMPLETED,
            outcome.type
        );
        assertEquals(1, driver.enteredPrompts.size());
        assertEquals("Animate scene 2 river boat", driver.enteredPrompts.get(0));

        JSONObject finalReport = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(1, finalReport.getInt("completedScenes"));
        assertEquals(1, finalReport.getInt("skippedScenes"));
        assertEquals(0, finalReport.getInt("pendingScenes"));
    }

    // 15. Failure handling: Missing permission, Not Installed, Login/CAPTCHA, Transient Network Retry
    @Test
    public void scenario15_failureModesReturnActionableWaitingOrRetryableOutcomes() throws Exception {
        String projectId = "flow-failures";
        ProjectRepository repo = createProject(projectId, 1);

        FakeScriptedDriver driver = new FakeScriptedDriver();
        StepOutcome noPerm = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(false),
            (src, sn) -> null,
            null, 50L, 200L, 200L, 10L, false
        ).execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, noPerm.type);
        assertEquals("MEDIA_PERMISSION_REQUIRED", noPerm.waitingReason);

        driver.verifiedPackage = "";
        driver.launchResult = false;
        StepOutcome notInstalled = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            null, 50L, 200L, 200L, 10L, false
        ).execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, notInstalled.type);
        assertEquals("GOOGLE_FLOW_NOT_INSTALLED", notInstalled.waitingReason);

        driver.verifiedPackage = JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        driver.launchResult = true;
        driver.forcedScreen = Collections.singletonList(
            new UiElementInfo("sign_in_btn", "Button", "", "Sign in with Google", true, false, false, true)
        );
        StepOutcome auth = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            null, 50L, 200L, 200L, 10L, false
        ).execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, auth.type);
        assertEquals("LOGIN_OR_CAPTCHA_REQUIRED", auth.waitingReason);

        driver.forcedScreen = Collections.singletonList(
            new UiElementInfo("err_banner", "TextView", "", "No internet connection. Retry.", false, false, false, true)
        );
        StepOutcome netErr = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(true),
            (src, sn) -> null,
            null, 50L, 200L, 200L, 10L, false
        ).execute(projectId);
        assertEquals(StepOutcome.Type.RETRYABLE_ERROR, netErr.type);
    }

    // --- Test Fixtures ---

    private ProjectRepository createProject(String projectId, int sceneCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": यह परीक्षण दृश्य ").append(i).append(" है।");
        }
        ProjectResult saved = repo.saveProject(
            projectId,
            "Flow Master Test",
            script.toString(),
            "voice.mp3",
            "audio/mpeg",
            "TEST-AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        assertEquals(sceneCount, scenes.size());
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes);
        repo.saveWorkflowArtifacts(projectId, artifacts);

        String[] animNames = new String[]{
            "Animate scene 1 hero walk",
            "Animate scene 2 river boat",
            "Animate scene 3 sunset mountain"
        };
        repo.updateWorkflowArtifacts(projectId, current -> {
            JSONArray imgPrompts = new JSONArray();
            JSONArray animPrompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= sceneCount; i++) {
                imgPrompts.put("Image prompt for scene " + i);
                animPrompts.put(animNames[(i - 1) % animNames.length]);
                try {
                    File img = repo.resolveArtifactFile(projectId, "artifacts/images/scene_" + i + ".png");
                    if (img.getParentFile() != null) img.getParentFile().mkdirs();
                    Files.write(img.toPath(), ("png-bytes-" + i).getBytes(StandardCharsets.UTF_8));
                    images.put(new JSONObject()
                        .put("sceneNumber", i)
                        .put("fileName", "scene_" + i + ".png")
                        .put("relativePath", "artifacts/images/scene_" + i + ".png")
                        .put("sha256", ProjectRepository.computeSha256Hex(img))
                    );
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            current.put("chatgptImagePrompts", imgPrompts);
            current.put("chatgptImagePromptsVerified", true);
            current.put("chatgptAnimationPrompts", animPrompts);
            current.put("chatgptAnimationPromptsVerified", true);
            current.put("generatedImages", images);
        });
        return repo;
    }

    private void addVerifiedClip(ProjectRepository repo, String projectId, int sceneNumber) throws Exception {
        String rel = "artifacts/clips/scene_" + String.format(java.util.Locale.US, "%04d.mp4", sceneNumber);
        File f = repo.resolveArtifactFile(projectId, rel);
        if (f.getParentFile() != null) f.getParentFile().mkdirs();
        Files.write(f.toPath(), ("mp4-bytes-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
        String sha = ProjectRepository.computeSha256Hex(f);
        repo.updateWorkflowArtifacts(projectId, art -> {
            JSONArray clips = art.optJSONArray("generatedClips");
            if (clips == null) clips = new JSONArray();
            clips.put(new JSONObject()
                .put("sceneNumber", sceneNumber)
                .put("fileName", f.getName())
                .put("relativePath", rel)
                .put("sizeBytes", f.length())
                .put("sha256", sha)
                .put("verifiedAtMs", System.currentTimeMillis()));
            art.put("generatedClips", clips);
        });
    }

    private static MediaPermissionController grantedController(final boolean videoGranted) {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return videoGranted ? PermissionStatus.FULL_GRANTED : PermissionStatus.DENIED;
            }

            @Override
            public boolean requestPermission() {
                return false;
            }

            @Override
            public boolean hasWorkflowVideoPermission() {
                return videoGranted;
            }
        };
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override
        public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1080, 1920, "image/png", "ok");
        }

        @Override
        public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 5000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;
        private final long clipDurationMs;
        boolean corruptAfterImport = false;

        FakeClipImporter(ProjectRepository repo, long clipDurationMs) {
            this.repo = repo;
            this.clipDurationMs = clipDurationMs;
        }

        @Override
        public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
            return new MediaStoreVideoScanner.Baseline(1000L, Collections.emptySet());
        }

        @Override
        public ImportResult waitAndImport(
            String projectId, int sceneNumber, MediaStoreVideoScanner.Baseline baseline, long timeoutMs
        ) {
            try {
                String fileName = String.format(java.util.Locale.US, "scene_%04d.mp4", sceneNumber);
                File f = repo.resolveArtifactFile(projectId, "artifacts/clips/" + fileName);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                Files.write(f.toPath(), ("verified-mp4-scene-" + sceneNumber + "-dur-" + clipDurationMs).getBytes(StandardCharsets.UTF_8));
                String sha = ProjectRepository.computeSha256Hex(f);
                if (corruptAfterImport) {
                    Files.write(f.toPath(), new byte[0]);
                } else {
                    repo.updateWorkflowArtifacts(projectId, art -> {
                        JSONArray clips = art.optJSONArray("generatedClips");
                        if (clips == null) clips = new JSONArray();
                        clips.put(new JSONObject()
                            .put("sceneNumber", sceneNumber)
                            .put("relativePath", "artifacts/clips/" + fileName)
                            .put("fileName", fileName)
                            .put("sizeBytes", f.length())
                            .put("sha256", sha)
                            .put("verifiedAtMs", System.currentTimeMillis()));
                        art.put("generatedClips", clips);
                    });
                }
                return GoogleFlowClipImportService.success("Imported scene " + sceneNumber, f, sha);
            } catch (Exception e) {
                return GoogleFlowClipImportService.failure("IMPORT_TEST_ERROR", e.getMessage());
            }
        }
    }

    private static final class FakeScriptedDriver implements AutomationDriver {
        enum ScreenState {
            HOME,
            PROJECT_LIBRARY,
            COMPOSER_EMPTY,
            MEDIA_SHEET,
            PICKER,
            COMPOSER_ATTACHED,
            GENERATING,
            VIDEOS_TAB,
            VIDEO_DETAIL,
            VIDEO_MENU,
            DOWNLOAD_DIALOG
        }

        ScreenState state = ScreenState.COMPOSER_EMPTY;
        boolean startInVideoLibraryReadyMode = false;
        boolean hiddenHomeRows = false;
        boolean nativeRecordingUi = false;
        boolean hiddenDetailModel = false;
        int detailVisualDelay = 0;
        boolean stayOnDetailAfterDownload = false;
        boolean blockHandoffBack = false;
        int handoffBackCount = 0;
        final List<String> visualDownloadTaps = new ArrayList<>();

        @Override public boolean supportsAdaptiveUiActions() { return nativeRecordingUi; }
        @Override public boolean supportsFlowVisualDownloadNavigation() { return nativeRecordingUi; }
        int loadingHomePolls = 0;
        int visualProjectTaps = 0;
        boolean includeDurationControls = false;
        boolean launchResult = true;
        String verifiedPackage = JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        List<UiElementInfo> forcedScreen = null;

        final List<String> enteredPrompts = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<String> clickedViewIds = new ArrayList<>();
        int activeSceneCounter = 0;

        int countClicksMatching(String needle) {
            int count = 0;
            for (String s : clickedLabels) {
                if (needle.equalsIgnoreCase(s)) count++;
            }
            return count;
        }

        @Override
        public boolean isAccessibilityRegistered() { return true; }

        @Override
        public boolean isAccessibilityConnected() { return true; }

        @Override
        public boolean launchApp(String targetAlias) {
            if (!launchResult) return false;
            if (startInVideoLibraryReadyMode) {
                state = ScreenState.VIDEOS_TAB;
                activeSceneCounter = Math.max(1, activeSceneCounter);
                startInVideoLibraryReadyMode = false;
            }
            return "google_flow".equals(targetAlias);
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) { return false; }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (forcedScreen != null) {
                return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW, forcedScreen);
            }
            if ("file_picker".equals(targetAlias) && state == ScreenState.PICKER) {
                String expectedName = String.format(java.util.Locale.US, "JARVIS_Flow_Scene_%04d.png", Math.max(1, activeSceneCounter));
                List<UiElementInfo> picker = Arrays.asList(
                    el("picker_other", "FrameLayout", "JARVIS_Flow_Scene_0099.png", "", true, false, false, true, 0, 100, 300, 350),
                    el("picker_card", "FrameLayout", "", "", true, false, false, true, 320, 100, 620, 350),
                    el("picker_label", "TextView", "", expectedName, false, false, false, true, 330, 300, 610, 340)
                );
                return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_MEDIA_PICKER, picker);
            }

            List<UiElementInfo> list = new ArrayList<>();
            if (includeDurationControls) {
                list.add(new UiElementInfo("duration_selector", "Button", "Duration", "Duration", true, false, false, true));
                list.add(new UiElementInfo("duration_4s_chip", "Button", "4s", "4s", true, false, false, true));
                list.add(new UiElementInfo("duration_6s_chip", "Button", "6s", "6s", true, false, false, true));
                list.add(new UiElementInfo("duration_8s_chip", "Button", "8s", "8s", true, false, false, true));
            }
            switch (state) {
                case HOME:
                    if (loadingHomePolls > 0) { loadingHomePolls--; break; }
                    list.add(el("brand", "TextView", "", "Google Flow", false, false, false, true, 20, 40, 900, 110));
                    list.add(el("projects", "TextView", "", "Projects", false, false, false, true, 20, 400, 500, 480));
                    list.add(el("new", "Button", "", "+ New", true, false, false, true, 700, 400, 1000, 480));
                    if (hiddenHomeRows) break;
                    list.add(el("project_title", "TextView", "", "Dec 19, 08:43 pm", true, false, false, true, 20, 600, 800, 690));
                    list.add(el("project_title", "TextView", "", "Dec 19, 07:25 pm", true, false, false, true, 20, 900, 800, 990));
                    list.add(el("project_title", "TextView", "", "Dec 19, 07:22 pm", true, false, false, true, 20, 1200, 800, 1290));
                    break;
                case PROJECT_LIBRARY:
                    list.add(el("project_title", "TextView", "", "Dec 19, 07:25 pm", false, false, false, true, 100, 40, 800, 110));
                    list.add(el("all_tab", "Button", "", "All", true, false, false, true, 10, 150, 150, 220));
                    list.add(el("images_tab", "Button", "", "Images", true, false, false, true, 170, 150, 350, 220));
                    list.add(el("videos_tab", "Button", "", "Videos", true, false, false, true, 370, 150, 550, 220));
                    list.add(el("project_overflow", "Button", "More options", "", true, false, false, true, 880, 40, 980, 110));
                    break;
                case COMPOSER_EMPTY:
                    list.add(el("flow_prompt", "EditText", "Prompt", "Enter prompt", true, true, false, true, 10, 400, 900, 500));
                    list.add(el("add_media_btn", "Button", "Add media", "Add media", true, false, false, true, 10, 520, 200, 590));
                    list.add(el("generate_btn", "Button", "Generate", "Generate", true, false, false, true, 700, 520, 950, 590));
                    list.add(el("videos_tab", "Button", "Videos", "Videos", true, false, false, true, 500, 50, 750, 120));
                    break;
                case MEDIA_SHEET:
                    list.add(el("images_source_row", "LinearLayout", "", "", true, false, false, true, 20, 800, 400, 880));
                    list.add(el("images_source_label", "TextView", "", "Images", false, false, false, true, 40, 810, 200, 870));
                    break;
                case COMPOSER_ATTACHED:
                    list.add(el("flow_prompt", "EditText", "Prompt", "Enter prompt", true, true, false, true, 10, 400, 900, 500));
                    list.add(el("remove_media_btn", "ImageButton", "Remove media", "", true, false, false, true, 40, 320, 110, 390));
                    list.add(el("generate_btn", "Button", "Generate", "Generate", true, false, false, true, 700, 520, 950, 590));
                    break;
                case GENERATING:
                    state = ScreenState.VIDEOS_TAB;
                    list.add(new UiElementInfo("gen_status", "TextView", "", "Generating video...", false, false, false, true));
                    break;
                case VIDEOS_TAB:
                    list.add(el("videos_tab", "Button", "Videos", "Videos", true, false, false, true, 500, 50, 750, 120));
                    list.add(el("video_tile_card", "FrameLayout", "Video result 1", "", true, false, false, true, 20, 180, 480, 600));
                    break;
                case VIDEO_DETAIL:
                    if (nativeRecordingUi) break;
                    list.add(el("more_options_btn", "ImageButton", "More options", "", true, false, false, true, 880, 40, 980, 120));
                    break;
                case VIDEO_MENU:
                    if (nativeRecordingUi) break;
                    list.add(el("menu_download", "TextView", "Download", "Download", true, false, false, true, 600, 200, 960, 280));
                    break;
                case DOWNLOAD_DIALOG:
                    if (nativeRecordingUi) break;
                    list.add(el("dialog_download_btn", "Button", "Download", "Download", true, false, false, true, 600, 700, 900, 780));
                    break;
                default:
                    break;
            }
            return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW, list);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            enteredPrompts.add(inputText);
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            String label = !contentDesc.isEmpty() ? contentDesc : (!text.isEmpty() ? text : viewId);
            clickedLabels.add(label);
            clickedViewIds.add(viewId != null ? viewId : "");

            if (state == ScreenState.HOME && "+ New".equals(label)) {
                state = ScreenState.COMPOSER_EMPTY;
            } else if (state == ScreenState.HOME && "Dec 19, 07:25 pm".equals(label)) {
                state = ScreenState.PROJECT_LIBRARY;
            } else if ("add_media_btn".equals(viewId) || "Add media".equalsIgnoreCase(label)) {
                activeSceneCounter++;
                state = ScreenState.MEDIA_SHEET;
            } else if ("images_source_label".equals(viewId) || "Images".equalsIgnoreCase(label)) {
                state = ScreenState.PICKER;
            } else if ("picker_label".equals(viewId) || label.startsWith("JARVIS_Flow_Scene_")) {
                state = ScreenState.COMPOSER_ATTACHED;
            } else if ("generate_btn".equals(viewId) || "Generate".equalsIgnoreCase(label)) {
                state = ScreenState.GENERATING;
            } else if ("videos_tab".equals(viewId) || "Videos".equalsIgnoreCase(label)) {
                state = ScreenState.VIDEOS_TAB;
            } else if ("video_tile_card".equals(viewId) || "Video result 1".equalsIgnoreCase(label)) {
                state = ScreenState.VIDEO_DETAIL;
            } else if ("more_options_btn".equals(viewId) || "More options".equalsIgnoreCase(label)) {
                state = ScreenState.VIDEO_MENU;
            } else if ("menu_download".equals(viewId)) {
                state = ScreenState.DOWNLOAD_DIALOG;
            } else if ("dialog_download_btn".equals(viewId) || "Download".equalsIgnoreCase(label)) {
                state = stayOnDetailAfterDownload ? ScreenState.VIDEO_DETAIL : ScreenState.COMPOSER_EMPTY;
            }
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome inspectFlowNavigationVisual() {
            if (nativeRecordingUi && state != ScreenState.HOME) {
                List<UiElementInfo> result = new ArrayList<>();
                switch (state) {
                    case PROJECT_LIBRARY:
                        result.addAll(inspectScreen("google_flow").elements);
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Verified video play badge", true, false, false, true, 24, 448, 66, 490));
                        break;
                    case VIDEO_DETAIL:
                        if (detailVisualDelay > 0) { detailVisualDelay--; break; }
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", hiddenDetailModel
                            ? FlowDownloadRecovery.VERIFIED_DETAIL_TOOLBAR : "FLOW_VIDEO_MODEL", true, false, false, true, 180, 205, 430, 235));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "More options", true, false, false, true, 930, 154, 990, 214));
                        break;
                    case VIDEO_MENU:
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Rename", true, false, false, true, 600, 310, 900, 380));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Reuse prompt", true, false, false, true, 600, 430, 900, 500));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Download", true, false, false, true, 600, 660, 900, 720));
                        break;
                    case DOWNLOAD_DIALOG:
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Download video", true, false, false, true, 300, 940, 780, 1000));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Choose a resolution to download", true, false, false, true, 300, 1030, 780, 1080));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "720p Original size", true, false, false, true, 300, 1140, 780, 1180));
                        result.add(el("", FlowDownloadRecovery.VISUAL_NODE, "", "Download", true, false, false, true, 600, 1400, 800, 1450));
                        break;
                    default: break;
                }
                return ActionOutcome.inspection("recording OCR", JarvisAccessibilityService.PKG_GOOGLE_FLOW, result);
            }
            if (state != ScreenState.HOME || !hiddenHomeRows) return AutomationDriver.super.inspectFlowNavigationVisual();
            return ActionOutcome.inspection("visual", JarvisAccessibilityService.PKG_GOOGLE_FLOW, Arrays.asList(
                el("", FlowDownloadRecovery.VISUAL_NODE, "", "Google Flow", true, false, false, true, 20, 60, 300, 100),
                el("", FlowDownloadRecovery.VISUAL_NODE, "", "Projects", true, false, false, true, 20, 400, 200, 450),
                el("", FlowDownloadRecovery.VISUAL_NODE, "", "Dec 19, 08:43 pm", true, false, false, true, 400, 600, 800, 690),
                el("", FlowDownloadRecovery.VISUAL_NODE, "", "Dec 19, 07:25 pm", true, false, false, true, 400, 900, 800, 990),
                el("", FlowDownloadRecovery.VISUAL_NODE, "", "Dec 19, 07:22 pm", true, false, false, true, 400, 1200, 800, 1290)));
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            if (state == ScreenState.HOME && hiddenHomeRows && x >= 400 && x <= 800 && y >= 900 && y <= 990) {
                visualProjectTaps++;
                state = ScreenState.PROJECT_LIBRARY;
            } else if (nativeRecordingUi && state == ScreenState.PROJECT_LIBRARY && x < 100 && y > 400 && y < 540) {
                visualDownloadTaps.add("video"); state = ScreenState.VIDEO_DETAIL;
            } else if (nativeRecordingUi && state == ScreenState.VIDEO_DETAIL && x > 900 && y < 250) {
                visualDownloadTaps.add("more"); state = ScreenState.VIDEO_MENU;
            } else if (nativeRecordingUi && state == ScreenState.VIDEO_MENU && x > 600 && y > 660 && y < 720) {
                visualDownloadTaps.add("menu-download"); state = ScreenState.DOWNLOAD_DIALOG;
            } else if (nativeRecordingUi && state == ScreenState.DOWNLOAD_DIALOG && x > 600 && y > 1400 && y < 1450) {
                visualDownloadTaps.add("dialog-download"); state = ScreenState.COMPOSER_EMPTY;
            }
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            if (stayOnDetailAfterDownload && (state == ScreenState.VIDEO_DETAIL || state == ScreenState.PROJECT_LIBRARY)) {
                handoffBackCount++;
                if (!blockHandoffBack) state = state == ScreenState.VIDEO_DETAIL ? ScreenState.PROJECT_LIBRARY : ScreenState.HOME;
            }
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.capture("ok", targetAlias, "");
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return verifiedPackage;
        }
    }
}
