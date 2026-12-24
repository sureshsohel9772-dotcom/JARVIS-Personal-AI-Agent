package com.jarvis.ai;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

/**
 * Production on-device Hindi speech recognition & script-to-audio forced alignment service (V1016).
 *
 * Uses Apache-2.0 Vosk (`vosk-android:0.3.75`, 16 KB page-size aligned for Android 15/16) with
 * `vosk-model-small-hi-0.22` (~42 MB offline model, 16 kHz mono PCM):
 * - Streams decoded narration in bounded 30-second chunks (safe for 10, 15, and 20-minute videos).
 * - Persists per-chunk JSON checkpoints so interrupted alignments resume without redoing finished chunks.
 * - Monitors device heap memory, free storage, and Android thermal status (`PowerManager`).
 * - Aligns recognized Hindi/English words monotonically back to the EXACT original Hindi script
 *   via `HindiScriptForcedAligner` (never overwrites original spelling, numbers, or punctuation).
 * - Persists verified alignment to `artifacts/word_timestamps.json` keyed by audio SHA-256 + script SHA-256
 *   so both Preview and Final exports reuse the exact cached result.
 * - Falls back cleanly and honestly to `ACOUSTIC_PAUSE_ASSISTED_WORD_TIMING` whenever the model
 *   is missing or cannot run on device (never fabricates exact word timestamps).
 */
final class HindiVoskAlignmentService {

    static final int VOSK_SAMPLE_RATE = 16_000;
    static final long CHUNK_DURATION_MS = 30_000L; // 30s bounded chunks for low RAM & resumable checkpoints.

    interface ProgressCallback {
        void onProgress(String phase, int percent, String detail);
    }

    interface AudioProgressCallback {
        void onAudioProgress(long processedMs, long totalMs);
    }

    static final class CachedAlignment {
        final boolean ok;
        final boolean cacheHit;
        final String modelId;
        final String alignmentMethod;
        final String sourceAudioSha256;
        final String scriptSha256;
        final double exactWordRatio;
        final double avgConfidence;
        final long elapsedMs;
        final long peakHeapMb;
        final String thermalStatus;
        final String detail;
        final Sample4WordAlignmentStore.LoadedAlignment loaded;

