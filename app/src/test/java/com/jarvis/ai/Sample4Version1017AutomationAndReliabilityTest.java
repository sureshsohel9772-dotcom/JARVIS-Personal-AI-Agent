package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Version 1017 regression tests covering:
 * - Permanent bridge timeout fix (multi-threaded ioExecutor + non-blocking enqueue/getJobStatus/cancelJob).
 * - Persistent Vosk Hindi model manager real-% math (never invented), speed, retry backoff, status persistence, ZipSlip guard.
 * - Persistent JobStore duplicate prevention, automatic preview prerequisite queueing, restart recovery (never fakes COMPLETED).
 * - Honest preview version extraction & legacy labeling (V1015 != V1017).
 * - Sample4WordAlignmentStore v2 SHA-256 reuse & invalidation.
 * - Mixed Hindi-English forced aligner & 133-scene 623.3s master timeline A/V sync.
 * - AndroidManifest dataSync FGS declaration & byte-synced index.html Alignment Manager UI.
 */
public class Sample4Version1017AutomationAndReliabilityTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File projectRoot() throws Exception {
        File cwd = new File(".").getCanonicalFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    @Test
    public void modelManagerRealMetricsAndPersistenceRoundTrip() throws Exception {
        // Real percent is strictly -1 when total bytes are unknown (never invented!).
        assertEquals(-1, HindiAlignmentModelManager.computeRealPercent(1024L, 0L));
        assertEquals(-1, HindiAlignmentModelManager.computeRealPercent(1024L, -10L));
        assertEquals(0, HindiAlignmentModelManager.computeRealPercent(0L, 42_000_000L));
        assertEquals(50, HindiAlignmentModelManager.computeRealPercent(21_000_000L, 42_000_000L));
        assertEquals(100, HindiAlignmentModelManager.computeRealPercent(42_000_000L, 42_000_000L));
        assertEquals(100, HindiAlignmentModelManager.computeRealPercent(45_000_000L, 42_000_000L));

        assertEquals(100.0, HindiAlignmentModelManager.computeSpeedKbps(102_400L, 1_000L), 0.1);
        assertEquals(0.0, HindiAlignmentModelManager.computeSpeedKbps(0L, 1_000L), 0.001);
        assertEquals(0.0, HindiAlignmentModelManager.computeSpeedKbps(1024L, 0L), 0.001);

        assertTrue(HindiAlignmentModelManager.retryDelayMs(1) >= 1_000L);
        assertTrue(HindiAlignmentModelManager.retryDelayMs(3) <= 8_000L);

        // Persistent status JSON survives restart honestly.
        File statusFile = tmp.newFile("vosk_hindi_model_status.json");
        HindiAlignmentModelManager.ModelStatus downloading = new HindiAlignmentModelManager.ModelStatus(
            false, HindiAlignmentModelManager.STATUS_DOWNLOADING, "", "NONE", 0L,
            12_000_000L, 42_000_000L, 4_000_000L, 29, 850.5, 2, 3, "",
            "Temporary network timeout", "Will resume from 12.0 MB", 1_800_000_000_000L, "Downloading…"
        );
        HindiAlignmentModelManager.savePersistedStatus(statusFile, downloading);
        HindiAlignmentModelManager.ModelStatus reloaded = HindiAlignmentModelManager.loadPersistedStatus(statusFile);
        assertNotNull(reloaded);
        assertEquals(HindiAlignmentModelManager.STATUS_DOWNLOADING, reloaded.status);
        assertEquals(12_000_000L, reloaded.downloadedBytes);
        assertEquals(42_000_000L, reloaded.totalBytes);
        assertEquals(4_000_000L, reloaded.resumedBytes);
        assertEquals(29, reloaded.percent);
        assertEquals(2, reloaded.retryAttempt);
        assertEquals("Temporary network timeout", reloaded.lastError);

        HindiAlignmentModelManager.ModelStatus ready = new HindiAlignmentModelManager.ModelStatus(
            true, HindiAlignmentModelManager.STATUS_READY, "/data/user/0/com.jarvis.ai/files/models/vosk-model-small-hi-0.22",
            "APP_PRIVATE", 65_000_000L, "Model verified"
        );
        HindiAlignmentModelManager.savePersistedStatus(statusFile, ready);
        HindiAlignmentModelManager.ModelStatus reloadedReady = HindiAlignmentModelManager.loadPersistedStatus(statusFile);
        assertNotNull(reloadedReady);
        assertTrue(reloadedReady.ready);
        assertEquals(HindiAlignmentModelManager.STATUS_READY, reloadedReady.status);
    }

