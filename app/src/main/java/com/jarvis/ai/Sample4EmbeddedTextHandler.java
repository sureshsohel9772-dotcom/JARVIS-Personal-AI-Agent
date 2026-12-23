package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import com.google.mlkit.vision.text.Text;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Safe embedded-text analyzer and conservative margin-band derivative creator (Version 1012).
 *
 * Guarantees:
 * - Original verified source images are NEVER modified.
 * - Detects embedded text via OCR bounding boxes + pixel-level white-gutter separation check.
 * - Creates a separate rendering derivative ONLY when a text block sits cleanly inside an
 *   isolated outer white margin band (separated from illustration artwork by a pure-white gutter)
 *   AND contains ZERO numerical facts, currency symbols, or percentages.
 * - Whenever removal is ambiguous or risks touching artwork/numbers, preserves the original image
 *   untouched, marks the scene to suppress duplicate native Hindi overlays, and reports it honestly.
 */
final class Sample4EmbeddedTextHandler {

    static final String ACTION_NONE = "NO_EMBEDDED_TEXT";
    static final String ACTION_MINOR_IGNORED = "MINOR_OCR_NOISE_IGNORED";
    static final String ACTION_SAFE_MARGIN_CLEANED = "SAFE_MARGIN_DERIVATIVE_CLEANED";
    static final String ACTION_PRESERVED_DUPLICATE_SUPPRESSED = "PRESERVED_ORIGINAL_DUPLICATE_SUPPRESSED";

    /** Bounding box detected by OCR (or pure-Java tests). */
    static final class TextRegion {
        final int left, top, right, bottom;
        final String text;
        TextRegion(int left, int top, int right, int bottom, String text) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.text = text == null ? "" : text;
        }

