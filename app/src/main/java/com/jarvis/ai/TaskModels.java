package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure Java models for TaskEngine state, queue, steps, outcomes, and persisted snapshots.
 */
public final class TaskModels {

    private TaskModels() {
    }

    public enum TaskState {
        QUEUED,
        RUNNING,
        WAITING_USER,
        PAUSED,
        FAILED,
        COMPLETED,
        CANCELLED
    }

    public enum StepStatus {
        PENDING,
        RUNNING,
        WAITING_USER,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public enum ProductionStepType {
        ORIGINAL_SCRIPT_LOAD("Original Script Load", false, ""),
        VOICE_OVER_VERIFY("Voice-over Verify", false, ""),
        SCRIPT_SCENE_SEGMENTATION("Script Scene Segmentation", false, ""),
        CHATGPT_IMAGE_PROMPT_GENERATION("ChatGPT Image Prompt Generation", false, "chatgpt"),
        CHATGPT_ANIMATION_PROMPT_GENERATION("ChatGPT Animation Prompt Generation", false, "chatgpt"),
        META_AI_IMAGE_GENERATION("Meta AI Image Generation", true, "meta_ai"),
        GOOGLE_FLOW_VIDEO_GENERATION("JARVIS Internal Animation Preparation", false, ""),
        VN_EDITOR_HANDOFF("JARVIS Automatic Video Editing", false, ""),
        FINAL_OUTPUT_VERIFICATION("Final Output Verification", false, "");

        public final String displayName;
        public final boolean requiresUserConfirmation;
        public final String targetApp;

        ProductionStepType(String displayName, boolean requiresUserConfirmation, String targetApp) {
            this.displayName = displayName;
            this.requiresUserConfirmation = requiresUserConfirmation;
            this.targetApp = targetApp;
        }
    }

    public static final class StepOutcome {
        public enum Type {
            COMPLETED,
            CONTINUE,
            WAITING_USER,
            RETRYABLE_ERROR,
            FATAL_ERROR
        }

        public final Type type;
        public final String detail;
        public final String waitingReason;
        public final String waitingActionHint;

        private StepOutcome(Type type, String detail, String waitingReason, String waitingActionHint) {
            this.type = type;
            this.detail = detail != null ? detail : "";
            this.waitingReason = waitingReason != null ? waitingReason : "";
            this.waitingActionHint = waitingActionHint != null ? waitingActionHint : "";
        }

        public static StepOutcome completed(String detail) {
            return new StepOutcome(Type.COMPLETED, detail, "", "");
        }

        /** Continue the same workflow step automatically without consuming a retry. */
        public static StepOutcome continueStep(String detail) {
            return new StepOutcome(Type.CONTINUE, detail, "", "");
        }

        public static StepOutcome waitingUser(String detail, String reason, String actionHint) {
            return new StepOutcome(Type.WAITING_USER, detail, reason, actionHint);
        }

        public static StepOutcome retryableError(String detail) {
            return new StepOutcome(Type.RETRYABLE_ERROR, detail, "", "");
        }

        public static StepOutcome fatalError(String detail) {
            return new StepOutcome(Type.FATAL_ERROR, detail, "", "");
        }
    }

    public static final class TaskStepRecord {
        public final int index;
        public final String stepKey;
        public final String label;
        public final boolean requiresUserConfirmation;
        public final String targetApp;
        public StepStatus status;
        public String detail;
        public int attempts;
        public int maxRetries;
        public long startedAtMs;
        public long finishedAtMs;

        public TaskStepRecord(
            int index,
            String stepKey,
            String label,
            boolean requiresUserConfirmation,
            String targetApp,
            StepStatus status,
            String detail,
            int attempts,
            int maxRetries,
            long startedAtMs,
            long finishedAtMs
        ) {
            this.index = index;
            this.stepKey = stepKey;
            this.label = label;
            this.requiresUserConfirmation = requiresUserConfirmation;
            this.targetApp = targetApp != null ? targetApp : "";
            this.status = status != null ? status : StepStatus.PENDING;
            this.detail = detail != null ? detail : "";
            this.attempts = attempts;
            this.maxRetries = maxRetries;
            this.startedAtMs = startedAtMs;
            this.finishedAtMs = finishedAtMs;
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("index", index);
                json.put("stepKey", stepKey);
                json.put("label", label);
                json.put("requiresUserConfirmation", requiresUserConfirmation);
                json.put("targetApp", targetApp);
                json.put("status", status.name());
                json.put("detail", detail);
                json.put("attempts", attempts);
                json.put("maxRetries", maxRetries);
                json.put("startedAtMs", startedAtMs);
                json.put("finishedAtMs", finishedAtMs);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static TaskStepRecord fromJson(JSONObject json) {
            if (json == null) {
                return null;
            }
            StepStatus parsedStatus = StepStatus.PENDING;
            try {
                parsedStatus = StepStatus.valueOf(json.optString("status", StepStatus.PENDING.name()));
            } catch (IllegalArgumentException ignored) {
            }
            String key=json.optString("stepKey", "");
            boolean localEdit=ProductionStepType.VN_EDITOR_HANDOFF.name().equals(key);
            boolean localAnimation=ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.name().equals(key);
            boolean localFinal=ProductionStepType.FINAL_OUTPUT_VERIFICATION.name().equals(key);
            return new TaskStepRecord(
                json.optInt("index", 0),
                key,
                localAnimation?ProductionStepType.GOOGLE_FLOW_VIDEO_GENERATION.displayName:localEdit?ProductionStepType.VN_EDITOR_HANDOFF.displayName:json.optString("label", ""),
                (localAnimation||localEdit||localFinal)?false:json.optBoolean("requiresUserConfirmation", false),
                (localAnimation||localEdit||localFinal)?"":json.optString("targetApp", ""),
                parsedStatus,
                json.optString("detail", ""),
                json.optInt("attempts", 0),
                json.optInt("maxRetries", 2),
                json.optLong("startedAtMs", 0L),
                json.optLong("finishedAtMs", 0L)
            );
        }
    }

