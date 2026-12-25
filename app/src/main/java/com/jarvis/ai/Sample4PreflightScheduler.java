package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1021 Frame-Accurate Adaptive Preflight Scheduler.
 *
 * Eliminates sub-frame pre-scroll failures (e.g., Scene 43: first=229400, settled=230996, scroll=231000)
 * by validating and automatically resolving every scene on a single 30 FPS encoded frame-index grid
 * BEFORE expensive MediaCodec encoding starts.
 *
 * Strict conflict recovery priority:
 * 1. Preserve verified Vosk semantic reveal timestamps (never pull illustrations earlier to fit scroll).
 * 2. Adapt progressive drawing speed to finish on or before the last pre-scroll 30 FPS frame.
 * 3. Preserve at least one fully settled completed frame before scrolling.
 * 4. Delay scrolling until authoritative narration and drawing settlement complete.
 * 5. Shorten the scrolling transition when a safe >=66ms (2-frame) exit still fits.
 * 6. Use CLEAN_CUT (0ms scroll) when a safe scroll cannot fit without cutting speech/drawing.
 * 7. For ultra-short scenes, simplify to immediate complete illustration at the cue frame.
 *
 * Never disables validation, never modifies original narration, and never shifts subsequent scenes.
 */
final class Sample4PreflightScheduler {

    static final long MIN_SAFE_SCROLL_MS = 66L; // 2 frames at 30 FPS

    static final class ResolvedScene {
        final int sceneNumber;
        final Sample4MotionPlan.Page page;
        final Sample4SourceTimeline sourceTimeline;
        final long authoritativeSpeechEndMs;
        final long scrollStartMs;
        final long transitionMs;
        final boolean cleanCut;
        final boolean isFinalScene;
        final boolean autoCorrected;
        final boolean drawingAdjusted;
        final boolean scrollDelayed;
        final boolean transitionShortened;
        final boolean shortSceneSimplified;
        final List<Long> checkTimes;
        final List<String> actions;
        final List<String> unresolvedErrors;

        ResolvedScene(int sceneNumber, Sample4MotionPlan.Page page, Sample4SourceTimeline sourceTimeline,
                      long authoritativeSpeechEndMs, long scrollStartMs, long transitionMs,
                      boolean cleanCut, boolean isFinalScene, boolean autoCorrected,
                      boolean drawingAdjusted, boolean scrollDelayed, boolean transitionShortened,
                      boolean shortSceneSimplified, List<Long> checkTimes,
                      List<String> actions, List<String> unresolvedErrors) {
            this.sceneNumber = sceneNumber;
            this.page = page;
            this.sourceTimeline = sourceTimeline;
            this.authoritativeSpeechEndMs = authoritativeSpeechEndMs;
            this.scrollStartMs = scrollStartMs;
            this.transitionMs = Math.max(0L, transitionMs);
            this.cleanCut = cleanCut;
            this.isFinalScene = isFinalScene;
            this.autoCorrected = autoCorrected;
            this.drawingAdjusted = drawingAdjusted;
            this.scrollDelayed = scrollDelayed;
            this.transitionShortened = transitionShortened;
            this.shortSceneSimplified = shortSceneSimplified;
            this.checkTimes = Collections.unmodifiableList(new ArrayList<>(checkTimes));
            this.actions = Collections.unmodifiableList(new ArrayList<>(actions));
            this.unresolvedErrors = Collections.unmodifiableList(new ArrayList<>(unresolvedErrors));
        }

        boolean hasUnresolvedErrors() {
            return !unresolvedErrors.isEmpty();
        }
    }

    static final class PreflightReport {
        final int totalScenesValidated;
        final int automaticallyCorrectedScenes;
        final int adaptiveDrawingAdjustments;
        final int delayedScrolls;
        final int shortenedTransitions;
        final int cleanCutFallbackCount;
        final int shortSceneSimplifications;
        final int remainingUnresolvedErrors;
        final List<Integer> correctedSceneNumbers;
        final List<String> unresolvedDetails;
        final Map<Integer, ResolvedScene> scenesByNumber;
        final Map<Integer, Sample4MotionPlan.Page> resolvedPages;
        final Map<Integer, Sample4SourceTimeline> resolvedTimelines;
        final Map<Integer, Long> resolvedScrollStarts;

