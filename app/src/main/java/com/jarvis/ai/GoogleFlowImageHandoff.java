package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Publishes verified scene images into a deterministic, project-specific MediaStore folder:
 * Pictures/JARVIS_Flow/<Project_ID>/JARVIS_Flow_Scene_0001.<ext>
 *
 * Guarantees:
 * - Never moves, modifies, or deletes original verified project artifacts or user personal photos.
 * - Detects real image format (magic bytes) so extension and MIME type always match.
 * - Verifies insert, byte write, close, IS_PENDING == 0 clearance, size, dimensions, and SHA-256.
 * - Reuses a valid already-published copy on Resume without creating duplicate MediaStore entries.
 * - Cleans up only duplicate or corrupt JARVIS staging copies inside the same project folder.
 */
public final class GoogleFlowImageHandoff {

    public static final String ROOT_FOLDER_NAME = "JARVIS_Flow";
    public static final String STATUS_VERIFIED_PUBLISHED = "VERIFIED_PUBLISHED";
    public static final String STATUS_REUSED_EXISTING = "REUSED_EXISTING";
    public static final String STATUS_PENDING_STUCK = "PENDING_STUCK";
    public static final String STATUS_INVALID_COPY = "INVALID_COPY";
    public static final String STATUS_SOURCE_INVALID = "SOURCE_INVALID";
    public static final String STATUS_PUBLISH_FAILED = "PUBLISH_FAILED";

