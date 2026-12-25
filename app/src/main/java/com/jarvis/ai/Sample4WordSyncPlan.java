package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Voice-over synchronized animation clock for Sample 3D Hindi typography (Version 1018).
 *
 * Strict honest synchronization priority order:
 * 1. VOSK_EXACT_ALIGNMENT (every displayed word backed by a validated Vosk timestamp).
 * 2. HYBRID_ALIGNMENT (validated Vosk timestamps consumed for matched words + acoustic/interpolated fallback for gaps or non-verbatim phrases).
 * 3. PHRASE_LEVEL_ALIGNMENT (non-verbatim summarized label with no Vosk anchor).
 * 4. ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING (measured 20ms RMS active-speech/pause envelope).
 * 5. SCRIPT_WEIGHTED_PHRASE_FALLBACK (conservative script-weight estimate).
 *
 * Never discards valid Vosk timestamps just because one word missed or a label is summarized.
 * Never claims VOSK_EXACT_ALIGNMENT unless validated Vosk timestamps are genuinely consumed.
 */
final class Sample4WordSyncPlan {

    static final String MODE_VOSK_EXACT = "VOSK_EXACT_ALIGNMENT";
    static final String MODE_HYBRID = "HYBRID_ALIGNMENT";
    static final String MODE_EXACT_WORD_TIMING = "EXACT_WORD_TIMING";
    static final String MODE_PHRASE_LEVEL_ALIGNMENT = "PHRASE_LEVEL_ALIGNMENT";
    static final String MODE_ACOUSTIC_PAUSE_ASSISTED = "ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING";
    static final String MODE_PHRASE_FALLBACK = "SCRIPT_WEIGHTED_PHRASE_FALLBACK";

    static final String CONFIDENCE_HIGH = "HIGH";
    static final String CONFIDENCE_MEDIUM = "MEDIUM";
    static final String CONFIDENCE_LOW = "LOW";

    static final long MIN_REVEAL_MS = 110L;
    static final long MAX_REVEAL_MS = 280L;
    static final long HIGHLIGHT_FADE_MS = 220L;

    /** Genuine external/forced-aligned timestamp span for a spoken word or phrase. */
    static final class AlignedSpan {
        final long startMs;
        final long endMs;
        final boolean exactWord;
        final double confidence;
        final boolean interpolated;
        final String matchType;

        AlignedSpan(long startMs, long endMs, boolean exactWord) {
            this(startMs, endMs, exactWord, exactWord ? 0.90 : 0.0, !exactWord,
                exactWord ? "EXACT" : "INTERPOLATED");
        }

