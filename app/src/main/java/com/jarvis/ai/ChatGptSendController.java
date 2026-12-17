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
                // The EditText is the text viewport, not the composer card. In the
                // expanded Android composer the Send row is outside that viewport;
                // its distance and width are not proportional to the EditText.
                // Reject historical controls above the editor, not the genuine
                // explicitly labelled Send action below it.
                if (el.bottom < composer.top - height) continue;
            }
            if (result != null) {
                // Ancestor/child nodes can expose the same button. Never choose between
                // distinct labelled controls, even if both claim to be Send.
                if (!sameControl(result, el)) return null;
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
            || s.equals("send button") || s.equals("send message button")
            || s.equals("send prompt button") || s.equals("submit message") || s.equals("भेजें")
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

    private static boolean sameControl(UiElementInfo a, UiElementInfo b) {
        if (sameBounds(a, b)) return true;
        if (!hasBounds(a) || !hasBounds(b)) return false;
        // Compose may expose a labelled icon plus its clickable parent, with
        // slightly different bounds. They must substantially overlap.
        long overlap = (long) Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left))
            * Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
        long smaller = Math.min((long)(a.right - a.left) * (a.bottom - a.top),
            (long)(b.right - b.left) * (b.bottom - b.top));
        return smaller > 0 && overlap * 5 >= smaller * 4;
    }

    // A repeated label in chat history makes global selector clicking unsafe.
    static boolean hasOtherSendControl(List<UiElementInfo> elements, UiElementInfo send) {
        for (UiElementInfo el : elements) {
            if (el == null || el == send || !el.enabled || el.editable) continue;
            if ((isSendLabel(el.contentDesc) || isSendLabel(el.text) || isSendId(el.viewId))
                && !sameControl(send, el)) return true;
        }
        return false;
    }

    static ActionOutcome clickWithFallback(AutomationDriver driver, ActionOutcome inspected,
                                            UiElementInfo send) {
        if (Thread.currentThread().isInterrupted()) {
            return ActionOutcome.error("TASK_INTERRUPTED", "Send cancelled.", inspected.targetPackage);
        }
        // Compose often exposes generic resource IDs on multiple nodes. Prefer the
        // precise accessibility label; fall back to the ID only when no label exists.
        if (send == null) {
            return ActionOutcome.error("SEND_BUTTON_NOT_CONFIRMED", "No verified Send action.", inspected.targetPackage);
        }
        // If the same label exists elsewhere, use only fresh bounds of the
        // composer-associated action; do not click the first matching label.
        if (hasOtherSendControl(inspected.elements, send)) {
            ActionOutcome fresh = driver.inspectScreen("chatgpt");
            if (!fresh.ok || !inspected.targetPackage.equals(fresh.targetPackage)
                || UiCheckHelper.containsLoginOrCaptcha(fresh.elements)
                || !UiCheckHelper.detectBlockingErrorText(fresh.elements).isEmpty()
                || UiCheckHelper.isGenerationStillInProgress(fresh.elements)) {
                return ActionOutcome.error("SEND_BUTTON_NOT_CONFIRMED", "Send screen changed.", inspected.targetPackage);
            }
            UiElementInfo current = findSend(fresh.elements);
            if (!hasBounds(current) || Thread.currentThread().isInterrupted()) {
                return ActionOutcome.error("SEND_BUTTON_NOT_CONFIRMED", "Fresh Send bounds unavailable.", inspected.targetPackage);
            }
            return driver.tapAt((current.left + current.right) / 2.0f,
                (current.top + current.bottom) / 2.0f, "chatgpt");
        }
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
