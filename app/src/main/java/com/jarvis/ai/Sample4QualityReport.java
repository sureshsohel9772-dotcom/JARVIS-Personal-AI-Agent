package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Automated per-scene & project-wide Sample 3D quality verifier (Engine V1020).
 *
 * Audits every scene honestly using the exact same authoritative semantic cues consumed by the renderer:
 * - Distinguishes `RENDERED_CALLBACK_VERIFIED` (getBitmap frame tracing — NOT decoded MP4 pixel inspection)
 *   from `PLANNED_TIMELINE_ONLY`.
 * - Reports exact script-word coverage (`matchedScriptWords / totalScriptWords`) separately from
 *   displayed-label word coverage and ASR recognized word count (never fabricating 100% coverage).
 * - Grades every reliably aligned reveal event honestly as PASS (<=150ms) or FAIL (>150ms) with
 *   EARLY/LATE direction, icon & text sync errors, p95, max, avg, and count >150ms.
 */
final class Sample4QualityReport {

    static final String TIMING_BASIS_ENCODED_PIXEL = "ENCODED_PIXEL_VERIFIED";
    static final String TIMING_BASIS_RENDERED = "RENDERED_CALLBACK_VERIFIED";
    static final String TIMING_BASIS_PLANNED = "PLANNED_TIMELINE_ONLY";
    static final String VERIFICATION_NOTE_ENCODED_PIXEL =
        "Decoded MP4 pixel inspection with exact presentation timestamp (PTS) verification";
    static final String VERIFICATION_NOTE_CALLBACK =
        "Renderer callback frame tracing (not decoded MP4 pixel inspection)";
    static final String VERIFICATION_NOTE_PLANNED =
        "Planned timeline estimates only (no rendered frame callbacks recorded)";
    static final long PREFERRED_SYNC_TOLERANCE_MS = 100L;
    static final long MAX_SYNC_TOLERANCE_MS = 150L;

    static String directionLabel(long actualMs, long cueMs) {
        if (actualMs < 0L) return "UNVERIFIED";
        long delta = actualMs - cueMs;
        if (delta == 0L) return "EXACT";
        return delta < 0L ? "EARLY" : "LATE";
    }

    static String syncStatusFor(boolean voskBacked, long iconErrMs, long textErrMs, boolean hasIcon, boolean hasText) {
        if (!voskBacked) return "ESTIMATED";
        long worst = 0L;
        if (hasIcon && iconErrMs >= 0L) worst = Math.max(worst, iconErrMs);
        if (hasText && textErrMs >= 0L) worst = Math.max(worst, textErrMs);
        return worst <= MAX_SYNC_TOLERANCE_MS ? "PASS" : "FAIL";
    }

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
        final long iconSyncErrorMs;
        final long textSyncErrorMs;
        final String iconDirection;
        final String textDirection;
        final long syncErrorMs;
        final String syncStatus;
        final double confidence;
        final String alignmentSource;
        final long visibilityDurationMs;
        final long transitionStartMs;
        final long transitionEndMs;
        final boolean verifiedFromRenderedFrames;

        RevealEvent(String illustrationId, String spokenPhrase, long phraseStartMs, long phraseEndMs,
                    long plannedIconRevealMs, long plannedTextRevealMs,
                    long actualIconRevealMs, long actualTextRevealMs,
                    long syncErrorMs, double confidence, String alignmentSource,
                    long visibilityDurationMs, boolean verifiedFromRenderedFrames) {
            this(illustrationId, spokenPhrase, phraseStartMs, phraseEndMs,
                plannedIconRevealMs, plannedTextRevealMs, actualIconRevealMs, actualTextRevealMs,
                syncErrorMs, confidence, alignmentSource, visibilityDurationMs,
                -1L, -1L, verifiedFromRenderedFrames);
        }

