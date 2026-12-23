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
 * Meaning-based Hindi semantic phrase selector for Sample 3D infographic labels (Version 1012).
 *
 * Replaces mechanical disconnected-token picking with contiguous, grammatically valid Hindi
 * phrase selection and post-selection validation:
 * - Never joins unrelated non-adjacent words into broken phrases.
 * - Preserves connecting postpositions (का, की, के, में, से, पर) when they form meaningful phrases.
 * - Normally selects 2–5 essential words; allows 0 words when an illustration is self-explanatory
 *   or when a meaningful phrase cannot be confidently extracted.
 * - Strictly preserves exact numerical values, amounts, percentages, dates, and units.
 * - Avoids redundant labels within the same page and across consecutive scenes.
 * - Marks whether the selected phrase is spoken verbatim in the scene narration so voice sync
 *   never fabricates word-level timestamps for non-verbatim labels.
 * - Never modifies the original script or voice-over.
 */
final class Sample4KeywordSelector {

    static final int MAX_WORDS = 5;
    static final int MIN_WORDS = 2;

    static final String REASON_KEPT_CONCISE = "KEPT_CONCISE";
    static final String REASON_SEMANTIC_PHRASE = "SEMANTIC_CONTIGUOUS_PHRASE";
    static final String REASON_NUMERIC_FACT_PHRASE = "SEMANTIC_NUMERIC_FACT_PHRASE";
    static final String REASON_COMPACTED = "SEMANTIC_CONTIGUOUS_PHRASE"; // Legacy alias preserved for callers
    static final String REASON_TEXT_FREE_FILLER = "ILLUSTRATION_SELF_EXPLANATORY";
    static final String REASON_SUPPRESSED_EMBEDDED_TEXT = "SUPPRESSED_EMBEDDED_TEXT";
    static final String REASON_DUPLICATE_SUPPRESSED = "DUPLICATE_SUPPRESSED";
    static final String REASON_LOW_CONFIDENCE_SUPPRESSED = "LOW_CONFIDENCE_SUPPRESSED";
    static final String REASON_EMPTY = "EMPTY";

    static final String CONFIDENCE_HIGH = "HIGH";
    static final String CONFIDENCE_MEDIUM = "MEDIUM";
    static final String CONFIDENCE_LOW = "LOW";

    private static final Pattern NUMBER_OR_FACT = Pattern.compile(".*[0-9०-९₹%].*");

    private static final Set<String> UNIT_WORDS = new HashSet<>(Arrays.asList(
        "लाख", "करोड़", "करोड़", "हजार", "हज़ार", "हज़ार", "रुपये", "रुपए", "रुपया",
        "प्रतिशत", "percent", "lakh", "crore", "thousand", "million",
        "महीने", "महीना", "माह", "साल", "वर्ष", "दिन", "घंटे", "मिनट", "सेकंड",
        "किलो", "लीटर", "ग्राम", "मीटर", "फीट", "ब्रेक-ईवन", "ब्रेक", "ईवन",
        "months", "month", "years", "year", "days", "day", "तारीख"
    ));

    private static final Set<String> POSTPOSITIONS = new HashSet<>(Arrays.asList(
        "का", "की", "के", "को", "में", "पर", "से", "ने", "तक", "लिए", "वाला", "वाली", "वाले"
    ));

    /** Postpositions allowed *between* two content words to preserve grammatical meaning. */
    private static final Set<String> INTERNAL_BINDERS = new HashSet<>(Arrays.asList(
        "का", "की", "के", "में", "से", "पर", "और", "या", "to", "-", "–", "/"
    ));

