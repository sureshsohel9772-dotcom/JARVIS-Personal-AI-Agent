package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1025 Persisted Authoritative Render Timeline.
 *
 * Ensures Step 8 (encoding) and Step 9 (in-place verification & selective recovery)
 * consume the EXACT same scene boundaries, speech windows, scroll starts, clean-cut
 * flags, heading suppression, beat cues, and source-artwork reveal intervals.
 *
 * Backward compatible with existing V1023/V1024 MP4s (e.g., JARVIS_Final_4d3d2efc...mp4)
 * that only persisted `sceneTimeline` and `embeddedTextHandling`: honestly tags them
 * as `RECONSTRUCTED_LEGACY_SCENE_TIMELINE` while still preserving persisted
 * `estimatedSpeechStartMs` / `estimatedSpeechEndMs` and suppressed embedded-text scenes.
 */
final class Sample4AuthoritativeTimeline {

    static final String SCHEMA_VERSION = "V1025_AUTH_TIMELINE_V1";
    static final String SOURCE_PERSISTED_AUTHORITATIVE = "PERSISTED_AUTHORITATIVE";
    static final String SOURCE_RECONSTRUCTED_LEGACY = "RECONSTRUCTED_LEGACY_SCENE_TIMELINE";
    static final String SOURCE_MISSING = "MISSING";

    /** Lightweight timing-only representation of one source-artwork reveal interval. */
    static final class RevealSpec {
        final long startMs;
        final long endMs;

