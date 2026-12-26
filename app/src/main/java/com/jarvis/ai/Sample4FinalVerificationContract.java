package com.jarvis.ai;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * JARVIS V1024 Unified Step 8 / Step 9 Final Verification Contract.
 *
 * Root causes fixed from V1023 physical-device failure (Moto G96 5G, Android 16):
 * 1. LEGACY_VISUAL_CHECK_MISMATCH: Step 8 (LocalFinalVideoService) wrote
 *    "BLANK_TAIL_NON_FINAL_AND_FINAL_HOLD_VISIBLE_SCENES" while Step 9
 *    (AndroidYouTubeStepExecutor) still demanded the obsolete string
 *    "BLANK_TAIL_EVERY_SCENE_AND_EARLY_MID_LATE_VISIBLE_SCENES".
 * 2. ENCODED_REPORT_MISSING: Sample4QualityReport copy-builders dropped
 *    `encodedVerificationReport` and `preflightReport` when called after
 *    withEncodedVerificationReport(), leaving only `timingBasis=ENCODED_PIXEL_VERIFIED`.
 *
 * This single contract governs BOTH Step 8 metadata generation and Step 9 validation,
 * supports V1023/V1024 structured encoded pixel evidence plus compatible legacy metadata,
 * and distinguishes exact failure causes instead of emitting generic errors.
 */
final class Sample4FinalVerificationContract {

    // Canonical encodedVisualCheck contract constants shared by Step 8 and Step 9.
    static final String VISUAL_CHECK_CURRENT = "BLANK_TAIL_NON_FINAL_AND_FINAL_HOLD_VISIBLE_SCENES";
    static final String VISUAL_CHECK_LEGACY_V13_V17 = "BLANK_TAIL_EVERY_SCENE_AND_EARLY_MID_LATE_VISIBLE_SCENES";
    static final String VISUAL_CHECK_LEGACY_V9_V12 = "BLANK_START_END_AND_EARLY_MID_LATE_VISIBLE_SCENES";
    static final String VISUAL_CHECK_LEGACY_OLD = "BLANK_START_END_AND_VISIBLE_SCENES";

    // Precise V1024 diagnostic codes.
    static final String CODE_OK = "OK";
    static final String CODE_LEGACY_VISUAL_CHECK_MISMATCH = "LEGACY_VISUAL_CHECK_MISMATCH";
    static final String CODE_TEXT_EVIDENCE_INVALID = "TEXT_EVIDENCE_INVALID";
    static final String CODE_ENCODED_REPORT_MISSING = "ENCODED_REPORT_MISSING";
    static final String CODE_ENCODED_REPORT_INCOMPLETE = "ENCODED_REPORT_INCOMPLETE";
    static final String CODE_INPUT_SIGNATURE_MISMATCH = "INPUT_SIGNATURE_MISMATCH";
    static final String CODE_FINAL_MP4_HASH_MISMATCH = "FINAL_MP4_HASH_MISMATCH";
    static final String CODE_GALLERY_PUBLISH_FAILED = "GALLERY_PUBLISH_FAILED";
    static final String CODE_SOURCE_ARTWORK_CHANGED = "SOURCE_ARTWORK_CHANGED";
    static final String CODE_SCENE_ORDER_INVALID = "SCENE_ORDER_INVALID";
    static final String CODE_METADATA_INVALID = "SAMPLE_4_METADATA_VERIFICATION_FAILED";

    /** Structured evaluation outcome for a candidate encodedVerification JSON report. */
    static final class ReportCheck {
        final boolean valid;
        final String code;
        final String detail;
        final JSONObject report;

        ReportCheck(boolean valid, String code, String detail, JSONObject report) {
            this.valid = valid;
            this.code = code == null ? CODE_ENCODED_REPORT_MISSING : code;
            this.detail = detail == null ? "" : detail;
            this.report = report;
        }
    }

    /** Unified contract verdict for Step 9 visual & structured report validation. */
    static final class VisualContractVerdict {
        final boolean valid;
        final boolean needsReverifyExistingMp4;
        final boolean needsMetadataMigration;
        final String errorCode;
        final String detail;
        final JSONObject validatedReport;

        VisualContractVerdict(boolean valid, boolean needsReverifyExistingMp4, boolean needsMetadataMigration,
                              String errorCode, String detail, JSONObject validatedReport) {
            this.valid = valid;
            this.needsReverifyExistingMp4 = needsReverifyExistingMp4;
            this.needsMetadataMigration = needsMetadataMigration;
            this.errorCode = errorCode == null ? CODE_OK : errorCode;
            this.detail = detail == null ? "" : detail;
            this.validatedReport = validatedReport;
        }
    }

