package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * User-authorized remaining scenes in the already user-selected official Meta AI chat.
 * No chat-list traversal, app/profile switching, background sending, or blind duplicate retries.
 * Supports expanded multiline composers, accessibility Send nodes (with clickable-parent
 * resolution), verified green-circle visual Send detection, and dynamic Accessibility dispatchGesture.
 */
final class WhatsAppCloneSceneAssist {
    private static volatile boolean running, cancelled;
    private static volatile long startedAtElapsedMs;
    private static volatile long lastHeartbeatElapsedMs;
    private static volatile String activeProjectId = "";
    private static volatile int activeSceneNumber;
    private static volatile String lastResolvedPackage = "";
    private static volatile String lastForegroundPackage = "";
    private static volatile int lastRetryCount;
    private static volatile boolean lastStaleRecovered;
    private static volatile boolean lastProfileRestricted;
    private static volatile boolean lastLaunchAttempted;
    private static volatile boolean lastForegroundVerified;
    private static volatile boolean lastAllScenesCompleted;
    private static volatile int lastVerifiedCount;
    private static volatile JSONObject latest = report("NOT_RUN", "IDLE", 0, "", "No scene assistance started.", "", "", "", new JSONObject());
    private static final List<String> stageHistory = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> v1544Events = Collections.synchronizedList(new ArrayList<>());
    private static volatile JSONObject latestComposerDiag = new JSONObject();
    private static volatile WhatsAppMetaAiIdentityVerifier.RowClickContinuity rowClickContinuity;
    private static volatile String lastBadgeMethod = "";
    private static volatile String lastBadgeDiagnostics = "";
    private static volatile String lastCaptureStatus = "";
    private static volatile String lastFailedCondition = "";
    private static volatile String lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING;
    private static volatile int lastWindowId = -1;
    private static volatile String lastTapCoords = "";
    private static volatile String lastImageBounds = "";
    private static final String ATTEMPT_KEY = "whatsappCloneAutoSendScene";
    private static final String ATTEMPT_METHOD_KEY = "whatsappCloneAutoSendMethod";
    private static final long STALE_HEARTBEAT_TIMEOUT_MS = 12000L;
    private static final long RESUME_JARVIS_FG_GRACE_MS = 2500L;

    static final String STAGE_MANUAL_SEND_HANDOFF = WhatsAppMetaAiIdentityVerifier.EVENT_MANUAL_SEND_HANDOFF;
    static final String REASON_MANUAL_SEND_READY = "META_AI_BADGE_NOT_VERIFIED_MANUAL_SEND_READY";

    // Explicit live diagnostic stages requested for physical-device troubleshooting.
    static final String STAGE_AUTO_MODE_ACTIVE = "AUTO_MODE_ACTIVE";
    static final String STAGE_META_CHAT_VERIFIED = "META_CHAT_VERIFIED";
    static final String STAGE_COMPOSER_CANDIDATES_FOUND = "COMPOSER_CANDIDATES_FOUND";
    static final String STAGE_COMPOSER_NODE_SELECTED = "COMPOSER_NODE_SELECTED";
    static final String STAGE_COMPOSER_TEXT_LENGTH = "COMPOSER_TEXT_LENGTH";
    static final String STAGE_EXPECTED_PROMPT_LENGTH = "EXPECTED_PROMPT_LENGTH";
    static final String STAGE_PLACEHOLDER_CLASSIFICATION = "PLACEHOLDER_CLASSIFICATION";
    static final String STAGE_ACCESSIBILITY_TEXT_TRUNCATED = "ACCESSIBILITY_TEXT_TRUNCATED";
    static final String STAGE_COMPOSER_READBACK_STARTED = "COMPOSER_READBACK_STARTED";
    static final String STAGE_COMPOSER_READBACK_RESULT = "COMPOSER_READBACK_RESULT";
    static final String STAGE_PROMPT_EXACT_MATCH = "PROMPT_EXACT_MATCH";
    static final String STAGE_PROMPT_VERIFIED = "PROMPT_VERIFIED";
    static final String STAGE_SEND_DETECTION_STARTED = "SEND_DETECTION_STARTED";
    static final String STAGE_SEND_NODE_FOUND = "SEND_NODE_FOUND";
    static final String STAGE_SEND_VISUAL_FOUND = "SEND_VISUAL_FOUND";
    static final String STAGE_SEND_BOUNDS_VERIFIED = "SEND_BOUNDS_VERIFIED";
    static final String STAGE_SEND_CLICK_ATTEMPTED = "SEND_CLICK_ATTEMPTED";
    static final String STAGE_SEND_GESTURE_COMPLETED = "SEND_GESTURE_COMPLETED";
    static final String STAGE_SEND_SUBMISSION_VERIFIED = "SEND_SUBMISSION_VERIFIED";
    static final String STAGE_IMAGE_GENERATING = "IMAGE_GENERATING";
    static final String STAGE_IMAGE_DOWNLOADED = "IMAGE_DOWNLOADED";
    static final String STAGE_IMAGE_VERIFIED = "IMAGE_VERIFIED";

    private WhatsAppCloneSceneAssist() {}

    static boolean isRunning() { return running; }
    static boolean wasLastStaleRecovered() { return lastStaleRecovered; }
    static synchronized void cancel() {
        cancelled = true;
        if (running) WhatsAppCloneVisualSaver.cancel();
    }
    static synchronized void resetForModeSwitch() {
        cancelled = true;
        running = false;
        activeProjectId = "";
        activeSceneNumber = 0;
        lastHeartbeatElapsedMs = 0L;
        lastLaunchAttempted = false;
        lastForegroundVerified = false;
        lastProfileRestricted = false;
        lastAllScenesCompleted = false;
        rowClickContinuity = null;
        lastBadgeMethod = "";
        lastBadgeDiagnostics = "";
        lastCaptureStatus = "";
        lastFailedCondition = "";
        lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING;
        lastWindowId = -1;
        lastTapCoords = "";
        lastImageBounds = "";
        WhatsAppCloneVisualSaver.cancel();
        recordEvent(WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED, "mode_switch_reset");
        latest = report("RESET", "MODE_SWITCH_RESET", 0, "", "Clone session cleared for mode switch.", "", "", "", new JSONObject());
    }

    static void recordVerifiedRowClick(String projectId, String targetPackage, int sourceWindowId, long elapsedMs, boolean rowBadgeVerified) {
        if (!rowBadgeVerified || projectId == null || projectId.isEmpty() || targetPackage == null || targetPackage.isEmpty()) {
            return;
        }
        rowClickContinuity = new WhatsAppMetaAiIdentityVerifier.RowClickContinuity(
            projectId, targetPackage, sourceWindowId, elapsedMs, true
        );
    }

    static void clearRowClickContinuity() {
        rowClickContinuity = null;
    }

    static boolean hasValidRowClickContinuity(String projectId, String actualPackage, long nowElapsedMs) {
        WhatsAppMetaAiIdentityVerifier.RowClickContinuity token = rowClickContinuity;
        return token != null && token.isValid(projectId, actualPackage, nowElapsedMs);
    }
    static synchronized boolean recoverIfStale(String expectedProjectId, int expectedScene, String actualForegroundPackage) {
        long now = SystemClock.elapsedRealtime();
        boolean stale = WhatsAppCloneLauncher.isStaleSession(
            running, activeProjectId, activeSceneNumber, lastHeartbeatElapsedMs,
            expectedProjectId, expectedScene, actualForegroundPackage,
            now, STALE_HEARTBEAT_TIMEOUT_MS, RESUME_JARVIS_FG_GRACE_MS
        );
        if (!stale) return false;
        cancelled = true;
        running = false;
        WhatsAppCloneVisualSaver.cancel();
        lastStaleRecovered = true;
        lastForegroundPackage = actualForegroundPackage != null ? actualForegroundPackage : "";
        recordEvent(WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED,
            "prevProject=" + activeProjectId + ",prevScene=" + activeSceneNumber
                + ",expectedProject=" + expectedProjectId + ",expectedScene=" + expectedScene
                + ",fg=" + lastForegroundPackage);
        latest = report("RECOVERED", WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED,
            expectedScene, "", "Recovered stale WHATSAPP_CLONE_AUTO_ACTIVE state (fg=" + lastForegroundPackage + ").",
            "", "", "", latestComposerDiag);
        activeProjectId = "";
        activeSceneNumber = 0;
        lastHeartbeatElapsedMs = 0L;
        return true;
    }
    private static final Object uiSignal = new Object();
    private static volatile long uiSignalSeq;

    static void notifyUiTransition() {
        uiSignalSeq++;
        synchronized (uiSignal) {
            uiSignal.notifyAll();
        }
    }

    private static void awaitUiTransition(long timeoutMs) throws InterruptedException {
        long seqBefore = uiSignalSeq;
        long waitMs = Math.max(50L, timeoutMs);
        synchronized (uiSignal) {
            if (uiSignalSeq == seqBefore && !cancelled) {
                uiSignal.wait(waitMs);
            }
        }
    }

    private static void touchHeartbeat() {
        lastHeartbeatElapsedMs = SystemClock.elapsedRealtime();
    }
    private static void recordEvent(String eventName, String detail) {
        if (eventName == null || eventName.isEmpty()) return;
        String entry = detail != null && !detail.isEmpty() ? (eventName + "(" + detail + ")") : eventName;
        synchronized (v1544Events) {
            if (v1544Events.isEmpty() || !v1544Events.get(v1544Events.size() - 1).equals(eventName)) {
                v1544Events.add(eventName);
                if (v1544Events.size() > 64) v1544Events.remove(0);
            }
        }
        synchronized (stageHistory) {
            if (stageHistory.isEmpty() || !stageHistory.get(stageHistory.size() - 1).equals(entry)) {
                stageHistory.add(entry);
                if (stageHistory.size() > 64) stageHistory.remove(0);
            }
        }
    }
    static JSONObject result() { return latest; }

