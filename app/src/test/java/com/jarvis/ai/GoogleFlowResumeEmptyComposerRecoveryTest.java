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
 * Regression suite reproducing the Google Flow Step 7 Resume Recovery regression:
 * - User presses Resume -> Google Flow opens VIDEO_COMPOSER showing "No assets yet",
 *   zero attachment thumbnails, empty prompt, disabled Generate button.
 * - Persisted state falsely holds stale IMAGE_ATTACHED / IMAGE_SELECTED + googleFlowSelectionEvidence.
 * - JARVIS must:
 *   1. NOT toggle/dismiss the keyboard in a loop.
 *   2. Detect actualAttachmentPresence = ABSENT_WITH_NO_ASSETS_YET (MISSING_ATTACHMENT, not INCONCLUSIVE).
 *   3. Invalidate ONLY the stale attachment checkpoint for the current scene.
 *   4. Automatically open Add Media -> project folder -> canonical Scene 1 image -> Done.
 *   5. Verify the attached image, insert the full 835-char animation prompt, click Generate,
 *      download & verify all 4 scenes, and finish COMPLETED.
 */
public class GoogleFlowResumeEmptyComposerRecoveryTest {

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

    @Test
    public void resumeOnEmptyComposerNoAssetsYet_invalidatesStaleCheckpoint_reopensPicker_andCompletes4Scenes()
        throws Exception {
        String projectId = "proj-resume-empty-no-assets";
        ProjectRepository repo = createProjectWithStaleAttachmentEvidence(
            projectId, 4, GoogleFlowStepAutomation.CHECKPOINT_IMAGE_ATTACHED
        );
        EmptyResumeDriver driver = new EmptyResumeDriver(projectId, true);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals("Must NEVER toggle keyboard when composer is unambiguously empty on Resume",
            0, driver.keyboardDismissCount);
        assertEquals("Must NOT click remove_media_btn on empty composer",
            0, driver.removeClicks);
        assertTrue("Must automatically reopen Photo Picker after invalidating stale checkpoint",
            driver.pickerOpenCount >= 4);
        assertEquals("Must click Generate once per scene after real attachment verification",
            4, driver.generateClicks);
        for (int s = 1; s <= 4; s++) {
            assertEquals(835, driver.submittedPrompts.get(s - 1).length());
        }

        String seenCps = diags.stream()
            .map(d -> d.persistedCheckpoint == null ? "null" : d.persistedCheckpoint)
            .distinct()
            .reduce((a, b) -> a + " | " + b)
            .orElse("<none>");
        assertTrue("Must record persistedCheckpoint = IMAGE_ATTACHED (saw: " + seenCps + ")",
            diags.stream().anyMatch(d -> d.persistedCheckpoint != null
                && d.persistedCheckpoint.startsWith("IMAGE_ATTACHED")));
        assertTrue("Must record actualAttachmentPresence = ABSENT_WITH_NO_ASSETS_YET",
            diags.stream().anyMatch(d -> "ABSENT_WITH_NO_ASSETS_YET".equals(d.actualAttachmentPresence)));
        assertTrue("Must record checkpointReconciliation = INVALIDATED_STALE_ATTACHMENT",
            diags.stream().anyMatch(d -> "INVALIDATED_STALE_ATTACHMENT".equals(d.checkpointReconciliation)));
        assertTrue("Must record STALE_CHECKPOINT_EMPTY_COMPOSER_REOPEN_PICKER",
            diags.stream().anyMatch(
                d -> "STALE_CHECKPOINT_EMPTY_COMPOSER_REOPEN_PICKER".equals(d.resumeRecoveryDecision)));
        assertTrue("Must distinguish MISSING_ATTACHMENT from INCONCLUSIVE",
            diags.stream().anyMatch(d -> "MISSING_ATTACHMENT".equals(d.attachmentVerificationFailureReason)));
        assertTrue("Must record lastSuccessfulAction = OPEN_ADD_MEDIA",
            diags.stream().anyMatch(d -> "OPEN_ADD_MEDIA".equals(d.lastSuccessfulAction)));
        assertTrue("Must record lastSuccessfulAction = CLICK_GENERATE",
            diags.stream().anyMatch(d -> "CLICK_GENERATE".equals(d.lastSuccessfulAction)));

        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        JSONArray clips = saved.optJSONArray("generatedClips");
        assertTrue(clips != null && clips.length() == 4);
    }

    @Test
    public void resumeOnEmptyComposerWithoutNoAssetsText_stillRejectsStaleEvidenceAndRecovers()
        throws Exception {
        String projectId = "proj-resume-empty-plain";
        ProjectRepository repo = createProjectWithStaleAttachmentEvidence(
            projectId, 2, GoogleFlowStepAutomation.CHECKPOINT_IMAGE_SELECTED
        );
        EmptyResumeDriver driver = new EmptyResumeDriver(projectId, false);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 500L, 500L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals("Must NOT toggle keyboard when zero thumbnail/indicator nodes exist",
            0, driver.keyboardDismissCount);
        assertTrue("Must reopen picker to replace stale IMAGE_SELECTED checkpoint",
            driver.pickerOpenCount >= 2);
        assertEquals(2, driver.generateClicks);
        assertTrue("Must NEVER authorize VERIFIED_COMBINED_EVIDENCE when composer has zero attachment",
            diags.stream().noneMatch(d -> "VERIFIED_COMBINED_EVIDENCE".equals(d.attachmentVerificationStatus)
                && "ABSENT_EMPTY_COMPOSER".equals(d.actualAttachmentPresence)));
        assertTrue(diags.stream().anyMatch(
            d -> "INVALIDATED_STALE_ATTACHMENT".equals(d.checkpointReconciliation)));
    }