        RevealEvent(String illustrationId, String spokenPhrase, long phraseStartMs, long phraseEndMs,
                    long plannedIconRevealMs, long plannedTextRevealMs,
                    long actualIconRevealMs, long actualTextRevealMs,
                    long syncErrorMs, double confidence, String alignmentSource,
                    long visibilityDurationMs, long transitionStartMs, long transitionEndMs,
                    boolean verifiedFromRenderedFrames) {
            this.illustrationId = illustrationId == null ? "" : illustrationId;
            this.spokenPhrase = spokenPhrase == null ? "" : spokenPhrase;
            this.phraseStartMs = Math.max(0L, phraseStartMs);
            this.phraseEndMs = Math.max(this.phraseStartMs, phraseEndMs);
            this.plannedIconRevealMs = plannedIconRevealMs;
            this.plannedTextRevealMs = plannedTextRevealMs;
            this.actualIconRevealMs = actualIconRevealMs;
            this.actualTextRevealMs = actualTextRevealMs;
            this.alignmentSource = alignmentSource == null ? Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED : alignmentSource;
            boolean voskBacked = Sample4WordSyncPlan.MODE_VOSK_EXACT.equals(this.alignmentSource)
                || Sample4WordSyncPlan.MODE_HYBRID.equals(this.alignmentSource);
            long evalIcon = actualIconRevealMs >= 0L ? actualIconRevealMs : plannedIconRevealMs;
            long evalText = actualTextRevealMs >= 0L ? actualTextRevealMs : plannedTextRevealMs;
            this.iconSyncErrorMs = evalIcon >= 0L ? Math.abs(evalIcon - this.phraseStartMs) : -1L;
            this.textSyncErrorMs = evalText >= 0L ? Math.abs(evalText - this.phraseStartMs) : -1L;
            this.iconDirection = directionLabel(evalIcon, this.phraseStartMs);
            this.textDirection = directionLabel(evalText, this.phraseStartMs);
            long worst = Math.max(0L, syncErrorMs);
            if (voskBacked) {
                if (this.iconSyncErrorMs >= 0L) worst = Math.max(worst, this.iconSyncErrorMs);
                if (this.textSyncErrorMs >= 0L) worst = Math.max(worst, this.textSyncErrorMs);
            }
            this.syncErrorMs = worst;
            this.syncStatus = syncStatusFor(voskBacked, this.iconSyncErrorMs, this.textSyncErrorMs,
                evalIcon >= 0L, evalText >= 0L);
            this.confidence = Math.max(0.0, Math.min(1.0, Double.isFinite(confidence) ? confidence : 0.0));
            this.visibilityDurationMs = Math.max(0L, visibilityDurationMs);
            this.transitionStartMs = transitionStartMs;
            this.transitionEndMs = transitionEndMs;
            this.verifiedFromRenderedFrames = verifiedFromRenderedFrames;
        }

        boolean isVoskBacked() {
            return Sample4WordSyncPlan.MODE_VOSK_EXACT.equals(alignmentSource)
                || Sample4WordSyncPlan.MODE_HYBRID.equals(alignmentSource);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("illustrationId", illustrationId);
                o.put("spokenPhrase", spokenPhrase);
                o.put("cueTimestampMs", phraseStartMs);
                o.put("phraseStartMs", phraseStartMs);
                o.put("phraseEndMs", phraseEndMs);
                o.put("plannedIconRevealMs", plannedIconRevealMs);
                o.put("plannedTextRevealMs", plannedTextRevealMs);
                o.put("actualIconRevealMs", actualIconRevealMs);
                o.put("actualTextRevealMs", actualTextRevealMs);
                o.put("iconSyncErrorMs", iconSyncErrorMs);
                o.put("textSyncErrorMs", textSyncErrorMs);
                o.put("iconDirection", iconDirection);
                o.put("textDirection", textDirection);
                o.put("syncErrorMs", syncErrorMs);
                o.put("syncStatus", syncStatus);
                o.put("confidence", Math.round(confidence * 1000.0) / 1000.0);
                o.put("alignmentSource", alignmentSource);
                o.put("visibilityDurationMs", visibilityDurationMs);
                o.put("transitionStartMs", transitionStartMs);
                o.put("transitionEndMs", transitionEndMs);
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
    final long p95RevealSyncErrorMs;
    final int eventsExceeding150Ms;
    final int totalEvaluatedRevealEvents;
    final int exactSemanticRevealEvents;
    final long finalHoldMs;
    final long rawPreTrimDriftMs;
    final int aacTrimmedPackets;
    final int encoderDelaySamples;
    final int encoderPaddingSamples;
    final String thermalStatus;
    final double renderSpeedFps;
    final long estimatedRemainingSec;
    final String timingBasis;
    final int totalScriptWords;
    final int recognizedWordCount; // -1 when not recorded in legacy cache
    final int matchedWordCount;
    final int packageVersionCode;
    final String packageVersionName;
    private volatile Sample4PreflightScheduler.PreflightReport preflightReport;
    private volatile Sample4EncodedVisualVerifier.VerificationReport encodedVerificationReport;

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
                                 long p95RevealSyncErrorMs, int eventsExceeding150Ms,
                                 int totalEvaluatedRevealEvents, int exactSemanticRevealEvents,
                                 long finalHoldMs, long rawPreTrimDriftMs,
                                 int aacTrimmedPackets, int encoderDelaySamples, int encoderPaddingSamples,
                                 String thermalStatus, double renderSpeedFps, long estimatedRemainingSec,
                                 String timingBasis, int totalScriptWords, int recognizedWordCount, int matchedWordCount,
                                 int packageVersionCode, String packageVersionName) {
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
        this.p95RevealSyncErrorMs = Math.max(0L, p95RevealSyncErrorMs);
        this.eventsExceeding150Ms = Math.max(0, eventsExceeding150Ms);
        this.totalEvaluatedRevealEvents = Math.max(0, totalEvaluatedRevealEvents);
        this.exactSemanticRevealEvents = Math.max(0, exactSemanticRevealEvents);
        this.finalHoldMs = Math.max(0L, finalHoldMs);
        this.rawPreTrimDriftMs = rawPreTrimDriftMs;
        this.aacTrimmedPackets = Math.max(0, aacTrimmedPackets);
        this.encoderDelaySamples = Math.max(0, encoderDelaySamples);
        this.encoderPaddingSamples = Math.max(0, encoderPaddingSamples);
        this.thermalStatus = thermalStatus == null || thermalStatus.isEmpty() ? "UNKNOWN" : thermalStatus;
        this.renderSpeedFps = Math.max(0.0, renderSpeedFps);
        this.estimatedRemainingSec = estimatedRemainingSec;
        this.timingBasis = timingBasis == null || timingBasis.isEmpty() ? TIMING_BASIS_PLANNED : timingBasis;
        this.totalScriptWords = Math.max(0, totalScriptWords);
        this.recognizedWordCount = recognizedWordCount >= 0 ? recognizedWordCount : -1;
        this.matchedWordCount = Math.max(0, matchedWordCount);
        this.packageVersionCode = packageVersionCode > 0 ? packageVersionCode : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE;
        this.packageVersionName = packageVersionName != null && !packageVersionName.isEmpty()
            ? packageVersionName : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME;
    }