    private static final long VERIFY_POLL_INTERVAL_MS = 250L;
    private static final long VERIFY_TIMEOUT_MS = 3000L;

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
        public final long sizeBytes;
        public final int width;
        public final int height;
        public final String sourceSha256;
        public final String publishedSha256;
        public final boolean reusedExisting;
        public final boolean isPendingCleared;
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
            this.uri = uri;
            this.uriString = uriString != null ? uriString : (uri != null ? uri.toString() : "");
            this.mediaStoreId = mediaStoreId;
            this.displayName = displayName != null ? displayName : "";
            this.relativePath = relativePath != null ? relativePath : "";
            this.folderName = folderName != null ? folderName : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.sourceSha256 = sourceSha256 != null ? sourceSha256 : "";
            this.publishedSha256 = publishedSha256 != null ? publishedSha256 : "";
            this.reusedExisting = reusedExisting;
            this.isPendingCleared = isPendingCleared;
            this.status = status != null ? status : STATUS_PUBLISH_FAILED;
            this.detail = detail != null ? detail : "";
            this.verifiedAtMs = verifiedAtMs;
        }

        public boolean isUsable() {
            return (STATUS_VERIFIED_PUBLISHED.equals(status) || STATUS_REUSED_EXISTING.equals(status))
                && !uriString.isEmpty()
                && !displayName.isEmpty()
                && isPendingCleared
                && sizeBytes > 0L
                && width > 0
                && height > 0
                && !sourceSha256.isEmpty()
                && sourceSha256.equalsIgnoreCase(publishedSha256);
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
                obj.put("sizeBytes", sizeBytes);
                obj.put("width", width);
                obj.put("height", height);
                obj.put("sourceSha256", sourceSha256);
                obj.put("publishedSha256", publishedSha256);
                obj.put("reusedExisting", reusedExisting);
                obj.put("isPendingCleared", isPendingCleared);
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
            return new PublishResult(
                null,
                uriStr,
                obj.optLong("mediaStoreId", 0L),
                obj.optString("displayName", ""),
                obj.optString("relativePath", ""),
                obj.optString("folderName", ""),
                obj.optString("mimeType", ""),
                obj.optLong("sizeBytes", 0L),
                obj.optInt("width", 0),
                obj.optInt("height", 0),
                obj.optString("sourceSha256", ""),
                obj.optString("publishedSha256", ""),
                obj.optBoolean("reusedExisting", false),
                obj.optBoolean("isPendingCleared", false),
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

    public static String buildDisplayName(int sceneNumber, String extension) {
        String safeExt = (extension != null && extension.startsWith(".")) ? extension : ".png";
        return String.format(Locale.US, "JARVIS_Flow_Scene_%04d%s", sceneNumber, safeExt);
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

        final String sourceSha256 = ProjectRepository.computeSha256Hex(source);
        final long sourceSize = source.length();
        final ImageFormat format = detectImageFormat(source);
        final int[] sourceDims = decodeImageDimensions(source);
        if (sourceDims[0] <= 0 || sourceDims[1] <= 0) {
            throw new IOException("Source scene image dimensions could not be decoded.");
        }

        final String projectFolder = sanitizeProjectFolderSegment(projectId);
        final String displayName = buildDisplayName(sceneNumber, format.extension);
        final String relativePath = Environment.DIRECTORY_PICTURES + "/" + ROOT_FOLDER_NAME + "/" + projectFolder;
        final String relativePathWithSlash = relativePath + "/";
        final ContentResolver resolver = context.getContentResolver();

        // 1. Check whether a prior persisted record or existing MediaStore row in THIS project folder
        //    is already complete, pending-cleared, and matches SHA-256 + dimensions.
        List<ExistingRow> existingRows = queryProjectStagingRows(resolver, displayName, relativePath, relativePathWithSlash);
        ExistingRow canonicalReusable = null;
        List<ExistingRow> rowsToDelete = new ArrayList<>();

        for (ExistingRow row : existingRows) {
            if (canonicalReusable == null && !row.isPending && row.id > 0L) {
                Uri rowUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row.id);
                VerifiedStreamInfo info = verifyMediaStoreStream(resolver, rowUri, sourceSha256, sourceSize);
                if (info.valid && info.width > 0 && info.height > 0) {
                    canonicalReusable = row;
                    continue;
                }
            }
            rowsToDelete.add(row);
        }

        // Remove ONLY duplicate/corrupt JARVIS staging rows inside this project's JARVIS_Flow subfolder.
        for (ExistingRow stale : rowsToDelete) {
            try {
                Uri staleUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, stale.id);
                resolver.delete(staleUri, null, null);
            } catch (RuntimeException ignored) {
            }
        }

        if (canonicalReusable != null) {
            Uri reuseUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, canonicalReusable.id);
            VerifiedStreamInfo info = verifyMediaStoreStream(resolver, reuseUri, sourceSha256, sourceSize);
            if (info.valid) {
                return new PublishResult(
                    reuseUri,
                    reuseUri.toString(),
                    canonicalReusable.id,
                    displayName,
                    relativePath,
                    projectFolder,
                    format.mimeType,
                    info.sizeBytes,
                    info.width > 0 ? info.width : sourceDims[0],
                    info.height > 0 ? info.height : sourceDims[1],
                    sourceSha256,
                    info.sha256,
                    true,
                    true,
                    STATUS_REUSED_EXISTING,
                    "Reused verified existing staging copy (" + info.width + "x" + info.height + ").",
                    System.currentTimeMillis()
                );
            }
        }

        // Also check prior persisted URI directly in case relative-path query returned empty on an OEM ROM.
        if (priorPersisted != null && priorPersisted.mediaStoreId > 0L
            && displayName.equals(priorPersisted.displayName)
            && sourceSha256.equalsIgnoreCase(priorPersisted.sourceSha256)) {
            Uri priorUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, priorPersisted.mediaStoreId);
            RowMeta meta = queryRowMeta(resolver, priorUri);
            if (meta != null && !meta.isPending && matchesProjectFolder(meta.relativePath, meta.dataPath, projectFolder)) {
                VerifiedStreamInfo info = verifyMediaStoreStream(resolver, priorUri, sourceSha256, sourceSize);
                if (info.valid) {
                    return new PublishResult(
                        priorUri,
                        priorUri.toString(),
                        priorPersisted.mediaStoreId,
                        displayName,
                        relativePath,
                        projectFolder,
                        format.mimeType,
                        info.sizeBytes,
                        info.width > 0 ? info.width : sourceDims[0],
                        info.height > 0 ? info.height : sourceDims[1],
                        sourceSha256,
                        info.sha256,
                        true,
                        true,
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
            try (FileInputStream input = new FileInputStream(source);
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
                    // Retry once in case MediaStore transiently returned 0 before stream close settled.
                    sleepQuietly(150L);
                    resolver.update(insertedUri, ready, null, null);
                }
            }

            // Best-effort MediaScanner notification so Photo Picker / Collections sees the album faster.
            RowMeta preScanMeta = queryRowMeta(resolver, insertedUri);
            if (preScanMeta != null && preScanMeta.dataPath != null && !preScanMeta.dataPath.isEmpty()) {
                try {
                    MediaScannerConnection.scanFile(
                        context,
                        new String[]{preScanMeta.dataPath},
                        new String[]{format.mimeType},
                        null
                    );
                } catch (RuntimeException ignored) {
                }
            }

            // 3. Bounded read-back verification: IS_PENDING == 0, readable bytes, size, SHA-256, dimensions.
            long deadline = System.currentTimeMillis() + VERIFY_TIMEOUT_MS;
            RowMeta verifiedMeta = null;
            VerifiedStreamInfo streamInfo = null;
            while (System.currentTimeMillis() <= deadline) {
                verifiedMeta = queryRowMeta(resolver, insertedUri);
                boolean pendingCleared = verifiedMeta != null && !verifiedMeta.isPending;
                if (pendingCleared) {
                    streamInfo = verifyMediaStoreStream(resolver, insertedUri, sourceSha256, sourceSize);
                    if (streamInfo.valid && streamInfo.width > 0 && streamInfo.height > 0) {
                        break;
                    }
                }
                sleepQuietly(VERIFY_POLL_INTERVAL_MS);
            }

            long mediaStoreId = parseIdSafely(insertedUri);
            if (verifiedMeta == null || verifiedMeta.isPending) {
                return new PublishResult(
                    insertedUri,
                    insertedUri.toString(),
                    mediaStoreId,
                    displayName,
                    relativePath,
                    projectFolder,
                    format.mimeType,
                    0L,
                    0,
                    0,
                    sourceSha256,
                    "",
                    false,
                    false,
                    STATUS_PENDING_STUCK,
                    "Published MediaStore copy remained IS_PENDING=1 after verification wait.",
                    System.currentTimeMillis()
                );
            }
            if (streamInfo == null || !streamInfo.valid) {
                return new PublishResult(
                    insertedUri,
                    insertedUri.toString(),
                    mediaStoreId,
                    displayName,
                    relativePath,
                    projectFolder,
                    format.mimeType,
                    streamInfo != null ? streamInfo.sizeBytes : 0L,
                    streamInfo != null ? streamInfo.width : 0,
                    streamInfo != null ? streamInfo.height : 0,
                    sourceSha256,
                    streamInfo != null ? streamInfo.sha256 : "",
                    false,
                    true,
                    STATUS_INVALID_COPY,
                    streamInfo != null ? streamInfo.detail : "MediaStore read-back failed.",
                    System.currentTimeMillis()
                );
            }

            writeComplete = true;
            return new PublishResult(
                insertedUri,
                insertedUri.toString(),
                mediaStoreId,
                displayName,
                relativePath,
                projectFolder,
                format.mimeType,
                streamInfo.sizeBytes,
                streamInfo.width,
                streamInfo.height,
                sourceSha256,
                streamInfo.sha256,
                false,
                true,
                STATUS_VERIFIED_PUBLISHED,
                "Published and SHA-256 verified (" + streamInfo.width + "x" + streamInfo.height + ", " + streamInfo.sizeBytes + " bytes).",
                System.currentTimeMillis()
            );
        } finally {
            if (!writeComplete) {
                try {
                    resolver.delete(insertedUri, null, null);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    /** Re-verifies an already persisted PublishResult directly against live MediaStore state. */
    public PublishResult verifyPublishedRecord(PublishResult record, String expectedSourceSha256) {
        if (record == null || record.uriString.isEmpty()) {
            return new PublishResult(null, "", 0L, "", "", "", "", 0L, 0, 0,
                expectedSourceSha256, "", false, false, STATUS_INVALID_COPY, "No published URI.", System.currentTimeMillis());
        }
        Uri uri;
        try {
            uri = record.uri != null ? record.uri : Uri.parse(record.uriString);
        } catch (RuntimeException e) {
            return new PublishResult(null, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, 0L, 0, 0,
                expectedSourceSha256, "", false, false, STATUS_INVALID_COPY, "Invalid URI.", System.currentTimeMillis());
        }
        ContentResolver resolver = context.getContentResolver();
        RowMeta meta = queryRowMeta(resolver, uri);
        if (meta == null) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, 0L, 0, 0,
                expectedSourceSha256, "", false, false, STATUS_INVALID_COPY, "MediaStore row missing.", System.currentTimeMillis());
        }
        if (meta.isPending) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, 0L, 0, 0,
                expectedSourceSha256, "", false, false, STATUS_PENDING_STUCK, "MediaStore row still IS_PENDING=1.", System.currentTimeMillis());
        }
        String shaToCheck = (expectedSourceSha256 != null && !expectedSourceSha256.isEmpty())
            ? expectedSourceSha256 : record.sourceSha256;
        VerifiedStreamInfo info = verifyMediaStoreStream(resolver, uri, shaToCheck, -1L);
        if (!info.valid) {
            return new PublishResult(uri, record.uriString, record.mediaStoreId, record.displayName,
                record.relativePath, record.folderName, record.mimeType, info.sizeBytes, info.width, info.height,
                shaToCheck, info.sha256, false, true, STATUS_INVALID_COPY, info.detail, System.currentTimeMillis());
        }
        return new PublishResult(uri, record.uriString, parseIdSafely(uri), record.displayName,
            record.relativePath, record.folderName, record.mimeType, info.sizeBytes, info.width, info.height,
            shaToCheck, info.sha256, true, true, STATUS_REUSED_EXISTING, "Live MediaStore copy verified.", System.currentTimeMillis());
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        isPending = cursor.getInt(1) != 0;
                    } else {
                        String data = cursor.getString(1);
                        if (data == null || !data.contains(ROOT_FOLDER_NAME)) {
                            continue; // Never touch non-JARVIS files on pre-Q devices
                        }
                    }
                    rows.add(new ExistingRow(id, isPending));
                }
            }
        } catch (RuntimeException ignored) {
        }
        return rows;
    }

    private RowMeta queryRowMeta(ContentResolver resolver, Uri uri) {
        String[] projection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            ? new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            }
            : new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE
            };
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    return new RowMeta(
                        cursor.getLong(0),
                        cursor.getInt(1) != 0,
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getLong(5)
                    );
                } else {
                    return new RowMeta(
                        cursor.getLong(0),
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
        long expectedSize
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
                return new VerifiedStreamInfo(false, total, width, height, actualSha, "Published image dimensions unreadable.");
            }
            return new VerifiedStreamInfo(true, total, width, height, actualSha, "OK");
        } catch (IOException | SecurityException | NoSuchAlgorithmException e) {
            return VerifiedStreamInfo.fail("Read-back error: " + e.getMessage());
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

        ExistingRow(long id, boolean isPending) {
            this.id = id;
            this.isPending = isPending;
        }
    }

    private static final class RowMeta {
        final long id;
        final boolean isPending;
        final String relativePath;
        final String dataPath;
        final String mimeType;
        final long size;

        RowMeta(long id, boolean isPending, String relativePath, String dataPath, String mimeType, long size) {
            this.id = id;
            this.isPending = isPending;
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
