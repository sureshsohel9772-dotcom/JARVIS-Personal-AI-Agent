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
    /** Lower confidence bound when matched after luminance/dimming normalization with strong structural dHash. */
    public static final double ATTACHMENT_DIMMED_MIN_CONFIDENCE = 0.70;
    public static final double ATTACHMENT_DIMMED_MIN_DHASH = 0.75;
    /** Contradictory-scene identity threshold required before EVER claiming VERIFIED_WRONG. */
    public static final double CONTRADICTORY_SCENE_MIN_SCORE = 0.78;
    public static final double CONTRADICTORY_SCENE_MIN_MARGIN = 0.14;

    public static final String VERDICT_VERIFIED_CORRECT = "VERIFIED_CORRECT";
    public static final String VERDICT_VERIFIED_WRONG = "VERIFIED_WRONG";
    public static final String VERDICT_INCONCLUSIVE = "INCONCLUSIVE";
    public static final String VERDICT_UPLOAD_PENDING = "UPLOAD_PENDING";
    public static final String VERDICT_SCREENSHOT_UNAVAILABLE = "SCREENSHOT_UNAVAILABLE";

    /** Maps accessibility display coordinates into screenshot bitmap pixel coordinates safely. */
    public static final class CoordTransform {
        public final int displayW;
        public final int displayH;
        public final int screenshotW;
        public final int screenshotH;
        public final double scaleX;
        public final double scaleY;
        public final int offsetX;
        public final int offsetY;

        public CoordTransform(
            int displayW, int displayH, int screenshotW, int screenshotH, int offsetX, int offsetY
        ) {
            this.displayW = displayW > 0 ? displayW : screenshotW;
            this.displayH = displayH > 0 ? displayH : screenshotH;
            this.screenshotW = screenshotW > 0 ? screenshotW : this.displayW;
            this.screenshotH = screenshotH > 0 ? screenshotH : this.displayH;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.scaleX = this.displayW > 0 ? (this.screenshotW / (double) this.displayW) : 1.0;
            this.scaleY = this.displayH > 0 ? (this.screenshotH / (double) this.displayH) : 1.0;
        }

        public int[] mapBounds(int left, int top, int right, int bottom) {
            int l = (int) Math.round((left - offsetX) * scaleX);
            int t = (int) Math.round((top - offsetY) * scaleY);
            int r = (int) Math.round((right - offsetX) * scaleX);
            int b = (int) Math.round((bottom - offsetY) * scaleY);
            l = Math.max(0, Math.min(l, Math.max(0, screenshotW - 1)));
            t = Math.max(0, Math.min(t, Math.max(0, screenshotH - 1)));
            r = Math.max(l + 1, Math.min(r, Math.max(1, screenshotW)));
            b = Math.max(t + 1, Math.min(b, Math.max(1, screenshotH)));
            return new int[]{l, t, r, b};
        }

        public String toDiagnosticString() {
            return String.format(java.util.Locale.US,
                "sx=%.3f,sy=%.3f,ox=%d,oy=%d", scaleX, scaleY, offsetX, offsetY);
        }
    }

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
        public final List<ImageSignature> variants;

        public CandidateThumbnail(UiElementInfo element, ImageSignature signature) {
            this(element, signature, java.util.Collections.emptyList());
        }

        public CandidateThumbnail(UiElementInfo element, ImageSignature signature, List<ImageSignature> variants) {
            this.element = element;
            this.signature = signature;
            this.variants = variants != null ? new ArrayList<>(variants) : java.util.Collections.emptyList();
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

    /** Structured outcome for Google Flow composer attachment verification. */
    public static final class AttachmentMatchResult {
        public final boolean matched;
        public final boolean wrongAttachment;
        public final double bestScore;
        public final double secondBestScore;
        public final int candidateCount;
        public final String bestBounds;
        public final String method;
        public final String failureReason;

        public AttachmentMatchResult(
            boolean matched,
            boolean wrongAttachment,
            double bestScore,
            double secondBestScore,
            int candidateCount,
            String bestBounds,
            String method,
            String failureReason
        ) {
            this.matched = matched;
            this.wrongAttachment = wrongAttachment;
            this.bestScore = bestScore;
            this.secondBestScore = secondBestScore;
            this.candidateCount = candidateCount;
            this.bestBounds = bestBounds != null ? bestBounds : "";
            this.method = method != null ? method : "";
            this.failureReason = failureReason != null ? failureReason : "";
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
     * Computes a rounded-corner-safe inner crop signature (trims outer insetFraction on each side)
     * so rounded thumbnail corners, faint borders, and small corner X overlays do not skew matching.
     */
    public static ImageSignature computeInsetSignature(
        int[] argb,
        int width,
        int height,
        double insetFraction
    ) {
        if (argb == null || width <= 0 || height <= 0) {
            return null;
        }
        double clamped = Math.max(0.0, Math.min(0.22, insetFraction));
        int ix = (int) Math.round(width * clamped);
        int iy = (int) Math.round(height * clamped);
        int rw = Math.max(1, width - (ix * 2));
        int rh = Math.max(1, height - (iy * 2));
        return computeRegionSignature(argb, width, height, ix, iy, rw, rh);
    }

    /**
     * Builds reference signatures covering full frame, center square crop, and center 4:3/3:4 crops
     * (handles 16:9 / 2048x1152 images cropped into square/rounded thumbnails in Google Flow composer).
     */
    public static List<ImageSignature> buildComposerReferenceSignatures(int[] argb, int width, int height) {
        List<ImageSignature> refs = new ArrayList<>();
        if (argb == null || width <= 0 || height <= 0 || argb.length < (long) width * height) {
            return refs;
        }
        ImageSignature full = computeSignature(argb, width, height);
        if (full != null) refs.add(full);
        ImageSignature centerSq = computeCenterSquareSignature(argb, width, height);
        if (centerSq != null) refs.add(centerSq);
        // Slightly wider/taller center crops (handles 4:3, 5:4, and mild aspect-ratio crops)
        double aspect = width / (double) Math.max(1, height);
        if (aspect > 1.25) {
            int cropW = Math.min(width, (int) Math.round(height * 1.25));
            int x0 = (width - cropW) / 2;
            ImageSignature midWide = computeRegionSignature(argb, width, height, x0, 0, cropW, height);
            if (midWide != null) refs.add(midWide);
        } else if (aspect < 0.80) {
            int cropH = Math.min(height, (int) Math.round(width * 1.25));
            int y0 = (height - cropH) / 2;
            ImageSignature midTall = computeRegionSignature(argb, width, height, 0, y0, width, cropH);
            if (midTall != null) refs.add(midTall);
        }
        ImageSignature insetSq = computeInsetSignature(
            argb, width, height, 0.08
        );
        if (insetSq != null) refs.add(insetSq);
        // Also compare center-square inset (rounded square crop of landscape 2048x1152 image).
        int side = Math.min(width, height);
        int cropX = (width - side) / 2;
        int cropY = (height - side) / 2;
        int insetSide = Math.max(1, (int) Math.round(side * 0.84));
        int inX = cropX + ((side - insetSide) / 2);
        int inY = cropY + ((side - insetSide) / 2);
        ImageSignature centerSqInset = computeRegionSignature(argb, width, height, inX, inY, insetSide, insetSide);
        if (centerSqInset != null) refs.add(centerSqInset);
        return refs;
    }

    /**
     * Returns true when a pixel crop has meaningful visual detail (rejects flat dark UI backgrounds,
     * keyboard backdrops, solid toolbar strips, and empty rounded cards).
     */
    public static boolean isLikelyImageRegion(int[] argb, int width, int height) {
        if (argb == null || width < 16 || height < 16 || argb.length < (long) width * height) {
            return false;
        }
        // High variance alone is not image evidence: a gray Video chip, '+' or prompt glyphs
        // on Flow's near-black surface can be very high contrast with only 2–6% lit pixels.
        // Use a denser sample before the existing texture check; keep colorful and richly lit art.
        if (isSparseDarkComposerUi(argb, width, height)) return false;
        int stepX = Math.max(1, width / 16);
        int stepY = Math.max(1, height / 16);
        double lumSum = 0.0, lumSqSum = 0.0;
        double satSum = 0.0;
        int count = 0;
        for (int y = height / 10; y < height - height / 10; y += stepY) {
            int row = y * width;
            for (int x = width / 10; x < width - width / 10; x += stepX) {
                int px = argb[row + x];
                int r = (px >>> 16) & 0xFF;
                int g = (px >>> 8) & 0xFF;
                int b = px & 0xFF;
                double lum = (0.299 * r) + (0.587 * g) + (0.114 * b);
                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                lumSum += lum;
                lumSqSum += lum * lum;
                satSum += (maxC - minC);
                count++;
            }
        }
        if (count < 16) return false;
        double meanLum = lumSum / count;
        double stdLum = Math.sqrt(Math.max(0.0, (lumSqSum / count) - (meanLum * meanLum)));
        double meanSat = satSum / count;
        return stdLum >= 14.0 || meanSat >= 18.0;
    }

    /**
     * A mostly near-black neutral surface with sparse bright glyphs is UI chrome, not a
     * trustworthy attachment thumbnail. Dense sampling avoids the 16-point stride aliasing
     * seen on Moto G96: the real Video-mode crop had 97% dark pixels and ~2% lit glyphs.
     * This is only a candidate rejection heuristic, never proof of a wrong image.
     */
    static boolean isSparseDarkComposerUi(int[] argb, int width, int height) {
        if (argb == null || width < 16 || height < 16 || argb.length < (long) width * height) return false;
        int sx = Math.max(1, width / 64);
        int sy = Math.max(1, height / 64);
        int darkNeutral = 0, bright = 0, colorful = 0, total = 0;
        for (int y = 0; y < height; y += sy) {
            for (int x = 0; x < width; x += sx) {
                int px = argb[y * width + x];
                int r = (px >>> 16) & 255, g = (px >>> 8) & 255, b = px & 255;
                int lum = (r * 299 + g * 587 + b * 114) / 1000;
                int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                if (lum < 64 && chroma < 24) darkNeutral++;
                if (lum > 90) bright++;
                if (chroma > 25) colorful++;
                total++;
            }
        }
        return total > 0 && darkNeutral >= total * 0.90
            && bright <= total * 0.08 && colorful <= total * 0.02;
    }

    /**
     * Flow's rounded gray placeholder during upload is a genuine occupied slot, NOT an
     * image identity match and NOT an empty composer. Use only on a known composer
     * thumbnail-sized region above the prompt. The center is flat gray, corners darker.
     */
    static boolean isPendingComposerThumbnail(int[] argb, int width, int height) {
        if (argb == null || width < 48 || height < 48 || argb.length < (long) width * height
            || width / (double) height < 0.8 || width / (double) height > 1.25) return false;
        double sum = 0, sumSq = 0, chroma = 0;
        int n = 0;
        for (int y = height / 4; y < height * 3 / 4; y += Math.max(1, height / 24)) {
            for (int x = width / 4; x < width * 3 / 4; x += Math.max(1, width / 24)) {
                int p = argb[y * width + x], r = (p >>> 16) & 255, g = (p >>> 8) & 255, b = p & 255;
                double l = (r + g + b) / 3.0;
                sum += l; sumSq += l * l; chroma += Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)); n++;
            }
        }
        if (n == 0) return false;
        double mean = sum / n;
        double std = Math.sqrt(Math.max(0, sumSq / n - mean * mean));
        if (mean < 28 || mean > 105 || std > 7 || chroma / n > 18) return false;
        // Rounded corners should expose the darker composer background.
        double corners = 0;
        int count = 0;
        for (int y = 0; y < Math.max(2, height / 10); y++) {
            for (int x = 0; x < Math.max(2, width / 10); x++) {
                int[] p = {argb[y * width + x], argb[y * width + width - 1 - x],
                    argb[(height - 1 - y) * width + x], argb[(height - 1 - y) * width + width - 1 - x]};
                for (int c : p) { corners += (((c >>> 16) & 255) + ((c >>> 8) & 255) + (c & 255)) / 3.0; count++; }
            }
        }
        return count > 0 && mean - corners / count >= 10;
    }

    /**
     * Detects and trims uniform padding/letterbox bands around a fit-cropped thumbnail inside a
     * rounded square container. Returns [x, y, w, h] or null if no significant padding exists.
     */
    public static int[] detectTrimmedContentRect(int[] argb, int width, int height) {
        if (argb == null || width < 24 || height < 24 || argb.length < (long) width * height) {
            return null;
        }
        // Sample border reference color from midpoint edges (avoids rounded corner cutouts).
        int top = 0, bottom = height - 1, left = 0, right = width - 1;
        int maxTrimY = height / 4;
        int maxTrimX = width / 4;
        while (top < maxTrimY && isRowNearlyUniform(argb, width, top, width / 6, width - width / 6)) {
            top++;
        }
        while (bottom > height - 1 - maxTrimY && isRowNearlyUniform(argb, width, bottom, width / 6, width - width / 6)) {
            bottom--;
        }
        while (left < maxTrimX && isColNearlyUniform(argb, width, height, left, height / 6, height - height / 6)) {
            left++;
        }
        while (right > width - 1 - maxTrimX && isColNearlyUniform(argb, width, height, right, height / 6, height - height / 6)) {
            right--;
        }
        int tw = right - left + 1;
        int th = bottom - top + 1;
        if (tw < width / 2 || th < height / 2) return null;
        if (top == 0 && left == 0 && tw == width && th == height) return null;
        return new int[]{left, top, tw, th};
    }

    private static boolean isRowNearlyUniform(int[] argb, int width, int y, int x0, int x1) {
        int base = argb[y * width + Math.max(0, x0)];
        int br = (base >>> 16) & 0xFF, bg = (base >>> 8) & 0xFF, bb = base & 0xFF;
        int step = Math.max(1, (x1 - x0) / 16);
        for (int x = x0; x < x1; x += step) {
            int px = argb[y * width + x];
            int diff = Math.abs(((px >>> 16) & 0xFF) - br)
                + Math.abs(((px >>> 8) & 0xFF) - bg)
                + Math.abs((px & 0xFF) - bb);
            if (diff > 28) return false;
        }
        return true;
    }

    private static boolean isColNearlyUniform(int[] argb, int width, int height, int x, int y0, int y1) {
        int base = argb[Math.max(0, y0) * width + x];
        int br = (base >>> 16) & 0xFF, bg = (base >>> 8) & 0xFF, bb = base & 0xFF;
        int step = Math.max(1, (y1 - y0) / 16);
        for (int y = y0; y < y1; y += step) {
            int px = argb[y * width + x];
            int diff = Math.abs(((px >>> 16) & 0xFF) - br)
                + Math.abs(((px >>> 8) & 0xFF) - bg)
                + Math.abs((px & 0xFF) - bb);
            if (diff > 28) return false;
        }
        return true;
    }

    /**
     * Classifies attachment identity into VERIFIED_CORRECT, VERIFIED_WRONG, or INCONCLUSIVE.
     * NEVER classifies a low similarity score alone (e.g. 0.174 on a dark/cropped strip) as VERIFIED_WRONG;
     * requires reliable contradictory evidence (a different scene clearly beating the expected scene).
     */
    public static String classifyAttachmentIdentity(
        double expectedScore,
        double bestOtherSceneScore,
        boolean fromSpeculativeStrip,
        boolean candidateIsImageLike,
        boolean dimmedNormalized
    ) {
        double threshold = dimmedNormalized ? ATTACHMENT_DIMMED_MIN_CONFIDENCE : ATTACHMENT_MIN_CONFIDENCE;
        if (expectedScore >= threshold
            && (bestOtherSceneScore < CONTRADICTORY_SCENE_MIN_SCORE
                || expectedScore >= bestOtherSceneScore - 0.04)) {
            return VERDICT_VERIFIED_CORRECT;
        }
        if (!fromSpeculativeStrip
            && candidateIsImageLike
            && bestOtherSceneScore >= CONTRADICTORY_SCENE_MIN_SCORE
            && (bestOtherSceneScore - expectedScore) >= CONTRADICTORY_SCENE_MIN_MARGIN) {
            return VERDICT_VERIFIED_WRONG;
        }
        return VERDICT_INCONCLUSIVE;
    }

    /**
     * Brightness/contrast-tolerant similarity for dimmed, darkened, or semi-transparent
     * upload/preview thumbnails in Google Flow composer while still rejecting unrelated images
     * or flat uniform placeholders.
     */
    public static double compareDimmedTolerant(ImageSignature reference, ImageSignature candidate) {
        if (reference == null || candidate == null || reference.rgb == null || candidate.rgb == null
            || reference.rgb.length != candidate.rgb.length) {
            return 0.0;
        }
        if (isNearlyUniform(candidate.rgb) && !isNearlyUniform(reference.rgb)) {
            return 0.0;
        }
        double direct = compare(reference, candidate);
        if (direct >= ATTACHMENT_MIN_CONFIDENCE) {
            return direct;
        }
        int hamming = Long.bitCount(reference.dHash ^ candidate.dHash);
        double dHashSim = 1.0 - (hamming / 64.0);
        // Require solid structural match before applying luminance normalization (prevents false positives).
        if (dHashSim < ATTACHMENT_DIMMED_MIN_DHASH) {
            return direct;
        }
        double refMean = meanValue(reference.rgb);
        double candMean = meanValue(candidate.rgb);
        if (candMean < 0.04 || refMean < 0.04) {
            return direct;
        }
        double scale = Math.max(0.45, Math.min(2.25, refMean / candMean));
        double normDiffSum = 0.0;
        for (int i = 0; i < reference.rgb.length; i++) {
            double scaled = Math.min(1.0, candidate.rgb[i] * scale);
            normDiffSum += Math.abs(reference.rgb[i] - scaled);
        }
        double normRgbSim = 1.0 - (normDiffSum / reference.rgb.length);
        // Also check zero-mean chromaticity/contrast correlation (robust to dark scrim overlays).
        if (normRgbSim < 0.78) {
            return direct;
        }
        double dimmedScore = (0.52 * normRgbSim) + (0.48 * dHashSim);
        // Cap slightly below identical-brightness match unless really strong.
        return Math.max(direct, Math.min(0.95, dimmedScore * 0.96));
    }

    /**
     * Evaluates a composer thumbnail candidate against one or more reference signature sets
     * (e.g., original source + published JPEG fallback) using raw, fit-padded trim, rounded-corner
     * inset, and dimmed-preview-normalized comparisons.
     */
    public static double bestComposerAttachmentSimilarity(
        List<ImageSignature> referenceSignatures,
        int[] candidateArgb,
        int candWidth,
        int candHeight,
        StringBuilder matchedVariantOut
    ) {
        if (referenceSignatures == null || referenceSignatures.isEmpty()
            || candidateArgb == null || candWidth <= 0 || candHeight <= 0) {
            return 0.0;
        }
        ImageSignature candFull = computeSignature(candidateArgb, candWidth, candHeight);
        ImageSignature candInset10 = computeInsetSignature(candidateArgb, candWidth, candHeight, 0.10);
        ImageSignature candInset16 = computeInsetSignature(candidateArgb, candWidth, candHeight, 0.16);
        ImageSignature candFitTrim = null;
        int[] trim = detectTrimmedContentRect(candidateArgb, candWidth, candHeight);
        if (trim != null) {
            candFitTrim = computeRegionSignature(
                candidateArgb, candWidth, candHeight, trim[0], trim[1], trim[2], trim[3]
            );
        }
        ImageSignature candSqInset = null;
        double aspect = candWidth / (double) Math.max(1, candHeight);
        if (aspect > 1.25 || aspect < 0.80) {
            int side = Math.min(candWidth, candHeight);
            int cx = (candWidth - side) / 2;
            int cy = (candHeight - side) / 2;
            int ins = Math.max(1, (int) Math.round(side * 0.84));
            candSqInset = computeRegionSignature(
                candidateArgb, candWidth, candHeight,
                cx + (side - ins) / 2, cy + (side - ins) / 2, ins, ins
            );
        }
        double best = 0.0;
        String variant = "NONE";
        ImageSignature[] candVars = {candFull, candFitTrim, candInset10, candInset16, candSqInset};
        String[] varNames = {"FULL", "FIT_TRIM", "ROUNDED_INSET_10", "ROUNDED_INSET_16", "CENTER_SQ_INSET"};
        for (ImageSignature ref : referenceSignatures) {
            if (ref == null) continue;
            for (int i = 0; i < candVars.length; i++) {
                ImageSignature c = candVars[i];
                if (c == null) continue;
                double raw = compare(ref, c);
                if (raw > best) {
                    best = raw;
                    variant = varNames[i];
                }
                double dimmed = compareDimmedTolerant(ref, c);
                if (dimmed > best) {
                    best = dimmed;
                    variant = varNames[i] + "_DIMMED_NORM";
                }
            }
        }
        if (matchedVariantOut != null) {
            matchedVariantOut.setLength(0);
            matchedVariantOut.append(variant);
        }
        return best;
    }

    private static double meanValue(float[] rgb) {
        if (rgb == null || rgb.length == 0) return 0.0;
        double sum = 0.0;
        for (float v : rgb) sum += v;
        return sum / rgb.length;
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
        return findUniqueThumbnailMatch(candidates, java.util.Arrays.asList(sourceFull, sourceSquare),
            minConfidence, minMargin);
    }

    /** Rank each distinct tile only once over its crop variants; preserve the same confidence/margin gates. */
    public static MatchResult findUniqueThumbnailMatch(
        List<CandidateThumbnail> candidates, List<ImageSignature> references,
        double minConfidence, double minMargin
    ) {
        boolean hasReference = false;
        if (references != null) for (ImageSignature ref : references) if (ref != null) hasReference = true;
        if (candidates == null || candidates.isEmpty() || !hasReference) {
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
            double score = 0.0;
            for (ImageSignature reference : references) {
                score = Math.max(score, compare(reference, c.signature));
                for (ImageSignature variant : c.variants) {
                    score = Math.max(score, compare(reference, variant));
                }
            }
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

    /** Confidence threshold for crop-aware multi-variant picker thumbnail matching inside Photo Picker. */
    public static final double PICKER_CROP_MIN_CONFIDENCE = 0.74;

    /**
     * Multi-reference, crop-aware picker thumbnail matcher supporting full frame, center-square crop,
     * mild aspect-ratio crops, fit-trimmed padding, rounded-corner insets, and JPEG-fallback refs.
     * Rejects nearly-uniform/empty tiles and ambiguous multi-candidate ties.
     */
    public static MatchResult findUniquePickerThumbnailMatch(
        List<CandidateThumbnail> candidates,
        List<ImageSignature> referenceSignatures,
        double minConfidence,
        double minMargin
    ) {
        if (candidates == null || candidates.isEmpty()
            || referenceSignatures == null || referenceSignatures.isEmpty()) {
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
            double score = 0.0;
            for (ImageSignature ref : referenceSignatures) {
                if (ref == null) continue;
                double direct = compare(ref, c.signature);
                if (direct > score) score = direct;
                double dimmed = compareDimmedTolerant(ref, c.signature);
                if (dimmed > score) score = dimmed;
            }
            if (score > bestScore) {
                secondBest = bestScore;
                bestScore = score;
                best = c;
            } else if (score > secondBest) {
                secondBest = score;
            }
        }
        if (secondBest < 0.0) secondBest = 0.0;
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

    /**
     * Evaluates a raw ARGB picker tile crop against multiple reference signatures (source + JPEG fallback)
     * using full, fit-trimmed, rounded-corner inset, and aspect-ratio-safe crops.
     */
    public static double bestPickerThumbnailSimilarity(
        List<ImageSignature> referenceSignatures,
        int[] tileArgb,
        int tileW,
        int tileH,
        StringBuilder matchedVariantOut
    ) {
        return bestComposerAttachmentSimilarity(referenceSignatures, tileArgb, tileW, tileH, matchedVariantOut);
    }

    /**
     * Screenshot-based fallback that detects a single isolated visible thumbnail tile inside the
     * Android 16 Photo Picker grid area (between header ~14% and footer ~84%) when accessibility
     * nodes omit thumbnail bounds or labels. Returns [left, top, right, bottom] or null if empty,
     * uniform, or multiple distinct tile regions exist.
     */
    public static int[] detectSingleThumbnailGridBounds(int[] screenArgb, int screenW, int screenH) {
        if (screenArgb == null || screenW < 120 || screenH < 240
            || screenArgb.length < (long) screenW * screenH) {
            return null;
        }
        int scanTop = (int) (screenH * 0.14);
        int scanBottom = (int) (screenH * 0.82);
        // Sample dominant background color from bottom-right/mid-right safe area of the grid region.
        int bgSample = screenArgb[(scanBottom - 4) * screenW + (screenW - 8)];
        int bgR = (bgSample >>> 16) & 0xFF;
        int bgG = (bgSample >>> 8) & 0xFF;
        int bgB = bgSample & 0xFF;

        // Coarse cell map (2px..8px step) to detect contiguous foreground blocks.
        int step = Math.max(4, Math.min(screenW, screenH) / 60);
        int cols = screenW / step;
        int rows = (scanBottom - scanTop) / step;
        if (cols < 6 || rows < 6) return null;

        boolean[][] fg = new boolean[rows][cols];
        int fgCount = 0;
        for (int r = 0; r < rows; r++) {
            int y = scanTop + r * step + step / 2;
            int rowOff = y * screenW;
            for (int c = 0; c < cols; c++) {
                int x = c * step + step / 2;
                int px = screenArgb[rowOff + x];
                int diff = Math.abs(((px >>> 16) & 0xFF) - bgR)
                    + Math.abs(((px >>> 8) & 0xFF) - bgG)
                    + Math.abs((px & 0xFF) - bgB);
                if (diff > 36) {
                    fg[r][c] = true;
                    fgCount++;
                }
            }
        }
        if (fgCount < 4) return null;

        // Connected components (4-neighborhood) to verify EXACTLY ONE substantial tile exists.
        boolean[][] visited = new boolean[rows][cols];
        int[] bestBox = null;
        int substantialComponents = 0;
        int minCompCells = Math.max(6, (cols * rows) / 60);
        int[] qR = new int[rows * cols];
        int[] qC = new int[rows * cols];

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (!fg[r][c] || visited[r][c]) continue;
                int head = 0, tail = 0;
                qR[tail] = r; qC[tail] = c; tail++;
                visited[r][c] = true;
                int minR = r, maxR = r, minC = c, maxC = c;
                while (head < tail) {
                    int cr = qR[head], cc = qC[head]; head++;
                    if (cr < minR) minR = cr;
                    if (cr > maxR) maxR = cr;
                    if (cc < minC) minC = cc;
                    if (cc > maxC) maxC = cc;
                    if (cr > 0 && fg[cr - 1][cc] && !visited[cr - 1][cc]) {
                        visited[cr - 1][cc] = true; qR[tail] = cr - 1; qC[tail] = cc; tail++;
                    }
                    if (cr + 1 < rows && fg[cr + 1][cc] && !visited[cr + 1][cc]) {
                        visited[cr + 1][cc] = true; qR[tail] = cr + 1; qC[tail] = cc; tail++;
                    }
                    if (cc > 0 && fg[cr][cc - 1] && !visited[cr][cc - 1]) {
                        visited[cr][cc - 1] = true; qR[tail] = cr; qC[tail] = cc - 1; tail++;
                    }
                    if (cc + 1 < cols && fg[cr][cc + 1] && !visited[cr][cc + 1]) {
                        visited[cr][cc + 1] = true; qR[tail] = cr; qC[tail] = cc + 1; tail++;
                    }
                }
                if (tail < minCompCells) continue;
                int l = minC * step;
                int t = scanTop + minR * step;
                int right = Math.min(screenW, (maxC + 1) * step);
                int bottom = Math.min(scanBottom, scanTop + (maxR + 1) * step);
                int bw = right - l;
                int bh = bottom - t;
                // Thumbnail tiles in 1/2/3-column grids are roughly square (0.55..1.90) and 16%..60% of width.
                double ratio = bw / (double) Math.max(1, bh);
                if (bw < screenW * 0.16 || bw > screenW * 0.60) continue;
                if (bh < screenW * 0.16 || bh > screenW * 0.72) continue;
                if (ratio < 0.55 || ratio > 1.90) continue;
                substantialComponents++;
                bestBox = new int[]{l, t, right, bottom};
            }
        }
        return substantialComponents == 1 ? bestBox : null;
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