        CachedAlignment(boolean ok, boolean cacheHit, String modelId, String alignmentMethod,
                        String sourceAudioSha256, String scriptSha256, double exactWordRatio,
                        double avgConfidence, long elapsedMs, long peakHeapMb, String thermalStatus,
                        String detail, Sample4WordAlignmentStore.LoadedAlignment loaded) {
            this.ok = ok;
            this.cacheHit = cacheHit;
            this.modelId = modelId == null ? "" : modelId;
            this.alignmentMethod = alignmentMethod == null ? HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK : alignmentMethod;
            this.sourceAudioSha256 = sourceAudioSha256 == null ? "" : sourceAudioSha256;
            this.scriptSha256 = scriptSha256 == null ? "" : scriptSha256;
            this.exactWordRatio = exactWordRatio;
            this.avgConfidence = avgConfidence;
            this.elapsedMs = elapsedMs;
            this.peakHeapMb = peakHeapMb;
            this.thermalStatus = thermalStatus == null ? "UNKNOWN" : thermalStatus;
            this.detail = detail == null ? "" : detail;
            this.loaded = loaded;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", ok);
                o.put("cacheHit", cacheHit);
                o.put("modelId", modelId);
                o.put("modelLicense", HindiAlignmentModelManager.MODEL_LICENSE);
                o.put("alignmentMethod", alignmentMethod);
                o.put("sourceAudioSha256", sourceAudioSha256);
                o.put("scriptSha256", scriptSha256);
                o.put("exactWordRatio", Math.round(exactWordRatio * 1000.0) / 1000.0);
                o.put("avgConfidence", Math.round(avgConfidence * 1000.0) / 1000.0);
                o.put("elapsedMs", elapsedMs);
                o.put("peakHeapMb", peakHeapMb);
                o.put("thermalStatus", thermalStatus);
                o.put("detail", detail);
            } catch (JSONException ignored) {}
            return o;
        }
    }

    private HindiVoskAlignmentService() {}

    /**
     * Runs (or reuses cached) offline Hindi forced alignment for an entire project and saves
     * `artifacts/word_timestamps.json`. Never alters original script or audio files.
     */
    static CachedAlignment alignProject(
        Context context,
        ProjectRepository repo,
        String projectId,
        boolean allowModelDownload,
        LocalFinalVideoService.Cancellation cancel,
        ProgressCallback progress
    ) throws Exception {
        return alignProject(context, repo, projectId, allowModelDownload, cancel, progress, null);
    }

    static CachedAlignment alignProject(
        Context context,
        ProjectRepository repo,
        String projectId,
        boolean allowModelDownload,
        LocalFinalVideoService.Cancellation cancel,
        ProgressCallback progress,
        AudioProgressCallback audioProgress
    ) throws Exception {
        long startClock = SystemClock.elapsedRealtime();
        long peakHeapMb = currentHeapMb();
        String thermal = HindiAlignmentModelManager.readThermalStatus(context);

        ProjectRepository.ProjectResult pr = repo.loadProject(projectId);
        if (!pr.ok || pr.project == null) {
            throw new IOException("Project not found");
        }
        JSONObject art = repo.loadWorkflowArtifacts(projectId);
        if (art == null) throw new IOException("Workflow artifacts missing");
        JSONArray rows = art.optJSONArray("scenes");
        int n = art.optInt("sceneCount");
        if (n < 1 || rows == null || rows.length() != n) {
            throw new IOException("Ordered scenes required for Hindi alignment");
        }
        File voice = repo.resolveArtifactFile(projectId, pr.project.voiceOverRelativePath);
        if (voice == null || !voice.isFile()) {
            throw new IOException("Original voice-over file missing");
        }

        String audioSha = pr.project.voiceOverSha256 != null && pr.project.voiceOverSha256.length() == 64
            ? pr.project.voiceOverSha256 : ProjectRepository.computeSha256Hex(voice);
        String scriptSha = pr.project.scriptSha256 != null && pr.project.scriptSha256.length() == 64
            ? pr.project.scriptSha256
            : ProjectRepository.computeSha256Hex(LocalFinalEditPlan.normalize(pr.project.originalScript).getBytes(StandardCharsets.UTF_8));

        // 1. Check valid cached alignment first (reused identically by Preview and Final export).
        Sample4WordAlignmentStore.LoadedAlignment cached = Sample4WordAlignmentStore.loadFullForProject(repo, projectId);
        if (cached != null && cached.isCacheValid(audioSha, scriptSha)
            && !HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(cached.alignmentMethod)) {
            if (progress != null) progress.onProgress("CACHE_HIT", 100, "Reused verified cached Hindi word timestamps");
            return new CachedAlignment(true, true, cached.modelId, cached.alignmentMethod,
                audioSha, scriptSha, cached.exactWordRatio, cached.avgConfidence,
                SystemClock.elapsedRealtime() - startClock, peakHeapMb, thermal,
                "Reused cached alignment (" + cached.modelId + ", " + Math.round(cached.exactWordRatio * 100) + "% exact words)",
                cached);
        }

        // 2. Ensure offline Vosk Hindi model is installed (never uses cloud ASR).
        File modelDir;
        try {
            modelDir = HindiAlignmentModelManager.ensureInstalled(context, allowModelDownload, cancel,
                (phase, pct, msg) -> {
                    if (progress != null) progress.onProgress(phase, Math.min(30, Math.round(pct * 0.30f)), msg);
                });
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception modelErr) {
            String msg = modelErr.getMessage() != null ? modelErr.getMessage() : "Offline Hindi model unavailable";
            return new CachedAlignment(false, false, HindiAlignmentModelManager.MODEL_ID,
                HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK, audioSha, scriptSha, 0.0, 0.0,
                SystemClock.elapsedRealtime() - startClock, peakHeapMb, thermal,
                msg + " — continuing with honest acoustic pause-assisted fallback.", null);
        }

        // 3. Gather ordered scene IDs & original Hindi scripts (100% preserved).
        List<Integer> sceneNumbers = new ArrayList<>(n);
        List<String> sceneScripts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            JSONObject row = rows.getJSONObject(i);
            sceneNumbers.add(row.optInt("sceneNumber", i + 1));
            sceneScripts.add(row.optString("scriptExcerpt", ""));
        }

        AndroidLocalFinalExporter exporter = new AndroidLocalFinalExporter(context);
        LocalFinalVideoService.AudioInfo audioInfo = exporter.inspect(voice);
        Sample4NarrationClock clock = null;
        try {
            clock = exporter.narrationClock(voice, audioInfo, cancel);
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception ignored) {}

        // 4. Stream audio in 30-second bounded chunks through Vosk with persistent chunk checkpoints.
        String ckptKey = ProjectRepository.computeSha256Hex(
            ("vosk-align-v1|" + HindiAlignmentModelManager.MODEL_ID + "|" + audioSha).getBytes(StandardCharsets.UTF_8)
        );
        File ckptDir = repo.resolveArtifactFile(projectId, "artifacts/alignment_checkpoints/" + ckptKey);
        if (ckptDir != null && !ckptDir.isDirectory()) ckptDir.mkdirs();

        List<HindiScriptForcedAligner.RecognizedWord> recognized;
        Model voskModel = null;
        try {
            if (progress != null) progress.onProgress("LOADING_MODEL", 32, "Loading offline Vosk Hindi model…");
            voskModel = new Model(modelDir.getAbsolutePath());
            peakHeapMb = Math.max(peakHeapMb, currentHeapMb());
            recognized = recognizeAudioInCheckpointedChunks(
                context, voskModel, voice, audioInfo, ckptDir, cancel, progress, audioProgress
            );
            peakHeapMb = Math.max(peakHeapMb, currentHeapMb());
        } catch (InterruptedException e) {
            throw e;
        } catch (Throwable runtimeErr) {
            // Native load / OOM / unsupported ABI safety net — honest fallback, never crashes app.
            String reason = runtimeErr.getMessage() != null ? runtimeErr.getMessage() : runtimeErr.getClass().getSimpleName();
            return new CachedAlignment(false, false, HindiAlignmentModelManager.MODEL_ID,
                HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK, audioSha, scriptSha, 0.0, 0.0,
                SystemClock.elapsedRealtime() - startClock, peakHeapMb, thermal,
                "On-device Vosk engine unavailable (" + reason + ") — using honest acoustic fallback.", null);
        } finally {
            if (voskModel != null) {
                try { voskModel.close(); } catch (Throwable ignored) {}
            }
        }

        // 5. Align recognized tokens monotonically to exact original Hindi script.
        if (progress != null) progress.onProgress("ALIGNING_SCRIPT", 90, "Aligning speech timestamps to exact Hindi script…");
        HindiScriptForcedAligner.FullAlignment alignment = HindiScriptForcedAligner.alignScripts(
            sceneNumbers, sceneScripts, recognized, audioInfo.duration, clock, HindiAlignmentModelManager.MODEL_ID
        );

        long elapsedMs = Math.max(0L, SystemClock.elapsedRealtime() - startClock);
        thermal = HindiAlignmentModelManager.readThermalStatus(context);
        Sample4WordAlignmentStore.saveForProject(repo, projectId, alignment, audioSha, scriptSha, elapsedMs, peakHeapMb, thermal);

        // Clean up chunk checkpoints only after verified alignment JSON is saved.
        if (ckptDir != null && !HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(alignment.method)) {
            HindiAlignmentModelManager.deleteRecursive(ckptDir);
        }

        Sample4WordAlignmentStore.LoadedAlignment savedLoaded = Sample4WordAlignmentStore.loadFullForProject(repo, projectId);
        if (progress != null) {
            progress.onProgress("ALIGNMENT_DONE", 100,
                String.format(java.util.Locale.ROOT, "Aligned %d/%d words (%.0f%% exact, %.0f%% conf)",
                    alignment.exactWordCount, alignment.totalWordCount,
                    alignment.exactWordRatio * 100.0, alignment.avgConfidence * 100.0));
        }

        return new CachedAlignment(
            !HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(alignment.method),
            false,
            alignment.modelId,
            alignment.method,
            audioSha,
            scriptSha,
            alignment.exactWordRatio,
            alignment.avgConfidence,
            elapsedMs,
            peakHeapMb,
            thermal,
            String.format(java.util.Locale.ROOT,
                "%s · %d/%d exact words (%.0f%%) · avg confidence %.0f%% · %.1fs",
                alignment.method, alignment.exactWordCount, alignment.totalWordCount,
                alignment.exactWordRatio * 100.0, alignment.avgConfidence * 100.0, elapsedMs / 1000.0),
            savedLoaded
        );
    }

    /**
     * Decodes audio into 30-second 16kHz mono PCM chunks and runs Vosk per chunk with persistent
     * JSON checkpoints so interrupted 10/15/20-minute alignments resume instantaneously.
     */
    private static List<HindiScriptForcedAligner.RecognizedWord> recognizeAudioInCheckpointedChunks(
        Context context,
        Model model,
        File audioFile,
        LocalFinalVideoService.AudioInfo info,
        File ckptDir,
        LocalFinalVideoService.Cancellation cancel,
        ProgressCallback progress,
        AudioProgressCallback audioProgress
    ) throws IOException, InterruptedException {
        int totalChunks = Math.max(1, (int) ((info.duration + CHUNK_DURATION_MS - 1L) / CHUNK_DURATION_MS));
        List<HindiScriptForcedAligner.RecognizedWord> allWords = new ArrayList<>();
        if (audioProgress != null) {
            audioProgress.onAudioProgress(0L, info.duration);
        }

        for (int c = 0; c < totalChunks; c++) {
            LocalFinalVideoService.check(cancel);
            long chunkStartMs = c * CHUNK_DURATION_MS;
            long chunkEndMs = Math.min(info.duration, chunkStartMs + CHUNK_DURATION_MS);
            File chunkFile = ckptDir != null
                ? new File(ckptDir, String.format(java.util.Locale.ROOT, "chunk-%03d.json", c))
                : null;

            List<HindiScriptForcedAligner.RecognizedWord> chunkWords = loadChunkCheckpoint(chunkFile);
            if (chunkWords == null) {
                // Gentle thermal protection for long 15–20 min jobs on handheld devices.
                String th = HindiAlignmentModelManager.readThermalStatus(context);
                if ("SEVERE".equals(th) || "CRITICAL".equals(th)) {
                    Thread.sleep(750L);
                }
                chunkWords = recognizeSingleChunk(model, audioFile, chunkStartMs, chunkEndMs, cancel);
                saveChunkCheckpoint(chunkFile, chunkWords);
            }
            allWords.addAll(chunkWords);
            if (audioProgress != null) {
                audioProgress.onAudioProgress(chunkEndMs, info.duration);
            }

            if (progress != null) {
                int pct = 35 + Math.round(((c + 1f) / totalChunks) * 53f);
                progress.onProgress("RECOGNIZING_CHUNKS", Math.min(88, pct),
                    String.format(java.util.Locale.ROOT, "Aligning audio chunk %d/%d (%.1f–%.1fs)",
                        c + 1, totalChunks, chunkStartMs / 1000.0, chunkEndMs / 1000.0));
            }
        }
        return allWords;
    }

    private static List<HindiScriptForcedAligner.RecognizedWord> recognizeSingleChunk(
        Model model,
        File audioFile,
        long startMs,
        long endMs,
        LocalFinalVideoService.Cancellation cancel
    ) throws IOException, InterruptedException {
        List<HindiScriptForcedAligner.RecognizedWord> result = new ArrayList<>();
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        Recognizer rec = null;
        long startUs = Math.max(0L, startMs * 1000L);
        long endUs = Math.max(startUs + 50_000L, endMs * 1000L);
        try {
            rec = new Recognizer(model, VOSK_SAMPLE_RATE);
            rec.setWords(true);

            ex.setDataSource(audioFile.getAbsolutePath());
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    fmt = f;
                    ex.selectTrack(i);
                    break;
                }
            }
            if (fmt == null) throw new IOException("No audio track found");
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();

            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            int srcRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int srcCh = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            double resamplePos = 0.0;
            byte[] feedBuf = new byte[8192];
            int feedOff = 0;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;

            while (!outDone) {
                LocalFinalVideoService.check(cancel);
                if (!inDone) {
                    int inIdx = dec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(inIdx);
                        if (ib == null) break;
                        ib.clear();
                        long st = ex.getSampleTime();
                        int sz = ex.readSampleData(ib, 0);
                        if (sz < 0 || st > endUs + 80_000L) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            dec.queueInputBuffer(inIdx, 0, sz, Math.max(0L, st), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = dec.dequeueOutputBuffer(bi, 5000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    srcCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    enc = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ? of.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                } else if (outIdx >= 0) {
                    try {
                        ByteBuffer ob = dec.getOutputBuffer(outIdx);
                        if (ob != null && bi.size > 0) {
                            ob.order(ByteOrder.nativeOrder());
                            int sampleBytes = (enc == AudioFormat.ENCODING_PCM_FLOAT) ? 4 : 2;
                            int frameBytes = Math.max(1, srcCh * sampleBytes);
                            int frameCount = bi.size / frameBytes;
                            long bufStartUs = bi.presentationTimeUs;
                            long bufEndUs = bufStartUs + (frameCount * 1_000_000L) / Math.max(1, srcRate);
                            if (bufEndUs > startUs && bufStartUs < endUs && frameCount > 0) {
                                int skip = bufStartUs < startUs
                                    ? (int) Math.min(frameCount, ((startUs - bufStartUs) * srcRate) / 1_000_000L) : 0;
                                int takeEnd = bufEndUs > endUs
                                    ? (int) Math.min(frameCount, ((endUs - bufStartUs) * srcRate) / 1_000_000L) : frameCount;
                                int monoLen = Math.max(0, takeEnd - skip);
                                if (monoLen > 0) {
                                    short[] mono = new short[monoLen];
                                    ob.position(bi.offset + skip * frameBytes);
                                    for (int i = 0; i < monoLen; i++) {
                                        float sum = 0f;
                                        for (int ch = 0; ch < srcCh; ch++) {
                                            float v = (enc == AudioFormat.ENCODING_PCM_FLOAT)
                                                ? ob.getFloat() : (ob.getShort() / 32768f);
                                            sum += Math.max(-1f, Math.min(1f, Float.isFinite(v) ? v : 0f));
                                        }
                                        mono[i] = (short) Math.round((sum / srcCh) * 32767f);
                                    }
                                    double step = srcRate / (double) VOSK_SAMPLE_RATE;
                                    while (resamplePos < monoLen) {
                                        int idx = (int) resamplePos;
                                        short s = mono[Math.min(idx, monoLen - 1)];
                                        feedBuf[feedOff++] = (byte) (s & 0xFF);
                                        feedBuf[feedOff++] = (byte) ((s >>> 8) & 0xFF);
                                        if (feedOff >= feedBuf.length) {
                                            if (rec.acceptWaveForm(feedBuf, feedOff)) {
                                                parseVoskWords(rec.getResult(), startMs, result);
                                            }
                                            feedOff = 0;
                                        }
                                        resamplePos += step;
                                    }
                                    resamplePos -= monoLen;
                                }
                            }
                            if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || bufEndUs >= endUs) {
                                outDone = true;
                            }
                        } else if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outDone = true;
                        }
                    } finally {
                        dec.releaseOutputBuffer(outIdx, false);
                    }
                }
            }
            if (feedOff > 0) {
                rec.acceptWaveForm(feedBuf, feedOff);
            }
            parseVoskWords(rec.getFinalResult(), startMs, result);
        } finally {
            if (rec != null) {
                try { rec.close(); } catch (Throwable ignored) {}
            }
            if (dec != null) {
                try { dec.stop(); } catch (Exception ignored) {}
                try { dec.release(); } catch (Exception ignored) {}
            }
            ex.release();
        }
        return result;
    }

    /** Parses Vosk JSON `{ "result": [ { "conf": 0.9, "start": 0.42, "end": 0.78, "word": "नमस्ते" } ] }`. */
    static void parseVoskWords(String jsonText, long chunkOffsetMs, List<HindiScriptForcedAligner.RecognizedWord> out) {
        if (jsonText == null || jsonText.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(jsonText);
            JSONArray arr = obj.optJSONArray("result");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject w = arr.optJSONObject(i);
                if (w == null) continue;
                String word = w.optString("word", "").trim();
                if (word.isEmpty()) continue;
                long sMs = chunkOffsetMs + Math.round(w.optDouble("start", 0.0) * 1000.0);
                long eMs = chunkOffsetMs + Math.round(w.optDouble("end", 0.0) * 1000.0);
                double conf = w.optDouble("conf", 0.0);
                out.add(new HindiScriptForcedAligner.RecognizedWord(word, sMs, Math.max(sMs + 20L, eMs), conf));
            }
        } catch (JSONException ignored) {}
    }

    private static List<HindiScriptForcedAligner.RecognizedWord> loadChunkCheckpoint(File f) {
        if (f == null || !f.isFile() || f.length() < 2L) return null;
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONArray arr = new JSONArray(raw);
            List<HindiScriptForcedAligner.RecognizedWord> out = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new HindiScriptForcedAligner.RecognizedWord(
                    o.optString("w", ""), o.optLong("s", 0L), o.optLong("e", 0L), o.optDouble("c", 0.0)
                ));
            }
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void saveChunkCheckpoint(File f, List<HindiScriptForcedAligner.RecognizedWord> words) {
        if (f == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (HindiScriptForcedAligner.RecognizedWord w : words) {
                JSONObject o = new JSONObject();
                o.put("w", w.word);
                o.put("s", w.startMs);
                o.put("e", w.endMs);
                o.put("c", w.confidence);
                arr.put(o);
            }
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            Files.write(tmp.toPath(), arr.toString().getBytes(StandardCharsets.UTF_8));
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }

    private static long currentHeapMb() {
        Runtime rt = Runtime.getRuntime();
        return Math.max(0L, (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L));
    }
}
