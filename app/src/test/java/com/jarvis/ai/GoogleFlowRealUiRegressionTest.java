package com.jarvis.ai;

import android.net.Uri;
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
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * Real-device UI & handoff regression tests for Google Flow Step 7:
 * - Meta AI -> Google Flow session isolation & stale telemetry reset (preserves Meta AI history)
 * - Real Flow Home UI (+ New, Animate photo, Introducing Nano Banana 3 dismissal)
 * - Animate photo direct-to-picker & Photo Picker confirmation button handling
 * - MediaStoreVideoScanner Android 14-16 normalization/pending/stale-file rejection
 * - Full 4-scene progression + Step 7 -> Step 8 (VN Editor) handoff + duration guard
 */
public class GoogleFlowRealUiRegressionTest {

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

    @Test
    public void sessionHandoffClearsStaleMetaAiTelemetryAndPreservesHistory() throws Exception {
        File tasksDir = tempFolder.newFolder("handoff_tasks");
        TaskStateStore store = new TaskStateStore(tasksDir);
        String projectId = "flow-handoff-diag";
        ProjectRepository repo = createProject(projectId, 4);

        final AtomicReference<TaskEngine> engineRef = new AtomicReference<>();
        TaskEngine engine = new TaskEngine(store, (task, step) -> {
            if ("META_AI_IMAGE_GENERATION".equals(step.stepKey)) {
                LiveDiagnostics metaDiag = new LiveDiagnostics();
                metaDiag.currentScene = 4;
                metaDiag.totalScenes = 4;
                metaDiag.expectedTargetApp = "meta_ai";
                metaDiag.resolvedTargetPackage = "com.facebook.stella";
                metaDiag.actualForegroundApp = "com.facebook.stella";
                metaDiag.imageGenerationStatus = "ALL_COMPLETE";
                metaDiag.verifiedImageCount = 4;
                if (engineRef.get() != null) {
                    engineRef.get().updateActiveTaskDiagnostics(task.projectId, metaDiag);
                }
                return StepOutcome.completed("4/4 Meta AI images verified.");
            }
            if ("GOOGLE_FLOW_VIDEO_GENERATION".equals(step.stepKey)) {
                // Step 7 must NOT see Meta AI's stale com.facebook.stella in active liveDiagnostics
                assertNotEquals("com.facebook.stella", task.liveDiagnostics.resolvedTargetPackage);
                assertEquals("google_flow", task.liveDiagnostics.expectedTargetApp);
                assertEquals("", task.liveDiagnostics.imageGenerationStatus);
                // Meta AI diagnostics remain preserved in stepDiagnosticsHistory
                LiveDiagnostics archivedMeta = task.stepDiagnosticsHistory.get("META_AI_IMAGE_GENERATION");
                assertNotNull(archivedMeta);
                assertEquals("com.facebook.stella", archivedMeta.resolvedTargetPackage);
                assertEquals(4, archivedMeta.verifiedImageCount);
                return StepOutcome.waitingUser("Inspecting Flow", "FLOW_INSPECT_OK", "Continue");
            }
            return StepOutcome.completed("ok: " + step.stepKey);
        }, 10L);
        engineRef.set(engine);

        TaskRecord created = engine.enqueueYouTubeProductionTask(projectId);
        // Pre-seed Meta AI as the active step (index 5) so transition 6 -> 7 happens directly
        long deadline = System.currentTimeMillis() + 3000L;
        TaskSnapshot snap = engine.getSnapshot();
        while (System.currentTimeMillis() < deadline) {
            snap = engine.getSnapshot();
            if (snap.currentTask != null
                && snap.currentTask.currentStepIndex >= 6
                && "GOOGLE_FLOW_VIDEO_GENERATION".equals(snap.currentTask.getCurrentStep().stepKey)
                && snap.currentTask.state == TaskModels.TaskState.WAITING_USER) {
                break;
            }
            Thread.sleep(25L);
        }
        assertNotNull(snap.currentTask);
        assertEquals("GOOGLE_FLOW_VIDEO_GENERATION", snap.currentTask.getCurrentStep().stepKey);
        LiveDiagnostics activeDiag = snap.currentTask.liveDiagnostics;
        assertEquals("google_flow", activeDiag.expectedTargetApp);
        assertNotEquals("com.facebook.stella", activeDiag.resolvedTargetPackage);
        assertEquals("", activeDiag.imageGenerationStatus);

        LiveDiagnostics archivedMeta = snap.currentTask.stepDiagnosticsHistory.get("META_AI_IMAGE_GENERATION");
        assertNotNull(archivedMeta);
        assertEquals("com.facebook.stella", archivedMeta.resolvedTargetPackage);
        assertEquals(4, archivedMeta.verifiedImageCount);
        engine.shutdown();
    }

