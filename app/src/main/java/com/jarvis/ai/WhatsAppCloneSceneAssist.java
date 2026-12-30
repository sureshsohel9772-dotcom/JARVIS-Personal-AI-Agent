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
    private static volatile JSONObject latest = report("NOT_RUN", "IDLE", 0, "", "No scene assistance started.", "", "", "", new JSONObject());
    private static final List<String> stageHistory = Collections.synchronizedList(new ArrayList<>());
    private static volatile JSONObject latestComposerDiag = new JSONObject();
    private static final String ATTEMPT_KEY = "whatsappCloneAutoSendScene";
    private static final String ATTEMPT_METHOD_KEY = "whatsappCloneAutoSendMethod";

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
        latestComposerDiag = new JSONObject();
        recordStage(STAGE_AUTO_MODE_ACTIVE, "WAITING_CHAT", scene, "",
            "Opening the official WhatsApp Meta AI chat if accessible. Automatic workflow stays inside that verified chat.", "", "", "");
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
            final int openingScene = scene;
            String openResult = WhatsAppMetaAiAutoOpen.open(service,
                () -> canAct(service, projectId, openingScene));
            boolean editorResume = "META_CHAT_VERIFIED_AFTER_EDITOR_RETURN".equals(openResult);
            if (editorResume) {
                recordStage("EDITOR_RETURNED_TO_VERIFIED_CHAT","META_CHAT_VERIFIED",scene,"",
                    "Recovered from the already-open Meta AI Image edit; actual chat verified. Recovering saved scene checkpoint without duplicate Send.", "", "", "");
            } else if (!"META_CHAT_VERIFIED".equals(openResult)) {
                recordStage("CHAT_NOT_VERIFIED", "CHAT_NOT_VERIFIED", scene, openResult,
                    "Automatic WhatsApp open stopped: " + openResult
                    + ". No prompt sent and no private chat selected.", "", "", "");
                return;
            }
            while (canAct(service, projectId, scene)) {
                WhatsAppCloneChatVision.Candidate[] saved = {null};
                execute(service, projectId, scene, prompt, saved, editorResume);
                editorResume=false;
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
                if (!alreadyReturnedToMetaChat(service,projectId,next.scene,next.prompt)
                    && !service.returnFromCloneVerifiedViewer(projectId, next.scene, saved[0])) {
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

    // Some WhatsApp builds close the editor automatically after Save.
    // Never issue Back if the verified Meta AI composer is already ready.
    private static boolean alreadyReturnedToMetaChat(JarvisAccessibilityService service,String projectId,
            int scene,String prompt)throws InterruptedException{
        if(!canAct(service,projectId,scene))return false;
        JSONObject artifacts=JarvisAgentRuntime.getInstance(service).getProjectRepository().loadWorkflowArtifacts(projectId);
        try(Chat chat=inspect(service,prompt,MetaAiStepAutomation.readSavedImagePrompts(artifacts))){
            return chat!=null&&chat.composer!=null&&!chat.ambiguous&&!chat.limit&&chat.empty();
        }
    }

    private static void execute(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        String prompt,
        WhatsAppCloneChatVision.Candidate[] saved,
        boolean editorResume
    ) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 45000L;
        int window = -1;
        boolean filled = false;
        boolean verifiedViaReadback = false;
        boolean sawAnyWhatsApp = false;
        boolean sawHeaderMeta = false;
        boolean sawComposer = false;
        JSONObject savedArtifacts = JarvisAgentRuntime.getInstance(service).getProjectRepository().loadWorkflowArtifacts(projectId);
        List<String> scenePrompts = MetaAiStepAutomation.readSavedImagePrompts(savedArtifacts);
        // Even if a migration lost a reservation, a recovered open editor
        // may be the pending scene's already-generated response. This first
        // pass is recover-only; never refill/Send on mere editor navigation.
        boolean priorAttempt = editorResume || (savedArtifacts != null && savedArtifacts.optInt(ATTEMPT_KEY, 0) == scene);

        // Stage 1: Verify official Meta AI chat + select real multiline composer + fill if truly empty
        // (or accept exact existing pending draft via refreshed node OR safe clipboard read-back).
        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            if (WhatsAppCloneAccessProbe.activeWhatsAppVisible(service)) sawAnyWhatsApp = true;
            try (Chat c = inspect(service, prompt, scenePrompts)) {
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
                        // A durable Send reservation can survive a restart, an app switch or a
                        // collapsed/temporarily offscreen outgoing bubble. Never refill that scene.
                        if (priorAttempt) {
                            window = c.window;
                            recordStage("RECOVERING_SUBMITTED_TURN", "RECOVERING_SUBMITTED_TURN", scene, "",
                                "Previous Send attempt exists. Recovering its outgoing message and image without refilling or resending.", "", "", "");
                            break;
                        }
                        sawComposer = true;
                        window = c.window;
                        updateComposerDiag(c.composerDiag);
                        recordStage(STAGE_META_CHAT_VERIFIED, "META_CHAT_VERIFIED", scene, "",
                            "Official Meta AI chat window verified (badgeVerified=" + c.badge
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
                        Thread.sleep(400);
                        Bundle args = new Bundle();
                        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt);
                        boolean changed = false;
                        try (Chat fresh = inspect(service, prompt, scenePrompts)) {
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

        Thread.sleep(550);

        // Stage 2: Refresh snapshot, run non-mutating Send detection FIRST (so diagnostics always show it),
        // then verify exact prompt via refreshed accessibility node OR safe clipboard read-back.
        boolean alreadyOutgoing = false;
        boolean autoAttempt = false;
        String sendMethod = "";
        String sendBoundsStr = "";
        String gestureStatus = "";

        try (Chat c = inspect(service, prompt, scenePrompts)) {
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
            } else if (priorAttempt) {
                recordStage("RECOVERING_SUBMITTED_TURN", "RECOVERING_SUBMITTED_TURN", scene, "",
                    "Existing Send reservation preserved; searching for its outgoing message without duplicate Send.", "", "", "");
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
                    visualHit = findVisualSendHit(service, window, c.composerBounds(), c.screenBounds);
                    if (visualHit != null) {
                        sendMethod = "VISUAL_GREEN_SEND";
                        sendBoundsStr = visualHit.bounds.toShortString();
                        cd.sendVisualStatus = "FOUND:" + sendBoundsStr + " (bmp=" + visualHit.screenW + "x" + visualHit.screenH + ")";
                        cd.sendDetectedBounds = sendBoundsStr;
                        recordStage(STAGE_SEND_VISUAL_FOUND, "SEND_VISUAL_FOUND", scene, "",
                            "Detected green circular Send button with right-pointing contrast arrow at " + sendBoundsStr
                                + " (screen=" + visualHit.screenW + "x" + visualHit.screenH + ").",
                            sendBoundsStr, sendMethod, "");
                    } else {
                        cd.sendVisualStatus = visualSendDiagnostic.get();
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
                        Bitmap screenBmp = c.screen != null ? c.screen : service.captureCloneChatScreen(window);
                        boolean ownedBmp = (screenBmp != null && screenBmp != c.screen);
                        try {
                            if (screenBmp != null) {
                                Rect cb = c.composerBounds();
                                WhatsAppComposerVerifier.IntRect scaledCrop = WhatsAppComposerVerifier.computeComposerCrop(
                                    cb.left, cb.top, cb.right, cb.bottom,
                                    0, 0, screenBmp.getWidth(), screenBmp.getHeight(),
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
                                cd.ocrSummary = "ran=false,note=SCREEN_CAPTURE_UNAVAILABLE";
                            }
                        } finally {
                            if (ownedBmp && screenBmp != null) screenBmp.recycle();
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

                boolean verifiedBadge = c.badge || visualBadge(service, window);
                if (!verifiedBadge) {
                    recordStage("BADGE_NOT_VERIFIED", "BADGE_NOT_VERIFIED", scene, "META_AI_BADGE_NOT_VERIFIED",
                        "Official Meta AI verified badge could not be confirmed (node=" + c.badge
                            + ", visualBadge=false). Refusing to send for personal-chat safety.", sendBoundsStr, sendMethod, "");
                    return;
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

                try (Chat fresh = inspect(service, prompt, scenePrompts)) {
                    boolean freshPromptOk = fresh != null && (fresh.exact(prompt)
                        || (verifiedViaReadback && fresh.composer != null && fresh.composerBounds().equals(c.composerBounds())));
                    if (fresh == null || fresh.window != window || fresh.ambiguous || fresh.limit
                        || fresh.count > 0 || !freshPromptOk || !canAct(service, projectId, scene)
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
                        && freshPromptOk && fresh.safeSend()) {
                        Rect freshSendRect = new Rect();
                        fresh.send.getBoundsInScreen(freshSendRect);
                        sendBoundsStr = freshSendRect.toShortString();
                        nodeClicked = fresh.send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        gestureFallbackBounds = freshSendRect;
                        gestureSrcW = service.cloneDisplayWidth();
                        gestureSrcH = service.cloneDisplayHeight();
                        gestureCaptureMs = SystemClock.elapsedRealtime();
                    }
                }

                // An accepted accessibility click owns the single dispatch; wait for submission evidence.
                boolean submittedAfterClick = false;
                if (!alreadyOutgoing && nodeClicked) {
                    submittedAfterClick = waitBrieflyForSubmission(service, window, prompt, scenePrompts, 1800L);
                    if (submittedAfterClick) {
                        alreadyOutgoing = true;
                        recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                            "Prompt submitted via Accessibility Send node click (" + sendBoundsStr + ").",
                            sendBoundsStr, sendMethod, "NODE_CLICK_OK");
                    }
                }

                // Only if no node click was accepted: re-resolve a fresh Send target, then dispatch at most one gesture.
                if (!alreadyOutgoing && !submittedAfterClick && !nodeClicked && canAct(service, projectId, scene)) {
                    try (Chat recheck = inspect(service, prompt, scenePrompts)) {
                        boolean recheckPromptOk = recheck != null && recheck.count == 0 && (recheck.exact(prompt)
                            || (verifiedViaReadback && recheck.composer != null && recheck.composerBounds().equals(c.composerBounds())));
                        if (recheck != null && recheck.window == window && recheck.count > 0 && recheck.empty()) {
                            alreadyOutgoing = true;
                            recordStage(STAGE_SEND_SUBMISSION_VERIFIED, "SEND_SUBMISSION_VERIFIED", scene, "",
                                "Prompt submission verified before gesture fallback; no extra tap sent.",
                                sendBoundsStr, sendMethod, "NODE_CLICK_DELAYED_OK");
                        } else if (recheck != null && recheck.window == window && !recheck.limit
                            && !recheck.ambiguous && recheckPromptOk && (recheck.badge || visualBadge(service, window))) {
                            // Never use stale pre-reservation coordinates after keyboard or viewport changes.
                            gestureFallbackBounds = null;
                            if (recheck.send != null && recheck.send.refresh() && recheck.safeSend()) {
                                gestureFallbackBounds = new Rect();
                                recheck.send.getBoundsInScreen(gestureFallbackBounds);
                                gestureSrcW = service.cloneDisplayWidth();
                                gestureSrcH = service.cloneDisplayHeight();
                                gestureCaptureMs = SystemClock.elapsedRealtime();
                                sendBoundsStr = gestureFallbackBounds.toShortString();
                            } else {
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
                            if (gestureFallbackBounds != null && gestureSrcW > 0 && gestureSrcH > 0
                                && recheck.composer != null && recheck.composer.refresh()
                                && (recheck.exact(prompt) || (verifiedViaReadback && recheck.composerBounds().equals(c.composerBounds())))
                                && sameForeground(service, window)) {
                                int tapX = gestureFallbackBounds.centerX();
                                int tapY = gestureFallbackBounds.centerY();
                                String methodUsed = "VISUAL_GREEN_SEND".equals(sendMethod) ? "VISUAL_GREEN_SEND_GESTURE" : "NODE_FALLBACK_GESTURE";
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
                                    "Fresh Send button or composer could not be re-verified. No blind tap performed.",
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
        boolean imeDismissed = false;
        int recoveryScrolls = 0, responseScrolls = 0;
        long lastScroll = 0L, lastVisualTurnProbe = 0L;
        // Even if accessibility has not exposed the outgoing bubble yet, a
        // recorded attempt plus a verified empty composer permits viewport recovery,
        // but never authorizes an image association or a second Send.
        boolean recoveryAllowed = priorAttempt || autoAttempt || alreadyOutgoing;
        if (outgoing) {
            recordStage(STAGE_IMAGE_GENERATING, "WAITING_NEW_IMAGE", scene, "",
                "Submitted prompt confirmed. Waiting for new 16:9 image below Scene " + scene + " prompt.",
                sendBoundsStr, sendMethod, gestureStatus);
        }

        while (canAct(service, projectId, scene) && SystemClock.elapsedRealtime() < deadline) {
            try (Chat c = inspect(service, prompt, scenePrompts)) {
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
                    if (recoveryAllowed && c.count==0 && c.empty() && !c.ambiguous
                        && !service.cloneKeyboardAdjacent(c.composerBounds().bottom)
                        && SystemClock.elapsedRealtime()-lastVisualTurnProbe>4000L) {
                        lastVisualTurnProbe=SystemClock.elapsedRealtime();
                        if(recoverVisualTurn(service,c,prompt,scenePrompts))
                            recordStage("OUTGOING_BUBBLE_VISUALLY_VERIFIED","WAITING_NEW_IMAGE",scene,"",
                                "Current outgoing prompt uniquely matched in a complete green message bubble.",sendBoundsStr,sendMethod,gestureStatus);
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
                    if (recoveryAllowed && c.empty() && !c.ambiguous) {
                        if (!imeDismissed && service.cloneKeyboardAdjacent(c.composerBounds().bottom)) {
                            imeDismissed = true;
                            recordStage("POST_SEND_KEYBOARD_DISMISSING", "WAITING_NEW_IMAGE", scene, "",
                                "Verified empty composer beside an open Android keyboard; hiding only this keyboard to reveal the response.",
                                sendBoundsStr, sendMethod, gestureStatus);
                            boolean hidden = service.hideCloneKeyboard(c.window, c.composerBounds().bottom, projectId, scene);
                            recordStage(hidden ? "POST_SEND_KEYBOARD_DISMISSED" : "POST_SEND_KEYBOARD_NOT_DISMISSED",
                                "WAITING_NEW_IMAGE", scene, "", hidden
                                    ? "Keyboard dismiss requested. Rechecking current message and image."
                                    : "Keyboard changed or could not be safely dismissed. No Back retry.",
                                sendBoundsStr, sendMethod, gestureStatus);
                            Thread.sleep(850L);
                            continue;
                        }
                        int w = service.cloneDisplayWidth();
                        int h = service.cloneDisplayHeight();
                        int header = Math.max(c.screenBounds.top + c.screenBounds.height()/8, w/4);
                        long now = SystemClock.elapsedRealtime();
                        if (!service.cloneKeyboardAdjacent(c.composerBounds().bottom) && now-lastScroll>1800L
                            && w>0 && h>0) {
                            int move=0;
                            if (c.count==0 && recoveryScrolls<3) {
                                move=-Math.round(w*.30f); // Reveal original prompt above the image, not other chats.
                                recoveryScrolls++;
                            } else if (c.count>0 && responseScrolls<3) {
                                move=WhatsAppSubmittedTurn.newerScrollDistance(w, header, c.promptBottom, c.composerTop());
                                if(move>0)responseScrolls++;
                            }
                            if(move!=0){
                                lastScroll=now;
                                recordStage("CURRENT_TURN_VIEWPORT_RECOVERY", "WAITING_NEW_IMAGE", scene, "",
                                    "Repositioning the verified chat to find the current scene prompt and its response (bounded scroll).",
                                    sendBoundsStr, sendMethod, gestureStatus);
                                service.scrollCloneResponse(c.window, header, c.composerTop(), move, projectId, scene);
                                Thread.sleep(650L);
                                continue;
                            }
                        }
                    }
                    if (outgoing && c.count > 0 && c.empty() && !c.ambiguous && c.promptBottom > 0) {
                        WhatsAppCloneChatVision.Candidate candidate = tryOpenArtwork(service, projectId, scene, prompt, scenePrompts, c);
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
        List<String> scenePrompts,
        long timeoutMs
    ) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end && !cancelled) {
            Thread.sleep(350);
            try (Chat c = inspect(service, prompt, scenePrompts)) {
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

    private static final ThreadLocal<String> visualSendDiagnostic = ThreadLocal.withInitial(() -> "NOT_FOUND");

    private static VisualSendHit findVisualSendHit(JarvisAccessibilityService service, int window,
                                                   Rect composerBounds, Rect windowBounds) {
        visualSendDiagnostic.set("COMPOSER_BOUNDS_INVALID");
        if (composerBounds == null || composerBounds.isEmpty()) return null;
        Bitmap screen = service.captureCloneChatScreen(window);
        long capturedMs = SystemClock.elapsedRealtime();
        if (screen == null) { visualSendDiagnostic.set("SCREENSHOT_UNAVAILABLE"); return null; }
        try {
            int w = screen.getWidth();
            int h = screen.getHeight();
            // captureCloneChatScreen returns full-display pixels. Accessibility
            // bounds are already display coordinates, even with IME resizing.
            Rect mappedComposer = composerBounds;
            if(mappedComposer.left<0||mappedComposer.top<0
                ||mappedComposer.right>w||mappedComposer.bottom>h)return null;
            ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findWhatsAppComposerSend(
                screen::getPixel, w, h, mappedComposer.left, mappedComposer.top, mappedComposer.right, mappedComposer.bottom
            );
            if (hit == null) { visualSendDiagnostic.set("SEND_SHAPE_NOT_FOUND"); return null; }
            Rect r = new Rect(hit.left, hit.top, hit.right, hit.bottom);
            if (!isSafeSendBounds(r.left, r.top, r.right, r.bottom,
                mappedComposer.left, mappedComposer.top, mappedComposer.right, mappedComposer.bottom,
                0, 0, w, h)) {
                visualSendDiagnostic.set("UNSAFE_SEND_BOUNDS");
                return null;
            }
            visualSendDiagnostic.set("FOUND");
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
        return service.verifyCloneChatVisualBadge(window);
    }

    private static boolean recoverVisualTurn(JarvisAccessibilityService service,Chat c,String prompt,
                                              List<String> scenePrompts)throws InterruptedException {
        if(c.count>0)return true;
        if(!c.empty()||c.ambiguous||c.limit||!sameForeground(service,c.window))return false;
        if(c.screen==null)c.screen=service.captureCloneChatScreen(c.window);
        if(c.screen==null)return false;
        int w=c.screen.getWidth(),h=c.screen.getHeight();
        WhatsAppSubmittedTurnVision.Bounds hit=WhatsAppSubmittedTurnVision.find(c.screen::getPixel,w,h,
            Math.max(w/4,c.screenBounds.top+c.screenBounds.height()/8),c.composerTop());
        if(hit==null)return false;
        Rect bubble=new Rect(hit.left,hit.top,hit.right,hit.bottom);
        if(!WhatsAppCloneHeaderOcr.matchesSubmittedBubble(c.screen,bubble,prompt,scenePrompts)
            ||!sameForeground(service,c.window))return false;
        c.count=1;
        c.promptBottom=Math.min(c.composerTop(),hit.bottom+w/55);
        return true;
    }

    private static WhatsAppCloneChatVision.Candidate tryOpenArtwork(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        String prompt,
        List<String> scenePrompts,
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
        try (Chat fresh = inspect(service, prompt, scenePrompts)) {
            if (fresh == null || fresh.window != c.window || !fresh.empty() || fresh.ambiguous || fresh.limit) {
                return null;
            }
            if(fresh.count==0&&!recoverVisualTurn(service,fresh,prompt,scenePrompts))return null;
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
            if (!service.tapCloneChatArtwork(c.window, chosen.bounds.centerX(), chosen.bounds.centerY(),
                w, h, captured, projectId, scene)) return null;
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
            String entry = stage + (failureReason != null && !failureReason.isEmpty() ? ":" + failureReason : "");
            synchronized (stageHistory) {
                if (stageHistory.isEmpty() || !stageHistory.get(stageHistory.size() - 1).equals(entry)) {
                    stageHistory.add(entry);
                    if (stageHistory.size() > 48) stageHistory.remove(0);
                }
            }
        }
        latest = report(status, stage, scene, failureReason, detail, sendBounds, sendMethod, gestureResult, latestComposerDiag);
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
            if (composerDiag != null && composerDiag.length() > 0) {
                j.put("composerDiagnostics", composerDiag);
            }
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
    // Enumerates ALL editable candidates (up to 1200 nodes), refreshes snapshots, and selects the real
    // expanded multiline composer via WhatsAppComposerVerifier instead of blindly grabbing the first node.
    private static Chat inspect(JarvisAccessibilityService service, String prompt, List<String> scenePrompts) throws InterruptedException {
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
            int top = r.top + (int) (r.height() * 0.15f);
            // Allow expanded tall multiline composers when the keyboard is dismissed.
            int composerMinBottom = r.top + (int) (r.height() * 0.35f);
            int sendMinX = r.left + (int) (r.width() * 0.72f);
            WhatsAppCloneAccessProbe.Header header = WhatsAppCloneAccessProbe.inspectHeader(root, top);
            if (!header.meta) return null;
            if (!header.badge && !service.verifyCloneChatVisualBadge(root.getWindowId())) return null;
            if (!sameForeground(service,root.getWindowId())) return null;
            // Badge is rechecked at each inspection; never treat a prior chat
            // open or a matching window ID as permission to read or send.
            out = new Chat(root.getWindowId(), true, r);
            q.add(AccessibilityNodeInfo.obtain(root));
            int visited = 0;
            final int maxNodes = 1200;
            String expectedNormalized=WhatsAppSubmittedTurn.normalize(prompt);
            List<Rect> readMoreBounds = new ArrayList<>();
            List<Rect> possibleCollapsedBounds = new ArrayList<>();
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
                        } else if (b.bottom > top && b.top < r.bottom) {
                            CharSequence value = n.getText();
                            // A clipped top edge is common when the image scrolls into view.
                            // Match only the scene's exact text or its uniquely identifiable
                            // explicit collapsed WhatsApp bubble, never an arbitrary prefix.
                            boolean rightAlignedBody = b.right >= r.left + r.width()*.80f
                                && b.left >= r.left + r.width()*.07f;
                            String normalized = WhatsAppSubmittedTurn.normalize(value);
                            boolean exactText = !normalized.isEmpty()
                                && expectedNormalized.equals(normalized);
                            if (exactText || (rightAlignedBody && normalized.length()>=350 && WhatsAppSubmittedTurn.matches(prompt,value,false,scenePrompts))) {
                                out.count++;
                                out.promptBottom = Math.max(out.promptBottom, b.bottom);
                            } else if (rightAlignedBody && normalized.length()>=350 && WhatsAppSubmittedTurn.matches(prompt,value,true,scenePrompts)) {
                                possibleCollapsedBounds.add(new Rect(b));
                            }
                            if (WhatsAppSubmittedTurn.readMoreLabel(value)
                                || WhatsAppSubmittedTurn.readMoreLabel(n.getContentDescription())) {
                                readMoreBounds.add(new Rect(b));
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
                    for (int i = 0; i < n.getChildCount() && q.size() < maxNodes - visited; i++) {
                        AccessibilityNodeInfo child = n.getChild(i);
                        if (child != null) q.addLast(child);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }
            // Read more may be a separate sibling instead of part of the TextView.
            // Associate only a label directly at the bottom of the matching bubble.
            for (Rect candidate : possibleCollapsedBounds) {
                for (Rect label : readMoreBounds) {
                    if (label.left >= candidate.left-r.width()/25
                        && label.left < candidate.right && label.top >= candidate.bottom-r.width()/12
                        && label.top <= candidate.bottom+r.width()/10) {
                        out.count++;
                        out.promptBottom = Math.max(out.promptBottom, Math.max(candidate.bottom,label.bottom));
                        break;
                    }
                }
            }
            if(out.count>0) for(Rect label:readMoreBounds) {
                if (Math.abs(label.top-out.promptBottom)<=r.width()/9)out.promptBottom=Math.max(out.promptBottom,label.bottom);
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
                if (!out.empty() && !out.matchPrompt(prompt).exact) {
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
        final boolean badge;
        final Rect screenBounds;
        final WhatsAppComposerVerifier.ComposerDiagnostics composerDiag = new WhatsAppComposerVerifier.ComposerDiagnostics();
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