    private static long[] computeErrorStats(List<SceneCheck> sceneList) {
        List<Long> errs = new ArrayList<>();
        int over150 = 0;
        int totalEv = 0;
        int exactEv = 0;
        long sum = 0L, max = 0L;
        for (SceneCheck sc : sceneList) {
            for (RevealEvent ev : sc.revealEvents) {
                totalEv++;
                if (ev.isVoskBacked()) {
                    exactEv++;
                    long e = ev.syncErrorMs;
                    errs.add(e);
                    sum += e;
                    if (e > max) max = e;
                    if (e > MAX_SYNC_TOLERANCE_MS) over150++;
                }
            }
        }
        long avg = errs.isEmpty() ? 0L : Math.round(sum / (double) errs.size());
        long p95 = 0L;
        if (!errs.isEmpty()) {
            Collections.sort(errs);
            int idx = Math.min(errs.size() - 1, (int) Math.ceil(errs.size() * 0.95) - 1);
            p95 = errs.get(Math.max(0, idx));
        }
        return new long[]{avg, max, p95, over150, totalEv, exactEv};
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs) {
        return withRuntimeMetrics(peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs, -1L, -1L);
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs,
                                             long audioDurationMs, long videoDurationMs) {
        double fps = LongVideoExportPlan.renderSpeedFps(videoDurationMs > 0L ? videoDurationMs : audioDurationMs, renderDurationMs);
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            p95RevealSyncErrorMs, eventsExceeding150Ms, totalEvaluatedRevealEvents, exactSemanticRevealEvents,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples,
            encoderPaddingSamples, thermalStatus, fps, 0L,
            timingBasis, totalScriptWords, recognizedWordCount, matchedWordCount,
            packageVersionCode, packageVersionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = this.encodedVerificationReport;
        return copy;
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
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, driftMs, renderDurationMs,
            audioMs, videoMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            p95RevealSyncErrorMs, eventsExceeding150Ms, totalEvaluatedRevealEvents, exactSemanticRevealEvents,
            finalHoldMs, rawDrift, trimmed, delay, pad, thermalStatus, fps, 0L,
            timingBasis, totalScriptWords, recognizedWordCount, matchedWordCount,
            packageVersionCode, packageVersionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = this.encodedVerificationReport;
        return copy;
    }

    Sample4EncodedVisualVerifier.VerificationReport getEncodedVerificationReport() {
        return this.encodedVerificationReport;
    }

    /** Attaches full-project preflight validation & auto-recovery report (V1021). */
    Sample4QualityReport withPreflightReport(Sample4PreflightScheduler.PreflightReport report) {
        this.preflightReport = report;
        return this;
    }

    /** Attaches decoded MP4 multi-frame pixel verification, calibration, recovery, part-reuse & thermal report (V1023). */
    Sample4QualityReport withEncodedVerificationReport(Sample4EncodedVisualVerifier.VerificationReport report) {
        if (report == null) return this;
        String upgradedBasis = TIMING_BASIS_ENCODED_PIXEL.equals(report.timingBasis)
            ? TIMING_BASIS_ENCODED_PIXEL : this.timingBasis;
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            p95RevealSyncErrorMs, eventsExceeding150Ms, totalEvaluatedRevealEvents, exactSemanticRevealEvents,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            upgradedBasis, totalScriptWords, recognizedWordCount, matchedWordCount,
            packageVersionCode, packageVersionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = report;
        return copy;
    }

    /** Records exact runtime Android package version (distinct from engine version V1023). */
    Sample4QualityReport withPackageVersion(int versionCode, String versionName) {
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            p95RevealSyncErrorMs, eventsExceeding150Ms, totalEvaluatedRevealEvents, exactSemanticRevealEvents,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            timingBasis, totalScriptWords, recognizedWordCount, matchedWordCount,
            versionCode, versionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = this.encodedVerificationReport;
        return copy;
    }

    /** Backward-compatible overload: treats first arg as totalScriptWords when recognized count wasn't recorded. */
    Sample4QualityReport withWordCounts(int totalScriptWords, int matchedScriptWords) {
        return withWordCoverage(totalScriptWords, -1, matchedScriptWords);
    }

