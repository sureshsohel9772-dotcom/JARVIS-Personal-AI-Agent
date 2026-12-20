package com.jarvis.ai;

import android.graphics.BitmapFactory;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import java.io.File;
import java.io.IOException;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Verifies generated or exported media artifacts (images, video clips, final exported MP4)
 * using file existence, readability, SHA-256 integrity, decoded dimensions, duration,
 * and audio/video track verification.
 */
public class ArtifactVerifier {

    public interface MediaProbe {
        ImageProbeResult inspectImage(File file);

        VideoProbeResult inspectVideo(File file);
    }

    public static final class ImageProbeResult {
        public final boolean readable;
        public final int width;
        public final int height;
        public final String mimeType;
        public final String detail;

        public ImageProbeResult(
            boolean readable,
            int width,
            int height,
            String mimeType,
            String detail
        ) {
            this.readable = readable;
            this.width = width;
            this.height = height;
            this.mimeType = mimeType != null ? mimeType : "";
            this.detail = detail != null ? detail : "";
        }
    }

    public static final class VideoProbeResult {
        public final boolean readable;
        public final boolean hasVideo;
        public final boolean hasAudio;
        public final long durationMs;
        public final int width;
        public final int height;
        public final String mimeType;
        public final String detail;

        public VideoProbeResult(
            boolean readable,
            boolean hasVideo,
            boolean hasAudio,
            long durationMs,
            int width,
            int height,
            String mimeType,
            String detail
        ) {
            this.readable = readable;
            this.hasVideo = hasVideo;
            this.hasAudio = hasAudio;
            this.durationMs = durationMs;
            this.width = width;
            this.height = height;
            this.mimeType = mimeType != null ? mimeType : "";
            this.detail = detail != null ? detail : "";
        }
    }

    public static final class ArtifactCheckResult {
        public final boolean verified;
        public final String status;
        public final String detail;
        public final String filePath;
        public final long sizeBytes;
        public final String sha256;
        public final int width;
        public final int height;
        public final long durationMs;
        public final boolean hasVideoTrack;
        public final boolean hasAudioTrack;
        public final String mimeType;

        private ArtifactCheckResult(
            boolean verified,
            String status,
            String detail,
            String filePath,
            long sizeBytes,
            String sha256,
            int width,
            int height,
            long durationMs,
            boolean hasVideoTrack,
            boolean hasAudioTrack,
            String mimeType
        ) {
            this.verified = verified;
            this.status = status;
            this.detail = detail != null ? detail : "";
            this.filePath = filePath != null ? filePath : "";
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256 != null ? sha256 : "";
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.hasVideoTrack = hasVideoTrack;
            this.hasAudioTrack = hasAudioTrack;
            this.mimeType = mimeType != null ? mimeType : "";
        }

        public static ArtifactCheckResult fail(String status, String detail, File file) {
            return new ArtifactCheckResult(
                false,
                status,
                detail,
                file != null ? file.getAbsolutePath() : "",
                file != null && file.exists() ? file.length() : 0L,
                "",
                0,
                0,
                0L,
                false,
                false,
                ""
            );
        }

        public static ArtifactCheckResult passImage(
            File file,
            long sizeBytes,
            String sha256,
            int width,
            int height,
            String mimeType
        ) {
            return new ArtifactCheckResult(
                true,
                "VERIFIED",
                "Image verified (" + width + "x" + height + ", " + sizeBytes + " bytes).",
                file.getAbsolutePath(),
                sizeBytes,
                sha256,
                width,
                height,
                0L,
                false,
                false,
                mimeType
            );
        }

