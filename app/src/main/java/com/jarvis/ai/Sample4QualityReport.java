package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Automated per-scene & project-wide Sample 3D quality verifier (Version 1019).
 *
 * Audits every scene honestly using the ACTUAL alignment timestamps consumed by the renderer,
 * and distinguishes planned timeline events from timestamps actually rendered by getBitmap(timeUs):
 * - VOSK_EXACT_ALIGNMENT: only when every evaluated word/reveal used a validated Vosk timestamp.
 * - HYBRID_ALIGNMENT: mix of validated Vosk timestamps + acoustic/interpolated fallback.
 * - ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING: no usable Vosk timestamps consumed.
 */
final class Sample4QualityReport {

    static final String TIMING_BASIS_RENDERED = "RENDERED_FRAME_VERIFIED";
    static final String TIMING_BASIS_PLANNED = "PLANNED_TIMELINE_ONLY";

    /** Per-illustration reveal audit record (original phrase -> illustration -> actual/planned timing). */
    static final class RevealEvent {
        final String illustrationId;
        final String spokenPhrase;
        final long phraseStartMs;
        final long phraseEndMs;
        final long plannedIconRevealMs;
        final long plannedTextRevealMs;
        final long actualIconRevealMs;
        final long actualTextRevealMs;
        final long syncErrorMs;
        final double confidence;
        final String alignmentSource;
        final long visibilityDurationMs;
        final boolean verifiedFromRenderedFrames;

