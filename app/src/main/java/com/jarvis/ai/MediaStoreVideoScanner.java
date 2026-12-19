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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds only newly downloaded video media after a captured baseline across Android MediaStore
 * Video, Downloads, and Files collections (Android 14–16 compatible).
 * The caller must capture the baseline immediately before triggering Flow Download.
 */
public final class MediaStoreVideoScanner {

    public static final class Baseline {
        public final long timestampMs;
        public final long timestampSeconds;
        public final Set<Long> existingIds;
        public final boolean snapshotComplete;

        public Baseline(long timestampMs, Set<Long> existingIds) {
            this(timestampMs, existingIds, true);
        }

        public Baseline(long timestampMs, Set<Long> existingIds, boolean snapshotComplete) {
            this.timestampMs = Math.max(0L, timestampMs);
            this.timestampSeconds = this.timestampMs / 1000L;
            this.existingIds = existingIds == null
                ? Collections.<Long>emptySet()
                : Collections.unmodifiableSet(new HashSet<>(existingIds));
            this.snapshotComplete = snapshotComplete;
        }
    }

    public static final class Video {
        public final long id;
        public final Uri uri;
        public final String displayName;
        public final String mimeType;
        public final long sizeBytes;
        public final long dateAddedSeconds;
        public final long dateModifiedSeconds;
        public final boolean isPending;

        public Video(long id, Uri uri, String displayName, String mimeType,
                long sizeBytes, long dateAddedSeconds) {
            this(id, uri, displayName, mimeType, sizeBytes, dateAddedSeconds, dateAddedSeconds, false);
        }

        public Video(long id, Uri uri, String displayName, String mimeType,
                long sizeBytes, long dateAddedSeconds, long dateModifiedSeconds, boolean isPending) {
            this.id = id;
            this.uri = uri;
            this.displayName = displayName == null ? "" : displayName;
            this.mimeType = mimeType == null ? "" : mimeType;
            this.sizeBytes = sizeBytes;
            this.dateAddedSeconds = dateAddedSeconds;
            this.dateModifiedSeconds = dateModifiedSeconds;
            this.isPending = isPending;
        }
    }

    public static final class MediaScanSummary {
        public final String collectionsQueried;
        public final int rawCandidates;
        public final int acceptedCount;
        public final int rejectedPreBaseline;
        public final int rejectedExistingId;
        public final int rejectedPending;
        public final int rejectedEmptySize;
        public final int rejectedOther;

        public MediaScanSummary(
            String collectionsQueried,
            int rawCandidates,
            int acceptedCount,
            int rejectedPreBaseline,
            int rejectedExistingId,
            int rejectedPending,
            int rejectedEmptySize,
            int rejectedOther
        ) {
            this.collectionsQueried = collectionsQueried != null ? collectionsQueried : "";
            this.rawCandidates = rawCandidates;
            this.acceptedCount = acceptedCount;
            this.rejectedPreBaseline = rejectedPreBaseline;
            this.rejectedExistingId = rejectedExistingId;
            this.rejectedPending = rejectedPending;
            this.rejectedEmptySize = rejectedEmptySize;
            this.rejectedOther = rejectedOther;
        }

        public String toSummaryString() {
            return "collections=[" + collectionsQueried + "], raw=" + rawCandidates
                + ", accepted=" + acceptedCount
                + ", rejectedPreBaseline=" + rejectedPreBaseline
                + ", rejectedExistingId=" + rejectedExistingId
                + ", rejectedPending=" + rejectedPending
                + ", rejectedEmpty=" + rejectedEmptySize
                + ", rejectedOther=" + rejectedOther;
        }
    }

    public static final class FilterOutcome {
        public final List<Video> accepted;
        public final MediaScanSummary summary;

        FilterOutcome(List<Video> accepted, MediaScanSummary summary) {
            this.accepted = accepted;
            this.summary = summary;
        }
    }

    private final Context context;
    private final long pollIntervalMs;
    private volatile MediaScanSummary lastScanSummary;