    public static final class LiveDiagnostics {
        public int currentScene;
        public int totalScenes;
        public String expectedTargetApp = "";
        public String resolvedTargetPackage = "";
        public String actualForegroundApp = "";
        public String currentUiScreen = "";
        public String currentAction = "";
        public String imageGenerationStatus = "";
        public String imageUploadStatus = "";
        public String promptSubmissionStatus = "";
        public String videoGenerationStatus = "";
        public String downloadDetectionStatus = "";
        public String sceneCheckpoint = "";
        public String clickedButtonLabel = "";
        public String clickedResourceId = "";
        public String clickCoordinates = "";
        public String downloadConfirmation = "";
        public String mediaStoreQuerySummary = "";
        public long checkpointAgeMs;
        public int retryCount;
        public int verifiedImageCount;
        public int verifiedClipCount;
        public String originalSceneImageUri = "";
        public String publishedMediaStoreUri = "";
        public String publishedFilename = "";
        public String publishedFolder = "";
        public String sourceSha256 = "";
        public String publishedSha256 = "";
        public String mediaStorePublishStatus = "";
        public String pickerCurrentTab = "";
        public String pickerSearchStrategy = "";
        public int matchedThumbnailCount;
        public int deduplicatedCandidateCount;
        public String imageMatchMethod = "";
        public String imageSelectionStatus = "";
        public String attachmentVerificationStatus = "";
        public int recoveryAttempt;
        public String nextAutomaticAction = "";
        public String uriReadable = "";
        public String decodedImageDimensions = "";
        public String originalMimeType = "";
        public String convertedMimeType = "";
        public String jpegFallbackUri = "";
        public String mediaStoreIndexingStatus = "";
        public String actualPickerScreen = "";
        public String searchSubmissionStatus = "";
        public String keyboardState = "";
        public String collectionVisibility = "";
        public String directIntentStatus = "";
        public String collectionsRootDetected = "";
        public String fromThisDeviceDetected = "";
        public String folderNavigationStatus = "";
        public String visibleAlbumNames = "";
        public int duplicateCandidateCount;
        public String lastSuccessfulUiTransition = "";
        public long idleTimeMs;
        public String watchdogRecoveryStatus = "";
        public String promptFieldDetectionStatus = "";
        public String promptFocusStatus = "";
        public int expectedPromptLength;
        public int insertedPromptLength;
        public String promptInsertionMethod = "";
        public String promptVerificationStatus = "";
        public String generateButtonState = "";
        public String generationConfirmationStatus = "";
        public String flowAspectRatioStatus = "";
        public String flowOutputQualityStatus = "";
        public int attachmentCandidateCount;
        public String composerThumbnailBounds = "";
        public String attachmentVisualMatchScore = "";
        public String attachmentIdentityEvidence = "";
        public String uploadStabilizationStatus = "";
        public String attachmentVerificationMethod = "";
        public String attachmentVerificationFailureReason = "";
        public String resumeRecoveryDecision = "";
        public String screenshotDimensions = "";
        public String displayDimensions = "";
        public String coordinateTransform = "";
        public String pickerIdentityEvidence = "";
        public String verificationConfidence = "";
        public String promptInsertionResult = "";
        public String persistedCheckpoint = "";
        public String actualAttachmentPresence = "";
        public String actualAttachmentConfirmation = "";
        public String checkpointReconciliation = "";
        public String lastSuccessfulAction = "";
        public String folderIdentity = "";
        public String expectedMediaStoreInventory = "";
        public String thumbnailBounds = "";
        public String visualMatchScore = "";
        public String selectionEvidence = "";
        public String clickResult = "";
        public int downloadCandidateCount;
        public int uniqueSha256Count;
        public String candidateRejectionReasons = "";
        public String ambiguityRecoveryStatus = "";
        public String freshBaselineStatus = "";
        public int downloadRetryCount;
        public String selectedCandidateEvidence = "";
        public String diagnosticEventLog = "";
        public String lastError = "";
        public String nextAction = "";
        public long updatedAtMs;

        public LiveDiagnostics() {
        }

