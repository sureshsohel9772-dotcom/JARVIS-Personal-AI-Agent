package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure Java parser for isolating visible ChatGPT assistant response text using
 * parent-child message container boundaries, viewport regions, action-bar anchors,
 * and UI chrome / subscription banner / user-prompt exclusions.
 */
public final class ChatGptResponseExtractor {

    private static final Pattern PAGINATION_PATTERN =
        Pattern.compile("^<?\\s*\\d+\\s*/\\s*\\d+\\s*>?$");

    public static final class ResponseSegment {
        public final String text;
        public final String viewId;
        public final String className;
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;
        public final boolean clickable;
        public final boolean insideScrollable;
        public final int containerId;
        public final int containerLeft;
        public final int containerTop;
        public final int containerRight;
        public final int containerBottom;
        public final boolean fromContentDescription;
        public final boolean insideClickableControl;

        public ResponseSegment(
            String text,
            String viewId,
            String className,
            int left,
            int top,
            int right,
            int bottom,
            boolean clickable,
            boolean insideScrollable
        ) {
            this(
                text,
                viewId,
                className,
                left,
                top,
                right,
                bottom,
                clickable,
                insideScrollable,
                -1,
                0,
                0,
                0,
                0,
                false,
                false
            );
        }

        public ResponseSegment(
            String text,
            String viewId,
            String className,
            int left,
            int top,
            int right,
            int bottom,
            boolean clickable,
            boolean insideScrollable,
            int containerId,
            int containerLeft,
            int containerTop,
            int containerRight,
            int containerBottom,
            boolean fromContentDescription
        ) {
            this(
                text,
                viewId,
                className,
                left,
                top,
                right,
                bottom,
                clickable,
                insideScrollable,
                containerId,
                containerLeft,
                containerTop,
                containerRight,
                containerBottom,
                fromContentDescription,
                false
            );
        }

        public ResponseSegment(
            String text,
            String viewId,
            String className,
            int left,
            int top,
            int right,
            int bottom,
            boolean clickable,
            boolean insideScrollable,
            int containerId,
            int containerLeft,
            int containerTop,
            int containerRight,
            int containerBottom,
            boolean fromContentDescription,
            boolean insideClickableControl
        ) {
            this.text = text != null ? text.trim() : "";
            this.viewId = viewId != null ? viewId.trim() : "";
            this.className = className != null ? className.trim() : "";
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.clickable = clickable;
            this.insideScrollable = insideScrollable;
            this.containerId = containerId;
            this.containerLeft = containerLeft;
            this.containerTop = containerTop;
            this.containerRight = containerRight;
            this.containerBottom = containerBottom;
            this.fromContentDescription = fromContentDescription;
            this.insideClickableControl = insideClickableControl;
        }
    }

    public static final class ExtractionResult {
        public final String assistantText;
        public final boolean pendingOnly;
        public final boolean userPromptOnly;
        public final int totalSegmentsConsidered;
        public final int keptSegments;
        public final boolean limitOrErrorBannerOnly;

        public ExtractionResult(
            String assistantText,
            boolean pendingOnly,
            boolean userPromptOnly,
            int totalSegmentsConsidered,
            int keptSegments
        ) {
            this(
                assistantText,
                pendingOnly,
                userPromptOnly,
                totalSegmentsConsidered,
                keptSegments,
                false
            );
        }

        public ExtractionResult(
            String assistantText,
            boolean pendingOnly,
            boolean userPromptOnly,
            int totalSegmentsConsidered,
            int keptSegments,
            boolean limitOrErrorBannerOnly
        ) {
            this.assistantText = assistantText != null ? assistantText : "";
            this.pendingOnly = pendingOnly;
            this.userPromptOnly = userPromptOnly;
            this.totalSegmentsConsidered = totalSegmentsConsidered;
            this.keptSegments = keptSegments;
            this.limitOrErrorBannerOnly = limitOrErrorBannerOnly;
        }
    }

    private static final class ContainerMeta {
        boolean hasAssistantActionBar = false;
        boolean hasPromoHeadline = false;
        boolean hasLimitOrErrorBanner = false;
        boolean hasLeftAlignedProse = false;
        int nonChromeCount = 0;
        int nonChromeChars = 0;
        int containerLeft = 0;
        int containerRight = 0;
        int minTextLeft = Integer.MAX_VALUE;
        int maxTextRight = 0;
        int firstPromoOrLimitTop = Integer.MAX_VALUE;
        int firstLeftAlignedProseTop = Integer.MAX_VALUE;
        int maxSegmentBottom = 0;
    }