    private Sample4FinalVerificationContract() {}

    /** Canonical encodedVisualCheck value written by Step 8 for native modes. */
    static String canonicalVisualCheck(boolean nativePages) {
        return nativePages ? VISUAL_CHECK_CURRENT : "NOT_RUN";
    }

    /** Checks whether a persisted encodedVisualCheck string satisfies the renderMode contract. */
    static boolean isVisualCheckCompatible(String renderMode, String actualVisualCheck) {
        if (actualVisualCheck == null || actualVisualCheck.isEmpty() || "NOT_RUN".equals(actualVisualCheck)) {
            return false;
        }
        if (Sample4PagePlan.MODE.equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V16".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V15".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V14".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V13".equals(renderMode)) {
            return VISUAL_CHECK_CURRENT.equals(actualVisualCheck)
                || VISUAL_CHECK_LEGACY_V13_V17.equals(actualVisualCheck);
        }
        if ("SAMPLE4_NATIVE_SKETCH_V12".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V11".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V10".equals(renderMode)
            || "SAMPLE4_NATIVE_SKETCH_V9".equals(renderMode)) {
            return VISUAL_CHECK_LEGACY_V9_V12.equals(actualVisualCheck)
                || VISUAL_CHECK_CURRENT.equals(actualVisualCheck);
        }
        return VISUAL_CHECK_LEGACY_OLD.equals(actualVisualCheck)
            || VISUAL_CHECK_CURRENT.equals(actualVisualCheck);
    }

    /** Extracts the structured encodedVerification report from top-level or nested qualityReport. */
    static JSONObject extractEncodedVerificationReport(JSONObject finalVid) {
        if (finalVid == null) return null;
        JSONObject top = finalVid.optJSONObject("encodedVerification");
        if (top != null && top.length() > 0) return top;
        JSONObject qr = finalVid.optJSONObject("sample3dQualityReport");
        if (qr != null) {
            JSONObject nested = qr.optJSONObject("encodedVerification");
            if (nested != null && nested.length() > 0) return nested;
        }
        return null;
    }

    /** True when metadata represents a V1023+ export expected to carry calibrated structured evidence. */
    static boolean requiresStructuredEvidence(JSONObject finalVid) {
        if (finalVid == null) return false;
        if (finalVid.optInt("engineVersionCode", 0) >= 1023) return true;
        String eng = finalVid.optString("engineVersion", "");
        if ("V1023".equalsIgnoreCase(eng) || "V1024".equalsIgnoreCase(eng)
            || "V1025".equalsIgnoreCase(eng) || "V1026".equalsIgnoreCase(eng)
            || "V1027".equalsIgnoreCase(eng) || "V1028".equalsIgnoreCase(eng)) return true;
        if (finalVid.has("encodedVerification")) return true;
        JSONObject qr = finalVid.optJSONObject("sample3dQualityReport");
        if (qr != null) {
            if (qr.has("encodedVerification")) return true;
            if (Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL.equals(qr.optString("timingBasis"))) return true;
            String qVer = qr.optString("engineVersion");
            if ("V1023".equalsIgnoreCase(qVer)
                || "V1024".equalsIgnoreCase(qVer)
                || "V1025".equalsIgnoreCase(qVer)
                || "V1026".equalsIgnoreCase(qVer)
                || "V1027".equalsIgnoreCase(qVer)
                || "V1028".equalsIgnoreCase(qVer)) return true;
        }
        return false;
    }

