package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM unit tests verifying automatic ChatGPT JSON parsing, normalization, corrective retries,
 * multi-scene continuation without user copy/paste or Confirm Step, and preservation of original
 * script, voice-over audio, and Google Flow duration-selector exclusion.
 */
public class ChatGptAutoPromptHandoffTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void promptGenerationWorkflowStepsDoNotRequireManualConfirmation() {
        assertFalse(
            "Step 4 should not pause for manual Confirm Step",
            ProductionStepType.CHATGPT_IMAGE_PROMPT_GENERATION.requiresUserConfirmation
        );
        assertFalse(
            "Step 5 should not pause for manual Confirm Step",
            ProductionStepType.CHATGPT_ANIMATION_PROMPT_GENERATION.requiresUserConfirmation
        );
    }

    @Test
    public void fencedJsonAndMissingDurationCompleteStep5AutomaticallyWithoutDurationSelector() throws Exception {
        ProjectRepository repo = createProject("proj_fenced_anim", 2);
        RecordingDriver driver = new RecordingDriver();

        String s1Fenced = "Here is Scene 1:\n```json\n"
            + "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Slow zoom on glowing golden sun core.\"}]}\n"
            + "```";
        String s2Fenced = "```json\n"
            + "{\"prompts\":[{\"scene_number\":2,\"duration_seconds\":null,\"prompt\":\"Gentle orbit pan around Earth magnetic field.\"}]}\n"
            + "```";

        enqueueSceneSubmission(driver, "", s1Fenced);
        enqueueSceneSubmission(driver, s1Fenced, s1Fenced + "\n" + s2Fenced);

        StepOutcome outcome = executeUntilFinished(repo, driver, "proj_fenced_anim", false);

        assertEquals("Unexpected handoff outcome: " + outcome.type + " / " + outcome.waitingReason + " / " + outcome.detail, StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(2, driver.setTextValues.size());
        assertFalse(driver.setTextValues.get(0).contains("duration_seconds"));
        assertFalse(driver.setTextValues.get(1).contains("duration_seconds"));

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_fenced_anim");
        assertTrue(artifacts.optBoolean("chatgptAnimationPromptsVerified", false));
        JSONArray prompts = artifacts.optJSONArray("chatgptAnimationPrompts");
        assertEquals(2, prompts.length());
        assertEquals(
            "Duration: 4 seconds.\nSlow zoom on glowing golden sun core.",
            prompts.getString(0)
        );
        assertEquals(
            "Duration: 4 seconds.\nGentle orbit pan around Earth magnetic field.",
            prompts.getString(1)
        );

        JSONArray normalizedArr = artifacts.optJSONArray("chatgptAnimationPromptsNormalized");
        assertEquals(2, normalizedArr.length());
        assertEquals(4, normalizedArr.getJSONObject(0).getJSONArray("prompts").getJSONObject(0).getInt("duration_seconds"));
        assertEquals(4, normalizedArr.getJSONObject(1).getJSONArray("prompts").getJSONObject(0).getInt("duration_seconds"));
    }

    @Test
    public void malformedJsonTriggersAutomaticCorrectiveRepromptAndRecoversCleanly() throws Exception {
        ProjectRepository repo = createProject("proj_malformed_recover", 1);
        RecordingDriver driver = new RecordingDriver();

        String broken = "```json\n{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Broken truncated";
        String repaired = "{\"prompts\":[{\"scene_number\":1,\"duration_seconds\":4,\"prompt\":\"Clean 16:9 sunrise diagram.\"}]}";

        // Initial submission -> broken JSON
        enqueueSceneSubmission(driver, "", broken);
        // Immediate re-capture retry -> still broken JSON
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", broken));
        // Automatic corrective re-prompt -> repaired valid JSON
        enqueueCorrectionSubmission(driver, broken, broken + "\n" + repaired);

        StepOutcome outcome = executeUntilFinished(repo, driver, "proj_malformed_recover", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(2, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(1).toLowerCase(java.util.Locale.ROOT).contains("correction required"));
        assertTrue(driver.setTextValues.get(1).contains("Scene 1"));

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_malformed_recover");
        assertTrue(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        assertEquals("Clean 16:9 sunrise diagram.", artifacts.getJSONArray("chatgptImagePrompts").getString(0));
    }

    @Test
    public void multiplePromptItemsTriggerAutomaticCorrectiveRepromptAndRecover() throws Exception {
        ProjectRepository repo = createProject("proj_multi_recover", 1);
        RecordingDriver driver = new RecordingDriver();

        String multiItem = "{\"prompts\":["
            + "{\"scene_number\":1,\"prompt\":\"First item.\"},"
            + "{\"scene_number\":2,\"prompt\":\"Second item.\"}]}";
        String fixedSingle = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Single verified Scene 1 visual.\"}]}";

        enqueueSceneSubmission(driver, "", multiItem);
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", multiItem));
        enqueueCorrectionSubmission(driver, multiItem, multiItem + "\n" + fixedSingle);

        StepOutcome outcome = executeUntilFinished(repo, driver, "proj_multi_recover", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(2, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(1).toLowerCase(java.util.Locale.ROOT).contains("multiple_prompt_items"));

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_multi_recover");
        assertEquals(1, artifacts.getJSONArray("chatgptImagePrompts").length());
        assertEquals("Single verified Scene 1 visual.", artifacts.getJSONArray("chatgptImagePrompts").getString(0));
    }

    @Test
    public void sceneNumberMismatchTriggersAutomaticCorrectiveRepromptAndRecover() throws Exception {
        ProjectRepository repo = createProject("proj_mismatch_recover", 2);
        RecordingDriver driver = new RecordingDriver();

        String scene1Ok = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Scene 1 clean diagram.\"}]}";
        String wrongScene2 = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Wrong scene number repeated.\"}]}";
        String fixedScene2 = "{\"prompts\":[{\"scene_number\":2,\"duration_seconds\":4,\"prompt\":\"Scene 2 correct visual.\"}]}";

        // Scene 1 succeeds directly
        enqueueSceneSubmission(driver, "", scene1Ok);
        // Scene 2 first gets scene_number=1 -> re-capture still wrong -> auto-corrective re-prompt -> scene_number=2
        enqueueSceneSubmission(driver, scene1Ok, scene1Ok + "\n" + wrongScene2);
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1Ok + "\n" + wrongScene2));
        enqueueCorrectionSubmission(driver, scene1Ok + "\n" + wrongScene2, scene1Ok + "\n" + wrongScene2 + "\n" + fixedScene2);

        StepOutcome outcome = executeUntilFinished(repo, driver, "proj_mismatch_recover", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(3, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(2).toLowerCase(java.util.Locale.ROOT).contains("scene_number_mismatch"));

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_mismatch_recover");
        assertTrue(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        JSONArray prompts = artifacts.getJSONArray("chatgptImagePrompts");
        assertEquals(2, prompts.length());
        assertEquals("Scene 1 clean diagram.", prompts.getString(0));
        assertEquals("Scene 2 correct visual.", prompts.getString(1));
    }

    @Test
    public void unrecoverableInvalidJsonFailsWithoutScenePromptJsonInvalidOrManualCopyPaste() throws Exception {
        ProjectRepository repo = createProject("proj_unrecoverable", 1);
        RecordingDriver driver = new RecordingDriver();

        String bad1 = "{\"prompts\":[{\"scene_number\":99,\"prompt\":\"Wrong\"}]}";
        String bad2 = "{\"prompts\":[{\"scene_number\":88,\"prompt\":\"Still wrong\"}]}";
        String bad3 = "{\"prompts\":[{\"scene_number\":77,\"prompt\":\"Still mismatched\"}]}";

        enqueueSceneSubmission(driver, "", bad1);
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", bad1));
        enqueueCorrectionSubmission(driver, bad1, bad1 + "\n" + bad2);
        enqueueCorrectionSubmission(driver, bad1 + "\n" + bad2, bad1 + "\n" + bad2 + "\n" + bad3);

        StepOutcome outcome = executeUntilFinished(repo, driver, "proj_unrecoverable", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("SCENE_PROMPT_JSON_INVALID", outcome.waitingReason);
        assertTrue(outcome.detail.contains("SCENE_NUMBER_MISMATCH"));
        assertFalse(outcome.waitingActionHint.contains("Confirm Step"));
        assertEquals(3, driver.setTextValues.size()); // 1 initial + 2 corrective retries
        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_unrecoverable");
        JSONArray savedPrompts = artifacts.optJSONArray("chatgptImagePrompts");
        assertTrue(savedPrompts == null || savedPrompts.length() == 0);
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
    }

    @Test
    public void multiSceneImageAndAnimationHandoffPreservesOriginalScriptAndVoiceOverAudio() throws Exception {
        ProjectRepository repo = createProject("proj_preserve_all", 3);
        ProjectResult before = repo.loadProject("proj_preserve_all");
        String originalScript = before.project.originalScript;
        String originalAudioSha = before.project.voiceOverSha256;

        RecordingDriver imageDriver = new RecordingDriver();
        String i1 = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Image 1\"}]}";
        String i2 = "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Image 2\"}]}";
        String i3 = "{\"prompts\":[{\"scene_number\":3,\"prompt\":\"Image 3\"}]}";
        enqueueSceneSubmission(imageDriver, "", i1);
        enqueueSceneSubmission(imageDriver, i1, i1 + "\n" + i2);
        enqueueSceneSubmission(imageDriver, i1 + "\n" + i2, i1 + "\n" + i2 + "\n" + i3);

        StepOutcome imageOutcome = executeUntilFinished(repo, imageDriver, "proj_preserve_all", true);
        assertEquals("Image handoff failed: " + imageOutcome.type + " / " + imageOutcome.waitingReason + " / " + imageOutcome.detail, StepOutcome.Type.COMPLETED, imageOutcome.type);

        RecordingDriver animDriver = new RecordingDriver();
        String a1 = "```json\n{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Anim 1\"}]}\n```";
        String a2 = "```json\n{\"prompts\":[{\"scene_number\":2,\"duration_seconds\":6,\"prompt\":\"Anim 2\"}]}\n```";
        String a3 = "```json\n{\"prompts\":[{\"scene_number\":3,\"prompt\":\"Anim 3\"}]}\n```";
        enqueueSceneSubmission(animDriver, i1 + "\n" + i2 + "\n" + i3, i1 + "\n" + i2 + "\n" + i3 + "\n" + a1);
        enqueueSceneSubmission(animDriver, i1 + "\n" + i2 + "\n" + i3 + "\n" + a1, i1 + "\n" + i2 + "\n" + i3 + "\n" + a1 + "\n" + a2);
        enqueueSceneSubmission(animDriver, i1 + "\n" + i2 + "\n" + i3 + "\n" + a1 + "\n" + a2, i1 + "\n" + i2 + "\n" + i3 + "\n" + a1 + "\n" + a2 + "\n" + a3);

        StepOutcome animOutcome = executeUntilFinished(repo, animDriver, "proj_preserve_all", false);
        assertEquals("Animation handoff failed: " + animOutcome.type + " / " + animOutcome.waitingReason + " / " + animOutcome.detail, StepOutcome.Type.COMPLETED, animOutcome.type);
        assertEquals("Each animation scene must be submitted, not reused from image history",
            3, animDriver.setTextValues.size());

        ProjectResult after = repo.loadProject("proj_preserve_all");
        assertEquals(originalScript, after.project.originalScript);
        assertEquals(originalAudioSha, after.project.voiceOverSha256);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_preserve_all");
        assertTrue(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        assertTrue(artifacts.optBoolean("chatgptAnimationPromptsVerified", false));
        assertEquals(3, artifacts.getJSONArray("chatgptImagePrompts").length());
        assertEquals(3, artifacts.getJSONArray("chatgptAnimationPrompts").length());
        assertEquals("Duration: 4 seconds.\nAnim 1", artifacts.getJSONArray("chatgptAnimationPrompts").getString(0));
        assertEquals("Duration: 6 seconds.\nAnim 2", artifacts.getJSONArray("chatgptAnimationPrompts").getString(1));
        assertEquals("Duration: 4 seconds.\nAnim 3", artifacts.getJSONArray("chatgptAnimationPrompts").getString(2));
    }

    @Test
    public void recoversLostTargetWithoutSendingTheSceneTwice() throws Exception {
        ProjectRepository repo = createProject("proj_target_recover", 1);
        RecordingDriver driver = new RecordingDriver();
        String answer = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Verified recovered infographic.\"}]}";
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.readyScreen()));
        for (int i = 0; i < 4; i++) {
            driver.inspectQueue.add(ActionOutcome.error("TARGET_APP_UNAVAILABLE", "active window unavailable", ""));
        }
        for (int i = 0; i < 2; i++) {
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.doneScreen()));
            driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", answer));
        }
        StepOutcome result = new ChatGptStepAutomation(repo, driver, 50L, 1000L, 0L)
            .execute("proj_target_recover", true);
        assertEquals(StepOutcome.Type.COMPLETED, result.type);
        assertEquals(2, driver.launchCalls);
        assertEquals(1, driver.setTextValues.size());
        assertEquals(1, driver.clickCalls);
        assertEquals("Verified recovered infographic.", repo.loadWorkflowArtifacts("proj_target_recover")
            .getJSONArray("chatgptImagePrompts").getString(0));
    }

    @Test
    public void waitsForComposerAndSendControlWithoutClickingBodyText() throws Exception {
        ProjectRepository repo = createProject("proj_composer_ready", 1);
        RecordingDriver driver = new RecordingDriver();
        driver.foregroundOverride = ActionOutcome.inspection("loading", "com.openai.chatgpt",
            new ArrayList<UiElementInfo>());
        List<UiElementInfo> noSend = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
            new UiElementInfo("message", "TextView", "", "Please send a prompt", true, false, false, true)
        );
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", noSend));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", noSend));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.readyScreen()));
        String answer = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Correctly captured visual.\"}]}";
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        for (int i = 0; i < 2; i++) {
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.doneScreen()));
            driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", answer));
        }
        StepOutcome result = new ChatGptStepAutomation(repo, driver, 50L, 1000L, 0L)
            .execute("proj_composer_ready", true);
        assertEquals(StepOutcome.Type.COMPLETED, result.type);
        assertEquals(1, driver.clickCalls);
        assertEquals("send", driver.lastClickedViewId);
    }

    @Test
    public void resumeAfterTargetLossReadsPendingSceneInsteadOfResending() throws Exception {
        ProjectRepository repo = createProject("proj_pending_resume", 1);
        RecordingDriver driver = new RecordingDriver();
        driver.maxSuccessfulLaunches = 1;
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.readyScreen()));
        for (int i = 0; i < 4; i++) {
            driver.inspectQueue.add(ActionOutcome.error("TARGET_APP_UNAVAILABLE", "active window missing", ""));
        }
        ChatGptStepAutomation automation = new ChatGptStepAutomation(repo, driver, 50L, 1000L, 0L);
        StepOutcome first = automation.execute("proj_pending_resume", true);
        assertEquals("TARGET_APP_LOST", first.waitingReason);
        assertEquals(1, repo.loadWorkflowArtifacts("proj_pending_resume").optInt("chatgptImagePromptsRawPendingScene"));
        driver.maxSuccessfulLaunches = Integer.MAX_VALUE;
        String answer = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Recovered original submission.\"}]}";
        for (int i = 0; i < 3; i++) driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", answer));
        StepOutcome resumed = automation.execute("proj_pending_resume", true);
        assertEquals(StepOutcome.Type.COMPLETED, resumed.type);
        assertEquals(1, driver.setTextValues.size());
        assertEquals(1, driver.clickCalls);
        assertFalse(repo.loadWorkflowArtifacts("proj_pending_resume").has("chatgptImagePromptsRawPendingScene"));
    }

    @Test
    public void unlabeledBlueSendArrowAtComposerEdgeAutomaticallySubmits() throws Exception {
        ProjectRepository repo = createProject("proj_unlabeled_send", 1);
        RecordingDriver driver = new RecordingDriver();
        List<UiElementInfo> expanded = Arrays.asList(
            new UiElementInfo("", "android.view.View", "", "", "", false, false, false, true, 0, 0, 1080, 1460),
            new UiElementInfo("", "android.widget.EditText", "", "", "Message", true, true, false, true, 70, 695, 1010, 1290),
            new UiElementInfo("", "android.widget.ImageButton", "Dictate", "", "", true, false, false, true, 820, 1334, 900, 1414),
            new UiElementInfo("", "android.view.View", "", "", "", true, false, false, true, 940, 1334, 1020, 1414),
            new UiElementInfo("", "android.widget.ImageButton", "Expand", "", "", true, false, false, true, 704, 1334, 784, 1414)
        );
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", expanded));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        String answer = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Send arrow response captured.\"}]}";
        for (int i = 0; i < 2; i++) {
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", RecordingDriver.doneScreen()));
            driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", answer));
        }
        StepOutcome result = new ChatGptStepAutomation(repo, driver, 50L, 1000L, 0L)
            .execute("proj_unlabeled_send", true);
        assertEquals(StepOutcome.Type.COMPLETED, result.type);
        assertEquals(1, driver.tapCalls);
        assertEquals(980f, driver.lastTapX, 0.1f);
        assertEquals(1374f, driver.lastTapY, 0.1f);
        assertEquals(0, driver.clickCalls);
    }

    @Test
    public void geometryNeverSelectsDictationOrAmbiguousControls() {
        UiElementInfo composer = new UiElementInfo("", "android.widget.EditText", "", "", "Message", true, true, false, true, 70, 695, 1010, 1290);
        UiElementInfo mic = new UiElementInfo("", "android.widget.ImageButton", "Microphone", "", "", true, false, false, true, 940, 1334, 1020, 1414);
        assertEquals(null, UiCheckHelper.findChatGptSendButtonForComposer(Arrays.asList(composer, mic), composer));
        UiElementInfo first = new UiElementInfo("", "android.view.View", "", "", "", true, false, false, true, 940, 1334, 1020, 1414);
        UiElementInfo second = new UiElementInfo("", "android.view.View", "", "", "", true, false, false, true, 940, 1250, 1020, 1330);
        assertEquals(null, UiCheckHelper.findChatGptSendButtonForComposer(Arrays.asList(composer, first, second), composer));
    }

    @Test
    public void nonClickableComposeChildWithSendLabelIsRecognized() {
        UiElementInfo send = new UiElementInfo("", "android.view.View", "Send message", "", false, false, false, true);
        assertEquals(send, UiCheckHelper.findChatGptSendButton(Arrays.asList(send)));
    }

    private ProjectRepository createProject(String projectId, int sceneCount) {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        StringBuilder script = new StringBuilder();
        List<String> scenes = new ArrayList<>();
        for (int i = 1; i <= sceneCount; i++) {
            String line = "सीन " + i + ": सूर्य ऊर्जा और विज्ञान का दृश्य।";
            scenes.add(line);
            if (script.length() > 0) script.append("\n\n");
            script.append(line);
        }
        ProjectResult saved = repo.saveProject(
            projectId,
            "Auto Prompt Test",
            script.toString(),
            "voiceover.mp3",
            "audio/mpeg",
            "hindi-voiceover-audio-bytes".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);
        repo.saveWorkflowArtifacts(
            projectId,
            YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(repo.loadProject(projectId).project, scenes)
        );
        return repo;
    }

    private static void enqueueSceneSubmission(
        RecordingDriver driver,
        String baselineVisibleText,
        String fullVisibleResponseText
    ) {
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", baselineVisibleText));
        List<UiElementInfo> ready = RecordingDriver.readyScreen();
        List<UiElementInfo> done = RecordingDriver.doneScreen();
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready)); // post-type
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", fullVisibleResponseText));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", fullVisibleResponseText));
    }

    private static void enqueueCorrectionSubmission(
        RecordingDriver driver,
        String baselineVisibleText,
        String fullVisibleResponseText
    ) {
        List<UiElementInfo> ready = RecordingDriver.readyScreen();
        List<UiElementInfo> done = RecordingDriver.doneScreen();
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready)); // foreground/ready check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready)); // post-type check
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", baselineVisibleText));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", fullVisibleResponseText));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", fullVisibleResponseText));
    }

    private static StepOutcome executeUntilFinished(
        ProjectRepository repo,
        RecordingDriver driver,
        String projectId,
        boolean imagePrompts
    ) {
        StepOutcome outcome = null;
        for (int attempt = 0; attempt < 12; attempt++) {
            outcome = new ChatGptStepAutomation(repo, driver, 50L, 500L, 0L)
                .execute(projectId, imagePrompts);
            if (outcome.type != StepOutcome.Type.CONTINUE
                && outcome.type != StepOutcome.Type.RETRYABLE_ERROR) {
                return outcome;
            }
        }
        throw new AssertionError("ChatGPT handoff did not reach a terminal outcome after 12 executions: "
            + (outcome != null ? outcome.detail : "no outcome"));
    }

    private static final class RecordingDriver implements AutomationDriver {
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> captureQueue = new ArrayDeque<>();
        final List<String> setTextValues = new ArrayList<>();
        int clickCalls = 0;
        int tapCalls = 0;
        float lastTapX, lastTapY;
        int launchCalls = 0;
        int maxSuccessfulLaunches = Integer.MAX_VALUE;
        String lastClickedViewId = "";
        ActionOutcome foregroundOverride;

        static List<UiElementInfo> readyScreen() {
            return Arrays.asList(
                new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
                new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
            );
        }

        static List<UiElementInfo> doneScreen() {
            // A completed response exposes its action bar even if the model's JSON
            // is malformed. A clipped scroll viewport must not be treated as complete.
            return Arrays.asList(
                new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
                new UiElementInfo("copy", "Button", "Copy response", "", true, false, false, true)
            );
        }

        @Override
        public boolean isAccessibilityRegistered() {
            return true;
        }

        @Override
        public boolean isAccessibilityConnected() {
            return true;
        }

        @Override
        public boolean launchApp(String targetAlias) {
            return ++launchCalls <= maxSuccessfulLaunches;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return foregroundOverride != null ? foregroundOverride : ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen());
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty()
                ? ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen())
                : inspectQueue.poll();
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText != null ? inputText : "");
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickCalls++;
            lastClickedViewId = viewId;
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCalls++;
            lastTapX = x;
            lastTapY = y;
            return ActionOutcome.success("ok", "com.openai.chatgpt");
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return captureQueue.isEmpty()
                ? ActionOutcome.capture("ok", "com.openai.chatgpt", "")
                : captureQueue.poll();
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "com.openai.chatgpt";
        }
    }
}