    private static final Set<String> EXACT_CHROME_LABELS = new HashSet<>(Arrays.asList(
        "chatgpt",
        "chatgpt go",
        "chatgpt plus",
        "chatgpt pro",
        "chatgpt 4o",
        "chatgpt 4o mini",
        "chatgpt o1",
        "chatgpt o3",
        "chatgpt o3-mini",
        "chatgpt 4.5",
        "gpt-4o",
        "gpt-4",
        "gpt-5",
        "temporary",
        "temporary chat",
        "new chat",
        "history",
        "library",
        "explore gpts",
        "get plus",
        "get chatgpt plus",
        "upgrade",
        "upgrade to plus",
        "upgrade to chatgpt plus",
        "upgrade to pro",
        "upgrade plan",
        "upgrade your plan",
        "try plus",
        "try chatgpt plus",
        "try go",
        "try chatgpt go",
        "try for free",
        "subscribe",
        "subscribe now",
        "subscribe to plus",
        "subscribe to chatgpt plus",
        "unlock more",
        "unlock gpt-4o",
        "free plan",
        "plus",
        "pro",
        "maybe later",
        "not now",
        "dismiss",
        "learn more",
        "see plans",
        "view plans",
        "continue with free",
        "get the app",
        "ask anything",
        "message",
        "message chatgpt",
        "search",
        "search the web",
        "reason",
        "think",
        "deep research",
        "create image",
        "canvas",
        "attach",
        "attach file",
        "add photos & files",
        "voice",
        "voice mode",
        "use voice",
        "microphone",
        "send",
        "send prompt",
        "send message",
        "stop",
        "stop generating",
        "stop streaming",
        "stop response",
        "scroll to bottom",
        "response ready",
        "response is ready",
        "response complete",
        "response completed",
        "ready for your response",
        "finished generating",
        "what can i help with?",
        "what can i help you with?",
        "how can i help you today?",
        "how can i assist you today?",
        "how can i assist you?",
        "hello! how can i help you today?",
        "hi! how can i help you today?",
        "where should we begin?",
        "copy code",
        "chatgpt can make mistakes. check important info.",
        "chatgpt can make mistakes",
        "check important info.",
        "check important info",
        "memory updated",
        "open navigation drawer",
        "navigation drawer",
        "menu",
        "share",
        "share chat",
        "share link",
        "share response",
        "more actions",
        "more options",
        "more",
        "actions",
        "copy",
        "copy message",
        "copy text",
        "copy response",
        "copy link",
        "copied",
        "copied to clipboard",
        "read aloud",
        "stop reading",
        "listen",
        "good response",
        "bad response",
        "like",
        "dislike",
        "thumbs up",
        "thumbs down",
        "regenerate",
        "try again",
        "retry",
        "switch response",
        "edit",
        "edit message",
        "branch in new chat",
        "report",
        "report message",
        "switch model",
        "model",
        "select model",
        "select text",
        "context window full",
        "the context window is full",
        "conversation context window full",
        "show chat limit details",
        "hide chat limit details",
        "chat limit details",
        "context limit reached",
        "conversation limit reached",
        "message limit reached",
        "chat limit reached",
        "limit reached",
        "start a new chat",
        "start new chat",
        "start a new chat to continue",
        "open a new chat",
        "something went wrong",
        "network error",
        "tap to retry",
        "error in body stream",
        "unable to load",
        "request timed out",
        "details",
        "show details",
        "hide details",
        "view details",
        "close",
        "expand",
        "collapse"
    ));

    private static final Set<String> ASSISTANT_ACTION_BAR_LABELS = new HashSet<>(Arrays.asList(
        "copy",
        "copy message",
        "copy response",
        "read aloud",
        "good response",
        "bad response",
        "thumbs up",
        "thumbs down",
        "regenerate",
        "try again",
        "share",
        "share response",
        "share link",
        "more actions",
        "more options",
        "switch response"
    ));

    private ChatGptResponseExtractor() {
    }

