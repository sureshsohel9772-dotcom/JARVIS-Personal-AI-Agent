package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Thread-safe repository storing user-provided YouTube projects, Hindi scripts, original
 * voice-over audio, workflow artifacts, and redundant verified backups (.bak) in app-private storage.
 * Never alters or replaces the user's original Hindi script or voice-over audio with AI content,
 * and never deletes previously verified files before a replacement is written and verified.
 */
public class ProjectRepository {

    public static final String DEFAULT_PROJECT_ID = "default_youtube_project";
    public static final int MAX_AUDIO_BYTES = 50 * 1024 * 1024;
    private static final int BUFFER_SIZE = 8192;

    private static final String PROJECTS_DIR_NAME = "jarvis_projects";
    private static final String PROJECT_JSON_NAME = "project.json";
    private static final String WORKFLOW_JSON_NAME = "workflow_artifacts.json";
    private static final String VOICE_OVER_FILE_NAME = "voiceover_original.audio";
    private static final String REPO_STATE_JSON_NAME = "repository_state.json";
    private static final String BACKUP_SUFFIX = ".bak";
    private static final String TEMP_SUFFIX = ".tmp";

    private final File rootDir;
    private final Object lock = new Object();

    public ProjectRepository(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        Context appContext = context.getApplicationContext();
        this.rootDir = new File(appContext.getFilesDir(), PROJECTS_DIR_NAME);
    }

    public ProjectRepository(File rootDirectory) {
        if (rootDirectory == null) {
            throw new IllegalArgumentException("Root directory is required.");
        }
        this.rootDir = rootDirectory;
    }

    public static final class YouTubeProject {
        public final String projectId;
        public final String title;
        public final String originalScript;
        public final String scriptSha256;
        public final String voiceOverFileName;
        public final String voiceOverMimeType;
        public final String voiceOverRelativePath;
        public final long voiceOverSizeBytes;
        public final String voiceOverSha256;
        public final String savedAtIso;
        public final long createdAtMs;
        public final long updatedAtMs;

        public YouTubeProject(
            String projectId,
            String title,
            String originalScript,
            String voiceOverFileName,
            String voiceOverMimeType,
            String voiceOverRelativePath,
            long voiceOverSizeBytes,
            String voiceOverSha256,
            String savedAtIso,
            long updatedAtMs
        ) {
            this(
                projectId,
                title,
                originalScript,
                computeSha256Hex((originalScript != null ? originalScript : "").getBytes(StandardCharsets.UTF_8)),
                voiceOverFileName,
                voiceOverMimeType,
                voiceOverRelativePath,
                voiceOverSizeBytes,
                voiceOverSha256,
                savedAtIso,
                updatedAtMs,
                updatedAtMs
            );
        }

        public YouTubeProject(
            String projectId,
            String title,
            String originalScript,
            String scriptSha256,
            String voiceOverFileName,
            String voiceOverMimeType,
            String voiceOverRelativePath,
            long voiceOverSizeBytes,
            String voiceOverSha256,
            String savedAtIso,
            long createdAtMs,
            long updatedAtMs
        ) {
            this.projectId = projectId;
            this.title = title;
            this.originalScript = originalScript != null ? originalScript : "";
            String resolvedScriptSha = (scriptSha256 != null && !scriptSha256.trim().isEmpty())
                ? scriptSha256.trim()
                : computeSha256Hex(this.originalScript.getBytes(StandardCharsets.UTF_8));
            this.scriptSha256 = resolvedScriptSha;
            this.voiceOverFileName = voiceOverFileName != null ? voiceOverFileName : "";
            this.voiceOverMimeType = voiceOverMimeType != null ? voiceOverMimeType : "";
            this.voiceOverRelativePath = voiceOverRelativePath != null ? voiceOverRelativePath : "";
            this.voiceOverSizeBytes = voiceOverSizeBytes;
            this.voiceOverSha256 = voiceOverSha256 != null ? voiceOverSha256 : "";
            this.savedAtIso = savedAtIso != null ? savedAtIso : "";
            this.createdAtMs = createdAtMs > 0L ? createdAtMs : updatedAtMs;
            this.updatedAtMs = updatedAtMs;
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("projectId", projectId);
                json.put("title", title);
                json.put("originalScript", originalScript);
                json.put("scriptSha256", scriptSha256);
                json.put("scriptLengthChars", originalScript.length());
                json.put("voiceOverFileName", voiceOverFileName);
                json.put("voiceOverMimeType", voiceOverMimeType);
                json.put("voiceOverRelativePath", voiceOverRelativePath);
                json.put("voiceOverSizeBytes", voiceOverSizeBytes);
                json.put("voiceOverSha256", voiceOverSha256);
                json.put("savedAtIso", savedAtIso);
                json.put("createdAtMs", createdAtMs);
                json.put("updatedAtMs", updatedAtMs);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static YouTubeProject fromJson(JSONObject json) {
            if (json == null) {
                return null;
            }
            String projectId = json.optString("projectId", "").trim();
            if (projectId.isEmpty()) {
                projectId = DEFAULT_PROJECT_ID;
            }
            String script = json.optString("originalScript", "");
            String scriptSha = json.optString("scriptSha256", "");
            long updated = json.optLong("updatedAtMs", 0L);
            long created = json.optLong("createdAtMs", updated);
            return new YouTubeProject(
                projectId,
                json.optString("title", "My YouTube Project"),
                script,
                scriptSha,
                json.optString("voiceOverFileName", ""),
                json.optString("voiceOverMimeType", "audio/mpeg"),
                json.optString("voiceOverRelativePath", ""),
                json.optLong("voiceOverSizeBytes", 0L),
                json.optString("voiceOverSha256", ""),
                json.optString("savedAtIso", ""),
                created,
                updated
            );
        }
    }

    public static final class AudioVerificationResult {
        public final boolean verified;
        public final String status;
        public final String expectedSha256;
        public final String actualSha256;
        public final long sizeBytes;
        public final String detail;
        public final boolean backupAvailable;

        private AudioVerificationResult(
            boolean verified,
            String status,
            String expectedSha256,
            String actualSha256,
            long sizeBytes,
            String detail,
            boolean backupAvailable
        ) {
            this.verified = verified;
            this.status = status;
            this.expectedSha256 = expectedSha256 != null ? expectedSha256 : "";
            this.actualSha256 = actualSha256 != null ? actualSha256 : "";
            this.sizeBytes = sizeBytes;
            this.detail = detail != null ? detail : "";
            this.backupAvailable = backupAvailable;
        }

        public static AudioVerificationResult verified(String sha256, long sizeBytes) {
            return verified(sha256, sizeBytes, false);
        }

        public static AudioVerificationResult verified(
            String sha256,
            long sizeBytes,
            boolean backupAvailable
        ) {
            return new AudioVerificationResult(
                true,
                "VERIFIED",
                sha256,
                sha256,
                sizeBytes,
                "Voice-over audio SHA-256 verified.",
                backupAvailable
            );
        }

        public static AudioVerificationResult failed(
            String status,
            String expectedSha256,
            String actualSha256,
            long sizeBytes,
            String detail
        ) {
            return failed(status, expectedSha256, actualSha256, sizeBytes, detail, false);
        }

        public static AudioVerificationResult failed(
            String status,
            String expectedSha256,
            String actualSha256,
            long sizeBytes,
            String detail,
            boolean backupAvailable
        ) {
            return new AudioVerificationResult(
                false,
                status,
                expectedSha256,
                actualSha256,
                sizeBytes,
                detail,
                backupAvailable
            );
        }
    }

    public static final class SaveVerificationReport {
        public final boolean verified;
        public final String projectId;
        public final boolean metadataExists;
        public final boolean metadataValid;
        public final boolean projectIdMatches;
        public final boolean metadataBackupReady;
        public final boolean scriptMatches;
        public final String scriptSha256;
        public final boolean audioExpected;
        public final boolean audioVerified;
        public final String audioSha256;
        public final boolean audioBackupReady;
        public final boolean artifactsValid;
        public final String detail;

