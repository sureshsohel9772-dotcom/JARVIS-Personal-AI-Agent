package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.GoogleFlowClipImportService.ImportResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.UiCheckHelper.FlowScreenState;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * Regression suite modeling the exact real-device Google Flow project screens reported on Android:
 * - EMPTY_PROJECT_SCREEN ("No assets yet", "Create one or upload from your gallery",
 *   "Dec 19, 12:28 pm", center Upload, bottom Search, bottom-center Create, bottom-right Upload)
 * - Delayed UI transition after + New click & stale HOME_SCREEN snapshot rejection
 * - Bottom-center Create -> CREATE_MENU -> Video route
 * - Dual Upload button fallback (center Upload -> delayed Photo Picker -> bottom-right Upload retry)
 * - Resume from PROJECT_READY reusing open project without duplicate + New clicks
 * - Stale Animate photo click recovery without premature FLOW_CREATE_OPEN_FAILED
 */
public class GoogleFlowProjectScreenRegressionTest {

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

    private static List<UiElementInfo> realEmptyProjectElements(boolean includeCreateButton) {
        List<UiElementInfo> els = new ArrayList<>();
        els.add(el("nav_back", "ImageButton", "Navigate up", "", true, false, false, true, 16, 80, 128, 192));
        els.add(el("project_title", "TextView", "", "Dec 19, 12:28 pm", false, false, false, true, 150, 100, 760, 172));
        els.add(el("more_options", "ImageButton", "More options", "", true, false, false, true, 940, 80, 1052, 192));
        els.add(el("empty_heading", "TextView", "", "No assets yet", false, false, false, true, 240, 760, 840, 840));
        els.add(el("empty_hint", "TextView", "", "Create one or upload from your gallery", false, false, false, true, 120, 855, 960, 920));
        els.add(el("center_upload_btn", "Button", "Upload", "Upload", true, false, false, true, 360, 960, 720, 1090));
        els.add(el("bottom_search_btn", "ImageButton", "Search", "", true, false, false, true, 48, 2060, 200, 2200));
        if (includeCreateButton) {
            els.add(el("bottom_create_btn", "Button", "Create", "Create", true, false, false, true, 360, 2050, 720, 2210));
        }
        els.add(el("bottom_upload_icon", "ImageButton", "Upload", "", true, false, false, true, 880, 2060, 1032, 2200));
        return els;
    }

    @Test
    public void classifiesRealEmptyProjectScreenAndExtractsTitleNeverAsHome() {
        List<UiElementInfo> emptyProject = realEmptyProjectElements(true);

        assertFalse("EMPTY_PROJECT_SCREEN must NEVER be classified as HOME_SCREEN",
            UiCheckHelper.isGoogleFlowHomeScreen(emptyProject));
        assertTrue(UiCheckHelper.isEmptyProjectScreen(emptyProject));
        assertTrue(UiCheckHelper.isProjectScreen(emptyProject));
        assertEquals(FlowScreenState.EMPTY_PROJECT_SCREEN,
            UiCheckHelper.classifyGoogleFlowScreenState(emptyProject, JarvisAccessibilityService.PKG_GOOGLE_FLOW));
        assertEquals("Dec 19, 12:28 pm", UiCheckHelper.extractFlowProjectTitle(emptyProject));
    }

    @Test
    public void detectsBottomCreateButtonAndOrderedDualUploadButtonsWithoutAmbiguity() {
        List<UiElementInfo> emptyProject = realEmptyProjectElements(true);

        UiElementInfo createBtn = UiCheckHelper.findFlowEmptyProjectCreateButton(emptyProject);
        assertNotNull(createBtn);
        assertEquals("bottom_create_btn", createBtn.viewId);
        assertEquals("Create", createBtn.text);

        List<UiElementInfo> uploads = UiCheckHelper.findFlowUploadButtons(emptyProject);
        assertEquals("Must return BOTH center and bottom-right Upload controls without failing on ambiguity",
            2, uploads.size());
        assertEquals("center_upload_btn", uploads.get(0).viewId);
        assertEquals("bottom_upload_icon", uploads.get(1).viewId);
    }

