package com.jarvis.ai;

import java.util.ArrayList;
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
 * Pure Java parser, validator, and schema normalizer for ChatGPT scene prompt responses.
 * Normalizes valid responses (including Markdown-fenced JSON and missing duration_seconds)
 * into the exact internal schema:
 * {"prompts":[{"scene_number":1,"duration_seconds":4,"prompt":"..."}]}
 * without interacting with Google Flow's duration selector UI.
 */
public final class ChatGptPromptNormalizer {

    public static final int DEFAULT_DURATION_SECONDS = 4;

    public enum FailureCode {
        NONE,
        EMPTY_OR_PLACEHOLDER,
        GENERIC_CONVERSATIONAL,
        MISSING_JSON,
        MALFORMED_JSON,
        MULTIPLE_PROMPT_ITEMS,
        SCENE_NUMBER_MISMATCH,
        MISSING_PROMPT_TEXT,
        INVALID_DURATION_SECONDS
    }

    public static final class NormalizationResult {
        public final boolean ok;
        public final int sceneNumber;
        public final int durationSeconds;
        public final String promptText;
        public final String stepPromptValue;
        public final String normalizedJson;
        public final FailureCode failureCode;
        public final String diagnostic;

        private NormalizationResult(
            boolean ok,
            int sceneNumber,
            int durationSeconds,
            String promptText,
            String stepPromptValue,
            String normalizedJson,
            FailureCode failureCode,
            String diagnostic
        ) {
            this.ok = ok;
            this.sceneNumber = sceneNumber;
            this.durationSeconds = durationSeconds;
            this.promptText = promptText != null ? promptText : "";
            this.stepPromptValue = stepPromptValue != null ? stepPromptValue : "";
            this.normalizedJson = normalizedJson != null ? normalizedJson : "";
            this.failureCode = failureCode != null ? failureCode : FailureCode.NONE;
            this.diagnostic = diagnostic != null ? diagnostic : "";
        }

        public static NormalizationResult success(
            int sceneNumber,
            int durationSeconds,
            String promptText,
            boolean animation
        ) {
            String cleanPrompt = promptText != null ? promptText.trim() : "";
            String stepValue = animation
                ? ("Duration: " + durationSeconds + " seconds.\n" + cleanPrompt)
                : cleanPrompt;
            String canonical = buildCanonicalJson(sceneNumber, durationSeconds, cleanPrompt);
            return new NormalizationResult(
                true,
                sceneNumber,
                durationSeconds,
                cleanPrompt,
                stepValue,
                canonical,
                FailureCode.NONE,
                "Valid single-scene prompt normalized."
            );
        }

        public static NormalizationResult failure(FailureCode code, String diagnostic) {
            return new NormalizationResult(
                false,
                0,
                DEFAULT_DURATION_SECONDS,
                "",
                "",
                "",
                code,
                diagnostic
            );
        }
    }

    private ChatGptPromptNormalizer() {
    }

    public static String buildCanonicalJson(int sceneNumber, int durationSeconds, String promptText) {
        return "{\"prompts\":[{\"scene_number\":" + sceneNumber
            + ",\"duration_seconds\":" + durationSeconds
            + ",\"prompt\":" + JSONObject.quote(promptText != null ? promptText : "")
            + "}]}";
    }