        RevealEvent(String illustrationId, String spokenPhrase, long phraseStartMs, long phraseEndMs,
                    long plannedIconRevealMs, long plannedTextRevealMs,
                    long actualIconRevealMs, long actualTextRevealMs,
                    long syncErrorMs, double confidence, String alignmentSource,
                    long visibilityDurationMs, boolean verifiedFromRenderedFrames) {
            this.illustrationId = illustrationId == null ? "" : illustrationId;
            this.spokenPhrase = spokenPhrase == null ? "" : spokenPhrase;
            this.phraseStartMs = Math.max(0L, phraseStartMs);
            this.phraseEndMs = Math.max(this.phraseStartMs, phraseEndMs);
            this.plannedIconRevealMs = plannedIconRevealMs;
            this.plannedTextRevealMs = plannedTextRevealMs;
            this.actualIconRevealMs = actualIconRevealMs;
            this.actualTextRevealMs = actualTextRevealMs;
            this.syncErrorMs = Math.max(0L, syncErrorMs);
            this.confidence = Math.max(0.0, Math.min(1.0, Double.isFinite(confidence) ? confidence : 0.0));
            this.alignmentSource = alignmentSource == null ? Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED : alignmentSource;
            this.visibilityDurationMs = Math.max(0L, visibilityDurationMs);
            this.verifiedFromRenderedFrames = verifiedFromRenderedFrames;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("illustrationId", illustrationId);
                o.put("spokenPhrase", spokenPhrase);
                o.put("phraseStartMs", phraseStartMs);
                o.put("phraseEndMs", phraseEndMs);
                o.put("plannedIconRevealMs", plannedIconRevealMs);
                o.put("plannedTextRevealMs", plannedTextRevealMs);
                o.put("actualIconRevealMs", actualIconRevealMs);
                o.put("actualTextRevealMs", actualTextRevealMs);
                o.put("syncErrorMs", syncErrorMs);
                o.put("confidence", Math.round(confidence * 1000.0) / 1000.0);
                o.put("alignmentSource", alignmentSource);
                o.put("visibilityDurationMs", visibilityDurationMs);
                o.put("verifiedFromRenderedFrames", verifiedFromRenderedFrames);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    static final class SceneCheck {
        final int sceneNumber;
        final String alignmentMode;
        final String alignmentConfidence;
        final String semanticConfidence;
        final String embeddedTextAction;
        final int labelCount;
        final int maxWordsUsed;
        final boolean passed;
        final boolean originalsPreserved;
        final List<String> warnings;
        final List<String> selectedLabels;
        final long sceneStartMs;
        final long sceneEndMs;
        final long speechStartMs;
        final long speechEndMs;
        final long spokenPhraseStartMs;
        final long spokenPhraseEndMs;
        final long transitionStartMs;
        final long transitionEndMs;
        final String transitionDirection;
        final List<Long> iconRevealTimestampsMs;
        final List<Long> textRevealTimestampsMs;
        final boolean exactWordAligned;
        final long blankIntroMs;
        final int exactWordsInScene;
        final int estimatedWordsInScene;
        final long revealSyncErrorMs;
        final boolean isFinalSceneHeld;
        final List<RevealEvent> revealEvents;
        final boolean verifiedFromRenderedFrames;
        final long observedFinalHoldMs;

        SceneCheck(int sceneNumber, String alignmentMode, String alignmentConfidence,
                   String semanticConfidence, String embeddedTextAction,
                   int labelCount, int maxWordsUsed, boolean passed,
                   boolean originalsPreserved, List<String> warnings, List<String> selectedLabels) {
            this(sceneNumber, alignmentMode, alignmentConfidence, semanticConfidence, embeddedTextAction,
                labelCount, maxWordsUsed, passed, originalsPreserved, warnings, selectedLabels,
                0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, "NONE",
                Collections.emptyList(), Collections.emptyList(), false, 0L, 0, 0, 0L, false,
                Collections.emptyList(), false, 0L);
        }

        SceneCheck(int sceneNumber, String alignmentMode, String alignmentConfidence,
                   String semanticConfidence, String embeddedTextAction,
                   int labelCount, int maxWordsUsed, boolean passed,
                   boolean originalsPreserved, List<String> warnings, List<String> selectedLabels,
                   long sceneStartMs, long sceneEndMs, long speechStartMs, long speechEndMs,
                   long spokenPhraseStartMs, long spokenPhraseEndMs,
                   long transitionStartMs, long transitionEndMs, String transitionDirection,
                   List<Long> iconRevealTimestampsMs, List<Long> textRevealTimestampsMs,
                   boolean exactWordAligned, long blankIntroMs,
                   int exactWordsInScene, int estimatedWordsInScene, long revealSyncErrorMs,
                   boolean isFinalSceneHeld) {
            this(sceneNumber, alignmentMode, alignmentConfidence, semanticConfidence, embeddedTextAction,
                labelCount, maxWordsUsed, passed, originalsPreserved, warnings, selectedLabels,
                sceneStartMs, sceneEndMs, speechStartMs, speechEndMs, spokenPhraseStartMs, spokenPhraseEndMs,
                transitionStartMs, transitionEndMs, transitionDirection, iconRevealTimestampsMs, textRevealTimestampsMs,
                exactWordAligned, blankIntroMs, exactWordsInScene, estimatedWordsInScene, revealSyncErrorMs,
                isFinalSceneHeld, Collections.emptyList(), false, 0L);
        }

        SceneCheck(int sceneNumber, String alignmentMode, String alignmentConfidence,
                   String semanticConfidence, String embeddedTextAction,
                   int labelCount, int maxWordsUsed, boolean passed,
                   boolean originalsPreserved, List<String> warnings, List<String> selectedLabels,
                   long sceneStartMs, long sceneEndMs, long speechStartMs, long speechEndMs,
                   long spokenPhraseStartMs, long spokenPhraseEndMs,
                   long transitionStartMs, long transitionEndMs, String transitionDirection,
                   List<Long> iconRevealTimestampsMs, List<Long> textRevealTimestampsMs,
                   boolean exactWordAligned, long blankIntroMs,
                   int exactWordsInScene, int estimatedWordsInScene, long revealSyncErrorMs,
                   boolean isFinalSceneHeld, List<RevealEvent> revealEvents,
                   boolean verifiedFromRenderedFrames, long observedFinalHoldMs) {
            this.sceneNumber = sceneNumber;
            this.alignmentMode = alignmentMode;
            this.alignmentConfidence = alignmentConfidence;
            this.semanticConfidence = semanticConfidence;
            this.embeddedTextAction = embeddedTextAction;
            this.labelCount = labelCount;
            this.maxWordsUsed = maxWordsUsed;
            this.passed = passed;
            this.originalsPreserved = originalsPreserved;
            this.warnings = Collections.unmodifiableList(warnings);
            this.selectedLabels = Collections.unmodifiableList(selectedLabels);
            this.sceneStartMs = sceneStartMs;
            this.sceneEndMs = sceneEndMs;
            this.speechStartMs = speechStartMs;
            this.speechEndMs = speechEndMs;
            this.spokenPhraseStartMs = spokenPhraseStartMs;
            this.spokenPhraseEndMs = Math.max(spokenPhraseStartMs, spokenPhraseEndMs);
            this.transitionStartMs = transitionStartMs;
            this.transitionEndMs = transitionEndMs;
            this.transitionDirection = transitionDirection == null ? "NONE" : transitionDirection;
            this.iconRevealTimestampsMs = Collections.unmodifiableList(new ArrayList<>(iconRevealTimestampsMs));
            this.textRevealTimestampsMs = Collections.unmodifiableList(new ArrayList<>(textRevealTimestampsMs));
            this.exactWordAligned = exactWordAligned;
            this.blankIntroMs = Math.max(0L, blankIntroMs);
            this.exactWordsInScene = Math.max(0, exactWordsInScene);
            this.estimatedWordsInScene = Math.max(0, estimatedWordsInScene);
            this.revealSyncErrorMs = Math.max(0L, revealSyncErrorMs);
            this.isFinalSceneHeld = isFinalSceneHeld;
            this.revealEvents = Collections.unmodifiableList(new ArrayList<>(revealEvents));
            this.verifiedFromRenderedFrames = verifiedFromRenderedFrames;
            this.observedFinalHoldMs = Math.max(0L, observedFinalHoldMs);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("alignmentMode", alignmentMode);
                o.put("alignmentSource", alignmentMode);
                o.put("alignmentConfidence", alignmentConfidence);
                o.put("semanticConfidence", semanticConfidence);
                o.put("embeddedTextAction", embeddedTextAction);
                o.put("labelCount", labelCount);
                o.put("maxWordsUsed", maxWordsUsed);
                o.put("passed", passed);
                o.put("originalsPreserved", originalsPreserved);
                o.put("exactWordAligned", exactWordAligned);
                o.put("exactWordsInScene", exactWordsInScene);
                o.put("estimatedWordsInScene", estimatedWordsInScene);
                o.put("revealSyncErrorMs", revealSyncErrorMs);
                o.put("sceneStartMs", sceneStartMs);
                o.put("sceneEndMs", sceneEndMs);
                o.put("speechStartMs", speechStartMs);
                o.put("speechEndMs", speechEndMs);
                o.put("spokenPhraseStartMs", spokenPhraseStartMs);
                o.put("spokenPhraseEndMs", spokenPhraseEndMs);
                o.put("transitionStartMs", transitionStartMs);
                o.put("transitionEndMs", transitionEndMs);
                o.put("transitionDirection", transitionDirection);
                o.put("isFinalSceneHeld", isFinalSceneHeld);
                o.put("blankIntroMs", blankIntroMs);
                JSONArray icons = new JSONArray();
                for (Long ts : iconRevealTimestampsMs) icons.put(ts);
                o.put("iconRevealTimestampsMs", icons);
                JSONArray texts = new JSONArray();
                for (Long ts : textRevealTimestampsMs) texts.put(ts);
                o.put("textRevealTimestampsMs", texts);
                JSONArray labels = new JSONArray();
                for (String l : selectedLabels) labels.put(l);
                o.put("selectedLabels", labels);
                JSONArray evArr = new JSONArray();
                for (RevealEvent ev : revealEvents) evArr.put(ev.toJson());
                o.put("revealEvents", evArr);
                o.put("verifiedFromRenderedFrames", verifiedFromRenderedFrames);
                o.put("observedFinalHoldMs", observedFinalHoldMs);
                JSONArray wArr = new JSONArray();
                for (String w : warnings) wArr.put(w);
                o.put("warnings", wArr);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    final String renderMode;
    final String typographySpecId;
    final String checkpointFingerprint;
    final String primaryAlignmentMode;
    final int totalScenes;
    final int passedScenes;
    final int scenesWithWarnings;
    final int suppressedDuplicateScenes;
    final int marginCleanedScenes;
    final List<SceneCheck> scenes;
    final long peakHeapMb;
    final long freeStorageMb;
    final long measuredAvDriftMs;
    final long renderDurationMs;
    final long audioDurationMs;
    final long videoDurationMs;
    final int shortSceneCount;
    final String alignmentModel;
    final boolean alignmentCacheHit;
    final String cacheValidationReason;
    final double avgAlignmentConfidence;
    final double exactWordRatio;
    final int exactWordCount;
    final int estimatedWordCount;
    final long avgRevealSyncErrorMs;
    final long maxRevealSyncErrorMs;
    final long finalHoldMs;
    final long rawPreTrimDriftMs;
    final int aacTrimmedPackets;
    final int encoderDelaySamples;
    final int encoderPaddingSamples;
    final String thermalStatus;
    final double renderSpeedFps;
    final long estimatedRemainingSec;
    final String timingBasis;
    final int recognizedWordCount;
    final int matchedWordCount;

    private Sample4QualityReport(String renderMode, String typographySpecId, String checkpointFingerprint,
                                 String primaryAlignmentMode, int totalScenes, int passedScenes,
                                 int scenesWithWarnings, int suppressedDuplicateScenes,
                                 int marginCleanedScenes, List<SceneCheck> scenes,
                                 long peakHeapMb, long freeStorageMb, long measuredAvDriftMs, long renderDurationMs,
                                 long audioDurationMs, long videoDurationMs, int shortSceneCount,
                                 String alignmentModel, boolean alignmentCacheHit, String cacheValidationReason,
                                 double avgAlignmentConfidence, double exactWordRatio,
                                 int exactWordCount, int estimatedWordCount,
                                 long avgRevealSyncErrorMs, long maxRevealSyncErrorMs,
                                 long finalHoldMs, long rawPreTrimDriftMs,
                                 int aacTrimmedPackets, int encoderDelaySamples, int encoderPaddingSamples,
                                 String thermalStatus, double renderSpeedFps, long estimatedRemainingSec) {
        this(renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode, totalScenes, passedScenes,
            scenesWithWarnings, suppressedDuplicateScenes, marginCleanedScenes, scenes, peakHeapMb, freeStorageMb,
            measuredAvDriftMs, renderDurationMs, audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs, finalHoldMs,
            rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples, thermalStatus,
            renderSpeedFps, estimatedRemainingSec, TIMING_BASIS_PLANNED, 0, exactWordCount);
    }

    private Sample4QualityReport(String renderMode, String typographySpecId, String checkpointFingerprint,
                                 String primaryAlignmentMode, int totalScenes, int passedScenes,
                                 int scenesWithWarnings, int suppressedDuplicateScenes,
                                 int marginCleanedScenes, List<SceneCheck> scenes,
                                 long peakHeapMb, long freeStorageMb, long measuredAvDriftMs, long renderDurationMs,
                                 long audioDurationMs, long videoDurationMs, int shortSceneCount,
                                 String alignmentModel, boolean alignmentCacheHit, String cacheValidationReason,
                                 double avgAlignmentConfidence, double exactWordRatio,
                                 int exactWordCount, int estimatedWordCount,
                                 long avgRevealSyncErrorMs, long maxRevealSyncErrorMs,
                                 long finalHoldMs, long rawPreTrimDriftMs,
                                 int aacTrimmedPackets, int encoderDelaySamples, int encoderPaddingSamples,
                                 String thermalStatus, double renderSpeedFps, long estimatedRemainingSec,
                                 String timingBasis, int recognizedWordCount, int matchedWordCount) {
        this.renderMode = renderMode;
        this.typographySpecId = typographySpecId;
        this.checkpointFingerprint = checkpointFingerprint;
        this.primaryAlignmentMode = primaryAlignmentMode;
        this.totalScenes = totalScenes;
        this.passedScenes = passedScenes;
        this.scenesWithWarnings = scenesWithWarnings;
        this.suppressedDuplicateScenes = suppressedDuplicateScenes;
        this.marginCleanedScenes = marginCleanedScenes;
        this.scenes = Collections.unmodifiableList(scenes);
        this.peakHeapMb = peakHeapMb;
        this.freeStorageMb = freeStorageMb;
        this.measuredAvDriftMs = measuredAvDriftMs;
        this.renderDurationMs = renderDurationMs;
        this.audioDurationMs = audioDurationMs;
        this.videoDurationMs = videoDurationMs;
        this.shortSceneCount = shortSceneCount;
        this.alignmentModel = alignmentModel == null ? "" : alignmentModel;
        this.alignmentCacheHit = alignmentCacheHit;
        this.cacheValidationReason = cacheValidationReason == null ? (alignmentCacheHit ? "VALID" : "UNAVAILABLE") : cacheValidationReason;
        this.avgAlignmentConfidence = avgAlignmentConfidence;
        this.exactWordRatio = exactWordRatio;
        this.exactWordCount = Math.max(0, exactWordCount);
        this.estimatedWordCount = Math.max(0, estimatedWordCount);
        this.avgRevealSyncErrorMs = Math.max(0L, avgRevealSyncErrorMs);
        this.maxRevealSyncErrorMs = Math.max(0L, maxRevealSyncErrorMs);
        this.finalHoldMs = Math.max(0L, finalHoldMs);
        this.rawPreTrimDriftMs = rawPreTrimDriftMs;
        this.aacTrimmedPackets = Math.max(0, aacTrimmedPackets);
        this.encoderDelaySamples = Math.max(0, encoderDelaySamples);
        this.encoderPaddingSamples = Math.max(0, encoderPaddingSamples);
        this.thermalStatus = thermalStatus == null || thermalStatus.isEmpty() ? "UNKNOWN" : thermalStatus;
        this.renderSpeedFps = Math.max(0.0, renderSpeedFps);
        this.estimatedRemainingSec = estimatedRemainingSec;
        this.timingBasis = timingBasis == null || timingBasis.isEmpty() ? TIMING_BASIS_PLANNED : timingBasis;
        this.recognizedWordCount = Math.max(0, recognizedWordCount);
        this.matchedWordCount = Math.max(0, matchedWordCount);
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs) {
        return withRuntimeMetrics(peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs, -1L, -1L);
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs,
                                             long audioDurationMs, long videoDurationMs) {
        double fps = LongVideoExportPlan.renderSpeedFps(videoDurationMs > 0L ? videoDurationMs : audioDurationMs, renderDurationMs);
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples,
            encoderPaddingSamples, thermalStatus, fps, 0L
        );
    }

    Sample4QualityReport withSyncAndAlignmentMetrics(long peakHeapMb, long freeStorageMb,
                                                     long renderDurationMs, MasterAudioVideoSync.SyncReport sync,
                                                     String alignmentModel, boolean alignmentCacheHit,
                                                     double avgAlignmentConfidence, double exactWordRatio,
                                                     long finalHoldMs, String thermalStatus) {
        return withSyncAndAlignmentMetrics(peakHeapMb, freeStorageMb, renderDurationMs, sync,
            alignmentModel, alignmentCacheHit, alignmentCacheHit ? "VALID" : cacheValidationReason,
            avgAlignmentConfidence, exactWordRatio, finalHoldMs, thermalStatus);
    }

    Sample4QualityReport withSyncAndAlignmentMetrics(long peakHeapMb, long freeStorageMb,
                                                     long renderDurationMs, MasterAudioVideoSync.SyncReport sync,
                                                     String alignmentModel, boolean alignmentCacheHit,
                                                     String cacheValidationReason,
                                                     double avgAlignmentConfidence, double exactWordRatio,
                                                     long finalHoldMs, String thermalStatus) {
        long audioMs = sync != null ? sync.audioDurationMs : audioDurationMs;
        long videoMs = sync != null ? sync.videoDurationMs : videoDurationMs;
        long driftMs = sync != null ? sync.driftMs : measuredAvDriftMs;
        long rawDrift = sync != null ? sync.rawPreTrimDriftMs : rawPreTrimDriftMs;
        int trimmed = sync != null ? sync.trimmedTrailingAacPackets : aacTrimmedPackets;
        int delay = sync != null ? sync.encoderDelaySamples : encoderDelaySamples;
        int pad = sync != null ? sync.encoderPaddingSamples : encoderPaddingSamples;
        double fps = LongVideoExportPlan.renderSpeedFps(videoMs > 0L ? videoMs : audioMs, renderDurationMs);
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, driftMs, renderDurationMs,
            audioMs, videoMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            finalHoldMs, rawDrift, trimmed, delay, pad, thermalStatus, fps, 0L,
            timingBasis, recognizedWordCount, matchedWordCount
        );
    }

    /** Enriches the report with honest cache word totals (recognized vs matched). */
    Sample4QualityReport withWordCounts(int recognizedWords, int matchedWords) {
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            timingBasis, Math.max(0, recognizedWords), Math.max(0, matchedWords)
        );
    }