    /** Enriches the report with honest, separately tracked script-word and ASR-word denominators. */
    Sample4QualityReport withWordCoverage(int totalScriptWords, int recognizedWords, int matchedScriptWords) {
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount, avgRevealSyncErrorMs, maxRevealSyncErrorMs,
            p95RevealSyncErrorMs, eventsExceeding150Ms, totalEvaluatedRevealEvents, exactSemanticRevealEvents,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            timingBasis, Math.max(0, totalScriptWords), recognizedWords >= 0 ? recognizedWords : -1, Math.max(0, matchedScriptWords),
            packageVersionCode, packageVersionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = this.encodedVerificationReport;
        return copy;
    }

    /** Updates reveal timestamps, sync errors, visibility durations, transitions, and final hold from actual getBitmap(timeUs) callbacks. */
    Sample4QualityReport withRenderedFrameTraces(Map<Integer, Sample4ArtworkOverlay.SceneTrace> traces) {
        if (traces == null || traces.isEmpty()) return this;
        List<SceneCheck> updated = new ArrayList<>(scenes.size());
        long observedHold = finalHoldMs;
        boolean anyVerified = false;
        int passedCount = 0;
        for (SceneCheck sc : scenes) {
            Sample4ArtworkOverlay.SceneTrace tr = traces.get(sc.sceneNumber);
            if (tr == null || tr.framesRendered <= 0) {
                if (sc.passed) passedCount++;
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

            long trStart = tr.transitionStartMs >= 0L ? tr.transitionStartMs : sc.transitionStartMs;
            long trEnd = tr.transitionEndMs >= 0L ? tr.transitionEndMs : sc.transitionEndMs;
            List<RevealEvent> evList = new ArrayList<>(sc.revealEvents.size());
            long scErrSum = 0L, scErrCnt = 0L;
            boolean scPassed = sc.passed;
            List<String> scWarnings = new ArrayList<>(sc.warnings);
            // The lead-in is decorative, not an earlier semantic word cue.
            long actualBlankIntro = sc.blankIntroMs;
            if (tr.introArtworkFirstVisibleMs >= 0L) {
                actualBlankIntro = Math.min(actualBlankIntro,
                    Math.max(0L, tr.introArtworkFirstVisibleMs - sc.sceneStartMs));
                scWarnings.add("INTRO_ARTWORK_PREVIEW_AT_MS:" + tr.introArtworkFirstVisibleMs);
            }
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
                if (beatVerified && ev.isVoskBacked()) {
                    long iErr = actIcon >= 0L ? Math.abs(actIcon - ev.phraseStartMs) : -1L;
                    long tErr = actText >= 0L ? Math.abs(actText - ev.phraseStartMs) : -1L;
                    err = Math.max(Math.max(0L, iErr), Math.max(0L, tErr));
                    scErrSum += err;
                    scErrCnt++;
                    if (err > MAX_SYNC_TOLERANCE_MS) {
                        scWarnings.add("SYNC_ERROR_EXCEEDS_150MS:" + ev.illustrationId + "=" + err + "ms");
                        scPassed = false;
                    }
                }
                evList.add(new RevealEvent(ev.illustrationId, ev.spokenPhrase, ev.phraseStartMs, ev.phraseEndMs,
                    ev.plannedIconRevealMs, ev.plannedTextRevealMs, actIcon, actText,
                    err, ev.confidence, ev.alignmentSource, visMs, trStart, trEnd, beatVerified));
            }
            long scHold = (sc.isFinalSceneHeld && tr.settledFrameStartMs >= 0L && tr.lastRenderedMs >= tr.settledFrameStartMs)
                ? (tr.lastRenderedMs - tr.settledFrameStartMs) : sc.observedFinalHoldMs;
            if (sc.isFinalSceneHeld && scHold > 0L) observedHold = scHold;
            long scAvgErr = scErrCnt > 0L ? Math.round(scErrSum / (double) scErrCnt) : sc.revealSyncErrorMs;
            if (scPassed) passedCount++;
            updated.add(new SceneCheck(
                sc.sceneNumber, sc.alignmentMode, sc.alignmentConfidence, sc.semanticConfidence,
                sc.embeddedTextAction, sc.labelCount, sc.maxWordsUsed, scPassed, sc.originalsPreserved,
                scWarnings, sc.selectedLabels, sc.sceneStartMs, sc.sceneEndMs, sc.speechStartMs, sc.speechEndMs,
                sc.spokenPhraseStartMs, sc.spokenPhraseEndMs, trStart, trEnd, sc.transitionDirection,
                icons, texts, sc.exactWordAligned, actualBlankIntro,
                sc.exactWordsInScene, sc.estimatedWordsInScene, scAvgErr, sc.isFinalSceneHeld,
                evList, true, scHold
            ));
        }
        long[] stats = computeErrorStats(updated);
        Sample4QualityReport copy = new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedCount, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, updated, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, cacheValidationReason, avgAlignmentConfidence, exactWordRatio,
            exactWordCount, estimatedWordCount,
            stats[4] > 0L && stats[5] > 0L ? stats[0] : avgRevealSyncErrorMs,
            stats[4] > 0L && stats[5] > 0L ? stats[1] : maxRevealSyncErrorMs,
            stats[2], (int) stats[3], (int) stats[4], (int) stats[5],
            observedHold, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples, encoderPaddingSamples,
            thermalStatus, renderSpeedFps, estimatedRemainingSec,
            anyVerified ? TIMING_BASIS_RENDERED : timingBasis, totalScriptWords, recognizedWordCount, matchedWordCount,
            packageVersionCode, packageVersionName
        );
        copy.preflightReport = this.preflightReport;
        copy.encodedVerificationReport = this.encodedVerificationReport;
        return copy;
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

