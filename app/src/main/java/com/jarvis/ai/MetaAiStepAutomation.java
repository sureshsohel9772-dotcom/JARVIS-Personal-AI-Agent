package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ImageArtifactImporter.CandidateProbe;
import com.jarvis.ai.ImageArtifactImporter.ImageImportCandidate;
import com.jarvis.ai.ImageArtifactImporter.ImportBatchResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 6 Meta AI automation handler:
 * - Verifies already-saved generatedImages via ArtifactVerifier + SHA-256.
 * - Enforces Android 12/13/14+ media permissions before MediaStore auto-save (returning WAITING_USER if denied).
 * - Launches Meta AI with isolated session/epoch, submits image prompt, waits for generation completion,
 *   recovers composer via safe UI controls or Back, and finds Download/Save via accessibility, visual glyphs,
 *   overflow menu, preview tap, or viewer Share-neighbor fallback.
 * - Snapshots pre-download MediaStore timestamp + IDs BEFORE clicking Download, persists download checkpoint,
 *   queries ONLY new images saved after baseline, copies & SHA-256 verifies them, and advances cleanly.
 */
public class MetaAiStepAutomation {

    public static final String META_AI_URL = "https://www.meta.ai";
    public static final String CHECKPOINT_PROMPT_PENDING = "PROMPT_PENDING";
    public static final String CHECKPOINT_SEND_ATTEMPTED = "SEND_ATTEMPTED";
    public static final String CHECKPOINT_PROMPT_SUBMITTED = "PROMPT_SUBMITTED";
    public static final String CHECKPOINT_IMAGE_GENERATING = "IMAGE_GENERATING";
    public static final String CHECKPOINT_IMAGE_READY = "IMAGE_READY";
    public static final String CHECKPOINT_DOWNLOAD_PENDING = "DOWNLOAD_PENDING";
    public static final String CHECKPOINT_DOWNLOAD_IN_PROGRESS = "DOWNLOAD_IN_PROGRESS";
    public static final String CHECKPOINT_IMAGE_DOWNLOADED = "IMAGE_DOWNLOADED";
    public static final String CHECKPOINT_IMAGE_VERIFIED = "IMAGE_VERIFIED";

    // V1537/V1538 live dashboard diagnostic events for Meta AI automatic send & pipeline tracing.
    public static final String EVENT_META_AI_FOREGROUND_VERIFIED = "META_AI_FOREGROUND_VERIFIED";
    public static final String EVENT_COMPOSER_FOUND = "COMPOSER_FOUND";
    public static final String EVENT_EXACT_PROMPT_VERIFIED = "EXACT_PROMPT_VERIFIED";
    public static final String EVENT_KEYBOARD_OPEN_DETECTED = "KEYBOARD_OPEN_DETECTED";
    public static final String EVENT_BLUE_SEND_BUTTON_FOUND = "BLUE_SEND_BUTTON_FOUND";
    public static final String EVENT_SEND_BOUNDS_VERIFIED = "SEND_BOUNDS_VERIFIED";
    public static final String EVENT_SEND_CLICK_ATTEMPTED = "SEND_CLICK_ATTEMPTED";
    public static final String EVENT_SEND_GESTURE_COMPLETED = "SEND_GESTURE_COMPLETED";
    public static final String EVENT_SEND_SUBMISSION_VERIFIED = "SEND_SUBMISSION_VERIFIED";
    public static final String EVENT_IMAGE_GENERATING = "IMAGE_GENERATING";
    public static final String EVENT_IMAGE_DOWNLOADED = "IMAGE_DOWNLOADED";
    public static final String EVENT_IMAGE_VERIFIED = "IMAGE_VERIFIED";
    public static final String EVENT_NEXT_SCENE_STARTED = "NEXT_SCENE_STARTED";

    // V1540 persisted Meta AI Send checkpoint recovery & collapsed-prompt reconciliation diagnostics.
    public static final String EVENT_STALE_SEND_CHECKPOINT_FOUND = "STALE_SEND_CHECKPOINT_FOUND";
    public static final String EVENT_CHECKPOINT_CONSISTENCY_CHECKED = "CHECKPOINT_CONSISTENCY_CHECKED";
    public static final String EVENT_SENT_PROMPT_SEARCH_STARTED = "SENT_PROMPT_SEARCH_STARTED";
    public static final String EVENT_COLLAPSED_PROMPT_FOUND = "COLLAPSED_PROMPT_FOUND";
    public static final String EVENT_PROMPT_EXPANSION_RESULT = "PROMPT_EXPANSION_RESULT";
    public static final String EVENT_EXPECTED_PROMPT_MATCH_RESULT = "EXPECTED_PROMPT_MATCH_RESULT";
    public static final String EVENT_CURRENT_SCENE_IMAGE_MATCH_RESULT = "CURRENT_SCENE_IMAGE_MATCH_RESULT";
    public static final String EVENT_CHECKPOINT_RECONCILED = "CHECKPOINT_RECONCILED";
    public static final String EVENT_IMAGE_DOWNLOAD_STARTED = "IMAGE_DOWNLOAD_STARTED";

    // V1541 real Meta AI accessibility readback, Collapse prompt, scroll & media diagnostics.
    public static final String EVENT_RAW_PROMPT_NODE_FOUND = "RAW_PROMPT_NODE_FOUND";
    public static final String EVENT_RAW_TEXT_LENGTH = "RAW_TEXT_LENGTH";
    public static final String EVENT_RAW_DESCRIPTION_LENGTH = "RAW_DESCRIPTION_LENGTH";
    public static final String EVENT_EXPECTED_PROMPT_LENGTH = "EXPECTED_PROMPT_LENGTH";
    public static final String EVENT_INSPECT_DISPLAY_TRUNCATION_DETECTED = "INSPECT_DISPLAY_TRUNCATION_DETECTED";
    public static final String EVENT_PROMPT_ALREADY_EXPANDED = "PROMPT_ALREADY_EXPANDED";
    public static final String EVENT_PROMPT_CONTENT_DESCRIPTION_READ = "PROMPT_CONTENT_DESCRIPTION_READ";
    public static final String EVENT_PROMPT_SCROLL_STARTED = "PROMPT_SCROLL_STARTED";
    public static final String EVENT_PROMPT_SCROLL_COMPLETED = "PROMPT_SCROLL_COMPLETED";
    public static final String EVENT_EXACT_PROMPT_MATCH_RESULT = "EXACT_PROMPT_MATCH_RESULT";
    public static final String EVENT_RESPONSE_MEDIA_NODE_FOUND = "RESPONSE_MEDIA_NODE_FOUND";
    public static final String EVENT_RESPONSE_IMAGE_ASSOCIATION_RESULT = "RESPONSE_IMAGE_ASSOCIATION_RESULT";

    public interface DiagnosticsListener {
        void onUpdate(LiveDiagnostics diagnostics);
    }

    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long GENERATION_WAIT_MS = 90000L;
    private static final long MEDIASTORE_WAIT_MS = 45000L;
    private static final long POLL_INTERVAL_MS = 800L;
    static final long STALE_DOWNLOAD_CHECKPOINT_MS = 120_000L;
    static final int MAX_AMBIGUITY_RECOVERY_ATTEMPTS = 2;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final MediaPermissionController permissionController;
    private final MediaScanner mediaScanner;
    private final ImageArtifactImporter imageImporter;
    private final long foregroundTimeoutMs;
    private final long generationWaitMs;
    private final long mediaStoreWaitMs;
    private final long pollIntervalMs;
    private volatile CloneAutoLauncher cloneAutoLauncher;

    public static final class CloneAutoLaunchResult {
        public final boolean active;
        public final String stage;
        public final String status;
        public final String failureReason;
        public final String detail;
        public final String sendBounds;
        public final String sendMethod;
        public final String gestureResult;
        public final String stagesSummary;

        public CloneAutoLaunchResult(
            boolean active,
            String stage,
            String status,
            String failureReason,
            String detail,
            String sendBounds,
            String sendMethod,
            String gestureResult,
            String stagesSummary
        ) {
            this.active = active;
            this.stage = stage != null ? stage : "";
            this.status = status != null ? status : "";
            this.failureReason = failureReason != null ? failureReason : "";
            this.detail = detail != null ? detail : "";
            this.sendBounds = sendBounds != null ? sendBounds : "";
            this.sendMethod = sendMethod != null ? sendMethod : "";
            this.gestureResult = gestureResult != null ? gestureResult : "";
            this.stagesSummary = stagesSummary != null ? stagesSummary : "";
        }
    }

    public interface CloneAutoLauncher {
        CloneAutoLaunchResult ensureRunning(String projectId, int sceneNumber, String prompt);
    }

    public void setCloneAutoLauncher(CloneAutoLauncher launcher) {
        this.cloneAutoLauncher = launcher;
    }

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
        this(
            projectRepository,
            driver,
            artifactVerifier,
            defaultGrantedController(),
            defaultEmptyMediaScanner(),
            new ImageArtifactImporter(null, projectRepository, artifactVerifier),
            foregroundTimeoutMs,
            generationWaitMs,
            MEDIASTORE_WAIT_MS,
            pollIntervalMs
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController,
        MediaScanner mediaScanner,
        ImageArtifactImporter imageImporter
    ) {
        this(
            projectRepository,
            driver,
            artifactVerifier,
            permissionController,
            mediaScanner,
            imageImporter,
            FOREGROUND_TIMEOUT_MS,
            GENERATION_WAIT_MS,
            MEDIASTORE_WAIT_MS,
            POLL_INTERVAL_MS
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController,
        MediaScanner mediaScanner,
        ImageArtifactImporter imageImporter,
        long foregroundTimeoutMs,
        long generationWaitMs,
        long mediaStoreWaitMs,
        long pollIntervalMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.permissionController = permissionController != null
            ? permissionController
            : defaultGrantedController();
        this.mediaScanner = mediaScanner != null
            ? mediaScanner
            : defaultEmptyMediaScanner();
        this.imageImporter = imageImporter != null
            ? imageImporter
            : new ImageArtifactImporter(null, projectRepository, artifactVerifier);
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.generationWaitMs = generationWaitMs;
        this.mediaStoreWaitMs = mediaStoreWaitMs;
        this.pollIntervalMs = pollIntervalMs;
    }

    public StepOutcome execute(String projectId) {
        return execute(projectId, 0, null);
    }

    public StepOutcome execute(String projectId, int retryCount, DiagnosticsListener diagnosticsListener) {
        MetaAiMessageReadback.beginMatchSession();
        try {
            return executeWithMatchSession(projectId, retryCount, diagnosticsListener);
        } finally {
            MetaAiMessageReadback.endMatchSession();
        }
    }

    private StepOutcome executeWithMatchSession(String projectId, int retryCount, DiagnosticsListener diagnosticsListener) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        List<String> promptsForDiag = readSavedImagePrompts(artifacts);
        LiveDiagnostics diag = new LiveDiagnostics();
        diag.expectedTargetApp = "meta_ai";
        diag.resolvedTargetPackage = safeVerifiedPackage("meta_ai");
        diag.actualForegroundApp = driver.getObservedForegroundPackage();
        diag.retryCount = Math.max(0, retryCount);
        diag.totalScenes = promptsForDiag.size();

        String invalidPrompt = findInvalidImagePrompt(artifacts);
        if (!invalidPrompt.isEmpty()) {
            emitDiag(diagnosticsListener, diag, 1, CHECKPOINT_PROMPT_PENDING, "VALIDATE_PROMPTS",
                "INVALID", "IDLE", 0, "META_AI_IMAGE_PROMPT_INVALID", "Fix prompt in ChatGPT");
            return StepOutcome.waitingUser(
                "Meta AI: Scene " + invalidPrompt + " में असली image prompt की जगह status text सेव है; JARVIS उसे Meta AI में नहीं डालेगा।",
                "META_AI_IMAGE_PROMPT_INVALID",
                "ChatGPT Image Prompt Generation दोबारा चलाएँ और सुनिश्चित करें कि Scene का पूरा image prompt सेव हुआ है।"
            );
        }
        List<String> prompts = readSavedImagePrompts(artifacts);
        if (prompts.isEmpty()) {
            emitDiag(diagnosticsListener, diag, 0, CHECKPOINT_PROMPT_PENDING, "VALIDATE_PROMPTS",
                "MISSING_PROMPTS", "IDLE", 0, "MISSING_IMAGE_PROMPTS", "Complete Step 4");
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: ChatGPT से प्राप्त verified Image Prompts अभी सेव नहीं हैं।",
                "MISSING_IMAGE_PROMPTS",
                "पहले Step 4 (ChatGPT Image Prompts) पूरा करें।"
            );
        }
        diag.totalScenes = prompts.size();

        ImageVerificationSummary existingSummary = verifyPersistedImages(projectRepository, artifactVerifier, projectId, artifacts);
        if (existingSummary.failureDetail != null && !existingSummary.failureDetail.isEmpty()) {
            emitDiag(diagnosticsListener, diag, Math.max(1, existingSummary.verifiedCount + 1),
                CHECKPOINT_IMAGE_DOWNLOADED, "VERIFY_PERSISTED_IMAGES", "VERIFY_FAILED", "IDLE",
                existingSummary.verifiedCount, "IMAGE_ARTIFACT_VERIFICATION_FAILED", "Re-download or import images");
            return StepOutcome.waitingUser(
                "Meta AI Image Verification विफल: " + existingSummary.failureDetail,
                "IMAGE_ARTIFACT_VERIFICATION_FAILED",
                "Meta AI images दोबारा डाउनलोड करके JARVIS में Import Images से चुनें।"
            );
        }
        // Keep a durable prompt cursor that reflects both stored cursor progress
        // and already-verified image files so Resume never drops completed scenes.
        int storedCursor = artifacts != null
            ? artifacts.optInt("metaAiNextPromptIndex", existingSummary.verifiedCount)
            : existingSummary.verifiedCount;
        // A cursor alone is not evidence of an image; do not skip a gap.
        int nextPromptIndex = Math.max(0, Math.min(existingSummary.verifiedCount, prompts.size()));
        if (storedCursor > nextPromptIndex) {
            JSONObject attempt=artifacts.optJSONObject("metaAiSendAttempt");
            JSONObject download=artifacts.optJSONObject("metaAiPendingDownload");
            if (artifacts.optInt("metaAiPendingPromptIndex",-1)>nextPromptIndex
                || (attempt!=null && attempt.optInt("sceneIndex",-1)>nextPromptIndex)
                || (download!=null && download.optInt("sceneIndex",-1)>nextPromptIndex))
                return StepOutcome.waitingUser("Image cursor and later transaction disagree; no scene skipped.",
                    "META_AI_IMAGE_COUNT_MISMATCH","Verified images/checkpoints सुरक्षित हैं; missing scene की जाँच करें।");
            final int repairedIndex=nextPromptIndex;
            if (!projectRepository.updateWorkflowArtifacts(projectId,current->
                current.put("metaAiNextPromptIndex",repairedIndex)))
                return StepOutcome.waitingUser("Image cursor repair could not be saved.",
                    "META_AI_PROGRESS_SAVE_FAILED","Resume दबाएँ।");
            artifacts=projectRepository.loadWorkflowArtifacts(projectId);
        }
        if (nextPromptIndex >= prompts.size()) {
            if (existingSummary.verifiedCount >= prompts.size() && existingSummary.allValid) {
                emitDiag(diagnosticsListener, diag, prompts.size(), CHECKPOINT_IMAGE_VERIFIED,
                    "ALL_IMAGES_VERIFIED", "COMPLETED", "VERIFIED", existingSummary.verifiedCount, "", "Continue to Google Flow");
                return StepOutcome.completed(
                    "All " + prompts.size() + " Meta AI images are saved and SHA-256 verified."
                );
            }
            return StepOutcome.waitingUser(
                "सभी prompts process हुए, लेकिन verified image count कम है ("
                    + existingSummary.verifiedCount + "/" + prompts.size() + ")।",
                "META_AI_IMAGE_COUNT_MISMATCH",
                "Missing image को Meta AI से डाउनलोड करके JARVIS में Import Images करें।"
            );
        }

