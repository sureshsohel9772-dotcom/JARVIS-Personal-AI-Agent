package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ChatGptResponseVerification.JsonState;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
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
 * JVM Unit Tests verifying repeated ChatGPT scrolling until true bottom,
 * ACTION_SCROLL_FORWARD + gesture fallback, settle & movement detection,
 * closing JSON validation, and multi-scene completeness enforcement.
 */
public class ChatGptScrollingVerificationTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void repeatedScrollsReachActualBottomOfOneSceneJsonEvenWhenLastLinesLackScrollButton() throws Exception {
        ProjectRepository repo = createSingleSceneProject("proj_one_scene_scroll");

        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        List<UiElementInfo> scrollableNoButtonScreen = Arrays.asList(
            new UiElementInfo("list", "androidx.recyclerview.widget.RecyclerView", "", "", "", false, false, true, true, true),
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );
        List<UiElementInfo> bottomActionScreen = Arrays.asList(
            new UiElementInfo("list", "androidx.recyclerview.widget.RecyclerView", "", "", "", false, false, true, true, false),
            new UiElementInfo("copy_btn", "Button", "Copy", "Copy", true, false, false, true),
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // post-type

        String promptLine = "      \"prompt\": \"A long, detailed 16:9 4K infographic prompt with pale dotted background, navy Hindi headline, cyan arrows, hand-drawn panels and light-blue shading.\"";
        String page1 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n" + promptLine;
        String page2 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n" + promptLine + "\n    }";
        String page3 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n" + promptLine + "\n    }\n  ]";
        String page4 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n" + promptLine + "\n    }\n  ]\n}";

        driver.inspectPages = Arrays.asList(
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen),
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen),
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen),
            ActionOutcome.inspection("ok", "com.openai.chatgpt", bottomActionScreen)
        );
        driver.capturePages = Arrays.asList(
            ActionOutcome.capture("ok", "com.openai.chatgpt", page1),
            ActionOutcome.capture("ok", "com.openai.chatgpt", page2),
            ActionOutcome.capture("ok", "com.openai.chatgpt", page3),
            ActionOutcome.capture("ok", "com.openai.chatgpt", page4)
        );
        driver.baselineCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", "");

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L)
            .execute("proj_one_scene_scroll", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(3, driver.scrollForwardCalls);
        assertEquals(0, driver.swipeCalls);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_one_scene_scroll");
        assertTrue(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        JSONArray prompts = artifacts.optJSONArray("chatgptImagePrompts");
        assertEquals(1, prompts.length());
        assertTrue(prompts.getString(0).contains("long, detailed"));
        assertEquals(JsonState.COMPLETE_JSON, ChatGptResponseVerification.inspectJsonCompleteness(
            artifacts.optString("chatgptImagePromptsRaw", "")
        ));
    }

    @Test
    public void usesGestureFallbackWhenAccessibilityScrollFailsOrDoesNotMoveViewport() throws Exception {
        ProjectRepository repo = createSingleSceneProject("proj_gesture_fallback");

        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.scrollForwardShouldFail = true;

        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        List<UiElementInfo> scrollingScreen = Arrays.asList(
            new UiElementInfo("web", "android.webkit.WebView", "", "", "", false, false, true, true, false),
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );
        List<UiElementInfo> doneScreen = Arrays.asList(
            new UiElementInfo("web", "android.webkit.WebView", "", "", "", false, false, true, true, false),
            new UiElementInfo("copy_btn", "Button", "Copy", "Copy", true, false, false, true),
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        driver.inspectPages = Arrays.asList(
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollingScreen),
            ActionOutcome.inspection("ok", "com.openai.chatgpt", doneScreen)
        );
        String page1 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n      \"prompt\": \"Single-scene prompt begins";
        String page2 = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n      \"prompt\": \"Single-scene prompt begins and is now complete.\"\n    }\n  ]\n}";
        driver.capturePages = Arrays.asList(
            ActionOutcome.capture("ok", "com.openai.chatgpt", page1),
            ActionOutcome.capture("ok", "com.openai.chatgpt", page2)
        );
        driver.baselineCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", "");

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L)
            .execute("proj_gesture_fallback", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.scrollForwardCalls);
        assertEquals(1, driver.swipeCalls);
        assertEquals(Collections.singletonList("up"), driver.swipeDirections);
        assertEquals(1, repo.loadWorkflowArtifacts("proj_gesture_fallback")
            .optJSONArray("chatgptImagePrompts").length());
    }

    @Test
    public void neverFalselyCompletesWhenStuckOnTruncatedSingleSceneJsonAndReportsWaitingState() throws Exception {
        ProjectRepository repo = createSingleSceneProject("proj_stuck_one_scene");

        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        List<UiElementInfo> readyScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true),
            new UiElementInfo("send", "Button", "Send prompt", "Send", true, false, false, true)
        );
        List<UiElementInfo> stuckScreen = Arrays.asList(
            new UiElementInfo("list", "androidx.recyclerview.widget.RecyclerView", "", "", "", false, false, true, true, true),
            new UiElementInfo("scroll_btn", "Button", "Scroll to bottom", "", true, false, false, true),
            new UiElementInfo("input", "EditText", "Prompt", "Message ChatGPT", true, true, false, true)
        );

        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen);
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen));
        String partialJson = "{\n  \"prompts\": [\n    {\n      \"scene_number\": 1,\n      \"prompt\": \"Only first scene captured";
        driver.staticInspect = ActionOutcome.inspection("ok", "com.openai.chatgpt", stuckScreen);
        driver.staticCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", partialJson);
        driver.baselineCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", "");

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L)
            .execute("proj_stuck_one_scene", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("SCROLL_BOTTOM_NOT_REACHED", outcome.waitingReason);
        assertTrue(outcome.detail.contains("1/1"));
        assertTrue(driver.scrollForwardCalls >= 2);
        assertTrue(driver.swipeCalls >= 2);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_stuck_one_scene");
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        JSONArray prompts = artifacts.optJSONArray("chatgptImagePrompts");
        assertTrue(prompts == null || prompts.length() == 0);
    }

    @Test
    public void overlapMergePreservesRepeatedJsonBracesAndVerifiesClosureAndSceneCounts() {
        String chunk1 = "{\n  \"scenes\": [\n    {\n      \"scene\": 1,\n      \"prompt\": \"Solar orbit visual\"\n    },";
        String chunk2 = "    {\n      \"scene\": 1,\n      \"prompt\": \"Solar orbit visual\"\n    },\n    {\n      \"scene\": 2,\n      \"prompt\": \"Earth magnetic field\"\n    },";
        String chunk3 = "    {\n      \"scene\": 3,\n      \"prompt\": \"Aurora glowing sky\"\n    },\n    {\n      \"scene\": 4,\n      \"prompt\": \"Satellite sensor\"\n    }\n  ]\n}";

        String step12 = ChatGptResponseVerification.mergeResponseParts(chunk1, chunk2);
        String full = ChatGptResponseVerification.mergeResponseParts(step12, chunk3);

        assertEquals(JsonState.COMPLETE_JSON, ChatGptResponseVerification.inspectJsonCompleteness(full));
        assertEquals(4, ChatGptResponseVerification.countCapturedScenes(full));
        List<String> prompts = ChatGptResponseVerification.extractStructuredPrompts(full);
        assertEquals(4, prompts.size());
        assertTrue(prompts.get(3).contains("Scene 4: Satellite sensor"));

        String truncated = "{\n  \"scenes\": [\n    {\n      \"scene\": 1,\n      \"prompt\": \"Only scene one\"\n    }";
        assertEquals(JsonState.TRUNCATED_JSON, ChatGptResponseVerification.inspectJsonCompleteness(truncated));
        assertEquals(1, ChatGptResponseVerification.countCapturedScenes(truncated));
    }

    @Test
    public void resumedVerifiedSendRecoversLostTargetAndSavesWithoutSendingAgain() throws Exception {
        String id = "proj_focus_resume";
        ProjectRepository repo = createSingleSceneProject(id);
        JSONObject artifacts = repo.loadWorkflowArtifacts(id);
        String excerpt = artifacts.getJSONArray("scenes").getJSONObject(0).getString("scriptExcerpt").trim();
        String prompt = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            artifacts.optString("title", "My YouTube Project"), 1, excerpt);
        String previous = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Old baseline, never save this.\"}]}";
        String answer = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Complete fresh Hindi infographic prompt.\"}]}";
        assertTrue(repo.updateWorkflowArtifacts(id, a -> {
            JSONObject pending = new JSONObject();
            pending.put("scene", 1);
            pending.put("promptHash", ProjectRepository.computeSha256Hex(prompt.getBytes(StandardCharsets.UTF_8)));
            pending.put("baseline", previous);
            a.put("chatgptImagePromptsRawPendingSubmission", pending);
        }));

        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.adaptive = true;
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", Collections.emptyList());
        driver.staticInspect = ActionOutcome.error("TARGET_APP_UNAVAILABLE", "Active window unavailable", "");
        driver.baselineCapture = ActionOutcome.capture(ChatGptClipboardCapture.SOURCE, "com.openai.chatgpt", previous);
        driver.staticCapture = ActionOutcome.capture(ChatGptClipboardCapture.SOURCE, "com.openai.chatgpt", answer);

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L).execute(id, true);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.recoveryCalls);
        assertEquals(0, driver.typeCalls);
        assertEquals(0, driver.clickCalls);
        JSONObject saved = repo.loadWorkflowArtifacts(id);
        assertEquals("Complete fresh Hindi infographic prompt.", saved.getJSONArray("chatgptImagePrompts").getString(0));
        assertFalse(saved.has("chatgptImagePromptsRawPendingSubmission"));
    }

    @Test
    public void adaptiveCaptureSwipesEvenWithoutScrollableNodeAndVerifiesCompleteResponse() throws Exception {
        String id = "proj_adaptive_hidden_copy";
        ProjectRepository repo = createSingleSceneProject(id);
        JSONObject a = repo.loadWorkflowArtifacts(id);
        String prompt = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            a.optString("title", "My YouTube Project"), 1,
            a.getJSONArray("scenes").getJSONObject(0).getString("scriptExcerpt").trim());
        assertTrue(repo.updateWorkflowArtifacts(id, value -> {
            JSONObject pending = new JSONObject();
            pending.put("scene", 1);
            pending.put("promptHash", ProjectRepository.computeSha256Hex(prompt.getBytes(StandardCharsets.UTF_8)));
            pending.put("baseline", "");
            value.put("chatgptImagePromptsRawPendingSubmission", pending);
        }));
        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.adaptive = true;
        List<UiElementInfo> noScrollNode = Collections.singletonList(
            new UiElementInfo("input", "EditText", "Ask ChatGPT", "", true, true, false, true));
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", noScrollNode);
        driver.inspectPages = Arrays.asList(driver.waitForegroundResult, driver.waitForegroundResult);
        driver.capturePages = Arrays.asList(
            ActionOutcome.capture("visible clipped", "com.openai.chatgpt",
                "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Long infographic"),
            ActionOutcome.capture(ChatGptClipboardCapture.SOURCE, "com.openai.chatgpt",
                "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Long infographic prompt fully copied.\"}]}"));
        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L).execute(id, true);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.swipeCalls);
        assertEquals(0, driver.typeCalls);
        assertEquals(0, driver.clickCalls);
        assertEquals("Long infographic prompt fully copied.",
            repo.loadWorkflowArtifacts(id).getJSONArray("chatgptImagePrompts").getString(0));
    }

    @Test public void resumedReadyFullCopyIsSavedWithoutTypingAgain() throws Exception {
        String id = "proj_already_copied";
        ProjectRepository repo = createSingleSceneProject(id);
        JSONObject a = repo.loadWorkflowArtifacts(id);
        String prompt = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            a.optString("title", "My YouTube Project"), 1,
            a.getJSONArray("scenes").getJSONObject(0).getString("scriptExcerpt").trim());
        assertTrue(repo.updateWorkflowArtifacts(id, value -> {
            JSONObject pending = new JSONObject();
            pending.put("scene", 1);
            pending.put("promptHash", ProjectRepository.computeSha256Hex(prompt.getBytes(StandardCharsets.UTF_8)));
            pending.put("baseline", "");
            value.put("chatgptImagePromptsRawPendingSubmission", pending);
        }));
        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.adaptive = true;
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", Collections.emptyList());
        driver.staticCapture = ActionOutcome.capture(ChatGptClipboardCapture.SOURCE, "com.openai.chatgpt",
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Already completed current scene.\"}]}");
        StepOutcome result = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L).execute(id, true);
        assertEquals(StepOutcome.Type.COMPLETED, result.type);
        assertEquals(0, driver.typeCalls);
        assertEquals(0, driver.clickCalls);
        assertEquals("Already completed current scene.",
            repo.loadWorkflowArtifacts(id).getJSONArray("chatgptImagePrompts").getString(0));
    }

    @Test public void blankWelcomeRequiresExplicitHomeTextAndNoResponseControls() {
        List<UiElementInfo> home = Arrays.asList(
            new UiElementInfo("welcome", "TextView", "", "What's on your mind today?", false, false, false, true),
            new UiElementInfo("input", "EditText", "Ask ChatGPT", "", true, true, false, true));
        assertTrue(ChatGptStepAutomation.isVerifiedEmptyWelcome(home));
        List<UiElementInfo> newHome = Arrays.asList(
            new UiElementInfo("greeting", "TextView", "Hi there", "", false, false, false, true),
            new UiElementInfo("welcome", "TextView", "What can I do for you?", "", false, false, false, true),
            home.get(1));
        assertTrue(ChatGptStepAutomation.isVerifiedEmptyWelcome(newHome));
        List<UiElementInfo> newHomeWithHistory = new ArrayList<>(newHome);
        newHomeWithHistory.add(new UiElementInfo("copy", "Button", "Copy", "", true, false, false, true));
        assertFalse(ChatGptStepAutomation.isVerifiedEmptyWelcome(newHomeWithHistory));
        List<UiElementInfo> newHomeWithScroll = new ArrayList<>(newHome);
        newHomeWithScroll.add(new UiElementInfo("history", "View", "", "", false, false, true, true));
        assertFalse(ChatGptStepAutomation.isVerifiedEmptyWelcome(newHomeWithScroll));
        assertFalse(ChatGptStepAutomation.isVerifiedEmptyWelcome(Collections.singletonList(home.get(1))));
        List<UiElementInfo> existingChat = new ArrayList<>(home);
        existingChat.add(new UiElementInfo("copy", "Button", "Copy", "", true, false, false, true));
        assertFalse(ChatGptStepAutomation.isVerifiedEmptyWelcome(existingChat));
    }

    @Test public void resumePendingOnNewWelcomeReentersOnlyUnfinishedPrompt() throws Exception {
        String id = "proj_resume_new_welcome";
        ProjectRepository repo = createSingleSceneProject(id);
        JSONObject a = repo.loadWorkflowArtifacts(id);
        String prompt = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            a.optString("title", "My YouTube Project"), 1,
            a.getJSONArray("scenes").getJSONObject(0).getString("scriptExcerpt").trim());
        assertTrue(repo.updateWorkflowArtifacts(id, value -> {
            JSONObject pending = new JSONObject();
            pending.put("scene", 1);
            pending.put("promptHash", ProjectRepository.computeSha256Hex(prompt.getBytes(StandardCharsets.UTF_8)));
            pending.put("baseline", "");
            value.put("chatgptImagePromptsRawPendingSubmission", pending);
        }));
        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.adaptive = true;
        driver.draftState = "EMPTY";
        driver.failTextEntry = true;
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", Arrays.asList(
            new UiElementInfo("welcome", "TextView", "What can I do for you?", "", false, false, false, true),
            new UiElementInfo("input", "EditText", "Ask ChatGPT", "", true, true, false, true)));
        StepOutcome result = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L).execute(id, true);
        // Stop after entry so this test isolates the resume recovery branch.
        assertEquals(StepOutcome.Type.WAITING_USER, result.type);
        assertEquals(1, driver.typeCalls);
        assertEquals(prompt, driver.lastEnteredText);
        assertEquals(0, driver.clickCalls);
    }

    @Test public void recognizesNonClickableJumpLabelAndNotLongResponseText() {
        UiElementInfo label = new UiElementInfo("", "View", "Jump to bottom", "", false, false, false, true);
        assertEquals(label, UiCheckHelper.findScrollToBottomButton(Collections.singletonList(label)));
        UiElementInfo prose = new UiElementInfo("", "TextView", "", "Finally scroll to bottom of the infographic", false, false, false, true);
        assertEquals(null, UiCheckHelper.findScrollToBottomButton(Collections.singletonList(prose)));
    }

    @Test public void visualDownArrowMovesToCompleteResponseWithoutManualSwipe() throws Exception {
        String id = "proj_visual_down";
        ProjectRepository repo = createSingleSceneProject(id);
        JSONObject a = repo.loadWorkflowArtifacts(id);
        String prompt = YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(
            a.optString("title", "My YouTube Project"), 1,
            a.getJSONArray("scenes").getJSONObject(0).getString("scriptExcerpt").trim());
        assertTrue(repo.updateWorkflowArtifacts(id, value -> {
            JSONObject pending = new JSONObject();
            pending.put("scene", 1);
            pending.put("promptHash", ProjectRepository.computeSha256Hex(prompt.getBytes(StandardCharsets.UTF_8)));
            pending.put("baseline", "");
            value.put("chatgptImagePromptsRawPendingSubmission", pending);
        }));
        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.adaptive = true;
        driver.visualBottom = true;
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.openai.chatgpt", Collections.emptyList());
        driver.inspectPages = Arrays.asList(driver.waitForegroundResult, driver.waitForegroundResult);
        driver.capturePages = Arrays.asList(
            ActionOutcome.capture("visible clipped", "com.openai.chatgpt", "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Long"),
            ActionOutcome.capture(ChatGptClipboardCapture.SOURCE, "com.openai.chatgpt",
                "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Complete visual jump response.\"}]}"));
        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L).execute(id, true);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(1, driver.visualTaps);
        assertEquals(0, driver.swipeCalls);
        assertEquals(0, driver.typeCalls);
        assertEquals("Complete visual jump response.", repo.loadWorkflowArtifacts(id)
            .getJSONArray("chatgptImagePrompts").getString(0));
    }

    private ProjectRepository createSingleSceneProject(String projectId) {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] audio = "voice-over-bytes".getBytes(StandardCharsets.UTF_8);
        String script = "यह एक ही Scene का मूल हिंदी विवरण है।";
        ProjectResult res = repo.saveProject(
            projectId,
            "Single Scene",
            script,
            "voice.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(res.ok);
        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        assertEquals(1, scenes.size());
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));
        return repo;
    }

    private ProjectRepository createFourSceneProject(String projectId) {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] audio = "voice-over-bytes".getBytes(StandardCharsets.UTF_8);
        String fourSceneScript = "सीन एक: सूर्य की ऊर्जा।\n\nसीन दो: पृथ्वी का चुंबकीय क्षेत्र।\n\nसीन तीन: ध्रुवीय ज्योति।\n\nसीन चार: अंतरिक्ष मौसम उपग्रह।";
        ProjectResult res = repo.saveProject(
            projectId,
            "Space Science",
            fourSceneScript,
            "voice.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(res.ok);
        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        assertEquals(4, scenes.size());
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));
        return repo;
    }

    private static final class ScriptedScrollDriver implements AutomationDriver {
        ActionOutcome waitForegroundResult;
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        List<ActionOutcome> inspectPages = Collections.emptyList();
        List<ActionOutcome> capturePages = Collections.emptyList();
        ActionOutcome baselineCapture;
        ActionOutcome staticInspect;
        ActionOutcome staticCapture;
        boolean scrollForwardShouldFail = false;

        boolean adaptive = false;
        String draftState = "OTHER";
        boolean failTextEntry = false;
        String lastEnteredText = "";
        @Override public String chatGptDraftState(String expected) { return draftState; }
        boolean visualBottom = false;
        int visualTaps = 0;
        @Override public ActionOutcome findChatGptVisualBottom() {
            if (!visualBottom) return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "not available", "com.openai.chatgpt");
            UiElementInfo arrow = new UiElementInfo("", "VisualBottomIcon", "Verified visual jump to bottom", "",
                "", true, false, false, true, 520, 1860, 560, 1900);
            return ActionOutcome.inspection("verified arrow", "com.openai.chatgpt", Collections.singletonList(arrow));
        }
        int recoveryCalls = 0;
        int typeCalls = 0;
        int clickCalls = 0;

        @Override public boolean supportsAdaptiveUiActions() { return adaptive; }
        @Override public ActionOutcome recoverChatGptForeground(long timeoutMs) {
            recoveryCalls++;
            staticInspect = waitForegroundResult;
            return waitForegroundResult;
        }

        int pageIndex = 0;
        int captureCursor = 0;
        boolean baselineConsumed = false;
        int scrollForwardCalls = 0;
        int swipeCalls = 0;
        final List<String> swipeDirections = new ArrayList<>();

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
            return true;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (!inspectQueue.isEmpty()) {
                return inspectQueue.poll();
            }
            if (staticInspect != null) {
                return staticInspect;
            }
            if (!inspectPages.isEmpty()) {
                int idx = Math.min(pageIndex, inspectPages.size() - 1);
                return inspectPages.get(idx);
            }
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            typeCalls++;
            lastEnteredText = inputText;
            if (failTextEntry) return ActionOutcome.error("ACTION_FAILED", "test stops after entry", targetAlias);
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickCalls++;
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            if (visualBottom) {
                visualTaps++;
                pageIndex = Math.min(pageIndex + 1, inspectPages.size() - 1);
            }
            return ActionOutcome.success("Tapped", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            scrollForwardCalls++;
            if (scrollForwardShouldFail) {
                return ActionOutcome.error("ACTION_FAILED", "scroll unsupported", targetAlias);
            }
            if (!inspectPages.isEmpty() && captureCursor >= 2) {
                pageIndex = Math.min(pageIndex + 1, inspectPages.size() - 1);
            }
            return ActionOutcome.success("Scrolled forward", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            swipeCalls++;
            swipeDirections.add(direction);
            if (!inspectPages.isEmpty() && captureCursor >= 2) {
                pageIndex = Math.min(pageIndex + 1, inspectPages.size() - 1);
            }
            return ActionOutcome.success("Swiped " + direction, targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("back", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            if (!baselineConsumed && baselineCapture != null) {
                baselineConsumed = true;
                return baselineCapture;
            }
            if (staticCapture != null) {
                return staticCapture;
            }
            if (!capturePages.isEmpty()) {
                int idx = Math.min(pageIndex, capturePages.size() - 1);
                captureCursor++;
                return capturePages.get(idx);
            }
            return ActionOutcome.capture("ok", targetAlias, "");
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "com.openai.chatgpt";
        }
    }
}
