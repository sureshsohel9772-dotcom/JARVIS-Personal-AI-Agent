package com.jarvis.ai;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent store & validator for genuine forced-aligned Hindi word/phrase timestamps (V1016).
 *
 * Schema v2 stored at `artifacts/word_timestamps.json`:
 * {
 *   "schemaVersion": 2,
 *   "modelId": "vosk-model-small-hi-0.22",
 *   "modelLicense": "Apache-2.0",
 *   "alignmentMethod": "VOSK_HINDI_FORCED_ALIGNMENT",
 *   "sourceAudioSha256": "...",
 *   "scriptSha256": "...",
 *   "exactWordRatio": 0.91,
 *   "avgConfidence": 0.87,
 *   "scenes": { "1": [ { "word": "...", "startMs": 120, "endMs": 640, "confidence": 0.92, "exactWord": true, "interpolated": false } ] },
 *   "sceneBoundaries": [ { "sceneNumber": 1, "startMs": 0, "endMs": 1360, "speechStartMs": 120, "speechEndMs": 1240, ... } ]
 * }
 *
 * Backward-compatible with V1015 JSON. Never fabricates or guesses timestamps when absent.
 */
final class Sample4WordAlignmentStore {

    static final int SCHEMA_VERSION = 2;
    static final String RELATIVE_PATH = "artifacts/word_timestamps.json";
    static final String ARTIFACT_KEY = "alignedWordTimestamps";

    static final class SceneBoundary {
        final int sceneNumber;
        final long startMs;
        final long endMs;
        final long speechStartMs;
        final long speechEndMs;
        final double matchedRatio;
        final double avgConfidence;

        SceneBoundary(int sceneNumber, long startMs, long endMs, long speechStartMs, long speechEndMs,
                      double matchedRatio, double avgConfidence) {
            this.sceneNumber = sceneNumber;
            this.startMs = startMs;
            this.endMs = endMs;
            this.speechStartMs = speechStartMs;
            this.speechEndMs = speechEndMs;
            this.matchedRatio = matchedRatio;
            this.avgConfidence = avgConfidence;
        }
    }

    static final class LoadedAlignment {
        final int schemaVersion;
        final String modelId;
        final String alignmentMethod;
        final String sourceAudioSha256;
        final String scriptSha256;
        final double exactWordRatio;
        final double avgConfidence;
        final long elapsedMs;
        final long peakHeapMb;
        final String thermalStatus;
        final Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordSpans;
        final Map<Integer, SceneBoundary> sceneBoundaries;

        LoadedAlignment(int schemaVersion, String modelId, String alignmentMethod,
                        String sourceAudioSha256, String scriptSha256, double exactWordRatio,
                        double avgConfidence, long elapsedMs, long peakHeapMb, String thermalStatus,
                        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordSpans,
                        Map<Integer, SceneBoundary> sceneBoundaries) {
            this.schemaVersion = schemaVersion;
            this.modelId = modelId == null ? "" : modelId;
            this.alignmentMethod = alignmentMethod == null ? "" : alignmentMethod;
            this.sourceAudioSha256 = sourceAudioSha256 == null ? "" : sourceAudioSha256;
            this.scriptSha256 = scriptSha256 == null ? "" : scriptSha256;
            this.exactWordRatio = exactWordRatio;
            this.avgConfidence = avgConfidence;
            this.elapsedMs = elapsedMs;
            this.peakHeapMb = peakHeapMb;
            this.thermalStatus = thermalStatus == null ? "UNKNOWN" : thermalStatus;
            this.wordSpans = Collections.unmodifiableMap(wordSpans);
            this.sceneBoundaries = Collections.unmodifiableMap(sceneBoundaries);
        }

        boolean isCacheValid(String expectedAudioSha, String expectedScriptSha) {
            if (wordSpans.isEmpty()) return false;
            if (sourceAudioSha256.isEmpty() || scriptSha256.isEmpty()) return false;
            return sourceAudioSha256.equalsIgnoreCase(expectedAudioSha)
                && scriptSha256.equalsIgnoreCase(expectedScriptSha);
        }

        List<Long> orderedDurationsFor(List<Integer> sceneNumbers) {
            if (sceneNumbers == null || sceneBoundaries.size() != sceneNumbers.size()) return null;
            List<Long> out = new ArrayList<>(sceneNumbers.size());
            for (int num : sceneNumbers) {
                SceneBoundary b = sceneBoundaries.get(num);
                if (b == null || b.endMs <= b.startMs) return null;
                out.add(b.endMs - b.startMs);
            }
            return out;
        }
    }

    private Sample4WordAlignmentStore() {}

    /** Loads optional genuine word timestamps for a project, keyed by original scene number. */
    static Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> loadForProject(
        ProjectRepository repo,
        String projectId
    ) {
        LoadedAlignment full = loadFullForProject(repo, projectId);
        return full != null ? full.wordSpans : Collections.emptyMap();
    }

