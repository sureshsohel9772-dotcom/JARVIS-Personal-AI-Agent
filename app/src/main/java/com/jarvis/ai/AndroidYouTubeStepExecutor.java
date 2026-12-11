package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.ProjectRepository.YouTubeProject;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real Android step executor for the 9-step YouTube Production Workflow.
 * Integrates ProjectRepository and JarvisAccessibilityService without fake progress,
 * pausing cleanly in WAITING_USER when Accessibility, login/CAPTCHA, manual generation,
 * VN Editor export, or final verification requires user action.
 */
public class AndroidYouTubeStepExecutor implements StepExecutor {

    private static final long A11Y_TIMEOUT_MS = 4500L;

    private final Context appContext;
    private final ProjectRepository projectRepository;

    public AndroidYouTubeStepExecutor(Context context, ProjectRepository projectRepository) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        if (projectRepository == null) {
            throw new IllegalArgumentException("ProjectRepository is required.");
        }
        this.appContext = context.getApplicationContext();
        this.projectRepository = projectRepository;
    }

    @Override
    public StepOutcome execute(TaskRecord task, TaskStepRecord step) {
        if (task == null || step == null) {
            return StepOutcome.fatalError("Missing task or step metadata.");
        }
        ProductionStepType stepType;
        try {
            stepType = ProductionStepType.valueOf(step.stepKey);
        } catch (IllegalArgumentException e) {
            return StepOutcome.fatalError("Unknown workflow step: " + step.stepKey);
        }

        switch (stepType) {
            case ORIGINAL_SCRIPT_LOAD:
                return executeOriginalScriptLoad(task.projectId);
            case VOICE_OVER_VERIFY:
                return executeVoiceOverVerify(task.projectId);
            case SCRIPT_SCENE_SEGMENTATION:
                return executeSceneSegmentation(task.projectId);
            case CHATGPT_IMAGE_PROMPT_GENERATION:
                return executeChatGptPromptStep(task.projectId, true);
            case CHATGPT_ANIMATION_PROMPT_GENERATION:
                return executeChatGptPromptStep(task.projectId, false);
            case META_AI_IMAGE_GENERATION:
                return executeExternalGenerationGate(
                    "meta_ai",
                    "Meta AI Image Generation",
                    "Meta AI में scene prompts से 16:9 images generate और download करें, फिर Confirm Step दबाएँ।"
                );
            case GOOGLE_FLOW_VIDEO_GENERATION:
                return executeExternalGenerationGate(
                    "google_flow",
                    "Google Flow Video Generation",
                    "Google Flow में images से 4s/6s/8s video clips generate और download करें, फिर Confirm Step दबाएँ।"
                );
            case VN_EDITOR_HANDOFF:
                return executeVnEditorHandoff(task.projectId);
            case FINAL_OUTPUT_VERIFICATION:
                return executeFinalOutputVerification(task.projectId);
            default:
                return StepOutcome.fatalError("Unhandled step: " + step.stepKey);
        }
    }

    private StepOutcome executeOriginalScriptLoad(String projectId) {
        ProjectResult res = projectRepository.loadProject(projectId);
        if (!res.ok || res.project == null) {
            return StepOutcome.waitingUser(
                "Original Hindi Script अभी Repository में सेव नहीं है।",
                "PROJECT_SCRIPT_MISSING",
                "YouTube Video Project में अपनी Hindi Script डालकर Save Project दबाएँ, फिर Confirm Step करें।"
            );
        }
        if (res.project.originalScript == null || res.project.originalScript.trim().isEmpty()) {
            return StepOutcome.waitingUser(
                "Saved project में Original Hindi Script खाली है।",
                "PROJECT_SCRIPT_EMPTY",
                "Original Hindi Script भरें और Save Project करके Confirm Step दबाएँ।"
            );
        }
        return StepOutcome.completed(
            "Original Hindi script loaded (" + res.project.originalScript.length() + " chars)."
        );
    }

    private StepOutcome executeVoiceOverVerify(String projectId) {
        AudioVerificationResult check = projectRepository.verifyProjectAudio(projectId);
        if (!check.verified) {
            String reason = "SHA256_MISMATCH".equals(check.status)
                ? "VOICE_OVER_CHECKSUM_MISMATCH"
                : "VOICE_OVER_UNVERIFIED";
            return StepOutcome.waitingUser(
                "Voice-over audio सत्यापित नहीं हो पाया: " + check.detail,
                reason,
                "मूल Voice-over Audio चुनकर Save Project करें और फिर Confirm Step दबाएँ।"
            );
        }
        return StepOutcome.completed(
            "Voice-over SHA-256 verified (" + check.sizeBytes + " bytes, sha256="
                + shortSha(check.actualSha256) + ")."
        );
    }

    private StepOutcome executeSceneSegmentation(String projectId) {
        ProjectResult loaded = projectRepository.loadProject(projectId);
        if (!loaded.ok || loaded.project == null) {
            return StepOutcome.retryableError("Could not reload saved project for segmentation.");
        }
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
            loaded.project.originalScript
        );
        if (scenes.isEmpty()) {
            return StepOutcome.waitingUser(
                "Script से कोई valid scene segment नहीं बन सका।",
                "EMPTY_SCENE_SEGMENTS",
                "कम से कम एक पंक्ति की Hindi Script सेव करें और Confirm Step दबाएँ।"
            );
        }
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            loaded.project,
            scenes
        );
        if (!projectRepository.saveWorkflowArtifacts(projectId, artifacts)) {
            return StepOutcome.retryableError("Failed to save workflow scene artifacts.");
        }
        return StepOutcome.completed(
            "Script segmented into " + scenes.size() + " scenes without altering original script."
        );
    }

    private StepOutcome executeChatGptPromptStep(String projectId, boolean imagePrompts) {
        String stepLabel = imagePrompts
            ? "ChatGPT Image Prompt Generation"
            : "ChatGPT Animation Prompt Generation";
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        String promptText = "";
        if (artifacts != null) {
            promptText = artifacts.optString(
                imagePrompts ? "imagePromptTemplate" : "animationPromptTemplate",
                ""
            );
        }
        if (promptText.isEmpty()) {
            ProjectResult loaded = projectRepository.loadProject(projectId);
            if (loaded.ok && loaded.project != null) {
                List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
                    loaded.project.originalScript
                );
                promptText = imagePrompts
                    ? YouTubeWorkflowPlanner.buildChatGptImagePrompt(loaded.project.title, scenes)
                    : YouTubeWorkflowPlanner.buildChatGptAnimationPrompt(loaded.project.title, scenes);
            }
        }

        if (!JarvisBridge.isAccessibilityServiceRegistered(appContext)) {
            return StepOutcome.waitingUser(
                stepLabel + ": Accessibility Service इस diagnostic/unregistered build में सक्रिय नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "ChatGPT खोलें, तैयार prompt उपयोग करें और पूरा होने पर Confirm Step दबाएँ।"
            );
        }

        JarvisAccessibilityService.ServiceSnapshot status =
            JarvisAccessibilityService.getStatusSnapshot(appContext);
        if (!status.connected || status.interrupted) {
            return StepOutcome.waitingUser(
                stepLabel + ": Accessibility Service अभी connected नहीं है।",
                "ACCESSIBILITY_DISCONNECTED",
                "Android Accessibility Settings में JARVIS को चालू करें या ChatGPT में prompt पूरा करके Confirm Step दबाएँ।"
            );
        }

        JarvisAccessibilityService.ActionResult inspect = inspectBlocking("chatgpt");
        if (inspect == null || !inspect.ok) {
            return StepOutcome.waitingUser(
                stepLabel + ": ChatGPT स्क्रीन foreground में नहीं मिली ("
                    + (inspect != null ? inspect.detail : "timeout") + ")।",
                "TARGET_APP_NOT_IN_FOREGROUND",
                "ChatGPT ऐप खोलें (com.openai.chatgpt), prompt दर्ज करें और पूरा होने पर Confirm Step दबाएँ।"
            );
        }

        if (containsLoginOrCaptchaIndicator(inspect.elements)) {
            return StepOutcome.waitingUser(
                stepLabel + ": स्क्रीन पर Login / CAPTCHA / Human verification दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "ChatGPT में स्वयं Login या CAPTCHA पूरा करें, फिर Confirm Step दबाएँ।"
            );
        }

        String promptSendStatus = "ChatGPT foreground verified.";
        String editableHint = findEditableHintOrClass(inspect.elements);
        if (!editableHint.isEmpty() && !promptText.isEmpty()) {
            JarvisAccessibilityService.ActionResult inputRes = setTextBlocking(
                findEditableViewId(inspect.elements),
                editableHint,
                promptText,
                "chatgpt"
            );
            if (inputRes != null && inputRes.ok) {
                promptSendStatus = "Prompt ChatGPT input फ़ील्ड में भरा गया और verify हुआ।";
            } else {
                promptSendStatus = "ChatGPT स्क्रीन तैयार है, लेकिन input फ़ील्ड में manual paste आवश्यक हो सकता है।";
            }
        }

        return StepOutcome.waitingUser(
            promptSendStatus + " सभी prompts की पुष्टि के बिना चरण पूर्ण नहीं माना जाएगा।",
            "USER_CONFIRMATION_REQUIRED",
            imagePrompts
                ? "ChatGPT में Image Prompts generate/review करें और पूरा होने पर Confirm Step दबाएँ।"
                : "ChatGPT में Animation Prompts generate/review करें और पूरा होने पर Confirm Step दबाएँ।"
        );
    }

    private StepOutcome executeExternalGenerationGate(
        String targetAlias,
        String stepLabel,
        String actionHint
    ) {
        if (!JarvisBridge.isAccessibilityServiceRegistered(appContext)
            || !JarvisAccessibilityService.getStatusSnapshot(appContext).connected) {
            return StepOutcome.waitingUser(
                stepLabel + ": Accessibility automation उपलब्ध नहीं है; user handoff प्रतीक्षारत है।",
                "ACCESSIBILITY_UNAVAILABLE",
                actionHint
            );
        }

        JarvisAccessibilityService.ActionResult inspect = inspectBlocking(targetAlias);
        if (inspect != null && inspect.ok && containsLoginOrCaptchaIndicator(inspect.elements)) {
            return StepOutcome.waitingUser(
                stepLabel + ": Login / CAPTCHA सत्यापन आवश्यक है।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "ब्राउज़र/ऐप में Login या CAPTCHA पूरा करें, कार्य समाप्त कर Confirm Step दबाएँ।"
            );
        }

        String pkgDetail = (inspect != null && inspect.ok)
            ? ("Active foreground: " + inspect.targetPackage + ". ")
            : "";

        return StepOutcome.waitingUser(
            pkgDetail + stepLabel + " को बिना user confirmation पूर्ण नहीं माना जाएगा।",
            "USER_CONFIRMATION_REQUIRED",
            actionHint
        );
    }

    private StepOutcome executeVnEditorHandoff(String projectId) {
        String verifiedVn = JarvisAccessibilityService.getVerifiedTargetPackage(appContext, "vn_editor");
        ProjectResult loaded = projectRepository.loadProject(projectId);
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);

        StringBuilder summary = new StringBuilder("VN Editor Handoff तैयार है: ");
        summary.append(audioCheck.verified
            ? ("Original Voice-over verified (" + loaded.project.voiceOverFileName + "). ")
            : "Voice-over अभी missing/unverified है! ");
        if (verifiedVn.isEmpty()) {
            summary.append("VN Editor का real package ID अभी device पर verify नहीं है।");
        } else {
            summary.append("Verified VN package: ").append(verifiedVn).append('.');
        }

        return StepOutcome.waitingUser(
            summary.toString(),
            verifiedVn.isEmpty() ? "VN_MANUAL_EXPORT_REQUIRED" : "USER_CONFIRMATION_REQUIRED",
            "VN Editor में video clips, original Hindi voice-over, subtitles और 1080p MP4 export पूरा करके Confirm Step दबाएँ।"
        );
    }

    private StepOutcome executeFinalOutputVerification(String projectId) {
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!audioCheck.verified) {
            return StepOutcome.waitingUser(
                "Final Verification चेतावनी: मूल Voice-over audio integrity जाँच विफल (" + audioCheck.detail + ")।",
                "VOICE_OVER_CHECKSUM_MISMATCH",
                "कृपया मूल audio और final MP4 video जांचें, फिर Confirm Step दबाएँ।"
            );
        }
        return StepOutcome.waitingUser(
            "Original script और voice-over सुरक्षित हैं (SHA-256 verified)। अब अंतिम 1080p MP4 आउटपुट की समीक्षा आवश्यक है।",
            "FINAL_VIDEO_REVIEW_REQUIRED",
            "अंतिम exported video चलाकर voice sync और quality जांचें, फिर Confirm Step दबाएँ।"
        );
    }

    /**
     * Checks inspected non-sensitive UI element previews for login, CAPTCHA, or human-check prompts.
     */
    public static boolean containsLoginOrCaptchaIndicator(JSONArray elements) {
        if (elements == null || elements.length() == 0) {
            return false;
        }
        for (int i = 0; i < elements.length(); i++) {
            JSONObject obj = elements.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            String combined = (
                obj.optString("text", "") + " "
                    + obj.optString("contentDesc", "") + " "
                    + obj.optString("viewId", "")
            ).toLowerCase(Locale.ROOT);
            if (combined.contains("captcha")
                || combined.contains("verify you are human")
                || combined.contains("human verification")
                || combined.contains("cloudflare")
                || combined.contains("sign in")
                || combined.contains("log in")
                || combined.contains("two-factor")
                || combined.contains("2-step verification")) {
                return true;
            }
        }
        return false;
    }

    private JarvisAccessibilityService.ActionResult inspectBlocking(String targetAlias) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.inspectVisibleElements(appContext, targetAlias, res -> {
            ref.set(res);
            latch.countDown();
        });
        try {
            latch.await(A11Y_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ref.get();
    }

    private JarvisAccessibilityService.ActionResult setTextBlocking(
        String viewId,
        String descOrText,
        String inputText,
        String targetAlias
    ) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.setText(
            appContext,
            viewId,
            descOrText,
            descOrText,
            inputText,
            targetAlias,
            res -> {
                ref.set(res);
                latch.countDown();
            }
        );
        try {
            latch.await(A11Y_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ref.get();
    }

    private static String findEditableViewId(JSONArray elements) {
        if (elements == null) {
            return "";
        }
        for (int i = 0; i < elements.length(); i++) {
            JSONObject obj = elements.optJSONObject(i);
            if (obj != null && obj.optBoolean("editable", false)) {
                String viewId = obj.optString("viewId", "").trim();
                if (!viewId.isEmpty()) {
                    return viewId;
                }
            }
        }
        return "";
    }

    private static String findEditableHintOrClass(JSONArray elements) {
        if (elements == null) {
            return "";
        }
        for (int i = 0; i < elements.length(); i++) {
            JSONObject obj = elements.optJSONObject(i);
            if (obj != null && obj.optBoolean("editable", false)) {
                String contentDesc = obj.optString("contentDesc", "").trim();
                if (!contentDesc.isEmpty()) {
                    return contentDesc;
                }
                String text = obj.optString("text", "").trim();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String shortSha(String hex) {
        if (hex == null || hex.length() < 12) {
            return hex != null ? hex : "";
        }
        return hex.substring(0, 12) + "…";
    }
}
