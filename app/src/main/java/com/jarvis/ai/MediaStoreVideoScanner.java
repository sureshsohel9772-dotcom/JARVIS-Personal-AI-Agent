package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds only newly downloaded video media after a captured baseline.
 * The caller must capture the baseline immediately before triggering Flow Download.
 */
public final class MediaStoreVideoScanner {
    public static final class Baseline {
        public final long timestampMs;
        public final long timestampSeconds;
        public final Set<Long> existingIds;

        public Baseline(long timestampMs, Set<Long> existingIds) {
            this.timestampMs = Math.max(0L, timestampMs);
            this.timestampSeconds = this.timestampMs / 1000L;
            this.existingIds = existingIds == null
                ? Collections.<Long>emptySet()
                : Collections.unmodifiableSet(new HashSet<>(existingIds));
        }
    }

    public static final class Video {
        public final long id;
        public final Uri uri;
        public final String displayName;
        public final String mimeType;
        public final long sizeBytes;
        public final long dateAddedSeconds;

        Video(long id, Uri uri, String displayName, String mimeType,
                long sizeBytes, long dateAddedSeconds) {
            this.id = id;
            this.uri = uri;
            this.displayName = displayName == null ? "" : displayName;
            this.mimeType = mimeType == null ? "" : mimeType;
            this.sizeBytes = sizeBytes;
            this.dateAddedSeconds = dateAddedSeconds;
        }
    }

    private final Context context;
    private final long pollIntervalMs;

    public MediaStoreVideoScanner(Context context, long pollIntervalMs) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        this.context = context.getApplicationContext();
        this.pollIntervalMs = Math.max(200L, pollIntervalMs);
    }

    public Baseline captureBaseline() {
        Set<Long> ids = new HashSet<>();
        ContentResolver resolver = context.getContentResolver();
        if (resolver != null) {
            try (Cursor c = resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Video.Media._ID}, null, null, null)) {
                if (c != null) {
                    int idCol = c.getColumnIndex(MediaStore.Video.Media._ID);
                    while (c.moveToNext()) if (idCol >= 0) ids.add(c.getLong(idCol));
                }
            } catch (RuntimeException ignored) { }
        }
        return new Baseline(System.currentTimeMillis(), ids);
    }

    public List<Video> findNewVideosSince(Baseline baseline, long timeoutMs) {
        if (baseline == null) return Collections.emptyList();
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        java.util.Map<Long, Long> lastSizes = new java.util.HashMap<>();
        java.util.Map<Long, Integer> stableReads = new java.util.HashMap<>();
        while (!Thread.currentThread().isInterrupted()) {
            List<Video> found = queryNewVideos(baseline);
            List<Video> stable = new ArrayList<>();
            for (Video video : found) {
                Long previousSize = lastSizes.put(video.id, video.sizeBytes);
                Integer previousCount = stableReads.get(video.id);
                int count = previousSize != null && previousSize.longValue() == video.sizeBytes
                    ? (previousCount == null ? 2 : previousCount + 1) : 1;
                stableReads.put(video.id, count);
                // Require the same non-zero file size across three reads before copying.
                // This avoids importing a partially-written Flow download.
                if (count >= 3) stable.add(video);
            }
            if (!stable.isEmpty()) return stable;
            if (System.currentTimeMillis() >= deadline) return Collections.emptyList();
            try { Thread.sleep(pollIntervalMs); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Collections.emptyList();
            }
        }
        return Collections.emptyList();
    }

    private List<Video> queryNewVideos(Baseline baseline) {
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) return Collections.emptyList();
        List<String> columns = new ArrayList<>();
        columns.add(MediaStore.Video.Media._ID);
        columns.add(MediaStore.Video.Media.DISPLAY_NAME);
        columns.add(MediaStore.Video.Media.MIME_TYPE);
        columns.add(MediaStore.Video.Media.SIZE);
        columns.add(MediaStore.Video.Media.DATE_ADDED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            columns.add(MediaStore.MediaColumns.IS_PENDING);
        }
        String selection = MediaStore.MediaColumns.DATE_ADDED + " >= ?";
        List<Video> result = new ArrayList<>();
        try (Cursor c = resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                columns.toArray(new String[0]), selection,
                new String[]{String.valueOf(Math.max(0L, baseline.timestampSeconds - 1L))},
                MediaStore.Video.Media.DATE_ADDED + " ASC, " + MediaStore.Video.Media._ID + " ASC")) {
            if (c == null) return result;
            int idCol = c.getColumnIndex(MediaStore.Video.Media._ID);
            int nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
            int mimeCol = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE);
            int sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE);
            int addedCol = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED);
            int pendingCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING) : -1;
            Set<Long> seen = new HashSet<>();
            while (c.moveToNext()) {
                long id = idCol >= 0 ? c.getLong(idCol) : -1L;
                long added = addedCol >= 0 ? c.getLong(addedCol) : 0L;
                long size = sizeCol >= 0 ? c.getLong(sizeCol) : 0L;
                boolean pending = pendingCol >= 0 && c.getInt(pendingCol) != 0;
                if (id <= 0L || baseline.existingIds.contains(id) || !seen.add(id)
                        || added < Math.max(0L, baseline.timestampSeconds - 1L) || size <= 0L || pending) continue;
                String mime = mimeCol >= 0 ? c.getString(mimeCol) : "";
                if (mime != null && !mime.isEmpty() && !mime.toLowerCase().startsWith("video/")) continue;
                Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                result.add(new Video(id, uri, nameCol >= 0 ? c.getString(nameCol) : "",
                        mime, size, added));
            }
        } catch (RuntimeException ignored) { }
        return result;
    }
}