    /**
     * ChatGPT's Copy action may export Markdown rather than literal text, e.g.
     * {"prompts":\[{...}\]} and doubled backslashes before embedded quotes.
     * Only undo a transport layer if the whole result parses as a prompts envelope.
     * Never invent missing delimiters or alter an already-valid JSON message.
     */
    static String normalizeCopiedTransport(String response) {
        String original = response == null ? "" : response.trim();
        String candidate = original;
        if (candidate.startsWith("\uFEFF")) candidate = candidate.substring(1).trim();
        if (candidate.startsWith("<escape>") && candidate.endsWith("</escape>")) {
            candidate = candidate.substring(8, candidate.length() - 9).trim();
        }
        if (candidate.startsWith("```json") && candidate.endsWith("```")) {
            candidate = candidate.substring(7, candidate.length() - 3).trim();
        } else if (candidate.startsWith("```") && candidate.endsWith("```") && candidate.length() >= 6) {
            candidate = candidate.substring(3, candidate.length() - 3).trim();
        }
        if (parseCompleteEnvelope(candidate) != null) return candidate;

        // Require evidence that the envelope itself was Markdown-escaped, not
        // merely that the prompt string contains backslashes or literal brackets.
        int field = candidate.indexOf("\"prompts\"");
        int colon = field < 0 ? -1 : candidate.indexOf(':', field + 9);
        boolean markdownEnvelope = candidate.startsWith("\\{")
            || (colon >= 0 && candidate.substring(colon + 1).trim().startsWith("\\["));
        if (!markdownEnvelope) return original;

        String structuralOnly = decodeMarkdown(candidate, false);
        if (parseCompleteEnvelope(structuralOnly) != null) return structuralOnly;

        // Some ChatGPT builds also double the JSON escape before embedded quotes.
        // Decode exactly one Markdown escape layer, not repeated unescaping.
        String oneLayer = decodeMarkdown(candidate, true);
        if (parseCompleteEnvelope(oneLayer) != null) return oneLayer;
        return original;
    }

