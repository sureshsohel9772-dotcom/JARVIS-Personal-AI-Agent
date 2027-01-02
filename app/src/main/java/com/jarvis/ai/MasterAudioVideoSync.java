package com.jarvis.ai;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Sample-accurate Master Timeline & Lossless AAC Trailing-Padding Synchronizer (Version 1016).
 *
 * Solves the exact V1015 physical-device 86ms A/V drift bug (18219ms audio vs 18133ms video):
 * 1. Computes one shared 30 FPS master timeline INCLUDING configurable final-scene readable hold
 *    (extending BOTH the video clock AND trailing digital silence — never truncating or stretching speech).
 * 2. Pre-mixes original narration (100%) + Sample 4 SFX (15%) + optional scene BGM into ONE
 *    master 16-bit PCM WAV sized to the exact master frame duration (bounded 64 KB streaming buffers).
 * 3. Inspects actual encoded AAC packet PTS, encoder delay, and encoder padding after Transformer completes.
 * 4. If encoded AAC container duration exceeds video by > 33ms ONLY due to trailing encoder-padding
 *    silence beyond the master timeline, performs a lossless packet-copy MediaMuxer pass dropping
 *    ONLY trailing padding packets strictly past `videoDurationUs` (zero re-encoding, zero speech cut).
 * 5. Always measures and reports REAL post-sync track durations (never fabricated).
 */
final class MasterAudioVideoSync {

    static final long DEFAULT_FINAL_HOLD_MS = 600L;
    static final long MIN_FINAL_HOLD_MS = 0L;
    static final long MAX_FINAL_HOLD_MS = 2000L;
    static final long ONE_FRAME_30FPS_MAX_DRIFT_MS = 34L;
    static final long TARGET_DRIFT_MS = 33L;

    /** Shared immutable master timeline used by narration, SFX, video clock, artwork & transitions. */
    static final class MasterTimeline {
        final long contentDurationMs;
        final long finalHoldMs;
        final long masterFrames30;
        final long masterDurationMs;
        final long masterDurationUs;

        MasterTimeline(long contentDurationMs, long finalHoldMs) {
            this.contentDurationMs = Math.max(1L, contentDurationMs);
            this.finalHoldMs = Math.max(MIN_FINAL_HOLD_MS, Math.min(MAX_FINAL_HOLD_MS, finalHoldMs));
            long rawTotalMs = this.contentDurationMs + this.finalHoldMs;
            // Ceil to 30 FPS frame grid so ZERO milliseconds of narration or final hold are ever cut.
            this.masterFrames30 = Math.max(1L, (rawTotalMs * 30L + 999L) / 1000L);
            this.masterDurationUs = LocalFinalEditPlan.frameGridDurationUs(this.masterFrames30);
            this.masterDurationMs = LocalFinalEditPlan.frameGridDurationMs(this.masterFrames30);
        }

        long exactSampleCount(int sampleRate) {
            return Math.max(1L, Math.round(masterDurationUs * (double) Math.max(1, sampleRate) / 1_000_000.0));
        }
    }

    /** Detailed honest encoded MP4 audio/video sync measurement. */
    static final class SyncReport {
        final long audioDurationMs;
        final long videoDurationMs;
        final long driftMs;
        final long rawPreTrimDriftMs;
        final int trimmedTrailingAacPackets;
        final int encoderDelaySamples;
        final int encoderPaddingSamples;
        final int audioPacketCount;
        final int videoFrameCount;
        final boolean remuxed;
        final boolean withinOneFrame;

        SyncReport(long audioDurationMs, long videoDurationMs, long rawPreTrimDriftMs,
                   int trimmedTrailingAacPackets, int encoderDelaySamples, int encoderPaddingSamples,
                   int audioPacketCount, int videoFrameCount, boolean remuxed) {
            this.audioDurationMs = audioDurationMs;
            this.videoDurationMs = videoDurationMs;
            this.driftMs = (audioDurationMs >= 0L && videoDurationMs >= 0L)
                ? Math.abs(videoDurationMs - audioDurationMs) : -1L;
            this.rawPreTrimDriftMs = rawPreTrimDriftMs;
            this.trimmedTrailingAacPackets = Math.max(0, trimmedTrailingAacPackets);
            this.encoderDelaySamples = Math.max(0, encoderDelaySamples);
            this.encoderPaddingSamples = Math.max(0, encoderPaddingSamples);
            this.audioPacketCount = Math.max(0, audioPacketCount);
            this.videoFrameCount = Math.max(0, videoFrameCount);
            this.remuxed = remuxed;
            this.withinOneFrame = this.driftMs >= 0L && this.driftMs <= ONE_FRAME_30FPS_MAX_DRIFT_MS;
        }
    }

