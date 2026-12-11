package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure Java parser for isolating visible ChatGPT assistant response text from
 * UI chrome, thinking indicators, previous baseline turns, and user prompt bubbles.
 */
public final class ChatGptResponseExtractor {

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
            this.text = text != null ? text.trim() : "";
            this.viewId = viewId != null ? viewId.trim() : "";
            this.className = className != null ? className.trim() : "";
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.clickable = clickable;
            this.insideScrollable = insideScrollable;
        }
    }

    public static final class ExtractionResult {
        public final String assistantText;
        public final boolean pendingOnly;
        public final boolean userPromptOnly;
        public final int totalSegmentsConsidered;
        public final int keptSegments;

        public ExtractionResult(
            String assistantText,
            boolean pendingOnly,
            boolean userPromptOnly,
            int totalSegmentsConsidered,
            int keptSegments
        ) {
            this.assistantText = assistantText != null ? assistantText : "";
            this.pendingOnly = pendingOnly;
            this.userPromptOnly = userPromptOnly;
            this.totalSegmentsConsidered = totalSegmentsConsidered;
            this.keptSegments = keptSegments;
        }
    }

    private static final Set<String> EXACT_CHROME_LABELS = new HashSet<>(Arrays.asList(
        "chatgpt",
        "chatgpt 4o",
        "chatgpt 4o mini",
        "chatgpt o1",
        "chatgpt o3-mini",
        "temporary",
        "temporary chat",
        "new chat",
        "get plus",
        "upgrade",
        "upgrade to plus",
        "ask anything",
        "message",
        "message chatgpt",
        "search",
        "search the web",
        "reason",
        "deep research",
        "create image",
        "canvas",
        "attach",
        "voice",
        "microphone",
        "send",
        "send prompt",
        "send message",
        "stop",
        "stop generating",
        "stop streaming",
        "stop response",
        "scroll to bottom",
        "what can i help with?",
        "how can i help you today?",
        "where should we begin?",
        "copy code",
        "chatgpt can make mistakes. check important info.",
        "chatgpt can make mistakes",
        "check important info.",
        "check important info",
        "memory updated",
        "open navigation drawer",
        "menu",
        "share",
        "copy",
        "copied",
        "copied to clipboard",
        "read aloud",
        "good response",
        "bad response",
        "like",
        "dislike",
        "regenerate",
        "try again",
        "retry",
        "edit",
        "branch in new chat",
        "switch model",
        "model",
        "select text"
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

        List<ResponseSegment> filtered = new ArrayList<>();
        boolean sawPending = false;
        String lastAddedText = "";

        for (ResponseSegment seg : segments) {
            if (seg == null || seg.text.isEmpty()) {
                continue;
            }
            if (composerTopY > 0 && seg.top >= composerTopY) {
                continue;
            }
            if (isPendingPlaceholder(seg.text)) {
                sawPending = true;
                continue;
            }
            if (isUiChrome(seg, screenHeight)) {
                continue;
            }
            if (seg.text.equals(lastAddedText)) {
                continue;
            }
            filtered.add(seg);
            lastAddedText = seg.text;
        }

        if (filtered.isEmpty()) {
            return new ExtractionResult("", sawPending, false, segments.size(), 0);
        }

        Set<String> submittedLines = extractNormalizedLineSet(submittedPrompt, 12);
        String normSubmittedFull = normalizeWhitespace(submittedPrompt);
        String firstPromptLine = extractFirstMeaningfulLine(submittedPrompt);

        int lastPromptIdx = -1;
        int lastUserBubbleIdx = -1;
        boolean sawUserMatch = false;

        for (int i = 0; i < filtered.size(); i++) {
            ResponseSegment seg = filtered.get(i);
            boolean matchesPrompt = isSegmentPartOfPrompt(
                seg.text,
                normSubmittedFull,
                firstPromptLine,
                submittedLines
            );
            if (matchesPrompt) {
                lastPromptIdx = i;
                sawUserMatch = true;
            } else if (isLikelyUserBubble(seg, screenWidth)) {
                lastUserBubbleIdx = i;
                sawUserMatch = true;
            }
        }

        int startAfterIdx = -1;
        if (!normSubmittedFull.isEmpty()) {
            startAfterIdx = lastPromptIdx >= 0 ? lastPromptIdx : lastUserBubbleIdx;
        } else if (lastUserBubbleIdx >= 0) {
            startAfterIdx = lastUserBubbleIdx;
        }

        Set<String> baselineLines = (startAfterIdx < 0)
            ? extractNormalizedLineSet(baselineText, 8)
            : new HashSet<>();

        List<String> keptLines = new ArrayList<>();
        Set<String> seenKept = new LinkedHashSet<>();

        for (int i = startAfterIdx + 1; i < filtered.size(); i++) {
            ResponseSegment seg = filtered.get(i);
            String[] splitLines = seg.text.replace("\r\n", "\n").split("\\n+");
            for (String rawLine : splitLines) {
                String line = rawLine.trim();
                if (line.isEmpty() || isUiChromeText(line, seg.clickable) || isPendingPlaceholder(line)) {
                    continue;
                }
                String normLine = normalizeWhitespace(line);
                if (!submittedLines.isEmpty() && submittedLines.contains(normLine)) {
                    continue;
                }
                if (!baselineLines.isEmpty() && baselineLines.contains(normLine)) {
                    continue;
                }
                if (!normSubmittedFull.isEmpty() && normSubmittedFull.contains(normLine) && normLine.length() >= 18) {
                    continue;
                }
                if (seenKept.add(line)) {
                    keptLines.add(line);
                }
            }
        }

        String joined = joinLines(keptLines).trim();
        if (joined.isEmpty()) {
            return new ExtractionResult(
                "",
                sawPending && !sawUserMatch,
                sawUserMatch && !sawPending,
                segments.size(),
                0
            );
        }

        if (!normSubmittedFull.isEmpty() && normalizeWhitespace(joined).equals(normSubmittedFull)) {
            return new ExtractionResult("", false, true, segments.size(), 0);
        }

        return new ExtractionResult(joined, false, false, segments.size(), keptLines.size());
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

        return joinLines(cleanLines).trim();
    }

    public static boolean isUiChrome(ResponseSegment seg, int screenHeight) {
        if (seg == null || seg.text.isEmpty()) {
            return true;
        }
        String lower = seg.text.toLowerCase(Locale.ROOT).trim();
        if (EXACT_CHROME_LABELS.contains(lower)) {
            return true;
        }
        if (lower.startsWith("chatgpt can make mistakes")) {
            return true;
        }
        if (screenHeight > 0 && !seg.insideScrollable && seg.bottom > 0 && seg.bottom <= screenHeight * 0.12f) {
            if (seg.text.length() <= 28) {
                return true;
            }
        }
        if (seg.clickable && seg.text.length() <= 24 && isShortActionControl(lower)) {
            return true;
        }
        String lowerId = seg.viewId.toLowerCase(Locale.ROOT);
        if (lowerId.contains("toolbar") || lowerId.contains("action_bar") || lowerId.contains("disclaimer")) {
            return seg.text.length() <= 70;
        }
        return false;
    }

    public static boolean isUiChromeText(String text, boolean clickable) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if (EXACT_CHROME_LABELS.contains(lower) || lower.startsWith("chatgpt can make mistakes")) {
            return true;
        }
        if ((lower.startsWith("thought for ") || lower.startsWith("reasoned for ")) && text.trim().length() <= 36) {
            return true;
        }
        return clickable && text.trim().length() <= 24 && isShortActionControl(lower);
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
            || "•".equals(lower);
    }

    static boolean isLikelyUserBubble(ResponseSegment seg, int screenWidth) {
        if (seg == null || seg.clickable || seg.text.length() < 4 || screenWidth <= 0 || seg.right <= seg.left) {
            return false;
        }
        int width = seg.right - seg.left;
        return seg.left >= screenWidth * 0.26f
            && seg.right >= screenWidth * 0.78f
            && width <= screenWidth * 0.76f;
    }

    private static boolean isShortActionControl(String lower) {
        return lower.equals("copy")
            || lower.equals("share")
            || lower.equals("like")
            || lower.equals("dislike")
            || lower.equals("regenerate")
            || lower.equals("retry")
            || lower.equals("edit")
            || lower.equals("read aloud")
            || lower.equals("sources")
            || lower.endsWith(" sources")
            || lower.equals("scroll to bottom");
    }

    private static boolean isSegmentPartOfPrompt(
        String segmentText,
        String normSubmittedFull,
        String firstPromptLine,
        Set<String> submittedLines
    ) {
        if (normSubmittedFull.isEmpty()) {
            return false;
        }
        String normSeg = normalizeWhitespace(segmentText);
        if (normSeg.isEmpty()) {
            return false;
        }
        if (normSeg.equals(normSubmittedFull) || normSubmittedFull.contains(normSeg) && normSeg.length() >= 18) {
            return true;
        }
        if (!firstPromptLine.isEmpty() && segmentText.contains(firstPromptLine)) {
            return true;
        }
        if (!submittedLines.isEmpty()) {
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
