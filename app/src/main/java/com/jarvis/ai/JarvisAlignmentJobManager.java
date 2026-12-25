package com.jarvis.ai;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Persistent, non-blocking background job orchestrator for V1017.
 *
 * Eliminates BOTH reported bridge timeouts (`prepareHindiAlignment` and `previewSample3D`):
 * - Every long-running request returns an immediate acknowledgement with a persistent `jobId`.
 * - Runs completely off the UI thread and off `JarvisBridge.ioExecutor` on dedicated workers.
 * - Uses `JarvisBackgroundWorkService` (Android 16 dataSync FGS) for active background work.
 * - Persists job states to `filesDir/jobs/jarvis_async_jobs.json` for reload/restart recovery.
 * - Deduplicates concurrent alignment/preview requests for the same project.
 * - Automatically queues `PREVIEW_SAMPLE3D` behind an active `PREPARE_ALIGNMENT` job and
 *   automatically runs the preview as soon as alignment/model prerequisites complete!
 * - Always publishes a terminal state (`COMPLETED`, `FAILED`, or `CANCELLED`) — never hangs silently.
 */
final class JarvisAlignmentJobManager {

    static final String TYPE_PREPARE_ALIGNMENT = "PREPARE_ALIGNMENT";
    static final String TYPE_PREVIEW_SAMPLE3D = "PREVIEW_SAMPLE3D";

    static final String STATE_QUEUED = "QUEUED";
    static final String STATE_WAITING_PREREQUISITES = "WAITING_PREREQUISITES";
    static final String STATE_RUNNING = "RUNNING";
    static final String STATE_COMPLETED = "COMPLETED";
    static final String STATE_FAILED = "FAILED";
    static final String STATE_CANCELLED = "CANCELLED";

    static final int MAX_PERSISTED_JOBS = 12;

    static final class JobRecord {
        final String jobId;
        final String jobType;
        final String projectId;
        volatile String state;
        volatile String phase;
        volatile int percent; // -1 when indeterminate / unknown (never invented!)
        volatile String detail;
        volatile long processedAudioMs;
        volatile long totalAudioMs;
        volatile double exactWordRatio;
        volatile double avgConfidence;
        volatile String modelStatus;
        volatile String alignmentMethod;
        volatile String error;
        volatile String recoveryAction;
        final List<Integer> sceneNumbers;
        volatile boolean allowModelDownload;
        volatile String dependsOnJobId;
        final long createdAtMs;
        volatile long updatedAtMs;
        volatile JSONObject resultPayload;
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);

        JobRecord(String jobId, String jobType, String projectId, String state, String phase,
                  int percent, String detail, List<Integer> sceneNumbers, boolean allowModelDownload,
                  String dependsOnJobId, long createdAtMs) {
            this.jobId = jobId;
            this.jobType = jobType;
            this.projectId = projectId == null ? "" : projectId;
            this.state = state;
            this.phase = phase == null ? "" : phase;
            this.percent = percent;
            this.detail = detail == null ? "" : detail;
            this.sceneNumbers = sceneNumbers == null ? Collections.emptyList() : new ArrayList<>(sceneNumbers);
            this.allowModelDownload = allowModelDownload;
            this.dependsOnJobId = dependsOnJobId == null ? "" : dependsOnJobId;
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = createdAtMs;
        }

