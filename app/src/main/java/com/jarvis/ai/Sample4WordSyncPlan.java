package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Voice-over synchronized animation clock for Sample 3D Hindi typography (Version 1012).
 *
 * Strict synchronization priority order:
 * 1. EXACT_WORD_TIMING (when genuine external/ASR word timestamps are provided).
 * 2. PHRASE_LEVEL_ALIGNMENT (when real phrase timestamps are provided or label is non-verbatim).
 * 3. ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING (measured 20ms RMS active-speech/pause envelope).
 * 4. SCRIPT_WEIGHTED_PHRASE_FALLBACK (conservative script-weight estimate).
 *
 * Never claims exact word synchronization when using estimated/acoustic timing.
 * For non-verbatim summarized labels, reveals the complete phrase together aligned to the
 * source narration segment instead of fabricating word-level timestamps.
 */
final class Sample4WordSyncPlan {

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
        AlignedSpan(long startMs, long endMs, boolean exactWord) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs + 40L, endMs);
            this.exactWord = exactWord;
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

        WordTiming(String word, long startMs, long endMs, long revealMs,
                   long highlightStartMs, long highlightEndMs, boolean highlightable) {
            this.word = word;
            this.startMs = startMs;
            this.endMs = Math.max(startMs + 40L, endMs);
            this.revealMs = Math.max(40L, Math.min(revealMs, this.endMs - startMs + 60L));
            this.highlightStartMs = Math.max(this.endMs, highlightStartMs);
            this.highlightEndMs = Math.max(this.highlightStartMs + 40L, highlightEndMs);
            this.highlightable = highlightable;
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

    private Sample4WordSyncPlan(List<WordTiming> words, String alignmentMode, String confidence,
                                boolean exactWordAligned, boolean verbatimLabel,
                                long labelStartMs, long settledMs) {
        this.words = Collections.unmodifiableList(words);
        this.alignmentMode = alignmentMode;
        this.confidence = confidence;
        this.exactWordAligned = exactWordAligned;
        this.verbatimLabel = verbatimLabel;
        this.labelStartMs = labelStartMs;
        this.settledMs = settledMs;
    }

    boolean isEmpty() {
        return words.isEmpty();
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
            originalScript, beatOffset, beatHighlighted, true, null);
    }

    /**
     * Full Version 1012 alignment builder honoring priority:
     * exact word timestamps -> phrase-level alignment (incl. non-verbatim labels) ->
     * acoustic pause-assisted -> script-weighted fallback.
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
        Map<String, AlignedSpan> externalTimestamps
    ) {
        boolean acoustic = scene != null && scene.clock != null && scene.clock.usable();
        String baseMode = acoustic ? MODE_ACOUSTIC_PAUSE_ASSISTED : MODE_PHRASE_FALLBACK;
        String baseConf = acoustic ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW;

        if (selectedWords == null || selectedWords.isEmpty()) {
            return new Sample4WordSyncPlan(Collections.emptyList(), baseMode, baseConf, false, isVerbatimSpoken, beatStartMs, beatStartMs);
        }

        long safeStart = Math.max(scene != null ? scene.start : 0L, Math.min(beatStartMs, Math.max(0L, scrollStartMs - 80L)));
        long usableEnd = Math.max(safeStart + 80L, Math.min(scrollStartMs - 40L, Math.max(beatPhraseEndMs, safeStart + 260L * selectedWords.size())));
        if (usableEnd > scrollStartMs - 20L) {
            usableEnd = Math.max(safeStart + 40L, scrollStartMs - 20L);
        }

        // Non-verbatim summarized labels: synchronize the complete phrase with the source segment.
        // Never fabricate individual word timestamps for words that were never spoken verbatim.
        if (!isVerbatimSpoken) {
            long revealMs = Math.max(MIN_REVEAL_MS, Math.min(MAX_REVEAL_MS, Math.round((usableEnd - safeStart) * 0.35)));
            if (safeStart + revealMs > scrollStartMs - 20L) {
                revealMs = Math.max(40L, scrollStartMs - 20L - safeStart);
            }
            long hlStart = Math.max(usableEnd, safeStart + revealMs);
            long hlFade = Math.max(60L, Math.min(HIGHLIGHT_FADE_MS, Math.max(60L, scrollStartMs - 15L - hlStart)));
            long hlEnd = Math.min(scrollStartMs - 10L, hlStart + hlFade);
            if (hlEnd <= hlStart) hlEnd = hlStart + 40L;
            List<WordTiming> phraseWords = new ArrayList<>(selectedWords.size());
            for (String w : selectedWords) {
                boolean hl = Sample4KeywordSelector.isImportantWord(w, beatHighlighted);
                phraseWords.add(new WordTiming(w, safeStart, usableEnd, revealMs, hlStart, hlEnd, hl));
            }
            return new Sample4WordSyncPlan(phraseWords, MODE_PHRASE_LEVEL_ALIGNMENT,
                acoustic ? CONFIDENCE_MEDIUM : CONFIDENCE_LOW, false, false, safeStart, safeStart + revealMs);
        }

        int n = selectedWords.size();
        long[] starts = new long[n];
        long[] ends = new long[n];
        int exactMatches = 0;

        // Priority 1: Check genuine external/forced-aligned word timestamps first.
        if (externalTimestamps != null && !externalTimestamps.isEmpty()) {
            boolean allExact = true;
            for (int i = 0; i < n; i++) {
                AlignedSpan span = externalTimestamps.get(selectedWords.get(i));
                if (span == null || !span.exactWord) {
                    allExact = false;
                    break;
                }
                long ws = Math.max(safeStart, Math.min(span.startMs, scrollStartMs - 60L));
                long we = Math.max(ws + 40L, Math.min(span.endMs, scrollStartMs - 45L));
                if (i > 0 && ws < starts[i - 1] + 20L) ws = starts[i - 1] + 20L;
                starts[i] = ws;
                ends[i] = Math.max(ws + 40L, we);
                exactMatches++;
            }
            if (allExact && exactMatches == n) {
                return finalizePlan(selectedWords, starts, ends, scrollStartMs, beatHighlighted,
                    MODE_EXACT_WORD_TIMING, CONFIDENCE_HIGH, true, true);
            }
        }

        // Priority 3/4: Acoustic pause-assisted envelope or conservative script-weighted fallback.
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

            long floor = i == 0 ? safeStart : starts[i - 1] + 55L;
            long ceiling = Math.max(floor, scrollStartMs - Math.max(60L, (n - i) * 55L));
            long ws = Math.max(floor, Math.min(estStart, ceiling));
            long minDur = Math.min(180L, Math.max(50L, (usableEnd - safeStart) / Math.max(1, n * 2)));
            long we = Math.max(ws + minDur, Math.min(Math.max(estEnd, ws + minDur), scrollStartMs - 45L));
            starts[i] = ws;
            ends[i] = we;
        }
        return finalizePlan(selectedWords, starts, ends, scrollStartMs, beatHighlighted,
            baseMode, baseConf, false, true);
    }

    private static Sample4WordSyncPlan finalizePlan(
        List<String> selectedWords, long[] starts, long[] ends, long scrollStartMs,
        boolean beatHighlighted, String mode, String confidence, boolean exact, boolean verbatim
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
                revealMs = Math.max(40L, scrollStartMs - 20L - ws);
            }
            // Highlight starts STRICTLY after the spoken word ends.
            long hlStart = Math.max(we, ws + revealMs);
            long hlFade = Math.max(60L, Math.min(HIGHLIGHT_FADE_MS, Math.max(60L, scrollStartMs - 15L - hlStart)));
            long hlEnd = Math.min(scrollStartMs - 10L, hlStart + hlFade);
            if (hlEnd <= hlStart) hlEnd = hlStart + 40L;
            boolean highlightable = Sample4KeywordSelector.isImportantWord(w, beatHighlighted);
            result.add(new WordTiming(w, ws, we, revealMs, hlStart, hlEnd, highlightable));
            maxSettled = Math.max(maxSettled, ws + revealMs);
        }
        return new Sample4WordSyncPlan(result, mode, confidence, exact, verbatim, starts[0], maxSettled);
    }

    /** Returns an honest human-readable description of the active alignment mode. */
    static String describeMode(String mode) {
        if (MODE_EXACT_WORD_TIMING.equals(mode)) {
            return "Actual word-level speech alignment";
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