    /** Validates structured encoded pixel verification report strictly — never trusts a label alone. */
    static ReportCheck validateEncodedReport(JSONObject report, int expectedSceneCount) {
        if (report == null || report.length() == 0) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_MISSING,
                "Structured encodedVerification report missing from metadata", null);
        }
        if (expectedSceneCount <= 0) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "Expected scene count invalid (" + expectedSceneCount + ")", report);
        }
        if (!report.optBoolean("finalMp4Verified", false)) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "finalMp4Verified is false", report);
        }
        int unresolved = report.optInt("remainingUnresolvedErrors", -1);
        if (unresolved != 0) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "remainingUnresolvedErrors=" + unresolved + " (expected 0)", report);
        }
        if (report.optBoolean("systemicFailureDetected", false)) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "systemicFailureDetected=true (" + report.optString("failureClass", "UNKNOWN") + ")", report);
        }
        String failureClass = report.optString("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);
        if (!failureClass.isEmpty() && !Sample4EncodedVisualVerifier.FAIL_CLASS_NONE.equals(failureClass)) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "failureClass=" + failureClass, report);
        }
        int totalValidated = report.optInt("totalScenesValidated", 0);
        int pixelVerified = report.optInt("encodedPixelVerifiedScenes", 0);
        if (totalValidated != expectedSceneCount || pixelVerified != expectedSceneCount) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "Scene coverage incomplete: validated=" + totalValidated
                    + " pixelVerified=" + pixelVerified + " expected=" + expectedSceneCount, report);
        }
        String basis = report.optString("timingBasis", "");
        if (!Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL.equals(basis)) {
            return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                "timingBasis=" + basis + " (expected ENCODED_PIXEL_VERIFIED)", report);
        }
        String verifierVer = report.optString("verifierVersion", "");
        boolean strictCalibrated = verifierVer.startsWith("V1023")
            || verifierVer.startsWith("V1024")
            || verifierVer.startsWith("V1025")
            || verifierVer.startsWith("V1026")
            || verifierVer.startsWith("V1027")
            || verifierVer.startsWith("V1028");
        if (strictCalibrated) {
            String cal = report.optString("calibrationStatus", "");
            if (!Sample4EncodedVisualVerifier.CALIBRATION_PASS.equals(cal)) {
                return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                    "calibrationStatus=" + cal + " (expected DECODER_CALIBRATION_PASS)", report);
            }
            int decoded = report.optInt("decodedSamples", 0);
            int exactPts = report.optInt("exactPtsConfirmedSamples", 0);
            int acceptedPts = report.optInt("acceptedPtsSamples", 0);
            int calibrated = report.optInt("colorCalibratedSamples", 0);
            int failed = report.optInt("failedSamples", -1);
            if (decoded <= 0 || exactPts != decoded || acceptedPts != decoded
                || calibrated != decoded || failed != 0) {
                return new ReportCheck(false, CODE_ENCODED_REPORT_INCOMPLETE,
                    "Decoded evidence incomplete: decoded=" + decoded
                        + " exactPts=" + exactPts + " acceptedPts=" + acceptedPts
                        + " colorCalibrated=" + calibrated + " failed=" + failed, report);
            }
        }
        return new ReportCheck(true, CODE_OK,
            "OK(" + pixelVerified + "/" + totalValidated + " " + basis + ")", report);
    }

    /** Validates scene IDs & contiguous order 1..expectedCount across workflow artifacts. */
    static boolean validateSceneOrder(JSONObject artifacts, int expectedCount) {
        if (artifacts == null || expectedCount <= 0) return false;
        JSONArray scenes = artifacts.optJSONArray("scenes");
        if (scenes == null || scenes.length() != expectedCount) return false;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject row = scenes.optJSONObject(i);
            if (row == null || row.optInt("sceneNumber", -1) != i + 1) return false;
        }
        return true;
    }

    /**
     * Full unified visual + text + structured encoded report contract evaluation for Step 9.
     * Never silently accepts invalid text evidence or corrupt metadata.
     * When the existing V1023 MP4 is valid except its structured report was dropped/incomplete,
     * sets `needsReverifyExistingMp4 = true` so Step 9 re-verifies the MP4 WITHOUT re-encoding.
     */
    static VisualContractVerdict evaluateVisualContract(JSONObject finalVid,
                                                        boolean textVerified,
                                                        int expectedSceneCount) {
        if (finalVid == null) {
            return new VisualContractVerdict(false, false, false, CODE_METADATA_INVALID,
                "finalExportedVideo metadata missing", null);
        }
        if (!textVerified) {
            return new VisualContractVerdict(false, false, false, CODE_TEXT_EVIDENCE_INVALID,
                "Native Hindi text/OCR/artwork evidence invalid (visualTextSource="
                    + finalVid.optString("visualTextSource") + ", artworkTextCheck="
                    + finalVid.optString("artworkTextCheck") + ")", null);
        }

        String mode = finalVid.optString("renderMode", "");
        String visualCheck = finalVid.optString("encodedVisualCheck", "");
        boolean visualStringOk = isVisualCheckCompatible(mode, visualCheck);
        boolean needsMigration = VISUAL_CHECK_LEGACY_V13_V17.equals(visualCheck)
            || !finalVid.has("encodedVerification");

        JSONObject report = extractEncodedVerificationReport(finalVid);
        boolean structuredRequired = requiresStructuredEvidence(finalVid);

        if (report != null) {
            ReportCheck rc = validateEncodedReport(report, expectedSceneCount);
            if (!rc.valid) {
                // Report exists but is incomplete: re-verify the existing MP4 without re-rendering!
                return new VisualContractVerdict(false, true, false, rc.code, rc.detail, report);
            }
            // Valid structured calibrated pixel verification report overrides obsolete legacy string mismatch.
            boolean migrateVisual = !VISUAL_CHECK_CURRENT.equals(visualCheck) || needsMigration;
            return new VisualContractVerdict(true, false, migrateVisual, CODE_OK,
                "Structured encoded verification valid (" + rc.detail + ")", report);
        }

        if (structuredRequired) {
            // V1023 bug: `sample3dQualityReport.encodedVerification` was dropped by withSyncAndAlignmentMetrics().
            // Signal Step 9 to re-verify the existing MP4 directly without re-encoding!
            return new VisualContractVerdict(false, true, false, CODE_ENCODED_REPORT_MISSING,
                "V1023+ structured encodedVerification report missing (existing MP4 can be re-verified without re-render)", null);
        }

        if (!visualStringOk) {
            return new VisualContractVerdict(false, true, false, CODE_LEGACY_VISUAL_CHECK_MISMATCH,
                "encodedVisualCheck='" + visualCheck + "' does not match renderMode='" + mode + "'", null);
        }

        // Pre-V1023 legacy verified export with valid text evidence + compatible encodedVisualCheck.
        return new VisualContractVerdict(true, false, needsMigration, CODE_OK,
            "Legacy visual check compatible (" + visualCheck + ")", null);
    }

    /** Copies the verified structured report and canonical contract fields into metadata without touching the MP4. */
    static void applyVerifiedContractMigration(JSONObject meta, JSONObject validatedReport, String mode) {
        if (meta == null) return;
        try {
            if (Sample4PagePlan.isNativeMode(mode)) {
                String current = meta.optString("encodedVisualCheck", "");
                if (!VISUAL_CHECK_CURRENT.equals(current)) {
                    if (!current.isEmpty()) meta.put("legacyEncodedVisualCheck", current);
                    meta.put("encodedVisualCheck", VISUAL_CHECK_CURRENT);
                }
            }
            if (validatedReport != null && validatedReport.length() > 0) {
                meta.put("encodedVerification", new JSONObject(validatedReport.toString()));
                JSONObject qr = meta.optJSONObject("sample3dQualityReport");
                if (qr != null) {
                    qr.put("encodedVerification", new JSONObject(validatedReport.toString()));
                    meta.put("sample3dQualityReport", qr);
                }
            }
            meta.put("verificationContractVersion", "V1028");
        } catch (Exception ignored) {}
    }

    static final int LEGACY_TIMELINE_MAX_AUTO_RECOVERY_ATTEMPTS = 2;
    static final String RECOVERY_ACTION_NONE = "NONE";
    static final String RECOVERY_ACTION_REPAIR_GENUINE_DEFECT = "REPAIR_GENUINE_DEFECT";
    static final String RECOVERY_ACTION_REGEN_UNRESOLVED_LEGACY_PARTS = "REGEN_UNRESOLVED_LEGACY_PARTS";
    static final String RECOVERY_ACTION_HALT_SYSTEMIC = "HALT_SYSTEMIC";

    /**
     * V1026 bounded automatic recovery classifier:
     * - Returns `HALT_SYSTEMIC` on any decoder/color-range/plane-layout/systemic fault.
     * - Returns `REPAIR_GENUINE_DEFECT` when every failed scene is confirmed genuine/delayed reveal.
     * - Returns `REGEN_UNRESOLVED_LEGACY_PARTS` when legacy trace migration still leaves
     *   TIMING_PLAN_MISMATCH on a non-authoritative timeline so Step 9 regenerates ONLY the
     *   affected render parts instead of looping forever.
     */
    static String classifyRecoveryAction(JSONObject report) {
        if (report == null) return RECOVERY_ACTION_NONE;
        if (report.optBoolean("systemicFailureDetected", false)) {
            return RECOVERY_ACTION_HALT_SYSTEMIC;
        }
        String topClass = report.optString("failureClass", "");
        if (Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_COLOR_RANGE_MISMATCH.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC.equals(topClass)) {
            return RECOVERY_ACTION_HALT_SYSTEMIC;
        }
        JSONArray fs = report.optJSONArray("failedScenes");
        if (fs == null || fs.length() == 0) return RECOVERY_ACTION_NONE;
        if (extractAffectedParts(report).isEmpty()) return RECOVERY_ACTION_NONE;

        String tlSrc = report.optString("timelineSource", Sample4AuthoritativeTimeline.SOURCE_MISSING);
        boolean hasLegacyMismatch = false;
        for (int i = 0; i < fs.length(); i++) {
            JSONObject row = fs.optJSONObject(i);
            if (row == null) return RECOVERY_ACTION_HALT_SYSTEMIC;
            String fc = row.optString("failureClass", "");
            if (Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION.equals(fc)
                || Sample4EncodedVisualVerifier.FAIL_CLASS_COLOR_RANGE_MISMATCH.equals(fc)
                || Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT.equals(fc)
                || Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC.equals(fc)) {
                return RECOVERY_ACTION_HALT_SYSTEMIC;
            }
            if (!Sample4EncodedVisualVerifier.isAutoResolvableByV1026PartRegen(fc, tlSrc)) {
                return RECOVERY_ACTION_NONE;
            }
            if (Sample4EncodedVisualVerifier.FAIL_CLASS_TIMING_PLAN_MISMATCH.equals(fc)) {
                hasLegacyMismatch = true;
            }
        }
        return hasLegacyMismatch ? RECOVERY_ACTION_REGEN_UNRESOLVED_LEGACY_PARTS : RECOVERY_ACTION_REPAIR_GENUINE_DEFECT;
    }

    static boolean canAutoResolveBySelectiveRegen(JSONObject report) {
        String action = classifyRecoveryAction(report);
        return RECOVERY_ACTION_REPAIR_GENUINE_DEFECT.equals(action)
            || RECOVERY_ACTION_REGEN_UNRESOLVED_LEGACY_PARTS.equals(action);
    }

    // V1027 Step 9 re-verification routing outcomes — eliminates false STEP9_REVERIFY_FAILED_NONE.
    static final String REVERIFY_VERIFIED = "VERIFIED";
    static final String REVERIFY_EVIDENCE_INCOMPLETE = "EVIDENCE_INCOMPLETE";
    static final String REVERIFY_RETRYABLE_RECOVERY = "RETRYABLE_RECOVERY";
    static final String REVERIFY_HALT_SYSTEMIC = "HALT_SYSTEMIC";
    static final String REVERIFY_FAILED_WITH_REASON = "FAILED_WITH_REASON";

    static final class ReverifyDecision {
        final String status;
        final String code;
        final String recoveryAction;
        final String detail;
        final boolean normalizedPassFlag;

        ReverifyDecision(String status, String code, String recoveryAction, String detail, boolean normalizedPassFlag) {
            this.status = status == null ? REVERIFY_FAILED_WITH_REASON : status;
            this.code = (code == null || code.isEmpty() || Sample4EncodedVisualVerifier.FAIL_CLASS_NONE.equals(code))
                ? (REVERIFY_VERIFIED.equals(this.status) ? CODE_OK : CODE_ENCODED_REPORT_INCOMPLETE)
                : code;
            this.recoveryAction = recoveryAction == null ? RECOVERY_ACTION_NONE : recoveryAction;
            this.detail = detail == null ? "" : detail;
            this.normalizedPassFlag = normalizedPassFlag;
        }

        boolean isVerified() {
            return REVERIFY_VERIFIED.equals(status);
        }
    }

    /**
     * V1027 single authoritative Step 9 re-verification decision router.
     * - Returns VERIFIED iff ALL mandatory pixel, PTS, calibration, coverage, and error checks genuinely pass
     *   (normalizing a stale finalMp4Verified=false flag ONLY when every underlying counter is 100% clean).
     * - Returns EVIDENCE_INCOMPLETE with explicit sample/scene gap counts when failedScenes==0 but
     *   encodedPixelVerifiedScenes < expectedSceneCount (never reports NONE!).
     * - Never fabricates PASS and never triggers blind re-rendering on incomplete decoder evidence.
     */
    static ReverifyDecision evaluateStep9ReverifyDecision(JSONObject report, int expectedSceneCount) {
        if (report == null || report.length() == 0) {
            return new ReverifyDecision(REVERIFY_FAILED_WITH_REASON, CODE_ENCODED_REPORT_MISSING,
                RECOVERY_ACTION_NONE, "Re-verification report missing or empty", false);
        }
        if (expectedSceneCount <= 0) {
            return new ReverifyDecision(REVERIFY_FAILED_WITH_REASON, CODE_ENCODED_REPORT_INCOMPLETE,
                RECOVERY_ACTION_NONE, "Expected scene count invalid (" + expectedSceneCount + ")", false);
        }
        if (report.optBoolean("systemicFailureDetected", false)) {
            String sc = nonNoneCode(report.optString("failureClass", ""),
                Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC);
            return new ReverifyDecision(REVERIFY_HALT_SYSTEMIC, sc, RECOVERY_ACTION_HALT_SYSTEMIC,
                "Systemic verification failure detected (" + sc + ")", false);
        }
        String topClass = report.optString("failureClass", "");
        if (Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_COLOR_RANGE_MISMATCH.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT.equals(topClass)
            || Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC.equals(topClass)) {
            return new ReverifyDecision(REVERIFY_HALT_SYSTEMIC, topClass, RECOVERY_ACTION_HALT_SYSTEMIC,
                "Systemic decoder/color/plane fault (" + topClass + ")", false);
        }

        int totalValidated = report.optInt("totalScenesValidated", 0);
        int pixelVerified = report.optInt("encodedPixelVerifiedScenes", 0);
        int failedSceneCount = report.optInt("failedSceneCount",
            report.optJSONArray("failedScenes") != null ? report.optJSONArray("failedScenes").length() : 0);
        int unresolved = report.optInt("remainingUnresolvedErrors", -1);
        int evidenceGapCount = report.optInt("evidenceGapCount",
            report.optJSONArray("evidenceGapScenes") != null ? report.optJSONArray("evidenceGapScenes").length() : 0);
        String cal = report.optString("calibrationStatus", "");
        int decoded = report.optInt("decodedSamples", 0);
        int exactPts = report.optInt("exactPtsConfirmedSamples", 0);
        int acceptedPts = report.optInt("acceptedPtsSamples", 0);
        int calibrated = report.optInt("colorCalibratedSamples", 0);
        int failedSamples = report.optInt("failedSamples", -1);
        boolean noFailClass = topClass.isEmpty() || Sample4EncodedVisualVerifier.FAIL_CLASS_NONE.equals(topClass);

        boolean allCoreChecksClean =
            totalValidated == expectedSceneCount
                && pixelVerified == expectedSceneCount
                && failedSceneCount == 0
                && unresolved == 0
                && evidenceGapCount == 0
                && noFailClass
                && Sample4EncodedVisualVerifier.CALIBRATION_PASS.equals(cal)
                && decoded > 0
                && exactPts == decoded
                && acceptedPts == decoded
                && calibrated == decoded
                && failedSamples == 0;

        if (allCoreChecksClean) {
            boolean flagWasFalse = !report.optBoolean("finalMp4Verified", false)
                || !Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL.equals(report.optString("timingBasis", ""));
            return new ReverifyDecision(
                REVERIFY_VERIFIED, CODE_OK, RECOVERY_ACTION_NONE,
                "All " + pixelVerified + "/" + expectedSceneCount + " scenes verified ("
                    + "decoded=" + decoded + ", exactPts=" + exactPts + ", cal=" + calibrated
                    + ", timeline=" + report.optString("timelineSource", "UNKNOWN") + ")",
                flagWasFalse
            );
        }

        // Never mask missing/failed decoder calibration behind a generic finalMp4Verified=false message.
        if (!Sample4EncodedVisualVerifier.CALIBRATION_PASS.equals(cal)
            && (failedSceneCount == 0 || !cal.isEmpty())) {
            return new ReverifyDecision(
                REVERIFY_HALT_SYSTEMIC,
                Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION,
                RECOVERY_ACTION_HALT_SYSTEMIC,
                "calibrationStatus=" + (cal.isEmpty() ? "MISSING" : cal)
                    + " (expected " + Sample4EncodedVisualVerifier.CALIBRATION_PASS + ")"
                    + ", validated=" + totalValidated + "/" + expectedSceneCount
                    + ", pixelVerified=" + pixelVerified + "/" + expectedSceneCount,
                false
            );
        }

        // Exact Moto G96 V1026 scenario: 0 failed scenes, 0 unresolved, failureClass=NONE, but incomplete pixel/sample evidence.
        if (failedSceneCount == 0 && (unresolved == 0 || unresolved < 0)
            && (pixelVerified < expectedSceneCount
                || evidenceGapCount > 0
                || exactPts != decoded
                || acceptedPts != decoded
                || calibrated != decoded
                || failedSamples > 0
                || decoded <= 0)) {
            String gapDetail = "Incomplete encoded sample evidence: pixelVerified=" + pixelVerified + "/" + expectedSceneCount
                + ", validated=" + totalValidated + "/" + expectedSceneCount
                + ", evidenceGapScenes=" + evidenceGapCount
                + ", decoded=" + decoded + ", exactPts=" + exactPts
                + ", acceptedPts=" + acceptedPts + ", colorCalibrated=" + calibrated
                + ", failedSamples=" + failedSamples
                + ", cal=" + (cal.isEmpty() ? "MISSING" : cal)
                + ", timeline=" + report.optString("timelineSource", "UNKNOWN");
            return new ReverifyDecision(
                REVERIFY_EVIDENCE_INCOMPLETE,
                Sample4EncodedVisualVerifier.FAIL_CLASS_EVIDENCE_INCOMPLETE,
                RECOVERY_ACTION_NONE,
                gapDetail,
                false
            );
        }

        String recoveryAction = classifyRecoveryAction(report);
        if (RECOVERY_ACTION_HALT_SYSTEMIC.equals(recoveryAction)) {
            String code = nonNoneCode(topClass, Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC);
            return new ReverifyDecision(REVERIFY_HALT_SYSTEMIC, code, recoveryAction,
                "Systemic failure across failed scenes: " + summarizeFailedScenes(report), false);
        }
        if (RECOVERY_ACTION_REPAIR_GENUINE_DEFECT.equals(recoveryAction)
            || RECOVERY_ACTION_REGEN_UNRESOLVED_LEGACY_PARTS.equals(recoveryAction)) {
            String code = nonNoneCode(topClass, CODE_ENCODED_REPORT_INCOMPLETE);
            return new ReverifyDecision(REVERIFY_RETRYABLE_RECOVERY, code, recoveryAction,
                failedSceneCount + " failed scene(s), parts=" + extractAffectedParts(report)
                    + ": " + summarizeFailedScenes(report), false);
        }

        String code = nonNoneCode(topClass, CODE_ENCODED_REPORT_INCOMPLETE);
        ReportCheck rc = validateEncodedReport(report, expectedSceneCount);
        return new ReverifyDecision(
            REVERIFY_FAILED_WITH_REASON,
            code,
            RECOVERY_ACTION_NONE,
            rc.detail + " (validated=" + totalValidated + "/" + expectedSceneCount
                + ", pixelVerified=" + pixelVerified + ", failed=" + failedSceneCount
                + ", unresolved=" + unresolved + ")",
            false
        );
    }

    private static String nonNoneCode(String candidate, String fallback) {
        if (candidate != null && !candidate.isEmpty()
            && !Sample4EncodedVisualVerifier.FAIL_CLASS_NONE.equals(candidate)) {
            return candidate;
        }
        return fallback;
    }

    /**
     * Archives an older verification report (e.g. V1023 PASS) into `historicalVerificationReports[]`
     * before replacing top-level verification state with current V1026 evidence so stale PASS
     * summaries are never shown as current.
     */
    static void archiveHistoricalVerificationReport(JSONObject meta, JSONObject currentReportToReplace,
                                                    String supersededByVersion, String reason) {
        if (meta == null) return;
        try {
            JSONObject prior = meta.optJSONObject("encodedVerification");
            if (prior == null || prior.length() == 0) {
                JSONObject qr = meta.optJSONObject("sample3dQualityReport");
                prior = qr != null ? qr.optJSONObject("encodedVerification") : null;
            }
            if (prior == null || prior.length() == 0) return;
            String priorVer = prior.optString("verifierVersion", meta.optString("engineVersion", "LEGACY"));
            String priorBasis = prior.optString("timingBasis", "");
            int priorVerified = prior.optInt("encodedPixelVerifiedScenes", -1);
            int priorTotal = prior.optInt("totalScenesValidated", -1);
            int priorUnresolved = prior.optInt("remainingUnresolvedErrors", -1);
            boolean priorFinal = prior.optBoolean("finalMp4Verified", false);

            JSONObject entry = new JSONObject();
            entry.put("engineVersion", meta.optString("engineVersion", "LEGACY"));
            entry.put("verifierVersion", priorVer);
            entry.put("timingBasis", priorBasis);
            entry.put("totalScenesValidated", priorTotal);
            entry.put("encodedPixelVerifiedScenes", priorVerified);
            entry.put("remainingUnresolvedErrors", priorUnresolved);
            entry.put("finalMp4Verified", priorFinal);
            entry.put("calibrationStatus", prior.optString("calibrationStatus", ""));
            entry.put("mp4Sha256", meta.optString("sha256", ""));
            entry.put("supersededBy", supersededByVersion != null ? supersededByVersion : JarvisVersionInfo.ENGINE_VERSION);
            entry.put("supersededReason", reason != null ? reason : "REPLACED_BY_CURRENT_VERIFICATION");
            entry.put("supersededAtMs", System.currentTimeMillis());

            JSONArray history = meta.optJSONArray("historicalVerificationReports");
            if (history == null) history = new JSONArray();
            // Avoid duplicating identical archived snapshots across consecutive runs.
            boolean dup = false;
            if (history.length() > 0) {
                JSONObject last = history.optJSONObject(history.length() - 1);
                if (last != null
                    && priorVer.equals(last.optString("verifierVersion"))
                    && priorVerified == last.optInt("encodedPixelVerifiedScenes", -2)
                    && priorUnresolved == last.optInt("remainingUnresolvedErrors", -2)
                    && priorFinal == last.optBoolean("finalMp4Verified", !priorFinal)
                    && meta.optString("sha256", "").equals(last.optString("mp4Sha256"))) {
                    dup = true;
                }
            }
            if (!dup) {
                history.put(entry);
                while (history.length() > 6) history.remove(0);
                meta.put("historicalVerificationReports", history);
            }
            if (currentReportToReplace != null && currentReportToReplace.length() > 0) {
                meta.put("encodedVerification", new JSONObject(currentReportToReplace.toString()));
                meta.put("currentVerificationEngine", JarvisVersionInfo.ENGINE_VERSION);
                meta.put("currentVerificationAtMs", System.currentTimeMillis());
                JSONObject qr = meta.optJSONObject("sample3dQualityReport");
                if (qr != null) {
                    qr.put("encodedVerification", new JSONObject(currentReportToReplace.toString()));
                    qr.put("supersededEngineVersion", meta.optString("engineVersion", "LEGACY"));
                    meta.put("sample3dQualityReport", qr);
                }
            }
        } catch (Exception ignored) {}
    }

    /** Extracts sorted unique affected render-part numbers from a V1025 verification report JSON. */
    static java.util.List<Integer> extractAffectedParts(JSONObject report) {
        java.util.TreeSet<Integer> parts = new java.util.TreeSet<>();
        if (report == null) return new java.util.ArrayList<>();
        JSONArray pArr = report.optJSONArray("affectedParts");
        if (pArr != null) {
            for (int i = 0; i < pArr.length(); i++) {
                int p = pArr.optInt(i, -1);
                if (p > 0) parts.add(p);
            }
        }
        if (parts.isEmpty()) {
            JSONArray fs = report.optJSONArray("failedScenes");
            if (fs != null) {
                for (int i = 0; i < fs.length(); i++) {
                    JSONObject row = fs.optJSONObject(i);
                    if (row != null) {
                        int p = row.optInt("partNumber", -1);
                        if (p > 0) parts.add(p);
                    }
                }
            }
        }
        return new java.util.ArrayList<>(parts);
    }

    /**
     * Returns true iff a failed verification report contains one or more failed scenes and
     * EVERY failure is a genuine content or delayed-reveal defect eligible for selective part repair
     * (never triggers re-render on systemic decoder faults or unconfirmed timing-plan mismatches).
     */
    static boolean allFailuresRecoverable(JSONObject report) {
        if (report == null) return false;
        if (report.optBoolean("systemicFailureDetected", false)) return false;
        JSONArray fs = report.optJSONArray("failedScenes");
        if (fs == null || fs.length() == 0) return false;
        for (int i = 0; i < fs.length(); i++) {
            JSONObject row = fs.optJSONObject(i);
            if (row == null) return false;
            if (!Sample4EncodedVisualVerifier.isRecoverableByPartRepair(row.optString("failureClass", ""))) {
                return false;
            }
        }
        return !extractAffectedParts(report).isEmpty();
    }

    /** Formats a compact multi-scene diagnostic listing all failed scenes, parts, and exact-PTS onsets. */
    static String summarizeFailedScenes(JSONObject report) {
        if (report == null) return "NONE";
        JSONArray fs = report.optJSONArray("failedScenes");
        if (fs == null || fs.length() == 0) {
            return report.optString("failureClass", "NONE");
        }
        StringBuilder sb = new StringBuilder();
        int cap = Math.min(fs.length(), 12);
        for (int i = 0; i < cap; i++) {
            JSONObject row = fs.optJSONObject(i);
            if (row == null) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append("S").append(row.optInt("sceneNumber", -1))
                .append("(P").append(row.optInt("partNumber", -1))
                .append(",").append(row.optString("failureClass", "UNKNOWN"))
                .append(",onset=").append(row.optLong("actualOnsetMs", -1L)).append("ms)");
        }
        if (fs.length() > cap) {
            sb.append("; +").append(fs.length() - cap).append(" more");
        }
        return sb.toString();
    }
}