    /** Full V1020 evaluator using the exact same authoritative semantic cues consumed by the renderer. */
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
        int previewScriptWords = 0, previewMatchedWords = 0;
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
            previewScriptWords += HindiScriptForcedAligner.tokenizeOriginal(script).size();
            if (sceneOrderedWords != null) {
                for (Sample4WordAlignmentStore.AlignedWordEntry e : sceneOrderedWords) {
                    if (e != null && e.exactWord) previewMatchedWords++;
                }
            }

            Sample4MotionPlan.Page page = Sample4MotionPlan.create(
                scene, script, sceneWordTimestamps, sceneOrderedWords, isFinal);
            long authSpeechEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
            long scroll = Sample4PagePlan.scrollStart(scene, isFinal, authSpeechEnd);

            boolean ok = true;
            if (scene.end <= scene.start || scene.start < prevEnd) {
                warnings.add("VOICE_TIMING_INCONSISTENT");
                ok = false;
            }
            prevEnd = scene.end;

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
                long startAt = beat.usesVoskTiming() ? beat.labelAt
                    : ((sceneSource != null && bIdx < sceneSource.labelAt.length) ? sceneSource.labelAt[bIdx] : beat.labelAt);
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
                        Math.max(0L, scroll - plannedIconMs), scroll, scene.end, false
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
                Sample4WordSyncPlan wp = Sample4WordSyncPlan.buildForPhraseWithAnchor(
                    sel.words, scene, startAt, beat.phraseEnd, scroll, script, beat.offset,
                    beat.highlighted(), sel.verbatimSpoken, sceneWordTimestamps, sceneOrderedWords,
                    beat.orderedStartIdx, beat.orderedEndIdx
                );
                sceneExactWords += wp.exactWordCount;
                sceneEstWords += wp.estimatedWordCount;
                long cueStart = beat.usesVoskTiming() ? beat.semanticCueMs
                    : (wp.usesVoskTimestamps() ? wp.spokenStartMs : beat.spokenStartMs);
                long cueEnd = wp.usesVoskTimestamps() ? Math.max(beat.spokenEndMs, wp.spokenEndMs) : beat.spokenEndMs;
                double beatConf = wp.usesVoskTimestamps() ? wp.avgConfidence : beat.matchConfidence;
                long beatErr = beat.usesVoskTiming() ? Math.abs(plannedIconMs - cueStart) : beat.syncErrorMs;
                if (beat.usesVoskTiming() || wp.usesVoskTimestamps()) {
                    sceneSpokenStart = Math.min(sceneSpokenStart, cueStart);
                    sceneSpokenEnd = Math.max(sceneSpokenEnd, cueEnd);
                    sceneErrSum += beatErr;
                    sceneErrCount++;
                }
                String evSrc = beat.usesVoskTiming() ? beat.alignmentSource
                    : (wp.usesVoskTimestamps() ? wp.alignmentMode : beat.alignmentSource);
                sceneRevealEvents.add(new RevealEvent(
                    "S" + scene.number + "_G" + (bIdx + 1), beat.label,
                    cueStart, cueEnd,
                    plannedIconMs, startAt, -1L, -1L, beatErr, beatConf, evSrc,
                    Math.max(0L, scroll - plannedIconMs), scroll, scene.end, false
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
                if (!isFinal && scroll < scene.end && wp.settledMs > scroll) {
                    warnings.add("PREMATURE_SCENE_TRANSITION");
                    ok = false;
                }
            }

            if (sceneExactWords == 0 && sceneEstWords == 0 && !page.beats.isEmpty()) {
                for (Sample4MotionPlan.Beat beat : page.beats) {
                    if (beat.usesVoskTiming()) {
                        sceneExactWords++;
                        sceneSpokenStart = Math.min(sceneSpokenStart, beat.spokenStartMs);
                        sceneSpokenEnd = Math.max(sceneSpokenEnd, beat.spokenEndMs);
                        sceneErrSum += beat.syncErrorMs;
                        sceneErrCount++;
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
                prevLabels.add(l.replaceAll("[?!.,;।…—–\\s]+", " ").trim().toLowerCase(Locale.ROOT));
            }

            if (ok) passed++;
            if (!warnings.isEmpty()) warned++;
            Sample4StyleProfile.TransitionType tType = isFinal
                ? Sample4StyleProfile.TransitionType.NONE
                : (scroll >= scene.end ? Sample4StyleProfile.TransitionType.NONE
                    : Sample4StyleProfile.transitionForSceneIndex(i, n));
            String trDir = isFinal ? "FINAL_HOLD" : (scroll >= scene.end ? "CLEAN_CUT" : tType.name());
            long firstVisible = Sample4PagePlan.firstReveal(scene);
            long blankIntroMs = Math.max(0L, firstVisible - scene.start);
            long spStart = sceneSpokenStart < Long.MAX_VALUE ? sceneSpokenStart : scene.speechStart();
            long spEnd = sceneSpokenEnd > 0L ? sceneSpokenEnd : scene.speechEnd();
            long avgSceneErr = sceneErrCount > 0L ? Math.round(sceneErrSum / (double) sceneErrCount) : 0L;
            checks.add(new SceneCheck(
                scene.number, sceneAlign, sceneAlignConf, sceneSemConf, embAction,
                labels.size(), maxWords, ok, true, warnings, labels,
                scene.start, scene.end, scene.speechStart(), Math.max(scene.speechEnd(), authSpeechEnd),
                spStart, spEnd,
                scroll, scene.end, trDir,
                iconRevealTs, textRevealTs, exactAligned, blankIntroMs,
                sceneExactWords, sceneEstWords, avgSceneErr, isFinal,
                sceneRevealEvents, false, 0L
            ));
        }

        String effectiveGlobalAlign;
        if (totalExactWords > 0 && totalEstWords == 0) {
            effectiveGlobalAlign = Sample4WordSyncPlan.MODE_VOSK_EXACT;
        } else if (totalExactWords > 0) {
            effectiveGlobalAlign = Sample4WordSyncPlan.MODE_HYBRID;
        } else {
            effectiveGlobalAlign = globalAlign;
        }
        double computedExactRatio = previewScriptWords > 0
            ? previewMatchedWords / (double) previewScriptWords : 0.0;
        long[] stats = computeErrorStats(checks);

        return new Sample4QualityReport(
            Sample4PagePlan.MODE,
            Sample4Typography.SPEC_ID,
            Sample4Typography.checkpointFingerprint(),
            effectiveGlobalAlign,
            n, passed, warned, suppressedDup, marginCleaned, checks,
            0L, 0L, -1L, 0L, -1L, -1L, shortScenes,
            "", totalExactWords > 0, totalExactWords > 0 ? "CONSUMED" : "NONE",
            0.0, computedExactRatio,
            totalExactWords, totalEstWords,
            stats[0], stats[1], stats[2], (int) stats[3], (int) stats[4], (int) stats[5],
            0L, -1L, 0, 0, 0, "UNKNOWN", 0.0, 0L,
            TIMING_BASIS_PLANNED, previewScriptWords, -1, previewMatchedWords,
            JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME
        );
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            int labelTotal = exactWordCount + estimatedWordCount;
            double labelExactPct = labelTotal > 0 ? round1((exactWordCount * 100.0) / labelTotal) : 0.0;
            int scriptDenom = totalScriptWords > 0 ? totalScriptWords : labelTotal;
            int matchedScript = totalScriptWords > 0 ? Math.min(totalScriptWords, matchedWordCount) : matchedWordCount;
            int unmatchedScript = Math.max(0, scriptDenom - matchedScript);
            int unmatchedRecognized = recognizedWordCount >= 0 ? Math.max(0, recognizedWordCount - matchedScript) : -1;
            double scriptExactCovPct = scriptDenom > 0 ? round1((matchedScript * 100.0) / scriptDenom) : 0.0;
            double semEventCovPct = totalEvaluatedRevealEvents > 0
                ? round1((exactSemanticRevealEvents * 100.0) / totalEvaluatedRevealEvents) : 0.0;
            double confPct = round1(avgAlignmentConfidence * 100.0);

            o.put("engineVersion", JarvisVersionInfo.ENGINE_VERSION);
            o.put("engineVersionCode", JarvisVersionInfo.ENGINE_CODE);
            o.put("apkVersion", packageVersionName);
            o.put("apkVersionCode", packageVersionCode);
            o.put("packageVersionName", packageVersionName);
            o.put("packageVersionCode", packageVersionCode);
            o.put("rendererVersion", renderMode);
            o.put("renderMode", renderMode);
            o.put("typographySpecId", typographySpecId);
            o.put("checkpointFingerprint", checkpointFingerprint);
            o.put("primaryAlignmentMode", primaryAlignmentMode);
            o.put("alignmentDescription", Sample4WordSyncPlan.describeMode(primaryAlignmentMode));
            o.put("timingBasis", timingBasis);
            o.put("verificationNote", TIMING_BASIS_ENCODED_PIXEL.equals(timingBasis)
                ? VERIFICATION_NOTE_ENCODED_PIXEL
                : (TIMING_BASIS_RENDERED.equals(timingBasis) ? VERIFICATION_NOTE_CALLBACK : VERIFICATION_NOTE_PLANNED));
            o.put("totalScenes", totalScenes);
            o.put("passedScenes", passedScenes);
            o.put("scenesWithWarnings", scenesWithWarnings);
            o.put("shortSceneCount", shortSceneCount);
            o.put("suppressedDuplicateEmbeddedScenes", suppressedDuplicateScenes);
            o.put("marginCleanedEmbeddedScenes", marginCleanedScenes);
            o.put("originalsPreserved", true);
            o.put("exactWordSyncClaimed", Sample4WordSyncPlan.isExactMode(primaryAlignmentMode));
            o.put("usesVoskTimestamps", exactWordCount > 0 || exactSemanticRevealEvents > 0);

            // Separate honest word denominators (NEVER fabricate 100% script coverage!).
            o.put("totalScriptWords", scriptDenom);
            o.put("totalRecognizedWords", recognizedWordCount);
            o.put("recognizedWordCount", recognizedWordCount);
            o.put("matchedScriptWords", matchedScript);
            o.put("matchedWordCount", matchedScript);
            o.put("unmatchedScriptWords", unmatchedScript);
            o.put("unmatchedRecognizedWords", unmatchedRecognized);
            o.put("estimatedScriptWordTimings", unmatchedScript);
            o.put("exactWordCount", exactWordCount);
            o.put("estimatedWordCount", estimatedWordCount);
            o.put("exactWordPercent", labelExactPct);
            o.put("exactCoveragePercent", scriptExactCovPct);
            o.put("exactScriptWordCoveragePercent", scriptExactCovPct);
            o.put("exactSemanticEventCoveragePercent", semEventCovPct);
            o.put("estimatedWordPercent", labelTotal > 0 ? round1((estimatedWordCount * 100.0) / labelTotal) : 0.0);
            o.put("alignmentConfidencePercent", confPct);

            // Aggregate reveal sync metrics + strict PASS/FAIL counts.
            o.put("preferredSyncToleranceMs", PREFERRED_SYNC_TOLERANCE_MS);
            o.put("maxSyncToleranceMs", MAX_SYNC_TOLERANCE_MS);
            o.put("avgRevealSyncErrorMs", avgRevealSyncErrorMs);
            o.put("maxRevealSyncErrorMs", maxRevealSyncErrorMs);
            o.put("p95RevealSyncErrorMs", p95RevealSyncErrorMs);
            o.put("eventsExceeding150Ms", eventsExceeding150Ms);
            o.put("totalEvaluatedRevealEvents", totalEvaluatedRevealEvents);
            o.put("exactSemanticRevealEvents", exactSemanticRevealEvents);
            o.put("allRevealsWithin150Ms", exactSemanticRevealEvents > 0 && eventsExceeding150Ms == 0);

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
            if (preflightReport != null) {
                o.put("preflight", preflightReport.toJson());
            }
            if (encodedVerificationReport != null) {
                o.put("encodedVerification", encodedVerificationReport.toJson());
            }
            o.put("copyableReport", toPlainTextReport());
        } catch (JSONException ignored) {}
        return o;
    }