        RevealSpec(long startMs, long endMs) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs, endMs);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("startMs", startMs).put("endMs", endMs);
        }

        static RevealSpec fromJson(JSONObject o) {
            if (o == null) return null;
            return new RevealSpec(o.optLong("startMs", 0L), o.optLong("endMs", 0L));
        }
    }

    /** Complete authoritative schedule for one scene. */
    static final class SceneSchedule {
        final int sceneNumber;
        final long startMs;
        final long endMs;
        final long sourceDurationMs;
        final long speechStartMs;
        final long speechEndMs;
        final long scrollStartMs;
        final boolean cleanCut;
        final long headingAtMs;
        final boolean headingSuppressed;
        final Sample4MotionPlan.Page page;
        final long[] sourceLabelAt;
        final List<RevealSpec> sourceReveals;

        SceneSchedule(int sceneNumber, long startMs, long endMs, long sourceDurationMs,
                      long speechStartMs, long speechEndMs, long scrollStartMs,
                      boolean cleanCut, long headingAtMs, boolean headingSuppressed,
                      Sample4MotionPlan.Page page, long[] sourceLabelAt,
                      List<RevealSpec> sourceReveals) {
            this.sceneNumber = sceneNumber;
            this.startMs = startMs;
            this.endMs = endMs;
            this.sourceDurationMs = sourceDurationMs;
            this.speechStartMs = speechStartMs;
            this.speechEndMs = speechEndMs;
            this.scrollStartMs = scrollStartMs;
            this.cleanCut = cleanCut;
            this.headingAtMs = headingAtMs;
            this.headingSuppressed = headingSuppressed;
            this.page = page;
            this.sourceLabelAt = sourceLabelAt != null ? sourceLabelAt.clone() : new long[0];
            this.sourceReveals = sourceReveals == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(sourceReveals));
        }

        long[] sourceRevealStarts() {
            if (sourceReveals.isEmpty()) return new long[0];
            long[] out = new long[sourceReveals.size()];
            for (int i = 0; i < sourceReveals.size(); i++) {
                RevealSpec r = sourceReveals.get(i);
                out[i] = r != null ? r.startMs : Long.MAX_VALUE;
            }
            return out;
        }

        long[] sourceRevealEnds() {
            if (sourceReveals.isEmpty()) return new long[0];
            long[] out = new long[sourceReveals.size()];
            for (int i = 0; i < sourceReveals.size(); i++) {
                RevealSpec r = sourceReveals.get(i);
                out[i] = r != null ? r.endMs : 0L;
            }
            return out;
        }

        long earliestSourceRevealStartMs() {
            long min = Long.MAX_VALUE;
            for (RevealSpec r : sourceReveals) {
                if (r != null) min = Math.min(min, r.startMs);
            }
            return min;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("sceneNumber", sceneNumber);
            o.put("startMs", startMs);
            o.put("endMs", endMs);
            o.put("sourceDurationMs", sourceDurationMs);
            o.put("speechStartMs", speechStartMs);
            o.put("speechEndMs", speechEndMs);
            o.put("scrollStartMs", scrollStartMs);
            o.put("cleanCut", cleanCut);
            o.put("headingAtMs", headingAtMs);
            o.put("headingSuppressed", headingSuppressed);
            if (page != null) {
                o.put("heading", page.heading != null ? page.heading : "");
                JSONArray beats = new JSONArray();
                for (Sample4MotionPlan.Beat b : page.beats) {
                    JSONObject bo = new JSONObject();
                    bo.put("icon", b.icon != null ? b.icon.name() : "");
                    bo.put("label", b.label != null ? b.label : "");
                    bo.put("offset", b.offset);
                    bo.put("adaptive", b.adaptive);
                    bo.put("startMs", b.start);
                    bo.put("fillEndMs", b.fillEnd);
                    bo.put("labelAtMs", b.labelAt);
                    bo.put("phraseEndMs", b.phraseEnd);
                    bo.put("alignmentSource", b.alignmentSource);
                    bo.put("spokenStartMs", b.spokenStartMs);
                    bo.put("spokenEndMs", b.spokenEndMs);
                    bo.put("syncErrorMs", b.syncErrorMs);
                    bo.put("matchConfidence", b.matchConfidence);
                    bo.put("orderedStartIdx", b.orderedStartIdx);
                    bo.put("orderedEndIdx", b.orderedEndIdx);
                    beats.put(bo);
                }
                o.put("beats", beats);
            }
            JSONArray lblArr = new JSONArray();
            for (long t : sourceLabelAt) lblArr.put(t);
            o.put("sourceLabelAt", lblArr);
            JSONArray revArr = new JSONArray();
            for (RevealSpec r : sourceReveals) {
                if (r != null) revArr.put(r.toJson());
            }
            o.put("sourceReveals", revArr);
            return o;
        }
    }

    /** Loaded timeline bundle consumed by Step 9 verification and selective part repair. */
    static final class LoadedTimeline {
        final String source;
        final String schemaVersion;
        final String renderMode;
        final String alignmentFingerprint;
        final String wordSyncAlignmentMode;
        final long durationMs;
        final Map<Integer, SceneSchedule> scenesByNumber;
        final Map<Integer, Sample4MotionPlan.Page> resolvedPages;
        final Map<Integer, Long> resolvedScrollStarts;
        final Set<Integer> suppressedEmbeddedTextScenes;
        final Map<Integer, long[]> speechWindowsByScene; // [speechStartMs, speechEndMs]

        LoadedTimeline(String source, String schemaVersion, String renderMode,
                       String alignmentFingerprint, String wordSyncAlignmentMode,
                       long durationMs,
                       Map<Integer, SceneSchedule> scenesByNumber,
                       Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                       Map<Integer, Long> resolvedScrollStarts,
                       Set<Integer> suppressedEmbeddedTextScenes,
                       Map<Integer, long[]> speechWindowsByScene) {
            this.source = source == null ? SOURCE_MISSING : source;
            this.schemaVersion = schemaVersion == null ? "" : schemaVersion;
            this.renderMode = renderMode == null ? "" : renderMode;
            this.alignmentFingerprint = alignmentFingerprint == null ? "none" : alignmentFingerprint;
            this.wordSyncAlignmentMode = wordSyncAlignmentMode == null ? "" : wordSyncAlignmentMode;
            this.durationMs = durationMs;
            this.scenesByNumber = Collections.unmodifiableMap(new TreeMap<>(scenesByNumber));
            this.resolvedPages = Collections.unmodifiableMap(new TreeMap<>(resolvedPages));
            this.resolvedScrollStarts = Collections.unmodifiableMap(new TreeMap<>(resolvedScrollStarts));
            this.suppressedEmbeddedTextScenes = Collections.unmodifiableSet(new HashSet<>(suppressedEmbeddedTextScenes));
            this.speechWindowsByScene = Collections.unmodifiableMap(new TreeMap<>(speechWindowsByScene));
        }

        boolean isAuthoritative() {
            return SOURCE_PERSISTED_AUTHORITATIVE.equals(source) && !scenesByNumber.isEmpty();
        }

        boolean isHeadingSuppressed(int sceneNumber) {
            SceneSchedule ss = scenesByNumber.get(sceneNumber);
            if (ss != null && ss.headingSuppressed) return true;
            return suppressedEmbeddedTextScenes.contains(sceneNumber);
        }

        SceneSchedule scene(int sceneNumber) {
            return scenesByNumber.get(sceneNumber);
        }

        static LoadedTimeline empty() {
            return new LoadedTimeline(
                SOURCE_MISSING, "", "", "none", "", 0L,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptySet(), Collections.emptyMap()
            );
        }
    }

    private Sample4AuthoritativeTimeline() {}

    /** Serializes Step 8's exact preflight-resolved render schedule for durable Step 9 verification. */
    static JSONObject buildJson(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Sample4PreflightScheduler.PreflightReport preflight,
        Map<Integer, Sample4SourceTimeline> timelines,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        String renderMode,
        String alignmentFingerprint,
        String wordSyncAlignmentMode
    ) {
        JSONObject root = new JSONObject();
        try {
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("source", SOURCE_PERSISTED_AUTHORITATIVE);
            root.put("renderMode", renderMode != null ? renderMode : Sample4PagePlan.MODE);
            root.put("alignmentFingerprint", alignmentFingerprint != null ? alignmentFingerprint : "none");
            root.put("wordSyncAlignmentMode", wordSyncAlignmentMode != null ? wordSyncAlignmentMode : "");
            root.put("durationMs", plan != null ? plan.duration : 0L);
            root.put("sceneCount", plan != null ? plan.scenes.size() : 0);

            JSONArray scenesArr = new JSONArray();
            if (plan != null) {
                int total = plan.scenes.size();
                for (int i = 0; i < total; i++) {
                    LocalFinalEditPlan.Scene sc = plan.scenes.get(i);
                    boolean isFinal = (i == total - 1);
                    Sample4PreflightScheduler.ResolvedScene rs =
                        preflight != null ? preflight.scenesByNumber.get(sc.number) : null;
                    Sample4MotionPlan.Page page = rs != null && rs.page != null
                        ? rs.page
                        : (preflight != null ? preflight.resolvedPages.get(sc.number) : null);
                    if (page == null) {
                        String script = (scripts != null && i < scripts.size()) ? scripts.get(i) : "";
                        page = Sample4MotionPlan.create(sc, script, null, null, isFinal);
                    }
                    long authEnd = rs != null ? rs.authoritativeSpeechEndMs : Sample4PagePlan.authoritativeSpeechEnd(sc, page);
                    long scroll = rs != null ? rs.scrollStartMs
                        : (preflight != null && preflight.resolvedScrollStarts.containsKey(sc.number)
                            ? preflight.resolvedScrollStarts.get(sc.number)
                            : Sample4PagePlan.scrollStart(sc, isFinal, authEnd));
                    boolean cleanCut = rs != null ? rs.cleanCut : (!isFinal && scroll >= sc.end);
                    Sample4EmbeddedTextHandler.HandlingResult hr =
                        embeddedResults != null ? embeddedResults.get(sc.number) : null;
                    boolean headingSuppressed = (hr != null && hr.suppressDuplicateNativeLabel)
                        || (page.heading != null && Sample4KeywordSelector.selectHeading(page.heading, false).suppressed);
                    Sample4SourceTimeline src = timelines != null ? timelines.get(sc.number) : null;
                    long[] srcLabelAt = src != null && src.labelAt != null ? src.labelAt : new long[0];
                    List<RevealSpec> srcReveals = new ArrayList<>();
                    if (src != null && src.reveals != null) {
                        for (Sample4SourceTimeline.Reveal r : src.reveals) {
                            if (r != null) srcReveals.add(new RevealSpec(r.start, r.end));
                        }
                    }
                    SceneSchedule sched = new SceneSchedule(
                        sc.number, sc.start, sc.end, sc.source,
                        sc.speechStart(), authEnd, scroll, cleanCut,
                        page.headingAt, headingSuppressed, page, srcLabelAt, srcReveals
                    );
                    scenesArr.put(sched.toJson());
                }
            }
            root.put("scenes", scenesArr);
        } catch (JSONException ignored) {}
        return root;
    }

    /** Extracts scene numbers whose duplicate native heading/label was suppressed due to embedded text. */
    static Set<Integer> extractSuppressedEmbeddedScenes(JSONObject finalVid) {
        Set<Integer> out = new HashSet<>();
        if (finalVid == null) return out;
        JSONArray handling = finalVid.optJSONArray("embeddedTextHandling");
        if (handling != null) {
            for (int i = 0; i < handling.length(); i++) {
                JSONObject row = handling.optJSONObject(i);
                if (row == null) continue;
                int sn = row.optInt("sceneNumber", -1);
                if (sn > 0 && row.optBoolean("suppressDuplicateNativeLabel", false)) {
                    out.add(sn);
                }
            }
        }
        return out;
    }

    /**
     * Loads the exact authoritative timeline saved by Step 8 when present and valid.
     * Otherwise falls back honestly to reconstructing speech windows & suppressed embedded-text
     * scenes from legacy V1023/V1024 `sceneTimeline` + `embeddedTextHandling`.
     */
    static LoadedTimeline loadFromFinalMeta(JSONObject finalVid, List<Integer> orderedSceneNums) {
        if (finalVid == null || orderedSceneNums == null || orderedSceneNums.isEmpty()) {
            return LoadedTimeline.empty();
        }
        Set<Integer> suppressed = extractSuppressedEmbeddedScenes(finalVid);
        Map<Integer, long[]> speechWindows = new TreeMap<>();

        // First collect any persisted speech windows from legacy sceneTimeline.
        JSONArray legacyTl = finalVid.optJSONArray("sceneTimeline");
        if (legacyTl != null) {
            for (int i = 0; i < legacyTl.length(); i++) {
                JSONObject row = legacyTl.optJSONObject(i);
                if (row == null) continue;
                int sn = row.optInt("sceneNumber", -1);
                if (sn <= 0) continue;
                long sStart = row.optLong("estimatedSpeechStartMs", row.optLong("startMs", 0L));
                long sEnd = row.optLong("estimatedSpeechEndMs", row.optLong("endMs", sStart));
                speechWindows.put(sn, new long[]{sStart, Math.max(sStart, sEnd)});
            }
        }

        JSONObject auth = finalVid.optJSONObject("authoritativeTimeline");
        if (auth != null) {
            JSONArray scenesArr = auth.optJSONArray("scenes");
            if (scenesArr != null && scenesArr.length() == orderedSceneNums.size()) {
                Map<Integer, SceneSchedule> map = new TreeMap<>();
                Map<Integer, Sample4MotionPlan.Page> pages = new TreeMap<>();
                Map<Integer, Long> scrolls = new TreeMap<>();
                boolean allValid = true;
                for (int i = 0; i < scenesArr.length(); i++) {
                    JSONObject row = scenesArr.optJSONObject(i);
                    int expectedSn = orderedSceneNums.get(i);
                    if (row == null || row.optInt("sceneNumber", -1) != expectedSn) {
                        allValid = false;
                        break;
                    }
                    long startMs = row.optLong("startMs", -1L);
                    long endMs = row.optLong("endMs", -1L);
                    long durMs = row.optLong("sourceDurationMs", endMs - startMs);
                    if (startMs < 0L || endMs <= startMs) {
                        allValid = false;
                        break;
                    }
                    long speechStart = row.optLong("speechStartMs", startMs);
                    long speechEnd = row.optLong("speechEndMs", endMs);
                    long scrollStart = row.optLong("scrollStartMs", endMs);
                    boolean cleanCut = row.optBoolean("cleanCut", scrollStart >= endMs);
                    long headingAt = row.optLong("headingAtMs", startMs);
                    boolean headingSuppressed = row.optBoolean("headingSuppressed", suppressed.contains(expectedSn));
                    String heading = row.optString("heading", "");

                    List<Sample4MotionPlan.Beat> beats = new ArrayList<>();
                    JSONArray beatsArr = row.optJSONArray("beats");
                    if (beatsArr != null) {
                        for (int b = 0; b < beatsArr.length(); b++) {
                            JSONObject bo = beatsArr.optJSONObject(b);
                            if (bo == null) continue;
                            Sample4RecoveryPlan.Icon icon = parseIcon(bo.optString("icon", ""));
                            beats.add(new Sample4MotionPlan.Beat(
                                icon,
                                bo.optString("label", ""),
                                bo.optInt("offset", 0),
                                bo.optLong("startMs", startMs),
                                bo.optLong("fillEndMs", startMs),
                                bo.optLong("labelAtMs", startMs),
                                bo.optBoolean("adaptive", false),
                                bo.optLong("phraseEndMs", startMs),
                                bo.optString("alignmentSource", Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED),
                                bo.optLong("spokenStartMs", startMs),
                                bo.optLong("spokenEndMs", startMs),
                                bo.optLong("syncErrorMs", 0L),
                                bo.optDouble("matchConfidence", 0.0),
                                bo.optInt("orderedStartIdx", -1),
                                bo.optInt("orderedEndIdx", -1)
                            ));
                        }
                    }
                    Sample4MotionPlan.Page page = new Sample4MotionPlan.Page(heading, headingAt, beats);

                    JSONArray lblArr = row.optJSONArray("sourceLabelAt");
                    long[] srcLabels = new long[lblArr != null ? lblArr.length() : 0];
                    if (lblArr != null) {
                        for (int k = 0; k < lblArr.length(); k++) srcLabels[k] = lblArr.optLong(k, startMs);
                    }
                    JSONArray revArr = row.optJSONArray("sourceReveals");
                    List<RevealSpec> srcReveals = new ArrayList<>();
                    if (revArr != null) {
                        for (int k = 0; k < revArr.length(); k++) {
                            RevealSpec rs = RevealSpec.fromJson(revArr.optJSONObject(k));
                            if (rs != null) srcReveals.add(rs);
                        }
                    }

                    SceneSchedule ss = new SceneSchedule(
                        expectedSn, startMs, endMs, durMs,
                        speechStart, speechEnd, scrollStart, cleanCut,
                        headingAt, headingSuppressed, page, srcLabels, srcReveals
                    );
                    map.put(expectedSn, ss);
                    pages.put(expectedSn, page);
                    scrolls.put(expectedSn, scrollStart);
                    speechWindows.put(expectedSn, new long[]{speechStart, Math.max(speechStart, speechEnd)});
                    if (headingSuppressed) suppressed.add(expectedSn);
                }
                if (allValid && !map.isEmpty()) {
                    return new LoadedTimeline(
                        SOURCE_PERSISTED_AUTHORITATIVE,
                        auth.optString("schemaVersion", SCHEMA_VERSION),
                        auth.optString("renderMode", finalVid.optString("renderMode", "")),
                        auth.optString("alignmentFingerprint", "none"),
                        auth.optString("wordSyncAlignmentMode", finalVid.optString("wordSyncAlignmentMode", "")),
                        auth.optLong("durationMs", finalVid.optLong("durationMs", 0L)),
                        map, pages, scrolls, suppressed, speechWindows
                    );
                }
            }
        }

        // Legacy V1023/V1024 export: honestly mark as reconstructed while retaining speechWindows & suppressed scenes.
        return new LoadedTimeline(
            legacyTl != null && legacyTl.length() == orderedSceneNums.size()
                ? SOURCE_RECONSTRUCTED_LEGACY : SOURCE_MISSING,
            "",
            finalVid.optString("renderMode", ""),
            "legacy",
            finalVid.optString("wordSyncAlignmentMode", ""),
            finalVid.optLong("durationMs", 0L),
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.emptyMap(),
            suppressed,
            speechWindows
        );
    }

    private static Sample4RecoveryPlan.Icon parseIcon(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            return Sample4RecoveryPlan.Icon.valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
