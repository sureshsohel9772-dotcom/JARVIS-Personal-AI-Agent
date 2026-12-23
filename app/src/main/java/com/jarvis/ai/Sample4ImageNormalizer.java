package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.ExifInterface;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Automatic, lossless-fit 1920x1080 landscape normalizer for Sample 4 source illustrations.
 *
 * Preserves every original Meta AI source image and its SHA-256 hash untouched. Stores normalized
 * derivatives separately with SHA-256 verification stamps for instant Resume reuse.
 * Supports portrait, square, arbitrary landscape aspect ratios, JPEG/PNG/WebP, and all 8 EXIF
 * orientations — proportionally fitted onto a clean pure-white 1920x1080 canvas with zero cropping
 * or distortion.
 */
final class Sample4ImageNormalizer {

    static final int TARGET_WIDTH = Sample4StyleProfile.PREFERRED_EXPORT_WIDTH;   // 1920
    static final int TARGET_HEIGHT = Sample4StyleProfile.PREFERRED_EXPORT_HEIGHT; // 1080

    static final String STATUS_ALREADY_16X9 = "ALREADY_16X9";
    static final String STATUS_NORMALIZED_PORTRAIT = "NORMALIZED_PORTRAIT";
    static final String STATUS_NORMALIZED_SQUARE = "NORMALIZED_SQUARE";
    static final String STATUS_NORMALIZED_LANDSCAPE_PAD = "NORMALIZED_LANDSCAPE_PAD";
    static final String STATUS_NORMALIZED_EXIF_CORRECTED = "NORMALIZED_EXIF_CORRECTED";
    static final String STATUS_REUSED_NORMALIZED = "REUSED_NORMALIZED";

    private Sample4ImageNormalizer() {}

    static final class FitRect {
        final float left, top, right, bottom;
        FitRect(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
        float width() { return right - left; }
        float height() { return bottom - top; }
    }

    static final class NormalizationMeta {
        final int sceneNumber;
        final int origWidth;
        final int origHeight;
        final int effectiveWidth;
        final int effectiveHeight;
        final int exifOrientation;
        final String format;
        final int normalizedWidth;
        final int normalizedHeight;
        final String status;
        final String sourceSha256;
        final String normalizedSha256;
        final File effectiveFile;

        NormalizationMeta(
            int sceneNumber,
            int origWidth,
            int origHeight,
            int effectiveWidth,
            int effectiveHeight,
            int exifOrientation,
            String format,
            int normalizedWidth,
            int normalizedHeight,
            String status,
            String sourceSha256,
            String normalizedSha256,
            File effectiveFile
        ) {
            this.sceneNumber = sceneNumber;
            this.origWidth = origWidth;
            this.origHeight = origHeight;
            this.effectiveWidth = effectiveWidth;
            this.effectiveHeight = effectiveHeight;
            this.exifOrientation = exifOrientation;
            this.format = format != null ? format : "unknown";
            this.normalizedWidth = normalizedWidth;
            this.normalizedHeight = normalizedHeight;
            this.status = status;
            this.sourceSha256 = sourceSha256 != null ? sourceSha256 : "";
            this.normalizedSha256 = normalizedSha256 != null ? normalizedSha256 : "";
            this.effectiveFile = effectiveFile;
        }

        boolean wasNormalized() {
            return !STATUS_ALREADY_16X9.equals(status);
        }

        String origDims() { return origWidth + "x" + origHeight; }
        String normDims() { return normalizedWidth + "x" + normalizedHeight; }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("origWidth", origWidth);
                o.put("origHeight", origHeight);
                o.put("effectiveWidth", effectiveWidth);
                o.put("effectiveHeight", effectiveHeight);
                o.put("aspectRatio", effectiveHeight > 0
                    ? Math.round((effectiveWidth / (double) effectiveHeight) * 1000.0) / 1000.0 : 0.0);
                o.put("exifOrientation", exifOrientation);
                o.put("format", format);
                o.put("normalizedWidth", normalizedWidth);
                o.put("normalizedHeight", normalizedHeight);
                o.put("status", status);
                o.put("sourceSha256", sourceSha256);
                o.put("normalizedSha256", normalizedSha256);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    /** Returns true when EXIF orientation rotates the image by 90 or 270 degrees (swapping width/height). */
    static boolean swapsDimensions(int exifOrientation) {
        return exifOrientation == ExifInterface.ORIENTATION_ROTATE_90
            || exifOrientation == ExifInterface.ORIENTATION_ROTATE_270
            || exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE
            || exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE;
    }

    /** True when EXIF orientation applies any rotation or mirror flip. */
    static boolean hasExifTransform(int exifOrientation) {
        return exifOrientation != ExifInterface.ORIENTATION_UNDEFINED
            && exifOrientation != ExifInterface.ORIENTATION_NORMAL;
    }

    /** Computes displayed width/height after EXIF orientation correction. */
    static int[] effectiveDimensions(int rawW, int rawH, int exifOrientation) {
        if (swapsDimensions(exifOrientation)) return new int[]{rawH, rawW};
        return new int[]{rawW, rawH};
    }

