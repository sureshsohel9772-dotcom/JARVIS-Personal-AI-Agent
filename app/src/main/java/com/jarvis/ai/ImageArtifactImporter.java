package com.jarvis.ai;

import android.content.Context;
import android.net.Uri;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Shared image import + verification + deduplicating workflow_artifacts.json merger
 * used by both automatic MediaStore image save and manual Document Picker import.
 */
public class ImageArtifactImporter {

    public static final String SOURCE_MEDIASTORE_AUTOSAVE = "mediastore_autosave";
    public static final String SOURCE_DOCUMENT_PICKER = "document_picker";

    public interface StreamSupplier {
        InputStream openStream() throws IOException;
    }

    public static final class ImageImportCandidate {
        public final Uri uri;
        public final String displayName;
        public final String source;
        public final long mediaStoreId;
        public final long dateAddedSec;
        public final StreamSupplier streamSupplier;
        public final boolean updatedExistingRow;
        public final String volumeName;

        public ImageImportCandidate(
            Uri uri,
            String displayName,
            String source,
            long mediaStoreId,
            long dateAddedSec,
            StreamSupplier streamSupplier
        ) {
            this(uri, displayName, source, mediaStoreId, dateAddedSec, streamSupplier, false, "");
        }

        public ImageImportCandidate(
            Uri uri,
            String displayName,
            String source,
            long mediaStoreId,
            long dateAddedSec,
            StreamSupplier streamSupplier,
            boolean updatedExistingRow,
            String volumeName
        ) {
            this.uri = uri;
            this.displayName = displayName != null ? displayName : "";
            this.source = source != null && !source.trim().isEmpty()
                ? source.trim()
                : SOURCE_DOCUMENT_PICKER;
            this.mediaStoreId = mediaStoreId;
            this.dateAddedSec = dateAddedSec;
            this.streamSupplier = streamSupplier;
            this.updatedExistingRow = updatedExistingRow;
            this.volumeName = volumeName != null ? volumeName.trim() : "";
        }

        public static ImageImportCandidate fromUri(
            Uri uri,
            String displayName,
            String source,
            long mediaStoreId,
            long dateAddedSec
        ) {
            return new ImageImportCandidate(uri, displayName, source, mediaStoreId, dateAddedSec, null, false, "");
        }
    }

    public static final class ImportBatchResult {
        public final int importedCount;
        public final int skippedDuplicateCount;
        public final int failedCount;
        public final int totalVerifiedCount;
        public final boolean updated;
        public final String failureNotes;
        public final List<JSONObject> newlyImportedEntries;

        ImportBatchResult(
            int importedCount,
            int skippedDuplicateCount,
            int failedCount,
            int totalVerifiedCount,
            boolean updated,
            String failureNotes,
            List<JSONObject> newlyImportedEntries
        ) {
            this.importedCount = importedCount;
            this.skippedDuplicateCount = skippedDuplicateCount;
            this.failedCount = failedCount;
            this.totalVerifiedCount = totalVerifiedCount;
            this.updated = updated;
            this.failureNotes = failureNotes != null ? failureNotes : "";
            this.newlyImportedEntries = newlyImportedEntries != null
                ? newlyImportedEntries
                : new ArrayList<>();
        }
    }

    /** Result of pre-import SHA-256 + decode verification probe for a single MediaStore candidate. */
    public static final class CandidateProbe {
        public final boolean verified;
        public final String sha256;
        public final long sizeBytes;
        public final int width;
        public final int height;
        public final String mimeType;
        public final String detail;
        public final File cachedTempFile;

        CandidateProbe(
            boolean verified,
            String sha256,
            long sizeBytes,
            int width,
            int height,
            String mimeType,
            String detail,
            File cachedTempFile
        ) {
            this.verified = verified;
            this.sha256 = sha256 != null ? sha256.toLowerCase(Locale.ROOT) : "";
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.mimeType = mimeType != null ? mimeType : "";
            this.detail = detail != null ? detail : "";
            this.cachedTempFile = cachedTempFile;
        }

        public StreamSupplier openCachedStreamSupplier() {
            final File file = cachedTempFile;
            if (file == null) {
                return null;
            }
            return () -> new FileInputStream(file);
        }

        public void cleanup() {
            deleteQuietly(cachedTempFile);
        }
    }

    private final Context appContext;
    private final ProjectRepository projectRepository;
    private final ArtifactVerifier artifactVerifier;

    public ImageArtifactImporter(
        Context context,
        ProjectRepository projectRepository,
        ArtifactVerifier artifactVerifier
    ) {
        this.appContext = context != null ? context.getApplicationContext() : null;
        this.projectRepository = projectRepository;
        this.artifactVerifier = artifactVerifier;
    }