        PreflightReport(int totalScenesValidated, int automaticallyCorrectedScenes,
                        int adaptiveDrawingAdjustments, int delayedScrolls,
                        int shortenedTransitions, int cleanCutFallbackCount,
                        int shortSceneSimplifications, int remainingUnresolvedErrors,
                        List<Integer> correctedSceneNumbers, List<String> unresolvedDetails,
                        Map<Integer, ResolvedScene> scenesByNumber,
                        Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                        Map<Integer, Sample4SourceTimeline> resolvedTimelines,
                        Map<Integer, Long> resolvedScrollStarts) {
            this.totalScenesValidated = totalScenesValidated;
            this.automaticallyCorrectedScenes = automaticallyCorrectedScenes;
            this.adaptiveDrawingAdjustments = adaptiveDrawingAdjustments;
            this.delayedScrolls = delayedScrolls;
            this.shortenedTransitions = shortenedTransitions;
            this.cleanCutFallbackCount = cleanCutFallbackCount;
            this.shortSceneSimplifications = shortSceneSimplifications;
            this.remainingUnresolvedErrors = remainingUnresolvedErrors;
            this.correctedSceneNumbers = Collections.unmodifiableList(new ArrayList<>(correctedSceneNumbers));
            this.unresolvedDetails = Collections.unmodifiableList(new ArrayList<>(unresolvedDetails));
            this.scenesByNumber = Collections.unmodifiableMap(new TreeMap<>(scenesByNumber));
            this.resolvedPages = Collections.unmodifiableMap(new TreeMap<>(resolvedPages));
            this.resolvedTimelines = Collections.unmodifiableMap(new TreeMap<>(resolvedTimelines));
            this.resolvedScrollStarts = Collections.unmodifiableMap(new TreeMap<>(resolvedScrollStarts));
        }

        boolean isReadyToEncode() {
            return remainingUnresolvedErrors == 0;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("totalScenesValidated", totalScenesValidated);
                o.put("automaticallyCorrectedScenes", automaticallyCorrectedScenes);
                o.put("adaptiveDrawingAdjustments", adaptiveDrawingAdjustments);
                o.put("delayedScrolls", delayedScrolls);
                o.put("shortenedTransitions", shortenedTransitions);
                o.put("cleanCutFallbackCount", cleanCutFallbackCount);
                o.put("shortSceneSimplifications", shortSceneSimplifications);
                o.put("remainingUnresolvedErrors", remainingUnresolvedErrors);
                o.put("readyToEncode", isReadyToEncode());
                JSONArray corr = new JSONArray();
                for (Integer sn : correctedSceneNumbers) corr.put(sn);
                o.put("correctedSceneNumbers", corr);
                JSONArray err = new JSONArray();
                for (String e : unresolvedDetails) err.put(e);
                o.put("unresolvedDetails", err);
            } catch (JSONException ignored) {}
            return o;
        }