    @Test
    public void uiCheckHelper_detectsNoAssetsYetSupportingEmptyComposerSignal() {
        List<UiElementInfo> emptyComposer = Arrays.asList(
            el("flow_prompt_input", "EditText", "Prompt", "What do you want to make?", "What do you want to make?",
                true, true, false, true, 60, 1080, 860, 1220),
            el("empty_msg", "TextView", "No assets yet", "No assets yet", "",
                false, false, false, true, 240, 620, 840, 700),
            el("add_media_btn", "ImageButton", "Add media", "", "",
                true, false, false, true, 60, 1260, 180, 1380)
        );
        assertTrue(UiCheckHelper.hasFlowEmptyComposerSignal(emptyComposer));
        assertTrue("No assets yet text node must never be classified as an attachment candidate",
            UiCheckHelper.findFlowComposerAttachmentCandidates(emptyComposer, emptyComposer.get(0)).isEmpty());

        List<UiElementInfo> normalComposer = Collections.singletonList(
            el("flow_prompt_input", "EditText", "Prompt", "What do you want to make?", "What do you want to make?",
                true, true, false, true, 60, 1080, 860, 1220)
        );
        assertFalse(UiCheckHelper.hasFlowEmptyComposerSignal(normalComposer));
    }

    @Test
    public void liveDiagnostics_jsonRoundTrip_preservesResumeReconciliationFields() throws Exception {
        LiveDiagnostics d = new LiveDiagnostics();
        d.persistedCheckpoint = "IMAGE_ATTACHED";
        d.actualAttachmentPresence = "ABSENT_WITH_NO_ASSETS_YET";
        d.checkpointReconciliation = "INVALIDATED_STALE_ATTACHMENT";
        d.lastSuccessfulAction = "OPEN_ADD_MEDIA";
        d.resumeRecoveryDecision = "STALE_CHECKPOINT_EMPTY_COMPOSER_REOPEN_PICKER";

        for (LiveDiagnostics target : Arrays.asList(d.copy(), LiveDiagnostics.fromJson(d.toJson()))) {
            assertEquals("IMAGE_ATTACHED", target.persistedCheckpoint);
            assertEquals("ABSENT_WITH_NO_ASSETS_YET", target.actualAttachmentPresence);
            assertEquals("INVALIDATED_STALE_ATTACHMENT", target.checkpointReconciliation);
            assertEquals("OPEN_ADD_MEDIA", target.lastSuccessfulAction);
            assertEquals("STALE_CHECKPOINT_EMPTY_COMPOSER_REOPEN_PICKER", target.resumeRecoveryDecision);
        }
    }

