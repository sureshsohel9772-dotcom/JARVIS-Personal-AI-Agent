package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Queries accessible Android MediaStore volumes/collections (Images, Downloads, Files) for NEW
 * or genuinely UPDATED images since a persisted pre-download baseline (normalized timestamps,
 * per-volume generation numbers, pre-existing ID snapshot, and row signatures) with
 * ContentObserver-driven wakeups for delayed Android 16 MediaStore indexing.
 */
public final class MediaStoreImageScanner {

    private static final int MAX_CANDIDATE_DIAGNOSTICS = 12;
    private static final long SECOND_TO_MS_THRESHOLD = 1_000_000_000_000L;
    private static final long MS_TO_US_THRESHOLD = 1_000_000_000_000_000L;
    private static final long US_TO_NS_THRESHOLD = 1_000_000_000_000_000_000L;

    /** Snapshot of an existing MediaStore row used to detect in-place overwrites after baseline. */
    public static final class RowSignature {
        public final long dateModifiedSec;
        public final long sizeBytes;
        public final long generationModified;

        public RowSignature(long dateModifiedSec, long sizeBytes, long generationModified) {
            this.dateModifiedSec = normalizeEpochSeconds(dateModifiedSec);
            this.sizeBytes = Math.max(0L, sizeBytes);
            this.generationModified = Math.max(0L, generationModified);
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("dateModifiedSec", dateModifiedSec);
                obj.put("sizeBytes", sizeBytes);
                obj.put("generationModified", generationModified);
            } catch (JSONException ignored) {
            }
            return obj;
        }

