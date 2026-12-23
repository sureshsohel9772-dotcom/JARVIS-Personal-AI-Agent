package com.jarvis.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONObject;

/**
 * Pure-Java multiline composer selection, placeholder classification, truncation detection,
 * exact prompt verification (with privacy-safe SHA-256 hashes), and display-to-bitmap
 * coordinate scaling for WhatsApp / WhatsApp Clone Meta AI automation.
 */
final class WhatsAppComposerVerifier {

    static final String CLASS_EMPTY = "EMPTY";
    static final String CLASS_HINT_ONLY = "HINT_ONLY";
    static final String CLASS_PLACEHOLDER_TEXT = "PLACEHOLDER_TEXT";
    static final String CLASS_PLACEHOLDER_STALE_HINT_FALSE = "PLACEHOLDER_STALE_HINT_FALSE";
    static final String CLASS_TRUNCATED_CANDIDATE = "TRUNCATED_CANDIDATE";
    static final String CLASS_POPULATED = "POPULATED";

    private WhatsAppComposerVerifier() {}

    static final class ComposerCandidate {
        final int index;
        final String className;
        final String viewId;
        final String text;
        final String hintText;
        final boolean showingHint;
        final boolean editable;
        final boolean enabled;
        final boolean visible;
        final boolean focused;
        final boolean password;
        final int left;
        final int top;
        final int right;
        final int bottom;
        final int windowId;
        final String parentClass;
        final String parentId;
        final int childCount;
        final int score;
        final boolean rejected;
        final String rejectReason;

        ComposerCandidate(
            int index,
            String className,
            String viewId,
            String text,
            String hintText,
            boolean showingHint,
            boolean editable,
            boolean enabled,
            boolean visible,
            boolean focused,
            boolean password,
            int left,
            int top,
            int right,
            int bottom,
            int windowId,
            String parentClass,
            String parentId,
            int childCount,
            int score,
            boolean rejected,
            String rejectReason
        ) {
            this.index = index;
            this.className = safe(className);
            this.viewId = safe(viewId);
            this.text = text != null ? text : "";
            this.hintText = hintText != null ? hintText : "";
            this.showingHint = showingHint;
            this.editable = editable;
            this.enabled = enabled;
            this.visible = visible;
            this.focused = focused;
            this.password = password;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.windowId = windowId;
            this.parentClass = safe(parentClass);
            this.parentId = safe(parentId);
            this.childCount = childCount;
            this.score = score;
            this.rejected = rejected;
            this.rejectReason = safe(rejectReason);
        }

        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        String boundsString() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }

