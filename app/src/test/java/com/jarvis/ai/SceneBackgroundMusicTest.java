package com.jarvis.ai;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;

public class SceneBackgroundMusicTest {
    private static LocalFinalEditPlan plan(List<String> scripts) {
        List<Integer> ids = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < scripts.size(); i++) { ids.add(i + 1); times.add(2000L); }
        return LocalFinalEditPlan.createWithExactSegments(ids, scripts, times, null);
    }

    @Test public void selectsEachHindiSceneAndUsesSubjectForNeutralScene() {
        List<String> scripts = Arrays.asList("ग्राहक और बिक्री", "इस मुश्किल समस्या का समाधान", "सपना और मेहनत से सफलता", "अकेलेपन का दर्द", "अब इसे देखिए");
        LocalFinalEditPlan p = plan(scripts);
        List<SceneBackgroundMusic.Segment> result = SceneBackgroundMusic.select(p, scripts,
            Collections.singletonList("बिजनेस व्यापार कंपनी ग्राहक बिक्री निवेश"));
        assertEquals(5, result.size());
        assertEquals(SceneBackgroundMusic.Mood.BUSINESS, result.get(0).mood);
        assertEquals(SceneBackgroundMusic.Mood.TENSION, result.get(1).mood);
        assertEquals(SceneBackgroundMusic.Mood.UPLIFT, result.get(2).mood);
        assertEquals(SceneBackgroundMusic.Mood.REFLECT, result.get(3).mood);
        assertEquals(SceneBackgroundMusic.Mood.BUSINESS, result.get(4).mood);
        for (int i = 0; i < result.size(); i++) {
            assertEquals(i + 1, result.get(i).sceneNumber);
            assertEquals(p.scenes.get(i).start, result.get(i).startMs);
            assertEquals(p.scenes.get(i).end, result.get(i).endMs);
        }
    }

    @Test public void previewPreservesOriginalSceneNumbersAndGlobalSubject() {
        List<String> scenes = Arrays.asList("Now this one", "a difficult problem");
        LocalFinalEditPlan p = LocalFinalEditPlan.createWithExactSegments(
            Arrays.asList(3, 97), scenes, Arrays.asList(1200L, 2500L), null);
        List<SceneBackgroundMusic.Segment> result = SceneBackgroundMusic.select(p, scenes,
            Collections.singletonList("business customer sales investment"));
        assertEquals(3, result.get(0).sceneNumber);
        assertEquals(97, result.get(1).sceneNumber);
        assertEquals(SceneBackgroundMusic.Mood.BUSINESS, result.get(0).mood);
        assertEquals(SceneBackgroundMusic.Mood.TENSION, result.get(1).mood);
        assertEquals(1200L, result.get(1).startMs);
        assertEquals(3700L, result.get(1).endMs);
    }

    private static short[] testSamples(int value) {
        short[] data = new short[SceneBackgroundMusic.SOURCE_RATE * 4];
        Arrays.fill(data, (short) value);
        return data;
    }

    @Test public void crossfadesAtExactSceneBoundaryAndEndsAtZero() {
        List<String> scripts = Arrays.asList("business sales", "success confidence", "success confidence");
        LocalFinalEditPlan p = plan(scripts);
        Map<SceneBackgroundMusic.Mood, short[]> tracks = new EnumMap<>(SceneBackgroundMusic.Mood.class);
        tracks.put(SceneBackgroundMusic.Mood.BUSINESS, testSamples(10000));
        tracks.put(SceneBackgroundMusic.Mood.UPLIFT, testSamples(-10000));
        SceneBackgroundMusic.Mix mix = new SceneBackgroundMusic.Mix(SceneBackgroundMusic.select(p, scripts, scripts),
            tracks, 1000, 6000, "READY");
        assertEquals(0, mix.sample(0));
        assertEquals(800, mix.sample(1000));
        assertEquals(800, mix.sample(2000));
        assertEquals(0, mix.sample(2325));
        assertEquals(-800, mix.sample(2650));
        assertEquals(-800, mix.sample(4000)); // same mood: no new fade or restart
        assertEquals(0, mix.sample(5999));
        assertEquals(0, mix.sample(6000));
    }

    @Test public void limitsOnlyMusicToHeadroomAndNeverChangesSilentPath() {
        SceneBackgroundMusic.Mix mix = SceneBackgroundMusic.Mix.silent("DISABLED");
        assertEquals(1234, mix.addTo(1234, 0));
        assertFalse(mix.applied());
        assertEquals(0, mix.sample(100));
        assertEquals("DISABLED", mix.status());
        assertEquals(32767, mix.addTo(32760, 80));
        assertEquals(-32768, mix.addTo(-32750, -80));
        assertTrue(mix.applied());
        assertEquals(80, mix.addTo(0, 80));
    }

    @Test public void rejectsMismatchedSceneListsInsteadOfPlayingWrongTrack() {
        List<String> scripts = Arrays.asList("one", "two");
        assertTrue(SceneBackgroundMusic.select(plan(scripts), Collections.singletonList("one"), scripts).isEmpty());
    }

    @Test public void step9RequiresActualMixAndMatchingSceneTimeline() throws Exception {
        List<String> scripts = Arrays.asList("business sales", "success confidence");
        LocalFinalEditPlan p = plan(scripts);
        Map<SceneBackgroundMusic.Mood, short[]> tracks = new EnumMap<>(SceneBackgroundMusic.Mood.class);
        tracks.put(SceneBackgroundMusic.Mood.BUSINESS, testSamples(10000));
        tracks.put(SceneBackgroundMusic.Mood.UPLIFT, testSamples(10000));
        SceneBackgroundMusic.Mix mix = new SceneBackgroundMusic.Mix(SceneBackgroundMusic.select(p, scripts, scripts),
            tracks, 1000, 4000, "READY");
        JSONArray timeline = new JSONArray();
        for (LocalFinalEditPlan.Scene scene : p.scenes) {
            timeline.put(new JSONObject().put("sceneNumber", scene.number).put("startMs", scene.start).put("endMs", scene.end));
        }
        JSONObject legacy = new JSONObject().put("backgroundMusicAllowed", false).put("sceneTimeline", timeline);
        assertFalse(LocalFinalVideoService.canReuseFinalForAudioMode(legacy, true));
        assertTrue(LocalFinalVideoService.canReuseFinalForAudioMode(legacy, false));
        assertFalse(AndroidSceneBackgroundMusic.validReport(AndroidSceneBackgroundMusic.report(mix), timeline));
        JSONObject notMixed = new JSONObject().put("backgroundMusicAllowed", true)
            .put("sceneTimeline", timeline).put("sceneBackgroundMusic", AndroidSceneBackgroundMusic.report(mix));
        assertFalse(LocalFinalVideoService.canReuseFinalForAudioMode(notMixed, true));
        mix.addTo(0, mix.sample(1000));
        JSONObject report = AndroidSceneBackgroundMusic.report(mix);
        assertTrue(AndroidSceneBackgroundMusic.validReport(report, timeline));
        JSONObject bgmFinal = new JSONObject().put("backgroundMusicAllowed", true)
            .put("sceneTimeline", timeline).put("sceneBackgroundMusic", report);
        assertTrue(LocalFinalVideoService.canReuseFinalForAudioMode(bgmFinal, true));
        assertFalse(AndroidSceneBackgroundMusic.validReport(report, new JSONArray()));
        report.optJSONArray("scenes").getJSONObject(1).put("startMs", 2001L);
        assertFalse(AndroidSceneBackgroundMusic.validReport(report, timeline));
        assertFalse(LocalFinalVideoService.canReuseFinalForAudioMode(bgmFinal, true));
    }
}
