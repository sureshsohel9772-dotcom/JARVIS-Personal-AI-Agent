package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real Android step executor for the 9-step YouTube Production Workflow.
 * Integrates ProjectRepository, AccessibilityAutomationDriver, ChatGptStepAutomation,
 * MetaAiStepAutomation, GoogleFlowStepAutomation, VnEditorStepAutomation, and ArtifactVerifier.
 * Never fakes progress or marks any step COMPLETED without verified artifact/output checks.
 */
public class AndroidYouTubeStepExecutor implements StepExecutor {

    private final Context appContext;
    private final ProjectRepository projectRepository;
    private final AutomationDriver automationDriver;
    private final ArtifactVerifier artifactVerifier;
    private final ChatGptStepAutomation chatGptAutomation;
    private final MetaAiStepAutomation metaAiAutomation;
    private final GoogleFlowStepAutomation googleFlowAutomation;
    private final VnEditorStepAutomation vnEditorAutomation;

    public AndroidYouTubeStepExecutor(Context context, ProjectRepository projectRepository) {
        this(
            context,
            projectRepository,
            new AccessibilityAutomationDriver(context),
            new ArtifactVerifier(),
            null
        );
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        MediaPermissionHelper.MediaPermissionController permissionController
    ) {
        this(
            context,
            projectRepository,
            new AccessibilityAutomationDriver(context),
            new ArtifactVerifier(),
            permissionController
        );
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver automationDriver,
        ArtifactVerifier artifactVerifier
    ) {
        this(context, projectRepository, automationDriver, artifactVerifier, null);
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver automationDriver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionHelper.MediaPermissionController permissionController
    ) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        if (projectRepository == null) {
            throw new IllegalArgumentException("ProjectRepository is required.");
        }
        if (automationDriver == null) {
            throw new IllegalArgumentException("AutomationDriver is required.");
        }
        if (artifactVerifier == null) {
            throw new IllegalArgumentException("ArtifactVerifier is required.");
        }
        this.appContext = context.getApplicationContext();
        this.projectRepository = projectRepository;
        this.automationDriver = automationDriver;
        this.artifactVerifier = artifactVerifier;
        this.chatGptAutomation = new ChatGptStepAutomation(projectRepository, automationDriver);
        MediaPermissionHelper.MediaPermissionController resolvedPermController = permissionController != null
            ? permissionController
            : new MediaPermissionHelper.MediaPermissionController() {
                @Override
                public MediaPermissionHelper.PermissionStatus checkStatus() {
                    return MediaPermissionHelper.checkMediaPermission(appContext);
                }

                @Override
                public boolean requestPermission() {
                    return false;
                }
            };
        this.metaAiAutomation = new MetaAiStepAutomation(
            projectRepository,
            automationDriver,
            artifactVerifier,
            resolvedPermController,
            MediaStoreImageScanner.createAndroidScanner(appContext, 600L),
            new ImageArtifactImporter(appContext, projectRepository, artifactVerifier)
        );
        this.googleFlowAutomation = new GoogleFlowStepAutomation(
            appContext,
            projectRepository,
            automationDriver,
            artifactVerifier,
            resolvedPermController
        );
        this.vnEditorAutomation = new VnEditorStepAutomation(projectRepository, automationDriver);
    }

    public interface DiagnosticsSink {
        void onDiagnosticsUpdated(String projectId, TaskModels.LiveDiagnostics diagnostics);
    }

    private volatile DiagnosticsSink diagnosticsSink;

    public void setDiagnosticsSink(DiagnosticsSink sink) {
        this.diagnosticsSink = sink;
    }

    @Override
    public void cancelCurrentStep() {
        automationDriver.cancelPendingOperations();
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

        if (stepType.targetApp != null && !stepType.targetApp.isEmpty()) {
            automationDriver.beginSession(stepType.targetApp);
        } else {
            automationDriver.cancelPendingOperations();
        }

        DiagnosticsSink sink = this.diagnosticsSink;
        if (sink != null) {
            String expectedTarget = stepType.targetApp != null ? stepType.targetApp : "";
            boolean sameTargetDiagnostics = task.liveDiagnostics != null
                && !expectedTarget.isEmpty()
                && expectedTarget.equalsIgnoreCase(task.liveDiagnostics.expectedTargetApp);
            TaskModels.LiveDiagnostics initial = sameTargetDiagnostics
                ? task.liveDiagnostics.copy()
                : new TaskModels.LiveDiagnostics();
            initial.expectedTargetApp = expectedTarget;
            initial.resolvedTargetPackage = !expectedTarget.isEmpty()
                ? automationDriver.getVerifiedPackage(expectedTarget)
                : "";
            initial.actualForegroundApp = automationDriver.getObservedForegroundPackage();
            initial.currentAction = "RUNNING_" + stepType.name();
            initial.retryCount = Math.max(task.retryCount, step.attempts);
            initial.nextAction = stepType.displayName;
            initial.updatedAtMs = System.currentTimeMillis();
            sink.onDiagnosticsUpdated(task.projectId, initial);
        }

        StepOutcome outcome;
        switch (stepType) {
            case ORIGINAL_SCRIPT_LOAD:
                outcome = executeOriginalScriptLoad(task.projectId);
                break;
            case VOICE_OVER_VERIFY:
                outcome = executeVoiceOverVerify(task.projectId);
                break;
            case SCRIPT_SCENE_SEGMENTATION:
                outcome = executeSceneSegmentation(task.projectId);
                break;
            case CHATGPT_IMAGE_PROMPT_GENERATION:
                outcome = chatGptAutomation.execute(task.projectId, true);
                break;
            case CHATGPT_ANIMATION_PROMPT_GENERATION:
                outcome = chatGptAutomation.execute(task.projectId, false);
                break;
            case META_AI_IMAGE_GENERATION:
                outcome = metaAiAutomation.execute(
                    task.projectId,
                    Math.max(task.retryCount, step.attempts),
                    sink != null
                        ? diag -> sink.onDiagnosticsUpdated(task.projectId, diag)
                        : null
                );
                break;
            case GOOGLE_FLOW_VIDEO_GENERATION:
                outcome = googleFlowAutomation.execute(
                    task.projectId,
                    Math.max(task.retryCount, step.attempts),
                    sink != null
                        ? diag -> sink.onDiagnosticsUpdated(task.projectId, diag)
                        : null
                );
                break;
            case VN_EDITOR_HANDOFF:
                outcome = vnEditorAutomation.execute(task.projectId);
                break;
            case FINAL_OUTPUT_VERIFICATION:
                outcome = executeFinalOutputVerification(task.projectId);
                break;
            default:
                return StepOutcome.fatalError("Unhandled step: " + step.stepKey);
        }
        if (outcome != null && outcome.type == StepOutcome.Type.COMPLETED
            && stepType.targetApp != null && !stepType.targetApp.isEmpty()) {
            automationDriver.cancelPendingOperations();
        }
        return outcome;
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

        final String scriptSha = ProjectRepository.computeSha256Hex(
            loaded.project.originalScript.getBytes(StandardCharsets.UTF_8)
        );
        final JSONObject fresh = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            loaded.project,
            scenes
        );

        boolean updated = projectRepository.updateWorkflowArtifacts(projectId, existing -> {
            String previousScriptSha = existing.optString("originalScriptSha256", "");
            boolean scriptChanged = !previousScriptSha.isEmpty()
                && !previousScriptSha.equalsIgnoreCase(scriptSha);

            existing.put("projectId", fresh.optString("projectId", projectId));
            existing.put("title", fresh.optString("title", loaded.project.title));
            existing.put("voiceOverSha256", fresh.optString("voiceOverSha256", loaded.project.voiceOverSha256));
            existing.put("originalScriptSha256", scriptSha);
            existing.put("sceneCount", scenes.size());
            existing.put("scenes", fresh.optJSONArray("scenes"));
            existing.put("imagePromptTemplate", fresh.optString("imagePromptTemplate", ""));
            existing.put("animationPromptTemplate", fresh.optString("animationPromptTemplate", ""));

            if (scriptChanged) {
                existing.remove("chatgptImagePrompts");
                existing.remove("chatgptImagePromptsRaw");
                existing.remove("chatgptImagePromptsSha256");
                existing.put("chatgptImagePromptsVerified", false);

                existing.remove("chatgptAnimationPrompts");
                existing.remove("chatgptAnimationPromptsRaw");
                existing.remove("chatgptAnimationPromptsSha256");
                existing.put("chatgptAnimationPromptsVerified", false);

                existing.remove("generatedImages");
                existing.remove("generatedClips");
                existing.remove("vnEditingSequence");
                existing.remove("finalExportedVideo");
            }
        });

        if (!updated) {
            return StepOutcome.retryableError("Failed to save workflow scene artifacts.");
        }
        return StepOutcome.completed(
            "Script segmented into " + scenes.size() + " scenes without altering original script."
        );
    }

    private StepOutcome executeFinalOutputVerification(String projectId) {
        return verifyFinalOutput(projectRepository, artifactVerifier, projectId);
    }

    static StepOutcome verifyFinalOutput(
        ProjectRepository projectRepository,
        ArtifactVerifier artifactVerifier,
        String projectId
    ) {
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!audioCheck.verified) {
            return StepOutcome.waitingUser(
                "Final Verification चेतावनी: मूल Voice-over audio integrity जाँच विफल (" + audioCheck.detail + ")।",
                "VOICE_OVER_CHECKSUM_MISMATCH",
                "कृपया मूल audio और final MP4 video जांचें, फिर Confirm Step दबाएँ।"
            );
        }

        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        JSONObject finalVid = artifacts != null ? artifacts.optJSONObject("finalExportedVideo") : null;
        if (finalVid == null) {
            return StepOutcome.waitingUser(
                "Final Output Verification: अभी कोई exported MP4 फ़ाइल सत्यापित नहीं है।",
                "FINAL_MP4_MISSING",
                "VN Editor से 1080p MP4 export करने के बाद JARVIS में '🎬 Import Final MP4' दबाकर फ़ाइल चुनें ताकि duration, resolution, audio track और SHA-256 जांचा जा सके।"
            );
        }

        String path = finalVid.optString("relativePath", finalVid.optString("filePath", ""));
        String expectedSha = finalVid.optString("sha256", "");
        File resolved = projectRepository.resolveArtifactFile(projectId, path);
        ArtifactCheckResult videoCheck = artifactVerifier.verifyFinalMp4Output(resolved, expectedSha);
        if (!videoCheck.verified) {
            return StepOutcome.waitingUser(
                "Final MP4 Verification विफल: " + videoCheck.detail,
                "FINAL_MP4_VERIFICATION_FAILED",
                "कृपया valid audio track वाली 1080p MP4 फ़ाइल '🎬 Import Final MP4' से दोबारा चुनें।"
            );
        }

        projectRepository.updateWorkflowArtifacts(projectId, art -> {
            JSONObject updatedMeta = art.optJSONObject("finalExportedVideo");
            if (updatedMeta == null) {
                updatedMeta = new JSONObject();
            }
            updatedMeta.put("verified", true);
            updatedMeta.put("status", videoCheck.status);
            updatedMeta.put("sizeBytes", videoCheck.sizeBytes);
            updatedMeta.put("sha256", videoCheck.sha256);
            updatedMeta.put("width", videoCheck.width);
            updatedMeta.put("height", videoCheck.height);
            updatedMeta.put("durationMs", videoCheck.durationMs);
            updatedMeta.put("hasVideoTrack", videoCheck.hasVideoTrack);
            updatedMeta.put("hasAudioTrack", videoCheck.hasAudioTrack);
            updatedMeta.put("mimeType", videoCheck.mimeType);
            updatedMeta.put("verifiedAtMs", System.currentTimeMillis());
            art.put("finalExportedVideo", updatedMeta);
        });

        return StepOutcome.completed(
            String.format(
                Locale.US,
                "Final MP4 verified (%dx%d, %.1fs, audio=%s, sha256=%s) + original voice-over SHA-256 intact.",
                videoCheck.width,
                videoCheck.height,
                videoCheck.durationMs / 1000.0,
                videoCheck.hasAudioTrack ? "present" : "missing",
                shortSha(videoCheck.sha256)
            )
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

    private static String shortSha(String hex) {
        if (hex == null || hex.length() < 12) {
            return hex != null ? hex : "";
        }
        return hex.substring(0, 12) + "…";
    }
}