        public static RowSignature fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new RowSignature(
                obj.optLong("dateModifiedSec", 0L),
                obj.optLong("sizeBytes", 0L),
                obj.optLong("generationModified", 0L)
            );
        }
    }

    public static final class MediaBaseline {
        public final long timestampMs;
        public final long timestampSeconds;
        public final Set<Long> existingMediaIds;
        public final boolean snapshotComplete;
        public final long generation;
        public final Set<String> volumeNames;
        public final Map<String, Long> volumeGenerations;
        public final Map<Long, RowSignature> existingRowSignatures;

        public MediaBaseline(long timestampMs, Set<Long> existingMediaIds) {
            this(timestampMs, existingMediaIds, true, 0L, null, null, null);
        }

        public MediaBaseline(long timestampMs, Set<Long> existingMediaIds, boolean snapshotComplete) {
            this(timestampMs, existingMediaIds, snapshotComplete, 0L, null, null, null);
        }

        public MediaBaseline(
            long timestampMs,
            Set<Long> existingMediaIds,
            boolean snapshotComplete,
            long generation,
            Set<String> volumeNames,
            Map<String, Long> volumeGenerations,
            Map<Long, RowSignature> existingRowSignatures
        ) {
            this.snapshotComplete = snapshotComplete;
            this.timestampMs = Math.max(0L, timestampMs);
            this.timestampSeconds = this.timestampMs / 1000L;
            this.existingMediaIds = existingMediaIds != null
                ? Collections.unmodifiableSet(new HashSet<>(existingMediaIds))
                : Collections.emptySet();
            this.generation = Math.max(0L, generation);
            if (volumeNames != null && !volumeNames.isEmpty()) {
                this.volumeNames = Collections.unmodifiableSet(new LinkedHashSet<>(volumeNames));
            } else {
                this.volumeNames = Collections.singleton("external");
            }
            Map<String, Long> vGen = new HashMap<>();
            if (volumeGenerations != null) {
                for (Map.Entry<String, Long> e : volumeGenerations.entrySet()) {
                    if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null && e.getValue() > 0L) {
                        vGen.put(e.getKey(), e.getValue());
                    }
                }
            }
            this.volumeGenerations = Collections.unmodifiableMap(vGen);
            Map<Long, RowSignature> sigs = new HashMap<>();
            if (existingRowSignatures != null) {
                for (Map.Entry<Long, RowSignature> e : existingRowSignatures.entrySet()) {
                    if (e.getKey() != null && e.getKey() > 0L && e.getValue() != null) {
                        sigs.put(e.getKey(), e.getValue());
                    }
                }
            }
            this.existingRowSignatures = Collections.unmodifiableMap(sigs);
        }

        public long generationForVolume(String volumeName) {
            if (volumeName != null && !volumeName.isEmpty()) {
                Long perVol = volumeGenerations.get(volumeName);
                if (perVol != null && perVol > 0L) {
                    return perVol;
                }
            }
            return generation;
        }

        public String toDiagnosticString() {
            return "ts=" + timestampMs + "ms(" + timestampSeconds + "s)"
                + ", gen=" + generation
                + ", vols=" + volumeNames
                + ", complete=" + snapshotComplete
                + ", existingIds=" + existingMediaIds.size()
                + ", rowSigs=" + existingRowSignatures.size();
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("timestampMs", timestampMs);
                json.put("timestampSeconds", timestampSeconds);
                json.put("snapshotComplete", snapshotComplete);
                json.put("generation", generation);
                JSONArray ids = new JSONArray();
                for (Long id : existingMediaIds) {
                    if (id != null && id > 0L) {
                        ids.put(id.longValue());
                    }
                }
                json.put("existingMediaIds", ids);
                JSONArray vols = new JSONArray();
                for (String v : volumeNames) {
                    if (v != null && !v.isEmpty()) {
                        vols.put(v);
                    }
                }
                json.put("volumeNames", vols);
                JSONObject vGenObj = new JSONObject();
                for (Map.Entry<String, Long> e : volumeGenerations.entrySet()) {
                    vGenObj.put(e.getKey(), e.getValue().longValue());
                }
                json.put("volumeGenerations", vGenObj);
                // Cap serialized row signatures so checkpoint JSON stays compact on huge galleries.
                JSONObject sigObj = new JSONObject();
                int count = 0;
                for (Map.Entry<Long, RowSignature> e : existingRowSignatures.entrySet()) {
                    if (count >= 2500) break;
                    sigObj.put(String.valueOf(e.getKey()), e.getValue().toJson());
                    count++;
                }
                json.put("existingRowSignatures", sigObj);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static MediaBaseline fromJson(JSONObject json) {
            if (json == null) {
                return null;
            }
            long tsMs = json.optLong("timestampMs", 0L);
            if (tsMs <= 0L) {
                long tsSec = json.optLong("timestampSeconds", 0L);
                if (tsSec <= 0L) {
                    return null;
                }
                tsMs = normalizeEpochSeconds(tsSec) * 1000L;
            } else if (tsMs < SECOND_TO_MS_THRESHOLD) {
                tsMs = tsMs * 1000L;
            }
            boolean snapshotComplete = json.optBoolean("snapshotComplete", true);
            long generation = json.optLong("generation", 0L);
            Set<Long> ids = new HashSet<>();
            JSONArray arr = json.optJSONArray("existingMediaIds");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    long val = arr.optLong(i, -1L);
                    if (val > 0L) {
                        ids.add(val);
                    }
                }
            }
            Set<String> vols = new LinkedHashSet<>();
            JSONArray volArr = json.optJSONArray("volumeNames");
            if (volArr != null) {
                for (int i = 0; i < volArr.length(); i++) {
                    String v = volArr.optString(i, "").trim();
                    if (!v.isEmpty()) {
                        vols.add(v);
                    }
                }
            }
            Map<String, Long> vGens = new HashMap<>();
            JSONObject vGenObj = json.optJSONObject("volumeGenerations");
            if (vGenObj != null) {
                java.util.Iterator<String> it = vGenObj.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    long val = vGenObj.optLong(key, 0L);
                    if (val > 0L) {
                        vGens.put(key, val);
                    }
                }
            }
            Map<Long, RowSignature> sigs = new HashMap<>();
            JSONObject sigObj = json.optJSONObject("existingRowSignatures");
            if (sigObj != null) {
                java.util.Iterator<String> it = sigObj.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    try {
                        long id = Long.parseLong(key);
                        RowSignature sig = RowSignature.fromJson(sigObj.optJSONObject(key));
                        if (id > 0L && sig != null) {
                            sigs.put(id, sig);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return new MediaBaseline(tsMs, ids, snapshotComplete, generation, vols, vGens, sigs);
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
        public final String volumeName;
        public final long generationAdded;
        public final long generationModified;
        public final int width;
        public final int height;
        public final String relativePath;
        public final boolean updatedExistingRow;
        public final String ownerPackage;
        public final String bucketDisplayName;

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
                mediaStoreId, uri, displayName, mimeType, sizeBytes,
                dateAddedSec, dateModifiedSec, dateTakenMs, isPending,
                null, "external", 0L, 0L, 0, 0, "", false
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
            this(
                mediaStoreId, uri, displayName, mimeType, sizeBytes,
                dateAddedSec, dateModifiedSec, dateTakenMs, isPending,
                streamSupplier, "external", 0L, 0L, 0, 0, "", false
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
            ImageArtifactImporter.StreamSupplier streamSupplier,
            String volumeName,
            long generationAdded,
            long generationModified,
            int width,
            int height,
            String relativePath,
            boolean updatedExistingRow
        ) {
            this(
                mediaStoreId, uri, displayName, mimeType, sizeBytes,
                dateAddedSec, dateModifiedSec, dateTakenMs, isPending,
                streamSupplier, volumeName, generationAdded, generationModified,
                width, height, relativePath, updatedExistingRow, "", ""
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
            ImageArtifactImporter.StreamSupplier streamSupplier,
            String volumeName,
            long generationAdded,
            long generationModified,
            int width,
            int height,
            String relativePath,
            boolean updatedExistingRow,
            String ownerPackage,
            String bucketDisplayName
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
            this.volumeName = (volumeName != null && !volumeName.trim().isEmpty())
                ? volumeName.trim() : "external";
            this.generationAdded = Math.max(0L, generationAdded);
            this.generationModified = Math.max(0L, generationModified);
            this.width = Math.max(0, width);
            this.height = Math.max(0, height);
            this.relativePath = relativePath != null ? relativePath : "";
            this.updatedExistingRow = updatedExistingRow;
            this.ownerPackage = ownerPackage != null ? ownerPackage.trim() : "";
            this.bucketDisplayName = bucketDisplayName != null ? bucketDisplayName.trim() : "";
        }

        DiscoveredImage withUpdatedExistingRow(boolean updated) {
            if (this.updatedExistingRow == updated) {
                return this;
            }
            return new DiscoveredImage(
                mediaStoreId, uri, displayName, mimeType, sizeBytes,
                dateAddedSec, dateModifiedSec, dateTakenMs, isPending,
                streamSupplier, volumeName, generationAdded, generationModified,
                width, height, relativePath, updated, ownerPackage, bucketDisplayName
            );
        }

        String dedupeKey() {
            if (mediaStoreId > 0L) {
                return volumeName.toLowerCase(Locale.ROOT) + ":" + mediaStoreId;
            }
            return "";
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
        public final int rejectedScreenshotOrNonImage;
        public final int acceptedUpdatedExisting;
        public final int deduplicatedCandidates;
        public final String baselineSummary;
        public final String candidateDiagnostics;

        public MediaScanSummary(
            String collectionsQueried,
            int rawCandidates,
            int acceptedCount,
            int rejectedPreBaseline,
            int rejectedExistingId,
            int rejectedPending,
            int rejectedEmptySize,
            int rejectedScreenshotOrNonImage
        ) {
            this(
                collectionsQueried, rawCandidates, acceptedCount,
                rejectedPreBaseline, rejectedExistingId, rejectedPending,
                rejectedEmptySize, rejectedScreenshotOrNonImage,
                0, 0, "", ""
            );
        }

        public MediaScanSummary(
            String collectionsQueried,
            int rawCandidates,
            int acceptedCount,
            int rejectedPreBaseline,
            int rejectedExistingId,
            int rejectedPending,
            int rejectedEmptySize,
            int rejectedScreenshotOrNonImage,
            int acceptedUpdatedExisting,
            int deduplicatedCandidates,
            String baselineSummary,
            String candidateDiagnostics
        ) {
            this.collectionsQueried = collectionsQueried != null ? collectionsQueried : "";
            this.rawCandidates = rawCandidates;
            this.acceptedCount = acceptedCount;
            this.rejectedPreBaseline = rejectedPreBaseline;
            this.rejectedExistingId = rejectedExistingId;
            this.rejectedPending = rejectedPending;
            this.rejectedEmptySize = rejectedEmptySize;
            this.rejectedScreenshotOrNonImage = rejectedScreenshotOrNonImage;
            this.acceptedUpdatedExisting = acceptedUpdatedExisting;
            this.deduplicatedCandidates = deduplicatedCandidates;
            this.baselineSummary = baselineSummary != null ? baselineSummary : "";
            this.candidateDiagnostics = candidateDiagnostics != null ? candidateDiagnostics : "";
        }

        public boolean hasPendingWrites() {
            return rejectedPending > 0;
        }

        public String toSummaryString() {
            StringBuilder sb = new StringBuilder();
            sb.append("collections=[").append(collectionsQueried)
                .append("], raw=").append(rawCandidates)
                .append(", accepted=").append(acceptedCount)
                .append(", rejectedPreBaseline=").append(rejectedPreBaseline)
                .append(", rejectedExistingId=").append(rejectedExistingId)
                .append(", rejectedPending=").append(rejectedPending)
                .append(", rejectedEmpty=").append(rejectedEmptySize)
                .append(", rejectedOther=").append(rejectedScreenshotOrNonImage);
            if (acceptedUpdatedExisting > 0) {
                sb.append(", updatedExisting=").append(acceptedUpdatedExisting);
            }
            if (deduplicatedCandidates > 0) {
                sb.append(", deduped=").append(deduplicatedCandidates);
            }
            if (!baselineSummary.isEmpty()) {
                sb.append(", base=[").append(baselineSummary).append("]");
            }
            if (!candidateDiagnostics.isEmpty()) {
                sb.append(", candidates=[").append(candidateDiagnostics).append("]");
            }
            return sb.toString();
        }
    }

    public static final class FilterOutcome {
        public final List<DiscoveredImage> accepted;
        public final MediaScanSummary summary;

        FilterOutcome(List<DiscoveredImage> accepted, MediaScanSummary summary) {
            this.accepted = accepted;
            this.summary = summary;
        }
    }

    public interface MediaScanner {
        MediaBaseline captureBaseline();

        List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs);

        default MediaScanSummary getLastScanSummary() {
            return null;
        }
    }

    private MediaStoreImageScanner() {
    }

    /**
     * Normalizes epoch timestamps expressed in seconds, milliseconds, microseconds, or nanoseconds
     * into epoch seconds cleanly across Android/OEM MediaProvider implementations.
     */
    public static long normalizeEpochSeconds(long rawTimestamp) {
        if (rawTimestamp <= 0L) {
            return 0L;
        }
        if (rawTimestamp >= US_TO_NS_THRESHOLD) {
            return rawTimestamp / 1_000_000_000L;
        }
        if (rawTimestamp >= MS_TO_US_THRESHOLD) {
            return rawTimestamp / 1_000_000L;
        }
        if (rawTimestamp >= SECOND_TO_MS_THRESHOLD) {
            return rawTimestamp / 1_000L;
        }
        return rawTimestamp;
    }

    /**
     * Pure filtering rule used by Android scanner and JVM unit tests.
     * Supports normalized timestamps, API 30+ generation numbers, updated-in-place existing rows,
     * and cross-collection deduplication while rejecting pending writes, empty files, screenshots,
     * non-images, unchanged pre-existing IDs, and genuinely pre-baseline entries.
     */
    public static List<DiscoveredImage> filterNewMediaEntries(
        List<DiscoveredImage> candidates,
        MediaBaseline baseline
    ) {
        return filterNewMediaEntriesWithSummary(candidates, baseline, "Candidates").accepted;
    }

    public static FilterOutcome filterNewMediaEntriesWithSummary(
        List<DiscoveredImage> candidates,
        MediaBaseline baseline,
        String collectionsLabel
    ) {
        String baseDiag = baseline != null ? baseline.toDiagnosticString() : "NONE";
        if (candidates == null || candidates.isEmpty() || baseline == null) {
            return new FilterOutcome(
                Collections.emptyList(),
                new MediaScanSummary(collectionsLabel, 0, 0, 0, 0, 0, 0, 0, 0, 0, baseDiag, "")
            );
        }

        // Cross-collection deduplication: Images, Downloads, and Files often back the same
        // (volumeName, _ID) row. Merge richer metadata (MIME, dimensions, DATE_TAKEN, generation)
        // so one real download is never counted twice or falsely rejected.
        List<DiscoveredImage> uniqueCandidates = new ArrayList<>(candidates.size());
        Map<String, Integer> dedupeIndex = new LinkedHashMap<>();
        int dedupedCount = 0;
        for (DiscoveredImage row : candidates) {
            if (row == null) {
                continue;
            }
            String key = row.dedupeKey();
            if (!key.isEmpty()) {
                Integer existingIdx = dedupeIndex.get(key);
                if (existingIdx != null) {
                    dedupedCount++;
                    DiscoveredImage prev = uniqueCandidates.get(existingIdx);
                    uniqueCandidates.set(existingIdx, mergeRicherRow(prev, row));
                    continue;
                }
                dedupeIndex.put(key, uniqueCandidates.size());
            }
            uniqueCandidates.add(row);
        }

        List<DiscoveredImage> filtered = new ArrayList<>();
        List<String> diagEntries = new ArrayList<>();
        int rejectedPending = 0;
        int rejectedEmpty = 0;
        int rejectedExistingId = 0;
        int rejectedPreBaseline = 0;
        int rejectedOther = 0;
        int acceptedUpdatedExisting = 0;

        for (DiscoveredImage row : uniqueCandidates) {
            long addedSec = normalizeEpochSeconds(row.dateAddedSec);
            long modifiedSec = normalizeEpochSeconds(row.dateModifiedSec);
            long baselineGen = baseline.generationForVolume(row.volumeName);
            boolean hasGenProofNew = baselineGen > 0L && row.generationAdded > baselineGen;
            boolean hasGenProofModified = baselineGen > 0L && row.generationModified > baselineGen;

            if (row.isPending) {
                rejectedPending++;
                appendCandidateDiag(diagEntries, row, addedSec, modifiedSec, "REJECT", "IS_PENDING");
                continue;
            }
            if (row.sizeBytes <= 0L) {
                rejectedEmpty++;
                appendCandidateDiag(diagEntries, row, addedSec, modifiedSec, "REJECT", "EMPTY_SIZE");
                continue;
            }
            String entryRejectReason = rejectionReasonForEntry(row);
            if (!entryRejectReason.isEmpty()) {
                rejectedOther++;
                appendCandidateDiag(diagEntries, row, addedSec, modifiedSec, "REJECT", entryRejectReason);
                continue;
            }

            if (row.mediaStoreId > 0L && baseline.existingMediaIds.contains(row.mediaStoreId)) {
                RowSignature prevSig = baseline.existingRowSignatures.get(row.mediaStoreId);
                boolean updatedInPlace = hasGenProofModified || isSignatureUpdatedSinceBaseline(prevSig, row, modifiedSec, baseline);
                if (!updatedInPlace) {
                    rejectedExistingId++;
                    appendCandidateDiag(diagEntries, row, addedSec, modifiedSec, "REJECT", "EXISTING_ID_UNCHANGED");
                    continue;
                }
                acceptedUpdatedExisting++;
                filtered.add(row.withUpdatedExistingRow(true));
                appendCandidateDiag(
                    diagEntries, row, addedSec, modifiedSec, "ACCEPT",
                    hasGenProofModified ? "UPDATED_EXISTING_GEN_MOD" : "UPDATED_EXISTING_SIG_CHANGE"
                );
                continue;
            }

            long effectiveSec = Math.max(addedSec, modifiedSec);
            boolean hasGenProof = hasGenProofNew || hasGenProofModified;

            if (!hasGenProof) {
                // Without API 30+ generation proof, rely on normalized DATE_ADDED/DATE_MODIFIED
                // plus the pre-download ID snapshot. DATE_TAKEN is embedded EXIF/capture metadata
                // and must never cause a newly downloaded file to be rejected.
                if (effectiveSec < baseline.timestampSeconds) {
                    rejectedPreBaseline++;
                    appendCandidateDiag(
                        diagEntries, row, addedSec, modifiedSec, "REJECT",
                        "PRE_BASELINE_TS(" + effectiveSec + "<" + baseline.timestampSeconds + ")"
                    );
                    continue;
                }
                if (effectiveSec == baseline.timestampSeconds
                    && (!baseline.snapshotComplete || row.mediaStoreId <= 0L)) {
                    rejectedPreBaseline++;
                    appendCandidateDiag(
                        diagEntries, row, addedSec, modifiedSec, "REJECT",
                        !baseline.snapshotComplete ? "SAME_SEC_INCOMPLETE_SNAPSHOT" : "SAME_SEC_NO_ID"
                    );
                    continue;
                }
            }

            filtered.add(row);
            String reason;
            if (hasGenProofNew) {
                reason = "NEW_GEN_ADDED(" + row.generationAdded + ">" + baselineGen + ")";
            } else if (hasGenProofModified) {
                reason = "NEW_GEN_MOD(" + row.generationModified + ">" + baselineGen + ")";
            } else if (effectiveSec == baseline.timestampSeconds) {
                reason = "SAME_SEC_NEW_ID";
            } else if (addedSec < baseline.timestampSeconds && modifiedSec >= baseline.timestampSeconds) {
                reason = "MODIFIED_AFTER_BASELINE";
            } else {
                reason = "NEW_AFTER_BASELINE";
            }
            appendCandidateDiag(diagEntries, row, addedSec, modifiedSec, "ACCEPT", reason);
        }

        StringBuilder diagBuilder = new StringBuilder();
        for (int i = 0; i < diagEntries.size(); i++) {
            if (i > 0) diagBuilder.append("; ");
            diagBuilder.append(diagEntries.get(i));
        }

        MediaScanSummary summary = new MediaScanSummary(
            collectionsLabel,
            candidates.size(),
            filtered.size(),
            rejectedPreBaseline,
            rejectedExistingId,
            rejectedPending,
            rejectedEmpty,
            rejectedOther,
            acceptedUpdatedExisting,
            dedupedCount,
            baseDiag,
            diagBuilder.toString()
        );
        return new FilterOutcome(filtered, summary);
    }

    private static boolean isSignatureUpdatedSinceBaseline(
        RowSignature prevSig,
        DiscoveredImage row,
        long modifiedSec,
        MediaBaseline baseline
    ) {
        if (prevSig == null) {
            return false;
        }
        if (prevSig.generationModified > 0L && row.generationModified > prevSig.generationModified) {
            return true;
        }
        if (modifiedSec > prevSig.dateModifiedSec && modifiedSec >= baseline.timestampSeconds) {
            return true;
        }
        return prevSig.sizeBytes > 0L && row.sizeBytes != prevSig.sizeBytes
            && modifiedSec >= baseline.timestampSeconds;
    }

    private static DiscoveredImage mergeRicherRow(DiscoveredImage a, DiscoveredImage b) {
        Uri uri = a.uri != null ? a.uri : b.uri;
        String name = !a.displayName.isEmpty() ? a.displayName : b.displayName;
        String mime = !a.mimeType.isEmpty() ? a.mimeType : b.mimeType;
        long size = Math.max(a.sizeBytes, b.sizeBytes);
        long added = Math.max(a.dateAddedSec, b.dateAddedSec);
        long mod = Math.max(a.dateModifiedSec, b.dateModifiedSec);
        long taken = a.dateTakenMs > 0L ? a.dateTakenMs : b.dateTakenMs;
        boolean pending = a.isPending || b.isPending;
        ImageArtifactImporter.StreamSupplier sup = a.streamSupplier != null ? a.streamSupplier : b.streamSupplier;
        String vol = !a.volumeName.isEmpty() ? a.volumeName : b.volumeName;
        long genAdd = Math.max(a.generationAdded, b.generationAdded);
        long genMod = Math.max(a.generationModified, b.generationModified);
        int w = Math.max(a.width, b.width);
        int h = Math.max(a.height, b.height);
        String rel = !a.relativePath.isEmpty() ? a.relativePath : b.relativePath;
        boolean updated = a.updatedExistingRow || b.updatedExistingRow;
        String owner = !a.ownerPackage.isEmpty() ? a.ownerPackage : b.ownerPackage;
        String bucket = !a.bucketDisplayName.isEmpty() ? a.bucketDisplayName : b.bucketDisplayName;
        return new DiscoveredImage(
            a.mediaStoreId, uri, name, mime, size, added, mod, taken, pending,
            sup, vol, genAdd, genMod, w, h, rel, updated, owner, bucket
        );
    }

    private static void appendCandidateDiag(
        List<String> out,
        DiscoveredImage row,
        long addedSec,
        long modifiedSec,
        String decision,
        String reason
    ) {
        if (out.size() >= MAX_CANDIDATE_DIAGNOSTICS) {
            return;
        }
        String dims = (row.width > 0 && row.height > 0) ? (row.width + "x" + row.height) : "?";
        StringBuilder sb = new StringBuilder();
        sb.append("id=").append(row.mediaStoreId)
            .append("(").append(row.volumeName).append(")")
            .append(" ").append(decision).append(":").append(reason)
            .append(" sz=").append(row.sizeBytes)
            .append(" dim=").append(dims)
            .append(" add=").append(addedSec)
            .append(" mod=").append(modifiedSec)
            .append(" gA=").append(row.generationAdded)
            .append(" gM=").append(row.generationModified);
        if (!row.ownerPackage.isEmpty()) {
            sb.append(" pkg=").append(row.ownerPackage);
        }
        if (!row.relativePath.isEmpty()) {
            sb.append(" rel=").append(row.relativePath);
        }
        sb.append(" name=").append(row.displayName);
        out.add(sb.toString());
    }

    /**
     * Returns an empty string if the entry is acceptable for download consideration, or a concise
     * rejection reason token for screenshots, thumbnails, incomplete/temp files, or non-images.
     */
    public static String rejectionReasonForEntry(DiscoveredImage row) {
        if (row == null) {
            return "NULL_ROW";
        }
        String rel = row.relativePath.toLowerCase(Locale.ROOT).trim();
        String bucket = row.bucketDisplayName.toLowerCase(Locale.ROOT).trim();
        String name = row.displayName.toLowerCase(Locale.ROOT).trim();
        if (rel.contains("screenshots") || rel.contains("screen_record") || rel.contains("screenrecord")
            || bucket.equals("screenshots") || bucket.contains("screen record")
            || name.startsWith("screenshot") || name.startsWith("screen_record") || name.startsWith("screenrecord")) {
            return "SCREENSHOT";
        }
        if (rel.contains(".thumbnails") || rel.contains("/thumbnails") || rel.contains("thumb_cache")
            || bucket.equals("thumbnails")
            || name.startsWith(".thumb") || name.startsWith("thumb_") || name.startsWith("thumbnail_")
            || name.contains("_thumb.") || name.contains("-thumb.")
            || (row.width > 0 && row.height > 0 && Math.max(row.width, row.height) < 256)) {
            return "THUMBNAIL";
        }
        if (name.startsWith(".pending-") || name.startsWith(".trashed-")
            || name.endsWith(".tmp") || name.endsWith(".part") || name.endsWith(".crdownload")
            || name.endsWith(".download") || name.endsWith(".partial") || name.endsWith(".pending")) {
            return "INCOMPLETE_FILE";
        }
        String mime = row.mimeType.toLowerCase(Locale.ROOT).trim();
        if (!mime.isEmpty()) {
            return mime.startsWith("image/") ? "" : "NON_IMAGE_MIME";
        }
        if (name.isEmpty()) {
            return "";
        }
        boolean imageExt = name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
            || name.endsWith(".webp") || name.endsWith(".bmp") || name.endsWith(".heic")
            || name.endsWith(".heif") || name.endsWith(".avif")
            || !name.contains(".");
        return imageExt ? "" : "NON_IMAGE_EXT";
    }

    /**
     * Checks whether the row's MediaStore owner package matches the expected Meta AI app
     * (or known Meta AI package identifiers).
     */
    public static boolean isMetaAiOwnerPackageMatch(DiscoveredImage row, String expectedOwnerPackage) {
        if (row == null || row.ownerPackage.isEmpty()) {
            return false;
        }
        String owner = row.ownerPackage.toLowerCase(Locale.ROOT).trim();
        if (expectedOwnerPackage != null && !expectedOwnerPackage.trim().isEmpty()) {
            String expected = expectedOwnerPackage.toLowerCase(Locale.ROOT).trim();
            if (owner.equals(expected)) {
                return true;
            }
        }
        return owner.equals("com.facebook.stella")
            || owner.equals("com.facebook.aura")
            || owner.equals("com.meta.ai");
    }

    /**
     * Checks whether the row's folder path, bucket name, or filename carries explicit Meta AI / Stella provenance.
     */
    public static boolean isMetaAiFolderOrNameMatch(DiscoveredImage row) {
        if (row == null) {
            return false;
        }
        String combined = (row.relativePath + " " + row.bucketDisplayName + " " + row.displayName)
            .toLowerCase(Locale.ROOT);
        return combined.contains("meta ai")
            || combined.contains("meta_ai")
            || combined.contains("metaai")
            || combined.contains("stella");
    }

    /**
     * Identifies clearly unrelated media sources (e.g., WhatsApp, Telegram, Instagram, Camera photos)
     * so competing unrelated images never cause false ambiguity or wrong scene assignment.
     * Never rejects a row whose owner package matches the expected Meta AI package.
     */
    public static boolean isClearlyUnrelatedMedia(DiscoveredImage row, String expectedOwnerPackage) {
        if (row == null || isMetaAiOwnerPackageMatch(row, expectedOwnerPackage)) {
            return false;
        }
        boolean expectWhatsApp = UiCheckHelper.isWhatsAppPackage(expectedOwnerPackage);
        String owner = row.ownerPackage.toLowerCase(Locale.ROOT).trim();
        if (!owner.isEmpty()) {
            if ((!expectWhatsApp && owner.startsWith("com.whatsapp"))
                || owner.startsWith("org.telegram")
                || owner.equals("com.instagram.android")
                || owner.equals("com.snapchat.android")
                || owner.equals("com.facebook.orca")
                || owner.equals("com.pinterest")
                || owner.equals("com.twitter.android")
                || owner.equals("com.reddit.frontpage")
                || owner.contains("camera")
                || owner.equals("com.google.android.youtube")
                || owner.equals("com.google.android.apps.photos")
                || owner.equals("org.thoughtcrime.securesms")) {
                return true;
            }
        }
        String rel = row.relativePath.toLowerCase(Locale.ROOT).trim();
        String bucket = row.bucketDisplayName.toLowerCase(Locale.ROOT).trim();
        String name = row.displayName.toLowerCase(Locale.ROOT).trim();
        if (!expectWhatsApp && (rel.contains("whatsapp") || bucket.contains("whatsapp")
            || (name.startsWith("img-20") && name.contains("-wa")))) {
            return true;
        }
        return rel.contains("telegram") || bucket.contains("telegram")
            || rel.contains("instagram") || bucket.contains("instagram")
            || rel.contains("snapchat") || bucket.contains("snapchat")
            || rel.contains("dcim/camera") || bucket.equals("camera")
            || rel.contains("bluetooth") || bucket.equals("bluetooth")
            || rel.contains("pinterest") || bucket.equals("pinterest")
            || rel.contains("messenger") || bucket.equals("messenger")
            || rel.contains("signal") || bucket.equals("signal");
    }

    public static MediaScanner createAndroidScanner(Context context, long pollIntervalMs) {
        return new AndroidMediaScanner(context.getApplicationContext(), pollIntervalMs);
    }

    private static final class CollectionTarget {
        final String label;
        final String volumeName;
        final Uri uri;
        final boolean filterImageMime;

        CollectionTarget(String label, String volumeName, Uri uri, boolean filterImageMime) {
            this.label = label;
            this.volumeName = volumeName;
            this.uri = uri;
            this.filterImageMime = filterImageMime;
        }
    }

    private static final class AndroidMediaScanner implements MediaScanner {
        private final Context appContext;
        private final long pollIntervalMs;
        private volatile MediaScanSummary lastScanSummary;

        AndroidMediaScanner(Context appContext, long pollIntervalMs) {
            this.appContext = appContext;
            this.pollIntervalMs = Math.max(150L, pollIntervalMs);
        }

        @Override
        public MediaScanSummary getLastScanSummary() {
            return lastScanSummary;
        }

        private List<String> resolveAccessibleVolumes() {
            LinkedHashSet<String> volumes = new LinkedHashSet<>();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    Set<String> ext = MediaStore.getExternalVolumeNames(appContext);
                    if (ext != null) {
                        for (String v : ext) {
                            if (v != null && !v.trim().isEmpty()) {
                                volumes.add(v.trim());
                            }
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }
            if (volumes.isEmpty()) {
                volumes.add("external");
            }
            return new ArrayList<>(volumes);
        }

        private List<CollectionTarget> buildTargets(List<String> volumes) {
            List<CollectionTarget> targets = new ArrayList<>();
            for (String vol : volumes) {
                targets.add(new CollectionTarget("Images(" + vol + ")", vol,
                    MediaStore.Images.Media.getContentUri(vol), false));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    targets.add(new CollectionTarget("Downloads(" + vol + ")", vol,
                        MediaStore.Downloads.getContentUri(vol), true));
                    targets.add(new CollectionTarget("Files(" + vol + ")", vol,
                        MediaStore.Files.getContentUri(vol), true));
                }
            }
            return targets;
        }

        private long readVolumeGeneration(String volumeName) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    return Math.max(0L, MediaStore.getGeneration(appContext, volumeName));
                } catch (RuntimeException ignored) {
                }
            }
            return 0L;
        }

        @Override
        public MediaBaseline captureBaseline() {
            long nowMs = System.currentTimeMillis();
            List<String> volumes = resolveAccessibleVolumes();
            Map<String, Long> volGens = new HashMap<>();
            long maxGen = 0L;
            for (String vol : volumes) {
                long g = readVolumeGeneration(vol);
                if (g > 0L) {
                    volGens.put(vol, g);
                    if (g > maxGen) maxGen = g;
                }
            }

            Set<Long> existingIds = new HashSet<>();
            Map<Long, RowSignature> rowSigs = new HashMap<>();
            boolean anyPrimaryImagesOk = false;
            for (CollectionTarget target : buildTargets(volumes)) {
                boolean ok = queryExistingImageIdsAndSignatures(
                    target.uri,
                    target.filterImageMime ? imageFileSelection() : null,
                    existingIds,
                    rowSigs
                );
                if (!target.filterImageMime && ok) {
                    anyPrimaryImagesOk = true;
                }
            }
            return new MediaBaseline(
                nowMs,
                existingIds,
                anyPrimaryImagesOk,
                maxGen,
                new LinkedHashSet<>(volumes),
                volGens,
                rowSigs
            );
        }

        @Override
        public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
            if (baseline == null) {
                lastScanSummary = new MediaScanSummary("", 0, 0, 0, 0, 0, 0, 0);
                return Collections.emptyList();
            }
            List<String> volumes = new ArrayList<>(resolveAccessibleVolumes());
            for (String bv : baseline.volumeNames) {
                if (bv != null && !bv.isEmpty() && !volumes.contains(bv)) {
                    volumes.add(bv);
                }
            }
            List<CollectionTarget> targets = buildTargets(volumes);
            String collectionsLabel = buildCollectionsLabel(volumes);

            final Object wakeLock = new Object();
            final boolean[] notified = new boolean[]{false};
            HandlerThread observerThread = null;
            ContentObserver observer = null;
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver != null && timeoutMs > 0L) {
                try {
                    observerThread = new HandlerThread("jarvis-mediastore-observer");
                    observerThread.start();
                    observer = new ContentObserver(new Handler(observerThread.getLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            onChange(selfChange, null);
                        }

                        @Override
                        public void onChange(boolean selfChange, Uri uri) {
                            synchronized (wakeLock) {
                                notified[0] = true;
                                wakeLock.notifyAll();
                            }
                        }
                    };
                    for (CollectionTarget target : targets) {
                        try {
                            resolver.registerContentObserver(target.uri, true, observer);
                        } catch (RuntimeException ignored) {
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }

            try {
                long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
                while (!Thread.currentThread().isInterrupted()) {
                    FilterOutcome outcome = filterNewMediaEntriesWithSummary(
                        queryImagesSince(targets, baseline), baseline, collectionsLabel);
                    lastScanSummary = outcome.summary;
                    if (!outcome.accepted.isEmpty()) {
                        // Brief settle pass in case a second image finishes flushing right behind the first.
                        waitForChangeOrSleep(wakeLock, notified, 300L);
                        FilterOutcome settled = filterNewMediaEntriesWithSummary(
                            queryImagesSince(targets, baseline), baseline, collectionsLabel);
                        if (!settled.accepted.isEmpty()) {
                            lastScanSummary = settled.summary;
                            return settled.accepted;
                        }
                        return outcome.accepted;
                    }
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0L) {
                        return Collections.emptyList();
                    }
                    waitForChangeOrSleep(wakeLock, notified, Math.min(pollIntervalMs, remaining));
                }
                return Collections.emptyList();
            } finally {
                if (resolver != null && observer != null) {
                    try {
                        resolver.unregisterContentObserver(observer);
                    } catch (RuntimeException ignored) {
                    }
                }
                if (observerThread != null) {
                    observerThread.quitSafely();
                }
            }
        }

        private static String buildCollectionsLabel(List<String> volumes) {
            String base = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? "Images,Downloads,Files"
                : "Images";
            if (volumes.size() <= 1 && (volumes.isEmpty() || "external".equals(volumes.get(0)))) {
                return base;
            }
            return base + "@" + volumes;
        }

        private static String imageFileSelection() {
            return "(" + MediaStore.Files.FileColumns.MEDIA_TYPE + " = " + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                + " OR " + MediaStore.MediaColumns.MIME_TYPE + " LIKE 'image/%')";
        }

        private boolean queryExistingImageIdsAndSignatures(
            Uri collection,
            String selection,
            Set<Long> ids,
            Map<Long, RowSignature> rowSigs
        ) {
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver == null) {
                return false;
            }
            List<String> cols = new ArrayList<>();
            cols.add(MediaStore.Images.Media._ID);
            cols.add(MediaStore.MediaColumns.DATE_MODIFIED);
            cols.add(MediaStore.MediaColumns.SIZE);
            boolean hasGen = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
            if (hasGen) {
                cols.add(MediaStore.MediaColumns.GENERATION_MODIFIED);
            }
            try (Cursor cursor = resolver.query(
                collection,
                cols.toArray(new String[0]),
                selection,
                null,
                null
            )) {
                if (cursor != null) {
                    int idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID);
                    int modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
                    int sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE);
                    int genModCol = hasGen ? cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED) : -1;
                    if (idCol < 0) return false;
                    while (cursor.moveToNext()) {
                        long id = cursor.getLong(idCol);
                        if (id > 0L) {
                            ids.add(id);
                            long mod = modCol >= 0 ? cursor.getLong(modCol) : 0L;
                            long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0L;
                            long genMod = genModCol >= 0 ? cursor.getLong(genModCol) : 0L;
                            RowSignature prev = rowSigs.get(id);
                            if (prev == null
                                || mod > prev.dateModifiedSec
                                || genMod > prev.generationModified
                                || (size > 0L && prev.sizeBytes == 0L)) {
                                rowSigs.put(id, new RowSignature(mod, size, genMod));
                            }
                        }
                    }
                    return true;
                }
            } catch (RuntimeException ignored) {
            }
            return false;
        }

        private List<DiscoveredImage> queryImagesSince(List<CollectionTarget> targets, MediaBaseline baseline) {
            List<DiscoveredImage> rows = new ArrayList<>();
            for (CollectionTarget target : targets) {
                rows.addAll(queryCollection(target, baseline));
            }
            return rows;
        }

        private List<DiscoveredImage> queryCollection(CollectionTarget target, MediaBaseline baseline) {
            ContentResolver resolver = appContext.getContentResolver();
            if (resolver == null) {
                return new ArrayList<>();
            }
            boolean hasQ = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            boolean hasR = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
            long baselineGen = baseline.generationForVolume(target.volumeName);
            boolean useGenFilter = hasR && baselineGen > 0L;

            List<String> cols = new ArrayList<>();
            cols.add(MediaStore.Images.Media._ID);
            cols.add(MediaStore.Images.Media.DISPLAY_NAME);
            cols.add(MediaStore.Images.Media.MIME_TYPE);
            cols.add(MediaStore.Images.Media.SIZE);
            cols.add(MediaStore.Images.Media.DATE_ADDED);
            cols.add(MediaStore.Images.Media.DATE_MODIFIED);
            cols.add(MediaStore.MediaColumns.WIDTH);
            cols.add(MediaStore.MediaColumns.HEIGHT);
            if (!target.filterImageMime) cols.add(MediaStore.Images.Media.DATE_TAKEN);
            if (hasQ) {
                cols.add(MediaStore.MediaColumns.RELATIVE_PATH);
                cols.add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
                cols.add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME);
                cols.add(MediaStore.MediaColumns.IS_PENDING);
            }
            if (hasR) {
                cols.add(MediaStore.MediaColumns.GENERATION_ADDED);
                cols.add(MediaStore.MediaColumns.GENERATION_MODIFIED);
            }

            // Query using a 1-second safety margin for timestamps AND monotonic API 30+ generation
            // numbers so files with stale embedded dates or same-second rounding are never dropped
            // before Java-side filtering and diagnostics.
            long queryStartSec = Math.max(0L, baseline.timestampSeconds - 1L);
            List<String> argList = new ArrayList<>();
            StringBuilder sel = new StringBuilder();
            sel.append("(").append(MediaStore.MediaColumns.DATE_ADDED).append(" >= ? OR ")
                .append(MediaStore.MediaColumns.DATE_MODIFIED).append(" >= ?");
            argList.add(String.valueOf(queryStartSec));
            argList.add(String.valueOf(queryStartSec));
            if (useGenFilter) {
                sel.append(" OR ").append(MediaStore.MediaColumns.GENERATION_ADDED).append(" > ? OR ")
                    .append(MediaStore.MediaColumns.GENERATION_MODIFIED).append(" > ?");
                argList.add(String.valueOf(baselineGen));
                argList.add(String.valueOf(baselineGen));
            }
            sel.append(")");
            if (target.filterImageMime) {
                sel.append(" AND ").append(imageFileSelection());
            }

            String sortOrder = MediaStore.MediaColumns.DATE_MODIFIED + " DESC, "
                + MediaStore.MediaColumns.DATE_ADDED + " DESC, "
                + MediaStore.Images.Media._ID + " DESC";

            List<DiscoveredImage> rows = new ArrayList<>();
            try (Cursor cursor = resolver.query(
                target.uri,
                cols.toArray(new String[0]),
                sel.toString(),
                argList.toArray(new String[0]),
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
                int widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH);
                int heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT);
                int takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN);
                int pendingCol = hasQ ? cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING) : -1;
                int pathCol = hasQ ? cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) : -1;
                int bucketCol = hasQ ? cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME) : -1;
                int ownerCol = hasQ ? cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME) : -1;
                int genAddCol = hasR ? cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_ADDED) : -1;
                int genModCol = hasR ? cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED) : -1;

                while (cursor.moveToNext()) {
                    long id = idCol >= 0 ? cursor.getLong(idCol) : -1L;
                    if (id <= 0L) {
                        continue;
                    }
                    String path = pathCol >= 0 ? cursor.getString(pathCol) : "";
                    String bucket = bucketCol >= 0 ? cursor.getString(bucketCol) : "";
                    String owner = ownerCol >= 0 ? cursor.getString(ownerCol) : "";
                    Uri itemUri = ContentUris.withAppendedId(target.uri, id);
                    String name = nameCol >= 0 ? cursor.getString(nameCol) : "";
                    String mime = mimeCol >= 0 ? cursor.getString(mimeCol) : "";
                    long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0L;
                    long added = addedCol >= 0 ? cursor.getLong(addedCol) : 0L;
                    long modified = modifiedCol >= 0 ? cursor.getLong(modifiedCol) : 0L;
                    int width = widthCol >= 0 ? cursor.getInt(widthCol) : 0;
                    int height = heightCol >= 0 ? cursor.getInt(heightCol) : 0;
                    long taken = takenCol >= 0 ? cursor.getLong(takenCol) : 0L;
                    boolean pending = pendingCol >= 0 && cursor.getInt(pendingCol) != 0;
                    long genAdd = genAddCol >= 0 ? cursor.getLong(genAddCol) : 0L;
                    long genMod = genModCol >= 0 ? cursor.getLong(genModCol) : 0L;
                    rows.add(new DiscoveredImage(
                        id, itemUri, name, mime, size, added, modified, taken, pending,
                        null, target.volumeName, genAdd, genMod, width, height, path, false,
                        owner, bucket
                    ));
                }
            } catch (RuntimeException ignored) {
            }
            return rows;
        }

        private static void waitForChangeOrSleep(Object wakeLock, boolean[] notified, long waitMs) {
            if (waitMs <= 0L) {
                return;
            }
            synchronized (wakeLock) {
                if (notified[0]) {
                    notified[0] = false;
                    return;
                }
                try {
                    wakeLock.wait(waitMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                notified[0] = false;
            }
        }
    }
}
