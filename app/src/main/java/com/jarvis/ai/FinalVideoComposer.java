package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.Build;
import android.view.Surface;
import com.jarvis.ai.Sample4StyleProfile.TransitionType;
import com.jarvis.ai.SoundEffectSynthesizer.SfxCue;
import com.jarvis.ai.VoiceOverTimestampAnalyzer.AnalysisResult;
import com.jarvis.ai.VoiceOverTimestampAnalyzer.SceneTiming;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Approved Sample 4 final YouTube video composer.
 * Provides:
 * 1. Pure-Java deterministic {@link Sample4RenderPlan} planning aligned to original Hindi
 *    voice-over timestamps, 16:9 highest-available resolution, smooth whole-page scroll-off
 *    transitions, non-overlapping 15% SFX cues (no BGM), and non-truncated scene animations.
 * 2. Real Android API 23+ {@link AndroidSample4VideoRenderer} using MediaExtractor, MediaCodec,
 *    MediaMetadataRetriever, Canvas, and MediaMuxer with zero extra native/FFmpeg dependencies.
 */
public final class FinalVideoComposer {

    private static final String MIME_VIDEO_AVC = "video/avc";
    private static final String MIME_AUDIO_AAC = "audio/mp4a-latm";
    private static final int CODEC_TIMEOUT_US = 10_000;
    private static final int RENDER_FRAME_RATE = 24;

    public interface FinalVideoRenderer {
        RenderResult render(
            Sample4RenderPlan plan,
            File voiceOverFile,
            File outputMp4File
        );
    }

    public static final class RenderResult {
        public final boolean ok;
        public final String status;
        public final String detail;
        public final File outputFile;
        public final int width;
        public final int height;
        public final long durationMs;
        public final int sfxCueCount;
        public final AnalysisResult voiceOverAnalysis;
        public final List<SfxCue> sfxCues;

        private RenderResult(
            boolean ok,
            String status,
            String detail,
            File outputFile,
            int width,
            int height,
            long durationMs,
            int sfxCueCount,
            AnalysisResult voiceOverAnalysis,
            List<SfxCue> sfxCues
        ) {
            this.ok = ok;
            this.status = status != null ? status : "";
            this.detail = detail != null ? detail : "";
            this.outputFile = outputFile;
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.sfxCueCount = sfxCueCount;
            this.voiceOverAnalysis = voiceOverAnalysis;
            this.sfxCues = sfxCues != null
                ? Collections.unmodifiableList(new ArrayList<>(sfxCues))
                : Collections.emptyList();
        }

        public static RenderResult success(
            File outputFile,
            int width,
            int height,
            long durationMs,
            AnalysisResult voiceOverAnalysis,
            List<SfxCue> sfxCues,
            String detail
        ) {
            return new RenderResult(
                true,
                "RENDERED_SAMPLE_4",
                detail,
                outputFile,
                width,
                height,
                durationMs,
                sfxCues != null ? sfxCues.size() : 0,
                voiceOverAnalysis,
                sfxCues
            );
        }

        public static RenderResult fail(String status, String detail) {
            return new RenderResult(
                false,
                status,
                detail,
                null,
                0,
                0,
                0L,
                0,
                null,
                Collections.emptyList()
            );
        }
    }

    public static final class SceneRenderSegment {
        public final int sceneNumber;
        public final String scriptExcerpt;
        public final String clipPath;
        public final long clipDurationMs;
        public final int sourceWidth;
        public final int sourceHeight;
        public final long timelineStartMs;
        public final long timelineEndMs;
        public final double clipPlaybackRate;
        public final long holdTailMs;
        public final boolean animationCompletionGuaranteed;
        public final TransitionType exitTransition;
        public final long exitTransitionMs;
        public final List<Long> revealCueOffsetsMs;

