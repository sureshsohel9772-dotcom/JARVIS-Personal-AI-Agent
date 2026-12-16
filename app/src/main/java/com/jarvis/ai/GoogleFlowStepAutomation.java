package com.jarvis.ai;

import android.content.Context;
import android.net.Uri;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.GoogleFlowSceneModels.SceneState;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 7 Google Flow automation handler:
 * - Independent per-scene tracking (PENDING -> VALIDATING_IMAGE -> PREPARING_FLOW ->
 *   SELECTING_IMAGE -> ENTERING_PROMPT -> GENERATING -> WAITING_FOR_COMPLETION ->
 *   DOWNLOADING -> VERIFYING_VIDEO -> COMPLETED / FAILED / SKIPPED).
 * - Preserves original verified project images; publishes picker copies under Pictures/JARVIS.
 * - Strictly excludes Google Flow duration controls (4/6/8s); never changes or rejects duration.
 * - Resumes active Flow sub-stages (GENERATION_STARTED -> VIDEO_LIBRARY_OPEN ->
 *   VIDEO_DETAIL_OPEN -> VIDEO_MENU_OPEN -> DOWNLOAD_DIALOG_OPEN -> DOWNLOAD_STARTED)
 *   before composer navigation, and auto-progresses end-to-end when production clip import
 *   is enabled without double-clicking Generate.
 */
public class GoogleFlowStepAutomation {

    public static final String GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long TRANSITION_TIMEOUT_MS = 5000L;
    private static final long GENERATION_WAIT_MS = 180000L;
    private static final long DOWNLOAD_WAIT_MS = 120000L;
    private static final long POLL_INTERVAL_MS = 700L;

    public interface ImageHandoffBridge {
        Uri publishSceneImage(File source, int sceneNumber) throws IOException;
    }

    public interface ClipImportBridge {
        MediaStoreVideoScanner.Baseline captureDownloadBaseline();

        GoogleFlowClipImportService.ImportResult waitAndImport(
            String projectId,
            int sceneNumber,
            MediaStoreVideoScanner.Baseline baseline,
            long timeoutMs
        );
    }

