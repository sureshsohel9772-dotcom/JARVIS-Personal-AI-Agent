package com.jarvis.ai;

import android.content.Context;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;
import android.os.SystemClock;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * JARVIS V1023 Mandatory Hardware Decoder Color Calibration.
 *
 * Before starting or resuming a long-video render/verification run (when no valid cached
 * calibration exists for the current device/OS/codec/color-format/verifier-version), this
 * generates a tiny deterministic synthetic MP4 (320x180, 30 FPS, 6 frames = 200ms) encoded
 * with the same H.264 MIME and color parameters as the final export, containing:
 *   - Pure white (#FFFFFF)
 *   - Pure black (#000000)
 *   - Navy (#15365B)
 *   - Cyan (#008EAF)
 *   - Light-blue shading (#B5E6F5) + thin navy outlines
 *   - Sparse white-background infographic
 *
 * Decodes via AndroidDecodedFrameReader, verifies PTS + RGB tolerances after YUV conversion,
 * caches verified metadata by device/OS/codec/colorFormat/verifierVersion, and stops cleanly
 * with DECODER_CALIBRATION_FAILED instead of regenerating render parts if calibration fails.
 */
final class AndroidDecoderCalibrator {

    private static final int CAL_WIDTH = 320;
    private static final int CAL_HEIGHT = 180;
    private static final int CAL_FPS = 30;
    private static final int CAL_FRAMES = 6;
    private static final int CAL_BITRATE = 1_500_000;
    private static final String CACHE_FILE_NAME = "jarvis_decoder_calibration_v1023.json";

    // Normalized patch coordinates inside frame 0 (quadrants: W, K, Navy, Cyan).
    static final float[][] QUADRANT_COORDS = new float[][]{
        {0.25f, 0.25f}, // Pure White #FFFFFF
        {0.75f, 0.25f}, // Pure Black #000000
        {0.25f, 0.75f}, // Navy #15365B
        {0.75f, 0.75f}  // Cyan #008EAF
    };

    static final class CalibrationResult {
        final boolean passed;
        final boolean fromCache;
        final String status; // DECODER_CALIBRATION_PASS | DECODER_CALIBRATION_FAILED
        final String cacheKey;
        final Sample4YuvColorConverter.ColorMetadata colorMetadata;
        final String diagnostic;

        CalibrationResult(boolean passed, boolean fromCache, String status, String cacheKey,
                          Sample4YuvColorConverter.ColorMetadata colorMetadata, String diagnostic) {
            this.passed = passed;
            this.fromCache = fromCache;
            this.status = status;
            this.cacheKey = cacheKey;
            this.colorMetadata = colorMetadata == null ? Sample4YuvColorConverter.ColorMetadata.unknown() : colorMetadata;
            this.diagnostic = diagnostic == null ? "" : diagnostic;
        }
    }

    private AndroidDecoderCalibrator() {}

    /** Pure-Java deterministic cache key scoped to device/OS/codec/colorFormat/verifierVersion. */
    static String buildCacheKey(String manufacturer, String model, int sdkInt,
                                String codecName, int colorFormat, String verifierVersion) {
        String raw = (manufacturer == null ? "" : manufacturer) + "|"
            + (model == null ? "" : model) + "|"
            + "API" + sdkInt + "|"
            + (codecName == null ? "" : codecName) + "|"
            + "CF" + colorFormat + "|"
            + (verifierVersion == null ? "" : verifierVersion);
        return ProjectRepository.computeSha256Hex(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Pure-Java validation of decoded quadrant patches + sparse infographic visibility. */
    static String validateCalibrationPatches(int[][] rawYuv, int range, int standard,
                                             long ptsMs, long expectedPtsMs,
                                             Sample4EncodedVisualVerifier.PixelMetrics sparseMetrics) {
        if (Math.abs(ptsMs - expectedPtsMs) > Sample4EncodedVisualVerifier.MAX_PTS_TOLERANCE_MS) {
            return "PTS_MISMATCH: got=" + ptsMs + "ms expected=" + expectedPtsMs + "ms";
        }
        if (rawYuv == null || rawYuv.length < 4) {
            return "MISSING_PATCH_SAMPLES";
        }
        int[] rgb = new int[3];
        // Patch 0: Pure white #FFFFFF
        Sample4YuvColorConverter.yuvToRgb(rawYuv[0][0], rawYuv[0][1], rawYuv[0][2], range, standard, rgb);
        if (rgb[0] < 236 || rgb[1] < 236 || rgb[2] < 236) {
            return "WHITE_PATCH_FAILED: rgb=(" + rgb[0] + "," + rgb[1] + "," + rgb[2]
                + ") rawYuv=(" + rawYuv[0][0] + "," + rawYuv[0][1] + "," + rawYuv[0][2] + ")";
        }
        // Patch 1: Pure black #000000
        Sample4YuvColorConverter.yuvToRgb(rawYuv[1][0], rawYuv[1][1], rawYuv[1][2], range, standard, rgb);
        if (rgb[0] > 32 || rgb[1] > 32 || rgb[2] > 32) {
            return "BLACK_PATCH_FAILED: rgb=(" + rgb[0] + "," + rgb[1] + "," + rgb[2] + ")";
        }
        // Patch 2: Navy #15365B (21, 54, 91)
        Sample4YuvColorConverter.yuvToRgb(rawYuv[2][0], rawYuv[2][1], rawYuv[2][2], range, standard, rgb);
        Sample4EncodedVisualVerifier.PixelCounter navyC = new Sample4EncodedVisualVerifier.PixelCounter();
        Sample4EncodedVisualVerifier.classifyRgb(rgb[0], rgb[1], rgb[2], navyC);
        if (navyC.navy == 0) {
            return "NAVY_PATCH_FAILED: rgb=(" + rgb[0] + "," + rgb[1] + "," + rgb[2] + ")";
        }
        // Patch 3: Cyan #008EAF (0, 142, 175)
        Sample4YuvColorConverter.yuvToRgb(rawYuv[3][0], rawYuv[3][1], rawYuv[3][2], range, standard, rgb);
        Sample4EncodedVisualVerifier.PixelCounter cyanC = new Sample4EncodedVisualVerifier.PixelCounter();
        Sample4EncodedVisualVerifier.classifyRgb(rgb[0], rgb[1], rgb[2], cyanC);
        if (cyanC.cyan == 0) {
            return "CYAN_PATCH_FAILED: rgb=(" + rgb[0] + "," + rgb[1] + "," + rgb[2] + ")";
        }
        if (sparseMetrics != null && !sparseMetrics.hasVisibleContent()) {
            return "SPARSE_INFOGRAPHIC_FAILED: " + sparseMetrics.summary();
        }
        return null;
    }

    static CalibrationResult ensureCalibrated(Context ctx, File workDir,
                                              LocalFinalVideoService.Cancellation cancel,
                                              LocalFinalVideoService.Progress progress)
        throws InterruptedException {
        LocalFinalVideoService.check(cancel);
        File cacheDir = workDir != null ? workDir : ctx.getFilesDir();
        if (!cacheDir.isDirectory()) cacheDir.mkdirs();
        File cacheFile = new File(cacheDir, CACHE_FILE_NAME);
        String expectedKeyBase = buildCacheKey(
            Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT,
            "video/avc", MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            Sample4YuvColorConverter.VERIFIER_VERSION
        );
        CalibrationResult cached = readCache(cacheFile, expectedKeyBase);
        if (cached != null && cached.passed) {
            if (progress != null) progress.report(Sample4EncodedVisualVerifier.CALIBRATION_PASS + "_CACHED");
            return cached;
        }

        if (progress != null) progress.report("DECODER_CALIBRATION_RUNNING");
        File tempMp4 = null;
        try {
            tempMp4 = File.createTempFile("jarvis-cal-", ".mp4", cacheDir);
            EncodedCalInfo enc = encodeDeterministicClip(tempMp4, cancel);
            String codecKey = buildCacheKey(
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT,
                enc.encoderName.isEmpty() ? "video/avc" : enc.encoderName,
                enc.colorFormat, Sample4YuvColorConverter.VERIFIER_VERSION
            );

            CalibrationResult verified = verifyEncodedClip(tempMp4, enc, expectedKeyBase, codecKey, cancel);
            if (verified.passed) {
                writeCache(cacheFile, expectedKeyBase, verified);
                if (progress != null) progress.report(Sample4EncodedVisualVerifier.CALIBRATION_PASS);
            } else {
                if (progress != null) progress.report(Sample4EncodedVisualVerifier.CALIBRATION_FAILED);
            }
            return verified;
        } catch (InterruptedException e) {
            throw e;
        } catch (Throwable t) {
            if (progress != null) progress.report(Sample4EncodedVisualVerifier.CALIBRATION_FAILED);
            return new CalibrationResult(false, false, Sample4EncodedVisualVerifier.CALIBRATION_FAILED,
                expectedKeyBase, Sample4YuvColorConverter.ColorMetadata.unknown(),
                "Calibration exception: " + t.getMessage());
        } finally {
            if (tempMp4 != null && tempMp4.exists()) tempMp4.delete();
        }
    }

    private static final class EncodedCalInfo {
        final String encoderName;
        final int colorFormat;
        final int encodedRange;
        final int encodedStandard;

        EncodedCalInfo(String encoderName, int colorFormat, int encodedRange, int encodedStandard) {
            this.encoderName = encoderName == null ? "" : encoderName;
            this.colorFormat = colorFormat;
            this.encodedRange = encodedRange;
            this.encodedStandard = encodedStandard;
        }
    }

    private static EncodedCalInfo encodeDeterministicClip(File outputMp4,
                                                          LocalFinalVideoService.Cancellation cancel)
        throws IOException, InterruptedException {
        MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", CAL_WIDTH, CAL_HEIGHT);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, CAL_BITRATE);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, CAL_FPS);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        // Explicitly request limited-range BT.709 matching standard HD H.264 output.
        int targetRange = Sample4YuvColorConverter.RANGE_LIMITED;
        int targetStd = Sample4YuvColorConverter.STD_BT709;
        fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, targetRange);
        fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, targetStd);
        fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, Sample4YuvColorConverter.TRANSFER_SDR_VIDEO);

        MediaCodec encoder = MediaCodec.createEncoderByType("video/avc");
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        int trackIdx = -1;
        String encName = encoder.getName() == null ? "" : encoder.getName();
        int actualRange = targetRange;
        int actualStd = targetStd;

        try {
            encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            muxer = new MediaMuxer(outputMp4.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int sent = 0;
            boolean inputDone = false;
            boolean outputDone = false;
            long deadlineMs = SystemClock.elapsedRealtime() + 10_000L;

            while (!outputDone) {
                LocalFinalVideoService.check(cancel);
                if (SystemClock.elapsedRealtime() > deadlineMs) {
                    throw new IOException("Calibration encode timeout");
                }
                if (!inputDone) {
                    int inIdx = encoder.dequeueInputBuffer(5_000L);
                    if (inIdx >= 0) {
                        if (sent >= CAL_FRAMES) {
                            encoder.queueInputBuffer(inIdx, 0, 0, sent * 33_333L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            Image img = encoder.getInputImage(inIdx);
                            if (img == null) {
                                throw new IOException("Encoder getInputImage returned null");
                            }
                            try {
                                fillCalibrationImage(img, sent, targetRange, targetStd);
                            } finally {
                                img.close();
                            }
                            long ptsUs = Math.round(sent * 1_000_000.0 / CAL_FPS);
                            encoder.queueInputBuffer(inIdx, 0, 1, ptsUs, 0);
                            sent++;
                        }
                    }
                }
                int outIdx = encoder.dequeueOutputBuffer(info, 5_000L);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = encoder.getOutputFormat();
                    if (outFmt.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                        actualRange = outFmt.getInteger(MediaFormat.KEY_COLOR_RANGE);
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                        actualStd = outFmt.getInteger(MediaFormat.KEY_COLOR_STANDARD);
                    }
                    trackIdx = muxer.addTrack(outFmt);
                    muxer.start();
                    muxerStarted = true;
                } else if (outIdx >= 0) {
                    try {
                        ByteBuffer outBuf = encoder.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0 && muxerStarted
                            && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            muxer.writeSampleData(trackIdx, outBuf, info);
                        }
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true;
                        }
                    } finally {
                        encoder.releaseOutputBuffer(outIdx, false);
                    }
                }
            }
            return new EncodedCalInfo(encName, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                actualRange, actualStd);
        } finally {
            try { encoder.stop(); } catch (Throwable ignored) {}
            try { encoder.release(); } catch (Throwable ignored) {}
            if (muxer != null) {
                try { if (muxerStarted) muxer.stop(); } catch (Throwable ignored) {}
                try { muxer.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void fillCalibrationImage(Image img, int frameIndex, int range, int std) {
        Image.Plane[] planes = img.getPlanes();
        ByteBuffer yBuf = planes[0].getBuffer();
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();
        int yRow = planes[0].getRowStride(), yPix = planes[0].getPixelStride();
        int uRow = planes[1].getRowStride(), uPix = planes[1].getPixelStride();
        int vRow = planes[2].getRowStride(), vPix = planes[2].getPixelStride();
        int yPos = yBuf.position(), uPos = uBuf.position(), vPos = vBuf.position();
        int[] yuv = new int[3];

        for (int y = 0; y < CAL_HEIGHT; y++) {
            for (int x = 0; x < CAL_WIDTH; x++) {
                int r, g, b;
                if (frameIndex == 0) {
                    boolean right = x >= CAL_WIDTH / 2;
                    boolean bottom = y >= CAL_HEIGHT / 2;
                    if (!right && !bottom) { r = 255; g = 255; b = 255; } // Pure White
                    else if (right && !bottom) { r = 0; g = 0; b = 0; }  // Pure Black
                    else if (!right) { r = 0x15; g = 0x36; b = 0x5B; }   // Navy #15365B
                    else { r = 0x00; g = 0x8E; b = 0xAF; }               // Cyan #008EAF
                } else if (frameIndex == 1) {
                    r = 255; g = 255; b = 255;
                } else if (frameIndex == 2) {
                    r = 0; g = 0; b = 0;
                } else if (frameIndex == 3) {
                    // Light-blue shading + thin navy outline on white background.
                    boolean outline = (y == 40 || y == 140) && x >= 60 && x <= 260;
                    boolean fill = y > 40 && y < 140 && x >= 60 && x <= 260;
                    if (outline) { r = 0x15; g = 0x36; b = 0x5B; }
                    else if (fill) { r = 0xB5; g = 0xE6; b = 0xF5; }
                    else { r = 255; g = 255; b = 255; }
                } else if (frameIndex == 4) {
                    // Sparse editorial infographic (thin navy border + cyan bar on white).
                    boolean border = ((x >= 110 && x <= 210) && (y == 60 || y == 62 || y == 118 || y == 120))
                        || ((y >= 60 && y <= 120) && (x == 110 || x == 112 || x == 208 || x == 210));
                    boolean bar = y >= 92 && y <= 108 && x >= 124 && x <= 196;
                    if (border) { r = 0x15; g = 0x36; b = 0x5B; }
                    else if (bar) { r = 0x00; g = 0x8E; b = 0xAF; }
                    else { r = 255; g = 255; b = 255; }
                } else {
                    boolean stripe = (y >= 70 && y <= 110) && (x >= 40 && x <= 280);
                    if (stripe && x < 160) { r = 0x15; g = 0x36; b = 0x5B; }
                    else if (stripe) { r = 0x00; g = 0x8E; b = 0xAF; }
                    else { r = 255; g = 255; b = 255; }
                }
                Sample4YuvColorConverter.rgbToYuv(r, g, b, range, std, yuv);
                int yi = yPos + y * yRow + x * yPix;
                if (yi < yBuf.limit()) yBuf.put(yi, (byte) yuv[0]);
                if ((x & 1) == 0 && (y & 1) == 0) {
                    int cx = x >> 1, cy = y >> 1;
                    int ui = uPos + cy * uRow + cx * uPix;
                    int vi = vPos + cy * vRow + cx * vPix;
                    if (ui < uBuf.limit()) uBuf.put(ui, (byte) yuv[1]);
                    if (vi < vBuf.limit()) vBuf.put(vi, (byte) yuv[2]);
                }
            }
        }
    }

    private static CalibrationResult verifyEncodedClip(File mp4, EncodedCalInfo enc,
                                                       String cacheKey, String codecKey,
                                                       LocalFinalVideoService.Cancellation cancel)
        throws IOException, InterruptedException {
        try (AndroidDecodedFrameReader reader = new AndroidDecodedFrameReader(mp4, 0L)) {
            AndroidDecodedFrameReader.CalibrationFrame f0 =
                reader.readCalibrationFrame(0L, QUADRANT_COORDS, cancel);
            if (f0.layoutError != null && !f0.layoutError.isEmpty()) {
                return new CalibrationResult(false, false, Sample4EncodedVisualVerifier.CALIBRATION_FAILED,
                    cacheKey, f0.colorMeta, f0.layoutError);
            }
            AndroidDecodedFrameReader.CalibrationFrame fSparse =
                reader.readCalibrationFrame(133L, null, cancel);

            Sample4YuvColorConverter.ColorMetadata resolved = f0.colorMeta;
            int chosenRange = resolved.effectiveRangeForConversion();
            int chosenStd = resolved.effectiveStandardForConversion(CAL_HEIGHT);

            String err = validateCalibrationPatches(f0.rawYuvSamples, chosenRange, chosenStd,
                f0.ptsMs, 0L, fSparse.metrics);
            if (err != null && f0.rawYuvSamples != null && f0.rawYuvSamples.length >= 1) {
                // Re-check using actual raw white patch evidence if format metadata was missing/contradictory.
                int inferred = Sample4YuvColorConverter.inferRangeFromReferenceWhite(
                    f0.rawYuvSamples[0][0], f0.rawYuvSamples[0][1], f0.rawYuvSamples[0][2]
                );
                if (Sample4YuvColorConverter.isKnownRange(inferred)) {
                    String errInferred = validateCalibrationPatches(f0.rawYuvSamples, inferred, chosenStd,
                        f0.ptsMs, 0L, fSparse.metrics);
                    if (errInferred == null) {
                        Sample4YuvColorConverter.ColorMetadata evidence = new Sample4YuvColorConverter.ColorMetadata(
                            inferred, chosenStd, resolved.transfer,
                            Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                            resolved.isStandardVerified() ? resolved.standardBasis : Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                            resolved.decoderName, resolved.trackFormatSummary, resolved.outputFormatSummary,
                            resolved.isRangeVerified() && resolved.range != inferred
                        );
                        return new CalibrationResult(true, false, Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                            cacheKey, evidence, "Calibrated via white-patch evidence: " + evidence.summary()
                                + " (codecKey=" + codecKey.substring(0, 8) + ")");
                    }
                    err = errInferred;
                }
            }
            if (err != null) {
                return new CalibrationResult(false, false, Sample4EncodedVisualVerifier.CALIBRATION_FAILED,
                    cacheKey, resolved, err + " | " + resolved.summary());
            }
            Sample4YuvColorConverter.ColorMetadata confirmed = new Sample4YuvColorConverter.ColorMetadata(
                chosenRange, chosenStd, resolved.transfer,
                resolved.isRangeVerified() ? resolved.rangeBasis : Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                resolved.isStandardVerified() ? resolved.standardBasis : Sample4YuvColorConverter.BASIS_CALIBRATED_EVIDENCE,
                resolved.decoderName, resolved.trackFormatSummary, resolved.outputFormatSummary,
                resolved.metadataContradiction
            );
            return new CalibrationResult(true, false, Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                cacheKey, confirmed, "OK " + confirmed.summary() + " (enc=" + enc.encoderName + ")");
        }
    }

    private static CalibrationResult readCache(File cacheFile, String expectedKey) {
        if (!cacheFile.isFile()) return null;
        try (FileInputStream in = new FileInputStream(cacheFile)) {
            byte[] data = new byte[(int) Math.min(cacheFile.length(), 16_384L)];
            int n = in.read(data);
            if (n <= 0) return null;
            JSONObject j = new JSONObject(new String(data, 0, n, StandardCharsets.UTF_8));
            if (!expectedKey.equals(j.optString("cacheKey"))) return null;
            if (!Sample4YuvColorConverter.VERIFIER_VERSION.equals(j.optString("verifierVersion"))) return null;
            boolean passed = j.optBoolean("passed", false);
            if (!passed) return null;
            Sample4YuvColorConverter.ColorMetadata meta = new Sample4YuvColorConverter.ColorMetadata(
                j.optInt("range", Sample4YuvColorConverter.RANGE_UNKNOWN),
                j.optInt("standard", Sample4YuvColorConverter.STD_UNKNOWN),
                j.optInt("transfer", Sample4YuvColorConverter.TRANSFER_UNKNOWN),
                j.optString("rangeBasis", Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED),
                j.optString("standardBasis", Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED),
                j.optString("decoderName", ""),
                j.optString("trackFormatSummary", ""),
                j.optString("outputFormatSummary", ""),
                j.optBoolean("metadataContradiction", false)
            );
            if (!meta.isExplicitlyVerified()) return null;
            return new CalibrationResult(true, true, Sample4EncodedVisualVerifier.CALIBRATION_PASS,
                expectedKey, meta, "Cached: " + meta.summary());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeCache(File cacheFile, String cacheKey, CalibrationResult res) {
        try {
            JSONObject j = new JSONObject();
            j.put("cacheKey", cacheKey);
            j.put("verifierVersion", Sample4YuvColorConverter.VERIFIER_VERSION);
            j.put("passed", res.passed);
            j.put("status", res.status);
            j.put("range", res.colorMetadata.range);
            j.put("standard", res.colorMetadata.standard);
            j.put("transfer", res.colorMetadata.transfer);
            j.put("rangeBasis", res.colorMetadata.rangeBasis);
            j.put("standardBasis", res.colorMetadata.standardBasis);
            j.put("decoderName", res.colorMetadata.decoderName);
            j.put("trackFormatSummary", res.colorMetadata.trackFormatSummary);
            j.put("outputFormatSummary", res.colorMetadata.outputFormatSummary);
            j.put("metadataContradiction", res.colorMetadata.metadataContradiction);
            j.put("diagnostic", res.diagnostic);
            try (FileOutputStream out = new FileOutputStream(cacheFile)) {
                out.write(j.toString(2).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
        } catch (Throwable ignored) {}
    }
}