        public LiveDiagnostics copy() {
            LiveDiagnostics d = new LiveDiagnostics();
            d.currentScene = currentScene;
            d.totalScenes = totalScenes;
            d.expectedTargetApp = expectedTargetApp != null ? expectedTargetApp : "";
            d.resolvedTargetPackage = resolvedTargetPackage != null ? resolvedTargetPackage : "";
            d.actualForegroundApp = actualForegroundApp != null ? actualForegroundApp : "";
            d.currentUiScreen = currentUiScreen != null ? currentUiScreen : "";
            d.currentAction = currentAction != null ? currentAction : "";
            d.imageGenerationStatus = imageGenerationStatus != null ? imageGenerationStatus : "";
            d.imageUploadStatus = imageUploadStatus != null ? imageUploadStatus : "";
            d.promptSubmissionStatus = promptSubmissionStatus != null ? promptSubmissionStatus : "";
            d.videoGenerationStatus = videoGenerationStatus != null ? videoGenerationStatus : "";
            d.downloadDetectionStatus = downloadDetectionStatus != null ? downloadDetectionStatus : "";
            d.sceneCheckpoint = sceneCheckpoint != null ? sceneCheckpoint : "";
            d.clickedButtonLabel = clickedButtonLabel != null ? clickedButtonLabel : "";
            d.clickedResourceId = clickedResourceId != null ? clickedResourceId : "";
            d.clickCoordinates = clickCoordinates != null ? clickCoordinates : "";
            d.downloadConfirmation = downloadConfirmation != null ? downloadConfirmation : "";
            d.mediaStoreQuerySummary = mediaStoreQuerySummary != null ? mediaStoreQuerySummary : "";
            d.checkpointAgeMs = checkpointAgeMs;
            d.retryCount = retryCount;
            d.verifiedImageCount = verifiedImageCount;
            d.verifiedClipCount = verifiedClipCount;
            d.originalSceneImageUri = originalSceneImageUri != null ? originalSceneImageUri : "";
            d.publishedMediaStoreUri = publishedMediaStoreUri != null ? publishedMediaStoreUri : "";
            d.publishedFilename = publishedFilename != null ? publishedFilename : "";
            d.publishedFolder = publishedFolder != null ? publishedFolder : "";
            d.sourceSha256 = sourceSha256 != null ? sourceSha256 : "";
            d.publishedSha256 = publishedSha256 != null ? publishedSha256 : "";
            d.mediaStorePublishStatus = mediaStorePublishStatus != null ? mediaStorePublishStatus : "";
            d.pickerCurrentTab = pickerCurrentTab != null ? pickerCurrentTab : "";
            d.pickerSearchStrategy = pickerSearchStrategy != null ? pickerSearchStrategy : "";
            d.matchedThumbnailCount = matchedThumbnailCount;
            d.deduplicatedCandidateCount = deduplicatedCandidateCount;
            d.imageMatchMethod = imageMatchMethod != null ? imageMatchMethod : "";
            d.imageSelectionStatus = imageSelectionStatus != null ? imageSelectionStatus : "";
            d.attachmentVerificationStatus = attachmentVerificationStatus != null ? attachmentVerificationStatus : "";
            d.recoveryAttempt = recoveryAttempt;
            d.nextAutomaticAction = nextAutomaticAction != null ? nextAutomaticAction : "";
            d.uriReadable = uriReadable != null ? uriReadable : "";
            d.decodedImageDimensions = decodedImageDimensions != null ? decodedImageDimensions : "";
            d.originalMimeType = originalMimeType != null ? originalMimeType : "";
            d.convertedMimeType = convertedMimeType != null ? convertedMimeType : "";
            d.jpegFallbackUri = jpegFallbackUri != null ? jpegFallbackUri : "";
            d.mediaStoreIndexingStatus = mediaStoreIndexingStatus != null ? mediaStoreIndexingStatus : "";
            d.actualPickerScreen = actualPickerScreen != null ? actualPickerScreen : "";
            d.searchSubmissionStatus = searchSubmissionStatus != null ? searchSubmissionStatus : "";
            d.keyboardState = keyboardState != null ? keyboardState : "";
            d.collectionVisibility = collectionVisibility != null ? collectionVisibility : "";
            d.directIntentStatus = directIntentStatus != null ? directIntentStatus : "";
            d.collectionsRootDetected = collectionsRootDetected != null ? collectionsRootDetected : "";
            d.fromThisDeviceDetected = fromThisDeviceDetected != null ? fromThisDeviceDetected : "";
            d.folderNavigationStatus = folderNavigationStatus != null ? folderNavigationStatus : "";
            d.visibleAlbumNames = visibleAlbumNames != null ? visibleAlbumNames : "";
            d.duplicateCandidateCount = duplicateCandidateCount;
            d.lastSuccessfulUiTransition = lastSuccessfulUiTransition != null ? lastSuccessfulUiTransition : "";
            d.idleTimeMs = idleTimeMs;
            d.watchdogRecoveryStatus = watchdogRecoveryStatus != null ? watchdogRecoveryStatus : "";
            d.promptFieldDetectionStatus = promptFieldDetectionStatus != null ? promptFieldDetectionStatus : "";
            d.promptFocusStatus = promptFocusStatus != null ? promptFocusStatus : "";
            d.expectedPromptLength = expectedPromptLength;
            d.insertedPromptLength = insertedPromptLength;
            d.promptInsertionMethod = promptInsertionMethod != null ? promptInsertionMethod : "";
            d.promptVerificationStatus = promptVerificationStatus != null ? promptVerificationStatus : "";
            d.generateButtonState = generateButtonState != null ? generateButtonState : "";
            d.generationConfirmationStatus = generationConfirmationStatus != null ? generationConfirmationStatus : "";
            d.flowAspectRatioStatus = flowAspectRatioStatus != null ? flowAspectRatioStatus : "";
            d.flowOutputQualityStatus = flowOutputQualityStatus != null ? flowOutputQualityStatus : "";
            d.attachmentCandidateCount = attachmentCandidateCount;
            d.composerThumbnailBounds = composerThumbnailBounds != null ? composerThumbnailBounds : "";
            d.attachmentVisualMatchScore = attachmentVisualMatchScore != null ? attachmentVisualMatchScore : "";
            d.attachmentIdentityEvidence = attachmentIdentityEvidence != null ? attachmentIdentityEvidence : "";
            d.uploadStabilizationStatus = uploadStabilizationStatus != null ? uploadStabilizationStatus : "";
            d.attachmentVerificationMethod = attachmentVerificationMethod != null ? attachmentVerificationMethod : "";
            d.attachmentVerificationFailureReason = attachmentVerificationFailureReason != null ? attachmentVerificationFailureReason : "";
            d.resumeRecoveryDecision = resumeRecoveryDecision != null ? resumeRecoveryDecision : "";
            d.screenshotDimensions = screenshotDimensions != null ? screenshotDimensions : "";
            d.displayDimensions = displayDimensions != null ? displayDimensions : "";
            d.coordinateTransform = coordinateTransform != null ? coordinateTransform : "";
            d.pickerIdentityEvidence = pickerIdentityEvidence != null ? pickerIdentityEvidence : "";
            d.verificationConfidence = verificationConfidence != null ? verificationConfidence : "";
            d.promptInsertionResult = promptInsertionResult != null ? promptInsertionResult : "";
            d.persistedCheckpoint = persistedCheckpoint != null ? persistedCheckpoint : "";
            d.actualAttachmentPresence = actualAttachmentPresence != null ? actualAttachmentPresence : "";
            d.actualAttachmentConfirmation = actualAttachmentConfirmation != null ? actualAttachmentConfirmation : "";
            d.checkpointReconciliation = checkpointReconciliation != null ? checkpointReconciliation : "";
            d.lastSuccessfulAction = lastSuccessfulAction != null ? lastSuccessfulAction : "";
            d.folderIdentity = folderIdentity != null ? folderIdentity : "";
            d.expectedMediaStoreInventory = expectedMediaStoreInventory != null ? expectedMediaStoreInventory : "";
            d.thumbnailBounds = thumbnailBounds != null ? thumbnailBounds : "";
            d.visualMatchScore = visualMatchScore != null ? visualMatchScore : "";
            d.selectionEvidence = selectionEvidence != null ? selectionEvidence : "";
            d.clickResult = clickResult != null ? clickResult : "";
            d.downloadCandidateCount = downloadCandidateCount;
            d.uniqueSha256Count = uniqueSha256Count;
            d.candidateRejectionReasons = candidateRejectionReasons != null ? candidateRejectionReasons : "";
            d.ambiguityRecoveryStatus = ambiguityRecoveryStatus != null ? ambiguityRecoveryStatus : "";
            d.freshBaselineStatus = freshBaselineStatus != null ? freshBaselineStatus : "";
            d.downloadRetryCount = downloadRetryCount;
            d.selectedCandidateEvidence = selectedCandidateEvidence != null ? selectedCandidateEvidence : "";
            d.diagnosticEventLog = diagnosticEventLog != null ? diagnosticEventLog : "";
            d.lastError = lastError != null ? lastError : "";
            d.nextAction = nextAction != null ? nextAction : "";
            d.updatedAtMs = updatedAtMs;
            return d;
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("currentScene", currentScene);
                json.put("totalScenes", totalScenes);
                json.put("expectedTargetApp", expectedTargetApp != null ? expectedTargetApp : "");
                json.put("resolvedTargetPackage", resolvedTargetPackage != null ? resolvedTargetPackage : "");
                json.put("actualForegroundApp", actualForegroundApp != null ? actualForegroundApp : "");
                json.put("currentUiScreen", currentUiScreen != null ? currentUiScreen : "");
                json.put("currentAction", currentAction != null ? currentAction : "");
                json.put("imageGenerationStatus", imageGenerationStatus != null ? imageGenerationStatus : "");
                json.put("imageUploadStatus", imageUploadStatus != null ? imageUploadStatus : "");
                json.put("promptSubmissionStatus", promptSubmissionStatus != null ? promptSubmissionStatus : "");
                json.put("videoGenerationStatus", videoGenerationStatus != null ? videoGenerationStatus : "");
                json.put("downloadDetectionStatus", downloadDetectionStatus != null ? downloadDetectionStatus : "");
                json.put("sceneCheckpoint", sceneCheckpoint != null ? sceneCheckpoint : "");
                json.put("clickedButtonLabel", clickedButtonLabel != null ? clickedButtonLabel : "");
                json.put("clickedResourceId", clickedResourceId != null ? clickedResourceId : "");
                json.put("clickCoordinates", clickCoordinates != null ? clickCoordinates : "");
                json.put("downloadConfirmation", downloadConfirmation != null ? downloadConfirmation : "");
                json.put("mediaStoreQuerySummary", mediaStoreQuerySummary != null ? mediaStoreQuerySummary : "");
                json.put("checkpointAgeMs", checkpointAgeMs);
                json.put("retryCount", retryCount);
                json.put("verifiedImageCount", verifiedImageCount);
                json.put("verifiedClipCount", verifiedClipCount);
                json.put("originalSceneImageUri", originalSceneImageUri != null ? originalSceneImageUri : "");
                json.put("publishedMediaStoreUri", publishedMediaStoreUri != null ? publishedMediaStoreUri : "");
                json.put("publishedFilename", publishedFilename != null ? publishedFilename : "");
                json.put("publishedFolder", publishedFolder != null ? publishedFolder : "");
                json.put("sourceSha256", sourceSha256 != null ? sourceSha256 : "");
                json.put("publishedSha256", publishedSha256 != null ? publishedSha256 : "");
                json.put("mediaStorePublishStatus", mediaStorePublishStatus != null ? mediaStorePublishStatus : "");
                json.put("pickerCurrentTab", pickerCurrentTab != null ? pickerCurrentTab : "");
                json.put("pickerSearchStrategy", pickerSearchStrategy != null ? pickerSearchStrategy : "");
                json.put("matchedThumbnailCount", matchedThumbnailCount);
                json.put("deduplicatedCandidateCount", deduplicatedCandidateCount);
                json.put("imageMatchMethod", imageMatchMethod != null ? imageMatchMethod : "");
                json.put("imageSelectionStatus", imageSelectionStatus != null ? imageSelectionStatus : "");
                json.put("attachmentVerificationStatus", attachmentVerificationStatus != null ? attachmentVerificationStatus : "");
                json.put("recoveryAttempt", recoveryAttempt);
                json.put("nextAutomaticAction", nextAutomaticAction != null ? nextAutomaticAction : "");
                json.put("uriReadable", uriReadable != null ? uriReadable : "");
                json.put("decodedImageDimensions", decodedImageDimensions != null ? decodedImageDimensions : "");
                json.put("originalMimeType", originalMimeType != null ? originalMimeType : "");
                json.put("convertedMimeType", convertedMimeType != null ? convertedMimeType : "");
                json.put("jpegFallbackUri", jpegFallbackUri != null ? jpegFallbackUri : "");
                json.put("mediaStoreIndexingStatus", mediaStoreIndexingStatus != null ? mediaStoreIndexingStatus : "");
                json.put("actualPickerScreen", actualPickerScreen != null ? actualPickerScreen : "");
                json.put("searchSubmissionStatus", searchSubmissionStatus != null ? searchSubmissionStatus : "");
                json.put("keyboardState", keyboardState != null ? keyboardState : "");
                json.put("collectionVisibility", collectionVisibility != null ? collectionVisibility : "");
                json.put("directIntentStatus", directIntentStatus != null ? directIntentStatus : "");
                json.put("collectionsRootDetected", collectionsRootDetected != null ? collectionsRootDetected : "");
                json.put("fromThisDeviceDetected", fromThisDeviceDetected != null ? fromThisDeviceDetected : "");
                json.put("folderNavigationStatus", folderNavigationStatus != null ? folderNavigationStatus : "");
                json.put("visibleAlbumNames", visibleAlbumNames != null ? visibleAlbumNames : "");
                json.put("duplicateCandidateCount", duplicateCandidateCount);
                json.put("lastSuccessfulUiTransition", lastSuccessfulUiTransition != null ? lastSuccessfulUiTransition : "");
                json.put("idleTimeMs", idleTimeMs);
                json.put("watchdogRecoveryStatus", watchdogRecoveryStatus != null ? watchdogRecoveryStatus : "");
                json.put("promptFieldDetectionStatus", promptFieldDetectionStatus != null ? promptFieldDetectionStatus : "");
                json.put("promptFocusStatus", promptFocusStatus != null ? promptFocusStatus : "");
                json.put("expectedPromptLength", expectedPromptLength);
                json.put("insertedPromptLength", insertedPromptLength);
                json.put("promptInsertionMethod", promptInsertionMethod != null ? promptInsertionMethod : "");
                json.put("promptVerificationStatus", promptVerificationStatus != null ? promptVerificationStatus : "");
                json.put("generateButtonState", generateButtonState != null ? generateButtonState : "");
                json.put("generationConfirmationStatus", generationConfirmationStatus != null ? generationConfirmationStatus : "");
                json.put("flowAspectRatioStatus", flowAspectRatioStatus != null ? flowAspectRatioStatus : "");
                json.put("flowOutputQualityStatus", flowOutputQualityStatus != null ? flowOutputQualityStatus : "");
                json.put("attachmentCandidateCount", attachmentCandidateCount);
                json.put("composerThumbnailBounds", composerThumbnailBounds != null ? composerThumbnailBounds : "");
                json.put("attachmentVisualMatchScore", attachmentVisualMatchScore != null ? attachmentVisualMatchScore : "");
                json.put("attachmentIdentityEvidence", attachmentIdentityEvidence != null ? attachmentIdentityEvidence : "");
                json.put("uploadStabilizationStatus", uploadStabilizationStatus != null ? uploadStabilizationStatus : "");
                json.put("attachmentVerificationMethod", attachmentVerificationMethod != null ? attachmentVerificationMethod : "");
                json.put("attachmentVerificationFailureReason", attachmentVerificationFailureReason != null ? attachmentVerificationFailureReason : "");
                json.put("resumeRecoveryDecision", resumeRecoveryDecision != null ? resumeRecoveryDecision : "");
                json.put("screenshotDimensions", screenshotDimensions != null ? screenshotDimensions : "");
                json.put("displayDimensions", displayDimensions != null ? displayDimensions : "");
                json.put("coordinateTransform", coordinateTransform != null ? coordinateTransform : "");
                json.put("pickerIdentityEvidence", pickerIdentityEvidence != null ? pickerIdentityEvidence : "");
                json.put("verificationConfidence", verificationConfidence != null ? verificationConfidence : "");
                json.put("promptInsertionResult", promptInsertionResult != null ? promptInsertionResult : "");
                json.put("persistedCheckpoint", persistedCheckpoint != null ? persistedCheckpoint : "");
                json.put("actualAttachmentPresence", actualAttachmentPresence != null ? actualAttachmentPresence : "");
                json.put("actualAttachmentConfirmation", actualAttachmentConfirmation != null ? actualAttachmentConfirmation : "");
                json.put("checkpointReconciliation", checkpointReconciliation != null ? checkpointReconciliation : "");
                json.put("lastSuccessfulAction", lastSuccessfulAction != null ? lastSuccessfulAction : "");
                json.put("folderIdentity", folderIdentity != null ? folderIdentity : "");
                json.put("expectedMediaStoreInventory", expectedMediaStoreInventory != null ? expectedMediaStoreInventory : "");
                json.put("thumbnailBounds", thumbnailBounds != null ? thumbnailBounds : "");
                json.put("visualMatchScore", visualMatchScore != null ? visualMatchScore : "");
                json.put("selectionEvidence", selectionEvidence != null ? selectionEvidence : "");
                json.put("clickResult", clickResult != null ? clickResult : "");
                json.put("downloadCandidateCount", downloadCandidateCount);
                json.put("uniqueSha256Count", uniqueSha256Count);
                json.put("candidateRejectionReasons", candidateRejectionReasons != null ? candidateRejectionReasons : "");
                json.put("ambiguityRecoveryStatus", ambiguityRecoveryStatus != null ? ambiguityRecoveryStatus : "");
                json.put("freshBaselineStatus", freshBaselineStatus != null ? freshBaselineStatus : "");
                json.put("downloadRetryCount", downloadRetryCount);
                json.put("selectedCandidateEvidence", selectedCandidateEvidence != null ? selectedCandidateEvidence : "");
                json.put("diagnosticEventLog", diagnosticEventLog != null ? diagnosticEventLog : "");
                json.put("lastError", lastError != null ? lastError : "");
                json.put("nextAction", nextAction != null ? nextAction : "");
                json.put("updatedAtMs", updatedAtMs);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static LiveDiagnostics fromJson(JSONObject json) {
            LiveDiagnostics d = new LiveDiagnostics();
            if (json == null) {
                return d;
            }
            d.currentScene = json.optInt("currentScene", 0);
            d.totalScenes = json.optInt("totalScenes", 0);
            d.expectedTargetApp = json.optString("expectedTargetApp", "");
            d.resolvedTargetPackage = json.optString("resolvedTargetPackage", "");
            d.actualForegroundApp = json.optString("actualForegroundApp", "");
            d.currentUiScreen = json.optString("currentUiScreen", "");
            d.currentAction = json.optString("currentAction", "");
            d.imageGenerationStatus = json.optString("imageGenerationStatus", "");
            d.imageUploadStatus = json.optString("imageUploadStatus", "");
            d.promptSubmissionStatus = json.optString("promptSubmissionStatus", "");
            d.videoGenerationStatus = json.optString("videoGenerationStatus", "");
            d.downloadDetectionStatus = json.optString("downloadDetectionStatus", "");
            d.sceneCheckpoint = json.optString("sceneCheckpoint", "");
            d.clickedButtonLabel = json.optString("clickedButtonLabel", "");
            d.clickedResourceId = json.optString("clickedResourceId", "");
            d.clickCoordinates = json.optString("clickCoordinates", "");
            d.downloadConfirmation = json.optString("downloadConfirmation", "");
            d.mediaStoreQuerySummary = json.optString("mediaStoreQuerySummary", "");
            d.checkpointAgeMs = json.optLong("checkpointAgeMs", 0L);
            d.retryCount = json.optInt("retryCount", 0);
            d.verifiedImageCount = json.optInt("verifiedImageCount", 0);
            d.verifiedClipCount = json.optInt("verifiedClipCount", 0);
            d.originalSceneImageUri = json.optString("originalSceneImageUri", "");
            d.publishedMediaStoreUri = json.optString("publishedMediaStoreUri", "");
            d.publishedFilename = json.optString("publishedFilename", "");
            d.publishedFolder = json.optString("publishedFolder", "");
            d.sourceSha256 = json.optString("sourceSha256", "");
            d.publishedSha256 = json.optString("publishedSha256", "");
            d.mediaStorePublishStatus = json.optString("mediaStorePublishStatus", "");
            d.pickerCurrentTab = json.optString("pickerCurrentTab", "");
            d.pickerSearchStrategy = json.optString("pickerSearchStrategy", "");
            d.matchedThumbnailCount = json.optInt("matchedThumbnailCount", 0);
            d.deduplicatedCandidateCount = json.optInt("deduplicatedCandidateCount", 0);
            d.imageMatchMethod = json.optString("imageMatchMethod", "");
            d.imageSelectionStatus = json.optString("imageSelectionStatus", "");
            d.attachmentVerificationStatus = json.optString("attachmentVerificationStatus", "");
            d.recoveryAttempt = json.optInt("recoveryAttempt", 0);
            d.nextAutomaticAction = json.optString("nextAutomaticAction", "");
            d.uriReadable = json.optString("uriReadable", "");
            d.decodedImageDimensions = json.optString("decodedImageDimensions", "");
            d.originalMimeType = json.optString("originalMimeType", "");
            d.convertedMimeType = json.optString("convertedMimeType", "");
            d.jpegFallbackUri = json.optString("jpegFallbackUri", "");
            d.mediaStoreIndexingStatus = json.optString("mediaStoreIndexingStatus", "");
            d.actualPickerScreen = json.optString("actualPickerScreen", "");
            d.searchSubmissionStatus = json.optString("searchSubmissionStatus", "");
            d.keyboardState = json.optString("keyboardState", "");
            d.collectionVisibility = json.optString("collectionVisibility", "");
            d.directIntentStatus = json.optString("directIntentStatus", "");
            d.collectionsRootDetected = json.optString("collectionsRootDetected", "");
            d.fromThisDeviceDetected = json.optString("fromThisDeviceDetected", "");
            d.folderNavigationStatus = json.optString("folderNavigationStatus", "");
            d.visibleAlbumNames = json.optString("visibleAlbumNames", "");
            d.duplicateCandidateCount = json.optInt("duplicateCandidateCount", 0);
            d.lastSuccessfulUiTransition = json.optString("lastSuccessfulUiTransition", "");
            d.idleTimeMs = json.optLong("idleTimeMs", 0L);
            d.watchdogRecoveryStatus = json.optString("watchdogRecoveryStatus", "");
            d.promptFieldDetectionStatus = json.optString("promptFieldDetectionStatus", "");
            d.promptFocusStatus = json.optString("promptFocusStatus", "");
            d.expectedPromptLength = json.optInt("expectedPromptLength", 0);
            d.insertedPromptLength = json.optInt("insertedPromptLength", 0);
            d.promptInsertionMethod = json.optString("promptInsertionMethod", "");
            d.promptVerificationStatus = json.optString("promptVerificationStatus", "");
            d.generateButtonState = json.optString("generateButtonState", "");
            d.generationConfirmationStatus = json.optString("generationConfirmationStatus", "");
            d.flowAspectRatioStatus = json.optString("flowAspectRatioStatus", "");
            d.flowOutputQualityStatus = json.optString("flowOutputQualityStatus", "");
            d.attachmentCandidateCount = json.optInt("attachmentCandidateCount", 0);
            d.composerThumbnailBounds = json.optString("composerThumbnailBounds", "");
            d.attachmentVisualMatchScore = json.optString("attachmentVisualMatchScore", "");
            d.attachmentIdentityEvidence = json.optString("attachmentIdentityEvidence", "");
            d.uploadStabilizationStatus = json.optString("uploadStabilizationStatus", "");
            d.attachmentVerificationMethod = json.optString("attachmentVerificationMethod", "");
            d.attachmentVerificationFailureReason = json.optString("attachmentVerificationFailureReason", "");
            d.resumeRecoveryDecision = json.optString("resumeRecoveryDecision", "");
            d.screenshotDimensions = json.optString("screenshotDimensions", "");
            d.displayDimensions = json.optString("displayDimensions", "");
            d.coordinateTransform = json.optString("coordinateTransform", "");
            d.pickerIdentityEvidence = json.optString("pickerIdentityEvidence", "");
            d.verificationConfidence = json.optString("verificationConfidence", "");
            d.promptInsertionResult = json.optString("promptInsertionResult", "");
            d.persistedCheckpoint = json.optString("persistedCheckpoint", "");
            d.actualAttachmentPresence = json.optString("actualAttachmentPresence", "");
            d.actualAttachmentConfirmation = json.optString("actualAttachmentConfirmation", "");
            d.checkpointReconciliation = json.optString("checkpointReconciliation", "");
            d.lastSuccessfulAction = json.optString("lastSuccessfulAction", "");
            d.folderIdentity = json.optString("folderIdentity", "");
            d.expectedMediaStoreInventory = json.optString("expectedMediaStoreInventory", "");
            d.thumbnailBounds = json.optString("thumbnailBounds", "");
            d.visualMatchScore = json.optString("visualMatchScore", "");
            d.selectionEvidence = json.optString("selectionEvidence", "");
            d.clickResult = json.optString("clickResult", "");
            d.downloadCandidateCount = json.optInt("downloadCandidateCount", 0);
            d.uniqueSha256Count = json.optInt("uniqueSha256Count", 0);
            d.candidateRejectionReasons = json.optString("candidateRejectionReasons", "");
            d.ambiguityRecoveryStatus = json.optString("ambiguityRecoveryStatus", "");
            d.freshBaselineStatus = json.optString("freshBaselineStatus", "");
            d.downloadRetryCount = json.optInt("downloadRetryCount", 0);
            d.selectedCandidateEvidence = json.optString("selectedCandidateEvidence", "");
            d.diagnosticEventLog = json.optString("diagnosticEventLog", "");
            d.lastError = json.optString("lastError", "");
            d.nextAction = json.optString("nextAction", "");
            d.updatedAtMs = json.optLong("updatedAtMs", 0L);
            return d;
        }
    }

