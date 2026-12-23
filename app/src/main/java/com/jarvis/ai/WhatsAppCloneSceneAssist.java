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
    private static volatile JSONObject latest = report("NOT_RUN", "IDLE", 0, "", "No scene assistance started.", "", "", "");
    private static final List<String> stageHistory = Collections.synchronizedList(new ArrayList<>());
    private static final String ATTEMPT_KEY = "whatsappCloneAutoSendScene";
    private static final String ATTEMPT_METHOD_KEY = "whatsappCloneAutoSendMethod";

    // Explicit live diagnostic stages requested for physical-device troubleshooting.
    static final String STAGE_AUTO_MODE_ACTIVE = "AUTO_MODE_ACTIVE";
    static final String STAGE_META_CHAT_VERIFIED = "META_CHAT_VERIFIED";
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
    static synchronized void cancel() {
        cancelled = true;
        if (running) WhatsAppCloneVisualSaver.cancel();
    }
    static JSONObject result() { return latest; }

    static synchronized boolean start(JarvisAccessibilityService service, String projectId, int scene, String prompt, Runnable finished) {
        if (running || WhatsAppCloneVisualSaver.isRunning() || service == null || scene <= 0 || prompt == null || prompt.isEmpty()) {
            return false;
        }
        running = true;
        cancelled = false;
        stageHistory.clear();
        recordStage(STAGE_AUTO_MODE_ACTIVE, "WAITING_CHAT", scene, "",
            "45 seconds: open only the official Meta AI chat in Clone WhatsApp. Automatic workflow stays inside that chat.", "", "", "");
        Thread t = new Thread(() -> {
            try {
                runBatch(service, projectId, scene, prompt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                recordStage("STOPPED", "STOPPED", scene, "TASK_INTERRUPTED",
                    "Stopped. Check the draft or existing sent prompt before continuing.", "", "", "");
            } catch (RuntimeException e) {
                recordStage("ASSIST_FAILED", "ASSIST_FAILED", scene, "RUNTIME_EXCEPTION_" + e.getClass().getSimpleName(),
                    "Stopped without retry: " + safeMsg(e.getMessage()), "", "", "");
            } finally {
                running = false;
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
                WhatsAppCloneChatVision.Candidate[] saved = {null};
                execute(service, projectId, scene, prompt, saved);
                if (saved[0] == null) return;
                anyVerified = true;
                if (cancelled) return;
                MetaAiStepAutomation.ClonePrompt next = MetaAiStepAutomation.prepareClonePrompt(
                    rt.getProjectRepository(), new ArtifactVerifier(), projectId
                );
                if (!next.ok()) {
                    String status = next.total == scene ? "ALL_IMAGES_VERIFIED" : "NEXT_SCENE_UNAVAILABLE";
                    recordStage(status, status, scene, next.total == scene ? "" : "NEXT_SCENE_PREP_FAILED",
                        next.total == scene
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
                prompt = next.prompt;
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
        long deadline = SystemClock.elapsedRealtime() + 45000L;
        int window = -1;
        boolean filled = false;
        boolean sawAnyWhatsApp = false;
        boolean sawHeaderMeta = false;
        boolean sawComposer = false;

        // Stage 1: Verify official Meta AI chat + fill composer if empty (or accept exact existing pending draft).
        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            if (WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) sawAnyWhatsApp = true;
            try (Chat c = inspect(service, prompt)) {
                if (c != null) {
                    sawHeaderMeta = true;
                    if (c.limit) {
                        recordStage("GENERATION_LIMIT", "GENERATION_LIMIT", scene, "META_AI_LIMIT_REACHED",
                            "A visible Meta AI quota warning was found. No prompt sent. Stop until the limit resets.", "", "", "");
                        return;
                    }
                    if (c.count > 0) {
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "PROMPT_ALREADY_VISIBLE", scene, "",
                            "The exact current prompt is already visible in the chat. Skipping duplicate send and waiting for its new image.", "", "", "");
                        window = c.window;
                        break;
                    }
                    if (c.composer != null && !c.ambiguous) {
                        sawComposer = true;
                        window = c.window;
                        recordStage(STAGE_META_CHAT_VERIFIED, "META_CHAT_VERIFIED", scene, "",
                            "Official Meta AI chat window verified (badgeNode=" + c.badge + ").", "", "", "");
                        if (!c.empty()) {
                            if (!c.exact(prompt)) {
                                recordStage("DRAFT_NOT_EMPTY", "DRAFT_NOT_EMPTY", scene, "COMPOSER_DRAFT_MISMATCH",
                                    "Existing composer text did not match Scene " + scene + " prompt; untouched. " + c.emptyDiagnostics(),
                                    "", "", "");
                                return;
                            }
                            // Exact pending scene prompt is already in the composer (e.g. filled in a prior run with keyboard dismissed).
                            // Do NOT re-type it; proceed to verified Send detection with duplicate-attempt guard.
                            break;
                        }
                        if (!canAct(service, projectId, scene)) { stop(scene); return; }
                        Thread.sleep(400);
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
                        break;
                    }
                }
            }
            Thread.sleep(500);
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

        Thread.sleep(450);

        // Stage 2: Verify exact prompt + official badge + locate Send (node/parent first, then green circle visual fallback).
        boolean alreadyOutgoing = false;
        boolean autoAttempt = false;
        String sendMethod = "";
        String sendBoundsStr = "";
        String gestureStatus = "";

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
                recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "PROMPT_ALREADY_VISIBLE", scene, "",
                    "Exact Scene " + scene + " prompt already submitted in chat. No duplicate send.", "", "", "");
            } else {
                if (!c.exact(prompt)) {
                    recordStage("DRAFT_NOT_VERIFIED", "DRAFT_NOT_VERIFIED", scene, "PROMPT_NOT_VERIFIED_IN_COMPOSER",
                        "Exact Scene " + scene + " prompt not verified in composer. " + c.emptyDiagnostics(), "", "", "");
                    return;
                }
                recordStage(STAGE_PROMPT_VERIFIED, "PROMPT_VERIFIED", scene, "",
                    "Exact Scene " + scene + " prompt verified in composer (length=" + prompt.length()
                        + ", multilineHeight=" + c.composerHeight() + "px).", "", "", "");

                boolean verifiedBadge = c.badge || visualBadge(service, window);
                if (!verifiedBadge) {
                    recordStage("BADGE_NOT_VERIFIED", "BADGE_NOT_VERIFIED", scene, "META_AI_BADGE_NOT_VERIFIED",
                        "Official Meta AI verified badge could not be confirmed (node=" + c.badge
                            + ", visualBadge=false). Refusing to send for personal-chat safety.", "", "", "");
                    return;
                }

                // Begin Send button detection (accessibility node/clickable-parent first, then visual green Send icon).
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
                        recordStage(STAGE_SEND_NODE_FOUND, "SEND_NODE_FOUND", scene, "",
                            "Verified accessibility Send node found at " + sendBoundsStr + ".", sendBoundsStr, sendMethod, "");
                    }
                }

                VisualSendHit visualHit = null;
                if (!hasSendNode) {
                    visualHit = findVisualSendHit(service, window, c.composerBounds());
                    if (visualHit != null) {
                        sendMethod = "VISUAL_GREEN_SEND";
                        sendBoundsStr = visualHit.bounds.toShortString();
                        recordStage(STAGE_SEND_VISUAL_FOUND, "SEND_VISUAL_FOUND", scene, "",
                            "Detected green circular Send button with white arrow at " + sendBoundsStr
                                + " (screen=" + visualHit.screenW + "x" + visualHit.screenH + ").",
                            sendBoundsStr, sendMethod, "");
                    }
                }

                if (!hasSendNode && visualHit == null) {
                    recordStage("SEND_NOT_FOUND", "SEND_NOT_FOUND", scene, "SEND_BUTTON_NOT_FOUND",
                        "Neither accessibility Send node nor green circular Send button was found beside composer "
                            + c.composerBoundsString() + ". No click performed.", "", "", "");
                    return;
                }

                recordStage(STAGE_SEND_BOUNDS_VERIFIED, "SEND_BOUNDS_VERIFIED", scene, "",
                    "Verified Send target bounds " + sendBoundsStr + " via " + sendMethod + ".", sendBoundsStr, sendMethod, "");

                // Check durable duplicate-send reservation BEFORE clicking/tapping.
                JarvisAgentRuntime rt = JarvisAgentRuntime.getInstance(service);
                JSONObject existingArtifacts = rt.getProjectRepository().loadWorkflowArtifacts(projectId);
                boolean notPreviouslyAttempted = existingArtifacts == null
                    || existingArtifacts.optInt(ATTEMPT_KEY, 0) != scene;

                if (!shouldAutoSendWithVerifiedTarget(filled, true, verifiedBadge, c.exact(prompt),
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
                    if (fresh == null || fresh.window != window || fresh.ambiguous || fresh.limit
                        || fresh.count > 0 || !fresh.exact(prompt) || !canAct(service, projectId, scene)
                        || !(fresh.badge || visualBadge(service, window))) {
                        recordStage("SEND_ABORTED_PRE_CLICK", "SEND_ABORTED_PRE_CLICK", scene,
                            fresh == null ? "WINDOW_LOST_PRE_CLICK"
                                : (fresh.count > 0 ? "PROMPT_ALREADY_VISIBLE" : "CHAT_STATE_CHANGED_PRE_CLICK"),
                            "Chat state changed right before Send dispatch. No click performed.",
                            sendBoundsStr, sendMethod, "");
                        if (fresh != null && fresh.count > 0) alreadyOutgoing = true;
                        else return;
                    } else if (fresh.send != null && sameForeground(service, window)
                        && fresh.send.refresh() && fresh.composer.refresh()
                        && fresh.exact(prompt) && fresh.safeSend()) {
                        Rect freshSendRect = new Rect();
                        fresh.send.getBoundsInScreen(freshSendRect);
                        sendBoundsStr = freshSendRect.toShortString();
                        nodeClicked = fresh.send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        gestureFallbackBounds = freshSendRect;
                        gestureSrcW = fresh.screenBounds.width();
                        gestureSrcH = fresh.screenBounds.height();
                        gestureCaptureMs = SystemClock.elapsedRealtime();
                    } else if (fresh.composer != null && sameForeground(service, window)) {
                        VisualSendHit freshHit = findVisualSendHit(service, window, fresh.composerBounds());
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
                        }
                    }
                }

                // If accessibility ACTION_CLICK succeeded, wait briefly to see if the prompt left the composer before considering gesture fallback.
                boolean submittedAfterClick = false;
                if (!alreadyOutgoing && nodeClicked) {
                    submittedAfterClick = waitBrieflyForSubmission(service, window, prompt, 1800L);
                    if (submittedAfterClick) {
                        alreadyOutgoing = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Prompt submitted via Accessibility Send node click (" + sendBoundsStr + ").",
                            sendBoundsStr, sendMethod, "NODE_CLICK_OK");
                    }
                }

                // If node click was unavailable, returned false, OR left the EXACT prompt unchanged in composer,
                // execute AT MOST ONE verified dynamic dispatchGesture tap on the detected Send button bounds.
                if (!alreadyOutgoing && !submittedAfterClick && canAct(service, projectId, scene)) {
                    try (Chat recheck = inspect(service, prompt)) {
                        if (recheck != null && recheck.window == window && recheck.count > 0 && recheck.empty()) {
                            alreadyOutgoing = true;
                            recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                                "Prompt submission verified before gesture fallback; no extra tap sent.",
                                sendBoundsStr, sendMethod, "NODE_CLICK_DELAYED_OK");
                        } else if (recheck != null && recheck.window == window && !recheck.limit
                            && !recheck.ambiguous && recheck.exact(prompt) && (recheck.badge || visualBadge(service, window))) {
                            if (gestureFallbackBounds == null || gestureSrcW <= 0 || gestureSrcH <= 0
                                || (SystemClock.elapsedRealtime() - gestureCaptureMs) > 3000L) {
                                VisualSendHit freshHit = findVisualSendHit(service, window, recheck.composerBounds());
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
            }
        }

        // Stage 3: Verify submission (exact outgoing prompt bubble + empty composer) and wait for generated image.
        deadline = SystemClock.elapsedRealtime() + 120000L;
        boolean outgoing = alreadyOutgoing;
        long missingSince = 0L;
        if (outgoing) {
            recordStage(STAGE_IMAGE_GENERATING, "WAITING_NEW_IMAGE", scene, "",
                "Submitted prompt confirmed. Waiting for new 16:9 image below Scene " + scene + " prompt.",
                sendBoundsStr, sendMethod, gestureStatus);
        }

        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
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
                    if (!outgoing && c.count > 0 && c.empty() && !c.ambiguous) {
                        outgoing = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Exact outgoing Scene " + scene + " prompt confirmed and composer cleared.",
                            sendBoundsStr, sendMethod, gestureStatus);
                        recordStage(STAGE_IMAGE_GENERATING, "WAITING_NEW_IMAGE", scene, "",
                            "Meta AI is generating Scene " + scene + " image. Waiting for landscape artwork.",
                            sendBoundsStr, sendMethod, gestureStatus);
                    }
                    if (outgoing && c.count > 0 && c.empty() && !c.ambiguous && c.promptBottom > 0) {
                        WhatsAppCloneChatVision.Candidate candidate = tryOpenArtwork(service, projectId, scene, prompt, c);
                        if (candidate != null) {
                            recordStage("VERIFYING_NEW_IMAGE", "VERIFYING_NEW_IMAGE", scene, "",
                                "New artwork opened; matching it to the chat image before Download.",
                                sendBoundsStr, sendMethod, gestureStatus);
                            if (!delegateAutomaticSave(service, projectId, scene, candidate)) {
                                recordStage("AUTO_SAVE_UNAVAILABLE", "AUTO_SAVE_UNAVAILABLE", scene, "AUTO_SAVE_UNAVAILABLE",
                                    "No download performed. Check the selected image manually.",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                return;
                            }
                            long saveDeadline = SystemClock.elapsedRealtime() + 71000L;
                            while (!cancelled && WhatsAppCloneVisualSaver.isRunning()
                                && SystemClock.elapsedRealtime() < saveDeadline) {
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
                            return;
                        }
                    }
                } else if (outgoing && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service) >= 0) {
                    if (!canAct(service, projectId, scene)) { stop(scene); return; }
                    boolean started = delegateSave(service, projectId, scene);
                    recordStage(started ? "VISUAL_SAVE_STARTED" : "VISUAL_SAVE_UNAVAILABLE",
                        started ? "VISUAL_SAVE_STARTED" : "VISUAL_SAVE_UNAVAILABLE", scene,
                        started ? "" : "VISUAL_SAVE_UNAVAILABLE",
                        started ? "New image selected; Visual Save verifying download and SHA-256."
                            : "Save could not start; use manual Auto Save.",
                        sendBoundsStr, sendMethod, gestureStatus);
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
                ? "Prompt was submitted, but new landscape image was not detected in time. Check chat or press Resume."
                : ("Send dispatched (" + sendMethod + (gestureStatus.isEmpty() ? "" : ", gesture=" + gestureStatus)
                    + ") but outgoing prompt bubble was not confirmed. Check the chat before retrying."),
            sendBoundsStr, sendMethod, gestureStatus);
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

    private static VisualSendHit findVisualSendHit(JarvisAccessibilityService service, int window, Rect composerBounds) {
        if (composerBounds == null || composerBounds.isEmpty()) return null;
        Bitmap screen = service.captureCloneChatScreen(window);
        long capturedMs = SystemClock.elapsedRealtime();
        if (screen == null) return null;
        try {
            int w = screen.getWidth();
            int h = screen.getHeight();
            int searchL = Math.max(Math.round(w * 0.68f), composerBounds.right - w / 8);
            int searchT = Math.max(0, composerBounds.top - w / 12);
            int searchR = w;
            int searchB = Math.min(h, composerBounds.bottom + w / 6);
            ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findWhatsAppMetaSend(
                screen::getPixel, w, h, searchL, searchT, searchR, searchB
            );
            if (hit == null) return null;
            Rect r = new Rect(hit.left, hit.top, hit.right, hit.bottom);
            if (!isSafeSendBounds(r.left, r.top, r.right, r.bottom,
                composerBounds.left, composerBounds.top, composerBounds.right, composerBounds.bottom,
                0, 0, w, h)) {
                return null;
            }
            return new VisualSendHit(r, w, h, capturedMs);
        } finally {
            screen.recycle();
        }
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

    private static boolean visualBadge(JarvisAccessibilityService service, int window) {
        Bitmap b = service.captureCloneChatScreen(window);
        if (b == null) return false;
        try { return WhatsAppCloneChatVision.badge(b); }
        finally { b.recycle(); }
    }

    private static WhatsAppCloneChatVision.Candidate tryOpenArtwork(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        String prompt,
        Chat c
    ) throws InterruptedException {
        Bitmap b = c.takeScreen();
        if (b == null) b = service.captureCloneChatScreen(c.window);
        if (b == null) return null;
        WhatsAppCloneChatVision.Candidate first;
        try {
            if (!c.badge && !WhatsAppCloneChatVision.badge(b)) return null;
            first = WhatsAppCloneChatVision.find(b, c.promptBottom, c.composerTop(), c.images);
        } finally {
            b.recycle();
        }
        if (first == null) return null;
        Thread.sleep(500);
        try (Chat fresh = inspect(service, prompt)) {
            if (fresh == null || fresh.window != c.window || fresh.count == 0 || !fresh.empty() || fresh.ambiguous || fresh.limit) {
                return null;
            }
            Bitmap second = fresh.takeScreen();
            if (second == null) second = service.captureCloneChatScreen(c.window);
            if (second == null) return null;
            WhatsAppCloneChatVision.Candidate chosen;
            int w = second.getWidth(), h = second.getHeight();
            long captured = SystemClock.elapsedRealtime();
            try {
                if (!fresh.badge && !WhatsAppCloneChatVision.badge(second)) return null;
                chosen = WhatsAppCloneChatVision.find(second, fresh.promptBottom, fresh.composerTop(), fresh.images);
            } finally {
                second.recycle();
            }
            if (!first.stable(chosen) || !canAct(service, projectId, scene)) return null;
            service.tapCloneChatArtwork(c.window, chosen.bounds.centerX(), chosen.bounds.centerY(), w, h, captured, projectId, scene);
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
            String entry = stage + (failureReason != null && !failureReason.isEmpty() ? ":" + failureReason : "");
            synchronized (stageHistory) {
                if (stageHistory.isEmpty() || !stageHistory.get(stageHistory.size() - 1).equals(entry)) {
                    stageHistory.add(entry);
                    if (stageHistory.size() > 32) stageHistory.remove(0);
                }
            }
        }
        latest = report(status, stage, scene, failureReason, detail, sendBounds, sendMethod, gestureResult);
    }

    private static JSONObject report(
        String status,
        String stage,
        int scene,
        String failureReason,
        String detail,
        String sendBounds,
        String sendMethod,
        String gestureResult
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
            JSONArray arr = new JSONArray();
            synchronized (stageHistory) {
                for (String s : stageHistory) arr.put(s);
            }
            j.put("stages", arr);
        } catch (Exception ignored) {}
        return j;
    }

    private static String safeMsg(String msg) {
        return (msg == null || msg.trim().isEmpty()) ? "unexpected error" : msg.trim();
    }

    // Inspect only the user-selected active WhatsApp/Clone window.
    // Message contents are never logged/stored. Body is scanned only after exact Meta AI header match.
    private static Chat inspect(JarvisAccessibilityService service, String prompt) throws InterruptedException {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (root == null) return null;
        Chat out = null;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        try {
            Rect r = new Rect();
            root.getBoundsInScreen(r);
            if (r.isEmpty()) return null;
            int top = r.top + (int) (r.height() * 0.15f);
            // Allow expanded tall multiline composers when the keyboard is dismissed.
            int composerMinBottom = r.top + (int) (r.height() * 0.40f);
            int sendMinX = r.left + (int) (r.width() * 0.74f);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, top);
            if (!header.meta) return null;
            out = new Chat(root.getWindowId(), header.badge, r);
            q.add(AccessibilityNodeInfo.obtain(root));
            int visited = 0;
            while (!q.isEmpty() && visited++ < 360) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    Rect b = new Rect();
                    n.getBoundsInScreen(b);
                    if (n.isVisibleToUser() && !n.isPassword() && !b.isEmpty()) {
                        if (n.isEditable() && b.bottom >= composerMinBottom && n.isEnabled()) {
                            if (out.composer != null) out.ambiguous = true;
                            else out.composer = AccessibilityNodeInfo.obtain(n);
                        } else if (!n.isEditable() && b.top >= top) {
                            CharSequence value = n.getText();
                            if (isSubmittedPrompt(prompt, value)) {
                                out.count++;
                                out.promptBottom = Math.max(out.promptBottom, b.bottom);
                            }
                            String cls = n.getClassName() == null ? "" : n.getClassName().toString();
                            String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT);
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
                    for (int i = 0; i < n.getChildCount() && q.size() < 360 - visited; i++) {
                        AccessibilityNodeInfo child = n.getChild(i);
                        if (child != null) q.addLast(child);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }
            if (out.composer == null) {
                out.close();
                return null;
            }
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
                        if (!out.empty() && out.visualMic && (out.badge || WhatsAppCloneChatVision.badge(screen))) {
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
        final boolean badge;
        final Rect screenBounds;
        AccessibilityNodeInfo composer, send;
        boolean ambiguous, limit, mic, visualMic;
        String visualEmptySnapshot;
        Bitmap screen;
        int count, promptBottom;
        final List<Rect> images = new ArrayList<>(), mics = new ArrayList<>();

        Chat(int window, boolean badge, Rect screenBounds) {
            this.window = window;
            this.badge = badge;
            this.screenBounds = new Rect(screenBounds);
        }

        boolean empty() {
            return composer != null && !ambiguous && (emptyComposerText(composer.getText(),
                android.os.Build.VERSION.SDK_INT >= 26 && composer.isShowingHintText(), mic, send != null)
                || visualEmptyStillValid(composer.getText(), visualEmptySnapshot, visualMic, send != null));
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
            Rect bounds = composerBounds();
            return "Input diagnostics: length=" + (value == null ? 0 : value.length())
                + ", placeholder=" + isKnownPlaceholder(value)
                + ", hint=" + (composer != null && android.os.Build.VERSION.SDK_INT >= 26 && composer.isShowingHintText())
                + ", mic=" + mic + ", visualMic=" + visualMic + ", screen=" + (screen != null)
                + ", cropOCR=" + (visualEmptySnapshot != null) + ", send=" + (send != null)
                + ", bounds=" + bounds.toShortString() + ".";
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
            if (composer == null || empty() || composer.getText() == null) return false;
            if (prompt.contentEquals(composer.getText())) return true;
            String p = prompt.trim().replaceAll("\\s+", " ");
            String actual = composer.getText().toString().trim().replaceAll("\\s+", " ");
            return p.equals(actual);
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
