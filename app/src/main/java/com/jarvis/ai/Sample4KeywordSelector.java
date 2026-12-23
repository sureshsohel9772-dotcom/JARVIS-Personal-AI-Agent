package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Semantic Hindi keyword selector for Sample 3D infographic labels.
 *
 * Enforces:
 * - Only 2–5 essential Hindi words per illustration when text is necessary.
 * - Never renders full narration sentences or paragraphs.
 * - Suppresses text when an illustration is self-explanatory or image has embedded text.
 * - Strictly preserves numerical facts, amounts, percentages, dates, and business units.
 * - Never modifies the original script or voice-over.
 */
final class Sample4KeywordSelector {

    static final int MAX_WORDS = 5;
    static final int MIN_WORDS = 2;

    static final String REASON_KEPT_CONCISE = "KEPT_CONCISE";
    static final String REASON_COMPACTED = "COMPACTED_TO_KEYWORDS";
    static final String REASON_TEXT_FREE_FILLER = "ILLUSTRATION_SELF_EXPLANATORY";
    static final String REASON_SUPPRESSED_EMBEDDED_TEXT = "SUPPRESSED_EMBEDDED_TEXT";
    static final String REASON_DUPLICATE_SUPPRESSED = "DUPLICATE_SUPPRESSED";
    static final String REASON_EMPTY = "EMPTY";

    private static final Pattern NUMBER_OR_FACT = Pattern.compile(
        ".*[0-9०-९₹%].*"
    );

    private static final Set<String> UNIT_WORDS = new HashSet<>(Arrays.asList(
        "लाख", "करोड़", "करोड़", "हजार", "हज़ार", "हज़ार", "रुपये", "रुपए", "रुपया",
        "प्रतिशत", "percent", "lakh", "crore", "thousand", "million",
        "महीने", "महीना", "माह", "साल", "वर्ष", "दिन", "घंटे", "मिनट", "सेकंड",
        "किलो", "लीटर", "ग्राम", "मीटर", "फीट", "ब्रेक-ईवन", "ब्रेक", "ईवन",
        "months", "month", "years", "year", "days", "day"
    ));

    private static final Set<String> BUSINESS_HIGH_VALUE = new HashSet<>(Arrays.asList(
        "निवेश", "पूंजी", "पूँजी", "लागत", "खर्च", "कमाई", "मुनाफा", "लाभ", "आय", "रेवेन्यू",
        "बिक्री", "ग्राहक", "बिजनेस", "व्यवसाय", "दुकान", "स्टोर", "मार्केट", "डिमांड",
        "गलती", "जोखिम", "नुकसान", "बचत", "कीमत", "रेट", "बजट", "फायदा",
        "मेंटेनेंस", "सर्विस", "पैकेज", "कॉन्ट्रैक्ट", "इंस्टॉलेशन", "सफाई", "जांच", "जाँच",
        "रोडमैप", "रास्ता", "चरण", "कदम", "प्लान", "रणनीति", "प्रोजेक्ट",
        "CCTV", "DVR", "NVR", "HDD", "RO", "प्यूरीफायर", "प्यूरिफायर", "कैमरा", "कैमरे",
        "पानी", "वॉटर", "वाटर", "बेचकर", "सौर", "पैनल", "बिजली", "मशीन", "प्रोडक्ट",
        "मोबाइल", "ऑनलाइन", "ऐप", "वेबसाइट", "वीडियो", "चैनल", "ब्रांड", "मार्केटिंग"
    ));

