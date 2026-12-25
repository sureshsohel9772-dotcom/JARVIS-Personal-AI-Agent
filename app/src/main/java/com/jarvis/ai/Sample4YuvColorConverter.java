package com.jarvis.ai;

import java.util.Locale;

/**
 * JARVIS V1023 Pure-Java YUV Color Space Converter & Metadata Resolver.
 *
 * Eliminates the V1022 defect where AndroidDecodedFrameReader hard-coded full-range BT.601
 * conversion regardless of KEY_COLOR_RANGE / KEY_COLOR_STANDARD, causing limited-range
 * H.264 white (Y=235, U=128, V=128) to decode as RGB(235,235,235) and fail the
 * r>=236 && g>=236 && b>=236 white-background check across all scenes.
 *
 * Supports:
 * - Limited range (Y: 16..235, Cb/Cr: 16..240) and Full range (0..255).
 * - BT.601 (PAL/NTSC) and BT.709 color matrices.
 * - Explicit metadata precedence: decoder INFO_OUTPUT_FORMAT_CHANGED -> track format
 *   -> hardware calibration evidence -> explicitly unverified fallback.
 * - Full plane-layout validation respecting crop rect, ByteBuffer position/limit,
 *   rowStride, pixelStride, chroma subsampling, and unsigned byte indexing.
 */
final class Sample4YuvColorConverter {

    // Match android.media.MediaFormat constants without importing Android SDK (pure JVM testable).
    static final int RANGE_UNKNOWN = 0;
    static final int RANGE_FULL = 1;     // MediaFormat.COLOR_RANGE_FULL
    static final int RANGE_LIMITED = 2;  // MediaFormat.COLOR_RANGE_LIMITED

    static final int STD_UNKNOWN = 0;
    static final int STD_BT709 = 1;      // MediaFormat.COLOR_STANDARD_BT709
    static final int STD_BT601_PAL = 2;  // MediaFormat.COLOR_STANDARD_BT601_PAL
    static final int STD_BT601_NTSC = 4; // MediaFormat.COLOR_STANDARD_BT601_NTSC

    static final int TRANSFER_UNKNOWN = 0;
    static final int TRANSFER_LINEAR = 1;
    static final int TRANSFER_SRGB = 2;
    static final int TRANSFER_SDR_VIDEO = 3;
    static final int TRANSFER_ST2084 = 6;
    static final int TRANSFER_HLG = 7;

    static final String BASIS_DECODER_OUTPUT_FORMAT = "DECODER_OUTPUT_FORMAT";
    static final String BASIS_TRACK_FORMAT = "TRACK_FORMAT";
    static final String BASIS_CALIBRATED_EVIDENCE = "CALIBRATED_EVIDENCE";
    static final String BASIS_ASSUMED_UNVERIFIED = "ASSUMED_UNVERIFIED";

    static final String VERIFIER_VERSION = "V1023_CAL_V1";

    /** Color metadata captured from track format, decoder output format, or calibration. */
    static final class ColorMetadata {
        final int range;
        final int standard;
        final int transfer;
        final String rangeBasis;
        final String standardBasis;
        final String decoderName;
        final String trackFormatSummary;
        final String outputFormatSummary;
        final boolean metadataContradiction;

        ColorMetadata(int range, int standard, int transfer,
                      String rangeBasis, String standardBasis,
                      String decoderName, String trackFormatSummary,
                      String outputFormatSummary, boolean metadataContradiction) {
            this.range = range;
            this.standard = standard;
            this.transfer = transfer;
            this.rangeBasis = rangeBasis == null ? BASIS_ASSUMED_UNVERIFIED : rangeBasis;
            this.standardBasis = standardBasis == null ? BASIS_ASSUMED_UNVERIFIED : standardBasis;
            this.decoderName = decoderName == null ? "" : decoderName;
            this.trackFormatSummary = trackFormatSummary == null ? "" : trackFormatSummary;
            this.outputFormatSummary = outputFormatSummary == null ? "" : outputFormatSummary;
            this.metadataContradiction = metadataContradiction;
        }

        static ColorMetadata unknown() {
            return new ColorMetadata(
                RANGE_UNKNOWN, STD_UNKNOWN, TRANSFER_UNKNOWN,
                BASIS_ASSUMED_UNVERIFIED, BASIS_ASSUMED_UNVERIFIED,
                "", "", "", false
            );
        }

        static ColorMetadata explicit(int range, int standard, int transfer, String basis) {
            return new ColorMetadata(
                range, standard, transfer,
                isKnownRange(range) ? basis : BASIS_ASSUMED_UNVERIFIED,
                isKnownStandard(standard) ? basis : BASIS_ASSUMED_UNVERIFIED,
                "", "", "", false
            );
        }

