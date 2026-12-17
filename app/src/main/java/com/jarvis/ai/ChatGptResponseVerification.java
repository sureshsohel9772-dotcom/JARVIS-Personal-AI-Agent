package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure Java helpers for ChatGPT full-response stitching, movement signature tracking,
 * JSON closing verification, and scene-prompt completeness validation.
 */
public final class ChatGptResponseVerification {

    public enum JsonState {
        NOT_JSON,
        COMPLETE_JSON,
        TRUNCATED_JSON
    }

    private static final Pattern SCENE_NUMBER_PATTERN = Pattern.compile(
        "(?i)\\b(?:scene|सीन)\\s*#?\\s*(\\d+)\\b"
    );
    private static final Pattern JSON_SCENE_FIELD_PATTERN = Pattern.compile(
        "(?i)\"(?:scene|sceneNumber|scene_number|sceneId|scene_id)\"\\s*:\\s*(\\d+)"
    );
    private static final Pattern LEADING_NUMBERED_PROMPT_PATTERN = Pattern.compile(
        "^\\s*(?:Scene\\s+)?(\\d{1,2})[\\).:\\-]\\s+\\S+"
    );

    private ChatGptResponseVerification() {
    }

    /**
     * Merges consecutive scrolled viewport captures using suffix-prefix overlap alignment
     * instead of global line deduplication so repeated JSON braces/brackets are preserved.
     */
    public static String mergeResponseParts(String earlierText, String latestText) {
        String earlier = earlierText != null ? earlierText.trim() : "";
        String latest = latestText != null ? latestText.trim() : "";
        if (earlier.isEmpty()) {
            return latest;
        }
        if (latest.isEmpty()) {
            return earlier;
        }
        if (latest.contains(earlier)) {
            return latest;
        }
        if (earlier.contains(latest)) {
            return earlier;
        }

        List<String> earlierLines = splitNonEmptyLines(earlier);
        List<String> latestLines = splitNonEmptyLines(latest);
        if (earlierLines.isEmpty()) {
            return latest;
        }
        if (latestLines.isEmpty()) {
            return earlier;
        }

        // Check if earlier already ends with a multi-line slice inside latest or has direct suffix-prefix overlap.
        int maxOverlap = Math.min(earlierLines.size(), latestLines.size());
        int bestOverlap = 0;
        for (int k = maxOverlap; k >= 1; k--) {
            boolean match = true;
            int startEarlier = earlierLines.size() - k;
            for (int i = 0; i < k; i++) {
                if (!linesMatch(earlierLines.get(startEarlier + i), latestLines.get(i))) {
                    match = false;
                    break;
                }
            }
            if (match) {
                bestOverlap = k;
                break;
            }
        }

        if (bestOverlap > 0) {
            List<String> merged = new ArrayList<>(earlierLines);
            for (int i = bestOverlap; i < latestLines.size(); i++) {
                merged.add(latestLines.get(i));
            }
            return joinLines(merged);
        }

        // If latest starts slightly above the tail of earlier (e.g., sticky line at end of earlier was skipped),
        // align on a contiguous >=2-line anchor within the last 12 lines of earlier.
        int searchStart = Math.max(0, earlierLines.size() - 12);
        for (int eIdx = earlierLines.size() - 1; eIdx >= searchStart; eIdx--) {
            for (int lIdx = 0; lIdx < Math.min(latestLines.size() - 1, 6); lIdx++) {
                if (linesMatch(earlierLines.get(eIdx), latestLines.get(lIdx))
                    && eIdx + 1 < earlierLines.size()
                    && lIdx + 1 < latestLines.size()
                    && linesMatch(earlierLines.get(eIdx + 1), latestLines.get(lIdx + 1))) {
                    int matchedRun = 0;
                    while (eIdx + matchedRun < earlierLines.size()
                        && lIdx + matchedRun < latestLines.size()
                        && linesMatch(earlierLines.get(eIdx + matchedRun), latestLines.get(lIdx + matchedRun))) {
                        matchedRun++;
                    }
                    if (eIdx + matchedRun == earlierLines.size()) {
                        List<String> merged = new ArrayList<>(earlierLines);
                        for (int i = lIdx + matchedRun; i < latestLines.size(); i++) {
                            merged.add(latestLines.get(i));
                        }
                        return joinLines(merged);
                    }
                }
            }
        }

        // No overlap (large jump scroll): append all latest lines cleanly preserving JSON structure.
        List<String> merged = new ArrayList<>(earlierLines.size() + latestLines.size());
        merged.addAll(earlierLines);
        merged.addAll(latestLines);
        return joinLines(merged);
    }