        boolean isTerminal() {
            return STATE_COMPLETED.equals(state) || STATE_FAILED.equals(state) || STATE_CANCELLED.equals(state);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("jobId", jobId);
                o.put("jobType", jobType);
                o.put("projectId", projectId);
                o.put("state", state);
                o.put("phase", phase);
                o.put("percent", percent);
                o.put("detail", detail);
                o.put("processedAudioMs", processedAudioMs);
                o.put("totalAudioMs", totalAudioMs);
                o.put("exactWordRatio", Math.round(exactWordRatio * 1000.0) / 1000.0);
                o.put("avgConfidence", Math.round(avgConfidence * 1000.0) / 1000.0);
                o.put("modelStatus", modelStatus == null ? "" : modelStatus);
                o.put("alignmentMethod", alignmentMethod == null ? "" : alignmentMethod);
                o.put("error", error == null ? "" : error);
                o.put("recoveryAction", recoveryAction == null ? "" : recoveryAction);
                o.put("dependsOnJobId", dependsOnJobId);
                o.put("createdAtMs", createdAtMs);
                o.put("updatedAtMs", updatedAtMs);
                o.put("terminal", isTerminal());
                o.put("engineVersion", JarvisVersionInfo.ENGINE_VERSION);
                o.put("engineVersionCode", JarvisVersionInfo.ENGINE_CODE);
                o.put("apkVersion", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
                o.put("apkVersionCode", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
                o.put("rendererVersion", Sample4PagePlan.MODE);
                JSONArray arr = new JSONArray();
                for (int s : sceneNumbers) arr.put(s);
                o.put("sceneNumbers", arr);
                if (resultPayload != null) {
                    o.put("result", resultPayload);
                }
            } catch (JSONException ignored) {}
            return o;
        }
    }

    /** Pure-Java persistent job store used both by Android runtime and JVM unit tests. */
    static final class JobStore {
        private final File storeFile;
        private final Object lock = new Object();
        private final LinkedHashMap<String, JobRecord> jobs = new LinkedHashMap<>();

        JobStore(File storeFile) {
            this.storeFile = storeFile;
            loadLocked();
        }

        JobRecord findActive(String jobType, String projectId) {
            synchronized (lock) {
                for (JobRecord j : jobs.values()) {
                    if (!j.isTerminal() && jobType.equals(j.jobType) && projectId.equals(j.projectId)) {
                        return j;
                    }
                }
                return null;
            }
        }

        JobRecord get(String jobId) {
            if (jobId == null || jobId.isEmpty()) return null;
            synchronized (lock) {
                return jobs.get(jobId);
            }
        }

        JobRecord registerOrReuse(String jobType, String projectId, List<Integer> scenes,
                                  boolean allowDownload, String dependsOnJobId) {
            synchronized (lock) {
                JobRecord existing = findActive(jobType, projectId);
                if (existing != null) return existing;
                String prefix = TYPE_PREVIEW_SAMPLE3D.equals(jobType) ? "prv_" : "aln_";
                String id = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
                String initState = (dependsOnJobId != null && !dependsOnJobId.isEmpty())
                    ? STATE_WAITING_PREREQUISITES : STATE_QUEUED;
                String initDetail = STATE_WAITING_PREREQUISITES.equals(initState)
                    ? "Queued automatically behind active Hindi alignment (" + dependsOnJobId + ")…"
                    : "Queued for background execution…";
                JobRecord rec = new JobRecord(id, jobType, projectId, initState, initState, -1,
                    initDetail, scenes, allowDownload, dependsOnJobId, System.currentTimeMillis());
                jobs.put(id, rec);
                trimLocked();
                saveLocked();
                return rec;
            }
        }

        void save(JobRecord rec) {
            if (rec == null) return;
            synchronized (lock) {
                rec.updatedAtMs = System.currentTimeMillis();
                jobs.put(rec.jobId, rec);
                trimLocked();
                saveLocked();
            }
        }

        List<JobRecord> snapshotRecent() {
            synchronized (lock) {
                List<JobRecord> out = new ArrayList<>(jobs.values());
                Collections.reverse(out);
                return out;
            }
        }

        boolean hasActiveJobs() {
            synchronized (lock) {
                for (JobRecord j : jobs.values()) {
                    if (!j.isTerminal()) return true;
                }
                return false;
            }
        }

        private void trimLocked() {
            while (jobs.size() > MAX_PERSISTED_JOBS) {
                String oldestKey = jobs.keySet().iterator().next();
                JobRecord oldest = jobs.get(oldestKey);
                if (oldest != null && !oldest.isTerminal()) break;
                jobs.remove(oldestKey);
            }
        }

