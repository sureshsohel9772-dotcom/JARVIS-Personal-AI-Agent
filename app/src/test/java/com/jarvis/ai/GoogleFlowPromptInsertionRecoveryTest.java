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
import com.jarvis.ai.UiCheckHelper.FlowGenerateButtonLookup;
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
 * Regression suite reproducing the exact real Android 16 Google Flow video composer screenshot state:
 * - Project open, Video mode selected
 * - Scene 1 image ("भाई सुनो...") already attached and visible inside composer
 * - Composer displays "What do you want to make?" placeholder
 * - Android keyboard open, prompt field empty, Generate arrow disabled
 *
 * Verifies prompt detection, placeholder rejection, ACTION_SET_TEXT -> CLIPBOARD_PASTE fallback,
 * no-duplication recovery, keyboard watchdog, protected setting exclusion (4s/6s/8s/Veo/16:9/2x),
 * single-click generation confirmation, Resume without reopening Photo Picker, and 4-scene progression.
 */
public class GoogleFlowPromptInsertionRecoveryTest {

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
    // 1. Exact Android 16 screenshot: Scene 1 attached, "What do you want to make?",
    //    keyboard open, empty composer, disabled Generate -> setText fails ->
    //    clipboard paste succeeds -> Generate enabled -> single click -> Scenes 1..4 done
    // -------------------------------------------------------------------------
    @Test
    public void exactAndroid16ScreenshotState_fallsBackToPasteAndCompletesAll4Scenes() throws Exception {
        String projectId = "proj-flow-a16-prompt";
        ProjectRepository repo = createProject(projectId, 4, false);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PromptScenarioDriver driver = new PromptScenarioDriver(
            PromptScenarioDriver.Mode.SET_TEXT_FAILS_PASTE_SUCCEEDS, projectId
        );
        driver.hasAttached = true; // Scene 1 already attached in the screenshot!
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        // Scene 1 must NOT reopen Photo Picker or create a new project
        assertEquals("Must NOT reopen Photo Picker for already-attached Scene 1",
            3, driver.pickerOpenCount); // Only Scenes 2, 3, 4!
        assertFalse("Must NOT click + New project", driver.clickedIds.contains("new_project_btn"));

        // Must recover via clipboard paste and insert the EXACT full saved prompts for all 4 scenes
        assertTrue("Must invoke clipboard paste fallback", driver.pasteCalls >= 1);
        assertEquals(4, driver.generateClicks);
        for (int s = 1; s <= 4; s++) {
            String expected = "Animate scene " + s + " with smooth cinematic motion and slow camera push on भाई सुनो character";
            assertEquals("Exact saved prompt mismatch for scene " + s, expected, driver.submittedPrompts.get(s - 1));
        }

        // Protected controls must NEVER be touched
        assertNoProtectedSettingTouched(driver);

        // Verify all 4 clips saved
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        assertEquals(4, artifacts.optJSONArray("generatedClips").length());

        // Verify new live diagnostic fields were emitted
        assertTrue(diags.stream().anyMatch(d -> d.promptFieldDetectionStatus.startsWith("FOUND_")));
        assertTrue(diags.stream().anyMatch(d -> "CLIPBOARD_PASTE".equals(d.promptInsertionMethod)));
        assertTrue(diags.stream().anyMatch(d ->
            "VERIFIED_EXACT".equals(d.promptVerificationStatus)
                || "VERIFIED_NORMALIZED".equals(d.promptVerificationStatus)));
        assertTrue(diags.stream().anyMatch(d -> "ENABLED".equals(d.generateButtonState)));
        assertTrue(diags.stream().anyMatch(d -> d.generationConfirmationStatus.startsWith("CONFIRMED_")));
        assertTrue(diags.stream().anyMatch(d -> d.expectedPromptLength > 40));
        assertTrue(diags.stream().anyMatch(d -> d.insertedPromptLength == d.expectedPromptLength));
    }

    // -------------------------------------------------------------------------
    // 2. Truncated / placeholder-only prompt is rejected and retried without duplication
    // -------------------------------------------------------------------------
    @Test
    public void truncatedSetText_rejectedAndRetriedViaPasteWithoutDuplication() throws Exception {
        String projectId = "proj-flow-truncated";
        ProjectRepository repo = createProject(projectId, 1, false);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PromptScenarioDriver driver = new PromptScenarioDriver(
            PromptScenarioDriver.Mode.SET_TEXT_TRUNCATES_PASTE_SUCCEEDS, projectId
        );
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        String expected = "Animate scene 1 with smooth cinematic motion and slow camera push on भाई सुनो character";
        assertEquals("Retried prompt must be exact with ZERO duplication", expected, driver.submittedPrompts.get(0));
        assertEquals(1, driver.generateClicks);
        assertTrue("Must record TRUNCATED before recovering",
            diags.stream().anyMatch(d -> "TRUNCATED".equals(d.promptVerificationStatus)));
        assertNoProtectedSettingTouched(driver);
    }

    // -------------------------------------------------------------------------
    // 3. Keyboard watchdog dismisses stuck keyboard when Generate stays disabled or
    //    first paste fails, then refocuses & pastes cleanly
    // -------------------------------------------------------------------------
    @Test
    public void keyboardWatchdog_dismissesStuckKeyboardAndCompletes() throws Exception {
        String projectId = "proj-flow-kb-watchdog";
        ProjectRepository repo = createProject(projectId, 1, false);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PromptScenarioDriver driver = new PromptScenarioDriver(
            PromptScenarioDriver.Mode.KEYBOARD_BLOCKS_UNTIL_DISMISSED, projectId
        );
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertTrue("Keyboard watchdog must call dismissTargetKeyboard", driver.keyboardDismissCalls >= 1);
        assertEquals(1, driver.generateClicks);
        assertNoProtectedSettingTouched(driver);
    }