    public static JsonState inspectJsonCompleteness(String text) {
        if (text == null || text.trim().isEmpty()) {
            return JsonState.NOT_JSON;
        }
        String candidate = extractCandidateJsonRegion(ChatGptPromptNormalizer.normalizeCopiedTransport(text));
        if (candidate.isEmpty()) {
            return JsonState.NOT_JSON;
        }

        int closeIdx = findBalancedRootEnd(candidate);
        if (closeIdx >= 0) {
            String slice = candidate.substring(0, closeIdx + 1).trim();
            if (isValidJsonStructure(slice)) {
                return JsonState.COMPLETE_JSON;
            }
        }

        if (looksLikeStructuredJsonPayload(candidate)) {
            return JsonState.TRUNCATED_JSON;
        }
        return JsonState.NOT_JSON;
    }

    public static List<String> extractStructuredPrompts(String responseText) {
        List<String> list = new ArrayList<>();
        if (responseText == null || responseText.trim().isEmpty()) {
            return list;
        }

        if (inspectJsonCompleteness(responseText) == JsonState.COMPLETE_JSON) {
            List<String> fromJson = extractPromptsFromCompleteJson(responseText);
            if (!fromJson.isEmpty()) {
                return fromJson;
            }
        }

        String[] lines = responseText.replace("\r\n", "\n").split("\\n+");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                || isStructuralJsonLine(trimmed)
                || ChatGptResponseExtractor.isUiChromeText(trimmed, false)
                || ChatGptResponseExtractor.isKnownUiChromeLabel(trimmed)
                || ChatGptResponseExtractor.isPendingPlaceholder(trimmed)
                || trimmed.startsWith("```")
                || trimmed.matches("^[-*_]{3,}$")) {
                continue;
            }
            if (trimmed.length() >= 8) {
                list.add(trimmed);
            }
        }
        return list;
    }

    public static int countCapturedScenes(String responseText) {
        if (responseText == null || responseText.trim().isEmpty()) {
            return 0;
        }

        if (inspectJsonCompleteness(responseText) == JsonState.COMPLETE_JSON) {
            List<String> fromJson = extractPromptsFromCompleteJson(responseText);
            if (!fromJson.isEmpty()) {
                return fromJson.size();
            }
        }

        Set<Integer> explicitSceneNumbers = new LinkedHashSet<>();
        Matcher sceneMatcher = SCENE_NUMBER_PATTERN.matcher(responseText);
        while (sceneMatcher.find()) {
            try {
                int num = Integer.parseInt(sceneMatcher.group(1));
                if (num > 0 && num <= 200) {
                    explicitSceneNumbers.add(num);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        Matcher jsonFieldMatcher = JSON_SCENE_FIELD_PATTERN.matcher(responseText);
        while (jsonFieldMatcher.find()) {
            try {
                int num = Integer.parseInt(jsonFieldMatcher.group(1));
                if (num > 0 && num <= 200) {
                    explicitSceneNumbers.add(num);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        if (!explicitSceneNumbers.isEmpty()) {
            return explicitSceneNumbers.size();
        }

        Set<Integer> numberedRows = new LinkedHashSet<>();
        for (String line : splitNonEmptyLines(responseText)) {
            Matcher m = LEADING_NUMBERED_PROMPT_PATTERN.matcher(line);
            if (m.find()) {
                try {
                    int num = Integer.parseInt(m.group(1));
                    if (num > 0 && num <= 200) {
                        numberedRows.add(num);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (!numberedRows.isEmpty()) {
            return numberedRows.size();
        }

        return extractStructuredPrompts(responseText).size();
    }

    public static boolean hasBottomActionBarInCapture(ActionOutcome captureOutcome) {
        if (captureOutcome == null || captureOutcome.segments.isEmpty()) {
            return false;
        }
        for (ChatGptResponseExtractor.ResponseSegment seg : captureOutcome.segments) {
            if (seg == null || seg.text.isEmpty()) {
                continue;
            }
            String lower = seg.text.trim().toLowerCase(Locale.ROOT);
            if (lower.equals("copy")
                || lower.equals("copy message")
                || lower.equals("copy response")
                || lower.equals("read aloud")
                || lower.equals("good response")
                || lower.equals("bad response")
                || lower.equals("regenerate")
                || lower.equals("regenerate response")
                || lower.equals("switch response")
                || lower.contains("more actions")) {
                return true;
            }
        }
        return false;
    }

    public static String buildViewportSignature(
        String diffText,
        ActionOutcome captureOutcome,
        List<UiElementInfo> inspectElements
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("diff=").append(diffText != null ? diffText.trim() : "");
        if (captureOutcome != null) {
            sb.append("|raw=").append(captureOutcome.capturedText.trim());
            sb.append("|segs=").append(captureOutcome.segments.size());
            if (!captureOutcome.segments.isEmpty()) {
                ChatGptResponseExtractor.ResponseSegment first = captureOutcome.segments.get(0);
                ChatGptResponseExtractor.ResponseSegment last =
                    captureOutcome.segments.get(captureOutcome.segments.size() - 1);
                sb.append("|first=").append(first.text).append('@').append(first.top).append(',').append(first.bottom);
                sb.append("|last=").append(last.text).append('@').append(last.top).append(',').append(last.bottom);
            }
        }
        if (inspectElements != null) {
            sb.append("|scrollBtn=").append(UiCheckHelper.findScrollToBottomButton(inspectElements) != null);
            sb.append("|endBar=").append(UiCheckHelper.hasAssistantBottomActionBar(inspectElements));
            sb.append("|canFwd=").append(UiCheckHelper.hasAnyScrollForwardContainer(inspectElements));
        }
        return sb.toString();
    }

    static List<String> extractPromptsFromCompleteJson(String responseText) {
        List<String> prompts = new ArrayList<>();
        String candidate = extractCandidateJsonRegion(ChatGptPromptNormalizer.normalizeCopiedTransport(responseText));
        int closeIdx = findBalancedRootEnd(candidate);
        if (closeIdx < 0) {
            return prompts;
        }
        String slice = candidate.substring(0, closeIdx + 1).trim();
        try {
            if (slice.startsWith("[")) {
                extractFromJsonArray(new JSONArray(slice), prompts);
            } else if (slice.startsWith("{")) {
                JSONObject obj = new JSONObject(slice);
                JSONArray targetArray = findPrimaryJsonArray(obj);
                if (targetArray != null) {
                    extractFromJsonArray(targetArray, prompts);
                } else {
                    String single = extractPromptStringFromObject(obj, 1);
                    if (!single.isEmpty()) {
                        prompts.add(single);
                    }
                }
            }
        } catch (JSONException ignored) {
            return new ArrayList<>();
        }
        return prompts;
    }

    private static JSONArray findPrimaryJsonArray(JSONObject obj) {
        String[] preferredKeys = {
            "scenes",
            "prompts",
            "image_prompts",
            "imagePrompts",
            "animation_prompts",
            "animationPrompts",
            "items"
        };
        for (String key : preferredKeys) {
            JSONArray arr = obj.optJSONArray(key);
            if (arr != null && arr.length() > 0) {
                return arr;
            }
        }
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONArray arr = obj.optJSONArray(key);
            if (arr != null && arr.length() > 0) {
                return arr;
            }
        }
        return null;
    }

    private static void extractFromJsonArray(JSONArray arr, List<String> out) {
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.opt(i);
            if (item instanceof JSONObject) {
                String formatted = extractPromptStringFromObject((JSONObject) item, i + 1);
                if (!formatted.isEmpty()) {
                    out.add(formatted);
                }
            } else if (item instanceof String) {
                String s = ((String) item).trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
    }

    private static String extractPromptStringFromObject(JSONObject item, int fallbackIndex) {
        int sceneNum = item.optInt(
            "sceneNumber",
            item.optInt("scene_number", item.optInt("scene", fallbackIndex))
        );
        String[] promptKeys = {
            "prompt",
            "image_prompt",
            "imagePrompt",
            "animation_prompt",
            "animationPrompt",
            "visual_prompt",
            "visualPrompt",
            "description",
            "text"
        };
        for (String key : promptKeys) {
            String val = item.optString(key, "").trim();
            if (!val.isEmpty()) {
                return "Scene " + sceneNum + ": " + val;
            }
        }
        String raw = item.toString();
        return raw.length() >= 8 ? raw : "";
    }

    private static String extractCandidateJsonRegion(String text) {
        String normalized = text.replace("\r\n", "\n");
        int fenceStart = normalized.indexOf("```");
        if (fenceStart >= 0) {
            int firstNewline = normalized.indexOf('\n', fenceStart);
            if (firstNewline > fenceStart) {
                int fenceEnd = normalized.indexOf("```", firstNewline + 1);
                String fencedBody = fenceEnd > firstNewline
                    ? normalized.substring(firstNewline + 1, fenceEnd).trim()
                    : normalized.substring(firstNewline + 1).trim();
                if (fencedBody.startsWith("{") || fencedBody.startsWith("[")) {
                    return fencedBody;
                }
            }
        }

        String trimmed = normalized.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed;
        }

        int lineStart = 0;
        String[] lines = normalized.split("\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("{") || t.startsWith("[")) {
                int idx = normalized.indexOf(t, lineStart);
                if (idx >= 0) {
                    return normalized.substring(idx).trim();
                }
            }
            lineStart += line.length() + 1;
        }
        return "";
    }

    private static int findBalancedRootEnd(String candidate) {
        if (candidate.isEmpty()) {
            return -1;
        }
        char open = candidate.charAt(0);
        if (open != '{' && open != '[') {
            return -1;
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) {
                    return i;
                }
                if (depth < 0) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static boolean isValidJsonStructure(String slice) {
        try {
            if (slice.startsWith("{")) {
                new JSONObject(slice);
                return true;
            }
            if (slice.startsWith("[")) {
                new JSONArray(slice);
                return true;
            }
        } catch (JSONException ignored) {
        }
        return false;
    }

    private static boolean looksLikeStructuredJsonPayload(String candidate) {
        if (candidate.startsWith("{")) {
            return candidate.contains("\"") || candidate.contains(":");
        }
        if (candidate.startsWith("[")) {
            return candidate.contains("{") || candidate.contains("\"");
        }
        return false;
    }

    private static boolean isStructuralJsonLine(String trimmed) {
        if (trimmed.equals("{")
            || trimmed.equals("}")
            || trimmed.equals("},")
            || trimmed.equals("[")
            || trimmed.equals("]")
            || trimmed.equals("],")
            || trimmed.equals("```")
            || trimmed.equals("```json")) {
            return true;
        }
        return trimmed.matches("^\"[A-Za-z0-9_]+\"\\s*:\\s*[\\[{]$");
    }

    private static List<String> splitNonEmptyLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.replace("\r\n", "\n").split("\\n+")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }

    private static boolean linesMatch(String a, String b) {
        return a.trim().equals(b.trim());
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }
}
