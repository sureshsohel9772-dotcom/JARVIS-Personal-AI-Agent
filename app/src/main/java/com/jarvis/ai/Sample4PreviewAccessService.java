package com.jarvis.ai;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Project-scoped Preview Video Access manager (Version 1013).
 *
 * Handles:
 * - Recovering previously rendered preview MP4s inside THIS project's artifacts/previews/ folder
 *   (including JARVIS_Preview_V1012_1798049216176.mp4) without rerendering.
 * - Strict cross-project isolation: never silently selects another project's preview.
 * - Restart persistence under isolated metadata key "lastSample3DPreview" (NEVER modifies
 *   finalExportedVideo, previousFinalExportedVideo, checkpoints, or workflow steps).
 * - Secure FileProvider content URIs and ACTION_SEND (video/mp4) share chooser intents.
 * - Native PreviewVideoPlayerActivity launch intents.
 */
final class Sample4PreviewAccessService {

    static final String FILE_PROVIDER_AUTHORITY = "com.jarvis.ai.fileprovider";
    static final String PREVIEW_METADATA_KEY = "lastSample3DPreview";
    static final String PREVIEWS_SUBDIR = "artifacts/previews";
    static final String KNOWN_V1012_PREVIEW = "JARVIS_Preview_V1012_1798049216176.mp4";

    private Sample4PreviewAccessService() {}

    static Uri contentUriForFile(Context context, File file) {
        return FileProvider.getUriForFile(context, FILE_PROVIDER_AUTHORITY, file);
    }

    static Intent buildPlayIntent(Context context, String projectId, File previewFile, String displayName) throws IOException {
        if (previewFile == null || !previewFile.isFile() || previewFile.length() == 0L) {
            throw new IOException("Preview video file missing or empty.");
        }
        Intent intent = new Intent(context, PreviewVideoPlayerActivity.class);
        intent.putExtra(PreviewVideoPlayerActivity.EXTRA_VIDEO_PATH, previewFile.getAbsolutePath());
        intent.putExtra(PreviewVideoPlayerActivity.EXTRA_VIDEO_TITLE,
            displayName != null && !displayName.isEmpty() ? displayName : previewFile.getName());
        intent.putExtra(PreviewVideoPlayerActivity.EXTRA_PROJECT_ID, projectId == null ? "" : projectId);
        return intent;
    }