        AlignedSpan(long startMs, long endMs, boolean exactWord, double confidence,
                    boolean interpolated, String matchType) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs + 40L, endMs);
            this.exactWord = exactWord;
            this.confidence = Math.max(0.0, Math.min(1.0, Double.isFinite(confidence) ? confidence : 0.0));
            this.interpolated = interpolated;
            this.matchType = matchType == null || matchType.isEmpty()
                ? (exactWord ? "EXACT" : "INTERPOLATED") : matchType;
        }
    }

    static final class WordTiming {
        final String word;
        final long startMs;
        final long endMs;
        final long revealMs;
        final long highlightStartMs;
        final long highlightEndMs;
        final boolean highlightable;
        final boolean voskBacked;
        final double confidence;
        final String matchType;

        WordTiming(String word, long startMs, long endMs, long revealMs,
                   long highlightStartMs, long highlightEndMs, boolean highlightable) {
            this(word, startMs, endMs, revealMs, highlightStartMs, highlightEndMs, highlightable,
                false, 0.0, "ESTIMATED");
        }

        WordTiming(String word, long startMs, long endMs, long revealMs,
                   long highlightStartMs, long highlightEndMs, boolean highlightable,
                   boolean voskBacked, double confidence, String matchType) {
            this.word = word;
            this.startMs = startMs;
            this.endMs = Math.max(startMs + 40L, endMs);
            this.revealMs = Math.max(40L, Math.min(revealMs, this.endMs - startMs + 60L));
            this.highlightStartMs = Math.max(this.endMs, highlightStartMs);
            this.highlightEndMs = Math.max(this.highlightStartMs + 40L, highlightEndMs);
            this.highlightable = highlightable;
            this.voskBacked = voskBacked;
            this.confidence = Math.max(0.0, Math.min(1.0, confidence));
            this.matchType = matchType == null || matchType.isEmpty()
                ? (voskBacked ? "EXACT" : "ESTIMATED") : matchType;
        }

        boolean isVisible(long ms) {
            return ms >= startMs;
        }

        /** Smooth 0 -> 1 left-to-right scroll-in progress for the complete word. */
        float revealProgress(long ms) {
            if (ms < startMs) return 0f;
            if (ms >= startMs + revealMs) return 1f;
            return Sample4PagePlan.ease((ms - startMs) / (float) Math.max(1L, revealMs));
        }

        /** Horizontal offset in pixels (negative = left, 0 = final stable resting position). */
        float scrollOffsetX(long ms, float slideDistancePx) {
            float p = revealProgress(ms);
            return -slideDistancePx * (1f - p);
        }

        /** Smooth 0 -> 1 highlight progress from Navy #15365B to Cyan #008EAF, strictly AFTER speech ends. */
        float highlightProgress(long ms) {
            if (!highlightable || ms < highlightStartMs) return 0f;
            if (ms >= highlightEndMs) return 1f;
            return Sample4PagePlan.ease((ms - highlightStartMs) / (float) Math.max(1L, highlightEndMs - highlightStartMs));
        }

        int colorAt(long ms, int primaryColor, int highlightColor) {
            return Sample4Typography.interpolateColor(primaryColor, highlightColor, highlightProgress(ms));
        }
    }

    final List<WordTiming> words;
    final String alignmentMode;
    final String confidence;
    final boolean exactWordAligned;
    final boolean verbatimLabel;
    final long labelStartMs;
    final long settledMs;
    final int exactWordCount;
    final int estimatedWordCount;
    final double avgConfidence;
    final long spokenStartMs;
    final long spokenEndMs;
    final long syncErrorMs;

    private Sample4WordSyncPlan(List<WordTiming> words, String alignmentMode, String confidence,
                                boolean exactWordAligned, boolean verbatimLabel,
                                long labelStartMs, long settledMs,
                                int exactWordCount, int estimatedWordCount, double avgConfidence,
                                long spokenStartMs, long spokenEndMs, long syncErrorMs) {
        this.words = Collections.unmodifiableList(words);
        this.alignmentMode = alignmentMode;
        this.confidence = confidence;
        this.exactWordAligned = exactWordAligned;
        this.verbatimLabel = verbatimLabel;
        this.labelStartMs = labelStartMs;
        this.settledMs = settledMs;
        this.exactWordCount = Math.max(0, exactWordCount);
        this.estimatedWordCount = Math.max(0, estimatedWordCount);
        this.avgConfidence = Math.max(0.0, Math.min(1.0, avgConfidence));
        this.spokenStartMs = spokenStartMs;
        this.spokenEndMs = Math.max(spokenStartMs, spokenEndMs);
        this.syncErrorMs = Math.max(0L, syncErrorMs);
    }

    boolean isEmpty() {
        return words.isEmpty();
    }

    boolean usesVoskTimestamps() {
        return exactWordCount > 0;
    }

    /** Normalized lookup handling exact word, stripped edge punctuation, and Devanagari/English normalization. */
    static AlignedSpan lookupSpan(Map<String, AlignedSpan> map, String word) {
        if (map == null || map.isEmpty() || word == null) return null;
        String trimmed = word.trim();
        if (trimmed.isEmpty()) return null;
        AlignedSpan direct = map.get(trimmed);
        if (direct != null) return direct;
        String stripped = HindiScriptForcedAligner.stripEdgePunctuation(trimmed);
        if (!stripped.isEmpty()) {
            AlignedSpan s = map.get(stripped);
            if (s != null) return s;
        }
        String norm = HindiScriptForcedAligner.normalizeToken(trimmed);
        if (!norm.isEmpty()) {
            AlignedSpan n = map.get(norm);
            if (n != null) return n;
        }
        return null;
    }

    private static final java.util.Set<String> COMMON_FUNCTION_WORDS = new java.util.HashSet<>(
        java.util.Arrays.asList("में", "या", "और", "के", "की", "का", "से", "को", "पर", "ने",
            "तो", "भी", "ही", "कि", "ये", "यह", "वो", "वह", "इस", "उस", "है", "हैं", "था", "थी", "थे",
            "of", "to", "in", "on", "or", "and", "the", "a", "an", "is", "are")
    );

    /** Authoritative monotonic Vosk cue shared by icon scheduling, text scheduling, and reporting. */
    static final class ClauseSemanticAnchor {
        final long cueStartMs;
        final long cueEndMs;
        final long clauseEndMs;
        final int matchedCount;
        final int targetCount;
        final double confidence;
        final int rangeStartIdx;
        final int rangeEndIdx;
        final int nextCursor;

        ClauseSemanticAnchor(long cueStartMs, long cueEndMs, long clauseEndMs,
                             int matchedCount, int targetCount, double confidence,
                             int rangeStartIdx, int rangeEndIdx, int nextCursor) {
            this.cueStartMs = cueStartMs;
            this.cueEndMs = Math.max(cueStartMs, cueEndMs);
            this.clauseEndMs = Math.max(this.cueEndMs, clauseEndMs);
            this.matchedCount = Math.max(0, matchedCount);
            this.targetCount = Math.max(0, targetCount);
            this.confidence = Math.max(0.0, Math.min(1.0, Double.isFinite(confidence) ? confidence : 0.0));
            this.rangeStartIdx = rangeStartIdx;
            this.rangeEndIdx = rangeEndIdx;
            this.nextCursor = Math.max(0, nextCursor);
        }
    }

    /**
     * Single authoritative Vosk phrase locator (V1020):
     * 1. Locates the beat's FULL clause monotonically inside `orderedEntries` via sliding-window
     *    normalized token matching so a lone repeated stopword ("में", "या", "के", ...) can NEVER
     *    drag an illustration back to an earlier unrelated occurrence.
     * 2. Inside that exact clause window `[rangeStartIdx..rangeEndIdx]`, matches `semanticWords`
     *    (or the first meaningful content token if suppressed) so icons and Hindi text lock to
     *    the exact same spoken cue.
     */
    static ClauseSemanticAnchor resolveClauseAndSemanticAnchor(
        String clauseText,
        List<String> semanticWords,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries,
        Map<String, AlignedSpan> fallbackMap,
        int minCursor,
        long preferredStartMs,
        long sceneStart,
        long sceneEnd
    ) {
        List<String> clauseTokens = HindiScriptForcedAligner.tokenizeOriginal(clauseText);
        if (orderedEntries != null && !orderedEntries.isEmpty() && !clauseTokens.isEmpty()) {
            List<String> clauseNorms = new ArrayList<>(clauseTokens.size());
            for (String t : clauseTokens) {
                String n = HindiScriptForcedAligner.normalizeToken(t);
                if (!n.isEmpty()) clauseNorms.add(n);
            }
            if (!clauseNorms.isEmpty()) {
                int[] win = findBestClauseWindow(clauseNorms, orderedEntries, Math.max(0, minCursor), preferredStartMs);
                // If forward search found fewer than 2 matches on a multi-word clause, try full-scene search
                // (still requiring >=2 ordered matches so a lone stopword can never steal the beat).
                if ((win == null || (clauseNorms.size() >= 2 && win[2] < 2)) && minCursor > 0) {
                    int[] fullWin = findBestClauseWindow(clauseNorms, orderedEntries, 0, preferredStartMs);
                    if (fullWin != null && (win == null || fullWin[2] > win[2])) {
                        win = fullWin;
                    }
                }
                int minRequired = clauseNorms.size() >= 2 ? 2 : 1;
                if (win != null && win[2] >= minRequired) {
                    int rStart = win[0];
                    int rEnd = win[1];
                    long clauseEnd = orderedEntries.get(rEnd).endMs;
                    for (int idx = rStart; idx <= rEnd; idx++) {
                        Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(idx);
                        if (e != null && e.exactWord && e.endMs > clauseEnd) clauseEnd = e.endMs;
                    }
                    clauseEnd = Math.max(sceneStart, Math.min(clauseEnd, sceneEnd));

                    // Step 2: match semantic display words STRICTLY inside [rStart..rEnd].
                    long semStart = Long.MAX_VALUE, semEnd = -1L;
                    int semMatched = 0;
                    double confSum = 0.0;
                    int targetCount = 0;
                    if (semanticWords != null && !semanticWords.isEmpty()) {
                        targetCount = semanticWords.size();
                        int cur = rStart;
                        for (String sw : semanticWords) {
                            String sn = HindiScriptForcedAligner.normalizeToken(sw);
                            if (sn.isEmpty()) continue;
                            for (int idx = cur; idx <= rEnd; idx++) {
                                Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(idx);
                                if (e != null && e.exactWord && sn.equals(e.normalizedWord)) {
                                    semStart = Math.min(semStart, e.startMs);
                                    semEnd = Math.max(semEnd, e.endMs);
                                    confSum += e.confidence;
                                    semMatched++;
                                    cur = idx + 1;
                                    break;
                                }
                            }
                        }
                    }
                    // Fallback inside the exact verified clause window: use first content token (skip leading stopwords).
                    if (semMatched == 0 || semStart == Long.MAX_VALUE) {
                        for (int idx = rStart; idx <= rEnd; idx++) {
                            Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(idx);
                            if (e == null || !e.exactWord) continue;
                            if (!COMMON_FUNCTION_WORDS.contains(e.normalizedWord)) {
                                semStart = e.startMs;
                                semEnd = e.endMs;
                                confSum = e.confidence;
                                semMatched = 1;
                                targetCount = Math.max(1, targetCount);
                                break;
                            }
                        }
                        if (semMatched == 0) {
                            for (int idx = rStart; idx <= rEnd; idx++) {
                                Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(idx);
                                if (e != null && e.exactWord) {
                                    semStart = e.startMs;
                                    semEnd = e.endMs;
                                    confSum = e.confidence;
                                    semMatched = 1;
                                    targetCount = Math.max(1, targetCount);
                                    break;
                                }
                            }
                        }
                    }
                    if (semMatched > 0 && semStart < Long.MAX_VALUE) {
                        long clampedS = Math.max(sceneStart, Math.min(semStart, sceneEnd));
                        long clampedE = Math.max(clampedS + 40L, Math.min(semEnd, sceneEnd));
                        return new ClauseSemanticAnchor(clampedS, clampedE, clauseEnd,
                            semMatched, Math.max(semMatched, targetCount), confSum / semMatched,
                            rStart, rEnd, Math.min(orderedEntries.size(), rEnd + 1));
                    }
                }
            }
        }
        // Fallback when orderedEntries is empty or clause could not match contiguously:
        // try exact semanticWords lookup from fallbackMap (never leading raw stopwords!).
        List<String> lookupTokens = (semanticWords != null && !semanticWords.isEmpty())
            ? semanticWords : clauseTokens;
        if (fallbackMap != null && !fallbackMap.isEmpty() && !lookupTokens.isEmpty()) {
            long minS = Long.MAX_VALUE, maxE = -1L;
            int matched = 0;
            double confSum = 0.0;
            for (String w : lookupTokens) {
                AlignedSpan sp = lookupSpan(fallbackMap, w);
                if (sp != null && sp.exactWord) {
                    long s = Math.max(sceneStart, Math.min(sp.startMs, sceneEnd));
                    long e = Math.max(s + 40L, Math.min(sp.endMs, sceneEnd));
                    minS = Math.min(minS, s);
                    maxE = Math.max(maxE, e);
                    confSum += sp.confidence;
                    matched++;
                }
            }
            if (matched > 0 && minS < Long.MAX_VALUE) {
                return new ClauseSemanticAnchor(minS, maxE, maxE, matched, lookupTokens.size(),
                    confSum / matched, -1, -1, Math.max(0, minCursor));
            }
        }
        return null;
    }

    /** Returns {firstMatchedIdx, lastMatchedIdx, matchedCount, spanPenalty} or null. */
    private static int[] findBestClauseWindow(
        List<String> clauseNorms,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries,
        int startFrom,
        long preferredStartMs
    ) {
        int total = orderedEntries.size();
        if (startFrom >= total || clauseNorms.isEmpty()) return null;
        int bestMatches = 0, bestPenalty = Integer.MAX_VALUE;
        long bestDist = Long.MAX_VALUE;
        int bestFirst = -1, bestLast = -1;
        int maxLookahead = clauseNorms.size() + 6;
        String firstClause = clauseNorms.get(0);
        for (int cand = startFrom; cand < total; cand++) {
            Sample4WordAlignmentStore.AlignedWordEntry ce = orderedEntries.get(cand);
            if (ce == null) continue;
            // Quick skip: candidate should match one of the first few tokens in the clause.
            int ciStart = -1;
            int firstSearchLimit = Math.min(clauseNorms.size(), 3);
            for (int ci = 0; ci < firstSearchLimit; ci++) {
                if (clauseNorms.get(ci).equals(ce.normalizedWord)) {
                    ciStart = ci;
                    break;
                }
            }
            if (ciStart < 0 && !firstClause.equals(ce.normalizedWord)) continue;
            int cursor = cand;
            int clausePos = Math.max(0, ciStart);
            int matches = 0, firstIdx = -1, lastIdx = -1, gapPenalty = 0;
            int limit = Math.min(total, cand + maxLookahead);
            while (clausePos < clauseNorms.size() && cursor < limit) {
                String target = clauseNorms.get(clausePos);
                int found = -1;
                int wLim = Math.min(limit, cursor + 4);
                for (int j = cursor; j < wLim; j++) {
                    Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(j);
                    if (e != null && target.equals(e.normalizedWord)) {
                        found = j;
                        break;
                    }
                }
                if (found >= 0) {
                    if (firstIdx < 0) firstIdx = found;
                    else gapPenalty += Math.max(0, found - cursor);
                    lastIdx = found;
                    cursor = found + 1;
                    matches++;
                }
                clausePos++;
            }
            if (matches == 0 || firstIdx < 0) continue;
            long dist = Math.abs(orderedEntries.get(firstIdx).startMs - preferredStartMs);
            boolean better = matches > bestMatches
                || (matches == bestMatches && gapPenalty < bestPenalty)
                || (matches == bestMatches && gapPenalty == bestPenalty && dist < bestDist);
            if (better) {
                bestMatches = matches;
                bestPenalty = gapPenalty;
                bestDist = dist;
                bestFirst = firstIdx;
                bestLast = lastIdx;
            }
        }
        if (bestMatches == 0 || bestFirst < 0) return null;
        return new int[]{bestFirst, bestLast, bestMatches, bestPenalty};
    }

    /** Matches an ordered sequence of words strictly inside an authoritative clause window when provided. */
    static List<AlignedSpan> matchOrderedSpansInRange(
        List<String> targetWords,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries,
        Map<String, AlignedSpan> fallbackMap,
        long preferredStartMs,
        int rangeStartIdx,
        int rangeEndIdx
    ) {
        if (orderedEntries != null && !orderedEntries.isEmpty()
            && rangeStartIdx >= 0 && rangeEndIdx >= rangeStartIdx && rangeEndIdx < orderedEntries.size()) {
            List<Sample4WordAlignmentStore.AlignedWordEntry> slice = orderedEntries.subList(rangeStartIdx, rangeEndIdx + 1);
            return matchOrderedSpans(targetWords, slice, null, preferredStartMs);
        }
        return matchOrderedSpans(targetWords, orderedEntries, fallbackMap, preferredStartMs);
    }

    /** Matches an ordered sequence of words against ordered word entries starting near searchFromIdx. */
    static List<AlignedSpan> matchOrderedSpans(
        List<String> targetWords,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries,
        Map<String, AlignedSpan> fallbackMap,
        long preferredStartMs
    ) {
        if (targetWords == null || targetWords.isEmpty()) return Collections.emptyList();
        List<AlignedSpan> out = new ArrayList<>(targetWords.size());
        if (orderedEntries != null && !orderedEntries.isEmpty()) {
            int startCursor = 0;
            // Find the occurrence closest to preferredStartMs for the first matching word to disambiguate repeated words.
            String firstNorm = HindiScriptForcedAligner.normalizeToken(targetWords.get(0));
            if (!firstNorm.isEmpty()) {
                int bestIdx = -1;
                long bestDist = Long.MAX_VALUE;
                for (int j = 0; j < orderedEntries.size(); j++) {
                    Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(j);
                    if (e != null && firstNorm.equals(e.normalizedWord)) {
                        long dist = Math.abs(e.startMs - preferredStartMs);
                        if (dist < bestDist) {
                            bestDist = dist;
                            bestIdx = j;
                        }
                    }
                }
                if (bestIdx >= 0) startCursor = bestIdx;
            }
            int cursor = startCursor;
            for (int i = 0; i < targetWords.size(); i++) {
                String w = targetWords.get(i);
                String norm = HindiScriptForcedAligner.normalizeToken(w);
                AlignedSpan matched = null;
                if (!norm.isEmpty()) {
                    // Forward window first for monotonic spoken phrase order.
                    int searchEnd = Math.min(orderedEntries.size(), cursor + 12);
                    for (int j = cursor; j < searchEnd; j++) {
                        Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(j);
                        if (e != null && norm.equals(e.normalizedWord)) {
                            matched = new AlignedSpan(e.startMs, e.endMs, e.exactWord, e.confidence, e.interpolated, e.matchType);
                            cursor = j + 1;
                            break;
                        }
                    }
                    // Fallback scan across entire scene if cursor overshot.
                    if (matched == null) {
                        int bestIdx = -1;
                        long bestDist = Long.MAX_VALUE;
                        for (int j = 0; j < orderedEntries.size(); j++) {
                            Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(j);
                            if (e != null && norm.equals(e.normalizedWord)) {
                                long dist = Math.abs(e.startMs - preferredStartMs);
                                if (dist < bestDist) {
                                    bestDist = dist;
                                    bestIdx = j;
                                }
                            }
                        }
                        if (bestIdx >= 0) {
                            Sample4WordAlignmentStore.AlignedWordEntry e = orderedEntries.get(bestIdx);
                            matched = new AlignedSpan(e.startMs, e.endMs, e.exactWord, e.confidence, e.interpolated, e.matchType);
                            cursor = Math.max(cursor, bestIdx + 1);
                        }
                    }
                }
                if (matched == null) matched = lookupSpan(fallbackMap, w);
                out.add(matched);
            }
            return out;
        }
        for (String w : targetWords) {
            out.add(lookupSpan(fallbackMap, w));
        }
        return out;
    }

    /** Standard overload preserving verbatim-spoken behavior. */
    static Sample4WordSyncPlan build(
        List<String> selectedWords,
        LocalFinalEditPlan.Scene scene,
        long beatStartMs,
        long beatPhraseEndMs,
        long scrollStartMs,
        String originalScript,
        int beatOffset,
        boolean beatHighlighted
    ) {
        return buildForPhrase(selectedWords, scene, beatStartMs, beatPhraseEndMs, scrollStartMs,
            originalScript, beatOffset, beatHighlighted, true, null, null);
    }

    /** V1015-compatible overload delegating cleanly to V1018 ordered-word builder. */
    static Sample4WordSyncPlan buildForPhrase(
        List<String> selectedWords,
        LocalFinalEditPlan.Scene scene,
        long beatStartMs,
        long beatPhraseEndMs,
        long scrollStartMs,
        String originalScript,
        int beatOffset,
        boolean beatHighlighted,
        boolean isVerbatimSpoken,
        Map<String, AlignedSpan> externalTimestamps
    ) {
        return buildForPhrase(selectedWords, scene, beatStartMs, beatPhraseEndMs, scrollStartMs,
            originalScript, beatOffset, beatHighlighted, isVerbatimSpoken, externalTimestamps, null);
    }

    /**
     * Full Version 1018 alignment builder:
     * - Consumes ALL valid Vosk word timestamps (including partial/mixed matches!).
     * - Anchors non-verbatim summarized labels to their matching Vosk spoken words when available.
     * - Never discards 4 valid Vosk words because 1 word missed.
     * - Reports honest VOSK_EXACT_ALIGNMENT / HYBRID_ALIGNMENT / ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING.
     */
    static Sample4WordSyncPlan buildForPhrase(
        List<String> selectedWords,
        LocalFinalEditPlan.Scene scene,
        long beatStartMs,
        long beatPhraseEndMs,
        long scrollStartMs,
        String originalScript,
        int beatOffset,
        boolean beatHighlighted,
        boolean isVerbatimSpoken,
        Map<String, AlignedSpan> externalTimestamps,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries
    ) {
        return buildForPhraseWithAnchor(selectedWords, scene, beatStartMs, beatPhraseEndMs, scrollStartMs,
            originalScript, beatOffset, beatHighlighted, isVerbatimSpoken, externalTimestamps, orderedEntries, -1, -1);
    }

    /** Authoritative V1020 alignment builder locked to the beat's exact monotonic clause window `[rangeStartIdx..rangeEndIdx]`. */
    static Sample4WordSyncPlan buildForPhraseWithAnchor(
        List<String> selectedWords,
        LocalFinalEditPlan.Scene scene,
        long beatStartMs,
        long beatPhraseEndMs,
        long scrollStartMs,
        String originalScript,
        int beatOffset,
        boolean beatHighlighted,
        boolean isVerbatimSpoken,
        Map<String, AlignedSpan> externalTimestamps,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedEntries,
        int rangeStartIdx,
        int rangeEndIdx
    ) {
        boolean acoustic = scene != null && scene.clock != null && scene.clock.usable();
        String baseMode = acoustic ? MODE_ACOUSTIC_PAUSE_ASSISTED : MODE_PHRASE_FALLBACK;
        String baseConf = acoustic ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW;

        if (selectedWords == null || selectedWords.isEmpty()) {
            return new Sample4WordSyncPlan(Collections.emptyList(), baseMode, baseConf, false,
                isVerbatimSpoken, beatStartMs, beatStartMs, 0, 0, 0.0, beatStartMs, beatStartMs, 0L);
        }

        long sceneStart = scene != null ? scene.start : 0L;
        long safeCeiling = Math.max(sceneStart + 80L, scrollStartMs - 20L);
        long safeStart = Math.max(sceneStart, Math.min(beatStartMs, Math.max(sceneStart, scrollStartMs - 80L)));
        long usableEnd = Math.max(safeStart + 80L, Math.min(safeCeiling - 20L, Math.max(beatPhraseEndMs, safeStart + 260L * selectedWords.size())));
        if (usableEnd > safeCeiling) usableEnd = Math.max(safeStart + 40L, safeCeiling);

        boolean hasExternal = (externalTimestamps != null && !externalTimestamps.isEmpty())
            || (orderedEntries != null && !orderedEntries.isEmpty());
        List<AlignedSpan> matchedSpans = hasExternal
            ? matchOrderedSpansInRange(selectedWords, orderedEntries, externalTimestamps, beatStartMs, rangeStartIdx, rangeEndIdx)
            : Collections.emptyList();

        // Non-verbatim summarized labels: anchor the phrase to genuine Vosk spans if ANY word matches,
        // without fabricating exact word-level sync for un-spoken summarized phrasing.
        if (!isVerbatimSpoken) {
            long anchorStart = safeStart;
            long anchorEnd = usableEnd;
            int voskPhraseHits = 0;
            double confSum = 0.0;
            long minVosk = Long.MAX_VALUE, maxVosk = -1L;
            if (!matchedSpans.isEmpty()) {
                for (AlignedSpan sp : matchedSpans) {
                    if (sp != null && sp.exactWord) {
                        voskPhraseHits++;
                        confSum += sp.confidence;
                        minVosk = Math.min(minVosk, sp.startMs);
                        maxVosk = Math.max(maxVosk, sp.endMs);
                    }
                }
            }
            if (voskPhraseHits > 0 && minVosk < Long.MAX_VALUE) {
                anchorStart = Math.max(sceneStart, Math.min(minVosk, Math.max(sceneStart, scrollStartMs - 80L)));
                anchorEnd = Math.max(anchorStart + 80L, Math.min(safeCeiling, maxVosk));
            }
            long revealMs = Math.max(MIN_REVEAL_MS, Math.min(MAX_REVEAL_MS, Math.round((anchorEnd - anchorStart) * 0.35)));
            if (anchorStart + revealMs > safeCeiling) {
                revealMs = Math.max(40L, safeCeiling - anchorStart);
            }
            long hlStart = Math.max(anchorEnd, anchorStart + revealMs);
            long hlFade = Math.max(60L, Math.min(HIGHLIGHT_FADE_MS, Math.max(60L, scrollStartMs - 15L - hlStart)));
            long hlEnd = Math.min(Math.max(hlStart + 40L, scrollStartMs - 10L), hlStart + hlFade);
            List<WordTiming> phraseWords = new ArrayList<>(selectedWords.size());
            boolean anchoredByVosk = voskPhraseHits > 0;
            double phraseConf = anchoredByVosk ? (confSum / voskPhraseHits) : 0.0;
            for (String w : selectedWords) {
                boolean hl = Sample4KeywordSelector.isImportantWord(w, beatHighlighted);
                phraseWords.add(new WordTiming(w, anchorStart, anchorEnd, revealMs, hlStart, hlEnd, hl,
                    anchoredByVosk, phraseConf, anchoredByVosk ? "PHRASE_VOSK_ANCHOR" : "PHRASE_ESTIMATED"));
            }
            String mode = anchoredByVosk ? MODE_HYBRID : MODE_PHRASE_LEVEL_ALIGNMENT;
            String conf = anchoredByVosk ? (phraseConf >= 0.72 ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW)
                : (acoustic ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW);
            long syncErr = Math.abs(anchorStart - (voskPhraseHits > 0 ? minVosk : anchorStart));
            return new Sample4WordSyncPlan(phraseWords, mode, conf, false, false,
                anchorStart, anchorStart + revealMs,
                voskPhraseHits, Math.max(0, selectedWords.size() - voskPhraseHits),
                phraseConf, anchorStart, anchorEnd, syncErr);
        }

        int n = selectedWords.size();
        long[] starts = new long[n];
        long[] ends = new long[n];
        boolean[] voskUsed = new boolean[n];
        double[] wordConf = new double[n];
        String[] matchTypes = new String[n];
        int exactMatches = 0;
        double exactConfSum = 0.0;
        long rawSpokenStart = Long.MAX_VALUE;
        long rawSpokenEnd = -1L;

        // Priority 1: Consume EVERY validated Vosk word span (exact, normalized, or fuzzy) individually.
        if (!matchedSpans.isEmpty()) {
            for (int i = 0; i < n; i++) {
                AlignedSpan span = i < matchedSpans.size() ? matchedSpans.get(i) : null;
                if (span != null && span.exactWord) {
                    long ws = Math.max(sceneStart, Math.min(span.startMs, Math.max(sceneStart, scrollStartMs - 60L)));
                    long we = Math.max(ws + 40L, Math.min(span.endMs, Math.max(ws + 40L, scrollStartMs - 40L)));
                    starts[i] = ws;
                    ends[i] = we;
                    voskUsed[i] = true;
                    wordConf[i] = span.confidence;
                    matchTypes[i] = span.matchType;
                    exactMatches++;
                    exactConfSum += span.confidence;
                    rawSpokenStart = Math.min(rawSpokenStart, span.startMs);
                    rawSpokenEnd = Math.max(rawSpokenEnd, span.endMs);
                }
            }
        }

        // Case A: All words backed by genuine Vosk timestamps -> VOSK_EXACT_ALIGNMENT.
        if (exactMatches == n && n > 0) {
            for (int i = 1; i < n; i++) {
                if (starts[i] < starts[i - 1] + 20L) {
                    starts[i] = Math.min(Math.max(starts[i - 1] + 20L, starts[i]), Math.max(starts[i - 1] + 20L, scrollStartMs - 45L));
                    ends[i] = Math.max(starts[i] + 40L, ends[i]);
                }
            }
            double avgC = exactConfSum / n;
            String confLabel = avgC >= 0.70 ? CONFIDENCE_HIGH : (avgC >= 0.45 ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW);
            long syncErr = rawSpokenStart < Long.MAX_VALUE ? Math.abs(starts[0] - rawSpokenStart) : 0L;
            return finalizePlan(selectedWords, starts, ends, scrollStartMs, beatHighlighted,
                MODE_VOSK_EXACT, confLabel, true, true, voskUsed, wordConf, matchTypes,
                n, 0, avgC, rawSpokenStart, rawSpokenEnd, syncErr);
        }

        // Compute acoustic/script-weighted baseline for any missing words (or all words if exactMatches == 0).
        long[] estStarts = new long[n];
        long[] estEnds = new long[n];
        double[] weights = new double[n];
        double totalWeight = 0.0;
        for (int i = 0; i < n; i++) {
            weights[i] = Math.max(1.0, Sample4MotionPlan.speechWeight(selectedWords.get(i)));
            totalWeight += weights[i];
        }
        double scriptTotalWeight = (originalScript != null && !originalScript.isEmpty())
            ? Math.max(1.0, Sample4MotionPlan.speechWeight(originalScript)) : 0.0;
        int searchFrom = Math.max(0, beatOffset);
        double cumulative = 0.0;
        for (int i = 0; i < n; i++) {
            String w = selectedWords.get(i);
            long estStart;
            long estEnd;
            int foundIdx = -1;
            if (originalScript != null && !originalScript.isEmpty()) {
                foundIdx = originalScript.indexOf(w, searchFrom);
                if (foundIdx < 0) foundIdx = originalScript.indexOf(w, Math.max(0, beatOffset));
            }
            if (foundIdx >= 0 && scriptTotalWeight > 0.0 && scene != null) {
                double fStart = Sample4MotionPlan.speechWeight(originalScript.substring(0, foundIdx)) / scriptTotalWeight;
                double fEnd = Sample4MotionPlan.speechWeight(originalScript.substring(0, Math.min(originalScript.length(), foundIdx + w.length()))) / scriptTotalWeight;
                estStart = acoustic ? scene.phraseOnset(fStart) : scene.phraseTime(fStart);
                estEnd = scene.phraseTime(fEnd);
                searchFrom = foundIdx + w.length();
            } else {
                double f0 = cumulative / totalWeight;
                double f1 = (cumulative + weights[i]) / totalWeight;
                estStart = safeStart + Math.round((usableEnd - safeStart) * f0);
                estEnd = safeStart + Math.round((usableEnd - safeStart) * f1);
            }
            cumulative += weights[i];
            long floor = i == 0 ? safeStart : estStarts[i - 1] + 55L;
            long ceiling = Math.max(floor, scrollStartMs - Math.max(60L, (n - i) * 55L));
            long ws = Math.max(floor, Math.min(estStart, ceiling));
            long minDur = Math.min(180L, Math.max(50L, (usableEnd - safeStart) / Math.max(1, n * 2)));
            long we = Math.max(ws + minDur, Math.min(Math.max(estEnd, ws + minDur), scrollStartMs - 45L));
            estStarts[i] = ws;
            estEnds[i] = we;
        }

        // Case B: Partial Vosk match -> HYBRID_ALIGNMENT (keep EVERY real Vosk timestamp, interpolate ONLY missing gaps!).
        if (exactMatches > 0) {
            for (int i = 0; i < n; ) {
                if (voskUsed[i]) {
                    i++;
                    continue;
                }
                int gStart = i;
                while (i < n && !voskUsed[i]) i++;
                int gEnd = i;
                long leftMs = (gStart > 0 && voskUsed[gStart - 1]) ? ends[gStart - 1] : Math.min(safeStart, estStarts[gStart]);
                long rightMs = (gEnd < n && voskUsed[gEnd]) ? starts[gEnd] : Math.max(leftMs + (gEnd - gStart) * 90L, estEnds[gEnd - 1]);
                if (rightMs <= leftMs) rightMs = leftMs + (gEnd - gStart) * 60L;
                int gapCount = gEnd - gStart;
                for (int k = 0; k < gapCount; k++) {
                    long ws = leftMs + ((rightMs - leftMs) * k) / gapCount;
                    long we = leftMs + ((rightMs - leftMs) * (k + 1)) / gapCount;
                    ws = Math.max(sceneStart, Math.min(ws, Math.max(sceneStart, scrollStartMs - 60L)));
                    we = Math.max(ws + 40L, Math.min(we, Math.max(ws + 40L, scrollStartMs - 40L)));
                    starts[gStart + k] = ws;
                    ends[gStart + k] = we;
                    voskUsed[gStart + k] = false;
                    wordConf[gStart + k] = 0.0;
                    matchTypes[gStart + k] = "INTERPOLATED";
                }
            }
            for (int i = 1; i < n; i++) {
                if (starts[i] < starts[i - 1] + 20L) {
                    starts[i] = Math.min(starts[i - 1] + 20L, Math.max(starts[i - 1], scrollStartMs - 45L));
                    ends[i] = Math.max(starts[i] + 40L, ends[i]);
                }
            }
            double avgC = exactConfSum / exactMatches;
            long spokenStart = rawSpokenStart < Long.MAX_VALUE ? rawSpokenStart : starts[0];
            long spokenEnd = rawSpokenEnd > 0L ? rawSpokenEnd : ends[n - 1];
            return finalizePlan(selectedWords, starts, ends, scrollStartMs, beatHighlighted,
                MODE_HYBRID, CONFIDENCE_MEDIUM, false, true, voskUsed, wordConf, matchTypes,
                exactMatches, n - exactMatches, avgC, spokenStart, spokenEnd, Math.abs(starts[0] - spokenStart));
        }

        // Case C: Zero usable Vosk spans -> honest acoustic / script fallback.
        for (int i = 0; i < n; i++) {
            starts[i] = estStarts[i];
            ends[i] = estEnds[i];
            voskUsed[i] = false;
            wordConf[i] = 0.0;
            matchTypes[i] = acoustic ? "ACOUSTIC_ESTIMATED" : "SCRIPT_ESTIMATED";
        }
        return finalizePlan(selectedWords, starts, ends, scrollStartMs, beatHighlighted,
            baseMode, baseConf, false, true, voskUsed, wordConf, matchTypes,
            0, n, 0.0, starts[0], ends[n - 1], 0L);
    }

    private static Sample4WordSyncPlan finalizePlan(
        List<String> selectedWords, long[] starts, long[] ends, long scrollStartMs,
        boolean beatHighlighted, String mode, String confidence, boolean exact, boolean verbatim,
        boolean[] voskUsed, double[] wordConf, String[] matchTypes,
        int exactWordCount, int estimatedWordCount, double avgConfidence,
        long spokenStartMs, long spokenEndMs, long syncErrorMs
    ) {
        int n = selectedWords.size();
        List<WordTiming> result = new ArrayList<>(n);
        long maxSettled = starts[0];
        for (int i = 0; i < n; i++) {
            String w = selectedWords.get(i);
            long ws = starts[i];
            long we = ends[i];
            long wordDur = Math.max(40L, we - ws);
            long revealMs = Math.max(MIN_REVEAL_MS, Math.min(MAX_REVEAL_MS, Math.round(wordDur * 0.55)));
            if (ws + revealMs > scrollStartMs - 20L) {
                revealMs = Math.max(40L, Math.max(0L, scrollStartMs - 20L - ws));
            }
            // Highlight starts STRICTLY after the spoken word ends.
            long hlStart = Math.max(we, ws + revealMs);
            long hlFade = Math.max(60L, Math.min(HIGHLIGHT_FADE_MS, Math.max(60L, scrollStartMs - 15L - hlStart)));
            long hlEnd = Math.min(Math.max(hlStart + 40L, scrollStartMs - 10L), hlStart + hlFade);
            boolean highlightable = Sample4KeywordSelector.isImportantWord(w, beatHighlighted);
            result.add(new WordTiming(w, ws, we, revealMs, hlStart, hlEnd, highlightable,
                voskUsed[i], wordConf[i], matchTypes[i]));
            maxSettled = Math.max(maxSettled, ws + revealMs);
        }
        return new Sample4WordSyncPlan(result, mode, confidence, exact, verbatim, starts[0], maxSettled,
            exactWordCount, estimatedWordCount, avgConfidence, spokenStartMs, spokenEndMs, syncErrorMs);
    }

    /** Returns true if mode represents genuinely Vosk-backed exact word alignment. */
    static boolean isExactMode(String mode) {
        return MODE_VOSK_EXACT.equals(mode) || MODE_EXACT_WORD_TIMING.equals(mode);
    }

    /** Returns an honest human-readable description of the active alignment mode. */
    static String describeMode(String mode) {
        if (MODE_VOSK_EXACT.equals(mode) || MODE_EXACT_WORD_TIMING.equals(mode)) {
            return "Validated Vosk Hindi word-level alignment (exact timestamps consumed by renderer)";
        }
        if (MODE_HYBRID.equals(mode)) {
            return "Hybrid alignment (validated Vosk timestamps + acoustic/interpolated fallback for gaps)";
        }
        if (MODE_PHRASE_LEVEL_ALIGNMENT.equals(mode)) {
            return "Phrase-level segment alignment (estimated, not exact word timing)";
        }
        if (MODE_ACOUSTIC_PAUSE_ASSISTED.equals(mode)) {
            return "Acoustic 20ms RMS pause-assisted timing (estimated, not exact word recognition)";
        }
        return "Conservative script-weighted fallback (estimated, not exact word recognition)";
    }
}
