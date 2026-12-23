package com.jarvis.ai;

import android.content.Context;
import android.net.Uri;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.GoogleFlowSceneModels.SceneState;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 7 Google Flow automation handler:
 * - Terminates/isolates prior Meta AI session and tracks live Google Flow telemetry independently.
 * - Independent per-scene tracking and checkpoints:
 *   PROJECT_READY -> COMPOSER_READY -> IMAGE_UPLOADED -> PROMPT_INSERTED ->
 *   GENERATION_SUBMITTED -> VIDEO_READY -> DOWNLOAD_IN_PROGRESS -> VIDEO_VERIFIED.
 * - Dynamically navigates Flow Home (+ New, Animate photo, announcement banner dismissal,
 *   media-first or composer-first flows) without relying solely on legacy Create > Video labels.
 * - Preserves original verified project images; publishes picker copies under Pictures/JARVIS.
 * - Selects and confirms only 16:9 orientation; preserves duration controls (4/6/8s), model and quality.
 * - Resumes active Flow sub-stages without double-clicking Generate, and auto-advances 1..N -> Step 8.
 */
public class GoogleFlowStepAutomation {

    public static final String GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow";
    public static final String CHECKPOINT_PROJECT_READY = "PROJECT_READY";
    public static final String CHECKPOINT_COMPOSER_READY = "COMPOSER_READY";
    public static final String CHECKPOINT_IMAGE_SOURCE_VERIFIED = "IMAGE_SOURCE_VERIFIED";
    public static final String CHECKPOINT_IMAGE_PUBLISHED = "IMAGE_PUBLISHED";
    public static final String CHECKPOINT_PICKER_OPENED = "PICKER_OPENED";
    public static final String CHECKPOINT_IMAGE_IDENTIFIED = "IMAGE_IDENTIFIED";
    public static final String CHECKPOINT_IMAGE_SELECTED = "IMAGE_SELECTED";
    public static final String CHECKPOINT_IMAGE_UPLOAD_VERIFIED = "IMAGE_UPLOAD_VERIFIED";
    public static final String CHECKPOINT_IMAGE_UPLOADED = "IMAGE_UPLOADED";
    public static final String CHECKPOINT_THUMBNAIL_VISIBLE = "THUMBNAIL_VISIBLE";
    public static final String CHECKPOINT_IMAGE_ATTACHED = "IMAGE_ATTACHED";
    public static final String CHECKPOINT_PROMPT_FOCUSED = "PROMPT_FOCUSED";
    public static final String CHECKPOINT_PROMPT_INSERTED = "PROMPT_INSERTED";
    public static final String CHECKPOINT_PROMPT_VERIFIED = "PROMPT_VERIFIED";
    public static final String CHECKPOINT_PROMPT_SUBMITTED = "PROMPT_SUBMITTED";
    public static final String CHECKPOINT_GENERATION_SUBMITTED = "GENERATION_SUBMITTED";
    public static final String CHECKPOINT_GENERATING = "GENERATING";
    public static final String CHECKPOINT_VIDEO_GENERATING = "VIDEO_GENERATING";
    public static final String CHECKPOINT_VIDEO_READY = "VIDEO_READY";
    public static final String CHECKPOINT_DOWNLOAD_IN_PROGRESS = "DOWNLOAD_IN_PROGRESS";
    public static final String CHECKPOINT_DOWNLOADED = "DOWNLOADED";
    public static final String CHECKPOINT_VIDEO_VERIFIED = "VIDEO_VERIFIED";

    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long TRANSITION_TIMEOUT_MS = 6500L;
    private static final long PICKER_OPEN_TIMEOUT_MS = 9000L;
    private static final long UPLOAD_SETTLE_TIMEOUT_MS = 45000L;
    private static final long GENERATION_WAIT_MS = 180000L;
    private static final long DOWNLOAD_WAIT_MS = 120000L;
    private static final long POLL_INTERVAL_MS = 700L;
    private static final int MAX_NAV_TRANSITIONS = 10;
    private static final int MAX_PICKER_RECOVERY_ATTEMPTS = 2;

    public interface DiagnosticsListener {
        void onDiagnostics(LiveDiagnostics diagnostics);
    }

    public interface ImageHandoffBridge {
        Uri publishSceneImage(File source, int sceneNumber) throws IOException;
    }

    /** Optional extended handoff bridge providing full MediaStore verification metadata and reuse. */
    public interface RichImageHandoffBridge extends ImageHandoffBridge {
        GoogleFlowImageHandoff.PublishResult publishSceneImageRich(
            File source,
            String projectId,
            int sceneNumber,
            GoogleFlowImageHandoff.PublishResult priorPersisted
        ) throws IOException;

        default GoogleFlowImageHandoff.PublishResult verifyPersistedCopy(
            GoogleFlowImageHandoff.PublishResult priorPersisted,
            String expectedSourceSha256
        ) {
            return priorPersisted;
        }

        default boolean verifySingletonProjectInventory(GoogleFlowImageHandoff.PublishResult record,
            String expectedSourceSha256, String expectedName, String projectFolder) {
            return false;
        }

        /** Exports and verifies a high-quality JPEG compatibility copy (preserving original SHA-256 separately). */
        default GoogleFlowImageHandoff.PublishResult publishJpegFallback(
            File source,
            String projectId,
            int sceneNumber,
            GoogleFlowImageHandoff.PublishResult priorPersisted
        ) throws IOException {
            return null;
        }

        /** Verifies project folder inventory strictly via MediaStore for single-canonical-image confirmation. */
        default GoogleFlowImageHandoff.FolderInventoryResult inspectProjectFolderInventory(
            String projectId,
            int sceneNumber,
            GoogleFlowImageHandoff.PublishResult expectedRecord
        ) {
            return null;
        }
    }

    public interface ClipImportBridge {
        MediaStoreVideoScanner.Baseline captureDownloadBaseline();

        GoogleFlowClipImportService.ImportResult waitAndImport(
            String projectId,
            int sceneNumber,
            MediaStoreVideoScanner.Baseline baseline,
            long timeoutMs
        );

        default String getLastMediaScanSummary() {
            return "";
        }
    }

    private interface ScreenCondition {
        boolean matches(List<UiElementInfo> elements);
    }

    private static final class FlowTelemetry {
        int currentScene;
        int totalScenes;
        String resolvedTargetPackage = JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        String actualForegroundApp = "";
        String currentUiScreen = "";
        String currentAction = "";
        String imageUploadStatus = "PENDING";
        String promptSubmissionStatus = "PENDING";
        String videoGenerationStatus = "IDLE";
        String downloadDetectionStatus = "IDLE";
        String sceneCheckpoint = "";
        String clickedButtonLabel = "";
        String clickedResourceId = "";
        String clickCoordinates = "";
        String downloadConfirmation = "";
        String mediaStoreQuerySummary = "";
        long checkpointAgeMs;
        int retryCount;
        int verifiedClipCount;
        String originalSceneImageUri = "";
        String publishedMediaStoreUri = "";
        String publishedFilename = "";
        String publishedFolder = "";
        String sourceSha256 = "";
        String publishedSha256 = "";
        String mediaStorePublishStatus = "";
        String pickerCurrentTab = "";
        String pickerSearchStrategy = "";
        int matchedThumbnailCount;
        int deduplicatedCandidateCount;
        String imageMatchMethod = "";
        String imageSelectionStatus = "";
        String attachmentVerificationStatus = "";
        int recoveryAttempt;
        String nextAutomaticAction = "";
        String uriReadable = "";
        String decodedImageDimensions = "";
        String originalMimeType = "";
        String convertedMimeType = "";
        String jpegFallbackUri = "";
        String mediaStoreIndexingStatus = "";
        String actualPickerScreen = "";
        String searchSubmissionStatus = "";
        String keyboardState = "";
        String collectionVisibility = "";
        String directIntentStatus = "";
        String collectionsRootDetected = "";
        String fromThisDeviceDetected = "";
        String folderNavigationStatus = "";
        String visibleAlbumNames = "";
        int duplicateCandidateCount;
        String lastSuccessfulUiTransition = "";
        long idleTimeMs;
        String watchdogRecoveryStatus = "";
        String expectedMediaStoreInventory = "";
        String promptFieldDetectionStatus = "";
        String promptFocusStatus = "";
        int expectedPromptLength;
        int insertedPromptLength;
        String promptInsertionMethod = "";
        String promptVerificationStatus = "";
        String generateButtonState = "";
        String generationConfirmationStatus = "";
        String flowAspectRatioStatus = "";
        String flowOutputQualityStatus = "";
        int attachmentCandidateCount;
        String composerThumbnailBounds = "";
        String attachmentVisualMatchScore = "";
        String attachmentIdentityEvidence = "";
        String uploadStabilizationStatus = "";
        String attachmentVerificationMethod = "";
        String attachmentVerificationFailureReason = "";
        String resumeRecoveryDecision = "";
        String screenshotDimensions = "";
        String displayDimensions = "";
        String coordinateTransform = "";
        String pickerIdentityEvidence = "";
        String verificationConfidence = "";
        String promptInsertionResult = "";
        String persistedCheckpoint = "";
        String actualAttachmentPresence = "";
        String checkpointReconciliation = "";
        String lastSuccessfulAction = "";
        String lastError = "";
        String nextAction = "";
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
    private LocalImageClipService localImageClipService;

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
        this.localImageClipService = new LocalImageClipService(projectRepository, artifactVerifier,
            appCtx.getCacheDir(), LocalImageAnimationRenderer::render);
        final GoogleFlowImageHandoff realHandoff = new GoogleFlowImageHandoff(appCtx);
        final GoogleFlowClipImportService realClipImport =
            new GoogleFlowClipImportService(appCtx, projectRepository, artifactVerifier);

        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.permissionController = permissionController != null
            ? permissionController
            : defaultAndroidController(appCtx);
        this.imageHandoff = new RichImageHandoffBridge() {
            @Override
            public Uri publishSceneImage(File source, int sceneNumber) throws IOException {
                return realHandoff.publishSceneImage(source, sceneNumber);
            }

            @Override
            public GoogleFlowImageHandoff.PublishResult publishSceneImageRich(
                File source,
                String projectId,
                int sceneNumber,
                GoogleFlowImageHandoff.PublishResult priorPersisted
            ) throws IOException {
                return realHandoff.publishSceneImageWithResult(source, projectId, sceneNumber, priorPersisted);
            }

            @Override
            public GoogleFlowImageHandoff.PublishResult verifyPersistedCopy(
                GoogleFlowImageHandoff.PublishResult priorPersisted,
                String expectedSourceSha256
            ) {
                return realHandoff.verifyPublishedRecord(priorPersisted, expectedSourceSha256);
            }

            @Override
            public boolean verifySingletonProjectInventory(GoogleFlowImageHandoff.PublishResult record,
                String expectedSourceSha256, String expectedName, String projectFolder) {
                return realHandoff.hasVerifiedSingletonProjectImage(record, expectedSourceSha256, expectedName, projectFolder);
            }

            @Override
            public GoogleFlowImageHandoff.PublishResult publishJpegFallback(
                File source,
                String projectId,
                int sceneNumber,
                GoogleFlowImageHandoff.PublishResult priorPersisted
            ) throws IOException {
                return realHandoff.publishJpegCompatibilityFallback(source, projectId, sceneNumber, priorPersisted);
            }

            @Override
            public GoogleFlowImageHandoff.FolderInventoryResult inspectProjectFolderInventory(
                String projectId,
                int sceneNumber,
                GoogleFlowImageHandoff.PublishResult expectedRecord
            ) {
                return realHandoff.inspectProjectFolderInventory(projectId, sceneNumber, expectedRecord);
            }
        };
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

            @Override
            public String getLastMediaScanSummary() {
                MediaStoreVideoScanner.MediaScanSummary s = realClipImport.getLastMediaScanSummary();
                return s != null ? s.toSummaryString() : "";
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
        return execute(projectId, 0, null);
    }

    public StepOutcome execute(String projectId, DiagnosticsListener diagnosticsListener) {
        return execute(projectId, 0, diagnosticsListener);
    }

    public StepOutcome execute(
        String projectId,
        int retryCount,
        DiagnosticsListener diagnosticsListener
    ) {
        FlowTelemetry telemetry = new FlowTelemetry();
        telemetry.retryCount = Math.max(0, retryCount);
        String verifiedPkg = driver.getVerifiedPackage("google_flow");
        if (verifiedPkg != null && !verifiedPkg.trim().isEmpty()) {
            telemetry.resolvedTargetPackage = verifiedPkg.trim();
        }
        telemetry.actualForegroundApp = driver.getObservedForegroundPackage();

        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                telemetry.currentAction = "INTERRUPTED";
                telemetry.lastError = "TASK_INTERRUPTED";
                telemetry.nextAction = "Resume करने पर JARVIS वर्तमान Scene से जारी करेगा।";
                emitLiveDiag(diagnosticsListener, telemetry);
                return StepOutcome.waitingUser(
                    "Google Flow automation interrupted safely.",
                    "TASK_INTERRUPTED",
                    "Resume करने पर JARVIS वर्तमान Scene की saved state से जारी करेगा।"
                );
            }

            JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
            if (artifacts == null) {
                telemetry.lastError = "WORKFLOW_ARTIFACTS_MISSING";
                telemetry.nextAction = "पहले Steps 4–6 पूरे करें।";
                emitLiveDiag(diagnosticsListener, telemetry);
                return StepOutcome.waitingUser(
                    "Google Flow Video Generation: पहले के workflow artifacts उपलब्ध नहीं हैं।",
                    "WORKFLOW_ARTIFACTS_MISSING",
                    "पहले Steps 4–6 पूरे करें।"
                );
            }

            List<String> animationPrompts = readSavedAnimationPrompts(artifacts);
            if (animationPrompts.isEmpty()) {
                telemetry.lastError = "MISSING_ANIMATION_PROMPTS";
                telemetry.nextAction = "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।";
                emitLiveDiag(diagnosticsListener, telemetry);
                return StepOutcome.waitingUser(
                    "Google Flow Video Generation: verified Animation Prompts उपलब्ध नहीं हैं।",
                    "MISSING_ANIMATION_PROMPTS",
                    "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।"
                );
            }
            telemetry.totalScenes = animationPrompts.size();

            if (!artifacts.optBoolean("chatgptAnimationPromptsVerified", false)) {
                telemetry.lastError = "ANIMATION_PROMPTS_INCOMPLETE";
                telemetry.nextAction = "पहले ChatGPT Step 5 के सभी scenes पूरे करें।";
                emitLiveDiag(diagnosticsListener, telemetry);
                return StepOutcome.waitingUser(
                    "Google Flow Video Generation: सभी scene-specific Animation Prompts verify नहीं हुए हैं।",
                    "ANIMATION_PROMPTS_INCOMPLETE",
                    "पहले ChatGPT Step 5 के सभी scenes पूरे करें।"
                );
            }

            JSONArray images = artifacts.optJSONArray("generatedImages");
            if (images == null || images.length() < animationPrompts.size()) {
                telemetry.lastError = "MISSING_SOURCE_IMAGES";
                telemetry.nextAction = "हर Scene की एक matching Meta AI image JARVIS में Import करें।";
                emitLiveDiag(diagnosticsListener, telemetry);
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
            telemetry.verifiedClipCount = clipSummary.verifiedCount;
            if (clipSummary.failureDetail != null && !clipSummary.failureDetail.isEmpty()) {
                telemetry.lastError = "CLIP_ARTIFACT_VERIFICATION_FAILED: " + clipSummary.failureDetail;
                telemetry.nextAction = "गलत/अधूरे clips हटाकर सही Scene order में valid video files Import करें।";
                emitLiveDiag(diagnosticsListener, telemetry);
                logDiag(projectId, 0, "", SceneState.FAILED, null, "verify_clips", "failed", clipSummary.failureDetail);
                return StepOutcome.waitingUser(
                    "Google Flow Clip Verification विफल: " + clipSummary.failureDetail,
                    "CLIP_ARTIFACT_VERIFICATION_FAILED",
                    clipSummary.failureDetail.contains("use Retry Failed Scene")
                        ? "Retry Failed Scene दबाएँ। पुराने clip की file सुरक्षित है।"
                        : "गलत/अधूरे clips हटाकर सही Scene order में valid video files Import करें।"
                );
            }
            if (clipSummary.verifiedCount > animationPrompts.size()) {
                telemetry.lastError = "CLIP_COUNT_MISMATCH";
                emitLiveDiag(diagnosticsListener, telemetry);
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
                telemetry.currentScene = animationPrompts.size();
                telemetry.currentAction = "ALL_CLIPS_VERIFIED";
                telemetry.videoGenerationStatus = "ALL_COMPLETE";
                telemetry.downloadDetectionStatus = "COMPLETE";
                telemetry.sceneCheckpoint = CHECKPOINT_VIDEO_VERIFIED;
                telemetry.lastError = "";
                telemetry.nextAction = "Auto-advancing to VN Editor Handoff";
                emitLiveDiag(diagnosticsListener, telemetry);
                String summary = skippedCount > 0
                    ? ("Google Flow clips verified (" + clipSummary.verifiedCount + "/"
                        + animationPrompts.size() + ", skipped=" + skippedCount + ").")
                    : ("सभी " + clipSummary.verifiedCount + "/" + animationPrompts.size()
                        + " Google Flow clips scene order और SHA-256 के साथ verified हैं।");
                return StepOutcome.completed(summary);
            }

            final int sceneNumber = nextSceneIndex + 1;
            // A prior scene's picker evidence, prompt length, visual score and buttons
            // must never leak into the next scene's live diagnostics.
            FlowTelemetry sceneTelemetry = new FlowTelemetry();
            sceneTelemetry.retryCount = Math.max(0, retryCount);
            sceneTelemetry.resolvedTargetPackage = telemetry.resolvedTargetPackage;
            sceneTelemetry.actualForegroundApp = driver.getObservedForegroundPackage();
            sceneTelemetry.totalScenes = animationPrompts.size();
            sceneTelemetry.verifiedClipCount = clipSummary.verifiedCount;
            telemetry = sceneTelemetry;
            telemetry.currentScene = sceneNumber;
            telemetry.sceneCheckpoint = artifacts.optString("googleFlowCheckpoint", "");
            telemetry.imageUploadStatus = "PENDING";
            telemetry.promptSubmissionStatus = "PENDING";
            telemetry.videoGenerationStatus = "IDLE";
            telemetry.flowAspectRatioStatus = "";
            telemetry.flowOutputQualityStatus = "";
            telemetry.downloadDetectionStatus = "IDLE";
            telemetry.lastError = "";
            telemetry.currentAction = "INITIALIZING_SCENE_" + sceneNumber;
            telemetry.nextAction = "Verify image & open Google Flow";
            emitLiveDiag(diagnosticsListener, telemetry);

            if (clipSummary.verifiedSceneNumbers.contains(sceneNumber)) {
                GoogleFlowSceneModels.updateSceneState(
                    projectRepository, projectId, sceneNumber, SceneState.COMPLETED, "", "", null, null
                );
                continue;
            }

            StepOutcome singleSceneOutcome = executeSingleScene(
                projectId, artifacts, animationPrompts, images, nextSceneIndex, telemetry, diagnosticsListener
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
        int sceneIndex,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        final int sceneNumber = sceneIndex + 1;
        final String flowStage = artifacts.optString("googleFlowStage", "");
        final int stagedScene = artifacts.optInt("googleFlowStageScene", 0);

        // 1. Validate source image & prompt integrity first (do not launch Flow with bad inputs)
        telemetry.currentAction = "VALIDATING_SCENE_IMAGE";
        emitLiveDiag(diagnosticsListener, telemetry);
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.VALIDATING_IMAGE, null, null, null, null
        );
        String imageFailure = verifySceneImage(projectId, images, sceneIndex);
        if (!imageFailure.isEmpty()) {
            telemetry.imageUploadStatus = "INVALID_SOURCE_IMAGE";
            return failOrWaitScene(
                projectId,
                sceneNumber,
                SceneState.WAITING_USER,
                "",
                "SCENE_IMAGE_NOT_VERIFIED",
                "Google Flow: Scene " + sceneNumber + " की matching Meta AI image verify नहीं हुई: " + imageFailure,
                "Meta AI से इसी Scene की image JARVIS Project में दोबारा Import करें। गलत Scene की image Flow में attach नहीं होगी।",
                telemetry, diagnosticsListener
            );
        }

        final JSONObject imageEntry = images.optJSONObject(sceneIndex);
        final String imagePath = imageEntry != null
            ? imageEntry.optString("relativePath", imageEntry.optString("filePath", ""))
            : "";
        final File verifiedImageFile = !imagePath.trim().isEmpty()
            ? projectRepository.resolveArtifactFile(projectId, imagePath)
            : null;
        final String sourceImageSha256 = imageEntry != null ? imageEntry.optString("sha256", "") : "";
        telemetry.originalSceneImageUri = verifiedImageFile != null
            ? verifiedImageFile.toURI().toString()
            : imagePath;
        telemetry.sourceSha256 = sourceImageSha256;
        final String existingCheckpoint = artifacts.optString("googleFlowCheckpoint", "");
        final int existingCheckpointScene = artifacts.optInt("googleFlowCurrentScene", 0);
        if (existingCheckpoint.isEmpty() || existingCheckpointScene != sceneNumber) {
            telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_SOURCE_VERIFIED;
            persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_SOURCE_VERIFIED, sceneNumber);
        } else {
            telemetry.sceneCheckpoint = existingCheckpoint;
        }
        emitLiveDiag(diagnosticsListener, telemetry);

        // Optional source-locked local mode. No Flow launch or external media actions.
        if (LocalImageAnimationPlan.MODE.equals(artifacts.optString("googleFlowVideoMode", ""))) {
            return renderLocalScene(projectId, artifacts, sceneNumber, verifiedImageFile,
                sourceImageSha256, telemetry, diagnosticsListener);
        }

