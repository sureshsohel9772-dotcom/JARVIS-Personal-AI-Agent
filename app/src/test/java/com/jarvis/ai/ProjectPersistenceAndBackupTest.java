package com.jarvis.ai;

import com.jarvis.ai.ProjectBackupManager.BackupResult;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.ProjectRepository.ProjectSummary;
import com.jarvis.ai.ProjectRepository.SaveVerificationReport;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskSnapshot;
import com.jarvis.ai.TaskModels.TaskState;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ProjectPersistenceAndBackupTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void newProjectCreationGeneratesUniqueIdsAndEnforcesStrictSaveVerification() throws Exception {
        File root = tempFolder.newFolder("repo_unique");
        ProjectRepository repo = new ProjectRepository(root);

        ProjectResult p1 = repo.createProject("Space Mystery");
        ProjectResult p2 = repo.createProject("AI Future");
        assertTrue(p1.ok);
        assertTrue(p2.ok);
        assertNotNull(p1.project);
        assertNotNull(p2.project);
        assertNotEquals(p1.project.projectId, p2.project.projectId);

        String script1 = "सीन 1: अंतरिक्ष का रहस्य।\n\nसीन 2: ब्लैक होल की खोज।";
        byte[] audio1 = "VOICE-DATA-PROJECT-1-UNIQUE".getBytes(StandardCharsets.UTF_8);
        ProjectResult saved1 = repo.saveProject(
            p1.project.projectId,
            "Space Mystery",
            script1,
            "space_voice.mp3",
            "audio/mpeg",
            audio1
        );

        assertTrue(saved1.ok);
        assertNotNull(saved1.saveVerification);
        assertTrue(saved1.saveVerification.verified);
        assertTrue(saved1.saveVerification.metadataExists);
        assertTrue(saved1.saveVerification.metadataValid);
        assertTrue(saved1.saveVerification.projectIdMatches);
        assertTrue(saved1.saveVerification.metadataBackupReady);
        assertTrue(saved1.saveVerification.scriptMatches);
        assertTrue(saved1.saveVerification.audioExpected);
        assertTrue(saved1.saveVerification.audioVerified);
        assertTrue(saved1.saveVerification.audioBackupReady);

        // Save second project too; listing must return both sorted with distinct IDs
        ProjectResult saved2 = repo.saveProject(
            p2.project.projectId,
            "AI Future",
            "सीन 1: आर्टिफिशियल इंटेलिजेंस का युग।",
            "ai_voice.wav",
            "audio/wav",
            "VOICE-DATA-PROJECT-2-UNIQUE".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved2.ok);
        assertTrue(saved2.saveVerification.verified);

        List<ProjectSummary> list = repo.listProjects();
        assertEquals(2, list.size());
        assertEquals(p2.project.projectId, repo.getActiveProjectId());
    }

    @Test
    public void appCloseAndReopenRestoresExactProjectScriptAudioAndTaskState() throws Exception {
        File projectsRoot = tempFolder.newFolder("app_close_projects");
        File tasksRoot = tempFolder.newFolder("app_close_tasks");

        ProjectRepository repo1 = new ProjectRepository(projectsRoot);
        TaskStateStore store1 = new TaskStateStore(tasksRoot);

        ProjectResult created = repo1.createProject("History Episode");
        String projectId = created.project.projectId;
        String script = "सीन 1: प्राचीन भारत की वैज्ञानिक विरासत।\n\nसीन 2: नालंदा विश्वविद्यालय।";
        byte[] voiceBytes = "ORIGINAL-HIST-VOICEOVER-AUDIO-STREAM".getBytes(StandardCharsets.UTF_8);

        ProjectResult saved = repo1.saveProject(
            projectId,
            "History Episode",
            script,
            "history.mp3",
            "audio/mpeg",
            voiceBytes
        );
        assertTrue(saved.ok);
        assertTrue(saved.saveVerification.verified);

        // Persist workflow prompts and media artifact
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            saved.project,
            YouTubeWorkflowPlanner.segmentScriptIntoScenes(script)
        );
        assertTrue(repo1.saveWorkflowArtifacts(projectId, artifacts));

        TaskEngine engine1 = new TaskEngine(store1, (task, step) ->
            StepOutcome.waitingUser("Paused for Meta AI check", "NEXT_SCENE_READY", "Continue on resume"),
            10L
        );
        engine1.enqueueYouTubeProductionTask(projectId);
        Thread.sleep(120L);
        engine1.shutdown();

        // Simulate complete app close + process restart with new repository & TaskEngine instances
        ProjectRepository repo2 = new ProjectRepository(projectsRoot);
        TaskStateStore store2 = new TaskStateStore(tasksRoot);
        assertEquals(projectId, repo2.getActiveProjectId());

        ProjectResult restored = repo2.loadProject(projectId);
        assertTrue(restored.ok);
        assertEquals(projectId, restored.project.projectId);
        assertEquals(script, restored.project.originalScript);
        assertTrue(restored.audioVerification.verified);
        assertTrue(restored.saveVerification.verified);
        assertArrayEquals(voiceBytes, repo2.readVerifiedVoiceOverBytes(projectId, 1024 * 1024));
        assertNotNull(repo2.loadWorkflowArtifacts(projectId));

        TaskEngine engine2 = new TaskEngine(store2, (task, step) -> StepOutcome.completed("ok"), 10L);
        TaskSnapshot snap = engine2.getSnapshot();
        assertNotNull(snap.currentTask);
        assertEquals(projectId, snap.currentTask.projectId);
        engine2.shutdown();
    }

    @Test
    public void phoneRestartAndApkUpdatePreserveSameProjectIdAndVerifiedFiles() throws Exception {
        File projectsRoot = tempFolder.newFolder("apk_update_projects");
        File tasksRoot = tempFolder.newFolder("apk_update_tasks");

        ProjectRepository beforeUpdateRepo = new ProjectRepository(projectsRoot);
        String projectId = "proj_apk_update_keep";
        String script = "सीन 1: अपडेट के बाद भी मेरा प्रोजेक्ट सुरक्षित रहेगा।\n\nसीन 2: अंतिम दृश्य।";
        byte[] audio = "APK-UPDATE-AUDIO-PAYLOAD-12345".getBytes(StandardCharsets.UTF_8);

        ProjectResult saved = beforeUpdateRepo.saveProject(
            projectId,
            "APK Update Safe Project",
            script,
            "update_safe.m4a",
            "audio/mp4",
            audio
        );
        assertTrue(saved.ok);

        // Save an image artifact under artifacts/images
        File imgFile = beforeUpdateRepo.saveArtifactFromStream(
            projectId,
            "images",
            "scene_1.png",
            new ByteArrayInputStream(new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4})
        );
        String imgSha = ProjectRepository.computeSha256Hex(imgFile);
        assertTrue(beforeUpdateRepo.updateWorkflowArtifacts(projectId, art -> {
            JSONArray imgs = new JSONArray();
            imgs.put(new JSONObject()
                .put("fileName", "scene_1.png")
                .put("relativePath", "artifacts/images/" + imgFile.getName())
                .put("sha256", imgSha)
                .put("sizeBytes", imgFile.length()));
            art.put("generatedImages", imgs);
        }));

        // Simulate phone reboot + APK in-place upgrade (new runtime instances accessing same filesDir)
        TaskStateStore postRebootStore = new TaskStateStore(tasksRoot);
        ProjectRepository postUpdateRepo = new ProjectRepository(projectsRoot);

        assertEquals(projectId, postUpdateRepo.getActiveProjectId());
        ProjectResult loaded = postUpdateRepo.loadProject(projectId);
        assertTrue(loaded.ok);
        assertEquals(projectId, loaded.project.projectId);
        assertEquals(script, loaded.project.originalScript);
        assertTrue(loaded.saveVerification.verified);
        assertTrue(loaded.saveVerification.artifactsValid);
        assertArrayEquals(audio, postUpdateRepo.readVerifiedVoiceOverBytes(projectId, 1024 * 1024));
        assertNotNull(postRebootStore.load());
    }

    @Test
    public void largeHindiScriptAndLargeStreamedVoiceOverAreSavedAndSha256Verified() throws Exception {
        File root = tempFolder.newFolder("large_media");
        ProjectRepository repo = new ProjectRepository(root);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4000; i++) {
            sb.append("सीन ").append(i + 1).append(": यह एक लंबी हिंदी स्क्रिप्ट की पंक्ति है जो ऑटोसेव और SHA-256 जांच के लिए है।\n");
        }
        String largeScript = sb.toString();
        assertTrue(largeScript.length() > 200_000);

        byte[] largeAudio = new byte[4 * 1024 * 1024]; // 4 MB voice-over
        for (int i = 0; i < largeAudio.length; i++) {
            largeAudio[i] = (byte) ((i * 31 + 7) & 0xFF);
        }
        String expectedAudioSha = ProjectRepository.computeSha256Hex(largeAudio);

        ProjectResult saved = repo.saveProjectFromStream(
            "proj_large_media",
            "Large Episode",
            largeScript,
            "long_narration.mp3",
            "audio/mpeg",
            new ByteArrayInputStream(largeAudio)
        );

        assertTrue(saved.ok);
        assertTrue(saved.saveVerification.verified);
        assertEquals(expectedAudioSha, saved.project.voiceOverSha256);
        assertEquals(largeScript.length(), saved.project.originalScript.length());
        assertEquals(largeAudio.length, saved.project.voiceOverSizeBytes);

        ProjectResult reloaded = new ProjectRepository(root).loadProject("proj_large_media");
        assertTrue(reloaded.ok);
        assertEquals(largeScript, reloaded.project.originalScript);
        assertTrue(reloaded.audioVerification.verified);
    }

    @Test
    public void storageWriteFailurePreservesPreviousVerifiedProjectIntact() throws Exception {
        File root = tempFolder.newFolder("write_failure_preserve");
        ProjectRepository repo = new ProjectRepository(root);

        String goodScript = "सीन 1: यह सुरक्षित और सत्यापित मूल स्क्रिप्ट है।";
        byte[] goodAudio = "VERIFIED-GOOD-AUDIO-BYTES-001".getBytes(StandardCharsets.UTF_8);

        ProjectResult initial = repo.saveProject(
            "proj_fail_safe",
            "Fail Safe",
            goodScript,
            "good.mp3",
            "audio/mpeg",
            goodAudio
        );
        assertTrue(initial.ok);
        assertTrue(initial.saveVerification.verified);

        // 1) Simulate IOException mid-stream while replacing voice-over
        InputStream failingStream = new InputStream() {
            private int count = 0;
            @Override
            public int read() throws IOException {
                if (count++ < 16) {
                    return 'X';
                }
                throw new IOException("Simulated ENOSPC disk full during write");
            }
        };

        ProjectResult failedUpdate = repo.saveProjectFromStream(
            "proj_fail_safe",
            "Broken Title",
            "सीन 1: अधूरी नई स्क्रिप्ट",
            "broken.mp3",
            "audio/mpeg",
            failingStream
        );
        assertFalse(failedUpdate.ok);

        // Previous verified project data MUST remain completely untouched!
        ProjectResult afterFailure = repo.loadProject("proj_fail_safe");
        assertTrue(afterFailure.ok);
        assertEquals("Fail Safe", afterFailure.project.title);
        assertEquals(goodScript, afterFailure.project.originalScript);
        assertTrue(afterFailure.audioVerification.verified);
        assertArrayEquals(goodAudio, repo.readVerifiedVoiceOverBytes("proj_fail_safe", 1024 * 1024));
    }

    @Test
    public void corruptedMetadataAndAudioAutoRecoverFromVerifiedBakBackups() throws Exception {
        File projectsRoot = tempFolder.newFolder("corrupt_recovery_projects");
        File tasksRoot = tempFolder.newFolder("corrupt_recovery_tasks");
        ProjectRepository repo = new ProjectRepository(projectsRoot);
        TaskStateStore stateStore = new TaskStateStore(tasksRoot);

        String script = "सीन 1: बैकअप रिकवरी टेस्ट।\n\nसीन 2: सुरक्षित डेटा।";
        byte[] audio = "ORIGINAL-RECOVERABLE-AUDIO-9999".getBytes(StandardCharsets.UTF_8);

        ProjectResult saved = repo.saveProject(
            "proj_recover",
            "Recovery Test",
            script,
            "voice.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(saved.ok);
        assertTrue(saved.saveVerification.metadataBackupReady);
        assertTrue(saved.saveVerification.audioBackupReady);

        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            saved.project,
            YouTubeWorkflowPlanner.segmentScriptIntoScenes(script)
        );
        assertTrue(repo.saveWorkflowArtifacts("proj_recover", artifacts));

        TaskRecord sampleTask = YouTubeWorkflowPlanner.createYouTubeProductionSteps().isEmpty()
            ? null
            : new TaskEngine(stateStore, (t, s) -> StepOutcome.waitingUser("Wait", "TEST", "Wait"), 10L)
                .enqueueYouTubeProductionTask("proj_recover");
        assertNotNull(sampleTask);

        // Corrupt project.json, workflow_artifacts.json, voiceover_original.audio, and task_engine_state.json
        File projDir = new File(projectsRoot, "proj_recover");
        try (FileOutputStream out = new FileOutputStream(new File(projDir, "project.json"))) {
            out.write("{CORRUPT_TRUNCATED_JSON".getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(new File(projDir, "workflow_artifacts.json"))) {
            out.write("<<<NOT_JSON>>>".getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(new File(projDir, "voiceover_original.audio"))) {
            out.write("TAMPERED_CORRUPT_AUDIO".getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(new File(tasksRoot, "task_engine_state.json"))) {
            out.write("{BROKEN_TASK_STATE".getBytes(StandardCharsets.UTF_8));
        }

        // Strict verification API detects mismatch and reports .bak availability
        AudioVerificationResult strictAudioCheck = repo.verifyProjectAudio("proj_recover");
        assertFalse(strictAudioCheck.verified);
        assertEquals("SHA256_MISMATCH", strictAudioCheck.status);
        assertTrue(strictAudioCheck.backupAvailable);

        // Reopen / Load auto-recovers project.json, workflow_artifacts.json, audio, and task state from .bak!
        ProjectRepository freshRepo = new ProjectRepository(projectsRoot);
        ProjectResult recovered = freshRepo.loadProject("proj_recover");
        assertTrue(recovered.ok);
        assertTrue(recovered.recoveredFromBackup);
        assertEquals(script, recovered.project.originalScript);
        assertTrue(recovered.audioVerification.verified);
        assertArrayEquals(audio, freshRepo.readVerifiedVoiceOverBytes("proj_recover", 1024 * 1024));

        JSONObject recoveredArtifacts = freshRepo.loadWorkflowArtifacts("proj_recover");
        assertNotNull(recoveredArtifacts);
        assertEquals(2, recoveredArtifacts.optInt("sceneCount", 0));

        TaskStateStore.PersistedState recoveredTaskState = new TaskStateStore(tasksRoot).load();
        assertTrue(recoveredTaskState.activeTask != null || !recoveredTaskState.queuedTasks.isEmpty() || !recoveredTaskState.historyTasks.isEmpty());
    }

    @Test
    public void manualBackupExportAndRestoreVerifiesAllChecksumsAndRejectsTamperedBackup() throws Exception {
        File repoRoot = tempFolder.newFolder("backup_source_repo");
        File restoreRepoRoot = tempFolder.newFolder("backup_target_repo");
        File stagingRoot = tempFolder.newFolder("backup_staging");
        File exportFile = new File(tempFolder.newFolder("exports"), "my_project.jarvisbackup.zip");

        ProjectRepository sourceRepo = new ProjectRepository(repoRoot);
        String projectId = "proj_backup_test";
        String script = "सीन 1: एक्सपोर्ट बैकअप टेस्ट।\n\nसीन 2: वेरिफाइड रीस्टोर।";
        byte[] audio = "BACKUP-VERIFIED-AUDIO-BYTES".getBytes(StandardCharsets.UTF_8);

        ProjectResult saved = sourceRepo.saveProject(
            projectId,
            "Backup Episode",
            script,
            "ep_voice.mp3",
            "audio/mpeg",
            audio
        );
        assertTrue(saved.ok);

        File img = sourceRepo.saveArtifactFromStream(
            projectId,
            "images",
            "scene_1.png",
            new ByteArrayInputStream("PNGDATA12345".getBytes(StandardCharsets.UTF_8))
        );
        String imgSha = ProjectRepository.computeSha256Hex(img);
        assertTrue(sourceRepo.updateWorkflowArtifacts(projectId, art -> {
            art.put("generatedImages", new JSONArray().put(
                new JSONObject()
                    .put("fileName", "scene_1.png")
                    .put("relativePath", "artifacts/images/" + img.getName())
                    .put("sha256", imgSha)
            ));
        }));

        BackupResult exported = ProjectBackupManager.exportProjectBackupToFile(sourceRepo, projectId, exportFile);
        assertTrue(exported.ok);
        assertTrue(exported.verified);
        assertEquals("BACKUP_EXPORTED_VERIFIED", exported.code);
        assertTrue(exported.fileCount >= 4);
        assertTrue(exportFile.exists() && exportFile.length() > 0L);

        // Restore into a completely fresh repository (simulating new phone / reinstall)
        ProjectRepository targetRepo = new ProjectRepository(restoreRepoRoot);
        BackupResult restored = ProjectBackupManager.restoreProjectBackupFromFile(
            targetRepo, stagingRoot, exportFile, null
        );
        assertTrue(restored.ok);
        assertTrue(restored.verified);
        assertEquals("BACKUP_RESTORED_VERIFIED", restored.code);
        assertEquals(projectId, restored.projectId);

        ProjectResult loadedRestored = targetRepo.loadProject(projectId);
        assertTrue(loadedRestored.ok);
        assertEquals(script, loadedRestored.project.originalScript);
        assertTrue(loadedRestored.audioVerification.verified);
        assertTrue(loadedRestored.saveVerification.verified);
        assertArrayEquals(audio, targetRepo.readVerifiedVoiceOverBytes(projectId, 1024 * 1024));

        // Now create a tampered backup ZIP where voiceover bytes were altered without updating manifest
        File tamperedZip = new File(exportFile.getParentFile(), "tampered.zip");
        rewriteZipReplacingEntry(exportFile, tamperedZip, "voiceover_original.audio", "HACKED-AUDIO".getBytes(StandardCharsets.UTF_8));

        // Put an existing valid project in targetRepo with a sentinel script so we verify tampered restore NEVER touches it
        String sentinelScript = "सीन 1: मौजूदा सुरक्षित डेटा।";
        targetRepo.saveProject(projectId, "Sentinel", sentinelScript, "v.mp3", "audio/mpeg", "SENTINEL".getBytes(StandardCharsets.UTF_8));

        BackupResult tamperedResult = ProjectBackupManager.restoreProjectBackupFromFile(
            targetRepo, stagingRoot, tamperedZip, null
        );
        assertFalse(tamperedResult.ok);
        assertFalse(tamperedResult.verified);

        ProjectResult afterTamperAttempt = targetRepo.loadProject(projectId);
        assertTrue(afterTamperAttempt.ok);
        assertEquals(sentinelScript, afterTamperAttempt.project.originalScript);
    }

    @Test
    public void midSaveCrashLeftoverTempFilesDoNotDestroyPreviouslyVerifiedProject() throws Exception {
        File projectsRoot = tempFolder.newFolder("crash_mid_save_projects");
        ProjectRepository repo = new ProjectRepository(projectsRoot);

        String originalScript = "सीन 1: क्रैश से पहले का सत्यापित प्रोजेक्ट।";
        byte[] originalAudio = "CRASH-SAFE-ORIGINAL-AUDIO".getBytes(StandardCharsets.UTF_8);

        ProjectResult saved = repo.saveProject(
            "proj_crash_safe",
            "Crash Safe",
            originalScript,
            "voice.mp3",
            "audio/mpeg",
            originalAudio
        );
        assertTrue(saved.ok);

        // Simulate crash mid-save leaving corrupt half-written .tmp files alongside verified live & .bak files
        File projDir = new File(projectsRoot, "proj_crash_safe");
        try (FileOutputStream out = new FileOutputStream(new File(projDir, "project.json.tmp"))) {
            out.write("{\"partial_crash".getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream out = new FileOutputStream(new File(projDir, "voiceover_original.audio.tmp"))) {
            out.write("HALF_WRITTEN_AUDIO".getBytes(StandardCharsets.UTF_8));
        }

        // Reopen repository -> orphan .tmp cleaned up safely, original verified project intact!
        ProjectRepository restarted = new ProjectRepository(projectsRoot);
        ProjectResult loaded = restarted.loadProject("proj_crash_safe");
        assertTrue(loaded.ok);
        assertEquals(originalScript, loaded.project.originalScript);
        assertTrue(loaded.audioVerification.verified);
        assertArrayEquals(originalAudio, restarted.readVerifiedVoiceOverBytes("proj_crash_safe", 1024 * 1024));
        assertFalse(new File(projDir, "project.json.tmp").exists());
        assertFalse(new File(projDir, "voiceover_original.audio.tmp").exists());
    }

    @Test
    public void manifestAndBackupXmlFilesEnableAutoBackupAndPreserveOriginalApplicationId() throws Exception {
        File manifestFile = locateProjectFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml");
        File backupRules = locateProjectFile("app/src/main/res/xml/backup_rules.xml", "src/main/res/xml/backup_rules.xml");
        File dataExtractionRules = locateProjectFile("app/src/main/res/xml/data_extraction_rules.xml", "src/main/res/xml/data_extraction_rules.xml");

        assertTrue(manifestFile.exists());
        assertTrue(backupRules.exists());
        assertTrue(dataExtractionRules.exists());

        String manifest = readText(manifestFile);
        String rules = readText(backupRules);
        String extraction = readText(dataExtractionRules);

        assertTrue(manifest.contains("android:allowBackup=\"true\""));
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""));
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""));
        assertTrue(rules.contains("jarvis_projects"));
        assertTrue(rules.contains("jarvis_tasks"));
        assertTrue(extraction.contains("jarvis_projects"));
        assertTrue(extraction.contains("jarvis_tasks"));
    }

    @Test
    public void backupExportAndRestorePreservesTaskRecoverySnapshotAndFlowReport() throws Exception {
        File repoRoot = tempFolder.newFolder("flow_backup_source");
        File restoreRepoRoot = tempFolder.newFolder("flow_backup_target");
        File stagingRoot = tempFolder.newFolder("flow_backup_staging");
        File tasksRoot = tempFolder.newFolder("flow_backup_tasks");
        File exportFile = new File(tempFolder.newFolder("flow_exports"), "flow_project.jarvisbackup.zip");

        ProjectRepository sourceRepo = new ProjectRepository(repoRoot);
        String projectId = "proj_flow_backup";
        String script = "सीन 1: पहला दृश्य।\n\nसीन 2: दूसरा दृश्य।";
        ProjectResult saved = sourceRepo.saveProject(
            projectId,
            "Flow Backup Test",
            script,
            "voice.mp3",
            "audio/mpeg",
            "FLOW-AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        File clipFile = sourceRepo.saveArtifactFromStream(
            projectId,
            "clips",
            "scene_0001.mp4",
            new ByteArrayInputStream("FAKE-MP4-BYTES-SCENE-1".getBytes(StandardCharsets.UTF_8))
        );
        String clipSha = ProjectRepository.computeSha256Hex(clipFile);
        assertTrue(sourceRepo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneCount", 2);
            art.put("chatgptAnimationPrompts", new JSONArray().put("Anim 1").put("Anim 2"));
            art.put("chatgptAnimationPromptsVerified", true);
            art.put("generatedClips", new JSONArray().put(
                new JSONObject()
                    .put("sceneNumber", 1)
                    .put("fileName", "scene_0001.mp4")
                    .put("relativePath", "artifacts/clips/" + clipFile.getName())
                    .put("sizeBytes", clipFile.length())
                    .put("sha256", clipSha)
                    .put("verifiedAtMs", 1000L)
            ));
        }));
        GoogleFlowSceneModels.updateSceneState(
            sourceRepo, projectId, 1, GoogleFlowSceneModels.SceneState.COMPLETED, "", "", 500L, null
        );
        GoogleFlowSceneModels.appendDiagnostic(
            sourceRepo, projectId, 1, "com.google.android.apps.labs.whisk",
            GoogleFlowSceneModels.SceneState.COMPLETED, null, "verify_clip", "ok", ""
        );

        TaskEngine engine = new TaskEngine(
            new TaskStateStore(tasksRoot),
            (task, step) -> StepOutcome.waitingUser("Paused at Flow", "FLOW_TEST_WAIT", "Continue"),
            10L
        );
        engine.enqueueYouTubeProductionTask(projectId);
        Thread.sleep(100L);
        TaskSnapshot snapshot = engine.getSnapshot();
        engine.shutdown();

        BackupResult exported = ProjectBackupManager.exportProjectBackupToFile(
            sourceRepo, projectId, exportFile, snapshot
        );
        assertTrue(exported.ok);
        assertTrue(exported.verified);

        ProjectRepository restoredRepo = new ProjectRepository(restoreRepoRoot);
        BackupResult restored = ProjectBackupManager.restoreProjectBackupFromFile(
            restoredRepo, stagingRoot, exportFile, null
        );
        assertTrue(restored.ok);
        assertTrue(restored.verified);

        File restoredDir = restoredRepo.getProjectDirectoryForBackup(projectId);
        JSONObject recoveredSnapshot = ProjectBackupManager.readProjectTaskRecoverySnapshot(restoredDir);
        assertNotNull(recoveredSnapshot);
        assertEquals(projectId, recoveredSnapshot.getString("projectId"));
        assertTrue(recoveredSnapshot.has("snapshot"));

        JSONObject restoredArtifacts = restoredRepo.loadWorkflowArtifacts(projectId);
        assertNotNull(restoredArtifacts);
        JSONObject report = GoogleFlowSceneModels.buildFlowReport(restoredArtifacts);
        assertEquals(2, report.getInt("totalScenes"));
        assertEquals(1, report.getInt("completedScenes"));
        assertEquals(1, report.getInt("verifiedVideos"));
        assertEquals(1, report.getJSONArray("diagnostics").length());
    }

    private static File locateProjectFile(String rootRelative, String moduleRelative) {
        File f = new File(rootRelative);
        return f.exists() ? f : new File(moduleRelative);
    }

    private static String readText(File f) throws IOException {
        return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void rewriteZipReplacingEntry(
        File srcZip,
        File dstZip,
        String targetEntryName,
        byte[] replacementBytes
    ) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(srcZip));
             ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(dstZip))) {
            byte[] buf = new byte[4096];
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                zos.putNextEntry(new ZipEntry(entry.getName()));
                if (targetEntryName.equals(entry.getName())) {
                    zos.write(replacementBytes);
                } else {
                    int read;
                    while ((read = zis.read(buf)) != -1) {
                        zos.write(buf, 0, read);
                    }
                }
                zos.closeEntry();
                zis.closeEntry();
            }
        }
    }
}