    public static ExtractionResult extractAssistantResponse(
        List<ResponseSegment> segments,
        String baselineText,
        String submittedPrompt,
        int screenWidth,
        int screenHeight,
        int composerTopY
    ) {
        if (segments == null || segments.isEmpty()) {
            return new ExtractionResult("", false, false, 0, 0);
        }

        // First pass: build container metadata from all segments inside the tree.
        Map<Integer, ContainerMeta> containerMap = new HashMap<>();
        List<Integer> containerOrder = new ArrayList<>();
        boolean sawLimitOrErrorBanner = false;

        for (ResponseSegment seg : segments) {
            if (seg == null || seg.text.isEmpty()) {
                continue;
            }
            String lower = seg.text.toLowerCase(Locale.ROOT).trim();
            if (isContextOrLimitBanner(lower)) {
                sawLimitOrErrorBanner = true;
            }
            if (seg.containerId < 0) {
                continue;
            }
            ContainerMeta meta = containerMap.get(seg.containerId);
            if (meta == null) {
                meta = new ContainerMeta();
                containerMap.put(seg.containerId, meta);
                containerOrder.add(seg.containerId);
            }
            if (seg.containerRight > seg.containerLeft) {
                meta.containerLeft = seg.containerLeft;
                meta.containerRight = seg.containerRight;
            }
            if (isAssistantActionSignal(lower)) {
                meta.hasAssistantActionBar = true;
            }
            if (isSubscriptionOrUpgradeBanner(lower)) {
                meta.hasPromoHeadline = true;
                if (seg.top > 0) {
                    meta.firstPromoOrLimitTop = Math.min(meta.firstPromoOrLimitTop, seg.top);
                }
            }
            if (isContextOrLimitBanner(lower)) {
                meta.hasLimitOrErrorBanner = true;
                if (seg.top > 0) {
                    meta.firstPromoOrLimitTop = Math.min(meta.firstPromoOrLimitTop, seg.top);
                }
            }
            if (seg.bottom > meta.maxSegmentBottom) {
                meta.maxSegmentBottom = seg.bottom;
            }
            if (!isPendingPlaceholder(seg.text) && !isUiChrome(seg, screenHeight)) {
                meta.nonChromeCount++;
                meta.nonChromeChars += seg.text.length();
                if (seg.right > seg.left) {
                    if (seg.left < meta.minTextLeft) {
                        meta.minTextLeft = seg.left;
                    }
                    if (seg.right > meta.maxTextRight) {
                        meta.maxTextRight = seg.right;
                    }
                }
                boolean inBodyRegion = seg.insideScrollable
                    || (screenHeight > 0 && seg.top >= screenHeight * 0.10f
                        && (composerTopY <= 0 || seg.bottom <= composerTopY));
                if (inBodyRegion && screenWidth > 0
                    && seg.left >= 0 && seg.left <= screenWidth * 0.18f
                    && seg.right > seg.left
                    && seg.text.length() >= 12) {
                    meta.hasLeftAlignedProse = true;
                    if (seg.top > 0) {
                        meta.firstLeftAlignedProseTop = Math.min(meta.firstLeftAlignedProseTop, seg.top);
                    }
                }
            }
        }

        // Associate an immediately following action-bar sibling container with its left-aligned prose turn.
        for (int idx = 0; idx < containerOrder.size() - 1; idx++) {
            ContainerMeta curr = containerMap.get(containerOrder.get(idx));
            ContainerMeta next = containerMap.get(containerOrder.get(idx + 1));
            if (curr != null && next != null
                && !curr.hasAssistantActionBar
                && curr.hasLeftAlignedProse
                && !curr.hasPromoHeadline
                && !curr.hasLimitOrErrorBanner
                && next.hasAssistantActionBar
                && next.nonChromeCount == 0) {
                curr.hasAssistantActionBar = true;
            }
        }

        // Filter out composer, top navigation, promo/limit cards, action bars, and duplicate chrome.
        List<ResponseSegment> filtered = new ArrayList<>();
        boolean sawPending = false;
        String lastAddedText = "";

        for (ResponseSegment seg : segments) {
            if (seg == null || seg.text.isEmpty()) {
                continue;
            }
            if (composerTopY > 0 && seg.top >= composerTopY - 6) {
                continue;
            }
            if (!seg.insideScrollable && screenHeight > 0
                && seg.top >= screenHeight * 0.84f && seg.text.length() <= 100) {
                continue;
            }
            if (isPendingPlaceholder(seg.text)) {
                sawPending = true;
                continue;
            }
            if (isUiChrome(seg, screenHeight)) {
                continue;
            }
            if (seg.containerId >= 0) {
                ContainerMeta meta = containerMap.get(seg.containerId);
                if (meta != null && (meta.hasPromoHeadline || meta.hasLimitOrErrorBanner)
                    && !meta.hasAssistantActionBar
                    && meta.nonChromeChars <= 450) {
                    boolean insideInsetBannerCard = meta.containerRight > meta.containerLeft
                        && screenWidth > 0
                        && (meta.containerRight - meta.containerLeft) < screenWidth * 0.94f;
                    boolean atOrBelowBannerHeadline = meta.firstPromoOrLimitTop == Integer.MAX_VALUE
                        || seg.top >= meta.firstPromoOrLimitTop - 20;
                    if (insideInsetBannerCard || atOrBelowBannerHeadline || (meta.nonChromeCount <= 2 && !meta.hasLeftAlignedProse)) {
                        continue;
                    }
                }
            }
            if (seg.text.equals(lastAddedText)) {
                continue;
            }
            filtered.add(seg);
            lastAddedText = seg.text;
        }

        if (filtered.isEmpty()) {
            return new ExtractionResult(
                "",
                sawPending,
                false,
                segments.size(),
                0,
                sawLimitOrErrorBanner && !sawPending
            );
        }

        // Second pass: isolate the last user turn / prompt bubble and take assistant output after it.
        Set<String> submittedLines = extractNormalizedLineSet(submittedPrompt, 12);
        String normSubmittedFull = normalizeWhitespace(submittedPrompt);
        String firstPromptLine = extractFirstMeaningfulLine(submittedPrompt);

        int lastPromptIdx = -1;
        int lastUserBubbleIdx = -1;
        Set<Integer> userContainerIds = new HashSet<>();
        boolean sawUserMatch = false;
        boolean sawAssistantProseOrAction = false;

        for (int i = 0; i < filtered.size(); i++) {
            ResponseSegment seg = filtered.get(i);
            ContainerMeta meta = seg.containerId >= 0 ? containerMap.get(seg.containerId) : null;
            boolean inAssistantActionContainer = meta != null && meta.hasAssistantActionBar;
            boolean leftAlignedProse = screenWidth > 0 && seg.left >= 0 && seg.left <= screenWidth * 0.18f;

            boolean matchesPrompt = isSegmentPartOfPrompt(
                seg.text,
                normSubmittedFull,
                firstPromptLine,
                submittedLines,
                inAssistantActionContainer || leftAlignedProse
            );
            if (matchesPrompt) {
                lastPromptIdx = i;
                sawUserMatch = true;
                if (seg.containerId >= 0
                    && (meta == null || (!meta.hasAssistantActionBar && !meta.hasLeftAlignedProse))) {
                    userContainerIds.add(seg.containerId);
                }
            } else if (isLikelyUserBubble(seg, screenWidth, meta)) {
                boolean plausibleLaterPrompt = !sawAssistantProseOrAction
                    || seg.text.length() >= 12
                    || (screenHeight > 0 && seg.top < screenHeight * 0.72f);
                if (plausibleLaterPrompt) {
                    lastUserBubbleIdx = i;
                    sawUserMatch = true;
                    if (seg.containerId >= 0
                        && (meta == null || (!meta.hasAssistantActionBar && !meta.hasLeftAlignedProse))) {
                        userContainerIds.add(seg.containerId);
                    }
                }
            } else if (inAssistantActionContainer || (leftAlignedProse && seg.text.length() >= 12)) {
                sawAssistantProseOrAction = true;
            }
        }

        int startAfterIdx = -1;
        if (!normSubmittedFull.isEmpty()) {
            startAfterIdx = lastPromptIdx >= 0 ? lastPromptIdx : lastUserBubbleIdx;
        } else if (lastUserBubbleIdx >= 0) {
            startAfterIdx = lastUserBubbleIdx;
        }

        int startAfterTop = (startAfterIdx >= 0 && startAfterIdx < filtered.size())
            ? filtered.get(startAfterIdx).bottom
            : -1;
        int lastAssistantActionContainerId = -1;
        for (int cid : containerOrder) {
            if (!userContainerIds.contains(cid)) {
                ContainerMeta meta = containerMap.get(cid);
                if (meta != null && meta.hasAssistantActionBar
                    && (startAfterTop < 0 || meta.maxSegmentBottom == 0 || meta.maxSegmentBottom >= startAfterTop)
                    && cid > lastAssistantActionContainerId) {
                    lastAssistantActionContainerId = cid;
                }
            }
        }

        Set<String> baselineLines = (startAfterIdx < 0)
            ? extractNormalizedLineSet(baselineText, 8)
            : new HashSet<>();

        List<String> keptLines = new ArrayList<>();
        Set<String> seenKept = new LinkedHashSet<>();
        boolean anyKeptFromAssistantActionContainer = false;

        for (int i = startAfterIdx + 1; i < filtered.size(); i++) {
            ResponseSegment seg = filtered.get(i);
            ContainerMeta segMeta = seg.containerId >= 0 ? containerMap.get(seg.containerId) : null;
            boolean keepLeftAlignedFromComposite = screenWidth > 0
                && seg.left >= 0
                && seg.left <= screenWidth * 0.18f
                && !isLikelyUserBubble(seg, screenWidth, null)
                && !isSegmentPartOfPrompt(seg.text, normSubmittedFull, firstPromptLine, submittedLines, true);
            if (seg.containerId >= 0
                && userContainerIds.contains(seg.containerId)
                && !keepLeftAlignedFromComposite) {
                continue;
            }
            if (lastAssistantActionContainerId >= 0 && seg.containerId > lastAssistantActionContainerId) {
                if (segMeta != null
                    && !segMeta.hasAssistantActionBar
                    && (!segMeta.hasLeftAlignedProse || segMeta.nonChromeChars < 12)
                    && segMeta.nonChromeChars <= 180
                    && !looksLikeGeneratedPromptLine(seg.text)) {
                    continue;
                }
            }
            String[] splitLines = seg.text.replace("\r\n", "\n").split("\\n+");
            for (String rawLine : splitLines) {
                String line = rawLine.trim();
                if (line.isEmpty()
                    || isUiChromeText(line, seg.clickable || seg.insideClickableControl)
                    || isPendingPlaceholder(line)) {
                    continue;
                }
                String normLine = normalizeWhitespace(line);
                if (!submittedLines.isEmpty() && submittedLines.contains(normLine)) {
                    continue;
                }
                if (!baselineLines.isEmpty() && baselineLines.contains(normLine)) {
                    continue;
                }
                if (!normSubmittedFull.isEmpty()
                    && normSubmittedFull.contains(normLine)
                    && normLine.length() >= 18) {
                    continue;
                }
                if (isStructuralJsonLine(line) || seenKept.add(line)) {
                    keptLines.add(line);
                    if (segMeta != null && segMeta.hasAssistantActionBar) {
                        anyKeptFromAssistantActionContainer = true;
                    }
                }
            }
        }

        String joined = joinLines(keptLines).trim();

        // ChatGPT Android can expose the assistant message and its action bar as separate
        // Accessibility containers. If the strict action-bar association rejects the answer,
        // make one conservative geometry-based pass after the exact submitted prompt.
        if ((joined.isEmpty() || isOnlyUiChrome(joined)) && sawUserMatch && startAfterIdx >= 0) {
            String fallback = extractLeftAlignedAssistantFallback(
                filtered,
                startAfterIdx,
                userContainerIds,
                normSubmittedFull,
                firstPromptLine,
                submittedLines,
                screenWidth,
                screenHeight,
                composerTopY
            );
            if (!fallback.isEmpty() && !isOnlyUiChrome(fallback)) {
                int fallbackLineCount = fallback.split("\\n+").length;
                return new ExtractionResult(
                    fallback,
                    false,
                    false,
                    segments.size(),
                    fallbackLineCount,
                    false
                );
            }
        }

        boolean unconfidentStrayToken = !anyKeptFromAssistantActionContainer
            && !sawUserMatch
            && keptLines.size() <= 1
            && joined.length() < 10
            && !joined.contains(" ");
        if (joined.isEmpty() || isOnlyUiChrome(joined) || unconfidentStrayToken) {
            return new ExtractionResult(
                "",
                sawPending && !sawUserMatch,
                sawUserMatch && !sawPending,
                segments.size(),
                0,
                sawLimitOrErrorBanner && !sawPending && !sawUserMatch
            );
        }

        if (!normSubmittedFull.isEmpty() && normalizeWhitespace(joined).equals(normSubmittedFull)) {
            return new ExtractionResult("", false, true, segments.size(), 0, false);
        }

        return new ExtractionResult(joined, false, false, segments.size(), keptLines.size(), false);
    }

