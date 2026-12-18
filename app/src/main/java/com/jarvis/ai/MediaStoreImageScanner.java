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
 * Queries Android MediaStore.Images strictly for NEW images created AFTER a pre-download baseline
 * (timestamp + pre-existing MediaStore ID snapshot) so old/stale images are never imported.
 */
public final class MediaStoreImageScanner {

    public static final class MediaBaseline {
        public final long timestampMs;
        public final long timestampSeconds;
        public final Set<Long> existingMediaIds;
        public final boolean snapshotComplete;

        public MediaBaseline(long timestampMs, Set<Long> existingMediaIds) {
            this(timestampMs, existingMediaIds, true);
        }

        public MediaBaseline(long timestampMs, Set<Long> existingMediaIds, boolean snapshotComplete) {
            this.snapshotComplete = snapshotComplete;
            this.timestampMs = Math.max(0L, timestampMs);
            this.timestampSeconds = this.timestampMs / 1000L;
            this.existingMediaIds = existingMediaIds != null
                ? Collections.unmodifiableSet(new HashSet<>(existingMediaIds))
                : Collections.emptySet();
        }

        public org.json.JSONObject toJson() {
            org.json.JSONObject json = new org.json.JSONObject();
            try {
                json.put("timestampMs", timestampMs);
                json.put("timestampSeconds", timestampSeconds);
                org.json.JSONArray ids = new org.json.JSONArray();
                for (Long id : existingMediaIds) {
                    if (id != null && id > 0L) {
                        ids.put(id.longValue());
                    }
                }
                json.put("existingMediaIds", ids);
            } catch (org.json.JSONException ignored) {
            }
            return json;
        }

