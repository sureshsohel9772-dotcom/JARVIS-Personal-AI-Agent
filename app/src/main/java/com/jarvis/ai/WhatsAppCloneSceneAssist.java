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
    private static final String ATTEMPT_KEY = "whatsappCloneAutoSendScene";
    private static final String ATTEMPT_METHOD_KEY = "whatsappCloneAutoSendMethod";
    private static final String ATTEMPT_PHASE_KEY = "whatsappCloneAutoSendPhase";
    private static final String ATTEMPT_TOKEN_KEY = "whatsappCloneAutoSendToken";
    private static final String LEGACY_RECOVERY_KEY = "whatsappCloneLegacyRecoveryScene";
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
                Thread.sleep(950);
                if (!service.returnFromCloneVerifiedViewer(projectId, next.scene, saved[0])) {
                    recordStage("RETURN_CHAT_NOT_VERIFIED", "RETURN_CHAT_NOT_VERIFIED", scene, "RETURN_CHAT_NOT_VERIFIED",
                        "Image saved and verified; unable to safely return from the same viewer. Open official chat and press Resume.", "", "", "");
                    return;
                }
                scene = next.scene;
                activeSceneNumber = scene;
                prompt = next.prompt;
                recordEvent(WhatsAppCloneLauncher.EVENT_NEXT_SCENE_STARTED, "scene=" + scene + "/" + next.total);
                recordStage(STAGE_AUTO_MODE_ACTIVE, "NEXT_SCENE", scene, "",
                    "Previous image verified; preparing Scene " + scene + " in the same Meta AI chat.", "", "", "");
                Thread.sleep(600);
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
        List<String> verifiedScenePrompts = MetaAiStepAutomation.readSavedImagePrompts(
            JarvisAgentRuntime.getInstance(service).getProjectRepository().loadWorkflowArtifacts(projectId));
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

        // V1547: Fail fast if repeated frames stay stuck with no Meta AI transition (never stall ~40s).
        long deadline = SystemClock.elapsedRealtime() + 20000L;
        int window = -1;
        boolean filled = false;
        boolean verifiedViaReadback = false;
        boolean sawAnyWhatsApp = lastForegroundVerified;
        boolean sawHeaderMeta = false;
        boolean sawComposer = false;
        int chatRowClickAttempts = 0;
        int chatListScrollAttempts = 0;
        boolean welcomeEventRecorded = false;
        boolean recoveredAlreadySubmitted = false;

        // Stage 1 (V1545): Event-driven transition from WhatsApp Chats list -> exact verified Meta AI row ->
        // Meta AI conversation OR empty-history welcome screen -> click composer -> insert & verify full prompt.
        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            touchHeartbeat();
            if (WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) sawAnyWhatsApp = true;
            try (Chat c = inspect(service, prompt)) {
                if (c != null) {
                    sawHeaderMeta = true;
                    if (c.limit) {
                        recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                            "A visible Meta AI quota warning was found. No prompt sent. Stop until the limit resets.", "", "", "");
                        return;
                    }
                    if (c.count > 0 || (c.empty() && resolveOutgoingTurn(service, projectId, c, prompt, verifiedScenePrompts))) {
                        window = c.window;
                        recoveredAlreadySubmitted = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "PROMPT_ALREADY_VISIBLE", scene, "",
                            "Current prompt visible. Recovering its existing image immediately; no duplicate send.", "", "", "");
                        // Do not revisit the fill/send phase for a submitted turn. Use this very frame.
                        if (c.empty() && (c.turnAnchor!=null || resolveOutgoingTurn(service,projectId,c,prompt,verifiedScenePrompts))
                            && processCurrentArtwork(service,projectId,scene,prompt,c,verifiedScenePrompts,saved,"","","")) return;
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
                        if (c.empty() && hasUncertainSend(service, projectId, scene)) {
                            // A previous dispatch might already have submitted this prompt. Observe
                            // the existing turn instead of filling an empty composer again.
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
                        try (Chat fresh = inspect(service, prompt)) {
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

        if (!recoveredAlreadySubmitted) Thread.sleep(550);

        // Stage 2: Refresh snapshot, run non-mutating Send detection FIRST (so diagnostics always show it),
        // then verify exact prompt via refreshed accessibility node OR safe clipboard read-back.
        boolean alreadyOutgoing = recoveredAlreadySubmitted;
        boolean manualSendHandoffActive = false;
        String sendMethod = "";
        String sendBoundsStr = "";
        String gestureStatus = "";

        if (!recoveredAlreadySubmitted) try (Chat c = inspect(service, prompt)) {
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
            if (c.count > 0 || (c.empty() && resolveOutgoingTurn(service, projectId, c, prompt, verifiedScenePrompts))) {
                alreadyOutgoing = true;
                recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "PROMPT_ALREADY_VISIBLE", scene, "",
                    "Exact Scene " + scene + " prompt already submitted in chat. No duplicate send.", "", "", "");
            } else if (c.empty() && hasUncertainSend(service, projectId, scene)) {
                recordStage("RECOVERING_PREVIOUS_SEND", "WAITING_FOR_SUBMISSION_EVIDENCE", scene, "",
                    "Existing Send record with empty composer; observing the current response without refilling or sending.", "", "", "");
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

                WhatsAppMetaAiIdentityVerifier.IdentityResult identity =
                    verifyChatIdentityWithCapture(service, projectId, c, sharedStage2Bmp, stage2CaptureSummary);
                lastBadgeMethod = identity.primaryMethod;
                lastFailedCondition = identity.failedCondition;
                lastBadgeDiagnostics = "capture=" + stage2CaptureSummary + "," + identity.candidateDiagnostics;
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

                // Do not persist an attempted Send while still inspecting screenshots or chat state.
                // Recheck a second stable snapshot; reuse its actual screenshot for badge AND Send.
                boolean initialLegacyWelcome = c.strongWelcomeScreen && c.exact(prompt)
                    && !verifiedViaReadback && verifiedBadge && !filled;
                Rect initialComposerBounds = c.composerBounds();
                Thread.sleep(550L);
                if (!canAct(service, projectId, scene)) { stop(scene); return; }
                try (Chat fresh = inspect(service, prompt)) {
                    if (fresh != null && fresh.window == window && fresh.count > 0 && !fresh.ambiguous) {
                        alreadyOutgoing = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Current prompt is already visible. No extra Send performed.", "", "", "");
                    } else {
                        boolean freshPromptOk = fresh != null && fresh.composer != null
                            && fresh.composer.refresh() && fresh.exact(prompt);
                        if (!freshPromptOk && fresh != null && verifiedViaReadback && fresh.composer != null) {
                            freshPromptOk = WhatsAppComposerVerifier.verifyExactMatch(
                                prompt, fresh.descendantTextCandidate(prompt), "", false).exact;
                        }
                        if (fresh == null || fresh.window != window || fresh.ambiguous || fresh.limit
                            || !freshPromptOk || !sameForeground(service, window) || !canAct(service, projectId, scene)) {
                            recordStage("SEND_ABORTED_PRE_CLICK", "SEND_ABORTED_PRE_CLICK", scene,
                                "CHAT_STATE_CHANGED_PRE_CLICK", "Chat or exact prompt changed before dispatch; no attempt reserved.",
                                sendBoundsStr, sendMethod, "");
                            return;
                        }
                        Bitmap freshBmp = fresh.screen;
                        long freshCaptured = fresh.screenCapturedElapsedMs;
                        boolean ownsFresh = false;
                        if (freshBmp == null) {
                            JarvisAccessibilityService.ScreenshotCaptureResult shot =
                                service.captureCloneChatScreenWithStatus(window);
                            freshBmp = shot.bitmap;
                            freshCaptured = SystemClock.elapsedRealtime();
                            ownsFresh = freshBmp != null;
                        }
                        try {
                            WhatsAppMetaAiIdentityVerifier.IdentityResult freshId =
                                verifyChatIdentityWithCapture(service, projectId, fresh, freshBmp, "FRESH_PRE_DISPATCH");
                            boolean nodeReady = fresh.send != null && fresh.send.refresh() && fresh.safeSend();
                            VisualSendHit freshHit = nodeReady ? null : findVisualSendHitFromBitmap(
                                freshBmp, fresh.composerBounds(), fresh.screenBounds, freshCaptured);
                            if (!freshId.verified || (!nodeReady && freshHit == null)) {
                                recordStage("SEND_ABORTED_PRE_CLICK", "SEND_ABORTED_PRE_CLICK", scene,
                                    !freshId.verified ? freshId.failureReason : "FRESH_SEND_TARGET_NOT_FOUND",
                                    "Fresh identity or Send target not verified; no attempt reserved.",
                                    sendBoundsStr, sendMethod, "");
                                return;
                            }
                            boolean stableLegacy = initialLegacyWelcome && fresh.strongWelcomeScreen
                                && fresh.exact(prompt) && initialComposerBounds.equals(fresh.composerBounds())
                                && c.packageName.equals(fresh.packageName);
                            // A prior uncertain live dispatch cannot be recovered merely from a visible draft.
                            JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
                            JSONObject existingArtifacts = rt.getProjectRepository().loadWorkflowArtifacts(projectId);
                            WhatsAppCloneSendJournal.Decision decision = sendDecision(existingArtifacts, scene,
                                stableLegacy, lastLaunchAttempted && lastForegroundVerified && !lastProfileRestricted);
                            if (!shouldAutoSendWithVerifiedTarget(filled, true, freshId.verified, freshPromptOk,
                                nodeReady || freshHit != null, fresh.limit, fresh.count > 0,
                                decision != WhatsAppCloneSendJournal.Decision.BLOCKED)) {
                                recordStage("DUPLICATE_SEND_GUARDED", "DRAFT_READY_USER_SEND", scene,
                                    "SEND_ALREADY_ATTEMPTED_FOR_SCENE",
                                    "Previous Send remains uncertain. No blind retry; recover its existing turn or image.",
                                    sendBoundsStr, sendMethod, "");
                                return;
                            }

                            if (nodeReady) {
                                Rect r = new Rect();
                                fresh.send.getBoundsInScreen(r);
                                sendBoundsStr = r.toShortString();
                                sendMethod = "ACCESSIBILITY_NODE";
                            } else {
                                sendBoundsStr = freshHit.bounds.toShortString();
                                sendMethod = "VISUAL_GREEN_SEND_GESTURE";
                            }
                            if (!canAct(service, projectId, scene) || !sameForeground(service, window)
                                || !fresh.composer.refresh()
                                || (!fresh.exact(prompt) && !WhatsAppComposerVerifier.verifyExactMatch(
                                    prompt, fresh.descendantTextCandidate(prompt), "", false).exact)) {
                                recordStage("SEND_ABORTED_PRE_CLICK", "SEND_ABORTED_PRE_CLICK", scene,
                                    "CHAT_STATE_CHANGED_PRE_CLICK", "Final preflight failed; no attempt reserved.",
                                    sendBoundsStr, sendMethod, "");
                                return;
                            }

                            // Atomic durable reservation at the last possible point before issuing the action.
                            // Known pre-dispatch failures may be safely resumed; accepted/unknown actions may not.
                            final String token = java.util.UUID.randomUUID().toString();
                            final String finalMethod = sendMethod;
                            final boolean cloneLaunchVerified = lastLaunchAttempted && lastForegroundVerified && !lastProfileRestricted;
                            final boolean[] reserved = {false};
                            boolean reservationSaved = rt.getProjectRepository().updateWorkflowArtifacts(projectId, a -> {
                                if (!MetaAiSourcePolicy.isClone(a)) return;
                                org.json.JSONArray images = a.optJSONArray("generatedImages");
                                if ((images == null ? 0 : images.length()) != scene - 1) return;
                                WhatsAppCloneSendJournal.Decision now = sendDecision(a, scene, stableLegacy, cloneLaunchVerified);
                                if (now != decision || now == WhatsAppCloneSendJournal.Decision.BLOCKED) return;
                                if (now == WhatsAppCloneSendJournal.Decision.LEGACY_WELCOME_RECOVERY) a.put(LEGACY_RECOVERY_KEY, scene);
                                a.put(ATTEMPT_KEY, scene);
                                a.put(ATTEMPT_METHOD_KEY, finalMethod);
                                a.put(ATTEMPT_PHASE_KEY, WhatsAppCloneSendJournal.DISPATCH_STARTED);
                                a.put(ATTEMPT_TOKEN_KEY, token);
                                reserved[0] = true;
                            });
                            if (!reservationSaved || !reserved[0]) {
                                recordStage("SEND_RESERVATION_FAILED", "SEND_RESERVATION_FAILED", scene,
                                    "SEND_RESERVATION_FAILED", "Unable to persist dispatch safely; no click performed.",
                                    sendBoundsStr, sendMethod, "");
                                return;
                            }
                            if (decision == WhatsAppCloneSendJournal.Decision.LEGACY_WELCOME_RECOVERY) {
                                recordStage("LEGACY_SEND_RECOVERY", "LEGACY_SEND_RECOVERY", scene, "",
                                    "One old preflight-era attempt recovered after two verified welcome/draft snapshots.",
                                    sendBoundsStr, sendMethod, "");
                            }
                            recordStage(STAGE_SEND_CLICK_ATTEMPTED, "SEND_CLICK_ATTEMPTED", scene, "",
                                "Dispatching one Send via " + sendMethod + ".", sendBoundsStr, sendMethod, "");

                            if (!canAct(service, projectId, scene) || !sameForeground(service, window)) {
                                gestureStatus = "SESSION_STOPPED";
                            } else if (nodeReady) {
                                // Never follow a potentially successful node click with another gesture.
                                if (!fresh.send.refresh() || !fresh.safeSend()) gestureStatus = "WINDOW_CHANGED";
                                else gestureStatus = fresh.send.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                    ? "NODE_ACTION_ACCEPTED" : "NODE_ACTION_REJECTED";
                            } else {
                                gestureStatus = service.tapCloneChatSend(window, freshHit.bounds.centerX(),
                                    freshHit.bounds.centerY(), freshHit.screenW, freshHit.screenH,
                                    freshHit.capturedElapsedMs, projectId, scene);
                            }
                            if (WhatsAppCloneSendJournal.definitelyNotDispatched(gestureStatus)) {
                                final boolean[] released = {false};
                                boolean savedPhase = rt.getProjectRepository().updateWorkflowArtifacts(projectId, a -> {
                                    if (a.optInt(ATTEMPT_KEY, 0) == scene && token.equals(a.optString(ATTEMPT_TOKEN_KEY, ""))
                                        && WhatsAppCloneSendJournal.DISPATCH_STARTED.equals(a.optString(ATTEMPT_PHASE_KEY, ""))) {
                                        a.put(ATTEMPT_PHASE_KEY, WhatsAppCloneSendJournal.NOT_DISPATCHED);
                                        released[0] = true;
                                    }
                                });
                                recordStage("SEND_NOT_DISPATCHED", "SEND_NOT_DISPATCHED", scene, gestureStatus,
                                    "No action dispatched (" + gestureStatus + "). "
                                        + (savedPhase && released[0] ? "Resume will safely recheck." : "Journal update failed; guard retained."),
                                    sendBoundsStr, sendMethod, gestureStatus);
                                return;
                            }
                            // Completion, cancellation, timeouts and exceptions are not proof of submission.
                            // Stage 3 observes the actual outgoing message; no second tap is attempted.
                            if ("GESTURE_COMPLETED".equals(gestureStatus)) {
                                recordStage(STAGE_SEND_GESTURE_COMPLETED, "SEND_GESTURE_COMPLETED", scene, "",
                                    "Verified Send gesture completed; observing outgoing prompt.", sendBoundsStr, sendMethod, gestureStatus);
                            } else {
                                recordStage("SEND_DISPATCH_OBSERVING", "SEND_DISPATCH_OBSERVING", scene, "",
                                    "Send result " + gestureStatus + "; observing without duplicate dispatch.",
                                    sendBoundsStr, sendMethod, gestureStatus);
                            }
                        } finally {
                            if (ownsFresh && freshBmp != null) freshBmp.recycle();
                        }
                    }
                }
                } // end else (!manualSendHandoffActive)
                } finally {
                    if (ownsStage2Bmp && sharedStage2Bmp != null) sharedStage2Bmp.recycle();
                }
            }
        }

        // Stage 3: Verify submission (exact outgoing prompt bubble + empty composer) and wait for generated image.
        deadline = SystemClock.elapsedRealtime() + (manualSendHandoffActive ? 180000L : 120000L);
        boolean outgoing = alreadyOutgoing;
        long missingSince = 0L;
        String lastReportedImageWait = "";
        long lastImageWaitReport = 0L;
        if (outgoing) {
            recordStage(STAGE_IMAGE_GENERATING, "WAITING_NEW_IMAGE", scene, "",
                "Submitted prompt confirmed. Waiting for new 16:9 image below Scene " + scene + " prompt.",
                sendBoundsStr, sendMethod, gestureStatus);
        }

        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            touchHeartbeat();
            try (Chat c = inspect(service, prompt)) {
                if (c != null) {
                    if (c.window != window) {
                        recordStage("CHAT_CHANGED", "CHAT_CHANGED", scene, "CHAT_WINDOW_CHANGED",
                            "Chat window changed. No further action.", sendBoundsStr, sendMethod, gestureStatus);
                        return;
                    }
                    missingSince = 0L;
                    if (c.limit) {
                        recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                            "Meta AI quota warning. No retry and no source switch.", sendBoundsStr, sendMethod, gestureStatus);
                        return;
                    }
                    if (!c.empty()) lastFailedCondition="COMPOSER_NOT_VERIFIED_EMPTY";
                    else if (c.ambiguous) lastFailedCondition="AMBIGUOUS_CHAT_NODES";
                    boolean confirmedTurn = c.empty() && !c.ambiguous
                        && resolveOutgoingTurn(service, projectId, c, prompt, verifiedScenePrompts);
                    if (!outgoing && confirmedTurn) {
                        outgoing = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Exact outgoing Scene " + scene + " prompt confirmed and composer cleared.",
                            sendBoundsStr, sendMethod, gestureStatus);
                        recordStage(STAGE_IMAGE_GENERATING, "WAITING_NEW_IMAGE", scene, "",
                            "Meta AI is generating Scene " + scene + " image. Waiting for landscape artwork.",
                            sendBoundsStr, sendMethod, gestureStatus);
                    }
                    if (confirmedTurn && c.promptBottom > 0) {
                        if (processCurrentArtwork(service,projectId,scene,prompt,c,verifiedScenePrompts,saved,
                            sendBoundsStr,sendMethod,gestureStatus)) return;
                    }
                    // Publish the real wait reason instead of leaving the dashboard on a stale
                    // IMAGE_GENERATING snapshot while identity/artwork recovery is blocked.
                    if (outgoing && !lastFailedCondition.isEmpty()) {
                        long now=SystemClock.elapsedRealtime();
                        if (!lastFailedCondition.equals(lastReportedImageWait) || now-lastImageWaitReport>=8000L) {
                            lastReportedImageWait=lastFailedCondition;
                            lastImageWaitReport=now;
                            recordStage(STAGE_IMAGE_GENERATING,"WAITING_NEW_IMAGE",scene,"",
                                "Submitted prompt confirmed; image recovery waiting: "+lastFailedCondition
                                    +" ("+lastCaptureStatus+").",
                                sendBoundsStr,sendMethod,gestureStatus);
                        }
                    }
                } else if (outgoing && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0) {
                    recordStage("UNMATCHED_VIEWER", "UNMATCHED_VIEWER", scene, "UNMATCHED_VIEWER",
                        "An image viewer is open without a verified chat artwork candidate. No automatic Download.", "", "", "");
                    return;
                } else {
                    if (missingSince == 0L) missingSince = SystemClock.elapsedRealtime();
                    if (SystemClock.elapsedRealtime() - missingSince > 5000L) {
                        recordStage("CHAT_LEFT", "CHAT_LEFT", scene, "CHAT_LEFT_FOREGROUND",
                            "Verified chat no longer visible. Stopped without further action; keep Meta AI chat open and press Resume.",
                            sendBoundsStr, sendMethod, gestureStatus);
                        return;
                    }
                }
            }
            Thread.sleep(550);
        }

        if (!canAct(service, projectId, scene)) { stop(scene); return; }
        String finalReason = outgoing ? "NEW_IMAGE_NOT_OPENED" : "SEND_SUBMISSION_NOT_VERIFIED";
        recordStage(finalReason, finalReason, scene, finalReason,
            outgoing
                ? ("Prompt submitted; image recovery stopped at " + lastFailedCondition + " (capture="+lastCaptureStatus+"). Keep official chat open and check Scene Assist result.")
                : ("Send dispatched (" + sendMethod + (gestureStatus.isEmpty() ? "" : ", gesture=" + gestureStatus)
                    + ") but outgoing prompt bubble was not confirmed. Check the chat before retrying."),
            sendBoundsStr, sendMethod, gestureStatus);
    }

    private static boolean processCurrentArtwork(JarvisAccessibilityService service,String projectId,int scene,
        String prompt,Chat c,List<String> verifiedScenePrompts,WhatsAppCloneChatVision.Candidate[] saved,
        String sendBoundsStr,String sendMethod,String gestureStatus) throws InterruptedException {
        recordStage("CURRENT_TURN_ARTWORK_SEARCH", "WAITING_NEW_IMAGE", scene, "",
            "Verified outgoing bubble (including collapsed Read more); searching only its response area.", "", "", "");
        WhatsAppCloneChatVision.Candidate candidate = tryOpenArtwork(service, projectId, scene, prompt, c, verifiedScenePrompts);
        if (c.artworkTapFailed) {
            recordStage("ARTWORK_TAP_NOT_CONFIRMED", "ARTWORK_TAP_NOT_CONFIRMED", scene, "ARTWORK_TAP_NOT_CONFIRMED",
                "Image target verified but viewer transition was not confirmed; no blind Download.", "", "", "");
            return true;
        }
        if (candidate != null) {
            recordEvent(WhatsAppCloneLauncher.EVENT_IMAGE_GENERATED, "scene=" + scene + ",pkg=" + lastForegroundPackage);
            recordStage("VERIFYING_NEW_IMAGE", "VERIFYING_NEW_IMAGE", scene, "",
                "New artwork opened; matching it to the chat image before Download.",
                sendBoundsStr, sendMethod, gestureStatus);
            if (!delegateAutomaticSave(service, projectId, scene, candidate)) {
                recordStage("AUTO_SAVE_UNAVAILABLE", "AUTO_SAVE_UNAVAILABLE", scene, "AUTO_SAVE_UNAVAILABLE",
                    "No download performed. Check the selected image manually.",
                    sendBoundsStr, sendMethod, gestureStatus);
                return true;
            }
            long saveDeadline = SystemClock.elapsedRealtime() + 71000L;
            while (!cancelled && WhatsAppCloneVisualSaver.isRunning()
                && SystemClock.elapsedRealtime() < saveDeadline) {
                touchHeartbeat();
                Thread.sleep(400);
            }
            JSONObject result = WhatsAppCloneVisualSaver.result();
            if (!cancelled && !WhatsAppCloneVisualSaver.isRunning()
                && result.optInt("scene") == scene && "VERIFIED".equals(result.optString("status"))) {
                saved[0] = candidate;
                recordStage(STAGE_IMAGE_DOWNLOADED, "IMAGE_DOWNLOADED", scene, "",
                    "Scene " + scene + " image downloaded from verified Meta AI viewer.",
                    sendBoundsStr, sendMethod, gestureStatus);
                recordStage(STAGE_IMAGE_VERIFIED, "SCENE_VERIFIED", scene, "",
                    "Scene " + scene + " downloaded, matched, and SHA-256 verified.",
                    sendBoundsStr, sendMethod, gestureStatus);
            } else {
                if (WhatsAppCloneVisualSaver.isRunning()) WhatsAppCloneVisualSaver.cancel();
                String saveStatus = result.optString("status", "AUTO_SAVE_STOPPED");
                recordStage("AUTO_SAVE_STOPPED", "AUTO_SAVE_STOPPED", scene, saveStatus,
                    result.optString("detail", "Check Gallery before retrying."),
                    sendBoundsStr, sendMethod, gestureStatus);
            }
            return true;
        }
        return false;
    }

    private static WhatsAppCloneSendJournal.Decision sendDecision(JSONObject artifacts, int scene,
                                                                  boolean stableLegacy, boolean cloneLaunched) {
        if (artifacts == null) return WhatsAppCloneSendJournal.Decision.BLOCKED;
        return WhatsAppCloneSendJournal.decide(scene, artifacts.optInt(ATTEMPT_KEY, 0),
            artifacts.optString(ATTEMPT_PHASE_KEY, ""), artifacts.optInt(LEGACY_RECOVERY_KEY, 0),
            stableLegacy, cloneLaunched);
    }

    private static void noteSubmissionVerified(JarvisAccessibilityService service, String projectId, int scene) {
        ProjectRepository repository = JarvisAgentRuntime.getInstance(service).getProjectRepository();
        JSONObject existing = repository.loadWorkflowArtifacts(projectId);
        if (existing != null && existing.optInt(ATTEMPT_KEY, 0) == scene
            && WhatsAppCloneSendJournal.SUBMISSION_VERIFIED.equals(existing.optString(ATTEMPT_PHASE_KEY, ""))) return;
        repository.updateWorkflowArtifacts(projectId, a -> {
            if (!MetaAiSourcePolicy.isClone(a)) return;
            org.json.JSONArray images = a.optJSONArray("generatedImages");
            if ((images == null ? 0 : images.length()) != scene - 1) return;
            if (a.optInt(ATTEMPT_KEY, 0) != scene) {
                a.put(ATTEMPT_KEY, scene);
                a.remove(ATTEMPT_METHOD_KEY);
                a.remove(ATTEMPT_TOKEN_KEY);
            }
            a.put(ATTEMPT_PHASE_KEY, WhatsAppCloneSendJournal.SUBMISSION_VERIFIED);
        });
    }

    private static boolean hasUncertainSend(JarvisAccessibilityService service, String projectId, int scene) {
        JSONObject a = JarvisAgentRuntime.getInstance(service).getProjectRepository().loadWorkflowArtifacts(projectId);
        return a != null && a.optInt(ATTEMPT_KEY, 0) == scene
            && !WhatsAppCloneSendJournal.NOT_DISPATCHED.equals(a.optString(ATTEMPT_PHASE_KEY, ""));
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
        return verifyChatIdentityWithCapture(service, projectId, c, existingBitmap, "NOT_CAPTURED");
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
            return WhatsAppMetaAiIdentityVerifier.evaluate(signals, scan, continuity);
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

    /** Keep precise header diagnostics on both artwork frames; never treat an unverified frame as safe. */
    private static boolean verifyArtworkFrameIdentity(JarvisAccessibilityService service,String projectId,
                                                        Chat c,Bitmap b,String stage) {
        String captureNote=stage+"_FRAME("+b.getWidth()+"x"+b.getHeight()+")";
        WhatsAppMetaAiIdentityVerifier.IdentityResult identity=
            verifyChatIdentityWithCapture(service,projectId,c,b,captureNote);
        lastBadgeMethod=identity.primaryMethod;
        lastBadgeDiagnostics="capture="+captureNote+","+identity.candidateDiagnostics;
        lastCaptureStatus=captureNote;
        lastFailedCondition=identity.verified ? "" : stage+"_BADGE_UNVERIFIED:"
            +identity.failureReason+":"+identity.failedCondition;
        return identity.verified;
    }

    /** Match an exact or unique explicitly collapsed outgoing prompt against the actual green bubble. */
    private static boolean resolveOutgoingTurn(JarvisAccessibilityService service, String projectId,
                                               Chat c, String prompt, List<String> allPrompts)
        throws InterruptedException {
        if (c == null || c.limit || c.ambiguous || !c.empty()) return false;
        if (c.screen == null) {
            JarvisAccessibilityService.ScreenshotCaptureResult shot=service.captureCloneChatScreenWithStatus(c.window);
            c.screen=shot.bitmap;
            c.screenCapturedElapsedMs=SystemClock.elapsedRealtime();
            lastCaptureStatus=shot.summary();
        }
        Bitmap b = c.screen;
        if (b == null) {lastFailedCondition="TURN_SCREEN_CAPTURE_UNAVAILABLE";return false;}
        if (!verifyArtworkFrameIdentity(service,projectId,c,b,"TURN")) return false;
        int minY = Math.max(0, b.getWidth() / 5);
        if (c.header.metaTitleBounds != null && !c.header.metaTitleBounds.isEmpty()) {
            minY = Math.max(minY, c.header.metaTitleBounds.bottom + b.getWidth()/32);
        }
        List<WhatsAppCloneTurnEvidence.Box> bubbles = WhatsAppCloneTurnEvidence.outgoingBubbles(
            b::getPixel, b.getWidth(), b.getHeight(), minY, c.composerTop());
        WhatsAppCloneTurnEvidence.Box matched = null;
        int ocrAttempts=0;
        for (WhatsAppCloneTurnEvidence.Box bubble : bubbles) {
            // Only text located within this actual outgoing bubble can be associated with Read more.
            boolean readMore = false, exact = false;
            for (ObservedChatText t : c.observedTexts) {
                if (bubble.containsCenter(t.bounds) && WhatsAppCloneTurnEvidence.readMore(t.text)) readMore = true;
            }
            for (ObservedChatText t : c.observedTexts) {
                if (!bubble.containsTextAnchor(t.bounds)) continue;
                if (WhatsAppCloneTurnEvidence.matches(prompt, t.text, readMore, allPrompts)) {
                    exact = true;
                    break;
                }
            }
            if (!exact && bubble.height()>=b.getWidth()*.13 && ocrAttempts++<3) {
                Rect crop = new Rect(bubble.left, bubble.top, bubble.right, bubble.bottom);
                exact = WhatsAppCloneHeaderOcr.matchesOutgoingPrompt(b, crop, prompt, readMore, allPrompts);
            }
            if (exact) {
                if (matched != null) return false;
                matched = bubble;
            }
        }
        if (matched == null) {lastFailedCondition="OUTGOING_BUBBLE_NOT_MATCHED";return false;}
        lastFailedCondition="";
        c.count = 1;
        c.turnAnchor = matched;
        c.promptBottom = matched.bottom;
        c.responseBottom = c.composerTop();
        for (WhatsAppCloneTurnEvidence.Box bubble : bubbles) {
            if (bubble.top > matched.bottom) c.responseBottom = Math.min(c.responseBottom, bubble.top);
        }
        return true;
    }

    private static WhatsAppCloneChatVision.Candidate tryOpenArtwork(
        JarvisAccessibilityService service,String projectId,int scene,String prompt,Chat c,List<String> allPrompts
    ) throws InterruptedException {
        Bitmap b=c.takeScreen();
        if(b==null||c.turnAnchor==null){if(b!=null)b.recycle();lastFailedCondition="MATCHED_TURN_FRAME_MISSING";return null;}
        WhatsAppCloneChatVision.Candidate first;
        WhatsAppCloneVisualSaver.Fingerprint outgoingFingerprint;
        final WhatsAppCloneTurnEvidence.Box anchor=c.turnAnchor;
        try {
            // resolveOutgoingTurn already verified the official badge on this same frame.
            outgoingFingerprint=WhatsAppCloneVisualSaver.Fingerprint.fromImage(b,anchor.left,anchor.top,anchor.right,anchor.bottom);
            first=WhatsAppCloneChatVision.find(b,c.promptBottom,Math.min(c.composerTop(),c.responseBottom),c.images);
        } finally { b.recycle(); }
        if(first==null){lastFailedCondition="RESPONSE_ARTWORK_NOT_VISIBLE";return null;}
        recordStage("IMAGE_CANDIDATE_FOUND","VERIFYING_NEW_IMAGE",scene,"",
            "Existing current-scene artwork located at "+first.bounds.toShortString()+"; checking fresh frame before tap.","","","");
        touchHeartbeat();
        // Persist submission once, before the image tap. Never repeat Send.
        noteSubmissionVerified(service,projectId,scene);
        Thread.sleep(450L);
        try(Chat fresh=inspect(service,prompt)){
            if(fresh==null||fresh.window!=c.window||!fresh.empty()||fresh.ambiguous||fresh.limit){
                lastFailedCondition="FRESH_CHAT_OR_COMPOSER_NOT_VERIFIED";return null;
            }
            Bitmap second=fresh.takeScreen();
            long captured=fresh.screenCapturedElapsedMs;
            if(second==null){
                JarvisAccessibilityService.ScreenshotCaptureResult shot=service.captureCloneChatScreenWithStatus(c.window);
                second=shot.bitmap;captured=SystemClock.elapsedRealtime();lastCaptureStatus=shot.summary();
            }
            if(second==null){lastFailedCondition="FRESH_IMAGE_CAPTURE_UNAVAILABLE";return null;}
            int w=second.getWidth(),h=second.getHeight();
            WhatsAppCloneChatVision.Candidate chosen;
            try {
                if(!verifyArtworkFrameIdentity(service,projectId,fresh,second,"FRESH_IMAGE")) return null;
                int top=Math.max(0,w/5);
                if(fresh.header.metaTitleBounds!=null&&!fresh.header.metaTitleBounds.isEmpty())
                    top=Math.max(top,fresh.header.metaTitleBounds.bottom+w/32);
                List<WhatsAppCloneTurnEvidence.Box> bubbles=WhatsAppCloneTurnEvidence.outgoingBubbles(second::getPixel,w,h,top,fresh.composerTop());
                WhatsAppCloneTurnEvidence.Box same=WhatsAppCloneTurnEvidence.sameAnchor(anchor,bubbles,w);
                if(same==null||outgoingFingerprint==null||!outgoingFingerprint.matches(
                    WhatsAppCloneVisualSaver.Fingerprint.fromImage(second,same.left,same.top,same.right,same.bottom),3.0)){
                    lastFailedCondition="OUTGOING_FRAME_CHANGED";return null;
                }
                int responseBottom=fresh.composerTop();
                for(WhatsAppCloneTurnEvidence.Box bubble:bubbles)if(bubble.top>same.bottom)responseBottom=Math.min(responseBottom,bubble.top);
                chosen=WhatsAppCloneChatVision.find(second,same.bottom,responseBottom,fresh.images);
            }finally{second.recycle();}
            if(!first.stable(chosen)){lastFailedCondition="IMAGE_FRESH_FRAME_NOT_STABLE";return null;}
            if(!canAct(service,projectId,scene)){lastFailedCondition="SCENE_NO_LONGER_ACTIVE";return null;}
            if(SystemClock.elapsedRealtime()-captured>2500L){lastFailedCondition="IMAGE_CAPTURE_EXPIRED";return null;}
            lastFailedCondition="";
            recordStage("IMAGE_TAP_DISPATCH","VERIFYING_NEW_IMAGE",scene,"",
                "Same outgoing turn + artwork confirmed in two fresh frames. Tapping image at "+chosen.bounds.toShortString()+".","","","");
            boolean tapped=service.tapCloneChatArtwork(c.window,chosen.bounds.centerX(),chosen.bounds.centerY(),w,h,captured,projectId,scene);
            if(!tapped){
                Thread.sleep(400L);
                if(WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service)<0){
                    c.artworkTapFailed=true;lastFailedCondition="IMAGE_GESTURE_NOT_CONFIRMED";return null;
                }
            }
            recordStage("IMAGE_TAP_COMPLETED","VERIFYING_NEW_IMAGE",scene,"","Image tap dispatched, checking fullscreen viewer and Download.","","","");
            return chosen;
        }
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
        String p = prompt.trim().replaceAll("\\s+", " ");
        String v = visible.toString().trim().replaceAll("\\s+", " ");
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
            || WhatsAppMetaAiIdentityVerifier.EVENT_MANUAL_SEND_HANDOFF.equals(stage)) {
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
    private static Chat inspect(JarvisAccessibilityService service, String prompt) throws InterruptedException {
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
            boolean sawWelcomeSuggestion = false;
            boolean sawHistoryBubble = false;
            boolean sawGreeting = false;
            java.util.Set<String> strictWelcomeSuggestions = new java.util.HashSet<>();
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
                        } else if (b.bottom >= top) {
                            CharSequence value = n.getText();
                            if (b.width() < r.width() && b.height() < r.height()
                                && b.bottom > top && b.top < r.bottom) {
                                WhatsAppCloneTurnEvidence.Box area = new WhatsAppCloneTurnEvidence.Box(b.left,b.top,b.right,b.bottom);
                                if (value != null && value.length() > 0) out.observedTexts.add(new ObservedChatText(value.toString(), area));
                                CharSequence description = n.getContentDescription();
                                if (description != null && description.length() > 0)
                                    out.observedTexts.add(new ObservedChatText(description.toString(), area));
                            }
                            if (isSubmittedPrompt(prompt, value)) {
                                out.count++;
                                out.promptBottom = Math.max(out.promptBottom, b.bottom);
                            }
                            String cls = n.getClassName() == null ? "" : n.getClassName().toString();
                            String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT);
                            String vidAll = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase(Locale.ROOT);
                            if (WhatsAppCloneChatNavigator.isWelcomeSuggestionLabel(value == null ? "" : value.toString().toLowerCase(Locale.ROOT))
                                || WhatsAppCloneChatNavigator.isWelcomeSuggestionLabel(desc)) {
                                sawWelcomeSuggestion = true;
                            }
                            String normalizedValue = value == null ? "" : value.toString().trim().toLowerCase(Locale.ROOT);
                            sawGreeting |= WhatsAppCloneSendJournal.isWelcomeGreeting(normalizedValue)
                                || WhatsAppCloneSendJournal.isWelcomeGreeting(desc);
                            if (WhatsAppCloneSendJournal.isStrictWelcomeSuggestion(normalizedValue)) strictWelcomeSuggestions.add(normalizedValue);
                            if (WhatsAppCloneSendJournal.isStrictWelcomeSuggestion(desc)) strictWelcomeSuggestions.add(desc);
                            if (vidAll.endsWith(":id/message_text") || vidAll.endsWith(":id/conversation_row_image")
                                || vidAll.endsWith(":id/image_thumb") || vidAll.contains("msg_bubble")) {
                                sawHistoryBubble = true;
                            }
                            if ((cls.endsWith("ImageView") || desc.equals("image") || desc.equals("photo") || desc.equals("generated image"))
                                && b.width() >= r.width() * 0.43f) {
                                out.images.add(new Rect(b));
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
            out.strongWelcomeScreen = WhatsAppCloneSendJournal.strongWelcome(sawGreeting,
                strictWelcomeSuggestions.size(), sawHistoryBubble, out.count, out.images.size(), q.isEmpty() && visited < maxNodes);
            out.isWelcomeScreen = out.strongWelcomeScreen || (sawWelcomeSuggestion && !sawHistoryBubble && out.count == 0 && out.images.isEmpty());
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
                    JarvisAccessibilityService.ScreenshotCaptureResult emptyShot=service.captureCloneChatScreenWithStatus(out.window);
                    Bitmap screen = emptyShot.bitmap;
                    lastCaptureStatus=emptyShot.summary();
                    if (screen != null) {
                        out.screen = screen;
                        out.screenCapturedElapsedMs = SystemClock.elapsedRealtime();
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

    private static final class ObservedChatText {
        final String text;
        final WhatsAppCloneTurnEvidence.Box bounds;
        ObservedChatText(String text, WhatsAppCloneTurnEvidence.Box bounds) { this.text=text; this.bounds=bounds; }
    }

    private static final class Chat implements AutoCloseable {
        final int window;
        final WhatsAppCloneAccessProbe.Header header;
        final String packageName;
        final boolean badge;
        final Rect screenBounds;
        final WhatsAppComposerVerifier.ComposerDiagnostics composerDiag = new WhatsAppComposerVerifier.ComposerDiagnostics();
        AccessibilityNodeInfo composer, send;
        boolean ambiguous, limit, mic, visualMic, isWelcomeScreen, strongWelcomeScreen;
        long screenCapturedElapsedMs;
        String visualEmptySnapshot;
        Bitmap screen;
        int count, promptBottom, responseBottom;
        WhatsAppCloneTurnEvidence.Box turnAnchor;
        boolean artworkTapFailed;
        final List<ObservedChatText> observedTexts = new ArrayList<>();
        final List<Rect> images = new ArrayList<>(), mics = new ArrayList<>();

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
            composer = null;
            send = null;
        }
    }
}