    /** Pure-Java proportional fit centered inside targetW x targetH with zero stretching or cropping. */
    static FitRect computeFitRect(int srcW, int srcH, int targetW, int targetH) {
        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) {
            return new FitRect(0f, 0f, Math.max(0, targetW), Math.max(0, targetH));
        }
        float scale = Math.min(targetW / (float) srcW, targetH / (float) srcH);
        float drawW = srcW * scale;
        float drawH = srcH * scale;
        float left = (targetW - drawW) / 2f;
        float top = (targetH - drawH) / 2f;
        return new FitRect(left, top, left + drawW, top + drawH);
    }

    /** Classifies whether the image needs automatic normalization to 1920x1080 landscape. */
    static String classify(int rawW, int rawH, int exifOrientation) {
        int[] eff = effectiveDimensions(rawW, rawH, exifOrientation);
        int ew = eff[0], eh = eff[1];
        boolean is16x9 = Sample4StyleProfile.isAspectRatio16By9(ew, eh);
        if (!hasExifTransform(exifOrientation) && is16x9) {
            return STATUS_ALREADY_16X9;
        }
        if (ew < eh) {
            return STATUS_NORMALIZED_PORTRAIT;
        }
        if (ew == eh) {
            return STATUS_NORMALIZED_SQUARE;
        }
        if (!is16x9) {
            return STATUS_NORMALIZED_LANDSCAPE_PAD;
        }
        return STATUS_NORMALIZED_EXIF_CORRECTED;
    }

    static boolean needsNormalization(int rawW, int rawH, int exifOrientation) {
        return !STATUS_ALREADY_16X9.equals(classify(rawW, rawH, exifOrientation));
    }

    /** Builds the Matrix that turns decoded pixels into upright, un-mirrored orientation. */
    static Matrix exifMatrix(int exifOrientation) {
        Matrix m = new Matrix();
        switch (exifOrientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.setRotate(180f);
                m.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                m.setRotate(90f);
                m.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                m.setRotate(-90f);
                m.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.setRotate(-90f);
                break;
            default:
                break;
        }
        return m;
    }

