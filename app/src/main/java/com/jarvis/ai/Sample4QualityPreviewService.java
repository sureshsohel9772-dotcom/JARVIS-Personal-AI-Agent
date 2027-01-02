package com.jarvis.ai;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.TextureOverlay;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Non-destructive "Sample 3D · Quality Preview" generator (Version 1012).
 *
 * Selects 3–5 representative scenes from an existing project (or uses user-picked scene numbers),
 * renders them with the EXACT same production Sample 4 / Sample 3D engine (Poppins Bold 700,
 * Navy #15365B -> Cyan #008EAF, semantic Hindi phrases, content-aware layout, embedded-text
 * handler, and original voice-over segments), and saves to artifacts/previews/ WITHOUT modifying:
 * - finalExportedVideo
 * - previousFinalExportedVideo / finalVideoHistory
 * - completed workflow steps or native_render checkpoints
 * - original script, original voice-over, or verified source images
 */
final class Sample4QualityPreviewService {

    static final int MIN_PREVIEW_SCENES = 3;
    static final int MAX_PREVIEW_SCENES = 5;

    static final class SelectedScene {
        final int sceneNumber;
        final String category;
        SelectedScene(int sceneNumber, String category) {
            this.sceneNumber = sceneNumber;
            this.category = category;
        }
        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("sceneNumber", sceneNumber);
                o.put("category", category);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    static final class PreviewResult {
        final boolean ok;
        final String fileName;
        final String relativePath;
        final String sha256;
        final long durationMs;
        final List<SelectedScene> selectedScenes;
        final Sample4QualityReport qualityReport;
        final String detail;
        final String projectId;
        final long fileSizeBytes;
        final String galleryUri;
        final String galleryPath;
        final boolean galleryVerified;
        final String galleryError;
        final String jobId;

        PreviewResult(boolean ok, String fileName, String relativePath, String sha256,
                      long durationMs, List<SelectedScene> selectedScenes,
                      Sample4QualityReport qualityReport, String detail) {
            this(ok, fileName, relativePath, sha256, durationMs, selectedScenes, qualityReport,
                detail, "", 0L, "", "", false, "", "");
        }

        PreviewResult(boolean ok, String fileName, String relativePath, String sha256,
                      long durationMs, List<SelectedScene> selectedScenes,
                      Sample4QualityReport qualityReport, String detail,
                      String projectId, long fileSizeBytes, String galleryUri,
                      String galleryPath, boolean galleryVerified, String galleryError) {
            this(ok, fileName, relativePath, sha256, durationMs, selectedScenes, qualityReport,
                detail, projectId, fileSizeBytes, galleryUri, galleryPath, galleryVerified, galleryError, "");
        }

        PreviewResult(boolean ok, String fileName, String relativePath, String sha256,
                      long durationMs, List<SelectedScene> selectedScenes,
                      Sample4QualityReport qualityReport, String detail,
                      String projectId, long fileSizeBytes, String galleryUri,
                      String galleryPath, boolean galleryVerified, String galleryError,
                      String jobId) {
            this.ok = ok;
            this.fileName = fileName;
            this.relativePath = relativePath;
            this.sha256 = sha256;
            this.durationMs = durationMs;
            this.selectedScenes = selectedScenes;
            this.qualityReport = qualityReport;
            this.detail = detail;
            this.projectId = projectId == null ? "" : projectId;
            this.fileSizeBytes = fileSizeBytes;
            this.galleryUri = galleryUri == null ? "" : galleryUri;
            this.galleryPath = galleryPath == null ? "" : galleryPath;
            this.galleryVerified = galleryVerified;
            this.galleryError = galleryError == null ? "" : galleryError;
            this.jobId = jobId == null ? "" : jobId;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", ok);
                o.put("verified", ok);
                o.put("nonDestructive", true);
                o.put("projectId", projectId);
                o.put("jobId", jobId);
                o.put("engineVersion", JarvisVersionInfo.ENGINE_VERSION);
                o.put("engineVersionCode", JarvisVersionInfo.ENGINE_CODE);
                o.put("apkVersion", qualityReport != null ? qualityReport.packageVersionName : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
                o.put("apkVersionCode", qualityReport != null ? qualityReport.packageVersionCode : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
                o.put("packageVersionName", qualityReport != null ? qualityReport.packageVersionName : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
                o.put("packageVersionCode", qualityReport != null ? qualityReport.packageVersionCode : JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
                o.put("previewVersionCode", JarvisVersionInfo.ENGINE_CODE);
                o.put("rendererVersion", Sample4PagePlan.MODE);
                o.put("isRestoredLegacy", false);
                o.put("isLegacyRenderer", false);
                o.put("originLabel", "V1028 fresh preview (" + Sample4PagePlan.MODE + ")");
                o.put("renderMode", Sample4PagePlan.MODE);
                o.put("typographySpecId", Sample4Typography.SPEC_ID);
                o.put("fileName", fileName);
                o.put("relativePath", relativePath);
                o.put("sha256", sha256);
                o.put("fileSizeBytes", fileSizeBytes);
                o.put("durationMs", durationMs);
                o.put("width", Sample4PagePlan.WIDTH);
                o.put("height", Sample4PagePlan.HEIGHT);
                o.put("fps", 30);
                o.put("galleryUri", galleryUri);
                o.put("galleryPath", galleryPath);
                o.put("galleryVerified", galleryVerified);
                o.put("galleryError", galleryError);
                o.put("detail", detail);
                JSONArray scenesArr = new JSONArray();
                for (SelectedScene s : selectedScenes) scenesArr.put(s.toJson());
                o.put("selectedScenes", scenesArr);
                if (qualityReport != null) {
                    o.put("qualityReport", qualityReport.toJson());
                    o.put("qualitySummary", qualityReport.compactSummary());
                }
            } catch (JSONException ignored) {}
            return o;
        }
    }

    private Sample4QualityPreviewService() {}

    /**
     * Deterministically chooses 3–5 representative scenes covering:
     * 1. Single illustration
     * 2. Multiple illustrations
     * 3. Important numerical values
     * 4. Meaningful Hindi phrase
     * 5. Text-free / self-explanatory illustration (or embedded-text scene)
     */
    static List<SelectedScene> selectRepresentativeScenes(
        List<String> scripts,
        List<Integer> requestedScenes,
        Map<Integer, String> ocrWarnings
    ) {
        int total = scripts == null ? 0 : scripts.size();
        if (total == 0) return Collections.emptyList();

        // Honor explicit user-selected scene numbers (clamped cleanly to 3..5 when valid).
        if (requestedScenes != null && !requestedScenes.isEmpty()) {
            LinkedHashSet<Integer> unique = new LinkedHashSet<>();
            for (Integer s : requestedScenes) {
                if (s != null && s >= 1 && s <= total) unique.add(s);
                if (unique.size() >= MAX_PREVIEW_SCENES) break;
            }
            if (!unique.isEmpty()) {
                List<SelectedScene> chosen = new ArrayList<>();
                for (int num : unique) {
                    chosen.add(new SelectedScene(num, "USER_SELECTED"));
                }
                return chosen;
            }
        }

        Map<Integer, String> picked = new LinkedHashMap<>();
        LocalFinalEditPlan dummyPlan = LocalFinalEditPlan.createNative(scripts, Math.max(total * 3000L, 10_000L), null);

        // Pass 1: find one best match per desired category.
        int singleArt = -1, multiArt = -1, numericFact = -1, meaningfulPhrase = -1, textFreeOrEmbedded = -1;
        for (int i = 0; i < total; i++) {
            int num = i + 1;
            String s = scripts.get(i);
            Sample4MotionPlan.Page page = Sample4MotionPlan.create(dummyPlan.scenes.get(i), s);
            int beats = page.beats.size();
            boolean hasDigits = s.codePoints().anyMatch(cp -> Character.isDigit(cp) || cp == '₹' || cp == '%');
            boolean isTextOnly = Sample4PagePlan.textOnly(s);
            boolean hasEmbedded = ocrWarnings != null && Sample4RecoveryPlan.hasConfirmedEmbeddedText(ocrWarnings.get(num));

            if (textFreeOrEmbedded < 0 && (isTextOnly || hasEmbedded)) {
                textFreeOrEmbedded = num;
            } else if (numericFact < 0 && hasDigits) {
                numericFact = num;
            } else if (singleArt < 0 && beats == 1) {
                singleArt = num;
            } else if (multiArt < 0 && beats >= 2) {
                multiArt = num;
            } else if (meaningfulPhrase < 0 && beats >= 1 && s.length() >= 30) {
                meaningfulPhrase = num;
            }
        }

        addIfValid(picked, singleArt, "SINGLE_ILLUSTRATION");
        addIfValid(picked, multiArt, "MULTIPLE_ILLUSTRATIONS");
        addIfValid(picked, numericFact, "NUMERICAL_FACT");
        addIfValid(picked, meaningfulPhrase, "MEANINGFUL_HINDI_PHRASE");
        addIfValid(picked, textFreeOrEmbedded, "TEXT_FREE_OR_EMBEDDED");

        // Fill up to MIN_PREVIEW_SCENES (bounded by total) evenly across the project.
        int target = Math.min(total, Math.max(MIN_PREVIEW_SCENES, picked.size()));
        if (picked.size() < target) {
            for (int k = 0; k < target && picked.size() < target; k++) {
                int candidate = Math.min(total, Math.max(1, 1 + Math.round(k * (total - 1f) / Math.max(1, target - 1))));
                if (!picked.containsKey(candidate)) picked.put(candidate, "REPRESENTATIVE_SPREAD");
            }
            for (int num = 1; num <= total && picked.size() < target; num++) {
                if (!picked.containsKey(num)) picked.put(num, "REPRESENTATIVE_SPREAD");
            }
        }

        List<SelectedScene> out = new ArrayList<>();
        for (Map.Entry<Integer, String> e : picked.entrySet()) {
            if (out.size() >= MAX_PREVIEW_SCENES) break;
            out.add(new SelectedScene(e.getKey(), e.getValue()));
        }
        return out;
    }

    private static void addIfValid(Map<Integer, String> picked, int num, String category) {
        if (num >= 1 && !picked.containsKey(num) && picked.size() < MAX_PREVIEW_SCENES) {
            picked.put(num, category);
        }
    }

    /**
     * Renders a non-destructive preview MP4 into artifacts/previews/ using the exact same
     * production Sample 4 / Sample 3D rendering engine and original voice-over segments.
     */
    @UnstableApi
    static PreviewResult renderPreview(
        Context context,
        ProjectRepository repo,
        ArtifactVerifier verifier,
        String projectId,
        List<Integer> requestedScenes,
        File cacheDir
    ) throws Exception {
        return renderPreview(context, repo, verifier, projectId, requestedScenes, cacheDir, "");
    }

    @UnstableApi
    static PreviewResult renderPreview(
        Context context,
        ProjectRepository repo,
        ArtifactVerifier verifier,
        String projectId,
        List<Integer> requestedScenes,
        File cacheDir,
        String jobId
    ) throws Exception {
        ProjectRepository.ProjectResult pr = repo.loadProject(projectId);
        if (!pr.ok || pr.project == null) {
            throw new IOException("Project not found");
        }
        JSONObject art = repo.loadWorkflowArtifacts(projectId);
        if (art == null) throw new IOException("Workflow artifacts missing");
        JSONArray rows = art.optJSONArray("scenes");
        JSONArray images = art.optJSONArray("generatedImages");
        int n = art.optInt("sceneCount");
        if (n < 1 || rows == null || images == null || rows.length() != n || images.length() != n) {
            throw new IOException("All ordered scenes and verified images required for preview");
        }

        List<String> allScripts = new ArrayList<>(n);
        List<File> allImages = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            JSONObject row = rows.getJSONObject(i);
            JSONObject img = images.getJSONObject(i);
            allScripts.add(row.optString("scriptExcerpt"));
            File f = repo.resolveArtifactFile(projectId, img.optString("relativePath"));
            if (f == null || !f.isFile()) {
                throw new IOException("Verified image missing for Scene " + (i + 1));
            }
            allImages.add(f);
        }

        File voice = repo.resolveArtifactFile(projectId, pr.project.voiceOverRelativePath);
        if (voice == null || !voice.isFile()) {
            throw new IOException("Original voice-over file missing");
        }

        AndroidLocalFinalExporter exporter = new AndroidLocalFinalExporter(context);
        LocalFinalVideoService.AudioInfo audioInfo = exporter.inspect(voice);
        LocalFinalVideoService.Cancellation neverCancel = () -> Thread.currentThread().isInterrupted();
        Sample4NarrationClock fullClock = null;
        try {
            fullClock = exporter.narrationClock(voice, audioInfo, neverCancel);
        } catch (Exception ignored) {}

        List<Integer> fullSceneNumbers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) fullSceneNumbers.add(i + 1);
        String voiceSha = pr.project.voiceOverSha256 != null && !pr.project.voiceOverSha256.isEmpty()
            ? pr.project.voiceOverSha256 : ProjectRepository.computeSha256Hex(voice);
        String scriptSha = pr.project.scriptSha256 != null && !pr.project.scriptSha256.isEmpty()
            ? pr.project.scriptSha256 : "";
        Sample4WordAlignmentStore.LoadedAlignment loadedAlign =
            Sample4WordAlignmentStore.loadFullForProject(repo, projectId);
        String cacheReason = loadedAlign == null
            ? "NO_CACHE"
            : loadedAlign.cacheValidationReason(voiceSha, scriptSha, fullSceneNumbers);
        boolean alignCacheHit = "VALID".equals(cacheReason);
        List<Long> alignedSceneDurations = (alignCacheHit
            && !HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(loadedAlign.alignmentMethod))
            ? loadedAlign.orderedDurationsFor(fullSceneNumbers) : null;
        LocalFinalEditPlan fullPlan = alignedSceneDurations != null
            ? LocalFinalEditPlan.createWithExactSegments(fullSceneNumbers, allScripts, alignedSceneDurations, fullClock)
            : LocalFinalEditPlan.createNative(allScripts, audioInfo.duration, fullClock);

        // Extract any recorded OCR warnings from previous metadata to help pick representative scenes.
        Map<Integer, String> prevOcr = new LinkedHashMap<>();
        JSONObject prevFinal = art.optJSONObject("finalExportedVideo");
        if (prevFinal != null && prevFinal.optJSONArray("artworkOcrWarnings") != null) {
            JSONArray wArr = prevFinal.optJSONArray("artworkOcrWarnings");
            for (int i = 0; i < wArr.length(); i++) {
                JSONObject w = wArr.optJSONObject(i);
                if (w != null) prevOcr.put(w.optInt("sceneNumber"), w.optString("message"));
            }
        }

        List<SelectedScene> chosen = selectRepresentativeScenes(allScripts, requestedScenes, prevOcr);
        if (chosen.isEmpty()) throw new IOException("No scenes available for preview");

        List<Integer> originalSceneNumbers = new ArrayList<>(chosen.size());
        List<String> previewScripts = new ArrayList<>(chosen.size());
        List<File> previewImages = new ArrayList<>(chosen.size());
        List<long[]> audioSegmentsMs = new ArrayList<>(chosen.size());
        List<Long> segDurations = new ArrayList<>(chosen.size());
        long totalPreviewMs = 0L;
        for (SelectedScene sc : chosen) {
            int idx = sc.sceneNumber - 1;
            LocalFinalEditPlan.Scene fs = fullPlan.scenes.get(idx);
            originalSceneNumbers.add(fs.number);
            previewScripts.add(allScripts.get(idx));
            previewImages.add(allImages.get(idx));
            audioSegmentsMs.add(new long[]{fs.start, fs.end});
            long dur = Math.max(250L, fs.end - fs.start);
            segDurations.add(dur);
            totalPreviewMs += dur;
        }
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> fullWordAlignments =
            alignCacheHit ? loadedAlign.wordSpans : Collections.emptyMap();
        Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> fullOrderedWords =
            alignCacheHit ? loadedAlign.orderedWords : Collections.emptyMap();
        String alignModelUsed = alignCacheHit ? loadedAlign.modelId : "";
        double alignAvgConf = alignCacheHit ? loadedAlign.avgConfidence : 0.0;
        double alignExactRatio = alignCacheHit ? loadedAlign.exactWordRatio : 0.0;
        String thermalStatus = HindiAlignmentModelManager.readThermalStatus(context);

        if (!cacheDir.isDirectory() && !cacheDir.mkdirs()) {
            throw new IOException("Preview cache unavailable");
        }
        File tempDir = new File(cacheDir, "preview_" + UUID.randomUUID());
        if (!tempDir.mkdirs()) throw new IOException("Cannot create preview temp directory");
        File previewAudio = new File(tempDir, "preview_vo.wav");
        File previewSfx = new File(tempDir, "preview_sfx.wav");
        File previewMasterAudio = new File(tempDir, "preview_master.wav");
        File previewOut = new File(tempDir, "preview.mp4");
        File clockPng = new File(tempDir, "clock.png");
        File saved = null;
        long renderStartMs = SystemClock.elapsedRealtime();
        long peakHeapMb = Math.max(0L, (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L));
        try {
            List<Long> actualSegDurations = extractAudioSegmentsToWav(voice, audioInfo, audioSegmentsMs, previewAudio);
            long actualTotalMs = 0L;
            if (actualSegDurations.size() == chosen.size()) {
                for (long d : actualSegDurations) actualTotalMs += Math.max(1L, d);
            }
            if (actualTotalMs >= chosen.size() * 250L) {
                segDurations = new ArrayList<>(chosen.size());
                for (long d : actualSegDurations) segDurations.add(Math.max(1L, d));
                totalPreviewMs = actualTotalMs;
            }
            // Configurable final-scene readable hold extending BOTH video and trailing silence consistently.
            long finalHoldMs = MasterAudioVideoSync.DEFAULT_FINAL_HOLD_MS;
            MasterAudioVideoSync.MasterTimeline master =
                new MasterAudioVideoSync.MasterTimeline(totalPreviewMs, finalHoldMs);
            List<Long> pacedSegDurations = new ArrayList<>(segDurations);
            int lastIdx = pacedSegDurations.size() - 1;
            pacedSegDurations.set(lastIdx, Math.max(250L, pacedSegDurations.get(lastIdx) + finalHoldMs));

            // Use the EXACT same acoustic pause-assisted narration clock as the final render.
            Sample4NarrationClock previewClock = null;
            LocalFinalVideoService.AudioInfo measuredVo = null;
            try {
                measuredVo = exporter.inspect(previewAudio);
                previewClock = exporter.narrationClock(previewAudio, measuredVo, neverCancel);
            } catch (Exception ignored) {}
            if (previewClock == null && fullClock != null) {
                previewClock = fullClock.slice(audioSegmentsMs);
            }
            // Preserve exact original scene numbers (e.g., 1, 30, 65, 100, 133) and exact audio boundaries!
            LocalFinalEditPlan previewPlan = LocalFinalEditPlan.createWithExactSegments(
                originalSceneNumbers, previewScripts, pacedSegDurations, previewClock
            );
            Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> previewWordAlignments =
                Sample4WordAlignmentStore.rebaseForPreview(fullWordAlignments, fullPlan, previewPlan);
            Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> previewOrderedWords =
                Sample4WordAlignmentStore.rebaseOrderedForPreview(fullOrderedWords, fullPlan, previewPlan);

            File normDir = new File(tempDir, "norm");
            Sample4AdaptiveArtwork.Prepared prepared = Sample4AdaptiveArtwork.prepare(
                previewImages, previewScripts, previewPlan, normDir, neverCancel, v -> {},
                previewWordAlignments, previewOrderedWords
            );
            Sample4QualityReport qReport = Sample4QualityReport.evaluate(
                previewPlan, previewScripts, prepared.ocrWarnings, prepared.embeddedResults,
                prepared.timelines, previewWordAlignments, previewOrderedWords
            );
            List<File> effectiveArt = prepared.effectiveImages.size() == previewImages.size()
                ? prepared.effectiveImages : previewImages;

            // Same audio-only layer as final render, using the complete script for topic fallback.
            List<SoundEffectSynthesizer.SfxCue> sfxCues = LocalFinalVideoService.nativePageSfxCues(
                previewPlan, previewScripts, prepared.accepted, prepared.timelines
            );
            int mixRate = measuredVo != null ? measuredVo.rate : audioInfo.rate;
            int mixChannels = measuredVo != null ? measuredVo.channels : audioInfo.channels;
            LocalFinalVideoService.AudioInfo masterInfo = new LocalFinalVideoService.AudioInfo(
                master.masterDurationMs, mixRate, mixChannels
            );
            AndroidLocalFinalExporter.writeSfxWav(previewSfx, previewPlan, masterInfo, neverCancel, sfxCues);
            int musicRate = Math.max(8000, mixRate);
            SceneBackgroundMusic.Mix previewMusic = AndroidSceneBackgroundMusic.prepare(
                context, tempDir, previewPlan, previewScripts, allScripts, musicRate,
                master.exactSampleCount(musicRate), neverCancel, true
            );
            MasterAudioVideoSync.mixNarrationAndSfxToMasterWav(
                previewAudio, previewSfx, previewMasterAudio, masterInfo, master, neverCancel, previewMusic
            );

            Bitmap blank = Bitmap.createBitmap(Sample4PagePlan.WIDTH, Sample4PagePlan.HEIGHT, Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(clockPng)) {
                blank.eraseColor(Color.WHITE);
                if (!blank.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Clock PNG failed");
            } finally {
                blank.recycle();
            }

            Sample4ArtworkOverlay overlay = new Sample4ArtworkOverlay(
                context, previewPlan, effectiveArt, previewScripts, prepared.accepted,
                prepared.timelines, prepared.ocrWarnings, prepared.embeddedResults,
                previewWordAlignments, previewOrderedWords, 0L
            );
            MediaItem imageItem = new MediaItem.Builder()
                .setUri(Uri.fromFile(clockPng))
                .setImageDurationMs(master.masterDurationMs)
                .build();
            EditedMediaItem videoItem = new EditedMediaItem.Builder(imageItem).setFrameRate(30).build();
            MediaItem masterAudioMedia = new MediaItem.Builder()
                .setUri(Uri.fromFile(previewMasterAudio))
                .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionMs(master.masterDurationMs)
                    .build())
                .build();
            EditedMediaItem masterAudioItem = new EditedMediaItem.Builder(masterAudioMedia)
                .setRemoveVideo(true)
                .setDurationUs(master.masterDurationUs)
                .build();
            Composition comp = new Composition.Builder(
                new EditedMediaItemSequence.Builder(videoItem).build(),
                new EditedMediaItemSequence.Builder(masterAudioItem).build()
            ).setEffects(new Effects(Collections.emptyList(),
                Collections.singletonList(new OverlayEffect(Collections.<TextureOverlay>singletonList(overlay))))).build();

            encodePreview(context, comp, previewOut, master.masterDurationMs);
            // Losslessly trim any trailing AAC encoder-padding silence past the master frame grid (fixes V1015 86ms drift).
            MasterAudioVideoSync.SyncReport syncReport =
                MasterAudioVideoSync.inspectAndAlignMp4Sync(previewOut, master, tempDir);
            long heapNowMb = Math.max(0L, (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L));
            peakHeapMb = Math.max(peakHeapMb, Math.max(heapNowMb, overlay.getPeakBitmapBytes() / (1024L * 1024L)));
            long freeStorageMb = cacheDir.getUsableSpace() / (1024L * 1024L);
            long elapsedMs = Math.max(0L, SystemClock.elapsedRealtime() - renderStartMs);
            qReport = qReport
                .withRenderedFrameTraces(overlay.getRenderedTraces())
                .withWordCoverage(
                    alignCacheHit ? loadedAlign.totalWordCount : 0,
                    alignCacheHit ? loadedAlign.recognizedWordCount : -1,
                    alignCacheHit ? loadedAlign.exactWordCount : 0
                )
                .withPackageVersion(
                    JarvisVersionInfo.resolvePackageVersionCode(context),
                    JarvisVersionInfo.resolvePackageVersionName(context)
                )
                .withSyncAndAlignmentMetrics(
                    peakHeapMb, freeStorageMb, elapsedMs, syncReport,
                    alignModelUsed, alignCacheHit, cacheReason, alignAvgConf, alignExactRatio,
                    finalHoldMs, thermalStatus
                );
            String sha = ProjectRepository.computeSha256Hex(previewOut);
            String name = "JARVIS_Preview_V1028_" + System.currentTimeMillis() + ".mp4";
            try (FileInputStream in = new FileInputStream(previewOut)) {
                saved = repo.saveArtifactFromStream(projectId, "previews", name, in);
            }
            ArtifactVerifier.ArtifactCheckResult verified = verifier.verifyFinalMp4Output(saved, sha);
            if (!verified.verified) {
                throw new IOException("Preview MP4 verification failed: " + verified.detail);
            }
            String relPath = "artifacts/previews/" + name;
            long sizeBytes = saved != null ? saved.length() : 0L;
            String galleryUri = "", galleryPath = "", galleryErr = "";
            boolean galleryVerified = false;
            try {
                Sample4PreviewGalleryPublisher.PublishResult pub =
                    new Sample4PreviewGalleryPublisher(context).publish(saved, name, sha);
                galleryUri = pub.uri;
                galleryPath = pub.relativePath;
                galleryVerified = true;
            } catch (Exception pubEx) {
                galleryErr = pubEx.getMessage() != null ? pubEx.getMessage() : "Gallery publish failed";
            }
            long reportedDurationMs = master.masterDurationMs;
            String detail = String.format(Locale.ROOT,
                "Non-destructive Sample 3D Quality Preview ready: %d scenes (%.1fs, 1920×1080, 30 FPS)%s. Main project & previous MP4 untouched.",
                chosen.size(), reportedDurationMs / 1000.0,
                (previewMusic.applied() ? " · Scene BGM 8%" : " · No BGM") + (galleryVerified ? (" · Saved to " + galleryPath) : ""));
            PreviewResult res = new PreviewResult(true, name, relPath, sha, reportedDurationMs, chosen, qReport, detail,
                projectId, sizeBytes, galleryUri, galleryPath, galleryVerified, galleryErr, jobId);
            Sample4PreviewAccessService.persistPreviewMetadata(repo, projectId, res.toJson());
            return res;
        } finally {
            deleteRecursive(tempDir);
        }
    }

    @UnstableApi
    private static void encodePreview(Context ctx, Composition composition, File output, long durationMs) throws Exception {
        HandlerThread thread = new HandlerThread("jarvis-preview-encoder");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        AtomicReference<Transformer> active = new AtomicReference<>();
        handler.post(() -> {
            try {
                DefaultEncoderFactory factory = new DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(3_500_000).build())
                    .setEnableFallback(true).build();
                Transformer t = new Transformer.Builder(ctx).setLooper(thread.getLooper())
                    .setEncoderFactory(factory)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(new Transformer.Listener() {
                        @Override public void onCompleted(Composition c, ExportResult r) { active.set(null); done.countDown(); }
                        @Override public void onError(Composition c, ExportResult r, ExportException e) { err.set(e); active.set(null); done.countDown(); }
                    }).build();
                active.set(t);
                t.start(composition, output.getAbsolutePath());
            } catch (RuntimeException | LinkageError e) {
                err.set(e);
                done.countDown();
            }
        });
        try {
            long waitMs = Math.max(60_000L, Math.min(240_000L, durationMs * 6L + 45_000L));
            if (!done.await(waitMs, TimeUnit.MILLISECONDS)) {
                handler.post(() -> { Transformer t = active.getAndSet(null); if (t != null) t.cancel(); });
                throw new IOException("Preview encoding timed out");
            }
            if (err.get() != null) throw new IOException("Preview encoding failed: " + err.get().getMessage(), err.get());
            if (!output.isFile() || output.length() == 0L) throw new IOException("Preview MP4 not written");
        } finally {
            handler.removeCallbacksAndMessages(null);
            thread.quitSafely();
        }
    }