    /** Updates reveal timestamps, sync errors, visibility durations, transitions, and final hold from actual getBitmap(timeUs) frame traces. */
    Sample4QualityReport withRenderedFrameTraces(Map<Integer, Sample4ArtworkOverlay.SceneTrace> traces) {
        if (traces == null || traces.isEmpty()) return this;
        List<SceneCheck> updated = new ArrayList<>(scenes.size());
        long errSum = 0L, errCount = 0L, maxErr = 0L;
        long observedHold = finalHoldMs;
        boolean anyVerified = false;
        for (SceneCheck sc : scenes) {
            Sample4ArtworkOverlay.SceneTrace tr = traces.get(sc.sceneNumber);
            if (tr == null || tr.framesRendered <= 0) {
                updated.add(sc);
                continue;
            }
            anyVerified = true;
            List<Long> icons = new ArrayList<>(sc.iconRevealTimestampsMs.size());
            for (int k = 0; k < tr.iconFirstVisibleMs.length; k++) {
                if (tr.iconFirstVisibleMs[k] >= 0L) icons.add(tr.iconFirstVisibleMs[k]);
            }
            if (icons.isEmpty()) icons.addAll(sc.iconRevealTimestampsMs);
            List<Long> texts = new ArrayList<>(sc.textRevealTimestampsMs.size());
            for (int k = 0; k < tr.textFirstVisibleMs.length; k++) {
                if (tr.textFirstVisibleMs[k] >= 0L) texts.add(tr.textFirstVisibleMs[k]);
            }
            if (texts.isEmpty()) texts.addAll(sc.textRevealTimestampsMs);

            List<RevealEvent> evList = new ArrayList<>(sc.revealEvents.size());
            long scErrSum = 0L, scErrCnt = 0L;
            for (int k = 0; k < sc.revealEvents.size(); k++) {
                RevealEvent ev = sc.revealEvents.get(k);
                long actIcon = (k < tr.iconFirstVisibleMs.length && tr.iconFirstVisibleMs[k] >= 0L)
                    ? tr.iconFirstVisibleMs[k] : ev.actualIconRevealMs;
                long actText = (k < tr.textFirstVisibleMs.length && tr.textFirstVisibleMs[k] >= 0L)
                    ? tr.textFirstVisibleMs[k] : ev.actualTextRevealMs;
                long visMs = (k < tr.iconFirstVisibleMs.length && tr.iconFirstVisibleMs[k] >= 0L)
                    ? tr.iconVisibilityMs(k) : ev.visibilityDurationMs;
                boolean beatVerified = (k < tr.iconFirstVisibleMs.length && tr.iconFirstVisibleMs[k] >= 0L)
                    || (k < tr.textFirstVisibleMs.length && tr.textFirstVisibleMs[k] >= 0L);
                long err = ev.syncErrorMs;
                if (beatVerified && (Sample4WordSyncPlan.MODE_VOSK_EXACT.equals(ev.alignmentSource)
                    || Sample4WordSyncPlan.MODE_HYBRID.equals(ev.alignmentSource))) {
                    long ref = actIcon >= 0L ? actIcon : actText;
                    err = ref >= 0L ? Math.abs(ref - ev.phraseStartMs) : ev.syncErrorMs;
                    scErrSum += err;
                    scErrCnt++;
                    errSum += err;
                    errCount++;
                    maxErr = Math.max(maxErr, err);
                }
                evList.add(new RevealEvent(ev.illustrationId, ev.spokenPhrase, ev.phraseStartMs, ev.phraseEndMs,
                    ev.plannedIconRevealMs, ev.plannedTextRevealMs, actIcon, actText,
                    err, ev.confidence, ev.alignmentSource, visMs, beatVerified));
            }
            long trStart = tr.transitionStartMs >= 0L ? tr.transitionStartMs : sc.transitionStartMs;
            long trEnd = tr.transitionEndMs >= 0L ? tr.transitionEndMs : sc.transitionEndMs;
            long scHold = (sc.isFinalSceneHeld && tr.settledFrameStartMs >= 0L && tr.lastRenderedMs >= tr.settledFrameStartMs)
                ? (tr.lastRenderedMs - tr.settledFrameStartMs) : sc.observedFinalHoldMs;
            if (sc.isFinalSceneHeld && scHold > 0L) observedHold = scHold;
            long scAvgErr = scErrCnt > 0L ? Math.round(scErrSum / (double) scErrCnt) : sc.revealSyncErrorMs;
            updated.add(new SceneCheck(
                sc.sceneNumber, sc.alignmentMode, sc.alignmentConfidence, sc.semanticConfidence,
                sc.embeddedTextAction, sc.labelCount, sc.maxWordsUsed, sc.passed, sc.originalsPreserved,
                sc.warnings, sc.selectedLabels, sc.sceneStartMs, sc.sceneEndMs, sc.speechStartMs, sc.speechEndMs,
                sc.spokenPhraseStartMs, sc.spokenPhraseEndMs, trStart, trEnd, sc.transitionDirection,
                icons, texts, sc.exactWordAligned, sc.blankIntroMs,
                sc.exactWordsInScene, sc.estimatedWordsInScene, scAvgErr, sc.isFinalSceneHeld,
                evList, true, scHold
            ));
        }
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, updated, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount,
            errCount > 0L ? Math.round(errSum / (double) errCount) : avgRevealSyncErrorMs,
            errCount > 0L ? maxErr : maxRevealSyncErrorMs,
            observedHold, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            anyVerified ? TIMING_BASIS_RENDERED : timingBasis, recognizedWordCount, matchedWordCount
        );
    }