    // -------------------------------------------------------------------------
    // 4. Resume with already-attached image & IMAGE_ATTACHED checkpoint skips Photo Picker
    // -------------------------------------------------------------------------
    @Test
    public void resumeWithImageAttachedCheckpoint_skipsPhotoPickerAndNewProject() throws Exception {
        String projectId = "proj-flow-resume-attached";
        ProjectRepository repo = createProject(projectId, 1, true);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PromptScenarioDriver driver = new PromptScenarioDriver(
            PromptScenarioDriver.Mode.NORMAL_SET_TEXT, projectId
        );
        driver.hasAttached = true;

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> {});
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals("Must NOT reopen Photo Picker on Resume", 0, driver.pickerOpenCount);
        assertFalse("Must NOT create a new project on Resume", driver.clickedIds.contains("new_project_btn"));
        assertEquals(1, driver.generateClicks);
    }

    // -------------------------------------------------------------------------
    // 5. Post-click generation UNCONFIRMED never double-clicks Generate
    // -------------------------------------------------------------------------
    @Test
    public void unconfirmedGenerationStart_neverDoubleClicksGenerate() throws Exception {
        String projectId = "proj-flow-no-double-click";
        ProjectRepository repo = createProject(projectId, 1, true);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PromptScenarioDriver driver = new PromptScenarioDriver(
            PromptScenarioDriver.Mode.UNCONFIRMED_GENERATION_SCREEN, projectId
        );
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals("Must click Generate EXACTLY ONCE even if confirmation spinner is delayed",
            1, driver.generateClicks);
        assertTrue("Must record UNCONFIRMED_WAITING when spinner not yet visible",
            diags.stream().anyMatch(d -> "UNCONFIRMED_WAITING".equals(d.generationConfirmationStatus)));
    }

    // -------------------------------------------------------------------------
    // 6. UiCheckHelper unit tests for placeholder, verification, protected controls, Generate lookup
    // -------------------------------------------------------------------------
    @Test
    public void uiCheckHelper_placeholderVerificationProtectedSettingsAndGenerateStates() {
        // Placeholder vs real prompt
        assertTrue(UiCheckHelper.isFlowPromptPlaceholderText("What do you want to make?", ""));
        assertTrue(UiCheckHelper.isFlowPromptPlaceholderText("  what do you want to make? ", ""));
        assertTrue(UiCheckHelper.isFlowPromptPlaceholderText("", "What do you want to make?"));
        assertFalse(UiCheckHelper.isFlowPromptPlaceholderText("Slow cinematic zoom on भाई सुनो", "What do you want to make?"));

        String expected = "Animate scene 1 with smooth cinematic motion";
        assertEquals("EMPTY", UiCheckHelper.verifyFlowPromptText(expected, "", ""));
        assertEquals("PLACEHOLDER_ONLY", UiCheckHelper.verifyFlowPromptText(expected, "What do you want to make?", ""));
        assertEquals("TRUNCATED", UiCheckHelper.verifyFlowPromptText(expected, "Animate scene 1", ""));
        assertEquals("MISMATCH", UiCheckHelper.verifyFlowPromptText(expected, "Completely different prompt text here right now", ""));
        assertEquals("VERIFIED_EXACT", UiCheckHelper.verifyFlowPromptText(expected, expected, "What do you want to make?"));
        assertEquals("VERIFIED_NORMALIZED", UiCheckHelper.verifyFlowPromptText(expected, "Animate scene 1  with\nsmooth cinematic motion", ""));

        // Protected Flow settings
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("dur_4s", "Button", "4s", "4s", "", true, false, false, true, 10, 10, 100, 80)));
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("dur_6s", "Button", "6s", "6s", "", true, false, false, true, 10, 10, 100, 80)));
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 10, 10, 100, 80)));
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("ratio_916", "Button", "9:16", "9:16", "", true, false, false, true, 10, 10, 100, 80)));
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("model_veo", "Button", "Veo 3", "Veo 3", "", true, false, false, true, 10, 10, 100, 80)));
        assertTrue(UiCheckHelper.isFlowProtectedSettingElement(el("out_2x", "Button", "2x", "2x", "", true, false, false, true, 10, 10, 100, 80)));
        assertFalse(UiCheckHelper.isFlowProtectedSettingElement(el("generate_btn", "ImageButton", "Generate", "", "", true, false, false, true, 900, 1100, 1040, 1240)));

        // Clickable placeholder tap target & Video mode check
        UiElementInfo placeholder = el("placeholder_box", "TextView", "", "What do you want to make?", "",
            true, false, false, true, 60, 1080, 860, 1220);
        UiElementInfo videoChip = el("mode_video", "Button", "Video selected", "Video", "",
            true, false, false, true, 60, 960, 260, 1040);
        UiElementInfo disabledGen = el("generate_btn", "ImageButton", "Generate", "", "",
            true, false, false, false, 900, 1100, 1040, 1240);
        UiElementInfo enabledGen = el("generate_btn", "ImageButton", "Generate", "", "",
            true, false, false, true, 900, 1100, 1040, 1240);

        List<UiElementInfo> disabledScreen = Arrays.asList(
            videoChip, placeholder, disabledGen,
            el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 300, 960, 420, 1040)
        );
        assertTrue(UiCheckHelper.isFlowVideoModeSelected(disabledScreen));
        assertNotNull(UiCheckHelper.findFlowPromptTapTarget(disabledScreen));

        FlowGenerateButtonLookup disabledLookup = UiCheckHelper.findFlowGenerateButtonLookup(disabledScreen, placeholder);
        assertEquals("DISABLED", disabledLookup.state);
        assertNotNull(disabledLookup.button);

        FlowGenerateButtonLookup enabledLookup = UiCheckHelper.findFlowGenerateButtonLookup(
            Arrays.asList(videoChip, placeholder, enabledGen), placeholder
        );
        assertEquals("ENABLED", enabledLookup.state);

        FlowGenerateButtonLookup missingLookup = UiCheckHelper.findFlowGenerateButtonLookup(
            Arrays.asList(videoChip, placeholder,
                el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 900, 1100, 1040, 1240)),
            placeholder
        );
        assertEquals("NOT_FOUND", missingLookup.state);

        FlowGenerateButtonLookup ambiguousLookup = UiCheckHelper.findFlowGenerateButtonLookup(
            Arrays.asList(
                el("generate_btn_a", "Button", "Generate", "Generate", "", true, false, false, true, 100, 1100, 300, 1200),
                el("generate_btn_b", "Button", "Send", "Send", "", true, false, false, true, 700, 1100, 900, 1200)
            ),
            placeholder
        );
        assertEquals("AMBIGUOUS", ambiguousLookup.state);
    }

    // -------------------------------------------------------------------------
    // 7. LiveDiagnostics JSON round-trip preserves all 8 new prompt/generation fields
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnostics_roundTripsPromptAndGenerationFields() {
        LiveDiagnostics src = new LiveDiagnostics();
        src.promptFieldDetectionStatus = "FOUND_EDITABLE";
        src.promptFocusStatus = "FOCUSED";
        src.expectedPromptLength = 88;
        src.insertedPromptLength = 88;
        src.promptInsertionMethod = "CLIPBOARD_PASTE";
        src.promptVerificationStatus = "VERIFIED_EXACT";
        src.generateButtonState = "ENABLED";
        src.generationConfirmationStatus = "CONFIRMED_SPINNER";

        LiveDiagnostics roundTrip = LiveDiagnostics.fromJson(src.copy().toJson());
        assertEquals("FOUND_EDITABLE", roundTrip.promptFieldDetectionStatus);
        assertEquals("FOCUSED", roundTrip.promptFocusStatus);
        assertEquals(88, roundTrip.expectedPromptLength);
        assertEquals(88, roundTrip.insertedPromptLength);
        assertEquals("CLIPBOARD_PASTE", roundTrip.promptInsertionMethod);
        assertEquals("VERIFIED_EXACT", roundTrip.promptVerificationStatus);
        assertEquals("ENABLED", roundTrip.generateButtonState);
        assertEquals("CONFIRMED_SPINNER", roundTrip.generationConfirmationStatus);
    }

    // -------------------------------------------------------------------------
    // Helpers & scenario fakes
    // -------------------------------------------------------------------------
    @Test
    public void productionRedactedReadback_verifiesFullLongPromptAndGeneratesAll4WithoutPaste() throws Exception {
        String projectId = "proj-flow-private-readback";
        ProjectRepository repo = createProject(projectId, 4, true);
        JSONArray prompts = new JSONArray();
        for (int scene = 1; scene <= 4; scene++) {
            StringBuilder prompt = new StringBuilder("Duration: 4 seconds. Scene " + scene + " — भाई सुनो...\n");
            while (prompt.length() < 900) {
                prompt.append("Reveal each technical infographic element in sequence; preserve Hindi text. ");
            }
            prompt.append("Scroll the entire composition offscreen; sound effects only.");
            prompts.put(prompt.toString());
        }
        repo.updateWorkflowArtifacts(projectId, data -> data.put("chatgptAnimationPrompts", prompts));
        PromptScenarioDriver driver = new PromptScenarioDriver(PromptScenarioDriver.Mode.REDACTED_READBACK, projectId);
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(),
            new FakeRichHandoff(repo), new FakeClipImporter(repo), 120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals(outcome.waitingReason + " / " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(4, driver.setTextCalls);
        assertEquals("Never erase the successful SET_TEXT via retry", 0, driver.pasteCalls);
        assertEquals(4, driver.generateClicks);
        for (int i = 0; i < 4; i++) assertEquals(prompts.getString(i), driver.submittedPrompts.get(i));
        assertTrue(diags.stream().anyMatch(d -> d.expectedPromptLength > 900
            && d.expectedPromptLength == d.insertedPromptLength && "VERIFIED_EXACT".equals(d.promptVerificationStatus)));
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void productionRedactedReadback_resumeAlreadyEnteredPromptNeverRewrites() throws Exception {
        String projectId = "proj-flow-preserve-entered";
        ProjectRepository repo = createProject(projectId, 1, true);
        PromptScenarioDriver driver = new PromptScenarioDriver(PromptScenarioDriver.Mode.REDACTED_READBACK, projectId);
        driver.hasAttached = true;
        driver.composerText = repo.loadWorkflowArtifacts(projectId).getJSONArray("chatgptAnimationPrompts").getString(0);
        String expected = driver.composerText;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), grantedController(),
            new FakeRichHandoff(repo), new FakeClipImporter(repo), 120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> {});
        assertEquals(outcome.waitingReason + " / " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(0, driver.setTextCalls);
        assertEquals(0, driver.pasteCalls);
        assertEquals(0, driver.pickerOpenCount);
        assertEquals(1, driver.generateClicks);
        assertEquals(expected, driver.submittedPrompts.get(0));
    }

    @Test
    public void privateReadback_roundTripRejectsPlaceholderIncompleteAndWrongText() throws Exception {
        String expected = "Duration: 4 seconds.\nAnimate भाई सुनो with exact text.";
        JSONObject item = new JSONObject().put("editable", true);
        FlowPromptReadback.capture(expected, "What do you want to make?", false).writeTo(item);
        assertFalse(item.has("text"));
        assertFalse(item.toString().contains(expected));
        UiElementInfo field = AccessibilityAutomationDriver.toElementsList(new JSONArray().put(item)).get(0);
        assertEquals("", field.text);
        assertEquals(expected.length(), UiCheckHelper.flowPromptEnteredLength(field));
        assertEquals("VERIFIED_EXACT", UiCheckHelper.verifyFlowPromptField(expected, field));
        assertEquals("VERIFIED_NORMALIZED", field.flowPromptReadback.verify(expected.replace("\n", "  ")));
        assertEquals("MISMATCH", field.flowPromptReadback.verify(expected.substring(0, expected.length() - 1)));
        assertEquals("MISMATCH", field.flowPromptReadback.verify(expected.replace("4 seconds", "8 seconds")));
        assertEquals("EMPTY", FlowPromptReadback.capture("What do you want to make?", "", false).verify(expected));
        assertEquals("EMPTY", FlowPromptReadback.capture(expected, "", true).verify(expected));
    }

    @Test
    public void productionQualityPolicy_selectsLandscapeThenGuardsExactPromptAndMovesAll4Scenes() throws Exception {
        String projectId = "proj-quality-landscape";
        ProjectRepository repo = createProject(projectId, 4, true);
        JSONArray originals = repo.loadWorkflowArtifacts(projectId).getJSONArray("chatgptAnimationPrompts");
        PromptScenarioDriver driver = new PromptScenarioDriver(PromptScenarioDriver.Mode.QUALITY_POLICY, projectId);
        driver.hasAttached = true;
        List<LiveDiagnostics> diags = new ArrayList<>();
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe(true)), grantedController(),
            new FakeRichHandoff(repo), new FakeClipImporter(repo), 120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals(outcome.waitingReason + " / " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(4, driver.generateClicks);
        assertEquals(1, Collections.frequency(driver.clickedIds, "orientation_landscape"));
        assertTrue(driver.clickedIds.indexOf("orientation_landscape") < driver.clickedIds.indexOf("generate_btn"));
        for (int i = 0; i < 4; i++) {
            assertEquals(FlowOutputQualityPolicy.guardedPrompt(originals.getString(i)), driver.submittedPrompts.get(i));
        }
        assertEquals(originals.toString(), repo.loadWorkflowArtifacts(projectId).getJSONArray("chatgptAnimationPrompts").toString());
        assertTrue(diags.stream().anyMatch(d -> FlowOutputQualityPolicy.LANDSCAPE.equals(d.flowAspectRatioStatus)));
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void productionQualityPolicy_unconfirmedLandscapeFillsPromptButNeverGenerates() throws Exception {
        String projectId = "proj-quality-unconfirmed";
        ProjectRepository repo = createProject(projectId, 1, true);
        PromptScenarioDriver driver = new PromptScenarioDriver(PromptScenarioDriver.Mode.QUALITY_UNCONFIRMED, projectId);
        driver.hasAttached = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe(true)), grantedController(),
            new FakeRichHandoff(repo), new FakeClipImporter(repo), 120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> {});
        assertEquals("FLOW_ASPECT_RATIO_NOT_VERIFIED", outcome.waitingReason);
        // Prompt typing itself does not submit a paid generation. It must finish even if
        // orientation cannot be verified; Generate is still strictly blocked.
        assertEquals(0, driver.generateClicks);
        assertTrue("Saved prompt is entered before orientation recovery", driver.setTextCalls > 0);
        assertEquals(FlowOutputQualityPolicy.guardedPrompt(
            repo.loadWorkflowArtifacts(projectId).getJSONArray("chatgptAnimationPrompts").getString(0)),
            driver.composerText);
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void nativeVeoSettingsTouchFallback_verifiesLandscapeAndGenerates() throws Exception {
        runNativeSettingsRecovery(PromptScenarioDriver.Mode.QUALITY_NATIVE_TOUCH, true);
    }

    @Test
    public void nativeVeoSettingsFalseSuccess_recoversWithTouch() throws Exception {
        runNativeSettingsRecovery(PromptScenarioDriver.Mode.QUALITY_NATIVE_SEMANTIC_NO_EFFECT, true);
    }

    @Test
    public void nativeLandscapeTouchWithoutSelection_neverGenerates() throws Exception {
        runNativeSettingsRecovery(PromptScenarioDriver.Mode.QUALITY_NATIVE_TOUCH_NO_EFFECT, false);
    }

    private void runNativeSettingsRecovery(PromptScenarioDriver.Mode mode, boolean shouldGenerate) throws Exception {
        String projectId = "proj-real-native-" + mode.name();
        ProjectRepository repo = createProject(projectId, 1, true);
        PromptScenarioDriver driver = new PromptScenarioDriver(mode, projectId);
        driver.hasAttached = true;
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe(true)), grantedController(),
            new FakeRichHandoff(repo), new FakeClipImporter(repo), 120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> {});
        if (shouldGenerate) {
            assertEquals(outcome.waitingReason + " / " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
            assertEquals(1, driver.generateClicks);
        } else {
            assertEquals("FLOW_ASPECT_RATIO_NOT_VERIFIED", outcome.waitingReason);
            assertEquals(0, driver.generateClicks);
        }
        assertEquals(1, driver.settingsTouches);
        assertEquals(1, driver.landscapeTouches);
        assertEquals(0, driver.pickerOpenCount);
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void nativeDarkSettingsSheet_recognizesSelectedRatioAndRejectsAmbiguousPair() {
        int[] l = {230,1900,340,1930}, r = {745,1900,855,1930};
        // Approximate screenshot tones: selected tile #28292b/white, inactive #202124/gray.
        FlowDownloadVisualControls.Pixels portrait = (x,y) -> {
            boolean glyph = y>=1900 && y<1930 && x%6<2;
            int gray = x<540 ? (glyph?128:32) : (glyph?235:40);
            return (gray<<16)|(gray<<8)|gray;
        };
        FlowDownloadVisualControls.Pixels landscape = (x,y) -> portrait.get(1080-x,y);
        FlowDownloadVisualControls.Pixels ambiguous = (x,y) -> 0x282828;
        assertEquals(2, FlowDownloadVisualControls.orientationPairSelection(portrait,1080,2400,l,r));
        assertEquals(1, FlowDownloadVisualControls.orientationPairSelection(landscape,1080,2400,l,r));
        assertEquals(0, FlowDownloadVisualControls.orientationPairSelection(ambiguous,1080,2400,l,r));
        assertFalse(FlowDownloadVisualControls.orientationPairGeometry(1080,2400,r,l));
    }

    @Test
    public void highDemandReusePrompt_retriesSameSceneThenDownloads() throws Exception {
        runHighDemandRecovery(PromptScenarioDriver.Mode.HIGH_DEMAND_REUSE_ONCE,2,1,"");
    }

    @Test
    public void highDemandDirectRetry_neverClicksGenerateTwice() throws Exception {
        runHighDemandRecovery(PromptScenarioDriver.Mode.HIGH_DEMAND_DIRECT_ONCE,1,1,"");
    }

    @Test
    public void highDemandPersistentFailure_stopsAtTwoRetries() throws Exception {
        runHighDemandRecovery(PromptScenarioDriver.Mode.HIGH_DEMAND_ALWAYS,3,2,"FLOW_HIGH_DEMAND_RETRY_LIMIT");
    }

    @Test
    public void highDemandAmbiguousRetry_neverClicksTwiceEvenOnResume() throws Exception {
        runHighDemandRecovery(PromptScenarioDriver.Mode.HIGH_DEMAND_RETRY_NO_EFFECT,1,1,"FLOW_RETRY_RESULT_UNCONFIRMED");
    }

    @Test
    public void otherGenerationFailure_isNotAutomaticallyRetried() throws Exception {
        runHighDemandRecovery(PromptScenarioDriver.Mode.HIGH_DEMAND_OTHER_FAILURE,1,0,"FLOW_GENERATION_FAILED");
    }

    private void runHighDemandRecovery(PromptScenarioDriver.Mode mode,int generateClicks,int retryClicks,String error) throws Exception {
        String id="proj-busy-"+mode.name();
        ProjectRepository repo=createProject(id,1,true);
        PromptScenarioDriver driver=new PromptScenarioDriver(mode,id);
        driver.hasAttached=true;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe(true)),grantedController(),new FakeRichHandoff(repo),
            new FakeClipImporter(repo),120L,600L,600L,10L,true) {
            @Override long highDemandDelayMillis(int retry){return 0L;}
        };
        StepOutcome outcome=automation.execute(id,0,d->{});
        if(error.isEmpty()) assertEquals(outcome.waitingReason+" / "+outcome.detail,StepOutcome.Type.COMPLETED,outcome.type);
        else assertEquals(error,outcome.waitingReason);
        assertEquals(generateClicks,driver.generateClicks);
        assertEquals(retryClicks,driver.highDemandRetries);
        if("FLOW_RETRY_RESULT_UNCONFIRMED".equals(error)) {
            StepOutcome resumed=automation.execute(id,1,d->{});
            assertEquals(error,resumed.waitingReason);
            assertEquals(retryClicks,driver.highDemandRetries);
            assertEquals(generateClicks,driver.generateClicks);
        }
        assertEquals(0,driver.pickerOpenCount);
        assertFalse(driver.clickedIds.contains("new_project_btn"));
        assertNoProtectedSettingTouched(driver);
    }

    @Test
    public void highDemandCooldown_survivesInterruptAndResumeWithoutDuplicateGeneration() throws Exception {
        String id="proj-busy-resume";
        ProjectRepository repo=createProject(id,1,true);
        PromptScenarioDriver driver=new PromptScenarioDriver(PromptScenarioDriver.Mode.HIGH_DEMAND_REUSE_ONCE,id);
        driver.hasAttached=true;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe(true)),grantedController(),new FakeRichHandoff(repo),
            new FakeClipImporter(repo),120L,600L,600L,10L,true);
        StepOutcome first;
        try {
            first=automation.execute(id,0,d->{
                if("WAITING_FLOW_HIGH_DEMAND".equals(d.currentAction)) Thread.currentThread().interrupt();
            });
        } finally {Thread.interrupted();}
        assertEquals("TASK_INTERRUPTED",first.waitingReason);
        assertEquals(FlowGenerationFailure.COOLDOWN,repo.loadWorkflowArtifacts(id).optString("googleFlowStage"));
        assertEquals(1,driver.generateClicks);
        assertEquals(0,driver.highDemandRetries);
        repo.updateWorkflowArtifacts(id,data->data.put("googleFlowHighDemandRetryDueAtMs",System.currentTimeMillis()-1));
        StepOutcome resumed=automation.execute(id,1,d->{});
        assertEquals(resumed.waitingReason+" / "+resumed.detail,StepOutcome.Type.COMPLETED,resumed.type);
        assertEquals(2,driver.generateClicks);
        assertEquals(1,driver.highDemandRetries);
    }

    @Test
    public void highDemandCooldown_homeOnlyOldProjects_rebuildsSameSceneAfterDeadline() throws Exception {
        String id="proj-busy-home-rebuild";
        ProjectRepository repo=createProject(id,1,true);
        PromptScenarioDriver driver=new PromptScenarioDriver(PromptScenarioDriver.Mode.HIGH_DEMAND_HOME_REBUILD,id);
        driver.hasAttached=true;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe(true)),grantedController(),new FakeRichHandoff(repo),
            new FakeClipImporter(repo),120L,600L,600L,10L,true);
        try {
            StepOutcome first=automation.execute(id,0,d->{
                if("WAITING_FLOW_HIGH_DEMAND".equals(d.currentAction)) Thread.currentThread().interrupt();
            });
            assertEquals("TASK_INTERRUPTED",first.waitingReason);
        } finally {Thread.interrupted();}
        driver.screen=PromptScenarioDriver.Screen.FLOW_HOME;
        driver.hasAttached=false;
        repo.updateWorkflowArtifacts(id,data->data.put("googleFlowHighDemandRetryDueAtMs",System.currentTimeMillis()-1));
        StepOutcome resumed=automation.execute(id,1,d->{});
        assertEquals(resumed.waitingReason+" / "+resumed.detail,StepOutcome.Type.COMPLETED,resumed.type);
        assertEquals(2,driver.generateClicks);
        assertEquals(0,driver.highDemandRetries);
        assertEquals(1,java.util.Collections.frequency(driver.clickedIds,"new_project_btn"));
        assertEquals(1,driver.pickerOpenCount);
        assertEquals(driver.submittedPrompts.get(0),driver.submittedPrompts.get(1));
        assertEquals(1,repo.loadWorkflowArtifacts(id).optInt("googleFlowHighDemandRetryCount"));
    }

    @Test
    public void highDemandActionPending_homeNeverStartsUnknownPaidRetry() throws Exception {
        String id="proj-busy-home-uncertain";
        ProjectRepository repo=createProject(id,1,true);
        PromptScenarioDriver driver=new PromptScenarioDriver(PromptScenarioDriver.Mode.HIGH_DEMAND_RETRY_NO_EFFECT,id);
        driver.hasAttached=true;
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe(true)),grantedController(),new FakeRichHandoff(repo),
            new FakeClipImporter(repo),120L,600L,600L,10L,true) {
            @Override long highDemandDelayMillis(int retry){return 0L;}
        };
        assertEquals("FLOW_RETRY_RESULT_UNCONFIRMED",automation.execute(id,0,d->{}).waitingReason);
        driver.screen=PromptScenarioDriver.Screen.FLOW_HOME;
        assertEquals("FLOW_RETRY_RESULT_UNCONFIRMED",automation.execute(id,1,d->{}).waitingReason);
        assertEquals(1,driver.generateClicks);
        assertEquals(1,driver.highDemandRetries);
        assertFalse(driver.clickedIds.contains("new_project_btn"));
    }

    @Test
    public void missingGeneratedProject_oldUnrelatedRows_waitThenExplicitSceneRetryWorks() throws Exception {
        String id="proj-missing-home";
        ProjectRepository repo=createProject(id,1,true);
        PromptScenarioDriver driver=new PromptScenarioDriver(PromptScenarioDriver.Mode.QUALITY_POLICY,id);
        driver.screen=PromptScenarioDriver.Screen.FLOW_HOME;
        repo.updateWorkflowArtifacts(id,data->{
            data.put("googleFlowStage","VIDEO_LIBRARY_OPEN");
            data.put("googleFlowStageScene",1);
            data.put("googleFlowGenerationRequestedAtMs",System.currentTimeMillis());
            data.put("googleFlowGenerationProjectTitle","Dec 19, 11:20 pm");
            data.put("googleFlowGenerationProjectTitleScene",1);
            data.put("googleFlowHighDemandRetryScene",1);
            data.put("googleFlowHighDemandRetryCount",2);
        });
        GoogleFlowStepAutomation automation=new GoogleFlowStepAutomation(repo,driver,
            new ArtifactVerifier(new FakeMediaProbe(true)),grantedController(),new FakeRichHandoff(repo),
            new FakeClipImporter(repo),120L,600L,600L,10L,true);
        StepOutcome waiting=automation.execute(id,0,d->{});
        assertEquals("FLOW_GENERATED_PROJECT_NOT_FOUND",waiting.waitingReason);
        assertEquals(0,driver.generateClicks);
        assertFalse(driver.clickedIds.contains("new_project_btn"));
        assertTrue(GoogleFlowSceneModels.prepareSceneRetry(repo,id,1));
        assertFalse(repo.loadWorkflowArtifacts(id).has("googleFlowHighDemandRetryCount"));
        StepOutcome retried=automation.execute(id,1,d->{});
        assertEquals(retried.waitingReason+" / "+retried.detail,StepOutcome.Type.COMPLETED,retried.type);
        assertEquals(1,driver.generateClicks);
        assertEquals(1,java.util.Collections.frequency(driver.clickedIds,"new_project_btn"));
        assertEquals(1,driver.pickerOpenCount);
    }

    @Test
    public void highDemandPolicy_requiresFailureAndExactBusyMessage() {
        List<UiElementInfo> onlyBusy=Arrays.asList(el("busy","TextView","",
            "Flow is experiencing high demand. Please try again in a few minutes.","",false,false,false,true,125,1340,955,1410));
        assertFalse(FlowGenerationFailure.isHighDemand(onlyBusy));
        assertEquals(FlowGenerationFailure.BUSY,FlowGenerationFailure.visualLabel("Flow is experiencing high demand. Please try again in a few"));
        assertEquals(FlowGenerationFailure.FAILED,FlowGenerationFailure.visualLabel("Generation failed. You will be refunded for this generation."));
    }

    @Test
    public void flowOutputPolicy_rejectsPortraitAndPreservesOriginalPrompt() throws Exception {
        assertTrue(FlowOutputQualityPolicy.isLandscape16By9(1280, 720));
        assertTrue(FlowOutputQualityPolicy.isLandscape16By9(1920, 1080));
        assertFalse(FlowOutputQualityPolicy.isLandscape16By9(720, 1280));
        assertFalse(FlowOutputQualityPolicy.isLandscape16By9(1080, 1080));
        File sample = tempFolder.newFile("probe.mp4");
        Files.write(sample.toPath(), "video sample".getBytes(StandardCharsets.UTF_8));
        String sha = ProjectRepository.computeSha256Hex(sample);
        assertEquals("FLOW_CLIP_ASPECT_RATIO_MISMATCH",
            new ArtifactVerifier(new FakeMediaProbe()).verifyFlowLandscapeClipFile(sample, sha).status);
        assertTrue(new ArtifactVerifier(new FakeMediaProbe(true)).verifyFlowLandscapeClipFile(sample, sha).verified);
        String original = "Animate भाई सुनो...";
        String guarded = FlowOutputQualityPolicy.guardedPrompt(original);
        assertTrue(guarded.endsWith(original));
        assertTrue(guarded.contains("no human/synthetic voice"));
        assertTrue(guarded.contains("do NOT render, redraw, retype"));
        assertTrue(guarded.contains("16:9 landscape"));
    }

    private ProjectRepository createProject(String projectId, int sceneCount, boolean markImageAttached) throws Exception {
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
            anims.put("Animate scene " + i + " with smooth cinematic motion and slow camera push on भाई सुनो character");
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
            data.put("googleFlowSceneCheckpoint",
                markImageAttached ? GoogleFlowStepAutomation.CHECKPOINT_IMAGE_ATTACHED : GoogleFlowStepAutomation.CHECKPOINT_COMPOSER_READY);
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

    private static void assertNoProtectedSettingTouched(PromptScenarioDriver driver) {
        for (String id : driver.clickedIds) {
            assertFalse("Must NEVER touch protected Flow setting: " + id,
                id.contains("duration") || id.contains("dur_") || id.contains("ratio_")
                    || id.contains("model_") || id.contains("out_"));
        }
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        private final boolean landscape;
        FakeMediaProbe() { this(false); }
        FakeMediaProbe(boolean landscape) { this.landscape = landscape; }
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1080, 1920, "image/jpeg", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 5000L, landscape ? 1920 : 1080, landscape ? 1080 : 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeRichHandoff implements GoogleFlowStepAutomation.RichImageHandoffBridge {
        FakeRichHandoff(ProjectRepository repo) {}

        @Override public android.net.Uri publishSceneImage(File source, int sceneNumber) { return null; }

        @Override
        public PublishResult publishSceneImageRich(File source, String projectId, int sceneNumber, PublishResult prior)
            throws IOException {
            String sha = ProjectRepository.computeSha256Hex(source);
            String folderSeg = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String folder = "Pictures/JARVIS_Flow/" + folderSeg;
            String name = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".jpg");
            String uri = "content://media/external/images/media/" + (400000L + sceneNumber);
            return new PublishResult(
                null, uri, 400000L + sceneNumber, name, folder, folderSeg,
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
                Files.write(target.toPath(), ("mp4-flow-prompt-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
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

    private static final class PromptScenarioDriver implements AutomationDriver {
        enum Mode {
            QUALITY_POLICY,
            QUALITY_UNCONFIRMED,
            QUALITY_NATIVE_TOUCH,
            QUALITY_NATIVE_TOUCH_NO_EFFECT,
            QUALITY_NATIVE_SEMANTIC_NO_EFFECT,
            HIGH_DEMAND_REUSE_ONCE,
            HIGH_DEMAND_HOME_REBUILD,
            HIGH_DEMAND_DIRECT_ONCE,
            HIGH_DEMAND_ALWAYS,
            HIGH_DEMAND_RETRY_NO_EFFECT,
            HIGH_DEMAND_OTHER_FAILURE,
            REDACTED_READBACK,
            NORMAL_SET_TEXT,
            SET_TEXT_FAILS_PASTE_SUCCEEDS,
            SET_TEXT_TRUNCATES_PASTE_SUCCEEDS,
            KEYBOARD_BLOCKS_UNTIL_DISMISSED,
            UNCONFIRMED_GENERATION_SCREEN
        }

        private enum Screen {
            FLOW_COMPOSER,
            FLOW_HOME,
            PICKER_PROJECT_FOLDER,
            FLOW_GENERATING,
            FLOW_FAILED,
            FLOW_VIDEO_READY
        }

        private final Mode mode;
        private final String projectFolder;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedIds = new ArrayList<>();
        final List<String> submittedPrompts = new ArrayList<>();
        int pickerOpenCount = 0;
        int pasteCalls = 0;
        int setTextCalls = 0;
        int keyboardDismissCalls = 0;
        int generateClicks = 0;
        int settingsTouches = 0;
        int landscapeTouches = 0;
        int highDemandRetries = 0;

        Screen screen = Screen.FLOW_COMPOSER;
        int activeScene = 1;
        boolean hasAttached = false;
        boolean keyboardOpen = true;
        boolean composerFieldFocused = false;
        boolean settingsOpen = false;
        boolean landscape = false;
        String composerText = "What do you want to make?"; // Exact Android 16 placeholder initially!
        int genTicks = 0;

        PromptScenarioDriver(Mode mode, String projectId) {
            this.mode = mode;
            this.projectFolder = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean supportsFlowOutputQualityPolicy() {
            return mode == Mode.QUALITY_POLICY || mode == Mode.QUALITY_UNCONFIRMED || nativeTouchMode() || highDemandMode();
        }
        private boolean highDemandMode() {
            return mode.name().startsWith("HIGH_DEMAND_");
        }
        private boolean nativeTouchMode() {
            return mode == Mode.QUALITY_NATIVE_TOUCH || mode == Mode.QUALITY_NATIVE_TOUCH_NO_EFFECT
                || mode == Mode.QUALITY_NATIVE_SEMANTIC_NO_EFFECT;
        }
        @Override public boolean isKeyboardVisible() { return keyboardOpen; }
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
                else if (highDemandMode() && (mode == Mode.HIGH_DEMAND_ALWAYS || mode == Mode.HIGH_DEMAND_RETRY_NO_EFFECT
                    || mode == Mode.HIGH_DEMAND_OTHER_FAILURE || (highDemandRetries==0
                    && (mode!=Mode.HIGH_DEMAND_HOME_REBUILD || generateClicks==1)))) screen=Screen.FLOW_FAILED;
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
                case FLOW_HOME:
                    els.add(el("flow_brand","TextView","","Google Flow","",false,false,false,true,40,130,440,220));
                    els.add(el("projects_heading","TextView","","Projects","",false,false,false,true,40,850,340,960));
                    els.add(el("new_project_btn","Button","New","+ New","",true,false,false,true,803,844,1040,965));
                    els.add(el("old_project_1","TextView","","Dec 07, 11:55 am","",true,false,false,true,360,1040,730,1180));
                    els.add(el("old_project_2","TextView","","Dec 06, 10:59 am","",true,false,false,true,360,1300,730,1440));
                    break;
                case FLOW_COMPOSER:
                    els.add(el("new_project_btn", "Button", "New", "+ New", "", true, false, false, true, 780, 120, 1020, 210));
                    els.add(el("mode_video", "Button", "Video selected", "Video", "", true, false, false, true, 60, 960, 260, 1040));
                    // Protected settings that must NEVER be touched
                    els.add(el("dur_8s", "Button", "8s", "8s", "", true, false, false, true, 280, 960, 390, 1040));
                    if (supportsFlowOutputQualityPolicy()) {
                        if (nativeTouchMode()) {
                            // Real native screenshot: no view id, model/count text on a combined chip.
                            els.add(el("", "TextView", "", "Veo 3.1 - Lite x1", "",
                                false, false, false, true, 539, 1297, 887, 1416));
                        } else {
                            els.add(el("generation_settings", "Button", "Veo 3.1 Lite, " + (landscape ? "16:9" : "9:16"), "", "",
                                true, false, false, true, 550, 1260, 850, 1380));
                        }
                        if (settingsOpen) {
                            els.add(new UiElementInfo("orientation_landscape", "RadioButton", "Landscape", "16:9", "",
                                true, false, false, true, 100, 490, 450, 650, false, null, landscape, landscape,
                                landscape ? "Selected" : "Not selected"));
                            els.add(new UiElementInfo("orientation_portrait", "RadioButton", "Portrait", "9:16", "",
                                true, false, false, true, 480, 490, 820, 650, false, null, !landscape, !landscape,
                                !landscape ? "Selected" : "Not selected"));
                        }
                    } else {
                        els.add(el("ratio_916", "Button", "9:16", "9:16", "", true, false, false, true, 410, 960, 530, 1040));
                        els.add(el("model_veo", "Button", "Veo 3", "Veo 3", "", true, false, false, true, 550, 960, 710, 1040));
                    }
                    els.add(el("out_2x", "Button", "2x", "2x", "", true, false, false, true, 730, 960, 830, 1040));
                    els.add(el("add_media_btn", "ImageButton", "Add media", "", "", true, false, false, true, 60, 1260, 180, 1380));
                    if (hasAttached) {
                        els.add(el("attached_thumb", "ImageView", "Attached image भाई सुनो", "", "", true, false, false, true, 60, 720, 300, 940));
                        els.add(el("remove_media_btn", "ImageButton", "Remove media", "", "", true, false, false, true, 240, 720, 310, 790));
                    }
                    // Real Compose prompt box showing placeholder until real text is inserted
                    if (mode == Mode.REDACTED_READBACK || supportsFlowOutputQualityPolicy()) {
                        // Exercise the same serialization and parser as a real device; text remains blank.
                        try {
                            JSONObject item = new JSONObject()
                                .put("viewId", "flow_prompt_input").put("className", "EditText")
                                .put("contentDesc", "Prompt").put("hintText", "What do you want to make?")
                                .put("editable", true).put("clickable", true).put("enabled", true)
                                .put("left", 60).put("top", 1080).put("right", 860).put("bottom", 1220);
                            FlowPromptReadback.capture(composerText, "What do you want to make?", false).writeTo(item);
                            els.addAll(AccessibilityAutomationDriver.toElementsList(new JSONArray().put(item)));
                        } catch (org.json.JSONException e) {
                            throw new AssertionError(e);
                        }
                    } else {
                        els.add(el("flow_prompt_input", "EditText", "Prompt",
                            composerText, "What do you want to make?",
                            true, true, false, true, 60, 1080, 860, 1220));
                    }
                    // Generate arrow stays DISABLED while empty/placeholder OR while stuck keyboard blocks it
                    boolean hasRealPrompt = !UiCheckHelper.isFlowPromptPlaceholderText(composerText, "")
                        && composerText.length() > 25;
                    boolean genEnabled = hasAttached && hasRealPrompt
                        && !(mode == Mode.KEYBOARD_BLOCKS_UNTIL_DISMISSED && keyboardOpen);
                    els.add(el("generate_btn", "ImageButton", "Generate", "", "",
                        true, false, false, genEnabled, 900, 1100, 1040, 1240));
                    break;
                case PICKER_PROJECT_FOLDER:
                    els.add(el("title_proj", "TextView", projectFolder, projectFolder, "", false, false, false, true, 160, 90, 700, 170));
                    String name = GoogleFlowImageHandoff.buildDisplayName(activeScene, ".jpg");
                    els.add(el("canonical_scene_img", "ImageView", name, "", "", true, false, false, true, 40, 300, 360, 620));
                    break;
                case FLOW_GENERATING:
                    if (mode != Mode.UNCONFIRMED_GENERATION_SCREEN) {
                        els.add(el("gen_spinner", "TextView", "Generating video...", "Generating video...", "", false, false, false, true, 100, 800, 900, 950));
                    } else {
                        // Simulate slow Compose transition that doesn't show "Generating" immediately
                        els.add(el("flow_status", "TextView", "Processing", "Processing", "", false, false, false, true, 100, 800, 900, 950));
                    }
                    break;
                case FLOW_FAILED:
                    els.add(el("failure_title","TextView","","Generation failed","",false,false,false,true,180,125,610,220));
                    els.add(el("failure_refund","TextView","","Generation failed. You will be refunded for this generation.","",
                        false,false,false,true,120,1220,960,1300));
                    els.add(el("failure_busy","TextView","",mode==Mode.HIGH_DEMAND_OTHER_FAILURE?"Your request was rejected.":
                        "Flow is experiencing high demand. Please try again in a few minutes.","",
                        false,false,false,true,125,1340,955,1410));
                    // Actual failed detail icon is an unlabeled clickable square with a curved arrow.
                    els.add(el("","ImageButton","","","",true,false,false,true,940,1430,1060,1550));
                    break;
                case FLOW_VIDEO_READY:
                    els.add(el("download_btn", "Button", "Download", "Download", "", true, false, false, true, 400, 1500, 700, 1620));
                    break;
            }
            return els;
        }

        @Override
        public ActionOutcome dismissTargetKeyboard(String targetAlias) {
            keyboardDismissCalls++;
            keyboardOpen = false;
            seq.incrementAndGet();
            return ActionOutcome.success("KEYBOARD_DISMISSED", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextCalls++;
            if (!"flow_prompt_input".equals(viewId)) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
            }
            composerFieldFocused = true;
            if (mode == Mode.SET_TEXT_FAILS_PASTE_SUCCEEDS) {
                return ActionOutcome.error("SET_TEXT_FAILED", "Compose BasicTextField rejected ACTION_SET_TEXT", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (mode == Mode.SET_TEXT_TRUNCATES_PASTE_SUCCEEDS) {
                composerText = inputText.substring(0, Math.min(18, inputText.length()));
                seq.incrementAndGet();
                return ActionOutcome.success("ok_truncated", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            composerText = inputText;
            seq.incrementAndGet();
            return ActionOutcome.success("ok", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome focusAndPasteText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            pasteCalls++;
            if (!"flow_prompt_input".equals(viewId)) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
            }
            composerFieldFocused = true;
            // Real clipboard paste clears partial text before inserting full text -> zero duplication
            composerText = inputText;
            seq.incrementAndGet();
            return ActionOutcome.success("CLIPBOARD_PASTE_OK", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedIds.add(viewId);
            seq.incrementAndGet();
            if ("new_project_btn".equals(viewId) && screen==Screen.FLOW_HOME) {
                screen=Screen.FLOW_COMPOSER;
                composerText="What do you want to make?";
                hasAttached=false;
                landscape=false;
                keyboardOpen=false;
                return ActionOutcome.success("new project",getVerifiedPackage(targetAlias));
            }
            if (nativeTouchMode() && "Veo 3.1 - Lite x1".equals(text)) {
                return mode == Mode.QUALITY_NATIVE_SEMANTIC_NO_EFFECT
                    ? ActionOutcome.success("no transition", JarvisAccessibilityService.PKG_GOOGLE_FLOW)
                    : ActionOutcome.error("ACTION_FAILED", "native text action rejected", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("generation_settings".equals(viewId)) {
                settingsOpen = true;
                return ActionOutcome.success("settings", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("orientation_landscape".equals(viewId)) {
                if (nativeTouchMode()) return ActionOutcome.error("ACTION_FAILED", "native radio action rejected", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                if (mode == Mode.QUALITY_POLICY || highDemandMode()) landscape = true;
                return ActionOutcome.success("landscape tap", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("add_media_btn".equals(viewId)) {
                pickerOpenCount++;
                screen = Screen.PICKER_PROJECT_FOLDER;
                return ActionOutcome.success("picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("canonical_scene_img".equals(viewId)) {
                hasAttached = true;
                composerText = "What do you want to make?";
                keyboardOpen = true;
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("selected", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("generate_btn".equals(viewId)) {
                if (supportsFlowOutputQualityPolicy()) {
                    assertTrue("Generate must wait for confirmed landscape and closed settings", landscape && !settingsOpen);
                }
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
                keyboardOpen = true;
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("dl", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", viewId, "");
        }

        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.success("ok", getVerifiedPackage(t)); }
        @Override public ActionOutcome goBack(String t) {
            if (settingsOpen) {
                settingsOpen = false;
                return ActionOutcome.success("settings closed", getVerifiedPackage(t));
            }
            if (keyboardOpen) {
                keyboardOpen = false;
                return ActionOutcome.success("kb_back", getVerifiedPackage(t));
            }
            return ActionOutcome.success("back", getVerifiedPackage(t));
        }
        @Override public ActionOutcome tapAt(float x, float y, String t) {
            if (highDemandMode() && screen==Screen.FLOW_FAILED && x>=940 && x<=1060 && y>=1430 && y<=1550) {
                highDemandRetries++;
                if (mode==Mode.HIGH_DEMAND_RETRY_NO_EFFECT) return ActionOutcome.success("no transition",getVerifiedPackage(t));
                if (mode==Mode.HIGH_DEMAND_DIRECT_ONCE) {genTicks=3;screen=Screen.FLOW_GENERATING;}
                else screen=Screen.FLOW_COMPOSER;
                return ActionOutcome.success("retry",getVerifiedPackage(t));
            }
            if (nativeTouchMode() && screen == Screen.FLOW_COMPOSER) {
                if (!settingsOpen && x >= 539 && x <= 887 && y >= 1297 && y <= 1416) {
                    settingsTouches++;
                    settingsOpen = true;
                } else if (settingsOpen && x >= 100 && x <= 450 && y >= 490 && y <= 650) {
                    landscapeTouches++;
                    if (mode != Mode.QUALITY_NATIVE_TOUCH_NO_EFFECT) landscape = true;
                }
            }
            return ActionOutcome.success("tap", getVerifiedPackage(t));
        }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("UNSUPPORTED", "", ""); }
        @Override public ActionOutcome verifyFlowAttachmentVisualMatch(String path, String sha) {
            return ActionOutcome.success("MATCH (score=0.96)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }
    }
}