    private static String extractLeftAlignedAssistantFallback(
        List<ResponseSegment> filtered,
        int startAfterIdx,
        Set<Integer> userContainerIds,
        String normSubmittedFull,
        String firstPromptLine,
        Set<String> submittedLines,
        int screenWidth,
        int screenHeight,
        int composerTopY
    ) {
        if (filtered == null || startAfterIdx < 0 || startAfterIdx >= filtered.size()) {
            return "";
        }

        List<String> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int promptBottom = filtered.get(startAfterIdx).bottom;

        for (int i = startAfterIdx + 1; i < filtered.size(); i++) {
            ResponseSegment seg = filtered.get(i);
            if (seg == null || seg.text.isEmpty()
                || (seg.containerId >= 0 && userContainerIds.contains(seg.containerId))) {
                continue;
            }
            if (composerTopY > 0 && seg.top >= composerTopY - 6) {
                continue;
            }
            if (promptBottom > 0 && seg.bottom <= promptBottom) {
                continue;
            }
            // User bubbles are right-aligned; assistant prose is left-aligned in ChatGPT.
            if (screenWidth > 0 && (seg.left < 0 || seg.left > screenWidth * 0.35f)) {
                continue;
            }
            if (!seg.insideScrollable && screenHeight > 0 && seg.top < screenHeight * 0.08f) {
                continue;
            }
            if (seg.clickable || seg.insideClickableControl
                || isUiChrome(seg, screenHeight)
                || isPendingPlaceholder(seg.text)
                || isSegmentPartOfPrompt(
                    seg.text,
                    normSubmittedFull,
                    firstPromptLine,
                    submittedLines,
                    false
                )) {
                continue;
            }

            for (String rawLine : seg.text.replace("\\r\\n", "\\n").split("\\n+")) {
                String line = rawLine.trim();
                if (line.isEmpty() || isUiChromeText(line, false) || isPendingPlaceholder(line)) {
                    continue;
                }
                String normalized = normalizeWhitespace(line);
                if (submittedLines.contains(normalized)
                    || (!normSubmittedFull.isEmpty() && normSubmittedFull.contains(normalized)
                        && normalized.length() >= 18)) {
                    continue;
                }
                if (seen.add(line)) {
                    lines.add(line);
                }
            }
        }
        return joinLines(lines).trim();
    }

