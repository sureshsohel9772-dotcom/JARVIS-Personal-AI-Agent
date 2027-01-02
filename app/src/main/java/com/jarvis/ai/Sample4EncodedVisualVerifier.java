package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1023 Pure-Java Frame-Accurate Encoded Visual Verifier & Timestamp Mapper.
 *
 * Improvements over V1022:
 * - Single shared RGB pixel classifier (`classifyRgb`) used by both ARGB and YUV420 paths.
 * - Strict white-background threshold preserved (no blind lowering to mask decoder bugs).
 * - Diagnostic pale-neutral tracking to distinguish limited-range white decode mismatch
 *   from genuinely dark/corrupted video backgrounds.
 * - Honest per-sample/per-scene counters: requested, decoded, exact-PTS, accepted-PTS,
 *   color-calibrated, visible-content, and failed samples.
 * - Never marks a scene `pixelVerified` / `ENCODED_PIXEL_VERIFIED` on partial PTS or
 *   uncalibrated color metadata.
 * - Systemic failure guard (`detectSystemicVerifierFailure`) halts repeated part re-renders
 *   when unrelated scenes exhibit identical abnormal background statistics.
 */
final class Sample4EncodedVisualVerifier {

    static final String VERIFIER_VERSION = Sample4YuvColorConverter.VERIFIER_VERSION;

    static final String STATUS_PASS = "PASS";
    static final String STATUS_PASS_EDGE_TRANSIENT = "PASS_EDGE_TRANSIENT";
    static final String STATUS_FAIL_EMPTY = "FAIL_EMPTY_INFOGRAPHIC";
    static final String STATUS_FAIL_MISSING_REVEAL = "FAIL_MISSING_REVEAL";
    static final String STATUS_FAIL_CORRUPT_BG = "FAIL_CORRUPT_BACKGROUND";
    static final String STATUS_FAIL_PTS_MISMATCH = "FAIL_PTS_MISMATCH";

    // V1023 failure classifications distinguishing decoder/verifier faults from genuine render errors.
    static final String FAIL_CLASS_NONE = "NONE";
    static final String FAIL_CLASS_DECODER_CALIBRATION = "DECODER_COLOR_CALIBRATION_FAILED";
    static final String FAIL_CLASS_COLOR_RANGE_MISMATCH = "DECODER_COLOR_RANGE_MISMATCH";
    static final String FAIL_CLASS_PLANE_LAYOUT = "DECODER_PLANE_LAYOUT_INVALID";
    static final String FAIL_CLASS_VERIFIER_SYSTEMIC = "VERIFIER_SYSTEMIC_FAILURE";
    static final String FAIL_CLASS_GENUINE_CONTENT = "GENUINE_RENDER_CONTENT_FAILURE";
    static final String FAIL_CLASS_DELAYED_REVEAL = "DELAYED_REVEAL";
    static final String FAIL_CLASS_TIMING_PLAN_MISMATCH = "TIMING_PLAN_MISMATCH";
    static final String FAIL_CLASS_EVIDENCE_INCOMPLETE = "SAMPLE_EVIDENCE_INCOMPLETE";

    static final String CALIBRATION_PASS = "DECODER_CALIBRATION_PASS";
    static final String CALIBRATION_FAILED = "DECODER_CALIBRATION_FAILED";
    static final String CALIBRATION_NOT_RUN = "DECODER_CALIBRATION_NOT_RUN";

    static final long DELAYED_REVEAL_TOLERANCE_MS = 180L;

    static boolean isGenuineContentFailure(String failureClass) {
        return FAIL_CLASS_GENUINE_CONTENT.equals(failureClass)
            || FAIL_CLASS_DELAYED_REVEAL.equals(failureClass);
    }

    static boolean isRecoverableByPartRepair(String failureClass) {
        return FAIL_CLASS_GENUINE_CONTENT.equals(failureClass)
            || FAIL_CLASS_DELAYED_REVEAL.equals(failureClass);
    }

    /**
     * V1026 selective-recovery policy: genuine content/delayed-reveal defects are always
     * eligible for part repair. An unresolved TIMING_PLAN_MISMATCH on a non-authoritative
     * legacy timeline (after deterministic trace recovery failed to verify the MP4) is
     * eligible for bounded regeneration of ONLY the affected parts using the authoritative
     * V1026 timeline — never looping forever and never halting unaffected valid parts.
     * Systemic decoder/color/plane-layout faults MUST always halt without re-rendering.
     */
    static boolean isAutoResolvableByV1026PartRegen(String failureClass, String timelineSource) {
        if (isRecoverableByPartRepair(failureClass)) return true;
        return FAIL_CLASS_TIMING_PLAN_MISMATCH.equals(failureClass)
            && !Sample4AuthoritativeTimeline.SOURCE_PERSISTED_AUTHORITATIVE.equals(timelineSource);
    }

    static final long MAX_PTS_TOLERANCE_MS = 50L; // 1.5 frames at 30 FPS

    // Content-aware thresholds supporting sparse white-background editorial line-art.
    // White-background threshold stays STRICT (RGB >= 236 on calibrated RGB) — never blindly lowered.
    static final double MIN_FOREGROUND_FRACTION = 0.0012;
    static final double MIN_SPARSE_FOREGROUND_FRACTION = 0.00022;
    static final int MIN_SPARSE_FOREGROUND_PIXELS = 24;
    static final double MIN_NAVY_OUTLINE_FRACTION = 0.00035;
    static final double MIN_CYAN_FILL_FRACTION = 0.00015;
    static final double MIN_WHITE_BG_FRACTION = 0.25;
    static final double MAX_BLANK_FOREGROUND_FRACTION = 0.0002;
    static final int MAX_BLANK_FOREGROUND_PIXELS = 12;

    static final double SYSTEMIC_LOW_WHITE_THRESHOLD = 0.05;
    static final double SYSTEMIC_PALE_NEUTRAL_HINT = 0.35;
    static final int SYSTEMIC_MIN_SCENES = 3;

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

    /** Shared pure-Java RGB pixel accumulator used by both ARGB and YUV420 decoding paths. */
    static final class PixelCounter {
        int total;
        int fg;
        int navy;
        int cyan;
        int whiteBg;
        int paleNeutral; // RGB >= 220 neutral — diagnostic only (detects limited-range white decode bug)
        int darkNeutral; // RGB <= 40 neutral — diagnostic only (detects true black/dark corruption)

        PixelMetrics toMetrics() {
            double denom = Math.max(1, total);
            return new PixelMetrics(
                total, fg, fg / denom, navy / denom, cyan / denom,
                whiteBg / denom, paleNeutral / denom, darkNeutral / denom
            );
        }
    }

    /** Single source of truth for pixel classification shared across ARGB and YUV paths. */
    static void classifyRgb(int r, int g, int b, PixelCounter c) {
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        int lum = (r * 77 + g * 150 + b * 29) >> 8;
        c.total++;
        if (r >= 236 && g >= 236 && b >= 236) {
            c.whiteBg++;
        }
        if (r >= 220 && g >= 220 && b >= 220 && (max - min) <= 10) {
            c.paleNeutral++;
        }
        if (r <= 40 && g <= 40 && b <= 40) {
            c.darkNeutral++;
        }
        boolean isCyan = (b - r) >= 14 && b >= 115 && g >= 95 && min < 245;
        boolean isNavy = lum < 155 || (min < 130 && b >= r);
        boolean isFg = isNavy || isCyan || (max - min) >= 14 || lum < 228;
        if (isNavy) c.navy++;
        if (isCyan) c.cyan++;
        if (isFg) c.fg++;
    }