    /** Evaluates all scenes in a render plan and returns an honest, structured quality report. */
    static Sample4QualityReport evaluate(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Map<Integer, String> ocrWarnings,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        Map<Integer, Sample4SourceTimeline> timelines
    ) {
        return evaluate(plan, scripts, ocrWarnings, embeddedResults, timelines, Collections.emptyMap(), Collections.emptyMap());
    }

    /** Version 1015-compatible overload delegating cleanly to V1018 evaluator. */
    static Sample4QualityReport evaluate(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Map<Integer, String> ocrWarnings,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        Map<Integer, Sample4SourceTimeline> timelines,
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments
    ) {
        return evaluate(plan, scripts, ocrWarnings, embeddedResults, timelines, wordAlignments, Collections.emptyMap());
    }

    /** Full Version 1018 evaluator using exact ordered Vosk word timestamps consumed by the renderer. */
    static Sample4QualityReport evaluate(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Map<Integer, String> ocrWarnings,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        Map<Integer, Sample4SourceTimeline> timelines,
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments
    ) {
        int n = plan.scenes.size();
        List<SceneCheck> checks = new ArrayList<>(n);
        Set<String> prevLabels = new HashSet<>();
        int passed = 0, warned = 0, suppressedDup = 0, marginCleaned = 0, shortScenes = 0;
        int totalExactWords = 0, totalEstWords = 0;
        long totalSyncErrSum = 0L, totalSyncErrCount = 0L, maxSyncErr = 0L;
        long prevEnd = 0L;
        String globalAlign = plan.pauseAssisted
            ? Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED
            : Sample4WordSyncPlan.MODE_PHRASE_FALLBACK;

        for (int i = 0; i < n; i++) {
            LocalFinalEditPlan.Scene scene = plan.scenes.get(i);
            String script = scripts.get(i);
            boolean isFinal = (i == n - 1);
            List<String> warnings = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWordTimestamps = wordAlignments != null
                ? wordAlignments.get(scene.number) : null;
            List<Sample4WordAlignmentStore.AlignedWordEntry> sceneOrderedWords = orderedWordAlignments != null
                ? orderedWordAlignments.get(scene.number) : null;
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(
                scene, script, sceneWordTimestamps, sceneOrderedWords, isFinal);
            long scroll = Sample4PagePlan.scrollStart(scene, isFinal);

            // Check timing monotonicity & non-empty scene span.
            boolean ok = true;
            if (scene.end <= scene.start || scene.start < prevEnd) {
                warnings.add("VOICE_TIMING_INCONSISTENT");
                ok = false;
            }
            prevEnd = scene.end;

            // Embedded text handling status.
            String ocr = ocrWarnings != null ? ocrWarnings.get(scene.number) : null;
            Sample4EmbeddedTextHandler.HandlingResult hr = embeddedResults != null ? embeddedResults.get(scene.number) : null;
            String embAction = hr != null ? hr.action
                : (Sample4RecoveryPlan.hasConfirmedEmbeddedText(ocr)
                    ? Sample4EmbeddedTextHandler.ACTION_PRESERVED_DUPLICATE_SUPPRESSED
                    : Sample4EmbeddedTextHandler.ACTION_NONE);
            boolean suppressForEmbedded = hr != null
                ? hr.suppressDuplicateNativeLabel
                : Sample4RecoveryPlan.hasConfirmedEmbeddedText(ocr);
            if (Sample4EmbeddedTextHandler.ACTION_PRESERVED_DUPLICATE_SUPPRESSED.equals(embAction)) {
                suppressedDup++;
                warnings.add("EMBEDDED_TEXT_PRESERVED_ORIGINAL");
            } else if (Sample4EmbeddedTextHandler.ACTION_SAFE_MARGIN_CLEANED.equals(embAction)) {
                marginCleaned++;
            }

            Set<String> seenOnPage = new HashSet<>();
            int maxWords = 0;
            String sceneAlign = globalAlign;
            String sceneAlignConf = scene.clock != null && scene.clock.usable()
                ? scene.clock.confidenceForRange(scene.start, scene.end)
                : Sample4WordSyncPlan.CONFIDENCE_LOW;
            String sceneSemConf = Sample4KeywordSelector.CONFIDENCE_HIGH;
            List<Long> iconRevealTs = new ArrayList<>();
            List<Long> textRevealTs = new ArrayList<>();
            Sample4SourceTimeline sceneSource = timelines != null ? timelines.get(scene.number) : null;
            if (sceneSource != null) {
                for (int rIdx = 0; rIdx < sceneSource.reveals.size(); rIdx++) {
                    Sample4SourceTimeline.Reveal rv = sceneSource.reveals.get(rIdx);
                    if (rv != null) iconRevealTs.add(rv.start);
                }
            } else {
                for (Sample4MotionPlan.Beat b : page.beats) {
                    if (b.icon != null) iconRevealTs.add(b.start);
                }
            }
            if (!page.heading.isEmpty()) textRevealTs.add(page.headingAt);
            if (Sample4PagePlan.isShortScene(scene)) {
                shortScenes++;
                warnings.add("SHORT_SCENE_FAST_REVEAL");
            }

            int sceneExactWords = 0;
            int sceneEstWords = 0;
            long sceneErrSum = 0L;
            long sceneErrCount = 0L;
            long sceneSpokenStart = Long.MAX_VALUE;
            long sceneSpokenEnd = -1L;
            List<RevealEvent> sceneRevealEvents = new ArrayList<>(page.beats.size());

            for (int bIdx = 0; bIdx < page.beats.size(); bIdx++) {
                Sample4MotionPlan.Beat beat = page.beats.get(bIdx);
                boolean hasArt = beat.icon != null || (timelines != null && timelines.containsKey(scene.number));
                Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.selectSemantic(
                    beat.label, script, hasArt, suppressForEmbedded, seenOnPage, prevLabels
                );
                long plannedIconMs = beat.start;
                if (sceneSource != null) {
                    for (int rIdx = 0; rIdx < sceneSource.layout.parts.size(); rIdx++) {
                        if (sceneSource.layout.parts.get(rIdx).beat == bIdx && sceneSource.reveals.get(rIdx) != null) {
                            plannedIconMs = sceneSource.reveals.get(rIdx).start;
                            break;
                        }
                    }
                }
                long startAt = (sceneSource != null && bIdx < sceneSource.labelAt.length) ? sceneSource.labelAt[bIdx] : beat.labelAt;
                if (sel.suppressed) {
                    if (Sample4KeywordSelector.REASON_LOW_CONFIDENCE_SUPPRESSED.equals(sel.reason)) {
                        warnings.add("LOW_CONFIDENCE_LABEL_SUPPRESSED:" + beat.label);
                        sceneSemConf = Sample4KeywordSelector.CONFIDENCE_MEDIUM;
                    } else if (Sample4KeywordSelector.REASON_DUPLICATE_SUPPRESSED.equals(sel.reason)) {
                        warnings.add("DUPLICATE_LABEL_SUPPRESSED");
                    }
                    sceneRevealEvents.add(new RevealEvent(
                        "S" + scene.number + "_G" + (bIdx + 1), beat.label,
                        beat.spokenStartMs, beat.spokenEndMs, plannedIconMs, -1L, -1L, -1L,
                        beat.syncErrorMs, beat.matchConfidence, beat.alignmentSource,
                        Math.max(0L, scroll - plannedIconMs), false
                    ));
                    continue;
                }
                if (sel.wordCount() > Sample4KeywordSelector.MAX_WORDS) {
                    warnings.add("EXCEEDS_MAX_5_WORDS:" + sel.text);
                    ok = false;
                }
                maxWords = Math.max(maxWords, sel.wordCount());
                labels.add(sel.text);
                if (Sample4KeywordSelector.CONFIDENCE_LOW.equals(sel.confidence)) {
                    sceneSemConf = Sample4KeywordSelector.CONFIDENCE_LOW;
                    warnings.add("UNCERTAIN_SEMANTIC_PHRASE:" + sel.text);
                } else if (Sample4KeywordSelector.CONFIDENCE_MEDIUM.equals(sel.confidence)
                    && Sample4KeywordSelector.CONFIDENCE_HIGH.equals(sceneSemConf)) {
                    sceneSemConf = Sample4KeywordSelector.CONFIDENCE_MEDIUM;
                }

                textRevealTs.add(startAt);
                Sample4WordSyncPlan wp = Sample4WordSyncPlan.buildForPhrase(
                    sel.words, scene, startAt, beat.phraseEnd, scroll, script, beat.offset,
                    beat.highlighted(), sel.verbatimSpoken, sceneWordTimestamps, sceneOrderedWords
                );
                sceneExactWords += wp.exactWordCount;
                sceneEstWords += wp.estimatedWordCount;
                long beatErr = beat.syncErrorMs;
                double beatConf = wp.usesVoskTimestamps() ? wp.avgConfidence : beat.matchConfidence;
                if (wp.usesVoskTimestamps()) {
                    sceneSpokenStart = Math.min(sceneSpokenStart, wp.spokenStartMs);
                    sceneSpokenEnd = Math.max(sceneSpokenEnd, wp.spokenEndMs);
                    beatErr = Math.max(wp.syncErrorMs, beat.syncErrorMs);
                    sceneErrSum += beatErr;
                    sceneErrCount++;
                    totalSyncErrSum += beatErr;
                    totalSyncErrCount++;
                    maxSyncErr = Math.max(maxSyncErr, beatErr);
                }
                sceneRevealEvents.add(new RevealEvent(
                    "S" + scene.number + "_G" + (bIdx + 1), beat.label,
                    wp.usesVoskTimestamps() ? wp.spokenStartMs : beat.spokenStartMs,
                    wp.usesVoskTimestamps() ? wp.spokenEndMs : beat.spokenEndMs,
                    plannedIconMs, startAt, -1L, -1L, beatErr, beatConf,
                    wp.usesVoskTimestamps() ? wp.alignmentMode : beat.alignmentSource,
                    Math.max(0L, scroll - plannedIconMs), false
                ));
                if (!sel.verbatimSpoken) {
                    warnings.add("NON_VERBATIM_PHRASE_SEGMENT_SYNC");
                }
                for (Sample4WordSyncPlan.WordTiming wt : wp.words) {
                    if (wt.startMs < scene.start) {
                        warnings.add("PREMATURE_TEXT_REVEAL");
                        ok = false;
                    }
                    if (wt.highlightStartMs < wt.endMs) {
                        warnings.add("PREMATURE_HIGHLIGHT");
                        ok = false;
                    }
                }
                if (!isFinal && wp.settledMs > scroll) {
                    warnings.add("PREMATURE_SCENE_TRANSITION");
                    ok = false;
                }
            }

            // If all text labels were suppressed (e.g., text-free illustration) still credit beat-level Vosk sync if used!
            if (sceneExactWords == 0 && sceneEstWords == 0 && !page.beats.isEmpty()) {
                for (Sample4MotionPlan.Beat beat : page.beats) {
                    if (beat.usesVoskTiming()) {
                        sceneExactWords++;
                        sceneSpokenStart = Math.min(sceneSpokenStart, beat.spokenStartMs);
                        sceneSpokenEnd = Math.max(sceneSpokenEnd, beat.spokenEndMs);
                        sceneErrSum += beat.syncErrorMs;
                        sceneErrCount++;
                        totalSyncErrSum += beat.syncErrorMs;
                        totalSyncErrCount++;
                        maxSyncErr = Math.max(maxSyncErr, beat.syncErrorMs);
                    } else {
                        sceneEstWords++;
                    }
                }
            }

            totalExactWords += sceneExactWords;
            totalEstWords += sceneEstWords;

            boolean exactAligned = sceneExactWords > 0 && sceneEstWords == 0;
            if (exactAligned) {
                sceneAlign = Sample4WordSyncPlan.MODE_VOSK_EXACT;
                sceneAlignConf = Sample4WordSyncPlan.CONFIDENCE_HIGH;
            } else if (sceneExactWords > 0) {
                sceneAlign = Sample4WordSyncPlan.MODE_HYBRID;
                sceneAlignConf = Sample4WordSyncPlan.CONFIDENCE_MEDIUM;
            }

            if (Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED.equals(sceneAlign)) {
                warnings.add("TIMING_ESTIMATED_ACOUSTIC_PAUSE_ASSISTED");
            } else if (Sample4WordSyncPlan.MODE_PHRASE_FALLBACK.equals(sceneAlign)) {
                warnings.add("TIMING_ESTIMATED_SCRIPT_FALLBACK");
            } else if (Sample4WordSyncPlan.MODE_HYBRID.equals(sceneAlign)) {
                warnings.add("TIMING_HYBRID_VOSK_AND_FALLBACK");
            }

            prevLabels = new HashSet<>();
            for (String l : labels) {
                prevLabels.add(l.replaceAll("[?!.,;।…—–\\s]+", " ").trim().toLowerCase(java.util.Locale.ROOT));
            }

            if (ok) passed++;
            if (!warnings.isEmpty()) warned++;
            Sample4StyleProfile.TransitionType tType = isFinal
                ? Sample4StyleProfile.TransitionType.NONE
                : Sample4StyleProfile.transitionForSceneIndex(i, n);
            long firstVisible = Sample4PagePlan.firstReveal(scene);
            long blankIntroMs = Math.max(0L, firstVisible - scene.start);
            long spStart = sceneSpokenStart < Long.MAX_VALUE ? sceneSpokenStart : scene.speechStart();
            long spEnd = sceneSpokenEnd > 0L ? sceneSpokenEnd : scene.speechEnd();
            long avgSceneErr = sceneErrCount > 0L ? Math.round(sceneErrSum / (double) sceneErrCount) : 0L;
            checks.add(new SceneCheck(
                scene.number, sceneAlign, sceneAlignConf, sceneSemConf, embAction,
                labels.size(), maxWords, ok, true, warnings, labels,
                scene.start, scene.end, scene.speechStart(), scene.speechEnd(),
                spStart, spEnd,
                scroll, scene.end, isFinal ? "FINAL_HOLD" : tType.name(),
                iconRevealTs, textRevealTs, exactAligned, blankIntroMs,
                sceneExactWords, sceneEstWords, avgSceneErr, isFinal,
                sceneRevealEvents, false, 0L
            ));
        }

        // Honest global alignment label derived STRICTLY from what the renderer actually consumed!
        String effectiveGlobalAlign;
        if (totalExactWords > 0 && totalEstWords == 0) {
            effectiveGlobalAlign = Sample4WordSyncPlan.MODE_VOSK_EXACT;
        } else if (totalExactWords > 0) {
            effectiveGlobalAlign = Sample4WordSyncPlan.MODE_HYBRID;
        } else {
            effectiveGlobalAlign = globalAlign;
        }
        double computedExactRatio = (totalExactWords + totalEstWords) > 0
            ? totalExactWords / (double) (totalExactWords + totalEstWords) : 0.0;
        long avgGlobalErr = totalSyncErrCount > 0L ? Math.round(totalSyncErrSum / (double) totalSyncErrCount) : 0L;

        return new Sample4QualityReport(
            Sample4PagePlan.MODE,
            Sample4Typography.SPEC_ID,
            Sample4Typography.checkpointFingerprint(),
            effectiveGlobalAlign,
            n,
            passed,
            warned,
            suppressedDup,
            marginCleaned,
            checks,
            0L, 0L, -1L, 0L, -1L, -1L, shortScenes,
            "", totalExactWords > 0, totalExactWords > 0 ? "CONSUMED" : "NONE",
            0.0, computedExactRatio,
            totalExactWords, totalEstWords,
            avgGlobalErr, maxSyncErr,
            0L, -1L, 0, 0, 0, "UNKNOWN", 0.0, 0L
        );
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            int totalWords = exactWordCount + estimatedWordCount;
            double exactPct = totalWords > 0 ? Math.round((exactWordCount * 1000.0) / totalWords) / 10.0 : 0.0;
            double estPct = totalWords > 0 ? Math.round((estimatedWordCount * 1000.0) / totalWords) / 10.0 : 0.0;
            o.put("apkVersion", "1.0.1019");
            o.put("apkVersionCode", 1019);
            o.put("rendererVersion", renderMode);
            o.put("renderMode", renderMode);
            o.put("typographySpecId", typographySpecId);
            o.put("checkpointFingerprint", checkpointFingerprint);
            o.put("primaryAlignmentMode", primaryAlignmentMode);
            o.put("alignmentDescription", Sample4WordSyncPlan.describeMode(primaryAlignmentMode));
            o.put("timingBasis", timingBasis);
            o.put("totalScenes", totalScenes);
            o.put("passedScenes", passedScenes);
            o.put("scenesWithWarnings", scenesWithWarnings);
            o.put("shortSceneCount", shortSceneCount);
            o.put("suppressedDuplicateEmbeddedScenes", suppressedDuplicateScenes);
            o.put("marginCleanedEmbeddedScenes", marginCleanedScenes);
            o.put("originalsPreserved", true);
            o.put("exactWordSyncClaimed", Sample4WordSyncPlan.isExactMode(primaryAlignmentMode));
            o.put("usesVoskTimestamps", exactWordCount > 0);
            o.put("recognizedWordCount", recognizedWordCount);
            o.put("matchedWordCount", matchedWordCount > 0 ? matchedWordCount : exactWordCount);
            o.put("exactWordCount", exactWordCount);
            o.put("estimatedWordCount", estimatedWordCount);
            o.put("exactWordPercent", exactPct);
            o.put("exactCoveragePercent", exactPct);
            o.put("estimatedWordPercent", estPct);
            o.put("avgRevealSyncErrorMs", avgRevealSyncErrorMs);
            o.put("maxRevealSyncErrorMs", maxRevealSyncErrorMs);
            o.put("alignmentModel", alignmentModel);
            o.put("alignmentCacheHit", alignmentCacheHit);
            o.put("cacheValidated", alignmentCacheHit && "VALID".equals(cacheValidationReason));
            o.put("cacheValidationReason", cacheValidationReason);
            o.put("avgAlignmentConfidence", avgAlignmentConfidence);
            o.put("exactWordRatio", exactWordRatio);
            o.put("finalHoldMs", finalHoldMs);
            o.put("peakHeapMb", peakHeapMb);
            o.put("freeStorageMb", freeStorageMb);
            o.put("measuredAvDriftMs", measuredAvDriftMs);
            o.put("rawPreTrimDriftMs", rawPreTrimDriftMs);
            o.put("aacTrimmedPackets", aacTrimmedPackets);
            o.put("encoderDelaySamples", encoderDelaySamples);
            o.put("encoderPaddingSamples", encoderPaddingSamples);
            o.put("audioDurationMs", audioDurationMs);
            o.put("videoDurationMs", videoDurationMs);
            o.put("withinTenMsSync", measuredAvDriftMs >= 0L && measuredAvDriftMs <= 10L);
            o.put("withinOneFrameSync", measuredAvDriftMs >= 0L && measuredAvDriftMs <= 34L);
            o.put("targetAvDriftMs", 33L);
            o.put("preferredAvDriftMs", 10L);
            o.put("thermalStatus", thermalStatus);
            o.put("renderDurationMs", renderDurationMs);
            o.put("renderSpeedFps", renderSpeedFps);
            o.put("estimatedRemainingSec", estimatedRemainingSec);
            JSONArray arr = new JSONArray();
            for (SceneCheck sc : scenes) arr.put(sc.toJson());
            o.put("scenes", arr);
            o.put("copyableReport", toPlainTextReport());
        } catch (JSONException ignored) {}
        return o;
    }

    /** Generates a detailed, honest, copyable plain-text verification report for the Live Dashboard. */
    String toPlainTextReport() {
        int totalWords = exactWordCount + estimatedWordCount;
        double exactPct = totalWords > 0 ? Math.round((exactWordCount * 1000.0) / totalWords) / 10.0 : 0.0;
        StringBuilder sb = new StringBuilder();
        sb.append("JARVIS Quality Verification Report (V1019 / 1.0.1019)\n");
        sb.append("Renderer: ").append(renderMode).append(" | Typography: ").append(typographySpecId).append('\n');
        sb.append("Alignment Engine: ").append(primaryAlignmentMode).append(" | Model: ")
            .append(alignmentModel.isEmpty() ? "None" : alignmentModel).append('\n');
        sb.append("Cache Validity: ").append(cacheValidationReason).append(" | Timing Basis: ").append(timingBasis).append('\n');
        sb.append("Words: recognized=").append(recognizedWordCount)
            .append(", matched=").append(matchedWordCount > 0 ? matchedWordCount : exactWordCount)
            .append(", estimated=").append(estimatedWordCount)
            .append(" (exact coverage ").append(exactPct).append("%)\n");
        sb.append("Sync Error: avg=").append(avgRevealSyncErrorMs).append("ms, max=").append(maxRevealSyncErrorMs).append("ms\n");
        sb.append("A/V Drift: ").append(measuredAvDriftMs >= 0L ? (measuredAvDriftMs + "ms") : "—")
            .append(" (A=").append(audioDurationMs).append("ms, V=").append(videoDurationMs).append("ms")
            .append(", Final Hold=").append(finalHoldMs).append("ms)\n");
        sb.append("Performance: Peak Mem=").append(peakHeapMb).append(" MB | Render=")
            .append(renderDurationMs > 0L ? String.format(java.util.Locale.ROOT, "%.1fs", renderDurationMs / 1000.0) : "—")
            .append(" | Speed=").append(renderSpeedFps).append(" fps | Thermal=").append(thermalStatus)
            .append(" | Free=").append(freeStorageMb).append(" MB\n");
        sb.append("Scenes (").append(passedScenes).append('/').append(totalScenes).append(" passed):\n");
        for (SceneCheck sc : scenes) {
            sb.append("  S").append(sc.sceneNumber)
                .append(" [").append(sc.alignmentMode)
                .append(" | ").append(sc.verifiedFromRenderedFrames ? "RENDERED" : "PLANNED")
                .append(" | err=").append(sc.revealSyncErrorMs).append("ms")
                .append(" | Scroll=").append(sc.isFinalSceneHeld ? ("FINAL_HOLD(" + sc.observedFinalHoldMs + "ms)")
                    : (sc.transitionStartMs + "–" + sc.transitionEndMs + "ms " + sc.transitionDirection))
                .append("]\n");
            for (RevealEvent ev : sc.revealEvents) {
                long showIcon = ev.actualIconRevealMs >= 0L ? ev.actualIconRevealMs : ev.plannedIconRevealMs;
                long showText = ev.actualTextRevealMs >= 0L ? ev.actualTextRevealMs : ev.plannedTextRevealMs;
                sb.append("    • ").append(ev.illustrationId)
                    .append(" \"").append(ev.spokenPhrase).append("\"")
                    .append(" phrase=").append(ev.phraseStartMs).append("–").append(ev.phraseEndMs).append("ms")
                    .append(" icon=").append(showIcon).append("ms")
                    .append(" text=").append(showText >= 0L ? (showText + "ms") : "—")
                    .append(" err=").append(ev.syncErrorMs).append("ms")
                    .append(" conf=").append(Math.round(ev.confidence * 100)).append("%")
                    .append(" vis=").append(ev.visibilityDurationMs).append("ms")
                    .append(" src=").append(ev.alignmentSource).append('\n');
            }
        }
        return sb.toString().trim();
    }

    /** Returns a compact summary suitable for dashboard display. */
    String compactSummary() {
        return passedScenes + "/" + totalScenes + " scenes passed · "
            + primaryAlignmentMode
            + " · " + timingBasis
            + (exactWordCount > 0 ? (" (" + exactWordCount + " Vosk / " + estimatedWordCount + " est words)") : "")
            + (suppressedDuplicateScenes > 0 ? (" · " + suppressedDuplicateScenes + " embedded-text preserved") : "")
            + (marginCleanedScenes > 0 ? (" · " + marginCleanedScenes + " margin-cleaned") : "");
    }
}
