package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/**
 * Phase 2 Step 4 & Step 5 ChatGPT automation handler:
 * launches ChatGPT -> waits for foreground -> inspects & verifies editable prompt field ->
 * inputs prompt and verifies entered text -> confirms & clicks Send ->
 * waits for completed response -> captures and persists prompts into workflow_artifacts.json.
 * Never marks step COMPLETED without verified saved prompt output.
 */
public class ChatGptStepAutomation {

    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long RESPONSE_TIMEOUT_MS = 45000L;
    private static final long POLL_INTERVAL_MS = 1200L;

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

        org.json.JSONObject existingArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        if (existingArtifacts != null && existingArtifacts.optBoolean(verifiedFlagKey, false)) {
            JSONArray savedPrompts = existingArtifacts.optJSONArray(promptsArrayKey);
            String savedRaw = existingArtifacts.optString(rawResponseKey, "");
            if ((savedPrompts != null && savedPrompts.length() > 0) || !savedRaw.trim().isEmpty()) {
                return StepOutcome.completed(
                    stepLabel + " verified from persisted workflow artifacts ("
                        + (savedPrompts != null ? savedPrompts.length() : 0) + " prompt items)."
                );
            }
        }

        String promptText = resolvePromptTemplate(projectId, existingArtifacts, imagePrompts);
        if (promptText.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": Prompt template तैयार नहीं है।",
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

        boolean launched = driver.launchApp("chatgpt");
        if (!launched) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT ऐप या वेब लक्ष्य खोला नहीं जा सका।",
                "CHATGPT_LAUNCH_FAILED",
                "ChatGPT ऐप इंस्टॉल/लॉगिन जांचें, स्वयं खोलकर prompts पेस्ट करें और Confirm Step दबाएँ।"
            );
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

        ActionOutcome baselineCapture = driver.captureVisibleResponse("chatgpt");
        String baselineText = baselineCapture.ok ? baselineCapture.capturedText : "";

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

