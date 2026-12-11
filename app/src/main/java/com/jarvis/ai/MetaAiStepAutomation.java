package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 6 Meta AI automation handler:
 * checks already-verified imported images in app-private storage, otherwise launches Meta AI
 * (app or Chrome https://www.meta.ai), submits saved Image Prompts where Accessibility exposes controls,
 * watches for download controls, and pauses in WAITING_USER until generated images are saved/imported
 * and verified with ArtifactVerifier + SHA-256.
 */
public class MetaAiStepAutomation {

    public static final String META_AI_URL = "https://www.meta.ai";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long GENERATION_WAIT_MS = 12000L;
    private static final long POLL_INTERVAL_MS = 1000L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final long foregroundTimeoutMs;
    private final long generationWaitMs;
    private final long pollIntervalMs;

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        this(
            projectRepository,
            driver,
            artifactVerifier,
            FOREGROUND_TIMEOUT_MS,
            GENERATION_WAIT_MS,
            POLL_INTERVAL_MS
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        long foregroundTimeoutMs,
        long generationWaitMs,
        long pollIntervalMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.generationWaitMs = generationWaitMs;
        this.pollIntervalMs = pollIntervalMs;
    }

    public StepOutcome execute(String projectId) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        List<String> prompts = readSavedImagePrompts(artifacts);
        if (prompts.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: ChatGPT से प्राप्त verified Image Prompts अभी सेव नहीं हैं।",
                "MISSING_IMAGE_PROMPTS",
                "पहले Step 4 (ChatGPT Image Prompts) पूरा करें।"
            );
        }

        ImageVerificationSummary existingSummary = verifyPersistedImages(projectId, artifacts);
        if (existingSummary.verifiedCount > 0 && existingSummary.allValid) {
            return StepOutcome.completed(
                "Verified " + existingSummary.verifiedCount + " generated Meta AI image(s) with SHA-256."
            );
        }
        if (existingSummary.failureDetail != null && !existingSummary.failureDetail.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Verification विफल: " + existingSummary.failureDetail,
                "IMAGE_ARTIFACT_VERIFICATION_FAILED",
                "Meta AI images दोबारा डाउनलोड करके JARVIS में Import Images से चुनें।"
            );
        }

        if (!driver.isAccessibilityRegistered()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: Accessibility Service इस build में उपलब्ध नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "Meta AI (" + META_AI_URL + ") खोलकर saved prompts से images डाउनलोड करें, फिर JARVIS में Import Images चुनें।"
            );
        }

        if (!driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: Accessibility Service चालू/connected नहीं है।",
                "ACCESSIBILITY_DISCONNECTED",
                "Accessibility चालू करें या Meta AI में images बनाकर JARVIS में Import Images से सेव करें।"
            );
        }

        String verifiedMetaPkg = driver.getVerifiedPackage("meta_ai");
        boolean launched = !verifiedMetaPkg.isEmpty()
            ? driver.launchApp("meta_ai")
            : driver.launchUrl(META_AI_URL, "meta_ai");
        if (!launched) {
            return StepOutcome.waitingUser(
                "Meta AI (app/Chrome) खोला नहीं जा सका।",
                "META_AI_LAUNCH_FAILED",
                "Chrome में " + META_AI_URL + " खोलें, images डाउनलोड कर JARVIS में Import Images दबाएँ।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("meta_ai", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                "Meta AI समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "META_AI_FOREGROUND_TIMEOUT",
                "Meta AI स्क्रीन खोलें, Login जांचें और images बनाकर Import Images दबाएँ।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                "Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Meta AI में Login/CAPTCHA पूरा करें, images जनरेट कर Import Images से चुनें।"
            );
        }

        String screenError = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!screenError.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI स्क्रीन पर त्रुटि दिखी: " + screenError,
                "META_AI_ERROR_DETECTED",
                "त्रुटि हल करें, images डाउनलोड कर JARVIS में Import Images दबाएँ।"
            );
        }

        int submittedCount = 0;
        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        if (inputField != null) {
            String firstPrompt = prompts.get(0);
            ActionOutcome typed = driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                firstPrompt,
                "meta_ai"
            );
            if (typed.ok) {
                ActionOutcome postType = driver.inspectScreen("meta_ai");
                UiElementInfo submitBtn = postType.ok
                    ? UiCheckHelper.findEnabledSendButton(postType.elements)
                    : null;
                if (submitBtn != null) {
                    ActionOutcome clicked = driver.click(
                        submitBtn.viewId,
                        submitBtn.contentDesc,
                        submitBtn.text,
                        "meta_ai"
                    );
                    if (clicked.ok) {
                        submittedCount++;
                        waitForGenerationAndTryDownload();
                    }
                }
            }
        }

        String detail = submittedCount > 0
            ? ("Meta AI में prompt सबमिट किया गया। Android Scoped Storage सुरक्षा के कारण डाउनलोड की गई images को सत्यापित करने हेतु Import Images से चुनना आवश्यक है।")
            : ("Meta AI खोला गया (" + fg.targetPackage + "), लेकिन editable/generate या auto-save नियंत्रण पूरे नहीं मिले। कृपया images जनरेट कर डाउनलोड करें और JARVIS में Import Images दबाएँ।");

        return StepOutcome.waitingUser(
            detail,
            "MEDIA_IMPORT_REQUIRED",
            "Meta AI में सभी scene images डाउनलोड करें, फिर JARVIS में '🖼 Import Images' दबाकर चुनें ताकि SHA-256 सत्यापन हो सके।"
        );
    }

    private void waitForGenerationAndTryDownload() {
        long deadline = System.currentTimeMillis() + generationWaitMs;
        while (System.currentTimeMillis() <= deadline) {
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            ActionOutcome inspect = driver.inspectScreen("meta_ai");
            if (!inspect.ok) {
                return;
            }
            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return;
            }
            if (!UiCheckHelper.isGenerationStillInProgress(inspect.elements)) {
                UiElementInfo downloadBtn = findDownloadButton(inspect.elements);
                if (downloadBtn != null) {
                    driver.click(
                        downloadBtn.viewId,
                        downloadBtn.contentDesc,
                        downloadBtn.text,
                        "meta_ai"
                    );
                    return;
                }
            }
        }
    }

    private ImageVerificationSummary verifyPersistedImages(String projectId, JSONObject artifacts) {
        if (artifacts == null) {
            return new ImageVerificationSummary(0, false, "");
        }
        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() == 0) {
            return new ImageVerificationSummary(0, false, "");
        }
        int verifiedCount = 0;
        for (int i = 0; i < images.length(); i++) {
            JSONObject entry = images.optJSONObject(i);
            if (entry == null) {
                return new ImageVerificationSummary(verifiedCount, false, "Invalid image artifact record.");
            }
            String path = entry.optString("relativePath", entry.optString("filePath", ""));
            String expectedSha = entry.optString("sha256", "");
            File resolved = projectRepository.resolveArtifactFile(projectId, path);
            ArtifactCheckResult check = artifactVerifier.verifyImageFile(resolved, expectedSha);
            if (!check.verified) {
                return new ImageVerificationSummary(
                    verifiedCount,
                    false,
                    "Image #" + (i + 1) + ": " + check.detail
                );
            }
            verifiedCount++;
        }
        return new ImageVerificationSummary(verifiedCount, verifiedCount > 0, "");
    }

    private static List<String> readSavedImagePrompts(JSONObject artifacts) {
        List<String> list = new ArrayList<>();
        if (artifacts == null) {
            return list;
        }
        JSONArray arr = artifacts.optJSONArray("chatgptImagePrompts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String item = arr.optString(i, "").trim();
                if (!item.isEmpty()) {
                    list.add(item);
                }
            }
        }
        if (list.isEmpty()) {
            String raw = artifacts.optString("chatgptImagePromptsRaw", "").trim();
            if (!raw.isEmpty()) {
                list.add(raw);
            }
        }
        return list;
    }

    private static UiElementInfo findDownloadButton(List<UiElementInfo> elements) {
        if (elements == null) {
            return null;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled) {
                continue;
            }
            String combined = (el.text + " " + el.contentDesc + " " + el.viewId).toLowerCase(Locale.ROOT);
            if (combined.contains("download") || combined.contains("save image")) {
                return el;
            }
        }
        return null;
    }

    private static final class ImageVerificationSummary {
        final int verifiedCount;
        final boolean allValid;
        final String failureDetail;

        ImageVerificationSummary(int verifiedCount, boolean allValid, String failureDetail) {
            this.verifiedCount = verifiedCount;
            this.allValid = allValid;
            this.failureDetail = failureDetail;
        }
    }
}
