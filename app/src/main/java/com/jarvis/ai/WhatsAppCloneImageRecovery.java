package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Pure-Java V1548 state machine, persisted checkpoint reconciliation, current-scene image card
 * selector, bounded auto-scroll planner, Android 16 inset-safe tap coordinate calculator, and
 * viewer verification helper for WhatsApp Clone Meta AI automatic image recovery.
 *
 * Strictly privacy-safe: never logs private chat contents or unrelated conversation titles.
 * Never resends an already-submitted prompt, never taps an old scene image or unrelated card.
 */
final class WhatsAppCloneImageRecovery {

    // ---- Mandatory V1548 LIVE Activity diagnostic events ----
    static final String EVENT_IMAGE_RECOVERY_STARTED = "IMAGE_RECOVERY_STARTED";
    static final String EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED = "CURRENT_PROMPT_ANCHOR_VERIFIED";
    static final String EVENT_IMAGE_CARD_SEARCH_STARTED = "IMAGE_CARD_SEARCH_STARTED";
    static final String EVENT_IMAGE_CARD_NOT_VISIBLE = "IMAGE_CARD_NOT_VISIBLE";
    static final String EVENT_IMAGE_AUTO_SCROLL = "IMAGE_AUTO_SCROLL";
    static final String EVENT_IMAGE_CARD_VERIFIED = "IMAGE_CARD_VERIFIED";
    static final String EVENT_IMAGE_TAP_ATTEMPTED = "IMAGE_TAP_ATTEMPTED";
    static final String EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT = "IMAGE_ACCESSIBILITY_CLICK_RESULT";
    static final String EVENT_IMAGE_GESTURE_TAP_RESULT = "IMAGE_GESTURE_TAP_RESULT";
    static final String EVENT_IMAGE_VIEWER_VERIFIED = "IMAGE_VIEWER_VERIFIED";
    static final String EVENT_IMAGE_DOWNLOAD_CONFIRMED = "IMAGE_DOWNLOAD_CONFIRMED";
    static final String EVENT_IMAGE_SHA256_VERIFIED = "IMAGE_SHA256_VERIFIED";
    static final String EVENT_NEXT_SCENE_STARTED = "NEXT_SCENE_STARTED";

    // Explicit failure / progression codes (never hide real progress or failure behind WHATSAPP_CLONE_AUTO_ACTIVE).
    static final String REASON_IMAGE_RECOVERY_IN_PROGRESS = "IMAGE_RECOVERY_IN_PROGRESS";
    static final String REASON_IMAGE_CARD_NOT_VISIBLE = "IMAGE_CARD_NOT_VISIBLE";
    static final String REASON_IMAGE_VIEWER_NOT_OPENED = "IMAGE_VIEWER_NOT_OPENED";
    static final String REASON_IMAGE_TAP_FAILED = "IMAGE_TAP_FAILED";
    static final String REASON_AMBIGUOUS_IMAGE_CARDS = "AMBIGUOUS_IMAGE_CARDS";

    // ---- Durable workflowArtifacts keys ----
    static final String KEY_SCENE_CHECKPOINT = "whatsappCloneSceneCheckpoint";
    static final String KEY_SUBMITTED_SCENE = "whatsappCloneSubmittedScene";
    static final String KEY_SUBMITTED_PROMPT_HASH = "whatsappCloneSubmittedPromptHash";
    static final String KEY_SUBMITTED_AT_MS = "whatsappCloneSubmittedAtMs";
    static final String KEY_LAST_RECOVERY_STAGE = "whatsappCloneLastRecoveryStage";
    static final String KEY_LAST_RECOVERY_ERROR = "whatsappCloneLastRecoveryError";
    static final String KEY_ATTEMPT_SCENE = "whatsappCloneAutoSendScene";

    static final int MAX_SCROLL_ATTEMPTS = 6;
    static final int MAX_TAP_ATTEMPTS_PER_CARD = 3;
    static final int MAX_DOWNLOAD_RETRIES = 2;

    // Explicit V1550 strict-sequence blocking reasons.
    static final String REASON_PREVIOUS_IMAGE_NOT_VERIFIED = "PREVIOUS_IMAGE_NOT_VERIFIED";
    static final String REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING = "NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING";
    static final String REASON_CURRENT_SCENE_ALREADY_SUBMITTED = "CURRENT_SCENE_ALREADY_SUBMITTED";
    static final String REASON_IMAGE_FILE_OR_SHA256_INVALID = "IMAGE_FILE_OR_SHA256_INVALID";

    // Explicit V1552 automatic viewer Back & next-scene continuation events/constants.
    static final String EVENT_VIEWER_BACK_PRESSED = "VIEWER_BACK_PRESSED";
    static final String EVENT_CHAT_RETURN_VERIFIED = "CHAT_RETURN_VERIFIED";
    static final String REASON_RETURN_CHAT_NOT_VERIFIED = "RETURN_CHAT_NOT_VERIFIED";
    static final int MAX_AUTO_BACK_ATTEMPTS = 1;

    // Explicit V1553 keyboard dismiss, scroll-to-bottom FAB, partial-image & chat-recovery constants.
    static final String EVENT_KEYBOARD_OPEN_DETECTED = "KEYBOARD_OPEN_DETECTED";
    static final String EVENT_KEYBOARD_DISMISS_ATTEMPTED = "KEYBOARD_DISMISS_ATTEMPTED";
    static final String EVENT_KEYBOARD_DISMISSED = "KEYBOARD_DISMISSED";
    static final String EVENT_SCROLL_TO_BOTTOM_FOUND = "SCROLL_TO_BOTTOM_FOUND";
    static final String EVENT_SCROLL_TO_BOTTOM_CLICKED = "SCROLL_TO_BOTTOM_CLICKED";
    static final String EVENT_PARTIAL_IMAGE_DETECTED = "PARTIAL_IMAGE_DETECTED";
    static final String EVENT_CHAT_RECOVERED_FROM_CHATS = "CHAT_RECOVERED_FROM_CHATS";
    static final String REASON_KEYBOARD_DISMISS_FAILED = "KEYBOARD_DISMISS_FAILED";
    static final int MAX_KEYBOARD_DISMISS_ATTEMPTS = 2;
    static final int MAX_SCROLL_BOTTOM_CLICKS = 2;
    static final int MAX_CHAT_RECOVERY_ATTEMPTS = 2;

    // Explicit V1554 Android 16 navigation-bar keyboard-hide down-arrow events.
    static final String EVENT_KEYBOARD_HIDE_ARROW_FOUND = "KEYBOARD_HIDE_ARROW_FOUND";
    static final String EVENT_KEYBOARD_HIDE_ARROW_TAPPED = "KEYBOARD_HIDE_ARROW_TAPPED";
    static final String EVENT_KEYBOARD_VERIFIED_CLOSED = "KEYBOARD_VERIFIED_CLOSED";

    static final class KeyboardState {
        final boolean open;
        final boolean imeWindowVisible;
        final boolean navHideArrowVisible;
        final boolean composerLifted;
        final boolean windowShrunk;
        final String signalSummary;

        KeyboardState(
            boolean open,
            boolean imeWindowVisible,
            boolean navHideArrowVisible,
            boolean composerLifted,
            boolean windowShrunk,
            String signalSummary
        ) {
            this.open = open;
            this.imeWindowVisible = imeWindowVisible;
            this.navHideArrowVisible = navHideArrowVisible;
            this.composerLifted = composerLifted;
            this.windowShrunk = windowShrunk;
            this.signalSummary = signalSummary != null ? signalSummary : "";
        }
    }

    enum RecoveryNavAction {
        NONE,
        DISMISS_KEYBOARD,
        TAP_SCROLL_TO_BOTTOM,
        SCROLL_FORWARD,
        EXHAUSTED
    }

    static final class FillSendDecision {
        final boolean allowed;
        final String reason;
        final String detail;

        FillSendDecision(boolean allowed, String reason, String detail) {
            this.allowed = allowed;
            this.reason = reason != null ? reason : "";
            this.detail = detail != null ? detail : "";
        }
    }