        ColorMetadata withDecoderInfo(String name, String trackSummary, String outputSummary) {
            return new ColorMetadata(
                range, standard, transfer, rangeBasis, standardBasis,
                name, trackSummary, outputSummary, metadataContradiction
            );
        }

        boolean isRangeVerified() {
            return isKnownRange(range) && !BASIS_ASSUMED_UNVERIFIED.equals(rangeBasis);
        }

        boolean isStandardVerified() {
            return isKnownStandard(standard) && !BASIS_ASSUMED_UNVERIFIED.equals(standardBasis);
        }

        boolean isExplicitlyVerified() {
            return isRangeVerified();
        }

        /** Effective range used for pixel math when caller still needs a diagnostic preview conversion. */
        int effectiveRangeForConversion() {
            return isKnownRange(range) ? range : RANGE_LIMITED;
        }

        int effectiveStandardForConversion(int height) {
            if (isKnownStandard(standard)) return standard;
            return height >= 720 ? STD_BT709 : STD_BT601_NTSC;
        }

        String rangeLabel() {
            if (range == RANGE_FULL) return "FULL";
            if (range == RANGE_LIMITED) return "LIMITED";
            return "UNKNOWN";
        }

        String standardLabel() {
            if (standard == STD_BT709) return "BT.709";
            if (standard == STD_BT601_PAL) return "BT.601_PAL";
            if (standard == STD_BT601_NTSC) return "BT.601_NTSC";
            return "UNKNOWN";
        }

        String transferLabel() {
            if (transfer == TRANSFER_LINEAR) return "LINEAR";
            if (transfer == TRANSFER_SRGB) return "SRGB";
            if (transfer == TRANSFER_SDR_VIDEO) return "SDR_VIDEO";
            if (transfer == TRANSFER_ST2084) return "ST2084";
            if (transfer == TRANSFER_HLG) return "HLG";
            return "UNKNOWN";
        }

        String summary() {
            return "range=" + rangeLabel() + "(" + rangeBasis + ")"
                + " std=" + standardLabel() + "(" + standardBasis + ")"
                + " xfer=" + transferLabel()
                + (metadataContradiction ? " [META_CONFLICT]" : "")
                + (decoderName.isEmpty() ? "" : " dec=" + decoderName);
        }
    }

    /** Plane sampling summary returned by the pure-Java YUV420 reader. */
    static final class YuvAnalysisResult {
        final Sample4EncodedVisualVerifier.PixelMetrics metrics;
        final String layoutError;
        final int avgWhiteY;
        final int avgWhiteU;
        final int avgWhiteV;
        final int sampledNeutralBrightCount;
        final int decodedWidth;
        final int decodedHeight;

        YuvAnalysisResult(Sample4EncodedVisualVerifier.PixelMetrics metrics, String layoutError,
                          int avgWhiteY, int avgWhiteU, int avgWhiteV, int sampledNeutralBrightCount,
                          int decodedWidth, int decodedHeight) {
            this.metrics = metrics;
            this.layoutError = layoutError;
            this.avgWhiteY = avgWhiteY;
            this.avgWhiteU = avgWhiteU;
            this.avgWhiteV = avgWhiteV;
            this.sampledNeutralBrightCount = sampledNeutralBrightCount;
            this.decodedWidth = decodedWidth;
            this.decodedHeight = decodedHeight;
        }

        boolean hasLayoutError() {
            return layoutError != null && !layoutError.isEmpty();
        }
    }

    private Sample4YuvColorConverter() {}

    static boolean isKnownRange(int range) {
        return range == RANGE_FULL || range == RANGE_LIMITED;
    }

    static boolean isKnownStandard(int std) {
        return std == STD_BT709 || std == STD_BT601_PAL || std == STD_BT601_NTSC;
    }