    public static String extractAssistantResponseFromFlatText(
        String rawCaptured,
        String baselineText,
        String submittedPrompt
    ) {
        if (rawCaptured == null || rawCaptured.trim().isEmpty()) {
            return "";
        }
        String candidate = rawCaptured.replace("\r\n", "\n").trim();

        if (baselineText != null && !baselineText.trim().isEmpty()) {
            String base = baselineText.replace("\r\n", "\n").trim();
            if (candidate.startsWith(base)) {
                candidate = candidate.substring(base.length()).trim();
            }
        }

        String trimmedPrompt = submittedPrompt != null
            ? submittedPrompt.replace("\r\n", "\n").trim()
            : "";
        if (!trimmedPrompt.isEmpty()) {
            int exactPromptIdx = candidate.lastIndexOf(trimmedPrompt);
            if (exactPromptIdx >= 0) {
                candidate = candidate.substring(exactPromptIdx + trimmedPrompt.length()).trim();
            } else {
                String firstLine = extractFirstMeaningfulLine(trimmedPrompt);
                if (!firstLine.isEmpty()) {
                    int firstIdx = candidate.indexOf(firstLine);
                    if (firstIdx >= 0) {
                        candidate = candidate.substring(firstIdx + firstLine.length()).trim();
                    }
                }
            }
        }

        Set<String> submittedLines = extractNormalizedLineSet(trimmedPrompt, 12);
        Set<String> baselineLines = extractNormalizedLineSet(baselineText, 12);
        List<String> cleanLines = new ArrayList<>();

        for (String rawLine : candidate.split("\\n+")) {
            String line = rawLine.trim();
            if (line.isEmpty() || isUiChromeText(line, false) || isPendingPlaceholder(line)) {
                continue;
            }
            String normLine = normalizeWhitespace(line);
            if (!submittedLines.isEmpty() && submittedLines.contains(normLine)) {
                continue;
            }
            if (!baselineLines.isEmpty() && baselineLines.contains(normLine)
                && !looksLikeGeneratedPromptLine(line)) {
                continue;
            }
            cleanLines.add(line);
        }

        String joined = joinLines(cleanLines).trim();
        return isOnlyUiChrome(joined) ? "" : joined;
    }

