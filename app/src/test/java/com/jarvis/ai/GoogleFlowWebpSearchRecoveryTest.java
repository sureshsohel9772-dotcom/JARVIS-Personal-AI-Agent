package com.jarvis.ai;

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

import static org.junit.Assert.*;

/**
 * Regression suite reproducing the exact Android 16 real-device failure:
 * - REUSED_EXISTING WebP (content://media/external/images/media/1000242829 / JARVIS_Flow_Scene_0001.webp)
 * - Google Photos Search showing exact filename with empty results and keyboard open
 * - Zero candidates / exhausted picker strategies
 * - Automatic keyboard dismissal + Search exit (zero visual match on empty search screen!)
 * - Automatic high-quality JPEG compatibility fallback preserving original WebP SHA-256 separately
 * - Runtime-probed ACTION_SEND share intent handling (never faking attachment)
 * - Resume from PICKER_OPENED without creating duplicate projects or restarting Steps 1-6
 */
public class GoogleFlowWebpSearchRecoveryTest {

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
    // 1. Exact real-device reproduction: REUSED_EXISTING WebP -> empty Search + keyboard open
    //    -> exits Search -> exports verified JPEG -> attaches & completes all 4 scenes!
    // -------------------------------------------------------------------------
    @Test
    public void exactRealDeviceFailure_reusedWebpEmptySearchKeyboardOpen_exitsSearchExportsJpegAndCompletesAll4Scenes() throws Exception {
        String projectId = "proj-webp-real-device";
        ProjectRepository repo = createWebpProject(projectId, 4);
        File scene1File = repo.resolveArtifactFile(projectId, "artifacts/images/scene_1.webp");
        String originalWebpSha = ProjectRepository.computeSha256Hex(scene1File);

        // Seed exact real-device REUSED_EXISTING WebP record + PICKER_OPENED checkpoint
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", GoogleFlowStepAutomation.CHECKPOINT_PICKER_OPENED);
            data.put("googleFlowCurrentScene", 1);
            PublishResult staleReusedWebp = new PublishResult(
                null, "content://media/external/images/media/1000242829", 1000242829L,
                "JARVIS_Flow_Scene_0001.webp",
                "Pictures/JARVIS_Flow/" + projectId,
                projectId,
                "image/webp", "image/webp", "",
                scene1File.length(), 1080, 1920,
                originalWebpSha, originalWebpSha, originalWebpSha, "",
                true, true, true, false,
                GoogleFlowImageHandoff.INDEX_REUSED_VERIFIED,
                GoogleFlowImageHandoff.STATUS_REUSED_EXISTING,
                "Reused existing WebP",
                System.currentTimeMillis()
            );
            JSONObject map = new JSONObject();
            map.put("1", staleReusedWebp.toJson());
            data.put("googleFlowPublishedImages", map);
        });

        FakeWebpToJpegHandoff handoff = new FakeWebpToJpegHandoff();
        RealDeviceWebpDriver driver = new RealDeviceWebpDriver();
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        // Critical safety assertions
        assertEquals("Must NEVER attempt visual matching on an empty Google Photos Search screen!",
            0, driver.visualMatchOnEmptySearchCount);
        assertTrue("Must dismiss open soft keyboard before leaving empty search",
            driver.dismissKeyboardCount >= 1);
        assertTrue("Must exit empty Search cleanly",
            driver.exitedSearchCount >= 1);
        assertTrue("Must escalate from invisible REUSED_EXISTING WebP to verified JPEG compatibility fallback!",
            handoff.jpegFallbackCalls.get() >= 1);

        // Verify original WebP SHA-256 preserved separately from converted JPEG SHA-256
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        JSONObject pubMap = artifacts.optJSONObject("googleFlowPublishedImages");
        assertNotNull(pubMap);
        PublishResult finalScene1 = PublishResult.fromJson(pubMap.optJSONObject("1"));
        assertNotNull(finalScene1);
        assertTrue(finalScene1.isJpegFallback());
        assertEquals("image/webp", finalScene1.originalMimeType);
        assertEquals("image/jpeg", finalScene1.convertedMimeType);
        assertEquals("JARVIS_Flow_Scene_0001.jpg", finalScene1.displayName);
        assertEquals(originalWebpSha, finalScene1.originalSourceSha256);
        assertNotEquals("Converted JPEG must have its own distinct SHA-256",
            originalWebpSha, finalScene1.publishedSha256);
        assertTrue(finalScene1.jpegFallbackUri.contains("content://media/external/images/media/"));

        // Verify all 4 scenes generated & zero duration controls touched
        assertEquals(4, artifacts.optJSONArray("generatedClips").length());
        assertEquals(4, driver.enteredPrompts.size());
        assertNoDurationControlTouched(driver);

        // Verify rich live diagnostics emitted
        assertTrue(diags.stream().anyMatch(d -> "READABLE".equals(d.uriReadable)));
        assertTrue(diags.stream().anyMatch(d -> "1080x1920".equals(d.decodedImageDimensions)));
        assertTrue(diags.stream().anyMatch(d -> "image/webp".equals(d.originalMimeType)));
        assertTrue(diags.stream().anyMatch(d -> "image/jpeg".equals(d.convertedMimeType)));
        assertTrue(diags.stream().anyMatch(d -> !d.jpegFallbackUri.isEmpty()));
        assertTrue(diags.stream().anyMatch(d -> GoogleFlowImageHandoff.INDEX_FALLBACK_JPEG_INDEXED.equals(d.mediaStoreIndexingStatus)));
        assertTrue(diags.stream().anyMatch(d -> "SEARCH_EMPTY_KEYBOARD_OPEN".equals(d.actualPickerScreen)));
        assertTrue(diags.stream().anyMatch(d -> "EMPTY_RESULTS_EXITED".equals(d.searchSubmissionStatus)));
        assertTrue(diags.stream().anyMatch(d -> "DISMISSED".equals(d.keyboardState)));
        assertTrue(diags.stream().anyMatch(d -> "UNSUPPORTED_NOT_DECLARED".equals(d.directIntentStatus)));
    }

    // -------------------------------------------------------------------------
    // 2. Android 16 Photo Picker screen classification (empty search, loading, overflow, close btn)
    // -------------------------------------------------------------------------
    @Test
    public void pickerScreenStateDetection_identifiesEmptySearchLoadingOverflowAndSearchCloseButton() {
        List<UiElementInfo> emptySearch = Arrays.asList(
            el("search_back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 192),
            el("picker_search", "EditText", "Search Google Photos", "JARVIS_Flow_Scene_0001", "Search Google Photos",
                true, true, false, true, 140, 80, 920, 192),
            el("clear_btn", "ImageButton", "Clear query", "", "", true, false, false, true, 940, 80, 1052, 192)
        );
        assertTrue(UiCheckHelper.isPickerSearchActive(emptySearch));
        assertTrue(UiCheckHelper.isPickerEmptySearchResults(emptySearch));
        assertEquals(PickerTab.SEARCH_EMPTY,
            UiCheckHelper.detectPickerCurrentTab(emptySearch, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER));
        assertEquals("SEARCH_EMPTY_KEYBOARD_OPEN",
            UiCheckHelper.describePickerScreen(emptySearch, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, true));
        assertNotNull(UiCheckHelper.findPickerSearchCloseOrBackAction(emptySearch));

        List<UiElementInfo> loadingSearch = Arrays.asList(
            el("picker_search", "EditText", "Search Google Photos", "JARVIS_Flow_Scene_0001", "Search Google Photos",
                true, true, false, true, 140, 80, 920, 192),
            el("prog", "ProgressBar", "Loading results", "Loading...", "", false, false, false, true, 480, 600, 600, 720)
        );
        assertTrue(UiCheckHelper.isPickerLoadingScreen(loadingSearch));
        assertFalse(UiCheckHelper.isPickerEmptySearchResults(loadingSearch));
        assertEquals(PickerTab.SEARCH_LOADING,
            UiCheckHelper.detectPickerCurrentTab(loadingSearch, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER));

        List<UiElementInfo> overflow = Arrays.asList(
            el("menu_browse", "TextView", "Browse", "Browse", "", true, false, false, true, 520, 180, 1020, 300),
            el("menu_settings", "TextView", "Settings", "Settings", "", true, false, false, true, 520, 310, 1020, 430)
        );
        assertTrue(UiCheckHelper.isPickerOverflowMenuOpen(overflow));
        assertEquals(PickerTab.OVERFLOW_MENU,
            UiCheckHelper.detectPickerCurrentTab(overflow, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER));
    }

    // -------------------------------------------------------------------------
    // 3. PublishResult strictly rejects IS_TRASHED, IS_PENDING, unreadable, & preserves JPEG SHA-256
    // -------------------------------------------------------------------------
    @Test
    public void publishResultValidation_rejectsTrashedPendingUnreadableAndPreservesSeparateJpegSha256() {
        PublishResult trashed = new PublishResult(
            null, "content://media/external/images/media/1", 1L, "JARVIS_Flow_Scene_0001.webp",
            "Pictures/JARVIS_Flow/p1", "p1", "image/webp", "image/webp", "",
            1000L, 1080, 1920, "shaA", "shaA", "shaA", "",
            true, true, true, true, GoogleFlowImageHandoff.INDEX_TRASHED_REJECTED,
            GoogleFlowImageHandoff.STATUS_REUSED_EXISTING, "trashed", 1L
        );
        assertFalse("Trashed row must NEVER be usable", trashed.isUsable());

        PublishResult unreadable = new PublishResult(
            null, "content://media/external/images/media/2", 2L, "JARVIS_Flow_Scene_0001.webp",
            "Pictures/JARVIS_Flow/p1", "p1", "image/webp", "image/webp", "",
            1000L, 1080, 1920, "shaA", "shaA", "shaA", "",
            true, true, false, false, GoogleFlowImageHandoff.INDEX_UNREADABLE,
            GoogleFlowImageHandoff.STATUS_REUSED_EXISTING, "unreadable", 1L
        );
        assertFalse("Unreadable URI must NEVER be usable", unreadable.isUsable());

        PublishResult jpegCompat = new PublishResult(
            null, "content://media/external/images/media/3", 3L, "JARVIS_Flow_Scene_0001.jpg",
            "Pictures/JARVIS_Flow/p1", "p1", "image/jpeg", "image/webp", "image/jpeg",
            2500L, 1080, 1920, "shaJpeg", "shaOrigWebp", "shaJpeg",
            "content://media/external/images/media/3",
            false, true, true, false, GoogleFlowImageHandoff.INDEX_FALLBACK_JPEG_INDEXED,
            GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED, "ok", 1L
        );
        assertTrue("Verified JPEG fallback with separate SHA-256 must be usable", jpegCompat.isUsable());
        PublishResult restored = PublishResult.fromJson(jpegCompat.toJson());
        assertNotNull(restored);
        assertTrue(restored.isUsable());
        assertTrue(restored.isJpegFallback());
        assertEquals("shaOrigWebp", restored.originalSourceSha256);
        assertEquals("shaJpeg", restored.publishedSha256);
        assertEquals("image/webp", restored.originalMimeType);
        assertEquals("image/jpeg", restored.convertedMimeType);
    }

    // -------------------------------------------------------------------------
    // 4. Runtime-probed ACTION_SEND share intent: verified when supported, safe fallback when not
    // -------------------------------------------------------------------------
    @Test
    public void directShareIntentProbe_verifiesWhenSupportedAndFallsBackSafelyWhenUnverified() throws Exception {
        String projectId = "proj-share-supported";
        ProjectRepository repo = createWebpProject(projectId, 1);
        FakeWebpToJpegHandoff handoff = new FakeWebpToJpegHandoff();
        ShareIntentDriver driver = new ShareIntentDriver(true);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.shareLaunchCount);
        assertEquals("Must bypass Photo Picker when share intent attaches & verifies cleanly", 0, driver.pickerOpenCount);
        assertTrue(diags.stream().anyMatch(d -> "VERIFIED_ATTACHED".equals(d.directIntentStatus)));

        // If share intent launches but does NOT actually attach media, fall back cleanly to Photo Picker
        String projUnverified = "proj-share-unverified";
        ProjectRepository repo2 = createWebpProject(projUnverified, 1);
        ShareIntentDriver driver2 = new ShareIntentDriver(false);
        List<LiveDiagnostics> diags2 = new ArrayList<>();
        GoogleFlowStepAutomation auto2 = new GoogleFlowStepAutomation(
            repo2, driver2, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeWebpToJpegHandoff(), new FakeClipImporter(repo2),
            120L, 600L, 600L, 10L, true
        );
        StepOutcome out2 = auto2.execute(projUnverified, 0, d -> diags2.add(d.copy()));
        assertEquals("Failed: " + out2.waitingReason + " / " + out2.detail,
            StepOutcome.Type.COMPLETED, out2.type);
        assertTrue("Must fall back to Photo Picker when share intent does not verify attachment",
            driver2.pickerOpenCount >= 1);
        assertTrue(diags2.stream().anyMatch(d -> "LAUNCHED_UNVERIFIED_FALLBACK".equals(d.directIntentStatus)));
    }

    // -------------------------------------------------------------------------
    // 5. LiveDiagnostics JSON round-trip preserves all 11 new fields
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnosticsJsonRoundTrip_preservesAllNewWebpJpegAndPickerFields() {
        LiveDiagnostics d = new LiveDiagnostics();
        d.uriReadable = "READABLE";
        d.decodedImageDimensions = "1080x1920";
        d.originalMimeType = "image/webp";
        d.convertedMimeType = "image/jpeg";
        d.jpegFallbackUri = "content://media/external/images/media/20001";
        d.mediaStoreIndexingStatus = "FALLBACK_JPEG_INDEXED";
        d.actualPickerScreen = "SEARCH_EMPTY_KEYBOARD_OPEN";
        d.searchSubmissionStatus = "EMPTY_RESULTS_EXITED";
        d.keyboardState = "DISMISSED";
        d.collectionVisibility = "MISSING";
        d.directIntentStatus = "UNSUPPORTED_NOT_DECLARED";

        LiveDiagnostics copy = LiveDiagnostics.fromJson(d.toJson());
        assertEquals("READABLE", copy.uriReadable);
        assertEquals("1080x1920", copy.decodedImageDimensions);
        assertEquals("image/webp", copy.originalMimeType);
        assertEquals("image/jpeg", copy.convertedMimeType);
        assertEquals("content://media/external/images/media/20001", copy.jpegFallbackUri);
        assertEquals("FALLBACK_JPEG_INDEXED", copy.mediaStoreIndexingStatus);
        assertEquals("SEARCH_EMPTY_KEYBOARD_OPEN", copy.actualPickerScreen);
        assertEquals("EMPTY_RESULTS_EXITED", copy.searchSubmissionStatus);
        assertEquals("DISMISSED", copy.keyboardState);
        assertEquals("MISSING", copy.collectionVisibility);
        assertEquals("UNSUPPORTED_NOT_DECLARED", copy.directIntentStatus);
    }

    // --- Helpers & Scripted Drivers ---

    private static void assertNoDurationControlTouched(RealDeviceWebpDriver driver) {
        for (String label : driver.clickedLabels) {
            String lower = label.toLowerCase(Locale.ROOT);
            assertFalse("Duration control touched: " + label,
                lower.contains("4s") || lower.contains("6s") || lower.contains("8s") || lower.contains("duration"));
        }
    }

    private ProjectRepository createWebpProject(String projectId, int sceneCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": यह वेबपी परीक्षण दृश्य ").append(i).append(" है।");
        }
        ProjectResult saved = repo.saveProject(
            projectId, "WebP Search Recovery", script.toString(),
            "voice.mp3", "audio/mpeg", "AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));

        byte[] fakeWebpHeader = new byte[]{'R', 'I', 'F', 'F', 1, 2, 3, 4, 'W', 'E', 'B', 'P', 0, 0, 0, 0};
        repo.updateWorkflowArtifacts(projectId, current -> {
            JSONArray imgPrompts = new JSONArray();
            JSONArray animPrompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= sceneCount; i++) {
                imgPrompts.put("Image prompt " + i);
                animPrompts.put("Animate scene " + i + " smoothly");
                try {
                    File img = repo.resolveArtifactFile(projectId, "artifacts/images/scene_" + i + ".webp");
                    if (img.getParentFile() != null) img.getParentFile().mkdirs();
                    byte[] payload = Arrays.copyOf(fakeWebpHeader, fakeWebpHeader.length + 1);
                    payload[payload.length - 1] = (byte) i;
                    Files.write(img.toPath(), payload);
                    images.put(new JSONObject()
                        .put("sceneNumber", i)
                        .put("fileName", "scene_" + i + ".webp")
                        .put("relativePath", "artifacts/images/scene_" + i + ".webp")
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
            return new ImageProbeResult(true, 1080, 1920, "image/webp", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 4000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeWebpToJpegHandoff implements GoogleFlowStepAutomation.RichImageHandoffBridge {
        final AtomicInteger publishCalls = new AtomicInteger(0);
        final AtomicInteger jpegFallbackCalls = new AtomicInteger(0);

        @Override public android.net.Uri publishSceneImage(File source, int sceneNumber) { return null; }

        @Override
        public PublishResult publishSceneImageRich(
            File source, String projectId, int sceneNumber, PublishResult priorPersisted
        ) throws IOException {
            publishCalls.incrementAndGet();
            String sha = ProjectRepository.computeSha256Hex(source);
            String folder = "Pictures/JARVIS_Flow/" + GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String name = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".webp");
            return new PublishResult(
                null, "content://media/external/images/media/" + (1000242828L + sceneNumber),
                1000242828L + sceneNumber, name, folder,
                GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId),
                "image/webp", "image/webp", "",
                source.length(), 1080, 1920, sha, sha, sha, "",
                true, true, true, false,
                GoogleFlowImageHandoff.INDEX_REUSED_VERIFIED,
                GoogleFlowImageHandoff.STATUS_REUSED_EXISTING,
                "Reused existing WebP", System.currentTimeMillis()
            );
        }

        @Override
        public PublishResult verifyPersistedCopy(PublishResult priorPersisted, String expectedSourceSha256) {
            return priorPersisted;
        }

        @Override
        public PublishResult publishJpegFallback(
            File source, String projectId, int sceneNumber, PublishResult priorPersisted
        ) throws IOException {
            jpegFallbackCalls.incrementAndGet();
            String origSha = ProjectRepository.computeSha256Hex(source);
            String jpegSha = origSha.substring(0, origSha.length() - 2) + "ff";
            String folder = "Pictures/JARVIS_Flow/" + GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String name = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".jpg");
            String uri = "content://media/external/images/media/" + (200000L + sceneNumber);
            return new PublishResult(
                null, uri, 200000L + sceneNumber, name, folder,
                GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId),
                "image/jpeg", "image/webp", "image/jpeg",
                source.length() + 512L, 1080, 1920,
                jpegSha, origSha, jpegSha, uri,
                false, true, true, false,
                GoogleFlowImageHandoff.INDEX_FALLBACK_JPEG_INDEXED,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED,
                "Exported high-quality JPEG fallback", System.currentTimeMillis()
            );
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;

        FakeClipImporter(ProjectRepository repo) {
            this.repo = repo;
        }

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
                Files.write(target.toPath(), ("mp4-webp-rec-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    /** Models the exact real-device Android 16 Photo Picker behavior where WebP fails & Search is empty with keyboard open. */
    private static final class RealDeviceWebpDriver implements AutomationDriver {
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedLabels = new ArrayList<>();
        final List<String> enteredPrompts = new ArrayList<>();
        int dismissKeyboardCount = 0;
        int exitedSearchCount = 0;
        int visualMatchOnEmptySearchCount = 0;

        private enum Screen {
            FLOW_COMPOSER,
            PICKER_EMPTY_SEARCH,
            PICKER_PHOTOS_NO_WEBP,
            PICKER_PHOTOS_JPEG_VISIBLE,
            PICKER_COLLECTIONS_NO_ALBUM,
            FLOW_GENERATING,
            FLOW_VIDEO_READY
        }

        private Screen screen = Screen.FLOW_COMPOSER;
        private boolean keyboardOpen = false;
        private boolean hasAttached = false;
        private boolean jpegModeForScene = false;
        private int activeScene = 1;
        private int genTicks = 0;
        private String enteredPrompt = "";

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return seq.get(); }
        @Override public boolean isKeyboardVisible() { return keyboardOpen; }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "file_picker".equals(targetAlias)
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }

        @Override
        public ActionOutcome dismissPickerKeyboard() {
            if (!keyboardOpen) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "no kb", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            keyboardOpen = false;
            dismissKeyboardCount++;
            seq.incrementAndGet();
            return ActionOutcome.success("kb_dismissed", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
        }

        @Override
        public ActionOutcome submitSearchAction(String targetAlias) {
            if (screen == Screen.PICKER_PHOTOS_NO_WEBP || screen == Screen.PICKER_EMPTY_SEARCH) {
                screen = Screen.PICKER_EMPTY_SEARCH;
                keyboardOpen = true;
                seq.incrementAndGet();
            }
            return ActionOutcome.success("ime_enter", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
        }

        @Override
        public ActionOutcome tryLaunchFlowShareIntent(String contentUriString, String mimeType) {
            return ActionOutcome.error("UNSUPPORTED_NOT_DECLARED", "UNSUPPORTED_NOT_DECLARED", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (screen == Screen.FLOW_GENERATING) {
                if (genTicks > 0) {
                    genTicks--;
                } else {
                    screen = Screen.FLOW_VIDEO_READY;
                }
            }
            String pkg = screen.name().startsWith("PICKER_")
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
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
                case PICKER_EMPTY_SEARCH:
                    // Exact Android 16 failure: search box contains exact WebP filename, empty screen, keyboard open!
                    els.add(el("search_back", "ImageButton", "Navigate up", "", "", true, false, false, true, 16, 80, 128, 192));
                    els.add(el("picker_search", "EditText", "Search Google Photos",
                        String.format(Locale.US, "JARVIS_Flow_Scene_%04d", activeScene), "Search Google Photos",
                        true, true, false, true, 140, 80, 1040, 192));
                    break;
                case PICKER_PHOTOS_NO_WEBP:
                    els.add(el("picker_search", "EditText", "Search Google Photos", "", "Search Google Photos",
                        true, true, false, true, 40, 100, 900, 220));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 250, 500, 360));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 250, 1040, 360));
                    els.add(el("unrelated_photo", "ImageView", "IMG_PERSONAL_01.jpg", "", "", true, false, false, true, 10, 400, 350, 740));
                    break;
                case PICKER_COLLECTIONS_NO_ALBUM:
                    els.add(el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 250, 500, 360));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 250, 1040, 360));
                    els.add(el("album_camera", "TextView", "Camera", "Camera", "", true, false, false, true, 40, 420, 500, 760));
                    break;
                case PICKER_PHOTOS_JPEG_VISIBLE:
                    String jpgName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.jpg", activeScene);
                    els.add(el("picker_search", "EditText", "Search Google Photos", "", "Search Google Photos",
                        true, true, false, true, 40, 100, 900, 220));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", "", true, false, false, true, 40, 250, 500, 360));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", "", true, false, false, true, 540, 250, 1040, 360));
                    els.add(el("jpeg_exact_card", "ImageView", jpgName, "", "", true, false, false, true, 365, 400, 705, 740));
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
            String expectedImagePath, String expectedImageSha256, int sceneNumber, String expectedDisplayName
        ) {
            if (screen == Screen.PICKER_EMPTY_SEARCH) {
                visualMatchOnEmptySearchCount++;
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "NO_MATCH", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
        }

        @Override
        public ActionOutcome verifyFlowAttachmentVisualMatch(String path, String sha) {
            return ActionOutcome.success("MATCH (score=0.95)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            if ("prompt_box".equals(viewId)) {
                enteredPrompt = inputText;
                enteredPrompts.add(inputText);
                return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("picker_search".equals(viewId)) {
                keyboardOpen = true;
                screen = Screen.PICKER_EMPTY_SEARCH;
                seq.incrementAndGet();
                return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "", "");
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(text != null && !text.isEmpty() ? text : contentDesc);
            seq.incrementAndGet();
            if ("add_media_btn".equals(viewId)) {
                if (jpegModeForScene) {
                    keyboardOpen = false;
                    screen = Screen.PICKER_PHOTOS_JPEG_VISIBLE;
                } else {
                    // First attempt lands directly on the stuck empty Google Photos Search with keyboard open!
                    keyboardOpen = true;
                    screen = Screen.PICKER_EMPTY_SEARCH;
                    jpegModeForScene = true; // Next reopen after JPEG fallback exports will surface the .jpg!
                }
                return ActionOutcome.success("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("search_back".equals(viewId)) {
                exitedSearchCount++;
                keyboardOpen = false;
                screen = Screen.PICKER_PHOTOS_NO_WEBP;
                return ActionOutcome.success("exited_search", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("tab_collections".equals(viewId)) {
                screen = Screen.PICKER_COLLECTIONS_NO_ALBUM;
                return ActionOutcome.success("col", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("tab_photos".equals(viewId)) {
                screen = jpegModeForScene && !keyboardOpen ? Screen.PICKER_PHOTOS_NO_WEBP : Screen.PICKER_PHOTOS_NO_WEBP;
                return ActionOutcome.success("photos", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("jpeg_exact_card".equals(viewId)) {
                hasAttached = true;
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("selected", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("generate_btn".equals(viewId)) {
                genTicks = 1;
                screen = Screen.FLOW_GENERATING;
                return ActionOutcome.success("gen", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("download_btn".equals(viewId)) {
                activeScene++;
                hasAttached = false;
                jpegModeForScene = false;
                enteredPrompt = "";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("dl", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override public ActionOutcome scroll(String d, String t) { seq.incrementAndGet(); return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome swipe(String d, String t) { seq.incrementAndGet(); return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome goBack(String t) {
            seq.incrementAndGet();
            if (keyboardOpen) { keyboardOpen = false; dismissKeyboardCount++; }
            else if (screen == Screen.PICKER_EMPTY_SEARCH) { exitedSearchCount++; screen = Screen.PICKER_PHOTOS_NO_WEBP; }
            else if (screen.name().startsWith("PICKER_")) { screen = Screen.FLOW_COMPOSER; }
            return ActionOutcome.success("back", getVerifiedPackage(t));
        }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.success("tap", getVerifiedPackage(t)); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("UNSUPPORTED", "", ""); }
    }

    private static final class ShareIntentDriver implements AutomationDriver {
        private final boolean verifyAttachedAfterShare;
        private final AtomicLong seq = new AtomicLong(1);
        int shareLaunchCount = 0;
        int pickerOpenCount = 0;
        private boolean attached = false;
        private boolean generating = false;
        private boolean videoReady = false;
        private String prompt = "";

        ShareIntentDriver(boolean verifyAttachedAfterShare) {
            this.verifyAttachedAfterShare = verifyAttachedAfterShare;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return seq.get(); }
        @Override public String getVerifiedPackage(String t) {
            return "file_picker".equals(t)
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }

        @Override
        public ActionOutcome tryLaunchFlowShareIntent(String uri, String mimeType) {
            shareLaunchCount++;
            if (verifyAttachedAfterShare) attached = true;
            seq.incrementAndGet();
            return ActionOutcome.success("LAUNCHED", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override public ActionOutcome waitForForeground(String t, long ms) { return inspectScreen(t); }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if ("file_picker".equals(targetAlias) && pickerOpenCount > 0 && !attached) {
                return ActionOutcome.inspection("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                    Collections.singletonList(el("exact_scene_1", "ImageView", "JARVIS_Flow_Scene_0001.webp", "", "", true, false, false, true, 100, 400, 400, 700)));
            }
            if (generating) { generating = false; videoReady = true; }
            if (videoReady) {
                return ActionOutcome.inspection("ready", JarvisAccessibilityService.PKG_GOOGLE_FLOW,
                    Collections.singletonList(el("download_btn", "Button", "Download", "Download", "", true, false, false, true, 400, 1500, 700, 1620)));
            }
            List<UiElementInfo> els = new ArrayList<>();
            els.add(el("prompt_box", "EditText", "Prompt", prompt, "", true, true, false, true, 40, 1500, 1040, 1700));
            els.add(el("add_media_btn", "Button", "Add media", "Add media", "", true, false, false, true, 40, 1760, 360, 1880));
            if (attached) {
                els.add(el("attached_preview", "ImageView", "Attached image preview", "", "", false, false, false, true, 60, 1260, 260, 1460));
            }
            els.add(el("generate_btn", "Button", "Generate", "Generate", "", true, false, false, true, 760, 1760, 1040, 1880));
            return ActionOutcome.inspection("flow", JarvisAccessibilityService.PKG_GOOGLE_FLOW, els);
        }

        @Override public ActionOutcome verifyFlowAttachmentVisualMatch(String p, String s) {
            return ActionOutcome.success("MATCH (score=0.96)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override public ActionOutcome setText(String v, String d, String t, String input, String a) {
            prompt = input;
            return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override public ActionOutcome click(String v, String d, String t, String a) {
            seq.incrementAndGet();
            if ("add_media_btn".equals(v)) { pickerOpenCount++; return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER); }
            if ("exact_scene_1".equals(v)) { attached = true; return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER); }
            if ("generate_btn".equals(v)) { generating = true; return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW); }
            if ("download_btn".equals(v)) { videoReady = false; return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW); }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", v, "");
        }

        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.success("ok", ""); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.success("ok", ""); }
        @Override public ActionOutcome goBack(String t) { return ActionOutcome.success("ok", ""); }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.success("ok", ""); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("UNSUPPORTED", "", ""); }
    }
}
