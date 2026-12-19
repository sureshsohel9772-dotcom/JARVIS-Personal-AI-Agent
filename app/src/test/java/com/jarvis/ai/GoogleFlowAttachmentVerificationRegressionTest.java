package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import java.io.File;
import java.io.IOException;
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

/**
 * Regression suite covering the real Android 16 Google Flow Step 7 attachment verification bug:
 * - Unlabeled Jetpack Compose thumbnail inside the video composer (no filename, URI, or text label)
 * - No contradiction between IMAGE_ATTACHED checkpoint and ATTACH_UNVERIFIED status
 * - Rounded square center crop, scaling, noise, and dimmed-preview visual matching
 * - Composer-only candidate scoping (excludes toolbar icons, top bar, unrelated gallery assets)
 * - Delayed attachment rendering & bounded upload stabilization polling
 * - Resume with existing correct unlabeled attachment skips Photo Picker
 * - Wrong attachment rejection & automatic removal/recovery
 * - Unavailable screenshot handling (distinguishes fresh verified picker+Done vs unverified Resume)
 * - Automatic continuation into complete 835-char animation prompt insertion and 4-scene progression
 * - LiveDiagnostics JSON round-trip for all 8 new attachment verification fields
 */
public class GoogleFlowAttachmentVerificationRegressionTest {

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
    // 1. Unlabeled Compose thumbnail verified visually -> zero IMAGE_ATTACHED vs
    //    ATTACH_UNVERIFIED contradiction -> full 835-char prompt inserted -> 4 scenes done
    // -------------------------------------------------------------------------
    @Test
    public void unlabeledComposeThumbnail_verifiesVisuallyAndCompletesAll4Scenes() throws Exception {
        String projectId = "proj-attach-unlabeled";
        ProjectRepository repo = createProject(projectId, 4, true, false);
        AttachScenarioDriver driver = new AttachScenarioDriver(
            AttachScenarioDriver.Mode.UNLABELED_VISUAL_MATCH, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(4, driver.generateClicks);
        // Prompt must be the exact full 835-char saved prompt for every scene
        for (int s = 1; s <= 4; s++) {
            assertEquals(835, driver.submittedPrompts.get(s - 1).length());
        }
        assertNoProtectedSettingTouched(driver);
        // Never emit contradictory IMAGE_ATTACHED + ATTACH_UNVERIFIED
        assertFalse("Must never emit ATTACH_UNVERIFIED when visual match succeeded",
            diags.stream().anyMatch(d -> "ATTACH_UNVERIFIED".equals(d.imageUploadStatus)));
        assertTrue(diags.stream().anyMatch(d -> "VERIFIED_VISUAL_MATCH".equals(d.attachmentVerificationStatus)));
        assertTrue(diags.stream().anyMatch(d -> d.attachmentVisualMatchScore.startsWith("0.88")));
        assertTrue(diags.stream().anyMatch(d -> d.composerThumbnailBounds.equals("60,760,260,960")));
        assertTrue(diags.stream().anyMatch(d -> d.attachmentIdentityEvidence.contains("VISUAL_MATCH")));
        assertTrue(diags.stream().anyMatch(d -> "STABILIZED".equals(d.uploadStabilizationStatus)));
        assertTrue(diags.stream().anyMatch(d -> d.attachmentCandidateCount >= 1));
    }

    // -------------------------------------------------------------------------
    // 2. Rounded square center crop + dimmed preview + compression noise still matches,
    //    while an unrelated image is firmly rejected
    // -------------------------------------------------------------------------
    @Test
    public void visualMatcher_roundedSquareCenterCropAndDimmedPreviewMatches_unrelatedRejected() {
        // Synthetic 16:9 landscape reference (like 2048x1152) with distinct quadrants & warm center subject
        int rw = 160, rh = 90;
        int[] refPx = buildDistinctScene(rw, rh, false);
        List<FlowPickerVisualMatcher.ImageSignature> refs =
            FlowPickerVisualMatcher.buildComposerReferenceSignatures(refPx, rw, rh);

        // Simulate rounded square center crop (90x90 scaled down to 72x72), dimmed by 52%, white rounded corners
        int tw = 72, th = 72;
        int[] croppedDimmed = new int[tw * th];
        for (int y = 0; y < th; y++) {
            for (int x = 0; x < tw; x++) {
                // Rounded corner cutout (radius 14px)
                boolean corner = isInRoundedCorner(x, y, tw, th, 14);
                if (corner) {
                    croppedDimmed[y * tw + x] = 0xFF1F1F24; // dark composer backdrop
                } else {
                    int sx = (rw - rh) / 2 + (x * rh) / tw;
                    int sy = (y * rh) / th;
                    int px = refPx[sy * rw + sx];
                    // Dimmed scrim + slight JPEG noise
                    int noise = ((x * 7 + y * 13) % 7) - 3;
                    int r = clampByte((int) (((px >>> 16) & 0xFF) * 0.52) + noise);
                    int g = clampByte((int) (((px >>> 8) & 0xFF) * 0.52) + noise);
                    int b = clampByte((int) ((px & 0xFF) * 0.52) + noise);
                    croppedDimmed[y * tw + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
                }
            }
        }

        StringBuilder variant = new StringBuilder();
        double matchScore = FlowPickerVisualMatcher.bestComposerAttachmentSimilarity(
            refs, croppedDimmed, tw, th, variant
        );
        assertTrue("Rounded square dimmed preview must match (>= 0.70), got " + matchScore + " via " + variant,
            matchScore >= FlowPickerVisualMatcher.ATTACHMENT_DIMMED_MIN_CONFIDENCE);

        // Completely unrelated image with inverted palette & structure must be rejected
        int[] wrongPx = buildDistinctScene(tw, th, true);
        double wrongScore = FlowPickerVisualMatcher.bestComposerAttachmentSimilarity(
            refs, wrongPx, tw, th, variant
        );
        assertTrue("Unrelated image must NOT match (< 0.70), got " + wrongScore,
            wrongScore < FlowPickerVisualMatcher.ATTACHMENT_DIMMED_MIN_CONFIDENCE);
    }

    // -------------------------------------------------------------------------
    // 3. Composer candidate extraction strictly excludes toolbar icons, top bars,
    //    unrelated gallery previews, protected controls, remove-X, and EditText
    // -------------------------------------------------------------------------
    @Test
    public void composerCandidateScoping_keepsUnlabeledThumbnailAndExcludesUnrelatedUi() {
        UiElementInfo prompt = el("flow_prompt", "EditText", "Prompt", "What do you want to make?", "",
            true, true, false, true, 60, 1080, 860, 1220);

        List<UiElementInfo> screen = Arrays.asList(
            // Excluded: top bar avatar/logo
            el("top_avatar", "ImageView", "", "", "", true, false, false, true, 920, 60, 1040, 180),
            // Excluded: unrelated project gallery asset far above composer
            el("gallery_asset", "ImageView", "", "", "", true, false, false, true, 40, 260, 420, 560),
            // Excluded: huge full-screen background canvas
            el("bg_canvas", "android.view.View", "", "", "", false, false, false, true, 0, 200, 1080, 1800),
            // Excluded: remove X button
            el("remove_btn", "ImageButton", "Remove media", "", "", true, false, false, true, 240, 740, 320, 820),
            // Excluded: protected duration / ratio / model chips
            el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 280, 960, 400, 1040),
            el("ratio_169", "Button", "16:9", "16:9", "", true, false, false, true, 420, 960, 540, 1040),
            // Excluded: small toolbar/action icon button
            el("add_media_btn", "ImageButton", "Add media", "", "", true, false, false, true, 60, 1260, 160, 1360),
            // Included: UNLABELED Jetpack Compose thumbnail right above prompt!
            el("", "android.view.View", "", "", "", true, false, false, true, 60, 760, 260, 960),
            prompt
        );

        List<UiElementInfo> candidates = UiCheckHelper.findFlowComposerAttachmentCandidates(screen, prompt);
        assertEquals("Only the unlabeled composer thumbnail should match", 1, candidates.size());
        assertEquals("60,760,260,960", UiCheckHelper.formatElementBounds(candidates.get(0)));
    }

    // -------------------------------------------------------------------------
    // 4. Delayed attachment rendering stabilizes automatically without premature failure
    // -------------------------------------------------------------------------
    @Test
    public void delayedThumbnailRendering_stabilizesAndProceedsToPrompt() throws Exception {
        String projectId = "proj-attach-delayed";
        ProjectRepository repo = createProject(projectId, 1, true, false);
        AttachScenarioDriver driver = new AttachScenarioDriver(
            AttachScenarioDriver.Mode.DELAYED_RENDER_UNLABELED, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(1, driver.pickerOpenCount);
        assertTrue("Should wait for delayed rendering across multiple stabilization rounds",
            driver.visualVerifyCalls >= 2);
        assertEquals(1, driver.generateClicks);
        assertEquals(835, driver.submittedPrompts.get(0).length());
    }

    // -------------------------------------------------------------------------
    // 5. Resume with existing correct unlabeled attachment skips Photo Picker completely
    // -------------------------------------------------------------------------
    @Test
    public void resumeWithCorrectUnlabeledAttachment_skipsPickerAndInsertsPrompt() throws Exception {
        String projectId = "proj-attach-resume";
        ProjectRepository repo = createProject(projectId, 1, true, true);
        AttachScenarioDriver driver = new AttachScenarioDriver(
            AttachScenarioDriver.Mode.RESUME_EXISTING_UNLABELED, projectId
        );
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals("Must NOT reopen Photo Picker when existing unlabeled attachment matches visually",
            0, driver.pickerOpenCount);
        assertTrue(diags.stream().anyMatch(d -> "REUSED_VERIFIED_COMPOSER_ATTACHMENT".equals(d.resumeRecoveryDecision)));
        assertEquals(1, driver.generateClicks);
        assertEquals(835, driver.submittedPrompts.get(0).length());
    }

    // -------------------------------------------------------------------------
    // 6. Wrong attachment is NEVER verified, removed automatically, and replaced
    // -------------------------------------------------------------------------
    @Test
    public void wrongAttachment_removedAndRetriedWithoutMarkingVerified() throws Exception {
        String projectId = "proj-attach-wrong";
        ProjectRepository repo = createProject(projectId, 1, true, true);
        AttachScenarioDriver driver = new AttachScenarioDriver(
            AttachScenarioDriver.Mode.WRONG_THEN_RIGHT_ATTACHMENT, projectId
        );
        driver.hasAttached = true;
        driver.wrongImageVisible = true;
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue("Wrong attachment must be removed", driver.clickedIds.contains("remove_media_btn"));
        assertTrue("Picker must reopen after removing wrong attachment", driver.pickerOpenCount >= 1);
        assertTrue(diags.stream().anyMatch(d -> "WRONG_ATTACHMENT".equals(d.attachmentVerificationFailureReason)));
        assertTrue(diags.stream().anyMatch(d -> "REMOVED_WRONG_ATTACHMENT_RETRY_PICKER".equals(d.resumeRecoveryDecision)));
        assertEquals(1, driver.generateClicks);
    }

    // -------------------------------------------------------------------------
    // 7. Unavailable screenshot after verified picker+Done accepts stable unlabeled
    //    thumbnail cleanly without demanding a filename/URI label inside Compose
    // -------------------------------------------------------------------------
    @Test
    public void screenshotUnavailableAfterFreshPickerDone_acceptsStableUnlabeledThumbnail() throws Exception {
        String projectId = "proj-attach-noshot";
        ProjectRepository repo = createProject(projectId, 1, true, false);
        AttachScenarioDriver driver = new AttachScenarioDriver(
            AttachScenarioDriver.Mode.SCREENSHOT_UNAVAILABLE_AFTER_DONE, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue(diags.stream().anyMatch(d ->
            "PICKER_SELECTION+DONE+FLOW_TRANSITION+STABLE_THUMBNAIL".equals(d.attachmentIdentityEvidence)));
        assertTrue(diags.stream().anyMatch(d -> "STABILIZED_NO_SCREENSHOT".equals(d.uploadStabilizationStatus)));
        assertEquals(1, driver.generateClicks);
    }

    // -------------------------------------------------------------------------
    // 8. LiveDiagnostics JSON round-trip preserves all 8 new attachment fields
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnostics_roundTripsAll8AttachmentVerificationFields() {
        LiveDiagnostics src = new LiveDiagnostics();
        src.attachmentCandidateCount = 2;
        src.composerThumbnailBounds = "60,760,260,960";
        src.attachmentVisualMatchScore = "0.884";
        src.attachmentIdentityEvidence = "PICKER_SELECTION+DONE+FLOW_TRANSITION+VISUAL_MATCH";
        src.uploadStabilizationStatus = "STABILIZED";
        src.attachmentVerificationMethod = "COMPOSER_NODE_ROUNDED_INSET_10_DIMMED_NORM";
        src.attachmentVerificationFailureReason = "WRONG_ATTACHMENT";
        src.resumeRecoveryDecision = "REUSED_VERIFIED_COMPOSER_ATTACHMENT";

        LiveDiagnostics rt = LiveDiagnostics.fromJson(src.copy().toJson());
        assertEquals(2, rt.attachmentCandidateCount);
        assertEquals("60,760,260,960", rt.composerThumbnailBounds);
        assertEquals("0.884", rt.attachmentVisualMatchScore);
        assertEquals("PICKER_SELECTION+DONE+FLOW_TRANSITION+VISUAL_MATCH", rt.attachmentIdentityEvidence);
        assertEquals("STABILIZED", rt.uploadStabilizationStatus);
        assertEquals("COMPOSER_NODE_ROUNDED_INSET_10_DIMMED_NORM", rt.attachmentVerificationMethod);
        assertEquals("WRONG_ATTACHMENT", rt.attachmentVerificationFailureReason);
        assertEquals("REUSED_VERIFIED_COMPOSER_ATTACHMENT", rt.resumeRecoveryDecision);
    }

    // -------------------------------------------------------------------------
    // Synthetic image & rounded-corner helpers
    // -------------------------------------------------------------------------
    private static int[] buildDistinctScene(int w, int h, boolean invertedWrongScene) {
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean left = x < w / 2;
                boolean top = y < h / 2;
                int r, g, b;
                if (!invertedWrongScene) {
                    if (top && left) { r = 240; g = 180; b = 60; }      // warm gold sky
                    else if (top) { r = 40; g = 130; b = 220; }         // bright blue right sky
                    else if (left) { r = 180; g = 60; b = 50; }         // crimson lower left
                    else { r = 35; g = 160; b = 95; }                   // green lower right
                    // Center bright subject box
                    if (Math.abs(x - w / 2) < w / 6 && Math.abs(y - h / 2) < h / 4) {
                        r = 250; g = 245; b = 220;
                    }
                } else {
                    if (top && left) { r = 20; g = 30; b = 190; }
                    else if (top) { r = 220; g = 40; b = 190; }
                    else if (left) { r = 25; g = 210; b = 200; }
                    else { r = 210; g = 200; b = 20; }
                }
                px[y * w + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return px;
    }

    private static boolean isInRoundedCorner(int x, int y, int w, int h, int radius) {
        int dx = x < radius ? radius - x : (x >= w - radius ? x - (w - radius - 1) : 0);
        int dy = y < radius ? radius - y : (y >= h - radius ? y - (h - radius - 1) : 0);
        return dx > 0 && dy > 0 && (dx * dx + dy * dy) > (radius * radius);
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }

    // -------------------------------------------------------------------------
    // Project & fake helpers
    // -------------------------------------------------------------------------
    private ProjectRepository createProject(
        String projectId, int sceneCount, boolean exact835Prompt, boolean markImageAttached
    ) throws Exception {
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
            String base = "Animate scene " + i + " with smooth cinematic motion and slow camera push on भाई सुनो character. ";
            if (exact835Prompt) {
                StringBuilder sb = new StringBuilder();
                while (sb.length() < 835) sb.append(base);
                anims.put(sb.substring(0, 835));
            } else {
                anims.put(base.trim());
            }
            String rel = String.format(Locale.US, "artifacts/images/scene_%d.jpg", i);
            File img = repo.resolveArtifactFile(projectId, rel);
            if (img.getParentFile() != null) img.getParentFile().mkdirs();
            Files.write(img.toPath(), ("scene-jpeg-" + i).getBytes(StandardCharsets.UTF_8));
            String sha = ProjectRepository.computeSha256Hex(img);
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("fileName", img.getName())
                .put("relativePath", rel)
                .put("sha256", sha)
                .put("width", 2048)
                .put("height", 1152)
                .put("verified", true));
        }
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("chatgptImagePrompts", imgPrompts);
            data.put("chatgptImagePromptsVerified", true);
            data.put("chatgptAnimationPrompts", anims);
            data.put("chatgptAnimationPromptsVerified", true);
            data.put("generatedImages", images);
            data.put("googleFlowCheckpoint",
                markImageAttached ? GoogleFlowStepAutomation.CHECKPOINT_IMAGE_ATTACHED : GoogleFlowStepAutomation.CHECKPOINT_COMPOSER_READY);
            data.put("googleFlowCurrentScene", 1);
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

    private static void assertNoProtectedSettingTouched(AttachScenarioDriver driver) {
        for (String id : driver.clickedIds) {
            assertFalse("Must NEVER touch protected Flow setting: " + id,
                id.contains("duration") || id.contains("dur_") || id.contains("ratio_")
                    || id.contains("model_") || id.contains("out_"));
        }
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 2048, 1152, "image/jpeg", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 5000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeRichHandoff implements GoogleFlowStepAutomation.RichImageHandoffBridge {
        @Override public android.net.Uri publishSceneImage(File source, int sceneNumber) { return null; }

        @Override
        public PublishResult publishSceneImageRich(File source, String projectId, int sceneNumber, PublishResult prior)
            throws IOException {
            String sha = ProjectRepository.computeSha256Hex(source);
            String folderSeg = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String folder = "Pictures/JARVIS_Flow/" + folderSeg;
            String name = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".jpg");
            String uri = "content://media/external/images/media/" + (500000L + sceneNumber);
            return new PublishResult(
                null, uri, 500000L + sceneNumber, name, folder, folderSeg,
                "image/jpeg", "image/jpeg", "",
                source.length(), 2048, 1152, sha, sha, sha, "",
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
                Files.write(target.toPath(), ("mp4-attach-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    private static final class AttachScenarioDriver implements AutomationDriver {
        enum Mode {
            UNLABELED_VISUAL_MATCH,
            DELAYED_RENDER_UNLABELED,
            RESUME_EXISTING_UNLABELED,
            WRONG_THEN_RIGHT_ATTACHMENT,
            SCREENSHOT_UNAVAILABLE_AFTER_DONE
        }

        private enum Screen { FLOW_COMPOSER, PICKER_PROJECT_FOLDER, FLOW_GENERATING, FLOW_VIDEO_READY }

        private final Mode mode;
        private final String projectFolder;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedIds = new ArrayList<>();
        final List<String> submittedPrompts = new ArrayList<>();
        int pickerOpenCount = 0;
        int visualVerifyCalls = 0;
        int generateClicks = 0;
        boolean hasAttached = false;
        boolean wrongImageVisible = false;
        boolean thumbnailRendered = true;
        int renderTicks = 0;
        int activeScene = 1;
        int genTicks = 0;
        String composerText = "What do you want to make?";
        Screen screen = Screen.FLOW_COMPOSER;

        AttachScenarioDriver(Mode mode, String projectId) {
            this.mode = mode;
            this.projectFolder = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return seq.get(); }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "file_picker".equals(targetAlias)
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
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
            if (screen == Screen.FLOW_COMPOSER && hasAttached && !thumbnailRendered) {
                renderTicks++;
                if (renderTicks >= 4) thumbnailRendered = true;
            }
            String pkg = screen == Screen.PICKER_PROJECT_FOLDER
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
            return ActionOutcome.inspection("ok", pkg, buildElements());
        }

        private List<UiElementInfo> buildElements() {
            List<UiElementInfo> els = new ArrayList<>();
            switch (screen) {
                case FLOW_COMPOSER:
                    els.add(el("mode_video", "Button", "Video selected", "Video", "", true, false, false, true, 60, 960, 260, 1040));
                    els.add(el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 280, 960, 390, 1040));
                    els.add(el("ratio_169", "Button", "16:9", "16:9", "", true, false, false, true, 410, 960, 530, 1040));
                    els.add(el("model_veo", "Button", "Veo 3", "Veo 3", "", true, false, false, true, 550, 960, 710, 1040));
                    els.add(el("out_2x", "Button", "2x", "2x", "", true, false, false, true, 730, 960, 830, 1040));
                    els.add(el("add_media_btn", "ImageButton", "Add media", "", "", true, false, false, true, 60, 1260, 180, 1380));
                    // Strictly UNLABELED Jetpack Compose thumbnail (no filename, no URI, no contentDesc, no viewId!)
                    if (hasAttached && thumbnailRendered) {
                        els.add(el("", "android.view.View", "", "", "", true, false, false, true, 60, 760, 260, 960));
                    }
                    if (wrongImageVisible) {
                        els.add(el("remove_media_btn", "ImageButton", "Remove media", "", "", true, false, false, true, 240, 740, 320, 820));
                    }
                    els.add(el("flow_prompt_input", "EditText", "Prompt",
                        composerText, "What do you want to make?",
                        true, true, false, true, 60, 1080, 860, 1220));
                    boolean hasPrompt = !UiCheckHelper.isFlowPromptPlaceholderText(composerText, "")
                        && composerText.length() >= 100;
                    els.add(el("generate_btn", "ImageButton", "Generate", "", "",
                        true, false, false, hasAttached && thumbnailRendered && !wrongImageVisible && hasPrompt,
                        900, 1100, 1040, 1240));
                    break;
                case PICKER_PROJECT_FOLDER:
                    els.add(el("title_proj", "TextView", projectFolder, projectFolder, "", false, false, false, true, 160, 90, 700, 170));
                    String name = GoogleFlowImageHandoff.buildDisplayName(activeScene, ".jpg");
                    els.add(el("canonical_scene_img", "ImageView", name, "", "", true, false, false, true, 40, 300, 360, 620));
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
        public ActionOutcome verifyFlowAttachmentVisualMatch(String expectedImagePath, String expectedImageSha256) {
            visualVerifyCalls++;
            if (mode == Mode.SCREENSHOT_UNAVAILABLE_AFTER_DONE) {
                return ActionOutcome.error("ACTION_FAILED",
                    "UNVERIFIED: SCREENSHOT_UNAVAILABLE (candidates=1, bounds=60,760,260,960, reason=SCREENSHOT_UNAVAILABLE)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (wrongImageVisible) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "WRONG_IMAGE_MISMATCH (best=0.284 < 0.720, candidates=1, bounds=60,760,260,960, method=COMPOSER_NODE_FULL, reason=WRONG_ATTACHMENT)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (!hasAttached || !thumbnailRendered) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "UNVERIFIED: MISSING_ATTACHMENT (candidates=0, reason=MISSING_ATTACHMENT)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.success(
                "MATCH (score=0.884, candidates=1, bounds=60,760,260,960, method=COMPOSER_NODE_ROUNDED_INSET_10_DIMMED_NORM)",
                JarvisAccessibilityService.PKG_GOOGLE_FLOW
            );
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            if ("flow_prompt_input".equals(viewId)) {
                composerText = inputText;
                seq.incrementAndGet();
                return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedIds.add(viewId);
            seq.incrementAndGet();
            if ("remove_media_btn".equals(viewId)) {
                wrongImageVisible = false;
                hasAttached = false;
                return ActionOutcome.success("removed", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("add_media_btn".equals(viewId)) {
                pickerOpenCount++;
                screen = Screen.PICKER_PROJECT_FOLDER;
                return ActionOutcome.success("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("canonical_scene_img".equals(viewId)) {
                hasAttached = true;
                wrongImageVisible = false;
                thumbnailRendered = (mode != Mode.DELAYED_RENDER_UNLABELED);
                renderTicks = 0;
                composerText = "What do you want to make?";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("Done", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("generate_btn".equals(viewId)) {
                generateClicks++;
                submittedPrompts.add(composerText);
                genTicks = 1;
                screen = Screen.FLOW_GENERATING;
                return ActionOutcome.success("gen", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("download_btn".equals(viewId)) {
                activeScene++;
                hasAttached = false;
                thumbnailRendered = true;
                composerText = "What do you want to make?";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("dl", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome goBack(String t) { return ActionOutcome.success("back", getVerifiedPackage(t)); }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.success("tap", getVerifiedPackage(t)); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("UNSUPPORTED", "", ""); }
    }
}