    enum State {
        PROMPT_SUBMISSION_VERIFIED,
        IMAGE_SEARCH,
        IMAGE_CARD_VERIFIED,
        IMAGE_TAP,
        VIEWER_VERIFIED,
        DOWNLOAD,
        FILE_VERIFIED,
        SCENE_COMPLETED,
        NEXT_SCENE
    }

    enum ScrollDecision {
        NONE,
        SCROLL_FORWARD,
        SCROLL_BACKWARD,
        EXHAUSTED
    }

    enum MatchSource {
        ACCESSIBILITY_NODE,
        ACCESSIBILITY_CONTAINER,
        SCREENSHOT_ASSISTED,
        NONE
    }

    static final class CardNode {
        final int index;
        final String className;
        final String viewId;
        final String contentDesc;
        final String text;
        final boolean clickable;
        final boolean enabled;
        final boolean visible;
        final boolean editable;
        final boolean scrollable;
        final int left;
        final int top;
        final int right;
        final int bottom;
        final int clickableTargetIndex;

        CardNode(
            int index,
            String className,
            String viewId,
            String contentDesc,
            String text,
            boolean clickable,
            boolean enabled,
            boolean visible,
            boolean editable,
            boolean scrollable,
            int left,
            int top,
            int right,
            int bottom,
            int clickableTargetIndex
        ) {
            this.index = index;
            this.className = className != null ? className : "";
            this.viewId = viewId != null ? viewId : "";
            this.contentDesc = contentDesc != null ? contentDesc : "";
            this.text = text != null ? text : "";
            this.clickable = clickable;
            this.enabled = enabled;
            this.visible = visible;
            this.editable = editable;
            this.scrollable = scrollable;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.clickableTargetIndex = clickableTargetIndex;
        }

        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        int centerX() { return (left + right) / 2; }
        int centerY() { return (top + bottom) / 2; }
        String boundsString() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }
    }

    static final class ImageSelection {
        final boolean found;
        final boolean ambiguous;
        final CardNode card;
        final MatchSource source;
        final int tapX;
        final int tapY;
        final String coordMode;
        final String reason;
        final int rejectedCount;

        ImageSelection(
            boolean found,
            boolean ambiguous,
            CardNode card,
            MatchSource source,
            int tapX,
            int tapY,
            String coordMode,
            String reason,
            int rejectedCount
        ) {
            this.found = found;
            this.ambiguous = ambiguous;
            this.card = card;
            this.source = source != null ? source : MatchSource.NONE;
            this.tapX = tapX;
            this.tapY = tapY;
            this.coordMode = coordMode != null ? coordMode : "";
            this.reason = reason != null ? reason : "";
            this.rejectedCount = rejectedCount;
        }

        String summary() {
            if (found && card != null) {
                return "FOUND(" + source.name() + ",bounds=" + card.boundsString()
                    + ",tap=" + tapX + "," + tapY + ",coord=" + coordMode
                    + ",rejected=" + rejectedCount + ")";
            }
            return "NOT_FOUND(" + reason + ",rejected=" + rejectedCount + ")";
        }
    }

    static final class SafeTapPoint {
        final boolean valid;
        final int x;
        final int y;
        final String coordMode;
        final String reason;

        SafeTapPoint(boolean valid, int x, int y, String coordMode, String reason) {
            this.valid = valid;
            this.x = x;
            this.y = y;
            this.coordMode = coordMode != null ? coordMode : "";
            this.reason = reason != null ? reason : "";
        }
    }

    private WhatsAppCloneImageRecovery() {}

    /**
     * Atomically records verified prompt submission inside workflowArtifacts so stale
     * PROMPT_PENDING never returns after process restart, callback loss, or APK upgrade.
     */
    static void applySubmissionCheckpoint(
        JSONObject artifacts,
        int scene,
        String promptHash,
        long nowMs,
        String stage
    ) {
        if (artifacts == null || scene <= 0) return;
        try {
            artifacts.put(KEY_SUBMITTED_SCENE, scene);
            if (promptHash != null && !promptHash.isEmpty()) {
                artifacts.put(KEY_SUBMITTED_PROMPT_HASH, promptHash);
            }
            if (artifacts.optLong(KEY_SUBMITTED_AT_MS, 0L) <= 0L) {
                artifacts.put(KEY_SUBMITTED_AT_MS, nowMs > 0L ? nowMs : System.currentTimeMillis());
            }
            artifacts.put(KEY_ATTEMPT_SCENE, scene);
            String cur = artifacts.optString(KEY_SCENE_CHECKPOINT, "");
            if (!MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED.equals(cur)
                && !MetaAiStepAutomation.CHECKPOINT_IMAGE_DOWNLOADED.equals(cur)
                && !MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING.equals(cur)
                && !MetaAiStepAutomation.CHECKPOINT_IMAGE_READY.equals(cur)) {
                artifacts.put(KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED);
            }
            if (stage != null && !stage.isEmpty()) {
                artifacts.put(KEY_LAST_RECOVERY_STAGE, stage);
            }
            artifacts.put(KEY_LAST_RECOVERY_ERROR, "");
        } catch (Exception ignored) {}
    }

    static void applyRecoveryCheckpoint(JSONObject artifacts, int scene, String checkpoint, String stage, String error) {
        if (artifacts == null || scene <= 0) return;
        try {
            if (checkpoint != null && !checkpoint.isEmpty()) {
                artifacts.put(KEY_SCENE_CHECKPOINT, checkpoint);
            }
            if (stage != null && !stage.isEmpty()) {
                artifacts.put(KEY_LAST_RECOVERY_STAGE, stage);
            }
            artifacts.put(KEY_LAST_RECOVERY_ERROR, error != null ? error : "");
        } catch (Exception ignored) {}
    }

    static void applySceneVerifiedCheckpoint(JSONObject artifacts, int scene, String sha256) {
        if (artifacts == null || scene <= 0) return;
        try {
            artifacts.put(KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED);
            artifacts.put(KEY_SUBMITTED_SCENE, scene);
            artifacts.put(KEY_LAST_RECOVERY_STAGE, EVENT_IMAGE_SHA256_VERIFIED);
            artifacts.put(KEY_LAST_RECOVERY_ERROR, "");
            if (sha256 != null && !sha256.isEmpty()) {
                artifacts.put("whatsappCloneLastVerifiedSha256", sha256);
            }
        } catch (Exception ignored) {}
    }

    /**
     * Reconciles durable checkpoint state against verified images and live stage evidence.
     * Upgrades stale PROMPT_PENDING immediately when submission was already verified for this scene.
     */
    static String resolveEffectiveCheckpoint(
        int scene,
        String expectedPromptHash,
        int verifiedImagesCount,
        JSONObject artifacts,
        String liveStage
    ) {
        if (verifiedImagesCount >= scene && scene > 0) {
            return MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED;
        }
        String persisted = artifacts != null ? artifacts.optString(KEY_SCENE_CHECKPOINT, "") : "";
        int submittedScene = artifacts != null ? artifacts.optInt(KEY_SUBMITTED_SCENE, 0) : 0;
        int attemptedScene = artifacts != null ? artifacts.optInt(KEY_ATTEMPT_SCENE, 0) : 0;
        String submittedHash = artifacts != null ? artifacts.optString(KEY_SUBMITTED_PROMPT_HASH, "") : "";

        boolean hashCompatible = expectedPromptHash == null || expectedPromptHash.isEmpty()
            || submittedHash.isEmpty() || expectedPromptHash.equals(submittedHash);
        boolean persistedSubmitted = (submittedScene == scene && hashCompatible) || attemptedScene == scene;

        // Live stage always advances forward (never regress to PROMPT_PENDING while recovering!).
        if (EVENT_IMAGE_SHA256_VERIFIED.equals(liveStage) || WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED;
        }
        if (EVENT_IMAGE_DOWNLOAD_CONFIRMED.equals(liveStage) || WhatsAppCloneSceneAssist.STAGE_IMAGE_DOWNLOADED.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_IMAGE_DOWNLOADED;
        }
        if (EVENT_IMAGE_VIEWER_VERIFIED.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING;
        }
        if (EVENT_IMAGE_CARD_VERIFIED.equals(liveStage)
            || EVENT_IMAGE_TAP_ATTEMPTED.equals(liveStage)
            || EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT.equals(liveStage)
            || EVENT_IMAGE_GESTURE_TAP_RESULT.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_IMAGE_READY;
        }
        if (EVENT_IMAGE_RECOVERY_STARTED.equals(liveStage)
            || EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED.equals(liveStage)
            || EVENT_IMAGE_CARD_SEARCH_STARTED.equals(liveStage)
            || EVENT_IMAGE_CARD_NOT_VISIBLE.equals(liveStage)
            || EVENT_IMAGE_AUTO_SCROLL.equals(liveStage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_GENERATING.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING;
        }
        if (WhatsAppCloneSceneAssist.STAGE_SEND_SUBMISSION_VERIFIED.equals(liveStage)) {
            return MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED;
        }

        if (persistedSubmitted) {
            if (MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING.equals(persisted) || persisted.isEmpty()) {
                return MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED;
            }
            return persisted;
        }
        return MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING;
    }

    /** Returns true if the scene prompt was already durably submitted and must NEVER be resent. */
    static boolean hasPersistedSubmissionForScene(JSONObject artifacts, int scene, String expectedPromptHash) {
        if (artifacts == null || scene <= 0) return false;
        int submittedScene = artifacts.optInt(KEY_SUBMITTED_SCENE, 0);
        if (submittedScene != scene) return false;
        String storedHash = artifacts.optString(KEY_SUBMITTED_PROMPT_HASH, "");
        return expectedPromptHash == null || expectedPromptHash.isEmpty()
            || storedHash.isEmpty() || expectedPromptHash.equals(storedHash);
    }

    /**
     * V1550: Returns true if the scene has a durable submission, a persisted single-attempt send lock,
     * OR an active post-send recovery checkpoint (must recover image instead of filling/resending!).
     */
    static boolean hasPersistedAttemptOrSubmissionForScene(JSONObject artifacts, int scene, String expectedPromptHash) {
        if (artifacts == null || scene <= 0) return false;
        if (hasPersistedSubmissionForScene(artifacts, scene, expectedPromptHash)) return true;
        int attemptedScene = artifacts.optInt(KEY_ATTEMPT_SCENE, 0);
        if (attemptedScene == scene) return true;
        int submittedScene = artifacts.optInt(KEY_SUBMITTED_SCENE, 0);
        String ckpt = artifacts.optString(KEY_SCENE_CHECKPOINT, "");
        boolean activeCkpt = MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED.equals(ckpt)
            || MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING.equals(ckpt)
            || MetaAiStepAutomation.CHECKPOINT_IMAGE_READY.equals(ckpt)
            || MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING.equals(ckpt)
            || MetaAiStepAutomation.CHECKPOINT_IMAGE_DOWNLOADED.equals(ckpt);
        return activeCkpt && (submittedScene == scene || attemptedScene == scene);
    }

    /** Exact 64-hex SHA-256 validator. */
    static boolean isValidSha256Hex(String sha) {
        if (sha == null || sha.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = sha.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    /**
     * V1550 strict invariant: returns true ONLY when the composer holds text belonging to the NEXT
     * scene prompt (not the current scene prompt). If true while the current image is unverified,
     * JARVIS must NOT send it and must recover the current image first.
     */
    static boolean isComposerHoldingNextScenePrompt(String composerText, String currentPrompt, String nextPrompt) {
        if (composerText == null || nextPrompt == null) return false;
        String comp = WhatsAppComposerVerifier.normalizePromptText(composerText);
        String next = WhatsAppComposerVerifier.normalizePromptText(nextPrompt);
        String cur = currentPrompt == null ? "" : WhatsAppComposerVerifier.normalizePromptText(currentPrompt);
        if (comp.isEmpty() || next.isEmpty() || WhatsAppComposerVerifier.isPlaceholderLiteral(comp)) return false;
        if (!cur.isEmpty() && comp.equals(cur)) return false;
        if (comp.equals(next)) return true;
        if (comp.length() >= 48 && next.startsWith(comp) && (cur.isEmpty() || !cur.startsWith(comp))) {
            return true;
        }
        return comp.length() >= 48 && comp.startsWith(next.substring(0, Math.min(next.length(), 48)))
            && (cur.isEmpty() || !cur.startsWith(next.substring(0, Math.min(next.length(), 48))));
    }

    /**
     * Single unbypassable V1550 gate guarding EVERY prompt fill (ACTION_SET_TEXT) and Send.
     * Guarantees: IMAGE TAP -> DOWNLOAD -> SAVE -> VERIFY -> NEXT PROMPT.
     */
    static FillSendDecision canFillOrSendScenePrompt(
        int scene,
        int verifiedImagesCount,
        boolean prevSceneFileVerified,
        boolean prevSceneSha256Valid,
        boolean currentSceneSubmittedOrAttempted,
        boolean nextPromptInComposer
    ) {
        if (scene <= 0) {
            return new FillSendDecision(false, REASON_PREVIOUS_IMAGE_NOT_VERIFIED, "invalid_scene=" + scene);
        }
        if (verifiedImagesCount != scene - 1) {
            return new FillSendDecision(false, REASON_PREVIOUS_IMAGE_NOT_VERIFIED,
                "verified=" + verifiedImagesCount + ",expected=" + (scene - 1));
        }
        if (scene > 1 && (!prevSceneFileVerified || !prevSceneSha256Valid)) {
            return new FillSendDecision(false, REASON_IMAGE_FILE_OR_SHA256_INVALID,
                "prevScene=" + (scene - 1) + ",fileOk=" + prevSceneFileVerified + ",shaOk=" + prevSceneSha256Valid);
        }
        if (nextPromptInComposer) {
            return new FillSendDecision(false, REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING,
                "next_prompt_present_while_scene_" + scene + "_unverified");
        }
        if (currentSceneSubmittedOrAttempted) {
            return new FillSendDecision(false, REASON_CURRENT_SCENE_ALREADY_SUBMITTED,
                "scene_" + scene + "_already_submitted_recover_image_first");
        }
        return new FillSendDecision(true, "", "ready_for_scene_" + scene);
    }

    /** Validates that workflowArtifacts contains a complete verified record for {@code scene} matching disk evidence. */
    static boolean isSceneImageRecordVerified(JSONObject artifacts, int scene, boolean fileExists, long fileSizeBytes) {
        if (artifacts == null || scene <= 0 || !fileExists || fileSizeBytes <= 0L) return false;
        org.json.JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() < scene) return false;
        JSONObject target = null;
        for (int i = 0; i < images.length(); i++) {
            JSONObject obj = images.optJSONObject(i);
            if (obj != null && obj.optInt("sceneNumber", i + 1) == scene) {
                target = obj;
                break;
            }
        }
        if (target == null) return false;
        String filePath = target.optString("filePath", "").trim();
        String sha256 = target.optString("sha256", "").trim();
        return !filePath.isEmpty() && isValidSha256Hex(sha256);
    }

    /**
     * Pure-Java V1550 download retry policy:
     * Retries transient viewer/tap failures WITHOUT regenerating the prompt,
     * while never double-clicking Download after a Download tap was already dispatched.
     */
    static boolean shouldRetryDownload(String saverStatus, boolean downloadAlreadyTapped, int retriesDone, int maxRetries) {
        if (downloadAlreadyTapped || retriesDone >= maxRetries) return false;
        if (saverStatus == null || saverStatus.isEmpty()) return true;
        return !"VERIFIED".equals(saverStatus)
            && !"STOPPED".equals(saverStatus)
            && !"IMPORT_REQUIRED".equals(saverStatus)
            && !"DOWNLOAD_TAPPED".equals(saverStatus);
    }

    /**
     * Recognizes exact or WhatsApp-collapsed outgoing prompt bubbles while rejecting collisions
     * with neighboring scenes that share a common prefix.
     */
    static boolean isSubmittedPromptWithNeighbors(
        String prompt,
        CharSequence visible,
        String prevPrompt,
        String nextPrompt
    ) {
        if (visible == null || prompt == null) return false;
        if (WhatsAppCloneSceneAssist.isSubmittedPrompt(prompt, visible)) return true;
        String p = prompt.trim().replaceAll("\\s+", " ");
        String v = visible.toString().trim().replaceAll("\\s+", " ");
        if (p.isEmpty() || v.isEmpty()) return false;
        String suffix = v.toLowerCase(Locale.ROOT);
        String prefix = "";
        if (suffix.endsWith("read more")) {
            prefix = v.substring(0, v.length() - "read more".length()).trim().replaceFirst("(?:\\.\\.\\.|…)$", "").trim();
        } else if (v.endsWith("और पढ़ें")) {
            prefix = v.substring(0, v.length() - "और पढ़ें".length()).trim().replaceFirst("(?:\\.\\.\\.|…)$", "").trim();
        } else if (v.endsWith("…") || v.endsWith("...")) {
            prefix = v.replaceFirst("(?:\\.\\.\\.|…)$", "").trim();
        }
        if (prefix.length() < 70 || !p.startsWith(prefix)) return false;
        String prev = prevPrompt == null ? "" : prevPrompt.trim().replaceAll("\\s+", " ");
        String next = nextPrompt == null ? "" : nextPrompt.trim().replaceAll("\\s+", " ");
        if (!prev.isEmpty() && prev.startsWith(prefix)) return false;
        if (!next.isEmpty() && next.startsWith(prefix)) return false;
        return !prev.isEmpty() || !next.isEmpty();
    }

    /**
     * Returns true when a live stage represents an IN-PROGRESS automated image recovery step.
     * V1552: Completed stages (IMAGE_VERIFIED, IMAGE_SHA256_VERIFIED, NEXT_SCENE_STARTED) are
     * explicitly NOT active recovery so stale IMAGE_RECOVERY_IN_PROGRESS is never emitted!
     */
    static boolean isActiveRecoveryStage(String stage) {
        if (stage == null || stage.isEmpty()) return false;
        return EVENT_IMAGE_RECOVERY_STARTED.equals(stage)
            || EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED.equals(stage)
            || EVENT_IMAGE_CARD_SEARCH_STARTED.equals(stage)
            || EVENT_IMAGE_CARD_NOT_VISIBLE.equals(stage)
            || EVENT_IMAGE_AUTO_SCROLL.equals(stage)
            || EVENT_IMAGE_CARD_VERIFIED.equals(stage)
            || EVENT_IMAGE_TAP_ATTEMPTED.equals(stage)
            || EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT.equals(stage)
            || EVENT_IMAGE_GESTURE_TAP_RESULT.equals(stage)
            || EVENT_IMAGE_VIEWER_VERIFIED.equals(stage)
            || EVENT_IMAGE_DOWNLOAD_CONFIRMED.equals(stage)
            || WhatsAppCloneSceneAssist.STAGE_SEND_SUBMISSION_VERIFIED.equals(stage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_GENERATING.equals(stage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_DOWNLOADED.equals(stage);
    }

    static boolean isCompletedRecoveryStage(String stage) {
        if (stage == null || stage.isEmpty()) return false;
        return EVENT_IMAGE_SHA256_VERIFIED.equals(stage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED.equals(stage)
            || "SCENE_COMPLETED".equals(stage)
            || "ALL_IMAGES_VERIFIED".equals(stage)
            || EVENT_NEXT_SCENE_STARTED.equals(stage);
    }

    /**
     * V1552: Returns true when a stale IMAGE_RECOVERY_IN_PROGRESS / IMAGE_VIEWER_VERIFIED status
     * must be cleared because the scene image is already verified on disk and the saver is done.
     */
    static boolean shouldClearStaleRecoveryStatus(
        int currentScene,
        int verifiedImagesCount,
        boolean prevSceneFileVerified,
        String lastStage,
        boolean saverRunning
    ) {
        if (saverRunning || currentScene <= 0) return false;
        boolean currentOrPrevVerified = verifiedImagesCount >= currentScene
            || (currentScene > 1 && verifiedImagesCount >= currentScene - 1 && prevSceneFileVerified);
        if (!currentOrPrevVerified) return false;
        return REASON_IMAGE_RECOVERY_IN_PROGRESS.equals(lastStage)
            || EVENT_IMAGE_VIEWER_VERIFIED.equals(lastStage)
            || EVENT_IMAGE_SHA256_VERIFIED.equals(lastStage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED.equals(lastStage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_DOWNLOADED.equals(lastStage)
            || "VIEWER_VERIFIED".equals(lastStage)
            || "FILE_VERIFIED".equals(lastStage)
            || "SCENE_COMPLETED".equals(lastStage);
    }

    /**
     * V1552 strict single-Back policy: press Back AT MOST ONCE strictly when a verified saved image
     * is sitting in the fullscreen viewer (NEVER when the Meta AI chat composer is already visible).
     */
    static boolean shouldAutoPressBackFromViewer(
        boolean sceneFileVerified,
        boolean viewerVisible,
        boolean chatComposerVisible,
        int backAttemptsDone,
        int maxBackAttempts
    ) {
        return sceneFileVerified
            && viewerVisible
            && !chatComposerVisible
            && backAttemptsDone >= 0
            && backAttemptsDone < Math.max(0, maxBackAttempts);
    }

    /**
     * V1552 strict continuation gate: advance to next scene ONLY after the saved file is verified,
     * the fullscreen viewer is closed, and the genuine Meta AI chat + composer are visible again.
     */
    static boolean shouldContinueToNextScene(
        int savedScene,
        int totalScenes,
        int verifiedCount,
        boolean savedFileVerified,
        boolean viewerClosed,
        boolean chatComposerVerified,
        boolean cancelled
    ) {
        return !cancelled
            && savedScene > 0
            && totalScenes > savedScene
            && verifiedCount >= savedScene
            && savedFileVerified
            && viewerClosed
            && chatComposerVerified;
    }

    /** True if a node looks like a WhatsApp Meta AI generated-image card (generic View, ImageView, or media container). */
    static boolean isPotentialImageCardNode(CardNode n, int winW, int winH, int headerBottom, int composerTop) {
        if (n == null || !n.visible || n.editable || n.scrollable) return false;
        if (winW <= 0 || winH <= 0) return false;
        int w = n.width();
        int h = n.height();
        // Reject tiny icons, avatars, badges, timestamps, and giant list containers.
        if (w < Math.round(winW * 0.40f) || h < Math.round(winW * 0.14f)) return false;
        if (h > Math.round(winH * 0.62f)) return false;
        // Must sit strictly between chat header and composer.
        if (n.top < headerBottom - 8) return false;
        if (composerTop > 0 && n.bottom > composerTop + 20) return false;
        // Landscape artwork ratio tolerance (supports rounded containers, captions, and slight cropping).
        double ar = w / (double) Math.max(1, h);
        if (ar < 1.24 || ar > 2.28) return false;
        // Must be left/center-aligned like an incoming Meta AI image bubble (reject odd right-only slivers).
        if (n.left > Math.round(winW * 0.30f)) return false;

        String clsLow = n.className.toLowerCase(Locale.ROOT);
        String idLow = n.viewId.toLowerCase(Locale.ROOT);
        String descLow = n.contentDesc.toLowerCase(Locale.ROOT);
        String txtLow = n.text.toLowerCase(Locale.ROOT);

        // Reject text-only bubbles, buttons, and known non-media UI chrome.
        if (descLow.contains("emoji") || descLow.contains("voice") || descLow.contains("reply")
            || descLow.contains("forward") || descLow.contains("share") || descLow.contains("menu")
            || descLow.contains("back") || descLow.contains("close") || descLow.contains("search")) {
            return false;
        }
        if (idLow.contains("message_text") || idLow.contains("header") || idLow.contains("toolbar")
            || idLow.contains("composer") || idLow.contains("entry") || idLow.contains("footer")) {
            return false;
        }
        // Reject nodes that hold long prompt/reply text (those are text bubbles, not image cards).
        if (txtLow.length() > 80) return false;

        boolean explicitMediaId = idLow.endsWith(":id/image")
            || idLow.endsWith(":id/image_thumb")
            || idLow.endsWith(":id/conversation_row_image")
            || idLow.endsWith(":id/media_container")
            || idLow.endsWith(":id/media_image")
            || idLow.endsWith(":id/thumbnail")
            || idLow.endsWith(":id/thumb")
            || idLow.endsWith(":id/photo")
            || idLow.endsWith(":id/picture")
            || idLow.endsWith(":id/row_image")
            || idLow.endsWith(":id/message_media")
            || idLow.contains("conversation_media_item")
            || idLow.contains("image_view")
            || idLow.contains("media_view")
            || idLow.contains("ai_image");
        boolean explicitMediaDesc = descLow.equals("image")
            || descLow.equals("photo")
            || descLow.equals("picture")
            || descLow.equals("generated image")
            || descLow.contains("image")
            || descLow.contains("photo")
            || descLow.contains("picture")
            || descLow.contains("generated")
            || descLow.contains("इमेज")
            || descLow.contains("फ़ोटो");
        boolean imageViewClass = clsLow.endsWith("imageview") || clsLow.endsWith("appcompatimageview")
            || clsLow.endsWith("draweeview") || clsLow.endsWith("image");
        boolean genericViewOrContainer = clsLow.endsWith("view") || clsLow.endsWith("framelayout")
            || clsLow.endsWith("linearlayout") || clsLow.endsWith("relativelayout")
            || clsLow.endsWith("constraintlayout") || clsLow.endsWith("viewgroup");

        if (explicitMediaId || explicitMediaDesc || imageViewClass) {
            return true;
        }
        // Generic clickable container/View matching exact landscape Meta AI media geometry with empty text.
        return genericViewOrContainer && (n.clickable || n.clickableTargetIndex >= 0) && txtLow.isEmpty()
            && ar >= 1.40 && ar <= 2.10 && w >= Math.round(winW * 0.48f);
    }

    /**
     * Selects the SINGLE verified image card belonging to the current scene prompt.
     *
     * Rules:
     *  - When {@code promptAnchorBottom > 0}, ONLY cards strictly BELOW the current prompt are accepted
     *    (old scene images above the prompt are strictly rejected!).
     *  - If {@code nextPromptTop > 0}, ONLY cards strictly BETWEEN the current prompt and next prompt
     *    are accepted (future scene images are rejected!).
     *  - When the prompt scrolled off the top viewport ({@code promptAnchorBottom <= 0}) AND submission
     *    was previously verified ({@code crossViewportAllowed == true}), accepts ONLY the single bottom-most
     *    unambiguous card when zero conflicting prompts exist below.
     *  - Overlapping nested parent/child nodes representing the SAME visual image card are deduplicated
     *    (preferring the node with explicit media ID / ImageView class / clickable target).
     */
    static ImageSelection selectCurrentSceneImageCard(
        List<CardNode> nodes,
        int promptAnchorBottom,
        int nextPromptTop,
        boolean crossViewportAllowed,
        int headerBottom,
        int composerTop,
        int winLeft,
        int winTop,
        int winRight,
        int winBottom,
        int bmpW,
        int bmpH
    ) {
        if (nodes == null || nodes.isEmpty()) {
            return new ImageSelection(false, false, null, MatchSource.NONE, 0, 0, "", REASON_IMAGE_CARD_NOT_VISIBLE, 0);
        }
        int winW = winRight - winLeft;
        int winH = winBottom - winTop;
        int effectiveHeader = headerBottom > 0 ? headerBottom : (winTop + Math.round(winH * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION));
        int effectiveComposer = composerTop > 0 ? composerTop : (winBottom - Math.round(winH * 0.08f));

        List<CardNode> eligible = new ArrayList<>();
        int rejected = 0;

        for (CardNode n : nodes) {
            if (!isPotentialImageCardNode(n, winW, winH, effectiveHeader, effectiveComposer)) {
                continue;
            }
            // Reject OLD scene images above the verified current outgoing prompt!
            if (promptAnchorBottom > 0 && n.top < promptAnchorBottom - 16) {
                rejected++;
                continue;
            }
            // Reject FUTURE scene images below a newer outgoing prompt!
            if (nextPromptTop > 0 && n.bottom > nextPromptTop + 16) {
                rejected++;
                continue;
            }
            // Without a visible prompt anchor AND without durable cross-viewport submission proof, refuse!
            if (promptAnchorBottom <= 0 && !crossViewportAllowed) {
                rejected++;
                continue;
            }
            eligible.add(n);
        }

        if (eligible.isEmpty()) {
            return new ImageSelection(false, false, null, MatchSource.NONE, 0, 0, "", REASON_IMAGE_CARD_NOT_VISIBLE, rejected);
        }

        // Deduplicate overlapping parent/child wrappers representing the exact same visual card.
        List<CardNode> distinct = new ArrayList<>();
        for (CardNode cand : eligible) {
            int matchIdx = -1;
            for (int i = 0; i < distinct.size(); i++) {
                if (isSameCardRegion(distinct.get(i), cand)) {
                    matchIdx = i;
                    break;
                }
            }
            if (matchIdx < 0) {
                distinct.add(cand);
            } else if (cardPriority(cand) > cardPriority(distinct.get(matchIdx))) {
                distinct.set(matchIdx, cand);
            }
        }

        CardNode chosen;
        if (distinct.size() == 1) {
            chosen = distinct.get(0);
        } else if (promptAnchorBottom > 0) {
            // Multiple cards below the prompt: choose the FIRST card immediately below the prompt ONLY if
            // it sits clearly above the next one; otherwise refuse to tap an ambiguous card.
            distinct.sort((a, b) -> Integer.compare(a.top, b.top));
            CardNode first = distinct.get(0);
            CardNode second = distinct.get(1);
            if (first.top <= promptAnchorBottom + Math.round(winH * 0.25f) && second.top >= first.bottom + 12) {
                chosen = first;
            } else {
                return new ImageSelection(false, true, null, MatchSource.NONE, 0, 0, "", REASON_AMBIGUOUS_IMAGE_CARDS, rejected);
            }
        } else {
            // Cross-viewport with no visible prompt anchor: refuse if more than 1 distinct card is visible!
            return new ImageSelection(false, true, null, MatchSource.NONE, 0, 0, "", REASON_AMBIGUOUS_IMAGE_CARDS, rejected);
        }

        int effBmpW = bmpW > 0 ? bmpW : winW;
        int effBmpH = bmpH > 0 ? bmpH : winH;
        SafeTapPoint tap = computeSafeVisibleTapPoint(
            chosen.left, chosen.top, chosen.right, chosen.bottom,
            effectiveHeader, effectiveComposer,
            winLeft, winTop, winRight, winBottom, effBmpW, effBmpH
        );
        if (!tap.valid) {
            return new ImageSelection(false, false, chosen, MatchSource.NONE, 0, 0, tap.coordMode, tap.reason, rejected);
        }
        String clsLow = chosen.className.toLowerCase(Locale.ROOT);
        MatchSource src = (clsLow.endsWith("imageview") || clsLow.endsWith("appcompatimageview") || clsLow.endsWith("draweeview"))
            ? MatchSource.ACCESSIBILITY_NODE
            : MatchSource.ACCESSIBILITY_CONTAINER;
        return new ImageSelection(true, false, chosen, src, tap.x, tap.y, tap.coordMode, "", rejected);
    }

    private static boolean isSameCardRegion(CardNode a, CardNode b) {
        int ix1 = Math.max(a.left, b.left);
        int iy1 = Math.max(a.top, b.top);
        int ix2 = Math.min(a.right, b.right);
        int iy2 = Math.min(a.bottom, b.bottom);
        if (ix2 <= ix1 || iy2 <= iy1) return false;
        long inter = (long) (ix2 - ix1) * (iy2 - iy1);
        long minArea = Math.max(1L, Math.min((long) a.width() * a.height(), (long) b.width() * b.height()));
        return inter >= minArea * 0.55;
    }

    private static int cardPriority(CardNode n) {
        int score = 0;
        String clsLow = n.className.toLowerCase(Locale.ROOT);
        String idLow = n.viewId.toLowerCase(Locale.ROOT);
        String descLow = n.contentDesc.toLowerCase(Locale.ROOT);
        if (n.clickable || n.clickableTargetIndex >= 0) score += 20;
        if (clsLow.endsWith("imageview") || clsLow.endsWith("appcompatimageview")) score += 15;
        if (idLow.contains("image") || idLow.contains("media") || idLow.contains("thumb")) score += 15;
        if (descLow.contains("image") || descLow.contains("photo") || descLow.contains("generated")) score += 10;
        if (n.clickable) score += 5;
        return score;
    }

    /**
     * Maps card bounds through Android 16 inset-window coordinate mapping and computes the safe
     * visible center strictly inside [visibleTop..visibleBottom] and [0..bmpW/bmpH].
     */
    static SafeTapPoint computeSafeVisibleTapPoint(
        int left, int top, int right, int bottom,
        int visibleTop, int visibleBottom,
        int winLeft, int winTop, int winRight, int winBottom,
        int bmpW, int bmpH
    ) {
        if (right <= left || bottom <= top || bmpW <= 0 || bmpH <= 0) {
            return new SafeTapPoint(false, 0, 0, "INVALID", "EMPTY_BOUNDS");
        }
        WhatsAppMetaAiIdentityVerifier.MappedBounds mapped =
            WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                left, top, right, bottom,
                winLeft, winTop, winRight, winBottom,
                bmpW, bmpH
            );
        int l = mapped.bounds.left;
        int t = mapped.bounds.top;
        int r = mapped.bounds.right;
        int b = mapped.bounds.bottom;
        if (r <= l || b <= t) {
            return new SafeTapPoint(false, 0, 0, mapped.coordMode, "MAPPED_EMPTY");
        }
        int visTop = Math.max(0, visibleTop);
        int visBot = visibleBottom > visTop ? Math.min(bmpH, visibleBottom) : bmpH;
        // Intersect with visible safe chat band between header and composer.
        int ct = Math.max(t, visTop + 4);
        int cb = Math.min(b, visBot - 4);
        int cl = Math.max(l, 4);
        int cr = Math.min(r, bmpW - 4);
        if (cr - cl < 40 || cb - ct < 32) {
            return new SafeTapPoint(false, 0, 0, mapped.coordMode, "CLIPPED_OUTSIDE_VIEWPORT");
        }
        int tx = (cl + cr) / 2;
        int ty = (ct + cb) / 2;
        if (tx <= 0 || ty <= 0 || tx >= bmpW || ty >= bmpH) {
            return new SafeTapPoint(false, 0, 0, mapped.coordMode, "TAP_OUT_OF_SCREEN");
        }
        return new SafeTapPoint(true, tx, ty, mapped.coordMode, "");
    }

    /**
     * Bounded automatic scrolling decision when the generated image card is outside the viewport.
     */
    static ScrollDecision decideScrollAction(
        boolean submissionVerified,
        boolean promptVisible,
        boolean cardVisible,
        boolean hasScrollableContainer,
        int scrollAttemptsDone,
        int maxScrollAttempts
    ) {
        if (!submissionVerified || cardVisible) return ScrollDecision.NONE;
        if (!hasScrollableContainer) return ScrollDecision.NONE;
        if (scrollAttemptsDone >= maxScrollAttempts) return ScrollDecision.EXHAUSTED;
        // Scroll forward (down toward latest message) to reveal newly generated image below the prompt.
        return ScrollDecision.SCROLL_FORWARD;
    }

    /**
     * V1553: Computes the true unobstructed chat bottom edge accounting for both the composer
     * and an open soft keyboard (TYPE_INPUT_METHOD).
     */
    static int effectiveViewportBottom(int composerTop, int imeTop, int winBottom) {
        int bottom = winBottom > 0 ? winBottom : 0;
        if (composerTop > 0 && (bottom <= 0 || composerTop < bottom)) {
            bottom = composerTop;
        }
        if (imeTop > 0 && imeTop < Integer.MAX_VALUE && (bottom <= 0 || imeTop < bottom)) {
            bottom = imeTop;
        }
        return bottom;
    }

    /**
     * V1553: Strictly separates soft-keyboard dismissal from fullscreen viewer Back and chat exit.
     * Returns true ONLY when the prompt is submitted, a real IME window is open, we are NOT inside
     * the fullscreen viewer, the genuine Meta AI chat is foreground, and bounded attempts remain.
     */
    static boolean shouldDismissKeyboardSafely(
        boolean submissionVerified,
        boolean keyboardOpen,
        boolean viewerVisible,
        boolean genuineMetaAiChatVisible,
        int dismissAttemptsDone,
        int maxDismissAttempts
    ) {
        return submissionVerified
            && keyboardOpen
            && !viewerVisible
            && genuineMetaAiChatVisible
            && dismissAttemptsDone >= 0
            && dismissAttemptsDone < Math.max(0, maxDismissAttempts);
    }

    /**
     * V1554: Multi-signal soft-keyboard detector for Android 16 (Moto G96 5G / Gboard).
     * Never relies exclusively on TYPE_INPUT_METHOD because Android 16 may omit or delay it.
     */
    static KeyboardState detectKeyboardOpenMultiSignal(
        boolean imeWindowVisible,
        boolean navHideArrowVisible,
        int composerBottom,
        int appWindowBottom,
        int realDisplayHeight
    ) {
        boolean composerLifted = composerBottom > 0
            && realDisplayHeight > 0
            && composerBottom <= Math.round(realDisplayHeight * 0.78f);
        boolean windowShrunk = appWindowBottom > 0
            && realDisplayHeight > 0
            && appWindowBottom <= Math.round(realDisplayHeight * 0.80f);
        boolean open = imeWindowVisible || navHideArrowVisible || composerLifted || windowShrunk;
        String summary = "ime=" + imeWindowVisible
            + ",navArrow=" + navHideArrowVisible
            + ",composerLifted=" + composerLifted
            + "(" + composerBottom + "/" + realDisplayHeight + ")"
            + ",winShrunk=" + windowShrunk
            + "(" + appWindowBottom + "/" + realDisplayHeight + ")";
        return new KeyboardState(open, imeWindowVisible, navHideArrowVisible, composerLifted, windowShrunk, summary);
    }

    /**
     * V1554: Matches ONLY the small keyboard-hide down-arrow button at the bottom-right of
     * the Android navigation bar (or Gboard/SystemUI strip). Strictly rejects left-side Back,
     * chat-header Back, Send, Mic, Language/IME switcher, Home, and Recents.
     */
    static boolean isNavBarKeyboardHideArrowNode(
        String pkg,
        String viewId,
        String contentDesc,
        int left,
        int top,
        int right,
        int bottom,
        int dispW,
        int dispH,
        boolean visible,
        boolean enabled
    ) {
        if (!visible || !enabled || right <= left || bottom <= top || dispW <= 0 || dispH <= 0) {
            return false;
        }
        int w = right - left;
        int h = bottom - top;
        if (w > Math.round(dispW * 0.25f) || h > Math.round(dispH * 0.14f)) return false;
        int cx = (left + right) / 2;
        int cy = (top + bottom) / 2;
        // Must sit strictly in the bottom-right navigation bar corner.
        if (cx < Math.round(dispW * 0.70f) || cy < Math.round(dispH * 0.88f)) return false;

        String p = pkg == null ? "" : pkg.toLowerCase(Locale.ROOT);
        String id = viewId == null ? "" : viewId.toLowerCase(Locale.ROOT);
        String d = contentDesc == null ? "" : contentDesc.toLowerCase(Locale.ROOT).trim();

        // Reject unrelated nav/IME/chat buttons.
        if (id.contains("ime_switcher") || id.contains("switch") || id.contains("home")
            || id.contains("recent") || id.contains("overview") || id.contains("voice")
            || id.contains("mic") || id.contains("send") || id.contains("emoji")
            || id.contains("search") || id.contains("menu")) {
            return false;
        }
        if (d.contains("switch") || d.contains("language") || d.contains("input method")
            || d.contains("home") || d.contains("recent") || d.contains("overview")
            || d.contains("voice") || d.contains("mic") || d.contains("send")) {
            return false;
        }

        boolean explicitId = id.contains("ime_hide")
            || id.contains("hide_keyboard")
            || id.contains("dismiss_keyboard")
            || id.contains("keyboard_hide")
            || id.contains("nav_ime_hide")
            || id.contains("input_method_nav_back")
            || id.contains("ime_dismiss")
            || id.contains("hide_ime");
        boolean explicitDesc = d.contains("hide keyboard")
            || d.contains("dismiss keyboard")
            || d.contains("close keyboard")
            || d.contains("collapse keyboard")
            || d.contains("hide keypad")
            || d.contains("keyboard down")
            || d.contains("कीबोर्ड छिपाएं")
            || d.contains("कीबोर्ड बंद");
        boolean systemBackInBottomRight = (p.contains("systemui") || p.contains("inputmethod") || p.contains("gboard"))
            && (id.endsWith(":id/back") || id.endsWith(":id/ime_back") || d.equals("back") || d.equals("down"));
        return explicitId || explicitDesc || systemBackInBottomRight;
    }

    /**
     * V1554: Computes verified bottom-right navigation-bar tap coordinates for the keyboard-hide
     * down-arrow button. Refuses to return any tap point unless the keyboard is positively open.
     */
    static SafeTapPoint computeNavBarKeyboardHideTapPoint(
        int nodeLeft,
        int nodeTop,
        int nodeRight,
        int nodeBottom,
        int navBarLeft,
        int navBarTop,
        int navBarRight,
        int navBarBottom,
        int dispW,
        int dispH,
        boolean keyboardOpenVerified
    ) {
        if (!keyboardOpenVerified || dispW <= 0 || dispH <= 0) {
            return new SafeTapPoint(false, 0, 0, "NONE", "KEYBOARD_NOT_VERIFIED_OPEN");
        }
        int minSafeX = Math.round(dispW * 0.70f);
        int minSafeY = Math.round(dispH * 0.88f);

        // Pass 1: Exact verified accessibility node bounds of the down-arrow button.
        if (nodeRight > nodeLeft && nodeBottom > nodeTop) {
            int cx = (nodeLeft + nodeRight) / 2;
            int cy = (nodeTop + nodeBottom) / 2;
            if (cx >= minSafeX && cx < dispW - 2 && cy >= minSafeY && cy < dispH - 2) {
                return new SafeTapPoint(true, cx, cy, "NAV_NODE_BOUNDS", "");
            }
        }

        // Pass 2: Real TYPE_NAVIGATION_BAR bottom-right keyboard-hide arrow slot.
        if (navBarRight > navBarLeft && navBarBottom > navBarTop && navBarTop >= Math.round(dispH * 0.86f)) {
            int navH = navBarBottom - navBarTop;
            int x = navBarRight - Math.max(24, Math.round(navH * 0.55f));
            x = Math.max(Math.round(dispW * 0.82f), Math.min(x, dispW - 12));
            int y = (navBarTop + navBarBottom) / 2;
            y = Math.max(navBarTop + 6, Math.min(y, dispH - 6));
            if (x >= minSafeX && y >= minSafeY) {
                return new SafeTapPoint(true, x, y, "NAV_BAR_BOTTOM_RIGHT", "");
            }
        }

        // Pass 3: Verified Android 16 (e.g. Moto G96 5G 1080x2400 -> x=972, y=2323) bottom-right down-arrow slot.
        int fx = Math.round(dispW * 0.90f);
        int fy = Math.round(dispH * 0.968f);
        if (fx >= minSafeX && fx < dispW - 4 && fy >= minSafeY && fy < dispH - 4) {
            return new SafeTapPoint(true, fx, fy, "ANDROID16_NAV_DOWN_ARROW_FALLBACK", "");
        }
        return new SafeTapPoint(false, 0, 0, "INVALID", "NO_SAFE_NAV_COORDS");
    }

    /** V1554: Confirms keyboard closed across all signals AND genuine Meta AI chat remained active. */
    static boolean isKeyboardConfirmedClosed(KeyboardState stateAfter, boolean sameMetaAiChatForeground) {
        return stateAfter != null && !stateAfter.open && sameMetaAiChatForeground;
    }

    /**
     * V1553: Detects WhatsApp's floating double-down scroll-to-bottom button above the composer
     * on the bottom-right side of the chat while strictly rejecting Send/Mic/Attach/Menu controls.
     */
    static boolean isScrollToBottomButtonNode(
        CardNode n,
        int winLeft,
        int winTop,
        int winRight,
        int winBottom,
        int composerTop
    ) {
        if (n == null || !n.visible || !n.enabled || n.editable || n.scrollable) return false;
        int winW = winRight - winLeft;
        int winH = winBottom - winTop;
        if (winW <= 0 || winH <= 0) return false;
        int w = n.width();
        int h = n.height();
        if (w < 28 || h < 28 || w > Math.round(winW * 0.18f) || h > Math.round(winW * 0.18f)) return false;
        double ar = w / (double) Math.max(1, h);
        if (ar < 0.55 || ar > 1.85) return false;
        // Must sit on the right edge above the composer in the lower portion of the chat.
        int effectiveBottom = composerTop > winTop ? composerTop : winBottom;
        if (n.centerX() < winLeft + Math.round(winW * 0.74f)) return false;
        if (n.top < winTop + Math.round(winH * 0.35f)) return false;
        if (n.bottom > effectiveBottom + 24) return false;

        String idLow = n.viewId.toLowerCase(Locale.ROOT);
        String descLow = n.contentDesc.toLowerCase(Locale.ROOT).trim();
        String txtLow = n.text.toLowerCase(Locale.ROOT).trim();

        // Strictly reject Send, Voice/Mic, Attach, Camera, Emoji, Menu, Search, Back, Close buttons.
        if (idLow.contains("send") || idLow.contains("voice") || idLow.contains("mic")
            || idLow.contains("attach") || idLow.contains("camera") || idLow.contains("emoji")
            || idLow.contains("search") || idLow.contains("menu") || idLow.contains("back")
            || idLow.contains("close") || idLow.contains("header")) {
            return false;
        }
        if (descLow.contains("send") || descLow.contains("voice") || descLow.contains("mic")
            || descLow.contains("record") || descLow.contains("attach") || descLow.contains("camera")
            || descLow.contains("emoji") || descLow.contains("search") || descLow.contains("menu")
            || descLow.contains("back") || descLow.contains("close") || descLow.contains("forward")) {
            return false;
        }

        boolean idMatched = idLow.endsWith(":id/scroll_bottom")
            || idLow.endsWith(":id/scroll_to_bottom")
            || idLow.endsWith(":id/scroll_down")
            || idLow.endsWith(":id/fab_scroll")
            || idLow.endsWith(":id/down_button")
            || idLow.endsWith(":id/go_to_bottom")
            || idLow.endsWith(":id/bottom_button")
            || idLow.endsWith(":id/jump_to_bottom")
            || idLow.contains("scroll_bottom")
            || idLow.contains("scroll_to_bottom")
            || idLow.contains("jump_to_bottom")
            || idLow.contains("scroll_down");
        boolean descMatched = descLow.equals("scroll to bottom")
            || descLow.equals("scroll down")
            || descLow.equals("go to bottom")
            || descLow.equals("jump to bottom")
            || descLow.equals("bottom")
            || descLow.contains("scroll to bottom")
            || descLow.contains("scroll down")
            || descLow.contains("jump to bottom")
            || descLow.contains("latest message")
            || descLow.contains("down arrow")
            || descLow.contains("नीचे जाएं")
            || descLow.contains("सबसे नीचे");
        // Ignore nodes carrying unrelated multi-word chat text.
        if (!txtLow.isEmpty() && txtLow.length() > 4 && !descMatched && !idMatched) return false;
        return idMatched || descMatched;
    }

    /**
     * V1553: Detects a newly generated image card that sits below the current outgoing prompt
     * but is partially occluded/clipped by the open keyboard or composer. Never matches old cards
     * above {@code promptAnchorBottom} or future cards below {@code nextPromptTop}.
     */
    static boolean isPartiallyVisibleImageCard(
        CardNode n,
        int promptAnchorBottom,
        int nextPromptTop,
        int headerBottom,
        int composerTop,
        int imeTop,
        int winW,
        int winH
    ) {
        if (n == null || !n.visible || n.editable || n.scrollable || winW <= 0 || winH <= 0) return false;
        if (n.width() < Math.round(winW * 0.40f) || n.height() < Math.round(winW * 0.14f)) return false;
        if (n.height() > Math.round(winH * 0.62f)) return false;
        if (n.top < headerBottom - 8) return false;
        if (promptAnchorBottom > 0 && n.top < promptAnchorBottom - 16) return false;
        if (nextPromptTop > 0 && n.bottom > nextPromptTop + 16) return false;

        int effBottom = effectiveViewportBottom(composerTop, imeTop, winH);
        if (effBottom <= 0) return false;
        // Must actually be clipped at the bottom edge (below keyboard/composer) OR have < 70% height visible.
        int visibleBottom = Math.min(n.bottom, effBottom);
        int visibleTop = Math.max(n.top, headerBottom);
        int visibleH = visibleBottom - visibleTop;
        if (visibleH <= 0) return false;
        boolean clippedByBottom = n.bottom > effBottom + 8;
        boolean lessThan70PctVisible = visibleH < Math.round(n.height() * 0.70f);
        if (!clippedByBottom && !lessThan70PctVisible) return false;

        String idLow = n.viewId.toLowerCase(Locale.ROOT);
        String clsLow = n.className.toLowerCase(Locale.ROOT);
        String descLow = n.contentDesc.toLowerCase(Locale.ROOT);
        String txtLow = n.text.toLowerCase(Locale.ROOT);
        if (txtLow.length() > 80) return false;
        if (idLow.contains("message_text") || idLow.contains("header") || idLow.contains("toolbar")
            || idLow.contains("composer") || idLow.contains("entry") || idLow.contains("footer")) {
            return false;
        }
        boolean mediaHint = idLow.contains("image") || idLow.contains("media") || idLow.contains("thumb")
            || idLow.contains("photo") || idLow.contains("picture")
            || clsLow.endsWith("imageview") || clsLow.endsWith("appcompatimageview") || clsLow.endsWith("draweeview")
            || descLow.contains("image") || descLow.contains("photo") || descLow.contains("generated");
        double ar = n.width() / (double) Math.max(1, n.height());
        return mediaHint || ((n.clickable || n.clickableTargetIndex >= 0) && txtLow.isEmpty() && ar >= 1.24 && ar <= 2.28);
    }

    /**
     * V1553 deterministic priority planner after verified prompt submission:
     * 1. Stop if full verified image card is visible (tap it!) or viewer is already open.
     * 2. Dismiss open soft keyboard safely FIRST so obstructed/partial images expand into view.
     * 3. Click WhatsApp's visible double-down scroll-to-bottom button when safe and available.
     * 4. Perform bounded ACTION_SCROLL_FORWARD downward toward the current generated image.
     * 5. Report EXHAUSTED once all bounded recovery actions are consumed.
     */
    static RecoveryNavAction decidePostSendRecoveryAction(
        boolean submissionVerified,
        boolean keyboardOpen,
        boolean viewerVisible,
        boolean genuineMetaAiChatVisible,
        boolean fullCardVisible,
        boolean partialCardVisible,
        boolean hasScrollToBottomButton,
        boolean hasScrollableContainer,
        int dismissAttemptsDone,
        int maxDismissAttempts,
        int scrollBottomClicksDone,
        int maxScrollBottomClicks,
        int scrollAttemptsDone,
        int maxScrollAttempts
    ) {
        if (!submissionVerified || viewerVisible || !genuineMetaAiChatVisible || fullCardVisible) {
            return RecoveryNavAction.NONE;
        }
        if (shouldDismissKeyboardSafely(true, keyboardOpen, false, true, dismissAttemptsDone, maxDismissAttempts)) {
            return RecoveryNavAction.DISMISS_KEYBOARD;
        }
        if (hasScrollToBottomButton && scrollBottomClicksDone >= 0
            && scrollBottomClicksDone < Math.max(0, maxScrollBottomClicks)) {
            return RecoveryNavAction.TAP_SCROLL_TO_BOTTOM;
        }
        if (hasScrollableContainer && scrollAttemptsDone >= 0
            && scrollAttemptsDone < Math.max(0, maxScrollAttempts)) {
            return RecoveryNavAction.SCROLL_FORWARD;
        }
        if ((partialCardVisible || hasScrollToBottomButton || hasScrollableContainer)
            && (scrollAttemptsDone >= maxScrollAttempts && scrollBottomClicksDone >= maxScrollBottomClicks)) {
            return RecoveryNavAction.EXHAUSTED;
        }
        return RecoveryNavAction.NONE;
    }

    /**
     * V1553: Safely reconciles CHAT_LEFT_FOREGROUND / RETURN_CHAT_NOT_VERIFIED when WhatsApp Clone
     * briefly lands on its Chats screen — allows re-opening ONLY the verified Meta AI row without
     * opening private/group chats or duplicating the already-submitted prompt.
     */
    static boolean shouldAttemptSafeMetaAiChatRecovery(
        boolean outgoingOrPersisted,
        boolean viewerVisible,
        boolean onWhatsAppCloneChatsScreen,
        int recoveryAttemptsDone,
        int maxRecoveryAttempts
    ) {
        return outgoingOrPersisted
            && !viewerVisible
            && onWhatsAppCloneChatsScreen
            && recoveryAttemptsDone >= 0
            && recoveryAttemptsDone < Math.max(0, maxRecoveryAttempts);
    }

    /**
     * Verifies whether the fullscreen image viewer actually opened after tapping the card.
     * Supports both accessibility viewer controls AND screenshot fallback confirmation.
     */
    static boolean isViewerOpened(
        boolean hasComposer,
        boolean hasViewerControls,
        boolean visualViewerMatched
    ) {
        if (hasComposer) return false;
        return hasViewerControls || visualViewerMatched;
    }

    static String stateForStage(String stage) {
        if (EVENT_NEXT_SCENE_STARTED.equals(stage) || WhatsAppCloneLauncher.EVENT_NEXT_SCENE_STARTED.equals(stage)) {
            return State.NEXT_SCENE.name();
        }
        if (EVENT_IMAGE_SHA256_VERIFIED.equals(stage) || WhatsAppCloneSceneAssist.STAGE_IMAGE_VERIFIED.equals(stage)) {
            return State.SCENE_COMPLETED.name();
        }
        if (EVENT_IMAGE_DOWNLOAD_CONFIRMED.equals(stage) || WhatsAppCloneSceneAssist.STAGE_IMAGE_DOWNLOADED.equals(stage)) {
            return State.FILE_VERIFIED.name();
        }
        if (EVENT_IMAGE_VIEWER_VERIFIED.equals(stage)) {
            return State.VIEWER_VERIFIED.name();
        }
        if (EVENT_IMAGE_TAP_ATTEMPTED.equals(stage)
            || EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT.equals(stage)
            || EVENT_IMAGE_GESTURE_TAP_RESULT.equals(stage)) {
            return State.IMAGE_TAP.name();
        }
        if (EVENT_IMAGE_CARD_VERIFIED.equals(stage)) {
            return State.IMAGE_CARD_VERIFIED.name();
        }
        if (EVENT_IMAGE_RECOVERY_STARTED.equals(stage)
            || EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED.equals(stage)
            || EVENT_IMAGE_CARD_SEARCH_STARTED.equals(stage)
            || EVENT_IMAGE_CARD_NOT_VISIBLE.equals(stage)
            || EVENT_IMAGE_AUTO_SCROLL.equals(stage)
            || WhatsAppCloneSceneAssist.STAGE_IMAGE_GENERATING.equals(stage)) {
            return State.IMAGE_SEARCH.name();
        }
        return State.PROMPT_SUBMISSION_VERIFIED.name();
    }
}
