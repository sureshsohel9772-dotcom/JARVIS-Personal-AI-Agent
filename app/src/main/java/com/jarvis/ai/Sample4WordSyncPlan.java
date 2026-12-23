package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Word-level voice-over synchronized animation clock for Sample 3D Hindi typography.
 *
 * Behavior for every selected Hindi word:
 * 1. Text stays blank prior to word.startMs.
 * 2. Complete Unicode-shaped word smoothly scrolls in left-to-right during revealMs (no letter/matra split).
 * 3. Word remains completely stable in its final position once revealed.
 * 4. Important words smoothly shift from Navy Blue #15365B to Cyan Blue #008EAF ONLY after word.endMs.
 * 5. Highlighted state holds naturally until the whole-page scroll-off transition.
 *
 * Reports synchronization mode honestly:
 * - ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING when measured 20ms RMS voice-over envelope is available.
 * - SCRIPT_WEIGHTED_PHRASE_FALLBACK when acoustic envelope is unavailable.
 */
final class Sample4WordSyncPlan {

    static final String MODE_ACOUSTIC_PAUSE_ASSISTED = "ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING";
    static final String MODE_PHRASE_FALLBACK = "SCRIPT_WEIGHTED_PHRASE_FALLBACK";

    static final long MIN_REVEAL_MS = 100L;
    static final long MAX_REVEAL_MS = 260L;
    static final long HIGHLIGHT_FADE_MS = 200L;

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

        /** Smooth 0 -> 1 highlight progress from Navy #15365B to Cyan #008EAF, strictly AFTER word finishes. */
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
    final long labelStartMs;
    final long settledMs;

    private Sample4WordSyncPlan(List<WordTiming> words, String alignmentMode, long labelStartMs, long settledMs) {
        this.words = Collections.unmodifiableList(words);
        this.alignmentMode = alignmentMode;
        this.labelStartMs = labelStartMs;
        this.settledMs = settledMs;
    }

    boolean isEmpty() {
        return words.isEmpty();
    }

    /**
     * Builds voice-over-aligned word timings for a selected keyword label inside a scene beat.
     */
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
        String mode = (scene != null && scene.clock != null && scene.clock.usable())
            ? MODE_ACOUSTIC_PAUSE_ASSISTED
            : MODE_PHRASE_FALLBACK;
        if (selectedWords == null || selectedWords.isEmpty()) {
            return new Sample4WordSyncPlan(Collections.emptyList(), mode, beatStartMs, beatStartMs);
        }
        int n = selectedWords.size();
        double[] weights = new double[n];
        double totalWeight = 0.0;
        for (int i = 0; i < n; i++) {
            weights[i] = Math.max(1.0, Sample4MotionPlan.speechWeight(selectedWords.get(i)));
            totalWeight += weights[i];
        }

        long safeStart = Math.max(scene != null ? scene.start : 0L, Math.min(beatStartMs, Math.max(0L, scrollStartMs - 80L)));
        long usableEnd = Math.max(safeStart + n * 60L, Math.min(scrollStartMs - 40L, Math.max(beatPhraseEndMs, safeStart + 260L * n)));
        if (usableEnd > scrollStartMs - 20L) {
            usableEnd = Math.max(safeStart + 40L, scrollStartMs - 20L);
        }

        // Map words onto actual script positions when present so onset matches spoken sequence.
        long[] starts = new long[n];
        long[] ends = new long[n];
        double scriptTotalWeight = (originalScript != null && !originalScript.isEmpty())
            ? Math.max(1.0, Sample4MotionPlan.speechWeight(originalScript)) : 0.0;
        int searchFrom = Math.max(0, beatOffset);
        double cumulative = 0.0;
        boolean acoustic = scene != null && scene.clock != null && scene.clock.usable();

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

        List<WordTiming> result = new ArrayList<>(n);
        long maxSettled = safeStart;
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
        return new Sample4WordSyncPlan(result, mode, starts[0], maxSettled);
    }
}