    static Intent buildShareIntent(Context context, File previewFile, String displayName) throws IOException {
        if (previewFile == null || !previewFile.isFile() || previewFile.length() == 0L) {
            throw new IOException("Preview video file missing or empty.");
        }
        String safeTitle = (displayName != null && !displayName.isEmpty()) ? displayName : previewFile.getName();
        Uri contentUri = contentUriForFile(context, previewFile);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(Sample4PreviewGalleryPublisher.MIME_TYPE);
        send.putExtra(Intent.EXTRA_STREAM, contentUri);
        send.putExtra(Intent.EXTRA_TITLE, safeTitle);
        send.putExtra(Intent.EXTRA_SUBJECT, safeTitle);
        send.setClipData(ClipData.newRawUri(safeTitle, contentUri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, "Share Sample 3D Preview");
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return chooser;
    }

    /**
     * Pure-Java helper listing preview MP4 files strictly inside the given project's
     * artifacts/previews/ directory, sorted newest-first.
     */
    static List<File> listProjectPreviewFiles(File previewsDir) {
        if (previewsDir == null || !previewsDir.isDirectory()) {
            return Collections.emptyList();
        }
        File[] raw = previewsDir.listFiles();
        if (raw == null || raw.length == 0) {
            return Collections.emptyList();
        }
        List<File> files = new ArrayList<>();
        for (File f : raw) {
            if (f != null && f.isFile() && f.length() > 0L
                && f.getName().toLowerCase(Locale.ROOT).endsWith(".mp4")
                && !f.getName().contains("..")) {
                files.add(f);
            }
        }
        files.sort((a, b) -> {
            // Prefer explicit numeric timestamp in filename when available; tie-break by lastModified.
            long ta = extractTimestamp(a.getName(), a.lastModified());
            long tb = extractTimestamp(b.getName(), b.lastModified());
            int cmp = Long.compare(tb, ta);
            return cmp != 0 ? cmp : b.getName().compareTo(a.getName());
        });
        return files;
    }

    /** Pure-Java helper extracting versionCode (e.g. 1015 from JARVIS_Preview_V1015_1234.mp4). Returns -1 if unknown. */
    static int extractPreviewVersionCode(String fileName) {
        if (fileName == null || fileName.isEmpty()) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("V(\\d{4})").matcher(fileName);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    private static long extractTimestamp(String name, long fallback) {
        int idx = name.lastIndexOf('_');
        int dot = name.lastIndexOf('.');
        if (idx >= 0 && dot > idx + 1) {
            String candidate = name.substring(idx + 1, dot);
            if (candidate.matches("[0-9]{10,16}")) {
                try {
                    return Long.parseLong(candidate);
                } catch (NumberFormatException ignored) {}
            }
        }
        return fallback;
    }

    /**
     * Recovers the latest verified preview for THIS project ONLY — either from persisted
     * lastSample3DPreview metadata or by scanning artifacts/previews/ without rerendering.
     */
    static JSONObject recoverLatestPreview(ProjectRepository repo, ArtifactVerifier verifier, String projectId) {
        if (repo == null || verifier == null || projectId == null || projectId.trim().isEmpty()) {
            return null;
        }
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        if (artifacts == null) {
            return null;
        }

        // 1. Check persisted metadata first (preserving selectedScenes, galleryPath, etc.).
        JSONObject persisted = artifacts.optJSONObject(PREVIEW_METADATA_KEY);
        if (persisted != null && projectId.equals(persisted.optString("projectId", projectId))) {
            String rel = persisted.optString("relativePath", "");
            File file = rel.startsWith(PREVIEWS_SUBDIR + "/") ? repo.resolveArtifactFile(projectId, rel) : null;
            if (file != null && file.isFile() && file.length() > 0L) {
                String expectedSha = persisted.optString("sha256", "");
                ArtifactVerifier.ArtifactCheckResult check = verifier.verifyFinalMp4Output(file, expectedSha);
                if (check.verified) {
                    JSONObject out = cloneJson(persisted);
                    try {
                        String fname = out.optString("fileName", file.getName());
                        int verCode = out.optInt("previewVersionCode", extractPreviewVersionCode(fname));
                        if (verCode <= 0) verCode = extractPreviewVersionCode(fname);
                        boolean legacy = verCode > 0 && verCode < 1020;
                        out.put("ok", true);
                        out.put("verified", true);
                        out.put("recoveredFromRestart", true);
                        out.put("previewVersionCode", verCode);
                        out.put("isRestoredLegacy", legacy);
                        out.put("isLegacyRenderer", legacy);
                        if (!out.has("engineVersion")) {
                            out.put("engineVersion", verCode > 0 ? ("V" + verCode) : "unknown");
                        }
                        if (!out.has("apkVersion")) {
                            out.put("apkVersion", verCode > 0 ? ("1.0." + verCode) : "unknown");
                        }
                        if (!out.has("rendererVersion")) {
                            out.put("rendererVersion", out.optString("renderMode", legacy ? "LEGACY_PREVIEW" : "unknown"));
                        }
                        if (legacy) {
                            out.put("originLabel", "Restored old V" + verCode + " preview (not V1021)");
                        } else if (!out.has("originLabel")) {
                            out.put("originLabel", verCode == 1021 ? "V1021 preview" : "Restored preview");
                        }
                        out.put("fileSizeBytes", file.length());
                        out.put("durationMs", check.durationMs > 0 ? check.durationMs : out.optLong("durationMs"));
                        out.put("width", check.width > 0 ? check.width : out.optInt("width", Sample4PagePlan.WIDTH));
                        out.put("height", check.height > 0 ? check.height : out.optInt("height", Sample4PagePlan.HEIGHT));
                        out.put("fps", out.optInt("fps", 30));
                        out.put("sha256", check.sha256);
                        out.put("projectId", projectId);
                    } catch (JSONException ignored) {}
                    return out;
                }
            }
        }

        // 2. Disk recovery inside THIS project's artifacts/previews/ directory only.
        File previewsDir = repo.resolveArtifactFile(projectId, PREVIEWS_SUBDIR);
        List<File> candidates = listProjectPreviewFiles(previewsDir);
        if (candidates.isEmpty()) {
            return null;
        }
        for (File candidate : candidates) {
            try {
                String sha = ProjectRepository.computeSha256Hex(candidate);
                ArtifactVerifier.ArtifactCheckResult check = verifier.verifyFinalMp4Output(candidate, sha);
                if (!check.verified) continue;
                int verCode = extractPreviewVersionCode(candidate.getName());
                boolean legacy = verCode > 0 && verCode < 1021;
                String verLabel = verCode > 0 ? ("V" + verCode) : "older";
                JSONObject recovered = new JSONObject();
                recovered.put("ok", true);
                recovered.put("nonDestructive", true);
                recovered.put("recoveredFromDisk", true);
                recovered.put("projectId", projectId);
                recovered.put("fileName", candidate.getName());
                recovered.put("relativePath", PREVIEWS_SUBDIR + "/" + candidate.getName());
                recovered.put("sha256", sha);
                recovered.put("fileSizeBytes", candidate.length());
                recovered.put("durationMs", check.durationMs);
                recovered.put("width", check.width);
                recovered.put("height", check.height);
                recovered.put("fps", 30);
                recovered.put("verified", true);
                recovered.put("galleryVerified", false);
                recovered.put("galleryPath", "");
                recovered.put("galleryUri", "");
                recovered.put("previewVersionCode", verCode);
                recovered.put("engineVersion", verCode > 0 ? ("V" + verCode) : "unknown");
                recovered.put("apkVersion", verCode > 0 ? ("1.0." + verCode) : "unknown");
                recovered.put("isRestoredLegacy", legacy || verCode <= 0);
                recovered.put("isLegacyRenderer", legacy || verCode <= 0);
                recovered.put("rendererVersion", verCode == 1021 ? Sample4PagePlan.MODE : "LEGACY_PREVIEW_" + verLabel);
                recovered.put("renderMode", verCode == 1021 ? Sample4PagePlan.MODE : "LEGACY_PREVIEW_" + verLabel);
                recovered.put("originLabel", (legacy || verCode <= 0)
                    ? ("Restored old " + verLabel + " preview (not V1021)")
                    : "Recovered V1021 preview from disk");
                recovered.put("selectedScenes", new JSONArray());
                recovered.put("detail", "Recovered existing " + verLabel + " preview video from disk: "
                    + candidate.getName() + ((legacy || verCode <= 0) ? " (NOT a V1021 render)." : " (no rerender performed)."));
                persistPreviewMetadata(repo, projectId, recovered);
                return recovered;
            } catch (Exception ignored) {
                // Skip unreadable/corrupt candidate and try next newest.
            }
        }
        return null;
    }

    /** Resolves and verifies the requested (or latest) preview MP4 strictly scoped to projectId. */
    static File resolveVerifiedPreviewFile(ProjectRepository repo, ArtifactVerifier verifier,
                                           String projectId, String optionalFileName) throws IOException {
        if (optionalFileName != null && !optionalFileName.trim().isEmpty()) {
            String safeName = optionalFileName.trim();
            if (!Sample4PreviewGalleryPublisher.isValidPreviewFileName(safeName)) {
                throw new IOException("Invalid preview filename requested.");
            }
            File f = repo.resolveArtifactFile(projectId, PREVIEWS_SUBDIR + "/" + safeName);
            if (f == null || !f.isFile() || f.length() == 0L) {
                throw new IOException("Preview file not found in this project: " + safeName);
            }
            return f;
        }
        JSONObject latest = recoverLatestPreview(repo, verifier, projectId);
        if (latest == null) {
            throw new IOException("No verified preview video found for this project.");
        }
        File f = repo.resolveArtifactFile(projectId, latest.optString("relativePath", ""));
        if (f == null || !f.isFile() || f.length() == 0L) {
            throw new IOException("Preview video file missing from storage.");
        }
        return f;
    }

    /** Persists preview metadata under isolated key ONLY — never touches main project render state. */
    static boolean persistPreviewMetadata(ProjectRepository repo, String projectId, JSONObject previewJson) {
        if (repo == null || projectId == null || previewJson == null) return false;
        try {
            JSONObject safe = cloneJson(previewJson);
            safe.put("projectId", projectId);
            safe.put("persistedAtMs", System.currentTimeMillis());
            return repo.updateWorkflowArtifacts(projectId, data -> {
                data.put(PREVIEW_METADATA_KEY, safe);
            });
        } catch (JSONException e) {
            return false;
        }
    }

    /** Updates Gallery export fields inside lastSample3DPreview only. */
    static void persistGalleryResult(ProjectRepository repo, String projectId,
                                     String fileName, Sample4PreviewGalleryPublisher.PublishResult pub) {
        if (repo == null || projectId == null || pub == null) return;
        repo.updateWorkflowArtifacts(projectId, data -> {
            JSONObject cur = data.optJSONObject(PREVIEW_METADATA_KEY);
            if (cur == null) {
                cur = new JSONObject();
                cur.put("projectId", projectId);
                cur.put("fileName", fileName);
                cur.put("relativePath", PREVIEWS_SUBDIR + "/" + fileName);
            }
            cur.put("galleryUri", pub.uri);
            cur.put("galleryPath", pub.relativePath);
            cur.put("galleryVerified", true);
            cur.put("galleryReusedExisting", pub.reusedExisting);
            cur.put("gallerySizeBytes", pub.sizeBytes);
            cur.put("galleryDurationMs", pub.durationMs);
            cur.put("galleryWidth", pub.width);
            cur.put("galleryHeight", pub.height);
            cur.put("galleryError", "");
            data.put(PREVIEW_METADATA_KEY, cur);
        });
    }

    private static JSONObject cloneJson(JSONObject src) {
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }
}