        private void loadLocked() {
            if (storeFile == null || !storeFile.isFile() || storeFile.length() < 2L) return;
            try {
                String raw = new String(Files.readAllBytes(storeFile.toPath()), StandardCharsets.UTF_8);
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("jobId", "");
                    if (id.isEmpty()) continue;
                    List<Integer> scenes = new ArrayList<>();
                    JSONArray sArr = o.optJSONArray("sceneNumbers");
                    if (sArr != null) {
                        for (int k = 0; k < sArr.length(); k++) {
                            int n = sArr.optInt(k, 0);
                            if (n > 0) scenes.add(n);
                        }
                    }
                    String st = o.optString("state", STATE_FAILED);
                    String err = o.optString("error", "");
                    String recAction = o.optString("recoveryAction", "");
                    String detail = o.optString("detail", "");
                    // Never falsely report interrupted jobs as running or completed after restart!
                    if (STATE_RUNNING.equals(st) || STATE_QUEUED.equals(st) || STATE_WAITING_PREREQUISITES.equals(st)) {
                        st = STATE_FAILED;
                        err = "Interrupted by app restart before completion.";
                        recAction = "Tap Retry or run the action again (completed chunks & partial model download are preserved).";
                        detail = "Recovered after restart — safe to retry.";
                    }
                    JobRecord rec = new JobRecord(
                        id,
                        o.optString("jobType", TYPE_PREPARE_ALIGNMENT),
                        o.optString("projectId", ""),
                        st,
                        o.optString("phase", st),
                        o.optInt("percent", -1),
                        detail,
                        scenes,
                        true,
                        o.optString("dependsOnJobId", ""),
                        o.optLong("createdAtMs", System.currentTimeMillis())
                    );
                    rec.processedAudioMs = o.optLong("processedAudioMs", 0L);
                    rec.totalAudioMs = o.optLong("totalAudioMs", 0L);
                    rec.exactWordRatio = o.optDouble("exactWordRatio", 0.0);
                    rec.avgConfidence = o.optDouble("avgConfidence", 0.0);
                    rec.modelStatus = o.optString("modelStatus", "");
                    rec.alignmentMethod = o.optString("alignmentMethod", "");
                    rec.error = err;
                    rec.recoveryAction = recAction;
                    rec.updatedAtMs = o.optLong("updatedAtMs", rec.createdAtMs);
                    rec.resultPayload = o.optJSONObject("result");
                    jobs.put(id, rec);
                }
            } catch (Exception ignored) {}
        }

