package com.jarvis.ai;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Imports the single new Google Flow video created after a download baseline.
 * It refuses ambiguous downloads, validates readability & video metadata, and persists
 * the scene clip plus SHA-256 metadata.
 * Call captureBaseline immediately before tapping Flow's Download confirmation.
 * Waiting/import work must run off the Android main thread.
 */
public final class GoogleFlowClipImportService {
    public static final class ImportResult {
        public final boolean imported;
        public final String code;
        public final String detail;
        public final File file;
        public final String sha256;

        private ImportResult(boolean imported, String code, String detail, File file, String sha256) {
            this.imported = imported;
            this.code = code;
            this.detail = detail;
            this.file = file;
            this.sha256 = sha256;
        }
    }

    private final Context appContext;
    private final ProjectRepository repository;
    private final MediaStoreVideoScanner scanner;
    private final ArtifactVerifier artifactVerifier;

    public GoogleFlowClipImportService(Context context, ProjectRepository repository) {
        this(context, repository, new ArtifactVerifier());
    }

    public GoogleFlowClipImportService(
        Context context,
        ProjectRepository repository,
        ArtifactVerifier artifactVerifier
    ) {
        if (context == null || repository == null) throw new IllegalArgumentException("Context and repository required.");
        this.appContext = context.getApplicationContext();
        this.repository = repository;
        this.scanner = new MediaStoreVideoScanner(this.appContext, 700L);
        this.artifactVerifier = artifactVerifier;
    }

