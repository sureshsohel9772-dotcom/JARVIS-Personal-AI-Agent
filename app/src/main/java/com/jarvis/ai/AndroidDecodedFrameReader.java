package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.os.SystemClock;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * JARVIS V1023 Frame-Accurate MP4 Decoder with Explicit Color Metadata & Plane Safety.
 *
 * Key upgrades over V1022:
 * - Captures KEY_COLOR_RANGE, KEY_COLOR_STANDARD, KEY_COLOR_TRANSFER from both track format
 *   and decoder INFO_OUTPUT_FORMAT_CHANGED output format, plus decoder.getName().
 * - Respects Image.getCropRect(), ByteBuffer.position()/limit(), rowStride, pixelStride,
 *   chroma subsampling, padded decoder dimensions, and unsigned byte masking.
 * - Uses shared Sample4YuvColorConverter + Sample4EncodedVisualVerifier.classifyRgb().
 * - Never masks plane-layout errors as corrupt black backgrounds.
 * - Keeps bounded reusable plane scratch buffers to avoid per-frame allocations on 1080p clips.
 * - Provides independent MediaMetadataRetriever color-reference comparison (explicitly flagged
 *   ptsVerified=false) and optional diagnostic PNG + sidecar JSON export.
 */
final class AndroidDecodedFrameReader implements Closeable {

    private final File mp4File;
    private final long globalOffsetMs;
    private final Sample4YuvColorConverter.ColorMetadata calibratedMeta;
    private final MediaExtractor extractor = new MediaExtractor();
    private MediaCodec decoder;
    private MediaFormat trackFormat;
    private MediaFormat decoderOutputFormat;
    private Sample4YuvColorConverter.ColorMetadata trackColorMeta;
    private Sample4YuvColorConverter.ColorMetadata decoderColorMeta;
    private Sample4YuvColorConverter.ColorMetadata effectiveColorMeta;
    private String decoderName = "";
    private MediaMetadataRetriever fallbackRetriever;
    private int videoTrack = -1;
    private boolean decoderUnavailable = false;
    private long lastSeekSyncUs = Long.MIN_VALUE;

    // Reusable bounded scratch buffers for safe ByteBuffer extraction (respects position/limit).
    private byte[] yScratch = new byte[0];
    private byte[] uScratch = new byte[0];
    private byte[] vScratch = new byte[0];

    AndroidDecodedFrameReader(File mp4File, long globalOffsetMs) throws IOException {
        this(mp4File, globalOffsetMs, null);
    }

    AndroidDecodedFrameReader(File mp4File, long globalOffsetMs,
                              Sample4YuvColorConverter.ColorMetadata calibratedMeta) throws IOException {
        this.mp4File = mp4File;
        this.globalOffsetMs = Math.max(0L, globalOffsetMs);
        this.calibratedMeta = calibratedMeta;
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
        trackColorMeta = extractColorMeta(trackFormat, Sample4YuvColorConverter.BASIS_TRACK_FORMAT, "");
        decoderColorMeta = Sample4YuvColorConverter.ColorMetadata.unknown();
        effectiveColorMeta = Sample4YuvColorConverter.resolveEffectiveMetadata(
            trackColorMeta, decoderColorMeta, calibratedMeta
        );
    }

    Sample4YuvColorConverter.ColorMetadata getEffectiveColorMetadata() {
        return effectiveColorMeta;
    }

    Sample4YuvColorConverter.ColorMetadata getTrackColorMetadata() {
        return trackColorMeta;
    }

    Sample4YuvColorConverter.ColorMetadata getDecoderColorMetadata() {
        return decoderColorMeta;
    }

    String getDecoderName() {
        return decoderName;
    }