        if (pollIntervalMs > 0L) {
            try {
                Thread.sleep(Math.min(300L, pollIntervalMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return StepOutcome.retryableError("Interrupted before ChatGPT Send check.");
            }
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

        ResponseWaitResult waited = waitForCompletedResponse(baselineText, promptText);
        if (!waited.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": " + waited.detail,
                waited.waitingReason,
                "ChatGPT में पूरा जवाब आने पर उसे कॉपी कर JARVIS Dashboard में Save करें।"
            );
        }

        List<String> extractedPrompts = parsePromptList(waited.responseText);
        if (extractedPrompts.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT से कोई सार्थक prompt लाइन प्राप्त नहीं हुई।",
                "EMPTY_PROMPT_CAPTURE",
                "ChatGPT का जवाब जांचें और Dashboard में पेस्ट करके सेव करें।"
            );
        }

        String rawSha = ProjectRepository.computeSha256Hex(
            waited.responseText.getBytes(StandardCharsets.UTF_8)
        );
        boolean saved = projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
            JSONArray arr = new JSONArray();
            for (String p : extractedPrompts) {
                arr.put(p);
            }
            artifacts.put(promptsArrayKey, arr);
            artifacts.put(rawResponseKey, waited.responseText);
            artifacts.put(shaKey, rawSha);
            artifacts.put(verifiedFlagKey, true);
        });

        if (!saved) {
            return StepOutcome.retryableError("Failed to save captured ChatGPT prompts to repository.");
        }

        return StepOutcome.completed(
            stepLabel + ": " + extractedPrompts.size() + " prompt items captured & saved (sha256="
                + shortSha(rawSha) + ")."
        );
    }

    private ResponseWaitResult waitForCompletedResponse(String baselineText, String submittedPrompt) {
        long deadline = System.currentTimeMillis() + responseTimeoutMs;
        String previousDiff = "";
        int stablePolls = 0;

        while (System.currentTimeMillis() <= deadline) {
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return ResponseWaitResult.fail("INTERRUPTED", "Interrupted while waiting for ChatGPT.");
                }
            }

            ActionOutcome inspect = driver.inspectScreen("chatgpt");
            if (!inspect.ok) {
                return ResponseWaitResult.fail(
                    "TARGET_APP_LOST",
                    "ChatGPT स्क्रीन से हट गया (" + inspect.detail + ")।"
                );
            }
            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return ResponseWaitResult.fail(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "जवाब की प्रतीक्षा के दौरान Login/CAPTCHA दिखाई दिया।"
                );
            }
            String err = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!err.isEmpty()) {
                return ResponseWaitResult.fail(
                    "CHATGPT_ERROR_DETECTED",
                    "ChatGPT में त्रुटि आई: " + err
                );
            }

            boolean streaming = UiCheckHelper.isGenerationStillInProgress(inspect.elements);
            ActionOutcome captured = driver.captureVisibleResponse("chatgpt");
            if (captured.ok && !captured.capturedText.isEmpty()) {
                String diff = extractNewResponseDelta(captured.capturedText, baselineText, submittedPrompt);
                if (!streaming && !diff.isEmpty()) {
                    if (diff.equals(previousDiff)) {
                        stablePolls++;
                        if (stablePolls >= 2) {
                            return ResponseWaitResult.success(diff);
                        }
                    } else {
                        previousDiff = diff;
                        stablePolls = 1;
                    }
                } else {
                    previousDiff = diff;
                    stablePolls = 0;
                }
            }
        }

        if (!previousDiff.isEmpty()) {
            ActionOutcome finalInspect = driver.inspectScreen("chatgpt");
            if (finalInspect.ok && !UiCheckHelper.isGenerationStillInProgress(finalInspect.elements)) {
                return ResponseWaitResult.success(previousDiff);
            }
        }

        return ResponseWaitResult.fail(
            "CHATGPT_RESPONSE_TIMEOUT",
            "ChatGPT का पूरा जवाब समय सीमा (" + (responseTimeoutMs / 1000) + "s) में सत्यापित नहीं हुआ।"
        );
    }

    static String extractNewResponseDelta(
        String fullCaptured,
        String baselineText,
        String submittedPrompt
    ) {
        if (fullCaptured == null) {
            return "";
        }
        String candidate = fullCaptured.trim();
        if (baselineText != null && !baselineText.trim().isEmpty()) {
            String base = baselineText.trim();
            if (candidate.startsWith(base)) {
                candidate = candidate.substring(base.length()).trim();
            }
        }
        if (submittedPrompt != null && !submittedPrompt.trim().isEmpty()) {
            String firstLine = submittedPrompt.trim().split("\\n")[0].trim();
            int idx = !firstLine.isEmpty() ? candidate.indexOf(firstLine) : -1;
            if (idx >= 0) {
                int afterSubmitted = candidate.indexOf(submittedPrompt.trim());
                if (afterSubmitted >= 0) {
                    candidate = candidate.substring(afterSubmitted + submittedPrompt.trim().length()).trim();
                } else {
                    candidate = candidate.substring(idx + firstLine.length()).trim();
                }
            }
        }
        return candidate;
    }

    static List<String> parsePromptList(String responseText) {
        List<String> list = new ArrayList<>();
        if (responseText == null || responseText.trim().isEmpty()) {
            return list;
        }
        String[] lines = responseText.replace("\r\n", "\n").split("\\n+");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.length() >= 8) {
                list.add(trimmed);
            }
        }
        return list;
    }

    private String resolvePromptTemplate(
        String projectId,
        org.json.JSONObject artifacts,
        boolean imagePrompts
    ) {
        String key = imagePrompts ? "imagePromptTemplate" : "animationPromptTemplate";
        if (artifacts != null) {
            String existing = artifacts.optString(key, "");
            if (!existing.trim().isEmpty()) {
                return existing.trim();
            }
        }
        ProjectResult loaded = projectRepository.loadProject(projectId);
        if (loaded.ok && loaded.project != null) {
            List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
                loaded.project.originalScript
            );
            if (!scenes.isEmpty()) {
                return imagePrompts
                    ? YouTubeWorkflowPlanner.buildChatGptImagePrompt(loaded.project.title, scenes)
                    : YouTubeWorkflowPlanner.buildChatGptAnimationPrompt(loaded.project.title, scenes);
            }
        }
        return "";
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
