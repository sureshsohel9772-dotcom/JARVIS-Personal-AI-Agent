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
 * Regression suite for the Moto G96 5G / Android 16 false-negative attachment verification bug:
 * - Low speculative strip score (0.174 on COMPOSER_STRIP_ROUNDED_INSET_16) is INCONCLUSIVE,
 *   NEVER classified as WRONG_IMAGE_MISMATCH / VERIFIED_WRONG, and NEVER triggers remove_media_btn.
 * - Retries with keyboard dismissal and fresh inspection before combining persisted selection evidence
 *   (projectId, sceneNumber, canonicalUri, sourceSha256, publishedSha256, pickerMatchMethod, Done, composer).
 * - Inserts full 835-char animation prompt, clicks Generate once, and completes all 4 scenes.
 * - FlowPickerVisualMatcher unit coverage for CoordTransform, isLikelyImageRegion, detectTrimmedContentRect,
 *   and 5-state classifyAttachmentIdentity.
 * - Resume preserves an inconclusive attachment instead of deleting it.
 * - Genuine contradictory scene identity on a non-strip image-like node returns VERIFIED_WRONG and removes it.
 * - LiveDiagnostics JSON round-trip for the 6 new diagnostic fields.
 */
public class GoogleFlowFalseNegativeAttachmentFixTest {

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
    // 1. Exact Moto G96 5G regression: 0.174 on COMPOSER_STRIP_ROUNDED_INSET_16
    //    must NEVER remove the attachment; dismisses keyboard, combines reliable
    //    persisted selection evidence, inserts 835-char prompt, completes 4 scenes.
    // -------------------------------------------------------------------------
    @Test
    public void motoG96LowStripScore_neverRemovesAttachment_combinesEvidenceAndCompletes4Scenes() throws Exception {
        String projectId = "proj-motog96-false-neg";
        ProjectRepository repo = createProject(projectId, 4, false);
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.STRIP_LOW_SCORE_0174, projectId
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

        assertEquals("Must NEVER click remove_media_btn on low speculative strip score!",
            0, driver.removeClicks);
        assertTrue("Must attempt keyboard dismissal during INCONCLUSIVE retry",
            driver.keyboardDismissCount >= 1);
        assertEquals("Must click Generate exactly once per scene", 4, driver.generateClicks);
        for (int s = 1; s <= 4; s++) {
            assertEquals("Must insert exact 835-char prompt for Scene " + s,
                835, driver.submittedPrompts.get(s - 1).length());
        }
        assertNoProtectedSettingTouched(driver);
        assertFalse("Must never emit FLOW_WRONG_IMAGE_ATTACHED on inconclusive strip scan",
            diags.stream().anyMatch(d -> "FLOW_WRONG_IMAGE_ATTACHED".equals(d.lastError)));
        assertTrue("Must record VERIFIED_COMBINED_EVIDENCE",
            diags.stream().anyMatch(d -> "VERIFIED_COMBINED_EVIDENCE".equals(d.attachmentVerificationStatus)));
        assertTrue("Must record MEDIUM_COMBINED confidence",
            diags.stream().anyMatch(d -> "MEDIUM_COMBINED".equals(d.verificationConfidence)));
        assertTrue("Must parse screenshot dims 1080x2400",
            diags.stream().anyMatch(d -> "1080x2400".equals(d.screenshotDimensions)));
        assertTrue("Must parse display dims 1080x2400",
            diags.stream().anyMatch(d -> "1080x2400".equals(d.displayDimensions)));
        assertTrue("Must parse full coordinate transform string with commas",
            diags.stream().anyMatch(d -> "sx=1.000,sy=1.000,ox=0,oy=0".equals(d.coordinateTransform)));
        assertTrue("Must populate promptInsertionResult",
            diags.stream().anyMatch(d -> d.promptInsertionResult != null
                && d.promptInsertionResult.startsWith("VERIFIED_INSERTED_835")));
        assertTrue("Must populate pickerIdentityEvidence",
            diags.stream().anyMatch(d -> d.pickerIdentityEvidence != null
                && d.pickerIdentityEvidence.contains("COMPOSER")));

        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        JSONObject ev = saved.optJSONObject("googleFlowSelectionEvidence");
        assertTrue("googleFlowSelectionEvidence must be persisted", ev != null);
        assertEquals(projectId, ev.optString("projectId"));
        assertEquals(4, ev.optInt("sceneNumber"));
        assertTrue(ev.optBoolean("doneClicked"));
        assertTrue(ev.optBoolean("verifiedComposerTransition"));
        assertFalse(ev.optString("canonicalUri").isEmpty());
    }

