package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import java.util.Locale;

/** Finds only an explicit ChatGPT Send control and falls back to its fresh screen bounds. */
final class ChatGptSendController {
    private ChatGptSendController() {}

    static UiElementInfo findSend(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo composer = UiCheckHelper.findPromptInputField(elements);
        if (composer == null) return null;
        UiElementInfo result = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || el.scrollable
                || UiCheckHelper.isDurationSelectorElement(el)) continue;
            if (!isSendLabel(el.contentDesc) && !isSendLabel(el.text)
                && !isSendId(el.viewId)) continue;
            if (hasBounds(composer) && hasBounds(el)) {
                int height = el.bottom - el.top;
                int width = el.right - el.left;
                if (width > (composer.right - composer.left) / 2
                    || height > Math.max(200, (composer.right - composer.left) / 3)) continue;
                // Allow the row immediately below a tall composer (including a visible keyboard).
                if (el.bottom < composer.top || el.top > composer.bottom + 2 * height
                    || el.right < (composer.left + composer.right) / 2) continue;
            }
            if (result != null) {
                // Ancestor/child nodes can expose the same button. Never choose between
                // distinct labelled controls, even if both claim to be Send.
                if (!sameBounds(result, el)) return null;
                if (el.clickable && !result.clickable) result = el;
            } else {
                result = el;
            }
        }
        return result;
    }

    private static boolean isSendLabel(String value) {
        String s = value.trim().toLowerCase(Locale.ROOT);
        return s.equals("send") || s.equals("send prompt") || s.equals("send message")
            || s.equals("send button") || s.equals("submit message") || s.equals("भेजें")
            || s.equals("संदेश भेजें");
    }

    private static boolean isSendId(String value) {
        String s = value.toLowerCase(Locale.ROOT);
        int separator = Math.max(s.lastIndexOf('/'), s.lastIndexOf(':'));
        s = s.substring(separator + 1).replace("-", "").replace("_", "");
        return s.equals("send") || s.equals("sendbtn") || s.equals("sendbutton") || s.equals("sendmessage")
            || s.equals("sendmessagebutton") || s.equals("sendprompt") || s.equals("sendpromptbutton");
    }

    static boolean hasBounds(UiElementInfo el) {
        return el != null && el.left >= 0 && el.top >= 0
            && el.right > el.left && el.bottom > el.top;
    }

    private static boolean sameBounds(UiElementInfo a, UiElementInfo b) {
        return hasBounds(a) && hasBounds(b) && a.left == b.left && a.top == b.top
            && a.right == b.right && a.bottom == b.bottom;
    }

    static ActionOutcome clickWithFallback(AutomationDriver driver, ActionOutcome inspected,
                                            UiElementInfo send) {
        if (Thread.currentThread().isInterrupted()) {
            return ActionOutcome.error("TASK_INTERRUPTED", "Send cancelled.", inspected.targetPackage);
        }
        // Compose often exposes generic resource IDs on multiple nodes. Prefer the
        // precise accessibility label; fall back to the ID only when no label exists.
        ActionOutcome clicked = driver.click(
            isSendLabel(send.contentDesc) || isSendLabel(send.text) ? "" : send.viewId,
            isSendLabel(send.contentDesc) ? send.contentDesc : "",
            isSendLabel(send.text) ? send.text : "", "chatgpt");
        if (clicked.ok || (!"ACTION_FAILED".equals(clicked.code)
            && !"ELEMENT_NOT_FOUND".equals(clicked.code))) return clicked;

        // A timeout/security/cancellation is not a definite failure: never tap again.
        // Reinspect instead of tapping the stale location after a layout change.
        if (Thread.currentThread().isInterrupted()) return clicked;
        ActionOutcome fresh = driver.inspectScreen("chatgpt");
        if (!fresh.ok || !inspected.targetPackage.equals(fresh.targetPackage)
            || UiCheckHelper.containsLoginOrCaptcha(fresh.elements)
            || !UiCheckHelper.detectBlockingErrorText(fresh.elements).isEmpty()) return clicked;
        if (UiCheckHelper.isGenerationStillInProgress(fresh.elements)) {
            return ActionOutcome.success("Generation appeared after Send; no second tap.", fresh.targetPackage);
        }
        UiElementInfo current = findSend(fresh.elements);
        if (!hasBounds(current) || Thread.currentThread().isInterrupted()) return clicked;
        return driver.tapAt((current.left + current.right) / 2.0f,
            (current.top + current.bottom) / 2.0f, "chatgpt");
    }
}