        public SaveVerificationReport(
            boolean verified,
            String projectId,
            boolean metadataExists,
            boolean metadataValid,
            boolean projectIdMatches,
            boolean metadataBackupReady,
            boolean scriptMatches,
            String scriptSha256,
            boolean audioExpected,
            boolean audioVerified,
            String audioSha256,
            boolean audioBackupReady,
            boolean artifactsValid,
            String detail
        ) {
            this.verified = verified;
            this.projectId = projectId != null ? projectId : "";
            this.metadataExists = metadataExists;
            this.metadataValid = metadataValid;
            this.projectIdMatches = projectIdMatches;
            this.metadataBackupReady = metadataBackupReady;
            this.scriptMatches = scriptMatches;
            this.scriptSha256 = scriptSha256 != null ? scriptSha256 : "";
            this.audioExpected = audioExpected;
            this.audioVerified = audioVerified;
            this.audioSha256 = audioSha256 != null ? audioSha256 : "";
            this.audioBackupReady = audioBackupReady;
            this.artifactsValid = artifactsValid;
            this.detail = detail != null ? detail : "";
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("verified", verified);
                json.put("projectId", projectId);
                json.put("metadataExists", metadataExists);
                json.put("metadataValid", metadataValid);
                json.put("projectIdMatches", projectIdMatches);
                json.put("metadataBackupReady", metadataBackupReady);
                json.put("scriptMatches", scriptMatches);
                json.put("scriptSha256", scriptSha256);
                json.put("audioExpected", audioExpected);
                json.put("audioVerified", audioVerified);
                json.put("audioSha256", audioSha256);
                json.put("audioBackupReady", audioBackupReady);
                json.put("artifactsValid", artifactsValid);
                json.put("detail", detail);
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    public static final class ProjectSummary {
        public final String projectId;
        public final String title;
        public final int scriptLength;
        public final String scriptSha256;
        public final boolean hasVoiceOver;
        public final String voiceOverFileName;
        public final long voiceOverSizeBytes;
        public final String voiceOverSha256;
        public final String savedAtIso;
        public final long updatedAtMs;
        public final boolean saveVerified;
        public final boolean recoveredFromBackup;

        public ProjectSummary(
            String projectId,
            String title,
            int scriptLength,
            String scriptSha256,
            boolean hasVoiceOver,
            String voiceOverFileName,
            long voiceOverSizeBytes,
            String voiceOverSha256,
            String savedAtIso,
            long updatedAtMs,
            boolean saveVerified,
            boolean recoveredFromBackup
        ) {
            this.projectId = projectId;
            this.title = title;
            this.scriptLength = scriptLength;
            this.scriptSha256 = scriptSha256;
            this.hasVoiceOver = hasVoiceOver;
            this.voiceOverFileName = voiceOverFileName;
            this.voiceOverSizeBytes = voiceOverSizeBytes;
            this.voiceOverSha256 = voiceOverSha256;
            this.savedAtIso = savedAtIso;
            this.updatedAtMs = updatedAtMs;
            this.saveVerified = saveVerified;
            this.recoveredFromBackup = recoveredFromBackup;
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("projectId", projectId);
                json.put("title", title);
                json.put("scriptLength", scriptLength);
                json.put("scriptSha256", scriptSha256);
                json.put("hasVoiceOver", hasVoiceOver);
                json.put("voiceOverFileName", voiceOverFileName);
                json.put("voiceOverSizeBytes", voiceOverSizeBytes);
                json.put("voiceOverSha256", voiceOverSha256);
                json.put("savedAtIso", savedAtIso);
                json.put("updatedAtMs", updatedAtMs);
                json.put("saveVerified", saveVerified);
                json.put("recoveredFromBackup", recoveredFromBackup);
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    public static final class ProjectResult {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final YouTubeProject project;
        public final AudioVerificationResult audioVerification;
        public final SaveVerificationReport saveVerification;
        public final boolean recoveredFromBackup;
        public final String recoveryDetail;

        private ProjectResult(
            boolean ok,
            String code,
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification,
            SaveVerificationReport saveVerification,
            boolean recoveredFromBackup,
            String recoveryDetail
        ) {
            this.ok = ok;
            this.code = code;
            this.detail = detail != null ? detail : "";
            this.project = project;
            this.audioVerification = audioVerification;
            this.saveVerification = saveVerification;
            this.recoveredFromBackup = recoveredFromBackup;
            this.recoveryDetail = recoveryDetail != null ? recoveryDetail : "";
        }

        public static ProjectResult success(
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification
        ) {
            return new ProjectResult(true, "SUCCESS", detail, project, audioVerification, null, false, "");
        }

        public static ProjectResult success(
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification,
            SaveVerificationReport saveVerification,
            boolean recoveredFromBackup,
            String recoveryDetail
        ) {
            return new ProjectResult(
                true,
                "SUCCESS",
                detail,
                project,
                audioVerification,
                saveVerification,
                recoveredFromBackup,
                recoveryDetail
            );
        }

        public static ProjectResult error(String code, String detail) {
            return new ProjectResult(false, code, detail, null, null, null, false, "");
        }

        public static ProjectResult error(
            String code,
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification,
            SaveVerificationReport saveVerification
        ) {
            return new ProjectResult(false, code, detail, project, audioVerification, saveVerification, false, "");
        }
    }

    public File getRootDir() {
        return rootDir;
    }

    public static String generateUniqueProjectId(String titleHint) {
        String slug = "proj";
        if (titleHint != null) {
            String ascii = titleHint.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
            if (!ascii.isEmpty()) {
                slug = ascii.length() > 20 ? ascii.substring(0, 20) : ascii;
            }
        }
        String ts = Long.toString(System.currentTimeMillis(), 36);
        String rand = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return normalizeProjectId(slug + "_" + ts + "_" + rand);
    }

    public ProjectResult createProject(String title) {
        String safeTitle = (title == null || title.trim().isEmpty())
            ? "New YouTube Project"
            : title.trim();
        String newId = generateUniqueProjectId(safeTitle);
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(newId);
                if (!projectDir.exists() && !projectDir.mkdirs()) {
                    return ProjectResult.error("STORAGE_ERROR", "Could not create project directory.");
                }
                long now = System.currentTimeMillis();
                YouTubeProject created = new YouTubeProject(
                    newId,
                    safeTitle,
                    "",
                    "",
                    "",
                    "",
                    "",
                    0L,
                    "",
                    toIsoUtc(now),
                    now,
                    now
                );
                File jsonDest = new File(projectDir, PROJECT_JSON_NAME);
                String payloadText = created.toJson().toString(2);
                if (!writeVerifiedUtf8WithBackup(jsonDest, payloadText, newId)) {
                    return ProjectResult.error("STORAGE_ERROR", "Failed to initialize new project metadata.");
                }
                setActiveProjectIdLocked(newId);
                SaveVerificationReport report = buildVerificationReport(projectDir, created, null, true);
                return ProjectResult.success(
                    "New project created (" + newId + ").",
                    created,
                    verifyProjectAudioInternal(projectDir, created),
                    report,
                    false,
                    ""
                );
            } catch (IOException | JSONException | SecurityException e) {
                return ProjectResult.error("STORAGE_ERROR", "Could not create project: " + e.getMessage());
            }
        }
    }

    public ProjectResult autosaveScript(String rawProjectId, String title, String originalScript) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return ProjectResult.error("INVALID_PROJECT_ID", "Project ID format is invalid.");
        }
        if (originalScript == null || originalScript.trim().isEmpty()) {
            return ProjectResult.error(
                "EMPTY_SCRIPT_IGNORED",
                "Empty script does not overwrite saved content."
            );
        }
        return saveProject(projectId, title, originalScript, "", "", null);
    }

    public ProjectResult saveProject(
        String projectId,
        String title,
        String originalScript,
        String voiceName,
        String voiceMimeType,
        byte[] voiceBytes
    ) {
        if (voiceBytes != null && voiceBytes.length > MAX_AUDIO_BYTES) {
            return ProjectResult.error(
                "AUDIO_TOO_LARGE",
                "Voice-over file exceeds the 50 MB repository limit."
            );
        }
        ByteArrayInputStream stream = (voiceBytes != null && voiceBytes.length > 0)
            ? new ByteArrayInputStream(voiceBytes)
            : null;
        return saveProjectFromStream(projectId, title, originalScript, voiceName, voiceMimeType, stream);
    }

    public ProjectResult saveProjectFromUri(
        Context context,
        String projectId,
        String title,
        String originalScript,
        String voiceName,
        String voiceMimeType,
        Uri voiceUri
    ) {
        if (context == null || voiceUri == null) {
            return saveProject(projectId, title, originalScript, voiceName, voiceMimeType, null);
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return ProjectResult.error("STORAGE_ERROR", "ContentResolver unavailable.");
        }
        try (InputStream is = resolver.openInputStream(voiceUri)) {
            if (is == null) {
                return ProjectResult.error("AUDIO_READ_FAILED", "Could not open selected voice-over URI.");
            }
            return saveProjectFromStream(projectId, title, originalScript, voiceName, voiceMimeType, is);
        } catch (IOException | SecurityException e) {
            return ProjectResult.error(
                "AUDIO_READ_FAILED",
                "Unable to read selected voice-over file safely."
            );
        }
    }

    public ProjectResult saveProjectFromStream(
        String rawProjectId,
        String title,
        String originalScript,
        String voiceName,
        String voiceMimeType,
        InputStream voiceStream
    ) {
        if (originalScript == null || originalScript.trim().isEmpty()) {
            return ProjectResult.error("INVALID_SCRIPT", "Original Hindi script cannot be empty.");
        }

        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return ProjectResult.error("INVALID_PROJECT_ID", "Project ID format is invalid.");
        }

