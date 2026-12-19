package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.GoogleFlowClipImportService.ImportResult;
import com.jarvis.ai.GoogleFlowImageHandoff.PublishResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.UiCheckHelper.PickerTab;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Regression suite reproducing the real Android 16 Google Photo Picker Collections screen:
 * - Multiple visually identical Scene 1 thumbnails ("भाई सुनो...") on Photos grid
 * - Collections root categories: People, From this device, Google Photos albums, From your apps, Screenshots
 * - Non-clickable "From this device" label wrapped inside clickable parent container
 * - Bounded scrolling inside device folders -> JARVIS_Flow -> <Project_ID>
 * - Unlabeled Collections screenshot-based candidate fallback with post-tap screen verification
 * - No-progress watchdog pivot to DocumentsUI when Collections stalls
 * - Ownership guard preventing deletion of original images or personal gallery photos
 * - LiveDiagnostics round-trip for all Collections/watchdog fields
 */
public class GoogleFlowCollectionsDeviceNavigationTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static UiElementInfo el(
        String viewId, String className, String contentDesc, String text, String hint,
        boolean clickable, boolean editable, boolean scrollable, boolean enabled,
        int left, int top, int right, int bottom
    ) {
        return new UiElementInfo(
            viewId, className, contentDesc, text, hint,
            clickable, editable, scrollable, enabled, left, top, right, bottom
        );
    }

    // -------------------------------------------------------------------------
    // 1. Exact Android 16 recording: identical Scene 1 thumbnails -> Collections root
    //    -> "From this device" (parent bounds) -> scroll device folders -> JARVIS_Flow/<proj>
    //    -> exact canonical image -> generate Scenes 1..4 autonomously (no duration touched!)
    // -------------------------------------------------------------------------
    @Test
    public void collectionsRootWithFromThisDeviceAndIdenticalScene1Thumbnails_completesAll4Scenes() throws Exception {
        String projectId = "proj-col-a16";
        ProjectRepository repo = createProject(projectId, 4);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        CollectionsScenarioDriver driver = new CollectionsScenarioDriver(
            CollectionsScenarioDriver.Mode.REAL_A16_COLLECTIONS_NESTED, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        // Must NEVER blindly click either identical Scene 1 thumbnail on the Photos tab!
        assertFalse("Must never click duplicate Photos grid tile 1",
            driver.clickedIds.contains("photos_dup_scene1_a"));
        assertFalse("Must never click duplicate Photos grid tile 2",
            driver.clickedIds.contains("photos_dup_scene1_b"));

        // Must navigate Collections -> From this device -> JARVIS_Flow -> <Project_ID>
        assertTrue("Must open Collections tab", driver.clickedIds.contains("tab_collections"));
        assertTrue("Must click 'From this device' (or its clickable parent card)",
            driver.clickedIds.contains("card_from_this_device")
                || driver.clickedIds.contains("txt_from_this_device")
                || driver.tappedFromThisDeviceParent);
        assertTrue("Must scroll device folders to reach JARVIS_Flow", driver.deviceFolderScrolls >= 1);
        assertTrue("Must open JARVIS_Flow folder", driver.clickedIds.contains("folder_jarvis_flow"));
        assertTrue("Must open project subfolder", driver.clickedIds.contains("folder_project"));

        // All 4 scenes verified, generated & imported; zero duration controls touched
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        assertEquals(4, artifacts.optJSONArray("generatedClips").length());
        assertEquals(4, driver.enteredPrompts.size());
        assertNoDurationControlTouched(driver);

        // Verify live diagnostics captured every required Collections/watchdog field
        assertTrue(diags.stream().anyMatch(d -> "DETECTED".equals(d.collectionsRootDetected)));
        assertTrue(diags.stream().anyMatch(d -> d.fromThisDeviceDetected.startsWith("FOUND_")));
        assertTrue(diags.stream().anyMatch(d -> "IN_PROJECT_FOLDER".equals(d.folderNavigationStatus)));
        assertTrue(diags.stream().anyMatch(d -> d.visibleAlbumNames.contains("From this device")));
        assertTrue(diags.stream().anyMatch(d -> d.duplicateCandidateCount >= 2));
        assertTrue(diags.stream().anyMatch(d -> !d.lastSuccessfulUiTransition.isEmpty()));
    }

    // -------------------------------------------------------------------------
    // 2. Unlabeled Collections cards -> screenshot fallback verifies resulting screen
    //    (backs out of wrong category "People", accepts real "From this device")
    // -------------------------------------------------------------------------
    @Test
    public void unlabeledCollectionsRoot_visualFallbackBacksOutOfPeopleAndOpensFromThisDevice() throws Exception {
        String projectId = "proj-col-visual";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        CollectionsScenarioDriver driver = new CollectionsScenarioDriver(
            CollectionsScenarioDriver.Mode.UNLABELED_COLLECTIONS_VISUAL, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(1, driver.visualCollectionProbes);
        assertTrue("Wrong category (People) must trigger Back recovery", driver.backPressCount >= 1);
        assertTrue("Must record FOUND_VISUAL_VERIFIED",
            diags.stream().anyMatch(d -> "FOUND_VISUAL_VERIFIED".equals(d.fromThisDeviceDetected)));
        assertNoDurationControlTouched(driver);
    }

    // -------------------------------------------------------------------------
    // 3. No-progress watchdog pivots cleanly to DocumentsUI when Collections stalls
    // -------------------------------------------------------------------------
    @Test
    public void stagnantCollectionsScreen_watchdogPivotsToDocumentsUiAndCompletes() throws Exception {
        String projectId = "proj-col-watchdog";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        CollectionsScenarioDriver driver = new CollectionsScenarioDriver(
            CollectionsScenarioDriver.Mode.STAGNANT_COLLECTIONS_PIVOT_DOCUI, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue("Must pivot via Overflow -> Browse -> DocumentsUI",
            driver.clickedIds.contains("menu_browse"));
        assertTrue("Watchdog must record pivot recovery",
            diags.stream().anyMatch(d -> d.watchdogRecoveryStatus.contains("PIVOTING_")));
        assertNoDurationControlTouched(driver);
    }

    // -------------------------------------------------------------------------
    // 4. Picker screen states, flattened album ranking & clickable parent bounds
    // -------------------------------------------------------------------------
    @Test
    public void pickerStateClassifier_distinguishesCollectionsRootFromThisDeviceAndFlattenedProjectFolders() {
        List<UiElementInfo> colRoot = Arrays.asList(
            el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 120, 500, 220),
            el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 120, 1040, 220),
            el("card_people", "ViewGroup", "", "", "", true, false, false, true, 40, 280, 520, 540),
            el("txt_people", "TextView", "People", "People", "", false, false, false, true, 80, 440, 420, 500),
            el("card_device", "ViewGroup", "", "", "", true, false, false, true, 540, 280, 1040, 540),
            el("txt_device", "TextView", "From this device", "From this device", "", false, false, false, true, 580, 440, 980, 500),
            el("txt_albums", "TextView", "Google Photos albums", "Google Photos albums", "", false, false, false, true, 40, 620, 620, 680),
            el("txt_apps", "TextView", "From your apps", "From your apps", "", false, false, false, true, 40, 740, 520, 800),
            el("txt_ss", "TextView", "Screenshots", "Screenshots", "", false, false, false, true, 40, 860, 480, 920)
        );
        assertTrue(UiCheckHelper.isCollectionsRootScreen(colRoot));
        assertEquals(PickerTab.COLLECTIONS_ROOT,
            UiCheckHelper.detectPickerCurrentTab(colRoot, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER));

        UiElementInfo fromDeviceText = UiCheckHelper.findFromThisDeviceControl(colRoot);
        assertNotNull(fromDeviceText);
        UiElementInfo resolvedParent = UiCheckHelper.resolveClickableParentBounds(colRoot, fromDeviceText);
        assertEquals("card_device", resolvedParent.viewId);
        assertTrue(UiCheckHelper.extractVisibleAlbumNames(colRoot).contains("From this device"));
        assertTrue(UiCheckHelper.extractVisibleAlbumNames(colRoot).contains("From your apps"));

        // Flattened album name beats generic JARVIS_Flow and never matches scene file card
        List<UiElementInfo> flattened = Arrays.asList(
            el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180),
            el("title", "TextView", "From this device", "From this device", "", false, false, false, true, 160, 90, 800, 170),
            el("file_card", "TextView", "JARVIS_Flow_Scene_0001.jpg", "JARVIS_Flow_Scene_0001.jpg", "", true, false, false, true, 40, 260, 980, 360),
            el("generic", "TextView", "JARVIS_Flow", "JARVIS_Flow", "", true, false, false, true, 40, 400, 980, 520),
            el("exact_flat", "TextView", "JARVIS_Flow / proj_abc", "JARVIS_Flow / proj_abc", "", true, false, false, true, 40, 560, 980, 680)
        );
        assertEquals(PickerTab.FROM_THIS_DEVICE,
            UiCheckHelper.detectPickerCurrentTab(flattened, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, "proj_abc"));
        UiElementInfo picked = UiCheckHelper.findPickerAlbumFolder(flattened, "proj_abc");
        assertNotNull(picked);
        assertEquals("exact_flat", picked.viewId);

        // Project folder screen classification
        List<UiElementInfo> inProj = Arrays.asList(
            el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180),
            el("title", "TextView", "proj_abc", "proj_abc", "", false, false, false, true, 160, 90, 800, 170),
            el("scene1", "ImageView", "JARVIS_Flow_Scene_0001.jpg", "", "", true, false, false, true, 40, 300, 360, 620)
        );
        assertEquals(PickerTab.PROJECT_FOLDER,
            UiCheckHelper.detectPickerCurrentTab(inProj, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, "proj_abc"));
    }

    // -------------------------------------------------------------------------
    // 5. Ownership guard: never deletes originals, personal photos, or other projects
    // -------------------------------------------------------------------------
    @Test
    public void cleanupOwnershipGuard_onlyAllowsSameProjectJarvisSceneExports() {
        assertTrue(GoogleFlowImageHandoff.isOwnedStagingRow(
            "Pictures/JARVIS_Flow/proj_123/", "", "JARVIS_Flow_Scene_0001.webp", "proj_123", "JARVIS_Flow_Scene_0001"
        ));
        assertTrue(GoogleFlowImageHandoff.isOwnedStagingRow(
            "", "/storage/emulated/0/Pictures/JARVIS_Flow/proj_123/JARVIS_Flow_Scene_0001.png",
            "JARVIS_Flow_Scene_0001.png", "proj_123", "JARVIS_Flow_Scene_0001"
        ));
        // Must NEVER allow deleting:
        assertFalse("Must protect personal gallery photos",
            GoogleFlowImageHandoff.isOwnedStagingRow("DCIM/Camera/", "", "IMG_20261219.jpg", "proj_123", "JARVIS_Flow_Scene_0001"));
        assertFalse("Must protect original Meta AI images",
            GoogleFlowImageHandoff.isOwnedStagingRow("Pictures/Meta AI/", "", "JARVIS_Flow_Scene_0001.webp", "proj_123", "JARVIS_Flow_Scene_0001"));
        assertFalse("Must protect other project's staging files",
            GoogleFlowImageHandoff.isOwnedStagingRow("Pictures/JARVIS_Flow/proj_other/", "", "JARVIS_Flow_Scene_0001.jpg", "proj_123", "JARVIS_Flow_Scene_0001"));
        assertFalse("Must protect other scene numbers",
            GoogleFlowImageHandoff.isOwnedStagingRow("Pictures/JARVIS_Flow/proj_123/", "", "JARVIS_Flow_Scene_0002.jpg", "proj_123", "JARVIS_Flow_Scene_0001"));
    }

    // -------------------------------------------------------------------------
    // 6. LiveDiagnostics JSON round-trip preserves all 8 new fields
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnosticsRoundTrip_preservesCollectionsAndWatchdogFields() {
        LiveDiagnostics src = new LiveDiagnostics();
        src.collectionsRootDetected = "DETECTED";
        src.fromThisDeviceDetected = "FOUND_PARENT_BOUNDS";
        src.folderNavigationStatus = "IN_PROJECT_FOLDER";
        src.visibleAlbumNames = "People, From this device, Google Photos albums, From your apps, Screenshots";
        src.duplicateCandidateCount = 3;
        src.lastSuccessfulUiTransition = "OPENED_FROM_THIS_DEVICE";
        src.idleTimeMs = 1420L;
        src.watchdogRecoveryStatus = "PIVOTING_COLLECTIONS_TAB_NO_CHANGE_#1";

        LiveDiagnostics copy = src.copy();
        LiveDiagnostics roundTrip = LiveDiagnostics.fromJson(copy.toJson());
        assertEquals("DETECTED", roundTrip.collectionsRootDetected);
        assertEquals("FOUND_PARENT_BOUNDS", roundTrip.fromThisDeviceDetected);
        assertEquals("IN_PROJECT_FOLDER", roundTrip.folderNavigationStatus);
        assertEquals(src.visibleAlbumNames, roundTrip.visibleAlbumNames);
        assertEquals(3, roundTrip.duplicateCandidateCount);
        assertEquals("OPENED_FROM_THIS_DEVICE", roundTrip.lastSuccessfulUiTransition);
        assertEquals(1420L, roundTrip.idleTimeMs);
        assertEquals("PIVOTING_COLLECTIONS_TAB_NO_CHANGE_#1", roundTrip.watchdogRecoveryStatus);
    }

    // -------------------------------------------------------------------------
    // Helpers & scenario fakes
    // -------------------------------------------------------------------------
    private ProjectRepository createProject(String projectId, int sceneCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder(projectId + "-store"));
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": भाई सुनो ये कहानी बहुत खास है ").append(i).append("।");
        }
        ProjectResult saved = repo.saveProject(
            projectId, "Hindi Story", script.toString(),
            "voice.mp3", "audio/mpeg", "AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));

        JSONArray imgPrompts = new JSONArray();
        JSONArray anims = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= sceneCount; i++) {
            imgPrompts.put("Image prompt " + i);
            anims.put("Animate scene " + i + " with smooth cinematic motion");
            String rel = String.format(Locale.US, "artifacts/images/scene_%d.jpg", i);
            File img = repo.resolveArtifactFile(projectId, rel);
            if (img.getParentFile() != null) img.getParentFile().mkdirs();
            Files.write(img.toPath(), ("scene-jpeg-bytes-" + i).getBytes(StandardCharsets.UTF_8));
            String sha = ProjectRepository.computeSha256Hex(img);
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("fileName", img.getName())
                .put("relativePath", rel)
                .put("sha256", sha)
                .put("width", 1080)
                .put("height", 1920)
                .put("verified", true));
        }
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("chatgptImagePrompts", imgPrompts);
            data.put("chatgptImagePromptsVerified", true);
            data.put("chatgptAnimationPrompts", anims);
            data.put("chatgptAnimationPromptsVerified", true);
            data.put("generatedImages", images);
            data.put("googleFlowSceneCheckpoint", GoogleFlowStepAutomation.CHECKPOINT_COMPOSER_READY);
            data.put("googleFlowSceneCheckpointScene", 1);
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

    private static void assertNoDurationControlTouched(CollectionsScenarioDriver driver) {
        for (String id : driver.clickedIds) {
            assertFalse("Must NEVER touch duration controls! Clicked: " + id, id.contains("duration"));
        }
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1080, 1920, "image/jpeg", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 5000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeRichHandoff implements GoogleFlowStepAutomation.RichImageHandoffBridge {
        private final ProjectRepository repo;
        final AtomicInteger publishCalls = new AtomicInteger();

        FakeRichHandoff(ProjectRepository repo) { this.repo = repo; }

        @Override public android.net.Uri publishSceneImage(File source, int sceneNumber) { return null; }

        @Override
        public PublishResult publishSceneImageRich(File source, String projectId, int sceneNumber, PublishResult prior)
            throws IOException {
            publishCalls.incrementAndGet();
            String sha = ProjectRepository.computeSha256Hex(source);
            String folderSeg = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String folder = "Pictures/JARVIS_Flow/" + folderSeg;
            String name = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".jpg");
            String uri = "content://media/external/images/media/" + (300000L + sceneNumber);
            return new PublishResult(
                null, uri, 300000L + sceneNumber, name, folder, folderSeg,
                "image/jpeg", "image/jpeg", "",
                source.length(), 1080, 1920, sha, sha, sha, "",
                false, true, true, false,
                GoogleFlowImageHandoff.INDEX_SCAN_CONFIRMED,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED,
                "Canonical export ready", System.currentTimeMillis()
            );
        }

        @Override
        public PublishResult verifyPersistedCopy(PublishResult prior, String expectedSourceSha256) {
            return prior;
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;

        FakeClipImporter(ProjectRepository repo) { this.repo = repo; }

        @Override public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
            return new MediaStoreVideoScanner.Baseline(0L, Collections.emptySet());
        }

        @Override
        public ImportResult waitAndImport(
            String projectId, int sceneNumber, MediaStoreVideoScanner.Baseline baseline, long timeoutMs
        ) {
            try {
                String rel = String.format(Locale.US, "artifacts/clips/clip_%d.mp4", sceneNumber);
                File target = repo.resolveArtifactFile(projectId, rel);
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
                Files.write(target.toPath(), ("mp4-col-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
                String sha = ProjectRepository.computeSha256Hex(target);
                repo.updateWorkflowArtifacts(projectId, current -> {
                    JSONArray clips = current.optJSONArray("generatedClips");
                    if (clips == null) clips = new JSONArray();
                    clips.put(new JSONObject()
                        .put("sceneNumber", sceneNumber)
                        .put("fileName", target.getName())
                        .put("relativePath", rel)
                        .put("sha256", sha));
                    current.put("generatedClips", clips);
                });
                return GoogleFlowClipImportService.success("Imported scene " + sceneNumber, target, sha);
            } catch (Exception e) {
                return GoogleFlowClipImportService.failure("IMPORT_ERROR", e.getMessage());
            }
        }
    }

    private static final class CollectionsScenarioDriver implements AutomationDriver {
        enum Mode {
            REAL_A16_COLLECTIONS_NESTED,
            UNLABELED_COLLECTIONS_VISUAL,
            STAGNANT_COLLECTIONS_PIVOT_DOCUI
        }

        private final Mode mode;
        private final String projectFolder;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedIds = new ArrayList<>();
        final List<String> enteredPrompts = new ArrayList<>();
        boolean tappedFromThisDeviceParent = false;
        int deviceFolderScrolls = 0;
        int visualCollectionProbes = 0;
        int backPressCount = 0;

        private enum Screen {
            FLOW_COMPOSER,
            PICKER_PHOTOS_IDENTICAL_SCENE1,
            PICKER_COLLECTIONS_ROOT,
            PICKER_PEOPLE_WRONG,
            PICKER_FROM_THIS_DEVICE_PAGE1,
            PICKER_FROM_THIS_DEVICE_PAGE2,
            PICKER_JARVIS_FLOW_PARENT,
            PICKER_PROJECT_FOLDER,
            PICKER_OVERFLOW_MENU,
            DOC_ROOT,
            DOC_PROJECT,
            FLOW_GENERATING,
            FLOW_VIDEO_READY
        }

        private Screen screen = Screen.FLOW_COMPOSER;
        private int activeScene = 1;
        private boolean hasAttached = false;
        private int genTicks = 0;
        private String enteredPrompt = "";

        CollectionsScenarioDriver(Mode mode, String projectId) {
            this.mode = mode;
            this.projectFolder = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return seq.get(); }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            if ("file_picker".equals(targetAlias)) {
                return screen.name().startsWith("DOC_")
                    ? JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE
                    : JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER;
            }
            return JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (screen == Screen.FLOW_GENERATING) {
                if (genTicks > 0) genTicks--;
                else screen = Screen.FLOW_VIDEO_READY;
            }
            String pkg = screen.name().startsWith("DOC_")
                ? JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE
                : (screen.name().startsWith("PICKER_")
                    ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                    : JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            return ActionOutcome.inspection("ok", pkg, buildElements());
        }

        private List<UiElementInfo> buildElements() {
            List<UiElementInfo> els = new ArrayList<>();
            switch (screen) {
                case FLOW_COMPOSER:
                    els.add(el("prompt_box", "EditText", "Prompt", enteredPrompt, "", true, true, false, true, 40, 1500, 1040, 1700));
                    els.add(el("add_media_btn", "Button", "Add media", "Add media", "", true, false, false, true, 40, 1760, 360, 1880));
                    els.add(el("duration_4s", "Button", "4s", "4s", "", true, false, false, true, 400, 1760, 520, 1880));
                    if (hasAttached) {
                        els.add(el("attached_preview", "ImageView", "Attached image preview", "", "", false, false, false, true, 60, 1260, 260, 1460));
                    }
                    els.add(el("generate_btn", "Button", "Generate", "Generate", "", true, false, false, true, 760, 1760, 1040, 1880));
                    break;
                case PICKER_PHOTOS_IDENTICAL_SCENE1:
                    els.add(el("picker_more_options", "ImageButton", "More options", "", "", true, false, false, true, 920, 80, 1040, 180));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 210, 500, 310));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 210, 1040, 310));
                    // Two visually identical Scene 1 thumbnails ("भाई सुनो...") on Photos grid!
                    els.add(el("photos_dup_scene1_a", "ImageView", "Photo taken today", "", "", true, false, false, true, 20, 360, 350, 700));
                    els.add(el("photos_dup_scene1_b", "ImageView", "Photo taken today", "", "", true, false, false, true, 365, 360, 695, 700));
                    els.add(el("photos_other_scene", "ImageView", "Photo taken today", "", "", true, false, false, true, 710, 360, 1040, 700));
                    break;
                case PICKER_COLLECTIONS_ROOT:
                    els.add(el("picker_more_options", "ImageButton", "More options", "", "", true, false, false, true, 920, 80, 1040, 180));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 210, 500, 310));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 210, 1040, 310));
                    if (mode == Mode.UNLABELED_COLLECTIONS_VISUAL) {
                        // Labels intentionally omitted to test screenshot-based candidate probe + verification!
                        els.add(el("unlabeled_card_people", "ViewGroup", "", "", "", true, false, false, true, 40, 360, 520, 640));
                        els.add(el("unlabeled_card_device", "ViewGroup", "", "", "", true, false, false, true, 540, 360, 1040, 640));
                    } else {
                        els.add(el("card_people", "ViewGroup", "", "", "", true, false, false, true, 40, 360, 520, 640));
                        els.add(el("txt_people", "TextView", "People", "People", "", false, false, false, true, 80, 540, 420, 600));
                        els.add(el("card_from_this_device", "ViewGroup", "", "", "", true, false, false, true, 540, 360, 1040, 640));
                        els.add(el("txt_from_this_device", "TextView", "From this device", "From this device", "", false, false, false, true, 580, 540, 980, 600));
                        els.add(el("txt_gphotos_albums", "TextView", "Google Photos albums", "Google Photos albums", "", false, false, false, true, 40, 720, 680, 780));
                        els.add(el("txt_from_apps", "TextView", "From your apps", "From your apps", "", false, false, false, true, 40, 840, 520, 900));
                        els.add(el("txt_screenshots", "TextView", "Screenshots", "Screenshots", "", false, false, false, true, 40, 960, 480, 1020));
                    }
                    break;
                case PICKER_PEOPLE_WRONG:
                    els.add(el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180));
                    els.add(el("people_title", "TextView", "People", "People", "", false, false, false, true, 160, 90, 600, 170));
                    break;
                case PICKER_FROM_THIS_DEVICE_PAGE1:
                    els.add(el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180));
                    els.add(el("title_device", "TextView", "From this device", "From this device", "", false, false, false, true, 160, 90, 700, 170));
                    els.add(el("scroll_folders", "RecyclerView", "", "", "", false, false, true, true, 0, 220, 1080, 1800));
                    els.add(el("folder_camera", "TextView", "Camera", "Camera", "", true, false, false, true, 40, 280, 980, 400));
                    els.add(el("folder_screenshots", "TextView", "Screenshots", "Screenshots", "", true, false, false, true, 40, 440, 980, 560));
                    els.add(el("folder_downloads", "TextView", "Downloads", "Downloads", "", true, false, false, true, 40, 600, 980, 720));
                    break;
                case PICKER_FROM_THIS_DEVICE_PAGE2:
                    els.add(el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180));
                    els.add(el("title_device", "TextView", "From this device", "From this device", "", false, false, false, true, 160, 90, 700, 170));
                    if (mode == Mode.UNLABELED_COLLECTIONS_VISUAL) {
                        els.add(el("folder_flat_proj", "TextView", "JARVIS_Flow / " + projectFolder,
                            "JARVIS_Flow / " + projectFolder, "", true, false, false, true, 40, 320, 980, 460));
                    } else {
                        els.add(el("folder_jarvis_flow", "TextView", "JARVIS_Flow", "JARVIS_Flow", "", true, false, false, true, 40, 320, 980, 460));
                    }
                    break;
                case PICKER_JARVIS_FLOW_PARENT:
                    els.add(el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180));
                    els.add(el("title_jf", "TextView", "JARVIS_Flow", "JARVIS_Flow", "", false, false, false, true, 160, 90, 700, 170));
                    els.add(el("folder_project", "TextView", projectFolder, projectFolder, "", true, false, false, true, 40, 320, 980, 460));
                    break;
                case PICKER_PROJECT_FOLDER:
                    els.add(el("back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 180));
                    els.add(el("title_proj", "TextView", projectFolder, projectFolder, "", false, false, false, true, 160, 90, 700, 170));
                    String name = GoogleFlowImageHandoff.buildDisplayName(activeScene, ".jpg");
                    els.add(el("canonical_scene_img", "ImageView", name, "", "", true, false, false, true, 40, 300, 360, 620));
                    break;
                case PICKER_OVERFLOW_MENU:
                    els.add(el("menu_browse", "TextView", "Browse", "Browse", "", true, false, false, true, 520, 220, 1020, 340));
                    break;
                case DOC_ROOT:
                    els.add(el("doc_proj", "TextView", projectFolder, projectFolder, "", true, false, false, true, 40, 360, 900, 480));
                    break;
                case DOC_PROJECT:
                    String docName = GoogleFlowImageHandoff.buildDisplayName(activeScene, ".jpg");
                    els.add(el("doc_exact", "TextView", docName, docName, "", true, false, false, true, 40, 360, 900, 480));
                    break;
                case FLOW_GENERATING:
                    els.add(el("gen_spinner", "TextView", "Generating video...", "Generating video...", "", false, false, false, true, 100, 800, 900, 950));
                    break;
                case FLOW_VIDEO_READY:
                    els.add(el("download_btn", "Button", "Download", "Download", "", true, false, false, true, 400, 1500, 700, 1620));
                    break;
            }
            return els;
        }

        @Override
        public ActionOutcome findFlowPickerVisualThumbnail(
            String path, String sha, int sceneNumber, String expectedDisplayName
        ) {
            if (screen == Screen.PICKER_PHOTOS_IDENTICAL_SCENE1) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "AMBIGUOUS_VISUAL_MATCH (best=0.980, second=0.978, margin=0.002 < 0.060)",
                    JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "NO_MATCH", getVerifiedPackage("file_picker"));
        }

        @Override
        public ActionOutcome findFlowPickerFromThisDeviceVisual() {
            if (mode == Mode.UNLABELED_COLLECTIONS_VISUAL && screen == Screen.PICKER_COLLECTIONS_ROOT) {
                visualCollectionProbes++;
                return ActionOutcome.inspection("Ranked 2 unlabeled cards", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                    Arrays.asList(
                        el("unlabeled_card_people", "ViewGroup", "", "", "", true, false, false, true, 40, 360, 520, 640),
                        el("unlabeled_card_device", "ViewGroup", "", "", "", true, false, false, true, 540, 360, 1040, 640)
                    ));
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "no unlabeled cards", getVerifiedPackage("file_picker"));
        }

        @Override
        public ActionOutcome verifyFlowAttachmentVisualMatch(String path, String sha) {
            return ActionOutcome.success("MATCH (score=0.96)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            if ("prompt_box".equals(viewId)) {
                enteredPrompt = inputText;
                enteredPrompts.add(inputText);
                return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedIds.add(viewId);
            seq.incrementAndGet();
            if ("add_media_btn".equals(viewId)) {
                screen = Screen.PICKER_PHOTOS_IDENTICAL_SCENE1;
                return ActionOutcome.success("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("tab_collections".equals(viewId)) {
                if (mode == Mode.STAGNANT_COLLECTIONS_PIVOT_DOCUI) {
                    // Simulate stagnant screen where tapping Collections doesn't transition!
                    return ActionOutcome.success("no_change", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
                }
                screen = Screen.PICKER_COLLECTIONS_ROOT;
                return ActionOutcome.success("col_root", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("card_from_this_device".equals(viewId) || "txt_from_this_device".equals(viewId)) {
                screen = Screen.PICKER_FROM_THIS_DEVICE_PAGE1;
                return ActionOutcome.success("from_device", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("unlabeled_card_people".equals(viewId)) {
                screen = Screen.PICKER_PEOPLE_WRONG;
                return ActionOutcome.success("wrong_people", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("unlabeled_card_device".equals(viewId)) {
                screen = Screen.PICKER_FROM_THIS_DEVICE_PAGE2;
                return ActionOutcome.success("from_device_visual", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("folder_jarvis_flow".equals(viewId)) {
                screen = Screen.PICKER_JARVIS_FLOW_PARENT;
                return ActionOutcome.success("jf", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("folder_project".equals(viewId) || "folder_flat_proj".equals(viewId)) {
                screen = Screen.PICKER_PROJECT_FOLDER;
                return ActionOutcome.success("proj", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("picker_more_options".equals(viewId)) {
                screen = Screen.PICKER_OVERFLOW_MENU;
                return ActionOutcome.success("menu", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("menu_browse".equals(viewId)) {
                screen = Screen.DOC_ROOT;
                return ActionOutcome.success("doc", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("doc_proj".equals(viewId)) {
                screen = Screen.DOC_PROJECT;
                return ActionOutcome.success("doc_proj", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("canonical_scene_img".equals(viewId) || "doc_exact".equals(viewId)) {
                hasAttached = true;
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("selected", getVerifiedPackage(targetAlias));
            }
            if ("generate_btn".equals(viewId)) {
                genTicks = 1;
                screen = Screen.FLOW_GENERATING;
                return ActionOutcome.success("gen", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("download_btn".equals(viewId)) {
                activeScene++;
                hasAttached = false;
                enteredPrompt = "";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("dl", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            seq.incrementAndGet();
            if (screen == Screen.PICKER_FROM_THIS_DEVICE_PAGE1) {
                deviceFolderScrolls++;
                screen = Screen.PICKER_FROM_THIS_DEVICE_PAGE2;
            }
            return ActionOutcome.success("scrolled", getVerifiedPackage(targetAlias));
        }

        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.success("ok", getVerifiedPackage(t)); }

        @Override
        public ActionOutcome goBack(String t) {
            backPressCount++;
            seq.incrementAndGet();
            if (screen == Screen.PICKER_PEOPLE_WRONG) {
                screen = Screen.PICKER_COLLECTIONS_ROOT;
            } else if (screen.name().startsWith("PICKER_") || screen.name().startsWith("DOC_")) {
                screen = Screen.FLOW_COMPOSER;
            }
            return ActionOutcome.success("back", getVerifiedPackage(t));
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String t) {
            if (screen == Screen.PICKER_COLLECTIONS_ROOT && x >= 540 && x <= 1040 && y >= 360 && y <= 640) {
                tappedFromThisDeviceParent = true;
                screen = Screen.PICKER_FROM_THIS_DEVICE_PAGE1;
                seq.incrementAndGet();
                return ActionOutcome.success("parent_tap", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            return ActionOutcome.success("tap", getVerifiedPackage(t));
        }

        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("UNSUPPORTED", "", ""); }
    }
}
