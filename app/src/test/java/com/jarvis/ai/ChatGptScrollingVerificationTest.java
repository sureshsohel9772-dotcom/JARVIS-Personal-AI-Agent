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
    public void repeatedScrollsReachActualBottomOfFourSceneJsonEvenWhenLastLinesLackScrollButton() throws Exception {
        ProjectRepository repo = createFourSceneProject("proj_4scene_json");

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

        // Viewport 1: stops at scene 1 (no Scroll-to-bottom button, canScrollForward=true, 1/4 scenes)
        String page1 = "{\n  \"scenes\": [\n    {\n      \"scene\": 1,\n      \"prompt\": \"Golden solar core 16:9 infographic\"\n    },";
        // Viewport 2: scene 2
        String page2 = "    {\n      \"scene\": 1,\n      \"prompt\": \"Golden solar core 16:9 infographic\"\n    },\n    {\n      \"scene\": 2,\n      \"prompt\": \"Earth magnetic shield cross-section\"\n    },";
        // Viewport 3: scene 3 + partial scene 4 (5-7 trailing lines & closing braces still below!)
        String page3 = "    {\n      \"scene\": 3,\n      \"prompt\": \"Aurora borealis glowing upper atmosphere\"\n    },\n    {\n      \"scene\": 4,\n      \"prompt\": \"Satellite solar telemetry\"";
        // Viewport 4: final closing lines + closing JSON braces + Copy action bar
        String page4 = "    {\n      \"scene\": 4,\n      \"prompt\": \"Satellite solar telemetry\"\n    }\n  ]\n}";

        driver.inspectPages = Arrays.asList(
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen), // page 0 (initial stable)
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen), // page 1 (after scroll 1)
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollableNoButtonScreen), // page 2 (after scroll 2)
            ActionOutcome.inspection("ok", "com.openai.chatgpt", bottomActionScreen)        // page 3 (after scroll 3 -> bottom!)
        );
        driver.capturePages = Arrays.asList(
            ActionOutcome.capture("ok", "com.openai.chatgpt", page1), // page 0
            ActionOutcome.capture("ok", "com.openai.chatgpt", page2), // page 1
            ActionOutcome.capture("ok", "com.openai.chatgpt", page3), // page 2
            ActionOutcome.capture("ok", "com.openai.chatgpt", page4)  // page 3
        );
        driver.baselineCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", "");

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L)
            .execute("proj_4scene_json", true);

        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(3, driver.scrollForwardCalls);
        assertEquals(0, driver.swipeCalls);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_4scene_json");
        assertTrue(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        assertEquals("4/4", artifacts.optString("chatgptImagePromptsProgress", ""));
        JSONArray prompts = artifacts.optJSONArray("chatgptImagePrompts");
        assertEquals(4, prompts.length());
        assertEquals(JsonState.COMPLETE_JSON, ChatGptResponseVerification.inspectJsonCompleteness(
            artifacts.optString("chatgptImagePromptsRaw", "")
        ));
    }

    @Test
    public void usesGestureFallbackWhenAccessibilityScrollFailsOrDoesNotMoveViewport() throws Exception {
        ProjectRepository repo = createFourSceneProject("proj_gesture_fallback");

        ScriptedScrollDriver driver = new ScriptedScrollDriver();
        driver.scrollForwardShouldFail = true; // Simulate Compose/WebView rejecting ACTION_SCROLL_FORWARD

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
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // post-type

        driver.inspectPages = Arrays.asList(
            ActionOutcome.inspection("ok", "com.openai.chatgpt", scrollingScreen), // page 0 (scroll fails)
            ActionOutcome.inspection("ok", "com.openai.chatgpt", doneScreen)       // page 1 (after swipe fallback)
        );
        String page1 = "Scene 1: First solar ray visual 16:9.\nScene 2: Magnetic belt shield diagram.";
        String page2 = "Scene 2: Magnetic belt shield diagram.\nScene 3: Upper atmosphere ions.\nScene 4: Orbital weather satellite.";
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
        assertEquals(4, repo.loadWorkflowArtifacts("proj_gesture_fallback").optJSONArray("chatgptImagePrompts").length());
    }

    @Test
    public void neverFalselyCompletesWhenStuckAtOneOfFourOrUnclosedJsonAndReportsWaitingState() throws Exception {
        ProjectRepository repo = createFourSceneProject("proj_stuck_1_of_4");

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
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.openai.chatgpt", readyScreen)); // post-type

        // Only Scene 1/4 JSON visible; viewport refuses to move on scroll/swipe!
        String partialJson = "{\n  \"scenes\": [\n    {\n      \"scene\": 1,\n      \"prompt\": \"Only first scene captured\"";
        driver.staticInspect = ActionOutcome.inspection("ok", "com.openai.chatgpt", stuckScreen);
        driver.staticCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", partialJson);
        driver.baselineCapture = ActionOutcome.capture("ok", "com.openai.chatgpt", "");

        StepOutcome outcome = new ChatGptStepAutomation(repo, driver, 50L, 2000L, 0L)
            .execute("proj_stuck_1_of_4", true);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("SCROLL_BOTTOM_NOT_REACHED", outcome.waitingReason);
        assertTrue(outcome.detail.contains("1/4"));
        assertTrue(driver.scrollForwardCalls >= 2);
        assertTrue(driver.swipeCalls >= 2);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_stuck_1_of_4");
        assertFalse(artifacts.optBoolean("chatgptImagePromptsVerified", false));
        assertEquals("1/4", artifacts.optString("chatgptImagePromptsProgress", ""));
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
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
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