        String summaryLine() {
            return "idx=" + index
                + ",id=" + (viewId.isEmpty() ? "<none>" : viewId)
                + ",cls=" + shortClass(className)
                + ",len=" + text.length()
                + ",hintLen=" + hintText.length()
                + ",showingHint=" + showingHint
                + ",editable=" + editable
                + ",enabled=" + enabled
                + ",focused=" + focused
                + ",win=" + windowId
                + ",parent=" + (parentId.isEmpty() ? shortClass(parentClass) : parentId)
                + ",children=" + childCount
                + ",bounds=" + boundsString()
                + ",score=" + score
                + (rejected ? ",rejected=" + rejectReason : "");
        }
    }

    static final class MatchResult {
        final boolean exact;
        final boolean normalizedExact;
        final boolean truncated;
        final int expectedLength;
        final int actualLength;
        final String expectedHash;
        final String actualHash;
        final String placeholderClass;
        final String reason;

        MatchResult(
            boolean exact,
            boolean normalizedExact,
            boolean truncated,
            int expectedLength,
            int actualLength,
            String expectedHash,
            String actualHash,
            String placeholderClass,
            String reason
        ) {
            this.exact = exact;
            this.normalizedExact = normalizedExact;
            this.truncated = truncated;
            this.expectedLength = expectedLength;
            this.actualLength = actualLength;
            this.expectedHash = expectedHash;
            this.actualHash = actualHash;
            this.placeholderClass = placeholderClass;
            this.reason = reason;
        }
    }

    static final class IntRect {
        final int left, top, right, bottom;
        IntRect(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        boolean isEmpty() { return right <= left || bottom <= top; }
        String toShortString() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }
    }

    static final class OcrSupplement {
        final boolean ran;
        final int recognizedLength;
        final boolean looksPlaceholder;
        final boolean prefixMatched;
        final double tokenOverlap;
        final String note;

        OcrSupplement(boolean ran, int recognizedLength, boolean looksPlaceholder,
                      boolean prefixMatched, double tokenOverlap, String note) {
            this.ran = ran;
            this.recognizedLength = recognizedLength;
            this.looksPlaceholder = looksPlaceholder;
            this.prefixMatched = prefixMatched;
            this.tokenOverlap = tokenOverlap;
            this.note = safe(note);
        }

        static OcrSupplement skipped(String note) {
            return new OcrSupplement(false, 0, false, false, 0.0, note);
        }

        String summary() {
            return "ran=" + ran + ",ocrLen=" + recognizedLength
                + ",placeholder=" + looksPlaceholder
                + ",prefixMatch=" + prefixMatched
                + ",tokenOverlap=" + String.format(Locale.ROOT, "%.2f", tokenOverlap)
                + (note.isEmpty() ? "" : ",note=" + note);
        }
    }

    static final class ComposerDiagnostics {
        int candidatesFound;
        String selectedSummary = "";
        int composerTextLength;
        int expectedPromptLength;
        String placeholderClassification = CLASS_EMPTY;
        boolean accessibilityTextTruncated;
        boolean readbackStarted;
        String readbackResult = "NOT_ATTEMPTED";
        boolean promptExactMatch;
        String expectedHash = "";
        String actualHash = "";
        String readbackHash = "";
        String sendNodeStatus = "NOT_CHECKED";
        String sendVisualStatus = "NOT_CHECKED";
        String sendDetectedBounds = "";
        String cropBounds = "";
        String ocrSummary = "ran=false";
        boolean refreshed;
        String rejectionNotes = "";

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("candidatesFound", candidatesFound);
                o.put("selectedNode", selectedSummary);
                o.put("composerTextLength", composerTextLength);
                o.put("expectedPromptLength", expectedPromptLength);
                o.put("placeholderClassification", placeholderClassification);
                o.put("accessibilityTextTruncated", accessibilityTextTruncated);
                o.put("readbackStarted", readbackStarted);
                o.put("readbackResult", readbackResult);
                o.put("promptExactMatch", promptExactMatch);
                o.put("expectedHash", expectedHash);
                o.put("actualHash", actualHash);
                if (!readbackHash.isEmpty()) o.put("readbackHash", readbackHash);
                o.put("sendNodeStatus", sendNodeStatus);
                o.put("sendVisualStatus", sendVisualStatus);
                if (!sendDetectedBounds.isEmpty()) o.put("sendDetectedBounds", sendDetectedBounds);
                if (!cropBounds.isEmpty()) o.put("cropBounds", cropBounds);
                o.put("ocrSupplement", ocrSummary);
                o.put("refreshed", refreshed);
                if (!rejectionNotes.isEmpty()) o.put("rejectionNotes", rejectionNotes);
            } catch (Exception ignored) {}
            return o;
        }

        String toCompactSummary() {
            return "candidates=" + candidatesFound
                + ", len=" + composerTextLength + "/" + expectedPromptLength
                + ", class=" + placeholderClassification
                + ", truncated=" + accessibilityTextTruncated
                + ", readback=" + readbackResult
                + ", exact=" + promptExactMatch
                + ", expHash=" + expectedHash
                + ", actHash=" + actualHash
                + (readbackHash.isEmpty() ? "" : ", rbHash=" + readbackHash)
                + ", sendNode=" + sendNodeStatus
                + ", sendVisual=" + sendVisualStatus
                + (cropBounds.isEmpty() ? "" : ", crop=" + cropBounds)
                + ", ocr=(" + ocrSummary + ")"
                + (selectedSummary.isEmpty() ? "" : ", node=(" + selectedSummary + ")")
                + (rejectionNotes.isEmpty() ? "" : ", rejected=(" + rejectionNotes + ")");
        }
    }

    /** Normalizes line endings, NBSP, zero-width formatting characters, and runs of whitespace. */
    static String normalizePromptText(CharSequence input) {
        if (input == null) return "";
        String s = input.toString()
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace('\u00A0', ' ')
            .replaceAll("\\p{Cf}", "");
        return s.replaceAll("\\s+", " ").trim();
    }

    /** Strips format chars only and normalizes line endings while preserving internal spacing. */
    static String normalizeLineEndings(CharSequence input) {
        if (input == null) return "";
        return input.toString()
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replaceAll("\\p{Cf}", "");
    }

    static String shortSha256(CharSequence input) {
        String norm = normalizePromptText(input);
        if (norm.isEmpty()) return "empty";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(norm.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6 && i < digest.length; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "hash_err";
        }
    }

    static boolean isPlaceholderLiteral(CharSequence text) {
        if (text == null) return false;
        String t = normalizePromptText(text).toLowerCase(Locale.ROOT);
        return t.equals("message")
            || t.equals("type a message")
            || t.equals("ask meta ai")
            || t.equals("ask meta ai or search")
            || t.equals("message meta ai")
            || t.equals("write a message")
            || t.equals("send a message")
            || t.equals("मैसेज")
            || t.equals("संदेश")
            || t.equals("मैसेज लिखें");
    }

    static String classifyText(CharSequence text, CharSequence hintText, boolean showingHint, int expectedLength) {
        String raw = text == null ? "" : text.toString();
        String norm = normalizePromptText(raw);
        if (norm.isEmpty()) {
            return showingHint ? CLASS_HINT_ONLY : CLASS_EMPTY;
        }
        if (showingHint) {
            return CLASS_HINT_ONLY;
        }
        String hintNorm = normalizePromptText(hintText);
        boolean matchesHint = !hintNorm.isEmpty() && norm.equalsIgnoreCase(hintNorm);
        if (isPlaceholderLiteral(norm) || matchesHint) {
            // WhatsApp Clone can report "Message" with showingHint=false even when the prompt is visibly populated.
            return CLASS_PLACEHOLDER_STALE_HINT_FALSE;
        }
        if (looksTruncated(raw, expectedLength)) {
            return CLASS_TRUNCATED_CANDIDATE;
        }
        return CLASS_POPULATED;
    }

    static boolean looksTruncated(CharSequence actual, int expectedLength) {
        if (actual == null || expectedLength <= 0) return false;
        String s = normalizePromptText(actual);
        if (s.isEmpty() || isPlaceholderLiteral(s)) return false;
        if (s.endsWith("...") || s.endsWith("…")) return true;
        return expectedLength >= 80 && s.length() >= 20 && s.length() < expectedLength - 4;
    }

    static boolean looksTruncatedForExpected(CharSequence actual, String expectedPrompt) {
        String expNorm = normalizePromptText(expectedPrompt);
        String actNorm = normalizePromptText(actual);
        if (actNorm.isEmpty() || expNorm.isEmpty() || isPlaceholderLiteral(actNorm)) return false;
        if (actNorm.endsWith("...") || actNorm.endsWith("…")) return true;
        if (expNorm.length() >= 80 && actNorm.length() >= 20 && actNorm.length() < expNorm.length() - 4) {
            int prefixLen = Math.min(20, Math.min(actNorm.length(), expNorm.length()));
            return expNorm.regionMatches(true, 0, actNorm, 0, prefixLen);
        }
        return false;
    }

    static MatchResult verifyExactMatch(String expectedPrompt, CharSequence actualText,
                                          CharSequence hintText, boolean showingHint) {
        String expRaw = normalizeLineEndings(expectedPrompt);
        String expNorm = normalizePromptText(expectedPrompt);
        String actRaw = normalizeLineEndings(actualText);
        String actNorm = normalizePromptText(actualText);
        String expHash = shortSha256(expNorm);
        String actHash = shortSha256(actNorm);
        String cls = classifyText(actualText, hintText, showingHint, expNorm.length());

        if (expNorm.isEmpty()) {
            return new MatchResult(false, false, false, 0, actNorm.length(), expHash, actHash, cls, "EXPECTED_EMPTY");
        }
        if (showingHint) {
            return new MatchResult(false, false, false, expNorm.length(), actNorm.length(), expHash, actHash, cls, "SHOWING_HINT_TEXT");
        }
        if (actNorm.isEmpty()) {
            return new MatchResult(false, false, false, expNorm.length(), 0, expHash, actHash, cls, "ACTUAL_EMPTY");
        }
        if (CLASS_PLACEHOLDER_STALE_HINT_FALSE.equals(cls) || CLASS_PLACEHOLDER_TEXT.equals(cls)) {
            return new MatchResult(false, false, false, expNorm.length(), actNorm.length(), expHash, actHash, cls, "PLACEHOLDER_REPORTED_BY_ACCESSIBILITY");
        }
        if (expRaw.equals(actRaw)) {
            return new MatchResult(true, true, false, expNorm.length(), actNorm.length(), expHash, actHash, CLASS_POPULATED, "EXACT_MATCH");
        }
        if (expNorm.equals(actNorm)) {
            return new MatchResult(true, true, false, expNorm.length(), actNorm.length(), expHash, actHash, CLASS_POPULATED, "NORMALIZED_EXACT_MATCH");
        }
        boolean truncated = looksTruncatedForExpected(actualText, expectedPrompt);
        if (truncated) {
            String prefix = actNorm.replaceFirst("(?:\\.\\.\\.|…)$", "").trim();
            if (prefix.length() >= 16 && expNorm.startsWith(prefix)) {
                return new MatchResult(false, false, true, expNorm.length(), actNorm.length(), expHash, actHash, CLASS_TRUNCATED_CANDIDATE, "ACCESSIBILITY_TEXT_TRUNCATED_PREFIX_MATCH");
            }
            return new MatchResult(false, false, true, expNorm.length(), actNorm.length(), expHash, actHash, CLASS_TRUNCATED_CANDIDATE, "ACCESSIBILITY_TEXT_TRUNCATED");
        }
        return new MatchResult(false, false, false, expNorm.length(), actNorm.length(), expHash, actHash, CLASS_POPULATED, "TEXT_MISMATCH");
    }

    /** Scores an editable candidate inside the verified Meta AI window, rejecting search/suggestion/header fields. */
    static ComposerCandidate scoreCandidate(
        int index,
        String className,
        String viewId,
        String text,
        String hintText,
        boolean showingHint,
        boolean editable,
        boolean enabled,
        boolean visible,
        boolean focused,
        boolean password,
        int left,
        int top,
        int right,
        int bottom,
        int windowId,
        String parentClass,
        String parentId,
        int childCount,
        int winLeft,
        int winTop,
        int winRight,
        int winBottom,
        String expectedPrompt
    ) {
        int winW = Math.max(1, winRight - winLeft);
        int winH = Math.max(1, winBottom - winTop);
        int w = Math.max(0, right - left);
        int h = Math.max(0, bottom - top);
        int headerLimit = winTop + Math.round(winH * 0.16f);
        int minBottom = winTop + Math.round(winH * 0.35f);
        String idLow = safe(viewId).toLowerCase(Locale.ROOT);
        String hintLow = normalizePromptText(hintText).toLowerCase(Locale.ROOT);
        String parentIdLow = safe(parentId).toLowerCase(Locale.ROOT);

        String reject = "";
        if (!editable) reject = "NOT_EDITABLE";
        else if (!enabled) reject = "DISABLED";
        else if (!visible) reject = "NOT_VISIBLE";
        else if (password) reject = "PASSWORD";
        else if (w < 40 || h < 20) reject = "TOO_SMALL";
        else if (bottom <= headerLimit) reject = "IN_HEADER";
        else if (bottom < minBottom) reject = "ABOVE_COMPOSER_ZONE";
        else if (isSearchOrSuggestionField(idLow, hintLow, parentIdLow)) reject = "SEARCH_OR_SUGGESTION";

        if (!reject.isEmpty()) {
            return new ComposerCandidate(index, className, viewId, text, hintText, showingHint,
                editable, enabled, visible, focused, password, left, top, right, bottom,
                windowId, parentClass, parentId, childCount, -1000, true, reject);
        }

        int score = 0;
        // Strongly prefer WhatsApp / WhatsApp Clone primary chat composer IDs.
        if (idLow.endsWith(":id/entry") || idLow.endsWith(":id/chat_input")
            || idLow.endsWith(":id/compose_entry") || idLow.endsWith(":id/message_entry")
            || idLow.endsWith(":id/input_text") || idLow.endsWith(":id/edit_text_message")) {
            score += 600;
        } else if (idLow.contains("entry") || idLow.contains("composer") || idLow.contains("compose")) {
            score += 260;
        }
        if (parentIdLow.contains("input_layout") || parentIdLow.contains("entry")
            || parentIdLow.contains("footer") || parentIdLow.contains("composer")) {
            score += 180;
        }
        // Prefer standard EditText / AppCompatEditText / AutoCompleteTextView chat input classes.
        String clsLow = safe(className).toLowerCase(Locale.ROOT);
        if (clsLow.contains("edittext")) score += 120;
        // Prefer wider and taller (expanded multiline) fields positioned near the bottom edge.
        float widthRatio = w / (float) winW;
        float heightRatio = h / (float) winH;
        score += Math.min(200, Math.round(widthRatio * 220f));
        score += Math.min(180, Math.round(heightRatio * 420f));
        if (bottom >= winTop + Math.round(winH * 0.65f)) score += 120;
        if (focused) score += 60;

        // Content signal: exact/populated content beats stale placeholder or empty field.
        String normText = normalizePromptText(text);
        String expNorm = normalizePromptText(expectedPrompt);
        if (!showingHint && !normText.isEmpty() && !isPlaceholderLiteral(normText)) {
            if (!expNorm.isEmpty() && expNorm.equals(normText)) score += 500;
            else if (normText.length() > 25) score += 320;
            else score += 90;
        }
        if (isPlaceholderLiteral(hintText) || isPlaceholderLiteral(text)) {
            score += 40; // Still a real chat composer hint, unlike a search/suggestion box.
        }
        return new ComposerCandidate(index, className, viewId, text, hintText, showingHint,
            editable, enabled, visible, focused, password, left, top, right, bottom,
            windowId, parentClass, parentId, childCount, score, false, "");
    }

    static ComposerCandidate selectBestComposer(List<ComposerCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;
        ComposerCandidate best = null;
        for (ComposerCandidate c : candidates) {
            if (c == null || c.rejected) continue;
            if (best == null || c.score > best.score
                || (c.score == best.score && c.bottom > best.bottom)
                || (c.score == best.score && c.bottom == best.bottom && c.width() * c.height() > best.width() * best.height())) {
                best = c;
            }
        }
        return best;
    }

    static boolean isSearchOrSuggestionField(String idLow, String hintLow, String parentIdLow) {
        if (idLow.contains("search") || idLow.contains("suggestion") || idLow.contains("filter")
            || idLow.contains("toolbar_search") || idLow.contains("contact_search")) {
            return true;
        }
        if (parentIdLow.contains("search_bar") || parentIdLow.contains("search_view")
            || parentIdLow.contains("suggestions")) {
            return true;
        }
        return hintLow.equals("search") || hintLow.startsWith("search ")
            || hintLow.contains("suggestion") || hintLow.contains("find contact");
    }

    /** Maps screen/window coordinates to screenshot bitmap coordinates (handling cutouts/scaling/clone windows). */
    static IntRect mapBoundsToBitmap(
        int left, int top, int right, int bottom,
        int winLeft, int winTop, int winRight, int winBottom,
        int bmpWidth, int bmpHeight
    ) {
        if (bmpWidth <= 0 || bmpHeight <= 0) return new IntRect(0, 0, 0, 0);
        int winW = Math.max(1, winRight - winLeft);
        int winH = Math.max(1, winBottom - winTop);
        int sl = Math.round(((left - winLeft) / (float) winW) * bmpWidth);
        int st = Math.round(((top - winTop) / (float) winH) * bmpHeight);
        int sr = Math.round(((right - winLeft) / (float) winW) * bmpWidth);
        int sb = Math.round(((bottom - winTop) / (float) winH) * bmpHeight);
        sl = Math.max(0, Math.min(bmpWidth - 1, sl));
        st = Math.max(0, Math.min(bmpHeight - 1, st));
        sr = Math.max(sl, Math.min(bmpWidth, sr));
        sb = Math.max(st, Math.min(bmpHeight, sb));
        return new IntRect(sl, st, sr, sb);
    }

    /**
     * Computes a generous composer crop inside bitmap space covering expanded multiline text even when
     * accessibility reports stale single-line height (e.g. 81px) while the Send button sits bottom-right.
     */
    static IntRect computeComposerCrop(
        int nodeLeft, int nodeTop, int nodeRight, int nodeBottom,
        int winLeft, int winTop, int winRight, int winBottom,
        int bmpWidth, int bmpHeight,
        boolean expandForStaleSingleLine
    ) {
        IntRect mapped = mapBoundsToBitmap(nodeLeft, nodeTop, nodeRight, nodeBottom,
            winLeft, winTop, winRight, winBottom, bmpWidth, bmpHeight);
        if (mapped.isEmpty()) return mapped;
        int padX = Math.max(8, Math.round(bmpWidth * 0.02f));
        int padY = Math.max(8, Math.round(bmpWidth * 0.02f));
        int l = Math.max(0, mapped.left - padX);
        int r = Math.min(bmpWidth, Math.max(mapped.right + padX, Math.round(bmpWidth * 0.78f)));
        int t = Math.max(0, mapped.top - padY);
        int b = Math.min(bmpHeight, mapped.bottom + padY);
        if (expandForStaleSingleLine && mapped.height() < Math.round(bmpHeight * 0.08f)) {
            // Look upward safely inside the composer bar region (bottom 35% of screen) to catch multiline text
            // when WhatsApp Clone reported stale collapsed single-line bounds.
            int expandedTop = Math.max(Math.round(bmpHeight * 0.55f), mapped.bottom - Math.round(bmpHeight * 0.25f));
            t = Math.min(t, expandedTop);
        }
        return new IntRect(l, t, r, b);
    }

    /** Computes token overlap & prefix evidence for supplementary OCR (never sufficient alone for exact send). */
    static OcrSupplement evaluateOcrSupplement(String expectedPrompt, String recognizedText) {
        String ocrNorm = normalizePromptText(recognizedText);
        String expNorm = normalizePromptText(expectedPrompt);
        if (ocrNorm.isEmpty()) {
            return new OcrSupplement(true, 0, false, false, 0.0, "NO_TEXT_RECOGNIZED");
        }
        if (isPlaceholderLiteral(ocrNorm)) {
            return new OcrSupplement(true, ocrNorm.length(), true, false, 0.0, "OCR_SAW_PLACEHOLDER");
        }
        if (expNorm.isEmpty()) {
            return new OcrSupplement(true, ocrNorm.length(), false, false, 0.0, "EXPECTED_EMPTY");
        }
        int prefixLen = Math.min(18, Math.min(expNorm.length(), ocrNorm.length()));
        boolean prefix = prefixLen >= 10 && ocrNorm.toLowerCase(Locale.ROOT)
            .contains(expNorm.substring(0, prefixLen).toLowerCase(Locale.ROOT));
        Set<String> expTokens = tokenize(expNorm);
        Set<String> ocrTokens = tokenize(ocrNorm);
        int shared = 0;
        for (String tok : ocrTokens) if (expTokens.contains(tok)) shared++;
        double overlap = expTokens.isEmpty() ? 0.0 : shared / (double) Math.min(expTokens.size(), Math.max(1, ocrTokens.size()));
        String note = prefix ? "SUPPLEMENTARY_PREFIX_MATCH" : (overlap >= 0.45 ? "SUPPLEMENTARY_PARTIAL_OVERLAP" : "SUPPLEMENTARY_LOW_OVERLAP");
        return new OcrSupplement(true, ocrNorm.length(), false, prefix, Math.min(1.0, overlap), note);
    }

    private static Set<String> tokenize(String s) {
        Set<String> out = new HashSet<>();
        for (String part : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (part.length() >= 3) out.add(part);
        }
        return out;
    }

    private static String shortClass(String cls) {
        if (cls == null || cls.isEmpty()) return "?";
        int idx = cls.lastIndexOf('.');
        return idx >= 0 ? cls.substring(idx + 1) : cls;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
