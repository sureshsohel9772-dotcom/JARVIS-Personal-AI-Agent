package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM unit tests for ArtifactVerifier using an injectable MediaProbe
 * (no Android device or hardware decoder required).
 */
public class ArtifactVerifierTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void verifyImageFileAcceptsValidDecodedImageAndDetectsShaMismatch() throws Exception {
        File img = tempFolder.newFile("scene1.png");
        byte[] content = "fake-png-bytes-1920x1080".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(img)) {
            fos.write(content);
        }
        String sha = ProjectRepository.computeSha256Hex(content);

        ArtifactVerifier verifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "unused");
            }
        });

        ArtifactCheckResult pass = verifier.verifyImageFile(img, sha);
        assertTrue(pass.verified);
        assertEquals("VERIFIED", pass.status);
        assertEquals(1920, pass.width);
        assertEquals(1080, pass.height);
        assertEquals(sha, pass.sha256);

        ArtifactCheckResult mismatch = verifier.verifyImageFile(img, "0000deadbeef");
        assertFalse(mismatch.verified);
        assertEquals("SHA256_MISMATCH", mismatch.status);
    }

    @Test
    public void verifyImageFileRejectsMissingEmptyAndCorruptImages() throws Exception {
        ArtifactVerifier verifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(false, 0, 0, "", "Header decode failed");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "unused");
            }
        });

        File missing = new File(tempFolder.getRoot(), "does_not_exist.png");
        assertEquals("MISSING_FILE", verifier.verifyImageFile(missing, "").status);

        File empty = tempFolder.newFile("empty.png");
        assertEquals("EMPTY_FILE", verifier.verifyImageFile(empty, "").status);

        File corrupt = tempFolder.newFile("corrupt.png");
        try (FileOutputStream fos = new FileOutputStream(corrupt)) {
            fos.write("corrupt".getBytes(StandardCharsets.UTF_8));
        }
        ArtifactCheckResult unreadable = verifier.verifyImageFile(corrupt, "");
        assertFalse(unreadable.verified);
        assertEquals("UNREADABLE_IMAGE", unreadable.status);
    }

    @Test
    public void verifyFinalMp4OutputRequiresVideoResolutionPositiveDurationAndAudioTrack() throws Exception {
        File mp4 = tempFolder.newFile("final_export.mp4");
        byte[] content = "mp4-container-payload".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(mp4)) {
            fos.write(content);
        }
        String sha = ProjectRepository.computeSha256Hex(content);

        // Clip without audio passes verifyVideoClipFile, but MUST FAIL verifyFinalMp4Output
        ArtifactVerifier noAudioVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(false, 0, 0, "", "");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, false, 6000L, 1920, 1080, "video/mp4", "ok");
            }
        });

        ArtifactCheckResult clipCheck = noAudioVerifier.verifyVideoClipFile(mp4, sha);
        assertTrue("Flow clip does not require audio track", clipCheck.verified);
        assertEquals(6000L, clipCheck.durationMs);

        ArtifactCheckResult finalWithoutAudio = noAudioVerifier.verifyFinalMp4Output(mp4, sha);
        assertFalse("Final MP4 MUST fail without audio track", finalWithoutAudio.verified);
        assertEquals("MISSING_AUDIO_TRACK", finalWithoutAudio.status);

        // Zero duration fails
        ArtifactVerifier zeroDurationVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(false, 0, 0, "", "");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, true, 0L, 1920, 1080, "video/mp4", "ok");
            }
        });
        assertEquals("ZERO_DURATION_VIDEO", zeroDurationVerifier.verifyFinalMp4Output(mp4, sha).status);

        // Valid MP4 with video + audio + duration > 0 passes
        ArtifactVerifier validVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(false, 0, 0, "", "");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, true, 45200L, 1920, 1080, "video/mp4", "ok");
            }
        });
        ArtifactCheckResult finalValid = validVerifier.verifyFinalMp4Output(mp4, sha);
        assertTrue(finalValid.verified);
        assertTrue(finalValid.hasVideoTrack);
        assertTrue(finalValid.hasAudioTrack);
        assertEquals(45200L, finalValid.durationMs);
        assertEquals(1920, finalValid.width);
        assertEquals(1080, finalValid.height);
        assertEquals(sha, finalValid.sha256);
    }
}