        public SceneRenderSegment(
            int sceneNumber,
            String scriptExcerpt,
            String clipPath,
            long clipDurationMs,
            int sourceWidth,
            int sourceHeight,
            long timelineStartMs,
            long timelineEndMs,
            double clipPlaybackRate,
            long holdTailMs,
            boolean animationCompletionGuaranteed,
            TransitionType exitTransition,
            long exitTransitionMs,
            List<Long> revealCueOffsetsMs
        ) {
            this.sceneNumber = sceneNumber;
            this.scriptExcerpt = scriptExcerpt != null ? scriptExcerpt : "";
            this.clipPath = clipPath != null ? clipPath : "";
            this.clipDurationMs = Math.max(0L, clipDurationMs);
            this.sourceWidth = Math.max(0, sourceWidth);
            this.sourceHeight = Math.max(0, sourceHeight);
            this.timelineStartMs = Math.max(0L, timelineStartMs);
            this.timelineEndMs = Math.max(this.timelineStartMs, timelineEndMs);
            this.clipPlaybackRate = clipPlaybackRate > 0.0 ? clipPlaybackRate : 1.0;
            this.holdTailMs = Math.max(0L, holdTailMs);
            this.animationCompletionGuaranteed = animationCompletionGuaranteed;
            this.exitTransition = exitTransition != null ? exitTransition : TransitionType.NONE;
            this.exitTransitionMs = Math.max(0L, exitTransitionMs);
            this.revealCueOffsetsMs = revealCueOffsetsMs != null
                ? Collections.unmodifiableList(new ArrayList<>(revealCueOffsetsMs))
                : Collections.emptyList();
        }

