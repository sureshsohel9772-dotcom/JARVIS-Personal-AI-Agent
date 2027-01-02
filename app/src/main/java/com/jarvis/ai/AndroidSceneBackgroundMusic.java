package com.jarvis.ai;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Loads only the needed original instrumental assets. No networking or extra storage permission. */
final class AndroidSceneBackgroundMusic {
    private static final String ASSET_ROOT = "bgm/";
    private AndroidSceneBackgroundMusic() {}

    static SceneBackgroundMusic.Mix prepare(Context context, File workDir, LocalFinalEditPlan plan,
            List<String> scripts, List<String> subjectScripts, int rate, long frames,
            LocalFinalVideoService.Cancellation cancel, boolean enabled) throws InterruptedException {
        if (!enabled) return SceneBackgroundMusic.Mix.silent("DISABLED");
        List<SceneBackgroundMusic.Segment> segments = SceneBackgroundMusic.select(plan, scripts, subjectScripts);
        if (segments.isEmpty()) return SceneBackgroundMusic.Mix.silent("NO_SCENE_SCRIPT");
        Map<SceneBackgroundMusic.Mood, short[]> tracks = new EnumMap<>(SceneBackgroundMusic.Mood.class);
        try {
            for (SceneBackgroundMusic.Segment segment : segments) {
                LocalFinalVideoService.check(cancel);
                if (!tracks.containsKey(segment.mood)) {
                    tracks.put(segment.mood, load(context, workDir, segment.mood.asset, cancel));
                }
            }
            return new SceneBackgroundMusic.Mix(segments, tracks, rate, frames, "READY");
        } catch (IOException | RuntimeException e) {
            // Optional music must never prevent a new export or alter the narration/SFX path.
            return SceneBackgroundMusic.Mix.silent("ASSET_UNAVAILABLE");
        }
    }

    private static short[] load(Context context, File workDir, String name,
            LocalFinalVideoService.Cancellation cancel) throws IOException, InterruptedException {
        File folder = workDir != null ? workDir : context.getCacheDir();
        File encoded = File.createTempFile("jarvis-bgm-", ".mp3", folder);
        File raw = null;
        try {
            raw = File.createTempFile("jarvis-bgm-", ".pcm", folder);
            try (InputStream in = context.getAssets().open(ASSET_ROOT + name + ".mp3");
                 FileOutputStream out = new FileOutputStream(encoded)) {
                byte[] buf = new byte[16384];
                int count;
                while ((count = in.read(buf)) != -1) {
                    LocalFinalVideoService.check(cancel);
                    out.write(buf, 0, count);
                }
            }
            MasterAudioVideoSync.decodeAudioToPcm16(encoded, raw, SceneBackgroundMusic.SOURCE_RATE, 1, cancel);
            long length = raw.length();
            if (length < 2L * SceneBackgroundMusic.SOURCE_RATE * 3 ||
                    length > 2L * SceneBackgroundMusic.SOURCE_RATE * 40 || (length & 1L) != 0) {
                throw new IOException("Unexpected background-music PCM size");
            }
            short[] pcm = new short[(int) (length / 2L)];
            int index = 0;
            boolean audible = false;
            try (FileInputStream in = new FileInputStream(raw)) {
                byte[] buffer = new byte[32768];
                int want;
                while ((want = Math.min(buffer.length, (pcm.length - index) * 2)) > 0) {
                    LocalFinalVideoService.check(cancel);
                    int read = 0;
                    while (read < want) {
                        int count = in.read(buffer, read, want - read);
                        if (count < 0) throw new IOException("Incomplete background-music PCM");
                        read += count;
                    }
                    for (int i = 0; i < want; i += 2) {
                        short value = (short) ((buffer[i] & 255) | ((buffer[i + 1] & 255) << 8));
                        pcm[index++] = value;
                        if (Math.abs((int) value) > 100) audible = true;
                    }
                }
            }
            if (!audible) throw new IOException("Silent background music");
            return pcm;
        } finally {
            encoded.delete();
            if (raw != null) raw.delete();
        }
    }

    static JSONObject report(SceneBackgroundMusic.Mix mix) throws JSONException {
        JSONArray scenes = new JSONArray();
        for (SceneBackgroundMusic.Segment segment : mix.segments()) {
            scenes.put(new JSONObject().put("sceneNumber", segment.sceneNumber)
                .put("startMs", segment.startMs).put("endMs", segment.endMs)
                .put("mood", segment.mood.asset));
        }
        return new JSONObject().put("mode", SceneBackgroundMusic.MODE)
            .put("status", mix.status()).put("applied", mix.applied())
            .put("source", "JARVIS_ORIGINAL_OFFLINE")
            .put("volumePercent", mix.applied() ? SceneBackgroundMusic.VOLUME_PERCENT : 0)
            .put("scenes", scenes);
    }

    /** Allow legacy no-BGM exports, but require honest, contiguous scene evidence for new mixes. */
    static boolean validReport(JSONObject report, JSONArray timeline) {
        if (report == null || !report.optBoolean("applied", false)
                || !"MIXED".equals(report.optString("status"))
                || !SceneBackgroundMusic.MODE.equals(report.optString("mode"))
                || !"JARVIS_ORIGINAL_OFFLINE".equals(report.optString("source"))
                || report.optInt("volumePercent", -1) != SceneBackgroundMusic.VOLUME_PERCENT) return false;
        JSONArray rows = report.optJSONArray("scenes");
        if (rows == null || rows.length() == 0 || timeline == null || timeline.length() != rows.length()) return false;
        long end = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            JSONObject original = timeline.optJSONObject(i);
            if (row == null || row.optInt("sceneNumber", -1) != i + 1
                    || row.optLong("startMs", -1) != end || row.optLong("endMs", 0) <= end) return false;
            if (original == null || original.optInt("sceneNumber", -1) != i + 1
                    || original.optLong("startMs", -1) != row.optLong("startMs")
                    || original.optLong("endMs", -1) != row.optLong("endMs")) return false;
            boolean known = false;
            for (SceneBackgroundMusic.Mood mood : SceneBackgroundMusic.Mood.values()) {
                if (mood.asset.equals(row.optString("mood"))) known = true;
            }
            if (!known) return false;
            end = row.optLong("endMs");
        }
        return true;
    }
}