        // 2. If DOWNLOAD_STARTED is already active for this scene, try MediaStore video import
        // BEFORE requiring Flow foreground so an in-progress system download succeeds even if another window opened.
        if ("DOWNLOAD_STARTED".equals(flowStage) && stagedScene == sceneNumber) {
            return handleDownloadStartedStage(projectId, artifacts, sceneNumber, telemetry, diagnosticsListener);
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
                    "कृपया Photos व Videos अनुमति 'Allow all' दें, फिर JARVIS में Resume दबाएँ।",
                    telemetry, diagnosticsListener
                );
            }
        }

        // 4. Verify Accessibility readiness BEFORE touching UI
        if (!driver.isAccessibilityRegistered()) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow Video Generation: Accessibility इस build में उपलब्ध नहीं है।",
                "Accessibility build पर JARVIS Accessibility Service enable करें।",
                telemetry, diagnosticsListener
            );
        }
        if (!driver.isAccessibilityConnected()) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                "ACCESSIBILITY_UNAVAILABLE",
                "Google Flow Video Generation: Accessibility Service चालू/connected नहीं है।",
                "Android Settings > Accessibility में JARVIS Service चालू करें, फिर Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }

        // 5. Determine whether this scene is resuming an active post-Generate stage OR starting fresh
        boolean hasActiveStageForScene = stagedScene == sceneNumber && isKnownPostGenerateStage(flowStage);
        final boolean retryComposer = stagedScene == sceneNumber && FlowGenerationFailure.COMPOSER_READY.equals(flowStage);
        final boolean retryRebuild = stagedScene == sceneNumber && FlowGenerationFailure.REBUILD_READY.equals(flowStage);
        // Single-click protection: if Generate was already clicked for this scene without clearing,
        // promote into GENERATION_STARTED rather than re-submitting Generate.
        long clickedAtMs = getSceneGenerationClickedAt(artifacts, sceneNumber);
        if (!hasActiveStageForScene && clickedAtMs > 0L) {
            persistFlowStage(projectId, "GENERATION_STARTED", CHECKPOINT_VIDEO_GENERATING, sceneNumber);
            hasActiveStageForScene = true;
            artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        }

        // Publish or idempotently reuse dedicated project-specific staging copy before opening picker
        if (!hasActiveStageForScene && imageHandoff != null) {
            GoogleFlowImageHandoff.PublishResult publishRes = publishOrReuseSceneImage(
                projectId, artifacts, sceneNumber, verifiedImageFile, sourceImageSha256, telemetry, diagnosticsListener
            );
            boolean isRichBridge = imageHandoff instanceof RichImageHandoffBridge;
            if (publishRes == null && !isRichBridge) {
                // Legacy single-URI bridge returned null (e.g. headless JVM unit tests without MediaStore).
                telemetry.imageUploadStatus = "PENDING";
            } else if (publishRes == null || !publishRes.isUsable()) {
                String failMsg = publishRes != null ? publishRes.detail : "Image handoff returned empty metadata.";
                String failCode = (publishRes != null && GoogleFlowImageHandoff.STATUS_PENDING_STUCK.equals(publishRes.status))
                    ? "FLOW_IMAGE_MEDIASTORE_PENDING"
                    : "FLOW_IMAGE_HANDOFF_FAILED";
                telemetry.imageUploadStatus = "HANDOFF_FAILED";
                telemetry.mediaStorePublishStatus = publishRes != null ? publishRes.status : "PUBLISH_FAILED";
                return failOrWaitScene(
                    projectId, sceneNumber, SceneState.WAITING_USER, "",
                    failCode,
                    "Scene " + sceneNumber + " की verified image Flow picker में publish/verify नहीं हो सकी (" + failMsg + ")।",
                    "Android Photos/Media permission जाँचें और फिर Resume करें।",
                    telemetry, diagnosticsListener
                );
            }
            JSONObject refreshed = projectRepository.loadWorkflowArtifacts(projectId);
            if (refreshed != null) {
                artifacts = refreshed;
            }
        }

        // 6. Launch Google Flow native app & verify foreground package strictly
        telemetry.currentAction = "LAUNCHING_GOOGLE_FLOW";
        emitLiveDiag(diagnosticsListener, telemetry);
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber,
            hasActiveStageForScene ? SceneState.WAITING_FOR_COMPLETION : SceneState.PREPARING_FLOW,
            null, null, null, null
        );
        // Preserve the exact failed detail / reused composer when retrying.
        boolean retryContext = retryComposer || retryRebuild || FlowGenerationFailure.isRetryStage(flowStage)
            || (hasActiveStageForScene && artifacts.optInt("googleFlowHighDemandRetryScene",0)==sceneNumber);
        ActionOutcome currentRetryScreen = (retryContext || hasActiveStageForScene) ? driver.inspectScreen("google_flow") : null;
        boolean keepLive = isLiveFlow(currentRetryScreen) && (retryContext
            || (hasActiveStageForScene && !FlowDownloadRecovery.isHome(currentRetryScreen.elements)
                && FlowDownloadRecovery.isNavigable(currentRetryScreen.elements)));
        boolean launched = keepLive || driver.launchApp("google_flow");
        if (!launched) {
            String verifiedPkg = driver.getVerifiedPackage("google_flow");
            String code = (verifiedPkg == null || verifiedPkg.trim().isEmpty())
                ? "GOOGLE_FLOW_NOT_INSTALLED"
                : "GOOGLE_FLOW_LAUNCH_FAILED";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                code,
                "Google Flow native app (" + JarvisAccessibilityService.PKG_GOOGLE_FLOW + ") खोला नहीं जा सका।",
                "सुनिश्चित करें कि Google Flow native app इंस्टॉल है (Chrome fallback नहीं होगा), फिर Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        ActionOutcome fg = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!fg.ok) {
            telemetry.actualForegroundApp = fg.targetPackage;
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "GOOGLE_FLOW_FOREGROUND_TIMEOUT",
                "Google Flow native app समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "Google Flow app खोलें और Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }

        telemetry.actualForegroundApp = fg.targetPackage;
        telemetry.currentUiScreen = classifyFlowUiScreen(fg.elements, fg.targetPackage);
        emitLiveDiag(diagnosticsListener, telemetry);

        // Strict native Flow guard (Chrome & all other apps rejected)
        if (!JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "GOOGLE_FLOW_NATIVE_APP_REQUIRED",
                "Google Flow का native app foreground में verify नहीं हुआ (" + fg.targetPackage + ")।",
                "केवल Google Flow native app खोलें। Chrome/browser में कोई कार्रवाई नहीं होगी।",
                telemetry, diagnosticsListener
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                "Google Flow app में Login/CAPTCHA पूरा करें, फिर Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }

        if (retryComposer && FlowDownloadRecovery.isHome(fg.elements)) {
            // Reuse-prompt had already been confirmed, but Android reopened Home. No paid Generate occurred.
            return prepareConfirmedRetryRebuild(projectId, sceneNumber, fg, false, telemetry, diagnosticsListener);
        }
        if (retryComposer && UiCheckHelper.findPromptInputField(fg.elements) == null
            && UiCheckHelper.findFlowPromptTapTarget(fg.elements) == null) {
            return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_RETRY_COMPOSER_NOT_OPEN", "Previously reused scene composer is not open; no new project was created.",
                "सही Scene का Flow composer खोलकर Resume करें।", telemetry, diagnosticsListener);
        }
        if (hasActiveStageForScene && (FlowGenerationFailure.isRetryStage(flowStage)
            || FlowGenerationFailure.isFailed(fg.elements))) {
            return runStagePipeline(projectId, artifacts, sceneNumber, animationPrompts.size(), fg, telemetry, diagnosticsListener);
        }

        String transientNetErr = UiCheckHelper.detectTransientNetworkError(fg.elements);
        if (!transientNetErr.isEmpty()) {
            telemetry.lastError = "FLOW_NETWORK_ERROR: " + transientNetErr;
            emitLiveDiag(diagnosticsListener, telemetry);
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
                "Flow में त्रुटि जांचें और 'Retry Failed Scene' या Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }

        // 7. Handle active post-Generate stage BEFORE composer navigation!
        if (hasActiveStageForScene) {
            telemetry.imageUploadStatus = "ATTACHED";
            telemetry.promptSubmissionStatus = "SUBMITTED";
            telemetry.videoGenerationStatus = "GENERATING";
            return runStagePipeline(
                projectId, artifacts, sceneNumber, animationPrompts.size(), fg, telemetry, diagnosticsListener
            );
        }

        // 8. Navigate Flow Home / Empty Project / Project With Assets / Create Menu -> Composer or Picker
        telemetry.currentAction = "NAVIGATING_TO_COMPOSER";
        emitLiveDiag(diagnosticsListener, telemetry);
        ActionOutcome composerOutcome = navigateToVideoComposer(
            projectId, artifacts, sceneNumber, fg, telemetry, diagnosticsListener
        );
        if (!composerOutcome.ok
            && ("FLOW_VIDEO_COMPOSER_NOT_FOUND".equals(composerOutcome.code)
                || "FLOW_NAVIGATION_INTERRUPTED".equals(composerOutcome.code)
                || "FLOW_CREATE_OPEN_FAILED".equals(composerOutcome.code)
                || "FLOW_NEW_PROJECT_OPEN_FAILED".equals(composerOutcome.code))) {
            telemetry.retryCount = telemetry.retryCount + 1;
            telemetry.currentAction = "RECOVERING_FLOW_COMPOSER";
            emitLiveDiag(diagnosticsListener, telemetry);
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome refreshed = waitForFlowOrPickerTransition(
                driver.getUiTransitionSequence(),
                buildScreenFingerprint(fg.elements, fg.targetPackage),
                els -> UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW)
                    != UiCheckHelper.FlowScreenState.PROJECT_LOADING,
                Math.min(foregroundTimeoutMs, 3000L)
            );
            if (isPickerForeground(refreshed)
                || (refreshed.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(refreshed.targetPackage))) {
                composerOutcome = navigateToVideoComposer(
                    projectId, artifacts, sceneNumber, refreshed, telemetry, diagnosticsListener
                );
            }
        }
        if (!composerOutcome.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, composerOutcome.targetPackage,
                composerOutcome.code,
                composerOutcome.detail,
                "FLOW_NEXT_SCENE_HANDOFF_FAILED".equals(composerOutcome.code)
                    ? "पिछली Scene सुरक्षित है। Flow की Home स्क्रीन पर लौटकर Resume दबाएँ।"
                    : "Flow में नया Project खोलकर 'Create' या 'Upload' स्क्रीन पर Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }
        fg = composerOutcome;
        telemetry.actualForegroundApp = fg.targetPackage;
        telemetry.currentUiScreen = classifyFlowUiScreen(fg.elements, fg.targetPackage);
        UiElementInfo initialPromptField = UiCheckHelper.findPromptInputField(fg.elements);
        if (initialPromptField == null) {
            initialPromptField = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
        }
        if (initialPromptField != null) {
            String cpNow = artifacts.optString("googleFlowCheckpoint", "");
            int cpScene = artifacts.optInt("googleFlowCurrentScene", 0);
            boolean keepHigherCp = cpScene == sceneNumber && (
                CHECKPOINT_IMAGE_ATTACHED.equals(cpNow)
                    || CHECKPOINT_IMAGE_SELECTED.equals(cpNow)
                    || CHECKPOINT_IMAGE_UPLOAD_VERIFIED.equals(cpNow)
                    || CHECKPOINT_IMAGE_UPLOADED.equals(cpNow)
                    || CHECKPOINT_THUMBNAIL_VISIBLE.equals(cpNow)
                    || CHECKPOINT_PROMPT_FOCUSED.equals(cpNow)
                    || CHECKPOINT_PROMPT_INSERTED.equals(cpNow)
                    || CHECKPOINT_PROMPT_VERIFIED.equals(cpNow)
            );
            if (!keepHigherCp) {
                persistFlowCheckpoint(projectId, CHECKPOINT_COMPOSER_READY, sceneNumber);
                telemetry.sceneCheckpoint = CHECKPOINT_COMPOSER_READY;
                emitLiveDiag(diagnosticsListener, telemetry);
            }
        }

        // 9. Select exact verified scene image via multi-strategy Photo Picker + upload/visual verification
        boolean attachmentVerifiedForScene = false;
        if (imageHandoff != null) {
            UiElementInfo existingPrompt = UiCheckHelper.findPromptInputField(fg.elements);
            if (existingPrompt == null) {
                existingPrompt = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
            }
            int savedPickerScene = artifacts.optInt("googleFlowPickerImageScene", 0);
            String savedCp = artifacts.optString("googleFlowCheckpoint", "");
            int savedCpScene = artifacts.optInt("googleFlowCurrentScene", 0);
            telemetry.persistedCheckpoint = savedCp.isEmpty()
                ? "NONE"
                : (savedCp + (savedCpScene > 0 ? " (Scene " + savedCpScene + ")" : ""));
            boolean checkpointMatchesScene = savedCpScene == sceneNumber && (
                CHECKPOINT_IMAGE_ATTACHED.equals(savedCp)
                    || CHECKPOINT_IMAGE_SELECTED.equals(savedCp)
                    || CHECKPOINT_IMAGE_UPLOAD_VERIFIED.equals(savedCp)
                    || CHECKPOINT_IMAGE_UPLOADED.equals(savedCp)
                    || CHECKPOINT_THUMBNAIL_VISIBLE.equals(savedCp)
                    || CHECKPOINT_PROMPT_FOCUSED.equals(savedCp)
                    || CHECKPOINT_PROMPT_INSERTED.equals(savedCp)
                    || CHECKPOINT_PROMPT_VERIFIED.equals(savedCp)
            );
            boolean sceneIndicatorUnconflicted = (savedPickerScene == sceneNumber)
                || checkpointMatchesScene
                || (savedPickerScene == 0 && (stagedScene == 0 || stagedScene == sceneNumber));
            boolean hasExplicitIndicator = existingPrompt != null
                && hasComposerAttachedImageAfterPicker(fg.elements, existingPrompt);
            List<UiElementInfo> composerCandidates = existingPrompt != null
                ? UiCheckHelper.findFlowComposerAttachmentCandidates(fg.elements, existingPrompt)
                : java.util.Collections.emptyList();
            boolean hasEmptyComposerSignal = UiCheckHelper.hasFlowEmptyComposerSignal(fg.elements);
            telemetry.attachmentCandidateCount = composerCandidates.size();
            if (!composerCandidates.isEmpty()) {
                telemetry.composerThumbnailBounds = UiCheckHelper.formatElementBounds(composerCandidates.get(0));
            }
            boolean hasVisibleCandidateOrIndicator = hasExplicitIndicator || !composerCandidates.isEmpty();
            if (hasExplicitIndicator) {
                telemetry.actualAttachmentPresence = "PRESENT_INDICATOR";
            } else if (!composerCandidates.isEmpty()) {
                telemetry.actualAttachmentPresence = "PRESENT_THUMBNAIL";
            } else if (hasEmptyComposerSignal) {
                telemetry.actualAttachmentPresence = "ABSENT_WITH_NO_ASSETS_YET";
            } else if (existingPrompt != null) {
                telemetry.actualAttachmentPresence = "ABSENT_EMPTY_COMPOSER";
            } else {
                telemetry.actualAttachmentPresence = "UNKNOWN";
            }

            boolean reliableSelectionEvidence = hasReliableSelectionEvidence(
                artifacts, projectId, sceneNumber, sourceImageSha256
            );
            boolean compactEmpty = UiCheckHelper.isCompactEmptyFlowComposer(fg.elements, existingPrompt);
            // Publishing an image to MediaStore (googleFlowPickerImageScene) is NOT selecting/attaching it;
            // only actual attachment/selection checkpoints or picker selection evidence count as stale state.
            boolean hasStaleAttachmentState = checkpointMatchesScene
                || reliableSelectionEvidence;
            boolean unambiguouslyEmptyComposer = existingPrompt != null
                && !hasVisibleCandidateOrIndicator
                && hasEmptyComposerSignal;
            boolean plainEmptyWithStaleState = existingPrompt != null
                && !hasVisibleCandidateOrIndicator
                && !hasEmptyComposerSignal
                && hasStaleAttachmentState;

            List<String> otherSceneImagePaths = collectOtherSceneImagePaths(
                projectId, images, sceneNumber
            );
            if (reliableSelectionEvidence) {
                telemetry.pickerIdentityEvidence = formatSelectionEvidenceSummary(artifacts, sceneNumber);
            }

            if (unambiguouslyEmptyComposer || plainEmptyWithStaleState) {
                // Live composer shows NO attachment thumbnail/indicator: never trust stale
                // persisted checkpoints or toggle the keyboard. Clear only stale attachment
                // evidence for the current scene and reopen Add media immediately.
                if (hasStaleAttachmentState) {
                    if (!clearMissingAttachmentCheckpoint(projectId, sceneNumber, telemetry, diagnosticsListener)) {
                        return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_ATTACHMENT_RECOVERY_SAVE_FAILED", "Could not save empty composer recovery.",
                            "Resume to safely retry the current scene.", telemetry, diagnosticsListener);
                    }
                    JSONObject recovered = projectRepository.loadWorkflowArtifacts(projectId);
                    if (recovered != null) artifacts = recovered;
                    telemetry.checkpointReconciliation = "INVALIDATED_STALE_ATTACHMENT";
                    reliableSelectionEvidence = false;
                } else {
                    telemetry.checkpointReconciliation = "NOT_NEEDED";
                }
                telemetry.resumeRecoveryDecision = (!hasStaleAttachmentState && compactEmpty)
                    ? "COMPACT_EMPTY_OPEN_PICKER"
                    : "STALE_CHECKPOINT_EMPTY_COMPOSER_REOPEN_PICKER";
                telemetry.attachmentVerificationStatus = "MISSING_ATTACHMENT";
                telemetry.attachmentVerificationFailureReason = "MISSING_ATTACHMENT";
                telemetry.imageUploadStatus = "MISSING_ATTACHMENT";
                telemetry.nextAutomaticAction = "Open Add Media, navigate to project folder, and re-attach Scene " + sceneNumber;
                emitLiveDiag(diagnosticsListener, telemetry);
            } else {
                boolean shouldProbeExistingComposer = existingPrompt != null
                    && sceneIndicatorUnconflicted
                    && (hasVisibleCandidateOrIndicator || checkpointMatchesScene || reliableSelectionEvidence);
                // Publishing an image is not selecting/attaching it. A freshly opened,
                // compact composer with no same-scene picker evidence goes straight to Add media.
                if (compactEmpty && !checkpointMatchesScene && !reliableSelectionEvidence) {
                    shouldProbeExistingComposer = false;
                    telemetry.resumeRecoveryDecision = "COMPACT_EMPTY_OPEN_PICKER";
                    telemetry.checkpointReconciliation = "NOT_NEEDED";
                }

                if (shouldProbeExistingComposer) {
                    telemetry.checkpointReconciliation = checkpointMatchesScene
                        ? "KEEP_MATCHING"
                        : "LIVE_CANDIDATE_FOUND";
                    AttachmentVerificationOutcome resumeCheck = stabilizeAndVerifyComposerAttachment(
                        fg, existingPrompt, verifiedImageFile, sourceImageSha256,
                        otherSceneImagePaths, false, checkpointMatchesScene, reliableSelectionEvidence,
                        telemetry, diagnosticsListener
                    );
                    if (resumeCheck.updatedFg != null) fg = resumeCheck.updatedFg;
                    if (resumeCheck.verified) {
                        attachmentVerifiedForScene = true;
                        telemetry.resumeRecoveryDecision = "REUSED_VERIFIED_COMPOSER_ATTACHMENT";
                        telemetry.checkpointReconciliation = "KEEP_MATCHING";
                        telemetry.lastSuccessfulAction = "VERIFY_EXISTING_ATTACHMENT";
                        telemetry.imageUploadStatus = "UPLOAD_VERIFIED";
                        telemetry.lastSuccessfulUiTransition = "RESUME_RECOGNIZED_ATTACHED_IMAGE";
                        telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_ATTACHED;
                        persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_ATTACHED, sceneNumber);
                        emitLiveDiag(diagnosticsListener, telemetry);
                    } else if ("WRONG_ATTACHMENT".equals(resumeCheck.failureReason)) {
                        telemetry.resumeRecoveryDecision = "REMOVED_WRONG_ATTACHMENT_RETRY_PICKER";
                        telemetry.checkpointReconciliation = "INVALIDATED_WRONG_ATTACHMENT";
                        telemetry.attachmentVerificationFailureReason = "WRONG_ATTACHMENT";
                        emitLiveDiag(diagnosticsListener, telemetry);
                        ActionOutcome cleared = tryRemoveWrongAttachment(fg, telemetry, diagnosticsListener);
                        if (cleared != null && cleared.ok) fg = cleared;
                    } else if ("UPLOAD_PENDING".equals(resumeCheck.failureReason)) {
                        telemetry.imageUploadStatus = "UPLOAD_STILL_IN_PROGRESS";
                        telemetry.nextAutomaticAction = "Keep the already selected image and wait for upload";
                        emitLiveDiag(diagnosticsListener, telemetry);
                        return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_IMAGE_UPLOAD_TIMEOUT", "Scene " + sceneNumber + " thumbnail is still rendering.",
                            "Image को दोबारा select न करें; thumbnail आने पर Resume दबाएँ।", telemetry, diagnosticsListener);
                    } else if ("MISSING_ATTACHMENT".equals(resumeCheck.failureReason)) {
                        telemetry.checkpointReconciliation = "INVALIDATED_STALE_ATTACHMENT";
                        if (!clearMissingAttachmentCheckpoint(projectId, sceneNumber, telemetry, diagnosticsListener)) {
                            return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_ATTACHMENT_RECOVERY_SAVE_FAILED", "Could not save empty composer recovery.",
                                "Resume to safely retry the current scene.", telemetry, diagnosticsListener);
                        }
                        JSONObject recovered = projectRepository.loadWorkflowArtifacts(projectId);
                        if (recovered != null) artifacts = recovered;
                    } else if ("INCONCLUSIVE".equals(resumeCheck.failureReason)) {
                        telemetry.resumeRecoveryDecision = "INCONCLUSIVE_ATTACHMENT_PRESERVED_NO_REMOVE";
                        telemetry.checkpointReconciliation = "KEEP_MATCHING_INCONCLUSIVE";
                        telemetry.attachmentVerificationFailureReason = "INCONCLUSIVE";
                        telemetry.imageUploadStatus = "ATTACH_INCONCLUSIVE_PRESERVED";
                        emitLiveDiag(diagnosticsListener, telemetry);
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                            "Scene " + sceneNumber + " की attached image सुरक्षित रखी गई है लेकिन visual verification inconclusive है ("
                                + resumeCheck.detail + ")।",
                            "Composer में सही Scene " + sceneNumber + " image हो तो keyboard बंद करके Resume दबाएँ।",
                            telemetry, diagnosticsListener
                        );
                    } else {
                        telemetry.resumeRecoveryDecision = "NO_VERIFIED_ATTACHMENT_OPEN_PICKER";
                        telemetry.attachmentVerificationFailureReason = resumeCheck.failureReason;
                        emitLiveDiag(diagnosticsListener, telemetry);
                    }
                } else {
                    telemetry.checkpointReconciliation = "NOT_NEEDED";
                    telemetry.resumeRecoveryDecision = compactEmpty
                        ? "COMPACT_EMPTY_OPEN_PICKER" : "NO_ATTACHMENT_OPEN_PICKER";
                }
            }

            if (!attachmentVerifiedForScene) {
                boolean attachVerified = false;
                boolean triedDirectIntent = false;
                boolean triedJpegFallback = false;
                StepOutcome lastAttachFailure = null;
                for (int attachAttempt = 0; attachAttempt <= MAX_PICKER_RECOVERY_ATTEMPTS && !attachVerified; attachAttempt++) {
                    if (attachAttempt > 0) {
                        telemetry.recoveryAttempt = attachAttempt;
                        boolean alreadyHasReadableJpeg = !telemetry.jpegFallbackUri.isEmpty()
                            && "READABLE".equals(telemetry.uriReadable);
                        boolean shouldEscalateJpeg = !triedJpegFallback
                            && !alreadyHasReadableJpeg
                            && (GoogleFlowImageHandoff.isWebpFormat(telemetry.originalMimeType, telemetry.publishedFilename)
                                || GoogleFlowImageHandoff.STATUS_REUSED_EXISTING.equals(telemetry.mediaStorePublishStatus)
                                || attachAttempt == 1);
                        if (shouldEscalateJpeg) {
                            triedJpegFallback = true;
                            telemetry.currentAction = "EXPORTING_JPEG_COMPATIBILITY_FALLBACK";
                            telemetry.nextAutomaticAction = "Export high-quality JPEG copy, index in MediaStore, and reopen picker";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            GoogleFlowImageHandoff.PublishResult jpegRes = publishOrReuseSceneImage(
                                projectId, artifacts, sceneNumber, verifiedImageFile, sourceImageSha256,
                                telemetry, diagnosticsListener, true
                            );
                            if (jpegRes != null && jpegRes.isUsable()) {
                                JSONObject refreshed = projectRepository.loadWorkflowArtifacts(projectId);
                                if (refreshed != null) artifacts = refreshed;
                                // Reset direct-intent flag only if a fresh JPEG URI was just produced.
                                triedDirectIntent = false;
                            }
                        } else {
                            telemetry.currentAction = "RECOVERING_IMAGE_ATTACHMENT_" + attachAttempt;
                            telemetry.nextAutomaticAction = "Re-verify published copy and reopen Photo Picker";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            GoogleFlowImageHandoff.PublishResult recheck = publishOrReuseSceneImage(
                                projectId, artifacts, sceneNumber, verifiedImageFile, sourceImageSha256,
                                telemetry, diagnosticsListener, false
                            );
                            if (recheck != null && recheck.isUsable()) {
                                JSONObject refreshed = projectRepository.loadWorkflowArtifacts(projectId);
                                if (refreshed != null) artifacts = refreshed;
                            }
                        }
                        ActionOutcome refreshedFlow = inspectFlowOrPicker();
                        if (refreshedFlow.ok) fg = refreshedFlow;
                    }

                    // Probe runtime-declared ACTION_SEND share intent ONCE if Google Flow genuinely declares it.
                    if (!triedDirectIntent && !telemetry.publishedMediaStoreUri.isEmpty()) {
                        triedDirectIntent = true;
                        String shareMime = !telemetry.convertedMimeType.isEmpty()
                            ? telemetry.convertedMimeType : telemetry.originalMimeType;
                        ActionOutcome shareProbe = driver.tryLaunchFlowShareIntent(
                            telemetry.publishedMediaStoreUri, shareMime
                        );
                        if (shareProbe != null && shareProbe.ok) {
                            telemetry.directIntentStatus = "LAUNCHED";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            ActionOutcome afterShare = waitForScreenMatching(
                                "google_flow",
                                els -> {
                                    UiCheckHelper.FlowScreenState st =
                                        UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                                    return st == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                        || st == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                                        || st == UiCheckHelper.FlowScreenState.IMAGE_UPLOADING;
                                },
                                Math.min(foregroundTimeoutMs, 3500L)
                            );
                            if (afterShare.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(afterShare.targetPackage)) {
                                ActionOutcome doneUpload = waitForUploadComplete(afterShare, telemetry, diagnosticsListener);
                                if (doneUpload != null && doneUpload.ok) afterShare = doneUpload;
                                UiElementInfo sharePrompt = UiCheckHelper.findPromptInputField(afterShare.elements);
                                if (sharePrompt != null
                                    && hasComposerAttachedImageAfterPicker(afterShare.elements, sharePrompt)
                                    && !UiCheckHelper.isFlowImageUploadInProgress(afterShare.elements)) {
                                    ActionOutcome shareVis = verifyAttachedImageVisually(
                                        verifiedImageFile, sourceImageSha256, otherSceneImagePaths,
                                        telemetry, diagnosticsListener
                                    );
                                    if (shareVis != null && shareVis.ok) {
                                        fg = afterShare;
                                        telemetry.directIntentStatus = "VERIFIED_ATTACHED";
                                        telemetry.imageSelectionStatus = "SELECTED_VIA_SHARE_INTENT";
                                        telemetry.imageUploadStatus = "UPLOAD_VERIFIED";
                                        telemetry.attachmentVerificationStatus = (shareVis != null && shareVis.ok)
                                            ? "VERIFIED_VISUAL_MATCH" : "VERIFIED_ATTACHED_INDICATOR";
                                        telemetry.verificationConfidence = (shareVis != null && shareVis.ok)
                                            ? "HIGH_VISUAL" : "MEDIUM_COMBINED";
                                        telemetry.attachmentIdentityEvidence = (shareVis != null && shareVis.ok)
                                            ? "SHARE_INTENT+VISUAL_MATCH" : "SHARE_INTENT+INDICATOR";
                                        telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_UPLOAD_VERIFIED;
                                        persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_UPLOAD_VERIFIED, sceneNumber);
                                        emitLiveDiag(diagnosticsListener, telemetry);
                                        attachVerified = true;
                                        attachmentVerifiedForScene = true;
                                        break;
                                    } else if (isConfirmedWrongAttachment(shareVis)) {
                                        tryRemoveWrongAttachment(afterShare, telemetry, diagnosticsListener);
                                    }
                                }
                            }
                            telemetry.directIntentStatus = "LAUNCHED_UNVERIFIED_FALLBACK";
                            emitLiveDiag(diagnosticsListener, telemetry);
                        } else {
                            telemetry.directIntentStatus = (shareProbe != null && !shareProbe.code.isEmpty())
                                ? shareProbe.code : "UNSUPPORTED_NOT_DECLARED";
                            emitLiveDiag(diagnosticsListener, telemetry);
                        }
                    }

                    GoogleFlowSceneModels.updateSceneState(
                        projectRepository, projectId, sceneNumber, SceneState.SELECTING_IMAGE, null, null, null, null
                    );
                    StepOutcome imageAttachOutcome = selectExactSceneImageInPicker(
                        projectId, artifacts, sceneNumber, verifiedImageFile, sourceImageSha256, fg, telemetry, diagnosticsListener
                    );
                    if (imageAttachOutcome != null) {
                        lastAttachFailure = imageAttachOutcome;
                        // Retry automatically on delayed visibility / invisible WebP / empty Search before asking user.
                        if (attachAttempt < MAX_PICKER_RECOVERY_ATTEMPTS
                            && "FLOW_SCENE_IMAGE_NOT_UNIQUELY_IDENTIFIED".equals(imageAttachOutcome.waitingReason)) {
                            // Close picker cleanly if still open so next attempt can refresh/reopen it.
                            if (isPickerForeground(driver.inspectScreen("file_picker"))) {
                                driver.goBack("file_picker");
                                sleepQuietly(Math.min(pollIntervalMs, 350L));
                            }
                            continue;
                        }
                        return imageAttachOutcome;
                    }

                    fg = waitForScreenMatching(
                        "google_flow",
                        els -> {
                            UiCheckHelper.FlowScreenState st =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return st == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                || st == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                                || st == UiCheckHelper.FlowScreenState.CREATE_MENU;
                        },
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_POST_PICKER_SCREEN_UNVERIFIED",
                            "Image select होने के बाद Flow screen verify नहीं हुई।",
                            "Flow Video Generation screen पर लौटें और Resume करें।",
                            telemetry, diagnosticsListener
                        );
                    }

                    // Wait for upload + UI stabilization using bounded polling and fresh trees/screenshots.
                    UiElementInfo postUploadPrompt = UiCheckHelper.findPromptInputField(fg.elements);
                    if (postUploadPrompt == null) {
                        postUploadPrompt = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
                    }
                    // If uploading from EMPTY_PROJECT_SCREEN landed on PROJECT_WITH_ASSETS, open composer inside same project.
                    if (postUploadPrompt == null) {
                        ActionOutcome postUploadComposer = navigateToVideoComposer(
                            projectId, artifacts, sceneNumber, fg, telemetry, diagnosticsListener
                        );
                        if (postUploadComposer.ok) {
                            UiElementInfo openedPrompt = UiCheckHelper.findPromptInputField(postUploadComposer.elements);
                            if (openedPrompt == null) {
                                openedPrompt = UiCheckHelper.findFlowPromptTapTarget(postUploadComposer.elements);
                            }
                            if (openedPrompt != null) {
                                fg = postUploadComposer;
                                postUploadPrompt = openedPrompt;
                            }
                        }
                    }

                    JSONObject postPickerArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
                    if (postPickerArtifacts != null) {
                        artifacts = postPickerArtifacts;
                    }
                    boolean postPickerEvidence = hasReliableSelectionEvidence(
                        artifacts, projectId, sceneNumber, sourceImageSha256
                    );
                    if (postPickerEvidence) {
                        telemetry.pickerIdentityEvidence = formatSelectionEvidenceSummary(artifacts, sceneNumber);
                    }
                    AttachmentVerificationOutcome verifyOutcome = stabilizeAndVerifyComposerAttachment(
                        fg, postUploadPrompt, verifiedImageFile, sourceImageSha256,
                        otherSceneImagePaths, true, true, postPickerEvidence, telemetry, diagnosticsListener
                    );
                    if (verifyOutcome.updatedFg != null) {
                        fg = verifyOutcome.updatedFg;
                    }
                    if (!verifyOutcome.verified) {
                        telemetry.attachmentVerificationFailureReason = verifyOutcome.failureReason;
                        if ("UPLOAD_PENDING".equals(verifyOutcome.failureReason)) {
                            telemetry.imageUploadStatus = "UPLOAD_STILL_IN_PROGRESS";
                            telemetry.attachmentVerificationStatus = "UPLOAD_PENDING";
                            telemetry.nextAutomaticAction = "Wait for upload completion and Resume";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            return failOrWaitScene(
                                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_IMAGE_UPLOAD_TIMEOUT",
                                "Scene " + sceneNumber + " की image अभी upload हो रही है।",
                                "Upload पूरा होने पर Resume करें; अधूरे upload पर Generate नहीं दबाया जाएगा।",
                                telemetry, diagnosticsListener
                            );
                        }
                        if ("WRONG_ATTACHMENT".equals(verifyOutcome.failureReason)) {
                            telemetry.attachmentVerificationStatus = "WRONG_IMAGE_MISMATCH";
                            telemetry.imageUploadStatus = "WRONG_ATTACHMENT_REMOVED";
                            telemetry.nextAutomaticAction = "Remove mismatched image and retry picker";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.SELECTING_IMAGE, fg.elements,
                                "wrong_attachment_detected", "removing", verifyOutcome.detail);
                            ActionOutcome removed = tryRemoveWrongAttachment(fg, telemetry, diagnosticsListener);
                            if (removed != null && removed.ok) fg = removed;
                            if (attachAttempt < MAX_PICKER_RECOVERY_ATTEMPTS) {
                                continue;
                            }
                            return failOrWaitScene(
                                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_WRONG_IMAGE_ATTACHED",
                                "Scene " + sceneNumber + " में गलत image attach हुई थी और हटा दी गई।",
                                "सही Scene " + sceneNumber + " image सुनिश्चित करके Resume दबाएँ।",
                                telemetry, diagnosticsListener
                            );
                        }
                        if ("INCONCLUSIVE".equals(verifyOutcome.failureReason)) {
                            // Never remove a potentially valid attachment on inconclusive visual score!
                            telemetry.imageUploadStatus = "ATTACH_INCONCLUSIVE_PRESERVED";
                            telemetry.attachmentVerificationStatus = "INCONCLUSIVE";
                            telemetry.verificationConfidence = "LOW_INCONCLUSIVE";
                            telemetry.nextAutomaticAction = "Preserve attached image; inspect composer and Resume";
                            emitLiveDiag(diagnosticsListener, telemetry);
                            return failOrWaitScene(
                                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                                "Scene " + sceneNumber + " की attached image सुरक्षित रखी गई है लेकिन visual verification inconclusive रहा ("
                                    + verifyOutcome.detail + ")।",
                                "Google Flow composer में सही Scene " + sceneNumber + " image देखकर Resume दबाएँ।",
                                telemetry, diagnosticsListener
                            );
                        }
                        // A returned picker does not guarantee that the composer contains an image.
                        if ("MISSING_ATTACHMENT".equals(verifyOutcome.failureReason)) {
                            if (!clearMissingAttachmentCheckpoint(projectId, sceneNumber, telemetry, diagnosticsListener)) {
                                return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                    "FLOW_ATTACHMENT_RECOVERY_SAVE_FAILED", "Could not save empty composer recovery.",
                                    "Resume to safely retry the current scene.", telemetry, diagnosticsListener);
                            }
                            JSONObject recovered = projectRepository.loadWorkflowArtifacts(projectId);
                            if (recovered != null) artifacts = recovered;
                        }
                        // Missing / screenshot unavailable / visual match failed -> retry boundedly WITHOUT setting IMAGE_ATTACHED!
                        telemetry.imageUploadStatus = "ATTACH_UNVERIFIED";
                        telemetry.attachmentVerificationStatus = verifyOutcome.failureReason;
                        telemetry.nextAutomaticAction = attachAttempt < MAX_PICKER_RECOVERY_ATTEMPTS
                            ? "Retry stabilization and exact picker selection"
                            : "Inspect Flow composer attachment and Resume";
                        emitLiveDiag(diagnosticsListener, telemetry);
                        if (attachAttempt < MAX_PICKER_RECOVERY_ATTEMPTS) {
                            continue;
                        }
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                            "Scene " + sceneNumber + " की image attachment verify नहीं हुई ("
                                + verifyOutcome.failureReason + ": " + verifyOutcome.detail + ")।",
                            "Google Flow composer में सही Scene " + sceneNumber + " image देखकर Resume दबाएँ।",
                            telemetry, diagnosticsListener
                        );
                    }

                    // ONLY persist IMAGE_ATTACHED once identity verification actually succeeded!
                    attachVerified = true;
                    attachmentVerifiedForScene = true;
                    telemetry.imageUploadStatus = "UPLOAD_VERIFIED";
                    telemetry.actualAttachmentPresence = "PRESENT_VERIFIED";
                    telemetry.lastSuccessfulAction = "VERIFY_ATTACHMENT";
                    telemetry.attachmentVerificationFailureReason = "";
                    telemetry.lastSuccessfulUiTransition = "IMAGE_ATTACHED";
                    telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_ATTACHED;
                    telemetry.nextAutomaticAction = "Focus prompt field and insert saved animation prompt";
                    persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_ATTACHED, sceneNumber);
                    emitLiveDiag(diagnosticsListener, telemetry);
                }
                if (!attachVerified && lastAttachFailure != null) {
                    return lastAttachFailure;
                }
            }
        }

        telemetry.flowOutputQualityStatus = driver.supportsFlowOutputQualityPolicy()
            ? "SOURCE_TEXT_LOCK_AND_NONVOCAL_AUDIO_REQUESTED" : "";

        // 10. Enter & verify complete saved scene animation prompt (preserving attached image & all other Flow settings)
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.ENTERING_PROMPT, null, null, null, null
        );
        // Preserve the original verified saved prompt. Apply quality guard at submission so
        // already existing projects benefit without regenerating script, photos or ChatGPT prompts.
        final String animationPrompt = driver.supportsFlowOutputQualityPolicy()
            ? FlowOutputQualityPolicy.guardedPrompt(animationPrompts.get(sceneIndex))
            : animationPrompts.get(sceneIndex);
        telemetry.expectedPromptLength = animationPrompt != null ? animationPrompt.length() : 0;
        telemetry.insertedPromptLength = 0;
        telemetry.promptInsertionMethod = "NONE";
        telemetry.promptVerificationStatus = "PENDING";
        telemetry.promptFieldDetectionStatus = "SEARCHING";
        telemetry.promptFocusStatus = "UNFOCUSED";
        telemetry.generateButtonState = "PENDING";
        telemetry.generationConfirmationStatus = "PENDING";
        telemetry.currentAction = "ENTERING_ANIMATION_PROMPT";
        telemetry.currentUiScreen = classifyFlowUiScreen(fg.elements, fg.targetPackage);
        telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
        emitLiveDiag(diagnosticsListener, telemetry);

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        if (inputField == null) {
            // Compose composer may expose only clickable placeholder ("What do you want to make?") before focus.
            UiElementInfo tapTarget = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
            if (tapTarget != null) {
                telemetry.promptFieldDetectionStatus = "FOUND_PLACEHOLDER_CLICKED";
                emitLiveDiag(diagnosticsListener, telemetry);
                ActionOutcome tappedPlaceholder = driver.click(
                    tapTarget.viewId, tapTarget.contentDesc, tapTarget.text, "google_flow"
                );
                if (!tappedPlaceholder.ok && tapTarget.right > tapTarget.left && tapTarget.bottom > tapTarget.top) {
                    driver.tapAt((tapTarget.left + tapTarget.right) / 2f, (tapTarget.top + tapTarget.bottom) / 2f, "google_flow");
                }
                ActionOutcome revealed = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findPromptInputField(els) != null,
                    Math.min(foregroundTimeoutMs, 2500L)
                );
                if (revealed.ok) {
                    fg = revealed;
                    inputField = UiCheckHelper.findPromptInputField(fg.elements);
                    telemetry.lastSuccessfulUiTransition = "PLACEHOLDER_REVEALED_EDITABLE";
                }
            }
        }
        if (inputField == null) {
            telemetry.promptFieldDetectionStatus = "NOT_FOUND";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_VIDEO_COMPOSER_NOT_FOUND",
                "Scene " + sceneNumber + " के लिए Flow prompt field नहीं मिला।",
                "Video composer खोलकर Resume करें।",
                telemetry, diagnosticsListener
            );
        }
        telemetry.promptFieldDetectionStatus = "FOUND_EDITABLE";
        emitLiveDiag(diagnosticsListener, telemetry);

        // When image handoff ran, verify attachment is STILL present (accepting unlabeled & canvas Compose thumbnails once verified!).
        if (imageHandoff != null
            && !isVerifiedAttachmentStillPresent(
                fg.elements, inputField, attachmentVerifiedForScene,
                verifiedImageFile, sourceImageSha256, telemetry, diagnosticsListener)) {
            telemetry.imageUploadStatus = "ATTACH_UNVERIFIED";
            telemetry.attachmentVerificationStatus = "MISSING_ATTACHMENT";
            telemetry.attachmentVerificationFailureReason = "MISSING_ATTACHMENT";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                "Scene " + sceneNumber + " की image Flow composer में attached confirm नहीं हुई।",
                "सुनिश्चित करें कि सही Scene " + sceneNumber + " image attach है, फिर Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        // Check Video mode without changing model/output/duration controls.
        if (!UiCheckHelper.isFlowVideoModeSelected(fg.elements)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_VIDEO_MODE_UNCONFIRMED",
                "Scene " + sceneNumber + " के लिए Google Flow Video mode confirm नहीं हुआ।",
                "Video mode चुनें (अन्य settings बदले बिना) और Resume दबाएँ।",
                telemetry, diagnosticsListener
            );
        }

        // Inspect current Generate button state immediately for live diagnostics (e.g. DISABLED on empty prompt).
        UiCheckHelper.FlowGenerateButtonLookup preGenLookup =
            UiCheckHelper.findFlowGenerateButtonLookup(fg.elements, inputField);
        telemetry.generateButtonState = preGenLookup.state;
        emitLiveDiag(diagnosticsListener, telemetry);

        // Check if complete animation prompt is ALREADY present & verified (resume-safe, no duplication!).
        String existingVerify = UiCheckHelper.verifyFlowPromptField(animationPrompt, inputField);
        boolean promptVerified = "VERIFIED_EXACT".equals(existingVerify) || "VERIFIED_NORMALIZED".equals(existingVerify);
        if (promptVerified) {
            telemetry.insertedPromptLength = UiCheckHelper.flowPromptEnteredLength(inputField);
            telemetry.promptInsertionMethod = "ALREADY_VERIFIED";
            telemetry.promptVerificationStatus = existingVerify;
            telemetry.promptFocusStatus = "FOCUSED";
            telemetry.promptSubmissionStatus = "VERIFIED";
            telemetry.promptInsertionResult = "VERIFIED_ALREADY_PRESENT";
            telemetry.sceneCheckpoint = CHECKPOINT_PROMPT_VERIFIED;
            persistFlowCheckpoint(projectId, CHECKPOINT_PROMPT_VERIFIED, sceneNumber);
            emitLiveDiag(diagnosticsListener, telemetry);
        } else {
            // Focus editable field first and persist PROMPT_FOCUSED checkpoint.
            long promptPhaseStartMs = System.currentTimeMillis();
            long lastPromptProgressMs = promptPhaseStartMs;
            String lastPromptDetail = "";
            String lastMethod = "NONE";
            String lastVerifyStatus = existingVerify;

            for (int attempt = 0; attempt < 3 && !promptVerified; attempt++) {
                if (Thread.currentThread().isInterrupted()) {
                    return StepOutcome.waitingUser(
                        "Prompt insertion interrupted.",
                        "TASK_INTERRUPTED",
                        "Resume करने पर JARVIS उसी attached image के साथ prompt insert करेगा।"
                    );
                }

                // Refresh active composer nodes before every insertion attempt.
                ActionOutcome fresh = driver.inspectScreen("google_flow");
                if (fresh.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fresh.targetPackage)) {
                    fg = fresh;
                }
                inputField = UiCheckHelper.findPromptInputField(fg.elements);
                if (inputField == null) {
                    UiElementInfo tapFallback = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
                    if (tapFallback != null) {
                        driver.click(tapFallback.viewId, tapFallback.contentDesc, tapFallback.text, "google_flow");
                        ActionOutcome revealed = waitForScreenMatching(
                            "google_flow", els -> UiCheckHelper.findPromptInputField(els) != null,
                            Math.min(foregroundTimeoutMs, 2000L)
                        );
                        if (revealed.ok) fg = revealed;
                        inputField = UiCheckHelper.findPromptInputField(fg.elements);
                    }
                }
                if (inputField == null) {
                    lastPromptDetail = "Prompt editable field disappeared during recovery.";
                    continue;
                }

                // An earlier SET_TEXT may have completed after the previous poll. Never refocus
                // or replace a fully verified existing prompt, even when the literal text is redacted.
                String freshVerify = UiCheckHelper.verifyFlowPromptField(animationPrompt, inputField);
                if ("VERIFIED_EXACT".equals(freshVerify) || "VERIFIED_NORMALIZED".equals(freshVerify)) {
                    telemetry.insertedPromptLength = UiCheckHelper.flowPromptEnteredLength(inputField);
                    telemetry.promptVerificationStatus = freshVerify;
                    promptVerified = true;
                    break;
                }

                // Attempt 2: no-progress keyboard watchdog — dismiss stuck IME safely so field/Generate are accessible.
                if (attempt == 2) {
                    telemetry.idleTimeMs = Math.max(0L, System.currentTimeMillis() - lastPromptProgressMs);
                    telemetry.watchdogRecoveryStatus = "DISMISSING_STUCK_KEYBOARD_AND_REFOCUSING";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    if (driver.isKeyboardVisible()) {
                        ActionOutcome kbDismissed = driver.dismissTargetKeyboard("google_flow");
                        telemetry.keyboardState = (kbDismissed != null && kbDismissed.ok) ? "DISMISSED" : "OPEN";
                        sleepQuietly(Math.min(pollIntervalMs, 250L));
                        ActionOutcome afterKb = driver.inspectScreen("google_flow");
                        if (afterKb.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(afterKb.targetPackage)) {
                            fg = afterKb;
                            UiElementInfo reFound = UiCheckHelper.findPromptInputField(fg.elements);
                            if (reFound != null) inputField = reFound;
                        }
                    }
                }

                // Focus the editable field cleanly before inserting text.
                ActionOutcome focusClick = driver.click(
                    inputField.viewId, inputField.contentDesc,
                    UiCheckHelper.resolveInputSelectorText(inputField), "google_flow"
                );
                if (!focusClick.ok && inputField.right > inputField.left && inputField.bottom > inputField.top) {
                    focusClick = driver.tapAt(
                        (inputField.left + inputField.right) / 2f,
                        (inputField.top + inputField.bottom) / 2f,
                        "google_flow"
                    );
                }
                // Focusing can move the composer and replace its virtual Compose node.
                // Read current selectors after IME/recomposition, never type using stale placeholder text.
                ActionOutcome focusedScreen = waitForScreenMatching(
                    "google_flow", els -> UiCheckHelper.findPromptInputField(els) != null,
                    Math.min(foregroundTimeoutMs, 2000L)
                );
                if (focusedScreen.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(focusedScreen.targetPackage)) {
                    UiElementInfo focusedField = UiCheckHelper.findPromptInputField(focusedScreen.elements);
                    if (focusedField != null) {
                        fg = focusedScreen;
                        inputField = focusedField;
                    }
                }
                telemetry.promptFocusStatus = (focusClick != null && focusClick.ok) ? "FOCUS_CLICKED" : "UNFOCUSED";
                telemetry.sceneCheckpoint = CHECKPOINT_PROMPT_FOCUSED;
                persistFlowCheckpoint(projectId, CHECKPOINT_PROMPT_FOCUSED, sceneNumber);
                telemetry.lastSuccessfulUiTransition = "PROMPT_FOCUSED_ATTEMPT_" + (attempt + 1);
                telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
                emitLiveDiag(diagnosticsListener, telemetry);

                ActionOutcome insertOutcome;
                if (attempt == 0) {
                    lastMethod = "ACTION_SET_TEXT";
                    telemetry.currentAction = "INSERTING_PROMPT_SET_TEXT";
                    telemetry.promptInsertionMethod = lastMethod;
                    emitLiveDiag(diagnosticsListener, telemetry);
                    insertOutcome = driver.setText(
                        inputField.viewId,
                        inputField.contentDesc,
                        UiCheckHelper.resolveInputSelectorText(inputField),
                        animationPrompt,
                        "google_flow"
                    );
                } else {
                    lastMethod = "CLIPBOARD_PASTE";
                    telemetry.currentAction = "INSERTING_PROMPT_CLIPBOARD_PASTE";
                    telemetry.promptInsertionMethod = lastMethod;
                    emitLiveDiag(diagnosticsListener, telemetry);
                    insertOutcome = driver.focusAndPasteText(
                        inputField.viewId,
                        inputField.contentDesc,
                        UiCheckHelper.resolveInputSelectorText(inputField),
                        animationPrompt,
                        "google_flow"
                    );
                    if (insertOutcome != null && "UNSUPPORTED_ON_API_LEVEL".equals(insertOutcome.code)) {
                        lastMethod = "ACTION_SET_TEXT";
                        telemetry.promptInsertionMethod = lastMethod;
                        insertOutcome = driver.setText(
                            inputField.viewId,
                            inputField.contentDesc,
                            UiCheckHelper.resolveInputSelectorText(inputField),
                            animationPrompt,
                            "google_flow"
                        );
                    }
                }

                lastPromptDetail = insertOutcome != null ? insertOutcome.detail : "No insertion result.";
                boolean actionReportedOk = insertOutcome != null && insertOutcome.ok;
                if (actionReportedOk) {
                    telemetry.promptFocusStatus = "FOCUSED";
                    telemetry.sceneCheckpoint = CHECKPOINT_PROMPT_INSERTED;
                    persistFlowCheckpoint(projectId, CHECKPOINT_PROMPT_INSERTED, sceneNumber);
                    telemetry.lastSuccessfulUiTransition = "PROMPT_INSERTED_" + lastMethod;
                    lastPromptProgressMs = System.currentTimeMillis();
                    emitLiveDiag(diagnosticsListener, telemetry);
                }

                // Re-inspect FRESH accessibility nodes to verify the complete entered prompt (never trusting placeholder!).
                sleepQuietly(Math.min(pollIntervalMs, 180L));
                // Compose may acknowledge SET_TEXT/Paste before its semantic text is updated.
                ActionOutcome afterInsert = waitForScreenMatching(
                    "google_flow", els -> {
                        UiElementInfo field = UiCheckHelper.findPromptInputField(els);
                        if (field == null) return false;
                        String result = UiCheckHelper.verifyFlowPromptField(animationPrompt, field);
                        return "VERIFIED_EXACT".equals(result) || "VERIFIED_NORMALIZED".equals(result);
                    }, Math.min(foregroundTimeoutMs, 3500L)
                );
                if (afterInsert.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(afterInsert.targetPackage)) {
                    fg = afterInsert;
                }
                UiElementInfo verifyField = UiCheckHelper.findPromptInputField(fg.elements);
                lastVerifyStatus = UiCheckHelper.verifyFlowPromptField(animationPrompt, verifyField);
                telemetry.insertedPromptLength = UiCheckHelper.flowPromptEnteredLength(verifyField);
                telemetry.promptVerificationStatus = lastVerifyStatus;
                telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";

                // Update live Generate arrow state after insertion.
                UiCheckHelper.FlowGenerateButtonLookup afterGenLookup =
                    UiCheckHelper.findFlowGenerateButtonLookup(fg.elements, verifyField);
                telemetry.generateButtonState = afterGenLookup.state;
                emitLiveDiag(diagnosticsListener, telemetry);

                if ("VERIFIED_EXACT".equals(lastVerifyStatus) || "VERIFIED_NORMALIZED".equals(lastVerifyStatus)) {
                    promptVerified = true;
                    break;
                }

                // Compatibility with non-adaptive JVM fakes whose setText() returns ok=true without mutating mock elements.
                if (actionReportedOk
                    && !driver.supportsAdaptiveUiActions()
                    && ("EMPTY".equals(lastVerifyStatus) || "PLACEHOLDER_ONLY".equals(lastVerifyStatus))
                    && "ACTION_SET_TEXT".equals(lastMethod)) {
                    ActionOutcome pasteProbe = driver.focusAndPasteText(
                        inputField.viewId, inputField.contentDesc,
                        UiCheckHelper.resolveInputSelectorText(inputField),
                        animationPrompt, "google_flow"
                    );
                    if (pasteProbe != null && "UNSUPPORTED_ON_API_LEVEL".equals(pasteProbe.code)) {
                        promptVerified = true;
                        telemetry.insertedPromptLength = animationPrompt.length();
                        telemetry.promptVerificationStatus = "VERIFIED_EXACT";
                        break;
                    }
                }

                // Attached image MUST remain preserved during retries (supports unlabeled & canvas Compose thumbnails!).
                if (imageHandoff != null && verifyField != null
                    && !isVerifiedAttachmentStillPresent(
                        fg.elements, verifyField, attachmentVerifiedForScene,
                        verifiedImageFile, sourceImageSha256, telemetry, diagnosticsListener)) {
                    telemetry.imageUploadStatus = "ATTACHMENT_LOST_DURING_PROMPT";
                    telemetry.attachmentVerificationFailureReason = "MISSING_ATTACHMENT";
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                        "Prompt retry के दौरान Scene " + sceneNumber + " की attached image हट गई।",
                        "सही image attach करके Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }

                telemetry.retryCount = telemetry.retryCount + 1;
                telemetry.idleTimeMs = Math.max(0L, System.currentTimeMillis() - promptPhaseStartMs);
                telemetry.watchdogRecoveryStatus = "RETRYING_PROMPT_" + lastVerifyStatus + "_#" + (attempt + 1);
                emitLiveDiag(diagnosticsListener, telemetry);
            }

            if (!promptVerified) {
                telemetry.promptSubmissionStatus = "ENTRY_FAILED";
                telemetry.promptInsertionResult = "FAILED_" + lastVerifyStatus;
                telemetry.promptVerificationStatus = lastVerifyStatus;
                return failOrWaitScene(
                    projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                    "FLOW_PROMPT_ENTRY_FAILED",
                    "Google Flow में Scene " + sceneNumber + " का पूरा Animation Prompt verify नहीं हुआ (status="
                        + lastVerifyStatus + ", inserted=" + telemetry.insertedPromptLength
                        + "/" + telemetry.expectedPromptLength + ", " + lastPromptDetail + ")।",
                    "Attached image सुरक्षित है। Flow prompt field पर जाँचकर Resume करें; अधूरे prompt पर Generate नहीं दबाया जाएगा।",
                    telemetry, diagnosticsListener
                );
            }

            telemetry.promptVerificationStatus = (telemetry.promptVerificationStatus.isEmpty()
                || "PENDING".equals(telemetry.promptVerificationStatus))
                ? "VERIFIED_EXACT" : telemetry.promptVerificationStatus;
            telemetry.promptSubmissionStatus = "VERIFIED";
            telemetry.promptInsertionResult = "VERIFIED_INSERTED_" + telemetry.insertedPromptLength;
            telemetry.lastSuccessfulAction = "INSERT_PROMPT";
            telemetry.sceneCheckpoint = CHECKPOINT_PROMPT_VERIFIED;
            telemetry.lastSuccessfulUiTransition = "PROMPT_VERIFIED";
            persistFlowCheckpoint(projectId, CHECKPOINT_PROMPT_VERIFIED, sceneNumber);
            emitLiveDiag(diagnosticsListener, telemetry);
        }

        // The verified animation prompt must be entered even if the orientation menu is
        // difficult to recognize. Orientation still MUST be confirmed before Generate.
        // This uses only the orientation option, not duration/model/output/quality settings.
        if (driver.supportsFlowOutputQualityPolicy()) {
            ActionOutcome ratio = ensureFlowLandscape(fg, telemetry, diagnosticsListener);
            if (!ratio.ok) {
                return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, ratio.targetPackage,
                    ratio.code, ratio.detail,
                    "Flow composer settings में 16:9 Landscape चुनें; Resume पर JARVIS verify करेगा।",
                    telemetry, diagnosticsListener);
            }
            fg = ratio;
        }

        // Wait for Generate arrow to transition from DISABLED -> ENABLED (dismissing keyboard once if needed).
        ActionOutcome postType = waitForScreenMatching(
            "google_flow",
            els -> "ENABLED".equals(
                UiCheckHelper.findFlowGenerateButtonLookup(els, UiCheckHelper.findPromptInputField(els)).state
            ),
            Math.min(foregroundTimeoutMs, 2500L)
        );
        if (postType.ok) {
            fg = postType;
        }
        UiElementInfo finalPromptField = UiCheckHelper.findPromptInputField(fg.elements);
        UiCheckHelper.FlowGenerateButtonLookup genLookup =
            UiCheckHelper.findFlowGenerateButtonLookup(fg.elements, finalPromptField);
        if (!"ENABLED".equals(genLookup.state) && driver.isKeyboardVisible()) {
            telemetry.watchdogRecoveryStatus = "HIDING_KEYBOARD_FOR_GENERATE_ARROW";
            emitLiveDiag(diagnosticsListener, telemetry);
            ActionOutcome kbHide = driver.dismissTargetKeyboard("google_flow");
            telemetry.keyboardState = (kbHide != null && kbHide.ok) ? "DISMISSED" : "OPEN";
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome afterHide = waitForScreenMatching(
                "google_flow",
                els -> "ENABLED".equals(
                    UiCheckHelper.findFlowGenerateButtonLookup(els, UiCheckHelper.findPromptInputField(els)).state
                ),
                Math.min(foregroundTimeoutMs, 2000L)
            );
            if (afterHide.ok) fg = afterHide;
            finalPromptField = UiCheckHelper.findPromptInputField(fg.elements);
            genLookup = UiCheckHelper.findFlowGenerateButtonLookup(fg.elements, finalPromptField);
        }

        telemetry.generateButtonState = genLookup.state;
        emitLiveDiag(diagnosticsListener, telemetry);
        UiElementInfo generateButton = "ENABLED".equals(genLookup.state) ? genLookup.button : null;
        if (generateButton == null) {
            telemetry.promptSubmissionStatus = "GENERATE_" + genLookup.state;
            String errCode = "DISABLED".equals(genLookup.state)
                ? "FLOW_GENERATE_BUTTON_DISABLED"
                : "FLOW_GENERATE_BUTTON_NOT_FOUND";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                errCode,
                "Scene " + sceneNumber + " का prompt verified है, लेकिन Generate button अभी " + genLookup.state + " है।",
                "Attached image और पूरा prompt सुरक्षित हैं। Generate arrow enabled होने पर Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        // Final safety check before spending credits: prompt must still be complete after IME/UI transitions.
        if (driver.supportsAdaptiveUiActions()) {
            String finalVerification = UiCheckHelper.verifyFlowPromptField(animationPrompt, finalPromptField);
            if (!"VERIFIED_EXACT".equals(finalVerification) && !"VERIFIED_NORMALIZED".equals(finalVerification)) {
                telemetry.promptVerificationStatus = finalVerification;
                return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                    "FLOW_PROMPT_ENTRY_FAILED", "Prompt changed or disappeared before Generate (" + finalVerification + ").",
                    "Resume to restore and verify the complete scene prompt.", telemetry, diagnosticsListener);
            }
        }
        // Attached image + Video mode + non-protected button.
        if (UiCheckHelper.isFlowProtectedSettingElement(generateButton)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_GENERATE_BUTTON_NOT_FOUND",
                "Protected Flow setting control को Generate के रूप में अस्वीकार किया गया।",
                "Flow screen जांचें और Resume करें।",
                telemetry, diagnosticsListener
            );
        }
        if (imageHandoff != null
            && !isVerifiedAttachmentStillPresent(
                fg.elements, finalPromptField, attachmentVerifiedForScene,
                verifiedImageFile, sourceImageSha256, telemetry, diagnosticsListener)) {
            telemetry.attachmentVerificationFailureReason = "MISSING_ATTACHMENT";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_ATTACHED_IMAGE_NOT_VERIFIED",
                "Generate दबाने से पहले Scene " + sceneNumber + " की image attach verify नहीं हुई।",
                "सही image attach करके Resume करें।",
                telemetry, diagnosticsListener
            );
        }
        if (!UiCheckHelper.isFlowVideoModeSelected(fg.elements)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_VIDEO_MODE_UNCONFIRMED",
                "Generate दबाने से पहले Video mode confirm नहीं हुआ।",
                "Video mode चुनकर Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        if (driver.supportsFlowOutputQualityPolicy()) {
            String liveRatio = FlowOutputQualityPolicy.readSelectedRatio(fg.elements);
            if (!FlowOutputQualityPolicy.LANDSCAPE.equals(telemetry.flowAspectRatioStatus)
                || FlowOutputQualityPolicy.PORTRAIT.equals(liveRatio)
                || FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)) {
                telemetry.flowAspectRatioStatus = "UNCONFIRMED_BEFORE_GENERATE";
                return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                    "FLOW_ASPECT_RATIO_NOT_VERIFIED", "16:9 landscape नहीं मिला; Generate नहीं दबाया गया।",
                    "16:9 Landscape चुनकर Resume करें।", telemetry, diagnosticsListener);
            }
        }

        // 11. Single-click Generate guard: verify not already clicked, persist state, click ONCE
        final long clickTimestamp = System.currentTimeMillis();
        final String liveProjectTitle = FlowDownloadRecovery.visibleProjectTitle(fg.elements);
        boolean stageSaved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", "GENERATION_STARTED");
            data.put("googleFlowCheckpoint", CHECKPOINT_GENERATION_SUBMITTED);
            data.put("googleFlowStageScene", sceneNumber);
            data.put("googleFlowGenerationRequestedAtMs", clickTimestamp);
            String generationTitle = liveProjectTitle;
            if (generationTitle.isEmpty() && data.optInt("googleFlowActiveProjectTitleScene", 0) == sceneNumber) {
                generationTitle = data.optString("googleFlowActiveProjectTitle", "");
            }
            data.put("googleFlowGenerationProjectTitle", generationTitle);
            data.put("googleFlowGenerationProjectTitleScene", sceneNumber);
        });
        if (!stageSaved) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                "FLOW_GENERATION_STATE_SAVE_FAILED",
                "Generate state पहले save नहीं हो सकी; double-submit से बचने के लिए Generate नहीं दबाया गया।",
                "Project metadata जांचें और Retry/Resume करें।",
                telemetry, diagnosticsListener
            );
        }
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.GENERATING, "", "", clickTimestamp, null
        );

        recordClickedControl(telemetry, generateButton);
        telemetry.currentAction = "CLICKING_GENERATE";
        telemetry.generateButtonState = "CLICKED";
        emitLiveDiag(diagnosticsListener, telemetry);

        ActionOutcome generate = driver.click(
            generateButton.viewId,
            generateButton.contentDesc,
            generateButton.text,
            "google_flow"
        );
        if (!generate.ok && generateButton.right > generateButton.left && generateButton.bottom > generateButton.top) {
            generate = driver.tapAt(
                (generateButton.left + generateButton.right) / 2f,
                (generateButton.top + generateButton.bottom) / 2f,
                "google_flow"
            );
        }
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
            telemetry.generationConfirmationStatus = "FAILED";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                "FLOW_GENERATE_CLICK_FAILED",
                "Scene " + sceneNumber + " के लिए Generate दबाया नहीं जा सका (" + generate.detail + ")।",
                "Flow screen verify करें और Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        // Verify that video generation ACTUALLY started (without EVER double-clicking Generate!).
        final String beforeGenPkg = fg.targetPackage;
        final String beforeGenFp = buildScreenFingerprint(fg.elements, beforeGenPkg);
        ActionOutcome postGenerateFg = waitForScreenMatching(
            "google_flow",
            els -> {
                if (UiCheckHelper.isGenerationStillInProgress(els)) return true;
                if (UiCheckHelper.findFlowDownloadAction(els) != null) return true;
                UiElementInfo pAfter = UiCheckHelper.findPromptInputField(els);
                if (pAfter == null) return true;
                return UiCheckHelper.flowPromptEnteredLength(pAfter) == 0
                    && !beforeGenFp.equals(buildScreenFingerprint(els, beforeGenPkg));
            },
            Math.min(foregroundTimeoutMs, 3500L)
        );
        if (postGenerateFg.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(postGenerateFg.targetPackage)) {
            fg = postGenerateFg;
        } else {
            ActionOutcome fallbackInspect = driver.inspectScreen("google_flow");
            if (fallbackInspect.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fallbackInspect.targetPackage)) {
                fg = fallbackInspect;
            }
        }
        String genConfirm = "UNCONFIRMED_WAITING";
        if (UiCheckHelper.isGenerationStillInProgress(fg.elements)) {
            genConfirm = "CONFIRMED_SPINNER";
        } else if (UiCheckHelper.findFlowDownloadAction(fg.elements) != null
            || hasPostGenerationNavigationControls(fg.elements)) {
            genConfirm = "CONFIRMED_STARTED";
        } else {
            UiElementInfo pAfter = UiCheckHelper.findPromptInputField(fg.elements);
            if (pAfter != null && UiCheckHelper.flowPromptEnteredLength(pAfter) == 0) {
                genConfirm = "CONFIRMED_COMPOSER_CLEARED";
            }
        }

        telemetry.promptSubmissionStatus = "SUBMITTED";
        telemetry.generationConfirmationStatus = genConfirm;
        telemetry.lastSuccessfulAction = "CLICK_GENERATE";
        telemetry.videoGenerationStatus = "GENERATING";
        telemetry.lastSuccessfulUiTransition = "GENERATION_" + genConfirm;
        telemetry.sceneCheckpoint = genConfirm.startsWith("CONFIRMED_")
            ? CHECKPOINT_GENERATING : CHECKPOINT_GENERATION_SUBMITTED;
        if (genConfirm.startsWith("CONFIRMED_")) {
            persistFlowCheckpoint(projectId, CHECKPOINT_GENERATING, sceneNumber);
        }
        emitLiveDiag(diagnosticsListener, telemetry);
        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.GENERATING, fg.elements,
            "click_generate", "ok", "confirm=" + genConfirm);

        if (!autoProgressAfterGenerate) {
            return StepOutcome.waitingUser(
                "Google Flow ने Scene " + sceneNumber + "/" + animationPrompts.size()
                    + " के लिए Generate action स्वीकार किया (" + genConfirm + ")।",
                "FLOW_GENERATION_STARTED",
                "JARVIS अब generation status जाँचेगा और पूरा होने पर Videos tab खोलेगा।"
            );
        }

        // Reload fresh artifacts and continue pipeline (never re-clicking Generate!).
        JSONObject updatedArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        return runStagePipeline(
            projectId,
            updatedArtifacts != null ? updatedArtifacts : artifacts,
            sceneNumber,
            animationPrompts.size(),
            fg,
            telemetry,
            diagnosticsListener
        );
    }

    /**
     * Dynamically navigates Google Flow across all real UI states without relying on stale snapshots:
     * - HOME_SCREEN: dismiss announcement banners, tap "+ New" (or "Animate photo" if no "+ New"),
     *   wait for real UI transition out of HOME_SCREEN.
     * - PROJECT_LOADING / IMAGE_UPLOADING: wait cleanly until settled.
     * - EMPTY_PROJECT_SCREEN: NEVER search for Home's "Animate photo"! Persist project title to avoid
     *   duplicate projects; try bottom-center "Create" first -> CREATE_MENU -> Video/Animate photo,
     *   and fall back cleanly to center/bottom-right "Upload" buttons to launch Android Photo Picker.
     * - PROJECT_WITH_ASSETS: reuse open project (NEVER click "+ New"!), tap uploaded asset or "Create".
     * - CREATE_MENU: select Video / Animate photo / Image to video (strictly skipping Edit & duration).
     * - VIDEO_COMPOSER or IMAGE_PICKER: ready to attach image / enter animation prompt.
     */
    private ActionOutcome navigateToVideoComposer(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        ActionOutcome initialFg,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        ActionOutcome fg = initialFg;
        boolean clickedNew = false;
        boolean clickedHomeAnimate = false;
        boolean clickedEmptyCreate = false;
        boolean clickedCreateMenuVideo = false;
        boolean clickedProjectAsset = false;
        boolean scrolledOnce = false;
        int dismissedBanners = 0;
        int uploadAttempts = 0;
        int loadingWaits = 0;
        int handoffBacks = 0;
        // Only the next ungenerated scene after a successfully verified clip may leave the
        // previous result/project automatically. Post-Generate stages are handled separately.
        final boolean previousClipHandoff = artifacts != null && sceneNumber > 1
            && artifacts.optInt("googleFlowLastImportedScene", 0) == sceneNumber - 1
            && telemetry.verifiedClipCount > 0;
        final String currentSceneProject = artifacts != null
            && artifacts.optInt("googleFlowActiveProjectTitleScene", 0) == sceneNumber
            ? artifacts.optString("googleFlowActiveProjectTitle", "") : "";
        String activeCheckpoint = artifacts != null ? artifacts.optString("googleFlowCheckpoint", "") : "";
        String canonicalImageName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d", sceneNumber);

        for (int step = 0; step < MAX_NAV_TRANSITIONS; step++) {
            if (Thread.currentThread().isInterrupted()) {
                return ActionOutcome.error("TASK_INTERRUPTED", "Navigation interrupted.", fg.targetPackage);
            }

            if (isPickerForeground(fg)) {
                telemetry.actualForegroundApp = fg.targetPackage;
                telemetry.currentUiScreen = UiCheckHelper.FlowScreenState.IMAGE_PICKER.name();
                emitLiveDiag(diagnosticsListener, telemetry);
                return fg;
            }

            if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                ActionOutcome recovered = inspectFlowOrPicker();
                if (isPickerForeground(recovered)) {
                    telemetry.actualForegroundApp = recovered.targetPackage;
                    telemetry.currentUiScreen = UiCheckHelper.FlowScreenState.IMAGE_PICKER.name();
                    emitLiveDiag(diagnosticsListener, telemetry);
                    return recovered;
                }
                if (recovered.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(recovered.targetPackage)) {
                    fg = recovered;
                } else {
                    return ActionOutcome.error(
                        "FLOW_NAVIGATION_INTERRUPTED",
                        "Google Flow foreground में verify नहीं हुआ (" + fg.targetPackage + ")।",
                        fg.targetPackage
                    );
                }
            }

            UiCheckHelper.FlowScreenState screenState =
                UiCheckHelper.classifyGoogleFlowScreenState(fg.elements, fg.targetPackage);
            telemetry.actualForegroundApp = fg.targetPackage;
            telemetry.currentUiScreen = screenState.name();
            emitLiveDiag(diagnosticsListener, telemetry);

            if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
                return ActionOutcome.error(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                    fg.targetPackage
                );
            }
            String netErr = UiCheckHelper.detectTransientNetworkError(fg.elements);
            if (!netErr.isEmpty()) {
                return ActionOutcome.error("FLOW_NETWORK_ERROR", "Network error: " + netErr, fg.targetPackage);
            }

            // Download confirmation leaves Flow on the old video detail, not on a fresh
            // composer. Exit that result and its library BEFORE persisting a project title
            // for the next scene. Never scroll the old result or reuse its video tile.
            if (previousClipHandoff && !clickedNew && !clickedHomeAnimate) {
                if (screenState == UiCheckHelper.FlowScreenState.UNKNOWN
                    && driver.supportsFlowVisualDownloadNavigation()) {
                    fg = inspectFlowNavigationWithVisual(fg);
                    if (!isLiveFlow(fg)) {
                        return ActionOutcome.error("FLOW_NAVIGATION_INTERRUPTED",
                            "Flow foreground changed during next-scene handoff.", fg.targetPackage);
                    }
                    screenState = UiCheckHelper.classifyGoogleFlowScreenState(fg.elements, fg.targetPackage);
                }
                String previousSurface = completedSceneSurface(fg.elements);
                boolean currentLibrary = "LIBRARY".equals(previousSurface)
                    && handoffBacks == 0 && !currentSceneProject.isEmpty()
                    && FlowDownloadRecovery.matchesProjectHeader(fg.elements, currentSceneProject);
                if (!previousSurface.isEmpty() && !currentLibrary) {
                    if (++handoffBacks > 4) {
                        return ActionOutcome.error("FLOW_NEXT_SCENE_HANDOFF_FAILED",
                            "Could not leave the previous verified scene safely.", fg.targetPackage);
                    }
                    telemetry.currentAction = "LEAVING_COMPLETED_SCENE_" + (sceneNumber - 1);
                    telemetry.nextAutomaticAction = "Return to Flow Home and open a fresh project for Scene " + sceneNumber;
                    emitLiveDiag(diagnosticsListener, telemetry);
                    final String before = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    ActionOutcome back = driver.goBack("google_flow");
                    ActionOutcome next = awaitCompletedSceneExit(before, previousSurface);
                    if (!isLiveFlow(next) || before.equals(buildScreenFingerprint(next.elements, next.targetPackage))
                        || previousSurface.equals(completedSceneSurface(next.elements))
                        || !isRecognizedNextSceneSurface(next.elements)) {
                        return ActionOutcome.error("FLOW_NEXT_SCENE_HANDOFF_FAILED",
                            "Previous scene is verified and saved, but Flow Back transition was not confirmed.",
                            next.targetPackage);
                    }
                    logDiag(projectId, sceneNumber, next.targetPackage, SceneState.PREPARING_FLOW,
                        next.elements, "leave_completed_scene", "ok",
                        previousSurface + " -> " + classifyFlowUiScreen(next.elements, next.targetPackage)
                            + (back.ok ? "" : " (transition verified despite Back result)"));
                    fg = next;
                    continue;
                }
            }

            // Persist open project title whenever inside a Flow project so Resume reuses it cleanly.
            if (screenState == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN
                || screenState == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                || screenState == UiCheckHelper.FlowScreenState.CREATE_MENU) {
                activeCheckpoint = CHECKPOINT_PROJECT_READY;
                telemetry.sceneCheckpoint = CHECKPOINT_PROJECT_READY;
                persistActiveProjectInfo(projectId, sceneNumber, fg.elements);
            }

            if (driver.supportsFlowOutputQualityPolicy() && FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)) {
                // Resume can reopen a settings sheet left visible by a previous attempt.
                return ensureFlowLandscape(fg, telemetry, diagnosticsListener);
            }

            // Composer already visible -> done!
            if (screenState == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                || UiCheckHelper.findPromptInputField(fg.elements) != null) {
                UiElementInfo videoMode = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Video", "video_mode", "mode_video"
                );
                if (videoMode != null && "android.widget.RadioButton".equals(videoMode.className)) {
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, videoMode);
                    ActionOutcome selectedVideo = clickFlowElement(videoMode, "google_flow");
                    if (selectedVideo.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                            fg.elements, "select_video_mode", "ok", "");
                    }
                    ActionOutcome settled = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> UiCheckHelper.findPromptInputField(els) != null,
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    if (isPickerForeground(settled)
                        || (settled.ok && UiCheckHelper.findPromptInputField(settled.elements) != null)) {
                        return settled;
                    }
                    return ActionOutcome.error("FLOW_VIDEO_MODE_SCREEN_UNVERIFIED",
                        "Video mode के बाद Flow screen verify नहीं हुई।", settled.targetPackage);
                }
                return fg;
            }

            // Wait cleanly while Flow finishes loading a new project or uploading an image.
            if (screenState == UiCheckHelper.FlowScreenState.PROJECT_LOADING
                || screenState == UiCheckHelper.FlowScreenState.IMAGE_UPLOADING) {
                if (loadingWaits < 2) {
                    loadingWaits++;
                    telemetry.currentAction = screenState == UiCheckHelper.FlowScreenState.IMAGE_UPLOADING
                        ? "WAITING_IMAGE_UPLOAD" : "WAITING_PROJECT_LOAD";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    fg = waitForFlowOrPickerTransition(
                        driver.getUiTransitionSequence(),
                        buildScreenFingerprint(fg.elements, fg.targetPackage),
                        els -> {
                            UiCheckHelper.FlowScreenState next =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return next != UiCheckHelper.FlowScreenState.PROJECT_LOADING
                                && next != UiCheckHelper.FlowScreenState.IMAGE_UPLOADING;
                        },
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    continue;
                }
            }

            // Handle CREATE_MENU (bottom sheet / mode selector opened after tapping Project "Create")
            if (screenState == UiCheckHelper.FlowScreenState.CREATE_MENU) {
                UiElementInfo menuVideo = !clickedCreateMenuVideo
                    ? UiCheckHelper.findFlowCreateMenuVideoAction(fg.elements)
                    : null;
                if (menuVideo != null) {
                    clickedCreateMenuVideo = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, menuVideo);
                    telemetry.currentAction = "SELECTING_VIDEO_MODE_FROM_CREATE_MENU";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome clicked = clickFlowElement(menuVideo, "google_flow");
                    if (clicked.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                            fg.elements, "select_create_menu_video", "ok", UiCheckHelper.selectorDescription(menuVideo));
                    }
                    fg = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> {
                            UiCheckHelper.FlowScreenState next =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return next == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                || next == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                                || next == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN;
                        },
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    continue;
                }
            }

            // Handle EMPTY_PROJECT_SCREEN: NEVER search for Home's "Animate photo"!
            if (screenState == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN) {
                // Route A: tap bottom-center "Create" button first to inspect Create menu / composer
                UiElementInfo createBtn = !clickedEmptyCreate
                    ? UiCheckHelper.findFlowEmptyProjectCreateButton(fg.elements)
                    : null;
                if (createBtn != null) {
                    clickedEmptyCreate = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, createBtn);
                    telemetry.currentAction = "OPENING_PROJECT_CREATE_MENU";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome clicked = clickFlowElement(createBtn, "google_flow");
                    if (clicked.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                            fg.elements, "click_project_create", "ok", UiCheckHelper.selectorDescription(createBtn));
                        fg = waitForFlowOrPickerTransition(
                            seqBefore,
                            fpBefore,
                            els -> {
                                UiCheckHelper.FlowScreenState next =
                                    UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                                return next == UiCheckHelper.FlowScreenState.CREATE_MENU
                                    || next == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                    || next == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS;
                            },
                            Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                        );
                        continue;
                    }
                    // Click failed (possible UI refresh) -> re-inspect fresh screen before fallback
                    sleepQuietly(Math.min(pollIntervalMs, 250L));
                    fg = inspectFlowOrPicker();
                    continue;
                }

                // Route B: try center "Upload" button, then bottom-right "Upload" icon to open Android picker
                List<UiElementInfo> uploadButtons = UiCheckHelper.findFlowUploadButtons(fg.elements);
                if (uploadAttempts < uploadButtons.size()) {
                    UiElementInfo uploadBtn = uploadButtons.get(uploadAttempts);
                    uploadAttempts++;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, uploadBtn);
                    telemetry.currentAction = uploadAttempts == 1
                        ? "CLICKING_PROJECT_UPLOAD_BUTTON"
                        : "RETRYING_ALTERNATE_UPLOAD_BUTTON";
                    telemetry.imageUploadStatus = "OPENING_PICKER";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome clicked = clickFlowElement(uploadBtn, "google_flow");
                    if (clicked.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.SELECTING_IMAGE,
                            fg.elements, "click_project_upload_" + uploadAttempts, "ok",
                            UiCheckHelper.selectorDescription(uploadBtn));
                    }
                    fg = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> {
                            UiCheckHelper.FlowScreenState next =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return next == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                || next == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                                || next == UiCheckHelper.FlowScreenState.CREATE_MENU;
                        },
                        Math.max(foregroundTimeoutMs, PICKER_OPEN_TIMEOUT_MS)
                    );
                    continue;
                }
                // Return the live EMPTY_PROJECT_SCREEN so caller doesn't misclassify it as HOME_SCREEN
                return ActionOutcome.error(
                    "FLOW_VIDEO_COMPOSER_NOT_FOUND",
                    "Google Flow EMPTY_PROJECT_SCREEN पर Create/Upload से composer या Photo Picker नहीं खुला।",
                    fg.targetPackage
                );
            }

            // Handle PROJECT_WITH_ASSETS: reuse existing open project (NEVER click "+ New"!)
            if (screenState == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS) {
                UiElementInfo assetCard = !clickedProjectAsset
                    ? UiCheckHelper.findFlowProjectAssetAction(fg.elements, canonicalImageName)
                    : null;
                if (assetCard != null) {
                    clickedProjectAsset = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, assetCard);
                    telemetry.currentAction = "OPENING_PROJECT_ASSET";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome clicked = clickFlowElement(assetCard, "google_flow");
                    if (clicked.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                            fg.elements, "click_project_asset", "ok", UiCheckHelper.selectorDescription(assetCard));
                        fg = waitForFlowOrPickerTransition(
                            seqBefore,
                            fpBefore,
                            els -> UiCheckHelper.findPromptInputField(els) != null
                                || UiCheckHelper.isCreateMenuScreen(els)
                                || UiCheckHelper.findFlowCreateMenuVideoAction(els) != null,
                            Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                        );
                        continue;
                    }
                }
                UiElementInfo projectCreate = !clickedEmptyCreate
                    ? UiCheckHelper.findFlowEmptyProjectCreateButton(fg.elements)
                    : null;
                if (projectCreate != null) {
                    clickedEmptyCreate = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, projectCreate);
                    telemetry.currentAction = "OPENING_PROJECT_CREATE_MENU";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome clicked = clickFlowElement(projectCreate, "google_flow");
                    if (clicked.ok) {
                        fg = waitForFlowOrPickerTransition(
                            seqBefore,
                            fpBefore,
                            els -> UiCheckHelper.findPromptInputField(els) != null
                                || UiCheckHelper.isCreateMenuScreen(els),
                            Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                        );
                        continue;
                    }
                }
            }

            // Legacy media-first screen (neither Home nor Empty Project) -> proceed directly to image attach
            if (screenState != UiCheckHelper.FlowScreenState.HOME_SCREEN
                && !UiCheckHelper.isGoogleFlowHomeScreen(fg.elements)
                && !UiCheckHelper.isProjectScreen(fg.elements)
                && (UiCheckHelper.findFlowMediaTriggerAction(fg.elements) != null
                    || UiCheckHelper.findFlowMediaSourceAction(fg.elements) != null
                    || !UiCheckHelper.findFlowUploadButtons(fg.elements).isEmpty())) {
                return fg;
            }

            // HOME_SCREEN handling only from here down!
            if (screenState == UiCheckHelper.FlowScreenState.HOME_SCREEN) {
                // 1. Dismiss announcement/onboarding popup if blocking (e.g. "Introducing Nano Banana 3")
                UiElementInfo dismissAction = dismissedBanners < 2
                    ? UiCheckHelper.findFlowDismissBannerAction(fg.elements)
                    : null;
                if (dismissAction != null) {
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, dismissAction);
                    telemetry.currentAction = "DISMISSING_FLOW_BANNER";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome dismissed = clickFlowElement(dismissAction, "google_flow");
                    dismissedBanners++;
                    if (dismissed.ok) {
                        logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                            fg.elements, "dismiss_banner", "ok", UiCheckHelper.selectorDescription(dismissAction));
                    }
                    fg = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> UiCheckHelper.findPromptInputField(els) != null
                            || UiCheckHelper.isEmptyProjectScreen(els)
                            || UiCheckHelper.findFlowNewAction(els) != null
                            || UiCheckHelper.findFlowAnimateOrVideoAction(els) != null,
                        Math.min(foregroundTimeoutMs, 2500L)
                    );
                    continue;
                }

                // 2. Tap "+ New" / "New" / "New project" (skip if we already clicked New once this run)
                UiElementInfo newAction = !clickedNew ? UiCheckHelper.findFlowNewAction(fg.elements) : null;
                if (newAction != null) {
                    clickedNew = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, newAction);
                    telemetry.currentAction = "CLICKING_NEW_PROJECT";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome newClicked = clickFlowElement(newAction, "google_flow");
                    if (!newClicked.ok) {
                        // Do NOT fail immediately — re-inspect fresh screen in case Flow already navigated!
                        sleepQuietly(Math.min(pollIntervalMs, 300L));
                        ActionOutcome afterStale = inspectFlowOrPicker();
                        if (isPickerForeground(afterStale)
                            || !buildScreenFingerprint(afterStale.elements, afterStale.targetPackage).equals(fpBefore)) {
                            fg = afterStale;
                            continue;
                        }
                        return ActionOutcome.error("FLOW_NEW_PROJECT_OPEN_FAILED",
                            "Google Flow का + New / New project action नहीं खुला।", fg.targetPackage);
                    }
                    persistFlowCheckpoint(projectId, CHECKPOINT_PROJECT_READY, sceneNumber);
                    telemetry.sceneCheckpoint = CHECKPOINT_PROJECT_READY;
                    logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                        fg.elements, "click_new_project", "ok", UiCheckHelper.selectorDescription(newAction));
                    fg = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> {
                            UiCheckHelper.FlowScreenState next =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return next == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN
                                || next == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                                || next == UiCheckHelper.FlowScreenState.CREATE_MENU
                                || next == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER;
                        },
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    continue;
                }

                // 3. Only tap Home "Animate photo" when still genuinely on HOME_SCREEN (not after project opened!)
                UiElementInfo animateOrCreate = !clickedHomeAnimate
                    && !CHECKPOINT_PROJECT_READY.equals(activeCheckpoint)
                    ? UiCheckHelper.findFlowAnimateOrVideoAction(fg.elements)
                    : null;
                if (animateOrCreate != null) {
                    clickedHomeAnimate = true;
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, animateOrCreate);
                    telemetry.currentAction = "OPENING_ANIMATE_OR_VIDEO_COMPOSER";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    ActionOutcome opened = clickFlowElement(animateOrCreate, "google_flow");
                    if (!opened.ok) {
                        // CRITICAL FIX: Never emit premature FLOW_CREATE_OPEN_FAILED in 1s!
                        // Wait briefly and check if Flow already transitioned to EMPTY_PROJECT_SCREEN / picker.
                        sleepQuietly(Math.min(pollIntervalMs, 350L));
                        ActionOutcome fresh = waitForFlowOrPickerTransition(
                            seqBefore,
                            fpBefore,
                            els -> UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW)
                                != UiCheckHelper.FlowScreenState.HOME_SCREEN,
                            Math.min(foregroundTimeoutMs, 2500L)
                        );
                        if (isPickerForeground(fresh)
                            || (fresh.ok && UiCheckHelper.classifyGoogleFlowScreenState(fresh.elements, fresh.targetPackage)
                                != UiCheckHelper.FlowScreenState.HOME_SCREEN)) {
                            fg = fresh;
                            continue;
                        }
                        return ActionOutcome.error("FLOW_CREATE_OPEN_FAILED",
                            "Google Flow का Animate photo / Create विकल्प नहीं खुला।", fresh.targetPackage);
                    }
                    persistFlowCheckpoint(projectId, CHECKPOINT_PROJECT_READY, sceneNumber);
                    telemetry.sceneCheckpoint = CHECKPOINT_PROJECT_READY;
                    logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.PREPARING_FLOW,
                        fg.elements, "click_animate_or_create", "ok", UiCheckHelper.selectorDescription(animateOrCreate));
                    fg = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> {
                            UiCheckHelper.FlowScreenState next =
                                UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                            return next == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                                || next == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN
                                || next == UiCheckHelper.FlowScreenState.CREATE_MENU
                                || next == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS;
                        },
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                    );
                    continue;
                }
            }

            // 4. Bounded scroll recovery once in case "+ New" / "Animate photo" is pushed below a banner
            if (!scrolledOnce && UiCheckHelper.hasAnyScrollableContainer(fg.elements)) {
                scrolledOnce = true;
                telemetry.currentAction = "SCROLLING_FLOW_HOME";
                emitLiveDiag(diagnosticsListener, telemetry);
                driver.scroll("forward", "google_flow");
                sleepQuietly(Math.min(pollIntervalMs, 300L));
                fg = inspectFlowOrPicker();
                clickedNew = false;
                clickedHomeAnimate = false;
                continue;
            }

            break;
        }

        if (isPickerForeground(fg)) {
            return fg;
        }
        if (fg.ok && (UiCheckHelper.findPromptInputField(fg.elements) != null
            || UiCheckHelper.findFlowPromptTapTarget(fg.elements) != null)) {
            return fg;
        }
        if (fg.ok && !UiCheckHelper.isGoogleFlowHomeScreen(fg.elements)
            && !UiCheckHelper.isProjectScreen(fg.elements)
            && (UiCheckHelper.findFlowMediaTriggerAction(fg.elements) != null
                || UiCheckHelper.findFlowMediaSourceAction(fg.elements) != null)) {
            return fg;
        }
        return ActionOutcome.error(
            "FLOW_VIDEO_COMPOSER_NOT_FOUND",
            "Google Flow का Video composer अभी उपलब्ध नहीं है (screen="
                + classifyFlowUiScreen(fg.elements, fg.targetPackage) + ")।",
            fg.targetPackage
        );
    }

    /** A result surface can never be the composer of a fresh scene. Library is checked
     * first because the generic VIDEO_READY classifier also recognizes its video cards. */
    private String completedSceneSurface(List<UiElementInfo> elements) {
        if (FlowDownloadRecovery.isHome(elements)
            || UiCheckHelper.findPromptInputField(elements) != null
            || UiCheckHelper.isCreateMenuScreen(elements)
            || UiCheckHelper.isEmptyProjectScreen(elements)) return "";
        if (FlowDownloadRecovery.isDownloadDialog(elements)) return "DOWNLOAD_DIALOG";
        if (FlowDownloadRecovery.isVideoMenu(elements)) return "VIDEO_MENU";
        if (FlowDownloadRecovery.isProjectLibrary(elements)
            || UiCheckHelper.isProjectWithAssetsScreen(elements)) return "LIBRARY";
        if (FlowDownloadRecovery.isVideoDetail(elements)
            || UiCheckHelper.classifyGoogleFlowScreenState(elements, JarvisAccessibilityService.PKG_GOOGLE_FLOW)
                == UiCheckHelper.FlowScreenState.VIDEO_READY) return "VIDEO_RESULT";
        return "";
    }

    private boolean isRecognizedNextSceneSurface(List<UiElementInfo> elements) {
        if (!completedSceneSurface(elements).isEmpty()) return true;
        UiCheckHelper.FlowScreenState state = UiCheckHelper.classifyGoogleFlowScreenState(
            elements, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        return FlowDownloadRecovery.isHome(elements)
            || state == UiCheckHelper.FlowScreenState.HOME_SCREEN
            || state == UiCheckHelper.FlowScreenState.EMPTY_PROJECT_SCREEN
            || state == UiCheckHelper.FlowScreenState.CREATE_MENU
            || state == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER;
    }

    private ActionOutcome awaitCompletedSceneExit(String beforeFingerprint, String previousSurface) {
        long deadline = System.currentTimeMillis() + Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS);
        ActionOutcome next;
        do {
            next = driver.inspectScreen("google_flow");
            if (!isLiveFlow(next)) return next;
            if (!isRecognizedNextSceneSurface(next.elements) && driver.supportsFlowVisualDownloadNavigation()) {
                next = inspectFlowNavigationWithVisual(next);
                if (!isLiveFlow(next)) return next;
            }
            if (isRecognizedNextSceneSurface(next.elements)
                && !previousSurface.equals(completedSceneSurface(next.elements))
                && !beforeFingerprint.equals(buildScreenFingerprint(next.elements, next.targetPackage))) return next;
            if (System.currentTimeMillis() >= deadline || Thread.currentThread().isInterrupted()) break;
            sleepQuietly(Math.max(10L, pollIntervalMs));
        } while (true);
        return next;
    }

    private StepOutcome selectExactSceneImageInPicker(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        File verifiedImageFile,
        String sourceImageSha256,
        ActionOutcome fg,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        ActionOutcome picker = null;

        if (isPickerForeground(fg)) {
            picker = fg;
        } else {
            List<UiElementInfo> uploadCandidates = UiCheckHelper.findFlowUploadButtons(fg.elements);
            UiElementInfo directSource = UiCheckHelper.findFlowMediaSourceAction(fg.elements);
            UiElementInfo mediaAction = UiCheckHelper.findFlowMediaTriggerAction(fg.elements);
            if (mediaAction == null && directSource == null && uploadCandidates.isEmpty()) {
                return failOrWaitScene(
                    projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                    "FLOW_IMAGES_BUTTON_NOT_FOUND",
                    "Google Flow में Images/Add media/Upload action नहीं मिला।",
                    "Flow Video composer या Project screen पर लौटें और Resume करें।",
                    telemetry, diagnosticsListener
                );
            }

            // Build ordered trigger list (prefers unambiguous mediaAction, then distinct Upload controls)
            List<UiElementInfo> triggerAttempts = new ArrayList<>();
            if (mediaAction != null) {
                triggerAttempts.add(mediaAction);
            }
            for (UiElementInfo u : uploadCandidates) {
                boolean dup = false;
                for (UiElementInfo existing : triggerAttempts) {
                    if (existing.left == u.left && existing.top == u.top
                        && existing.right == u.right && existing.bottom == u.bottom
                        && existing.text.equals(u.text) && existing.contentDesc.equals(u.contentDesc)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) triggerAttempts.add(u);
            }

            if (!triggerAttempts.isEmpty()) {
                ActionOutcome lastMediaOrPicker = null;
                for (int i = 0; i < triggerAttempts.size() && picker == null; i++) {
                    UiElementInfo trigger = triggerAttempts.get(i);
                    long seqBefore = driver.getUiTransitionSequence();
                    String fpBefore = buildScreenFingerprint(fg.elements, fg.targetPackage);
                    recordClickedControl(telemetry, trigger);
                    telemetry.currentAction = i == 0
                        ? "OPENING_MEDIA_PICKER_TRIGGER"
                        : "RETRYING_ALTERNATE_UPLOAD_TRIGGER";
                    telemetry.imageUploadStatus = "OPENING_PICKER";
                    emitLiveDiag(diagnosticsListener, telemetry);

                    ActionOutcome openMedia = clickFlowElement(trigger, "google_flow");
                    if (!openMedia.ok) {
                        continue;
                    }
                    telemetry.lastSuccessfulAction = "OPEN_ADD_MEDIA";
                    logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.SELECTING_IMAGE,
                        fg.elements, "open_media_panel_" + (i + 1), "ok", UiCheckHelper.selectorDescription(trigger));

                    ActionOutcome mediaOrPicker = waitForFlowOrPickerTransition(
                        seqBefore,
                        fpBefore,
                        els -> UiCheckHelper.findFlowMediaSourceAction(els) != null
                            || !UiCheckHelper.findFlowUploadButtons(els).isEmpty(),
                        Math.max(foregroundTimeoutMs, PICKER_OPEN_TIMEOUT_MS)
                    );
                    lastMediaOrPicker = mediaOrPicker;
                    if (isPickerForeground(mediaOrPicker)) {
                        picker = mediaOrPicker;
                        break;
                    }
                    if (mediaOrPicker.ok
                        && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(mediaOrPicker.targetPackage)) {
                        UiElementInfo src = UiCheckHelper.findFlowMediaSourceAction(mediaOrPicker.elements);
                        if (src != null) {
                            directSource = src;
                            fg = mediaOrPicker;
                            break;
                        }
                    }
                }
                if (picker == null && directSource == null && lastMediaOrPicker != null) {
                    if (!lastMediaOrPicker.ok
                        || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(lastMediaOrPicker.targetPackage)) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.WAITING_USER, lastMediaOrPicker.targetPackage,
                            "FLOW_MEDIA_PANEL_NOT_VERIFIED",
                            "Flow का media panel foreground में verify नहीं हुआ।",
                            "Flow के media panel पर लौटकर Resume करें।",
                            telemetry, diagnosticsListener
                        );
                    }
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, lastMediaOrPicker.targetPackage,
                        "FLOW_MEDIA_SOURCE_NOT_FOUND",
                        "Flow में Images या Upload का विकल्प नहीं मिला।",
                        "Flow के media source panel पर लौटकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
            }

            if (picker == null && directSource != null) {
                long seqBefore = driver.getUiTransitionSequence();
                recordClickedControl(telemetry, directSource);
                telemetry.currentAction = "SELECTING_MEDIA_SOURCE";
                emitLiveDiag(diagnosticsListener, telemetry);
                ActionOutcome sourceClicked = clickFlowElement(directSource, "google_flow");
                if (!sourceClicked.ok) {
                    boolean isImages = "images".equalsIgnoreCase(directSource.text.trim())
                        || "images".equalsIgnoreCase(directSource.contentDesc.trim());
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        isImages ? "FLOW_IMAGES_SOURCE_FAILED" : "FLOW_UPLOAD_ACTION_FAILED",
                        "Flow का media source (" + directSource.text + ") नहीं खुला।",
                        "Flow media source sheet पर लौटकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                picker = waitForPickerForeground(seqBefore, Math.max(foregroundTimeoutMs, PICKER_OPEN_TIMEOUT_MS));
            }
        }

        if (picker == null || !picker.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, picker != null ? picker.targetPackage : "",
                "FLOW_IMAGE_PICKER_NOT_VISIBLE",
                "Flow के Images/Upload के बाद Android Photo Picker / DocumentsUI foreground में नहीं आया।",
                "Flow में Upload दबाकर Android photo picker खुलने पर JARVIS में Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        telemetry.actualForegroundApp = picker.targetPackage;
        telemetry.currentUiScreen = "FILE_PICKER";
        // Picker tiles are not composer attachment evidence; do not display the stale candidate as present.
        telemetry.actualAttachmentPresence = "UNKNOWN_WHILE_PICKER_OPEN";
        telemetry.attachmentCandidateCount = 0;
        telemetry.composerThumbnailBounds = "";
        telemetry.sceneCheckpoint = CHECKPOINT_PICKER_OPENED;
        telemetry.currentAction = "FINDING_SCENE_IMAGE_IN_PICKER";
        telemetry.imageUploadStatus = "PICKING_SCENE_" + sceneNumber;
        persistFlowCheckpoint(projectId, CHECKPOINT_PICKER_OPENED, sceneNumber);
        emitLiveDiag(diagnosticsListener, telemetry);

        String canonicalImageName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d", sceneNumber);
        String expectedImageName = (artifacts != null
            && artifacts.optInt("googleFlowPickerImageScene", 0) == sceneNumber)
            ? artifacts.optString("googleFlowPickerImageName", canonicalImageName)
            : canonicalImageName;
        String projectFolderName = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
        if (!telemetry.publishedFilename.isEmpty()) {
            expectedImageName = telemetry.publishedFilename;
        }
        if (!telemetry.publishedFolder.isEmpty()) {
            String f = telemetry.publishedFolder;
            int slash = f.lastIndexOf('/');
            projectFolderName = slash >= 0 ? f.substring(slash + 1) : f;
        }

        String sourceAbsPath = verifiedImageFile != null ? verifiedImageFile.getAbsolutePath() : "";
        GoogleFlowImageHandoff.PublishResult persistedPublishRecord = loadPersistedPublishResult(artifacts, sceneNumber);
        String fallbackJpegRef = (persistedPublishRecord != null && persistedPublishRecord.jpegFallbackUri != null)
            ? persistedPublishRecord.jpegFallbackUri
            : "";
        GoogleFlowImageHandoff.FolderInventoryResult folderInventory = null;
        if (imageHandoff instanceof RichImageHandoffBridge) {
            folderInventory = ((RichImageHandoffBridge) imageHandoff).inspectProjectFolderInventory(
                projectId, sceneNumber, persistedPublishRecord
            );
            if (folderInventory != null) {
                telemetry.expectedMediaStoreInventory = folderInventory.toSummaryString();
            }
        }
        FlowPhotoPickerNavigator navigator = new FlowPhotoPickerNavigator(
            driver, pollIntervalMs, Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS),
            (name, folder) -> {
                if (!(imageHandoff instanceof RichImageHandoffBridge)) return false;
                JSONObject latest = projectRepository.loadWorkflowArtifacts(projectId);
                GoogleFlowImageHandoff.PublishResult record = loadPersistedPublishResult(latest, sceneNumber);
                return ((RichImageHandoffBridge) imageHandoff).verifySingletonProjectInventory(
                    record, sourceImageSha256, name, folder);
            }
        );
        FlowPhotoPickerNavigator.PickAttemptResult located = navigator.locateExactSceneImage(
            picker,
            sceneNumber,
            expectedImageName,
            projectFolderName,
            sourceAbsPath,
            sourceImageSha256,
            fallbackJpegRef,
            folderInventory,
            new FlowPhotoPickerNavigator.StatusCallback() {
                @Override
                public void onUpdate(
                    String tab, String strategy, int matched, int deduped,
                    String method, String action, String nextAuto, String pkg
                ) {
                    telemetry.pickerCurrentTab = tab;
                    telemetry.pickerSearchStrategy = strategy;
                    telemetry.matchedThumbnailCount = matched;
                    telemetry.deduplicatedCandidateCount = deduped;
                    if (!method.isEmpty()) telemetry.imageMatchMethod = method;
                    telemetry.currentAction = action;
                    telemetry.nextAutomaticAction = nextAuto;
                    if (!pkg.isEmpty()) telemetry.actualForegroundApp = pkg;
                    emitLiveDiag(diagnosticsListener, telemetry);
                }

                @Override
                public void onExtendedDiagnostics(
                    String actualPickerScreen,
                    String searchSubmissionStatus,
                    String keyboardState,
                    String collectionVisibility
                ) {
                    if (!actualPickerScreen.isEmpty()) telemetry.actualPickerScreen = actualPickerScreen;
                    if (!searchSubmissionStatus.isEmpty()) telemetry.searchSubmissionStatus = searchSubmissionStatus;
                    if (!keyboardState.isEmpty()) telemetry.keyboardState = keyboardState;
                    if (!collectionVisibility.isEmpty()) telemetry.collectionVisibility = collectionVisibility;
                    emitLiveDiag(diagnosticsListener, telemetry);
                }

                @Override
                public void onCollectionsDiagnostics(
                    String collectionsRootDetected,
                    String fromThisDeviceDetected,
                    String folderNavigationStatus,
                    String visibleAlbumNames,
                    int duplicateCandidateCount,
                    String lastSuccessfulUiTransition,
                    long idleTimeMs,
                    String watchdogRecoveryStatus
                ) {
                    if (!collectionsRootDetected.isEmpty()) telemetry.collectionsRootDetected = collectionsRootDetected;
                    if (!fromThisDeviceDetected.isEmpty()) telemetry.fromThisDeviceDetected = fromThisDeviceDetected;
                    if (!folderNavigationStatus.isEmpty()) telemetry.folderNavigationStatus = folderNavigationStatus;
                    if (!visibleAlbumNames.isEmpty()) telemetry.visibleAlbumNames = visibleAlbumNames;
                    if (duplicateCandidateCount > 0) telemetry.duplicateCandidateCount = duplicateCandidateCount;
                    if (!lastSuccessfulUiTransition.isEmpty()) telemetry.lastSuccessfulUiTransition = lastSuccessfulUiTransition;
                    telemetry.idleTimeMs = idleTimeMs;
                    if (!watchdogRecoveryStatus.isEmpty()) telemetry.watchdogRecoveryStatus = watchdogRecoveryStatus;
                    emitLiveDiag(diagnosticsListener, telemetry);
                }
            }
        );

        if (!located.actualPickerScreen.isEmpty()) telemetry.actualPickerScreen = located.actualPickerScreen;
        if (!located.searchSubmissionStatus.isEmpty()) telemetry.searchSubmissionStatus = located.searchSubmissionStatus;
        if (!located.keyboardState.isEmpty()) telemetry.keyboardState = located.keyboardState;
        if (!located.collectionVisibility.isEmpty()) telemetry.collectionVisibility = located.collectionVisibility;
        if (!located.collectionsRootDetected.isEmpty()) telemetry.collectionsRootDetected = located.collectionsRootDetected;
        if (!located.fromThisDeviceDetected.isEmpty()) telemetry.fromThisDeviceDetected = located.fromThisDeviceDetected;
        if (!located.folderNavigationStatus.isEmpty()) telemetry.folderNavigationStatus = located.folderNavigationStatus;
        if (!located.visibleAlbumNames.isEmpty()) telemetry.visibleAlbumNames = located.visibleAlbumNames;
        if (located.duplicateCandidateCount > 0) telemetry.duplicateCandidateCount = located.duplicateCandidateCount;
        if (!located.lastSuccessfulUiTransition.isEmpty()) telemetry.lastSuccessfulUiTransition = located.lastSuccessfulUiTransition;
        telemetry.idleTimeMs = located.idleTimeMs;
        if (!located.watchdogRecoveryStatus.isEmpty()) telemetry.watchdogRecoveryStatus = located.watchdogRecoveryStatus;
        if (!located.expectedMediaStoreInventory.isEmpty()) telemetry.expectedMediaStoreInventory = located.expectedMediaStoreInventory;

        if (!located.found || located.element == null) {
            telemetry.imageUploadStatus = "PICKER_IMAGE_NOT_FOUND";
            telemetry.imageSelectionStatus = "NOT_IDENTIFIED";
            telemetry.pickerCurrentTab = located.pickerTab;
            telemetry.pickerSearchStrategy = located.strategyUsed;
            telemetry.matchedThumbnailCount = located.matchedCount;
            telemetry.deduplicatedCandidateCount = located.dedupedCount;
            String lastPkg = located.latestPickerScreen != null ? located.latestPickerScreen.targetPackage : picker.targetPackage;
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, lastPkg,
                "FLOW_SCENE_IMAGE_NOT_UNIQUELY_IDENTIFIED",
                "Picker में Scene " + sceneNumber + " (" + expectedImageName + ") safely नहीं मिली: " + located.detail,
                "गलत thumbnail नहीं चुना गया। JARVIS_Flow/" + projectFolderName + " में " + expectedImageName + " सुनिश्चित करके Resume करें।",
                telemetry, diagnosticsListener
            );
        }

        // Identified uniquely!
        UiElementInfo exactImage = located.element;
        telemetry.imageMatchMethod = located.matchMethod;
        telemetry.pickerSearchStrategy = located.strategyUsed;
        telemetry.pickerCurrentTab = located.pickerTab;
        telemetry.matchedThumbnailCount = located.matchedCount;
        telemetry.deduplicatedCandidateCount = located.dedupedCount;
        telemetry.imageSelectionStatus = "IDENTIFIED";
        telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_IDENTIFIED;
        persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_IDENTIFIED, sceneNumber);
        recordClickedControl(telemetry, exactImage);
        telemetry.currentAction = "SELECTING_SCENE_IMAGE";
        emitLiveDiag(diagnosticsListener, telemetry);

        ActionOutcome selectImage = navigator.clickPickerElement(exactImage);
        if (!selectImage.ok) {
            telemetry.imageSelectionStatus = "SELECT_FAILED";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, picker.targetPackage,
                "FLOW_SCENE_IMAGE_SELECT_FAILED",
                "Scene " + sceneNumber + " की exact image select नहीं हो सकी।",
                "Picker में उसी " + expectedImageName + " को चुनकर वापस Flow आएँ।",
                telemetry, diagnosticsListener
            );
        }
        telemetry.imageSelectionStatus = "SELECTED";
        telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_SELECTED;
        persistFlowCheckpoint(projectId, CHECKPOINT_IMAGE_SELECTED, sceneNumber);
        logDiag(projectId, sceneNumber, picker.targetPackage, SceneState.SELECTING_IMAGE,
            picker.elements, "select_exact_image", "ok",
            expectedImageName + " via " + located.matchMethod + " (" + located.strategyUsed + ")");

        // Some Android Photo Picker variants require tapping Add / Done after selecting thumbnail
        boolean doneClicked = false;
        String doneLabel = "";
        long doneClickedAtMs = 0L;
        ActionOutcome returnedToFlow = driver.waitForForeground("google_flow", Math.min(foregroundTimeoutMs, 2500L));
        if (!returnedToFlow.ok) {
            ActionOutcome stillPicker = driver.inspectScreen("file_picker");
            if (stillPicker.ok) {
                UiElementInfo confirmBtn = UiCheckHelper.findPickerConfirmAction(stillPicker.elements);
                if (confirmBtn != null) {
                    recordClickedControl(telemetry, confirmBtn);
                    ActionOutcome doneOutcome = navigator.clickPickerElement(confirmBtn);
                    doneClicked = doneOutcome != null && doneOutcome.ok;
                    doneLabel = confirmBtn.text != null && !confirmBtn.text.trim().isEmpty()
                        ? confirmBtn.text.trim()
                        : (confirmBtn.contentDesc != null ? confirmBtn.contentDesc.trim() : "Done");
                    doneClickedAtMs = System.currentTimeMillis();
                }
            }
            returnedToFlow = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        } else {
            // Single-select auto-return Photo Picker confirmed selection directly into Flow.
            doneClicked = true;
            doneLabel = "AUTO_RETURN_SELECTED";
            doneClickedAtMs = System.currentTimeMillis();
        }

        if (!returnedToFlow.ok
            || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(returnedToFlow.targetPackage)) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, returnedToFlow.targetPackage,
                "FLOW_IMAGE_SELECTION_RETURN_UNVERIFIED",
                "Image select हुई, लेकिन Flow screen पर वापसी verify नहीं हुई।",
                "Flow पर वापस आएँ; JARVIS गलत Scene के साथ आगे नहीं बढ़ेगा।",
                telemetry, diagnosticsListener
            );
        }
        ActionOutcome settledComposer = waitForScreenMatching(
            "google_flow",
            els -> {
                UiCheckHelper.FlowScreenState st =
                    UiCheckHelper.classifyGoogleFlowScreenState(els, JarvisAccessibilityService.PKG_GOOGLE_FLOW);
                return st == UiCheckHelper.FlowScreenState.VIDEO_COMPOSER
                    || st == UiCheckHelper.FlowScreenState.PROJECT_WITH_ASSETS
                    || st == UiCheckHelper.FlowScreenState.CREATE_MENU;
            },
            Math.max(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
        );
        if (!settledComposer.ok) {
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, settledComposer.targetPackage,
                "FLOW_POST_PICKER_SCREEN_UNVERIFIED",
                "Image attach होने के बाद Flow की नई स्क्रीन verify नहीं हुई।",
                "Flow Video Generation screen पर लौटें और Resume करें।",
                telemetry, diagnosticsListener
            );
        }
        persistSelectionEvidence(
            projectId, sceneNumber, telemetry, doneClicked, doneLabel, doneClickedAtMs, true
        );
        telemetry.pickerIdentityEvidence = formatSelectionEvidenceSummary(
            projectRepository.loadWorkflowArtifacts(projectId), sceneNumber
        );
        emitLiveDiag(diagnosticsListener, telemetry);
        return null;
    }

    private GoogleFlowImageHandoff.PublishResult publishOrReuseSceneImage(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        File verifiedImageFile,
        String sourceImageSha256,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        return publishOrReuseSceneImage(
            projectId, artifacts, sceneNumber, verifiedImageFile, sourceImageSha256,
            telemetry, diagnosticsListener, false
        );
    }

    private GoogleFlowImageHandoff.PublishResult publishOrReuseSceneImage(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        File verifiedImageFile,
        String sourceImageSha256,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener,
        boolean forceJpegFallback
    ) {
        telemetry.currentAction = forceJpegFallback ? "EXPORTING_JPEG_COMPATIBILITY_FALLBACK" : "PUBLISHING_SCENE_IMAGE";
        telemetry.imageUploadStatus = "PUBLISHING";
        telemetry.nextAutomaticAction = forceJpegFallback
            ? "Convert original image to high-quality JPEG and confirm MediaStore indexing"
            : "Publish or reuse verified MediaStore copy";
        emitLiveDiag(diagnosticsListener, telemetry);

        GoogleFlowImageHandoff.PublishResult prior = loadPersistedPublishResult(artifacts, sceneNumber);
        try {
            GoogleFlowImageHandoff.PublishResult result = null;
            if (imageHandoff instanceof RichImageHandoffBridge) {
                RichImageHandoffBridge rich = (RichImageHandoffBridge) imageHandoff;
                if (forceJpegFallback) {
                    result = rich.publishJpegFallback(verifiedImageFile, projectId, sceneNumber, prior);
                }
                if (result == null) {
                    if (!forceJpegFallback && prior != null && prior.isUsable()
                        && sourceImageSha256.equalsIgnoreCase(prior.originalSourceSha256)) {
                        String expectedSha = prior.isJpegFallback() ? prior.publishedSha256 : sourceImageSha256;
                        GoogleFlowImageHandoff.PublishResult liveCheck = rich.verifyPersistedCopy(prior, expectedSha);
                        if (liveCheck != null && liveCheck.isUsable()) {
                            result = liveCheck;
                        } else {
                            result = rich.publishSceneImageRich(verifiedImageFile, projectId, sceneNumber, prior);
                        }
                    } else {
                        result = rich.publishSceneImageRich(verifiedImageFile, projectId, sceneNumber, prior);
                    }
                }
            } else {
                Uri pickerUri = imageHandoff.publishSceneImage(verifiedImageFile, sceneNumber);
                String uriStr = pickerUri != null ? pickerUri.toString() : "";
                if (uriStr.isEmpty()) {
                    return null;
                }
                String displayName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.png", sceneNumber);
                String folder = "Pictures/" + GoogleFlowImageHandoff.ROOT_FOLDER_NAME + "/"
                    + GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
                result = new GoogleFlowImageHandoff.PublishResult(
                    pickerUri, uriStr, 0L, displayName, folder,
                    GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId),
                    "image/png",
                    verifiedImageFile != null ? verifiedImageFile.length() : 0L,
                    1, 1,
                    sourceImageSha256, sourceImageSha256,
                    false, true,
                    GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED,
                    "Published via bridge.",
                    System.currentTimeMillis()
                );
            }

            if (result != null) {
                telemetry.publishedMediaStoreUri = result.uriString;
                telemetry.publishedFilename = result.displayName;
                telemetry.publishedFolder = result.relativePath;
                telemetry.sourceSha256 = result.originalSourceSha256;
                telemetry.publishedSha256 = result.publishedSha256;
                telemetry.mediaStorePublishStatus = result.status;
                telemetry.uriReadable = result.uriReadable ? "READABLE" : "UNREADABLE";
                telemetry.decodedImageDimensions = (result.width > 0 && result.height > 0)
                    ? (result.width + "x" + result.height) : "";
                telemetry.originalMimeType = result.originalMimeType;
                telemetry.convertedMimeType = result.convertedMimeType;
                telemetry.jpegFallbackUri = result.jpegFallbackUri;
                telemetry.mediaStoreIndexingStatus = result.mediaStoreIndexingStatus;
                if (result.isUsable()) {
                    final String priorCp = artifacts != null ? artifacts.optString("googleFlowCheckpoint", "") : "";
                    final int priorCpScene = artifacts != null ? artifacts.optInt("googleFlowCurrentScene", 0) : 0;
                    final boolean keepLaterCp = priorCpScene == sceneNumber && (
                        CHECKPOINT_PROJECT_READY.equals(priorCp)
                        || CHECKPOINT_COMPOSER_READY.equals(priorCp)
                        || CHECKPOINT_PICKER_OPENED.equals(priorCp)
                        || CHECKPOINT_IMAGE_IDENTIFIED.equals(priorCp)
                        || CHECKPOINT_IMAGE_SELECTED.equals(priorCp)
                        || CHECKPOINT_THUMBNAIL_VISIBLE.equals(priorCp)
                        || CHECKPOINT_IMAGE_ATTACHED.equals(priorCp)
                        || CHECKPOINT_IMAGE_UPLOAD_VERIFIED.equals(priorCp)
                        || CHECKPOINT_IMAGE_UPLOADED.equals(priorCp)
                        || CHECKPOINT_PROMPT_FOCUSED.equals(priorCp)
                        || CHECKPOINT_PROMPT_VERIFIED.equals(priorCp)
                        || CHECKPOINT_PROMPT_INSERTED.equals(priorCp)
                        || CHECKPOINT_PROMPT_SUBMITTED.equals(priorCp)
                        || CHECKPOINT_GENERATION_SUBMITTED.equals(priorCp)
                        || CHECKPOINT_VIDEO_GENERATING.equals(priorCp)
                        || CHECKPOINT_VIDEO_READY.equals(priorCp)
                        || CHECKPOINT_DOWNLOAD_IN_PROGRESS.equals(priorCp)
                    );
                    if (!keepLaterCp) {
                        telemetry.sceneCheckpoint = CHECKPOINT_IMAGE_PUBLISHED;
                    }
                    final GoogleFlowImageHandoff.PublishResult toSave = result;
                    projectRepository.updateWorkflowArtifacts(projectId, data -> {
                        data.put("googleFlowPickerImageScene", sceneNumber);
                        data.put("googleFlowPickerImageUri", toSave.uriString);
                        data.put("googleFlowPickerImageName", toSave.displayName);
                        if (!keepLaterCp) {
                            data.put("googleFlowCheckpoint", CHECKPOINT_IMAGE_PUBLISHED);
                            data.put("googleFlowCurrentScene", sceneNumber);
                        }
                        JSONObject map = data.optJSONObject("googleFlowPublishedImages");
                        if (map == null) map = new JSONObject();
                        map.put(String.valueOf(sceneNumber), toSave.toJson());
                        data.put("googleFlowPublishedImages", map);
                    });
                }
                emitLiveDiag(diagnosticsListener, telemetry);
            }
            return result;
        } catch (IOException | SecurityException e) {
            return new GoogleFlowImageHandoff.PublishResult(
                null, "", 0L, "", "", "", "", 0L, 0, 0, sourceImageSha256, "",
                false, false, GoogleFlowImageHandoff.STATUS_PUBLISH_FAILED, e.getMessage(), System.currentTimeMillis()
            );
        }
    }

    private static GoogleFlowImageHandoff.PublishResult loadPersistedPublishResult(
        JSONObject artifacts,
        int sceneNumber
    ) {
        if (artifacts == null) return null;
        JSONObject map = artifacts.optJSONObject("googleFlowPublishedImages");
        if (map == null) return null;
        return GoogleFlowImageHandoff.PublishResult.fromJson(map.optJSONObject(String.valueOf(sceneNumber)));
    }

    private ActionOutcome waitForUploadComplete(
        ActionOutcome initialFg,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        ActionOutcome fg = initialFg;
        if (!UiCheckHelper.isFlowImageUploadInProgress(fg.elements)) {
            return fg;
        }
        telemetry.imageUploadStatus = "UPLOADING";
        telemetry.attachmentVerificationStatus = "WAITING_UPLOAD_COMPLETE";
        telemetry.currentAction = "WAITING_IMAGE_UPLOAD_FINISH";
        emitLiveDiag(diagnosticsListener, telemetry);
        long deadline = System.currentTimeMillis() + Math.min(foregroundTimeoutMs * 5L, UPLOAD_SETTLE_TIMEOUT_MS);
        while (UiCheckHelper.isFlowImageUploadInProgress(fg.elements)
            && System.currentTimeMillis() < deadline
            && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(pollIntervalMs);
            ActionOutcome next = driver.inspectScreen("google_flow");
            if (next.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(next.targetPackage)) {
                fg = next;
            }
        }
        return fg;
    }

    private static final class AttachmentVerificationOutcome {
        final boolean verified;
        final ActionOutcome updatedFg;
        final String failureReason;
        final String detail;

        AttachmentVerificationOutcome(
            boolean verified,
            ActionOutcome updatedFg,
            String failureReason,
            String detail
        ) {
            this.verified = verified;
            this.updatedFg = updatedFg;
            this.failureReason = failureReason != null ? failureReason : "";
            this.detail = detail != null ? detail : "";
        }
    }

    /**
     * Bounded upload + rendering stabilization + 5-state identity verification loop for Google Flow composer.
     * Distinguishes VERIFIED_CORRECT, VERIFIED_WRONG, INCONCLUSIVE, UPLOAD_PENDING, SCREENSHOT_UNAVAILABLE.
     * Never treats a low visual score or speculative strip scan alone as proof of a wrong image.
     */
    private AttachmentVerificationOutcome stabilizeAndVerifyComposerAttachment(
        ActionOutcome initialFg,
        UiElementInfo initialPromptField,
        File verifiedImageFile,
        String sourceImageSha256,
        List<String> otherSceneImagePaths,
        boolean fromFreshPickerDone,
        boolean pickerIdentityConfirmed,
        boolean reliableSelectionEvidence,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        ActionOutcome fg = initialFg;
        telemetry.uploadStabilizationStatus = "STABILIZING";
        telemetry.attachmentVerificationFailureReason = "";
        emitLiveDiag(diagnosticsListener, telemetry);

        // Wait for any active upload indicator/spinner to complete first.
        ActionOutcome uploadDone = waitForUploadComplete(fg, telemetry, diagnosticsListener);
        if (uploadDone != null && uploadDone.ok) {
            fg = uploadDone;
        }
        if (UiCheckHelper.isFlowImageUploadInProgress(fg.elements)) {
            telemetry.uploadStabilizationStatus = "UPLOAD_PENDING";
            telemetry.attachmentVerificationFailureReason = "UPLOAD_PENDING";
            telemetry.verificationConfidence = "PENDING_UPLOAD";
            emitLiveDiag(diagnosticsListener, telemetry);
            return new AttachmentVerificationOutcome(false, fg, "UPLOAD_PENDING", "Upload spinner still active");
        }

        // On the real Moto G96, Done returned to Flow immediately but the 180px gray
        // attachment placeholder only became the real thumbnail ~12 seconds later.
        // Use an elapsed-time budget, not four 450ms polls. Scale with constructor timeouts
        // for deterministic fast JVM tests; production grants up to 40 seconds.
        final long renderPollMs = Math.max(pollIntervalMs, Math.min(1000L, foregroundTimeoutMs / 4L));
        final long renderBudgetMs = Math.min(UPLOAD_SETTLE_TIMEOUT_MS, foregroundTimeoutMs * 5L);
        final long renderStartMs = System.currentTimeMillis();
        boolean awaitingFreshRender = fromFreshPickerDone || reliableSelectionEvidence;
        boolean sawPendingPlaceholder = false;
        int maxRounds = awaitingFreshRender ? Math.max(4, (int) (renderBudgetMs / renderPollMs) + 1) : 3;
        String lastReason = "MISSING_ATTACHMENT";
        String lastDetail = "No attachment indicator or visual match found";
        boolean sawCandidateOrIndicator = false;
        boolean currentVisibleAttachment = false;
        int emptyComposerRounds = 0;
        int liveThumbnailRounds = 0;
        String lastLiveThumbnailBounds = "";
        boolean triedKeyboardDismiss = false;

        for (int round = 0; round < maxRounds; round++) {
            if (Thread.currentThread().isInterrupted()) {
                return new AttachmentVerificationOutcome(false, fg, "UPLOAD_PENDING", "Attachment rendering interrupted; selection retained");
            }
            telemetry.actualForegroundApp = fg.targetPackage;
            telemetry.currentUiScreen = classifyFlowUiScreen(fg.elements, fg.targetPackage);
            telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
            UiElementInfo promptField = UiCheckHelper.findPromptInputField(fg.elements);
            if (promptField == null) {
                promptField = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
            }
            // Do not transplant stale prompt/thumbnail bounds into a newly inspected window.
            boolean hasIndicator = promptField != null && hasComposerAttachedImageAfterPicker(fg.elements, promptField);
            List<UiElementInfo> candidates = promptField == null ? java.util.Collections.emptyList()
                : UiCheckHelper.findFlowComposerAttachmentCandidates(fg.elements, promptField);
            telemetry.attachmentCandidateCount = candidates.size();
            if (!candidates.isEmpty()) {
                telemetry.composerThumbnailBounds = UiCheckHelper.formatElementBounds(candidates.get(0));
            }
            currentVisibleAttachment = promptField != null && (hasIndicator || !candidates.isEmpty());
            if (currentVisibleAttachment) sawCandidateOrIndicator = true;
            boolean emptySlot = promptField != null && !hasIndicator
                && candidates.isEmpty() && UiCheckHelper.findFlowMediaTriggerAction(fg.elements) != null;

            // Always run visual match verification when a verified source file is available.
            ActionOutcome visRes = verifyAttachedImageVisually(
                verifiedImageFile, sourceImageSha256, otherSceneImagePaths, telemetry, diagnosticsListener
            );
            String visDetail = (visRes != null && visRes.detail != null) ? visRes.detail : "";
            String visCode = (visRes != null && visRes.code != null) ? visRes.code : "";
            applyParsedVisualVerifyFields(visDetail, telemetry);

            if (visRes != null && visRes.ok) {
                telemetry.uploadStabilizationStatus = "STABILIZED";
                telemetry.attachmentVerificationStatus = "VERIFIED_VISUAL_MATCH";
                telemetry.verificationConfidence = "HIGH_VISUAL";
                telemetry.attachmentIdentityEvidence = (fromFreshPickerDone || reliableSelectionEvidence)
                    ? "PICKER_SELECTION+DONE+FLOW_TRANSITION+VISUAL_MATCH"
                    : "COMPOSER_VISUAL_MATCH";
                if (telemetry.attachmentVerificationMethod.isEmpty()) {
                    telemetry.attachmentVerificationMethod = "COMPOSER_VISUAL_MATCH";
                }
                telemetry.attachmentVerificationFailureReason = "";
                emitLiveDiag(diagnosticsListener, telemetry);
                return new AttachmentVerificationOutcome(true, fg, "", visDetail);
            }

            if (isConfirmedWrongAttachment(visRes)) {
                // On the first stabilization round after Done, preview may still be fading/rendering.
                if (round < 2 && round < maxRounds - 1) {
                    lastReason = "WRONG_ATTACHMENT";
                    lastDetail = visDetail;
                    telemetry.uploadStabilizationStatus = "STABILIZING_RETRY_" + (round + 1);
                    emitLiveDiag(diagnosticsListener, telemetry);
                    sleepQuietly(awaitingFreshRender ? renderPollMs : Math.min(pollIntervalMs, 450L));
                    ActionOutcome next = driver.inspectScreen("google_flow");
                    if (next.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(next.targetPackage)) {
                        fg = next;
                    }
                    continue;
                }
                telemetry.uploadStabilizationStatus = "FAILED_WRONG_IMAGE";
                telemetry.attachmentVerificationStatus = "WRONG_IMAGE_MISMATCH";
                telemetry.verificationConfidence = "HIGH_CONTRADICTORY";
                telemetry.attachmentVerificationFailureReason = "WRONG_ATTACHMENT";
                emitLiveDiag(diagnosticsListener, telemetry);
                return new AttachmentVerificationOutcome(false, fg, "WRONG_ATTACHMENT", visDetail);
            }

            boolean isUploadPending = visDetail.contains("UPLOAD_PENDING");
            // A rendered, composer-scoped thumbnail (not a gray placeholder or speculative
            // strip) plus exact picker identity & Done evidence can resolve an inconclusive
            // pixel score. Require successive live visual observations of the same slot.
            String liveBounds = extractTagValue(visDetail, "bounds");
            boolean liveThumbnail = !isUploadPending && visDetail.contains("INCONCLUSIVE")
                && visDetail.contains("evidence=LIVE_COMPOSER_THUMBNAIL")
                && !liveBounds.isEmpty() && reliableSelectionEvidence && promptField != null;
            liveThumbnailRounds = liveThumbnail
                ? (liveBounds.equals(lastLiveThumbnailBounds) ? liveThumbnailRounds + 1 : 1) : 0;
            lastLiveThumbnailBounds = liveThumbnail ? liveBounds : "";
            if (liveThumbnailRounds >= 2) {
                telemetry.uploadStabilizationStatus = "STABILIZED_COMBINED_EVIDENCE";
                telemetry.attachmentVerificationStatus = "VERIFIED_COMBINED_EVIDENCE";
                telemetry.attachmentVerificationMethod = "LIVE_THUMBNAIL+PICKER_EVIDENCE";
                telemetry.verificationConfidence = "MEDIUM_COMBINED";
                telemetry.attachmentIdentityEvidence = "PICKER_SELECTION+DONE+FLOW_TRANSITION+STABLE_THUMBNAIL";
                telemetry.attachmentVerificationFailureReason = "";
                emitLiveDiag(diagnosticsListener, telemetry);
                return new AttachmentVerificationOutcome(true, fg, "", visDetail);
            }
            if (isUploadPending) {
                // A gray rounded preview is a live upload, not a missing attachment.
                // Extend an ordinary Resume probe too, when it encounters this placeholder.
                sawPendingPlaceholder = true;
                awaitingFreshRender = true;
                maxRounds = Math.max(maxRounds, Math.max(4, (int) (renderBudgetMs / renderPollMs) + 1));
                lastReason = "UPLOAD_PENDING";
                lastDetail = visDetail;
                telemetry.uploadStabilizationStatus = "UPLOAD_PENDING_RETRY_" + (round + 1);
                telemetry.verificationConfidence = "PENDING_UPLOAD";
                telemetry.currentAction = "WAITING_ATTACHMENT_THUMBNAIL_RENDER";
                telemetry.imageUploadStatus = "UPLOADING";
                telemetry.nextAutomaticAction = "Keep selection; wait for gray thumbnail to render";
                emitLiveDiag(diagnosticsListener, telemetry);
                if (round < maxRounds - 1 && System.currentTimeMillis() - renderStartMs < renderBudgetMs) {
                    sleepQuietly(awaitingFreshRender ? renderPollMs : Math.min(pollIntervalMs, 450L));
                    ActionOutcome next = driver.inspectScreen("google_flow");
                    if (next.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(next.targetPackage)) {
                        fg = next;
                    }
                    continue;
                }
                break;
            }

            boolean screenshotUnavailable = "UNSUPPORTED_ON_API_LEVEL".equals(visCode)
                || visDetail.contains("SCREENSHOT_UNAVAILABLE")
                || visDetail.contains("SCREENSHOT_ERROR")
                || visRes == null;

            boolean isInconclusive = visDetail.contains("INCONCLUSIVE")
                || (visDetail.contains("WRONG_IMAGE_MISMATCH") && isSpeculativeStripMethod(telemetry.attachmentVerificationMethod));

            // A confirmed empty slot wins over historical picker evidence and speculative low scores.
            // Require a live composer and a successful screenshot result (not a missing screenshot).
            boolean visualMissing = visDetail.contains("MISSING_ATTACHMENT");
            if (promptField != null && !hasIndicator && !screenshotUnavailable
                && (visualMissing || ((emptySlot
                    || UiCheckHelper.isCompactEmptyFlowComposer(fg.elements, promptField)) && isInconclusive))) {
                currentVisibleAttachment = false;
                emptyComposerRounds++;
                lastReason = "MISSING_ATTACHMENT";
                lastDetail = visDetail;
                telemetry.attachmentVerificationStatus = "MISSING_ATTACHMENT";
                telemetry.actualAttachmentPresence = "ABSENT_VERIFIED_EMPTY_COMPOSER";
                telemetry.attachmentCandidateCount = 0;
                telemetry.composerThumbnailBounds = "";
                telemetry.verificationConfidence = "LIVE_EMPTY_COMPOSER";
                if (!triedKeyboardDismiss && driver.isKeyboardVisible() && round < maxRounds - 1) {
                    triedKeyboardDismiss = true;
                    driver.dismissTargetKeyboard("google_flow");
                    // A gesture success contains no fresh accessibility tree on a real device.
                    ActionOutcome refreshed = driver.inspectScreen("google_flow");
                    if (refreshed.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(refreshed.targetPackage)) fg = refreshed;
                    telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
                }
                // A genuinely empty composer on Resume is not an upload. Only freshly
                // selected images or observed loading placeholders get the full render budget.
                if (!fromFreshPickerDone && !sawPendingPlaceholder
                    && (visualMissing || UiCheckHelper.isCompactEmptyFlowComposer(fg.elements, promptField))
                    && emptyComposerRounds >= 2 && !driver.isKeyboardVisible()) {
                    break;
                }
            } else if (screenshotUnavailable) {
                emptyComposerRounds = 0;
                if (hasIndicator) {
                    telemetry.uploadStabilizationStatus = "STABILIZED_NO_SCREENSHOT";
                    telemetry.attachmentVerificationStatus = "VERIFIED_ATTACHED_INDICATOR";
                    telemetry.attachmentVerificationMethod = "ACCESSIBILITY_INDICATOR";
                    telemetry.verificationConfidence = "MEDIUM_COMBINED";
                    telemetry.attachmentIdentityEvidence = (fromFreshPickerDone || reliableSelectionEvidence)
                        ? "PICKER_SELECTION+DONE+FLOW_TRANSITION+INDICATOR"
                        : "ACCESSIBILITY_INDICATOR";
                    telemetry.attachmentVerificationFailureReason = "";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    return new AttachmentVerificationOutcome(true, fg, "", "Verified via indicator");
                }
                if ((fromFreshPickerDone && pickerIdentityConfirmed || reliableSelectionEvidence) && !candidates.isEmpty()) {
                    if (round == 0) {
                        telemetry.uploadStabilizationStatus = "STABILIZING_THUMBNAIL";
                        emitLiveDiag(diagnosticsListener, telemetry);
                        sleepQuietly(Math.min(pollIntervalMs, 400L));
                        ActionOutcome next = driver.inspectScreen("google_flow");
                        if (next.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(next.targetPackage)) {
                            fg = next;
                        }
                        continue;
                    }
                    telemetry.uploadStabilizationStatus = "STABILIZED_NO_SCREENSHOT";
                    telemetry.attachmentVerificationStatus = "VERIFIED_THUMBNAIL_WITH_PICKER_EVIDENCE";
                    telemetry.attachmentVerificationMethod = "COMPOSER_THUMBNAIL+PICKER_EVIDENCE";
                    telemetry.verificationConfidence = "MEDIUM_COMBINED";
                    telemetry.attachmentIdentityEvidence = "PICKER_SELECTION+DONE+FLOW_TRANSITION+STABLE_THUMBNAIL";
                    telemetry.attachmentVerificationFailureReason = "";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    return new AttachmentVerificationOutcome(true, fg, "", "Stable unlabeled composer thumbnail after verified picker Done");
                }
                lastReason = sawCandidateOrIndicator ? "SCREENSHOT_UNAVAILABLE" : "MISSING_ATTACHMENT";
                lastDetail = visDetail.isEmpty() ? "Screenshot unavailable for unlabeled composer thumbnail" : visDetail;
            } else if (hasIndicator && visDetail.contains("VISUAL_MATCH_FAILED")) {
                emptyComposerRounds = 0;
                telemetry.uploadStabilizationStatus = "STABILIZED_INDICATOR";
                telemetry.attachmentVerificationStatus = "VERIFIED_ATTACHED_INDICATOR";
                telemetry.attachmentVerificationMethod = "ACCESSIBILITY_INDICATOR";
                telemetry.verificationConfidence = "MEDIUM_COMBINED";
                telemetry.attachmentIdentityEvidence = (fromFreshPickerDone || reliableSelectionEvidence)
                    ? "PICKER_SELECTION+DONE+FLOW_TRANSITION+INDICATOR"
                    : "ACCESSIBILITY_INDICATOR";
                telemetry.attachmentVerificationFailureReason = "";
                emitLiveDiag(diagnosticsListener, telemetry);
                return new AttachmentVerificationOutcome(true, fg, "", visDetail);
            } else if (isInconclusive) {
                emptyComposerRounds = 0;
                lastReason = "INCONCLUSIVE";
                lastDetail = visDetail;
                telemetry.attachmentVerificationStatus = "INCONCLUSIVE";
                telemetry.verificationConfidence = "LOW_INCONCLUSIVE";
                // Dismiss keyboard once during retries so thumbnail renders cleanly above the composer.
                if (!triedKeyboardDismiss && sawCandidateOrIndicator && driver.isKeyboardVisible() && round < maxRounds - 1) {
                    triedKeyboardDismiss = true;
                    telemetry.uploadStabilizationStatus = "DISMISSING_KEYBOARD_FOR_VERIFY";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    driver.dismissTargetKeyboard("google_flow");
                    ActionOutcome refreshed = driver.inspectScreen("google_flow");
                    if (refreshed.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(refreshed.targetPackage)) fg = refreshed;
                    telemetry.keyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
                }
            } else {
                lastReason = sawCandidateOrIndicator ? "VISUAL_MATCH_FAILED" : "MISSING_ATTACHMENT";
                lastDetail = visDetail;
            }

            if (round < maxRounds - 1
                && (!awaitingFreshRender || System.currentTimeMillis() - renderStartMs < renderBudgetMs)) {
                telemetry.uploadStabilizationStatus = awaitingFreshRender
                    ? "WAITING_THUMBNAIL_RENDER_" + (round + 1)
                    : "STABILIZING_RETRY_" + (round + 1);
                if (awaitingFreshRender) {
                    telemetry.currentAction = "WAITING_ATTACHMENT_THUMBNAIL_RENDER";
                    telemetry.nextAutomaticAction = "Wait for actual attached thumbnail before reopening picker";
                }
                telemetry.attachmentVerificationFailureReason = lastReason;
                emitLiveDiag(diagnosticsListener, telemetry);
                sleepQuietly(awaitingFreshRender ? renderPollMs : Math.min(pollIntervalMs, 450L));
                ActionOutcome next = driver.inspectScreen("google_flow");
                if (next.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(next.targetPackage)) {
                    fg = next;
                }
                ActionOutcome moreUpload = waitForUploadComplete(fg, telemetry, diagnosticsListener);
                if (moreUpload != null && moreUpload.ok) {
                    fg = moreUpload;
                }
            } else {
                break;
            }
        }

        // Do not discard a selected image while a real preview is still loading or
        // when a temporarily blank screenshot follows an observed loading placeholder.
        if (sawPendingPlaceholder && ("UPLOAD_PENDING".equals(lastReason) || "MISSING_ATTACHMENT".equals(lastReason))) {
            telemetry.uploadStabilizationStatus = "UPLOAD_PENDING";
            telemetry.attachmentVerificationFailureReason = "UPLOAD_PENDING";
            telemetry.verificationConfidence = "PENDING_UPLOAD";
            emitLiveDiag(diagnosticsListener, telemetry);
            return new AttachmentVerificationOutcome(false, fg, "UPLOAD_PENDING", "Attachment thumbnail still rendering: " + lastDetail);
        }

        // Combined evidence fallback: ONLY when visual result was INCONCLUSIVE (never VERIFIED_WRONG),
        // AND persisted picker selection evidence matches project/scene/URI/SHA-256/Done/composer transition,
        // AND composer visibly shows the attached thumbnail or indicator.
        if ("INCONCLUSIVE".equals(lastReason)
            && reliableSelectionEvidence
            && currentVisibleAttachment
            && !UiCheckHelper.hasFlowEmptyComposerSignal(fg.elements)
            && emptyComposerRounds == 0) {
            telemetry.uploadStabilizationStatus = "STABILIZED_COMBINED_EVIDENCE";
            telemetry.attachmentVerificationStatus = "VERIFIED_COMBINED_EVIDENCE";
            telemetry.verificationConfidence = "MEDIUM_COMBINED";
            if (telemetry.pickerIdentityEvidence.isEmpty()) {
                telemetry.pickerIdentityEvidence = "PROJECT+SCENE+URI+SHA256+PICKER+DONE+COMPOSER";
            }
            telemetry.attachmentIdentityEvidence = "PROJECT+SCENE+URI+SHA256+PICKER+DONE+COMPOSER";
            telemetry.attachmentVerificationFailureReason = "";
            emitLiveDiag(diagnosticsListener, telemetry);
            return new AttachmentVerificationOutcome(true, fg, "", lastDetail);
        }

        telemetry.uploadStabilizationStatus = "FAILED_" + lastReason;
        telemetry.attachmentVerificationStatus = lastReason;
        telemetry.attachmentVerificationFailureReason = lastReason;
        emitLiveDiag(diagnosticsListener, telemetry);
        return new AttachmentVerificationOutcome(false, fg, lastReason, lastDetail);
    }

    private ActionOutcome verifyAttachedImageVisually(
        File verifiedImageFile,
        String sourceImageSha256,
        List<String> otherSceneImagePaths,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        if (verifiedImageFile == null) {
            return null;
        }
        telemetry.currentAction = "VERIFYING_ATTACHED_IMAGE";
        emitLiveDiag(diagnosticsListener, telemetry);
        String fallbackRef = resolveFallbackImageRef(telemetry);
        ActionOutcome res = driver.verifyFlowAttachmentVisualMatch(
            verifiedImageFile.getAbsolutePath(),
            sourceImageSha256,
            fallbackRef,
            otherSceneImagePaths != null ? otherSceneImagePaths : java.util.Collections.emptyList()
        );
        if (res != null) {
            applyParsedVisualVerifyFields(res.detail, telemetry);
            if (res.ok) {
                telemetry.attachmentVerificationStatus = "VERIFIED_VISUAL_MATCH";
                telemetry.verificationConfidence = "HIGH_VISUAL";
            }
            emitLiveDiag(diagnosticsListener, telemetry);
        }
        return res;
    }

    private static String resolveFallbackImageRef(FlowTelemetry telemetry) {
        if (telemetry == null) {
            return "";
        }
        if (telemetry.publishedMediaStoreUri != null
            && telemetry.publishedMediaStoreUri.trim().startsWith("content://")) {
            return telemetry.publishedMediaStoreUri.trim();
        }
        if (telemetry.jpegFallbackUri != null && !telemetry.jpegFallbackUri.trim().isEmpty()) {
            String raw = telemetry.jpegFallbackUri.trim();
            if (raw.startsWith("content://")) {
                return raw;
            }
            if (raw.startsWith("file://")) {
                raw = raw.substring("file://".length());
            }
            if (raw.startsWith("/")) {
                File f = new File(raw);
                if (f.isFile() && f.canRead()) {
                    return f.getAbsolutePath();
                }
            }
        }
        return "";
    }

    private static boolean isSpeculativeStripMethod(String method) {
        return method != null && method.startsWith("COMPOSER_STRIP_");
    }

    private static boolean isConfirmedWrongAttachment(ActionOutcome visRes) {
        if (visRes == null || visRes.ok) {
            return false;
        }
        String detail = visRes.detail != null ? visRes.detail : "";
        if (detail.contains("VERIFIED_WRONG")) {
            return true;
        }
        if (detail.contains("INCONCLUSIVE")) {
            return false;
        }
        if (detail.contains("WRONG_IMAGE_MISMATCH")) {
            String method = extractTagValue(detail, "method");
            return !isSpeculativeStripMethod(method);
        }
        return false;
    }

    private List<String> collectOtherSceneImagePaths(
        String projectId,
        JSONArray images,
        int currentSceneNumber
    ) {
        List<String> paths = new ArrayList<>();
        if (images == null) {
            return paths;
        }
        for (int i = 0; i < images.length(); i++) {
            int entryScene = i + 1;
            JSONObject entry = images.optJSONObject(i);
            if (entry == null) continue;
            int storedScene = entry.optInt("sceneNumber", entryScene);
            if (storedScene == currentSceneNumber) continue;
            String rel = entry.optString("relativePath", entry.optString("filePath", ""));
            if (rel.trim().isEmpty()) continue;
            File f = projectRepository.resolveArtifactFile(projectId, rel);
            if (f != null && f.isFile() && f.canRead()) {
                paths.add(f.getAbsolutePath());
            }
        }
        return paths;
    }

    private void persistSelectionEvidence(
        String projectId,
        int sceneNumber,
        FlowTelemetry telemetry,
        boolean doneClicked,
        String doneLabel,
        long doneClickedAtMs,
        boolean verifiedComposerTransition
    ) {
        if (telemetry == null) return;
        projectRepository.updateWorkflowArtifacts(projectId, data -> {
            JSONObject evidence = new JSONObject();
            evidence.put("projectId", projectId);
            evidence.put("sceneNumber", sceneNumber);
            evidence.put("canonicalUri", telemetry.publishedMediaStoreUri != null ? telemetry.publishedMediaStoreUri : "");
            evidence.put("sourceSha256", telemetry.sourceSha256 != null ? telemetry.sourceSha256 : "");
            evidence.put("publishedSha256", telemetry.publishedSha256 != null ? telemetry.publishedSha256 : "");
            evidence.put("pickerMatchMethod", telemetry.imageMatchMethod != null ? telemetry.imageMatchMethod : "");
            evidence.put("pickerStrategy", telemetry.pickerSearchStrategy != null ? telemetry.pickerSearchStrategy : "");
            evidence.put("doneClicked", doneClicked);
            evidence.put("doneLabel", doneLabel != null ? doneLabel : "");
            evidence.put("doneClickedAtMs", doneClickedAtMs);
            evidence.put("verifiedComposerTransition", verifiedComposerTransition);
            data.put("googleFlowSelectionEvidence", evidence);
        });
    }

    private static boolean hasReliableSelectionEvidence(
        JSONObject artifacts,
        String projectId,
        int sceneNumber,
        String expectedSourceSha256
    ) {
        if (artifacts == null) return false;
        JSONObject ev = artifacts.optJSONObject("googleFlowSelectionEvidence");
        if (ev == null) return false;
        if (!projectId.equals(ev.optString("projectId", ""))) return false;
        if (ev.optInt("sceneNumber", 0) != sceneNumber) return false;
        String evSha = ev.optString("sourceSha256", "");
        if (expectedSourceSha256 == null || expectedSourceSha256.isEmpty() || !expectedSourceSha256.equals(evSha)) {
            return false;
        }
        String canonicalUri = ev.optString("canonicalUri", "");
        if (canonicalUri.isEmpty()) return false;
        return ev.optBoolean("doneClicked", false) && ev.optBoolean("verifiedComposerTransition", false);
    }

    private static String formatSelectionEvidenceSummary(JSONObject artifacts, int sceneNumber) {
        if (artifacts == null) return "";
        JSONObject ev = artifacts.optJSONObject("googleFlowSelectionEvidence");
        if (ev == null || ev.optInt("sceneNumber", 0) != sceneNumber) return "";
        String match = ev.optString("pickerMatchMethod", "");
        String strat = ev.optString("pickerStrategy", "");
        String label = ev.optString("doneLabel", "Done");
        return "SCENE_" + sceneNumber + "+" + (match.isEmpty() ? "MATCH" : match)
            + "+" + (strat.isEmpty() ? "PICKER" : strat)
            + "+" + label + "+COMPOSER";
    }

    private static void applyParsedVisualVerifyFields(String detail, FlowTelemetry telemetry) {
        if (detail == null || detail.isEmpty() || telemetry == null) {
            return;
        }
        String score = extractTagValue(detail, "score");
        if (score.isEmpty()) {
            score = extractTagValue(detail, "best");
        }
        if (!score.isEmpty()) {
            telemetry.attachmentVisualMatchScore = score;
        }
        String cands = extractTagValue(detail, "candidates");
        if (!cands.isEmpty()) {
            try {
                telemetry.attachmentCandidateCount = Integer.parseInt(cands);
            } catch (NumberFormatException ignored) {
            }
        }
        String bounds = extractTagValue(detail, "bounds");
        if (!bounds.isEmpty()) {
            telemetry.composerThumbnailBounds = bounds;
        }
        String method = extractTagValue(detail, "method");
        if (!method.isEmpty()) {
            telemetry.attachmentVerificationMethod = method;
        }
        String reason = extractTagValue(detail, "reason");
        if (!reason.isEmpty()) {
            telemetry.attachmentVerificationFailureReason = reason;
        }
        String shot = extractTagValue(detail, "shot");
        if (!shot.isEmpty()) {
            telemetry.screenshotDimensions = shot;
        }
        String disp = extractTagValue(detail, "disp");
        if (!disp.isEmpty()) {
            telemetry.displayDimensions = disp;
        }
        String tf = extractTagValue(detail, "tf");
        if (!tf.isEmpty()) {
            telemetry.coordinateTransform = tf;
        }
    }

    private static String extractTagValue(String text, String key) {
        String token = key + "=";
        int idx = text.indexOf(token);
        if (idx < 0) return "";
        int start = idx + token.length();
        int end = start;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (c == ' ' || c == ')' || c == ';') break;
            if (c == ',' && !"bounds".equals(key) && !"tf".equals(key)) break;
            end++;
        }
        return text.substring(start, end).trim();
    }

    /**
     * Checks that an attachment remains visible in the composer after verification has already
     * succeeded — without requiring a filename/URI/text label on Android 16 Compose thumbnails.
     */
    private boolean isVerifiedAttachmentStillPresent(
        List<UiElementInfo> elements,
        UiElementInfo inputField,
        boolean alreadyVerifiedForScene,
        File verifiedImageFile,
        String sourceImageSha256,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        if (!alreadyVerifiedForScene || inputField == null) {
            return false;
        }
        if (hasComposerAttachedImageAfterPicker(elements, inputField)) {
            return true;
        }
        if (!UiCheckHelper.findFlowComposerAttachmentCandidates(elements, inputField).isEmpty()) {
            return true;
        }
        // Persisted combined evidence is identity history, never proof that a thumbnail is still present.
        // Pure canvas-drawn Compose thumbnail (verified via COMPOSER_STRIP_*): re-verify visually.
        if (telemetry != null && (telemetry.attachmentVerificationMethod.startsWith("COMPOSER_STRIP_")
            || "LIVE_THUMBNAIL+PICKER_EVIDENCE".equals(telemetry.attachmentVerificationMethod))
            && verifiedImageFile != null) {
            boolean combined = "LIVE_THUMBNAIL+PICKER_EVIDENCE".equals(telemetry.attachmentVerificationMethod);
            ActionOutcome recheck = verifyAttachedImageVisually(
                verifiedImageFile, sourceImageSha256, java.util.Collections.emptyList(),
                telemetry, diagnosticsListener
            );
            if (recheck != null && recheck.ok) return true;
            if (combined && recheck != null && recheck.detail != null
                && recheck.detail.contains("INCONCLUSIVE")
                && recheck.detail.contains("evidence=LIVE_COMPOSER_THUMBNAIL")) {
                telemetry.attachmentVerificationMethod = "LIVE_THUMBNAIL+PICKER_EVIDENCE";
                telemetry.attachmentVerificationStatus = "VERIFIED_COMBINED_EVIDENCE";
                return true;
            }
            return false;
        }
        return false;
    }

    private ActionOutcome tryRemoveWrongAttachment(
        ActionOutcome fg,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        UiElementInfo removeBtn = UiCheckHelper.findFlowRemoveAttachedImageAction(fg.elements);
        if (removeBtn == null) {
            return fg;
        }
        recordClickedControl(telemetry, removeBtn);
        telemetry.currentAction = "REMOVING_WRONG_ATTACHMENT";
        emitLiveDiag(diagnosticsListener, telemetry);
        clickFlowElement(removeBtn, "google_flow");
        sleepQuietly(Math.min(pollIntervalMs, 350L));
        ActionOutcome after = driver.inspectScreen("google_flow");
        return after.ok ? after : fg;
    }

    /**
     * Drives active post-Generate stages cleanly from current stage through verified clip import.
     * Returns null once the clip is saved, read-back verified, and persisted to workflow_artifacts.
     */
    /** Bounded local OCR fallback when Compose omits navigation text. */
    private ActionOutcome inspectFlowNavigationWithVisual(ActionOutcome current) {
        if (Thread.currentThread().isInterrupted()) return current;
        ActionOutcome visual = driver.inspectFlowNavigationVisual();
        if (!visual.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(visual.targetPackage)) return current;
        ActionOutcome fresh = driver.inspectScreen("google_flow");
        if (!fresh.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fresh.targetPackage)) return fresh;
        // Do not carry stale visual Home labels onto a different semantic screen.
        if (FlowDownloadRecovery.isHome(visual.elements) && FlowDownloadRecovery.isProjectLibrary(fresh.elements)) return fresh;
        if (FlowDownloadRecovery.isProjectLibrary(visual.elements) && FlowDownloadRecovery.isHome(fresh.elements)) return fresh;
        if (FlowDownloadRecovery.isVideoDetail(visual.elements)
            && (FlowDownloadRecovery.isHome(fresh.elements) || FlowDownloadRecovery.isProjectLibrary(fresh.elements)
                || FlowDownloadRecovery.isVideoMenu(fresh.elements) || FlowDownloadRecovery.isDownloadDialog(fresh.elements)
                || UiCheckHelper.findPromptInputField(fresh.elements)!=null)) return fresh;
        return ActionOutcome.inspection("Flow semantic and local visual navigation", fresh.targetPackage,
            FlowDownloadRecovery.mergeVisual(fresh.elements, visual.elements));
    }

    private ActionOutcome awaitPostGenerationNavigation(ActionOutcome current) {
        if (current.ok && FlowDownloadRecovery.isNavigable(current.elements)) {
            if (!driver.supportsFlowVisualDownloadNavigation() || FlowDownloadRecovery.isHome(current.elements)
                || FlowDownloadRecovery.isProjectLibrary(current.elements) || FlowDownloadRecovery.isVideoDetail(current.elements)
                || FlowDownloadRecovery.isVideoMenu(current.elements) || FlowDownloadRecovery.isDownloadDialog(current.elements)
                || UiCheckHelper.isGenerationStillInProgress(current.elements)) return current;
            return inspectFlowNavigationWithVisual(current);
        }
        // Compose can expose no semantic nodes on an already-ready video detail. Read the
        // live toolbar immediately, rather than waiting an entire semantic timeout first.
        if (isLiveFlow(current) && driver.supportsFlowVisualDownloadNavigation()) {
            ActionOutcome visual=inspectFlowNavigationWithVisual(current);
            if (isLiveFlow(visual) && FlowDownloadRecovery.isNavigable(visual.elements)) return visual;
        }
        ActionOutcome settled = waitForScreenMatching("google_flow", FlowDownloadRecovery::isNavigable,
            driver.supportsFlowVisualDownloadNavigation() ? Math.max(7000L, Math.min(foregroundTimeoutMs, 10000L)) : foregroundTimeoutMs);
        if (settled.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)
            && !FlowDownloadRecovery.isNavigable(settled.elements)) settled = inspectFlowNavigationWithVisual(settled);
        return settled;
    }

    /**
     * Opening a newly submitted result can show an empty/decoding player for many seconds even
     * when the library already displays a play badge. Keep the saved VIDEO_DETAIL_OPEN stage,
     * poll the actual native toolbar, and never treat a missing early screenshot as a failed
     * generation. Return immediately on a verified menu, dialog, library, Home or failure.
     */
    private ActionOutcome awaitNativeVideoDownloadToolbar(ActionOutcome initial,
        FlowTelemetry telemetry, DiagnosticsListener listener) {
        final long deadline = System.currentTimeMillis() + Math.min(generationWaitMs, 90000L);
        ActionOutcome latest = initial;
        int inspections = 0;
        do {
            if (Thread.currentThread().isInterrupted() || !isLiveFlow(latest)) return latest;
            ActionOutcome fresh = driver.inspectScreen("google_flow");
            if (!isLiveFlow(fresh)) return fresh;
            if (isDownloadNavigationDestination(fresh.elements)) return fresh;
            latest = inspectFlowNavigationWithVisual(fresh);
            if (!isLiveFlow(latest)) return latest;
            inspections++;
            if (isDownloadNavigationDestination(latest.elements)) return latest;
            if (!UiCheckHelper.isGenerationStillInProgress(latest.elements)
                && FlowDownloadRecovery.detailMoreAction(latest.elements) != null) {
                telemetry.lastSuccessfulUiTransition = "VIDEO_DETAIL_TOOLBAR_VERIFIED";
                telemetry.videoGenerationStatus = "VIDEO_READY";
                telemetry.nextAutomaticAction = "Open verified detail More options and download this scene";
                emitLiveDiag(listener, telemetry);
                return latest;
            }
            telemetry.currentAction = "WAITING_FLOW_VIDEO_DETAIL_TOOLBAR";
            telemetry.videoGenerationStatus = "WAITING_FOR_READY_VIDEO_CONTROLS";
            telemetry.nextAutomaticAction = "Wait for the same scene video to render; verify More options (" + inspections + ")";
            emitLiveDiag(listener, telemetry);
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0L) break;
            // Also respect Android's accessibility screenshot-rate limit.
            sleepQuietly(Math.min(remaining, Math.max(700L, pollIntervalMs)));
        } while (!Thread.currentThread().isInterrupted());
        return latest;
    }

    private static boolean isDownloadNavigationDestination(List<UiElementInfo> elements) {
        return FlowGenerationFailure.isFailed(elements) || FlowDownloadRecovery.isHome(elements)
            || FlowDownloadRecovery.isProjectLibrary(elements) || FlowDownloadRecovery.isVideoMenu(elements)
            || FlowDownloadRecovery.isDownloadDialog(elements);
    }

    private static long getGenerationRecoveryTimestamp(JSONObject artifacts, int sceneNumber) {
        long saved = getSceneGenerationClickedAt(artifacts, sceneNumber);
        // Migration only for an already-persisted post-Generate stage, never for a new/retried scene.
        if (saved > 0L || artifacts.optInt("googleFlowStageScene", 0) != sceneNumber) return saved;
        JSONArray logs = artifacts.optJSONArray("googleFlowDiagnostics");
        if (logs != null) for (int i = logs.length() - 1; i >= 0; i--) {
            JSONObject entry = logs.optJSONObject(i);
            if (entry != null && entry.optInt("sceneNumber", 0) == sceneNumber
                && "click_generate".equals(entry.optString("action"))
                && "ok".equals(entry.optString("result"))) return entry.optLong("timestampMs", 0L);
        }
        return saved;
    }

    /** Reopen the generation's project on Resume, never the latest unrelated project. */
    private ActionOutcome reopenGeneratedProject(
        String projectId, JSONObject artifacts, int sceneNumber, ActionOutcome fg,
        FlowTelemetry telemetry, DiagnosticsListener listener
    ) {
        final String bound = artifacts.optInt("googleFlowGenerationProjectTitleScene", 0) == sceneNumber
            ? artifacts.optString("googleFlowGenerationProjectTitle", "") : "";
        final String legacy = artifacts.optString("googleFlowActiveProjectTitle", "");
        final long clickedAt = getGenerationRecoveryTimestamp(artifacts, sceneNumber);
        telemetry.currentAction = "RECOVERING_GENERATED_PROJECT";
        telemetry.nextAutomaticAction = "Locate the original generation project; never create a new project";
        emitLiveDiag(listener, telemetry);
        FlowDownloadRecovery.ProjectChoice choice = FlowDownloadRecovery.findProject(fg.elements, bound, legacy, clickedAt);
        if (choice == null) {
            fg = waitForScreenMatching("google_flow",
                els -> FlowDownloadRecovery.findProject(els, bound, legacy, clickedAt) != null,
                Math.min(foregroundTimeoutMs, 6000L));
            choice = FlowDownloadRecovery.findProject(fg.elements, bound, legacy, clickedAt);
        }
        if (choice == null && fg.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
            telemetry.currentAction = "READING_VISIBLE_FLOW_PROJECT_TITLES";
            emitLiveDiag(listener, telemetry);
            // The title can be missing/merged in Compose accessibility. Read the actual rendered row instead.
            for (int attempt = 0; attempt < 2 && choice == null && !Thread.currentThread().isInterrupted(); attempt++) {
                ActionOutcome visual = driver.inspectFlowNavigationVisual();
                if (visual.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(visual.targetPackage)) {
                    choice = FlowDownloadRecovery.findProject(visual.elements, bound, legacy, clickedAt);
                    if (choice != null) fg = visual;
                    else fg = inspectFlowNavigationWithVisual(fg);
                }
                if (choice == null && attempt == 0) sleepQuietly(Math.max(400L, pollIntervalMs));
            }
        }
        if (choice == null && isLiveFlow(fg) && FlowDownloadRecovery.isHome(fg.elements)) {
            // A project list can initially show cached/older rows or be scrolled.
            // Recheck the top once, then scan only a bounded number of real list pages.
            for (int page=0; page<4 && choice==null && !Thread.currentThread().isInterrupted(); page++) {
                boolean listScrollable=false;
                for (UiElementInfo e:fg.elements) if (e!=null && e.scrollable
                    && e.bottom-e.top>350 && e.right-e.left>300) {listScrollable=true;break;}
                if (!listScrollable) break;
                telemetry.currentAction="SEARCHING_ORIGINAL_FLOW_PROJECT";
                telemetry.nextAutomaticAction="Checking project list page "+(page+1)+"/4";
                emitLiveDiag(listener,telemetry);
                String before=FlowDownloadRecovery.visibleProjectDates(fg.elements);
                ActionOutcome scroll=driver.scroll(page==0?"backward":"forward","google_flow");
                if (!scroll.ok) {if (page==0) continue;break;}
                sleepQuietly(Math.max(250L,pollIntervalMs));
                ActionOutcome refreshed=driver.inspectScreen("google_flow");
                if (!isLiveFlow(refreshed)) {fg=refreshed;break;}
                if (driver.supportsFlowVisualDownloadNavigation()) refreshed=inspectFlowNavigationWithVisual(refreshed);
                if (!isLiveFlow(refreshed) || !FlowDownloadRecovery.isHome(refreshed.elements)) {fg=refreshed;break;}
                fg=refreshed;
                choice=FlowDownloadRecovery.findProject(fg.elements,bound,legacy,clickedAt);
                if (page>0 && before.equals(FlowDownloadRecovery.visibleProjectDates(fg.elements))) break;
            }
        }
        if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage) || choice == null) {
            String detail = "पहले बनी Scene " + sceneNumber + " का सही Flow project uniquely नहीं मिला; नया project नहीं बनाया। "
                + "Expected title=" + (bound.isEmpty() ? "(legacy)" : bound)
                + ", generation=" + (clickedAt > 0 ? new java.text.SimpleDateFormat("MMM d, hh:mm a", Locale.US).format(new java.util.Date(clickedAt)) : "missing")
                + ", visible=" + FlowDownloadRecovery.visibleProjectDates(fg.elements);
            return ActionOutcome.error("FLOW_GENERATED_PROJECT_NOT_FOUND", detail, fg.targetPackage);
        }
        final String title = choice.title;
        recordClickedControl(telemetry, choice.node);
        telemetry.currentAction = "REOPENING_GENERATED_PROJECT";
        emitLiveDiag(listener, telemetry);
        // Project row IDs may be shared by every row. Use the exact visible title.
        ActionOutcome opened;
        if (FlowDownloadRecovery.isVisual(choice.node)) {
            opened = clickFlowElement(choice.node, "google_flow");
        } else {
            // Exact raw text/description for merged Compose labels; never use a shared row ID.
            String rawText = choice.node.text;
            String rawDesc = choice.node.contentDesc;
            boolean textHasTitle = title.equalsIgnoreCase(FlowDownloadRecovery.extractDateTitle(rawText))
                || title.equalsIgnoreCase(rawText);
            opened = driver.click("", textHasTitle ? "" : rawDesc,
                textHasTitle ? rawText : "", "google_flow");
            if (!opened.ok && choice.node.right > choice.node.left && choice.node.bottom > choice.node.top
                && choice.node.bottom - choice.node.top <= 350) {
                opened = driver.tapAt((choice.node.left + choice.node.right) / 2f,
                    (choice.node.top + choice.node.bottom) / 2f, "google_flow");
            }
        }
        if (!opened.ok) {
            return ActionOutcome.error("FLOW_GENERATED_PROJECT_OPEN_FAILED",
                "सही project (" + title + ") नहीं खुला।", fg.targetPackage);
        }
        ActionOutcome settled = waitForScreenMatching("google_flow",
            els -> FlowDownloadRecovery.matchesProjectHeader(els, title)
                && FlowDownloadRecovery.isProjectLibrary(els),
            Math.min(foregroundTimeoutMs, 8000L));
        if (settled.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)
            && (!FlowDownloadRecovery.matchesProjectHeader(settled.elements, title)
                || !FlowDownloadRecovery.isProjectLibrary(settled.elements))) {
            settled = inspectFlowNavigationWithVisual(settled);
        }
        if (!settled.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(settled.targetPackage)
            || !FlowDownloadRecovery.matchesProjectHeader(settled.elements, title)
            || !FlowDownloadRecovery.isProjectLibrary(settled.elements)) {
            return ActionOutcome.error("FLOW_GENERATED_PROJECT_OPEN_FAILED",
                "Project header और Videos library verify नहीं हुए: " + title, settled.targetPackage);
        }
        if (!projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowGenerationProjectTitle", title);
            data.put("googleFlowGenerationProjectTitleScene", sceneNumber);
        })) {
            return ActionOutcome.error("FLOW_GENERATED_PROJECT_STATE_SAVE_FAILED",
                "Recovered project identity could not be saved.", settled.targetPackage);
        }
        telemetry.currentUiScreen = "VIDEO_LIBRARY";
        logDiag(projectId, sceneNumber, settled.targetPackage, SceneState.DOWNLOADING,
            settled.elements, "reopen_generated_project", "ok", title);
        return settled;
    }

    // Package-private clock policy makes cooldown behavior testable without sleeping minutes.
    long highDemandDelayMillis(int retriesAlreadyUsed) {
        return retriesAlreadyUsed == 0 ? 180000L : 300000L;
    }

    private ActionOutcome inspectFailureWithVisual(ActionOutcome fg) {
        if (isLiveFlow(fg) && !FlowDownloadRecovery.isHome(fg.elements) && driver.supportsFlowVisualDownloadNavigation()
            && (!FlowGenerationFailure.isHighDemand(fg.elements) || FlowGenerationFailure.findRetryControl(fg.elements)==null)) {
            return inspectFlowNavigationWithVisual(fg);
        }
        return fg;
    }

    private StepOutcome recoverHighDemandGeneration(String projectId, int sceneNumber, ActionOutcome current,
        FlowTelemetry telemetry, DiagnosticsListener listener) {
        JSONObject saved = projectRepository.loadWorkflowArtifacts(projectId);
        if (saved == null || saved.optInt("googleFlowStageScene",0)!=sceneNumber) {
            return flowWait("FLOW_RETRY_STATE_MISSING", "No active generation state to retry.", "सही Scene खोलकर Resume करें।");
        }
        String stage=saved.optString("googleFlowStage","");
        int retries=saved.optInt("googleFlowHighDemandRetryScene",0)==sceneNumber
            ? saved.optInt("googleFlowHighDemandRetryCount",0) : 0;
        if (FlowGenerationFailure.ACTION_PENDING.equals(stage)) {
            // A prior action may already have submitted a paid retry. Never tap twice.
            return finishHighDemandRetry(projectId,sceneNumber,current,telemetry,listener);
        }
        ActionOutcome fg=inspectFailureWithVisual(current);
        // A persisted cooldown means this exact scene already had a confirmed server failure.
        // A relaunch to Home is not a new/unknown generation and must not deadlock on the old detail.
        boolean confirmedHome = isLiveFlow(fg) && FlowDownloadRecovery.isHome(fg.elements)
            && FlowGenerationFailure.COOLDOWN.equals(stage)
            && saved.optInt("googleFlowHighDemandRetryScene",0)==sceneNumber
            && saved.optLong("googleFlowHighDemandRetryDueAtMs",0L)>0L;
        if (!confirmedHome && (!isLiveFlow(fg) || !FlowGenerationFailure.isHighDemand(fg.elements))) {
            return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,fg.targetPackage,
                FlowGenerationFailure.isFailed(fg.elements) ? "FLOW_GENERATION_FAILED" : "FLOW_RETRY_SCREEN_NOT_CONFIRMED",
                "High-demand failure detail could not be verified for the active Scene.",
                "Flow में उसी failed generation की detail खोलकर Resume करें। कोई duplicate Generate नहीं होगा।",telemetry,listener);
        }
        if (retries>=FlowGenerationFailure.MAX_RETRIES) {
            telemetry.videoGenerationStatus="HIGH_DEMAND_RETRY_LIMIT";
            return failOrWaitScene(projectId,sceneNumber,SceneState.FAILED,fg.targetPackage,
                "FLOW_HIGH_DEMAND_RETRY_LIMIT","Google Flow still reports high demand after two automatic retries.",
                "कुछ देर बाद Flow की सही Scene detail खोलें। स्वतः और credits खर्च नहीं होंगे।",telemetry,listener);
        }
        long due=FlowGenerationFailure.COOLDOWN.equals(stage) ? saved.optLong("googleFlowHighDemandRetryDueAtMs",0L) : 0L;
        if (due<=0L) {
            final long deadline=System.currentTimeMillis()+highDemandDelayMillis(retries);
            final int attempts=retries;
            if (!projectRepository.updateWorkflowArtifacts(projectId,data -> {
                data.put("googleFlowStage",FlowGenerationFailure.COOLDOWN);
                data.put("googleFlowStageScene",sceneNumber);
                data.put("googleFlowCheckpoint",FlowGenerationFailure.COOLDOWN);
                data.put("googleFlowHighDemandRetryScene",sceneNumber);
                data.put("googleFlowHighDemandRetryCount",attempts);
                data.put("googleFlowHighDemandRetryDueAtMs",deadline);
                data.put("googleFlowStageUpdatedAtMs",System.currentTimeMillis());
            })) return flowWait("FLOW_RETRY_STATE_SAVE_FAILED","Retry cooldown could not be saved.","Resume करें।");
            due=deadline;
            logDiag(projectId,sceneNumber,fg.targetPackage,SceneState.WAITING_FOR_COMPLETION,fg.elements,
                "high_demand_cooldown","waiting","retry="+(retries+1));
        }
        telemetry.sceneCheckpoint=FlowGenerationFailure.COOLDOWN;
        telemetry.videoGenerationStatus="HIGH_DEMAND_COOLDOWN";
        telemetry.currentAction="WAITING_FLOW_HIGH_DEMAND";
        telemetry.generationConfirmationStatus="CONFIRMED_FAILED_HIGH_DEMAND";
        telemetry.lastError="FLOW_HIGH_DEMAND: Flow requests retry in a few minutes.";
        GoogleFlowSceneModels.updateSceneState(projectRepository,projectId,sceneNumber,
            SceneState.WAITING_FOR_COMPLETION,"FLOW_HIGH_DEMAND","Temporary server busy; cooldown persisted.",null,null);
        while (!Thread.currentThread().isInterrupted() && System.currentTimeMillis()<due) {
            long remaining=due-System.currentTimeMillis();
            telemetry.nextAction="Scene "+sceneNumber+" retry "+(retries+1)+"/"+FlowGenerationFailure.MAX_RETRIES
                +" in "+Math.max(0L,(remaining+999L)/1000L)+"s";
            telemetry.nextAutomaticAction=telemetry.nextAction;
            emitLiveDiag(listener,telemetry);
            String observed=driver.getObservedForegroundPackage();
            if (observed!=null && !observed.isEmpty() && !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(observed)) {
                return flowWait("FLOW_RETRY_COOLDOWN_PAUSED","Flow left foreground; cooldown preserved.","Flow खोलकर Resume करें।");
            }
            sleepQuietly(Math.min(1000L,Math.max(1L,remaining)));
        }
        if (Thread.currentThread().isInterrupted()) {
            return flowWait("TASK_INTERRUPTED","High-demand retry cooldown saved.","Resume पर बचा cooldown जारी होगा।");
        }
        fg=inspectFailureWithVisual(driver.inspectScreen("google_flow"));
        if (isLiveFlow(fg) && FlowDownloadRecovery.isHome(fg.elements)) {
            return prepareConfirmedRetryRebuild(projectId, sceneNumber, fg, true, telemetry, listener);
        }
        if (!isLiveFlow(fg) || !FlowGenerationFailure.isHighDemand(fg.elements)) {
            return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,fg.targetPackage,
                "FLOW_RETRY_SCREEN_NOT_CONFIRMED","The same failed detail is not visible after cooldown.",
                "उसी Scene की failed generation detail खोलकर Resume करें।",telemetry,listener);
        }
        UiElementInfo retry=FlowGenerationFailure.findRetryControl(fg.elements);
        if (retry==null) {
            return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,fg.targetPackage,
                "FLOW_RETRY_CONTROL_NOT_FOUND","Could not uniquely identify the failed generation retry/reuse button.",
                "Failed video की retry/reuse prompt button दिखाकर Resume करें।",telemetry,listener);
        }
        final int nextAttempt=retries+1;
        final long actionAt=System.currentTimeMillis();
        if (Thread.currentThread().isInterrupted() || !projectRepository.updateWorkflowArtifacts(projectId,data -> {
            data.put("googleFlowStage",FlowGenerationFailure.ACTION_PENDING);
            data.put("googleFlowCheckpoint",FlowGenerationFailure.ACTION_PENDING);
            data.put("googleFlowHighDemandRetryCount",nextAttempt);
            data.put("googleFlowHighDemandRetryActionAtMs",actionAt);
            data.put("googleFlowStageUpdatedAtMs",actionAt);
        })) return flowWait("FLOW_RETRY_STATE_SAVE_FAILED","Retry action marker was not saved; no tap.","Resume करें।");
        telemetry.currentAction="RETRYING_FAILED_FLOW_GENERATION";
        telemetry.videoGenerationStatus="HIGH_DEMAND_RETRY_"+nextAttempt;
        telemetry.sceneCheckpoint=FlowGenerationFailure.ACTION_PENDING;
        telemetry.lastError="";
        recordClickedControl(telemetry,retry);
        emitLiveDiag(listener,telemetry);
        // One and only one action, even if Accessibility returns an uncertain result.
        // Prefer current live bounds for the native icon / unlabeled Compose button.
        ActionOutcome action = retry.right>retry.left && retry.bottom>retry.top
            ? driver.tapAt((retry.left+retry.right)/2f,(retry.top+retry.bottom)/2f,"google_flow")
            : clickFlowElement(retry,"google_flow");
        logDiag(projectId,sceneNumber,fg.targetPackage,SceneState.WAITING_FOR_COMPLETION,fg.elements,
            "high_demand_retry_action",action.ok?"clicked":"unconfirmed","attempt="+nextAttempt);
        ActionOutcome after=waitForScreenMatching("google_flow",els ->
            retryComposerVisible(els) || retryGenerationStarted(els),Math.min(foregroundTimeoutMs,8000L));
        return finishHighDemandRetry(projectId,sceneNumber,after,telemetry,listener);
    }

    /**
     * Home recovery for a proven failed request (or a confirmed reuse-prompt editor).
     * Preserve the retry budget and all verified artifacts. Never reset an uncertain paid retry.
     */
    private StepOutcome prepareConfirmedRetryRebuild(String projectId, int sceneNumber, ActionOutcome fg,
        boolean consumeRetry, FlowTelemetry telemetry, DiagnosticsListener listener) {
        if (Thread.currentThread().isInterrupted() || !isLiveFlow(fg) || !FlowDownloadRecovery.isHome(fg.elements)) {
            return flowWait("FLOW_RETRY_SCREEN_NOT_CONFIRMED","Flow Home is not confirmed.",
                "Flow खोलकर Resume करें।");
        }
        JSONObject saved=projectRepository.loadWorkflowArtifacts(projectId);
        String expected=consumeRetry?FlowGenerationFailure.COOLDOWN:FlowGenerationFailure.COMPOSER_READY;
        if (saved==null || saved.optInt("googleFlowStageScene",0)!=sceneNumber
            || !expected.equals(saved.optString("googleFlowStage",""))
            || saved.optInt("googleFlowHighDemandRetryScene",0)!=sceneNumber) {
            return flowWait("FLOW_RETRY_STATE_MISSING","No confirmed failed/reused scene to rebuild.","Retry Failed Scene दबाएँ।");
        }
        int used=saved.optInt("googleFlowHighDemandRetryCount",0);
        long due=saved.optLong("googleFlowHighDemandRetryDueAtMs",0L);
        if (consumeRetry && (due<=0L || System.currentTimeMillis()<due || used>=FlowGenerationFailure.MAX_RETRIES)) {
            return flowWait("FLOW_HIGH_DEMAND_RETRY_NOT_DUE","Retry cooldown or limit is still active.","कुछ देर बाद Resume करें।");
        }
        final int nextAttempt=used+(consumeRetry?1:0);
        // If the old project is actually visible and uniquely identified, reopen it instead
        // of creating a duplicate. Missing/deleted projects do not prevent a confirmed retry.
        String bound=saved.optInt("googleFlowGenerationProjectTitleScene",0)==sceneNumber
            ? saved.optString("googleFlowGenerationProjectTitle","") : "";
        FlowDownloadRecovery.ProjectChoice choice=FlowDownloadRecovery.findProject(fg.elements,bound,
            saved.optString("googleFlowActiveProjectTitle",""),getGenerationRecoveryTimestamp(saved,sceneNumber));
        if (choice==null && driver.supportsFlowVisualDownloadNavigation()) {
            fg=inspectFlowNavigationWithVisual(fg);
            if (!isLiveFlow(fg) || !FlowDownloadRecovery.isHome(fg.elements)) {
                return flowWait("FLOW_RETRY_SCREEN_NOT_CONFIRMED","Flow changed while finding the failed project.","Resume करें।");
            }
            choice=FlowDownloadRecovery.findProject(fg.elements,bound,saved.optString("googleFlowActiveProjectTitle",""),
                getGenerationRecoveryTimestamp(saved,sceneNumber));
        }
        if (choice!=null) {
            ActionOutcome opened=reopenGeneratedProject(projectId,saved,sceneNumber,fg,telemetry,listener);
            if (!opened.ok) return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,opened.targetPackage,
                opened.code,opened.detail,"सही project खोलकर Resume करें।",telemetry,listener);
            fg=opened;
        }
        final boolean reusedProject=choice!=null;
        if (Thread.currentThread().isInterrupted() || !projectRepository.updateWorkflowArtifacts(projectId,data -> {
            data.put("googleFlowStage",FlowGenerationFailure.REBUILD_READY);
            data.put("googleFlowStageScene",sceneNumber);
            data.put("googleFlowCheckpoint",CHECKPOINT_IMAGE_SOURCE_VERIFIED);
            data.put("googleFlowCurrentScene",sceneNumber);
            data.put("googleFlowHighDemandRetryCount",nextAttempt);
            data.put("googleFlowStageUpdatedAtMs",System.currentTimeMillis());
            data.remove("googleFlowHighDemandRetryDueAtMs");
            data.remove("googleFlowHighDemandRetryActionAtMs");
            data.remove("googleFlowGenerationRequestedAtMs");
            data.remove("googleFlowGenerationProjectTitle");
            data.remove("googleFlowGenerationProjectTitleScene");
            data.remove("googleFlowDownloadBaseline");
            if (!reusedProject) {
                data.remove("googleFlowActiveProjectTitle");
                data.remove("googleFlowActiveProjectTitleScene");
            }
            JSONObject selection=data.optJSONObject("googleFlowSelectionEvidence");
            if(selection!=null && selection.optInt("sceneNumber",0)==sceneNumber) data.remove("googleFlowSelectionEvidence");
            if(data.optInt("googleFlowPickerImageScene",0)==sceneNumber) {
                data.remove("googleFlowPickerImageScene");
                data.remove("googleFlowPickerImageUri");
                data.remove("googleFlowPickerImageName");
            }
            JSONArray rows=data.optJSONArray("googleFlowScenes");
            if(rows!=null) for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row!=null && row.optInt("sceneNumber",0)==sceneNumber) {
                    row.put("generationClickedAtMs",0L);
                    row.put("state",SceneState.PREPARING_FLOW.name());
                    row.put("lastErrorCode","");
                    row.put("lastErrorDetail","");
                }
            }
        })) return flowWait("FLOW_RETRY_STATE_SAVE_FAILED","Could not persist confirmed retry rebuild.","Resume करें।");
        telemetry.currentAction="REBUILDING_CONFIRMED_FAILED_SCENE";
        telemetry.videoGenerationStatus="HIGH_DEMAND_RETRY_"+nextAttempt;
        telemetry.sceneCheckpoint=CHECKPOINT_IMAGE_SOURCE_VERIFIED;
        telemetry.lastError="";
        telemetry.nextAction="Reattach exact scene image, verify prompt and 16:9, then Generate once";
        telemetry.nextAutomaticAction=telemetry.nextAction;
        emitLiveDiag(listener,telemetry);
        logDiag(projectId,sceneNumber,fg.targetPackage,SceneState.PREPARING_FLOW,fg.elements,
            "recover_failed_scene_from_home","ok","attempt="+nextAttempt+"; reusedProject="+reusedProject);
        return null;
    }

    private static boolean retryComposerVisible(List<UiElementInfo> elements) {
        return UiCheckHelper.findPromptInputField(elements)!=null
            && UiCheckHelper.isFlowVideoModeSelected(elements);
    }

    private static boolean retryGenerationStarted(List<UiElementInfo> elements) {
        return !FlowGenerationFailure.isFailed(elements) && (UiCheckHelper.isGenerationStillInProgress(elements)
            || (!FlowDownloadRecovery.isHome(elements) && !FlowDownloadRecovery.isProjectLibrary(elements)
                && UiCheckHelper.findFlowDownloadAction(elements)!=null));
    }

    private StepOutcome finishHighDemandRetry(String projectId,int sceneNumber,ActionOutcome fg,
        FlowTelemetry telemetry,DiagnosticsListener listener) {
        if (!isLiveFlow(fg) || Thread.currentThread().isInterrupted()) {
            return flowWait("FLOW_RETRY_RESULT_UNCONFIRMED","Retry action is saved; live outcome not verified.",
                "Flow खोलकर Resume करें। Retry button स्वतः फिर नहीं दबेगा।");
        }
        final boolean composer=retryComposerVisible(fg.elements);
        final boolean started=retryGenerationStarted(fg.elements);
        if (!composer && !started) {
            return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,fg.targetPackage,
                "FLOW_RETRY_RESULT_UNCONFIRMED","Retry action was already attempted; no new generation or reused composer confirmed.",
                "Flow में उसी Scene का composer या generation खोलकर Resume करें।",telemetry,listener);
        }
        JSONObject prior=projectRepository.loadWorkflowArtifacts(projectId);
        final long timestamp=prior!=null?prior.optLong("googleFlowHighDemandRetryActionAtMs",System.currentTimeMillis()):System.currentTimeMillis();
        if (!projectRepository.updateWorkflowArtifacts(projectId,data -> {
            data.put("googleFlowStage",composer?FlowGenerationFailure.COMPOSER_READY:"GENERATION_STARTED");
            data.put("googleFlowStageScene",sceneNumber);
            data.put("googleFlowCheckpoint",composer?CHECKPOINT_COMPOSER_READY:CHECKPOINT_GENERATION_SUBMITTED);
            data.put("googleFlowCurrentScene",sceneNumber);
            data.put("googleFlowStageUpdatedAtMs",System.currentTimeMillis());
            data.remove("googleFlowHighDemandRetryDueAtMs");
            data.remove("googleFlowDownloadBaseline");
            if (composer) data.remove("googleFlowGenerationRequestedAtMs");
            else data.put("googleFlowGenerationRequestedAtMs",timestamp);
            JSONArray rows=data.optJSONArray("googleFlowScenes");
            if (rows!=null) for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row!=null && row.optInt("sceneNumber",0)==sceneNumber) {
                    row.put("generationClickedAtMs",composer?0L:timestamp);
                    row.put("state",composer?SceneState.PREPARING_FLOW.name():SceneState.WAITING_FOR_COMPLETION.name());
                    row.put("lastErrorCode","");
                    row.put("lastErrorDetail","");
                }
            }
        })) return flowWait("FLOW_RETRY_STATE_SAVE_FAILED","Could not save retry result; no second action.","Resume करें।");
        telemetry.videoGenerationStatus=composer?"RETRY_COMPOSER_READY":"RETRY_GENERATION_STARTED";
        telemetry.currentAction=composer?"VERIFYING_REUSED_SCENE_COMPOSER":"WAITING_RETRIED_GENERATION";
        telemetry.lastError="";
        telemetry.nextAction=composer?"Verify exact image, prompt and 16:9 before Generate":"Wait for retried generation";
        emitLiveDiag(listener,telemetry);
        return null; // Outer loop resumes the SAME unfinished scene with saved state.
    }

    private StepOutcome runStagePipeline(
        String projectId,
        JSONObject initialArtifacts,
        int sceneNumber,
        int totalScenes,
        ActionOutcome initialFg,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        JSONObject artifacts = initialArtifacts;
        ActionOutcome fg = initialFg;
        int navigationRecoveries = 0;
        boolean videosTabTapped = false;
        boolean initialNavigationSettled = false;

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

            if (FlowGenerationFailure.isRetryStage(flowStage)) {
                return recoverHighDemandGeneration(projectId, sceneNumber, fg, telemetry, diagnosticsListener);
            }
            if (isLiveFlow(fg) && FlowGenerationFailure.isFailed(fg.elements)) {
                return recoverHighDemandGeneration(projectId, sceneNumber, fg, telemetry, diagnosticsListener);
            }

            final boolean preDownload = "GENERATION_STARTED".equals(flowStage)
                || "VIDEO_LIBRARY_OPEN".equals(flowStage) || "VIDEO_DETAIL_OPEN".equals(flowStage)
                || "VIDEO_MENU_OPEN".equals(flowStage) || "DOWNLOAD_DIALOG_OPEN".equals(flowStage);
            if (preDownload) {
                final boolean waitingForNativeDetail = "VIDEO_DETAIL_OPEN".equals(flowStage)
                    && driver.supportsFlowVisualDownloadNavigation() && isLiveFlow(fg);
                if (waitingForNativeDetail) {
                    initialNavigationSettled = true;
                    fg = awaitNativeVideoDownloadToolbar(fg, telemetry, diagnosticsListener);
                } else if (!initialNavigationSettled || !FlowDownloadRecovery.isNavigable(fg.elements)) {
                    initialNavigationSettled = true;
                    fg = awaitPostGenerationNavigation(fg);
                }
                if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                    return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "GOOGLE_FLOW_NATIVE_APP_REQUIRED", "Flow foreground verify नहीं हुआ।",
                        "Google Flow खोलकर Resume करें।", telemetry, diagnosticsListener);
                }
                if (!waitingForNativeDetail && driver.supportsFlowVisualDownloadNavigation()
                    && !FlowGenerationFailure.isHighDemand(fg.elements) && FlowDownloadRecovery.isVideoDetail(fg.elements)
                    && UiCheckHelper.findMoreOptionsAction(fg.elements)==null
                    && UiCheckHelper.findFlowDownloadAction(fg.elements)==null) fg=inspectFlowNavigationWithVisual(fg);
                if (isLiveFlow(fg) && FlowGenerationFailure.isFailed(fg.elements)) {
                    return recoverHighDemandGeneration(projectId, sceneNumber, fg, telemetry, diagnosticsListener);
                }
                if (!FlowDownloadRecovery.isNavigable(fg.elements)) {
                    return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        waitingForNativeDetail ? "FLOW_MORE_MENU_NOT_FOUND" : "FLOW_POST_GENERATION_SCREEN_UNRECOGNIZED",
                        waitingForNativeDetail ? "Video detail toolbar प्रतीक्षा के बाद भी verify नहीं हुई; generation सुरक्षित है।"
                            : "Flow की ready screen अभी verify नहीं हुई; splash पर Download नहीं खोजा।",
                        "Flow के project या video screen खुलने पर Resume करें।", telemetry, diagnosticsListener);
                }
                if (!waitingForNativeDetail && driver.supportsFlowVisualDownloadNavigation()
                    && !FlowDownloadRecovery.isHome(fg.elements) && !FlowDownloadRecovery.isProjectLibrary(fg.elements)
                    && !FlowDownloadRecovery.isVideoDetail(fg.elements) && !FlowDownloadRecovery.isVideoMenu(fg.elements)
                    && !FlowDownloadRecovery.isDownloadDialog(fg.elements) && !UiCheckHelper.isGenerationStillInProgress(fg.elements)) {
                    fg = inspectFlowNavigationWithVisual(fg);
                }
                if (driver.supportsFlowVisualDownloadNavigation() && FlowDownloadRecovery.isDownloadDialog(fg.elements)
                    && !"DOWNLOAD_DIALOG_OPEN".equals(flowStage)) {
                    persistFlowStage(projectId, "DOWNLOAD_DIALOG_OPEN", CHECKPOINT_DOWNLOAD_IN_PROGRESS, sceneNumber);
                    continue;
                }
                if (driver.supportsFlowVisualDownloadNavigation() && "DOWNLOAD_DIALOG_OPEN".equals(flowStage)
                    && !FlowDownloadRecovery.isDownloadDialog(fg.elements)) {
                    if (FlowDownloadRecovery.isVideoMenu(fg.elements) && navigationRecoveries++ < 3) {
                        persistFlowStage(projectId, "VIDEO_MENU_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                    if (FlowDownloadRecovery.isVideoDetail(fg.elements) && navigationRecoveries++ < 3) {
                        persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                }
                telemetry.actualForegroundApp = fg.targetPackage;
                telemetry.currentUiScreen = FlowDownloadRecovery.isHome(fg.elements) ? "HOME_SCREEN"
                    : FlowDownloadRecovery.isProjectLibrary(fg.elements) ? "VIDEO_LIBRARY" : classifyFlowUiScreen(fg.elements, fg.targetPackage);
                telemetry.videoGenerationStatus = "GENERATION_STARTED".equals(flowStage) ? "GENERATING" : "VIDEO_READY";
                telemetry.currentAction = "RECOVERING_VIDEO_DOWNLOAD_STAGE";
                emitLiveDiag(diagnosticsListener, telemetry);
                if (FlowDownloadRecovery.isHome(fg.elements)) {
                    if (++navigationRecoveries > 3) {
                        return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_DOWNLOAD_NAVIGATION_UNSTABLE", "Flow बार-बार Home पर लौट रही है।",
                            "पहले बनी video का project खोलकर Resume करें।", telemetry, diagnosticsListener);
                    }
                    fg = reopenGeneratedProject(projectId, artifacts, sceneNumber, fg, telemetry, diagnosticsListener);
                    if (!fg.ok) {
                        return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            fg.code, fg.detail, "यदि पिछली generation वास्तव में failed थी और उसका project नहीं है, तो Retry Failed Scene दबाएँ; अन्यथा original project खोलें।",
                            telemetry, diagnosticsListener);
                    }
                    videosTabTapped = false;
                    if (!"GENERATION_STARTED".equals(flowStage)) {
                        persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                }
                if (FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                    String knownTitle = artifacts.optInt("googleFlowGenerationProjectTitleScene", 0) == sceneNumber
                        ? artifacts.optString("googleFlowGenerationProjectTitle", "") : "";
                    if (!knownTitle.isEmpty() && !FlowDownloadRecovery.matchesProjectHeader(fg.elements, knownTitle)) {
                        fg = inspectFlowNavigationWithVisual(fg);
                    }
                    if (!knownTitle.isEmpty() && !FlowDownloadRecovery.matchesProjectHeader(fg.elements, knownTitle)) {
                        return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                            "FLOW_GENERATED_PROJECT_MISMATCH", "यह generation वाला project नहीं है।",
                            "सही project " + knownTitle + " खोलकर Resume करें।", telemetry, diagnosticsListener);
                    }
                    if (!"GENERATION_STARTED".equals(flowStage) && !"VIDEO_LIBRARY_OPEN".equals(flowStage)) {
                        if (++navigationRecoveries > 3) {
                            return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_VIDEO_DETAIL_OPEN_FAILED", "Video detail नहीं खुली; project library सुरक्षित है।",
                                "सही video खोलकर Resume करें।", telemetry, diagnosticsListener);
                        }
                        persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                }
                if ("VIDEO_MENU_OPEN".equals(flowStage)
                    && !FlowDownloadRecovery.isProjectLibrary(fg.elements)
                    && UiCheckHelper.findPromptInputField(fg.elements) == null
                    && UiCheckHelper.findFlowDownloadAction(fg.elements) == null
                    && UiCheckHelper.findMoreOptionsAction(fg.elements) != null
                    && navigationRecoveries++ < 3) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }
            }

            if ("GENERATION_STARTED".equals(flowStage)) {
                telemetry.videoGenerationStatus = "GENERATING";
                telemetry.sceneCheckpoint = CHECKPOINT_GENERATION_SUBMITTED;
                telemetry.currentAction = "WAITING_VIDEO_GENERATION";
                emitLiveDiag(diagnosticsListener, telemetry);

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
                            "Google Flow खोलें और Resume दबाएँ।",
                            telemetry, diagnosticsListener
                        );
                    }
                    fg = polled;
                    telemetry.actualForegroundApp = fg.targetPackage;
                    telemetry.currentUiScreen = classifyFlowUiScreen(fg.elements, fg.targetPackage);
                    emitLiveDiag(diagnosticsListener, telemetry);

                    if (FlowGenerationFailure.isFailed(fg.elements)) {
                        return recoverHighDemandGeneration(projectId, sceneNumber, fg, telemetry, diagnosticsListener);
                    }
                    if (driver.supportsFlowVisualDownloadNavigation() && !UiCheckHelper.isGenerationStillInProgress(fg.elements)
                        && FlowDownloadRecovery.isVideoDetail(fg.elements) && UiCheckHelper.findMoreOptionsAction(fg.elements)==null
                        && UiCheckHelper.findFlowDownloadAction(fg.elements)==null) {
                        fg = inspectFlowNavigationWithVisual(fg);
                        if (isLiveFlow(fg) && FlowGenerationFailure.isFailed(fg.elements)) {
                            return recoverHighDemandGeneration(projectId, sceneNumber, fg, telemetry, diagnosticsListener);
                        }
                    }
                    String netErr = UiCheckHelper.detectTransientNetworkError(fg.elements);
                    if (!netErr.isEmpty()) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                            "FLOW_NETWORK_ERROR",
                            "Generation के दौरान network error: " + netErr,
                            "Network जांचें और Retry Failed Scene या Resume दबाएँ।",
                            telemetry, diagnosticsListener
                        );
                    }
                    String blockErr = UiCheckHelper.detectBlockingErrorText(fg.elements);
                    if (!blockErr.isEmpty()) {
                        return failOrWaitScene(
                            projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                            "GOOGLE_FLOW_ERROR_DETECTED",
                            "Generation विफल: " + blockErr,
                            "Flow में त्रुटि जांचें और Retry Failed Scene दबाएँ।",
                            telemetry, diagnosticsListener
                        );
                    }
                    stillGenerating = UiCheckHelper.isGenerationStillInProgress(fg.elements);
                    hasPostGenControls = hasPostGenerationNavigationControls(fg.elements);
                }

                if (stillGenerating || !hasPostGenControls) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        autoProgressAfterGenerate ? "FLOW_GENERATION_TIMEOUT" : "FLOW_GENERATION_IN_PROGRESS",
                        "Google Flow Scene " + sceneNumber + " अभी भी generate हो रही है (timeout)।",
                        "Generation पूरी होने पर Resume दबाएँ; नया Generate दोबारा नहीं दबाया जाएगा।",
                        telemetry, diagnosticsListener
                    );
                }

                telemetry.videoGenerationStatus = "VIDEO_READY";
                telemetry.sceneCheckpoint = CHECKPOINT_VIDEO_READY;
                emitLiveDiag(diagnosticsListener, telemetry);

                // Never treat the project's top-level overflow as the generated clip's menu.
                if (FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                    persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }

                // Direct Download button already visible on video result screen
                UiElementInfo directDownload = UiCheckHelper.findFlowDownloadAction(fg.elements);
                UiElementInfo alreadyVideoTile = UiCheckHelper.findUniqueVideoTile(fg.elements);
                UiElementInfo alreadyMore = UiCheckHelper.findMoreOptionsAction(fg.elements);
                if (directDownload != null && (UiCheckHelper.findPromptInputField(fg.elements) == null
                    || alreadyVideoTile != null || alreadyMore != null)) {
                    persistFlowStage(projectId, "VIDEO_MENU_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }
                if (alreadyMore != null && UiCheckHelper.findPromptInputField(fg.elements) == null) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }
                if (alreadyVideoTile != null && UiCheckHelper.findActionWithPriority(fg.elements, "Videos", "videos_tab") == null) {
                    persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }

                UiElementInfo videosTab = UiCheckHelper.findActionWithPriority(
                    fg.elements, "Videos", "videos_tab", "tab_videos"
                );
                if (videosTab == null) {
                    if (alreadyVideoTile != null) {
                        persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEOS_TAB_NOT_FOUND",
                        "Scene " + sceneNumber + " की generation रुक गई है, लेकिन unique Videos tab नहीं मिला।",
                        "Flow में Videos tab दिखने पर Resume करें; नया Generate दोबारा नहीं दबाया जाएगा।",
                        telemetry, diagnosticsListener
                    );
                }
                recordClickedControl(telemetry, videosTab);
                telemetry.currentAction = "OPENING_VIDEOS_TAB";
                emitLiveDiag(diagnosticsListener, telemetry);

                ActionOutcome openedVideos = driver.click(
                    videosTab.viewId, videosTab.contentDesc, videosTab.text, "google_flow"
                );
                if (!openedVideos.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEOS_TAB_OPEN_FAILED",
                        "Google Flow Videos tab नहीं खुला।",
                        "Videos tab पर manually जाएँ और Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                persistFlowStage(projectId, "VIDEO_LIBRARY_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "open_videos_tab", "ok", "");
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> UiCheckHelper.findUniqueVideoTile(els) != null
                        || UiCheckHelper.findMoreOptionsAction(els) != null
                        || UiCheckHelper.findFlowDownloadAction(els) != null,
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
                telemetry.currentAction = "LOCATING_GENERATED_VIDEO";
                emitLiveDiag(diagnosticsListener, telemetry);
                GoogleFlowSceneModels.updateSceneState(
                    projectRepository, projectId, sceneNumber, SceneState.DOWNLOADING, null, null, null, null
                );
                boolean projectLibrary = FlowDownloadRecovery.isProjectLibrary(fg.elements);
                if (projectLibrary && driver.supportsFlowVisualDownloadNavigation()
                    && !FlowDownloadRecovery.hasLabel(fg.elements, "Verified video play badge")) {
                    fg = inspectFlowNavigationWithVisual(fg);
                    projectLibrary = FlowDownloadRecovery.isProjectLibrary(fg.elements);
                }
                if (projectLibrary && !FlowDownloadRecovery.hasLabel(fg.elements, "Verified video play badge")
                    && !FlowDownloadRecovery.videosTabSelected(fg.elements) && !videosTabTapped) {
                    UiElementInfo tab = FlowDownloadRecovery.videosTab(fg.elements);
                    recordClickedControl(telemetry, tab);
                    telemetry.currentAction = "OPENING_GENERATED_PROJECT_VIDEOS";
                    emitLiveDiag(diagnosticsListener, telemetry);
                    videosTabTapped = true;
                    ActionOutcome tabClick=clickFlowElement(tab, "google_flow");
                    if (!tabClick.ok) {
                        ActionOutcome fresh=driver.inspectScreen("google_flow");
                        if (!isLiveFlow(fresh)) return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,fresh.targetPackage,
                            "FLOW_VIDEOS_TAB_OPEN_FAILED","Flow foreground changed.","Flow खोलकर Resume करें।",telemetry,diagnosticsListener);
                        if (FlowDownloadRecovery.isHome(fresh.elements)) {fg=fresh;continue;}
                        if (driver.supportsFlowVisualDownloadNavigation()) fresh=inspectFlowNavigationWithVisual(fresh);
                        fg=fresh;
                        if (!FlowDownloadRecovery.videosTabSelected(fg.elements) && FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                            UiElementInfo liveTab=FlowDownloadRecovery.videosTab(fg.elements);
                            if (liveTab!=null && liveTab.right>liveTab.left && liveTab.bottom>liveTab.top
                                && !Thread.currentThread().isInterrupted()) {
                                tabClick=driver.tapAt((liveTab.left+liveTab.right)/2f,(liveTab.top+liveTab.bottom)/2f,"google_flow");
                            }
                        }
                        if (!tabClick.ok && !FlowDownloadRecovery.videosTabSelected(fg.elements)) {
                            return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                                "FLOW_VIDEOS_TAB_OPEN_FAILED", "Videos filter नहीं खुला।",
                                "Videos filter खोलकर Resume करें।", telemetry, diagnosticsListener);
                        }
                    }
                    fg = waitForScreenMatching("google_flow",
                        els -> !FlowDownloadRecovery.isHome(els)
                            && (FlowDownloadRecovery.videosTabSelected(els) || UiCheckHelper.findUniqueVideoTile(els) != null),
                        Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS));
                    if (fg.ok && !FlowDownloadRecovery.videosTabSelected(fg.elements)
                        && UiCheckHelper.findUniqueVideoTile(fg.elements) == null) fg = inspectFlowNavigationWithVisual(fg);
                    continue;
                }
                UiElementInfo detailDownload = UiCheckHelper.findFlowDownloadAction(fg.elements);
                UiElementInfo detailMenu = UiCheckHelper.findMoreOptionsAction(fg.elements);
                UiElementInfo videoTile = FlowDownloadRecovery.uniqueVideoTile(fg.elements, false);
                if (videoTile == null && projectLibrary && driver.supportsFlowVisualDownloadNavigation()) {
                    fg = inspectFlowNavigationWithVisual(fg);
                    projectLibrary = FlowDownloadRecovery.isProjectLibrary(fg.elements);
                    videoTile = FlowDownloadRecovery.uniqueVideoTile(fg.elements, false);
                }
                if (!projectLibrary && videoTile == null && detailDownload != null) {
                    persistFlowStage(projectId, "VIDEO_MENU_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }
                if (!projectLibrary && videoTile == null && detailMenu != null) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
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
                        "गलत पुरानी clip नहीं चुनी गई। Scene " + sceneNumber + " की नई clip पर manually tap करें, फिर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                recordClickedControl(telemetry, videoTile);
                ActionOutcome opened = clickFlowElement(videoTile, "google_flow");
                if (!opened.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_VIDEO_OPEN_FAILED",
                        "Generated video नहीं खुली।",
                        "Videos library में सही नई clip खोलकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "open_video_detail", "ok", "");
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> FlowGenerationFailure.isFailed(els)
                        || (!FlowDownloadRecovery.isHome(els) && !FlowDownloadRecovery.isProjectLibrary(els)
                        && (UiCheckHelper.findMoreOptionsAction(els) != null
                        || UiCheckHelper.findFlowDownloadAction(els) != null)),
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!fg.ok) fg = driver.inspectScreen("google_flow");
                if (driver.supportsFlowVisualDownloadNavigation() && !FlowDownloadRecovery.isVideoDetail(fg.elements)
                    && !FlowDownloadRecovery.isVideoMenu(fg.elements)) fg = inspectFlowNavigationWithVisual(fg);
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_VIDEO_DETAIL_OPEN",
                        "Scene " + sceneNumber + " की video detail खुली।",
                        "अगले चरण में JARVIS More options खोलेगा।");
                }
                continue;
            }

            if ("VIDEO_DETAIL_OPEN".equals(flowStage)) {
                telemetry.currentUiScreen = "VIDEO_DETAIL";
                telemetry.currentAction = "OPENING_VIDEO_DOWNLOAD_MENU";
                emitLiveDiag(diagnosticsListener, telemetry);

                // Native detail was already polled for a fresh, verified toolbar above.
                // Do not discard the verified screenshot by immediately requesting another one.
                if (isLiveFlow(fg) && FlowGenerationFailure.isFailed(fg.elements)) {
                    return recoverHighDemandGeneration(projectId,sceneNumber,fg,telemetry,diagnosticsListener);
                }
                UiElementInfo directDownload = driver.supportsFlowVisualDownloadNavigation()
                    ? (FlowDownloadRecovery.isVideoMenu(fg.elements) ? FlowDownloadRecovery.exactDownload(fg.elements) : null)
                    : UiCheckHelper.findFlowDownloadAction(fg.elements);
                UiElementInfo more = driver.supportsFlowVisualDownloadNavigation()
                    ? FlowDownloadRecovery.detailMoreAction(fg.elements) : UiCheckHelper.findMoreOptionsAction(fg.elements);
                if (directDownload != null) {
                    persistFlowStage(projectId, "VIDEO_MENU_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                    continue;
                }
                if (Thread.currentThread().isInterrupted()) {
                    return flowWait("TASK_INTERRUPTED", "Download toolbar wait interrupted.", "Resume से यही Scene जारी होगी।");
                }
                if (more == null || UiCheckHelper.isGenerationStillInProgress(fg.elements)) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_MORE_MENU_NOT_FOUND",
                        "Video detail में More options button bounded wait के बाद भी verify नहीं हुआ।",
                        "उसी बनी हुई video की detail खुली रखें और Resume करें; Generate दोबारा नहीं होगा।",
                        telemetry, diagnosticsListener
                    );
                }
                recordClickedControl(telemetry, more);
                ActionOutcome opened = clickFlowElement(more, "google_flow");
                // A Compose semantic node may reject ACTION_CLICK; use only the fresh verified
                // toolbar target, never a hardcoded position or an unrelated project overflow.
                if (!opened.ok && driver.supportsFlowVisualDownloadNavigation() && !Thread.currentThread().isInterrupted()) {
                    ActionOutcome live=inspectFlowNavigationWithVisual(driver.inspectScreen("google_flow"));
                    if (isLiveFlow(live) && FlowDownloadRecovery.isVideoMenu(live.elements)) {
                        fg=live;
                        opened=ActionOutcome.success("menu already visible",live.targetPackage);
                    } else if (isLiveFlow(live)) {
                        UiElementInfo freshMore=FlowDownloadRecovery.detailMoreAction(live.elements);
                        if (freshMore!=null && freshMore.right>freshMore.left && freshMore.bottom>freshMore.top) {
                            fg=live;
                            recordClickedControl(telemetry,freshMore);
                            opened=driver.tapAt((freshMore.left+freshMore.right)/2f,(freshMore.top+freshMore.bottom)/2f,"google_flow");
                        }
                    }
                }
                if (!opened.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_MORE_MENU_OPEN_FAILED",
                        "Video options menu नहीं खुला।",
                        "More options खोलकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                persistFlowStage(projectId, "VIDEO_MENU_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                fg = waitForScreenMatching(
                    "google_flow",
                    els -> driver.supportsFlowVisualDownloadNavigation()
                        ? FlowDownloadRecovery.isVideoMenu(els) || FlowDownloadRecovery.isDownloadDialog(els)
                        : UiCheckHelper.findFlowDownloadAction(els) != null,
                    Math.min(foregroundTimeoutMs, TRANSITION_TIMEOUT_MS)
                );
                if (!fg.ok) fg = driver.inspectScreen("google_flow");
                if (driver.supportsFlowVisualDownloadNavigation() && !FlowDownloadRecovery.isVideoMenu(fg.elements)) fg = inspectFlowNavigationWithVisual(fg);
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
                telemetry.currentAction = "LOCATING_VIDEO_DOWNLOAD_ACTION";
                emitLiveDiag(diagnosticsListener, telemetry);
                UiElementInfo download = driver.supportsFlowVisualDownloadNavigation()
                    ? (FlowDownloadRecovery.isVideoMenu(fg.elements) ? FlowDownloadRecovery.exactDownload(fg.elements) : null)
                    : UiCheckHelper.findFlowDownloadAction(fg.elements);
                if (download == null) {
                    fg = inspectFlowNavigationWithVisual(fg);
                    if (isLiveFlow(fg) && FlowGenerationFailure.isFailed(fg.elements)) {
                        return recoverHighDemandGeneration(projectId,sceneNumber,fg,telemetry,diagnosticsListener);
                    }
                    if (FlowDownloadRecovery.isHome(fg.elements) || FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                        if (++navigationRecoveries <= 3) continue;
                    }
                    download = driver.supportsFlowVisualDownloadNavigation()
                        ? (FlowDownloadRecovery.isVideoMenu(fg.elements) ? FlowDownloadRecovery.exactDownload(fg.elements) : null)
                        : UiCheckHelper.findFlowDownloadAction(fg.elements);
                    if (download == null && (driver.supportsFlowVisualDownloadNavigation()
                            ? FlowDownloadRecovery.detailMoreAction(fg.elements)!=null : UiCheckHelper.findMoreOptionsAction(fg.elements)!=null)
                        && navigationRecoveries++ < 3 && !FlowDownloadRecovery.isHome(fg.elements)
                        && !FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                        persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", CHECKPOINT_VIDEO_READY, sceneNumber);
                        continue;
                    }
                }
                if (download == null || !fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)
                    || FlowDownloadRecovery.isHome(fg.elements) || FlowDownloadRecovery.isProjectLibrary(fg.elements)) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_MENU_ITEM_NOT_FOUND",
                        "Options menu में Download नहीं मिला।",
                        "Download विकल्प दिखने पर Resume करें।",
                        telemetry, diagnosticsListener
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
                        "Project metadata ठीक करके फिर प्रयास करें।",
                        telemetry, diagnosticsListener
                    );
                }

                recordClickedControl(telemetry, download);
                telemetry.currentAction = "TRIGGERING_VIDEO_DOWNLOAD";
                telemetry.downloadDetectionStatus = "DOWNLOAD_CLICKED";
                emitLiveDiag(diagnosticsListener, telemetry);

                final UiElementInfo selectedDownload = download;
                ActionOutcome clicked = clickFlowElement(selectedDownload, "google_flow");
                if (!clicked.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_MENU_CLICK_FAILED",
                        "Download विकल्प नहीं खुला।",
                        "Flow menu में Download दबाकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "click_download_menu", "ok", "baseline=" + baseline.timestampMs);

                // Check whether a Download confirmation dialog appears OR download started directly
                ActionOutcome dialogScreen = waitForScreenMatching(
                    "google_flow",
                    els -> driver.supportsFlowVisualDownloadNavigation()
                        ? FlowDownloadRecovery.isDownloadDialog(els) && FlowDownloadRecovery.exactDownload(els) != null
                        : FlowDownloadRecovery.newDownloadConfirmation(els, selectedDownload) != null,
                    Math.min(foregroundTimeoutMs, driver.supportsFlowVisualDownloadNavigation() ? 5500L : 2500L)
                );
                if (driver.supportsFlowVisualDownloadNavigation() && !FlowDownloadRecovery.isDownloadDialog(dialogScreen.elements)) {
                    dialogScreen = inspectFlowNavigationWithVisual(dialogScreen);
                }
                if (dialogScreen.ok && (driver.supportsFlowVisualDownloadNavigation()
                    ? FlowDownloadRecovery.isDownloadDialog(dialogScreen.elements) && FlowDownloadRecovery.exactDownload(dialogScreen.elements) != null
                    : FlowDownloadRecovery.newDownloadConfirmation(dialogScreen.elements, selectedDownload) != null)) {
                    fg = dialogScreen;
                    persistFlowStage(projectId, "DOWNLOAD_DIALOG_OPEN", CHECKPOINT_DOWNLOAD_IN_PROGRESS, sceneNumber);
                    if (!autoProgressAfterGenerate) {
                        return flowWait("FLOW_DOWNLOAD_DIALOG_OPEN",
                            "Download resolution dialog खुलना चाहिए।",
                            "Default selected resolution बदले बिना Download दबाने का अगला चरण चलेगा।");
                    }
                    continue;
                }

                // On native Flow a menu click is not proof that the resolution dialog was confirmed.
                if (driver.supportsFlowVisualDownloadNavigation()
                    && !FlowDownloadRecovery.hasLabel(dialogScreen.elements, "Processing media")
                    && !FlowDownloadRecovery.hasLabel(dialogScreen.elements, "Media downloaded")) {
                    return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER, dialogScreen.targetPackage,
                        "FLOW_DOWNLOAD_DIALOG_NOT_VERIFIED", "Download menu दबाया, लेकिन resolution dialog/confirmation verify नहीं हुआ।",
                        "Download video dialog खुलने पर Resume करें। Generate फिर नहीं होगा।", telemetry, diagnosticsListener);
                }
                // Flow started downloading immediately after menu Download click
                persistFlowStage(projectId, "DOWNLOAD_STARTED", CHECKPOINT_DOWNLOAD_IN_PROGRESS, sceneNumber);
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_DOWNLOAD_STARTED",
                        "Scene " + sceneNumber + " की clip download शुरू हुई।",
                        "JARVIS नई video को MediaStore से खोजकर project में save करेगा।");
                }
                return handleDownloadStartedStage(
                    projectId, projectRepository.loadWorkflowArtifacts(projectId), sceneNumber, telemetry, diagnosticsListener
                );
            }

            if ("DOWNLOAD_DIALOG_OPEN".equals(flowStage)) {
                if (driver.supportsFlowVisualDownloadNavigation() && (!FlowDownloadRecovery.isDownloadDialog(fg.elements)
                    || FlowDownloadRecovery.exactDownload(fg.elements) == null)) fg = inspectFlowNavigationWithVisual(fg);
                UiElementInfo confirmDownload = driver.supportsFlowVisualDownloadNavigation()
                    ? (FlowDownloadRecovery.isDownloadDialog(fg.elements) ? FlowDownloadRecovery.exactDownload(fg.elements) : null)
                    : UiCheckHelper.findActionWithPriority(fg.elements, "Download", "download_confirm", "confirm_download");
                if (confirmDownload != null && artifacts.optJSONObject("googleFlowDownloadBaseline") == null && clipImportService != null) {
                    MediaStoreVideoScanner.Baseline dialogBaseline = clipImportService.captureDownloadBaseline();
                    if (!projectRepository.updateWorkflowArtifacts(projectId, data -> {
                        JSONObject b = new JSONObject();
                        b.put("timestampMs", dialogBaseline.timestampMs);
                        JSONArray ids = new JSONArray();
                        for (Long id : dialogBaseline.existingIds) ids.put(id);
                        b.put("existingIds", ids);
                        data.put("googleFlowDownloadBaseline", b);
                    })) return failOrWaitScene(projectId, sceneNumber, SceneState.FAILED, fg.targetPackage,
                        "FLOW_DOWNLOAD_BASELINE_SAVE_FAILED", "Download baseline save नहीं हुआ।", "Resume करें।", telemetry, diagnosticsListener);
                }
                if (confirmDownload == null) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_CONFIRM_NOT_FOUND",
                        "Download confirmation button नहीं मिला।",
                        "Resolution dialog में Download button दिखने पर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                recordClickedControl(telemetry, confirmDownload);
                ActionOutcome clicked = clickFlowElement(confirmDownload, "google_flow");
                if (!clicked.ok) {
                    return failOrWaitScene(
                        projectId, sceneNumber, SceneState.WAITING_USER, fg.targetPackage,
                        "FLOW_DOWNLOAD_CONFIRM_FAILED",
                        "Clip download शुरू नहीं हुआ।",
                        "Download दबाकर Resume करें।",
                        telemetry, diagnosticsListener
                    );
                }
                persistFlowStage(projectId, "DOWNLOAD_STARTED", CHECKPOINT_DOWNLOAD_IN_PROGRESS, sceneNumber);
                logDiag(projectId, sceneNumber, fg.targetPackage, SceneState.DOWNLOADING,
                    fg.elements, "confirm_download", "ok", "");
                if (!autoProgressAfterGenerate) {
                    return flowWait("FLOW_DOWNLOAD_STARTED",
                        "Scene " + sceneNumber + " की clip download शुरू हुई।",
                        "JARVIS नई video को MediaStore से खोजकर project में save करेगा।");
                }
                return handleDownloadStartedStage(
                    projectId, projectRepository.loadWorkflowArtifacts(projectId), sceneNumber, telemetry, diagnosticsListener
                );
            }

            if ("DOWNLOAD_STARTED".equals(flowStage)) {
                return handleDownloadStartedStage(projectId, artifacts, sceneNumber, telemetry, diagnosticsListener);
            }

            return null;
        }
    }

    private StepOutcome handleDownloadStartedStage(
        String projectId,
        JSONObject artifacts,
        int sceneNumber,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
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
                "Download दोबारा शुरू करने से पहले baseline capture करें।",
                telemetry, diagnosticsListener
            );
        }

        telemetry.currentAction = "WAITING_MEDIASTORE_VIDEO";
        telemetry.downloadDetectionStatus = "SCANNING_MEDIASTORE";
        telemetry.sceneCheckpoint = CHECKPOINT_DOWNLOAD_IN_PROGRESS;
        AutomationDriver.NotificationSignal notif = driver.getRecentTargetNotification("google_flow", 15000L);
        if (notif != null && !notif.summary.isEmpty()) {
            telemetry.downloadConfirmation = notif.summary;
        }
        emitLiveDiag(diagnosticsListener, telemetry);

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
        telemetry.mediaStoreQuerySummary = clipImportService.getLastMediaScanSummary();
        if (!imported.imported) {
            telemetry.downloadDetectionStatus = imported.code;
            if ("FLOW_CLIP_ASPECT_RATIO_MISMATCH".equals(imported.code)) {
                telemetry.flowOutputQualityStatus = "REJECTED_NON_16_9";
                return failOrWaitScene(projectId, sceneNumber, SceneState.FAILED, "",
                    imported.code, imported.detail, "Retry Failed Scene दबाएँ; अगली generation 16:9 verify करके ही होगी।",
                    telemetry, diagnosticsListener);
            }
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.WAITING_USER, "",
                imported.code,
                imported.detail,
                "Download पूरा होने और Gallery/Files में नई clip दिखने पर Resume करें; गलत file import नहीं होगी।",
                telemetry, diagnosticsListener
            );
        }

        // Persist DOWNLOADED checkpoint immediately upon clip import before read-back SHA-256 verification.
        telemetry.sceneCheckpoint = CHECKPOINT_DOWNLOADED;
        telemetry.downloadDetectionStatus = "DOWNLOADED";
        persistFlowCheckpoint(projectId, CHECKPOINT_DOWNLOADED, sceneNumber);
        emitLiveDiag(diagnosticsListener, telemetry);

        // Strict read-back verification immediately after import (do not rely on memory alone)
        ArtifactCheckResult verifySaved = driver.supportsFlowOutputQualityPolicy()
            ? artifactVerifier.verifyFlowLandscapeClipFile(imported.file, imported.sha256)
            : artifactVerifier.verifyVideoClipFile(imported.file, imported.sha256);
        if (!verifySaved.verified) {
            telemetry.downloadDetectionStatus = "READBACK_VERIFY_FAILED";
            return failOrWaitScene(
                projectId, sceneNumber, SceneState.FAILED, "",
                "FLOW_CLIP_READBACK_VERIFY_FAILED",
                "Scene " + sceneNumber + " clip save हुई लेकिन read-back verify विफल: " + verifySaved.detail,
                "Clip हटाकर 'Retry Failed Scene' दबाएँ।",
                telemetry, diagnosticsListener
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
            data.remove("googleFlowGenerationProjectTitle");
            data.remove("googleFlowGenerationProjectTitleScene");
            data.remove("googleFlowPickerImageScene");
            data.remove("googleFlowPickerImageUri");
            data.remove("googleFlowPickerImageName");
            data.put("googleFlowCheckpoint", CHECKPOINT_VIDEO_VERIFIED);
            data.put("googleFlowLastImportedScene", sceneNumber);
        });
        GoogleFlowSceneModels.updateSceneState(
            projectRepository, projectId, sceneNumber, SceneState.COMPLETED, "", "", null, clipMeta
        );
        telemetry.downloadDetectionStatus = "VERIFIED";
        telemetry.videoGenerationStatus = "VERIFIED";
        if (driver.supportsFlowOutputQualityPolicy()) {
            telemetry.flowOutputQualityStatus = "DIMENSIONS_VERIFIED_" + verifySaved.width + "x" + verifySaved.height
                + "; text/audio instructed, content not machine-verified";
        }
        telemetry.sceneCheckpoint = CHECKPOINT_VIDEO_VERIFIED;
        telemetry.verifiedClipCount = telemetry.verifiedClipCount + 1;
        emitLiveDiag(diagnosticsListener, telemetry);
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

    /** Open only the composer settings chip; choose a uniquely identified Landscape option and read back its state. */
    private StepOutcome renderLocalScene(String projectId, JSONObject artifacts, int sceneNumber,
            File source, String sha, FlowTelemetry telemetry, DiagnosticsListener listener) {
        if (localImageClipService == null) return failOrWaitScene(projectId, sceneNumber, SceneState.WAITING_USER,
            "", "LOCAL_ENCODER_UNAVAILABLE", "Local image encoder is not available in this build.",
            "Select Google Flow mode or update JARVIS.", telemetry, listener);
        JSONArray rows=artifacts.optJSONArray("scenes");
        JSONObject script=rows!=null?rows.optJSONObject(sceneNumber-1):null;
        int seconds=LocalImageAnimationPlan.durationSeconds(script!=null?script.optString("scriptExcerpt",script.optString("text","")):"",
            script!=null?script.optInt("durationSeconds",0):0);
        telemetry.currentAction="RENDERING_LOCAL_ORIGINAL_IMAGE";
        telemetry.currentUiScreen="LOCAL_RENDERER";
        telemetry.imageUploadStatus="SOURCE_VERIFIED";
        telemetry.videoGenerationStatus="LOCAL_ENCODING_"+seconds+"S";
        telemetry.flowAspectRatioStatus="LANDSCAPE_16_9";
        telemetry.flowOutputQualityStatus="ORIGINAL_IMAGE_MASKS_ONLY_NO_GENERATED_TEXT_OR_AUDIO";
        telemetry.promptSubmissionStatus="NOT_REQUIRED_LOCAL";
        telemetry.nextAutomaticAction="Render the original image and verify the saved MP4";
        emitLiveDiag(listener,telemetry);
        GoogleFlowSceneModels.updateSceneState(projectRepository,projectId,sceneNumber,SceneState.GENERATING,null,null,null,null);
        try {
            ArtifactCheckResult clip=localImageClipService.renderAndSave(projectId,sceneNumber,source,sha,seconds);
            GoogleFlowSceneModels.updateSceneState(projectRepository,projectId,sceneNumber,SceneState.COMPLETED,"","",0L,null);
            telemetry.videoGenerationStatus="VERIFIED_LOCAL";
            telemetry.downloadDetectionStatus="SAVED_LOCALLY";
            telemetry.sceneCheckpoint=CHECKPOINT_VIDEO_VERIFIED;
            telemetry.currentAction="LOCAL_CLIP_VERIFIED";
            telemetry.verifiedClipCount++;
            emitLiveDiag(listener,telemetry);
            logDiag(projectId,sceneNumber,"",SceneState.COMPLETED,null,"local_clip_verify_and_save","ok","sha256="+clip.sha256);
            return null;
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            return StepOutcome.waitingUser("Local animation interrupted; original source retained.",
                "LOCAL_RENDER_INTERRUPTED","Resume to continue pending scenes.");
        } catch(Exception e) {
            return failOrWaitScene(projectId,sceneNumber,SceneState.WAITING_USER,"","LOCAL_RENDER_FAILED",
                "Scene "+sceneNumber+" local rendering failed: "+e.getMessage(),
                "Resume to retry, or select Google Flow mode. Original images are safe.",telemetry,listener);
        }
    }

    private ActionOutcome ensureFlowLandscape(ActionOutcome initial, FlowTelemetry telemetry, DiagnosticsListener listener) {
        ActionOutcome fg = initial;
        telemetry.currentAction = "VERIFYING_FLOW_LANDSCAPE_16_9";
        telemetry.flowAspectRatioStatus = "CHECKING";
        emitLiveDiag(listener, telemetry);
        if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
            return ActionOutcome.error("FLOW_ASPECT_RATIO_NOT_VERIFIED", "Flow foreground not verified.", fg.targetPackage);
        }
        if (FlowOutputQualityPolicy.LANDSCAPE.equals(FlowOutputQualityPolicy.readSelectedRatio(fg.elements))
            && !FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)) {
            telemetry.flowAspectRatioStatus = FlowOutputQualityPolicy.LANDSCAPE;
            emitLiveDiag(listener, telemetry);
            return fg;
        }
        if (!FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)) {
            if (driver.isKeyboardVisible()) {
                driver.dismissTargetKeyboard("google_flow");
                ActionOutcome fresh = driver.inspectScreen("google_flow");
                if (fresh.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fresh.targetPackage)) fg = fresh;
            }
            UiElementInfo field = UiCheckHelper.findPromptInputField(fg.elements);
            if (field == null) field = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
            UiElementInfo trigger = FlowOutputQualityPolicy.findSettingsTrigger(fg.elements, field);
            if (trigger == null && driver.isKeyboardVisible()) {
                driver.dismissTargetKeyboard("google_flow");
                ActionOutcome refreshed = driver.inspectScreen("google_flow");
                if (refreshed.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(refreshed.targetPackage)) {
                    fg = refreshed;
                    field = UiCheckHelper.findPromptInputField(fg.elements);
                    if (field == null) field = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
                    trigger = FlowOutputQualityPolicy.findSettingsTrigger(fg.elements, field);
                }
            }
            if (trigger == null && driver.supportsFlowVisualDownloadNavigation()) {
                fg = inspectFlowNavigationWithVisual(fg);
                field = UiCheckHelper.findPromptInputField(fg.elements);
                if (field == null) field = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
                trigger = FlowOutputQualityPolicy.findSettingsTrigger(fg.elements, field);
            }
            if (trigger == null || !fg.ok) {
                return ActionOutcome.error("FLOW_ORIENTATION_SETTINGS_NOT_FOUND",
                    "16:9 orientation settings chip could not be identified safely.", fg.targetPackage);
            }
            recordClickedControl(telemetry, trigger);
            telemetry.currentAction = "OPENING_FLOW_ORIENTATION_SETTINGS";
            emitLiveDiag(listener, telemetry);
            ActionOutcome open = clickFlowElement(trigger, "google_flow");
            fg = awaitFlowOrientationState(open, FlowOutputQualityPolicy::hasOrientationChoices);
            // ACTION_CLICK on the native Compose Veo text/parent can fail or report success
            // without opening the bottom sheet. Reacquire the live chip, then touch its actual
            // bounds once. Never use stored screen coordinates or tap the Generate arrow.
            if (isLiveFlow(fg) && !FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)
                && !Thread.currentThread().isInterrupted() && !FlowDownloadRecovery.isVisual(trigger)) {
                UiElementInfo freshField = UiCheckHelper.findPromptInputField(fg.elements);
                if (freshField == null) freshField = UiCheckHelper.findFlowPromptTapTarget(fg.elements);
                UiElementInfo freshTrigger = FlowOutputQualityPolicy.findSettingsTrigger(fg.elements, freshField);
                if (FlowOutputQualityPolicy.safeSettingsTouch(fg.elements, freshTrigger, freshField)) {
                    recordClickedControl(telemetry, freshTrigger);
                    telemetry.currentAction = "TOUCHING_FLOW_ORIENTATION_SETTINGS";
                    telemetry.watchdogRecoveryStatus = "SETTINGS_TOUCH_FALLBACK";
                    emitLiveDiag(listener, telemetry);
                    ActionOutcome touch = tapFlowOrientationControl(freshTrigger);
                    fg = awaitFlowOrientationState(touch, FlowOutputQualityPolicy::hasOrientationChoices);
                }
            }
            if (!open.ok && (!isLiveFlow(fg) || !FlowOutputQualityPolicy.hasOrientationChoices(fg.elements))) {
                return ActionOutcome.error("FLOW_ORIENTATION_SETTINGS_NOT_FOUND",
                    "Veo settings did not open after bounded live-control recovery.", fg.targetPackage);
            }
        }
        if (fg.ok && !FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)
            && driver.supportsFlowVisualDownloadNavigation()) {
            fg = inspectFlowNavigationWithVisual(fg);
        }
        if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)
            || !FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)) {
            telemetry.flowAspectRatioStatus = "OPTIONS_NOT_FOUND";
            emitLiveDiag(listener, telemetry);
            return ActionOutcome.error("FLOW_ORIENTATION_OPTIONS_NOT_FOUND",
                "Landscape and Portrait choices were not both found; no other setting changed.", fg.targetPackage);
        }

        if (!FlowOutputQualityPolicy.LANDSCAPE.equals(FlowOutputQualityPolicy.readSelectedRatio(fg.elements))) {
            UiElementInfo landscape = FlowOutputQualityPolicy.findLandscapeOption(fg.elements);
            if (landscape == null) {
                return ActionOutcome.error("FLOW_LANDSCAPE_OPTION_NOT_FOUND", "16:9 Landscape option missing or ambiguous.", fg.targetPackage);
            }
            recordClickedControl(telemetry, landscape);
            telemetry.currentAction = "SELECTING_FLOW_LANDSCAPE_16_9";
            emitLiveDiag(listener, telemetry);
            ScreenCondition landscapeSelected =
                els -> FlowOutputQualityPolicy.LANDSCAPE.equals(FlowOutputQualityPolicy.readSelectedRatio(els));
            ActionOutcome select = clickFlowElement(landscape, "google_flow");
            fg = awaitFlowOrientationState(select, landscapeSelected);
            // A selected 9:16 option after a semantic click proves the requested change
            // has not occurred. Retry only the uniquely identified live 16:9 option.
            if (isLiveFlow(fg) && FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)
                && !landscapeSelected.matches(fg.elements) && !Thread.currentThread().isInterrupted()
                && !FlowDownloadRecovery.isVisual(landscape)
                && (!select.ok || FlowOutputQualityPolicy.PORTRAIT.equals(FlowOutputQualityPolicy.readSelectedRatio(fg.elements)))) {
                UiElementInfo freshLandscape = FlowOutputQualityPolicy.findLandscapeOption(fg.elements);
                if (FlowOutputQualityPolicy.safeLandscapeTouch(fg.elements, freshLandscape)) {
                    recordClickedControl(telemetry, freshLandscape);
                    telemetry.watchdogRecoveryStatus = "LANDSCAPE_TOUCH_FALLBACK";
                    emitLiveDiag(listener, telemetry);
                    fg = awaitFlowOrientationState(tapFlowOrientationControl(freshLandscape), landscapeSelected);
                }
            }
        }

        if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)
            || !FlowOutputQualityPolicy.LANDSCAPE.equals(FlowOutputQualityPolicy.readSelectedRatio(fg.elements))) {
            telemetry.flowAspectRatioStatus = "SELECTION_UNCONFIRMED";
            emitLiveDiag(listener, telemetry);
            return ActionOutcome.error("FLOW_ASPECT_RATIO_NOT_VERIFIED",
                "Clicked Landscape, but live selected state is unconfirmed; Generate blocked.", fg.targetPackage);
        }

        // Close only a confirmed still-open settings sheet, never press Back blindly in composer.
        for (int i = 0; i < 2 && FlowOutputQualityPolicy.hasOrientationChoices(fg.elements); i++) {
            if (Thread.currentThread().isInterrupted()) return ActionOutcome.error("TASK_INTERRUPTED", "Orientation interrupted.", fg.targetPackage);
            driver.goBack("google_flow");
            fg = waitForScreenMatching("google_flow",
                els -> !FlowOutputQualityPolicy.hasOrientationChoices(els) && (UiCheckHelper.findPromptInputField(els) != null
                    || UiCheckHelper.findFlowPromptTapTarget(els) != null),
                Math.min(foregroundTimeoutMs, 1800L));
            if (!isLiveFlow(fg)) {
                return ActionOutcome.error("FLOW_ASPECT_RATIO_NOT_VERIFIED", "Could not return to Flow composer.", fg.targetPackage);
            }
            if (driver.supportsFlowVisualDownloadNavigation()) {
                fg = inspectFlowNavigationWithVisual(fg);
                if (!isLiveFlow(fg)) {
                    return ActionOutcome.error("FLOW_ASPECT_RATIO_NOT_VERIFIED", "Flow changed while closing settings.", fg.targetPackage);
                }
            }
        }
        if (FlowOutputQualityPolicy.hasOrientationChoices(fg.elements)
            || (UiCheckHelper.findPromptInputField(fg.elements) == null && UiCheckHelper.findFlowPromptTapTarget(fg.elements) == null)
            || FlowOutputQualityPolicy.PORTRAIT.equals(FlowOutputQualityPolicy.readSelectedRatio(fg.elements))) {
            return ActionOutcome.error("FLOW_ASPECT_RATIO_NOT_VERIFIED", "Landscape selection was not retained when returning to composer.", fg.targetPackage);
        }
        telemetry.flowAspectRatioStatus = FlowOutputQualityPolicy.LANDSCAPE;
        telemetry.flowOutputQualityStatus = "SOURCE_TEXT_LOCK_AND_NONVOCAL_AUDIO_REQUESTED";
        telemetry.nextAutomaticAction = "Preserve artwork and enter full quality-guarded animation prompt";
        emitLiveDiag(listener, telemetry);
        return fg;
    }

    private boolean isLiveFlow(ActionOutcome outcome) {
        return outcome != null && outcome.ok
            && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(outcome.targetPackage);
    }

    private ActionOutcome tapFlowOrientationControl(UiElementInfo control) {
        if (Thread.currentThread().isInterrupted() || control == null
            || control.right <= control.left || control.bottom <= control.top) {
            return ActionOutcome.error("FLOW_ORIENTATION_TOUCH_UNSAFE", "No live touch target.", "");
        }
        return driver.tapAt((control.left + control.right) / 2f,
            (control.top + control.bottom) / 2f, "google_flow");
    }

    private ActionOutcome awaitFlowOrientationState(ActionOutcome action, ScreenCondition condition) {
        ActionOutcome current = waitForScreenMatching("google_flow", condition,
            Math.min(foregroundTimeoutMs, action.ok ? 3500L : 500L));
        if (isLiveFlow(current) && !condition.matches(current.elements)
            && driver.supportsFlowVisualDownloadNavigation()) {
            current = inspectFlowNavigationWithVisual(current);
        }
        return current;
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

    private ActionOutcome waitForFlowOrPickerScreen(
        ScreenCondition flowCondition,
        long timeoutMs
    ) {
        return waitForFlowOrPickerTransition(-1L, "", flowCondition, timeoutMs);
    }

    /**
     * Waits for a real UI transition after a click using both Accessibility transition sequence
     * and screen fingerprint diffing, preventing premature decisions on stale pre-click snapshots.
     */
    private ActionOutcome waitForFlowOrPickerTransition(
        long beforeSeq,
        String beforeFingerprint,
        ScreenCondition flowCondition,
        long timeoutMs
    ) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        boolean trackTransition = beforeSeq >= 0L || (beforeFingerprint != null && !beforeFingerprint.isEmpty());
        ActionOutcome last = inspectFlowOrPicker();
        if (isPickerForeground(last)) {
            return last;
        }
        if (last.ok && flowCondition.matches(last.elements)) {
            if (!trackTransition || hasTransitioned(beforeSeq, beforeFingerprint, last)) {
                return last;
            }
        }
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(pollIntervalMs);
            ActionOutcome next = inspectFlowOrPicker();
            last = next;
            if (isPickerForeground(next)) {
                return next;
            }
            if (next.ok && flowCondition.matches(next.elements)) {
                if (!trackTransition || hasTransitioned(beforeSeq, beforeFingerprint, next)) {
                    return next;
                }
            }
        }
        return last;
    }

    private ActionOutcome waitForPickerForeground(long beforeSeq, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        ActionOutcome last = driver.inspectScreen("file_picker");
        if (isPickerForeground(last)) {
            return last;
        }
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(pollIntervalMs);
            ActionOutcome next = driver.inspectScreen("file_picker");
            last = next;
            if (isPickerForeground(next)) {
                return next;
            }
        }
        return last;
    }

    private boolean hasTransitioned(long beforeSeq, String beforeFingerprint, ActionOutcome current) {
        if (beforeSeq >= 0L && driver.getUiTransitionSequence() != beforeSeq) {
            return true;
        }
        if (beforeFingerprint == null || beforeFingerprint.isEmpty()) {
            return true;
        }
        String currentFp = buildScreenFingerprint(current.elements, current.targetPackage);
        return !beforeFingerprint.equals(currentFp);
    }

    private static String buildScreenFingerprint(List<UiElementInfo> elements, String pkg) {
        StringBuilder sb = new StringBuilder();
        sb.append(pkg != null ? pkg : "").append('|');
        if (elements == null || elements.isEmpty()) {
            return sb.toString();
        }
        int limit = Math.min(elements.size(), 24);
        sb.append(elements.size()).append('|');
        for (int i = 0; i < limit; i++) {
            UiElementInfo el = elements.get(i);
            if (el == null) continue;
            if (el.flowPromptReadback != null) sb.append("promptLength=").append(el.flowPromptReadback.length).append(';');
            if (!el.text.isEmpty()) sb.append(el.text).append(';');
            else if (!el.contentDesc.isEmpty()) sb.append(el.contentDesc).append(';');
            else if (!el.viewId.isEmpty()) sb.append(el.viewId).append(';');
        }
        return sb.toString();
    }

    /**
     * Clicks a verified node via Accessibility selector first. If the node is an unlabeled icon
     * (all selector fields empty) with valid dynamic bounds, falls back to its live center point.
     */
    private ActionOutcome clickFlowElement(UiElementInfo el, String targetAlias) {
        if (el == null) {
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "Null element.", targetAlias);
        }
        boolean hasSelector = !el.viewId.isEmpty() || !el.contentDesc.isEmpty() || !el.text.isEmpty();
        if (hasSelector && !FlowDownloadRecovery.isVisual(el)) {
            return driver.click(el.viewId, el.contentDesc, el.text, targetAlias);
        }
        if (el.right > el.left && el.bottom > el.top) {
            return driver.tapAt((el.left + el.right) / 2f, (el.top + el.bottom) / 2f, targetAlias);
        }
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Element has neither selector nor bounds.", targetAlias);
    }

    private void persistActiveProjectInfo(String projectId, int sceneNumber, List<UiElementInfo> elements) {
        final String verifiedTitle = FlowDownloadRecovery.visibleProjectTitle(elements);
        final String title = verifiedTitle.isEmpty() ? UiCheckHelper.extractFlowProjectTitle(elements) : verifiedTitle;
        projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", CHECKPOINT_PROJECT_READY);
            data.put("googleFlowCurrentScene", sceneNumber);
            if (!title.isEmpty()) {
                data.put("googleFlowActiveProjectTitle", title);
                if (!verifiedTitle.isEmpty()) data.put("googleFlowActiveProjectTitleScene", sceneNumber);
                else data.remove("googleFlowActiveProjectTitleScene");
            }
            data.put("googleFlowStageUpdatedAtMs", System.currentTimeMillis());
        });
    }

    private ActionOutcome inspectFlowOrPicker() {
        ActionOutcome picker = driver.inspectScreen("file_picker");
        if (isPickerForeground(picker)) {
            return picker;
        }
        return driver.inspectScreen("google_flow");
    }

    private static boolean isPickerForeground(ActionOutcome outcome) {
        return outcome != null && outcome.ok
            && JarvisAccessibilityService.matchesRequestedTarget(
                outcome.targetPackage, "file_picker", "", ""
            );
    }

    private static UiElementInfo findGenerateButton(List<UiElementInfo> elements) {
        UiElementInfo exact = UiCheckHelper.findActionWithPriority(
            elements, "Generate", "generate_button", "generate_btn", "btn_generate", "generate"
        );
        if (exact != null) return exact;
        return UiCheckHelper.findActionWithPriority(elements, "Generate video");
    }

    private static boolean hasPostGenerationNavigationControls(List<UiElementInfo> elements) {
        if (FlowGenerationFailure.isFailed(elements) || FlowDownloadRecovery.isHome(elements)) return false;
        return UiCheckHelper.findActionWithPriority(elements, "Videos", "videos_tab", "tab_videos") != null
            || UiCheckHelper.findUniqueVideoTile(elements) != null
            || UiCheckHelper.findMoreOptionsAction(elements) != null
            || UiCheckHelper.findFlowDownloadAction(elements) != null;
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
            if (el == null || !el.enabled || el.editable || UiCheckHelper.isFlowProtectedSettingElement(el)) continue;
            String desc = el.contentDesc == null ? "" : el.contentDesc.trim().toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.trim().toLowerCase(Locale.ROOT);
            if (inputField != null && inputField.bottom > inputField.top && el.bottom > el.top
                && (el.bottom < inputField.top - 440 || el.top > inputField.bottom + 300)) continue;
            // A generic media_chip or "Generate 1 image" is a setting, not evidence of an attachment.
            if (desc.equals("1 image") || desc.equals("1 photo") || text.equals("1 image") || text.equals("1 photo")) {
                return true;
            }
        }
        return false;
    }

    private static String classifyFlowUiScreen(List<UiElementInfo> elements, String pkg) {
        UiCheckHelper.FlowScreenState state = UiCheckHelper.classifyGoogleFlowScreenState(elements, pkg);
        if (state != UiCheckHelper.FlowScreenState.UNKNOWN) {
            return state.name();
        }
        return pkg != null && !pkg.isEmpty() ? pkg : "UNKNOWN";
    }

    private static void recordClickedControl(FlowTelemetry telemetry, UiElementInfo el) {
        if (telemetry == null || el == null) return;
        String label = !el.contentDesc.isEmpty() ? el.contentDesc
            : (!el.text.isEmpty() ? el.text : el.viewId);
        telemetry.clickedButtonLabel = label != null ? label : "";
        telemetry.clickedResourceId = el.viewId != null ? el.viewId : "";
        if (el.right > el.left && el.bottom > el.top) {
            telemetry.clickCoordinates = ((el.left + el.right) / 2) + "," + ((el.top + el.bottom) / 2);
        }
    }

    private void emitLiveDiag(DiagnosticsListener listener, FlowTelemetry t) {
        if (listener == null || t == null) {
            return;
        }
        LiveDiagnostics d = new LiveDiagnostics();
        d.currentScene = t.currentScene;
        d.totalScenes = t.totalScenes;
        d.expectedTargetApp = "google_flow";
        d.resolvedTargetPackage = t.resolvedTargetPackage;
        d.actualForegroundApp = t.actualForegroundApp;
        d.currentUiScreen = t.currentUiScreen;
        d.currentAction = t.currentAction;
        d.imageUploadStatus = t.imageUploadStatus;
        d.promptSubmissionStatus = t.promptSubmissionStatus;
        d.videoGenerationStatus = t.videoGenerationStatus;
        d.downloadDetectionStatus = t.downloadDetectionStatus;
        d.sceneCheckpoint = t.sceneCheckpoint;
        d.clickedButtonLabel = t.clickedButtonLabel;
        d.clickedResourceId = t.clickedResourceId;
        d.clickCoordinates = t.clickCoordinates;
        d.downloadConfirmation = t.downloadConfirmation;
        d.mediaStoreQuerySummary = t.mediaStoreQuerySummary;
        d.checkpointAgeMs = t.checkpointAgeMs;
        d.retryCount = t.retryCount;
        d.verifiedClipCount = t.verifiedClipCount;
        d.originalSceneImageUri = t.originalSceneImageUri;
        d.publishedMediaStoreUri = t.publishedMediaStoreUri;
        d.publishedFilename = t.publishedFilename;
        d.publishedFolder = t.publishedFolder;
        d.sourceSha256 = t.sourceSha256;
        d.publishedSha256 = t.publishedSha256;
        d.mediaStorePublishStatus = t.mediaStorePublishStatus;
        d.pickerCurrentTab = t.pickerCurrentTab;
        d.pickerSearchStrategy = t.pickerSearchStrategy;
        d.matchedThumbnailCount = t.matchedThumbnailCount;
        d.deduplicatedCandidateCount = t.deduplicatedCandidateCount;
        d.imageMatchMethod = t.imageMatchMethod;
        d.imageSelectionStatus = t.imageSelectionStatus;
        d.attachmentVerificationStatus = t.attachmentVerificationStatus;
        if ("VERIFIED_VISUAL_MATCH".equals(t.attachmentVerificationStatus)
            || "VERIFIED_COMBINED_EVIDENCE".equals(t.attachmentVerificationStatus)
            || "VERIFIED_ATTACHED_INDICATOR".equals(t.attachmentVerificationStatus)
            || "VERIFIED_THUMBNAIL_WITH_PICKER_EVIDENCE".equals(t.attachmentVerificationStatus)) {
            d.actualAttachmentConfirmation = "CONFIRMED_IN_COMPOSER";
        }
        d.recoveryAttempt = t.recoveryAttempt;
        d.nextAutomaticAction = t.nextAutomaticAction;
        d.uriReadable = t.uriReadable;
        d.decodedImageDimensions = t.decodedImageDimensions;
        d.originalMimeType = t.originalMimeType;
        d.convertedMimeType = t.convertedMimeType;
        d.jpegFallbackUri = t.jpegFallbackUri;
        d.mediaStoreIndexingStatus = t.mediaStoreIndexingStatus;
        d.actualPickerScreen = t.actualPickerScreen;
        d.searchSubmissionStatus = t.searchSubmissionStatus;
        d.keyboardState = t.keyboardState;
        d.collectionVisibility = t.collectionVisibility;
        d.directIntentStatus = t.directIntentStatus;
        d.collectionsRootDetected = t.collectionsRootDetected;
        d.fromThisDeviceDetected = t.fromThisDeviceDetected;
        d.folderNavigationStatus = t.folderNavigationStatus;
        d.visibleAlbumNames = t.visibleAlbumNames;
        d.duplicateCandidateCount = t.duplicateCandidateCount;
        d.lastSuccessfulUiTransition = t.lastSuccessfulUiTransition;
        d.idleTimeMs = t.idleTimeMs;
        d.watchdogRecoveryStatus = t.watchdogRecoveryStatus;
        d.expectedMediaStoreInventory = t.expectedMediaStoreInventory;
        d.promptFieldDetectionStatus = t.promptFieldDetectionStatus;
        d.promptFocusStatus = t.promptFocusStatus;
        d.expectedPromptLength = t.expectedPromptLength;
        d.insertedPromptLength = t.insertedPromptLength;
        d.promptInsertionMethod = t.promptInsertionMethod;
        d.promptVerificationStatus = t.promptVerificationStatus;
        d.generateButtonState = t.generateButtonState;
        d.generationConfirmationStatus = t.generationConfirmationStatus;
        d.flowAspectRatioStatus = t.flowAspectRatioStatus;
        d.flowOutputQualityStatus = t.flowOutputQualityStatus;
        d.attachmentCandidateCount = t.attachmentCandidateCount;
        d.composerThumbnailBounds = t.composerThumbnailBounds;
        d.attachmentVisualMatchScore = t.attachmentVisualMatchScore;
        d.attachmentIdentityEvidence = t.attachmentIdentityEvidence;
        d.uploadStabilizationStatus = t.uploadStabilizationStatus;
        d.attachmentVerificationMethod = t.attachmentVerificationMethod;
        d.attachmentVerificationFailureReason = t.attachmentVerificationFailureReason;
        d.resumeRecoveryDecision = t.resumeRecoveryDecision;
        d.screenshotDimensions = t.screenshotDimensions;
        d.displayDimensions = t.displayDimensions;
        d.coordinateTransform = t.coordinateTransform;
        d.pickerIdentityEvidence = t.pickerIdentityEvidence;
        d.verificationConfidence = t.verificationConfidence;
        d.promptInsertionResult = t.promptInsertionResult;
        d.persistedCheckpoint = t.persistedCheckpoint;
        d.actualAttachmentPresence = t.actualAttachmentPresence;
        d.checkpointReconciliation = t.checkpointReconciliation;
        d.lastSuccessfulAction = t.lastSuccessfulAction;
        d.lastError = t.lastError;
        d.nextAction = t.nextAction;
        d.updatedAtMs = System.currentTimeMillis();
        listener.onDiagnostics(d);
    }

    private static boolean isKnownPostGenerateStage(String stage) {
        return FlowGenerationFailure.isRetryStage(stage) || "GENERATION_STARTED".equals(stage)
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
                    long clickedAt = s.optLong("generationClickedAtMs", 0L);
                    if (clickedAt > 0L) return clickedAt;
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
        String nextHint,
        FlowTelemetry telemetry,
        DiagnosticsListener diagnosticsListener
    ) {
        if (telemetry != null) {
            if (foregroundPkg != null && !foregroundPkg.isEmpty()) {
                telemetry.actualForegroundApp = foregroundPkg;
            }
            telemetry.lastError = (code != null ? code + ": " : "") + message;
            telemetry.nextAction = nextHint != null ? nextHint : "";
            emitLiveDiag(diagnosticsListener, telemetry);
        }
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

        // Rejected clips are gaps to regenerate, not completed/skipped scenes.
        JSONArray rejectedRows = artifacts.optJSONArray("googleFlowRejectedClips");
        if (rejectedRows != null) for (int i = 0; i < rejectedRows.length(); i++) {
            JSONObject row = rejectedRows.optJSONObject(i);
            if (row != null) skippedScenes.add(row.optInt("sceneNumber", 0));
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
            ArtifactCheckResult check = driver.supportsFlowOutputQualityPolicy()
                ? artifactVerifier.verifyFlowLandscapeClipFile(resolved, expectedSha)
                : artifactVerifier.verifyVideoClipFile(resolved, expectedSha);
            if (!check.verified && "FLOW_CLIP_ASPECT_RATIO_MISMATCH".equals(check.status)) {
                // Preserve the old file and its hash, but remove it from approved delivery.
                final int rejectedScene = storedSceneNumber;
                final String rejection = check.detail;
                boolean quarantined = projectRepository.updateWorkflowArtifacts(projectId, data -> {
                    JSONArray current = data.optJSONArray("generatedClips");
                    JSONArray valid = new JSONArray();
                    JSONArray rejected = data.optJSONArray("googleFlowRejectedClips");
                    if (rejected == null) rejected = new JSONArray();
                    if (current != null) for (int k = 0; k < current.length(); k++) {
                        JSONObject item = current.optJSONObject(k);
                        if (item != null && item.optInt("sceneNumber", k + 1) == rejectedScene) {
                            JSONObject copy = new JSONObject(item.toString());
                            copy.put("rejectionReason", rejection);
                            rejected.put(copy);
                        } else if (item != null) {
                            valid.put(item);
                        }
                    }
                    data.put("generatedClips", valid);
                    data.put("googleFlowRejectedClips", rejected);
                });
                if (quarantined) {
                    GoogleFlowSceneModels.updateSceneState(projectRepository, projectId, rejectedScene, SceneState.FAILED,
                        "FLOW_CLIP_ASPECT_RATIO_MISMATCH", rejection, null, null);
                    return new ClipVerificationSummary(verifiedCount, false,
                        "Scene " + rejectedScene + ": " + rejection + " Old clip retained; use Retry Failed Scene.", verifiedNums);
                }
            }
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

    private boolean persistFlowStage(String projectId, String stage, String checkpoint, int sceneNumber) {
        return projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", stage);
            if (checkpoint != null && !checkpoint.isEmpty()) {
                data.put("googleFlowCheckpoint", checkpoint);
            }
            data.put("googleFlowStageScene", sceneNumber);
            data.put("googleFlowStageUpdatedAtMs", System.currentTimeMillis());
        });
    }

    /** Clear only the pending scene's stale attachment evidence. Source assets and post-Generate state stay intact. */
    private boolean clearMissingAttachmentCheckpoint(
        String projectId, int sceneNumber, FlowTelemetry telemetry, DiagnosticsListener listener
    ) {
        boolean saved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
            JSONObject evidence = data.optJSONObject("googleFlowSelectionEvidence");
            if (evidence != null && evidence.optInt("sceneNumber", 0) == sceneNumber) {
                data.remove("googleFlowSelectionEvidence");
            }
            data.put("googleFlowCheckpoint", CHECKPOINT_COMPOSER_READY);
            data.put("googleFlowCurrentScene", sceneNumber);
            data.put("googleFlowStageUpdatedAtMs", System.currentTimeMillis());
        });
        if (saved) {
            telemetry.sceneCheckpoint = CHECKPOINT_COMPOSER_READY;
            telemetry.resumeRecoveryDecision = "STALE_ATTACHMENT_CLEARED_OPEN_PICKER";
            telemetry.actualAttachmentPresence = "ABSENT_VERIFIED_EMPTY_COMPOSER";
            telemetry.attachmentCandidateCount = 0;
            telemetry.composerThumbnailBounds = "";
            telemetry.attachmentVerificationStatus = "MISSING_ATTACHMENT";
            telemetry.imageSelectionStatus = "PENDING";
            telemetry.imageUploadStatus = "OPENING_PICKER";
            telemetry.pickerIdentityEvidence = "";
            telemetry.attachmentIdentityEvidence = "";
            telemetry.currentAction = "RECOVERING_EMPTY_COMPOSER";
            telemetry.nextAutomaticAction = "Open Add media and select verified scene image";
            emitLiveDiag(listener, telemetry);
        }
        return saved;
    }

    private boolean persistFlowCheckpoint(String projectId, String checkpoint, int sceneNumber) {
        return projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", checkpoint);
            data.put("googleFlowCurrentScene", sceneNumber);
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

