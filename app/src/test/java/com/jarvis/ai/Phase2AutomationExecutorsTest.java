package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskState;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
 * JVM Unit Tests (with mocked AutomationDriver & MediaProbe) for Phase 2 workflow executors.
 * Clearly separated from physical-device Accessibility & cross-app QA tests.
 */
public class Phase2AutomationExecutorsTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void chatGptAutomationGeneratesOneSceneAtATimeAndVerifiesAfterAllScenes() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_chatgpt");
        seedScenes(repo, "proj_chatgpt");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> ready = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "ImageButton", "Send prompt", "Send", true, false, false, true)
        );
        List<UiElementInfo> streaming = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("stop", "Button", "Stop generating", "Stop", true, false, false, true)
        );
        List<UiElementInfo> done = Collections.singletonList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", ready);

        String scene1Json = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Clean 16:9 4K infographic explaining solar orbit.\"}]}";
        String scene2Json = "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Minimalist 4K cross-section of Earth magnetosphere.\"}]}";

        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready)); // post-type
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", streaming));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "Previous chat greeting"));
        for (int i = 0; i < 3; i++) {
            driver.captureQueue.add(ActionOutcome.capture(
                "ok", "com.openai.chatgpt", "Previous chat greeting\n" + scene1Json
            ));
        }

        ChatGptStepAutomation automation = new ChatGptStepAutomation(repo, driver, 50L, 500L, 0L);
        StepOutcome firstScene = automation.execute("proj_chatgpt", true);
        assertEquals(StepOutcome.Type.WAITING_USER, firstScene.type);
        assertEquals("NEXT_SCENE_READY", firstScene.waitingReason);
        assertEquals(1, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(0).contains("Scene 1 ONLY"));
        assertFalse(driver.setTextValues.get(0).contains("SCENE 2 —"));

        JSONObject partial = repo.loadWorkflowArtifacts("proj_chatgpt");
        assertFalse(partial.optBoolean("chatgptImagePromptsVerified", false));
        assertEquals(1, partial.optJSONArray("chatgptImagePrompts").length());

        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", streaming));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        driver.captureQueue.add(ActionOutcome.capture(
            "ok", "com.openai.chatgpt", "Previous chat greeting\n" + scene1Json
        ));
        for (int i = 0; i < 3; i++) {
            driver.captureQueue.add(ActionOutcome.capture(
                "ok", "com.openai.chatgpt",
                "Previous chat greeting\n" + scene1Json + "\n" + scene2Json
            ));
        }

        StepOutcome secondScene = automation.execute("proj_chatgpt", true);
        assertEquals(StepOutcome.Type.COMPLETED, secondScene.type);
        assertEquals(2, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(1).contains("Scene 2 ONLY"));
        assertFalse(driver.setTextValues.get(1).contains("SCENE 1 —"));
        assertEquals(2, driver.clickCalls);

        JSONObject completed = repo.loadWorkflowArtifacts("proj_chatgpt");
        assertTrue(completed.optBoolean("chatgptImagePromptsVerified", false));
        JSONArray prompts = completed.optJSONArray("chatgptImagePrompts");
        assertEquals(2, prompts.length());
        assertTrue(prompts.getString(0).contains("solar orbit"));
        assertTrue(prompts.getString(1).contains("magnetosphere"));
        assertFalse(completed.optString("chatgptImagePromptsSha256", "").isEmpty());
    }

    @Test
    public void animationPromptAutomationContinuesThroughEverySceneAndVerifiesAllPrompts() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_animation_auto");
        seedScenes(repo, "proj_animation_auto");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        List<UiElementInfo> ready = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "ImageButton", "Send prompt", "Send", true, false, false, true)
        );
        List<UiElementInfo> streaming = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("stop", "Button", "Stop generating", "Stop", true, false, false, true)
        );
        List<UiElementInfo> done = Collections.singletonList(
            new UiElementInfo("input", "EditText", "Prompt input", "Message ChatGPT", true, true, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", ready);

        String scene1 = "{\"prompts\":[{\"scene_number\":1,\"duration_seconds\":4,\"prompt\":\"Start blank. Reveal the sunrise infographic in sequence with a gentle camera push and a final downward scroll.\"}]}";
        String scene2 = "{\"prompts\":[{\"scene_number\":2,\"duration_seconds\":6,\"prompt\":\"Start blank. Reveal the Earth magnetosphere layers one by one, then pan left and down to clear the page.\"}]}";

        for (int scene = 0; scene < 2; scene++) {
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", ready)); // post-type
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", streaming));
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
            driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", done));
        }

        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1 + "\n" + scene2));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1 + "\n" + scene2));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", scene1 + "\n" + scene2));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 500L, 0L)
            .execute("proj_animation_auto", false);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(2, driver.setTextValues.size());
        assertTrue(driver.setTextValues.get(0).contains("Scene 1 ONLY"));
        assertTrue(driver.setTextValues.get(1).contains("Scene 2 ONLY"));
        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_animation_auto");
        JSONArray prompts = artifacts.optJSONArray("chatgptAnimationPrompts");
        assertEquals(2, prompts.length());
        assertTrue(prompts.getString(0).startsWith("Duration: 4 seconds."));
        assertTrue(prompts.getString(1).startsWith("Duration: 6 seconds."));
        assertTrue(artifacts.optBoolean("chatgptAnimationPromptsVerified", false));
    }

    @Test
    public void animationPromptParserAcceptsSinglePlainTextPromptWithOneValidDuration() {
        String response = "Scene 1 Animation Prompt\n"
            + "Duration: 4 seconds.\n"
            + "Begin with a blank screen. Reveal the main infographic elements progressively, "
            + "then use a smooth downward page scroll. No voice or music; sound effects only.";
        String parsed = ChatGptStepAutomation.parseSingleScenePrompt(response, 1, true);
        assertTrue(parsed.startsWith("Duration: 4 seconds."));
        assertTrue(parsed.contains("Begin with a blank screen."));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            response.replace("4 seconds", "5 seconds"), 1, true
        ));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            response.replace("Scene 1", "Scene 2"), 1, true
        ));
    }

    @Test
    public void animationPromptParserHandlesCapturedJsonWithTrailingUiAndTextDuration() {
        String response = "Here is the requested prompt:\\n"
            + "{\\\"prompts\\\":[{\\\"scene_number\\\":\\\"1\\\","
            + "\\\"duration_seconds\\\":\\\"4 seconds\\\","
            + "\\\"prompt\\\":\\\"Begin blank, reveal दोस्तों progressively, then clear.\\\"}]} "
            + "Copy";
        String parsed = ChatGptStepAutomation.parseSingleScenePrompt(response, 1, true);
        assertTrue(parsed.startsWith("Duration: 4 seconds."));
        assertTrue(parsed.contains("Begin blank, reveal दोस्तों progressively, then clear."));
    }

    @Test
    public void chatGptAutomationResolvesComposeHintOnlyEditableFieldSelectorSafely() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_compose_hint");
        seedScenes(repo, "proj_compose_hint");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> composeHintOnlyScreen = Arrays.asList(
            new UiElementInfo("", "android.widget.EditText", "", "", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("", "android.widget.Button", "Send prompt", "", "", true, false, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", composeHintOnlyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", composeHintOnlyScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", composeHintOnlyScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", composeHintOnlyScreen));

        String oneSceneJson = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Scene 1 image prompt line.\"}]}";
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", oneSceneJson));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", oneSceneJson));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 500L, 0L)
            .execute("proj_compose_hint", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("NEXT_SCENE_READY", outcome.waitingReason);
        assertEquals("Message ChatGPT", driver.lastSetTextSelectorText);
        assertTrue(driver.setTextValues.get(0).contains("Scene 1 ONLY"));
    }

    @Test
    public void chatGptAutomationEntersWaitingUserWithoutClickingSendOnCaptchaOrMissingSendButton() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_captcha");
        seedScenes(repo, "proj_captcha");

        MockDriver captchaDriver = new MockDriver();
        captchaDriver.registered = true;
        captchaDriver.connected = true;
        captchaDriver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.openai.chatgpt",
            Collections.singletonList(
                new UiElementInfo("", "TextView", "Verify you are human", "Cloudflare CAPTCHA", false, false, false, true)
            )
        );

        ChatGptStepAutomation automation = new ChatGptStepAutomation(repo, captchaDriver, 50L, 200L, 0L);
        StepOutcome captchaOutcome = automation.execute("proj_captcha", true);
        assertEquals(StepOutcome.Type.WAITING_USER, captchaOutcome.type);
        assertEquals("LOGIN_OR_CAPTCHA_REQUIRED", captchaOutcome.waitingReason);
        assertEquals(0, captchaDriver.clickCalls);

        // Now test when editable field exists & typing works, but Send button is disabled/missing
        MockDriver noSendDriver = new MockDriver();
        noSendDriver.registered = true;
        noSendDriver.connected = true;
        List<UiElementInfo> noSendScreen = Collections.singletonList(
            new UiElementInfo("id/input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );
        noSendDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", noSendScreen);
        noSendDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", noSendScreen));
        noSendDriver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));

        StepOutcome noSendOutcome = new ChatGptStepAutomation(repo, noSendDriver, 50L, 200L, 0L)
            .execute("proj_captcha", false);
        assertEquals(StepOutcome.Type.WAITING_USER, noSendOutcome.type);
        assertEquals("SEND_BUTTON_NOT_CONFIRMED", noSendOutcome.waitingReason);
        assertEquals(0, noSendDriver.clickCalls);
        assertFalse(repo.loadWorkflowArtifacts("proj_captcha").optBoolean("chatgptAnimationPromptsVerified", false));
    }

    @Test
    public void chatGptAutomationToleratesTransientWindowMissesAndFiltersUserBubbleAndChrome() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_compose_capture");
        seedScenes(repo, "proj_compose_capture");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("", "android.widget.EditText", "", "", "Ask anything", true, true, false, true),
            new UiElementInfo("", "android.widget.Button", "Send prompt", "", "", true, false, false, true)
        );
        List<UiElementInfo> streamingScreen = Arrays.asList(
            new UiElementInfo("", "android.widget.EditText", "", "", "Ask anything", true, true, false, true),
            new UiElementInfo("", "android.widget.Button", "Stop", "", "", true, false, false, true)
        );
        List<UiElementInfo> doneScreen = Collections.singletonList(
            new UiElementInfo("", "android.widget.EditText", "", "", "Ask anything", true, true, false, true)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // post-type
        driver.inspectQueue.add(ActionOutcome.error("TARGET_APP_UNAVAILABLE", "keyboard dismissing", ""));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", streamingScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", doneScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", doneScreen));

        String oneSceneJson = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"सुनहरा सूर्योदय 16:9 infographic.\"}]}";
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "ChatGPT\nAsk anything"));
        driver.captureQueue.add(ActionOutcome.capture(
            "ok", "com.openai.chatgpt", "",
            Arrays.asList(
                new ChatGptResponseExtractor.ResponseSegment("Generate image prompts for Surya Namaskar", "", "TextView", 320, 260, 1020, 360, false, true),
                new ChatGptResponseExtractor.ResponseSegment("Thinking...", "", "TextView", 60, 420, 320, 480, false, true)
            ),
            1080, 2100, 1880
        ));
        List<ChatGptResponseExtractor.ResponseSegment> scene1Segments = Arrays.asList(
            new ChatGptResponseExtractor.ResponseSegment("ChatGPT", "", "TextView", 120, 40, 350, 100, false, false),
            new ChatGptResponseExtractor.ResponseSegment("Generate image prompts for Surya Namaskar", "", "TextView", 320, 260, 1020, 360, false, true),
            new ChatGptResponseExtractor.ResponseSegment(oneSceneJson, "", "TextView", 60, 420, 1000, 620, false, true),
            new ChatGptResponseExtractor.ResponseSegment("ChatGPT can make mistakes. Check important info.", "", "TextView", 120, 1800, 960, 1850, false, false)
        );
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "", scene1Segments, 1080, 2100, 1880));
        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "", scene1Segments, 1080, 2100, 1880));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 500L, 0L)
            .execute("proj_compose_capture", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("NEXT_SCENE_READY", outcome.waitingReason);
        assertEquals(1, driver.clickCalls); // Send only; no batch prompt or extra scroll.
        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_compose_capture");
        JSONArray prompts = artifacts.optJSONArray("chatgptImagePrompts");
        assertEquals(1, prompts.length());
        assertTrue(prompts.getString(0).contains("सुनहरा सूर्योदय"));
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        assertFalse(artifacts.optString("chatgptImagePromptsRaw", "").contains("ChatGPT can make mistakes"));
    }

    @Test
    public void chatGptAutomationReportsEmptyResponseWhenOnlyChromeOrUserPromptIsCaptured() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_empty_resp");
        seedScenes(repo, "proj_empty_resp");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));

        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.captureQueue.add(ActionOutcome.capture(
            "ok",
            "com.openai.chatgpt",
            "",
            Collections.singletonList(
                new ChatGptResponseExtractor.ResponseSegment("ChatGPT can make mistakes. Check important info.", "", "TextView", 120, 1800, 960, 1850, false, false)
            ),
            1080,
            2100,
            1880
        ));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 30L, 5L)
            .execute("proj_empty_resp", true);
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("EMPTY_RESPONSE", outcome.waitingReason);
        assertFalse(repo.loadWorkflowArtifacts("proj_empty_resp").optBoolean("chatgptImagePromptsVerified", false));
    }

    @Test
    public void chatGptAutomationNeverSavesMoreActionsOrUpgradeBannersAndRecoversAfterEmptyPolls() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_chrome_only");
        seedScenes(repo, "proj_chrome_only");

        MockDriver chromeOnlyDriver = new MockDriver();
        chromeOnlyDriver.registered = true;
        chromeOnlyDriver.connected = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        chromeOnlyDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        chromeOnlyDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        chromeOnlyDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));

        chromeOnlyDriver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        chromeOnlyDriver.captureQueue.add(ActionOutcome.captureFailure(
            "EMPTY_RESPONSE",
            "Only UI chrome captured",
            "com.openai.chatgpt",
            Arrays.asList(
                new ChatGptResponseExtractor.ResponseSegment("More actions", "", "ImageButton", 300, 860, 420, 920, true, true, 0, 0, 840, 1080, 940, true),
                new ChatGptResponseExtractor.ResponseSegment("Copy", "", "Button", 60, 860, 160, 920, true, true, 0, 0, 840, 1080, 940, true),
                new ChatGptResponseExtractor.ResponseSegment("Share", "", "Button", 180, 860, 280, 920, true, true, 0, 0, 840, 1080, 940, true),
                new ChatGptResponseExtractor.ResponseSegment("Upgrade to ChatGPT Plus", "", "TextView", 60, 1100, 980, 1180, false, true, 1, 40, 1080, 1040, 1380, false)
            ),
            1080,
            2100,
            1880,
            false,
            false
        ));

        StepOutcome failedOutcome = new ChatGptStepAutomation(repo, chromeOnlyDriver, 50L, 25L, 5L)
            .execute("proj_chrome_only", true);
        assertEquals(StepOutcome.Type.WAITING_USER, failedOutcome.type);
        assertEquals("EMPTY_RESPONSE", failedOutcome.waitingReason);
        assertFalse(repo.loadWorkflowArtifacts("proj_chrome_only").optBoolean("chatgptImagePromptsVerified", false));
        assertFalse(repo.loadWorkflowArtifacts("proj_chrome_only").optString("chatgptImagePromptsRaw", "").contains("More actions"));

        // Now verify transition from EMPTY_RESPONSE (pending Thinking...) -> actual Hindi multiline answer with chrome stripped
        ProjectRepository repo2 = createProjectWithScriptAndAudio("proj_recover_hindi");
        seedScenes(repo2, "proj_recover_hindi");

        MockDriver recoveryDriver = new MockDriver();
        recoveryDriver.registered = true;
        recoveryDriver.connected = true;
        recoveryDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        recoveryDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // post-type
        recoveryDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // poll 1 pending
        recoveryDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // poll 2 done
        recoveryDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // poll 3 stable

        recoveryDriver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        recoveryDriver.captureQueue.add(ActionOutcome.captureFailure(
            "EMPTY_RESPONSE",
            "Thinking...",
            "com.openai.chatgpt",
            Collections.singletonList(
                new ChatGptResponseExtractor.ResponseSegment("Thinking...", "", "TextView", 60, 420, 320, 480, false, true)
            ),
            1080,
            2100,
            1880,
            true,
            false
        ));
        List<ChatGptResponseExtractor.ResponseSegment> fullHindiSegments = Arrays.asList(
            new ChatGptResponseExtractor.ResponseSegment(
                "Scene 1: सुनहरा सूर्योदय और शांत पहाड़ी दृश्य, 16:9 अल्ट्रा-रियलिस्टिक फ़ोटोग्राफ़ी।",
                "", "android.webkit.WebView", 56, 380, 1020, 620, false, true, 1, 0, 360, 1080, 920, true
            ),
            new ChatGptResponseExtractor.ResponseSegment("Copy", "", "Button", 60, 840, 160, 900, true, true, 1, 0, 360, 1080, 920, true),
            new ChatGptResponseExtractor.ResponseSegment("Share", "", "Button", 180, 840, 280, 900, true, true, 1, 0, 360, 1080, 920, true),
            new ChatGptResponseExtractor.ResponseSegment("More actions", "", "ImageButton", 300, 840, 420, 900, true, true, 1, 0, 360, 1080, 920, true),
            new ChatGptResponseExtractor.ResponseSegment("Upgrade to ChatGPT Plus", "", "TextView", 60, 1100, 980, 1180, false, true, 2, 40, 1080, 1040, 1380, false)
        );
        recoveryDriver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "", fullHindiSegments, 1080, 2100, 1880));
        recoveryDriver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", "", fullHindiSegments, 1080, 2100, 1880));

        StepOutcome recovered = new ChatGptStepAutomation(repo2, recoveryDriver, 50L, 500L, 0L)
            .execute("proj_recover_hindi", true);
        assertEquals(StepOutcome.Type.WAITING_USER, recovered.type);
        assertEquals("NEXT_SCENE_READY", recovered.waitingReason);
        JSONObject art = repo2.loadWorkflowArtifacts("proj_recover_hindi");
        assertFalse(art.optBoolean("chatgptImagePromptsVerified", false));
        assertEquals(1, art.optJSONArray("chatgptImagePrompts").length());
        String rawSaved = art.optString("chatgptImagePromptsRaw", "");
        assertTrue(rawSaved.contains("सुनहरा सूर्योदय"));
        assertFalse(rawSaved.contains("More actions"));
        assertFalse(rawSaved.contains("Upgrade to ChatGPT Plus"));
    }

    @Test
    public void chatGptAutomationRejectsContextWindowFullAndLimitDetailsBannerWithoutSavingArtifacts() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_context_full");
        seedScenes(repo, "proj_context_full");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));

        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.captureQueue.add(ActionOutcome.captureFailure(
            "EMPTY_RESPONSE",
            "Only context limit banner captured",
            "com.openai.chatgpt",
            Arrays.asList(
                new ChatGptResponseExtractor.ResponseSegment("Context window full", "", "TextView", 280, 1480, 800, 1540, false, true, 0, 120, 1460, 960, 1720, false),
                new ChatGptResponseExtractor.ResponseSegment("Show chat limit details", "", "Button", 260, 1600, 820, 1680, true, true, 0, 120, 1460, 960, 1720, false)
            ),
            1080,
            2100,
            1880,
            false,
            false
        ));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 25L, 5L)
            .execute("proj_context_full", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("EMPTY_RESPONSE", outcome.waitingReason);
        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_context_full");
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        String raw = artifacts.optString("chatgptImagePromptsRaw", "");
        assertFalse(raw.contains("Context window full"));
        assertFalse(raw.contains("Show chat limit details"));
    }

    @Test
    public void chatGptAutomationRejectsActionToolbarOnlyCaptureWithEmptyResponse() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_action_toolbar");
        seedScenes(repo, "proj_action_toolbar");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Ask anything", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));

        driver.captureQueue.add(ActionOutcome.capture("ok", "com.openai.chatgpt", ""));
        driver.captureQueue.add(ActionOutcome.captureFailure(
            "EMPTY_RESPONSE",
            "Only action toolbar labels found",
            "com.openai.chatgpt",
            Arrays.asList(
                new ChatGptResponseExtractor.ResponseSegment("Copy", "", "Button", 60, 500, 160, 560, true, true),
                new ChatGptResponseExtractor.ResponseSegment("Read aloud", "", "Button", 180, 500, 320, 560, true, true),
                new ChatGptResponseExtractor.ResponseSegment("More actions", "", "ImageButton", 340, 500, 460, 560, true, true)
            ),
            1080,
            2100,
            1880,
            false,
            false
        ));

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 25L, 5L)
            .execute("proj_action_toolbar", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("EMPTY_RESPONSE", outcome.waitingReason);
        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_action_toolbar");
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        String raw = artifacts.optString("chatgptImagePromptsRaw", "");
        assertFalse(raw.contains("More actions"));
        assertFalse(raw.contains("Read aloud"));
        assertFalse(raw.contains("Copy"));
    }

    @Test
    public void metaAiRequiresPromptsAndVerifiedImportedImagesBeforeCompleting() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_meta");
        seedScenes(repo, "proj_meta");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        ArtifactVerifier verifier = new ArtifactVerifier(alwaysValidProbe());
        MetaAiStepAutomation metaAi = new MetaAiStepAutomation(repo, driver, verifier, 50L, 20L, 0L);

        // Fails gate without saved Image Prompts
        StepOutcome missingPrompts = metaAi.execute("proj_meta");
        assertEquals(StepOutcome.Type.WAITING_USER, missingPrompts.type);
        assertEquals("MISSING_IMAGE_PROMPTS", missingPrompts.waitingReason);

        // Save verified image prompts
        repo.updateWorkflowArtifacts("proj_meta", art -> {
            art.put("chatgptImagePrompts", new JSONArray().put("Scene 1 glowing solar system infographic"));
            art.put("chatgptImagePromptsVerified", true);
        });

        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.android.chrome",
            Arrays.asList(
                new UiElementInfo("input", "EditText", "Ask Meta AI anything", "", true, true, false, true),
                new UiElementInfo("gen", "Button", "Generate", "Send", true, false, false, true)
            )
        );
        driver.inspectQueue.add(driver.waitForegroundResult);
        driver.inspectQueue.add(ActionOutcome.inspection(
            "ok",
            "com.android.chrome",
            Collections.singletonList(
                new UiElementInfo("dl", "Button", "Download image", "Download", true, false, false, true)
            )
        ));

        StepOutcome waitingImport = metaAi.execute("proj_meta");
        assertEquals(StepOutcome.Type.WAITING_USER, waitingImport.type);
        assertEquals("MEDIASTORE_NEW_IMAGE_NOT_FOUND", waitingImport.waitingReason);
        assertEquals(Collections.singletonList(MetaAiStepAutomation.META_AI_URL), driver.launchedUrls);

        // Save verified image file on disk + metadata
        File imgDir = new File(tempFolder.getRoot(), "proj_meta/artifacts/images");
        imgDir.mkdirs();
        File imgFile = new File(imgDir, "scene1.png");
        byte[] imgBytes = "png-image-data".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(imgFile)) {
            fos.write(imgBytes);
        }
        String imgSha = ProjectRepository.computeSha256Hex(imgBytes);
        repo.updateWorkflowArtifacts("proj_meta", art -> art.put("generatedImages", new JSONArray().put(
            new JSONObject()
                .put("fileName", "scene1.png")
                .put("relativePath", "artifacts/images/scene1.png")
                .put("sha256", imgSha)
        )));

        StepOutcome completed = metaAi.execute("proj_meta");
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
    }

    @Test
    public void googleFlowRequiresImagesAndAnimationPromptsAndVerifiesClipBeforeCompletion() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_flow");
        seedScenes(repo, "proj_flow");

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        ArtifactVerifier verifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, false, 4000L, 1920, 1080, "video/mp4", "ok");
            }
        });
        GoogleFlowStepAutomation flow = new GoogleFlowStepAutomation(repo, driver, verifier, 50L);

        // Missing animation prompts & images
        StepOutcome noAnim = flow.execute("proj_flow");
        assertEquals(StepOutcome.Type.WAITING_USER, noAnim.type);
        assertEquals("MISSING_ANIMATION_PROMPTS", noAnim.waitingReason);

        repo.updateWorkflowArtifacts("proj_flow", art -> {
            art.put(
                "chatgptAnimationPrompts",
                new JSONArray().put("Duration: 4 seconds. Slow zoom in with soft whoosh SFX.")
            );
            art.put("chatgptAnimationPromptsVerified", true);
        });
        StepOutcome noImgs = flow.execute("proj_flow");
        assertEquals(StepOutcome.Type.WAITING_USER, noImgs.type);
        assertEquals("MISSING_SOURCE_IMAGES", noImgs.waitingReason);

        // Provide verified source image
        repo.updateWorkflowArtifacts("proj_flow", art -> art.put(
            "generatedImages",
            new JSONArray().put(new JSONObject().put("relativePath", "artifacts/images/s1.png"))
        ));

        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.android.chrome",
            Collections.singletonList(
                new UiElementInfo("prompt", "EditText", "Describe motion", "", true, true, false, true)
            )
        );
        StepOutcome waitingClips = flow.execute("proj_flow");
        assertEquals(StepOutcome.Type.WAITING_USER, waitingClips.type);
        assertEquals("CLIP_IMPORT_REQUIRED", waitingClips.waitingReason);
        assertEquals(Collections.singletonList(GoogleFlowStepAutomation.GOOGLE_FLOW_URL), driver.launchedUrls);

        // Save valid clip artifact
        File clipDir = new File(tempFolder.getRoot(), "proj_flow/artifacts/clips");
        clipDir.mkdirs();
        File clipFile = new File(clipDir, "clip1.mp4");
        byte[] clipBytes = "flow-video-clip".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(clipFile)) {
            fos.write(clipBytes);
        }
        String clipSha = ProjectRepository.computeSha256Hex(clipBytes);
        repo.updateWorkflowArtifacts("proj_flow", art -> art.put("generatedClips", new JSONArray().put(
            new JSONObject()
                .put("fileName", "clip1.mp4")
                .put("relativePath", "artifacts/clips/clip1.mp4")
                .put("sha256", clipSha)
        )));

        StepOutcome completed = flow.execute("proj_flow");
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
    }

    @Test
    public void vnEditorHandoffAndRecheckWaitingStepRespectOriginalAudioAndFinalMp4Verification() throws Exception {
        ProjectRepository repo = createProjectWithScriptAndAudio("proj_vn");
        seedScenes(repo, "proj_vn");
        File clipDir = new File(tempFolder.getRoot(), "proj_vn/artifacts/clips");
        clipDir.mkdirs();
        File clipFile = new File(clipDir, "clip1.mp4");
        try (FileOutputStream fos = new FileOutputStream(clipFile)) {
            fos.write("clip".getBytes(StandardCharsets.UTF_8));
        }
        repo.updateWorkflowArtifacts("proj_vn", art -> art.put("generatedClips", new JSONArray().put(
            new JSONObject().put("relativePath", "artifacts/clips/clip1.mp4")
        )));

        MockDriver driver = new MockDriver();
        driver.registered = true;
        driver.connected = true;
        driver.verifiedPackages.put("vn_editor", "com.frontrow.vlog");
        driver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.frontrow.vlog",
            Collections.singletonList(
                new UiElementInfo("new_proj", "Button", "New Project", "New Project", true, false, false, true)
            )
        );

        VnEditorStepAutomation vn = new VnEditorStepAutomation(repo, driver, 50L);
        StepOutcome vnOutcome = vn.execute("proj_vn");
        assertEquals(StepOutcome.Type.WAITING_USER, vnOutcome.type);
        assertEquals("VN_MANUAL_EXPORT_REQUIRED", vnOutcome.waitingReason);
        assertEquals(Collections.singletonList("vn_editor"), driver.launchedApps);
        assertEquals(1, driver.clickCalls);

        JSONObject art = repo.loadWorkflowArtifacts("proj_vn");
        JSONArray seq = art.optJSONArray("vnEditingSequence");
        assertEquals(6, seq.length());
        assertTrue(seq.getString(1).contains("narration.mp3"));

        // Verify TaskEngine.recheckWaitingStep re-runs the executor rather than blindly completing
        TaskStateStore stateStore = new TaskStateStore(tempFolder.newFolder("engine_recheck"));
        final boolean[] finalReady = {false};
        TaskEngine engine = new TaskEngine(stateStore, (task, step) -> {
            if ("gate".equals(step.stepKey) && !finalReady[0]) {
                return StepOutcome.waitingUser("Missing MP4", "FINAL_MP4_MISSING", "Import MP4");
            }
            return StepOutcome.completed("Verified");
        }, 5L);

        engine.enqueueCustomTask("VerifyGate", "TEST", "proj_vn", Collections.singletonList(
            new TaskModels.TaskStepRecord(0, "gate", "Final Verification", true, "", TaskModels.StepStatus.PENDING, "", 0, 1, 0L, 0L)
        ));

        long deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline) {
            TaskModels.TaskSnapshot s = engine.getSnapshot();
            if (s.currentTask != null && s.currentTask.state == TaskState.WAITING_USER) {
                break;
            }
            Thread.sleep(20L);
        }
        assertEquals(TaskState.WAITING_USER, engine.getSnapshot().currentTask.state);

        // Recheck while artifact is STILL missing -> must remain WAITING_USER!
        assertTrue(engine.recheckWaitingStep("User tapped Confirm without MP4"));
        Thread.sleep(150L);
        assertEquals(TaskState.WAITING_USER, engine.getSnapshot().currentTask.state);

        // Now mark final artifact ready and recheck -> advances to COMPLETED!
        finalReady[0] = true;
        assertTrue(engine.recheckWaitingStep("Final MP4 imported"));
        deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline && engine.getSnapshot().currentTask != null) {
            Thread.sleep(20L);
        }
        assertEquals(1, engine.getSnapshot().recentHistory.size());
        assertEquals(TaskState.COMPLETED, engine.getSnapshot().recentHistory.get(0).state);
        engine.shutdown();

        // Step 9 Final Output Verification directly tested against ProjectRepository & ArtifactVerifier
        ArtifactVerifier noAudioVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(false, 0, 0, "", "");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, false, 12000L, 1920, 1080, "video/mp4", "ok");
            }
        });
        StepOutcome missingMp4 = AndroidYouTubeStepExecutor.verifyFinalOutput(repo, noAudioVerifier, "proj_vn");
        assertEquals(StepOutcome.Type.WAITING_USER, missingMp4.type);
        assertEquals("FINAL_MP4_MISSING", missingMp4.waitingReason);

        File finalDir = new File(tempFolder.getRoot(), "proj_vn/artifacts/final");
        finalDir.mkdirs();
        File finalMp4 = new File(finalDir, "export_1080p.mp4");
        byte[] finalBytes = "final-rendered-mp4-data".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(finalMp4)) {
            fos.write(finalBytes);
        }
        String finalSha = ProjectRepository.computeSha256Hex(finalBytes);
        repo.updateWorkflowArtifacts("proj_vn", a -> a.put("finalExportedVideo", new JSONObject()
            .put("fileName", "export_1080p.mp4")
            .put("relativePath", "artifacts/final/export_1080p.mp4")
            .put("sha256", finalSha)
        ));

        StepOutcome missingAudioTrack = AndroidYouTubeStepExecutor.verifyFinalOutput(repo, noAudioVerifier, "proj_vn");
        assertEquals(StepOutcome.Type.WAITING_USER, missingAudioTrack.type);
        assertEquals("FINAL_MP4_VERIFICATION_FAILED", missingAudioTrack.waitingReason);

        ArtifactVerifier validVerifier = new ArtifactVerifier(alwaysValidProbe());
        StepOutcome finalPassed = AndroidYouTubeStepExecutor.verifyFinalOutput(repo, validVerifier, "proj_vn");
        assertEquals(StepOutcome.Type.COMPLETED, finalPassed.type);
        assertTrue(finalPassed.detail.contains("1920x1080"));
        assertTrue(finalPassed.detail.contains("audio=present"));
    }

    @Test
    public void metaAiImageTestRunnerNeverClaimsSuccessJustBecauseAppOpenedOrLacksSendConfirmation() {
        // 1. Accessibility disconnected -> WAITING_USER
        MockDriver disconnectedDriver = new MockDriver();
        disconnectedDriver.registered = true;
        disconnectedDriver.connected = false;
        MetaAiImageTestRunner.ImageTestResult disconnected =
            new MetaAiImageTestRunner(disconnectedDriver, 20L, 0L, 0L).execute("");
        assertFalse(disconnected.ok);
        assertEquals(MetaAiImageTestRunner.Status.WAITING_USER, disconnected.status);
        assertEquals("ACCESSIBILITY_DISCONNECTED", disconnected.code);

        // 2. Native Meta AI package unavailable -> ERROR, no Chrome fallback
        MockDriver unavailableDriver = new MockDriver();
        unavailableDriver.registered = true;
        unavailableDriver.connected = true;
        MetaAiImageTestRunner.ImageTestResult unavailable =
            new MetaAiImageTestRunner(unavailableDriver, 20L, 0L, 0L).execute("");
        assertFalse(unavailable.ok);
        assertEquals(MetaAiImageTestRunner.Status.ERROR, unavailable.status);
        assertEquals("TARGET_APP_UNAVAILABLE", unavailable.code);
        assertTrue(unavailableDriver.launchedApps.isEmpty());

        // 3. App opens (com.facebook.stella), but NO input selector -> WAITING_USER (never success!)
        MockDriver noInputDriver = new MockDriver();
        noInputDriver.registered = true;
        noInputDriver.connected = true;
        noInputDriver.verifiedPackages.put("meta_ai", "com.facebook.stella");
        noInputDriver.waitForegroundResult = ActionOutcome.inspection(
            "ok",
            "com.facebook.stella",
            Collections.singletonList(
                new UiElementInfo("banner", "TextView", "Welcome to Meta AI", "Welcome", false, false, false, true)
            )
        );
        MetaAiImageTestRunner.ImageTestResult noInput =
            new MetaAiImageTestRunner(noInputDriver, 20L, 0L, 0L).execute("");
        assertFalse(noInput.ok);
        assertEquals(MetaAiImageTestRunner.Status.WAITING_USER, noInput.status);
        assertEquals("INPUT_SELECTOR_NOT_FOUND", noInput.code);
        assertTrue(noInput.appOpened);
        assertFalse(noInput.promptEntered);
        assertFalse(noInput.sendClicked);
        assertFalse(noInput.uiConfirmed);
        assertEquals(0, noInputDriver.setTextCalls);
        assertEquals(0, noInputDriver.clickCalls);

        // 4. Input box has "Create image" hint (editable=true) and no enabled Send button -> skipped by findEnabledSendButton -> WAITING_USER
        MockDriver noSendDriver = new MockDriver();
        noSendDriver.registered = true;
        noSendDriver.connected = true;
        noSendDriver.verifiedPackages.put("meta_ai", "com.facebook.stella");
        List<UiElementInfo> inputOnlyScreen = Collections.singletonList(
            new UiElementInfo("com.facebook.stella:id/composer", "EditText", "Create image prompt", "", "Ask Meta AI or Create", true, true, false, true)
        );
        noSendDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", inputOnlyScreen);
        noSendDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", inputOnlyScreen));
        MetaAiImageTestRunner.ImageTestResult noSend =
            new MetaAiImageTestRunner(noSendDriver, 20L, 0L, 0L).execute("Sunset mountains");
        assertFalse(noSend.ok);
        assertEquals(MetaAiImageTestRunner.Status.WAITING_USER, noSend.status);
        assertEquals("SEND_BUTTON_NOT_CONFIRMED", noSend.code);
        assertTrue(noSend.appOpened);
        assertTrue(noSend.promptEntered);
        assertFalse(noSend.sendClicked);
        assertFalse(noSend.uiConfirmed);
        assertEquals(1, noSendDriver.setTextCalls);
        assertEquals(0, noSendDriver.clickCalls);

        // 5. Send clicked, but UI stays unchanged with Send still enabled -> WAITING_USER (SEND_NOT_CONFIRMED)
        MockDriver unconfirmedSendDriver = new MockDriver();
        unconfirmedSendDriver.registered = true;
        unconfirmedSendDriver.connected = true;
        unconfirmedSendDriver.verifiedPackages.put("meta_ai", "com.facebook.stella");
        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("com.facebook.stella:id/composer", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true),
            new UiElementInfo("com.facebook.stella:id/send_btn", "ImageButton", "Send", "", "", true, false, false, true)
        );
        unconfirmedSendDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", readyScreen);
        unconfirmedSendDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", readyScreen)); // post-type
        unconfirmedSendDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", readyScreen)); // post-send unchanged!
        MetaAiImageTestRunner.ImageTestResult unconfirmed =
            new MetaAiImageTestRunner(unconfirmedSendDriver, 20L, 0L, 0L).execute("Sunset mountains");
        assertFalse(unconfirmed.ok);
        assertEquals(MetaAiImageTestRunner.Status.WAITING_USER, unconfirmed.status);
        assertEquals("SEND_NOT_CONFIRMED", unconfirmed.code);
        assertTrue(unconfirmed.sendClicked);
        assertFalse(unconfirmed.uiConfirmed);

        // 6. Full confirmed flow: native launch + input verified + Send clicked + generating/stop UI confirmed -> COMPLETED
        MockDriver okDriver = new MockDriver();
        okDriver.registered = true;
        okDriver.connected = true;
        okDriver.verifiedPackages.put("meta_ai", "com.facebook.stella");
        List<UiElementInfo> generatingScreen = Arrays.asList(
            new UiElementInfo("com.facebook.stella:id/composer", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true),
            new UiElementInfo("", "TextView", "", "Creating image...", "", false, false, false, true),
            new UiElementInfo("com.facebook.stella:id/stop_btn", "ImageButton", "Stop generating", "", "", true, false, false, true)
        );
        okDriver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella", readyScreen);
        okDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", readyScreen)); // post-type
        okDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", generatingScreen)); // post-send confirmed!
        MetaAiImageTestRunner.ImageTestResult confirmed =
            new MetaAiImageTestRunner(okDriver, 20L, 0L, 0L).execute("");
        assertTrue(confirmed.ok);
        assertEquals(MetaAiImageTestRunner.Status.COMPLETED, confirmed.status);
        assertEquals("com.facebook.stella", confirmed.targetPackage);
        assertEquals(MetaAiImageTestRunner.DEFAULT_TEST_PROMPT, confirmed.promptUsed);
        assertTrue(confirmed.appOpened);
        assertTrue(confirmed.promptEntered);
        assertTrue(confirmed.sendClicked);
        assertTrue(confirmed.uiConfirmed);
        assertEquals("generation_in_progress", confirmed.confirmationSignal);
        assertEquals(1, okDriver.setTextCalls);
        assertEquals(1, okDriver.clickCalls);
    }

    private ProjectRepository createProjectWithScriptAndAudio(String projectId) {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] audio = "original-hindi-voiceover-bytes".getBytes(StandardCharsets.UTF_8);
        ProjectResult res = repo.saveProject(
            projectId,
            "Surya Namaskar",
            "सीन एक: सूर्य की ऊर्जा।\n\nसीन दो: पृथ्वी का चुंबकीय क्षेत्र।",
            "narration.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(res.ok);
        return repo;
    }

    private static void seedScenes(ProjectRepository repo, String projectId) {
        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(
            projectId,
            YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes)
        );
    }

    private static MediaProbe alwaysValidProbe() {
        return new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, true, 5000L, 1920, 1080, "video/mp4", "ok");
            }
        };
    }

    private static final class MockDriver implements AutomationDriver {
        boolean registered = false;
        boolean connected = false;
        final List<String> launchedApps = new ArrayList<>();
        final List<String> launchedUrls = new ArrayList<>();
        final java.util.Map<String, String> verifiedPackages = new java.util.HashMap<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("FOREGROUND_TIMEOUT", "timeout", "");
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        final Queue<ActionOutcome> captureQueue = new ArrayDeque<>();
        int setTextCalls = 0;
        int clickCalls = 0;
        String lastSetTextSelectorText = "";
        final List<String> setTextValues = new ArrayList<>();

        @Override
        public boolean isAccessibilityRegistered() {
            return registered;
        }

        @Override
        public boolean isAccessibilityConnected() {
            return connected;
        }

        @Override
        public boolean launchApp(String targetAlias) {
            launchedApps.add(targetAlias);
            return true;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            launchedUrls.add(url);
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? waitForegroundResult : inspectQueue.poll();
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextCalls++;
            lastSetTextSelectorText = text != null ? text : "";
            setTextValues.add(inputText != null ? inputText : "");
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickCalls++;
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("swiped " + direction, targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("back", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("tap", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return captureQueue.isEmpty()
                ? ActionOutcome.capture("ok", targetAlias, "")
                : captureQueue.poll();
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            String v = verifiedPackages.get(targetAlias);
            return v != null ? v : "";
        }
    }
}
