package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.ArrayList;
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
                    || combined.contains("generating video")
                    || combined.contains("generating your video")
                    || combined.contains("creating video")
                    || combined.contains("rendering video")
                    || combined.contains("processing video")
                    || combined.contains("in queue")
                    || combined.contains("queued"))) {
                return true;
            }
            if (!el.clickable && !el.editable && combined.length() <= 40
                && (combined.matches(".*\\b\\d{1,3}%.*")
                    && (combined.contains("generat") || combined.contains("process")
                        || combined.contains("render") || combined.contains("complet")))) {
                return true;
            }
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            if (cls.contains("progressbar") && el.enabled && !isDurationSelectorElement(el)) {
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
            if (el == null || !el.enabled || el.editable) continue;
            String id = el.viewId.toLowerCase(Locale.ROOT);
            String label = (!el.contentDesc.isEmpty() ? el.contentDesc : el.text).trim()
                .toLowerCase(Locale.ROOT);
            if (id.contains("scroll_to_bottom") || id.contains("jump_to_bottom")
                || label.equals("scroll to bottom") || label.equals("jump to bottom")
                || label.equals("go to bottom") || label.equals("scroll down")
                || label.equals("jump to latest message") || label.equals("go to latest message")
                || label.equals("scroll to latest") || label.equals("jump to latest")) {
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

    public static boolean isWhatsAppPackage(String targetPackage) {
        if (targetPackage == null || targetPackage.trim().isEmpty()) {
            return false;
        }
        String pkg = targetPackage.trim().toLowerCase(Locale.ROOT);
        return "com.whatsapp".equals(pkg)
            || "com.whatsapp.w4b".equals(pkg)
            || pkg.startsWith("com.whatsapp.")
            || pkg.endsWith(".whatsapp");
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
        if (isWhatsAppPackage(targetPackage)) {
            if (elements == null || elements.isEmpty()) {
                return false;
            }
            for (UiElementInfo el : elements) {
                if (el == null) {
                    continue;
                }
                String combined = combinedLower(el);
                if (combined.contains("meta ai")
                    || combined.contains("meta.ai")
                    || combined.contains("ask meta ai")
                    || combined.contains("imagine with meta")
                    || combined.contains("message meta ai")
                    || combined.contains("llama")) {
                    return true;
                }
            }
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

    /** Structured result of matching a scene image filename in the Photo Picker or DocumentsUI. */
    public static final class SceneImageMatchResult {
        public final UiElementInfo uniqueMatch;
        public final int rawMatchCount;
        public final int deduplicatedCount;
        public final boolean hasDistinctDuplicates;
        public final List<UiElementInfo> candidates;

        public SceneImageMatchResult(
            UiElementInfo uniqueMatch,
            int rawMatchCount,
            int deduplicatedCount,
            boolean hasDistinctDuplicates,
            List<UiElementInfo> candidates
        ) {
            this.uniqueMatch = uniqueMatch;
            this.rawMatchCount = rawMatchCount;
            this.deduplicatedCount = deduplicatedCount;
            this.hasDistinctDuplicates = hasDistinctDuplicates;
            this.candidates = candidates != null ? candidates : new ArrayList<>();
        }
    }

    /** Deduplicates parent/child/sibling accessibility nodes representing the same visual card/tile. */
    public static List<UiElementInfo> deduplicateThumbnailNodes(List<UiElementInfo> rawNodes) {
        List<UiElementInfo> out = new ArrayList<>();
        if (rawNodes == null || rawNodes.isEmpty()) return out;
        for (UiElementInfo el : rawNodes) {
            if (el == null) continue;
            int mergedIndex = -1;
            for (int i = 0; i < out.size(); i++) {
                if (representsSameCard(out.get(i), el)) {
                    mergedIndex = i;
                    break;
                }
            }
            if (mergedIndex < 0) {
                out.add(el);
            } else {
                UiElementInfo existing = out.get(mergedIndex);
                if (nodePreferenceScore(el) > nodePreferenceScore(existing)) {
                    out.set(mergedIndex, el);
                }
            }
        }
        return out;
    }

    private static int nodePreferenceScore(UiElementInfo el) {
        int s = 0;
        if (el.clickable) s += 8;
        if (!el.text.isEmpty()) s += 4;
        if (!el.contentDesc.isEmpty()) s += 4;
        if (!el.viewId.isEmpty()) s += 2;
        if (el.className != null && el.className.toLowerCase(Locale.ROOT).contains("imageview")) s += 1;
        return s;
    }

    private static boolean representsSameCard(UiElementInfo a, UiElementInfo b) {
        boolean aBounded = a.right > a.left && a.bottom > a.top;
        boolean bBounded = b.right > b.left && b.bottom > b.top;
        if (!aBounded || !bBounded) {
            // When bounds are absent on both, identical selector text/contentDesc/viewId means duplicate node of same entry.
            if (!aBounded && !bBounded) {
                String aKey = (!a.text.isEmpty() ? a.text : a.contentDesc).trim().toLowerCase(Locale.ROOT);
                String bKey = (!b.text.isEmpty() ? b.text : b.contentDesc).trim().toLowerCase(Locale.ROOT);
                return !aKey.isEmpty() && aKey.equals(bKey);
            }
            return false;
        }
        int interLeft = Math.max(a.left, b.left);
        int interTop = Math.max(a.top, b.top);
        int interRight = Math.min(a.right, b.right);
        int interBottom = Math.min(a.bottom, b.bottom);
        if (interRight <= interLeft || interBottom <= interTop) {
            return false;
        }
        long interArea = (long) (interRight - interLeft) * (interBottom - interTop);
        long areaA = (long) (a.right - a.left) * (a.bottom - a.top);
        long areaB = (long) (b.right - b.left) * (b.bottom - b.top);
        long minArea = Math.min(areaA, areaB);
        long maxArea = Math.max(areaA, areaB);
        double containment = minArea > 0 ? (interArea / (double) minArea) : 0.0;
        double iou = (areaA + areaB - interArea) > 0 ? (interArea / (double) (areaA + areaB - interArea)) : 0.0;
        return iou >= 0.45 || (containment >= 0.72 && maxArea <= minArea * 4.0);
    }

    /** Finds and deduplicates all exact scene-image matches in the Photo Picker or DocumentsUI. */
    public static SceneImageMatchResult findExactSceneImageCandidates(
        List<UiElementInfo> elements,
        String sceneImageName
    ) {
        if (elements == null || elements.isEmpty() || sceneImageName == null
            || sceneImageName.trim().isEmpty()) {
            return new SceneImageMatchResult(null, 0, 0, false, new ArrayList<>());
        }
        String expected = stripKnownImageExtension(sceneImageName.trim().toLowerCase(Locale.ROOT));
        if (expected.isEmpty()) {
            return new SceneImageMatchResult(null, 0, 0, false, new ArrayList<>());
        }
        List<UiElementInfo> rawMatches = new ArrayList<>();
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String viewId = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String hint = el.hintText == null ? "" : el.hintText.toLowerCase(Locale.ROOT);
            if (matchesSceneStem(text, expected)
                || matchesSceneStem(desc, expected)
                || matchesSceneStem(hint, expected)
                || viewId.contains(expected)) {
                rawMatches.add(el);
            }
        }
        if (rawMatches.isEmpty()) {
            return new SceneImageMatchResult(null, 0, 0, false, new ArrayList<>());
        }
        List<UiElementInfo> deduped = deduplicateThumbnailNodes(rawMatches);
        if (deduped.size() == 1) {
            return new SceneImageMatchResult(deduped.get(0), rawMatches.size(), 1, false, deduped);
        }
        return new SceneImageMatchResult(null, rawMatches.size(), deduped.size(), deduped.size() > 1, deduped);
    }

    /** Finds the exact JARVIS scene image in Android's picker (deduplicating parent/child nodes). */
    public static UiElementInfo findExactSceneImage(
        List<UiElementInfo> elements,
        String sceneImageName
    ) {
        return findExactSceneImageCandidates(elements, sceneImageName).uniqueMatch;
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
            elements, "", "add_media", "add_image", "attach_media", "media_button",
            "frames_button", "upload_photo", "upload_image", "select_image", "add_photo",
            "add_attachment", "attach_image", "attach_photo", "add_reference"
        );
        if (byId != null) return byId;
        String[] candidates = {
            "Add media", "Images", "Add image", "Add photo", "Upload photo", "Upload image",
            "Select photo", "Choose photo", "Frame", "Start frame", "First frame",
            "Reference image", "Attach", "Add attachment", "Attach image", "Add reference"
        };
        for (String label : candidates) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        // Prefer the compact composer '+' over the project Upload button behind the modal.
        if ((findPromptInputField(elements) != null || findFlowPromptTapTarget(elements) != null)
            && !isGoogleFlowHomeScreen(elements)) {
            UiElementInfo plusBtn = findActionWithPriority(elements, "+");
            if (plusBtn != null) return plusBtn;
        }
        return findActionWithPriority(elements, "Upload");
    }

    /** Finds Flow's Images / Upload media-source control (prefers Images, then Upload). */
    public static UiElementInfo findFlowMediaSourceAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo images = findActionWithPriority(
            elements, "Images", "media_source_images", "source_images"
        );
        if (images != null) return images;
        UiElementInfo upload = findActionWithPriority(
            elements, "Upload", "upload_media", "upload_image", "upload_photo"
        );
        if (upload != null) return upload;
        String[] fallbacks = {
            "Upload from device", "Upload photo", "Upload image",
            "Choose from gallery", "From gallery", "Photos", "Gallery", "Device", "Files"
        };
        for (String label : fallbacks) {
            UiElementInfo found = findActionWithPriority(elements, label, "gallery_button", "photo_library");
            if (found != null) return found;
        }
        return null;
    }

    /** Explicit UI states for Google Flow native Android navigation & verification. */
    public enum FlowScreenState {
        HOME_SCREEN,
        PROJECT_LOADING,
        EMPTY_PROJECT_SCREEN,
        PROJECT_WITH_ASSETS,
        CREATE_MENU,
        VIDEO_COMPOSER,
        IMAGE_PICKER,
        IMAGE_UPLOADING,
        GENERATING_VIDEO,
        VIDEO_READY,
        DOWNLOAD_IN_PROGRESS,
        VIDEO_VERIFIED,
        UNKNOWN
    }

    /** Classifies the live Google Flow window into one of the explicit FlowScreenState values. */
    public static FlowScreenState classifyGoogleFlowScreenState(
        List<UiElementInfo> elements,
        String targetPackage
    ) {
        if (JarvisAccessibilityService.matchesRequestedTarget(targetPackage, "file_picker", "", "")) {
            return FlowScreenState.IMAGE_PICKER;
        }
        if (elements == null || elements.isEmpty()) {
            return FlowScreenState.UNKNOWN;
        }
        if (isImageUploadingScreen(elements)) {
            return FlowScreenState.IMAGE_UPLOADING;
        }
        if (isProjectLoadingScreen(elements)) {
            return FlowScreenState.PROJECT_LOADING;
        }
        if (isGenerationStillInProgress(elements)) {
            return FlowScreenState.GENERATING_VIDEO;
        }
        if (findFlowDownloadAction(elements) != null) {
            return FlowScreenState.VIDEO_READY;
        }
        if (findPromptInputField(elements) != null) {
            return FlowScreenState.VIDEO_COMPOSER;
        }
        if (isEmptyProjectScreen(elements)) {
            return FlowScreenState.EMPTY_PROJECT_SCREEN;
        }
        if (isCreateMenuScreen(elements)) {
            return FlowScreenState.CREATE_MENU;
        }
        if (isProjectWithAssetsScreen(elements)) {
            return FlowScreenState.PROJECT_WITH_ASSETS;
        }
        if (findMoreOptionsAction(elements) != null && !hasProjectHeaderControls(elements)) {
            return FlowScreenState.VIDEO_READY;
        }
        if (findUniqueVideoTile(elements) != null && !isGoogleFlowHomeScreenInternal(elements)) {
            return FlowScreenState.VIDEO_READY;
        }
        if (isGoogleFlowHomeScreenInternal(elements)) {
            return FlowScreenState.HOME_SCREEN;
        }
        return FlowScreenState.UNKNOWN;
    }

    /** True when the newly opened Google Flow project is empty ("No assets yet" + Upload/Create). */
    public static boolean isEmptyProjectScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || findPromptInputField(elements) != null) {
            return false;
        }
        boolean hasNoAssetsText = false;
        boolean hasCreateOrUploadHint = false;
        boolean hasBackArrow = false;
        boolean hasUploadOrCreate = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String combined = combinedLower(el);
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (combined.contains("no assets yet")
                || combined.contains("no assets")
                || combined.contains("nothing here yet")
                || combined.contains("start by creating")
                || combined.contains("your project is empty")) {
                hasNoAssetsText = true;
            }
            if (combined.contains("create one or upload")
                || combined.contains("upload from your gallery")
                || combined.contains("create one")
                || combined.contains("upload from gallery")) {
                hasCreateOrUploadHint = true;
            }
            if (isBackArrowElement(el)) {
                hasBackArrow = true;
            }
            if ("upload".equals(txt) || "upload".equals(desc)
                || "create".equals(txt) || "create".equals(desc)
                || desc.contains("upload") || desc.contains("create")) {
                hasUploadOrCreate = true;
            }
        }
        return hasNoAssetsText || (hasCreateOrUploadHint && hasUploadOrCreate)
            || (hasBackArrow && hasCreateOrUploadHint);
    }

    /**
     * Supporting signal ONLY (never sufficient proof on its own): returns true when the current
     * screen—including an open VIDEO_COMPOSER—displays empty-asset placeholder copy such as
     * "No assets yet", "Nothing here yet", or "Create one or upload".
     */
    public static boolean hasFlowEmptyComposerSignal(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String combined = combinedLower(el);
            if (combined.contains("no assets yet")
                || combined.contains("no assets")
                || combined.contains("nothing here yet")
                || combined.contains("your project is empty")
                || combined.contains("create one or upload")
                || combined.contains("upload from your gallery")) {
                return true;
            }
        }
        return false;
    }

    /** True when inside a Google Flow project that already contains assets (not home, not composer). */
    public static boolean isProjectWithAssetsScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()
            || findPromptInputField(elements) != null
            || isEmptyProjectScreen(elements)
            || isCreateMenuScreen(elements)) {
            return false;
        }
        // Reject Home screen unambiguously
        boolean hasHomeBrand = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("google flow".equals(txt) || "google flow".equals(desc)
                || "projects".equals(txt) || "projects".equals(desc)
                || "+ new".equals(txt) || "+ new".equals(desc)
                || "edit video".equals(txt) || "edit photo".equals(txt)) {
                hasHomeBrand = true;
                break;
            }
        }
        if (hasHomeBrand) {
            return false;
        }
        boolean hasProjectHeader = hasProjectHeaderControls(elements);
        boolean hasBottomCreateOrUpload = findFlowEmptyProjectCreateButton(elements) != null
            || !findFlowUploadButtons(elements).isEmpty();
        return hasProjectHeader && hasBottomCreateOrUpload;
    }

    /** True when Google Flow shows a Create action sheet/menu (e.g. after tapping bottom Create). */
    public static boolean isCreateMenuScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || findPromptInputField(elements) != null) {
            return false;
        }
        boolean hasHomeSignals = false;
        int menuVideoSignals = 0;
        boolean hasSheetSignal = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            if ("google flow".equals(txt) || "google flow".equals(desc)
                || "projects".equals(txt) || "projects".equals(desc)
                || "+ new".equals(txt) || "+ new".equals(desc)) {
                hasHomeSignals = true;
            }
            if (vid.contains("bottom_sheet") || vid.contains("create_menu")
                || vid.contains("action_sheet") || vid.contains("modal")
                || "what would you like to create?".equals(txt)
                || "create with".equals(txt)) {
                hasSheetSignal = true;
            }
            if ("animate photo".equals(txt) || "animate photo".equals(desc)
                || "image to video".equals(txt) || "image to video".equals(desc)
                || "frames to video".equals(txt) || "frames to video".equals(desc)
                || "text to video".equals(txt) || "text to video".equals(desc)
                || "create video".equals(txt) || "create video".equals(desc)
                || "video".equals(txt) || "video".equals(desc)) {
                menuVideoSignals++;
            }
        }
        return !hasHomeSignals && (menuVideoSignals >= 1 && (hasSheetSignal || !isEmptyProjectScreen(elements)));
    }

    /** True when Google Flow is transitioning/loading a new project. */
    public static boolean isProjectLoadingScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || findPromptInputField(elements) != null) {
            return false;
        }
        boolean hasProgressBar = false;
        boolean hasLoadingText = false;
        boolean hasVideoGenSignal = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String combined = combinedLower(el);
            String cls = (el.className == null ? "" : el.className).toLowerCase(Locale.ROOT);
            if (combined.contains("generating video")
                || combined.contains("rendering video")
                || combined.contains("processing video")
                || combined.contains("creating video")
                || combined.contains("generating your video")
                || combined.contains("in queue")
                || combined.contains("queued")
                || combined.matches(".*\\b\\d{1,3}%.*")) {
                hasVideoGenSignal = true;
            }
            if (cls.contains("progressbar") && el.enabled && !isDurationSelectorElement(el)) {
                hasProgressBar = true;
            }
            if (combined.contains("creating project")
                || combined.contains("opening project")
                || combined.contains("loading project")
                || "loading".equals(combined.trim())
                || "loading...".equals(combined.trim())) {
                hasLoadingText = true;
            }
        }
        if (hasVideoGenSignal) {
            return false;
        }
        return hasLoadingText || (hasProgressBar && !isGoogleFlowHomeScreenInternal(elements) && !isEmptyProjectScreen(elements));
    }

    /** True while Flow indicates an image is actively uploading or processing inside a project. */
    public static boolean isImageUploadingScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null || el.editable) continue;
            String combined = combinedLower(el);
            if (combined.length() <= 100
                && (combined.contains("uploading image")
                    || combined.contains("uploading photo")
                    || combined.contains("uploading asset")
                    || combined.contains("uploading...")
                    || combined.contains("adding image")
                    || combined.contains("adding photo")
                    || combined.contains("processing image")
                    || combined.contains("preparing image"))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isProjectScreen(List<UiElementInfo> elements) {
        return isEmptyProjectScreen(elements) || isProjectWithAssetsScreen(elements) || isCreateMenuScreen(elements);
    }

    /** Extracts the visible Google Flow project title (e.g. "Dec 19, 12:28 pm") for reuse/resume tracking. */
    public static String extractFlowProjectTitle(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || !isProjectScreen(elements)) {
            return "";
        }
        String best = "";
        int bestTop = Integer.MAX_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || el.editable || el.clickable) continue;
            String txt = el.text == null ? "" : el.text.trim();
            if (txt.isEmpty() || txt.length() > 64) continue;
            String lower = txt.toLowerCase(Locale.ROOT);
            if ("google flow".equals(lower) || "projects".equals(lower)
                || "no assets yet".equals(lower) || lower.contains("create one")
                || lower.contains("upload from") || "upload".equals(lower)
                || "create".equals(lower) || "search".equals(lower)
                || "back".equals(lower) || "more options".equals(lower)
                || "animate photo".equals(lower) || "video".equals(lower)) {
                continue;
            }
            if (isDurationSelectorElement(el)) continue;
            boolean headerArea = (el.bottom <= el.top) || el.top <= 420;
            if (headerArea && el.top < bestTop) {
                bestTop = el.top;
                best = txt;
            }
        }
        return best;
    }

    private static boolean isBackArrowElement(UiElementInfo el) {
        if (el == null) return false;
        String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
        String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
        String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
        return desc.contains("navigate up") || desc.contains("navigate back") || desc.equals("back") || desc.contains("go back")
            || txt.equals("back")
            || vid.contains("back_button") || vid.contains("nav_back") || vid.contains("navigate_up");
    }

    private static boolean hasProjectHeaderControls(List<UiElementInfo> elements) {
        boolean hasBack = false;
        boolean hasMenu = findMoreOptionsAction(elements) != null;
        boolean hasDateTitle = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (isBackArrowElement(el)) {
                hasBack = true;
            }
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            if (!txt.isEmpty() && txt.length() <= 40
                && txt.matches(".*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\\s+\\d{1,2}.*")) {
                hasDateTitle = true;
            }
        }
        return (hasBack && hasMenu) || (hasBack && hasDateTitle);
    }

    /**
     * Finds the bottom-center "Create" button on Google Flow's EMPTY_PROJECT_SCREEN / PROJECT_WITH_ASSETS.
     * Supports viewId, contentDescription, exact text, sparkle/AI labels, and dynamic bottom-center
     * geometry relative to the current window bounds (never hardcoded screen pixels).
     */
    public static UiElementInfo findFlowEmptyProjectCreateButton(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "create_button", "btn_create", "fab_create", "sparkle_create",
            "project_create", "create_asset", "create_action"
        );
        if (byId != null && !isUnsafeFlowHomeAction(byId)) return byId;

        String[] labels = {
            "Create", "Create with AI", "Create asset", "Create video", "Generate"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null && !isUnsafeFlowHomeAction(found)) {
                return found;
            }
        }

        // Dynamic fallback: inside a verified project screen, pick an enabled clickable control whose
        // label contains "create" or "sparkle" (excluding "Create one or upload..." hint text).
        int maxBottom = 0;
        int maxRight = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (el.bottom > maxBottom) maxBottom = el.bottom;
            if (el.right > maxRight) maxRight = el.right;
        }
        UiElementInfo best = null;
        int bestScore = Integer.MIN_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isUnsafeFlowHomeAction(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            if (txt.contains("create one") || desc.contains("create one")) continue;
            boolean semantic = txt.contains("create") || desc.contains("create")
                || desc.contains("sparkle") || vid.contains("create") || vid.contains("sparkle");
            if (!semantic) continue;
            int score = el.clickable ? 10 : 5;
            if (maxBottom > 0 && el.bottom > maxBottom * 0.65) score += 8;
            if (maxRight > 0 && el.right > el.left) {
                int centerX = (el.left + el.right) / 2;
                if (centerX >= maxRight * 0.25 && centerX <= maxRight * 0.75) {
                    score += 6;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = el;
            }
        }
        return best;
    }

    /**
     * Returns ALL distinct enabled Upload controls on Google Flow screens in safe priority order:
     * 1. Center "Upload" button (preferred on EMPTY_PROJECT_SCREEN)
     * 2. Bottom-right "Upload" icon (automatic fallback if center Upload fails to launch picker)
     * Avoids the ambiguity failure where findActionWithPriority("Upload") returns null when both exist.
     */
    public static List<UiElementInfo> findFlowUploadButtons(List<UiElementInfo> elements) {
        List<UiElementInfo> results = new ArrayList<>();
        if (elements == null || elements.isEmpty()) return results;

        int maxBottom = 0;
        for (UiElementInfo el : elements) {
            if (el != null && el.bottom > maxBottom) {
                maxBottom = el.bottom;
            }
        }

        List<UiElementInfo> rawCandidates = new ArrayList<>();
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            // Ignore explanatory sentence "Create one or upload from your gallery"
            if (txt.contains("create one or upload") || txt.contains("upload from your gallery")
                || desc.contains("create one or upload")) {
                continue;
            }
            boolean matchesUpload = "upload".equals(txt) || "upload".equals(desc)
                || txt.equals("upload photo") || desc.equals("upload photo")
                || txt.equals("upload image") || desc.equals("upload image")
                || txt.equals("upload from device") || desc.equals("upload from device")
                || txt.equals("upload media") || desc.equals("upload media")
                || desc.contains("upload asset") || desc.contains("upload file")
                || vid.contains("upload_button") || vid.contains("btn_upload")
                || vid.contains("upload_media") || vid.contains("upload_icon")
                || vid.endsWith(":id/upload");
            if (!matchesUpload) continue;

            // De-duplicate parent/child overlapping nodes representing the same button (prefer clickable)
            boolean merged = false;
            for (int i = 0; i < rawCandidates.size(); i++) {
                UiElementInfo existing = rawCandidates.get(i);
                if (boundsOverlapOrUnbounded(existing, el)
                    && !(existing.right <= existing.left || el.right <= el.left)) {
                    if (!existing.clickable && el.clickable) {
                        rawCandidates.set(i, el);
                    }
                    merged = true;
                    break;
                }
            }
            if (!merged) {
                rawCandidates.add(el);
            }
        }

        final int windowMaxBottom = maxBottom;
        final int bottomThreshold = windowMaxBottom > 0 ? (int) (windowMaxBottom * 0.78) : Integer.MAX_VALUE;
        rawCandidates.sort((a, b) -> {
            boolean aIsBottomBar = a.bottom > bottomThreshold && windowMaxBottom > 0;
            boolean bIsBottomBar = b.bottom > bottomThreshold && windowMaxBottom > 0;
            if (aIsBottomBar != bIsBottomBar) {
                return aIsBottomBar ? 1 : -1; // Prefer center Upload button before bottom bar icon
            }
            if (a.clickable != b.clickable) {
                return a.clickable ? -1 : 1;
            }
            return Integer.compare(a.top, b.top);
        });
        results.addAll(rawCandidates);
        return results;
    }

    /** Finds the Video / Animate option inside CREATE_MENU (strictly skips Edit video/photo & duration). */
    public static UiElementInfo findFlowCreateMenuVideoAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "animate_photo", "image_to_video", "frames_to_video",
            "create_video", "video_mode", "mode_video", "text_to_video"
        );
        if (byId != null && !isUnsafeFlowHomeAction(byId)) return byId;
        String[] labels = {
            "Animate photo", "Image to video", "Frames to video",
            "Create video", "Video", "Animate", "Text to video"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null && !isUnsafeFlowHomeAction(found)) {
                return found;
            }
        }
        return null;
    }

    /** Finds a clickable uploaded image/asset card on PROJECT_WITH_ASSETS matching the active scene if named. */
    public static UiElementInfo findFlowProjectAssetAction(List<UiElementInfo> elements, String sceneImageName) {
        if (elements == null || elements.isEmpty()) return null;
        if (sceneImageName != null && !sceneImageName.trim().isEmpty()) {
            UiElementInfo exact = findExactSceneImage(elements, sceneImageName);
            if (exact != null) return exact;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.editable || isUnsafeFlowHomeAction(el)) continue;
            if (isBackArrowElement(el)) continue;
            String vid = (el.viewId == null ? "" : el.viewId).toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).toLowerCase(Locale.ROOT);
            String txt = (el.text == null ? "" : el.text).toLowerCase(Locale.ROOT);
            if ("create".equals(txt) || "upload".equals(txt) || "search".equals(txt)
                || "create".equals(desc) || "upload".equals(desc) || "search".equals(desc)
                || desc.contains("more options")) {
                continue;
            }
            if (vid.contains("asset") || vid.contains("media_item") || vid.contains("scene_card")
                || desc.contains("uploaded image") || desc.contains("image asset")
                || desc.contains("jarvis_flow_scene") || txt.contains("jarvis_flow_scene")) {
                return el;
            }
        }
        return null;
    }

    /** Detects Google Flow's home/projects landing UI (NEVER returns true on project/empty-project/create-menu screens). */
    public static boolean isGoogleFlowHomeScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || findPromptInputField(elements) != null) {
            return false;
        }
        if (isEmptyProjectScreen(elements) || isCreateMenuScreen(elements) || isProjectWithAssetsScreen(elements)) {
            return false;
        }
        return isGoogleFlowHomeScreenInternal(elements);
    }

    private static boolean isGoogleFlowHomeScreenInternal(List<UiElementInfo> elements) {
        boolean hasFlowHeadingOrProjects = false;
        boolean hasHomeAction = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String text = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            if ("google flow".equals(text) || "google flow".equals(desc)
                || "projects".equals(text) || "projects".equals(desc)
                || vid.contains("projects_list")) {
                hasFlowHeadingOrProjects = true;
            }
            if ("+ new".equals(text) || "+ new".equals(desc)
                || "animate photo".equals(text) || "animate photo".equals(desc)
                || "edit video".equals(text) || "edit video".equals(desc)
                || "edit photo".equals(text) || "edit photo".equals(desc)
                || "introducing nano banana 3".equals(text)) {
                hasHomeAction = true;
            }
        }
        return hasFlowHeadingOrProjects || hasHomeAction;
    }

    /**
     * Finds a safe dismiss/close action when an announcement or onboarding overlay (e.g.
     * "Introducing Nano Banana 3") is visible outside an open composer.
     */
    public static UiElementInfo findFlowDismissBannerAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty() || findPromptInputField(elements) != null) {
            return null;
        }
        boolean hasAnnouncementSignal = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String combined = combinedLower(el);
            if (combined.contains("introducing")
                || combined.contains("nano banana")
                || combined.contains("what's new")
                || combined.contains("get started")
                || combined.contains("try it")
                || combined.contains("learn more")) {
                hasAnnouncementSignal = true;
                break;
            }
        }
        if (!hasAnnouncementSignal) {
            return null;
        }
        String[] dismissLabels = {
            "Dismiss", "Got it", "Not now", "Skip", "Maybe later", "No thanks", "Close", "Dismiss banner"
        };
        for (String label : dismissLabels) {
            UiElementInfo found = findActionWithPriority(
                elements, label, "dismiss_button", "close_banner", "banner_close", "close_button"
            );
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** Finds Flow's "+ New" / "New Project" / "New" button on Home screen (always skips duration controls). */
    public static UiElementInfo findFlowNewAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "new_project", "create_project_fab", "btn_new", "new_button", "fab_new", "create_new"
        );
        if (byId != null) return byId;
        String[] labels = {
            "+ New", "New", "New project", "New Project", "Create project", "Create new", "Start new", "+ Create"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        return null;
    }

    /**
     * Finds Flow's Animate Photo / Image-to-Video / Video mode / Create trigger while strictly
     * avoiding "Edit video", "Edit photo", "Videos" library tab, and any duration controls.
     */
    public static UiElementInfo findFlowAnimateOrVideoAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "animate_photo", "mode_animate", "frames_to_video",
            "image_to_video", "video_mode", "mode_video", "create_video",
            "create_button", "open_composer"
        );
        if (byId != null) return byId;
        String[] labels = {
            "Animate photo", "Animate", "Image to video", "Frames to video",
            "Create video", "Video", "Create", "Text to video"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null && !isUnsafeFlowHomeAction(found)) {
                return found;
            }
        }
        return null;
    }

    private static boolean isUnsafeFlowHomeAction(UiElementInfo el) {
        if (el == null) return true;
        String combined = combinedLower(el);
        return combined.contains("edit video")
            || combined.contains("edit photo")
            || combined.equals("videos")
            || combined.contains("sign in")
            || combined.contains("log in")
            || combined.contains("delete")
            || isDurationSelectorElement(el);
    }

    /** Finds Done / Add / Select confirmation action inside Android Photo Picker if multi-select or confirm bar is shown. */
    public static UiElementInfo findPickerConfirmAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "button_add", "confirm_button", "done_button", "btn_done", "action_done"
        );
        if (byId != null) return byId;
        String[] labels = {"Add", "Done", "Select", "Confirm", "Use photo", "Choose"};
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (txt.matches("add\\s*\\(\\d+\\)") || desc.matches("add\\s*\\(\\d+\\)")
                || txt.matches("done\\s*\\(\\d+\\)") || desc.matches("done\\s*\\(\\d+\\)")) {
                return el;
            }
        }
        return null;
    }

    /** Checks whether at least two distinct deduplicated picker cards match sceneImageName. */
    public static boolean hasDuplicateSceneImageMatch(
        List<UiElementInfo> elements,
        String sceneImageName
    ) {
        return findExactSceneImageCandidates(elements, sceneImageName).hasDistinctDuplicates;
    }

    /** Active tab/screen mode inside Android 16 Photo Picker / DocumentsUI. */
    public enum PickerTab {
        PHOTOS,
        COLLECTIONS,
        COLLECTIONS_ROOT,
        FROM_THIS_DEVICE,
        DEVICE_FOLDERS,
        PROJECT_FOLDER,
        SEARCH,
        SEARCH_EMPTY,
        SEARCH_LOADING,
        OVERFLOW_MENU,
        LOADING,
        DOCUMENTS_UI,
        UNKNOWN
    }

    /** True when Photo Picker has an active Google Photos Search bar containing a user/JARVIS query. */
    public static boolean isPickerSearchActive(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim();
            String lowerTxt = txt.toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String hint = (el.hintText == null ? "" : el.hintText).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            boolean isSearchBox = vid.contains("search")
                || desc.contains("search")
                || hint.contains("search");
            if (!isSearchBox) continue;
            if (el.editable) {
                if (!txt.isEmpty()
                    && !txt.equalsIgnoreCase(el.hintText != null ? el.hintText.trim() : "")
                    && !lowerTxt.equals("search")
                    && !lowerTxt.contains("search google photos")
                    && !lowerTxt.contains("search photos")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True when an open Photo Picker overflow popup menu (Browse / Cloud media / Settings) is visible. */
    public static boolean isPickerOverflowMenuOpen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        boolean hasBrowse = findPickerBrowseOrFilesOption(elements) != null;
        boolean hasSettingsOrCloud = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            if ("cloud media app".equals(txt) || "settings".equals(txt) || "browse...".equals(txt)
                || "browse".equals(txt) || "help & feedback".equals(txt)) {
                hasSettingsOrCloud = true;
                break;
            }
        }
        return hasBrowse || (hasSettingsOrCloud && elements.size() <= 12);
    }

    /** True when Photo Picker is displaying a loading spinner with no thumbnail tiles yet. */
    public static boolean isPickerLoadingScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        if (!extractPickerThumbnailCandidates(elements).isEmpty()) return false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String cls = (el.className == null ? "" : el.className).toLowerCase(Locale.ROOT);
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (cls.contains("progressbar") || txt.contains("loading") || desc.contains("loading")) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when Google Photos Search inside Photo Picker shows zero results (either explicit
     * empty-state text OR an active search query with zero thumbnail tiles and zero filename matches).
     */
    public static boolean isPickerEmptySearchResults(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        boolean explicitEmptyText = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String combined = txt + " " + desc;
            if (combined.contains("no results")
                || combined.contains("no photos")
                || combined.contains("no items")
                || combined.contains("nothing found")
                || combined.contains("no matching")
                || combined.contains("try another search")
                || combined.contains("try a different search")) {
                explicitEmptyText = true;
                break;
            }
        }
        if (explicitEmptyText) {
            return true;
        }
        if (!isPickerSearchActive(elements)) {
            return false;
        }
        if (isPickerLoadingScreen(elements)) {
            return false;
        }
        return extractPickerThumbnailCandidates(elements).isEmpty();
    }

    /** Finds a Close / Clear / Navigate-up / Back control inside Google Photos Search bar. */
    public static UiElementInfo findPickerSearchCloseOrBackAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        String[] labels = {
            "Navigate up", "Back", "Close search", "Collapse", "Exit search",
            "Clear query", "Clear search", "Clear", "Cancel", "Close"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(
                elements, label,
                "search_close_btn", "search_back", "btn_back", "clear_button",
                "action_clear", "close_button", "collapse_button"
            );
            if (found != null) return found;
        }
        return null;
    }

    /** Human-readable diagnostic label describing the live Android 16 Photo Picker screen + keyboard state. */
    public static String describePickerScreen(
        List<UiElementInfo> elements,
        String targetPackage,
        boolean keyboardVisible
    ) {
        return describePickerScreen(elements, targetPackage, "", keyboardVisible);
    }

    /** Project-aware diagnostic label including PROJECT_FOLDER detection. */
    public static String describePickerScreen(
        List<UiElementInfo> elements,
        String targetPackage,
        String projectFolderName,
        boolean keyboardVisible
    ) {
        PickerTab tab = detectPickerCurrentTab(elements, targetPackage, projectFolderName);
        String base;
        switch (tab) {
            case SEARCH_EMPTY:
                base = "SEARCH_EMPTY";
                break;
            case SEARCH_LOADING:
                base = "SEARCH_LOADING";
                break;
            case SEARCH:
                base = "SEARCH_RESULTS";
                break;
            case OVERFLOW_MENU:
                base = "OVERFLOW_MENU";
                break;
            case LOADING:
                base = "LOADING";
                break;
            case PROJECT_FOLDER:
                base = "PROJECT_FOLDER";
                break;
            case FROM_THIS_DEVICE:
                base = "FROM_THIS_DEVICE";
                break;
            case DEVICE_FOLDERS:
                base = "DEVICE_FOLDERS";
                break;
            case COLLECTIONS_ROOT:
                base = "COLLECTIONS_ROOT";
                break;
            case COLLECTIONS:
                base = "COLLECTIONS_LIST";
                break;
            case PHOTOS:
                base = "PHOTOS_GRID";
                break;
            case DOCUMENTS_UI:
                base = "DOCUMENTS_UI";
                break;
            default:
                base = "UNKNOWN";
                break;
        }
        return keyboardVisible ? (base + "_KEYBOARD_OPEN") : base;
    }

    /** True when Android 16 Photo Picker shows the Collections root categories (People, From this device, Google Photos albums, From your apps, Screenshots). */
    public static boolean isCollectionsRootScreen(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        boolean hasBackNav = false;
        boolean hasFromThisDevice = false;
        boolean hasFromThisDeviceInHeader = false;
        int strictRootCategoryHits = 0;
        int maxBottom = 0;
        for (UiElementInfo el : elements) {
            if (el != null && el.bottom > maxBottom) maxBottom = el.bottom;
        }
        int headerLimit = maxBottom > 0 ? (int) (maxBottom * 0.24) : 260;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (isBackArrowElement(el)) hasBackNav = true;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String combined = txt + " " + desc;
            if (matchesFromThisDeviceLabel(txt) || matchesFromThisDeviceLabel(desc)) {
                hasFromThisDevice = true;
                if (el.bottom <= el.top || el.top <= headerLimit) {
                    hasFromThisDeviceInHeader = true;
                }
                continue;
            }
            if ("people".equals(txt) || "people".equals(desc)
                || "people & pets".equals(txt) || "people & pets".equals(desc)
                || combined.contains("google photos albums")
                || combined.contains("from your apps")
                || combined.contains("other apps")
                || "google photos".equals(txt)) {
                strictRootCategoryHits++;
            }
        }
        // Inside "From this device", the header says "From this device" alongside a back arrow
        // and device folders (Camera, Screenshots, Downloads) — never misclassify that as Collections root!
        if (hasBackNav && hasFromThisDeviceInHeader && strictRootCategoryHits == 0) {
            return false;
        }
        return (hasFromThisDevice && !hasBackNav)
            || (hasFromThisDevice && strictRootCategoryHits >= 1)
            || strictRootCategoryHits >= 2;
    }

    /** True when the picker has entered the "From this device" screen / device folders list. */
    public static boolean isFromThisDeviceOrDeviceFoldersScreen(List<UiElementInfo> elements, String targetPackage) {
        if (JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE.equalsIgnoreCase(targetPackage)) {
            return false;
        }
        if (elements == null || elements.isEmpty() || isCollectionsRootScreen(elements)) {
            return false;
        }
        boolean hasDeviceTitle = false;
        boolean hasBackNav = false;
        int folderHits = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (isBackArrowElement(el)) hasBackNav = true;
            if (matchesFromThisDeviceLabel(txt) || matchesFromThisDeviceLabel(desc)) {
                hasDeviceTitle = true;
            }
            if (txt.contains("jarvis_flow") || desc.contains("jarvis_flow")
                || "jarvis flow".equals(txt) || "jarvis flow".equals(desc)
                || "camera".equals(txt) || "downloads".equals(txt) || "download".equals(txt)
                || "pictures".equals(txt) || "screenshots".equals(txt) || "whatsapp images".equals(txt)
                || "dcim".equals(txt) || "meta ai".equals(txt)) {
                folderHits++;
            }
        }
        if (hasDeviceTitle && hasBackNav) {
            return true;
        }
        return folderHits >= 1 && !hasPhotosAndCollectionsRootTabsWithoutBack(elements, hasBackNav);
    }

    private static boolean hasPhotosAndCollectionsRootTabsWithoutBack(List<UiElementInfo> elements, boolean hasBack) {
        if (hasBack) return false;
        boolean hasPhotosTab = false;
        boolean hasCollectionsTab = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("photos".equals(txt) || "photos".equals(desc)) hasPhotosTab = true;
            if ("collections".equals(txt) || "collections".equals(desc)
                || "albums".equals(txt) || "albums".equals(desc)) hasCollectionsTab = true;
        }
        return hasPhotosTab && hasCollectionsTab;
    }

    /** True when the picker has actually navigated INSIDE the JARVIS_Flow or project-specific folder. */
    public static boolean isProjectFolderScreen(List<UiElementInfo> elements, String projectFolderName) {
        if (elements == null || elements.isEmpty()) return false;
        if (isCollectionsRootScreen(elements)) return false;
        String projLower = projectFolderName != null ? projectFolderName.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasBackNav = false;
        boolean hasHeaderTitle = false;
        boolean hasOtherDeviceFolders = false;
        int maxBottom = 0;
        for (UiElementInfo el : elements) {
            if (el != null && el.bottom > maxBottom) maxBottom = el.bottom;
        }
        int headerLimit = maxBottom > 0 ? (int) (maxBottom * 0.24) : 420;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (isBackArrowElement(el)) hasBackNav = true;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("camera".equals(txt) || "screenshots".equals(txt) || "downloads".equals(txt)) {
                hasOtherDeviceFolders = true;
            }
            boolean inHeader = (el.bottom <= el.top) || el.top <= headerLimit;
            if (inHeader && !el.editable) {
                String projNorm = projLower.replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
                String txtNorm = txt.replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
                String descNorm = desc.replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
                boolean matchesProj = !projLower.isEmpty() && (txt.equals(projLower) || txt.contains(projLower)
                    || desc.equals(projLower) || desc.contains(projLower)
                    || (!projNorm.isEmpty() && (txtNorm.equals(projNorm) || txtNorm.contains(projNorm)
                        || descNorm.equals(projNorm) || descNorm.contains(projNorm))));
                boolean matchesJarvis = txt.equals("jarvis_flow") || txt.equals("jarvis flow")
                    || desc.equals("jarvis_flow") || desc.equals("jarvis flow")
                    || (txt.contains("jarvis_flow") && !el.clickable)
                    || (txt.startsWith("jarvis_flow") && el.top <= headerLimit);
                if (matchesProj || matchesJarvis) {
                    hasHeaderTitle = true;
                }
            }
        }
        return (hasHeaderTitle && hasBackNav && !hasOtherDeviceFolders)
            || isExactProjectPhotoGrid(elements, projectFolderName);
    }

    /** Android 16 album pages may expose no Back node, only an exact title and media tile. */
    public static boolean isExactProjectPhotoGrid(List<UiElementInfo> elements, String projectFolderName) {
        if (elements == null || projectFolderName == null || projectFolderName.trim().isEmpty()) return false;
        int headerBottom = -1;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = el.text.trim();
            String desc = el.contentDesc.trim();
            // An album card, generic JARVIS_Flow root, or Photos/Collections tab is not a project title.
            if ("photos".equalsIgnoreCase(txt) || "collections".equalsIgnoreCase(txt)
                || "albums".equalsIgnoreCase(txt) || "photos".equalsIgnoreCase(desc)
                || "collections".equalsIgnoreCase(desc) || "albums".equalsIgnoreCase(desc)) return false;
            if (!el.clickable && !el.editable && !el.scrollable && el.bottom > el.top
                && (projectFolderName.equalsIgnoreCase(txt) || projectFolderName.equalsIgnoreCase(desc))) {
                headerBottom = Math.max(headerBottom, el.bottom);
            }
        }
        if (headerBottom < 0) return false;
        for (UiElementInfo tile : extractPickerThumbnailCandidates(elements)) {
            if (tile.top >= headerBottom && isPickerPhotoDateLabel(tile)) return true;
        }
        return false;
    }

    public static boolean isPhotoTakenAccessibilityLabel(String label) {
        if (label == null) {
            return false;
        }
        String norm = label.toLowerCase(Locale.ROOT).trim();
        return norm.startsWith("photo taken on ") || norm.contains(" photo taken on ")
            || norm.startsWith("image taken on ") || norm.contains(" image taken on ");
    }

    private static boolean isPickerPhotoDateLabel(UiElementInfo el) {
        return el != null && isPhotoTakenAccessibilityLabel(el.text + " " + el.contentDesc);
    }

    /** Only for a separately verified singleton MediaStore inventory, never the general gallery. */
    static UiElementInfo findSingletonProjectPhoto(List<UiElementInfo> elements, String folderName) {
        if (!isExactProjectPhotoGrid(elements, folderName)) return null;
        List<UiElementInfo> tiles = extractPickerThumbnailCandidates(elements);
        if (tiles.size() != 1 || !isPickerPhotoDateLabel(tiles.get(0))) return null;
        UiElementInfo tile = tiles.get(0);
        // Tap the precise verified bounds rather than using a potentially repeated generic grid ID.
        return new UiElementInfo("", tile.className, "", "", "", true, false, false, true,
            tile.left, tile.top, tile.right, tile.bottom);
    }

    /** Identifies whether the picker is currently on Photos, Collections root, From this device, Device folders, Project folder, Search, Overflow Menu, Loading, or DocumentsUI. */
    public static PickerTab detectPickerCurrentTab(List<UiElementInfo> elements, String targetPackage) {
        return detectPickerCurrentTab(elements, targetPackage, "");
    }

    /** Project-aware picker screen classifier distinguishing COLLECTIONS_ROOT, FROM_THIS_DEVICE, DEVICE_FOLDERS, and PROJECT_FOLDER. */
    public static PickerTab detectPickerCurrentTab(
        List<UiElementInfo> elements,
        String targetPackage,
        String projectFolderName
    ) {
        if (JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE.equalsIgnoreCase(targetPackage)) {
            return PickerTab.DOCUMENTS_UI;
        }
        if (elements == null || elements.isEmpty()) {
            return PickerTab.UNKNOWN;
        }
        if (isPickerOverflowMenuOpen(elements)) {
            return PickerTab.OVERFLOW_MENU;
        }
        boolean searchActive = isPickerSearchActive(elements);
        boolean loading = isPickerLoadingScreen(elements);
        if (searchActive) {
            if (loading) return PickerTab.SEARCH_LOADING;
            if (isPickerEmptySearchResults(elements)) return PickerTab.SEARCH_EMPTY;
            return PickerTab.SEARCH;
        }
        if (loading) {
            return PickerTab.LOADING;
        }
        if (isProjectFolderScreen(elements, projectFolderName)) {
            return PickerTab.PROJECT_FOLDER;
        }
        if (isCollectionsRootScreen(elements)) {
            return PickerTab.COLLECTIONS_ROOT;
        }
        if (isFromThisDeviceOrDeviceFoldersScreen(elements, targetPackage)) {
            boolean hasDeviceHeader = false;
            for (UiElementInfo el : elements) {
                if (el == null) continue;
                String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
                String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
                if (matchesFromThisDeviceLabel(txt) || matchesFromThisDeviceLabel(desc)) {
                    hasDeviceHeader = true;
                    break;
                }
            }
            return hasDeviceHeader ? PickerTab.FROM_THIS_DEVICE : PickerTab.DEVICE_FOLDERS;
        }
        boolean hasCollectionsHeader = false;
        boolean hasPhotosTab = false;
        boolean hasCollectionsTab = false;
        boolean hasAlbumCard = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            boolean isCollectionsTabButton = "collections".equals(txt) || "collections".equals(desc)
                || "albums".equals(txt) || "albums".equals(desc)
                || vid.contains("tab_collections") || vid.contains("collections_tab")
                || vid.contains("tab_albums") || vid.contains("albums_tab");
            if ("photos".equals(txt) || "photos".equals(desc)) hasPhotosTab = true;
            if (isCollectionsTabButton) hasCollectionsTab = true;
            if (txt.contains("jarvis_flow") || desc.contains("jarvis_flow")
                || "camera".equals(txt) || "screenshots".equals(txt) || "downloads".equals(txt)
                || "favorites".equals(txt) || "videos".equals(txt)) {
                hasAlbumCard = true;
            }
            if (!isCollectionsTabButton && (vid.contains("album") || vid.contains("collection"))) {
                hasCollectionsHeader = true;
            }
        }
        if (hasCollectionsHeader || (hasAlbumCard && !hasPhotosTab) || (hasAlbumCard && hasCollectionsTab)) {
            return PickerTab.COLLECTIONS;
        }
        if (hasPhotosTab) return PickerTab.PHOTOS;
        if (findPickerSearchBar(elements) != null && !extractPickerThumbnailCandidates(elements).isEmpty()) {
            return PickerTab.PHOTOS;
        }
        return PickerTab.UNKNOWN;
    }

    private static boolean matchesFromThisDeviceLabel(String lower) {
        if (lower == null || lower.isEmpty()) return false;
        String clean = lower.trim();
        return "from this device".equals(clean)
            || "on this device".equals(clean)
            || "from device".equals(clean)
            || "this device".equals(clean)
            || "device folders".equals(clean)
            || "folders on device".equals(clean)
            || "folders on this device".equals(clean)
            || clean.startsWith("from this device ")
            || clean.startsWith("on this device ")
            || clean.contains("from this device");
    }

    /**
     * Finds the "From this device" / "On this device" / "Device folders" control on Android 16
     * Photo Picker's Collections root, returning the node (and preferring verified clickable bounds).
     */
    public static UiElementInfo findFromThisDeviceControl(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        String[] exactLabels = {
            "From this device",
            "On this device",
            "Device folders",
            "Folders on this device",
            "Folders on device",
            "From device",
            "This device"
        };
        for (String label : exactLabels) {
            UiElementInfo found = findActionWithPriority(elements, label,
                "from_this_device", "on_this_device", "device_folders", "local_folders");
            if (found != null) {
                return found;
            }
        }
        List<UiElementInfo> fuzzy = new ArrayList<>();
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (matchesFromThisDeviceLabel(txt) || matchesFromThisDeviceLabel(desc)) {
                fuzzy.add(el);
            }
        }
        List<UiElementInfo> deduped = deduplicateThumbnailNodes(fuzzy);
        return deduped.isEmpty() ? null : deduped.get(0);
    }

    /**
     * Returns the tightest enclosing enabled clickable container around target (or target itself)
     * so non-clickable Compose TextView labels like "From this device" tap reliably inside the real row/card.
     */
    public static UiElementInfo resolveClickableParentBounds(
        List<UiElementInfo> elements,
        UiElementInfo target
    ) {
        if (target == null) return null;
        if (target.clickable && target.right > target.left && target.bottom > target.top) {
            return target;
        }
        if (elements == null || elements.isEmpty() || target.right <= target.left || target.bottom <= target.top) {
            return target;
        }
        int targetArea = (target.right - target.left) * (target.bottom - target.top);
        int maxBottom = 0;
        int maxRight = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (el.bottom > maxBottom) maxBottom = el.bottom;
            if (el.right > maxRight) maxRight = el.right;
        }
        int maxContainerArea = (maxRight > 0 && maxBottom > 0)
            ? (int) ((long) maxRight * maxBottom * 0.45)
            : Integer.MAX_VALUE;
        UiElementInfo best = null;
        int bestArea = Integer.MAX_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.scrollable || el.editable) continue;
            if (el.right <= el.left || el.bottom <= el.top) continue;
            boolean encloses = el.left <= target.left + 8
                && el.top <= target.top + 8
                && el.right >= target.right - 8
                && el.bottom >= target.bottom - 8;
            if (!encloses) continue;
            int area = (el.right - el.left) * (el.bottom - el.top);
            if (area >= targetArea && area <= maxContainerArea && area < bestArea) {
                bestArea = area;
                best = el;
            }
        }
        return best != null ? best : target;
    }

    /** Extracts clean deduplicated visible album/category/folder labels for live diagnostics. */
    public static String extractVisibleAlbumNames(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return "";
        List<String> names = new ArrayList<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (UiElementInfo el : elements) {
            if (el == null || el.editable) continue;
            String raw = !el.text.isEmpty() ? el.text.trim() : el.contentDesc.trim();
            if (raw.isEmpty() || raw.length() > 48) continue;
            String lower = raw.toLowerCase(Locale.ROOT);
            if ("photos".equals(lower) || "collections".equals(lower) || "albums".equals(lower)
                || "navigate up".equals(lower) || "back".equals(lower) || "more options".equals(lower)
                || "search".equals(lower) || lower.contains("search google photos")
                || "add".equals(lower) || "done".equals(lower) || "cancel".equals(lower)
                || lower.matches("\\d+\\s*(items?|photos?|videos?)?")) {
                continue;
            }
            if (seen.add(lower)) {
                names.add(raw);
                if (names.size() >= 12) break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(names.get(i));
        }
        return sb.toString();
    }

    /**
     * Extracts distinct unlabeled collection card/row candidates in the main body of an Android 16
     * Collections root screen (used only as a bounded screenshot-assisted fallback when a11y labels are missing).
     */
    public static List<UiElementInfo> extractUnlabeledCollectionCards(List<UiElementInfo> elements) {
        List<UiElementInfo> cards = new ArrayList<>();
        if (elements == null || elements.isEmpty()) return cards;
        int maxBottom = 0;
        int maxRight = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (el.bottom > maxBottom) maxBottom = el.bottom;
            if (el.right > maxRight) maxRight = el.right;
        }
        if (maxRight <= 0 || maxBottom <= 0) return cards;
        int minTop = (int) (maxBottom * 0.16);
        int bottomChromeTop = Integer.MAX_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.right <= el.left || el.bottom <= el.top) continue;
            if (el.top < (int) (maxBottom * 0.80)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("add".equals(txt) || "done".equals(txt) || "cancel".equals(txt)
                || "select".equals(txt) || desc.contains("add ") || desc.contains("done")) {
                if (el.top < bottomChromeTop) bottomChromeTop = el.top;
            }
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.editable || el.scrollable) continue;
            if (el.right <= el.left || el.bottom <= el.top) continue;
            if (el.top < minTop) continue;
            if (bottomChromeTop != Integer.MAX_VALUE && el.bottom > bottomChromeTop + 4) continue;
            int w = el.right - el.left;
            int h = el.bottom - el.top;
            if (w < (int) (maxRight * 0.35) || h < 96 || h > (int) (maxBottom * 0.65)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("photos".equals(txt) || "collections".equals(txt) || "albums".equals(txt)
                || "people".equals(txt) || "screenshots".equals(txt)
                || desc.contains("more options") || desc.contains("navigate up")
                || desc.contains("search")) {
                continue;
            }
            cards.add(el);
        }
        return deduplicateThumbnailNodes(cards);
    }

    public static UiElementInfo findPickerCollectionsTab(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        String[] labels = {"Collections", "Albums", "Folders"};
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label, "collections_tab", "tab_collections", "albums_tab");
            if (found != null) return found;
        }
        return null;
    }

    public static UiElementInfo findPickerPhotosTab(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        return findActionWithPriority(elements, "Photos", "photos_tab", "tab_photos");
    }

    /**
     * Finds a JARVIS_Flow or project-specific album/folder card inside Collections, From this device,
     * Device folders, or DocumentsUI. Supports flattened names (e.g. "JARVIS_Flow / proj_123",
     * "Pictures/JARVIS_Flow/proj_123", "proj_123") and ranks exact project-specific matches strictly
     * above generic "JARVIS_Flow" / "JARVIS".
     */
    public static UiElementInfo findPickerAlbumFolder(List<UiElementInfo> elements, String projectFolderName) {
        if (elements == null || elements.isEmpty()) return null;
        List<String> targets = new ArrayList<>();
        String proj = projectFolderName != null ? projectFolderName.trim().toLowerCase(Locale.ROOT) : "";
        if (!proj.isEmpty()) {
            targets.add("jarvis_flow/" + proj);
            targets.add("jarvis_flow / " + proj);
            targets.add("jarvis_flow_" + proj);
            targets.add(proj);
        }
        targets.add("jarvis_flow");
        targets.add("jarvis flow");
        targets.add("jarvis");
        int maxBottom = 0;
        for (UiElementInfo el : elements) {
            if (el != null && el.bottom > maxBottom) maxBottom = el.bottom;
        }
        int headerLimit = maxBottom > 0 ? (int) (maxBottom * 0.24) : 260;
        for (String target : targets) {
            List<UiElementInfo> matches = new ArrayList<>();
            for (UiElementInfo el : elements) {
                if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
                String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
                String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
                String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
                // Never mistake a scene image file itself or a non-clickable screen header for a folder card
                if (txt.contains("jarvis_flow_scene_") || desc.contains("jarvis_flow_scene_")) {
                    continue;
                }
                if (!el.clickable && (vid.contains("header") || vid.contains("title")
                    || (el.bottom > el.top && el.top <= headerLimit))) {
                    continue;
                }
                if (txt.equals(target) || desc.equals(target)
                    || txt.startsWith(target + " ") || desc.startsWith(target + " ")
                    || txt.contains(target) || desc.contains(target)) {
                    matches.add(el);
                }
            }
            List<UiElementInfo> deduped = deduplicateThumbnailNodes(matches);
            if (!deduped.isEmpty()) {
                return deduped.get(0);
            }
        }
        return null;
    }

    /** Finds the top-right overflow / three-dot menu in Google Photo Picker. */
    public static UiElementInfo findPickerMoreMenu(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        return findMoreOptionsAction(elements);
    }

    /** Finds "Browse", "Files", or "Open from..." inside the Photo Picker overflow menu. */
    public static UiElementInfo findPickerBrowseOrFilesOption(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        String[] labels = {
            "Browse", "Browse files", "Files", "Files app", "My Files",
            "Open from files", "Select from files", "Cloud media"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label, "browse", "open_files", "action_browse");
            if (found != null) return found;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (txt.startsWith("browse") || desc.startsWith("browse")) {
                return el;
            }
        }
        return null;
    }

    /** Finds the "Search Google Photos" / "Search" input or trigger in the Photo Picker. */
    public static UiElementInfo findPickerSearchBar(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String hint = (el.hintText == null ? "" : el.hintText).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            if (vid.contains("search_bar") || vid.contains("search_box") || vid.contains("search_input")
                || txt.contains("search google photos") || desc.contains("search google photos")
                || hint.contains("search google photos")
                || txt.contains("search photos") || hint.contains("search photos")
                || (el.editable && (vid.contains("search") || hint.contains("search") || desc.contains("search")))) {
                return el;
            }
        }
        return findActionWithPriority(elements, "Search", "search_button", "action_search");
    }

    /** Finds a folder or exact filename entry inside DocumentsUI (deduplicated). */
    public static UiElementInfo findDocumentsUiEntry(List<UiElementInfo> elements, String exactLabel) {
        if (elements == null || elements.isEmpty() || exactLabel == null || exactLabel.trim().isEmpty()) {
            return null;
        }
        String target = exactLabel.trim().toLowerCase(Locale.ROOT);
        String stem = stripKnownImageExtension(target);
        List<UiElementInfo> matches = new ArrayList<>();
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (txt.equals(target) || desc.equals(target)
                || matchesSceneStem(txt, stem) || matchesSceneStem(desc, stem)) {
                matches.add(el);
            }
        }
        List<UiElementInfo> deduped = deduplicateThumbnailNodes(matches);
        return deduped.size() == 1 ? deduped.get(0) : null;
    }

    /** Finds navigation drawer button or storage root in DocumentsUI. */
    public static UiElementInfo findDocumentsUiRootAction(List<UiElementInfo> elements, String... preferredLabels) {
        if (elements == null || elements.isEmpty()) return null;
        if (preferredLabels != null) {
            for (String label : preferredLabels) {
                UiElementInfo found = findActionWithPriority(elements, label);
                if (found != null) return found;
            }
        }
        return findActionWithPriority(elements, "Show roots", "roots_drawer");
    }

    /**
     * Extracts deduplicated visual thumbnail candidates from a Google Photo Picker 3-column grid,
     * excluding header chrome, search bar, tab bar, and bottom confirmation bar.
     */
    public static List<UiElementInfo> extractPickerThumbnailCandidates(List<UiElementInfo> elements) {
        List<UiElementInfo> raw = new ArrayList<>();
        if (elements == null || elements.isEmpty()) return raw;
        int maxBottom = 0;
        int maxRight = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (el.bottom > maxBottom) maxBottom = el.bottom;
            if (el.right > maxRight) maxRight = el.right;
        }
        if (maxRight <= 0 || maxBottom <= 0) {
            return raw;
        }
        int minTopChrome = (int) (maxBottom * 0.14);
        int bottomChromeTop = Integer.MAX_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.right <= el.left || el.bottom <= el.top) continue;
            if (el.top < (int) (maxBottom * 0.80)) continue;
            int h = el.bottom - el.top;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            boolean isBottomBarAction = "add".equals(txt) || "done".equals(txt) || "cancel".equals(txt)
                || "select".equals(txt) || desc.contains("add ") || desc.contains("done")
                || (h < maxRight * 0.14 && el.clickable);
            if (isBottomBarAction && el.top < bottomChromeTop) {
                bottomChromeTop = el.top;
            }
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || el.scrollable) continue;
            if (el.right <= el.left || el.bottom <= el.top) continue;
            int w = el.right - el.left;
            int h = el.top < el.bottom ? (el.bottom - el.top) : 0;
            // Grid thumbnails are roughly square and roughly 1/4 to 1/2 screen width (3-column or 2-column grid).
            if (w < maxRight * 0.18 || w > maxRight * 0.56) continue;
            if (h < maxRight * 0.16 || h > maxRight * 0.72) continue;
            // Date-labelled Android 16 tiles can start immediately below a compact album header.
            // Retain the chrome guard for unlabeled/generic nodes, not an explicit bounded photo.
            if (el.top < minTopChrome && !isPickerPhotoDateLabel(el)) continue;
            if (bottomChromeTop != Integer.MAX_VALUE && el.bottom > bottomChromeTop + 4) continue;
            double ratio = w / (double) h;
            if (ratio < 0.55 || ratio > 1.85) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if ("photos".equals(txt) || "collections".equals(txt) || "albums".equals(txt)
                || "add".equals(txt) || "done".equals(txt) || "cancel".equals(txt)
                || "search".equals(txt) || desc.contains("more options") || desc.contains("close")
                || desc.contains("navigate up") || desc.contains("search")) {
                continue;
            }
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            boolean tileLike = el.clickable || cls.contains("imageview")
                || el.viewId.toLowerCase(Locale.ROOT).contains("icon_thumbnail")
                || el.viewId.toLowerCase(Locale.ROOT).contains("media_grid")
                || desc.contains("photo") || desc.contains("image") || desc.contains("taken on");
            if (tileLike) {
                raw.add(el);
            }
        }
        return deduplicateThumbnailNodes(raw);
    }

    /** True while Google Flow indicates an attached image is actively uploading or processing. */
    public static boolean isFlowImageUploadInProgress(List<UiElementInfo> elements) {
        if (isImageUploadingScreen(elements)) {
            return true;
        }
        if (elements == null || elements.isEmpty()) return false;
        boolean hasPrompt = findPromptInputField(elements) != null;
        if (!hasPrompt) return false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled) continue;
            String cls = (el.className == null ? "" : el.className).toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).toLowerCase(Locale.ROOT);
            if (cls.contains("progressbar")
                && (vid.contains("upload") || vid.contains("media") || vid.contains("attach") || vid.contains("image"))) {
                return true;
            }
        }
        return false;
    }

    /** Finds a control to remove/clear an attached media image inside Flow composer (for wrong-attachment recovery). */
    public static UiElementInfo findFlowRemoveAttachedImageAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo byId = findActionWithPriority(
            elements, "", "remove_media", "remove_image", "clear_media", "clear_image",
            "delete_media", "btn_remove_media", "attachment_close"
        );
        if (byId != null) return byId;
        String[] labels = {
            "Remove image", "Remove media", "Remove photo", "Clear image",
            "Remove attachment", "Delete image", "Discard image"
        };
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        return null;
    }

    /** Finds Download / Save / Export action on Google Flow video screens. */
    public static UiElementInfo findFlowDownloadAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        UiElementInfo primary = findActionWithPriority(
            elements, "Download", "download_button", "action_download", "btn_download", "save_video", "download_confirm", "confirm_download"
        );
        if (primary != null) return primary;
        String[] labels = {"Download video", "Save video", "Save", "Export"};
        for (String label : labels) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) return found;
        }
        return null;
    }

    /** Verifies whether Google Flow's composer shows an attached/selected media indicator. */
    public static boolean hasFlowAttachedMediaIndicator(
        List<UiElementInfo> elements,
        UiElementInfo composer
    ) {
        if (elements == null || elements.isEmpty()) return false;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isFlowProtectedSettingElement(el)) continue;
            String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String text = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String combined = vid + " " + desc + " " + text;
            if (vid.contains("creation_mode") || vid.contains("add_media") || vid.contains("add_image")
                || vid.contains("media_button") || desc.equals("add media") || desc.equals("add image")) continue;
            if (composer != null && composer.bottom > composer.top && el.bottom > el.top
                && (el.bottom < composer.top - 440 || el.top > composer.bottom + 300)) continue;
            if (vid.contains("attached_media")
                || vid.contains("media_preview")
                || vid.contains("selected_image")
                || vid.contains("remove_media")
                || vid.contains("remove_image")
                || vid.contains("clear_media")
                || desc.contains("remove image")
                || desc.contains("remove media")
                || desc.contains("remove photo")
                || desc.contains("clear image")
                || desc.contains("attached image")
                || desc.contains("selected image")
                || desc.contains("selected photo")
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
        UiElementInfo placeholderAnchor = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) {
                continue;
            }
            if (!el.editable) {
                String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
                String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
                if (placeholderAnchor == null && (isFlowPromptHintKeyword(txt) || isFlowPromptHintKeyword(desc))) {
                    placeholderAnchor = el;
                }
                continue;
            }
            if (isBrowserAddressBar(el)) {
                continue;
            }
            String combined = combinedLower(el);
            if (isFlowSearchField(el)) {
                continue;
            }
            if (combined.contains("what do you want to make")
                || combined.contains("message")
                || combined.contains("ask")
                || combined.contains("prompt")
                || combined.contains("describe")
                || combined.contains("imagine")
                || combined.contains("animate")
                || combined.contains("motion")
                || combined.contains("chat")) {
                return el;
            }
            if (firstEditable == null) {
                firstEditable = el;
            }
        }
        if (firstEditable != null && placeholderAnchor != null
            && placeholderAnchor.bottom > placeholderAnchor.top) {
            UiElementInfo closest = null;
            int bestDist = Integer.MAX_VALUE;
            int anchorCy = (placeholderAnchor.top + placeholderAnchor.bottom) / 2;
            for (UiElementInfo el : elements) {
                if (el == null || !el.editable || !el.enabled || isDurationSelectorElement(el)) continue;
                if (isBrowserAddressBar(el) || isFlowSearchField(el)) continue;
                if (el.bottom <= el.top) continue;
                int dist = Math.abs(((el.top + el.bottom) / 2) - anchorCy);
                if (dist < bestDist) {
                    bestDist = dist;
                    closest = el;
                }
            }
            if (closest != null) return closest;
        }
        return firstEditable;
    }

    private static boolean isFlowSearchField(UiElementInfo el) {
        if (el == null) return false;
        // Search is the field's identity, not arbitrary text entered into a video prompt.
        String identity = (el.viewId + " " + el.hintText + " " + el.contentDesc).toLowerCase(Locale.ROOT);
        String text = el.text.trim().toLowerCase(Locale.ROOT);
        return identity.contains("search") || text.equals("search") || text.equals("search google photos");
    }

    private static boolean isFlowPromptHintKeyword(String lower) {
        if (lower == null || lower.isEmpty()) return false;
        return lower.contains("what do you want to make")
            || lower.contains("describe your video")
            || lower.contains("describe the motion")
            || lower.contains("animate this")
            || lower.contains("enter a prompt")
            || lower.contains("add a prompt")
            || lower.contains("type a prompt");
    }

    /** True when text is empty or matches Google Flow's composer placeholder rather than entered prompt content. */
    public static boolean isFlowPromptPlaceholderText(String text, String hintText) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        String trimmed = text.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (hintText != null && !hintText.trim().isEmpty()
            && trimmed.equalsIgnoreCase(hintText.trim())) {
            return true;
        }
        return lower.equals("what do you want to make?")
            || lower.equals("what do you want to make")
            || lower.equals("describe your video")
            || lower.equals("describe your video...")
            || lower.equals("describe the motion")
            || lower.equals("describe the motion...")
            || lower.equals("enter a prompt")
            || lower.equals("enter prompt")
            || lower.equals("describe how to animate")
            || lower.equals("describe how to animate...")
            || lower.equals("add a prompt")
            || lower.equals("type a prompt")
            || lower.equals("prompt")
            || lower.equals("ask anything")
            || lower.equals("animate this image")
            || lower.equals("animate this photo");
    }

    /** Returns only genuine user/JARVIS-entered prompt text (empty string if blank or placeholder). */
    public static String extractFlowPromptEnteredText(UiElementInfo field) {
        if (field == null) return "";
        if (isFlowPromptPlaceholderText(field.text, field.hintText)) {
            return "";
        }
        return field.text != null ? field.text : "";
    }

    /** Verify the private Flow readback, falling back to literal text for legacy/test drivers. */
    static String verifyFlowPromptField(String expected, UiElementInfo field) {
        if (field == null) return "EMPTY";
        if (field.flowPromptReadback != null) return field.flowPromptReadback.verify(expected);
        return verifyFlowPromptText(expected, field.text, field.hintText);
    }

    static int flowPromptEnteredLength(UiElementInfo field) {
        if (field == null) return 0;
        return field.flowPromptReadback != null ? field.flowPromptReadback.length : extractFlowPromptEnteredText(field).length();
    }

    /**
     * Strict full-prompt verification outcome for Google Flow composer.
     * Never accepts placeholder text, empty fields, or truncated/prefix-only content.
     */
    public static String verifyFlowPromptText(String expectedPrompt, String actualText, String hintText) {
        if (expectedPrompt == null || expectedPrompt.trim().isEmpty()) {
            return "MISMATCH";
        }
        if (actualText == null || actualText.trim().isEmpty()) {
            return "EMPTY";
        }
        if (isFlowPromptPlaceholderText(actualText, hintText)) {
            return "PLACEHOLDER_ONLY";
        }
        if (expectedPrompt.equals(actualText)) {
            return "VERIFIED_EXACT";
        }
        String normExpected = expectedPrompt.replace("\r\n", "\n");
        String normActual = actualText.replace("\r\n", "\n");
        if (normExpected.equals(normActual) || normExpected.trim().equals(normActual.trim())) {
            return "VERIFIED_NORMALIZED";
        }
        String collapsedExpected = normExpected.trim().replaceAll("\\s+", " ");
        String collapsedActual = normActual.trim().replaceAll("\\s+", " ");
        if (collapsedExpected.equals(collapsedActual)) {
            return "VERIFIED_NORMALIZED";
        }
        if (collapsedActual.length() < collapsedExpected.length()
            && collapsedExpected.startsWith(collapsedActual)) {
            return "TRUNCATED";
        }
        return "MISMATCH";
    }

    /** Finds a clickable non-editable Compose placeholder ("What do you want to make?") to reveal/focus the input field. */
    public static UiElementInfo findFlowPromptTapTarget(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || isDurationSelectorElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String hint = (el.hintText == null ? "" : el.hintText).trim().toLowerCase(Locale.ROOT);
            if (isFlowPromptHintKeyword(txt) || isFlowPromptHintKeyword(desc) || isFlowPromptHintKeyword(hint)) {
                return el;
            }
        }
        return null;
    }

    /** True for Google Flow protected controls that JARVIS must NEVER touch: duration, model, aspect ratio, or output count. */
    public static boolean isFlowProtectedSettingElement(UiElementInfo el) {
        if (el == null) return false;
        if (isDurationSelectorElement(el)) return true;
        String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
        String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
        String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
        String combined = (txt + " " + desc + " " + vid).trim();
        if (combined.isEmpty()) return false;
        return txt.matches("^(16:9|9:16|1:1|4:3|3:4|2:3|3:2)$")
            || txt.matches("^[1-4]x$")
            || txt.matches("^x[1-4]$")
            || combined.contains("aspect_ratio") || combined.contains("aspect ratio")
            || combined.contains("output_count") || combined.contains("outputs")
            || combined.contains("model_selector") || combined.contains("select model")
            || combined.contains("veo ") || "veo".equals(txt)
            || combined.contains("veo 2") || combined.contains("veo 3")
            || combined.contains("portrait") && combined.contains("ratio")
            || combined.contains("landscape") && combined.contains("ratio")
            || vid.contains("duration") || vid.contains("model") || vid.contains("ratio");
    }

    /** True when Google Flow composer shows Video mode (or exposes no conflicting Photo/Image-only mode chip). */
    public static boolean isFlowVideoModeSelected(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) return false;
        boolean sawVideoSignal = false;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            if (txt.equals("video") || desc.equals("video")
                || txt.contains("image to video") || desc.contains("image to video")
                || txt.contains("frames to video") || desc.contains("frames to video")
                || txt.contains("animate photo") || desc.contains("animate photo")
                || txt.contains("video mode") || desc.contains("video mode")
                || desc.contains("video selected") || txt.contains("video selected")) {
                sawVideoSignal = true;
            }
        }
        if (sawVideoSignal) return true;
        // Minimal DOMs/composers without a visible mode chip still qualify as long as prompt input exists.
        return findPromptInputField(elements) != null;
    }

    public static final class FlowGenerateButtonLookup {
        public final UiElementInfo button;
        /** ENABLED, DISABLED, NOT_FOUND, or AMBIGUOUS. */
        public final String state;

        public FlowGenerateButtonLookup(UiElementInfo button, String state) {
            this.button = button;
            this.state = state != null ? state : "NOT_FOUND";
        }
    }

    /**
     * Locates Google Flow's Generate / Send / Submit arrow control while explicitly distinguishing
     * ENABLED vs DISABLED vs NOT_FOUND vs AMBIGUOUS. Never matches duration, model, aspect ratio,
     * output count, voice, mic, attach, or media controls.
     */
    public static FlowGenerateButtonLookup findFlowGenerateButtonLookup(
        List<UiElementInfo> elements,
        UiElementInfo promptField
    ) {
        if (elements == null || elements.isEmpty()) {
            return new FlowGenerateButtonLookup(null, "NOT_FOUND");
        }
        String[] explicitIds = {
            "generate_button", "generate_btn", "btn_generate", "generate_arrow",
            "send_button", "btn_send", "submit_button", "btn_submit", "create_video_btn"
        };
        String[] explicitLabels = {
            "generate video", "start generating", "generate", "create video", "send", "submit"
        };
        List<UiElementInfo> candidates = new ArrayList<>();
        for (UiElementInfo el : elements) {
            if (el == null || el.editable || el.scrollable || isFlowProtectedSettingElement(el)) continue;
            String txt = (el.text == null ? "" : el.text).trim().toLowerCase(Locale.ROOT);
            String desc = (el.contentDesc == null ? "" : el.contentDesc).trim().toLowerCase(Locale.ROOT);
            String vid = (el.viewId == null ? "" : el.viewId).trim().toLowerCase(Locale.ROOT);
            String combined = (txt + " " + desc + " " + vid).trim();
            if (combined.contains("stop") || combined.contains("voice") || combined.contains("mic")
                || combined.contains("record") || combined.contains("attach") || combined.contains("upload")
                || combined.contains("add media") || combined.contains("camera") || combined.contains("remove")
                || combined.contains("clear") || combined.contains("close") || combined.contains("back")
                || combined.contains("more") || combined.contains("setting") || combined.contains("download")
                || combined.contains("delete") || combined.contains("photos") || combined.contains("collection")) {
                continue;
            }
            boolean matchId = false;
            for (String id : explicitIds) {
                if (vid.equals(id) || vid.endsWith(":id/" + id) || vid.contains(id)) {
                    matchId = true;
                    break;
                }
            }
            boolean matchLabel = false;
            for (String lbl : explicitLabels) {
                if (txt.equals(lbl) || desc.equals(lbl)
                    || desc.startsWith(lbl + " ") || txt.startsWith(lbl + " ")) {
                    matchLabel = true;
                    break;
                }
            }
            if ((matchId || matchLabel) && (el.clickable || matchId || !desc.isEmpty())) {
                candidates.add(el);
            }
        }
        if (!candidates.isEmpty()) {
            List<UiElementInfo> deduped = deduplicateThumbnailNodes(candidates);
            if (deduped.size() == 1) {
                UiElementInfo btn = deduped.get(0);
                return new FlowGenerateButtonLookup(btn, btn.enabled ? "ENABLED" : "DISABLED");
            }
            List<UiElementInfo> enabledOnes = new ArrayList<>();
            for (UiElementInfo c : deduped) {
                if (c.enabled && c.clickable) enabledOnes.add(c);
            }
            if (enabledOnes.size() == 1) {
                return new FlowGenerateButtonLookup(enabledOnes.get(0), "ENABLED");
            }
            return new FlowGenerateButtonLookup(null, "AMBIGUOUS");
        }
        // Safe geometric fallback ONLY for an unlabeled small arrow icon immediately right of promptField.
        if (promptField != null && promptField.right > promptField.left && promptField.bottom > promptField.top) {
            int maxRight = 0;
            int maxBottom = 0;
            for (UiElementInfo el : elements) {
                if (el == null) continue;
                if (el.right > maxRight) maxRight = el.right;
                if (el.bottom > maxBottom) maxBottom = el.bottom;
            }
            int pCy = (promptField.top + promptField.bottom) / 2;
            int pH = Math.max(48, promptField.bottom - promptField.top);
            UiElementInfo best = null;
            int bestDist = Integer.MAX_VALUE;
            for (UiElementInfo el : elements) {
                if (el == null || el.editable || !el.clickable || el.scrollable || isFlowProtectedSettingElement(el)) continue;
                if (el.right <= el.left || el.bottom <= el.top) continue;
                String cls = (el.className == null ? "" : el.className).toLowerCase(Locale.ROOT);
                String combined = combinedLower(el);
                if (!combined.isEmpty() && (combined.contains("stop") || combined.contains("mic")
                    || combined.contains("voice") || combined.contains("attach") || combined.contains("add")
                    || combined.contains("remove") || combined.contains("close") || combined.contains("setting")
                    || combined.contains("menu") || combined.contains("more") || combined.contains("video")
                    || combined.contains("photo") || combined.contains("image") || combined.contains("back"))) {
                    continue;
                }
                boolean arrowOrIcon = cls.contains("button") || cls.contains("imageview") || combined.contains("arrow");
                if (!arrowOrIcon) continue;
                int w = el.right - el.left;
                int h = el.bottom - el.top;
                if (w > maxRight * 0.24 || h > maxBottom * 0.14) continue;
                int cy = (el.top + el.bottom) / 2;
                boolean rightOfPrompt = el.left >= promptField.right - 24;
                boolean alignedRow = Math.abs(cy - pCy) <= Math.max(pH, 120);
                boolean inBottomRowRight = maxRight > 0 && el.left >= maxRight * 0.72
                    && el.top >= promptField.top - 16 && el.top <= promptField.bottom + 180;
                if ((rightOfPrompt && alignedRow) || inBottomRowRight) {
                    int dist = Math.abs(cy - pCy) + Math.abs(el.left - promptField.right);
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = el;
                    }
                }
            }
            if (best != null) {
                return new FlowGenerateButtonLookup(best, best.enabled ? "ENABLED" : "DISABLED");
            }
        }
        return new FlowGenerateButtonLookup(null, "NOT_FOUND");
    }

    public static boolean isMetaAiSendLabelMatch(UiElementInfo el) {
        if (el == null) {
            return false;
        }
        String combined = combinedLower(el);
        if (combined.contains("stop")
            || combined.contains("voice")
            || combined.contains("mic")
            || combined.contains("record")
            || combined.contains("attach")
            || combined.contains("camera")
            || combined.contains("emoji")
            || combined.contains("sticker")
            || combined.contains("gif")
            || combined.contains("close")
            || combined.contains("cancel")
            || combined.contains("search")
            || combined.contains("menu")
            || combined.contains("regenerate")
            || combined.contains("retry")
            || combined.contains("create another")
            || combined.contains("create image")
            || combined.contains("download")
            || combined.contains("save")
            || combined.contains("share")
            || combined.contains("copy")
            || combined.contains("delete")
            || combined.contains("expand")
            || combined.contains("collapse")
            || combined.contains("fullscreen")) {
            return false;
        }
        String viewIdLower = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
        return viewIdLower.contains(":id/send")
            || viewIdLower.contains("send_button")
            || viewIdLower.contains("btn_send")
            || viewIdLower.contains("compose_send")
            || viewIdLower.contains("action_send")
            || viewIdLower.contains("input_send")
            || viewIdLower.contains("msg_send")
            || viewIdLower.contains("send_container")
            || combined.contains("send message")
            || combined.contains("send prompt")
            || combined.contains("send to meta ai")
            || combined.contains("arrow up")
            || combined.contains("send")
            || combined.contains("submit")
            || combined.contains("भेजें")
            || combined.contains("सेंड")
            || combined.contains("ask meta ai")
            || combined.contains("generate")
            || combined.contains("create");
    }

    public static UiElementInfo findEnabledSendButton(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        UiElementInfo best = null;
        int bestPriority = Integer.MAX_VALUE;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) {
                continue;
            }
            if (!isMetaAiSendLabelMatch(el)) {
                continue;
            }
            boolean hasButtonIdentity = el.clickable || !el.viewId.isEmpty() || !el.contentDesc.isEmpty();
            if (!hasButtonIdentity) {
                continue;
            }
            String viewIdLower = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String combined = combinedLower(el);
            int priority;
            if (viewIdLower.contains(":id/send")
                || viewIdLower.contains("send_button")
                || viewIdLower.contains("btn_send")
                || viewIdLower.contains("compose_send")
                || viewIdLower.contains("action_send")
                || viewIdLower.contains("input_send")
                || viewIdLower.contains("msg_send")
                || viewIdLower.contains("send_container")) {
                priority = 1;
            } else if (combined.contains("send")
                || combined.contains("submit")
                || combined.contains("arrow up")
                || combined.contains("भेजें")
                || combined.contains("सेंड")
                || combined.contains("ask meta ai")) {
                priority = 2;
            } else {
                priority = 3;
            }
            if (el.clickable) {
                priority -= 1;
            }
            if (priority < bestPriority) {
                bestPriority = priority;
                best = el;
            }
        }
        return best != null ? resolveClickableParentBounds(elements, best) : null;
    }

    /**
     * Verifies that a candidate Send control has sane, non-empty, non-fullscreen screen bounds
     * anchored near the verified composer when composer bounds are available. Never approves
     * arbitrary hardcoded screen coordinates.
     */
    public static boolean isVerifiedSendButtonBounds(UiElementInfo btn, UiElementInfo composer) {
        if (btn == null || !btn.enabled) {
            return false;
        }
        if (btn.left < 0 || btn.top < 0 || btn.right <= btn.left || btn.bottom <= btn.top) {
            return false;
        }
        int width = btn.right - btn.left;
        int height = btn.bottom - btn.top;
        if (width < 20 || height < 20 || width > 280 || height > 280) {
            return false;
        }
        if (composer != null && composer.right > composer.left && composer.bottom > composer.top) {
            double cx = (btn.left + btn.right) / 2.0;
            double cy = (btn.top + btn.bottom) / 2.0;
            if (cx < composer.right - 320 || cx > composer.right + 420) {
                return false;
            }
            if (cy < composer.top - 100 || cy > composer.bottom + 240) {
                return false;
            }
        }
        return true;
    }

    /**
     * Finds Meta AI's composer Send/Generate control while keeping the soft keyboard open.
     * Supports multiline expanded composers where the blue circular ↑ Send button sits at the
     * bottom-right corner or inside a footer row directly beneath the text box.
     */
    public static UiElementInfo findEnabledSendButtonForComposer(
        List<UiElementInfo> elements,
        UiElementInfo composer
    ) {
        boolean hasComposerBounds = composer != null
            && composer.right > composer.left && composer.bottom > composer.top;
        if (elements != null && hasComposerBounds) {
            // Priority 1: labelled Send button anchored to the composer region (ignores distant chips).
            UiElementInfo anchoredLabel = null;
            int bestAnchoredPriority = Integer.MAX_VALUE;
            double anchorY = Math.max(composer.top, composer.bottom - 48.0);
            double bestAnchoredDist = Double.MAX_VALUE;
            for (UiElementInfo el : elements) {
                if (el == null || !el.enabled || el.editable || isDurationSelectorElement(el)) continue;
                if (!isMetaAiSendLabelMatch(el)) continue;
                boolean hasIdentity = el.clickable || !el.viewId.isEmpty() || !el.contentDesc.isEmpty();
                if (!hasIdentity) continue;
                UiElementInfo resolved = resolveClickableParentBounds(elements, el);
                if (!isVerifiedSendButtonBounds(resolved, composer)) continue;
                String viewIdLower = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
                String combined = combinedLower(el);
                int priority;
                if (viewIdLower.contains(":id/send")
                    || viewIdLower.contains("send_button")
                    || viewIdLower.contains("btn_send")
                    || viewIdLower.contains("compose_send")
                    || viewIdLower.contains("action_send")
                    || viewIdLower.contains("input_send")
                    || viewIdLower.contains("msg_send")
                    || viewIdLower.contains("send_container")) {
                    priority = 1;
                } else if (combined.contains("send")
                    || combined.contains("submit")
                    || combined.contains("arrow up")
                    || combined.contains("भेजें")
                    || combined.contains("सेंड")
                    || combined.contains("ask meta ai")) {
                    priority = 2;
                } else {
                    priority = 3;
                }
                if (resolved.clickable) priority -= 1;
                double cx = (resolved.left + resolved.right) / 2.0;
                double cy = (resolved.top + resolved.bottom) / 2.0;
                double dist = Math.abs(cy - anchorY) + Math.abs(cx - composer.right) * 0.25;
                if (priority < bestAnchoredPriority || (priority == bestAnchoredPriority && dist < bestAnchoredDist)) {
                    bestAnchoredPriority = priority;
                    bestAnchoredDist = dist;
                    anchoredLabel = resolved;
                }
            }
            if (anchoredLabel != null) {
                return anchoredLabel;
            }
        }

        UiElementInfo labelled = findEnabledSendButton(elements);
        if (labelled != null) {
            if (!hasComposerBounds || isVerifiedSendButtonBounds(labelled, composer)
                || labelled.viewId.toLowerCase(Locale.ROOT).contains("send")) {
                return labelled;
            }
        }
        if (elements == null || !hasComposerBounds) {
            return null;
        }

        // Priority 2: unlabeled clickable icon anchored near the bottom-right / footer of the multiline composer.
        UiElementInfo best = null;
        double bestScore = Double.MAX_VALUE;
        int composerHeight = composer.bottom - composer.top;
        double anchorY = composerHeight > 140
            ? (composer.bottom - Math.min(60.0, composerHeight * 0.25))
            : ((composer.top + composer.bottom) / 2.0);
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable
                || el.left < 0 || el.top < 0 || el.right <= el.left || el.bottom <= el.top) {
                continue;
            }
            if (!el.clickable) {
                continue;
            }
            int width = el.right - el.left;
            int height = el.bottom - el.top;
            if (width < 20 || height < 20 || width > 240 || height > 240) {
                continue;
            }
            String identity = combinedLower(el);
            if (identity.contains("attach") || identity.contains("camera")
                || identity.contains("photo") || identity.contains("image picker")
                || identity.contains("microphone") || identity.contains("mic")
                || identity.contains("voice") || identity.contains("record")
                || identity.contains("emoji") || identity.contains("sticker")
                || identity.contains("gif") || identity.contains("stop")
                || identity.contains("close") || identity.contains("cancel")
                || identity.contains("search") || identity.contains("menu")
                || identity.contains("expand") || identity.contains("collapse")
                || identity.contains("fullscreen") || identity.contains("clear")
                || identity.contains("copy") || identity.contains("edit")
                || identity.contains("back") || identity.contains("more")
                || identity.contains("regenerate") || identity.contains("retry")
                || identity.contains("create another") || identity.contains("download")
                || identity.contains("save") || identity.contains("share")
                || identity.contains("delete") || identity.contains("feedback")
                || identity.contains("thumbs") || identity.contains("dislike")
                || identity.contains("like")) {
                continue;
            }
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            if (!(cls.contains("button")
                || cls.contains("imageview")
                || cls.contains("composeview")
                || cls.contains("icon")
                || cls.endsWith(".view")
                || cls.contains("framelayout")
                || cls.contains("relativelayout")
                || cls.contains("linearlayout")
                || cls.contains("viewgroup"))) {
                continue;
            }

            double centerX = (el.left + el.right) / 2.0;
            double centerY = (el.top + el.bottom) / 2.0;
            // Meta AI's blue circular ↑ Send icon sits at the bottom-right corner or immediate footer row.
            if (centerX < composer.right - 260
                || centerX > composer.right + 360
                || centerY < composer.top - 70
                || centerY > composer.bottom + 180) {
                continue;
            }
            // Reject top-right icons inside tall multiline boxes unless they sit below the upper third.
            if (composerHeight > 180 && centerY < composer.top + composerHeight * 0.45) {
                continue;
            }
            double score = Math.abs(centerY - anchorY)
                + Math.abs(centerX - (composer.right + width * 0.5)) * 0.25;
            if (score < bestScore) {
                best = el;
                bestScore = score;
            }
        }
        return best != null ? resolveClickableParentBounds(elements, best) : null;
    }

    private static String normalizeComparableText(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * Strictly verifies that the Meta AI multiline composer holds the COMPLETE expected prompt
     * (normalized for CRLF/LF and collapsed whitespace, never accepting empty, hint, or truncated text).
     */
    public static boolean isExactMetaAiPromptInComposer(List<UiElementInfo> elements, String expectedPrompt) {
        String normExpected = normalizeComparableText(expectedPrompt);
        if (elements == null || elements.isEmpty() || normExpected.isEmpty()) {
            return false;
        }
        UiElementInfo input = findPromptInputField(elements);
        if (input == null) {
            return false;
        }
        String normActual = normalizeComparableText(input.text);
        if (normActual.isEmpty()) {
            return false;
        }
        String normHint = normalizeComparableText(input.hintText);
        if (!normHint.isEmpty() && normActual.equals(normHint)) {
            return false;
        }
        return normActual.equals(normExpected);
    }

    /** Returns true when the live composer input still contains the expected prompt draft. */
    public static boolean isComposerShowingPrompt(List<UiElementInfo> elements, String expectedPrompt) {
        String normExpected = normalizeComparableText(expectedPrompt);
        if (elements == null || elements.isEmpty() || normExpected.isEmpty()) {
            return false;
        }
        UiElementInfo input = findPromptInputField(elements);
        if (input == null) {
            return false;
        }
        String normActual = normalizeComparableText(input.text);
        if (normActual.isEmpty()) {
            return false;
        }
        String normHint = normalizeComparableText(input.hintText);
        if (!normHint.isEmpty() && normActual.equals(normHint)) {
            return false;
        }
        if (normActual.equals(normExpected)) {
            return true;
        }
        if (normExpected.length() < 18) {
            return normActual.contains(normExpected);
        }
        String probe = normExpected.length() > 42 ? normExpected.substring(0, 42) : normExpected;
        return normActual.contains(probe) || (normActual.length() >= 18 && normExpected.startsWith(normActual));
    }

    /**
     * Post-click submission helper ONLY valid when the expected prompt was verified inside the composer
     * immediately before clicking Send. Returns true if the composer has now cleared (empty or hint only)
     * with no blocking error text on screen.
     */
    public static boolean isComposerClearedAfterVerifiedPrompt(
        List<UiElementInfo> elements,
        String expectedPrompt
    ) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        if (!detectBlockingErrorText(elements).isEmpty()) {
            return false;
        }
        if (isComposerShowingPrompt(elements, expectedPrompt)) {
            return false;
        }
        UiElementInfo input = findPromptInputField(elements);
        if (input == null) {
            return false;
        }
        String normActual = normalizeComparableText(input.text);
        if (normActual.isEmpty()) {
            return true;
        }
        String normHint = normalizeComparableText(input.hintText);
        return !normHint.isEmpty() && normActual.equals(normHint);
    }

    /**
     * Returns true when there is positive evidence that the expected prompt was submitted:
     * it is no longer sitting in the composer AND either generation is actively running
     * or the prompt is visible as a sent non-editable message bubble.
     */
    public static boolean hasPromptLeftComposerOrSubmitted(List<UiElementInfo> elements, String expectedPrompt) {
        String normExpected = normalizeComparableText(expectedPrompt);
        if (elements == null || elements.isEmpty() || normExpected.isEmpty()) {
            return false;
        }
        if (isComposerShowingPrompt(elements, expectedPrompt)) {
            return false;
        }
        if (isGenerationStillInProgress(elements)) {
            return true;
        }
        if (normExpected.length() >= 18) {
            String probe = normExpected.length() > 42 ? normExpected.substring(0, 42) : normExpected;
            for (UiElementInfo el : elements) {
                if (el == null || el.editable) {
                    continue;
                }
                String bubble = normalizeComparableText(el.text);
                if (bubble.length() >= 18 && (bubble.contains(probe) || normExpected.startsWith(bubble))) {
                    return true;
                }
            }
        }
        return false;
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

    /** Finds safe controls on Meta AI screens that return to or open the prompt composer. */
    public static UiElementInfo findMetaAiComposerRecoveryAction(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        String[] candidates = {
            "New chat", "New thread", "New conversation", "Ask Meta AI", "Imagine", "Dismiss", "Close"
        };
        for (String label : candidates) {
            UiElementInfo found = findActionWithPriority(elements, label);
            if (found != null) {
                return found;
            }
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable || el.editable) {
                continue;
            }
            String combined = combinedLower(el);
            if (combined.contains("share") || combined.contains("upload")
                || combined.contains("delete") || combined.contains("sign out")
                || combined.contains("log out")) {
                continue;
            }
            if (combined.contains("new_chat") || combined.contains("new chat")
                || combined.contains("compose_prompt") || combined.contains("navigate up")) {
                return el;
            }
        }
        return null;
    }

    /**
     * Returns true when Meta AI shows an active editable prompt composer with no entered draft
     * and no generated image card, no Download control, and no active generation indicator.
     */
    public static boolean isComposerReadyAndEmpty(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        if (MetaAiViewerControls.isViewer(elements)
            || MetaAiViewerControls.hasImageEditComposer(elements)
            || MetaAiViewerControls.shareAnchor(elements) != null
            || MetaAiViewerControls.imageCard(elements) != null
            || isGenerationStillInProgress(elements)
            || MetaAiStepAutomation.findDownloadButton(elements) != null) {
            return false;
        }
        UiElementInfo input = findPromptInputField(elements);
        if (input == null || !input.enabled || !input.editable) {
            return false;
        }
        String text = input.text == null ? "" : input.text.trim();
        String hint = input.hintText == null ? "" : input.hintText.trim();
        if (text.isEmpty() || (!hint.isEmpty() && text.equalsIgnoreCase(hint))) {
            return true;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.equals("ask meta ai")
            || lower.equals("ask meta ai anything")
            || lower.equals("ask anything")
            || lower.equals("imagine something")
            || lower.equals("message meta ai");
    }

    /**
     * Detects Android's Share Sheet / Chooser / Intent Resolver when an accidental Share tap occurs.
     */
    public static boolean isAndroidShareSheetOrChooser(
        String targetPackage,
        List<UiElementInfo> elements
    ) {
        String pkg = targetPackage == null ? "" : targetPackage.trim().toLowerCase(Locale.ROOT);
        if ("android".equals(pkg)
            || "com.android.intentresolver".equals(pkg)
            || "com.android.chooser".equals(pkg)
            || pkg.contains("intentresolver")) {
            return true;
        }
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        int shareSignals = 0;
        boolean hasMetaComposerOrViewer = findPromptInputField(elements) != null
            || MetaAiViewerControls.isViewer(elements);
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String txt = ((el.text == null ? "" : el.text) + " "
                + (el.contentDesc == null ? "" : el.contentDesc)).toLowerCase(Locale.ROOT).trim();
            if (vid.contains("resolver_list") || vid.contains("chooser_header")
                || vid.contains("chooser_row") || vid.contains("sharesheet")) {
                return true;
            }
            if ("copy link".equals(txt) || "nearby share".equals(txt)
                || "quick share".equals(txt) || txt.startsWith("sharing ")
                || "share image".equals(txt)) {
                shareSignals++;
            }
        }
        return !hasMetaComposerOrViewer && shareSignals >= 2;
    }

    /**
     * Detects brief on-screen snackbars or toast messages confirming a download started or completed.
     */
    public static boolean hasDownloadConfirmationUiFeedback(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return false;
        }
        for (UiElementInfo el : elements) {
            if (el == null || el.editable || el.clickable) continue;
            String combined = combinedLower(el);
            if (combined.length() > 120) continue;
            if (combined.contains("image saved")
                || combined.contains("photo saved")
                || combined.contains("saved to gallery")
                || combined.contains("saved to photos")
                || combined.contains("saved to downloads")
                || combined.contains("saved to device")
                || combined.contains("downloading")
                || combined.contains("downloaded")
                || combined.contains("saving image")) {
                return true;
            }
        }
        return false;
    }

    /** Native creation-mode row sits ABOVE the attachment slot, not inside it. */
    static int flowComposerModeRowBottom(List<UiElementInfo> elements, UiElementInfo prompt) {
        if (elements == null || prompt == null || prompt.top <= 0) return 0;
        int bottom = 0;
        for (UiElementInfo el : elements) {
            if (el == null || el.editable || el.scrollable) continue;
            String id = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            if (!(id.contains("creation_mode_video") || id.contains("creation_mode_image")
                || id.contains("creation_mode_photo") || id.contains("creation_mode_tools"))) continue;
            if (el.bottom > el.top && el.bottom <= prompt.top && el.right > el.left
                && prompt.top - el.bottom <= 700 && el.bottom - el.top <= 240) {
                bottom = Math.max(bottom, el.bottom);
            }
        }
        return bottom;
    }

    /** A compact blank native composer has no room for the rendered media tile.
     * Require the native mode ID, placeholder, add-media control and no live preview.
     * Uncertain or expanded composers still require visual verification. */
    static boolean isCompactEmptyFlowComposer(List<UiElementInfo> elements, UiElementInfo prompt) {
        if (prompt == null || flowPromptEnteredLength(prompt) != 0
            || hasFlowAttachedMediaIndicator(elements, prompt)
            || isFlowImageUploadInProgress(elements)
            || findFlowMediaTriggerAction(elements) == null) return false;
        int rowBottom = flowComposerModeRowBottom(elements, prompt);
        if (rowBottom == 0 || prompt.top < rowBottom) return false;
        int width = 0;
        for (UiElementInfo el : elements) if (el != null) width = Math.max(width, el.right);
        if (width < 320 || prompt.top - rowBottom > width * .14) return false;
        return !"ENABLED".equals(findFlowGenerateButtonLookup(elements, prompt).state)
            && findFlowComposerAttachmentCandidates(elements, prompt).isEmpty();
    }

    /**
     * Locates candidate attached-image thumbnail nodes strictly inside Google Flow's video composer
     * region (supporting unlabeled Android 16 Jetpack Compose previews while excluding toolbar icons,
     * top app bars, unrelated project gallery assets, protected controls, buttons, and EditText).
     */
    public static List<UiElementInfo> findFlowComposerAttachmentCandidates(
        List<UiElementInfo> elements,
        UiElementInfo promptField
    ) {
        List<UiElementInfo> out = new ArrayList<>();
        if (elements == null || elements.isEmpty()) {
            return out;
        }
        UiElementInfo anchor = promptField != null ? promptField : findPromptInputField(elements);
        if (anchor == null) {
            anchor = findFlowPromptTapTarget(elements);
        }
        int screenMaxY = 0;
        int screenMaxX = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            if (el.bottom > screenMaxY) screenMaxY = el.bottom;
            if (el.right > screenMaxX) screenMaxX = el.right;
        }
        // Compute tight vertical composer zone anchored around the prompt field when bounds exist.
        boolean hasAnchorBounds = anchor != null && anchor.bottom > anchor.top && anchor.right > anchor.left;
        int composerMinY = hasAnchorBounds ? Math.max(0, anchor.top - 440) : Math.max(0, (int) (screenMaxY * 0.25));
        int composerMaxY = hasAnchorBounds ? anchor.bottom + 260 : screenMaxY;
        int modeRowBottom = flowComposerModeRowBottom(elements, anchor);
        int topBarCutoff = screenMaxY > 400 ? Math.max(180, (int) (screenMaxY * 0.14)) : 140;

        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || el.scrollable) continue;
            if (isDurationSelectorElement(el) || isFlowProtectedSettingElement(el)) continue;
            if (el.right <= el.left || el.bottom <= el.top) continue;
            int w = el.right - el.left;
            int h = el.bottom - el.top;
            // Exclude tiny toolbar/action icons and huge full-screen / background gallery canvases.
            if (w < 64 || h < 64 || w > 620 || h > 620) continue;
            // Exclude top bar / navigation chrome and anything far outside the composer band.
            if (el.bottom <= topBarCutoff) continue;
            // Reject unlabeled mode-chip wrappers that look like square image nodes.
            if (modeRowBottom > 0 && el.top < modeRowBottom - 12) continue;
            if (hasAnchorBounds && (el.bottom < composerMinY || el.top > composerMaxY)) continue;
            // Exclude absurdly narrow/wide strips (dividers, full-width prompt bars, chip rows).
            double aspect = w / (double) Math.max(1, h);
            if (aspect < 0.42 || aspect > 2.35) continue;
            // Skip elements overlapping the prompt field itself (unless a nested thumbnail inside composer container).
            if (hasAnchorBounds && el.left <= anchor.left && el.right >= anchor.right
                && el.top <= anchor.top && el.bottom >= anchor.bottom) {
                continue;
            }
            if (hasAnchorBounds && el.top >= anchor.top && el.bottom <= anchor.bottom
                && el.right - el.left > (anchor.right - anchor.left) * 0.65) {
                continue;
            }
            String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
            String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
            String txt = el.text == null ? "" : el.text.toLowerCase(Locale.ROOT);
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            String combined = (vid + " " + desc + " " + txt).trim();
            String normalizedControl = combined.replace('_', ' ').replace('-', ' ');
            // An empty media slot can be a large unlabeled Compose View or an add_media resource ID.
            // It is an action, never evidence of an attached image.
            if (normalizedControl.contains("add media") || normalizedControl.contains("add image")
                || normalizedControl.contains("add photo") || normalizedControl.contains("attach media")
                || normalizedControl.contains("select image") || normalizedControl.contains("upload image")
                || normalizedControl.contains("upload photo") || normalizedControl.contains("media button")
                || normalizedControl.contains("frames button") || "+".equals(combined)) {
                continue;
            }

            // Skip known non-attachment controls (buttons, labels, modes, toolbar icons, remove X).
            if (!txt.isEmpty() && !combined.contains("jarvis_flow_scene")
                && !txt.contains("1 image") && !txt.contains("1 photo")) {
                continue;
            }
            if (combined.contains("remove") || combined.contains("close") || combined.contains("delete")
                || combined.contains("clear") || combined.contains("back") || combined.contains("more")
                || combined.contains("setting") || combined.contains("generate") || combined.contains("send")
                || combined.contains("submit") || combined.contains("add media") || combined.contains("upload")
                || combined.contains("attach file") || combined.contains("mic") || combined.contains("voice")
                || combined.contains("record") || combined.contains("camera") || combined.contains("download")
                || combined.contains("share") || combined.contains("video") || combined.contains("image mode")
                || combined.contains("photo") && !combined.contains("selected photo") && !combined.contains("1 photo")
                || combined.contains("home") || combined.contains("project") || combined.contains("new")
                || combined.contains("avatar") || combined.contains("profile") || combined.contains("account")
                || combined.contains("logo") || combined.contains("banner") || combined.contains("nano banana")
                || combined.contains("animate photo") || combined.contains("edit video")
                || combined.contains("edit photo") || combined.contains("duration") || combined.contains("aspect")
                || combined.contains("ratio") || combined.contains("output") || combined.contains("veo")
                || combined.contains("picker") || combined.contains("collection")
                || combined.contains("no assets") || combined.contains("nothing here yet")
                || combined.contains("create one")) {
                continue;
            }
            // Reject small toolbar/remove-X icon size (<= 110px wide when clickable ImageButton/Button without preview id).
            boolean explicitPreview = vid.contains("preview") || vid.contains("attached")
                || vid.contains("media") || vid.contains("thumbnail") || vid.contains("frame")
                || vid.contains("selected_image") || vid.contains("reference")
                || desc.contains("attached") || desc.contains("selected") || desc.contains("preview")
                || desc.contains("frame") || desc.contains("jarvis_flow_scene");
            if (!explicitPreview && cls.contains("button") && w <= 130 && h <= 130) {
                continue;
            }
            // Accept ImageView OR unlabeled Jetpack Compose View/ViewGroup/FrameLayout/CardView inside composer!
            boolean imageOrComposePreview = cls.contains("imageview")
                || cls.endsWith(".view") || cls.equals("view")
                || cls.contains("viewgroup") || cls.contains("framelayout")
                || cls.contains("cardview") || cls.contains("surface")
                || cls.contains("composeview") || explicitPreview;
            if (!imageOrComposePreview) {
                continue;
            }
            // Avoid matching empty full-width composer container rows.
            if (screenMaxX > 0 && w >= (int) (screenMaxX * 0.58) && !explicitPreview) {
                continue;
            }
            out.add(el);
        }
        List<UiElementInfo> deduped = deduplicateThumbnailNodes(out);
        // Prefer explicit preview nodes and nodes positioned immediately above/left of prompt field.
        if (hasAnchorBounds && deduped.size() > 1) {
            final int anchorTop = anchor.top;
            final int anchorLeft = anchor.left;
            deduped.sort((a, b) -> {
                boolean aExp = isExplicitPreviewNode(a);
                boolean bExp = isExplicitPreviewNode(b);
                if (aExp != bExp) return aExp ? -1 : 1;
                int aDist = Math.abs(anchorTop - a.bottom) + Math.abs(a.left - anchorLeft) / 2;
                int bDist = Math.abs(anchorTop - b.bottom) + Math.abs(b.left - anchorLeft) / 2;
                return Integer.compare(aDist, bDist);
            });
        }
        return deduped;
    }

    private static boolean isExplicitPreviewNode(UiElementInfo el) {
        if (el == null) return false;
        String vid = el.viewId == null ? "" : el.viewId.toLowerCase(Locale.ROOT);
        String desc = el.contentDesc == null ? "" : el.contentDesc.toLowerCase(Locale.ROOT);
        return vid.contains("preview") || vid.contains("attached") || vid.contains("thumbnail")
            || vid.contains("selected_image") || desc.contains("attached") || desc.contains("selected")
            || desc.contains("preview") || desc.contains("jarvis_flow_scene");
    }

    /** Formats screen bounds as "left,top,right,bottom" for diagnostics. */
    public static String formatElementBounds(UiElementInfo el) {
        if (el == null || el.right <= el.left || el.bottom <= el.top) {
            return "";
        }
        return el.left + "," + el.top + "," + el.right + "," + el.bottom;
    }

    private static String combinedLower(UiElementInfo el) {
        return (el.text + " " + el.hintText + " " + el.contentDesc + " " + el.viewId)
            .toLowerCase(Locale.ROOT);
    }
}