    static synchronized boolean start(JarvisAccessibilityService service, String projectId, int scene, String prompt, Runnable finished) {
        if (running || WhatsAppCloneVisualSaver.isRunning() || service == null || scene <= 0 || prompt == null || prompt.isEmpty()) {
            return false;
        }
        running = true;
        cancelled = false;
        activeProjectId = projectId != null ? projectId : "";
        activeSceneNumber = scene;
        startedAtElapsedMs = SystemClock.elapsedRealtime();
        lastHeartbeatElapsedMs = startedAtElapsedMs;
        lastResolvedPackage = "";
        lastForegroundPackage = service.getLiveForegroundPackageName();
        lastRetryCount = 0;
        lastStaleRecovered = false;
        lastProfileRestricted = false;
        lastLaunchAttempted = false;
        lastForegroundVerified = false;
        lastAllScenesCompleted = false;
        lastVerifiedCount = Math.max(0, scene - 1);
        stageHistory.clear();
        v1544Events.clear();
        latestComposerDiag = new JSONObject();
        lastBadgeMethod = "";
        lastBadgeDiagnostics = "";
        lastCaptureStatus = "";
        lastFailedCondition = "";
        lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING;
        lastWindowId = -1;
        lastTapCoords = "";
        lastImageBounds = "";
        recordStage(STAGE_AUTO_MODE_ACTIVE, "LAUNCHING_CLONE", scene, "",
            "Discovering and launching verified WhatsApp Clone profile for Scene " + scene + ".", "", "", "");
        Thread t = new Thread(() -> {
            try {
                runBatch(service, projectId, scene, prompt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                recordStage("STOPPED", "STOPPED", activeSceneNumber > 0 ? activeSceneNumber : scene, "TASK_INTERRUPTED",
                    "Stopped. Check the draft or existing sent prompt before continuing.", "", "", "");
            } catch (RuntimeException e) {
                recordStage("ASSIST_FAILED", "ASSIST_FAILED", activeSceneNumber > 0 ? activeSceneNumber : scene,
                    "RUNTIME_EXCEPTION_" + e.getClass().getSimpleName(),
                    "Stopped without retry: " + safeMsg(e.getMessage()), "", "", "");
            } finally {
                running = false;
                touchHeartbeat();
                if (finished != null) finished.run();
            }
        }, "jarvis-clone-scene-assist");
        t.setDaemon(true);
        t.start();
        return true;
    }

    static boolean canAct(JarvisAccessibilityService service, String projectId, int scene) {
        return running && !cancelled && WhatsAppCloneVisualSaver.isPendingCloneScene(service, projectId, scene);
    }

    private static void runBatch(JarvisAccessibilityService service, String projectId, int scene, String prompt)
        throws InterruptedException {
        JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
        boolean anyVerified = false;
        try {
            while (canAct(service, projectId, scene)) {
                activeSceneNumber = scene;
                touchHeartbeat();
                WhatsAppCloneChatVision.Candidate[] saved = {null};
                execute(service, projectId, scene, prompt, saved);
                if (saved[0] == null) return;
                if (!verifyPersistedSceneFileOnDisk(rt, projectId, scene)) {
                    recordStage(WhatsAppCloneImageRecovery.REASON_IMAGE_FILE_OR_SHA256_INVALID,
                        "IMAGE_NOT_VERIFIED", scene,
                        WhatsAppCloneImageRecovery.REASON_IMAGE_FILE_OR_SHA256_INVALID,
                        "Scene " + scene + " image file/SHA-256 verification failed on disk. Next prompt blocked.", "", "", "");
                    return;
                }
                anyVerified = true;
                lastVerifiedCount = Math.max(lastVerifiedCount, scene);
                if (cancelled) return;
                MetaAiStepAutomation.ClonePrompt next = MetaAiStepAutomation.prepareClonePrompt(
                    rt.getProjectRepository(), new ArtifactVerifier(), projectId
                );
                if (!next.ok()) {
                    boolean allDone = next.total > 0 && next.total == scene;
                    lastAllScenesCompleted = allDone;
                    String status = allDone ? "ALL_IMAGES_VERIFIED" : "NEXT_SCENE_UNAVAILABLE";
                    recordStage(status, status, scene, allDone ? "" : "NEXT_SCENE_PREP_FAILED",
                        allDone
                            ? "All " + next.total + " images verified. Continuing JARVIS internal Sample 4 video render without Google Flow."
                            : next.error, "", "", "");
                    return;
                }
                if (next.scene != scene + 1 || !canAct(service, projectId, next.scene)) {
                    recordStage("NEXT_SCENE_CHANGED", "NEXT_SCENE_CHANGED", scene, "NEXT_SCENE_CHANGED",
                        "Verified scene saved. No additional prompt sent.", "", "", "");
                    return;
                }
                Thread.sleep(650);
                lastFailedCondition = "";
                lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED;
                boolean viewerWasVisible = !service.isCloneReturnChatVerified()
                    && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0;
                if (viewerWasVisible) {
                    recordStage(WhatsAppCloneImageRecovery.EVENT_VIEWER_BACK_PRESSED, "VIEWER_BACK_PRESSED", scene, "",
                        "Scene " + scene + " verified on disk. Pressing Back once to exit fullscreen viewer if still verified.", "", "", "");
                }
                if (!service.returnFromCloneVerifiedViewer(projectId, next.scene, saved[0])) {
                    // The old no-composer viewer heuristic also misclassifies the Chats list.
                    // Let the existing safe navigator classify it; never press viewer Back again.
                    boolean recoveredFromChats = service.isCloneReturnChatVerified();
                    if (!recoveredFromChats && canAct(service, projectId, next.scene)) {
                        String navRes = WhatsAppCloneChatNavigator.tryOpenMetaAiFromChatsScreen(
                            service, projectId, next.scene,
                            (ev, detail) -> {
                                touchHeartbeat();
                                recordStage(ev, ev, next.scene, "", detail, "", "", "");
                            });
                        if ("ROW_CLICKED".equals(navRes) || "ALREADY_IN_META_AI_CHAT".equals(navRes)) {
                            recoveredFromChats = service.awaitReturnToMetaAiChat(projectId, next.scene, 6500L);
                            if (recoveredFromChats && "ROW_CLICKED".equals(navRes)) {
                                recordStage(WhatsAppCloneImageRecovery.EVENT_CHAT_RECOVERED_FROM_CHATS,
                                    "CHAT_RECOVERED_FROM_CHATS", scene, "",
                                    "Recovered verified Meta AI chat from Chats list after exiting Scene " + scene + " viewer.",
                                    "", "", "");
                            }
                        }
                    }
                    if (!recoveredFromChats) {
                        recordStage(WhatsAppCloneImageRecovery.REASON_RETURN_CHAT_NOT_VERIFIED, "RETURN_CHAT_NOT_VERIFIED", scene,
                            WhatsAppCloneImageRecovery.REASON_RETURN_CHAT_NOT_VERIFIED,
                            "Image saved and verified; unable to safely return from the same viewer to Meta AI chat. Open official chat and press Resume.", "", "", "");
                        return;
                    }
                }
                recordStage(WhatsAppCloneImageRecovery.EVENT_CHAT_RETURN_VERIFIED, "CHAT_RETURN_VERIFIED", scene, "",
                    "Genuine Meta AI chat and composer confirmed after exiting Scene " + scene + " viewer.", "", "", "");
                scene = next.scene;
                activeSceneNumber = scene;
                prompt = next.prompt;
                lastFailedCondition = "";
                lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING;
                lastTapCoords = "";
                lastImageBounds = "";
                recordEvent(WhatsAppCloneLauncher.EVENT_NEXT_SCENE_STARTED, "scene=" + scene + "/" + next.total);
                recordStage(WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED, "NEXT_SCENE", scene, "",
                    "Previous image verified; starting Scene " + scene + "/" + next.total + " in the same Meta AI chat.", "", "", "");
                Thread.sleep(500);
            }
        } finally {
            if (anyVerified && !cancelled) {
                rt.getTaskEngine().recheckWaitingStep("WhatsApp automatic verified images updated.");
            }
        }
    }

    private static void execute(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        String prompt,
        WhatsAppCloneChatVision.Candidate[] saved
    ) throws InterruptedException {
        touchHeartbeat();
        lastForegroundPackage = service.getLiveForegroundPackageName();

        // Stage 0 (V1544): Actively discover & launch verified WhatsApp Clone profile when not already foreground!
        if (!WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) {
            WhatsAppCloneLauncher.LaunchOutcome launch = WhatsAppCloneLauncher.launchOnAndroid(
                service,
                service,
                scene,
                WhatsAppCloneLauncher.DEFAULT_MAX_LAUNCH_RETRIES,
                WhatsAppCloneLauncher.DEFAULT_FOREGROUND_TIMEOUT_MS,
                WhatsAppCloneLauncher.DEFAULT_POLL_INTERVAL_MS,
                (eventName, detail) -> {
                    touchHeartbeat();
                    recordEvent(eventName, detail);
                }
            );
            lastResolvedPackage = launch.targetPackage;
            lastForegroundPackage = launch.actualForegroundPackage;
            lastRetryCount = launch.retryCount;
            lastLaunchAttempted = launch.launchAttempted;
            lastProfileRestricted = launch.profileRestricted;
            lastForegroundVerified = launch.foregroundVerified;
            if (!launch.foregroundVerified) {
                String failStage = launch.profileRestricted
                    ? WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED
                    : WhatsAppCloneLauncher.EVENT_LAUNCH_FAILED;
                recordStage(failStage, failStage, scene, launch.failureReason, launch.detail, "", "", "");
                return;
            }
            recordStage(WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED, "FOREGROUND_VERIFIED", scene, "",
                launch.detail, "", "", "");
        } else {
            lastForegroundVerified = true;
            lastResolvedPackage = lastForegroundPackage;
            recordEvent(WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED,
                "scene=" + scene + ",pkg=" + lastForegroundPackage + ",alreadyForeground=true");
        }

        // V1548/V1550: Reconcile durable submission, attempt lock, and active recovery checkpoint so stale
        // PROMPT_PENDING never causes a resend or skips image recovery after restart, callback loss, or APK update.
        String promptHash = WhatsAppComposerVerifier.shortSha256(prompt);
        JarvisAgentRuntime initRt = JarvisAgentRuntime.getInstance(service);
        JSONObject initArtifacts = initRt.getProjectRepository().loadWorkflowArtifacts(projectId);
        List<String> allPrompts = MetaAiStepAutomation.readSavedImagePrompts(initArtifacts);
        String prevPrompt = (scene > 1 && scene - 2 < allPrompts.size()) ? allPrompts.get(scene - 2) : "";
        String nextPrompt = (scene >= 1 && scene < allPrompts.size()) ? allPrompts.get(scene) : "";
        boolean persistedSubmission = WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(
            initArtifacts, scene, promptHash);
        boolean prevSceneVerifiedOnDisk = scene <= 1 || verifyPersistedSceneFileOnDisk(initRt, projectId, scene - 1);
        if (persistedSubmission) {
            lastSceneCheckpoint = WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(
                scene, promptHash, lastVerifiedCount, initArtifacts, STAGE_SEND_SUBMISSION_VERIFIED);
        }

        // V1547: Fail fast if repeated frames stay stuck with no Meta AI transition (never stall ~40s).
        long deadline = SystemClock.elapsedRealtime() + 20000L;
        int window = -1;
        boolean filled = false;
        boolean verifiedViaReadback = false;
        boolean sawAnyWhatsApp = lastForegroundVerified;
        boolean sawHeaderMeta = false;
        boolean sawComposer = false;
        boolean skipStage2Submission = persistedSubmission;
        int chatRowClickAttempts = 0;
        int chatListScrollAttempts = 0;
        int autoBackFromPrevViewerAttempts = 0;
        boolean welcomeEventRecorded = false;

        // Stage 1 (V1545/V1548): Event-driven transition from WhatsApp Chats list -> exact verified Meta AI row ->
        // Meta AI conversation OR empty-history welcome screen -> skip to recovery if already submitted, else fill prompt.
        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            touchHeartbeat();
            if (WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) sawAnyWhatsApp = true;
            try (Chat c = inspect(service, prompt, prevPrompt, nextPrompt)) {
                if (c != null) {
                    sawHeaderMeta = true;
                    lastWindowId = c.window;
                    if (c.limit) {
                        recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                            "A visible Meta AI quota warning was found. No prompt sent. Stop until the limit resets.", "", "", "");
                        return;
                    }
                    // V1550: If the NEXT scene prompt is already sitting in the composer while THIS scene
                    // is still unverified, NEVER send or overwrite it — recover the current image first!
                    CharSequence compTextRaw = c.composer != null ? c.composer.getText() : null;
                    String compTextStr = compTextRaw != null ? compTextRaw.toString() : "";
                    boolean nextPromptInComposer = !nextPrompt.isEmpty()
                        && WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(compTextStr, prompt, nextPrompt);
                    if (nextPromptInComposer) {
                        window = c.window;
                        skipStage2Submission = true;
                        persistRecoveryCheckpoint(service, projectId, scene,
                            MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING,
                            WhatsAppCloneImageRecovery.REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING,
                            WhatsAppCloneImageRecovery.REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING);
                        recordStage(WhatsAppCloneImageRecovery.REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING,
                            "IMAGE_SEARCH", scene,
                            WhatsAppCloneImageRecovery.REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING,
                            "Next prompt (Scene " + (scene + 1) + ") is already in composer while Scene " + scene
                                + " image is unverified. Blocking Send and recovering Scene " + scene + " image first.",
                            "", "", "");
                        break;
                    }
                    if (c.count > 0 || persistedSubmission) {
                        window = c.window;
                        skipStage2Submission = true;
                        persistSubmissionCheckpoint(service, projectId, scene, promptHash,
                            c.count > 0 ? "PROMPT_ALREADY_VISIBLE" : "PERSISTED_SUBMISSION_RECOVERED");
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED,
                            c.count > 0 ? "PROMPT_ALREADY_VISIBLE" : "PERSISTED_SUBMISSION_RECOVERED",
                            scene, "",
                            "Exact Scene " + scene + " prompt submission verified (win=" + window
                                + ", persisted=" + persistedSubmission + ", visible=" + (c.count > 0)
                                + "). Skipping duplicate send and starting automatic image recovery.",
                            "", "", "");
                        break;
                    }
                    if (c.composer != null && !c.ambiguous) {
                        sawComposer = true;
                        window = c.window;
                        updateComposerDiag(c.composerDiag);
                        if (c.isWelcomeScreen && !welcomeEventRecorded) {
                            welcomeEventRecorded = true;
                            recordStage(WhatsAppCloneChatNavigator.EVENT_WELCOME_SCREEN_VERIFIED, "WELCOME_SCREEN_VERIFIED", scene, "",
                                "Empty-history Meta AI welcome screen verified (suggested prompts + Message composer; no prior history required).", "", "", "");
                        }
                        recordStage(STAGE_META_CHAT_VERIFIED, "META_CHAT_VERIFIED", scene, "",
                            "Official Meta AI chat window verified (badgeNode=" + c.badge
                                + ", welcome=" + c.isWelcomeScreen
                                + ", candidates=" + c.composerDiag.candidatesFound + ").", "", "", "");
                        recordStage(STAGE_COMPOSER_CANDIDATES_FOUND, "COMPOSER_CANDIDATES_FOUND", scene, "",
                            "Editable candidates=" + c.composerDiag.candidatesFound
                                + (c.composerDiag.rejectionNotes.isEmpty() ? "" : ", rejected=" + c.composerDiag.rejectionNotes),
                            "", "", "");
                        recordStage(STAGE_COMPOSER_NODE_SELECTED, "COMPOSER_NODE_SELECTED", scene, "",
                            c.composerDiag.selectedSummary, "", "", "");

                        WhatsAppComposerVerifier.MatchResult directMatch = c.matchPrompt(prompt);
                        if (directMatch.exact) {
                            break;
                        }
                        if (!c.empty()) {
                            // If accessibility reports stale placeholder (e.g. "Message", length=7, hint=false)
                            // or truncated text, run safe read-back BEFORE refusing or overwriting!
                            if (WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE.equals(directMatch.placeholderClass)
                                || WhatsAppComposerVerifier.CLASS_TRUNCATED_CANDIDATE.equals(directMatch.placeholderClass)) {
                                break;
                            }
                            recordStage("DRAFT_NOT_EMPTY", "DRAFT_NOT_EMPTY", scene, "COMPOSER_DRAFT_MISMATCH",
                                "Existing composer text did not match Scene " + scene + " prompt; untouched. "
                                    + c.composerDiag.toCompactSummary(),
                                "", "", "");
                            return;
                        }
                        // Even when c.empty() is true because showingHint=true or mic=false, if a green Send
                        // button or stale placeholder is present, verify in Stage 2 before overwriting!
                        if (c.send != null || (!c.mic && WhatsAppComposerVerifier.isPlaceholderLiteral(c.composer.getText()))) {
                            VisualSendHit peekVisual = findVisualSendHit(service, c.window, c.composerBounds(), c.screenBounds);
                            if (c.send != null || peekVisual != null) {
                                break;
                            }
                        }
                        if (!canAct(service, projectId, scene)) { stop(scene); return; }
                        // V1550 HARD GATE: Never fill a prompt before the previous image is saved and SHA-256 verified!
                        JSONObject preFillArts = initRt.getProjectRepository().loadWorkflowArtifacts(projectId);
                        org.json.JSONArray preFillImgs = preFillArts == null ? null : preFillArts.optJSONArray("generatedImages");
                        int preFillCount = preFillImgs == null ? 0 : preFillImgs.length();
                        boolean preFillAlreadySub = WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(
                            preFillArts, scene, promptHash);
                        WhatsAppCloneImageRecovery.FillSendDecision fillGate =
                            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(
                                scene, preFillCount, prevSceneVerifiedOnDisk, prevSceneVerifiedOnDisk,
                                preFillAlreadySub, false);
                        if (!fillGate.allowed) {
                            skipStage2Submission = true;
                            recordStage(fillGate.reason, "IMAGE_SEARCH", scene, fillGate.reason,
                                "Blocked filling Scene " + scene + " prompt (" + fillGate.detail + ").", "", "", "");
                            if (WhatsAppCloneImageRecovery.REASON_CURRENT_SCENE_ALREADY_SUBMITTED.equals(fillGate.reason)) {
                                break;
                            }
                            return;
                        }
                        // V1545: Click the verified Message composer first so focus/keyboard open naturally.
                        boolean composerClicked = false;
                        try {
                            composerClicked = c.composer.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        } catch (RuntimeException ignored) {}
                        recordStage(WhatsAppCloneChatNavigator.EVENT_COMPOSER_CLICKED, "COMPOSER_CLICKED", scene, "",
                            "Clicked verified Message composer (actionClick=" + composerClicked
                                + ", bounds=" + c.composerBoundsString() + ").", "", "", "");
                        awaitUiTransition(400L);
                        Bundle args = new Bundle();
                        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt);
                        boolean changed = false;
                        try (Chat fresh = inspect(service, prompt, prevPrompt, nextPrompt)) {
                            if (fresh != null && fresh.window == window && !fresh.ambiguous && !fresh.limit && fresh.count == 0
                                && fresh.empty() && canAct(service, projectId, scene) && sameForeground(service, window)
                                && fresh.composer.refresh() && fresh.empty()) {
                                changed = fresh.composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                            }
                        }
                        if (!changed) {
                            recordStage("COMPOSER_FILL_FAILED", "COMPOSER_FILL_FAILED", scene, "COMPOSER_SET_TEXT_FAILED",
                                "Input action not accepted by composer. No send performed.", "", "", "");
                            return;
                        }
                        filled = true;
                        recordStage(WhatsAppCloneChatNavigator.EVENT_PROMPT_INSERTED, "PROMPT_INSERTED", scene, "",
                            "Inserted full Scene " + scene + " prompt (len=" + prompt.length()
                                + ") into Message composer. Keeping keyboard open for Send detection.", "", "", "");
                        break;
                    }
                } else if (sawAnyWhatsApp && WhatsAppCloneImageRecovery.shouldAutoPressBackFromViewer(
                    prevSceneVerifiedOnDisk && scene > 1,
                    WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0,
                    false,
                    autoBackFromPrevViewerAttempts,
                    WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS)) {
                    // V1552: Recover when resuming Scene N while WhatsApp is still stuck inside the
                    // already-verified Scene N-1 fullscreen image viewer (press Back AT MOST ONCE!).
                    autoBackFromPrevViewerAttempts++;
                    recordStage(WhatsAppCloneImageRecovery.EVENT_VIEWER_BACK_PRESSED, "VIEWER_BACK_PRESSED", scene, "",
                        "Previous Scene " + (scene - 1) + " is verified on disk; pressing Back once to exit viewer for Scene " + scene + ".",
                        "", "", "");
                    if (service.returnFromPreviousVerifiedViewerOnce(projectId, scene)) {
                        recordStage(WhatsAppCloneImageRecovery.EVENT_CHAT_RETURN_VERIFIED, "CHAT_RETURN_VERIFIED", scene, "",
                            "Genuine Meta AI chat and composer confirmed after single Back press. Continuing Scene " + scene + ".",
                            "", "", "");
                        awaitUiTransition(500L);
                        continue;
                    }
                    recordStage(WhatsAppCloneImageRecovery.REASON_RETURN_CHAT_NOT_VERIFIED, "RETURN_CHAT_NOT_VERIFIED", scene,
                        WhatsAppCloneImageRecovery.REASON_RETURN_CHAT_NOT_VERIFIED,
                        "Pressed Back once out of Scene " + (scene - 1) + " viewer, but Meta AI chat + composer could not be verified.",
                        "", "", "");
                    return;
                } else if (sawAnyWhatsApp && chatRowClickAttempts < 2) {
                    // V1545: Automatically detect Chats screen & click the exact verified Meta AI row.
                    String navResult = WhatsAppCloneChatNavigator.tryOpenMetaAiFromChatsScreen(
                        service, projectId, scene,
                        (ev, detail) -> {
                            touchHeartbeat();
                            recordStage(ev, ev, scene, "", detail, "", "", "");
                        }
                    );
                    if ("ROW_CLICKED".equals(navResult)) {
                        chatRowClickAttempts++;
                        awaitUiTransition(850L);
                        continue;
                    } else if ("SCROLLED_CHATS_LIST".equals(navResult)) {
                        chatListScrollAttempts++;
                        if (chatListScrollAttempts >= 2) {
                            recordStage("CHAT_NOT_VERIFIED", "CHAT_NOT_VERIFIED", scene,
                                WhatsAppCloneChatNavigator.REASON_META_AI_ROW_NOT_FOUND,
                                "Meta AI verified conversation row was not found in WhatsApp Clone Chats list.", "", "", "");
                            return;
                        }
                        awaitUiTransition(650L);
                        continue;
                    } else if (WhatsAppCloneChatNavigator.REASON_AMBIGUOUS_META_AI_ROW.equals(navResult)
                        || WhatsAppCloneChatNavigator.REASON_CHAT_ROW_CLICK_FAILED.equals(navResult)) {
                        recordStage("CHAT_NOT_VERIFIED", "CHAT_NOT_VERIFIED", scene, navResult,
                            "Unable to safely open verified Meta AI row (" + navResult + "). No personal chat clicked.", "", "", "");
                        return;
                    }
                }
            }
            awaitUiTransition(450L);
        }

        if (!canAct(service, projectId, scene)) { stop(scene); return; }
        if (window < 0) {
            String reason = !sawAnyWhatsApp
                ? "WHATSAPP_WINDOW_NOT_ACTIVE"
                : (!sawHeaderMeta ? "META_AI_HEADER_NOT_VERIFIED" : "COMPOSER_NOT_FOUND");
            recordStage("CHAT_NOT_VERIFIED", "CHAT_NOT_VERIFIED", scene, reason,
                "Chat verification failed (whatsAppActive=" + sawAnyWhatsApp
                    + ", metaHeader=" + sawHeaderMeta + ", composer=" + sawComposer + "). No action performed.",
                "", "", "");
            return;
        }

        Thread.sleep(550);

        // Stage 2: Refresh snapshot, run non-mutating Send detection FIRST (so diagnostics always show it),
        // then verify exact prompt via refreshed accessibility node OR safe clipboard read-back.
        boolean alreadyOutgoing = skipStage2Submission;
        // One fresh trigger per execute() / Scene, not per batch or app launch.
        WhatsAppCloneKeyboardChevron.PostSendTrigger keyboardAfterSend =
            new WhatsAppCloneKeyboardChevron.PostSendTrigger();
        boolean autoAttempt = false;
        boolean manualSendHandoffActive = false;
        String sendMethod = "";
        String sendBoundsStr = "";
        String gestureStatus = "";

        if (!skipStage2Submission) {
        try (Chat c = inspect(service, prompt)) {
            if (c == null || c.window != window || c.ambiguous) {
                recordStage("CHAT_NOT_VERIFIED", "CHAT_NOT_VERIFIED", scene,
                    c == null ? "WINDOW_LOST_AFTER_FILL" : (c.window != window ? "CHAT_WINDOW_CHANGED" : "AMBIGUOUS_CHAT_NODES"),
                    "Unable to re-verify the same Meta AI chat after composer check. No auto-send performed.", "", "", "");
                return;
            }
            if (c.limit) {
                recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                    "Quota warning visible. No send performed.", "", "", "");
                return;
            }
            if (c.count > 0) {
                alreadyOutgoing = true;
                persistSubmissionCheckpoint(service, projectId, scene, promptHash, "PROMPT_ALREADY_VISIBLE");
                recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "PROMPT_ALREADY_VISIBLE", scene, "",
                    "Exact Scene " + scene + " prompt already submitted in chat. No duplicate send.", "", "", "");
            } else {
                WhatsAppComposerVerifier.ComposerDiagnostics cd = c.composerDiag;
                // Refresh once explicitly after keyboard dismiss / paste.
                try { cd.refreshed = c.composer.refresh(); } catch (RuntimeException ignored) {}
                WhatsAppComposerVerifier.MatchResult match = c.matchPrompt(prompt);
                cd.composerTextLength = match.actualLength;
                cd.expectedPromptLength = match.expectedLength;
                cd.placeholderClassification = match.placeholderClass;
                cd.accessibilityTextTruncated = match.truncated;
                cd.expectedHash = match.expectedHash;
                cd.actualHash = match.actualHash;
                cd.promptExactMatch = match.exact;

                // V1547: Capture AT MOST ONE ephemeral screenshot for Stage 2 and share it across
                // Send-icon detection AND badge verification (prevents Android 16 interval throttling!).
                JarvisAccessibilityService.ScreenshotCaptureResult stage2Shot = null;
                Bitmap sharedStage2Bmp = c.screen;
                boolean ownsStage2Bmp = false;
                String stage2CaptureSummary = sharedStage2Bmp != null
                    ? ("REUSED_CHAT_BMP(" + sharedStage2Bmp.getWidth() + "x" + sharedStage2Bmp.getHeight() + ")")
                    : "NOT_CAPTURED";
                if (sharedStage2Bmp == null) {
                    stage2Shot = service.captureCloneChatScreenWithStatus(window);
                    sharedStage2Bmp = stage2Shot.bitmap;
                    ownsStage2Bmp = sharedStage2Bmp != null;
                    stage2CaptureSummary = stage2Shot.summary();
                }
                lastCaptureStatus = stage2CaptureSummary;

                try {
                // Non-mutating Send button detection runs BEFORE the prompt-verification gate so diagnostics
                // always report whether the green Send button is visible alongside composer state.
                recordStage(STAGE_SEND_DETECTION_STARTED, "SEND_DETECTION_STARTED", scene, "",
                    "Scanning accessibility nodes and green circular Send icon beside composer " + c.composerBoundsString() + ".",
                    "", "", "");
                Rect nodeSendBounds = null;
                boolean hasSendNode = c.send != null;
                if (hasSendNode) {
                    Rect sb = new Rect();
                    c.send.getBoundsInScreen(sb);
                    if (!sb.isEmpty()) {
                        nodeSendBounds = sb;
                        sendMethod = "ACCESSIBILITY_NODE";
                        sendBoundsStr = sb.toShortString();
                        cd.sendNodeStatus = "FOUND:" + sendBoundsStr;
                        cd.sendDetectedBounds = sendBoundsStr;
                        recordStage(STAGE_SEND_NODE_FOUND, "SEND_NODE_FOUND", scene, "",
                            "Verified accessibility Send node found at " + sendBoundsStr + ".", sendBoundsStr, sendMethod, "");
                    }
                } else {
                    cd.sendNodeStatus = "NOT_FOUND";
                }

                VisualSendHit visualHit = null;
                if (!hasSendNode) {
                    visualHit = findVisualSendHitFromBitmap(sharedStage2Bmp, c.composerBounds(), c.screenBounds,
                        SystemClock.elapsedRealtime());
                    if (visualHit != null) {
                        sendMethod = "VISUAL_GREEN_SEND";
                        sendBoundsStr = visualHit.bounds.toShortString();
                        cd.sendVisualStatus = "FOUND:" + sendBoundsStr + " (bmp=" + visualHit.screenW + "x" + visualHit.screenH + ")";
                        cd.sendDetectedBounds = sendBoundsStr;
                        recordStage(STAGE_SEND_VISUAL_FOUND, "SEND_VISUAL_FOUND", scene, "",
                            "Detected green circular Send button with white arrow at " + sendBoundsStr
                                + " (screen=" + visualHit.screenW + "x" + visualHit.screenH + ").",
                            sendBoundsStr, sendMethod, "");
                    } else {
                        cd.sendVisualStatus = sharedStage2Bmp == null ? ("SKIPPED:" + stage2CaptureSummary) : "NOT_FOUND";
                    }
                } else {
                    cd.sendVisualStatus = "SKIPPED_NODE_FOUND";
                }

                updateComposerDiag(cd);
                recordStage(STAGE_COMPOSER_TEXT_LENGTH, "COMPOSER_TEXT_LENGTH", scene, "",
                    "len=" + cd.composerTextLength + ", actualHash=" + cd.actualHash, sendBoundsStr, sendMethod, "");
                recordStage(STAGE_EXPECTED_PROMPT_LENGTH, "EXPECTED_PROMPT_LENGTH", scene, "",
                    "expectedLen=" + cd.expectedPromptLength + ", expectedHash=" + cd.expectedHash, sendBoundsStr, sendMethod, "");
                recordStage(STAGE_PLACEHOLDER_CLASSIFICATION, "PLACEHOLDER_CLASSIFICATION", scene, "",
                    cd.placeholderClassification + " (bounds=" + c.composerBoundsString() + ")", sendBoundsStr, sendMethod, "");
                if (cd.accessibilityTextTruncated) {
                    recordStage(STAGE_ACCESSIBILITY_TEXT_TRUNCATED, "ACCESSIBILITY_TEXT_TRUNCATED", scene, "",
                        "Accessibility exposed only " + cd.composerTextLength + "/" + cd.expectedPromptLength
                            + " chars (" + match.reason + ").", sendBoundsStr, sendMethod, "");
                }

                // If accessibility does not match directly, try a short refresh retry + safe clipboard read-back
                // (preserving & restoring prior clipboard) + bounded supplementary OCR (NEVER sole proof!).
                if (!match.exact) {
                    boolean shouldReadback = WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE.equals(match.placeholderClass)
                        || WhatsAppComposerVerifier.CLASS_EMPTY.equals(match.placeholderClass)
                        || WhatsAppComposerVerifier.CLASS_HINT_ONLY.equals(match.placeholderClass)
                        || WhatsAppComposerVerifier.CLASS_TRUNCATED_CANDIDATE.equals(match.placeholderClass);
                    if (shouldReadback) {
                        cd.readbackStarted = true;
                        updateComposerDiag(cd);
                        recordStage(STAGE_COMPOSER_READBACK_STARTED, "COMPOSER_READBACK_STARTED", scene, "",
                            "Accessibility reported " + cd.placeholderClassification + " (len=" + cd.composerTextLength
                                + "/" + cd.expectedPromptLength + "); attempting safe read-back.",
                            sendBoundsStr, sendMethod, "");

                        // Check child/descendant text nodes inside composer parent first (non-mutating).
                        String descendantText = c.descendantTextCandidate(prompt);
                        if (!descendantText.isEmpty()) {
                            WhatsAppComposerVerifier.MatchResult descMatch = WhatsAppComposerVerifier.verifyExactMatch(
                                prompt, descendantText, "", false);
                            cd.readbackHash = descMatch.actualHash;
                            if (descMatch.exact) {
                                match = descMatch;
                                cd.readbackResult = "DESCENDANT_NODE_EXACT_MATCH";
                                verifiedViaReadback = true;
                            }
                        }

                        // Safe selection/copy read-back with clipboard preserve & restore.
                        if (!match.exact) {
                            JarvisAccessibilityService.CloneComposerReadbackResult rb = service.readCloneComposerViaCopy(
                                window, c.composer, prompt.length(), projectId, scene);
                            String rbStatus = rb.status + (rb.clipboardRestored ? ",clipRestored=true" : ",clipRestored=false");
                            if ("READBACK_OK".equals(rb.status)) {
                                WhatsAppComposerVerifier.MatchResult rbMatch = WhatsAppComposerVerifier.verifyExactMatch(
                                    prompt, rb.text, "", false);
                                cd.readbackHash = rbMatch.actualHash;
                                cd.composerTextLength = rbMatch.actualLength;
                                cd.actualHash = rbMatch.actualHash;
                                cd.readbackResult = rbMatch.exact
                                    ? ("READBACK_EXACT_MATCH(len=" + rbMatch.actualLength + "," + rbStatus + ")")
                                    : ("READBACK_" + rbMatch.reason + "(len=" + rbMatch.actualLength + "," + rbStatus + ")");
                                if (rbMatch.exact) {
                                    match = rbMatch;
                                    verifiedViaReadback = true;
                                }
                            } else {
                                cd.readbackResult = rbStatus;
                            }
                        }

                        updateComposerDiag(cd);
                        recordStage(STAGE_COMPOSER_READBACK_RESULT, "COMPOSER_READBACK_RESULT", scene,
                            match.exact ? "" : "READBACK_DID_NOT_VERIFY_EXACT_PROMPT",
                            cd.readbackResult + ", expHash=" + cd.expectedHash
                                + (cd.readbackHash.isEmpty() ? "" : ", rbHash=" + cd.readbackHash),
                            sendBoundsStr, sendMethod, "");
                    }

                    // Supplementary scaled composer crop OCR (diagnostic evidence ONLY — never authorizes Send alone).
                    if (!match.exact) {
                        Bitmap screenBmp = sharedStage2Bmp;
                        {
                            if (screenBmp != null) {
                                Rect cb = c.composerBounds();
                                WhatsAppComposerVerifier.IntRect scaledCrop = WhatsAppComposerVerifier.computeComposerCrop(
                                    cb.left, cb.top, cb.right, cb.bottom,
                                    c.screenBounds.left, c.screenBounds.top, c.screenBounds.right, c.screenBounds.bottom,
                                    screenBmp.getWidth(), screenBmp.getHeight(),
                                    WhatsAppComposerVerifier.CLASS_PLACEHOLDER_STALE_HINT_FALSE.equals(cd.placeholderClassification)
                                );
                                cd.cropBounds = scaledCrop.toShortString()
                                    + " (win=" + c.screenBounds.width() + "x" + c.screenBounds.height()
                                    + ",bmp=" + screenBmp.getWidth() + "x" + screenBmp.getHeight() + ")";
                                WhatsAppComposerVerifier.OcrSupplement ocr = WhatsAppCloneHeaderOcr.inspectComposerSupplementary(
                                    screenBmp,
                                    new Rect(scaledCrop.left, scaledCrop.top, scaledCrop.right, scaledCrop.bottom),
                                    prompt
                                );
                                cd.ocrSummary = ocr.summary();
                            } else {
                                cd.ocrSummary = "ran=false,note=" + stage2CaptureSummary;
                            }
                        }
                    }
                }

                cd.promptExactMatch = match.exact;
                updateComposerDiag(cd);

                if (!match.exact) {
                    String failReason = cd.accessibilityTextTruncated
                        ? "ACCESSIBILITY_TEXT_TRUNCATED"
                        : "PROMPT_NOT_VERIFIED_IN_COMPOSER";
                    recordStage("DRAFT_NOT_VERIFIED", "DRAFT_NOT_VERIFIED", scene, failReason,
                        "Exact Scene " + scene + " prompt not verified in composer (OCR/Send icon alone never authorize send). "
                            + cd.toCompactSummary() + " | " + c.emptyDiagnostics(),
                        sendBoundsStr, sendMethod, "");
                    return;
                }

                recordStage(STAGE_PROMPT_EXACT_MATCH, "PROMPT_EXACT_MATCH", scene, "",
                    "Exact match confirmed via " + (verifiedViaReadback ? "SAFE_READBACK" : "ACCESSIBILITY_NODE")
                        + " (len=" + match.actualLength + "/" + match.expectedLength
                        + ", hash=" + match.expectedHash + ").",
                    sendBoundsStr, sendMethod, "");
                recordStage(STAGE_PROMPT_VERIFIED, "PROMPT_VERIFIED", scene, "",
                    "Exact Scene " + scene + " prompt verified in composer (multilineHeight=" + c.composerHeight() + "px).",
                    sendBoundsStr, sendMethod, "");

                // V1551: If clipboard read-back ran, the pre-readback REUSED_CHAT_BMP may be stale
                // or briefly covered by a selection/copy toolbar. Capture a fresh screenshot right
                // before badge verification so we never reject a genuine visible badge on a stale frame.
                Bitmap badgeBmp = sharedStage2Bmp;
                String badgeCaptureSummary = stage2CaptureSummary;
                boolean ownsBadgeBmp = false;
                if (verifiedViaReadback && stage2CaptureSummary.startsWith("REUSED_CHAT_BMP")) {
                    JarvisAccessibilityService.ScreenshotCaptureResult postRbShot =
                        service.captureCloneChatScreenWithStatus(window);
                    if (postRbShot.bitmap != null) {
                        badgeBmp = postRbShot.bitmap;
                        ownsBadgeBmp = true;
                        badgeCaptureSummary = "FRESH_POST_READBACK(" + postRbShot.summary() + ")";
                        lastCaptureStatus = badgeCaptureSummary;
                    }
                }
                WhatsAppMetaAiIdentityVerifier.IdentityResult identity;
                try {
                    identity = verifyChatIdentityWithCapture(service, projectId, c, badgeBmp, badgeCaptureSummary);
                } finally {
                    if (ownsBadgeBmp && badgeBmp != null) badgeBmp.recycle();
                }
                lastBadgeMethod = identity.primaryMethod;
                lastFailedCondition = identity.failedCondition;
                lastBadgeDiagnostics = "capture=" + lastCaptureStatus + "," + identity.candidateDiagnostics;
                recordStage(WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_DIAGNOSTICS,
                    WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_DIAGNOSTICS, scene, "",
                    lastBadgeDiagnostics, sendBoundsStr, sendMethod, "");
                boolean verifiedBadge = identity.verified;
                if (!verifiedBadge) {
                    JarvisAgentRuntime handoffRt = JarvisAgentRuntime.getInstance(service);
                    JSONObject handoffArtifacts = handoffRt.getProjectRepository().loadWorkflowArtifacts(projectId);
                    boolean handoffNotAttempted = handoffArtifacts == null
                        || handoffArtifacts.optInt(ATTEMPT_KEY, 0) != scene;
                    if (shouldOfferManualSendHandoff(identity.failureReason, match.exact,
                        (hasSendNode || visualHit != null), handoffNotAttempted, c.count > 0, c.limit)) {
                        manualSendHandoffActive = true;
                        recordStage(STAGE_MANUAL_SEND_HANDOFF, "WAITING_USER_MANUAL_SEND", scene,
                            REASON_MANUAL_SEND_READY,
                            "Meta AI badge could not be auto-verified (" + identity.failedCondition
                                + "). Exact Scene " + scene + " prompt is ready with Send visible. "
                                + "Tap Send ONCE manually — JARVIS will automatically detect submission, save, verify, and continue. "
                                + lastBadgeDiagnostics,
                            sendBoundsStr, sendMethod, "");
                    } else {
                        recordStage("BADGE_NOT_VERIFIED", "BADGE_NOT_VERIFIED", scene, identity.failureReason,
                            "Official Meta AI verified badge could not be confirmed (" + identity.failureReason
                                + ", cond=" + identity.failedCondition + "). " + lastBadgeDiagnostics
                                + ". Refusing to send for personal-chat safety.", sendBoundsStr, sendMethod, "");
                        return;
                    }
                } else {
                    recordStage(WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_VERIFIED,
                        WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_VERIFIED, scene, "",
                        "Official Meta AI identity verified via " + identity.primaryMethod
                            + " (" + lastBadgeDiagnostics + ").", sendBoundsStr, sendMethod, "");
                }
                if (manualSendHandoffActive) {
                    // Do NOT auto-click Send. Fall through to Stage 3 read-only observer for automatic continuation.
                } else {

                if (!hasSendNode && visualHit == null) {
                    recordStage("SEND_NOT_FOUND", "SEND_NOT_FOUND", scene, "SEND_BUTTON_NOT_FOUND",
                        "Neither accessibility Send node nor green circular Send button was found beside composer "
                            + c.composerBoundsString() + ". No click performed.", "", "", "");
                    return;
                }

                recordStage(STAGE_SEND_BOUNDS_VERIFIED, "SEND_BOUNDS_VERIFIED", scene, "",
                    "Verified Send target bounds " + sendBoundsStr + " via " + sendMethod + ".", sendBoundsStr, sendMethod, "");

                // Check durable duplicate-send reservation AND strict V1550 save-before-send gate BEFORE clicking/tapping.
                JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
                JSONObject existingArtifacts = rt.getProjectRepository().loadWorkflowArtifacts(projectId);
                org.json.JSONArray existingImgs = existingArtifacts == null ? null : existingArtifacts.optJSONArray("generatedImages");
                int existingVerifiedCount = existingImgs == null ? 0 : existingImgs.length();
                boolean prevOkSend = scene <= 1 || verifyPersistedSceneFileOnDisk(rt, projectId, scene - 1);
                boolean notPreviouslyAttempted = existingArtifacts == null
                    || existingArtifacts.optInt(ATTEMPT_KEY, 0) != scene;
                WhatsAppCloneImageRecovery.FillSendDecision sendGate =
                    WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(
                        scene, existingVerifiedCount, prevOkSend, prevOkSend, !notPreviouslyAttempted, false);
                if (!sendGate.allowed) {
                    recordStage(sendGate.reason, "IMAGE_SEARCH", scene, sendGate.reason,
                        "Blocked sending Scene " + scene + " prompt (" + sendGate.detail + ").",
                        sendBoundsStr, sendMethod, "");
                    return;
                }

                if (!shouldAutoSendWithVerifiedTarget(filled, true, verifiedBadge, match.exact,
                    (hasSendNode || visualHit != null), c.limit, c.count > 0, notPreviouslyAttempted)) {
                    recordStage("DUPLICATE_SEND_GUARDED", "DRAFT_READY_USER_SEND", scene, "SEND_ALREADY_ATTEMPTED_FOR_SCENE",
                        "A previous automated Send attempt was already recorded for Scene " + scene
                            + ". Refusing blind retry; verify the chat manually or open its generated image.",
                        sendBoundsStr, sendMethod, "");
                    return;
                }

                if (!canAct(service, projectId, scene)) { stop(scene); return; }

                // Reserve EXACTLY ONE automated send attempt for this scene BEFORE dispatching any click/gesture.
                final boolean[] reserved = {false};
                final String finalMethod = sendMethod;
                boolean reservationSaved = rt.getProjectRepository().updateWorkflowArtifacts(projectId, a -> {
                    if (a.optInt(ATTEMPT_KEY, 0) == scene) return;
                    if (!MetaAiSourcePolicy.isClone(a)) return;
                    org.json.JSONArray images = a.optJSONArray("generatedImages");
                    if ((images == null ? 0 : images.length()) != scene - 1) return;
                    a.put(ATTEMPT_KEY, scene);
                    a.put(ATTEMPT_METHOD_KEY, finalMethod);
                    reserved[0] = true;
                });

                if (!reservationSaved || !reserved[0]) {
                    recordStage("SEND_RESERVATION_FAILED", "SEND_RESERVATION_FAILED", scene, "SEND_RESERVATION_FAILED",
                        "Could not persist single-attempt Send lock for Scene " + scene + ". No click performed.",
                        sendBoundsStr, sendMethod, "");
                    return;
                }

                // Re-resolve the live verified chat right after disk write before dispatching Send.
                autoAttempt = true;
                recordStage(STAGE_SEND_CLICK_ATTEMPTED, "SEND_CLICK_ATTEMPTED", scene, "",
                    "Attempting Send for Scene " + scene + " via " + sendMethod + " at " + sendBoundsStr + ".",
                    sendBoundsStr, sendMethod, "");

                boolean nodeClicked = false;
                Rect gestureFallbackBounds = null;
                int gestureSrcW = 0, gestureSrcH = 0;
                long gestureCaptureMs = 0L;

                try (Chat fresh = inspect(service, prompt)) {
                    boolean freshPromptOk = fresh != null && (fresh.exact(prompt)
                        || (verifiedViaReadback && fresh.composer != null && fresh.composerBounds().equals(c.composerBounds())));
                    WhatsAppMetaAiIdentityVerifier.IdentityResult freshId =
                        fresh == null ? null : verifyChatIdentity(service, projectId, fresh, null);
                    if (fresh == null || fresh.window != window || fresh.ambiguous || fresh.limit
                        || fresh.count > 0 || !freshPromptOk || !canAct(service, projectId, scene)
                        || freshId == null || !freshId.verified) {
                        recordStage("SEND_ABORTED_PRE_CLICK", "SEND_ABORTED_PRE_CLICK", scene,
                            fresh == null ? "WINDOW_LOST_PRE_CLICK"
                                : (fresh.count > 0 ? "PROMPT_ALREADY_VISIBLE"
                                : (freshId != null && !freshId.verified ? freshId.failureReason : "CHAT_STATE_CHANGED_PRE_CLICK")),
                            "Chat state changed right before Send dispatch. No click performed.",
                            sendBoundsStr, sendMethod, "");
                        if (fresh != null && fresh.count > 0) alreadyOutgoing = true;
                        else return;
                    } else if (fresh.send != null && sameForeground(service, window)
                        && fresh.send.refresh() && fresh.composer.refresh()
                        && freshPromptOk && fresh.safeSend()) {
                        Rect freshSendRect = new Rect();
                        fresh.send.getBoundsInScreen(freshSendRect);
                        sendBoundsStr = freshSendRect.toShortString();
                        nodeClicked = fresh.send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        if (nodeClicked) keyboardAfterSend.onSendDispatchAccepted();
                        gestureFallbackBounds = freshSendRect;
                        gestureSrcW = fresh.screenBounds.width();
                        gestureSrcH = fresh.screenBounds.height();
                        gestureCaptureMs = SystemClock.elapsedRealtime();
                    } else if (fresh.composer != null && sameForeground(service, window)) {
                        VisualSendHit freshHit = findVisualSendHit(service, window, fresh.composerBounds(), fresh.screenBounds);
                        if (freshHit != null) {
                            sendMethod = "VISUAL_GREEN_SEND";
                            sendBoundsStr = freshHit.bounds.toShortString();
                            gestureFallbackBounds = freshHit.bounds;
                            gestureSrcW = freshHit.screenW;
                            gestureSrcH = freshHit.screenH;
                            gestureCaptureMs = freshHit.capturedElapsedMs;
                        } else if (nodeSendBounds != null) {
                            gestureFallbackBounds = nodeSendBounds;
                            gestureSrcW = fresh.screenBounds.width();
                            gestureSrcH = fresh.screenBounds.height();
                            gestureCaptureMs = SystemClock.elapsedRealtime();
                        } else if (visualHit != null) {
                            gestureFallbackBounds = visualHit.bounds;
                            gestureSrcW = visualHit.screenW;
                            gestureSrcH = visualHit.screenH;
                            gestureCaptureMs = visualHit.capturedElapsedMs;
                        }
                    }
                }

                // If accessibility ACTION_CLICK succeeded, wait briefly to see if the prompt left the composer before considering gesture fallback.
                boolean submittedAfterClick = false;
                if (!alreadyOutgoing && nodeClicked) {
                    submittedAfterClick = waitBrieflyForSubmission(service, window, prompt, 1800L);
                    if (submittedAfterClick) {
                        alreadyOutgoing = true;
                        persistSubmissionCheckpoint(service, projectId, scene, promptHash, STAGE_SEND_SUBMISSION_VERIFIED);
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Prompt submitted via Accessibility Send node click (" + sendBoundsStr + ").",
                            sendBoundsStr, sendMethod, "NODE_CLICK_OK");
                    }
                }

                // If node click was unavailable, returned false, OR left the EXACT prompt unchanged in composer,
                // execute AT MOST ONE verified dynamic dispatchGesture tap on the detected Send button bounds.
                if (!alreadyOutgoing && !submittedAfterClick && canAct(service, projectId, scene)) {
                    try (Chat recheck = inspect(service, prompt)) {
                        boolean recheckPromptOk = recheck != null && (recheck.exact(prompt)
                            || (verifiedViaReadback && recheck.composer != null && recheck.count == 0));
                        if (recheck != null && recheck.window == window && recheck.count > 0 && recheck.empty()) {
                            alreadyOutgoing = true;
                            persistSubmissionCheckpoint(service, projectId, scene, promptHash, STAGE_SEND_SUBMISSION_VERIFIED);
                            recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                                "Prompt submission verified before gesture fallback; no extra tap sent.",
                                sendBoundsStr, sendMethod, "NODE_CLICK_DELAYED_OK");
                        } else if (recheck != null && recheck.window == window && !recheck.limit
                            && !recheck.ambiguous && recheckPromptOk
                            && verifyChatIdentity(service, projectId, recheck, null).verified) {
                            if (gestureFallbackBounds == null || gestureSrcW <= 0 || gestureSrcH <= 0
                                || (SystemClock.elapsedRealtime() - gestureCaptureMs) > 3500L) {
                                VisualSendHit freshHit = findVisualSendHit(service, window, recheck.composerBounds(), recheck.screenBounds);
                                if (freshHit != null) {
                                    sendMethod = "VISUAL_GREEN_SEND";
                                    sendBoundsStr = freshHit.bounds.toShortString();
                                    gestureFallbackBounds = freshHit.bounds;
                                    gestureSrcW = freshHit.screenW;
                                    gestureSrcH = freshHit.screenH;
                                    gestureCaptureMs = freshHit.capturedElapsedMs;
                                }
                            }
                            if (gestureFallbackBounds != null && gestureSrcW > 0 && gestureSrcH > 0) {
                                int tapX = gestureFallbackBounds.centerX();
                                int tapY = gestureFallbackBounds.centerY();
                                String methodUsed = nodeClicked ? "NODE_CLICK_THEN_GESTURE"
                                    : (hasSendNode ? "NODE_FALLBACK_GESTURE" : "VISUAL_GREEN_SEND_GESTURE");
                                sendMethod = methodUsed;
                                gestureStatus = service.tapCloneChatSend(
                                    window, tapX, tapY, gestureSrcW, gestureSrcH, gestureCaptureMs, projectId, scene
                                );
                                if ("GESTURE_COMPLETED".equals(gestureStatus)) {
                                    keyboardAfterSend.onSendDispatchAccepted();
                                    recordStage(STAGE_SEND_GESTURE_COMPLETED, "SEND_GESTURE_COMPLETED", scene, "",
                                        "Dynamic dispatchGesture completed at (" + tapX + "," + tapY
                                            + ") inside " + sendBoundsStr + " (source=" + gestureSrcW + "x" + gestureSrcH + ").",
                                        sendBoundsStr, sendMethod, gestureStatus);
                                } else {
                                    recordStage("SEND_GESTURE_FAILED", "SEND_GESTURE_FAILED", scene, gestureStatus,
                                        "dispatchGesture did not complete (" + gestureStatus + ") at (" + tapX + "," + tapY
                                            + ") inside " + sendBoundsStr + ". No blind retry performed.",
                                        sendBoundsStr, sendMethod, gestureStatus);
                                    return;
                                }
                            } else {
                                recordStage("SEND_NOT_FOUND", "SEND_NOT_FOUND", scene, "SEND_GESTURE_BOUNDS_UNAVAILABLE",
                                    "Node click did not submit and fresh Send button bounds could not be re-verified. No blind tap performed.",
                                    sendBoundsStr, sendMethod, "NO_BOUNDS");
                                return;
                            }
                        }
                    }
                }
                } // end else (!manualSendHandoffActive)
                } finally {
                    if (ownsStage2Bmp && sharedStage2Bmp != null) sharedStage2Bmp.recycle();
                }
            }
        }
        } // end if (!skipStage2Submission)

        // Stage 3 (V1548-V1553): Complete automatic image recovery state machine:
        // PROMPT_SUBMISSION_VERIFIED -> KEYBOARD_DISMISS (safe) -> SCROLL_TO_BOTTOM / SCROLL_FORWARD
        // -> IMAGE_SEARCH -> IMAGE_CARD_VERIFIED -> IMAGE_TAP -> VIEWER_VERIFIED -> DOWNLOAD
        // -> FILE_VERIFIED -> SCENE_COMPLETED -> NEXT_SCENE.
        deadline = SystemClock.elapsedRealtime() + (manualSendHandoffActive ? 180000L : 150000L);
        boolean outgoing = alreadyOutgoing;
        boolean recoveryStartedEmitted = false;
        boolean anchorVerifiedEmitted = false;
        boolean waitingAnchorLogged = false;
        boolean keyboardOpenLogged = false;
        boolean partialImageLogged = false;
        int keyboardDismissAttempts = 0;
        int keyboardProofMisses = 0;
        int closedKeyboardObservations = 0;
        int scrollBottomClicks = 0;
        int scrollAttempts = 0;
        int tapAttempts = 0;
        ImageTapReadiness imageTapReadiness = new ImageTapReadiness();
        int chatRecoveryAttempts = 0;
        int lastPromptBottomSeen = 0;
        long missingSince = 0L;
        String lastCardDiag = "";

        if (outgoing) {
            lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING;
            persistRecoveryCheckpoint(service, projectId, scene,
                MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING,
                WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED, "");
            recoveryStartedEmitted = true;
            recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED, "IMAGE_SEARCH", scene, "",
                "Starting automatic image recovery for Scene " + scene + " (win=" + window
                    + ", checkpoint=" + lastSceneCheckpoint + ", persisted=" + persistedSubmission + ").",
                sendBoundsStr, sendMethod, gestureStatus);
        }

        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            touchHeartbeat();
            // V1553: Pass prevPrompt and nextPrompt so long collapsed outgoing prompts (70-139 char prefix)
            // still anchor accurately without colliding with neighboring scenes!
            try (Chat c = inspect(service, prompt, prevPrompt, nextPrompt)) {
                if (c != null) {
                    if (c.window != window) {
                        if (chatRecoveryAttempts > 0 && c.header != null && c.header.meta
                            && !c.header.personalOrGroupConflict && !c.header.fakeTitleVariant) {
                            // Re-entered the verified Meta AI chat window after safe Chats-list recovery.
                            window = c.window;
                            lastWindowId = c.window;
                            recordStage(WhatsAppCloneImageRecovery.EVENT_CHAT_RECOVERED_FROM_CHATS,
                                "CHAT_RECOVERED_FROM_CHATS", scene, "",
                                "Verified Meta AI chat re-attached cleanly on window=" + window + " without resending Scene " + scene + ".",
                                sendBoundsStr, sendMethod, gestureStatus);
                        } else {
                            recordStage("CHAT_CHANGED", "CHAT_CHANGED", scene, "CHAT_WINDOW_CHANGED",
                                "Chat window changed (expected=" + window + ", actual=" + c.window + "). No further action.",
                                sendBoundsStr, sendMethod, gestureStatus);
                            return;
                        }
                    }
                    missingSince = 0L;
                    lastWindowId = c.window;
                    if (c.limit) {
                        recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                            "Meta AI quota warning. No retry and no source switch.", sendBoundsStr, sendMethod, gestureStatus);
                        return;
                    }
                    if (!outgoing && c.count > 0 && !c.ambiguous) {
                        outgoing = true;
                        persistSubmissionCheckpoint(service, projectId, scene, promptHash, STAGE_SEND_SUBMISSION_VERIFIED);
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Exact outgoing Scene " + scene + " prompt confirmed (win=" + window + ").",
                            sendBoundsStr, sendMethod, gestureStatus);
                        if (!recoveryStartedEmitted) {
                            recoveryStartedEmitted = true;
                            lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING;
                            persistRecoveryCheckpoint(service, projectId, scene,
                                MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING,
                                WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED, "");
                            recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED, "IMAGE_SEARCH", scene, "",
                                "Starting automatic image recovery for Scene " + scene + " (win=" + window + ").",
                                sendBoundsStr, sendMethod, gestureStatus);
                        }
                    }
                    if (outgoing && c.count > 0 && c.promptBottom > 0) {
                        lastPromptBottomSeen = c.promptBottom;
                        if (!anchorVerifiedEmitted) {
                            anchorVerifiedEmitted = true;
                            recordStage(WhatsAppCloneImageRecovery.EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED, "IMAGE_SEARCH", scene, "",
                                "Verified current Scene " + scene + " prompt anchor bottom=" + c.promptBottom
                                    + "px (nextPromptTop=" + c.nextPromptTop + ", win=" + c.window + ").",
                                sendBoundsStr, sendMethod, gestureStatus);
                        }
                    }
                    // The keyboard is a separate, per-Send UI step. Do not wait for a
                    // long/collapsed outgoing bubble to be identified before hiding it.
                    // This never sets outgoing, persists submission, or authorizes image recovery.
                    boolean postSendKeyboardReady = keyboardAfterSend.ready(
                        outgoing || (c.count > 0 && !c.ambiguous),
                        c.postSendComposerCleared(),
                        c.header.meta && !c.header.personalOrGroupConflict && !c.header.fakeTitleVariant);
                    if (postSendKeyboardReady && !c.ambiguous) {
                        // A raised compact Message box can reveal the docked keyboard even
                        // when Android temporarily omits its IME window.
                        WhatsAppCloneKeyboardChevron.ComposerPosition keyboardPosition =
                            service.cloneKeyboardComposerPosition(c.composer);
                        boolean keyboardLifted = keyboardPosition == WhatsAppCloneKeyboardChevron.ComposerPosition.LIFTED;
                        boolean keyboardReturned = keyboardPosition == WhatsAppCloneKeyboardChevron.ComposerPosition.RETURNED;
                        boolean keyboardNeedsDismiss = keyboardLifted || (c.keyboardOpen && !keyboardReturned);
                        // Missing or animating composer geometry is not a closed keyboard.
                        // Wait for a new live snapshot, without consuming a physical-tap retry.
                        if (!keyboardLifted && !keyboardReturned) {
                            closedKeyboardObservations = 0;
                            Thread.sleep(200L);
                            continue;
                        }
                        closedKeyboardObservations = WhatsAppCloneKeyboardChevron.nextClosedObservation(
                            closedKeyboardObservations, keyboardPosition, false);
                        if (keyboardReturned) {
                            // The IME may be briefly listed even after the composer returns.
                            // Allow image recovery only after stable returned geometry.
                            if (closedKeyboardObservations < 2) {
                                Thread.sleep(200L);
                                continue;
                            }
                            keyboardDismissAttempts = 0;
                            keyboardProofMisses = 0;
                            keyboardOpenLogged = false;
                        }
                        if (keyboardNeedsDismiss && !keyboardOpenLogged) {
                            keyboardOpenLogged = true;
                            recordStage(WhatsAppCloneImageRecovery.EVENT_KEYBOARD_OPEN_DETECTED, "IMAGE_SEARCH", scene, "",
                                "Soft keyboard remains open after Scene " + scene + " Send (outgoingVerified=" + outgoing + ", imeTop=" + c.imeTop
                                    + ", composerTop=" + c.composerTop() + ", win=" + c.window + ").",
                                sendBoundsStr, sendMethod, gestureStatus);
                        }

                        // While the composer is visibly lifted, never substitute a chat scroll or
                        // viewer action for the keyboard dismissal, even after bounded retries.
                        if (keyboardLifted && keyboardDismissAttempts >= WhatsAppCloneImageRecovery.MAX_KEYBOARD_DISMISS_ATTEMPTS) {
                            recordStage(WhatsAppCloneImageRecovery.REASON_KEYBOARD_DISMISS_FAILED, "IMAGE_SEARCH", scene,
                                WhatsAppCloneImageRecovery.REASON_KEYBOARD_DISMISS_FAILED,
                                "Keyboard remains visible after safe keyboard-hide attempts. No chat scroll or chat Back performed. "
                                    + service.getCloneKeyboardDismissDiagnostic(),
                                sendBoundsStr, sendMethod, gestureStatus);
                            return;
                        }
                        if (WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(
                            postSendKeyboardReady, keyboardNeedsDismiss, false, true,
                            keyboardDismissAttempts, WhatsAppCloneImageRecovery.MAX_KEYBOARD_DISMISS_ATTEMPTS)) {
                            keyboardDismissAttempts++;
                            recordStage(WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISS_ATTEMPTED, "IMAGE_SEARCH", scene, "",
                                "Dismissing open soft keyboard safely inside verified Meta AI chat ("
                                    + keyboardDismissAttempts + "/" + WhatsAppCloneImageRecovery.MAX_KEYBOARD_DISMISS_ATTEMPTS
                                    + ", imeTop=" + c.imeTop + ", win=" + c.window + ", outgoingVerified=" + outgoing + ").",
                                sendBoundsStr, sendMethod, gestureStatus);
                            String kbRes = service.dismissCloneSoftKeyboardSafely(c.window, projectId, scene, c.composer, keyboardDismissAttempts);
                            String keyboardDiag = service.getCloneKeyboardDismissDiagnostic();
                            if ("DISMISSED".equals(kbRes)) {
                                // A later IME reopen gets its own bounded hide attempts.
                                keyboardDismissAttempts = 0;
                                keyboardProofMisses = 0;
                                recordStage(WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISSED, "IMAGE_SEARCH", scene, "",
                                    "Soft keyboard dismissed safely; verified same Meta AI chat stayed active (win=" + c.window + "). " + keyboardDiag,
                                    sendBoundsStr, sendMethod, gestureStatus);
                                Thread.sleep(150L);
                                continue;
                            } else if ("NOT_OPEN".equals(kbRes)) {
                                // Never fall through using this pre-dismiss snapshot.
                                keyboardDismissAttempts = 0;
                                Thread.sleep(200L);
                                continue;
                            } else if ("KEYBOARD_NOT_PROVEN".equals(kbRes) && keyboardProofMisses++ < 3) {
                                // Android may briefly omit the IME window or throttle screenshots.
                                // No action was dispatched; retry proof, not a blind tap.
                                keyboardDismissAttempts--;
                                Thread.sleep(250L);
                                continue;
                            } else if ("CANCELLED".equals(kbRes)) {
                                return;
                            } else if ("CHAT_EXITED".equals(kbRes)) {
                                recordStage("CHAT_RECOVERY_PENDING", "IMAGE_SEARCH", scene, "",
                                    "Keyboard dismiss left chat window; attempting safe verified Meta AI row recovery without resending.",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                missingSince = 0L;
                                Thread.sleep(450L);
                                continue;
                            } else {
                                recordStage(WhatsAppCloneImageRecovery.REASON_KEYBOARD_DISMISS_FAILED, "IMAGE_SEARCH", scene, "",
                                    "Keyboard dismiss returned " + kbRes + "; re-inspecting keyboard before image recovery. " + keyboardDiag,
                                    sendBoundsStr, sendMethod, gestureStatus);
                                Thread.sleep(450L);
                                continue;
                            }
                        }

                    }
                    if (!outgoing && !waitingAnchorLogged && !c.ambiguous
                        && keyboardAfterSend.wasDispatchAccepted() && c.postSendComposerCleared()
                        && postSendKeyboardReady) {
                        waitingAnchorLogged = true;
                        recordStage("WAITING_FOR_CURRENT_PROMPT_ANCHOR", "IMAGE_SEARCH", scene, "",
                            "Scene " + scene + " Send accepted and composer cleared; waiting for exact outgoing prompt anchor"
                                + " (matches=" + c.count + ", promptBottom=" + c.promptBottom + ", win=" + c.window + ").",
                            sendBoundsStr, sendMethod, gestureStatus);
                    }
                    if (outgoing && !c.ambiguous && postSendKeyboardReady) {
                        // Allow cross-viewport recovery when submission was already durably verified for this scene.
                        boolean crossViewportAllowed = (c.count == 0) && (anchorVerifiedEmitted || persistedSubmission || alreadyOutgoing);
                        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED, "IMAGE_SEARCH", scene, "",
                            "Searching current-scene image card (promptBottom=" + c.promptBottom
                                + ", cards=" + c.cardNodes.size()
                                + ", images=" + c.images.size()
                                + ", imeOpen=" + c.keyboardOpen
                                + ", imeTop=" + c.imeTop
                                + ", scrollBottomFab=" + (c.scrollToBottomNode != null)
                                + ", crossViewport=" + crossViewportAllowed
                                + ", scroll=" + scrollAttempts + "/" + WhatsAppCloneImageRecovery.MAX_SCROLL_ATTEMPTS
                                + ", win=" + c.window + ").",
                            sendBoundsStr, sendMethod, gestureStatus);

                        OpenArtworkResult openRes = tryRecoverAndOpenArtwork(
                            service, projectId, scene, prompt, c, crossViewportAllowed, imageTapReadiness,
                            sendBoundsStr, sendMethod, gestureStatus
                        );
                        lastCardDiag = openRes.detail;
                        if (openRes.opened && openRes.candidate != null) {
                            saveAndVerifyFromOpenViewer(
                                service, projectId, scene, openRes.candidate, openRes.detail,
                                sendBoundsStr, sendMethod, gestureStatus, saved
                            );
                            return;
                        } else if (openRes.waitingForReadyArtwork) {
                            // Placeholder, missing screenshot or changing pixels: no tap budget
                            // consumed and no scroll away from a generating card.
                            recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_NOT_VISIBLE, "WAITING_IMAGE_READY", scene, "",
                                "Waiting for Scene " + scene + " artwork to finish (" + openRes.detail + ").",
                                sendBoundsStr, sendMethod, gestureStatus);
                            Thread.sleep(250L);
                            continue;
                        } else if (openRes.tapAttempted) {
                            tapAttempts = imageTapReadiness.recordFailedTap(openRes.candidate);
                            lastFailedCondition = openRes.failureReason;
                            if (tapAttempts >= WhatsAppCloneImageRecovery.MAX_TAP_ATTEMPTS_PER_CARD) {
                                persistRecoveryCheckpoint(service, projectId, scene,
                                    MetaAiStepAutomation.CHECKPOINT_IMAGE_READY,
                                    openRes.failureReason, openRes.failureReason);
                                recordStage(openRes.failureReason, "IMAGE_TAP_FAILED", scene, openRes.failureReason,
                                    "Card tap did not open fullscreen viewer after " + tapAttempts + " attempts (" + openRes.detail + ").",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                return;
                            }
                        } else {
                            if (openRes.partialImageDetected && !partialImageLogged) {
                                partialImageLogged = true;
                                recordStage(WhatsAppCloneImageRecovery.EVENT_PARTIAL_IMAGE_DETECTED, "IMAGE_SEARCH", scene, "",
                                    "Detected partially visible Scene " + scene + " image below long prompt ("
                                        + openRes.detail + ", imeTop=" + c.imeTop + "). Scrolling to reveal full card.",
                                    sendBoundsStr, sendMethod, gestureStatus);
                            }
                            recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_NOT_VISIBLE, "IMAGE_SEARCH", scene, "",
                                "Scene " + scene + " image card not fully visible yet (" + openRes.detail + ").",
                                sendBoundsStr, sendMethod, gestureStatus);

                            WhatsAppCloneImageRecovery.RecoveryNavAction nav =
                                WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                                    outgoing,
                                    c.keyboardOpen,
                                    false,
                                    true,
                                    false,
                                    openRes.partialImageDetected,
                                    c.scrollToBottomNode != null && c.scrollToBottomCard != null,
                                    c.scrollable != null,
                                    keyboardDismissAttempts,
                                    WhatsAppCloneImageRecovery.MAX_KEYBOARD_DISMISS_ATTEMPTS,
                                    scrollBottomClicks,
                                    WhatsAppCloneImageRecovery.MAX_SCROLL_BOTTOM_CLICKS,
                                    scrollAttempts,
                                    WhatsAppCloneImageRecovery.MAX_SCROLL_ATTEMPTS
                                );
                            if (nav == WhatsAppCloneImageRecovery.RecoveryNavAction.TAP_SCROLL_TO_BOTTOM
                                && c.scrollToBottomNode != null && c.scrollToBottomCard != null) {
                                recordStage(WhatsAppCloneImageRecovery.EVENT_SCROLL_TO_BOTTOM_FOUND, "IMAGE_SEARCH", scene, "",
                                    "Found WhatsApp scroll-to-bottom button at " + c.scrollToBottomCard.boundsString()
                                        + " (win=" + c.window + ").",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                boolean clicked = false;
                                try {
                                    c.scrollToBottomNode.refresh();
                                    if (c.scrollToBottomNode.isEnabled() && c.scrollToBottomNode.isClickable()) {
                                        clicked = c.scrollToBottomNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                                    }
                                } catch (RuntimeException ignored) {}
                                if (!clicked && sameForeground(service, c.window)) {
                                    clicked = service.tapCloneScrollToBottomButton(
                                        c.window,
                                        c.scrollToBottomCard.centerX(),
                                        c.scrollToBottomCard.centerY(),
                                        c.screenBounds.width(),
                                        c.screenBounds.height(),
                                        projectId,
                                        scene
                                    );
                                }
                                scrollBottomClicks++;
                                recordStage(WhatsAppCloneImageRecovery.EVENT_SCROLL_TO_BOTTOM_CLICKED, "IMAGE_SEARCH", scene, "",
                                    "Scroll-to-bottom click " + scrollBottomClicks + "/"
                                        + WhatsAppCloneImageRecovery.MAX_SCROLL_BOTTOM_CLICKS
                                        + " (clicked=" + clicked + ", bounds=" + c.scrollToBottomCard.boundsString()
                                        + ", win=" + c.window + ").",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                Thread.sleep(clicked ? 750L : 450L);
                                continue;
                            } else if (nav == WhatsAppCloneImageRecovery.RecoveryNavAction.SCROLL_FORWARD
                                && c.scrollable != null) {
                                boolean scrolled = false;
                                try {
                                    scrolled = c.scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                                } catch (RuntimeException ignored) {}
                                scrollAttempts++;
                                recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_AUTO_SCROLL, "IMAGE_SEARCH", scene, "",
                                    "Auto-scroll " + scrollAttempts + "/" + WhatsAppCloneImageRecovery.MAX_SCROLL_ATTEMPTS
                                        + " (ACTION_SCROLL_FORWARD=" + scrolled + ", win=" + c.window + ").",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                Thread.sleep(scrolled ? 650L : 450L);
                                continue;
                            }
                        }
                    }
                } else if ((outgoing || keyboardAfterSend.wasDispatchAccepted())
                    && service.isCloneReturnChatVerified()) {
                    // During IME transitions the full composer/card inspector may briefly return null.
                    // A positively verified chat with a raised Message box is NOT the image viewer.
                    missingSince = 0L;
                    awaitUiTransition(200L);
                    continue;
                } else if (outgoing && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0) {
                    if (!canAct(service, projectId, scene)) { stop(scene); return; }
                    // V1552: NEVER fire-and-forget delegateSave() and drop out of runBatch with saved[0] == null!
                    // Observe saver completion, verify file + SHA-256 on disk, clear stale recovery status,
                    // set saved[0], and return to runBatch so automatic Back -> Next Scene always fires.
                    WhatsAppCloneChatVision.Candidate viewerMarker =
                        new WhatsAppCloneChatVision.Candidate(new Rect(), java.util.Collections.emptyList());
                    saveAndVerifyFromOpenViewer(
                        service, projectId, scene, viewerMarker, "DIRECT_VIEWER_OPEN",
                        sendBoundsStr, sendMethod, gestureStatus, saved
                    );
                    return;
                } else {
                    // V1553: Safely reconcile CHAT_LEFT_FOREGROUND when sitting on the WhatsApp Clone Chats screen.
                    boolean viewerNow = WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0;
                    if (WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(
                        outgoing || persistedSubmission,
                        viewerNow,
                        WhatsAppCloneAccessProbe.activeWhatsAppVisible(service),
                        chatRecoveryAttempts,
                        WhatsAppCloneImageRecovery.MAX_CHAT_RECOVERY_ATTEMPTS)) {
                        final String fSendBounds = sendBoundsStr;
                        final String fSendMethod = sendMethod;
                        final String fGesture = gestureStatus;
                        String navResult = WhatsAppCloneChatNavigator.tryOpenMetaAiFromChatsScreen(
                            service, projectId, scene,
                            (ev, detail) -> {
                                touchHeartbeat();
                                recordStage(ev, ev, scene, "", detail, fSendBounds, fSendMethod, fGesture);
                            });
                        if ("ROW_CLICKED".equals(navResult)) {
                            chatRecoveryAttempts++;
                            missingSince = 0L;
                            recordStage(WhatsAppCloneImageRecovery.EVENT_CHAT_RECOVERED_FROM_CHATS,
                                "CHAT_RECOVERED_FROM_CHATS", scene, "",
                                "Re-opened verified Meta AI row from Chats screen (" + chatRecoveryAttempts + "/"
                                    + WhatsAppCloneImageRecovery.MAX_CHAT_RECOVERY_ATTEMPTS
                                    + ") to continue Scene " + scene + " image recovery without duplicating prompt.",
                                sendBoundsStr, sendMethod, gestureStatus);
                            awaitUiTransition(900L);
                            continue;
                        }
                    }
                    if (missingSince == 0L) missingSince = SystemClock.elapsedRealtime();
                    if (SystemClock.elapsedRealtime() - missingSince > 7000L) {
                        recordStage("CHAT_LEFT", "CHAT_LEFT", scene, "CHAT_LEFT_FOREGROUND",
                            "Verified chat no longer visible. Stopped without further action; keep Meta AI chat open and press Resume.",
                            sendBoundsStr, sendMethod, gestureStatus);
                        return;
                    }
                }
            }
            Thread.sleep(650L);
        }

        if (!canAct(service, projectId, scene)) { stop(scene); return; }
        String finalReason = outgoing ? "NEW_IMAGE_NOT_OPENED" : "SEND_SUBMISSION_NOT_VERIFIED";
        persistRecoveryCheckpoint(service, projectId, scene,
            outgoing ? MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING : MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING,
            finalReason, finalReason);
        recordStage(finalReason, finalReason, scene, finalReason,
            outgoing
                ? ("Prompt was submitted (checkpoint=" + lastSceneCheckpoint + ", scrolls=" + scrollAttempts
                    + ", lastPromptBottom=" + lastPromptBottomSeen + ", lastCard=" + lastCardDiag
                    + "), but new landscape image was not opened in time.")
                : ("Send dispatched (" + sendMethod + (gestureStatus.isEmpty() ? "" : ", gesture=" + gestureStatus)
                    + ") but outgoing prompt bubble was not confirmed. Check the chat before retrying."),
            sendBoundsStr, sendMethod, gestureStatus);
    }

    /**
     * V1552 unified open-viewer saver:
     * Observes WhatsAppCloneVisualSaver to completion (never fire-and-forget!), verifies saved
     * file + valid 64-hex SHA-256 on disk, persists IMAGE_VERIFIED, clears stale recovery status,
     * and sets {@code saved[0]} so {@code runBatch} automatically presses Back once and advances.
     */
    private static void saveAndVerifyFromOpenViewer(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        WhatsAppCloneChatVision.Candidate candidate,
        String viewerDetail,
        String sendBoundsStr,
        String sendMethod,
        String gestureStatus,
        WhatsAppCloneChatVision.Candidate[] saved
    ) throws InterruptedException {
        lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING;
        persistRecoveryCheckpoint(service, projectId, scene,
            MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, "");
        recordEvent(WhatsAppCloneLauncher.EVENT_IMAGE_GENERATED, "scene=" + scene + ",pkg=" + lastForegroundPackage);
        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED, "VIEWER_VERIFIED", scene, "",
            "Fullscreen viewer verified for Scene " + scene + " (" + viewerDetail + "). Starting safe download.",
            sendBoundsStr, sendMethod, gestureStatus);
        int downloadRetriesDone = 0;
        while (canAct(service, projectId, scene)) {
            if (!WhatsAppCloneVisualSaver.isRunning()
                && !delegateAutomaticSave(service, projectId, scene, candidate)) {
                if (WhatsAppCloneImageRecovery.shouldRetryDownload("AUTO_SAVE_UNAVAILABLE", false,
                    downloadRetriesDone, WhatsAppCloneImageRecovery.MAX_DOWNLOAD_RETRIES)) {
                    downloadRetriesDone++;
                    Thread.sleep(700L);
                    continue;
                }
                persistRecoveryCheckpoint(service, projectId, scene,
                    MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING,
                    "AUTO_SAVE_UNAVAILABLE", "AUTO_SAVE_UNAVAILABLE");
                recordStage("AUTO_SAVE_UNAVAILABLE", "AUTO_SAVE_UNAVAILABLE", scene, "AUTO_SAVE_UNAVAILABLE",
                    "Viewer opened but automatic saver could not start. Check the selected image manually.",
                    sendBoundsStr, sendMethod, gestureStatus);
                return;
            }
            long saveDeadline = SystemClock.elapsedRealtime() + 75000L;
            while (!cancelled && WhatsAppCloneVisualSaver.isRunning()
                && SystemClock.elapsedRealtime() < saveDeadline) {
                touchHeartbeat();
                Thread.sleep(400L);
            }
            JSONObject result = WhatsAppCloneVisualSaver.result();
            String saveStatus = result.optString("status", "AUTO_SAVE_STOPPED");
            String shaHex = result.optString("sha256", "");
            JarvisAgentRuntime checkRt = JarvisAgentRuntime.getInstance(service);
            boolean diskVerified = "VERIFIED".equals(saveStatus)
                && WhatsAppCloneImageRecovery.isValidSha256Hex(shaHex)
                && verifyPersistedSceneFileOnDisk(checkRt, projectId, scene);
            if (!cancelled && !WhatsAppCloneVisualSaver.isRunning()
                && result.optInt("scene") == scene && diskVerified) {
                saved[0] = candidate;
                lastVerifiedCount = Math.max(lastVerifiedCount, scene);
                lastFailedCondition = "";
                lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED;
                persistRecoveryCheckpoint(service, projectId, scene,
                    MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED,
                    STAGE_IMAGE_VERIFIED, "");
                recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED, "DOWNLOAD", scene, "",
                    "Scene " + scene + " image downloaded from verified Meta AI viewer.",
                    sendBoundsStr, sendMethod, gestureStatus);
                recordStage(STAGE_IMAGE_DOWNLOADED, "IMAGE_DOWNLOADED", scene, "",
                    "Scene " + scene + " image downloaded from verified Meta AI viewer.",
                    sendBoundsStr, sendMethod, gestureStatus);
                recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED, "FILE_VERIFIED", scene, "",
                    "Scene " + scene + " SHA-256 verified (" + shaHex.substring(0, Math.min(12, shaHex.length())) + ").",
                    sendBoundsStr, sendMethod, gestureStatus);
                recordStage(STAGE_IMAGE_VERIFIED, "SCENE_COMPLETED", scene, "",
                    "Scene " + scene + " downloaded, matched, and SHA-256 verified. Exiting viewer automatically.",
                    sendBoundsStr, sendMethod, gestureStatus);
                return;
            }
            if (WhatsAppCloneVisualSaver.isRunning()) WhatsAppCloneVisualSaver.cancel();
            boolean alreadyTapped = "DOWNLOAD_TAPPED".equals(saveStatus) || "IMPORT_REQUIRED".equals(saveStatus);
            if (WhatsAppCloneImageRecovery.shouldRetryDownload(saveStatus, alreadyTapped,
                downloadRetriesDone, WhatsAppCloneImageRecovery.MAX_DOWNLOAD_RETRIES)) {
                downloadRetriesDone++;
                recordStage("DOWNLOAD_RETRY", "DOWNLOAD", scene, "",
                    "Retrying download on current Scene " + scene + " image without regenerating ("
                        + downloadRetriesDone + "/" + WhatsAppCloneImageRecovery.MAX_DOWNLOAD_RETRIES
                        + ", prev=" + saveStatus + ").",
                    sendBoundsStr, sendMethod, gestureStatus);
                Thread.sleep(900L);
                continue;
            }
            persistRecoveryCheckpoint(service, projectId, scene,
                MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING,
                "AUTO_SAVE_STOPPED", saveStatus);
            recordStage("AUTO_SAVE_STOPPED", "AUTO_SAVE_STOPPED", scene, saveStatus,
                result.optString("detail", "Check Gallery before retrying."),
                sendBoundsStr, sendMethod, gestureStatus);
            return;
        }
    }

    private static boolean waitBrieflyForSubmission(
        JarvisAccessibilityService service,
        int window,
        String prompt,
        long timeoutMs
    ) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end && !cancelled) {
            Thread.sleep(350);
            try (Chat c = inspect(service, prompt)) {
                if (c == null || c.window != window) continue;
                if (c.count > 0 && c.empty() && !c.ambiguous) return true;
            }
        }
        return false;
    }

    private static final class VisualSendHit {
        final Rect bounds;
        final int screenW;
        final int screenH;
        final long capturedElapsedMs;

        VisualSendHit(Rect bounds, int screenW, int screenH, long capturedElapsedMs) {
            this.bounds = bounds;
            this.screenW = screenW;
            this.screenH = screenH;
            this.capturedElapsedMs = capturedElapsedMs;
        }
    }

    private static VisualSendHit findVisualSendHit(JarvisAccessibilityService service, int window,
                                                   Rect composerBounds, Rect windowBounds) {
        if (composerBounds == null || composerBounds.isEmpty()) return null;
        JarvisAccessibilityService.ScreenshotCaptureResult shot = service.captureCloneChatScreenWithStatus(window);
        if (shot.bitmap == null) return null;
        try {
            return findVisualSendHitFromBitmap(shot.bitmap, composerBounds, windowBounds, SystemClock.elapsedRealtime());
        } finally {
            shot.bitmap.recycle();
        }
    }

    private static VisualSendHit findVisualSendHitFromBitmap(Bitmap screen, Rect composerBounds,
                                                             Rect windowBounds, long capturedMs) {
        if (screen == null || composerBounds == null || composerBounds.isEmpty()) return null;
        int w = screen.getWidth();
        int h = screen.getHeight();
        Rect mappedComposer = composerBounds;
        if (windowBounds != null && !windowBounds.isEmpty()) {
            WhatsAppMetaAiIdentityVerifier.MappedBounds mc =
                WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                    composerBounds.left, composerBounds.top, composerBounds.right, composerBounds.bottom,
                    windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom, w, h);
            if (!mc.bounds.isEmpty()) {
                mappedComposer = new Rect(mc.bounds.left, mc.bounds.top, mc.bounds.right, mc.bounds.bottom);
            }
        }
        int searchL = Math.max(Math.round(w * 0.60f), Math.min(mappedComposer.right - w / 10, Math.round(w * 0.72f)));
        int searchT = Math.max(0, mappedComposer.top - w / 6);
        int searchR = w;
        int searchB = Math.min(h, mappedComposer.bottom + w / 6);
        ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findWhatsAppMetaSend(
            screen::getPixel, w, h, searchL, searchT, searchR, searchB
        );
        if (hit == null) return null;
        Rect r = new Rect(hit.left, hit.top, hit.right, hit.bottom);
        if (!isSafeSendBounds(r.left, r.top, r.right, r.bottom,
            mappedComposer.left, mappedComposer.top, mappedComposer.right, mappedComposer.bottom,
            0, 0, w, h)) {
            return null;
        }
        return new VisualSendHit(r, w, h, capturedMs);
    }

    static boolean sameForeground(JarvisAccessibilityService service, int window) {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (root == null) return false;
        try { return root.getWindowId() == window; }
        finally { JarvisAccessibilityService.safeRecycle(root); }
    }

    private static synchronized boolean delegateSave(JarvisAccessibilityService service, String projectId, int scene) {
        return canAct(service, projectId, scene) && service.startCloneVisualSaveFromAssist(projectId, scene);
    }

    private static WhatsAppMetaAiIdentityVerifier.IdentityResult verifyChatIdentity(
        JarvisAccessibilityService service,
        String projectId,
        Chat c,
        Bitmap existingBitmap
    ) {
        Bitmap candidate = existingBitmap != null ? existingBitmap : (c != null ? c.screen : null);
        String note = candidate != null
            ? ("REUSED_CHAT_BMP(" + candidate.getWidth() + "x" + candidate.getHeight() + ")")
            : "NOT_CAPTURED";
        return verifyChatIdentityWithCapture(service, projectId, c, existingBitmap, note);
    }

    private static WhatsAppMetaAiIdentityVerifier.IdentityResult verifyChatIdentityWithCapture(
        JarvisAccessibilityService service,
        String projectId,
        Chat c,
        Bitmap existingBitmap,
        String captureNote
    ) {
        if (c == null || c.header == null) {
            return WhatsAppMetaAiIdentityVerifier.evaluate(null, null, false);
        }
        String pkg = (c.packageName != null && !c.packageName.isEmpty())
            ? c.packageName
            : (service != null ? service.getLiveForegroundPackageName() : "");
        boolean continuity = hasValidRowClickContinuity(projectId, pkg, SystemClock.elapsedRealtime());
        WhatsAppMetaAiIdentityVerifier.HeaderSignals signals = c.header.toHeaderSignals();

        // Fast path when accessibility already exposes an explicit verified label or badge resource ID
        // AND there are zero spoofing/personal-group conflicts.
        if ((signals.hasAccessibleBadgeLabel || signals.hasBadgeResourceId)
            && !signals.hasFakeTitleVariant && !signals.hasPersonalOrGroupConflict && signals.hasExactMetaTitle) {
            return WhatsAppMetaAiIdentityVerifier.evaluate(signals, null, continuity);
        }

        Bitmap bmp = existingBitmap != null ? existingBitmap : c.screen;
        boolean owned = false;
        String effectiveNote = captureNote != null ? captureNote : "UNKNOWN";
        if (bmp == null && service != null && "NOT_CAPTURED".equals(effectiveNote)) {
            JarvisAccessibilityService.ScreenshotCaptureResult shot = service.captureCloneChatScreenWithStatus(c.window);
            bmp = shot.bitmap;
            owned = bmp != null;
            effectiveNote = shot.summary();
        }
        try {
            WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan = bmp != null
                ? WhatsAppCloneChatVision.scanHeaderBadge(bmp, c.header.metaTitleBounds, c.screenBounds)
                : WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty(
                    effectiveNote.isEmpty() ? "SCREEN_CAPTURE_UNAVAILABLE" : ("SCREEN_CAPTURE_" + effectiveNote));
            WhatsAppMetaAiIdentityVerifier.IdentityResult firstResult =
                WhatsAppMetaAiIdentityVerifier.evaluate(signals, scan, continuity);

            // V1551: Never reject Send solely on a stale reused screenshot (e.g. captured inside
            // inspect() before composer refresh / clipboard readback / header redraw). Take ONE fresh
            // screenshot immediately before deciding whether to auto-Send or hand off to the user.
            if (service != null && WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
                effectiveNote, firstResult, signals)) {
                JarvisAccessibilityService.ScreenshotCaptureResult freshShot =
                    service.captureCloneChatScreenWithStatus(c.window);
                Bitmap freshBmp = freshShot.bitmap;
                String freshNote = "FRESH_BADGE_RETRY(" + freshShot.summary() + ")";
                try {
                    if (freshBmp != null) {
                        WhatsAppMetaAiIdentityVerifier.BadgeScanResult freshScan =
                            WhatsAppCloneChatVision.scanHeaderBadge(freshBmp, c.header.metaTitleBounds, c.screenBounds);
                        WhatsAppMetaAiIdentityVerifier.IdentityResult freshResult =
                            WhatsAppMetaAiIdentityVerifier.evaluate(signals, freshScan, continuity);
                        lastCaptureStatus = freshNote;
                        String mergedDiag = "reusedFailed=true,freshCapture=" + freshNote + "," + freshResult.candidateDiagnostics;
                        return new WhatsAppMetaAiIdentityVerifier.IdentityResult(
                            freshResult.verified, freshResult.primaryMethod, freshResult.failureReason,
                            freshResult.failedCondition, freshResult.hasExactMetaTitle,
                            freshResult.hasAccessibleBadgeLabel, freshResult.hasBadgeResourceId,
                            freshResult.hasAdjacentUnlabeledBadgeNode, freshResult.hasVisualBlueBadge,
                            freshResult.hasVisualAvatarRing, freshResult.hasTrustedRowClickContinuity,
                            mergedDiag
                        );
                    }
                    String mergedDiag = "reusedFailed=true,freshCapture=" + freshNote + "," + firstResult.candidateDiagnostics;
                    return new WhatsAppMetaAiIdentityVerifier.IdentityResult(
                        firstResult.verified, firstResult.primaryMethod, firstResult.failureReason,
                        firstResult.failedCondition, firstResult.hasExactMetaTitle,
                        firstResult.hasAccessibleBadgeLabel, firstResult.hasBadgeResourceId,
                        firstResult.hasAdjacentUnlabeledBadgeNode, firstResult.hasVisualBlueBadge,
                        firstResult.hasVisualAvatarRing, firstResult.hasTrustedRowClickContinuity,
                        mergedDiag
                    );
                } finally {
                    if (freshBmp != null) freshBmp.recycle();
                }
            }
            return firstResult;
        } finally {
            if (owned && bmp != null) bmp.recycle();
        }
    }

    /**
     * Pure-Java gate for V1547 safe one-time manual Send handoff.
     * Allowed ONLY when exact "Meta AI" title is present with zero personal/group/fake conflict,
     * exact prompt is verified, Send button is visible, and no previous Send was attempted.
     */
    static boolean shouldOfferManualSendHandoff(
        String identityFailureReason,
        boolean exactPrompt,
        boolean sendAvailable,
        boolean notPreviouslyAttempted,
        boolean alreadyVisible,
        boolean quota
    ) {
        return WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED.equals(identityFailureReason)
            && exactPrompt && sendAvailable && notPreviouslyAttempted && !alreadyVisible && !quota;
    }

    private static boolean visualBadge(JarvisAccessibilityService service, int window) {
        Bitmap b = service.captureCloneChatScreen(window);
        if (b == null) return false;
        try { return WhatsAppCloneChatVision.badge(b); }
        finally { b.recycle(); }
    }

    /** Short-lived per-scene observation; no bitmap is retained across polls. */
    private static final class ImageTapReadiness {
        private final WhatsAppCloneImageRecovery.ReadyArtworkFrames frames =
            new WhatsAppCloneImageRecovery.ReadyArtworkFrames();
        private WhatsAppCloneChatVision.Candidate previous;
        private WhatsAppCloneChatVision.Candidate lastFailedArtwork;
        private int failures;

        boolean observe(WhatsAppCloneChatVision.Candidate candidate, long nowMs) {
            boolean hasPixels = candidate != null && candidate.hasFingerprints();
            boolean same = hasPixels && previous != null && previous.sameReadyFrame(candidate);
            boolean ready = frames.observe(hasPixels, same, nowMs);
            previous = hasPixels ? candidate : null;
            return ready;
        }

        void resetObservation() { previous = null; frames.reset(); }

        int recordFailedTap(WhatsAppCloneChatVision.Candidate candidate) {
            // The bounded retry limit belongs to the actual rendered artwork, not a
            // previous loading frame or a different image which just replaced it.
            if (candidate != null && candidate.hasFingerprints()) {
                if (!candidate.sameReadyArtwork(lastFailedArtwork)) failures = 0;
                lastFailedArtwork = candidate;
            }
            resetObservation();
            return ++failures;
        }
    }

    private static final class OpenArtworkResult {
        final boolean opened;
        final boolean tapAttempted;
        final WhatsAppCloneChatVision.Candidate candidate;
        final String failureReason;
        final String detail;
        final boolean partialImageDetected;
        final boolean waitingForReadyArtwork;

        OpenArtworkResult(boolean opened, boolean tapAttempted, WhatsAppCloneChatVision.Candidate candidate,
                          String failureReason, String detail) {
            this(opened, tapAttempted, candidate, failureReason, detail, false);
        }

        OpenArtworkResult(boolean opened, boolean tapAttempted, WhatsAppCloneChatVision.Candidate candidate,
                          String failureReason, String detail, boolean partialImageDetected) {
            this(opened, tapAttempted, candidate, failureReason, detail, partialImageDetected, false);
        }

        OpenArtworkResult(boolean opened, boolean tapAttempted, WhatsAppCloneChatVision.Candidate candidate,
                          String failureReason, String detail, boolean partialImageDetected,
                          boolean waitingForReadyArtwork) {
            this.opened = opened;
            this.tapAttempted = tapAttempted;
            this.candidate = candidate;
            this.failureReason = failureReason != null ? failureReason : "";
            this.detail = detail != null ? detail : "";
            this.partialImageDetected = partialImageDetected;
            this.waitingForReadyArtwork = waitingForReadyArtwork;
        }

        static OpenArtworkResult waitingForPixels(String detail) {
            return new OpenArtworkResult(false, false, null, "", detail, false, true);
        }
    }

    private static void persistSubmissionCheckpoint(
        JarvisAccessibilityService service, String projectId, int scene, String promptHash, String stage
    ) {
        lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED;
        JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
        rt.getProjectRepository().updateWorkflowArtifacts(projectId, a ->
            WhatsAppCloneImageRecovery.applySubmissionCheckpoint(a, scene, promptHash, System.currentTimeMillis(), stage));
    }

    private static void persistRecoveryCheckpoint(
        JarvisAccessibilityService service, String projectId, int scene, String checkpoint, String stage, String error
    ) {
        if (checkpoint != null && !checkpoint.isEmpty()) lastSceneCheckpoint = checkpoint;
        JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
        rt.getProjectRepository().updateWorkflowArtifacts(projectId, a ->
            WhatsAppCloneImageRecovery.applyRecoveryCheckpoint(a, scene, checkpoint, stage, error));
    }

    /**
     * V1548 automatic image recovery:
     * 1. Verifies official Meta AI chat safety (never rejects on transient badge-scan hiccup if submission
     *    was already verified in this exact official chat with zero personal/group/fake conflict!).
     * 2. Finds current-scene image card via accessibility nodes (ImageView, generic View, clickable container,
     *    media resource IDs) FIRST, with single-shot screenshot-assisted fallback (findFlexible).
     * 3. Attempts Accessibility ACTION_CLICK on verified image / clickable parent FIRST.
     * 4. Verifies viewer opened; if not, reacquires coordinates and executes Android 16 inset-safe
     *    dispatchGesture at the safe visible center (checking the real boolean result!).
     * 5. Verifies viewer actually opened before returning success.
     */
    private static OpenArtworkResult tryRecoverAndOpenArtwork(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        String prompt,
        Chat c,
        boolean crossViewportAllowed,
        ImageTapReadiness imageTapReadiness,
        String sendBoundsStr,
        String sendMethod,
        String gestureStatus
    ) throws InterruptedException {
        if (c == null || c.header == null) {
            return new OpenArtworkResult(false, false, null, "META_CHAT_LOST", "chat_null");
        }
        // Hard anti-spoofing gate: NEVER tap inside a fake title or personal/group conversation!
        WhatsAppMetaAiIdentityVerifier.HeaderSignals hs = c.header.toHeaderSignals();
        if (!hs.hasExactMetaTitle || hs.hasFakeTitleVariant || hs.hasPersonalOrGroupConflict) {
            return new OpenArtworkResult(false, false, null, "HEADER_CONFLICT",
                "exactMeta=" + hs.hasExactMetaTitle + ",fake=" + hs.hasFakeTitleVariant + ",conflict=" + hs.hasPersonalOrGroupConflict);
        }

        int headerBottom = c.screenBounds.top + Math.round(c.screenBounds.height() * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
        int composerTop = WhatsAppCloneImageRecovery.effectiveViewportBottom(c.composerTop(), c.imeTop, c.screenBounds.bottom);
        int bmpW = c.screenBounds.width();
        int bmpH = c.screenBounds.height();

        // Pass 1: Pure accessibility card selection (supports generic View, ImageView, containers, media IDs).
        WhatsAppCloneImageRecovery.ImageSelection sel = WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
            c.cardNodes, c.promptBottom, c.nextPromptTop, crossViewportAllowed,
            headerBottom, composerTop,
            c.screenBounds.left, c.screenBounds.top, c.screenBounds.right, c.screenBounds.bottom,
            bmpW, bmpH
        );

        // V1553: Detect if a newly generated image card sits below the current prompt but is partially
        // obstructed/clipped by the open keyboard or composer so Stage 3 dismisses keyboard / scrolls cleanly!
        boolean partialImageDetected = false;
        String partialBounds = "";
        if (!sel.found) {
            for (WhatsAppCloneImageRecovery.CardNode cn : c.cardNodes) {
                if (WhatsAppCloneImageRecovery.isPartiallyVisibleImageCard(
                    cn, c.promptBottom, c.nextPromptTop, headerBottom, c.composerTop(), c.imeTop,
                    c.screenBounds.width(), c.screenBounds.height())) {
                    partialImageDetected = true;
                    partialBounds = cn.boundsString();
                    break;
                }
            }
        }

        // A loading thumbnail may expose the very same media node as a finished image.
        // Metadata is only a hint; never tap until real pixels are present.
        if (sel.found && WhatsAppCloneImageRecovery.isLoadingImageCard(sel.card)) {
            imageTapReadiness.resetObservation();
            return OpenArtworkResult.waitingForPixels("loading_metadata:" + sel.card.boundsString());
        }

        // Capture AT MOST ONE reusable screenshot if we need either visual candidate detection OR viewer fingerprint!
        JarvisAccessibilityService.ScreenshotCaptureResult shot = null;
        Bitmap bmp = c.takeScreen();
        boolean ownsBmp = bmp != null;
        String capSummary = bmp != null ? ("REUSED(" + bmp.getWidth() + "x" + bmp.getHeight() + ")") : "NOT_CAPTURED";
        if (bmp == null) {
            shot = service.captureCloneChatScreenWithStatus(c.window);
            bmp = shot.bitmap;
            ownsBmp = bmp != null;
            capSummary = shot.summary();
        }
        lastCaptureStatus = capSummary;

        WhatsAppCloneChatVision.Candidate candidate = null;
        int tapX = 0;
        int tapY = 0;
        String boundsStr = "";
        String matchSource = "";
        int srcW = bmpW;
        int srcH = bmpH;
        long capturedMs = SystemClock.elapsedRealtime();
        boolean visuallyLocatedNotReady = false;

        try {
            if (bmp != null) {
                srcW = bmp.getWidth();
                srcH = bmp.getHeight();
            }
            if (sel.found && sel.card != null) {
                matchSource = sel.source.name();
                boundsStr = sel.card.boundsString();
                tapX = sel.tapX;
                tapY = sel.tapY;
                if (bmp != null) {
                    WhatsAppMetaAiIdentityVerifier.MappedBounds mr =
                        WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                            sel.card.left, sel.card.top, sel.card.right, sel.card.bottom,
                            c.screenBounds.left, c.screenBounds.top, c.screenBounds.right, c.screenBounds.bottom,
                            bmp.getWidth(), bmp.getHeight());
                    Rect mappedRect = new Rect(mr.bounds.left, mr.bounds.top, mr.bounds.right, mr.bounds.bottom);
                    if (WhatsAppCloneChatVision.hasReadyArtworkPixels(bmp, mappedRect)) {
                        ArrayList<WhatsAppCloneVisualSaver.Fingerprint> fps = new ArrayList<>();
                        WhatsAppCloneVisualSaver.Fingerprint fp = WhatsAppCloneVisualSaver.Fingerprint.fromImage(
                            bmp, mappedRect.left, mappedRect.top, mappedRect.right, mappedRect.bottom);
                        if (fp != null) {
                            fps.add(fp);
                            candidate = new WhatsAppCloneChatVision.Candidate(mappedRect, fps);
                            WhatsAppCloneImageRecovery.SafeTapPoint actualTap =
                                WhatsAppCloneImageRecovery.computeSafeVisibleTapPoint(
                                    sel.card.left, sel.card.top, sel.card.right, sel.card.bottom,
                                    headerBottom, composerTop,
                                    c.screenBounds.left, c.screenBounds.top,
                                    c.screenBounds.right, c.screenBounds.bottom, srcW, srcH);
                            if (actualTap.valid) { tapX = actualTap.x; tapY = actualTap.y; }
                            else candidate = null;
                        }
                    }
                }
                // Do NOT synthesize an empty-fingerprint candidate from a blank node.
            } else if (bmp != null) {
                // Pass 2: Screenshot-assisted flexible detection when accessibility metadata is insufficient.
                List<Rect> nodeRects = new ArrayList<>(c.images);
                for (WhatsAppCloneImageRecovery.CardNode cn : c.cardNodes) {
                    nodeRects.add(new Rect(cn.left, cn.top, cn.right, cn.bottom));
                }
                candidate = WhatsAppCloneChatVision.findFlexible(
                    bmp, c.promptBottom, composerTop, nodeRects, c.screenBounds, crossViewportAllowed);
                if (candidate != null && !WhatsAppCloneChatVision.hasReadyArtworkPixels(bmp, candidate.bounds)) {
                    visuallyLocatedNotReady = true;
                    candidate = null;
                }
                if (candidate != null) {
                    matchSource = WhatsAppCloneImageRecovery.MatchSource.SCREENSHOT_ASSISTED.name();
                    boundsStr = candidate.bounds.toShortString();
                    tapX = candidate.bounds.centerX();
                    tapY = candidate.bounds.centerY();
                    if (tapX <= 0 || tapY <= 0 || tapX >= bmp.getWidth() || tapY >= bmp.getHeight()) {
                        candidate = null;
                    }
                }
            }
        } finally {
            if (ownsBmp && bmp != null) bmp.recycle();
        }

        if (candidate == null) {
            imageTapReadiness.resetObservation();
            if (sel.found || visuallyLocatedNotReady || !ownsBmp) {
                return OpenArtworkResult.waitingForPixels("a11y=" + sel.summary()
                    + ",capture=" + capSummary + ",artwork_pixels_not_ready");
            }
            return new OpenArtworkResult(false, false, null,
                sel.ambiguous ? WhatsAppCloneImageRecovery.REASON_AMBIGUOUS_IMAGE_CARDS : WhatsAppCloneImageRecovery.REASON_IMAGE_CARD_NOT_VISIBLE,
                "a11y=" + sel.summary() + (partialImageDetected ? ",partial=" + partialBounds : "") + ",capture=" + capSummary,
                partialImageDetected);
        }

        // Two independently captured, matching rendered frames. The first image-ready
        // screenshot alone is not enough (a progressive render may still be changing).
        if (!imageTapReadiness.observe(candidate, capturedMs)) {
            return OpenArtworkResult.waitingForPixels("awaiting_stable_artwork:" + boundsStr + ",capture=" + capSummary);
        }

        lastImageBounds = boundsStr;
        lastTapCoords = tapX + "," + tapY;
        lastSceneCheckpoint = MetaAiStepAutomation.CHECKPOINT_IMAGE_READY;
        persistRecoveryCheckpoint(service, projectId, scene,
            MetaAiStepAutomation.CHECKPOINT_IMAGE_READY,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED, "");
        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED, "IMAGE_CARD_VERIFIED", scene, "",
            "Verified Scene " + scene + " image card via " + matchSource + " bounds=" + boundsStr
                + " tap=(" + tapX + "," + tapY + ") win=" + c.window + " capture=" + capSummary + ".",
            sendBoundsStr, sendMethod, gestureStatus);

        if (!canAct(service, projectId, scene)) {
            return new OpenArtworkResult(false, false, null, "STOPPED", "cancelled_before_tap");
        }
        if (!sameForeground(service, c.window)) {
            imageTapReadiness.resetObservation();
            return OpenArtworkResult.waitingForPixels("chat_changed_before_tap");
        }

        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_TAP_ATTEMPTED, "IMAGE_TAP", scene, "",
            "Attempting to open Scene " + scene + " image card (bounds=" + boundsStr
                + ", tap=" + tapX + "," + tapY + ", src=" + matchSource + ", win=" + c.window + ").",
            sendBoundsStr, sendMethod, gestureStatus);

        // Step A: Attempt Accessibility ACTION_CLICK on verified image node or its clickable parent first!
        boolean a11yClicked = false;
        if (sel.found && sel.card != null) {
            int clickIdx = sel.card.clickableTargetIndex >= 0 ? sel.card.clickableTargetIndex : sel.card.index;
            if (clickIdx >= 0 && clickIdx < c.cardNodeRefs.size()) {
                AccessibilityNodeInfo target = c.cardNodeRefs.get(clickIdx);
                if (target != null) {
                    try {
                        if (target.refresh() && target.isVisibleToUser()
                            && target.isEnabled() && target.isClickable()) {
                            Rect liveTarget = new Rect();
                            target.getBoundsInScreen(liveTarget);
                            if (liveTarget.contains(sel.card.centerX(), sel.card.centerY())) {
                                a11yClicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            }
                        }
                    } catch (RuntimeException ignored) {}
                }
            }
        }
        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT, "IMAGE_TAP", scene, "",
            "ACTION_CLICK=" + a11yClicked + " bounds=" + boundsStr + " win=" + c.window + ".",
            sendBoundsStr, sendMethod, gestureStatus);

        if (a11yClicked && waitForViewerOpen(service, c.window, 1400L)) {
            return new OpenArtworkResult(true, true, candidate, "",
                "openedVia=ACTION_CLICK,bounds=" + boundsStr + ",win=" + c.window);
        }

        // Step B: Revalidate coordinates and execute Android 16 inset-safe dispatchGesture fallback!
        if (!canAct(service, projectId, scene)) {
            return new OpenArtworkResult(false, true, null, "STOPPED", "cancelled_before_gesture");
        }
        boolean gestureOk = service.tapCloneChatArtwork(c.window, tapX, tapY, srcW, srcH, capturedMs, projectId, scene);
        recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_GESTURE_TAP_RESULT, "IMAGE_TAP", scene, "",
            "dispatchGesture=" + gestureOk + " at=(" + tapX + "," + tapY + ") src=" + srcW + "x" + srcH
                + " bounds=" + boundsStr + " win=" + c.window + ".",
            sendBoundsStr, sendMethod, gestureStatus);

        if (gestureOk && waitForViewerOpen(service, c.window, 2200L)) {
            return new OpenArtworkResult(true, true, candidate, "",
                "openedVia=GESTURE,tap=" + tapX + "," + tapY + ",bounds=" + boundsStr + ",win=" + c.window);
        }

        if (!a11yClicked && !gestureOk) {
            // No actual tap was accepted; a stale/temporarily unavailable target must
            // not exhaust the image's three real opening attempts.
            imageTapReadiness.resetObservation();
            return OpenArtworkResult.waitingForPixels("tap_not_dispatched; refresh_ready_card");
        }
        return new OpenArtworkResult(false, true, candidate,
            gestureOk ? WhatsAppCloneImageRecovery.REASON_IMAGE_VIEWER_NOT_OPENED : WhatsAppCloneImageRecovery.REASON_IMAGE_TAP_FAILED,
            "a11yClick=" + a11yClicked + ",gestureOk=" + gestureOk + ",tap=" + tapX + "," + tapY
                + ",bounds=" + boundsStr + ",win=" + c.window + ",capture=" + capSummary);
    }

    private static boolean waitForViewerOpen(JarvisAccessibilityService service, int chatWindowId, long timeoutMs)
        throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (!cancelled && SystemClock.elapsedRealtime() < end) {
            int viewerWin = WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service);
            if (viewerWin >= 0) {
                WhatsAppCloneChatNavigator.ViewerControlPlan plan =
                    WhatsAppCloneChatNavigator.inspectLiveViewer(service, viewerWin);
                boolean hasControls = plan.strategy != WhatsAppCloneChatNavigator.ViewerControlStrategy.NONE
                    || plan.closeNode != null || plan.hasOverflowMenu || plan.hasDirectDownload;
                if (WhatsAppCloneImageRecovery.isViewerOpened(false, hasControls, viewerWin != chatWindowId)) {
                    return true;
                }
            }
            Thread.sleep(250L);
        }
        return false;
    }

    private static synchronized boolean delegateAutomaticSave(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        WhatsAppCloneChatVision.Candidate candidate
    ) {
        return canAct(service, projectId, scene) && service.startCloneAutomaticSave(projectId, scene, candidate);
    }

    static boolean isSubmittedPrompt(String prompt, CharSequence visible) {
        if (visible == null || prompt == null) return false;
        if (prompt.contentEquals(visible)) return true;
        String p = WhatsAppComposerVerifier.normalizePromptText(prompt);
        String v = WhatsAppComposerVerifier.normalizePromptText(visible);
        if (p.equals(v)) return true;
        // Explicitly truncated outgoing bubble ("Read more" / "और पढ़ें"), not an approximate match.
        String suffix = v.toLowerCase(Locale.ROOT);
        if (!suffix.endsWith("read more") && !v.endsWith("और पढ़ें")) return false;
        int n = suffix.endsWith("read more") ? "read more".length() : "और पढ़ें".length();
        String prefix = v.substring(0, v.length() - n).trim().replaceFirst("(?:\\.\\.\\.|…)$", "").trim();
        return prefix.length() >= 140 && p.startsWith(prefix);
    }

    /** Preserved strict contract for newly filled drafts (referenced by WhatsAppCloneSceneAssistTest). */
    static boolean shouldAutoSend(boolean newDraft, boolean badge, boolean exactDraft, boolean knownSend,
                                  boolean quota, boolean alreadyVisible) {
        return newDraft && badge && exactDraft && knownSend && !quota && !alreadyVisible;
    }

    /**
     * Authorizes auto-send for EITHER a newly filled draft OR the exact pending scene prompt already
     * sitting in the composer of a verified official Meta AI chat — strictly guarded by
     * notPreviouslyAttempted (persisted single-attempt lock per scene) so duplicates cannot occur.
     */
    static boolean shouldAutoSendWithVerifiedTarget(
        boolean newDraft,
        boolean hasExactPendingDraft,
        boolean badge,
        boolean exactDraft,
        boolean sendAvailable,
        boolean quota,
        boolean alreadyVisible,
        boolean notPreviouslyAttempted
    ) {
        return (newDraft || hasExactPendingDraft)
            && badge && exactDraft && sendAvailable
            && !quota && !alreadyVisible && notPreviouslyAttempted;
    }

    /** Pure-Java geometry guard supporting both single-line and expanded bottom-right multiline composers. */
    static boolean isSafeSendBounds(
        int sLeft, int sTop, int sRight, int sBottom,
        int cLeft, int cTop, int cRight, int cBottom,
        int scrLeft, int scrTop, int scrRight, int scrBottom
    ) {
        int sw = sRight - sLeft;
        int sh = sBottom - sTop;
        int scrW = scrRight - scrLeft;
        int scrH = scrBottom - scrTop;
        if (sw < 24 || sh < 24 || scrW <= 0 || scrH <= 0) return false;
        if (sw > scrW / 3 || sh > scrW / 3) return false;
        if (sLeft < scrLeft || sTop < scrTop || sRight > scrRight || sBottom > scrBottom) return false;
        int sCx = (sLeft + sRight) / 2;
        int cH = Math.max(1, cBottom - cTop);
        // Must sit in the right-side action slot of the screen and not deep inside the text box.
        if (sCx < scrLeft + scrW * 0.72f) return false;
        if (sCx < cRight - scrW / 12) return false;
        // Must overlap the composer vertically (covers both single-line and tall bottom-aligned multiline composers).
        return sBottom >= cTop - Math.min(sh, cH) && sTop <= cBottom + sh;
    }

    private static void stop(int scene) {
        recordStage("STOPPED", "STOPPED", scene, "STOPPED", "Scene changed or assistance cancelled. No more actions.", "", "", "");
    }

    private static void updateComposerDiag(WhatsAppComposerVerifier.ComposerDiagnostics cd) {
        latestComposerDiag = cd != null ? cd.toJson() : new JSONObject();
    }

    private static void recordStage(
        String stage,
        String status,
        int scene,
        String failureReason,
        String detail,
        String sendBounds,
        String sendMethod,
        String gestureResult
    ) {
        if (stage != null && !stage.isEmpty()) {
            String mappedEvent = mapStageToV1544Event(stage);
            if (!mappedEvent.isEmpty()) {
                synchronized (v1544Events) {
                    if (v1544Events.isEmpty() || !v1544Events.get(v1544Events.size() - 1).equals(mappedEvent)) {
                        v1544Events.add(mappedEvent);
                        if (v1544Events.size() > 64) v1544Events.remove(0);
                    }
                }
            }
            String entry = stage + (failureReason != null && !failureReason.isEmpty() ? ":" + failureReason : "");
            synchronized (stageHistory) {
                if (stageHistory.isEmpty() || !stageHistory.get(stageHistory.size() - 1).equals(entry)) {
                    stageHistory.add(entry);
                    if (stageHistory.size() > 64) stageHistory.remove(0);
                }
            }
        }
        latest = report(status, stage, scene, failureReason, detail, sendBounds, sendMethod, gestureResult, latestComposerDiag);
    }

    private static String mapStageToV1544Event(String stage) {
        if (STAGE_META_CHAT_VERIFIED.equals(stage)) return WhatsAppCloneLauncher.EVENT_META_AI_CHAT_VERIFIED;
        if (STAGE_PROMPT_VERIFIED.equals(stage)) return WhatsAppCloneLauncher.EVENT_PROMPT_VERIFIED;
        if (STAGE_SEND_SUBMISSION_VERIFIED.equals(stage)) return WhatsAppCloneLauncher.EVENT_SEND_CONFIRMED;
        if (STAGE_IMAGE_DOWNLOADED.equals(stage)) return WhatsAppCloneLauncher.EVENT_IMAGE_SAVED;
        if (STAGE_IMAGE_VERIFIED.equals(stage)) return WhatsAppCloneLauncher.EVENT_IMAGE_VERIFIED;
        if (WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED.equals(stage)
            || WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED.equals(stage)
            || WhatsAppCloneLauncher.EVENT_LAUNCH_FAILED.equals(stage)
            || WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_CHATS_SCREEN_DETECTED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_META_AI_ROW_FOUND.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_META_AI_ROW_CLICKED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_WELCOME_SCREEN_VERIFIED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_COMPOSER_CLICKED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_PROMPT_INSERTED.equals(stage)
            || WhatsAppCloneChatNavigator.EVENT_VIEWER_HIERARCHY_INSPECTED.equals(stage)
            || WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_DIAGNOSTICS.equals(stage)
            || WhatsAppMetaAiIdentityVerifier.EVENT_BADGE_VERIFIED.equals(stage)
            || WhatsAppMetaAiIdentityVerifier.EVENT_MANUAL_SEND_HANDOFF.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_NOT_VISIBLE.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_AUTO_SCROLL.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_TAP_ATTEMPTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_GESTURE_TAP_RESULT.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_VIEWER_BACK_PRESSED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_CHAT_RETURN_VERIFIED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_KEYBOARD_OPEN_DETECTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISS_ATTEMPTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_KEYBOARD_DISMISSED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_SCROLL_TO_BOTTOM_FOUND.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_SCROLL_TO_BOTTOM_CLICKED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_PARTIAL_IMAGE_DETECTED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_CHAT_RECOVERED_FROM_CHATS.equals(stage)
            || WhatsAppCloneImageRecovery.REASON_KEYBOARD_DISMISS_FAILED.equals(stage)
            || WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED.equals(stage)) {
            return stage;
        }
        return "";
    }

    private static JSONObject report(
        String status,
        String stage,
        int scene,
        String failureReason,
        String detail,
        String sendBounds,
        String sendMethod,
        String gestureResult,
        JSONObject composerDiag
    ) {
        JSONObject j = new JSONObject();
        try {
            j.put("status", status != null ? status : "");
            j.put("stage", stage != null ? stage : "");
            j.put("scene", scene);
            j.put("failureReason", failureReason != null ? failureReason : "");
            j.put("detail", detail != null ? detail : "");
            j.put("sendBounds", sendBounds != null ? sendBounds : "");
            j.put("sendMethod", sendMethod != null ? sendMethod : "");
            j.put("gestureResult", gestureResult != null ? gestureResult : "");
            j.put("resolvedPackage", lastResolvedPackage != null ? lastResolvedPackage : "");
            j.put("foregroundPackage", lastForegroundPackage != null ? lastForegroundPackage : "");
            j.put("retryCount", lastRetryCount);
            j.put("staleStateRecovered", lastStaleRecovered);
            j.put("profileRestricted", lastProfileRestricted);
            j.put("launchAttempted", lastLaunchAttempted);
            j.put("foregroundVerified", lastForegroundVerified);
            j.put("allScenesCompleted", lastAllScenesCompleted);
            j.put("verifiedCount", lastVerifiedCount);
            j.put("badgeMethod", lastBadgeMethod != null ? lastBadgeMethod : "");
            j.put("badgeDiagnostics", lastBadgeDiagnostics != null ? lastBadgeDiagnostics : "");
            j.put("captureStatus", lastCaptureStatus != null ? lastCaptureStatus : "");
            j.put("failedCondition", lastFailedCondition != null ? lastFailedCondition : "");
            j.put("sceneCheckpoint", lastSceneCheckpoint != null ? lastSceneCheckpoint : "");
            j.put("windowId", lastWindowId);
            j.put("tapCoords", lastTapCoords != null ? lastTapCoords : "");
            j.put("imageBounds", lastImageBounds != null ? lastImageBounds : "");
            j.put("elapsedMs", startedAtElapsedMs > 0L ? Math.max(0L, SystemClock.elapsedRealtime() - startedAtElapsedMs) : 0L);
            if (composerDiag != null && composerDiag.length() > 0) {
                j.put("composerDiagnostics", composerDiag);
            }
            JSONArray arr = new JSONArray();
            synchronized (stageHistory) {
                for (String s : stageHistory) arr.put(s);
            }
            j.put("stages", arr);
            JSONArray evArr = new JSONArray();
            synchronized (v1544Events) {
                for (String e : v1544Events) evArr.put(e);
            }
            j.put("events", evArr);
        } catch (Exception ignored) {}
        return j;
    }

    private static String safeMsg(String msg) {
        return (msg == null || msg.trim().isEmpty()) ? "unexpected error" : msg.trim();
    }

    // Inspect only the user-selected active WhatsApp/Clone window.
    // Message contents are never logged/stored. Body is scanned only after exact Meta AI header match.
    // Enumerates ALL editable candidates (up to 1200 nodes), refreshes snapshots, and selects the real
    // expanded multiline composer via WhatsAppComposerVerifier instead of blindly grabbing the first node.
    private static boolean verifyPersistedSceneFileOnDisk(JarvisAgentRuntime rt, String projectId, int scene) {
        if (rt == null || projectId == null || projectId.isEmpty() || scene <= 0) return false;
        JSONObject arts = rt.getProjectRepository().loadWorkflowArtifacts(projectId);
        if (arts == null) return false;
        JSONArray images = arts.optJSONArray("generatedImages");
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
        String path = target.optString("filePath", "").trim();
        java.io.File f = path.isEmpty() ? null : new java.io.File(path);
        boolean exists = f != null && f.isFile();
        long size = exists ? f.length() : 0L;
        return WhatsAppCloneImageRecovery.isSceneImageRecordVerified(arts, scene, exists, size);
    }

    private static Chat inspect(JarvisAccessibilityService service, String prompt) throws InterruptedException {
        return inspect(service, prompt, "", "");
    }

    private static Chat inspect(JarvisAccessibilityService service, String prompt, String prevPrompt, String nextPrompt)
        throws InterruptedException {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (root == null) return null;
        Chat out = null;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        List<AccessibilityNodeInfo> editableNodes = new ArrayList<>();
        List<WhatsAppComposerVerifier.ComposerCandidate> editableCandidates = new ArrayList<>();
        try {
            Rect r = new Rect();
            root.getBoundsInScreen(r);
            if (r.isEmpty()) return null;
            int top = r.top + Math.round(r.height() * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
            // Allow expanded tall multiline composers when the keyboard is dismissed.
            int composerMinBottom = r.top + (int) (r.height() * 0.35f);
            int sendMinX = r.left + (int) (r.width() * 0.72f);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, top);
            if (!header.meta) return null;
            String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            out = new Chat(root.getWindowId(), header, rootPkg, r);
            out.keyboardOpen = service.isCloneSoftKeyboardOpen();
            out.imeTop = service.getCloneImeTopOnScreen();
            boolean sawWelcomeSuggestion = false;
            boolean sawHistoryBubble = false;
            q.add(AccessibilityNodeInfo.obtain(root));
            int visited = 0;
            final int maxNodes = 1200;
            while (!q.isEmpty() && visited++ < maxNodes) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    Rect b = new Rect();
                    n.getBoundsInScreen(b);
                    if (n.isVisibleToUser() && !n.isPassword() && !b.isEmpty()) {
                        if (n.isEditable()) {
                            try { n.refresh(); n.getBoundsInScreen(b); } catch (RuntimeException ignored) {}
                            String vid = n.getViewIdResourceName();
                            String cls = n.getClassName() == null ? "" : n.getClassName().toString();
                            CharSequence txt = n.getText();
                            CharSequence hint = android.os.Build.VERSION.SDK_INT >= 26 ? n.getHintText() : null;
                            boolean showingHint = android.os.Build.VERSION.SDK_INT >= 26 && n.isShowingHintText();
                            String parentClass = "";
                            String parentId = "";
                            AccessibilityNodeInfo parent = null;
                            try {
                                parent = n.getParent();
                                if (parent != null) {
                                    parentClass = parent.getClassName() == null ? "" : parent.getClassName().toString();
                                    parentId = parent.getViewIdResourceName() == null ? "" : parent.getViewIdResourceName();
                                }
                            } finally {
                                JarvisAccessibilityService.safeRecycle(parent);
                            }
                            int idx = editableNodes.size();
                            editableNodes.add(AccessibilityNodeInfo.obtain(n));
                            editableCandidates.add(WhatsAppComposerVerifier.scoreCandidate(
                                idx, cls, vid,
                                txt == null ? "" : txt.toString(),
                                hint == null ? "" : hint.toString(),
                                showingHint,
                                n.isEditable(), n.isEnabled(), n.isVisibleToUser(), n.isFocused(), n.isPassword(),
                                b.left, b.top, b.right, b.bottom,
                                out.window, parentClass, parentId, n.getChildCount(),
                                r.left, r.top, r.right, r.bottom, prompt
                            ));
                        } else if (WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
                            b.top, b.bottom, top,
                            header.metaTitleBounds == null ? 0 : header.metaTitleBounds.bottom,
                            prompt, n.getText(), prevPrompt, nextPrompt)) {
                            // Long outgoing bubble straddles the identity scan band. It is
                            // real chat content, not part of the header; retain its anchor.
                            out.count++;
                            out.promptBottom = Math.max(out.promptBottom, b.bottom);
                        } else if (b.top >= top) {
                            CharSequence value = n.getText();
                            if (WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(prompt, value, prevPrompt, nextPrompt)) {
                                out.count++;
                                out.promptBottom = Math.max(out.promptBottom, b.bottom);
                            } else if (out.count > 0 && value != null && value.length() > 120
                                && b.top > out.promptBottom + 10) {
                                // Track any newer outgoing prompt below the current prompt (prevents tapping future image).
                                out.nextPromptTop = out.nextPromptTop <= 0 ? b.top : Math.min(out.nextPromptTop, b.top);
                            }
                            if (out.scrollable == null && n.isScrollable() && n.isEnabled()
                                && b.width() >= r.width() * 0.70f && b.height() >= r.height() * 0.30f) {
                                out.scrollable = AccessibilityNodeInfo.obtain(n);
                            }
                            String cls = n.getClassName() == null ? "" : n.getClassName().toString();
                            String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT);
                            String vidAll = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase(Locale.ROOT);
                            if (WhatsAppCloneChatNavigator.isWelcomeSuggestionLabel(value == null ? "" : value.toString().toLowerCase(Locale.ROOT))
                                || WhatsAppCloneChatNavigator.isWelcomeSuggestionLabel(desc)) {
                                sawWelcomeSuggestion = true;
                            }
                            if (vidAll.endsWith(":id/message_text") || vidAll.endsWith(":id/conversation_row_image")
                                || vidAll.endsWith(":id/image_thumb") || vidAll.contains("msg_bubble")) {
                                sawHistoryBubble = true;
                            }
                            if ((cls.endsWith("ImageView") || desc.equals("image") || desc.equals("photo") || desc.equals("generated image"))
                                && b.width() >= r.width() * 0.43f) {
                                out.images.add(new Rect(b));
                            }
                            // V1548: Collect generic View, ImageView, clickable containers, and media resource-ID nodes.
                            if (b.width() >= r.width() * 0.40f && b.height() >= r.width() * 0.14f
                                && b.height() <= r.height() * 0.62f && !n.isScrollable()) {
                                int cardIdx = out.cardNodes.size();
                                AccessibilityNodeInfo clickAnc = resolveClickableAncestor(n);
                                int clickIdx = -1;
                                if (clickAnc != null) {
                                    Rect ab = new Rect();
                                    clickAnc.getBoundsInScreen(ab);
                                    if (ab.height() <= r.height() * 0.68f) {
                                        clickIdx = cardIdx;
                                    } else {
                                        JarvisAccessibilityService.safeRecycle(clickAnc);
                                        clickAnc = null;
                                    }
                                }
                                out.cardNodes.add(new WhatsAppCloneImageRecovery.CardNode(
                                    cardIdx, cls, n.getViewIdResourceName(),
                                    n.getContentDescription() == null ? "" : n.getContentDescription().toString(),
                                    value == null ? "" : value.toString(),
                                    n.isClickable(), n.isEnabled(), n.isVisibleToUser(),
                                    n.isEditable(), n.isScrollable(),
                                    b.left, b.top, b.right, b.bottom, clickIdx
                                ));
                                out.cardNodeRefs.add(clickAnc != null ? clickAnc : AccessibilityNodeInfo.obtain(n));
                            }
                            if (isQuotaNotice(value) || isQuotaNotice(n.getContentDescription())) out.limit = true;
                            if (b.bottom >= composerMinBottom && b.right >= sendMinX && n.isEnabled()) {
                                String vid = n.getViewIdResourceName();
                                CharSequence cd = n.getContentDescription();
                                if (isCloneSendNode(vid, cd)) {
                                    AccessibilityNodeInfo clickable = resolveClickableAncestor(n);
                                    if (clickable != null) {
                                        Rect cb = new Rect();
                                        clickable.getBoundsInScreen(cb);
                                        if (out.send == null) {
                                            out.send = clickable;
                                        } else {
                                            Rect prevB = new Rect();
                                            out.send.getBoundsInScreen(prevB);
                                            if (!prevB.equals(cb)) out.ambiguous = true;
                                            JarvisAccessibilityService.safeRecycle(clickable);
                                        }
                                    }
                                }
                                if (n.isClickable() && isVoiceControl(vid, cd)) {
                                    out.mics.add(new Rect(b));
                                }
                            }
                            // V1553: Detect WhatsApp's floating double-down scroll-to-bottom button above composer.
                            if (out.scrollToBottomNode == null) {
                                WhatsAppCloneImageRecovery.CardNode fabCand = new WhatsAppCloneImageRecovery.CardNode(
                                    -1, cls, vidAll,
                                    n.getContentDescription() == null ? "" : n.getContentDescription().toString(),
                                    value == null ? "" : value.toString(),
                                    n.isClickable(), n.isEnabled(), n.isVisibleToUser(),
                                    n.isEditable(), n.isScrollable(),
                                    b.left, b.top, b.right, b.bottom, -1
                                );
                                int estComposerTop = out.imeTop > 0 && out.imeTop < Integer.MAX_VALUE
                                    ? out.imeTop : r.bottom;
                                if (WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(
                                    fabCand, r.left, r.top, r.right, r.bottom, estComposerTop)) {
                                    AccessibilityNodeInfo fabClick = resolveClickableAncestor(n);
                                    out.scrollToBottomNode = fabClick != null ? fabClick : AccessibilityNodeInfo.obtain(n);
                                    out.scrollToBottomCard = fabCand;
                                }
                            }
                        }
                    }
                    for (int i = 0; i < n.getChildCount() && q.size() < maxNodes - visited; i++) {
                        AccessibilityNodeInfo child = n.getChild(i);
                        if (child != null) q.addLast(child);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }
            WhatsAppComposerVerifier.ComposerCandidate selected = WhatsAppComposerVerifier.selectBestComposer(editableCandidates);
            out.composerDiag.candidatesFound = editableCandidates.size();
            StringBuilder rejectedSb = new StringBuilder();
            for (WhatsAppComposerVerifier.ComposerCandidate cand : editableCandidates) {
                if (cand.rejected) {
                    if (rejectedSb.length() > 0) rejectedSb.append("; ");
                    rejectedSb.append(cand.index).append(":").append(cand.rejectReason);
                }
            }
            out.composerDiag.rejectionNotes = rejectedSb.toString();
            if (selected == null) {
                out.close();
                return null;
            }
            out.composer = AccessibilityNodeInfo.obtain(editableNodes.get(selected.index));
            out.isWelcomeScreen = sawWelcomeSuggestion && !sawHistoryBubble && out.count == 0 && out.images.isEmpty();
            out.composerDiag.selectedSummary = selected.summaryLine();
            out.composerDiag.composerTextLength = selected.text.length();
            out.composerDiag.expectedPromptLength = WhatsAppComposerVerifier.normalizePromptText(prompt).length();
            out.composerDiag.expectedHash = WhatsAppComposerVerifier.shortSha256(prompt);
            out.composerDiag.actualHash = WhatsAppComposerVerifier.shortSha256(selected.text);
            out.composerDiag.placeholderClassification = WhatsAppComposerVerifier.classifyText(
                selected.text, selected.hintText, selected.showingHint, out.composerDiag.expectedPromptLength);
            out.composerDiag.accessibilityTextTruncated = WhatsAppComposerVerifier.looksTruncatedForExpected(
                selected.text, prompt);

            Rect composerBounds = new Rect();
            out.composer.getBoundsInScreen(composerBounds);
            if (out.send != null && !out.safeSend()) {
                JarvisAccessibilityService.safeRecycle(out.send);
                out.send = null;
            }
            if (out.send == null && !out.ambiguous) {
                for (Rect mic : out.mics) {
                    if (mic.centerX() > composerBounds.right
                        && Math.abs(mic.centerY() - composerBounds.centerY()) <= Math.max(composerBounds.height(), mic.height())) {
                        out.mic = true;
                    }
                }
                if (!out.empty()) {
                    Bitmap screen = service.captureCloneChatScreen(out.window);
                    if (screen != null) {
                        out.screen = screen;
                        out.visualMic = WhatsAppCloneChatVision.emptyMic(screen, composerBounds);
                        out.mic |= out.visualMic;
                        WhatsAppMetaAiIdentityVerifier.BadgeScanResult emptyScan = out.badge ? null
                            : WhatsAppCloneChatVision.scanHeaderBadge(screen, out.header.metaTitleBounds, out.screenBounds);
                        boolean emptyCheckBadgeOk = out.badge || (emptyScan != null && emptyScan.blueBadgeFound
                            && (emptyScan.anchoredToTitle || emptyScan.avatarRingFound));
                        if (!out.empty() && out.visualMic && emptyCheckBadgeOk) {
                            Rect crop = WhatsAppCloneChatVision.emptyMicBounds(screen, composerBounds);
                            CharSequence before = out.composer.getText();
                            if (crop != null && before != null && WhatsAppCloneHeaderOcr.matchesEmptyComposer(screen, crop)
                                && sameForeground(service, out.window) && out.composer.refresh()
                                && out.composer.getText() != null && before.toString().contentEquals(out.composer.getText())) {
                                out.visualEmptySnapshot = before.toString();
                            }
                        }
                    }
                }
            }
            Chat found = out;
            out = null;
            return found;
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            for (AccessibilityNodeInfo e : editableNodes) JarvisAccessibilityService.safeRecycle(e);
            if (out != null) out.close();
            while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst());
            JarvisAccessibilityService.safeRecycle(root);
        }
    }

    /** Returns a retained clickable enabled node (self or up to 3 enclosing parents), or null. */
    private static AccessibilityNodeInfo resolveClickableAncestor(AccessibilityNodeInfo node) {
        if (node == null || !node.isEnabled()) return null;
        if (node.isClickable()) return AccessibilityNodeInfo.obtain(node);
        AccessibilityNodeInfo current = node.getParent();
        for (int depth = 0; depth < 3 && current != null; depth++) {
            if (current.isEnabled() && current.isClickable() && !current.isEditable() && !current.isScrollable()) {
                return current;
            }
            AccessibilityNodeInfo next = current.getParent();
            JarvisAccessibilityService.safeRecycle(current);
            current = next;
        }
        JarvisAccessibilityService.safeRecycle(current);
        return null;
    }

    static boolean isKnownPlaceholder(CharSequence text) {
        if (text == null) return false;
        String t = text.toString().replaceAll("\\p{Cf}", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        return t.equals("message") || t.equals("type a message") || t.equals("मैसेज") || t.equals("संदेश");
    }

    static boolean emptyComposerText(CharSequence text, boolean showingHint, boolean mic, boolean send) {
        return !send && (text == null || text.length() == 0 || showingHint || (isKnownPlaceholder(text) && mic));
    }

    static boolean visualEmptyStillValid(CharSequence current, String snapshot, boolean mic, boolean send) {
        return !send && mic && current != null && snapshot != null && snapshot.contentEquals(current);
    }

    static boolean isVoiceControl(String id, CharSequence desc) {
        String d = desc == null ? "" : desc.toString().trim().toLowerCase(Locale.ROOT);
        boolean named = d.equals("voice message") || d.equals("record voice message") || d.equals("voice note")
            || d.equals("hold to record") || d.equals("microphone") || d.equals("वॉइस मैसेज");
        if (named) return true;
        return "com.whatsapp:id/voice_note_btn".equals(id) || "com.whatsapp:id/voice_note_button".equals(id)
            || "com.whatsapp:id/voice_message_button".equals(id) || "com.whatsapp:id/mic_button".equals(id);
    }

    static boolean isExactSendLabel(CharSequence desc) {
        if (desc == null) return false;
        String d = desc.toString().trim().toLowerCase(Locale.ROOT);
        return d.equals("send") || d.equals("send message") || d.equals("भेजें") || d.equals("मैसेज भेजें") || d.equals("सेंड");
    }

    /** Preserved strict contract for WhatsAppCloneSceneAssistTest. */
    static boolean isSendControl(String id, CharSequence desc) {
        if (!"com.whatsapp:id/send".equals(id) || desc == null) return false;
        String d = desc.toString().trim().toLowerCase(Locale.ROOT);
        return d.equals("send") || d.equals("send message") || d.equals("भेजें") || d.equals("मैसेज भेजें");
    }

    /** Broader clone-safe Send recognizer supporting WhatsApp Clone resource IDs while strictly rejecting Forward/Mic/Attach. */
    static boolean isCloneSendNode(String id, CharSequence desc) {
        String d = desc == null ? "" : desc.toString().trim().toLowerCase(Locale.ROOT);
        if (d.contains("forward") || d.contains("voice") || d.contains("mic") || d.contains("record")
            || d.contains("attach") || d.contains("camera") || d.contains("emoji")
            || d.contains("sticker") || d.contains("gif") || d.contains("search")
            || d.contains("menu") || d.contains("close") || d.contains("cancel")) {
            return false;
        }
        if (isSendControl(id, desc)) return true;
        String idLow = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (idLow.contains("forward") || idLow.contains("voice") || idLow.contains("mic")
            || idLow.contains("attach") || idLow.contains("camera") || idLow.contains("emoji")) {
            return false;
        }
        boolean idMatch = idLow.endsWith(":id/send") || idLow.endsWith(":id/send_container")
            || idLow.endsWith(":id/send_button") || idLow.endsWith(":id/btn_send")
            || idLow.endsWith(":id/compose_send") || idLow.endsWith(":id/input_send")
            || idLow.endsWith(":id/action_send") || idLow.endsWith(":id/msg_send");
        if (idMatch && (d.isEmpty() || isExactSendLabel(desc))) return true;
        return (id == null || id.isEmpty()) && isExactSendLabel(desc);
    }

    static boolean isQuotaNotice(CharSequence value) {
        if (value == null) return false;
        String s = value.toString().toLowerCase(Locale.ROOT);
        return s.contains("upgrade to create more images") || s.contains("you reached your limit")
            || s.contains("you've reached your limit") || s.contains("you have reached your limit")
            || s.contains("image generation limit") || s.contains("media generation limit")
            || s.contains("media generation की limit") || s.contains("wait until tomorrow")
            || s.contains("इमेज बनाने की सीमा") || s.contains("लिमिट पूरी हो गई");
    }

    private static final class Chat implements AutoCloseable {
        final int window;
        final WhatsAppCloneAccessProbe.Header header;
        final String packageName;
        final boolean badge;
        final Rect screenBounds;
        final WhatsAppComposerVerifier.ComposerDiagnostics composerDiag = new WhatsAppComposerVerifier.ComposerDiagnostics();
        AccessibilityNodeInfo composer, send, scrollable, scrollToBottomNode;
        WhatsAppCloneImageRecovery.CardNode scrollToBottomCard;
        boolean ambiguous, limit, mic, visualMic, isWelcomeScreen, keyboardOpen;
        int imeTop = Integer.MAX_VALUE;
        String visualEmptySnapshot;
        Bitmap screen;
        int count, promptBottom, nextPromptTop;
        final List<Rect> images = new ArrayList<>(), mics = new ArrayList<>();
        final List<WhatsAppCloneImageRecovery.CardNode> cardNodes = new ArrayList<>();
        final List<AccessibilityNodeInfo> cardNodeRefs = new ArrayList<>();

        Chat(int window, WhatsAppCloneAccessProbe.Header header, String packageName, Rect screenBounds) {
            this.window = window;
            this.header = header != null ? header : new WhatsAppCloneAccessProbe.Header();
            this.packageName = packageName != null ? packageName : "";
            this.badge = this.header.badge;
            this.screenBounds = new Rect(screenBounds);
        }

        boolean empty() {
            return composer != null && !ambiguous && (emptyComposerText(composer.getText(),
                android.os.Build.VERSION.SDK_INT >= 26 && composer.isShowingHintText(), mic, send != null)
                || visualEmptyStillValid(composer.getText(), visualEmptySnapshot, visualMic, send != null));
        }

        boolean postSendComposerCleared() {
            // Keyboard-only signal: after an accepted Send, the fresh Message box is
            // empty/placeholder and the Send control is gone. Do not use it as an image anchor.
            if (composer == null || ambiguous || send != null) return false;
            CharSequence text = composer.getText();
            return empty() || (text != null && isKnownPlaceholder(text));
        }

        WhatsAppComposerVerifier.MatchResult matchPrompt(String prompt) {
            CharSequence txt = composer == null ? null : composer.getText();
            CharSequence hint = (composer != null && android.os.Build.VERSION.SDK_INT >= 26)
                ? composer.getHintText() : null;
            boolean showingHint = composer != null && android.os.Build.VERSION.SDK_INT >= 26
                && composer.isShowingHintText();
            return WhatsAppComposerVerifier.verifyExactMatch(prompt, txt, hint, showingHint);
        }

        /** Non-mutating check for child/sibling text nodes inside the composer wrapper if EditText reports placeholder. */
        String descendantTextCandidate(String expectedPrompt) {
            if (composer == null) return "";
            String best = "";
            AccessibilityNodeInfo parent = null;
            ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
            try {
                q.add(AccessibilityNodeInfo.obtain(composer));
                parent = composer.getParent();
                if (parent != null) q.add(AccessibilityNodeInfo.obtain(parent));
                int seen = 0;
                while (!q.isEmpty() && seen++ < 24) {
                    AccessibilityNodeInfo n = q.removeFirst();
                    try {
                        if (n.isVisibleToUser() && !n.isPassword()) {
                            CharSequence t = n.getText();
                            if (t != null && t.length() > best.length()
                                && !WhatsAppComposerVerifier.isPlaceholderLiteral(t)) {
                                if (WhatsAppComposerVerifier.verifyExactMatch(expectedPrompt, t, "", false).exact) {
                                    return t.toString();
                                }
                                best = t.toString();
                            }
                        }
                        for (int i = 0; i < n.getChildCount() && q.size() < 24; i++) {
                            AccessibilityNodeInfo ch = n.getChild(i);
                            if (ch != null) q.addLast(ch);
                        }
                    } finally {
                        JarvisAccessibilityService.safeRecycle(n);
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst());
                JarvisAccessibilityService.safeRecycle(parent);
            }
            return best;
        }

        Rect composerBounds() {
            Rect r = new Rect();
            if (composer != null) composer.getBoundsInScreen(r);
            return r;
        }

        int composerHeight() {
            return composerBounds().height();
        }

        String composerBoundsString() {
            return composerBounds().toShortString();
        }

        String emptyDiagnostics() {
            CharSequence value = composer == null ? null : composer.getText();
            CharSequence hint = (composer != null && android.os.Build.VERSION.SDK_INT >= 26) ? composer.getHintText() : null;
            Rect bounds = composerBounds();
            return "Input diagnostics: length=" + (value == null ? 0 : value.length())
                + ", placeholder=" + isKnownPlaceholder(value)
                + ", hint=" + (composer != null && android.os.Build.VERSION.SDK_INT >= 26 && composer.isShowingHintText())
                + ", hintLen=" + (hint == null ? 0 : hint.length())
                + ", mic=" + mic + ", visualMic=" + visualMic + ", screen=" + (screen != null)
                + ", cropOCR=" + (visualEmptySnapshot != null) + ", send=" + (send != null)
                + ", bounds=" + bounds.toShortString()
                + ", candidates=" + composerDiag.candidatesFound
                + ", class=" + composerDiag.placeholderClassification + ".";
        }

        boolean safeSend() {
            if (send == null || composer == null || !send.isClickable() || !send.isEnabled()) return false;
            Rect s = new Rect();
            send.getBoundsInScreen(s);
            Rect c = composerBounds();
            return isSafeSendBounds(s.left, s.top, s.right, s.bottom,
                c.left, c.top, c.right, c.bottom,
                screenBounds.left, screenBounds.top, screenBounds.right, screenBounds.bottom);
        }

        Bitmap takeScreen() {
            Bitmap b = screen;
            screen = null;
            return b;
        }

        int composerTop() {
            return composerBounds().top;
        }

        boolean exact(String prompt) {
            return matchPrompt(prompt).exact;
        }

        @Override
        public void close() {
            if (screen != null) { screen.recycle(); screen = null; }
            JarvisAccessibilityService.safeRecycle(composer);
            JarvisAccessibilityService.safeRecycle(send);
            JarvisAccessibilityService.safeRecycle(scrollable);
            JarvisAccessibilityService.safeRecycle(scrollToBottomNode);
            for (AccessibilityNodeInfo ref : cardNodeRefs) JarvisAccessibilityService.safeRecycle(ref);
            cardNodeRefs.clear();
            composer = null;
            send = null;
            scrollable = null;
            scrollToBottomNode = null;
            scrollToBottomCard = null;
        }
    }
}