    public ImportBatchResult importAndVerifyImages(
        String rawProjectId,
        List<ImageImportCandidate> candidates
    ) {
        String projectId = (rawProjectId == null || rawProjectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : rawProjectId.trim();

        JSONObject preArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        Set<String> knownSha256s = new HashSet<>();
        Set<Long> knownMediaIds = new HashSet<>();
        collectValidExistingKeys(projectId, preArtifacts, knownSha256s, knownMediaIds);

        List<JSONObject> newlyVerified = new ArrayList<>();
        int skippedDuplicates = 0;
        int failedCount = 0;
        StringBuilder failures = new StringBuilder();

        if (candidates != null) {
            for (int i = 0; i < candidates.size(); i++) {
                ImageImportCandidate cand = candidates.get(i);
                if (cand == null) {
                    continue;
                }
                if (!cand.updatedExistingRow && cand.mediaStoreId > 0L && knownMediaIds.contains(cand.mediaStoreId)) {
                    skippedDuplicates++;
                    continue;
                }

                String displayName = cand.displayName != null ? cand.displayName.trim() : "";
                if (displayName.isEmpty()) {
                    displayName = "meta_ai_image_" + System.currentTimeMillis() + "_" + (i + 1) + ".png";
                }
                String prefixedName = System.currentTimeMillis() + "_" + (i + 1) + "_" + displayName;
                File savedFile = null;
                try {
                    if (cand.streamSupplier != null) {
                        try (InputStream stream = cand.streamSupplier.openStream()) {
                            savedFile = projectRepository.saveArtifactFromStream(
                                projectId,
                                "images",
                                prefixedName,
                                stream
                            );
                        }
                    } else if (cand.uri != null && appContext != null) {
                        savedFile = projectRepository.saveArtifactFromUri(
                            appContext,
                            projectId,
                            "images",
                            prefixedName,
                            cand.uri
                        );
                    } else {
                        failedCount++;
                        appendFailure(failures, displayName, "No readable stream or URI provided.");
                        continue;
                    }

                    ArtifactCheckResult check = artifactVerifier.verifyImageFile(savedFile, "");
                    if (!check.verified) {
                        deleteQuietly(savedFile);
                        failedCount++;
                        appendFailure(failures, displayName, check.detail);
                        continue;
                    }

                    String normalizedSha = check.sha256.toLowerCase(Locale.ROOT);
                    if (normalizedSha.isEmpty() || knownSha256s.contains(normalizedSha)) {
                        deleteQuietly(savedFile);
                        skippedDuplicates++;
                        continue;
                    }

                    knownSha256s.add(normalizedSha);
                    if (cand.mediaStoreId > 0L) {
                        knownMediaIds.add(cand.mediaStoreId);
                    }

                    JSONObject meta = check.toJson();
                    meta.put("fileName", displayName);
                    meta.put("relativePath", "artifacts/images/" + savedFile.getName());
                    meta.put("source", cand.source);
                    if (cand.mediaStoreId > 0L) {
                        meta.put("mediaStoreId", cand.mediaStoreId);
                    }
                    if (cand.dateAddedSec > 0L) {
                        meta.put("dateAddedSec", cand.dateAddedSec);
                    }
                    if (!cand.volumeName.isEmpty()) {
                        meta.put("volumeName", cand.volumeName);
                    }
                    if (cand.updatedExistingRow) {
                        meta.put("updatedExistingRow", true);
                    }
                    meta.put("verifiedAtMs", System.currentTimeMillis());
                    newlyVerified.add(meta);
                } catch (IOException | SecurityException | JSONException | IllegalArgumentException e) {
                    deleteQuietly(savedFile);
                    failedCount++;
                    appendFailure(failures, displayName, e.getMessage());
                }
            }
        }

        final int[] mergedTotalHolder = new int[]{knownSha256s.size()};
        boolean updated = false;
        if (!newlyVerified.isEmpty()) {
            updated = projectRepository.updateWorkflowArtifacts(projectId, art -> {
                JSONArray merged = new JSONArray();
                Set<String> mergedShas = new HashSet<>();
                Set<Long> mergedMediaIds = new HashSet<>();

                JSONArray existingArr = art.optJSONArray("generatedImages");
                if (existingArr != null) {
                    for (int i = 0; i < existingArr.length(); i++) {
                        JSONObject item = existingArr.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        String path = item.optString("relativePath", item.optString("filePath", ""));
                        String sha = item.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
                        File resolved = projectRepository.resolveArtifactFile(projectId, path);
                        if (resolved == null || !resolved.exists() || sha.isEmpty()) {
                            continue;
                        }
                        if (mergedShas.add(sha)) {
                            long mId = item.optLong("mediaStoreId", -1L);
                            if (mId > 0L) {
                                mergedMediaIds.add(mId);
                            }
                            merged.put(item);
                        }
                    }
                }

                String latestSource = "";
                for (JSONObject entry : newlyVerified) {
                    String sha = entry.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
                    long mId = entry.optLong("mediaStoreId", -1L);
                    if (sha.isEmpty() || mergedShas.contains(sha)) {
                        continue;
                    }
                    if (!entry.optBoolean("updatedExistingRow", false)
                        && mId > 0L && mergedMediaIds.contains(mId)) {
                        continue;
                    }
                    mergedShas.add(sha);
                    if (mId > 0L) {
                        mergedMediaIds.add(mId);
                    }
                    latestSource = entry.optString("source", "");
                    merged.put(entry);
                }

                // Keep scene assignment deterministic for both new and previously imported images.
                for (int sceneIndex = 0; sceneIndex < merged.length(); sceneIndex++) {
                    JSONObject sceneImage = merged.optJSONObject(sceneIndex);
                    if (sceneImage != null) {
                        sceneImage.put("sceneNumber", sceneIndex + 1);
                    }
                }
                art.put("generatedImages", merged);
                art.put("generatedImagesVerifiedCount", merged.length());
                if (!latestSource.isEmpty()) {
                    art.put("generatedImagesLastSource", latestSource);
                }
                mergedTotalHolder[0] = merged.length();
            });
        }

        return new ImportBatchResult(
            newlyVerified.size(),
            skippedDuplicates,
            failedCount,
            mergedTotalHolder[0],
            updated,
            failures.toString(),
            newlyVerified
        );
    }

    /**
     * Stages a candidate into a temporary project image file, verifies readability/decode/dimensions,
     * and computes its SHA-256 hash so callers can collapse identical copies and reject prior-scene
     * duplicates before committing an import or declaring ambiguity.
     * Caller MUST call {@link CandidateProbe#cleanup()} once done.
     */
    public CandidateProbe probeCandidate(
        String rawProjectId,
        ImageImportCandidate cand,
        int index
    ) {
        if (cand == null) {
            return new CandidateProbe(false, "", 0L, 0, 0, "", "Null candidate.", null);
        }
        String projectId = (rawProjectId == null || rawProjectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : rawProjectId.trim();
        String displayName = cand.displayName != null ? cand.displayName.trim() : "";
        if (displayName.isEmpty()) {
            displayName = "candidate_" + (index + 1) + ".png";
        }
        String probeName = "probe_" + System.currentTimeMillis() + "_" + (index + 1) + "_" + displayName;
        File tempFile = null;
        try {
            if (cand.streamSupplier != null) {
                try (InputStream stream = cand.streamSupplier.openStream()) {
                    tempFile = projectRepository.saveArtifactFromStream(projectId, "images", probeName, stream);
                }
            } else if (cand.uri != null && appContext != null) {
                tempFile = projectRepository.saveArtifactFromUri(appContext, projectId, "images", probeName, cand.uri);
            } else {
                return new CandidateProbe(false, "", 0L, 0, 0, "", "No readable stream or URI provided.", null);
            }
            ArtifactCheckResult check = artifactVerifier.verifyImageFile(tempFile, "");
            if (!check.verified) {
                deleteQuietly(tempFile);
                return new CandidateProbe(false, "", check.sizeBytes, 0, 0, check.mimeType, check.detail, null);
            }
            if (check.sha256 == null || check.sha256.trim().isEmpty()) {
                deleteQuietly(tempFile);
                return new CandidateProbe(false, "", check.sizeBytes, check.width, check.height, check.mimeType,
                    "Empty SHA-256 hash.", null);
            }
            return new CandidateProbe(
                true, check.sha256, check.sizeBytes, check.width, check.height, check.mimeType, check.detail, tempFile
            );
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            deleteQuietly(tempFile);
            return new CandidateProbe(false, "", 0L, 0, 0, "", e.getMessage(), null);
        }
    }

    public Set<String> collectValidExistingSha256s(String rawProjectId, JSONObject artifacts) {
        String projectId = (rawProjectId == null || rawProjectId.trim().isEmpty())
            ? ProjectRepository.DEFAULT_PROJECT_ID
            : rawProjectId.trim();
        Set<String> shas = new HashSet<>();
        Set<Long> ignoredIds = new HashSet<>();
        collectValidExistingKeys(projectId, artifacts, shas, ignoredIds);
        return shas;
    }

    private void collectValidExistingKeys(
        String projectId,
        JSONObject artifacts,
        Set<String> shas,
        Set<Long> mediaIds
    ) {
        if (artifacts == null) {
            return;
        }
        JSONArray existing = artifacts.optJSONArray("generatedImages");
        if (existing == null) {
            return;
        }
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String path = item.optString("relativePath", item.optString("filePath", ""));
            String sha = item.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
            File resolved = projectRepository.resolveArtifactFile(projectId, path);
            if (resolved != null && resolved.exists() && !sha.isEmpty()) {
                shas.add(sha);
                long mId = item.optLong("mediaStoreId", -1L);
                if (mId > 0L) {
                    mediaIds.add(mId);
                }
            }
        }
    }

    private static void appendFailure(StringBuilder sb, String name, String detail) {
        if (sb.length() > 0) {
            sb.append("; ");
        }
        sb.append(name != null ? name : "image")
            .append(": ")
            .append(detail != null ? detail : "verification error");
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
    }
}
