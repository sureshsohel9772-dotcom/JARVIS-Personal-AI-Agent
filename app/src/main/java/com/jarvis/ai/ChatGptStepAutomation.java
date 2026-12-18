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
    private static final long RESPONSE_TIMEOUT_MS = 180000L;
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
        // Recover at the first transient UI/status string without disturbing earlier valid scenes.
        int firstInvalidScene = -1;
        for (int i = 0; i < savedSceneCount; i++) {
            String existingPrompt = savedPrompts.optString(i, "");
            if (isStatusPlaceholder(existingPrompt) || isGenericConversationalReply(existingPrompt)) {
                firstInvalidScene = i;
                break;
            }
        }
        if (firstInvalidScene >= 0) {
            final int keepCount = firstInvalidScene;
            final String repairArrayKey = promptsArrayKey;
            final String repairShaKey = shaKey;
            final String repairVerifiedKey = verifiedFlagKey;
            projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
                JSONArray current = artifacts.optJSONArray(repairArrayKey);
                if (current == null || current.length() <= keepCount) return;

                // Preserve the full pre-repair prompt list and raw capture before trimming.
                String historyKey = repairArrayKey + "RecoveryHistory";
                JSONArray history = artifacts.optJSONArray(historyKey);
                if (history == null) history = new JSONArray();
                JSONObject recoveryRecord = new JSONObject();
                recoveryRecord.put("capturedAtMs", System.currentTimeMillis());
                recoveryRecord.put("firstInvalidSceneNumber", keepCount + 1);
                recoveryRecord.put("originalPrompts", new JSONArray(current.toString()));
                String oldRaw = artifacts.optString(repairArrayKey + "Raw", "");
                if (!oldRaw.isEmpty()) recoveryRecord.put("rawResponse", oldRaw);
                JSONArray oldRawByScene = artifacts.optJSONArray(repairArrayKey + "RawByScene");
                if (oldRawByScene != null) {
                    recoveryRecord.put("rawResponsesByScene", new JSONArray(oldRawByScene.toString()));
                }
                history.put(recoveryRecord);
                artifacts.put(historyKey, history);

                JSONArray repaired = new JSONArray();
                for (int i = 0; i < keepCount; i++) repaired.put(current.optString(i, ""));
                artifacts.put(repairArrayKey, repaired);
                artifacts.put(repairShaKey, ProjectRepository.computeSha256Hex(
                    repaired.toString().getBytes(StandardCharsets.UTF_8)
                ));
                artifacts.put(repairVerifiedKey, false);
                artifacts.remove(repairArrayKey + "Raw");
                artifacts.remove(repairArrayKey + "RawByScene");

                // Keep Meta AI's cursor within the retained valid prompt prefix.
                if ("chatgptImagePrompts".equals(repairArrayKey)) {
                    int metaCursor = artifacts.optInt("metaAiNextPromptIndex", 0);
                    if (metaCursor > keepCount) {
                        artifacts.put("metaAiNextPromptIndex", keepCount);
                    }
                }
            });
            existingArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
            savedPrompts = existingArtifacts != null ? existingArtifacts.optJSONArray(promptsArrayKey) : null;
            savedSceneCount = savedPrompts != null ? savedPrompts.length() : 0;
        }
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
        int jsonRepairAttempts = existingArtifacts != null
            ? existingArtifacts.optInt(rawResponseKey + "JsonRepairAttempts", 0)
            : 0;
        if (jsonRepairAttempts > 0) {
            String diagnosticKey = rawResponseKey + "JsonRepairDiagnostic";
            String previousDiagnostic = existingArtifacts != null
                ? existingArtifacts.optString(diagnosticKey, "")
                : "";
            promptText += "\n\nCORRECTION REQUIRED: Your previous Scene " + sceneNumber
                + " response failed validation"
                + (previousDiagnostic.isEmpty() ? "." : ": " + previousDiagnostic + ".")
                + " Generate the same scene again; do not change or invent script facts. "
                + "Return ONLY valid JSON with exactly one prompts item, scene_number="
                + sceneNumber + ", and a non-empty prompt string. "
                + "Escape all quotes and line breaks inside the prompt string. "
                + "Do not use Markdown fences or commentary.";
        }

        if (promptText.isEmpty() || isStatusPlaceholder(promptText) || isGenericConversationalReply(promptText)) {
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

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled before inspecting existing ChatGPT response.");
        }

        final String pendingKey = rawResponseKey + "PendingSubmission";
        final String promptHash = ProjectRepository.computeSha256Hex(promptText.getBytes(StandardCharsets.UTF_8));
        JSONObject pending = existingArtifacts == null ? null : existingArtifacts.optJSONObject(pendingKey);
        boolean resumePending = driver.supportsAdaptiveUiActions() && pending != null
            && pending.optInt("scene", -1) == sceneNumber
            && promptHash.equals(pending.optString("promptHash", ""));
        int freshChatRetries = resumePending ? pending.optInt("freshChatRetries", 0) : 0;
        // A verified blank ChatGPT home (not just a temporarily empty tree) means
        // the previous conversation was not restored. On an explicit workflow resume
        // permit ONE recovery submission into the blank conversation, preserving
        // the saved image/animation scenes and never retyping into a live old chat.
        if (resumePending && isVerifiedEmptyWelcome(fg.elements)
            && "EMPTY".equals(driver.chatGptDraftState(promptText))) {
            if (pollIntervalMs > 0L) {
                try { Thread.sleep(Math.min(1200L, pollIntervalMs)); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return StepOutcome.retryableError(stepLabel + ": Resume interrupted.");
                }
            }
            ActionOutcome second = driver.inspectScreen("chatgpt");
            if (second.ok && isVerifiedEmptyWelcome(second.elements)
                && "EMPTY".equals(driver.chatGptDraftState(promptText))) {
                if (freshChatRetries >= 1) {
                    return StepOutcome.waitingUser(stepLabel + ": पिछली ChatGPT बातचीत दोबारा नहीं मिली।",
                        "CHATGPT_CONVERSATION_REOPEN_REQUIRED",
                        "पहले भेजे गए Scene वाली बातचीत खोलें और Resume करें।");
                }
                freshChatRetries++;
                resumePending = false;
                fg = second;
            }
        }
        final int recordedFreshChatRetries = freshChatRetries;
        String baselineText;
        if (resumePending) {
            // A previous verified Send already happened. Never retype or resubmit
            // merely because the clipboard window temporarily stole focus.
            baselineText = pending.optString("baseline", "");
        } else {
        // Collect previously captured raw responses for earlier scenes so Resume never
        // re-accepts old chat history and can detect if THIS scene's response is already ready.
        String previousRawBaseline = buildPreviousSavedRawBaseline(existingArtifacts, rawResponseKey);
        if (!imagePrompts) {
            // Image and animation steps may share a ChatGPT conversation. Exclude the
            // already saved image history before looking for a resumed animation response.
            String imageBaseline = buildPreviousSavedRawBaseline(existingArtifacts, "chatgptImagePromptsRaw");
            if (!imageBaseline.isEmpty()) {
                previousRawBaseline = previousRawBaseline.isEmpty()
                    ? imageBaseline
                    : imageBaseline + "\n" + previousRawBaseline;
            }
        }
        ActionOutcome baselineCapture = driver.captureVisibleResponse("chatgpt");
        baselineText = baselineCapture.ok ? baselineCapture.capturedText : "";
        // Capture may temporarily focus JARVIS even when clipboard reading fails.
        // First try to consume a complete visible response, then restore foreground
        // before using any previously discovered input-field selector.
        // If we can see a completed old action row but could not copy its content,
        // do not send another scene without a trustworthy pre-send baseline.
        if (!baselineCapture.ok && ChatGptClipboardCapture.latestCopy(fg.elements) != null) {
            return StepOutcome.waitingUser(stepLabel + ": पुराने ChatGPT जवाब की पहचान नहीं हो सकी।",
                "CHATGPT_BASELINE_UNVERIFIED", "ChatGPT के आखिरी जवाब पर Capture Response चलाएँ या नया chat खोलें, फिर Resume करें।");
        }
        // On Pause->Resume or WAITING_USER->Resume, inspect if ChatGPT ALREADY displays a
        // completed, valid response for the current unfinished scene. Read and validate it
        // instead of typing/submitting a new prompt or status string.
        StepOutcome alreadyReadyOutcome = tryConsumeAlreadyReadyResponse(
            projectId,
            stepLabel,
            imagePrompts,
            expectedSceneCount,
            sceneIndex,
            sceneNumber,
            promptsArrayKey,
            rawResponseKey,
            shaKey,
            verifiedFlagKey,
            existingArtifacts,
            previousRawBaseline,
            promptText,
            fg,
            baselineCapture
        );
        if (alreadyReadyOutcome != null) {
            return alreadyReadyOutcome;
        }

        if (driver.supportsAdaptiveUiActions()) {
            fg = driver.recoverChatGptForeground(foregroundTimeoutMs);
            if (!fg.ok) return StepOutcome.waitingUser(stepLabel + ": ChatGPT में वापस नहीं आ सके।",
                "TARGET_APP_LOST", "ChatGPT खोलकर Resume करें।");
            if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)
                || !UiCheckHelper.detectBlockingErrorText(fg.elements).isEmpty()
                || UiCheckHelper.isGenerationStillInProgress(fg.elements)) {
                return StepOutcome.waitingUser(stepLabel + ": ChatGPT अभी तैयार नहीं है।",
                    "CHATGPT_NOT_READY", "जवाब पूरा होने पर Resume करें।");
            }
        } else if (ChatGptClipboardCapture.isCopied(baselineCapture.detail)) {
            fg = driver.waitForForeground("chatgpt", foregroundTimeoutMs);
            if (!fg.ok) return StepOutcome.waitingUser(stepLabel + ": ChatGPT में वापस नहीं आ सके।",
                "TARGET_APP_LOST", "ChatGPT खोलकर Resume करें।");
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

        ActionOutcome postTypeInspect = null;
        UiElementInfo confirmedField = null;
        UiElementInfo sendButton = null;
        // Compose can recompose asynchronously after ACTION_SET_TEXT. Wait for the
        // enabled Send control, not a fixed one-shot snapshot.
        for (int attempt = 0; attempt < 8; attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                return StepOutcome.retryableError("Interrupted before ChatGPT Send.");
            }
            postTypeInspect = driver.inspectScreen("chatgpt");
            if (postTypeInspect.ok) {
                if (UiCheckHelper.containsLoginOrCaptcha(postTypeInspect.elements)) {
                    return StepOutcome.waitingUser(
                        stepLabel + ": Login / CAPTCHA appeared before Send.",
                        "LOGIN_OR_CAPTCHA_REQUIRED", "Login/CAPTCHA पूरा करके Resume दबाएँ।");
                }
                if (!UiCheckHelper.detectBlockingErrorText(postTypeInspect.elements).isEmpty()
                    || UiCheckHelper.isGenerationStillInProgress(postTypeInspect.elements)) {
                    return StepOutcome.waitingUser(
                        stepLabel + ": ChatGPT is busy or displaying an error; Send not pressed.",
                        "CHATGPT_NOT_READY", "ChatGPT जवाब पूरा होने पर Resume दबाएँ।");
                }
                confirmedField = UiCheckHelper.findPromptInputField(postTypeInspect.elements);
                sendButton = ChatGptSendController.findSend(postTypeInspect.elements);
                if (confirmedField != null && sendButton != null) break;
            }
            if (attempt < 7 && pollIntervalMs > 0) {
                try {
                    Thread.sleep(Math.min(500L, pollIntervalMs));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return StepOutcome.retryableError("Interrupted while locating ChatGPT Send.");
                }
            }
        }
        if (postTypeInspect == null || !postTypeInspect.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT screen could not be verified before Send.",
                "POST_TYPE_INSPECT_FAILED", "ChatGPT खोलकर Resume दबाएँ।");
        }
        if (!driver.supportsAdaptiveUiActions() && (confirmedField == null || sendButton == null)) {
            return StepOutcome.waitingUser(
                stepLabel + ": Send क्लिक नहीं किया गया। Input field="
                    + (confirmedField != null ? "FOUND" : "NOT_FOUND")
                    + ", Send=" + (sendButton != null ? "FOUND" : "NOT_FOUND")
                    + ", visible elements=" + postTypeInspect.elements.size() + ".",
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

        ActionOutcome clickRes = driver.supportsAdaptiveUiActions()
            ? AdaptiveChatGptSend.send(driver, postTypeInspect, promptText, pollIntervalMs)
            : ChatGptSendController.clickWithFallback(driver, postTypeInspect, sendButton);
        if (!clickRes.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": Send बटन पर क्लिक विफल रहा (" + clickRes.detail + ")।",
                "SEND_CLICK_FAILED",
                "ChatGPT में Send स्वयं दबाएँ और पूरा जवाब सेव करें।"
            );
        }

        if (driver.supportsAdaptiveUiActions()) {
            final String savedBaseline = baselineText;
            boolean recorded = projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
                JSONObject submission = new JSONObject();
                submission.put("scene", sceneNumber);
                submission.put("promptHash", promptHash);
                submission.put("baseline", savedBaseline);
                submission.put("freshChatRetries", recordedFreshChatRetries);
                artifacts.put(pendingKey, submission);
            });
            if (!recorded) return StepOutcome.waitingUser(
                stepLabel + ": Send हुआ लेकिन उसकी स्थिति सेव नहीं हो सकी।",
                "SUBMISSION_STATE_SAVE_FAILED", "ChatGPT का जवाब सुरक्षित करके JARVIS में Save करें।");
        }
        } // new submission; an existing verified submission skips input and Send

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.retryableError(stepLabel + ": Cancelled after Send; response capture stopped.");
        }

        ResponseWaitResult waited = waitForCompletedResponse(baselineText, promptText, expectedSceneCount, sceneNumber, !imagePrompts);
        if (!waited.ok) {
            String action = "USER_FOREGROUND_PAUSE".equals(waited.waitingReason)
                ? "Dashboard देखने के बाद Resume दबाएँ। पहले भेजा गया Scene सुरक्षित है; दोबारा नहीं भेजा जाएगा।"
                : "ChatGPT में पूरा जवाब आने पर उसे कॉपी कर JARVIS Dashboard में Save करें।";
            return StepOutcome.waitingUser(stepLabel + ": " + waited.detail, waited.waitingReason, action);
        }

        if (ChatGptResponseExtractor.isOnlyUiChrome(waited.responseText)
            || isStatusPlaceholder(waited.responseText)
            || isGenericConversationalReply(waited.responseText)) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT स्क्रीन से केवल UI/status या सामान्य greeting मिला, वास्तविक scene prompt नहीं मिला।",
                "EMPTY_RESPONSE",
                "ChatGPT में Scene " + sceneNumber + " का पूरा JSON जवाब आने पर Resume या Save दबाएँ।"
            );
        }

        if (isPreviouslySavedRaw(existingArtifacts, rawResponseKey, waited.responseText)
            || (!imagePrompts && isPreviouslySavedRaw(existingArtifacts, "chatgptImagePromptsRaw", waited.responseText))) {
            return StepOutcome.waitingUser(stepLabel + ": पुराने जवाब को दोबारा स्वीकार नहीं किया गया।",
                "STALE_RESPONSE", "ChatGPT का नया जवाब पूरा होने पर Resume करें।");
        }

        ChatGptPromptNormalizer.NormalizationResult normalized = waited.copied
            ? ChatGptPromptNormalizer.normalizeCopiedScene(waited.responseText, sceneNumber, !imagePrompts)
            : waited.malformedAtBottom
            ? ChatGptPromptNormalizer.NormalizationResult.failure(
                ChatGptPromptNormalizer.FailureCode.MALFORMED_JSON,
                "Completed assistant response contained incomplete or malformed JSON."
            )
            : ChatGptPromptNormalizer.normalizeSingleScene(
                waited.responseText,
                sceneNumber,
                !imagePrompts
            );
        String extractedPrompt = normalized.ok ? normalized.stepPromptValue : "";
        if (extractedPrompt.isEmpty()) {
            final String repairCounterKey = rawResponseKey + "JsonRepairAttempts";
            final String repairDiagnosticKey = rawResponseKey + "JsonRepairDiagnostic";
            final int previousRepairAttempts = existingArtifacts != null
                ? existingArtifacts.optInt(repairCounterKey, 0)
                : 0;
            final String diagnostic = normalized.failureCode.name() + ": " + normalized.diagnostic;
            if (previousRepairAttempts < 2) {
                projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
                    artifacts.remove(pendingKey);
                    artifacts.put(repairCounterKey, previousRepairAttempts + 1);
                    artifacts.put(repairDiagnosticKey, diagnostic);
                });
                return StepOutcome.retryableError(
                    stepLabel + ": Scene " + sceneNumber + " का JSON अमान्य था ("
                        + diagnostic + ")। JARVIS ChatGPT से स्वतः सुधार का प्रयास "
                        + (previousRepairAttempts + 1) + "/2 करेगा।"
                );
            }
            return StepOutcome.waitingUser(
                stepLabel + ": Scene " + sceneNumber + " का JSON दो स्वतः सुधार प्रयासों के बाद भी अमान्य है ("
                    + diagnostic + ")।",
                "SCENE_PROMPT_JSON_INVALID",
                "ChatGPT की सीमा/त्रुटि जाँचें; JARVIS ने दो स्वतः सुधार प्रयास किए।"
            );
        }

        String normalizedJson = ChatGptPromptNormalizer.buildCanonicalJson(
            normalized.sceneNumber,
            normalized.durationSeconds,
            normalized.promptText
        );
        return persistExtractedSceneAndFinish(
            projectId,
            stepLabel,
            expectedSceneCount,
            sceneIndex,
            sceneNumber,
            promptsArrayKey,
            rawResponseKey,
            shaKey,
            verifiedFlagKey,
            extractedPrompt,
            normalizedJson,
            waited.responseText
        );
    }

    private StepOutcome tryConsumeAlreadyReadyResponse(
        String projectId,
        String stepLabel,
        boolean imagePrompts,
        int expectedSceneCount,
        int sceneIndex,
        int sceneNumber,
        String promptsArrayKey,
        String rawResponseKey,
        String shaKey,
        String verifiedFlagKey,
        JSONObject existingArtifacts,
        String previousRawBaseline,
        String promptText,
        ActionOutcome fg,
        ActionOutcome baselineCapture
    ) {
        if (baselineCapture == null || fg == null) return null;
        if (ChatGptClipboardCapture.isCopied(baselineCapture.detail)) return null;
        if (UiCheckHelper.isGenerationStillInProgress(fg.elements)) return null;
        if (baselineCapture.pendingOnly || baselineCapture.userPromptOnly) return null;

        String existingCandidate = "";
        if (!baselineCapture.segments.isEmpty()) {
            ChatGptResponseExtractor.ExtractionResult extracted =
                ChatGptResponseExtractor.extractAssistantResponse(
                    baselineCapture.segments,
                    previousRawBaseline,
                    promptText,
                    baselineCapture.screenWidth,
                    baselineCapture.screenHeight,
                    baselineCapture.composerTopY
                );
            if (!extracted.pendingOnly && !extracted.userPromptOnly) {
                existingCandidate = extracted.assistantText;
            }
        } else if (baselineCapture.ok) {
            existingCandidate = extractNewResponseDelta(
                baselineCapture.capturedText,
                previousRawBaseline,
                promptText
            );
        }

        existingCandidate = existingCandidate != null ? existingCandidate.trim() : "";
        if (existingCandidate.isEmpty()
            || ChatGptResponseExtractor.isOnlyUiChrome(existingCandidate)
            || isStatusPlaceholder(existingCandidate)
            || isGenericConversationalReply(existingCandidate)
            || isPreviouslySavedRaw(existingArtifacts, rawResponseKey, existingCandidate)
            || (!imagePrompts && isPreviouslySavedRaw(
                existingArtifacts, "chatgptImagePromptsRaw", existingCandidate))) {
            return null;
        }

        String preExtracted = parseSingleScenePrompt(
            existingCandidate,
            sceneNumber,
            !imagePrompts
        );
        String rawToSave = existingCandidate;

        if (preExtracted.isEmpty()) {
            ChatGptResponseVerification.JsonState jsonState =
                ChatGptResponseVerification.inspectJsonCompleteness(existingCandidate);
            boolean scrollable = hasScrollableContainer(fg.elements)
                || UiCheckHelper.findScrollToBottomButton(fg.elements) != null;
            if (jsonState == ChatGptResponseVerification.JsonState.TRUNCATED_JSON && scrollable) {
                ResponseWaitResult scrolledReady = waitForCompletedResponse(
                    previousRawBaseline,
                    promptText,
                    expectedSceneCount, sceneNumber, !imagePrompts
                );
                if (!scrolledReady.ok) {
                    return StepOutcome.waitingUser(
                        stepLabel + ": " + scrolledReady.detail,
                        scrolledReady.waitingReason,
                        "ChatGPT में पूरा जवाब आने पर उसे कॉपी कर JARVIS Dashboard में Save करें।"
                    );
                }
                if (ChatGptResponseExtractor.isOnlyUiChrome(scrolledReady.responseText)
                    || isStatusPlaceholder(scrolledReady.responseText)
                    || isGenericConversationalReply(scrolledReady.responseText)
                    || isPreviouslySavedRaw(existingArtifacts, rawResponseKey, scrolledReady.responseText)) {
                    return null;
                }
                if (scrolledReady.malformedAtBottom) return null;
                preExtracted = parseSingleScenePrompt(
                    scrolledReady.responseText,
                    sceneNumber,
                    !imagePrompts
                );
                rawToSave = scrolledReady.responseText;
            }
        }

        if (preExtracted.isEmpty()) {
            return null;
        }

        ChatGptPromptNormalizer.NormalizationResult readyNormalization =
            ChatGptPromptNormalizer.normalizeSingleScene(
                rawToSave,
                sceneNumber,
                !imagePrompts
            );
        if (!readyNormalization.ok) return null;
        if (!imagePrompts && existingArtifacts != null) {
            // A clipped viewport may show only one previous image JSON block, so the
            // complete-history prefix is not always enough to identify an old response.
            JSONArray previousImages = existingArtifacts.optJSONArray("chatgptImagePrompts");
            if (previousImages != null && readyNormalization.promptText.equals(
                previousImages.optString(sceneIndex, ""))) {
                return null;
            }
        }
        String normalizedJson = readyNormalization.normalizedJson;
        return persistExtractedSceneAndFinish(
            projectId,
            stepLabel,
            expectedSceneCount,
            sceneIndex,
            sceneNumber,
            promptsArrayKey,
            rawResponseKey,
            shaKey,
            verifiedFlagKey,
            preExtracted,
            normalizedJson,
            rawToSave
        );
    }

    private StepOutcome persistExtractedSceneAndFinish(
        String projectId,
        String stepLabel,
        int expectedSceneCount,
        int sceneIndex,
        int sceneNumber,
        String promptsArrayKey,
        String rawResponseKey,
        String shaKey,
        String verifiedFlagKey,
        String promptToSave,
        String normalizedJson,
        String rawResponse
    ) {
        final boolean[] appended = {false};
        boolean saved = projectRepository.updateWorkflowArtifacts(projectId, artifacts -> {
            JSONArray arr = artifacts.optJSONArray(promptsArrayKey);
            if (arr == null) arr = new JSONArray();
            if (arr.length() == sceneIndex) {
                arr.put(promptToSave);
                appended[0] = true;
            } else if (arr.length() == sceneIndex + 1
                && promptToSave.equals(arr.optString(sceneIndex, ""))) {
                appended[0] = true;
            }
            if (!appended[0]) return;

            artifacts.put(promptsArrayKey, arr);
            String normalizedArrayKey = promptsArrayKey + "Normalized";
            JSONArray normalizedArray = artifacts.optJSONArray(normalizedArrayKey);
            if (normalizedArray == null) normalizedArray = new JSONArray();
            if (!normalizedJson.isEmpty()) {
                // Use the same JSON-object schema as JarvisBridge, not a quoted JSON string.
                normalizedArray.put(sceneIndex, new JSONObject(normalizedJson));
                artifacts.put(normalizedArrayKey, normalizedArray);
            }
            artifacts.put(rawResponseKey, rawResponse);
            JSONArray rawByScene = artifacts.optJSONArray(rawResponseKey + "ByScene");
            if (rawByScene == null) rawByScene = new JSONArray();
            if (rawByScene.length() == sceneIndex) rawByScene.put(rawResponse);
            artifacts.put(rawResponseKey + "ByScene", rawByScene);
            artifacts.put(shaKey, ProjectRepository.computeSha256Hex(
                arr.toString().getBytes(StandardCharsets.UTF_8)
            ));
            artifacts.put(verifiedFlagKey, arr.length() == expectedSceneCount);
            artifacts.remove(rawResponseKey + "PendingSubmission");
            artifacts.remove(rawResponseKey + "JsonRepairAttempts");
            artifacts.remove(rawResponseKey + "JsonRepairDiagnostic");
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
            return StepOutcome.continueStep(
                stepLabel + ": Scene " + sceneNumber + "/" + expectedSceneCount
                    + " का prompt सेव और verify हो गया। अब Scene " + (sceneNumber + 1)
                    + " अपने-आप शुरू होगा (" + finalCount + "/" + expectedSceneCount + ")."
            );
        }

        return StepOutcome.completed(
            stepLabel + ": सभी " + finalCount + "/" + expectedSceneCount
                + " scene prompts क्रम से सेव और verify हो गए (sha256="
                + shortSha(savedSha) + ")."
        );
    }

    private static String buildPreviousSavedRawBaseline(JSONObject artifacts, String rawResponseKey) {
        if (artifacts == null) return "";
        JSONArray byScene = artifacts.optJSONArray(rawResponseKey + "ByScene");
        if (byScene != null && byScene.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < byScene.length(); i++) {
                String entry = byScene.optString(i, "").trim();
                if (!entry.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(entry);
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        return artifacts.optString(rawResponseKey, "").trim();
    }

    private static boolean isPreviouslySavedRaw(
        JSONObject artifacts,
        String rawResponseKey,
        String candidate
    ) {
        if (artifacts == null || candidate == null || candidate.trim().isEmpty()) return false;
        String normalizedCandidate = candidate.replace("\r\n", "\n").trim();
        String lastRaw = artifacts.optString(rawResponseKey, "").replace("\r\n", "\n").trim();
        if (!lastRaw.isEmpty() && lastRaw.equals(normalizedCandidate)) return true;
        JSONArray byScene = artifacts.optJSONArray(rawResponseKey + "ByScene");
        if (byScene != null) {
            for (int i = 0; i < byScene.length(); i++) {
                if (byScene.optString(i, "").replace("\r\n", "\n").trim().equals(normalizedCandidate)) {
                    return true;
                }
            }
        }
        return false;
    }

    private ResponseWaitResult waitForCompletedResponse(
        String baselineText,
        String submittedPrompt,
        int expectedSceneCount,
        int expectedSceneNumber,
        boolean animation
    ) {
        long deadline = System.currentTimeMillis() + responseTimeoutMs;
        String previousDiff = "";
        String accumulatedPrefix = "";
        String pendingScrollSignature = "";
        int stablePolls = 0;
        int consecutiveInspectMisses = 0;
        int foregroundRecoveries = 0;
        int scrollForwardAttempts = 0;
        int unchangedAfterSwipe = 0;
        boolean scrollButtonClicked = false;
        boolean gestureFallbackUsed = false;
        boolean sawStreamingOrPending = false;
        boolean sawUserPromptOnly = false;
        boolean sawCaptureAttempt = false;
        final int maxScrollForwardAttempts = 12;
        int adaptiveScrollAttempts = 0;
        int adaptiveIdlePolls = 0;
        int adaptiveStuckScrolls = 0;
        String adaptiveLastScrollViewport = "";
        String adaptiveStableJson = "";
        int adaptiveStableJsonPolls = 0;
        boolean adaptiveBottomButtonTried = false;
        int adaptiveVisualBottomAttempts = 0;
        int streamingJumpPolls = 0;
        String malformedCopied = "";
        int malformedCopiedPolls = 0;
        int visibleCopyRowPolls = 0;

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
                if (consecutiveInspectMisses >= MAX_TRANSIENT_INSPECT_MISSES
                    && foregroundRecoveries < 4
                    && "TARGET_APP_UNAVAILABLE".equals(inspect.code)
                    && driver.supportsAdaptiveUiActions()) {
                    foregroundRecoveries++;
                    ActionOutcome recovered = driver.recoverChatGptForeground(foregroundTimeoutMs);
                    if (recovered.ok) {
                        consecutiveInspectMisses = 0;
                        // Do not clear the submitted prompt, baseline, or accumulated response.
                        continue;
                    }
                }
                if (consecutiveInspectMisses > MAX_TRANSIENT_INSPECT_MISSES) {
                    if (driver.supportsAdaptiveUiActions()
                        && ("com.jarvis.ai".equals(inspect.targetPackage)
                            || "com.android.systemui".equals(inspect.targetPackage))) {
                        return ResponseWaitResult.fail("USER_FOREGROUND_PAUSE",
                            "आप Dashboard/Recent Apps में हैं। JARVIS ने सुरक्षित रूप से रुकना चुना; अगला Resume इसी Scene से होगा।");
                    }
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

            if (driver.supportsAdaptiveUiActions() && isVerifiedEmptyWelcome(inspect.elements)
                && "EMPTY".equals(driver.chatGptDraftState(submittedPrompt))) {
                return ResponseWaitResult.fail("CHATGPT_CONVERSATION_REOPEN_REQUIRED",
                    "ChatGPT ने नया खाली chat खोला। पिछला Scene भेजा गया है; उसकी बातचीत खोलें, फिर Resume करें।");
            }
            boolean streaming = UiCheckHelper.isGenerationStillInProgress(inspect.elements);
            if (streaming) sawStreamingOrPending = true;

            // Jump to the latest message before trying Copy. The native Compose
            // arrow can be visible during generation and while the response is clipped.
            if (driver.supportsAdaptiveUiActions() && !adaptiveBottomButtonTried) {
                UiElementInfo jump = UiCheckHelper.findScrollToBottomButton(inspect.elements);
                if (jump != null) {
                    adaptiveBottomButtonTried = true;
                    ActionOutcome jumped = driver.click(jump.viewId, jump.contentDesc, jump.text, "chatgpt");
                    if (!jumped.ok && ChatGptSendController.hasBounds(jump)) {
                        jumped = driver.tapAt((jump.left+jump.right)/2f, (jump.top+jump.bottom)/2f, "chatgpt");
                    }
                    if (jumped.ok) {
                        adaptiveScrollAttempts++;
                        adaptiveStuckScrolls = 0;
                        continue;
                    }
                }
            }

            ActionOutcome captured = driver.captureVisibleResponse("chatgpt");
            boolean emptyOutcome = !captured.ok
                && ("EMPTY_RESPONSE".equals(captured.code)
                    || "RESPONSE_NOT_FOUND".equals(captured.code));
            if (!captured.ok && !emptyOutcome
                && (!driver.supportsAdaptiveUiActions()
                    || "TARGET_APP_UNAVAILABLE".equals(captured.code)
                    || "SERVICE_DISABLED".equals(captured.code)
                    || "SERVICE_DISCONNECTED".equals(captured.code))) continue;
            sawCaptureAttempt = true;

            // Copy yields the complete original message, not a viewport fragment. Do not
            // strip/merge its JSON or mistake the old pre-send answer for a new one.
            boolean copiedTransport = captured.ok && ChatGptClipboardCapture.isCopied(captured.detail);
            boolean oldCopyRow = false;
            if (copiedTransport) {
                String copied = captured.capturedText.trim();
                oldCopyRow = copied.equals(baselineText.trim()) || copied.equals(submittedPrompt.trim());
                if (!streaming && !copied.isEmpty() && !copied.equals(baselineText.trim())
                    && !copied.equals(submittedPrompt.trim())) {
                    // Copy is a complete message transport; the scene-aware decoder,
                    // not the viewport completeness heuristic, validates its JSON.
                    ChatGptPromptNormalizer.NormalizationResult transport =
                        ChatGptPromptNormalizer.normalizeCopiedScene(copied, expectedSceneNumber, animation);
                    if (transport.ok || !driver.supportsAdaptiveUiActions()) {
                        return ResponseWaitResult.successCopied(copied);
                    }
                    // A previous scene's Copy row may briefly be visible. Do
                    // not turn its valid JSON into a repair of the current scene.
                    if (transport.failureCode == ChatGptPromptNormalizer.FailureCode.SCENE_NUMBER_MISMATCH) {
                        oldCopyRow = true;
                        malformedCopied = "";
                        malformedCopiedPolls = 0;
                    } else {
                    if (copied.equals(malformedCopied)) malformedCopiedPolls++;
                    else { malformedCopied = copied; malformedCopiedPolls = 1; }
                    // A fresh clipboard timestamp alone doesn't prove that a clipped
                    // viewport supplied the full assistant response.
                    if (malformedCopiedPolls >= 2
                        && ChatGptClipboardCapture.latestCopy(inspect.elements) != null
                        && UiCheckHelper.findScrollToBottomButton(inspect.elements) == null) {
                        return ResponseWaitResult.successCopied(copied);
                    }
                    }
                }
                // A previous response's Copy row can be visible above the current
                // response. Do not keep clicking it; the adaptive path seeks the bottom.
                if (!driver.supportsAdaptiveUiActions()) continue;
            }

            boolean pendingOnly = captured.pendingOnly;
            boolean userPromptOnly = captured.userPromptOnly || copiedTransport;
            String diff = "";
            if (!copiedTransport && !captured.segments.isEmpty()) {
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
            } else if (captured.ok && !copiedTransport) {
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

            if (driver.supportsAdaptiveUiActions()) {
                // The response viewport may expose no scrollable Accessibility node,
                // only the user's bubble, or a clipped assistant row. Do not treat
                // any of these as the end of an answer.
                if (streaming) {
                    adaptiveIdlePolls = 0;
                    adaptiveStableJsonPolls = 0;
                    if (++streamingJumpPolls >= 3 && adaptiveVisualBottomAttempts < 4) {
                        streamingJumpPolls = 0;
                        adaptiveVisualBottomAttempts++;
                        if (tapVerifiedVisualBottom(driver)) adaptiveScrollAttempts++;
                    }
                    continue;
                }
                String candidate = (!pendingOnly && !userPromptOnly) ? diff.trim() : "";
                if (!candidate.isEmpty()
                    && ChatGptResponseVerification.inspectJsonCompleteness(candidate)
                        == ChatGptResponseVerification.JsonState.COMPLETE_JSON) {
                    if (candidate.equals(adaptiveStableJson)) adaptiveStableJsonPolls++;
                    else {
                        adaptiveStableJson = candidate;
                        adaptiveStableJsonPolls = 1;
                    }
                    if (adaptiveStableJsonPolls >= 2) return ResponseWaitResult.success(candidate);
                    continue;
                }
                if (!oldCopyRow && ChatGptClipboardCapture.latestCopy(inspect.elements) != null) {
                    // We are at an assistant action row. Capture already tried
                    // the full message; do not keep swiping past the Copy row.
                    if (++visibleCopyRowPolls >= 4) {
                        return ResponseWaitResult.fail("COPY_RESPONSE_UNVERIFIED",
                            "Copy row दिखाई दी, लेकिन Scene " + expectedSceneNumber
                            + " का पूरा सही JSON नहीं मिला। पहले भेजा Scene सुरक्षित है।");
                    }
                    continue;
                }
                visibleCopyRowPolls = 0;
                // No synthesized/concatenated viewport fragments are committed on
                // the adaptive path. Obtain the full node or full-message Copy instead.
                adaptiveStableJsonPolls = 0;
                adaptiveStableJson = "";
                if (++adaptiveIdlePolls < 2) continue;
                adaptiveIdlePolls = 0;

                String viewport = ChatGptResponseVerification.buildViewportSignature(
                    candidate, captured, inspect.elements);
                if (viewport.equals(adaptiveLastScrollViewport)) adaptiveStuckScrolls++;
                else adaptiveStuckScrolls = 0;
                if (adaptiveVisualBottomAttempts < 4) {
                    adaptiveVisualBottomAttempts++;
                    if (tapVerifiedVisualBottom(driver)) {
                        adaptiveLastScrollViewport = viewport;
                        adaptiveScrollAttempts++;
                        adaptiveStuckScrolls = 0;
                        continue;
                    }
                }
                if (adaptiveScrollAttempts >= 16 || adaptiveStuckScrolls >= 3) {
                    // Continue waiting for the model to complete or for a fresh
                    // viewport. Never ask the model to regenerate a merely clipped answer.
                    continue;
                }
                UiElementInfo jump = UiCheckHelper.findScrollToBottomButton(inspect.elements);
                if (jump != null && !adaptiveBottomButtonTried) {
                    adaptiveBottomButtonTried = true;
                    ActionOutcome jumped = driver.click(jump.viewId, jump.contentDesc, jump.text, "chatgpt");
                    if (jumped.ok) {
                        adaptiveLastScrollViewport = viewport;
                        adaptiveScrollAttempts++;
                        continue;
                    }
                }
                // A gesture in the actual chat content is reliable even when
                // Compose exposes no ACTION_SCROLL_FORWARD node.
                ActionOutcome swiped = adaptiveStuckScrolls == 1
                    && UiCheckHelper.hasAnyScrollForwardContainer(inspect.elements)
                    ? driver.scroll("forward", "chatgpt")
                    : driver.swipe("up", "chatgpt");
                if (swiped.ok) {
                    adaptiveScrollAttempts++;
                    adaptiveLastScrollViewport = viewport;
                } else if ("TARGET_APP_UNAVAILABLE".equals(swiped.code)) {
                    // Allow the next inspection to restore the foreground.
                    adaptiveLastScrollViewport = "";
                } else {
                    adaptiveScrollAttempts++;
                    adaptiveLastScrollViewport = viewport;
                }
                continue;
            }

            if (pendingOnly || userPromptOnly) {
                stablePolls = 0;
                previousDiff = "";
                continue;
            }
            String merged = mergeResponseParts(accumulatedPrefix, diff);
            if (merged.isEmpty()) {
                UiElementInfo bottom = UiCheckHelper.findScrollToBottomButton(inspect.elements);
                if (!streaming && bottom != null && !scrollButtonClicked) {
                    scrollButtonClicked = true;
                    driver.click(bottom.viewId, bottom.contentDesc, bottom.text, "chatgpt");
                }
                continue;
            }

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
                && bottomActionBar && scrollBottomButton == null) {
                // Stable malformed response with a visible assistant action bar: ask
                // ChatGPT to regenerate it. Never persist a partial JSON container.
                return ResponseWaitResult.malformedAtBottom(merged);
            }

            if (jsonState == ChatGptResponseVerification.JsonState.TRUNCATED_JSON
                && !hasScrollableContainer && scrollBottomButton == null) {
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

        if (!previousDiff.isEmpty() && stablePolls >= 2) {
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

        if (driver.supportsAdaptiveUiActions() && adaptiveScrollAttempts > 0) {
            return ResponseWaitResult.fail("SCROLL_BOTTOM_NOT_REACHED",
                "ChatGPT का पूरा जवाब/Copy अभी सत्यापित नहीं हुआ। अधूरा जवाब सेव नहीं किया गया; Resume उसी भेजे गए Scene की प्रतीक्षा करेगा।");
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

    private static boolean tapVerifiedVisualBottom(AutomationDriver driver) {
        if (Thread.currentThread().isInterrupted()) return false;
        ActionOutcome visual = driver.findChatGptVisualBottom();
        if (!visual.ok || visual.elements.size()!=1) return false;
        UiElementInfo icon=visual.elements.get(0);
        if (!ChatGptSendController.hasBounds(icon)) return false;
        return driver.tapAt((icon.left+icon.right)/2f, (icon.top+icon.bottom)/2f, "chatgpt").ok;
    }

    static boolean isVerifiedEmptyWelcome(List<UiElementInfo> elements) {
        if (UiCheckHelper.findPromptInputField(elements) == null
            || UiCheckHelper.isGenerationStillInProgress(elements)
            || UiCheckHelper.hasAssistantBottomActionBar(elements)
            || hasScrollableContainer(elements)) return false;
        if (elements == null) return false;
        for (UiElementInfo e : elements) {
            if (e == null || e.editable) continue;
            for (String label : new String[] {e.text, e.contentDesc}) {
                String text = label.trim().toLowerCase(java.util.Locale.ROOT).replace('\u2019', '\'');
                if (text.equals("what's on your mind today?") || text.equals("what's on your mind tonight?")
                    || text.equals("what's on your mind?") || text.equals("what's on your mind this morning?")
                    || text.equals("what can i help with?") || text.equals("what can i do for you?")
                    || text.equals("what can i do for you today?") || text.equals("how can i help you?")
                    || text.equals("how can i help you today?")) return true;
            }
        }
        return false;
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
        // Keep one authoritative parser for both production handoff and JVM tests.
        // This accepts fenced JSON, repairs safe formatting issues, validates the
        // requested scene, and defaults omitted animation duration to 4 seconds.
        ChatGptPromptNormalizer.NormalizationResult result =
            ChatGptPromptNormalizer.normalizeSingleScene(
                responseText,
                expectedSceneNumber,
                animation
            );
        return result.ok ? result.stepPromptValue : "";
    }

    private static String escapeControlCharactersInsideJsonStrings(String json) {
        if (json == null || json.isEmpty()) return "";
        StringBuilder out = new StringBuilder(json.length() + 32);
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (inString) {
                if (escaped) {
                    out.append(ch);
                    escaped = false;
                } else if (ch == '\\') {
                    out.append(ch);
                    escaped = true;
                } else if (ch == '"') {
                    out.append(ch);
                    inString = false;
                } else if (ch == '\n') {
                    out.append("\\n");
                } else if (ch == '\r') {
                    out.append("\\r");
                } else if (ch == '\t') {
                    out.append("\\t");
                } else if (ch < 0x20) {
                    out.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) ch));
                } else {
                    out.append(ch);
                }
            } else {
                out.append(ch);
                if (ch == '"') inString = true;
            }
        }
        return out.toString();
    }

    static boolean isStatusPlaceholder(String value) {
        if (value == null || value.trim().isEmpty()) return true;
        String normalized = value.toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[^a-z0-9]+", " ").trim();
        return normalized.equals("greeting a response")
            || normalized.equals("generating a response")
            || normalized.equals("creating a response")
            || normalized.equals("response ready")
            || normalized.equals("response is ready")
            || normalized.equals("response complete")
            || normalized.equals("response completed")
            || normalized.equals("ready")
            || normalized.equals("ready for your response")
            || normalized.equals("output ready")
            || normalized.equals("finished generating")
            || normalized.equals("thinking")
            || normalized.equals("searching")
            || normalized.equals("loading")
            || normalized.equals("working")
            || normalized.equals("please wait")
            || normalized.equals("response is being generated")
            || normalized.equals("generating response");
    }

    static boolean isGenericConversationalReply(String value) {
        if (value == null || value.trim().isEmpty()) return true;
        String trimmed = value.trim();
        if (!extractJsonCandidate(trimmed).isEmpty()) {
            return false;
        }
        String normalized = trimmed.toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[^a-z0-9]+", " ").trim();
        if (normalized.isEmpty()) return true;
        if (isStatusPlaceholder(normalized)) return true;
        return normalized.equals("hello")
            || normalized.equals("hi")
            || normalized.equals("hey")
            || normalized.equals("hello there")
            || normalized.equals("hi there")
            || normalized.equals("how can i help")
            || normalized.equals("how can i help you")
            || normalized.equals("how can i help you today")
            || normalized.equals("how can i assist you")
            || normalized.equals("how can i assist you today")
            || normalized.equals("what can i help with")
            || normalized.equals("what can i help you with")
            || normalized.equals("where should we begin")
            || normalized.equals("ready when you are")
            || normalized.startsWith("hello how can i help")
            || normalized.startsWith("hi how can i help")
            || normalized.startsWith("hey how can i help")
            || normalized.startsWith("how can i help")
            || normalized.startsWith("how can i assist")
            || normalized.startsWith("what can i help")
            || normalized.startsWith("what would you like")
            || normalized.startsWith("sure please ")
            || normalized.startsWith("sure i can help")
            || normalized.startsWith("sure here")
            || normalized.startsWith("of course please ")
            || normalized.startsWith("certainly please ")
            || normalized.startsWith("got it please ")
            || normalized.startsWith("i d be happy to help")
            || normalized.startsWith("i would be happy to help")
            || normalized.startsWith("please share ")
            || normalized.startsWith("please provide ")
            || normalized.startsWith("send me the ")
            || normalized.startsWith("you haven t shared");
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

    /**
     * Finds the first complete prompt JSON container inside captured ChatGPT text.
     * Accessibility capture can include surrounding UI text, Markdown fences, or braces
     * from unrelated snippets. Do not join the first opening brace to the last
     * closing brace: that can turn an otherwise valid response into invalid JSON.
     */
    private static String extractJsonCandidate(String text) {
        if (text == null || text.isEmpty()) return "";
        for (int start = 0; start < text.length(); start++) {
            char first = text.charAt(start);
            if (first != '{' && first != '[') continue;
            int end = findBalancedJsonEnd(text, start);
            if (end < start) continue;
            String candidate = text.substring(start, end + 1).trim();
            if (isPromptJsonContainer(candidate)) return candidate;
            start = end;
        }
        return "";
    }

    private static int findBalancedJsonEnd(String text, int start) {
        char[] stack = new char[text.length() - start];
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{' || ch == '[') {
                stack[depth++] = ch;
            } else if (ch == '}' || ch == ']') {
                if (depth == 0) return -1;
                char opening = stack[depth - 1];
                if ((ch == '}' && opening != '{') || (ch == ']' && opening != '[')) {
                    return -1;
                }
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static boolean isPromptJsonContainer(String candidate) {
        try {
            // Accessibility may capture literal line breaks inside a JSON prompt string.
            // Repair those before strict validation, otherwise the candidate is discarded
            // before parseSingleScenePrompt gets a chance to normalize it.
            String normalizedCandidate = escapeControlCharactersInsideJsonStrings(candidate);
            if (normalizedCandidate.startsWith("{")) {
                JSONObject root = new JSONObject(normalizedCandidate);
                return root.has("prompts")
                    || root.has("image_prompts")
                    || root.has("animation_prompts")
                    || root.has("items")
                    || root.has("scenes");
            }
            if (normalizedCandidate.startsWith("[")) {
                new JSONArray(normalizedCandidate);
                return true;
            }
        } catch (JSONException ignored) {
            // Keep scanning: a later balanced JSON block may be the actual response.
        }
        return false;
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
        if (prompt.length() >= 8
            && !isStatusPlaceholder(prompt)
            && !isGenericConversationalReply(prompt)
            && !output.contains(prompt)) {
            output.add(prompt);
        }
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
        final boolean malformedAtBottom;
        final boolean copied;

        private ResponseWaitResult(
            boolean ok,
            String waitingReason,
            String detail,
            String responseText,
            boolean malformedAtBottom,
            boolean copied
        ) {
            this.ok = ok;
            this.waitingReason = waitingReason;
            this.detail = detail;
            this.responseText = responseText;
            this.malformedAtBottom = malformedAtBottom;
            this.copied = copied;
        }

        static ResponseWaitResult success(String responseText) {
            return new ResponseWaitResult(true, "", "", responseText, false, false);
        }

        static ResponseWaitResult successCopied(String responseText) {
            return new ResponseWaitResult(true, "", "", responseText, false, true);
        }

        static ResponseWaitResult malformedAtBottom(String responseText) {
            return new ResponseWaitResult(true, "", "", responseText, true, false);
        }

        static ResponseWaitResult fail(String reason, String detail) {
            return new ResponseWaitResult(false, reason, detail, "", false, false);
        }
    }
}

