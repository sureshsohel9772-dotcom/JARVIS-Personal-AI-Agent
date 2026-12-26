package com.jarvis.ai;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JARVIS V1028 Persistent Per-Scene & Per-Sample Verification Checkpoint Store.
 *
 * Designed for 10, 15, and 20-minute videos on memory- and thermally-constrained Android devices:
 * - Bound strictly to MP4 SHA-256, MP4 byte length, authoritative timeline hash, verifier version,
 *   calibration identity, and expected scene count. Any mismatch cleanly invalidates reuse.
 * - Stores exact per-sample decoded evidence (PTS, calibration, metrics, decoder name, attempt #).
 * - Reuses a previously verified scene ONLY when 100% of its strict exact-PTS & calibrated
 *   samples remain valid and its scene boundary/part mapping matches the current timeline.
 * - Prioritizes evidence-gap and missing scenes (e.g., Parts 4 & 5) in bounded adaptive batches
 *   of 5–10 scenes so Resume never wastes cycles re-scanning already strictly verified scenes.
 * - Atomic temp-file write + rename ensures crash/interruption safety without losing progress.
 */
final class Sample4VerificationCheckpointStore {

    static final String SCHEMA_VERSION = "V1028_VERIFICATION_CHECKPOINT_V1";
    static final int DEFAULT_BATCH_SIZE = 8;
    static final int MIN_BATCH_SIZE = 5;
    static final int MAX_BATCH_SIZE = 10;

    static final class Binding {
        final String mp4Sha256;
        final long mp4SizeBytes;
        final String timelineHash;
        final String verifierVersion;
        final String calibrationIdentity;
        final int expectedSceneCount;

        Binding(String mp4Sha256, long mp4SizeBytes, String timelineHash,
                String verifierVersion, String calibrationIdentity, int expectedSceneCount) {
            this.mp4Sha256 = normalizeHex(mp4Sha256);
            this.mp4SizeBytes = mp4SizeBytes;
            this.timelineHash = timelineHash == null ? "" : timelineHash;
            this.verifierVersion = verifierVersion == null ? "" : verifierVersion;
            this.calibrationIdentity = calibrationIdentity == null ? "" : calibrationIdentity;
            this.expectedSceneCount = expectedSceneCount;
        }

        boolean matches(Binding other) {
            if (other == null) return false;
            return !mp4Sha256.isEmpty()
                && mp4Sha256.equals(other.mp4Sha256)
                && mp4SizeBytes > 0L
                && mp4SizeBytes == other.mp4SizeBytes
                && !timelineHash.isEmpty()
                && timelineHash.equals(other.timelineHash)
                && !verifierVersion.isEmpty()
                && verifierVersion.equals(other.verifierVersion)
                && !calibrationIdentity.isEmpty()
                && calibrationIdentity.equals(other.calibrationIdentity)
                && expectedSceneCount > 0
                && expectedSceneCount == other.expectedSceneCount;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                .put("mp4Sha256", mp4Sha256)
                .put("mp4SizeBytes", mp4SizeBytes)
                .put("timelineHash", timelineHash)
                .put("verifierVersion", verifierVersion)
                .put("calibrationIdentity", calibrationIdentity)
                .put("expectedSceneCount", expectedSceneCount);
        }

        static Binding fromJson(JSONObject j) {
            if (j == null) return null;
            return new Binding(
                j.optString("mp4Sha256", ""),
                j.optLong("mp4SizeBytes", -1L),
                j.optString("timelineHash", ""),
                j.optString("verifierVersion", ""),
                j.optString("calibrationIdentity", ""),
                j.optInt("expectedSceneCount", 0)
            );
        }
    }

    static final class BatchPlan {
        final List<Integer> reusableSceneNumbers;
        final List<Integer> priorityGapSceneNumbers;
        final List<Integer> pendingSceneNumbers;
        final List<List<Integer>> batches;

        BatchPlan(List<Integer> reusableSceneNumbers,
                  List<Integer> priorityGapSceneNumbers,
                  List<Integer> pendingSceneNumbers,
                  List<List<Integer>> batches) {
            this.reusableSceneNumbers = Collections.unmodifiableList(reusableSceneNumbers);
            this.priorityGapSceneNumbers = Collections.unmodifiableList(priorityGapSceneNumbers);
            this.pendingSceneNumbers = Collections.unmodifiableList(pendingSceneNumbers);
            this.batches = Collections.unmodifiableList(batches);
        }

        int totalToVerify() {
            return priorityGapSceneNumbers.size() + pendingSceneNumbers.size();
        }
    }

    private final File file;
    private final Binding binding;
    private final Map<Integer, Sample4EncodedVisualVerifier.SceneVerificationResult> scenes = new TreeMap<>();
    private final Map<Integer, Long> verifiedAtMs = new TreeMap<>();
    private boolean openingFrameChecked = false;
    private String openingFrameNote = "";
    private int batchesCompleted = 0;
    private int totalDecoderSessions = 0;
    private int totalRetries = 0;
    private int totalFallbackSamples = 0;
    private int reusedScenesLoaded = 0;
    private int newlyVerifiedScenes = 0;
    private String lastBatchError = "";
    private boolean invalidatedOnLoad = false;
    private String invalidationReason = "";

    private Sample4VerificationCheckpointStore(File file, Binding binding) {
        this.file = file;
        this.binding = binding;
    }

    static File checkpointFileFor(File dir, String mp4Sha256) {
        if (dir == null) return null;
        String hex = normalizeHex(mp4Sha256);
        String prefix = hex.length() >= 12 ? hex.substring(0, 12) : "unknown";
        return new File(dir, "verify_checkpoint_" + prefix + "_v1028.json");
    }

    static String buildCalibrationIdentity(Sample4YuvColorConverter.ColorMetadata meta, String calStatus) {
        String status = calStatus == null ? "" : calStatus;
        if (meta == null) return status + "|unknown";
        return status
            + "|r=" + meta.range + ":" + meta.rangeBasis
            + "|s=" + meta.standard + ":" + meta.standardBasis
            + "|t=" + meta.transfer
            + "|d=" + (meta.decoderName == null ? "" : meta.decoderName);
    }

    static String buildTimelineHash(LocalFinalEditPlan plan,
                                    Sample4AuthoritativeTimeline.LoadedTimeline authTimeline,
                                    Map<Integer, Long> resolvedScrollStarts) {
        StringBuilder sb = new StringBuilder();
        sb.append(authTimeline != null ? authTimeline.source : "MISSING").append('|');
        sb.append(Sample4EncodedVisualVerifier.VERIFIER_VERSION).append('|');
        if (plan != null) {
            sb.append(plan.duration).append('|').append(plan.scenes.size()).append('|');
            for (LocalFinalEditPlan.Scene sc : plan.scenes) {
                Long scroll = resolvedScrollStarts != null ? resolvedScrollStarts.get(sc.number) : null;
                sb.append(sc.number).append(':').append(sc.start).append('-').append(sc.end)
                    .append('@').append(scroll != null ? scroll : -1L).append(';');
            }
        }
        return sha256Hex(sb.toString());
    }

    static Sample4VerificationCheckpointStore loadOrCreate(File file, Binding expectedBinding) {
        Sample4VerificationCheckpointStore store = new Sample4VerificationCheckpointStore(file, expectedBinding);
        if (file == null || !file.isFile() || file.length() == 0L) {
            return store;
        }
        try {
            byte[] raw = readAllBytes(file);
            JSONObject root = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            if (!SCHEMA_VERSION.equals(root.optString("schemaVersion", ""))) {
                store.invalidatedOnLoad = true;
                store.invalidationReason = "SCHEMA_VERSION_MISMATCH";
                return store;
            }
            Binding saved = Binding.fromJson(root.optJSONObject("binding"));
            if (!expectedBinding.matches(saved)) {
                store.invalidatedOnLoad = true;
                store.invalidationReason = "BINDING_MISMATCH";
                return store;
            }
            store.openingFrameChecked = root.optBoolean("openingFrameChecked", false);
            store.openingFrameNote = root.optString("openingFrameNote", "");
            store.batchesCompleted = Math.max(0, root.optInt("batchesCompleted", 0));
            store.totalDecoderSessions = Math.max(0, root.optInt("totalDecoderSessions", 0));
            store.totalRetries = Math.max(0, root.optInt("totalRetries", 0));
            store.totalFallbackSamples = Math.max(0, root.optInt("totalFallbackSamples", 0));
            store.lastBatchError = root.optString("lastBatchError", "");

            JSONObject sceneObj = root.optJSONObject("scenes");
            if (sceneObj != null) {
                JSONArray names = sceneObj.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String key = names.optString(i, "");
                        JSONObject sj = sceneObj.optJSONObject(key);
                        Sample4EncodedVisualVerifier.SceneVerificationResult sr = sceneFromJson(sj);
                        if (sr != null) {
                            store.scenes.put(sr.sceneNumber, sr);
                            long ts = sj.optLong("verifiedAtMs", 0L);
                            if (ts > 0L) store.verifiedAtMs.put(sr.sceneNumber, ts);
                            if (sr.pixelVerified && sr.passed() && sr.hasCompleteStrictSamples()) {
                                store.reusedScenesLoaded++;
                            }
                        }
                    }
                }
            }
        } catch (Throwable corrupt) {
            store.scenes.clear();
            store.verifiedAtMs.clear();
            store.reusedScenesLoaded = 0;
            store.invalidatedOnLoad = true;
            store.invalidationReason = "CORRUPT_CHECKPOINT:" + corrupt.getClass().getSimpleName();
        }
        return store;
    }

    /** Returns true ONLY if the persisted scene strictly matches current bounds and has 100% exact-PTS calibrated evidence. */
    boolean canReuseScene(int sceneNumber, int partNumber, long firstSettledMs, long scrollStartMs) {
        Sample4EncodedVisualVerifier.SceneVerificationResult sr = scenes.get(sceneNumber);
        if (sr == null) return false;
        if (sr.partNumber != partNumber) return false;
        if (sr.firstSettledMs != firstSettledMs || sr.scrollStartMs != scrollStartMs) return false;
        return sr.pixelVerified && sr.passed() && sr.hasCompleteStrictSamples();
    }

    Sample4EncodedVisualVerifier.SceneVerificationResult getScene(int sceneNumber) {
        return scenes.get(sceneNumber);
    }

    /** Records a scene result; marks strict newly-verified count when upgrading a non-strict/missing entry. */
    void putScene(Sample4EncodedVisualVerifier.SceneVerificationResult sr) {
        if (sr == null) return;
        Sample4EncodedVisualVerifier.SceneVerificationResult prior = scenes.get(sr.sceneNumber);
        boolean wasStrict = prior != null && prior.pixelVerified && prior.passed() && prior.hasCompleteStrictSamples();
        boolean nowStrict = sr.pixelVerified && sr.passed() && sr.hasCompleteStrictSamples();
        scenes.put(sr.sceneNumber, sr);
        verifiedAtMs.put(sr.sceneNumber, System.currentTimeMillis());
        if (!wasStrict && nowStrict) {
            newlyVerifiedScenes++;
        }
    }

    /** Records batch metrics without losing prior scenes. */
    void recordBatchMetrics(int decoderSessionsDelta, int retriesDelta, int fallbackSamplesDelta, String batchError) {
        batchesCompleted++;
        totalDecoderSessions += Math.max(0, decoderSessionsDelta);
        totalRetries += Math.max(0, retriesDelta);
        totalFallbackSamples += Math.max(0, fallbackSamplesDelta);
        if (batchError != null && !batchError.isEmpty()) {
            lastBatchError = batchError;
        }
    }

    void setOpeningFrameResult(boolean checked, String note) {
        this.openingFrameChecked = checked;
        this.openingFrameNote = note == null ? "" : note;
    }

    boolean isOpeningFrameChecked() {
        return openingFrameChecked;
    }

    String getOpeningFrameNote() {
        return openingFrameNote;
    }

    boolean wasInvalidatedOnLoad() {
        return invalidatedOnLoad;
    }

    String getInvalidationReason() {
        return invalidationReason;
    }

    int countStrictVerifiedScenes() {
        int c = 0;
        for (Sample4EncodedVisualVerifier.SceneVerificationResult sr : scenes.values()) {
            if (sr != null && sr.pixelVerified && sr.passed() && sr.hasCompleteStrictSamples()) {
                c++;
            }
        }
        return c;
    }

    int countEvidenceGapScenes() {
        int c = 0;
        for (Sample4EncodedVisualVerifier.SceneVerificationResult sr : scenes.values()) {
            if (sr != null && sr.passed() && (!sr.pixelVerified || !sr.hasCompleteStrictSamples())) {
                c++;
            }
        }
        return c;
    }

    /**
     * Plans bounded verification batches:
     * - Strictly verified reusable scenes are skipped (never re-scanned!).
     * - Existing evidence-gap / previously failed scenes are prioritized FIRST.
     * - Never-scanned scenes follow in scene order.
     */
    BatchPlan planVerificationBatches(List<Integer> orderedSceneNumbers,
                                      Map<Integer, Integer> sceneToPart,
                                      Map<Integer, Long> sceneToFirstSettled,
                                      Map<Integer, Long> sceneToScroll,
                                      int batchSize) {
        int clamped = clampBatchSize(batchSize);
        List<Integer> reusable = new ArrayList<>();
        List<Integer> gaps = new ArrayList<>();
        List<Integer> pending = new ArrayList<>();
        if (orderedSceneNumbers != null) {
            for (int sn : orderedSceneNumbers) {
                int part = sceneToPart != null && sceneToPart.containsKey(sn) ? sceneToPart.get(sn) : 1;
                long first = sceneToFirstSettled != null && sceneToFirstSettled.containsKey(sn) ? sceneToFirstSettled.get(sn) : -1L;
                long scroll = sceneToScroll != null && sceneToScroll.containsKey(sn) ? sceneToScroll.get(sn) : -1L;
                if (canReuseScene(sn, part, first, scroll)) {
                    reusable.add(sn);
                } else if (scenes.containsKey(sn)) {
                    gaps.add(sn);
                } else {
                    pending.add(sn);
                }
            }
        }
        List<Integer> todo = new ArrayList<>(gaps.size() + pending.size());
        todo.addAll(gaps);
        todo.addAll(pending);
        return new BatchPlan(reusable, gaps, pending, chunk(todo, clamped));
    }

    static List<List<Integer>> chunk(List<Integer> items, int batchSize) {
        int clamped = clampBatchSize(batchSize);
        List<List<Integer>> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i += clamped) {
            out.add(Collections.unmodifiableList(new ArrayList<>(items.subList(i, Math.min(items.size(), i + clamped)))));
        }
        return out;
    }

    static int clampBatchSize(int batchSize) {
        return Math.max(MIN_BATCH_SIZE, Math.min(MAX_BATCH_SIZE, batchSize));
    }

    /** Atomically persists the checkpoint to disk (temp file + rename). */
    void save() throws IOException {
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create verifier checkpoint directory: " + parent.getAbsolutePath());
        }
        JSONObject root = new JSONObject();
        try {
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("binding", binding.toJson());
            root.put("updatedAtMs", System.currentTimeMillis());
            root.put("openingFrameChecked", openingFrameChecked);
            root.put("openingFrameNote", openingFrameNote);
            root.put("batchesCompleted", batchesCompleted);
            root.put("totalDecoderSessions", totalDecoderSessions);
            root.put("totalRetries", totalRetries);
            root.put("totalFallbackSamples", totalFallbackSamples);
            root.put("lastBatchError", lastBatchError);
            JSONObject sceneObj = new JSONObject();
            for (Map.Entry<Integer, Sample4EncodedVisualVerifier.SceneVerificationResult> e : scenes.entrySet()) {
                long ts = verifiedAtMs.containsKey(e.getKey()) ? verifiedAtMs.get(e.getKey()) : 0L;
                sceneObj.put(String.valueOf(e.getKey()), sceneToJson(e.getValue(), ts));
            }
            root.put("scenes", sceneObj);
        } catch (JSONException je) {
            throw new IOException("Failed serializing verification checkpoint: " + je.getMessage(), je);
        }
        File tmp = new File(parent, file.getName() + ".tmp");
        byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.flush();
            try { out.getFD().sync(); } catch (Throwable ignored) {}
        }
        if (file.exists() && !file.delete()) {
            // Fall through to renameTo which works atomically on POSIX/Android.
        }
        if (!tmp.renameTo(file)) {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
                out.flush();
            } finally {
                tmp.delete();
            }
        }
    }

    /** Clears a stale checkpoint file (called only when caller explicitly requests clean reset). */
    void clearFile() {
        scenes.clear();
        verifiedAtMs.clear();
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    JSONObject toSummaryJson() {
        JSONObject j = new JSONObject();
        try {
            j.put("schemaVersion", SCHEMA_VERSION);
            j.put("bindingMp4ShaPrefix", binding.mp4Sha256.length() >= 12 ? binding.mp4Sha256.substring(0, 12) : binding.mp4Sha256);
            j.put("strictVerifiedScenes", countStrictVerifiedScenes());
            j.put("expectedScenes", binding.expectedSceneCount);
            j.put("reusedStrictScenes", reusedScenesLoaded);
            j.put("newlyVerifiedScenes", newlyVerifiedScenes);
            j.put("remainingGapScenes", Math.max(0, binding.expectedSceneCount - countStrictVerifiedScenes()));
            j.put("batchesCompleted", batchesCompleted);
            j.put("totalDecoderSessions", totalDecoderSessions);
            j.put("totalRetries", totalRetries);
            j.put("totalFallbackSamples", totalFallbackSamples);
            j.put("invalidatedOnLoad", invalidatedOnLoad);
            j.put("invalidationReason", invalidationReason);
            if (!lastBatchError.isEmpty()) j.put("lastBatchError", lastBatchError);
        } catch (JSONException ignored) {}
        return j;
    }

    static JSONObject sceneToJson(Sample4EncodedVisualVerifier.SceneVerificationResult sr, long verifiedAtMs)
        throws JSONException {
        JSONObject o = new JSONObject();
        o.put("sceneNumber", sr.sceneNumber);
        o.put("partNumber", sr.partNumber);
        o.put("firstSettledMs", sr.firstSettledMs);
        o.put("scrollStartMs", sr.scrollStartMs);
        o.put("status", sr.status);
        o.put("pixelVerified", sr.pixelVerified);
        o.put("diagnostic", sr.diagnostic);
        o.put("requestedSamples", sr.requestedSamples);
        o.put("decodedSamples", sr.decodedSamples);
        o.put("exactPtsConfirmedSamples", sr.exactPtsConfirmedSamples);
        o.put("acceptedPtsSamples", sr.acceptedPtsSamples);
        o.put("colorCalibratedSamples", sr.colorCalibratedSamples);
        o.put("visibleContentSamples", sr.visibleContentSamples);
        o.put("failedSamples", sr.failedSamples);
        o.put("failureClass", sr.failureClass);
        o.put("colorMetadataSummary", sr.colorMetadataSummary);
        o.put("plannedOnsetMs", sr.plannedOnsetMs);
        o.put("actualOnsetMs", sr.actualOnsetMs);
        o.put("onsetDelayMs", sr.onsetDelayMs);
        o.put("usedAuthoritativeTimeline", sr.usedAuthoritativeTimeline);
        o.put("onsetProbeCount", sr.onsetProbeCount);
        o.put("verifiedAtMs", verifiedAtMs);
        if (!sr.pixelVerified) {
            o.put("evidenceGapReason", sr.evidenceGapReason());
        }
        JSONArray sArr = new JSONArray();
        for (Sample4EncodedVisualVerifier.FrameSampleResult s : sr.samples) {
            JSONObject so = new JSONObject();
            so.put("requestedGlobalMs", s.requestedGlobalMs);
            so.put("actualGlobalPtsMs", s.actualGlobalPtsMs);
            so.put("ptsVerified", s.ptsVerified);
            so.put("ptsAcceptable", s.ptsAcceptable);
            so.put("decoded", s.decoded);
            so.put("colorCalibrated", s.colorCalibrated);
            so.put("colorMetadataSummary", s.colorMetadataSummary);
            so.put("failureClass", s.failureClass);
            so.put("independentRefWhiteBg", s.independentRefWhiteBg);
            so.put("decoderName", s.decoderName);
            so.put("attemptNumber", s.attemptNumber);
            so.put("errorDetail", s.errorDetail);
            if (s.metrics != null) {
                JSONObject mo = new JSONObject();
                mo.put("sampledPixels", s.metrics.sampledPixels);
                mo.put("foregroundPixels", s.metrics.foregroundPixels);
                mo.put("foregroundFraction", s.metrics.foregroundFraction);
                mo.put("navyOutlineFraction", s.metrics.navyOutlineFraction);
                mo.put("cyanFillFraction", s.metrics.cyanFillFraction);
                mo.put("whiteBgFraction", s.metrics.whiteBgFraction);
                mo.put("paleNeutralFraction", s.metrics.paleNeutralFraction);
                mo.put("darkNeutralFraction", s.metrics.darkNeutralFraction);
                so.put("metrics", mo);
            }
            sArr.put(so);
        }
        o.put("samples", sArr);
        return o;
    }

    static Sample4EncodedVisualVerifier.SceneVerificationResult sceneFromJson(JSONObject o) {
        if (o == null || o.optInt("sceneNumber", -1) <= 0) return null;
        JSONArray sArr = o.optJSONArray("samples");
        List<Sample4EncodedVisualVerifier.FrameSampleResult> samples = new ArrayList<>();
        if (sArr != null) {
            for (int i = 0; i < sArr.length(); i++) {
                JSONObject so = sArr.optJSONObject(i);
                if (so == null) return null;
                Sample4EncodedVisualVerifier.PixelMetrics metrics = null;
                JSONObject mo = so.optJSONObject("metrics");
                if (mo != null) {
                    metrics = new Sample4EncodedVisualVerifier.PixelMetrics(
                        mo.optInt("sampledPixels", 0),
                        mo.optInt("foregroundPixels", 0),
                        mo.optDouble("foregroundFraction", 0.0),
                        mo.optDouble("navyOutlineFraction", 0.0),
                        mo.optDouble("cyanFillFraction", 0.0),
                        mo.optDouble("whiteBgFraction", 0.0),
                        mo.optDouble("paleNeutralFraction", 0.0),
                        mo.optDouble("darkNeutralFraction", 0.0)
                    );
                }
                samples.add(new Sample4EncodedVisualVerifier.FrameSampleResult(
                    so.optLong("requestedGlobalMs", 0L),
                    so.optLong("actualGlobalPtsMs", 0L),
                    so.optBoolean("ptsVerified", false),
                    so.optBoolean("ptsAcceptable", false),
                    metrics,
                    so.optBoolean("decoded", false),
                    so.optBoolean("colorCalibrated", false),
                    so.optString("colorMetadataSummary", ""),
                    so.optString("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE),
                    so.optDouble("independentRefWhiteBg", -1.0),
                    so.optString("decoderName", ""),
                    so.optInt("attemptNumber", 1),
                    so.optString("errorDetail", "")
                ));
            }
        }
        return new Sample4EncodedVisualVerifier.SceneVerificationResult(
            o.optInt("sceneNumber", -1),
            o.optInt("partNumber", 1),
            o.optLong("firstSettledMs", -1L),
            o.optLong("scrollStartMs", -1L),
            o.optString("status", Sample4EncodedVisualVerifier.STATUS_FAIL_EMPTY),
            o.optBoolean("pixelVerified", false),
            samples,
            o.optString("diagnostic", ""),
            o.optInt("requestedSamples", samples.size()),
            o.optInt("decodedSamples", 0),
            o.optInt("exactPtsConfirmedSamples", 0),
            o.optInt("acceptedPtsSamples", 0),
            o.optInt("colorCalibratedSamples", 0),
            o.optInt("visibleContentSamples", 0),
            o.optInt("failedSamples", 0),
            o.optString("failureClass", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE),
            o.optString("colorMetadataSummary", ""),
            o.optLong("plannedOnsetMs", -1L),
            o.optLong("actualOnsetMs", -1L),
            o.optLong("onsetDelayMs", -1L),
            o.optBoolean("usedAuthoritativeTimeline", false),
            o.optInt("onsetProbeCount", 0)
        );
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((input == null ? "" : input).hashCode());
        }
    }

    private static String normalizeHex(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    private static byte[] readAllBytes(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            int len = (int) f.length();
            byte[] buf = new byte[Math.max(0, len)];
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r < 0) break;
                off += r;
            }
            if (off == buf.length) return buf;
            byte[] out = new byte[off];
            System.arraycopy(buf, 0, out, 0, off);
            return out;
        }
    }
}