        public long timelineDurationMs() {
            return Math.max(0L, timelineEndMs - timelineStartMs);
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("sceneNumber", sceneNumber);
                obj.put("clipPath", clipPath);
                obj.put("clipDurationMs", clipDurationMs);
                obj.put("sourceWidth", sourceWidth);
                obj.put("sourceHeight", sourceHeight);
                obj.put("timelineStartMs", timelineStartMs);
                obj.put("timelineEndMs", timelineEndMs);
                obj.put("timelineDurationMs", timelineDurationMs());
                obj.put("clipPlaybackRate", Math.round(clipPlaybackRate * 1000.0) / 1000.0);
                obj.put("holdTailMs", holdTailMs);
                obj.put("animationCompletionGuaranteed", animationCompletionGuaranteed);
                obj.put("exitTransition", exitTransition.name());
                obj.put("exitTransitionMs", exitTransitionMs);
                JSONArray cues = new JSONArray();
                for (Long offset : revealCueOffsetsMs) {
                    cues.put(offset);
                }
                obj.put("revealCueOffsetsMs", cues);
            } catch (JSONException ignored) {
            }
            return obj;
        }
    }

    public static final class Sample4RenderPlan {
        public final String projectId;
        public final String profileId;
        public final int targetWidth;
        public final int targetHeight;
        public final int frameRate;
        public final float sfxVolumeRatio;
        public final boolean backgroundMusicAllowed;
        public final boolean voiceOverUnchanged;
        public final long totalDurationMs;
        public final List<SceneRenderSegment> segments;
        public final List<SfxCue> sfxCues;
        public final AnalysisResult voiceOverAnalysis;

        public Sample4RenderPlan(
            String projectId,
            int targetWidth,
            int targetHeight,
            int frameRate,
            long totalDurationMs,
            List<SceneRenderSegment> segments,
            List<SfxCue> sfxCues,
            AnalysisResult voiceOverAnalysis
        ) {
            this.projectId = projectId != null ? projectId : "";
            this.profileId = Sample4StyleProfile.PROFILE_ID;
            this.targetWidth = targetWidth;
            this.targetHeight = targetHeight;
            this.frameRate = frameRate > 0 ? frameRate : Sample4StyleProfile.PREFERRED_FRAME_RATE;
            this.sfxVolumeRatio = Sample4StyleProfile.SFX_VOLUME_RATIO;
            this.backgroundMusicAllowed = Sample4StyleProfile.ALLOW_BACKGROUND_MUSIC;
            this.voiceOverUnchanged = true;
            this.totalDurationMs = Math.max(0L, totalDurationMs);
            this.segments = Collections.unmodifiableList(new ArrayList<>(segments));
            this.sfxCues = Collections.unmodifiableList(new ArrayList<>(sfxCues));
            this.voiceOverAnalysis = voiceOverAnalysis;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("projectId", projectId);
                obj.put("profileId", profileId);
                obj.put("targetWidth", targetWidth);
                obj.put("targetHeight", targetHeight);
                obj.put("aspectRatio", "16:9");
                obj.put("frameRate", frameRate);
                obj.put("sfxVolumeRatio", (double) sfxVolumeRatio);
                obj.put("sfxVolumePercent", Math.round(sfxVolumeRatio * 100f));
                obj.put("backgroundMusicAllowed", backgroundMusicAllowed);
                obj.put("voiceOverUnchanged", voiceOverUnchanged);
                obj.put("totalDurationMs", totalDurationMs);
                obj.put("sceneCount", segments.size());
                obj.put("sceneOrderVerified", isSceneOrderStrict());
                JSONArray segArr = new JSONArray();
                for (SceneRenderSegment seg : segments) {
                    segArr.put(seg.toJson());
                }
                obj.put("segments", segArr);
                JSONArray cueArr = new JSONArray();
                for (SfxCue cue : sfxCues) {
                    cueArr.put(cue.toJson());
                }
                obj.put("sfxCues", cueArr);
                if (voiceOverAnalysis != null) {
                    obj.put("voiceOverAnalysis", voiceOverAnalysis.toJson());
                }
            } catch (JSONException ignored) {
            }
            return obj;
        }

        public boolean isSceneOrderStrict() {
            for (int i = 0; i < segments.size(); i++) {
                if (segments.get(i).sceneNumber != i + 1) {
                    return false;
                }
            }
            return !segments.isEmpty();
        }
    }

    private FinalVideoComposer() {
    }

    /**
     * Pure-Java timeline planner enforcing every approved Sample 4 requirement:
     * - Highest available even-aligned 16:9 resolution
     * - Original voice-over duration & pacing preserved verbatim (zero speed changes)
     * - Smooth whole-page scroll-off transition between scenes (never random)
     * - Complete animation guaranteed (holds final completed frame when VO slice exceeds clip)
     * - Exact 15% SFX cues (soft pop, click, whoosh, swipe), anti-overlap, zero background music
     */
    public static Sample4RenderPlan buildRenderPlan(
        String projectId,
        List<String> sceneScripts,
        List<String> clipPaths,
        List<Long> clipDurationsMs,
        List<Integer> clipWidths,
        List<Integer> clipHeights,
        AnalysisResult voiceOverAnalysis
    ) {
        int count = clipPaths != null ? clipPaths.size() : 0;
        if (count <= 0) {
            return new Sample4RenderPlan(
                projectId,
                Sample4StyleProfile.PREFERRED_EXPORT_WIDTH,
                Sample4StyleProfile.PREFERRED_EXPORT_HEIGHT,
                Sample4StyleProfile.PREFERRED_FRAME_RATE,
                0L,
                Collections.emptyList(),
                Collections.emptyList(),
                voiceOverAnalysis
            );
        }

        int maxW = 0;
        int maxH = 0;
        for (int i = 0; i < count; i++) {
            int w = (clipWidths != null && i < clipWidths.size() && clipWidths.get(i) != null)
                ? clipWidths.get(i) : 0;
            int h = (clipHeights != null && i < clipHeights.size() && clipHeights.get(i) != null)
                ? clipHeights.get(i) : 0;
            if (w > maxW) maxW = w;
            if (h > maxH) maxH = h;
        }
        int[] targetRes = Sample4StyleProfile.resolveTargetResolution(maxW, maxH);

        AnalysisResult resolvedAnalysis = voiceOverAnalysis;
        if (resolvedAnalysis == null || resolvedAnalysis.scenes.size() != count) {
            resolvedAnalysis = VoiceOverTimestampAnalyzer.buildProportionalFallback(
                voiceOverAnalysis != null ? voiceOverAnalysis.totalDurationMs : 0L,
                sceneScripts,
                clipDurationsMs
            );
        }

        List<SceneRenderSegment> segments = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            SceneTiming timing = resolvedAnalysis.scenes.get(i);
            String script = (sceneScripts != null && i < sceneScripts.size()) ? sceneScripts.get(i) : "";
            String path = clipPaths.get(i);
            long clipDur = (clipDurationsMs != null && i < clipDurationsMs.size()
                && clipDurationsMs.get(i) != null) ? Math.max(0L, clipDurationsMs.get(i)) : 0L;
            int srcW = (clipWidths != null && i < clipWidths.size() && clipWidths.get(i) != null)
                ? clipWidths.get(i) : 0;
            int srcH = (clipHeights != null && i < clipHeights.size() && clipHeights.get(i) != null)
                ? clipHeights.get(i) : 0;

            long sliceDur = timing.durationMs();
            TransitionType exitTrans = Sample4StyleProfile.transitionForSceneIndex(i, count);
            long exitTransMs = exitTrans == TransitionType.NONE
                ? 0L
                : Math.min(Sample4StyleProfile.DEFAULT_TRANSITION_MS, Math.max(120L, sliceDur / 4L));

            double playbackRate;
            long holdTailMs;
            if (clipDur <= 0L || sliceDur <= 0L) {
                playbackRate = 1.0;
                holdTailMs = 0L;
            } else if (sliceDur >= clipDur) {
                // Play full clip at natural 1.0x speed, then cleanly hold completed final frame
                // until the scene's voice-over finishes and the scroll transition runs.
                playbackRate = 1.0;
                holdTailMs = sliceDur - clipDur;
            } else {
                // Fit the full clip animation smoothly into the active pre-transition window so
                // no animation ends abruptly before completion, while keeping VO 100% untouched.
                long animWindowMs = Math.max(200L, sliceDur - Sample4StyleProfile.MIN_ANIMATION_HOLD_TAIL_MS);
                playbackRate = Math.max(1.0, clipDur / (double) animWindowMs);
                holdTailMs = Math.max(0L, sliceDur - animWindowMs);
            }

            segments.add(new SceneRenderSegment(
                i + 1,
                script,
                path,
                clipDur,
                srcW,
                srcH,
                timing.startMs,
                timing.endMs,
                playbackRate,
                holdTailMs,
                true,
                exitTrans,
                exitTransMs,
                timing.revealCueOffsetsMs
            ));
        }

        List<SfxCue> cues = SoundEffectSynthesizer.buildCuesForScenes(resolvedAnalysis.scenes);
        return new Sample4RenderPlan(
            projectId,
            targetRes[0],
            targetRes[1],
            RENDER_FRAME_RATE,
            resolvedAnalysis.totalDurationMs,
            segments,
            cues,
            resolvedAnalysis
        );
    }

    /**
     * Real Android API 23+ Sample 4 MP4 renderer.
     * Decodes original Hindi voice-over -> analyzes real silence valleys -> synthesizes 15% SFX
     * (soft pop, click, whoosh, swipe, zero BGM) -> renders 16:9 H.264 video with smooth
     * whole-page scroll-off transitions -> muxes A/V into final MP4.
     */
    public static final class AndroidSample4VideoRenderer implements FinalVideoRenderer {

        @Override
        public RenderResult render(
            Sample4RenderPlan basePlan,
            File voiceOverFile,
            File outputMp4File
        ) {
            if (basePlan == null || basePlan.segments.isEmpty()) {
                return RenderResult.fail("EMPTY_RENDER_PLAN", "No scene segments available for rendering.");
            }
            if (voiceOverFile == null || !voiceOverFile.exists() || !voiceOverFile.canRead()) {
                return RenderResult.fail("VOICE_OVER_MISSING", "Original voice-over file is unreadable.");
            }
            if (outputMp4File == null) {
                return RenderResult.fail("OUTPUT_PATH_MISSING", "Final MP4 destination path is missing.");
            }
            if (outputMp4File.getParentFile() != null && !outputMp4File.getParentFile().exists()) {
                outputMp4File.getParentFile().mkdirs();
            }
            if (outputMp4File.exists()) {
                outputMp4File.delete();
            }

            // 1. Decode original Hindi voice-over untouched to mono PCM.
            DecodedPcm voPcm;
            try {
                voPcm = decodeAudioToMonoPcm16(voiceOverFile);
            } catch (Exception e) {
                return RenderResult.fail(
                    "VOICE_OVER_DECODE_FAILED",
                    "Failed to decode original Hindi voice-over: " + e.getMessage()
                );
            }
            if (voPcm == null || voPcm.samples.length == 0 || voPcm.sampleRate <= 0) {
                return RenderResult.fail(
                    "VOICE_OVER_EMPTY_PCM",
                    "Decoded voice-over contained zero PCM samples."
                );
            }

            // 2. Align exact scene boundaries and reveal cues to real voice-over acoustics.
            List<String> scripts = new ArrayList<>(basePlan.segments.size());
            List<String> paths = new ArrayList<>(basePlan.segments.size());
            List<Long> clipDurs = new ArrayList<>(basePlan.segments.size());
            List<Integer> clipWidths = new ArrayList<>(basePlan.segments.size());
            List<Integer> clipHeights = new ArrayList<>(basePlan.segments.size());
            for (SceneRenderSegment seg : basePlan.segments) {
                scripts.add(seg.scriptExcerpt);
                paths.add(seg.clipPath);
                clipDurs.add(seg.clipDurationMs);
                clipWidths.add(seg.sourceWidth);
                clipHeights.add(seg.sourceHeight);
            }
            AnalysisResult analysis = VoiceOverTimestampAnalyzer.analyzeMonoPcm(
                voPcm.samples,
                voPcm.sampleRate,
                scripts
            );
            Sample4RenderPlan plan = buildRenderPlan(
                basePlan.projectId,
                scripts,
                paths,
                clipDurs,
                clipWidths,
                clipHeights,
                analysis
            );

            // 3. Mix exact 15% SFX (pop/click/whoosh/swipe) onto untouched original voice-over.
            short[] mixedPcm = SoundEffectSynthesizer.mixSfxOntoVoiceOver(
                voPcm.samples,
                voPcm.sampleRate,
                plan.sfxCues
            );

            // 4. Encode video (16:9 H.264) & audio (AAC-LC) and mux cleanly.
            // Prefer highest plan resolution; safely step down to 1280x720 (still 16:9 >= MIN)
            // only if a device's hardware encoder rejects the higher size.
            int[][] candidates = plan.targetHeight > Sample4StyleProfile.MIN_EXPORT_HEIGHT
                ? new int[][]{{plan.targetWidth, plan.targetHeight}, {1280, 720}}
                : new int[][]{{Math.max(1280, plan.targetWidth), Math.max(720, plan.targetHeight)}};

            Exception lastError = null;
            for (int[] res : candidates) {
                int outW = (res[0] / 2) * 2;
                int outH = (res[1] / 2) * 2;
                try {
                    encodeAndMux(plan, outW, outH, mixedPcm, voPcm.sampleRate, outputMp4File);
                    if (outputMp4File.exists() && outputMp4File.length() > 0L) {
                        return RenderResult.success(
                            outputMp4File,
                            outW,
                            outH,
                            plan.totalDurationMs,
                            analysis,
                            plan.sfxCues,
                            String.format(
                                Locale.US,
                                "Rendered Sample 4 MP4 (%dx%d, %.1fs, %d SFX cues at 15%%, no BGM).",
                                outW,
                                outH,
                                plan.totalDurationMs / 1000.0,
                                plan.sfxCues.size()
                            )
                        );
                    }
                } catch (Exception e) {
                    lastError = e;
                    if (outputMp4File.exists()) {
                        outputMp4File.delete();
                    }
                }
            }
            return RenderResult.fail(
                "SAMPLE_4_RENDER_FAILED",
                lastError != null ? ("MediaCodec render failed: " + lastError.getMessage())
                    : "Final MP4 output was empty."
            );
        }

        private void encodeAndMux(
            Sample4RenderPlan plan,
            int outW,
            int outH,
            short[] mixedMonoPcm,
            int sampleRate,
            File outputFile
        ) throws IOException {
            int fps = plan.frameRate;
            int videoBitrate = outH >= 1080 ? Sample4StyleProfile.PREFERRED_VIDEO_BITRATE : 5_000_000;

            MediaFormat videoFormat = MediaFormat.createVideoFormat(MIME_VIDEO_AVC, outW, outH);
            videoFormat.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            );
            videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, videoBitrate);
            videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                videoFormat.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
            }

            MediaFormat audioFormat = MediaFormat.createAudioFormat(MIME_AUDIO_AAC, sampleRate, 1);
            audioFormat.setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC
            );
            audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, Sample4StyleProfile.PREFERRED_AUDIO_BITRATE);
            audioFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            MediaCodec videoEnc = null;
            MediaCodec audioEnc = null;
            Surface inputSurface = null;
            MediaMuxer muxer = null;
            boolean muxerStarted = false;
            List<MediaMetadataRetriever> retrievers = new ArrayList<>();

            try {
                videoEnc = MediaCodec.createEncoderByType(MIME_VIDEO_AVC);
                videoEnc.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                inputSurface = videoEnc.createInputSurface();
                videoEnc.start();

                audioEnc = MediaCodec.createEncoderByType(MIME_AUDIO_AAC);
                audioEnc.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                audioEnc.start();

                muxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                MediaCodec.BufferInfo vInfo = new MediaCodec.BufferInfo();
                MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();

                int[] trackIndices = new int[]{-1, -1}; // [0]=video, [1]=audio
                boolean[] tracksReady = new boolean[]{false, false};
                boolean[] muxStartedBox = new boolean[]{false};
                long[] videoFramesWrittenBox = new long[]{0L};

                // Open retrievers lazily in scene order.
                for (SceneRenderSegment seg : plan.segments) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    r.setDataSource(seg.clipPath);
                    retrievers.add(r);
                }

                // Drive video frames + audio PCM concurrently so muxer starts promptly without blocking.
                int totalFrames = Math.max(1, (int) Math.ceil((plan.totalDurationMs * fps) / 1000.0));
                int audioSampleCursor = 0;
                boolean audioInputDone = false;
                boolean videoEosSent = false;
                boolean videoDone = false;
                boolean audioDone = false;

                int cachedSceneIdx = -1;
                long cachedSourceMs = Long.MIN_VALUE;
                Bitmap cachedBitmap = null;
                int cachedNextSceneIdx = -1;
                Bitmap cachedNextFirstBitmap = null;

                Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                Paint bgPaint = new Paint();
                bgPaint.setColor(Color.parseColor("#F8FAFC"));

                int frameIdx = 0;
                while (!videoDone || !audioDone) {
                    // Feed a chunk of mixed audio PCM first.
                    if (!audioInputDone) {
                        int inIdx = audioEnc.dequeueInputBuffer(CODEC_TIMEOUT_US);
                        if (inIdx >= 0) {
                            ByteBuffer buf = audioEnc.getInputBuffer(inIdx);
                            buf.clear();
                            if (audioSampleCursor >= mixedMonoPcm.length) {
                                audioEnc.queueInputBuffer(
                                    inIdx, 0, 0,
                                    (audioSampleCursor * 1_000_000L) / sampleRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                );
                                audioInputDone = true;
                            } else {
                                int maxShorts = buf.remaining() / 2;
                                int toWrite = Math.min(maxShorts, mixedMonoPcm.length - audioSampleCursor);
                                buf.order(ByteOrder.LITTLE_ENDIAN);
                                for (int i = 0; i < toWrite; i++) {
                                    buf.putShort(mixedMonoPcm[audioSampleCursor + i]);
                                }
                                long ptsUs = (audioSampleCursor * 1_000_000L) / sampleRate;
                                audioEnc.queueInputBuffer(inIdx, 0, toWrite * 2, ptsUs, 0);
                                audioSampleCursor += toWrite;
                            }
                        }
                    }

                    // Render one video frame onto encoder Surface (waiting until audio track is ready
                    // if needed so interleaving stays smooth).
                    if (!videoEosSent && frameIdx < totalFrames) {
                        long tMs = Math.min(plan.totalDurationMs, (frameIdx * 1000L) / fps);
                        int sceneIdx = findSceneIndexAtMs(plan.segments, tMs);
                        SceneRenderSegment seg = plan.segments.get(sceneIdx);
                        long localMs = Math.max(0L, tMs - seg.timelineStartMs);
                        long sourceMs = computeSourceFrameMs(seg, localMs);
                        // Sample source frames at ~100ms buckets to stay snappy on mobile devices while
                        // animating the whole-page scroll-off smoothly at full FPS.
                        long bucketMs = (sourceMs / 80L) * 80L;

                        if (sceneIdx != cachedSceneIdx || Math.abs(bucketMs - cachedSourceMs) >= 80L || cachedBitmap == null) {
                            if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
                                cachedBitmap.recycle();
                            }
                            cachedBitmap = safeGetFrame(retrievers.get(sceneIdx), bucketMs);
                            cachedSceneIdx = sceneIdx;
                            cachedSourceMs = bucketMs;
                        }

                        boolean inTransition = seg.exitTransition != TransitionType.NONE
                            && seg.exitTransitionMs > 0L
                            && sceneIdx + 1 < plan.segments.size()
                            && tMs >= seg.timelineEndMs - seg.exitTransitionMs;
                        float transitionProgress = 0f;
                        if (inTransition) {
                            float raw = (tMs - (seg.timelineEndMs - seg.exitTransitionMs)) / (float) seg.exitTransitionMs;
                            transitionProgress = smoothEaseInOut(Math.max(0f, Math.min(1f, raw)));
                            if (cachedNextSceneIdx != sceneIdx + 1 || cachedNextFirstBitmap == null) {
                                if (cachedNextFirstBitmap != null && !cachedNextFirstBitmap.isRecycled()) {
                                    cachedNextFirstBitmap.recycle();
                                }
                                cachedNextFirstBitmap = safeGetFrame(retrievers.get(sceneIdx + 1), 0L);
                                cachedNextSceneIdx = sceneIdx + 1;
                            }
                        }

                        Canvas canvas = inputSurface.lockCanvas(null);
                        try {
                            canvas.drawRect(0, 0, outW, outH, bgPaint);
                            if (inTransition && cachedNextFirstBitmap != null) {
                                drawScrollTransition(
                                    canvas,
                                    outW,
                                    outH,
                                    cachedBitmap,
                                    cachedNextFirstBitmap,
                                    seg.exitTransition,
                                    transitionProgress,
                                    bitmapPaint
                                );
                            } else if (cachedBitmap != null) {
                                drawBitmapFit(canvas, cachedBitmap, 0f, 0f, outW, outH, bitmapPaint);
                            }
                        } finally {
                            inputSurface.unlockCanvasAndPost(canvas);
                        }
                        frameIdx++;
                    } else if (!videoEosSent) {
                        videoEnc.signalEndOfInputStream();
                        videoEosSent = true;
                    }

                    // Drain encoders with exact CFR video PTS for tight A/V sync.
                    videoDone = drainEncoder(
                        videoEnc, vInfo, muxer, trackIndices, tracksReady, muxStartedBox,
                        0, videoDone, fps, videoFramesWrittenBox
                    );
                    audioDone = drainEncoder(
                        audioEnc, aInfo, muxer, trackIndices, tracksReady, muxStartedBox,
                        1, audioDone, 0, null
                    );
                    muxerStarted = muxStartedBox[0];
                }

                if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
                    cachedBitmap.recycle();
                }
                if (cachedNextFirstBitmap != null && !cachedNextFirstBitmap.isRecycled()) {
                    cachedNextFirstBitmap.recycle();
                }
            } finally {
                for (MediaMetadataRetriever r : retrievers) {
                    try {
                        r.release();
                    } catch (IOException | RuntimeException ignored) {
                    }
                }
                if (videoEnc != null) {
                    try {
                        videoEnc.stop();
                    } catch (RuntimeException ignored) {
                    }
                    try {
                        videoEnc.release();
                    } catch (RuntimeException ignored) {
                    }
                }
                if (audioEnc != null) {
                    try {
                        audioEnc.stop();
                    } catch (RuntimeException ignored) {
                    }
                    try {
                        audioEnc.release();
                    } catch (RuntimeException ignored) {
                    }
                }
                if (inputSurface != null) {
                    try {
                        inputSurface.release();
                    } catch (RuntimeException ignored) {
                    }
                }
                if (muxer != null) {
                    if (muxerStarted) {
                        try {
                            muxer.stop();
                        } catch (RuntimeException ignored) {
                        }
                    }
                    try {
                        muxer.release();
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }

        private static boolean drainEncoder(
            MediaCodec codec,
            MediaCodec.BufferInfo info,
            MediaMuxer muxer,
            int[] trackIndices,
            boolean[] tracksReady,
            boolean[] muxStartedBox,
            int slot,
            boolean alreadyDone,
            int constantVideoFps,
            long[] videoFramesWrittenBox
        ) {
            if (alreadyDone) return true;
            while (true) {
                int outIdx = codec.dequeueOutputBuffer(info, 2_000);
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    return false;
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!tracksReady[slot]) {
                        trackIndices[slot] = muxer.addTrack(codec.getOutputFormat());
                        tracksReady[slot] = true;
                        if (tracksReady[0] && tracksReady[1] && !muxStartedBox[0]) {
                            muxer.start();
                            muxStartedBox[0] = true;
                        }
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer data = codec.getOutputBuffer(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size > 0 && muxStartedBox[0] && data != null) {
                        if (constantVideoFps > 0 && videoFramesWrittenBox != null) {
                            info.presentationTimeUs =
                                (videoFramesWrittenBox[0] * 1_000_000L) / constantVideoFps;
                            videoFramesWrittenBox[0]++;
                        }
                        data.position(info.offset);
                        data.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIndices[slot], data, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return true;
                    }
                }
            }
        }

        private static int findSceneIndexAtMs(List<SceneRenderSegment> segments, long tMs) {
            for (int i = 0; i < segments.size(); i++) {
                SceneRenderSegment s = segments.get(i);
                if (tMs >= s.timelineStartMs && tMs < s.timelineEndMs) {
                    return i;
                }
            }
            return segments.size() - 1;
        }

        private static long computeSourceFrameMs(SceneRenderSegment seg, long localMs) {
            if (seg.clipDurationMs <= 0L) return 0L;
            long scaled = Math.round(localMs * seg.clipPlaybackRate);
            return Math.max(0L, Math.min(Math.max(0L, seg.clipDurationMs - 40L), scaled));
        }

        private static Bitmap safeGetFrame(MediaMetadataRetriever retriever, long timeMs) {
            try {
                return retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (RuntimeException e) {
                try {
                    return retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (RuntimeException ignored) {
                    return null;
                }
            }
        }

        private static void drawScrollTransition(
            Canvas canvas,
            int outW,
            int outH,
            Bitmap outgoing,
            Bitmap incoming,
            TransitionType type,
            float progress,
            Paint paint
        ) {
            if (type == TransitionType.WHOLE_PAGE_SCROLL_UP) {
                float dyOut = -outH * progress;
                float dyIn = outH * (1f - progress);
                if (outgoing != null) drawBitmapFit(canvas, outgoing, 0f, dyOut, outW, outH, paint);
                drawBitmapFit(canvas, incoming, 0f, dyIn, outW, outH, paint);
            } else {
                float dxOut = -outW * progress;
                float dxIn = outW * (1f - progress);
                if (outgoing != null) drawBitmapFit(canvas, outgoing, dxOut, 0f, outW, outH, paint);
                drawBitmapFit(canvas, incoming, dxIn, 0f, outW, outH, paint);
            }
        }

        private static void drawBitmapFit(
            Canvas canvas,
            Bitmap bmp,
            float offsetX,
            float offsetY,
            int dstW,
            int dstH,
            Paint paint
        ) {
            if (bmp == null || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) return;
            float srcAspect = bmp.getWidth() / (float) bmp.getHeight();
            float dstAspect = dstW / (float) dstH;
            float drawW;
            float drawH;
            if (srcAspect > dstAspect) {
                drawW = dstW;
                drawH = dstW / srcAspect;
            } else {
                drawH = dstH;
                drawW = dstH * srcAspect;
            }
            float left = offsetX + (dstW - drawW) * 0.5f;
            float top = offsetY + (dstH - drawH) * 0.5f;
            Rect src = new Rect(0, 0, bmp.getWidth(), bmp.getHeight());
            RectF dst = new RectF(left, top, left + drawW, top + drawH);
            canvas.drawBitmap(bmp, src, dst, paint);
        }

        private static float smoothEaseInOut(float t) {
            return t < 0.5f ? 2f * t * t : 1f - (float) Math.pow(-2f * t + 2f, 2) / 2f;
        }

        private static final class DecodedPcm {
            final short[] samples;
            final int sampleRate;

            DecodedPcm(short[] samples, int sampleRate) {
                this.samples = samples;
                this.sampleRate = sampleRate;
            }
        }

        private static DecodedPcm decodeAudioToMonoPcm16(File audioFile) throws IOException {
            MediaExtractor extractor = new MediaExtractor();
            MediaCodec decoder = null;
            try {
                extractor.setDataSource(audioFile.getAbsolutePath());
                int audioTrack = -1;
                MediaFormat format = null;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat f = extractor.getTrackFormat(i);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        audioTrack = i;
                        format = f;
                        break;
                    }
                }
                if (audioTrack < 0 || format == null) {
                    throw new IOException("No audio track found in voice-over file.");
                }
                extractor.selectTrack(audioTrack);
                String mime = format.getString(MediaFormat.KEY_MIME);
                int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    : Sample4StyleProfile.PREFERRED_SAMPLE_RATE;
                int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    : 1;

                decoder = MediaCodec.createDecoderByType(mime);
                decoder.configure(format, null, null, 0);
                decoder.start();

                ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(65536);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inputDone = false;
                boolean outputDone = false;

                while (!outputDone) {
                    if (!inputDone) {
                        int inIdx = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US);
                        if (inIdx >= 0) {
                            ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                            int read = extractor.readSampleData(inBuf, 0);
                            if (read < 0) {
                                decoder.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                );
                                inputDone = true;
                            } else {
                                decoder.queueInputBuffer(
                                    inIdx, 0, read, extractor.getSampleTime(), 0
                                );
                                extractor.advance();
                            }
                        }
                    }
                    int outIdx = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat outFmt = decoder.getOutputFormat();
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        }
                    } else if (outIdx >= 0) {
                        ByteBuffer outBuf = decoder.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0) {
                            byte[] chunk = new byte[info.size];
                            outBuf.position(info.offset);
                            outBuf.get(chunk);
                            pcmOut.write(chunk);
                        }
                        decoder.releaseOutputBuffer(outIdx, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true;
                        }
                    }
                }

                byte[] raw = pcmOut.toByteArray();
                int safeChannels = Math.max(1, channels);
                int totalShorts = raw.length / 2;
                int frames = totalShorts / safeChannels;
                short[] mono = new short[frames];
                ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                for (int f = 0; f < frames; f++) {
                    int sum = 0;
                    for (int c = 0; c < safeChannels; c++) {
                        sum += bb.getShort();
                    }
                    mono[f] = (short) Math.max(-32768, Math.min(32767, sum / safeChannels));
                }
                return new DecodedPcm(mono, sampleRate);
            } finally {
                if (decoder != null) {
                    try {
                        decoder.stop();
                    } catch (RuntimeException ignored) {
                    }
                    try {
                        decoder.release();
                    } catch (RuntimeException ignored) {
                    }
                }
                try {
                    extractor.release();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }
}