        boolean hasImportantFact() {
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                if (Character.isDigit(cp) || cp == '₹' || cp == '%' || cp == '$') return true;
                i += Character.charCount(cp);
            }
            return false;
        }

        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
    }

    static final class HandlingResult {
        final int sceneNumber;
        final String action;
        final File effectiveFile;
        final boolean suppressDuplicateNativeLabel;
        final int cleanedRegionCount;
        final int preservedRegionCount;
        final String detail;

        HandlingResult(int sceneNumber, String action, File effectiveFile,
                       boolean suppressDuplicateNativeLabel, int cleanedRegionCount,
                       int preservedRegionCount, String detail) {
            this.sceneNumber = sceneNumber;
            this.action = action;
            this.effectiveFile = effectiveFile;
            this.suppressDuplicateNativeLabel = suppressDuplicateNativeLabel;
            this.cleanedRegionCount = cleanedRegionCount;
            this.preservedRegionCount = preservedRegionCount;
            this.detail = detail == null ? "" : detail;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("action", action);
                o.put("suppressDuplicateNativeLabel", suppressDuplicateNativeLabel);
                o.put("cleanedRegionCount", cleanedRegionCount);
                o.put("preservedRegionCount", preservedRegionCount);
                o.put("detail", detail);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    private Sample4EmbeddedTextHandler() {}

    /** Converts ML Kit TextBlock detections into pure-Java TextRegions. */
    static List<TextRegion> fromMlKit(Text hindiResult, Text latinResult) {
        List<TextRegion> out = new ArrayList<>();
        collectBlocks(hindiResult, out);
        collectBlocks(latinResult, out);
        return out;
    }

    private static void collectBlocks(Text result, List<TextRegion> out) {
        if (result == null) return;
        for (Text.TextBlock block : result.getTextBlocks()) {
            Rect box = block.getBoundingBox();
            String txt = block.getText();
            if (box != null && txt != null && !txt.trim().isEmpty()) {
                out.add(new TextRegion(box.left, box.top, box.right, box.bottom, txt));
            }
        }
    }

    /**
     * Pure-pixel check verifying whether a region is strictly inside an outer margin band
     * separated from the illustration by a clean white gutter on the inner edge.
     */
    static boolean isSafeIsolatedMarginText(int[] pixels, int w, int h, TextRegion region) {
        if (pixels == null || w < 64 || h < 64 || region == null) return false;
        if (region.hasImportantFact()) return false;
        if (region.width() <= 0 || region.height() <= 0) return false;
        if (region.height() > h * 0.16f) return false; // Too tall to be an isolated margin label

        boolean inTopBand = region.bottom <= h * 0.18f;
        boolean inBottomBand = region.top >= h * 0.82f;
        if (!inTopBand && !inBottomBand) return false; // Inside main artwork area -> unsafe to erase!

        // Check that there is a genuine pure-white horizontal gutter separating the text band from main artwork.
        int pad = Math.max(4, Math.round(h * 0.012f));
        int gutterStart = inTopBand ? Math.min(h - 1, region.bottom + 2) : Math.max(0, region.top - pad - 2);
        int gutterEnd = inTopBand ? Math.min(h, region.bottom + 2 + pad) : Math.max(0, region.top - 2);
        if (gutterEnd <= gutterStart) return false;

        int whiteRows = 0;
        for (int y = gutterStart; y < gutterEnd; y++) {
            int nonWhite = 0;
            for (int x = 0; x < w; x += 2) {
                if (!Sample4ArtworkSlots.whiteEnough(pixels[y * w + x])) nonWhite++;
            }
            if (nonWhite <= 2) whiteRows++;
        }
        return whiteRows >= Math.max(3, (gutterEnd - gutterStart) / 2);
    }

    /**
     * Evaluates detected OCR regions on an already-normalized image and creates a separate
     * derivative ONLY when every substantial region can be safely erased without risking artwork.
     */
    static HandlingResult analyzeAndClean(
        int sceneNumber,
        File effectiveInput,
        Bitmap bitmap,
        int[] pixels,
        List<TextRegion> regions,
        String ocrWarning,
        File derivativeDir
    ) {
        if (!Sample4RecoveryPlan.hasConfirmedEmbeddedText(ocrWarning)) {
            String action = (ocrWarning == null || ocrWarning.isEmpty()) ? ACTION_NONE : ACTION_MINOR_IGNORED;
            return new HandlingResult(sceneNumber, action, effectiveInput, false, 0, 0,
                action.equals(ACTION_NONE) ? "Clean text-free artwork" : "Minor OCR signal ignored; original retained");
        }
        if (regions == null || regions.isEmpty() || bitmap == null || pixels == null) {
            return new HandlingResult(sceneNumber, ACTION_PRESERVED_DUPLICATE_SUPPRESSED, effectiveInput, true, 0, 0,
                "Embedded text detected; no safe margin region proved so original preserved and duplicate native label suppressed");
        }

        int w = bitmap.getWidth(), h = bitmap.getHeight();
        List<TextRegion> safeRegions = new ArrayList<>();
        int unsafeCount = 0;
        for (TextRegion r : regions) {
            int alphaNum = 0;
            for (int i = 0; i < r.text.length(); ) {
                int cp = r.text.codePointAt(i);
                if (Character.isLetterOrDigit(cp)) alphaNum++;
                i += Character.charCount(cp);
            }
            if (alphaNum < 3) continue; // Ignore stray 1-2 char noise
            if (isSafeIsolatedMarginText(pixels, w, h, r)) {
                safeRegions.add(r);
            } else {
                unsafeCount++;
            }
        }

        if (safeRegions.isEmpty() || unsafeCount > 0 || derivativeDir == null) {
            return new HandlingResult(sceneNumber, ACTION_PRESERVED_DUPLICATE_SUPPRESSED, effectiveInput, true,
                0, unsafeCount + safeRegions.size(),
                "Embedded text overlaps artwork or contains numerical facts; original preserved and duplicate native label suppressed");
        }

        // Safe margin-band derivative creation: original file is never touched.
        if (!derivativeDir.isDirectory() && !derivativeDir.mkdirs()) {
            return new HandlingResult(sceneNumber, ACTION_PRESERVED_DUPLICATE_SUPPRESSED, effectiveInput, true,
                0, safeRegions.size(),
                "Derivative storage unavailable; original preserved and duplicate native label suppressed");
        }

        Bitmap cleaned = null;
        File outFile = new File(derivativeDir, String.format(java.util.Locale.ROOT, "scene_%04d_margin_clean.png", sceneNumber));
        try {
            cleaned = bitmap.copy(Bitmap.Config.ARGB_8888, true);
            Canvas c = new Canvas(cleaned);
            Paint white = new Paint();
            white.setColor(Color.WHITE);
            white.setStyle(Paint.Style.FILL);
            int pad = 6;
            for (TextRegion r : safeRegions) {
                c.drawRect(
                    Math.max(0, r.left - pad),
                    Math.max(0, r.top - pad),
                    Math.min(w, r.right + pad),
                    Math.min(h, r.bottom + pad),
                    white
                );
            }
            // Validate remaining artwork ink coverage (>= 70% of original dark ink preserved).
            long origInk = countInk(pixels, w, h);
            int[] afterPx = new int[w * h];
            cleaned.getPixels(afterPx, 0, w, 0, 0, w, h);
            long keptInk = countInk(afterPx, w, h);
            if (origInk == 0 || keptInk < origInk * 0.70f) {
                return new HandlingResult(sceneNumber, ACTION_PRESERVED_DUPLICATE_SUPPRESSED, effectiveInput, true,
                    0, safeRegions.size(),
                    "Derivative validation rejected excessive ink removal; original preserved");
            }
            File tmp = File.createTempFile("jarvis-clean-", ".png", derivativeDir);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                if (!cleaned.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    throw new IOException("PNG compress failed");
                }
                fos.getFD().sync();
            }
            if (outFile.exists() && !outFile.delete()) {
                tmp.delete();
                throw new IOException("Cannot replace stale clean derivative");
            }
            if (!tmp.renameTo(outFile)) {
                tmp.delete();
                throw new IOException("Cannot commit clean derivative");
            }
            return new HandlingResult(sceneNumber, ACTION_SAFE_MARGIN_CLEANED, outFile, false,
                safeRegions.size(), 0,
                "Cleaned " + safeRegions.size() + " isolated margin text band(s) in separate derivative; original preserved");
        } catch (IOException | RuntimeException e) {
            return new HandlingResult(sceneNumber, ACTION_PRESERVED_DUPLICATE_SUPPRESSED, effectiveInput, true,
                0, safeRegions.size(),
                "Safe margin derivative skipped (" + e.getMessage() + "); original preserved and duplicate label suppressed");
        } finally {
            if (cleaned != null && !cleaned.isRecycled()) cleaned.recycle();
        }
    }

    private static long countInk(int[] px, int w, int h) {
        long count = 0;
        for (int i = 0; i < px.length; i += 4) {
            if (!Sample4ArtworkSlots.whiteEnough(px[i])) count++;
        }
        return count;
    }

    static List<TextRegion> emptyRegions() {
        return Collections.emptyList();
    }
}