    private static final Set<String> FILLER_AND_STOPWORDS = new HashSet<>(Arrays.asList(
        "है", "हैं", "हूँ", "हूं", "था", "थी", "थे", "हो", "होता", "होती", "होते", "होगा", "होगी",
        "होंगे", "जाए", "जाता", "जाती", "जाते", "सकते", "सकता", "सकती", "कर", "करना", "करने",
        "करें", "करेगा", "करता", "करती", "किया", "गया", "गई", "गए", "दिया", "दी", "लिया",
        "का", "की", "के", "को", "ने", "में", "पर", "से", "तक", "ही", "भी", "तो", "कि",
        "और", "या", "लेकिन", "मगर", "क्योंकि", "अगर", "यदि", "जब", "तब", "अब", "फिर",
        "यह", "ये", "वह", "वे", "इस", "उस", "इन", "उन", "किसी", "कोई", "कुछ", "सब", "सभी",
        "बहुत", "ज्यादा", "अधिक", "लगभग", "सिर्फ", "केवल", "मात्र", "बस", "एकदम",
        "मैं", "मैंने", "हम", "तुम", "तुम्हें", "आप", "आपको", "तेरा", "मेरा", "हमारा",
        "ऐसा", "ऐसी", "ऐसे", "जैसा", "वैसा", "वाला", "वाली", "वाले", "रहा", "रही", "रहे",
        "बताऊँ", "बताऊं", "बताने", "दिखाने", "समझने", "सोचिए", "देखिए", "सुनिए", "सुनो",
        "चलिए", "आइए", "दोस्तों", "भाई", "हाँ", "हां", "जी", "नमस्कार", "अच्छा", "वो", "वैसे",
        "जिसमें", "जिसका", "जिसकी", "जिसके", "जिसे", "यहाँ", "वहाँ", "कहाँ", "क्यों",
        "is", "are", "was", "were", "the", "a", "an", "of", "to", "in", "on", "for", "and", "or"
    ));

    private static final Set<String> SELF_EXPLANATORY_SINGLE = new HashSet<>(Arrays.asList(
        "हाँ", "हां", "जी", "तो", "अब", "देखिए", "सुनिए", "सुनो", "चलिए", "आइए", "दोस्तों",
        "अच्छा", "ठीक", "नमस्कार", "धन्यवाद", "ok", "okay", "yes", "hi", "hello"
    ));

    static final class Selection {
        final String text;
        final List<String> words;
        final String reason;
        final boolean suppressed;

        Selection(String text, List<String> words, String reason, boolean suppressed) {
            this.text = text;
            this.words = Collections.unmodifiableList(words);
            this.reason = reason;
            this.suppressed = suppressed;
        }

        int wordCount() {
            return words.size();
        }
    }

    private Sample4KeywordSelector() {}

