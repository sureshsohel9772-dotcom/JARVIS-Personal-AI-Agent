package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Publishes verified scene images into a deterministic, project-specific MediaStore folder:
 * Pictures/JARVIS_Flow/<Project_ID>/JARVIS_Flow_Scene_0001.<ext>
 *
 * Guarantees:
 * - Never moves, modifies, or deletes original verified project artifacts or user personal photos.
 * - Detects real image format (magic bytes) so extension and MIME type always match.
 * - Verifies insert, byte write, close, IS_PENDING == 0, IS_TRASHED == 0, MIME type match,
 *   stream readability, size, dimensions, actual pixel decoding, and SHA-256.
 * - Confirms MediaScanner indexing via callback latch before returning.
 * - Provides a verified high-quality JPEG compatibility fallback (preserving original WebP/PNG
 *   and its originalSourceSha256 separately from the converted JPEG's publishedSha256).
 * - Cleans up only duplicate, trashed, or corrupt JARVIS staging copies inside the same project folder.
 */
public final class GoogleFlowImageHandoff {

    public static final String ROOT_FOLDER_NAME = "JARVIS_Flow";
    public static final String STATUS_VERIFIED_PUBLISHED = "VERIFIED_PUBLISHED";
    public static final String STATUS_REUSED_EXISTING = "REUSED_EXISTING";
    public static final String STATUS_PENDING_STUCK = "PENDING_STUCK";
    public static final String STATUS_TRASHED_REJECTED = "TRASHED_REJECTED";
    public static final String STATUS_INVALID_COPY = "INVALID_COPY";
    public static final String STATUS_SOURCE_INVALID = "SOURCE_INVALID";
    public static final String STATUS_PUBLISH_FAILED = "PUBLISH_FAILED";

    public static final String INDEX_SCAN_CONFIRMED = "SCAN_CONFIRMED";
    public static final String INDEX_SCAN_TIMED_OUT = "SCAN_TIMED_OUT";
    public static final String INDEX_REUSED_VERIFIED = "REUSED_VERIFIED";
    public static final String INDEX_FALLBACK_JPEG_INDEXED = "FALLBACK_JPEG_INDEXED";
    public static final String INDEX_FALLBACK_JPEG_SCAN_TIMEOUT = "FALLBACK_JPEG_SCAN_TIMEOUT";
    public static final String INDEX_TRASHED_REJECTED = "TRASHED_REJECTED";
    public static final String INDEX_PENDING_STUCK = "PENDING_STUCK";
    public static final String INDEX_MIME_MISMATCH = "MIME_MISMATCH";
    public static final String INDEX_DECODE_FAILED = "DECODE_FAILED";
    public static final String INDEX_UNREADABLE = "UNREADABLE";

    private static final long VERIFY_POLL_INTERVAL_MS = 250L;
    private static final long VERIFY_TIMEOUT_MS = 4000L;
    private static final long SCAN_CALLBACK_TIMEOUT_MS = 3500L;
    private static final int JPEG_FALLBACK_QUALITY = 95;

    private final Context context;

    /** Complete metadata describing a verified project-specific staging image in MediaStore. */
    public static final class PublishResult {
        public final Uri uri;
        public final String uriString;
        public final long mediaStoreId;
        public final String displayName;
        public final String relativePath;
        public final String folderName;
        public final String mimeType;
        public final String originalMimeType;
        public final String convertedMimeType;
        public final long sizeBytes;
        public final int width;
        public final int height;
        public final String sourceSha256;
        public final String originalSourceSha256;
        public final String publishedSha256;
        public final String jpegFallbackUri;
        public final boolean reusedExisting;
        public final boolean isPendingCleared;
        public final boolean uriReadable;
        public final boolean isTrashed;
        public final String mediaStoreIndexingStatus;
        public final String status;
        public final String detail;
        public final long verifiedAtMs;

        public PublishResult(
            Uri uri,
            String uriString,
            long mediaStoreId,
            String displayName,
            String relativePath,
            String folderName,
            String mimeType,
            long sizeBytes,
            int width,
            int height,
            String sourceSha256,
            String publishedSha256,
            boolean reusedExisting,
            boolean isPendingCleared,
            String status,
            String detail,
            long verifiedAtMs
        ) {
            this(
                uri, uriString, mediaStoreId, displayName, relativePath, folderName,
                mimeType, mimeType, "",
                sizeBytes, width, height,
                sourceSha256, sourceSha256, publishedSha256, "",
                reusedExisting, isPendingCleared,
                sizeBytes > 0L && width > 0 && height > 0, false,
                reusedExisting ? INDEX_REUSED_VERIFIED : (isPendingCleared ? INDEX_SCAN_CONFIRMED : INDEX_PENDING_STUCK),
                status, detail, verifiedAtMs
            );
        }

        public PublishResult(
            Uri uri,
            String uriString,
            long mediaStoreId,
            String displayName,
            String relativePath,
            String folderName,
            String mimeType,
            String originalMimeType,
            String convertedMimeType,
            long sizeBytes,
            int width,
            int height,
            String sourceSha256,
            String originalSourceSha256,
            String publishedSha256,
            String jpegFallbackUri,
            boolean reusedExisting,
            boolean isPendingCleared,
            boolean uriReadable,
            boolean isTrashed,
            String mediaStoreIndexingStatus,
            String status,
            String detail,
            long verifiedAtMs
        ) {
            this.uri = uri;
            this.uriString = uriString != null ? uriString : (uri != null ? uri.toString() : "");
            this.mediaStoreId = mediaStoreId;
            this.displayName = displayName != null ? displayName : "";
            this.relativePath = relativePath != null ? relativePath : "";
            this.folderName = folderName != null ? folderName : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.originalMimeType = originalMimeType != null && !originalMimeType.isEmpty()
                ? originalMimeType : this.mimeType;
            this.convertedMimeType = convertedMimeType != null ? convertedMimeType : "";
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.sourceSha256 = sourceSha256 != null ? sourceSha256 : "";
            this.originalSourceSha256 = originalSourceSha256 != null && !originalSourceSha256.isEmpty()
                ? originalSourceSha256 : this.sourceSha256;
            this.publishedSha256 = publishedSha256 != null ? publishedSha256 : "";
            this.jpegFallbackUri = jpegFallbackUri != null ? jpegFallbackUri : "";
            this.reusedExisting = reusedExisting;
            this.isPendingCleared = isPendingCleared;
            this.uriReadable = uriReadable;
            this.isTrashed = isTrashed;
            this.mediaStoreIndexingStatus = mediaStoreIndexingStatus != null ? mediaStoreIndexingStatus : "";
            this.status = status != null ? status : STATUS_PUBLISH_FAILED;
            this.detail = detail != null ? detail : "";
            this.verifiedAtMs = verifiedAtMs;
        }

        public boolean isJpegFallback() {
            return !convertedMimeType.isEmpty() || !jpegFallbackUri.isEmpty();
        }

        public boolean isUsable() {
            boolean statusOk = STATUS_VERIFIED_PUBLISHED.equals(status) || STATUS_REUSED_EXISTING.equals(status);
            // For direct copies, publishedSha256 matches sourceSha256.
            // For JPEG compatibility fallbacks, publishedSha256 is the converted JPEG's own verified SHA-256
            // while originalSourceSha256 preserves the original WebP/PNG SHA-256.
            boolean shaOk = !publishedSha256.isEmpty() && !originalSourceSha256.isEmpty()
                && (isJpegFallback()
                    ? !sourceSha256.isEmpty() && sourceSha256.equalsIgnoreCase(publishedSha256)
                    : sourceSha256.equalsIgnoreCase(publishedSha256));
            return statusOk
                && !uriString.isEmpty()
                && !displayName.isEmpty()
                && isPendingCleared
                && !isTrashed
                && uriReadable
                && sizeBytes > 0L
                && width > 0
                && height > 0
                && !mimeType.isEmpty()
                && shaOk;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("uri", uriString);
                obj.put("mediaStoreId", mediaStoreId);
                obj.put("displayName", displayName);
                obj.put("relativePath", relativePath);
                obj.put("folderName", folderName);
                obj.put("mimeType", mimeType);
                obj.put("originalMimeType", originalMimeType);
                obj.put("convertedMimeType", convertedMimeType);
                obj.put("sizeBytes", sizeBytes);
                obj.put("width", width);
                obj.put("height", height);
                obj.put("sourceSha256", sourceSha256);
                obj.put("originalSourceSha256", originalSourceSha256);
                obj.put("publishedSha256", publishedSha256);
                obj.put("jpegFallbackUri", jpegFallbackUri);
                obj.put("reusedExisting", reusedExisting);
                obj.put("isPendingCleared", isPendingCleared);
                obj.put("uriReadable", uriReadable);
                obj.put("isTrashed", isTrashed);
                obj.put("mediaStoreIndexingStatus", mediaStoreIndexingStatus);
                obj.put("status", status);
                obj.put("detail", detail);
                obj.put("verifiedAtMs", verifiedAtMs);
            } catch (JSONException ignored) {
            }
            return obj;
        }

        public static PublishResult fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            String uriStr = obj.optString("uri", "");
            String mime = obj.optString("mimeType", "");
            String origMime = obj.optString("originalMimeType", mime);
            String convMime = obj.optString("convertedMimeType", "");
            String srcSha = obj.optString("sourceSha256", "");
            String origSha = obj.optString("originalSourceSha256", srcSha);
            long sz = obj.optLong("sizeBytes", 0L);
            int w = obj.optInt("width", 0);
            int h = obj.optInt("height", 0);
            boolean pendingCleared = obj.optBoolean("isPendingCleared", false);
            boolean readable = obj.has("uriReadable")
                ? obj.optBoolean("uriReadable", false)
                : (pendingCleared && sz > 0L && w > 0 && h > 0);
            boolean trashed = obj.optBoolean("isTrashed", false);
            return new PublishResult(
                null,
                uriStr,
                obj.optLong("mediaStoreId", 0L),
                obj.optString("displayName", ""),
                obj.optString("relativePath", ""),
                obj.optString("folderName", ""),
                mime,
                origMime,
                convMime,
                sz,
                w,
                h,
                srcSha,
                origSha,
                obj.optString("publishedSha256", ""),
                obj.optString("jpegFallbackUri", ""),
                obj.optBoolean("reusedExisting", false),
                pendingCleared,
                readable,
                trashed,
                obj.optString("mediaStoreIndexingStatus", ""),
                obj.optString("status", STATUS_INVALID_COPY),
                obj.optString("detail", ""),
                obj.optLong("verifiedAtMs", 0L)
            );
        }
    }

    /** Detected image container format (extension + MIME type). */
    public static final class ImageFormat {
        public final String extension;
        public final String mimeType;

        ImageFormat(String extension, String mimeType) {
            this.extension = extension;
            this.mimeType = mimeType;
        }
    }

    public GoogleFlowImageHandoff(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        this.context = context.getApplicationContext();
    }

    /** Pure-Java helper: builds a safe folder segment for a project ID (prevents path traversal). */
    public static String sanitizeProjectFolderSegment(String projectId) {
        if (projectId == null || projectId.trim().isEmpty()) {
            return "default_project";
        }
        String cleaned = projectId.trim().replaceAll("[^A-Za-z0-9_-]", "_");
        cleaned = cleaned.replaceAll("_+", "_");
        if (cleaned.startsWith("_")) cleaned = cleaned.substring(1);
        if (cleaned.endsWith("_")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isEmpty()) {
            return "default_project";
        }
        return cleaned.length() > 48 ? cleaned.substring(0, 48) : cleaned;
    }

    public static String buildRelativeFolderPath(String projectId) {
        return Environment.DIRECTORY_PICTURES + "/" + ROOT_FOLDER_NAME + "/"
            + sanitizeProjectFolderSegment(projectId);
    }

    public static String buildSceneStem(int sceneNumber) {
        return String.format(Locale.US, "JARVIS_Flow_Scene_%04d", sceneNumber);
    }

    public static String buildDisplayName(int sceneNumber, String extension) {
        String safeExt = (extension != null && extension.startsWith(".")) ? extension : ".png";
        return buildSceneStem(sceneNumber) + safeExt;
    }

    /** True when the given MIME type or filename represents WebP (which may fail indexing/search in Photo Picker). */
    public static boolean isWebpFormat(String mimeType, String displayName) {
        String m = mimeType != null ? mimeType.toLowerCase(Locale.ROOT) : "";
        String f = displayName != null ? displayName.toLowerCase(Locale.ROOT) : "";
        return m.contains("webp") || f.endsWith(".webp");
    }

    /** Detects real image format from magic bytes, falling back to file extension. */
    public static ImageFormat detectImageFormat(File source) {
        if (source != null && source.isFile() && source.canRead()) {
            byte[] header = new byte[12];
            try (FileInputStream in = new FileInputStream(source)) {
                int read = in.read(header);
                if (read >= 8
                    && (header[0] & 0xFF) == 0x89
                    && header[1] == 0x50
                    && header[2] == 0x4E
                    && header[3] == 0x47
                    && (header[4] & 0xFF) == 0x0D
                    && (header[5] & 0xFF) == 0x0A
                    && (header[6] & 0xFF) == 0x1A
                    && (header[7] & 0xFF) == 0x0A) {
                    return new ImageFormat(".png", "image/png");
                }
                if (read >= 3
                    && (header[0] & 0xFF) == 0xFF
                    && (header[1] & 0xFF) == 0xD8
                    && (header[2] & 0xFF) == 0xFF) {
                    return new ImageFormat(".jpg", "image/jpeg");
                }
                if (read >= 12
                    && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                    && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
                    return new ImageFormat(".webp", "image/webp");
                }
            } catch (IOException ignored) {
            }
        }
        String lower = source != null ? source.getName().toLowerCase(Locale.ROOT) : "";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return new ImageFormat(".jpg", "image/jpeg");
        }
        if (lower.endsWith(".webp")) {
            return new ImageFormat(".webp", "image/webp");
        }
        return new ImageFormat(".png", "image/png");
    }

    /** Legacy wrapper preserving compatibility with older single-URI callers. */
    public Uri publishSceneImage(File source, int sceneNumber) throws IOException {
        PublishResult result = publishSceneImageWithResult(source, "default_project", sceneNumber, null);
        if (!result.isUsable() || result.uri == null) {
            throw new IOException(result.detail.isEmpty() ? "Scene image publish failed." : result.detail);
        }
        return result.uri;
    }

    /**
     * Publishes (or idempotently reuses) a verified project-specific copy of the scene image in
     * MediaStore under Pictures/JARVIS_Flow/<Project_ID>/JARVIS_Flow_Scene_000X.<ext>.
     */
    public PublishResult publishSceneImageWithResult(
        File source,
        String projectId,
        int sceneNumber,
        PublishResult priorPersisted
    ) throws IOException {
        if (source == null || !source.isFile() || !source.canRead() || source.length() <= 0L) {
            throw new IOException("Verified scene image is not readable.");
        }
        if (sceneNumber < 1) {
            throw new IOException("Scene number must be positive.");
        }

        final String originalSha256 = ProjectRepository.computeSha256Hex(source);
        final ImageFormat originalFormat = detectImageFormat(source);
        final int[] sourceDims = decodeImageDimensions(source);
        if (sourceDims[0] <= 0 || sourceDims[1] <= 0) {
            throw new IOException("Source scene image dimensions could not be decoded.");
        }

        // If a verified JPEG compatibility fallback was already published for this exact original SHA-256,
        // verify it live and keep using it so we never downgrade back to an invisible WebP copy or duplicate exports.
        if (priorPersisted != null && priorPersisted.isJpegFallback()
            && originalSha256.equalsIgnoreCase(priorPersisted.originalSourceSha256)) {
            PublishResult liveJpeg = verifyPublishedRecord(priorPersisted, priorPersisted.publishedSha256);
            if (liveJpeg != null && liveJpeg.isUsable()) {
                cleanupSupersededSceneExports(projectId, sceneNumber, liveJpeg.mediaStoreId);
                return liveJpeg;
            }
        }

        // Reuse an already-verified canonical direct copy if still valid and live in MediaStore.
        if (priorPersisted != null && priorPersisted.isUsable()
            && !priorPersisted.isJpegFallback()
            && originalSha256.equalsIgnoreCase(priorPersisted.originalSourceSha256)) {
            PublishResult liveDirect = verifyPublishedRecord(priorPersisted, originalSha256);
            if (liveDirect != null && liveDirect.isUsable()) {
                cleanupSupersededSceneExports(projectId, sceneNumber, liveDirect.mediaStoreId);
                return liveDirect;
            }
        }

        return publishFileInternal(
            source,
            projectId,
            sceneNumber,
            originalFormat,
            originalFormat.mimeType,
            "",
            originalSha256,
            originalSha256,
            false,
            priorPersisted
        );
    }

    /**
     * Decodes the original verified scene image (e.g. WebP) and exports a high-quality JPEG
     * compatibility copy into Pictures/JARVIS_Flow/<Project_ID>/JARVIS_Flow_Scene_000X.jpg.
     * Preserves the original file and its SHA-256 separately from the exported JPEG SHA-256.
     */
    public PublishResult publishJpegCompatibilityFallback(
        File source,
        String projectId,
        int sceneNumber,
        PublishResult priorPersisted
    ) throws IOException {
        if (source == null || !source.isFile() || !source.canRead() || source.length() <= 0L) {
            throw new IOException("Original scene image is not readable for JPEG conversion.");
        }
        if (sceneNumber < 1) {
            throw new IOException("Scene number must be positive.");
        }

        final ImageFormat originalFormat = detectImageFormat(source);
        final String originalSha256 = ProjectRepository.computeSha256Hex(source);

        // Decode original pixels safely and composite over solid white so alpha WebP/PNG never turns black.
        Bitmap decoded = BitmapFactory.decodeFile(source.getAbsolutePath());
        if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
            return new PublishResult(
                null, "", 0L,
                buildDisplayName(sceneNumber, ".jpg"),
                buildRelativeFolderPath(projectId),
                sanitizeProjectFolderSegment(projectId),
                "image/jpeg", originalFormat.mimeType, "image/jpeg",
                0L, 0, 0,
                "", originalSha256, "", "",
                false, false, false, false, INDEX_DECODE_FAILED,
                STATUS_INVALID_COPY, "Unable to decode original " + originalFormat.mimeType + " image for JPEG export.",
                System.currentTimeMillis()
            );
        }

        File tempJpeg = new File(context.getCacheDir(),
            String.format(Locale.US, "jarvis_flow_compat_scene_%04d_%d.jpg", sceneNumber, System.currentTimeMillis()));
        try {
            Bitmap rgbBitmap = Bitmap.createBitmap(decoded.getWidth(), decoded.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(rgbBitmap);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(decoded, 0f, 0f, null);
                try (FileOutputStream fos = new FileOutputStream(tempJpeg)) {
                    boolean ok = rgbBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_FALLBACK_QUALITY, fos);
                    fos.flush();
                    if (!ok || !tempJpeg.isFile() || tempJpeg.length() <= 0L) {
                        throw new IOException("JPEG compression failed.");
                    }
                }
            } finally {
                rgbBitmap.recycle();
            }

            final String convertedSha256 = ProjectRepository.computeSha256Hex(tempJpeg);
            return publishFileInternal(
                tempJpeg,
                projectId,
                sceneNumber,
                new ImageFormat(".jpg", "image/jpeg"),
                originalFormat.mimeType,
                "image/jpeg",
                convertedSha256,
                originalSha256,
                true,
                priorPersisted
            );
        } finally {
            decoded.recycle();
            if (tempJpeg.exists()) {
                // Best-effort cleanup of temp cache JPEG (original artifact is never touched)
                //noinspection ResultOfMethodCallIgnored
                tempJpeg.delete();
            }
        }
    }

    private PublishResult publishFileInternal(
        File payloadFile,
        String projectId,
        int sceneNumber,
        ImageFormat format,
        String originalMimeType,
        String convertedMimeType,
        String payloadSha256,
        String originalSourceSha256,
        boolean isJpegFallback,
        PublishResult priorPersisted
    ) throws IOException {
        final long payloadSize = payloadFile.length();
        final int[] payloadDims = decodeImageDimensions(payloadFile);
        if (payloadDims[0] <= 0 || payloadDims[1] <= 0) {
            throw new IOException("Payload image dimensions could not be decoded.");
        }

        final String projectFolder = sanitizeProjectFolderSegment(projectId);
        final String sceneStem = buildSceneStem(sceneNumber);
        final String displayName = buildDisplayName(sceneNumber, format.extension);
        final String relativePath = Environment.DIRECTORY_PICTURES + "/" + ROOT_FOLDER_NAME + "/" + projectFolder;
        final String relativePathWithSlash = relativePath + "/";
        final ContentResolver resolver = context.getContentResolver();

        // 1. Inspect existing rows inside THIS project's JARVIS_Flow subfolder.
        //    Only clean up same-format duplicates/corrupt rows now; defer cross-format sibling
        //    cleanup (e.g. old .webp superseded by new .jpg) until AFTER the new canonical export
        //    is written, indexed, and verified.
        List<ExistingRow> existingRows = queryProjectStagingRows(resolver, displayName, relativePath, relativePathWithSlash);
        ExistingRow canonicalReusable = null;
        List<ExistingRow> rowsToDelete = new ArrayList<>();

        for (ExistingRow row : existingRows) {
            if (!isJpegFallback && canonicalReusable == null && !row.isPending && !row.isTrashed && row.id > 0L) {
                Uri rowUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row.id);
                RowMeta meta = queryRowMeta(resolver, rowUri);
                if (meta != null && !meta.isPending && !meta.isTrashed && mimeMatches(meta.mimeType, format.mimeType)) {
                    VerifiedStreamInfo info = verifyMediaStoreStream(resolver, rowUri, payloadSha256, payloadSize, true);
                    if (info.valid && info.width > 0 && info.height > 0) {
                        canonicalReusable = row;
                        continue;
                    }
                }
            }
            // When forcing JPEG fallback OR row is trashed/pending/corrupt/duplicate, remove ONLY this app-owned staging copy.
            rowsToDelete.add(row);
        }

        for (ExistingRow stale : rowsToDelete) {
            safeDeleteStagingUri(resolver, ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, stale.id),
                projectFolder, sceneStem);
        }

        if (canonicalReusable != null) {
            Uri reuseUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, canonicalReusable.id);
            RowMeta meta = queryRowMeta(resolver, reuseUri);
            if (meta != null && !meta.isPending && !meta.isTrashed && mimeMatches(meta.mimeType, format.mimeType)) {
                VerifiedStreamInfo info = verifyMediaStoreStream(resolver, reuseUri, payloadSha256, payloadSize, true);
                if (info.valid) {
                    cleanupSupersededSceneExports(projectId, sceneNumber, canonicalReusable.id);
                    boolean scanOk = waitForMediaScan(meta.dataPath, format.mimeType);
                    return new PublishResult(
                        reuseUri,
                        reuseUri.toString(),
                        canonicalReusable.id,
                        displayName,
                        relativePath,
                        projectFolder,
                        meta.mimeType.isEmpty() ? format.mimeType : meta.mimeType,
                        originalMimeType,
                        convertedMimeType,
                        info.sizeBytes,
                        info.width > 0 ? info.width : payloadDims[0],
                        info.height > 0 ? info.height : payloadDims[1],
                        payloadSha256,
                        originalSourceSha256,
                        info.sha256,
                        isJpegFallback ? reuseUri.toString() : "",
                        true,
                        true,
                        true,
                        false,
                        scanOk ? INDEX_REUSED_VERIFIED : INDEX_SCAN_TIMED_OUT,
                        STATUS_REUSED_EXISTING,
                        "Reused verified existing staging copy (" + info.width + "x" + info.height + ", " + format.mimeType + ").",
                        System.currentTimeMillis()
                    );
                }
            }
        }

        // Also check prior persisted URI directly (skip when forcing fresh JPEG fallback).
        if (!isJpegFallback && priorPersisted != null && priorPersisted.mediaStoreId > 0L
            && displayName.equals(priorPersisted.displayName)
            && payloadSha256.equalsIgnoreCase(priorPersisted.sourceSha256)) {
            Uri priorUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, priorPersisted.mediaStoreId);
            RowMeta meta = queryRowMeta(resolver, priorUri);
            if (meta != null && !meta.isPending && !meta.isTrashed
                && mimeMatches(meta.mimeType, format.mimeType)
                && matchesProjectFolder(meta.relativePath, meta.dataPath, projectFolder)) {
                VerifiedStreamInfo info = verifyMediaStoreStream(resolver, priorUri, payloadSha256, payloadSize, true);
                if (info.valid) {
                    boolean scanOk = waitForMediaScan(meta.dataPath, format.mimeType);
                    return new PublishResult(
                        priorUri,
                        priorUri.toString(),
                        priorPersisted.mediaStoreId,
                        displayName,
                        relativePath,
                        projectFolder,
                        meta.mimeType.isEmpty() ? format.mimeType : meta.mimeType,
                        originalMimeType,
                        convertedMimeType,
                        info.sizeBytes,
                        info.width > 0 ? info.width : payloadDims[0],
                        info.height > 0 ? info.height : payloadDims[1],
                        payloadSha256,
                        originalSourceSha256,
                        info.sha256,
                        "",
                        true,
                        true,
                        true,
                        false,
                        scanOk ? INDEX_REUSED_VERIFIED : INDEX_SCAN_TIMED_OUT,
                        STATUS_REUSED_EXISTING,
                        "Reused verified persisted MediaStore URI.",
                        System.currentTimeMillis()
                    );
                }
            }
        }

        // 2. Insert a fresh MediaStore entry scoped to Pictures/JARVIS_Flow/<Project_ID>/
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Images.Media.MIME_TYPE, format.mimeType);
        values.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, relativePath);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        } else {
            File pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            File folder = new File(new File(pictures, ROOT_FOLDER_NAME), projectFolder);
            if (!folder.exists() && !folder.mkdirs()) {
                throw new IOException("Cannot create " + relativePath + ".");
            }
            values.put(MediaStore.Images.Media.DATA, new File(folder, displayName).getAbsolutePath());
        }

        Uri insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (insertedUri == null) {
            throw new IOException("Android MediaStore did not create a staging URI for " + displayName + ".");
        }

        boolean writeComplete = false;
        try {
            try (FileInputStream input = new FileInputStream(payloadFile);
                 OutputStream output = resolver.openOutputStream(insertedUri, "w")) {
                if (output == null) {
                    throw new IOException("Cannot open MediaStore output stream for " + displayName + ".");
                }
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                output.flush();
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                int updated = resolver.update(insertedUri, ready, null, null);
                if (updated <= 0) {
                    sleepQuietly(150L);
                    resolver.update(insertedUri, ready, null, null);
                }
            }

            // Confirm indexing with a bounded MediaScannerConnection callback latch.
            RowMeta preScanMeta = queryRowMeta(resolver, insertedUri);
            boolean scanConfirmed = waitForMediaScan(
                preScanMeta != null ? preScanMeta.dataPath : "", format.mimeType
            );

            // 3. Bounded read-back verification: IS_PENDING == 0, IS_TRASHED == 0, MIME match,
            //    readable stream, size, SHA-256, dimensions, and actual bitmap pixel decoding.
            long deadline = System.currentTimeMillis() + VERIFY_TIMEOUT_MS;
            RowMeta verifiedMeta = null;
            VerifiedStreamInfo streamInfo = null;
            while (System.currentTimeMillis() <= deadline) {
                verifiedMeta = queryRowMeta(resolver, insertedUri);
                boolean metaReady = verifiedMeta != null && !verifiedMeta.isPending && !verifiedMeta.isTrashed;
                if (metaReady) {
                    streamInfo = verifyMediaStoreStream(resolver, insertedUri, payloadSha256, payloadSize, true);
                    if (streamInfo.valid && streamInfo.width > 0 && streamInfo.height > 0) {
                        break;
                    }
                }
                sleepQuietly(VERIFY_POLL_INTERVAL_MS);
            }

            long mediaStoreId = parseIdSafely(insertedUri);
            if (verifiedMeta != null && verifiedMeta.isTrashed) {
                return new PublishResult(
                    insertedUri, insertedUri.toString(), mediaStoreId,
                    displayName, relativePath, projectFolder,
                    format.mimeType, originalMimeType, convertedMimeType,
                    0L, 0, 0, payloadSha256, originalSourceSha256, "", "",
                    false, !verifiedMeta.isPending, false, true, INDEX_TRASHED_REJECTED,
                    STATUS_TRASHED_REJECTED, "Published MediaStore row is marked IS_TRASHED=1.",
                    System.currentTimeMillis()
                );
            }
            if (verifiedMeta == null || verifiedMeta.isPending) {
                return new PublishResult(
                    insertedUri, insertedUri.toString(), mediaStoreId,
                    displayName, relativePath, projectFolder,
                    format.mimeType, originalMimeType, convertedMimeType,
                    0L, 0, 0, payloadSha256, originalSourceSha256, "", "",
                    false, false, false, false, INDEX_PENDING_STUCK,
                    STATUS_PENDING_STUCK, "Published MediaStore copy remained IS_PENDING=1 after verification wait.",
                    System.currentTimeMillis()
                );
            }
            if (streamInfo == null || !streamInfo.valid) {
                String idx = (streamInfo != null && streamInfo.detail.contains("decode"))
                    ? INDEX_DECODE_FAILED : INDEX_UNREADABLE;
                return new PublishResult(
                    insertedUri, insertedUri.toString(), mediaStoreId,
                    displayName, relativePath, projectFolder,
                    verifiedMeta.mimeType.isEmpty() ? format.mimeType : verifiedMeta.mimeType,
                    originalMimeType, convertedMimeType,
                    streamInfo != null ? streamInfo.sizeBytes : 0L,
                    streamInfo != null ? streamInfo.width : 0,
                    streamInfo != null ? streamInfo.height : 0,
                    payloadSha256, originalSourceSha256,
                    streamInfo != null ? streamInfo.sha256 : "", "",
                    false, true, false, false, idx,
                    STATUS_INVALID_COPY, streamInfo != null ? streamInfo.detail : "MediaStore read-back failed.",
                    System.currentTimeMillis()
                );
            }
            if (!mimeMatches(verifiedMeta.mimeType, format.mimeType)) {
                return new PublishResult(
                    insertedUri, insertedUri.toString(), mediaStoreId,
                    displayName, relativePath, projectFolder,
                    verifiedMeta.mimeType, originalMimeType, convertedMimeType,
                    streamInfo.sizeBytes, streamInfo.width, streamInfo.height,
                    payloadSha256, originalSourceSha256, streamInfo.sha256, "",
                    false, true, true, false, INDEX_MIME_MISMATCH,
                    STATUS_INVALID_COPY,
                    "MIME mismatch: got " + verifiedMeta.mimeType + ", expected " + format.mimeType,
                    System.currentTimeMillis()
                );
            }

            writeComplete = true;
            // New canonical copy is verified! Safely prune redundant JARVIS-owned sibling exports
            // (e.g. superseded .webp/.png copies with the exact same JARVIS_Flow_Scene_000X stem
            // inside Pictures/JARVIS_Flow/<Project_ID>/) so Photo Picker never sees duplicate copies.
            cleanupSupersededSceneExports(projectId, sceneNumber, mediaStoreId);
            String indexStatus = isJpegFallback
                ? (scanConfirmed ? INDEX_FALLBACK_JPEG_INDEXED : INDEX_FALLBACK_JPEG_SCAN_TIMEOUT)
                : (scanConfirmed ? INDEX_SCAN_CONFIRMED : INDEX_SCAN_TIMED_OUT);
            return new PublishResult(
                insertedUri,
                insertedUri.toString(),
                mediaStoreId,
                displayName,
                relativePath,
                projectFolder,
                verifiedMeta.mimeType.isEmpty() ? format.mimeType : verifiedMeta.mimeType,
                originalMimeType,
                convertedMimeType,
                streamInfo.sizeBytes,
                streamInfo.width,
                streamInfo.height,
                payloadSha256,
                originalSourceSha256,
                streamInfo.sha256,
                isJpegFallback ? insertedUri.toString() : "",
                false,
                true,
                true,
                false,
                indexStatus,
                STATUS_VERIFIED_PUBLISHED,
                (isJpegFallback ? "JPEG fallback published & verified (" : "Published & verified (")
                    + streamInfo.width + "x" + streamInfo.height + ", " + streamInfo.sizeBytes
                    + " bytes, scan=" + (scanConfirmed ? "ok" : "timeout") + ").",
                System.currentTimeMillis()
            );
        } finally {
            if (!writeComplete) {
                safeDeleteStagingUri(resolver, insertedUri, projectFolder, sceneStem);
            }
        }
    }

    /** Re-verifies an already persisted PublishResult directly against live MediaStore state. */
    public PublishResult verifyPublishedRecord(PublishResult record, String expectedSourceSha256) {
        if (record == null || record.uriString.isEmpty()) {
            return new PublishResult(null, "", 0L, "", "", "", "", "", "", 0L, 0, 0,
                expectedSourceSha256, expectedSourceSha256, "", "",
                false, false, false, false, INDEX_UNREADABLE,
                STATUS_INVALID_COPY, "No published URI.", System.currentTimeMillis());
        }
        Uri uri;
        try {
            uri = record.uri != null ? record.uri : Uri.parse(record.uriString);
        } catch (RuntimeException e) {
            return new PublishResult(null, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, record.originalMimeType, record.convertedMimeType,
                0L, 0, 0, expectedSourceSha256, record.originalSourceSha256, "", record.jpegFallbackUri,
                false, false, false, false, INDEX_UNREADABLE,
                STATUS_INVALID_COPY, "Invalid URI.", System.currentTimeMillis());
        }
        ContentResolver resolver = context.getContentResolver();
        RowMeta meta = queryRowMeta(resolver, uri);
        if (meta == null) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, record.originalMimeType, record.convertedMimeType,
                0L, 0, 0, expectedSourceSha256, record.originalSourceSha256, "", record.jpegFallbackUri,
                false, false, false, false, INDEX_UNREADABLE,
                STATUS_INVALID_COPY, "MediaStore row missing.", System.currentTimeMillis());
        }
        if (meta.isTrashed) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, meta.mimeType, record.originalMimeType, record.convertedMimeType,
                0L, 0, 0, expectedSourceSha256, record.originalSourceSha256, "", record.jpegFallbackUri,
                false, !meta.isPending, false, true, INDEX_TRASHED_REJECTED,
                STATUS_TRASHED_REJECTED, "MediaStore row is IS_TRASHED=1.", System.currentTimeMillis());
        }
        if (meta.isPending) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, meta.mimeType, record.originalMimeType, record.convertedMimeType,
                0L, 0, 0, expectedSourceSha256, record.originalSourceSha256, "", record.jpegFallbackUri,
                false, false, false, false, INDEX_PENDING_STUCK,
                STATUS_PENDING_STUCK, "MediaStore row still IS_PENDING=1.", System.currentTimeMillis());
        }
        if (!record.mimeType.isEmpty() && !mimeMatches(meta.mimeType, record.mimeType)) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, meta.mimeType, record.originalMimeType, record.convertedMimeType,
                meta.size, 0, 0, expectedSourceSha256, record.originalSourceSha256, "", record.jpegFallbackUri,
                false, true, false, false, INDEX_MIME_MISMATCH,
                STATUS_INVALID_COPY, "MIME mismatch: got " + meta.mimeType + ", expected " + record.mimeType,
                System.currentTimeMillis());
        }
        String shaToCheck = (record.isJpegFallback() && !record.publishedSha256.isEmpty())
            ? record.publishedSha256
            : ((expectedSourceSha256 != null && !expectedSourceSha256.isEmpty()) ? expectedSourceSha256 : record.sourceSha256);
        VerifiedStreamInfo info = verifyMediaStoreStream(resolver, uri, shaToCheck, -1L, true);
        if (!info.valid) {
            String idx = info.detail.contains("decode") ? INDEX_DECODE_FAILED : INDEX_UNREADABLE;
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, meta.mimeType, record.originalMimeType, record.convertedMimeType,
                info.sizeBytes, info.width, info.height, shaToCheck, record.originalSourceSha256, info.sha256,
                record.jpegFallbackUri, false, true, false, false, idx,
                STATUS_INVALID_COPY, info.detail, System.currentTimeMillis());
        }
        return new PublishResult(uri, record.uriString, parseIdSafely(uri), record.displayName,
            record.relativePath, record.folderName,
            meta.mimeType.isEmpty() ? record.mimeType : meta.mimeType,
            record.originalMimeType, record.convertedMimeType,
            info.sizeBytes, info.width, info.height,
            shaToCheck, record.originalSourceSha256, info.sha256, record.jpegFallbackUri,
            true, true, true, false,
            record.isJpegFallback() ? INDEX_FALLBACK_JPEG_INDEXED : INDEX_REUSED_VERIFIED,
            STATUS_REUSED_EXISTING,
            "Live MediaStore copy verified (" + info.width + "x" + info.height + ", " + meta.mimeType + ").",
            System.currentTimeMillis());
    }

    /**
     * Independent live MediaStore proof for a filename-less singleton album. Fail closed on partial
     * gallery grants, unqueryable volumes, stale records, duplicates or a same-name foreign bucket.
     */
    public boolean hasVerifiedSingletonProjectImage(PublishResult record, String expectedSourceSha256,
        String expectedName, String projectFolder) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || record == null || !record.isUsable()
            || expectedSourceSha256 == null || expectedSourceSha256.isEmpty()
            || !expectedSourceSha256.equalsIgnoreCase(record.originalSourceSha256)
            || !expectedName.equals(record.displayName) || !projectFolder.equals(record.folderName)) return false;
        String permission = Build.VERSION.SDK_INT >= 33
            ? "android.permission.READ_MEDIA_IMAGES" : "android.permission.READ_EXTERNAL_STORAGE";
        if (context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        String expectedPath = Environment.DIRECTORY_PICTURES + "/" + ROOT_FOLDER_NAME + "/" + projectFolder;
        ContentResolver resolver = context.getContentResolver();
        int count = 0;
        try {
            java.util.Set<String> volumes = MediaStore.getExternalVolumeNames(context);
            if (volumes == null || volumes.isEmpty()) return false;
            for (String volume : volumes) {
                Uri collection = MediaStore.Images.Media.getContentUri(volume);
                String[] projection = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING,
                    MediaStore.Images.Media.IS_TRASHED};
                String where = MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                    + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                    + MediaStore.Images.Media.BUCKET_DISPLAY_NAME + " = ?";
                try (Cursor cursor = resolver.query(collection, projection, where,
                    new String[]{expectedPath, expectedPath + "/", projectFolder}, null)) {
                    if (cursor == null) return false;
                    while (cursor.moveToNext()) {
                        if (++count != 1) return false;
                        String path = cursor.getString(2);
                        if (cursor.getLong(0) != record.mediaStoreId || !expectedName.equals(cursor.getString(1))
                            || !(expectedPath.equals(path) || (expectedPath + "/").equals(path))
                            || cursor.getInt(3) != 0 || cursor.getInt(4) != 0) return false;
                        // Hash the specific volume URI, not just an aggregated external ID.
                        Uri exactUri = ContentUris.withAppendedId(collection, cursor.getLong(0));
                        VerifiedStreamInfo info = verifyMediaStoreStream(resolver, exactUri,
                            record.publishedSha256, record.sizeBytes, true);
                        if (!info.valid || info.width != record.width || info.height != record.height) return false;
                    }
                }
            }
        } catch (RuntimeException e) {
            return false;
        }
        return count == 1;
    }

    private boolean waitForMediaScan(String dataPath, String mimeType) {
        if (dataPath == null || dataPath.trim().isEmpty()) {
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean scanned = new AtomicBoolean(false);
        try {
            MediaScannerConnection.scanFile(
                context,
                new String[]{dataPath},
                new String[]{mimeType},
                (path, uri) -> {
                    scanned.set(uri != null);
                    latch.countDown();
                }
            );
            latch.await(SCAN_CALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ignored) {
        }
        return scanned.get();
    }

    private List<ExistingRow> queryProjectStagingRows(
        ContentResolver resolver,
        String displayName,
        String relativePath,
        String relativePathWithSlash
    ) {
        List<ExistingRow> rows = new ArrayList<>();
        String[] projection;
        String selection;
        String[] args;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.IS_TRASHED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " = ? AND ("
                + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{displayName, relativePath, relativePathWithSlash};
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " = ? AND ("
                + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{displayName, relativePath, relativePathWithSlash};
        } else {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " = ?";
            args = new String[]{displayName};
        }
        try (Cursor cursor = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args,
            MediaStore.Images.Media._ID + " ASC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(0);
                    if (id <= 0L) continue;
                    boolean isPending = false;
                    boolean isTrashed = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        isPending = cursor.getInt(1) != 0;
                        isTrashed = cursor.getInt(2) != 0;
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        isPending = cursor.getInt(1) != 0;
                    } else {
                        String data = cursor.getString(1);
                        if (data == null || !data.contains(ROOT_FOLDER_NAME)) {
                            continue;
                        }
                    }
                    rows.add(new ExistingRow(id, isPending, isTrashed));
                }
            }
        } catch (RuntimeException ignored) {
        }
        return rows;
    }

    private RowMeta queryRowMeta(ContentResolver resolver, Uri uri) {
        String[] projection;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.IS_TRASHED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
        } else {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
        }
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    return new RowMeta(
                        cursor.getLong(0),
                        cursor.getInt(1) != 0,
                        cursor.getInt(2) != 0,
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getString(5),
                        cursor.getLong(6)
                    );
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    return new RowMeta(
                        cursor.getLong(0),
                        cursor.getInt(1) != 0,
                        false,
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getLong(5)
                    );
                } else {
                    return new RowMeta(
                        cursor.getLong(0),
                        false,
                        false,
                        "",
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getLong(3)
                    );
                }
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static VerifiedStreamInfo verifyMediaStoreStream(
        ContentResolver resolver,
        Uri uri,
        String expectedSha256,
        long expectedSize,
        boolean verifyPixelDecode
    ) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = 0L;
            try (InputStream raw = resolver.openInputStream(uri)) {
                if (raw == null) {
                    return VerifiedStreamInfo.fail("Cannot open MediaStore stream for verification.");
                }
                try (DigestInputStream din = new DigestInputStream(raw, md)) {
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    while ((n = din.read(buf)) != -1) {
                        total += n;
                    }
                }
            }
            if (total <= 0L) {
                return VerifiedStreamInfo.fail("Published MediaStore image is empty (0 bytes).");
            }
            if (expectedSize > 0L && total != expectedSize) {
                return VerifiedStreamInfo.fail("Published size mismatch: got " + total + ", expected " + expectedSize + ".");
            }
            String actualSha = bytesToHex(md.digest());
            if (expectedSha256 != null && !expectedSha256.isEmpty()
                && !expectedSha256.equalsIgnoreCase(actualSha)) {
                return new VerifiedStreamInfo(false, total, 0, 0, actualSha, "Published SHA-256 mismatch.");
            }
            int width = 0;
            int height = 0;
            try (InputStream dimIn = resolver.openInputStream(uri)) {
                if (dimIn != null) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(dimIn, null, opts);
                    width = opts.outWidth;
                    height = opts.outHeight;
                }
            } catch (RuntimeException ignored) {
            }
            if (width <= 0 || height <= 0) {
                return new VerifiedStreamInfo(false, total, width, height, actualSha,
                    "Published image decode failed (dimensions unreadable).");
            }
            if (verifyPixelDecode) {
                boolean decodedOk = false;
                try (InputStream pxIn = resolver.openInputStream(uri)) {
                    if (pxIn != null) {
                        BitmapFactory.Options pxOpts = new BitmapFactory.Options();
                        pxOpts.inSampleSize = computeSafeSampleSize(width, height, 256);
                        Bitmap sample = BitmapFactory.decodeStream(pxIn, null, pxOpts);
                        if (sample != null) {
                            decodedOk = sample.getWidth() > 0 && sample.getHeight() > 0;
                            sample.recycle();
                        }
                    }
                } catch (RuntimeException ignored) {
                }
                if (!decodedOk) {
                    return new VerifiedStreamInfo(false, total, width, height, actualSha,
                        "Published image pixel decode failed.");
                }
            }
            return new VerifiedStreamInfo(true, total, width, height, actualSha, "OK");
        } catch (IOException | SecurityException | NoSuchAlgorithmException e) {
            return VerifiedStreamInfo.fail("Read-back error: " + e.getMessage());
        }
    }

    private static int computeSafeSampleSize(int width, int height, int maxDim) {
        int sample = 1;
        while ((width / sample) > maxDim || (height / sample) > maxDim) {
            sample *= 2;
        }
        return sample;
    }

    private static boolean mimeMatches(String actual, String expected) {
        if (actual == null || actual.trim().isEmpty()) {
            return false;
        }
        if (expected == null || expected.trim().isEmpty()) {
            return actual.toLowerCase(Locale.ROOT).startsWith("image/");
        }
        String a = actual.trim().toLowerCase(Locale.ROOT);
        String e = expected.trim().toLowerCase(Locale.ROOT);
        if (a.equals(e)) return true;
        return ("image/jpg".equals(a) && "image/jpeg".equals(e))
            || ("image/jpeg".equals(a) && "image/jpg".equals(e));
    }

    /**
     * Safely removes redundant JARVIS-owned sibling staging exports (e.g. old .webp/.png/.jpg copies
     * matching JARVIS_Flow_Scene_000X.*) strictly inside Pictures/JARVIS_Flow/<Project_ID>/.
     * Never deletes keepMediaStoreId, original project images, or personal gallery photos.
     */
    private void cleanupSupersededSceneExports(String projectId, int sceneNumber, long keepMediaStoreId) {
        if (keepMediaStoreId <= 0L || sceneNumber < 1) {
            return;
        }
        String projectFolder = sanitizeProjectFolderSegment(projectId);
        String sceneStem = buildSceneStem(sceneNumber);
        String relativePath = Environment.DIRECTORY_PICTURES + "/" + ROOT_FOLDER_NAME + "/" + projectFolder;
        String relativePathWithSlash = relativePath + "/";
        ContentResolver resolver = context.getContentResolver();
        List<ExistingRow> siblings = queryProjectStagingRowsByStem(resolver, sceneStem, relativePath, relativePathWithSlash);
        for (ExistingRow row : siblings) {
            if (row.id <= 0L || row.id == keepMediaStoreId) {
                continue;
            }
            Uri siblingUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row.id);
            safeDeleteStagingUri(resolver, siblingUri, projectFolder, sceneStem);
        }
    }

    private List<ExistingRow> queryProjectStagingRowsByStem(
        ContentResolver resolver,
        String sceneStem,
        String relativePath,
        String relativePathWithSlash
    ) {
        List<ExistingRow> rows = new ArrayList<>();
        String[] projection;
        String selection;
        String[] args;
        String likePattern = sceneStem + ".%";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.IS_TRASHED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " LIKE ? AND ("
                + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{likePattern, relativePath, relativePathWithSlash};
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " LIKE ? AND ("
                + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{likePattern, relativePath, relativePathWithSlash};
        } else {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DISPLAY_NAME
            };
            selection = MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?";
            args = new String[]{likePattern};
        }
        try (Cursor cursor = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args,
            MediaStore.Images.Media._ID + " ASC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(0);
                    if (id <= 0L) continue;
                    boolean isPending = false;
                    boolean isTrashed = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        isPending = cursor.getInt(1) != 0;
                        isTrashed = cursor.getInt(2) != 0;
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        isPending = cursor.getInt(1) != 0;
                    } else {
                        String data = cursor.getString(1);
                        if (data == null || !data.contains(ROOT_FOLDER_NAME)) {
                            continue;
                        }
                    }
                    rows.add(new ExistingRow(id, isPending, isTrashed));
                }
            }
        } catch (RuntimeException ignored) {
        }
        return rows;
    }

    /** Pure-Java ownership guard: only rows inside JARVIS_Flow/<projectFolder>/ matching JARVIS_Flow_Scene_ may be pruned. */
    public static boolean isOwnedStagingRow(
        String relativePath,
        String dataPath,
        String displayName,
        String projectFolder,
        String sceneStem
    ) {
        if (displayName == null || sceneStem == null || sceneStem.isEmpty()) {
            return false;
        }
        String nameLower = displayName.trim().toLowerCase(Locale.ROOT);
        String stemLower = sceneStem.trim().toLowerCase(Locale.ROOT);
        if (!nameLower.startsWith("jarvis_flow_scene_") || !nameLower.startsWith(stemLower + ".")) {
            return false;
        }
        return matchesProjectFolder(relativePath, dataPath, projectFolder);
    }

    private void safeDeleteStagingUri(ContentResolver resolver, Uri uri, String projectFolder, String sceneStem) {
        if (resolver == null || uri == null) return;
        try {
            String[] proj = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? new String[]{
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.RELATIVE_PATH,
                    MediaStore.Images.Media.DATA
                }
                : new String[]{
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATA
                };
            boolean owned = false;
            try (Cursor c = resolver.query(uri, proj, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    String rel = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? c.getString(1) : "";
                    String data = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? c.getString(2) : c.getString(1);
                    owned = isOwnedStagingRow(rel, data, name, projectFolder, sceneStem);
                }
            }
            if (owned) {
                resolver.delete(uri, null, null);
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static int[] decodeImageDimensions(File source) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getAbsolutePath(), opts);
            return new int[]{opts.outWidth, opts.outHeight};
        } catch (RuntimeException e) {
            return new int[]{0, 0};
        }
    }

    private static boolean matchesProjectFolder(String relPath, String dataPath, String projectFolder) {
        String target = ROOT_FOLDER_NAME + "/" + projectFolder;
        if (relPath != null && relPath.replace('\\', '/').contains(target)) {
            return true;
        }
        return dataPath != null && dataPath.replace('\\', '/').contains(target);
    }

    private static long parseIdSafely(Uri uri) {
        try {
            return ContentUris.parseId(uri);
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    private static String bytesToHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    /** Independent MediaStore inventory snapshot of Pictures/JARVIS_Flow/&lt;projectFolder&gt;. */
    public static final class FolderInventoryResult {
        public final boolean verified;
        public final String folderPath;
        public final String folderName;
        public final int totalImageCount;
        public final int matchingCanonicalCount;
        public final String matchedDisplayName;
        public final String matchedUriString;
        public final long matchedMediaStoreId;
        public final int matchedWidth;
        public final int matchedHeight;
        public final String status;
        public final String detail;

        public FolderInventoryResult(
            boolean verified,
            String folderPath,
            String folderName,
            int totalImageCount,
            int matchingCanonicalCount,
            String matchedDisplayName,
            String matchedUriString,
            long matchedMediaStoreId,
            int matchedWidth,
            int matchedHeight,
            String status,
            String detail
        ) {
            this.verified = verified;
            this.folderPath = folderPath != null ? folderPath : "";
            this.folderName = folderName != null ? folderName : "";
            this.totalImageCount = totalImageCount;
            this.matchingCanonicalCount = matchingCanonicalCount;
            this.matchedDisplayName = matchedDisplayName != null ? matchedDisplayName : "";
            this.matchedUriString = matchedUriString != null ? matchedUriString : "";
            this.matchedMediaStoreId = matchedMediaStoreId;
            this.matchedWidth = matchedWidth;
            this.matchedHeight = matchedHeight;
            this.status = status != null ? status : "";
            this.detail = detail != null ? detail : "";
        }

        public String toSummaryString() {
            return status + " (folder=" + folderName
                + ", total=" + totalImageCount
                + ", matching=" + matchingCanonicalCount
                + (matchedDisplayName.isEmpty() ? "" : ", file=" + matchedDisplayName)
                + (matchedWidth > 0 && matchedHeight > 0 ? ", dims=" + matchedWidth + "x" + matchedHeight : "")
                + ")";
        }
    }

    /**
     * Queries MediaStore strictly inside Pictures/JARVIS_Flow/&lt;projectFolder&gt; (excluding pending
     * and trashed rows) and independently confirms whether the folder contains EXACTLY ONE canonical
     * image matching the expected scene record. Never returns verified=true on ambiguous, empty,
     * unreadable, or mismatched folder contents.
     */
    public FolderInventoryResult inspectProjectFolderInventory(
        String projectId,
        int sceneNumber,
        PublishResult expectedRecord
    ) {
        String folderName = sanitizeProjectFolderSegment(projectId);
        String relNoSlash = buildRelativeFolderPath(projectId);
        String relSlash = relNoSlash + "/";
        String expectedStem = buildSceneStem(sceneNumber);
        String expectedName = (expectedRecord != null && expectedRecord.displayName != null)
            ? expectedRecord.displayName.trim() : "";
        String expectedSha = (expectedRecord != null)
            ? (expectedRecord.isJpegFallback() && !expectedRecord.publishedSha256.isEmpty()
                ? expectedRecord.publishedSha256 : expectedRecord.originalSourceSha256)
            : "";
        if (context == null) {
            return new FolderInventoryResult(false, relNoSlash, folderName, 0, 0, "", "", 0L, 0, 0,
                "INVENTORY_UNAVAILABLE", "Context unavailable.");
        }
        ContentResolver resolver = context.getContentResolver();
        List<ExistingRow> allRows = new ArrayList<>();
        String[] projection;
        String selection;
        String[] args;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.IS_TRASHED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
            selection = "(" + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{relNoSlash, relSlash};
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
            selection = "(" + MediaStore.Images.Media.RELATIVE_PATH + " = ? OR "
                + MediaStore.Images.Media.RELATIVE_PATH + " = ?)";
            args = new String[]{relNoSlash, relSlash};
        } else {
            projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
            selection = MediaStore.Images.Media.DATA + " LIKE ?";
            args = new String[]{"%/" + ROOT_FOLDER_NAME + "/" + folderName + "/%"};
        }

        int totalValid = 0;
        int matchingCount = 0;
        String matchedName = "";
        String matchedUriStr = "";
        long matchedId = 0L;
        int matchedW = 0;
        int matchedH = 0;
        String matchedDetail = "";

        try (Cursor cursor = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args,
            MediaStore.Images.Media._ID + " ASC")) {
            if (cursor == null) {
                return new FolderInventoryResult(false, relNoSlash, folderName, 0, 0, "", "", 0L, 0, 0,
                    "INVENTORY_UNAVAILABLE", "MediaStore cursor returned null.");
            }
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                if (id <= 0L) continue;
                String dispName = cursor.getString(1);
                if (dispName == null) dispName = "";
                boolean isPending = false;
                boolean isTrashed = false;
                String mime;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    isPending = cursor.getInt(2) != 0;
                    isTrashed = cursor.getInt(3) != 0;
                    mime = cursor.getString(5);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    isPending = cursor.getInt(2) != 0;
                    mime = cursor.getString(4);
                } else {
                    mime = cursor.getString(3);
                }
                if (isPending || isTrashed) continue;
                totalValid++;
                allRows.add(new ExistingRow(id, false, false));

                String lowerName = dispName.toLowerCase(Locale.ROOT);
                String lowerExpected = expectedName.toLowerCase(Locale.ROOT);
                String lowerStem = expectedStem.toLowerCase(Locale.ROOT);
                boolean nameMatches = (!lowerExpected.isEmpty() && lowerName.equals(lowerExpected))
                    || lowerName.startsWith(lowerStem + ".");
                boolean idMatches = expectedRecord != null && expectedRecord.mediaStoreId > 0L
                    && expectedRecord.mediaStoreId == id;
                if (nameMatches || idMatches) {
                    Uri rowUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                    long expectedSize = (expectedRecord != null && !expectedRecord.isJpegFallback())
                        ? expectedRecord.sizeBytes : 0L;
                    VerifiedStreamInfo info = verifyMediaStoreStream(resolver, rowUri, expectedSha, expectedSize, true);
                    boolean dimsOk = expectedRecord == null || expectedRecord.width <= 0 || expectedRecord.height <= 0
                        || (info.width == expectedRecord.width && info.height == expectedRecord.height);
                    if (info.valid && dimsOk) {
                        matchingCount++;
                        matchedName = dispName;
                        matchedUriStr = rowUri.toString();
                        matchedId = id;
                        matchedW = info.width;
                        matchedH = info.height;
                        matchedDetail = "sha256=" + (info.sha256.length() > 12 ? info.sha256.substring(0, 12) : info.sha256);
                    }
                }
            }
        } catch (RuntimeException e) {
            return new FolderInventoryResult(false, relNoSlash, folderName, 0, 0, "", "", 0L, 0, 0,
                "INVENTORY_UNAVAILABLE", "MediaStore query error: " + e.getMessage());
        }

        if (totalValid == 0) {
            return new FolderInventoryResult(false, relNoSlash, folderName, 0, 0, "", "", 0L, 0, 0,
                "EMPTY_FOLDER", "No non-pending images in " + relNoSlash);
        }
        if (totalValid == 1 && matchingCount == 1) {
            return new FolderInventoryResult(true, relNoSlash, folderName, 1, 1,
                matchedName, matchedUriStr, matchedId, matchedW, matchedH,
                "VERIFIED_SINGLE_CANONICAL_IMAGE",
                "Verified single canonical file in project folder (" + matchedDetail + ").");
        }
        if (totalValid > 1) {
            return new FolderInventoryResult(false, relNoSlash, folderName, totalValid, matchingCount,
                matchedName, matchedUriStr, matchedId, matchedW, matchedH,
                "MULTIPLE_IMAGES_IN_FOLDER",
                "Folder contains " + totalValid + " images; visual or exact metadata match required.");
        }
        return new FolderInventoryResult(false, relNoSlash, folderName, totalValid, matchingCount,
            matchedName, matchedUriStr, matchedId, matchedW, matchedH,
            "EXPECTED_FILE_NOT_VERIFIED",
            "Single file in folder did not match expected canonical Scene " + sceneNumber + " record.");
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0L) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class ExistingRow {
        final long id;
        final boolean isPending;
        final boolean isTrashed;

        ExistingRow(long id, boolean isPending, boolean isTrashed) {
            this.id = id;
            this.isPending = isPending;
            this.isTrashed = isTrashed;
        }
    }

    private static final class RowMeta {
        final long id;
        final boolean isPending;
        final boolean isTrashed;
        final String relativePath;
        final String dataPath;
        final String mimeType;
        final long size;

        RowMeta(long id, boolean isPending, boolean isTrashed, String relativePath, String dataPath, String mimeType, long size) {
            this.id = id;
            this.isPending = isPending;
            this.isTrashed = isTrashed;
            this.relativePath = relativePath != null ? relativePath : "";
            this.dataPath = dataPath != null ? dataPath : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.size = size;
        }
    }

    private static final class VerifiedStreamInfo {
        final boolean valid;
        final long sizeBytes;
        final int width;
        final int height;
        final String sha256;
        final String detail;

        VerifiedStreamInfo(boolean valid, long sizeBytes, int width, int height, String sha256, String detail) {
            this.valid = valid;
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.sha256 = sha256 != null ? sha256 : "";
            this.detail = detail != null ? detail : "";
        }

        static VerifiedStreamInfo fail(String detail) {
            return new VerifiedStreamInfo(false, 0L, 0, 0, "", detail);
        }
    }
}

