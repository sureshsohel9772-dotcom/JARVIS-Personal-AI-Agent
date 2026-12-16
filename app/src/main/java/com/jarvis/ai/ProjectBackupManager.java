package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.ProjectRepository.SaveVerificationReport;
import com.jarvis.ai.ProjectRepository.YouTubeProject;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Exports and restores self-contained, SHA-256-verified project backup ZIP bundles
 * (project metadata, Hindi script, voice-over audio, workflow prompts, images, clips, final MP4).
 * Never reports backup or restore success unless every entry passes byte-level SHA-256 verification.
 */
public class ProjectBackupManager {

    public static final String MANIFEST_FILE_NAME = "backup_manifest.json";
    public static final String TASK_RECOVERY_SNAPSHOT_FILE = "task_recovery_snapshot.json";
    public static final int FORMAT_VERSION = 1;
    private static final int BUFFER_SIZE = 8192;
    private static final long MAX_ENTRY_BYTES = 256L * 1024L * 1024L;
    private static final long MAX_TOTAL_RESTORE_BYTES = 512L * 1024L * 1024L;

    public static final class BackupResult {
        public final boolean ok;
        public final boolean verified;
        public final String code;
        public final String detail;
        public final String projectId;
        public final String title;
        public final int fileCount;
        public final long totalBytes;
        public final String manifestSha256;
        public final ProjectResult restoredProjectResult;

        private BackupResult(
            boolean ok,
            boolean verified,
            String code,
            String detail,
            String projectId,
            String title,
            int fileCount,
            long totalBytes,
            String manifestSha256,
            ProjectResult restoredProjectResult
        ) {
            this.ok = ok;
            this.verified = verified;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.projectId = projectId != null ? projectId : "";
            this.title = title != null ? title : "";
            this.fileCount = fileCount;
            this.totalBytes = totalBytes;
            this.manifestSha256 = manifestSha256 != null ? manifestSha256 : "";
            this.restoredProjectResult = restoredProjectResult;
        }

        public static BackupResult success(
            String code,
            String detail,
            String projectId,
            String title,
            int fileCount,
            long totalBytes,
            String manifestSha256,
            ProjectResult restoredProjectResult
        ) {
            return new BackupResult(
                true, true, code, detail, projectId, title, fileCount, totalBytes, manifestSha256, restoredProjectResult
            );
        }