    @Test
    public void realFlowHomeWithNanoBananaBannerAndPlusNewOpensComposerAndAdvancesAll4Scenes() throws Exception {
        String projectId = "flow-real-home-4scenes";
        ProjectRepository repo = createProject(projectId, 4);
        RealHomeFlowDriver driver = new RealHomeFlowDriver(RealHomeFlowDriver.Mode.HOME_WITH_BANNER_AND_PLUS_NEW);
        FakeClipImporter importer = new FakeClipImporter(repo);
        List<LiveDiagnostics> telemetryStream = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            importer,
            100L,
            500L,
            500L,
            10L,
            true
        );

        StepOutcome outcome = automation.execute(projectId, 0, diag -> telemetryStream.add(diag.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(4, driver.enteredPrompts.size());
        assertEquals("Animate scene 1 hero walk", driver.enteredPrompts.get(0));
        assertEquals("Animate scene 2 river boat", driver.enteredPrompts.get(1));
        assertEquals("Animate scene 3 sunset mountain", driver.enteredPrompts.get(2));
        assertEquals("Animate scene 4 forest light", driver.enteredPrompts.get(3));

        // Verify Nano Banana banner dismissed safely, + New tapped, duration never touched
        assertTrue(driver.clickedLabels.contains("Dismiss"));
        assertTrue(driver.clickedLabels.contains("+ New"));
        assertFalse(driver.clickedLabels.contains("Edit photo"));
        assertFalse(driver.clickedLabels.contains("Edit video"));
        for (String clicked : driver.clickedLabels) {
            String lower = clicked.toLowerCase(Locale.ROOT);
            assertFalse("Must never click duration/quality/aspect control: " + clicked,
                lower.contains("4s") || lower.contains("6s") || lower.contains("8s") || lower.contains("duration"));
        }

        // Verify live telemetry emitted Google Flow stages & 4/4 verified clips
        assertFalse(telemetryStream.isEmpty());
        LiveDiagnostics last = telemetryStream.get(telemetryStream.size() - 1);
        assertEquals("google_flow", last.expectedTargetApp);
        assertEquals(JarvisAccessibilityService.PKG_GOOGLE_FLOW, last.resolvedTargetPackage);
        assertEquals(4, last.verifiedClipCount);
        assertEquals(GoogleFlowStepAutomation.CHECKPOINT_VIDEO_VERIFIED, last.sceneCheckpoint);

        JSONObject report = GoogleFlowSceneModels.buildFlowReport(repo.loadWorkflowArtifacts(projectId));
        assertEquals(4, report.getInt("completedScenes"));
        assertEquals(4, report.getInt("verifiedVideos"));
    }

    @Test
    public void animatePhotoDirectPickerAndConfirmBarHandlesRealUiWithoutFailure() throws Exception {
        String projectId = "flow-animate-direct-picker";
        ProjectRepository repo = createProject(projectId, 1);
        RealHomeFlowDriver driver = new RealHomeFlowDriver(RealHomeFlowDriver.Mode.HOME_ANIMATE_DIRECT_PICKER);
        FakeClipImporter importer = new FakeClipImporter(repo);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo,
            driver,
            new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            importer,
            100L,
            500L,
            500L,
            10L,
            true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue(driver.clickedLabels.contains("Animate photo"));
        assertTrue(driver.clickedLabels.contains("Add (1)"));
        assertEquals(1, driver.enteredPrompts.size());
        assertEquals("Animate scene 1 hero walk", driver.enteredPrompts.get(0));
    }

    @Test
    public void mediaStoreVideoScannerHandlesAndroid16MillisPendingAndMultiCollectionRules() {
        long baselineSec = 1_750_000_100L;
        MediaStoreVideoScanner.Baseline baseline = new MediaStoreVideoScanner.Baseline(
            baselineSec * 1000L,
            Collections.singleton(101L),
            true
        );

        List<MediaStoreVideoScanner.Video> candidates = Arrays.asList(
            // Pre-existing ID -> reject
            new MediaStoreVideoScanner.Video(101L, null, "old.mp4", "video/mp4", 4096L, baselineSec + 10L, baselineSec + 10L, false),
            // Pending download -> reject
            new MediaStoreVideoScanner.Video(102L, null, "flow_pending.mp4", "video/mp4", 4096L, baselineSec + 10L, baselineSec + 10L, true),
            // Pre-baseline file -> reject
            new MediaStoreVideoScanner.Video(103L, null, "yesterday.mp4", "video/mp4", 4096L, baselineSec - 20L, baselineSec - 20L, false),
            // Screen recording -> reject
            new MediaStoreVideoScanner.Video(104L, null, "screen_record_01.mp4", "video/mp4", 4096L, baselineSec + 5L, baselineSec + 5L, false),
            // Android 16 millisecond DATE_ADDED -> accept cleanly!
            new MediaStoreVideoScanner.Video(105L, null, "flow_clip_1.mp4", "video/mp4", 98210L, (baselineSec + 4L) * 1000L, (baselineSec + 4L) * 1000L, false)
        );

        MediaStoreVideoScanner.FilterOutcome filtered = MediaStoreVideoScanner.filterNewVideoEntriesWithSummary(
            candidates, baseline, "Video,Downloads,Files"
        );
        assertEquals(1, filtered.accepted.size());
        assertEquals(105L, filtered.accepted.get(0).id);
        assertEquals(1, filtered.summary.rejectedExistingId);
        assertEquals(1, filtered.summary.rejectedPending);
        assertEquals(1, filtered.summary.rejectedPreBaseline);
        assertEquals(1, filtered.summary.rejectedOther);
    }

    @Test
    public void step7CompletionAutoAdvancesTaskEngineToStep8VnEditor() throws Exception {
        File tasksDir = tempFolder.newFolder("step7_to_step8_tasks");
        String projectId = "flow-auto-advance-step8";
        ProjectRepository repo = createProject(projectId, 2);
        RealHomeFlowDriver driver = new RealHomeFlowDriver(RealHomeFlowDriver.Mode.HOME_WITH_BANNER_AND_PLUS_NEW);
        FakeClipImporter importer = new FakeClipImporter(repo);
        GoogleFlowStepAutomation flow = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(),
            (src, sn) -> null,
            importer, 100L, 400L, 400L, 10L, true
        );

        TaskEngine engine = new TaskEngine(new TaskStateStore(tasksDir), (task, step) -> {
            if ("GOOGLE_FLOW_VIDEO_GENERATION".equals(step.stepKey)) {
                return flow.execute(task.projectId, step.attempts, null);
            }
            if ("VN_EDITOR_HANDOFF".equals(step.stepKey)) {
                return StepOutcome.waitingUser("Ready for VN Editor", "VN_READY", "Import clips");
            }
            return StepOutcome.completed("ok");
        }, 10L);

        engine.enqueueYouTubeProductionTask(projectId);
        long deadline = System.currentTimeMillis() + 4000L;
        TaskSnapshot snap = engine.getSnapshot();
        while (System.currentTimeMillis() < deadline) {
            snap = engine.getSnapshot();
            if (snap.currentTask != null
                && snap.currentTask.getCurrentStep() != null
                && "VN_EDITOR_HANDOFF".equals(snap.currentTask.getCurrentStep().stepKey)
                && snap.currentTask.state == TaskModels.TaskState.WAITING_USER) {
                break;
            }
            Thread.sleep(25L);
        }

        assertNotNull(snap.currentTask);
        assertEquals("VN_EDITOR_HANDOFF", snap.currentTask.getCurrentStep().stepKey);
        assertEquals(StepStatus.COMPLETED, snap.currentTask.steps.get(6).status);
        engine.shutdown();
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
            "Flow Real UI Regression",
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

        String[] animNames = new String[]{
            "Animate scene 1 hero walk",
            "Animate scene 2 river boat",
            "Animate scene 3 sunset mountain",
            "Animate scene 4 forest light"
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
                Files.write(f.toPath(), ("mp4-real-flow-scene-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    private static final class RealHomeFlowDriver implements AutomationDriver {
        enum Mode {
            HOME_WITH_BANNER_AND_PLUS_NEW,
            HOME_ANIMATE_DIRECT_PICKER
        }

        enum Screen {
            HOME_BANNER,
            HOME_READY,
            COMPOSER_EMPTY,
            MEDIA_SHEET,
            PICKER_GRID,
            PICKER_CONFIRM,
            COMPOSER_ATTACHED,
            GENERATING,
            RESULT_DIRECT_DOWNLOAD
        }

        private final Mode mode;
        private Screen screen = Screen.HOME_BANNER;
        private int activeSceneCounter = 0;

        final List<String> clickedLabels = new ArrayList<>();
        final List<String> enteredPrompts = new ArrayList<>();

        RealHomeFlowDriver(Mode mode) {
            this.mode = mode;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }

        @Override
        public boolean launchApp(String targetAlias) {
            return "google_flow".equals(targetAlias);
        }

        @Override public boolean launchUrl(String url, String targetAlias) { return false; }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if ("file_picker".equals(targetAlias)) {
                if (screen == Screen.PICKER_GRID) {
                    String expectedName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.png", Math.max(1, activeSceneCounter));
                    List<UiElementInfo> picker = Arrays.asList(
                        el("picker_card", "FrameLayout", "", "", true, false, false, true, 50, 120, 420, 480),
                        el("picker_name", "TextView", "", expectedName, false, false, false, true, 60, 410, 400, 470)
                    );
                    return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, picker);
                }
                if (screen == Screen.PICKER_CONFIRM) {
                    List<UiElementInfo> confirm = Arrays.asList(
                        el("picker_done", "Button", "Add (1)", "Add (1)", true, false, false, true, 650, 1700, 980, 1820)
                    );
                    return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, confirm);
                }
                return ActionOutcome.error("TARGET_APP_UNAVAILABLE", "Not in picker", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (screen == Screen.PICKER_GRID || screen == Screen.PICKER_CONFIRM) {
                return ActionOutcome.error("WRONG_FOREGROUND_APP", "Picker is foreground", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }

            List<UiElementInfo> els = new ArrayList<>();
            // Include duration selector chips to verify Flow automation NEVER touches them
            els.add(new UiElementInfo("duration_chip_8s", "Button", "8s", "8s", true, false, false, true));
            switch (screen) {
                case HOME_BANNER:
                    els.add(el("heading_flow", "TextView", "", "Google Flow", false, false, false, true, 40, 80, 500, 140));
                    els.add(el("promo_banner", "TextView", "", "Introducing Nano Banana 3", false, false, false, true, 40, 180, 900, 260));
                    els.add(el("banner_dismiss", "Button", "Dismiss", "Dismiss", true, false, false, true, 700, 270, 920, 340));
                    els.add(el("edit_video", "Button", "Edit video", "Edit video", true, false, false, true, 40, 400, 340, 520));
                    els.add(el("edit_photo", "Button", "Edit photo", "Edit photo", true, false, false, true, 360, 400, 660, 520));
                    els.add(el("animate_photo", "Button", "Animate photo", "Animate photo", true, false, false, true, 680, 400, 980, 520));
                    els.add(el("projects_hdr", "TextView", "", "Projects", false, false, false, true, 40, 560, 400, 620));
                    if (mode == Mode.HOME_WITH_BANNER_AND_PLUS_NEW) {
                        els.add(el("new_btn", "Button", "+ New", "+ New", true, false, false, true, 700, 1700, 980, 1820));
                    }
                    break;
                case HOME_READY:
                    els.add(el("heading_flow", "TextView", "", "Google Flow", false, false, false, true, 40, 80, 500, 140));
                    els.add(el("edit_video", "Button", "Edit video", "Edit video", true, false, false, true, 40, 200, 340, 320));
                    els.add(el("edit_photo", "Button", "Edit photo", "Edit photo", true, false, false, true, 360, 200, 660, 320));
                    els.add(el("animate_photo", "Button", "Animate photo", "Animate photo", true, false, false, true, 680, 200, 980, 320));
                    els.add(el("projects_hdr", "TextView", "", "Projects", false, false, false, true, 40, 360, 400, 420));
                    if (mode == Mode.HOME_WITH_BANNER_AND_PLUS_NEW) {
                        els.add(el("new_btn", "Button", "+ New", "+ New", true, false, false, true, 700, 1700, 980, 1820));
                    }
                    break;
                case COMPOSER_EMPTY:
                    els.add(el("composer_prompt", "EditText", "Prompt", "Describe how to animate", true, true, false, true, 40, 900, 980, 1100));
                    els.add(el("add_media", "Button", "Add media", "Add media", true, false, false, true, 40, 1150, 300, 1240));
                    break;
                case MEDIA_SHEET:
                    els.add(el("source_upload", "Button", "Upload", "Upload", true, false, false, true, 40, 1400, 400, 1500));
                    break;
                case COMPOSER_ATTACHED:
                    els.add(el("composer_prompt", "EditText", "Prompt", "Describe how to animate", true, true, false, true, 40, 900, 980, 1100));
                    els.add(el("selected_image_chip", "ImageButton", "Remove image", "", true, false, false, true, 40, 780, 140, 880));
                    els.add(el("btn_generate", "Button", "Generate", "Generate", true, false, false, true, 700, 1150, 980, 1240));
                    break;
                case GENERATING:
                    screen = Screen.RESULT_DIRECT_DOWNLOAD;
                    els.add(el("progress_label", "TextView", "", "Generating video 65%", false, false, false, true, 100, 600, 900, 700));
                    break;
                case RESULT_DIRECT_DOWNLOAD:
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
            String label = !contentDesc.isEmpty() ? contentDesc : (!text.isEmpty() ? text : viewId);
            clickedLabels.add(label);

            if ("Dismiss".equalsIgnoreCase(label)) {
                screen = Screen.HOME_READY;
            } else if ("+ New".equalsIgnoreCase(label)) {
                screen = Screen.COMPOSER_EMPTY;
            } else if ("Animate photo".equalsIgnoreCase(label)) {
                activeSceneCounter++;
                screen = Screen.PICKER_GRID;
            } else if ("Add media".equalsIgnoreCase(label)) {
                activeSceneCounter++;
                screen = Screen.MEDIA_SHEET;
            } else if ("Upload".equalsIgnoreCase(label)) {
                screen = Screen.PICKER_GRID;
            } else if (label.startsWith("JARVIS_Flow_Scene_")) {
                screen = mode == Mode.HOME_ANIMATE_DIRECT_PICKER
                    ? Screen.PICKER_CONFIRM
                    : Screen.COMPOSER_ATTACHED;
            } else if ("Add (1)".equalsIgnoreCase(label)) {
                screen = Screen.COMPOSER_ATTACHED;
            } else if ("Generate".equalsIgnoreCase(label)) {
                screen = Screen.GENERATING;
            } else if ("Download".equalsIgnoreCase(label)) {
                screen = mode == Mode.HOME_ANIMATE_DIRECT_PICKER ? Screen.HOME_READY : Screen.COMPOSER_EMPTY;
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
