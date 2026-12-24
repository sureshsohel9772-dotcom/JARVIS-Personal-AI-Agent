package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Android 10-16 scoped-storage MediaStore publisher for Sample 3D Preview MP4s (Version 1013).
 *
 * Publishes verified preview videos to Movies/JARVIS/Previews/ while retaining the private
 * original inside artifacts/previews/. Prevents duplicate exports by matching existing entries
 * on DISPLAY_NAME + RELATIVE_PATH + SHA-256, and verifies size, duration, and resolution.
 */
final class Sample4PreviewGalleryPublisher {

    static final String FOLDER = "Movies/JARVIS/Previews/";
    static final String MIME_TYPE = "video/mp4";
    private static final Pattern SAFE_PREVIEW_NAME = Pattern.compile("^JARVIS_Preview_[A-Za-z0-9._-]+\\.mp4$");

    static final class PublishResult {
        final String uri;
        final String displayName;
        final String relativePath;
        final long sizeBytes;
        final long durationMs;
        final int width;
        final int height;
        final boolean reusedExisting;
        final String sha256;

        PublishResult(String uri, String displayName, String relativePath, long sizeBytes,
                      long durationMs, int width, int height, boolean reusedExisting, String sha256) {
            this.uri = uri;
            this.displayName = displayName;
            this.relativePath = relativePath;
            this.sizeBytes = sizeBytes;
            this.durationMs = durationMs;
            this.width = width;
            this.height = height;
            this.reusedExisting = reusedExisting;
            this.sha256 = sha256;
        }
    }

    private final Context context;
    private final ContentResolver resolver;

    Sample4PreviewGalleryPublisher(Context context) {
        this.context = context.getApplicationContext();
        this.resolver = this.context.getContentResolver();
    }

    /** Validates that a preview filename is safe (no separators/traversal) and matches JARVIS preview naming. */
    static boolean isValidPreviewFileName(String name) {
        if (name == null || name.isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) {
            return false;
        }
        return SAFE_PREVIEW_NAME.matcher(name).matches();
    }

    /** Pure-Java duplicate key ensuring consistent matching across retries and restarts. */
    static String duplicateKey(String displayName, String sha256) {
        String safeName = displayName == null ? "" : displayName.trim();
        String safeSha = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
        return FOLDER + safeName + "|" + safeSha;
    }

    /**
     * Publishes a verified private preview MP4 into Movies/JARVIS/Previews/.
     * Reuses an existing identical publication instead of creating duplicates.
     */
    PublishResult publish(File source, String displayName, String expectedSha256) throws Exception {
        if (Build.VERSION.SDK_INT < 29) {
            throw new IOException("Gallery export requires Android 10 or newer.");
        }
        if (source == null || !source.isFile() || source.length() <= 0L) {
            throw new IOException("Preview MP4 file missing or empty.");
        }
        if (!isValidPreviewFileName(displayName)) {
            throw new IOException("Invalid preview filename: " + displayName);
        }
        String sha = (expectedSha256 != null && expectedSha256.matches("[0-9a-fA-F]{64}"))
            ? expectedSha256.toLowerCase(Locale.ROOT)
            : ProjectRepository.computeSha256Hex(source);

        long expectedSize = source.length();
        int[] srcMeta = inspectMedia(source, null);
        long expectedDurationMs = srcMeta[0];
        int expectedW = srcMeta[1];
        int expectedH = srcMeta[2];

        Uri collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);