    @Test
    public void delayedProjectLoadingAndEmptyProjectCreateMenuRouteCompletesWithoutTouchingDuration() throws Exception {
        String projectId = "flow-empty-create-route";
        ProjectRepository repo = createProject(projectId, 1);
        ScriptedProjectFlowDriver driver = new ScriptedProjectFlowDriver(
            ScriptedProjectFlowDriver.Scenario.HOME_DELAYED_LOAD_TO_EMPTY_CREATE_MENU
        );
        List<LiveDiagnostics> diagnostics = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diagnostics.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue(driver.clickedViewIds.contains("new_project_btn"));
        assertTrue(driver.clickedViewIds.contains("bottom_create_btn"));
        assertTrue(driver.clickedViewIds.contains("menu_video_item"));
        assertFalse("Must NEVER click Home 'Animate photo' after opening project",
            driver.clickedViewIds.contains("home_animate_photo"));
        for (String clicked : driver.clickedLabels) {
            String lower = clicked.toLowerCase(Locale.ROOT);
            assertFalse("Duration control touched: " + clicked,
                lower.contains("4s") || lower.contains("6s") || lower.contains("8s") || lower.contains("duration"));
        }

        // Project title persisted for reuse on Resume
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        assertEquals("Dec 19, 12:28 pm", artifacts.optString("googleFlowActiveProjectTitle", ""));

        // Live telemetry actually recorded EMPTY_PROJECT_SCREEN & CREATE_MENU
        boolean sawEmpty = false;
        boolean sawCreateMenu = false;
        for (LiveDiagnostics d : diagnostics) {
            if ("EMPTY_PROJECT_SCREEN".equals(d.currentUiScreen)) sawEmpty = true;
            if ("CREATE_MENU".equals(d.currentUiScreen)) sawCreateMenu = true;
        }
        assertTrue("Telemetry must report EMPTY_PROJECT_SCREEN", sawEmpty);
        assertTrue("Telemetry must report CREATE_MENU", sawCreateMenu);
    }