    private MasterAudioVideoSync() {}

    /**
     * Pure-Java helper: computes how many trailing AAC packets exceed `videoDurationUs` and can
     * be safely dropped WITHOUT touching any packet overlapping `contentDurationUs`.
     */
    static int countDroppableTrailingAacPackets(
        List<Long> packetPtsUs,
        long contentDurationUs,
        long videoDurationUs
    ) {
        if (packetPtsUs == null || packetPtsUs.isEmpty()) return 0;
        long safeFloorUs = Math.max(contentDurationUs, videoDurationUs - 22_000L);
        int drop = 0;
        for (int i = packetPtsUs.size() - 1; i >= 0; i--) {
            long pts = packetPtsUs.get(i);
            // Only drop packets whose START timestamp is already strictly past the safe floor (pure trailing silence/padding).
            if (pts >= videoDurationUs && pts >= safeFloorUs) {
                drop++;
            } else {
                break;
            }
        }
        return drop;
    }

    /**
     * Streams narration (100%) + SFX (15% already baked into sfxWav or synthesized cues) into ONE
     * single 16-bit PCM WAV sized to `master.exactSampleCount(rate)`. Bounded memory (64 KB buffers).
     * Never modifies, cuts, or stretches original narration; pads strictly with trailing digital silence.
     */
    static void mixNarrationAndSfxToMasterWav(
        File narrationSource,
        File sfxWav,
        File outMasterWav,
        LocalFinalVideoService.AudioInfo narrationInfo,
        MasterTimeline master,
        LocalFinalVideoService.Cancellation cancel
    ) throws IOException, InterruptedException {
        mixNarrationAndSfxToMasterWav(narrationSource, sfxWav, outMasterWav, narrationInfo, master, cancel, null);
    }