    /** Generates a detailed, honest, copyable plain-text verification report for the Live Dashboard. */
    String toPlainTextReport() {
        int scriptDenom = totalScriptWords > 0 ? totalScriptWords : (exactWordCount + estimatedWordCount);
        int matchedScript = totalScriptWords > 0 ? Math.min(totalScriptWords, matchedWordCount) : matchedWordCount;
        int unmatchedScript = Math.max(0, scriptDenom - matchedScript);
        double scriptCovPct = scriptDenom > 0 ? round1((matchedScript * 100.0) / scriptDenom) : 0.0;
        double semCovPct = totalEvaluatedRevealEvents > 0
            ? round1((exactSemanticRevealEvents * 100.0) / totalEvaluatedRevealEvents) : 0.0;
        String recStr = recognizedWordCount >= 0 ? String.valueOf(recognizedWordCount) : "NOT_RECORDED";
        String unmRecStr = recognizedWordCount >= 0 ? String.valueOf(Math.max(0, recognizedWordCount - matchedScript)) : "NOT_RECORDED";

        StringBuilder sb = new StringBuilder();
        sb.append("JARVIS Quality Verification Report (")
            .append(JarvisVersionInfo.ENGINE_VERSION)
            .append(" | Package ").append(packageVersionName)
            .append(" / versionCode=").append(packageVersionCode).append(")\n");
        sb.append("Renderer: ").append(renderMode).append(" | Typography: ").append(typographySpecId).append('\n');
        sb.append("Alignment Engine: ").append(primaryAlignmentMode).append(" | Model: ")
            .append(alignmentModel.isEmpty() ? "None" : alignmentModel).append('\n');
        sb.append("Cache Validity: ").append(cacheValidationReason).append(" | Timing Basis: ").append(timingBasis).append('\n');
        sb.append("Verification Note: ").append(TIMING_BASIS_ENCODED_PIXEL.equals(timingBasis)
            ? VERIFICATION_NOTE_ENCODED_PIXEL
            : (TIMING_BASIS_RENDERED.equals(timingBasis) ? VERIFICATION_NOTE_CALLBACK : VERIFICATION_NOTE_PLANNED)).append('\n');
        if (preflightReport != null) {
            sb.append(preflightReport.toPlainTextSummary()).append('\n');
        }
        if (encodedVerificationReport != null) {
            sb.append(encodedVerificationReport.toPlainTextSummary()).append('\n');
        }
        sb.append("Script Words: total=").append(scriptDenom)
            .append(", recognized=").append(recStr)
            .append(", matched=").append(matchedScript)
            .append(", unmatchedScript=").append(unmatchedScript)
            .append(", unmatchedRecognized=").append(unmRecStr)
            .append(", estimatedScriptTimings=").append(unmatchedScript).append('\n');
        sb.append("Coverage: exactScriptWord=").append(scriptCovPct).append("%")
            .append(" | exactSemanticEvent=").append(semCovPct).append("% (")
            .append(exactSemanticRevealEvents).append('/').append(totalEvaluatedRevealEvents).append(")")
            .append(" | confidence=").append(round1(avgAlignmentConfidence * 100.0)).append("%\n");
        sb.append("Display Label Words: exact=").append(exactWordCount).append(", estimated=").append(estimatedWordCount).append('\n');
        sb.append("Sync Error: avg=").append(avgRevealSyncErrorMs).append("ms")
            .append(", p95=").append(p95RevealSyncErrorMs).append("ms")
            .append(", max=").append(maxRevealSyncErrorMs).append("ms")
            .append(", >150ms=").append(eventsExceeding150Ms)
            .append(" (target 0–100ms preferred, <=150ms max)\n");
        sb.append("A/V Drift: ").append(measuredAvDriftMs >= 0L ? (measuredAvDriftMs + "ms") : "—")
            .append(" (A=").append(audioDurationMs).append("ms, V=").append(videoDurationMs).append("ms")
            .append(", Final Hold=").append(finalHoldMs).append("ms)\n");
        sb.append("Performance: Peak Mem=").append(peakHeapMb).append(" MB | Render=")
            .append(renderDurationMs > 0L ? String.format(Locale.ROOT, "%.1fs", renderDurationMs / 1000.0) : "—")
            .append(" | Speed=").append(renderSpeedFps).append(" fps | Thermal=").append(thermalStatus)
            .append(" | Free=").append(freeStorageMb).append(" MB\n");
        sb.append("Scenes (").append(passedScenes).append('/').append(totalScenes).append(" passed):\n");
        for (SceneCheck sc : scenes) {
            sb.append("  S").append(sc.sceneNumber)
                .append(" [").append(sc.alignmentMode)
                .append(" | ").append(sc.verifiedFromRenderedFrames ? "CALLBACK_VERIFIED" : "PLANNED")
                .append(" | err=").append(sc.revealSyncErrorMs).append("ms")
                .append(" | Transition=").append(sc.isFinalSceneHeld ? ("FINAL_HOLD(" + sc.observedFinalHoldMs + "ms)")
                    : ("CLEAN_CUT".equals(sc.transitionDirection) ? "CLEAN_CUT"
                        : (sc.transitionStartMs + "–" + sc.transitionEndMs + "ms " + sc.transitionDirection)))
                .append("]\n");
            for (RevealEvent ev : sc.revealEvents) {
                long showIcon = ev.actualIconRevealMs >= 0L ? ev.actualIconRevealMs : ev.plannedIconRevealMs;
                long showText = ev.actualTextRevealMs >= 0L ? ev.actualTextRevealMs : ev.plannedTextRevealMs;
                sb.append("    • ").append(ev.illustrationId)
                    .append(" [").append(ev.syncStatus).append("]")
                    .append(" \"").append(ev.spokenPhrase).append("\"")
                    .append(" cue=").append(ev.phraseStartMs).append("ms")
                    .append(" (phrase=").append(ev.phraseStartMs).append("–").append(ev.phraseEndMs).append("ms)")
                    .append(" planIcon=").append(ev.plannedIconRevealMs).append("ms")
                    .append(" icon=").append(showIcon).append("ms")
                    .append(" text=").append(showText >= 0L ? (showText + "ms") : "—")
                    .append(" iconErr=").append(ev.iconSyncErrorMs >= 0L ? (ev.iconSyncErrorMs + "ms " + ev.iconDirection) : "—")
                    .append(" textErr=").append(ev.textSyncErrorMs >= 0L ? (ev.textSyncErrorMs + "ms " + ev.textDirection) : "—")
                    .append(" conf=").append(Math.round(ev.confidence * 100)).append("%")
                    .append(" vis=").append(ev.visibilityDurationMs).append("ms")
                    .append(" src=").append(ev.alignmentSource).append('\n');
            }
        }
        return sb.toString().trim();
    }

    /** Returns a compact summary suitable for dashboard display. */
    String compactSummary() {
        int scriptDenom = totalScriptWords > 0 ? totalScriptWords : (exactWordCount + estimatedWordCount);
        int matchedScript = totalScriptWords > 0 ? Math.min(totalScriptWords, matchedWordCount) : matchedWordCount;
        double scriptCovPct = scriptDenom > 0 ? round1((matchedScript * 100.0) / scriptDenom) : 0.0;
        return passedScenes + "/" + totalScenes + " scenes passed · "
            + primaryAlignmentMode
            + " · " + timingBasis
            + " · script=" + matchedScript + "/" + scriptDenom + " (" + scriptCovPct + "%)"
            + (eventsExceeding150Ms > 0 ? (" · " + eventsExceeding150Ms + " reveals >150ms") : "")
            + (suppressedDuplicateScenes > 0 ? (" · " + suppressedDuplicateScenes + " embedded-text preserved") : "");
    }
}

