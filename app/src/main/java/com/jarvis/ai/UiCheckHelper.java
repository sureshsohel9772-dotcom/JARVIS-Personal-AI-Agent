package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import java.util.Locale;

/**
 * Pure Java UI element inspection helpers for detecting login/CAPTCHA prompts,
 * error banners, streaming indicators, editable prompt boxes, and enabled action buttons.
 */
public final class UiCheckHelper {

    private UiCheckHelper() {
    }

    public static boolean containsLoginOrCaptcha(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("captcha")
                || combined.contains("verify you are human")
                || combined.contains("human verification")
                || combined.contains("cloudflare")
                || combined.contains("sign in")
                || combined.contains("log in")
                || combined.contains("two-factor")
                || combined.contains("2-step verification")) {
                return true;
            }
        }
        return false;
    }

    public static String detectBlockingErrorText(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return "";
        }
        for (UiElementInfo el : elements) {
            if (el == null) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("something went wrong")
                || combined.contains("network error")
                || combined.contains("too many requests")
                || combined.contains("usage cap")
                || combined.contains("unable to load")
                || combined.contains("generation failed")
                || combined.contains("rate limit")) {
                return !el.text.isEmpty() ? el.text : el.contentDesc;
            }
        }
        return "";
    }

    public static boolean isGenerationStillInProgress(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null || el.editable) {
                continue;
            }
            String viewIdLower = el.viewId.trim().toLowerCase(Locale.ROOT);
            String descLower = el.contentDesc.trim().toLowerCase(Locale.ROOT);
            String textLower = el.text.trim().toLowerCase(Locale.ROOT);

            if (el.enabled && (viewIdLower.contains("stop_btn")
                || viewIdLower.contains("stop_button")
                || viewIdLower.endsWith(":id/stop"))) {
                return true;
            }
            if ("stop".equals(descLower)
                || descLower.startsWith("stop generating")
                || descLower.startsWith("stop streaming")
                || "stop response".equals(descLower)) {
                return true;
            }
            if ((el.clickable || textLower.length() <= 24)
                && ("stop".equals(textLower)
                    || "stop generating".equals(textLower)
                    || "stop streaming".equals(textLower)
                    || "stop response".equals(textLower))) {
                return true;
            }
            if (ChatGptResponseExtractor.isPendingPlaceholder(el.text)
                || ChatGptResponseExtractor.isPendingPlaceholder(el.contentDesc)) {
                return true;
            }
            String combined = combinedLower(el);
            if (combined.length() <= 120
                && (combined.contains("stop generating")
                    || combined.contains("stop streaming")
                    || combined.contains("generating...")
                    || combined.contains("creating image")
                    || combined.contains("generating video"))) {
                return true;
            }
        }
        return false;
    }

    public static UiElementInfo findScrollToBottomButton(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("scroll to bottom") || combined.contains("scroll_to_bottom")) {
                return el;
            }
        }
        return null;
    }

    public static boolean hasAnyScrollableContainer(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el != null && el.enabled && el.scrollable) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasAnyScrollForwardContainer(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el != null && el.enabled && el.scrollable && el.canScrollForward) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasAssistantBottomActionBar(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null || el.editable || !el.enabled) {
                continue;
            }
            String desc = el.contentDesc.trim().toLowerCase(Locale.ROOT);
            String text = el.text.trim().toLowerCase(Locale.ROOT);
            String label = !desc.isEmpty() ? desc : text;
            if (label.equals("copy")
                || label.equals("copy message")
                || label.equals("copy response")
                || label.equals("read aloud")
                || label.equals("good response")
                || label.equals("bad response")
                || label.equals("regenerate")
                || label.equals("regenerate response")
                || label.equals("switch response")
                || label.contains("more actions")) {
                return true;
            }
        }
        return false;
    }

    public static UiElementInfo findPromptInputField(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        UiElementInfo firstEditable = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.editable || !el.enabled) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("search")) {
                continue;
            }
            if (combined.contains("message")
                || combined.contains("ask")
                || combined.contains("prompt")
                || combined.contains("describe")
                || combined.contains("imagine")
                || combined.contains("chat")) {
                return el;
            }
            if (firstEditable == null) {
                firstEditable = el;
            }
        }
        return firstEditable;
    }

    public static UiElementInfo findEnabledSendButton(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        UiElementInfo fallbackCreateBtn = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("stop")
                || combined.contains("voice")
                || combined.contains("mic")
                || combined.contains("record")
                || combined.contains("attach")
                || combined.contains("camera")) {
                continue;
            }
            boolean hasButtonIdentity = el.clickable || !el.viewId.isEmpty() || !el.contentDesc.isEmpty();
            if (!hasButtonIdentity) {
                continue;
            }
            if (combined.contains("send")
                || combined.contains("submit")
                || el.viewId.toLowerCase(Locale.ROOT).contains("send")) {
                return el;
            }
            if (fallbackCreateBtn == null
                && (combined.contains("generate") || combined.contains("create"))) {
                fallbackCreateBtn = el;
            }
        }
        return fallbackCreateBtn;
    }

    public static String selectorDescription(UiElementInfo el) {
        if (el == null) {
            return "";
        }
        if (!el.contentDesc.isEmpty()) {
            return el.contentDesc;
        }
        if (!el.text.isEmpty()) {
            return el.text;
        }
        if (!el.hintText.isEmpty()) {
            return el.hintText;
        }
        return el.viewId;
    }

    public static String resolveInputSelectorText(UiElementInfo el) {
        if (el == null) {
            return JarvisAccessibilityService.SELECTOR_PRIMARY_EDITABLE;
        }
        if (!el.text.trim().isEmpty()) {
            return el.text;
        }
        if (!el.hintText.trim().isEmpty()) {
            return el.hintText;
        }
        if (el.viewId.trim().isEmpty() && el.contentDesc.trim().isEmpty()) {
            return JarvisAccessibilityService.SELECTOR_PRIMARY_EDITABLE;
        }
        return "";
    }

    private static String combinedLower(UiElementInfo el) {
        return (el.text + " " + el.hintText + " " + el.contentDesc + " " + el.viewId)
            .toLowerCase(Locale.ROOT);
    }
}