    private static final Set<String> CLAUSE_OPENERS = new HashSet<>(Arrays.asList(
        "अगर", "यदि", "जब", "तब", "क्योंकि", "लेकिन", "मगर", "परंतु", "तो", "कि", "अब", "फिर",
        "और", "या", "वैसे", "देखिए", "सुनिए", "सुनो", "चलिए", "आइए", "दोस्तों", "भाई",
        "मैं", "मैंने", "हम", "हमने", "तुम", "तुम्हें", "आप", "आपको", "वो", "वह", "वे", "यह", "ये",
        "इस", "उस", "इन", "उन", "अपनी", "अपने", "अपना", "मेरा", "मेरी", "मेरे", "हमारा", "हमारी",
        "बताऊँ", "बताऊं", "बताने", "दिखाने", "समझने", "सोचिए", "हाँ", "हां", "जी", "नमस्कार",
        "लगभग", "सिर्फ", "केवल", "मात्र", "बस", "एकदम", "बहुत", "ज्यादा", "अधिक"
    ));

    private static final Set<String> TRAILING_AUXILIARIES = new HashSet<>(Arrays.asList(
        "है", "हैं", "हूँ", "हूं", "था", "थी", "थे", "हो", "होता", "होती", "होते",
        "होगा", "होगी", "होंगे", "जाए", "जाता", "जाती", "जाते", "सकता", "सकती", "सकते",
        "कर", "करता", "करती", "करते", "किया", "गया", "गई", "गए", "दिया", "दी", "लिया",
        "रहा", "रही", "रहे", "होना", "होने", "करना", "करने", "चाहिए", "पड़ता", "पड़ती",
        "बढ़ता", "बढ़ती", "बढ़ते", "लगता", "लगती", "लगते", "मिलता", "मिलती", "मिलते",
        "वाला", "वाली", "वाले", "भी", "ही", "तो", "तक", "से", "में", "पर", "का", "की", "के", "को", "ने",
        "is", "are", "was", "were", "the", "a", "an", "of", "to", "in", "on", "for", "and", "or"
    ));

    private static final Set<String> FILLER_AND_STOPWORDS = new HashSet<>();
    static {
        FILLER_AND_STOPWORDS.addAll(POSTPOSITIONS);
        FILLER_AND_STOPWORDS.addAll(CLAUSE_OPENERS);
        FILLER_AND_STOPWORDS.addAll(TRAILING_AUXILIARIES);
        FILLER_AND_STOPWORDS.addAll(Arrays.asList(
            "किसी", "कोई", "कुछ", "सब", "सभी", "ऐसा", "ऐसी", "ऐसे", "जैसा", "वैसा",
            "जिसमें", "जिसका", "जिसकी", "जिसके", "जिसे", "यहाँ", "वहाँ", "कहाँ", "क्यों", "क्या", "कैसे"
        ));
    }

    private static final Set<String> BUSINESS_HIGH_VALUE = new HashSet<>(Arrays.asList(
        "निवेश", "पूंजी", "पूँजी", "लागत", "खर्च", "कमाई", "मुनाफा", "लाभ", "आय", "रेवेन्यू",
        "बिक्री", "ग्राहक", "बिजनेस", "व्यवसाय", "दुकान", "स्टोर", "मार्केट", "डिमांड",
        "गलती", "जोखिम", "नुकसान", "बचत", "कीमत", "रेट", "बजट", "फायदा", "सुरक्षा",
        "दबाव", "प्रगति", "शुरुआत", "बदलाव", "स्किल", "सीखें", "लक्ष्य", "सफलता", "भविष्य",
        "मेंटेनेंस", "सर्विस", "पैकेज", "कॉन्ट्रैक्ट", "इंस्टॉलेशन", "सफाई", "जांच", "जाँच",
        "रोडमैप", "रास्ता", "चरण", "कदम", "प्लान", "रणनीति", "प्रोजेक्ट", "आर्थिक", "निरंतर",
        "CCTV", "DVR", "NVR", "HDD", "RO", "प्यूरीफायर", "प्यूरिफायर", "कैमरा", "कैमरे",
        "पानी", "वॉटर", "वाटर", "बेचकर", "सौर", "पैनल", "बिजली", "मशीन", "प्रोडक्ट",
        "मोबाइल", "ऑनलाइन", "ऐप", "वेबसाइट", "वीडियो", "चैनल", "ब्रांड", "मार्केटिंग"
    ));