        public static MediaBaseline fromJson(org.json.JSONObject json) {
            if (json == null) {
                return null;
            }
            long tsMs = json.optLong("timestampMs", 0L);
            if (tsMs <= 0L) {
                long tsSec = json.optLong("timestampSeconds", 0L);
                if (tsSec <= 0L) {
                    return null;
                }
                tsMs = tsSec * 1000L;
            }
            Set<Long> ids = new HashSet<>();
            org.json.JSONArray arr = json.optJSONArray("existingMediaIds");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    long val = arr.optLong(i, -1L);
                    if (val > 0L) {
                        ids.add(val);
                    }
                }
            }
            return new MediaBaseline(tsMs, ids);
        }
    }

    public static final class DiscoveredImage {
        public final long mediaStoreId;
        public final Uri uri;
        public final String displayName;
        public final String mimeType;
        public final long sizeBytes;
        public final long dateAddedSec;
        public final long dateModifiedSec;
        public final long dateTakenMs;
        public final boolean isPending;
        public final ImageArtifactImporter.StreamSupplier streamSupplier;

        public DiscoveredImage(
            long mediaStoreId,
            Uri uri,
            String displayName,
            String mimeType,
            long sizeBytes,
            long dateAddedSec,
            long dateModifiedSec,
            long dateTakenMs,
            boolean isPending
        ) {
            this(
                mediaStoreId,
                uri,
                displayName,
                mimeType,
                sizeBytes,
                dateAddedSec,
                dateModifiedSec,
                dateTakenMs,
                isPending,
                null
            );
        }

        public DiscoveredImage(
            long mediaStoreId,
            Uri uri,
            String displayName,
            String mimeType,
            long sizeBytes,
            long dateAddedSec,
            long dateModifiedSec,
            long dateTakenMs,
            boolean isPending,
            ImageArtifactImporter.StreamSupplier streamSupplier
        ) {
            this.mediaStoreId = mediaStoreId;
            this.uri = uri;
            this.displayName = displayName != null ? displayName : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.sizeBytes = sizeBytes;
            this.dateAddedSec = dateAddedSec;
            this.dateModifiedSec = dateModifiedSec;
            this.dateTakenMs = dateTakenMs;
            this.isPending = isPending;
            this.streamSupplier = streamSupplier;
        }
    }

    public interface MediaScanner {
        MediaBaseline captureBaseline();

        List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs);
    }

    private MediaStoreImageScanner() {
    }

    /**
     * Pure filtering rule used by Android scanner and JVM unit tests.
     * Excludes pending writes, empty files, pre-existing IDs, and any image recorded before baseline.
     */
    public static List<DiscoveredImage> filterNewMediaEntries(
        List<DiscoveredImage> candidates,
        MediaBaseline baseline
    ) {
        if (candidates == null || candidates.isEmpty() || baseline == null) {
            return Collections.emptyList();
        }
        List<DiscoveredImage> filtered = new ArrayList<>();
        Set<Long> seenIds = new HashSet<>();
        for (DiscoveredImage row : candidates) {
            if (row == null) {
                continue;
            }
            if (row.isPending || row.sizeBytes <= 0L) {
                continue;
            }
            if (row.mediaStoreId > 0L && baseline.existingMediaIds.contains(row.mediaStoreId)) {
                continue;
            }
            // A complete pre-click ID snapshot distinguishes a new ID saved
            // in the same second even when the embedded capture date is old.
            if (row.dateAddedSec < baseline.timestampSeconds
                || (row.dateAddedSec == baseline.timestampSeconds
                    && (!baseline.snapshotComplete || row.mediaStoreId <= 0L))) {
                continue;
            }
            // Do not attribute unrelated images saved long after this download.
            if (row.dateAddedSec > baseline.timestampSeconds + 120L) {
                continue;
            }
            String name = row.displayName.toLowerCase(java.util.Locale.ROOT);
            if (name.startsWith("screenshot") || name.startsWith("screen_record")) {
                continue;
            }
            // DATE_TAKEN is embedded capture metadata, not the time the file
            // was downloaded. Some generated images carry an older/zero capture
            // timestamp; DATE_ADDED plus the pre-download ID snapshot is authoritative.
            if (row.mediaStoreId > 0L && !seenIds.add(row.mediaStoreId)) {
                continue;
            }
            filtered.add(row);
        }
        return filtered;
    }

    public static MediaScanner createAndroidScanner(Context context, long pollIntervalMs) {
        return new AndroidMediaScanner(context.getApplicationContext(), pollIntervalMs);
    }

    private static final class AndroidMediaScanner implements MediaScanner {
        private final Context appContext;
        private final long pollIntervalMs;

        AndroidMediaScanner(Context appContext, long pollIntervalMs) {
            this.appContext = appContext;
            this.pollIntervalMs = Math.max(150L, pollIntervalMs);
        }

        @Override
        public MediaBaseline captureBaseline() {
            long nowMs = System.currentTimeMillis();
            Set<Long> existingIds = new HashSet<>();
            boolean complete = queryExistingImageIds(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, existingIds);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                complete = queryExistingImageIds(MediaStore.Files.getContentUri("external"), imageFileSelection(), existingIds) && complete;
            }
            return new MediaBaseline(nowMs, existingIds, complete);
        }

        @Override
        public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
            if (baseline == null) {
                return Collections.emptyList();
            }
            long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
            List<DiscoveredImage> found = Collections.emptyList();
            while (!Thread.currentThread().isInterrupted()) {
                found = filterNewMediaEntries(queryImagesSince(baseline.timestampSeconds), baseline);
                if (!found.isEmpty()) {
                    // Brief settle pass in case a second image finishes flushing right behind the first
                    sleepQuietly(300L);
                    List<DiscoveredImage> settled =
                        filterNewMediaEntries(queryImagesSince(baseline.timestampSeconds), baseline);
                    return settled.isEmpty() ? found : settled;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return Collections.emptyList();
                }
                sleepQuietly(pollIntervalMs);
            }
            return Collections.emptyList();
        }

        private static String imageFileSelection() {
            return "(" + MediaStore.Files.FileColumns.MEDIA_TYPE + " = " + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                + " OR " + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'image/%')";
        }

        private boolean queryExistingImageIds(Uri collection, String selection, Set<Long> ids) {
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver == null) {
                return false;
            }
            String[] projection = new String[]{MediaStore.Images.Media._ID};
            try (Cursor cursor = resolver.query(
                collection,
                projection,
                selection,
                null,
                null
            )) {
                if (cursor != null) {
                    int idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID);
                    if (idCol < 0) return false;
                    while (cursor.moveToNext()) {
                        long id = cursor.getLong(idCol);
                        if (id > 0L) {
                            ids.add(id);
                        }
                    }
                    return true;
                }
            } catch (RuntimeException ignored) {
            }
            return false;
        }

        private List<DiscoveredImage> queryImagesSince(long timestampSeconds) {
            List<DiscoveredImage> rows = queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, timestampSeconds, false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                rows.addAll(queryCollection(MediaStore.Files.getContentUri("external"), timestampSeconds, true));
            }
            return rows;
        }

        private List<DiscoveredImage> queryCollection(Uri collection, long timestampSeconds, boolean files) {
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver == null) {
                return new ArrayList<>();
            }
            List<String> cols = new ArrayList<>();
            cols.add(MediaStore.Images.Media._ID);
            cols.add(MediaStore.Images.Media.DISPLAY_NAME);
            cols.add(MediaStore.Images.Media.MIME_TYPE);
            cols.add(MediaStore.Images.Media.SIZE);
            cols.add(MediaStore.Images.Media.DATE_ADDED);
            cols.add(MediaStore.Images.Media.DATE_MODIFIED);
            if (!files) cols.add(MediaStore.Images.Media.DATE_TAKEN);
            boolean hasPendingCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            if (hasPendingCol) {
                cols.add(MediaStore.MediaColumns.RELATIVE_PATH);
                cols.add(MediaStore.MediaColumns.IS_PENDING);
            }

            String selection = MediaStore.MediaColumns.DATE_ADDED + " >= ?";
            if (files) selection += " AND " + imageFileSelection();
            String[] args = new String[]{String.valueOf(timestampSeconds)};
            if (hasPendingCol) {
                selection = selection + " AND " + MediaStore.MediaColumns.IS_PENDING + " = 0";
            }
            String sortOrder = MediaStore.MediaColumns.DATE_ADDED + " ASC, "
                + MediaStore.Images.Media._ID + " ASC";

            List<DiscoveredImage> rows = new ArrayList<>();
            try (Cursor cursor = resolver.query(
                collection,
                cols.toArray(new String[0]),
                selection,
                args,
                sortOrder
            )) {
                if (cursor == null) {
                    return rows;
                }
                int idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID);
                int nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
                int mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE);
                int sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE);
                int addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED);
                int modifiedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED);
                int takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN);
                int pendingCol = hasPendingCol
                    ? cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                    : -1;

                int pathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
                while (cursor.moveToNext()) {
                    String path = pathCol >= 0 ? cursor.getString(pathCol) : null;
                    if (path != null && path.toLowerCase(java.util.Locale.ROOT).contains("screenshots")) continue;
                    long id = idCol >= 0 ? cursor.getLong(idCol) : -1L;
                    if (id <= 0L) {
                        continue;
                    }
                    Uri itemUri = ContentUris.withAppendedId(
                        collection,
                        id
                    );
                    String name = nameCol >= 0 ? cursor.getString(nameCol) : "";
                    String mime = mimeCol >= 0 ? cursor.getString(mimeCol) : "";
                    long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0L;
                    long added = addedCol >= 0 ? cursor.getLong(addedCol) : 0L;
                    long modified = modifiedCol >= 0 ? cursor.getLong(modifiedCol) : 0L;
                    long taken = takenCol >= 0 ? cursor.getLong(takenCol) : 0L;
                    boolean pending = pendingCol >= 0 && cursor.getInt(pendingCol) != 0;
                    rows.add(new DiscoveredImage(
                        id,
                        itemUri,
                        name,
                        mime,
                        size,
                        added,
                        modified,
                        taken,
                        pending
                    ));
                }
            } catch (RuntimeException ignored) {
            }
            return rows;
        }

        private static void sleepQuietly(long ms) {
            if (ms <= 0L) {
                return;
            }
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
