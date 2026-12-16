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
                    || combined.contains("generating image")
                    || combined.contains("creating image")
                    || combined.contains("creating your image")
                    || combined.contains("imagining")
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

    public static boolean isWrongForegroundForMetaAi(String targetPackage) {
        if (targetPackage == null || targetPackage.trim().isEmpty()) {
            return true;
        }
        String pkg = targetPackage.trim().toLowerCase(Locale.ROOT);
        return JarvisAccessibilityService.PKG_CHATGPT.equals(pkg)
            || pkg.startsWith("com.jarvis.ai")
            || "com.android.settings".equals(pkg)
            || "com.android.systemui".equals(pkg);
    }

    public static boolean isChromeUrlOrWrongPageForMetaAi(
        String targetPackage,
        List<UiElementInfo> elements
    ) {
        if (isWrongForegroundForMetaAi(targetPackage)) {
            return true;
        }
        if (!JarvisAccessibilityService.PKG_CHROME.equals(targetPackage)) {
            return false;
        }
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        boolean sawMetaSignal = false;
        boolean sawForeignChromeUrl = false;
        boolean sawForeignPageBrand = false;
        for (UiElementInfo el : elements) {
            if (el == null) {
                continue;
            }
            String combined = combinedLower(el);
            if (isBrowserAddressBar(el)) {
                String urlText = (el.text + " " + el.contentDesc).toLowerCase(Locale.ROOT);
                if (urlText.contains("meta.ai") || urlText.contains("imagine.meta")) {
                    sawMetaSignal = true;
                } else if (urlText.contains("chatgpt.com")
                    || urlText.contains("openai.com")
                    || urlText.contains("labs.google")
                    || urlText.contains("google.com")
                    || urlText.contains("youtube.com")) {
                    sawForeignChromeUrl = true;
                }
                continue;
            }
            if (combined.contains("meta.ai")
                || combined.contains("meta ai")
                || combined.contains("ask meta ai")
                || combined.contains("imagine with meta")) {
                sawMetaSignal = true;
            }
            if (combined.contains("message chatgpt")
                || combined.contains("upgrade to chatgpt")
                || combined.contains("labs.google")
                || combined.contains("google flow")) {
                sawForeignPageBrand = true;
            }
        }
        if (sawForeignChromeUrl || (sawForeignPageBrand && !sawMetaSignal)) {
            return true;
        }
        return false;
    }

    public static boolean isVerifiedMetaAiScreen(
        String targetPackage,
        List<UiElementInfo> elements
    ) {
        if (isWrongForegroundForMetaAi(targetPackage)) {
            return false;
        }
        if (!JarvisAccessibilityService.PKG_CHROME.equals(targetPackage)) {
            return true;
        }
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        boolean sawMetaSignal = false;
        boolean sawForeignUrl = false;
        boolean sawForeignPage = false;
        boolean sawNewTabSearch = false;
        for (UiElementInfo el : elements) {
            if (el == null) {
                continue;
            }
            String combined = combinedLower(el);
            if (isBrowserAddressBar(el)) {
                String urlText = (el.text + " " + el.contentDesc).toLowerCase(Locale.ROOT);
                if (urlText.contains("meta.ai") || urlText.contains("imagine.meta")) {
                    sawMetaSignal = true;
                } else if (urlText.contains("chatgpt.com")
                    || urlText.contains("openai.com")
                    || urlText.contains("labs.google")
                    || urlText.contains("google.com")
                    || urlText.contains("youtube.com")) {
                    sawForeignUrl = true;
                } else if (urlText.contains("search or type") || urlText.contains("वेब पता")) {
                    sawNewTabSearch = true;
                }
                continue;
            }
            if (combined.contains("meta.ai")
                || combined.contains("meta ai")
                || combined.contains("ask meta ai")
                || combined.contains("imagine with meta")
                || combined.contains("stella")) {
                sawMetaSignal = true;
            }
            if (combined.contains("message chatgpt")
                || combined.contains("upgrade to chatgpt")
                || combined.contains("labs.google")
                || combined.contains("google flow")) {
                sawForeignPage = true;
            }
        }
        if (sawForeignUrl || (sawForeignPage && !sawMetaSignal)) {
            return false;
        }
        return sawMetaSignal && !sawNewTabSearch;
    }

    public static boolean isBrowserAddressBar(UiElementInfo el) {
        if (el == null) {
            return false;
        }
        String viewIdLower = el.viewId.toLowerCase(Locale.ROOT);
        String hintAndDesc = (el.hintText + " " + el.contentDesc + " " + el.text).toLowerCase(Locale.ROOT);
        return viewIdLower.contains("url_bar")
            || viewIdLower.contains("location_bar")
            || viewIdLower.contains("omnibox")
            || viewIdLower.contains("toolbar_url")
            || viewIdLower.contains("address_bar")
            || viewIdLower.contains("search_box_text")
            || hintAndDesc.contains("search or type")
            || hintAndDesc.contains("type web address")
            || hintAndDesc.contains("वेब पता")
            || hintAndDesc.contains("यूआरएल");
    }

    /** Finds the exact JARVIS scene image in Android's picker.
     *
     * Photo-picker trees often put the filename on a non-clickable ImageView or
     * text child while the clickable target is its parent. The accessibility
     * service safely walks from the matched node to its clickable parent, so
     * requiring the filename node itself to be clickable rejects valid entries.
     */
    public static UiElementInfo findExactSceneImage(
        List<UiElementInfo> elements,
        String sceneImageName
    ) {
        if (elements == null || elements.isEmpty() || sceneImageName == null
            || sceneImageName.trim().isEmpty()) return null;
        String expected = sceneImageName.trim().toLowerCase(Locale.ROOT);
        UiElementInfo best = null;
        int bestScore = Integer.MIN_VALUE;
        boolean tied = false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled) continue;
            String viewId = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String hint = el.hintText == null ? "" : el.hintText.toLowerCase(Locale.ROOT);
            if (!(viewId.contains(expected) || text.contains(expected)
                || desc.contains(expected) || hint.contains(expected))) continue;

            // Prefer an explicit filename label over a resource-ID-only match.
            // A clickable match wins when the same filename is exposed twice.
            int score = 0;
            if (text.contains(expected)) score += 8;
            if (desc.contains(expected)) score += 8;
            if (hint.contains(expected)) score += 6;
            if (viewId.contains(expected)) score += 4;
            if (el.clickable) score += 2;
            if (el.className != null
                && el.className.toLowerCase(Locale.ROOT).contains("imageview")) score += 1;

            if (score > bestScore) {
                best = el;
                bestScore = score;
                tied = false;
            } else if (score == bestScore) {
                tied = true;
            }
        }
        // Never select an arbitrary item when two equally strong matches exist.
        return tied ? null : best;
    }

    /** Finds one unique enabled action by exact visible label; ambiguity fails closed. */
    public static UiElementInfo findExactAction(List<UiElementInfo> elements, String label) {
        if (elements == null || elements.isEmpty() || label == null || label.trim().isEmpty()) return null;
        String expected = label.trim().toLowerCase(Locale.ROOT);
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable) continue;
            if (!expected.equals(el.contentDesc.trim().toLowerCase(Locale.ROOT))
                && !expected.equals(el.text.trim().toLowerCase(Locale.ROOT))) continue;
            if (match != null) return null;
            match = el;
        }
        return match;
    }

    /** Finds a unique overflow/menu control using accessibility labels or resource IDs. */
    public static UiElementInfo findMoreOptionsAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable) continue;
            String identity = (el.contentDesc + " " + el.text + " " + el.viewId)
                .toLowerCase(Locale.ROOT);
            boolean menuAction = identity.contains("more_options")
                || identity.contains("more options")
                || identity.contains("overflow")
                || identity.contains("menu_more")
                || identity.matches(".*\\bmore\\b.*");
            if (!menuAction) continue;
            if (match != null) return null;
            match = el;
        }
        return match;
    }

    /** Selects only one clearly labelled video thumbnail/card; no coordinate guessing. */
    public static UiElementInfo findUniqueVideoTile(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable) continue;
            String cls = el.className.toLowerCase(Locale.ROOT);
            String identity = (el.text + " " + el.contentDesc + " " + el.viewId).toLowerCase(Locale.ROOT);
            // Flow's project gallery exposes media cards as plain clickable
            // android.view.View nodes (not always Card/ViewGroup/ImageView).
            // Accept a generic View only when its accessibility identity explicitly
            // says it is a video item/clip; this excludes the adjacent image card.
            boolean genericView = cls.equals("view") || cls.endsWith(".view");
            boolean cardLike = cls.contains("imageview") || cls.contains("card")
                || cls.contains("viewgroup") || genericView;
            boolean videoLabel = identity.contains("video") || identity.contains("play");
            boolean explicitVideoItem = identity.contains("video")
                && (identity.contains("item") || identity.contains("clip"));
            if (!cardLike || !videoLabel || (genericView && !explicitVideoItem)) continue;
            if (match != null) return null;
            match = el;
        }
        return match;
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
            if (isBrowserAddressBar(el)) {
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

    /**
     * Finds Meta AI's composer Send/Generate control. Some Meta AI builds expose the
     * arrow icon as an unlabeled ImageButton/View, so text-only selectors are insufficient.
     * The geometric fallback is deliberately constrained to a small clickable control
     * beside the verified composer; it never taps an arbitrary screen coordinate.
     */
    public static UiElementInfo findEnabledSendButtonForComposer(
        List<UiElementInfo> elements,
        UiElementInfo composer
    ) {
        UiElementInfo labelled = findEnabledSendButton(elements);
        if (labelled != null) {
            return labelled;
        }
        if (elements == null || composer == null
            || composer.right <= composer.left || composer.bottom <= composer.top) {
            return null;
        }

        UiElementInfo best = null;
        double bestScore = Double.MAX_VALUE;
        double composerCenterY = (composer.top + composer.bottom) / 2.0;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.editable
                || el.left < 0 || el.top < 0 || el.right <= el.left || el.bottom <= el.top) {
                continue;
            }
            int width = el.right - el.left;
            int height = el.bottom - el.top;
            if (width < 20 || height < 20 || width > 160 || height > 160) {
                continue;
            }
            String identity = combinedLower(el);
            if (identity.contains("attach") || identity.contains("camera")
                || identity.contains("photo") || identity.contains("image picker")
                || identity.contains("microphone") || identity.contains("mic")
                || identity.contains("voice") || identity.contains("record")
                || identity.contains("close") || identity.contains("cancel")
                || identity.contains("search") || identity.contains("menu")) {
                continue;
            }
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            if (!(cls.contains("button") || cls.contains("imageview") || cls.endsWith(".view"))) {
                continue;
            }

            double centerX = (el.left + el.right) / 2.0;
            double centerY = (el.top + el.bottom) / 2.0;
            // Meta AI's submit icon sits at the lower/right edge of the prompt composer.
            if (centerX < composer.right - 180
                || centerY < composer.top - 45
                || centerY > composer.bottom + 65) {
                continue;
            }
            double score = Math.abs(centerY - composerCenterY)
                + Math.max(0.0, composer.right - centerX) * 0.25;
            if (score < bestScore) {
                best = el;
                bestScore = score;
            }
        }
        return best;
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