    private static final Set<String> SELF_EXPLANATORY_SINGLE = new HashSet<>(Arrays.asList(
        "हाँ", "हां", "जी", "तो", "अब", "देखिए", "सुनिए", "सुनो", "चलिए", "आइए", "दोस्तों",
        "भाई", "अच्छा", "ठीक", "नमस्कार", "धन्यवाद", "ok", "okay", "yes", "hi", "hello"
    ));

    static final class Selection {
        final String text;
        final List<String> words;
        final String reason;
        final boolean suppressed;
        final String confidence;
        final boolean verbatimSpoken;
        final String validationNote;

        Selection(String text, List<String> words, String reason, boolean suppressed) {
            this(text, words, reason, suppressed,
                suppressed ? CONFIDENCE_LOW : CONFIDENCE_HIGH, !suppressed, "");
        }

        Selection(String text, List<String> words, String reason, boolean suppressed,
                  String confidence, boolean verbatimSpoken, String validationNote) {
            this.text = text;
            this.words = Collections.unmodifiableList(words);
            this.reason = reason;
            this.suppressed = suppressed;
            this.confidence = confidence;
            this.verbatimSpoken = verbatimSpoken;
            this.validationNote = validationNote == null ? "" : validationNote;
        }

        int wordCount() {
            return words.size();
        }

        boolean hasNumericFact() {
            for (String w : words) {
                if (NUMBER_OR_FACT.matcher(w).matches()) return true;
            }
            return false;
        }
    }

    static final class ValidationResult {
        final boolean valid;
        final String issue;
        ValidationResult(boolean valid, String issue) {
            this.valid = valid;
            this.issue = issue == null ? "" : issue;
        }
    }

    private Sample4KeywordSelector() {}

