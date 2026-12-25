package com.jarvis.ai;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.io.*;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Android 16-compatible scoped-storage Gallery publisher (Movies/JARVIS/).
 * - Reuses existing verified matching file instead of duplicating on Resume.
 * - Safely recovers or cleans up interrupted IS_PENDING=1 entries.
 * - Verifies post-publish IS_PENDING=0, exact file size, SHA-256, and playback readability.
 * - Preserves all previous verified MP4 files.
 */
final class LocalFinalVideoPublisher {
    static final String FOLDER = "Movies/JARVIS/";
    private final ContentResolver resolver;

    static final class PublishVerification {
        final String uri;
        final String folder;
        final String displayName;
        final long sizeBytes;
        final String sha256;
        final boolean reusedExisting;
        final boolean isPendingCleared;
        final boolean playbackAccessible;

        PublishVerification(String uri, String folder, String displayName, long sizeBytes,
                            String sha256, boolean reusedExisting,
                            boolean isPendingCleared, boolean playbackAccessible) {
            this.uri = uri;
            this.folder = folder;
            this.displayName = displayName;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
            this.reusedExisting = reusedExisting;
            this.isPendingCleared = isPendingCleared;
            this.playbackAccessible = playbackAccessible;
        }
    }

    LocalFinalVideoPublisher(Context c) { resolver = c.getContentResolver(); }

    String publish(File source, String name, String sha, LocalFinalVideoService.Cancellation cancel) throws Exception {
        return publishVerified(source, name, sha, cancel, null).uri;
    }

    PublishVerification publishVerified(File source, String name, String sha,
                                        LocalFinalVideoService.Cancellation cancel,
                                        LocalFinalVideoService.Progress progress) throws Exception {
        if (Build.VERSION.SDK_INT < 29) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Requires Android 10+");
        }
        if (source == null || !source.isFile() || source.length() <= 0L) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Source MP4 missing or empty");
        }
        if (name == null || !name.matches("JARVIS_Final_[a-fA-F0-9-]+\\.mp4")) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Invalid output name");
        }
        if (sha == null || sha.length() != 64) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Invalid SHA-256");
        }
        long expectedSize = source.length();
        if (progress != null) progress.report("GALLERY_CHECKING_EXISTING");

        Uri collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        List<Uri> stalePendingToClean = new ArrayList<>();
        String[] proj = new String[]{
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.IS_PENDING,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DISPLAY_NAME
        };
        // Check existing entries in Movies/JARVIS/ with matching name OR matching size to avoid duplicates on Resume.
        try (Cursor c = resolver.query(
            collection, proj,
            "(" + MediaStore.Video.Media.DISPLAY_NAME + "=? OR " + MediaStore.Video.Media.SIZE + "=?) AND ("
                + MediaStore.Video.Media.RELATIVE_PATH + "=? OR " + MediaStore.Video.Media.RELATIVE_PATH + "=?)",
            new String[]{name, String.valueOf(expectedSize), FOLDER, "Movies/JARVIS"},
            null
        )) {
            if (c != null) while (c.moveToNext()) {
                LocalFinalVideoService.check(cancel);
                Uri uri = ContentUris.withAppendedId(collection, c.getLong(0));
                int pending = c.getInt(1);
                long rowSize = c.getLong(2);
                String rowName = c.getString(3);
                try {
                    if (rowSize == expectedSize && sha.equalsIgnoreCase(hash(uri, cancel))) {
                        if (pending != 0) visibleAndVerify(uri, expectedSize, cancel);
                        boolean readable = isPlaybackAccessible(uri);
                        if (!readable) throw new IOException("Existing Gallery entry not readable");
                        if (progress != null) progress.report("GALLERY_REUSED_VERIFIED");
                        return new PublishVerification(uri.toString(), FOLDER, rowName != null ? rowName : name,
                            expectedSize, sha, true, true, true);
                    }
                    // Only clean up interrupted pending rows belonging to this exact output filename.
                    if (pending != 0 && name.equals(rowName)) {
                        stalePendingToClean.add(uri);
                    }
                } catch (IOException | SecurityException ignored) {
                    if (pending != 0 && name.equals(rowName)) {
                        stalePendingToClean.add(uri);
                    }
                }
            }
        }
        for (Uri stale : stalePendingToClean) {
            try { resolver.delete(stale, null, null); } catch (RuntimeException ignored) {}
        }

        LocalFinalVideoService.check(cancel);
        if (progress != null) progress.report("GALLERY_PUBLISHING_TO_MOVIES_JARVIS");
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(collection, v);
        if (uri == null) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": MediaStore insert failed");
        }
        boolean success = false;
        try {
            try (InputStream in = new FileInputStream(source); OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) {
                    throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Gallery output stream unavailable");
                }
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) != -1) {
                    LocalFinalVideoService.check(cancel);
                    out.write(b, 0, n);
                }
                out.flush();
            }
            if (progress != null) progress.report("GALLERY_VERIFYING_SHA256_AND_VISIBILITY");
            String publishedSha = hash(uri, cancel);
            if (!sha.equalsIgnoreCase(publishedSha)) {
                throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Published SHA-256 mismatch");
            }
            LocalFinalVideoService.check(cancel);
            visibleAndVerify(uri, expectedSize, cancel);
            if (!isPlaybackAccessible(uri)) {
                throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Published video not playback-accessible");
            }
            success = true;
            if (progress != null) progress.report("GALLERY_PUBLISHED_VERIFIED");
            return new PublishVerification(uri.toString(), FOLDER, name, expectedSize, publishedSha, false, true, true);
        } finally {
            if (!success) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
            }
        }
    }

    private void visibleAndVerify(Uri u, long expectedSize, LocalFinalVideoService.Cancellation cancel) throws IOException, InterruptedException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.IS_PENDING, 0);
        if (resolver.update(u, v, null, null) <= 0) {
            throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Failed clearing IS_PENDING");
        }
        LocalFinalVideoService.check(cancel);
        try (Cursor c = resolver.query(u, new String[]{MediaStore.Video.Media.IS_PENDING, MediaStore.Video.Media.SIZE}, null, null, null)) {
            if (c == null || !c.moveToFirst()) {
                throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Published row unreadable");
            }
            if (c.getInt(0) != 0) {
                throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": IS_PENDING did not clear to 0");
            }
            long actualSize = c.getLong(1);
            if (actualSize > 0L && actualSize != expectedSize) {
                throw new IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED + ": Size mismatch (" + actualSize + " vs " + expectedSize + ")");
            }
        }
    }

    private boolean isPlaybackAccessible(Uri u) {
        try (AssetFileDescriptor afd = resolver.openAssetFileDescriptor(u, "r")) {
            return afd != null && afd.getLength() != 0L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String hash(Uri uri, LocalFinalVideoService.Cancellation cancel) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new IOException("Gallery video unreadable");
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) != -1) {
                LocalFinalVideoService.check(cancel);
                d.update(b, 0, n);
            }
        }
        StringBuilder s = new StringBuilder();
        for (byte b : d.digest()) s.append(String.format(Locale.US, "%02x", b & 255));
        return s.toString();
    }
}
