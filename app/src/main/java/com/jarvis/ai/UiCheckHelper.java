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

    /** Detects transient connectivity/server errors eligible for bounded automatic retry. */
    public static String detectTransientNetworkError(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return "";
        }
        for (UiElementInfo el : elements) {
            if (el == null) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("network error")
                || combined.contains("connection lost")
                || combined.contains("no internet")
                || combined.contains("offline")
                || combined.contains("timed out")
                || combined.contains("temporarily unavailable")) {
                return !el.text.isEmpty() ? el.text : el.contentDesc;
            }
        }
        return "";
    }

    /**
     * Hard safety guard: Google Flow's duration controls (4s, 6s, 8s, duration, clip length)
     * MUST NEVER be targeted, clicked, changed, or confused with automation controls.
     */
    public static boolean isDurationSelectorElement(UiElementInfo el) {
        if (el == null) {
            return false;
        }
        String text = el.text == null ? "" : el.text.trim().toLowerCase(Locale.ROOT);
        String desc = el.contentDesc == null ? "" : el.contentDesc.trim().toLowerCase(Locale.ROOT);
        String hint = el.hintText == null ? "" : el.hintText.trim().toLowerCase(Locale.ROOT);
        String viewId = el.viewId == null ? "" : el.viewId.trim().toLowerCase(Locale.ROOT);
        if (viewId.contains("duration")
            || viewId.contains("clip_length")
            || viewId.contains("video_length")
            || viewId.contains("seconds_selector")
            || viewId.contains("time_chip")) {
            return true;
        }
        return isDurationToken(text) || isDurationToken(desc) || isDurationToken(hint);
    }

    private static boolean isDurationToken(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        String norm = value.replaceAll("\\s+", " ").trim();
        if (norm.equals("4") || norm.equals("6") || norm.equals("8")
            || norm.equals("4s") || norm.equals("6s") || norm.equals("8s")
            || norm.equals("4 sec") || norm.equals("6 sec") || norm.equals("8 sec")
            || norm.equals("4 secs") || norm.equals("6 secs") || norm.equals("8 secs")
            || norm.equals("4 second") || norm.equals("6 second") || norm.equals("8 second")
            || norm.equals("4 seconds") || norm.equals("6 seconds") || norm.equals("8 seconds")) {
            return true;
        }
        return norm.contains("duration") && !norm.contains("prompt") && norm.length() <= 40;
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
        String expected = stripKnownImageExtension(sceneImageName.trim().toLowerCase(Locale.ROOT));
        if (expected.isEmpty()) return null;
        UiElementInfo best = null;
        int bestScore = Integer.MIN_VALUE;
        boolean duplicatedDistinctCard = false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) continue;
            String viewId = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String hint = el.hintText == null ? "" : el.hintText.toLowerCase(Locale.ROOT);

            boolean matchText = matchesSceneStem(text, expected);
            boolean matchDesc = matchesSceneStem(desc, expected);
            boolean matchHint = matchesSceneStem(hint, expected);
            boolean matchViewId = viewId.contains(expected);
            if (!(matchText || matchDesc || matchHint || matchViewId)) continue;

            int score = 0;
            if (matchText) score += 8;
            if (matchDesc) score += 8;
            if (matchHint) score += 6;
            if (matchViewId) score += 4;
            if (el.clickable) score += 2;
            if (el.className != null
                && el.className.toLowerCase(Locale.ROOT).contains("imageview")) score += 1;

            if (best == null) {
                best = el;
                bestScore = score;
            } else if (!boundsOverlapOrUnbounded(best, el)) {
                // Two physically distinct picker cards match this scene filename (e.g. duplicate files).
                // Never guess between duplicate candidates.
                duplicatedDistinctCard = true;
            } else if (score > bestScore) {
                best = el;
                bestScore = score;
            } else if (score == bestScore) {
                duplicatedDistinctCard = true;
            }
        }
        return duplicatedDistinctCard ? null : best;
    }

    private static boolean matchesSceneStem(String rawValue, String expectedStem) {
        if (rawValue == null || rawValue.isEmpty() || expectedStem.isEmpty()) {
            return false;
        }
        String clean = rawValue.trim().toLowerCase(Locale.ROOT);
        int idx = clean.indexOf(expectedStem);
        if (idx < 0) return false;
        // Ensure stem boundary: next char after stem must be end-of-string, '.', whitespace, or '/' —
        // NOT a digit or copy suffix like " (1)" or "_00010".
        int afterIdx = idx + expectedStem.length();
        if (afterIdx >= clean.length()) {
            return true;
        }
        String rest = clean.substring(afterIdx);
        if (rest.startsWith(".png") || rest.startsWith(".jpg")
            || rest.startsWith(".jpeg") || rest.startsWith(".webp")) {
            int extEnd = rest.indexOf('.');
            String afterExt = rest.substring(extEnd);
            return afterExt.equals(".png") || afterExt.equals(".jpg")
                || afterExt.equals(".jpeg") || afterExt.equals(".webp")
                || afterExt.startsWith(".png ") || afterExt.startsWith(".jpg ")
                || afterExt.startsWith(".jpeg ") || afterExt.startsWith(".webp ");
        }
        char next = rest.charAt(0);
        return !Character.isDigit(next) && next != '(' && next != '_';
    }

    private static String stripKnownImageExtension(String name) {
        if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".webp")) {
            return name.substring(0, name.lastIndexOf('.'));
        }
        if (name.endsWith(".jpeg")) {
            return name.substring(0, name.length() - 5);
        }
        return name;
    }

    private static boolean boundsOverlapOrUnbounded(UiElementInfo a, UiElementInfo b) {
        boolean aEmpty = a.right <= a.left || a.bottom <= a.top;
        boolean bEmpty = b.right <= b.left || b.bottom <= b.top;
        if (aEmpty || bEmpty) {
            return false;
        }
        return a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
    }

    /** Finds one unique enabled action by exact visible label; ambiguity or duration selector fails closed. */
    public static UiElementInfo findExactAction(List<UiElementInfo> elements, String label) {
        if (elements == null || elements.isEmpty() || label == null || label.trim().isEmpty()) return null;
        String expected = label.trim().toLowerCase(Locale.ROOT);
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || isDurationSelectorElement(el)) continue;
            if (!expected.equals(el.contentDesc.trim().toLowerCase(Locale.ROOT))
                && !expected.equals(el.text.trim().toLowerCase(Locale.ROOT))) continue;
            if (match != null) return null;
            match = el;
        }
        return match;
    }

    /**
     * Resolves an action strictly following View ID -> contentDescription -> exact text priority,
     * allowing non-clickable child labels when a single unambiguous candidate exists (clickable parent
     * is clicked by JarvisAccessibilityService). Always skips duration selectors.
     */
    public static UiElementInfo findActionWithPriority(
        List<UiElementInfo> elements,
        String label,
        String... viewIdFragments
    ) {
        if (elements == null || elements.isEmpty()) return null;

        // 1. View ID fragments
        if (viewIdFragments != null) {
            for (String frag : viewIdFragments) {
                if (frag == null || frag.trim().isEmpty()) continue;
                String f = frag.trim().toLowerCase(Locale.ROOT);
                UiElementInfo clickableMatch = null;
                boolean clickableAmbiguous = false;
                UiElementInfo anyMatch = null;
                boolean anyAmbiguous = false;
                for (UiElementInfo el : elements) {
                    if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
                    String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
                    if (!vid.contains(f)) continue;
                    if (el.clickable) {
                        if (clickableMatch == null) clickableMatch = el;
                        else clickableAmbiguous = true;
                    }
                    if (anyMatch == null) anyMatch = el;
                    else if (!boundsOverlapOrUnbounded(anyMatch, el)) anyAmbiguous = true;
                }
                if (clickableMatch != null && !clickableAmbiguous) return clickableMatch;
                if (clickableMatch == null && anyMatch != null && !anyAmbiguous) return anyMatch;
            }
        }

        if (label == null || label.trim().isEmpty()) return null;
        String expected = label.trim().toLowerCase(Locale.ROOT);

        // 2. contentDescription
        UiElementInfo descResult = findUniqueByExactField(elements, expected, true);
        if (descResult != null) return descResult;

        // 3. exact text
        return findUniqueByExactField(elements, expected, false);
    }

    private static UiElementInfo findUniqueByExactField(
        List<UiElementInfo> elements,
        String expectedLower,
        boolean matchContentDesc
    ) {
        UiElementInfo clickableMatch = null;
        boolean clickableAmbiguous = false;
        UiElementInfo parentChildMatch = null;
        boolean parentChildAmbiguous = false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String val = matchContentDesc
                ? (el.contentDesc == null ? "" : el.contentDesc.trim().toLowerCase(Locale.ROOT))
                : (el.text == null ? "" : el.text.trim().toLowerCase(Locale.ROOT));
            if (!expectedLower.equals(val)) continue;
            if (el.clickable) {
                if (clickableMatch == null) clickableMatch = el;
                else clickableAmbiguous = true;
            }
            if (parentChildMatch == null) {
                parentChildMatch = el;
            } else if (!boundsOverlapOrUnbounded(parentChildMatch, el)) {
                parentChildAmbiguous = true;
            }
        }
        if (clickableMatch != null && !clickableAmbiguous) return clickableMatch;
        if (clickableMatch == null && !clickableAmbiguous && parentChildMatch != null && !parentChildAmbiguous) {
            return parentChildMatch;
        }
        return null;
    }

    /** Finds Flow's media attachment trigger on the Video composer (supports clickable parent). */
    public static UiElementInfo findFlowMediaTriggerAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "add_media", "add_image", "attach_media", "media_button", "frames_button"
        );
        if (byId != null) return byId;
        String[] candidates = {"Add media", "Images", "Add image", "Frame", "Reference image", "Attach"};
        for (String label : candidates) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        return null;
    }

    /** Finds Flow's Images / Upload media-source control (prefers Images, then Upload). */
    public static UiElementInfo findFlowMediaSourceAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo images = findActionWithPriority(
            elements, "Images", "media_source_images", "source_images"
        );
        if (images != null) return images;
        UiElementInfo upload = findActionWithPriority(
            elements, "Upload", "upload_media", "upload_image"
        );
        if (upload != null) return upload;
        return findActionWithPriority(elements, "Photos", "gallery_button");
    }

    /** Verifies whether Google Flow's composer shows an attached/selected media indicator. */
    public static boolean hasFlowAttachedMediaIndicator(
        List<UiElementInfo> elements,
        UiElementInfo composer
    ) {
        if (elements == null || elements.isEmpty()) return false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) continue;
            String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String combined = vid + " " + desc + " " + text;
            if (vid.contains("attached_media")
                || vid.contains("media_preview")
                || vid.contains("selected_image")
                || vid.contains("remove_media")
                || desc.contains("remove image")
                || desc.contains("remove media")
                || desc.contains("attached image")
                || desc.contains("selected image")
                || desc.contains("jarvis_flow_scene")
                || text.contains("jarvis_flow_scene")) {
                return true;
            }
            if (composer != null && el.className != null
                && el.className.toLowerCase(Locale.ROOT).contains("imageview")
                && !el.clickable
                && (combined.contains("preview") || combined.contains("thumbnail")
                    || combined.contains("frame") || combined.contains("reference"))) {
                return true;
            }
        }
        return false;
    }

    /** Finds a unique overflow/menu control using accessibility labels or resource IDs. */
    public static UiElementInfo findMoreOptionsAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) continue;
            if (!el.clickable && el.viewId.isEmpty() && el.contentDesc.isEmpty()) continue;
            String identity = (el.contentDesc + " " + el.text + " " + el.viewId)
                .toLowerCase(Locale.ROOT);
            boolean menuAction = identity.contains("more_options")
                || identity.contains("more options")
                || identity.contains("overflow")
                || identity.contains("menu_more")
                || identity.matches(".*\\bmore\\b.*");
            if (!menuAction) continue;
            if (match != null && !boundsOverlapOrUnbounded(match, el)) return null;
            if (match == null || el.clickable) match = el;
        }
        return match;
    }

    /** Selects only one clearly labelled video thumbnail/card; no coordinate guessing. */
    public static UiElementInfo findUniqueVideoTile(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || isDurationSelectorElement(el)) continue;
            String cls = el.className.toLowerCase(Locale.ROOT);
            String vid = el.viewId == null ? "" : el.viewId.trim().toLowerCase(Locale.ROOT);
            String txt = el.text == null ? "" : el.text.trim().toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.trim().toLowerCase(Locale.ROOT);
            if ("videos".equals(txt) || "videos".equals(desc)
                || vid.contains("videos_tab") || vid.contains("tab_videos")) {
                continue;
            }
            String identity = (txt + " " + desc + " " + vid).trim();
            boolean genericView = cls.equals("view") || cls.endsWith(".view");
            boolean cardLike = cls.contains("imageview") || cls.contains("card")
                || cls.contains("viewgroup") || cls.contains("framelayout")
                || cls.contains("linearlayout") || cls.contains("relativelayout")
                || cls.contains("constraintlayout") || genericView;
            boolean videoLabel = identity.contains("video") || identity.contains("play");
            boolean explicitVideoItem = identity.contains("video")
                && (identity.contains("item") || identity.contains("clip") || identity.contains("result"));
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
            if (el == null || !el.editable || !el.enabled || isDurationSelectorElement(el)) {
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

    /** Match ChatGPT's real Send action, including an accessibility label on its child. */
    public static UiElementInfo findChatGptSendButton(List<UiElementInfo> elements) {
        if (elements == null) return null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || !isExplicitChatGptSendButton(el)) continue;
            // A Compose icon can expose the label on a non-clickable child;
            // the verified accessibility click can climb to its clickable parent.
            if (el.clickable || el.className.toLowerCase(Locale.ROOT).contains("button")
                || !el.contentDesc.trim().isEmpty() || isChatGptSendId(el.viewId)) return el;
        }
        return null;
    }

    public static boolean isExplicitChatGptSendButton(UiElementInfo el) {
        if (el == null || !el.enabled || el.editable) return false;
        String desc = el.contentDesc.trim().toLowerCase(Locale.ROOT);
        String text = el.text.trim().toLowerCase(Locale.ROOT);
        if (desc.contains("stop") || desc.contains("voice") || desc.contains("microphone")
            || desc.contains("record") || desc.contains("dictat")) return false;
        return isChatGptSendLabel(desc) || isChatGptSendLabel(text) || isChatGptSendId(el.viewId);
    }

    private static boolean isChatGptSendId(String value) {
        String id = value.trim().toLowerCase(Locale.ROOT);
        if (id.contains("/")) id = id.substring(id.lastIndexOf('/') + 1);
        return id.equals("send") || id.equals("send_button") || id.equals("send_btn")
            || id.equals("btn_send") || id.equals("send_message") || id.equals("send_message_button")
            || id.equals("sendmessagebutton") || id.equals("sendbutton");
    }

    private static boolean isChatGptSendLabel(String value) {
        String label = value.trim().toLowerCase(Locale.ROOT).replaceAll("[.!:]+$", "").trim();
        return label.equals("send") || label.equals("send prompt") || label.equals("send message")
            || label.equals("send button") || label.equals("send message button")
            || label.equals("submit prompt") || label.equals("send your message")
            || label.equals("भेजें") || label.equals("संदेश भेजें");
    }

    /**
     * ChatGPT Android sometimes exposes its blue upward arrow as an unlabeled Compose node.
     * Use only a unique small, enabled clickable control at the far-right edge of the verified
     * composer, within its bottom action row. Never guess a fixed screen coordinate.
     */
    public static UiElementInfo findChatGptSendButtonForComposer(List<UiElementInfo> elements, UiElementInfo composer) {
        UiElementInfo labeled = findChatGptSendButton(elements);
        if (labeled != null) {
            // Exact accessibility labels remain usable on older builds without bounds.
            if (composer == null || composer.right <= composer.left || composer.bottom <= composer.top
                || labeled.right <= labeled.left || labeled.bottom <= labeled.top) return labeled;
            float w = labeled.right - labeled.left, h = labeled.bottom - labeled.top;
            float cx = (labeled.left + labeled.right) / 2.0f, cy = (labeled.top + labeled.bottom) / 2.0f;
            if (cx >= composer.right - Math.max(w * 2, (composer.right - composer.left) * 0.22f)
                && cy >= composer.bottom - Math.max(h * 2, 40)
                && cy <= composer.bottom + Math.max(h * 3, 100)) return labeled;
            // A stale Send label in another message is not proof of the composer button.
        }
        if (elements == null || composer == null || !composer.editable || !composer.enabled
            || composer.right <= composer.left || composer.bottom <= composer.top) return null;

        int maxRight = composer.right;
        for (UiElementInfo el : elements) {
            if (el != null) maxRight = Math.max(maxRight, el.right);
        }
        float screenWidth = maxRight;
        if (screenWidth <= 0 || composer.right - composer.left < screenWidth * 0.45f
            || composer.right < screenWidth * 0.70f) return null;

        UiElementInfo match = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.editable
                || el.right <= el.left || el.bottom <= el.top) continue;
            // Labeled voice, attach, expand, stop, and any unrelated controls are excluded.
            if (!el.contentDesc.trim().isEmpty() || !el.text.trim().isEmpty()
                || !el.hintText.trim().isEmpty()) continue;
            String id = el.viewId.toLowerCase(Locale.ROOT);
            if (id.contains("mic") || id.contains("voice") || id.contains("record") || id.contains("stop")
                || id.contains("attach") || id.contains("expand") || id.contains("menu")
                || id.contains("camera") || id.contains("dictat") || id.contains("model")) continue;
            String cls = el.className.toLowerCase(Locale.ROOT);
            if (!(cls.contains("button") || cls.contains("imageview") || cls.endsWith(".view"))) continue;

            float w = el.right - el.left, ht = el.bottom - el.top;
            if (w < screenWidth * 0.025f || ht < screenWidth * 0.025f
                || w > screenWidth * 0.17f || ht > screenWidth * 0.17f
                || w / ht < 0.65f || w / ht > 1.55f) continue;
            float cx = (el.left + el.right) / 2.0f, cy = (el.top + el.bottom) / 2.0f;
            if (cx < screenWidth * 0.84f || cx < composer.right - w * 1.3f
                || cx > composer.right + w * 1.4f
                || cy < composer.bottom - ht * 1.4f || cy > composer.bottom + ht * 2.0f) continue;
            if (match == null) {
                match = el;
            } else {
                // Distinct candidates in the same region are ambiguous; overlapping duplicate
                // accessibility wrappers for the same control can be safely coalesced.
                float oldX = (match.left + match.right) / 2.0f;
                float oldY = (match.top + match.bottom) / 2.0f;
                if (Math.abs(cx - oldX) > w * 0.30f || Math.abs(cy - oldY) > ht * 0.30f) return null;
                if (w * ht < (match.right - match.left) * (match.bottom - match.top)) match = el;
            }
        }
        return match;
    }

    public static UiElementInfo findEnabledSendButton(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        UiElementInfo fallbackCreateBtn = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) {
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
