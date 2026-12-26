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
        if ("V1023".equalsIgnoreCase(eng) || "V1024".equalsIgnoreCase(eng) || "V1025".equalsIgnoreCase(eng)) return true;
        if (finalVid.has("encodedVerification")) return true;
        JSONObject qr = finalVid.optJSONObject("sample3dQualityReport");
        if (qr != null) {
            if (qr.has("encodedVerification")) return true;
            if (Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL.equals(qr.optString("timingBasis"))) return true;
            String qVer = qr.optString("engineVersion");
            if ("V1023".equalsIgnoreCase(qVer)
                || "V1024".equalsIgnoreCase(qVer)
                || "V1025".equalsIgnoreCase(qVer)) return true;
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
            || verifierVer.startsWith("V1025");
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
            meta.put("verificationContractVersion", "V1025");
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