    public static final class TaskRecord {
        public final String taskId;
        public final String taskName;
        public final String taskType;
        public final String projectId;
        public TaskState state;
        public int currentStepIndex;
        public int progressPercent;
        public String statusMessage;
        public String lastError;
        public int retryCount;
        public String waitingReason;
        public String waitingActionHint;
        public final List<TaskStepRecord> steps;
        public final List<String> history;
        public final long createdAtMs;
        public long updatedAtMs;
        public LiveDiagnostics liveDiagnostics;
        public final Map<String, LiveDiagnostics> stepDiagnosticsHistory;

        public TaskRecord(
            String taskId,
            String taskName,
            String taskType,
            String projectId,
            TaskState state,
            int currentStepIndex,
            int progressPercent,
            String statusMessage,
            String lastError,
            int retryCount,
            String waitingReason,
            String waitingActionHint,
            List<TaskStepRecord> steps,
            List<String> history,
            long createdAtMs,
            long updatedAtMs
        ) {
            this(
                taskId, taskName, taskType, projectId, state, currentStepIndex, progressPercent,
                statusMessage, lastError, retryCount, waitingReason, waitingActionHint,
                steps, history, createdAtMs, updatedAtMs, null, null
            );
        }

        public TaskRecord(
            String taskId,
            String taskName,
            String taskType,
            String projectId,
            TaskState state,
            int currentStepIndex,
            int progressPercent,
            String statusMessage,
            String lastError,
            int retryCount,
            String waitingReason,
            String waitingActionHint,
            List<TaskStepRecord> steps,
            List<String> history,
            long createdAtMs,
            long updatedAtMs,
            LiveDiagnostics liveDiagnostics
        ) {
            this(
                taskId, taskName, taskType, projectId, state, currentStepIndex, progressPercent,
                statusMessage, lastError, retryCount, waitingReason, waitingActionHint,
                steps, history, createdAtMs, updatedAtMs, liveDiagnostics, null
            );
        }

