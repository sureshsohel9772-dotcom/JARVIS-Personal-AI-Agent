package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.json.JSONObject;

/**
 * V1542 sequential, cross-viewport recovery state machine for native Meta AI.
 *
 * Replaces simultaneous prompt-and-image single-viewport matching with an explicit,
 * persisted 11-state sequence that survives controlled forward scrolling when a long
 * expanded prompt and its generated response image cannot fit on one screen:
 *
 * 1. CONVERSATION_VERIFIED
 * 2. EXPECTED_PROMPT_LOCATED
 * 3. EXACT_PROMPT_VERIFIED
 * 4. VERIFIED_TURN_IDENTITY_SAVED
 * 5. RESPONSE_SEARCH_STARTED
 * 6. RESPONSE_IMAGE_LOCATED
 * 7. RESPONSE_ASSOCIATION_VERIFIED
 * 8. IMAGE_VIEWER_OPENED
 * 9. IMAGE_DOWNLOADED
 * 10. IMAGE_VERIFIED
 * 11. NEXT_SCENE_STARTED
 */
final class MetaAiTurnRecoveryStateMachine {

    static final String STATE_CONVERSATION_VERIFIED = "CONVERSATION_VERIFIED";
    static final String STATE_EXPECTED_PROMPT_LOCATED = "EXPECTED_PROMPT_LOCATED";
    static final String STATE_EXACT_PROMPT_VERIFIED = "EXACT_PROMPT_VERIFIED";
    static final String STATE_VERIFIED_TURN_IDENTITY_SAVED = "VERIFIED_TURN_IDENTITY_SAVED";
    static final String STATE_RESPONSE_SEARCH_STARTED = "RESPONSE_SEARCH_STARTED";
    static final String STATE_RESPONSE_IMAGE_LOCATED = "RESPONSE_IMAGE_LOCATED";
    static final String STATE_RESPONSE_ASSOCIATION_VERIFIED = "RESPONSE_ASSOCIATION_VERIFIED";
    static final String STATE_IMAGE_VIEWER_OPENED = "IMAGE_VIEWER_OPENED";
    static final String STATE_IMAGE_DOWNLOADED = "IMAGE_DOWNLOADED";
    static final String STATE_IMAGE_VERIFIED = "IMAGE_VERIFIED";
    static final String STATE_NEXT_SCENE_STARTED = "NEXT_SCENE_STARTED";

    static final String ARTIFACT_KEY_VERIFIED_TURN = "metaAiVerifiedTurn";

    enum ForwardDecisionType {
        ASSOCIATED_FULL_MEDIA_CARD,
        PARTIAL_MEDIA_CARD_SCROLL_FORWARD,
        NEED_SCROLL_FORWARD,
        BOUNDARY_REACHED_NO_IMAGE,
        BLOCKED_CONVERSATION_CHANGED,
        BLOCKED_UNEXPECTED_EARLIER_SCENE,
        BLOCKED_LATER_SCENE_BOUNDARY_CROSSED
    }

    static final class VerifiedTurnIdentity {
        final int sceneIndex;
        final int sceneNumber;
        final int expectedPromptLength;
        final String promptSha256;
        final int observedTextLength;
        final int observedDescLength;
        final String conversationIdentity;
        final String promptBounds;
        final String promptMatchSource;
        final long verifiedAtMs;
        int lastScrollStep;
        String lastScrollDirection;
        String lastMediaBounds;
        String lastState;

        VerifiedTurnIdentity(
            int sceneIndex,
            int sceneNumber,
            int expectedPromptLength,
            String promptSha256,
            int observedTextLength,
            int observedDescLength,
            String conversationIdentity,
            String promptBounds,
            String promptMatchSource,
            long verifiedAtMs,
            int lastScrollStep,
            String lastScrollDirection,
            String lastMediaBounds,
            String lastState
        ) {
            this.sceneIndex = sceneIndex;
            this.sceneNumber = sceneNumber;
            this.expectedPromptLength = expectedPromptLength;
            this.promptSha256 = promptSha256 != null ? promptSha256 : "";
            this.observedTextLength = observedTextLength;
            this.observedDescLength = observedDescLength;
            this.conversationIdentity = conversationIdentity != null ? conversationIdentity : "";
            this.promptBounds = promptBounds != null ? promptBounds : "none";
            this.promptMatchSource = promptMatchSource != null ? promptMatchSource : "";
            this.verifiedAtMs = verifiedAtMs;
            this.lastScrollStep = Math.max(0, lastScrollStep);
            this.lastScrollDirection = lastScrollDirection != null ? lastScrollDirection : "none";
            this.lastMediaBounds = lastMediaBounds != null ? lastMediaBounds : "none";
            this.lastState = lastState != null ? lastState : STATE_VERIFIED_TURN_IDENTITY_SAVED;
        }

