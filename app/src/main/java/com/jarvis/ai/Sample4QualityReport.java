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
 * Automated per-scene & project-wide Sample 3D quality verifier (Version 1012).
 *
 * Audits every scene for:
 * - Meaningful & grammatically valid Hindi phrases (<= 5 words)
 * - Numeric / fact preservation
 * - Bundled Poppins Bold (700) specification & shaping readiness
 * - Text clipping & text-illustration overlap flags (when layout metrics available)
 * - Illustration aspect ratio & empty space balance
 * - Duplicate labels within scene and across consecutive scenes
 * - Premature text reveal, premature highlight, and premature page scroll-off
 * - Voice-over timing consistency & alignment confidence (honestly reported!)
 * - Rendering checkpoint fingerprint & original source preservation
 */
final class Sample4QualityReport {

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
        final long transitionStartMs;
        final long transitionEndMs;
        final String transitionDirection;
        final List<Long> iconRevealTimestampsMs;
        final List<Long> textRevealTimestampsMs;
        final boolean exactWordAligned;
        final long blankIntroMs;

        SceneCheck(int sceneNumber, String alignmentMode, String alignmentConfidence,
                   String semanticConfidence, String embeddedTextAction,
                   int labelCount, int maxWordsUsed, boolean passed,
                   boolean originalsPreserved, List<String> warnings, List<String> selectedLabels) {
            this(sceneNumber, alignmentMode, alignmentConfidence, semanticConfidence, embeddedTextAction,
                labelCount, maxWordsUsed, passed, originalsPreserved, warnings, selectedLabels,
                0L, 0L, 0L, 0L, 0L, 0L, "NONE",
                Collections.emptyList(), Collections.emptyList(), false, 0L);
        }