    Sample4EncodedVisualVerifier.FrameSampleResult readAndAnalyze(
        long requestedGlobalMs, long sceneStartMs, long scrollStartMs,
        LocalFinalVideoService.Cancellation cancel
    ) throws InterruptedException, IOException {
        LocalFinalVideoService.check(cancel);
        long localTargetMs = Math.max(0L, requestedGlobalMs - globalOffsetMs);
        long targetPtsUs = localTargetMs * 1000L;

        if (!decoderUnavailable) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    return decodeExactFrame(requestedGlobalMs, targetPtsUs, sceneStartMs, scrollStartMs, cancel);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Throwable decodeErr) {
                    releaseDecoder();
                    if (attempt == 1) {
                        decoderUnavailable = true;
                    }
                }
            }
        }
        return readFallbackRetriever(requestedGlobalMs, localTargetMs, sceneStartMs, scrollStartMs);
    }

    /**
     * Decodes the frame closest to localTargetMs and returns raw YUV pixel samples at normalized
     * (nx, ny) coordinates in [0..1] for hardware calibration verification.
     */
    CalibrationFrame readCalibrationFrame(long localTargetMs,
                                          float[][] normCoords,
                                          LocalFinalVideoService.Cancellation cancel)
        throws InterruptedException, IOException {
        ensureDecoder();
        long targetPtsUs = Math.max(0L, localTargetMs) * 1000L;
        extractor.seekTo(targetPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        decoder.flush();

        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        boolean outputDone = false;
        long deadlineMs = SystemClock.elapsedRealtime() + 8_000L;

        long bestPtsUs = Long.MIN_VALUE;
        long bestDiffUs = Long.MAX_VALUE;
        int[][] bestRawYuv = null;
        Sample4EncodedVisualVerifier.PixelMetrics bestMetrics = null;
        String layoutErr = null;
        int cw = 0, ch = 0;

        while (!outputDone) {
            LocalFinalVideoService.check(cancel);
            if (SystemClock.elapsedRealtime() > deadlineMs) {
                throw new IOException("Calibration decode timeout at " + localTargetMs + "ms");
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
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onOutputFormatChanged();
            } else if (outIdx >= 0) {
                try {
                    long ptsUs = info.presentationTimeUs;
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    long diffUs = Math.abs(ptsUs - targetPtsUs);
                    if ((diffUs <= 100_000L || ptsUs >= targetPtsUs || eos) && diffUs < bestDiffUs) {
                        Image img = decoder.getOutputImage(outIdx);
                        if (img != null) {
                            try {
                                Rect crop = effectiveCropRect(img);
                                cw = crop.width();
                                ch = crop.height();
                                Sample4YuvColorConverter.YuvAnalysisResult yr = analyzeImageSafe(img, 1);
                                layoutErr = yr.layoutError;
                                bestMetrics = yr.metrics;
                                bestPtsUs = ptsUs;
                                bestDiffUs = diffUs;
                                if (!yr.hasLayoutError() && normCoords != null && normCoords.length > 0) {
                                    bestRawYuv = sampleRawYuvCoords(img, crop, normCoords);
                                }
                            } finally {
                                img.close();
                            }
                        }
                    }
                    if ((bestMetrics != null && ptsUs >= targetPtsUs) || ptsUs > targetPtsUs + 120_000L || eos) {
                        outputDone = true;
                    }
                } finally {
                    decoder.releaseOutputBuffer(outIdx, false);
                }
            }
        }
        return new CalibrationFrame(bestPtsUs / 1000L, bestRawYuv, bestMetrics, layoutErr, effectiveColorMeta, cw, ch);
    }

    static final class CalibrationFrame {
        final long ptsMs;
        final int[][] rawYuvSamples;
        final Sample4EncodedVisualVerifier.PixelMetrics metrics;
        final String layoutError;
        final Sample4YuvColorConverter.ColorMetadata colorMeta;
        final int cropWidth;
        final int cropHeight;

        CalibrationFrame(long ptsMs, int[][] rawYuvSamples,
                         Sample4EncodedVisualVerifier.PixelMetrics metrics, String layoutError,
                         Sample4YuvColorConverter.ColorMetadata colorMeta, int cropWidth, int cropHeight) {
            this.ptsMs = ptsMs;
            this.rawYuvSamples = rawYuvSamples;
            this.metrics = metrics;
            this.layoutError = layoutError;
            this.colorMeta = colorMeta;
            this.cropWidth = cropWidth;
            this.cropHeight = cropHeight;
        }
    }

    private Sample4EncodedVisualVerifier.FrameSampleResult decodeExactFrame(
        long requestedGlobalMs, long targetPtsUs, long sceneStartMs, long scrollStartMs,
        LocalFinalVideoService.Cancellation cancel
    ) throws InterruptedException, IOException {
        ensureDecoder();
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
        Sample4YuvColorConverter.YuvAnalysisResult bestYuv = null;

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
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onOutputFormatChanged();
            } else if (outIdx >= 0) {
                try {
                    long ptsUs = info.presentationTimeUs;
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0 || ptsUs >= 0L) {
                        long diffUs = Math.abs(ptsUs - targetPtsUs);
                        if (diffUs <= 100_000L || ptsUs >= targetPtsUs || eos) {
                            Image img = decoder.getOutputImage(outIdx);
                            if (img != null) {
                                try {
                                    if (diffUs < bestAbsDiffUs) {
                                        int stride = Sample4EncodedVisualVerifier.recommendedStride(
                                            img.getWidth(), img.getHeight());
                                        bestAbsDiffUs = diffUs;
                                        bestPtsUs = ptsUs;
                                        bestYuv = analyzeImageSafe(img, stride);
                                    }
                                } finally {
                                    img.close();
                                }
                            }
                        }
                        if (bestYuv != null && ptsUs >= targetPtsUs) {
                            outputDone = true;
                        } else if (ptsUs > targetPtsUs + 120_000L) {
                            outputDone = true;
                        }
                    }
                    if (eos) outputDone = true;
                } finally {
                    decoder.releaseOutputBuffer(outIdx, false);
                }
            }
        }

        if (bestYuv == null) {
            throw new IOException("No decoded image frame available at " + requestedGlobalMs
                + "ms (sync=" + lastSeekSyncUs + ")");
        }
        long actualGlobalPtsUs = bestPtsUs + globalOffsetMs * 1000L;
        long actualGlobalMs = Math.round(actualGlobalPtsUs / 1000.0);
        boolean acceptable = Sample4EncodedVisualVerifier.isPtsAcceptable(
            requestedGlobalMs, actualGlobalPtsUs, sceneStartMs, scrollStartMs
        );
        String metaSummary = effectiveColorMeta.summary();
        if (bestYuv.hasLayoutError()) {
            return new Sample4EncodedVisualVerifier.FrameSampleResult(
                requestedGlobalMs, actualGlobalMs, true, acceptable, bestYuv.metrics,
                false, false, metaSummary + " | " + bestYuv.layoutError,
                Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT, -1.0
            );
        }
        boolean colorCalibrated = effectiveColorMeta.isExplicitlyVerified();
        return new Sample4EncodedVisualVerifier.FrameSampleResult(
            requestedGlobalMs, actualGlobalMs, true, acceptable, bestYuv.metrics,
            true, colorCalibrated, metaSummary,
            Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1.0
        );
    }

    private void onOutputFormatChanged() {
        if (decoder == null) return;
        try {
            decoderOutputFormat = decoder.getOutputFormat();
            decoderColorMeta = extractColorMeta(
                decoderOutputFormat,
                Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT,
                decoderName
            );
            effectiveColorMeta = Sample4YuvColorConverter.resolveEffectiveMetadata(
                trackColorMeta, decoderColorMeta, calibratedMeta
            );
        } catch (Throwable ignored) {}
    }

    private void ensureDecoder() throws IOException {
        if (decoder != null) return;
        String mime = trackFormat.getString(MediaFormat.KEY_MIME);
        if (mime == null) throw new IOException("Missing video MIME");
        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        try {
            decoderName = codec.getName() == null ? "" : codec.getName();
            trackFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec.configure(trackFormat, null, null, 0);
            codec.start();
            decoder = codec;
            trackColorMeta = trackColorMeta.withDecoderInfo(decoderName, formatSummary(trackFormat), "");
            effectiveColorMeta = Sample4YuvColorConverter.resolveEffectiveMetadata(
                trackColorMeta, decoderColorMeta, calibratedMeta
            );
        } catch (Throwable t) {
            try { codec.release(); } catch (Throwable ignored) {}
            throw new IOException("Unable to start H.264 decoder: " + t.getMessage(), t);
        }
    }

    private Sample4YuvColorConverter.YuvAnalysisResult analyzeImageSafe(Image img, int stride) {
        Image.Plane[] planes = img.getPlanes();
        if (planes == null || planes.length < 3) {
            return new Sample4YuvColorConverter.YuvAnalysisResult(
                new Sample4EncodedVisualVerifier.PixelMetrics(0, 0, 0, 0, 0, 0, 0, 0),
                "DECODER_PLANE_LAYOUT_INVALID: expected >=3 planes, got " + (planes == null ? 0 : planes.length),
                -1, -1, -1, 0, 0, 0
            );
        }
        Rect crop = effectiveCropRect(img);
        ByteBuffer yBuf = planes[0].getBuffer();
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();
        int yLen = copyRemaining(yBuf, 0);
        int uLen = copyRemaining(uBuf, 1);
        int vLen = copyRemaining(vBuf, 2);

        int range = effectiveColorMeta.effectiveRangeForConversion();
        int std = effectiveColorMeta.effectiveStandardForConversion(crop.height());
        return Sample4YuvColorConverter.analyzeYuvPlanes(
            yScratch, 0, yLen, planes[0].getRowStride(), planes[0].getPixelStride(),
            uScratch, 0, uLen, planes[1].getRowStride(), planes[1].getPixelStride(),
            vScratch, 0, vLen, planes[2].getRowStride(), planes[2].getPixelStride(),
            img.getWidth(), img.getHeight(),
            crop.left, crop.top, crop.right, crop.bottom,
            stride, range, std
        );
    }

    private int[][] sampleRawYuvCoords(Image img, Rect crop, float[][] normCoords) {
        Image.Plane[] planes = img.getPlanes();
        int yLen = copyRemaining(planes[0].getBuffer(), 0);
        int uLen = copyRemaining(planes[1].getBuffer(), 1);
        int vLen = copyRemaining(planes[2].getBuffer(), 2);
        int yRow = planes[0].getRowStride(), yPix = planes[0].getPixelStride();
        int uRow = planes[1].getRowStride(), uPix = planes[1].getPixelStride();
        int vRow = planes[2].getRowStride(), vPix = planes[2].getPixelStride();
        int cw = Math.max(1, crop.width());
        int ch = Math.max(1, crop.height());

        int[][] out = new int[normCoords.length][3];
        for (int i = 0; i < normCoords.length; i++) {
            int x = crop.left + Math.min(cw - 1, Math.max(0, Math.round(normCoords[i][0] * (cw - 1))));
            int y = crop.top + Math.min(ch - 1, Math.max(0, Math.round(normCoords[i][1] * (ch - 1))));
            int cx = x >> 1, cy = y >> 1;
            int yi = y * yRow + x * yPix;
            int ui = cy * uRow + cx * uPix;
            int vi = cy * vRow + cx * vPix;
            out[i][0] = (yi >= 0 && yi < yLen) ? (yScratch[yi] & 0xFF) : -1;
            out[i][1] = (ui >= 0 && ui < uLen) ? (uScratch[ui] & 0xFF) : -1;
            out[i][2] = (vi >= 0 && vi < vLen) ? (vScratch[vi] & 0xFF) : -1;
        }
        return out;
    }

    private int copyRemaining(ByteBuffer buf, int planeIndex) {
        if (buf == null) return 0;
        ByteBuffer dup = buf.duplicate();
        int len = dup.remaining();
        if (len <= 0) return 0;
        byte[] target;
        if (planeIndex == 0) {
            if (yScratch.length < len) yScratch = new byte[len];
            target = yScratch;
        } else if (planeIndex == 1) {
            if (uScratch.length < len) uScratch = new byte[len];
            target = uScratch;
        } else {
            if (vScratch.length < len) vScratch = new byte[len];
            target = vScratch;
        }
        dup.get(target, 0, len);
        return len;
    }

    private static Rect effectiveCropRect(Image img) {
        Rect crop = img.getCropRect();
        if (crop == null || crop.width() <= 0 || crop.height() <= 0) {
            return new Rect(0, 0, img.getWidth(), img.getHeight());
        }
        int l = Math.max(0, crop.left);
        int t = Math.max(0, crop.top);
        int r = Math.min(img.getWidth(), crop.right);
        int b = Math.min(img.getHeight(), crop.bottom);
        if (r <= l || b <= t) return new Rect(0, 0, img.getWidth(), img.getHeight());
        return new Rect(l, t, r, b);
    }

    /**
     * Independent color-reference comparison via MediaMetadataRetriever.
     * STRICTLY flagged ptsVerified=false because MediaMetadataRetriever does not guarantee
     * frame-exact PTS on transmuxed long MP4 files.
     */
    Sample4EncodedVisualVerifier.FrameSampleResult readIndependentBitmapReference(long requestedGlobalMs) {
        long localTargetMs = Math.max(0L, requestedGlobalMs - globalOffsetMs);
        try {
            if (fallbackRetriever == null) {
                fallbackRetriever = new MediaMetadataRetriever();
                fallbackRetriever.setDataSource(mp4File.getAbsolutePath());
            }
            Bitmap b = fallbackRetriever.getFrameAtTime(localTargetMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
            if (b == null) return null;
            try {
                int w = b.getWidth(), h = b.getHeight();
                int stride = Sample4EncodedVisualVerifier.recommendedStride(w, h);
                int[] px = new int[w * h];
                b.getPixels(px, 0, w, 0, 0, w, h);
                Sample4EncodedVisualVerifier.PixelMetrics m =
                    Sample4EncodedVisualVerifier.analyzeArgbPixels(px, w, h, stride);
                return new Sample4EncodedVisualVerifier.FrameSampleResult(
                    requestedGlobalMs, requestedGlobalMs, false, false, m,
                    true, false, "RETRIEVER_COLOR_REFERENCE_ONLY(ptsUnverified)",
                    Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, m.whiteBgFraction
                );
            } finally {
                b.recycle();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Optional diagnostic PNG + JSON sidecar export for Scene 1, Scene 11, Scene 43, or first fail. */
    boolean exportDiagnosticPng(File destPng, long requestedGlobalMs, String label,
                                Sample4EncodedVisualVerifier.PixelMetrics primaryMetrics) {
        long localTargetMs = Math.max(0L, requestedGlobalMs - globalOffsetMs);
        try {
            File parent = destPng.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            if (fallbackRetriever == null) {
                fallbackRetriever = new MediaMetadataRetriever();
                fallbackRetriever.setDataSource(mp4File.getAbsolutePath());
            }
            Bitmap b = fallbackRetriever.getFrameAtTime(localTargetMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
            if (b == null) return false;
            try (FileOutputStream out = new FileOutputStream(destPng)) {
                b.compress(Bitmap.CompressFormat.PNG, 95, out);
            } finally {
                b.recycle();
            }
            File sidecar = new File(destPng.getAbsolutePath() + ".json");
            JSONObject j = new JSONObject();
            j.put("label", label == null ? "" : label);
            j.put("requestedGlobalMs", requestedGlobalMs);
            j.put("localTargetMs", localTargetMs);
            j.put("pngSource", "MediaMetadataRetriever_COLOR_REFERENCE_PTS_UNVERIFIED");
            j.put("colorMetadata", effectiveColorMeta.summary());
            j.put("decoderName", decoderName);
            j.put("trackFormat", formatSummary(trackFormat));
            j.put("decoderOutputFormat", formatSummary(decoderOutputFormat));
            j.put("primaryMetrics", primaryMetrics == null ? "none" : primaryMetrics.summary());
            try (FileOutputStream out = new FileOutputStream(sidecar)) {
                out.write(j.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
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
            // Explicitly mark ptsVerified = false AND colorCalibrated = false for retriever fallback.
            return new Sample4EncodedVisualVerifier.FrameSampleResult(
                requestedGlobalMs, requestedGlobalMs, false, true, metrics,
                true, false, "RETRIEVER_FALLBACK(ptsUnverified,colorUnverified)",
                Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, metrics.whiteBgFraction
            );
        } finally {
            b.recycle();
        }
    }

    static Sample4YuvColorConverter.ColorMetadata extractColorMeta(MediaFormat fmt, String basis, String decName) {
        if (fmt == null) return Sample4YuvColorConverter.ColorMetadata.unknown();
        int range = fmt.containsKey(MediaFormat.KEY_COLOR_RANGE)
            ? fmt.getInteger(MediaFormat.KEY_COLOR_RANGE) : Sample4YuvColorConverter.RANGE_UNKNOWN;
        int std = fmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)
            ? fmt.getInteger(MediaFormat.KEY_COLOR_STANDARD) : Sample4YuvColorConverter.STD_UNKNOWN;
        int xfer = fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)
            ? fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER) : Sample4YuvColorConverter.TRANSFER_UNKNOWN;
        String sum = formatSummary(fmt);
        return new Sample4YuvColorConverter.ColorMetadata(
            range, std, xfer,
            Sample4YuvColorConverter.isKnownRange(range) ? basis : Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED,
            Sample4YuvColorConverter.isKnownStandard(std) ? basis : Sample4YuvColorConverter.BASIS_ASSUMED_UNVERIFIED,
            decName,
            Sample4YuvColorConverter.BASIS_TRACK_FORMAT.equals(basis) ? sum : "",
            Sample4YuvColorConverter.BASIS_DECODER_OUTPUT_FORMAT.equals(basis) ? sum : "",
            false
        );
    }

    static String formatSummary(MediaFormat fmt) {
        if (fmt == null) return "";
        StringBuilder sb = new StringBuilder();
        try {
            if (fmt.containsKey(MediaFormat.KEY_WIDTH)) sb.append(fmt.getInteger(MediaFormat.KEY_WIDTH));
            sb.append("x");
            if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) sb.append(fmt.getInteger(MediaFormat.KEY_HEIGHT));
            if (fmt.containsKey(MediaFormat.KEY_COLOR_FORMAT)) sb.append(" cf=").append(fmt.getInteger(MediaFormat.KEY_COLOR_FORMAT));
            if (fmt.containsKey(MediaFormat.KEY_COLOR_RANGE)) sb.append(" range=").append(fmt.getInteger(MediaFormat.KEY_COLOR_RANGE));
            if (fmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)) sb.append(" std=").append(fmt.getInteger(MediaFormat.KEY_COLOR_STANDARD));
            if (fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) sb.append(" xfer=").append(fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER));
            if (fmt.containsKey(MediaFormat.KEY_STRIDE)) sb.append(" stride=").append(fmt.getInteger(MediaFormat.KEY_STRIDE));
            if (fmt.containsKey(MediaFormat.KEY_SLICE_HEIGHT)) sb.append(" slice=").append(fmt.getInteger(MediaFormat.KEY_SLICE_HEIGHT));
        } catch (Throwable ignored) {}
        return sb.toString();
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