        String toPlainTextSummary() {
            return "Preflight: validated=" + totalScenesValidated
                + ", autoCorrected=" + automaticallyCorrectedScenes
                + ", adaptiveDraw=" + adaptiveDrawingAdjustments
                + ", delayedScroll=" + delayedScrolls
                + ", shortenedTrans=" + shortenedTransitions
                + ", CLEAN_CUT=" + cleanCutFallbackCount
                + ", shortSimplified=" + shortSceneSimplifications
                + ", unresolved=" + remainingUnresolvedErrors;
        }
    }

    private Sample4PreflightScheduler() {}

    /** Validates and automatically resolves all scenes in a project before MediaCodec encoding. */
    static PreflightReport validateAndResolve(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments,
        Map<Integer, Sample4SourceTimeline> sourceTimelines
    ) {
        if (plan == null || plan.scenes == null || plan.scenes.isEmpty()) {
            return new PreflightReport(0, 0, 0, 0, 0, 0, 0, 1,
                Collections.emptyList(), Collections.singletonList("EMPTY_PLAN"),
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
        }
        int n = plan.scenes.size();
        int autoCorrected = 0, drawAdj = 0, delayed = 0, shortened = 0, cleanCuts = 0, shortSimp = 0, unresolved = 0;
        List<Integer> correctedNums = new ArrayList<>();
        List<String> unresolvedList = new ArrayList<>();
        Map<Integer, ResolvedScene> resolvedMap = new TreeMap<>();
        Map<Integer, Sample4MotionPlan.Page> pagesMap = new TreeMap<>();
        Map<Integer, Sample4SourceTimeline> timelinesMap = new TreeMap<>();
        Map<Integer, Long> scrollMap = new TreeMap<>();

        long prevEnd = 0L;
        for (int i = 0; i < n; i++) {
            LocalFinalEditPlan.Scene scene = plan.scenes.get(i);
            boolean isFinal = (i == n - 1);
            String script = (scripts != null && i < scripts.size()) ? scripts.get(i) : "";
            Map<String, Sample4WordSyncPlan.AlignedSpan> sw = wordAlignments != null ? wordAlignments.get(scene.number) : null;
            List<Sample4WordAlignmentStore.AlignedWordEntry> ow = orderedWordAlignments != null ? orderedWordAlignments.get(scene.number) : null;
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(scene, script, sw, ow, isFinal);
            Sample4SourceTimeline src = sourceTimelines != null ? sourceTimelines.get(scene.number) : null;
            long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);

            ResolvedScene rs = resolveScene(scene, page, src, isFinal, authEnd, prevEnd);
            prevEnd = Math.max(prevEnd, scene.end);

            resolvedMap.put(scene.number, rs);
            pagesMap.put(scene.number, rs.page);
            if (rs.sourceTimeline != null) timelinesMap.put(scene.number, rs.sourceTimeline);
            scrollMap.put(scene.number, rs.scrollStartMs);

            if (rs.autoCorrected) {
                autoCorrected++;
                correctedNums.add(scene.number);
            }
            if (rs.drawingAdjusted) drawAdj++;
            if (rs.scrollDelayed) delayed++;
            if (rs.transitionShortened) shortened++;
            if (rs.cleanCut) cleanCuts++;
            if (rs.shortSceneSimplified) shortSimp++;
            if (rs.hasUnresolvedErrors()) {
                unresolved += rs.unresolvedErrors.size();
                for (String err : rs.unresolvedErrors) {
                    unresolvedList.add("S" + scene.number + ": " + err);
                }
            }
        }
        return new PreflightReport(n, autoCorrected, drawAdj, delayed, shortened, cleanCuts, shortSimp, unresolved,
            correctedNums, unresolvedList, resolvedMap, pagesMap, timelinesMap, scrollMap);
    }

    /** Generalized single-scene conflict detection, priority-ordered recovery, and strict re-validation. */
    static ResolvedScene resolveScene(
        LocalFinalEditPlan.Scene scene,
        Sample4MotionPlan.Page page,
        Sample4SourceTimeline source,
        boolean isFinalScene,
        long authoritativeSpeechEndMs
    ) {
        return resolveScene(scene, page, source, isFinalScene, authoritativeSpeechEndMs, -1L);
    }

    static ResolvedScene resolveScene(
        LocalFinalEditPlan.Scene scene,
        Sample4MotionPlan.Page page,
        Sample4SourceTimeline source,
        boolean isFinalScene,
        long authoritativeSpeechEndMs,
        long previousSceneEndMs
    ) {
        List<String> actions = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (scene == null || scene.end <= scene.start) {
            int sn = scene != null ? scene.number : -1;
            errors.add("INVALID_SCENE_BOUNDARIES");
            return new ResolvedScene(sn, page, source, authoritativeSpeechEndMs,
                scene != null ? scene.end : 0L, 0L, true, isFinalScene,
                false, false, false, false, false, Collections.emptyList(), actions, errors);
        }
        if (previousSceneEndMs >= 0L && scene.start < previousSceneEndMs) {
            errors.add("OVERLAPPING_SCENE_START(" + scene.start + "<" + previousSceneEndMs + ")");
        }

        long initialScroll = Sample4PagePlan.scrollStart(scene, isFinalScene, authoritativeSpeechEndMs);
        long resolvedScroll = initialScroll;
        boolean cleanCut = !isFinalScene && initialScroll >= scene.end;
        boolean autoCorrected = false;
        boolean drawingAdjusted = false;
        boolean scrollDelayed = false;
        boolean transitionShortened = false;
        boolean shortSceneSimplified = false;

        if (isFinalScene) {
            if (resolvedScroll != scene.end) {
                resolvedScroll = scene.end;
                autoCorrected = true;
                actions.add("ENFORCED_FINAL_HOLD");
            }
        }

        // First pass: check if initial schedule is already strictly frame-valid.
        boolean needsFix = false;
        try {
            Sample4PagePlan.visibleCheckTimesForScroll(scene, page, source, resolvedScroll);
            if (hasBeatTimingConflict(scene, page, source, resolvedScroll, isFinalScene, authoritativeSpeechEndMs)) {
                needsFix = true;
            }
        } catch (IllegalArgumentException conflict) {
            needsFix = true;
        }

        Sample4MotionPlan.Page resolvedPage = page;
        Sample4SourceTimeline resolvedSource = source;

        if (needsFix) {
            autoCorrected = true;
            long sceneLastFrame = Math.max(scene.start, Sample4PagePlan.frameAtOrBefore(scene.end - 1L));
            long currentPreScroll = Math.max(scene.start, Sample4PagePlan.lastPreScrollFrameMs(resolvedScroll));

            // Priority 1 & 2: Compute earliest settled frame required WITHOUT moving Vosk cues earlier.
            long latestAnchorStart = scene.start;
            if (!page.heading.isEmpty()) {
                latestAnchorStart = Math.max(latestAnchorStart, Math.min(page.headingAt, sceneLastFrame));
            }
            for (Sample4MotionPlan.Beat b : page.beats) {
                latestAnchorStart = Math.max(latestAnchorStart, Math.min(b.start, sceneLastFrame));
            }
            if (source != null) {
                for (Sample4SourceTimeline.Reveal rv : source.reveals) {
                    if (rv != null) latestAnchorStart = Math.max(latestAnchorStart, Math.min(rv.start, sceneLastFrame));
                }
                for (long lbl : source.labelAt) {
                    latestAnchorStart = Math.max(latestAnchorStart, Math.min(lbl, sceneLastFrame));
                }
            }
            long requiredSettledFrame = Math.min(sceneLastFrame, Sample4PagePlan.frameAtOrAfter(latestAnchorStart));

            // Priority 4, 5, 6: Delay scroll / shorten transition / CLEAN_CUT if speech or settled frame requires it.
            if (!isFinalScene) {
                long minScrollForSpeech = authoritativeSpeechEndMs >= 0L
                    ? Math.max(scene.start, Math.min(scene.end, authoritativeSpeechEndMs)) : scene.start;
                long minScrollForFrame = Math.min(scene.end, Math.max(scene.start + 1L, requiredSettledFrame + 1L));
                long targetMinScroll = Math.max(minScrollForSpeech, minScrollForFrame);
                if (resolvedScroll < targetMinScroll || currentPreScroll < requiredSettledFrame) {
                    long frameAlignedScroll = Math.min(scene.end, Sample4PagePlan.frameAtOrAfter(targetMinScroll));
                    long remain = scene.end - frameAlignedScroll;
                    if (remain >= MIN_SAFE_SCROLL_MS && (scene.end - scene.start) >= 650L) {
                        resolvedScroll = frameAlignedScroll;
                        scrollDelayed = true;
                        transitionShortened = true;
                        cleanCut = false;
                        actions.add("DELAYED_SCROLL_SHORTENED_TRANSITION(" + initialScroll + "->" + resolvedScroll + ")");
                    } else {
                        resolvedScroll = scene.end;
                        scrollDelayed = initialScroll < scene.end;
                        cleanCut = true;
                        actions.add("CLEAN_CUT_FALLBACK(" + initialScroll + "->" + resolvedScroll + ")");
                    }
                }
            }

            long lateFrame = Math.max(scene.start, Sample4PagePlan.lastPreScrollFrameMs(resolvedScroll));
            // Priority 2 & 7: Adapt progressive drawing durations & simplify ultra-short scenes to finish <= lateFrame.
            long fixedHeadingAt = page.headingAt;
            if (!page.heading.isEmpty() && fixedHeadingAt > lateFrame) {
                fixedHeadingAt = lateFrame;
                shortSceneSimplified = true;
                actions.add("CLAMPED_HEADING_TO_LAST_FRAME");
            }
            List<Sample4MotionPlan.Beat> fixedBeats = new ArrayList<>(page.beats.size());
            long prevBeatStart = scene.start;
            for (int i = 0; i < page.beats.size(); i++) {
                Sample4MotionPlan.Beat b = page.beats.get(i);
                long newStart = b.start;
                long newFill = b.fillEnd;
                long newLabel = b.labelAt;
                if (newStart > lateFrame) {
                    newStart = lateFrame;
                    shortSceneSimplified = true;
                }
                if (newStart < prevBeatStart) {
                    newStart = Math.min(lateFrame, prevBeatStart);
                }
                if (newFill > lateFrame) {
                    newFill = lateFrame;
                    drawingAdjusted = true;
                    if (newFill == newStart) shortSceneSimplified = true;
                }
                if (newFill < newStart) {
                    newFill = newStart;
                    drawingAdjusted = true;
                }
                if (b.usesVoskTiming()) {
                    // Keep icon and Hindi text strictly locked together at the same frame.
                    newLabel = Math.min(lateFrame, Math.max(newStart, newLabel));
                    if (newStart == b.start && Math.abs(newLabel - b.start) <= 34L) {
                        newLabel = b.start;
                    }
                } else {
                    newLabel = Math.min(lateFrame, Math.max(newStart, newLabel));
                }
                long newPhraseEnd = Math.max(newStart, Math.min(scene.end, b.phraseEnd));
                long newSyncErr = b.usesVoskTiming() ? Math.abs(newLabel - b.semanticCueMs) : b.syncErrorMs;
                fixedBeats.add(new Sample4MotionPlan.Beat(
                    b.icon, b.label, b.offset, newStart, newFill, newLabel, b.adaptive, newPhraseEnd,
                    b.alignmentSource, b.semanticCueMs, b.spokenEndMs, newSyncErr, b.matchConfidence,
                    b.orderedStartIdx, b.orderedEndIdx
                ));
                prevBeatStart = newStart;
            }
            resolvedPage = new Sample4MotionPlan.Page(page.heading, fixedHeadingAt, fixedBeats);
            if (drawingAdjusted) actions.add("ADAPTIVE_DRAWING_COMPRESSED_TO_" + lateFrame);
            if (shortSceneSimplified) actions.add("ULTRA_SHORT_IMMEDIATE_COMPLETE_REVEAL");

            if (source != null) {
                List<Sample4SourceTimeline.Reveal> fixedReveals = new ArrayList<>(source.reveals.size());
                boolean srcAdjusted = false;
                boolean srcImmediate = false;
                for (Sample4SourceTimeline.Reveal rv : source.reveals) {
                    if (rv == null) {
                        fixedReveals.add(null);
                        continue;
                    }
                    long rs = Math.max(scene.start, Math.min(rv.start, lateFrame));
                    long re = Math.max(rs, Math.min(rv.end, lateFrame));
                    if (rs != rv.start || re != rv.end) srcAdjusted = true;
                    if (re == rs) srcImmediate = true;
                    fixedReveals.add(new Sample4SourceTimeline.Reveal(rs, re, true));
                }
                long[] fixedLabels = source.labelAt.clone();
                for (int bIdx = 0; bIdx < fixedLabels.length; bIdx++) {
                    long clamped = Math.max(scene.start, Math.min(fixedLabels[bIdx], lateFrame));
                    if (bIdx < fixedBeats.size() && fixedBeats.get(bIdx).usesVoskTiming()) {
                        clamped = Math.min(lateFrame, fixedBeats.get(bIdx).labelAt);
                    }
                    if (clamped != fixedLabels[bIdx]) srcAdjusted = true;
                    fixedLabels[bIdx] = clamped;
                }
                if (srcAdjusted) {
                    resolvedSource = source.withAdjustedReveals(fixedReveals, fixedLabels);
                    drawingAdjusted = true;
                    if (srcImmediate) shortSceneSimplified = true;
                    actions.add("SOURCE_TIMELINE_CLAMPED_TO_" + lateFrame);
                }
            }
        }

        // Strict re-validation AFTER automatic recovery (NEVER bypassed!).
        List<Long> checkTimes = Collections.emptyList();
        try {
            checkTimes = Sample4PagePlan.visibleCheckTimesForScroll(scene, resolvedPage, resolvedSource, resolvedScroll);
        } catch (IllegalArgumentException stillBad) {
            errors.add("UNRESOLVED_SETTLED_FRAME: " + stillBad.getMessage());
        }
        long prevCheck = scene.start;
        for (Sample4MotionPlan.Beat b : resolvedPage.beats) {
            if (b.start < scene.start || b.start >= scene.end) {
                errors.add("BEAT_START_OUT_OF_BOUNDS(" + b.start + ")");
            }
            if (b.fillEnd < b.start) {
                errors.add("NEGATIVE_DRAW_DURATION(" + b.fillEnd + "<" + b.start + ")");
            }
            if (b.start < prevCheck) {
                errors.add("NON_MONOTONIC_BEAT_ORDER(" + b.start + "<" + prevCheck + ")");
            }
            prevCheck = b.start;
        }
        if (resolvedSource != null) {
            for (Sample4SourceTimeline.Reveal rv : resolvedSource.reveals) {
                if (rv != null && (rv.start < scene.start || rv.end < rv.start || rv.end >= resolvedScroll)) {
                    errors.add("SOURCE_REVEAL_OUT_OF_BOUNDS(" + rv.start + ".." + rv.end + ", scroll=" + resolvedScroll + ")");
                }
            }
        }
        if (isFinalScene && resolvedScroll != scene.end) {
            errors.add("INVALID_FINAL_HOLD(scroll=" + resolvedScroll + ", end=" + scene.end + ")");
        }
        long finalTrans = Math.max(0L, scene.end - resolvedScroll);
        boolean finalCleanCut = !isFinalScene && finalTrans == 0L;
        return new ResolvedScene(
            scene.number, resolvedPage, resolvedSource, authoritativeSpeechEndMs,
            resolvedScroll, finalTrans, finalCleanCut, isFinalScene,
            autoCorrected, drawingAdjusted, scrollDelayed, transitionShortened, shortSceneSimplified,
            checkTimes, actions, errors
        );
    }

    private static boolean hasBeatTimingConflict(
        LocalFinalEditPlan.Scene scene,
        Sample4MotionPlan.Page page,
        Sample4SourceTimeline source,
        long scrollMs,
        boolean isFinalScene,
        long authEnd
    ) {
        long late = Math.max(scene.start, Sample4PagePlan.lastPreScrollFrameMs(scrollMs));
        if (!isFinalScene && authEnd > scrollMs && scrollMs < scene.end) return true;
        long prev = scene.start;
        for (Sample4MotionPlan.Beat b : page.beats) {
            if (b.start < prev || b.start > late || b.fillEnd < b.start || b.fillEnd > late || b.labelAt > late) {
                return true;
            }
            prev = b.start;
        }
        if (source != null) {
            for (Sample4SourceTimeline.Reveal rv : source.reveals) {
                if (rv != null && (rv.start > late || rv.end < rv.start || rv.end > late)) return true;
            }
            for (long lbl : source.labelAt) {
                if (lbl > late) return true;
            }
        }
        return false;
    }
}