    @Test
    public void modelManagerRejectsZipSlipEntries() throws Exception {
        File zipFile = tmp.newFile("evil.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
            zos.putNextEntry(new ZipEntry("../escape.txt"));
            zos.write("bad".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        File dest = tmp.newFolder("extract");
        try {
            HindiAlignmentModelManager.unzipSafely(zipFile, dest, () -> false);
            fail("ZipSlip entry must be rejected");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() == null || !new File(dest.getParentFile(), "escape.txt").exists());
        }
    }

    @Test
    public void jobStoreDeduplicatesQueuesPrerequisitesAndRecoversRestartHonestly() throws Exception {
        File storeFile = new File(tmp.newFolder("jobs"), "jarvis_async_jobs.json");
        JarvisAlignmentJobManager.JobStore store = new JarvisAlignmentJobManager.JobStore(storeFile);

        // 1. Register alignment job and ensure duplicate request reuses exact same jobId.
        JarvisAlignmentJobManager.JobRecord align1 = store.registerOrReuse(
            JarvisAlignmentJobManager.TYPE_PREPARE_ALIGNMENT, "proj-133", Collections.emptyList(), true, ""
        );
        JarvisAlignmentJobManager.JobRecord align2 = store.registerOrReuse(
            JarvisAlignmentJobManager.TYPE_PREPARE_ALIGNMENT, "proj-133", Collections.emptyList(), true, ""
        );
        assertEquals(align1.jobId, align2.jobId);
        assertEquals(JarvisAlignmentJobManager.STATE_QUEUED, align1.state);

        // 2. Preview requested simultaneously enters WAITING_PREREQUISITES pointing to align1.jobId.
        JarvisAlignmentJobManager.JobRecord prv = store.registerOrReuse(
            JarvisAlignmentJobManager.TYPE_PREVIEW_SAMPLE3D, "proj-133", Arrays.asList(1, 30, 65, 100, 133), true, align1.jobId
        );
        assertNotEquals(align1.jobId, prv.jobId);
        assertEquals(JarvisAlignmentJobManager.STATE_WAITING_PREREQUISITES, prv.state);
        assertEquals(align1.jobId, prv.dependsOnJobId);

        // Mark align1 running, persist, then simulate process restart.
        align1.state = JarvisAlignmentJobManager.STATE_RUNNING;
        align1.processedAudioMs = 180_000L;
        align1.totalAudioMs = 623_300L;
        store.save(align1);

        // 3. Reloading after restart MUST report interrupted jobs honestly as FAILED (never COMPLETED!).
        JarvisAlignmentJobManager.JobStore restarted = new JarvisAlignmentJobManager.JobStore(storeFile);
        JarvisAlignmentJobManager.JobRecord recoveredAlign = restarted.get(align1.jobId);
        JarvisAlignmentJobManager.JobRecord recoveredPrv = restarted.get(prv.jobId);
        assertNotNull(recoveredAlign);
        assertNotNull(recoveredPrv);
        assertEquals(JarvisAlignmentJobManager.STATE_FAILED, recoveredAlign.state);
        assertTrue(recoveredAlign.isTerminal());
        assertTrue(recoveredAlign.error.contains("restart"));
        assertFalse(recoveredAlign.recoveryAction.isEmpty());
        assertEquals(180_000L, recoveredAlign.processedAudioMs);
        assertEquals(623_300L, recoveredAlign.totalAudioMs);
        assertEquals(JarvisAlignmentJobManager.STATE_FAILED, recoveredPrv.state);
        assertTrue(recoveredPrv.isTerminal());
        assertFalse(restarted.hasActiveJobs());
    }

    @Test
    public void previewVersionParsingDistinguishesLegacyV1015FromV1017() {
        assertEquals(1012, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1012_1798049216176.mp4"));
        assertEquals(1015, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1015_1799999999999.mp4"));
        assertEquals(1016, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1016_1800000000000.mp4"));
        assertEquals(1017, Sample4PreviewAccessService.extractPreviewVersionCode("JARVIS_Preview_V1017_1801000000000.mp4"));
        assertEquals(-1, Sample4PreviewAccessService.extractPreviewVersionCode("custom_preview.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_V1017_1801000000000.mp4"));
    }

    @Test
    public void cacheReuseAndInvalidationAndLongVideoSync() throws Exception {
        // Mixed Hindi-English forced alignment preserves original script tokens.
        List<Integer> nums = Arrays.asList(1, 30, 65, 100, 133);
        List<String> scripts = Arrays.asList(
            "UPI से ₹5000 बचाएं",
            "Business mindset जरूरी है",
            "AI tools सीखो",
            "SIP 15% return देती है",
            "आज ही शुरुआत करें"
        );
        List<HindiScriptForcedAligner.RecognizedWord> recognized = Arrays.asList(
            new HindiScriptForcedAligner.RecognizedWord("से", 300, 520, 0.9),
            new HindiScriptForcedAligner.RecognizedWord("बचाएं", 900, 1300, 0.92),
            new HindiScriptForcedAligner.RecognizedWord("जरूरी", 2100, 2500, 0.88),
            new HindiScriptForcedAligner.RecognizedWord("सीखो", 3300, 3650, 0.91),
            new HindiScriptForcedAligner.RecognizedWord("आज", 5100, 5350, 0.95),
            new HindiScriptForcedAligner.RecognizedWord("शुरुआत", 5500, 5900, 0.9)
        );
        HindiScriptForcedAligner.FullAlignment aln = HindiScriptForcedAligner.alignScripts(
            nums, scripts, recognized, 6_200L, null, HindiAlignmentModelManager.MODEL_ID
        );
        assertEquals(HindiScriptForcedAligner.METHOD_VOSK_PARTIAL, aln.method);
        assertTrue(aln.exactWordRatio > 0.25);

        JSONObject persisted = new JSONObject();
        persisted.put("schemaVersion", Sample4WordAlignmentStore.SCHEMA_VERSION);
        persisted.put("modelId", aln.modelId);
        persisted.put("alignmentMethod", aln.method);
        persisted.put("sourceAudioSha256", "audio_sha_v1");
        persisted.put("scriptSha256", "script_sha_v1");
        persisted.put("exactWordRatio", aln.exactWordRatio);
        persisted.put("avgConfidence", aln.avgConfidence);
        JSONObject scenesJson = new JSONObject();
        for (HindiScriptForcedAligner.SceneAlignment sa : aln.scenes) {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (HindiScriptForcedAligner.AlignedWord aw : sa.words) {
                JSONObject wo = new JSONObject();
                wo.put("word", aw.originalWord);
                wo.put("startMs", aw.startMs);
                wo.put("endMs", aw.endMs);
                wo.put("confidence", aw.confidence);
                wo.put("exactWord", aw.exactWord);
                wo.put("interpolated", aw.interpolated);
                arr.put(wo);
            }
            scenesJson.put(String.valueOf(sa.sceneNumber), arr);
        }
        persisted.put("scenes", scenesJson);
        Sample4WordAlignmentStore.LoadedAlignment loaded = Sample4WordAlignmentStore.parseFullJson(persisted);
        assertNotNull(loaded);
        assertTrue(loaded.isCacheValid("audio_sha_v1", "script_sha_v1"));
        assertFalse(loaded.isCacheValid("audio_sha_v2", "script_sha_v1"));
        assertFalse(loaded.isCacheValid("audio_sha_v1", "script_sha_v2"));

        // 133-scene 623.3s master timeline preserves ≤33ms frame grid precision & trailing AAC trim.
        MasterAudioVideoSync.MasterTimeline master = new MasterAudioVideoSync.MasterTimeline(623_300L, MasterAudioVideoSync.DEFAULT_FINAL_HOLD_MS);
        assertEquals(0L, master.masterDurationMs % 100L);
        List<Long> ptsUs = Arrays.asList(
            master.masterDurationUs - 20_000L,
            master.masterDurationUs + 5_000L,
            master.masterDurationUs + 28_000L,
            master.masterDurationUs + 50_000L
        );
        int dropped = MasterAudioVideoSync.countDroppableTrailingAacPackets(ptsUs, 623_300_000L, master.masterDurationUs);
        assertEquals("Trailing AAC padding packets strictly past master must be dropped", 3, dropped);
    }

    @Test
    public void bridgeManifestAndDashboardWiringSatisfyV1017Contracts() throws Exception {
        File root = projectRoot();
        String bridge = new String(Files.readAllBytes(new File(root, "app/src/main/java/com/jarvis/ai/JarvisBridge.java").toPath()), StandardCharsets.UTF_8);
        assertTrue("JarvisBridge must use multi-threaded ioExecutor so actions never starve each other",
            bridge.contains("Executors.newFixedThreadPool(3"));
        assertTrue(bridge.contains("ACTION_GET_JOB_STATUS = \"getJobStatus\""));
        assertTrue(bridge.contains("ACTION_CANCEL_JOB = \"cancelJob\""));
        assertTrue(bridge.contains("enqueuePrepareAlignment"));
        assertTrue(bridge.contains("enqueuePreviewSample3D"));

        String executor = new String(Files.readAllBytes(new File(root, "app/src/main/java/com/jarvis/ai/AndroidYouTubeStepExecutor.java").toPath()), StandardCharsets.UTF_8);
        assertTrue("Workflow must automatically invoke HindiVoskAlignmentService.alignProject",
            executor.contains("HindiVoskAlignmentService.alignProject"));

        String manifest = new String(Files.readAllBytes(new File(root, "app/src/main/AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("FOREGROUND_SERVICE_DATA_SYNC"));
        assertTrue(manifest.contains("JarvisBackgroundWorkService"));
        assertTrue(manifest.contains("android:foregroundServiceType=\"dataSync\""));

        String rootHtml = new String(Files.readAllBytes(new File(root, "index.html").toPath()), StandardCharsets.UTF_8);
        String assetHtml = new String(Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()), StandardCharsets.UTF_8);
        assertEquals("index.html copies must be byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("V17 / 1024"));
        assertTrue(assetHtml.contains("getJobStatus"));
        assertTrue(assetHtml.contains("cancelJob"));
        assertTrue(assetHtml.contains("Hindi Alignment Manager"));
        assertTrue(assetHtml.contains("Restored old "));
        assertTrue(assetHtml.contains("Legacy V16"));
        assertTrue(assetHtml.contains("▶ Play Preview"));
        assertTrue(assetHtml.contains("📤 Share Preview"));
        assertTrue(assetHtml.contains("💾 Save to Gallery"));

        Sample4QualityReport qr = Sample4QualityReport.evaluate(
            LocalFinalEditPlan.createNative(Arrays.asList("पहला दृश्य", "दूसरा दृश्य"), 6000L, null),
            Arrays.asList("पहला दृश्य", "दूसरा दृश्य"),
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.emptyMap()
        );
        JSONObject qrJson = qr.toJson();
        assertEquals("1.0.1524", qrJson.getString("apkVersion"));
        assertEquals(1524, qrJson.getInt("apkVersionCode"));
        assertEquals(Sample4PagePlan.MODE, qrJson.getString("rendererVersion"));
    }
}
