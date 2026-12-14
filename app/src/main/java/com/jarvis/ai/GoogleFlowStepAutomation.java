package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 7 Google Flow automation handler.
 * It enters one scene's animation prompt at a time and does not complete until every
 * scene clip is imported in order and its file, SHA-256 and expected 4/6/8 second
 * duration have been verified.
 */
public class GoogleFlowStepAutomation {

    public static final String GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long DURATION_TOLERANCE_MS = 500L;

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

        if (!artifacts.optBoolean("chatgptAnimationPromptsVerified", false)) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: सभी scene-specific Animation Prompts verify नहीं हुए हैं।",
                "ANIMATION_PROMPTS_INCOMPLETE",
                "पहले ChatGPT Step 5 के सभी scenes पूरे करें।"
            );
        }

        List<String> animationPrompts = readSavedAnimationPrompts(artifacts);
        if (animationPrompts.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: verified Animation Prompts उपलब्ध नहीं हैं।",
                "MISSING_ANIMATION_PROMPTS",
                "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।"
            );
        }

        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() < animationPrompts.size()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: " + animationPrompts.size()
                    + " scenes के matching verified Meta AI images अभी उपलब्ध नहीं हैं।",
                "MISSING_SOURCE_IMAGES",
                "हर Scene की एक matching Meta AI image JARVIS में Import करें।"
            );
        }

        ClipVerificationSummary clipSummary = verifyPersistedClips(
            projectId, artifacts, animationPrompts
        );
        if (clipSummary.failureDetail != null && !clipSummary.failureDetail.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Clip Verification विफल: " + clipSummary.failureDetail,
                "CLIP_ARTIFACT_VERIFICATION_FAILED",
                "गलत/अधूरे clips हटाकर सही Scene order और 4s/6s/8s duration वाले clips Import करें।"
            );
        }
        if (clipSummary.verifiedCount > animationPrompts.size()) {
            return StepOutcome.waitingUser(
                "Google Flow में अपेक्षित scenes से अधिक clips सेव हैं।",
                "CLIP_COUNT_MISMATCH",
                "Project के clip imports की जाँच करें।"
            );
        }
        if (clipSummary.verifiedCount == animationPrompts.size() && clipSummary.allValid) {
            return StepOutcome.completed(
                "सभी " + clipSummary.verifiedCount + "/" + animationPrompts.size()
                    + " Google Flow clips scene order, duration और SHA-256 के साथ verified हैं।"
            );
        }

        final int nextPromptIndex = clipSummary.verifiedCount;
        if (!driver.isAccessibilityRegistered() || !driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: Accessibility उपलब्ध नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow native app खोलें (न मिले तो Chrome में " + GOOGLE_FLOW_URL
                    + "), Scene " + (nextPromptIndex + 1)
                    + " की matching image upload करें और clip JARVIS में Import करें।"
            );
        }

        boolean launched = driver.launchUrl(GOOGLE_FLOW_URL, "google_flow");
        if (!launched) {
            return StepOutcome.waitingUser(
                "Google Flow app/website खोला नहीं जा सका।",
                "GOOGLE_FLOW_LAUNCH_FAILED",
                "Google Flow app खोलें; app उपलब्ध न हो तो Chrome में " + GOOGLE_FLOW_URL
                    + " खोलकर Scene " + (nextPromptIndex + 1) + " का clip बनाएं।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                "Google Flow app/Chrome समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "GOOGLE_FLOW_FOREGROUND_TIMEOUT",
                "Google Flow app में Login/CAPTCHA पूरा करें, फिर Scene "
                    + (nextPromptIndex + 1) + " का clip generate करके Import करें।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Google Flow app में Login/CAPTCHA पूरा करें, फिर Scene "
                    + (nextPromptIndex + 1) + " का clip generate करके Import करें।"
            );
        }

        String err = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!err.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow स्क्रीन पर त्रुटि दिखी: " + err,
                "GOOGLE_FLOW_ERROR_DETECTED",
                "त्रुटि ठीक करके Scene " + (nextPromptIndex + 1)
                    + " का clip बनाएं और JARVIS में Import करें।"
            );
        }

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        boolean promptEntered = false;
        if (inputField != null) {
            ActionOutcome typed = driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                animationPrompts.get(nextPromptIndex),
                "google_flow"
            );
            promptEntered = typed.ok;
        }

        String msg = promptEntered
            ? ("Google Flow में Scene " + (nextPromptIndex + 1) + "/" + animationPrompts.size()
                + " का Animation Prompt दर्ज हुआ। उसी Scene की image attach करें, "
                + "4s/6s/8s clip generate/download करें।")
            : ("Google Flow (" + fg.targetPackage + ") खुला है। Scene "
                + (nextPromptIndex + 1) + " की matching image और Animation Prompt इस्तेमाल करें।");

        return StepOutcome.waitingUser(
            msg,
            "CLIP_IMPORT_REQUIRED",
            "Scene " + (nextPromptIndex + 1) + " का clip डाउनलोड करके JARVIS में Import करें। "
                + "Import के बाद JARVIS अगला Scene अपने आप शुरू करेगा; यदि रुका दिखे तो Confirm Step दबाएँ। "
                + "सभी clips के बाद Step पूरा होगा।"
        );
    }

    private ClipVerificationSummary verifyPersistedClips(
        String projectId,
        JSONObject artifacts,
        List<String> animationPrompts
    ) {
        JSONArray clips = artifacts.optJSONArray("generatedClips");
        if (clips == null || clips.length() == 0) {
            return new ClipVerificationSummary(0, false, "");
        }
        if (clips.length() > animationPrompts.size()) {
            return new ClipVerificationSummary(
                0, false, "Imported clip count exceeds the Animation Prompt scene count."
            );
        }

        int verifiedCount = 0;
        for (int i = 0; i < clips.length(); i++) {
            JSONObject entry = clips.optJSONObject(i);
            if (entry == null) {
                return new ClipVerificationSummary(verifiedCount, false, "Invalid clip metadata.");
            }
            int storedSceneNumber = entry.optInt("sceneNumber", i + 1);
            if (storedSceneNumber != i + 1) {
                return new ClipVerificationSummary(
                    verifiedCount,
                    false,
                    "Clip #" + (i + 1) + " is marked as Scene " + storedSceneNumber
                        + "; clips must be imported in scene order."
                );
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

            int expectedDuration = parseExpectedDurationSeconds(animationPrompts.get(i));
            if (expectedDuration != 4 && expectedDuration != 6 && expectedDuration != 8) {
                return new ClipVerificationSummary(
                    verifiedCount, false,
                    "Animation Prompt #" + (i + 1) + " has no valid 4/6/8 second duration."
                );
            }
            long expectedDurationMs = expectedDuration * 1000L;
            if (Math.abs(check.durationMs - expectedDurationMs) > DURATION_TOLERANCE_MS) {
                return new ClipVerificationSummary(
                    verifiedCount, false,
                    "Clip #" + (i + 1) + " duration is " + check.durationMs
                        + "ms; expected about " + expectedDurationMs + "ms."
                );
            }
            verifiedCount++;
        }
        return new ClipVerificationSummary(verifiedCount, verifiedCount == clips.length(), "");
    }

    private static int parseExpectedDurationSeconds(String prompt) {
        if (prompt == null) return 0;
        Matcher matcher = Pattern.compile(
            "(?i)duration\\s*:\\s*(4|6|8)\\s*seconds?"
        ).matcher(prompt);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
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
