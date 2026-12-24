package com.jarvis.ai;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Optional loader for genuine forced-aligned Hindi word/phrase timestamps (Version 1015).
 *
 * Looks for project-stored alignment JSON under either:
 *   1. artifacts/word_timestamps.json
 *   2. workflow_artifacts.json -> "alignedWordTimestamps"
 *
 * Supported schema (keyed by original 1-based scene number):
 * {
 *   "scenes": {
 *     "1": [ { "word": "निवेश", "startMs": 420, "endMs": 860, "exactWord": true } ]
 *   }
 * }
 *
 * Strictly returns an empty map when no genuine alignment metadata exists.
 * Never fabricates, guesses, or synthesizes word timestamps.
 */
final class Sample4WordAlignmentStore {

    static final String RELATIVE_PATH = "artifacts/word_timestamps.json";
    static final String ARTIFACT_KEY = "alignedWordTimestamps";

    private Sample4WordAlignmentStore() {}

    /** Loads optional genuine word timestamps for a project, keyed by original scene number. */
    static Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> loadForProject(
        ProjectRepository repo,
        String projectId
    ) {
        if (repo == null || projectId == null || projectId.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            File file = repo.resolveArtifactFile(projectId, RELATIVE_PATH);
            if (file != null && file.isFile() && file.length() > 2L && file.length() < 8L * 1024L * 1024L) {
                String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> parsed = parseJson(new JSONObject(raw));
                if (!parsed.isEmpty()) return parsed;
            }
        } catch (Exception ignored) {
        }
        try {
            JSONObject art = repo.loadWorkflowArtifacts(projectId);
            if (art != null) {
                JSONObject embedded = art.optJSONObject(ARTIFACT_KEY);
                if (embedded != null) {
                    return parseJson(embedded);
                }
            }
        } catch (Exception ignored) {
        }
        return Collections.emptyMap();
    }

    /** Parses alignment metadata safely; ignores malformed or non-positive spans. */
    static Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> parseJson(JSONObject root) {
        if (root == null) return Collections.emptyMap();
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
                wordMap.putIfAbsent(word, new Sample4WordSyncPlan.AlignedSpan(startMs, endMs, exactWord));
            }
            if (!wordMap.isEmpty()) {
                result.put(sceneNumber, Collections.unmodifiableMap(wordMap));
            }
        }
        return result.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(result);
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