    /** Content-aware pixel statistics from an analyzed decoded video frame. */
    static final class PixelMetrics {
        final int sampledPixels;
        final int foregroundPixels;
        final double foregroundFraction;
        final double navyOutlineFraction;
        final double cyanFillFraction;
        final double whiteBgFraction;
        final double paleNeutralFraction;
        final double darkNeutralFraction;

        PixelMetrics(int sampledPixels, int foregroundPixels, double foregroundFraction,
                     double navyOutlineFraction, double cyanFillFraction, double whiteBgFraction) {
            this(sampledPixels, foregroundPixels, foregroundFraction,
                navyOutlineFraction, cyanFillFraction, whiteBgFraction, whiteBgFraction, 0.0);
        }

        PixelMetrics(int sampledPixels, int foregroundPixels, double foregroundFraction,
                     double navyOutlineFraction, double cyanFillFraction, double whiteBgFraction,
                     double paleNeutralFraction, double darkNeutralFraction) {
            this.sampledPixels = sampledPixels;
            this.foregroundPixels = foregroundPixels;
            this.foregroundFraction = foregroundFraction;
            this.navyOutlineFraction = navyOutlineFraction;
            this.cyanFillFraction = cyanFillFraction;
            this.whiteBgFraction = whiteBgFraction;
            this.paleNeutralFraction = paleNeutralFraction;
            this.darkNeutralFraction = darkNeutralFraction;
        }

        boolean isGenuinelyBlank() {
            return foregroundFraction < MAX_BLANK_FOREGROUND_FRACTION
                && foregroundPixels < MAX_BLANK_FOREGROUND_PIXELS;
        }

        boolean hasValidWhiteBackground() {
            return whiteBgFraction >= MIN_WHITE_BG_FRACTION;
        }