    private static String decodeMarkdown(String text, boolean fullLayer) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inString = false, escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && !escaped && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                boolean punctuation = (next >= 33 && next <= 47) || (next >= 58 && next <= 64)
                    || (next >= 91 && next <= 96) || (next >= 123 && next <= 126);
                boolean delimiter = next == '{' || next == '}' || next == '[' || next == ']';
                if ((fullLayer && punctuation) || (!inString && delimiter)) {
                    out.append(next);
                    i++;
                    if (next == '"' && !fullLayer) inString = !inString;
                    continue;
                }
            }
            out.append(c);
            if (escaped) escaped = false;
            else if (c == '\\' && inString) escaped = true;
            else if (c == '"') inString = !inString;
        }
        return out.toString();
    }

    private static JSONObject parseCompleteEnvelope(String candidate) {
        if (candidate == null || candidate.isEmpty() || candidate.charAt(0) != '{'
            || findBalancedEnd(candidate, 0) != candidate.length() - 1) return null;
        try {
            JSONObject root = new JSONObject(candidate);
            return root.optJSONArray("prompts") != null ? root : null;
        } catch (JSONException ignored) {
            return null;
        }
    }

    /** A full clipboard message must contain exactly one requested scene, not a nested fragment. */
    static NormalizationResult normalizeCopiedScene(String response, int scene, boolean animation) {
        String candidate = normalizeCopiedTransport(response);
        JSONObject root = parseCompleteEnvelope(candidate);
        if (root == null) {
            return NormalizationResult.failure(FailureCode.MALFORMED_JSON,
                "Copied message is not a complete prompts JSON envelope ("
                    + (response == null ? 0 : response.length()) + " characters).");
        }
        JSONArray items = root.optJSONArray("prompts");
        if (items.length() != 1) {
            return NormalizationResult.failure(FailureCode.MULTIPLE_PROMPT_ITEMS,
                "Expected one copied prompt item; received " + items.length() + ".");
        }
        JSONObject item = items.optJSONObject(0);
        if (item == null) return NormalizationResult.failure(FailureCode.MALFORMED_JSON,
            "Copied prompts item is not an object.");
        Object number = item.opt("scene_number");
        if (!(number instanceof Number) || ((Number) number).doubleValue() != scene) {
            return NormalizationResult.failure(FailureCode.SCENE_NUMBER_MISMATCH,
                "Copied response is not for expected Scene " + scene + ".");
        }
        Object prompt = item.opt("prompt");
        if (!(prompt instanceof String) || ((String) prompt).trim().isEmpty()
            || ChatGptStepAutomation.isStatusPlaceholder((String) prompt)
            || ChatGptStepAutomation.isGenericConversationalReply((String) prompt)) {
            return NormalizationResult.failure(FailureCode.MISSING_PROMPT_TEXT,
                "Copied prompt is missing or not a non-empty string.");
        }
        DurationParseResult duration = parseOrDefaultDuration(item);
        if (!duration.valid) return NormalizationResult.failure(FailureCode.INVALID_DURATION_SECONDS,
            duration.diagnostic);
        return NormalizationResult.success(scene, duration.durationSeconds, (String) prompt, animation);
    }

    public static NormalizationResult normalizeSingleScene(
        String responseText,
        int expectedSceneNumber,
        boolean animation
    ) {
        if (responseText == null || responseText.trim().isEmpty()) {
            return NormalizationResult.failure(
                FailureCode.EMPTY_OR_PLACEHOLDER,
                "Captured ChatGPT response is empty."
            );
        }
        if (ChatGptResponseExtractor.isOnlyUiChrome(responseText)
            || ChatGptStepAutomation.isStatusPlaceholder(responseText)) {
            return NormalizationResult.failure(
                FailureCode.EMPTY_OR_PLACEHOLDER,
                "Captured text contained only ChatGPT UI chrome or status text."
            );
        }
        if (ChatGptStepAutomation.isGenericConversationalReply(responseText)) {
            return NormalizationResult.failure(
                FailureCode.GENERIC_CONVERSATIONAL,
                "Captured text was a generic conversational reply instead of scene prompt JSON."
            );
        }

        String normalizedInput = normalizeCopiedTransport(responseText)
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .trim();

        List<String> candidates = collectOrderedJsonCandidates(normalizedInput);
        NormalizationResult bestSpecificFailure = null;
        boolean sawAnyJsonCandidate = !candidates.isEmpty() || looksLikeJsonAttempt(normalizedInput);

        for (String candidate : candidates) {
            NormalizationResult evaluated = evaluateCandidateJson(candidate, expectedSceneNumber, animation);
            if (evaluated.ok) {
                return evaluated;
            }
            if (bestSpecificFailure == null || failurePriority(evaluated.failureCode) > failurePriority(bestSpecificFailure.failureCode)) {
                bestSpecificFailure = evaluated;
            }
        }

        if (sawAnyJsonCandidate) {
            return bestSpecificFailure != null
                ? bestSpecificFailure
                : NormalizationResult.failure(
                    FailureCode.MALFORMED_JSON,
                    "Response looked like JSON for Scene " + expectedSceneNumber + " but could not be parsed cleanly."
                );
        }

        if (animation) {
            return NormalizationResult.failure(
                FailureCode.MISSING_JSON,
                "Animation prompt response for Scene " + expectedSceneNumber + " did not contain valid JSON."
            );
        }

        // Legacy plain-text image prompt fallback ONLY when no JSON syntax was attempted
        // and the text unambiguously starts with the expected Scene heading.
        Pattern expectedHeading = Pattern.compile(
            "(?im)^\\s*(?:#{1,6}\\s*)?(?:scene|image\\s+prompt)\\s*" + expectedSceneNumber + "\\b"
        );
        if (!expectedHeading.matcher(normalizedInput).find()) {
            return NormalizationResult.failure(
                FailureCode.MISSING_JSON,
                "No valid JSON or matching Scene " + expectedSceneNumber + " heading was found."
            );
        }
        List<String> fallback = ChatGptStepAutomation.parsePromptList(normalizedInput);
        if (fallback.size() != 1
            || ChatGptStepAutomation.isStatusPlaceholder(fallback.get(0))
            || ChatGptStepAutomation.isGenericConversationalReply(fallback.get(0))) {
            return NormalizationResult.failure(
                FailureCode.MISSING_JSON,
                "Legacy heading fallback could not isolate one clean prompt for Scene " + expectedSceneNumber + "."
            );
        }
        return NormalizationResult.success(
            expectedSceneNumber,
            DEFAULT_DURATION_SECONDS,
            fallback.get(0),
            false
        );
    }

    private static NormalizationResult evaluateCandidateJson(
        String rawCandidate,
        int expectedSceneNumber,
        boolean animation
    ) {
        if (rawCandidate == null || rawCandidate.trim().isEmpty()) {
            return NormalizationResult.failure(FailureCode.MISSING_JSON, "Empty JSON candidate.");
        }

        Object parsedRoot = tryParseJsonWithRepairs(rawCandidate);
        if (parsedRoot == null) {
            return NormalizationResult.failure(
                FailureCode.MALFORMED_JSON,
                "Malformed JSON syntax in ChatGPT response."
            );
        }

        JSONArray items = null;
        if (parsedRoot instanceof JSONArray) {
            items = (JSONArray) parsedRoot;
        } else if (parsedRoot instanceof JSONObject) {
            JSONObject rootObj = (JSONObject) parsedRoot;
            items = findPromptArray(rootObj);
            if (items == null && hasSceneOrPromptFields(rootObj)) {
                items = new JSONArray();
                items.put(rootObj);
            }
        }

        if (items == null) {
            return NormalizationResult.failure(
                FailureCode.MISSING_JSON,
                "JSON object did not contain a prompts array."
            );
        }
        if (items.length() == 0) {
            return NormalizationResult.failure(
                FailureCode.MISSING_PROMPT_TEXT,
                "prompts array was empty."
            );
        }
        if (items.length() > 1) {
            return NormalizationResult.failure(
                FailureCode.MULTIPLE_PROMPT_ITEMS,
                "Expected exactly 1 item in prompts array for Scene "
                    + expectedSceneNumber + ", found " + items.length() + "."
            );
        }

        JSONObject item = items.optJSONObject(0);
        if (item == null) {
            return NormalizationResult.failure(
                FailureCode.MALFORMED_JSON,
                "Prompt entry in prompts array is not a JSON object."
            );
        }

        int responseSceneNumber = extractSceneNumber(item);
        if (responseSceneNumber != expectedSceneNumber) {
            return NormalizationResult.failure(
                FailureCode.SCENE_NUMBER_MISMATCH,
                "Expected scene_number " + expectedSceneNumber
                    + " but received " + responseSceneNumber + "."
            );
        }

        String rawPrompt = extractPromptText(item, animation);
        String cleanPrompt = stripPromptNoise(rawPrompt);
        if (cleanPrompt.isEmpty()
            || ChatGptStepAutomation.isStatusPlaceholder(cleanPrompt)
            || ChatGptStepAutomation.isGenericConversationalReply(cleanPrompt)) {
            return NormalizationResult.failure(
                FailureCode.MISSING_PROMPT_TEXT,
                "Prompt text for Scene " + expectedSceneNumber + " was empty or invalid."
            );
        }

        DurationParseResult durationResult = parseOrDefaultDuration(item);
        if (!durationResult.valid) {
            return NormalizationResult.failure(
                FailureCode.INVALID_DURATION_SECONDS,
                durationResult.diagnostic
            );
        }

        return NormalizationResult.success(
            expectedSceneNumber,
            durationResult.durationSeconds,
            cleanPrompt,
            animation
        );
    }

    /**
     * Collects candidate JSON blocks from Markdown fences first (latest block first),
     * then balanced JSON containers anywhere in the captured text (latest block first).
     */
    static List<String> collectOrderedJsonCandidates(String normalizedInput) {
        Set<String> unique = new LinkedHashSet<>();
        if (normalizedInput == null || normalizedInput.isEmpty()) {
            return new ArrayList<>();
        }

        List<String> fencedBlocks = extractMarkdownFenceBodies(normalizedInput);
        for (int i = fencedBlocks.size() - 1; i >= 0; i--) {
            String block = fencedBlocks.get(i);
            List<String> nestedBalanced = extractBalancedContainers(block);
            for (int j = nestedBalanced.size() - 1; j >= 0; j--) {
                unique.add(nestedBalanced.get(j));
            }
            String trimmed = block.trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                unique.add(trimmed);
            }
        }

        List<String> balanced = extractBalancedContainers(normalizedInput);
        for (int i = balanced.size() - 1; i >= 0; i--) {
            unique.add(balanced.get(i));
        }

        if (unique.isEmpty()) {
            int firstObj = normalizedInput.indexOf('{');
            int firstArr = normalizedInput.indexOf('[');
            int start = -1;
            if (firstObj >= 0 && firstArr >= 0) {
                start = Math.min(firstObj, firstArr);
            } else if (firstObj >= 0) {
                start = firstObj;
            } else if (firstArr >= 0) {
                start = firstArr;
            }
            if (start >= 0) {
                unique.add(normalizedInput.substring(start).trim());
            }
        }
        return new ArrayList<>(unique);
    }

    private static List<String> extractMarkdownFenceBodies(String text) {
        List<String> bodies = new ArrayList<>();
        int cursor = 0;
        while (cursor < text.length()) {
            int open = text.indexOf("```", cursor);
            if (open < 0) {
                break;
            }
            int lineEnd = text.indexOf('\n', open + 3);
            if (lineEnd < 0) {
                String inlineRest = text.substring(open + 3).trim();
                if (!inlineRest.isEmpty()) {
                    bodies.add(inlineRest);
                }
                break;
            }
            String header = text.substring(open + 3, lineEnd).trim().toLowerCase(Locale.ROOT);
            int close = text.indexOf("```", lineEnd + 1);
            String body;
            if (close >= 0) {
                body = text.substring(lineEnd + 1, close).trim();
                cursor = close + 3;
            } else {
                body = text.substring(lineEnd + 1).trim();
                cursor = text.length();
            }
            if (!body.isEmpty()
                && (header.isEmpty() || header.contains("json") || body.startsWith("{") || body.startsWith("["))) {
                bodies.add(body);
            }
        }
        return bodies;
    }

    private static List<String> extractBalancedContainers(String text) {
        List<String> containers = new ArrayList<>();
        for (int start = 0; start < text.length(); start++) {
            char first = text.charAt(start);
            if (first != '{' && first != '[') {
                continue;
            }
            int end = findBalancedEnd(text, start);
            if (end > start) {
                String candidate = text.substring(start, end + 1).trim();
                if (candidate.contains("\"") || candidate.contains("prompts") || candidate.contains("prompt")) {
                    containers.add(candidate);
                }
                start = end;
            }
        }
        return containers;
    }

    private static int findBalancedEnd(String text, int start) {
        char[] stack = new char[text.length() - start];
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{' || ch == '[') {
                stack[depth++] = ch;
            } else if (ch == '}' || ch == ']') {
                if (depth == 0) {
                    return -1;
                }
                char opening = stack[depth - 1];
                if ((ch == '}' && opening != '{') || (ch == ']' && opening != '[')) {
                    return -1;
                }
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static Object tryParseJsonWithRepairs(String rawCandidate) {
        String trimmed = rawCandidate != null ? rawCandidate.trim() : "";
        if (trimmed.isEmpty()) {
            return null;
        }
        String quoteNormalized = normalizeSmartQuotesOutsideStrings(trimmed);

        // Pass 1: escape literal control characters inside quoted JSON strings.
        String pass1 = escapeControlCharactersInsideJsonStrings(quoteNormalized);
        Object parsed = parseJsonObjectOrArray(pass1);
        if (parsed != null) {
            return parsed;
        }

        // Pass 2 (retry parsing): strip comments and repair trailing commas outside strings.
        String pass2 = stripTrailingCommasOutsideStrings(stripCommentsOutsideStrings(pass1));
        parsed = parseJsonObjectOrArray(pass2);
        if (parsed != null) {
            return parsed;
        }

        return null;
    }

    private static String normalizeSmartQuotesOutsideStrings(String json) {
        if (json == null || (json.indexOf('\u201C') < 0 && json.indexOf('\u201D') < 0)) {
            return json != null ? json : "";
        }
        StringBuilder out = new StringBuilder(json.length());
        boolean inAsciiString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (inAsciiString) {
                out.append(ch);
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inAsciiString = false;
                }
                continue;
            }
            if (ch == '"') {
                inAsciiString = true;
                out.append(ch);
            } else if (ch == '\u201C' || ch == '\u201D') {
                out.append('"');
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static Object parseJsonObjectOrArray(String jsonText) {
        if (jsonText == null) {
            return null;
        }
        String t = jsonText.trim();
        try {
            if (t.startsWith("{")) {
                return new JSONObject(t);
            }
            if (t.startsWith("[")) {
                return new JSONArray(t);
            }
        } catch (JSONException ignored) {
        }
        return null;
    }

    static String escapeControlCharactersInsideJsonStrings(String json) {
        if (json == null || json.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(json.length() + 32);
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (inString) {
                if (escaped) {
                    out.append(ch);
                    escaped = false;
                } else if (ch == '\\') {
                    out.append(ch);
                    escaped = true;
                } else if (ch == '"') {
                    out.append(ch);
                    inString = false;
                } else if (ch == '\n') {
                    out.append("\\n");
                } else if (ch == '\r') {
                    out.append("\\r");
                } else if (ch == '\t') {
                    out.append("\\t");
                } else if (ch < 0x20) {
                    out.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                } else {
                    out.append(ch);
                }
            } else {
                out.append(ch);
                if (ch == '"') {
                    inString = true;
                }
            }
        }
        return out.toString();
    }

    private static String stripTrailingCommasOutsideStrings(String json) {
        if (json == null || json.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(json.length());
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (inString) {
                out.append(ch);
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
                out.append(ch);
                continue;
            }
            if (ch == ',') {
                int lookahead = i + 1;
                while (lookahead < json.length() && Character.isWhitespace(json.charAt(lookahead))) {
                    lookahead++;
                }
                if (lookahead < json.length() && (json.charAt(lookahead) == '}' || json.charAt(lookahead) == ']')) {
                    continue;
                }
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static String stripCommentsOutsideStrings(String json) {
        if (json == null || !json.contains("//")) {
            return json != null ? json : "";
        }
        StringBuilder out = new StringBuilder(json.length());
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (inString) {
                out.append(ch);
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
                out.append(ch);
                continue;
            }
            if (ch == '/' && i + 1 < json.length() && json.charAt(i + 1) == '/') {
                while (i < json.length() && json.charAt(i) != '\n') {
                    i++;
                }
                if (i < json.length() && json.charAt(i) == '\n') {
                    out.append('\n');
                }
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static JSONArray findPromptArray(JSONObject root) {
        String[] arrayKeys = {"prompts", "image_prompts", "animation_prompts", "items", "scenes"};
        for (String key : arrayKeys) {
            JSONArray arr = root.optJSONArray(key);
            if (arr != null) {
                return arr;
            }
        }
        return null;
    }

    private static boolean hasSceneOrPromptFields(JSONObject obj) {
        return obj.has("prompt")
            || obj.has("image_prompt")
            || obj.has("imagePrompt")
            || obj.has("animation_prompt")
            || obj.has("animationPrompt")
            || obj.has("visual_prompt")
            || obj.has("visualPrompt");
    }

    private static int extractSceneNumber(JSONObject item) {
        String[] keys = {"scene_number", "sceneNumber", "scene", "scene_id", "sceneId"};
        for (String key : keys) {
            if (!item.has(key) || item.isNull(key)) {
                continue;
            }
            Object val = item.opt(key);
            if (val instanceof Number) {
                Number number = (Number) val;
                int scene = number.intValue();
                return number.doubleValue() == scene ? scene : -1;
            }
            if (val instanceof String) {
                String trimmed = ((String) val).trim();
                Matcher m = Pattern.compile("(\\d+)").matcher(trimmed);
                if (m.matches()) {
                    try {
                        return Integer.parseInt(m.group(1));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return -1;
    }

    private static String extractPromptText(JSONObject item, boolean animation) {
        String[] keys = animation
            ? new String[] {
                "prompt", "animation_prompt", "animationPrompt",
                "image_prompt", "imagePrompt", "visual_prompt", "visualPrompt", "text", "description", "content"
            }
            : new String[] {
                "prompt", "image_prompt", "imagePrompt",
                "animation_prompt", "animationPrompt", "visual_prompt", "visualPrompt", "text", "description", "content"
            };
        for (String key : keys) {
            if (!item.has(key) || item.isNull(key)) {
                continue;
            }
            Object rawValue = item.opt(key);
            if (!(rawValue instanceof String)) continue;
            String val = ((String) rawValue).trim();
            if (!val.isEmpty()) {
                return val;
            }
        }
        return "";
    }

    private static String stripPromptNoise(String rawPrompt) {
        if (rawPrompt == null) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder();
        String[] lines = rawPrompt.replace("\r\n", "\n").split("\n", -1);
        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.startsWith("```")
                || ChatGptResponseExtractor.isUiChromeText(trimmed, false)
                || ChatGptResponseExtractor.isKnownUiChromeLabel(trimmed)
                || ChatGptResponseExtractor.isPendingPlaceholder(trimmed)) {
                continue;
            }
            if (cleaned.length() > 0) {
                cleaned.append('\n');
            }
            cleaned.append(rawLine.trim());
        }
        return cleaned.toString().trim();
    }

    private static DurationParseResult parseOrDefaultDuration(JSONObject item) {
        String[] keys = {"duration_seconds", "durationSeconds"};
        for (String key : keys) {
            if (!item.has(key) || item.isNull(key)) {
                continue;
            }
            Object raw = item.opt(key);
            if (raw == null) {
                continue;
            }
            if (raw instanceof String && ((String) raw).trim().isEmpty()) {
                continue;
            }
            int parsed = -1;
            if (raw instanceof Number) {
                parsed = ((Number) raw).intValue();
            } else if (raw instanceof String) {
                String trimmed = ((String) raw).trim();
                try {
                    parsed = Integer.parseInt(trimmed);
                } catch (NumberFormatException ignored) {
                    return new DurationParseResult(false, DEFAULT_DURATION_SECONDS,
                        "Invalid non-numeric duration_seconds: " + trimmed);
                }
            } else {
                return new DurationParseResult(false, DEFAULT_DURATION_SECONDS,
                    "Unsupported duration_seconds type.");
            }
            if (parsed == 4 || parsed == 6 || parsed == 8) {
                return new DurationParseResult(true, parsed, "ok");
            }
            return new DurationParseResult(
                false,
                DEFAULT_DURATION_SECONDS,
                "Unsupported duration_seconds=" + parsed + "; allowed values are 4, 6, or 8."
            );
        }
        return new DurationParseResult(true, DEFAULT_DURATION_SECONDS, "Defaulted missing duration_seconds to 4.");
    }

    private static boolean looksLikeJsonAttempt(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return text.contains("```")
            || lower.contains("\"prompts\"")
            || lower.contains("\"scene_number\"")
            || lower.contains("\"prompt\"")
            || (text.contains("{") && text.contains(":"));
    }

    private static int failurePriority(FailureCode code) {
        switch (code) {
            case SCENE_NUMBER_MISMATCH:
                return 6;
            case MULTIPLE_PROMPT_ITEMS:
                return 5;
            case INVALID_DURATION_SECONDS:
                return 4;
            case MISSING_PROMPT_TEXT:
                return 3;
            case MALFORMED_JSON:
                return 2;
            case MISSING_JSON:
                return 1;
            default:
                return 0;
        }
    }

    private static final class DurationParseResult {
        final boolean valid;
        final int durationSeconds;
        final String diagnostic;

        DurationParseResult(boolean valid, int durationSeconds, String diagnostic) {
            this.valid = valid;
            this.durationSeconds = durationSeconds;
            this.diagnostic = diagnostic;
        }
    }
}

