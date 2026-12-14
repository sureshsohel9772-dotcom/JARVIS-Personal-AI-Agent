package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 7 Google Flow automation handler:
 * checks prerequisites (verified generatedImages + saved chatgptAnimationPrompts),
 * checks already-verified video clips in app-private storage, otherwise launches Google Flow
 * (https://labs.google/fx/tools/flow), attempts accessible prompt entry where supported,
 * and pauses in WAITING_USER until generated clips are imported and verified (duration, resolution, SHA-256).
 */
public class GoogleFlowStepAutomation {

    public static final String GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final long foregroundTimeoutMs;

    public GoogleFlowStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        this(projectRepository, driver, artifactVerifier, FOREGROUND_TIMEOUT_MS);
    }

    public GoogleFlowStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        long foregroundTimeoutMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
    }

    public StepOutcome execute(String projectId) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        if (artifacts == null) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: पहले के workflow artifacts उपलब्ध नहीं हैं।",
                "WORKFLOW_ARTIFACTS_MISSING",
                "पहले Steps 4–6 पूरे करें।"
            );
        }

        List<String> animationPrompts = readSavedAnimationPrompts(artifacts);
        if (animationPrompts.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: ChatGPT Animation Prompts अभी सेव नहीं हैं।",
                "MISSING_ANIMATION_PROMPTS",
                "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।"
            );
        }

        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() == 0) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: पहले Step 6 की verified Meta AI images आवश्यक हैं।",
                "MISSING_SOURCE_IMAGES",
                "पहले Meta AI images जनरेट व JARVIS में Import करें।"
            );
        }

        ClipVerificationSummary clipSummary = verifyPersistedClips(projectId, artifacts);
        if (clipSummary.verifiedCount > 0 && clipSummary.allValid) {
            return StepOutcome.completed(
                "Verified " + clipSummary.verifiedCount + " Google Flow video clip(s) with duration & SHA-256."
            );
        }
        if (clipSummary.failureDetail != null && !clipSummary.failureDetail.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Clip Verification विफल: " + clipSummary.failureDetail,
                "CLIP_ARTIFACT_VERIFICATION_FAILED",
                "वैध video clips डाउनलोड करके JARVIS में '🎞 Import Video Clips' से चुनें।"
            );
        }

        if (!driver.isAccessibilityRegistered() || !driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: Accessibility उपलब्ध नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow native app खोलें (न मिले तो Chrome में " + GOOGLE_FLOW_URL + "), 4s/6s/8s clips बनाएं और JARVIS में '🎞 Import Video Clips' दबाएँ।"
            );
        }

        boolean launched = driver.launchUrl(GOOGLE_FLOW_URL, "google_flow");
        if (!launched) {
            return StepOutcome.waitingUser(
                "Google Flow URL खोला नहीं जा सका।",
                "GOOGLE_FLOW_LAUNCH_FAILED",
                "Google Flow app खोलें; app उपलब्ध न हो तो Chrome में " + GOOGLE_FLOW_URL + " खोलकर clips JARVIS में Import करें।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                "Google Flow app/Chrome समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "GOOGLE_FLOW_FOREGROUND_TIMEOUT",
                "Google Flow app में Login/CAPTCHA पूरा करें और clips Import करें।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Google Flow app में Login/CAPTCHA पूरा करें, clips डाउनलोड कर JARVIS में '🎞 Import Video Clips' दबाएँ।"
            );
        }

        String err = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!err.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow स्क्रीन पर त्रुटि दिखी: " + err,
                "GOOGLE_FLOW_ERROR_DETECTED",
                "त्रुटि ठीक करके clips बनाएं और JARVIS में Import करें।"
            );
        }

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        boolean promptEntered = false;
        if (inputField != null) {
            ActionOutcome typed = driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                animationPrompts.get(0),
                "google_flow"
            );
            promptEntered = typed.ok;
        }

        String msg = promptEntered
            ? ("Google Flow खुला है और पहला Animation Prompt दर्ज हुआ। Image attachment व 4s/6s/8s clip generation/download पूरा करें।")
            : ("Google Flow (" + fg.targetPackage + ") खोला गया। Image अपलोड, Animation Prompt और 4s/6s/8s clip download पूरा करें।");

        return StepOutcome.waitingUser(
            msg,
            "CLIP_IMPORT_REQUIRED",
            "सभी video clips डाउनलोड करने के बाद JARVIS Dashboard में '🎞 Import Video Clips' दबाकर चुनें ताकि duration और SHA-256 सत्यापित हो सके।"
        );
    }

    private ClipVerificationSummary verifyPersistedClips(String projectId, JSONObject artifacts) {
        JSONArray clips = artifacts.optJSONArray("generatedClips");
        if (clips == null || clips.length() == 0) {
            return new ClipVerificationSummary(0, false, "");
        }
        int verifiedCount = 0;
        for (int i = 0; i < clips.length(); i++) {
            JSONObject entry = clips.optJSONObject(i);
            if (entry == null) {
                return new ClipVerificationSummary(verifiedCount, false, "Invalid clip metadata.");
            }
            String path = entry.optString("relativePath", entry.optString("filePath", ""));
            String expectedSha = entry.optString("sha256", "");
            File resolved = projectRepository.resolveArtifactFile(projectId, path);
            ArtifactCheckResult check = artifactVerifier.verifyVideoClipFile(resolved, expectedSha);
            if (!check.verified) {
                return new ClipVerificationSummary(
                    verifiedCount,
                    false,
                    "Clip #" + (i + 1) + ": " + check.detail
                );
            }
            verifiedCount++;
        }
        return new ClipVerificationSummary(verifiedCount, verifiedCount > 0, "");
    }

    private static List<String> readSavedAnimationPrompts(JSONObject artifacts) {
        List<String> list = new ArrayList<>();
        JSONArray arr = artifacts.optJSONArray("chatgptAnimationPrompts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String item = arr.optString(i, "").trim();
                if (!item.isEmpty()) {
                    list.add(item);
                }
            }
        }
        if (list.isEmpty()) {
            String raw = artifacts.optString("chatgptAnimationPromptsRaw", "").trim();
            if (!raw.isEmpty()) {
                list.add(raw);
            }
        }
        return list;
    }

    private static final class ClipVerificationSummary {
        final int verifiedCount;
        final boolean allValid;
        final String failureDetail;

        ClipVerificationSummary(int verifiedCount, boolean allValid, String failureDetail) {
            this.verifiedCount = verifiedCount;
            this.allValid = allValid;
            this.failureDetail = failureDetail;
        }
    }
}
