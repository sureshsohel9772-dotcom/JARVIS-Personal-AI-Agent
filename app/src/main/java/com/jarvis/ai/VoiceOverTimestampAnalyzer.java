package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure-Java acoustic energy and silence-valley analyzer for original Hindi voice-over PCM audio.
 * Computes exact speech bounds, aligns scene start/end timestamps to natural pauses weighted by
 * each scene's Hindi script length (never speeding up or slowing down the original voice-over),
 * and locates phrase-level reveal cues for progressive Sample 4 element appearances.
 */
public final class VoiceOverTimestampAnalyzer {

    public static final int DEFAULT_WINDOW_MS = 20;

    public static final class SceneTiming {
        public final int sceneNumber;
        public final long startMs;
        public final long endMs;
        public final long speechStartMs;
        public final long speechEndMs;
        public final List<Long> revealCueOffsetsMs;
        public final boolean alignedToSilenceValley;

        public SceneTiming(
            int sceneNumber,
            long startMs,
            long endMs,
            long speechStartMs,
            long speechEndMs,
            List<Long> revealCueOffsetsMs,
            boolean alignedToSilenceValley
        ) {
            this.sceneNumber = sceneNumber;
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs, endMs);
            this.speechStartMs = Math.max(this.startMs, speechStartMs);
            this.speechEndMs = Math.max(this.speechStartMs, Math.min(this.endMs, speechEndMs));
            this.revealCueOffsetsMs = revealCueOffsetsMs != null
                ? Collections.unmodifiableList(new ArrayList<>(revealCueOffsetsMs))
                : Collections.emptyList();
            this.alignedToSilenceValley = alignedToSilenceValley;
        }

