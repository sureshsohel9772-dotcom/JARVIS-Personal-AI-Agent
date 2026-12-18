package com.jarvis.ai;

import java.util.List;
import java.util.Locale;

/** Policy for selecting a completed assistant message, not a code-block or user Copy button. */
final class ChatGptClipboardCapture {
    static final String SOURCE = "ChatGPT clipboard:";
    private ChatGptClipboardCapture() {}

    static AutomationDriver.UiElementInfo latestCopy(List<AutomationDriver.UiElementInfo> elements) {
        if (elements == null || UiCheckHelper.isGenerationStillInProgress(elements)
            || UiCheckHelper.findScrollToBottomButton(elements) != null) return null;
        int composerTop = Integer.MAX_VALUE;
        for (AutomationDriver.UiElementInfo e : elements) {
            if (e != null && e.editable && e.enabled && e.top > 0 && e.bottom > e.top) {
                composerTop = Math.min(composerTop, e.top);
            }
        }
        AutomationDriver.UiElementInfo best = null;
        for (AutomationDriver.UiElementInfo copy : elements) {
            if (copy == null || !copy.enabled || copy.editable || copy.bottom <= copy.top
                || copy.bottom > composerTop) continue;
            String label = label(copy);
            if (!label.equals("copy") && !label.equals("copy response") && !label.equals("copy message")) continue;
            // The observed ChatGPT Compose UI puts Read aloud and Share beside Copy.
            // This prevents a code block's own Copy control being mistaken for the full answer.
            boolean read = false, share = false;
            int center = copy.top + (copy.bottom - copy.top) / 2;
            for (AutomationDriver.UiElementInfo peer : elements) {
                if (peer == null || !peer.enabled || peer.bottom <= peer.top
                    || center < peer.top || center > peer.bottom || peer.bottom > composerTop) continue;
                read |= label(peer).equals("read aloud");
                share |= label(peer).equals("share");
            }
            if (read && share && (best == null || copy.top > best.top)) best = copy;
        }
        return best;
    }

    static String label(AutomationDriver.UiElementInfo e) {
        return (e.contentDesc.isEmpty() ? e.text : e.contentDesc).trim().toLowerCase(Locale.ROOT);
    }

    static boolean shouldTryFullCopy(String visibleAssistantText) {
        // At the bottom of a long response the opening brace may be entirely
        // off-screen. A tail-only viewport is NONE rather than TRUNCATED_JSON.
        // latestCopy still requires the complete assistant action row.
        return ChatGptResponseVerification.inspectJsonCompleteness(visibleAssistantText)
            != ChatGptResponseVerification.JsonState.COMPLETE_JSON;
    }

    static boolean fresh(long timestamp, long clickStarted, long now) {
        return timestamp >= clickStarted && timestamp <= now && clickStarted > 0;
    }

    static boolean isCopied(String detail) {
        return detail != null && detail.startsWith(SOURCE);
    }
}