    @Test
    public void resumeFromProjectReadyReusesOpenProjectWithoutDuplicateNewAndRecoversAlternateUploadAndDelayedPicker() throws Exception {
        String projectId = "flow-resume-project-ready-upload";
        ProjectRepository repo = createProject(projectId, 1);
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", GoogleFlowStepAutomation.CHECKPOINT_PROJECT_READY);
            data.put("googleFlowActiveProjectTitle", "Dec 19, 12:28 pm");
            data.put("googleFlowCurrentScene", 1);
        });

        ScriptedProjectFlowDriver driver = new ScriptedProjectFlowDriver(
            ScriptedProjectFlowDriver.Scenario.EMPTY_PROJECT_ALT_UPLOAD_DELAYED_PICKER_TO_ASSETS
        );

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            new FakeClipImporter(repo),
            150L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertFalse("Must NOT click + New when resuming an already open project",
            driver.clickedViewIds.contains("new_project_btn"));
        assertTrue("First tries center Upload", driver.clickedViewIds.contains("center_upload_btn"));
        assertTrue("Automatically retries alternate bottom-right Upload when center fails to open picker",
            driver.clickedViewIds.contains("bottom_upload_icon"));
        assertTrue("Opens uploaded asset from PROJECT_WITH_ASSETS",
            driver.clickedViewIds.contains("uploaded_scene_asset"));
        assertEquals(1, driver.enteredPrompts.size());
        assertEquals("Animate scene 1 hero walk", driver.enteredPrompts.get(0));
    }

    @Test
    public void staleHomeAnimatePhotoClickFailureRecoversIntoEmptyProjectWithoutPrematureError() throws Exception {
        String projectId = "flow-stale-home-recovery";
        ProjectRepository repo = createProject(projectId, 1);
        ScriptedProjectFlowDriver driver = new ScriptedProjectFlowDriver(
            ScriptedProjectFlowDriver.Scenario.STALE_HOME_CLICK_FAILS_THEN_EMPTY_PROJECT
        );

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            new FakeClipImporter(repo),
            150L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Must NOT fail prematurely with FLOW_CREATE_OPEN_FAILED: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue(driver.clickedViewIds.contains("bottom_create_btn"));
        assertTrue(driver.clickedViewIds.contains("menu_video_item"));
    }

    @Test
    public void classifiesProjectLoadingImageUploadingAndCreateMenuAccurately() {
        List<UiElementInfo> loading = Arrays.asList(
            el("loading_spinner", "ProgressBar", "", "", false, false, false, true, 480, 900, 600, 1020),
            el("loading_text", "TextView", "", "Creating project...", false, false, false, true, 300, 1050, 780, 1120)
        );
        assertEquals(FlowScreenState.PROJECT_LOADING,
            UiCheckHelper.classifyGoogleFlowScreenState(loading, JarvisAccessibilityService.PKG_GOOGLE_FLOW));

        List<UiElementInfo> uploading = Collections.singletonList(
            el("upload_status", "TextView", "", "Uploading image...", false, false, false, true, 300, 1050, 780, 1120)
        );
        assertEquals(FlowScreenState.IMAGE_UPLOADING,
            UiCheckHelper.classifyGoogleFlowScreenState(uploading, JarvisAccessibilityService.PKG_GOOGLE_FLOW));

        List<UiElementInfo> createMenu = Arrays.asList(
            el("create_menu_sheet", "LinearLayout", "", "", false, false, false, true, 0, 1200, 1080, 2200),
            el("menu_video_item", "Button", "Video", "Video", true, false, false, true, 60, 1400, 1020, 1520),
            el("menu_edit_video", "Button", "Edit video", "Edit video", true, false, false, true, 60, 1550, 1020, 1670)
        );
        assertEquals(FlowScreenState.CREATE_MENU,
            UiCheckHelper.classifyGoogleFlowScreenState(createMenu, JarvisAccessibilityService.PKG_GOOGLE_FLOW));
        UiElementInfo picked = UiCheckHelper.findFlowCreateMenuVideoAction(createMenu);
        assertNotNull(picked);
        assertEquals("menu_video_item", picked.viewId);
    }

    // --- Fixtures ---

    private ProjectRepository createProject(String projectId, int sceneCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": यह परीक्षण दृश्य ").append(i).append(" है।");
        }
        ProjectResult saved = repo.saveProject(
            projectId,
            "Flow Project Screen Regression",
            script.toString(),
            "voice.mp3",
            "audio/mpeg",
            "TEST-AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes);
        repo.saveWorkflowArtifacts(projectId, artifacts);

        repo.updateWorkflowArtifacts(projectId, current -> {
            JSONArray imgPrompts = new JSONArray();
            JSONArray animPrompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= sceneCount; i++) {
                imgPrompts.put("Image prompt for scene " + i);
                animPrompts.put("Animate scene " + i + " hero walk");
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

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return false; }
            @Override public boolean hasWorkflowVideoPermission() { return true; }
        };
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1080, 1920, "image/png", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 4000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;

        FakeClipImporter(ProjectRepository repo) {
            this.repo = repo;
        }

        @Override
        public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
            return new MediaStoreVideoScanner.Baseline(1000L, Collections.emptySet());
        }

        @Override
        public ImportResult waitAndImport(String projectId, int sceneNumber,
                MediaStoreVideoScanner.Baseline baseline, long timeoutMs) {
            try {
                String fileName = String.format(Locale.US, "scene_%04d.mp4", sceneNumber);
                File f = repo.resolveArtifactFile(projectId, "artifacts/clips/" + fileName);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                Files.write(f.toPath(), ("mp4-project-scene-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
                String sha = ProjectRepository.computeSha256Hex(f);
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
                return GoogleFlowClipImportService.success("Imported scene " + sceneNumber, f, sha);
            } catch (Exception e) {
                return GoogleFlowClipImportService.failure("IMPORT_ERROR", e.getMessage());
            }
        }
    }

    private static final class ScriptedProjectFlowDriver implements AutomationDriver {
        enum Scenario {
            HOME_DELAYED_LOAD_TO_EMPTY_CREATE_MENU,
            EMPTY_PROJECT_ALT_UPLOAD_DELAYED_PICKER_TO_ASSETS,
            STALE_HOME_CLICK_FAILS_THEN_EMPTY_PROJECT
        }

        enum Screen {
            HOME,
            PROJECT_LOADING,
            EMPTY_PROJECT,
            CREATE_MENU,
            COMPOSER_EMPTY,
            MEDIA_SHEET,
            PICKER_DELAYED,
            PICKER_GRID,
            PICKER_CONFIRM,
            PROJECT_WITH_ASSETS,
            COMPOSER_ATTACHED,
            GENERATING,
            RESULT_DOWNLOAD
        }

        private final Scenario scenario;
        private Screen screen;
        private int loadingPollsLeft = 0;
        private int pickerDelayPollsLeft = 0;
        private final AtomicLong uiSeq = new AtomicLong(1L);

        final List<String> clickedViewIds = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<String> enteredPrompts = new ArrayList<>();

        ScriptedProjectFlowDriver(Scenario scenario) {
            this.scenario = scenario;
            this.screen = scenario == Scenario.EMPTY_PROJECT_ALT_UPLOAD_DELAYED_PICKER_TO_ASSETS
                ? Screen.EMPTY_PROJECT
                : Screen.HOME;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return "google_flow".equals(targetAlias); }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return uiSeq.get(); }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (screen == Screen.PICKER_DELAYED) {
                pickerDelayPollsLeft--;
                if (pickerDelayPollsLeft <= 0) {
                    screen = Screen.PICKER_GRID;
                    uiSeq.incrementAndGet();
                }
            }
            if ("file_picker".equals(targetAlias)) {
                if (screen == Screen.PICKER_GRID) {
                    return ActionOutcome.inspection(
                        "ok",
                        JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                        Arrays.asList(
                            el("picker_card", "FrameLayout", "", "", true, false, false, true, 40, 120, 420, 480),
                            el("picker_name", "TextView", "", "JARVIS_Flow_Scene_0001.png", false, false, false, true, 50, 410, 410, 470)
                        )
                    );
                }
                if (screen == Screen.PICKER_CONFIRM) {
                    return ActionOutcome.inspection(
                        "ok",
                        JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                        Collections.singletonList(
                            el("picker_done", "Button", "Add (1)", "Add (1)", true, false, false, true, 640, 1800, 980, 1920)
                        )
                    );
                }
                return ActionOutcome.error("TARGET_APP_UNAVAILABLE", "Not in picker", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }

            if (screen == Screen.PICKER_GRID || screen == Screen.PICKER_CONFIRM) {
                return ActionOutcome.error("WRONG_FOREGROUND_APP", "Picker foreground", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }

            List<UiElementInfo> els = new ArrayList<>();
            els.add(new UiElementInfo("duration_8s_chip", "Button", "8s", "8s", true, false, false, true));

            switch (screen) {
                case HOME:
                    els.add(el("heading_flow", "TextView", "", "Google Flow", false, false, false, true, 40, 80, 500, 140));
                    els.add(el("edit_video", "Button", "Edit video", "Edit video", true, false, false, true, 40, 400, 340, 520));
                    els.add(el("home_animate_photo", "Button", "Animate photo", "Animate photo", true, false, false, true, 680, 400, 980, 520));
                    els.add(el("projects_hdr", "TextView", "", "Projects", false, false, false, true, 40, 560, 400, 620));
                    if (scenario == Scenario.HOME_DELAYED_LOAD_TO_EMPTY_CREATE_MENU) {
                        els.add(el("new_project_btn", "Button", "+ New", "+ New", true, false, false, true, 700, 1900, 980, 2020));
                    }
                    break;
                case PROJECT_LOADING:
                    loadingPollsLeft--;
                    if (loadingPollsLeft <= 0) {
                        screen = Screen.EMPTY_PROJECT;
                        uiSeq.incrementAndGet();
                        return inspectScreen(targetAlias);
                    }
                    els.add(el("loading_spinner", "ProgressBar", "", "", false, false, false, true, 480, 900, 600, 1020));
                    els.add(el("loading_label", "TextView", "", "Creating project...", false, false, false, true, 280, 1050, 800, 1120));
                    break;
                case EMPTY_PROJECT:
                    boolean includeCreate = scenario != Scenario.EMPTY_PROJECT_ALT_UPLOAD_DELAYED_PICKER_TO_ASSETS;
                    els.addAll(realEmptyProjectElements(includeCreate));
                    break;
                case CREATE_MENU:
                    els.add(el("create_menu_sheet", "LinearLayout", "", "", false, false, false, true, 0, 1200, 1080, 2200));
                    els.add(el("menu_video_item", "Button", "Video", "Video", true, false, false, true, 60, 1400, 1020, 1520));
                    els.add(el("menu_edit_video", "Button", "Edit video", "Edit video", true, false, false, true, 60, 1550, 1020, 1670));
                    break;
                case COMPOSER_EMPTY:
                    els.add(el("composer_prompt", "EditText", "Prompt", "Describe how to animate", true, true, false, true, 40, 900, 980, 1100));
                    els.add(el("add_media", "Button", "Add media", "Add media", true, false, false, true, 40, 1150, 300, 1240));
                    break;
                case MEDIA_SHEET:
                    els.add(el("source_upload", "Button", "Upload", "Upload", true, false, false, true, 40, 1400, 400, 1500));
                    break;
                case PROJECT_WITH_ASSETS:
                    els.add(el("nav_back", "ImageButton", "Navigate up", "", true, false, false, true, 16, 80, 128, 192));
                    els.add(el("project_title", "TextView", "", "Dec 19, 12:28 pm", false, false, false, true, 150, 100, 760, 172));
                    els.add(el("more_options", "ImageButton", "More options", "", true, false, false, true, 940, 80, 1052, 192));
                    els.add(el("uploaded_scene_asset", "FrameLayout", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 60, 300, 460, 700));
                    els.add(el("bottom_upload_icon", "ImageButton", "Upload", "", true, false, false, true, 880, 2060, 1032, 2200));
                    break;
                case COMPOSER_ATTACHED:
                    els.add(el("composer_prompt", "EditText", "Prompt", "Describe how to animate", true, true, false, true, 40, 900, 980, 1100));
                    els.add(el("selected_image_chip", "ImageButton", "Remove image", "", true, false, false, true, 40, 780, 140, 880));
                    els.add(el("btn_generate", "Button", "Generate", "Generate", true, false, false, true, 700, 1150, 980, 1240));
                    break;
                case GENERATING:
                    screen = Screen.RESULT_DOWNLOAD;
                    uiSeq.incrementAndGet();
                    els.add(el("progress_label", "TextView", "", "Generating video 55%", false, false, false, true, 100, 600, 900, 700));
                    break;
                case RESULT_DOWNLOAD:
                    els.add(el("video_preview_item", "FrameLayout", "Video clip ready", "", true, false, false, true, 40, 200, 980, 800));
                    els.add(el("download_video_btn", "Button", "Download", "Download", true, false, false, true, 700, 850, 980, 940));
                    break;
                default:
                    break;
            }
            return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW, els);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            enteredPrompts.add(inputText);
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedViewIds.add(viewId != null ? viewId : "");
            String label = !contentDesc.isEmpty() ? contentDesc : (!text.isEmpty() ? text : viewId);
            clickedLabels.add(label);

            if ("home_animate_photo".equals(viewId) && scenario == Scenario.STALE_HOME_CLICK_FAILS_THEN_EMPTY_PROJECT) {
                // Simulate real-device race: click fails on stale HOME_SCREEN right as EMPTY_PROJECT_SCREEN opens!
                screen = Screen.EMPTY_PROJECT;
                uiSeq.incrementAndGet();
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "Stale home node", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("new_project_btn".equals(viewId)) {
                screen = Screen.PROJECT_LOADING;
                loadingPollsLeft = 2;
                uiSeq.incrementAndGet();
            } else if ("bottom_create_btn".equals(viewId)) {
                screen = Screen.CREATE_MENU;
                uiSeq.incrementAndGet();
            } else if ("menu_video_item".equals(viewId)) {
                screen = Screen.COMPOSER_EMPTY;
                uiSeq.incrementAndGet();
            } else if ("add_media".equals(viewId)) {
                screen = Screen.MEDIA_SHEET;
                uiSeq.incrementAndGet();
            } else if ("source_upload".equals(viewId)) {
                screen = Screen.PICKER_GRID;
                uiSeq.incrementAndGet();
            } else if ("center_upload_btn".equals(viewId)) {
                // Simulate first Upload button not opening picker -> forces alternate bottom-right Upload retry!
                return ActionOutcome.success("ok", targetAlias);
            } else if ("bottom_upload_icon".equals(viewId)) {
                screen = Screen.PICKER_DELAYED;
                pickerDelayPollsLeft = 2;
                uiSeq.incrementAndGet();
            } else if (label.startsWith("JARVIS_Flow_Scene_") && screen == Screen.PICKER_GRID) {
                screen = Screen.PICKER_CONFIRM;
                uiSeq.incrementAndGet();
            } else if ("Add (1)".equals(label)) {
                screen = scenario == Scenario.EMPTY_PROJECT_ALT_UPLOAD_DELAYED_PICKER_TO_ASSETS
                    ? Screen.PROJECT_WITH_ASSETS
                    : Screen.COMPOSER_ATTACHED;
                uiSeq.incrementAndGet();
            } else if ("uploaded_scene_asset".equals(viewId)) {
                screen = Screen.COMPOSER_ATTACHED;
                uiSeq.incrementAndGet();
            } else if ("btn_generate".equals(viewId)) {
                screen = Screen.GENERATING;
                uiSeq.incrementAndGet();
            } else if ("download_video_btn".equals(viewId)) {
                screen = Screen.COMPOSER_EMPTY;
                uiSeq.incrementAndGet();
            }
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("ok", targetAlias); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("ok", targetAlias); }
        @Override public ActionOutcome goBack(String targetAlias) { return ActionOutcome.success("ok", targetAlias); }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) { return ActionOutcome.success("ok", targetAlias); }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", targetAlias, ""); }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }
    }
}