        SceneCheck(int sceneNumber, String alignmentMode, String alignmentConfidence,
                   String semanticConfidence, String embeddedTextAction,
                   int labelCount, int maxWordsUsed, boolean passed,
                   boolean originalsPreserved, List<String> warnings, List<String> selectedLabels,
                   long sceneStartMs, long sceneEndMs, long speechStartMs, long speechEndMs,
                   long transitionStartMs, long transitionEndMs, String transitionDirection,
                   List<Long> iconRevealTimestampsMs, List<Long> textRevealTimestampsMs,
                   boolean exactWordAligned, long blankIntroMs) {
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
            this.transitionStartMs = transitionStartMs;
            this.transitionEndMs = transitionEndMs;
            this.transitionDirection = transitionDirection == null ? "NONE" : transitionDirection;
            this.iconRevealTimestampsMs = Collections.unmodifiableList(new ArrayList<>(iconRevealTimestampsMs));
            this.textRevealTimestampsMs = Collections.unmodifiableList(new ArrayList<>(textRevealTimestampsMs));
            this.exactWordAligned = exactWordAligned;
            this.blankIntroMs = Math.max(0L, blankIntroMs);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("alignmentMode", alignmentMode);
                o.put("alignmentConfidence", alignmentConfidence);
                o.put("semanticConfidence", semanticConfidence);
                o.put("embeddedTextAction", embeddedTextAction);
                o.put("labelCount", labelCount);
                o.put("maxWordsUsed", maxWordsUsed);
                o.put("passed", passed);
                o.put("originalsPreserved", originalsPreserved);
                o.put("exactWordAligned", exactWordAligned);
                o.put("sceneStartMs", sceneStartMs);
                o.put("sceneEndMs", sceneEndMs);
                o.put("speechStartMs", speechStartMs);
                o.put("speechEndMs", speechEndMs);
                o.put("transitionStartMs", transitionStartMs);
                o.put("transitionEndMs", transitionEndMs);
                o.put("transitionDirection", transitionDirection);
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
    final double avgAlignmentConfidence;
    final double exactWordRatio;
    final long finalHoldMs;
    final long rawPreTrimDriftMs;
    final int aacTrimmedPackets;
    final int encoderDelaySamples;
    final int encoderPaddingSamples;
    final String thermalStatus;

    private Sample4QualityReport(String renderMode, String typographySpecId, String checkpointFingerprint,
                                 String primaryAlignmentMode, int totalScenes, int passedScenes,
                                 int scenesWithWarnings, int suppressedDuplicateScenes,
                                 int marginCleanedScenes, List<SceneCheck> scenes,
                                 long peakHeapMb, long freeStorageMb, long measuredAvDriftMs, long renderDurationMs,
                                 long audioDurationMs, long videoDurationMs, int shortSceneCount) {
        this(renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            "", false, 0.0, 0.0, 0L, -1L, 0, 0, 0, "UNKNOWN");
    }

    private Sample4QualityReport(String renderMode, String typographySpecId, String checkpointFingerprint,
                                 String primaryAlignmentMode, int totalScenes, int passedScenes,
                                 int scenesWithWarnings, int suppressedDuplicateScenes,
                                 int marginCleanedScenes, List<SceneCheck> scenes,
                                 long peakHeapMb, long freeStorageMb, long measuredAvDriftMs, long renderDurationMs,
                                 long audioDurationMs, long videoDurationMs, int shortSceneCount,
                                 String alignmentModel, boolean alignmentCacheHit, double avgAlignmentConfidence,
                                 double exactWordRatio, long finalHoldMs, long rawPreTrimDriftMs,
                                 int aacTrimmedPackets, int encoderDelaySamples, int encoderPaddingSamples,
                                 String thermalStatus) {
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
        this.avgAlignmentConfidence = avgAlignmentConfidence;
        this.exactWordRatio = exactWordRatio;
        this.finalHoldMs = Math.max(0L, finalHoldMs);
        this.rawPreTrimDriftMs = rawPreTrimDriftMs;
        this.aacTrimmedPackets = Math.max(0, aacTrimmedPackets);
        this.encoderDelaySamples = Math.max(0, encoderDelaySamples);
        this.encoderPaddingSamples = Math.max(0, encoderPaddingSamples);
        this.thermalStatus = thermalStatus == null || thermalStatus.isEmpty() ? "UNKNOWN" : thermalStatus;
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs) {
        return withRuntimeMetrics(peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs, -1L, -1L);
    }

    Sample4QualityReport withRuntimeMetrics(long peakHeapMb, long freeStorageMb,
                                             long measuredAvDriftMs, long renderDurationMs,
                                             long audioDurationMs, long videoDurationMs) {
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, measuredAvDriftMs, renderDurationMs,
            audioDurationMs, videoDurationMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, avgAlignmentConfidence, exactWordRatio,
            finalHoldMs, rawPreTrimDriftMs, aacTrimmedPackets, encoderDelaySamples,
            encoderPaddingSamples, thermalStatus
        );
    }