    @Test
    public void resumeStaleSelectionEvidence_emptyComposerReopensPickerAndCompletesAllScenes() throws Exception {
        String projectId = "proj-resume-empty-composer";
        ProjectRepository repo = createProject(projectId, 4, true);
        JSONObject firstImage = repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").getJSONObject(0);
        String sha = firstImage.getString("sha256");
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowPickerImageScene", 1);
            data.put("googleFlowSelectionEvidence", new JSONObject()
                .put("projectId", projectId).put("sceneNumber", 1)
                .put("canonicalUri", "content://media/external/images/media/1000242821")
                .put("sourceSha256", sha).put("publishedSha256", sha)
                .put("pickerMatchMethod", "VISUAL_PERCEPTUAL_HASH")
                .put("doneClicked", true).put("verifiedComposerTransition", true));
        });
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.STALE_EMPTY_COMPOSER, projectId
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
        assertTrue("An empty composer must reopen the picker", driver.pickerOpenCount >= 4);
        assertTrue("Do not spend the upload budget on an empty composer", driver.initialEmptyChecks <= 3);
        assertEquals("Do not remove anything from an empty composer", 0, driver.removeClicks);
        assertEquals(4, driver.generateClicks);
        assertFalse("Never Generate without a live attachment", driver.generatedWithoutAttachment);
        assertTrue(diags.stream().anyMatch(d -> "STALE_ATTACHMENT_CLEARED_OPEN_PICKER".equals(d.resumeRecoveryDecision)));
        for (String prompt : driver.submittedPrompts) assertEquals(835, prompt.length());
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void retryAfterRejectedPortraitClearsOnlyStaleAttemptEvidence() throws Exception {
        String projectId = "proj-retry-portrait";
        ProjectRepository repo = createProject(projectId, 4, true);
        JSONObject before = repo.loadWorkflowArtifacts(projectId);
        String images = before.getJSONArray("generatedImages").toString();
        String prompts = before.getJSONArray("chatgptAnimationPrompts").toString();
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStageScene", 1);
            data.put("googleFlowStage", "DOWNLOAD_IN_PROGRESS");
            data.put("googleFlowCurrentScene", 1);
            data.put("googleFlowCheckpoint", "DOWNLOAD_IN_PROGRESS");
            data.put("googleFlowDownloadBaseline", new JSONObject().put("since", 123));
            data.put("googleFlowPickerImageScene", 1);
            data.put("googleFlowPickerImageUri", "content://example");
            data.put("googleFlowPickerImageName", "scene1.jpg");
            data.put("googleFlowSelectionEvidence", new JSONObject().put("sceneNumber", 1));
            data.put("googleFlowGenerationProjectTitleScene", 1);
            data.put("googleFlowGenerationProjectTitle", "Old project");
        });
        assertTrue(GoogleFlowSceneModels.prepareSceneRetry(repo, projectId, 1));
        JSONObject after = repo.loadWorkflowArtifacts(projectId);
        assertFalse(after.has("googleFlowStage"));
        assertFalse(after.has("googleFlowDownloadBaseline"));
        assertFalse(after.has("googleFlowSelectionEvidence"));
        assertFalse(after.has("googleFlowPickerImageScene"));
        assertFalse(after.has("googleFlowGenerationProjectTitle"));
        assertEquals("COMPOSER_READY", after.getString("googleFlowCheckpoint"));
        assertEquals(images, after.getJSONArray("generatedImages").toString());
        assertEquals(prompts, after.getJSONArray("chatgptAnimationPrompts").toString());
    }

    @Test
    public void actualMotoG96EmptyComposerVideoChip_isNotImageEvidence() {
        // 32x32 luminance-only sample of the reported crop (128,1766)-(332,1970)
        // from the user's real screen recording. No project content or status bar retained.
        byte[] gray = java.util.Base64.getDecoder().decode(
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUV" +
            "FRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRUVFRAQEBAQEBAQEBASExMTExMTExMTExMTExMTEhEQEBAQEBAQEBAQEBgkLC4u" +
            "Li4uLi4uLi4uLi4uLi4uLSceERAQEBAQEBAiLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4qFBAQEBAQIi4uLi4uLi4uLi4uLi4uLi4u" +
            "Li4uLi4uLi4rEBAQEBouLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4QEBAQJy4uLi4xSEhIPS4uLi4uLi4uLi4uLi4uLi4uLhAQ" +
            "EBIuLi4uLmZqYWGRQC4uVS5VWC43Vy4uLi4uLi4uEBAQFi4uLi4uaTsuLoqoLi5jQXBtYnhncnFNd1UuLi4QEBAVLi4uLi5pOy4u" +
            "iJwuLjiVTnl3PW+RdHYvdy4uLhAQEBEuLi4uLmB+d3eRNy4uLm4vWU9oT2FeP2xELi4uEBAQECUuLi4uLi4uLi4uLi4uLi4uLi4u" +
            "Li4uLi4uLi4QEBAQFi0uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLhAQEBAQHC4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4oEBAQ" +
            "EBAQHS4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uJhIQEBAQEBAQFB8nKywsLCwsLCwsLCwsLCwsLCwpIxkQEBAQEBAQEBAQEBAQEBAQ" +
            "EBAQEBAQEBAQEBAQEBAQEBAQGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAbGxsb" +
            "GxsbGxwcHBwcHBwcHBwcHBwcHBwcHBwcHBsbGxISEhISEhISEhISExMTExMTExMTExMTExMSEhISEhISERERERISEhISEhISEhIS" +
            "EhISEhISEhISEhISEhISEhIRERERERERERERERESEhISEhISEhISEhISEREREREREQ=="
        );
        int[] px = new int[gray.length];
        for (int i = 0; i < gray.length; i++) {
            int g = gray[i] & 255;
            px[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
        }
        assertEquals(32 * 32, px.length);
        assertTrue(FlowPickerVisualMatcher.isSparseDarkComposerUi(px, 32, 32));
        assertFalse("Sparse Video chip and prompt glyphs must not count as image pixels",
            FlowPickerVisualMatcher.isLikelyImageRegion(px, 32, 32));
        assertTrue(FlowPickerVisualMatcher.isLikelyImageRegion(buildDistinctScene(64, 64, false), 64, 64));
    }

    @Test
    public void realCompactEmptyModeStripOpensPickerAndResetsDiagnosticsOnEachScene() throws Exception {
        String projectId = "proj-compact-empty-mode-strip";
        ProjectRepository repo = createProject(projectId, 4, false);
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.COMPACT_EMPTY_MODE_STRIP, projectId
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
        assertEquals(4, driver.pickerOpenCount);
        assertEquals(4, driver.generateClicks);
        assertEquals(0, driver.initialEmptyChecks);
        assertEquals(0, driver.removeClicks);
        assertFalse(driver.generatedWithoutAttachment);
        assertTrue(diags.stream().anyMatch(d -> "COMPACT_EMPTY_OPEN_PICKER".equals(d.resumeRecoveryDecision)));
        assertTrue(diags.stream().anyMatch(d -> d.currentScene == 3
            && "INITIALIZING_SCENE_3".equals(d.currentAction)
            && d.pickerIdentityEvidence.isEmpty() && d.expectedPromptLength == 0
            && d.insertedPromptLength == 0 && d.generationConfirmationStatus.isEmpty()));
    }

    @Test
    public void emptyComposerWithUnlabeledModeNodesAndNoHistory_reopensPicker() throws Exception {
        String projectId = "proj-real-empty-composer-chrome";
        ProjectRepository repo = createProject(projectId, 4, false);
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.STALE_EMPTY_COMPOSER, projectId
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
        assertTrue(driver.pickerOpenCount >= 4);
        assertEquals(0, driver.removeClicks);
        assertEquals(4, driver.generateClicks);
        assertFalse(driver.generatedWithoutAttachment);
        assertTrue(diags.stream().anyMatch(d -> "STALE_ATTACHMENT_CLEARED_OPEN_PICKER".equals(d.resumeRecoveryDecision)));
        for (String prompt : driver.submittedPrompts) assertEquals(835, prompt.length());
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void realGrayAttachmentPlaceholder_isPendingNotMissingOrVerified() {
        // Grayscale-only 64x64 crop of the real Moto G96 loading slot at 27s.
        byte[] gray = java.util.Base64.getDecoder().decode(
            "EBAQEBAQEBAVGyQqLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCgiGBAQEBAQEBAQEBAQEBAQEBUlLCws" +
            "LCwtLCwsLCwsLCssLCwsLCwsLCwsLCwsLCwsKywtKywsLCwsLCwsLCwsLCwnHBIQEBAQEBAQEBAQEBgrLCwsLCwsLSwsLC0sLC0s" +
            "LCwsLCwsLCwsLCwsLSwsLSwsLSwsLCwtLCwsLC0sLCwtLCwoExAQEBAQEBAQEBgqLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCYSEBAQEBAQEBgrLCwsLCwsLCwtLCwsLCwsLCssLCwsLCwsLCwsLCwsLCwsKywtKyws" +
            "LCwsLCwsLCwsKywrLCwrKRIQEBAQEBkrLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLC0sLCws" +
            "LCwsLCwmERAQEBUrLCwsLCwsLCwrLCwrLCwsLSwsLCwsLCwsLCssLCssLCwsLCwsLCwsLCwsLCwsKywsKywsLCssLCssLCQREBAi" +
            "LCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsGxASLCwsLCwsLSwsLSws" +
            "LSwsLC0sLC0sLCwsLCwtLCwtLCwsLCwsLSwsLSwsLC0sLC0sLC0sLCwtLCwtLCwsLCcQHCwsLCwsLCwsLCwrLCwrLCwsLSwsLCws" +
            "LCwsLCssLCssLCwsLCwsLCwsLCwsLCwsKywsKywsLCssLCssLCwrEyUsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsLBoqLCwsLCwsLCwsLCssLSssLCwsLCwsLCwsLCwsKywsKywsLCwsLCwsLSwsLCws" +
            "LCwrLC0rLCwsKywsKywsLCwhLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwtLCwsLCws" +
            "LCwsLCwsJSwsLCwsLSwsLSwsLCwsLCwsLCwsLCwtLCwtLCwsLCwsLCwsLCwsLC0sLC0sLC0sLC0sLCwsLCwsLCwsLSwsLSYsLCws" +
            "LCwsLCwsLCssLSssLCwsLCwsLCwsLCwsKywsKywsLCwsLCwsLSwsLCwsLCwrLC0rLCwsKywsKywsLCwnLCwsLCwsLCwsLCwsLC0s" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwtLCwsLCwsLCwsLCwsJywrLCwrLCwsLSwsLCwsLCwsLCwsLCssLCws" +
            "LCwsLCwsLCwsLCwsKywsKywsLC0sLCwsLCssLCwrLCwrLCwsLCcsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwnLSwsLSwsLC0sLC0sLC0sLCwtLCwtLCwsLCwsLSwsLSwsLCwsLC0sLC0sLCwtLCwt" +
            "LCwtLCwsLSwsLSwsLCwsJywrLCwrLCwsLSwsLCwsLCwsLCwsLCssLCwsLCwsLCwsLCwsLCwsKywsKywsLC0sLCwsLCssLCwrLCwr" +
            "LCwsLCcsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwnLCssLCss" +
            "LCwsLCwsLC0sLCwsLCwsKywsLCwsLCwsLCwsLCwsLCwrLC0rLCwsLCwsLCwtKywsLCssLCssLCwsJywsLCwsLCwsLCwsLCwtLCws" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCcsLCwsLCwsLCwsLCssLCssLCwtLCwsLCwsLCws" +
            "KywsKywsLCwsLCwsLCwsLCwsLCwrLCwrLCwsKywsKywsLCwnLCwsLCwtLCwtLCwsLC0sLCwsLCwsLC0sLC0sLCwsLCwsLCwsLCws" +
            "LS0sLSwsLSwsLCwtLCwsLCwsLCwtLCwtJywsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCws" +
            "LSwsLCwsLCwsLCwsLCcsLCwsLCwsLCwsLCssLCssLCwtLCwsLCwsLCwsKywsKywsLCwsLCwsLCwsLCwsLCwrLCwrLCwsKywsKyws" +
            "LCwnLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsJywsLCwsLCws" +
            "LCwsKywtKywsLCwsLCwsLCwsLCwrLCwrLCwsLCwsLCwtLCwsLCwsLCssLSssLCwrLCwrLCwsLCcsLCwsLCwsLSwsLSwsLSwsLCwt" +
            "LCwsLCwsLCwtLCwtLCwsLCwsLCwsLSwsLC0sLC0sLC0sLCwsLCwsLCwsLCwnLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsJywsLCwsLCwsLCwsKywtKywsLCwsLCwsLCwsLCwrLCwrLCwsLCwsLCwt" +
            "LCwsLCwsLCssLSssLCwrLCwrLCwsLCcsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLC0s" +
            "LCwsLCwsLCwsLCwnLCssLCssLCwtLCwsLCwsLCwsLCwsKywsLCwsLCwsLCwsLCwsLCwrLCwrLCwsLSwsLCwsKywsLCssLCssLCws" +
            "JywsLCwsLCwsLCwsLC0tLC0sLC0sLCwsLCwsLCwsLCwsLSwsLSwsLCwtLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCgsLCwsLCwsLCws" +
            "LCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLC0sLCwsLCwsLCwsLCwnLCssLCssLCwtLCwsLCwsLCwsLCws" +
            "KywsLCwsLCwsLCwsLCwsLCwrLCwrLCwsLSwsLCwsKywsLCssLCssLCwsJywsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCcsKywsKywsLCwsLCwsLSwsLCwsLCwrLCwsLCwsLCwsLCwsLCwsLCssLSss" +
            "LCwsLCwsLC0rLCwsKywsKywsLCwnLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwtLCws" +
            "LCwsLCwsLCwsJywsLCwsLCwsLCwsLC0sLC0sLC0sLCwsLCwsLCwsLCwsLSwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCcs" +
            "KywsKywsLCwsLCwsLSwsLCwsLCwrLCwsLCwsLCwsLCwsLCwsLCssLSssLCwsLCwsLC0rLCwsKywsKywsLCwnLCwsLCwsLCwsLCws" +
            "LC0sLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLC0sLCwsLCwsLCwtLCwsLCwsLCwsLCwsJywsLCwsLCwsLCwsKywsKywsLC0sLCws" +
            "LCwsLCwrLCwrLCwsLCwsLCwsLCwsLCwsLCssLCssLCwrLCwrLCwsLCcsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCws" +
            "LCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwnLSwsLSwsLC0sLC0sLC0sLCwtLCwtLCwsLCwsLSwsLSwsLCwsLC0sLC0sLCwt" +
            "LCwtLCwtLCwsLSwsLSwsLCwsKCwsLCwsLCwsLCwsKywsKywsLC0sLCwsLCwsLCwrLCwrLCwsLCwsLCwsLCwsLCwsLCssLCssLCwr" +
            "LCwrLCwsLCcsLCwsLCwsLC0sLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwnLCws" +
            "LCwsLCwsLCwrLC0rLCwsLCwsLCwsLCwsLCssLCssLCwsLCwsLC0sLCwsLCwsKywtKywsLCssLCssLCwsJywsLCwsLCwsLCwsLCwt" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCcsLCwsLC0sLC0sLCwsLCwsLCwsLCwsLSws" +
            "LSwsLCwsLCwsLCwsLCwtLCwtLCwtLCwtLCwsLCwsLCwsLC0sLC0mLCwsLCwsLCwsLCwrLC0rLCwsLCwsLCwsLCwsLCssLCssLCws" +
            "LCwsLC0sLCwsLCwsKywtKywsLCssLCssLCwsJCgsLCwsLCwsLCwsLCwtLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwtLCwsLCws" +
            "LCwsLSwsLCwsLCwsLCwsLB8iKywsKywsLC0sLCwsLCwsLCwsLCwrLCwsLCwsLCwsLCwsLCwsLCssLCssLCwtLCwsLCwrLCwsKyws" +
            "KywsLCwYGCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwqEREoLCwr" +
            "LCwsLCwsLCwtLCwsLCwsLCssLCwsLCwsLCwsLCwsLCwsKywtKywsLCwsLCwsLSssLCwrLCwrLCwsHhAQHiwtLCwsLC0sLCwsLSws" +
            "LC0sLC0sLCwsLCwsLCwsLCwsLCwsLSwsLSwsLCwtLCwsLC0sLCwtLCwtLCwsLBIQEBInLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCws" +
            "LCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLBwQEBAQEycrLCwsLCwsLCwtLCwsLCwsLCssLCwsLCwsLCwsLCwsLCws" +
            "KywtKywsLCwsLCwsLSssLCwrLCwrLB4QEBAQEBATKCwsLCwsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCws" +
            "LC0sLCwsLCwsLCIQEBAQEBAQEBImLCwsLCwrLCwrLCwsLSwsLCwsLCwsLCssLCssLCwsLCwsLCwsLCwsLCwsKywsKywsLCssLB4Q" +
            "EBAQEBAQEBAQESQsLSwsLCwtLCwsLCwsLCwtLCwtLCwsLCwsLCwsLCwsLC0tLC0sLC0sLCwsLSwsLCwsLBwQEBAQEBAQEBAQEBAQ" +
            "GSUsLCwsLSwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLSwsLCwsLCwsLC0sLCwrIBUQEBAQEBAQEBAQEBAQEBAQEhwgJScnKCcn" +
            "KCcnJycnJycnJycnJycoJycoJycnJygnJycnJycoJyclIx8YERAQEBAQEBAQEA=="
        );
        int[] px = new int[gray.length];
        for (int i = 0; i < gray.length; i++) {
            int g = gray[i] & 255;
            px[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
        }
        assertEquals(64 * 64, px.length);
        assertTrue(FlowPickerVisualMatcher.isPendingComposerThumbnail(px, 64, 64));
        assertFalse(FlowPickerVisualMatcher.isLikelyImageRegion(px, 64, 64));
        assertFalse(FlowPickerVisualMatcher.isPendingComposerThumbnail(buildDistinctScene(64, 64, false), 64, 64));
        Arrays.fill(px, 0xFF111111);
        assertFalse(FlowPickerVisualMatcher.isPendingComposerThumbnail(px, 64, 64));
    }

    @Test
    public void delayedGrayRenderBeyondFourPolls_thenRefocusedComposerCompletesAllFourScenes() throws Exception {
        String projectId = "proj-moto-delayed-render";
        ProjectRepository repo = createProject(projectId, 4, false);
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(FalseNegScenarioDriver.Mode.DELAYED_RENDER, projectId);
        List<LiveDiagnostics> diags = new ArrayList<>();
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            250L, 750L, 750L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals("Never reopen picker merely because the selected thumbnail is still gray", 4, driver.pickerOpenCount);
        assertTrue(driver.pendingRenderChecks >= 48);
        assertEquals(0, driver.removeClicks);
        assertEquals(4, driver.generateClicks);
        assertFalse(driver.generatedWithoutAttachment);
        assertTrue(diags.stream().anyMatch(d -> "WAITING_ATTACHMENT_THUMBNAIL_RENDER".equals(d.currentAction)));
        for (String prompt : driver.submittedPrompts) assertEquals(835, prompt.length());
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void enteredAnimationContainingSearchWordRemainsThePromptField() {
        UiElementInfo prompt = el("flow_prompt_input", "EditText", "Prompt",
            "Show a customer searching for a water purifier.", "", true, true, false, true, 60, 1080, 860, 1220);
        assertEquals(prompt, UiCheckHelper.findPromptInputField(Collections.singletonList(prompt)));
    }

    @Test
    public void addMediaComposeControl_isNotAnAttachmentCandidate() {
        UiElementInfo prompt = el("flow_prompt_input", "EditText", "Prompt",
            "", "What do you want to make?", true, true, false, true, 60, 1080, 860, 1220);
        UiElementInfo add = el("add_media_btn", "android.view.View", "", "", "",
            true, false, false, true, 41, 931, 245, 1135);
        assertTrue(UiCheckHelper.findFlowComposerAttachmentCandidates(Arrays.asList(prompt, add), prompt).isEmpty());
    }

    // -------------------------------------------------------------------------
    // 2. Resume with visible attachment and INCONCLUSIVE visual result (no saved
    //    selection evidence) preserves the image and NEVER calls remove_media_btn.
    // -------------------------------------------------------------------------
    @Test
    public void resumeWithInconclusiveAttachment_withoutEvidence_preservesImageAndNeverRemoves() throws Exception {
        String projectId = "proj-resume-inconclusive";
        ProjectRepository repo = createProject(projectId, 4, true);
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowPickerImageScene", 1);
        });
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.RESUME_INCONCLUSIVE_NO_EVIDENCE, projectId
        );
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(), new FakeClipImporter(repo),
            120L, 400L, 400L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("FLOW_ATTACHED_IMAGE_NOT_VERIFIED", outcome.waitingReason);
        assertEquals("Must NEVER delete attachment on Resume when visual check is INCONCLUSIVE",
            0, driver.removeClicks);
        assertEquals("Must not reopen picker on top of preserved inconclusive attachment",
            0, driver.pickerOpenCount);
        assertTrue(diags.stream().anyMatch(
            d -> "INCONCLUSIVE_ATTACHMENT_PRESERVED_NO_REMOVE".equals(d.resumeRecoveryDecision)));
    }

    // -------------------------------------------------------------------------
    // 3. Genuine VERIFIED_WRONG contradiction on non-strip image-like node IS
    //    removed and recovered automatically.
    // -------------------------------------------------------------------------
    @Test
    public void verifiedWrongContradiction_removesWrongImageAndRecovers() throws Exception {
        String projectId = "proj-verified-wrong";
        ProjectRepository repo = createProject(projectId, 4, true);
        FalseNegScenarioDriver driver = new FalseNegScenarioDriver(
            FalseNegScenarioDriver.Mode.VERIFIED_WRONG_THEN_CORRECT, projectId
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
        assertEquals("Must remove genuinely contradictory attachment once", 1, driver.removeClicks);
        assertEquals(4, driver.generateClicks);
        assertTrue(diags.stream().anyMatch(d -> "HIGH_CONTRADICTORY".equals(d.verificationConfidence)));
        assertTrue(diags.stream().anyMatch(d -> "HIGH_VISUAL".equals(d.verificationConfidence)));
    }

    // -------------------------------------------------------------------------
    // 4. FlowPickerVisualMatcher unit checks: CoordTransform, isLikelyImageRegion,
    //    detectTrimmedContentRect, and 5-state classifyAttachmentIdentity.
    // -------------------------------------------------------------------------
    @Test
    public void visualMatcher_coordTransform_imageFilter_fitTrim_andClassification() {
        FlowPickerVisualMatcher.CoordTransform ct =
            new FlowPickerVisualMatcher.CoordTransform(1080, 2400, 540, 1200, 0, 0);
        int[] mapped = ct.mapBounds(40, 920, 240, 1120);
        assertEquals(20, mapped[0]);
        assertEquals(460, mapped[1]);
        assertEquals(120, mapped[2]);
        assertEquals(560, mapped[3]);
        assertEquals("sx=0.500,sy=0.500,ox=0,oy=0", ct.toDiagnosticString());

        int[] flatDark = new int[64 * 64];
        Arrays.fill(flatDark, 0xFF1A1A1E);
        assertFalse("Flat dark background must be rejected",
            FlowPickerVisualMatcher.isLikelyImageRegion(flatDark, 64, 64));

        int[] rich = buildDistinctScene(64, 64, false);
        assertTrue("Rich textured scene must be accepted",
            FlowPickerVisualMatcher.isLikelyImageRegion(rich, 64, 64));

        int[] padded = new int[80 * 80];
        Arrays.fill(padded, 0xFF141418);
        int[] inner = buildDistinctScene(48, 48, false);
        for (int y = 0; y < 48; y++) {
            System.arraycopy(inner, y * 48, padded, (y + 16) * 80 + 16, 48);
        }
        int[] rect = FlowPickerVisualMatcher.detectTrimmedContentRect(padded, 80, 80);
        assertTrue("Trimmed rect should crop letterbox padding",
            rect[0] >= 12 && rect[1] >= 12 && rect[2] <= 68 && rect[3] <= 68);

        assertEquals(FlowPickerVisualMatcher.VERDICT_INCONCLUSIVE,
            FlowPickerVisualMatcher.classifyAttachmentIdentity(0.174, 0.0, true, true, false));
        assertEquals(FlowPickerVisualMatcher.VERDICT_INCONCLUSIVE,
            FlowPickerVisualMatcher.classifyAttachmentIdentity(0.174, 0.0, false, true, false));
        assertEquals(FlowPickerVisualMatcher.VERDICT_INCONCLUSIVE,
            FlowPickerVisualMatcher.classifyAttachmentIdentity(0.210, 0.860, true, true, false));
        assertEquals(FlowPickerVisualMatcher.VERDICT_VERIFIED_WRONG,
            FlowPickerVisualMatcher.classifyAttachmentIdentity(0.210, 0.860, false, true, false));
        assertEquals(FlowPickerVisualMatcher.VERDICT_VERIFIED_CORRECT,
            FlowPickerVisualMatcher.classifyAttachmentIdentity(0.850, 0.210, false, true, false));
    }

    // -------------------------------------------------------------------------
    // 5. LiveDiagnostics JSON round-trip preserves all 6 new diagnostic fields.
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnostics_jsonRoundTrip_preservesNewFalseNegativeFixFields() throws Exception {
        LiveDiagnostics d = new LiveDiagnostics();
        d.screenshotDimensions = "1080x2400";
        d.displayDimensions = "1080x2400";
        d.coordinateTransform = "sx=1.000,sy=1.000,ox=0,oy=0";
        d.pickerIdentityEvidence = "SCENE_1+VISUAL_PERCEPTUAL_HASH+STRATEGY_B_PROJECT_FOLDER+Done+COMPOSER";
        d.verificationConfidence = "MEDIUM_COMBINED";
        d.promptInsertionResult = "VERIFIED_INSERTED_835";
        d.resumeRecoveryDecision = "INCONCLUSIVE_ATTACHMENT_PRESERVED_NO_REMOVE";

        LiveDiagnostics copy = d.copy();
        LiveDiagnostics restored = LiveDiagnostics.fromJson(d.toJson());
        for (LiveDiagnostics target : Arrays.asList(copy, restored)) {
            assertEquals("1080x2400", target.screenshotDimensions);
            assertEquals("1080x2400", target.displayDimensions);
            assertEquals("sx=1.000,sy=1.000,ox=0,oy=0", target.coordinateTransform);
            assertEquals("SCENE_1+VISUAL_PERCEPTUAL_HASH+STRATEGY_B_PROJECT_FOLDER+Done+COMPOSER",
                target.pickerIdentityEvidence);
            assertEquals("MEDIUM_COMBINED", target.verificationConfidence);
            assertEquals("VERIFIED_INSERTED_835", target.promptInsertionResult);
            assertEquals("INCONCLUSIVE_ATTACHMENT_PRESERVED_NO_REMOVE", target.resumeRecoveryDecision);
        }
    }

    // =========================================================================
    // Helpers & Fakes
    // =========================================================================

    private static int[] buildDistinctScene(int w, int h, boolean inverted) {
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r, g, b;
                if (y < h / 2) {
                    r = inverted ? 220 : 25 + (x * 160) / w;
                    g = inverted ? 60 : 120 + (y * 100) / h;
                    b = inverted ? 40 : 210;
                } else {
                    r = inverted ? 30 : 215 - (y * 60) / h;
                    g = inverted ? 190 : 95 + (x * 110) / w;
                    b = inverted ? 220 : 40;
                }
                px[y * w + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return px;
    }

    private ProjectRepository createProject(String projectId, int count, boolean markImageAttached) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder("proj_" + projectId));
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": भाई सुनो ये कहानी बहुत खास है ").append(i).append("।");
        }
        ProjectResult created = repo.saveProject(
            projectId, "Moto G96 False Negative Test", script.toString(),
            "voice.mp3", "audio/mpeg", "AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(created.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));

        JSONArray imgPrompts = new JSONArray();
        JSONArray anims = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= count; i++) {
            imgPrompts.put("Image prompt " + i);
            anims.put(build835CharPrompt(i));
            String rel = String.format(Locale.US, "artifacts/images/scene_%d.jpg", i);
            File f = repo.resolveArtifactFile(projectId, rel);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            Files.write(f.toPath(), ("JPEG_SYNTHETIC_SCENE_" + i).getBytes(StandardCharsets.UTF_8));
            String sha = ProjectRepository.computeSha256Hex(f);
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("fileName", f.getName())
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
                markImageAttached
                    ? GoogleFlowStepAutomation.CHECKPOINT_IMAGE_ATTACHED
                    : GoogleFlowStepAutomation.CHECKPOINT_COMPOSER_READY);
            data.put("googleFlowCurrentScene", 1);
        });
        return repo;
    }

    private static String build835CharPrompt(int sceneNumber) {
        String prefix = "Scene " + sceneNumber + " cinematic 2D vertical animation with warm sunset lighting. ";
        String unit = "Smooth dolly camera push toward Hindi dialogue character expressing emotion with subtle eye blink and hand gesture. ";
        StringBuilder sb = new StringBuilder(prefix);
        while (sb.length() < 835) {
            sb.append(unit);
        }
        return sb.substring(0, 835);
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return false; }
            @Override public boolean hasWorkflowVideoPermission() { return true; }
        };
    }

    private static void assertNoProtectedSettingTouched(FalseNegScenarioDriver driver) {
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
            return new VideoProbeResult(true, true, false, 6000L, 1080, 1920, "video/mp4", "ok");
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
                Files.write(target.toPath(), ("mp4-motog96-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    private static final class FalseNegScenarioDriver implements AutomationDriver {
        enum Mode {
            STRIP_LOW_SCORE_0174,
            RESUME_INCONCLUSIVE_NO_EVIDENCE,
            VERIFIED_WRONG_THEN_CORRECT,
            STALE_EMPTY_COMPOSER,
            COMPACT_EMPTY_MODE_STRIP,
            DELAYED_RENDER
        }

        private enum Screen { FLOW_COMPOSER, PICKER_PROJECT_FOLDER, FLOW_GENERATING, FLOW_VIDEO_READY }

        private final Mode mode;
        private final String projectFolder;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedIds = new ArrayList<>();
        final List<String> submittedPrompts = new ArrayList<>();
        int removeClicks = 0;
        int pickerOpenCount = 0;
        int initialEmptyChecks = 0;
        int generateClicks = 0;
        boolean generatedWithoutAttachment = false;
        int keyboardDismissCount = 0;
        boolean hasAttached = false;
        int pendingRenderPolls = 0;
        int pendingRenderChecks = 0;
        boolean promptRefocused = false;
        boolean wrongImageVisible = false;
        boolean keyboardOpen = true;
        int activeScene = 1;
        int genTicks = 0;
        String composerText = "What do you want to make?";
        Screen screen = Screen.FLOW_COMPOSER;

        FalseNegScenarioDriver(Mode mode, String projectId) {
            this.mode = mode;
            this.projectFolder = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            if (mode == Mode.RESUME_INCONCLUSIVE_NO_EVIDENCE) {
                this.hasAttached = true;
                this.keyboardOpen = true;
            } else if (mode == Mode.VERIFIED_WRONG_THEN_CORRECT) {
                this.hasAttached = true;
                this.wrongImageVisible = true;
            }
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
                    if (mode == Mode.COMPACT_EMPTY_MODE_STRIP && !hasAttached) {
                        // Mirror the live Moto G96 screen: bottom mode row, blank prompt, no thumbnail.
                        els.clear();
                        els.add(el("creation_mode_video", "Button", "Video", "Video", "", true, false, false, true, 150, 1770, 340, 1900));
                        els.add(el("", "android.view.View", "", "", "", true, false, false, true, 128, 1658, 332, 1862));
                        els.add(el("flow_prompt_input", "EditText", "Prompt", composerText, "What do you want to make?", true, true, false, true, 73, 1995, 1000, 2080));
                        els.add(el("add_media_btn", "ImageButton", "Add media", "", "", true, false, false, true, 52, 2108, 172, 2228));
                        els.add(el("generate_btn", "ImageButton", "Generate", "", "", false, false, false, false, 908, 2108, 1028, 2228));
                        break;
                    }
                    if (mode == Mode.STALE_EMPTY_COMPOSER && !hasAttached) {
                        els.add(el("empty_project", "TextView", "", "No assets yet", "", false, false, false, true, 280, 350, 780, 440));
                        els.add(el("add_media_slot", "android.view.View", "", "", "", true, false, false, true, 41, 931, 245, 1135));
                        // Unlabeled mode chrome can have thumbnail-sized accessibility bounds.
                        els.add(el("", "android.view.View", "", "", "", true, false, false, true, 110, 900, 314, 1104));
                        els.add(el("media_chip", "android.view.View", "", "", "", true, false, false, true, 415, 910, 565, 1060));
                    }
                    if (hasAttached) {
                        // Exact Moto G96 unlabeled Jetpack Compose thumbnail bounds
                        els.add(el("", "android.view.View", "", "", "", true, false, false, true, 41, 931, 245, 1135));
                        if (pendingRenderPolls == 0) {
                            els.add(el("remove_media_btn", "ImageButton", "Remove media", "", "", true, false, false, true, 210, 920, 260, 970));
                        }
                    }
                    els.add(el(mode == Mode.DELAYED_RENDER && promptRefocused ? "flow_prompt_focused" : "flow_prompt_input", "EditText", "Prompt",
                        composerText, "What do you want to make?",
                        true, true, false, true, 60, 1080, 860, 1220));
                    boolean hasPrompt = !UiCheckHelper.isFlowPromptPlaceholderText(composerText, "")
                        && composerText.length() >= 100;
                    els.add(el("generate_btn", "ImageButton", "Generate", "", "",
                        true, false, false, hasAttached && pendingRenderPolls == 0 && !wrongImageVisible && hasPrompt,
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
            if (mode == Mode.DELAYED_RENDER && hasAttached && pendingRenderPolls > 0) {
                pendingRenderChecks++;
                pendingRenderPolls--;
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    pendingRenderPolls % 3 == 0
                        ? "MISSING_ATTACHMENT (best=0.000, candidates=0, reason=MISSING_ATTACHMENT)"
                        : "UPLOAD_PENDING (bounds=73,1778,253,1958, reason=GRAY_ATTACHMENT_PLACEHOLDER)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ((mode == Mode.STALE_EMPTY_COMPOSER || mode == Mode.DELAYED_RENDER) && !hasAttached) {
                if (pickerOpenCount == 0) initialEmptyChecks++;
                // The former production driver returned INCONCLUSIVE even for zero matching image regions.
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "UNVERIFIED: MISSING_ATTACHMENT (best=0.000, candidates=0, reason=MISSING_ATTACHMENT, evidence=EMPTY_COMPOSER_UI_ONLY)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (mode == Mode.COMPACT_EMPTY_MODE_STRIP && !hasAttached) {
                initialEmptyChecks++;
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "INCONCLUSIVE (best=0.434, candidates=13, bounds=128,1658,332,1862, method=COMPOSER_STRIP_ROUNDED_INSET_16, reason=INCONCLUSIVE)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (mode == Mode.STRIP_LOW_SCORE_0174 || mode == Mode.RESUME_INCONCLUSIVE_NO_EVIDENCE) {
                return ActionOutcome.error(
                    "ELEMENT_NOT_FOUND",
                    "INCONCLUSIVE (best=0.174, candidates=12, bounds=41,931,245,1135, "
                        + "method=COMPOSER_STRIP_ROUNDED_INSET_16, reason=INCONCLUSIVE, "
                        + "shot=1080x2400,disp=1080x2400,tf=sx=1.000,sy=1.000,ox=0,oy=0)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW
                );
            }
            if (wrongImageVisible) {
                return ActionOutcome.error(
                    "ELEMENT_NOT_FOUND",
                    "VERIFIED_WRONG (best=0.210, other=0.860, candidates=1, bounds=41,931,245,1135, "
                        + "method=COMPOSER_NODE_FULL, reason=VERIFIED_WRONG, "
                        + "shot=1080x2400,disp=1080x2400,tf=sx=1.000,sy=1.000,ox=0,oy=0)",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW
                );
            }
            return ActionOutcome.success(
                "VERIFIED_CORRECT (score=0.892, other=0.190, candidates=1, bounds=41,931,245,1135, "
                    + "method=COMPOSER_NODE_FULL, shot=1080x2400,disp=1080x2400,tf=sx=1.000,sy=1.000,ox=0,oy=0)",
                JarvisAccessibilityService.PKG_GOOGLE_FLOW
            );
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            if (mode == Mode.DELAYED_RENDER ? "flow_prompt_focused".equals(viewId)
                : "flow_prompt_input".equals(viewId)) {
                if (pendingRenderPolls > 0) return ActionOutcome.error("ACTION_FAILED", "still loading", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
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
                removeClicks++;
                wrongImageVisible = false;
                hasAttached = false;
                return ActionOutcome.success("removed", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("add_media_btn".equals(viewId)) {
                pickerOpenCount++;
                screen = Screen.PICKER_PROJECT_FOLDER;
                return ActionOutcome.success("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if (mode == Mode.DELAYED_RENDER && "flow_prompt_input".equals(viewId)) {
                promptRefocused = true;
                return ActionOutcome.success("focused new Compose node", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("canonical_scene_img".equals(viewId)) {
                hasAttached = true;
                if (mode == Mode.DELAYED_RENDER) pendingRenderPolls = 12;
                promptRefocused = false;
                wrongImageVisible = false;
                keyboardOpen = true;
                composerText = "What do you want to make?";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("Done", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("generate_btn".equals(viewId)) {
                if (!hasAttached || pendingRenderPolls > 0) generatedWithoutAttachment = true;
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