        boolean matchesScene(int expectedIndex, String expectedPrompt) {
            String norm = normalize(expectedPrompt);
            return sceneIndex == expectedIndex
                && expectedPromptLength == norm.length()
                && promptSha256.equals(sha256(norm));
        }

        String summary() {
            return "scene=" + sceneNumber + " sha=" + shortHash(promptSha256)
                + " len=" + expectedPromptLength + " state=" + lastState
                + " scroll=" + lastScrollDirection + "#" + lastScrollStep;
        }

        JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("sceneIndex", sceneIndex);
                obj.put("sceneNumber", sceneNumber);
                obj.put("expectedPromptLength", expectedPromptLength);
                obj.put("promptSha256", promptSha256);
                obj.put("observedTextLength", observedTextLength);
                obj.put("observedDescLength", observedDescLength);
                obj.put("conversationIdentity", conversationIdentity);
                obj.put("promptBounds", promptBounds);
                obj.put("promptMatchSource", promptMatchSource);
                obj.put("verifiedAtMs", verifiedAtMs);
                obj.put("lastScrollStep", lastScrollStep);
                obj.put("lastScrollDirection", lastScrollDirection);
                obj.put("lastMediaBounds", lastMediaBounds);
                obj.put("lastState", lastState);
            } catch (Exception ignored) {
            }
            return obj;
        }

        static VerifiedTurnIdentity fromJson(JSONObject obj) {
            if (obj == null) return null;
            int idx = obj.optInt("sceneIndex", -1);
            int num = obj.optInt("sceneNumber", idx + 1);
            int len = obj.optInt("expectedPromptLength", -1);
            String sha = obj.optString("promptSha256", "");
            if (idx < 0 || len < 18 || !sha.matches("[0-9a-f]{64}")) return null;
            return new VerifiedTurnIdentity(
                idx, num, len, sha,
                obj.optInt("observedTextLength", 0),
                obj.optInt("observedDescLength", 0),
                obj.optString("conversationIdentity", ""),
                obj.optString("promptBounds", "none"),
                obj.optString("promptMatchSource", ""),
                obj.optLong("verifiedAtMs", 0L),
                obj.optInt("lastScrollStep", 0),
                obj.optString("lastScrollDirection", "none"),
                obj.optString("lastMediaBounds", "none"),
                obj.optString("lastState", STATE_VERIFIED_TURN_IDENTITY_SAVED)
            );
        }
    }

    static final class ForwardEvaluation {
        final ForwardDecisionType type;
        final UiElementInfo mediaCard;
        final UiElementInfo visiblePrompt;
        final boolean promptStillVisible;
        final int turnStartY;
        final int turnEndY;
        final String conversationIdentity;
        final String associationResult;
        final String blockingCondition;
        final String mediaBounds;
        final boolean partialMedia;

        ForwardEvaluation(
            ForwardDecisionType type,
            UiElementInfo mediaCard,
            UiElementInfo visiblePrompt,
            boolean promptStillVisible,
            int turnStartY,
            int turnEndY,
            String conversationIdentity,
            String associationResult,
            String blockingCondition,
            String mediaBounds,
            boolean partialMedia
        ) {
            this.type = type;
            this.mediaCard = mediaCard;
            this.visiblePrompt = visiblePrompt;
            this.promptStillVisible = promptStillVisible;
            this.turnStartY = turnStartY;
            this.turnEndY = turnEndY;
            this.conversationIdentity = conversationIdentity != null ? conversationIdentity : "";
            this.associationResult = associationResult != null ? associationResult : "";
            this.blockingCondition = blockingCondition != null ? blockingCondition : "";
            this.mediaBounds = mediaBounds != null ? mediaBounds : "none";
            this.partialMedia = partialMedia;
        }
    }

    private MetaAiTurnRecoveryStateMachine() {}

    static String normalize(String text) {
        return text == null ? "" : text
            .replace('\u00a0', ' ')
            .replace('\u202f', ' ')
            .trim()
            .replaceAll("\\s+", " ");
    }

    static String sha256(String normalizedText) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                .digest((normalizedText == null ? "" : normalizedText).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b & 255) >>> 4, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static String shortHash(String sha) {
        if (sha == null || sha.isEmpty()) return "none";
        return sha.length() <= 12 ? sha : sha.substring(0, 12);
    }

    static String formatBounds(UiElementInfo node) {
        if (!MetaAiViewerControls.hasBounds(node)) return "none";
        return node.left + "," + node.top + "," + node.right + "," + node.bottom;
    }

    static VerifiedTurnIdentity createVerifiedIdentity(
        int sceneIndex,
        String expectedPrompt,
        UiElementInfo exactNode,
        String conversationIdentity,
        long nowMs
    ) {
        String norm = normalize(expectedPrompt);
        int textLen = exactNode.metaAiMessageReadback != null
            ? exactNode.metaAiMessageReadback.textLength()
            : exactNode.text.trim().length();
        int descLen = exactNode.metaAiMessageReadback != null
            ? exactNode.metaAiMessageReadback.descriptionLength()
            : exactNode.contentDesc.trim().length();
        String source;
        if (exactNode.metaAiMessageReadback != null) {
            source = exactNode.metaAiMessageReadback.hasDescription()
                && exactNode.metaAiMessageReadback.descriptionLength() == norm.length()
                ? "EXACT_FINGERPRINT_DESC"
                : "EXACT_FINGERPRINT_TEXT";
        } else {
            source = "EXACT_TEXT";
        }
        return new VerifiedTurnIdentity(
            sceneIndex, sceneIndex + 1, norm.length(), sha256(norm),
            textLen, descLen, conversationIdentity, formatBounds(exactNode),
            source, nowMs, 0, "none", "none", STATE_VERIFIED_TURN_IDENTITY_SAVED
        );
    }

    /**
     * Evaluate the current viewport strictly AFTER the current scene's outgoing prompt
     * has been exact-verified and saved in {@code turn}. Allows the outgoing prompt to
     * scroll off the top while enforcing conversation identity, scroll continuity, and
     * subsequent outgoing-message boundaries.
     */
    static ForwardEvaluation evaluateForwardResponse(
        VerifiedTurnIdentity turn,
        List<UiElementInfo> nodes,
        String targetPackage,
        List<String> prompts,
        int scrollAttempt
    ) {
        String currentConvId = MetaAiViewerControls.conversationIdentity(nodes, targetPackage);
        if (turn == null) {
            return new ForwardEvaluation(
                ForwardDecisionType.BLOCKED_CONVERSATION_CHANGED, null, null, false, -1, -1,
                currentConvId, "MISSING_VERIFIED_TURN_IDENTITY",
                "MetaAiTurnRecoveryStateMachine.evaluateForwardResponse: turn==null", "none", false
            );
        }
        if (!MetaAiViewerControls.sameConversation(turn.conversationIdentity, currentConvId)) {
            return new ForwardEvaluation(
                ForwardDecisionType.BLOCKED_CONVERSATION_CHANGED, null, null, false, -1, -1,
                currentConvId, "CONVERSATION_IDENTITY_CHANGED",
                "MetaAiViewerControls.sameConversation: baseline=(" + turn.conversationIdentity
                    + ") != current=(" + currentConvId + ")",
                "none", false
            );
        }
        UiElementInfo composer = MetaAiViewerControls.chatComposer(nodes);
        int composerTop = MetaAiViewerControls.hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        UiElementInfo history = MetaAiViewerControls.findConversationHistoryList(nodes);
        int listTop = MetaAiViewerControls.hasBounds(history) ? Math.max(0, history.top) : 0;

        UiElementInfo visibleExact = MetaAiViewerControls.findExactPromptNode(nodes, prompts, turn.sceneIndex);
        boolean promptStillVisible = visibleExact != null && MetaAiViewerControls.hasBounds(visibleExact);

        int turnStartY;
        if (promptStillVisible) {
            turnStartY = visibleExact.bottom;
            // If the verified tall prompt still reaches behind or to the Reply composer,
            // its response image cannot fit above Reply on this frame — scroll forward.
            if (turnStartY >= composerTop - 48) {
                return new ForwardEvaluation(
                    ForwardDecisionType.NEED_SCROLL_FORWARD, null, visibleExact, true,
                    turnStartY, composerTop, currentConvId,
                    "PROMPT_OCCUPIES_VIEWPORT_SCROLL_FORWARD",
                    "evaluateForwardResponse: prompt.bottom(" + turnStartY + ")>=composerTop-48(" + (composerTop - 48) + ")",
                    "none", false
                );
            }
        } else {
            // Prompt has scrolled off the top edge of the viewport during forward search.
            // Check that we did not jump backward onto an earlier scene or forward past a later scene.
            UiElementInfo otherAbove = MetaAiViewerControls.findOtherScenePromptAbove(
                nodes, prompts, composerTop, turn.sceneIndex);
            if (otherAbove != null) {
                int otherIdx = MetaAiViewerControls.findMatchedPromptIndex(otherAbove, prompts);
                if (otherIdx >= 0 && otherIdx < turn.sceneIndex) {
                    return new ForwardEvaluation(
                        ForwardDecisionType.BLOCKED_UNEXPECTED_EARLIER_SCENE, null, null, false,
                        otherAbove.bottom, composerTop, currentConvId,
                        "EARLIER_SCENE_IMAGE_REJECTED",
                        "findOtherScenePromptAbove: sceneIndex=" + otherIdx + " above current=" + turn.sceneIndex,
                        "none", false
                    );
                }
                if (otherIdx > turn.sceneIndex) {
                    return new ForwardEvaluation(
                        ForwardDecisionType.BLOCKED_LATER_SCENE_BOUNDARY_CROSSED, null, null, false,
                        listTop, otherAbove.top, currentConvId,
                        "LATER_SCENE_IMAGE_REJECTED",
                        "findOtherScenePromptAbove: laterSceneIndex=" + otherIdx + " visible without current=" + turn.sceneIndex,
                        "none", false
                    );
                }
            }
            if (scrollAttempt <= 0 && turn.lastScrollStep <= 0) {
                return new ForwardEvaluation(
                    ForwardDecisionType.NEED_SCROLL_FORWARD, null, null, false,
                    listTop, composerTop, currentConvId,
                    "PROMPT_OFFSCREEN_BEFORE_SCROLL",
                    "evaluateForwardResponse: prompt not visible and scrollAttempt==0",
                    "none", false
                );
            }
            turnStartY = listTop;
        }

        int turnEndY = MetaAiViewerControls.findResponseBoundaryBelow(nodes, prompts, turnStartY, turn.sceneIndex);
        boolean hitNextPromptBoundary = turnEndY < composerTop;
        UiElementInfo candidateCard = MetaAiViewerControls.findPartialOrFullMediaCard(nodes, turnStartY, turnEndY);
        if (candidateCard != null) {
            boolean full = MetaAiViewerControls.isMediaCardFullyVisible(candidateCard, nodes);
            String mBounds = formatBounds(candidateCard);
            if (full) {
                return new ForwardEvaluation(
                    ForwardDecisionType.ASSOCIATED_FULL_MEDIA_CARD, candidateCard, visibleExact,
                    promptStillVisible, turnStartY, turnEndY, currentConvId,
                    "MATCHED_CROSS_VIEWPORT_RESPONSE id=" + candidateCard.viewId
                        + " desc=" + candidateCard.contentDesc,
                    "", mBounds, false
                );
            }
            return new ForwardEvaluation(
                ForwardDecisionType.PARTIAL_MEDIA_CARD_SCROLL_FORWARD, candidateCard, visibleExact,
                promptStillVisible, turnStartY, turnEndY, currentConvId,
                "PARTIAL_MEDIA_CARD_LOCATED_SCROLL_TO_VIEW id=" + candidateCard.viewId
                    + " desc=" + candidateCard.contentDesc,
                "isMediaCardFullyVisible: bottom(" + candidateCard.bottom + ")>composerTop(" + composerTop + ")",
                mBounds, true
            );
        }

        // No card within [turnStartY, turnEndY): inspect out-of-turn cards purely for accurate rejection reason.
        UiElementInfo laterCard = hitNextPromptBoundary
            ? MetaAiViewerControls.findPartialOrFullMediaCard(nodes, turnEndY, composerTop)
            : null;
        if (laterCard != null) {
            return new ForwardEvaluation(
                ForwardDecisionType.BOUNDARY_REACHED_NO_IMAGE, null, visibleExact,
                promptStillVisible, turnStartY, turnEndY, currentConvId,
                "LATER_SCENE_IMAGE_REJECTED",
                "findResponseBoundaryBelow: nextPromptTop=" + turnEndY + " precedes card=" + formatBounds(laterCard),
                formatBounds(laterCard), false
            );
        }
        if (hitNextPromptBoundary) {
            return new ForwardEvaluation(
                ForwardDecisionType.BOUNDARY_REACHED_NO_IMAGE, null, visibleExact,
                promptStillVisible, turnStartY, turnEndY, currentConvId,
                "NEXT_PROMPT_BOUNDARY_REACHED_NO_IMAGE",
                "findResponseBoundaryBelow: nextPromptTop=" + turnEndY + " with no image in [" + turnStartY + "," + turnEndY + ")",
                "none", false
            );
        }
        UiElementInfo earlierCard = promptStillVisible
            ? MetaAiViewerControls.findPartialOrFullMediaCard(nodes, 0, Math.max(0, visibleExact.top))
            : null;
        String assoc = earlierCard != null ? "EARLIER_SCENE_IMAGE_REJECTED" : "NO_IMAGE_CARD_IN_VIEWPORT_SCROLL_FORWARD";
        String reason = earlierCard != null
            ? "evaluateForwardResponse: card=" + formatBounds(earlierCard) + " sits above verified prompt.top=" + visibleExact.top
            : "findPartialOrFullMediaCard: empty in [" + turnStartY + "," + turnEndY + ")";
        return new ForwardEvaluation(
            ForwardDecisionType.NEED_SCROLL_FORWARD, null, visibleExact,
            promptStillVisible, turnStartY, turnEndY, currentConvId,
            assoc, reason, earlierCard != null ? formatBounds(earlierCard) : "none", false
        );
    }
}
