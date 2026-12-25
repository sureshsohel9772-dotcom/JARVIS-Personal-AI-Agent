package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1022 Pure-Java Frame-Accurate Encoded Visual Verifier & Timestamp Mapper.
 *
 * Replaces single-frame, strided MediaMetadataRetriever darkFraction() checks with:
 * - Content-aware navy/cyan/foreground/white-background pixel analysis.
 * - Multi-frame scene sampling strictly inside [firstSettled, lastPreScrollFrame].
 * - Exact global-to-local render-part timestamp mapping.
 * - Strict decoded presentation timestamp (PTS) validation.
 * - Honest distinction between genuine empty frames and early-edge transient sweeps.
 */
final class Sample4EncodedVisualVerifier {

    static final String STATUS_PASS = "PASS";
    static final String STATUS_PASS_EDGE_TRANSIENT = "PASS_EDGE_TRANSIENT";
    static final String STATUS_FAIL_EMPTY = "FAIL_EMPTY_INFOGRAPHIC";
    static final String STATUS_FAIL_MISSING_REVEAL = "FAIL_MISSING_REVEAL";
    static final String STATUS_FAIL_CORRUPT_BG = "FAIL_CORRUPT_BACKGROUND";
    static final String STATUS_FAIL_PTS_MISMATCH = "FAIL_PTS_MISMATCH";

    static final long MAX_PTS_TOLERANCE_MS = 50L; // 1.5 frames at 30 FPS

    // Content-aware thresholds supporting sparse white-background editorial line-art.
    static final double MIN_FOREGROUND_FRACTION = 0.0012;
    static final double MIN_SPARSE_FOREGROUND_FRACTION = 0.00022;
    static final int MIN_SPARSE_FOREGROUND_PIXELS = 24;
    static final double MIN_NAVY_OUTLINE_FRACTION = 0.00035;
    static final double MIN_CYAN_FILL_FRACTION = 0.00015;
    static final double MIN_WHITE_BG_FRACTION = 0.25;
    static final double MAX_BLANK_FOREGROUND_FRACTION = 0.0002;
    static final int MAX_BLANK_FOREGROUND_PIXELS = 12;

    /** Maps a global timeline timestamp (ms) to its owning render part and part-local PTS. */
    static final class PartFrameRef {
        final int partNumber;
        final int partIndex;
        final long globalMs;
        final long partStartMs;
        final long partEndMs;
        final long localMs;
        final long localPtsUs;

        PartFrameRef(int partNumber, int partIndex, long globalMs, long partStartMs, long partEndMs) {
            this.partNumber = partNumber;
            this.partIndex = partIndex;
            this.globalMs = globalMs;
            this.partStartMs = partStartMs;
            this.partEndMs = partEndMs;
            this.localMs = Math.max(0L, Math.min(partEndMs - partStartMs, globalMs - partStartMs));
            this.localPtsUs = this.localMs * 1000L;
        }
    }

    /** Content-aware pixel statistics from an analyzed decoded video frame. */
    static final class PixelMetrics {
        final int sampledPixels;
        final int foregroundPixels;
        final double foregroundFraction;
        final double navyOutlineFraction;
        final double cyanFillFraction;
        final double whiteBgFraction;

        PixelMetrics(int sampledPixels, int foregroundPixels, double foregroundFraction,
                     double navyOutlineFraction, double cyanFillFraction, double whiteBgFraction) {
            this.sampledPixels = sampledPixels;
            this.foregroundPixels = foregroundPixels;
            this.foregroundFraction = foregroundFraction;
            this.navyOutlineFraction = navyOutlineFraction;
            this.cyanFillFraction = cyanFillFraction;
            this.whiteBgFraction = whiteBgFraction;
        }

        boolean isGenuinelyBlank() {
            return foregroundFraction < MAX_BLANK_FOREGROUND_FRACTION
                && foregroundPixels < MAX_BLANK_FOREGROUND_PIXELS;
        }

        boolean hasValidWhiteBackground() {
            return whiteBgFraction >= MIN_WHITE_BG_FRACTION;
        }

        boolean hasVisibleContent() {
            if (!hasValidWhiteBackground()) return false;
            if (foregroundFraction >= MIN_FOREGROUND_FRACTION) return true;
            if (navyOutlineFraction >= MIN_NAVY_OUTLINE_FRACTION
                && cyanFillFraction >= MIN_CYAN_FILL_FRACTION) return true;
            // Support very sparse editorial line-art scenes without lowering the bar to blank noise.
            return foregroundFraction >= MIN_SPARSE_FOREGROUND_FRACTION
                && foregroundPixels >= MIN_SPARSE_FOREGROUND_PIXELS;
        }