    private static int readExifOrientation(File file) {
        if (file == null || !file.isFile()) return ExifInterface.ORIENTATION_NORMAL;
        try {
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static String readShaFile(File stamp) {
        if (stamp == null || !stamp.isFile() || stamp.length() < 64) return "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(stamp), StandardCharsets.US_ASCII))) {
            String line = r.readLine();
            return line != null && line.matches("[0-9a-f]{64}") ? line : "";
        } catch (IOException ignored) {
            return "";
        }
    }

    private static boolean isVerified1080pDerivative(File png, File stamp) {
        String expected = readShaFile(stamp);
        if (expected.isEmpty() || !png.isFile() || png.length() == 0) return false;
        try {
            if (!expected.equals(ProjectRepository.computeSha256Hex(png))) return false;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(png.getAbsolutePath(), opts);
            return opts.outWidth == TARGET_WIDTH && opts.outHeight == TARGET_HEIGHT;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Normalizes a valid source image into a verified 1920x1080 white-padded landscape PNG derivative
     * if it is portrait, square, non-16:9 landscape, or EXIF-rotated/mirrored.
     * Already-upright 16:9 images are returned directly without re-encoding.
     * Original source files are NEVER modified or deleted.
     */
    static NormalizationMeta normalizeIfNeeded(File source, int sceneNumber, File derivativeDir) throws IOException {
        if (source == null || !source.isFile() || source.length() == 0) {
            throw new IOException("Scene " + sceneNumber + " source image missing or empty");
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Scene " + sceneNumber + " source image dimensions unreadable");
        }
        String format = bounds.outMimeType != null ? bounds.outMimeType : "unknown";
        int exif = readExifOrientation(source);
        int[] eff = effectiveDimensions(bounds.outWidth, bounds.outHeight, exif);
        String sourceSha = ProjectRepository.computeSha256Hex(source);
        String classification = classify(bounds.outWidth, bounds.outHeight, exif);

        if (STATUS_ALREADY_16X9.equals(classification)) {
            return new NormalizationMeta(
                sceneNumber, bounds.outWidth, bounds.outHeight, eff[0], eff[1],
                exif, format, eff[0], eff[1], STATUS_ALREADY_16X9, sourceSha, sourceSha, source
            );
        }

        if (derivativeDir == null || (!derivativeDir.isDirectory() && !derivativeDir.mkdirs())) {
            throw new IOException("Normalized image cache unavailable for Scene " + sceneNumber);
        }
        String shaPrefix = sourceSha.length() >= 12 ? sourceSha.substring(0, 12) : sourceSha;
        String baseName = String.format(Locale.ROOT, "scene_%04d_%s_1920x1080", sceneNumber, shaPrefix);
        File targetPng = new File(derivativeDir, baseName + ".png");
        File targetSha = new File(derivativeDir, baseName + ".sha256");

        if (isVerified1080pDerivative(targetPng, targetSha)) {
            return new NormalizationMeta(
                sceneNumber, bounds.outWidth, bounds.outHeight, eff[0], eff[1],
                exif, format, TARGET_WIDTH, TARGET_HEIGHT,
                classification + "_" + STATUS_REUSED_NORMALIZED,
                sourceSha, readShaFile(targetSha), targetPng
            );
        }

        // Clean stale derivative before regenerating.
        if (targetSha.exists()) targetSha.delete();
        File pending = new File(derivativeDir, baseName + ".pending.png");
        File pendingSha = new File(derivativeDir, baseName + ".pending.sha256");
        if (pending.exists()) pending.delete();
        if (pendingSha.exists()) pendingSha.delete();

        Bitmap normalized = renderNormalizedBitmap(source, bounds.outWidth, bounds.outHeight, exif);
        boolean ok = false;
        try (FileOutputStream out = new FileOutputStream(pending)) {
            if (!normalized.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw new IOException("Failed to write normalized PNG for Scene " + sceneNumber);
            }
            out.getFD().sync();
            ok = true;
        } finally {
            normalized.recycle();
            if (!ok) pending.delete();
        }

        // Independently verify normalized derivative dimensions & digest before atomic commit.
        BitmapFactory.Options verifyOpts = new BitmapFactory.Options();
        verifyOpts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(pending.getAbsolutePath(), verifyOpts);
        if (verifyOpts.outWidth != TARGET_WIDTH || verifyOpts.outHeight != TARGET_HEIGHT) {
            pending.delete();
            throw new IOException("Normalized output verification failed for Scene " + sceneNumber
                + " (" + verifyOpts.outWidth + "x" + verifyOpts.outHeight + ")");
        }
        String normSha = ProjectRepository.computeSha256Hex(pending);
        if (targetPng.exists() && !targetPng.delete()) {
            pending.delete();
            throw new IOException("Cannot replace stale normalized PNG for Scene " + sceneNumber);
        }
        if (!pending.renameTo(targetPng)) {
            pending.delete();
            throw new IOException("Cannot commit normalized PNG for Scene " + sceneNumber);
        }
        try (FileOutputStream out = new FileOutputStream(pendingSha)) {
            out.write(normSha.getBytes(StandardCharsets.US_ASCII));
            out.getFD().sync();
        }
        if (!pendingSha.renameTo(targetSha)) {
            pendingSha.delete();
            throw new IOException("Cannot commit normalized SHA-256 stamp for Scene " + sceneNumber);
        }

        return new NormalizationMeta(
            sceneNumber, bounds.outWidth, bounds.outHeight, eff[0], eff[1],
            exif, format, TARGET_WIDTH, TARGET_HEIGHT, classification, sourceSha, normSha, targetPng
        );
    }

    /**
     * Decodes any valid source image with bounded RAM, corrects EXIF orientation, and renders it
     * proportionally centered onto a pure-white 1920x1080 landscape Bitmap without cropping/stretching.
     */
    static Bitmap renderNormalizedBitmap(File source, int rawW, int rawH, int exifOrientation) throws IOException {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (Math.max(rawW, rawH) / opts.inSampleSize > 1920) {
            opts.inSampleSize *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeFile(source.getAbsolutePath(), opts);
        if (decoded == null) {
            throw new IOException("Cannot decode source illustration: " + source.getName());
        }
        Bitmap oriented = decoded;
        try {
            if (hasExifTransform(exifOrientation)) {
                Matrix m = exifMatrix(exifOrientation);
                Bitmap rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
                if (rotated != decoded) {
                    decoded.recycle();
                    oriented = rotated;
                }
            }
            Bitmap canvasBmp = Bitmap.createBitmap(TARGET_WIDTH, TARGET_HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(canvasBmp);
            canvas.drawColor(Color.WHITE);
            FitRect fit = computeFitRect(oriented.getWidth(), oriented.getHeight(), TARGET_WIDTH, TARGET_HEIGHT);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(oriented, null, new RectF(fit.left, fit.top, fit.right, fit.bottom), paint);
            return canvasBmp;
        } finally {
            oriented.recycle();
        }
    }

    /** Decodes an upright, white-padded 16:9 bitmap from any valid JPEG/PNG/WebP directly in memory. */
    static Bitmap decodeNormalizedInMemory(File source, int maxSide) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Cannot read image bounds: " + source.getName());
        }
        int exif = readExifOrientation(source);
        if (!needsNormalization(bounds.outWidth, bounds.outHeight, exif)) {
            bounds.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize > maxSide) {
                bounds.inSampleSize *= 2;
            }
            bounds.inJustDecodeBounds = false;
            bounds.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap direct = BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
            if (direct == null) throw new IOException("Cannot decode source illustration");
            return direct;
        }
        return renderNormalizedBitmap(source, bounds.outWidth, bounds.outHeight, exif);
    }
}