    public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
        return scanner.captureBaseline();
    }

    public MediaStoreVideoScanner.MediaScanSummary getLastMediaScanSummary() {
        return scanner.getLastScanSummary();
    }

    public ImportResult waitAndImport(String projectId, int sceneNumber,
            MediaStoreVideoScanner.Baseline baseline, long timeoutMs) {
        if (sceneNumber < 1 || baseline == null) {
            return failure("INVALID_IMPORT_REQUEST", "Scene number and download baseline are required.");
        }
        JSONObject artifacts = repository.loadWorkflowArtifacts(projectId);
        JSONArray existing = artifacts == null ? new JSONArray() : artifacts.optJSONArray("generatedClips");
        java.util.Set<Integer> existingScenes = new java.util.HashSet<>();
        if (existing != null) {
            for (int i = 0; i < existing.length(); i++) {
                org.json.JSONObject item = existing.optJSONObject(i);
                if (item != null) {
                    int sn = item.optInt("sceneNumber", i + 1);
                    existingScenes.add(sn);
                }
            }
        }
        if (existingScenes.contains(sceneNumber)) {
            return failure("SCENE_ALREADY_IMPORTED", "Scene " + sceneNumber + " clip is already stored.");
        }
        for (int prev = 1; prev < sceneNumber; prev++) {
            if (!existingScenes.contains(prev) && !GoogleFlowSceneModels.isSceneSkipped(artifacts, prev)) {
                return failure("SCENE_ORDER_MISMATCH", "Expected Scene " + prev
                    + " before Scene " + sceneNumber + ".");
            }
        }

        List<MediaStoreVideoScanner.Video> candidates = scanner.findNewVideosSince(baseline, timeoutMs);
        if (candidates.isEmpty()) {
            return failure("FLOW_DOWNLOAD_NOT_FOUND", "No new downloaded video appeared in MediaStore before timeout.");
        }
        if (candidates.size() != 1) {
            return failure("AMBIGUOUS_FLOW_DOWNLOAD", "Found " + candidates.size()
                    + " new videos. Refusing to import the wrong file; keep only this Flow download new and retry.");
        }

        MediaStoreVideoScanner.Video video = candidates.get(0);
        String mime = video.mimeType == null ? "" : video.mimeType.toLowerCase();
        String name = video.displayName == null ? "" : video.displayName.toLowerCase();
        boolean validMime = mime.isEmpty() || mime.startsWith("video/");
        boolean validExt = name.isEmpty()
            || name.endsWith(".mp4") || name.endsWith(".mov")
            || name.endsWith(".webm") || name.endsWith(".m4v");
        if (!validMime || !validExt) {
            return failure("UNSUPPORTED_FLOW_VIDEO", "New media is not a supported video file.");
        }

        String extension = name.endsWith(".mov") ? ".mov"
            : (name.endsWith(".webm") ? ".webm" : (name.endsWith(".m4v") ? ".m4v" : ".mp4"));
        // A rejected older artifact can still exist; do not overwrite it during a retry.
        String fileName = String.format(java.util.Locale.US, "scene_%04d_%d%s", sceneNumber, System.currentTimeMillis(), extension);
        File saved;
        try {
            saved = repository.saveArtifactFromUri(appContext, projectId, "clips", fileName, video.uri);
        } catch (IOException | SecurityException e) {
            return failure("FLOW_CLIP_SAVE_FAILED", "Could not copy the downloaded Flow video into the project.");
        }
        if (saved == null || !saved.isFile() || saved.length() <= 0L) {
            return failure("FLOW_CLIP_SAVE_FAILED", "Saved Flow clip is missing or empty.");
        }

        final String sha;
        try {
            sha = ProjectRepository.computeSha256Hex(saved);
        } catch (IOException e) {
            saved.delete();
            return failure("FLOW_CLIP_HASH_FAILED", "Could not calculate SHA-256 for the saved Flow clip.");
        }

        if (artifactVerifier != null) {
            ArtifactVerifier.ArtifactCheckResult videoCheck = artifactVerifier.verifyFlowLandscapeClipFile(saved, sha);
            if (!videoCheck.verified) {
                saved.delete();
                return failure(
                    "FLOW_CLIP_ASPECT_RATIO_MISMATCH".equals(videoCheck.status)
                        ? videoCheck.status : "FLOW_CLIP_INVALID_MEDIA",
                    "Downloaded video metadata verification failed: " + videoCheck.detail
                );
            }
        }

        final String relativePath = "artifacts/clips/" + fileName;
        final long size = saved.length();
        boolean updated = repository.updateWorkflowArtifacts(projectId, data -> {
            JSONArray clips = data.optJSONArray("generatedClips");
            if (clips == null) clips = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("sceneNumber", sceneNumber);
            entry.put("relativePath", relativePath);
            entry.put("fileName", fileName);
            entry.put("mimeType", mime.isEmpty() ? "video/mp4" : mime);
            entry.put("sizeBytes", size);
            entry.put("sha256", sha);
            entry.put("source", "google_flow_mediastore_download");
            // A rejected earlier scene may be regenerated while later verified clips exist.
            JSONArray ordered = new JSONArray();
            boolean inserted = false;
            for (int i = 0; i < clips.length(); i++) {
                JSONObject prior = clips.optJSONObject(i);
                if (!inserted && prior != null && prior.optInt("sceneNumber", i + 1) > sceneNumber) {
                    ordered.put(entry);
                    inserted = true;
                }
                if (prior != null) ordered.put(prior);
            }
            if (!inserted) ordered.put(entry);
            data.put("generatedClips", ordered);
            data.put("googleFlowLastImportedScene", sceneNumber);
            data.put("googleFlowLastImportedAtMs", System.currentTimeMillis());
        });
        if (!updated) {
            saved.delete();
            return failure("FLOW_CLIP_METADATA_FAILED", "Clip was copied but workflow metadata could not be saved.");
        }
        return success(
                "Scene " + sceneNumber + " MP4 saved and SHA-256 verified.", saved, sha);
    }

    public static ImportResult success(String detail, File file, String sha256) {
        return new ImportResult(true, "SUCCESS", detail, file, sha256);
    }

    public static ImportResult failure(String code, String detail) {
        return new ImportResult(false, code, detail, null, "");
    }
}