        public static ArtifactCheckResult passVideo(
            File file,
            long sizeBytes,
            String sha256,
            VideoProbeResult video
        ) {
            return new ArtifactCheckResult(
                true,
                "VERIFIED",
                "Video verified (" + video.width + "x" + video.height + ", "
                    + video.durationMs + " ms, audio=" + video.hasAudio + ").",
                file.getAbsolutePath(),
                sizeBytes,
                sha256,
                video.width,
                video.height,
                video.durationMs,
                video.hasVideo,
                video.hasAudio,
                video.mimeType
            );
        }

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("verified", verified);
                json.put("status", status);
                json.put("detail", detail);
                json.put("filePath", filePath);
                json.put("sizeBytes", sizeBytes);
                json.put("sha256", sha256);
                json.put("width", width);
                json.put("height", height);
                json.put("durationMs", durationMs);
                json.put("hasVideoTrack", hasVideoTrack);
                json.put("hasAudioTrack", hasAudioTrack);
                json.put("mimeType", mimeType);
            } catch (JSONException ignored) {
            }
            return json;
        }
    }

    private final MediaProbe mediaProbe;

    public ArtifactVerifier() {
        this(new AndroidMediaProbe());
    }

    public ArtifactVerifier(MediaProbe mediaProbe) {
        if (mediaProbe == null) {
            throw new IllegalArgumentException("MediaProbe is required.");
        }
        this.mediaProbe = mediaProbe;
    }

    public ArtifactCheckResult verifyImageFile(File file, String expectedSha256) {
        ArtifactCheckResult basic = checkReadableFileAndHash(file, expectedSha256);
        if (basic != null && !basic.verified) {
            return basic;
        }
        String actualSha = basic != null ? basic.sha256 : "";
        long size = file.length();

        ImageProbeResult probe = mediaProbe.inspectImage(file);
        if (probe == null || !probe.readable || probe.width <= 0 || probe.height <= 0) {
            return ArtifactCheckResult.fail(
                "UNREADABLE_IMAGE",
                probe != null && !probe.detail.isEmpty()
                    ? probe.detail
                    : "Image file header or dimensions could not be decoded.",
                file
            );
        }
        return ArtifactCheckResult.passImage(file, size, actualSha, probe.width, probe.height, probe.mimeType);
    }

    public ArtifactCheckResult verifyVideoClipFile(File file, String expectedSha256) {
        return verifyVideoInternal(file, expectedSha256, false);
    }

    /** Flow delivery contract: metadata must be readable and displayed aspect ratio must be 16:9. */
    public ArtifactCheckResult verifyFlowLandscapeClipFile(File file, String expectedSha256) {
        ArtifactCheckResult verified = verifyVideoClipFile(file, expectedSha256);
        if (verified.verified && !FlowOutputQualityPolicy.isLandscape16By9(verified.width, verified.height)) {
            return ArtifactCheckResult.fail("FLOW_CLIP_ASPECT_RATIO_MISMATCH",
                "Expected landscape 16:9; downloaded video is " + verified.width + "x" + verified.height + ".", file);
        }
        return verified;
    }

    public ArtifactCheckResult verifyFinalMp4Output(File file, String expectedSha256) {
        return verifyVideoInternal(file, expectedSha256, true);
    }

    /**
     * Verifies a final exported YouTube MP4 against the approved Sample 4 production rules:
     * readable non-empty file, matching SHA-256, valid video+audio tracks, 16:9 aspect ratio,
     * minimum 720p quality, and tight A/V sync drift against the untouched Hindi voice-over.
     */
    public ArtifactCheckResult verifyFinalSample4Mp4Output(
        File file,
        String expectedSha256,
        long expectedVoiceOverDurationMs
    ) {
        ArtifactCheckResult base = verifyVideoInternal(file, expectedSha256, true);
        if (!base.verified) {
            return base;
        }
        if (!Sample4StyleProfile.isAspectRatio16By9(base.width, base.height)) {
            return ArtifactCheckResult.fail(
                "INVALID_ASPECT_RATIO",
                "Final MP4 must be 16:9 (got " + base.width + "x" + base.height + ").",
                file
            );
        }
        if (base.height < Sample4StyleProfile.MIN_EXPORT_HEIGHT) {
            return ArtifactCheckResult.fail(
                "LOW_RESOLUTION_VIDEO",
                "Final MP4 height " + base.height + "p is below minimum "
                    + Sample4StyleProfile.MIN_EXPORT_HEIGHT + "p.",
                file
            );
        }
        if (expectedVoiceOverDurationMs > 0L) {
            long driftMs = Math.abs(base.durationMs - expectedVoiceOverDurationMs);
            if (driftMs > Sample4StyleProfile.MAX_AV_SYNC_DRIFT_MS) {
                return ArtifactCheckResult.fail(
                    "AV_SYNC_DRIFT_EXCEEDED",
                    "Final MP4 duration (" + base.durationMs + "ms) drifts from original voice-over ("
                        + expectedVoiceOverDurationMs + "ms) by " + driftMs + "ms (max "
                        + Sample4StyleProfile.MAX_AV_SYNC_DRIFT_MS + "ms).",
                    file
                );
            }
        }
        return base;
    }

    private ArtifactCheckResult verifyVideoInternal(
        File file,
        String expectedSha256,
        boolean requireAudioTrack
    ) {
        ArtifactCheckResult basic = checkReadableFileAndHash(file, expectedSha256);
        if (basic != null && !basic.verified) {
            return basic;
        }
        String actualSha = basic != null ? basic.sha256 : "";
        long size = file.length();

        VideoProbeResult probe = mediaProbe.inspectVideo(file);
        if (probe == null || !probe.readable) {
            return ArtifactCheckResult.fail(
                "UNREADABLE_VIDEO",
                probe != null && !probe.detail.isEmpty()
                    ? probe.detail
                    : "Video metadata could not be read.",
                file
            );
        }
        if (!probe.hasVideo || probe.width <= 0 || probe.height <= 0) {
            return ArtifactCheckResult.fail(
                "MISSING_VIDEO_TRACK",
                "Video stream or resolution metadata missing.",
                file
            );
        }
        if (probe.durationMs <= 0L) {
            return ArtifactCheckResult.fail(
                "ZERO_DURATION_VIDEO",
                "Video duration must be greater than zero.",
                file
            );
        }
        if (requireAudioTrack && !probe.hasAudio) {
            return ArtifactCheckResult.fail(
                "MISSING_AUDIO_TRACK",
                "Final exported MP4 does not contain a readable audio track.",
                file
            );
        }
        return ArtifactCheckResult.passVideo(file, size, actualSha, probe);
    }

    private static ArtifactCheckResult checkReadableFileAndHash(File file, String expectedSha256) {
        if (file == null || !file.exists() || !file.isFile()) {
            return ArtifactCheckResult.fail("MISSING_FILE", "Artifact file does not exist.", file);
        }
        if (!file.canRead()) {
            return ArtifactCheckResult.fail("UNREADABLE_FILE", "Artifact file is not readable.", file);
        }
        long size = file.length();
        if (size <= 0L) {
            return ArtifactCheckResult.fail("EMPTY_FILE", "Artifact file is empty (0 bytes).", file);
        }
        try {
            String actualSha = ProjectRepository.computeSha256Hex(file);
            if (expectedSha256 != null && !expectedSha256.trim().isEmpty()
                && !expectedSha256.trim().equalsIgnoreCase(actualSha)) {
                return ArtifactCheckResult.fail(
                    "SHA256_MISMATCH",
                    "Artifact SHA-256 verification failed.",
                    file
                );
            }
            return new ArtifactCheckResult(
                true,
                "HASH_OK",
                "",
                file.getAbsolutePath(),
                size,
                actualSha,
                0,
                0,
                0L,
                false,
                false,
                ""
            );
        } catch (IOException e) {
            return ArtifactCheckResult.fail(
                "READ_ERROR",
                "Unable to hash artifact file: " + e.getMessage(),
                file
            );
        }
    }

    public static final class AndroidMediaProbe implements MediaProbe {

        @Override
        public ImageProbeResult inspectImage(File file) {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
                if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                    return new ImageProbeResult(false, 0, 0, opts.outMimeType, "Invalid image bounds.");
                }
                return new ImageProbeResult(
                    true,
                    opts.outWidth,
                    opts.outHeight,
                    opts.outMimeType,
                    "Image decoded."
                );
            } catch (RuntimeException e) {
                return new ImageProbeResult(
                    false,
                    0,
                    0,
                    "",
                    "Bitmap probe error: " + e.getMessage()
                );
            }
        }

        @Override
        public VideoProbeResult inspectVideo(File file) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            MediaExtractor extractor = new MediaExtractor();
            try {
                retriever.setDataSource(file.getAbsolutePath());
                String hasVideoMeta =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
                String hasAudioMeta =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
                String durationStr =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                String widthStr =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                String heightStr =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                String mimeStr =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);

                long durationMs = parseLongSafe(durationStr);
                int width = parseIntSafe(widthStr);
                int height = parseIntSafe(heightStr);
                int rotation = parseIntSafe(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
                if (Math.floorMod(rotation, 180) == 90) {
                    int originalWidth = width;
                    width = height;
                    height = originalWidth;
                }
                boolean hasVideo = "yes".equalsIgnoreCase(hasVideoMeta) || (width > 0 && height > 0);
                boolean hasAudio = "yes".equalsIgnoreCase(hasAudioMeta);

                if (!hasAudio || !hasVideo) {
                    try {
                        extractor.setDataSource(file.getAbsolutePath());
                        int count = extractor.getTrackCount();
                        for (int i = 0; i < count; i++) {
                            MediaFormat format = extractor.getTrackFormat(i);
                            String trackMime = format.getString(MediaFormat.KEY_MIME);
                            if (trackMime != null) {
                                if (trackMime.startsWith("video/")) {
                                    hasVideo = true;
                                } else if (trackMime.startsWith("audio/")) {
                                    hasAudio = true;
                                }
                            }
                        }
                    } catch (IOException | RuntimeException ignored) {
                    }
                }

                return new VideoProbeResult(
                    true,
                    hasVideo,
                    hasAudio,
                    durationMs,
                    width,
                    height,
                    mimeStr != null ? mimeStr : "video/mp4",
                    "Video metadata probed."
                );
            } catch (RuntimeException e) {
                return new VideoProbeResult(
                    false,
                    false,
                    false,
                    0L,
                    0,
                    0,
                    "",
                    "Media probe failed: " + e.getMessage()
                );
            } finally {
                try {
                    retriever.release();
                } catch (IOException | RuntimeException ignored) {
                }
                try {
                    extractor.release();
                } catch (RuntimeException ignored) {
                }
            }
        }

        private static long parseLongSafe(String raw) {
            if (raw == null || raw.trim().isEmpty()) {
                return 0L;
            }
            try {
                return Long.parseLong(raw.trim());
            } catch (NumberFormatException e) {
                return 0L;
            }
        }

        private static int parseIntSafe(String raw) {
            if (raw == null || raw.trim().isEmpty()) {
                return 0;
            }
            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }
}
