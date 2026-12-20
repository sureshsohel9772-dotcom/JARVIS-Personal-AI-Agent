package com.jarvis.ai;

import com.jarvis.ai.Sample4StyleProfile.SfxType;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure-Java procedural sound-effect generator and non-destructive 15% SFX mixer matching the
 * approved Sample 4 specification:
 * - Exact SFX types: SOFT_POP, CLICK, WHOOSH, SWIPE
 * - Exact 15% SFX mix level (Sample4StyleProfile.SFX_VOLUME_RATIO = 0.15f)
 * - Zero background music
 * - Original Hindi voice-over preserved clear, unaltered, same duration/speed/pitch
 * - Anti-overlap minimum spacing prevents excessive or repetitive effects
 */
public final class SoundEffectSynthesizer {

    public static final long MIN_SFX_SPACING_MS = 260L;

    public static final class SfxCue {
        public final SfxType type;
        public final long timestampMs;
        public final float volumeRatio;
        public final String reason;

        public SfxCue(SfxType type, long timestampMs, float volumeRatio, String reason) {
            this.type = type != null ? type : SfxType.SOFT_POP;
            this.timestampMs = Math.max(0L, timestampMs);
            this.volumeRatio = Math.max(0f, Math.min(1f, volumeRatio));
            this.reason = reason != null ? reason : "";
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("type", type.name());
                obj.put("timestampMs", timestampMs);
                obj.put("volumeRatio", (double) volumeRatio);
                obj.put("volumePercent", Math.round(volumeRatio * 100f));
                obj.put("reason", reason);
            } catch (JSONException ignored) {
            }
            return obj;
        }
    }

    private SoundEffectSynthesizer() {
    }

    /**
     * Generates a disciplined, non-overlapping Sample 4 SFX cue list locked to actual voice-over
     * reveal timestamps and smooth whole-page scene transitions at exactly 15% volume.
     */
    public static List<SfxCue> buildCuesForScenes(List<VoiceOverTimestampAnalyzer.SceneTiming> scenes) {
        if (scenes == null || scenes.isEmpty()) {
            return Collections.emptyList();
        }
        List<SfxCue> raw = new ArrayList<>();
        for (int i = 0; i < scenes.size(); i++) {
            VoiceOverTimestampAnalyzer.SceneTiming st = scenes.get(i);
            List<Long> reveals = st.revealCueOffsetsMs;
            for (int r = 0; r < reveals.size(); r++) {
                long ts = st.startMs + reveals.get(r);
                SfxType type;
                String reason;
                if (r == 0) {
                    type = SfxType.SOFT_POP;
                    reason = "scene_" + st.sceneNumber + "_headline_reveal";
                } else if (r % 3 == 1) {
                    type = SfxType.CLICK;
                    reason = "scene_" + st.sceneNumber + "_label_reveal_" + r;
                } else if (r % 3 == 2) {
                    type = SfxType.WHOOSH;
                    reason = "scene_" + st.sceneNumber + "_arrow_highlight_" + r;
                } else {
                    type = SfxType.SOFT_POP;
                    reason = "scene_" + st.sceneNumber + "_element_popup_" + r;
                }
                raw.add(new SfxCue(type, ts, Sample4StyleProfile.SFX_VOLUME_RATIO, reason));
            }
            if (i < scenes.size() - 1) {
                long transTs = Math.max(st.startMs, st.endMs - Sample4StyleProfile.DEFAULT_TRANSITION_MS);
                raw.add(new SfxCue(
                    SfxType.SWIPE,
                    transTs,
                    Sample4StyleProfile.SFX_VOLUME_RATIO,
                    "scene_" + st.sceneNumber + "_to_" + (st.sceneNumber + 1) + "_scroll_transition"
                ));
            }
        }
        // Sort and enforce anti-overlap minimum spacing (transitions always take precedence).
        raw.sort((a, b) -> Long.compare(a.timestampMs, b.timestampMs));
        List<SfxCue> filtered = new ArrayList<>(raw.size());
        for (SfxCue cue : raw) {
            if (filtered.isEmpty()) {
                filtered.add(cue);
                continue;
            }
            SfxCue prev = filtered.get(filtered.size() - 1);
            if (cue.timestampMs - prev.timestampMs >= MIN_SFX_SPACING_MS) {
                filtered.add(cue);
            } else if (cue.type == SfxType.SWIPE && prev.type != SfxType.SWIPE) {
                filtered.set(filtered.size() - 1, cue);
            }
        }
        return filtered;
    }

    /**
     * Synthesizes a clean mono normalized [-1..1] waveform for one Sample 4 sound effect.
     */
    public static float[] synthesize(SfxType type, int sampleRate) {
        int sr = sampleRate > 0 ? sampleRate : Sample4StyleProfile.PREFERRED_SAMPLE_RATE;
        switch (type) {
            case CLICK:
                return synthesizeClick(sr);
            case WHOOSH:
                return synthesizeWhoosh(sr);
            case SWIPE:
                return synthesizeSwipe(sr);
            case SOFT_POP:
            default:
                return synthesizeSoftPop(sr);
        }
    }

    /**
     * Non-destructively overlays SFX cues onto the untouched original Hindi voice-over PCM samples
     * at the exact cue volume (15% by default) with soft limiting to prevent clipping.
     * Output length strictly equals voiceOverSamples.length (never alters duration or speed!).
     */
    public static short[] mixSfxOntoVoiceOver(
        short[] voiceOverSamples,
        int sampleRate,
        List<SfxCue> cues
    ) {
        if (voiceOverSamples == null) {
            return new short[0];
        }
        short[] out = new short[voiceOverSamples.length];
        System.arraycopy(voiceOverSamples, 0, out, 0, voiceOverSamples.length);
        if (cues == null || cues.isEmpty() || voiceOverSamples.length == 0) {
            return out;
        }
        int sr = sampleRate > 0 ? sampleRate : Sample4StyleProfile.PREFERRED_SAMPLE_RATE;
        float[] mixed = new float[voiceOverSamples.length];
        for (int i = 0; i < voiceOverSamples.length; i++) {
            mixed[i] = (voiceOverSamples[i] / 32768f) * Sample4StyleProfile.VOICE_OVER_VOLUME_RATIO;
        }
        // Cache synthesized waveforms per type for crisp performance.
        float[] popWave = synthesizeSoftPop(sr);
        float[] clickWave = synthesizeClick(sr);
        float[] whooshWave = synthesizeWhoosh(sr);
        float[] swipeWave = synthesizeSwipe(sr);

        for (SfxCue cue : cues) {
            if (cue == null) continue;
            float[] wave;
            switch (cue.type) {
                case CLICK: wave = clickWave; break;
                case WHOOSH: wave = whooshWave; break;
                case SWIPE: wave = swipeWave; break;
                case SOFT_POP:
                default: wave = popWave; break;
            }
            int offset = (int) Math.min(mixed.length, Math.max(0L, (cue.timestampMs * sr) / 1000L));
            float gain = cue.volumeRatio;
            int end = Math.min(mixed.length, offset + wave.length);
            for (int i = offset; i < end; i++) {
                mixed[i] += wave[i - offset] * gain;
            }
        }
        for (int i = 0; i < mixed.length; i++) {
            float s = mixed[i];
            // Soft limiter preserves clean voice-over dynamics without harsh digital clipping.
            if (s > 0.98f) s = 0.98f + (float) Math.tanh((s - 0.98f) * 2f) * 0.02f;
            else if (s < -0.98f) s = -0.98f + (float) Math.tanh((s + 0.98f) * 2f) * 0.02f;
            int v = Math.round(Math.max(-1f, Math.min(1f, s)) * 32767f);
            out[i] = (short) v;
        }
        return out;
    }

    /** Writes mono 16-bit PCM samples as a valid standard WAV file. */
    public static void writePcm16Wav(File outFile, short[] monoSamples, int sampleRate) throws IOException {
        byte[] bytes = encodePcm16WavBytes(monoSamples, sampleRate);
        if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(bytes);
        }
    }

    public static byte[] encodePcm16WavBytes(short[] monoSamples, int sampleRate) throws IOException {
        int sr = sampleRate > 0 ? sampleRate : Sample4StyleProfile.PREFERRED_SAMPLE_RATE;
        int dataLen = (monoSamples != null ? monoSamples.length : 0) * 2;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(44 + dataLen);
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeBytes("RIFF");
        writeIntLE(dos, 36 + dataLen);
        dos.writeBytes("WAVE");
        dos.writeBytes("fmt ");
        writeIntLE(dos, 16); // PCM chunk size
        writeShortLE(dos, (short) 1); // PCM format
        writeShortLE(dos, (short) 1); // mono
        writeIntLE(dos, sr);
        writeIntLE(dos, sr * 2); // byte rate
        writeShortLE(dos, (short) 2); // block align
        writeShortLE(dos, (short) 16); // bits per sample
        dos.writeBytes("data");
        writeIntLE(dos, dataLen);
        if (monoSamples != null) {
            for (short s : monoSamples) {
                writeShortLE(dos, s);
            }
        }
        dos.flush();
        return baos.toByteArray();
    }

    private static float[] synthesizeSoftPop(int sr) {
        int len = Math.max(1, (sr * 95) / 1000);
        float[] out = new float[len];
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            double t = i / (double) len;
            double freq = 520.0 - 290.0 * Math.pow(t, 0.7);
            phase += (2.0 * Math.PI * freq) / sr;
            double env = Math.sin(Math.min(1.0, t / 0.14) * Math.PI * 0.5) * Math.exp(-t * 5.2);
            out[i] = (float) (Math.sin(phase) * env * 0.85);
        }
        return out;
    }

    private static float[] synthesizeClick(int sr) {
        int len = Math.max(1, (sr * 42) / 1000);
        float[] out = new float[len];
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            double t = i / (double) len;
            double freq = 1480.0 - 620.0 * t;
            phase += (2.0 * Math.PI * freq) / sr;
            double env = Math.min(1.0, t / 0.08) * Math.exp(-t * 9.5);
            out[i] = (float) (Math.sin(phase) * env * 0.72);
        }
        return out;
    }

    private static float[] synthesizeWhoosh(int sr) {
        int len = Math.max(1, (sr * 240) / 1000);
        float[] out = new float[len];
        Random rng = new Random(4041L);
        double lp = 0.0;
        double hpPrev = 0.0;
        for (int i = 0; i < len; i++) {
            double t = i / (double) len;
            double noise = rng.nextDouble() * 2.0 - 1.0;
            // Smooth bandpass sweep moving gently upward.
            double alpha = 0.04 + 0.18 * Math.sin(t * Math.PI);
            lp += alpha * (noise - lp);
            double bp = lp - hpPrev;
            hpPrev += 0.015 * (lp - hpPrev);
            double env = Math.pow(Math.sin(t * Math.PI), 1.4);
            out[i] = (float) Math.max(-1.0, Math.min(1.0, bp * env * 1.9));
        }
        return out;
    }

    private static float[] synthesizeSwipe(int sr) {
        int len = Math.max(1, (sr * 340) / 1000);
        float[] out = new float[len];
        Random rng = new Random(4042L);
        double lp = 0.0;
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            double t = i / (double) len;
            double noise = rng.nextDouble() * 2.0 - 1.0;
            double alpha = 0.025 + 0.22 * (1.0 - Math.abs(2.0 * t - 1.0));
            lp += alpha * (noise - lp);
            double freq = 260.0 + 180.0 * Math.sin(t * Math.PI);
            phase += (2.0 * Math.PI * freq) / sr;
            double env = Math.pow(Math.sin(t * Math.PI), 1.25);
            out[i] = (float) Math.max(-1.0, Math.min(1.0, (lp * 1.45 + Math.sin(phase) * 0.18) * env));
        }
        return out;
    }

    private static void writeIntLE(DataOutputStream dos, int v) throws IOException {
        dos.writeByte(v & 0xFF);
        dos.writeByte((v >>> 8) & 0xFF);
        dos.writeByte((v >>> 16) & 0xFF);
        dos.writeByte((v >>> 24) & 0xFF);
    }

    private static void writeShortLE(DataOutputStream dos, short v) throws IOException {
        dos.writeByte(v & 0xFF);
        dos.writeByte((v >>> 8) & 0xFF);
    }
}