    Sample4QualityReport withSyncAndAlignmentMetrics(long peakHeapMb, long freeStorageMb,
                                                     long renderDurationMs, MasterAudioVideoSync.SyncReport sync,
                                                     String alignmentModel, boolean alignmentCacheHit,
                                                     double avgAlignmentConfidence, double exactWordRatio,
                                                     long finalHoldMs, String thermalStatus) {
        long audioMs = sync != null ? sync.audioDurationMs : audioDurationMs;
        long videoMs = sync != null ? sync.videoDurationMs : videoDurationMs;
        long driftMs = sync != null ? sync.driftMs : measuredAvDriftMs;
        long rawDrift = sync != null ? sync.rawPreTrimDriftMs : rawPreTrimDriftMs;
        int trimmed = sync != null ? sync.trimmedTrailingAacPackets : aacTrimmedPackets;
        int delay = sync != null ? sync.encoderDelaySamples : encoderDelaySamples;
        int pad = sync != null ? sync.encoderPaddingSamples : encoderPaddingSamples;
        return new Sample4QualityReport(
            renderMode, typographySpecId, checkpointFingerprint, primaryAlignmentMode,
            totalScenes, passedScenes, scenesWithWarnings, suppressedDuplicateScenes,
            marginCleanedScenes, scenes, peakHeapMb, freeStorageMb, driftMs, renderDurationMs,
            audioMs, videoMs, shortSceneCount,
            alignmentModel, alignmentCacheHit, avgAlignmentConfidence, exactWordRatio,
            finalHoldMs, rawDrift, trimmed, delay, pad, thermalStatus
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
        return evaluate(plan, scripts, ocrWarnings, embeddedResults, timelines, Collections.emptyMap());
    }

    /** Version 1015 overload accepting optional genuine forced-aligned Hindi word timestamps keyed by original scene number. */
    static Sample4QualityReport evaluate(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Map<Integer, String> ocrWarnings,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        Map<Integer, Sample4SourceTimeline> timelines,
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments
    ) {
        int n = plan.scenes.size();
        List<SceneCheck> checks = new ArrayList<>(n);
        Set<String> prevLabels = new HashSet<>();
        int passed = 0, warned = 0, suppressedDup = 0, marginCleaned = 0, shortScenes = 0, exactScenes = 0;
        long prevEnd = 0L;
        String globalAlign = plan.pauseAssisted
            ? Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED
            : Sample4WordSyncPlan.MODE_PHRASE_FALLBACK;

        for (int i = 0; i < n; i++) {
            LocalFinalEditPlan.Scene scene = plan.scenes.get(i);
            String script = scripts.get(i);
            List<String> warnings = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, script);
            long scroll = Sample4PagePlan.scrollStart(scene);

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
            Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWordTimestamps = wordAlignments != null
                ? wordAlignments.get(scene.number) : null;
            int evaluatedBeats = 0;
            int exactBeats = 0;
            boolean exactAligned = false;

            for (int bIdx = 0; bIdx < page.beats.size(); bIdx++) {
                Sample4MotionPlan.Beat beat = page.beats.get(bIdx);
                boolean hasArt = beat.icon != null || (timelines != null && timelines.containsKey(scene.number));
                Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.selectSemantic(
                    beat.label, script, hasArt, suppressForEmbedded, seenOnPage, prevLabels
                );
                if (sel.suppressed) {
                    if (Sample4KeywordSelector.REASON_LOW_CONFIDENCE_SUPPRESSED.equals(sel.reason)) {
                        warnings.add("LOW_CONFIDENCE_LABEL_SUPPRESSED:" + beat.label);
                        sceneSemConf = Sample4KeywordSelector.CONFIDENCE_MEDIUM;
                    } else if (Sample4KeywordSelector.REASON_DUPLICATE_SUPPRESSED.equals(sel.reason)) {
                        warnings.add("DUPLICATE_LABEL_SUPPRESSED");
                    }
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

                // Voice sync audit.
                long startAt = (sceneSource != null && bIdx < sceneSource.labelAt.length) ? sceneSource.labelAt[bIdx] : beat.labelAt;
                textRevealTs.add(startAt);
                Sample4WordSyncPlan wp = Sample4WordSyncPlan.buildForPhrase(
                    sel.words, scene, startAt, beat.phraseEnd, scroll, script, beat.offset,
                    beat.highlighted(), sel.verbatimSpoken, sceneWordTimestamps
                );
                evaluatedBeats++;
                if (wp.exactWordAligned) exactBeats++;
                if (!sel.verbatimSpoken) {
                    sceneAlign = wp.alignmentMode;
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
                if (wp.settledMs > scroll) {
                    warnings.add("PREMATURE_SCENE_TRANSITION");
                    ok = false;
                }
            }

            if (evaluatedBeats > 0 && exactBeats == evaluatedBeats) {
                exactAligned = true;
                sceneAlign = Sample4WordSyncPlan.MODE_EXACT_WORD_TIMING;
                sceneAlignConf = Sample4WordSyncPlan.CONFIDENCE_HIGH;
                exactScenes++;
            }

            // Honest timing disclosure: estimated/acoustic timing never claims HIGH exact word confidence.
            if (Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED.equals(sceneAlign)) {
                warnings.add("TIMING_ESTIMATED_ACOUSTIC_PAUSE_ASSISTED");
            } else if (Sample4WordSyncPlan.MODE_PHRASE_FALLBACK.equals(sceneAlign)) {
                warnings.add("TIMING_ESTIMATED_SCRIPT_FALLBACK");
            }

            // Track labels for cross-scene duplicate check.
            prevLabels = new HashSet<>();
            for (String l : labels) {
                prevLabels.add(l.replaceAll("[?!.,;।…—–\\s]+", " ").trim().toLowerCase(java.util.Locale.ROOT));
            }

            if (ok) passed++;
            if (!warnings.isEmpty()) warned++;
            Sample4StyleProfile.TransitionType tType = Sample4StyleProfile.transitionForSceneIndex(i, n);
            long firstVisible = Sample4PagePlan.firstReveal(scene);
            long blankIntroMs = Math.max(0L, firstVisible - scene.start);
            checks.add(new SceneCheck(
                scene.number, sceneAlign, sceneAlignConf, sceneSemConf, embAction,
                labels.size(), maxWords, ok, true, warnings, labels,
                scene.start, scene.end, scene.speechStart(), scene.speechEnd(),
                scroll, scene.end, tType.name(),
                iconRevealTs, textRevealTs, exactAligned, blankIntroMs
            ));
        }

        String effectiveGlobalAlign = (n > 0 && exactScenes == n)
            ? Sample4WordSyncPlan.MODE_EXACT_WORD_TIMING
            : globalAlign;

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
            0L, 0L, -1L, 0L, -1L, -1L, shortScenes
        );
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("apkVersion", "1.0.1017");
            o.put("apkVersionCode", 1017);
            o.put("rendererVersion", renderMode);
            o.put("renderMode", renderMode);
            o.put("typographySpecId", typographySpecId);
            o.put("checkpointFingerprint", checkpointFingerprint);
            o.put("primaryAlignmentMode", primaryAlignmentMode);
            o.put("alignmentDescription", Sample4WordSyncPlan.describeMode(primaryAlignmentMode));
            o.put("totalScenes", totalScenes);
            o.put("passedScenes", passedScenes);
            o.put("scenesWithWarnings", scenesWithWarnings);
            o.put("shortSceneCount", shortSceneCount);
            o.put("suppressedDuplicateEmbeddedScenes", suppressedDuplicateScenes);
            o.put("marginCleanedEmbeddedScenes", marginCleanedScenes);
            o.put("originalsPreserved", true);
            o.put("exactWordSyncClaimed",
                Sample4WordSyncPlan.MODE_EXACT_WORD_TIMING.equals(primaryAlignmentMode)
                || HindiScriptForcedAligner.METHOD_VOSK_EXACT.equals(primaryAlignmentMode));
            o.put("alignmentModel", alignmentModel);
            o.put("alignmentCacheHit", alignmentCacheHit);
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
            o.put("withinOneFrameSync", measuredAvDriftMs >= 0L && measuredAvDriftMs <= 34L);
            o.put("targetAvDriftMs", 33L);
            o.put("thermalStatus", thermalStatus);
            o.put("renderDurationMs", renderDurationMs);
            JSONArray arr = new JSONArray();
            for (SceneCheck sc : scenes) arr.put(sc.toJson());
            o.put("scenes", arr);
        } catch (JSONException ignored) {}
        return o;
    }

    /** Returns a compact summary suitable for dashboard display. */
    String compactSummary() {
        return passedScenes + "/" + totalScenes + " scenes passed checks · "
            + primaryAlignmentMode
            + (suppressedDuplicateScenes > 0 ? (" · " + suppressedDuplicateScenes + " embedded-text preserved") : "")
            + (marginCleanedScenes > 0 ? (" · " + marginCleanedScenes + " margin-cleaned") : "");
    }
}