    /** Loads full alignment metadata including hashes, confidence, model info, and scene boundaries. */
    static LoadedAlignment loadFullForProject(ProjectRepository repo, String projectId) {
        if (repo == null || projectId == null || projectId.trim().isEmpty()) {
            return null;
        }
        try {
            File file = repo.resolveArtifactFile(projectId, RELATIVE_PATH);
            if (file != null && file.isFile() && file.length() > 2L && file.length() < 16L * 1024L * 1024L) {
                String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                LoadedAlignment loaded = parseFullJson(new JSONObject(raw));
                if (loaded != null && !loaded.wordSpans.isEmpty()) return loaded;
            }
        } catch (Exception ignored) {
        }
        try {
            JSONObject art = repo.loadWorkflowArtifacts(projectId);
            if (art != null) {
                JSONObject embedded = art.optJSONObject(ARTIFACT_KEY);
                if (embedded != null) {
                    return parseFullJson(embedded);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Persists verified forced alignment result atomically to `artifacts/word_timestamps.json`. */
    static File saveForProject(
        ProjectRepository repo,
        String projectId,
        HindiScriptForcedAligner.FullAlignment alignment,
        String sourceAudioSha256,
        String scriptSha256,
        long elapsedMs,
        long peakHeapMb,
        String thermalStatus
    ) throws Exception {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("modelId", alignment.modelId);
        root.put("modelLicense", HindiAlignmentModelManager.MODEL_LICENSE);
        root.put("alignmentMethod", alignment.method);
        root.put("sourceAudioSha256", sourceAudioSha256);
        root.put("scriptSha256", scriptSha256);
        root.put("exactWordCount", alignment.exactWordCount);
        root.put("totalWordCount", alignment.totalWordCount);
        root.put("exactWordRatio", alignment.exactWordRatio);
        root.put("avgConfidence", alignment.avgConfidence);
        root.put("elapsedMs", elapsedMs);
        root.put("peakHeapMb", peakHeapMb);
        root.put("thermalStatus", thermalStatus == null ? "UNKNOWN" : thermalStatus);
        root.put("createdAtMs", System.currentTimeMillis());

        JSONObject scenesObj = new JSONObject();
        JSONArray boundsArr = new JSONArray();
        for (HindiScriptForcedAligner.SceneAlignment sa : alignment.scenes) {
            JSONArray wordsArr = new JSONArray();
            for (HindiScriptForcedAligner.AlignedWord aw : sa.words) {
                JSONObject wObj = new JSONObject();
                wObj.put("word", aw.originalWord);
                wObj.put("startMs", aw.startMs);
                wObj.put("endMs", aw.endMs);
                wObj.put("confidence", aw.confidence);
                wObj.put("exactWord", aw.exactWord);
                wObj.put("interpolated", aw.interpolated);
                wordsArr.put(wObj);
            }
            scenesObj.put(String.valueOf(sa.sceneNumber), wordsArr);

            JSONObject bObj = new JSONObject();
            bObj.put("sceneNumber", sa.sceneNumber);
            bObj.put("startMs", sa.startMs);
            bObj.put("endMs", sa.endMs);
            bObj.put("speechStartMs", sa.speechStartMs);
            bObj.put("speechEndMs", sa.speechEndMs);
            bObj.put("exactWordCount", sa.exactWordCount);
            bObj.put("totalWordCount", sa.totalWordCount);
            bObj.put("matchedRatio", sa.matchedRatio);
            bObj.put("avgConfidence", sa.avgConfidence);
            boundsArr.put(bObj);
        }
        root.put("scenes", scenesObj);
        root.put("sceneBoundaries", boundsArr);

        byte[] bytes = root.toString(2).getBytes(StandardCharsets.UTF_8);
        File target = repo.resolveArtifactFile(projectId, RELATIVE_PATH);
        if (target == null) {
            throw new java.io.IOException("Unable to resolve alignment artifact path.");
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new java.io.IOException("Unable to create artifacts directory for word_timestamps.json.");
        }
        File temp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        try {
            Files.write(temp.toPath(), bytes);
            if (target.exists() && !target.delete()) {
                throw new java.io.IOException("Unable to replace existing word_timestamps.json.");
            }
            if (!temp.renameTo(target)) {
                Files.write(target.toPath(), bytes);
                temp.delete();
            }
            return target;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    /** Parses alignment metadata safely; ignores malformed or non-positive spans. */
    static Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> parseJson(JSONObject root) {
        LoadedAlignment loaded = parseFullJson(root);
        return loaded != null ? loaded.wordSpans : Collections.emptyMap();
    }

    static LoadedAlignment parseFullJson(JSONObject root) {
        if (root == null) return null;
        JSONObject scenesObj = root.optJSONObject("scenes");
        if (scenesObj == null) scenesObj = root;

        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> result = new HashMap<>();
        Iterator<String> keys = scenesObj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            int sceneNumber;
            try {
                sceneNumber = Integer.parseInt(key.trim());
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (sceneNumber < 1) continue;

            JSONArray arr = scenesObj.optJSONArray(key);
            if (arr == null || arr.length() == 0) continue;

            Map<String, Sample4WordSyncPlan.AlignedSpan> wordMap = new HashMap<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject entry = arr.optJSONObject(i);
                if (entry == null) continue;
                String word = entry.optString("word", "").trim();
                if (word.isEmpty()) continue;
                if (!entry.has("startMs") || !entry.has("endMs")) continue;
                long startMs = entry.optLong("startMs", -1L);
                long endMs = entry.optLong("endMs", -1L);
                if (startMs < 0L || endMs <= startMs) continue;
                boolean exactWord = entry.optBoolean("exactWord", false);
                Sample4WordSyncPlan.AlignedSpan span = new Sample4WordSyncPlan.AlignedSpan(startMs, endMs, exactWord);
                wordMap.putIfAbsent(word, span);
                String stripped = HindiScriptForcedAligner.stripEdgePunctuation(word);
                if (!stripped.isEmpty()) wordMap.putIfAbsent(stripped, span);
            }
            if (!wordMap.isEmpty()) {
                result.put(sceneNumber, Collections.unmodifiableMap(wordMap));
            }
        }

        Map<Integer, SceneBoundary> boundsMap = new HashMap<>();
        JSONArray bArr = root.optJSONArray("sceneBoundaries");
        if (bArr != null) {
            for (int i = 0; i < bArr.length(); i++) {
                JSONObject b = bArr.optJSONObject(i);
                if (b == null) continue;
                int num = b.optInt("sceneNumber", 0);
                long s = b.optLong("startMs", -1L);
                long e = b.optLong("endMs", -1L);
                if (num < 1 || s < 0L || e <= s) continue;
                boundsMap.put(num, new SceneBoundary(
                    num, s, e, b.optLong("speechStartMs", s), b.optLong("speechEndMs", e),
                    b.optDouble("matchedRatio", 0.0), b.optDouble("avgConfidence", 0.0)
                ));
            }
        }

        if (result.isEmpty() && boundsMap.isEmpty()) return null;
        return new LoadedAlignment(
            root.optInt("schemaVersion", 1),
            root.optString("modelId", ""),
            root.optString("alignmentMethod", ""),
            root.optString("sourceAudioSha256", ""),
            root.optString("scriptSha256", ""),
            root.optDouble("exactWordRatio", 0.0),
            root.optDouble("avgConfidence", 0.0),
            root.optLong("elapsedMs", 0L),
            root.optLong("peakHeapMb", 0L),
            root.optString("thermalStatus", "UNKNOWN"),
            result,
            boundsMap
        );
    }

    /**
     * Rebases per-scene global word timestamps onto a concatenated preview timeline so
     * selected scenes (e.g., S1, S30, S65, S100, S133) keep accurate intra-scene offsets.
     */
    static Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> rebaseForPreview(
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> fullAlignments,
        LocalFinalEditPlan fullPlan,
        LocalFinalEditPlan previewPlan
    ) {
        if (fullAlignments == null || fullAlignments.isEmpty() || fullPlan == null || previewPlan == null) {
            return Collections.emptyMap();
        }
        Map<Integer, LocalFinalEditPlan.Scene> fullByNum = new HashMap<>();
        for (LocalFinalEditPlan.Scene s : fullPlan.scenes) fullByNum.put(s.number, s);

        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> rebased = new HashMap<>();
        for (LocalFinalEditPlan.Scene ps : previewPlan.scenes) {
            Map<String, Sample4WordSyncPlan.AlignedSpan> src = fullAlignments.get(ps.number);
            LocalFinalEditPlan.Scene fs = fullByNum.get(ps.number);
            if (src == null || src.isEmpty() || fs == null) continue;
            long delta = ps.start - fs.start;
            Map<String, Sample4WordSyncPlan.AlignedSpan> shifted = new HashMap<>();
            for (Map.Entry<String, Sample4WordSyncPlan.AlignedSpan> e : src.entrySet()) {
                Sample4WordSyncPlan.AlignedSpan sp = e.getValue();
                long ns = Math.max(ps.start, sp.startMs + delta);
                long ne = Math.min(ps.end, Math.max(ns + 40L, sp.endMs + delta));
                if (ne > ns) {
                    shifted.put(e.getKey(), new Sample4WordSyncPlan.AlignedSpan(ns, ne, sp.exactWord));
                }
            }
            if (!shifted.isEmpty()) {
                rebased.put(ps.number, Collections.unmodifiableMap(shifted));
            }
        }
        return rebased.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(rebased);
    }
}
