package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Phase 2 Step 4 & Step 5 ChatGPT automation handler:
 * launches ChatGPT -> waits for foreground -> inspects & verifies editable prompt field ->
 * inputs prompt and verifies entered text -> confirms & clicks Send ->
 * waits for completed response -> captures and persists prompts into workflow_artifacts.json.
 * Never marks step COMPLETED without verified saved prompt output.
 */
public class ChatGptStepAutomation {

    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long RESPONSE_TIMEOUT_MS = 60000L;
    private static final long POLL_INTERVAL_MS = 1200L;
    private static final int MAX_TRANSIENT_INSPECT_MISSES = 3;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final long foregroundTimeoutMs;
    private final long responseTimeoutMs;
    private final long pollIntervalMs;

    public ChatGptStepAutomation(ProjectRepository projectRepository, AutomationDriver driver) {
        this(
            projectRepository,
            driver,
            FOREGROUND_TIMEOUT_MS,
            RESPONSE_TIMEOUT_MS,
            POLL_INTERVAL_MS
        );
    }

    public ChatGptStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs,
        long responseTimeoutMs,
        long pollIntervalMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.responseTimeoutMs = responseTimeoutMs;
        this.pollIntervalMs = pollIntervalMs;
    }

    public StepOutcome execute(String projectId, boolean imagePrompts) {
        if (imagePrompts) {
            return executeOneScene(projectId, true);
        }

        // Animation prompts are generated scene-by-scene, but the task remains in this
        // step until every scene is saved. Do not pause for a manual Confirm Step after
        // each successful scene.
        JSONObject initial = projectRepository.loadWorkflowArtifacts(projectId);
        int sceneCount = initial != null ? initial.optInt("sceneCount", 0) : 0;
        if (sceneCount <= 0) {
            return executeOneScene(projectId, false);
        }
        for (int i = 0; i < sceneCount; i++) {
            JSONObject before = projectRepository.loadWorkflowArtifacts(projectId);
            JSONArray beforePrompts = before != null
                ? before.optJSONArray("chatgptAnimationPrompts") : null;
            int beforeCount = beforePrompts != null ? beforePrompts.length() : 0;

            StepOutcome outcome = executeOneScene(projectId, false);
            if (outcome.type != StepOutcome.Type.WAITING_USER
                || !"NEXT_SCENE_READY".equals(outcome.waitingReason)) {
                return outcome;
            }

            JSONObject after = projectRepository.loadWorkflowArtifacts(projectId);
            JSONArray afterPrompts = after != null
                ? after.optJSONArray("chatgptAnimationPrompts") : null;
            int afterCount = afterPrompts != null ? afterPrompts.length() : 0;
            if (afterCount != beforeCount + 1) {
                return StepOutcome.retryableError(
                    "Animation prompt progress could not be verified; automatic continuation stopped safely."
                );
            }
        }
        // Re-read the repository and verify the complete ordered list before advancing.
        return executeOneScene(projectId, false);
    }

    private StepOutcome executeOneScene(String projectId, boolean imagePrompts) {
        String stepLabel = imagePrompts
            ? "ChatGPT Image Prompt Generation"
            : "ChatGPT Animation Prompt Generation";
        String verifiedFlagKey = imagePrompts
            ? "chatgptImagePromptsVerified"
            : "chatgptAnimationPromptsVerified";
        String promptsArrayKey = imagePrompts
            ? "chatgptImagePrompts"
            : "chatgptAnimationPrompts";
        String rawResponseKey = imagePrompts
            ? "chatgptImagePromptsRaw"
            : "chatgptAnimationPromptsRaw";
        String shaKey = imagePrompts
            ? "chatgptImagePromptsSha256"
            : "chatgptAnimationPromptsSha256";

        JSONObject existingArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        int expectedSceneCount = existingArtifacts != null
            ? existingArtifacts.optInt("sceneCount", 0)
            : 0;
        if (expectedSceneCount <= 0) {
            return StepOutcome.waitingUser(
                stepLabel + ": Scene count उपलब्ध नहीं है।",
                "SCENE_SEGMENTATION_MISSING",
                "पहले Original Script सेव करके Scene Segmentation पूरा करें।"
            );
        }

        JSONArray savedPrompts = existingArtifacts != null
            ? existingArtifacts.optJSONArray(promptsArrayKey)
            : null;
        int savedSceneCount = savedPrompts != null ? savedPrompts.length() : 0;
        if (savedSceneCount > expectedSceneCount) {
            return StepOutcome.waitingUser(
                stepLabel + ": Saved prompt list में अपेक्षित scenes से अधिक entries हैं।",
                "SCENE_PROMPT_STORE_INVALID",
                "Project artifacts की जाँच करें; कोई prompt अपने-आप overwrite नहीं किया गया।"
            );
        }
        for (int i = 0; i < savedSceneCount; i++) {
            if (savedPrompts.optString(i, "").trim().isEmpty()) {
                return StepOutcome.waitingUser(
                    stepLabel + ": Scene " + (i + 1) + " का saved prompt खाली है।",
                    "SCENE_PROMPT_STORE_INVALID",
                    "अधूरी prompt entry ठीक करें; अगला Scene अभी शुरू नहीं किया गया।"
                );
            }
        }

        if (savedSceneCount == expectedSceneCount) {
            if (existingArtifacts != null && !existingArtifacts.optBoolean(verifiedFlagKey, false)) {
                projectRepository.updateWorkflowArtifacts(projectId, artifacts ->
                    artifacts.put(verifiedFlagKey, true)
                );
            }
            return StepOutcome.completed(
                stepLabel + " verified (" + savedSceneCount + "/" + expectedSceneCount
                    + " scenes saved in order)."
            );
        }

        final int sceneIndex = savedSceneCount;
        final int sceneNumber = sceneIndex + 1;
        String promptText = resolvePromptTemplate(
            projectId,
            existingArtifacts,
            imagePrompts,
            sceneIndex
        );
        if (promptText.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": Scene " + sceneNumber + " का prompt template तैयार नहीं है।",
                "PROMPT_TEMPLATE_MISSING",
                "पहले Original Script सेव करके Scene Segmentation पूरा करें।"
            );
        }

        if (!driver.isAccessibilityRegistered()) {
            return StepOutcome.waitingUser(
                stepLabel + ": Accessibility Service इस build में पंजीकृत नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "ChatGPT में prompts स्वयं जनरेट करें और JARVIS Dashboard में पेस्ट/Confirm Step करें।"
            );
        }

        if (!driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                stepLabel + ": Android Accessibility Service बंद या disconnected है।",
                "ACCESSIBILITY_DISCONNECTED",
                "Settings → Accessibility में JARVIS को चालू करें, फिर Resume या Confirm Step दबाएँ।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled before opening ChatGPT.");
        }

        boolean launched = driver.launchApp("chatgpt");
        if (!launched) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT ऐप या वेब लक्ष्य खोला नहीं जा सका।",
                "CHATGPT_LAUNCH_FAILED",
                "ChatGPT ऐप इंस्टॉल/लॉगिन जांचें, स्वयं खोलकर prompts पेस्ट करें और Confirm Step दबाएँ।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled while opening ChatGPT.");
        }

        ActionOutcome fg = driver.waitForForeground("chatgpt", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "CHATGPT_FOREGROUND_TIMEOUT",
                "ChatGPT स्क्रीन सामने लाएँ, login/CAPTCHA जांचें और Resume या Confirm Step दबाएँ।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT में Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "ChatGPT में स्वयं Login या CAPTCHA पूरा करें, फिर Resume दबाएँ।"
            );
        }

        String screenError = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!screenError.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT स्क्रीन पर त्रुटि दिखी: " + screenError,
                "CHATGPT_ERROR_DETECTED",
                "ChatGPT में त्रुटि ठीक करें (या नया chat खोलें) और Resume दबाएँ।"
            );
        }

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        if (inputField == null) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT में editable prompt input फ़ील्ड नहीं मिला।",
                "PROMPT_FIELD_NOT_FOUND",
                "ChatGPT की मुख्य चैट स्क्रीन खोलें और Resume या Confirm Step दबाएँ।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled before entering the prompt.");
        }

        ActionOutcome baselineCapture = driver.captureVisibleResponse("chatgpt");
        String baselineText = baselineCapture.ok ? baselineCapture.capturedText : "";

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled before entering the prompt.");
        }

        ActionOutcome typed = driver.setText(
            inputField.viewId,
            inputField.contentDesc,
            UiCheckHelper.resolveInputSelectorText(inputField),
            promptText,
            "chatgpt"
        );
        if (!typed.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": Prompt दर्ज या सत्यापित नहीं हो सका (" + typed.detail + ")।",
                "PROMPT_INPUT_FAILED",
                "ChatGPT input बॉक्स में prompt स्वयं पेस्ट करें और भेजें।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled after prompt entry; Send was not pressed.");
        }

        if (pollIntervalMs > 0L) {
            try {
                Thread.sleep(Math.min(300L, pollIntervalMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return StepOutcome.retryableError("Interrupted before ChatGPT Send check.");
            }
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled before checking the Send button.");
        }

        ActionOutcome postTypeInspect = driver.inspectScreen("chatgpt");
        if (!postTypeInspect.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": Send करने से पहले ChatGPT स्क्रीन की पुनः जाँच विफल रही।",
                "POST_TYPE_INSPECT_FAILED",
                "ChatGPT में prompt की जांच करें, स्वयं Send दबाएँ और प्राप्त output सेव करें।"
            );
        }
        if (UiCheckHelper.containsLoginOrCaptcha(postTypeInspect.elements)) {
            return StepOutcome.waitingUser(
                stepLabel + ": Prompt दर्ज करने के बाद Login / CAPTCHA दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Login/CAPTCHA पूरा करके Confirm Step दबाएँ।"
            );
        }

        UiElementInfo confirmedField = UiCheckHelper.findPromptInputField(postTypeInspect.elements);
        UiElementInfo sendButton = UiCheckHelper.findEnabledSendButton(postTypeInspect.elements);
        if (confirmedField == null || sendButton == null) {
            return StepOutcome.waitingUser(
                stepLabel + ": सक्षम Send बटन या input फ़ील्ड की पुष्टि नहीं हुई; Send क्लिक नहीं किया गया।",
                "SEND_BUTTON_NOT_CONFIRMED",
                "ChatGPT में भरा गया prompt जांचें, Send दबाएँ और जवाब पूरा होने पर JARVIS में सेव करें।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser(
                stepLabel + ": Scene " + sceneNumber + " भेजने से पहले Task रोक दिया गया।",
                "TASK_INTERRUPTED",
                "Task की स्थिति जाँचें; Resume करने पर यही Scene फिर से verify होगा।"
            );
        }
        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(
                stepLabel + ": Cancelled before ChatGPT Send; no new prompt was submitted."
            );
        }

        ActionOutcome clickRes = driver.click(
            sendButton.viewId,
            sendButton.contentDesc,
            sendButton.text,
            "chatgpt"
        );
        if (!clickRes.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": Send बटन पर क्लिक विफल रहा (" + clickRes.detail + ")।",
                "SEND_CLICK_FAILED",
                "ChatGPT में Send स्वयं दबाएँ और पूरा जवाब सेव करें।"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled after Send; response capture stopped.");
        }

        ResponseWaitResult waited = waitForCompletedResponse(baselineText, promptText, expectedSceneCount);
        if (!waited.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": " + waited.detail,
                waited.waitingReason,
                "ChatGPT में पूरा जवाब आने पर उसे कॉपी कर JARVIS Dashboard में Save करें।"
            );
        }

        if (ChatGptResponseExtractor.isOnlyUiChrome(waited.responseText)) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT स्क्रीन से केवल UI chrome / action buttons मिले, वास्तविक जवाब नहीं मिला।",
                "EMPTY_RESPONSE",
                "ChatGPT में पूरा जवाब आने पर उसे कॉपी कर JARVIS Dashboard में Save करें।"
            );
        }

        String extractedPrompt = parseSingleScenePrompt(
            waited.responseText,
            sceneNumber,
            !imagePrompts
        );
        if (extractedPrompt.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT का जवाब Scene " + sceneNumber
                    + " के लिए ठीक एक valid prompt JSON item नहीं था।",
                "SCENE_PROMPT_JSON_INVALID",
                "Scene " + sceneNumber + " के लिए केवल एक prompt वाला JSON दें और scene_number "
                    + sceneNumber + " रखें। अगला Scene अभी नहीं बनाया जाएगा।"
            );
        }

        final String promptToSave = extractedPrompt;
        final String rawResponse = waited.responseText;
        final boolean[] appended = {false};
        boolean saved = projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
            JSONArray arr = artifacts.optJSONArray(promptsArrayKey);
            if (arr == null) arr = new JSONArray();
            if (arr.length() == sceneIndex) {
                arr.put(promptToSave);
                appended[0] = true;
            } else if (arr.length() == sceneIndex + 1
                && promptToSave.equals(arr.optString(sceneIndex, ""))) {
                // Idempotent recovery if the same scene was saved immediately before a retry.
                appended[0] = true;
            }
            if (!appended[0]) return;

            artifacts.put(promptsArrayKey, arr);
            artifacts.put(rawResponseKey, rawResponse);
            JSONArray rawByScene = artifacts.optJSONArray(rawResponseKey + "ByScene");
            if (rawByScene == null) rawByScene = new JSONArray();
            if (rawByScene.length() == sceneIndex) rawByScene.put(rawResponse);
            artifacts.put(rawResponseKey + "ByScene", rawByScene);
            artifacts.put(shaKey, ProjectRepository.computeSha256Hex(
                arr.toString().getBytes(StandardCharsets.UTF_8)
            ));
            artifacts.put(verifiedFlagKey, arr.length() == expectedSceneCount);
        });

        if (!saved || !appended[0]) {
            return StepOutcome.retryableError(
                "Scene " + sceneNumber + " prompt could not be appended in strict scene order."
            );
        }

        JSONObject savedArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        JSONArray finalPrompts = savedArtifacts != null
            ? savedArtifacts.optJSONArray(promptsArrayKey)
            : null;
        int finalCount = finalPrompts != null ? finalPrompts.length() : 0;
        String savedSha = savedArtifacts != null ? savedArtifacts.optString(shaKey, "") : "";
        if (finalCount < expectedSceneCount) {
            return StepOutcome.waitingUser(
                stepLabel + ": Scene " + sceneNumber + "/" + expectedSceneCount
                    + " का एक prompt सेव और verify हो गया।",
                "NEXT_SCENE_READY",
                "Scene " + sceneNumber + " पूरा है। अगला Scene " + (sceneNumber + 1)
                    + " बनाने के लिए Confirm Step दबाएँ। एक बार में केवल एक Scene बनेगा।"
            );
        }

        return StepOutcome.completed(
            stepLabel + ": सभी " + finalCount + "/" + expectedSceneCount
                + " scene prompts क्रम से सेव और verify हो गए (sha256="
                + shortSha(savedSha) + ")."
        );
    }

    private ResponseWaitResult waitForCompletedResponse(
        String baselineText,
        String submittedPrompt,
        int expectedSceneCount
    ) {
        long deadline = System.currentTimeMillis() + responseTimeoutMs;
        String previousDiff = "";
        String accumulatedPrefix = "";
        String pendingScrollSignature = "";
        int stablePolls = 0;
        int consecutiveInspectMisses = 0;
        int scrollForwardAttempts = 0;
        int unchangedAfterSwipe = 0;
        boolean scrollButtonClicked = false;
        boolean gestureFallbackUsed = false;
        boolean sawStreamingOrPending = false;
        boolean sawUserPromptOnly = false;
        boolean sawCaptureAttempt = false;
        final int maxScrollForwardAttempts = 12;

        while (System.currentTimeMillis() <= deadline) {
            if (Thread.currentThread().isInterrupted()) {
                return ResponseWaitResult.fail(
                    "TASK_INTERRUPTED",
                    "ChatGPT automation was interrupted by Stop or Cancel."
                );
            }
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return ResponseWaitResult.fail(
                        "INTERRUPTED",
                        "Interrupted while waiting for ChatGPT."
                    );
                }
            }

            ActionOutcome inspect = driver.inspectScreen("chatgpt");
            if (!inspect.ok) {
                if ("SERVICE_DISABLED".equals(inspect.code)
                    || "SERVICE_DISCONNECTED".equals(inspect.code)) {
                    return ResponseWaitResult.fail(
                        "ACCESSIBILITY_DISCONNECTED",
                        "Accessibility Service disconnected while waiting for ChatGPT ("
                            + inspect.detail + ")।"
                    );
                }
                consecutiveInspectMisses++;
                if (consecutiveInspectMisses > MAX_TRANSIENT_INSPECT_MISSES) {
                    return ResponseWaitResult.fail(
                        "TARGET_APP_LOST",
                        "ChatGPT स्क्रीन से हट गया (" + inspect.detail + ")।"
                    );
                }
                continue;
            }
            consecutiveInspectMisses = 0;

            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return ResponseWaitResult.fail(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "जवाब की प्रतीक्षा के दौरान Login/CAPTCHA दिखाई दिया।"
                );
            }
            String blockingError = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!blockingError.isEmpty()) {
                return ResponseWaitResult.fail(
                    "CHATGPT_ERROR_DETECTED",
                    "ChatGPT में त्रुटि आई: " + blockingError
                );
            }

            boolean streaming = UiCheckHelper.isGenerationStillInProgress(inspect.elements);
            if (streaming) sawStreamingOrPending = true;

            ActionOutcome captured = driver.captureVisibleResponse("chatgpt");
            boolean emptyOutcome = !captured.ok
                && ("EMPTY_RESPONSE".equals(captured.code)
                    || "RESPONSE_NOT_FOUND".equals(captured.code));
            if (!captured.ok && !emptyOutcome) continue;
            sawCaptureAttempt = true;

            boolean pendingOnly = captured.pendingOnly;
            boolean userPromptOnly = captured.userPromptOnly;
            String diff = "";
            if (!captured.segments.isEmpty()) {
                ChatGptResponseExtractor.ExtractionResult extracted =
                    ChatGptResponseExtractor.extractAssistantResponse(
                        captured.segments,
                        baselineText,
                        submittedPrompt,
                        captured.screenWidth,
                        captured.screenHeight,
                        captured.composerTopY
                    );
                pendingOnly = pendingOnly || extracted.pendingOnly;
                userPromptOnly = userPromptOnly || extracted.userPromptOnly;
                diff = extracted.assistantText;
            } else if (captured.ok) {
                diff = extractNewResponseDelta(
                    captured.capturedText,
                    baselineText,
                    submittedPrompt
                );
                if (diff.isEmpty() && !captured.capturedText.trim().isEmpty()) {
                    userPromptOnly = true;
                }
            }
            if (!diff.isEmpty() && ChatGptResponseExtractor.isOnlyUiChrome(diff)) {
                diff = "";
            }
            if (pendingOnly) sawStreamingOrPending = true;
            if (userPromptOnly) sawUserPromptOnly = true;

            String merged = mergeResponseParts(accumulatedPrefix, diff);
            if (merged.isEmpty()) continue;

            String viewportSignature = ChatGptResponseVerification.buildViewportSignature(
                merged, captured, inspect.elements
            );
            if (!pendingScrollSignature.isEmpty()) {
                if (!pendingScrollSignature.equals(viewportSignature)) {
                    pendingScrollSignature = "";
                    gestureFallbackUsed = false;
                    unchangedAfterSwipe = 0;
                    accumulatedPrefix = merged;
                } else if (gestureFallbackUsed) {
                    unchangedAfterSwipe++;
                } else {
                    // ACTION_SCROLL_FORWARD reported success but the viewport did not move.
                    // Try one safe upward gesture before deciding the screen is stuck.
                    ActionOutcome swipe = driver.swipe("up", "chatgpt");
                    gestureFallbackUsed = true;
                    if (!swipe.ok && scrollForwardAttempts >= maxScrollForwardAttempts) {
                        return scrollBottomNotReached(merged, expectedSceneCount);
                    }
                    stablePolls = 0;
                    previousDiff = merged;
                    continue;
                }
            }

            if (streaming || pendingOnly) {
                previousDiff = merged;
                stablePolls = 0;
                continue;
            }

            if (merged.equals(previousDiff)) {
                stablePolls++;
            } else {
                previousDiff = merged;
                stablePolls = 1;
            }
            if (stablePolls < 2) continue;

            ChatGptResponseVerification.JsonState jsonState =
                ChatGptResponseVerification.inspectJsonCompleteness(merged);
            boolean bottomActionBar =
                UiCheckHelper.hasAssistantBottomActionBar(inspect.elements)
                    || ChatGptResponseVerification.hasBottomActionBarInCapture(captured);
            boolean hasScrollableContainer = hasScrollableContainer(inspect.elements);
            UiElementInfo scrollBottomButton =
                UiCheckHelper.findScrollToBottomButton(inspect.elements);

            if (jsonState == ChatGptResponseVerification.JsonState.COMPLETE_JSON) {
                // The required one-scene JSON is complete; additional page scrolling cannot
                // add another valid prompt and risks scrolling into unrelated chat history.
                // Persist only after the response has also remained stable across two polls.
                return ResponseWaitResult.success(merged);
            }

            if (jsonState == ChatGptResponseVerification.JsonState.TRUNCATED_JSON
                && (!hasScrollableContainer || bottomActionBar)) {
                return scrollBottomNotReached(merged, expectedSceneCount);
            }

            if (!bottomActionBar && (scrollBottomButton != null || hasScrollableContainer)) {
                if (scrollForwardAttempts >= maxScrollForwardAttempts) {
                    return scrollBottomNotReached(merged, expectedSceneCount);
                }
                if (scrollForwardAttempts >= 2
                    && gestureFallbackUsed
                    && unchangedAfterSwipe >= 1) {
                    return scrollBottomNotReached(merged, expectedSceneCount);
                }

                if (scrollBottomButton != null && !scrollButtonClicked) {
                    scrollButtonClicked = true;
                    ActionOutcome clickBottom = driver.click(
                        scrollBottomButton.viewId,
                        scrollBottomButton.contentDesc,
                        scrollBottomButton.text,
                        "chatgpt"
                    );
                    if (!clickBottom.ok) {
                        ActionOutcome scroll = driver.scroll("forward", "chatgpt");
                        scrollForwardAttempts++;
                        if (!scroll.ok) {
                            ActionOutcome swipe = driver.swipe("up", "chatgpt");
                            gestureFallbackUsed = true;
                            if (!swipe.ok) return scrollBottomNotReached(merged, expectedSceneCount);
                        }
                    }
                } else {
                    ActionOutcome scroll = driver.scroll("forward", "chatgpt");
                    scrollForwardAttempts++;
                    if (!scroll.ok) {
                        ActionOutcome swipe = driver.swipe("up", "chatgpt");
                        gestureFallbackUsed = true;
                        if (!swipe.ok) return scrollBottomNotReached(merged, expectedSceneCount);
                    } else {
                        gestureFallbackUsed = false;
                    }
                }

                pendingScrollSignature = viewportSignature;
                accumulatedPrefix = merged;
                previousDiff = merged;
                stablePolls = 0;
                continue;
            }

            if (jsonState == ChatGptResponseVerification.JsonState.TRUNCATED_JSON) {
                return scrollBottomNotReached(merged, expectedSceneCount);
            }
            return ResponseWaitResult.success(merged);
        }

        if (!previousDiff.isEmpty()) {
            ActionOutcome finalInspect = driver.inspectScreen("chatgpt");
            if (finalInspect.ok && !UiCheckHelper.isGenerationStillInProgress(finalInspect.elements)) {
                ChatGptResponseVerification.JsonState state =
                    ChatGptResponseVerification.inspectJsonCompleteness(previousDiff);
                boolean finalScrollable = hasScrollableContainer(finalInspect.elements);
                boolean finalBottomBar = UiCheckHelper.hasAssistantBottomActionBar(finalInspect.elements);
                if (state == ChatGptResponseVerification.JsonState.COMPLETE_JSON
                    || (state == ChatGptResponseVerification.JsonState.NOT_JSON
                        && (!finalScrollable || finalBottomBar))) {
                    return ResponseWaitResult.success(previousDiff);
                }
                return scrollBottomNotReached(previousDiff, expectedSceneCount);
            }
        }

        if (sawUserPromptOnly || (sawCaptureAttempt && !sawStreamingOrPending)) {
            return ResponseWaitResult.fail(
                "EMPTY_RESPONSE",
                "ChatGPT स्क्रीन से assistant का जवाब नहीं मिला (केवल आपका prompt या UI टेक्स्ट दिखा)।"
            );
        }
        return ResponseWaitResult.fail(
            "CHATGPT_RESPONSE_TIMEOUT",
            "ChatGPT का पूरा जवाब समय सीमा (" + (responseTimeoutMs / 1000)
                + "s) में सत्यापित नहीं हुआ।"
        );
    }

    private static boolean hasScrollableContainer(List<UiElementInfo> elements) {
        if (elements == null) return false;
        for (UiElementInfo element : elements) {
            if (element != null && element.enabled && element.scrollable) return true;
        }
        return false;
    }

    private static ResponseWaitResult scrollBottomNotReached(
        String responseText,
        int expectedSceneCount
    ) {
        int capturedScenes = ChatGptResponseVerification.countCapturedScenes(responseText);
        return ResponseWaitResult.fail(
            "SCROLL_BOTTOM_NOT_REACHED",
            "ChatGPT response का bottom सत्यापित नहीं हुआ ("
                + capturedScenes + "/" + Math.max(1, expectedSceneCount)
                + " script scenes का content दिखाई दिया)। अधूरा JSON सेव नहीं किया गया।"
        );
    }

    static String mergeResponseParts(String earlierText, String latestText) {
        String earlier = earlierText != null ? earlierText.trim() : "";
        String latest = latestText != null ? latestText.trim() : "";
        if (earlier.isEmpty()) {
            return latest;
        }
        if (latest.isEmpty()) {
            return earlier;
        }
        if (latest.contains(earlier)) {
            return latest;
        }
        if (earlier.contains(latest)) {
            return earlier;
        }
        String[] earlierLines = earlier.replace("\r\n", "\n").split("\\n+");
        String[] latestLines = latest.replace("\r\n", "\n").split("\\n+");
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
        for (String l : earlierLines) {
            String t = l.trim();
            if (!t.isEmpty()) {
                merged.add(t);
            }
        }
        for (String l : latestLines) {
            String t = l.trim();
            if (!t.isEmpty()) {
                merged.add(t);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String line : merged) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    static String extractNewResponseDelta(
        String fullCaptured,
        String baselineText,
        String submittedPrompt
    ) {
        return ChatGptResponseExtractor.extractAssistantResponseFromFlatText(
            fullCaptured,
            baselineText,
            submittedPrompt
        );
    }

    static String parseSingleScenePrompt(
        String responseText,
        int expectedSceneNumber,
        boolean animation
    ) {
        if (responseText == null || responseText.trim().isEmpty()) return "";
        String candidate = extractJsonCandidate(responseText.replace("\r\n", "\n").trim());
        if (!candidate.isEmpty()) {
            try {
                JSONObject root = new JSONObject(candidate);
                JSONArray items = root.optJSONArray("prompts");
                if (items == null) items = root.optJSONArray("image_prompts");
                if (items == null) items = root.optJSONArray("animation_prompts");
                if (items == null) items = root.optJSONArray("items");
                if (items == null) items = root.optJSONArray("scenes");
                if (items == null || items.length() != 1) return "";
                JSONObject item = items.optJSONObject(0);
                int responseSceneNumber = item != null
                    ? readIntegerField(item, "scene_number", readIntegerField(item, "scene", -1))
                    : -1;
                if (item == null || responseSceneNumber != expectedSceneNumber) {
                    return "";
                }
                String prompt = item.optString("prompt", "").trim();
                if (prompt.isEmpty()) prompt = item.optString(
                    animation ? "animation_prompt" : "image_prompt", ""
                ).trim();
                if (prompt.isEmpty()) return "";
                if (animation) {
                    int duration = readIntegerField(item, "duration_seconds", 0);
                    if (duration != 4 && duration != 6 && duration != 8) return "";
                    return "Duration: " + duration + " seconds.\n" + prompt;
                }
                return prompt;
            } catch (JSONException ignored) {
                // Permit a plain-text response only when it unambiguously contains one prompt.
            }
        }
        if (animation) {
            // Accept a plain-text single-scene animation prompt as well as JSON.
            // The duration must appear exactly once and must be 4, 6, or 8 seconds.
            String normalized = responseText.replace("\r\n", "\n").trim();
            Matcher durationMatcher = Pattern.compile(
                "(?im)^\\s*(?:duration\\s*:\\s*)?(4|6|8)\\s*(?:seconds?|s)\\.?\\s*$"
            ).matcher(normalized);
            int duration = 0;
            int durationMatches = 0;
            while (durationMatcher.find()) {
                duration = Integer.parseInt(durationMatcher.group(1));
                durationMatches++;
            }
            if (durationMatches != 1) return "";

            Matcher sceneMatcher = Pattern.compile(
                "(?im)^\\s*(?:#{1,6}\\s*)?scene\\s*(\\d+)\\b"
            ).matcher(normalized);
            int sceneMatches = 0;
            while (sceneMatcher.find()) {
                sceneMatches++;
                if (Integer.parseInt(sceneMatcher.group(1)) != expectedSceneNumber) return "";
            }
            if (sceneMatches > 1) return "";

            StringBuilder body = new StringBuilder();
            String[] lines = normalized.split("\n", -1);
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.matches("(?i)^(?:duration\\s*:\\s*)?(?:4|6|8)\\s*(?:seconds?|s)\\.?$")
                    || trimmed.matches("(?i)^#{1,6}\\s*scene\\s*\\d+.*$")
                    || trimmed.matches("(?i)^scene\\s*\\d+.*$")) {
                    continue;
                }
                if (body.length() > 0) body.append('\n');
                body.append(line);
            }
            List<String> cleaned = new ArrayList<>();
            addCleanPrompt(cleaned, body.toString());
            if (cleaned.size() != 1) return "";
            return "Duration: " + duration + " seconds.\n" + cleaned.get(0);
        }
        List<String> fallback = parsePromptList(responseText);
        return fallback.size() == 1 ? fallback.get(0) : "";
    }

    static List<String> parsePromptList(String responseText) {
        List<String> prompts = new ArrayList<>();
        if (responseText == null || responseText.trim().isEmpty()) {
            return prompts;
        }
        String normalized = responseText.replace("\r\n", "\n").trim();
        String jsonCandidate = extractJsonCandidate(normalized);
        if (!jsonCandidate.isEmpty()) {
            try {
                JSONObject root = new JSONObject(jsonCandidate);
                JSONArray items = root.optJSONArray("prompts");
                if (items == null) items = root.optJSONArray("image_prompts");
                if (items == null) items = root.optJSONArray("animation_prompts");
                if (items == null) items = root.optJSONArray("items");
                appendJsonPrompts(prompts, items);
            } catch (JSONException ignored) {
                try {
                    appendJsonPrompts(prompts, new JSONArray(jsonCandidate));
                } catch (JSONException ignoredArray) {
                    // Fall back to scene-heading parsing for older ChatGPT responses.
                }
            }
        }
        if (!prompts.isEmpty()) return prompts;

        Pattern sceneHeading = Pattern.compile("(?im)^\\s*(?:#{1,6}\\s*)?(?:scene\\s*\\d+\\b|(?:image|animation)\\s+prompt\\s*\\d+\\b)[^\\n]*");
        Matcher matcher = sceneHeading.matcher(normalized);
        List<Integer> starts = new ArrayList<>();
        while (matcher.find()) starts.add(matcher.start());
        if (!starts.isEmpty()) {
            for (int i = 0; i < starts.size(); i++) {
                int end = i + 1 < starts.size() ? starts.get(i + 1) : normalized.length();
                addCleanPrompt(prompts, normalized.substring(starts.get(i), end));
            }
        } else {
            // A multi-line prompt is one prompt, not one prompt per line.
            addCleanPrompt(prompts, normalized);
        }
        return prompts;
    }

    private static int readIntegerField(JSONObject object, String key, int fallback) {
        if (object == null) return fallback;
        Object value = object.opt(key);
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof String) {
            Matcher matcher = Pattern.compile("(?<!\\d)(\\d+)").matcher(((String) value).trim());
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static String extractJsonCandidate(String text) {
        if (text == null || text.isEmpty()) return "";
        // Accessibility capture can append UI fragments after the assistant's JSON.
        // Return the first complete balanced object instead of spanning to the final brace.
        for (int start = 0; start < text.length(); start++) {
            if (text.charAt(start) != '{') continue;
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            for (int i = start; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (inString) {
                    if (escaped) escaped = false;
                    else if (ch == '\\') escaped = true;
                    else if (ch == '"') inString = false;
                    continue;
                }
                if (ch == '"') inString = true;
                else if (ch == '{') depth++;
                else if (ch == '}' && --depth == 0) {
                    return text.substring(start, i + 1).trim();
                }
            }
        }
        return "";
    }

    private static void appendJsonPrompts(List<String> output, JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            Object value = items.opt(i);
            if (value instanceof JSONObject) {
                JSONObject item = (JSONObject) value;
                String prompt = item.optString("prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("image_prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("animation_prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("content", "");
                int durationSeconds = item.optInt("duration_seconds", 0);
                if (durationSeconds == 4 || durationSeconds == 6 || durationSeconds == 8) {
                    prompt = "Duration: " + durationSeconds + " seconds.\n" + prompt;
                }
                addCleanPrompt(output, prompt);
            } else if (value instanceof String) {
                addCleanPrompt(output, (String) value);
            }
        }
    }

    private static void addCleanPrompt(List<String> output, String rawPrompt) {
        if (rawPrompt == null || rawPrompt.trim().isEmpty()) return;
        StringBuilder cleaned = new StringBuilder();
        String[] lines = rawPrompt.replace("\r\n", "\n").split("\n", -1);
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.startsWith("```") || line.matches("^[-*_]{3,}$")
                || ChatGptResponseExtractor.isUiChromeText(line, false)
                || ChatGptResponseExtractor.isKnownUiChromeLabel(line)
                || ChatGptResponseExtractor.isPendingPlaceholder(line)) continue;
            if (cleaned.length() > 0) cleaned.append('\n');
            cleaned.append(rawLine);
        }
        String prompt = cleaned.toString().trim();
        if (prompt.length() >= 8 && !output.contains(prompt)) output.add(prompt);
    }
    private String resolvePromptTemplate(
        String projectId,
        JSONObject artifacts,
        boolean imagePrompts,
        int sceneIndex
    ) {
        String title = artifacts != null
            ? artifacts.optString("title", "My YouTube Project")
            : "My YouTube Project";
        String sceneScript = "";
        JSONArray sceneArray = artifacts != null ? artifacts.optJSONArray("scenes") : null;
        if (sceneArray != null && sceneIndex >= 0 && sceneIndex < sceneArray.length()) {
            JSONObject scene = sceneArray.optJSONObject(sceneIndex);
            if (scene != null) sceneScript = scene.optString("scriptExcerpt", "").trim();
        }
        if (sceneScript.isEmpty()) {
            ProjectResult loaded = projectRepository.loadProject(projectId);
            if (loaded.ok && loaded.project != null) {
                title = loaded.project.title;
                List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
                    loaded.project.originalScript
                );
                if (sceneIndex >= 0 && sceneIndex < scenes.size()) {
                    sceneScript = scenes.get(sceneIndex);
                }
            }
        }
        if (sceneScript.isEmpty()) return "";
        int sceneNumber = sceneIndex + 1;
        return imagePrompts
            ? YouTubeWorkflowPlanner.buildChatGptImagePromptForScene(title, sceneNumber, sceneScript)
            : YouTubeWorkflowPlanner.buildChatGptAnimationPromptForScene(title, sceneNumber, sceneScript);
    }

    private static String shortSha(String hex) {
        return hex != null && hex.length() >= 12 ? hex.substring(0, 12) + "…" : "";
    }

    private static final class ResponseWaitResult {
        final boolean ok;
        final String waitingReason;
        final String detail;
        final String responseText;

        private ResponseWaitResult(
            boolean ok,
            String waitingReason,
            String detail,
            String responseText
        ) {
            this.ok = ok;
            this.waitingReason = waitingReason;
            this.detail = detail;
            this.responseText = responseText;
        }

        static ResponseWaitResult success(String responseText) {
            return new ResponseWaitResult(true, "", "", responseText);
        }

        static ResponseWaitResult fail(String reason, String detail) {
            return new ResponseWaitResult(false, reason, detail, "");
        }
    }
}
