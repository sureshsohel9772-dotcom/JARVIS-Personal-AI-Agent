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
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Thread-safe repository storing user-provided YouTube scripts and original voice-over audio
 * in app-private storage with SHA-256 integrity verification.
 * Never alters or replaces the user's original Hindi script or voice-over audio with AI content.
 */
public class ProjectRepository {

    public static final String DEFAULT_PROJECT_ID = "default_youtube_project";
    public static final int MAX_AUDIO_BYTES = 50 * 1024 * 1024;
    private static final int BUFFER_SIZE = 8192;

    private static final String PROJECTS_DIR_NAME = "jarvis_projects";
    private static final String PROJECT_JSON_NAME = "project.json";
    private static final String WORKFLOW_JSON_NAME = "workflow_artifacts.json";
    private static final String VOICE_OVER_FILE_NAME = "voiceover_original.audio";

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
        public final String voiceOverFileName;
        public final String voiceOverMimeType;
        public final String voiceOverRelativePath;
        public final long voiceOverSizeBytes;
        public final String voiceOverSha256;
        public final String savedAtIso;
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
            this.projectId = projectId;
            this.title = title;
            this.originalScript = originalScript;
            this.voiceOverFileName = voiceOverFileName;
            this.voiceOverMimeType = voiceOverMimeType;
            this.voiceOverRelativePath = voiceOverRelativePath;
            this.voiceOverSizeBytes = voiceOverSizeBytes;
            this.voiceOverSha256 = voiceOverSha256;
            this.savedAtIso = savedAtIso;
            this.updatedAtMs = updatedAtMs;
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("projectId", projectId);
                json.put("title", title);
                json.put("originalScript", originalScript);
                json.put("voiceOverFileName", voiceOverFileName);
                json.put("voiceOverMimeType", voiceOverMimeType);
                json.put("voiceOverRelativePath", voiceOverRelativePath);
                json.put("voiceOverSizeBytes", voiceOverSizeBytes);
                json.put("voiceOverSha256", voiceOverSha256);
                json.put("savedAtIso", savedAtIso);
                json.put("updatedAtMs", updatedAtMs);
            } catch (JSONException ignored) {
            }
            return json;
        }

        public static YouTubeProject fromJson(JSONObject json) {
            if (json == null) {
                return null;
            }
            return new YouTubeProject(
                json.optString("projectId", DEFAULT_PROJECT_ID),
                json.optString("title", "My YouTube Project"),
                json.optString("originalScript", ""),
                json.optString("voiceOverFileName", ""),
                json.optString("voiceOverMimeType", "audio/mpeg"),
                json.optString("voiceOverRelativePath", ""),
                json.optLong("voiceOverSizeBytes", 0L),
                json.optString("voiceOverSha256", ""),
                json.optString("savedAtIso", ""),
                json.optLong("updatedAtMs", 0L)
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

        private AudioVerificationResult(
            boolean verified,
            String status,
            String expectedSha256,
            String actualSha256,
            long sizeBytes,
            String detail
        ) {
            this.verified = verified;
            this.status = status;
            this.expectedSha256 = expectedSha256 != null ? expectedSha256 : "";
            this.actualSha256 = actualSha256 != null ? actualSha256 : "";
            this.sizeBytes = sizeBytes;
            this.detail = detail != null ? detail : "";
        }

        public static AudioVerificationResult verified(String sha256, long sizeBytes) {
            return new AudioVerificationResult(
                true,
                "VERIFIED",
                sha256,
                sha256,
                sizeBytes,
                "Voice-over audio SHA-256 verified."
            );
        }

        public static AudioVerificationResult failed(
            String status,
            String expectedSha256,
            String actualSha256,
            long sizeBytes,
            String detail
        ) {
            return new AudioVerificationResult(
                false,
                status,
                expectedSha256,
                actualSha256,
                sizeBytes,
                detail
            );
        }
    }

    public static final class ProjectResult {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final YouTubeProject project;
        public final AudioVerificationResult audioVerification;

        private ProjectResult(
            boolean ok,
            String code,
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification
        ) {
            this.ok = ok;
            this.code = code;
            this.detail = detail != null ? detail : "";
            this.project = project;
            this.audioVerification = audioVerification;
        }

        public static ProjectResult success(
            String detail,
            YouTubeProject project,
            AudioVerificationResult audioVerification
        ) {
            return new ProjectResult(true, "SUCCESS", detail, project, audioVerification);
        }

        public static ProjectResult error(String code, String detail) {
            return new ProjectResult(false, code, detail, null, null);
        }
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
            try {
                File projectDir = resolveProjectDir(projectId);
                if (!projectDir.exists() && !projectDir.mkdirs()) {
                    return ProjectResult.error("STORAGE_ERROR", "Could not create project directory.");
                }

                YouTubeProject existing = readMetadataFile(new File(projectDir, PROJECT_JSON_NAME));
                String safeTitle = (title == null || title.trim().isEmpty())
                    ? (existing != null ? existing.title : "My YouTube Project")
                    : title.trim();

                String finalVoiceName;
                String finalVoiceMime;
                String finalRelPath;
                long finalSize;
                String finalSha256;

                if (voiceStream != null) {
                    File audioDest = new File(projectDir, VOICE_OVER_FILE_NAME);
                    File audioTmp = new File(projectDir, VOICE_OVER_FILE_NAME + ".tmp");
                    StreamWriteSummary summary = writeStreamAndHash(voiceStream, audioTmp);
                    if (summary.sizeBytes <= 0) {
                        deleteQuietly(audioTmp);
                        return ProjectResult.error("EMPTY_AUDIO", "Selected voice-over audio is empty.");
                    }
                    if (!replaceFileAtomic(audioTmp, audioDest)) {
                        deleteQuietly(audioTmp);
                        return ProjectResult.error("STORAGE_ERROR", "Failed to save voice-over file.");
                    }
                    finalVoiceName = sanitizeFileName(voiceName, "voiceover.mp3");
                    finalVoiceMime = sanitizeMimeType(voiceMimeType);
                    finalRelPath = VOICE_OVER_FILE_NAME;
                    finalSize = summary.sizeBytes;
                    finalSha256 = summary.sha256Hex;
                } else if (existing != null && !existing.voiceOverSha256.isEmpty()) {
                    // Preserve user's original saved voice-over untouched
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
                YouTubeProject updated = new YouTubeProject(
                    projectId,
                    safeTitle,
                    originalScript,
                    finalVoiceName,
                    finalVoiceMime,
                    finalRelPath,
                    finalSize,
                    finalSha256,
                    toIsoUtc(now),
                    now
                );

                File jsonDest = new File(projectDir, PROJECT_JSON_NAME);
                File jsonTmp = new File(projectDir, PROJECT_JSON_NAME + ".tmp");
                writeUtf8(jsonTmp, updated.toJson().toString(2));
                if (!replaceFileAtomic(jsonTmp, jsonDest)) {
                    deleteQuietly(jsonTmp);
                    return ProjectResult.error("STORAGE_ERROR", "Failed to save project metadata.");
                }

                AudioVerificationResult audioCheck = verifyProjectAudioInternal(projectDir, updated);
                return ProjectResult.success(
                    "Project saved safely in app-private storage.",
                    updated,
                    audioCheck
                );
            } catch (IOException | JSONException | SecurityException e) {
                return ProjectResult.error("STORAGE_ERROR", "Project save failed safely: " + e.getMessage());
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
                File jsonFile = new File(projectDir, PROJECT_JSON_NAME);
                if (!jsonFile.exists()) {
                    return ProjectResult.error("PROJECT_NOT_FOUND", "No saved YouTube project found.");
                }
                YouTubeProject project = readMetadataFile(jsonFile);
                if (project == null) {
                    return ProjectResult.error("CORRUPT_METADATA", "Project metadata could not be parsed.");
                }
                AudioVerificationResult verification = verifyProjectAudioInternal(projectDir, project);
                return ProjectResult.success(
                    verification.verified
                        ? "Project loaded and voice-over SHA-256 verified."
                        : "Project loaded (" + verification.detail + ").",
                    project,
                    verification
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
                YouTubeProject project = readMetadataFile(new File(projectDir, PROJECT_JSON_NAME));
                if (project == null) {
                    return AudioVerificationResult.failed("PROJECT_NOT_FOUND", "", "", 0L, "Project not found.");
                }
                return verifyProjectAudioInternal(projectDir, project);
            } catch (IOException | SecurityException e) {
                return AudioVerificationResult.failed("STORAGE_ERROR", "", "", 0L, "Audio verification error.");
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
                YouTubeProject project = readMetadataFile(new File(projectDir, PROJECT_JSON_NAME));
                if (project == null) {
                    return null;
                }
                AudioVerificationResult check = verifyProjectAudioInternal(projectDir, project);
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
                File tmp = new File(projectDir, WORKFLOW_JSON_NAME + ".tmp");
                writeUtf8(tmp, artifacts.toString(2));
                if (!replaceFileAtomic(tmp, dest)) {
                    deleteQuietly(tmp);
                    return false;
                }
                return true;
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
                File tmp = new File(projectDir, WORKFLOW_JSON_NAME + ".tmp");
                writeUtf8(tmp, artifacts.toString(2));
                if (!replaceFileAtomic(tmp, dest)) {
                    deleteQuietly(tmp);
                    return false;
                }
                return true;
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
            File tmp = resolveConfinedChild(targetDir, safeName + ".tmp");

            try {
                byte[] buffer = new byte[BUFFER_SIZE];
                long total = 0L;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        total += read;
                        if (total > 256L * 1024L * 1024L) {
                            throw new IOException("Artifact exceeds 256 MB size cap.");
                        }
                        out.write(buffer, 0, read);
                    }
                    out.getFD().sync();
                }
                if (total <= 0L || !replaceFileAtomic(tmp, dest)) {
                    deleteQuietly(tmp);
                    throw new IOException("Failed to persist artifact file.");
                }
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
                File file = new File(projectDir, WORKFLOW_JSON_NAME);
                if (!file.exists()) {
                    return null;
                }
                String text = new String(readAllBytes(file), StandardCharsets.UTF_8);
                return new JSONObject(text);
            } catch (IOException | JSONException | SecurityException e) {
                return null;
            }
        }
    }

    private AudioVerificationResult verifyProjectAudioInternal(File projectDir, YouTubeProject project) {
        if (project.voiceOverRelativePath == null || project.voiceOverRelativePath.isEmpty()
            || project.voiceOverSha256 == null || project.voiceOverSha256.isEmpty()) {
            return AudioVerificationResult.failed(
                "NO_AUDIO",
                "",
                "",
                0L,
                "Voice-over audio has not been saved for this project."
            );
        }
        try {
            File audioFile = resolveConfinedChild(projectDir, project.voiceOverRelativePath);
            if (!audioFile.exists() || !audioFile.isFile()) {
                return AudioVerificationResult.failed(
                    "MISSING_AUDIO",
                    project.voiceOverSha256,
                    "",
                    0L,
                    "Voice-over file is missing from app-private storage."
                );
            }
            long actualSize = audioFile.length();
            if (actualSize <= 0) {
                return AudioVerificationResult.failed(
                    "EMPTY_AUDIO",
                    project.voiceOverSha256,
                    "",
                    actualSize,
                    "Voice-over file is empty."
                );
            }
            String actualHash = computeSha256Hex(audioFile);
            if (!project.voiceOverSha256.equalsIgnoreCase(actualHash)) {
                return AudioVerificationResult.failed(
                    "SHA256_MISMATCH",
                    project.voiceOverSha256,
                    actualHash,
                    actualSize,
                    "Voice-over SHA-256 verification failed: file content changed or is corrupted."
                );
            }
            return AudioVerificationResult.verified(actualHash, actualSize);
        } catch (IOException | SecurityException e) {
            return AudioVerificationResult.failed(
                "VERIFICATION_ERROR",
                project.voiceOverSha256,
                "",
                0L,
                "Failed to verify voice-over SHA-256."
            );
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

    private static YouTubeProject readMetadataFile(File jsonFile) {
        if (jsonFile == null || !jsonFile.exists()) {
            return null;
        }
        try {
            String raw = new String(readAllBytes(jsonFile), StandardCharsets.UTF_8);
            return YouTubeProject.fromJson(new JSONObject(raw));
        } catch (IOException | JSONException e) {
            return null;
        }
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

    private static boolean replaceFileAtomic(File tmp, File dest) {
        if (dest.exists() && !dest.delete()) {
            // Attempt rename directly if platform overwrites atomically
            if (tmp.renameTo(dest)) {
                return true;
            }
            return false;
        }
        return tmp.renameTo(dest);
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

    private static String toIsoUtc(long millis) {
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
}
