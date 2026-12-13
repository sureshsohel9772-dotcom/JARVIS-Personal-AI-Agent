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
            int expectedSceneCount = existingArtifacts.optInt("sceneCount", 0);
            boolean savedCountValid = savedPrompts != null
                && savedPrompts.length() > 0
                && (expectedSceneCount <= 0 || savedPrompts.length() == expectedSceneCount);
            if (savedCountValid) {
                return StepOutcome.completed(
                    stepLabel + " verified from persisted workflow artifacts ("
                        + savedPrompts.length() + "/" + expectedSceneCount + " scene prompts)."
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

        int expectedSceneCountForCapture = existingArtifacts != null
            ? existingArtifacts.optInt("sceneCount", 0)
            : 0;
        ResponseWaitResult waited = waitForCompletedResponse(
            baselineText,
            promptText,
            expectedSceneCountForCapture
        );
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

        List<String> extractedPrompts = parsePromptList(waited.responseText);
        if (extractedPrompts.isEmpty()) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT से कोई सार्थक prompt प्राप्त नहीं हुआ।",
                "EMPTY_RESPONSE",
                "ChatGPT का जवाब जांचें और पूरा JSON prompt output आने के बाद फिर Confirm Step दबाएँ।"
            );
        }
        int expectedSceneCount = existingArtifacts != null
            ? existingArtifacts.optInt("sceneCount", 0)
            : 0;
        if (expectedSceneCount > 0 && extractedPrompts.size() != expectedSceneCount) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT ने " + extractedPrompts.size() + "/" + expectedSceneCount
                    + " scene prompts दिए। अधूरा output सेव नहीं किया गया।",
                "CHATGPT_PROMPT_COUNT_MISMATCH",
                "ChatGPT में सभी " + expectedSceneCount
                    + " scenes के लिए एक-एक पूरा prompt वाला JSON जवाब पूरा होने दें, फिर Confirm Step दबाएँ।"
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

    private ResponseWaitResult waitForCompletedResponse(
        String baselineText,
        String submittedPrompt,
        int expectedSceneCount
    ) {
        final int maxResponseScrolls = 12;
        long deadline = System.currentTimeMillis() + responseTimeoutMs;
        String previousDiff = "";
        String accumulatedPrefix = "";
        String lastScrolledSnapshot = "";
        int stablePolls = 0;
        int consecutiveInspectMisses = 0;
        int scrollAttempts = 0;
        int noProgressScrolls = 0;
        boolean sawStreamingOrPending = false;
        boolean sawUserPromptOnly = false;
        boolean sawCaptureAttempt = false;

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
                if ("SERVICE_DISABLED".equals(inspect.code) || "SERVICE_DISCONNECTED".equals(inspect.code)) {
                    return ResponseWaitResult.fail(
                        "ACCESSIBILITY_DISCONNECTED",
                        "Accessibility Service disconnected while waiting for ChatGPT (" + inspect.detail + ")।"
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
            String err = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!err.isEmpty()) {
                return ResponseWaitResult.fail(
                    "CHATGPT_ERROR_DETECTED",
                    "ChatGPT में त्रुटि आई: " + err
                );
            }

            boolean streaming = UiCheckHelper.isGenerationStillInProgress(inspect.elements);
            if (streaming) {
                sawStreamingOrPending = true;
            }

            ActionOutcome captured = driver.captureVisibleResponse("chatgpt");
            boolean emptyOutcome = !captured.ok
                && ("EMPTY_RESPONSE".equals(captured.code) || "RESPONSE_NOT_FOUND".equals(captured.code));
            if (captured.ok || emptyOutcome) {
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
                    diff = extractNewResponseDelta(captured.capturedText, baselineText, submittedPrompt);
                    if (diff.isEmpty() && !captured.capturedText.trim().isEmpty()) {
                        userPromptOnly = true;
                    }
                }
                if (!diff.isEmpty() && ChatGptResponseExtractor.isOnlyUiChrome(diff)) {
                    diff = "";
                }

                if (pendingOnly) {
                    sawStreamingOrPending = true;
                }
                if (userPromptOnly) {
                    sawUserPromptOnly = true;
                }

                String merged = mergeResponseParts(accumulatedPrefix, diff);
                if (!streaming && !pendingOnly && !merged.isEmpty()) {
                    if (merged.equals(previousDiff)) {
                        stablePolls++;
                        if (stablePolls >= 2) {
                            int capturedPromptCount = parsePromptList(merged).size();
                            boolean expectedCountReached = expectedSceneCount <= 0
                                || capturedPromptCount >= expectedSceneCount;

                            if (expectedCountReached) {
                                return ResponseWaitResult.success(merged);
                            }

                            // ChatGPT may expose only the currently visible part of a long answer
                            // through Accessibility. Scroll the conversation repeatedly and merge
                            // each newly visible response segment before validating the scene count.
                            if (scrollAttempts < maxResponseScrolls && noProgressScrolls < 2) {
                                if (merged.equals(lastScrolledSnapshot)) {
                                    noProgressScrolls++;
                                } else {
                                    lastScrolledSnapshot = merged;
                                    noProgressScrolls = 0;
                                }

                                ActionOutcome scrolled = driver.scroll("forward", "chatgpt");
                                if (!scrolled.ok) {
                                    UiElementInfo scrollBottomBtn =
                                        UiCheckHelper.findScrollToBottomButton(inspect.elements);
                                    if (scrollBottomBtn != null) {
                                        scrolled = driver.click(
                                            scrollBottomBtn.viewId,
                                            scrollBottomBtn.contentDesc,
                                            scrollBottomBtn.text,
                                            "chatgpt"
                                        );
                                    }
                                }
                                if (scrolled.ok) {
                                    accumulatedPrefix = merged;
                                    previousDiff = "";
                                    stablePolls = 0;
                                    scrollAttempts++;
                                    continue;
                                }
                            }

                            // No further scroll is possible, or the viewport stopped changing.
                            // Return what was actually captured; execute() will reject an
                            // incomplete scene count instead of saving a partial prompt list.
                            return ResponseWaitResult.success(merged);
                        }
                    } else {
                        previousDiff = merged;
                        stablePolls = 1;
                    }
                } else {
                    previousDiff = merged;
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

        if (sawUserPromptOnly || (sawCaptureAttempt && !sawStreamingOrPending)) {
            return ResponseWaitResult.fail(
                "EMPTY_RESPONSE",
                "ChatGPT स्क्रीन से assistant का जवाब नहीं मिला (केवल आपका prompt या UI टेक्स्ट दिखा)।"
            );
        }

        return ResponseWaitResult.fail(
            "CHATGPT_RESPONSE_TIMEOUT",
            "ChatGPT का पूरा जवाब समय सीमा (" + (responseTimeoutMs / 1000) + "s) में सत्यापित नहीं हुआ।"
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
        // JSON-shaped output must pass JSON parsing and scene validation; never downgrade it to one prompt.
        if (!jsonCandidate.isEmpty()) return prompts;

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

    private static String extractJsonCandidate(String text) {
        if (text == null || text.isEmpty()) return "";
        int objectStart = text.indexOf('{');
        int arrayStart = text.indexOf('[');
        int start = objectStart < 0 ? arrayStart
            : arrayStart < 0 ? objectStart : Math.min(objectStart, arrayStart);
        if (start < 0) return "";
        int end = Math.max(text.lastIndexOf('}'), text.lastIndexOf(']'));
        return end >= start ? text.substring(start, end + 1).trim() : "";
    }

    private static void appendJsonPrompts(List<String> output, JSONArray items) {
        if (items == null) return;
        List<String> parsed = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            Object value = items.opt(i);
            if (value instanceof JSONObject) {
                JSONObject item = (JSONObject) value;
                // Require supplied scene numbers to be exactly 1..N in array order.
                if (item.has("scene_number")
                    && item.optInt("scene_number", -1) != i + 1) {
                    output.clear();
                    return;
                }
                String prompt = item.optString("prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("image_prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("animation_prompt", "");
                if (prompt.trim().isEmpty()) prompt = item.optString("content", "");
                int durationSeconds = item.optInt("duration_seconds", 0);
                if (durationSeconds == 4 || durationSeconds == 6 || durationSeconds == 8) {
                    prompt = "Duration: " + durationSeconds + " seconds.\\n" + prompt;
                }
                addCleanPrompt(parsed, prompt);
            } else if (value instanceof String) {
                addCleanPrompt(parsed, (String) value);
            } else {
                output.clear();
                return;
            }
        }
        // Reject partial JSON arrays instead of saving fewer prompts than supplied scenes.
        if (parsed.size() != items.length()) {
            output.clear();
            return;
        }
        output.addAll(parsed);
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
