package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java perceptual thumbnail matcher for Android 16 Google Photo Picker grids
 * where accessibility filenames are hidden.
 *
 * Uses a combined signature of:
 * - 16x16 average RGB color vector (palette & spatial color distribution)
 * - 9x8 grayscale difference hash (dHash, robust to scaling/recompression)
 * - Aspect-ratio aware comparison supporting BOTH full-frame and center-square-cropped
 *   thumbnails (matching Google Photo Picker's 3-column square grid).
 *
 * Zero Android dependencies so it is exhaustively tested on the JVM.
 */
public final class FlowPickerVisualMatcher {

    public static final int RGB_GRID = 16;
    public static final int DHASH_W = 9;
    public static final int DHASH_H = 8;

    public static final double DEFAULT_MIN_CONFIDENCE = 0.80;
    public static final double DEFAULT_MIN_MARGIN = 0.06;

    public static final double ATTACHMENT_MIN_CONFIDENCE = 0.72;

    private FlowPickerVisualMatcher() {
    }

    public static final class ImageSignature {
        public final float[] rgb; // length = RGB_GRID * RGB_GRID * 3, values 0..1
        public final long dHash;  // 64-bit difference hash
        public final int width;
        public final int height;

        public ImageSignature(float[] rgb, long dHash, int width, int height) {
            this.rgb = rgb;
            this.dHash = dHash;
            this.width = width;
            this.height = height;
        }
    }

    public static final class CandidateThumbnail {
        public final UiElementInfo element;
        public final ImageSignature signature;

        public CandidateThumbnail(UiElementInfo element, ImageSignature signature) {
            this.element = element;
            this.signature = signature;
        }
    }

    public static final class MatchResult {
        public final boolean matched;
        public final UiElementInfo bestElement;
        public final double bestScore;
        public final double secondBestScore;
        public final int candidateCount;
        public final boolean ambiguous;
        public final String reason;

        MatchResult(
            boolean matched,
            UiElementInfo bestElement,
            double bestScore,
            double secondBestScore,
            int candidateCount,
            boolean ambiguous,
            String reason
        ) {
            this.matched = matched;
            this.bestElement = bestElement;
            this.bestScore = bestScore;
            this.secondBestScore = secondBestScore;
            this.candidateCount = candidateCount;
            this.ambiguous = ambiguous;
            this.reason = reason != null ? reason : "";
        }
    }

    /** Computes a full-frame perceptual signature from ARGB pixels (row-major). */
    public static ImageSignature computeSignature(int[] argb, int width, int height) {
        return computeRegionSignature(argb, width, height, 0, 0, width, height);
    }

    /** Computes a center-square-cropped signature matching Photo Picker 1:1 grid thumbnails. */
    public static ImageSignature computeCenterSquareSignature(int[] argb, int width, int height) {
        if (argb == null || width <= 0 || height <= 0) {
            return null;
        }
        int side = Math.min(width, height);
        int cropX = (width - side) / 2;
        int cropY = (height - side) / 2;
        return computeRegionSignature(argb, width, height, cropX, cropY, side, side);
    }

    /** Computes a perceptual signature over a rectangular sub-region of an ARGB buffer. */
    public static ImageSignature computeRegionSignature(
        int[] argb,
        int imgWidth,
        int imgHeight,
        int regionX,
        int regionY,
        int regionW,
        int regionH
    ) {
        if (argb == null || imgWidth <= 0 || imgHeight <= 0 || regionW <= 0 || regionH <= 0
            || argb.length < (long) imgWidth * imgHeight) {
            return null;
        }
        int rx = Math.max(0, Math.min(regionX, imgWidth - 1));
        int ry = Math.max(0, Math.min(regionY, imgHeight - 1));
        int rw = Math.max(1, Math.min(regionW, imgWidth - rx));
        int rh = Math.max(1, Math.min(regionH, imgHeight - ry));

        // 16x16 area-averaged RGB vector
        float[] rgb = new float[RGB_GRID * RGB_GRID * 3];
        for (int gy = 0; gy < RGB_GRID; gy++) {
            int y0 = ry + (gy * rh) / RGB_GRID;
            int y1 = ry + ((gy + 1) * rh) / RGB_GRID;
            if (y1 <= y0) y1 = Math.min(ry + rh, y0 + 1);
            for (int gx = 0; gx < RGB_GRID; gx++) {
                int x0 = rx + (gx * rw) / RGB_GRID;
                int x1 = rx + ((gx + 1) * rw) / RGB_GRID;
                if (x1 <= x0) x1 = Math.min(rx + rw, x0 + 1);
                long rSum = 0L;
                long gSum = 0L;
                long bSum = 0L;
                int count = 0;
                for (int y = y0; y < y1; y++) {
                    int rowOff = y * imgWidth;
                    for (int x = x0; x < x1; x++) {
                        int px = argb[rowOff + x];
                        rSum += (px >>> 16) & 0xFF;
                        gSum += (px >>> 8) & 0xFF;
                        bSum += px & 0xFF;
                        count++;
                    }
                }
                int idx = (gy * RGB_GRID + gx) * 3;
                if (count > 0) {
                    rgb[idx] = (rSum / (float) count) / 255f;
                    rgb[idx + 1] = (gSum / (float) count) / 255f;
                    rgb[idx + 2] = (bSum / (float) count) / 255f;
                }
            }
        }

        // 9x8 grayscale difference hash
        double[][] gray = new double[DHASH_H][DHASH_W];
        for (int gy = 0; gy < DHASH_H; gy++) {
            int y0 = ry + (gy * rh) / DHASH_H;
            int y1 = ry + ((gy + 1) * rh) / DHASH_H;
            if (y1 <= y0) y1 = Math.min(ry + rh, y0 + 1);
            for (int gx = 0; gx < DHASH_W; gx++) {
                int x0 = rx + (gx * rw) / DHASH_W;
                int x1 = rx + ((gx + 1) * rw) / DHASH_W;
                if (x1 <= x0) x1 = Math.min(rx + rw, x0 + 1);
                double sum = 0.0;
                int count = 0;
                for (int y = y0; y < y1; y++) {
                    int rowOff = y * imgWidth;
                    for (int x = x0; x < x1; x++) {
                        int px = argb[rowOff + x];
                        int r = (px >>> 16) & 0xFF;
                        int g = (px >>> 8) & 0xFF;
                        int b = px & 0xFF;
                        sum += (0.299 * r) + (0.587 * g) + (0.114 * b);
                        count++;
                    }
                }
                gray[gy][gx] = count > 0 ? sum / count : 0.0;
            }
        }

        long hash = 0L;
        int bit = 0;
        for (int gy = 0; gy < DHASH_H; gy++) {
            for (int gx = 0; gx < DHASH_W - 1; gx++) {
                if (gray[gy][gx] > gray[gy][gx + 1]) {
                    hash |= (1L << bit);
                }
                bit++;
            }
        }

        return new ImageSignature(rgb, hash, rw, rh);
    }

    /** Returns combined similarity score 0.0..1.0 between two signatures (0.0 on stark mismatch). */
    public static double compare(ImageSignature reference, ImageSignature candidate) {
        if (reference == null || candidate == null || reference.rgb == null || candidate.rgb == null
            || reference.rgb.length != candidate.rgb.length) {
            return 0.0;
        }
        double colorDiffSum = 0.0;
        for (int i = 0; i < reference.rgb.length; i++) {
            colorDiffSum += Math.abs(reference.rgb[i] - candidate.rgb[i]);
        }
        double rgbSim = 1.0 - (colorDiffSum / reference.rgb.length);

        int hamming = Long.bitCount(reference.dHash ^ candidate.dHash);
        double dHashSim = 1.0 - (hamming / 64.0);

        // Guard against flat single-color tiles matching via degenerate dHash = 0.
        if (isNearlyUniform(candidate.rgb) && !isNearlyUniform(reference.rgb)) {
            return 0.0;
        }
        if (rgbSim < 0.80) {
            return rgbSim * 0.6;
        }
        if (dHashSim < 0.68) {
            return Math.min(rgbSim, dHashSim) * 0.75;
        }
        return (0.58 * rgbSim) + (0.42 * dHashSim);
    }

    /** Compares a candidate against both full-frame and center-square-cropped source signatures. */
    public static double bestSimilarity(
        ImageSignature sourceFull,
        ImageSignature sourceSquare,
        ImageSignature candidate
    ) {
        double sFull = sourceFull != null ? compare(sourceFull, candidate) : 0.0;
        double sSq = sourceSquare != null ? compare(sourceSquare, candidate) : 0.0;
        return Math.max(sFull, sSq);
    }

    /**
     * Finds a UNIQUE visual thumbnail match from Photo Picker grid candidates.
     * Rejects low-confidence matches AND ambiguous ties (never picks a random/first thumbnail).
     */
    public static MatchResult findUniqueThumbnailMatch(
        List<CandidateThumbnail> candidates,
        ImageSignature sourceFull,
        ImageSignature sourceSquare,
        double minConfidence,
        double minMargin
    ) {
        if (candidates == null || candidates.isEmpty() || (sourceFull == null && sourceSquare == null)) {
            return new MatchResult(false, null, 0.0, 0.0, 0, false, "NO_CANDIDATES");
        }
        List<CandidateThumbnail> valid = new ArrayList<>();
        for (CandidateThumbnail c : candidates) {
            if (c != null && c.element != null && c.signature != null) {
                valid.add(c);
            }
        }
        if (valid.isEmpty()) {
            return new MatchResult(false, null, 0.0, 0.0, 0, false, "NO_VALID_SIGNATURES");
        }

        CandidateThumbnail best = null;
        double bestScore = -1.0;
        double secondBest = -1.0;

        for (CandidateThumbnail c : valid) {
            double score = bestSimilarity(sourceFull, sourceSquare, c.signature);
            if (score > bestScore) {
                secondBest = bestScore;
                bestScore = score;
                best = c;
            } else if (score > secondBest) {
                secondBest = score;
            }
        }

        if (secondBest < 0.0) {
            secondBest = 0.0;
        }
        if (best == null || bestScore < minConfidence) {
            return new MatchResult(
                false, null, Math.max(0.0, bestScore), secondBest, valid.size(), false,
                String.format(java.util.Locale.US, "LOW_CONFIDENCE (best=%.3f < %.3f)", Math.max(0.0, bestScore), minConfidence)
            );
        }
        if (valid.size() > 1 && (bestScore - secondBest) < minMargin) {
            return new MatchResult(
                false, null, bestScore, secondBest, valid.size(), true,
                String.format(java.util.Locale.US, "AMBIGUOUS_VISUAL_MATCH (best=%.3f, second=%.3f, margin=%.3f < %.3f)",
                    bestScore, secondBest, bestScore - secondBest, minMargin)
            );
        }
        return new MatchResult(
            true, best.element, bestScore, secondBest, valid.size(), false,
            String.format(java.util.Locale.US, "MATCH (score=%.3f, second=%.3f, candidates=%d)",
                bestScore, secondBest, valid.size())
        );
    }

    private static boolean isNearlyUniform(float[] rgb) {
        if (rgb == null || rgb.length < 3) return true;
        float r0 = rgb[0], g0 = rgb[1], b0 = rgb[2];
        double diff = 0.0;
        int pixels = rgb.length / 3;
        for (int i = 0; i < rgb.length; i += 3) {
            diff += Math.abs(rgb[i] - r0) + Math.abs(rgb[i + 1] - g0) + Math.abs(rgb[i + 2] - b0);
        }
        double avgDiff = diff / (pixels * 3.0);
        return avgDiff < 0.025;
    }
}