        public TaskRecord(
            String taskId,
            String taskName,
            String taskType,
            String projectId,
            TaskState state,
            int currentStepIndex,
            int progressPercent,
            String statusMessage,
            String lastError,
            int retryCount,
            String waitingReason,
            String waitingActionHint,
            List<TaskStepRecord> steps,
            List<String> history,
            long createdAtMs,
            long updatedAtMs,
            LiveDiagnostics liveDiagnostics,
            Map<String, LiveDiagnostics> stepDiagnosticsHistory
        ) {
            this.taskId = taskId;
            this.taskName = taskName;
            this.taskType = taskType;
            this.projectId = projectId != null ? projectId : ProjectRepository.DEFAULT_PROJECT_ID;
            this.state = state != null ? state : TaskState.QUEUED;
            this.currentStepIndex = currentStepIndex;
            this.progressPercent = progressPercent;
            this.statusMessage = statusMessage != null ? statusMessage : "";
            this.lastError = lastError != null ? lastError : "";
            this.retryCount = retryCount;
            this.waitingReason = waitingReason != null ? waitingReason : "";
            this.waitingActionHint = waitingActionHint != null ? waitingActionHint : "";
            this.steps = steps != null ? new ArrayList<>(steps) : new ArrayList<>();
            this.history = history != null ? new ArrayList<>(history) : new ArrayList<>();
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
            this.liveDiagnostics = liveDiagnostics != null ? liveDiagnostics.copy() : new LiveDiagnostics();
            this.stepDiagnosticsHistory = new LinkedHashMap<>();
            if (stepDiagnosticsHistory != null) {
                for (Map.Entry<String, LiveDiagnostics> entry : stepDiagnosticsHistory.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        this.stepDiagnosticsHistory.put(entry.getKey(), entry.getValue().copy());
                    }
                }
            }
        }

