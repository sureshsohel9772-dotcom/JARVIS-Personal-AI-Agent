package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1023 Hardware Decoder Color Calibration & Reliable Final Video Verification
 * JVM regression suite.
 *
 * NOTE: These are fast pure-Java JVM unit & simulation tests — they do NOT execute Android
 * hardware MediaCodec H.264 decoding/encoding on a physical Moto G96 Android 16 device.
 */
public class Sample4Version1023ColorCalibrationTest {

    private static File resolveProjectRoot() throws Exception {
        File dir = new File(".").getCanonicalFile();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (new File(dir, "index.html").isFile() && new File(dir, "app/build.gradle").isFile()) {
                return dir;
            }
            dir = dir.getParentFile();
        }
        return new File(".").getCanonicalFile();
    }

    @Test
    public void limitedRangeWhiteAndBlackConvertAccuratelyWithoutBreakingFullRange() {
        int[] rgb = new int[3];

        // Reproduce V1022 bug mathematically: treating limited white Y=235 as full-range yields RGB(235,235,235).
        Sample4YuvColorConverter.yuvToRgb(235, 128, 128,
            Sample4YuvColorConverter.RANGE_FULL, Sample4YuvColorConverter.STD_BT601_NTSC, rgb);
        assertEquals(235, rgb[0]);
        assertEquals(235, rgb[1]);
        assertEquals(235, rgb[2]);

        // V1023 fix: limited-range white (Y=235,U=128,V=128) -> RGB(255,255,255) for BOTH BT.601 & BT.709.
        for (int std : new int[]{Sample4YuvColorConverter.STD_BT601_NTSC, Sample4YuvColorConverter.STD_BT709}) {
            Sample4YuvColorConverter.yuvToRgb(235, 128, 128, Sample4YuvColorConverter.RANGE_LIMITED, std, rgb);
            assertEquals("Limited white R std=" + std, 255, rgb[0]);
            assertEquals("Limited white G std=" + std, 255, rgb[1]);
            assertEquals("Limited white B std=" + std, 255, rgb[2]);

            // Limited-range black (Y=16,U=128,V=128) -> RGB(0,0,0).
            Sample4YuvColorConverter.yuvToRgb(16, 128, 128, Sample4YuvColorConverter.RANGE_LIMITED, std, rgb);
            assertEquals("Limited black R std=" + std, 0, rgb[0]);
            assertEquals("Limited black G std=" + std, 0, rgb[1]);
            assertEquals("Limited black B std=" + std, 0, rgb[2]);

            // Full-range white (Y=255) -> RGB(255,255,255) and full-range mid-gray (Y=128) NOT expanded!
            Sample4YuvColorConverter.yuvToRgb(255, 128, 128, Sample4YuvColorConverter.RANGE_FULL, std, rgb);
            assertEquals(255, rgb[0]);
            assertEquals(255, rgb[1]);
            assertEquals(255, rgb[2]);

            Sample4YuvColorConverter.yuvToRgb(0, 128, 128, Sample4YuvColorConverter.RANGE_FULL, std, rgb);
            assertEquals(0, rgb[0]);
            assertEquals(0, rgb[1]);
            assertEquals(0, rgb[2]);

            Sample4YuvColorConverter.yuvToRgb(128, 128, 128, Sample4YuvColorConverter.RANGE_FULL, std, rgb);
            assertTrue("Full-range Y=128 must stay ~128, got " + rgb[0], Math.abs(rgb[0] - 128) <= 1);
        }
    }

    @Test
    public void navyAndCyanBrandColorsRoundTripAcrossBt601Bt709LimitedAndFull() {
        int[] yuv = new int[3];
        int[] rgb = new int[3];
        int[] ranges = {Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.RANGE_FULL};
        int[] stds = {Sample4YuvColorConverter.STD_BT601_NTSC, Sample4YuvColorConverter.STD_BT709};
        for (int range : ranges) {
            for (int std : stds) {
                // Navy #15365B (21, 54, 91)
                Sample4YuvColorConverter.rgbToYuv(0x15, 0x36, 0x5B, range, std, yuv);
                Sample4YuvColorConverter.yuvToRgb(yuv[0], yuv[1], yuv[2], range, std, rgb);
                assertTrue("Navy R err range=" + range + " std=" + std, Math.abs(rgb[0] - 0x15) <= 3);
                assertTrue("Navy G err range=" + range + " std=" + std, Math.abs(rgb[1] - 0x36) <= 3);
                assertTrue("Navy B err range=" + range + " std=" + std, Math.abs(rgb[2] - 0x5B) <= 3);
                Sample4EncodedVisualVerifier.PixelCounter nc = new Sample4EncodedVisualVerifier.PixelCounter();
                Sample4EncodedVisualVerifier.classifyRgb(rgb[0], rgb[1], rgb[2], nc);
                assertEquals("Navy must classify as navy", 1, nc.navy);

                // Cyan #008EAF (0, 142, 175)
                Sample4YuvColorConverter.rgbToYuv(0x00, 0x8E, 0xAF, range, std, yuv);
                Sample4YuvColorConverter.yuvToRgb(yuv[0], yuv[1], yuv[2], range, std, rgb);
                assertTrue("Cyan R err range=" + range + " std=" + std, Math.abs(rgb[0] - 0x00) <= 3);
                assertTrue("Cyan G err range=" + range + " std=" + std, Math.abs(rgb[1] - 0x8E) <= 3);
                assertTrue("Cyan B err range=" + range + " std=" + std, Math.abs(rgb[2] - 0xAF) <= 3);
                Sample4EncodedVisualVerifier.PixelCounter cc = new Sample4EncodedVisualVerifier.PixelCounter();
                Sample4EncodedVisualVerifier.classifyRgb(rgb[0], rgb[1], rgb[2], cc);
                assertEquals("Cyan must classify as cyan", 1, cc.cyan);
            }
        }
    }

    @Test
    public void yuvPlaneAnalyzerHandlesPositionOffsetRowStrideSemiPlanarChromaCropAndRejectsInvalidLayouts() {
        int imgW = 64, imgH = 48; // Padded height (e.g. like 1088 vs 1080)
        int cropW = 64, cropH = 32;
        int yRowStride = 80; // Padded row stride > width
        int uvRowStride = 80; // Semi-planar UV interleaved (pixelStride = 2)
        int yOffset = 128, uvOffset = 64;

        byte[] yData = new byte[yOffset + imgH * yRowStride];
        byte[] uData = new byte[uvOffset + (imgH / 2) * uvRowStride];
        byte[] vData = new byte[uvOffset + (imgH / 2) * uvRowStride];
        // Fill garbage padding rows outside cropRect (must be ignored!).
        Arrays.fill(yData, (byte) 16);
        Arrays.fill(uData, (byte) 128);
        Arrays.fill(vData, (byte) 128);

        int[] yuv = new int[3];
        // Paint limited-range BT.709 white canvas inside crop [0,0,64,32] with a navy+cyan infographic.
        for (int y = 0; y < cropH; y++) {
            for (int x = 0; x < cropW; x++) {
                int r = 255, g = 255, b = 255;
                if (x >= 20 && x <= 44 && (y == 10 || y == 11 || y == 20 || y == 21)) {
                    r = 0x15; g = 0x36; b = 0x5B;
                } else if (x >= 24 && x <= 40 && y >= 13 && y <= 18) {
                    r = 0x00; g = 0x8E; b = 0xAF;
                }
                Sample4YuvColorConverter.rgbToYuv(r, g, b,
                    Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, yuv);
                yData[yOffset + y * yRowStride + x] = (byte) yuv[0];
                if ((x & 1) == 0 && (y & 1) == 0) {
                    int cx = x >> 1, cy = y >> 1;
                    uData[uvOffset + cy * uvRowStride + cx * 2] = (byte) yuv[1];
                    vData[uvOffset + cy * uvRowStride + cx * 2] = (byte) yuv[2];
                }
            }
        }

        // With limited-range BT.709: clean white background + navy + cyan PASSES!
        Sample4YuvColorConverter.YuvAnalysisResult ok = Sample4YuvColorConverter.analyzeYuvPlanes(
            yData, yOffset, yData.length, yRowStride, 1,
            uData, uvOffset, uData.length, uvRowStride, 2,
            vData, uvOffset, vData.length, uvRowStride, 2,
            imgW, imgH, 0, 0, cropW, cropH,
            1, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709
        );
        assertFalse("Valid plane layout must not error: " + ok.layoutError, ok.hasLayoutError());
        assertTrue("Limited-range white bg must pass (got " + ok.metrics.summary() + ")", ok.metrics.hasValidWhiteBackground());
        assertTrue("Sparse navy+cyan must be visible", ok.metrics.hasVisibleContent());
        assertTrue("Average white Y should be ~235, got " + ok.avgWhiteY, Math.abs(ok.avgWhiteY - 235) <= 2);

        // Same limited-range buffer mis-interpreted as full-range reproduces the V1022 bug (white=0.00)!
        Sample4YuvColorConverter.YuvAnalysisResult wrongRange = Sample4YuvColorConverter.analyzeYuvPlanes(
            yData, yOffset, yData.length, yRowStride, 1,
            uData, uvOffset, uData.length, uvRowStride, 2,
            vData, uvOffset, vData.length, uvRowStride, 2,
            imgW, imgH, 0, 0, cropW, cropH,
            1, Sample4YuvColorConverter.RANGE_FULL, Sample4YuvColorConverter.STD_BT601_NTSC
        );
        assertFalse("Mis-applied full range must NOT pass strict white-bg threshold", wrongRange.metrics.hasValidWhiteBackground());
        assertTrue("Must flag pale-neutral color-range mismatch hint", wrongRange.metrics.suggestsColorRangeMismatch());

        // Invalid undersized buffer must explicitly report DECODER_PLANE_LAYOUT_INVALID.
        Sample4YuvColorConverter.YuvAnalysisResult bad = Sample4YuvColorConverter.analyzeYuvPlanes(
            new byte[10], 0, 10, 80, 1,
            new byte[10], 0, 10, 80, 2,
            new byte[10], 0, 10, 80, 2,
            imgW, imgH, 0, 0, cropW, cropH,
            1, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709
        );
        assertTrue(bad.hasLayoutError());
        assertTrue(bad.layoutError.startsWith(Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT));
    }

    @Test
    public void metadataPrecedenceAndContradictionDetectionAreExplicitAndHonest() {
        Sample4YuvColorConverter.ColorMetadata track = Sample4YuvColorConverter.ColorMetadata.explicit(
            Sample4YuvColorConverter.RANGE_FULL, Sample4YuvColorConverter.STD_BT601_NTSC,
            Sample4YuvColorConverter.TRANSFER_SDR_VIDEO, Sample4YuvColorConverter.BASIS_TRACK_FORMAT
        );
        Sample4YuvColorConverter.ColorMetadata decoder = Sample4YuvColorConverter.ColorMetadata.explicit(
            Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709,
            Sample4YuvColorConverter.TRANSFER_SDR_VIDEO, Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT
        );
        Sample4YuvColorConverter.ColorMetadata resolved =
            Sample4YuvColorConverter.resolveEffectiveMetadata(track, decoder, null);
        assertEquals(Sample4YuvColorConverter.RANGE_LIMITED, resolved.range);
        assertEquals(Sample4YuvColorConverter.STD_BT709, resolved.standard);
        assertEquals(Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT, resolved.rangeBasis);
        assertTrue("Track vs decoder disagreement must flag contradiction", resolved.metadataContradiction);
        assertTrue(resolved.isExplicitlyVerified());

        // Missing metadata everywhere must stay explicitly unverified (never silently assumed verified!).
        Sample4YuvColorConverter.ColorMetadata unknown =
            Sample4YuvColorConverter.resolveEffectiveMetadata(null, null, null);
        assertFalse(unknown.isExplicitlyVerified());
        assertEquals(Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED, unknown.rangeBasis);
    }

    @Test
    public void calibrationPatchValidationAndWhiteReferenceInferenceWorkAccurately() {
        assertEquals(Sample4YuvColorConverter.RANGE_LIMITED,
            Sample4YuvColorConverter.inferRangeFromReferenceWhite(235, 128, 128));
        assertEquals(Sample4YuvColorConverter.RANGE_FULL,
            Sample4YuvColorConverter.inferRangeFromReferenceWhite(255, 128, 128));

        int[][] patches = new int[4][3];
        Sample4YuvColorConverter.rgbToYuv(255, 255, 255, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, patches[0]);
        Sample4YuvColorConverter.rgbToYuv(0, 0, 0, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, patches[1]);
        Sample4YuvColorConverter.rgbToYuv(0x15, 0x36, 0x5B, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, patches[2]);
        Sample4YuvColorConverter.rgbToYuv(0x00, 0x8E, 0xAF, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, patches[3]);

        Sample4EncodedVisualVerifier.PixelMetrics sparseOk =
            new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 120, 0.012, 0.005, 0.006, 0.96, 0.96, 0.0);
        assertNull("Valid limited-range patches must PASS",
            AndroidDecoderCalibrator.validateCalibrationPatches(
                patches, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, 0L, 0L, sparseOk));

        // Same limited-range patches decoded as full-range MUST FAIL white patch check!
        String wrongErr = AndroidDecoderCalibrator.validateCalibrationPatches(
            patches, Sample4YuvColorConverter.RANGE_FULL, Sample4YuvColorConverter.STD_BT601_NTSC, 0L, 0L, sparseOk);
        assertNotNull(wrongErr);
        assertTrue("Expected WHITE_PATCH_FAILED, got: " + wrongErr, wrongErr.contains("WHITE_PATCH_FAILED"));

        // Wrong PTS must fail calibration.
        String ptsErr = AndroidDecoderCalibrator.validateCalibrationPatches(
            patches, Sample4YuvColorConverter.RANGE_LIMITED, Sample4YuvColorConverter.STD_BT709, 120L, 0L, sparseOk);
        assertNotNull(ptsErr);
        assertTrue(ptsErr.contains("PTS_MISMATCH"));
    }

    @Test
    public void systemicFailureGuardBlocksReRenderFor22ScenePart1FailureWhileAllowingSingleSceneFailure() {
        // Exact Moto G96 V1022 failure pattern: all 22 scenes fail corrupt background with white<=0.01 and pale neutral high.
        Sample4EncodedVisualVerifier.PixelMetrics rangeBugMetrics =
            new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 1500, 0.15, 0.02, 0.02, 0.01, 0.82, 0.0);
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> all22 = new ArrayList<>();
        for (int s = 1; s <= 22; s++) {
            Sample4EncodedVisualVerifier.FrameSampleResult fs = new Sample4EncodedVisualVerifier.FrameSampleResult(
                s * 5000L, s * 5000L, true, true, rangeBugMetrics, true, false,
                "range=UNKNOWN", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
            );
            all22.add(Sample4EncodedVisualVerifier.evaluateSceneSamples(s, 1, s * 5000L, s * 5000L + 4000L,
                Collections.singletonList(fs)));
        }
        Sample4EncodedVisualVerifier.SystemicFailureDiagnosis diag =
            Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(all22);
        assertTrue("22-scene identical low-white failure must trigger systemic guard", diag.isSystemic);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_COLOR_RANGE_MISMATCH, diag.failureClass);
        assertEquals(22, diag.affectedScenes);

        // Dark-corrupt 22 scenes (even without pale-neutral hint) still halt as VERIFIER_SYSTEMIC_FAILURE.
        Sample4EncodedVisualVerifier.PixelMetrics blackMetrics =
            new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 10_000, 1.0, 1.0, 0.0, 0.0, 0.0, 1.0);
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> allDark = new ArrayList<>();
        for (int s = 1; s <= 4; s++) {
            Sample4EncodedVisualVerifier.FrameSampleResult fs = new Sample4EncodedVisualVerifier.FrameSampleResult(
                s * 5000L, s * 5000L, true, true, blackMetrics, true, true,
                "range=LIMITED", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
            );
            allDark.add(Sample4EncodedVisualVerifier.evaluateSceneSamples(s, 1, s * 5000L, s * 5000L + 4000L,
                Collections.singletonList(fs)));
        }
        Sample4EncodedVisualVerifier.SystemicFailureDiagnosis darkDiag =
            Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(allDark);
        assertTrue(darkDiag.isSystemic);
        assertEquals(Sample4EncodedVisualVerifier.FAIL_CLASS_VERIFIER_SYSTEMIC, darkDiag.failureClass);

        // One single genuinely corrupt scene among healthy scenes must NOT halt as systemic!
        Sample4EncodedVisualVerifier.PixelMetrics goodMetrics =
            new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 400, 0.04, 0.015, 0.012, 0.92, 0.94, 0.0);
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> mixed = new ArrayList<>();
        for (int s = 1; s <= 5; s++) {
            Sample4EncodedVisualVerifier.PixelMetrics m = (s == 3) ? blackMetrics : goodMetrics;
            Sample4EncodedVisualVerifier.FrameSampleResult fs = new Sample4EncodedVisualVerifier.FrameSampleResult(
                s * 5000L, s * 5000L, true, true, m, true, true,
                "range=LIMITED", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
            );
            mixed.add(Sample4EncodedVisualVerifier.evaluateSceneSamples(s, 1, s * 5000L, s * 5000L + 4000L,
                Collections.singletonList(fs)));
        }
        assertFalse("Single corrupt scene must NOT trigger systemic halt",
            Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(mixed).isSystemic);
    }

    @Test
    public void honestSampleCountersPreventPartialPtsOrUncalibratedFramesFromClaimingPixelVerified() {
        Sample4EncodedVisualVerifier.PixelMetrics good =
            new Sample4EncodedVisualVerifier.PixelMetrics(10_000, 400, 0.04, 0.015, 0.012, 0.92, 0.94, 0.0);

        // 1. Partial PTS mismatch -> MUST NOT set pixelVerified=true!
        List<Sample4EncodedVisualVerifier.FrameSampleResult> partialPts = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, good, true, true, "range=LIMITED", "NONE", -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(66_000L, 61_000L, true, false, good, true, true, "range=LIMITED", "NONE", -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(69_200L, 69_200L, true, true, good, true, true, "range=LIMITED", "NONE", -1.0)
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult partialRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, partialPts);
        assertFalse("Partial PTS mismatch must NOT set pixelVerified=true", partialRes.pixelVerified);
        assertEquals(3, partialRes.requestedSamples);
        assertEquals(3, partialRes.decodedSamples);
        assertEquals(3, partialRes.exactPtsConfirmedSamples);
        assertEquals(2, partialRes.acceptedPtsSamples);
        assertEquals(1, partialRes.failedSamples);

        // 2. Uncalibrated color -> MUST NOT set pixelVerified=true!
        List<Sample4EncodedVisualVerifier.FrameSampleResult> uncal = Collections.singletonList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, good, true, false, "range=UNKNOWN", "NONE", -1.0)
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult uncalRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, uncal);
        assertFalse("Uncalibrated color must NOT set pixelVerified=true", uncalRes.pixelVerified);
        assertEquals(0, uncalRes.colorCalibratedSamples);

        // 3. Fully decoded + exact PTS + calibrated -> pixelVerified=true!
        List<Sample4EncodedVisualVerifier.FrameSampleResult> full = Arrays.asList(
            new Sample4EncodedVisualVerifier.FrameSampleResult(63_233L, 63_233L, true, true, good, true, true, "range=LIMITED", "NONE", -1.0),
            new Sample4EncodedVisualVerifier.FrameSampleResult(69_200L, 69_200L, true, true, good, true, true, "range=LIMITED", "NONE", -1.0)
        );
        Sample4EncodedVisualVerifier.SceneVerificationResult fullRes =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(11, 1, 63_233L, 69_240L, full);
        assertTrue(fullRes.pixelVerified);
        assertEquals(Sample4EncodedVisualVerifier.STATUS_PASS, fullRes.status);
        assertEquals(2, fullRes.colorCalibratedSamples);
        assertEquals(0, fullRes.failedSamples);
    }

    @Test
    public void calibrationCacheKeyInvalidatesOnDeviceCodecFormatOrVerifierVersionChange() {
        String base = AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g96 5G", 36, "c2.qti.avc.decoder", 0x7F420888, "V1023_CAL_V1");
        assertNotEquals(base, AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g95 5G", 36, "c2.qti.avc.decoder", 0x7F420888, "V1023_CAL_V1"));
        assertNotEquals(base, AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g96 5G", 35, "c2.qti.avc.decoder", 0x7F420888, "V1023_CAL_V1"));
        assertNotEquals(base, AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g96 5G", 36, "c2.android.avc.decoder", 0x7F420888, "V1023_CAL_V1"));
        assertNotEquals(base, AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g96 5G", 36, "c2.qti.avc.decoder", 19, "V1023_CAL_V1"));
        assertNotEquals(base, AndroidDecoderCalibrator.buildCacheKey("motorola", "moto g96 5G", 36, "c2.qti.avc.decoder", 0x7F420888, "V1024_CAL_V2"));
    }

    @Test
    public void simulated10m15m20mProjectsMapPartsCleanlyAndPreserveV1021CheckpointsAndV1023Contracts() throws Exception {
        for (long totalMs : new long[]{600_000L, 900_000L, 1_200_000L}) {
            int scenes = (int) (totalMs / 5_000L);
            List<Integer> nums = new ArrayList<>();
            List<String> scripts = new ArrayList<>();
            List<Long> durs = new ArrayList<>();
            for (int i = 1; i <= scenes; i++) {
                nums.add(i);
                scripts.add("यह दृश्य " + i + " है।");
                durs.add(5_000L);
            }
            LocalFinalEditPlan plan = LocalFinalEditPlan.createWithExactSegments(nums, scripts, durs, null);
            List<LongVideoExportPlan.Part> parts = LongVideoExportPlan.parts(plan);
            assertTrue("Expected multi-part plan for " + totalMs + "ms", parts.size() >= 4);
            Sample4EncodedVisualVerifier.PartFrameRef s43 = Sample4EncodedVisualVerifier.mapGlobalToPart(212_000L, parts);
            assertTrue(s43.localMs >= 0L && s43.localMs <= (s43.partEndMs - s43.partStartMs));
        }

        // Report JSON & plain text contract.
        Sample4EncodedVisualVerifier.VerificationReport vr = new Sample4EncodedVisualVerifier.VerificationReport(
            Sample4YuvColorConverter.VERIFIER_VERSION,
            Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL,
            133, 133, 5, 0, 0, 1, 0, true,
            Sample4EncodedVisualVerifier.CALIBRATION_PASS,
            Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE,
            false,
            520, 520, 520, 520, 520, 518, 0,
            Collections.singletonList("Calibration PASS")
        );
        JSONObject j = vr.toJson();
        assertEquals("V1023_CAL_V1", j.getString("verifierVersion"));
        assertEquals(Sample4EncodedVisualVerifier.CALIBRATION_PASS, j.getString("calibrationStatus"));
        assertEquals(520, j.getInt("exactPtsConfirmedSamples"));
        assertEquals(520, j.getInt("colorCalibratedSamples"));
        assertTrue(vr.toPlainTextSummary().contains("calibration=DECODER_CALIBRATION_PASS"));

        // Version, checkpoint preservation, exporter hooks & byte-identical HTML sync.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1528, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1528", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        File root = resolveProjectRoot();
        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html files must stay byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1028"));
        assertTrue(assetHtml.contains("ev.calibrationStatus"));
        assertTrue(assetHtml.contains("ev.colorRangeBasis"));

        String exporter = new String(Files.readAllBytes(
            new File(root, "app/src/main/java/com/jarvis/ai/AndroidLocalFinalExporter.java").toPath()),
            StandardCharsets.UTF_8);
        assertTrue("Must preserve V1021 checkpoint key for compatible part reuse",
            exporter.contains("sample4-long-global-v7-1021"));
        assertTrue("Must run mandatory hardware decoder calibration",
            exporter.contains("AndroidDecoderCalibrator.ensureCalibrated"));
        assertTrue("Must guard against systemic failures before re-rendering parts",
            exporter.contains("detectSystemicVerifierFailure"));
    }
}