    /** Optional independent background layer; null preserves the original no-BGM path. */
    static void mixNarrationAndSfxToMasterWav(
        File narrationSource, File sfxWav, File outMasterWav,
        LocalFinalVideoService.AudioInfo narrationInfo, MasterTimeline master,
        LocalFinalVideoService.Cancellation cancel, SceneBackgroundMusic.Mix music
    ) throws IOException, InterruptedException {
        int rate = Math.max(8000, narrationInfo.rate);
        int channels = Math.max(1, Math.min(2, narrationInfo.channels));
        long targetFrames = master.exactSampleCount(rate);
        long totalBytes = targetFrames * 2L * channels;
        if (totalBytes > Integer.MAX_VALUE - 44L) {
            throw new IOException("Master WAV exceeds RIFF 2GB limit");
        }

        // Decode narration to temporary raw 16-bit PCM at matching sample rate/channels if not already WAV.
        File rawVoPcm = new File(outMasterWav.getParentFile(), "master_vo_tmp.pcm");
        boolean voIsWav = narrationSource.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".wav");
        try {
            if (!voIsWav) {
                decodeAudioToPcm16(narrationSource, rawVoPcm, rate, channels, cancel);
            }
            try (FileInputStream voStream = new FileInputStream(voIsWav ? narrationSource : rawVoPcm);
                 FileInputStream sfxStream = (sfxWav != null && sfxWav.isFile()) ? new FileInputStream(sfxWav) : null;
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(outMasterWav), 65536)) {
                if (voIsWav) skipWavHeader(voStream);
                if (sfxStream != null) skipWavHeader(sfxStream);

                // Write master WAV header.
                out.write(new byte[]{'R', 'I', 'F', 'F'});
                le32(out, (int) (36L + totalBytes));
                out.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
                le32(out, 16);
                le16(out, 1);
                le16(out, channels);
                le32(out, rate);
                le32(out, rate * 2 * channels);
                le16(out, 2 * channels);
                le16(out, 16);
                out.write(new byte[]{'d', 'a', 't', 'a'});
                le32(out, (int) totalBytes);

                final int chunkFrames = 8192;
                final int chunkBytes = chunkFrames * 2 * channels;
                byte[] voBuf = new byte[chunkBytes];
                byte[] sfxBuf = new byte[chunkBytes];
                byte[] outBuf = new byte[chunkBytes];
                long remainingFrames = targetFrames;

                while (remainingFrames > 0L) {
                    LocalFinalVideoService.check(cancel);
                    int wantFrames = (int) Math.min(remainingFrames, chunkFrames);
                    int wantBytes = wantFrames * 2 * channels;
                    int voRead = readFullyOrEof(voStream, voBuf, wantBytes);
                    int sfxRead = sfxStream != null ? readFullyOrEof(sfxStream, sfxBuf, wantBytes) : 0;

                    long musicFrame = targetFrames - remainingFrames;
                    int musicSample = 0;
                    for (int off = 0; off < wantBytes; off += 2) {
                        if (music != null && off % (2 * channels) == 0) {
                            musicSample = music.sample(musicFrame++);
                        }
                        int voSample = (off + 1 < voRead)
                            ? (short) ((voBuf[off] & 0xFF) | (voBuf[off + 1] << 8))
                            : 0;
                        int sfxSample = (off + 1 < sfxRead)
                            ? (short) ((sfxBuf[off] & 0xFF) | (sfxBuf[off + 1] << 8))
                            : 0;
                        int mixed = voSample + sfxSample;
                        if (mixed > 32767) mixed = 32767;
                        else if (mixed < -32768) mixed = -32768;
                        if (music != null && musicSample != 0) mixed = music.addTo(mixed, musicSample);
                        outBuf[off] = (byte) (mixed & 0xFF);
                        outBuf[off + 1] = (byte) ((mixed >>> 8) & 0xFF);
                    }
                    out.write(outBuf, 0, wantBytes);
                    remainingFrames -= wantFrames;
                }
            }
        } finally {
            rawVoPcm.delete();
        }
    }

    /**
     * Inspects actual encoded MP4 track durations, AAC encoder delay/padding, and packet timestamps.
     * When AAC encoder flush/padding causes `audioMs - videoMs > 33ms` strictly past `contentDurationUs`,
     * performs a lossless MediaMuxer packet-copy pass dropping ONLY trailing silent padding packets.
     */
    static SyncReport inspectAndAlignMp4Sync(
        File mp4File,
        MasterTimeline master,
        File workDir
    ) {
        if (mp4File == null || !mp4File.isFile() || mp4File.length() == 0L) {
            return new SyncReport(-1L, -1L, -1L, 0, 0, 0, 0, 0, false);
        }
        Mp4Inspection before = inspectMp4(mp4File);
        long rawDrift = (before.audioMs >= 0L && before.videoMs >= 0L)
            ? Math.abs(before.videoMs - before.audioMs) : -1L;

        // Only perform lossless trailing-padding trim when audio strictly exceeds video by > 33ms
        // AND the excess packets begin safely past the actual narration end (`contentDurationUs`).
        if (before.audioTrackIndex >= 0 && before.videoTrackIndex >= 0
            && before.audioMs - before.videoMs > ONE_FRAME_30FPS_MAX_DRIFT_MS) {
            long contentUs = master != null ? master.contentDurationMs * 1000L : before.videoUs;
            int droppable = countDroppableTrailingAacPackets(before.audioPacketPtsUs, contentUs, before.videoUs);
            if (droppable > 0) {
                File trimmed = new File(workDir != null ? workDir : mp4File.getParentFile(),
                    "sync_trimmed_" + System.nanoTime() + ".mp4");
                try {
                    int keptAudioPackets = before.audioPacketPtsUs.size() - droppable;
                    boolean ok = remuxKeepingAudioPacketCount(mp4File, trimmed, keptAudioPackets, before.videoUs);
                    if (ok && trimmed.isFile() && trimmed.length() > 0L) {
                        Mp4Inspection after = inspectMp4(trimmed);
                        long afterDrift = (after.audioMs >= 0L && after.videoMs >= 0L)
                            ? Math.abs(after.videoMs - after.audioMs) : Long.MAX_VALUE;
                        if (after.videoMs >= 0L && after.audioMs >= 0L && afterDrift < rawDrift) {
                            File backup = new File(mp4File.getAbsolutePath() + ".bak");
                            if (backup.exists()) backup.delete();
                            if (mp4File.renameTo(backup)) {
                                if (trimmed.renameTo(mp4File)) {
                                    backup.delete();
                                    return new SyncReport(after.audioMs, after.videoMs, rawDrift,
                                        droppable, before.encoderDelay, before.encoderPadding,
                                        after.audioPacketPtsUs.size(), after.videoFrameCount, true);
                                }
                                backup.renameTo(mp4File);
                            }
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (trimmed.exists()) trimmed.delete();
                }
            }
        }
        return new SyncReport(before.audioMs, before.videoMs, rawDrift, 0,
            before.encoderDelay, before.encoderPadding, before.audioPacketPtsUs.size(),
            before.videoFrameCount, false);
    }

    private static final class Mp4Inspection {
        int audioTrackIndex = -1, videoTrackIndex = -1;
        long audioMs = -1L, videoMs = -1L, videoUs = -1L;
        int encoderDelay = 0, encoderPadding = 0, videoFrameCount = 0;
        final List<Long> audioPacketPtsUs = new ArrayList<>();
    }

    private static Mp4Inspection inspectMp4(File mp4) {
        Mp4Inspection info = new Mp4Inspection();
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(mp4.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("audio/")) {
                    info.audioTrackIndex = i;
                    if (f.containsKey(MediaFormat.KEY_DURATION)) {
                        info.audioMs = Math.round(f.getLong(MediaFormat.KEY_DURATION) / 1000.0);
                    }
                    if (f.containsKey(MediaFormat.KEY_ENCODER_DELAY)) {
                        info.encoderDelay = f.getInteger(MediaFormat.KEY_ENCODER_DELAY);
                    }
                    if (f.containsKey(MediaFormat.KEY_ENCODER_PADDING)) {
                        info.encoderPadding = f.getInteger(MediaFormat.KEY_ENCODER_PADDING);
                    }
                } else if (mime.startsWith("video/")) {
                    info.videoTrackIndex = i;
                    if (f.containsKey(MediaFormat.KEY_DURATION)) {
                        info.videoUs = f.getLong(MediaFormat.KEY_DURATION);
                        info.videoMs = Math.round(info.videoUs / 1000.0);
                    }
                }
            }
            if (info.audioTrackIndex >= 0) {
                ex.selectTrack(info.audioTrackIndex);
                while (ex.getSampleTrackIndex() >= 0) {
                    info.audioPacketPtsUs.add(ex.getSampleTime());
                    ex.advance();
                }
                ex.unselectTrack(info.audioTrackIndex);
            }
            if (info.videoTrackIndex >= 0) {
                ex.selectTrack(info.videoTrackIndex);
                while (ex.getSampleTrackIndex() >= 0) {
                    info.videoFrameCount++;
                    ex.advance();
                }
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        return info;
    }

    private static boolean remuxKeepingAudioPacketCount(
        File src, File dst, int maxAudioPackets, long maxVideoUs
    ) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            ex.setDataSource(src.getAbsolutePath());
            muxer = new MediaMuxer(dst.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int srcAudio = -1, srcVideo = -1, dstAudio = -1, dstVideo = -1;
            int maxBuf = 256 * 1024;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxBuf = Math.max(maxBuf, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                }
                if (mime.startsWith("audio/") && srcAudio < 0) {
                    srcAudio = i;
                    dstAudio = muxer.addTrack(f);
                    ex.selectTrack(i);
                } else if (mime.startsWith("video/") && srcVideo < 0) {
                    srcVideo = i;
                    dstVideo = muxer.addTrack(f);
                    ex.selectTrack(i);
                }
            }
            if (srcAudio < 0 || srcVideo < 0) return false;
            muxer.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocateDirect(Math.max(256 * 1024, maxBuf));
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            int writtenAudio = 0;
            while (true) {
                int track = ex.getSampleTrackIndex();
                if (track < 0) break;
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                long pts = ex.getSampleTime();
                int flags = ex.getSampleFlags();
                if (track == srcAudio) {
                    if (writtenAudio < maxAudioPackets) {
                        bi.set(0, size, Math.max(0L, pts), flags);
                        muxer.writeSampleData(dstAudio, buf, bi);
                        writtenAudio++;
                    }
                } else if (track == srcVideo) {
                    if (pts <= maxVideoUs + 35_000L) {
                        bi.set(0, size, Math.max(0L, pts), flags);
                        muxer.writeSampleData(dstVideo, buf, bi);
                    }
                }
                ex.advance();
            }
            return true;
        } finally {
            if (muxer != null) {
                try { if (started) muxer.stop(); } catch (Exception ignored) {}
                try { muxer.release(); } catch (Exception ignored) {}
            }
            ex.release();
        }
    }

    static void decodeAudioToPcm16(
        File input, File outPcm, int targetRate, int targetChannels,
        LocalFinalVideoService.Cancellation cancel
    ) throws IOException, InterruptedException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(input.getAbsolutePath());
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
            if (fmt == null) throw new IOException("No audio track found in " + input.getName());
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();
            int rate = targetRate, ch = targetChannels;
            int enc = android.media.AudioFormat.ENCODING_PCM_16BIT;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outPcm), 65536)) {
                while (!outDone) {
                    LocalFinalVideoService.check(cancel);
                    if (!inDone) {
                        int inIdx = dec.dequeueInputBuffer(5000);
                        if (inIdx >= 0) {
                            ByteBuffer ib = dec.getInputBuffer(inIdx);
                            if (ib == null) break;
                            ib.clear();
                            int sz = ex.readSampleData(ib, 0);
                            if (sz < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                dec.queueInputBuffer(inIdx, 0, sz, Math.max(0L, ex.getSampleTime()), 0);
                                ex.advance();
                            }
                        }
                    }
                    int outIdx = dec.dequeueOutputBuffer(bi, 5000);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = dec.getOutputFormat();
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        enc = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ? of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            : android.media.AudioFormat.ENCODING_PCM_16BIT;
                    } else if (outIdx >= 0) {
                        try {
                            ByteBuffer ob = dec.getOutputBuffer(outIdx);
                            if (ob != null && bi.size > 0) {
                                ob.order(java.nio.ByteOrder.nativeOrder());
                                ob.position(bi.offset);
                                ob.limit(bi.offset + bi.size);
                                if (enc == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
                                    int srcFrames = ob.remaining() / Math.max(1, 4 * ch);
                                    if (srcFrames <= 0) continue;
                                    short[] frameBuf = new short[srcFrames * targetChannels];
                                    for (int fIdx = 0; fIdx < srcFrames; fIdx++) {
                                        float[] chVals = new float[ch];
                                        for (int c = 0; c < ch; c++) chVals[c] = ob.getFloat();
                                        for (int tc = 0; tc < targetChannels; tc++) {
                                            float s = (targetChannels == 1 && ch >= 2)
                                                ? (chVals[0] + chVals[1]) * 0.5f
                                                : (tc < ch ? chVals[tc] : chVals[0]);
                                            frameBuf[fIdx * targetChannels + tc] = (short) Math.round(Math.max(-1f, Math.min(1f, s)) * 32767f);
                                        }
                                    }
                                    writeResampledPcm16(out, frameBuf, srcFrames, rate, targetRate, targetChannels);
                                } else {
                                    byte[] raw = new byte[bi.size];
                                    ob.get(raw);
                                    if (ch == targetChannels && rate == targetRate) {
                                        out.write(raw);
                                    } else {
                                        int frameBytes = Math.max(2, ch * 2);
                                        int srcFrames = raw.length / frameBytes;
                                        if (srcFrames <= 0) continue;
                                        short[] frameBuf = new short[srcFrames * targetChannels];
                                        for (int fIdx = 0; fIdx < srcFrames; fIdx++) {
                                            int p = fIdx * frameBytes;
                                            int s0 = (short) ((raw[p] & 0xFF) | (raw[p + 1] << 8));
                                            int s1 = ch >= 2
                                                ? (short) ((raw[p + 2] & 0xFF) | (raw[p + 3] << 8))
                                                : s0;
                                            for (int tc = 0; tc < targetChannels; tc++) {
                                                int val = (targetChannels == 1 && ch >= 2) ? (s0 + s1) / 2
                                                    : (tc == 0 ? s0 : s1);
                                                frameBuf[fIdx * targetChannels + tc] = (short) val;
                                            }
                                        }
                                        writeResampledPcm16(out, frameBuf, srcFrames, rate, targetRate, targetChannels);
                                    }
                                }
                            }
                            if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                        } finally {
                            dec.releaseOutputBuffer(outIdx, false);
                        }
                    }
                }
            }
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (Exception ignored) {}
                try { dec.release(); } catch (Exception ignored) {}
            }
            ex.release();
        }
    }

    /** Linearly resamples interleaved 16-bit PCM frames when source and target sample rates differ. */
    private static void writeResampledPcm16(
        OutputStream out, short[] src, int srcFrames, int srcRate, int dstRate, int channels
    ) throws IOException {
        if (srcFrames <= 0 || channels <= 0) return;
        if (srcRate <= 0 || dstRate <= 0 || srcRate == dstRate || srcFrames == 1) {
            for (int i = 0; i < srcFrames * channels; i++) {
                short v = src[i];
                out.write(v & 0xFF);
                out.write((v >>> 8) & 0xFF);
            }
            return;
        }
        int dstFrames = Math.max(1, (int) Math.round(srcFrames * (double) dstRate / (double) srcRate));
        double step = (double) (srcFrames - 1) / Math.max(1, dstFrames - 1);
        for (int df = 0; df < dstFrames; df++) {
            double pos = df * step;
            int i0 = (int) pos;
            int i1 = Math.min(srcFrames - 1, i0 + 1);
            double frac = pos - i0;
            for (int c = 0; c < channels; c++) {
                double v0 = src[i0 * channels + c];
                double v1 = src[i1 * channels + c];
                int v = (int) Math.round(v0 + (v1 - v0) * frac);
                if (v > 32767) v = 32767;
                else if (v < -32768) v = -32768;
                out.write(v & 0xFF);
                out.write((v >>> 8) & 0xFF);
            }
        }
    }

    private static void skipWavHeader(FileInputStream in) throws IOException {
        byte[] hdr = new byte[12];
        if (readFullyOrEof(in, hdr, 12) < 12) return;
        if (hdr[0] != 'R' || hdr[1] != 'I' || hdr[2] != 'F' || hdr[3] != 'F') return;
        byte[] chunkHdr = new byte[8];
        while (readFullyOrEof(in, chunkHdr, 8) == 8) {
            int size = (chunkHdr[4] & 0xFF) | ((chunkHdr[5] & 0xFF) << 8)
                | ((chunkHdr[6] & 0xFF) << 16) | ((chunkHdr[7] & 0xFF) << 24);
            if (chunkHdr[0] == 'd' && chunkHdr[1] == 'a' && chunkHdr[2] == 't' && chunkHdr[3] == 'a') {
                return;
            }
            long skip = Math.max(0L, size + (size & 1));
            while (skip > 0L) {
                long s = in.skip(skip);
                if (s <= 0L) return;
                skip -= s;
            }
        }
    }

    private static int readFullyOrEof(FileInputStream in, byte[] buf, int max) throws IOException {
        int total = 0;
        while (total < max) {
            int r = in.read(buf, total, max - total);
            if (r <= 0) break;
            total += r;
        }
        return total;
    }

    private static void le16(OutputStream o, int x) throws IOException {
        o.write(x & 0xFF);
        o.write((x >>> 8) & 0xFF);
    }

    private static void le32(OutputStream o, int x) throws IOException {
        le16(o, x);
        le16(o, x >>> 16);
    }
}