    /**
     * Resolves effective color metadata using strict precedence:
     * decoder output format (INFO_OUTPUT_FORMAT_CHANGED) -> track format -> calibration evidence.
     * Never silently promotes an unknown range to verified.
     */
    static ColorMetadata resolveEffectiveMetadata(ColorMetadata trackMeta,
                                                  ColorMetadata decoderMeta,
                                                  ColorMetadata calibratedMeta) {
        ColorMetadata t = trackMeta == null ? ColorMetadata.unknown() : trackMeta;
        ColorMetadata d = decoderMeta == null ? ColorMetadata.unknown() : decoderMeta;
        ColorMetadata c = calibratedMeta == null ? ColorMetadata.unknown() : calibratedMeta;

        boolean contradiction =
            (isKnownRange(t.range) && isKnownRange(d.range) && t.range != d.range)
            || (isKnownStandard(t.standard) && isKnownStandard(d.standard) && t.standard != d.standard);

        int range;
        String rangeBasis;
        if (isKnownRange(d.range)) {
            range = d.range;
            rangeBasis = BASIS_DECODER_OUTPUT_FORMAT;
        } else if (isKnownRange(t.range)) {
            range = t.range;
            rangeBasis = BASIS_TRACK_FORMAT;
        } else if (isKnownRange(c.range)) {
            range = c.range;
            rangeBasis = BASIS_CALIBRATED_EVIDENCE;
        } else {
            range = RANGE_UNKNOWN;
            rangeBasis = BASIS_ASSUMED_UNVERIFIED;
        }

        int std;
        String stdBasis;
        if (isKnownStandard(d.standard)) {
            std = d.standard;
            stdBasis = BASIS_DECODER_OUTPUT_FORMAT;
        } else if (isKnownStandard(t.standard)) {
            std = t.standard;
            stdBasis = BASIS_TRACK_FORMAT;
        } else if (isKnownStandard(c.standard)) {
            std = c.standard;
            stdBasis = BASIS_CALIBRATED_EVIDENCE;
        } else {
            std = STD_UNKNOWN;
            stdBasis = BASIS_ASSUMED_UNVERIFIED;
        }

        int transfer = d.transfer != TRANSFER_UNKNOWN ? d.transfer
            : (t.transfer != TRANSFER_UNKNOWN ? t.transfer : c.transfer);

        String decName = !d.decoderName.isEmpty() ? d.decoderName
            : (!c.decoderName.isEmpty() ? c.decoderName : t.decoderName);
        String trackSum = !t.trackFormatSummary.isEmpty() ? t.trackFormatSummary : d.trackFormatSummary;
        String outSum = !d.outputFormatSummary.isEmpty() ? d.outputFormatSummary : c.outputFormatSummary;

        return new ColorMetadata(range, std, transfer, rangeBasis, stdBasis,
            decName, trackSum, outSum, contradiction);
    }

    /**
     * Converts a single YUV sample (unsigned 0..255 bytes) into RGB [0..255].
     * Uses fixed-point >>10 precision to avoid per-pixel allocation and drift.
     *
     * Key guarantees:
     * - Limited-range white (Y=235, U=128, V=128) -> RGB(255, 255, 255).
     * - Limited-range black (Y=16, U=128, V=128) -> RGB(0, 0, 0).
     * - Full-range white (Y=255, U=128, V=128) -> RGB(255, 255, 255).
     * - Full-range black (Y=0, U=128, V=128) -> RGB(0, 0, 0).
     * - Does NOT expand full-range values when range == RANGE_FULL.
     */
    static void yuvToRgb(int yByte, int uByte, int vByte, int range, int standard, int[] outRgb) {
        int y = yByte & 0xFF;
        int u = (uByte & 0xFF) - 128;
        int v = (vByte & 0xFF) - 128;

        boolean limited = (range == RANGE_LIMITED);
        boolean bt709 = (standard == STD_BT709);

        int r, g, b;
        if (limited) {
            int yNorm = y - 16;
            if (yNorm < 0) yNorm = 0;
            int yTerm = 1192 * yNorm; // 255/219 * 1024 = 1192.33
            if (bt709) {
                r = (yTerm + 1836 * v + 512) >> 10;
                g = (yTerm - 218 * u - 546 * v + 512) >> 10;
                b = (yTerm + 2163 * u + 512) >> 10;
            } else {
                r = (yTerm + 1634 * v + 512) >> 10;
                g = (yTerm - 401 * u - 832 * v + 512) >> 10;
                b = (yTerm + 2066 * u + 512) >> 10;
            }
        } else {
            int yTerm = 1024 * y;
            if (bt709) {
                r = (yTerm + 1613 * v + 512) >> 10;
                g = (yTerm - 192 * u - 479 * v + 512) >> 10;
                b = (yTerm + 1900 * u + 512) >> 10;
            } else {
                r = (yTerm + 1436 * v + 512) >> 10;
                g = (yTerm - 352 * u - 731 * v + 512) >> 10;
                b = (yTerm + 1815 * u + 512) >> 10;
            }
        }
        outRgb[0] = clampByte(r);
        outRgb[1] = clampByte(g);
        outRgb[2] = clampByte(b);
    }