        synchronized (lock) {
            File audioTmp = null;
            File jsonTmp = null;
            try {
                File projectDir = resolveProjectDir(projectId);
                if (!projectDir.exists() && !projectDir.mkdirs()) {
                    return ProjectResult.error("STORAGE_ERROR", "Could not create project directory.");
                }

                MetadataLoadResult existingMeta = readMetadataWithOptionalRecovery(projectDir, projectId, false);
                YouTubeProject existing = existingMeta.project;
                String safeTitle = (title == null || title.trim().isEmpty())
                    ? (existing != null && existing.title != null && !existing.title.isEmpty()
                        ? existing.title
                        : "My YouTube Project")
                    : title.trim();

                File audioDest = new File(projectDir, VOICE_OVER_FILE_NAME);
                File audioBak = new File(projectDir, VOICE_OVER_FILE_NAME + BACKUP_SUFFIX);
                File jsonDest = new File(projectDir, PROJECT_JSON_NAME);
                File jsonBak = new File(projectDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);

                String finalVoiceName;
                String finalVoiceMime;
                String finalRelPath;
                long finalSize;
                String finalSha256;
                boolean newAudioWritten = false;

                if (voiceStream != null) {
                    audioTmp = new File(projectDir, VOICE_OVER_FILE_NAME + TEMP_SUFFIX);
                    deleteQuietly(audioTmp);
                    StreamWriteSummary summary = writeStreamAndHash(voiceStream, audioTmp);
                    if (summary.sizeBytes <= 0 || audioTmp.length() != summary.sizeBytes) {
                        deleteQuietly(audioTmp);
                        return ProjectResult.error("EMPTY_AUDIO", "Selected voice-over audio is empty or incomplete.");
                    }
                    String readBackSha = computeSha256Hex(audioTmp);
                    if (!summary.sha256Hex.equalsIgnoreCase(readBackSha)) {
                        deleteQuietly(audioTmp);
                        return ProjectResult.error("AUDIO_WRITE_CORRUPT", "Temp audio read-back SHA-256 mismatch.");
                    }
                    finalVoiceName = sanitizeFileName(voiceName, "voiceover.mp3");
                    finalVoiceMime = sanitizeMimeType(voiceMimeType);
                    finalRelPath = VOICE_OVER_FILE_NAME;
                    finalSize = summary.sizeBytes;
                    finalSha256 = summary.sha256Hex;
                    newAudioWritten = true;
                } else if (existing != null && !existing.voiceOverSha256.isEmpty()) {
                    finalVoiceName = existing.voiceOverFileName;
                    finalVoiceMime = existing.voiceOverMimeType;
                    finalRelPath = existing.voiceOverRelativePath;
                    finalSize = existing.voiceOverSizeBytes;
                    finalSha256 = existing.voiceOverSha256;
                } else {
                    finalVoiceName = "";
                    finalVoiceMime = "";
                    finalRelPath = "";
                    finalSize = 0L;
                    finalSha256 = "";
                }

                long now = System.currentTimeMillis();
                long createdAt = (existing != null && existing.createdAtMs > 0L) ? existing.createdAtMs : now;
                String scriptSha = computeSha256Hex(originalScript.getBytes(StandardCharsets.UTF_8));
                YouTubeProject updated = new YouTubeProject(
                    projectId,
                    safeTitle,
                    originalScript,
                    scriptSha,
                    finalVoiceName,
                    finalVoiceMime,
                    finalRelPath,
                    finalSize,
                    finalSha256,
                    toIsoUtc(now),
                    createdAt,
                    now
                );

                // Phase 1: Stage & read-back-verify project.json.tmp BEFORE touching any existing verified file
                jsonTmp = new File(projectDir, PROJECT_JSON_NAME + TEMP_SUFFIX);
                deleteQuietly(jsonTmp);
                String serialized = updated.toJson().toString(2);
                byte[] serializedBytes = serialized.getBytes(StandardCharsets.UTF_8);
                String expectedMetaSha = computeSha256Hex(serializedBytes);
                writeUtf8(jsonTmp, serialized);
                if (!verifyStagedMetadataFile(jsonTmp, expectedMetaSha, projectId, originalScript, scriptSha, finalSha256)) {
                    deleteQuietly(jsonTmp);
                    deleteQuietly(audioTmp);
                    return ProjectResult.error("SAVE_VERIFICATION_FAILED", "Staged metadata verification failed before commit.");
                }

                // Phase 2: Preserve verified .bak backups of previous live files BEFORE committing replacement
                boolean hadPriorValidJson = existing != null && jsonDest.exists();
                if (hadPriorValidJson) {
                    backupVerifiedFile(jsonDest, jsonBak);
                }
                boolean hadPriorAudio = audioDest.exists() && audioDest.length() > 0L;
                if (newAudioWritten && hadPriorAudio) {
                    backupVerifiedFile(audioDest, audioBak);
                }

                // Phase 3: Commit audioTmp -> audioDest (if new audio), then jsonTmp -> jsonDest
                if (newAudioWritten) {
                    if (!replaceFileAtomicSafe(audioTmp, audioDest, audioBak)) {
                        deleteQuietly(audioTmp);
                        deleteQuietly(jsonTmp);
                        return ProjectResult.error("STORAGE_ERROR", "Failed to commit voice-over file safely.");
                    }
                }
                if (!replaceFileAtomicSafe(jsonTmp, jsonDest, jsonBak)) {
                    deleteQuietly(jsonTmp);
                    if (newAudioWritten) {
                        rollbackFile(audioDest, audioBak, hadPriorAudio);
                    }
                    return ProjectResult.error("STORAGE_ERROR", "Failed to commit project metadata safely.");
                }

                // Phase 4: Strict Post-Write Verification on actual committed files on disk
                SaveVerificationReport report = buildVerificationReport(projectDir, updated, originalScript, true);
                if (!report.metadataExists || !report.metadataValid || !report.projectIdMatches || !report.scriptMatches
                    || (report.audioExpected && !report.audioVerified)) {
                    rollbackFile(jsonDest, jsonBak, hadPriorValidJson);
                    if (newAudioWritten) {
                        rollbackFile(audioDest, audioBak, hadPriorAudio);
                    }
                    return ProjectResult.error(
                        "SAVE_VERIFICATION_FAILED",
                        "Post-write verification failed; previous verified files preserved (" + report.detail + ").",
                        null,
                        null,
                        report
                    );
                }

                // Phase 5: Refresh .bak backups from the newly verified committed files
                backupVerifiedFile(jsonDest, jsonBak);
                if (report.audioExpected && report.audioVerified) {
                    backupVerifiedFile(audioDest, audioBak);
                }
                SaveVerificationReport finalReport = buildVerificationReport(projectDir, updated, originalScript, true);
                AudioVerificationResult audioCheck = verifyProjectAudioInternal(projectDir, updated);

                if (finalReport.audioExpected && !finalReport.audioVerified) {
                    return ProjectResult.error(
                        "SAVE_VERIFICATION_FAILED",
                        "Voice-over audio verification failed after save: " + audioCheck.detail,
                        updated,
                        audioCheck,
                        finalReport
                    );
                }

                setActiveProjectIdLocked(projectId);
                String successMsg = finalReport.verified
                    ? "Project Saved & Verified (Script + Voice-over SHA-256 + Backup OK)."
                    : "Script saved & verified in app-private storage (waiting for Voice-over verification).";
                return ProjectResult.success(
                    successMsg,
                    updated,
                    audioCheck,
                    finalReport,
                    false,
                    ""
                );
            } catch (IOException | JSONException | SecurityException e) {
                deleteQuietly(audioTmp);
                deleteQuietly(jsonTmp);
                return ProjectResult.error("STORAGE_ERROR", "Project save failed safely; previous data preserved: " + e.getMessage());
            }
        }
    }

    public ProjectResult loadProject(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return ProjectResult.error("INVALID_PROJECT_ID", "Project ID format is invalid.");
        }

        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                cleanupOrphanTempFiles(projectDir);

                MetadataLoadResult metaResult = readMetadataWithOptionalRecovery(projectDir, projectId, true);
                if (metaResult.project == null) {
                    File jsonFile = new File(projectDir, PROJECT_JSON_NAME);
                    File jsonBak = new File(projectDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);
                    if (!jsonFile.exists() && !jsonBak.exists()) {
                        return ProjectResult.error("PROJECT_NOT_FOUND", "No saved YouTube project found.");
                    }
                    return ProjectResult.error("CORRUPT_METADATA", "Project metadata and backup could not be parsed.");
                }