        public TaskStepRecord getCurrentStep() {
            if (currentStepIndex >= 0 && currentStepIndex < steps.size()) {
                return steps.get(currentStepIndex);
            }
            return null;
        }

        public void addHistory(String entry) {
            if (entry == null || entry.trim().isEmpty()) {
                return;
            }
            history.add(entry.trim());
            if (history.size() > 60) {
                history.remove(0);
            }
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("taskId", taskId);
                json.put("taskName", taskName);
                json.put("taskType", taskType);
                json.put("projectId", projectId);
                json.put("state", state.name());
                json.put("currentStepIndex", currentStepIndex);
                json.put("progressPercent", progressPercent);
                json.put("statusMessage", statusMessage);
                json.put("lastError", lastError);
                json.put("retryCount", retryCount);
                json.put("waitingReason", waitingReason);
                json.put("waitingActionHint", waitingActionHint);
                json.put("createdAtMs", createdAtMs);
                json.put("updatedAtMs", updatedAtMs);
                if (liveDiagnostics != null) {
                    json.put("liveDiagnostics", liveDiagnostics.toJson());
                }
                if (!stepDiagnosticsHistory.isEmpty()) {
                    JSONObject histMap = new JSONObject();
                    for (Map.Entry<String, LiveDiagnostics> entry : stepDiagnosticsHistory.entrySet()) {
                        if (entry.getKey() != null && entry.getValue() != null) {
                            histMap.put(entry.getKey(), entry.getValue().toJson());
                        }
                    }
                    json.put("stepDiagnosticsHistory", histMap);
                }

                JSONArray stepsArr = new JSONArray();
                for (TaskStepRecord step : steps) {
                    stepsArr.put(step.toJson());
                }
                json.put("steps", stepsArr);

                JSONArray historyArr = new JSONArray();
                for (String item : history) {
                    historyArr.put(item);
                }
                json.put("history", historyArr);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static TaskRecord fromJson(JSONObject json) {
            if (json == null) {
                return null;
            }
            TaskState parsedState = TaskState.QUEUED;
            try {
                parsedState = TaskState.valueOf(json.optString("state", TaskState.QUEUED.name()));
            } catch (IllegalArgumentException ignored) {
            }

            List<TaskStepRecord> steps = new ArrayList<>();
            JSONArray stepsArr = json.optJSONArray("steps");
            if (stepsArr != null) {
                for (int i = 0; i < stepsArr.length(); i++) {
                    TaskStepRecord step = TaskStepRecord.fromJson(stepsArr.optJSONObject(i));
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }

            List<String> history = new ArrayList<>();
            JSONArray historyArr = json.optJSONArray("history");
            if (historyArr != null) {
                for (int i = 0; i < historyArr.length(); i++) {
                    String item = historyArr.optString(i, "");
                    if (!item.isEmpty()) {
                        history.add(item);
                    }
                }
            }

            Map<String, LiveDiagnostics> stepDiagHistory = new LinkedHashMap<>();
            JSONObject stepDiagJson = json.optJSONObject("stepDiagnosticsHistory");
            if (stepDiagJson != null) {
                Iterator<String> keys = stepDiagJson.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject val = stepDiagJson.optJSONObject(key);
                    if (key != null && val != null) {
                        stepDiagHistory.put(key, LiveDiagnostics.fromJson(val));
                    }
                }
            }

            return new TaskRecord(
                json.optString("taskId", ""),
                json.optString("taskName", ""),
                json.optString("taskType", "YOUTUBE_PRODUCTION"),
                json.optString("projectId", ProjectRepository.DEFAULT_PROJECT_ID),
                parsedState,
                json.optInt("currentStepIndex", 0),
                json.optInt("progressPercent", 0),
                json.optString("statusMessage", ""),
                json.optString("lastError", ""),
                json.optInt("retryCount", 0),
                json.optString("waitingReason", ""),
                json.optString("waitingActionHint", ""),
                steps,
                history,
                json.optLong("createdAtMs", 0L),
                json.optLong("updatedAtMs", 0L),
                LiveDiagnostics.fromJson(json.optJSONObject("liveDiagnostics")),
                stepDiagHistory
            );
        }
    }

    public static final class TaskSnapshot {
        public final TaskRecord currentTask;
        public final List<TaskRecord> queuedTasks;
        public final List<TaskRecord> recentHistory;

        public TaskSnapshot(
            TaskRecord currentTask,
            List<TaskRecord> queuedTasks,
            List<TaskRecord> recentHistory
        ) {
            this.currentTask = currentTask;
            this.queuedTasks = queuedTasks != null ? new ArrayList<>(queuedTasks) : new ArrayList<>();
            this.recentHistory = recentHistory != null ? new ArrayList<>(recentHistory) : new ArrayList<>();
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                if (currentTask != null) {
                    json.put("currentTask", currentTask.toJson());
                } else {
                    json.put("currentTask", JSONObject.NULL);
                }
                json.put("queueLength", queuedTasks.size());

                JSONArray qArr = new JSONArray();
                for (TaskRecord t : queuedTasks) {
                    qArr.put(t.toJson());
                }
                json.put("queuedTasks", qArr);

                JSONArray hArr = new JSONArray();
                for (TaskRecord t : recentHistory) {
                    hArr.put(t.toJson());
                }
                json.put("recentHistory", hArr);
            } catch (JSONException ignored) {
            }
            return json;
        }
    }
}