    /**
     * Context-aware semantic Hindi phrase selection with cross-scene duplicate protection
     * and explicit grammatical validation.
     */
    static Selection selectSemantic(String rawLabel, String sceneScript, boolean hasIllustration,
                                    boolean hasEmbeddedText, Set<String> seenOnPage,
                                    Set<String> previousSceneLabels) {
        if (hasEmbeddedText) {
            return new Selection("", Collections.emptyList(), REASON_SUPPRESSED_EMBEDDED_TEXT, true,
                CONFIDENCE_HIGH, false, "Duplicate native label suppressed due to embedded source text");
        }
        String cleaned = cleanText(rawLabel);
        if (cleaned.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_EMPTY, true, CONFIDENCE_LOW, false, "Empty label");
        }
        List<String> tokens = splitWords(cleaned);
        if (tokens.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_EMPTY, true, CONFIDENCE_LOW, false, "No tokens");
        }
        if (hasIllustration && isPureFiller(tokens)) {
            return new Selection("", Collections.emptyList(), REASON_TEXT_FREE_FILLER, true,
                CONFIDENCE_HIGH, false, "Self-explanatory filler suppressed");
        }

        List<String> selected;
        String reason;
        String confidence;
        if (tokens.size() <= MAX_WORDS) {
            List<String> trimmed = trimEdgeFillers(tokens);
            selected = trimmed.isEmpty() ? tokens : trimmed;
            if (selected.isEmpty() || isPureFiller(selected)) {
                return new Selection("", Collections.emptyList(), REASON_TEXT_FREE_FILLER, true,
                    CONFIDENCE_HIGH, false, "Only filler words remained");
            }
            reason = hasNumericToken(selected) ? REASON_NUMERIC_FACT_PHRASE : REASON_KEPT_CONCISE;
            confidence = CONFIDENCE_HIGH;
        } else {
            Candidate best = bestContiguousPhrase(tokens);
            if (best == null) {
                return new Selection("", Collections.emptyList(), REASON_LOW_CONFIDENCE_SUPPRESSED, true,
                    CONFIDENCE_LOW, false, "No grammatically valid 2-5 word phrase found");
            }
            selected = best.words;
            reason = hasNumericToken(selected) ? REASON_NUMERIC_FACT_PHRASE : REASON_SEMANTIC_PHRASE;
            confidence = best.confidence;
        }

        ValidationResult vr = validatePhrase(selected, sceneScript != null ? sceneScript : cleaned, hasIllustration);
        if (!vr.valid) {
            if (hasIllustration) {
                return new Selection("", Collections.emptyList(), REASON_LOW_CONFIDENCE_SUPPRESSED, true,
                    CONFIDENCE_LOW, false, vr.issue);
            }
            confidence = CONFIDENCE_LOW;
        }

        String text = String.join(" ", selected).trim();
        if (text.isEmpty()) {
            return new Selection("", Collections.emptyList(), REASON_TEXT_FREE_FILLER, true,
                CONFIDENCE_HIGH, false, "Empty after trim");
        }

        String dedupe = dedupeKey(text);
        if (seenOnPage != null && !seenOnPage.add(dedupe)) {
            return new Selection("", Collections.emptyList(), REASON_DUPLICATE_SUPPRESSED, true,
                CONFIDENCE_HIGH, false, "Repeated within same scene");
        }
        if (hasIllustration && previousSceneLabels != null && previousSceneLabels.contains(dedupe)
            && !hasNumericToken(selected)) {
            return new Selection("", Collections.emptyList(), REASON_DUPLICATE_SUPPRESSED, true,
                CONFIDENCE_MEDIUM, false, "Repeated non-numeric phrase from previous scene");
        }

        boolean verbatim = isVerbatimInScript(text, sceneScript != null ? sceneScript : cleaned);
        String note = verbatim ? "" : "Phrase not matched verbatim in scene script; use phrase-segment sync";
        return new Selection(text, selected, reason, false, confidence, verbatim, note);
    }

    /** Backward-compatible overload used across existing callers and tests. */
    static Selection select(String rawLabel, boolean hasIllustration, boolean hasEmbeddedText, Set<String> seenOnPage) {
        return selectSemantic(rawLabel, rawLabel, hasIllustration, hasEmbeddedText, seenOnPage, null);
    }

    /** Convenience overload for single-label selection without page deduplication or embedded-text override. */
    static Selection select(String rawLabel, boolean hasIllustration) {
        return selectSemantic(rawLabel, rawLabel, hasIllustration, false, null, null);
    }

    /** Selects concise heading text (max 5 words), keeping exact contiguous spoken words. */
    static Selection selectHeading(String rawHeading, boolean hasEmbeddedText) {
        return selectSemantic(rawHeading, rawHeading, false, hasEmbeddedText, null, null);
    }

    /** Validates grammatical cohesion, word cap, edge connectors, and filler rules for a phrase. */
    static ValidationResult validatePhrase(List<String> words, String originalScript, boolean hasIllustration) {
        if (words == null || words.isEmpty()) {
            return new ValidationResult(false, "EMPTY_PHRASE");
        }
        if (words.size() > MAX_WORDS) {
            return new ValidationResult(false, "EXCEEDS_MAX_5_WORDS");
        }
        String first = normToken(words.get(0));
        String last = normToken(words.get(words.size() - 1));
        if (POSTPOSITIONS.contains(first) || "और".equals(first) || "या".equals(first)
            || "कि".equals(first) || "अगर".equals(first) || "यदि".equals(first)) {
            return new ValidationResult(false, "DANGLING_START_CONNECTOR:" + first);
        }
        if (words.size() > 1 && (POSTPOSITIONS.contains(last) || "और".equals(last) || "या".equals(last)
            || "कि".equals(last) || "अगर".equals(last) || "यदि".equals(last) || "ने".equals(last))) {
            return new ValidationResult(false, "DANGLING_END_CONNECTOR:" + last);
        }
        if (words.size() == 1 && hasIllustration && !isNumericOrUnit(words.get(0))
            && !BUSINESS_HIGH_VALUE.contains(first) && !BUSINESS_HIGH_VALUE.contains(first.toUpperCase(Locale.ROOT))) {
            return new ValidationResult(false, "SINGLE_NON_ESSENTIAL_WORD");
        }
        if (isPureFiller(words)) {
            return new ValidationResult(false, "PURE_FILLER_PHRASE");
        }
        // Check contiguous appearance in source script when provided to prevent disconnected word salad.
        if (originalScript != null && !originalScript.trim().isEmpty() && words.size() >= 2) {
            String joined = dedupeKey(String.join(" ", words));
            String normSrc = dedupeKey(originalScript);
            if (!normSrc.contains(joined)) {
                return new ValidationResult(false, "NON_CONTIGUOUS_PHRASE");
            }
        }
        return new ValidationResult(true, "");
    }

    /** True when the exact phrase appears contiguously in the source narration script. */
    static boolean isVerbatimInScript(String phrase, String script) {
        if (phrase == null || phrase.trim().isEmpty() || script == null || script.trim().isEmpty()) {
            return false;
        }
        return dedupeKey(script).contains(dedupeKey(phrase));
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

    private static final class Candidate {
        final List<String> words;
        final double score;
        final String confidence;
        Candidate(List<String> words, double score, String confidence) {
            this.words = words;
            this.score = score;
            this.confidence = confidence;
        }
    }

    /**
     * Evaluates every contiguous 2–5 word window inside the clause and picks the highest-meaning
     * grammatically complete phrase — NEVER jumping across unrelated words.
     */
    private static Candidate bestContiguousPhrase(List<String> tokens) {
        int n = tokens.size();
        Candidate best = null;
        int totalNumericInClause = 0;
        for (String t : tokens) {
            if (NUMBER_OR_FACT.matcher(t).matches()) totalNumericInClause++;
        }

        for (int start = 0; start < n; start++) {
            String firstNorm = normToken(tokens.get(start));
            if (CLAUSE_OPENERS.contains(firstNorm) && !isNumericOrUnit(tokens.get(start)) && !hasBusinessValue(tokens.get(start))) {
                continue;
            }
            if (POSTPOSITIONS.contains(firstNorm) || "और".equals(firstNorm) || "या".equals(firstNorm)) {
                continue;
            }
            for (int len = MIN_WORDS; len <= MAX_WORDS && start + len <= n; len++) {
                int end = start + len;
                String lastNorm = normToken(tokens.get(end - 1));
                if (POSTPOSITIONS.contains(lastNorm) || "और".equals(lastNorm) || "या".equals(lastNorm)
                    || "कि".equals(lastNorm) || "अगर".equals(lastNorm) || "यदि".equals(lastNorm)) {
                    continue;
                }
                List<String> slice = tokens.subList(start, end);
                if (isPureFiller(slice)) continue;
                // Avoid ending with weak sentence auxiliaries (e.g. "सकती है", "होता है", "बढ़ता").
                if (TRAILING_AUXILIARIES.contains(lastNorm) && !isNumericOrUnit(tokens.get(end - 1))) {
                    continue;
                }
                // Avoid starting with a bare auxiliary verb.
                if (TRAILING_AUXILIARIES.contains(firstNorm) && !isNumericOrUnit(tokens.get(start))) {
                    continue;
                }

                double score = 0.0;
                int contentCount = 0;
                int numericCount = 0;
                int binderCount = 0;
                for (int i = 0; i < slice.size(); i++) {
                    String w = slice.get(i);
                    String norm = normToken(w);
                    if (NUMBER_OR_FACT.matcher(w).matches()) {
                        score += 120.0;
                        numericCount++;
                        contentCount++;
                    } else if (UNIT_WORDS.contains(norm)) {
                        score += 75.0;
                        contentCount++;
                    } else if (hasBusinessValue(w)) {
                        score += 55.0;
                        contentCount++;
                    } else if (INTERNAL_BINDERS.contains(norm)) {
                        if (i > 0 && i < slice.size() - 1) {
                            score += 18.0; // Natural Hindi linker ("काम का दबाव", "1 से 3 लाख")
                            binderCount++;
                        } else {
                            score -= 60.0;
                        }
                    } else if (FILLER_AND_STOPWORDS.contains(norm)) {
                        score -= 22.0;
                    } else {
                        int cpLen = w.codePointCount(0, w.length());
                        score += cpLen >= 4 ? 28.0 : cpLen >= 3 ? 20.0 : 10.0;
                        contentCount++;
                    }
                }
                // Strongly reward keeping all numbers from a numeric clause together when <= 5 words.
                if (totalNumericInClause > 0 && numericCount > 0) {
                    score += 80.0 * numericCount;
                    if (numericCount == totalNumericInClause) score += 60.0;
                }
                // Penalize phrases that lack enough real content words.
                if (contentCount < 1 || (contentCount == 1 && numericCount == 0 && len >= 3)) {
                    continue;
                }
                // Slight preference for compact 2–4 word punchy phrases when score ties.
                if (len == 3) score += 10.0;
                else if (len == 2 || len == 4) score += 6.0;
                // Reward natural Hindi "X का/की/के Y" cohesion.
                if (binderCount == 1 && contentCount >= 2 && len <= 4) score += 16.0;

                String conf = (numericCount > 0 || (contentCount >= 2 && score >= 90.0))
                    ? CONFIDENCE_HIGH : (score >= 45.0 ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW);

                if (best == null || score > best.score) {
                    best = new Candidate(new ArrayList<>(slice), score, conf);
                }
            }
        }
        // Fallback: if a single strong numeric token exists with an adjacent unit/word.
        if (best == null) {
            for (int i = 0; i < n; i++) {
                if (NUMBER_OR_FACT.matcher(tokens.get(i)).matches()) {
                    int s = Math.max(0, i);
                    int e = Math.min(n, i + 2);
                    List<String> pair = new ArrayList<>(tokens.subList(s, e));
                    if (pair.size() <= MAX_WORDS) {
                        return new Candidate(pair, 100.0, CONFIDENCE_MEDIUM);
                    }
                }
            }
        }
        return (best != null && !CONFIDENCE_LOW.equals(best.confidence)) ? best : null;
    }

    private static List<String> trimEdgeFillers(List<String> tokens) {
        int l = 0, r = tokens.size();
        while (l < r && r - l > 1) {
            String n = normToken(tokens.get(l));
            if (isNumericOrUnit(tokens.get(l)) || hasBusinessValue(tokens.get(l))) break;
            if (SELF_EXPLANATORY_SINGLE.contains(n) || "अगर".equals(n) || "यदि".equals(n)
                || "कि".equals(n) || "और".equals(n) || "या".equals(n) || "तो".equals(n)
                || POSTPOSITIONS.contains(n)) {
                l++;
            } else {
                break;
            }
        }
        while (r > l + 1) {
            String n = normToken(tokens.get(r - 1));
            if (isNumericOrUnit(tokens.get(r - 1)) || hasBusinessValue(tokens.get(r - 1))) break;
            if (POSTPOSITIONS.contains(n) || "और".equals(n) || "या".equals(n) || "है".equals(n)
                || "हैं".equals(n) || "था".equals(n) || "थी".equals(n) || "थे".equals(n)) {
                r--;
            } else {
                break;
            }
        }
        return new ArrayList<>(tokens.subList(l, r));
    }

    private static boolean hasBusinessValue(String token) {
        String norm = normToken(token);
        return BUSINESS_HIGH_VALUE.contains(norm) || BUSINESS_HIGH_VALUE.contains(norm.toUpperCase(Locale.ROOT));
    }

    private static boolean hasNumericToken(List<String> tokens) {
        for (String t : tokens) {
            if (NUMBER_OR_FACT.matcher(t).matches()) return true;
        }
        return false;
    }

    private static boolean isPureFiller(List<String> tokens) {
        for (String t : tokens) {
            if (isNumericOrUnit(t) || hasBusinessValue(t)) return false;
            String n = normToken(t);
            if (!n.isEmpty() && !SELF_EXPLANATORY_SINGLE.contains(n) && !FILLER_AND_STOPWORDS.contains(n)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNumericOrUnit(String token) {
        if (token == null) return false;
        if (NUMBER_OR_FACT.matcher(token).matches()) return true;
        return UNIT_WORDS.contains(normToken(token));
    }

    private static String cleanText(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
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
}