    public static boolean isOnlyUiChrome(String text) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        String[] lines = text.replace("\r\n", "\n").split("\\n+");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (!line.isEmpty() && !isUiChromeText(line, false) && !isPendingPlaceholder(line)) {
                return false;
            }
        }
        return true;
    }

    public static boolean isKnownUiChromeLabel(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        String trimmed = text.trim();
        String lower = stripTrailingChromePunctuation(trimmed.toLowerCase(Locale.ROOT));
        return EXACT_CHROME_LABELS.contains(lower)
            || isSubscriptionOrUpgradeBanner(lower)
            || isContextOrLimitBanner(lower)
            || isShortActionControl(lower)
            || isPaginationCounter(trimmed);
    }

    public static boolean isUiChrome(ResponseSegment seg, int screenHeight) {
        if (seg == null || seg.text.isEmpty()) {
            return true;
        }
        String trimmed = seg.text.trim();
        String lower = stripTrailingChromePunctuation(trimmed.toLowerCase(Locale.ROOT));
        if (isUiChromeText(trimmed, seg.clickable || seg.insideClickableControl)) {
            return true;
        }
        if (screenHeight > 0 && !seg.insideScrollable && seg.bottom > 0) {
            if (seg.bottom <= screenHeight * 0.10f && trimmed.length() <= 45) {
                return true;
            }
            if (seg.bottom <= screenHeight * 0.14f
                && (seg.clickable || seg.insideClickableControl || trimmed.length() <= 20)) {
                return true;
            }
        }
        String lowerId = seg.viewId.toLowerCase(Locale.ROOT);
        if (lowerId.contains("toolbar")
            || lowerId.contains("top_bar")
            || lowerId.contains("app_bar")
            || lowerId.contains("action_bar")
            || lowerId.contains("nav")
            || lowerId.contains("drawer")
            || lowerId.contains("sidebar")
            || lowerId.contains("composer")
            || lowerId.contains("input_bar")
            || lowerId.contains("footer")
            || lowerId.contains("disclaimer")
            || lowerId.contains("upsell")
            || lowerId.contains("paywall")
            || lowerId.contains("promo")
            || lowerId.contains("subscription")
            || lowerId.contains("banner")
            || lowerId.contains("limit")
            || lowerId.contains("warning")
            || lowerId.contains("error")) {
            return trimmed.length() <= 180;
        }
        // Short label directly inside a clickable UI control (never multi-line assistant prose)
        if (seg.insideClickableControl && trimmed.length() <= 60 && !trimmed.contains("\n")) {
            return true;
        }
        return (seg.clickable || seg.insideClickableControl)
            && trimmed.length() <= 45
            && isShortActionControl(lower);
    }

    public static boolean isUiChromeText(String text, boolean clickable) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        String trimmed = text.trim();
        String lower = stripTrailingChromePunctuation(trimmed.toLowerCase(Locale.ROOT));
        if (EXACT_CHROME_LABELS.contains(lower)) {
            return true;
        }
        if (lower.startsWith("chatgpt can make mistakes")) {
            return true;
        }
        if (isSubscriptionOrUpgradeBanner(lower) || isContextOrLimitBanner(lower)) {
            return true;
        }
        if (isPaginationCounter(trimmed)) {
            return true;
        }
        if ((lower.startsWith("thought for ") || lower.startsWith("reasoned for ")) && trimmed.length() <= 40) {
            return true;
        }
        if ((lower.contains("more actions") || lower.contains("more options")) && trimmed.length() <= 60) {
            return true;
        }
        return clickable && trimmed.length() <= 45 && isShortActionControl(lower);
    }

    private static String stripTrailingChromePunctuation(String lower) {
        String s = lower.trim();
        while (!s.isEmpty()) {
            char last = s.charAt(s.length() - 1);
            if (last == '.' || last == '…' || last == ':' || last == ',' || last == '!') {
                s = s.substring(0, s.length() - 1).trim();
            } else {
                break;
            }
        }
        return s;
    }

    static boolean isContextOrLimitBanner(String lower) {
        if (lower == null || lower.isEmpty() || lower.length() > 240) {
            return false;
        }
        if (lower.equals("context window full")
            || lower.equals("the context window is full")
            || lower.equals("conversation context window full")
            || lower.equals("show chat limit details")
            || lower.equals("hide chat limit details")
            || lower.equals("chat limit details")
            || lower.equals("context limit reached")
            || lower.equals("conversation limit reached")
            || lower.equals("message limit reached")
            || lower.equals("chat limit reached")
            || lower.equals("limit reached")
            || lower.equals("start a new chat")
            || lower.equals("start new chat")
            || lower.equals("start a new chat to continue")
            || lower.equals("open a new chat")
            || lower.equals("something went wrong")
            || lower.equals("network error")
            || lower.equals("tap to retry")
            || lower.equals("error in body stream")
            || lower.equals("unable to load")
            || lower.equals("request timed out")) {
            return true;
        }
        if (lower.contains("context window full")
            || lower.contains("context window is full")
            || lower.contains("show chat limit details")
            || lower.contains("hide chat limit details")
            || lower.contains("chat limit details")
            || lower.contains("maximum length for this conversation")
            || lower.contains("reached its maximum length")
            || lower.contains("conversation is too long")
            || lower.contains("this chat is too long")
            || lower.contains("context limit reached")
            || lower.contains("conversation limit reached")
            || lower.contains("chat limit reached")
            || lower.contains("message limit reached")
            || lower.contains("start a new chat to continue")
            || lower.contains("error in body stream")) {
            return true;
        }
        if (lower.length() <= 140 && (
            lower.contains("something went wrong")
                || lower.contains("there was an error generating a response")
                || lower.contains("network error")
                || lower.contains("unable to load conversation")
                || (lower.contains("you've reached your") && lower.contains("limit"))
        )) {
            return true;
        }
        return false;
    }

    static boolean isSubscriptionOrUpgradeBanner(String lower) {
        if (lower == null || lower.isEmpty() || lower.length() > 220) {
            return false;
        }
        if (lower.equals("get plus")
            || lower.equals("get chatgpt plus")
            || lower.equals("upgrade")
            || lower.equals("upgrade to plus")
            || lower.equals("upgrade to chatgpt plus")
            || lower.equals("upgrade to chatgpt go")
            || lower.equals("upgrade to pro")
            || lower.equals("upgrade plan")
            || lower.equals("upgrade your plan")
            || lower.equals("try plus")
            || lower.equals("try chatgpt plus")
            || lower.equals("try chatgpt go")
            || lower.equals("subscribe")
            || lower.equals("subscribe now")
            || lower.equals("subscribe to plus")
            || lower.equals("subscribe to chatgpt plus")
            || lower.equals("subscribe to chatgpt go")
            || lower.equals("unlock more")
            || lower.equals("unlock gpt-4o")
            || lower.equals("free plan")
            || lower.equals("see plans")
            || lower.equals("view plans")
            || lower.equals("continue with free")
            || lower.equals("claim free")
            || lower.equals("free trial")) {
            return true;
        }
        if (lower.contains("upgrade to plus")
            || lower.contains("upgrade to chatgpt")
            || lower.contains("get chatgpt plus")
            || lower.contains("subscribe to chatgpt")
            || lower.contains("subscribe to plus")
            || lower.contains("try chatgpt plus")
            || lower.contains("try chatgpt go")
            || lower.contains("unlock chatgpt")
            || lower.contains("upgrade your plan")
            || lower.contains("you've hit the free plan limit")
            || lower.contains("free plan limit")
            || lower.contains("you've reached your")
            || lower.contains("usage limit")
            || lower.contains("upgrade for higher limits")
            || lower.contains("get higher limits")
            || (lower.contains("responses with gpt-") && lower.contains("limit"))
            || (lower.contains("resets after") && lower.contains("limit"))) {
            return true;
        }
        return lower.length() <= 100 && (
            lower.startsWith("upgrade to ")
                || lower.startsWith("subscribe to ")
                || lower.startsWith("get plus")
                || lower.startsWith("try plus")
                || lower.startsWith("unlock ")
        );
    }

    private static boolean isPaginationCounter(String trimmed) {
        return trimmed.length() <= 16 && PAGINATION_PATTERN.matcher(trimmed).matches();
    }

    public static boolean isPendingPlaceholder(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) {
            return false;
        }
        return "thinking".equals(lower)
            || "thinking...".equals(lower)
            || "thinking…".equals(lower)
            || "reasoning".equals(lower)
            || "reasoning...".equals(lower)
            || "searching the web".equals(lower)
            || "searching the web...".equals(lower)
            || "searching...".equals(lower)
            || "analyzing...".equals(lower)
            || "creating image...".equals(lower)
            || "generating...".equals(lower)
            || "...".equals(lower)
            || "…".equals(lower)
            || "•".equals(lower);
    }

    static boolean isLikelyUserBubble(ResponseSegment seg, int screenWidth) {
        return isLikelyUserBubble(seg, screenWidth, null);
    }

    static boolean isLikelyUserBubble(ResponseSegment seg, int screenWidth, ContainerMeta meta) {
        if (seg == null
            || seg.clickable
            || !seg.insideScrollable
            || seg.text.length() < 4
            || screenWidth <= 0) {
            return false;
        }
        // ChatGPT may expose a user message body inside a clickable/long-press
        // wrapper (for example, to show Copy). The wrapper must not hide the
        // right-aligned geometry that identifies the message as a user turn.
        if (meta != null) {
            if (meta.hasAssistantActionBar) {
                return false;
            }
            if ((meta.hasPromoHeadline || meta.hasLimitOrErrorBanner)
                && (!meta.hasLeftAlignedProse
                    || meta.firstPromoOrLimitTop == Integer.MAX_VALUE
                    || seg.top >= meta.firstPromoOrLimitTop - 20)) {
                return false;
            }
        }
        String lower = seg.text.toLowerCase(Locale.ROOT);
        if (isKnownUiChromeLabel(seg.text)
            || isSubscriptionOrUpgradeBanner(lower)
            || isContextOrLimitBanner(lower)) {
            return false;
        }
        // If this container has an assistant action bar or earlier left-aligned prose above this segment, it is not a user bubble.
        if (meta != null && meta.minTextLeft != Integer.MAX_VALUE && meta.minTextLeft <= screenWidth * 0.18f) {
            if (meta.hasAssistantActionBar
                || meta.firstLeftAlignedProseTop == Integer.MAX_VALUE
                || seg.top >= meta.firstLeftAlignedProseTop) {
                return false;
            }
        }
        if (seg.right <= seg.left) {
            return false;
        }
        if (seg.left <= screenWidth * 0.18f) {
            return false;
        }
        int width = seg.right - seg.left;
        float midPoint = (seg.left + seg.right) * 0.5f;
        return seg.left >= screenWidth * 0.22f
            && seg.right >= screenWidth * 0.78f
            && midPoint >= screenWidth * 0.54f
            && width <= screenWidth * 0.78f;
    }

    private static boolean isAssistantActionSignal(String lower) {
        String clean = stripTrailingChromePunctuation(lower);
        // "Copy" and generic overflow/share controls are also present on user messages
        // in the ChatGPT Android UI. They must never establish assistant ownership.
        // Use controls specific to assistant responses as the ownership signal.
        return clean.equals("read aloud")
            || clean.equals("good response")
            || clean.equals("bad response")
            || clean.equals("thumbs up")
            || clean.equals("thumbs down")
            || clean.equals("regenerate")
            || clean.equals("try again")
            || clean.equals("switch response")
            || clean.equals("share response");
    }

    private static boolean isShortActionControl(String lower) {
        String clean = stripTrailingChromePunctuation(lower);
        return clean.equals("copy")
            || clean.equals("copy code")
            || clean.equals("copy message")
            || clean.equals("copy response")
            || clean.equals("copy text")
            || clean.equals("copy link")
            || clean.equals("share")
            || clean.equals("share chat")
            || clean.equals("share link")
            || clean.equals("share response")
            || clean.contains("more actions")
            || clean.contains("more options")
            || clean.equals("more")
            || clean.equals("actions")
            || clean.equals("like")
            || clean.equals("dislike")
            || clean.equals("thumbs up")
            || clean.equals("thumbs down")
            || clean.equals("good response")
            || clean.equals("bad response")
            || clean.equals("regenerate")
            || clean.equals("regenerate response")
            || clean.equals("try again")
            || clean.equals("retry")
            || clean.equals("edit")
            || clean.equals("edit message")
            || clean.equals("read aloud")
            || clean.equals("read aloud message")
            || clean.equals("stop reading")
            || clean.equals("sources")
            || clean.endsWith(" sources")
            || clean.equals("scroll to bottom")
            || clean.equals("upgrade")
            || clean.equals("get plus")
            || clean.equals("subscribe")
            || clean.equals("dismiss")
            || clean.equals("not now")
            || clean.equals("maybe later")
            || clean.equals("show chat limit details")
            || clean.equals("hide chat limit details")
            || clean.equals("chat limit details")
            || clean.equals("show details")
            || clean.equals("hide details")
            || clean.equals("view details")
            || clean.equals("details")
            || clean.equals("start a new chat")
            || clean.equals("open a new chat")
            || clean.equals("close")
            || clean.equals("expand")
            || clean.equals("collapse")
            || clean.equals("download");
    }

    private static boolean isSegmentPartOfPrompt(
        String segmentText,
        String normSubmittedFull,
        String firstPromptLine,
        Set<String> submittedLines,
        boolean inAssistantActionContainer
    ) {
        if (normSubmittedFull.isEmpty()) {
            return false;
        }
        String normSeg = normalizeWhitespace(segmentText);
        if (normSeg.isEmpty()) {
            return false;
        }
        if (normSeg.equals(normSubmittedFull)
            || (normSubmittedFull.contains(normSeg) && normSeg.length() >= 18)) {
            return true;
        }
        if (!inAssistantActionContainer
            && !firstPromptLine.isEmpty()
            && segmentText.contains(firstPromptLine)
            && (normSeg.startsWith(normalizeWhitespace(firstPromptLine))
                || normSeg.length() <= normSubmittedFull.length() * 1.35 + 40)) {
            return true;
        }
        if (!inAssistantActionContainer && !submittedLines.isEmpty()) {
            int matchedLineCount = 0;
            String[] lines = segmentText.replace("\r\n", "\n").split("\\n+");
            for (String line : lines) {
                if (submittedLines.contains(normalizeWhitespace(line))) {
                    matchedLineCount++;
                }
            }
            if (matchedLineCount > 0 && matchedLineCount >= Math.max(1, lines.length / 2)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeGeneratedPromptLine(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.contains("scene ") || lower.contains("16:9") || lower.contains("infographic");
    }

    private static Set<String> extractNormalizedLineSet(String text, int minLength) {
        Set<String> set = new HashSet<>();
        if (text == null || text.trim().isEmpty()) {
            return set;
        }
        for (String raw : text.replace("\r\n", "\n").split("\\n+")) {
            String norm = normalizeWhitespace(raw);
            if (norm.length() >= minLength) {
                set.add(norm);
            }
        }
        return set;
    }

    private static String extractFirstMeaningfulLine(String text) {
        if (text == null || text.trim().isEmpty()) {
            return "";
        }
        String fallback = "";
        for (String line : text.replace("\r\n", "\n").split("\\n+")) {
            String trimmed = line.trim();
            if (trimmed.length() >= 16) {
                return trimmed;
            }
            if (fallback.isEmpty() && trimmed.length() >= 8) {
                fallback = trimmed;
            }
        }
        return fallback;
    }

    static boolean isStructuralJsonLine(String trimmed) {
        if (trimmed == null) {
            return false;
        }
        String t = trimmed.trim();
        return t.equals("{")
            || t.equals("}")
            || t.equals("},")
            || t.equals("[")
            || t.equals("]")
            || t.equals("],")
            || t.equals("```")
            || t.equals("```json");
    }

    private static String normalizeWhitespace(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r\n", "\n").trim().replaceAll("\\s+", " ");
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            if (l == null || l.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(l);
        }
        return sb.toString();
    }
}