        public static BackupResult error(String code, String detail) {
            return new BackupResult(false, false, code, detail, "", "", 0, 0L, "", null);
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("ok", ok);
                json.put("verified", verified);
                json.put("code", code);
                json.put("detail", detail);
                json.put("projectId", projectId);
                json.put("title", title);
                json.put("fileCount", fileCount);
                json.put("totalBytes", totalBytes);
                json.put("manifestSha256", manifestSha256);
                if (restoredProjectResult != null && restoredProjectResult.project != null) {
                    json.put("project", restoredProjectResult.project.toJson());
                }
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    public static BackupResult exportProjectBackupToUri(
        Context context,
        ProjectRepository repo,
        String rawProjectId,
        Uri destUri
    ) {
        return exportProjectBackupToUri(context, repo, rawProjectId, destUri, null);
    }

    public static BackupResult exportProjectBackupToUri(
        Context context,
        ProjectRepository repo,
        String rawProjectId,
        Uri destUri,
        TaskModels.TaskSnapshot taskSnapshot
    ) {
        if (context == null || repo == null || destUri == null) {
            return BackupResult.error("INVALID_ARGUMENT", "Valid context, repository, and destination URI required.");
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return BackupResult.error("STORAGE_ERROR", "ContentResolver unavailable.");
        }

        File cacheDir = new File(context.getCacheDir(), "jarvis_backup_staging");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return BackupResult.error("STORAGE_ERROR", "Could not create temporary backup cache directory.");
        }
        File tempZip = new File(cacheDir, "export_" + UUID.randomUUID().toString().replace("-", "") + ".zip");
        try {
            BackupResult stagedExport = exportProjectBackupToFile(repo, rawProjectId, tempZip, taskSnapshot);
            if (!stagedExport.ok || !stagedExport.verified) {
                return stagedExport;
            }

            try (InputStream in = new BufferedInputStream(new FileInputStream(tempZip));
                 OutputStream out = resolver.openOutputStream(destUri, "w")) {
                if (out == null) {
                    return BackupResult.error("EXPORT_WRITE_FAILED", "Could not open destination backup document for writing.");
                }
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }

            // Re-open SAF destination URI and strictly verify the written backup ZIP end-to-end
            try (InputStream verifyIn = resolver.openInputStream(destUri)) {
                if (verifyIn == null) {
                    return BackupResult.error("EXPORT_VERIFICATION_FAILED", "Could not re-open exported backup URI for verification.");
                }
                BackupResult uriVerified = verifyBackupZipStream(verifyIn);
                if (!uriVerified.ok || !uriVerified.verified) {
                    return BackupResult.error(
                        "EXPORT_VERIFICATION_FAILED",
                        "Written backup document failed verification: " + uriVerified.detail
                    );
                }
                return BackupResult.success(
                    "BACKUP_EXPORTED_VERIFIED",
                    "Backup exported & SHA-256 verified (" + uriVerified.fileCount + " files, "
                        + uriVerified.totalBytes + " bytes).",
                    uriVerified.projectId,
                    uriVerified.title,
                    uriVerified.fileCount,
                    uriVerified.totalBytes,
                    uriVerified.manifestSha256,
                    null
                );
            }
        } catch (IOException | SecurityException e) {
            return BackupResult.error("EXPORT_FAILED", "Failed to write verified backup: " + e.getMessage());
        } finally {
            if (tempZip.exists()) {
                tempZip.delete();
            }
        }
    }

    public static BackupResult exportProjectBackupToFile(
        ProjectRepository repo,
        String rawProjectId,
        File destZipFile
    ) {
        return exportProjectBackupToFile(repo, rawProjectId, destZipFile, null);
    }

    public static BackupResult exportProjectBackupToFile(
        ProjectRepository repo,
        String rawProjectId,
        File destZipFile,
        TaskModels.TaskSnapshot taskSnapshot
    ) {
        if (repo == null || destZipFile == null) {
            return BackupResult.error("INVALID_ARGUMENT", "Repository and destination file are required.");
        }
        String projectId = ProjectRepository.normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return BackupResult.error("INVALID_PROJECT_ID", "Invalid project ID.");
        }

        ProjectResult loaded = repo.loadProject(projectId);
        if (!loaded.ok || loaded.project == null) {
            return BackupResult.error("PROJECT_NOT_FOUND", "Cannot export: project not found or metadata corrupt.");
        }

        SaveVerificationReport report = repo.verifyProjectFullIntegrity(projectId);
        if (!report.metadataValid || !report.projectIdMatches || !report.scriptMatches
            || (report.audioExpected && !report.audioVerified) || !report.artifactsValid) {
            return BackupResult.error(
                "SOURCE_VERIFICATION_FAILED",
                "Cannot export corrupted project data: " + report.detail
            );
        }

        File projectDir = repo.getProjectDirectoryForBackup(projectId);
        if (projectDir == null || !projectDir.isDirectory()) {
            return BackupResult.error("PROJECT_NOT_FOUND", "Project directory does not exist.");
        }

        if (taskSnapshot != null) {
            writeProjectTaskRecoverySnapshot(projectDir, projectId, taskSnapshot);
        }

        File parent = destZipFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return BackupResult.error("STORAGE_ERROR", "Unable to create backup destination directory.");
        }

        File tmpZip = new File(destZipFile.getParentFile(), destZipFile.getName() + ".tmp");
        if (tmpZip.exists()) {
            tmpZip.delete();
        }