    static int yuvToArgb(int yByte, int uByte, int vByte, int range, int standard) {
        int[] rgb = new int[3];
        yuvToRgb(yByte, uByte, vByte, range, standard, rgb);
        return 0xFF000000 | (rgb[0] << 16) | (rgb[1] << 8) | rgb[2];
    }

    /** Forward RGB -> YUV helper (used for calibration synthesis and round-trip unit tests). */
    static void rgbToYuv(int rByte, int gByte, int bByte, int range, int standard, int[] outYuv) {
        double r = rByte & 0xFF;
        double g = gByte & 0xFF;
        double b = bByte & 0xFF;
        boolean bt709 = (standard == STD_BT709);
        double kr = bt709 ? 0.2126 : 0.2990;
        double kb = bt709 ? 0.0722 : 0.1140;
        double kg = 1.0 - kr - kb;

        double yNorm = (kr * r + kg * g + kb * b) / 255.0;
        double cbNorm = ((b / 255.0) - yNorm) / (2.0 * (1.0 - kb));
        double crNorm = ((r / 255.0) - yNorm) / (2.0 * (1.0 - kr));

        if (range == RANGE_LIMITED) {
            outYuv[0] = clampByte((int) Math.round(16.0 + 219.0 * yNorm));
            outYuv[1] = clampByte((int) Math.round(128.0 + 224.0 * cbNorm));
            outYuv[2] = clampByte((int) Math.round(128.0 + 224.0 * crNorm));
        } else {
            outYuv[0] = clampByte((int) Math.round(255.0 * yNorm));
            outYuv[1] = clampByte((int) Math.round(128.0 + 255.0 * cbNorm));
            outYuv[2] = clampByte((int) Math.round(128.0 + 255.0 * crNorm));
        }
    }

    /**
     * Infers color range from a known pure-white calibration patch sample.
     * Neutral Y in [229..241] strongly indicates limited-range; Y >= 249 indicates full-range.
     */
    static int inferRangeFromReferenceWhite(int rawY, int rawU, int rawV) {
        int y = rawY & 0xFF;
        int u = rawU & 0xFF;
        int v = rawV & 0xFF;
        if (Math.abs(u - 128) > 8 || Math.abs(v - 128) > 8) return RANGE_UNKNOWN;
        if (y >= 229 && y <= 241) return RANGE_LIMITED;
        if (y >= 249) return RANGE_FULL;
        return RANGE_UNKNOWN;
    }

    /** Validates YUV420 plane strides, crop rectangle, and buffer bounds before pixel sampling. */
    static String validatePlaneLayout(int imgWidth, int imgHeight,
                                      int cropLeft, int cropTop, int cropRight, int cropBottom,
                                      int yRowStride, int yPixelStride,
                                      int uRowStride, int uPixelStride,
                                      int vRowStride, int vPixelStride,
                                      int yPos, int yLim, int uPos, int uLim, int vPos, int vLim) {
        if (imgWidth <= 0 || imgHeight <= 0) {
            return "DECODER_PLANE_LAYOUT_INVALID: non-positive image dims " + imgWidth + "x" + imgHeight;
        }
        int cw = cropRight - cropLeft;
        int ch = cropBottom - cropTop;
        if (cropLeft < 0 || cropTop < 0 || cropRight > imgWidth || cropBottom > imgHeight || cw <= 0 || ch <= 0) {
            return "DECODER_PLANE_LAYOUT_INVALID: bad crop [" + cropLeft + "," + cropTop + ","
                + cropRight + "," + cropBottom + "] for " + imgWidth + "x" + imgHeight;
        }
        if (yRowStride <= 0 || yPixelStride <= 0 || uRowStride <= 0 || uPixelStride <= 0
            || vRowStride <= 0 || vPixelStride <= 0) {
            return "DECODER_PLANE_LAYOUT_INVALID: non-positive stride y=(" + yRowStride + "," + yPixelStride
                + ") u=(" + uRowStride + "," + uPixelStride + ") v=(" + vRowStride + "," + vPixelStride + ")";
        }
        if (yPos < 0 || yPos >= yLim || uPos < 0 || uPos >= uLim || vPos < 0 || vPos >= vLim) {
            return "DECODER_PLANE_LAYOUT_INVALID: empty/invalid plane buffer range";
        }
        int lastY = yPos + (cropBottom - 1) * yRowStride + (cropRight - 1) * yPixelStride;
        int lastChromaRow = (cropBottom - 1) >> 1;
        int lastChromaCol = (cropRight - 1) >> 1;
        int lastU = uPos + lastChromaRow * uRowStride + lastChromaCol * uPixelStride;
        int lastV = vPos + lastChromaRow * vRowStride + lastChromaCol * vPixelStride;
        if (lastY >= yLim || lastU >= uLim || lastV >= vLim) {
            return "DECODER_PLANE_LAYOUT_INVALID: plane buffer too small for crop "
                + cw + "x" + ch + " (need Y:" + (lastY + 1) + "<=" + yLim
                + " U:" + (lastU + 1) + "<=" + uLim + " V:" + (lastV + 1) + "<=" + vLim + ")";
        }
        return null;
    }