        String summary() {
            return String.format(java.util.Locale.ROOT,
                "fg=%.4f(%dpx) navy=%.4f cyan=%.4f white=%.2f",
                foregroundFraction, foregroundPixels, navyOutlineFraction, cyanFillFraction, whiteBgFraction);
        }
    }

    /** Result of inspecting a single decoded MP4 frame at a verified PTS. */
    static final class FrameSampleResult {
        final long requestedGlobalMs;
        final long actualGlobalPtsMs;
        final boolean ptsVerified;
        final boolean ptsAcceptable;
        final PixelMetrics metrics;

        FrameSampleResult(long requestedGlobalMs, long actualGlobalPtsMs,
                          boolean ptsVerified, boolean ptsAcceptable, PixelMetrics metrics) {
            this.requestedGlobalMs = requestedGlobalMs;
            this.actualGlobalPtsMs = actualGlobalPtsMs;
            this.ptsVerified = ptsVerified;
            this.ptsAcceptable = ptsAcceptable;
            this.metrics = metrics;
        }
    }

    /** Multi-frame verification outcome for one scene. */
    static final class SceneVerificationResult {
        final int sceneNumber;
        final int partNumber;
        final long firstSettledMs;
        final long scrollStartMs;
        final String status;
        final boolean pixelVerified;
        final List<FrameSampleResult> samples;
        final String diagnostic;

        SceneVerificationResult(int sceneNumber, int partNumber, long firstSettledMs, long scrollStartMs,
                                String status, boolean pixelVerified, List<FrameSampleResult> samples,
                                String diagnostic) {
            this.sceneNumber = sceneNumber;
            this.partNumber = partNumber;
            this.firstSettledMs = firstSettledMs;
            this.scrollStartMs = scrollStartMs;
            this.status = status;
            this.pixelVerified = pixelVerified;
            this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
            this.diagnostic = diagnostic == null ? "" : diagnostic;
        }

        boolean passed() {
            return STATUS_PASS.equals(status) || STATUS_PASS_EDGE_TRANSIENT.equals(status);
        }
    }

    /** Aggregate V1022 verification, recovery, part reuse & thermal report. */
    static final class VerificationReport {
        final String timingBasis;
        final int totalScenesValidated;
        final int encodedPixelVerifiedScenes;
        final int verifiedPartsReused;
        final int partsRegenerated;
        final int automaticallyRecoveredScenes;
        final int thermalPauses;
        final int remainingUnresolvedErrors;
        final boolean finalMp4Verified;
        final List<String> notes;