        // Duplicate prevention: reuse any already-published entry matching name + folder + SHA-256.
        String[] proj = new String[]{
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.IS_PENDING,
            MediaStore.Video.Media.SIZE
        };
        try (Cursor c = resolver.query(
            collection,
            proj,
            MediaStore.Video.Media.DISPLAY_NAME + "=? AND " + MediaStore.Video.Media.RELATIVE_PATH + "=?",
            new String[]{displayName, FOLDER},
            null
        )) {
            if (c != null) {
                while (c.moveToNext()) {
                    Uri existingUri = ContentUris.withAppendedId(collection, c.getLong(0));
                    int pending = c.getInt(1);
                    try {
                        if (sha.equalsIgnoreCase(computeUriSha256(existingUri))) {
                            if (pending != 0) {
                                markPublished(existingUri);
                            }
                            int[] pubMeta = inspectMedia(null, existingUri);
                            long dur = pubMeta[0] > 0 ? pubMeta[0] : expectedDurationMs;
                            int w = pubMeta[1] > 0 ? pubMeta[1] : expectedW;
                            int h = pubMeta[2] > 0 ? pubMeta[2] : expectedH;
                            return new PublishResult(existingUri.toString(), displayName, FOLDER + displayName,
                                expectedSize, dur, w, h, true, sha);
                        }
                    } catch (IOException | SecurityException ignored) {
                        // Continue checking other entries or insert fresh.
                    }
                }
            }
        }

        // Insert new scoped-storage MediaStore record as pending until verified.
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE);
        values.put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER);
        values.put(MediaStore.Video.Media.IS_PENDING, 1);

        Uri inserted = resolver.insert(collection, values);
        if (inserted == null) {
            throw new IOException("MediaStore could not create Gallery entry in " + FOLDER);
        }

        boolean committed = false;
        try {
            long copied = 0L;
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = resolver.openOutputStream(inserted, "w")) {
                if (out == null) {
                    throw new IOException("Gallery output stream unavailable.");
                }
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    copied += n;
                }
                out.flush();
            }
            if (copied != expectedSize) {
                throw new IOException("Gallery size mismatch (" + copied + " vs " + expectedSize + " bytes).");
            }
            String actualSha = computeUriSha256(inserted);
            if (!sha.equalsIgnoreCase(actualSha)) {
                throw new IOException("Gallery SHA-256 verification failed.");
            }
            int[] pubMeta = inspectMedia(null, inserted);
            if (pubMeta[1] <= 0 || pubMeta[2] <= 0 || pubMeta[0] <= 0) {
                throw new IOException("Gallery video metadata unreadable (duration/resolution check failed).");
            }
            if (expectedW > 0 && expectedH > 0 && (pubMeta[1] != expectedW || pubMeta[2] != expectedH)) {
                throw new IOException("Gallery resolution mismatch (" + pubMeta[1] + "x" + pubMeta[2]
                    + " vs " + expectedW + "x" + expectedH + ").");
            }
            markPublished(inserted);
            committed = true;
            return new PublishResult(inserted.toString(), displayName, FOLDER + displayName,
                copied, pubMeta[0], pubMeta[1], pubMeta[2], false, sha);
        } finally {
            if (!committed) {
                try {
                    resolver.delete(inserted, null, null);
                } catch (RuntimeException ignored) {}
            }
        }
    }

    private void markPublished(Uri uri) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.IS_PENDING, 0);
        if (resolver.update(uri, v, null, null) <= 0) {
            throw new IOException("Failed to mark Gallery preview as published.");
        }
    }

    private String computeUriSha256(Uri uri) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Published Gallery stream unreadable.");
            }
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format(Locale.US, "%02x", b & 255));
        }
        return sb.toString();
    }

    private int[] inspectMedia(File file, Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            if (file != null) {
                r.setDataSource(file.getAbsolutePath());
            } else if (uri != null) {
                r.setDataSource(context, uri);
            } else {
                return new int[]{0, 0, 0};
            }
            String dStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String wStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String hStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            int dur = dStr != null ? (int) Math.min(Integer.MAX_VALUE, Long.parseLong(dStr)) : 0;
            int w = wStr != null ? Integer.parseInt(wStr) : 0;
            int h = hStr != null ? Integer.parseInt(hStr) : 0;
            return new int[]{dur, w, h};
        } catch (RuntimeException ignored) {
            return new int[]{0, 0, 0};
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }
}