        /** True when frame looks like limited-range white decoded as full-range (~RGB 235). */
        boolean suggestsColorRangeMismatch() {
            return whiteBgFraction <= SYSTEMIC_LOW_WHITE_THRESHOLD
                && paleNeutralFraction >= SYSTEMIC_PALE_NEUTRAL_HINT
                && darkNeutralFraction < 0.25;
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
                "fg=%.4f(%dpx) navy=%.4f cyan=%.4f white=%.2f pale=%.2f dark=%.2f",
                foregroundFraction, foregroundPixels, navyOutlineFraction, cyanFillFraction,
                whiteBgFraction, paleNeutralFraction, darkNeutralFraction);
        }
    }

    /** Result of inspecting a single decoded MP4 frame at a verified PTS. */
    static final class FrameSampleResult {
        final long requestedGlobalMs;
        final long actualGlobalPtsMs;
        final boolean ptsVerified;
        final boolean ptsAcceptable;
        final PixelMetrics metrics;
        final boolean decoded;
        final boolean colorCalibrated;
        final String colorMetadataSummary;
        final String failureClass;
        final double independentRefWhiteBg; // -1.0 when not sampled
        final String decoderName;
        final int attemptNumber;
        final String errorDetail;

        FrameSampleResult(long requestedGlobalMs, long actualGlobalPtsMs,
                          boolean ptsVerified, boolean ptsAcceptable, PixelMetrics metrics) {
            this(requestedGlobalMs, actualGlobalPtsMs, ptsVerified, ptsAcceptable, metrics,
                metrics != null && metrics.sampledPixels > 0, false, "", FAIL_CLASS_NONE, -1.0,
                "", 1, "");
        }

        FrameSampleResult(long requestedGlobalMs, long actualGlobalPtsMs,
                          boolean ptsVerified, boolean ptsAcceptable, PixelMetrics metrics,
                          boolean decoded, boolean colorCalibrated, String colorMetadataSummary,
                          String failureClass, double independentRefWhiteBg) {
            this(requestedGlobalMs, actualGlobalPtsMs, ptsVerified, ptsAcceptable, metrics,
                decoded, colorCalibrated, colorMetadataSummary, failureClass, independentRefWhiteBg,
                "", 1, "");
        }

        FrameSampleResult(long requestedGlobalMs, long actualGlobalPtsMs,
                          boolean ptsVerified, boolean ptsAcceptable, PixelMetrics metrics,
                          boolean decoded, boolean colorCalibrated, String colorMetadataSummary,
                          String failureClass, double independentRefWhiteBg,
                          String decoderName, int attemptNumber, String errorDetail) {
            this.requestedGlobalMs = requestedGlobalMs;
            this.actualGlobalPtsMs = actualGlobalPtsMs;
            this.ptsVerified = ptsVerified;
            this.ptsAcceptable = ptsAcceptable;
            this.metrics = metrics;
            this.decoded = decoded;
            this.colorCalibrated = colorCalibrated;
            this.colorMetadataSummary = colorMetadataSummary == null ? "" : colorMetadataSummary;
            this.failureClass = failureClass == null ? FAIL_CLASS_NONE : failureClass;
            this.independentRefWhiteBg = independentRefWhiteBg;
            this.decoderName = decoderName == null ? "" : decoderName;
            this.attemptNumber = Math.max(1, attemptNumber);
            this.errorDetail = errorDetail == null ? "" : errorDetail;
        }
    }

    /** Multi-frame verification outcome for one scene with honest separate counters. */
    static final class SceneVerificationResult {
        final int sceneNumber;
        final int partNumber;
        final long firstSettledMs;
        final long scrollStartMs;
        final String status;
        final boolean pixelVerified;
        final List<FrameSampleResult> samples;
        final String diagnostic;
        final int requestedSamples;
        final int decodedSamples;
        final int exactPtsConfirmedSamples;
        final int acceptedPtsSamples;
        final int colorCalibratedSamples;
        final int visibleContentSamples;
        final int failedSamples;
        final String failureClass;
        final String colorMetadataSummary;
        final long plannedOnsetMs;
        final long actualOnsetMs;
        final long onsetDelayMs;
        final boolean usedAuthoritativeTimeline;
        final int onsetProbeCount;

        SceneVerificationResult(int sceneNumber, int partNumber, long firstSettledMs, long scrollStartMs,
                                String status, boolean pixelVerified, List<FrameSampleResult> samples,
                                String diagnostic) {
            this(sceneNumber, partNumber, firstSettledMs, scrollStartMs, status, pixelVerified, samples,
                diagnostic, samples == null ? 0 : samples.size(), 0, 0, 0, 0, 0, 0,
                FAIL_CLASS_NONE, "", -1L, -1L, -1L, false, 0);
        }

        SceneVerificationResult(int sceneNumber, int partNumber, long firstSettledMs, long scrollStartMs,
                                String status, boolean pixelVerified, List<FrameSampleResult> samples,
                                String diagnostic,
                                int requestedSamples, int decodedSamples, int exactPtsConfirmedSamples,
                                int acceptedPtsSamples, int colorCalibratedSamples,
                                int visibleContentSamples, int failedSamples,
                                String failureClass, String colorMetadataSummary) {
            this(sceneNumber, partNumber, firstSettledMs, scrollStartMs, status, pixelVerified, samples,
                diagnostic, requestedSamples, decodedSamples, exactPtsConfirmedSamples,
                acceptedPtsSamples, colorCalibratedSamples, visibleContentSamples, failedSamples,
                failureClass, colorMetadataSummary, -1L, -1L, -1L, false, 0);
        }

        SceneVerificationResult(int sceneNumber, int partNumber, long firstSettledMs, long scrollStartMs,
                                String status, boolean pixelVerified, List<FrameSampleResult> samples,
                                String diagnostic,
                                int requestedSamples, int decodedSamples, int exactPtsConfirmedSamples,
                                int acceptedPtsSamples, int colorCalibratedSamples,
                                int visibleContentSamples, int failedSamples,
                                String failureClass, String colorMetadataSummary,
                                long plannedOnsetMs, long actualOnsetMs, long onsetDelayMs,
                                boolean usedAuthoritativeTimeline, int onsetProbeCount) {
            this.sceneNumber = sceneNumber;
            this.partNumber = partNumber;
            this.firstSettledMs = firstSettledMs;
            this.scrollStartMs = scrollStartMs;
            this.status = status;
            this.pixelVerified = pixelVerified;
            this.samples = Collections.unmodifiableList(samples == null ? new ArrayList<>() : new ArrayList<>(samples));
            this.diagnostic = diagnostic == null ? "" : diagnostic;
            this.requestedSamples = requestedSamples;
            this.decodedSamples = decodedSamples;
            this.exactPtsConfirmedSamples = exactPtsConfirmedSamples;
            this.acceptedPtsSamples = acceptedPtsSamples;
            this.colorCalibratedSamples = colorCalibratedSamples;
            this.visibleContentSamples = visibleContentSamples;
            this.failedSamples = failedSamples;
            this.failureClass = failureClass == null ? FAIL_CLASS_NONE : failureClass;
            this.colorMetadataSummary = colorMetadataSummary == null ? "" : colorMetadataSummary;
            this.plannedOnsetMs = plannedOnsetMs;
            this.actualOnsetMs = actualOnsetMs;
            this.onsetDelayMs = onsetDelayMs;
            this.usedAuthoritativeTimeline = usedAuthoritativeTimeline;
            this.onsetProbeCount = Math.max(0, onsetProbeCount);
        }

        JSONObject toFailedSceneJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("partNumber", partNumber);
                o.put("status", status);
                o.put("failureClass", failureClass);
                o.put("firstSettledMs", firstSettledMs);
                o.put("scrollStartMs", scrollStartMs);
                o.put("plannedOnsetMs", plannedOnsetMs);
                o.put("actualOnsetMs", actualOnsetMs);
                o.put("onsetDelayMs", onsetDelayMs);
                o.put("usedAuthoritativeTimeline", usedAuthoritativeTimeline);
                o.put("onsetProbeCount", onsetProbeCount);
                o.put("requestedSamples", requestedSamples);
                o.put("decodedSamples", decodedSamples);
                o.put("exactPtsConfirmedSamples", exactPtsConfirmedSamples);
                o.put("visibleContentSamples", visibleContentSamples);
                o.put("diagnostic", diagnostic);
                if (!pixelVerified) {
                    o.put("evidenceGapReason", evidenceGapReason());
                }
                JSONArray sa = new JSONArray();
                for (FrameSampleResult s : samples) {
                    JSONObject so = new JSONObject();
                    so.put("requestedMs", s.requestedGlobalMs);
                    so.put("actualPtsMs", s.actualGlobalPtsMs);
                    so.put("ptsVerified", s.ptsVerified);
                    so.put("ptsAcceptable", s.ptsAcceptable);
                    so.put("decoded", s.decoded);
                    so.put("colorCalibrated", s.colorCalibrated);
                    if (!s.decoderName.isEmpty()) so.put("decoderName", s.decoderName);
                    if (s.attemptNumber > 1) so.put("attemptNumber", s.attemptNumber);
                    if (!s.errorDetail.isEmpty()) so.put("errorDetail", s.errorDetail);
                    if (s.metrics != null) {
                        so.put("fg", Math.round(s.metrics.foregroundFraction * 100000.0) / 100000.0);
                        so.put("white", Math.round(s.metrics.whiteBgFraction * 10000.0) / 10000.0);
                        so.put("visible", s.metrics.hasVisibleContent());
                    }
                    sa.put(so);
                }
                o.put("samples", sa);
            } catch (JSONException ignored) {}
            return o;
        }

        /** True iff every sample has verified exact PTS, accepted window, decoded pixels, and calibrated color. */
        boolean hasCompleteStrictSamples() {
            if (requestedSamples <= 0 || samples.isEmpty()) return false;
            if (decodedSamples < requestedSamples) return false;
            if (exactPtsConfirmedSamples < decodedSamples) return false;
            if (acceptedPtsSamples < decodedSamples) return false;
            if (colorCalibratedSamples < decodedSamples) return false;
            if (failedSamples > 0) return false;
            for (FrameSampleResult s : samples) {
                if (!s.decoded || !s.ptsVerified || !s.ptsAcceptable || !s.colorCalibrated || s.metrics == null) {
                    return false;
                }
            }
            return true;
        }

        boolean passed() {
            return STATUS_PASS.equals(status) || STATUS_PASS_EDGE_TRANSIENT.equals(status);
        }

        /** Explains specifically why a scene that visually passed did not achieve strict pixelVerified=true. */
        String evidenceGapReason() {
            if (pixelVerified) return "";
            List<String> gaps = new ArrayList<>();
            if (decodedSamples < requestedSamples) {
                gaps.add("decoded=" + decodedSamples + "/" + requestedSamples);
            }
            if (exactPtsConfirmedSamples < decodedSamples) {
                gaps.add("exactPts=" + exactPtsConfirmedSamples + "/" + decodedSamples);
            }
            if (acceptedPtsSamples < decodedSamples) {
                gaps.add("acceptedPts=" + acceptedPtsSamples + "/" + decodedSamples);
            }
            if (colorCalibratedSamples < decodedSamples) {
                gaps.add("calibrated=" + colorCalibratedSamples + "/" + decodedSamples);
            }
            if (failedSamples > 0) {
                gaps.add("failedSamples=" + failedSamples);
            }
            if (gaps.isEmpty()) {
                gaps.add("unverifiedEvidence");
            }
            return "S" + sceneNumber + "(P" + partNumber + "," + status + "): "
                + String.join(",", gaps)
                + (diagnostic.isEmpty() ? "" : " [" + diagnostic + "]");
        }

        boolean suggestsColorRangeMismatch() {
            int matching = 0;
            int checked = 0;
            for (FrameSampleResult s : samples) {
                if (!s.decoded || s.metrics == null) continue;
                checked++;
                if (s.metrics.suggestsColorRangeMismatch()) matching++;
            }
            return checked > 0 && matching == checked;
        }

        boolean hasAbnormallyLowWhiteBg() {
            int low = 0;
            int checked = 0;
            for (FrameSampleResult s : samples) {
                if (!s.decoded || s.metrics == null) continue;
                checked++;
                if (s.metrics.whiteBgFraction <= SYSTEMIC_LOW_WHITE_THRESHOLD) low++;
            }
            return checked > 0 && low == checked;
        }
    }

    /** Systemic failure diagnosis used to block pointless render-part retries. */
    static final class SystemicFailureDiagnosis {
        final boolean isSystemic;
        final String failureClass;
        final int affectedScenes;
        final int evaluatedScenes;
        final String reason;

        SystemicFailureDiagnosis(boolean isSystemic, String failureClass,
                                 int affectedScenes, int evaluatedScenes, String reason) {
            this.isSystemic = isSystemic;
            this.failureClass = failureClass == null ? FAIL_CLASS_NONE : failureClass;
            this.affectedScenes = affectedScenes;
            this.evaluatedScenes = evaluatedScenes;
            this.reason = reason == null ? "" : reason;
        }

        static SystemicFailureDiagnosis none(int evaluated) {
            return new SystemicFailureDiagnosis(false, FAIL_CLASS_NONE, 0, evaluated, "");
        }
    }

    /** Aggregate V1023 verification, calibration, recovery, part reuse & thermal report. */
    static final class VerificationReport {
        final String verifierVersion;
        final String timingBasis;
        final int totalScenesValidated;
        final int encodedPixelVerifiedScenes;
        final int verifiedPartsReused;
        final int partsRegenerated;
        final int automaticallyRecoveredScenes;
        final int thermalPauses;
        final int remainingUnresolvedErrors;
        final boolean finalMp4Verified;
        final String calibrationStatus;
        final String colorRangeBasis;
        final String failureClass;
        final boolean systemicFailureDetected;
        final int requestedSamplesTotal;
        final int decodedSamplesTotal;
        final int exactPtsConfirmedSamplesTotal;
        final int acceptedPtsSamplesTotal;
        final int colorCalibratedSamplesTotal;
        final int visibleContentSamplesTotal;
        final int failedSamplesTotal;
        final List<String> notes;
        final List<SceneVerificationResult> failedScenes;
        final List<SceneVerificationResult> evidenceGapScenes;
        final List<Integer> affectedParts;
        final String timelineSource;
        final JSONObject checkpointStats;

        VerificationReport(String timingBasis, int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           List<String> notes) {
            this(VERIFIER_VERSION, timingBasis, totalScenesValidated, encodedPixelVerifiedScenes,
                verifiedPartsReused, partsRegenerated, automaticallyRecoveredScenes,
                thermalPauses, remainingUnresolvedErrors, finalMp4Verified,
                CALIBRATION_NOT_RUN, Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED,
                FAIL_CLASS_NONE, false, 0, 0, 0, 0, 0, 0, 0, notes,
                Collections.emptyList(), Collections.emptyList(), Sample4AuthoritativeTimeline.SOURCE_MISSING);
        }

        VerificationReport(String verifierVersion, String timingBasis,
                           int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           String calibrationStatus, String colorRangeBasis,
                           String failureClass, boolean systemicFailureDetected,
                           int requestedSamplesTotal, int decodedSamplesTotal,
                           int exactPtsConfirmedSamplesTotal, int acceptedPtsSamplesTotal,
                           int colorCalibratedSamplesTotal, int visibleContentSamplesTotal,
                           int failedSamplesTotal, List<String> notes) {
            this(verifierVersion, timingBasis, totalScenesValidated, encodedPixelVerifiedScenes,
                verifiedPartsReused, partsRegenerated, automaticallyRecoveredScenes,
                thermalPauses, remainingUnresolvedErrors, finalMp4Verified,
                calibrationStatus, colorRangeBasis, failureClass, systemicFailureDetected,
                requestedSamplesTotal, decodedSamplesTotal, exactPtsConfirmedSamplesTotal,
                acceptedPtsSamplesTotal, colorCalibratedSamplesTotal, visibleContentSamplesTotal,
                failedSamplesTotal, notes, Collections.emptyList(), Collections.emptyList(),
                Sample4AuthoritativeTimeline.SOURCE_MISSING);
        }

        VerificationReport(String verifierVersion, String timingBasis,
                           int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           String calibrationStatus, String colorRangeBasis,
                           String failureClass, boolean systemicFailureDetected,
                           int requestedSamplesTotal, int decodedSamplesTotal,
                           int exactPtsConfirmedSamplesTotal, int acceptedPtsSamplesTotal,
                           int colorCalibratedSamplesTotal, int visibleContentSamplesTotal,
                           int failedSamplesTotal, List<String> notes,
                           List<SceneVerificationResult> failedScenes,
                           List<Integer> affectedParts,
                           String timelineSource) {
            this(verifierVersion, timingBasis, totalScenesValidated, encodedPixelVerifiedScenes,
                verifiedPartsReused, partsRegenerated, automaticallyRecoveredScenes,
                thermalPauses, remainingUnresolvedErrors, finalMp4Verified,
                calibrationStatus, colorRangeBasis, failureClass, systemicFailureDetected,
                requestedSamplesTotal, decodedSamplesTotal, exactPtsConfirmedSamplesTotal,
                acceptedPtsSamplesTotal, colorCalibratedSamplesTotal, visibleContentSamplesTotal,
                failedSamplesTotal, notes, failedScenes, affectedParts, timelineSource,
                Collections.emptyList());
        }

        VerificationReport(String verifierVersion, String timingBasis,
                           int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           String calibrationStatus, String colorRangeBasis,
                           String failureClass, boolean systemicFailureDetected,
                           int requestedSamplesTotal, int decodedSamplesTotal,
                           int exactPtsConfirmedSamplesTotal, int acceptedPtsSamplesTotal,
                           int colorCalibratedSamplesTotal, int visibleContentSamplesTotal,
                           int failedSamplesTotal, List<String> notes,
                           List<SceneVerificationResult> failedScenes,
                           List<Integer> affectedParts,
                           String timelineSource,
                           List<SceneVerificationResult> evidenceGapScenes) {
            this(verifierVersion, timingBasis, totalScenesValidated, encodedPixelVerifiedScenes,
                verifiedPartsReused, partsRegenerated, automaticallyRecoveredScenes,
                thermalPauses, remainingUnresolvedErrors, finalMp4Verified,
                calibrationStatus, colorRangeBasis, failureClass, systemicFailureDetected,
                requestedSamplesTotal, decodedSamplesTotal, exactPtsConfirmedSamplesTotal,
                acceptedPtsSamplesTotal, colorCalibratedSamplesTotal, visibleContentSamplesTotal,
                failedSamplesTotal, notes, failedScenes, affectedParts, timelineSource,
                evidenceGapScenes, null);
        }

        VerificationReport(String verifierVersion, String timingBasis,
                           int totalScenesValidated, int encodedPixelVerifiedScenes,
                           int verifiedPartsReused, int partsRegenerated, int automaticallyRecoveredScenes,
                           int thermalPauses, int remainingUnresolvedErrors, boolean finalMp4Verified,
                           String calibrationStatus, String colorRangeBasis,
                           String failureClass, boolean systemicFailureDetected,
                           int requestedSamplesTotal, int decodedSamplesTotal,
                           int exactPtsConfirmedSamplesTotal, int acceptedPtsSamplesTotal,
                           int colorCalibratedSamplesTotal, int visibleContentSamplesTotal,
                           int failedSamplesTotal, List<String> notes,
                           List<SceneVerificationResult> failedScenes,
                           List<Integer> affectedParts,
                           String timelineSource,
                           List<SceneVerificationResult> evidenceGapScenes,
                           JSONObject checkpointStats) {
            this.verifierVersion = verifierVersion == null ? VERIFIER_VERSION : verifierVersion;
            this.timingBasis = timingBasis == null ? Sample4QualityReport.TIMING_BASIS_PLANNED : timingBasis;
            this.totalScenesValidated = totalScenesValidated;
            this.encodedPixelVerifiedScenes = encodedPixelVerifiedScenes;
            this.verifiedPartsReused = verifiedPartsReused;
            this.partsRegenerated = partsRegenerated;
            this.automaticallyRecoveredScenes = automaticallyRecoveredScenes;
            this.thermalPauses = thermalPauses;
            this.remainingUnresolvedErrors = remainingUnresolvedErrors;
            this.finalMp4Verified = finalMp4Verified;
            this.calibrationStatus = calibrationStatus == null ? CALIBRATION_NOT_RUN : calibrationStatus;
            this.colorRangeBasis = colorRangeBasis == null ? Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED : colorRangeBasis;
            this.failureClass = failureClass == null ? FAIL_CLASS_NONE : failureClass;
            this.systemicFailureDetected = systemicFailureDetected;
            this.requestedSamplesTotal = requestedSamplesTotal;
            this.decodedSamplesTotal = decodedSamplesTotal;
            this.exactPtsConfirmedSamplesTotal = exactPtsConfirmedSamplesTotal;
            this.acceptedPtsSamplesTotal = acceptedPtsSamplesTotal;
            this.colorCalibratedSamplesTotal = colorCalibratedSamplesTotal;
            this.visibleContentSamplesTotal = visibleContentSamplesTotal;
            this.failedSamplesTotal = failedSamplesTotal;
            this.notes = notes == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(notes));
            this.failedScenes = failedScenes == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(failedScenes));
            this.evidenceGapScenes = evidenceGapScenes == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(evidenceGapScenes));
            this.affectedParts = affectedParts == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(affectedParts));
            this.timelineSource = timelineSource == null ? Sample4AuthoritativeTimeline.SOURCE_MISSING : timelineSource;
            this.checkpointStats = checkpointStats;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("verifierVersion", verifierVersion);
                o.put("timingBasis", timingBasis);
                o.put("timelineSource", timelineSource);
                o.put("totalScenesValidated", totalScenesValidated);
                o.put("encodedPixelVerifiedScenes", encodedPixelVerifiedScenes);
                o.put("verifiedPartsReused", verifiedPartsReused);
                o.put("partsRegenerated", partsRegenerated);
                o.put("automaticallyRecoveredScenes", automaticallyRecoveredScenes);
                o.put("thermalPauses", thermalPauses);
                o.put("remainingUnresolvedErrors", remainingUnresolvedErrors);
                o.put("finalMp4Verified", finalMp4Verified);
                o.put("calibrationStatus", calibrationStatus);
                o.put("colorRangeBasis", colorRangeBasis);
                o.put("failureClass", failureClass);
                o.put("systemicFailureDetected", systemicFailureDetected);
                o.put("requestedSamples", requestedSamplesTotal);
                o.put("decodedSamples", decodedSamplesTotal);
                o.put("exactPtsConfirmedSamples", exactPtsConfirmedSamplesTotal);
                o.put("acceptedPtsSamples", acceptedPtsSamplesTotal);
                o.put("colorCalibratedSamples", colorCalibratedSamplesTotal);
                o.put("visibleContentSamples", visibleContentSamplesTotal);
                o.put("failedSamples", failedSamplesTotal);
                o.put("failedSceneCount", failedScenes.size());
                o.put("evidenceGapCount", evidenceGapScenes.size());
                o.put("affectedPartCount", affectedParts.size());
                JSONArray fArr = new JSONArray();
                for (SceneVerificationResult fs : failedScenes) fArr.put(fs.toFailedSceneJson());
                o.put("failedScenes", fArr);
                JSONArray gArr = new JSONArray();
                for (SceneVerificationResult gs : evidenceGapScenes) gArr.put(gs.toFailedSceneJson());
                o.put("evidenceGapScenes", gArr);
                JSONArray pArr = new JSONArray();
                for (Integer pn : affectedParts) pArr.put(pn);
                o.put("affectedParts", pArr);
                JSONArray arr = new JSONArray();
                for (String n : notes) arr.put(n);
                o.put("notes", arr);
                if (checkpointStats != null && checkpointStats.length() > 0) {
                    o.put("checkpointStats", checkpointStats);
                }
            } catch (JSONException ignored) {}
            return o;
        }

        String toPlainTextSummary() {
            return "Encoded Verify: basis=" + timingBasis
                + ", timeline=" + timelineSource
                + ", verifier=" + verifierVersion
                + ", calibration=" + calibrationStatus
                + ", colorBasis=" + colorRangeBasis
                + ", validated=" + totalScenesValidated
                + ", pixelVerified=" + encodedPixelVerifiedScenes
                + ", failedScenes=" + failedScenes.size()
                + ", affectedParts=" + affectedParts
                + ", samples(req=" + requestedSamplesTotal
                + ",dec=" + decodedSamplesTotal
                + ",ptsExact=" + exactPtsConfirmedSamplesTotal
                + ",ptsAcc=" + acceptedPtsSamplesTotal
                + ",cal=" + colorCalibratedSamplesTotal
                + ",vis=" + visibleContentSamplesTotal
                + ",fail=" + failedSamplesTotal + ")"
                + ", partsReused=" + verifiedPartsReused
                + ", partsRegenerated=" + partsRegenerated
                + ", autoRecovered=" + automaticallyRecoveredScenes
                + ", thermalPauses=" + thermalPauses
                + ", failureClass=" + failureClass
                + ", systemic=" + systemicFailureDetected
                + ", unresolved=" + remainingUnresolvedErrors
                + ", finalMp4=" + (finalMp4Verified ? "VERIFIED" : "UNVERIFIED");
        }
    }

    /** Returns sorted unique owning part numbers across all failed scenes. */
    static List<Integer> computeAffectedParts(List<SceneVerificationResult> results) {
        TreeSet<Integer> parts = new TreeSet<>();
        if (results != null) {
            for (SceneVerificationResult sr : results) {
                if (sr != null && !sr.passed() && sr.partNumber > 0) {
                    parts.add(sr.partNumber);
                }
            }
        }
        return new ArrayList<>(parts);
    }

    /** V1028 adaptive batch sizing (5–10 scenes) reacting to thermal pressure and decoder recoveries. */
    static int adaptiveBatchSize(boolean thermalElevatedOrSevere, boolean hadRecentDecoderRecovery, int cleanBatchStreak) {
        if (thermalElevatedOrSevere || hadRecentDecoderRecovery) {
            return Sample4VerificationCheckpointStore.MIN_BATCH_SIZE;
        }
        if (cleanBatchStreak >= 3) {
            return Sample4VerificationCheckpointStore.MAX_BATCH_SIZE;
        }
        return Sample4VerificationCheckpointStore.DEFAULT_BATCH_SIZE;
    }

    /**
     * Groups ascending target timestamps (ms) into sequential GOP-friendly clusters so the decoder
     * seeks once per cluster and advances forward instead of issuing random seek+flush per sample.
     */
    static List<List<Long>> clusterSequentialDecodeTargets(List<Long> targetsMs, long maxGapMs) {
        List<List<Long>> clusters = new ArrayList<>();
        if (targetsMs == null || targetsMs.isEmpty()) return clusters;
        TreeSet<Long> sorted = new TreeSet<>(targetsMs);
        long gapLimit = Math.max(100L, maxGapMs);
        List<Long> current = new ArrayList<>();
        long prev = Long.MIN_VALUE;
        for (long t : sorted) {
            if (!current.isEmpty() && (t - prev) > gapLimit) {
                clusters.add(current);
                current = new ArrayList<>();
            }
            current.add(t);
            prev = t;
        }
        if (!current.isEmpty()) clusters.add(current);
        return clusters;
    }

    /** Formats a rich V1028 diagnostic line for device logs and verification reports. */
    static String formatSampleDiagnostic(int sceneNumber, long requestedMs, long actualPtsMs,
                                         String decoderName, int attemptNumber, String exceptionSummary,
                                         String calibrationState, String gapReason,
                                         int checkpointVerified, int totalScenes) {
        return "S" + sceneNumber
            + " req=" + requestedMs + "ms"
            + " pts=" + actualPtsMs + "ms"
            + " dec=" + (decoderName == null || decoderName.isEmpty() ? "unknown" : decoderName)
            + " attempt=" + Math.max(1, attemptNumber)
            + " cal=" + (calibrationState == null || calibrationState.isEmpty() ? "UNKNOWN" : calibrationState)
            + " ckpt=" + checkpointVerified + "/" + totalScenes
            + (exceptionSummary == null || exceptionSummary.isEmpty() ? "" : " err=" + exceptionSummary)
            + (gapReason == null || gapReason.isEmpty() ? "" : " gap=" + gapReason);
    }

    private Sample4EncodedVisualVerifier() {}

    /** Computes dense content-aware pixel statistics from ARGB_8888 pixels (pure Java, JVM-testable). */
    static PixelMetrics analyzeArgbPixels(int[] argb, int width, int height, int stride) {
        if (argb == null || width <= 0 || height <= 0 || argb.length < width * height) {
            return new PixelMetrics(0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        }
        int step = Math.max(1, stride);
        PixelCounter counter = new PixelCounter();
        for (int y = 0; y < height; y += step) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x += step) {
                int p = argb[rowOffset + x];
                classifyRgb((p >>> 16) & 0xFF, (p >>> 8) & 0xFF, p & 0xFF, counter);
            }
        }
        return counter.toMetrics();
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
        return sampleTimestampsForScene(scene, page, source, scrollMs, false, null);
    }

    /**
     * Unified V1025 sampling helper aligned with Sample4ArtworkOverlay:
     * respects heading suppression, uses Sample4PagePlan.effectiveLabelAt() so Vosk beat
     * timing always takes precedence over estimated source-artwork label timing, and
     * computes up to 4 settled frame-grid timestamps strictly before `scrollMs`.
     */
    static List<Long> sampleTimestampsForScene(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page,
                                               Sample4SourceTimeline source, long scrollMs,
                                               boolean headingSuppressed, long[] persistedSourceLabelAt) {
        long effectiveScroll = Math.max(scene.start + 1L, Math.min(scene.end, scrollMs));
        List<Long> base = Sample4PagePlan.visibleCheckTimesForScroll(
            scene, page, source, effectiveScroll, headingSuppressed, persistedSourceLabelAt);
        long first = base.get(0);
        long late = Math.max(first, Sample4PagePlan.lastPreScrollFrameMs(effectiveScroll));
        long rawFirst = Long.MAX_VALUE;
        if (page != null && page.heading != null && !page.heading.isEmpty() && !headingSuppressed) {
            Sample4KeywordSelector.Selection hSel = Sample4KeywordSelector.selectHeading(page.heading, false);
            if (!hSel.suppressed && !hSel.words.isEmpty()) {
                rawFirst = page.headingAt + Sample4PagePlan.labelFadeMs(effectiveScroll, page.headingAt);
            }
        }
        if (page != null) {
            for (int i = 0; i < page.beats.size(); i++) {
                Sample4MotionPlan.Beat b = page.beats.get(i);
                long at;
                if (b.usesVoskTiming()) {
                    at = b.labelAt;
                } else if (source != null && source.labelAt != null && i < source.labelAt.length) {
                    at = source.labelAt[i];
                } else if (persistedSourceLabelAt != null && i < persistedSourceLabelAt.length) {
                    at = persistedSourceLabelAt[i];
                } else {
                    at = b.labelAt;
                }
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
     * Generates up to `maxProbes` exact 30 FPS frame timestamps spanning a scene's
     * pre-scroll interval so exact-PTS onset probing can locate the real first visible frame.
     */
    static List<Long> onsetProbeTimestampsForScene(long sceneStartMs, long firstCheckMs,
                                                   long scrollStartMs, int maxProbes) {
        long late = Math.max(sceneStartMs, Sample4PagePlan.lastPreScrollFrameMs(scrollStartMs));
        long start = Math.max(sceneStartMs, Math.min(firstCheckMs, late));
        int cap = Math.max(2, Math.min(16, maxProbes));
        TreeSet<Long> probes = new TreeSet<>();
        if (late <= start) {
            probes.add(late);
            return new ArrayList<>(probes);
        }
        long span = late - start;
        for (int i = 0; i < cap; i++) {
            long raw = start + Math.round(span * (i / (double) (cap - 1)));
            long frameAligned = Math.min(late, Math.max(sceneStartMs, Sample4PagePlan.frameAtOrAfter(raw)));
            probes.add(frameAligned);
        }
        probes.add(late);
        return new ArrayList<>(probes);
    }

    /**
     * Evaluates a scene using initial samples plus optional exact-PTS onset probe frames.
     * Never accepts unverified MMR timestamps (`ptsVerified == false`) as exact evidence.
     * Distinguishes `TIMING_PLAN_MISMATCH`, `DELAYED_REVEAL`, and `GENUINE_RENDER_CONTENT_FAILURE`.
     */
    static SceneVerificationResult evaluateSceneWithOnsetAnalysis(
        int sceneNumber, int partNumber,
        long firstSettledMs, long plannedOnsetMs, long scrollStartMs,
        List<FrameSampleResult> initialSamples,
        List<FrameSampleResult> onsetProbeSamples,
        boolean usedAuthoritativeTimeline
    ) {
        SceneVerificationResult base = evaluateSceneSamples(
            sceneNumber, partNumber, firstSettledMs, scrollStartMs, initialSamples);
        if (base.passed()) {
            long firstVis = findEarliestExactVisiblePtsMs(initialSamples);
            long delay = (firstVis >= 0L && plannedOnsetMs >= 0L) ? (firstVis - plannedOnsetMs) : -1L;
            return new SceneVerificationResult(
                sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                base.status, base.pixelVerified, base.samples, base.diagnostic,
                base.requestedSamples, base.decodedSamples, base.exactPtsConfirmedSamples,
                base.acceptedPtsSamples, base.colorCalibratedSamples, base.visibleContentSamples,
                base.failedSamples, base.failureClass, base.colorMetadataSummary,
                plannedOnsetMs, firstVis, delay, usedAuthoritativeTimeline, 0
            );
        }

        // Only analyze onset using strictly exact-PTS, calibrated decoded frames (never MMR!).
        List<FrameSampleResult> combined = new ArrayList<>();
        if (initialSamples != null) combined.addAll(initialSamples);
        int probeCount = 0;
        if (onsetProbeSamples != null) {
            for (FrameSampleResult p : onsetProbeSamples) {
                if (p != null) {
                    combined.add(p);
                    probeCount++;
                }
            }
        }
        long actualOnsetMs = findEarliestExactVisiblePtsMs(combined);
        boolean lastPreScrollVisible = hasVisibleExactSampleNearEnd(combined, scrollStartMs);
        long delayMs = (actualOnsetMs >= 0L && plannedOnsetMs >= 0L)
            ? (actualOnsetMs - plannedOnsetMs) : -1L;

        // If plane layout or corrupt-background systemic fault occurred, keep that classification untouched.
        if (FAIL_CLASS_PLANE_LAYOUT.equals(base.failureClass)
            || FAIL_CLASS_COLOR_RANGE_MISMATCH.equals(base.failureClass)
            || STATUS_FAIL_CORRUPT_BG.equals(base.status)) {
            return new SceneVerificationResult(
                sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                base.status, false, base.samples, base.diagnostic,
                base.requestedSamples, base.decodedSamples, base.exactPtsConfirmedSamples,
                base.acceptedPtsSamples, base.colorCalibratedSamples, base.visibleContentSamples,
                base.failedSamples, base.failureClass, base.colorMetadataSummary,
                plannedOnsetMs, actualOnsetMs, delayMs, usedAuthoritativeTimeline, probeCount
            );
        }

        if (actualOnsetMs >= 0L && lastPreScrollVisible) {
            // Later exact-PTS frames genuinely contain visible content!
            if (!usedAuthoritativeTimeline) {
                String diag = "TIMING_PLAN_MISMATCH: early reconstructed checks blank, exact-PTS onset="
                    + actualOnsetMs + "ms (planned=" + plannedOnsetMs + "ms, delta=" + delayMs + "ms); "
                    + base.diagnostic;
                return new SceneVerificationResult(
                    sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                    STATUS_FAIL_MISSING_REVEAL, false, combined, diag,
                    combined.size(), countDecoded(combined), countExactPts(combined),
                    countAcceptedPts(combined), countCalibrated(combined), countVisible(combined),
                    base.failedSamples, FAIL_CLASS_TIMING_PLAN_MISMATCH, base.colorMetadataSummary,
                    plannedOnsetMs, actualOnsetMs, delayMs, false, probeCount
                );
            }
            if (plannedOnsetMs >= 0L && actualOnsetMs > plannedOnsetMs + DELAYED_REVEAL_TOLERANCE_MS) {
                String diag = "DELAYED_REVEAL: plannedOnset=" + plannedOnsetMs
                    + "ms, actualExactOnset=" + actualOnsetMs + "ms (delay=+" + delayMs + "ms); "
                    + base.diagnostic;
                return new SceneVerificationResult(
                    sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                    STATUS_FAIL_MISSING_REVEAL, false, combined, diag,
                    combined.size(), countDecoded(combined), countExactPts(combined),
                    countAcceptedPts(combined), countCalibrated(combined), countVisible(combined),
                    base.failedSamples, FAIL_CLASS_DELAYED_REVEAL, base.colorMetadataSummary,
                    plannedOnsetMs, actualOnsetMs, delayMs, true, probeCount
                );
            }
        }

        String diag = base.diagnostic
            + (actualOnsetMs >= 0L
                ? " | actualExactOnset=" + actualOnsetMs + "ms (planned=" + plannedOnsetMs + "ms, delay=" + delayMs + "ms)"
                : " | noVisibleExactPtsFrameInScene(probes=" + probeCount + ")");
        return new SceneVerificationResult(
            sceneNumber, partNumber, firstSettledMs, scrollStartMs,
            base.status, false, combined, diag,
            combined.size(), countDecoded(combined), countExactPts(combined),
            countAcceptedPts(combined), countCalibrated(combined), countVisible(combined),
            base.failedSamples, base.failureClass, base.colorMetadataSummary,
            plannedOnsetMs, actualOnsetMs, delayMs, usedAuthoritativeTimeline, probeCount
        );
    }

    private static long findEarliestExactVisiblePtsMs(List<FrameSampleResult> samples) {
        long min = Long.MAX_VALUE;
        if (samples == null) return -1L;
        for (FrameSampleResult s : samples) {
            if (s != null && s.decoded && s.ptsVerified && s.ptsAcceptable
                && s.colorCalibrated && s.metrics != null
                && s.metrics.hasValidWhiteBackground() && s.metrics.hasVisibleContent()) {
                if (s.actualGlobalPtsMs < min) min = s.actualGlobalPtsMs;
            }
        }
        return min == Long.MAX_VALUE ? -1L : min;
    }

    private static boolean hasVisibleExactSampleNearEnd(List<FrameSampleResult> samples, long scrollStartMs) {
        if (samples == null || samples.isEmpty()) return false;
        long late = Sample4PagePlan.lastPreScrollFrameMs(scrollStartMs);
        long threshold = Math.max(0L, late - 600L);
        for (FrameSampleResult s : samples) {
            if (s != null && s.decoded && s.ptsVerified && s.ptsAcceptable
                && s.colorCalibrated && s.actualGlobalPtsMs >= threshold
                && s.metrics != null && s.metrics.hasValidWhiteBackground()
                && s.metrics.hasVisibleContent()) {
                return true;
            }
        }
        return false;
    }

    private static int countDecoded(List<FrameSampleResult> samples) {
        int c = 0; for (FrameSampleResult s : samples) if (s != null && s.decoded) c++; return c;
    }
    private static int countExactPts(List<FrameSampleResult> samples) {
        int c = 0; for (FrameSampleResult s : samples) if (s != null && s.decoded && s.ptsVerified) c++; return c;
    }
    private static int countAcceptedPts(List<FrameSampleResult> samples) {
        int c = 0; for (FrameSampleResult s : samples) if (s != null && s.decoded && s.ptsAcceptable) c++; return c;
    }
    private static int countCalibrated(List<FrameSampleResult> samples) {
        int c = 0; for (FrameSampleResult s : samples) if (s != null && s.decoded && s.colorCalibrated) c++; return c;
    }
    private static int countVisible(List<FrameSampleResult> samples) {
        int c = 0; for (FrameSampleResult s : samples) if (s != null && s.decoded && s.ptsAcceptable && s.metrics != null && s.metrics.hasVisibleContent()) c++; return c;
    }

    /**
     * Evaluates all sampled decoded frames for a scene honestly.
     *
     * Key V1023 fix: NEVER sets `pixelVerified=true` merely because *any* single sample had
     * `ptsVerified=true`. A scene is `pixelVerified` ONLY when:
     * - It passed visual verification, AND
     * - Every decoded sample has exact PTS confirmed, acceptable PTS, and calibrated color metadata, AND
     * - Zero samples failed PTS/background checks.
     */
    /**
     * Early art is an additional requirement, not an edge-transient exemption.
     * Later visible frames cannot excuse an actually blank intro in a newly rendered movie.
     */
    static SceneVerificationResult requireIntroArtwork(SceneVerificationResult result,long introMs) {
        if(introMs<0L || !result.passed()) return result;
        for(FrameSampleResult s:result.samples) {
            if(s.requestedGlobalMs!=introMs)continue;
            if(s.decoded && s.ptsAcceptable && s.metrics!=null && s.metrics.isGenuinelyBlank()) {
                return new SceneVerificationResult(result.sceneNumber,result.partNumber,
                    result.firstSettledMs,result.scrollStartMs,STATUS_FAIL_MISSING_REVEAL,false,
                    result.samples,"INTRO_ARTWORK_BLANK@"+introMs+": "+result.diagnostic,
                    result.requestedSamples,result.decodedSamples,result.exactPtsConfirmedSamples,
                    result.acceptedPtsSamples,result.colorCalibratedSamples,result.visibleContentSamples,
                    result.failedSamples+1,FAIL_CLASS_GENUINE_CONTENT,result.colorMetadataSummary,
                    result.plannedOnsetMs,result.actualOnsetMs,result.onsetDelayMs,
                    result.usedAuthoritativeTimeline,result.onsetProbeCount);
            }
        }
        return result;
    }

    static SceneVerificationResult evaluateSceneSamples(int sceneNumber, int partNumber,
                                                        long firstSettledMs, long scrollStartMs,
                                                        List<FrameSampleResult> samples) {
        if (samples == null || samples.isEmpty()) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_EMPTY, false, Collections.emptyList(), "NO_FRAMES_DECODED",
                0, 0, 0, 0, 0, 0, 0, FAIL_CLASS_GENUINE_CONTENT, "");
        }
        int requested = samples.size();
        int decoded = 0;
        int exactPts = 0;
        int acceptedPts = 0;
        int calibrated = 0;
        int visibleCount = 0;
        int badBgCount = 0;
        int rangeHintCount = 0;
        int planeErrorCount = 0;
        int ptsMismatchCount = 0;
        int blankCount = 0;
        int failedCount = 0;
        String metaSummary = "";
        List<String> details = new ArrayList<>();

        for (FrameSampleResult s : samples) {
            if (metaSummary.isEmpty() && !s.colorMetadataSummary.isEmpty()) {
                metaSummary = s.colorMetadataSummary;
            }
            if (FAIL_CLASS_PLANE_LAYOUT.equals(s.failureClass)) {
                planeErrorCount++;
                failedCount++;
                details.add("PLANE_LAYOUT@" + s.requestedGlobalMs);
                continue;
            }
            if (!s.decoded || s.metrics == null || s.metrics.sampledPixels <= 0) {
                failedCount++;
                details.add("UNDECODED@" + s.requestedGlobalMs);
                continue;
            }
            decoded++;
            if (s.ptsVerified) exactPts++;
            if (s.ptsAcceptable) acceptedPts++;
            if (s.colorCalibrated) calibrated++;

            if (!s.ptsAcceptable) {
                ptsMismatchCount++;
                failedCount++;
                details.add("PTS_MISMATCH@" + s.requestedGlobalMs + "->got=" + s.actualGlobalPtsMs);
                continue;
            }
            if (!s.metrics.hasValidWhiteBackground()) {
                badBgCount++;
                failedCount++;
                if (s.metrics.suggestsColorRangeMismatch()) rangeHintCount++;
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

        if (planeErrorCount > 0) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_CORRUPT_BG, false, samples, String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                FAIL_CLASS_PLANE_LAYOUT, metaSummary);
        }

        if (badBgCount > 0 && visibleCount == 0) {
            String fClass = rangeHintCount == badBgCount
                ? FAIL_CLASS_COLOR_RANGE_MISMATCH
                : FAIL_CLASS_GENUINE_CONTENT;
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_CORRUPT_BG, false, samples, String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                fClass, metaSummary);
        }
        if (ptsMismatchCount == decoded && decoded > 0) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_PTS_MISMATCH, false, samples, String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                FAIL_CLASS_GENUINE_CONTENT, metaSummary);
        }
        if (visibleCount == 0) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_EMPTY, false, samples, String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                FAIL_CLASS_GENUINE_CONTENT, metaSummary);
        }

        FrameSampleResult last = samples.get(samples.size() - 1);
        if (last.decoded && last.ptsAcceptable && !last.metrics.hasVisibleContent()) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_MISSING_REVEAL, false, samples,
                "LAST_PRE_SCROLL_FRAME_EMPTY: " + String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount + 1,
                FAIL_CLASS_GENUINE_CONTENT, metaSummary);
        }

        boolean fullyEvidenceBacked = decoded == requested
            && exactPts == decoded
            && acceptedPts == decoded
            && calibrated == decoded
            && failedCount == 0;

        FrameSampleResult first = samples.get(0);
        boolean onlyEdgeBlank = samples.size() >= 2
            && blankCount == 1
            && ptsMismatchCount == 0
            && badBgCount == 0
            && first.decoded
            && !first.metrics.hasVisibleContent()
            && visibleCount == samples.size() - 1;
        if (onlyEdgeBlank) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_PASS_EDGE_TRANSIENT, fullyEvidenceBacked, samples,
                "Edge frame " + first.requestedGlobalMs + "ms sparse/blank; subsequent " + visibleCount
                    + " settled frames verified (" + String.join("; ", details) + ")",
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                FAIL_CLASS_NONE, metaSummary);
        }

        if (blankCount >= 2 || (samples.size() >= 3 && visibleCount * 2 < samples.size())) {
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_FAIL_MISSING_REVEAL, false, samples, String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount + blankCount,
                FAIL_CLASS_GENUINE_CONTENT, metaSummary);
        }

        if (ptsMismatchCount > 0) {
            // Partial PTS mismatch means NOT all samples are confirmed — never mark pixelVerified=true.
            return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
                STATUS_PASS_EDGE_TRANSIENT, false, samples,
                "Partial PTS mismatch (" + ptsMismatchCount + "/" + requested + "); " + visibleCount
                    + " accepted frames visible: " + String.join("; ", details),
                requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
                FAIL_CLASS_NONE, metaSummary);
        }

        return new SceneVerificationResult(sceneNumber, partNumber, firstSettledMs, scrollStartMs,
            STATUS_PASS, fullyEvidenceBacked, samples,
            "OK(vis=" + visibleCount + "/" + requested + ",ptsExact=" + exactPts + ",cal=" + calibrated + ")",
            requested, decoded, exactPts, acceptedPts, calibrated, visibleCount, failedCount,
            FAIL_CLASS_NONE, metaSummary);
    }

    /**
     * Detects systematic decoder/verifier color-classification failures across multiple unrelated
     * scenes (e.g., V1022 Moto G96 failure where all 22 scenes in Part 1 reported
     * FAIL_CORRUPT_BACKGROUND with white=0.00-0.01). Halting immediately prevents wasting
     * multiple 2-minute render-part regenerations on a verifier/decoder bug.
     */
    static SystemicFailureDiagnosis detectSystemicVerifierFailure(List<SceneVerificationResult> results) {
        if (results == null || results.isEmpty()) return SystemicFailureDiagnosis.none(0);
        int planeErrors = 0;
        int corruptBg = 0;
        int rangeHintScenes = 0;
        int lowWhiteScenes = 0;
        for (SceneVerificationResult sr : results) {
            if (FAIL_CLASS_PLANE_LAYOUT.equals(sr.failureClass)) {
                planeErrors++;
            }
            if (STATUS_FAIL_CORRUPT_BG.equals(sr.status)) {
                corruptBg++;
                if (sr.suggestsColorRangeMismatch() || FAIL_CLASS_COLOR_RANGE_MISMATCH.equals(sr.failureClass)) {
                    rangeHintScenes++;
                }
                if (sr.hasAbnormallyLowWhiteBg()) {
                    lowWhiteScenes++;
                }
            }
        }
        int total = results.size();
        if (planeErrors >= 1) {
            return new SystemicFailureDiagnosis(true, FAIL_CLASS_PLANE_LAYOUT, planeErrors, total,
                "Decoder plane layout invalid across " + planeErrors + "/" + total + " scene(s)");
        }
        int threshold = total <= 3 ? Math.max(2, total) : SYSTEMIC_MIN_SCENES;
        if (rangeHintScenes >= threshold) {
            return new SystemicFailureDiagnosis(true, FAIL_CLASS_COLOR_RANGE_MISMATCH, rangeHintScenes, total,
                "All-scene pale-neutral/low-white signature (" + rangeHintScenes + "/" + total
                    + " scenes) indicates YUV color-range mismatch — halting before re-rendering parts");
        }
        if (corruptBg >= threshold && lowWhiteScenes >= threshold) {
            return new SystemicFailureDiagnosis(true, FAIL_CLASS_VERIFIER_SYSTEMIC, corruptBg, total,
                "Systematic FAIL_CORRUPT_BACKGROUND with white<=0.05 across " + corruptBg + "/" + total
                    + " unrelated scenes — halting before re-rendering parts");
        }
        return SystemicFailureDiagnosis.none(total);
    }
}

