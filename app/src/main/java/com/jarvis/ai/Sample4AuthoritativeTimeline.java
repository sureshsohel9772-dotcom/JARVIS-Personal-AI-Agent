package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1026 Persisted Authoritative Render Timeline & Legacy Trace Recovery.
 *
 * Ensures Step 8 (encoding) and Step 9 (in-place verification, migration & selective recovery)
 * share ONE authoritative timeline with exact scene boundaries, speech windows, scroll starts,
 * clean-cut flags, heading suppression, beat cues, and source-artwork reveal intervals.
 *
 * V1026 Legacy Recovery (NO pixel-derived timing cheating!):
 * For V1023/V1024/V1025 MP4s lacking `authoritativeTimeline`, deterministically recovers the
 * original Step 8 schedule ONLY from persisted non-pixel evidence:
 *   1. `finalExportedVideo.sample3dQualityReport.scenes[]` (rendered/planned revealEvents,
 *      iconRevealTimestampsMs, textRevealTimestampsMs, transitionStartMs, speechStart/EndMs)
 *   2. `artifacts.sample4SfxCues[]` (scene_<N>_headline / source_part_pop / color_label / scroll_off)
 *   3. `finalExportedVideo.embeddedTextHandling[]` (duplicate native label suppression)
 *   4. `finalExportedVideo.sceneTimeline[]` (scene bounds & pause-assisted speech windows)
 *
 * Never derives expected reveal timestamps from observed decoded video pixels.
 */
final class Sample4AuthoritativeTimeline {

    static final String SCHEMA_VERSION = "V1026_AUTH_TIMELINE_V2";
    static final String SCHEMA_VERSION_V1025 = "V1025_AUTH_TIMELINE_V1";
    static final String SOURCE_PERSISTED_AUTHORITATIVE = "PERSISTED_AUTHORITATIVE";
    static final String SOURCE_MIGRATED_LEGACY_TRACES = "MIGRATED_LEGACY_RENDER_TRACES";
    static final String SOURCE_RECONSTRUCTED_LEGACY = "RECONSTRUCTED_LEGACY_SCENE_TIMELINE";
    static final String SOURCE_MISSING = "MISSING";

    private static final Pattern SFX_SCENE_PATTERN = Pattern.compile("^scene_(\\d+)_(.+)$");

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

    /** Complete authoritative or trace-recovered schedule for one scene. */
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
        final boolean traceRecovered;
        final String sceneEvidenceSource;

        SceneSchedule(int sceneNumber, long startMs, long endMs, long sourceDurationMs,
                      long speechStartMs, long speechEndMs, long scrollStartMs,
                      boolean cleanCut, long headingAtMs, boolean headingSuppressed,
                      Sample4MotionPlan.Page page, long[] sourceLabelAt,
                      List<RevealSpec> sourceReveals) {
            this(sceneNumber, startMs, endMs, sourceDurationMs,
                speechStartMs, speechEndMs, scrollStartMs, cleanCut,
                headingAtMs, headingSuppressed, page, sourceLabelAt, sourceReveals,
                true, SOURCE_PERSISTED_AUTHORITATIVE);
        }