    private interface ScreenCondition {
        boolean matches(List<UiElementInfo> elements);
    }

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final MediaPermissionController permissionController;
    private final ImageHandoffBridge imageHandoff;
    private final ClipImportBridge clipImportService;
    private final long foregroundTimeoutMs;
    private final long generationWaitMs;
    private final long downloadWaitMs;
    private final long pollIntervalMs;
    private final boolean autoProgressAfterGenerate;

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
        this(
            projectRepository,
            driver,
            artifactVerifier,
            defaultGrantedController(),
            null,
            null,
            foregroundTimeoutMs,
            GENERATION_WAIT_MS,
            DOWNLOAD_WAIT_MS,
            200L,
            false
        );
    }

    /** Production constructor: prepares verified scene image and auto-imports downloaded clips. */
    public GoogleFlowStepAutomation(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        this(context, projectRepository, driver, artifactVerifier, null);
    }

    /** Production constructor with explicit permission controller. */
    public GoogleFlowStepAutomation(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController
    ) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        final Context appCtx = context.getApplicationContext();
        final GoogleFlowImageHandoff realHandoff = new GoogleFlowImageHandoff(appCtx);
        final GoogleFlowClipImportService realClipImport =
            new GoogleFlowClipImportService(appCtx, projectRepository);

        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.permissionController = permissionController != null
            ? permissionController
            : defaultAndroidController(appCtx);
        this.imageHandoff = realHandoff::publishSceneImage;
        this.clipImportService = new ClipImportBridge() {
            @Override
            public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
                return realClipImport.captureDownloadBaseline();
            }

            @Override
            public GoogleFlowClipImportService.ImportResult waitAndImport(
                String projectId,
                int sceneNumber,
                MediaStoreVideoScanner.Baseline baseline,
                long timeoutMs
            ) {
                return realClipImport.waitAndImport(projectId, sceneNumber, baseline, timeoutMs);
            }
        };
        this.foregroundTimeoutMs = FOREGROUND_TIMEOUT_MS;
        this.generationWaitMs = GENERATION_WAIT_MS;
        this.downloadWaitMs = DOWNLOAD_WAIT_MS;
        this.pollIntervalMs = POLL_INTERVAL_MS;
        this.autoProgressAfterGenerate = true;
    }

    /** Full testable constructor supporting mock image handoff, clip import, and multi-scene loop. */
    public GoogleFlowStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController,
        ImageHandoffBridge imageHandoff,
        ClipImportBridge clipImportService,
        long foregroundTimeoutMs,
        long generationWaitMs,
        long downloadWaitMs,
        long pollIntervalMs,
        boolean autoProgressAfterGenerate
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.permissionController = permissionController != null
            ? permissionController
            : defaultGrantedController();
        this.imageHandoff = imageHandoff;
        this.clipImportService = clipImportService;
        this.foregroundTimeoutMs = Math.max(50L, foregroundTimeoutMs);
        this.generationWaitMs = Math.max(50L, generationWaitMs);
        this.downloadWaitMs = Math.max(50L, downloadWaitMs);
        this.pollIntervalMs = Math.max(10L, pollIntervalMs);
        this.autoProgressAfterGenerate = autoProgressAfterGenerate;
    }

    public StepOutcome execute(String projectId) {
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                return StepOutcome.waitingUser(
                    "Google Flow automation interrupted safely.",
                    "TASK_INTERRUPTED",
                    "Resume करने पर JARVIS वर्तमान Scene की saved state से जारी करेगा।"
                );
            }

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
                    "Google Flow Video Generation: verified Animation Prompts उपलब्ध नहीं हैं।",
                    "MISSING_ANIMATION_PROMPTS",
                    "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।"
                );
            }
            if (!artifacts.optBoolean("chatgptAnimationPromptsVerified", false)) {
                return StepOutcome.waitingUser(
                    "Google Flow Video Generation: सभी scene-specific Animation Prompts verify नहीं हुए हैं।",
                    "ANIMATION_PROMPTS_INCOMPLETE",
                    "पहले ChatGPT Step 5 के सभी scenes पूरे करें।"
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
                logDiag(projectId, 0, "", SceneState.FAILED, null, "verify_clips", "failed", clipSummary.failureDetail);
                return StepOutcome.waitingUser(
                    "Google Flow Clip Verification विफल: " + clipSummary.failureDetail,
                    "CLIP_ARTIFACT_VERIFICATION_FAILED",
                    "गलत/अधूरे clips हटाकर सही Scene order में valid video files Import करें।"
                );
            }
            if (clipSummary.verifiedCount > animationPrompts.size()) {
                return StepOutcome.waitingUser(
                    "Google Flow में अपेक्षित scenes से अधिक clips सेव हैं।",
                    "CLIP_COUNT_MISMATCH",
                    "Project के clip imports की जाँच करें।"
                );
            }

            // Reconcile per-scene queue and determine next unprocessed scene (1-based)
            final List<JSONObject> reconciled = GoogleFlowSceneModels.reconcileScenes(
                artifacts, animationPrompts, images, artifacts.optJSONArray("generatedClips")
            );
            projectRepository.updateWorkflowArtifacts(projectId, data -> {
                JSONArray arr = new JSONArray();
                for (JSONObject r : reconciled) arr.put(r);
                data.put("googleFlowScenes", arr);
            });

            int nextSceneIndex = findNextPendingSceneIndex(reconciled, animationPrompts.size(), clipSummary);
            if (nextSceneIndex < 0) {
                int skippedCount = countSkippedScenes(reconciled);
                String summary = skippedCount > 0
                    ? ("Google Flow clips verified (" + clipSummary.verifiedCount + "/"
                        + animationPrompts.size() + ", skipped=" + skippedCount + ").")
                    : ("सभी " + clipSummary.verifiedCount + "/" + animationPrompts.size()
                        + " Google Flow clips scene order और SHA-256 के साथ verified हैं।");
                return StepOutcome.completed(summary);
            }

            final int sceneNumber = nextSceneIndex + 1;
            if (clipSummary.verifiedSceneNumbers.contains(sceneNumber)) {
                // Already verified on disk; never duplicate download or re-submit Generate.
                GoogleFlowSceneModels.updateSceneState(
                    projectRepository, projectId, sceneNumber, SceneState.COMPLETED, "", "", null, null
                );
                continue;
            }

            StepOutcome singleSceneOutcome = executeSingleScene(
                projectId, artifacts, animationPrompts, images, nextSceneIndex
            );
            if (singleSceneOutcome == null) {
                // Scene completed and saved verified clip -> continue automatically to next scene!
                continue;
            }
            return singleSceneOutcome;
        }
    }

    /**
     * Executes or resumes one scene. Returns null when the scene just completed and verified its
     * clip (signaling execute() to automatically advance to the next scene), or returns a
     * StepOutcome when execution must pause/retry/wait.
     */
    private StepOutcome executeSingleScene(
        String projectId,
        JSONObject artifacts,
        List<String> animationPrompts,
        JSONArray images,
        int sceneIndex
    ) {
        final int sceneNumber = sceneIndex + 1;
        final String flowStage = artifacts.optString("googleFlowStage", "");
        final int stagedScene = artifacts.optInt("googleFlowStageScene", 0);

        // 1. Validate source image & prompt integrity first (do not launch Flow with bad inputs)
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.VALIDATING_IMAGE, null, null, null, null
        );
        String imageFailure = verifySceneImage(projectId, images, sceneIndex);
        if (!imageFailure.isEmpty()) {
            return failOrWaitScene(
                projectId,
                sceneNumber,
                SceneState.WAITING_USER,
                "",
                "SCENE_IMAGE_NOT_VERIFIED",
                "Google Flow: Scene " + sceneNumber + " की matching Meta AI image verify नहीं हुई: " + imageFailure,
                "Meta AI से इसी Scene की image JARVIS Project में दोबारा Import करें। गलत Scene की image Flow में attach नहीं होगी।"
            );
        }

        // 2. If DOWNLOAD_STARTED is already active for this scene, try MediaStore video import
        // BEFORE requiring Flow foreground so an in-progress system download succeeds even if another window opened.
        if ("DOWNLOAD_STARTED".equals(flowStage) && stagedScene == sceneNumber) {
            return handleDownloadStartedStage(projectId, artifacts, sceneNumber);
        }

        // 3. Check required permissions (Images for handoff + Video for MediaStore download scan)
        if (imageHandoff != null || clipImportService != null) {
            PermissionStatus permStatus = permissionController.checkStatus();
            boolean videoPermOk = permissionController.hasWorkflowVideoPermission();
            if (permStatus == PermissionStatus.DENIED || !videoPermOk) {
                boolean requested = permissionController.requestPermission();
                return failOrWaitScene(
                    projectId,
                    sceneNumber,
                    SceneState.WAITING_USER,
                    "",
                    "MEDIA_PERMISSION_REQUIRED",
                    "Google Flow auto-handoff/download के लिए Photos और Videos अनुमति आवश्यक है"
                        + (requested ? " (अनुमति संवाद खोला गया है)।" : "।"),
                    "कृपया Photos व Videos अनुमति 'Allow all' दें, फिर JARVIS में Resume दबाएँ।"
                );
            }
        }

        // 4. Verify Accessibility readiness BEFORE touching UI
        if (!driver.isAccessibilityRegistered()) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow Video Generation: Accessibility इस build में उपलब्ध नहीं है।",
                "Accessibility build पर JARVIS Accessibility Service enable करें।"
            );
        }
        if (!driver.isAccessibilityConnected()) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow Video Generation: Accessibility Service चालू/connected नहीं है।",
                "Android Settings > Accessibility में JARVIS Service चालू करें, फिर Resume दबाएँ।"
            );
        }

        // 5. Determine whether this scene is resuming an active post-Generate stage OR starting fresh
        boolean hasActiveStageForScene = stagedScene == sceneNumber && isKnownPostGenerateStage(flowStage);
        // Single-click protection: if Generate was already clicked for this scene without clearing,
        // promote into GENERATION_STARTED rather than re-submitting Generate.
        long clickedAtMs = getSceneGenerationClickedAt(artifacts, sceneNumber);
        if (!hasActiveStageForScene && clickedAtMs > 0L) {
            persistFlowStage(projectId, "GENERATION_STARTED", sceneNumber);
            hasActiveStageForScene = true;
            artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        }

        // Publish picker image only when starting fresh (before selecting image)
        if (!hasActiveStageForScene && imageHandoff != null) {
            try {
                JSONObject imageEntry = images.optJSONObject(sceneIndex);
                String imagePath = imageEntry.optString("relativePath",
                    imageEntry.optString("filePath", ""));
                File verifiedImage = projectRepository.resolveArtifactFile(projectId, imagePath);
                Uri pickerUri = imageHandoff.publishSceneImage(verifiedImage, sceneNumber);
                final String pickerUriString = pickerUri != null ? pickerUri.toString() : "";
                boolean recorded = projectRepository.updateWorkflowArtifacts(projectId, data -> {
                    data.put("googleFlowPickerImageScene", sceneNumber);
                    data.put("googleFlowPickerImageUri", pickerUriString);
                    data.put("googleFlowPickerImageName",
                        String.format(Locale.US, "JARVIS_Flow_Scene_%04d", sceneNumber));
                });
                if (!recorded) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.FAILED, "",
                        "FLOW_IMAGE_HANDOFF_METADATA_FAILED",
                        "Scene image Flow picker के लिए तैयार हुई, लेकिन handoff metadata save नहीं हुआ।",
                        "Project metadata ठीक करके फिर Retry/Resume करें।"
                    );
                }
                JSONObject refreshed = projectRepository.loadWorkflowArtifacts(projectId);
                if (refreshed != null) {
                    artifacts = refreshed;
                }
            } catch (IOException | SecurityException e) {
                return failOrWaitScene(
                    projectId, sceneNumber, SceneState.WAITING_USER, "",
                    "FLOW_IMAGE_HANDOFF_FAILED",
                    "Scene " + sceneNumber + " की verified image Flow picker में publish नहीं हो सकी (" + e.getMessage() + ")।",
                    "Android Photos/Media permission जाँचें और फिर Resume करें।"
                );
            }
        }

        // 6. Launch Google Flow native app & verify foreground package strictly
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber,
            hasActiveStageForScene ? SceneState.WAITING_FOR_COMPLETION : SceneState.PREPARING_FLOW,
            null, null, null, null
        );
        boolean launched = driver.launchApp("google_flow");
        if (!launched) {
            String verifiedPkg = driver.getVerifiedPackage("google_flow");
            String code = (verifiedPkg == null || verifiedPkg.trim().isEmpty())
                ? "GOOGLE_FLOW_NOT_INSTALLED"
                : "GOOGLE_FLOW_LAUNCH_FAILED";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                code,
                "Google Flow native app (" + JarvisAccessibilityService.PKG_GOOGLE_FLOW + ") खोला नहीं जा सका।",
                "सुनिश्चित करें कि Google Flow native app इंस्टॉल है (Chrome fallback नहीं होगा), फिर Resume करें।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!fg.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "GOOGLE_FLOW_FOREGROUND_TIMEOUT",
                "Google Flow native app समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "Google Flow app खोलें और Resume दबाएँ।"
            );
        }

        // Strict native Flow guard (Chrome & all other apps rejected)
        if (!JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "GOOGLE_FLOW_NATIVE_APP_REQUIRED",
                "Google Flow का native app foreground में verify नहीं हुआ (" + fg.targetPackage + ")।",
                "केवल Google Flow native app खोलें। Chrome/browser में कोई कार्रवाई नहीं होगी।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                "Google Flow app में Login/CAPTCHA पूरा करें, फिर Resume दबाएँ।"
            );
        }

        String transientNetErr = UiCheckHelper.detectTransientNetworkError(fg.elements);
        if (!transientNetErr.isEmpty()) {
            logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.FAILED, fg.elements,
                "network_check", "retryable_error", transientNetErr);
            GoogleFlowSceneModels.updateSceneState(
                projectRepository, projectId, sceneNumber, SceneState.FAILED,
                "FLOW_NETWORK_ERROR", transientNetErr, null, null
            );
            return StepOutcome.retryableError(
                "Google Flow temporary network error (Scene " + sceneNumber + "): " + transientNetErr
            );
        }

        String err = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!err.isEmpty()) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                "GOOGLE_FLOW_ERROR_DETECTED",
                "Google Flow स्क्रीन पर त्रुटि दिखी: " + err,
                "Flow में त्रुटि जांचें और 'Retry Failed Scene' या Resume दबाएँ।"
            );
        }

        // 7. Handle active post-Generate stage BEFORE composer navigation!
        if (hasActiveStageForScene) {
            return runStagePipeline(projectId, artifacts, sceneNumber, animationPrompts.size(), fg);
        }

        // 8. Navigate Flow Home -> Project -> Video composer (with bounded transition waits)
        ActionOutcome composerOutcome = navigateToVideoComposer(projectId, sceneNumber, fg);
        if (!composerOutcome.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, composerOutcome.targetPackage,
                composerOutcome.code,
                composerOutcome.detail,
                "Flow में Create > Video composer खोलें, फिर Resume दबाएँ।"
            );
        }
        fg = composerOutcome;

        // 9. Select the exact verified scene image via Flow's media picker (when imageHandoff != null)
        if (imageHandoff != null) {
            GoogleFlowSceneModels.updateSceneState(
                projectRepository, projectId, sceneNumber, SceneState.SELECTING_IMAGE, null, null, null, null
            );
            StepOutcome imageAttachOutcome = selectExactSceneImageInPicker(projectId, artifacts, sceneNumber, fg);
            if (imageAttachOutcome != null) {
                return imageAttachOutcome;
            }
            fg = driver.inspectScreen("google_flow");
            if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                return failOrWaitScene(
                    projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                    "FLOW_POST_PICKER_SCREEN_UNVERIFIED",
                    "Image select होने के बाद Flow screen verify नहीं हुई।",
                    "Flow Video Generation screen पर लौटें और Resume करें।"
                );
            }
        }

        // 10. Enter scene-specific animation prompt (never altering duration settings)
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.ENTERING_PROMPT, null, null, null, null
        );
        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        if (inputField == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_VIDEO_COMPOSER_NOT_FOUND",
                "Scene " + sceneNumber + " के लिए Flow prompt field नहीं मिला।",
                "Video composer खोलकर Resume करें।"
            );
        }

        // When image handoff ran, verify attached image indicator before entering prompt / clicking Generate.
        if (imageHandoff != null && !hasComposerAttachedImageAfterPicker(fg.elements, inputField)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                "Scene " + sceneNumber + " की image Flow composer में attached confirm नहीं हुई।",
                "सुनिश्चित करें कि सही Scene " + sceneNumber + " image attach है, फिर Resume करें।"
            );
        }

        String animationPrompt = animationPrompts.get(sceneIndex);
        ActionOutcome typed = driver.setText(
            inputField.viewId,
            inputField.contentDesc,
            UiCheckHelper.resolveInputSelectorText(inputField),
            animationPrompt,
            "google_flow"
        );
        if (!typed.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_PROMPT_ENTRY_FAILED",
                "Google Flow में Scene " + sceneNumber + " का Animation Prompt दर्ज नहीं हो सका (" + typed.detail + ")।",
                "Prompt field की पहचान जाँचें; JARVIS Generate दबाए बिना रुकेगा।"
            );
        }

        // Re-inspect after setText to confirm Generate button is enabled (and NOT a duration selector)
        ActionOutcome postType = waitForScreenMatching(
            "google_flow",
            els -> findGenerateButton(els) != null,
            Math.min(foregroundTimeoutMs, 2500L)
        );
        if (postType.ok) {
            fg = postType;
        }
        UiElementInfo generateButton = findGenerateButton(fg.elements);
        if (generateButton == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_GENERATE_BUTTON_NOT_FOUND",
                "Scene " + sceneNumber + " का prompt दर्ज है, लेकिन unique enabled Generate button नहीं मिला।",
                "Flow की Video Generation screen पर Generate button उपलब्ध होने पर Resume करें।"
            );
        }

        // 11. Single-click Generate guard: verify not already clicked, persist state, click ONCE
        final long clickTimestamp = System.currentTimeMillis();
        boolean stageSaved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", "GENERATION_STARTED");
            data.put("googleFlowStageScene", sceneNumber);
            data.put("googleFlowGenerationRequestedAtMs", clickTimestamp);
        });
        if (!stageSaved) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                "FLOW_GENERATION_STATE_SAVE_FAILED",
                "Generate state पहले save नहीं हो सकी; double-submit से बचने के लिए Generate नहीं दबाया गया।",
                "Project metadata जांचें और Retry/Resume करें।"
            );
        }
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.GENERATING, "", "", clickTimestamp, null
        );

        ActionOutcome generate = driver.click(
            generateButton.viewId,
            generateButton.contentDesc,
            generateButton.text,
            "google_flow"
        );
        if (!generate.ok) {
            // Roll back generation click marker because Generate click itself failed cleanly
            projectRepository.updateWorkflowArtifacts(projectId, data -> {
                if (data.optInt("googleFlowStageScene", 0) == sceneNumber) {
                    data.remove("googleFlowStage");
                    data.remove("googleFlowStageScene");
                    data.remove("googleFlowGenerationRequestedAtMs");
                }
            });
            GoogleFlowSceneModels.updateSceneState(
                projectRepository, projectId, sceneNumber, SceneState.FAILED,
                "FLOW_GENERATE_CLICK_FAILED", generate.detail, 0L, null
            );
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_GENERATE_CLICK_FAILED",
                "Scene " + sceneNumber + " के लिए Generate दबाया नहीं जा सका (" + generate.detail + ")।",
                "Flow screen verify करें और Resume करें।"
            );
        }
        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.GENERATING, fg.elements,
            "click_generate", "ok", "");

        if (!autoProgressAfterGenerate) {
            return StepOutcome.waitingUser(
                "Google Flow ने Scene " + sceneNumber + "/" + animationPrompts.size()
                    + " के लिए Generate action स्वीकार किया।",
                "FLOW_GENERATION_STARTED",
                "JARVIS अब generation status जाँचेगा और पूरा होने पर Videos tab खोलेगा।"
            );
        }

        // Reload fresh artifacts, wait briefly for Flow UI to transition off composer, and continue pipeline.
        JSONObject updatedArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        ActionOutcome postGenerateFg = driver.inspectScreen("google_flow");
        if (postGenerateFg.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(postGenerateFg.targetPackage)) {
            fg = postGenerateFg;
        }
        return runStagePipeline(
            projectId,
            updatedArtifacts != null ? updatedArtifacts : artifacts,
            sceneNumber,
            animationPrompts.size(),
            fg
        );
    }

    private ActionOutcome navigateToVideoComposer(
        String projectId,
        int sceneNumber,
        ActionOutcome initialFg
    ) {
        ActionOutcome fg = initialFg;
        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            UiElementInfo newAction = UiCheckHelper.findActionWithPriority(
                fg.elements, "New", "new_project", "create_project_fab"
            );
            if (newAction != null) {
                ActionOutcome newClicked = driver.click(
                    newAction.viewId, newAction.contentDesc, newAction.text, "google_flow"
                );
                if (!newClicked.ok) {
                    return ActionOutcome.error("FLOW_NEW_PROJECT_OPEN_FAILED",
                        "Google Flow का New project action नहीं खुला।", fg.targetPackage);
                }
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                    fg.elements, "click_new_project", "ok", "");
                ActionOutcome settled = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findPromptInputField(els) != null
                        || UiCheckHelper.findActionWithPriority(els, "Create", "create_button") != null
                        || UiCheckHelper.findActionWithPriority(els, "Video", "video_mode", "mode_video") != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!settled.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)) {
                    return ActionOutcome.error("FLOW_NEW_PROJECT_SCREEN_UNVERIFIED",
                        "New के बाद Flow की अगली screen verify नहीं हुई।", settled.targetPackage);
                }
                fg = settled;
            }
        }

        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            UiElementInfo createAction = UiCheckHelper.findActionWithPriority(
                fg.elements, "Create", "create_button", "open_composer"
            );
            if (createAction != null) {
                ActionOutcome createClicked = driver.click(
                    createAction.viewId, createAction.contentDesc, createAction.text, "google_flow"
                );
                if (!createClicked.ok) {
                    return ActionOutcome.error("FLOW_CREATE_OPEN_FAILED",
                        "Google Flow का Create screen नहीं खुला।", fg.targetPackage);
                }
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                    fg.elements, "click_create", "ok", "");
                ActionOutcome settled = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findPromptInputField(els) != null
                        || UiCheckHelper.findActionWithPriority(els, "Video", "video_mode", "mode_video") != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!settled.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)) {
                    return ActionOutcome.error("FLOW_CREATE_SCREEN_UNVERIFIED",
                        "Create के बाद Flow की अगली screen verify नहीं हुई।", settled.targetPackage);
                }
                fg = settled;
            }
        }

        UiElementInfo videoMode = UiCheckHelper.findActionWithPriority(
            fg.elements, "Video", "video_mode", "mode_video"
        );
        if (videoMode != null && "android.widget.RadioButton".equals(videoMode.className)) {
            ActionOutcome selectedVideo = driver.click(
                videoMode.viewId, videoMode.contentDesc, videoMode.text, "google_flow"
            );
            if (!selectedVideo.ok) {
                return ActionOutcome.error("FLOW_VIDEO_MODE_SELECT_FAILED",
                    "Google Flow में Video mode select नहीं हुआ।", fg.targetPackage);
            }
            logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                fg.elements, "select_video_mode", "ok", "");
            ActionOutcome settled = waitForScreenMatching(
                "google_flow",
                els -> UiCheckHelper.findPromptInputField(els) != null,
                Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
            );
            if (!settled.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)) {
                return ActionOutcome.error("FLOW_VIDEO_MODE_SCREEN_UNVERIFIED",
                    "Video mode के बाद Flow screen verify नहीं हुई।", settled.targetPackage);
            }
            fg = settled;
        }

        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            return ActionOutcome.error(
                "FLOW_VIDEO_COMPOSER_NOT_FOUND",
                "Google Flow का Video composer अभी उपलब्ध नहीं है।",
                fg.targetPackage
            );
        }
        return fg;
    }

    private StepOutcome selectExactSceneImageInPicker(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        ActionOutcome fg
    ) {
        UiElementInfo mediaAction = UiCheckHelper.findFlowMediaTriggerAction(fg.elements);
        if (mediaAction == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_IMAGES_BUTTON_NOT_FOUND",
                "Google Flow में Images/Add media action uniquely नहीं मिला।",
                "Flow Video composer पर लौटें और Resume करें।"
            );
        }
        ActionOutcome openMedia = driver.click(
            mediaAction.viewId, mediaAction.contentDesc, mediaAction.text, "google_flow"
        );
        if (!openMedia.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_MEDIA_PANEL_OPEN_FAILED",
                "Google Flow का media panel नहीं खुला।",
                "Flow में Images या Add media दबाकर media panel खोलें; फिर Resume करें।"
            );
        }
        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.SELECTING_IMAGE,
            fg.elements, "open_media_panel", "ok", "");

        ActionOutcome mediaScreen = waitForScreenMatching(
            "google_flow",
            els -> UiCheckHelper.findFlowMediaSourceAction(els) != null,
            foregroundTimeoutMs
        );
        if (!mediaScreen.ok
            || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(mediaScreen.targetPackage)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, mediaScreen.targetPackage,
                "FLOW_MEDIA_PANEL_NOT_VERIFIED",
                "Flow का media panel foreground में verify नहीं हुआ।",
                "Flow के media panel पर लौटकर Resume करें।"
            );
        }

        UiElementInfo mediaSource = UiCheckHelper.findFlowMediaSourceAction(mediaScreen.elements);
        if (mediaSource == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, mediaScreen.targetPackage,
                "FLOW_MEDIA_SOURCE_NOT_FOUND",
                "Flow में Images या Upload का unique विकल्प नहीं मिला।",
                "Flow के media source panel पर लौटकर Resume करें।"
            );
        }
        ActionOutcome sourceClicked = driver.click(
            mediaSource.viewId, mediaSource.contentDesc, mediaSource.text, "google_flow"
        );
        if (!sourceClicked.ok) {
            boolean isImages = "images".equalsIgnoreCase(mediaSource.text.trim())
                || "images".equalsIgnoreCase(mediaSource.contentDesc.trim());
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, mediaScreen.targetPackage,
                isImages ? "FLOW_IMAGES_SOURCE_FAILED" : "FLOW_UPLOAD_ACTION_FAILED",
                "Flow का media source (" + mediaSource.text + ") नहीं खुला।",
                "Flow media source sheet पर लौटकर Resume करें।"
            );
        }

        ActionOutcome picker = driver.waitForForeground("file_picker", foregroundTimeoutMs);
        if (!picker.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, picker.targetPackage,
                "FLOW_IMAGE_PICKER_NOT_VISIBLE",
                "Flow के Images/Upload के बाद Android image picker foreground में नहीं आया।",
                "Flow media panel में Images/Upload दबाएँ; Android photo picker खुलने पर JARVIS में Resume करें।"
            );
        }

        String canonicalImageName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d", sceneNumber);
        String expectedImageName = (artifacts != null
            && artifacts.optInt("googleFlowPickerImageScene", 0) == sceneNumber)
            ? artifacts.optString("googleFlowPickerImageName", canonicalImageName)
            : canonicalImageName;
        UiElementInfo exactImage = UiCheckHelper.findExactSceneImage(picker.elements, expectedImageName);
        if (exactImage == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, picker.targetPackage,
                "FLOW_SCENE_IMAGE_NOT_UNIQUELY_IDENTIFIED",
                "Picker में Scene " + sceneNumber
                    + " की exact JARVIS image (" + expectedImageName + ") पहचान नहीं हुई या एक से अधिक duplicate items मिले।",
                "गलत thumbnail नहीं चुना गया। Picker में केवल एक " + expectedImageName + " सुनिश्चित करें, फिर Resume करें।"
            );
        }

        ActionOutcome selectImage = driver.click(
            exactImage.viewId, exactImage.contentDesc, exactImage.text, "file_picker"
        );
        if (!selectImage.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, picker.targetPackage,
                "FLOW_SCENE_IMAGE_SELECT_FAILED",
                "Scene " + sceneNumber + " की exact image select नहीं हो सकी।",
                "Picker में उसी " + expectedImageName + " को चुनकर वापस Flow आएँ।"
            );
        }
        logDiag(projectId, sceneNumber, picker.targetPackage, SceneState.SELECTING_IMAGE,
            picker.elements, "select_exact_image", "ok", expectedImageName);

        ActionOutcome returnedToFlow = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!returnedToFlow.ok
            || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(returnedToFlow.targetPackage)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, returnedToFlow.targetPackage,
                "FLOW_IMAGE_SELECTION_RETURN_UNVERIFIED",
                "Image select हुई, लेकिन Flow screen पर वापसी verify नहीं हुई।",
                "Flow पर वापस आएँ; JARVIS गलत Scene के साथ आगे नहीं बढ़ेगा।"
            );
        }
        ActionOutcome settledComposer = waitForScreenMatching(
            "google_flow",
            els -> UiCheckHelper.findPromptInputField(els) != null,
            Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
        );
        if (!settledComposer.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, settledComposer.targetPackage,
                "FLOW_POST_PICKER_SCREEN_UNVERIFIED",
                "Image attach होने के बाद Flow की नई स्क्रीन verify नहीं हुई।",
                "Flow Video Generation screen पर लौटें और Resume करें।"
            );
        }
        return null;
    }

    /**
     * Drives active post-Generate stages cleanly from current stage through verified clip import.
     * Returns null once the clip is saved, read-back verified, and persisted to workflow_artifacts.
     */
    private StepOutcome runStagePipeline(
        String projectId,
        JSONObject initialArtifacts,
        int sceneNumber,
        int totalScenes,
        ActionOutcome initialFg
    ) {
        JSONObject artifacts = initialArtifacts;
        ActionOutcome fg = initialFg;

        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                return StepOutcome.waitingUser(
                    "Google Flow automation interrupted safely at active stage.",
                    "TASK_INTERRUPTED",
                    "Resume करने पर JARVIS वर्तमान stage से आगे बढ़ेगा (Generate दोबारा नहीं दबेगा)।"
                );
            }
            artifacts = projectRepository.loadWorkflowArtifacts(projectId);
            String flowStage = artifacts != null ? artifacts.optString("googleFlowStage", "") : "";
            int stagedScene = artifacts != null ? artifacts.optInt("googleFlowStageScene", 0) : 0;
            if (stagedScene != sceneNumber) {
                return null;
            }

            if ("GENERATION_STARTED".equals(flowStage)) {
                GoogleFlowSceneModels.updateSceneState(
                    projectRepository, projectId, sceneNumber, SceneState.WAITING_FOR_COMPLETION, null, null, null, null
                );
                long deadline = System.currentTimeMillis() + generationWaitMs;
                boolean stillGenerating = UiCheckHelper.isGenerationStillInProgress(fg.elements);
                boolean hasPostGenControls = hasPostGenerationNavigationControls(fg.elements);
                while ((stillGenerating || !hasPostGenControls) && System.currentTimeMillis() < deadline) {
                    if (Thread.currentThread().isInterrupted()) {
                        return StepOutcome.waitingUser(
                            "Video generation wait interrupted.",
                            "TASK_INTERRUPTED",
                            "Resume करने पर JARVIS generation completion जाँचेगा।"
                        );
                    }
                    sleepQuietly(pollIntervalMs);
                    ActionOutcome polled = driver.inspectScreen("google_flow");
                    if (!polled.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(polled.targetPackage)) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.WAITING_USER, polled.targetPackage,
                            "GOOGLE_FLOW_NATIVE_APP_REQUIRED",
                            "Generation के दौरान Google Flow foreground से हट गया (" + polled.targetPackage + ")।",
                            "Google Flow खोलें और Resume दबाएँ।"
                        );
                    }
                    fg = polled;
                    String netErr = UiCheckHelper.detectTransientNetworkError(fg.elements);
                    if (!netErr.isEmpty()) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                            "FLOW_NETWORK_ERROR",
                            "Generation के दौरान network error: " + netErr,
                            "Network जांचें और Retry Failed Scene या Resume दबाएँ।"
                        );
                    }
                    String blockErr = UiCheckHelper.detectBlockingErrorText(fg.elements);
                    if (!blockErr.isEmpty()) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                            "GOOGLE_FLOW_ERROR_DETECTED",
                            "Generation विफल: " + blockErr,
                            "Flow में त्रुटि जांचें और Retry Failed Scene दबाएँ।"
                        );
                    }
                    stillGenerating = UiCheckHelper.isGenerationStillInProgress(fg.elements);
                    hasPostGenControls = hasPostGenerationNavigationControls(fg.elements);
                }

                if (stillGenerating) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        autoProgressAfterGenerate ? "FLOW_GENERATION_TIMEOUT" : "FLOW_GENERATION_IN_PROGRESS",
                        "Google Flow Scene " + sceneNumber + " अभी भी generate हो रही है (timeout)।",
                        "Generation पूरी होने पर Resume दबाएँ; नया Generate दोबारा नहीं दबाया जाएगा।"
                    );
                }

                // If Video Detail or Video Library already opened automatically, recognize safely.
                UiElementInfo alreadyVideoTile = UiCheckHelper.findUniqueVideoTile(fg.elements);
                UiElementInfo alreadyMore = UiCheckHelper.findMoreOptionsAction(fg.elements);
                if (alreadyMore != null && UiCheckHelper.findPromptInputField(fg.elements) == null) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", sceneNumber);
                    continue;
                }
                if (alreadyVideoTile != null && UiCheckHelper.findActionWithPriority(fg.elements, "Videos", "videos_tab") == null) {
                    persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", sceneNumber);
                    continue;
                }

                UiElementInfo videosTab = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Videos", "videos_tab", "tab_videos"
                );
                if (videosTab == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEOS_TAB_NOT_FOUND",
                        "Scene " + sceneNumber + " की generation रुक गई है, लेकिन unique Videos tab नहीं मिला।",
                        "Flow में Videos tab दिखने पर Resume करें; नया Generate दोबारा नहीं दबाया जाएगा।"
                    );
                }
                ActionOutcome openedVideos = driver.click(
                    videosTab.viewId, videosTab.contentDesc, videosTab.text, "google_flow"
                );
                if (!openedVideos.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEOS_TAB_OPEN_FAILED",
                        "Google Flow Videos tab नहीं खुला।",
                        "Videos tab पर manually जाएँ और Resume करें।"
                    );
                }
                persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "open_videos_tab", "ok", "");
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findUniqueVideoTile(els) != null
                        || UiCheckHelper.findMoreOptionsAction(els) != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!fg.ok) fg = driver.inspectScreen("google_flow");
                if (!autoProgressAfterGenerate) {
                    return StepOutcome.waitingUser(
                        "Scene " + sceneNumber + " generate हो चुकी है; Videos library खुल गई है।",
                        "FLOW_VIDEO_LIBRARY_OPEN",
                        "JARVIS अब इसी Scene की नई clip को uniquely पहचानकर Download करेगा।"
                    );
                }
                continue;
            }

            if ("VIDEO_LIBRARY_OPEN".equals(flowStage)) {
                GoogleFlowSceneModels.updateSceneState(
                    projectRepository, projectId, sceneNumber, SceneState.DOWNLOADING, null, null, null, null
                );
                UiElementInfo detailMenu = UiCheckHelper.findMoreOptionsAction(fg.elements);
                UiElementInfo videoTile = UiCheckHelper.findUniqueVideoTile(fg.elements);
                if (videoTile == null && detailMenu != null) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", sceneNumber);
                    if (!autoProgressAfterGenerate) {
                        return flowWait("FLOW_VIDEO_DETAIL_RECOGNIZED",
                            "Generated clip की detail screen पहचान ली गई; अब Download menu खुलेगा।",
                            "Resume करें।");
                    }
                    continue;
                }
                if (videoTile == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEO_ITEM_NOT_UNIQUELY_IDENTIFIED",
                        "Videos library में Scene " + sceneNumber + " की एक unique video tile पहचान नहीं हुई।",
                        "गलत पुरानी clip नहीं चुनी गई। Scene " + sceneNumber + " की नई clip पर manually tap करें, फिर Resume करें।"
                    );
                }
                ActionOutcome opened = driver.click(
                    videoTile.viewId, videoTile.contentDesc, videoTile.text, "google_flow"
                );
                if (!opened.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEO_OPEN_FAILED",
                        "Generated video नहीं खुली।",
                        "Videos library में सही नई clip खोलकर Resume करें।"
                    );
                }
                persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "open_video_detail", "ok", "");
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findMoreOptionsAction(els) != null
                        || UiCheckHelper.findActionWithPriority(els, "Download", "download_button", "action_download") != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!fg.ok) fg = driver.inspectScreen("google_flow");
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_VIDEO_DETAIL_OPEN",
                        "Scene " + sceneNumber + " की video detail खुली।",
                        "अगले चरण में JARVIS More options खोलेगा।");
                }
                continue;
            }

            if ("VIDEO_DETAIL_OPEN".equals(flowStage)) {
                UiElementInfo directDownload = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Download", "download_button", "action_download"
                );
                UiElementInfo more = UiCheckHelper.findMoreOptionsAction(fg.elements);
                if (more == null && directDownload != null) {
                    // Some Flow detail screens expose Download directly without overflow menu
                    persistFlowStage(projectId, "VIDEO_MENU_OPEN", sceneNumber);
                    continue;
                }
                if (more == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_MORE_MENU_NOT_FOUND",
                        "Video detail में More options button नहीं मिला।",
                        "तीन-बिंदु menu उपलब्ध होने पर Resume करें।"
                    );
                }
                ActionOutcome opened = driver.click(
                    more.viewId, more.contentDesc, more.text, "google_flow"
                );
                if (!opened.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_MORE_MENU_OPEN_FAILED",
                        "Video options menu नहीं खुला।",
                        "More options खोलकर Resume करें।"
                    );
                }
                persistFlowStage(projectId, "VIDEO_MENU_OPEN", sceneNumber);
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findActionWithPriority(els, "Download", "download_button", "action_download") != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!fg.ok) fg = driver.inspectScreen("google_flow");
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_VIDEO_MENU_OPEN",
                        "Scene " + sceneNumber + " का options menu खुला।",
                        "अगले चरण में Download चुना जाएगा।");
                }
                continue;
            }

            if ("VIDEO_MENU_OPEN".equals(flowStage)) {
                if (clipImportService == null) {
                    return flowWait("FLOW_CLIP_IMPORT_UNAVAILABLE",
                        "Clip import service उपलब्ध नहीं है।", "Android production build में चलाएँ।");
                }
                UiElementInfo download = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Download", "download_button", "action_download"
                );
                if (download == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_MENU_ITEM_NOT_FOUND",
                        "Options menu में Download नहीं मिला।",
                        "Download विकल्प दिखने पर Resume करें।"
                    );
                }
                MediaStoreVideoScanner.Baseline baseline = clipImportService.captureDownloadBaseline();
                boolean baselineSaved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
                    JSONObject b = new JSONObject();
                    b.put("timestampMs", baseline.timestampMs);
                    JSONArray ids = new JSONArray();
                    for (Long id : baseline.existingIds) ids.put(id);
                    b.put("existingIds", ids);
                    data.put("googleFlowDownloadBaseline", b);
                });
                if (!baselineSaved) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                        "FLOW_DOWNLOAD_BASELINE_SAVE_FAILED",
                        "Download baseline save नहीं हुआ।",
                        "Project metadata ठीक करके फिर प्रयास करें।"
                    );
                }
                ActionOutcome clicked = driver.click(
                    download.viewId, download.contentDesc, download.text, "google_flow"
                );
                if (!clicked.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_MENU_CLICK_FAILED",
                        "Download विकल्प नहीं खुला।",
                        "Flow menu में Download दबाकर Resume करें।"
                    );
                }
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "click_download_menu", "ok", "baseline=" + baseline.timestampMs);

                // Check whether a Download confirmation dialog appears OR download started directly
                ActionOutcome dialogScreen = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findActionWithPriority(els, "Download", "download_confirm", "confirm_download") != null,
                    Math.min(foregroundTimeoutMs, 2500L)
                );
                if (dialogScreen.ok && UiCheckHelper.findActionWithPriority(
                    dialogScreen.elements, "Download", "download_confirm", "confirm_download") != null) {
                    fg = dialogScreen;
                    persistFlowStage(projectId, "DOWNLOAD_DIALOG_OPEN", sceneNumber);
                    if (!autoProgressAfterGenerate) {
                        return flowWait("FLOW_DOWNLOAD_DIALOG_OPEN",
                            "Download resolution dialog खुलना चाहिए।",
                            "Default selected resolution बदले बिना Download दबाने का अगला चरण चलेगा।");
                    }
                    continue;
                }

                // Flow started downloading immediately after menu Download click
                persistFlowStage(projectId, "DOWNLOAD_STARTED", sceneNumber);
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_DOWNLOAD_STARTED",
                        "Scene " + sceneNumber + " की clip download शुरू हुई।",
                        "JARVIS नई video को MediaStore से खोजकर project में save करेगा।");
                }
                return handleDownloadStartedStage(projectId, projectRepository.loadWorkflowArtifacts(projectId), sceneNumber);
            }

            if ("DOWNLOAD_DIALOG_OPEN".equals(flowStage)) {
                UiElementInfo confirmDownload = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Download", "download_confirm", "confirm_download"
                );
                if (confirmDownload == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_CONFIRM_NOT_FOUND",
                        "Download confirmation button नहीं मिला।",
                        "Resolution dialog में Download button दिखने पर Resume करें।"
                    );
                }
                ActionOutcome clicked = driver.click(
                    confirmDownload.viewId, confirmDownload.contentDesc, confirmDownload.text, "google_flow"
                );
                if (!clicked.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_CONFIRM_FAILED",
                        "Clip download शुरू नहीं हुआ।",
                        "Download दबाकर Resume करें।"
                    );
                }
                persistFlowStage(projectId, "DOWNLOAD_STARTED", sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "confirm_download", "ok", "");
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_DOWNLOAD_STARTED",
                        "Scene " + sceneNumber + " की clip download शुरू हुई।",
                        "JARVIS नई video को MediaStore से खोजकर project में save करेगा।");
                }
                return handleDownloadStartedStage(projectId, projectRepository.loadWorkflowArtifacts(projectId), sceneNumber);
            }

            if ("DOWNLOAD_STARTED".equals(flowStage)) {
                return handleDownloadStartedStage(projectId, artifacts, sceneNumber);
            }

            return null;
        }
    }

    private StepOutcome handleDownloadStartedStage(
        String projectId,
        JSONObject artifacts,
        int sceneNumber
    ) {
        if (clipImportService == null) {
            return flowWait("FLOW_CLIP_IMPORT_UNAVAILABLE",
                "Clip import service उपलब्ध नहीं है।", "Android production build में चलाएँ।");
        }
        JSONObject baselineJson = artifacts != null ? artifacts.optJSONObject("googleFlowDownloadBaseline") : null;
        if (baselineJson == null) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                "FLOW_DOWNLOAD_BASELINE_MISSING",
                "Download baseline नहीं मिला।",
                "Download दोबारा शुरू करने से पहले baseline capture करें।"
            );
        }

        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.VERIFYING_VIDEO, null, null, null, null
        );
        Set<Long> ids = new HashSet<>();
        JSONArray idArray = baselineJson.optJSONArray("existingIds");
        if (idArray != null) {
            for (int i = 0; i < idArray.length(); i++) {
                ids.add(idArray.optLong(i));
            }
        }
        MediaStoreVideoScanner.Baseline baseline = new MediaStoreVideoScanner.Baseline(
            baselineJson.optLong("timestampMs"), ids
        );
        GoogleFlowClipImportService.ImportResult imported = clipImportService.waitAndImport(
            projectId, sceneNumber, baseline, downloadWaitMs
        );
        if (!imported.imported) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                imported.code,
                imported.detail,
                "Download पूरा होने और Gallery/Files में नई clip दिखने पर Resume करें; गलत file import नहीं होगी।"
            );
        }

        // Strict read-back verification immediately after import (do not rely on memory alone)
        ArtifactCheckResult verifySaved = artifactVerifier.verifyVideoClipFile(imported.file, imported.sha256);
        if (!verifySaved.verified) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.FAILED, "",
                "FLOW_CLIP_READBACK_VERIFY_FAILED",
                "Scene " + sceneNumber + " clip save हुई लेकिन read-back verify विफल: " + verifySaved.detail,
                "Clip हटाकर 'Retry Failed Scene' दबाएँ।"
            );
        }

        final JSONObject clipMeta = verifySaved.toJson();
        try {
            clipMeta.put("relativePath", "artifacts/clips/" + imported.file.getName());
            clipMeta.put("verifiedAtMs", System.currentTimeMillis());
        } catch (Exception ignored) {
        }

        projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.remove("googleFlowStage");
            data.remove("googleFlowStageScene");
            data.remove("googleFlowDownloadBaseline");
            data.remove("googleFlowGenerationRequestedAtMs");
            data.remove("googleFlowPickerImageScene");
            data.remove("googleFlowPickerImageUri");
            data.remove("googleFlowPickerImageName");
            data.put("googleFlowLastImportedScene", sceneNumber);
        });
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.COMPLETED, "", "", null, clipMeta
        );
        logDiag(projectId, sceneNumber, "", SceneState.COMPLETED, null,
            "verify_and_save_clip", "ok", "sha256=" + imported.sha256);

        if (!autoProgressAfterGenerate) {
            return flowWait("FLOW_CLIP_IMPORTED_VERIFIED",
                "Scene " + sceneNumber + " की clip project में save और SHA-256 verify हो गई।",
                "अगली Scene शुरू करने के लिए Resume करें।");
        }
        // Return null so execute() automatically moves to the next scene or completes Step 7!
        return null;
    }

    private ActionOutcome waitForScreenMatching(
        String targetAlias,
        ScreenCondition condition,
        long timeoutMs
    ) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        ActionOutcome last = driver.inspectScreen(targetAlias);
        if (last.ok && condition.matches(last.elements)) {
            return last;
        }
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(pollIntervalMs);
            ActionOutcome next = driver.inspectScreen(targetAlias);
            last = next;
            if (next.ok && condition.matches(next.elements)) {
                return next;
            }
        }
        return last;
    }

    private static UiElementInfo findGenerateButton(List<UiElementInfo> elements) {
        return UiCheckHelper.findActionWithPriority(
            elements, "Generate", "generate_button", "generate_btn", "btn_generate", "generate"
        );
    }

    private static boolean hasPostGenerationNavigationControls(List<UiElementInfo> elements) {
        return UiCheckHelper.findActionWithPriority(elements, "Videos", "videos_tab", "tab_videos") != null
            || UiCheckHelper.findUniqueVideoTile(elements) != null
            || UiCheckHelper.findMoreOptionsAction(elements) != null;
    }

    private static boolean hasComposerAttachedImageAfterPicker(
        List<UiElementInfo> elements,
        UiElementInfo inputField
    ) {
        if (UiCheckHelper.hasFlowAttachedMediaIndicator(elements, inputField)) {
            return true;
        }
        // Reject screens that explicitly show empty "Add media" with zero media preview/remove controls
        if (elements == null) return false;
        for (UiElementInfo el : elements) {
            if (el == null || UiCheckHelper.isDurationSelectorElement(el)) continue;
            String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            if (desc.contains("image") && (desc.contains("attached") || desc.contains("1") || desc.contains("selected"))) {
                return true;
            }
            if (vid.contains("media_chip") || text.contains("1 image")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isKnownPostGenerateStage(String stage) {
        return "GENERATION_STARTED".equals(stage)
            || "VIDEO_LIBRARY_OPEN".equals(stage)
            || "VIDEO_DETAIL_OPEN".equals(stage)
            || "VIDEO_MENU_OPEN".equals(stage)
            || "DOWNLOAD_DIALOG_OPEN".equals(stage)
            || "DOWNLOAD_STARTED".equals(stage);
    }

    private static long getSceneGenerationClickedAt(JSONObject artifacts, int sceneNumber) {
        if (artifacts == null) return 0L;
        JSONArray scenes = artifacts.optJSONArray("googleFlowScenes");
        if (scenes != null) {
            for (int i = 0; i < scenes.length(); i++) {
                JSONObject s = scenes.optJSONObject(i);
                if (s != null && s.optInt("sceneNumber", 0) == sceneNumber) {
                    return s.optLong("generationClickedAtMs", 0L);
                }
            }
        }
        if (artifacts.optInt("googleFlowStageScene", 0) == sceneNumber) {
            return artifacts.optLong("googleFlowGenerationRequestedAtMs", 0L);
        }
        return 0L;
    }

    private static int findNextPendingSceneIndex(
        List<JSONObject> reconciled,
        int totalScenes,
        ClipVerificationSummary clipSummary
    ) {
        for (int i = 0; i < totalScenes; i++) {
            int sceneNum = i + 1;
            JSONObject row = i < reconciled.size() ? reconciled.get(i) : null;
            SceneState state = row != null
                ? GoogleFlowSceneModels.parseState(row.optString("state", "PENDING"))
                : SceneState.PENDING;
            if (state == SceneState.SKIPPED) {
                continue;
            }
            if (!clipSummary.verifiedSceneNumbers.contains(sceneNum)) {
                return i;
            }
        }
        return -1;
    }

    private static int countSkippedScenes(List<JSONObject> reconciled) {
        int count = 0;
        for (JSONObject row : reconciled) {
            if (row != null && SceneState.SKIPPED.name().equalsIgnoreCase(row.optString("state", ""))) {
                count++;
            }
        }
        return count;
    }

    private StepOutcome failOrWaitScene(
        String projectId,
        int sceneNumber,
        SceneState targetState,
        String foregroundPkg,
        String code,
        String message,
        String nextHint
    ) {
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, targetState, code, message, null, null
        );
        logDiag(projectId, sceneNumber, foregroundPkg, targetState, null,
            code != null ? code.toLowerCase(Locale.ROOT) : "wait",
            targetState.name().toLowerCase(Locale.ROOT), message);
        return StepOutcome.waitingUser(message, code, nextHint);
    }

    private void logDiag(
        String projectId,
        int sceneNumber,
        String foregroundPkg,
        SceneState state,
        List<UiElementInfo> elements,
        String action,
        String result,
        String errorDetails
    ) {
        GoogleFlowSceneModels.appendDiagnostic(
            projectRepository, projectId, sceneNumber, foregroundPkg, state, elements, action, result, errorDetails
        );
    }

    /**
     * Resolves the image assigned to the next clip scene. Imported image metadata
     * is scene-ordered by ImageArtifactImporter; verify the actual project file and
     * SHA-256 again immediately before handing it to Google Flow.
     */
    private String verifySceneImage(String projectId, JSONArray images, int sceneIndex) {
        if (images == null || sceneIndex < 0 || sceneIndex >= images.length()) {
            return "matching image entry is missing";
        }
        JSONObject entry = images.optJSONObject(sceneIndex);
        if (entry == null) {
            return "image metadata is missing; re-import the image through JARVIS";
        }
        int sceneNumber = entry.optInt("sceneNumber", sceneIndex + 1);
        if (sceneNumber != sceneIndex + 1) {
            return "image is assigned to Scene " + sceneNumber + " instead";
        }
        String path = entry.optString("relativePath", entry.optString("filePath", ""));
        if (path.trim().isEmpty()) {
            return "project image path is missing";
        }
        String sha = entry.optString("sha256", "");
        if (sha.trim().isEmpty()) {
            return "image SHA-256 metadata is missing";
        }
        File imageFile = projectRepository.resolveArtifactFile(projectId, path);
        ArtifactCheckResult check = artifactVerifier.verifyImageFile(imageFile, sha);
        return check.verified ? "" : check.detail;
    }

    private ClipVerificationSummary verifyPersistedClips(
        String projectId,
        JSONObject artifacts,
        List<String> animationPrompts
    ) {
        JSONArray clips = artifacts.optJSONArray("generatedClips");
        Set<Integer> verifiedNums = new HashSet<>();
        if (clips == null || clips.length() == 0) {
            return new ClipVerificationSummary(0, false, "", verifiedNums);
        }
        if (clips.length() > animationPrompts.size()) {
            return new ClipVerificationSummary(
                0, false, "Imported clip count exceeds the Animation Prompt scene count.", verifiedNums
            );
        }

        Set<Integer> skippedScenes = new HashSet<>();
        JSONArray sceneRows = artifacts.optJSONArray("googleFlowScenes");
        if (sceneRows != null) {
            for (int i = 0; i < sceneRows.length(); i++) {
                JSONObject s = sceneRows.optJSONObject(i);
                if (s != null && SceneState.SKIPPED.name().equalsIgnoreCase(s.optString("state", ""))) {
                    skippedScenes.add(s.optInt("sceneNumber", i + 1));
                }
            }
        }

        int verifiedCount = 0;
        int prevSceneNumber = 0;
        for (int i = 0; i < clips.length(); i++) {
            JSONObject entry = clips.optJSONObject(i);
            if (entry == null) {
                return new ClipVerificationSummary(verifiedCount, false, "Invalid clip metadata.", verifiedNums);
            }
            int storedSceneNumber = entry.optInt("sceneNumber", i + 1);
            if (skippedScenes.isEmpty()) {
                if (storedSceneNumber != i + 1) {
                    return new ClipVerificationSummary(
                        verifiedCount,
                        false,
                        "Clip #" + (i + 1) + " is marked as Scene " + storedSceneNumber
                            + "; clips must be imported in scene order.",
                        verifiedNums
                    );
                }
            } else if (storedSceneNumber <= prevSceneNumber || storedSceneNumber > animationPrompts.size()) {
                return new ClipVerificationSummary(
                    verifiedCount,
                    false,
                    "Clip #" + (i + 1) + " has out-of-order Scene " + storedSceneNumber + ".",
                    verifiedNums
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
                    "Clip #" + (i + 1) + ": " + check.detail,
                    verifiedNums
                );
            }
            verifiedNums.add(storedSceneNumber);
            prevSceneNumber = storedSceneNumber;
            verifiedCount++;
        }
        return new ClipVerificationSummary(verifiedCount, verifiedCount == clips.length(), "", verifiedNums);
    }

    private boolean persistFlowStage(String projectId, String stage, int sceneNumber) {
        return projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", stage);
            data.put("googleFlowStageScene", sceneNumber);
            data.put("googleFlowStageUpdatedAtMs", System.currentTimeMillis());
        });
    }

    private static StepOutcome flowWait(String code, String message, String nextAction) {
        return StepOutcome.waitingUser(message, code, nextAction);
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

    private static MediaPermissionController defaultGrantedController() {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return PermissionStatus.FULL_GRANTED;
            }

            @Override
            public boolean requestPermission() {
                return false;
            }
        };
    }

    private static MediaPermissionController defaultAndroidController(final Context appCtx) {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return MediaPermissionHelper.checkMediaPermission(appCtx);
            }

            @Override
            public boolean requestPermission() {
                return false;
            }

            @Override
            public boolean hasWorkflowVideoPermission() {
                return MediaPermissionHelper.hasVideoReadPermission(appCtx);
            }
        };
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0L) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class ClipVerificationSummary {
        final int verifiedCount;
        final boolean allValid;
        final String failureDetail;
        final Set<Integer> verifiedSceneNumbers;

        ClipVerificationSummary(
            int verifiedCount,
            boolean allValid,
            String failureDetail,
            Set<Integer> verifiedSceneNumbers
        ) {
            this.verifiedCount = verifiedCount;
            this.allValid = allValid;
            this.failureDetail = failureDetail;
            this.verifiedSceneNumbers = verifiedSceneNumbers != null
                ? verifiedSceneNumbers
                : new HashSet<>();
        }
    }
}