        public long durationMs() {
            return Math.max(0L, endMs - startMs);
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("sceneNumber", sceneNumber);
                obj.put("startMs", startMs);
                obj.put("endMs", endMs);
                obj.put("durationMs", durationMs());
                obj.put("speechStartMs", speechStartMs);
                obj.put("speechEndMs", speechEndMs);
                obj.put("alignedToSilenceValley", alignedToSilenceValley);
                JSONArray cues = new JSONArray();
                for (Long cue : revealCueOffsetsMs) {
                    cues.put(cue);
                }
                obj.put("revealCueOffsetsMs", cues);
            } catch (JSONException ignored) {
            }
            return obj;
        }
    }

    public static final class AnalysisResult {
        public final long totalDurationMs;
        public final long leadingSilenceMs;
        public final long trailingSilenceMs;
        public final List<SceneTiming> scenes;
        public final boolean usedAcousticAnalysis;

        public AnalysisResult(
            long totalDurationMs,
            long leadingSilenceMs,
            long trailingSilenceMs,
            List<SceneTiming> scenes,
            boolean usedAcousticAnalysis
        ) {
            this.totalDurationMs = Math.max(0L, totalDurationMs);
            this.leadingSilenceMs = Math.max(0L, leadingSilenceMs);
            this.trailingSilenceMs = Math.max(0L, trailingSilenceMs);
            this.scenes = Collections.unmodifiableList(new ArrayList<>(scenes));
            this.usedAcousticAnalysis = usedAcousticAnalysis;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("totalDurationMs", totalDurationMs);
                obj.put("leadingSilenceMs", leadingSilenceMs);
                obj.put("trailingSilenceMs", trailingSilenceMs);
                obj.put("usedAcousticAnalysis", usedAcousticAnalysis);
                JSONArray arr = new JSONArray();
                for (SceneTiming st : scenes) {
                    arr.put(st.toJson());
                }
                obj.put("scenes", arr);
            } catch (JSONException ignored) {
            }
            return obj;
        }
    }

    private VoiceOverTimestampAnalyzer() {
    }

    /**
     * Analyzes mono 16-bit PCM samples of the original Hindi voice-over and produces exact,
     * gapless, non-overlapping scene timestamps covering [0 .. totalDurationMs] without altering
     * voice-over speed or dropping any spoken words.
     */
    public static AnalysisResult analyzeMonoPcm(
        short[] monoSamples,
        int sampleRate,
        List<String> sceneScripts
    ) {
        int safeRate = sampleRate > 0 ? sampleRate : Sample4StyleProfile.PREFERRED_SAMPLE_RATE;
        int sceneCount = sceneScripts != null ? sceneScripts.size() : 0;
        if (monoSamples == null || monoSamples.length == 0 || sceneCount <= 0) {
            return new AnalysisResult(0L, 0L, 0L, Collections.emptyList(), false);
        }

        long totalDurationMs = Math.max(1L, (monoSamples.length * 1000L) / safeRate);
        int windowSamples = Math.max(1, (safeRate * DEFAULT_WINDOW_MS) / 1000);
        int windowCount = Math.max(1, (monoSamples.length + windowSamples - 1) / windowSamples);
        float[] rms = new float[windowCount];
        float peakRms = 0f;

        for (int w = 0; w < windowCount; w++) {
            int start = w * windowSamples;
            int end = Math.min(monoSamples.length, start + windowSamples);
            double sumSq = 0.0;
            for (int i = start; i < end; i++) {
                float norm = monoSamples[i] / 32768f;
                sumSq += norm * norm;
            }
            float val = (float) Math.sqrt(sumSq / Math.max(1, end - start));
            rms[w] = val;
            if (val > peakRms) peakRms = val;
        }

        float silenceThreshold = Math.max(0.012f, peakRms * 0.10f);
        int firstActive = 0;
        while (firstActive < windowCount && rms[firstActive] < silenceThreshold) {
            firstActive++;
        }
        int lastActive = windowCount - 1;
        while (lastActive > firstActive && rms[lastActive] < silenceThreshold) {
            lastActive--;
        }
        if (firstActive >= windowCount) {
            firstActive = 0;
            lastActive = windowCount - 1;
        }

        long speechGlobalStartMs = firstActive * (long) DEFAULT_WINDOW_MS;
        long speechGlobalEndMs = Math.min(totalDurationMs, (lastActive + 1L) * DEFAULT_WINDOW_MS);
        long leadingSilenceMs = speechGlobalStartMs;
        long trailingSilenceMs = Math.max(0L, totalDurationMs - speechGlobalEndMs);
        long activeSpanMs = Math.max(sceneCount * 100L, speechGlobalEndMs - speechGlobalStartMs);

        // Compute proportional Hindi script weights so longer lines receive naturally longer spans.
        double[] weights = new double[sceneCount];
        double weightSum = 0.0;
        for (int i = 0; i < sceneCount; i++) {
            String s = sceneScripts.get(i);
            int len = s != null ? s.trim().length() : 0;
            weights[i] = Math.max(12.0, len);
            weightSum += weights[i];
        }

        // Boundaries stay gapless across [0 .. totalDurationMs] while snapping internal cuts to
        // nearby speech silence valleys so words are never cut mid-syllable.
        long[] boundaries = new long[sceneCount + 1];
        boolean[] snapped = new boolean[sceneCount + 1];
        boundaries[0] = 0L;
        boundaries[sceneCount] = totalDurationMs;

        double cumulative = 0.0;
        for (int i = 0; i < sceneCount - 1; i++) {
            cumulative += weights[i];
            long targetMs = speechGlobalStartMs + Math.round((cumulative / weightSum) * activeSpanMs);
            long minAllowed = boundaries[i] + Math.max(400L, (totalDurationMs / (sceneCount * 4L)));
            long maxAllowed = totalDurationMs - (sceneCount - 1 - i) * Math.max(400L, (totalDurationMs / (sceneCount * 4L)));
            if (minAllowed > maxAllowed) {
                minAllowed = boundaries[i] + 50L;
                maxAllowed = totalDurationMs - (sceneCount - 1 - i) * 50L;
            }
            long clampedTarget = Math.max(minAllowed, Math.min(maxAllowed, targetMs));
            long searchRadiusMs = Math.min(1800L, Math.max(350L, activeSpanMs / (sceneCount * 2L)));
            long valleyMs = findLowestEnergyValleyMs(
                rms,
                Math.max(minAllowed, clampedTarget - searchRadiusMs),
                Math.min(maxAllowed, clampedTarget + searchRadiusMs),
                clampedTarget,
                silenceThreshold
            );
            boundaries[i + 1] = Math.max(boundaries[i] + 50L, valleyMs);
            snapped[i + 1] = valleyMs != clampedTarget;
        }

        List<SceneTiming> scenes = new ArrayList<>(sceneCount);
        for (int i = 0; i < sceneCount; i++) {
            long start = boundaries[i];
            long end = boundaries[i + 1];
            int wStart = Math.max(0, Math.min(windowCount - 1, (int) (start / DEFAULT_WINDOW_MS)));
            int wEnd = Math.max(wStart, Math.min(windowCount - 1, (int) (Math.max(start, end - 1) / DEFAULT_WINDOW_MS)));
            int sFirst = wStart;
            while (sFirst < wEnd && rms[sFirst] < silenceThreshold) sFirst++;
            int sLast = wEnd;
            while (sLast > sFirst && rms[sLast] < silenceThreshold) sLast--;
            long sceneSpeechStart = Math.max(start, sFirst * (long) DEFAULT_WINDOW_MS);
            long sceneSpeechEnd = Math.min(end, Math.max(sceneSpeechStart, (sLast + 1L) * DEFAULT_WINDOW_MS));

            List<Long> revealCues = detectRevealCues(
                rms, wStart, wEnd, start, end, silenceThreshold
            );
            scenes.add(new SceneTiming(
                i + 1, start, end, sceneSpeechStart, sceneSpeechEnd, revealCues,
                i == sceneCount - 1 ? true : snapped[i + 1]
            ));
        }
        return new AnalysisResult(totalDurationMs, leadingSilenceMs, trailingSilenceMs, scenes, true);
    }

    /**
     * Fallback proportional timeline builder when PCM samples cannot be decoded on the JVM.
     */
    public static AnalysisResult buildProportionalFallback(
        long totalDurationMs,
        List<String> sceneScripts,
        List<Long> fallbackClipDurationsMs
    ) {
        int count = sceneScripts != null ? sceneScripts.size()
            : (fallbackClipDurationsMs != null ? fallbackClipDurationsMs.size() : 0);
        if (count <= 0) {
            return new AnalysisResult(0L, 0L, 0L, Collections.emptyList(), false);
        }
        long dur = totalDurationMs;
        if (dur <= 0L && fallbackClipDurationsMs != null) {
            for (Long d : fallbackClipDurationsMs) {
                if (d != null && d > 0L) dur += d;
            }
        }
        if (dur <= 0L) {
            dur = count * 5000L;
        }
        double[] weights = new double[count];
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            String s = (sceneScripts != null && i < sceneScripts.size()) ? sceneScripts.get(i) : "";
            long clipD = (fallbackClipDurationsMs != null && i < fallbackClipDurationsMs.size()
                && fallbackClipDurationsMs.get(i) != null) ? fallbackClipDurationsMs.get(i) : 0L;
            double w = (s != null && !s.trim().isEmpty()) ? Math.max(12.0, s.trim().length()) : Math.max(1000.0, clipD);
            weights[i] = w;
            sum += w;
        }
        List<SceneTiming> scenes = new ArrayList<>(count);
        long cursor = 0L;
        for (int i = 0; i < count; i++) {
            long end = (i == count - 1) ? dur : Math.min(dur, cursor + Math.round((weights[i] / sum) * dur));
            if (end <= cursor) end = Math.min(dur, cursor + 100L);
            List<Long> cues = buildEvenRevealCues(Math.max(0L, end - cursor));
            scenes.add(new SceneTiming(i + 1, cursor, end, cursor, end, cues, false));
            cursor = end;
        }
        return new AnalysisResult(dur, 0L, 0L, scenes, false);
    }

    private static long findLowestEnergyValleyMs(
        float[] rms,
        long fromMs,
        long toMs,
        long targetMs,
        float silenceThreshold
    ) {
        int startW = Math.max(0, Math.min(rms.length - 1, (int) (fromMs / DEFAULT_WINDOW_MS)));
        int endW = Math.max(startW, Math.min(rms.length - 1, (int) (toMs / DEFAULT_WINDOW_MS)));
        int targetW = Math.max(startW, Math.min(endW, (int) (targetMs / DEFAULT_WINDOW_MS)));

        double bestScore = Double.MAX_VALUE;
        int bestW = targetW;
        for (int w = startW; w <= endW; w++) {
            // Smooth over 3 windows to prefer real pauses instead of single-frame dips.
            float e0 = w > 0 ? rms[w - 1] : rms[w];
            float e1 = rms[w];
            float e2 = w + 1 < rms.length ? rms[w + 1] : rms[w];
            double avgE = (e0 + e1 + e2) / 3.0;
            // Small distance tie-breaker so we pick the natural pause closest to script proportion.
            double distPenalty = (Math.abs(w - targetW) / (double) Math.max(1, endW - startW)) * (silenceThreshold * 0.65);
            double score = avgE + distPenalty;
            if (score < bestScore) {
                bestScore = score;
                bestW = w;
            }
        }
        return bestW * (long) DEFAULT_WINDOW_MS;
    }

    private static List<Long> detectRevealCues(
        float[] rms,
        int wStart,
        int wEnd,
        long sceneStartMs,
        long sceneEndMs,
        float silenceThreshold
    ) {
        long dur = Math.max(0L, sceneEndMs - sceneStartMs);
        List<Long> cues = new ArrayList<>();
        cues.add(0L); // headline / primary reveal right at scene start
        long lastCue = 0L;
        boolean wasLow = false;
        long maxCueMs = Math.max(0L, dur - Sample4StyleProfile.DEFAULT_TRANSITION_MS - 180L);

        for (int w = wStart + 1; w <= wEnd; w++) {
            long offset = (w * (long) DEFAULT_WINDOW_MS) - sceneStartMs;
            if (offset > maxCueMs) break;
            if (rms[w] < silenceThreshold * 0.9f) {
                wasLow = true;
            } else if (wasLow && rms[w] >= silenceThreshold * 1.15f) {
                wasLow = false;
                if (offset - lastCue >= Sample4StyleProfile.MIN_REVEAL_GAP_MS * 2L && cues.size() < 6) {
                    cues.add(offset);
                    lastCue = offset;
                }
            }
        }
        if (cues.size() < 2 && dur >= 1500L) {
            return buildEvenRevealCues(dur);
        }
        return cues;
    }

    private static List<Long> buildEvenRevealCues(long sceneDurationMs) {
        List<Long> cues = new ArrayList<>();
        long usable = Math.max(0L, sceneDurationMs - Sample4StyleProfile.DEFAULT_TRANSITION_MS);
        int count = usable >= 4500L ? 4 : (usable >= 2400L ? 3 : (usable >= 1000L ? 2 : 1));
        for (int i = 0; i < count; i++) {
            cues.add(count == 1 ? 0L : Math.round((i * (usable * 0.80)) / (count - 1)));
        }
        return cues;
    }
}