    /**
     * Selects up to 5 essential Hindi words from a source label/phrase without altering numbers or facts.
     */
    static Selection select(String rawLabel, boolean hasIllustration, boolean hasEmbeddedText, Set<String> seenOnPage) {
        if (hasEmbeddedText) {
            return new Selection("", Collections.emptyList(), REASON_SUPPRESSED_EMBEDDED_TEXT, true);
        }
        String cleaned = cleanText(rawLabel);
        if (cleaned.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_EMPTY, true);
        }
        List<String> tokens = splitWords(cleaned);
        if (tokens.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_EMPTY, true);
        }
        // When an illustration communicates a bare greeting/filler on its own, display no text.
        if (hasIllustration && tokens.size() == 1 && SELF_EXPLANATORY_SINGLE.contains(normToken(tokens.get(0)))
            && !isNumericOrUnit(tokens.get(0))) {
            return new Selection("", Collections.emptyList(), REASON_TEXT_FREE_FILLER, true);
        }

        List<String> selected;
        String reason;
        if (tokens.size() <= MAX_WORDS) {
            selected = tokens;
            reason = REASON_KEPT_CONCISE;
        } else {
            selected = compactToKeywords(tokens, MAX_WORDS);
            reason = REASON_COMPACTED;
        }

        String text = String.join(" ", selected).trim();
        if (text.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_TEXT_FREE_FILLER, true);
        }

        if (seenOnPage != null) {
            String dedupeKey = dedupeKey(text);
            if (!seenOnPage.add(dedupeKey)) {
                return new Selection("", Collections.emptyList(), REASON_DUPLICATE_SUPPRESSED, true);
            }
        }
        return new Selection(text, selected, reason, false);
    }

    /** Convenience overload for single-label selection without page deduplication or embedded-text override. */
    static Selection select(String rawLabel, boolean hasIllustration) {
        return select(rawLabel, hasIllustration, false, null);
    }

    /** Selects concise heading text (max 5 words), keeping exact source words. */
    static Selection selectHeading(String rawHeading, boolean hasEmbeddedText) {
        return select(rawHeading, false, hasEmbeddedText, null);
    }

    /** True when the word carries a digit, rupee symbol, percentage, or key numeric unit. */
    static boolean isImportantWord(String word, boolean beatHighlighted) {
        if (word == null || word.isEmpty()) return false;
        if (isNumericOrUnit(word)) return true;
        String norm = normToken(word);
        if (BUSINESS_HIGH_VALUE.contains(norm) || BUSINESS_HIGH_VALUE.contains(norm.toUpperCase(Locale.ROOT))) {
            return true;
        }
        return beatHighlighted && !FILLER_AND_STOPWORDS.contains(norm);
    }

    private static boolean isNumericOrUnit(String token) {
        if (token == null) return false;
        if (NUMBER_OR_FACT.matcher(token).matches()) return true;
        return UNIT_WORDS.contains(normToken(token));
    }

    private static String cleanText(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        // Remove decorative trailing ellipses / sentence dandas so keyword chips stay clean.
        s = s.replaceAll("^[\\p{Punct}…।—–]+", "").replaceAll("[।,;:.—–]+$", "").trim();
        return s;
    }

    static List<String> splitWords(String text) {
        String clean = text == null ? "" : text.trim().replaceAll("\\s+", " ");
        if (clean.isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String t : clean.split(" ")) {
            String trimmed = t.replaceAll("^[,;।—–]+", "").replaceAll("[,;।—–]+$", "").trim();
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return out;
    }

    private static String normToken(String token) {
        return token.replaceAll("[?!.,;।…—–()\"'`]+", "").trim().toLowerCase(Locale.ROOT);
    }

    private static String dedupeKey(String text) {
        return text.replaceAll("[?!.,;।…—–\\s]+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static int scoreToken(List<String> tokens, int idx) {
        String t = tokens.get(idx);
        String norm = normToken(t);
        if (NUMBER_OR_FACT.matcher(t).matches()) return 100;
        if (UNIT_WORDS.contains(norm)) return 92;
        // Preserve range connectors ("से", "to", "-") strictly between two numeric/unit tokens.
        if ((norm.equals("से") || norm.equals("to") || t.equals("-") || t.equals("–"))
            && idx > 0 && idx + 1 < tokens.size()
            && isNumericOrUnit(tokens.get(idx - 1)) && isNumericOrUnit(tokens.get(idx + 1))) {
            return 88;
        }
        if (BUSINESS_HIGH_VALUE.contains(norm) || BUSINESS_HIGH_VALUE.contains(norm.toUpperCase(Locale.ROOT))) {
            return 78;
        }
        if (FILLER_AND_STOPWORDS.contains(norm)) return 5;
        // Content words (nouns/verbs/adjectives) get higher priority than short particles.
        int cpLen = t.codePointCount(0, t.length());
        return cpLen >= 4 ? 50 : cpLen >= 3 ? 38 : 24;
    }

    /** Picks up to maxWords highest-value tokens while preserving exact original script order. */
    private static List<String> compactToKeywords(List<String> tokens, int maxWords) {
        int n = tokens.size();
        Integer[] indices = new Integer[n];
        int[] scores = new int[n];
        for (int i = 0; i < n; i++) {
            indices[i] = i;
            scores[i] = scoreToken(tokens, i);
        }
        Arrays.sort(indices, (a, b) -> {
            int cmp = Integer.compare(scores[b], scores[a]);
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });
        List<Integer> picked = new ArrayList<>(maxWords);
        for (int i = 0; i < n && picked.size() < maxWords; i++) {
            int idx = indices[i];
            if (scores[idx] <= 5 && picked.size() >= MIN_WORDS) continue;
            picked.add(idx);
        }
        if (picked.isEmpty()) {
            for (int i = 0; i < Math.min(maxWords, n); i++) picked.add(i);
        }
        Collections.sort(picked);
        List<String> result = new ArrayList<>(picked.size());
        for (int idx : picked) result.add(tokens.get(idx));
        return result;
    }
}