        final int currentSceneNumber = nextPromptIndex + 1;
        // A cloned WhatsApp may be isolated in another Android user/profile. Do not
        // launch main WhatsApp, inspect private chats, or return to native Meta AI.
        // An explicit picker import is the authoritative source image handoff.
        if (MetaAiSourcePolicy.isClone(artifacts)) {
            if (MetaAiSourcePolicy.isCloneAuto(artifacts) && cloneAutoLauncher != null) {
                diag.expectedTargetApp = "whatsapp_clone_auto";
                diag.resolvedTargetPackage = "com.whatsapp";
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                    "WHATSAPP_AUTO_STARTING", "WAITING_CHAT", "CLONE_AUTO_ACTIVE",
                    existingSummary.verifiedCount, "", "Opening verified WhatsApp Meta AI chat");
                CloneAutoLaunchResult r = cloneAutoLauncher.ensureRunning(
                    projectId, currentSceneNumber, prompts.get(nextPromptIndex));
                if (r == null) {
                    r = new CloneAutoLaunchResult(false, WhatsAppCloneSceneAssist.STAGE_AUTO_MODE_ACTIVE,
                        "CLONE_AUTO_LAUNCH_FAILED", "CLONE_AUTO_LAUNCH_FAILED",
                        "Unable to start WhatsApp Meta AI Auto session.", "", "", "", "");
                }
                // Re-check persisted files after the batch, never finish from an
                // in-memory success label alone. A partial failure keeps the next scene pending.
                JSONObject afterBatch = projectRepository.loadWorkflowArtifacts(projectId);
                ImageVerificationSummary afterSummary = verifyPersistedImages(
                    projectRepository, artifactVerifier, projectId, afterBatch);
                if (afterSummary.failureDetail.isEmpty() && afterSummary.verifiedCount == prompts.size()
                    && afterSummary.allValid) {
                    return StepOutcome.continueStep("WhatsApp image batch saved; verifying every image before Step 7.");
                }
                int verifiedAfter = afterSummary.failureDetail.isEmpty()
                    ? afterSummary.verifiedCount : existingSummary.verifiedCount;
                int sceneAfter = Math.min(prompts.size(), verifiedAfter + 1);
                diag.actualForegroundApp = driver.getObservedForegroundPackage();
                String stage = !r.stage.isEmpty() ? r.stage : WhatsAppCloneSceneAssist.STAGE_AUTO_MODE_ACTIVE;
                String reason = !r.failureReason.isEmpty()
                    ? r.failureReason
                    : (r.active ? MetaAiSourcePolicy.CLONE_AUTO_WAIT_REASON : "WHATSAPP_CLONE_AUTO_STOPPED");
                String detail = !r.detail.isEmpty()
                    ? r.detail
                    : "Open the official verified Meta AI chat in Clone WhatsApp to continue Scene " + currentSceneNumber + ".";
                diag.promptSubmissionStatus = stage;
                diag.clickResult = r.gestureResult.isEmpty() ? r.sendMethod : (r.sendMethod + "/" + r.gestureResult);
                diag.lastSuccessfulUiTransition = r.stagesSummary;
                diag.selectionEvidence = r.sendBounds;
                String nextActionText = stage
                    + (r.sendMethod.isEmpty() ? "" : " · method=" + r.sendMethod)
                    + (r.sendBounds.isEmpty() ? "" : " · bounds=" + r.sendBounds)
                    + (r.gestureResult.isEmpty() ? "" : " · gesture=" + r.gestureResult)
                    + (r.stagesSummary.isEmpty() ? "" : " · trace=" + r.stagesSummary);
                emitDiag(diagnosticsListener, diag, sceneAfter, CHECKPOINT_PROMPT_PENDING,
                    stage, r.status.isEmpty() ? "WAITING_CHAT" : r.status,
                    r.active ? "CLONE_AUTO_ACTIVE" : "CLONE_AUTO_ATTENTION",
                    verifiedAfter, reason, nextActionText);
                return StepOutcome.waitingUser(
                    "WhatsApp Meta AI Auto · Scene " + sceneAfter + "/" + prompts.size()
                        + " [" + stage + "]: " + detail,
                    reason,
                    nextActionText
                );
            }
            diag.expectedTargetApp = "whatsapp_clone_manual";
            diag.resolvedTargetPackage = "";
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "WHATSAPP_CLONE_HANDOFF", "WAITING_IMAGE", "MANUAL_IMPORT",
                existingSummary.verifiedCount, MetaAiSourcePolicy.CLONE_WAIT_REASON,
                "Copy next scene prompt; create/save in clone Meta AI; import one image");
            return StepOutcome.waitingUser(
                "WhatsApp Clone: Scene " + currentSceneNumber + "/" + prompts.size()
                    + " की image बनाकर JARVIS में import करें।",
                MetaAiSourcePolicy.CLONE_WAIT_REASON,
                "WhatsApp Clone · Copy next prompt दबाएँ। केवल verified Meta AI chat में paste/send करें, image save करें और Import Images से इसी scene की एक image चुनें।"
            );
        }
        PermissionStatus permStatus = permissionController.checkStatus();
        if (permStatus == PermissionStatus.DENIED) {
            boolean dialogRequested = permissionController.requestPermission();
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "CHECK_MEDIA_PERMISSION", "WAITING_PERMISSION", "IDLE", existingSummary.verifiedCount,
                "MEDIA_PERMISSION_REQUIRED", "Grant Photos permission");
            return StepOutcome.waitingUser(
                "Meta AI image auto-save के लिए Media/Photos अनुमति आवश्यक है"
                    + (dialogRequested ? " (अनुमति संवाद खोला गया है)।" : "।"),
                "MEDIA_PERMISSION_REQUIRED",
                "कृपया Photos/Images अनुमति दें — अनुमति मिलते ही प्रक्रिया अपने आप जारी रहेगी, या '🖼 Import Images' से चुनें।"
            );
        }

        // Resume an acknowledged download before opening Meta AI or sending anything.
        // Reuse the original pre-click snapshot first (with SHA-256 dedupe + provenance checks);
        // if stale/missing/ambiguous, fall through to bounded fresh-baseline recovery automatically.
        int persistedRecoveryCount = readSceneIntMetric(
            artifacts, "metaAiAmbiguityRecoveryScene", "metaAiAmbiguityRecoveryCount", currentSceneNumber);
        int persistedDownloadRetryCount = readSceneIntMetric(
            artifacts, "metaAiAmbiguityRecoveryScene", "metaAiDownloadRetryCount", currentSceneNumber);
        diag.downloadRetryCount = persistedDownloadRetryCount;
        boolean recoveryTriggered = false;
        PendingDownloadCheckpoint savedDownload = readPendingDownloadCheckpoint(artifacts, nextPromptIndex);
        if (savedDownload != null) {
            diag.checkpointAgeMs = savedDownload.ageMs;
            boolean checkpointStale = savedDownload.ageMs >= STALE_DOWNLOAD_CHECKPOINT_MS;
            if (checkpointStale) {
                diag.ambiguityRecoveryStatus = "STALE_CHECKPOINT_DETECTED(" + (savedDownload.ageMs / 1000L) + "s)";
            }
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                "RECOVERING_DOWNLOADED_IMAGE", "IMAGE_READY", "MEDIASTORE_POLLING", existingSummary.verifiedCount,
                "", "Reconcile MediaStore candidates with SHA-256");
            long rescanWaitMs = (pollIntervalMs > 0L && (savedDownload.ageMs >= 10_000L || retryCount > 0))
                ? Math.min(mediaStoreWaitMs, 4_000L)
                : mediaStoreWaitMs;
            StepOutcome recovered = finishDownloadedImage(
                projectId, prompts, nextPromptIndex, savedDownload.baseline,
                diagnosticsListener, diag, existingSummary.verifiedCount, rescanWaitMs);
            if (recovered.type != StepOutcome.Type.WAITING_USER
                || (!"MEDIASTORE_NEW_IMAGE_NOT_FOUND".equals(recovered.waitingReason)
                    && !"META_AI_AMBIGUOUS_DOWNLOAD".equals(recovered.waitingReason))) {
                return recovered;
            }
            if ("META_AI_AMBIGUOUS_DOWNLOAD".equals(recovered.waitingReason)) {
                boolean canRecoverAmbiguity = persistedRecoveryCount < MAX_AMBIGUITY_RECOVERY_ATTEMPTS
                    && driver.isAccessibilityRegistered()
                    && driver.isAccessibilityConnected();
                if (!canRecoverAmbiguity) {
                    diag.ambiguityRecoveryStatus = persistedRecoveryCount >= MAX_AMBIGUITY_RECOVERY_ATTEMPTS
                        ? ("EXHAUSTED_MANUAL_IMPORT_REQUIRED(" + persistedRecoveryCount + "/" + MAX_AMBIGUITY_RECOVERY_ATTEMPTS + ")")
                        : "ACCESSIBILITY_UNAVAILABLE_FOR_AUTO_RECOVERY";
                    emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                        "AMBIGUOUS_DOWNLOAD_EXHAUSTED", "READY", "AMBIGUOUS_DOWNLOAD",
                        existingSummary.verifiedCount, "META_AI_AMBIGUOUS_DOWNLOAD",
                        "Import Images से इसी Scene की सही image चुनें।");
                    return recovered;
                }
                persistedRecoveryCount++;
                persistedDownloadRetryCount++;
                recoveryTriggered = true;
                persistAmbiguityRecoveryCounters(
                    projectId, currentSceneNumber, persistedRecoveryCount, persistedDownloadRetryCount, true);
                diag.downloadRetryCount = persistedDownloadRetryCount;
                diag.ambiguityRecoveryStatus = "AUTO_RECOVERY_STARTED(attempt="
                    + persistedRecoveryCount + "/" + MAX_AMBIGUITY_RECOVERY_ATTEMPTS
                    + (checkpointStale ? ",reason=STALE_CHECKPOINT_" + (savedDownload.ageMs / 1000L) + "s" : ",reason=AMBIGUOUS_CANDIDATES")
                    + ")";
                diag.freshBaselineStatus = "PENDING_FRESH_BASELINE";
                savedDownload = null;
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_IMAGE_READY,
                    "RECOVERING_AMBIGUOUS_DOWNLOAD", "IMAGE_READY", "FRESH_RECOVERY_STARTING",
                    existingSummary.verifiedCount, "META_AI_AMBIGUOUS_DOWNLOAD",
                    "Reopen Meta AI, verify preview, capture fresh baseline, click Download once");
            } else {
                boolean eligibleForUiRecovery = pollIntervalMs > 0L
                    || retryCount > 0
                    || savedDownload.ageMs >= 10_000L;
                if (!eligibleForUiRecovery) {
                    return recovered;
                }
                diag.freshBaselineStatus = "PENDING_FRESH_BASELINE";
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                    "RECOVERING_STALE_DOWNLOAD_UI", "IMAGE_READY", "MEDIASTORE_MISS_CHECKING_UI",
                    existingSummary.verifiedCount, "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
                    "Verify Meta AI foreground screen");
            }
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

        // Isolate this Meta AI run from any stale ChatGPT/prior epoch before launching.
        driver.beginSession("meta_ai");
        emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
            "LAUNCHING_META_AI", "STARTING", "IDLE", existingSummary.verifiedCount, "", "Wait for Meta AI foreground");

        // Native package discovery and verification belong to launchApp. A missing
        // saved package is normal on the first run and must not trigger the disabled web path.
        boolean launched = driver.launchApp("meta_ai");
        if (!launched) {
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "LAUNCH_META_AI_FAILED", "IDLE", "IDLE", existingSummary.verifiedCount,
                "META_AI_LAUNCH_FAILED", "Verify Meta AI package and Resume");
            return StepOutcome.waitingUser(
                "Meta AI का इंस्टॉल किया गया ऐप खोला नहीं जा सका।",
                "META_AI_LAUNCH_FAILED",
                "Meta AI ऐप इंस्टॉल/सक्षम है या नहीं जाँचें। जरूरत हो तो Verify Apps में सही package ID कन्फर्म करें, फिर Resume दबाएँ।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("meta_ai", foregroundTimeoutMs);
        if (!fg.ok) {
            diag.actualForegroundApp = !fg.targetPackage.isEmpty()
                ? fg.targetPackage : driver.getObservedForegroundPackage();
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "WAIT_FOREGROUND_TIMEOUT", "IDLE", "IDLE", existingSummary.verifiedCount,
                "META_AI_FOREGROUND_TIMEOUT", "Open Meta AI and Resume");
            return StepOutcome.waitingUser(
                "Meta AI समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "META_AI_FOREGROUND_TIMEOUT",
                "Meta AI स्क्रीन खोलें, Login जांचें और images बनाकर Import Images दबाएँ।"
            );
        }
        diag.resolvedTargetPackage = safeVerifiedPackage("meta_ai");
        diag.actualForegroundApp = fg.targetPackage;

        if (UiCheckHelper.isWrongForegroundForMetaAi(fg.targetPackage)) {
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "FOREGROUND_GUARD_BLOCKED", "BLOCKED", "IDLE", existingSummary.verifiedCount,
                "WRONG_FOREGROUND_APP_ACTIVE", "Switch foreground to Meta AI");
            return StepOutcome.waitingUser(
                "गलत ऐप (" + fg.targetPackage + ") foreground में खुला है; Step 6 के लिए वास्तविक Meta AI खोलना आवश्यक है।",
                "WRONG_FOREGROUND_APP_ACTIVE",
                "ChatGPT/अन्य ऐप की जगह Meta AI (" + META_AI_URL + ") खोलें, फिर Resume दबाएँ।"
            );
        }
        if (UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(fg.targetPackage, fg.elements)
            || !UiCheckHelper.isVerifiedMetaAiScreen(fg.targetPackage, fg.elements)) {
            boolean isWa = UiCheckHelper.isWhatsAppPackage(fg.targetPackage);
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "VERIFY_META_AI_PAGE", "BLOCKED", "IDLE", existingSummary.verifiedCount,
                "META_AI_PAGE_NOT_VERIFIED", isWa ? "Open Meta AI chat in WhatsApp" : "Open Meta AI page");
            return StepOutcome.waitingUser(
                isWa
                    ? ("WhatsApp (" + fg.targetPackage + ") में सत्यापित Meta AI चैट खुली नहीं मिली।")
                    : ("Chrome में वास्तविक Meta AI पेज सत्यापित नहीं हुआ (" + fg.targetPackage + ")।"),
                "META_AI_PAGE_NOT_VERIFIED",
                isWa
                    ? "WhatsApp/WhatsApp Clone में Meta AI चैट खोलें (व्यक्तिगत चैट नहीं), फिर Resume दबाएँ।"
                    : ("Chrome में " + META_AI_URL + " खोलें (chatgpt.com या खाली टैब नहीं), फिर Resume दबाएँ।")
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "LOGIN_OR_CAPTCHA", "BLOCKED", "IDLE", existingSummary.verifiedCount,
                "LOGIN_OR_CAPTCHA_REQUIRED", "Complete Meta AI Login/CAPTCHA");
            return StepOutcome.waitingUser(
                "Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Meta AI में Login/CAPTCHA पूरा करें, images जनरेट कर Download या Import Images दबाएँ।"
            );
        }

        if (MetaAiSourcePolicy.isQuotaExhausted(fg.elements)) {
            StepOutcome handoff = automaticWhatsAppHandoff(projectId, currentSceneNumber);
            if (handoff != null) return handoff;
            reconcileStaleCheckpointsForScene(projectId, currentSceneNumber);
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "META_AI_LIMIT_REACHED", "LIMIT_REACHED", "NOT_GENERATED",
                existingSummary.verifiedCount, MetaAiSourcePolicy.LIMIT_REASON,
                MetaAiSourcePolicy.LIMIT_HINT);
            return StepOutcome.waitingUser(
                "Meta AI image generation limit reached; Scene " + currentSceneNumber + " सुरक्षित है।",
                MetaAiSourcePolicy.LIMIT_REASON, MetaAiSourcePolicy.LIMIT_HINT);
        }

        String screenError = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!screenError.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI स्क्रीन पर त्रुटि दिखी: " + screenError,
                "META_AI_ERROR_DETECTED",
                "त्रुटि हल करें, images डाउनलोड कर JARVIS में Import Images दबाएँ।"
            );
        }

        String currentPrompt = prompts.get(nextPromptIndex).trim();
        final boolean nativeRecovery = driver.supportsAdaptiveUiActions()
            && "com.facebook.stella".equals(fg.targetPackage);
        CheckpointAudit audit = auditPersistedCheckpoints(artifacts, nextPromptIndex, currentPrompt, nativeRecovery);
        boolean pending = audit.pendingMatchesCurrent;
        boolean unresolvedSend = audit.unresolvedSendMatchesCurrent;
        emitEvent(diagnosticsListener, diag, EVENT_META_AI_FOREGROUND_VERIFIED, currentSceneNumber,
            audit.effectiveCheckpoint, "COMPOSER_CHECK", "IDLE", existingSummary.verifiedCount,
            "", "Inspect Meta AI checkpoint & outgoing turn");

        if (audit.hasStaleOrContradictoryState()) {
            emitEvent(diagnosticsListener, diag, EVENT_STALE_SEND_CHECKPOINT_FOUND, currentSceneNumber,
                audit.effectiveCheckpoint, "COMPOSER_CHECK", "IDLE", existingSummary.verifiedCount,
                "", audit.summary);
            if (audit.canSafelyAutoCleanStale()) {
                final boolean cleanPending = audit.stalePendingForEarlierScene;
                final boolean cleanAttempt = audit.staleSendAttemptForEarlierScene
                    || audit.contradictoryAttemptAndPending;
                final String targetCp = audit.pendingMatchesCurrent
                    ? CHECKPOINT_PROMPT_SUBMITTED
                    : audit.unresolvedSendMatchesCurrent ? CHECKPOINT_SEND_ATTEMPTED
                    : CHECKPOINT_PROMPT_PENDING;
                boolean cleaned = projectRepository.updateWorkflowArtifacts(projectId, current -> {
                    if (cleanPending) {
                        current.remove("metaAiPendingPromptIndex");
                        current.remove("metaAiPendingPromptText");
                    }
                    if (cleanAttempt) {
                        current.remove("metaAiSendAttempt");
                    }
                    upsertSceneCheckpointLocked(current, currentSceneNumber, targetCp);
                });
                if (cleaned) {
                    artifacts = projectRepository.loadWorkflowArtifacts(projectId);
                    audit = auditPersistedCheckpoints(artifacts, nextPromptIndex, currentPrompt, nativeRecovery);
                    pending = audit.pendingMatchesCurrent;
                    unresolvedSend = audit.unresolvedSendMatchesCurrent;
                    emitEvent(diagnosticsListener, diag, EVENT_CHECKPOINT_RECONCILED, currentSceneNumber,
                        audit.effectiveCheckpoint, "COMPOSER_CHECK", "IDLE", existingSummary.verifiedCount,
                        "", "Cleared stale checkpoint: " + audit.summary);
                }
            }
        }
        emitEvent(diagnosticsListener, diag, EVENT_CHECKPOINT_CONSISTENCY_CHECKED, currentSceneNumber,
            audit.effectiveCheckpoint, "COMPOSER_CHECK", "IDLE", existingSummary.verifiedCount,
            "", audit.summary);

        // The just-verified image may leave the native fullscreen viewer open.
        // Close it before history seeking or keyboard inspection for the next scene.
        if (nativeRecovery && !pending && !unresolvedSend && nextPromptIndex>0
            && MetaAiViewerControls.isViewer(fg.elements)) {
            emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_PROMPT_PENDING,
                "RECOVERING_COMPOSER","IDLE","IDLE",existingSummary.verifiedCount,"",
                "Close verified native image viewer and recheck composer");
            ActionOutcome recovered=MetaAiComposerRecovery.recover(driver,pollIntervalMs);
            diag.actualForegroundApp=recovered.targetPackage;
            if (!safeNativeScreen(recovered) || MetaAiViewerControls.chatComposer(recovered.elements)==null) {
                emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_PROMPT_PENDING,
                    "RECOVERING_COMPOSER","IDLE","IDLE",existingSummary.verifiedCount,
                    "META_AI_RETURN_TO_PROMPT_COMPOSER",recovered.detail);
                return StepOutcome.waitingUser("पिछली image verified है; Meta AI composer अभी verify नहीं हुआ ("+recovered.detail+")।",
                    "META_AI_RETURN_TO_PROMPT_COMPOSER","Meta AI viewer में ऊपर X दबाएँ या chat खोलें, फिर Resume दबाएँ।");
            }
            fg=recovered;
            emitEvent(diagnosticsListener,diag,"NATIVE_VIEWER_COMPOSER_RECOVERED",currentSceneNumber,
                CHECKPOINT_PROMPT_PENDING,"COMPOSER_READY","IDLE",existingSummary.verifiedCount,"",
                "Viewer closed; previous scene preserved; verify current scene before entry");
        }
        boolean hadStaleAttemptOrLegacyTurn = unresolvedSend || pending
            || audit.staleSendAttemptMismatch || audit.staleSendAttemptForEarlierScene;
        NativeTurnRecovery initialTurn = null;
        boolean directNativeHomeEntry = false;
        if (nativeRecovery) {
            boolean authorizedRetry = unresolvedSend && !pending
                && matchesNativeRetryAuthorization(artifacts,nextPromptIndex,currentPrompt);
            UiElementInfo preComposer = MetaAiViewerControls.chatComposer(fg.elements);
            UiElementInfo preCollapsed = MetaAiViewerControls.collapsedCurrentCandidate(fg.elements, prompts, nextPromptIndex);
            boolean preSubmitted = nativeSubmissionEvidence(fg.elements, prompts, nextPromptIndex);
            boolean cleanNewEmptyComposer = !unresolvedSend && !pending
                && preComposer != null
                && !hasNonPlaceholderComposerText(preComposer)
                && preCollapsed == null
                && !preSubmitted;
            // A verified native HOME has no conversation viewport to search. An authorized
            // retry must first recheck it, but need not query the keyboard or expand bubbles.
            boolean allowAuthorizedHome = authorizedRetry && artifacts.optJSONObject(NATIVE_RETRY_AUTHORIZATION)
                .optBoolean("allowEmptyHome", false);
            boolean verifiedHome = isDirectNativeHomeEntry(fg.elements, prompts, nextPromptIndex);
            directNativeHomeEntry = !pending && !unresolvedSend && verifiedHome;
            if (cleanNewEmptyComposer || directNativeHomeEntry || (allowAuthorizedHome && verifiedHome)) {
                initialTurn = new NativeTurnRecovery(fg, false, null, false);
            } else {
                emitEvent(diagnosticsListener, diag, EVENT_SENT_PROMPT_SEARCH_STARTED, currentSceneNumber,
                    audit.effectiveCheckpoint, "COMPOSER_CHECK", "IDLE", existingSummary.verifiedCount,
                    "", "Inspect outgoing bubble & image for Scene " + currentSceneNumber);
                initialTurn = recoverNativeTurn(
                    fg, prompts, nextPromptIndex, true, false, !authorizedRetry && (unresolvedSend || pending),
                    diagnosticsListener, diag, currentSceneNumber, existingSummary.verifiedCount,
                    audit.effectiveCheckpoint
                );
            }
            fg = initialTurn.screen;
            if (!safeNativeScreen(fg)) {
                if (authorizedRetry) {
                    String unavailable=fg==null?"NO_SCREEN":fg.code+" / "+fg.targetPackage;
                    emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_SEND_ATTEMPTED,
                        "AUTHORIZED_RETRY_WINDOW_BLOCKED","WAITING_FOR_SUBMISSION_EVIDENCE","IDLE",existingSummary.verifiedCount,
                        "META_AI_SEND_NOT_CONFIRMED",unavailable+"; authorization preserved");
                    return StepOutcome.waitingUser("Retry सुरक्षित है; Meta AI window अभी नहीं मिला: "+unavailable,
                        "META_AI_SEND_NOT_CONFIRMED","Notification panel बंद करें, Meta AI की chat या खाली Ask Meta AI स्क्रीन दिखाएँ और Resume दबाएँ।");
                }
                return StepOutcome.waitingUser("Meta AI screen changed during current scene recovery: "
                    + (fg==null?"NO_SCREEN":fg.code+" / "+fg.targetPackage),
                    "META_AI_PAGE_NOT_VERIFIED", "Meta AI की इसी चैट को खोलकर Resume दबाएँ।");
            }
            diag.actualForegroundApp = fg.targetPackage;
            // Explicit one-time user authorization is scoped to this exact unresolved
            // attempt. A proven outgoing turn always takes precedence over retry.
            if (authorizedRetry && !initialTurn.confirmed
                && !nativeSubmissionEvidence(fg.elements,prompts,nextPromptIndex)) {
                ActionOutcome retryScreen=refreshNativeScreen();
                if (!safeNativeScreen(retryScreen)) {
                    String unavailable=retryScreen==null?"NO_SCREEN":retryScreen.code+" / "+retryScreen.targetPackage;
                    emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_SEND_ATTEMPTED,
                        "AUTHORIZED_RETRY_WINDOW_BLOCKED","WAITING_FOR_SUBMISSION_EVIDENCE","IDLE",existingSummary.verifiedCount,
                        "META_AI_SEND_NOT_CONFIRMED",unavailable+"; authorization preserved");
                    return StepOutcome.waitingUser("Meta AI window changed; retry authorization preserved: "+unavailable,
                        "META_AI_SEND_NOT_CONFIRMED","Notification panel बंद करें, Meta AI की chat या खाली Ask Meta AI स्क्रीन दिखाएँ और Resume दबाएँ।");
                }
                fg=retryScreen;
                boolean sentNow=nativeSubmissionEvidence(fg.elements,prompts,nextPromptIndex);
                boolean allowHome=artifacts.optJSONObject(NATIVE_RETRY_AUTHORIZATION).optBoolean("allowEmptyHome",false);
                String retryBlock=nativeRetryComposerBlock(fg.elements,prompts,nextPromptIndex,allowHome);
                if (!sentNow && retryBlock.isEmpty()
                    && consumeNativeRetryAuthorization(projectId,nextPromptIndex,currentPrompt)) {
                    artifacts=projectRepository.loadWorkflowArtifacts(projectId);
                    audit=auditPersistedCheckpoints(artifacts,nextPromptIndex,currentPrompt,true);
                    unresolvedSend=audit.unresolvedSendMatchesCurrent;
                    pending=audit.pendingMatchesCurrent;
                    directNativeHomeEntry = !pending && !unresolvedSend
                        && allowHome && isDirectNativeHomeEntry(fg.elements, prompts, nextPromptIndex);
                    emitEvent(diagnosticsListener,diag,"USER_AUTHORIZED_SINGLE_SCENE_RETRY",
                        currentSceneNumber,CHECKPOINT_PROMPT_PENDING,"COMPOSER_READY","IDLE",
                        existingSummary.verifiedCount,"","Only the matching unresolved attempt was reset; verify and send current prompt");
                } else if (!sentNow) {
                    String reason=retryBlock.isEmpty()?"RETRY_CHECKPOINT_CHANGED":retryBlock;
                    emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_SEND_ATTEMPTED,
                        "AUTHORIZED_RETRY_COMPOSER_BLOCKED","WAITING_FOR_SUBMISSION_EVIDENCE","IDLE",
                        existingSummary.verifiedCount,"META_AI_SEND_NOT_CONFIRMED",reason+"; no Send; authorization preserved");
                    return StepOutcome.waitingUser("Authorized retry रुका: "+reason,
                        "META_AI_SEND_NOT_CONFIRMED","Retry रुका: "+reason+" · यदि Scene का prompt कभी नहीं भेजा गया, Meta AI की खाली Ask Meta AI स्क्रीन खोलकर Retry करें। कोई अन्य draft या generated image हो तो पहले जाँचें।");
                }
            }
            if (!cleanNewEmptyComposer && !directNativeHomeEntry) {
                UiElementInfo exactAfter = MetaAiViewerControls.exactCurrentTurnAnchor(fg.elements, prompts, nextPromptIndex);
                UiElementInfo collapsedAfter = MetaAiViewerControls.collapsedCurrentCandidate(fg.elements, prompts, nextPromptIndex);
                UiElementInfo matchedCard = MetaAiViewerControls.currentSceneCard(fg.elements, prompts, nextPromptIndex);
                UiElementInfo candidateNode = exactAfter != null ? exactAfter
                    : (collapsedAfter != null ? collapsedAfter : MetaAiViewerControls.latestScenePrompt(fg.elements, prompts));
                String genState = initialTurn.confirmed ? "GENERATING_OR_READY" : "COMPOSER_CHECK";
                if (candidateNode != null) {
                    int rawTextLen = candidateNode.metaAiMessageReadback != null
                        ? candidateNode.metaAiMessageReadback.textLength()
                        : candidateNode.text.trim().length();
                    int rawDescLen = candidateNode.metaAiMessageReadback != null
                        ? candidateNode.metaAiMessageReadback.descriptionLength()
                        : candidateNode.contentDesc.trim().length();
                    int expectedLen = currentPrompt == null ? 0 : currentPrompt.replace('\u00a0', ' ').replace('\u202f', ' ').trim().replaceAll("\\s+", " ").length();
                    emitEvent(diagnosticsListener, diag, EVENT_RAW_PROMPT_NODE_FOUND, currentSceneNumber,
                        audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                        "class=" + candidateNode.className + " id=" + candidateNode.viewId
                            + " bounds=" + candidateNode.left + "," + candidateNode.top + "," + candidateNode.right + "," + candidateNode.bottom);
                    emitEvent(diagnosticsListener, diag, EVENT_RAW_TEXT_LENGTH, currentSceneNumber,
                        audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                        String.valueOf(rawTextLen));
                    emitEvent(diagnosticsListener, diag, EVENT_RAW_DESCRIPTION_LENGTH, currentSceneNumber,
                        audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                        String.valueOf(rawDescLen));
                    emitEvent(diagnosticsListener, diag, EVENT_EXPECTED_PROMPT_LENGTH, currentSceneNumber,
                        audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                        String.valueOf(expectedLen));
                    if (MetaAiViewerControls.isDisplayTruncated(candidateNode)) {
                        emitEvent(diagnosticsListener, diag, EVENT_INSPECT_DISPLAY_TRUNCATION_DETECTED, currentSceneNumber,
                            audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                            "sanitizePreview truncated UI display string; raw readback descLen=" + rawDescLen + " textLen=" + rawTextLen);
                    }
                    if ((candidateNode.metaAiMessageReadback != null && candidateNode.metaAiMessageReadback.hasDescription())
                        || !candidateNode.contentDesc.trim().isEmpty()) {
                        emitEvent(diagnosticsListener, diag, EVENT_PROMPT_CONTENT_DESCRIPTION_READ, currentSceneNumber,
                            audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                            "class=" + candidateNode.className + " descLen=" + rawDescLen);
                    }
                    if (MetaAiViewerControls.isPromptAlreadyExpanded(fg.elements, candidateNode)
                        || (exactAfter != null && MetaAiViewerControls.findCollapsePromptControl(fg.elements) != null)) {
                        emitEvent(diagnosticsListener, diag, EVENT_PROMPT_ALREADY_EXPANDED, currentSceneNumber,
                            audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "",
                            "Collapse prompt control visible; skip re-expand");
                    }
                }
                String matchDetail = exactAfter != null
                    ? (exactAfter.metaAiMessageReadback != null ? "EXACT_FINGERPRINT_MATCH" : "EXACT_TEXT_MATCH")
                    : collapsedAfter != null ? "COLLAPSED_PREFIX_ONLY"
                    : MetaAiViewerControls.latestScenePrompt(fg.elements, prompts) != null ? "MISMATCH_OTHER_SCENE"
                    : "NOT_VISIBLE";
                emitEvent(diagnosticsListener, diag, EVENT_EXPECTED_PROMPT_MATCH_RESULT, currentSceneNumber,
                    audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "", matchDetail);
                emitEvent(diagnosticsListener, diag, EVENT_EXACT_PROMPT_MATCH_RESULT, currentSceneNumber,
                    audit.effectiveCheckpoint, genState, "IDLE", existingSummary.verifiedCount, "", matchDetail);
                int mediaCount = MetaAiViewerControls.countResponseMediaNodes(fg.elements);
                if (mediaCount > 0) {
                    String mediaInfo = matchedCard != null
                        ? "count=" + mediaCount + " selected=" + matchedCard.viewId + " desc=" + matchedCard.contentDesc
                        : "count=" + mediaCount;
                    emitEvent(diagnosticsListener, diag, EVENT_RESPONSE_MEDIA_NODE_FOUND, currentSceneNumber,
                        audit.effectiveCheckpoint, genState, matchedCard != null ? "IMAGE_FOUND" : "IDLE",
                        existingSummary.verifiedCount, "", mediaInfo);
                }
                String imageMatchDetail = matchedCard != null
                    ? "MATCHED_BELOW_EXACT_PROMPT id=" + matchedCard.viewId + " desc=" + matchedCard.contentDesc
                        + " bounds=" + matchedCard.left + "," + matchedCard.top + "," + matchedCard.right + "," + matchedCard.bottom
                    : exactAfter != null ? "NO_CARD_VISIBLE_BELOW_EXACT_PROMPT"
                    : MetaAiViewerControls.imageCard(fg.elements) != null ? "UNANCHORED_OR_MISMATCHED_IMAGE_REJECTED"
                    : "NO_IMAGE_CARD_VISIBLE";
                emitEvent(diagnosticsListener, diag, EVENT_CURRENT_SCENE_IMAGE_MATCH_RESULT, currentSceneNumber,
                    audit.effectiveCheckpoint, genState, matchedCard != null ? "IMAGE_FOUND" : "IDLE",
                    existingSummary.verifiedCount, "", imageMatchDetail);
                emitEvent(diagnosticsListener, diag, EVENT_RESPONSE_IMAGE_ASSOCIATION_RESULT, currentSceneNumber,
                    audit.effectiveCheckpoint, genState, matchedCard != null ? "IMAGE_FOUND" : "IDLE",
                    existingSummary.verifiedCount, "", imageMatchDetail);
            }
            if (directNativeHomeEntry) {
                // The native editor transaction revalidates target window, field identity,
                // empty/exact draft and readback before writing. IME visibility is not a
                // prerequisite for typing; do not delay this path with a separate window IPC.
                diag.keyboardState = "NOT_REQUIRED_FOR_ENTRY";
                emitEvent(diagnosticsListener, diag, "NATIVE_HOME_ENTRY_READY", currentSceneNumber,
                    CHECKPOINT_PROMPT_PENDING, "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                    "", "Verified native Ask Meta AI editor; enter current scene now");
            } else if (driver.isKeyboardVisible()) {
                diag.keyboardState = "KEYBOARD_OPEN";
                emitEvent(diagnosticsListener, diag, EVENT_KEYBOARD_OPEN_DETECTED, currentSceneNumber,
                    unresolvedSend ? CHECKPOINT_SEND_ATTEMPTED : audit.effectiveCheckpoint,
                    "KEYBOARD_OPEN", "IDLE", existingSummary.verifiedCount, "", "Keep keyboard open for Send");
                UiElementInfo liveComposer = MetaAiViewerControls.chatComposer(fg.elements);
                boolean composerHasAnyText = hasNonPlaceholderComposerText(liveComposer);
                boolean exactDraft = MetaAiViewerControls.verifiedComposerDraft(fg.elements, currentPrompt, true) != null;
                boolean alreadySent = initialTurn.confirmed || nativeSubmissionEvidence(fg.elements, prompts, nextPromptIndex);
                boolean generating = UiCheckHelper.isGenerationStillInProgress(fg.elements);
                boolean safeNewEmptyComposer = !pending && !unresolvedSend && liveComposer != null && !composerHasAnyText;
                if (exactDraft) {
                    emitEvent(diagnosticsListener, diag, EVENT_EXACT_PROMPT_VERIFIED, currentSceneNumber,
                        unresolvedSend ? CHECKPOINT_SEND_ATTEMPTED : audit.effectiveCheckpoint,
                        "COMPOSER_READY", "IDLE", existingSummary.verifiedCount, "", "Send verified draft");
                }
                if (!alreadySent && !safeNewEmptyComposer && !(exactDraft && !pending) && !((pending || unresolvedSend) && generating)) {
                    emitDiag(diagnosticsListener, diag, currentSceneNumber,
                        unresolvedSend ? CHECKPOINT_SEND_ATTEMPTED : audit.effectiveCheckpoint,
                        "VERIFYING_KEYBOARD_COMPOSER", "WAITING_FOR_SUBMISSION_EVIDENCE", "IDLE",
                        existingSummary.verifiedCount, "META_AI_SEND_NOT_CONFIRMED",
                        composerHasAnyText
                            ? "Keyboard visible; different or unverified non-empty draft preserved"
                            : "Keyboard visible; waiting for submission evidence");
                    return StepOutcome.waitingUser("Meta AI keyboard खुला है और वर्तमान draft का पूरा प्रमाण नहीं मिला।",
                        "META_AI_SEND_NOT_CONFIRMED", "इसी scene का prompt/image दिखाएँ और Resume दबाएँ।");
                }
                // An exact live unsent draft OR a brand-new empty composer is safe with the keyboard open.
                // A proven sent message or active generation proceeds to recovery only; never resent.
                emitDiag(diagnosticsListener, diag, currentSceneNumber,
                    alreadySent ? CHECKPOINT_PROMPT_SUBMITTED : unresolvedSend ? CHECKPOINT_SEND_ATTEMPTED : CHECKPOINT_PROMPT_PENDING,
                    alreadySent ? "KEYBOARD_VISIBLE_SENT_TURN"
                        : safeNewEmptyComposer ? "KEYBOARD_VISIBLE_EMPTY_COMPOSER"
                        : generating ? "KEYBOARD_VISIBLE_GENERATING"
                        : "KEYBOARD_VISIBLE_DRAFT_VERIFIED",
                    (alreadySent || generating) ? "GENERATING_OR_READY" : "COMPOSER_READY", "IDLE", existingSummary.verifiedCount, "",
                    alreadySent ? "Recover current response"
                        : generating ? "Wait for delayed generation"
                        : safeNewEmptyComposer ? "Paste prompt and send above keyboard"
                        : "Find unique Send arrow above keyboard");
            }
        } else if (driver.isKeyboardVisible()) {
            diag.keyboardState = "KEYBOARD_OPEN";
            emitEvent(diagnosticsListener, diag, EVENT_KEYBOARD_OPEN_DETECTED, currentSceneNumber,
                audit.effectiveCheckpoint, "KEYBOARD_OPEN", "IDLE", existingSummary.verifiedCount,
                "", "Keep keyboard open for Send");
        }
        boolean viewer = MetaAiViewerControls.isViewer(fg.elements)
            || MetaAiViewerControls.hasImageEditComposer(fg.elements);
        UiElementInfo inputField = viewer ? null : (nativeRecovery
            ? MetaAiViewerControls.chatComposer(fg.elements) : UiCheckHelper.findPromptInputField(fg.elements));
        UiElementInfo immediateDownloadBtn = findDownloadButton(fg.elements);
        boolean submittedPrompt = pending;
        boolean recoveredCurrent = false;
        if (nativeRecovery && !submittedPrompt
            && (initialTurn != null && initialTurn.confirmed
                || nativeSubmissionEvidence(fg.elements, prompts, nextPromptIndex))) {
            if (!savePendingPrompt(projectId, nextPromptIndex, currentPrompt)) {
                return StepOutcome.waitingUser("Current generated scene could not be checkpointed.",
                    "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाएँ।");
            }
            submittedPrompt = true;
            pending = true;
            recoveredCurrent = true;
            immediateDownloadBtn = null;
            if (hadStaleAttemptOrLegacyTurn) {
                emitEvent(diagnosticsListener, diag, EVENT_CHECKPOINT_RECONCILED, currentSceneNumber,
                    CHECKPOINT_PROMPT_SUBMITTED, "GENERATING_OR_READY", "WAITING_IMAGE",
                    existingSummary.verifiedCount, "", "Reconciled send attempt -> PROMPT_SUBMITTED");
            }
            emitEvent(diagnosticsListener, diag, EVENT_SEND_SUBMISSION_VERIFIED, currentSceneNumber,
                CHECKPOINT_PROMPT_SUBMITTED, "GENERATING_OR_READY", "WAITING_IMAGE",
                existingSummary.verifiedCount, "", "Open current scene image; do not resend");
        }
        if (unresolvedSend && !submittedPrompt) {
            // A dispatched action may have succeeded despite a failed accessibility result or delayed UI.
            // First recover submission evidence (including delayed generation and collapsed bubble expansion).
            // One persisted retry is permitted ONLY for an unchanged, fingerprint-verified unsent draft.
            if (!verifyPromptSentAfterClick(currentPrompt, prompts, nextPromptIndex, true, pollIntervalMs,
                    initialTurn==null || (!initialTurn.seekAttempted && !initialTurn.toggleAttempted))
                && !retryVerifiedNativeDraftOnce(projectId, currentPrompt, prompts, nextPromptIndex, false, diagnosticsListener, diag, currentSceneNumber, existingSummary.verifiedCount)) {
                ActionOutcome latestScreen=driver.inspectScreen("meta_ai");
                String recoveryDetail="Current turn not verified"
                    + (latestScreen==null?"": " | window="+latestScreen.code
                        +" | package="+(latestScreen.targetPackage.isEmpty()?"UNKNOWN":latestScreen.targetPackage));
                if (safeNativeScreen(latestScreen)) {
                    UiElementInfo candidate=MetaAiViewerControls.latestScenePrompt(latestScreen.elements,prompts);
                    UiElementInfo exact=MetaAiViewerControls.exactCurrentTurnAnchor(latestScreen.elements,prompts,nextPromptIndex);
                    UiElementInfo reply=MetaAiViewerControls.chatComposer(latestScreen.elements);
                    UiElementInfo card=MetaAiViewerControls.currentSceneCard(latestScreen.elements,prompts,nextPromptIndex);
                    boolean retryDone = audit.sendAttempt != null && audit.sendAttempt.optBoolean("visualRetryAttempted", false);
                    String expansionState = initialTurn != null ? initialTurn.expansionResult : "NOT_RUN";
                    recoveryDetail="Checkpoint="+audit.effectiveCheckpoint
                        +" | Prompt="+(exact!=null?"EXACT":candidate==null?"NOT_VISIBLE"
                        :MetaAiViewerControls.isCollapsedPrompt(candidate)?"COLLAPSED":"OTHER_OR_PARTIAL")
                        +" | Expansion="+expansionState
                        +" | Image="+(card!=null?"MATCHED":MetaAiViewerControls.imageCard(latestScreen.elements)!=null?"UNANCHORED_REJECTED":"NONE")
                        +" | Composer="+(reply==null?"NONE":hasNonPlaceholderComposerText(reply)?"HAS_TEXT":"EMPTY")
                        +" | Draft="+(MetaAiViewerControls.verifiedComposerDraft(latestScreen.elements,currentPrompt,true)!=null?"EXACT":"UNVERIFIED")
                        +" | Keyboard="+(driver.isKeyboardVisible()?"OPEN":"CLOSED")
                        +" | RetryAttempted="+retryDone
                        +" | node="+(candidate==null?"none":candidate.left+","+candidate.top+","+candidate.right+","+candidate.bottom)
                        +" | textLength="+(candidate==null?0:MetaAiViewerControls.verifiedTextLength(candidate));
                }
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_SEND_ATTEMPTED,
                    "RECONCILING_SEND", "WAITING_FOR_SUBMISSION_EVIDENCE", "IDLE",
                    existingSummary.verifiedCount, "META_AI_SEND_NOT_CONFIRMED", recoveryDetail);
                return StepOutcome.waitingUser(
                    "Meta AI Send का पिछला प्रयास सुरक्षित है; वर्तमान prompt या image की पुष्टि अभी नहीं हुई (" + recoveryDetail + ")।",
                    "META_AI_SEND_NOT_CONFIRMED",
                    "Meta AI में इसी scene का भेजा गया prompt/image दिखाएँ और Resume दबाएँ। यदि draft वास्तव में नहीं भेजा गया तो स्वयं एक बार Send करें।");
            }
            if (!savePendingPrompt(projectId, nextPromptIndex, currentPrompt)) {
                return StepOutcome.waitingUser("Current scene could not be checkpointed.",
                    "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाएँ।");
            }
            submittedPrompt = true;
            pending = true;
            recoveredCurrent = true;
            immediateDownloadBtn = null;
            emitEvent(diagnosticsListener, diag, EVENT_CHECKPOINT_RECONCILED, currentSceneNumber,
                CHECKPOINT_PROMPT_SUBMITTED, "GENERATING_OR_READY", "WAITING_IMAGE",
                existingSummary.verifiedCount, "", "Reconciled unresolved SEND_ATTEMPTED -> PROMPT_SUBMITTED");
        }

        // Reconcile stale checkpoints when Meta AI is sitting on an empty "Ask Meta AI" composer
        // with no generated image, no generating status, and no Download control visible.
        if (savedDownload != null && !nativeRecovery && !recoveredCurrent && UiCheckHelper.isComposerReadyAndEmpty(fg.elements)) {
            reconcileStaleCheckpointsForScene(projectId, currentSceneNumber);
            savedDownload = null;
            pending = false;
            submittedPrompt = false;
            diag.checkpointAgeMs = 0L;
            diag.downloadConfirmation = "CLEARED_STALE_CHECKPOINT_EMPTY_COMPOSER";
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "EMPTY_COMPOSER_RECOVERED", "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                "", "Resubmit Scene " + currentSceneNumber + " prompt");
        } else if (submittedPrompt && !nativeRecovery && UiCheckHelper.isComposerReadyAndEmpty(fg.elements)) {
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.min(600L, Math.max(250L, pollIntervalMs)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ActionOutcome confirmEmpty = driver.inspectScreen("meta_ai");
                if (confirmEmpty.ok) {
                    diag.actualForegroundApp = confirmEmpty.targetPackage;
                    if (!UiCheckHelper.isWrongForegroundForMetaAi(confirmEmpty.targetPackage)
                        && !UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(confirmEmpty.targetPackage, confirmEmpty.elements)) {
                        fg = confirmEmpty;
                        viewer = MetaAiViewerControls.isViewer(fg.elements)
                            || MetaAiViewerControls.hasImageEditComposer(fg.elements);
                        inputField = viewer ? null : (nativeRecovery ? MetaAiViewerControls.chatComposer(fg.elements) : UiCheckHelper.findPromptInputField(fg.elements));
                        immediateDownloadBtn = findDownloadButton(fg.elements);
                    }
                }
            }
            if (UiCheckHelper.isComposerReadyAndEmpty(fg.elements)) {
                reconcileStaleCheckpointsForScene(projectId, currentSceneNumber);
                pending = false;
                submittedPrompt = false;
                diag.downloadConfirmation = "CLEARED_STALE_PROMPT_EMPTY_COMPOSER";
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                    "EMPTY_COMPOSER_RECOVERED", "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                    "", "Resubmit Scene " + currentSceneNumber + " prompt");
            }
        }

        // After a verified download, Meta AI commonly remains in its image viewer.
        // First look for an explicit recovery action ("New chat", "New thread", "Ask Meta AI", "Close"),
        // and only fall back to Accessibility global Back if no safe UI button recovered the composer.
        if (!pending && !(recoveryTriggered && immediateDownloadBtn != null)
            && (nextPromptIndex > 0 || viewer) && inputField == null) {
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "RECOVERING_COMPOSER", "IDLE", "IDLE", existingSummary.verifiedCount,
                "", "Return to Meta AI prompt composer");
            UiElementInfo recoveryBtn = UiCheckHelper.findMetaAiComposerRecoveryAction(fg.elements);
            if (recoveryBtn != null) {
                ActionOutcome recovered = driver.click(
                    recoveryBtn.viewId, recoveryBtn.contentDesc, recoveryBtn.text, "meta_ai"
                );
                if (recovered.ok) {
                    int maxPolls = pollIntervalMs <= 0L ? 1 : 8;
                    for (int poll = 0; poll < maxPolls; poll++) {
                        if (poll > 0 && pollIntervalMs > 0L) {
                            try {
                                Thread.sleep(Math.max(250L, Math.min(500L, pollIntervalMs)));
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return StepOutcome.waitingUser(
                                    "Meta AI composer की प्रतीक्षा रोक दी गई।",
                                    "META_AI_COMPOSER_WAIT_INTERRUPTED",
                                    "Meta AI में prompt composer खोलें और Confirm Step दबाएँ।"
                                );
                            }
                        }
                        ActionOutcome afterRec = driver.inspectScreen("meta_ai");
                        if (afterRec.ok) {
                            diag.actualForegroundApp = afterRec.targetPackage;
                            if (UiCheckHelper.isWrongForegroundForMetaAi(afterRec.targetPackage)
                                || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(afterRec.targetPackage, afterRec.elements)) {
                                return StepOutcome.waitingUser(
                                    "Meta AI की जगह अन्य स्क्रीन (" + afterRec.targetPackage + ") सामने आ गई।",
                                    "WRONG_FOREGROUND_APP_ACTIVE",
                                    "Meta AI स्क्रीन वापस खोलें और Resume दबाएँ।"
                                );
                            }
                            if (!MetaAiViewerControls.isViewer(afterRec.elements)
                                && !MetaAiViewerControls.hasImageEditComposer(afterRec.elements)) {
                                inputField = nativeRecovery ? MetaAiViewerControls.chatComposer(afterRec.elements) : UiCheckHelper.findPromptInputField(afterRec.elements);
                                if (inputField != null) {
                                    fg = afterRec;
                                    immediateDownloadBtn = findDownloadButton(fg.elements);
                                    break;
                                }
                            }
                        }
                    }
                }
            }

            if (inputField == null) {
                ActionOutcome back = driver.goBack("meta_ai");
                if (!back.ok) {
                    return StepOutcome.waitingUser(
                        "पिछली image verify है, लेकिन Meta AI viewer से सुरक्षित Back नहीं हो सका ("
                            + back.detail + ")।",
                        "META_AI_RETURN_TO_PROMPT_COMPOSER",
                        "Meta AI में Back दबाकर prompt composer खोलें, फिर JARVIS में Confirm Step दबाएँ।"
                    );
                }

                long composerDeadline = System.currentTimeMillis() + (pollIntervalMs <= 0L ? 40L : 8000L);
                int fallbackPolls = 0;
                while (fallbackPolls == 0 || (pollIntervalMs > 0L && System.currentTimeMillis() < composerDeadline)) {
                    fallbackPolls++;
                    ActionOutcome afterBack = driver.inspectScreen("meta_ai");
                    if (afterBack.ok) {
                        diag.actualForegroundApp = afterBack.targetPackage;
                        if (UiCheckHelper.isWrongForegroundForMetaAi(afterBack.targetPackage)
                            || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(afterBack.targetPackage, afterBack.elements)) {
                            return StepOutcome.waitingUser(
                                "Meta AI की जगह अन्य स्क्रीन (" + afterBack.targetPackage + ") सामने आ गई।",
                                "WRONG_FOREGROUND_APP_ACTIVE",
                                "Meta AI स्क्रीन वापस खोलें और Resume दबाएँ।"
                            );
                        }
                        if (UiCheckHelper.containsLoginOrCaptcha(afterBack.elements)) {
                            return StepOutcome.waitingUser(
                                "Back के बाद Meta AI ने Login/CAPTCHA दिखाया।",
                                "LOGIN_OR_CAPTCHA_REQUIRED",
                                "Meta AI में Login पूरा करें, फिर JARVIS में Confirm Step दबाएँ।"
                            );
                        }
                        String afterBackError = UiCheckHelper.detectBlockingErrorText(afterBack.elements);
                        if (!afterBackError.isEmpty()) {
                            return StepOutcome.waitingUser(
                                "Back के बाद Meta AI पर त्रुटि दिखी: " + afterBackError,
                                "META_AI_ERROR_DETECTED",
                                "Meta AI की त्रुटि हल करें और फिर Confirm Step दबाएँ।"
                            );
                        }
                        if (!MetaAiViewerControls.isViewer(afterBack.elements)
                            && !MetaAiViewerControls.hasImageEditComposer(afterBack.elements)) {
                            inputField = nativeRecovery ? MetaAiViewerControls.chatComposer(afterBack.elements) : UiCheckHelper.findPromptInputField(afterBack.elements);
                            if (inputField != null) {
                                fg = afterBack;
                                immediateDownloadBtn = findDownloadButton(fg.elements);
                                break;
                            }
                        }
                    }
                    if (pollIntervalMs <= 0L) {
                        break;
                    }
                    try {
                        Thread.sleep(Math.max(250L, Math.min(500L, pollIntervalMs)));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return StepOutcome.waitingUser(
                            "Meta AI composer की प्रतीक्षा रोक दी गई।",
                            "META_AI_COMPOSER_WAIT_INTERRUPTED",
                            "Meta AI में prompt composer खोलें और Confirm Step दबाएँ।"
                        );
                    }
                }
            }

            if (inputField == null) {
                return StepOutcome.waitingUser(
                    "Back action हुआ, लेकिन Meta AI prompt composer 8 सेकंड में verify नहीं हुआ।",
                    "META_AI_RETURN_TO_PROMPT_COMPOSER",
                    "Meta AI में prompt लिखने वाली screen खोलें; उसके बाद JARVIS में Confirm Step दबाएँ।"
                );
            }
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser(
                "Meta AI automation interrupted before prompt entry.",
                "TASK_INTERRUPTED",
                "Task status जाँचें; Resume करने पर वर्तमान Scene फिर से verify होगा।"
            );
        }
        // Recover the already-generated card only when its visible prompt preview
        // uniquely matches the current scene and is above that card.
        if (!submittedPrompt && matchesCurrentCard(fg.elements, prompts, nextPromptIndex)) {
            submittedPrompt = savePendingPrompt(projectId, nextPromptIndex, currentPrompt);
            if (!submittedPrompt) return StepOutcome.waitingUser(
                "Meta AI prompt progress सुरक्षित नहीं हो पाया।", "META_AI_PROGRESS_SAVE_FAILED",
                "Resume दबाकर वर्तमान Scene की पुष्टि करें।");
        }
        boolean submittedNow = recoveredCurrent;
        if (!submittedPrompt && inputField != null) {
            String firstPrompt = currentPrompt;
            if (isStatusPlaceholder(firstPrompt) || firstPrompt.equals(MetaAiImageTestRunner.DEFAULT_TEST_PROMPT)) {
                return StepOutcome.waitingUser(
                    "Meta AI: Scene " + (nextPromptIndex + 1) + " का prompt अमान्य/generic है; इसे Meta AI में सबमिट नहीं किया जाएगा।",
                    "META_AI_IMAGE_PROMPT_INVALID",
                    "ChatGPT से प्राप्त वास्तविक Scene Image Prompt सेव करें, फिर Resume दबाएँ।"
                );
            }
            emitEvent(diagnosticsListener, diag, EVENT_COMPOSER_FOUND, currentSceneNumber,
                CHECKPOINT_PROMPT_PENDING, "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                "", "Verify and paste Scene " + currentSceneNumber + " prompt");
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                "TYPING_SCENE_PROMPT", "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                "", "Submit Scene " + currentSceneNumber + " prompt");
            // Do not refocus or rewrite an exact existing native draft under the IME.
            // That would move the Send toolbar and can reopen the keyboard on Resume.
            boolean alreadyTyped=nativeRecovery
                && MetaAiViewerControls.verifiedComposerDraft(fg.elements,firstPrompt,true)!=null;
            ActionOutcome typed = alreadyTyped ? ActionOutcome.success("Existing draft verified",fg.targetPackage)
                : nativeRecovery ? driver.setNativeMetaAiComposer(inputField,firstPrompt)
                : driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                firstPrompt,
                "meta_ai"
            );
            ActionOutcome recoveredSend = !typed.ok && driver.supportsAdaptiveUiActions()
                ? driver.findMetaAiVisualSend(firstPrompt) : null;
            if (!typed.ok && (recoveredSend == null || !recoveredSend.ok || recoveredSend.elements.size() != 1)) {
                return StepOutcome.waitingUser(
                    "Meta AI में पूरा image prompt दर्ज होने की पुष्टि नहीं हुई (" + typed.detail + ")।",
                    "META_AI_PROMPT_INPUT_FAILED",
                    "Meta AI composer खुला रखें; JARVIS prompt entry दोबारा verify करेगा।"
                );
            }

            // Meta AI may show its own 'Generating/Creating a response' placeholder
            // in the composer. That text is NOT proof that our prompt was submitted.
            // Wait for the actual Send/Generate control to become accessible.
            UiElementInfo submitBtn = recoveredSend != null && recoveredSend.ok && recoveredSend.elements.size() == 1
                ? recoveredSend.elements.get(0) : null;
            List<UiElementInfo> lastSendScreenElements = null;
            long sendDeadline = System.currentTimeMillis() + 12000L;
            while (submitBtn == null && System.currentTimeMillis() < sendDeadline
                && !Thread.currentThread().isInterrupted()) {
                ActionOutcome postType = nativeRecovery
                    ? MetaAiForegroundRecovery.refresh(driver,pollIntervalMs) : driver.inspectScreen("meta_ai");
                if (postType.ok) {
                    lastSendScreenElements = postType.elements;
                    diag.actualForegroundApp = postType.targetPackage;
                    if (UiCheckHelper.isWrongForegroundForMetaAi(postType.targetPackage)
                        || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(postType.targetPackage, postType.elements)
                        || !UiCheckHelper.isVerifiedMetaAiScreen(postType.targetPackage, postType.elements)) {
                        return StepOutcome.waitingUser(
                            "Send से पहले Meta AI foreground से हट गया (" + postType.targetPackage + ")।",
                            "WRONG_FOREGROUND_APP_ACTIVE",
                            "Meta AI चैट खोलकर Resume दबाएँ; गलत ऐप पर Send क्लिक नहीं किया गया।"
                        );
                    }
                    // Guard against duplicate send ONLY when there is positive proof of submission
                    // (active generation or visible sent prompt bubble above the composer), never merely
                    // because an async composer node hasn't echoed setText yet while Send is enabled.
                    UiElementInfo preCheckSend = UiCheckHelper.findEnabledSendButton(postType.elements);
                    if (nativeRecovery
                        ? nativeSubmissionEvidence(postType.elements, prompts, nextPromptIndex)
                        : preCheckSend == null
                            && (UiCheckHelper.isGenerationStillInProgress(postType.elements)
                                || hasVisiblePromptBubble(postType.elements, currentPrompt))) {
                        if (!savePendingPrompt(projectId, nextPromptIndex, currentPrompt)) {
                            return StepOutcome.waitingUser(
                                "Meta AI prompt पहले ही भेजा जा चुका लगता है, लेकिन progress सेव नहीं हुआ।",
                                "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाकर वर्तमान Scene की पुष्टि करें।");
                        }
                        submittedPrompt = true;
                        submittedNow = true;
                        immediateDownloadBtn = null;
                        emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_SUBMITTED,
                            "PROMPT_ALREADY_SUBMITTED_VERIFIED", "GENERATING", "WAITING_IMAGE", existingSummary.verifiedCount,
                            "", "Wait for Meta AI image generation");
                        break;
                    }
                    UiElementInfo liveComposer = nativeRecovery ? MetaAiViewerControls.chatComposer(postType.elements) : UiCheckHelper.findPromptInputField(postType.elements);
                    if (!nativeRecovery && UiCheckHelper.isExactMetaAiPromptInComposer(postType.elements, currentPrompt)) {
                        emitEvent(diagnosticsListener, diag, EVENT_EXACT_PROMPT_VERIFIED, currentSceneNumber,
                            CHECKPOINT_PROMPT_PENDING, "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                            "", "Locate Send button");
                    }
                    if (nativeRecovery) {
                        UiElementInfo draft=MetaAiViewerControls.verifiedComposerDraft(postType.elements,currentPrompt,false);
                        if (safeNativeScreen(postType) && draft!=null
                            && !UiCheckHelper.isGenerationStillInProgress(postType.elements)) {
                            emitEvent(diagnosticsListener, diag, EVENT_EXACT_PROMPT_VERIFIED, currentSceneNumber,
                                CHECKPOINT_PROMPT_PENDING, "COMPOSER_READY", "IDLE", existingSummary.verifiedCount,
                                "", "Locate Send button above keyboard");
                            ActionOutcome visual=driver.findMetaAiVisualSend(currentPrompt);
                            submitBtn=verifiedNativeVisualSend(visual);
                            if (submitBtn==null) submitBtn=MetaAiViewerControls.explicitComposerSend(postType.elements,draft);
                        }
                    } else if (driver.supportsAdaptiveUiActions()) {
                        // Prefer semantic Send/Submit/Generate/Ask Meta AI/भेजें button (resolved to clickable parent),
                        // then safe composer-adjacent control, then visual Send icon fallback.
                        UiElementInfo labelled = UiCheckHelper.findEnabledSendButton(postType.elements);
                        if (labelled != null && UiCheckHelper.isMetaAiSendLabelMatch(labelled)) {
                            submitBtn = labelled;
                        }
                        if (submitBtn == null) {
                            submitBtn = UiCheckHelper.findEnabledSendButtonForComposer(
                                postType.elements, liveComposer != null ? liveComposer : inputField);
                        }
                        if (submitBtn == null) {
                            ActionOutcome visual = driver.findMetaAiVisualSend(currentPrompt);
                            if (visual.ok && visual.elements.size() == 1
                                && MetaAiViewerControls.hasBounds(visual.elements.get(0))) {
                                submitBtn = visual.elements.get(0);
                            }
                        }
                    } else {
                        submitBtn = UiCheckHelper.findEnabledSendButtonForComposer(
                            postType.elements, liveComposer != null ? liveComposer : inputField);
                    }
                    if (submitBtn != null) {
                        if (!nativeRecovery) submitBtn = UiCheckHelper.resolveClickableParentBounds(postType.elements, submitBtn);
                        break;
                    }
                }
                try {
                    Thread.sleep(pollIntervalMs <= 0L ? 20L : 350L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return StepOutcome.waitingUser(
                        "Meta AI Send button की प्रतीक्षा रोक दी गई।",
                        "TASK_INTERRUPTED",
                        "Resume करने पर JARVIS पहले Send button को दोबारा verify करेगा।"
                    );
                }
            }

            if (!submittedNow) {
                if (submitBtn == null) {
                    return StepOutcome.waitingUser(
                        "Meta AI में prompt भर गया, लेकिन composer का Send/Generate बटन नहीं मिला।",
                        "META_AI_SEND_BUTTON_NOT_FOUND",
                        "Meta AI स्क्रीन खुली रखें; JARVIS गलत जगह क्लिक नहीं करेगा और image download चरण पर आगे नहीं बढ़ेगा।"
                    );
                }

                if (Thread.currentThread().isInterrupted()) {
                    return StepOutcome.waitingUser(
                        "Meta AI prompt Send करने से पहले automation रोक दी गई।",
                        "TASK_INTERRUPTED",
                        "Resume करने पर JARVIS Send button को फिर से खोजेगा।"
                    );
                }

                // Ensure clickable parent is used even if a child icon/label was returned.
                if (!nativeRecovery && lastSendScreenElements != null) {
                    submitBtn = UiCheckHelper.resolveClickableParentBounds(lastSendScreenElements, submitBtn);
                }
                if (nativeRecovery && !saveSendAttempt(projectId, nextPromptIndex, currentPrompt)) {
                    return StepOutcome.waitingUser("Send attempt checkpoint could not be saved.",
                        "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाएँ; कोई Send नहीं किया गया।");
                }
                emitEvent(diagnosticsListener, diag, EVENT_BLUE_SEND_BUTTON_FOUND, currentSceneNumber,
                    nativeRecovery ? CHECKPOINT_SEND_ATTEMPTED : CHECKPOINT_PROMPT_PENDING,
                    "COMPOSER_READY", "IDLE", existingSummary.verifiedCount, "", "Verify Send bounds");
                boolean hasVerifiedBounds = nativeRecovery
                    ? MetaAiViewerControls.hasBounds(submitBtn)
                    : UiCheckHelper.isVerifiedSendButtonBounds(submitBtn, lastSendScreenElements != null ? UiCheckHelper.findPromptInputField(lastSendScreenElements) : inputField);
                if (hasVerifiedBounds) {
                    diag.clickedButtonLabel = !submitBtn.contentDesc.isEmpty() ? submitBtn.contentDesc : submitBtn.text;
                    diag.clickedResourceId = submitBtn.viewId;
                    diag.clickCoordinates = "(" + Math.round((submitBtn.left + submitBtn.right) / 2.0f)
                        + ", " + Math.round((submitBtn.top + submitBtn.bottom) / 2.0f) + ")";
                    emitEvent(diagnosticsListener, diag, EVENT_SEND_BOUNDS_VERIFIED, currentSceneNumber,
                        nativeRecovery ? CHECKPOINT_SEND_ATTEMPTED : CHECKPOINT_PROMPT_PENDING,
                        "COMPOSER_READY", "IDLE", existingSummary.verifiedCount, "", "Click Send control");
                }
                if (nativeRecovery) {
                    emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_SEND_ATTEMPTED,
                        "SEND_DISPATCH", "WAITING_FOR_SUBMISSION_EVIDENCE", "IDLE",
                        existingSummary.verifiedCount, "", "Verify current scene before download");
                }
                boolean directGestureOnly = submitBtn.viewId.isEmpty()
                    && submitBtn.contentDesc.isEmpty()
                    && submitBtn.text.isEmpty();
                emitEvent(diagnosticsListener, diag, EVENT_SEND_CLICK_ATTEMPTED, currentSceneNumber,
                    nativeRecovery ? CHECKPOINT_SEND_ATTEMPTED : CHECKPOINT_PROMPT_PENDING,
                    "COMPOSER_READY", "IDLE", existingSummary.verifiedCount, "",
                    directGestureOnly ? "Dispatch gesture at verified Send center" : "Try Accessibility ACTION_CLICK");
                ActionOutcome clicked = nativeRecovery
                    ? driver.dispatchNativeMetaAiSend(currentPrompt,submitBtn,directGestureOnly) : clickResolvedSendButton(submitBtn);
                // A timeout is not proof of non-dispatch. Only the explicit
                // pre-dispatch failure code permits a safe re-detection.
                if (nativeRecovery && "META_AI_SEND_NOT_DISPATCHED".equals(clicked.code)
                    && pollIntervalMs>0L && !Thread.currentThread().isInterrupted()) {
                    clicked=driver.dispatchNativeMetaAiSend(currentPrompt,submitBtn,directGestureOnly);
                }
                if (nativeRecovery && "META_AI_SEND_NOT_DISPATCHED".equals(clicked.code)) {
                    boolean cleared=clearUndispatchedNativeSend(projectId,nextPromptIndex,currentPrompt);
                    emitDiag(diagnosticsListener,diag,currentSceneNumber,
                        cleared?CHECKPOINT_PROMPT_PENDING:CHECKPOINT_SEND_ATTEMPTED,
                        "SEND_NOT_DISPATCHED","COMPOSER_READY","IDLE",existingSummary.verifiedCount,
                        "META_AI_SEND_CLICK_FAILED",clicked.detail);
                    return StepOutcome.waitingUser("Meta AI Send was not dispatched: "+clicked.detail,
                        "META_AI_SEND_CLICK_FAILED","Meta AI में वही draft रखें और Resume दबाएँ।");
                }
                if (nativeRecovery && clicked.ok)
                    markNativeSendDispatched(projectId,nextPromptIndex,currentPrompt);
                if (directGestureOnly && clicked.ok && hasVerifiedBounds) {
                    emitEvent(diagnosticsListener, diag, EVENT_SEND_GESTURE_COMPLETED, currentSceneNumber,
                        nativeRecovery ? CHECKPOINT_SEND_ATTEMPTED : CHECKPOINT_PROMPT_PENDING,
                        "SENDING", "IDLE", existingSummary.verifiedCount, "", "Verify prompt submission");
                }
                boolean adaptiveSendVerify = driver.supportsAdaptiveUiActions();
                boolean verifiedSent = false;
                if (nativeRecovery) {
                    verifiedSent = verifyPromptSentAfterClick(currentPrompt, prompts, nextPromptIndex, true, pollIntervalMs);
                    if (!verifiedSent) verifiedSent = retryVerifiedNativeDraftOnce(
                        projectId, currentPrompt, prompts, nextPromptIndex, !directGestureOnly,
                        diagnosticsListener, diag, currentSceneNumber, existingSummary.verifiedCount);
                } else if (clicked.ok) {
                    verifiedSent = adaptiveSendVerify
                        ? verifyPromptSentAfterClick(currentPrompt, prompts, nextPromptIndex, false, pollIntervalMs)
                        : true;
                } else {
                    // Duplicate-send prevention: check live screen FIRST before trying any fallback click.
                    ActionOutcome afterFail = driver.inspectScreen("meta_ai");
                    if (afterFail.ok && UiCheckHelper.hasPromptLeftComposerOrSubmitted(afterFail.elements, currentPrompt)) {
                        verifiedSent = true;
                    }
                }

                // If click returned ok or failed while the full prompt is STILL sitting unchanged in the composer,
                // allow at most ONE safe fallback attempt (verified bounds tap / visual arrow) and re-verify.
                if (!nativeRecovery && !verifiedSent && !Thread.currentThread().isInterrupted() && adaptiveSendVerify && !directGestureOnly) {
                    ActionOutcome recheck = driver.inspectScreen("meta_ai");
                    boolean stillInComposer = recheck.ok && UiCheckHelper.isComposerShowingPrompt(recheck.elements, currentPrompt);
                    if (recheck.ok && UiCheckHelper.hasPromptLeftComposerOrSubmitted(recheck.elements, currentPrompt)) {
                        verifiedSent = true;
                    } else if (stillInComposer) {
                        UiElementInfo recheckComposer = UiCheckHelper.findPromptInputField(recheck.elements);
                        ActionOutcome fallbackClick = ActionOutcome.error("NO_FALLBACK", "No fallback Send target", "");
                        if (UiCheckHelper.isVerifiedSendButtonBounds(submitBtn, recheckComposer != null ? recheckComposer : inputField)) {
                            fallbackClick = driver.tapAt(
                                (submitBtn.left + submitBtn.right) / 2.0f,
                                (submitBtn.top + submitBtn.bottom) / 2.0f,
                                "meta_ai"
                            );
                        }
                        if (!fallbackClick.ok && !"MetaAiVisualSend".equals(submitBtn.className)) {
                            ActionOutcome visual = driver.findMetaAiVisualSend(currentPrompt);
                            if (visual.ok && visual.elements.size() == 1
                                && UiCheckHelper.isVerifiedSendButtonBounds(visual.elements.get(0), recheckComposer != null ? recheckComposer : inputField)) {
                                UiElementInfo hit = visual.elements.get(0);
                                fallbackClick = driver.tapAt(
                                    (hit.left + hit.right) / 2.0f,
                                    (hit.top + hit.bottom) / 2.0f,
                                    "meta_ai"
                                );
                            }
                        }
                        if (fallbackClick.ok) {
                            clicked = fallbackClick;
                            emitEvent(diagnosticsListener, diag, EVENT_SEND_GESTURE_COMPLETED, currentSceneNumber,
                                CHECKPOINT_PROMPT_PENDING, "SENDING", "IDLE", existingSummary.verifiedCount,
                                "", "Verify prompt submission after gesture");
                            verifiedSent = verifyPromptSentAfterClick(currentPrompt, prompts, nextPromptIndex, false, pollIntervalMs);
                        }
                    }
                }

                if (!nativeRecovery && !verifiedSent && !clicked.ok) {
                    return StepOutcome.waitingUser(
                        "Meta AI का Send/Generate control मिला, लेकिन click सफल नहीं हुआ (" + clicked.detail + ")।",
                        "META_AI_SEND_CLICK_FAILED",
                        "Meta AI स्क्रीन खुली रखें; JARVIS केवल पहचाने गए Send control पर दोबारा प्रयास करेगा।"
                    );
                }
                if (!verifiedSent) {
                    return StepOutcome.waitingUser(
                        nativeRecovery ? "Meta AI Send attempt सुरक्षित है, लेकिन current scene का प्रमाण अभी नहीं मिला। Duplicate Send नहीं किया गया।"
                            : "Meta AI Send बटन दबाया गया, लेकिन prompt अभी भी composer में दिख रहा है — duplicate भेजने से रोकने के लिए रोक दिया गया।",
                        "META_AI_SEND_NOT_CONFIRMED",
                        "Meta AI में जाँचें कि Scene " + currentSceneNumber + " का prompt चला गया है या नहीं, फिर Resume दबाएँ।"
                    );
                }
                if (!savePendingPrompt(projectId, nextPromptIndex, currentPrompt)) {
                    return StepOutcome.waitingUser(
                        "Meta AI prompt भेजा गया, लेकिन उसका progress सुरक्षित नहीं हो पाया।",
                        "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाकर वर्तमान Scene की पुष्टि करें।");
                }
                submittedPrompt = true;
                submittedNow = true;
                immediateDownloadBtn = null;
                emitEvent(diagnosticsListener, diag, EVENT_SEND_SUBMISSION_VERIFIED, currentSceneNumber,
                    CHECKPOINT_PROMPT_SUBMITTED, "GENERATING", "WAITING_IMAGE", existingSummary.verifiedCount,
                    "", "Wait for Meta AI image generation");
            }
        } else if (!submittedPrompt && (nativeRecovery || immediateDownloadBtn == null)) {
            return StepOutcome.waitingUser(
                "Meta AI स्क्रीन (" + fg.targetPackage + ") पर prompt input या Download/Save बटन उपलब्ध नहीं मिला।",
                "DOWNLOAD_UI_NOT_FOUND",
                "Meta AI में image जनरेट करके Download/Save बटन दबाएँ या '🖼 Import Images' से फ़ाइल चुनें।"
            );
        }

        // If a resumed prompt already shows the verified Download button on foreground, use it directly.
        // Never treat a pre-Send Download button as success when a fresh prompt was submitted in this run.
        boolean skipShareNeighbor = false;
        int maxDownloadAttempts = pollIntervalMs > 0L ? 3 : 1;
        for (int dlAttempt = 0; dlAttempt < maxDownloadAttempts; dlAttempt++) {
            DownloadDiscoveryResult dlDiscovery;
            if (dlAttempt == 0 && !nativeRecovery && !submittedNow && immediateDownloadBtn != null) {
                dlDiscovery = DownloadDiscoveryResult.found(immediateDownloadBtn, "IMMEDIATE_BUTTON");
            } else if (submittedPrompt || dlAttempt > 0) {
                dlDiscovery = waitForGenerationAndFindDownloadButton(
                    currentPrompt, currentSceneNumber, existingSummary.verifiedCount,
                    diagnosticsListener, diag, skipShareNeighbor, nativeRecovery, prompts, nextPromptIndex,
                    initialTurn != null && initialTurn.seekAttempted && !initialTurn.confirmed);
            } else {
                dlDiscovery = DownloadDiscoveryResult.found(immediateDownloadBtn, "IMMEDIATE_BUTTON");
            }

            if (dlDiscovery.blockingReason != null) {
                if (MetaAiSourcePolicy.LIMIT_REASON.equals(dlDiscovery.blockingReason)) {
                    StepOutcome handoff = automaticWhatsAppHandoff(projectId, currentSceneNumber);
                    if (handoff != null) return handoff;
                    reconcileStaleCheckpointsForScene(projectId, currentSceneNumber);
                }
                return StepOutcome.waitingUser(
                    dlDiscovery.blockingDetail,
                    dlDiscovery.blockingReason,
                    MetaAiSourcePolicy.LIMIT_REASON.equals(dlDiscovery.blockingReason)
                        ? MetaAiSourcePolicy.LIMIT_HINT
                        : "Meta AI स्क्रीन जांचें, images डाउनलोड करें और Confirm Step या '🖼 Import Images' दबाएँ।"
                );
            }

            if (dlDiscovery.downloadButton == null && dlDiscovery.tapX == null) {
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_PENDING,
                    "DETECTING_DOWNLOAD_UI", "READY", "DOWNLOAD_UI_NOT_FOUND", existingSummary.verifiedCount,
                    "DOWNLOAD_UI_NOT_FOUND", dlDiscovery.blockingDetail!=null?dlDiscovery.blockingDetail:"Tap Download or Import Images");
                String detail = submittedPrompt
                    ? "Meta AI में prompt सबमिट किया गया, लेकिन Download/Save बटन UI में नहीं मिला।"
                    : "Meta AI स्क्रीन पर Download/Save बटन उपलब्ध नहीं है।";
                return StepOutcome.waitingUser(
                    detail,
                    "DOWNLOAD_UI_NOT_FOUND",
                    "Meta AI में image पूरी होने पर Download/Save दबाएँ या JARVIS में '🖼 Import Images' से चुनें।"
                );
            }

            // Record clicked control identity and coordinates BEFORE dispatching click.
            populateClickedButtonDiagnostics(diag, dlDiscovery);

            // Capture timestamp, generation & existing MediaStore IDs strictly BEFORE clicking Download.
            MediaBaseline baseline = mediaScanner.captureBaseline();
            if (Thread.currentThread().isInterrupted()) {
                return StepOutcome.waitingUser(
                    "Meta AI automation interrupted before Download/Save.",
                    "TASK_INTERRUPTED",
                    "Task status जाँचें; कोई अगला download action नहीं भेजा गया।"
                );
            }
            diag.freshBaselineStatus = (recoveryTriggered || dlAttempt > 0 ? "FRESH_BASELINE_CAPTURED" : "BASELINE_CAPTURED")
                + "(ts=" + baseline.timestampSeconds + "s,gen=" + baseline.generation
                + ",ids=" + baseline.existingMediaIds.size() + ")";
            diag.downloadConfirmation = "DISPATCHING_CLICK";
            emitEvent(diagnosticsListener, diag, EVENT_IMAGE_DOWNLOAD_STARTED, currentSceneNumber,
                CHECKPOINT_DOWNLOAD_PENDING, "IMAGE_READY", "DOWNLOAD_CLICKED", existingSummary.verifiedCount,
                "", "Capture downloaded image from MediaStore");

            final int downloadIndex = nextPromptIndex;
            final int currentDownloadRetrySnapshot = persistedDownloadRetryCount;
            final int currentRecoverySnapshot = persistedRecoveryCount;
            final long createdNowMs = System.currentTimeMillis();
            if (nativeRecovery && !projectRepository.updateWorkflowArtifacts(projectId, current -> {
                JSONObject checkpoint = new JSONObject();
                checkpoint.put("sceneIndex", downloadIndex);
                checkpoint.put("sceneNumber", downloadIndex + 1);
                checkpoint.put("timestampMs", baseline.timestampMs);
                checkpoint.put("snapshotComplete", baseline.snapshotComplete);
                JSONArray ids = new JSONArray();
                for (Long id : baseline.existingMediaIds) ids.put(id);
                checkpoint.put("existingIds", ids);
                checkpoint.put("baseline", baseline.toJson());
                checkpoint.put("createdAtMs", createdNowMs);
                checkpoint.put("dispatchState","PREPARED");
                checkpoint.put("clickedLabel", diag.clickedButtonLabel);
                checkpoint.put("clickedResourceId", diag.clickedResourceId);
                checkpoint.put("downloadRetryCount", currentDownloadRetrySnapshot);
                checkpoint.put("ambiguityRecoveryCount", currentRecoverySnapshot);
                current.put("metaAiPendingDownload", checkpoint);
                upsertSceneCheckpointLocked(current, downloadIndex + 1, CHECKPOINT_DOWNLOAD_IN_PROGRESS);
            })) {
                return StepOutcome.waitingUser(
                    "Download से पहले checkpoint सुरक्षित नहीं हुआ; click नहीं किया गया।",
                    "META_AI_PROGRESS_SAVE_FAILED", "डाउनलोड हुई image को Import Images से चुनें।");
            }
            ActionOutcome dlClick;
            if (dlDiscovery.tapX != null && dlDiscovery.tapY != null) {
                dlClick = driver.tapAt(dlDiscovery.tapX, dlDiscovery.tapY, "meta_ai");
            } else {
                UiElementInfo download = dlDiscovery.downloadButton;
                dlClick = "MetaAiVisualDownload".equals(download.className)
                    ? driver.tapAt((download.left + download.right) / 2f,
                        (download.top + download.bottom) / 2f, "meta_ai")
                    : driver.click(download.viewId, download.contentDesc, download.text, "meta_ai");
            }
            if (!dlClick.ok) {
                if ("SHARE_NEIGHBOR_FALLBACK".equals(dlDiscovery.strategy) && dlAttempt + 1 < maxDownloadAttempts) {
                    skipShareNeighbor = true;
                    continue;
                }
                return StepOutcome.waitingUser(
                    "Meta AI Download/Save बटन पर क्लिक नहीं हो सका (" + dlClick.detail + ")।",
                    "DOWNLOAD_CLICK_FAILED",
                    "Meta AI में Download/Save बटन खुद दबाएँ और Confirm Step करें या '🖼 Import Images' चुनें।"
                );
            }

            if (nativeRecovery) {
                projectRepository.updateWorkflowArtifacts(projectId,current->{
                    JSONObject downloadReservation=current.optJSONObject("metaAiPendingDownload");
                    if (downloadReservation!=null && downloadReservation.optInt("sceneIndex",-1)==downloadIndex
                        && downloadReservation.optLong("createdAtMs",-1L)==createdNowMs)
                        downloadReservation.put("dispatchState","CLICK_ACKNOWLEDGED");
                });
            }

            // Verify post-click UI/notification so an accidental Share sheet or wrong screen
            // never locks Scene N indefinitely into DOWNLOAD_IN_PROGRESS.
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.min(500L, Math.max(250L, pollIntervalMs)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ActionOutcome postClick = driver.inspectScreen("meta_ai");
                if (UiCheckHelper.isAndroidShareSheetOrChooser(postClick.targetPackage, postClick.elements)
                    || (!postClick.ok && UiCheckHelper.isAndroidShareSheetOrChooser(driver.getObservedForegroundPackage(), null))) {
                    diag.downloadConfirmation = "ACCIDENTAL_SHARE_SHEET_DISMISSED";
                    diag.lastError = "ACCIDENTAL_SHARE_SHEET";
                    driver.goBack("meta_ai");
                    skipShareNeighbor = true;
                    emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_IMAGE_READY,
                        "RETRY_DOWNLOAD_STRATEGY", "IMAGE_READY", "FALSE_CLICK_RECOVERING",
                        existingSummary.verifiedCount, "ACCIDENTAL_SHARE_SHEET",
                        "Dismissed Share sheet; retry Download action");
                    if (dlAttempt + 1 < maxDownloadAttempts) {
                        continue;
                    }
                    return StepOutcome.waitingUser(
                        "Download क्लिक करने पर गलत Share Sheet खुल गई; JARVIS ने Share रद्द कर दिया है।",
                        "DOWNLOAD_UI_NOT_FOUND",
                        "Meta AI viewer में असली Download/Save दबाएँ या JARVIS में Resume दबाएँ।"
                    );
                }
                if (postClick.ok && !postClick.targetPackage.isEmpty()) {
                    diag.actualForegroundApp = postClick.targetPackage;
                }
                AutomationDriver.NotificationSignal notif = driver.getRecentTargetNotification("meta_ai", 4000L);
                if (notif != null) {
                    diag.downloadConfirmation = "NOTIFICATION_" + notif.summary;
                } else if (postClick.ok && UiCheckHelper.hasDownloadConfirmationUiFeedback(postClick.elements)) {
                    diag.downloadConfirmation = "UI_FEEDBACK_CONFIRMED";
                } else {
                    diag.downloadConfirmation = "CLICK_DISPATCHED_POLLING_MEDIASTORE";
                }
            } else {
                AutomationDriver.NotificationSignal notif = driver.getRecentTargetNotification("meta_ai", 4000L);
                diag.downloadConfirmation = notif != null
                    ? ("NOTIFICATION_" + notif.summary)
                    : "CLICK_DISPATCHED_POLLING_MEDIASTORE";
            }

            if (!nativeRecovery && !projectRepository.updateWorkflowArtifacts(projectId, current -> {
                JSONObject checkpoint = new JSONObject();
                checkpoint.put("sceneIndex", downloadIndex);
                checkpoint.put("sceneNumber", downloadIndex + 1);
                checkpoint.put("timestampMs", baseline.timestampMs);
                checkpoint.put("snapshotComplete", baseline.snapshotComplete);
                JSONArray ids = new JSONArray();
                for (Long id : baseline.existingMediaIds) ids.put(id);
                checkpoint.put("existingIds", ids);
                checkpoint.put("baseline", baseline.toJson());
                checkpoint.put("createdAtMs", createdNowMs);
                checkpoint.put("dispatchState","CLICK_ACKNOWLEDGED");
                checkpoint.put("clickedLabel", diag.clickedButtonLabel);
                checkpoint.put("clickedResourceId", diag.clickedResourceId);
                checkpoint.put("downloadRetryCount", currentDownloadRetrySnapshot);
                checkpoint.put("ambiguityRecoveryCount", currentRecoverySnapshot);
                current.put("metaAiPendingDownload", checkpoint);
                upsertSceneCheckpointLocked(current, downloadIndex + 1, CHECKPOINT_DOWNLOAD_IN_PROGRESS);
            })) {
                return StepOutcome.waitingUser(
                    "Download क्लिक हुआ लेकिन उसका checkpoint सुरक्षित नहीं हुआ।",
                    "META_AI_PROGRESS_SAVE_FAILED", "डाउनलोड हुई image को Import Images से चुनें।");
            }
            diag.checkpointAgeMs = 0L;
            StepOutcome outcome = finishDownloadedImage(
                projectId, prompts, nextPromptIndex, baseline,
                diagnosticsListener, diag, existingSummary.verifiedCount, mediaStoreWaitMs);
            if (outcome.type == StepOutcome.Type.WAITING_USER
                && "MEDIASTORE_NEW_IMAGE_NOT_FOUND".equals(outcome.waitingReason)
                && pollIntervalMs > 0L
                && (diag.downloadConfirmation.startsWith("NOTIFICATION_")
                    || "UI_FEEDBACK_CONFIRMED".equals(diag.downloadConfirmation))) {
                // Reconcile the already-confirmed download against the ORIGINAL baseline once
                // before ever considering another Download tap (handles delayed Android 16 indexing).
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                    "RECONCILING_CONFIRMED_DOWNLOAD", "IMAGE_READY", "MEDIASTORE_RECONCILING",
                    existingSummary.verifiedCount, "", "Rescan original MediaStore baseline");
                long reconcileWaitMs = Math.min(Math.max(mediaStoreWaitMs, 2500L), 8000L);
                outcome = finishDownloadedImage(
                    projectId, prompts, nextPromptIndex, baseline,
                    diagnosticsListener, diag, existingSummary.verifiedCount, reconcileWaitMs);
            }
            if (outcome.type == StepOutcome.Type.WAITING_USER
                && "META_AI_AMBIGUOUS_DOWNLOAD".equals(outcome.waitingReason)) {
                if (persistedRecoveryCount < MAX_AMBIGUITY_RECOVERY_ATTEMPTS && dlAttempt + 1 < maxDownloadAttempts) {
                    persistedRecoveryCount++;
                    persistedDownloadRetryCount++;
                    recoveryTriggered = true;
                    persistAmbiguityRecoveryCounters(
                        projectId, currentSceneNumber, persistedRecoveryCount, persistedDownloadRetryCount, true);
                    diag.downloadRetryCount = persistedDownloadRetryCount;
                    diag.ambiguityRecoveryStatus = "AUTO_RETRYING_FRESH_BASELINE(attempt="
                        + persistedRecoveryCount + "/" + MAX_AMBIGUITY_RECOVERY_ATTEMPTS + ")";
                    diag.freshBaselineStatus = "PENDING_FRESH_BASELINE";
                    emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_IMAGE_READY,
                        "RETRYING_AFTER_AMBIGUITY", "IMAGE_READY", "AMBIGUOUS_RETRYING_FRESH",
                        existingSummary.verifiedCount, "META_AI_AMBIGUOUS_DOWNLOAD",
                        "Verify preview, capture fresh baseline, click Download once");
                    continue;
                }
                diag.ambiguityRecoveryStatus = persistedRecoveryCount >= MAX_AMBIGUITY_RECOVERY_ATTEMPTS
                    ? ("EXHAUSTED_MANUAL_IMPORT_REQUIRED(" + persistedRecoveryCount + "/" + MAX_AMBIGUITY_RECOVERY_ATTEMPTS + ")")
                    : "EXHAUSTED_IN_RUN_MANUAL_IMPORT_REQUIRED";
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                    "AMBIGUOUS_DOWNLOAD_EXHAUSTED", "READY", "AMBIGUOUS_DOWNLOAD",
                    existingSummary.verifiedCount, "META_AI_AMBIGUOUS_DOWNLOAD",
                    "Import Images से इसी Scene की सही image चुनें।");
                return outcome;
            }
            if (outcome.type != StepOutcome.Type.WAITING_USER
                || !"MEDIASTORE_NEW_IMAGE_NOT_FOUND".equals(outcome.waitingReason)
                || dlAttempt + 1 >= maxDownloadAttempts) {
                return outcome;
            }
            persistedDownloadRetryCount++;
            persistAmbiguityRecoveryCounters(
                projectId, currentSceneNumber, persistedRecoveryCount, persistedDownloadRetryCount, false);
            diag.downloadRetryCount = persistedDownloadRetryCount;
            if ("SHARE_NEIGHBOR_FALLBACK".equals(dlDiscovery.strategy)) {
                skipShareNeighbor = true;
            }
            diag.freshBaselineStatus = "PENDING_FRESH_BASELINE";
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                "RETRYING_DOWNLOAD_DISCOVERY", "IMAGE_READY", "MEDIASTORE_MISS_RETRYING",
                existingSummary.verifiedCount, "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
                "Reconcile UI and retry safe Download action");
        }
        return StepOutcome.waitingUser(
            "Meta AI Download प्रयास के बाद भी MediaStore में नई image नहीं मिली।",
            "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
            "Resume दबाएँ या '🖼 Import Images' से image चुनें।"
        );
    }

    private String safeVerifiedPackage(String alias) {
        String pkg = driver.getVerifiedPackage(alias);
        return pkg != null ? pkg : "";
    }

    // Explicit project opt-in. Preserve verified files and move only the refused scene.
    // Never alternate back to native Meta AI when the WhatsApp provider also refuses.
    private StepOutcome automaticWhatsAppHandoff(String projectId, int sceneNumber) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        if (!MetaAiSourcePolicy.isAutomaticFallbackAuthorized(artifacts) || cloneAutoLauncher == null)
            return null;
        boolean saved = projectRepository.updateWorkflowArtifacts(projectId, current -> {
            if (!MetaAiSourcePolicy.isAutomaticFallbackAuthorized(current))
                throw new org.json.JSONException("Handoff no longer authorized");
            ImageVerificationSummary verified = verifyPersistedImages(projectRepository, artifactVerifier, projectId, current);
            if (!verified.failureDetail.isEmpty() || verified.verifiedCount != sceneNumber - 1)
                throw new org.json.JSONException("Scene verification changed");
            current.put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE);
            current.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO);
            current.put("whatsappCloneAutoConfirmedOfficialChat", true);
            current.put("metaAiNextPromptIndex", sceneNumber - 1);
            current.remove("metaAiPendingDownload");
            current.remove("metaAiPendingPromptIndex");
            current.remove("metaAiPendingPromptText");
            current.remove("metaAiSendAttempt");
            clearAmbiguityRecoveryCountersLocked(current);
            upsertSceneCheckpointLocked(current, sceneNumber, CHECKPOINT_PROMPT_PENDING);
        });
        return saved ? StepOutcome.continueStep(
            "Native Meta AI limit; authorized WhatsApp handoff for Scene " + sceneNumber
            + ". Previously verified images preserved.") : null;
    }

    private void reconcileStaleCheckpointsForScene(String projectId, int sceneNumber) {
        projectRepository.updateWorkflowArtifacts(projectId, current -> {
            current.remove("metaAiPendingDownload");
            current.remove("metaAiPendingPromptIndex");
            current.remove("metaAiPendingPromptText");
            current.remove("metaAiSendAttempt");
            clearAmbiguityRecoveryCountersLocked(current);
            upsertSceneCheckpointLocked(current, sceneNumber, CHECKPOINT_PROMPT_PENDING);
        });
    }

    private static int readSceneIntMetric(
        JSONObject artifacts,
        String sceneKey,
        String metricKey,
        int currentSceneNumber
    ) {
        if (artifacts == null || currentSceneNumber <= 0) {
            return 0;
        }
        if (artifacts.optInt(sceneKey, -1) != currentSceneNumber) {
            return 0;
        }
        return Math.max(0, artifacts.optInt(metricKey, 0));
    }

    private void persistAmbiguityRecoveryCounters(
        String projectId,
        int sceneNumber,
        int recoveryCount,
        int downloadRetryCount,
        boolean clearPendingDownload
    ) {
        projectRepository.updateWorkflowArtifacts(projectId, current -> {
            current.put("metaAiAmbiguityRecoveryScene", sceneNumber);
            current.put("metaAiAmbiguityRecoveryCount", Math.max(0, recoveryCount));
            current.put("metaAiDownloadRetryCount", Math.max(0, downloadRetryCount));
            current.put("metaAiLastRecoveryAtMs", System.currentTimeMillis());
            if (clearPendingDownload) {
                current.remove("metaAiPendingDownload");
            }
        });
    }

    private static void clearAmbiguityRecoveryCountersLocked(JSONObject current) {
        if (current == null) {
            return;
        }
        current.remove("metaAiAmbiguityRecoveryScene");
        current.remove("metaAiAmbiguityRecoveryCount");
        current.remove("metaAiDownloadRetryCount");
        current.remove("metaAiLastRecoveryAtMs");
    }

    private static void populateClickedButtonDiagnostics(LiveDiagnostics diag, DownloadDiscoveryResult dlDiscovery) {
        if (diag == null || dlDiscovery == null) {
            return;
        }
        if (dlDiscovery.tapX != null && dlDiscovery.tapY != null) {
            diag.clickedButtonLabel = !dlDiscovery.strategy.isEmpty()
                ? dlDiscovery.strategy : "TAP_COORDINATES";
            diag.clickedResourceId = "";
            diag.clickCoordinates = "(" + Math.round(dlDiscovery.tapX) + ", " + Math.round(dlDiscovery.tapY) + ")";
            return;
        }
        UiElementInfo btn = dlDiscovery.downloadButton;
        if (btn == null) {
            return;
        }
        String label = UiCheckHelper.selectorDescription(btn);
        if (label.isEmpty()) {
            label = dlDiscovery.strategy;
        }
        diag.clickedButtonLabel = label;
        diag.clickedResourceId = btn.viewId != null ? btn.viewId : "";
        if (MetaAiViewerControls.hasBounds(btn)) {
            int cx = (btn.left + btn.right) / 2;
            int cy = (btn.top + btn.bottom) / 2;
            diag.clickCoordinates = "(" + cx + ", " + cy + ")";
        } else {
            diag.clickCoordinates = "";
        }
    }

    private static PendingDownloadCheckpoint readPendingDownloadCheckpoint(JSONObject artifacts, int index) {
        if (artifacts == null) return null;
        JSONObject saved = artifacts.optJSONObject("metaAiPendingDownload");
        if (saved == null) return null;
        int savedIndex = saved.optInt("sceneIndex", -1);
        int savedSceneNum = saved.optInt("sceneNumber", -1);
        if (savedIndex != index && savedSceneNum != index + 1) return null;
        MediaBaseline baseline = null;
        if (saved.has("baseline")) {
            MediaBaseline fromObj = MediaBaseline.fromJson(saved.optJSONObject("baseline"));
            if (fromObj != null && fromObj.timestampMs > 0L) {
                baseline = fromObj;
            }
        }
        if (baseline == null) {
            long timestamp = saved.optLong("timestampMs", 0L);
            JSONArray entries = saved.optJSONArray("existingIds");
            if (timestamp <= 0L || entries == null) return null;
            java.util.Set<Long> ids = new java.util.HashSet<>();
            for (int i = 0; i < entries.length(); i++) {
                long id = entries.optLong(i, -1L);
                if (id > 0L) ids.add(id);
            }
            baseline = new MediaBaseline(timestamp, ids, saved.optBoolean("snapshotComplete", false));
        }
        long createdAtMs = saved.optLong("createdAtMs", baseline.timestampMs);
        long ageMs = createdAtMs > 0L ? Math.max(0L, System.currentTimeMillis() - createdAtMs) : 0L;
        return new PendingDownloadCheckpoint(baseline, createdAtMs, ageMs);
    }

    private StepOutcome finishDownloadedImage(
        String projectId,
        List<String> prompts,
        int nextPromptIndex,
        MediaBaseline baseline,
        DiagnosticsListener diagnosticsListener,
        LiveDiagnostics diag,
        int previousVerifiedCount,
        long scanTimeoutMs
    ) {
        final int currentSceneNumber = nextPromptIndex + 1;
        emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
            "WAITING_MEDIASTORE_FILE", "READY", "MEDIASTORE_POLLING", previousVerifiedCount,
            "", "Detect newly downloaded image");
        List<DiscoveredImage> rawDiscovered = mediaScanner.findNewImagesSince(baseline, scanTimeoutMs);
        MediaStoreImageScanner.FilterOutcome filterOutcome =
            MediaStoreImageScanner.filterNewMediaEntriesWithSummary(rawDiscovered, baseline, "Images,Downloads,Files");
        MediaStoreImageScanner.MediaScanSummary scannerSummary = mediaScanner.getLastScanSummary();
        // If MediaStore reported active IS_PENDING=1 writes, give indexing one extra bounded pass
        // against the same baseline instead of failing prematurely.
        if (filterOutcome.accepted.isEmpty()
            && pollIntervalMs > 0L
            && ((scannerSummary != null && scannerSummary.hasPendingWrites())
                || filterOutcome.summary.hasPendingWrites())) {
            emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                "WAITING_PENDING_MEDIASTORE_WRITE", "READY", "MEDIASTORE_PENDING_FLUSH",
                previousVerifiedCount, "", "Wait for MediaStore IS_PENDING=0");
            long extraWaitMs = Math.min(Math.max(scanTimeoutMs, 2500L), 10000L);
            rawDiscovered = mediaScanner.findNewImagesSince(baseline, extraWaitMs);
            filterOutcome = MediaStoreImageScanner.filterNewMediaEntriesWithSummary(
                rawDiscovered, baseline, "Images,Downloads,Files");
            scannerSummary = mediaScanner.getLastScanSummary();
        }
        List<DiscoveredImage> newImages = new ArrayList<>(filterOutcome.accepted);
        diag.mediaStoreQuerySummary = scannerSummary != null
            ? scannerSummary.toSummaryString()
            : filterOutcome.summary.toSummaryString();
        diag.downloadCandidateCount = newImages.size();
        diag.uniqueSha256Count = 0;
        diag.duplicateCandidateCount = 0;
        diag.candidateRejectionReasons = "";
        diag.selectedCandidateEvidence = "";
        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser("Image save की प्रतीक्षा रुकी। Download checkpoint सुरक्षित है।",
                "TASK_INTERRUPTED", "Resume करने पर उसी डाउनलोड की फाइल दोबारा खोजी जाएगी।");
        }

        // Resolve candidates with SHA-256 deduplication, prior-scene/thumbnail/screenshot/incomplete/
        // unrelated rejection, and strict provenance checks (never picking solely by newest timestamp).
        CandidateResolution resolution = resolveUniqueDownloadCandidate(
            projectId, nextPromptIndex, newImages, baseline, diag.resolvedTargetPackage, diag);
        try {
            if (resolution.ambiguous) {
                final String rejSummary = diag.candidateRejectionReasons;
                final String summarySnapshot = diag.mediaStoreQuerySummary;
                projectRepository.updateWorkflowArtifacts(projectId, current -> {
                    JSONObject cp = current.optJSONObject("metaAiPendingDownload");
                    if (cp != null && cp.optInt("sceneIndex", -1) == nextPromptIndex) {
                        cp.put("lastScanSummary", summarySnapshot);
                        cp.put("lastScanAtMs", System.currentTimeMillis());
                        cp.put("candidateRejectionReasons", rejSummary);
                    }
                });
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                    "AMBIGUOUS_CANDIDATES_FOUND", "READY", "AMBIGUOUS_DOWNLOAD", previousVerifiedCount,
                    "META_AI_AMBIGUOUS_DOWNLOAD", "Auto-recover with fresh baseline or Import Images");
                return StepOutcome.waitingUser(
                    "एक Scene के डाउनलोड के बाद " + diag.uniqueSha256Count
                        + " अलग-अलग images मिलीं (raw=" + diag.downloadCandidateCount
                        + ", duplicateRemoved=" + diag.duplicateCandidateCount
                        + (rejSummary.isEmpty() ? "" : ", rejected=[" + rejSummary + "]")
                        + ")। गलत Scene assignment से बचने के लिए import रोका गया।",
                    "META_AI_AMBIGUOUS_DOWNLOAD",
                    "JARVIS fresh baseline के साथ सुरक्षित recovery करेगा; या Import Images से सही image चुनें।"
                );
            }

            if (resolution.selected == null) {
                final String summarySnapshot = diag.mediaStoreQuerySummary;
                final String rejSummary = diag.candidateRejectionReasons;
                projectRepository.updateWorkflowArtifacts(projectId, current -> {
                    JSONObject cp = current.optJSONObject("metaAiPendingDownload");
                    if (cp != null && cp.optInt("sceneIndex", -1) == nextPromptIndex) {
                        cp.put("lastScanSummary", summarySnapshot);
                        cp.put("lastScanAtMs", System.currentTimeMillis());
                        if (!rejSummary.isEmpty()) {
                            cp.put("candidateRejectionReasons", rejSummary);
                        }
                    }
                });
                PermissionStatus latestPerm = permissionController.checkStatus();
                if (latestPerm == PermissionStatus.PARTIAL_USER_SELECTED) {
                    emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                        "WAITING_MEDIASTORE_FILE", "IMAGE_READY", "PARTIAL_PERMISSION", previousVerifiedCount,
                        "MEDIA_PERMISSION_PARTIAL_OR_NOT_FOUND", "Grant full Photos permission");
                    return StepOutcome.waitingUser(
                        "Android 14+ में केवल सीमित 'Selected Photos' अनुमति होने से नई डाउनलोड image MediaStore में नहीं दिखी।",
                        "MEDIA_PERMISSION_PARTIAL_OR_NOT_FOUND",
                        "App Settings में Photos अनुमति 'Allow all' करें या '🖼 Import Images' से डाउनलोड हुई image चुनें।"
                    );
                }
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_DOWNLOAD_IN_PROGRESS,
                    "WAITING_MEDIASTORE_FILE", "IMAGE_READY", "MEDIASTORE_NOT_FOUND", previousVerifiedCount,
                    "MEDIASTORE_NEW_IMAGE_NOT_FOUND", "Resume to rescan or Import Images");
                return StepOutcome.waitingUser(
                    "Download क्लिक (" + baseline.toDiagnosticString() + ") के बाद MediaStore में कोई नई image नहीं मिली ("
                        + summarySnapshot
                        + (rejSummary.isEmpty() ? "" : ", rejected=[" + rejSummary + "]")
                        + ")। पुरानी या गलत images import नहीं की गईं। Download checkpoint सुरक्षित है।",
                    "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
                    "Resume उसी डाउनलोड की फाइल फिर खोजेगा; Gallery या Downloads में मौजूद सही image को '🖼 Import Images' से भी चुन सकते हैं।"
                );
            }

            CandidateBundle winner = resolution.selected;
            DiscoveredImage img = winner.row;
            String name = !img.displayName.trim().isEmpty()
                ? img.displayName.trim()
                : ("meta_ai_" + baseline.timestampSeconds + "_1.png");
            ImageArtifactImporter.StreamSupplier supplier = winner.probe != null
                && winner.probe.cachedTempFile != null
                ? winner.probe.openCachedStreamSupplier()
                : img.streamSupplier;
            List<ImageImportCandidate> candidates = Collections.singletonList(new ImageImportCandidate(
                img.uri,
                name,
                ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                img.mediaStoreId,
                img.dateAddedSec,
                supplier,
                img.updatedExistingRow,
                img.volumeName
            ));

            emitEvent(diagnosticsListener, diag, EVENT_IMAGE_DOWNLOADED, currentSceneNumber,
                CHECKPOINT_IMAGE_DOWNLOADED, "IMAGE_READY", "DOWNLOADED", previousVerifiedCount,
                "", "Verify downloaded image SHA-256");
            ImportBatchResult importResult = imageImporter.importAndVerifyImages(projectId, candidates);
            JSONObject freshArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
            ImageVerificationSummary verifiedSummary = verifyPersistedImages(projectRepository, artifactVerifier, projectId, freshArtifacts);

            if (importResult.updated && importResult.importedCount > 0
                && verifiedSummary.verifiedCount == nextPromptIndex+1 && verifiedSummary.allValid) {
                final int verifiedPromptIndex = nextPromptIndex;
                final int completedPromptCount = verifiedPromptIndex + 1;
                boolean cursorSaved = projectRepository.updateWorkflowArtifacts(projectId, current -> {
                    current.put("metaAiNextPromptIndex", completedPromptCount);
                    current.put("metaAiPromptCount", prompts.size());
                    current.put("metaAiLastVerifiedPromptIndex", verifiedPromptIndex);
                    current.remove("metaAiPendingPromptIndex");
                    current.remove("metaAiPendingPromptText");
                    current.remove("metaAiSendAttempt");
                    current.remove("metaAiPendingDownload");
                    clearAmbiguityRecoveryCountersLocked(current);
                    upsertSceneCheckpointLocked(current, completedPromptCount, CHECKPOINT_IMAGE_VERIFIED);
                });
                if (!cursorSaved) {
                    return StepOutcome.waitingUser(
                        "Image verify हुई, लेकिन अगले prompt का progress सुरक्षित नहीं हो पाया।",
                        "META_AI_PROGRESS_SAVE_FAILED",
                        "JARVIS में workflow फिर से खोलकर Confirm Step दबाएँ; duplicate image import SHA-256 से रोकी जाएगी।"
                    );
                }
                if (diag.ambiguityRecoveryStatus != null && !diag.ambiguityRecoveryStatus.isEmpty()) {
                    diag.ambiguityRecoveryStatus = "RESOLVED_VERIFIED(" + diag.ambiguityRecoveryStatus + ")";
                }
                emitEvent(diagnosticsListener, diag, EVENT_IMAGE_VERIFIED, completedPromptCount,
                    CHECKPOINT_IMAGE_VERIFIED, "VERIFIED", "VERIFIED", verifiedSummary.verifiedCount,
                    "", completedPromptCount >= prompts.size() ? "Continue to Google Flow" : ("Continue to Scene " + (completedPromptCount + 1)));
                if (completedPromptCount >= prompts.size()
                    && verifiedSummary.verifiedCount >= prompts.size()) {
                    emitDiag(diagnosticsListener, diag, completedPromptCount, CHECKPOINT_IMAGE_VERIFIED,
                        "ALL_IMAGES_VERIFIED", "COMPLETED", "VERIFIED", verifiedSummary.verifiedCount,
                        "", "Continue to Google Flow");
                    return StepOutcome.completed(
                        "All " + prompts.size() + " Meta AI prompts completed; "
                            + verifiedSummary.verifiedCount + " images saved and SHA-256 verified."
                    );
                }
                emitEvent(diagnosticsListener, diag, EVENT_NEXT_SCENE_STARTED, completedPromptCount + 1,
                    CHECKPOINT_PROMPT_PENDING, "IDLE", "IDLE", verifiedSummary.verifiedCount,
                    "", "Start Scene " + (completedPromptCount + 1));
                return StepOutcome.continueStep(
                    "Image " + completedPromptCount + "/" + prompts.size()
                        + " JARVIS में सेव और SHA-256 verified हुई। अगली image अपने-आप generate होगी।"
                );
            }

            if (verifiedSummary.verifiedCount > 0 && verifiedSummary.allValid
                && importResult.skippedDuplicateCount > 0) {
                final int recoveredPromptCount = Math.min(
                    prompts.size(),
                    Math.max(nextPromptIndex, verifiedSummary.verifiedCount)
                );
                boolean recovered = projectRepository.updateWorkflowArtifacts(projectId, current -> {
                    current.put("metaAiNextPromptIndex", recoveredPromptCount);
                    current.put("metaAiPromptCount", prompts.size());
                    if (recoveredPromptCount > current.optInt("metaAiPendingPromptIndex", -1)) {
                        current.remove("metaAiPendingPromptIndex");
                        current.remove("metaAiPendingPromptText");
                        current.remove("metaAiSendAttempt");
                        current.remove("metaAiPendingDownload");
                        clearAmbiguityRecoveryCountersLocked(current);
                    }
                });
                if (recovered && recoveredPromptCount >= prompts.size()) {
                    return StepOutcome.completed(
                        "All " + prompts.size() + " Meta AI prompts completed; "
                            + verifiedSummary.verifiedCount + " images saved and SHA-256 verified."
                    );
                }
                if (recovered) {
                    return StepOutcome.waitingUser(
                        "पहले से सेव image verify हुई। अगला prompt " + (recoveredPromptCount + 1)
                            + "/" + prompts.size() + " बाकी है।",
                        "META_AI_NEXT_PROMPT_READY",
                        "Meta AI में prompt composer पर लौटें और JARVIS में Confirm Step दबाएँ।"
                    );
                }
            }

            String failMsg = !importResult.failureNotes.isEmpty()
                ? importResult.failureNotes
                : (!verifiedSummary.failureDetail.isEmpty()
                    ? verifiedSummary.failureDetail
                    : "Copied image verification failed.");
            return StepOutcome.waitingUser(
                "नई Meta AI image का decode/size/SHA-256 सत्यापन विफल रहा: " + failMsg,
                "IMAGE_ARTIFACT_VERIFICATION_FAILED",
                "Meta AI में valid image दोबारा डाउनलोड करें या '🖼 Import Images' से चुनें।"
            );
        } finally {
            resolution.cleanupAll();
        }
    }

    private CandidateResolution resolveUniqueDownloadCandidate(
        String projectId,
        int sceneIndex,
        List<DiscoveredImage> candidates,
        MediaBaseline baseline,
        String expectedMetaPackage,
        LiveDiagnostics diag
    ) {
        List<CandidateProbe> allProbes = new ArrayList<>();
        Map<String, Integer> rejections = new LinkedHashMap<>();
        if (candidates == null || candidates.isEmpty()) {
            return new CandidateResolution(null, false, allProbes);
        }

        JSONObject existingArt = projectRepository.loadWorkflowArtifacts(projectId);
        Set<Long> importedIds = collectImportedMediaStoreIds(existingArt);
        Set<String> importedShas = imageImporter.collectValidExistingSha256s(projectId, existingArt);
        Map<String, CandidateBundle> bySha = new LinkedHashMap<>();
        int duplicatesCollapsed = 0;

        for (int i = 0; i < candidates.size(); i++) {
            DiscoveredImage row = candidates.get(i);
            if (row == null) {
                incrementReason(rejections, "NULL_ROW");
                continue;
            }
            if (!row.updatedExistingRow && row.mediaStoreId > 0L && importedIds.contains(row.mediaStoreId)) {
                incrementReason(rejections, "PRIOR_SCENE_ID");
                continue;
            }
            if (row.isPending) {
                incrementReason(rejections, "IS_PENDING");
                continue;
            }
            if (row.sizeBytes <= 0L) {
                incrementReason(rejections, "EMPTY_SIZE");
                continue;
            }
            String entryReject = MediaStoreImageScanner.rejectionReasonForEntry(row);
            if (!entryReject.isEmpty()) {
                incrementReason(rejections, entryReject);
                continue;
            }
            if (MediaStoreImageScanner.isClearlyUnrelatedMedia(row, expectedMetaPackage)) {
                incrementReason(rejections, "UNRELATED_MEDIA_SOURCE");
                continue;
            }
            if (row.uri == null && row.streamSupplier == null) {
                incrementReason(rejections, "UNREADABLE_URI");
                continue;
            }

            String probeName = !row.displayName.trim().isEmpty()
                ? row.displayName.trim()
                : ("meta_ai_" + (sceneIndex + 1) + "_" + (i + 1) + ".png");
            ImageImportCandidate probeCandidate = new ImageImportCandidate(
                row.uri,
                probeName,
                ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                row.mediaStoreId,
                row.dateAddedSec,
                row.streamSupplier,
                row.updatedExistingRow,
                row.volumeName
            );
            CandidateProbe probe = imageImporter.probeCandidate(projectId, probeCandidate, i);
            if (!probe.verified || probe.sha256.isEmpty()) {
                probe.cleanup();
                incrementReason(rejections, "INCOMPLETE_OR_CORRUPT");
                continue;
            }
            if (probe.width > 0 && probe.height > 0 && Math.max(probe.width, probe.height) < 256) {
                probe.cleanup();
                incrementReason(rejections, "THUMBNAIL_DIM");
                continue;
            }
            if (importedShas.contains(probe.sha256)) {
                probe.cleanup();
                incrementReason(rejections, "PRIOR_SCENE_SHA256");
                continue;
            }

            allProbes.add(probe);
            CandidateBundle existing = bySha.get(probe.sha256);
            if (existing != null) {
                duplicatesCollapsed++;
                existing.copyCount++;
                if (provenanceScore(row, baseline, expectedMetaPackage)
                    > provenanceScore(existing.row, baseline, expectedMetaPackage)) {
                    existing.row = row;
                    existing.probe = probe;
                }
            } else {
                bySha.put(probe.sha256, new CandidateBundle(row, probe, 1));
            }
        }

        diag.downloadCandidateCount = candidates.size();
        diag.uniqueSha256Count = bySha.size();
        diag.duplicateCandidateCount = duplicatesCollapsed;
        diag.candidateRejectionReasons = formatRejectionMap(rejections);

        if (bySha.isEmpty()) {
            return new CandidateResolution(null, false, allProbes);
        }

        if (bySha.size() == 1) {
            CandidateBundle only = bySha.values().iterator().next();
            String matchReason = only.copyCount > 1 ? "IDENTICAL_SHA256_COLLAPSED" : "UNIQUE_VERIFIED_CANDIDATE";
            diag.selectedCandidateEvidence = formatSelectedEvidence(only, matchReason, baseline);
            return new CandidateResolution(only, false, allProbes);
        }

        // Multiple distinct SHA-256 images remain: apply strict positive provenance ONLY.
        // Never pick solely by newest timestamp.
        List<CandidateBundle> allUnique = new ArrayList<>(bySha.values());

        List<CandidateBundle> ownerMatches = new ArrayList<>();
        List<CandidateBundle> folderMatches = new ArrayList<>();
        List<CandidateBundle> genProofMatches = new ArrayList<>();
        for (CandidateBundle bundle : allUnique) {
            if (MediaStoreImageScanner.isMetaAiOwnerPackageMatch(bundle.row, expectedMetaPackage)) {
                ownerMatches.add(bundle);
            }
            if (MediaStoreImageScanner.isMetaAiFolderOrNameMatch(bundle.row)) {
                folderMatches.add(bundle);
            }
            long bGen = baseline.generationForVolume(bundle.row.volumeName);
            if (bGen > 0L && (bundle.row.generationAdded > bGen || bundle.row.generationModified > bGen)) {
                genProofMatches.add(bundle);
            }
        }

        if (ownerMatches.size() == 1) {
            CandidateBundle winner = ownerMatches.get(0);
            incrementReasonCount(rejections, "PROVENANCE_NON_META_OWNER", allUnique.size() - 1);
            diag.candidateRejectionReasons = formatRejectionMap(rejections);
            diag.selectedCandidateEvidence = formatSelectedEvidence(winner, "UNIQUE_OWNER_PACKAGE", baseline);
            return new CandidateResolution(winner, false, allProbes);
        }
        if (ownerMatches.isEmpty() && folderMatches.size() == 1) {
            CandidateBundle winner = folderMatches.get(0);
            incrementReasonCount(rejections, "PROVENANCE_OTHER_FOLDER", allUnique.size() - 1);
            diag.candidateRejectionReasons = formatRejectionMap(rejections);
            diag.selectedCandidateEvidence = formatSelectedEvidence(winner, "UNIQUE_META_AI_FOLDER_OR_NAME", baseline);
            return new CandidateResolution(winner, false, allProbes);
        }
        if (ownerMatches.isEmpty() && folderMatches.isEmpty() && genProofMatches.size() == 1) {
            CandidateBundle winner = genProofMatches.get(0);
            incrementReasonCount(rejections, "NO_GENERATION_PROOF", allUnique.size() - 1);
            diag.candidateRejectionReasons = formatRejectionMap(rejections);
            diag.selectedCandidateEvidence = formatSelectedEvidence(winner, "UNIQUE_GENERATION_PROOF", baseline);
            return new CandidateResolution(winner, false, allProbes);
        }

        incrementReasonCount(rejections, "AMBIGUOUS_UNIQUE_SHA_TIE", allUnique.size());
        diag.candidateRejectionReasons = formatRejectionMap(rejections);
        return new CandidateResolution(null, true, allProbes);
    }

    private static int provenanceScore(DiscoveredImage row, MediaBaseline baseline, String expectedMetaPkg) {
        int score = 0;
        if (MediaStoreImageScanner.isMetaAiOwnerPackageMatch(row, expectedMetaPkg)) score += 100;
        if (MediaStoreImageScanner.isMetaAiFolderOrNameMatch(row)) score += 40;
        long bGen = baseline != null ? baseline.generationForVolume(row.volumeName) : 0L;
        if (bGen > 0L && row.generationAdded > bGen) score += 20;
        if (bGen > 0L && row.generationModified > bGen) score += 10;
        if (row.updatedExistingRow) score += 5;
        if (!row.ownerPackage.isEmpty()) score += 2;
        if (row.uri != null) score += 1;
        return score;
    }

    private static void incrementReason(Map<String, Integer> map, String reason) {
        incrementReasonCount(map, reason, 1);
    }

    private static void incrementReasonCount(Map<String, Integer> map, String reason, int delta) {
        if (reason == null || reason.isEmpty() || delta <= 0) {
            return;
        }
        Integer prev = map.get(reason);
        map.put(reason, (prev != null ? prev : 0) + delta);
    }

    private static String formatRejectionMap(Map<String, Integer> map) {
        if (map == null || map.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(e.getKey()).append("=").append(e.getValue());
        }
        return sb.toString();
    }

    private static String formatSelectedEvidence(CandidateBundle bundle, String matchReason, MediaBaseline baseline) {
        DiscoveredImage r = bundle.row;
        CandidateProbe p = bundle.probe;
        String shaShort = p.sha256.length() > 12 ? p.sha256.substring(0, 12) : p.sha256;
        StringBuilder sb = new StringBuilder();
        sb.append(matchReason)
            .append(" | id=").append(r.mediaStoreId)
            .append(" vol=").append(r.volumeName)
            .append(" copies=").append(bundle.copyCount)
            .append(" sha=").append(shaShort)
            .append(" dim=").append(p.width).append("x").append(p.height)
            .append(" sz=").append(p.sizeBytes);
        if (r.generationAdded > 0L || r.generationModified > 0L) {
            sb.append(" gen=").append(r.generationAdded).append("/").append(r.generationModified)
                .append("(base=").append(baseline != null ? baseline.generationForVolume(r.volumeName) : 0L).append(")");
        }
        if (!r.ownerPackage.isEmpty()) {
            sb.append(" pkg=").append(r.ownerPackage);
        }
        if (!r.relativePath.isEmpty()) {
            sb.append(" rel=").append(r.relativePath);
        }
        if (r.uri != null) {
            sb.append(" uri=").append(r.uri);
        }
        if (!r.displayName.isEmpty()) {
            sb.append(" name=").append(r.displayName);
        }
        return sb.toString();
    }

    private static final class CandidateBundle {
        DiscoveredImage row;
        CandidateProbe probe;
        int copyCount;

        CandidateBundle(DiscoveredImage row, CandidateProbe probe, int copyCount) {
            this.row = row;
            this.probe = probe;
            this.copyCount = copyCount;
        }
    }

    private static final class CandidateResolution {
        final CandidateBundle selected;
        final boolean ambiguous;
        private final List<CandidateProbe> allProbes;

        CandidateResolution(CandidateBundle selected, boolean ambiguous, List<CandidateProbe> allProbes) {
            this.selected = selected;
            this.ambiguous = ambiguous;
            this.allProbes = allProbes;
        }

        void cleanupAll() {
            if (allProbes == null) {
                return;
            }
            for (CandidateProbe probe : allProbes) {
                if (probe != null) {
                    probe.cleanup();
                }
            }
        }
    }

    private static java.util.Set<Long> collectImportedMediaStoreIds(JSONObject artifacts) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        if (artifacts == null) return ids;
        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null) return ids;
        for (int i = 0; i < images.length(); i++) {
            JSONObject item = images.optJSONObject(i);
            if (item == null) continue;
            long id = item.optLong("mediaStoreId", -1L);
            if (id > 0L) ids.add(id);
        }
        return ids;
    }

    private static boolean hasVisiblePromptBubble(List<UiElementInfo> elements, String expectedPrompt) {
        if (elements == null || expectedPrompt == null) {
            return false;
        }
        String normExpected = expectedPrompt.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        if (normExpected.length() < 18) {
            return false;
        }
        String probe = normExpected.length() > 42 ? normExpected.substring(0, 42) : normExpected;
        for (UiElementInfo el : elements) {
            if (el == null || el.editable) {
                continue;
            }
            String bubble = el.text.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
            if (bubble.length() >= 18 && (bubble.contains(probe) || normExpected.startsWith(bubble))) {
                return true;
            }
        }
        return false;
    }

    private ActionOutcome clickResolvedSendButton(UiElementInfo submitBtn) {
        if (!submitBtn.viewId.isEmpty() || !submitBtn.contentDesc.isEmpty()
            || !submitBtn.text.isEmpty()) {
            return driver.click(
                submitBtn.viewId,
                submitBtn.contentDesc,
                submitBtn.text,
                "meta_ai"
            );
        }
        return driver.tapAt(
            (submitBtn.left + submitBtn.right) / 2.0f,
            (submitBtn.top + submitBtn.bottom) / 2.0f,
            "meta_ai"
        );
    }

    private boolean verifyPromptSentAfterClick(String expectedPrompt, List<String> prompts, int index,
                                               boolean nativeRecovery, long pollIntervalMs) {
        return verifyPromptSentAfterClick(expectedPrompt,prompts,index,nativeRecovery,pollIntervalMs,true);
    }

    private boolean verifyPromptSentAfterClick(String expectedPrompt, List<String> prompts, int index,
                                               boolean nativeRecovery, long pollIntervalMs, boolean allowHistorySearch) {
        int maxPolls = pollIntervalMs <= 0L ? 2 : (nativeRecovery ? 16 : 5);
        boolean triedExpand = !allowHistorySearch;
        boolean triedSeek = !allowHistorySearch;
        int missingPolls=0;
        final long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20L);
        for (int i = 0; i < maxPolls && (!nativeRecovery || System.nanoTime()<deadline); i++) {
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.max(200L, Math.min(450L, pollIntervalMs)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            ActionOutcome post = driver.inspectScreen("meta_ai");
            if (!post.ok) {
                if (nativeRecovery && (!MetaAiForegroundRecovery.isTransientMissingWindow(post) || ++missingPolls>=3)) return false;
                continue;
            }
            missingPolls=0;
            if (nativeRecovery) {
                if (!"com.facebook.stella".equals(post.targetPackage)) return false;
                if (safeNativeScreen(post)) {
                    if (nativeSubmissionEvidence(post.elements,prompts,index)) return true;
                    // While the real unchanged draft remains, don't expand old bubbles or scroll.
                    // Wait for the current Send operation to settle instead.
                    if (MetaAiViewerControls.verifiedComposerDraft(post.elements,expectedPrompt,true)!=null) continue;
                    if (!triedExpand || !triedSeek) {
                        NativeTurnRecovery recovered = recoverNativeTurn(post, prompts, index, !triedExpand, false, !triedSeek);
                        triedExpand = true;
                        triedSeek = true;
                        if (safeNativeScreen(recovered.screen) && recovered.confirmed) return true;
                        if (!safeNativeScreen(recovered.screen)
                            && !MetaAiForegroundRecovery.isTransientMissingWindow(recovered.screen)) return false;
                    }
                }
                continue;
            }
            if (UiCheckHelper.hasPromptLeftComposerOrSubmitted(post.elements, expectedPrompt)) {
                return true;
            }
            if (pollIntervalMs <= 0L && !UiCheckHelper.isComposerShowingPrompt(post.elements, expectedPrompt)) {
                return true;
            }
        }
        return false;
    }

    static boolean nativeSubmissionEvidence(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if (MetaAiViewerControls.currentSceneCard(nodes, prompts, index) != null
            || MetaAiViewerControls.exactCurrentPromptAnchor(nodes, prompts, index) != null) return true;
        UiElementInfo exactEarlier = MetaAiViewerControls.exactCurrentTurnAnchor(nodes, prompts, index);
        if (exactEarlier != null && exactEarlier.metaAiMessageReadback != null
            && exactEarlier.metaAiMessageReadback.matchesExact(prompts.get(index))) return true;
        UiElementInfo anchor = MetaAiViewerControls.uniquePromptAnchor(nodes, prompts, index, Integer.MAX_VALUE);
        UiElementInfo composer = MetaAiViewerControls.chatComposer(nodes);
        if (anchor == null || composer == null) return false;
        if (composer.metaAiComposerHasText) return false;
        String draft = composer.text.trim();
        // A uniquely matched sent bubble is independent of stale editable nodes. Do not
        // regard a current full draft as submitted unless its generated card is also visible.
        return draft.isEmpty() || draft.equalsIgnoreCase(composer.hintText.trim())
            || draft.equalsIgnoreCase("Reply...") || draft.equalsIgnoreCase("Reply…")
            || draft.equalsIgnoreCase("Reply") || draft.equalsIgnoreCase("Ask Meta AI");
    }


    private static final class CheckpointAudit {
        final JSONObject sendAttempt;
        final boolean pendingMatchesCurrent;
        final boolean unresolvedSendMatchesCurrent;
        final boolean staleSendAttemptForEarlierScene;
        final boolean staleSendAttemptMismatch;
        final boolean stalePendingForEarlierScene;
        final boolean stalePendingMismatch;
        final boolean contradictoryAttemptAndPending;
        final String effectiveCheckpoint;
        final String summary;

        CheckpointAudit(
            JSONObject sendAttempt,
            boolean pendingMatchesCurrent,
            boolean unresolvedSendMatchesCurrent,
            boolean staleSendAttemptForEarlierScene,
            boolean staleSendAttemptMismatch,
            boolean stalePendingForEarlierScene,
            boolean stalePendingMismatch,
            boolean contradictoryAttemptAndPending,
            String effectiveCheckpoint,
            String summary
        ) {
            this.sendAttempt = sendAttempt;
            this.pendingMatchesCurrent = pendingMatchesCurrent;
            this.unresolvedSendMatchesCurrent = unresolvedSendMatchesCurrent;
            this.staleSendAttemptForEarlierScene = staleSendAttemptForEarlierScene;
            this.staleSendAttemptMismatch = staleSendAttemptMismatch;
            this.stalePendingForEarlierScene = stalePendingForEarlierScene;
            this.stalePendingMismatch = stalePendingMismatch;
            this.contradictoryAttemptAndPending = contradictoryAttemptAndPending;
            this.effectiveCheckpoint = effectiveCheckpoint;
            this.summary = summary;
        }

        boolean hasStaleOrContradictoryState() {
            return staleSendAttemptForEarlierScene
                || staleSendAttemptMismatch
                || stalePendingForEarlierScene
                || stalePendingMismatch
                || contradictoryAttemptAndPending;
        }

        boolean canSafelyAutoCleanStale() {
            return staleSendAttemptForEarlierScene
                || stalePendingForEarlierScene
                || contradictoryAttemptAndPending;
        }
    }

    private static String normalizePromptForMatch(String value) {
        return value == null ? "" : value
            .replace('\u00a0', ' ')
            .replace('\u202f', ' ')
            .trim()
            .replaceAll("\\s+", " ");
    }

    private static String readAttemptPrompt(JSONObject attempt) {
        if (attempt == null) return "";
        String p = attempt.optString("prompt", "");
        if (p.isEmpty()) p = attempt.optString("promptText", "");
        return p;
    }

    private static String readPersistedSceneCheckpoint(JSONObject artifacts, int sceneNumber) {
        if (artifacts == null || sceneNumber <= 0) return "";
        JSONArray scenes = artifacts.optJSONArray("metaAiScenes");
        if (scenes == null) return "";
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject s = scenes.optJSONObject(i);
            if (s != null && s.optInt("sceneNumber", -1) == sceneNumber) {
                return s.optString("checkpoint", "");
            }
        }
        return "";
    }

    private static CheckpointAudit auditPersistedCheckpoints(
        JSONObject artifacts,
        int nextPromptIndex,
        String currentPrompt,
        boolean nativeRecovery
    ) {
        String normCurrent = normalizePromptForMatch(currentPrompt);
        int pendingIndex = artifacts.optInt("metaAiPendingPromptIndex", -1);
        String pendingText = artifacts.optString("metaAiPendingPromptText", "");
        boolean pendingMatches = pendingIndex == nextPromptIndex
            && !normCurrent.isEmpty()
            && normCurrent.equals(normalizePromptForMatch(pendingText));
        boolean stalePendingEarlier = pendingIndex >= 0 && pendingIndex < nextPromptIndex;
        boolean stalePendingMismatch = pendingIndex == nextPromptIndex && !pendingMatches;

        JSONObject attempt = artifacts.optJSONObject("metaAiSendAttempt");
        int attemptIndex = attempt != null ? attempt.optInt("sceneIndex", -1) : -1;
        String attemptPrompt = readAttemptPrompt(attempt);
        boolean attemptMatchesCurrent = attempt != null
            && attemptIndex == nextPromptIndex
            && !normCurrent.isEmpty()
            && normCurrent.equals(normalizePromptForMatch(attemptPrompt));
        boolean unresolvedSend = nativeRecovery && attemptMatchesCurrent && !pendingMatches;
        boolean staleAttemptEarlier = attempt != null && attemptIndex >= 0 && attemptIndex < nextPromptIndex;
        boolean staleAttemptMismatch = attempt != null && !staleAttemptEarlier && !attemptMatchesCurrent;
        boolean contradictory = attempt != null && pendingMatches && attemptIndex == nextPromptIndex;

        String sceneCp = readPersistedSceneCheckpoint(artifacts, nextPromptIndex + 1);
        String effective = pendingMatches ? CHECKPOINT_PROMPT_SUBMITTED
            : unresolvedSend ? CHECKPOINT_SEND_ATTEMPTED
            : (!sceneCp.isEmpty() ? sceneCp : CHECKPOINT_PROMPT_PENDING);

        String summary = "scene=" + (nextPromptIndex + 1)
            + " pendingIdx=" + pendingIndex + (pendingMatches ? "(MATCH)" : stalePendingEarlier ? "(STALE_OLD)" : stalePendingMismatch ? "(MISMATCH)" : "")
            + " attemptIdx=" + attemptIndex + (attempt == null ? "(NONE)" : attemptMatchesCurrent ? "(MATCH)" : staleAttemptEarlier ? "(STALE_OLD)" : "(MISMATCH)")
            + " dispatch=" + (attempt==null?"NONE":attempt.optString("dispatchState","LEGACY_UNCERTAIN"))
            + " retry=" + (attempt != null && attempt.optBoolean("visualRetryAttempted", false))
            + " sceneCp=" + (sceneCp.isEmpty() ? "NONE" : sceneCp);
        return new CheckpointAudit(
            attempt, pendingMatches, unresolvedSend,
            staleAttemptEarlier, staleAttemptMismatch,
            stalePendingEarlier, stalePendingMismatch,
            contradictory, effective, summary
        );
    }

    private static final class NativeTurnRecovery {
        final ActionOutcome screen;
        final boolean confirmed;
        final UiElementInfo card;
        final boolean toggleAttempted;
        boolean seekAttempted;
        String expansionResult = "NOT_NEEDED";
        String visualDetail = "";
        NativeTurnRecovery(ActionOutcome screen, boolean confirmed, UiElementInfo card, boolean toggleAttempted) {
            this.screen = screen;
            this.confirmed = confirmed;
            this.card = card;
            this.toggleAttempted = toggleAttempted;
        }
    }

    private static boolean safeNativeScreen(ActionOutcome screen) {
        return screen != null && screen.ok && "com.facebook.stella".equals(screen.targetPackage)
            && !UiCheckHelper.containsLoginOrCaptcha(screen.elements)
            && !MetaAiSourcePolicy.isQuotaExhausted(screen.elements)
            && UiCheckHelper.detectBlockingErrorText(screen.elements).isEmpty();
    }

    private ActionOutcome refreshNativeScreen() {
        if (pollIntervalMs > 0L) {
            try { Thread.sleep(Math.min(400L, Math.max(200L, pollIntervalMs))); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return ActionOutcome.error("TASK_INTERRUPTED", "Native recovery interrupted", "com.facebook.stella");
            }
        }
        return MetaAiForegroundRecovery.refresh(driver, pollIntervalMs);
    }

    /** Read the actual outgoing Meta AI turn, not the duplicate draft. Keyboard dismissal
     * and bubble expansion are non-submitting actions. A shared prefix by itself proves nothing. */
    private NativeTurnRecovery recoverNativeTurn(ActionOutcome screen, List<String> prompts,
                                                  int index, boolean allowToggle, boolean needCard, boolean allowSeek) {
        return recoverNativeTurn(screen, prompts, index, allowToggle, needCard, allowSeek,
            null, null, index + 1, 0, CHECKPOINT_SEND_ATTEMPTED);
    }

    private NativeTurnRecovery recoverNativeTurn(ActionOutcome screen, List<String> prompts,
                                                  int index, boolean allowToggle, boolean needCard, boolean allowSeek,
                                                  DiagnosticsListener diagnosticsListener, LiveDiagnostics diag,
                                                  int currentSceneNumber, int verifiedCount, String checkpoint) {
        // Resume frequently opens at the bottom of a completed response. The image and
        // Reply box are visible, but the outgoing prompt is above the viewport. Search
        // backwards a bounded distance only for a previously attempted/submitted scene.
        // Stop at the first visible known scene bubble, including a different scene.
        boolean sought = false;
        if (allowSeek && safeNativeScreen(screen) && !driver.isKeyboardVisible()
            && !UiCheckHelper.isGenerationStillInProgress(screen.elements)) {
            java.util.HashSet<String> visited = new java.util.HashSet<>();
            boolean preferForward=false;
            for (int i = 0; i < 8 && !Thread.currentThread().isInterrupted(); i++) {
                // Do not scroll past a fully verified outgoing turn during resume.
                // Its response may be outside the current viewport.
                if (MetaAiViewerControls.exactCurrentTurnAnchor(screen.elements, prompts, index) != null) {
                    emitEvent(diagnosticsListener, diag, EVENT_PROMPT_SCROLL_COMPLETED, currentSceneNumber,
                        checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                        "exact_current_turn_found=true; backward_search_stopped");
                    break;
                }
                UiElementInfo historyList = MetaAiViewerControls.findConversationHistoryList(screen.elements);
                UiElementInfo composer = MetaAiViewerControls.chatComposer(screen.elements);
                UiElementInfo latest = MetaAiViewerControls.latestScenePrompt(screen.elements,prompts);
                int knownIndex=MetaAiViewerControls.exactKnownSceneIndex(latest,prompts);
                // Earlier exact turn: seek forward. Newer exact turn: seek backward.
                // A shared prefix is only a candidate for expansion, never proof.
                boolean forward=historyList!=null && (knownIndex>=0?knownIndex<index:preferForward);
                preferForward=forward;
                boolean canSeek=MetaAiViewerControls.canSeekPreviousPrompt(screen.elements,prompts)
                    || (historyList!=null && composer!=null
                        && (latest==null || (knownIndex>=0 && knownIndex!=index)));
                if (!canSeek || composer==null || hasNonPlaceholderComposerText(composer)
                    || MetaAiViewerControls.isViewer(screen.elements)) break;
                String beforeSig = screenStructureSignature(screen.elements);
                if (!visited.add(beforeSig)) break;
                sought = true;
                String containerDesc = historyList != null
                    ? historyList.viewId + "[" + historyList.left + "," + historyList.top + "," + historyList.right + "," + historyList.bottom + "]"
                    : "default_viewport";
                emitEvent(diagnosticsListener, diag, EVENT_PROMPT_SCROLL_STARTED, currentSceneNumber,
                    checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                    "attempt=" + (i + 1) + " direction="+(forward?"FORWARD":"BACKWARD")+" container=" + containerDesc);
                ActionOutcome moved = forward
                    ? driver.scrollMetaAiContainerForward(historyList,composer)
                    : historyList != null
                        ? driver.scrollMetaAiContainerBackward(historyList, composer)
                        : driver.scrollMetaAiToPreviousMessage(composer);
                if (!moved.ok) {
                    emitEvent(diagnosticsListener, diag, EVENT_PROMPT_SCROLL_COMPLETED, currentSceneNumber,
                        checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                        "attempt=" + (i + 1) + " moved=false reason=" + moved.code
                            + " package=" + (moved.targetPackage.isEmpty()?"UNKNOWN":moved.targetPackage)
                            + " detail=" + moved.detail);
                    // Never use the preceding snapshot to expand or classify a message
                    // after an uncertain gesture. Reinspect; retry only a pre-dispatch
                    // missing-window error, with fresh viewport geometry.
                    if (MetaAiForegroundRecovery.isTransientMissingWindow(moved)) {
                        screen = refreshNativeScreen();
                        if (safeNativeScreen(screen) && !driver.isKeyboardVisible()) {
                            visited.remove(beforeSig);
                            emitEvent(diagnosticsListener, diag, "META_AI_WINDOW_REACQUIRED", currentSceneNumber,
                                checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                                "fresh native root; recompute scroll bounds");
                            continue;
                        }
                    } else {
                        screen = moved;
                    }
                    break;
                }
                screen = refreshNativeScreen();
                String afterSig = screenStructureSignature(screen.elements);
                boolean changed = !afterSig.equals(beforeSig);
                emitEvent(diagnosticsListener, diag, EVENT_PROMPT_SCROLL_COMPLETED, currentSceneNumber,
                    checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                    "attempt=" + (i + 1) + " moved=" + changed + " nodes=" + screen.elements.size());
                if (!changed || !safeNativeScreen(screen) || driver.isKeyboardVisible()) break;
            }
        }
        NativeTurnRecovery result = recoverVisibleNativeTurn(
            screen, prompts, index, allowToggle, needCard, allowSeek,
            diagnosticsListener, diag, currentSceneNumber, verifiedCount, checkpoint);
        result.seekAttempted |= sought;
        return result;
    }

    private static String screenStructureSignature(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return "0";
        StringBuilder sb = new StringBuilder(256);
        sb.append(elements.size()).append('|');
        for (UiElementInfo e : elements) {
            if (e == null) continue;
            sb.append(e.viewId).append(':')
                .append(e.left).append(',').append(e.top).append(',').append(e.right).append(',').append(e.bottom).append(':')
                .append(e.contentDesc).append(':')
                .append(e.text).append(':')
                .append(e.metaAiMessageReadback != null ? e.metaAiMessageReadback.viewportIdentity() : "")
                .append(';');
        }
        return Integer.toHexString(sb.toString().hashCode()) + ":" + sb.length();
    }

    /** The current turn is proven, but its response cannot fit above Reply yet.
     * A later outgoing turn is a hard boundary, not permission to scroll into it. */
    private static boolean needsNativeResponseReveal(List<UiElementInfo> nodes,List<String> prompts,UiElementInfo exact) {
        UiElementInfo history=MetaAiViewerControls.findConversationHistoryList(nodes);
        UiElementInfo reply=MetaAiViewerControls.chatComposer(nodes);
        if (!MetaAiViewerControls.hasBounds(exact) || exact.metaAiMessageReadback==null
            || !MetaAiViewerControls.hasBounds(history) || !MetaAiViewerControls.hasBounds(reply)
            || hasNonPlaceholderComposerText(reply)) return false;
        int viewportBottom=Math.min(history.bottom,reply.top);
        int responseBottom=MetaAiViewerControls.responseBottom(nodes,prompts,exact);
        int width=history.right-history.left;
        return width>=320 && responseBottom==viewportBottom
            && responseBottom-exact.bottom < width*0.66f;
    }

    private NativeTurnRecovery recoverVisibleNativeTurn(ActionOutcome screen, List<String> prompts,
                                                          int index, boolean allowToggle, boolean needCard) {
        return recoverVisibleNativeTurn(screen, prompts, index, allowToggle, needCard, true,
            null, null, index + 1, 0, CHECKPOINT_SEND_ATTEMPTED);
    }

    private NativeTurnRecovery recoverVisibleNativeTurn(ActionOutcome screen, List<String> prompts,
                                                          int index, boolean allowToggle, boolean needCard,
                                                           boolean allowCrossViewport,
                                                          DiagnosticsListener diagnosticsListener, LiveDiagnostics diag,
                                                          int currentSceneNumber, int verifiedCount, String checkpoint) {
        if (!safeNativeScreen(screen) || Thread.currentThread().isInterrupted()) {
            return new NativeTurnRecovery(screen, false, null, false);
        }
        if (driver.isKeyboardVisible()) {
            // No Back gesture is needed to submit an exact current draft or type into a clean empty composer.
            // Avoid dismiss/reopen cycles while the native Send arrow is already visible.
            UiElementInfo composer = MetaAiViewerControls.chatComposer(screen.elements);
            boolean cleanEmpty = !needCard && composer != null && !hasNonPlaceholderComposerText(composer)
                && MetaAiViewerControls.collapsedCurrentCandidate(screen.elements, prompts, index) == null;
            if (cleanEmpty || (!needCard && MetaAiViewerControls.verifiedComposerDraft(screen.elements,prompts.get(index),true)!=null)) {
                boolean confirmed=nativeSubmissionEvidence(screen.elements,prompts,index);
                NativeTurnRecovery r = new NativeTurnRecovery(screen,confirmed,null,false);
                r.expansionResult = "EXPAND_SKIPPED_KEYBOARD_OPEN";
                return r;
            }
            driver.dismissTargetKeyboard("meta_ai");
            screen = refreshNativeScreen();
            if (!safeNativeScreen(screen)) return new NativeTurnRecovery(screen,false,null,false);
            // Keyboard transitions can outlive a successful Back callback. Poll a
            // bounded number of times, without issuing repeated Back presses.
            for (int i=0;i<(pollIntervalMs<=0L?0:3) && driver.isKeyboardVisible();i++) {
                if (Thread.currentThread().isInterrupted()) return new NativeTurnRecovery(screen,false,null,false);
                screen=refreshNativeScreen();
                if (!safeNativeScreen(screen)) return new NativeTurnRecovery(screen,false,null,false);
            }
            if (driver.isKeyboardVisible()) {
                // Submission proof can be recovered without a gesture, but never
                // expand, scroll or open a card while the keyboard obstructs it.
                NativeTurnRecovery r = new NativeTurnRecovery(screen,nativeSubmissionEvidence(screen.elements,prompts,index),null,false);
                r.expansionResult = "EXPAND_SKIPPED_KEYBOARD_OPEN";
                return r;
            }
        }
        UiElementInfo card = MetaAiViewerControls.currentSceneCard(screen.elements, prompts, index);
        boolean confirmed = nativeSubmissionEvidence(screen.elements, prompts, index);
        if (card != null || (!needCard && confirmed) || MetaAiViewerControls.isViewer(screen.elements)) {
            return new NativeTurnRecovery(screen, confirmed, card, false);
        }
        if (!needCard && MetaAiViewerControls.verifiedComposerDraft(screen.elements,prompts.get(index),true)!=null)
            return new NativeTurnRecovery(screen,false,null,false);
        UiElementInfo exact = (needCard || confirmed)
            ? MetaAiViewerControls.exactCurrentTurnAnchor(screen.elements,prompts,index)
            : MetaAiViewerControls.exactCurrentPromptAnchor(screen.elements,prompts,index);
        UiElementInfo originalCollapsed = null;
        boolean toggled = false;
        String expansionOutcome = exact != null ? "ALREADY_EXPANDED_EXACT" : "NO_COLLAPSED_CANDIDATE";
        if (exact == null && allowToggle) {
            originalCollapsed = MetaAiViewerControls.collapsedCurrentCandidate(screen.elements, prompts, index);
            if (originalCollapsed != null && MetaAiViewerControls.isPromptAlreadyExpanded(screen.elements, originalCollapsed)) {
                expansionOutcome = "ALREADY_EXPANDED_UNVERIFIED";
                emitEvent(diagnosticsListener, diag, EVENT_PROMPT_ALREADY_EXPANDED, currentSceneNumber,
                    checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                    "Collapse prompt present; refusing to re-toggle");
                NativeTurnRecovery alreadyExpanded = new NativeTurnRecovery(screen, false, null, false);
                alreadyExpanded.expansionResult = expansionOutcome;
                return alreadyExpanded;
            }
            if (originalCollapsed != null) {
                emitEvent(diagnosticsListener, diag, EVENT_COLLAPSED_PROMPT_FOUND, currentSceneNumber,
                    checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "",
                    "bounds=" + originalCollapsed.left + "," + originalCollapsed.top + ","
                        + originalCollapsed.right + "," + originalCollapsed.bottom
                        + " len=" + MetaAiViewerControls.verifiedTextLength(originalCollapsed));
            }
            float[] point = MetaAiViewerControls.promptTogglePoint(screen.elements, originalCollapsed, true);
            if (originalCollapsed != null && point == null) {
                expansionOutcome = "EXPAND_NO_TOGGLE_POINT";
                emitEvent(diagnosticsListener, diag, EVENT_PROMPT_EXPANSION_RESULT, currentSceneNumber,
                    checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "", expansionOutcome);
            } else if (point != null) {
                toggled = true;
                expansionOutcome = "EXPAND_FAILED_STILL_COLLAPSED";
                for (int attempt=0; attempt<2 && point!=null; attempt++) {
                    driver.tapAt(point[0], point[1], "meta_ai");
                    for (int i=0; i<(pollIntervalMs<=0L?1:4); i++) {
                        screen = refreshNativeScreen();
                        if (!safeNativeScreen(screen) || driver.isKeyboardVisible()) {
                            NativeTurnRecovery aborted = new NativeTurnRecovery(screen,false,null,true);
                            aborted.expansionResult = "EXPAND_ABORTED_SCREEN_CHANGED";
                            emitEvent(diagnosticsListener, diag, EVENT_PROMPT_EXPANSION_RESULT, currentSceneNumber,
                                checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "", aborted.expansionResult);
                            return aborted;
                        }
                        exact = needCard?MetaAiViewerControls.exactCurrentTurnAnchor(screen.elements,prompts,index)
                            :MetaAiViewerControls.exactCurrentPromptAnchor(screen.elements,prompts,index);
                        // In bottom-anchored chat lists, expanding a collapsed prompt commonly
                        // shifts top upward while keeping horizontal bounds and bottom anchored
                        // (or enclosing the original rectangle). Reject unrelated bubbles.
                        if (exact != null && !MetaAiViewerControls.sameExpandedBubble(originalCollapsed, exact)) {
                            exact = null;
                        }
                        if (exact != null) break;
                        // Stop on an expanded different scene; never click Send on uncertainty.
                        UiElementInfo other = MetaAiViewerControls.latestScenePrompt(screen.elements,prompts);
                        if (other != null && !MetaAiViewerControls.isCollapsedPrompt(other)) {
                            expansionOutcome = "EXPAND_FAILED_OTHER_SCENE";
                            break;
                        }
                    }
                    if (exact != null) break;
                    if ("EXPAND_FAILED_OTHER_SCENE".equals(expansionOutcome)) break;
                    UiElementInfo stillCollapsed = MetaAiViewerControls.collapsedCurrentCandidateNear(
                        screen.elements,prompts,index,originalCollapsed);
                    // A completed but ineffective gesture is not proof. Retry a second
                    // location only when the same message remains collapsed in place.
                    if (!MetaAiViewerControls.sameCollapsedPrompt(originalCollapsed,stillCollapsed)) break;
                    point = MetaAiViewerControls.alternatePromptTogglePoint(screen.elements,stillCollapsed,true);
                }
                if (exact == null) {
                    emitEvent(diagnosticsListener, diag, EVENT_PROMPT_EXPANSION_RESULT, currentSceneNumber,
                        checkpoint, "COMPOSER_CHECK", "IDLE", verifiedCount, "", expansionOutcome);
                    NativeTurnRecovery failed = new NativeTurnRecovery(screen,false,null,true);
                    failed.expansionResult = expansionOutcome;
                    return failed;
                }
                expansionOutcome = "EXPANDED_EXACT";
                emitEvent(diagnosticsListener, diag, EVENT_PROMPT_EXPANSION_RESULT, currentSceneNumber,
                    checkpoint, "GENERATING_OR_READY", "IDLE", verifiedCount, "", expansionOutcome);
                confirmed = true;
                card = MetaAiViewerControls.currentSceneCard(screen.elements,prompts,index);
            }
        }
        if (card != null || !needCard) {
            NativeTurnRecovery done = new NativeTurnRecovery(screen,confirmed,card,toggled);
            done.expansionResult = expansionOutcome;
            return done;
        }
        // Some native builds expose the full logical message even when visually collapsed.
        // Try a strictly anchored image first when the complete message fits above Reply.
        String attemptedVisualDetail="";
        UiElementInfo liveReply=MetaAiViewerControls.chatComposer(screen.elements);
        if (needsNativeResponseReveal(screen.elements,prompts,exact)
            && !UiCheckHelper.isGenerationStillInProgress(screen.elements)) {
            NativeTurnRecovery reveal=new NativeTurnRecovery(screen,true,null,toggled);
            reveal.expansionResult="RESPONSE_BELOW_VIEWPORT";
            return reveal;
        }
        if (exact!=null && MetaAiViewerControls.hasBounds(liveReply) && exact.bottom<liveReply.top
            && exact.metaAiMessageReadback!=null && !UiCheckHelper.isGenerationStillInProgress(screen.elements)) {
            emitEvent(diagnosticsListener,diag,"CURRENT_TURN_VISUAL_IMAGE_PROBE_STARTED",currentSceneNumber,
                checkpoint,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",
                "exact prompt bounds="+exact.left+","+exact.top+","+exact.right+","+exact.bottom
                    +" responseBottom="+MetaAiViewerControls.responseBottom(screen.elements,prompts,exact));
            ActionOutcome visual=driver.findMetaAiVisualImage(prompts.get(index));
            attemptedVisualDetail=visual.ok?"FOUND":visual.code+": "+visual.detail;
            emitEvent(diagnosticsListener,diag,"CURRENT_TURN_VISUAL_IMAGE_PROBE",currentSceneNumber,
                checkpoint,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",
                visual.ok?"VISUAL_REGION_FOUND":visual.code+": "+visual.detail);
            if (visual.ok && visual.elements.size()==1 && MetaAiViewerControls.hasBounds(visual.elements.get(0))
                && visual.elements.get(0).top>=exact.bottom
                && visual.elements.get(0).bottom<=MetaAiViewerControls.responseBottom(screen.elements,prompts,exact))
                return new NativeTurnRecovery(screen,true,visual.elements.get(0),toggled);
            // A temporary screenshot/IPC failure is not evidence that the image
            // lies offscreen. Leave the exact turn in place for a fresh probe.
            if (!visual.ok && ("TIMEOUT".equals(visual.code) || "ACTION_FAILED".equals(visual.code)
                || "TARGET_APP_UNAVAILABLE".equals(visual.code))) {
                NativeTurnRecovery retry=new NativeTurnRecovery(screen,true,null,toggled);
                retry.expansionResult="VISUAL_PROBE_RETRY:"+visual.code;
                retry.visualDetail=visual.code+": "+visual.detail;
                return retry;
            }
        }
        // Recovery V2: carry the full prompt identity across overlapping viewports.
        if (allowCrossViewport && exact!=null && exact.metaAiMessageReadback!=null
            && MetaAiViewerControls.findConversationHistoryList(screen.elements)!=null
            && !UiCheckHelper.isGenerationStillInProgress(screen.elements)) {
            MetaAiRecoveryEngineV2.Result cross=MetaAiRecoveryEngineV2.recover(
                driver,screen,prompts,index,this::refreshNativeScreen);
            if(cross.attempted || cross.card!=null) {
                emitEvent(diagnosticsListener,diag,"CROSS_VIEWPORT_RECOVERY_V2",currentSceneNumber,
                    checkpoint,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",cross.status);
                NativeTurnRecovery result=new NativeTurnRecovery(cross.screen,true,cross.card,toggled);
                result.seekAttempted=cross.attempted;
                result.expansionResult=cross.status;
                result.visualDetail=attemptedVisualDetail;
                return result;
            }
        }
        // A full expanded prompt may push its image below the viewport. Collapse the
        // exact same verified bubble, then bind the card to that continuous UI transaction.
        if (exact != null && allowToggle && !UiCheckHelper.isGenerationStillInProgress(screen.elements)) {
            float[] point = MetaAiViewerControls.promptTogglePoint(screen.elements,exact,false);
            if (point != null) {
                toggled = true;
                for (int attempt=0; attempt<2 && point!=null; attempt++) {
                    driver.tapAt(point[0],point[1],"meta_ai");
                    boolean collapsedProved = false;
                    for (int i=0; i<(pollIntervalMs<=0L?1:4); i++) {
                        screen = refreshNativeScreen();
                        if (!safeNativeScreen(screen) || driver.isKeyboardVisible())
                            return new NativeTurnRecovery(screen,false,null,true);
                        UiElementInfo nowCard=MetaAiViewerControls.currentSceneCard(screen.elements,prompts,index);
                        if (nowCard!=null) return new NativeTurnRecovery(screen,true,nowCard,true);
                        UiElementInfo collapsed = MetaAiViewerControls.collapsedCurrentCandidateNear(
                            screen.elements,prompts,index,originalCollapsed!=null?originalCollapsed:exact);
                        boolean same = originalCollapsed != null
                            ? MetaAiViewerControls.sameCollapsedPrompt(originalCollapsed,collapsed)
                            : MetaAiViewerControls.hasBounds(collapsed)
                                && Math.abs(exact.left-collapsed.left)<=48
                                && Math.abs(exact.right-collapsed.right)<=48
                                && Math.abs(exact.top-collapsed.top)<=64;
                        if (!same) continue;
                        collapsedProved = true;
                        card = MetaAiViewerControls.imageCardInTurn(screen.elements,prompts,collapsed);
                        if (card != null && collapsed.bottom <= card.top)
                            return new NativeTurnRecovery(screen,true,card,true);
                        ActionOutcome visual=driver.findMetaAiVisualImageForVerifiedTurn(prompts.get(index),collapsed);
                        if (visual.ok && visual.elements.size()==1
                            && MetaAiViewerControls.hasBounds(visual.elements.get(0))
                            && visual.elements.get(0).top>=collapsed.bottom
                            && visual.elements.get(0).bottom<=MetaAiViewerControls.responseBottom(screen.elements,prompts,collapsed)) {
                            return new NativeTurnRecovery(screen,true,visual.elements.get(0),true);
                        }
                        break;
                    }
                    if (collapsedProved) break;
                    UiElementInfo stillExact=MetaAiViewerControls.exactCurrentTurnAnchor(screen.elements,prompts,index);
                    if (!MetaAiViewerControls.hasBounds(stillExact)
                        || Math.abs(stillExact.left-exact.left)>48 || Math.abs(stillExact.right-exact.right)>48
                        || Math.abs(stillExact.top-exact.top)>64) break;
                    point=MetaAiViewerControls.alternatePromptTogglePoint(screen.elements,stillExact,false);
                }
            }
        }
        NativeTurnRecovery unresolved=new NativeTurnRecovery(screen,confirmed,null,toggled);
        unresolved.visualDetail=attemptedVisualDetail;
        return unresolved;
    }

    private static UiElementInfo verifiedNativeVisualSend(ActionOutcome result) {
        if (result==null || !result.ok || !"com.facebook.stella".equals(result.targetPackage)
            || result.elements.size()!=1) return null;
        UiElementInfo hit=result.elements.get(0);
        return MetaAiViewerControls.hasBounds(hit) && hit.enabled && hit.clickable
            && "MetaAiVisualSend".equals(hit.className) ? hit : null;
    }

    private static boolean hasNonPlaceholderComposerText(UiElementInfo composer) {
        if (composer == null) return false;
        if (composer.metaAiComposerHasText) return true;
        String text = composer.text == null ? "" : composer.text.trim();
        if (text.isEmpty()) return false;
        String hint = composer.hintText == null ? "" : composer.hintText.trim();
        return !text.equalsIgnoreCase(hint)
            && !text.equalsIgnoreCase("Reply")
            && !text.equalsIgnoreCase("Reply...")
            && !text.equalsIgnoreCase("Reply…")
            && !text.equalsIgnoreCase("Ask Meta AI")
            && !text.equalsIgnoreCase("Ask Meta AI...")
            && !text.equalsIgnoreCase("Ask Meta AI…")
            && !text.equalsIgnoreCase("Message Meta AI");
    }

    /** Resume a previously attempted send at most once, without retyping.
     * Persist the retry BEFORE dispatch; never retry a submitted, ambiguous or different draft. */
    private boolean retryVerifiedNativeDraftOnce(
        String projectId,
        String prompt,
        List<String> prompts,
        int index,
        boolean preferGestureFallback,
        DiagnosticsListener diagnosticsListener,
        LiveDiagnostics diag,
        int currentSceneNumber,
        int verifiedCount
    ) {
        if (Thread.currentThread().isInterrupted()) return false;
        JSONObject attempt=projectRepository.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt");
        if (!matchesUnretriedAttempt(attempt,index,prompt)) return false;
        ActionOutcome live=driver.inspectScreen("meta_ai");
        if (!safeNativeScreen(live)) return false;
        if (nativeSubmissionEvidence(live.elements,prompts,index)) return true;
        UiElementInfo verifiedDraft=MetaAiViewerControls.verifiedComposerDraft(live.elements,prompt,true);
        if (verifiedDraft==null || UiCheckHelper.isGenerationStillInProgress(live.elements)) return false;
        UiElementInfo hit=verifiedNativeVisualSend(driver.findMetaAiVisualSend(prompt));
        if (hit==null) hit=MetaAiViewerControls.explicitComposerSend(live.elements,verifiedDraft);
        if (hit==null || Thread.currentThread().isInterrupted()) return false;
        // The detector verifies the draft both before and after its live screenshot.
        // Also check for a newly visible outgoing message before committing the retry.
        live=driver.inspectScreen("meta_ai");
        if (!safeNativeScreen(live)) return false;
        if (nativeSubmissionEvidence(live.elements,prompts,index)) return true;
        UiElementInfo currentDraft=MetaAiViewerControls.verifiedComposerDraft(live.elements,prompt,true);
        if (currentDraft==null || !MetaAiViewerControls.sameComposerGeometry(verifiedDraft,currentDraft)
            || UiCheckHelper.isGenerationStillInProgress(live.elements)) return false;
        java.util.concurrent.atomic.AtomicBoolean claimed=new java.util.concurrent.atomic.AtomicBoolean(false);
        boolean saved=projectRepository.updateWorkflowArtifacts(projectId,current->{
            JSONObject prior=current.optJSONObject("metaAiSendAttempt");
            if (matchesUnretriedAttempt(prior,index,prompt)) {
                prior.put("visualRetryAttempted",true);
                prior.put("visualRetryAtMs",System.currentTimeMillis());
                claimed.set(true);
            }
        });
        if (!saved || !claimed.get() || Thread.currentThread().isInterrupted()) return false;
        emitEvent(diagnosticsListener, diag, EVENT_SEND_CLICK_ATTEMPTED, currentSceneNumber,
            CHECKPOINT_SEND_ATTEMPTED, "COMPOSER_READY", "IDLE", verifiedCount,
            "", preferGestureFallback ? "Dispatch verified gesture fallback" : "Dispatch verified single Send retry");
        ActionOutcome retryResult = driver.dispatchNativeMetaAiSend(prompt,hit,preferGestureFallback || "MetaAiVisualSend".equals(hit.className));
        if (retryResult.ok) {
            emitEvent(diagnosticsListener, diag, EVENT_SEND_GESTURE_COMPLETED, currentSceneNumber,
                CHECKPOINT_SEND_ATTEMPTED, "SENDING", "IDLE", verifiedCount,
                "", "Verify prompt submission after retry");
        }
        return verifyPromptSentAfterClick(prompt,prompts,index,true,pollIntervalMs);
    }

    private static final String NATIVE_RETRY_AUTHORIZATION="metaAiNativeRetryAuthorization";

    static boolean matchesNativeRetryAuthorization(JSONObject artifacts,int index,String prompt) {
        if (artifacts==null || index<0) return false;
        JSONObject attempt=artifacts.optJSONObject("metaAiSendAttempt");
        JSONObject authorization=artifacts.optJSONObject(NATIVE_RETRY_AUTHORIZATION);
        long attemptTime=attempt==null?-1:attempt.optLong("createdAtMs",-1);
        return attempt!=null && authorization!=null && attemptTime>0
            && attempt.optInt("sceneIndex",-1)==index
            && authorization.optInt("sceneIndex",-1)==index
            && authorization.optLong("attemptCreatedAtMs",-1)==attemptTime
            && !normalizePromptForMatch(prompt).isEmpty()
            && normalizePromptForMatch(prompt).equals(normalizePromptForMatch(readAttemptPrompt(attempt)))
            && artifacts.optInt("metaAiPendingPromptIndex",-1)<0
            && artifacts.optJSONObject("metaAiPendingDownload")==null
            && !MetaAiSourcePolicy.isClone(artifacts);
    }

    static boolean authorizeNativeRetry(ProjectRepository repository,ArtifactVerifier verifier,
                                        String projectId,int sceneNumber) {
        return authorizeNativeRetry(repository,verifier,projectId,sceneNumber,false);
    }

    static boolean authorizeNativeRetry(ProjectRepository repository,ArtifactVerifier verifier,
                                        String projectId,int sceneNumber,boolean allowEmptyHome) {
        final java.util.concurrent.atomic.AtomicBoolean authorized=new java.util.concurrent.atomic.AtomicBoolean(false);
        boolean saved=repository.updateWorkflowArtifacts(projectId,artifacts->{
            List<String> prompts=readSavedImagePrompts(artifacts);
            ImageVerificationSummary verified=verifyPersistedImages(repository,verifier,projectId,artifacts);
            int index=sceneNumber-1;
            if (index<0 || index>=prompts.size() || !verified.failureDetail.isEmpty()
                || verified.verifiedCount!=index
                || artifacts.optInt("metaAiNextPromptIndex",index)!=index
                || MetaAiSourcePolicy.isClone(artifacts)
                || artifacts.optInt("metaAiPendingPromptIndex",-1)>=0
                || artifacts.optJSONObject("metaAiPendingDownload")!=null)
                throw new org.json.JSONException("Current unverified native scene required");
            JSONObject attempt=artifacts.optJSONObject("metaAiSendAttempt");
            long attemptTime=attempt==null?-1:attempt.optLong("createdAtMs",-1);
            if (attempt==null || attempt.optInt("sceneIndex",-1)!=index
                || !normalizePromptForMatch(prompts.get(index)).equals(normalizePromptForMatch(readAttemptPrompt(attempt))))
                throw new org.json.JSONException("Matching unresolved Send attempt required");
            // Legacy attempts may predate timestamps. Give this exact existing
            // record a stable identity without clearing or changing its prompt.
            if (attemptTime<=0) {
                attemptTime=System.currentTimeMillis();
                attempt.put("createdAtMs",attemptTime);
            }
            artifacts.put(NATIVE_RETRY_AUTHORIZATION,new JSONObject().put("sceneIndex",index)
                .put("attemptCreatedAtMs",attemptTime).put("authorizedAtMs",System.currentTimeMillis())
                .put("allowEmptyHome",allowEmptyHome));
            authorized.set(true);
        });
        return saved && authorized.get();
    }

    private boolean consumeNativeRetryAuthorization(String projectId,int index,String prompt) {
        final java.util.concurrent.atomic.AtomicBoolean consumed=new java.util.concurrent.atomic.AtomicBoolean(false);
        boolean saved=projectRepository.updateWorkflowArtifacts(projectId,artifacts->{
            ImageVerificationSummary images=verifyPersistedImages(projectRepository,artifactVerifier,projectId,artifacts);
            if (!matchesNativeRetryAuthorization(artifacts,index,prompt)
                || !images.failureDetail.isEmpty() || images.verifiedCount!=index
                || artifacts.optInt("metaAiNextPromptIndex",index)!=index)
                throw new org.json.JSONException("Retry authorization is no longer current");
            artifacts.remove(NATIVE_RETRY_AUTHORIZATION);
            artifacts.remove("metaAiSendAttempt");
            upsertSceneCheckpointLocked(artifacts,index+1,CHECKPOINT_PROMPT_PENDING);
            consumed.set(true);
        });
        return saved && consumed.get();
    }

    /** Returns a precise reason to preserve the retry authorization, or empty for a safe composer.
     * Caller must independently verify the exact native foreground and current persisted authorization. */
    static String nativeRetryComposerBlock(List<UiElementInfo> elements,List<String> prompts,int index,boolean allowEmptyHome) {
        if (prompts==null || index<0 || index>=prompts.size()) return "SCENE_PROMPT_UNAVAILABLE";
        if (MetaAiViewerControls.isViewer(elements)) return "IMAGE_VIEWER_OPEN";
        if (UiCheckHelper.isGenerationStillInProgress(elements)) return "GENERATION_ACTIVE";
        if (MetaAiViewerControls.exactCurrentPromptAnchor(elements,prompts,index)!=null)
            return "CURRENT_OUTGOING_PROMPT_VISIBLE";
        if (MetaAiViewerControls.collapsedCurrentCandidate(elements,prompts,index)!=null)
            return "AMBIGUOUS_COLLAPSED_CURRENT_PROMPT";
        UiElementInfo composer=MetaAiViewerControls.chatComposer(elements);
        if (!MetaAiViewerControls.hasBounds(composer) || !composer.enabled || !composer.editable)
            return "COMPOSER_NOT_VERIFIED";
        if (MetaAiViewerControls.verifiedComposerDraft(elements,prompts.get(index),true)!=null) return "";
        if (hasNonPlaceholderComposerText(composer)) return "DIFFERENT_OR_UNVERIFIED_DRAFT";
        String identity=MetaAiViewerControls.nativeComposerIdentity(elements,composer);
        if ("REPLY".equals(identity)) return "";
        if ("HOME".equals(identity)) {
            if (!allowEmptyHome) return "EMPTY_HOME_REQUIRES_FRESH_AUTHORIZATION";
            if (MetaAiViewerControls.latestScenePrompt(elements,prompts)!=null
                || MetaAiViewerControls.hasHomeBlockingMedia(elements,composer)
                || findDownloadButton(elements)!=null) return "HOME_HAS_EXISTING_TURN_OR_MEDIA";
            return "";
        }
        return "COMPOSER_IDENTITY_UNKNOWN";
    }

    /** A native home editor is eligible for immediate entry only if the same
     * conservative retry guard approves the live screen. No history/IME probe needed. */
    static boolean isDirectNativeHomeEntry(List<UiElementInfo> elements, List<String> prompts, int index) {
        UiElementInfo composer = MetaAiViewerControls.chatComposer(elements);
        if (!"HOME".equals(MetaAiViewerControls.nativeComposerIdentity(elements, composer))) return false;
        // A generic named composer alone is not enough to skip legacy recovery.
        // Require either actual input focus or the native home header and mode toolbar.
        boolean title = false, instant = false;
        for (UiElementInfo e : elements) {
            if (e == null || !e.enabled || e.editable || !MetaAiViewerControls.hasBounds(e)) continue;
            if (e.bottom < composer.top && ("Meta AI".equalsIgnoreCase(e.text.trim())
                || "Meta AI".equalsIgnoreCase(e.contentDesc.trim()))) title = true;
            if (e.top >= composer.top && ("Instant".equalsIgnoreCase(e.text.trim())
                || "Instant".equalsIgnoreCase(e.contentDesc.trim()))) instant = true;
        }
        return (composer.metaAiFocusedEditor || (title && instant))
            && !MetaAiViewerControls.hasHomeBlockingMedia(elements, composer)
            && MetaAiViewerControls.latestScenePrompt(elements, prompts) == null
            && findDownloadButton(elements) == null
            && nativeRetryComposerBlock(elements, prompts, index, true).isEmpty();
    }

    private static boolean matchesUnretriedAttempt(JSONObject attempt,int index,String prompt) {
        return attempt!=null && attempt.optInt("sceneIndex",-1)==index
            && !normalizePromptForMatch(prompt).isEmpty()
            && normalizePromptForMatch(prompt).equals(normalizePromptForMatch(readAttemptPrompt(attempt)))
            && !attempt.optBoolean("visualRetryAttempted",false);
    }

    private boolean saveSendAttempt(String projectId, int index, String prompt) {
        return projectRepository.updateWorkflowArtifacts(projectId, current -> {
            current.remove(NATIVE_RETRY_AUTHORIZATION);
            current.put("metaAiSendAttempt", new JSONObject().put("sceneIndex", index)
                .put("prompt", prompt).put("createdAtMs", System.currentTimeMillis())
                .put("dispatchState","PREPARED"));
            upsertSceneCheckpointLocked(current, index + 1, CHECKPOINT_SEND_ATTEMPTED);
        });
    }

    /** PREPARED is a durable reservation. Only definite pre-dispatch failure can release it. */
    static boolean isPreparedNativeSend(JSONObject attempt,int index,String prompt) {
        return attempt!=null && attempt.optInt("sceneIndex",-1)==index
            && "PREPARED".equals(attempt.optString("dispatchState"))
            && !normalizePromptForMatch(prompt).isEmpty()
            && normalizePromptForMatch(prompt).equals(normalizePromptForMatch(readAttemptPrompt(attempt)));
    }

    private boolean clearUndispatchedNativeSend(String projectId,int index,String prompt) {
        final java.util.concurrent.atomic.AtomicBoolean cleared=new java.util.concurrent.atomic.AtomicBoolean(false);
        boolean saved=projectRepository.updateWorkflowArtifacts(projectId,current->{
            if (isPreparedNativeSend(current.optJSONObject("metaAiSendAttempt"),index,prompt)
                && current.optInt("metaAiPendingPromptIndex",-1)<0
                && current.optJSONObject("metaAiPendingDownload")==null) {
                current.remove("metaAiSendAttempt");
                upsertSceneCheckpointLocked(current,index+1,CHECKPOINT_PROMPT_PENDING);
                cleared.set(true);
            }
        });
        return saved && cleared.get();
    }

    private void markNativeSendDispatched(String projectId,int index,String prompt) {
        projectRepository.updateWorkflowArtifacts(projectId,current->{
            JSONObject attempt=current.optJSONObject("metaAiSendAttempt");
            if (isPreparedNativeSend(attempt,index,prompt)) {
                attempt.put("dispatchState","GESTURE_COMPLETED");
                attempt.put("dispatchedAtMs",System.currentTimeMillis());
            }
        });
    }

    private boolean savePendingPrompt(String projectId, int index, String prompt) {
        return projectRepository.updateWorkflowArtifacts(projectId, current -> {
            current.put("metaAiPendingPromptIndex", index);
            current.put("metaAiPendingPromptText", prompt);
            current.remove("metaAiSendAttempt");
            current.remove(NATIVE_RETRY_AUTHORIZATION);
            upsertSceneCheckpointLocked(current, index + 1, CHECKPOINT_PROMPT_SUBMITTED);
        });
    }

    private static void upsertSceneCheckpointLocked(JSONObject artifacts, int sceneNumber, String checkpoint)
        throws org.json.JSONException {
        if (artifacts == null || sceneNumber <= 0) return;
        JSONArray scenes = artifacts.optJSONArray("metaAiScenes");
        if (scenes == null) {
            scenes = new JSONArray();
            artifacts.put("metaAiScenes", scenes);
        }
        JSONObject target = null;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject obj = scenes.optJSONObject(i);
            if (obj != null && obj.optInt("sceneNumber", -1) == sceneNumber) {
                target = obj;
                break;
            }
        }
        if (target == null) {
            target = new JSONObject();
            target.put("sceneNumber", sceneNumber);
            scenes.put(target);
        }
        target.put("checkpoint", checkpoint);
        target.put("updatedAtMs", System.currentTimeMillis());
    }

    private static void emitEvent(
        DiagnosticsListener listener,
        LiveDiagnostics diag,
        String eventName,
        int currentScene,
        String checkpoint,
        String genStatus,
        String dlStatus,
        int verifiedCount,
        String lastError,
        String nextAction
    ) {
        if (diag != null && eventName != null && !eventName.isEmpty()) {
            appendDiagnosticEvent(diag, eventName);
        }
        emitDiag(listener, diag, currentScene, checkpoint, eventName, genStatus, dlStatus,
            verifiedCount, lastError, nextAction);
    }

    static void appendDiagnosticEvent(LiveDiagnostics diag, String eventName) {
        if (diag == null || eventName == null || eventName.trim().isEmpty()) return;
        String clean = eventName.trim();
        String existing = diag.diagnosticEventLog == null ? "" : diag.diagnosticEventLog.trim();
        if (existing.isEmpty()) {
            diag.diagnosticEventLog = clean;
            return;
        }
        int lastSep = existing.lastIndexOf(" -> ");
        String tail = lastSep >= 0 ? existing.substring(lastSep + 4).trim() : existing;
        if (clean.equals(tail)) return;
        String updated = existing + " -> " + clean;
        if (updated.length() > 4096) {
            updated = updated.substring(updated.length() - 4096);
            int firstSep = updated.indexOf(" -> ");
            if (firstSep > 0) updated = updated.substring(firstSep + 4);
        }
        diag.diagnosticEventLog = updated;
    }

    private static void emitDiag(
        DiagnosticsListener listener,
        LiveDiagnostics diag,
        int currentScene,
        String checkpoint,
        String action,
        String genStatus,
        String dlStatus,
        int verifiedCount,
        String lastError,
        String nextAction
    ) {
        if (diag == null) return;
        diag.currentScene = currentScene;
        diag.sceneCheckpoint = checkpoint != null ? checkpoint : "";
        diag.currentAction = action != null ? action : "";
        diag.imageGenerationStatus = genStatus != null ? genStatus : "";
        diag.downloadDetectionStatus = dlStatus != null ? dlStatus : "";
        diag.verifiedImageCount = verifiedCount;
        diag.lastError = lastError != null ? lastError : "";
        diag.nextAction = nextAction != null ? nextAction : "";
        diag.updatedAtMs = System.currentTimeMillis();
        if (listener != null) {
            listener.onUpdate(diag.copy());
        }
    }

    static boolean matchesCurrentCard(List<UiElementInfo> nodes, List<String> prompts, int index) {
        return MetaAiViewerControls.currentSceneCard(nodes, prompts, index) != null;
    }

    private DownloadDiscoveryResult waitForGenerationAndFindDownloadButton(
        String expectedPrompt,
        int currentSceneNumber,
        int verifiedCount,
        DiagnosticsListener diagnosticsListener,
        LiveDiagnostics diag,
        boolean skipShareNeighbor, boolean requireCurrentCard, List<String> prompts, int promptIndex,
        boolean initialSeekExhausted
    ) {
        // Meta AI reveals the Download/Share toolbar via direct node, visual glyph,
        // overflow ("More options" -> "Save image"), preview card tap, or Share-neighbor anchor.
        long deadline = System.currentTimeMillis() + Math.max(0L, generationWaitMs);
        int imageOpenAttempts = 0;
        boolean openedVerifiedCard = false;
        int nativeToggleAttempts = 0;
        int nativeRevealAttempts = 0;
        int consecutiveVisualFailures = 0;
        boolean nativeSeekAttempted = initialSeekExhausted;
        boolean viewportReanchorUsed = false;
        int overflowAttempts = 0;
        int scrollAttempts = 0;
        boolean shareNeighborTried = skipShareNeighbor;
        long lastImageOpenAt = 0L;
        long lastVisualDownloadAt = 0L;
        int loopCount = 0;
        String lastRecoveryDetail="Awaiting current scene image";
        while (true) {
            loopCount++;
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.max(400L, pollIntervalMs));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                }
            }
            ActionOutcome inspect = driver.inspectScreen("meta_ai");
            if (!inspect.ok) {
                if (System.currentTimeMillis() >= deadline || (pollIntervalMs <= 0L && loopCount >= 8)) {
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                }
                continue;
            }
            if (diag != null && inspect.targetPackage != null && !inspect.targetPackage.isEmpty()) {
                diag.actualForegroundApp = inspect.targetPackage;
            }
            if ((requireCurrentCard && !"com.facebook.stella".equals(inspect.targetPackage))
                || UiCheckHelper.isWrongForegroundForMetaAi(inspect.targetPackage)
                || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(inspect.targetPackage, inspect.elements)) {
                return DownloadDiscoveryResult.blocked(
                    "WRONG_FOREGROUND_APP_ACTIVE",
                    "प्रतीक्षा के दौरान Meta AI foreground से हट गया (" + inspect.targetPackage + ")।"
                );
            }
            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return DownloadDiscoveryResult.blocked(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।"
                );
            }
            if (MetaAiSourcePolicy.isQuotaExhausted(inspect.elements)) {
                emitDiag(diagnosticsListener, diag, currentSceneNumber, CHECKPOINT_PROMPT_PENDING,
                    "META_AI_LIMIT_REACHED", "LIMIT_REACHED", "NOT_GENERATED",
                    verifiedCount, MetaAiSourcePolicy.LIMIT_REASON, MetaAiSourcePolicy.LIMIT_HINT);
                return DownloadDiscoveryResult.blocked(
                    MetaAiSourcePolicy.LIMIT_REASON, "Meta AI image generation limit reached.");
            }
            String err = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!err.isEmpty()) {
                return DownloadDiscoveryResult.blocked(
                    "META_AI_ERROR_DETECTED",
                    "Meta AI स्क्रीन पर त्रुटि दिखी: " + err
                );
            }

            boolean generating = UiCheckHelper.isGenerationStillInProgress(inspect.elements);
            if (generating) {
                emitEvent(diagnosticsListener, diag, EVENT_IMAGE_GENERATING, currentSceneNumber,
                    CHECKPOINT_IMAGE_GENERATING, "GENERATING", "WAITING_UI", verifiedCount,
                    "", "Wait for Meta AI generation");
                if (System.currentTimeMillis() >= deadline || (pollIntervalMs <= 0L && loopCount >= 20)) {
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                }
                continue;
            }

            if (requireCurrentCard && (!openedVerifiedCard || MetaAiViewerControls.chatComposer(inspect.elements) != null)) {
                // Dismiss the IME and expand a collapsed prompt when needed. Only a full
                // unique match, or the same proved bubble in this transaction, can authorize the image.
                NativeTurnRecovery nativeTurn = recoverNativeTurn(inspect,prompts,promptIndex,
                    nativeToggleAttempts<2,true,!nativeSeekAttempted,diagnosticsListener,diag,
                    currentSceneNumber,verifiedCount,CHECKPOINT_DOWNLOAD_PENDING);
                if (nativeTurn.toggleAttempted) nativeToggleAttempts++;
                nativeSeekAttempted |= nativeTurn.seekAttempted;
                // A failed forward overlap is not proof of a different image.
                // Permit one fresh bounded backward search for the exact prompt,
                // rather than polling the now-anchorless viewport until timeout.
                if (!viewportReanchorUsed && nativeTurn.card==null
                    && "VIEWPORT_OVERLAP_NOT_PROVEN".equals(nativeTurn.expansionResult)) {
                    viewportReanchorUsed = true;
                    nativeSeekAttempted = false;
                    emitEvent(diagnosticsListener,diag,"CURRENT_TURN_REANCHOR_SCHEDULED",currentSceneNumber,
                        CHECKPOINT_DOWNLOAD_PENDING,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",
                        "Re-read exact outgoing prompt once; never resend");
                }
                inspect = nativeTurn.screen;
                if (!safeNativeScreen(inspect)) {
                    String actual=driver.getObservedForegroundPackage();
                    if(actual==null||actual.isEmpty())actual=inspect==null?"unknown":inspect.targetPackage;
                    if(diag!=null)diag.actualForegroundApp=actual;
                    emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_DOWNLOAD_PENDING,
                        "IMAGE_RECOVERY_INTERRUPTED","READY","WAITING_UI",verifiedCount,
                        "META_AI_PAGE_NOT_VERIFIED","Keep Meta AI foreground, then Resume");
                    return DownloadDiscoveryResult.blocked("META_AI_PAGE_NOT_VERIFIED",
                        "Meta AI screen changed during image recovery (foreground="+actual+"). Scene checkpoint preserved.");
                }
                UiElementInfo card = nativeTurn.card;
                UiElementInfo exactTurn=MetaAiViewerControls.exactCurrentTurnAnchor(inspect.elements,prompts,promptIndex);
                String imageProbe=nativeTurn.visualDetail.isEmpty()?"not attempted":nativeTurn.visualDetail;
                boolean needsReveal=card==null && exactTurn!=null
                    && needsNativeResponseReveal(inspect.elements,prompts,exactTurn);
                if (needsReveal && nativeRevealAttempts<3 && !driver.isKeyboardVisible()) {
                    nativeRevealAttempts++;
                    emitEvent(diagnosticsListener,diag,"CURRENT_RESPONSE_REVEAL_STARTED",currentSceneNumber,
                        CHECKPOINT_DOWNLOAD_PENDING,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",
                        "Exact current turn; forward reveal "+nativeRevealAttempts+"/3");
                    MetaAiRecoveryEngineV2.Result reveal=MetaAiRecoveryEngineV2.revealOne(
                        driver,inspect,prompts,promptIndex,this::refreshNativeScreen);
                    inspect=reveal.screen;
                    if (!safeNativeScreen(inspect)) {
                        return DownloadDiscoveryResult.blocked("META_AI_PAGE_NOT_VERIFIED",
                            "Meta AI screen changed during response reveal. Scene checkpoint preserved.");
                    }
                    card=reveal.card;
                    exactTurn=MetaAiViewerControls.exactCurrentTurnAnchor(inspect.elements,prompts,promptIndex);
                    lastRecoveryDetail="Response reveal="+reveal.status+" | ExactTurn="+(exactTurn!=null)
                        +" | Card="+(card!=null);
                    emitEvent(diagnosticsListener,diag,"CURRENT_RESPONSE_REVEAL_COMPLETED",currentSceneNumber,
                        CHECKPOINT_DOWNLOAD_PENDING,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",lastRecoveryDetail);
                    if (card==null) {
                        // Fresh viewport, not old bounds. If the exact anchor was lost,
                        // allow recovery to search for it again; never tap an older image.
                        if(exactTurn==null && !viewportReanchorUsed) {
                            viewportReanchorUsed=true;
                            nativeSeekAttempted=false;
                        }
                        if(System.currentTimeMillis()>=deadline || (pollIntervalMs<=0L && loopCount>=8))
                            return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                        continue;
                    }
                } else if (needsReveal) {
                    return DownloadDiscoveryResult.empty("Verified outgoing prompt; response still below viewport after bounded reveal. No image tapped.");
                }
                if (card==null && exactTurn!=null && nativeTurn.visualDetail.isEmpty()) {
                    emitEvent(diagnosticsListener,diag,"DOWNLOAD_VISUAL_PROBE_STARTED",currentSceneNumber,
                        CHECKPOINT_DOWNLOAD_PENDING,"IMAGE_RECOVERY","SEARCHING_CARD",verifiedCount,"",
                        "Exact current turn; checking live image");
                    ActionOutcome visual=driver.findMetaAiVisualImage(expectedPrompt);
                    imageProbe=visual.ok?"FOUND":visual.code+": "+visual.detail;
                    if(visual.ok && visual.elements.size()==1 && MetaAiViewerControls.hasBounds(visual.elements.get(0))
                        && visual.elements.get(0).top>=exactTurn.bottom
                        && visual.elements.get(0).bottom<=MetaAiViewerControls.responseBottom(inspect.elements,prompts,exactTurn))
                        card=visual.elements.get(0);
                }
                // Only one screenshot probe in a pass. Avoid an endless retry
                // loop when the platform repeatedly rejects screenshot capture.
                if (imageProbe.startsWith("ACTION_FAILED:") || imageProbe.startsWith("TIMEOUT:")
                    || imageProbe.startsWith("TARGET_APP_UNAVAILABLE:")) consecutiveVisualFailures++;
                else consecutiveVisualFailures=0;
                lastRecoveryDetail="ExactTurn="+(exactTurn!=null)+" | Card="+(card!=null)
                    +" | Viewer="+MetaAiViewerControls.isViewer(inspect.elements)
                    +" | ToggleAttempts="+nativeToggleAttempts+" | RevealAttempts="+nativeRevealAttempts
                    +" | RecoveryV2="+nativeTurn.expansionResult+" | Visual="+imageProbe;
                if (card==null && consecutiveVisualFailures>=5) {
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail+" | Screenshot retries exhausted; no unverified tap.");
                }
                emitDiag(diagnosticsListener,diag,currentSceneNumber,CHECKPOINT_DOWNLOAD_PENDING,
                    "DETECTING_CURRENT_SCENE_IMAGE","READY","SEARCHING_CARD",verifiedCount,"",lastRecoveryDetail);
                if (card != null && imageOpenAttempts < 3
                    && (lastImageOpenAt == 0L || pollIntervalMs <= 0L
                        || System.currentTimeMillis() - lastImageOpenAt >= 2000L)) {
                    ActionOutcome opened = driver.tapAt((card.left + card.right) / 2f,
                        (card.top + card.bottom) / 2f, "meta_ai");
                    openedVerifiedCard = opened.ok;
                    imageOpenAttempts++;
                    lastImageOpenAt = System.currentTimeMillis();
                    if(opened.ok) {
                        lastRecoveryDetail="Scene-qualified card tapped; waiting for viewer.";
                        emitDiag(diagnosticsListener, diag, currentSceneNumber,
                            CHECKPOINT_IMAGE_READY, "CURRENT_SCENE_CARD_OPENED", "IMAGE_READY",
                            "WAITING_VIEWER", verifiedCount, "", lastRecoveryDetail);
                    } else lastRecoveryDetail="Verified card tap failed: "+opened.code;
                } else if (!openedVerifiedCard && MetaAiViewerControls.isViewer(inspect.elements)
                    && imageOpenAttempts == 0) {
                    // Resume may land on a viewer with no message provenance. Return to the
                    // chat once to rediscover the current image rather than taking that viewer.
                    driver.goBack("meta_ai");
                    imageOpenAttempts++;
                } else if (scrollAttempts < 1 && !nativeSeekAttempted
                    && exactTurn==null && !nativeTurn.expansionResult.startsWith("VISUAL_PROBE_RETRY:")
                    && UiCheckHelper.hasAnyScrollForwardContainer(inspect.elements)) {
                    driver.scroll("forward", "meta_ai");
                    scrollAttempts++;
                }
                if (System.currentTimeMillis() >= deadline || (pollIntervalMs <= 0L && loopCount >= 8)) {
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                }
                continue;
            }
            if(requireCurrentCard)lastRecoveryDetail="Viewer="+MetaAiViewerControls.isViewer(inspect.elements)
                +" | VerifiedCardTapped="+openedVerifiedCard+" | searching Download toolbar";
            UiElementInfo downloadBtn = findDownloadButton(inspect.elements);
            if (downloadBtn == null && overflowAttempts > 0) {
                downloadBtn = findOverflowSaveAction(inspect.elements);
                if (downloadBtn != null) {
                    return DownloadDiscoveryResult.found(downloadBtn, "OVERFLOW_SAVE");
                }
            }
            if (downloadBtn != null) {
                return DownloadDiscoveryResult.found(downloadBtn, "LABELED_DOWNLOAD");
            }

            if (System.currentTimeMillis() - lastVisualDownloadAt >= 2000L) {
                lastVisualDownloadAt = System.currentTimeMillis();
                ActionOutcome visual = driver.findMetaAiVisualDownload();
                if (visual.ok && visual.elements.size() == 1
                    && MetaAiViewerControls.hasBounds(visual.elements.get(0))) {
                    return DownloadDiscoveryResult.found(visual.elements.get(0), "VISUAL_DOWNLOAD_ICON");
                }
            }

            boolean hasShareAnchor = MetaAiViewerControls.shareAnchor(inspect.elements) != null
                || MetaAiCurrentImageAutoSaver.findTopToolbarShareAnchor(inspect.elements) != null;

            // Strategy 2: Open Overflow menu ("More options") to reveal Save / Save image
            if (overflowAttempts < 1) {
                UiElementInfo moreBtn = UiCheckHelper.findMoreOptionsAction(inspect.elements);
                if (moreBtn != null) {
                    overflowAttempts++;
                    ActionOutcome clickedMore = driver.click(
                        moreBtn.viewId, moreBtn.contentDesc, moreBtn.text, "meta_ai");
                    if (clickedMore.ok) {
                        continue;
                    }
                }
            }

            // Strategy 3: In a clean viewer with Share exposed and no composer, tap unlabeled neighbor left of Share
            if (!requireCurrentCard && !shareNeighborTried && hasShareAnchor && UiCheckHelper.findPromptInputField(inspect.elements) == null) {
                UiElementInfo shareAnchor = MetaAiCurrentImageAutoSaver.findTopToolbarShareAnchor(inspect.elements);
                if (shareAnchor != null) {
                    shareNeighborTried = true;
                    float shareWidth = Math.max(40.0f, shareAnchor.right - shareAnchor.left);
                    float dlX = Math.max(24.0f, shareAnchor.left - shareWidth * 0.90f);
                    float dlY = (shareAnchor.top + shareAnchor.bottom) / 2.0f;
                    return DownloadDiscoveryResult.tapAt(dlX, dlY, "SHARE_NEIGHBOR_FALLBACK");
                }
            }

            // Strategy 4: Tap generated image preview card once to open full-screen viewer with toolbar
            long tapCooldown = pollIntervalMs <= 0L ? 0L : 2000L;
            if (!requireCurrentCard && !MetaAiViewerControls.isViewer(inspect.elements)
                && !MetaAiViewerControls.hasImageEditComposer(inspect.elements)
                && !hasShareAnchor
                && imageOpenAttempts < 3
                && (tapCooldown == 0L || System.currentTimeMillis() - lastImageOpenAt >= tapCooldown)) {
                UiElementInfo image = MetaAiViewerControls.imageCard(inspect.elements);
                if (image == null) image = findGeneratedImage(inspect.elements);
                if (image == null) {
                    ActionOutcome visualImage = driver.findMetaAiVisualImage(expectedPrompt);
                    if (visualImage.ok && visualImage.elements.size() == 1
                        && MetaAiViewerControls.hasBounds(visualImage.elements.get(0))) {
                        image = visualImage.elements.get(0);
                    }
                }
                if (image != null) {
                    float x = (image.left + image.right) / 2.0f;
                    float y = (image.top + image.bottom) / 2.0f;
                    driver.tapAt(x, y, "meta_ai");
                    imageOpenAttempts++;
                    lastImageOpenAt = System.currentTimeMillis();
                    continue;
                }
            }

            // Strategy 5: Scroll forward once if controls are below the fold
            if (scrollAttempts < 1 && UiCheckHelper.hasAnyScrollForwardContainer(inspect.elements)) {
                scrollAttempts++;
                driver.scroll("forward", "meta_ai");
                continue;
            }

            if (System.currentTimeMillis() >= deadline || (pollIntervalMs <= 0L && loopCount >= 8)) {
                return DownloadDiscoveryResult.empty(lastRecoveryDetail);
            }
            if (pollIntervalMs <= 0L) {
                try {
                    Thread.sleep(15L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return DownloadDiscoveryResult.empty(lastRecoveryDetail);
                }
            }
        }
    }

    private static UiElementInfo findOverflowSaveAction(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo exactSave = UiCheckHelper.findExactAction(elements, "Save");
        if (exactSave != null) return exactSave;
        exactSave = UiCheckHelper.findExactAction(elements, "Save photo");
        if (exactSave != null) return exactSave;
        return UiCheckHelper.findExactAction(elements, "Save to device");
    }

    private static UiElementInfo findGeneratedImage(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo best = null;
        long bestArea = 0L;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || el.left < 0 || el.top < 0) continue;
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            String identity = ((el.viewId == null ? "" : el.viewId) + " "
                + (el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.text == null ? "" : el.text)).toLowerCase(Locale.ROOT);
            if (!cls.contains("imageview") || identity.contains("avatar")
                || identity.contains("profile") || identity.contains("logo")
                || identity.contains("share") || identity.contains("close")) continue;
            int width = el.right - el.left;
            int height = el.bottom - el.top;
            long area = (long) width * (long) height;
            // Support both square (1:1) and widescreen (16:9) generated image previews,
            // while rejecting tiny/zero-bound icon placeholders.
            if (width < 180 || height < 150 || area < 60000L
                || width < height * 0.45 || width > height * 2.50) continue;
            if (area > bestArea) {
                best = el;
                bestArea = area;
            }
        }
        return best;
    }

    private static ImageVerificationSummary verifyPersistedImages(ProjectRepository projectRepository, ArtifactVerifier artifactVerifier, String projectId, JSONObject artifacts) {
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
            if (entry.has("sceneNumber") && entry.optInt("sceneNumber",-1)!=i+1)
                return new ImageVerificationSummary(verifiedCount,false,"Image scene order mismatch at "+(i+1));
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

    // Explicit dashboard action: only unverified scene progress is reset. Verify
    // existing image hashes before deciding which saved prompt is next.
    static final class ClonePrompt {
        final int scene;
        final int total;
        final String prompt;
        final String error;

        ClonePrompt(int scene, int total, String prompt, String error) {
            this.scene = scene;
            this.total = total;
            this.prompt = prompt;
            this.error = error;
        }

        boolean ok() { return error.isEmpty() && scene > 0 && !prompt.isEmpty(); }
    }

    static ClonePrompt prepareClonePrompt(ProjectRepository repository, ArtifactVerifier verifier,
                                          String projectId) {
        final ClonePrompt[] result = {new ClonePrompt(0, 0, "", "Scene progress could not be saved.")};
        boolean saved = repository.updateWorkflowArtifacts(projectId, artifacts -> {
            List<String> prompts = readSavedImagePrompts(artifacts);
            ImageVerificationSummary images = verifyPersistedImages(repository, verifier, projectId, artifacts);
            if (!images.failureDetail.isEmpty() || prompts.isEmpty()) {
                result[0] = new ClonePrompt(0, prompts.size(), "", prompts.isEmpty()
                    ? "Verified image prompts are missing or invalid." : images.failureDetail);
                throw new org.json.JSONException("Cannot hand off unverified source artifacts");
            }
            int completed = images.verifiedCount;
            if (completed >= prompts.size()) {
                result[0] = new ClonePrompt(0, prompts.size(), "", "All image scenes already imported. Press Resume.");
                throw new org.json.JSONException("No pending image scene");
            }
            artifacts.put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE);
            artifacts.put("metaAiNextPromptIndex", completed);
            artifacts.remove("metaAiPendingDownload");
            artifacts.remove("metaAiPendingPromptIndex");
            artifacts.remove("metaAiPendingPromptText");
            artifacts.remove("metaAiSendAttempt");
            clearAmbiguityRecoveryCountersLocked(artifacts);
            upsertSceneCheckpointLocked(artifacts, completed + 1, CHECKPOINT_PROMPT_PENDING);
            result[0] = new ClonePrompt(completed + 1, prompts.size(), prompts.get(completed), "");
        });
        if (!saved && result[0].ok()) return new ClonePrompt(0, 0, "", "Scene progress could not be saved.");
        return result[0];
    }

    /**
     * Reject transient UI/status strings accidentally captured from ChatGPT instead
     * of the actual scene image prompt. Keep the original prompt text unchanged.
     */
    private static String findInvalidImagePrompt(JSONObject artifacts) {
        if (artifacts == null) return "";
        JSONArray arr = artifacts.optJSONArray("chatgptImagePrompts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String value = arr.optString(i, "").trim();
                if (isStatusPlaceholder(value)) return String.valueOf(i + 1);
            }
        } else {
            String raw = artifacts.optString("chatgptImagePromptsRaw", "").trim();
            if (!raw.isEmpty() && isStatusPlaceholder(raw)) return "1";
        }
        return "";
    }

    static boolean isStatusPlaceholder(String value) {
        if (value == null || value.trim().isEmpty()) return true;
        if (ChatGptStepAutomation.isStatusPlaceholder(value)
            || ChatGptStepAutomation.isGenericConversationalReply(value)) {
            return true;
        }
        String trimmed = value.trim();
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
            || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            return true;
        }
        return trimmed.equals(MetaAiImageTestRunner.DEFAULT_TEST_PROMPT);
    }

    static List<String> readSavedImagePrompts(JSONObject artifacts) {
        List<String> list = new ArrayList<>();
        if (artifacts == null) {
            return list;
        }
        // Meta AI receives only parsed, scene-ordered prompt strings.
        // Raw ChatGPT capture may contain JSON, UI text, the original instruction,
        // or a transient status, so it must never be submitted as an image prompt.
        JSONArray arr = artifacts.optJSONArray("chatgptImagePrompts");
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            String item = arr.optString(i, "").trim();
            if (item.isEmpty() || isStatusPlaceholder(item)) {
                return new ArrayList<>();
            }
            list.add(item);
        }
        return list;
    }

    static UiElementInfo findDownloadButton(List<UiElementInfo> elements) {
        if (elements == null) {
            return null;
        }
        UiElementInfo best = null;
        int bestScore = 0;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable) {
                continue;
            }
            boolean hasActionIdentity = el.clickable
                || (el.viewId != null && !el.viewId.isEmpty())
                || (el.contentDesc != null && !el.contentDesc.isEmpty());
            if (!hasActionIdentity) {
                continue;
            }
            String combined = ((el.text == null ? "" : el.text) + " "
                + (el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.viewId == null ? "" : el.viewId)).toLowerCase(Locale.ROOT).trim();
            // Never confuse the viewer's Done/Share/Close controls or generic
            // "Save" actions with the actual image-download command.
            if (combined.contains("upload")
                || combined.contains("download app")
                || combined.contains("download chrome")
                || combined.contains("save draft")
                || combined.contains("done")
                || combined.contains("share")
                || combined.contains("cancel")
                || combined.contains("close")
                || combined.equals("save")
                || combined.endsWith(":save")
                || combined.endsWith("/save")) {
                continue;
            }
            int score = 0;
            if (combined.contains("download image") || combined.contains("download photo")
                || combined.contains("save image") || combined.contains("save photo")
                || combined.contains("save to device")
                || combined.contains("download_media") || combined.contains("download_image")
                || combined.contains("download_button") || combined.contains("save_image")
                || combined.contains("डाउनलोड")) {
                score = 3;
            } else if ("download".equalsIgnoreCase(el.text.trim())
                || "download".equalsIgnoreCase(el.contentDesc.trim())
                || combined.equals("download") || combined.endsWith(":download")
                || combined.endsWith("/download")) {
                score = 2;
            }
            if (score > bestScore) {
                best = el;
                bestScore = score;
            }
        }
        return best;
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

    private static MediaScanner defaultEmptyMediaScanner() {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(System.currentTimeMillis(), Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };
    }

    private static final class PendingDownloadCheckpoint {
        final MediaBaseline baseline;
        final long createdAtMs;
        final long ageMs;

        PendingDownloadCheckpoint(MediaBaseline baseline, long createdAtMs, long ageMs) {
            this.baseline = baseline;
            this.createdAtMs = createdAtMs;
            this.ageMs = ageMs;
        }
    }

    private static final class DownloadDiscoveryResult {
        final UiElementInfo downloadButton;
        final Float tapX;
        final Float tapY;
        final String strategy;
        final String blockingReason;
        final String blockingDetail;

        private DownloadDiscoveryResult(
            UiElementInfo downloadButton,
            Float tapX,
            Float tapY,
            String strategy,
            String blockingReason,
            String blockingDetail
        ) {
            this.downloadButton = downloadButton;
            this.tapX = tapX;
            this.tapY = tapY;
            this.strategy = strategy != null ? strategy : "";
            this.blockingReason = blockingReason;
            this.blockingDetail = blockingDetail;
        }

        static DownloadDiscoveryResult found(UiElementInfo button, String strategy) {
            return new DownloadDiscoveryResult(button, null, null, strategy, null, null);
        }

        static DownloadDiscoveryResult tapAt(float x, float y, String strategy) {
            return new DownloadDiscoveryResult(null, x, y, strategy, null, null);
        }

        static DownloadDiscoveryResult blocked(String reason, String detail) {
            return new DownloadDiscoveryResult(null, null, null, "", reason, detail);
        }

        static DownloadDiscoveryResult empty() {
            return empty(null);
        }
        static DownloadDiscoveryResult empty(String detail) {
            return new DownloadDiscoveryResult(null,null,null,"",null,detail);
        }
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