                YouTubeProject project = metaResult.project;
                boolean recovered = metaResult.recoveredFromBackup;
                StringBuilder recoveryNotes = new StringBuilder();
                if (metaResult.recoveredFromBackup && !metaResult.recoveryDetail.isEmpty()) {
                    recoveryNotes.append(metaResult.recoveryDetail);
                }

                AudioVerificationResult verification = verifyProjectAudioInternal(projectDir, project);
                if (!verification.verified && isAudioExpected(project)) {
                    AudioRecoveryOutcome audioRecovery = attemptAudioRecoveryFromBackup(projectDir, project);
                    if (audioRecovery.recovered) {
                        recovered = true;
                        if (recoveryNotes.length() > 0) {
                            recoveryNotes.append(" ");
                        }
                        recoveryNotes.append(audioRecovery.detail);
                        verification = verifyProjectAudioInternal(projectDir, project);
                    }
                }

                SaveVerificationReport report = buildVerificationReport(projectDir, project, project.originalScript, true);
                String detail;
                if (recovered) {
                    detail = verification.verified
                        ? "Primary file was damaged; recovered intact project & SHA-256 verified from .bak backup."
                        : "Recovered metadata from .bak backup (" + verification.detail + ").";
                } else {
                    detail = verification.verified
                        ? "Project loaded and voice-over SHA-256 verified."
                        : "Project loaded (" + verification.detail + ").";
                }
                return ProjectResult.success(
                    detail,
                    project,
                    verification,
                    report,
                    recovered,
                    recoveryNotes.toString()
                );
            } catch (IOException | SecurityException e) {
                return ProjectResult.error("STORAGE_ERROR", "Could not load project.");
            }
        }
    }

    public AudioVerificationResult verifyProjectAudio(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return AudioVerificationResult.failed("INVALID_PROJECT_ID", "", "", 0L, "Invalid project ID.");
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                MetadataLoadResult meta = readMetadataWithOptionalRecovery(projectDir, projectId, false);
                YouTubeProject project = meta.project;
                if (project == null) {
                    return AudioVerificationResult.failed("PROJECT_NOT_FOUND", "", "", 0L, "Project not found.");
                }
                return verifyProjectAudioInternal(projectDir, project);
            } catch (IOException | SecurityException e) {
                return AudioVerificationResult.failed("STORAGE_ERROR", "", "", 0L, "Audio verification error.");
            }
        }
    }

    public SaveVerificationReport verifyProjectFullIntegrity(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return new SaveVerificationReport(
                false, "", false, false, false, false, false, "",
                false, false, "", false, false, "Invalid project ID."
            );
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                File jsonFile = new File(projectDir, PROJECT_JSON_NAME);
                YouTubeProject project = readValidatedMetadataStrict(jsonFile, projectId);
                if (project == null) {
                    return new SaveVerificationReport(
                        false, projectId, jsonFile.exists(), false, false,
                        isMetadataBackupValid(projectDir, projectId), false, "",
                        false, false, "", false, false,
                        "Metadata missing or corrupted."
                    );
                }
                return buildVerificationReport(projectDir, project, project.originalScript, true);
            } catch (IOException | SecurityException e) {
                return new SaveVerificationReport(
                    false, projectId, false, false, false, false, false, "",
                    false, false, "", false, false, "Verification error: " + e.getMessage()
                );
            }
        }
    }

    public List<ProjectSummary> listProjects() {
        synchronized (lock) {
            List<ProjectSummary> summaries = new ArrayList<>();
            if (!rootDir.exists() || !rootDir.isDirectory()) {
                return summaries;
            }
            File[] children = rootDir.listFiles();
            if (children == null) {
                return summaries;
            }
            for (File child : children) {
                if (child == null || !child.isDirectory()) {
                    continue;
                }
                String dirName = child.getName();
                if (dirName.endsWith(".bak") || dirName.endsWith(".tmp") || dirName.endsWith(".restore_bak")) {
                    continue;
                }
                String normalizedId = normalizeProjectId(dirName);
                if (normalizedId == null) {
                    continue;
                }
                cleanupOrphanTempFiles(child);
                MetadataLoadResult meta = readMetadataWithOptionalRecovery(child, normalizedId, true);
                if (meta.project == null) {
                    continue;
                }
                YouTubeProject p = meta.project;
                AudioVerificationResult audioCheck = verifyProjectAudioInternal(child, p);
                boolean hasAudio = !p.voiceOverSha256.isEmpty() && audioCheck.verified;
                boolean verified = !p.originalScript.trim().isEmpty() && hasAudio;
                summaries.add(new ProjectSummary(
                    p.projectId,
                    p.title,
                    p.originalScript.length(),
                    p.scriptSha256,
                    !p.voiceOverSha256.isEmpty(),
                    p.voiceOverFileName,
                    p.voiceOverSizeBytes,
                    p.voiceOverSha256,
                    p.savedAtIso,
                    p.updatedAtMs,
                    verified,
                    meta.recoveredFromBackup
                ));
            }
            Collections.sort(summaries, new Comparator<ProjectSummary>() {
                @Override
                public int compare(ProjectSummary a, ProjectSummary b) {
                    return Long.compare(b.updatedAtMs, a.updatedAtMs);
                }
            });
            return summaries;
        }
    }

    public String getActiveProjectId() {
        synchronized (lock) {
            File stateFile = new File(rootDir, REPO_STATE_JSON_NAME);
            JSONObject state = readJsonWithBackupFallback(stateFile, null);
            String active = state != null ? normalizeProjectId(state.optString("activeProjectId", "")) : null;
            if (active != null && hasSavedProject(active)) {
                return active;
            }
            List<ProjectSummary> all = listProjects();
            if (!all.isEmpty()) {
                return all.get(0).projectId;
            }
            return DEFAULT_PROJECT_ID;
        }
    }

    public boolean setActiveProjectId(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return false;
        }
        synchronized (lock) {
            return setActiveProjectIdLocked(projectId);
        }
    }

    private boolean setActiveProjectIdLocked(String projectId) {
        try {
            if (!rootDir.exists() && !rootDir.mkdirs()) {
                return false;
            }
            JSONObject state = new JSONObject();
            state.put("activeProjectId", projectId);
            state.put("updatedAtMs", System.currentTimeMillis());
            File stateFile = new File(rootDir, REPO_STATE_JSON_NAME);
            return writeVerifiedUtf8WithBackup(stateFile, state.toString(2), null);
        } catch (JSONException | SecurityException e) {
            return false;
        }
    }

    public boolean hasSavedProject(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return false;
        }
        synchronized (lock) {
            try {
                File dir = resolveProjectDir(projectId);
                File main = new File(dir, PROJECT_JSON_NAME);
                File bak = new File(dir, PROJECT_JSON_NAME + BACKUP_SUFFIX);
                return main.exists() || bak.exists();
            } catch (IOException | SecurityException e) {
                return false;
            }
        }
    }

    public File getProjectDirectoryForBackup(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return null;
        }
        synchronized (lock) {
            try {
                File dir = resolveProjectDir(projectId);
                return dir.exists() && dir.isDirectory() ? dir : null;
            } catch (IOException | SecurityException e) {
                return null;
            }
        }
    }

    /**
     * Atomically promotes a pre-verified backup staging directory into the repository for projectId,
     * keeping the previous project directory until the restored directory is verified on disk,
     * and creating verified .bak backup copies for critical files.
     */
    public ProjectResult promoteVerifiedStagingDirectory(String rawProjectId, File stagingDir) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null || stagingDir == null || !stagingDir.isDirectory()) {
            return ProjectResult.error("INVALID_ARGUMENT", "Valid projectId and verified staging directory required.");
        }
        synchronized (lock) {
            File targetDir = null;
            File oldBackupDir = null;
            boolean movedExisting = false;
            try {
                if (!rootDir.exists() && !rootDir.mkdirs()) {
                    return ProjectResult.error("STORAGE_ERROR", "Could not create projects directory.");
                }
                targetDir = resolveProjectDir(projectId);
                oldBackupDir = new File(rootDir, projectId + ".restore_bak");
                deleteDirectoryRecursive(oldBackupDir);

                if (targetDir.exists()) {
                    if (!targetDir.renameTo(oldBackupDir)) {
                        return ProjectResult.error("STORAGE_ERROR", "Could not safeguard existing project before restore.");
                    }
                    movedExisting = true;
                }

                if (!stagingDir.renameTo(targetDir)) {
                    copyDirectoryRecursive(stagingDir, targetDir);
                }

                // Create verified .bak copies for restored critical files
                File jsonFile = new File(targetDir, PROJECT_JSON_NAME);
                File jsonBak = new File(targetDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);
                if (jsonFile.exists()) {
                    backupVerifiedFile(jsonFile, jsonBak);
                }
                File workflowFile = new File(targetDir, WORKFLOW_JSON_NAME);
                File workflowBak = new File(targetDir, WORKFLOW_JSON_NAME + BACKUP_SUFFIX);
                if (workflowFile.exists()) {
                    backupVerifiedFile(workflowFile, workflowBak);
                }
                File audioFile = new File(targetDir, VOICE_OVER_FILE_NAME);
                File audioBak = new File(targetDir, VOICE_OVER_FILE_NAME + BACKUP_SUFFIX);
                if (audioFile.exists() && audioFile.length() > 0L) {
                    backupVerifiedFile(audioFile, audioBak);
                }

                ProjectResult loaded = loadProject(projectId);
                SaveVerificationReport fullCheck = verifyProjectFullIntegrity(projectId);
                boolean ok = loaded.ok
                    && loaded.project != null
                    && (!fullCheck.audioExpected || fullCheck.audioVerified)
                    && fullCheck.artifactsValid;
                if (!ok) {
                    deleteDirectoryRecursive(targetDir);
                    if (movedExisting && oldBackupDir.exists()) {
                        oldBackupDir.renameTo(targetDir);
                    }
                    return ProjectResult.error(
                        "RESTORE_VERIFICATION_FAILED",
                        "Restored project failed final on-disk integrity check; previous project preserved."
                    );
                }

                setActiveProjectIdLocked(projectId);
                deleteDirectoryRecursive(oldBackupDir);
                return ProjectResult.success(
                    "Project restored and all files SHA-256 verified (" + projectId + ").",
                    loaded.project,
                    loaded.audioVerification,
                    fullCheck,
                    false,
                    ""
                );
            } catch (IOException | SecurityException e) {
                if (targetDir != null && movedExisting && oldBackupDir != null && oldBackupDir.exists()) {
                    deleteDirectoryRecursive(targetDir);
                    oldBackupDir.renameTo(targetDir);
                }
                return ProjectResult.error("RESTORE_FAILED", "Restore promotion failed safely: " + e.getMessage());
            }
        }
    }

    public byte[] readVerifiedVoiceOverBytes(String rawProjectId, int maxReturnBytes) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return null;
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                MetadataLoadResult meta = readMetadataWithOptionalRecovery(projectDir, projectId, true);
                YouTubeProject project = meta.project;
                if (project == null) {
                    return null;
                }
                AudioVerificationResult check = verifyProjectAudioInternal(projectDir, project);
                if (!check.verified && isAudioExpected(project)) {
                    AudioRecoveryOutcome recovered = attemptAudioRecoveryFromBackup(projectDir, project);
                    if (recovered.recovered) {
                        check = verifyProjectAudioInternal(projectDir, project);
                    }
                }
                if (!check.verified || check.sizeBytes <= 0 || check.sizeBytes > maxReturnBytes) {
                    return null;
                }
                File audioFile = resolveConfinedChild(projectDir, project.voiceOverRelativePath);
                return readAllBytes(audioFile);
            } catch (IOException | SecurityException e) {
                return null;
            }
        }
    }

    public interface ArtifactUpdater {
        void update(JSONObject artifacts) throws JSONException;
    }

    public boolean saveWorkflowArtifacts(String rawProjectId, JSONObject artifacts) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null || artifacts == null) {
            return false;
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                if (!projectDir.exists() && !projectDir.mkdirs()) {
                    return false;
                }
                File dest = new File(projectDir, WORKFLOW_JSON_NAME);
                return writeVerifiedUtf8WithBackup(dest, artifacts.toString(2), null);
            } catch (IOException | JSONException | SecurityException e) {
                return false;
            }
        }
    }

    public boolean updateWorkflowArtifacts(String rawProjectId, ArtifactUpdater updater) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null || updater == null) {
            return false;
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                if (!projectDir.exists() && !projectDir.mkdirs()) {
                    return false;
                }
                JSONObject artifacts = loadWorkflowArtifacts(projectId);
                if (artifacts == null) {
                    artifacts = new JSONObject();
                }
                updater.update(artifacts);
                File dest = new File(projectDir, WORKFLOW_JSON_NAME);
                return writeVerifiedUtf8WithBackup(dest, artifacts.toString(2), null);
            } catch (IOException | JSONException | SecurityException e) {
                return false;
            }
        }
    }

    public File saveArtifactFromUri(
        Context context,
        String rawProjectId,
        String subDirName,
        String preferredFileName,
        Uri sourceUri
    ) throws IOException {
        if (context == null || sourceUri == null) {
            throw new IllegalArgumentException("Valid context and URI are required.");
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            throw new IOException("ContentResolver unavailable.");
        }
        try (InputStream in = resolver.openInputStream(sourceUri)) {
            if (in == null) {
                throw new IOException("Unable to open artifact input stream.");
            }
            return saveArtifactFromStream(rawProjectId, subDirName, preferredFileName, in);
        }
    }

    public File saveArtifactFromStream(
        String rawProjectId,
        String subDirName,
        String preferredFileName,
        InputStream in
    ) throws IOException {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null || in == null) {
            throw new IllegalArgumentException("Valid projectId and InputStream are required.");
        }
        if (subDirName == null || !subDirName.matches("^[a-zA-Z0-9_-]{1,32}$")) {
            throw new SecurityException("Invalid artifact subdirectory.");
        }
        synchronized (lock) {
            File projectDir = resolveProjectDir(projectId);
            File artifactsRoot = resolveConfinedChild(projectDir, "artifacts");
            File targetDir = resolveConfinedChild(artifactsRoot, subDirName);
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                throw new IOException("Unable to create artifact directory.");
            }
            String safeName = sanitizeFileName(preferredFileName, "artifact.bin");
            File dest = resolveConfinedChild(targetDir, safeName);
            File tmp = resolveConfinedChild(targetDir, safeName + TEMP_SUFFIX);
            File bak = resolveConfinedChild(targetDir, safeName + BACKUP_SUFFIX);

            try {
                byte[] buffer = new byte[BUFFER_SIZE];
                MessageDigest digest;
                try {
                    digest = MessageDigest.getInstance("SHA-256");
                } catch (NoSuchAlgorithmException e) {
                    throw new IllegalStateException("SHA-256 unavailable", e);
                }
                long total = 0L;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        total += read;
                        if (total > LongVideoExportPlan.artifactLimit(subDirName)) {
                            throw new IOException("final".equals(subDirName)
                                ? "Final MP4 exceeds 3 GiB size cap."
                                : "Artifact exceeds 256 MB size cap.");
                        }
                        digest.update(buffer, 0, read);
                        out.write(buffer, 0, read);
                    }
                    out.getFD().sync();
                }
                if (total <= 0L) {
                    deleteQuietly(tmp);
                    throw new IOException("Artifact stream is empty.");
                }
                String expectedSha = bytesToHex(digest.digest());
                if (!expectedSha.equalsIgnoreCase(computeSha256Hex(tmp))) {
                    deleteQuietly(tmp);
                    throw new IOException("Artifact temp read-back SHA-256 mismatch.");
                }
                if (dest.exists() && dest.length() > 0L) {
                    backupVerifiedFile(dest, bak);
                }
                if (!replaceFileAtomicSafe(tmp, dest, bak)) {
                    deleteQuietly(tmp);
                    throw new IOException("Failed to persist artifact file.");
                }
                if (!dest.exists() || dest.length() != total || !expectedSha.equalsIgnoreCase(computeSha256Hex(dest))) {
                    rollbackFile(dest, bak, bak.exists());
                    throw new IOException("Committed artifact failed post-write verification.");
                }
                deleteQuietly(bak); // Artifacts already carry SHA-256 in workflow_artifacts.json; keep disk clean
                return dest;
            } catch (IOException | SecurityException e) {
                deleteQuietly(tmp);
                throw e;
            }
        }
    }

    public File resolveArtifactFile(String rawProjectId, String relativeOrAbsolutePath) {
        if (relativeOrAbsolutePath == null || relativeOrAbsolutePath.trim().isEmpty()) {
            return null;
        }
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return null;
        }
        try {
            File projectDir = resolveProjectDir(projectId);
            File candidate = new File(relativeOrAbsolutePath);
            if (!candidate.isAbsolute()) {
                candidate = resolveConfinedChild(projectDir, relativeOrAbsolutePath);
            }
            String projectCanonical = projectDir.getCanonicalPath();
            String candCanonical = candidate.getCanonicalPath();
            if (!candCanonical.startsWith(projectCanonical + File.separator)) {
                return null;
            }
            return candidate;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    public JSONObject loadWorkflowArtifacts(String rawProjectId) {
        String projectId = normalizeProjectId(rawProjectId);
        if (projectId == null) {
            return null;
        }
        synchronized (lock) {
            try {
                File projectDir = resolveProjectDir(projectId);
                File mainFile = new File(projectDir, WORKFLOW_JSON_NAME);
                File bakFile = new File(projectDir, WORKFLOW_JSON_NAME + BACKUP_SUFFIX);
                if (mainFile.exists()) {
                    try {
                        String text = new String(readAllBytes(mainFile), StandardCharsets.UTF_8);
                        return new JSONObject(text);
                    } catch (IOException | JSONException ignored) {
                        // Fall through to .bak recovery
                    }
                }
                if (bakFile.exists()) {
                    try {
                        String bakText = new String(readAllBytes(bakFile), StandardCharsets.UTF_8);
                        JSONObject recovered = new JSONObject(bakText);
                        writeVerifiedUtf8WithBackup(mainFile, bakText, null);
                        return recovered;
                    } catch (IOException | JSONException ignored) {
                    }
                }
                return null;
            } catch (IOException | SecurityException e) {
                return null;
            }
        }
    }

    private AudioVerificationResult verifyProjectAudioInternal(File projectDir, YouTubeProject project) {
        if (!isAudioExpected(project)) {
            return AudioVerificationResult.failed(
                "NO_AUDIO",
                "",
                "",
                0L,
                "Voice-over audio has not been saved for this project."
            );
        }
        boolean bakAvailable = isAudioBackupValid(projectDir, project);
        try {
            File audioFile = resolveConfinedChild(projectDir, project.voiceOverRelativePath);
            if (!audioFile.exists() || !audioFile.isFile()) {
                return AudioVerificationResult.failed(
                    "MISSING_AUDIO",
                    project.voiceOverSha256,
                    "",
                    0L,
                    "Voice-over file is missing from app-private storage.",
                    bakAvailable
                );
            }
            long actualSize = audioFile.length();
            if (actualSize <= 0) {
                return AudioVerificationResult.failed(
                    "EMPTY_AUDIO",
                    project.voiceOverSha256,
                    "",
                    actualSize,
                    "Voice-over file is empty.",
                    bakAvailable
                );
            }
            String actualHash = computeSha256Hex(audioFile);
            if (!project.voiceOverSha256.equalsIgnoreCase(actualHash)) {
                return AudioVerificationResult.failed(
                    "SHA256_MISMATCH",
                    project.voiceOverSha256,
                    actualHash,
                    actualSize,
                    "Voice-over SHA-256 verification failed: file content changed or is corrupted.",
                    bakAvailable
                );
            }
            return AudioVerificationResult.verified(actualHash, actualSize, bakAvailable);
        } catch (IOException | SecurityException e) {
            return AudioVerificationResult.failed(
                "VERIFICATION_ERROR",
                project.voiceOverSha256,
                "",
                0L,
                "Failed to verify voice-over SHA-256.",
                bakAvailable
            );
        }
    }

    private SaveVerificationReport buildVerificationReport(
        File projectDir,
        YouTubeProject expectedProject,
        String expectedScript,
        boolean checkArtifacts
    ) {
        File jsonFile = new File(projectDir, PROJECT_JSON_NAME);
        File jsonBak = new File(projectDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);
        boolean metadataExists = jsonFile.exists() && jsonFile.isFile() && jsonFile.length() > 0L;
        YouTubeProject diskProject = readValidatedMetadataStrict(jsonFile, expectedProject.projectId);
        boolean metadataValid = diskProject != null;
        boolean projectIdMatches = metadataValid && expectedProject.projectId.equals(diskProject.projectId);
        String expectedScriptText = expectedScript != null ? expectedScript : expectedProject.originalScript;
        String expectedScriptSha = computeSha256Hex(expectedScriptText.getBytes(StandardCharsets.UTF_8));
        boolean scriptMatches = metadataValid
            && expectedScriptText.equals(diskProject.originalScript)
            && expectedScriptSha.equalsIgnoreCase(diskProject.scriptSha256);
        boolean metadataBackupReady = jsonBak.exists()
            && readValidatedMetadataStrict(jsonBak, expectedProject.projectId) != null;

        boolean audioExpected = isAudioExpected(expectedProject);
        AudioVerificationResult audioCheck = audioExpected
            ? verifyProjectAudioInternal(projectDir, metadataValid ? diskProject : expectedProject)
            : null;
        boolean audioVerified = audioExpected && audioCheck != null && audioCheck.verified;
        boolean audioBackupReady = !audioExpected || isAudioBackupValid(projectDir, expectedProject);

        boolean artifactsValid = true;
        String artifactFailure = "";
        if (checkArtifacts) {
            File wfFile = new File(projectDir, WORKFLOW_JSON_NAME);
            if (wfFile.exists()) {
                JSONObject wf = loadWorkflowArtifacts(expectedProject.projectId);
                if (wf == null) {
                    artifactsValid = false;
                    artifactFailure = "workflow_artifacts.json is invalid.";
                } else {
                    artifactFailure = verifyArtifactFilesSha256(projectDir, wf);
                    if (!artifactFailure.isEmpty()) {
                        artifactsValid = false;
                    }
                }
            }
        }

        boolean allVerified = metadataExists
            && metadataValid
            && projectIdMatches
            && scriptMatches
            && audioExpected
            && audioVerified
            && artifactsValid;

        List<String> issues = new ArrayList<>();
        if (!metadataExists) issues.add("project.json missing");
        else if (!metadataValid) issues.add("project.json corrupt or checksum mismatch");
        if (!projectIdMatches) issues.add("projectId mismatch");
        if (!scriptMatches) issues.add("script SHA-256 mismatch");
        if (!audioExpected) issues.add("voice-over not attached");
        else if (!audioVerified) issues.add("voice-over SHA-256 verification failed");
        if (!artifactsValid) issues.add(artifactFailure);

        String detail = issues.isEmpty()
            ? "All project files, SHA-256 checksums, and metadata verified on disk."
            : joinStrings("; ", issues);

        return new SaveVerificationReport(
            allVerified,
            expectedProject.projectId,
            metadataExists,
            metadataValid,
            projectIdMatches,
            metadataBackupReady,
            scriptMatches,
            expectedScriptSha,
            audioExpected,
            audioVerified,
            expectedProject.voiceOverSha256,
            audioBackupReady,
            artifactsValid,
            detail
        );
    }

    private String verifyArtifactFilesSha256(File projectDir, JSONObject wf) {
        try {
            String err = verifyArtifactArraySha256(projectDir, wf.optJSONArray("generatedImages"), "image");
            if (!err.isEmpty()) return err;
            err = verifyArtifactArraySha256(projectDir, wf.optJSONArray("generatedClips"), "clip");
            if (!err.isEmpty()) return err;
            JSONObject finalVid = wf.optJSONObject("finalExportedVideo");
            if (finalVid != null) {
                err = verifySingleArtifactEntrySha256(projectDir, finalVid, "final video");
                if (!err.isEmpty()) return err;
            }
        } catch (IOException | SecurityException e) {
            return "Artifact verification IO error: " + e.getMessage();
        }
        return "";
    }

    private String verifyArtifactArraySha256(File projectDir, JSONArray arr, String label) throws IOException {
        if (arr == null) {
            return "";
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String err = verifySingleArtifactEntrySha256(projectDir, item, label + " #" + (i + 1));
            if (!err.isEmpty()) return err;
        }
        return "";
    }

    private String verifySingleArtifactEntrySha256(File projectDir, JSONObject item, String label) throws IOException {
        String relPath = item.optString("relativePath", "").trim();
        String expectedSha = item.optString("sha256", "").trim();
        if (relPath.isEmpty()) {
            return "";
        }
        File file = resolveConfinedChild(projectDir, relPath);
        if (!file.exists() || file.length() <= 0L) {
            return "Missing " + label + ": " + relPath;
        }
        if (!expectedSha.isEmpty()) {
            String actualSha = computeSha256Hex(file);
            if (!expectedSha.equalsIgnoreCase(actualSha)) {
                return "SHA-256 mismatch for " + label + ": " + relPath;
            }
        }
        return "";
    }

    private MetadataLoadResult readMetadataWithOptionalRecovery(
        File projectDir,
        String expectedProjectId,
        boolean restoreIfRecovered
    ) {
        File mainFile = new File(projectDir, PROJECT_JSON_NAME);
        File bakFile = new File(projectDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);

        YouTubeProject primary = readValidatedMetadataStrict(mainFile, expectedProjectId);
        if (primary != null) {
            return new MetadataLoadResult(primary, false, "");
        }

        YouTubeProject backup = readValidatedMetadataStrict(bakFile, expectedProjectId);
        if (backup != null) {
            if (restoreIfRecovered) {
                try {
                    String bakText = backup.toJson().toString(2);
                    writeVerifiedUtf8WithBackup(mainFile, bakText, expectedProjectId);
                } catch (JSONException ignored) {
                }
            }
            return new MetadataLoadResult(
                backup,
                true,
                "Recovered valid metadata from project.json.bak."
            );
        }

        return new MetadataLoadResult(null, false, "");
    }

    private AudioRecoveryOutcome attemptAudioRecoveryFromBackup(File projectDir, YouTubeProject project) {
        if (!isAudioExpected(project)) {
            return new AudioRecoveryOutcome(false, "");
        }
        try {
            File audioFile = resolveConfinedChild(projectDir, project.voiceOverRelativePath);
            File audioBak = new File(projectDir, VOICE_OVER_FILE_NAME + BACKUP_SUFFIX);
            if (!audioBak.exists() || audioBak.length() <= 0L) {
                return new AudioRecoveryOutcome(false, "");
            }
            String bakSha = computeSha256Hex(audioBak);
            if (!project.voiceOverSha256.equalsIgnoreCase(bakSha)) {
                return new AudioRecoveryOutcome(false, "");
            }
            File restoreTmp = new File(projectDir, VOICE_OVER_FILE_NAME + TEMP_SUFFIX);
            deleteQuietly(restoreTmp);
            copyFileSynced(audioBak, restoreTmp);
            if (!bakSha.equalsIgnoreCase(computeSha256Hex(restoreTmp))) {
                deleteQuietly(restoreTmp);
                return new AudioRecoveryOutcome(false, "");
            }
            if (!replaceFileAtomicSafe(restoreTmp, audioFile, audioBak)) {
                deleteQuietly(restoreTmp);
                return new AudioRecoveryOutcome(false, "");
            }
            return new AudioRecoveryOutcome(
                true,
                "Recovered original voice-over from voiceover_original.audio.bak (SHA-256 verified)."
            );
        } catch (IOException | SecurityException e) {
            return new AudioRecoveryOutcome(false, "");
        }
    }

    private boolean isAudioBackupValid(File projectDir, YouTubeProject project) {
        if (!isAudioExpected(project)) {
            return false;
        }
        try {
            File audioBak = new File(projectDir, VOICE_OVER_FILE_NAME + BACKUP_SUFFIX);
            if (!audioBak.exists() || audioBak.length() <= 0L) {
                return false;
            }
            return project.voiceOverSha256.equalsIgnoreCase(computeSha256Hex(audioBak));
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private boolean isMetadataBackupValid(File projectDir, String expectedProjectId) {
        File bakFile = new File(projectDir, PROJECT_JSON_NAME + BACKUP_SUFFIX);
        return readValidatedMetadataStrict(bakFile, expectedProjectId) != null;
    }

    private static boolean isAudioExpected(YouTubeProject project) {
        return project != null
            && project.voiceOverRelativePath != null
            && !project.voiceOverRelativePath.isEmpty()
            && project.voiceOverSha256 != null
            && !project.voiceOverSha256.isEmpty();
    }

    private static YouTubeProject readValidatedMetadataStrict(File jsonFile, String expectedProjectId) {
        if (jsonFile == null || !jsonFile.exists() || !jsonFile.isFile() || jsonFile.length() <= 0L) {
            return null;
        }
        try {
            String raw = new String(readAllBytes(jsonFile), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            String fileProjId = obj.optString("projectId", "").trim();
            if (expectedProjectId != null && !expectedProjectId.isEmpty() && !expectedProjectId.equals(fileProjId)) {
                return null;
            }
            YouTubeProject parsed = YouTubeProject.fromJson(obj);
            if (parsed == null) {
                return null;
            }
            String storedScriptSha = obj.optString("scriptSha256", "").trim();
            if (!storedScriptSha.isEmpty()) {
                String actualScriptSha = computeSha256Hex(parsed.originalScript.getBytes(StandardCharsets.UTF_8));
                if (!storedScriptSha.equalsIgnoreCase(actualScriptSha)) {
                    return null;
                }
            }
            return parsed;
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private static boolean verifyStagedMetadataFile(
        File tmpFile,
        String expectedFileSha,
        String projectId,
        String originalScript,
        String expectedScriptSha,
        String expectedAudioSha
    ) {
        try {
            if (!tmpFile.exists() || tmpFile.length() <= 0L) {
                return false;
            }
            if (!expectedFileSha.equalsIgnoreCase(computeSha256Hex(tmpFile))) {
                return false;
            }
            YouTubeProject parsed = readValidatedMetadataStrict(tmpFile, projectId);
            if (parsed == null) {
                return false;
            }
            if (!originalScript.equals(parsed.originalScript)) {
                return false;
            }
            if (!expectedScriptSha.equalsIgnoreCase(parsed.scriptSha256)) {
                return false;
            }
            String actualAudioSha = parsed.voiceOverSha256 != null ? parsed.voiceOverSha256 : "";
            String wantedAudioSha = expectedAudioSha != null ? expectedAudioSha : "";
            return wantedAudioSha.equalsIgnoreCase(actualAudioSha);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean writeVerifiedUtf8WithBackup(File dest, String utf8Text, String requiredProjectId) {
        if (dest == null || utf8Text == null) {
            return false;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }
        File tmp = new File(dest.getParentFile(), dest.getName() + TEMP_SUFFIX);
        File bak = new File(dest.getParentFile(), dest.getName() + BACKUP_SUFFIX);
        try {
            byte[] bytes = utf8Text.getBytes(StandardCharsets.UTF_8);
            String expectedSha = computeSha256Hex(bytes);
            writeUtf8(tmp, utf8Text);
            if (!tmp.exists() || tmp.length() != bytes.length || !expectedSha.equalsIgnoreCase(computeSha256Hex(tmp))) {
                deleteQuietly(tmp);
                return false;
            }
            JSONObject parsedTmp = new JSONObject(new String(readAllBytes(tmp), StandardCharsets.UTF_8));
            if (requiredProjectId != null && !requiredProjectId.isEmpty()
                && !requiredProjectId.equals(parsedTmp.optString("projectId", "").trim())) {
                deleteQuietly(tmp);
                return false;
            }

            boolean hadValidDest = dest.exists() && isValidJsonFile(dest);
            if (hadValidDest) {
                backupVerifiedFile(dest, bak);
            }

            if (!replaceFileAtomicSafe(tmp, dest, bak)) {
                deleteQuietly(tmp);
                return false;
            }

            if (!dest.exists() || dest.length() != bytes.length || !expectedSha.equalsIgnoreCase(computeSha256Hex(dest))) {
                rollbackFile(dest, bak, hadValidDest);
                return false;
            }

            backupVerifiedFile(dest, bak);
            return true;
        } catch (IOException | JSONException | SecurityException e) {
            deleteQuietly(tmp);
            return false;
        }
    }

    private static JSONObject readJsonWithBackupFallback(File mainFile, File explicitBak) {
        File bak = explicitBak != null ? explicitBak : new File(mainFile.getParentFile(), mainFile.getName() + BACKUP_SUFFIX);
        if (mainFile.exists()) {
            try {
                return new JSONObject(new String(readAllBytes(mainFile), StandardCharsets.UTF_8));
            } catch (IOException | JSONException ignored) {
            }
        }
        if (bak.exists()) {
            try {
                String text = new String(readAllBytes(bak), StandardCharsets.UTF_8);
                JSONObject obj = new JSONObject(text);
                writeVerifiedUtf8WithBackup(mainFile, text, null);
                return obj;
            } catch (IOException | JSONException ignored) {
            }
        }
        return null;
    }

    private static boolean isValidJsonFile(File file) {
        try {
            if (!file.exists() || file.length() <= 0L) {
                return false;
            }
            new JSONObject(new String(readAllBytes(file), StandardCharsets.UTF_8));
            return true;
        } catch (IOException | JSONException e) {
            return false;
        }
    }

    private static void backupVerifiedFile(File source, File bakDest) throws IOException {
        if (source == null || !source.exists() || source.length() <= 0L || bakDest == null) {
            return;
        }
        String srcSha = computeSha256Hex(source);
        File bakTmp = new File(bakDest.getParentFile(), bakDest.getName() + TEMP_SUFFIX);
        deleteQuietly(bakTmp);
        copyFileSynced(source, bakTmp);
        if (!bakTmp.exists() || !srcSha.equalsIgnoreCase(computeSha256Hex(bakTmp))) {
            deleteQuietly(bakTmp);
            throw new IOException("Backup copy SHA-256 verification failed for " + source.getName());
        }
        if (!bakTmp.renameTo(bakDest)) {
            // Fallback safe swap without losing existing backup before copy finishes
            if (bakDest.exists()) {
                File oldBak = new File(bakDest.getParentFile(), bakDest.getName() + ".old");
                deleteQuietly(oldBak);
                if (bakDest.renameTo(oldBak)) {
                    if (bakTmp.renameTo(bakDest)) {
                        deleteQuietly(oldBak);
                        return;
                    }
                    oldBak.renameTo(bakDest);
                }
            }
            deleteQuietly(bakTmp);
            throw new IOException("Could not replace backup file " + bakDest.getName());
        }
    }

    /**
     * Atomically replaces dest with tmp WITHOUT ever deleting dest prior to securing a rollback path.
     */
    private static boolean replaceFileAtomicSafe(File tmp, File dest, File existingBackup) {
        if (tmp == null || !tmp.exists() || dest == null) {
            return false;
        }
        if (tmp.renameTo(dest)) {
            return true;
        }
        if (!dest.exists()) {
            return false;
        }
        File swapOld = new File(dest.getParentFile(), dest.getName() + ".old.tmp");
        deleteQuietly(swapOld);
        if (dest.renameTo(swapOld)) {
            if (tmp.renameTo(dest)) {
                deleteQuietly(swapOld);
                return true;
            }
            swapOld.renameTo(dest);
            return false;
        }
        // Only if filesystem requires deleting dest before rename AND we already verified a backup copy exists
        if (existingBackup != null && existingBackup.exists() && existingBackup.length() > 0L) {
            if (dest.delete() && tmp.renameTo(dest)) {
                return true;
            }
            try {
                copyFileSynced(existingBackup, dest);
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    private static void rollbackFile(File dest, File bak, boolean restoreFromBackup) {
        try {
            if (restoreFromBackup && bak != null && bak.exists() && bak.length() > 0L) {
                File tmp = new File(dest.getParentFile(), dest.getName() + ".rollback.tmp");
                deleteQuietly(tmp);
                copyFileSynced(bak, tmp);
                if (!tmp.renameTo(dest)) {
                    copyFileSynced(bak, dest);
                    deleteQuietly(tmp);
                }
            } else if (!restoreFromBackup) {
                deleteQuietly(dest);
            }
        } catch (IOException ignored) {
        }
    }

    private static void copyFileSynced(File src, File dst) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = new BufferedInputStream(new FileInputStream(src));
             FileOutputStream out = new FileOutputStream(dst)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.getFD().sync();
        }
    }

    private static void copyDirectoryRecursive(File srcDir, File dstDir) throws IOException {
        if (!dstDir.exists() && !dstDir.mkdirs()) {
            throw new IOException("Unable to create directory: " + dstDir);
        }
        File[] children = srcDir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            File target = new File(dstDir, child.getName());
            if (child.isDirectory()) {
                copyDirectoryRecursive(child, target);
            } else {
                copyFileSynced(child, target);
            }
        }
    }

    static void deleteDirectoryRecursive(File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        if (dir.isDirectory()) {
            File[] children = dir.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteDirectoryRecursive(child);
                }
            }
        }
        dir.delete();
    }

    private static void cleanupOrphanTempFiles(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                cleanupOrphanTempFiles(child);
            } else if (child.getName().endsWith(TEMP_SUFFIX) || child.getName().endsWith(".old")) {
                child.delete();
            }
        }
    }

    public static String computeSha256Hex(byte[] data) {
        if (data == null) {
            return "";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(data);
            return bytesToHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String computeSha256Hex(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_SIZE];
            try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return bytesToHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static String normalizeProjectId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_PROJECT_ID;
        }
        String trimmed = raw.trim();
        if (!trimmed.matches("^[a-zA-Z0-9_-]{1,64}$")) {
            return null;
        }
        return trimmed;
    }

    private File resolveProjectDir(String projectId) throws IOException {
        if (!rootDir.exists()) {
            rootDir.mkdirs();
        }
        File candidate = new File(rootDir, projectId);
        String rootCanonical = rootDir.getCanonicalPath();
        String candCanonical = candidate.getCanonicalPath();
        if (!candCanonical.startsWith(rootCanonical + File.separator)) {
            throw new SecurityException("Project path escapes repository root.");
        }
        return candidate;
    }

    private File resolveConfinedChild(File parentDir, String relativeName) throws IOException {
        if (relativeName == null || relativeName.trim().isEmpty()) {
            throw new SecurityException("Empty child path.");
        }
        File child = new File(parentDir, relativeName);
        String parentCanonical = parentDir.getCanonicalPath();
        String childCanonical = child.getCanonicalPath();
        if (!childCanonical.startsWith(parentCanonical + File.separator)) {
            throw new SecurityException("Child path escapes project directory.");
        }
        return child;
    }

    private static StreamWriteSummary writeStreamAndHash(InputStream in, File dest) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        long total = 0L;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (FileOutputStream out = new FileOutputStream(dest)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_AUDIO_BYTES) {
                    throw new IOException("Audio exceeds 50 MB size limit.");
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
            out.getFD().sync();
        }
        return new StreamWriteSummary(total, bytesToHex(digest.digest()));
    }

    private static void writeUtf8(File file, String content) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
    }

    private static byte[] readAllBytes(File file) throws IOException {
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

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    private static String sanitizeFileName(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) {
            return fallback;
        }
        String base = new File(name.trim()).getName();
        String cleaned = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static String sanitizeMimeType(String mime) {
        if (mime == null || mime.trim().isEmpty()) {
            return "audio/mpeg";
        }
        String lower = mime.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("audio/") ? lower : "audio/mpeg";
    }

    static String toIsoUtc(long millis) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date(millis));
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String joinStrings(String delimiter, List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(delimiter);
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    public static ClipMergeResult mergeClipArtifacts(JSONArray existing, JSONArray additions) {
        JSONArray merged = new JSONArray();
        List<String> duplicatePaths = new ArrayList<>();
        Set<String> identities = new HashSet<>();
        int appendedCount = 0;
        int duplicateCount = 0;

        if (existing != null) {
            for (int i = 0; i < existing.length(); i++) {
                JSONObject item = existing.optJSONObject(i);
                if (item == null) continue;
                try {
                    JSONObject copy = new JSONObject(item.toString());
                    String identity = clipIdentity(copy);
                    if (!identities.add(identity)) continue;
                    copy.put("sceneNumber", merged.length() + 1);
                    merged.put(copy);
                } catch (JSONException ignored) {
                }
            }
        }

        if (additions != null) {
            for (int i = 0; i < additions.length(); i++) {
                JSONObject item = additions.optJSONObject(i);
                if (item == null) continue;
                try {
                    JSONObject copy = new JSONObject(item.toString());
                    String identity = clipIdentity(copy);
                    if (!identities.add(identity)) {
                        duplicateCount++;
                        String path = copy.optString(
                            "relativePath", copy.optString("filePath", "")
                        );
                        if (!path.isEmpty()) duplicatePaths.add(path);
                        continue;
                    }
                    copy.put("sceneNumber", merged.length() + 1);
                    merged.put(copy);
                    appendedCount++;
                } catch (JSONException ignored) {
                }
            }
        }

        return new ClipMergeResult(merged, appendedCount, duplicateCount, duplicatePaths);
    }

    private static String clipIdentity(JSONObject item) {
        String sha = item.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
        String name = item.optString("fileName", "").trim().toLowerCase(Locale.ROOT);
        if (!sha.isEmpty() && !name.isEmpty()) return "sha:" + sha + "|name:" + name;
        if (!sha.isEmpty()) return "sha:" + sha;
        String path = item.optString("relativePath", item.optString("filePath", "")).trim();
        if (!path.isEmpty()) return "path:" + path;
        return "json:" + item.toString();
    }

    public static final class ClipMergeResult {
        public final JSONArray mergedClips;
        public final int appendedCount;
        public final int duplicateCount;
        public final List<String> duplicatePaths;

        private ClipMergeResult(
            JSONArray mergedClips,
            int appendedCount,
            int duplicateCount,
            List<String> duplicatePaths
        ) {
            this.mergedClips = mergedClips;
            this.appendedCount = appendedCount;
            this.duplicateCount = duplicateCount;
            this.duplicatePaths = duplicatePaths;
        }
    }

    private static final class StreamWriteSummary {
        final long sizeBytes;
        final String sha256Hex;

        StreamWriteSummary(long sizeBytes, String sha256Hex) {
            this.sizeBytes = sizeBytes;
            this.sha256Hex = sha256Hex;
        }
    }

    private static final class MetadataLoadResult {
        final YouTubeProject project;
        final boolean recoveredFromBackup;
        final String recoveryDetail;

        MetadataLoadResult(YouTubeProject project, boolean recoveredFromBackup, String recoveryDetail) {
            this.project = project;
            this.recoveredFromBackup = recoveredFromBackup;
            this.recoveryDetail = recoveryDetail != null ? recoveryDetail : "";
        }
    }

    private static final class AudioRecoveryOutcome {
        final boolean recovered;
        final String detail;

        AudioRecoveryOutcome(boolean recovered, String detail) {
            this.recovered = recovered;
            this.detail = detail != null ? detail : "";
        }
    }
}