    /**
     * Pure-Java YUV420 analyzer shared by AndroidDecodedFrameReader and JVM tests.
     * Respects cropRect, ByteBuffer.position()/limit(), rowStride, pixelStride,
     * chroma subsampling (cx = x>>1, cy = y>>1), padded decoder dimensions, and unsigned bytes.
     * Classifies every converted RGB pixel via Sample4EncodedVisualVerifier.classifyRgb().
     */
    static YuvAnalysisResult analyzeYuvPlanes(
        byte[] yData, int yPos, int yLim, int yRowStride, int yPixelStride,
        byte[] uData, int uPos, int uLim, int uRowStride, int uPixelStride,
        byte[] vData, int vPos, int vLim, int vRowStride, int vPixelStride,
        int imgWidth, int imgHeight,
        int cropLeft, int cropTop, int cropRight, int cropBottom,
        int stride, int range, int standard
    ) {
        String err = validatePlaneLayout(
            imgWidth, imgHeight, cropLeft, cropTop, cropRight, cropBottom,
            yRowStride, yPixelStride, uRowStride, uPixelStride, vRowStride, vPixelStride,
            yPos, yLim, uPos, uLim, vPos, vLim
        );
        if (err != null) {
            return new YuvAnalysisResult(
                new Sample4EncodedVisualVerifier.PixelMetrics(0, 0, 0.0, 0.0, 0.0, 0.0),
                err, -1, -1, -1, 0, 0, 0
            );
        }
        int cw = cropRight - cropLeft;
        int ch = cropBottom - cropTop;
        int step = Math.max(1, stride);
        int[] rgb = new int[3];
        Sample4EncodedVisualVerifier.PixelCounter counter = new Sample4EncodedVisualVerifier.PixelCounter();
        long sumBrightY = 0L, sumBrightU = 0L, sumBrightV = 0L;
        int brightCount = 0;

        for (int y = cropTop; y < cropBottom; y += step) {
            int cy = y >> 1;
            int yBase = yPos + y * yRowStride;
            int uBase = uPos + cy * uRowStride;
            int vBase = vPos + cy * vRowStride;
            for (int x = cropLeft; x < cropRight; x += step) {
                int cx = x >> 1;
                int yi = yBase + x * yPixelStride;
                int ui = uBase + cx * uPixelStride;
                int vi = vBase + cx * vPixelStride;
                if (yi < yPos || yi >= yLim || ui < uPos || ui >= uLim || vi < vPos || vi >= vLim) continue;
                int yb = yData[yi] & 0xFF;
                int ub = uData[ui] & 0xFF;
                int vb = vData[vi] & 0xFF;
                if (yb >= 225 && Math.abs(ub - 128) <= 8 && Math.abs(vb - 128) <= 8) {
                    sumBrightY += yb;
                    sumBrightU += ub;
                    sumBrightV += vb;
                    brightCount++;
                }
                yuvToRgb(yb, ub, vb, range, standard, rgb);
                Sample4EncodedVisualVerifier.classifyRgb(rgb[0], rgb[1], rgb[2], counter);
            }
        }
        int avgY = brightCount > 0 ? (int) Math.round(sumBrightY / (double) brightCount) : -1;
        int avgU = brightCount > 0 ? (int) Math.round(sumBrightU / (double) brightCount) : -1;
        int avgV = brightCount > 0 ? (int) Math.round(sumBrightV / (double) brightCount) : -1;
        return new YuvAnalysisResult(counter.toMetrics(), null, avgY, avgU, avgV, brightCount, cw, ch);
    }

    /** Formats a diagnostic header for PNG sidecars and failure summaries. */
    static String diagnosticTag(int range, int standard, int transfer, long ptsMs,
                                Sample4EncodedVisualVerifier.PixelMetrics m) {
        return String.format(Locale.ROOT, "pts=%dms range=%d std=%d xfer=%d %s",
            ptsMs, range, standard, transfer, m == null ? "no-metrics" : m.summary());
    }

    static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