        try {
            List<FileEntrySpec> files = collectExportableFiles(projectDir);
            if (files.isEmpty()) {
                return BackupResult.error("EMPTY_PROJECT", "No verifiable project files found to back up.");
            }

            JSONArray entriesJson = new JSONArray();
            long totalBytes = 0L;
            StringBuilder canonicalDigestInput = new StringBuilder();
            for (FileEntrySpec spec : files) {
                totalBytes += spec.sizeBytes;
                JSONObject e = new JSONObject();
                e.put("path", spec.relativePath);
                e.put("sizeBytes", spec.sizeBytes);
                e.put("sha256", spec.sha256);
                entriesJson.put(e);
                canonicalDigestInput.append(spec.relativePath)
                    .append('|')
                    .append(spec.sizeBytes)
                    .append('|')
                    .append(spec.sha256)
                    .append('\n');
            }
            String manifestDigest = ProjectRepository.computeSha256Hex(
                canonicalDigestInput.toString().getBytes(StandardCharsets.UTF_8)
            );

            long now = System.currentTimeMillis();
            JSONObject manifest = new JSONObject();
            manifest.put("formatVersion", FORMAT_VERSION);
            manifest.put("projectId", loaded.project.projectId);
            manifest.put("title", loaded.project.title);
            manifest.put("createdAtMs", now);
            manifest.put("createdAtIso", ProjectRepository.toIsoUtc(now));
            manifest.put("fileCount", files.size());
            manifest.put("totalBytes", totalBytes);
            manifest.put("entriesDigestSha256", manifestDigest);
            manifest.put("entries", entriesJson);

            byte[] manifestBytes = manifest.toString(2).getBytes(StandardCharsets.UTF_8);

            try (FileOutputStream fos = new FileOutputStream(tmpZip);
                 BufferedOutputStream bos = new BufferedOutputStream(fos);
                 ZipOutputStream zos = new ZipOutputStream(bos)) {
                writeZipEntry(zos, MANIFEST_FILE_NAME, manifestBytes);
                for (FileEntrySpec spec : files) {
                    writeFileZipEntry(zos, spec.relativePath, spec.file);
                }
                zos.finish();
                bos.flush();
                fos.getFD().sync();
            }

            BackupResult verifiedTmp = verifyBackupZipFile(tmpZip);
            if (!verifiedTmp.ok || !verifiedTmp.verified) {
                tmpZip.delete();
                return BackupResult.error(
                    "BACKUP_VERIFICATION_FAILED",
                    "Created backup ZIP failed integrity check: " + verifiedTmp.detail
                );
            }

            if (destZipFile.exists()) {
                File oldBackup = new File(destZipFile.getParentFile(), destZipFile.getName() + ".old");
                if (oldBackup.exists()) oldBackup.delete();
                if (!destZipFile.renameTo(oldBackup)) {
                    destZipFile.delete();
                }
                if (!tmpZip.renameTo(destZipFile)) {
                    if (oldBackup.exists()) oldBackup.renameTo(destZipFile);
                    tmpZip.delete();
                    return BackupResult.error("STORAGE_ERROR", "Could not finalize backup ZIP file.");
                }
                if (oldBackup.exists()) oldBackup.delete();
            } else if (!tmpZip.renameTo(destZipFile)) {
                tmpZip.delete();
                return BackupResult.error("STORAGE_ERROR", "Could not finalize backup ZIP file.");
            }

            BackupResult finalCheck = verifyBackupZipFile(destZipFile);
            if (!finalCheck.ok || !finalCheck.verified) {
                return BackupResult.error("BACKUP_VERIFICATION_FAILED", finalCheck.detail);
            }
            return BackupResult.success(
                "BACKUP_EXPORTED_VERIFIED",
                "Backup exported & verified (" + finalCheck.fileCount + " files, " + finalCheck.totalBytes + " bytes).",
                finalCheck.projectId,
                finalCheck.title,
                finalCheck.fileCount,
                finalCheck.totalBytes,
                finalCheck.manifestSha256,
                null
            );
        } catch (IOException | JSONException | SecurityException e) {
            if (tmpZip.exists()) {
                tmpZip.delete();
            }
            return BackupResult.error("EXPORT_FAILED", "Backup export error: " + e.getMessage());
        }
    }

    public static BackupResult verifyBackupZipFile(File zipFile) {
        if (zipFile == null || !zipFile.exists() || !zipFile.isFile() || zipFile.length() <= 0L) {
            return BackupResult.error("INVALID_BACKUP", "Backup ZIP file does not exist or is empty.");
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(zipFile))) {
            return verifyBackupZipStream(in);
        } catch (IOException e) {
            return BackupResult.error("INVALID_BACKUP", "Could not read backup ZIP: " + e.getMessage());
        }
    }

    public static BackupResult verifyBackupZipStream(InputStream in) {
        if (in == null) {
            return BackupResult.error("INVALID_BACKUP", "Backup stream is null.");
        }
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in))) {
            String manifestText = null;
            Map<String, EntryHashInfo> actualEntries = new HashMap<>();
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                String safeRel = sanitizeZipRelativePath(entry.getName());
                if (safeRel == null) {
                    return BackupResult.error("INVALID_BACKUP_PATH", "Unsafe path in backup archive.");
                }
                if (MANIFEST_FILE_NAME.equals(safeRel)) {
                    byte[] bytes = readBoundedEntryBytes(zis, 4L * 1024L * 1024L);
                    manifestText = new String(bytes, StandardCharsets.UTF_8);
                } else {
                    EntryHashInfo info = hashBoundedStream(zis, MAX_ENTRY_BYTES);
                    actualEntries.put(safeRel, info);
                }
                zis.closeEntry();
            }
            if (manifestText == null || manifestText.trim().isEmpty()) {
                return BackupResult.error("MISSING_MANIFEST", "Backup archive is missing backup_manifest.json.");
            }
            return verifyManifestAgainstEntries(manifestText, actualEntries);
        } catch (IOException | JSONException e) {
            return BackupResult.error("CORRUPT_BACKUP", "Backup archive is corrupted or unreadable: " + e.getMessage());
        }
    }

    public static BackupResult restoreProjectBackupFromUri(
        Context context,
        ProjectRepository repo,
        Uri sourceUri
    ) {
        if (context == null || repo == null || sourceUri == null) {
            return BackupResult.error("INVALID_ARGUMENT", "Valid context, repository, and backup URI required.");
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return BackupResult.error("STORAGE_ERROR", "ContentResolver unavailable.");
        }
        File cacheDir = new File(context.getCacheDir(), "jarvis_restore_staging");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return BackupResult.error("STORAGE_ERROR", "Could not create restore staging directory.");
        }
        File tempZip = new File(cacheDir, "import_" + UUID.randomUUID().toString().replace("-", "") + ".zip");
        try {
            try (InputStream in = resolver.openInputStream(sourceUri);
                 FileOutputStream out = new FileOutputStream(tempZip)) {
                if (in == null) {
                    return BackupResult.error("BACKUP_READ_FAILED", "Could not open selected backup file.");
                }
                byte[] buffer = new byte[BUFFER_SIZE];
                long total = 0L;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_TOTAL_RESTORE_BYTES) {
                        return BackupResult.error("BACKUP_TOO_LARGE", "Backup archive exceeds size limit.");
                    }
                    out.write(buffer, 0, read);
                }
                out.getFD().sync();
            }
            return restoreProjectBackupFromFile(repo, cacheDir, tempZip, null);
        } catch (IOException | SecurityException e) {
            return BackupResult.error("RESTORE_FAILED", "Could not read selected backup archive: " + e.getMessage());
        } finally {
            if (tempZip.exists()) {
                tempZip.delete();
            }
        }
    }

    public static BackupResult restoreProjectBackupFromFile(
        ProjectRepository repo,
        File stagingParentDir,
        File sourceZipFile,
        String targetProjectIdOverride
    ) {
        if (repo == null || stagingParentDir == null || sourceZipFile == null) {
            return BackupResult.error("INVALID_ARGUMENT", "Repository, staging directory, and source ZIP required.");
        }
        if (!sourceZipFile.exists() || !sourceZipFile.isFile() || sourceZipFile.length() <= 0L) {
            return BackupResult.error("INVALID_BACKUP", "Selected backup ZIP does not exist or is empty.");
        }

        File workDir = new File(stagingParentDir, "stage_" + UUID.randomUUID().toString().replace("-", ""));
        File contentDir = new File(workDir, "project_content");
        if (!contentDir.mkdirs()) {
            return BackupResult.error("STORAGE_ERROR", "Unable to create restore staging directory.");
        }

        try {
            String manifestText = null;
            Map<String, EntryHashInfo> stagedEntries = new HashMap<>();
            long cumulativeBytes = 0L;

            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(sourceZipFile)))) {
                String contentCanonical = contentDir.getCanonicalPath();
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.isDirectory()) {
                        zis.closeEntry();
                        continue;
                    }
                    String safeRel = sanitizeZipRelativePath(entry.getName());
                    if (safeRel == null) {
                        return BackupResult.error("INVALID_BACKUP_PATH", "Rejected unsafe path in backup archive.");
                    }
                    if (MANIFEST_FILE_NAME.equals(safeRel)) {
                        byte[] bytes = readBoundedEntryBytes(zis, 4L * 1024L * 1024L);
                        manifestText = new String(bytes, StandardCharsets.UTF_8);
                    } else {
                        File outFile = new File(contentDir, safeRel);
                        String outCanonical = outFile.getCanonicalPath();
                        if (!outCanonical.startsWith(contentCanonical + File.separator)) {
                            return BackupResult.error("INVALID_BACKUP_PATH", "Zip entry escaped staging directory.");
                        }
                        File outParent = outFile.getParentFile();
                        if (outParent != null && !outParent.exists() && !outParent.mkdirs()) {
                            return BackupResult.error("STORAGE_ERROR", "Could not create staged directory.");
                        }
                        EntryHashInfo info = writeBoundedStreamAndHash(zis, outFile, MAX_ENTRY_BYTES);
                        cumulativeBytes += info.sizeBytes;
                        if (cumulativeBytes > MAX_TOTAL_RESTORE_BYTES) {
                            return BackupResult.error("BACKUP_TOO_LARGE", "Extracted backup exceeds total size limit.");
                        }
                        stagedEntries.put(safeRel, info);
                    }
                    zis.closeEntry();
                }
            }

            if (manifestText == null || manifestText.trim().isEmpty()) {
                return BackupResult.error("MISSING_MANIFEST", "Backup archive is missing backup_manifest.json.");
            }

            BackupResult manifestVerification = verifyManifestAgainstEntries(manifestText, stagedEntries);
            if (!manifestVerification.ok || !manifestVerification.verified) {
                return manifestVerification;
            }

            // Additional check: parse staged project.json, verify scriptSha256 and voiceOverSha256
            File stagedProjectJson = new File(contentDir, "project.json");
            if (!stagedProjectJson.exists() || stagedProjectJson.length() <= 0L) {
                return BackupResult.error("MISSING_PROJECT_METADATA", "Backup archive is missing project.json.");
            }
            JSONObject projectJson = new JSONObject(new String(readFileBytes(stagedProjectJson), StandardCharsets.UTF_8));
            String resolvedProjectId = ProjectRepository.normalizeProjectId(
                targetProjectIdOverride != null && !targetProjectIdOverride.trim().isEmpty()
                    ? targetProjectIdOverride
                    : projectJson.optString("projectId", manifestVerification.projectId)
            );
            if (resolvedProjectId == null) {
                return BackupResult.error("INVALID_PROJECT_ID", "Backup contains invalid projectId.");
            }
            if (targetProjectIdOverride != null && !targetProjectIdOverride.trim().isEmpty()) {
                projectJson.put("projectId", resolvedProjectId);
                try (FileOutputStream out = new FileOutputStream(stagedProjectJson)) {
                    out.write(projectJson.toString(2).getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
            }

            YouTubeProject stagedProject = YouTubeProject.fromJson(projectJson);
            if (stagedProject == null) {
                return BackupResult.error("CORRUPT_METADATA", "Restored project.json could not be parsed.");
            }
            String storedScriptSha = projectJson.optString("scriptSha256", "").trim();
            if (!storedScriptSha.isEmpty()) {
                String actualScriptSha = ProjectRepository.computeSha256Hex(
                    stagedProject.originalScript.getBytes(StandardCharsets.UTF_8)
                );
                if (!storedScriptSha.equalsIgnoreCase(actualScriptSha)) {
                    return BackupResult.error("SCRIPT_SHA256_MISMATCH", "Backup Hindi script SHA-256 verification failed.");
                }
            }
            if (!stagedProject.voiceOverRelativePath.isEmpty() && !stagedProject.voiceOverSha256.isEmpty()) {
                File stagedAudio = new File(contentDir, stagedProject.voiceOverRelativePath);
                if (!stagedAudio.exists() || stagedAudio.length() <= 0L) {
                    return BackupResult.error("MISSING_AUDIO", "Backup is missing expected voice-over file.");
                }
                String audioSha = ProjectRepository.computeSha256Hex(stagedAudio);
                if (!stagedProject.voiceOverSha256.equalsIgnoreCase(audioSha)) {
                    return BackupResult.error("AUDIO_SHA256_MISMATCH", "Backup voice-over audio SHA-256 verification failed.");
                }
            }

            ProjectResult promoted = repo.promoteVerifiedStagingDirectory(resolvedProjectId, contentDir);
            if (!promoted.ok || promoted.project == null) {
                return BackupResult.error("RESTORE_PROMOTE_FAILED", promoted.detail);
            }

            return BackupResult.success(
                "BACKUP_RESTORED_VERIFIED",
                "Project restored & all files SHA-256 verified (" + manifestVerification.fileCount + " files).",
                promoted.project.projectId,
                promoted.project.title,
                manifestVerification.fileCount,
                manifestVerification.totalBytes,
                manifestVerification.manifestSha256,
                promoted
            );
        } catch (IOException | JSONException | SecurityException e) {
            return BackupResult.error("RESTORE_FAILED", "Backup restore aborted cleanly: " + e.getMessage());
        } finally {
            ProjectRepository.deleteDirectoryRecursive(workDir);
        }
    }

    private static BackupResult verifyManifestAgainstEntries(
        String manifestText,
        Map<String, EntryHashInfo> actualEntries
    ) throws JSONException {
        JSONObject manifest = new JSONObject(manifestText);
        int version = manifest.optInt("formatVersion", 0);
        if (version != FORMAT_VERSION) {
            return BackupResult.error("UNSUPPORTED_BACKUP_VERSION", "Unsupported backup format version: " + version);
        }
        String projectId = ProjectRepository.normalizeProjectId(manifest.optString("projectId", ""));
        if (projectId == null) {
            return BackupResult.error("INVALID_PROJECT_ID", "Backup manifest has invalid projectId.");
        }
        String title = manifest.optString("title", "Restored YouTube Project");
        JSONArray entries = manifest.optJSONArray("entries");
        if (entries == null || entries.length() == 0) {
            return BackupResult.error("EMPTY_MANIFEST", "Backup manifest contains no file entries.");
        }

        StringBuilder canonicalDigestInput = new StringBuilder();
        long totalBytes = 0L;
        boolean hasProjectJson = false;
        List<FileCheckRow> rows = new ArrayList<>();

        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = entries.optJSONObject(i);
            if (item == null) {
                return BackupResult.error("CORRUPT_MANIFEST", "Manifest contains invalid entry.");
            }
            String path = sanitizeZipRelativePath(item.optString("path", ""));
            long expectedSize = item.optLong("sizeBytes", -1L);
            String expectedSha = item.optString("sha256", "").trim();
            if (path == null || expectedSize < 0L || expectedSha.isEmpty()) {
                return BackupResult.error("CORRUPT_MANIFEST", "Manifest entry missing path, size, or sha256.");
            }
            if ("project.json".equals(path)) {
                hasProjectJson = true;
            }
            EntryHashInfo actual = actualEntries.get(path);
            if (actual == null) {
                return BackupResult.error("MISSING_BACKUP_FILE", "Backup archive is missing file: " + path);
            }
            if (actual.sizeBytes != expectedSize) {
                return BackupResult.error(
                    "BACKUP_SIZE_MISMATCH",
                    "Size mismatch in backup for " + path + " (expected " + expectedSize + ", actual " + actual.sizeBytes + ")."
                );
            }
            if (!expectedSha.equalsIgnoreCase(actual.sha256)) {
                return BackupResult.error(
                    "BACKUP_CHECKSUM_MISMATCH",
                    "SHA-256 verification failed for backup file: " + path
                );
            }
            totalBytes += expectedSize;
            rows.add(new FileCheckRow(path, expectedSize, expectedSha.toLowerCase(Locale.ROOT)));
        }

        if (!hasProjectJson) {
            return BackupResult.error("MISSING_PROJECT_METADATA", "Backup manifest does not include project.json.");
        }

        Collections.sort(rows, new Comparator<FileCheckRow>() {
            @Override
            public int compare(FileCheckRow a, FileCheckRow b) {
                return a.path.compareTo(b.path);
            }
        });
        for (FileCheckRow row : rows) {
            canonicalDigestInput.append(row.path)
                .append('|')
                .append(row.sizeBytes)
                .append('|')
                .append(row.sha256)
                .append('\n');
        }
        String computedDigest = ProjectRepository.computeSha256Hex(
            canonicalDigestInput.toString().getBytes(StandardCharsets.UTF_8)
        );
        String expectedDigest = manifest.optString("entriesDigestSha256", "").trim();
        if (!expectedDigest.isEmpty() && !expectedDigest.equalsIgnoreCase(computedDigest)) {
            return BackupResult.error("MANIFEST_DIGEST_MISMATCH", "Backup manifest digest verification failed.");
        }

        return BackupResult.success(
            "BACKUP_VERIFIED",
            "Backup archive verified (" + rows.size() + " files).",
            projectId,
            title,
            rows.size(),
            totalBytes,
            computedDigest,
            null
        );
    }

    private static List<FileEntrySpec> collectExportableFiles(File projectDir) throws IOException {
        List<FileEntrySpec> list = new ArrayList<>();
        String rootCanonical = projectDir.getCanonicalPath();
        collectRecursive(projectDir, rootCanonical, list);
        Collections.sort(list, new Comparator<FileEntrySpec>() {
            @Override
            public int compare(FileEntrySpec a, FileEntrySpec b) {
                return a.relativePath.compareTo(b.relativePath);
            }
        });
        return list;
    }

    private static void collectRecursive(File dir, String rootCanonical, List<FileEntrySpec> out) throws IOException {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = child.getName();
            if (name.endsWith(".tmp") || name.endsWith(".bak") || name.endsWith(".old") || name.endsWith(".restore_bak")) {
                continue;
            }
            if (child.isDirectory()) {
                collectRecursive(child, rootCanonical, out);
            } else if (child.isFile()) {
                String canonical = child.getCanonicalPath();
                if (!canonical.startsWith(rootCanonical + File.separator)) {
                    continue;
                }
                String rel = canonical.substring(rootCanonical.length() + 1).replace(File.separatorChar, '/');
                if ("project.json".equals(rel)
                    || "workflow_artifacts.json".equals(rel)
                    || "voiceover_original.audio".equals(rel)
                    || TASK_RECOVERY_SNAPSHOT_FILE.equals(rel)
                    || rel.startsWith("artifacts/")) {
                    long size = child.length();
                    String sha = ProjectRepository.computeSha256Hex(child);
                    out.add(new FileEntrySpec(rel, child, size, sha));
                }
            }
        }
    }

    public static boolean writeProjectTaskRecoverySnapshot(
        File projectDir,
        String projectId,
        TaskModels.TaskSnapshot snapshot
    ) {
        if (projectDir == null || !projectDir.isDirectory() || snapshot == null) {
            return false;
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("formatVersion", FORMAT_VERSION);
            payload.put("projectId", projectId != null ? projectId : "");
            payload.put("savedAtMs", System.currentTimeMillis());
            payload.put("snapshot", snapshot.toJson());
            byte[] bytes = payload.toString(2).getBytes(StandardCharsets.UTF_8);
            File dest = new File(projectDir, TASK_RECOVERY_SNAPSHOT_FILE);
            File tmp = new File(projectDir, TASK_RECOVERY_SNAPSHOT_FILE + ".tmp");
            if (tmp.exists()) tmp.delete();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (dest.exists() && !dest.delete()) {
                // fallback overwrite directly if rename blocked
            }
            if (!tmp.renameTo(dest)) {
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    out.write(bytes);
                    out.getFD().sync();
                }
                tmp.delete();
            }
            return true;
        } catch (IOException | JSONException | SecurityException ignored) {
            return false;
        }
    }

    public static JSONObject readProjectTaskRecoverySnapshot(File projectDir) {
        if (projectDir == null || !projectDir.isDirectory()) {
            return null;
        }
        File file = new File(projectDir, TASK_RECOVERY_SNAPSHOT_FILE);
        if (!file.exists() || !file.isFile() || file.length() <= 0L) {
            return null;
        }
        try {
            return new JSONObject(new String(readFileBytes(file), StandardCharsets.UTF_8));
        } catch (IOException | JSONException ignored) {
            return null;
        }
    }

    private static void writeZipEntry(ZipOutputStream zos, String relPath, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(relPath);
        zos.putNextEntry(entry);
        zos.write(bytes);
        zos.closeEntry();
    }

    private static void writeFileZipEntry(ZipOutputStream zos, String relPath, File file) throws IOException {
        ZipEntry entry = new ZipEntry(relPath);
        zos.putNextEntry(entry);
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                zos.write(buffer, 0, read);
            }
        }
        zos.closeEntry();
    }

    private static String sanitizeZipRelativePath(String rawName) {
        if (rawName == null) {
            return null;
        }
        String clean = rawName.replace('\\', '/').trim();
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        if (clean.isEmpty() || clean.contains("..") || clean.contains("\0")) {
            return null;
        }
        return clean;
    }

    private static byte[] readBoundedEntryBytes(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0L;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Manifest entry exceeds max size.");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static EntryHashInfo hashBoundedStream(InputStream in, long maxBytes) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0L;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Backup entry exceeds max size.");
            }
            digest.update(buffer, 0, read);
        }
        return new EntryHashInfo(total, bytesToHex(digest.digest()));
    }

    private static EntryHashInfo writeBoundedStreamAndHash(
        InputStream in,
        File destFile,
        long maxBytes
    ) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0L;
        try (FileOutputStream out = new FileOutputStream(destFile)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Backup entry exceeds max size.");
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
            out.getFD().sync();
        }
        return new EntryHashInfo(total, bytesToHex(digest.digest()));
    }

    private static byte[] readFileBytes(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return out.toByteArray();
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static final class FileEntrySpec {
        final String relativePath;
        final File file;
        final long sizeBytes;
        final String sha256;

        FileEntrySpec(String relativePath, File file, long sizeBytes, String sha256) {
            this.relativePath = relativePath;
            this.file = file;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
        }
    }

    private static final class EntryHashInfo {
        final long sizeBytes;
        final String sha256;

        EntryHashInfo(long sizeBytes, String sha256) {
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
        }
    }

    private static final class FileCheckRow {
        final String path;
        final long sizeBytes;
        final String sha256;

        FileCheckRow(String path, long sizeBytes, String sha256) {
            this.path = path;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
        }
    }
}