    /** Decodes and concatenates only the selected [startMs, endMs] ranges of the original VO to a WAV, returning exact written durations per segment (ms). */
    private static List<Long> extractAudioSegmentsToWav(
        File voiceFile,
        LocalFinalVideoService.AudioInfo info,
        List<long[]> segmentsMs,
        File outWav
    ) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        File rawPcm = new File(outWav.getParentFile(), "preview_raw.pcm");
        int rate = info.rate;
        int channels = info.channels;
        long totalBytes = 0L;
        List<Long> writtenSegDurationsMs = new ArrayList<>(segmentsMs.size());
        try {
            extractor.setDataSource(voiceFile.getAbsolutePath());
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    format = f;
                    extractor.selectTrack(i);
                    break;
                }
            }
            if (format == null) throw new IOException("No audio track found");
            decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            decoder.configure(format, null, null, 0);
            decoder.start();

            try (OutputStream pcmOut = new BufferedOutputStream(new FileOutputStream(rawPcm), 65536)) {
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                int encoding = AudioFormat.ENCODING_PCM_16BIT;
                for (long[] seg : segmentsMs) {
                    long segStartBytes = totalBytes;
                    long startUs = Math.max(0L, seg[0] * 1000L);
                    long endUs = Math.max(startUs + 100_000L, seg[1] * 1000L);
                    extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    decoder.flush();
                    boolean inDone = false, outDone = false;
                    while (!outDone) {
                        if (!inDone) {
                            int inIdx = decoder.dequeueInputBuffer(5000);
                            if (inIdx >= 0) {
                                ByteBuffer in = decoder.getInputBuffer(inIdx);
                                if (in == null) break;
                                in.clear();
                                long st = extractor.getSampleTime();
                                int sz = extractor.readSampleData(in, 0);
                                if (sz < 0 || st > endUs + 50_000L) {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    inDone = true;
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, sz, Math.max(0L, st), 0);
                                    extractor.advance();
                                }
                            }
                        }
                        int outIdx = decoder.dequeueOutputBuffer(bi, 5000);
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            MediaFormat of = decoder.getOutputFormat();
                            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                            encoding = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ? of.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                        } else if (outIdx >= 0) {
                            try {
                                ByteBuffer out = decoder.getOutputBuffer(outIdx);
                                if (out != null && bi.size > 0) {
                                    out.order(ByteOrder.nativeOrder());
                                    out.position(bi.offset);
                                    out.limit(bi.offset + bi.size);
                                    int sampleBytes = (encoding == AudioFormat.ENCODING_PCM_FLOAT) ? 4 : 2;
                                    int frameBytes = Math.max(1, channels * sampleBytes);
                                    int frameCount = bi.size / frameBytes;
                                    long safeRate = Math.max(1, rate);
                                    long bufStartUs = bi.presentationTimeUs;
                                    long bufEndUs = bufStartUs + (frameCount * 1_000_000L) / safeRate;

                                    // Sample-accurate PCM trim: include partial overlapping frames instead of dropping them.
                                    if (bufEndUs > startUs && bufStartUs < endUs && frameCount > 0) {
                                        int skipFrames = bufStartUs < startUs
                                            ? (int) Math.min(frameCount, Math.max(0L, ((startUs - bufStartUs) * safeRate) / 1_000_000L))
                                            : 0;
                                        int takeEndFrames = bufEndUs > endUs
                                            ? (int) Math.min(frameCount, Math.max(skipFrames, ((endUs - bufStartUs) * safeRate) / 1_000_000L))
                                            : frameCount;
                                        int writeFrames = takeEndFrames - skipFrames;
                                        if (writeFrames > 0) {
                                            out.position(bi.offset + skipFrames * frameBytes);
                                            out.limit(bi.offset + takeEndFrames * frameBytes);
                                            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                                while (out.remaining() >= 4) {
                                                    float s = Math.max(-1f, Math.min(1f, out.getFloat()));
                                                    short v = (short) Math.round(s * 32767f);
                                                    pcmOut.write(v & 255);
                                                    pcmOut.write((v >>> 8) & 255);
                                                    totalBytes += 2;
                                                }
                                            } else {
                                                byte[] buf = new byte[writeFrames * frameBytes];
                                                out.get(buf);
                                                pcmOut.write(buf);
                                                totalBytes += buf.length;
                                            }
                                        }
                                    }
                                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || bufEndUs >= endUs) {
                                        outDone = true;
                                    }
                                } else if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || bi.presentationTimeUs > endUs) {
                                    outDone = true;
                                }
                            } finally {
                                decoder.releaseOutputBuffer(outIdx, false);
                            }
                        }
                    }
                    long bytesPerSec = Math.max(1L, (long) rate * Math.max(1, channels) * 2L);
                    long segMs = Math.round(((totalBytes - segStartBytes) * 1000.0) / bytesPerSec);
                    writtenSegDurationsMs.add(segMs > 0L ? segMs : Math.max(250L, seg[1] - seg[0]));
                }
            }
            if (totalBytes > Integer.MAX_VALUE - 44L) {
                throw new IOException("Preview WAV exceeds RIFF size limit.");
            }
            // Write WAV header + raw PCM.
            try (OutputStream wav = new BufferedOutputStream(new FileOutputStream(outWav), 65536);
                 FileInputStream in = new FileInputStream(rawPcm)) {
                wav.write(new byte[]{'R', 'I', 'F', 'F'});
                le32(wav, (int) (36 + totalBytes));
                wav.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
                le32(wav, 16);
                le16(wav, 1);
                le16(wav, channels);
                le32(wav, rate);
                le32(wav, rate * 2 * channels);
                le16(wav, 2 * channels);
                le16(wav, 16);
                wav.write(new byte[]{'d', 'a', 't', 'a'});
                le32(wav, (int) totalBytes);
                byte[] copy = new byte[16384];
                int r;
                while ((r = in.read(copy)) > 0) wav.write(copy, 0, r);
            }
            return writtenSegDurationsMs;
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
            extractor.release();
            rawPcm.delete();
        }
    }

    private static void le16(OutputStream o, int x) throws IOException {
        o.write(x & 255);
        o.write((x >>> 8) & 255);
    }

    private static void le32(OutputStream o, int x) throws IOException {
        le16(o, x);
        le16(o, x >>> 16);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }
}