        SceneSchedule(int sceneNumber, long startMs, long endMs, long sourceDurationMs,
                      long speechStartMs, long speechEndMs, long scrollStartMs,
                      boolean cleanCut, long headingAtMs, boolean headingSuppressed,
                      Sample4MotionPlan.Page page, long[] sourceLabelAt,
                      List<RevealSpec> sourceReveals,
                      boolean traceRecovered, String sceneEvidenceSource) {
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
            this.traceRecovered = traceRecovered;
            this.sceneEvidenceSource = sceneEvidenceSource == null ? "" : sceneEvidenceSource;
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
            o.put("traceRecovered", traceRecovered);
            if (!sceneEvidenceSource.isEmpty()) o.put("sceneEvidenceSource", sceneEvidenceSource);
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

    /** Loaded timeline bundle consumed by Step 9 verification, migration, and selective part repair. */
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
        final int tracedScenesCount;
        final JSONObject migrationProvenance;

        LoadedTimeline(String source, String schemaVersion, String renderMode,
                       String alignmentFingerprint, String wordSyncAlignmentMode,
                       long durationMs,
                       Map<Integer, SceneSchedule> scenesByNumber,
                       Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                       Map<Integer, Long> resolvedScrollStarts,
                       Set<Integer> suppressedEmbeddedTextScenes,
                       Map<Integer, long[]> speechWindowsByScene) {
            this(source, schemaVersion, renderMode, alignmentFingerprint, wordSyncAlignmentMode,
                durationMs, scenesByNumber, resolvedPages, resolvedScrollStarts,
                suppressedEmbeddedTextScenes, speechWindowsByScene,
                SOURCE_PERSISTED_AUTHORITATIVE.equals(source) ? scenesByNumber.size() : 0, null);
        }

        LoadedTimeline(String source, String schemaVersion, String renderMode,
                       String alignmentFingerprint, String wordSyncAlignmentMode,
                       long durationMs,
                       Map<Integer, SceneSchedule> scenesByNumber,
                       Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                       Map<Integer, Long> resolvedScrollStarts,
                       Set<Integer> suppressedEmbeddedTextScenes,
                       Map<Integer, long[]> speechWindowsByScene,
                       int tracedScenesCount,
                       JSONObject migrationProvenance) {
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
            this.tracedScenesCount = Math.max(0, tracedScenesCount);
            this.migrationProvenance = migrationProvenance;
        }

        /** True when EVERY scene has reliable persisted or migrated non-pixel render evidence. */
        boolean isAuthoritative() {
            return (SOURCE_PERSISTED_AUTHORITATIVE.equals(source)
                || SOURCE_MIGRATED_LEGACY_TRACES.equals(source))
                && !scenesByNumber.isEmpty();
        }

        boolean isMigratedLegacy() {
            return SOURCE_MIGRATED_LEGACY_TRACES.equals(source) && !scenesByNumber.isEmpty();
        }

        boolean isSceneAuthoritative(int sceneNumber) {
            if (SOURCE_PERSISTED_AUTHORITATIVE.equals(source)) return scenesByNumber.containsKey(sceneNumber);
            SceneSchedule ss = scenesByNumber.get(sceneNumber);
            return ss != null && ss.traceRecovered;
        }

        boolean hasAnyRecoveredScenes() {
            return !scenesByNumber.isEmpty();
        }

        boolean isHeadingSuppressed(int sceneNumber) {
            SceneSchedule ss = scenesByNumber.get(sceneNumber);
            if (ss != null && ss.headingSuppressed) return true;
            return suppressedEmbeddedTextScenes.contains(sceneNumber);
        }

        SceneSchedule scene(int sceneNumber) {
            return scenesByNumber.get(sceneNumber);
        }

        /** Serializes a recovered/migrated timeline cleanly for durable persistence. */
        JSONObject toAuthoritativeJson() {
            JSONObject root = new JSONObject();
            try {
                root.put("schemaVersion", schemaVersion.isEmpty() ? SCHEMA_VERSION : schemaVersion);
                root.put("source", source);
                root.put("renderMode", renderMode);
                root.put("alignmentFingerprint", alignmentFingerprint);
                root.put("wordSyncAlignmentMode", wordSyncAlignmentMode);
                root.put("durationMs", durationMs);
                root.put("sceneCount", scenesByNumber.size());
                root.put("tracedScenesCount", tracedScenesCount);
                root.put("neverDerivedFromObservedPixels", true);
                if (migrationProvenance != null) {
                    root.put("migrationProvenance", new JSONObject(migrationProvenance.toString()));
                }
                JSONArray scenesArr = new JSONArray();
                for (SceneSchedule ss : scenesByNumber.values()) {
                    scenesArr.put(ss.toJson());
                }
                root.put("scenes", scenesArr);
            } catch (JSONException ignored) {}
            return root;
        }

        static LoadedTimeline empty() {
            return new LoadedTimeline(
                SOURCE_MISSING, "", "", "none", "", 0L,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptySet(), Collections.emptyMap(), 0, null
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
        return buildJson(plan, scripts, preflight, timelines, embeddedResults,
            renderMode, alignmentFingerprint, wordSyncAlignmentMode, "", "");
    }

    /** V1026 overload binding authoritative timeline to verified input hashes. */
    static JSONObject buildJson(
        LocalFinalEditPlan plan,
        List<String> scripts,
        Sample4PreflightScheduler.PreflightReport preflight,
        Map<Integer, Sample4SourceTimeline> timelines,
        Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
        String renderMode,
        String alignmentFingerprint,
        String wordSyncAlignmentMode,
        String originalVoiceOverSha256,
        String originalScriptSha256
    ) {
        JSONObject root = new JSONObject();
        try {
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("source", SOURCE_PERSISTED_AUTHORITATIVE);
            root.put("renderMode", renderMode != null ? renderMode : Sample4PagePlan.MODE);
            root.put("alignmentFingerprint", alignmentFingerprint != null ? alignmentFingerprint : "none");
            root.put("wordSyncAlignmentMode", wordSyncAlignmentMode != null ? wordSyncAlignmentMode : "");
            if (originalVoiceOverSha256 != null && !originalVoiceOverSha256.isEmpty()) {
                root.put("originalVoiceOverSha256", originalVoiceOverSha256);
            }
            if (originalScriptSha256 != null && !originalScriptSha256.isEmpty()) {
                root.put("originalScriptSha256", originalScriptSha256);
            }
            root.put("engineVersion", JarvisVersionInfo.ENGINE_VERSION);
            root.put("engineVersionCode", JarvisVersionInfo.ENGINE_CODE);
            root.put("durationMs", plan != null ? plan.duration : 0L);
            root.put("sceneCount", plan != null ? plan.scenes.size() : 0);
            root.put("neverDerivedFromObservedPixels", true);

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
                        page.headingAt, headingSuppressed, page, srcLabelAt, srcReveals,
                        true, SOURCE_PERSISTED_AUTHORITATIVE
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

    /** Backward-compatible loader reading persisted metadata from `finalExportedVideo` alone. */
    static LoadedTimeline loadFromFinalMeta(JSONObject finalVid, List<Integer> orderedSceneNums) {
        return loadFromArtifactsAndFinalMeta(finalVid, null, orderedSceneNums, "", "", "none");
    }

    /**
     * V1026 Loader:
     * 1. Consumes `finalVid.authoritativeTimeline` directly when valid (`SOURCE_PERSISTED_AUTHORITATIVE`
     *    or previously migrated `SOURCE_MIGRATED_LEGACY_TRACES`).
     * 2. Otherwise attempts deterministic recovery purely from persisted non-pixel legacy traces:
     *    `sample3dQualityReport.scenes[]`, `artifacts.sample4SfxCues[]`, `embeddedTextHandling[]`,
     *    and `sceneTimeline[]`. NEVER uses decoded video pixels to redefine expected timing!
     * 3. If all ordered scenes recover valid trace schedules, tags `SOURCE_MIGRATED_LEGACY_TRACES`
     *    with provenance & SHA-256 input hashes.
     * 4. If only partial/no traces exist, keeps whatever reliable scene entries recovered and
     *    honestly tags top-level `SOURCE_RECONSTRUCTED_LEGACY` (or `SOURCE_MISSING`).
     */
    static LoadedTimeline loadFromArtifactsAndFinalMeta(
        JSONObject finalVid,
        JSONObject artifacts,
        List<Integer> orderedSceneNums,
        String originalVoiceOverSha256,
        String originalScriptSha256,
        String alignmentFingerprint
    ) {
        if (finalVid == null || orderedSceneNums == null || orderedSceneNums.isEmpty()) {
            return LoadedTimeline.empty();
        }
        Set<Integer> suppressed = extractSuppressedEmbeddedScenes(finalVid);
        Map<Integer, long[]> speechWindows = new TreeMap<>();
        Map<Integer, long[]> sceneBounds = new TreeMap<>();

        // Collect persisted scene bounds & pause-assisted speech windows from sceneTimeline.
        JSONArray legacyTl = finalVid.optJSONArray("sceneTimeline");
        if (legacyTl != null) {
            for (int i = 0; i < legacyTl.length(); i++) {
                JSONObject row = legacyTl.optJSONObject(i);
                if (row == null) continue;
                int sn = row.optInt("sceneNumber", -1);
                if (sn <= 0) continue;
                long st = row.optLong("startMs", -1L);
                long en = row.optLong("endMs", -1L);
                long dur = row.optLong("sourceDurationMs", en > st ? (en - st) : 0L);
                if (st >= 0L && en > st) {
                    sceneBounds.put(sn, new long[]{st, en, Math.max(1L, dur)});
                }
                long sStart = row.optLong("estimatedSpeechStartMs", Math.max(0L, st));
                long sEnd = row.optLong("estimatedSpeechEndMs", en > 0L ? en : sStart);
                speechWindows.put(sn, new long[]{sStart, Math.max(sStart, sEnd)});
            }
        }

        // 1. Persisted authoritative (or previously migrated) timeline.
        JSONObject auth = finalVid.optJSONObject("authoritativeTimeline");
        if (auth != null) {
            LoadedTimeline parsedAuth = parsePersistedAuthoritative(
                auth, finalVid, orderedSceneNums, suppressed, speechWindows);
            if (parsedAuth != null) {
                return parsedAuth;
            }
        }

        // 2. V1026 deterministic recovery from persisted non-pixel legacy render traces & SFX cues.
        Map<Integer, JSONObject> qrScenes = indexQualityReportScenes(finalVid);
        Map<Integer, SfxSceneEvidence> sfxScenes = indexSfxCues(artifacts != null ? artifacts.optJSONArray("sample4SfxCues") : null);
        // Also allow sample4SfxCues if embedded inside finalVid.
        if (sfxScenes.isEmpty() && finalVid.has("sample4SfxCues")) {
            sfxScenes = indexSfxCues(finalVid.optJSONArray("sample4SfxCues"));
        }

        boolean hasAnyTraceSource = !qrScenes.isEmpty() || !sfxScenes.isEmpty();
        if (hasAnyTraceSource && sceneBounds.size() == orderedSceneNums.size()) {
            Map<Integer, SceneSchedule> recoveredMap = new TreeMap<>();
            Map<Integer, Sample4MotionPlan.Page> recoveredPages = new TreeMap<>();
            Map<Integer, Long> recoveredScrolls = new TreeMap<>();
            int tracedCount = 0;
            int qrUsedCount = 0;
            int sfxUsedCount = 0;
            int suppressedCount = 0;
            int totalScenes = orderedSceneNums.size();

            for (int idx = 0; idx < totalScenes; idx++) {
                int sn = orderedSceneNums.get(idx);
                boolean isFinal = (idx == totalScenes - 1);
                long[] bounds = sceneBounds.get(sn);
                if (bounds == null) continue;
                long startMs = bounds[0];
                long endMs = bounds[1];
                long durMs = bounds[2];
                long[] sp = speechWindows.get(sn);
                long speechStart = sp != null ? clamp(sp[0], startMs, endMs) : startMs;
                long speechEnd = sp != null ? clamp(sp[1], speechStart, endMs) : endMs;

                JSONObject qrRow = qrScenes.get(sn);
                SfxSceneEvidence sfx = sfxScenes.get(sn);
                boolean headingSuppressed = suppressed.contains(sn);
                if (qrRow != null && qrRow.optString("embeddedTextAction", "").contains("SUPPRESS")) {
                    headingSuppressed = true;
                    suppressed.add(sn);
                }
                if (headingSuppressed) suppressedCount++;

                long scrollStart = isFinal ? endMs : -1L;
                String evidenceTag = "";
                if (qrRow != null) {
                    long qrSpStart = qrRow.optLong("speechStartMs", -1L);
                    long qrSpEnd = qrRow.optLong("speechEndMs", -1L);
                    if (qrSpStart >= startMs && qrSpStart <= endMs) speechStart = qrSpStart;
                    if (qrSpEnd >= speechStart && qrSpEnd <= endMs) speechEnd = qrSpEnd;
                    String transDir = qrRow.optString("transitionDirection", "");
                    if ("CLEAN_CUT".equals(transDir) || qrRow.optBoolean("isFinalSceneHeld", false)) {
                        scrollStart = endMs;
                    } else {
                        long qrTrans = qrRow.optLong("transitionStartMs", -1L);
                        if (qrTrans > startMs && qrTrans <= endMs) scrollStart = qrTrans;
                    }
                }
                if (scrollStart < 0L && sfx != null && sfx.scrollOffMs > startMs && sfx.scrollOffMs <= endMs) {
                    scrollStart = sfx.scrollOffMs;
                }
                if (scrollStart < 0L) {
                    scrollStart = isFinal ? endMs : Math.max(startMs + 1L, Math.min(endMs, speechEnd));
                }
                boolean cleanCut = !isFinal && scrollStart >= endMs;

                List<Sample4MotionPlan.Beat> beats = new ArrayList<>();
                List<Long> srcLabelList = new ArrayList<>();
                List<RevealSpec> srcReveals = new ArrayList<>();
                long headingAt = -1L;
                String headingText = "";
                boolean hasTrace = false;

                // Priority A: sample3dQualityReport.scenes[].revealEvents[] (exact Step 8 rendered/planned events).
                if (qrRow != null) {
                    JSONArray evArr = qrRow.optJSONArray("revealEvents");
                    if (evArr != null && evArr.length() > 0) {
                        for (int e = 0; e < evArr.length(); e++) {
                            JSONObject ev = evArr.optJSONObject(e);
                            if (ev == null) continue;
                            long iconAt = firstInRange(
                                startMs, endMs,
                                ev.optLong("actualIconRevealMs", -1L),
                                ev.optLong("plannedIconRevealMs", -1L));
                            long textAt = firstInRange(
                                startMs, endMs,
                                ev.optLong("actualTextRevealMs", -1L),
                                ev.optLong("plannedTextRevealMs", -1L));
                            if (iconAt < 0L && textAt < 0L) continue;
                            long cueStart = iconAt >= 0L ? iconAt : textAt;
                            long lblAt = textAt >= 0L ? textAt : iconAt;
                            long phraseStart = clamp(ev.optLong("phraseStartMs", cueStart), startMs, endMs);
                            long phraseEnd = clamp(ev.optLong("phraseEndMs", lblAt), phraseStart, endMs);
                            String alignSrc = ev.optString("alignmentSource", Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED);
                            double conf = ev.optDouble("confidence", 0.0);
                            String phrase = ev.optString("spokenPhrase", "");
                            beats.add(new Sample4MotionPlan.Beat(
                                null, phrase, 0,
                                cueStart, Math.max(cueStart, lblAt), lblAt,
                                false, phraseEnd, alignSrc,
                                phraseStart, phraseEnd, ev.optLong("syncErrorMs", 0L),
                                conf, -1, -1
                            ));
                            srcLabelList.add(lblAt);
                            srcReveals.add(new RevealSpec(cueStart, Math.max(cueStart, lblAt)));
                            hasTrace = true;
                        }
                    }

                    // Priority B: flat iconRevealTimestampsMs / textRevealTimestampsMs arrays.
                    if (!hasTrace) {
                        JSONArray icons = qrRow.optJSONArray("iconRevealTimestampsMs");
                        JSONArray texts = qrRow.optJSONArray("textRevealTimestampsMs");
                        JSONArray labels = qrRow.optJSONArray("selectedLabels");
                        int count = Math.max(icons != null ? icons.length() : 0, texts != null ? texts.length() : 0);
                        String alignMode = qrRow.optString("alignmentMode", Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED);
                        for (int k = 0; k < count; k++) {
                            long ic = (icons != null && k < icons.length()) ? icons.optLong(k, -1L) : -1L;
                            long tx = (texts != null && k < texts.length()) ? texts.optLong(k, -1L) : -1L;
                            ic = inRange(ic, startMs, endMs) ? ic : -1L;
                            tx = inRange(tx, startMs, endMs) ? tx : -1L;
                            if (ic < 0L && tx < 0L) continue;
                            long cue = ic >= 0L ? ic : tx;
                            long lbl = tx >= 0L ? tx : ic;
                            String label = (labels != null && k < labels.length()) ? labels.optString(k, "") : "";
                            beats.add(new Sample4MotionPlan.Beat(
                                null, label, 0,
                                cue, Math.max(cue, lbl), lbl,
                                false, Math.max(lbl, speechEnd), alignMode,
                                cue, Math.max(lbl, speechEnd), 0L, 0.0, -1, -1
                            ));
                            srcLabelList.add(lbl);
                            srcReveals.add(new RevealSpec(cue, Math.max(cue, lbl)));
                            hasTrace = true;
                        }
                    }
                    if (hasTrace) {
                        qrUsedCount++;
                        evidenceTag = "QUALITY_REPORT_TRACE";
                    }
                }

                // Priority C: Persisted sample4SfxCues (exact Step 8 headline / source_part_pop / color_label).
                if (sfx != null) {
                    if (sfx.headlineMs >= startMs && sfx.headlineMs < scrollStart) {
                        headingAt = sfx.headlineMs;
                    }
                    if (!hasTrace && (!sfx.partPopMs.isEmpty() || !sfx.colorLabelMs.isEmpty() || headingAt >= 0L)) {
                        int count = Math.max(sfx.partPopMs.size(), sfx.colorLabelMs.size());
                        for (int k = 0; k < count; k++) {
                            long pop = k < sfx.partPopMs.size() ? sfx.partPopMs.get(k) : -1L;
                            long lbl = k < sfx.colorLabelMs.size() ? sfx.colorLabelMs.get(k) : -1L;
                            pop = inRange(pop, startMs, scrollStart) ? pop : -1L;
                            lbl = inRange(lbl, startMs, scrollStart) ? lbl : -1L;
                            if (pop < 0L && lbl < 0L) continue;
                            long cue = pop >= 0L ? pop : lbl;
                            long lAt = lbl >= 0L ? lbl : pop;
                            beats.add(new Sample4MotionPlan.Beat(
                                null, "", 0,
                                cue, Math.max(cue, lAt), lAt,
                                false, Math.max(lAt, speechEnd), Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED,
                                cue, Math.max(lAt, speechEnd), 0L, 0.0, -1, -1
                            ));
                            srcLabelList.add(lAt);
                            srcReveals.add(new RevealSpec(cue, Math.max(cue, lAt)));
                            hasTrace = true;
                        }
                        if (hasTrace) {
                            sfxUsedCount++;
                            evidenceTag = "SFX_CUE_TRACE";
                        }
                    } else if (hasTrace && sfx.headlineMs >= startMs && sfx.headlineMs < scrollStart) {
                        evidenceTag = evidenceTag + "+SFX_HEADLINE";
                    }
                }

                if (hasTrace) {
                    if (headingAt < 0L) {
                        headingAt = !srcReveals.isEmpty() ? srcReveals.get(0).startMs : startMs;
                    }
                    // If the scene had a recovered unsuppressed headline cue earlier than beats, record it.
                    if (sfx != null && sfx.headlineMs >= startMs && sfx.headlineMs < scrollStart && !headingSuppressed) {
                        headingText = "HEADING_TRACE";
                    }
                    long[] srcLabelArr = new long[srcLabelList.size()];
                    for (int k = 0; k < srcLabelList.size(); k++) srcLabelArr[k] = srcLabelList.get(k);
                    Sample4MotionPlan.Page page = new Sample4MotionPlan.Page(headingText, headingAt, beats);
                    SceneSchedule ss = new SceneSchedule(
                        sn, startMs, endMs, durMs,
                        speechStart, speechEnd, scrollStart, cleanCut,
                        headingAt, headingSuppressed, page, srcLabelArr, srcReveals,
                        true, evidenceTag
                    );
                    recoveredMap.put(sn, ss);
                    recoveredPages.put(sn, page);
                    recoveredScrolls.put(sn, scrollStart);
                    speechWindows.put(sn, new long[]{speechStart, Math.max(speechStart, speechEnd)});
                    tracedCount++;
                }
            }

            if (tracedCount > 0) {
                JSONObject prov = new JSONObject();
                try {
                    JSONArray evSources = new JSONArray();
                    if (qrUsedCount > 0) evSources.put("sample3dQualityReport.scenes");
                    if (sfxUsedCount > 0) evSources.put("sample4SfxCues");
                    if (suppressedCount > 0) evSources.put("embeddedTextHandling");
                    evSources.put("sceneTimeline");
                    prov.put("migratedFromEngineVersion", finalVid.optString("engineVersion", "LEGACY"));
                    prov.put("migratedAtMs", System.currentTimeMillis());
                    prov.put("migratedToEngineVersion", JarvisVersionInfo.ENGINE_VERSION);
                    prov.put("evidenceSources", evSources);
                    prov.put("totalScenes", totalScenes);
                    prov.put("tracedScenesCount", tracedCount);
                    prov.put("qualityReportTracedScenes", qrUsedCount);
                    prov.put("sfxCueTracedScenes", sfxUsedCount);
                    prov.put("suppressedHeadingScenes", suppressedCount);
                    prov.put("inputMp4Sha256", finalVid.optString("sha256", ""));
                    prov.put("originalVoiceOverSha256", firstNonEmpty(originalVoiceOverSha256, finalVid.optString("originalVoiceOverSha256", "")));
                    prov.put("originalScriptSha256", firstNonEmpty(originalScriptSha256, finalVid.optString("originalScriptSha256", "")));
                    prov.put("alignmentFingerprint", alignmentFingerprint != null ? alignmentFingerprint : "none");
                    prov.put("neverDerivedFromObservedPixels", true);
                } catch (JSONException ignored) {}

                boolean allRecovered = (tracedCount == totalScenes);
                String srcTag = allRecovered ? SOURCE_MIGRATED_LEGACY_TRACES : SOURCE_RECONSTRUCTED_LEGACY;
                return new LoadedTimeline(
                    srcTag,
                    SCHEMA_VERSION,
                    finalVid.optString("renderMode", Sample4PagePlan.MODE),
                    alignmentFingerprint != null ? alignmentFingerprint : "legacy-migrated",
                    finalVid.optString("wordSyncAlignmentMode", ""),
                    finalVid.optLong("durationMs", 0L),
                    recoveredMap, recoveredPages, recoveredScrolls, suppressed, speechWindows,
                    tracedCount, prov
                );
            }
        }

        // 3. No recoverable legacy traces: honestly tag as reconstructed legacy / missing.
        return new LoadedTimeline(
            legacyTl != null && legacyTl.length() == orderedSceneNums.size()
                ? SOURCE_RECONSTRUCTED_LEGACY : SOURCE_MISSING,
            "",
            finalVid.optString("renderMode", ""),
            alignmentFingerprint != null && !alignmentFingerprint.isEmpty() ? alignmentFingerprint : "legacy",
            finalVid.optString("wordSyncAlignmentMode", ""),
            finalVid.optLong("durationMs", 0L),
            Collections.emptyMap(),
            Collections.emptyMap(),
            Collections.emptyMap(),
            suppressed,
            speechWindows,
            0,
            null
        );
    }

    private static LoadedTimeline parsePersistedAuthoritative(
        JSONObject auth, JSONObject finalVid, List<Integer> orderedSceneNums,
        Set<Integer> suppressed, Map<Integer, long[]> speechWindows
    ) {
        JSONArray scenesArr = auth.optJSONArray("scenes");
        if (scenesArr == null || scenesArr.length() != orderedSceneNums.size()) {
            return null;
        }
        Map<Integer, SceneSchedule> map = new TreeMap<>();
        Map<Integer, Sample4MotionPlan.Page> pages = new TreeMap<>();
        Map<Integer, Long> scrolls = new TreeMap<>();
        int traced = 0;
        for (int i = 0; i < scenesArr.length(); i++) {
            JSONObject row = scenesArr.optJSONObject(i);
            int expectedSn = orderedSceneNums.get(i);
            if (row == null || row.optInt("sceneNumber", -1) != expectedSn) {
                return null;
            }
            long startMs = row.optLong("startMs", -1L);
            long endMs = row.optLong("endMs", -1L);
            long durMs = row.optLong("sourceDurationMs", endMs - startMs);
            if (startMs < 0L || endMs <= startMs) {
                return null;
            }
            long speechStart = row.optLong("speechStartMs", startMs);
            long speechEnd = row.optLong("speechEndMs", endMs);
            long scrollStart = row.optLong("scrollStartMs", endMs);
            boolean cleanCut = row.optBoolean("cleanCut", scrollStart >= endMs);
            long headingAt = row.optLong("headingAtMs", startMs);
            boolean headingSuppressed = row.optBoolean("headingSuppressed", suppressed.contains(expectedSn));
            boolean sceneTraceRecovered = row.optBoolean("traceRecovered", true);
            String sceneEvSrc = row.optString("sceneEvidenceSource", SOURCE_PERSISTED_AUTHORITATIVE);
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
                headingAt, headingSuppressed, page, srcLabels, srcReveals,
                sceneTraceRecovered, sceneEvSrc
            );
            map.put(expectedSn, ss);
            pages.put(expectedSn, page);
            scrolls.put(expectedSn, scrollStart);
            speechWindows.put(expectedSn, new long[]{speechStart, Math.max(speechStart, speechEnd)});
            if (headingSuppressed) suppressed.add(expectedSn);
            if (sceneTraceRecovered) traced++;
        }
        if (map.isEmpty()) return null;
        String src = auth.optString("source", SOURCE_PERSISTED_AUTHORITATIVE);
        if (!SOURCE_MIGRATED_LEGACY_TRACES.equals(src)) {
            src = SOURCE_PERSISTED_AUTHORITATIVE;
        }
        return new LoadedTimeline(
            src,
            auth.optString("schemaVersion", SCHEMA_VERSION),
            auth.optString("renderMode", finalVid.optString("renderMode", "")),
            auth.optString("alignmentFingerprint", "none"),
            auth.optString("wordSyncAlignmentMode", finalVid.optString("wordSyncAlignmentMode", "")),
            auth.optLong("durationMs", finalVid.optLong("durationMs", 0L)),
            map, pages, scrolls, suppressed, speechWindows,
            traced, auth.optJSONObject("migrationProvenance")
        );
    }

    private static Map<Integer, JSONObject> indexQualityReportScenes(JSONObject finalVid) {
        Map<Integer, JSONObject> out = new HashMap<>();
        JSONObject qr = finalVid != null ? finalVid.optJSONObject("sample3dQualityReport") : null;
        JSONArray scenes = qr != null ? qr.optJSONArray("scenes") : null;
        if (scenes == null) return out;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject row = scenes.optJSONObject(i);
            if (row == null) continue;
            int sn = row.optInt("sceneNumber", -1);
            if (sn > 0) out.put(sn, row);
        }
        return out;
    }

    private static final class SfxSceneEvidence {
        long headlineMs = -1L;
        long scrollOffMs = -1L;
        final List<Long> partPopMs = new ArrayList<>();
        final List<Long> colorLabelMs = new ArrayList<>();
    }

    private static Map<Integer, SfxSceneEvidence> indexSfxCues(JSONArray sfxCues) {
        Map<Integer, SfxSceneEvidence> out = new TreeMap<>();
        if (sfxCues == null) return out;
        for (int i = 0; i < sfxCues.length(); i++) {
            JSONObject cue = sfxCues.optJSONObject(i);
            if (cue == null) continue;
            String reason = cue.optString("reason", "");
            Matcher m = SFX_SCENE_PATTERN.matcher(reason);
            if (!m.matches()) continue;
            int sn;
            try { sn = Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) { continue; }
            String kind = m.group(2);
            long ts = cue.optLong("timestampMs", -1L);
            if (ts < 0L) continue;
            SfxSceneEvidence ev = out.computeIfAbsent(sn, k -> new SfxSceneEvidence());
            if ("headline".equals(kind)) {
                if (ev.headlineMs < 0L || ts < ev.headlineMs) ev.headlineMs = ts;
            } else if ("scroll_off".equals(kind)) {
                ev.scrollOffMs = ts;
            } else if ("source_part_pop".equals(kind)) {
                ev.partPopMs.add(ts);
            } else if ("color_label".equals(kind)) {
                ev.colorLabelMs.add(ts);
            }
        }
        for (SfxSceneEvidence ev : out.values()) {
            Collections.sort(ev.partPopMs);
            Collections.sort(ev.colorLabelMs);
        }
        return out;
    }

    private static long firstInRange(long min, long max, long primary, long fallback) {
        if (inRange(primary, min, max)) return primary;
        if (inRange(fallback, min, max)) return fallback;
        return -1L;
    }

    private static boolean inRange(long value, long min, long max) {
        return value >= min && value <= max;
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.isEmpty()) return a;
        return b != null ? b : "";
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