        VerificationReport(String timingBasis, int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           List<String> notes) {
            this.timingBasis = timingBasis == null ? Sample4QualityReport.TIMING_BASIS_PLANNED : timingBasis;
            this.totalScenesValidated = totalScenesValidated;
            this.encodedPixelVerifiedScenes = encodedPixelVerifiedScenes;
            this.verifiedPartsReused = verifiedPartsReused;
            this.partsRegenerated = partsRegenerated;
            this.automaticallyRecoveredScenes = automaticallyRecoveredScenes;
            this.thermalPauses = thermalPauses;
            this.remainingUnresolvedErrors = remainingUnresolvedErrors;
            this.finalMp4Verified = finalMp4Verified;
            this.notes = notes == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(notes));
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("timingBasis", timingBasis);
                o.put("totalScenesValidated", totalScenesValidated);
                o.put("encodedPixelVerifiedScenes", encodedPixelVerifiedScenes);
                o.put("verifiedPartsReused", verifiedPartsReused);
                o.put("partsRegenerated", partsRegenerated);
                o.put("automaticallyRecoveredScenes", automaticallyRecoveredScenes);
                o.put("thermalPauses", thermalPauses);
                o.put("remainingUnresolvedErrors", remainingUnresolvedErrors);
                o.put("finalMp4Verified", finalMp4Verified);
                JSONArray arr = new JSONArray();
                for (String n : notes) arr.put(n);
                o.put("notes", arr);
            } catch (JSONException ignored) {}
            return o;
        }

        String toPlainTextSummary() {
            return "Encoded Verify: basis=" + timingBasis
                + ", validated=" + totalScenesValidated
                + ", pixelVerified=" + encodedPixelVerifiedScenes
                + ", partsReused=" + verifiedPartsReused
                + ", partsRegenerated=" + partsRegenerated
                + ", autoRecovered=" + automaticallyRecoveredScenes
                + ", thermalPauses=" + thermalPauses
                + ", unresolved=" + remainingUnresolvedErrors
                + ", finalMp4=" + (finalMp4Verified ? "VERIFIED" : "UNVERIFIED");
        }
    }

    private Sample4EncodedVisualVerifier() {}

    /** Computes dense content-aware pixel statistics from ARGB_8888 pixels (pure Java, JVM-testable). */
    static PixelMetrics analyzeArgbPixels(int[] argb, int width, int height, int stride) {
        if (argb == null || width <= 0 || height <= 0 || argb.length < width * height) {
            return new PixelMetrics(0, 0, 0.0, 0.0, 0.0, 0.0);
        }
        int step = Math.max(1, stride);
        int total = 0, fg = 0, navy = 0, cyan = 0, whiteBg = 0;
        for (int y = 0; y < height; y += step) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x += step) {
                int p = argb[rowOffset + x];
                int r = (p >>> 16) & 0xFF;
                int g = (p >>> 8) & 0xFF;
                int b = p & 0xFF;
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                int lum = (r * 77 + g * 150 + b * 29) >> 8;
                total++;
                if (r >= 236 && g >= 236 && b >= 236) {
                    whiteBg++;
                }
                boolean isCyan = (b - r) >= 14 && b >= 115 && g >= 95 && min < 245;
                boolean isNavy = lum < 155 || (min < 130 && b >= r);
                boolean isFg = isNavy || isCyan || (max - min) >= 14 || lum < 228;
                if (isNavy) navy++;
                if (isCyan) cyan++;
                if (isFg) fg++;
            }
        }
        double denom = Math.max(1, total);
        return new PixelMetrics(total, fg, fg / denom, navy / denom, cyan / denom, whiteBg / denom);
    }

    /** Recommended stride for 1080p frames (4px -> 480x270 = 129,600 samples; catches thin 2px strokes). */
    static int recommendedStride(int width, int height) {
        int m = Math.min(Math.max(1, width), Math.max(1, height));
        return Math.max(1, Math.min(4, m / 270));
    }

    /** Maps a global timeline timestamp (ms) into the exact owning render part. */
    static PartFrameRef mapGlobalToPart(long globalMs, List<LongVideoExportPlan.Part> parts) {
        if (parts == null || parts.isEmpty()) {
            throw new IllegalArgumentException("Render parts list is empty");
        }
        for (int i = 0; i < parts.size(); i++) {
            LongVideoExportPlan.Part p = parts.get(i);
            boolean last = (i == parts.size() - 1);
            if (globalMs >= p.start && (globalMs < p.end || (last && globalMs <= p.end))) {
                return new PartFrameRef(p.number, i, globalMs, p.start, p.end);
            }
        }
        LongVideoExportPlan.Part first = parts.get(0);
        if (globalMs < first.start) {
            return new PartFrameRef(first.number, 0, first.start, first.start, first.end);
        }
        LongVideoExportPlan.Part last = parts.get(parts.size() - 1);
        return new PartFrameRef(last.number, parts.size() - 1, last.end, last.start, last.end);
    }

    /** Checks whether a decoded frame's actual presentation timestamp matches the requested settled window. */
    static boolean isPtsAcceptable(long requestedGlobalMs, long actualDecodedGlobalPtsUs,
                                   long sceneStartMs, long scrollStartMs) {
        long actualMs = Math.round(actualDecodedGlobalPtsUs / 1000.0);
        if (actualMs < sceneStartMs || actualMs >= scrollStartMs) {
            return false; // Never accept a previous scene frame or a transition/scroll frame!
        }
        return Math.abs(actualMs - requestedGlobalMs) <= MAX_PTS_TOLERANCE_MS;
    }

    /**
     * Computes up to 4 frame-accurate settled checkpoints strictly inside [firstSettled, lastPreScrollFrame]:
     * 1. First valid settled frame
     * 2. Subsequent settled frame (~100ms later, safely past progressive edge sweep)
     * 3. Midpoint of the stable interval
     * 4. Last safe pre-transition frame
     * Automatically deduplicates for ultra-short scenes.
     */
    static List<Long> sampleTimestampsForScene(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page,
                                               Sample4SourceTimeline source, long scrollMs) {
        long effectiveScroll = Math.max(scene.start + 1L, Math.min(scene.end, scrollMs));
        List<Long> base = Sample4PagePlan.visibleCheckTimesForScroll(scene, page, source, effectiveScroll);
        long first = base.get(0);
        long late = Math.max(first, Sample4PagePlan.lastPreScrollFrameMs(effectiveScroll));
        // Compute true earliest settled content frame (same math as visibleCheckTimesForScroll).
        long rawFirst = Long.MAX_VALUE;
        if (page != null && !page.heading.isEmpty()) {
            rawFirst = page.headingAt + Sample4PagePlan.labelFadeMs(effectiveScroll, page.headingAt);
        }
        if (page != null) {
            for (int i = 0; i < page.beats.size(); i++) {
                long at = source == null ? page.beats.get(i).labelAt : source.labelAt[i];
                rawFirst = Math.min(rawFirst, at + Sample4PagePlan.labelFadeMs(effectiveScroll, at));
            }
        }
        long trueFirst = rawFirst == Long.MAX_VALUE ? first : Math.min(late, Sample4PagePlan.frameAtOrAfter(rawFirst));
        TreeSet<Long> samples = new TreeSet<>();
        samples.add(trueFirst);
        long span = late - trueFirst;
        if (span >= 66L) {
            long subsequent = Math.min(late, Sample4PagePlan.frameAtOrAfter(trueFirst + Math.min(120L, Math.max(66L, span / 8L))));
            samples.add(subsequent);
        }
        if (span >= 33L) {
            long mid = Math.min(late, Math.max(trueFirst, Sample4PagePlan.frameAtOrAfter(trueFirst + span / 2L)));
            samples.add(mid);
        }
        samples.add(late);
        return new ArrayList<>(samples);
    }

    /**
     * Evaluates all sampled decoded frames for a scene honestly:
     * - Rejects genuinely empty scenes, missing later reveals, corrupt non-white backgrounds, and PTS mismatches.
     * - Does NOT falsely reject a 6-second scene solely because the single edge frame at `firstSettled`
     *   was transiently blank when subsequent + mid + late settled frames are clearly visible with navy/cyan ink.
     */
    static SceneVerificationResult evaluateSceneSamples(int sceneNumber, int partNumber,
                                                        long firstSettledMs, long scrollStartMs,
                                                        List<FrameSampleResult> samples) {
        if (samples == null || samples.isEmpty()) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_EMPTY, false, Collections.emptyList(), "NO_FRAMES_DECODED");
        }
        boolean anyPtsConfirmed = false;
        int visibleCount = 0;
        int badBgCount = 0;
        int ptsMismatchCount = 0;
        int blankCount = 0;
        List<String> details = new ArrayList<>();

        for (FrameSampleResult s : samples) {
            if (s.ptsVerified) anyPtsConfirmed = true;
            if (!s.ptsAcceptable) {
                ptsMismatchCount++;
                details.add("PTS_MISMATCH@" + s.requestedGlobalMs + "->got=" + s.actualGlobalPtsMs);
                continue;
            }
            if (!s.metrics.hasValidWhiteBackground()) {
                badBgCount++;
                details.add("BAD_BG@" + s.requestedGlobalMs + "(" + s.metrics.summary() + ")");
                continue;
            }
            if (s.metrics.hasVisibleContent()) {
                visibleCount++;
            } else {
                blankCount++;
                details.add("BLANK@" + s.requestedGlobalMs + "(" + s.metrics.summary() + ")");
            }
        }

        if (badBgCount > 0 && visibleCount == 0) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_CORRUPT_BG, anyPtsConfirmed, samples, String.join("; ", details));
        }
        if (ptsMismatchCount == samples.size()) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_PTS_MISMATCH, anyPtsConfirmed, samples, String.join("; ", details));
        }
        if (visibleCount == 0) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_EMPTY, anyPtsConfirmed, samples, String.join("; ", details));
        }

        // Check whether a later frame disappeared (genuine missing reveal or premature clear).
        FrameSampleResult last = samples.get(samples.size() - 1);
        if (last.ptsAcceptable && !last.metrics.hasVisibleContent()) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_MISSING_REVEAL, anyPtsConfirmed, samples,
                "LAST_PRE_SCROLL_FRAME_EMPTY: " + String.join("; ", details));
        }

        // If ONLY the very first edge frame was blank (or PTS-mismatched) while all subsequent settled
        // frames in a >=100ms interval are genuinely visible, record PASS_EDGE_TRANSIENT honestly.
        FrameSampleResult first = samples.get(0);
        boolean onlyEdgeBlank = samples.size() >= 2
            && blankCount == 1
            && ptsMismatchCount == 0
            && badBgCount == 0
            && !first.metrics.hasVisibleContent()
            && visibleCount == samples.size() - 1;
        if (onlyEdgeBlank) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_PASS_EDGE_TRANSIENT, anyPtsConfirmed, samples,
                "Edge frame " + first.requestedGlobalMs + "ms sparse/blank; subsequent " + visibleCount
                    + " settled frames verified (" + String.join("; ", details) + ")");
        }

        if (blankCount >= 2 || (samples.size() >= 3 && visibleCount * 2 < samples.size())) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_MISSING_REVEAL, anyPtsConfirmed, samples, String.join("; ", details));
        }

        if (ptsMismatchCount > 0) {
            // At least one valid settled frame matched PTS & passed, but record mismatch transparently.
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_PASS_EDGE_TRANSIENT, anyPtsConfirmed, samples,
                "Partial PTS mismatch tolerated only because " + visibleCount + " PTS-verified frames passed: "
                    + String.join("; ", details));
        }

        return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
            STATUS_PASS, anyPtsConfirmed, samples, "OK(" + visibleCount + "/" + samples.size() + ")");
    }
}