        private void saveLocked() {
            if (storeFile == null) return;
            try {
                File parent = storeFile.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                JSONArray arr = new JSONArray();
                for (JobRecord rec : jobs.values()) arr.put(rec.toJson());
                File tmp = new File(parent, storeFile.getName() + ".tmp");
                Files.write(tmp.toPath(), arr.toString(2).getBytes(StandardCharsets.UTF_8));
                if (storeFile.exists()) storeFile.delete();
                tmp.renameTo(storeFile);
            } catch (Exception ignored) {}
        }
    }

    private static volatile JarvisAlignmentJobManager instance;

    static JarvisAlignmentJobManager getInstance(Context context) {
        JarvisAlignmentJobManager cur = instance;
        if (cur == null) {
            synchronized (JarvisAlignmentJobManager.class) {
                cur = instance;
                if (cur == null) {
                    cur = new JarvisAlignmentJobManager(context.getApplicationContext());
                    instance = cur;
                }
            }
        }
        return cur;
    }

    private final Context appContext;
    private final JobStore store;
    private final ExecutorService alignWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jarvis-vosk-align-worker");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService previewWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jarvis-preview-render-worker");
        t.setDaemon(true);
        return t;
    });
    private final Object schedulerLock = new Object();

    private JarvisAlignmentJobManager(Context context) {
        this.appContext = context;
        this.store = new JobStore(new File(new File(context.getFilesDir(), "jobs"), "jarvis_async_jobs.json"));
    }

    JobRecord enqueuePrepareAlignment(String projectId, boolean allowDownload) {
        synchronized (schedulerLock) {
            JobRecord existing = store.findActive(TYPE_PREPARE_ALIGNMENT, projectId);
            if (existing != null) return existing;
            JobRecord rec = store.registerOrReuse(TYPE_PREPARE_ALIGNMENT, projectId,
                Collections.emptyList(), allowDownload, "");
            updateForegroundService("JARVIS Hindi Alignment", "Preparing offline Hindi model…", -1);
            alignWorker.execute(() -> runAlignmentJob(rec));
            return rec;
        }
    }

    JobRecord enqueuePreviewSample3D(String projectId, List<Integer> sceneNumbers) {
        synchronized (schedulerLock) {
            JobRecord existingPreview = store.findActive(TYPE_PREVIEW_SAMPLE3D, projectId);
            if (existingPreview != null) return existingPreview;

            // Automatically ensure alignment/model preparation is queued first if needed!
            JobRecord alignJob = store.findActive(TYPE_PREPARE_ALIGNMENT, projectId);
            if (alignJob == null && !hasValidAlignmentCache(projectId)) {
                alignJob = enqueuePrepareAlignment(projectId, true);
            }
            String depId = (alignJob != null && !alignJob.isTerminal()) ? alignJob.jobId : "";
            JobRecord previewJob = store.registerOrReuse(
                TYPE_PREVIEW_SAMPLE3D, projectId, sceneNumbers, true, depId
            );
            updateForegroundService("JARVIS Quality Preview",
                depId.isEmpty() ? "Starting Sample 3D V17 preview…" : "Waiting for Hindi alignment…", -1);
            previewWorker.execute(() -> runPreviewJob(previewJob, depId));
            return previewJob;
        }
    }

    boolean cancelJob(String jobId) {
        JobRecord rec = store.get(jobId);
        if (rec == null || rec.isTerminal()) return false;
        rec.cancelRequested.set(true);
        rec.state = STATE_CANCELLED;
        rec.phase = STATE_CANCELLED;
        rec.detail = "Cancelled by user.";
        store.save(rec);
        stopForegroundIfIdle();
        return true;
    }

    JSONObject buildStatusSnapshot(String projectId, String jobId) {
        JSONObject root = new JSONObject();
        try {
            root.put("engineVersion", JarvisVersionInfo.ENGINE_VERSION);
            root.put("engineVersionCode", JarvisVersionInfo.ENGINE_CODE);
            root.put("apkVersion", JarvisVersionInfo.resolvePackageVersionName(appContext));
            root.put("apkVersionCode", JarvisVersionInfo.resolvePackageVersionCode(appContext));
            root.put("packageVersionName", JarvisVersionInfo.resolvePackageVersionName(appContext));
            root.put("packageVersionCode", JarvisVersionInfo.resolvePackageVersionCode(appContext));
            root.put("rendererVersion", Sample4PagePlan.MODE);
            root.put("model", HindiAlignmentModelManager.inspect(appContext).toJson());
            root.put("thermalStatus", HindiAlignmentModelManager.readThermalStatus(appContext));
            root.put("hasActiveJobs", store.hasActiveJobs());

            JobRecord target = (jobId != null && !jobId.isEmpty()) ? store.get(jobId) : null;
            if (target == null && projectId != null && !projectId.isEmpty()) {
                target = store.findActive(TYPE_PREVIEW_SAMPLE3D, projectId);
                if (target == null) target = store.findActive(TYPE_PREPARE_ALIGNMENT, projectId);
            }
            if (target != null) {
                root.put("job", target.toJson());
            }
            JSONArray recent = new JSONArray();
            for (JobRecord j : store.snapshotRecent()) recent.put(j.toJson());
            root.put("recentJobs", recent);

            // Cache status for active project.
            ProjectRepository repo = JarvisAgentRuntime.getInstance(appContext).getProjectRepository();
            Sample4WordAlignmentStore.LoadedAlignment loaded =
                (projectId != null && !projectId.isEmpty()) ? Sample4WordAlignmentStore.loadFullForProject(repo, projectId) : null;
            boolean cacheValid = false;
            if (loaded != null) {
                ProjectRepository.ProjectResult pr = repo.loadProject(projectId);
                if (pr.ok && pr.project != null) {
                    cacheValid = loaded.isCacheValid(pr.project.voiceOverSha256, pr.project.scriptSha256);
                }
            }
            root.put("cachePresent", loaded != null);
            root.put("cacheValid", cacheValid);
            if (loaded != null) {
                root.put("cachedMethod", loaded.alignmentMethod);
                root.put("cachedModelId", loaded.modelId);
                root.put("cachedExactWordRatio", Math.round(loaded.exactWordRatio * 1000.0) / 1000.0);
                root.put("cachedAvgConfidence", Math.round(loaded.avgConfidence * 1000.0) / 1000.0);
                root.put("cachedSceneCount", loaded.sceneBoundaries.size());
            }
        } catch (JSONException ignored) {}
        return root;
    }

    private boolean hasValidAlignmentCache(String projectId) {
        try {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(appContext).getProjectRepository();
            ProjectRepository.ProjectResult pr = repo.loadProject(projectId);
            if (!pr.ok || pr.project == null) return false;
            Sample4WordAlignmentStore.LoadedAlignment loaded = Sample4WordAlignmentStore.loadFullForProject(repo, projectId);
            return loaded != null
                && loaded.isCacheValid(pr.project.voiceOverSha256, pr.project.scriptSha256)
                && !HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(loaded.alignmentMethod);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void runAlignmentJob(JobRecord rec) {
        if (rec.cancelRequested.get()) return;
        rec.state = STATE_RUNNING;
        rec.phase = "CHECKING_MODEL";
        rec.detail = "Checking persistent offline Hindi model & cache…";
        store.save(rec);
        try {
            ProjectRepository repo = JarvisAgentRuntime.getInstance(appContext).getProjectRepository();
            HindiVoskAlignmentService.CachedAlignment res = HindiVoskAlignmentService.alignProject(
                appContext,
                repo,
                rec.projectId,
                rec.allowModelDownload,
                rec.cancelRequested::get,
                (phase, pct, msg) -> {
                    rec.phase = phase;
                    rec.percent = pct;
                    rec.detail = msg;
                    rec.modelStatus = HindiAlignmentModelManager.inspect(appContext).status;
                    store.save(rec);
                    updateForegroundService("JARVIS Hindi Alignment", msg, pct);
                },
                (processedMs, totalMs) -> {
                    rec.processedAudioMs = processedMs;
                    rec.totalAudioMs = totalMs;
                }
            );
            if (rec.cancelRequested.get()) {
                rec.state = STATE_CANCELLED;
                rec.phase = STATE_CANCELLED;
                rec.detail = "Alignment cancelled.";
            } else {
                rec.alignmentMethod = res.alignmentMethod;
                rec.exactWordRatio = res.exactWordRatio;
                rec.avgConfidence = res.avgConfidence;
                rec.modelStatus = HindiAlignmentModelManager.inspect(appContext).status;
                rec.resultPayload = res.toJson();
                rec.state = STATE_COMPLETED; // Terminal even when honest fallback occurred — check alignmentMethod!
                rec.phase = res.alignmentMethod;
                rec.percent = 100;
                rec.detail = res.detail;
            }
            store.save(rec);
        } catch (InterruptedException ie) {
            rec.state = STATE_CANCELLED;
            rec.phase = STATE_CANCELLED;
            rec.detail = "Alignment interrupted.";
            store.save(rec);
        } catch (Throwable err) {
            String msg = err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName();
            rec.state = STATE_FAILED;
            rec.phase = STATE_FAILED;
            rec.error = msg;
            rec.recoveryAction = "Check internet/storage and tap Prepare Hindi Alignment or re-run workflow.";
            rec.detail = "Alignment failed: " + msg;
            store.save(rec);
        } finally {
            stopForegroundIfIdle();
        }
    }

    private void runPreviewJob(JobRecord previewJob, String dependsOnJobId) {
        try {
            // Wait gracefully for prerequisite alignment job (no blocking of bridge or UI thread!).
            if (dependsOnJobId != null && !dependsOnJobId.isEmpty()) {
                previewJob.state = STATE_WAITING_PREREQUISITES;
                previewJob.phase = "WAITING_ALIGNMENT";
                previewJob.detail = "Waiting for automatic Hindi alignment (" + dependsOnJobId + ")…";
                store.save(previewJob);
                while (!previewJob.cancelRequested.get()) {
                    JobRecord dep = store.get(dependsOnJobId);
                    if (dep == null || dep.isTerminal()) break;
                    previewJob.detail = "Waiting for alignment: " + dep.detail;
                    previewJob.processedAudioMs = dep.processedAudioMs;
                    previewJob.totalAudioMs = dep.totalAudioMs;
                    previewJob.modelStatus = dep.modelStatus;
                    store.save(previewJob);
                    Thread.sleep(500L);
                }
            }
            if (previewJob.cancelRequested.get()) {
                previewJob.state = STATE_CANCELLED;
                previewJob.phase = STATE_CANCELLED;
                previewJob.detail = "Preview cancelled.";
                store.save(previewJob);
                return;
            }

            previewJob.state = STATE_RUNNING;
            previewJob.phase = "RENDERING_PREVIEW";
            previewJob.percent = -1;
            previewJob.detail = "Rendering Sample 3D V17 Quality Preview…";
            store.save(previewJob);
            updateForegroundService("JARVIS Quality Preview", "Rendering Sample 3D V17 preview…", -1);

            JarvisAgentRuntime runtime = JarvisAgentRuntime.getInstance(appContext);
            ProjectRepository repo = runtime.getProjectRepository();
            File cacheDir = new File(appContext.getCacheDir(), "sample3d_preview");
            Sample4QualityPreviewService.PreviewResult res = Sample4QualityPreviewService.renderPreview(
                appContext, repo, new ArtifactVerifier(), previewJob.projectId,
                previewJob.sceneNumbers, cacheDir, previewJob.jobId
            );
            JSONObject previewJson = res.toJson();
            previewJob.resultPayload = previewJson;
            previewJob.state = STATE_COMPLETED;
            previewJob.phase = "PREVIEW_READY";
            previewJob.percent = 100;
            previewJob.detail = res.detail;
            previewJob.modelStatus = HindiAlignmentModelManager.inspect(appContext).status;
            if (res.qualityReport != null) {
                previewJob.alignmentMethod = res.qualityReport.primaryAlignmentMode;
                previewJob.exactWordRatio = res.qualityReport.exactWordRatio;
                previewJob.avgConfidence = res.qualityReport.avgAlignmentConfidence;
            }
            store.save(previewJob);
        } catch (InterruptedException ie) {
            previewJob.state = STATE_CANCELLED;
            previewJob.phase = STATE_CANCELLED;
            previewJob.detail = "Preview interrupted.";
            store.save(previewJob);
        } catch (Throwable err) {
            String msg = err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName();
            previewJob.state = STATE_FAILED;
            previewJob.phase = STATE_FAILED;
            previewJob.error = msg;
            previewJob.recoveryAction = "Verify project images/audio and tap Quality Preview again.";
            previewJob.detail = "Quality Preview failed: " + msg;
            store.save(previewJob);
        } finally {
            stopForegroundIfIdle();
        }
    }

    private void updateForegroundService(String title, String text, int pct) {
        JarvisBackgroundWorkService.update(appContext, title, text, Math.max(0, pct), pct < 0);
    }

    private void stopForegroundIfIdle() {
        if (!store.hasActiveJobs()) {
            JarvisBackgroundWorkService.stop(appContext);
        }
    }
}