    private ProjectRepository createProjectWithStaleAttachmentEvidence(
        String projectId, int count, String staleCheckpoint
    ) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder("proj_" + projectId));
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": भाई सुनो ये वीडियो टेस्ट है ").append(i).append("।");
        }
        ProjectResult created = repo.saveProject(
            projectId, "Resume Empty Composer Test", script.toString(),
            "voice.mp3", "audio/mpeg", "AUDIO_BYTES".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(created.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));

        JSONArray imgPrompts = new JSONArray();
        JSONArray anims = new JSONArray();
        JSONArray images = new JSONArray();
        String scene1Sha = "";
        for (int i = 1; i <= count; i++) {
            imgPrompts.put("Image prompt " + i);
            anims.put(build835CharPrompt(i));
            String rel = String.format(Locale.US, "artifacts/images/scene_%d.jpg", i);
            File f = repo.resolveArtifactFile(projectId, rel);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            Files.write(f.toPath(), ("JPEG_SCENE_" + i).getBytes(StandardCharsets.UTF_8));
            String sha = ProjectRepository.computeSha256Hex(f);
            if (i == 1) scene1Sha = sha;
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("fileName", f.getName())
                .put("relativePath", rel)
                .put("sha256", sha)
                .put("width", 2048)
                .put("height", 1152)
                .put("verified", true));
        }
        final String finalScene1Sha = scene1Sha;
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("chatgptImagePrompts", imgPrompts);
            data.put("chatgptImagePromptsVerified", true);
            data.put("chatgptAnimationPrompts", anims);
            data.put("chatgptAnimationPromptsVerified", true);
            data.put("generatedImages", images);
            data.put("googleFlowCheckpoint", staleCheckpoint);
            data.put("googleFlowCurrentScene", 1);
            data.put("googleFlowPickerImageScene", 1);
            // Stale selection evidence from an earlier run must NOT authorize skipping picker!
            data.put("googleFlowSelectionEvidence", new JSONObject()
                .put("projectId", projectId)
                .put("sceneNumber", 1)
                .put("canonicalUri", "content://media/external/images/media/1000242821")
                .put("sourceSha256", finalScene1Sha)
                .put("publishedSha256", finalScene1Sha)
                .put("pickerMatchMethod", "VISUAL_PERCEPTUAL_HASH")
                .put("doneClicked", true)
                .put("verifiedComposerTransition", true));
        });
        return repo;
    }

    private static String build835CharPrompt(int sceneNumber) {
        String prefix = "Scene " + sceneNumber + " approved Sample 4 progressive infographic animation. ";
        String unit = "Reveal Hindi headline, cyan underline, arrows and panels in sync with narration without shaking. ";
        StringBuilder sb = new StringBuilder(prefix);
        while (sb.length() < 835) sb.append(unit);
        return sb.substring(0, 835);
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
            return new ImageProbeResult(true, 2048, 1152, "image/jpeg", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 6000L, 1920, 1080, "video/mp4", "ok");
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
            String uri = "content://media/external/images/media/" + (1000242820L + sceneNumber);
            return new PublishResult(
                null, uri, 1000242820L + sceneNumber, name, folder, folderSeg,
                "image/jpeg", "image/jpeg", "",
                source.length(), 2048, 1152, sha, sha, sha, "",
                false, true, true, false,
                GoogleFlowImageHandoff.INDEX_SCAN_CONFIRMED,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED,
                "Canonical export ready", System.currentTimeMillis()
            );
        }
        @Override public PublishResult verifyPersistedCopy(PublishResult prior, String expectedSourceSha256) {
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
                Files.write(target.toPath(), ("mp4-resume-ok-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    private static final class EmptyResumeDriver implements AutomationDriver {
        private enum Screen { FLOW_COMPOSER, PICKER_PROJECT_FOLDER, FLOW_GENERATING, FLOW_VIDEO_READY }

        private final String projectFolder;
        private final boolean showNoAssetsYetText;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> submittedPrompts = new ArrayList<>();
        int keyboardDismissCount = 0;
        int removeClicks = 0;
        int pickerOpenCount = 0;
        int generateClicks = 0;
        boolean hasAttached = false;
        boolean keyboardOpen = false;
        int activeScene = 1;
        int genTicks = 0;
        String composerText = "What do you want to make?";
        Screen screen = Screen.FLOW_COMPOSER;

        EmptyResumeDriver(String projectId, boolean showNoAssetsYetText) {
            this.projectFolder = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            this.showNoAssetsYetText = showNoAssetsYetText;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public long getUiTransitionSequence() { return seq.get(); }
        @Override public boolean isKeyboardVisible() { return keyboardOpen; }

        @Override
        public ActionOutcome dismissTargetKeyboard(String targetAlias) {
            keyboardDismissCount++;
            keyboardOpen = false;
            return ActionOutcome.inspection("ok", getVerifiedPackage(targetAlias), buildElements());
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "file_picker".equals(targetAlias)
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }

        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (screen == Screen.FLOW_GENERATING) {
                if (genTicks > 0) genTicks--;
                else screen = Screen.FLOW_VIDEO_READY;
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
                    els.add(el("add_media_btn", "ImageButton", "Add media", "", "", true, false, false, true, 60, 1260, 180, 1380));
                    if (!hasAttached && showNoAssetsYetText) {
                        els.add(el("empty_assets", "TextView", "No assets yet", "No assets yet", "",
                            false, false, false, true, 240, 620, 840, 700));
                    }
                    if (hasAttached) {
                        els.add(el("", "android.view.View", "", "", "", true, false, false, true, 41, 931, 245, 1135));
                        els.add(el("remove_media_btn", "ImageButton", "Remove media", "", "", true, false, false, true, 210, 920, 260, 970));
                    }
                    els.add(el("flow_prompt_input", "EditText", "Prompt",
                        composerText, "What do you want to make?",
                        true, true, false, true, 60, 1080, 860, 1220));
                    boolean hasPrompt = !UiCheckHelper.isFlowPromptPlaceholderText(composerText, "")
                        && composerText.length() >= 100;
                    els.add(el("generate_btn", "ImageButton", "Generate", "", "",
                        true, false, false, hasAttached && hasPrompt,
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
        public ActionOutcome verifyFlowAttachmentVisualMatch(
            String expectedImagePath, String expectedImageSha256,
            String fallbackJpegRef, List<String> otherSceneImagePaths
        ) {
            if (!hasAttached) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "MISSING_ATTACHMENT", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.success(
                "VERIFIED_CORRECT (score=0.910, other=0.140, candidates=1, bounds=41,931,245,1135, "
                    + "method=COMPOSER_NODE_FULL, shot=1080x2400,disp=1080x2400,tf=sx=1.000,sy=1.000,ox=0,oy=0)",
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
            seq.incrementAndGet();
            if ("remove_media_btn".equals(viewId)) {
                removeClicks++;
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
