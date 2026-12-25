package com.jarvis.ai;

import android.graphics.Bitmap;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.os.SystemClock;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * JARVIS V1022 Frame-Accurate MP4 Decoder with Exact Presentation Timestamp (PTS) Reporting.
 *
 * Uses MediaExtractor (SEEK_TO_PREVIOUS_SYNC) + MediaCodec decoding to inspect actual decoded
 * YUV_420_888 frames and their real `BufferInfo.presentationTimeUs` — eliminating Android
 * MediaMetadataRetriever keyframe-aliasing and wrong-frame bugs on long transmuxed MP4s.
 *
 * Falls back transparently to MediaMetadataRetriever only if hardware decoding fails,
 * explicitly setting `ptsVerified = false` so the verifier never mislabels unverified frames.
 */
final class AndroidDecodedFrameReader implements Closeable {

    private final File mp4File;
    private final long globalOffsetMs;
    private final MediaExtractor extractor = new MediaExtractor();
    private MediaCodec decoder;
    private MediaFormat trackFormat;
    private MediaMetadataRetriever fallbackRetriever;
    private int videoTrack = -1;
    private boolean decoderUnavailable = false;
    private long lastSeekSyncUs = Long.MIN_VALUE;

    AndroidDecodedFrameReader(File mp4File, long globalOffsetMs) throws IOException {
        this.mp4File = mp4File;
        this.globalOffsetMs = Math.max(0L, globalOffsetMs);
        extractor.setDataSource(mp4File.getAbsolutePath());
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            MediaFormat fmt = extractor.getTrackFormat(i);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("video/")) {
                videoTrack = i;
                trackFormat = fmt;
                extractor.selectTrack(i);
                break;
            }
        }
        if (videoTrack < 0 || trackFormat == null) {
            close();
            throw new IOException("No video track found in " + mp4File.getName());
        }
    }

    Sample4EncodedVisualVerifier.FrameSampleResult readAndAnalyze(
        long requestedGlobalMs, long sceneStartMs, long scrollStartMs,
        LocalFinalVideoService.Cancellation cancel
    ) throws InterruptedException, IOException {
        LocalFinalVideoService.check(cancel);
        long localTargetMs = Math.max(0L, requestedGlobalMs - globalOffsetMs);
        long targetPtsUs = localTargetMs * 1000L;

        if (!decoderUnavailable) {
            try {
                return decodeExactFrame(requestedGlobalMs, targetPtsUs, sceneStartMs, scrollStartMs, cancel);
            } catch (InterruptedException e) {
                throw e;
            } catch (Throwable decodeErr) {
                releaseDecoder();
                decoderUnavailable = true;
            }
        }
        return readFallbackRetriever(requestedGlobalMs, localTargetMs, sceneStartMs, scrollStartMs);
    }

    private Sample4EncodedVisualVerifier.FrameSampleResult decodeExactFrame(
        long requestedGlobalMs, long targetPtsUs, long sceneStartMs, long scrollStartMs,
        LocalFinalVideoService.Cancellation cancel
    ) throws InterruptedException, IOException {
        ensureDecoder();
        // Always seek to the sync frame at or before targetPtsUs for deterministic forward decode.
        extractor.seekTo(targetPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        long syncUs = extractor.getSampleTime();
        if (syncUs >= 0L) lastSeekSyncUs = syncUs;
        decoder.flush();

        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        boolean outputDone = false;
        long deadlineMs = SystemClock.elapsedRealtime() + 12_000L;

        long bestPtsUs = Long.MIN_VALUE;
        long bestAbsDiffUs = Long.MAX_VALUE;
        Sample4EncodedVisualVerifier.PixelMetrics bestMetrics = null;
        int stride = 4;

        while (!outputDone) {
            LocalFinalVideoService.check(cancel);
            if (SystemClock.elapsedRealtime() > deadlineMs) {
                throw new IOException("Frame decode timeout at " + requestedGlobalMs + "ms");
            }
            if (!inputDone) {
                int inIdx = decoder.dequeueInputBuffer(5_000L);
                if (inIdx >= 0) {
                    ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                    if (inBuf == null) throw new IOException("Null decoder input buffer");
                    inBuf.clear();
                    int size = extractor.readSampleData(inBuf, 0);
                    if (size < 0) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        long samplePtsUs = Math.max(0L, extractor.getSampleTime());
                        decoder.queueInputBuffer(inIdx, 0, size, samplePtsUs, 0);
                        extractor.advance();
                    }
                }
            }

            int outIdx = decoder.dequeueOutputBuffer(info, 5_000L);
            if (outIdx >= 0) {
                boolean release = true;
                try {
                    long ptsUs = info.presentationTimeUs;
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0 || ptsUs >= 0L) {
                        long diffUs = Math.abs(ptsUs - targetPtsUs);
                        // Inspect frame if it is the closest candidate yet and near targetPtsUs.
                        if (diffUs <= 100_000L || ptsUs >= targetPtsUs || eos) {
                            Image img = decoder.getOutputImage(outIdx);
                            if (img != null) {
                                try {
                                    if (diffUs < bestAbsDiffUs) {
                                        bestAbsDiffUs = diffUs;
                                        bestPtsUs = ptsUs;
                                        bestMetrics = analyzeYuvImage(img, stride);
                                    }
                                } finally {
                                    img.close();
                                }
                            }
                        }
                        // Stop early once we have decoded past targetPtsUs and secured a close frame.
                        if (bestMetrics != null && ptsUs >= targetPtsUs) {
                            outputDone = true;
                        } else if (ptsUs > targetPtsUs + 120_000L) {
                            outputDone = true;
                        }
                    }
                    if (eos) outputDone = true;
                } finally {
                    if (release) decoder.releaseOutputBuffer(outIdx, false);
                }
            } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                // Keep pumping until deadline.
            }
        }

        if (bestMetrics == null) {
            throw new IOException("No decoded image frame available at " + requestedGlobalMs + "ms (sync=" + lastSeekSyncUs + ")");
        }
        long actualGlobalPtsUs = bestPtsUs + globalOffsetMs * 1000L;
        long actualGlobalMs = Math.round(actualGlobalPtsUs / 1000.0);
        boolean acceptable = Sample4EncodedVisualVerifier.isPtsAcceptable(
            requestedGlobalMs, actualGlobalPtsUs, sceneStartMs, scrollStartMs
        );
        return new Sample4EncodedVisualVerifier.FrameSampleResult(
            requestedGlobalMs, actualGlobalMs, true, acceptable, bestMetrics
        );
    }

    private void ensureDecoder() throws IOException {
        if (decoder != null) return;
        String mime = trackFormat.getString(MediaFormat.KEY_MIME);
        if (mime == null) throw new IOException("Missing video MIME");
        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        try {
            // Request flexible YUV420 output so getOutputImage() works reliably without a Surface.
            trackFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec.configure(trackFormat, null, null, 0);
            codec.start();
            decoder = codec;
        } catch (Throwable t) {
            try { codec.release(); } catch (Throwable ignored) {}
            throw new IOException("Unable to start H.264 decoder: " + t.getMessage(), t);
        }
    }

    /** Direct YUV_420_888 -> content-aware navy/cyan/foreground/white-bg metrics (zero full-frame ARGB alloc). */
    private static Sample4EncodedVisualVerifier.PixelMetrics analyzeYuvImage(Image img, int stride) {
        int w = img.getWidth();
        int h = img.getHeight();
        Image.Plane[] planes = img.getPlanes();
        if (planes == null || planes.length < 3 || w <= 0 || h <= 0) {
            return new Sample4EncodedVisualVerifier.PixelMetrics(0, 0, 0.0, 0.0, 0.0, 0.0);
        }
        ByteBuffer yBuf = planes[0].getBuffer();
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();
        int yRow = planes[0].getRowStride(), yPix = planes[0].getPixelStride();
        int uRow = planes[1].getRowStride(), uPix = planes[1].getPixelStride();
        int vRow = planes[2].getRowStride(), vPix = planes[2].getPixelStride();
        int step = Math.max(1, stride);

        int total = 0, fg = 0, navy = 0, cyan = 0, whiteBg = 0;
        int yLimit = yBuf.limit(), uLimit = uBuf.limit(), vLimit = vBuf.limit();
        for (int y = 0; y < h; y += step) {
            int cy = y >> 1;
            int yBase = y * yRow;
            int uBase = cy * uRow;
            int vBase = cy * vRow;
            for (int x = 0; x < w; x += step) {
                int cx = x >> 1;
                int yi = yBase + x * yPix;
                int ui = uBase + cx * uPix;
                int vi = vBase + cx * vPix;
                if (yi >= yLimit || ui >= uLimit || vi >= vLimit) continue;
                int Y = yBuf.get(yi) & 0xFF;
                int U = (uBuf.get(ui) & 0xFF) - 128;
                int V = (vBuf.get(vi) & 0xFF) - 128;
                // Integer BT.601 YUV -> RGB clamped to [0, 255].
                int r = clampByte(Y + ((359 * V) >> 8));
                int g = clampByte(Y - ((88 * U + 183 * V) >> 8));
                int b = clampByte(Y + ((454 * U) >> 8));
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                int lum = (r * 77 + g * 150 + b * 29) >> 8;
                total++;
                if (r >= 236 && g >= 236 && b >= 236) whiteBg++;
                boolean isCyan = (b - r) >= 14 && b >= 115 && g >= 95 && min < 245;
                boolean isNavy = lum < 155 || (min < 130 && b >= r);
                boolean isFg = isNavy || isCyan || (max - min) >= 14 || lum < 228;
                if (isNavy) navy++;
                if (isCyan) cyan++;
                if (isFg) fg++;
            }
        }
        double denom = Math.max(1, total);
        return new Sample4EncodedVisualVerifier.PixelMetrics(total, fg, fg / denom, navy / denom, cyan / denom, whiteBg / denom);
    }

    private Sample4EncodedVisualVerifier.FrameSampleResult readFallbackRetriever(
        long requestedGlobalMs, long localTargetMs, long sceneStartMs, long scrollStartMs
    ) throws IOException {
        if (fallbackRetriever == null) {
            fallbackRetriever = new MediaMetadataRetriever();
            fallbackRetriever.setDataSource(mp4File.getAbsolutePath());
        }
        Bitmap b = fallbackRetriever.getFrameAtTime(localTargetMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
        if (b == null) {
            throw new IOException("Fallback retriever frame unreadable at " + requestedGlobalMs + "ms");
        }
        try {
            int w = b.getWidth(), h = b.getHeight();
            int stride = Sample4EncodedVisualVerifier.recommendedStride(w, h);
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            Sample4EncodedVisualVerifier.PixelMetrics metrics =
                Sample4EncodedVisualVerifier.analyzeArgbPixels(px, w, h, stride);
            // Explicitly mark ptsVerified = false when retriever fallback is used.
            return new Sample4EncodedVisualVerifier.FrameSampleResult(
                requestedGlobalMs, requestedGlobalMs, false, true, metrics
            );
        } finally {
            b.recycle();
        }
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private void releaseDecoder() {
        if (decoder != null) {
            try { decoder.stop(); } catch (Throwable ignored) {}
            try { decoder.release(); } catch (Throwable ignored) {}
            decoder = null;
        }
    }

    @Override
    public void close() {
        releaseDecoder();
        if (fallbackRetriever != null) {
            try { fallbackRetriever.release(); } catch (Throwable ignored) {}
            fallbackRetriever = null;
        }
        try { extractor.release(); } catch (Throwable ignored) {}
    }
}
