package com.jarvis.ai;

import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ProjectRepositoryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void saveAndRestorePreservesHindiScriptAndVerifiesAudioSha256() throws Exception {
        File root = tempFolder.newFolder("projects");
        ProjectRepository repo = new ProjectRepository(root);

        String originalHindiScript = "नमस्ते दोस्तों! आज हम अंतरिक्ष के सबसे बड़े रहस्य की बात करेंगे।\n\nदूसरा दृश्य शुरू होता है।";
        byte[] originalAudio = "ID3-MOCK-ORIGINAL-VOICEOVER-AUDIO-BYTES-1234567890".getBytes(StandardCharsets.UTF_8);
        String expectedSha = ProjectRepository.computeSha256Hex(originalAudio);

        ProjectResult saved = repo.saveProject(
            "default_youtube_project",
            "Space Mystery Video",
            originalHindiScript,
            "voice_hindi.mp3",
            "audio/mpeg",
            originalAudio
        );

        assertTrue(saved.ok);
        assertNotNull(saved.project);
        assertEquals(expectedSha, saved.project.voiceOverSha256);
        assertNotNull(saved.audioVerification);
        assertTrue(saved.audioVerification.verified);

        // Recreate repository instance pointing to same app-private dir
        ProjectRepository reopenedRepo = new ProjectRepository(root);
        ProjectResult loaded = reopenedRepo.loadProject("default_youtube_project");

        assertTrue(loaded.ok);
        assertNotNull(loaded.project);
        assertEquals(originalHindiScript, loaded.project.originalScript);
        assertEquals("voice_hindi.mp3", loaded.project.voiceOverFileName);
        assertEquals(expectedSha, loaded.project.voiceOverSha256);
        assertTrue(loaded.audioVerification.verified);

        byte[] loadedBytes = reopenedRepo.readVerifiedVoiceOverBytes("default_youtube_project", 1024 * 1024);
        assertArrayEquals(originalAudio, loadedBytes);
    }

    @Test
    public void audioTamperingOrCorruptionIsDetectedBySha256Verification() throws Exception {
        File root = tempFolder.newFolder("projects_tamper");
        ProjectRepository repo = new ProjectRepository(root);

        byte[] audio = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        ProjectResult saved = repo.saveProject(
            "proj_tamper",
            "Test",
            "मेरी मूल स्क्रिप्ट",
            "voice.wav",
            "audio/wav",
            audio
        );
        assertTrue(saved.ok);

        File storedAudio = new File(new File(root, "proj_tamper"), "voiceover_original.audio");
        assertTrue(storedAudio.exists());
        try (FileOutputStream out = new FileOutputStream(storedAudio)) {
            out.write(new byte[]{9, 9, 9, 9, 9, 9, 9, 9});
        }

        AudioVerificationResult check = repo.verifyProjectAudio("proj_tamper");
        assertFalse(check.verified);
        assertEquals("SHA256_MISMATCH", check.status);

        // Deleted audio should fail as MISSING_AUDIO
        assertTrue(storedAudio.delete());
        AudioVerificationResult missingCheck = repo.verifyProjectAudio("proj_tamper");
        assertFalse(missingCheck.verified);
        assertEquals("MISSING_AUDIO", missingCheck.status);
    }

    @Test
    public void workflowArtifactsAndScriptUpdatesNeverOverwriteOriginalVoiceOverOrScript() throws Exception {
        File root = tempFolder.newFolder("projects_artifacts");
        ProjectRepository repo = new ProjectRepository(root);

        String originalScript = "पहला सीन: सूरज की रोशनी।\nदूसरा सीन: पृथ्वी का वातावरण।";
        byte[] originalAudio = new byte[]{42, 43, 44, 45, 46};

        ProjectResult saved = repo.saveProject(
            "proj_preserve",
            "Science Episode",
            originalScript,
            "narrator.m4a",
            "audio/mp4",
            originalAudio
        );
        assertTrue(saved.ok);

        // Save generated scene artifacts separately
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            saved.project,
            YouTubeWorkflowPlanner.segmentScriptIntoScenes(saved.project.originalScript)
        );
        assertTrue(repo.saveWorkflowArtifacts("proj_preserve", artifacts));

        // Update title/script note without uploading new audio -> preserves original voice-over file untouched
        ProjectResult scriptResave = repo.saveProject(
            "proj_preserve",
            "Science Episode Updated",
            originalScript,
            "",
            "",
            null
        );
        assertTrue(scriptResave.ok);
        assertTrue(scriptResave.audioVerification.verified);
        assertEquals(originalScript, scriptResave.project.originalScript);
        assertTrue(Arrays.equals(
            originalAudio,
            repo.readVerifiedVoiceOverBytes("proj_preserve", 1024 * 1024)
        ));
    }

    @Test
    public void clipMergeAppendsInSceneOrderAndDeduplicatesBySha256() throws Exception {
        JSONArray existing = new JSONArray();
        JSONObject first = new JSONObject();
        first.put("relativePath", "artifacts/clips/scene_1.mp4");
        first.put("sha256", "same-sha");
        first.put("sceneNumber", 9);
        existing.put(first);

        JSONArray additions = new JSONArray();
        JSONObject duplicate = new JSONObject();
        duplicate.put("relativePath", "artifacts/clips/duplicate-copy.mp4");
        duplicate.put("sha256", "same-sha");
        additions.put(duplicate);

        JSONObject second = new JSONObject();
        second.put("relativePath", "artifacts/clips/scene_2.mp4");
        second.put("sha256", "second-sha");
        additions.put(second);

        ProjectRepository.ClipMergeResult result =
            ProjectRepository.mergeClipArtifacts(existing, additions);

        assertEquals(2, result.mergedClips.length());
        assertEquals(1, result.appendedCount);
        assertEquals(1, result.duplicateCount);
        assertEquals(
            "artifacts/clips/duplicate-copy.mp4",
            result.duplicatePaths.get(0)
        );
        assertEquals(1, result.mergedClips.getJSONObject(0).optInt("sceneNumber"));
        assertEquals(2, result.mergedClips.getJSONObject(1).optInt("sceneNumber"));
        assertEquals(
            "second-sha",
            result.mergedClips.getJSONObject(1).optString("sha256")
        );
    }

    @Test
    public void invalidOrEscapingProjectIdsAreRejected() throws Exception {
        File root = tempFolder.newFolder("projects_security");
        ProjectRepository repo = new ProjectRepository(root);

        ProjectResult traversal = repo.saveProject(
            "../outside",
            "Bad",
            "Script",
            "a.mp3",
            "audio/mpeg",
            new byte[]{1, 2}
        );
        assertFalse(traversal.ok);
        assertEquals("INVALID_PROJECT_ID", traversal.code);
    }
}