    public MediaStoreVideoScanner(Context context, long pollIntervalMs) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        this.context = context.getApplicationContext();
        this.pollIntervalMs = Math.max(200L, pollIntervalMs);
    }

    public MediaScanSummary getLastScanSummary() {
        return lastScanSummary;
    }

    public static long normalizeEpochSeconds(long rawTimestamp) {
        if (rawTimestamp <= 0L) {
            return 0L;
        }
        if (rawTimestamp >= 1_000_000_000_000L) {
            return rawTimestamp / 1000L;
        }
        return rawTimestamp;
    }

    /** Pure deterministic filter reusable on both Android and JVM tests. */
    public static FilterOutcome filterNewVideoEntriesWithSummary(
        List<Video> candidates,
        Baseline baseline,
        String collectionsLabel
    ) {
        if (candidates == null || candidates.isEmpty() || baseline == null) {
            return new FilterOutcome(
                Collections.<Video>emptyList(),
                new MediaScanSummary(collectionsLabel, 0, 0, 0, 0, 0, 0, 0)
            );
        }
        List<Video> filtered = new ArrayList<>();
        Set<Long> seenIds = new HashSet<>();
        int rejectedPending = 0;
        int rejectedEmpty = 0;
        int rejectedExistingId = 0;
        int rejectedPreBaseline = 0;
        int rejectedOther = 0;

        for (Video row : candidates) {
            if (row == null) continue;
            if (row.isPending) {
                rejectedPending++;
                continue;
            }
            if (row.sizeBytes <= 0L) {
                rejectedEmpty++;
                continue;
            }
            if (row.id > 0L && baseline.existingIds.contains(row.id)) {
                rejectedExistingId++;
                continue;
            }
            if (!isAcceptableVideoEntry(row)) {
                rejectedOther++;
                continue;
            }
            long addedSec = normalizeEpochSeconds(row.dateAddedSeconds);
            long modifiedSec = normalizeEpochSeconds(row.dateModifiedSeconds);
            long effectiveSec = addedSec > 0L ? addedSec : modifiedSec;
            if (addedSec > 0L && addedSec < baseline.timestampSeconds && modifiedSec > addedSec) {
                effectiveSec = modifiedSec;
            }
            if (effectiveSec < baseline.timestampSeconds
                || (effectiveSec == baseline.timestampSeconds
                    && (!baseline.snapshotComplete || row.id <= 0L))) {
                rejectedPreBaseline++;
                continue;
            }
            if (row.id > 0L && !seenIds.add(row.id)) {
                continue;
            }
            filtered.add(row);
        }

        MediaScanSummary summary = new MediaScanSummary(
            collectionsLabel,
            candidates.size(),
            filtered.size(),
            rejectedPreBaseline,
            rejectedExistingId,
            rejectedPending,
            rejectedEmpty,
            rejectedOther
        );
        return new FilterOutcome(filtered, summary);
    }

    private static boolean isAcceptableVideoEntry(Video row) {
        String name = row.displayName.toLowerCase(Locale.ROOT).trim();
        if (name.startsWith("screenshot") || name.startsWith("screen_record")) {
            return false;
        }
        String mime = row.mimeType.toLowerCase(Locale.ROOT).trim();
        if (!mime.isEmpty()) {
            return mime.startsWith("video/");
        }
        if (name.isEmpty()) {
            return true;
        }
        return name.endsWith(".mp4") || name.endsWith(".mov")
            || name.endsWith(".webm") || name.endsWith(".m4v")
            || name.endsWith(".mkv") || !name.contains(".");
    }

    public Baseline captureBaseline() {
        long nowMs = System.currentTimeMillis();
        Set<Long> ids = new HashSet<>();
        boolean complete = queryExistingIds(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, ids);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            complete = queryExistingIds(MediaStore.Downloads.EXTERNAL_CONTENT_URI, videoFileSelection(), ids) && complete;
            complete = queryExistingIds(MediaStore.Files.getContentUri("external"), videoFileSelection(), ids) && complete;
        }
        return new Baseline(nowMs, ids, complete);
    }

    public List<Video> findNewVideosSince(Baseline baseline, long timeoutMs) {
        if (baseline == null) {
            lastScanSummary = new MediaScanSummary("", 0, 0, 0, 0, 0, 0, 0);
            return Collections.emptyList();
        }
        String collectionsLabel = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            ? "Video,Downloads,Files"
            : "Video";
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        Map<Long, Long> lastSizes = new HashMap<>();
        Map<Long, Integer> stableReads = new HashMap<>();
        while (!Thread.currentThread().isInterrupted()) {
            FilterOutcome outcome = filterNewVideoEntriesWithSummary(
                queryNewVideos(baseline), baseline, collectionsLabel
            );
            lastScanSummary = outcome.summary;
            List<Video> stable = new ArrayList<>();
            for (Video video : outcome.accepted) {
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
            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Collections.emptyList();
            }
        }
        return Collections.emptyList();
    }

    private boolean queryExistingIds(Uri collection, String selection, Set<Long> ids) {
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) return false;
        try (Cursor c = resolver.query(collection,
                new String[]{MediaStore.Video.Media._ID}, selection, null, null)) {
            if (c != null) {
                int idCol = c.getColumnIndex(MediaStore.Video.Media._ID);
                if (idCol < 0) return false;
                while (c.moveToNext()) {
                    long id = c.getLong(idCol);
                    if (id > 0L) ids.add(id);
                }
                return true;
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private static String videoFileSelection() {
        return "(" + MediaStore.Files.FileColumns.MEDIA_TYPE + " = " + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
            + " OR " + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'video/%')";
    }

    private List<Video> queryNewVideos(Baseline baseline) {
        long queryStartSec = Math.max(0L, baseline.timestampSeconds);
        List<Video> rows = new ArrayList<>();
        rows.addAll(queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, queryStartSec, false));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            rows.addAll(queryCollection(MediaStore.Downloads.EXTERNAL_CONTENT_URI, queryStartSec, true));
            rows.addAll(queryCollection(MediaStore.Files.getContentUri("external"), queryStartSec, true));
        }
        return rows;
    }

    private List<Video> queryCollection(Uri collection, long queryStartSec, boolean filterVideoMime) {
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) return Collections.emptyList();
        List<String> columns = new ArrayList<>();
        columns.add(MediaStore.Video.Media._ID);
        columns.add(MediaStore.Video.Media.DISPLAY_NAME);
        columns.add(MediaStore.Video.Media.MIME_TYPE);
        columns.add(MediaStore.Video.Media.SIZE);
        columns.add(MediaStore.Video.Media.DATE_ADDED);
        columns.add(MediaStore.Video.Media.DATE_MODIFIED);
        boolean hasQCols = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        if (hasQCols) {
            columns.add(MediaStore.MediaColumns.RELATIVE_PATH);
            columns.add(MediaStore.MediaColumns.IS_PENDING);
        }
        String selection = "(" + MediaStore.MediaColumns.DATE_ADDED + " >= ? OR "
            + MediaStore.MediaColumns.DATE_MODIFIED + " >= ?)";
        if (filterVideoMime) {
            selection += " AND " + videoFileSelection();
        }
        if (hasQCols) {
            selection += " AND " + MediaStore.MediaColumns.IS_PENDING + " = 0";
        }
        String secArg = String.valueOf(queryStartSec);
        String[] args = new String[]{secArg, secArg};
        List<Video> result = new ArrayList<>();
        try (Cursor c = resolver.query(
                collection,
                columns.toArray(new String[0]),
                selection,
                args,
                MediaStore.MediaColumns.DATE_ADDED + " ASC, " + MediaStore.Video.Media._ID + " ASC")) {
            if (c == null) return result;
            int idCol = c.getColumnIndex(MediaStore.Video.Media._ID);
            int nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
            int mimeCol = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE);
            int sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE);
            int addedCol = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED);
            int modifiedCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED);
            int pathCol = hasQCols ? c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) : -1;
            int pendingCol = hasQCols ? c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING) : -1;
            while (c.moveToNext()) {
                String path = pathCol >= 0 ? c.getString(pathCol) : null;
                if (path != null && path.toLowerCase(Locale.ROOT).contains("screen")) {
                    String lowerPath = path.toLowerCase(Locale.ROOT);
                    if (lowerPath.contains("screenshots") || lowerPath.contains("screenrecordings")) {
                        continue;
                    }
                }
                long id = idCol >= 0 ? c.getLong(idCol) : -1L;
                if (id <= 0L) continue;
                long added = addedCol >= 0 ? c.getLong(addedCol) : 0L;
                long modified = modifiedCol >= 0 ? c.getLong(modifiedCol) : 0L;
                long size = sizeCol >= 0 ? c.getLong(sizeCol) : 0L;
                boolean pending = pendingCol >= 0 && c.getInt(pendingCol) != 0;
                String mime = mimeCol >= 0 ? c.getString(mimeCol) : "";
                Uri uri = ContentUris.withAppendedId(collection, id);
                result.add(new Video(
                    id,
                    uri,
                    nameCol >= 0 ? c.getString(nameCol) : "",
                    mime,
                    size,
                    added,
                    modified,
                    pending
                ));
            }
        } catch (RuntimeException ignored) {
        }
        return result;
    }
}
